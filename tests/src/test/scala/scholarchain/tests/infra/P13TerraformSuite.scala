package scholarchain.tests.infra

import munit.FunSuite

/**
 * T13-1 item 4: text-level checks of the Phase 13 Terraform changes (I13-1, I13-2; H13-8, H13-15,
 * H13-16, M1, M5). No Terraform execution, no state, no AWS.
 */
class P13TerraformSuite extends FunSuite {
  import InfraSupport.*

  private def clean(rel: String): String = stripComments(readRel(rel))

  private def taskDefinition: Block =
    resources("aws_ecs_task_definition")
      .find(b => b.root == "runtime" && b.name == "service")
      .getOrElse(fail("runtime has no aws_ecs_task_definition.service"))

  test("runtime task definitions: skip_destroy = true and no track_latest (H13-8, HD-16)") {
    val td = taskDefinition
    assertEquals(attr(td.body, "skip_destroy"), Some("true"))
    val everywhere = tfFiles.map(f => tfRel(f) -> stripComments(read(f)))
    val tracking = everywhere.filter(_._2.contains("track_latest")).map(_._1)
    assertEquals(tracking, Vector.empty, "track_latest makes Terraform follow outside revisions")
    // Exactly one task-definition resource, so no second registrar exists in Terraform.
    assertEquals(resources("aws_ecs_task_definition").size, 1)
  }

  private lazy val runtimeMain: String = clean("infra/terraform/runtime/main.tf")

  private lazy val storeNames: Vector[String] =
    """name = "(SCHOLARCHAIN_STORE_[A-Z_]+)"""".r
      .findAllMatchIn(runtimeMain)
      .map(_.group(1))
      .toVector

  test("runtime: every role gets the same SCHOLARCHAIN_STORE_* variables; none is role-specific") {
    assertEquals(
      storeNames.toSet,
      Set(
        "SCHOLARCHAIN_STORE_CREDENTIALS",
        "SCHOLARCHAIN_STORE_DYNAMODB_TABLE_PREFIX",
        "SCHOLARCHAIN_STORE_GRAPH_ROOT",
        "SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT",
        "SCHOLARCHAIN_STORE_NEPTUNE_PORT",
        "SCHOLARCHAIN_STORE_ROOT",
        "SCHOLARCHAIN_STORE_VECTORS_BUCKET"
      )
    )
    assertEquals(storeNames.size, storeNames.distinct.size, s"a name is set twice: $storeNames")
    assert(
      runtimeMain.contains("""{ name = "SCHOLARCHAIN_STORE_CREDENTIALS", value = "container" }""")
    )
    // The store environment is one local without each.key: the same for all six roles.
    val i = runtimeMain.indexOf("store_environment = concat(")
    assert(i >= 0, "no local.store_environment")
    val body = runtimeMain.substring(i, runtimeMain.indexOf("\n  )\n", i))
    assert(!body.contains("each."), s"store_environment depends on the role:\n$body")
    // The task definition is per role over all six roles and appends exactly that local.
    val td = taskDefinition
    assert(
      td.body.contains("local.store_environment,"),
      "the task environment lacks the store vars"
    )
    val forEach = attr(td.body, "for_each").getOrElse(fail("no for_each"))
    val roles =
      Vector("query-api", "query-worker", "jobs-api", "evidence-api", "graph-api", "explain-api")
    val rolesSource = clean("infra/terraform/runtime/variables.tf") + runtimeMain +
      clean("infra/terraform/runtime/ecs.tf")
    roles.foreach(r =>
      assert(rolesSource.contains(s"\"$r\""), s"role $r not in the runtime root ($forEach)")
    )
  }

  test(
    "runtime: no SCHOLARCHAIN_RAG_BEDROCK_* variable in Terraform; the deployed config is live (Sv14-1)"
  ) {
    val runtime = tfFiles.filter(f => tfRel(f).startsWith("infra/terraform/runtime/"))
    runtime.foreach { f =>
      assert(!stripComments(read(f)).contains("SCHOLARCHAIN_RAG_BEDROCK"), tfRel(f))
    }
    // Sv14-1: the deployed configuration runs live with the bedrock values in the image, so no
    // task variable is needed (a task variable would silently replace the model).
    val conf =
      readRel("modules/services/src/main/resources/scholarchain/services/application.aws.conf")
    val code = conf.linesIterator.filterNot(_.trim.startsWith("#")).mkString("\n")
    assert(code.contains("mode = \"live\""), "the deployed runtime is not live")
    assert(!code.contains("mode = \"offline\""), "the deployed runtime still names offline")
    Vector(
      "model-id = \"us.anthropic.claude-haiku-4-5-20251001-v1:0\"",
      "region = \"us-east-2\"",
      "max-tokens = 1024",
      "temperature = 0",
      "api-call-timeout-seconds = 9",
      "llm-enabled = false",
      "indexes = [\"researcher-profile-v1\"]"
    ).foreach(v => assert(code.contains(v), s"application.aws.conf lacks $v"))
    assertEquals("""(?m)^\s*bedrock\s*\{""".r.findAllIn(code).size, 1, "one bedrock block")
    // T14-4 (R-P14-3b MA1): bedrock.max-tokens above is NOT read by ModelSynthesizer; the
    // effective output bound is scholarchain.rag.runtime.budgets.max-output-tokens. Pin a budgets
    // block, before the first bedrock block, whose body sets max-output-tokens = 1024 exactly.
    val firstBedrock = """(?m)^\s*bedrock\s*\{""".r
      .findFirstMatchIn(code)
      .map(_.start)
      .getOrElse(fail("no bedrock block"))
    val budgetsBlock =
      """(?m)^\s*budgets\s*\{([^{}]*)\}""".r
        .findAllMatchIn(code)
        .find(_.start < firstBedrock)
        .getOrElse(fail("no budgets { ... } block before the first bedrock { (the output bound)"))
    assert(
      """(?m)^\s*max-output-tokens\s*=\s*1024\s*$""".r.findFirstIn(budgetsBlock.group(1)).isDefined,
      s"the budgets block before bedrock lacks max-output-tokens = 1024, the effective output " +
        s"bound (bedrock.max-tokens is not read): ${budgetsBlock.matched}"
    )
    assert(
      code.indexOf("max-output-tokens = 1024") < firstBedrock,
      "max-output-tokens = 1024 must appear before the first bedrock {"
    )
    assert(
      """(?s)semantic\s*\{\s*enabled\s*=\s*true""".r.findFirstIn(code).isDefined,
      "semantic context is not enabled"
    )
  }

  test("no terraform_remote_state sets defaults (a missing dependency fails the plan)") {
    val remote = blocks("data").filter(_.tpe == "terraform_remote_state")
    assert(remote.size >= 4, s"expected the runtime reads at least: ${remote.map(_.where)}")
    remote.foreach { b =>
      assert(
        !"""(?m)^\s*defaults\s*=""".r.findFirstIn(b.body).isDefined,
        s"${b.where} sets defaults"
      )
    }
    val runtimeReads = remote.filter(_.root == "runtime").map(_.name).toSet
    assertEquals(runtimeReads, Set("base", "neptune", "network", "identity"))
    // The endpoint is the only try(): neptune_enabled and port are read strictly.
    assertEquals("""try\(""".r.findAllIn(runtimeMain).size, 1, runtimeMain)
    assert(
      runtimeMain.contains(
        "neptune_endpoint = local.neptune_enabled ? try(data.terraform_remote_state.neptune.outputs.cluster_endpoint, null) : null"
      )
    )
    // A desired count above 0 needs the endpoint (ecs.tf precondition).
    val ecs = clean("infra/terraform/runtime/ecs.tf")
    assert(
      ecs.contains(
        "condition     = var.desired_counts[each.key] == 0 || local.neptune_endpoint != null"
      )
    )
  }

  test("identity M5: query_embedding_enabled defaults false; Titan only in its own statement") {
    val v = variable("identity", "query_embedding_enabled").getOrElse(fail("no variable"))
    assertEquals(attr(v.body, "default"), Some("false"))
    assertEquals(attr(v.body, "type"), Some("bool"))
    assertEquals(
      variable("identity", "model_invoke_enabled").flatMap(b => attr(b.body, "default")),
      Some("false")
    )
    val rr = clean("infra/terraform/identity/runtime-roles.tf")
    val titanLines = rr.linesIterator.filter(_.contains("local.embedding_model_arn")).toVector
    assertEquals(titanLines.size, 1, titanLines.mkString("\n"))
    assert(titanLines.head.contains("sid = \"InvokeQueryEmbeddingModel\""), titanLines.head)
    assert(titanLines.head.contains("actions = [\"bedrock:InvokeModel\"]"), titanLines.head)
    assert(titanLines.head.contains("resources = [local.embedding_model_arn]"), titanLines.head)
    assert(rr.contains("var.query_embedding_enabled ? ["), "the Titan statement is not gated")
    val gen = rr.linesIterator.filter(_.contains("sid = \"InvokeApprovedModels\"")).toVector
    assertEquals(gen.size, 1)
    assert(gen.head.contains("resources = var.generation_model_arns"), gen.head)
    assert(
      !rr.contains("local.model_arns"),
      "the generation statement still lists the embedding model"
    )
    // No other Bedrock action anywhere in identity.
    val identity = tfFiles
      .filter(f => tfRel(f).startsWith("infra/terraform/identity/"))
      .map(f => stripComments(read(f)))
    val bedrock = identity.flatMap(t => """"bedrock:[A-Za-z*]+"""".r.findAllIn(t)).toSet
    assertEquals(bedrock, Set("\"bedrock:InvokeModel\""))
  }

  test("data H13-15: the ingest role has exactly the six SQS actions on the queue and the DLQ") {
    val doc = blocks("data")
      .find(b =>
        b.root == "data" && b.tpe == "aws_iam_policy_document" && b.name == "embedding_ingest"
      )
      .getOrElse(fail("no embedding_ingest policy document"))
    val sqs = nested(doc.body, "statement").filter(_.contains("sqs:"))
    assertEquals(sqs.size, 1, sqs.mkString("\n---\n"))
    val st = sqs.head
    assertEquals(attr(st, "sid"), Some("\"EmbeddingQueueAndDeadLetterQueue\""))
    assertEquals(attr(st, "effect"), Some("\"Allow\""))
    assertEquals(
      stringList(st, "actions").map(_.toSet),
      Some(
        Set(
          "sqs:ChangeMessageVisibility",
          "sqs:DeleteMessage",
          "sqs:GetQueueAttributes",
          "sqs:GetQueueUrl",
          "sqs:ReceiveMessage",
          "sqs:SendMessage"
        )
      )
    )
    assertEquals(stringList(st, "actions").map(_.size), Some(6))
    assertEquals(
      attr(st, "resources"),
      Some("[local.embedding_queue_arn, local.embedding_dlq_arn]")
    )
    assert(!st.contains("condition"), "unexpected condition")
    // Forbidden anywhere in data and identity: purge, queue mutation, redrive (message move), "*".
    val code = tfFiles
      .filter(f =>
        tfRel(f).startsWith("infra/terraform/data/") || tfRel(f)
          .startsWith("infra/terraform/identity/")
      )
      .map(f => tfRel(f) -> stripComments(read(f)))
    for (
      (rel, t) <- code;
      w <- Vector("PurgeQueue", "DeleteQueue", "SetQueueAttributes", "MessageMoveTask", "\"sqs:*\"")
    ) {
      assert(!t.contains(w), s"$rel grants $w")
    }
    // Only the data ingest role holds SQS actions (the query worker keeps its DynamoDB claim).
    val holders = code.filter(_._2.contains("\"sqs:")).map(_._1)
    assertEquals(holders, Vector("infra/terraform/data/iam.tf"))
    // The ARNs name the workflow root's queues through the same modules/naming outputs.
    val dataMain = clean("infra/terraform/data/main.tf")
    assert(dataMain.contains("${module.naming.embedding_queue_name}\""), dataMain)
    assert(dataMain.contains("${module.naming.embedding_dlq_name}\""), dataMain)
    val wf = clean("infra/terraform/workflow/sqs.tf")
    assert("""name\s+=\s+module\.naming\.embedding_queue_name""".r.findFirstIn(wf).nonEmpty)
    assert("""name\s+=\s+module\.naming\.embedding_dlq_name""".r.findFirstIn(wf).nonEmpty)
    // The policy document follows the role's count (n2: a disabled role reads no document).
    assertEquals(attr(doc.body, "count"), Some("var.embedding_ingest_enabled ? 1 : 0"))
  }

  test("neptune H13-16: groups gated, family derived, query timeout in the instance group only") {
    val cluster = resources("aws_neptune_cluster_parameter_group").filter(_.root == "neptune")
    val instance = resources("aws_neptune_parameter_group").filter(_.root == "neptune")
    assertEquals(cluster.size, 1)
    assertEquals(instance.size, 1)
    Vector(cluster.head, instance.head).foreach { g =>
      assertEquals(attr(g.body, "count"), Some("var.neptune_enabled ? 1 : 0"), g.where)
      assertEquals(attr(g.body, "family"), Some("local.parameter_group_family"), g.where)
      assert(attr(g.body, "name_prefix").nonEmpty && attr(g.body, "name").isEmpty, g.where)
      val lc = nested(g.body, "lifecycle").mkString
      assert(lc.contains("create_before_destroy = true"), g.where)
      assert(
        lc.contains(
          "var.parameter_group_family == null || var.parameter_group_family == local.parameter_group_family"
        ),
        g.where
      )
    }
    assert(!cluster.head.body.contains("neptune_query_timeout"), "timeout in the cluster group")
    val params = nested(instance.head.body, "parameter")
    assertEquals(params.size, 1, params.toString)
    assert(params.head.contains("name  = \"neptune_query_timeout\""), params.head)
    // Exactly one place in all Terraform sets the parameter.
    val all = tfFiles.map(f => stripComments(read(f))).mkString("\n")
    assertEquals("\"neptune_query_timeout\"".r.findAllIn(all).size, 1)
    // The family is derived from the exact engine version: 1.N.x.y -> neptune1.N.
    val main = clean("infra/terraform/neptune/main.tf")
    assert(
      main.contains(
        "parameter_group_family = var.engine_version == null ? null : \"neptune${join(\".\", slice(split(\".\", var.engine_version), 0, 2))}\""
      ),
      "the family derivation changed"
    )
    def derive(v: String): String = "neptune" + v.split('.').take(2).mkString(".")
    assertEquals(derive("1.4.5.1"), "neptune1.4")
    assertEquals(derive("1.5.0.0"), "neptune1.5")
    // The cluster and instance refer to the counted groups (only reachable when enabled).
    val nep = clean("infra/terraform/neptune/neptune.tf")
    assert(nep.contains("aws_neptune_cluster_parameter_group.cluster[0].name"))
    assert(nep.contains("aws_neptune_parameter_group.instance[0].name"))
  }

  test("runtime outputs: services_backend_ready and the non-secret store environment") {
    val outs = blocks("output").filter(_.root == "runtime").map(b => b.tpe -> b.body).toMap
    assertEquals(
      outs.get("services_backend_ready").flatMap(attr(_, "value")),
      Some("var.services_backend_ready")
    )
    val env = outs.getOrElse("task_store_environment", fail("no task_store_environment output"))
    assert(
      """value\s+=\s+\{ for e in local\.store_environment : e\.name => e\.value \}""".r
        .findFirstIn(env)
        .nonEmpty,
      env
    )
  }
}
