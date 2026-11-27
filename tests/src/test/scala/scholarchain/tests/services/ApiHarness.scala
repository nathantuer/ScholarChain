package scholarchain.tests.services

import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.security.SecureRandom
import java.time.{Duration, Instant}
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference

import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.RunIdGenerator
import scholarchain.core.model.ApiQueryRequest
import scholarchain.rag.runtime.{
  DeterministicSynthesizer,
  OfflineRuntime,
  QueryPlanner,
  QueryRequestError,
  RequestResult,
  RuntimeClock,
  RuntimeWorkflow,
  SemanticContextStage
}
import scholarchain.services.app.{QueryRunner, ServiceStores}
import scholarchain.services.auth.ApiKeys
import scholarchain.services.compose.{Backing, LocalFixture, ServiceApp, ServiceConfig, ServiceRole}
import scholarchain.services.http.ApiServer
import scholarchain.storage.ports.*
import scholarchain.storage.repo.{
  ApiIdempotency,
  EvidenceBundles,
  EvidenceIndex,
  ExecutionTraces,
  Jobs,
  KeyValueOps,
  QueryAudits,
  QuerySessions
}
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.runtime.GraphExploration
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore, RuntimeFixture}

/**
 * Work order T10-2: an independent harness for the Phase 10 services (written without the services
 * module's own test support). It starts `ServiceApp` in-process on `127.0.0.1` with an ephemeral
 * port, on storage's offline fakes, and talks to it over real HTTP with the JDK client.
 *
 * API keys are generated at run time with `SecureRandom`; only their SHA-256 hashes are configured.
 *
 * Two compositions:
 *   - `Composition.BackingLocal`: the services' own `Backing.local` (the production `local-fixture`
 *     wiring), unchanged.
 *   - `Composition.Controlled` (default): the same wiring rebuilt here so that every store the
 *     services read goes through a [[Fault]]-controlled port in front of the same fakes the runtime
 *     writes. With every fault `Off` it behaves exactly like `Backing.local`; it lets a test make a
 *     store call fail (typed error), throw, or stall, and optionally adds a semantic stage (for the
 *     benchmark questions that need one; the services' `Backing.local` wires none).
 */
object ApiHarness {

  private val random = new SecureRandom()

  def freshKey(): String = {
    val b = new Array[Byte](24)
    random.nextBytes(b)
    "t10k-" + Base64.getUrlEncoder.withoutPadding.encodeToString(b)
  }

  final case class Keys(query: String, read: String, audit: String, all: String) {
    def every: Vector[String] = Vector(query, read, audit, all)
  }

  enum Composition {
    case BackingLocal
    case Controlled
  }

  /** What a controlled port does on its next calls. */
  enum Fault {
    case Off
    case Fail(error: StoreError)
    case Throw
    case Stall(millis: Long)
  }

  object Faults {
    def server(msg: String = "store failed"): Fault = Fault.Fail(StoreError.serverError(msg))
    def throttled(msg: String = "slow down"): Fault = Fault.Fail(StoreError.throttled(msg))
    def timeout(msg: String = "timed out"): Fault =
      Fault.Fail(StoreError(ErrorClass.Timeout, "TIMEOUT", msg, None))
  }

  /** A fault switch shared by the wrappers of one store. */
  final class Switch {
    val fault = new AtomicReference[Fault](Fault.Off)
    val calls = new java.util.concurrent.atomic.AtomicInteger(0)
    def set(f: Fault): Unit = fault.set(f)
    def off(): Unit = fault.set(Fault.Off)
    def apply[A](op: => Either[StoreError, A]): Either[StoreError, A] = {
      calls.incrementAndGet()
      fault.get match {
        case Fault.Off => op
        case Fault.Fail(e) => Left(e)
        case Fault.Throw => throw new IllegalStateException("injected crash")
        case Fault.Stall(ms) => Thread.sleep(ms); op
      }
    }
  }

  final class ControlledTable(inner: KeyValueTable, sw: Switch) extends KeyValueTable {
    def tableName: String = inner.tableName
    def get(key: ItemKey, consistent: Boolean): Either[StoreError, Option[Item]] =
      sw(inner.get(key, consistent))
    def put(item: Item, condition: Option[Condition]): Either[StoreError, WriteOutcome] =
      sw(inner.put(item, condition))
    def update(
        key: ItemKey,
        condition: Condition,
        set: Map[String, AttrValue],
        remove: Set[String]
    ): Either[StoreError, WriteOutcome] = sw(inner.update(key, condition, set, remove))
    def query(
        pk: String,
        skPrefix: Option[String],
        limit: Int,
        exclusiveStartKey: Option[ItemKey],
        consistent: Boolean
    ): Either[StoreError, QueryPage] =
      sw(inner.query(pk, skPrefix, limit, exclusiveStartKey, consistent))
    def batchPut(items: Vector[Item]): Either[StoreError, BatchPutOutcome] =
      sw(inner.batchPut(items))
  }

  final class ControlledGraph(inner: GraphQuery, sw: Switch) extends GraphQuery {
    def query(
        text: String,
        parameters: ujson.Obj
    ): Either[StoreError, Vector[Map[String, ujson.Value]]] = sw(inner.query(text, parameters))
  }

  final case class Res(status: Int, body: ujson.Value, headers: Map[String, String], raw: String) {
    def header(n: String): Option[String] = headers.get(n.toLowerCase(java.util.Locale.ROOT))
    def code: String = body.objOpt.flatMap(_.get("error")).flatMap(_.strOpt).getOrElse("")
    override def toString: String = s"$status $raw"
  }

  /** A query body (`mode` and any extra JSON members appended verbatim). */
  def q(question: String, mode: String = "synchronous", extra: String = ""): String =
    ujson.write(ujson.Obj("question" -> question, "mode" -> mode)).dropRight(1) + extra + "}"

  val Base: String =
    """scholarchain.services {
      |  role = "local"
      |  backend = "local-fixture"
      |  http { host = "127.0.0.1", port = 0 }
      |  rate-limit { requests-per-second = 5000, burst = 5000 }
      |  worker { poll-ms = 5, max-poll-ms = 20, progress-ms = 5, renew-ms = 50 }
      |}
      |scholarchain.rag.runtime { mode = "offline" }
      |""".stripMargin

  def keysBlock(k: Keys): String =
    s"""scholarchain.services.auth.keys = [
       |  { id = "t10-query", sha256 = "${ApiKeys.sha256Hex(k.query)}", scopes = ["query"] }
       |  { id = "t10-read", sha256 = "${ApiKeys.sha256Hex(k.read)}", scopes = ["read"] }
       |  { id = "t10-audit", sha256 = "${ApiKeys.sha256Hex(k.audit)}", scopes = ["audit"] }
       |  { id = "t10-all", sha256 = "${ApiKeys.sha256Hex(k.all)}",
       |    scopes = ["query", "read", "audit"] }
       |]
       |""".stripMargin

  /** The verified ranking question of the local fixture. */
  val Ranking: String = "Which 3 researchers have the most distinct coauthors?"

  /** An answered, verified single-researcher question of the local fixture. */
  val Breadth: String = "How many coauthors does Alice Archer have?"
}

final class ApiHarness(
    extraConfig: String = "",
    composition: ApiHarness.Composition = ApiHarness.Composition.Controlled,
    fixture: () => RuntimeFixture = () => LocalFixture.build(),
    clock: RuntimeClock = RuntimeClock.System,
    semantic: RuntimeFixture => Option[SemanticContextStage] = _ => None,
    wrapRunner: QueryRunner => QueryRunner = identity,
    role: ServiceRole = ServiceRole.Local
) extends AutoCloseable {
  import ApiHarness.*

  val keys: Keys = Keys(freshKey(), freshKey(), freshKey(), freshKey())
  val config: ServiceConfig =
    ServiceConfig.load(
      Base + keysBlock(keys) + extraConfig + s"\nscholarchain.services.role = \"${role.wire}\"\n",
      Map.empty
    ) match {
      case Right(c) => c
      case Left(es) => throw new AssertionError(es.mkString("; "))
    }

  val fx: RuntimeFixture = fixture()
  val bundleTable = new FakeKeyValueTable(OfflineRuntime.EvidenceBundleTable)

  /** Fault switches of the services' reads: QuerySession table, EvidenceBundle table, graph. */
  val sessionSwitch = new Switch
  val bundleSwitch = new Switch
  val graphSwitch = new Switch

  /** Every runner outcome, by request run ID (= trace ID of a synchronous query, = job ID). */
  val outcomes =
    new java.util.concurrent.ConcurrentHashMap[String, Either[QueryRequestError, RequestResult]]()

  private def recording(r: QueryRunner): QueryRunner =
    (request: ApiQueryRequest, runId: String, onStage: String => Unit) => {
      val o = r.run(request, runId, onStage)
      outcomes.put(runId, o)
      o
    }

  val backing: Backing = composition match {
    case Composition.BackingLocal =>
      Backing.local(config, clock, fx, bundleTable) match {
        case Right(b) => b.copy(runner = recording(wrapRunner(b.runner)))
        case Left(m) => throw new AssertionError(m)
      }
    case Composition.Controlled =>
      val objects = new FakeObjectStore
      val records = OfflineRuntime.records(fx, bundleTable, objects)
      val stages = OfflineRuntime.stages(fx, config.runtime, semantic(fx), Some(records))
      val wf = RuntimeWorkflow
        .create(
          config.runtime,
          stages,
          DeterministicSynthesizer,
          new QueryPlanner(fx.windows, config.runtime.budgets),
          clock
        )
        .fold(e => throw new AssertionError(s"runtime startup refused: ${e.code}"), identity)
      val sess = KeyValueOps(new ControlledTable(fx.sessionTable, sessionSwitch), fx.retrier)
      val bund = KeyValueOps(new ControlledTable(bundleTable, bundleSwitch), fx.retrier)
      val t = Backing.ItemThresholdBytes
      Backing(
        ServiceStores(
          new Jobs(sess, t, config.jobs),
          new ApiIdempotency(sess, t, config.idempotencyRetentionSeconds),
          new QuerySessions(sess, t),
          new EvidenceBundles(bund, objects, fx.retrier, OfflineRuntime.StoreRoot, t, 100),
          new EvidenceIndex(bund, t),
          new ExecutionTraces(sess, t),
          new QueryAudits(sess, t),
          new GraphExploration(new ControlledGraph(fx.graph, graphSwitch))
        ),
        recording(wrapRunner(QueryRunner.of(wf))),
        fx.graphRunId
      )
  }

  val logs = new ConcurrentLinkedQueue[String]()
  val accessLines = new ConcurrentLinkedQueue[String]()

  val app = new ServiceApp(
    config,
    backing,
    RunIdGenerator.secureRandom,
    () => Instant.now(),
    _ => (),
    m => { logs.add(m); () },
    m => { accessLines.add(m); () }
  )
  val server: ApiServer = app.server(role)
  server.start()
  val base = s"http://127.0.0.1:${server.port}"

  /** Every log and access-log line so far. */
  def allLogLines: Vector[String] = logs.asScala.toVector ++ accessLines.asScala.toVector

  private val client =
    HttpClient
      .newBuilder()
      .version(HttpClient.Version.HTTP_1_1)
      .connectTimeout(Duration.ofSeconds(10))
      .build()

  /** Every response this harness received (for the contract checks). */
  val observed = new ConcurrentLinkedQueue[(String, String, Res)]()

  def send(
      method: String,
      path: String,
      body: Option[String] = None,
      key: Option[String] = Some(keys.all),
      headers: Vector[(String, String)] = Vector.empty,
      bytes: Option[Array[Byte]] = None,
      chunked: Boolean = false,
      authHeader: Option[String] = None,
      freshConnection: Boolean = false
  ): Res = {
    val b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(90))
    authHeader.orElse(key.map(k => s"Bearer $k")).foreach(v => b.header("Authorization", v))
    headers.foreach((k, v) => b.header(k, v))
    val payload = bytes.orElse(body.map(_.getBytes("UTF-8")))
    val publisher = payload match {
      case Some(p) if chunked =>
        HttpRequest.BodyPublishers.ofInputStream(() => new ByteArrayInputStream(p))
      case Some(p) => HttpRequest.BodyPublishers.ofByteArray(p)
      case None => HttpRequest.BodyPublishers.noBody()
    }
    if (payload.isDefined && !headers.exists(_._1.equalsIgnoreCase("Content-Type")))
      b.header("Content-Type", "application/json")
    b.method(method, publisher)
    // A refused oversized body is answered before it is read, and the server then closes the
    // connection; requests around it use their own connection so that no pooled connection is
    // reused after the close.
    val c =
      if (!freshConnection) client
      else HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
    val r = c.send(b.build(), HttpResponse.BodyHandlers.ofString())
    val hs = r
      .headers()
      .map()
      .asScala
      .toMap
      .map((k, v) => k.toLowerCase(java.util.Locale.ROOT) -> v.asScala.headOption.getOrElse(""))
    val parsed = scala.util.Try(ujson.read(r.body())).getOrElse(ujson.Null)
    val res = Res(r.statusCode(), parsed, hs, r.body())
    observed.add((method, path, res))
    res
  }

  def get(path: String, key: Option[String] = Some(keys.all)): Res = send("GET", path, key = key)

  def query(
      json: String,
      key: Option[String] = Some(keys.all),
      headers: Vector[(String, String)] = Vector.empty
  ): Res = send("POST", "/v1/query", Some(json), key, headers)

  def close(): Unit = {
    server.stop()
    app.shutdown()
  }
}
