package scholarchain.tests.infra

import java.nio.charset.StandardCharsets
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.{Files, Path, Paths, StandardCopyOption}

import munit.FunSuite

/**
 * T14-1 (work order docs/agent-runs/phase-14/work-orders/T14-1.md, routed from IN14-1): behaviour
 * of the deploy-path approval helpers in scripts/lib/common.sh, `sc_tree_check`,
 * `sc_approval_binding` and `sc_check_approval`, exercised in throwaway REAL git repositories.
 *
 * Each case builds `<sandbox>/repo`: a fresh `git init` repository holding a copy of
 * scripts/lib/common.sh (so `SC_REPO_ROOT` is that repository), one tracked source file and one
 * tracked file under docs/agent-runs/, committed by a neutral fixture identity passed with `-c` for
 * that one command (no git configuration is written; HOME is the sandbox, GIT_CONFIG_NOSYSTEM=1). A
 * bash 4 driver OUTSIDE the repository sources the copy and calls one function. Where git cannot
 * produce an entry (a folder entry, a quoted path), a `git` stub on the sandbox PATH prints exact
 * status bytes and passes every other subcommand to the real git.
 *
 * scripts/deploy.sh, scripts/rollback.sh and scripts/cleanup.sh are never copied, executed or
 * syntax-checked (T12-1 amendment); only common.sh is copied. No network, AWS or Terraform.
 */
class ApprovalTreeCheckSuite extends FunSuite {
  import InfraSupport.*

  private val Ref = "docs/agent-runs/phase-14/approval-deploy-1.md"
  private val Sha = "0123456789abcdef0123456789abcdef01234567"
  private val Plan = "5f0c3a9e" * 8

  /** Unique text inside every approval fixture: it must never appear in any output. */
  private val Canary = "T14-1-CANARY-approval-body-is-never-printed"

  private lazy val realGit: Path =
    Vector("/opt/homebrew/bin/git", "/usr/local/bin/git", "/usr/bin/git", "/bin/git")
      .map(Paths.get(_))
      .find(Files.isExecutable(_))
      .getOrElse(sys.error("T14-1: no git executable found for the throwaway repositories"))

  final case class Fx(sb: Sandbox, repo: Path) {
    val common: Path = repo.resolve("scripts/lib/common.sh")
    def file(rel: String): Path = repo.resolve(rel)
  }

  private def gitEnv(sb: Sandbox): Map[String, String] = Map(
    "GIT_CONFIG_NOSYSTEM" -> "1",
    "GIT_CEILING_DIRECTORIES" -> sb.root.toString,
    "GIT_TERMINAL_PROMPT" -> "0"
  )

  private def approvalBody(plan: String = Plan, sha: String = Sha): String =
    s"approval (T14-1 fixture)\nPLAN-SHA256 $plan\nGIT-SHA $sha\n$Canary\n"

  /** Runs the real git in the fixture repository; a failure fails the test as a fixture error. */
  private def git(f: Fx, args: String*): Run = {
    val r = P13Support.runCmd(
      f.sb,
      Vector(realGit.toString, "-C", f.repo.toString) ++ args,
      gitEnv(f.sb)
    )
    assertEquals(r.exit, 0, s"fixture: git ${args.mkString(" ")}\n${r.describe}")
    r
  }

  private def commit(f: Fx, msg: String): Unit = {
    git(
      f,
      "-c",
      "user.name=T14-1 test fixture",
      "-c",
      "user.email=fixture@example.invalid",
      "-c",
      "commit.gpgsign=false",
      "commit",
      "-q",
      "--no-verify",
      "-m",
      msg
    )
    ()
  }

  /** A fresh committed repository; with `approval`, the approval file exists, untracked. */
  private def fixture(name: String, approval: Boolean = true): Fx = {
    val sb = newSandbox(s"t14-$name")
    Files.delete(sb.bin.resolve("git"))
    Files.createSymbolicLink(sb.bin.resolve("git"), realGit)
    val repo = Files.createDirectories(sb.root.resolve("repo"))
    assert(!repo.startsWith(repoRoot), s"fixture repository $repo is inside the real repository")
    val f = Fx(sb, repo)
    Files.createDirectories(f.common.getParent)
    Files.copy(path("scripts/lib/common.sh"), f.common, StandardCopyOption.REPLACE_EXISTING)
    write(f.file("src/a.txt"), "a\n")
    write(f.file("docs/agent-runs/phase-14/old.md"), "keep\n")
    git(f, "init", "-q")
    git(f, "add", "-A")
    commit(f, "T14-1 fixture: initial")
    assertEquals(git(f, "status", "--porcelain=v1", "-z", "--untracked-files=all").stdout, "")
    if (approval) write(f.file(Ref), approvalBody())
    f
  }

  private def trackApproval(f: Fx): Unit = {
    git(f, "add", "--", Ref)
    commit(f, "T14-1 fixture: approval tracked")
  }

  /** A driver outside the repository: sources the copy, then runs `body` with "$@" as arguments. */
  private def drive(f: Fx, body: String, args: Seq[String], env: Map[String, String]): Run = {
    val driver = write(
      f.sb.root.resolve(s"driver-${System.nanoTime()}.sh"),
      "set -Eeuo pipefail\n. \"$1\"\nshift\n" + body + "\n"
    )
    P13Support.runCmd(
      f.sb,
      Vector(bash4.toString, driver.toString, f.common.toString) ++ args,
      gitEnv(f.sb) ++ env,
      cwd = Some(f.sb.root)
    )
  }

  private def noCanary(r: Run): Unit =
    assert(!r.all.contains(Canary), s"the approval file content was printed:\n${r.describe}")

  final case class Tree(rc: Int, state: String, entries: Int, reason: String, run: Run)

  private val TreeDriver =
    """rc=0; sc_tree_check "$SC_REPO_ROOT" "$1" || rc=$?
      |printf 'ROOT=%s\n' "$SC_REPO_ROOT"
      |printf 'RC=%s\n' "$rc"
      |printf 'STATE=%s\n' "$SC_TREE_STATE"
      |printf 'ENTRIES=%s\n' "${#SC_TREE_ENTRIES[@]}"
      |printf 'REASON=%s\n' "$SC_TREE_REASON"""".stripMargin

  private def tree(f: Fx, ref: String = Ref, env: Map[String, String] = Map.empty): Tree = {
    val r = drive(f, TreeDriver, Vector(ref), env)
    assertEquals(r.exit, 0, r.describe)
    val kv = r.lines.map { l =>
      val i = l.indexOf('=')
      assert(i > 0, s"sc_tree_check printed something: '$l'\n${r.describe}")
      l.take(i) -> l.drop(i + 1)
    }.toMap
    assertEquals(kv.keySet, Set("ROOT", "RC", "STATE", "ENTRIES", "REASON"), r.describe)
    assertEquals(r.stderr, "", s"sc_tree_check wrote to standard error:\n${r.describe}")
    assertEquals(kv("ROOT"), f.repo.toString, "SC_REPO_ROOT is not the fixture repository")
    noCanary(r)
    Tree(kv("RC").toInt, kv("STATE"), kv("ENTRIES").toInt, kv("REASON"), r)
  }

  private def accepted(t: Tree, state: String, entries: Int): Unit = {
    assertEquals((t.rc, t.state, t.entries), (0, state, entries), t.run.describe)
    assertEquals(t.reason, "", t.run.describe)
  }

  private def refused(t: Tree, code: Int = 3): Unit = {
    assertEquals(t.rc, code, t.run.describe)
    assertEquals(t.state, "", s"a refused tree check left a state:\n${t.run.describe}")
    assert(t.reason.nonEmpty, s"a refusal without a reason:\n${t.run.describe}")
  }

  // ----------------------------------------------------------------------------------------------
  // sc_tree_check: accepted
  // ----------------------------------------------------------------------------------------------

  test("tree: the untracked approval in an otherwise clean tree is accepted (untracked)") {
    accepted(tree(fixture("untracked")), "untracked", 1)
  }

  test("tree: the approval tracked and unchanged, status empty, is accepted (tracked-clean)") {
    val f = fixture("tracked-clean")
    trackApproval(f)
    accepted(tree(f), "tracked-clean", 0)
  }

  test(
    "tree: an approval in a new untracked folder is accepted: git names the file, not the folder"
  ) {
    val f = fixture("new-folder", approval = false)
    val ref = "docs/agent-runs/phase-99/approval-deploy-1.md"
    write(f.file(ref), approvalBody())
    accepted(tree(f, ref), "untracked", 1)
    // Whatever status.showUntrackedFiles says (no, normal), --untracked-files=all names the file.
    Vector("no", "normal").foreach { v =>
      git(f, "config", "status.showUntrackedFiles", v)
      accepted(tree(f, ref), "untracked", 1)
    }
  }

  // ----------------------------------------------------------------------------------------------
  // sc_tree_check: refused with exit 3 (real git)
  // ----------------------------------------------------------------------------------------------

  test("tree: the approval plus any other untracked file is refused (3)") {
    Vector(
      "other.txt",
      "docs/agent-runs/phase-14/second.md",
      "docs/agent-runs/phase-14/approval-deploy-1.md.bak",
      "src/new/deep/file.txt"
    ).zipWithIndex.foreach { case (other, i) =>
      val f = fixture(s"extra-$i")
      write(f.file(other), "x\n")
      val t = tree(f)
      refused(t)
      assertEquals(t.entries, 2, t.run.describe)
    }
  }

  test("tree: the approval tracked and then modified is refused (3)") {
    val f = fixture("tracked-modified")
    trackApproval(f)
    Files.write(
      f.file(Ref),
      "added after commit\n".getBytes(StandardCharsets.UTF_8),
      java.nio.file.StandardOpenOption.APPEND
    )
    refused(tree(f))
  }

  test("tree: the approval staged (added, not committed) is refused (3)") {
    val f = fixture("staged")
    git(f, "add", "--", Ref)
    refused(tree(f))
    // Staged and then modified again (AM) is refused too.
    write(f.file(Ref), approvalBody() + "more\n")
    refused(tree(f))
  }

  test("tree: any tracked modification, deletion, staged addition or type change is refused (3)") {
    // (name, change, approval tracked first)
    val changes: Vector[(String, Fx => Unit)] = Vector(
      "modified" -> (f => write(f.file("src/a.txt"), "b\n")),
      "deleted" -> (f => Files.delete(f.file("src/a.txt"))),
      "staged-deletion" -> (f => { git(f, "rm", "-q", "--", "src/a.txt"); () }),
      "staged-new" -> (f => { write(f.file("src/n.txt"), "n\n"); git(f, "add", "src/n.txt"); () }),
      "old-evidence-modified" -> (f => write(f.file("docs/agent-runs/phase-14/old.md"), "x\n")),
      "chmod" -> (f =>
        Files.setPosixFilePermissions(
          f.file("src/a.txt"),
          PosixFilePermissions.fromString("rwxr-xr-x")
        )
      )
    )
    for {
      (name, change) <- changes
      tracked <- Vector(false, true)
    } {
      val f = fixture(s"$name-${if (tracked) "t" else "u"}")
      if (tracked) trackApproval(f)
      change(f)
      val t = tree(f)
      refused(t)
      assert(t.entries >= 1, s"$name: ${t.run.describe}")
    }
    // The approval itself replaced by a symlink (type change ` T`) is refused.
    val f = fixture("type-change")
    trackApproval(f)
    Files.delete(f.file(Ref))
    Files.createSymbolicLink(f.file(Ref), Paths.get("old.md"))
    refused(tree(f))
  }

  test("tree: a rename is refused (3), including a rename onto the approval path") {
    val f = fixture("rename")
    git(f, "mv", "src/a.txt", "src/b.txt")
    val t = tree(f)
    refused(t)
    // R entries carry a second NUL field (the origin), so the approval plus a rename is 3 fields.
    assertEquals(t.entries, 3, t.run.describe)
    val g = fixture("rename-onto", approval = false)
    git(g, "mv", "docs/agent-runs/phase-14/old.md", Ref)
    val u = tree(g)
    refused(u)
    assertEquals(u.entries, 2, u.run.describe)
    // The tracked approval renamed away and a new untracked file put at its path.
    val h = fixture("rename-away")
    trackApproval(h)
    git(h, "mv", Ref, "docs/agent-runs/phase-14/moved.md")
    write(h.file(Ref), approvalBody())
    refused(tree(h))
  }

  test("tree: paths with a space or a newline are refused (3), and cannot forge the entry") {
    // A second untracked file whose name has a space, next to the approval.
    val a = fixture("space-extra")
    write(a.file("docs/agent-runs/phase-14/approval deploy-1.md"), "x\n")
    refused(tree(a))
    // The only untracked file has a space; the approval is tracked-clean.
    val b = fixture("space-only")
    trackApproval(b)
    write(b.file("docs/agent-runs/phase-14/approval deploy-1.md"), "x\n")
    refused(tree(b))
    // A file name with a newline that spells "<x>\n?? <approval ref>": with -z the raw entry is
    // one record, never two lines, so it is not mistaken for the approval.
    val c = fixture("newline-forge")
    trackApproval(c)
    write(c.file(s"z\n?? docs/agent-runs/phase-14/approval-deploy-1.md"), "x\n")
    val t = tree(c)
    refused(t)
    assertEquals(t.entries, 1, t.run.describe)
    // The same name next to the untracked approval.
    val d = fixture("newline-extra")
    write(d.file(s"docs/agent-runs/phase-14/a\napproval-deploy-1.md"), "x\n")
    refused(tree(d))
  }

  test("tree: an ignored approval is refused (3): neither listed nor tracked") {
    val a = fixture("ignored-exclude")
    write(a.repo.resolve(".git/info/exclude"), "docs/agent-runs/phase-14/approval-*\n")
    val t = tree(a)
    refused(t)
    assertEquals(t.entries, 0, t.run.describe)
    // Ignored by a committed .gitignore.
    val b = fixture("ignored-gitignore", approval = false)
    write(b.file(".gitignore"), "approval-*.md\n")
    git(b, "add", ".gitignore")
    commit(b, "T14-1 fixture: ignore")
    write(b.file(Ref), approvalBody())
    refused(tree(b))
  }

  test("tree: a ref that differs from git's path only in case is refused (3)") {
    val f = fixture("case")
    refused(tree(f, "docs/agent-runs/phase-14/Approval-deploy-1.md"))
  }

  // ----------------------------------------------------------------------------------------------
  // sc_tree_check: entries real git does not print here (git stub with exact status bytes)
  // ----------------------------------------------------------------------------------------------

  /** Replaces bin/git with a stub: `status` prints the bytes, anything else runs the real git. */
  private def stubStatus(f: Fx, bytes: Array[Byte], exit: Int = 0): Path = {
    val out = Files.write(f.sb.root.resolve("status.bin"), bytes)
    val log = f.sb.logs.resolve("git-status.args")
    Files.delete(f.sb.bin.resolve("git"))
    val stub = write(
      f.sb.bin.resolve("git"),
      s"""#!/bin/sh
         |case " $$* " in
         |  *" status "*)
         |    for a in "$$@"; do printf '%s\\037' "$$a"; done >> "$log"; printf '\\n' >> "$log"
         |    cat "$out"; exit $exit ;;
         |esac
         |exec "$realGit" "$$@"
         |""".stripMargin
    )
    Files.setPosixFilePermissions(stub, PosixFilePermissions.fromString("rwx------"))
    log
  }

  private def bytes(s: String): Array[Byte] = s.getBytes(StandardCharsets.UTF_8)

  test("tree (stub): a folder entry, a quoted path or an embedded-newline record is refused (3)") {
    val cases = Vector(
      "folder" -> "?? docs/agent-runs/phase-14/\u0000",
      "folder-parent" -> "?? docs/agent-runs/\u0000",
      "quoted" -> ("?? \"" + Ref + "\"\u0000"),
      "escaped" -> "?? docs/agent-runs/phase-14/approval\\055deploy-1.md\u0000",
      "newline-record" -> ("?? " + Ref + "\n?? x\u0000"),
      "trailing-space" -> ("?? " + Ref + " \u0000"),
      "two-space-prefix" -> ("??  " + Ref + "\u0000"),
      "ignored-marker" -> ("!! " + Ref + "\u0000"),
      "modified-approval" -> (" M " + Ref + "\u0000"),
      "rename-onto" -> ("R  " + Ref + "\u0000docs/agent-runs/phase-14/old.md\u0000"),
      "approval-twice" -> ("?? " + Ref + "\u0000?? " + Ref + "\u0000")
    )
    cases.foreach { case (name, status) =>
      val f = fixture(s"stub-$name")
      val log = stubStatus(f, bytes(status))
      refused(tree(f))
      // The function asked git for the unambiguous form.
      val args = read(log).linesIterator.toVector.map(_.split('\u001f').toVector)
      assertEquals(args.size, 1, name)
      assert(
        args.head.containsSlice(Vector("status", "--porcelain=v1", "-z", "--untracked-files=all")),
        s"$name: git status was called as ${args.head}"
      )
    }
    // Control: the exact entry through the same stub is accepted, so the refusals above come
    // from the entry bytes and not from the stub.
    val ok = fixture("stub-control")
    stubStatus(ok, bytes("?? " + Ref + "\u0000"))
    accepted(tree(ok), "untracked", 1)
  }

  // ----------------------------------------------------------------------------------------------
  // sc_tree_check: git failure returns 1
  // ----------------------------------------------------------------------------------------------

  test("tree: a git failure returns 1 (not a repository; git status exits non-zero)") {
    val f = fixture("not-a-repo")
    detachGitDir(f)
    val t = tree(f)
    refused(t, 1)
    assert(t.reason.contains("git status failed"), t.run.describe)
    // git status prints a valid-looking accept but exits 128: still 1, never accepted.
    val g = fixture("git-128")
    stubStatus(g, bytes("?? " + Ref + "\u0000"), exit = 128)
    refused(tree(g), 1)
  }

  /** Moves the fixture's .git aside (nothing is deleted), so the folder is no repository. */
  private def detachGitDir(f: Fx): Unit = {
    val dir = f.repo.resolve(".git")
    require(dir.startsWith(f.sb.root) && !dir.startsWith(repoRoot), s"not a fixture: $dir")
    Files.move(dir, f.sb.root.resolve("detached-git"))
    ()
  }

  // ----------------------------------------------------------------------------------------------
  // sc_approval_binding
  // ----------------------------------------------------------------------------------------------

  private val BindDriver =
    """rc=0; sc_approval_binding "$1" "$2" "$3" || rc=$?
      |printf 'RC=%s\n' "$rc"
      |printf 'REASON=%s\n' "$SC_BINDING_REASON"""".stripMargin

  private def bind(f: Fx, plan: String, sha: String): (Int, String, Run) = {
    val r = drive(f, BindDriver, Vector(Ref, plan, sha), Map.empty)
    assertEquals(r.exit, 0, r.describe)
    noCanary(r)
    assertEquals(r.stderr, "", r.describe)
    val rc = r.lines.find(_.startsWith("RC=")).map(_.drop(3).toInt).getOrElse(fail(r.describe))
    val reason = r.lines.find(_.startsWith("REASON=")).map(_.drop(7)).getOrElse(fail(r.describe))
    assertEquals(r.lines.size, 2, s"sc_approval_binding printed something:\n${r.describe}")
    (rc, reason, r)
  }

  test("binding: valid returns 0; a mismatched or missing plan checksum or SHA returns 3") {
    val f = fixture("binding")
    val (ok, okReason, _) = bind(f, Plan, Sha)
    assertEquals((ok, okReason), (0, ""))
    val otherPlan = "b" * 64
    val otherSha = "1123456789abcdef0123456789abcdef01234567"
    val (p, pr, _) = bind(f, otherPlan, Sha)
    assertEquals(p, 3)
    assert(pr.contains("does not contain the runtime plan checksum " + otherPlan), pr)
    val (s, sr, _) = bind(f, Plan, otherSha)
    assertEquals(s, 3)
    assert(sr.contains("does not name the Git SHA " + otherSha), sr)
    // Empty values never match (grep -F of an empty string would match any file).
    assertEquals(bind(f, "", Sha)._1, 3)
    assertEquals(bind(f, Plan, "")._1, 3)
    // The file without the SHA, and without the checksum.
    write(f.file(Ref), s"approval\nPLAN-SHA256 $Plan\n$Canary\n")
    val (noSha, noShaReason, _) = bind(f, Plan, Sha)
    assertEquals(noSha, 3)
    assert(noShaReason.contains("does not name the Git SHA"), noShaReason)
    write(f.file(Ref), s"approval\nGIT-SHA $Sha\n$Canary\n")
    val (noPlan, noPlanReason, _) = bind(f, Plan, Sha)
    assertEquals(noPlan, 3)
    assert(noPlanReason.contains("does not contain the runtime plan checksum"), noPlanReason)
    // A regex metacharacter in the value is matched literally (fixed strings, not a pattern).
    write(f.file(Ref), s"approval\nPLAN-SHA256 ${"a" * 64}\nGIT-SHA $Sha\n$Canary\n")
    assertEquals(bind(f, "." * 64, Sha)._1, 3)
  }

  /**
   * Adversarial: `grep -F` treats a value with a newline as SEVERAL fixed strings and matches when
   * any one is in the file. deploy.sh's 64-hex pre-check (`printf '%s' "$plan_sha" | grep -Eq
   * '^[0-9a-f]{64}$'`) is also line-based, so a value "<unapproved 64-hex>\n<the Git SHA>" passes
   * it. The binding must still refuse a checksum the approval does not contain.
   */
  test("binding: a multi-line plan or SHA value cannot satisfy the binding with one of its lines") {
    val f = fixture("binding-multiline")
    val unapproved = "c" * 64
    val probe = "rc=0; sc_approval_binding \"$1\" \"$2\" \"$3\" || rc=$?\nprintf 'RC=%s\\n' \"$rc\""
    def rc(plan: String, sha: String): Int = {
      val r = drive(f, probe, Vector(Ref, plan, sha), Map.empty)
      assertEquals(r.exit, 0, r.describe)
      noCanary(r)
      r.lines.find(_.startsWith("RC=")).map(_.drop(3).toInt).getOrElse(fail(r.describe))
    }
    // (unapproved plan checksum, unapproved Git SHA): both are evaluated, then compared.
    val got = (rc(s"$unapproved\n$Sha", Sha), rc(Plan, s"${"d" * 40}\n$Plan"))
    assertEquals(got, (3, 3), "a multi-line value satisfied the binding (plan, sha)")
  }

  // ----------------------------------------------------------------------------------------------
  // sc_check_approval
  // ----------------------------------------------------------------------------------------------

  private val CheckDriver =
    """sc_check_approval "$1"
      |echo ACCEPTED""".stripMargin

  private def check(f: Fx, ref: String): Run = {
    val r = drive(f, CheckDriver, Vector(ref), Map.empty)
    noCanary(r)
    r
  }

  private def rejected(r: Run, what: String): Unit = {
    assertEquals(r.exit, 2, s"$what:\n${r.describe}")
    assert(!r.stdout.contains("ACCEPTED"), s"$what:\n${r.describe}")
    assert(r.stdout.contains("STEP main FAIL exit=2 usage error"), s"$what:\n${r.describe}")
    assert(r.stdout.contains("RESULT "), s"$what: no RESULT line\n${r.describe}")
  }

  test(
    "check_approval: valid is accepted; missing, outside, '..', symlink, space, newline refused"
  ) {
    val f = fixture("check")
    val ok = check(f, Ref)
    assertEquals(ok.exit, 0, ok.describe)
    assert(ok.stdout.linesIterator.contains("ACCEPTED"), ok.describe)
    rejected(check(f, "docs/agent-runs/phase-14/no-such-approval.md"), "missing")
    rejected(check(f, "src/a.txt"), "outside docs/agent-runs/")
    rejected(check(f, "docs/agent-runs/../../src/a.txt"), "dot-dot")
    rejected(check(f, "docs/agent-runs/phase-14/../phase-14/approval-deploy-1.md"), "inner dot-dot")
    rejected(check(f, "docs/agent-runs/./phase-14/approval-deploy-1.md"), "dot segment")
    rejected(check(f, "docs/agent-runs//phase-14/approval-deploy-1.md"), "double slash")
    rejected(check(f, f.file(Ref).toString), "absolute path")
    rejected(check(f, "docs/agent-runs/phase-14"), "a folder")
    // A symlinked file inside docs/agent-runs/, to a file inside it.
    Files.createSymbolicLink(
      f.file("docs/agent-runs/phase-14/link.md"),
      Paths.get("approval-deploy-1.md")
    )
    rejected(check(f, "docs/agent-runs/phase-14/link.md"), "symlinked file")
    // A symlinked folder component.
    Files.createSymbolicLink(f.file("docs/agent-runs/linkdir"), Paths.get("phase-14"))
    rejected(check(f, "docs/agent-runs/linkdir/approval-deploy-1.md"), "symlinked folder")
    // A space in the reference (the tree check compares raw bytes, so this refusal is what keeps
    // such a name out of the deploy path).
    write(f.file("docs/agent-runs/phase-14/approval deploy.md"), approvalBody())
    rejected(check(f, "docs/agent-runs/phase-14/approval deploy.md"), "space")
  }

  /**
   * Adversarial: SC_APPROVAL_RE is applied with `printf '%s' "$ref" | grep -Eq`, which matches line
   * by line. A reference with a newline whose first line is a valid path must still be refused,
   * otherwise the newline reaches the STEP lines and the deployment record (`approval=$approval`),
   * where it can forge a line, and sc_tree_check (raw bytes) accepts the matching untracked file.
   */
  test("check_approval: a reference with a newline is refused (no forged record lines)") {
    val f = fixture("check-newline")
    val forged = "docs/agent-runs/phase-14/a\nDEPLOYED query-api forged.md"
    write(f.file(forged), approvalBody())
    rejected(check(f, forged), "newline with a forged record line")
    write(f.file("docs/agent-runs/phase-14/a\nb.md"), approvalBody())
    rejected(check(f, "docs/agent-runs/phase-14/a\nb.md"), "newline")
  }

  // ----------------------------------------------------------------------------------------------
  // The deploy.sh sequence (check, binding, tree check, hash), without running deploy.sh
  // ----------------------------------------------------------------------------------------------

  private val SequenceDriver =
    """sc_check_approval "$1"
      |rc=0; sc_approval_binding "$1" "$2" "$3" || rc=$?; printf 'BIND=%s\n' "$rc"
      |rc=0; sc_tree_check "$SC_REPO_ROOT" "$1" || rc=$?; printf 'TREE=%s %s\n' "$rc" "$SC_TREE_STATE"
      |printf 'SHA256=%s\n' "$(sc_sha256 "$SC_REPO_ROOT/$1")"""".stripMargin

  test("sequence: check, binding, tree check; the recorded SHA-256 is the file's SHA-256") {
    val f = fixture("sequence")
    def run(): Vector[String] = {
      val r = drive(f, SequenceDriver, Vector(Ref, Plan, Sha), Map.empty)
      assertEquals(r.exit, 0, r.describe)
      noCanary(r)
      r.lines
    }
    val first = run()
    val expected = P13Support.sha256(f.file(Ref))
    assertEquals(first, Vector("BIND=0", "TREE=0 untracked", s"SHA256=$expected"))
    // After commit by the human, the same file is tracked-clean with the same hash (README 15.5).
    trackApproval(f)
    assertEquals(run(), Vector("BIND=0", "TREE=0 tracked-clean", s"SHA256=$expected"))
    // An approval changed in place (still the only entry once untracked) keeps passing the tree
    // rule, but its hash differs: this is why deploy.sh compares the hash after the build.
    val g = fixture("sequence-changed")
    val before = P13Support.sha256(g.file(Ref))
    write(g.file(Ref), approvalBody() + "edited\n")
    val after = run2(g)
    assertEquals(after.take(2), Vector("BIND=0", "TREE=0 untracked"))
    assert(after(2) != s"SHA256=$before", after.toString)
  }

  private def run2(f: Fx): Vector[String] = {
    val r = drive(f, SequenceDriver, Vector(Ref, Plan, Sha), Map.empty)
    assertEquals(r.exit, 0, r.describe)
    noCanary(r)
    r.lines
  }
}
