package scholarchain.tests.infra

import scala.jdk.CollectionConverters.*

import munit.FunSuite

/**
 * T12-2 items 5-7 (review R-P12-1 m6(b), M1, M2, m5; IR12-3; decision H12-E3 item 5): text-level
 * checks of infra/terraform/identity against the AWS calls the scripts and the state machine make.
 * No Terraform execution, no state, no AWS. Scripts are read as text only; scripts/deploy.sh and
 * scripts/rollback.sh are never executed.
 *
 * Principals (infra/terraform/README.md section 15.1; identity/pipeline-deploy-roles.tf):
 *   - deploy.sh, rollback.sh and smoke-test.sh (deploy-engineer after a deploy): the deployment
 *     role, policy document `deployment`;
 *   - the bounded-pipeline state machine (workflow/states.tf): the Step Functions role, policy
 *     document `step_functions`;
 *   - plan.sh, run-bounded-pipeline.sh and cleanup.sh: the human's own (or the approved read-only
 *     planning) credentials; identity designs no role for them, so each of their calls is listed
 *     explicitly in [[humanCredentialCalls]] with its reason.
 */
class IdentityGrantsSuite extends FunSuite {
  import InfraSupport.*

  // ----------------------------------------------------------------------------------------------
  // Script AWS CLI calls (text)
  // ----------------------------------------------------------------------------------------------

  /** The Phase 12 scripts (decision H12-B) and their shared library. */
  private val phase12Scripts = Vector(
    "scripts/plan.sh",
    "scripts/deploy.sh",
    "scripts/rollback.sh",
    "scripts/smoke-test.sh",
    "scripts/run-bounded-pipeline.sh",
    "scripts/cleanup.sh",
    "scripts/lib/common.sh",
    // T13-1 item 6: the Phase 13 scripts (I13-2), parsed like the Phase 12 ones. check.sh,
    // package.sh and run-experiment.sh make no AWS CLI call of their own (run-experiment.sh
    // delegates to smoke-test.sh and run-bounded-pipeline.sh, parsed above); archive-evidence.sh
    // only prints one `aws s3 cp` (allowlisted below and checked to be print-only).
    "scripts/check.sh",
    "scripts/package.sh",
    "scripts/run-experiment.sh",
    "scripts/archive-evidence.sh"
  )

  /**
   * Phase 6 EMR helper scripts, outside this cross-check: they predate identity, run under the
   * human's own credentials against the Phase 6 `base` and `emr-run` roots, and call AWS through an
   * `aws_r` wrapper rather than the `aws <service> <operation>` form parsed here.
   */
  private val phase6Scripts = Vector(
    "scripts/emr-fetch-results.sh",
    "scripts/emr-preflight.sh",
    "scripts/emr-run-status.sh",
    "scripts/emr-upload-inputs.sh"
  )

  private val deploymentRoleScripts =
    Set("scripts/deploy.sh", "scripts/rollback.sh", "scripts/smoke-test.sh")

  /** AWS CLI service names, for the loose form `aws <service> <operation>` in any context. */
  private val cliServices = Set(
    "ec2",
    "ecr",
    "ecs",
    "emr",
    "sts",
    "s3",
    "s3api",
    "s3vectors",
    "stepfunctions",
    "dynamodb",
    "neptune",
    "neptunedata",
    "iam",
    "logs",
    "secretsmanager",
    "cloudwatch",
    "kms",
    "rds",
    "bedrock",
    "bedrock-runtime",
    "sqs",
    "sns",
    "lambda",
    "ssm",
    "budgets",
    "ce",
    "pricing",
    "apigatewayv2",
    "servicediscovery",
    "elbv2",
    "cloudformation",
    "organizations"
  )

  /** `aws <svc> <op>` followed by an option, a line continuation, a pipe or the end of line. */
  private val StrictCall =
    """(?<![A-Za-z0-9_./:$-])aws\s+([a-z0-9-]+)\s+([a-z][a-z0-9-]*)(?=\s+--|\s+\\\s*$|\s*\||\s*$)""".r
  private val LooseCall =
    """(?<![A-Za-z0-9_./:$-])aws\s+([a-z0-9-]+)\s+([a-z][a-z0-9-]*)""".r

  final case class Call(script: String, line: Int, service: String, operation: String) {
    def op: String = s"$service $operation"
  }

  private def callsOf(script: String): Vector[Call] =
    codeLines(readRel(script)).flatMap { case (n, l) =>
      val strict = StrictCall.findAllMatchIn(l).map(m => (m.group(1), m.group(2))).toVector
      val loose = LooseCall
        .findAllMatchIn(l)
        .map(m => (m.group(1), m.group(2)))
        .filter { case (s, _) => cliServices.contains(s) }
        .toVector
      (strict ++ loose).distinct.map { case (s, o) => Call(script, n, s, o) }
    }

  private lazy val allCalls: Vector[Call] = phase12Scripts.flatMap(callsOf)

  test("the cross-check covers every script under scripts/ (Phase 12 parsed, Phase 6 listed)") {
    val s = java.nio.file.Files.walk(path("scripts"))
    val onDisk =
      try
        s.iterator()
          .asScala
          .filter(p => java.nio.file.Files.isRegularFile(p) && p.toString.endsWith(".sh"))
          .map(p => repoRoot.relativize(p).toString)
          .toSet
      finally s.close()
    assertEquals(onDisk, (phase12Scripts ++ phase6Scripts).toSet)
    // The parser finds the calls that review R-P12-1 M1 named (sanity check of the parser).
    Vector(
      ("scripts/deploy.sh", "ecr describe-repositories"),
      ("scripts/deploy.sh", "ec2 describe-vpc-endpoints"),
      ("scripts/rollback.sh", "ecr describe-repositories"),
      ("scripts/run-bounded-pipeline.sh", "stepfunctions start-execution")
    ).foreach { case (sc, op) =>
      assert(allCalls.exists(c => c.script == sc && c.op == op), s"$sc: $op not parsed")
    }
  }

  // ----------------------------------------------------------------------------------------------
  // AWS CLI operation -> IAM action
  // ----------------------------------------------------------------------------------------------

  private val iamPrefix = Map(
    "ec2" -> "ec2",
    "ecr" -> "ecr",
    "ecs" -> "ecs",
    "emr" -> "elasticmapreduce",
    "sts" -> "sts",
    "stepfunctions" -> "states",
    "dynamodb" -> "dynamodb",
    "s3vectors" -> "s3vectors",
    "logs" -> "logs"
  )

  /** CLI operations whose IAM action is not the PascalCase of the operation name. */
  private val specialActions = Map(
    "ecr get-login-password" -> "ecr:GetAuthorizationToken",
    "s3api head-object" -> "s3:GetObject",
    "s3api list-objects-v2" -> "s3:ListBucket"
  )

  private def iamAction(op: String): Option[String] =
    specialActions.get(op).orElse {
      val parts = op.split(" ", 2)
      val (svc, operation) = (parts(0), parts.lift(1).getOrElse(""))
      iamPrefix
        .get(svc)
        .map(p => p + ":" + operation.split("-").map(_.capitalize).mkString)
    }

  test("the CLI-to-IAM mapping gives the documented action names") {
    assertEquals(iamAction("ec2 describe-vpc-endpoints"), Some("ec2:DescribeVpcEndpoints"))
    assertEquals(
      iamAction("ecr describe-image-scan-findings"),
      Some("ecr:DescribeImageScanFindings")
    )
    assertEquals(iamAction("ecr get-login-password"), Some("ecr:GetAuthorizationToken"))
    assertEquals(iamAction("emr describe-step"), Some("elasticmapreduce:DescribeStep"))
    assertEquals(iamAction("ecs register-task-definition"), Some("ecs:RegisterTaskDefinition"))
  }

  // ----------------------------------------------------------------------------------------------
  // Policy documents (text)
  // ----------------------------------------------------------------------------------------------

  private def policyDoc(name: String): Block =
    blocks("data")
      .find(b => b.root == "identity" && b.tpe == "aws_iam_policy_document" && b.name == name)
      .getOrElse(fail(s"identity has no aws_iam_policy_document.$name"))

  final case class Statement(sid: String, actions: Vector[String], resources: String, body: String)

  private def statements(name: String): Vector[Statement] =
    nested(policyDoc(name).body, "statement").map { st =>
      Statement(
        attr(st, "sid").map(_.stripPrefix("\"").stripSuffix("\"")).getOrElse(""),
        stringList(st, "actions").getOrElse(Vector.empty),
        attr(st, "resources").getOrElse(""),
        st
      )
    }

  private def granted(name: String): Set[String] = statements(name).flatMap(_.actions).toSet

  /**
   * Explicit allowlist of deployment-role script calls that are intentionally NOT granted. A call
   * that is neither granted nor listed here fails the test.
   *
   * T12-4 (H12-E5, HD-16): the former `ecs register-task-definition` entry is removed, because
   * deploy.sh no longer registers task definitions. A registration call reappearing in a
   * deployment-role script now fails the m6(b) test (ecs:RegisterTaskDefinition is not granted).
   */
  private val deploymentNotGranted: Map[String, String] = Map(
    "sts get-caller-identity" ->
      "sts:GetCallerIdentity needs no IAM permission (it cannot be denied); read-only"
  )

  /**
   * Explicit allowlist of calls made under the human's own (or the read-only planning) credentials
   * (README section 15.1): (script, operation) -> reason. Identity designs no role for these.
   */
  private val humanCredentialCalls: Map[(String, String), String] = {
    val rbp = "scripts/run-bounded-pipeline.sh"
    val cln = "scripts/cleanup.sh"
    val rbpReason =
      "run-bounded-pipeline.sh runs as experiment-engineer or the human under the human's own " +
        "approved session (README 15.1); read-only EMR and S3, and only its own execution"
    val clnReason = "cleanup.sh is human-only (guard); read-only listing before saved destroy plans"
    Map(
      ("scripts/plan.sh", "sts get-caller-identity") ->
        "plan.sh: the human or the approved read-only planning session prints the caller ARN",
      (rbp, "sts get-caller-identity") -> rbpReason,
      (rbp, "emr describe-cluster") -> rbpReason,
      (rbp, "emr get-auto-termination-policy") -> rbpReason,
      (rbp, "emr list-instance-groups") -> rbpReason,
      (rbp, "emr get-managed-scaling-policy") -> rbpReason,
      (rbp, "emr list-steps") -> rbpReason,
      (rbp, "emr describe-step") -> rbpReason,
      (rbp, "stepfunctions start-execution") -> rbpReason,
      (rbp, "stepfunctions describe-execution") -> rbpReason,
      (rbp, "stepfunctions stop-execution") -> rbpReason,
      (rbp, "s3api head-object") -> rbpReason,
      (rbp, "s3api list-objects-v2") -> rbpReason,
      (rbp, "s3 cp") -> (rbpReason + " (optional --fetch-dest download)"),
      (cln, "sts get-caller-identity") -> clnReason,
      (cln, "s3api list-objects-v2") -> clnReason,
      (cln, "ecr describe-images") -> clnReason,
      (cln, "ecr describe-repositories") -> clnReason,
      (cln, "dynamodb describe-table") -> clnReason,
      (cln, "dynamodb list-tables") -> clnReason,
      (cln, "s3vectors list-indexes") -> clnReason,
      (cln, "s3vectors list-vector-buckets") -> clnReason,
      (cln, "ecs list-clusters") -> clnReason,
      (cln, "neptune describe-db-clusters") -> clnReason,
      (cln, "ec2 describe-vpc-endpoints") -> clnReason,
      // T13-1 item 2 (I13-1, O13-4): the read-only inventory of ACTIVE task-definition revisions
      // that skip_destroy keeps after a runtime destroy, and the same call in the printed checks.
      (cln, "ecs list-task-definitions") ->
        (clnReason + "; ecs:ListTaskDefinitions, inventory of revisions kept by skip_destroy"),
      // T13-1 item 6 (H13-3): printed only, never executed (verified by the next test).
      ("scripts/archive-evidence.sh", "s3 cp") -> "printed only, never executed (H13-3)"
    )
  }

  test("archive-evidence.sh: its only AWS CLI text is the printed s3 cp, never executed (H13-3)") {
    val rel = "scripts/archive-evidence.sh"
    val calls = callsOf(rel)
    assertEquals(calls.map(_.op).distinct, Vector("s3 cp"), calls.toString)
    val code = codeLines(readRel(rel))
    val awsLines = code.filter { case (_, l) =>
      """(?<![A-Za-z0-9_-])aws\s""".r.findFirstIn(l).nonEmpty
    }
    // Every line naming the aws CLI as a command word is a DRY-RUN print through sc_show.
    val asCommand = awsLines.filter { case (_, l) =>
      """(^|[;&|(`]|\$\(|\bthen\b|\bdo\b)\s*aws\s""".r.findFirstIn(l).nonEmpty ||
      """\b(sc_run|sc_run_tee|sc_capture|sc_try_capture|sc_with_timeout|exec|eval|command)\s+[^#]*\baws\s""".r
        .findFirstIn(l)
        .nonEmpty
    }
    assertEquals(asCommand, Vector.empty, "archive-evidence.sh runs the aws CLI")
    val printed = awsLines.filter(_._2.contains("aws s3 cp"))
    assertEquals(printed.size, 1, printed.toString)
    assert(
      printed.head._2.trim.startsWith("sc_show 'DRY-RUN:' aws s3 cp --region \"$SC_REGION\""),
      printed.head._2
    )
    // The script never requires the aws tool and never runs eval or a variable as a command.
    val text = readRel(rel)
    assert(!"""sc_require_tools[^\n]*\baws\b""".r.findFirstIn(text).isDefined)
    assertEquals(code.filter(_._2.matches("""^\s*(eval|exec)\s.*""")), Vector.empty)
    assert(text.contains("""echo "UPLOAD-NOT-PERFORMED"""), "no UPLOAD-NOT-PERFORMED notice")
  }

  test("the Phase 13 scripts check.sh, package.sh and run-experiment.sh make no AWS CLI call") {
    Vector("scripts/check.sh", "scripts/package.sh", "scripts/run-experiment.sh").foreach { s =>
      assertEquals(callsOf(s), Vector.empty, s)
      val code = codeLines(readRel(s)).map(_._2)
      // aws as a command word: at the start of a line, after ; & | ( or $( (messages may say "aws").
      val awsWord = code.filter(l => """(^|[;&|(]|\$\()\s*aws\s""".r.findFirstIn(l).nonEmpty)
      assertEquals(awsWord, Vector.empty, s"$s runs an aws command")
    }
  }

  test("m6(b): every AWS CLI call of the scripts is granted to its principal or allowlisted") {
    val deployment = granted("deployment")
    val problems = allCalls.flatMap { c =>
      if (deploymentRoleScripts.contains(c.script)) {
        if (deploymentNotGranted.contains(c.op)) Vector.empty
        else
          iamAction(c.op) match {
            case None => Vector(s"${c.script}:${c.line}: aws ${c.op}: no IAM mapping in this test")
            case Some(a) if deployment.contains(a) => Vector.empty
            case Some(a) =>
              Vector(
                s"${c.script}:${c.line}: aws ${c.op} needs $a, which the deployment role does not " +
                  "grant and the allowlist does not list"
              )
          }
      } else if (humanCredentialCalls.contains(c.script -> c.op)) Vector.empty
      else
        Vector(
          s"${c.script}:${c.line}: aws ${c.op} is not in the human-credential allowlist " +
            "(and the script has no identity role)"
        )
    }
    assert(problems.isEmpty, problems.distinct.mkString("\n"))
  }

  test("m6(b): every allowlist entry is still used (the allowlist stays explicit and current)") {
    val usedHuman = allCalls.map(c => c.script -> c.op).toSet
    val staleHuman = humanCredentialCalls.keySet -- usedHuman
    assert(staleHuman.isEmpty, s"unused human-credential entries: $staleHuman")
    val usedDeployment =
      allCalls.filter(c => deploymentRoleScripts.contains(c.script)).map(_.op).toSet
    val staleDeployment = deploymentNotGranted.keySet -- usedDeployment
    assert(staleDeployment.isEmpty, s"unused deployment allowlist entries: $staleDeployment")
    // An allowlisted operation must really be ungranted; otherwise it belongs to the granted set.
    val deployment = granted("deployment")
    deploymentNotGranted.keys.flatMap(iamAction).foreach { a =>
      assert(!deployment.contains(a), s"$a is granted; remove it from the not-granted allowlist")
    }
  }

  test("m6(b): deploy.sh's docker push and login are covered by the deployment role") {
    val deploy = readRel("scripts/deploy.sh")
    assert(deploy.contains("docker push"), "deploy.sh no longer runs docker push")
    val need = Set(
      "ecr:GetAuthorizationToken",
      "ecr:BatchCheckLayerAvailability",
      "ecr:InitiateLayerUpload",
      "ecr:UploadLayerPart",
      "ecr:CompleteLayerUpload",
      "ecr:PutImage"
    )
    val missing = need -- granted("deployment")
    assert(missing.isEmpty, s"deployment role lacks the image push actions $missing")
  }

  test("m6(b): every state machine AWS SDK task is granted to the Step Functions role") {
    val states = stripComments(readRel("infra/terraform/workflow/states.tf"))
    val tasks = """arn:aws:states:::aws-sdk:([a-z0-9]+):([A-Za-z0-9]+)""".r
      .findAllMatchIn(states)
      .map(m => m.group(1) -> m.group(2))
      .toVector
    assertEquals(tasks, Vector("emr" -> "describeStep"), "state machine task integrations")
    val other = """arn:aws:states:::(?!aws-sdk:)[a-z0-9:.-]+""".r.findAllIn(states).toVector
    assertEquals(other, Vector.empty, "optimized integrations need their own grants")
    val sfn = granted("step_functions")
    tasks.foreach { case (svc, op) =>
      val action = iamPrefix.getOrElse(svc, svc) + ":" + op.capitalize
      assert(sfn.contains(action), s"Step Functions role does not grant $action")
    }
  }

  // ----------------------------------------------------------------------------------------------
  // Identity regressions (T12-2 item 6) and IR12-3 approved state (item 7)
  // ----------------------------------------------------------------------------------------------

  private val logDelivery = Set(
    "logs:CreateLogDelivery",
    "logs:GetLogDelivery",
    "logs:UpdateLogDelivery",
    "logs:DeleteLogDelivery",
    "logs:ListLogDeliveries",
    "logs:PutResourcePolicy",
    "logs:DescribeResourcePolicies",
    "logs:DescribeLogGroups"
  )

  test(
    "Step Functions policy: elasticmapreduce:DescribeStep on tagged clusters plus log delivery"
  ) {
    val sts = statements("step_functions")
    assertEquals(
      sts.map(_.sid).toSet,
      Set("DescribeStepsOnProjectClusters", "StateMachineLogDelivery")
    )
    assertEquals(sts.size, 2)
    val describe = sts.find(_.sid == "DescribeStepsOnProjectClusters").get
    assertEquals(describe.actions, Vector("elasticmapreduce:DescribeStep"))
    assert(describe.resources.contains(":cluster/*"), describe.resources)
    assert(describe.body.contains("""variable = "aws:ResourceTag/project""""), describe.body)
    assert(describe.body.contains("""values   = ["scholarchain"]"""), describe.body)
    assertEquals(sts.find(_.sid == "StateMachineLogDelivery").get.actions.toSet, logDelivery)
    assertEquals(granted("step_functions"), logDelivery + "elasticmapreduce:DescribeStep")
    // No other policy text in identity grants the removed actions (IR12-3, I12-4 items 7-8).
    val identity = tfFiles
      .filter(f => tfDir.relativize(f.getParent).toString == "identity")
      .map(f => stripComments(read(f)))
      .mkString("\n")
    Vector("AddJobFlowSteps", "CancelSteps", "\"events:", "RunJobFlow", "ManagedRuleForEmrStepSync")
      .foreach(w => assert(!identity.contains(w), s"identity still mentions $w"))
  }

  test("deployment role: no RegisterTaskDefinition, PassRole, TagResource, ListTagsForResource") {
    val d = granted("deployment")
    Vector(
      "ecs:RegisterTaskDefinition",
      "iam:PassRole",
      "ecs:TagResource",
      "ecs:ListTagsForResource"
    ).foreach(a => assert(!d.contains(a), s"deployment role grants $a (HD-16)"))
    assert(!d.exists(_.startsWith("iam:")), s"deployment role grants IAM actions: $d")
    // M1: the two read-only calls of deploy.sh and rollback.sh are granted where documented.
    val sts = statements("deployment")
    val push = sts.find(_.sid == "PushAndInspectServicesImage").getOrElse(fail("no push statement"))
    assert(push.actions.contains("ecr:DescribeRepositories"), push.actions.toString)
    assertEquals(push.resources, "[local.ecr_repository_arn]")
    val vpce =
      sts.find(_.sid == "DescribeVpcEndpointsReadOnly").getOrElse(fail("no VPCE statement"))
    assertEquals(vpce.actions, Vector("ec2:DescribeVpcEndpoints"))
    assertEquals(vpce.resources, "[\"*\"]")
  }

  private lazy val identityLocals: String =
    blocks("locals").filter(_.root == "identity").map(_.body).mkString("\n")

  private def localValue(name: String): Option[String] =
    ("""(?m)^\s*""" + name + """\s*=\s*(.+?)\s*$""").r
      .findFirstMatchIn(identityLocals)
      .map(_.group(1))

  test("log grants use log-group:<name>:* (m5); no :log-stream: form remains") {
    val arns = localValue("service_log_group_arns").getOrElse(fail("no service_log_group_arns"))
    assert(
      arns.contains(""":log-group:${module.naming.service_log_group_names[r]}:*"]"""),
      s"service_log_group_arns = $arns"
    )
    assertEquals(localValue("service_log_stream_arns"), None)
    val identityText = tfFiles
      .filter(f => tfDir.relativize(f.getParent).toString == "identity")
      .map(f => stripComments(read(f)))
      .mkString("\n")
    assert(!identityText.contains("log-stream"), "identity still uses a log-stream ARN form")
    val write = statements("task_execution").find(_.sid == "WriteServiceLogs").get
    assertEquals(write.actions.toSet, Set("logs:CreateLogStream", "logs:PutLogEvents"))
    assertEquals(write.resources, "local.service_log_group_arns")
    val readLogs = statements("deployment").find(_.sid == "ReadServiceLogsForEvidence").get
    assertEquals(readLogs.actions.toSet, Set("logs:FilterLogEvents", "logs:GetLogEvents"))
    assertEquals(readLogs.resources, "local.service_log_group_arns")
  }

  test("table_prefix and vector_bucket_name default to the modules/naming names (IR12-3)") {
    def default(n: String) = variable("identity", n).flatMap(v => attr(v.body, "default"))
    assertEquals(default("table_prefix"), Some("null"))
    assertEquals(default("vector_bucket_name"), Some("null"))
    assertEquals(
      localValue("table_prefix"),
      Some("coalesce(var.table_prefix, module.naming.table_prefix)")
    )
    assertEquals(
      localValue("vector_bucket_name"),
      Some("coalesce(var.vector_bucket_name, module.naming.vector_bucket_name)")
    )
    assert(!identityLocals.contains("var.table_prefix}"), "an ARN still uses var.table_prefix")
    assert(
      !identityLocals.contains("var.vector_bucket_name}"),
      "an ARN uses var.vector_bucket_name"
    )
    assert(localValue("vector_bucket_arn").exists(_.contains("${local.vector_bucket_name}")))
    // The `data` root creates its stores from the same module outputs.
    val dataLocals = blocks("locals").filter(_.root == "data").map(_.body).mkString("\n")
    assert(dataLocals.contains("table_prefix       = module.naming.table_prefix"), dataLocals)
    assert(dataLocals.contains("vector_bucket_name = module.naming.vector_bucket_name"), dataLocals)
    // storage-it names are no longer the identity defaults (IR12-3 items 1-3).
    Vector("table_prefix", "vector_bucket_name").foreach { n =>
      assert(!default(n).exists(_.contains("scholarchain-it")), s"$n defaults to storage-it")
    }
  }

  // --- Runtime task-role statements (runtime-roles.tf locals, single-line object literals) -------

  final case class TaskStatement(
      sid: String,
      actions: String,
      resources: String,
      s3Prefixes: Option[Vector[String]],
      keys: Option[String],
      cypher: Option[String],
      line: String
  )

  private val ObjectLine = """^\s*\{\s*sid\s*=\s*"([^"]+)",(.*)\},?\s*$""".r

  private def field(rest: String, name: String): Option[String] =
    (name + """\s*=\s*(\[[^\]]*\]|[A-Za-z0-9_.\[\]"-]+)""").r.findFirstMatchIn(rest).map(_.group(1))

  private def parseObjects(text: String): Vector[TaskStatement] =
    text.linesIterator.collect { case ObjectLine(sid, rest) =>
      TaskStatement(
        sid,
        field(rest, "actions").getOrElse(""),
        field(rest, "resources").getOrElse(""),
        field(rest, "s3_prefixes").map(v => """local\.[a-z_]+""".r.findAllIn(v).toVector),
        field(rest, "keys"),
        field(rest, "cypher"),
        rest
      )
    }.toVector

  private lazy val roleStatements: Map[String, Vector[TaskStatement]] = {
    val text = stripComments(readRel("infra/terraform/identity/runtime-roles.tf"))
    val wfStart = text.indexOf("workflow_statements = concat(")
    val trStart = text.indexOf("task_role_statements = {")
    assert(wfStart >= 0 && trStart > wfStart, "runtime-roles.tf: statement locals not found")
    val workflow = parseObjects(text.substring(wfStart, trStart))
    val trEnd = matchBrace(text, text.indexOf('{', trStart))
    val section = text.substring(trStart, trEnd)
    val keys = """(?m)^\s*"([a-z-]+)"\s*=\s*(.*)$""".r.findAllMatchIn(section).toVector
    keys.zipWithIndex.map { case (m, i) =>
      val end = if (i + 1 < keys.size) keys(i + 1).start else section.length
      val value = m.group(2).trim
      val sts =
        if (value.startsWith("local.workflow_statements")) workflow
        else parseObjects(section.substring(m.start, end))
      m.group(1) -> sts
    }.toMap
  }

  private val AllRoles =
    Set("query-api", "query-worker", "jobs-api", "evidence-api", "graph-api", "explain-api")

  /** H12-E4 O-1 option A: the four reading task roles that get the run-bucket ListBucket. */
  private val Listers = Set("query-api", "query-worker", "jobs-api", "evidence-api")

  test(
    "runtime task roles: exactly the four readers have one unconditioned run-bucket ListBucket"
  ) {
    assertEquals(roleStatements.keySet, AllRoles)
    // H12-E4 O-1 option A (README section 13.9). Whether the unconditioned ListBucket turns a
    // missing-object 403 into a 404 is NOT asserted here: live verification, SWO-4.
    AllRoles.foreach { role =>
      val lists = roleStatements(role).filter(_.actions.contains("s3:ListBucket"))
      if (Listers.contains(role)) {
        assertEquals(lists.size, 1, s"$role ListBucket statements: $lists")
        val l = lists.head
        assertEquals(l.actions, "[\"s3:ListBucket\"]", role)
        assertEquals(l.resources, "[local.bucket_arn]", role)
        assertEquals(l.keys, Some("\"none\""), s"$role ListBucket has a LeadingKeys condition")
        assertEquals(l.cypher, Some("false"), s"$role ListBucket has a QueryLanguage condition")
        assertEquals(l.s3Prefixes, None, s"$role ListBucket still has s3_prefixes")
      } else assertEquals(lists, Vector.empty, s"$role has a ListBucket grant")
    }
    // No other bucket ARN in any ListBucket statement, in any role (also catches a second
    // resource added next to local.bucket_arn, and any bucket-level wildcard).
    roleStatements.foreach { case (role, sts) =>
      sts.filter(_.actions.contains("s3:ListBucket")).foreach { s =>
        assertEquals(s.resources, "[local.bucket_arn]", s"$role ${s.sid}: ListBucket resources")
      }
    }
    // local.bucket_arn is the base run bucket only (the base root's remote-state output).
    assertEquals(localValue("bucket"), Some("data.terraform_remote_state.base.outputs.bucket_name"))
    assertEquals(localValue("bucket_arn"), Some("\"arn:${local.partition}:s3:::${local.bucket}\""))
    // The task-execution role (shared) has no bucket-level grant at all.
    assert(
      !statements("task_execution").exists(_.actions.exists(_.startsWith("s3:"))),
      "task_execution has an s3 action"
    )
  }

  test("runtime task roles: no s3:prefix condition or prefix-list local remains (H12-E4 O-1)") {
    val identityCode = tfFiles
      .filter(f => tfRel(f).startsWith("infra/terraform/identity/"))
      .map(f => tfRel(f) -> stripComments(read(f)))
    assert(identityCode.nonEmpty, "no identity .tf files found")
    val forbidden = Vector("s3:prefix", "s3_prefixes", "store_list_prefix", "graph_list_prefix")
    val hits = for {
      (rel, code) <- identityCode
      word <- forbidden
      if code.contains(word)
    } yield s"$rel: $word"
    assert(hits.isEmpty, hits.mkString("\n"))
    assertEquals(localValue("store_list_prefix"), None)
    assertEquals(localValue("graph_list_prefix"), None)
    roleStatements.foreach { case (role, sts) =>
      sts.foreach(s => assertEquals(s.s3Prefixes, None, s"$role ${s.sid} has s3_prefixes"))
    }
    // The task policy renders exactly the LeadingKeys and QueryLanguage dynamic conditions.
    val task = policyDoc("task").body
    val statementContent = nested(task, "content").headOption.getOrElse(fail("no content"))
    val conditions = nested(statementContent, "content")
    assertEquals(conditions.size, 2, "expected only the LeadingKeys and QueryLanguage conditions")
    assert(
      conditions.exists(c =>
        c.contains("""test     = "ForAllValues:StringLike"""") &&
          c.contains("""variable = "dynamodb:LeadingKeys"""")
      ),
      task
    )
    assert(
      conditions.exists(c =>
        c.contains("""test     = "StringEqualsIgnoreCase"""") &&
          c.contains("""variable = "neptune-db:QueryLanguage"""")
      ),
      task
    )
    assert(!task.contains("s3:prefix"), task)
  }

  /**
   * The approved S3 object grants before H12-E4 (T12-2 run; review R-P12-1: ReadStoreObjects and
   * WriteLargeEvidenceBundles on query-api and query-worker, ReadLargeEvidenceBundles on jobs-api
   * and evidence-api, no S3 for graph-api and explain-api). H12-E4 changed only the ListBucket
   * statements, so every other S3 statement must be exactly this, per role.
   */
  private val WorkflowS3 = Vector(
    (
      "ReadStoreObjects",
      "[\"s3:GetObject\"]",
      "[local.semantic_context_objects, local.evidence_bundle_objects, local.graph_objects]"
    ),
    ("WriteLargeEvidenceBundles", "[\"s3:PutObject\"]", "[local.evidence_bundle_objects]")
  )
  private val ReaderS3 =
    Vector(("ReadLargeEvidenceBundles", "[\"s3:GetObject\"]", "[local.evidence_bundle_objects]"))
  private val ApprovedObjectS3: Map[String, Vector[(String, String, String)]] = Map(
    "query-api" -> WorkflowS3,
    "query-worker" -> WorkflowS3,
    "jobs-api" -> ReaderS3,
    "evidence-api" -> ReaderS3,
    "graph-api" -> Vector.empty,
    "explain-api" -> Vector.empty
  )

  test("runtime task roles: no new S3 object, write or delete action since the approved state") {
    assertEquals(ApprovedObjectS3.keySet, AllRoles)
    ApprovedObjectS3.foreach { case (role, expected) =>
      val s3 = roleStatements(role).filter(s =>
        s.actions.contains("s3:") && !s.actions.contains("s3:ListBucket")
      )
      assertEquals(s3.map(s => (s.sid, s.actions, s.resources)), expected, s"$role S3 statements")
      s3.foreach { s =>
        assertEquals(s.keys, Some("\"none\""), s"$role ${s.sid} keys")
        assertEquals(s.cypher, Some("false"), s"$role ${s.sid} cypher")
      }
    }
    // Across every task role: the only S3 actions are ListBucket, GetObject and PutObject, no
    // statement mixes ListBucket with another action, and no action anywhere deletes.
    val s3Action = """"(s3:[A-Za-z*]+)"""".r
    roleStatements.foreach { case (role, sts) =>
      sts.foreach { s =>
        val acts = s3Action.findAllMatchIn(s.actions).map(_.group(1)).toSet
        assert(
          acts.subsetOf(Set("s3:ListBucket", "s3:GetObject", "s3:PutObject")),
          s"$role ${s.sid}: S3 actions $acts"
        )
        if (acts.contains("s3:ListBucket"))
          assertEquals(acts, Set("s3:ListBucket"), s"$role ${s.sid} mixes ListBucket")
        assert(!s.line.contains("Delete"), s"$role ${s.sid}: delete action in ${s.line}")
        assert(!s.actions.contains("s3:*"), s"$role ${s.sid}: s3 wildcard")
      }
    }
    // The object ARNs keep their prefixes (no wider object read than before).
    assertEquals(
      localValue("semantic_context_objects"),
      Some("\"${local.bucket_arn}/${var.store_root_prefix}/semantic-context/*\"")
    )
    assertEquals(
      localValue("evidence_bundle_objects"),
      Some("\"${local.bucket_arn}/${var.store_root_prefix}/reports/evidence-bundles/*\"")
    )
    assertEquals(
      localValue("graph_objects"),
      Some("\"${local.bucket_arn}/${var.graph_root_prefix}/*\"")
    )
  }

  test(
    "runtime task roles: a role lists the run bucket if and only if it reads or writes objects"
  ) {
    roleStatements.foreach { case (role, sts) =>
      val objectGrants =
        sts.filter(s => s.actions.contains("s3:GetObject") || s.actions.contains("s3:PutObject"))
      val lists = sts.exists(_.actions.contains("s3:ListBucket"))
      if (objectGrants.nonEmpty) assert(lists, s"$role reads or writes objects without ListBucket")
      else assert(!lists, s"$role lists without reading")
    }
  }
}
