package scholarchain.tests.infra

import munit.FunSuite

/**
 * T12-1 amendment: scripts/deploy.sh, scripts/rollback.sh and scripts/cleanup.sh are never executed
 * (no ProcessBuilder, no `bash -n`, no sourcing). They are read as text only. The same structural
 * checks also run on the three executable scripts and on scripts/lib/common.sh.
 */
class GuardedScriptsStaticSuite extends FunSuite {
  import InfraSupport.*

  private val all = Vector(
    "plan.sh",
    "deploy.sh",
    "rollback.sh",
    "smoke-test.sh",
    "run-bounded-pipeline.sh",
    "cleanup.sh",
    // T13-1 item 7: the four Phase 13 scripts (I13-2).
    "check.sh",
    "package.sh",
    "run-experiment.sh",
    "archive-evidence.sh"
  )

  private def src(name: String): String = readRel(s"scripts/$name")

  private def code(name: String): Vector[(Int, String)] = codeLines(src(name))

  /** Code lines (comment lines removed) matching `re`, as "line: text". */
  private def hits(name: String, re: String): Vector[String] =
    code(name).filter { case (_, l) => re.r.findFirstIn(l).nonEmpty }.map { case (n, l) =>
      s"scripts/$name:$n: ${l.trim}"
    }

  private val SourceLine = """. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh""""

  all.foreach { s =>
    test(s"$s: strict mode, then lib/common.sh, then argument parsing with --help and --dry-run") {
      val lines = code(s).map(_._2.trim)
      val strict = lines.indexOf("set -Eeuo pipefail")
      val source = lines.indexWhere(_ == SourceLine)
      assert(strict >= 0, s"$s has no 'set -Eeuo pipefail' code line")
      assert(source > strict, s"$s does not source lib/common.sh after strict mode")
      val text = src(s)
      assertEquals(text.linesIterator.next(), "#!/usr/bin/env bash", s)
      assert(text.contains("# end of help"), s"$s help block has no '# end of help' end")
      assert(
        """-h \| --help\) sc_usage; exit 0 ;;""".r.findFirstIn(text).nonEmpty,
        s"$s has no --help case"
      )
      assert(
        """--dry-run\) SC_DRY_RUN=1; shift ;;""".r.findFirstIn(text).nonEmpty,
        s"$s has no --dry-run case"
      )
      assert(!text.linesIterator.exists(_.matches("""^\s*read\s.*""")), s"$s prompts with read")
    }
  }

  test("lib/common.sh: refuses bash older than 4, redacts 12-digit IDs, ERR trap fails loudly") {
    val c = readRel("scripts/lib/common.sh")
    assert(c.contains("""if [ "${BASH_VERSINFO[0]:-0}" -lt 4 ]; then"""), "no bash 4 check")
    assert(c.contains("trap 'sc_on_err $? $LINENO' ERR"), "no ERR trap")
    assert(c.contains("<account-redacted>") && c.contains("<secret-redacted>"), "no redaction")
  }

  // ----------------------------------------------------------------------------------------------
  // Terraform: only cleanup.sh applies, and only saved destroy plans; nothing auto-approves.
  // ----------------------------------------------------------------------------------------------

  test("deploy.sh and rollback.sh contain no Terraform call at all") {
    Vector("deploy.sh", "rollback.sh").foreach { s =>
      val h = hits(s, """(^|[\s;&|(`"$])terraform(\s|$|")""")
      assert(h.isEmpty, s"Terraform call in $s:\n${h.mkString("\n")}")
    }
  }

  test("no script passes -auto-approve, and no script runs a terraform destroy subcommand") {
    all.foreach { s =>
      // An argument -auto-approve / --auto-approve; plan.sh's own refusal pattern is not one.
      val auto = hits(s, """(^|[\s"'=])-{1,2}auto-approve\b""")
      assert(auto.isEmpty, auto.mkString("\n"))
      val destroySub = hits(s, """terraform\s[^#]*\sdestroy(\s|$)""")
      assert(destroySub.isEmpty, destroySub.mkString("\n"))
    }
  }

  test("only cleanup.sh has an apply call, and plan.sh, smoke-test.sh and the pipeline have none") {
    Vector("plan.sh", "deploy.sh", "rollback.sh", "smoke-test.sh", "run-bounded-pipeline.sh")
      .foreach { s =>
        val h = hits(s, """terraform\b.*\bapply\b""")
        assert(h.isEmpty, s"apply in $s:\n${h.mkString("\n")}")
      }
    val c = hits("cleanup.sh", """terraform\b.*\bapply\b""")
    assertEquals(c.size, 1, c.mkString("\n"))
    assert(
      c.head.contains("""apply -input=false -no-color "$plans_abs/cleanup-$r.tfplan""""),
      c.head
    )
  }

  // ----------------------------------------------------------------------------------------------
  // deploy.sh
  // ----------------------------------------------------------------------------------------------

  test("deploy.sh: never a latest tag; the image tag is the validated full 40-hex Git SHA") {
    val latest = hits("deploy.sh", """(?i)latest""")
    assert(latest.isEmpty, latest.mkString("\n"))
    val text = src("deploy.sh")
    assert(
      text.contains("""printf '%s' "$git_sha" | grep -Eq "$SC_SHA40_RE" || sc_usage_error"""),
      "the --git-sha value is not checked against SC_SHA40_RE"
    )
    // T14-2 (R-P14-1 M1): the whole-string check must gate that line-based grep.
    assert(
      text.contains(
        """sc_is_lower_hex "$git_sha" 40 && printf '%s' "$git_sha" | grep -Eq "$SC_SHA40_RE" || sc_usage_error"""
      ),
      "the --git-sha value is not checked whole-string with sc_is_lower_hex"
    )
    assert(readRel("scripts/lib/common.sh").contains("readonly SC_SHA40_RE='^[0-9a-f]{40}$'"))
    assert(text.contains("""target_image="$repo_uri:$git_sha""""), "target image is not repo:sha")
    val tags = hits("deploy.sh", """\bdocker (tag|push)\b""").filterNot(_.contains("DRY-RUN"))
    assert(tags.nonEmpty)
    tags.foreach(t =>
      assert(t.trim.endsWith(""""$target_image""""), s"docker tag/push not to the SHA image: $t")
    )
  }

  private val TreeCall = """sc_tree_check "$SC_REPO_ROOT" "$approval""""

  /**
   * T14-1 (replaces the T12 pin of `porcelain=$(git ... status --porcelain)`): IN14-1 moved the
   * clean-tree rule into sc_tree_check (scripts/lib/common.sh; its behaviour is proven in real git
   * repositories by ApprovalTreeCheckSuite). deploy.sh calls it exactly twice: in source-tree, and
   * in the real-run build branch after the image build and before `docker tag`. Each call is
   * followed by an exit-3 refusal, and the HEAD check is unchanged. Same intent as the old pin: the
   * test fails if either clean-tree refusal or the HEAD check is removed or moved.
   */
  test(
    "deploy.sh: refuses a dirty tree (sc_tree_check at source-tree and post-build) and non-HEAD"
  ) {
    val text = src("deploy.sh")
    // The HEAD check literals are unchanged.
    assert(text.contains("""head_sha=$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"""))
    assert(text.contains("""if [ "$head_sha" != "$git_sha" ]; then"""))
    assert(text.contains("""local_check_failed 3 "REFUSED: --git-sha $git_sha is not HEAD"""))
    val lines = code("deploy.sh").map(_._2.trim)
    def at(s: String, from: Int = 0): Int = lines.indexWhere(_.contains(s), from)
    // Exactly two calls, each capturing its status.
    val calls = lines.indices.filter(i => lines(i).contains("sc_tree_check")).toVector
    assertEquals(
      calls.map(lines(_)),
      Vector(TreeCall + " || tree_rc=$?", TreeCall + " || post_rc=$?"),
      "sc_tree_check must be called exactly twice (source-tree, post-build)"
    )
    val (c1, c2) = (calls(0), calls(1))
    // 1. source-tree: the call, the exit-3 refusal, then the HEAD check, all inside the step.
    val tree = at("sc_step source-tree")
    val swo1 = at("sc_step prerequisite-swo1")
    assert(tree >= 0 && tree < c1 && c1 < swo1, s"source-tree $tree, call $c1, swo1 $swo1")
    assertEquals(lines(c1 + 1), """if [ "$tree_rc" -ne 0 ]; then""")
    val is3 = at("""if [ "$tree_rc" -eq 3 ]; then""", c1)
    assert(is3 > c1 && is3 < swo1, s"no exit-3 branch after the source-tree call: $is3")
    assert(
      lines(is3 + 1).startsWith("""local_check_failed 3 "REFUSED: the source tree is dirty"""),
      lines(is3 + 1)
    )
    // A git failure is not an accept either: it fails with exit 1.
    assertEquals(lines(is3 + 2), "else")
    assert(lines(is3 + 3).startsWith("""local_check_failed 1 "cannot inspect the source tree"""))
    val headIf = at("""if [ "$head_sha" != "$git_sha" ]; then""", tree)
    assert(c1 < headIf && headIf < swo1, s"HEAD check at $headIf, outside source-tree")
    assert(lines(headIf + 1).startsWith("""local_check_failed 3 "REFUSED: --git-sha $git_sha"""))
    // Both refusals clear tree_ok, and the OK line is printed only when tree_ok is still 1.
    assertEquals(lines.slice(tree, swo1).count(_ == "tree_ok=0"), 2)
    val okIf = at("""if [ "$tree_ok" -eq 1 ]; then""", tree)
    assert(headIf < okIf && okIf < swo1, s"OK gate at $okIf")
    // In a real run local_check_failed is sc_fail (only a dry run continues).
    assert(text.contains("    return 0\n  fi\n  sc_fail \"$code\" \"$@\"\n}"))
    // 2. build, real-run branch: sbt build, tag check, the second call, refusal, then docker tag.
    val build = at("sc_step build ")
    val dryIf = at("""if [ "$SC_DRY_RUN" -eq 1 ]; then""", build)
    val elseB = lines.indexWhere(_ == "else", dryIf)
    val sbtRun = at(
      """sc_run_tee "$SC_TMP/sbt-build.log" env "SCHOLARCHAIN_IMAGE_TAG=$git_sha" sbt -batch dockerLocal""",
      build
    )
    val refCheck = at("""[ "$local_ref" = "$expected_local_ref" ] || sc_fail 1""", build)
    val dockerTag = at("""sc_run docker tag "$local_ref" "$target_image"""", build)
    val image = at("sc_step prerequisite-image")
    val order = Vector(build, dryIf, elseB, sbtRun, refCheck, c2, dockerTag, image)
    assert(order.forall(_ >= 0), s"a post-build line is missing: $order")
    assertEquals(order, order.sorted, "the post-build tree check is not between build and tag")
    assertEquals(lines(c2 + 1), """if [ "$post_rc" -ne 0 ]; then""")
    val fi2 = lines.indexWhere(_ == "fi", c2 + 1)
    val fail2 = at("""sc_fail 3 "REFUSED: the build changed the source tree""", c2)
    assert(c2 < fail2 && fail2 < fi2, s"no exit-3 refusal inside the post_rc branch: $fail2/$fi2")
    // The approval must be unchanged (same state and SHA-256) before the tag.
    assertEquals(
      lines(fi2 + 1),
      """[ "$SC_TREE_STATE" = "$approval_state" ] && [ "$(sc_sha256 "$SC_REPO_ROOT/$approval")" = "$approval_sha256" ] \"""
    )
    assert(
      lines(fi2 + 2).startsWith("""|| sc_fail 3 "REFUSED: the approval $approval changed"""),
      lines(fi2 + 2)
    )
    assertEquals(fi2 + 3, dockerTag, "code between the approval recheck and docker tag")
    // No other status parse in deploy.sh: the only porcelain text is the dry-run print of the -z
    // form, and common.sh runs exactly that form.
    assertEquals(
      lines.filter(_.contains("--porcelain")),
      Vector(
        """sc_show 'DRY-RUN:' git -C "$SC_REPO_ROOT" status --porcelain=v1 -z --untracked-files=all"""
      )
    )
    assert(
      readRel("scripts/lib/common.sh").contains(
        """if ! git -C "$root" status --porcelain=v1 -z --untracked-files=all > "$out" 2> /dev/null; then"""
      ),
      "sc_tree_check no longer runs git status --porcelain=v1 -z --untracked-files=all"
    )
    // The source-tree step comes before any AWS, docker or sbt command.
    val firstAwsStep = at("sc_step aws-context")
    assert(
      tree < firstAwsStep && tree < build,
      s"source-tree at $tree, aws-context at $firstAwsStep, build at $build"
    )
  }

  test(
    "deploy.sh: approval-state and approval-sha256 on the source-tree OK line and in the record"
  ) {
    val lines = code("deploy.sh").map(_._2.trim)
    def at(s: String, from: Int = 0): Int = lines.indexWhere(_.contains(s), from)
    val tree = at("sc_step source-tree")
    val c1 = at(TreeCall, tree)
    val headIf = at("""if [ "$head_sha" != "$git_sha" ]; then""", tree)
    // Only after an accepted tree check: the state from sc_tree_check, the hash of the file.
    val state = lines.indexOf("""approval_state="$SC_TREE_STATE"""")
    val hash = lines.indexOf("""approval_sha256=$(sc_sha256 "$SC_REPO_ROOT/$approval")""")
    assert(c1 < state && state < hash && hash < headIf, s"call $c1 state $state hash $hash")
    assertEquals(lines(state - 1), "else", "the approval state is not set in the accept branch")
    val okIf = at("""if [ "$tree_ok" -eq 1 ]; then""", tree)
    assertEquals(
      lines(okIf + 1),
      """sc_ok "HEAD=$head_sha, clean apart from the approval; approval=$approval approval-state=$approval_state approval-sha256=$approval_sha256""""
    )
    val record = at("sc_step record")
    val recordEnd = at("""} | sc_redact > "$SC_TMP/record.txt"""", record)
    val field =
      at("""echo "approval-sha256=$approval_sha256 approval-state=$approval_state"""", record)
    assert(record < field && field < recordEnd, s"record $record field $field end $recordEnd")
  }

  /** The three `grep -Eq '<ERE>' "<file>"` patterns of deploy.sh applied to `fileVar`. */
  private def configPatterns(fileVar: String): Vector[String] =
    ("""grep -Eq '([^']+)' "\Q""" + fileVar + """\E"""").r
      .findAllMatchIn(src("deploy.sh"))
      .map(_.group(1))
      .toVector

  /** A POSIX ERE of the deploy gate as a Java multi-line regex ([[:space:]] -> [ \t]). */
  private def ere(p: String): scala.util.matching.Regex =
    ("(?m)" + p.replace("[[:space:]]", "[ \\t]")).r

  private val DeployedConfig =
    "modules/services/src/main/resources/scholarchain/services/application.aws.conf"

  /**
   * T13-1 item 1 (replaces the T12 pin "SWO-1 is still missing"): Sv13-1 implemented the aws
   * backend, and I13-2 inverted the source check. deploy.sh now refuses (exit 4) when the Phase 10
   * refusal string RETURNS anywhere in modules/services/src/main, when the deployed configuration
   * source is missing, or when it does not set backend aws, keys-env and container credentials; all
   * of this before the first AWS step. Same strength as the old pin: the test fails if the gate is
   * weakened, reordered, or no longer matches the real services source.
   */
  test("deploy.sh SWO-1 gate (I13-2): refusal string absent and the deployed config checked") {
    val text = src("deploy.sh")
    assert(text.contains("""readonly SWO1_REFUSAL="backend aws is not wired""""))
    assert(text.contains(s"""readonly DEPLOYED_CONFIG_SOURCE="$DeployedConfig""""))
    assert(text.contains("""config_src="$SC_REPO_ROOT/$DEPLOYED_CONFIG_SOURCE""""))
    assert(text.contains("""services_src="$SC_REPO_ROOT/modules/services/src/main""""))
    val lines = code("deploy.sh").map(_._2.trim)
    def at(s: String): Int = lines.indexWhere(_.contains(s))
    val step = at("sc_step prerequisite-swo1")
    val noDir = at("""if [ ! -d "$services_src" ]; then""")
    val refusal = at("""elif grep -rqF "$SWO1_REFUSAL" "$services_src"; then""")
    val noFile = at("""elif [ ! -f "$config_src" ]; then""")
    val backend = at("""backend[[:space:]]*=[[:space:]]*"aws"' "$config_src"; then""")
    val keys =
      at("""keys-env[[:space:]]*=[[:space:]]*"SCHOLARCHAIN_API_KEY_HASHES"' "$config_src"; then""")
    val creds = at("""credentials[[:space:]]*=[[:space:]]*"container"' "$config_src"; then""")
    val decide = at("""if [ -n "$swo1_missing" ]; then""")
    val fail4 = at("""local_check_failed 4 "PREREQUISITE SWO-1 NOT MET: $swo1_missing""")
    val awsContext = at("sc_step aws-context")
    val order =
      Vector(step, noDir, refusal, noFile, backend, keys, creds, decide, fail4, awsContext)
    assert(order.forall(_ >= 0), s"a SWO-1 gate line is missing: $order")
    assertEquals(order, order.sorted, "the SWO-1 gate is out of order or after an AWS step")
    assertEquals(fail4, decide + 1, "the refusal does not directly follow the swo1_missing test")
    // Every branch of the chain sets swo1_missing (no branch can fall through silently).
    Vector(noDir, refusal, noFile, backend, keys, creds).foreach { i =>
      // The refusal branch first looks up where the string is (`where=$(grep -rlF ...)`).
      val body = lines.slice(i + 1, i + 3).takeWhile(l => !l.startsWith("elif") && l != "fi")
      assert(
        body.exists(_.startsWith("swo1_missing=")),
        s"branch at $i sets nothing: ${body.mkString(" | ")}"
      )
    }
    // In a real run local_check_failed is sc_fail (exit 4); only a dry run continues.
    assert(
      text.contains(
        "  if [ \"$SC_DRY_RUN\" -eq 1 ]; then\n    printf 'STEP %s FAIL exit=%s %s\\n'"
      ) && text.contains("    return 0\n  fi\n  sc_fail \"$code\" \"$@\"\n}"),
      "local_check_failed no longer fails a real run"
    )
    // The source today passes the gate: the refusal string is absent from modules/services/src/main.
    val services = path("modules/services/src/main")
    val stream = java.nio.file.Files.walk(services)
    val holders =
      try {
        import scala.jdk.CollectionConverters.*
        stream
          .iterator()
          .asScala
          .filter(java.nio.file.Files.isRegularFile(_))
          .filter(p => read(p).contains("backend aws is not wired"))
          .map(p => repoRoot.relativize(p).toString)
          .toVector
      } finally stream.close()
    assertEquals(holders, Vector.empty, "the SWO-1 refusal is back: deploy.sh refuses (exit 4)")
    // The very patterns deploy.sh uses match the deployed configuration, and reject regressions.
    val ps = configPatterns("$config_src")
    assertEquals(ps.size, 3, s"expected the backend, keys-env and credentials patterns: $ps")
    val conf = readRel(DeployedConfig)
    ps.foreach(p => assert(ere(p).findFirstIn(conf).nonEmpty, s"$DeployedConfig fails '$p'"))
    val regressions = Vector(
      conf.replace("backend = \"aws\"", "backend = \"local-fixture\""),
      conf.replace("backend = \"aws\"", "# backend = \"aws\""),
      conf.replace("keys-env = \"SCHOLARCHAIN_API_KEY_HASHES\"", "keys = []"),
      conf.replace("credentials = \"container\"", "credentials = \"profile\"")
    )
    regressions.foreach { bad =>
      assert(bad != conf, "a regression fixture did not change the configuration")
      assert(ps.exists(p => ere(p).findFirstIn(bad).isEmpty), s"a regression passes the gate")
    }
    // The image check (prerequisite-image) applies the same three patterns to the staged file.
    assertEquals(configPatterns("$SC_TMP/application.conf"), ps)
  }

  test("the deployed configuration path agrees: DockerLocal, Dockerfile, deploy.sh, runtime") {
    val target = "/app/config/application.conf"
    assert(src("deploy.sh").contains(s"""readonly SERVICES_CONFIG_PATH="$target""""))
    val docker = readRel("project/DockerLocal.scala")
    assert(docker.contains(s"\"$DeployedConfig\""), "DockerLocal stages another source")
    assert(docker.contains(s"""val ServicesConfigTarget = "$target""""))
    val dockerfile = readRel("docker/services/Dockerfile")
    assert(dockerfile.contains(s"application.conf $target"), "the Dockerfile copies elsewhere")
    assert(dockerfile.contains(s"ENV SCHOLARCHAIN_SERVICES_CONFIG=$target"))
    val v = variable("runtime", "services_config_path").getOrElse(fail("no services_config_path"))
    assertEquals(attr(v.body, "default"), Some(s"\"$target\""))
  }

  /**
   * T13-1 item 7: the readiness gate of the task-definitions step reads the revision's docker
   * labels (describe-task-definition only) and refuses a desired count above 0 unless
   * services-backend-ready is "true" and git-sha is --git-sha; both checks come before the reuse
   * branch, so a reused revision cannot skip them.
   */
  test("deploy.sh task-definitions: readiness labels gate every role above 0, before reuse") {
    val text = src("deploy.sh")
    assert(text.contains("""readonly READY_LABEL="org.scholarchain.services-backend-ready""""))
    assert(text.contains("""readonly SHA_LABEL="org.scholarchain.git-sha""""))
    val lines = code("deploy.sh").map(_._2.trim)
    val start = lines.indexWhere(_.startsWith("sc_step task-definitions "))
    val end = lines.indexWhere(_ == "sc_ok", start)
    val step = lines.slice(start, end + 1)
    def at(p: String => Boolean): Int = step.indexWhere(p)
    val readyRead = at(_.startsWith("ready_label=$(printf '%s' \"$td_json\" | jq -r"))
    val shaRead = at(_.startsWith("sha_label=$(printf '%s' \"$td_json\" | jq -r"))
    val gate = at(_ == """if [ "${desired[$role]}" -gt 0 ]; then""")
    val readyCheck = at(_ == """[ "$ready_label" = "true" ] \""")
    val shaCheck = at(_ == """[ "$sha_label" = "$git_sha" ] \""")
    val reuse = at(_ == """if [ "$old_image" = "$target_image" ]; then""")
    val order = Vector(readyRead, shaRead, gate, readyCheck, shaCheck, reuse)
    assert(
      order.forall(_ >= 0),
      s"a readiness gate line is missing: $order\n${step.mkString("\n")}"
    )
    assertEquals(order, order.sorted, step.mkString("\n"))
    Vector(readyCheck, shaCheck).foreach { i =>
      assert(step(i + 1).startsWith("|| sc_fail 4 \"PREREQUISITE SWO-1: "), step(i + 1))
    }
    assert(step(readyRead).contains("""--arg k "$READY_LABEL""""), step(readyRead))
    assert(step(readyRead).contains(""".dockerLabels[$k] // "absent""""), step(readyRead))
    assert(step(shaRead).contains("""--arg k "$SHA_LABEL""""), step(shaRead))
    // Still describe-task-definition only (no tag or registration call), one assignment of new_td.
    val ecsOps = """aws ecs ([a-z-]+)""".r.findAllMatchIn(step.mkString("\n")).map(_.group(1))
    assertEquals(ecsOps.toVector, Vector("describe-task-definition"))
    // The labels deploy.sh reads are the ones runtime/ecs.tf registers.
    val ecs = stripComments(readRel("infra/terraform/runtime/ecs.tf"))
    assert(
      ecs.contains(
        "\"org.scholarchain.services-backend-ready\" = tostring(var.services_backend_ready)"
      ),
      "ecs.tf has no services-backend-ready docker label"
    )
    assert(
      """"org\.scholarchain\.git-sha"\s*=\s*var\.image_tag\n""".r.findFirstIn(ecs).nonEmpty,
      "ecs.tf has no git-sha docker label from var.image_tag"
    )
    val ready = variable("runtime", "services_backend_ready").getOrElse(fail("no variable"))
    assertEquals(attr(ready.body, "default"), Some("false"))
    val out = blocks("output").find(b => b.root == "runtime" && b.tpe == "services_backend_ready")
    assertEquals(out.flatMap(o => attr(o.body, "value")), Some("var.services_backend_ready"))
  }

  test("deploy.sh: --runtime-plan-sha256 (64-hex) and the Git SHA must be in the approval") {
    val text = src("deploy.sh")
    assert(
      text.contains("""--runtime-plan-sha256) sc_need_value "$@"; plan_sha="$2"; shift 2 ;;""")
    )
    val lines = code("deploy.sh").map(_._2.trim)
    def at(s: String): Int = lines.indexWhere(_.contains(s))
    val missing = at("""[ -n "$plan_sha" ] || sc_usage_error "missing --runtime-plan-sha256""")
    val approval = at("""sc_check_approval "$approval"""")
    // T14-2 (R-P14-1 M1): the whole-string sc_is_lower_hex check must gate the line-based grep.
    val hex = at(
      """sc_is_lower_hex "$plan_sha" 64 && printf '%s' "$plan_sha" | grep -Eq '^[0-9a-f]{64}$' || sc_usage_error"""
    )
    // T14-1: IN14-1 moved the two fixed-string greps into sc_approval_binding (common.sh); its
    // behaviour is proven by ApprovalTreeCheckSuite. The call and its exit-3 refusal stay in order.
    // T14-2 (R-P14-1 m2, IN14-2): exactly two calls. The first before source-tree; the second in the
    // real-run build branch after the local-ref check and before the post-build tree check, the
    // approval SHA-256 comparison and docker tag. Removing either call fails this test.
    val bindingCalls = lines.filter(_.contains("sc_approval_binding"))
    assertEquals(
      bindingCalls,
      Vector(
        """sc_approval_binding "$approval" "$plan_sha" "$git_sha" || binding_rc=$?""",
        """sc_approval_binding "$approval" "$plan_sha" "$git_sha" || post_bind_rc=$?"""
      ),
      "sc_approval_binding must be called exactly twice (pre-check and post-build recheck)"
    )
    val binding = lines.indexOf(bindingCalls.head)
    val postBinding = lines.indexOf(bindingCalls(1))
    val buildStep = at("sc_step build ")
    val runTee = at("""sc_run_tee "$SC_TMP/sbt-build.log" env "SCHOLARCHAIN_IMAGE_TAG=$git_sha"""")
    val localRef = at("""[ "$local_ref" = "$expected_local_ref" ] || sc_fail 1""")
    val postRefused = at("""[ "$post_bind_rc" -eq 0 ] || sc_fail 3 "REFUSED:""")
    def from(s: String, i: Int): Int = lines.indexWhere(_.contains(s), i)
    val postTree = from("""sc_tree_check "$SC_REPO_ROOT" "$approval" || post_rc=$?""", 0)
    val shaCompare =
      from("""[ "$(sc_sha256 "$SC_REPO_ROOT/$approval")" = "$approval_sha256" ]""", 0)
    val dockerTag = from("""sc_run docker tag "$local_ref" "$target_image"""", 0)
    val postOrder =
      Vector(buildStep, runTee, localRef, postBinding, postRefused, postTree, shaCompare, dockerTag)
    assert(postOrder.forall(_ >= 0), s"a post-build binding line is missing: $postOrder")
    assertEquals(postOrder, postOrder.sorted, "post-build binding order")
    assertEquals(lines(postBinding - 1), "post_bind_rc=0")
    assertEquals(postRefused, postBinding + 1, "the exit-3 refusal does not follow the recheck")
    // The recheck sits in the real-run branch (after `else`), not in the dry-run branch.
    val elseLine = lines.indexWhere(_ == "else", buildStep)
    assert(elseLine > buildStep && elseLine < runTee && runTee < postBinding, "not in real-run")
    val refused = at("""[ "$binding_rc" -eq 0 ] || sc_fail 3 "REFUSED: $SC_BINDING_REASON"""")
    val tree = at("sc_step source-tree")
    val order = Vector(missing, approval, hex, binding, refused, tree)
    assert(order.forall(_ >= 0), s"an approval-binding line is missing: $order")
    assertEquals(order, order.sorted)
    assertEquals(lines(binding - 1), "binding_rc=0")
    assertEquals(refused, binding + 1, "the exit-3 refusal does not directly follow the binding")
    // The function itself: both values must be non-empty and found as fixed strings, else 3.
    val common = codeLines(readRel("scripts/lib/common.sh")).map(_._2.trim)
    val fStart = common.indexOf("sc_approval_binding() {")
    val fEnd = common.indexOf("}", fStart)
    assert(fStart >= 0 && fEnd > fStart, "no sc_approval_binding function in common.sh")
    val body = common.slice(fStart, fEnd + 1)
    assert(body.contains("""if [ -z "$plan" ] || ! grep -qF -- "$plan" "$f"; then"""), body)
    assert(body.contains("""if [ -z "$sha" ] || ! grep -qF -- "$sha" "$f"; then"""), body)
    assertEquals(body.count(_ == "return 3"), 2, body.mkString("\n"))
    // T14-2 (R-P14-1 M1): whole-string hex checks run before any grep and refuse with 3.
    val plHex = body.indexWhere(_.contains("""if ! sc_is_lower_hex "$plan" 64; then"""))
    val shHex = body.indexWhere(_.contains("""elif ! sc_is_lower_hex "$sha" 40; then"""))
    val hexRefuse = body.indexOf("""[ -z "$SC_BINDING_REASON" ] || return 3""")
    val firstGrep = body.indexWhere(_.contains("grep -qF"))
    assert(plHex >= 0 && plHex < shHex && shHex < hexRefuse && hexRefuse < firstGrep, body)
    // The approval file is searched, never printed (deploy.sh and the function).
    val printsApproval =
      hits("deploy.sh", """(cat|head|tail|less|more)\s+[^|]*\$SC_REPO_ROOT/\$approval""")
    assertEquals(printsApproval, Vector.empty)
    val printsInFunction =
      body.filter(l =>
        """\b(cat|head|tail|less|more|printf|echo)\b[^|]*"\$f"""".r.findFirstIn(l).nonEmpty
      )
    assertEquals(printsInFunction, Vector.empty)
  }

  test("deploy.sh build: SCHOLARCHAIN_IMAGE_TAG=$git_sha sbt -batch dockerLocal, tag checked") {
    val text = src("deploy.sh")
    assert(
      text.contains(
        """sc_run_tee "$SC_TMP/sbt-build.log" env "SCHOLARCHAIN_IMAGE_TAG=$git_sha" sbt -batch dockerLocal"""
      )
    )
    assert(text.contains("""expected_local_ref="scholarchain-services:$git_sha""""))
    assert(
      text.contains(
        """[ "$local_ref" = "$expected_local_ref" ] || sc_fail 1 "the build tagged $local_ref"""
      )
    )
    // B13-2: the build interface accepts exactly that variable and only a 40-hex value.
    val docker = readRel("project/DockerLocal.scala")
    assert(
      docker.contains("SCHOLARCHAIN_IMAGE_TAG"),
      "DockerLocal no longer reads the tag variable"
    )
    assert(docker.contains("[0-9a-f]{40}"), "DockerLocal no longer restricts the tag to 40-hex")
  }

  test("deploy.sh: IMAGE-DIGEST from ecr describe-images, compared with every running task") {
    val text = src("deploy.sh")
    val lines = code("deploy.sh").map(_._2.trim)
    def at(s: String): Int = lines.indexWhere(_.contains(s))
    val capture =
      at("""sc_capture image_digest "sha256:<dry-run-digest>" aws ecr describe-images""")
    assert(capture >= 0, "the digest is not read with ecr describe-images")
    assert(lines(capture + 1).contains("""--query 'imageDetails[0].imageDigest'"""))
    val shape =
      at("""printf '%s' "$image_digest" | grep -Eq '^sha256:[0-9a-f]{64}$' || sc_fail 1""")
    val printed = at("""echo "IMAGE-DIGEST $git_sha $image_digest"""")
    val verify = at("sc_step verify")
    val compare = at("""[ "$tdig" = "$image_digest" ] || sc_fail 1""")
    val order = Vector(capture, shape, printed, verify, compare)
    assert(order.forall(_ >= 0), s"$order")
    assertEquals(order, order.sorted)
    assert(text.contains("containers[?name=='$SC_CONTAINER_NAME'] | [0].imageDigest]"))
    // Record fields: plan checksum, digest, and per role revision, desired and running counts.
    Vector(
      """echo "runtime-plan-sha256=$plan_sha"""",
      """echo "image=$target_image image-digest=$image_digest"""",
      "echo \"DEPLOYED $role task-definition=${verified_td[$role]:-${new_td[$role]}} image=$target_image image-digest=$image_digest desired=${desired[$role]} running=${verified_tasks[$role]:-unknown}\""
    ).foreach(f => assert(text.contains(f), s"record field missing: $f"))
    assert(text.contains("""} | sc_redact > "$SC_TMP/record.txt""""), "the record is not redacted")
  }

  test("cleanup.sh preservation: PRESERVE lines in the list and delete runs; state kept") {
    val text = src("cleanup.sh")
    val lines = code("cleanup.sh").map(_._2.trim)
    def at(s: String, from: Int = 0): Int = lines.indexWhere(_.contains(s), from)
    val inventory = at("sc_step inventory")
    val preservation = at("sc_step preservation")
    val callPrint = at("print_preservation", preservation)
    val plans = at("sc_step destroy-plans")
    assert(inventory >= 0 && inventory < preservation && preservation < callPrint)
    assert(callPrint < plans, "preservation is not printed before the destroy plans")
    val delete = at("sc_step delete ")
    val callInDelete = at("print_preservation", delete)
    val apply = lines.indexWhere(l => """terraform\b.*\bapply\b""".r.findFirstIn(l).nonEmpty)
    assert(delete >= 0 && delete < callInDelete && callInDelete < apply, "delete run order")
    Vector("state", "plans:", "logs:", "reports:", "revisions:").foreach { k =>
      assert(text.contains(s"""echo "PRESERVE $k"""), s"no PRESERVE $k line")
    }
    assert(text.contains("echo \"STATE-PRESERVED $r infra/terraform/$r/terraform.tfstate\""))
    // No state file is ever removed or moved by the script.
    val stateRm = hits("cleanup.sh", """\b(rm|mv|unlink|truncate)\b[^#]*tfstate""")
    assertEquals(stateRm, Vector.empty)
    // The ACTIVE revision inventory is read-only (list-task-definitions only; no deregister).
    val ecs = """aws ecs ([a-z-]+)""".r.findAllMatchIn(text).map(_.group(1)).toSet
    assertEquals(ecs, Set("list-clusters", "list-task-definitions"))
    Vector("deregister-task-definition", "delete-task-definitions").foreach { w =>
      assertEquals(hits("cleanup.sh", w), Vector.empty, w)
    }
  }

  test("deploy.sh: desired counts are explicit for all six roles and capped at 2 (P8)") {
    val text = src("deploy.sh")
    assert(text.contains("""sc_is_int "$n" && [ "$n" -le 2 ] || sc_usage_error"""))
    assert(
      text.contains("""sc_usage_error "--desired-counts must name every role; missing $role"""")
    )
  }

  test(
    "deploy.sh and rollback.sh: no task-definition registration in code lines (H12-E5, HD-16)"
  ) {
    val deployForbidden =
      Vector(
        "register-task-definition",
        "RegisterTaskDefinition",
        "--cli-input-json",
        "--include TAGS"
      )
    deployForbidden.foreach { w =>
      val h = hits("deploy.sh", "(?i)" + java.util.regex.Pattern.quote(w))
      assert(h.isEmpty, s"'$w' in deploy.sh code:\n${h.mkString("\n")}")
    }
    Vector("register-task-definition", "RegisterTaskDefinition").foreach { w =>
      val h = hits("rollback.sh", "(?i)" + java.util.regex.Pattern.quote(w))
      assert(h.isEmpty, s"'$w' in rollback.sh code:\n${h.mkString("\n")}")
    }
  }

  test(
    "deploy.sh task-definitions: reuse only when the image is the target, else sc_fail 4 (HD-16)"
  ) {
    val lines = code("deploy.sh").map(_._2.trim)
    val start = lines.indexWhere(_.startsWith("sc_step task-definitions "))
    assert(start >= 0, "deploy.sh has no task-definitions step")
    val end = lines.indexWhere(_ == "sc_ok", start)
    assert(end > start, "the task-definitions step has no sc_ok end")
    val step = lines.slice(start, end + 1)
    val body = step.mkString("\n")
    // The reuse branch: same image -> keep the current revision and continue.
    val reuseIf = step.indexOf("""if [ "$old_image" = "$target_image" ]; then""")
    assert(reuseIf >= 0, body)
    assertEquals(step(reuseIf + 1), """new_td[$role]="$td"""", body)
    val cont = step.indexOf("continue", reuseIf)
    val fi = step.indexOf("fi", reuseIf)
    assert(cont > reuseIf && fi == cont + 1, s"reuse branch does not end with continue; fi:\n$body")
    // Directly after the reuse branch (comments excluded): the exit-4 refusal, then the loop end.
    val refusal = step(fi + 1)
    assert(refusal.startsWith("sc_fail 4 \"PREREQUISITE: "), s"not an exit-4 refusal: $refusal")
    assert(
      refusal.contains("not $target_image") &&
        refusal.contains("apply the runtime root with image_tag=$git_sha") &&
        refusal.contains("HD-16") &&
        refusal.contains("deploy.sh does not register task definitions"),
      refusal
    )
    assertEquals(step(fi + 2), "done", s"code follows the exit-4 refusal inside the loop:\n$body")
    // The step assigns new_td only in the reuse branch, and runs no ECS call other than describe.
    assertEquals(step.count(_.contains("new_td[$role]=")), 1, body)
    val ecsOps = """aws ecs ([a-z-]+)""".r.findAllMatchIn(body).map(_.group(1)).toVector
    assertEquals(ecsOps, Vector("describe-task-definition"), body)
  }

  // ----------------------------------------------------------------------------------------------
  // rollback.sh
  // ----------------------------------------------------------------------------------------------

  test(
    "rollback.sh: no delete, deregister, batch-delete or register-task-definition, no count change"
  ) {
    Vector("delete", "batch-delete", "register-task-definition", "--desired-count")
      .foreach { w =>
        val h = hits("rollback.sh", java.util.regex.Pattern.quote(w))
        assert(h.isEmpty, s"'$w' in rollback.sh:\n${h.mkString("\n")}")
      }
    // T13-1: I13-1 added an exit-4 explanation that names a revision "deregistered by the human".
    // The word may appear only inside an sc_fail/sc_warn/sc_info message, never as an operation:
    // no deregister-* form and no line that both calls aws and mentions deregister.
    val dereg = hits("rollback.sh", "(?i)deregister")
    dereg.foreach { h =>
      val l = h.dropWhile(_ != ' ').trim
      assert(
        """^(sc_fail \d+|sc_warn|sc_info) """".r.findFirstIn(l).nonEmpty && !l.contains("aws "),
        s"'deregister' outside a message in rollback.sh: $h"
      )
    }
    assertEquals(hits("rollback.sh", """deregister-[a-z-]+"""), Vector.empty)
    val updates = hits("rollback.sh", """update-service""")
    assert(updates.nonEmpty)
    assert(src("rollback.sh").contains("""--task-definition "${new_td[$role]}" \"""))
  }

  // ----------------------------------------------------------------------------------------------
  // cleanup.sh
  // ----------------------------------------------------------------------------------------------

  test("cleanup.sh: caller check (agent markers, --i-am-the-human) precedes every command") {
    val text = src("cleanup.sh")
    assert(
      text.contains(
        "CLAUDE* | ANTHROPIC_* | AGENT_TYPE | AGENT_ID | SCHOLARCHAIN_AGENT | CI | GITHUB_ACTIONS) markers="
      ),
      "the agent-marker list changed"
    )
    assert(text.contains("""[ "$human_flag" -eq 1 ] || sc_fail 3"""))
    assert(text.contains("--i-am-the-human) human_flag=1; shift ;;"))
    assert(
      text.contains("""--confirm-plan-checksum) sc_need_value "$@"; confirm="$2"; shift 2 ;;""")
    )
    val lines = code("cleanup.sh").map(_._2)
    val check = lines.indexWhere(_.contains("sc_step caller-check"))
    val firstCmd = lines.indexWhere(l =>
      """\b(sc_run|sc_run_tee|sc_capture|sc_try_capture) """.r.findFirstIn(l).nonEmpty
    )
    assert(check >= 0 && check < firstCmd, s"caller-check at $check, first command at $firstCmd")
  }

  test("cleanup.sh: lists (destroy plans, manifest, checksum) and stops before any apply") {
    val lines = code("cleanup.sh").map(_._2)
    val listStart = lines.indexWhere(_.contains("""if [ "$mode" = "list" ]; then"""))
    val destroyPlan = lines.indexWhere(_.contains("""plan_args=(-destroy -input=false"""))
    val printSha = lines.indexWhere(_.contains("""echo "CLEANUP-PLAN-SHA256 $manifest_sha""""))
    val stopExit = lines.indexWhere(_.contains("""sc_result_ok "listed ${#planned[@]} root(s)"""))
    val apply = lines.indexWhere(l => """terraform\b.*\bapply\b""".r.findFirstIn(l).nonEmpty)
    assert(
      listStart >= 0 && listStart < destroyPlan && destroyPlan < printSha,
      lines.mkString("\n")
    )
    assert(lines(stopExit + 1).trim == "exit 0", "the list run does not exit after listing")
    assert(stopExit < apply, "an apply comes before the list run has stopped")
  }

  test("cleanup.sh: deletes only after terminal, manifest checksum and per-plan checksum checks") {
    val lines = code("cleanup.sh").map(_._2)
    def at(s: String) = lines.indexWhere(_.contains(s))
    val terminal = at("""if [ ! -t 0 ] || [ ! -t 1 ]; then""")
    val noManifest = at("""[ -f "$manifest" ] || sc_fail 3""")
    val age = at("""[ $((now - mtime)) -le "$MANIFEST_MAX_AGE_S" ] || sc_fail 3""")
    val confirm = at("""[ "$actual" = "$confirm" ] || sc_fail 3""")
    val perPlan = at("""[ "$(sc_sha256 "$plans_abs/$file")" = "$sha" ] || sc_fail 3""")
    val blockers = at("""sc_step blockers "re-checked before deleting"""")
    val apply = lines.indexWhere(l => """terraform\b.*\bapply\b""".r.findFirstIn(l).nonEmpty)
    val order = Vector(terminal, noManifest, age, confirm, perPlan, blockers, apply)
    assert(order.forall(_ >= 0), s"a delete-run guard is missing: $order")
    assertEquals(order, order.sorted, "the delete-run guards are not all before the apply")
    assert(src("cleanup.sh").contains("""printf '%s' "$confirm" | grep -Eq '^[0-9a-f]{64}$'"""))
  }

  test("cleanup.sh: never deletes images or bucket objects itself") {
    Vector(
      """s3 rm\b""",
      """delete-object""",
      """batch-delete-image""",
      """delete-repository"""
    )
      .foreach { re =>
        val h =
          hits("cleanup.sh", re).filterNot(_.contains("echo ")).filterNot(_.contains("sc_fail"))
        assert(h.isEmpty, s"cleanup.sh deletes data outside a saved plan:\n${h.mkString("\n")}")
      }
  }

  // ----------------------------------------------------------------------------------------------
  // Executable scripts: no capacity, termination or delete call in their code.
  // ----------------------------------------------------------------------------------------------

  test("smoke-test.sh and run-bounded-pipeline.sh contain no mutating AWS operation") {
    val mutating =
      """\b(terminate-[a-z-]+|run-job-flow|put-managed-scaling-policy|modify-instance-[a-z-]+|add-job-flow-steps|update-service|register-task-definition|delete-[a-z-]+|s3 rm|create-[a-z-]+)\b"""
    Vector("smoke-test.sh", "run-bounded-pipeline.sh").foreach { s =>
      val h = hits(s, mutating)
      assert(h.isEmpty, s"mutating AWS operation in $s:\n${h.mkString("\n")}")
    }
  }
}
