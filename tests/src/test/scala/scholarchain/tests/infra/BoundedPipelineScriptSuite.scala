package scholarchain.tests.infra

import java.math.{BigDecimal => JBigDecimal, RoundingMode}
import java.nio.file.{Files, Path}

import munit.FunSuite

/**
 * T12-1 item 1 and T12-2 items 1-2, scripts/run-bounded-pipeline.sh run with a recording aws stub.
 * The script must refuse without a recorded approval (an existing file under docs/agent-runs/,
 * review R-P12-1 n4), a cost cap within the $25 project budget (H12-A16) and a duration of at least
 * the cluster's own bound (review R-P12-1 m3), and it must only describe, start or stop its own
 * state machine execution and read S3: it never creates, resizes or terminates EMR capacity (P8,
 * H12-A13).
 *
 * The expected CLUSTER-BOUND and COST-BOUND figures are derived here from the script's documented
 * formula (header of scripts/run-bounded-pipeline.sh, step cost-bound) applied to the inputs: the
 * emr-run variable defaults and step wrappers read from the Terraform source, and the cluster the
 * aws stub describes (InfraSupport: 1 MASTER, 2 CORE, managed scaling maximum 4, idle 900 s).
 */
class BoundedPipelineScriptSuite extends FunSuite {
  import InfraSupport.*

  /** An existing recorded human decision under docs/agent-runs/ (not created by this suite). */
  private val Approval = "docs/agent-runs/phase-12/decision-register.md"

  // ----------------------------------------------------------------------------------------------
  // The documented cluster-bound formula, from its inputs
  // ----------------------------------------------------------------------------------------------

  private def tfDefaultInt(root: String, name: String): Int =
    variable(root, name)
      .flatMap(v => attr(v.body, "default"))
      .flatMap(_.toIntOption)
      .getOrElse(fail(s"$root variable $name has no integer default"))

  /** emr-run defaults (infra/terraform/emr-run/variables.tf). */
  private lazy val fetchS = tfDefaultInt("emr-run", "fetch_timeout_seconds")
  private lazy val stepS = tfDefaultInt("emr-run", "step_timeout_seconds")
  private lazy val killS = tfDefaultInt("emr-run", "step_kill_after_seconds")

  /**
   * The wrapper margins of the hadoop stage (emr-run/main.tf): two fetch steps `timeout
   * --kill-after=30 <fetch>`, one checksum step `timeout --kill-after=10 120`, and the main step
   * `timeout --kill-after=<kill> <step>`. The test fails if the wrappers no longer have this shape,
   * because the script's constants would then be stale.
   */
  private def assertWrapperShape(): Unit = {
    val main = stripComments(readRel("infra/terraform/emr-run/main.tf"))
    val fetch =
      """"timeout",\s*"--kill-after=30",\s*tostring\(var\.fetch_timeout_seconds\)""".r
        .findAllIn(main)
        .size
    assertEquals(fetch, 2, "emr-run/main.tf: expected two fetch steps with --kill-after=30")
    assert(
      """"timeout",\s*"--kill-after=10",\s*"120"""".r.findFirstIn(main).nonEmpty,
      "emr-run/main.tf: no checksum step timeout --kill-after=10 120"
    )
    assert(
      """"timeout",\s*"--kill-after=\$\{var\.step_kill_after_seconds\}",\s*tostring\(var\.step_timeout_seconds\)""".r
        .findFirstIn(main)
        .nonEmpty,
      "emr-run/main.tf: no main step timeout --kill-after=<kill> <step>"
    )
  }

  /** Provisioning allowance 15 min (script header; README section 14.4, [U]). */
  private val ProvisionS = 15 * 60

  /** m5.xlarge node-hour (Phase 6 Pricing API, README section 2), as the script documents. */
  private val NodeHourUsd = 0.2554

  private val StubIdleS = 900
  private val StubNodes = 1 + math.max(2, 4) // MASTER 1 + max(CORE 2, scaling maximum 4)
  private val DryRunNodes = 1 + 1 // dry-run placeholders: MASTER 1, CORE 1, no scaling maximum
  private val TerminationMinutes = 20 // --termination-timeout-minutes default

  private def hadoopStepsS: Int = 2 * (fetchS + 30) + (120 + 10) + (stepS + killS)
  private def graphStepsS: Int = stepS + killS

  private def ceilMinutes(seconds: Int): Int = (seconds + 59) / 60

  private def clusterBound(stage: String, idleS: Int = StubIdleS): Int = {
    assertWrapperShape()
    val steps = if (stage == "hadoop") hadoopStepsS else graphStepsS
    ceilMinutes(ProvisionS + steps + idleS)
  }

  private def explicitBound(minutes: Int, idleS: Int = StubIdleS): Int =
    ceilMinutes(minutes * 60 + idleS)

  /** awk printf "%.2f" of n * rate * minutes / 60 (the exact binary value, rounded). */
  private def worstCase(nodes: Int, billedMinutes: Int): String =
    new JBigDecimal(nodes * NodeHourUsd * billedMinutes / 60)
      .setScale(2, RoundingMode.HALF_EVEN)
      .toPlainString

  private def centsBelow(usd: String): String =
    new JBigDecimal(usd).subtract(new JBigDecimal("0.01")).setScale(2).toPlainString

  private lazy val hadoopBound = clusterBound("hadoop")
  private lazy val hadoopWorst = worstCase(StubNodes, hadoopBound + TerminationMinutes)

  test("the derived figures match the documented bounds (hadoop 3,610 s, graph 2,820 s)") {
    // Cross-check of the derivation inputs against the numbers the script header and
    // workflow/variables.tf (max_execution_seconds) document.
    assertEquals(hadoopStepsS, 3610)
    assertEquals(graphStepsS, 2820)
    assertEquals(hadoopBound, 91)
  }

  // ----------------------------------------------------------------------------------------------

  private def args(
      approval: Option[String] = Some(Approval),
      cap: Option[String] = Some("3.00"),
      minutes: Option[String] = None,
      stage: String = "hadoop",
      extra: Seq[String] = Nil
  ): Seq[String] =
    Seq("--stage", stage, "--cluster-id", "j-T12STUBCLUSTER", "--environment", "course") ++
      approval.toSeq.flatMap(a => Seq("--approval-ref", a)) ++
      cap.toSeq.flatMap(c => Seq("--cost-cap-usd", c)) ++
      Seq("--max-duration-minutes", minutes.getOrElse(hadoopBound.toString)) ++
      extra

  private def argsNoMinutes(): Seq[String] = {
    val a = args()
    val i = a.indexOf("--max-duration-minutes")
    a.take(i) ++ a.drop(i + 2)
  }

  /** The only aws operations the script may call (read-only, plus its own execution). */
  private val allowedAws: Set[Vector[String]] = Set(
    Vector("sts", "get-caller-identity"),
    Vector("emr", "describe-cluster"),
    Vector("emr", "get-auto-termination-policy"),
    Vector("emr", "list-instance-groups"),
    Vector("emr", "get-managed-scaling-policy"),
    Vector("emr", "list-steps"),
    Vector("emr", "describe-step"),
    Vector("stepfunctions", "start-execution"),
    Vector("stepfunctions", "describe-execution"),
    Vector("stepfunctions", "stop-execution"),
    Vector("s3api", "head-object"),
    Vector("s3api", "list-objects-v2")
  )

  /**
   * T13-1 (I13-2 record step): `s3 cp` is allowed only as the read of the run manifest to standard
   * output (`... s3://<run bucket>/output/... -`), never a download to disk or an upload.
   */
  private def isManifestRead(c: Vector[String]): Boolean =
    c.take(2) == Vector("s3", "cp") && c.lastOption.contains("-") &&
      c.count(_.startsWith("s3://")) == 1 &&
      c.exists(a =>
        a.startsWith("s3://scholarchain-emr-run-t12stub/output/") && a.endsWith(".json")
      )

  private def assertOnlyAllowedAws(sb: Sandbox): Unit =
    sb.calls("aws").foreach { c =>
      assert(
        allowedAws.contains(c.take(2)) || isManifestRead(c),
        s"aws operation outside the allowed set: ${show(c)}"
      )
    }

  private def assertMarkers(r: Run): Unit = {
    val problems = markerProblems("run-bounded-pipeline.sh", r)
    assert(problems.isEmpty, s"marker protocol: ${problems.mkString("; ")}\n${r.describe}")
  }

  private def startCalls(sb: Sandbox): Int =
    sb.calls("aws").count(_.take(2) == Vector("stepfunctions", "start-execution"))

  private def run(sb: Sandbox, a: Seq[String], env: Map[String, String] = Map.empty): Run =
    runScript(sb, "run-bounded-pipeline.sh", a, env)

  test("run-bounded-pipeline.sh --help prints the help text and runs no stub") {
    val sb = newSandbox("rbp-help")
    val r = run(sb, Seq("--help"))
    assertEquals(r.exit, 0, r.describe)
    assert(r.stdout.contains("--approval-ref"), r.describe)
    assertEquals(sb.allCalls.values.map(_.size).sum, 0)
  }

  test("run-bounded-pipeline.sh with stubs: read-only and own-execution calls only; markers") {
    assume(realJq.nonEmpty, "no jq on this machine for the recording jq stub to pass through to")
    val sb = newSandbox("rbp-happy")
    val r = run(sb, args())
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assertOnlyAllowedAws(sb)
    val billed = hadoopBound + TerminationMinutes
    assert(
      r.lines.exists(_.startsWith(s"CLUSTER-BOUND minutes=$hadoopBound (")),
      s"expected CLUSTER-BOUND minutes=$hadoopBound\n${r.describe}"
    )
    assert(
      r.lines.exists(_.startsWith(s"COST-BOUND nodes=$StubNodes rate=$$0.2554/node-hour ")),
      r.describe
    )
    assert(
      r.stdout.contains(s"minutes=$billed worst-case=$$$hadoopWorst cap=$$3.00"),
      s"expected minutes=$billed worst-case=$$$hadoopWorst\n${r.describe}"
    )
    val start = sb.calls("aws").find(_.take(2) == Vector("stepfunctions", "start-execution"))
    val input = start.flatMap(c => c.lift(c.indexOf("--input") + 1)).getOrElse(fail("no start"))
    assert(input.contains(s"\"approvalRef\":\"$Approval\""), input)
    assert(input.contains("\"costCapUsd\":\"3.00\""), input)
    assert(!r.all.contains(FakeAccount), s"account ID printed:\n${r.describe}")
    assertEquals(sb.calls("aws").count(_.take(2) == Vector("stepfunctions", "stop-execution")), 0)
  }

  private val usageRefusals: Vector[(String, Seq[String], String)] = Vector(
    ("no --approval-ref", args(approval = None), "missing --approval-ref"),
    ("an approval ref with a space", args(approval = Some("ok ref")), "--approval-ref must be"),
    ("no --cost-cap-usd", args(cap = None), "--cost-cap-usd must be"),
    ("cost cap 25.01", args(cap = Some("25.01")), "--cost-cap-usd must be 0.01..25.00"),
    ("cost cap 26", args(cap = Some("26")), "--cost-cap-usd must be 0.01..25.00"),
    ("cost cap 100", args(cap = Some("100")), "--cost-cap-usd must be"),
    ("cost cap 0", args(cap = Some("0")), "--cost-cap-usd must be 0.01..25.00"),
    ("cost cap -1", args(cap = Some("-1")), "--cost-cap-usd must be"),
    ("no --max-duration-minutes", argsNoMinutes(), "--max-duration-minutes must be 10..240"),
    ("duration 9", args(minutes = Some("9")), "--max-duration-minutes must be 10..240"),
    ("duration 241", args(minutes = Some("241")), "--max-duration-minutes must be 10..240"),
    ("duration 1e3", args(minutes = Some("1e3")), "--max-duration-minutes must be 10..240"),
    // T12-2 negative controls: the approval must be an existing file under docs/agent-runs/.
    (
      "a missing approval file",
      args(approval = Some("docs/agent-runs/phase-12/t12-2-no-such-approval.md")),
      "must name an existing recorded approval file"
    ),
    (
      "an existing file outside docs/agent-runs/",
      args(approval = Some("infra/terraform/README.md")),
      "must be a repository-relative path under docs/agent-runs/"
    ),
    (
      "an absolute approval path",
      args(approval = Some(path(Approval).toString)),
      "--approval-ref must be"
    ),
    (
      "a '..' approval path that resolves to an existing file",
      args(approval = Some("docs/agent-runs/../../README.md")),
      "must not contain '..', '.' or '//' segments"
    ),
    (
      "a '..' approval path that stays inside docs/agent-runs/",
      args(approval = Some("docs/agent-runs/phase-12/../phase-12/decision-register.md")),
      "must not contain '..', '.' or '//' segments"
    ),
    (
      "a '.' approval path segment",
      args(approval = Some("docs/agent-runs/./phase-12/decision-register.md")),
      "must not contain '..', '.' or '//' segments"
    ),
    (
      "a '//' in the approval path",
      args(approval = Some("docs/agent-runs//phase-12/decision-register.md")),
      "must not contain '..', '.' or '//' segments"
    ),
    (
      "the docs/agent-runs/ folder itself",
      args(approval = Some("docs/agent-runs/phase-12")),
      "must name an existing recorded approval file"
    )
  )

  usageRefusals.foreach { case (label, a, message) =>
    test(s"run-bounded-pipeline.sh refuses $label (exit 2) before any AWS call") {
      val sb = newSandbox(s"rbp-${label.filter(_.isLetterOrDigit).take(40)}")
      val r = run(sb, a)
      assertEquals(r.exit, 2, r.describe)
      assert(r.stderr.contains(message), r.describe)
      assertMarkers(r)
      assertEquals(sb.calls("aws"), Vector.empty)
    }
  }

  // ----------------------------------------------------------------------------------------------
  // Approval symlinks: a sandbox copy of the script, whose repository root is <sandbox>/repo
  // ----------------------------------------------------------------------------------------------

  /** Sandbox layout: one real approval, an outside folder, and two symlinks that escape. */
  private def approvalLayout(outside: Path)(repo: Path): Unit = {
    val runs = Files.createDirectories(repo.resolve("docs/agent-runs/phase-15"))
    write(
      runs.resolve("approval-t12-2.md"),
      "T12-2 sandbox approval fixture (not a real approval)\n"
    )
    Files.createDirectories(outside)
    write(outside.resolve("approval.md"), "T12-2 file outside docs/agent-runs (must be refused)\n")
    Files.createSymbolicLink(runs.resolve("escape-dir"), outside)
    Files.createSymbolicLink(runs.resolve("escape-file.md"), outside.resolve("approval.md"))
  }

  private def runCopy(sb: Sandbox, approval: String, extra: Seq[String] = Nil): Run =
    runScriptCopy(
      sb,
      "run-bounded-pipeline.sh",
      args(approval = Some(approval), extra = extra),
      layout = approvalLayout(sb.root.resolve("outside"))
    )

  test("sandbox copy (control): a real approval file under docs/agent-runs/ is accepted") {
    val sb = newSandbox("rbp-copy-ok")
    val r = runCopy(sb, "docs/agent-runs/phase-15/approval-t12-2.md", Seq("--dry-run"))
    assertEquals(r.exit, 0, r.describe)
    assert(r.stdout.contains("STEP arguments OK"), r.describe)
    assertEquals(sb.calls("aws"), Vector.empty)
  }

  test("run-bounded-pipeline.sh refuses an approval reached through a folder symlink (exit 2)") {
    val sb = newSandbox("rbp-copy-dirlink")
    val r = runCopy(sb, "docs/agent-runs/phase-15/escape-dir/approval.md")
    assertEquals(r.exit, 2, r.describe)
    assert(r.stderr.contains("resolves outside docs/agent-runs/"), r.describe)
    assertMarkers(r)
    assertEquals(sb.calls("aws"), Vector.empty)
  }

  /**
   * T12-2 item 2: "a symlink escaping docs/agent-runs/ is refused". scripts/lib/common.sh
   * sc_check_approval resolves only the FOLDER of the reference (`cd "$(dirname ...)" && pwd -P`),
   * so a file symlink inside docs/agent-runs/ that points outside it is not resolved.
   */
  test("run-bounded-pipeline.sh refuses an approval that is a file symlink to outside (exit 2)") {
    val sb = newSandbox("rbp-copy-filelink")
    val r = runCopy(sb, "docs/agent-runs/phase-15/escape-file.md")
    assertEquals(r.exit, 2, s"a file symlink escaping docs/agent-runs/ was accepted\n${r.describe}")
    assertMarkers(r)
    assertEquals(sb.calls("aws"), Vector.empty)
  }

  // ----------------------------------------------------------------------------------------------

  test(
    "run-bounded-pipeline.sh refuses another state machine and output-prefix traversal (exit 2)"
  ) {
    val sb = newSandbox("rbp-arn")
    val bad = Vector(
      Seq(
        "--state-machine-arn",
        s"arn:aws:states:us-east-2:$FakeAccount:stateMachine:other-machine"
      ),
      Seq(
        "--state-machine-arn",
        s"arn:aws:states:us-east-1:$FakeAccount:stateMachine:scholarchain-course-bounded-pipeline"
      ),
      Seq("--output-prefix", "output/../input"),
      Seq("--output-prefix", "output//hadoop"),
      Seq("--output-prefix", "input/hadoop")
    )
    bad.foreach { extra =>
      val r = run(sb, args(extra = extra))
      assertEquals(r.exit, 2, s"${extra.mkString(" ")} accepted\n${r.describe}")
    }
    assertEquals(sb.calls("aws"), Vector.empty)
  }

  test("run-bounded-pipeline.sh reports a FAILED execution with exit 1 and stops nothing else") {
    assume(realJq.nonEmpty, "no jq on this machine for the recording jq stub to pass through to")
    val sb = newSandbox("rbp-execfail")
    val r = run(sb, args(), Map("STUB_EXEC_STATUS" -> "FAILED"))
    assertEquals(r.exit, 1, r.describe)
    assert(r.stdout.contains("STEP watch FAIL exit=1"), r.describe)
    assertMarkers(r)
    assertOnlyAllowedAws(sb)
    assertEquals(sb.calls("aws").count(_.take(2) == Vector("stepfunctions", "stop-execution")), 0)
  }

  test("run-bounded-pipeline.sh boundary values 0.01, 25.00, 10 and 240 are accepted (dry run)") {
    val sb = newSandbox("rbp-bounds")
    val dryBound = clusterBound("hadoop") // placeholder idle 900 s, as the stub
    val dryWorst = worstCase(DryRunNodes, dryBound + TerminationMinutes)
    Vector(("0.01", "10"), ("25.00", "240"), ("25", "240")).foreach { case (cap, m) =>
      val r = run(sb, args(cap = Some(cap), minutes = Some(m), extra = Seq("--dry-run")))
      assertEquals(r.exit, 0, s"cap=$cap minutes=$m\n${r.describe}")
      assert(r.stdout.contains(s"worst-case=$$$dryWorst cap=$$$cap"), r.describe)
      val wouldRefuse = r.lines.filter(_.startsWith("WOULD-REFUSE "))
      if (m == "10") {
        // Both refusals are reported under --dry-run instead of being enforced.
        assert(
          wouldRefuse.exists(_.contains(s"below the cluster bound of $dryBound min")),
          r.describe
        )
        assert(wouldRefuse.exists(_.contains("exceeds the cost cap")), r.describe)
      } else assertEquals(wouldRefuse, Vector.empty, r.describe)
    }
    assertEquals(sb.calls("aws"), Vector.empty)
  }

  test("run-bounded-pipeline.sh refuses a worst case above the cap (exit 3) before starting") {
    val sb = newSandbox("rbp-overcap")
    val r = run(sb, args(cap = Some("1.00")))
    assertEquals(r.exit, 3, r.describe)
    assert(r.stdout.contains("STEP cost-bound FAIL exit=3"), r.describe)
    assert(r.stdout.contains(s"worst case $$$hadoopWorst exceeds the cost cap $$1.00"), r.describe)
    assert(!r.stdout.contains("below the cluster bound"), r.describe)
    assertMarkers(r)
    assertOnlyAllowedAws(sb)
    assertEquals(sb.calls("aws").count(_.head == "stepfunctions"), 0, "an execution was started")
  }

  test(
    "run-bounded-pipeline.sh refuses a worst case one cent above the cap; the cap itself passes"
  ) {
    assume(realJq.nonEmpty, "no jq on this machine for the recording jq stub to pass through to")
    val below = centsBelow(hadoopWorst)
    val sbRefused = newSandbox("rbp-cent-over")
    val refused = run(sbRefused, args(cap = Some(below)))
    assertEquals(refused.exit, 3, s"cap $below, worst $hadoopWorst\n${refused.describe}")
    assert(
      refused.stdout.contains(s"worst case $$$hadoopWorst exceeds the cost cap $$$below"),
      refused.describe
    )
    assertMarkers(refused)
    assertEquals(sbRefused.calls("aws").count(_.head == "stepfunctions"), 0)
    val sbAtCap = newSandbox("rbp-cent-at")
    val atCap = run(sbAtCap, args(cap = Some(hadoopWorst)))
    assertEquals(atCap.exit, 0, s"cap = worst case $hadoopWorst refused\n${atCap.describe}")
    assertEquals(startCalls(sbAtCap), 1)
  }

  test("run-bounded-pipeline.sh refuses a duration one below the cluster bound (exit 3)") {
    val sb = newSandbox("rbp-dur-below")
    val r = run(sb, args(minutes = Some((hadoopBound - 1).toString)))
    assertEquals(r.exit, 3, r.describe)
    assert(r.stdout.contains("STEP cost-bound FAIL exit=3"), r.describe)
    assert(
      r.stdout.contains(
        s"--max-duration-minutes ${hadoopBound - 1} is below the cluster bound of $hadoopBound min"
      ),
      r.describe
    )
    assert(!r.stdout.contains("exceeds the cost cap"), r.describe)
    assertMarkers(r)
    assertOnlyAllowedAws(sb)
    assertEquals(startCalls(sb), 0, "start-execution was called")
  }

  test("run-bounded-pipeline.sh accepts a duration exactly at the cluster bound") {
    assume(realJq.nonEmpty, "no jq on this machine for the recording jq stub to pass through to")
    val sb = newSandbox("rbp-dur-at")
    val r = run(sb, args(minutes = Some(hadoopBound.toString)))
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assertEquals(startCalls(sb), 1)
  }

  test("run-bounded-pipeline.sh graph stage: bound from the graph step (2,820 s), refused below") {
    val graphBound = clusterBound("graph")
    val graphWorst = worstCase(StubNodes, graphBound + TerminationMinutes)
    val sb = newSandbox("rbp-graph")
    val r = run(sb, args(stage = "graph", minutes = Some((graphBound - 1).toString)))
    assertEquals(r.exit, 3, r.describe)
    assert(r.lines.exists(_.startsWith(s"CLUSTER-BOUND minutes=$graphBound (")), r.describe)
    assert(
      r.stdout.contains(
        s"minutes=${graphBound + TerminationMinutes} worst-case=$$$graphWorst cap=$$3.00"
      ),
      r.describe
    )
    assert(r.stdout.contains(s"below the cluster bound of $graphBound min"), r.describe)
    assertMarkers(r)
    assertEquals(sb.calls("aws").count(_.head == "stepfunctions"), 0)
  }

  test("run-bounded-pipeline.sh --cluster-bound-minutes replaces provisioning and step bounds") {
    assume(realJq.nonEmpty, "no jq on this machine for the recording jq stub to pass through to")
    val explicit = 60
    val bound = explicitBound(explicit)
    val worst = worstCase(StubNodes, bound + TerminationMinutes)
    val extra = Seq("--cluster-bound-minutes", explicit.toString)
    val sbBelow = newSandbox("rbp-explicit-below")
    val below = run(sbBelow, args(minutes = Some((bound - 1).toString), extra = extra))
    assertEquals(below.exit, 3, below.describe)
    assert(below.stdout.contains(s"below the cluster bound of $bound min"), below.describe)
    assertEquals(startCalls(sbBelow), 0)
    val sbAt = newSandbox("rbp-explicit-at")
    val at = run(sbAt, args(minutes = Some(bound.toString), extra = extra))
    assertEquals(at.exit, 0, at.describe)
    assert(
      at.lines.exists(l =>
        l.startsWith(s"CLUSTER-BOUND minutes=$bound (") &&
          l.contains(s"explicit --cluster-bound-minutes $explicit")
      ),
      at.describe
    )
    assert(at.stdout.contains(s"worst-case=$$$worst cap=$$3.00"), at.describe)
    assertMarkers(at)
  }

  test("run-bounded-pipeline.sh refuses an unpriced instance type (exit 3) before starting") {
    val sb = newSandbox("rbp-type")
    val r = run(sb, args(), Map("STUB_INSTANCE_TYPE" -> "r5.4xlarge"))
    assertEquals(r.exit, 3, r.describe)
    assertMarkers(r)
    assertEquals(sb.calls("aws").count(_.head == "stepfunctions"), 0)
  }

  test("run-bounded-pipeline.sh refuses a cluster without the project tag (exit 3)") {
    val sb = newSandbox("rbp-tag")
    val r = run(sb, args(), Map("STUB_CLUSTER_TAG" -> "None"))
    assertEquals(r.exit, 3, r.describe)
    assert(r.stdout.contains("STEP cluster FAIL exit=3"), r.describe)
    assertMarkers(r)
    assertEquals(sb.calls("aws").count(_.head == "stepfunctions"), 0)
  }

  test(
    "run-bounded-pipeline.sh fails loudly when the aws stub fails (STEP cluster FAIL exit=255)"
  ) {
    val sb = newSandbox("rbp-fail")
    val r =
      run(sb, args(), Map("STUB_FAIL" -> "aws emr describe-cluster", "STUB_FAIL_EXIT" -> "255"))
    assertEquals(r.exit, 255, r.describe)
    assert(r.stdout.contains("STEP cluster FAIL exit=255"), r.describe)
    assert(r.all.contains("T12 stub failure"), r.describe)
    assertMarkers(r)
    assertEquals(sb.calls("aws").count(_.head == "stepfunctions"), 0)
  }

  test("run-bounded-pipeline.sh --dry-run runs no stub") {
    val sb = newSandbox("rbp-dry")
    val r = run(sb, args(extra = Seq("--dry-run")))
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assertEquals(sb.calls("aws"), Vector.empty)
    assert(r.lines.exists(_.startsWith("DRY-RUN: aws stepfunctions start-execution")), r.describe)
  }

  /**
   * scripts/lib/common.sh promises one final RESULT line and a FAIL marker for every failure. The
   * approval, cost-cap and duration refusals (sc_usage_error, exit 2) come after
   * `STEP arguments BEGIN`.
   */
  test(
    "run-bounded-pipeline.sh refusals after a step began still end with STEP FAIL and RESULT FAIL"
  ) {
    val sb = newSandbox("rbp-usage-markers")
    val r = run(sb, args(approval = None))
    assertEquals(r.exit, 2, r.describe)
    assert(r.stdout.contains("STEP arguments BEGIN"), r.describe)
    assertMarkers(r)
  }

  // ----------------------------------------------------------------------------------------------
  // T13-1 items 3 and 7: the record step (I13-2; README Phase 13 item 6)
  // ----------------------------------------------------------------------------------------------

  /** The step configurations emr-run/main.tf builds (timeout wrapper, then the entry point). */
  private val hadoopStep =
    """{"Jar":"command-runner.jar","Args":["timeout","--kill-after=120","2700","hadoop","jar","/tmp/scholarchain-hadoop-run-x.jar","scholarchain.hadoop.pipeline.HadoopDriver","--config","/tmp/scholarchain-hadoop-run-x.conf","--input","dblp:dblp-2026-11-01:s3a://scholarchain-emr-run-t12stub/raw/dblp.xml.gz","--run-id","run1:3f2a8c1e-5b7d-4e9f-a1c3-d5e7f9b1c3a5"]}"""
  private val sparkStep =
    """{"Jar":"command-runner.jar","Args":["timeout","--kill-after=120","2700","spark-submit","--master","yarn","--deploy-mode","client","--class","scholarchain.spark.GraphRun","s3://scholarchain-emr-run-t12stub/jars/scholarchain-spark-abc.jar","--config","s3://scholarchain-emr-run-t12stub/config/graph.conf"]}"""
  private val erStep =
    """{"Jar":"command-runner.jar","Args":["spark-submit","--class","scholarchain.er.ResolveRun","s3://scholarchain-emr-run-t12stub/jars/scholarchain-entity-resolution-abc.jar"]}"""

  private def recordRun(stepJson: String, name: String): (Sandbox, Run, String) = {
    val sb = newSandbox(s"rbp-record-$name")
    val step = write(sb.root.resolve("fixtures/step.json"), stepJson)
    val rec = sb.root.resolve("records/run-record.txt")
    Files.createDirectories(rec.getParent)
    val r = run(
      sb,
      args(extra = Seq("--record-file", rec.toString)),
      Map("STUB_STEP_CONFIG" -> step.toString)
    )
    (sb, r, if (Files.exists(rec)) read(rec) else "")
  }

  test("run-bounded-pipeline.sh record: snapshot, run IDs, configuration, entry point, outputs") {
    assume(realJq.nonEmpty, "no jq on this machine")
    val (sb, r, rec) = recordRun(hadoopStep, "hadoop")
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assertOnlyAllowedAws(sb)
    assert(r.stdout.contains("STEP record OK"), r.describe)
    Vector(
      "format=scholarchain-pipeline-run-record/v1",
      "stage=hadoop environment=course region=us-east-2 cluster=j-T12STUBCLUSTER",
      s"approval=$Approval cost-cap-usd=3.00",
      "main-step=s-T12STUBSTEP01 name=hadoop-run-3f2a8c1e-5b7d-4e9f-a1c3-d5e7f9b1c3a5",
      "run-id=run1:3f2a8c1e-5b7d-4e9f-a1c3-d5e7f9b1c3a5",
      // The jar SHA-256 tag keeps every digit (a 12-digit run between hex letters).
      "CONFIG tag scholarchain:jar-sha256=ab987654321098cdef0123456789abcdef0123456789abcdef0123456789abcd",
      "ENTRY-POINT step-jar=command-runner.jar artifact=/tmp/scholarchain-hadoop-run-x.jar main-class=scholarchain.hadoop.pipeline.HadoopDriver",
      "ENTRY-ARGS [\"timeout\",",
      "RUN-ID run1:3f2a8c1e-5b7d-4e9f-a1c3-d5e7f9b1c3a5 stage=hadoop code-version=t13stubcode",
      "DATASET-SNAPSHOT source=dblp snapshot=dblp-2026-11-01 uri=s3://scholarchain-emr-run-t12stub/raw/dblp/dblp.xml.gz",
      "PARENT-RUN-ID run1:0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d",
      "CONFIG parameter blocking.max-group=500",
      "OUTPUT s3://scholarchain-emr-run-t12stub/output/hadoop/ run=run-3f2a8c1e-5b7d-4e9f-a1c3-d5e7f9b1c3a5 objects=7",
      "OUTPUT completion s3://scholarchain-emr-run-t12stub/output/hadoop/",
      "present=1",
      "recorded-at="
    ).foreach(f => assert(rec.contains(f), s"record lacks '$f'\n$rec"))
    // RUN-MANIFEST: the manifest URI and the SHA-256 of exactly the bytes read.
    val manifestCall =
      sb.calls("aws").find(_.take(2) == Vector("s3", "cp")).getOrElse(fail("no read"))
    val uri = manifestCall.find(_.startsWith("s3://")).get
    assert(rec.contains(s"RUN-MANIFEST $uri sha256="), rec)
    assert("""RUN-MANIFEST \S+ sha256=[0-9a-f]{64}\n""".r.findFirstIn(rec).nonEmpty, rec)
    // The record is the printed one (redacted), and no account digits are in it.
    assert(!rec.contains(FakeAccount), rec)
    rec.linesIterator.filter(_.startsWith("ENTRY-POINT")).foreach(l => assert(r.stdout.contains(l)))
  }

  test(
    "run-bounded-pipeline.sh record: spark --class and the ER jar's named class (no Main-Class)"
  ) {
    assume(realJq.nonEmpty, "no jq on this machine")
    val (_, r1, rec1) = recordRun(sparkStep, "spark")
    assertEquals(r1.exit, 0, r1.describe)
    assert(
      rec1.contains(
        "ENTRY-POINT step-jar=command-runner.jar artifact=s3://scholarchain-emr-run-t12stub/jars/scholarchain-spark-abc.jar main-class=scholarchain.spark.GraphRun"
      ),
      rec1
    )
    val (_, r2, rec2) = recordRun(erStep, "er")
    assertEquals(r2.exit, 0, r2.describe)
    assert(rec2.contains("main-class=scholarchain.er.ResolveRun"), rec2)
    assert(
      rec2.contains(
        "artifact=s3://scholarchain-emr-run-t12stub/jars/scholarchain-entity-resolution-abc.jar"
      ),
      rec2
    )
  }

  test("run-bounded-pipeline.sh refuses an existing --record-file or a missing folder (exit 2)") {
    val sb = newSandbox("rbp-record-exists")
    val existing = write(sb.root.resolve("records/old.txt"), "an earlier record\n")
    val r = run(sb, args(extra = Seq("--record-file", existing.toString)))
    assertEquals(r.exit, 2, r.describe)
    assert(r.stderr.contains("exists; records are never overwritten"), r.describe)
    assertEquals(read(existing), "an earlier record\n")
    val r2 = run(sb, args(extra = Seq("--record-file", sb.root.resolve("no-dir/x.txt").toString)))
    assertEquals(r2.exit, 2, r2.describe)
    assertMarkers(r2)
    assertEquals(sb.calls("aws"), Vector.empty)
  }

  test(
    "run-bounded-pipeline.sh: a missing completion object still writes the record, then exit 1"
  ) {
    assume(realJq.nonEmpty, "no jq on this machine")
    val sb = newSandbox("rbp-record-nomarker")
    val rec = sb.root.resolve("records/r.txt")
    Files.createDirectories(rec.getParent)
    val r = run(
      sb,
      args(extra = Seq("--record-file", rec.toString)),
      Map("STUB_FAIL" -> "aws s3api head-object", "STUB_FAIL_EXIT" -> "254")
    )
    assertEquals(r.exit, 1, r.describe)
    assertMarkers(r)
    assert(Files.exists(rec), s"no record for a failed run\n${r.describe}")
    assert(read(rec).contains("present=0"), read(rec))
  }
}
