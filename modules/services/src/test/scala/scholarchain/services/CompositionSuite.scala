package scholarchain.services

import java.nio.charset.StandardCharsets

import munit.FunSuite
import scholarchain.core.ids.RunIdGenerator
import scholarchain.rag.runtime.{RuntimeClock, RuntimeSettings}
import scholarchain.services.TestSupport.*
import scholarchain.services.auth.{ApiKeys, Scope}
import scholarchain.services.compose.*

/** Configuration and composition: example config, key loading, roles, the L9-7 start guard. */
class CompositionSuite extends FunSuite {

  private val ExamplePath = "/scholarchain/services/application.example.conf"

  private def example: String =
    new String(getClass.getResourceAsStream(ExamplePath).readAllBytes(), StandardCharsets.UTF_8)

  private val sha = ApiKeys.sha256Hex(freshKey())
  private def withKeys(extra: String): String =
    BaseConfig +
      s"""scholarchain.services.auth.keys = [{ id = "k1", sha256 = "$sha", scopes = ["query"] }]
         |""".stripMargin + extra

  test("the example configuration holds placeholders only (no hash, no ARN, no key)") {
    val text = example
    assert(!"[0-9a-f]{64}".r.findFirstIn(text).isDefined)
    assert(!text.contains("arn:aws"))
    assert(text.contains("<SECRETS_MANAGER_SECRET_ARN>"))
    assert(text.contains("llm-enabled = false"))
    val errors = ServiceConfig.load(text, Map.empty).left.toOption.get
    assert(errors.exists(_.contains("keys-secret-arn")), errors)
    assert(errors.exists(_.contains("API key id")), errors)
    val idFilled = ServiceConfig.load(text.replace("<KEY_ID>", "local-client"), Map.empty)
    assert(idFilled.left.toOption.get.exists(_.contains("sha256 must be 64 lowercase hex")))
    errors.foreach(e => assert(!e.contains("<SHA256_HEX_OF_API_KEY>"), e))
  }

  test("the example with real-shaped values loads, with the documented defaults") {
    val filled = example
      .replace(
        "<SECRETS_MANAGER_SECRET_ARN>",
        "arn:aws:secretsmanager:us-east-1:123456789012:secret:example-AbCdEf"
      )
      .replace("<KEY_ID>", "local-client")
      .replace("<SHA256_HEX_OF_API_KEY>", sha)
    val c = ServiceConfig.load(filled, Map.empty).toOption.get
    assertEquals(c.role, ServiceRole.QueryApi)
    assertEquals(c.backend, Backend.LocalFixture)
    assertEquals(c.keys.map(_.id), Vector("local-client"))
    assertEquals(c.keys.head.scopes, Set(Scope.Query, Scope.Read))
    assertEquals(c.idempotencyRetentionSeconds, 86400L)
    assertEquals(c.jobs.leaseMillis, 60000L)
    assertEquals(c.jobs.buckets, 4)
    assertEquals(c.jobs.hintRetentionSeconds, 14L * 86400L)
    assertEquals(c.jobs.skewAllowanceMillis, 300000L)
    assertEquals(c.query.syncTimeoutMillis, 30000L)
    assertEquals(c.http.maxBodyBytes, 65536)
    assertEquals(c.runtime.llmPlannerEnabled, false)
  }

  test("L9-7: planner.llm-enabled = true refuses startup") {
    val errors = ServiceConfig
      .load(withKeys("scholarchain.rag.runtime.planner.llm-enabled = true\n"), Map.empty)
      .left
      .toOption
      .get
    assert(errors.exists(_.contains(RuntimeSettings.LlmPlannerDisabledCode)), errors)
  }

  test("no route or request field accepts an LLM planner") {
    val s = new Harness()
    try {
      ServiceRole.values.foreach { role =>
        s.app.routes(role).foreach { r =>
          assert(!r.template.toLowerCase.contains("planner") && !r.template.contains("llm"))
        }
      }
      val r1 = s.query("""{"question": "Who is Alice Archer?", "planner": "llm"}""")
      assertEquals(r1.code, "INVALID_REQUEST")
      val r2 = s.query("""{"question": "Who is Alice Archer?", "analysis": {"llmPlanner": true}}""")
      assertEquals(r2.code, "INVALID_REQUEST")
    } finally s.close()
  }

  test("auth entries hold hashes only: a raw key field is refused") {
    val text = BaseConfig +
      s"""scholarchain.services.auth.keys = [
         |  { id = "k1", sha256 = "$sha", scopes = ["query"], key = "zqxj-raw" }
         |]
         |""".stripMargin
    val errors = ServiceConfig.load(text, Map.empty).left.toOption.get
    assert(errors.exists(_.contains("never a raw key")), errors)
    errors.foreach(e => assert(!e.contains("zqxj-raw")))
  }

  test("deployed key hashes come from the environment variable the secret fills") {
    val text = BaseConfig +
      """scholarchain.services.auth {
        |  keys-secret-arn = "arn:aws:secretsmanager:us-east-1:123456789012:secret:keys-AbCdEf"
        |  keys-env = "SCHOLARCHAIN_API_KEY_HASHES"
        |}
        |""".stripMargin
    val env = Map(
      "SCHOLARCHAIN_API_KEY_HASHES" -> s"""[{"id":"svc","sha256":"$sha","scopes":["read"]}]"""
    )
    val c = ServiceConfig.load(text, env).toOption.get
    assertEquals(c.keys.map(k => (k.id, k.scopes)), Vector(("svc", Set(Scope.Read))))
    assert(c.keysSecretArn.isDefined)
    val bad =
      ServiceConfig.load(text, Map("SCHOLARCHAIN_API_KEY_HASHES" -> "zqxj{")).left.toOption.get
    bad.foreach(e => assert(!e.contains("zqxj")))
    val raw = ServiceConfig
      .load(
        text,
        Map(
          "SCHOLARCHAIN_API_KEY_HASHES" -> s"""[{"id":"svc","key":"zqxj","sha256":"$sha","scopes":["read"]}]"""
        )
      )
      .left
      .toOption
      .get
    assert(raw.exists(_.contains("never a raw key")))
    val badArn = ServiceConfig
      .load(withKeys("scholarchain.services.auth.keys-secret-arn = \"not-an-arn\"\n"), Map.empty)
    assert(badArn.isLeft)
  }

  test("invalid values are collected; intervals are checked against each other") {
    val errors = ServiceConfig
      .load(
        withKeys(
          """scholarchain.services {
            |  role = "nope"
            |  backend = "elsewhere"
            |  http.max-body-bytes = 10
            |  worker.renew-ms = 90000
            |  query { sync-timeout-ms = 5000, in-progress-stale-ms = 1000 }
            |}
            |""".stripMargin
        ),
        Map.empty
      )
      .left
      .toOption
      .get
    Vector("role", "backend", "max-body-bytes", "renew-ms", "in-progress-stale-ms").foreach { k =>
      assert(errors.exists(_.contains(k)), s"$k in $errors")
    }
  }

  test("the aws backend needs its store section and never falls back to the local fixture") {
    // SWO-1: backend aws is wired (AwsBackingSuite); without scholarchain.store the configuration
    // is refused, so no aws process can start on the placeholder graph (H13-1).
    val c = ServiceConfig.load(withKeys("scholarchain.services.backend = \"aws\"\n"), Map.empty)
    val errors = c.left.toOption.get
    assert(errors.exists(_.contains("SCHOLARCHAIN_STORE_ROOT")), errors)
    val local = ServiceConfig.load(withKeys(""), Map.empty).toOption.get
    assert(Backing.aws(local, RuntimeClock.System).isLeft, "Backing.aws needs backend = aws")
    val awsRole = ServiceConfig
      .load(withKeys(AwsBackingSuite.awsText(ServiceRole.Local)), Map.empty)
      .toOption
      .get
    assert(Backing.of(awsRole, RuntimeClock.System).left.toOption.get.contains("local-fixture"))
  }

  test("roles: each service serves its own routes and every service the ops endpoints") {
    val c = ServiceConfig.load(withKeys(""), Map.empty).toOption.get
    val backing = Backing.of(c, RuntimeClock.System).toOption.get
    val app = new ServiceApp(
      c,
      backing,
      RunIdGenerator.secureRandom,
      () => java.time.Instant.now(),
      _ => (),
      _ => (),
      _ => ()
    )
    try {
      def names(r: ServiceRole) = app.routes(r).map(x => s"${x.method} ${x.template}").toSet
      val ops = Set("GET /healthz", "GET /readyz", "GET /metrics")
      ServiceRole.values.foreach(r => assert(ops.subsetOf(names(r)), r))
      val query = Set("POST /v1/query")
      val jobs = Set("GET /v1/jobs/{jobId}", "GET /v1/jobs/{jobId}/result")
      val evidence = Set("GET /v1/evidence/{evidenceId}", "GET /v1/queries/{queryId}/evidence")
      val graph = Set("GET /v1/graph/nodes/{nodeId}", "GET /v1/graph/nodes/{nodeId}/neighbors")
      val explain = Set("GET /v1/explain/{queryId}")
      assertEquals(names(ServiceRole.QueryApi), ops ++ query)
      assertEquals(names(ServiceRole.JobsApi), ops ++ jobs)
      assertEquals(names(ServiceRole.EvidenceApi), ops ++ evidence)
      assertEquals(names(ServiceRole.GraphApi), ops ++ graph)
      assertEquals(names(ServiceRole.ExplainApi), ops ++ explain)
      assertEquals(names(ServiceRole.QueryWorker), ops)
      assertEquals(
        names(ServiceRole.Local),
        ops ++ query ++ jobs ++ evidence ++ graph ++ explain
      )
      app.routes(ServiceRole.Local).filter(_.template.startsWith("/v1/")).foreach { r =>
        assert(r.scopes.nonEmpty, s"${r.template} requires a scope")
      }
      // Only the health and readiness probes are public; /metrics needs the read scope (D10-D9).
      app.routes(ServiceRole.Local).filterNot(_.template.startsWith("/v1/")).foreach { r =>
        if (r.template == "/metrics") assertEquals(r.scopes, Set(Scope.Read))
        else assert(r.scopes.isEmpty, r.template)
      }
    } finally app.shutdown()
  }

  test("the role override accepts known roles only") {
    assert(Main.configText("x", Some("zqxj")).isLeft)
    val text = Main.configText(withKeys(""), Some("jobs-api")).toOption.get
    assertEquals(ServiceConfig.load(text, Map.empty).map(_.role), Right(ServiceRole.JobsApi))
    assertEquals(Main.configText("x", None), Right("x"))
  }
}
