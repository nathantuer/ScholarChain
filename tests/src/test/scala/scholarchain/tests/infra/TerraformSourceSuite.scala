package scholarchain.tests.infra

import munit.FunSuite
import scholarchain.storage.vectors.{DistanceMetric, IndexSchemas, IndexSpec}

/**
 * T12-1 item 2: Terraform source checks by text scan (no Terraform execution, no state, no AWS).
 * Sources: decision register H12-A1..A16 (docs/agent-runs/phase-12/decision-register.md) and the
 * security checklist in infra/terraform/README.md section 13.8.
 */
class TerraformSourceSuite extends FunSuite {
  import InfraSupport.*

  private val expectedRoots = Vector(
    "base",
    "data",
    "emr-run",
    "foundation",
    "identity",
    "loader-host",
    "neptune",
    "neptune-it",
    "network",
    "observability",
    "runtime",
    "storage-it",
    "workflow"
  )

  private def clean(rel: String): String = stripComments(readRel(rel))

  private def defaultOf(root: String, name: String): Option[String] =
    variable(root, name).flatMap(v => attr(v.body, "default"))

  // ----------------------------------------------------------------------------------------------
  // Pins (H12-A3)
  // ----------------------------------------------------------------------------------------------

  test("the Terraform roots are exactly the known roots (thirteen with loader-host, IN14-4)") {
    assertEquals(tfRoots, expectedRoots)
    assertEquals(expectedRoots.size, 13)
  }

  expectedRoots.foreach { root =>
    test(
      s"$root: required_version = \"= 1.17.0\" and hashicorp/aws = \"= 6.73.0\", nothing unpinned"
    ) {
      val v = clean(s"infra/terraform/$root/versions.tf")
      assert("""required_version\s*=\s*"= 1\.17\.0"""".r.findFirstIn(v).nonEmpty, v)
      assert(
        """(?s)aws\s*=\s*\{\s*source\s*=\s*"hashicorp/aws"\s*version\s*=\s*"= 6\.73\.0"\s*\}""".r
          .findFirstIn(v)
          .nonEmpty,
        v
      )
      val versions =
        """(?m)^\s*version\s*=\s*"([^"]*)"""".r.findAllMatchIn(v).map(_.group(1)).toVector
      assert(versions.nonEmpty)
      versions.foreach(x =>
        assert("""= \d+\.\d+\.\d+""".r.matches(x), s"$root: unpinned version '$x'")
      )
      // Every other .tf file of the root declares no terraform block of its own.
      tfFiles
        .filter(f => tfDir.relativize(f.getParent).toString == root)
        .filterNot(_.getFileName.toString == "versions.tf")
        .foreach { f =>
          assert(
            """(?m)^\s*terraform\s*\{""".r.findFirstIn(stripComments(read(f))).isEmpty,
            s"second terraform block in ${tfRel(f)}"
          )
        }
    }
  }

  // ----------------------------------------------------------------------------------------------
  // Billable resources behind a flag that defaults to false, or a zero count (H12-A16, H12-A12)
  // ----------------------------------------------------------------------------------------------

  private val gatedTypes = Set(
    "aws_neptune_cluster",
    "aws_neptune_cluster_instance",
    "aws_budgets_budget",
    "aws_cloudwatch_dashboard",
    "aws_cloudwatch_metric_alarm",
    "aws_emr_managed_scaling_policy",
    "aws_apigatewayv2_api",
    "aws_apigatewayv2_vpc_link",
    "aws_apigatewayv2_stage",
    "aws_apigatewayv2_integration",
    "aws_apigatewayv2_route",
    "aws_service_discovery_private_dns_namespace",
    "aws_service_discovery_service"
  )

  private def isInterfaceEndpoint(b: Block): Boolean =
    b.tpe == "aws_vpc_endpoint" && attr(b.body, "vpc_endpoint_type").contains("\"Interface\"")

  /** Flags (`var.<name>_enabled`) that gate a block, through at most one local. */
  private def gatingFlags(b: Block): Set[String] = {
    val gate = attr(b.body, "count").orElse(attr(b.body, "for_each")).getOrElse("")
    val direct = """var\.([a-z0-9_]+_enabled)""".r.findAllMatchIn(gate).map(_.group(1)).toSet
    if (direct.nonEmpty) direct
    else {
      val locals = """local\.([a-z0-9_]+)""".r.findAllMatchIn(gate).map(_.group(1)).toSet
      val localDefs = blocks("locals").filter(_.root == b.root).map(_.body).mkString("\n")
      locals.flatMap { l =>
        ("""(?m)^\s*""" + l + """\s*=\s*(.+)$""").r
          .findFirstMatchIn(localDefs)
          .toVector
          .flatMap(m =>
            """var\.([a-z0-9_]+_enabled)""".r.findAllMatchIn(m.group(1)).map(_.group(1))
          )
      }
    }
  }

  test("every billable resource is created only behind *_enabled flags that default to false") {
    val gated = blocks("resource").filter(b => gatedTypes.contains(b.tpe) || isInterfaceEndpoint(b))
    assert(gated.size >= 10, s"expected the billable resources, found ${gated.map(_.where)}")
    val problems = gated.flatMap { b =>
      val flags = gatingFlags(b)
      if (flags.isEmpty) Vector(s"${b.where}: no *_enabled flag in count or for_each")
      else
        flags.toVector.flatMap { f =>
          defaultOf(b.root, f) match {
            case Some("false") => Vector.empty
            case other => Vector(s"${b.where}: flag $f defaults to ${other.getOrElse("<none>")}")
          }
        }
    }
    assert(problems.isEmpty, problems.mkString("\n"))
  }

  test("interface endpoints, Neptune, the budget and ingress are gated (named flags)") {
    def flagsOf(root: String, tpe: String) =
      blocks("resource").filter(b => b.root == root && b.tpe == tpe).flatMap(gatingFlags).toSet
    assertEquals(flagsOf("network", "aws_vpc_endpoint"), Set("interface_endpoints_enabled"))
    assertEquals(flagsOf("neptune", "aws_neptune_cluster"), Set("neptune_enabled"))
    assertEquals(flagsOf("neptune", "aws_neptune_cluster_instance"), Set("neptune_enabled"))
    assertEquals(flagsOf("foundation", "aws_budgets_budget"), Set("budget_enabled"))
    assertEquals(flagsOf("network", "aws_apigatewayv2_api"), Set("ingress_enabled"))
    assertEquals(
      flagsOf("emr-run", "aws_emr_managed_scaling_policy"),
      Set("managed_scaling_enabled")
    )
  }

  test("ECS desired counts default to 0 for all six roles and are the only desired_count source") {
    val d = variable("runtime", "desired_counts").getOrElse(fail("no desired_counts")).body
    val entries =
      """"([a-z-]+)"\s*=\s*(\d+)""".r.findAllMatchIn(d).map(m => m.group(1) -> m.group(2)).toMap
    assertEquals(
      entries.keySet,
      Set("query-api", "query-worker", "jobs-api", "evidence-api", "graph-api", "explain-api")
    )
    assert(entries.values.forall(_ == "0"), s"non-zero default desired count: $entries")
    val services = resources("aws_ecs_service")
    assertEquals(services.size, 1)
    assertEquals(attr(services.head.body, "desired_count"), Some("var.desired_counts[each.key]"))
    val others = allBlocks
      .filter(b => b.kind == "resource" && b.tpe != "aws_ecs_service")
      .filter(b => """(?m)^\s*desired_count\s*=""".r.findFirstIn(b.body).nonEmpty)
    assert(others.isEmpty, others.map(_.where).mkString("\n"))
    assertEquals(defaultOf("runtime", "services_backend_ready"), Some("false"))
  }

  test("ECS services: private subnets only, no public IP, no exec, circuit breaker on") {
    val s = resources("aws_ecs_service").head.body
    val net =
      nested(s, "network_configuration").headOption.getOrElse(fail("no network_configuration"))
    assertEquals(attr(net, "assign_public_ip"), Some("false"))
    assertEquals(attr(net, "subnets"), Some("local.network.app_subnet_ids"))
    assertEquals(attr(s, "enable_execute_command"), Some("false"))
    val cb = nested(s, "deployment_circuit_breaker").head
    assertEquals(attr(cb, "enable"), Some("true"))
  }

  // ----------------------------------------------------------------------------------------------
  // EMR (H12-A13)
  // ----------------------------------------------------------------------------------------------

  test("EMR managed scaling: off by default, maximum above the starting capacity and bounded") {
    assertEquals(defaultOf("emr-run", "managed_scaling_enabled"), Some("false"))
    val core = defaultOf("emr-run", "core_instance_count").map(_.toInt).getOrElse(fail("no core"))
    val max =
      defaultOf("emr-run", "managed_scaling_max_units").map(_.toInt).getOrElse(fail("no max"))
    assert(max > core, s"default maximum $max is not above the starting core count $core")
    def allowed(name: String): Vector[Int] = {
      val body = variable("emr-run", name).getOrElse(fail(name)).body
      """contains\(\[([0-9, ]+)\],\s*var\.""".r
        .findFirstMatchIn(body)
        .map(_.group(1).split(",").toVector.map(_.trim.toInt))
        .getOrElse(fail(s"$name has no contains([..]) validation"))
    }
    val maxAllowed = allowed("managed_scaling_max_units")
    val coreAllowed = allowed("core_instance_count")
    assert(maxAllowed.max <= 3, s"scaling maximum not bounded to 3: $maxAllowed")
    assert(coreAllowed.max <= 2, s"core count not bounded to 2: $coreAllowed")
    val policy = resources("aws_emr_managed_scaling_policy").head.body
    assert(
      policy.contains("var.managed_scaling_max_units > var.core_instance_count"),
      "no precondition"
    )
    val limits = nested(policy, "compute_limits").head
    assertEquals(attr(limits, "minimum_capacity_units"), Some("var.core_instance_count"))
    assertEquals(attr(limits, "maximum_capacity_units"), Some("var.managed_scaling_max_units"))
    assertEquals(
      attr(limits, "maximum_ondemand_capacity_units"),
      Some("var.managed_scaling_max_units")
    )
  }

  test("EMR cluster: no Spot, ends without steps, idle auto-termination <= 900 s, bounded steps") {
    val emr =
      clean("infra/terraform/emr-run/main.tf") + clean("infra/terraform/emr-run/variables.tf")
    assert(
      !emr.contains("bid_price") && !emr.toUpperCase.contains("SPOT"),
      "Spot configuration found"
    )
    val c = resources("aws_emr_cluster")
    assertEquals(c.map(_.root), Vector("emr-run"))
    val body = c.head.body
    assertEquals(attr(body, "keep_job_flow_alive_when_no_steps"), Some("false"))
    assertEquals(attr(body, "termination_protection"), Some("false"))
    assertEquals(defaultOf("emr-run", "idle_timeout_seconds"), Some("900"))
    assert(
      variable("emr-run", "idle_timeout_seconds").exists(
        _.body.contains("var.idle_timeout_seconds <= 900")
      )
    )
    assert(body.contains("""action_on_failure = "TERMINATE_CLUSTER""""))
    assert(body.contains("""s.args[0] == "timeout""""), "no bounded-step precondition")
    // The cluster is launched only by an explicit run: the run inputs have no default.
    Vector("started_at", "jar_key", "jar_sha256").foreach { v =>
      assertEquals(defaultOf("emr-run", v), None, s"$v must have no default")
    }
  }

  // ----------------------------------------------------------------------------------------------
  // Network (H12-A4, H12-A6)
  // ----------------------------------------------------------------------------------------------

  test("no NAT gateway, no Elastic IP, no NAT route anywhere") {
    val bad = blocks("resource").filter(b => Set("aws_nat_gateway", "aws_eip").contains(b.tpe))
    assert(bad.isEmpty, bad.map(_.where).mkString("\n"))
    val natRoutes = allBlocks.filter(_.body.contains("nat_gateway_id"))
    assert(natRoutes.isEmpty, natRoutes.map(_.where).mkString("\n"))
  }

  test("network: private subnets in two AZs, no public IP, no route of its own to the internet") {
    val subnets = resources("aws_subnet").filter(_.root == "network")
    assertEquals(subnets.map(_.name).sorted, Vector("app", "data"))
    subnets.foreach { s =>
      assertEquals(attr(s.body, "map_public_ip_on_launch"), Some("false"), s.where)
      assertEquals(attr(s.body, "count"), Some("2"), s.where)
    }
    assertEquals(resources("aws_route").filter(_.root == "network"), Vector.empty)
    assertEquals(resources("aws_internet_gateway").map(_.root), Vector("base"))
  }

  test("no security group ingress from 0.0.0.0/0 or ::/0") {
    val ruleProblems = resources("aws_vpc_security_group_ingress_rule").flatMap { r =>
      Vector("cidr_ipv4", "cidr_ipv6").flatMap(a =>
        attr(r.body, a).map(v => s"${r.where}: $a = $v")
      )
    }
    assert(ruleProblems.isEmpty, s"ingress from a CIDR block:\n${ruleProblems.mkString("\n")}")
    val inline =
      resources("aws_security_group").flatMap(sg => nested(sg.body, "ingress").map(sg.where -> _))
    val open = inline.filter { case (_, b) => b.contains("0.0.0.0/0") || b.contains("::/0") }
    assert(open.isEmpty, open.map(_._1).mkString("\n"))
    val legacy = resources("aws_security_group_rule").filter(_.body.contains("\"ingress\""))
    assert(legacy.forall(r => !r.body.contains("0.0.0.0/0") && !r.body.contains("::/0")))
  }

  test("ingress: no $default or greedy route; /metrics, /healthz and /readyz are not routed") {
    val naming = blocks("locals").filter(_.root == "modules/naming").map(_.body).mkString("\n")
    val routes = """(?s)public_routes\s*=\s*\{(.*?)\n\s*\}""".r
      .findFirstMatchIn(naming)
      .map(m => """"([A-Z]+ [^"]+)"\s*=""".r.findAllMatchIn(m.group(1)).map(_.group(1)).toVector)
      .getOrElse(fail("no public_routes"))
    assertEquals(routes.size, 8, routes.mkString("\n"))
    routes.foreach { r =>
      assert(!r.contains("$default") && !r.contains("proxy+"), r)
      assert(!Vector("/metrics", "/healthz", "/readyz").exists(p => r.endsWith(" " + p)), r)
    }
    val route = resources("aws_apigatewayv2_route").head.body
    assertEquals(attr(route, "route_key"), Some("each.key"))
    assert(attr(route, "for_each").exists(_.contains("module.naming.public_routes")))
  }

  // ----------------------------------------------------------------------------------------------
  // IAM (H12-A7; README section 13.8: the documented "*" resource exceptions)
  // ----------------------------------------------------------------------------------------------

  /** (policy document, sid) -> exact actions allowed on Resource "*", README section 13.8. */
  private val starExceptions: Map[(String, String), Set[String]] = Map(
    ("task_execution", "EcrAuthToken") -> Set("ecr:GetAuthorizationToken"),
    ("deployment", "EcrAuthToken") -> Set("ecr:GetAuthorizationToken"),
    ("deployment", "ListTasksInCluster") -> Set("ecs:ListTasks"),
    ("deployment", "DescribeTaskDefinitions") -> Set("ecs:DescribeTaskDefinition"),
    // IR12-3 (review R-P12-1 M1): documented in README section 13.8 and PLANNING.md section 5.
    ("deployment", "DescribeVpcEndpointsReadOnly") -> Set("ec2:DescribeVpcEndpoints"),
    ("step_functions", "StateMachineLogDelivery") -> Set(
      "logs:CreateLogDelivery",
      "logs:GetLogDelivery",
      "logs:UpdateLogDelivery",
      "logs:DeleteLogDelivery",
      "logs:ListLogDeliveries",
      "logs:PutResourcePolicy",
      "logs:DescribeResourcePolicies",
      "logs:DescribeLogGroups"
    )
  )

  test(
    "IAM: no '*' or service-wide action in any Allow; '*' resource only for the documented cases"
  ) {
    val docs = blocks("data").filter(_.tpe == "aws_iam_policy_document")
    assert(docs.size >= 20, s"policy documents found: ${docs.size}")
    val problems = Vector.newBuilder[String]
    val starSeen = Vector.newBuilder[(String, String)]
    docs.foreach { d =>
      nested(d.body, "statement").foreach { st =>
        val effect = attr(st, "effect").getOrElse("\"Allow\"")
        val sid = attr(st, "sid").map(_.stripPrefix("\"").stripSuffix("\"")).getOrElse("")
        val actions = stringList(st, "actions").getOrElse(Vector.empty)
        val res = stringList(st, "resources").getOrElse(Vector.empty)
        if (effect == "\"Allow\"") {
          if (attr(st, "not_actions").nonEmpty || attr(st, "not_resources").nonEmpty)
            problems += s"${d.where} $sid: NotAction or NotResource in an Allow"
          actions.filter(a => a == "*" || a.endsWith(":*")).foreach { a =>
            problems += s"${d.where} $sid: wildcard action $a"
          }
          if (res.contains("*")) {
            starSeen += (d.name -> sid)
            starExceptions.get(d.name -> sid) match {
              case None =>
                problems += s"${d.where} $sid: Resource \"*\" is not a documented exception"
              case Some(ok) if actions.toSet != ok =>
                problems += s"${d.where} $sid: Resource \"*\" with actions ${actions.mkString(",")}"
              case _ => ()
            }
          }
        }
      }
    }
    val p = problems.result()
    assert(p.isEmpty, p.mkString("\n"))
    assertEquals(starSeen.result().toSet, starExceptions.keySet)
  }

  test("IAM: the ecs:ListTasks '*' grant keeps its ecs:cluster condition") {
    val d =
      blocks("data").find(b => b.tpe == "aws_iam_policy_document" && b.name == "deployment").get
    val st = nested(d.body, "statement").find(_.contains("\"ListTasksInCluster\"")).get
    assert(st.contains("""variable = "ecs:cluster""""), st)
  }

  // ----------------------------------------------------------------------------------------------
  // Secrets (H12-A7)
  // ----------------------------------------------------------------------------------------------

  test("no secret version resource, no secret value, task secrets by ARN only") {
    assertEquals(resources("aws_secretsmanager_secret_version"), Vector.empty)
    val withValue = allBlocks.filter(b =>
      """(?m)^\s*(secret_string|secret_binary|password)\s*=""".r.findFirstIn(b.body).nonEmpty
    )
    assert(withValue.isEmpty, withValue.map(_.where).mkString("\n"))
    val texts = tfFiles.map(f => tfRel(f) -> read(f)) :+
      ("infra/terraform/environments/course.tfvars.example" -> readRel(
        "infra/terraform/environments/course.tfvars.example"
      ))
    val leaks = texts.filter { case (_, t) =>
      """AKIA[0-9A-Z]{16}|ASIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----""".r
        .findFirstIn(t)
        .nonEmpty
    }
    assert(leaks.isEmpty, leaks.map(_._1).mkString("\n"))
    val td = resources("aws_ecs_task_definition").head.body
    assert(
      td.contains(
        """{ name = "SCHOLARCHAIN_API_KEY_HASHES", valueFrom = local.api_key_secret_arn }"""
      )
    )
  }

  // ----------------------------------------------------------------------------------------------
  // Data stores (H12-A8, H12-A10, H12-A12)
  // ----------------------------------------------------------------------------------------------

  test("every S3 bucket has a public access block with all four settings true") {
    val buckets = resources("aws_s3_bucket")
    assert(buckets.nonEmpty)
    buckets.foreach { b =>
      val pab = resources("aws_s3_bucket_public_access_block").filter(p =>
        p.root == b.root && attr(p.body, "bucket").contains(s"aws_s3_bucket.${b.name}.id")
      )
      assertEquals(pab.size, 1, s"no public access block for ${b.where}")
      Vector(
        "block_public_acls",
        "block_public_policy",
        "ignore_public_acls",
        "restrict_public_buckets"
      )
        .foreach(a => assertEquals(attr(pab.head.body, a), Some("true"), s"${b.where} $a"))
    }
  }

  test("ECR repositories: IMMUTABLE tags and scan on push") {
    val repos = resources("aws_ecr_repository")
    assert(repos.nonEmpty)
    repos.foreach { r =>
      assertEquals(attr(r.body, "image_tag_mutability"), Some("\"IMMUTABLE\""), r.where)
      val scan = nested(r.body, "image_scanning_configuration").headOption.getOrElse(fail(r.where))
      assertEquals(attr(scan, "scan_on_push"), Some("true"), r.where)
      assertEquals(attr(r.body, "force_delete"), Some("false"), r.where)
    }
  }

  test("DynamoDB (data root): on demand, TTL on expiresAt for QuerySession only") {
    val t = resources("aws_dynamodb_table").find(_.root == "data").getOrElse(fail("no data tables"))
    assertEquals(attr(t.body, "billing_mode"), Some("\"PAY_PER_REQUEST\""))
    assert(t.body.contains("""for_each = each.key == "query-session" ? [1] : []"""), t.body)
    val ttl = nested(t.body, "content").headOption.getOrElse(fail("no ttl content"))
    assertEquals(attr(ttl, "attribute_name"), Some("\"expiresAt\""))
    assertEquals(attr(ttl, "enabled"), Some("true"))
    val naming = blocks("locals").filter(_.root == "modules/naming").map(_.body).mkString("\n")
    assert(naming.contains("\"query-session\""), "query-session is not one of the table suffixes")
  }

  /** Evaluates the two forms used for an index's key list in the naming and storage-it locals. */
  private def indexMap(localsBody: String): Map[String, Vector[String]] = {
    val common = stringList(localsBody, "common_non_filterable").getOrElse(fail("no common keys"))
    val block = """(?s)production_indexes\s*=\s*\{(.*?)\n\s*\}""".r
      .findFirstMatchIn(localsBody)
      .map(_.group(1))
      .getOrElse(fail("no production_indexes"))
    """(?m)^\s*"([a-z0-9-]+)"\s*=\s*(.+?)\s*$""".r
      .findAllMatchIn(block)
      .map { m =>
        val expr = m.group(2)
        val keys =
          if (expr == "local.common_non_filterable") common
          else
            """^sort\(concat\(local\.common_non_filterable,\s*\[(.*)\]\)\)$""".r
              .findFirstMatchIn(expr)
              .map(mm =>
                (common ++ """"([^"]+)"""".r.findAllMatchIn(mm.group(1)).map(_.group(1))).sorted
              )
              .getOrElse(fail(s"unknown index key expression: $expr"))
        m.group(1) -> keys.sorted
      }
      .toMap
  }

  test("S3 Vectors: the five production indexes match IndexSchemas.all(1024), cosine, float32") {
    val schemas = IndexSchemas.all(1024).fold(e => fail(e), identity)
    val expected = schemas.map(s => s.spec.name -> s.spec.nonFilterableKeys.sorted).toMap
    assertEquals(expected.size, 5)
    schemas.foreach { s =>
      assertEquals(s.spec.metric, DistanceMetric.Cosine)
      assertEquals(s.spec.dataType, IndexSpec.Float32)
    }
    val naming = blocks("locals").filter(_.root == "modules/naming").map(_.body).mkString("\n")
    assertEquals(indexMap(naming), expected, "modules/naming production_indexes")
    val storageIt = blocks("locals").filter(_.root == "storage-it").map(_.body).mkString("\n")
    assertEquals(indexMap(storageIt), expected, "storage-it production_indexes")
    val dim = blocks("output").find(b =>
      b.root == "modules/naming" && b.tpe == "production_index_dimension"
    )
    assertEquals(dim.flatMap(o => attr(o.body, "value")), Some("1024"))
    val idx =
      resources("aws_s3vectors_index").filter(b => b.root == "data" && b.name == "production")
    assertEquals(idx.size, 1)
    val body = idx.head.body
    assertEquals(attr(body, "for_each"), Some("module.naming.production_indexes"))
    assertEquals(attr(body, "dimension"), Some("module.naming.production_index_dimension"))
    assertEquals(attr(body, "distance_metric"), Some(s"\"${DistanceMetric.Cosine.wire}\""))
    assertEquals(attr(body, "data_type"), Some(s"\"${IndexSpec.Float32}\""))
    assertEquals(defaultOf("data", "embedding_model_id"), Some("\"amazon.titan-embed-text-v2:0\""))
  }

  test("OpenSearch is excluded (H12-A11)") {
    val os = blocks("resource").filter(_.tpe.startsWith("aws_opensearch"))
    assert(os.isEmpty, os.map(_.where).mkString("\n"))
  }

  // ----------------------------------------------------------------------------------------------
  // base and emr-run against commit ec051a6 (H12-A1, H12-A2), read-only git
  // ----------------------------------------------------------------------------------------------

  private val Baseline = "ec051a6"

  /**
   * Review R-P12-1 n7, T12-2 item 4: the baseline commit must be in the local history. In a shallow
   * clone (or any checkout without ec051a6) these tests FAIL with this message instead of passing
   * silently or being skipped: they guard the H12-A2 stop condition "any base change", and a
   * skipped guard is easy to overlook in a passing `sbt check`. A shallow clone is fixed with
   * `git fetch --unshallow` (or a fetch depth that includes ec051a6).
   */
  private def requireBaseline(): Unit = {
    val (rc, out) = gitRead("cat-file", "-e", s"$Baseline^{commit}")
    if (rc != 0)
      fail(
        s"baseline commit $Baseline is not in the local Git history (shallow clone or missing " +
          s"history?): the base and emr-run checks against $Baseline cannot run. Fetch the full " +
          s"history (git fetch --unshallow) and rerun. git cat-file said: ${out.trim}"
      )
  }

  private def baselineFiles(root: String): Vector[String] = {
    requireBaseline()
    val (rc, out) = gitRead("ls-tree", "-r", "--name-only", Baseline, s"infra/terraform/$root")
    assertEquals(rc, 0, s"git ls-tree $Baseline infra/terraform/$root failed: $out")
    out.linesIterator.filter(_.endsWith(".tf")).toVector
  }

  private def baseline(rel: String): String = {
    requireBaseline()
    val (rc, out) = gitRead("show", s"$Baseline:$rel")
    assertEquals(rc, 0, s"git show $Baseline:$rel failed: $out")
    out
  }

  /** Non-blank lines of a comment-stripped block body, trailing blanks trimmed. */
  private def bodyLines(body: String): Vector[String] =
    body.linesIterator.map(_.replaceAll("\\s+$", "")).filter(_.trim.nonEmpty).toVector

  private def blockKey(b: Block): String = (b.kind +: b.labels).mkString(" ")

  /**
   * Review R-P12-1 m6(a), T12-2 item 4: line order alone (the test above) admits a line added
   * INSIDE an existing base block, which can change or replace a live resource. Every block of the
   * ec051a6 base root (resource, data, module, output, variable, locals) must still exist with the
   * identical body: comments and blank lines aside, no line added, removed or changed. New blocks,
   * including new top-level `locals` and `variable` blocks, are allowed. Unlabelled `locals` blocks
   * match any current `locals` block with the same body.
   */
  test(s"base: every block of $Baseline keeps its body exactly; only new blocks are added") {
    val files = baselineFiles("base")
    assert(files.nonEmpty)
    val old = files.flatMap(f => blocksOf(path(f), baseline(f)))
    assert(old.exists(_.kind == "resource"), "no resource block found in the base baseline")
    val now = allBlocks.filter(_.root == "base")
    val problems = old.flatMap { o =>
      val ol = bodyLines(o.body)
      val candidates = now.filter(n => blockKey(n) == blockKey(o))
      if (candidates.isEmpty) Vector(s"${blockKey(o)} (${tfRel(o.file)}): removed or renamed")
      else if (candidates.exists(n => bodyLines(n.body) == ol)) Vector.empty
      else if (o.kind == "locals")
        Vector(s"locals block of ${tfRel(o.file)}: no current locals block has its body")
      else {
        val nl = bodyLines(candidates.head.body)
        val added = nl.diff(ol).map(l => s"    + ${l.trim}")
        val removed = ol.diff(nl).map(l => s"    - ${l.trim}")
        Vector(
          (s"${blockKey(o)} (${tfRel(o.file)}): body changed since $Baseline" +: (added ++ removed))
            .mkString("\n")
        )
      }
    }
    assert(problems.isEmpty, problems.mkString("\n"))
  }

  /** Whether every line of `old` appears in `now` in the same order (a purely additive change). */
  private def additive(old: String, now: String): Option[String] = {
    val n = now.linesIterator.toVector
    var j = 0
    old.linesIterator.toVector.find { l =>
      while (j < n.length && n(j) != l) j += 1
      if (j < n.length) { j += 1; false }
      else true
    }
  }

  test(s"base: every file is unchanged or purely additive since $Baseline; no address removed") {
    val files = baselineFiles("base")
    assert(files.nonEmpty)
    val problems = files.flatMap { f =>
      val now = path(f)
      if (!java.nio.file.Files.exists(now)) Vector(s"$f removed")
      else
        additive(baseline(f), read(now)).map(l => s"$f: line removed or reordered: '$l'").toVector
    }
    assert(problems.isEmpty, problems.mkString("\n"))
  }

  /**
   * H12-E4 F3 option A (T12-3 item 1): the scratch-expiry `dynamic "rule"` and the
   * `scratch_expiration_days` variable were removed from `base`. Neither may exist in any base file
   * (comments included), no base variable of that name may exist, and `base/s3.tf` and
   * `base/variables.tf` must equal their ec051a6 content exactly.
   */
  test(s"base: no scratch-expiry rule or variable; s3.tf and variables.tf equal $Baseline") {
    val baseFiles = tfFiles.filter(f => tfRel(f).startsWith("infra/terraform/base/"))
    assert(baseFiles.nonEmpty, "no base .tf files found")
    val forbidden = Vector(
      """scratch_expiration_days""".r,
      """scratch_prefixes""".r,
      """dynamic\s+"rule"""".r
    )
    val hits = for {
      f <- baseFiles
      re <- forbidden
      if re.findFirstIn(read(f)).nonEmpty
    } yield s"${tfRel(f)}: ${re.regex}"
    assert(hits.isEmpty, hits.mkString("\n"))
    assertEquals(variable("base", "scratch_expiration_days"), None)
    Vector("infra/terraform/base/s3.tf", "infra/terraform/base/variables.tf").foreach { rel =>
      val now = path(rel)
      assert(java.nio.file.Files.exists(now), s"$rel is missing")
      assert(read(now) == baseline(rel), s"$rel differs from its $Baseline content")
    }
  }

  test(s"emr-run: every resource and data address of $Baseline still exists with its type") {
    val old = baselineFiles("emr-run")
      .flatMap(f => blocksOf(path(f), baseline(f)))
      .filter(b => b.kind == "resource" || b.kind == "data")
      .map(_.address)
      .toSet
    val now = allBlocks
      .filter(b => b.root == "emr-run" && (b.kind == "resource" || b.kind == "data"))
      .map(_.address)
      .toSet
    assert(old.nonEmpty)
    assert(old.subsetOf(now), s"removed or renamed: ${old -- now}")
    assertEquals(defaultOf("emr-run", "stage"), Some("\"graph\""))
    assertEquals(defaultOf("emr-run", "core_instance_count"), Some("1"))
  }
}
