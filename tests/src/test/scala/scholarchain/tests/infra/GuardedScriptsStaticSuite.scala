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
    "cleanup.sh"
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
    assert(readRel("scripts/lib/common.sh").contains("readonly SC_SHA40_RE='^[0-9a-f]{40}$'"))
    assert(text.contains("""target_image="$repo_uri:$git_sha""""), "target image is not repo:sha")
    val tags = hits("deploy.sh", """\bdocker (tag|push)\b""").filterNot(_.contains("DRY-RUN"))
    assert(tags.nonEmpty)
    tags.foreach(t =>
      assert(t.trim.endsWith(""""$target_image""""), s"docker tag/push not to the SHA image: $t")
    )
  }

  test("deploy.sh: refuses a dirty tree (git status --porcelain) and a revision other than HEAD") {
    val text = src("deploy.sh")
    assert(text.contains("""porcelain=$(git -C "$SC_REPO_ROOT" status --porcelain)"""))
    assert(text.contains("""head_sha=$(git -C "$SC_REPO_ROOT" rev-parse HEAD)"""))
    assert(text.contains("""local_check_failed 3 "REFUSED: the source tree is dirty"""))
    assert(text.contains("""if [ "$head_sha" != "$git_sha" ]; then"""))
    assert(text.contains("""local_check_failed 3 "REFUSED: --git-sha $git_sha is not HEAD"""))
    // The tree is checked again after the build.
    assert(text.contains("""[ -z "$(git -C "$SC_REPO_ROOT" status --porcelain)" ] || sc_fail 3"""))
    // The source-tree step comes before any AWS, docker or sbt command.
    val lines = code("deploy.sh").map(_._2)
    val tree = lines.indexWhere(_.contains("sc_step source-tree"))
    val firstAwsStep = lines.indexWhere(_.contains("sc_step aws-context"))
    val build = lines.indexWhere(_.contains("sc_step build"))
    assert(
      tree >= 0 && tree < firstAwsStep && tree < build,
      s"source-tree at $tree, aws-context at $firstAwsStep, build at $build"
    )
  }

  test(
    "deploy.sh: refuses while SWO-1 is missing, and SWO-1 is still missing in modules/services"
  ) {
    val text = src("deploy.sh")
    assert(text.contains("""readonly SWO1_REFUSAL="backend aws is not wired""""))
    assert(text.contains("""sc_step prerequisite-swo1"""))
    assert(text.contains("""elif grep -rqF "$SWO1_REFUSAL" "$services_src"; then"""))
    assert(text.contains("""local_check_failed 4 "PREREQUISITE SWO-1 NOT MET"""))
    val lines = code("deploy.sh").map(_._2)
    val swo1 = lines.indexWhere(_.contains("sc_step prerequisite-swo1"))
    val awsContext = lines.indexWhere(_.contains("sc_step aws-context"))
    assert(swo1 >= 0 && swo1 < awsContext, "the SWO-1 check does not precede the first AWS step")
    // The refusal string the check keys on is present today, so deploy.sh refuses (exit 4).
    val services = path("modules/services/src/main")
    val stream = java.nio.file.Files.walk(services)
    val found =
      try {
        import scala.jdk.CollectionConverters.*
        stream.iterator().asScala.filter(java.nio.file.Files.isRegularFile(_)).exists { p =>
          read(p).contains("backend aws is not wired")
        }
      } finally stream.close()
    assert(
      found,
      "the SWO-1 refusal string is gone from modules/services: re-check the deploy gate"
    )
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
    Vector("delete", "deregister", "batch-delete", "register-task-definition", "--desired-count")
      .foreach { w =>
        val h = hits("rollback.sh", java.util.regex.Pattern.quote(w))
        assert(h.isEmpty, s"'$w' in rollback.sh:\n${h.mkString("\n")}")
      }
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
