package scholarchain.tests.services

import java.util.concurrent.atomic.AtomicInteger

import munit.FunSuite

import scholarchain.core.ids.RunIdGenerator
import scholarchain.rag.runtime.{RuntimeClock, RuntimeSettings, SynthesisMode}
import scholarchain.services.Main
import scholarchain.services.auth.ApiKeys
import scholarchain.services.compose.{
  AwsBackingFailure,
  AwsBackingPort,
  Backend,
  Backing,
  LocalFixture,
  OpenedRuntime,
  ServiceConfig,
  ServiceRole
}
import scholarchain.services.http.ErrorCatalog
import scholarchain.storage.config.{CredentialMode, StorageSettings, StorageSettingsLoader}
import scholarchain.storage.ports.{GraphQuery, KeyValueTable, ObjectStore}
import scholarchain.storage.repo.ArtifactRegistry
import scholarchain.storage.retry.Retrier
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore}
import scholarchain.tests.infra.InfraSupport

/**
 * T13-1 item 5 (cross-module: infra/terraform runtime, services, storage): the deployed
 * configuration plus exactly the task environment Terraform sets loads for all six roles;
 * `Backing.aws` never falls back to fakes; placeholder stores are refused before any port exists;
 * roles open only what their task role is granted; the deployed configuration holds no ARN, account
 * ID or 64-hex value; `/readyz` half-open readiness and the replayed retryable message over real
 * HTTP (the T10 harness). No AWS: the port is a counting test double.
 */
class P13AwsCompositionSuite extends FunSuite {

  override val munitTimeout = scala.concurrent.duration.Duration(180, "s")

  private val confText =
    InfraSupport.readRel(
      "modules/services/src/main/resources/scholarchain/services/application.aws.conf"
    )

  /** The names Terraform sets (runtime/main.tf local.store_environment). */
  private lazy val terraformNames: Vector[String] =
    """name = "(SCHOLARCHAIN_STORE_[A-Z_]+)"""".r
      .findAllMatchIn(
        InfraSupport.stripComments(InfraSupport.readRel("infra/terraform/runtime/main.tf"))
      )
      .map(_.group(1))
      .toVector

  private val queryKey = "t13k-query-not-a-real-key"

  private def keysJson: String =
    ujson.write(
      ujson.Arr(
        ujson.Obj(
          "id" -> "t13",
          "sha256" -> ApiKeys.sha256Hex(queryKey),
          "scopes" -> ujson.Arr("query", "read")
        )
      )
    )

  /** Values of the shapes Terraform renders (names, URIs, endpoint host; no secret). */
  private def terraformEnv(withEndpoint: Boolean = true): Map[String, String] = {
    val values = Map(
      "SCHOLARCHAIN_STORE_CREDENTIALS" -> "container",
      "SCHOLARCHAIN_STORE_DYNAMODB_TABLE_PREFIX" -> "scholarchain-course",
      "SCHOLARCHAIN_STORE_GRAPH_ROOT" -> "s3://scholarchain-emr-run-t13stub/output/graph",
      "SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT" -> "scholarchain-course.cluster-ct13stub.us-east-2.neptune.amazonaws.com",
      "SCHOLARCHAIN_STORE_NEPTUNE_PORT" -> "8182",
      "SCHOLARCHAIN_STORE_ROOT" -> "s3://scholarchain-emr-run-t13stub/scholarchain",
      "SCHOLARCHAIN_STORE_VECTORS_BUCKET" -> "scholarchain-course-vectors"
    )
    assertEquals(terraformNames.toSet, values.keySet, "the Terraform store variables changed")
    val tf = if (withEndpoint) values else values - "SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT"
    tf ++ Map(
      "SCHOLARCHAIN_SERVICES_CONFIG" -> "/app/config/application.conf",
      "SCHOLARCHAIN_API_KEY_HASHES" -> keysJson
    )
  }

  private val roles = Vector(
    ServiceRole.QueryApi,
    ServiceRole.QueryWorker,
    ServiceRole.JobsApi,
    ServiceRole.EvidenceApi,
    ServiceRole.GraphApi,
    ServiceRole.ExplainApi
  )

  private def load(
      role: ServiceRole,
      env: Map[String, String]
  ): Either[Vector[String], ServiceConfig] =
    Main
      .configText(confText, Some(role.wire))
      .left
      .map(Vector(_))
      .flatMap(ServiceConfig.load(_, env))

  test("every Terraform SCHOLARCHAIN_STORE_* name is a storage environment variable") {
    val known = StorageSettingsLoader.EnvironmentMapping.map(_._1).toSet
    assert(terraformNames.nonEmpty)
    terraformNames.foreach(n =>
      assert(known.contains(n), s"$n is not read by StorageSettingsLoader")
    )
  }

  test("the deployed config with exactly the Terraform task environment loads for all six roles") {
    val env = terraformEnv()
    roles.foreach { role =>
      val c = load(role, env).fold(es => fail(s"${role.wire}: ${es.mkString("; ")}"), identity)
      assertEquals(c.role, role)
      assertEquals(c.backend, Backend.Aws)
      assertEquals(c.keysSecretArn, None)
      assert(c.keys.nonEmpty, "no key hashes from SCHOLARCHAIN_API_KEY_HASHES")
      val s = c.storage.getOrElse(fail(s"${role.wire}: no store section"))
      assertEquals(s.credentials, CredentialMode.Container)
      assertEquals(s.region, "us-east-2")
      assertEquals(s.tablePrefix, "scholarchain-course")
      assertEquals(s.storeRoot.stripSuffix("/"), "s3://scholarchain-emr-run-t13stub/scholarchain")
      assertEquals(s.graphRoot.stripSuffix("/"), "s3://scholarchain-emr-run-t13stub/output/graph")
      assertEquals(s.neptunePort, 8182)
      assertEquals(s.vectorBucket, "scholarchain-course-vectors")
    }
  }

  test("without the Neptune endpoint (neptune disabled) every role fails startup (precondition)") {
    val env = terraformEnv(withEndpoint = false)
    roles.foreach { role =>
      val r = load(role, env)
      assert(r.isLeft, s"${role.wire} started without SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT")
      assert(
        r.left.toOption.get.exists(_.contains("SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT")),
        r.toString
      )
    }
  }

  test(
    "deployed config (live, Sv14-1): a well-formed SCHOLARCHAIN_RAG_BEDROCK_* override applies; a malformed one fails without echo"
  ) {
    // Without any override, every role loads live with the image's model and Region.
    roles.foreach { role =>
      val c = load(role, terraformEnv()).fold(es => fail(es.mkString("; ")), identity)
      assertEquals(c.runtime.mode, SynthesisMode.Live, role.wire)
      assertEquals(
        c.runtime.bedrock.map(_.modelId),
        Some("us.anthropic.claude-haiku-4-5-20251001-v1:0")
      )
      assertEquals(c.runtime.bedrock.map(_.region), Some("us-east-2"))
      assertEquals(c.runtime.llmPlannerEnabled, false)
    }
    val model = load(
      ServiceRole.QueryApi,
      terraformEnv() + ("SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID" -> "anthropic.t14-override-v1:0")
    ).fold(es => fail(es.mkString("; ")), identity)
    assertEquals(model.runtime.bedrock.map(_.modelId), Some("anthropic.t14-override-v1:0"))
    val region = load(
      ServiceRole.QueryApi,
      terraformEnv() + ("SCHOLARCHAIN_RAG_BEDROCK_REGION" -> "us-west-2")
    ).fold(es => fail(es.mkString("; ")), identity)
    assertEquals(region.runtime.bedrock.map(_.region), Some("us-west-2"))
    // Malformed values: each fails startup, and no error repeats the value.
    Vector(
      "SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID" -> "t14 bad model",
      "SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID" -> "-t14leadingdash",
      "SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID" -> "t14model\ninjected",
      "SCHOLARCHAIN_RAG_BEDROCK_REGION" -> "US-EAST-2",
      "SCHOLARCHAIN_RAG_BEDROCK_REGION" -> "us-east-2\nx",
      "SCHOLARCHAIN_RAG_BEDROCK_REGION" -> "Bad!t14"
    ).foreach { kv =>
      val r = load(ServiceRole.QueryApi, terraformEnv() + kv)
      assert(r.isLeft, s"${kv._1} malformed value was accepted")
      r.left.toOption.get.foreach(e => assert(!e.contains(kv._2), s"error echoes the value: $e"))
    }
  }

  test("the deployed configuration holds no ARN, no 12-digit number and no 64-hex value") {
    assert(!confText.contains("arn:"), "an ARN in application.aws.conf")
    assert("""(?<![0-9])[0-9]{12}(?![0-9])""".r.findFirstIn(confText).isEmpty, "a 12-digit number")
    assert(
      """(?i)(?<![0-9a-f])[0-9a-f]{64}(?![0-9a-f])""".r.findFirstIn(confText).isEmpty,
      "a 64-hex value"
    )
    assert(!confText.contains("keys-secret-arn"), "a secret ARN key")
    assert(!"""(?m)^\s*profile\s*=""".r.findFirstIn(confText).isDefined, "a named profile")
  }

  // ----------------------------------------------------------------------------------------------
  // Backing.aws over a counting port
  // ----------------------------------------------------------------------------------------------

  private final class CountingPort(val settings: StorageSettings) extends AwsBackingPort {
    val tables = new java.util.concurrent.ConcurrentLinkedQueue[String]()
    val graphCalls = new AtomicInteger
    val registryCalls = new AtomicInteger
    val openCalls = new AtomicInteger
    val closed = new AtomicInteger
    private val fx = LocalFixture.build()
    def table(suffix: String): KeyValueTable = {
      tables.add(suffix); new FakeKeyValueTable(settings.tableName(suffix))
    }
    val objects: ObjectStore = new FakeObjectStore
    def graph: GraphQuery = {
      graphCalls.incrementAndGet(); throw new IllegalStateException("T13: no graph")
    }
    def objectRetrier: Retrier = fx.retrier
    def dynamoDbRetrier: Retrier = fx.retrier
    def registry(now: () => String): ArtifactRegistry = {
      registryCalls.incrementAndGet(); throw new IllegalStateException("T13: no registry")
    }
    def openRuntime(
        checkRunId: String,
        runtime: RuntimeSettings,
        useNeptune: Boolean,
        now: () => String,
        clock: RuntimeClock
    ): Either[String, OpenedRuntime] = {
      openCalls.incrementAndGet(); Left("the active graph run was not opened (NO_ACTIVE_RUN)")
    }
    override def close(): Unit = { closed.incrementAndGet(); () }
  }

  private def compose(role: ServiceRole, env: Map[String, String] = terraformEnv()) = {
    val c = load(role, env).fold(es => fail(es.mkString("; ")), identity)
    val made = new java.util.concurrent.atomic.AtomicReference[CountingPort]()
    val factory: StorageSettings => AwsBackingPort = s => {
      val p = new CountingPort(s); made.set(p); p
    }
    val r = Backing.aws(c, RuntimeClock.System, RunIdGenerator.secureRandom, factory)
    (r, Option(made.get))
  }

  test("roles: jobs, evidence and explain open no graph run, no registry, no Neptune") {
    Vector(ServiceRole.JobsApi, ServiceRole.EvidenceApi, ServiceRole.ExplainApi).foreach { role =>
      val (r, port) = compose(role)
      val b = r.fold(f => fail(s"${role.wire}: ${f.message}"), identity)
      val p = port.getOrElse(fail("no port"))
      assertEquals(b.graphRunId, "", role.wire)
      assertEquals(p.openCalls.get, 0, role.wire)
      assertEquals(p.registryCalls.get, 0, role.wire)
      assertEquals(p.graphCalls.get, 0, s"${role.wire} built the Neptune client at startup")
      import scala.jdk.CollectionConverters.*
      assertEquals(p.tables.asScala.toSet, Set("query-session", "evidence-bundle"), role.wire)
      // The runner of these roles refuses every query (never routed).
      b.close()
    }
  }

  test(
    "roles: graph-api reads only the registry; query roles open the runtime; failures not ready"
  ) {
    val (g, gp) = compose(ServiceRole.GraphApi)
    assert(g.left.toOption.exists(_.isInstanceOf[AwsBackingFailure.NotReady]), g.toString)
    assertEquals(gp.get.registryCalls.get, 1)
    assertEquals(gp.get.openCalls.get, 0)
    assertEquals(gp.get.closed.get, 1, "the port is not closed on failure")
    Vector(ServiceRole.QueryApi, ServiceRole.QueryWorker).foreach { role =>
      val (q, qp) = compose(role)
      q match {
        case Left(AwsBackingFailure.NotReady(m)) => assert(m.contains("NO_ACTIVE_RUN"), m)
        case other => fail(s"${role.wire}: $other")
      }
      assertEquals(qp.get.openCalls.get, 1)
      assertEquals(qp.get.registryCalls.get, 0)
      assertEquals(qp.get.graphCalls.get, 0)
      assert(qp.get.closed.get >= 1, "the port is not closed on failure")
    }
  }

  test(
    "Backing.aws never falls back to fakes: local role, placeholders and local-fixture refused"
  ) {
    // Role local: refused before any port exists.
    val local = ServiceConfig
      .load(confText + "\nscholarchain.services.role = \"local\"\n", terraformEnv())
      .fold(es => fail(es.mkString("; ")), identity)
    var made = 0
    val factory: StorageSettings => AwsBackingPort = s => { made += 1; new CountingPort(s) }
    val r1 = Backing.aws(local, RuntimeClock.System, RunIdGenerator.secureRandom, factory)
    assert(r1.left.toOption.exists(_.isInstanceOf[AwsBackingFailure.Refused]), r1.toString)
    // Placeholder store root (the offline fixture bucket): refused before any port exists.
    val placeholder =
      terraformEnv() + ("SCHOLARCHAIN_STORE_ROOT" -> "s3://example-fixture-bucket/scholarchain")
    load(ServiceRole.JobsApi, placeholder) match {
      case Right(c) =>
        val r2 = Backing.aws(c, RuntimeClock.System, RunIdGenerator.secureRandom, factory)
        assert(r2.left.toOption.exists(_.isInstanceOf[AwsBackingFailure.Refused]), r2.toString)
      case Left(_) => () // refused even earlier, at configuration
    }
    // A local-fixture configuration is never served by Backing.aws.
    val fixture = ServiceConfig
      .load(confText.replace("backend = \"aws\"", "backend = \"local-fixture\""), terraformEnv())
      .fold(es => fail(es.mkString("; ")), identity)
    val r3 = Backing.aws(fixture, RuntimeClock.System, RunIdGenerator.secureRandom, factory)
    assert(r3.left.toOption.exists(_.isInstanceOf[AwsBackingFailure.Refused]), r3.toString)
    assertEquals(made, 0, "a port (and so a client) was built for a refused configuration")
    // Backing.of for an aws config uses the production port, never Backing.local.
    val src = InfraSupport.readRel(
      "modules/services/src/main/scala/scholarchain/services/compose/ServiceApp.scala"
    )
    assert(src.contains("case Backend.Aws => aws(config, clock).left.map(_.message)"))
  }

  // ----------------------------------------------------------------------------------------------
  // Over HTTP (T10 harness): /readyz half-open readiness, replayed retryable message
  // ----------------------------------------------------------------------------------------------

  test("/readyz: 503 while a breaker is open, 200 once half open, and probes consume no trial") {
    val h = new ApiHarness(
      extraConfig = "scholarchain.services.breaker { failure-threshold = 2, open-ms = 400 }\n"
    )
    try {
      assertEquals(h.get("/readyz", key = None).status, 200)
      // Open each breaker the readiness reads (the read breaker and the workflow breaker) directly;
      // the probe is then exercised over real HTTP.
      Vector(h.app.readBreaker, h.app.breaker).foreach { b =>
        (1 to 2).foreach(_ => b.recordFailure())
        assert(!b.isClosed, "the breaker did not open")
        val open = h.get("/readyz", key = None)
        assertEquals(open.status, 503, open.toString)
        Thread.sleep(600)
        // Half open: ready without any traffic, and repeated probes do not take the trial.
        (1 to 5).foreach(_ => assertEquals(h.get("/readyz", key = None).status, 200))
        assert(!b.isClosed, "a probe closed the breaker")
        assert(b.allow(), "a readiness probe consumed the half-open trial")
        b.recordSuccess()
        assert(b.isClosed)
      }
      assertEquals(h.get("/readyz", key = None).status, 200)
    } finally h.close()
  }

  test("a replayed retryable failure keeps code and status and says to use a new key (HTTP)") {
    val slow: scholarchain.services.app.QueryRunner => scholarchain.services.app.QueryRunner =
      r => (req, id, st) => { Thread.sleep(2500); r.run(req, id, st) }
    val h = new ApiHarness(
      extraConfig = "scholarchain.services.query.sync-timeout-ms = 100\n",
      wrapRunner = slow
    )
    try {
      val key = Vector("Idempotency-Key" -> "t13-replay-key-0001")
      val body = ApiHarness.q(ApiHarness.Breadth)
      val first = h.query(body, headers = key)
      assert(
        first.body.objOpt.flatMap(_.get("retryable")).flatMap(_.boolOpt).contains(true),
        first.toString
      )
      Thread.sleep(3000)
      val again = h.query(body, headers = key)
      assertEquals(again.status, first.status, again.toString)
      assertEquals(again.code, first.code)
      assertEquals(again.header("Idempotent-Replayed"), Some("true"), again.toString)
      assertEquals(again.body("message").str, ErrorCatalog.ReplayedRetryableMessage)
      assertEquals(again.body("retryable").bool, true)
      // The OpenAPI document carries the same text.
      val openapi =
        InfraSupport.readRel("modules/services/src/main/resources/openapi/scholarchain-v1.yaml")
      assert(openapi.contains("x-replayed-retryable-message"), "no x-replayed-retryable-message")
      assert(
        openapi.contains(ErrorCatalog.ReplayedRetryableMessage.take(60)),
        "the OpenAPI text differs"
      )
    } finally h.close()
  }
}
