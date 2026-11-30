package scholarchain.services

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets
import java.time.{Duration, Instant}
import java.util.concurrent.ConcurrentLinkedQueue

import scala.collection.concurrent.TrieMap
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import scholarchain.core.config.ConfigLoader
import scholarchain.core.ids.RunIdGenerator
import scholarchain.rag.runtime.{
  OfflineRuntime,
  QueryPlanner,
  QueryRequestError,
  RuntimeClock,
  RuntimeSettings,
  RuntimeWorkflow,
  DeterministicSynthesizer,
  SynthesisMode
}
import scholarchain.services.TestSupport.*
import scholarchain.services.compose.*
import scholarchain.storage.config.{CredentialMode, StorageSettings, StorageSettingsLoader}
import scholarchain.storage.ports.{AttrValue, GraphQuery, ItemKey, KeyValueTable, ObjectStore}
import scholarchain.storage.repo.{ArtifactRegistry, KeyValueOps, RegistryRunState, RunRegistration}
import scholarchain.storage.retry.Retrier
import scholarchain.storage.runtime.LiveGraphRunStores
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore, RuntimeFixture}

/**
 * The role-scoped `aws` backing (work order Sv13-1, SWO-1) and the deployed configuration. Every
 * test runs over storage's in-memory fakes behind the test-only [[AwsBackingSuite.FakePort]]; no
 * test builds an SDK client, opens a network connection or contacts AWS. The production port
 * (`AwsBackingPort.live`) is never constructed here, except where a refusal happens before it.
 */
class AwsBackingSuite extends FunSuite {
  import AwsBackingSuite.*

  // ---------------------------------------------------------------------------------------------
  // Configuration.
  // ---------------------------------------------------------------------------------------------

  private val DeployedPath = "/scholarchain/services/application.aws.conf"
  private def deployed: String =
    new String(getClass.getResourceAsStream(DeployedPath).readAllBytes(), StandardCharsets.UTF_8)

  private val sha = scholarchain.services.auth.ApiKeys.sha256Hex(freshKey())
  private val hashes = s"""[{"id":"svc","sha256":"$sha","scopes":["query","read"]}]"""
  private val deployEnv = Map(
    "SCHOLARCHAIN_API_KEY_HASHES" -> hashes,
    "SCHOLARCHAIN_STORE_ROOT" -> "s3://scholarchain-test-store/scholarchain",
    "SCHOLARCHAIN_STORE_GRAPH_ROOT" -> "s3://scholarchain-test-store/output/graph",
    "SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT" -> "graph.cluster-test.us-east-2.neptune.amazonaws.com"
  )

  test("the deployed configuration: aws backend, container credentials, no ARN, no account ID") {
    val text = deployed
    assert(!text.contains("arn:"), "no ARN (H13-7)")
    assert(!"[0-9]{12}".r.findFirstIn(text).isDefined, "no 12-digit account ID (H13-7)")
    assert(!text.contains("keys-secret-arn ="), "no keys-secret-arn (H13-7)")
    assert(!"[0-9a-f]{64}".r.findFirstIn(text).isDefined, "no hash")
    val c = ServiceConfig.load(text, deployEnv).fold(es => fail(es.mkString("; ")), identity)
    assertEquals(c.backend, Backend.Aws)
    assertEquals(c.keysSecretArn, None)
    assertEquals(c.keys.map(_.id), Vector("svc"))
    assertEquals(c.aws.useNeptune, true)
    // Live synthesis and semantic retrieval (Sv14-1; H14-25, H14-27; model ID G-F1).
    assertEquals(c.runtime.mode, SynthesisMode.Live)
    val b = c.runtime.bedrock.getOrElse(fail("no bedrock block"))
    assertEquals(b.modelId, "us.anthropic.claude-haiku-4-5-20251001-v1:0")
    assertEquals(b.region, "us-east-2")
    assertEquals(b.maxTokens, 1024) // parsed, not read by ModelSynthesizer (rag follow-up)
    assertEquals(b.temperature, 0.0)
    assertEquals(b.apiCallTimeoutSeconds, 9)
    assertEquals(b.errors, Vector())
    assertEquals(c.runtime.semantic.enabled, true)
    assertEquals(c.runtime.semantic.indexes, Vector("researcher-profile-v1"))
    assertEquals(c.runtime.llmPlannerEnabled, false)
    // The effective output bound: ModelSynthesizer sends budgets.maxOutputTokens, not
    // bedrock.maxTokens (R-P14-3b MA1; Sv14-2). The default would be 2000.
    val budgets = c.runtime.budgets
    assertEquals(budgets.maxOutputTokens, 1024)
    assertEquals(b.maxTokens, budgets.maxOutputTokens, "the unread bedrock key stays aligned")
    // Typical-case timing only, not a worst-case guarantee (R-P14-3b m1): the stage budget is
    // per stage (retries included) and advisory, and the worst case adds the Titan query embed and
    // store reads, so a synchronous query can still end in 504 WORKFLOW_TIMEOUT.
    val callMs = b.apiCallTimeoutSeconds * 1000L
    assertEquals(budgets.stageTimeoutMs, 10000L)
    assertEquals(budgets.totalTimeoutMs, 60000L)
    assert(callMs < budgets.stageTimeoutMs, s"one $callMs ms call vs stage budget")
    val attempts = 1L + budgets.maxRetries
    assert(attempts * callMs < budgets.totalTimeoutMs, s"typical: $attempts x $callMs ms vs total")
    assert(
      attempts * callMs < c.query.syncTimeoutMillis,
      s"typical: $attempts x $callMs ms vs sync"
    )
    val s = c.storage.get
    assertEquals(s.credentials, CredentialMode.Container)
    assertEquals(s.profile, "")
    assertEquals(s.loaderRoleArn, "")
    assertEquals(s.region, "us-east-2")
    assertEquals(s.bucketRegion, "us-east-2")
    assertEquals(s.tablePrefix, "scholarchain-course")
    assertEquals(s.vectorBucket, "scholarchain-course-vectors")
    assertEquals(s.storeRoot, deployEnv("SCHOLARCHAIN_STORE_ROOT"))
    assertEquals(s.graphRoot, deployEnv("SCHOLARCHAIN_STORE_GRAPH_ROOT"))
    assertEquals(s.neptuneEndpoint, deployEnv("SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT"))
    assertEquals(s.neptunePort, 8182)
    assertEquals(AwsBacking.placeholders(s), Vector())
  }

  test("the deployed configuration still refuses planner.llm-enabled = true (L9-7)") {
    assert(deployed.contains("llm-enabled = false"), "the deployed planner switch moved")
    val enabled = deployed.replace("llm-enabled = false", "llm-enabled = true")
    assertNotEquals(enabled, deployed)
    val es = ServiceConfig.load(enabled, deployEnv).left.toOption.getOrElse(fail("accepted"))
    assert(es.exists(_.contains(RuntimeSettings.LlmPlannerDisabledCode)), es)
    // Also when appended as an override for every deployed role.
    ServiceRole.values.toVector.filterNot(_ == ServiceRole.Local).foreach { r =>
      val text = Main.configText(deployed, Some(r.wire)).toOption.get +
        "\nscholarchain.rag.runtime.planner.llm-enabled = true\n"
      val e = ServiceConfig.load(text, deployEnv).left.toOption.getOrElse(fail(r.wire))
      assert(e.exists(_.contains(RuntimeSettings.LlmPlannerDisabledCode)), s"${r.wire}: $e")
    }
  }

  test("the deployed bedrock values: an environment override applies; a malformed one fails") {
    val over = ServiceConfig
      .load(deployed, deployEnv + (RuntimeSettings.BedrockModelIdEnv -> "anthropic.other-v1:0"))
      .fold(es => fail(es.mkString("; ")), identity)
    assertEquals(over.runtime.bedrock.map(_.modelId), Some("anthropic.other-v1:0"))
    val bad = ServiceConfig.load(deployed, deployEnv + (RuntimeSettings.BedrockRegionEnv -> "Bad!"))
    assert(bad.isLeft, bad.toString)
    bad.left.toOption.get.foreach(e => assert(!e.contains("Bad!"), e))
  }

  test("the deployed configuration loads for every deployed role (SCHOLARCHAIN_SERVICE_ROLE)") {
    val deployedRoles = ServiceRole.values.toVector.filterNot(_ == ServiceRole.Local)
    deployedRoles.foreach { r =>
      val text = Main.configText(deployed, Some(r.wire)).toOption.get
      assertEquals(ServiceConfig.load(text, deployEnv).map(_.role), Right(r))
    }
  }

  test("each deployment variable is required; errors name the variable, never a value") {
    Vector(
      "SCHOLARCHAIN_STORE_ROOT",
      "SCHOLARCHAIN_STORE_GRAPH_ROOT",
      "SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT"
    ).foreach { v =>
      val es = ServiceConfig.load(deployed, deployEnv - v).left.toOption.get
      assert(es.exists(_.contains(v)), s"$v in $es")
      deployEnv.values.foreach(value => es.foreach(e => assert(!e.contains(value), e)))
    }
    val noKeys = ServiceConfig.load(deployed, deployEnv - "SCHOLARCHAIN_API_KEY_HASHES")
    assert(noKeys.left.toOption.get.contains(ServiceConfig.KeysEnvAbsent))
    val badRoot =
      ServiceConfig.load(deployed, deployEnv + ("SCHOLARCHAIN_STORE_ROOT" -> "zqxj-not-a-uri"))
    val es = badRoot.left.toOption.get
    assert(es.exists(_.contains("SCHOLARCHAIN_STORE_ROOT")), es)
    es.foreach(e => assert(!e.contains("zqxj"), e))
  }

  test("every scholarchain.store key maps to its documented environment variable") {
    val documented = Map(
      StorageSettingsLoader.KeyRoot -> "SCHOLARCHAIN_STORE_ROOT",
      StorageSettingsLoader.KeyGraphRoot -> "SCHOLARCHAIN_STORE_GRAPH_ROOT",
      StorageSettingsLoader.KeyNeptuneEndpoint -> "SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT",
      StorageSettingsLoader.KeyNeptunePort -> "SCHOLARCHAIN_STORE_NEPTUNE_PORT",
      StorageSettingsLoader.KeyTablePrefix -> "SCHOLARCHAIN_STORE_DYNAMODB_TABLE_PREFIX",
      StorageSettingsLoader.KeyVectorBucket -> "SCHOLARCHAIN_STORE_VECTORS_BUCKET",
      StorageSettingsLoader.KeyCredentials -> "SCHOLARCHAIN_STORE_CREDENTIALS"
    )
    documented.foreach((k, v) => assertEquals(ConfigLoader.envVarFor(k), v))
    val c = ServiceConfig
      .load(
        deployed,
        deployEnv ++ Map(
          "SCHOLARCHAIN_STORE_NEPTUNE_PORT" -> "8183",
          "SCHOLARCHAIN_STORE_DYNAMODB_TABLE_PREFIX" -> "scholarchain-other"
        )
      )
      .toOption
      .get
    assertEquals(
      c.storage.map(s => (s.neptunePort, s.tablePrefix)),
      Some((8183, "scholarchain-other"))
    )
  }

  test("the local-fixture backend never reads the store section") {
    val c = ServiceConfig.load(BaseConfig + keysBlock(newKeys()), Map.empty).toOption.get
    assertEquals(c.storage, None)
  }

  test("backend aws without a store section is a configuration error naming the variables") {
    val es = ServiceConfig
      .load(
        BaseConfig + keysBlock(newKeys()) + "scholarchain.services.backend = \"aws\"\n",
        Map.empty
      )
      .left
      .toOption
      .get
    Vector("SCHOLARCHAIN_STORE_ROOT", "SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT").foreach { v =>
      assert(es.exists(_.contains(v)), s"$v in $es")
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Composition.
  // ---------------------------------------------------------------------------------------------

  private def awsConfig(role: ServiceRole, extra: String = ""): ServiceConfig =
    TestSupport.config(newKeys(), awsText(role) + extra)

  test("refusals that need no store happen before any port exists (no client, no call)") {
    var built = 0
    val factory: StorageSettings => AwsBackingPort = s => { built += 1; new FakePort(s) }
    val local = Backing.aws(awsConfig(ServiceRole.Local), RuntimeClock.System, port = factory)
    assert(local.left.toOption.get.isInstanceOf[AwsBackingFailure.Refused])
    assert(local.left.toOption.get.message.contains("local-fixture"))
    val placeholder = Backing.aws(
      awsConfig(
        ServiceRole.JobsApi,
        "scholarchain.store.dynamodb.table-prefix = \"scholarchain-example\"\n"
      ),
      RuntimeClock.System,
      port = factory
    )
    assert(placeholder.left.toOption.get.message.contains("OFFLINE_PLACEHOLDER_STORE"))
    val fixtureRoot = Backing.aws(
      awsConfig(
        ServiceRole.QueryApi,
        "scholarchain.store.root = \"s3://example-fixture-bucket/scholarchain\"\n"
      ),
      RuntimeClock.System,
      port = factory
    )
    assert(fixtureRoot.left.toOption.get.isInstanceOf[AwsBackingFailure.Refused])
    assertEquals(built, 0)
    // The production entry refuses the same way, before the live port (and its clients) exist.
    val viaOf = Backing.of(awsConfig(ServiceRole.Local), RuntimeClock.System)
    assert(viaOf.left.toOption.get.contains("local-fixture"))
    val notAws = Backing.aws(
      TestSupport.config(newKeys()),
      RuntimeClock.System,
      port = factory
    )
    assert(notAws.isLeft)
    assertEquals(built, 0)
  }

  test("query-api and query-worker open the live runtime; their records are the routes' stores") {
    Vector(ServiceRole.QueryApi, ServiceRole.QueryWorker).foreach { role =>
      val c = awsConfig(role)
      val port = new FakePort(c.storage.get)
      val b = Backing.aws(c, RuntimeClock.System, port = _ => port).toOption.get
      assertEquals(port.calls.asScala.toVector, Vector("openRuntime"))
      assertEquals(b.graphRunId, RuntimeFixture.DefaultGraphRunId)
      assert(port.opened.get.records.bundles eq b.stores.bundles)
      assert(port.opened.get.records.traces eq b.stores.traces)
      b.close()
      assert(port.released && port.closed)
    }
  }

  test("query-api over the aws backing answers and stores its records in the port's tables") {
    var port: FakePort = null
    val s = new Harness(
      extra = awsText(ServiceRole.QueryApi),
      role = ServiceRole.QueryApi,
      backingOf = Some { (c, fx, bundles) =>
        port = new FakePort(c.storage.get, Some((fx, bundles)))
        Backing.aws(c, RuntimeClock.System, port = _ => port).fold(f => fail(f.message), identity)
      }
    )
    try {
      val r = s.query(q(RankingQuestion))
      assertEquals(r.status, 200, r.raw)
      val job = s.query(q(RankingQuestion, "asynchronous"))
      assertEquals(job.status, 202, job.raw)
      val id = job.body("jobId").str
      assert(
        s.backing.stores.jobs.get(id).toOption.flatten.isDefined,
        "the job is in query-session"
      )
      assertEquals(s.get("/readyz", None).status, 200)
      assertEquals(s.get("/v1/jobs/" + id).status, 404, "jobs routes are not served by query-api")
      assertEquals(port.calls.asScala.toVector, Vector("openRuntime"))
    } finally s.close()
    assert(port.closed)
  }

  test("a query role whose graph run cannot be opened is not ready, and the port is closed") {
    val c = awsConfig(ServiceRole.QueryApi)
    val port = new FakePort(c.storage.get, refuse = Some("NO_ACTIVE_RUN"))
    val r = Backing.aws(c, RuntimeClock.System, port = _ => port)
    r.left.toOption.get match {
      case AwsBackingFailure.NotReady(m) => assert(m.contains("NO_ACTIVE_RUN"), m)
      case other => fail(s"expected NotReady, got $other")
    }
    assert(port.closed)
  }

  test("graph-api reads only the registry's ACTIVE run (LOADED) and then Neptune; no graph run") {
    val c = awsConfig(ServiceRole.GraphApi)
    val fx = LocalFixture.build()
    val run = fx.graphRunId
    def port() = new FakePort(c.storage.get, Some((fx, new FakeKeyValueTable("b"))))
    val p1 = port()
    val none = Backing.aws(c, RuntimeClock.System, port = _ => p1)
    assert(none.left.toOption.get.message.contains("NO_ACTIVE_RUN"), none)
    assert(none.left.toOption.get.isInstanceOf[AwsBackingFailure.NotReady])
    assert(p1.closed)

    val p2 = port()
    val store = LiveGraphRunStores.of(c.storage.get).activeStore
    val reg = p2.registry(() => "2026-11-28T00:00:00.000Z")
    assert(
      reg
        .registerRun(store, RunRegistration(run, "s3a://b/m.json", "a" * 64, 1L, 1L, "p1"))
        .isRight
    )
    p2.table("artifact-registry")
      .put(
        Map(
          ItemKey.Pk -> AttrValue.S(store.pk),
          ItemKey.Sk -> AttrValue.S("ACTIVE"),
          "graphRunId" -> AttrValue.S(run),
          "version" -> AttrValue.N(BigDecimal(1))
        ),
        None
      )
    val notLoaded = Backing.aws(c, RuntimeClock.System, port = _ => p2)
    assert(notLoaded.left.toOption.get.message.contains("RUN_NOT_LOADED"), notLoaded)

    val p3 = new FakePort(c.storage.get, Some((fx, new FakeKeyValueTable("b"))), p2.tables)
    assert(reg.recordRunOutcome(store, run, RegistryRunState.Loaded, 1L).isRight)
    val b = Backing.aws(c, RuntimeClock.System, port = _ => p3).fold(f => fail(f.message), identity)
    assertEquals(b.graphRunId, run)
    assertEquals(p3.calls.asScala.toVector, Vector("registry"), "no graph run, no Neptune yet")
    assert(b.runner.run(null, "x", _ => ()).isLeft, "graph-api runs no query")
    b.close()
  }

  test("graph-api over the aws backing serves a node from Neptune (the port's graph)") {
    var port: FakePort = null
    val s = new Harness(
      extra = awsText(ServiceRole.GraphApi),
      role = ServiceRole.GraphApi,
      backingOf = Some { (c, fx, bundles) =>
        port = new FakePort(c.storage.get, Some((fx, bundles)))
        val store = LiveGraphRunStores.of(c.storage.get).activeStore
        val reg = port.registry(() => "2026-11-28T00:00:00.000Z")
        reg.registerRun(
          store,
          RunRegistration(fx.graphRunId, "s3a://b/m.json", "a" * 64, 1L, 1L, "p")
        )
        reg.recordRunOutcome(store, fx.graphRunId, RegistryRunState.Loaded, 1L)
        reg.activate(store, fx.graphRunId)
        port.calls.clear() // the setup's own registry
        Backing.aws(c, RuntimeClock.System, port = _ => port).fold(f => fail(f.message), identity)
      }
    )
    try {
      val r = s.get(s"/v1/graph/nodes/${LocalFixture.A}", Some(s.keys.read))
      assertEquals(r.status, 200, r.raw)
      assertEquals(port.calls.asScala.toVector, Vector("registry", "graph"))
      assertEquals(s.query(q(RankingQuestion)).status, 404, "graph-api serves no query route")
    } finally s.close()
  }

  test("jobs-api, evidence-api and explain-api open nothing at startup and run no query") {
    Vector(ServiceRole.JobsApi, ServiceRole.EvidenceApi, ServiceRole.ExplainApi).foreach { role =>
      val c = awsConfig(role)
      val port = new FakePort(c.storage.get)
      val b =
        Backing.aws(c, RuntimeClock.System, port = _ => port).fold(f => fail(f.message), identity)
      assertEquals(port.calls.asScala.toVector, Vector(), role.wire)
      assertEquals(b.graphRunId, "")
      b.runner.run(null, "x", _ => ()) match {
        case Left(QueryRequestError.Failed(e)) => assertEquals(e.code, "QUERY_NOT_SERVED")
        case other => fail(s"$other")
      }
      b.close()
      assert(port.closed)
    }
  }

  test("evidence-api over the aws backing reads the port's evidence-bundle table") {
    var port: FakePort = null
    val s = new Harness(
      extra = awsText(ServiceRole.EvidenceApi),
      role = ServiceRole.EvidenceApi,
      backingOf = Some { (c, fx, bundles) =>
        port = new FakePort(c.storage.get, Some((fx, bundles)))
        Backing.aws(c, RuntimeClock.System, port = _ => port).fold(f => fail(f.message), identity)
      }
    )
    try {
      val missing = "qp1:" + "0" * 64
      val r = s.get(s"/v1/queries/$missing/evidence", Some(s.keys.read))
      assert(Set(400, 404).contains(r.status), r.raw)
      assert(port.tablesUsed.contains("evidence-bundle"), port.tablesUsed)
      assertEquals(port.calls.asScala.toVector, Vector())
    } finally s.close()
  }

  // ---------------------------------------------------------------------------------------------
  // The not-ready process.
  // ---------------------------------------------------------------------------------------------

  test("the not-ready server: healthz 200, readyz 503 NOT_READY, metrics with read, no API route") {
    val keys = newKeys()
    val c = TestSupport.config(keys, awsText(ServiceRole.QueryApi))
    val server =
      ServiceApp.notReadyServer(c, RunIdGenerator.secureRandom, () => Instant.now(), _ => ())
    server.start()
    val client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
    def send(method: String, path: String, key: Option[String], body: Option[String] = None) = {
      val b = HttpRequest
        .newBuilder(URI.create(s"http://127.0.0.1:${server.port}$path"))
        .timeout(Duration.ofSeconds(30))
      key.foreach(k => b.header("Authorization", s"Bearer $k"))
      body.foreach(_ => b.header("Content-Type", "application/json"))
      b.method(
        method,
        body.fold(HttpRequest.BodyPublishers.noBody())(HttpRequest.BodyPublishers.ofString)
      )
      val r = client.send(b.build(), HttpResponse.BodyHandlers.ofString())
      (r.statusCode(), scala.util.Try(ujson.read(r.body())).getOrElse(ujson.Null))
    }
    try {
      assertEquals(send("GET", "/healthz", None)._1, 200)
      val (st, body) = send("GET", "/readyz", None)
      assertEquals(st, 503)
      assertEquals(body("error").str, "NOT_READY")
      assertEquals(send("GET", "/metrics", Some(keys.read))._1, 200)
      assertEquals(send("GET", "/metrics", None)._1, 401)
      val (qs, qb) = send("POST", "/v1/query", Some(keys.all), Some(q(RankingQuestion)))
      assertEquals(qs, 404)
      assertEquals(qb("error").str, "NOT_FOUND")
    } finally server.stop()
  }
}

object AwsBackingSuite {

  /** The store section of an aws test configuration (non-placeholder, non-secret test names). */
  def awsText(role: ServiceRole): String =
    s"""scholarchain.services.backend = "aws"
       |scholarchain.services.role = "${role.wire}"
       |scholarchain.config-version = 1
       |scholarchain.store {
       |  credentials = "container"
       |  root = "s3://scholarchain-test-store/scholarchain"
       |  graph-root = "s3://scholarchain-test-store/output/graph"
       |  region = "us-east-2"
       |  bucket-region = "us-east-2"
       |  dynamodb.table-prefix = "scholarchain-test"
       |  vectors.bucket = "scholarchain-test-vectors"
       |  neptune.endpoint = "graph.cluster-test.us-east-2.neptune.amazonaws.com"
       |}
       |""".stripMargin

  /**
   * TEST ONLY: an [[AwsBackingPort]] over storage's in-memory fakes. `calls` records the startup
   * and request-time reads the composition asks for (`openRuntime`, `registry`, `graph`); `fixture`
   * supplies the query runtime (the offline stages over the fixture, whose session and bundle
   * tables are the port's `query-session` and `evidence-bundle` tables).
   */
  final class FakePort(
      val settings: StorageSettings,
      fixture: Option[(RuntimeFixture, FakeKeyValueTable)] = None,
      val tables: TrieMap[String, KeyValueTable] = TrieMap.empty,
      refuse: Option[String] = None
  ) extends AwsBackingPort {
    val calls = new ConcurrentLinkedQueue[String]()
    @volatile var tablesUsed: Vector[String] = Vector.empty
    @volatile var opened: Option[OpenedRuntime] = None
    @volatile var released = false
    @volatile var closed = false
    private val fx = fixture.map(_._1).getOrElse(LocalFixture.build())
    private val bundleTable =
      fixture.map(_._2).getOrElse(new FakeKeyValueTable(OfflineRuntime.EvidenceBundleTable))
    fixture.foreach { _ =>
      tables.getOrElseUpdate(AwsBacking.QuerySessionSuffix, fx.sessionTable)
      tables.getOrElseUpdate(AwsBacking.EvidenceBundleSuffix, bundleTable)
    }
    private val objectStore = new FakeObjectStore

    def table(suffix: String): KeyValueTable = synchronized {
      tablesUsed :+= suffix
      tables.getOrElseUpdate(suffix, new FakeKeyValueTable(settings.tableName(suffix)))
    }
    def objects: ObjectStore = objectStore
    def graph: GraphQuery = { calls.add("graph"); fx.graph }
    def objectRetrier: Retrier = fx.retrier
    def dynamoDbRetrier: Retrier = fx.retrier
    def registry(now: () => String): ArtifactRegistry = {
      calls.add("registry")
      new ArtifactRegistry(KeyValueOps(table("artifact-registry"), fx.retrier), now)
    }

    def openRuntime(
        checkRunId: String,
        runtime: RuntimeSettings,
        useNeptune: Boolean,
        now: () => String,
        clock: RuntimeClock
    ): Either[String, OpenedRuntime] = {
      calls.add("openRuntime")
      refuse match {
        case Some(code) => Left(s"the active graph run was not opened ($code)")
        case None =>
          val records = OfflineRuntime.records(fx, bundleTable)
          val stages = OfflineRuntime.stages(fx, runtime, None, Some(records))
          RuntimeWorkflow
            .create(
              runtime,
              stages,
              DeterministicSynthesizer,
              new QueryPlanner(fx.windows, runtime.budgets),
              clock
            )
            .left
            .map(_.code)
            .map { wf =>
              val o = OpenedRuntime(fx.graphRunId, wf, records, () => released = true)
              opened = Some(o)
              o
            }
      }
    }

    override def close(): Unit = closed = true
  }
}
