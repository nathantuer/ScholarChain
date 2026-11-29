package scholarchain.tests.infra

import munit.FunSuite

/**
 * T12-1 item 1, scripts/smoke-test.sh run with a recording curl stub (no request ever leaves the
 * machine; the local target URL names a port nothing listens on, and curl is the stub) and an aws
 * stub. The API key is a distinctive fake that contains glob and sed metacharacters; it must never
 * appear in any output, and must reach curl only on standard input.
 */
class SmokeTestScriptSuite extends FunSuite {
  import InfraSupport.*

  private val FakeKey = "t12FAKEkey/9f8e*[stub]&tail-NOT-A-SECRET"
  private val Sha = "0123456789abcdef0123456789abcdef01234567"

  private val localArgs =
    Seq(
      "--target",
      "local",
      "--base-url",
      "http://127.0.0.1:59999",
      "--total-timeout-seconds",
      "60"
    )
  private val awsArgs = Seq(
    "--target",
    "aws",
    "--base-url",
    "https://abc123defg.execute-api.us-east-2.amazonaws.com",
    "--environment",
    "course",
    "--git-sha",
    Sha,
    "--total-timeout-seconds",
    "60"
  )

  private def keyEnv: Map[String, String] = Map("SCHOLARCHAIN_SMOKE_API_KEY" -> FakeKey)

  private def assertKeyNeverPrinted(sb: Sandbox, r: Run): Unit = {
    assert(!r.stdout.contains(FakeKey), s"API key on standard output:\n${r.describe}")
    assert(!r.stderr.contains(FakeKey), s"API key on standard error:\n${r.describe}")
    sb.calls("curl").foreach { c =>
      assert(!c.exists(_.contains(FakeKey)), s"API key on a curl command line: ${show(c)}")
    }
    sb.calls("aws").foreach(c => assert(!c.exists(_.contains(FakeKey)), show(c)))
  }

  private def assertMarkers(r: Run): Unit = {
    val problems = markerProblems("smoke-test.sh", r)
    assert(problems.isEmpty, s"marker protocol: ${problems.mkString("; ")}\n${r.describe}")
  }

  test("smoke-test.sh --help prints the help text and runs no stub") {
    val sb = newSandbox("smoke-help")
    val r = runScript(sb, "smoke-test.sh", Seq("--help"), keyEnv)
    assertEquals(r.exit, 0, r.describe)
    assert(r.stdout.contains("never printed"), r.describe)
    assertEquals(sb.allCalls.values.map(_.size).sum, 0)
  }

  test("smoke-test.sh local target with stubs: every check passes, key only on curl stdin") {
    assume(realJq.nonEmpty, "no jq on this machine for the recording jq stub to pass through to")
    val sb = newSandbox("smoke-local")
    val r = runScript(sb, "smoke-test.sh", localArgs, keyEnv)
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assertKeyNeverPrinted(sb, r)
    Vector("ops-endpoints", "auth-required", "query", "evidence").foreach { s =>
      assert(r.lines.exists(_.startsWith(s"STEP $s OK")), s"step $s not OK\n${r.describe}")
    }
    val stdin = sb.logFile("curl.stdin").getOrElse("")
    assert(stdin.contains(s"Authorization: Bearer $FakeKey"), "the key did not reach curl on stdin")
    val urls = sb.calls("curl").flatMap(_.lastOption)
    assert(urls.nonEmpty)
    assert(urls.forall(_.startsWith("http://127.0.0.1:59999/")), urls.mkString("\n"))
    assertEquals(sb.calls("aws"), Vector.empty)
  }

  test("smoke-test.sh aws target with stubs: ops endpoints 404, revision equals the SHA") {
    assume(realJq.nonEmpty, "no jq on this machine for the recording jq stub to pass through to")
    val sb = newSandbox("smoke-aws")
    val r = runScript(
      sb,
      "smoke-test.sh",
      awsArgs,
      keyEnv ++ Map("STUB_OPS" -> "unrouted", "STUB_IMAGE_SHA" -> Sha)
    )
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assertKeyNeverPrinted(sb, r)
    assertEquals(r.lines.count(_.startsWith("REVISION ")), 6, r.describe)
    assert(!r.all.contains(FakeAccount), s"account ID printed:\n${r.describe}")
    val awsOps = sb.calls("aws").map(_.take(2)).distinct
    assertEquals(
      awsOps.toSet,
      Set(Vector("ecs", "describe-services"), Vector("ecs", "describe-task-definition"))
    )
  }

  test("smoke-test.sh redacts the key when the server reflects it into an error body") {
    assume(realJq.nonEmpty, "no jq on this machine for the recording jq stub to pass through to")
    val sb = newSandbox("smoke-reflect")
    val r = runScript(sb, "smoke-test.sh", localArgs, keyEnv ++ Map("STUB_CURL_MODE" -> "reflect"))
    assertEquals(r.exit, 1, r.describe)
    assert(r.stdout.contains("STEP query FAIL exit=1"), r.describe)
    assert(r.stdout.contains("<secret-redacted>"), r.describe)
    assertMarkers(r)
    assertKeyNeverPrinted(sb, r)
  }

  test("smoke-test.sh --dry-run sends nothing and prints no key") {
    val sb = newSandbox("smoke-dry")
    val r = runScript(sb, "smoke-test.sh", awsArgs :+ "--dry-run", keyEnv)
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assertKeyNeverPrinted(sb, r)
    assertEquals(sb.calls("curl"), Vector.empty)
    assertEquals(sb.calls("aws"), Vector.empty)
    assert(r.lines.exists(_.startsWith("DRY-RUN: curl")), r.describe)
  }

  test("smoke-test.sh fails loudly on a curl transport failure (STEP ... FAIL, non-zero)") {
    val sb = newSandbox("smoke-curlfail")
    val r = runScript(sb, "smoke-test.sh", localArgs, keyEnv ++ Map("STUB_CURL_EXIT" -> "7"))
    assertEquals(r.exit, 1, r.describe)
    assert(r.stdout.contains("STEP ops-endpoints FAIL exit=1"), r.describe)
    assert(r.all.contains("T12 stub transport failure"), r.describe)
    assertMarkers(r)
    assertKeyNeverPrinted(sb, r)
  }

  private val hostileUrls: Vector[(String, String)] = Vector(
    "local" -> "http://127.0.0.1:8080@evil.example",
    "local" -> "http://localhost:8080/../x",
    "local" -> "http://127.0.0.1.evil.example:8080",
    "local" -> "https://127.0.0.1:8080",
    "aws" -> "https://abc123defg.execute-api.us-east-2.amazonaws.com.evil.example",
    "aws" -> "https://abc123defg.execute-api.us-east-1.amazonaws.com",
    "aws" -> "http://abc123defg.execute-api.us-east-2.amazonaws.com",
    "aws" -> "https://abc123defg.execute-api.us-east-2.amazonaws.com/"
  )

  test("smoke-test.sh refuses base URLs that could send the key to another host (exit 2)") {
    val sb = newSandbox("smoke-urls")
    hostileUrls.foreach { case (target, url) =>
      val extra =
        if (target == "aws") Seq("--environment", "course", "--git-sha", Sha) else Seq.empty
      val r =
        runScript(sb, "smoke-test.sh", Seq("--target", target, "--base-url", url) ++ extra, keyEnv)
      assertEquals(r.exit, 2, s"$url accepted\n${r.describe}")
      assertKeyNeverPrinted(sb, r)
    }
    assertEquals(sb.calls("curl"), Vector.empty)
  }

  test("smoke-test.sh refuses to run without the key variable (exit 4), sends nothing") {
    val sb = newSandbox("smoke-nokey")
    val r = runScript(sb, "smoke-test.sh", localArgs)
    assertEquals(r.exit, 4, r.describe)
    assert(r.stdout.contains("STEP arguments FAIL exit=4"), r.describe)
    assertMarkers(r)
    assertEquals(sb.calls("curl"), Vector.empty)
  }

  /**
   * A caller that exports SHELLOPTS=xtrace (a common way to debug a bash script) turns on tracing
   * in the child before its first line. Every assignment and command that holds the key is then
   * traced to standard error. The script says the key is "never printed"; it does not switch
   * tracing off before reading the key.
   */
  test("smoke-test.sh keeps the key out of stderr even when the caller exports SHELLOPTS=xtrace") {
    val sb = newSandbox("smoke-xtrace")
    val r =
      runScript(sb, "smoke-test.sh", awsArgs :+ "--dry-run", keyEnv + ("SHELLOPTS" -> "xtrace"))
    assertKeyNeverPrinted(sb, r)
  }

  // ----------------------------------------------------------------------------------------------
  // T13-1 items 3 and 7: the idempotency step (I13-2; README Phase 13 item 5), stubbed curl that
  // models the OpenAPI IdempotencyKey contract (InfraSupport curl stub, STUB_IDEM modes).
  // ----------------------------------------------------------------------------------------------

  test("smoke-test.sh idempotency: replay with the same key and body, 409 conflict on another") {
    assume(realJq.nonEmpty, "no jq on this machine")
    val sb = newSandbox("smoke-idem")
    val r = runScript(sb, "smoke-test.sh", localArgs, keyEnv)
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assertKeyNeverPrinted(sb, r)
    // Health, readiness, 401s, the bounded query and evidence are all still checked.
    Vector("ops-endpoints", "auth-required", "query", "idempotency", "evidence").foreach { s =>
      assert(r.lines.exists(_.startsWith(s"STEP $s OK")), s"step $s not OK\n${r.describe}")
    }
    val keys = sb.logFile("curl.idempotency-keys").getOrElse("").linesIterator.toVector
    assertEquals(keys.size, 3, s"query, replay and conflict each send the key: $keys")
    assertEquals(keys.distinct.size, 1, "the replay and the conflict must reuse the query's key")
    assert(keys.head.matches("""smoke-\d{8}T\d{6}Z-[0-9a-f]{16}"""), keys.head)
    assert(!keys.head.contains(FakeKey))
    // The conflict body is the question plus the fixed suffix (a different body, same key).
    val posts = sb
      .calls("curl")
      .filter(c => c.contains("POST") && c.exists(_.startsWith("Idempotency-Key: ")))
    assertEquals(posts.size, 3, posts.map(show).mkString("\n"))
    assert(posts(2).exists(_.endsWith("query-conflict.json")), show(posts(2)))
    assert(
      posts.take(2).forall(_.exists(_.endsWith("/query.json"))),
      posts.map(show).mkString("\n")
    )
    // A fresh key per run: a second run never meets the first run's record.
    val r2 = runScript(sb, "smoke-test.sh", localArgs, keyEnv)
    assertEquals(r2.exit, 0, r2.describe)
    val keys2 = sb.logFile("curl.idempotency-keys").getOrElse("").linesIterator.toVector
    assertEquals(keys2.distinct.size, 2, keys2.toString)
  }

  private val idemFailures: Vector[(String, String, String)] = Vector(
    (
      "no Idempotent-Replayed header on the replay",
      "noreplay",
      "no 'Idempotent-Replayed: true' header"
    ),
    ("a replay with another queryId", "otherid", "differs from"),
    ("a conflict marked retryable", "conflictretryable", "retryable is not false"),
    ("a conflicting body accepted (200)", "conflictaccepted", "STEP idempotency FAIL")
  )

  idemFailures.foreach { case (label, mode, message) =>
    test(s"smoke-test.sh idempotency fails (exit 1) on $label") {
      assume(realJq.nonEmpty, "no jq on this machine")
      val sb = newSandbox(s"smoke-idem-$mode")
      val r = runScript(sb, "smoke-test.sh", localArgs, keyEnv + ("STUB_IDEM" -> mode))
      assertEquals(r.exit, 1, r.describe)
      assertMarkers(r)
      assert(r.all.contains(message), s"expected '$message'\n${r.describe}")
      assert(r.lines.exists(_.startsWith("STEP idempotency FAIL exit=1")), r.describe)
      assertKeyNeverPrinted(sb, r)
    }
  }

  test("smoke-test.sh idempotency retries IDEMPOTENCY_IN_PROGRESS (retryable) within the bound") {
    assume(realJq.nonEmpty, "no jq on this machine")
    val sb = newSandbox("smoke-idem-inprogress")
    val r = runScript(sb, "smoke-test.sh", localArgs, keyEnv + ("STUB_IDEM" -> "inprogress"))
    assertEquals(r.exit, 0, r.describe)
    assert(
      r.stdout.contains("replay: IDEMPOTENCY_IN_PROGRESS (retryable); retrying in 3 s"),
      r.describe
    )
    assert(r.lines.exists(_.startsWith("STEP idempotency OK")), r.describe)
  }
}
