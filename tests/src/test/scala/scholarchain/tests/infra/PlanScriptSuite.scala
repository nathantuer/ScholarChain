package scholarchain.tests.infra

import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.{Files, Path}
import java.security.MessageDigest

import scala.jdk.CollectionConverters.*

import munit.FunSuite

/**
 * T12-1 item 1, scripts/plan.sh run with recording stubs (decision H12-B: plan.sh never applies or
 * destroys, shows the full plan, prints counts and a checksum, and stops on a stateful destroy or
 * replace). The Terraform directory is a sandbox copy (SCHOLARCHAIN_TF_DIR, the documented test
 * override), so no real root, state or provider is touched.
 */
class PlanScriptSuite extends FunSuite {
  import InfraSupport.*

  private val planLines =
    (1 to 150).map(i => f"T12-STUB-PLAN-OUTPUT line $i%04d of 0150 (the full output must be shown)")

  private val benignShow =
    """Terraform used the selected providers to generate the following execution plan.
      |
      |Terraform will perform the following actions:
      |
      |  # aws_budgets_budget.project[0] will be created
      |  + resource "aws_budgets_budget" "project" {
      |    }
      |
      |  # aws_iam_role_policy.deployment will be updated in-place
      |  ~ resource "aws_iam_role_policy" "deployment" {
      |    }
      |
      |  # aws_s3_bucket_policy.run will be created
      |  + resource "aws_s3_bucket_policy" "run" {
      |    }
      |
      |Plan: 2 to add, 1 to change, 0 to destroy.
      |""".stripMargin

  private val statefulShow =
    """Terraform will perform the following actions:
      |
      |  # aws_dynamodb_table.store["query-session"] must be replaced
      |-/+ resource "aws_dynamodb_table" "store" {
      |    }
      |
      |  # module.stores["a.b"].aws_s3_bucket.run will be destroyed
      |  # (because module.stores["a.b"].aws_s3_bucket.run is not in configuration)
      |  - resource "aws_s3_bucket" "run" {
      |    }
      |
      |  # aws_iam_role_policy.task["query-api"] will be destroyed
      |  - resource "aws_iam_role_policy" "task" {
      |    }
      |
      |  # aws_neptune_cluster.main[0] will be replaced, as requested
      |-/+ resource "aws_neptune_cluster" "main" {
      |    }
      |
      |Plan: 2 to add, 0 to change, 4 to destroy.
      |""".stripMargin

  final case class PlanCase(sb: Sandbox, tf: Path, plans: Path, env: Map[String, String])

  private def fixture(
      name: String,
      showText: String,
      roots: Seq[String] = Seq("foundation")
  ): PlanCase = {
    val sb = newSandbox(s"plan-$name")
    val tf = sb.root.resolve("tf")
    roots.foreach(r => Files.createDirectories(tf.resolve(r)))
    val plans = Files.createDirectories(sb.root.resolve("plans"))
    val planOut = write(
      sb.root.resolve("fixtures/plan-output.txt"),
      planLines.mkString("", "\n", "\n") + "Plan: 2 to add, 1 to change, 0 to destroy.\n"
    )
    val showFile = write(sb.root.resolve("fixtures/show.txt"), showText)
    PlanCase(
      sb,
      tf,
      plans,
      Map(
        "SCHOLARCHAIN_TF_DIR" -> tf.toString,
        "STUB_PLAN_OUTPUT" -> planOut.toString,
        "STUB_SHOW_TEXT" -> showFile.toString
      )
    )
  }

  private def runPlan(
      f: PlanCase,
      extraArgs: Seq[String] = Nil,
      env: Map[String, String] = Map.empty,
      root: String = "foundation",
      plansDir: Option[String] = None
  ): Run =
    runScript(
      f.sb,
      "plan.sh",
      Seq("--root", root, "--plans-dir", plansDir.getOrElse(f.plans.toString)) ++ extraArgs,
      f.env ++ env
    )

  private def subcommand(call: Vector[String]): String = call.find(!_.startsWith("-")).getOrElse("")

  private def assertNeverAppliesOrDestroys(sb: Sandbox): Unit =
    sb.calls("terraform").foreach { c =>
      val bad = c.filter(a =>
        a == "apply" || a == "destroy" || a.startsWith("-destroy") || a.contains("auto-approve")
      )
      assert(bad.isEmpty, s"terraform was called with ${bad.mkString(", ")}: ${show(c)}")
      assert(
        Set("init", "plan", "show").contains(subcommand(c)),
        s"unexpected terraform subcommand: ${show(c)}"
      )
    }

  private def sha256(p: Path): String =
    MessageDigest
      .getInstance("SHA-256")
      .digest(Files.readAllBytes(p))
      .map(b => f"${b & 0xff}%02x")
      .mkString

  private def assertMarkers(r: Run): Unit = {
    val problems = markerProblems("plan.sh", r)
    assert(problems.isEmpty, s"marker protocol: ${problems.mkString("; ")}\n${r.describe}")
  }

  test("plan.sh --help prints the help text, exits 0 and runs no stub") {
    val f = fixture("help", benignShow)
    val r = runScript(f.sb, "plan.sh", Seq("--help"), f.env)
    assertEquals(r.exit, 0, r.describe)
    assert(r.stdout.contains("It NEVER applies"), r.describe)
    assert(r.stdout.contains("Exit status:"), r.describe)
    assert(!r.stdout.contains("end of help"), r.describe)
    assertEquals(f.sb.allCalls.values.map(_.size).sum, 0)
  }

  test("plan.sh plans one root: init, plan, show only; full output; counts; checksum") {
    val f = fixture("happy", benignShow)
    val r = runPlan(f)
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assertNeverAppliesOrDestroys(f.sb)
    assertEquals(f.sb.calls("terraform").map(subcommand), Vector("init", "plan", "show"))
    val planCall = f.sb.calls("terraform")(1)
    assert(planCall.contains("-input=false"), show(planCall))
    val outArg = planCall.find(_.startsWith("-out=")).getOrElse(fail(show(planCall)))
    val planFile = Path.of(outArg.stripPrefix("-out="))
    assert(planFile.startsWith(f.plans), s"plan file $planFile is not in --plans-dir")
    // The full plan output reaches standard output and the saved log, line by line.
    planLines.foreach(l => assert(r.stdout.contains(l), s"missing plan line '$l'"))
    val log = Path.of(planFile.toString.stripSuffix(".tfplan") + ".plan.log")
    val logText = read(log)
    planLines.foreach(l => assert(logText.contains(l), s"plan log misses '$l'"))
    assert(r.lines.contains("PLAN-COUNTS root=foundation add=2 change=1 destroy=0"), r.describe)
    val sha = sha256(planFile)
    assert(r.lines.contains(s"PLAN-SHA256 $sha $planFile"), r.describe)
    assert(read(Path.of(s"$planFile.sha256")).startsWith(sha), "the .sha256 file differs")
    assert(r.stdout.contains("STEP stateful OK none"), r.describe)
    // Read-only caller check only; the fake account is redacted everywhere.
    assertEquals(
      f.sb.calls("aws").map(_.take(2)),
      Vector(Vector("sts", "get-caller-identity"))
    )
    assert(!r.all.contains(FakeAccount), s"account ID printed:\n${r.describe}")
    assert(r.stdout.contains("<account-redacted>"), r.describe)
  }

  test("plan.sh children inherit no AWS credential variable") {
    val f = fixture("awsenv", benignShow)
    val r = runPlan(f)
    assertEquals(r.exit, 0, r.describe)
    val names = f.sb.logFile("aws-env-names.txt").getOrElse("").linesIterator.toSet
    val allowed =
      Set(
        "AWS_CONFIG_FILE",
        "AWS_SHARED_CREDENTIALS_FILE",
        "AWS_EC2_METADATA_DISABLED",
        "AWS_PAGER"
      )
    assert(names.nonEmpty, "the stubs recorded no environment")
    assert(names.subsetOf(allowed), s"unexpected AWS variables in a child: ${names -- allowed}")
  }

  test("plan.sh exits 5 and lists every stateful destroy or replace (fixture plan)") {
    val f = fixture("stateful", statefulShow)
    val r = runPlan(f)
    assertEquals(r.exit, 5, r.describe)
    assertMarkers(r)
    assertNeverAppliesOrDestroys(f.sb)
    val stateful = r.lines.filter(_.startsWith("STATEFUL-DESTROY-OR-REPLACE "))
    Vector("type=aws_dynamodb_table", "type=aws_s3_bucket", "type=aws_neptune_cluster").foreach {
      t => assert(stateful.exists(_.contains(t)), s"no stateful line with $t:\n${r.describe}")
    }
    assertEquals(stateful.size, 3, r.describe)
    assert(
      r.lines.exists(l =>
        l.startsWith("DESTROY-OR-REPLACE ") && l.contains("type=aws_iam_role_policy")
      ),
      r.describe
    )
    assert(r.lines.contains("PLAN-COUNTS root=foundation add=2 change=0 destroy=4"), r.describe)
    assert(r.lines.exists(_.startsWith("PLAN-SHA256 ")), r.describe)
    assert(r.stdout.contains("STEP stateful FAIL exit=5"), r.describe)
  }

  test("plan.sh flags a replace of each of its own stateful types, also inside modules") {
    val types = statefulTypesOfPlanSh
    assert(types.size >= 9, s"STATEFUL_TYPES not found in plan.sh: $types")
    types.foreach { t =>
      val text =
        s"""Terraform will perform the following actions:
           |
           |  # module.m["k"].$t.x[0] must be replaced
           |-/+ resource "$t" "x" {
           |    }
           |
           |Plan: 1 to add, 0 to change, 1 to destroy.
           |""".stripMargin
      val f = fixture(s"type-$t", text)
      val r = runPlan(f, extraArgs = Seq("--skip-init"))
      assertEquals(r.exit, 5, s"$t not flagged\n${r.describe}")
      assert(r.lines.exists(l => l.startsWith("STATEFUL-") && l.contains(s"type=$t")), r.describe)
    }
  }

  test("plan.sh flags the destroy of a deposed object of a stateful type") {
    val text =
      """  # aws_neptune_cluster.main[0] (deposed object 1a2b3c4d) will be destroyed
        |  - resource "aws_neptune_cluster" "main" {
        |    }
        |
        |Plan: 0 to add, 0 to change, 1 to destroy.
        |""".stripMargin
    val f = fixture("deposed", text)
    val r = runPlan(f, extraArgs = Seq("--skip-init"))
    assertEquals(r.exit, 5, r.describe)
  }

  test("plan.sh lists a destroy of a non-stateful resource without failing") {
    val text =
      """  # aws_iam_role_policy.task["query-api"] will be destroyed
        |  - resource "aws_iam_role_policy" "task" {
        |    }
        |
        |Plan: 0 to add, 0 to change, 1 to destroy.
        |""".stripMargin
    val f = fixture("nonstateful", text)
    val r = runPlan(f, extraArgs = Seq("--skip-init"))
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assert(
      r.lines.exists(_.startsWith("DESTROY-OR-REPLACE address=aws_iam_role_policy")),
      r.describe
    )
    assert(r.lines.contains("PLAN-COUNTS root=foundation add=0 change=0 destroy=1"), r.describe)
  }

  /**
   * H12-A2 ("preserve all stateful resources"): every resource type declared under infra/terraform
   * whose destroy or replace loses stored data must be in plan.sh STATEFUL_TYPES, or plan.sh lets
   * that destroy or replace pass with exit 0. aws_sqs_queue holds queued and dead-lettered messages
   * (workflow/sqs.tf) and aws_cloudwatch_log_group holds the service, state machine and API access
   * logs (runtime/ecs.tf, workflow/states.tf, network/ingress.tf).
   */
  test("plan.sh STATEFUL_TYPES covers every data-holding resource type in infra/terraform") {
    val dataHolding = Set(
      "aws_s3_bucket",
      "aws_dynamodb_table",
      "aws_neptune_cluster",
      "aws_neptune_cluster_instance",
      "aws_s3vectors_vector_bucket",
      "aws_s3vectors_index",
      "aws_ecr_repository",
      "aws_secretsmanager_secret",
      "aws_sqs_queue",
      "aws_cloudwatch_log_group"
    )
    val declared = blocks("resource").map(_.tpe).toSet
    val missing = (dataHolding intersect declared) -- statefulTypesOfPlanSh.toSet
    assert(
      missing.isEmpty,
      s"declared data-holding types missing from scripts/plan.sh STATEFUL_TYPES: ${missing.toVector.sorted.mkString(", ")}"
    )
  }

  private def statefulTypesOfPlanSh: Vector[String] =
    """readonly STATEFUL_TYPES=\(([^)]*)\)""".r
      .findFirstMatchIn(readRel("scripts/plan.sh"))
      .map(_.group(1).trim.split("\\s+").toVector)
      .getOrElse(Vector.empty)

  private val refusals: Vector[(String, Map[String, String])] = Vector(
    "TF_CLI_ARGS" -> Map("TF_CLI_ARGS" -> "-refresh=false"),
    "TF_CLI_ARGS_plan" -> Map("TF_CLI_ARGS_plan" -> "-target=aws_s3_bucket.run"),
    "SCHOLARCHAIN_APPLY" -> Map("SCHOLARCHAIN_APPLY" -> "1"),
    "lower-case auto_approve name" -> Map("t12_auto_approve" -> "yes"),
    "TF_VAR value naming destroy" -> Map("TF_VAR_note" -> "please destroy-everything"),
    "TF_ value naming apply" -> Map("TF_IN_AUTOMATION" -> "apply")
  )

  refusals.foreach { case (label, env) =>
    test(s"plan.sh refuses the environment ($label) with exit 3 before any stub runs") {
      val f = fixture(s"env-${label.filter(_.isLetterOrDigit)}", benignShow)
      val r = runPlan(f, env = env)
      assertEquals(r.exit, 3, r.describe)
      assert(r.stdout.contains("STEP environment FAIL exit=3"), r.describe)
      assertMarkers(r)
      assertEquals(f.sb.calls("terraform"), Vector.empty)
      assertEquals(f.sb.calls("aws"), Vector.empty)
    }
  }

  test("plan.sh refuses a --plans-dir inside the repository (exit 3), also through a symlink") {
    val f = fixture("inrepo", benignShow)
    val direct = runPlan(f, plansDir = Some(path("infra").toString))
    assertEquals(direct.exit, 3, direct.describe)
    assert(direct.stdout.contains("STEP arguments FAIL exit=3"), direct.describe)
    assertMarkers(direct)
    val link = f.sb.root.resolve("plans-link")
    Files.createSymbolicLink(link, path("infra"))
    val viaLink = runPlan(f, plansDir = Some(link.toString))
    assertEquals(viaLink.exit, 3, viaLink.describe)
    assertMarkers(viaLink)
    assertEquals(f.sb.calls("terraform"), Vector.empty)
    assertEquals(f.sb.calls("aws"), Vector.empty)
  }

  test("plan.sh refuses a root whose dependency has no local state (exit 4), no stub runs") {
    val f = fixture("deps", benignShow, roots = Seq("network"))
    val r = runPlan(f, root = "network")
    assertEquals(r.exit, 4, r.describe)
    assert(r.stdout.contains("STEP dependencies FAIL exit=4"), r.describe)
    assertMarkers(r)
    assertEquals(f.sb.calls("terraform"), Vector.empty)
    assertEquals(f.sb.calls("aws"), Vector.empty)
  }

  test("plan.sh --dry-run prints the commands and runs no stub (only read-only git provenance)") {
    val f = fixture("dry", benignShow)
    val r = runPlan(f, extraArgs = Seq("--dry-run"))
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assert(r.lines.exists(_.startsWith("DRY-RUN: terraform")), r.describe)
    // T13-1: since I13-2 the arguments step reads the commit provenance of the plan record with
    // read-only git (rev-parse HEAD, status --porcelain), also in a dry run. Nothing else runs.
    val others = f.sb.allCalls - "git"
    assertEquals(others.values.map(_.size).sum, 0, f.sb.allCalls.toString)
    val gitOps = f.sb.calls("git").map(_.dropWhile(_ != "-C").drop(2))
    assertEquals(gitOps, Vector(Vector("rev-parse", "HEAD"), Vector("status", "--porcelain")))
  }

  private val failures: Vector[(String, String, Int, Map[String, String])] = Vector(
    ("terraform plan", "plan", 1, Map("STUB_FAIL" -> "plan")),
    ("terraform init", "init", 1, Map("STUB_FAIL" -> "init")),
    (
      "aws sts",
      "caller",
      255,
      Map("STUB_FAIL" -> "aws sts get-caller-identity", "STUB_FAIL_EXIT" -> "255")
    )
  )

  failures.foreach { case (label, step, code, env) =>
    test(s"plan.sh fails loudly when the $label stub fails (STEP $step FAIL exit=$code)") {
      val f = fixture(s"fail-${label.filter(_.isLetter)}", benignShow)
      val r = runPlan(f, env = env)
      assertEquals(r.exit, code, r.describe)
      assert(r.stdout.contains(s"STEP $step FAIL exit=$code"), r.describe)
      assert(r.all.contains("T12 stub failure"), s"no evidence of the failure:\n${r.describe}")
      assertMarkers(r)
      assertNeverAppliesOrDestroys(f.sb)
    }
  }

  // ----------------------------------------------------------------------------------------------
  // T12-2 item 3 (review R-P12-1 m1): for --root base ANY change is a review failure (exit 5)
  // ----------------------------------------------------------------------------------------------

  private def basePlan(body: String, summary: String): String =
    s"""Terraform used the selected providers to generate the following execution plan.
       |
       |Terraform will perform the following actions:
       |
       |$body
       |$summary
       |""".stripMargin

  /** (label, plan text, the BASE-CHANGE address that must be listed). Non-stateful types only. */
  private val baseChanges: Vector[(String, String, String)] = Vector(
    (
      "a create",
      basePlan(
        """  # aws_security_group_rule.extra will be created
          |  + resource "aws_security_group_rule" "extra" {
          |    }
          |""".stripMargin,
        "Plan: 1 to add, 0 to change, 0 to destroy."
      ),
      "aws_security_group_rule.extra"
    ),
    (
      "an in-place update",
      basePlan(
        """  # aws_iam_role.emr_service will be updated in-place
          |  ~ resource "aws_iam_role" "emr_service" {
          |    }
          |""".stripMargin,
        "Plan: 0 to add, 1 to change, 0 to destroy."
      ),
      "aws_iam_role.emr_service"
    ),
    (
      "a destroy",
      basePlan(
        """  # aws_vpc_endpoint.s3 will be destroyed
          |  - resource "aws_vpc_endpoint" "s3" {
          |    }
          |""".stripMargin,
        "Plan: 0 to add, 0 to change, 1 to destroy."
      ),
      "aws_vpc_endpoint.s3"
    ),
    (
      "a replace",
      basePlan(
        """  # aws_subnet.public must be replaced
          |-/+ resource "aws_subnet" "public" {
          |    }
          |""".stripMargin,
        "Plan: 1 to add, 0 to change, 1 to destroy."
      ),
      "aws_subnet.public"
    ),
    (
      "a replace as requested",
      basePlan(
        """  # aws_vpc.main will be replaced, as requested
          |-/+ resource "aws_vpc" "main" {
          |    }
          |""".stripMargin,
        "Plan: 1 to add, 0 to change, 1 to destroy."
      ),
      "aws_vpc.main"
    ),
    (
      "a resource update together with an outputs change",
      basePlan(
        """  # aws_s3_bucket_lifecycle_configuration.run will be updated in-place
          |  ~ resource "aws_s3_bucket_lifecycle_configuration" "run" {
          |    }
          |
          |Changes to Outputs:
          |  + scratch_prefixes = {
          |      + work = "work/"
          |    }
          |""".stripMargin,
        "Plan: 0 to add, 1 to change, 0 to destroy."
      ),
      "outputs"
    ),
    (
      // Terraform's outputs-only plan text has no "Plan:" summary line (text form [U], from
      // general Terraform knowledge; not re-verified against terraform 1.17.0 in this run).
      "an outputs-only change",
      """Changes to Outputs:
        |  + scratch_prefixes = {
        |      + work = "work/"
        |    }
        |
        |You can apply this plan to save these new output values to the Terraform state, without
        |changing any real infrastructure.
        |""".stripMargin,
      "outputs"
    )
  )

  baseChanges.foreach { case (label, text, address) =>
    test(s"plan.sh --root base exits 5 with BASE-CHANGE lines for $label") {
      val f = fixture(s"base-${label.filter(_.isLetterOrDigit)}", text, roots = Seq("base"))
      val r = runPlan(f, root = "base", extraArgs = Seq("--skip-init"))
      assertEquals(r.exit, 5, r.describe)
      assertMarkers(r)
      assertNeverAppliesOrDestroys(f.sb)
      val lines = r.lines.filter(_.startsWith("BASE-CHANGE "))
      assert(
        lines.exists(_.startsWith(s"BASE-CHANGE address=$address ")),
        s"no BASE-CHANGE line for $address\n${r.describe}"
      )
      assert(r.stdout.contains("STEP stateful FAIL exit=5"), r.describe)
      assert(!r.stdout.contains("STEP stateful OK"), r.describe)
    }
  }

  test("plan.sh --root base: a non-zero count with no parsable address still exits 5") {
    val text = basePlan(
      "  (no address lines in this fixture)\n",
      "Plan: 0 to add, 2 to change, 0 to destroy."
    )
    val f = fixture("base-counts", text, roots = Seq("base"))
    val r = runPlan(f, root = "base", extraArgs = Seq("--skip-init"))
    assertEquals(r.exit, 5, r.describe)
    assert(r.lines.exists(_.startsWith("BASE-CHANGE counts add=0 change=2 destroy=0")), r.describe)
    assertMarkers(r)
  }

  test("plan.sh --root base: a 'No changes.' plan exits 0 with no BASE-CHANGE line") {
    val text =
      """No changes. Your infrastructure matches the configuration.
        |
        |Terraform has compared your real infrastructure against your configuration and found no
        |differences, so no changes are needed.
        |""".stripMargin
    val f = fixture("base-nochange", text, roots = Seq("base"))
    val r = runPlan(f, root = "base", extraArgs = Seq("--skip-init"))
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assert(r.lines.contains("PLAN-COUNTS root=base add=0 change=0 destroy=0"), r.describe)
    assertEquals(r.lines.filter(_.startsWith("BASE-CHANGE ")), Vector.empty, r.describe)
    assert(r.stdout.contains("STEP stateful OK none"), r.describe)
  }

  test(
    "plan.sh: the base rule applies only to --root base (the same create passes in foundation)"
  ) {
    val (_, text, _) = baseChanges.head
    val f = fixture("base-only", text)
    val r = runPlan(f, extraArgs = Seq("--skip-init"))
    assertEquals(r.exit, 0, r.describe)
    assertEquals(r.lines.filter(_.startsWith("BASE-CHANGE ")), Vector.empty, r.describe)
  }

  // ----------------------------------------------------------------------------------------------
  // T13-1 items 3 and 7: the plan record (I13-2, H13-7; README Phase 13 item 3)
  // ----------------------------------------------------------------------------------------------

  private val iamShow =
    """Terraform will perform the following actions:
      |
      |  # aws_iam_role_policy.task["query-api"] will be updated in-place
      |  ~ resource "aws_iam_role_policy" "task" {
      |      ~ policy = jsonencode(
      |            Action   = ["s3:GetObject", "dynamodb:GetItem"]
      |            Resource = "arn:aws:s3:::scholarchain-emr-run-123456789012/*"
      |        )
      |    }
      |
      |  # aws_dynamodb_table.store["query-session"] will be updated in-place
      |  ~ resource "aws_dynamodb_table" "store" {
      |    }
      |
      |  # aws_ecs_service.service["query-api"] will be created
      |  + resource "aws_ecs_service" "service" {
      |    }
      |
      |Plan: 1 to add, 2 to change, 0 to destroy.
      |""".stripMargin

  test(
    "plan.sh record: private record (0600, full account), redacted copy, fields, no new aws call"
  ) {
    val sb = P13Support.sandbox("plan-record")
    val tf = Files.createDirectories(sb.root.resolve("tf/foundation"))
    val plans = Files.createDirectories(sb.root.resolve("plans"))
    val planOut = write(
      sb.root.resolve("fixtures/plan-output.txt"),
      "Plan: 1 to add, 2 to change, 0 to destroy.\n"
    )
    val showFile = write(sb.root.resolve("fixtures/show.txt"), iamShow)
    val env = Map(
      "SCHOLARCHAIN_TF_DIR" -> tf.getParent.toString,
      "STUB_PLAN_OUTPUT" -> planOut.toString,
      "STUB_SHOW_TEXT" -> showFile.toString
    )
    val r = runScript(
      sb,
      "plan.sh",
      Seq("--root", "foundation", "--plans-dir", plans.toString, "--skip-init"),
      env
    )
    assertEquals(r.exit, 0, r.describe)
    assertMarkers(r)
    assert(r.stdout.contains("STEP record OK"), r.describe)
    // No new AWS call: the account comes from the caller ARN of the existing caller check.
    assertEquals(sb.calls("aws").map(_.take(2)), Vector(Vector("sts", "get-caller-identity")))
    assertNeverAppliesOrDestroys(sb)
    val names = Files.list(plans).iterator().asScala.map(_.getFileName.toString).toVector
    val priv =
      names.find(_.endsWith(".plan-record.txt")).map(plans.resolve).getOrElse(fail(names.toString))
    val red = names
      .find(_.endsWith(".plan-record.redacted.txt"))
      .map(plans.resolve)
      .getOrElse(fail(names.toString))
    assertEquals(
      PosixFilePermissions.toString(Files.getPosixFilePermissions(priv)),
      "rw-------",
      "the private record is readable by others"
    )
    val p = read(priv)
    val rd = read(red)
    assert(p.contains(s"target-account=$FakeAccount\n"), p)
    assert(p.contains(s"caller-arn=arn:aws:sts::$FakeAccount:assumed-role/"), p)
    assert(!rd.contains(FakeAccount), rd)
    assert(rd.contains("target-account=<account-redacted>\n"), rd)
    assert(!r.all.contains(FakeAccount), s"the console shows the account:\n${r.describe}")
    val planFile = Files.list(plans).iterator().asScala.find(_.toString.endsWith(".tfplan")).get
    val sha = sha256(planFile)
    Vector(
      "format=scholarchain-plan-record/v1",
      "root=foundation",
      s"plan-file=${planFile.getFileName}",
      s"plan-sha256=$sha",
      s"commit-sha=${P13Support.HeadSha}",
      "tree=clean",
      "region=us-east-2",
      "counts add=1 change=2 destroy=0",
      "IAM-CHANGE address=aws_iam_role_policy.task[\"query-api\"] type=aws_iam_role_policy action=\"will be updated in-place\"",
      "IAM-ACTIONS address=aws_iam_role_policy.task[\"query-api\"] actions=s3:GetObject,dynamodb:GetItem",
      "STATEFUL-ACTION address=aws_dynamodb_table.store[\"query-session\"] type=aws_dynamodb_table action=\"will be updated in-place\"",
      "summary iam-changes=1 stateful-actions=1"
    ).foreach { f =>
      assert(rd.contains(f), s"redacted record lacks '$f'\n$rd")
      assert(p.contains(f), s"private record lacks '$f'\n$p")
    }
    assert(!rd.contains("aws_ecs_service.service"), "a non-IAM, non-stateful address was listed")
    assert(read(Path.of(s"$planFile.sha256")).startsWith(sha))
  }

  test("plan.sh record: written also when the stateful step flags the plan (exit 5)") {
    val sb = P13Support.sandbox("plan-record-5")
    val tf = Files.createDirectories(sb.root.resolve("tf/foundation"))
    val plans = Files.createDirectories(sb.root.resolve("plans"))
    val planOut = write(
      sb.root.resolve("fixtures/plan-output.txt"),
      "Plan: 2 to add, 0 to change, 4 to destroy.\n"
    )
    val showFile = write(sb.root.resolve("fixtures/show.txt"), statefulShow)
    val r = runScript(
      sb,
      "plan.sh",
      Seq("--root", "foundation", "--plans-dir", plans.toString, "--skip-init"),
      Map(
        "SCHOLARCHAIN_TF_DIR" -> tf.getParent.toString,
        "STUB_PLAN_OUTPUT" -> planOut.toString,
        "STUB_SHOW_TEXT" -> showFile.toString
      )
    )
    assertEquals(r.exit, 5, r.describe)
    assertMarkers(r)
    val red =
      Files.list(plans).iterator().asScala.find(_.toString.endsWith(".plan-record.redacted.txt"))
    val rd = read(red.getOrElse(fail("no redacted record for a flagged plan")))
    assert("""stateful-destroy-or-replace=[1-9]""".r.findFirstIn(rd).nonEmpty, rd)
    assert(rd.contains("STATEFUL-ACTION address=aws_neptune_cluster.main[0]"), rd)
  }

  test("plan.sh --dry-run writes no record") {
    val f = fixture("dry-record", benignShow)
    val r = runPlan(f, extraArgs = Seq("--dry-run"))
    assertEquals(r.exit, 0, r.describe)
    assert(r.stdout.contains("STEP record SKIP dry run"), r.describe)
    assertEquals(Files.list(f.plans).count(), 0L)
  }

  /**
   * scripts/lib/common.sh promises one final RESULT line and a FAIL marker for every failure.
   * sc_usage_error exits 2 without either, even after `STEP arguments BEGIN` was printed.
   */
  test("plan.sh usage refusals after a step began still end with STEP FAIL and RESULT FAIL") {
    val f = fixture("usage", benignShow)
    val r =
      runScript(f.sb, "plan.sh", Seq("--root", "nosuch", "--plans-dir", f.plans.toString), f.env)
    assertEquals(r.exit, 2, r.describe)
    assert(r.stdout.contains("STEP arguments BEGIN"), r.describe)
    assertMarkers(r)
  }
}
