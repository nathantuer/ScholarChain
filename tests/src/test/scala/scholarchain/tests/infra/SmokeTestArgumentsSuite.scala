package scholarchain.tests.infra

import munit.FunSuite

/**
 * T14-3 task 1 (IN14-3; R-P14-2 mi2): scripts/smoke-test.sh checks --base-url, --git-sha and
 * --api-key-env on the WHOLE string. A line-based check would accept `<valid>\n<other>` and hand
 * the whole value to curl with the Bearer key. Every hostile value below must exit 2 before any
 * request (the sandbox curl and aws are recording stubs on PATH; no request leaves the machine),
 * and no refusal may echo the value. Each hostile value carries a distinctive `t14evil` token so an
 * echo is detectable.
 */
class SmokeTestArgumentsSuite extends FunSuite {
  import InfraSupport.*

  private val FakeKey = "t14FAKEkey-NOT-A-SECRET"
  private val Sha = "0123456789abcdef0123456789abcdef01234567"
  private val OtherSha = "fedcba9876543210fedcba9876543210fedcba98"
  private val AwsUrl = "https://abc123defg.execute-api.us-east-2.amazonaws.com"
  private val LocalUrl = "http://127.0.0.1:59999"

  private def keyEnv: Map[String, String] = Map("SCHOLARCHAIN_SMOKE_API_KEY" -> FakeKey)

  private def awsArgs(
      url: String = AwsUrl,
      sha: String = Sha,
      keyEnvName: Option[String] = None
  ): Seq[String] =
    Seq("--target", "aws", "--base-url", url, "--environment", "course", "--git-sha", sha) ++
      keyEnvName.toSeq.flatMap(k => Seq("--api-key-env", k))

  private def localArgs(url: String = LocalUrl, keyEnvName: Option[String] = None): Seq[String] =
    Seq("--target", "local", "--base-url", url) ++
      keyEnvName.toSeq.flatMap(k => Seq("--api-key-env", k))

  /** (label, arguments, a distinctive part of the hostile value that must never be printed). */
  private val hostile: Vector[(String, Seq[String], String)] = Vector(
    (
      "local: newline then another URL",
      localArgs(s"$LocalUrl\nhttp://t14evil.example:80"),
      "t14evil"
    ),
    ("local: trailing newline", localArgs(s"$LocalUrl\n"), "59999"),
    ("aws: newline then another URL", awsArgs(s"$AwsUrl\nhttps://t14evil.example"), "t14evil"),
    ("aws: trailing newline", awsArgs(s"$AwsUrl\n"), "abc123defg"),
    ("local: @ userinfo", localArgs("http://t14evil@127.0.0.1:59999"), "t14evil"),
    (
      "aws: @ userinfo",
      awsArgs("https://t14evil@abc123defg.execute-api.us-east-2.amazonaws.com"),
      "t14evil"
    ),
    ("local: a space", localArgs(s"$LocalUrl t14evil"), "t14evil"),
    ("aws: a space", awsArgs(s"$AwsUrl t14evil"), "t14evil"),
    ("local: ? query", localArgs(s"$LocalUrl?t14evil=1"), "t14evil"),
    ("aws: ? query", awsArgs(s"$AwsUrl?t14evil=1"), "t14evil"),
    ("local: # fragment", localArgs(s"$LocalUrl#t14evil"), "t14evil"),
    ("aws: # fragment", awsArgs(s"$AwsUrl#t14evil"), "t14evil"),
    ("local: a tab", localArgs(s"$LocalUrl\tt14evil"), "t14evil"),
    ("local: carriage return", localArgs(s"$LocalUrl\rt14evil"), "t14evil"),
    (
      "aws: http:// scheme",
      awsArgs("http://t14evilab.execute-api.us-east-2.amazonaws.com"),
      "t14evilab"
    ),
    ("aws: multi-line --git-sha", awsArgs(sha = s"$Sha\n$OtherSha"), OtherSha),
    ("aws: --git-sha with trailing newline", awsArgs(sha = s"$Sha\n"), Sha),
    ("aws: upper-case --git-sha", awsArgs(sha = Sha.toUpperCase), Sha.toUpperCase),
    (
      "local: multi-line --api-key-env",
      localArgs(keyEnvName = Some("SCHOLARCHAIN_SMOKE_API_KEY\nT14EVIL_NAME")),
      "T14EVIL_NAME"
    ),
    (
      "aws: multi-line --api-key-env",
      awsArgs(keyEnvName = Some("SCHOLARCHAIN_SMOKE_API_KEY\nT14EVIL_NAME")),
      "T14EVIL_NAME"
    ),
    (
      "local: lower-case --api-key-env",
      localArgs(keyEnvName = Some("t14evil_key_name")),
      "t14evil"
    ),
    (
      "local: --api-key-env with a dash",
      localArgs(keyEnvName = Some("T14EVIL-NAME")),
      "T14EVIL-NAME"
    ),
    ("local: --api-key-env leading digit", localArgs(keyEnvName = Some("9T14EVIL")), "9T14EVIL")
  )

  hostile.foreach { case (label, args, secretPart) =>
    test(s"smoke-test.sh refuses $label (exit 2, nothing sent, value not echoed)") {
      val sb = newSandbox("smoke-args")
      val r = runScript(sb, "smoke-test.sh", args, keyEnv)
      assertEquals(r.exit, 2, s"$label accepted\n${r.describe}")
      assert(r.stdout.contains("STEP arguments FAIL exit=2"), r.describe)
      assert(!r.all.contains(secretPart), s"the refusal echoes the value\n${r.describe}")
      assert(!r.all.contains(FakeKey), s"the key was printed\n${r.describe}")
      assertEquals(sb.calls("curl"), Vector.empty)
      assertEquals(sb.calls("aws"), Vector.empty)
    }
  }

  test("smoke-test.sh accepts the valid URLs (aws and local, --dry-run, nothing sent)") {
    Vector(
      awsArgs(),
      awsArgs(keyEnvName = Some("SCHOLARCHAIN_SMOKE_API_KEY")),
      localArgs(),
      localArgs("http://localhost:8080")
    ).foreach { args =>
      val sb = newSandbox("smoke-args-ok")
      val r = runScript(sb, "smoke-test.sh", args :+ "--dry-run", keyEnv)
      assertEquals(r.exit, 0, r.describe)
      assert(r.lines.exists(_.startsWith("STEP arguments OK")), r.describe)
      assertEquals(sb.calls("curl"), Vector.empty)
      assertEquals(sb.calls("aws"), Vector.empty)
    }
  }

  // ----------------------------------------------------------------------------------------------
  // Static pins: the whole-string check gates both URL branches; no refusal echoes a value.
  // ----------------------------------------------------------------------------------------------

  private lazy val script: String = readRel("scripts/smoke-test.sh")

  private lazy val argumentsBlock: String = {
    val from = script.indexOf("sc_step arguments")
    val to = script.indexOf("sc_step tools")
    assert(from >= 0 && to > from, "no arguments block")
    script.substring(from, to)
  }

  test("smoke-test.sh: smoke_url_ok gates both --base-url branches with anchored patterns") {
    val fn = """(?s)smoke_url_ok\(\)\s*\{(.*?)\n\}""".r
      .findFirstMatchIn(script)
      .map(_.group(1))
      .getOrElse(fail("no smoke_url_ok function"))
    assert(fn.contains("""[ "${#v}" -ge 1 ] && [ "${#v}" -le 512 ] || return 1"""), fn)
    assert(
      fn.contains(
        "case \"$v\" in *[!ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._~/:-]*) return 1 ;; esac"
      ),
      fn
    )
    assert(fn.contains("[[ $v =~ $re ]]"), fn)
    assert(!fn.contains("grep"), "smoke_url_ok uses a line-based grep")
    // Both branches call it with their own pattern; neither uses a line-based check.
    val aws = """(?s)\n\s*aws\)(.*?);;""".r.findFirstMatchIn(argumentsBlock).map(_.group(1)).get
    val local = """(?s)\n\s*local\)(.*?);;""".r.findFirstMatchIn(argumentsBlock).map(_.group(1)).get
    assert(aws.contains("smoke_url_ok \"$base_url\" \"$SMOKE_AWS_URL_RE\""), aws)
    assert(local.contains("smoke_url_ok \"$base_url\" \"$SMOKE_LOCAL_URL_RE\""), local)
    assert(aws.contains("sc_is_lower_hex \"$git_sha\" 40"), aws)
    assert(!argumentsBlock.contains("grep"), "a line-based grep in the arguments block")
    assert(argumentsBlock.contains("[[ $key_env =~ $SMOKE_KEY_ENV_RE ]]"), argumentsBlock)
    // The patterns are anchored at both ends.
    Vector("SMOKE_AWS_URL_RE", "SMOKE_LOCAL_URL_RE", "SMOKE_KEY_ENV_RE").foreach { n =>
      val v = ("readonly " + n + "='([^']*)'").r
        .findFirstMatchIn(script)
        .map(_.group(1))
        .getOrElse(fail(s"no $n"))
      assert(v.startsWith("^") && v.endsWith("$"), s"$n is not anchored: $v")
    }
  }

  test("smoke-test.sh: no refusal message in the arguments block expands a checked value") {
    val refusals = argumentsBlock.linesIterator
      .filter(l => l.contains("sc_usage_error") || l.contains("sc_fail"))
      .toVector
    assert(refusals.size >= 6, refusals.mkString("\n"))
    refusals.foreach { l =>
      // Only the message (from the refusal call on) is checked; the condition may name the value.
      val at = Vector(l.indexOf("sc_usage_error"), l.indexOf("sc_fail")).filter(_ >= 0).min
      val msg = l.substring(at)
      Vector("$base_url", "${base_url", "$git_sha", "${git_sha", "$v", "${v}", "$question")
        .foreach(x => assert(!msg.contains(x), s"a refusal expands $x: $l"))
      // $key_env is named only by the not-set message (exit 4), after the name was validated.
      if (msg.contains("$key_env") || msg.contains("${key_env"))
        assert(msg.startsWith("sc_fail 4"), l)
    }
  }
}
