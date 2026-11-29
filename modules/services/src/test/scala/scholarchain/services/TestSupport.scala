package scholarchain.services

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.security.SecureRandom
import java.time.{Duration, Instant}
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue

import scala.jdk.CollectionConverters.*

import scholarchain.core.ids.RunIdGenerator
import scholarchain.rag.runtime.RuntimeClock
import scholarchain.services.app.{QueryRunner, ServiceStores}
import scholarchain.services.auth.ApiKeys
import scholarchain.services.compose.{Backing, LocalFixture, ServiceApp, ServiceConfig, ServiceRole}
import scholarchain.services.http.ApiServer
import scholarchain.rag.runtime.OfflineRuntime
import scholarchain.storage.testkit.{FakeKeyValueTable, RuntimeFixture}

/**
 * Test support: configurations, API keys generated at run time (only their hashes are configured;
 * no key literal exists in any file), a server on a localhost ephemeral port, and an HTTP client.
 */
object TestSupport {

  private val random = new SecureRandom()

  /** A fresh random API key for one test run (never written anywhere). */
  def freshKey(): String = {
    val b = new Array[Byte](24)
    random.nextBytes(b)
    "test-" + Base64.getUrlEncoder.withoutPadding.encodeToString(b)
  }

  /** One key per scope, generated per harness. */
  final case class Keys(query: String, read: String, audit: String, all: String)

  def newKeys(): Keys = Keys(freshKey(), freshKey(), freshKey(), freshKey())

  def keysBlock(k: Keys): String =
    s"""scholarchain.services.auth.keys = [
       |  { id = "query-client", sha256 = "${ApiKeys.sha256Hex(k.query)}", scopes = ["query"] }
       |  { id = "read-client", sha256 = "${ApiKeys.sha256Hex(k.read)}", scopes = ["read"] }
       |  { id = "audit-client", sha256 = "${ApiKeys.sha256Hex(k.audit)}", scopes = ["audit"] }
       |  { id = "all-client", sha256 = "${ApiKeys.sha256Hex(k.all)}",
       |    scopes = ["query", "read", "audit"] }
       |]
       |""".stripMargin

  /** The base configuration of the tests: local role, ephemeral localhost port. */
  val BaseConfig: String =
    """scholarchain.services {
      |  role = "local"
      |  backend = "local-fixture"
      |  http { host = "127.0.0.1", port = 0 }
      |  rate-limit { requests-per-second = 1000, burst = 1000 }
      |  worker { poll-ms = 5, max-poll-ms = 20, progress-ms = 5, renew-ms = 50 }
      |}
      |scholarchain.rag.runtime { mode = "offline" }
      |""".stripMargin

  def config(keys: Keys, extra: String = ""): ServiceConfig =
    ServiceConfig.load(BaseConfig + keysBlock(keys) + extra, Map.empty) match {
      case Right(c) => c
      case Left(es) => throw new AssertionError(es.mkString("; "))
    }

  /** A clock tests can move (lease expiry, staleness, breaker). */
  final class ManualClock(start: Instant) {
    private var t = start
    def now(): Instant = synchronized(t)
    def advanceMillis(ms: Long): Unit = synchronized { t = t.plusMillis(ms) }
  }

  final case class Res(status: Int, body: ujson.Value, headers: Map[String, String], raw: String) {
    def header(n: String): Option[String] = headers.get(n.toLowerCase(java.util.Locale.ROOT))
    def code: String = body.obj.get("error").map(_.str).getOrElse("")
  }

  /** A running local service on 127.0.0.1 and an ephemeral port. */
  final class Harness(
      extra: String = "",
      wrap: QueryRunner => QueryRunner = identity,
      val clock: Option[ManualClock] = None,
      runIds: RunIdGenerator = RunIdGenerator.secureRandom,
      wrapStores: (ServiceStores, RuntimeFixture) => ServiceStores = (s, _) => s,
      role: ServiceRole = ServiceRole.Local,
      backingOf: Option[(ServiceConfig, RuntimeFixture, FakeKeyValueTable) => Backing] = None
  ) extends AutoCloseable {
    val keys: Keys = newKeys()
    val config: ServiceConfig =
      TestSupport.config(keys, extra + s"\nscholarchain.services.role = \"${role.wire}\"\n")
    val logs = new ConcurrentLinkedQueue[String]()
    val accessLines = new ConcurrentLinkedQueue[String]()
    private val now: () => Instant = clock.fold(() => Instant.now())(c => () => c.now())

    /** The fixture behind the stores (its `sessionTable` injector simulates store failures). */
    val fixture: RuntimeFixture = LocalFixture.build()

    /** The bundle and evidence-index table (its injector simulates Evidence API store failures). */
    val bundleTable = new FakeKeyValueTable(OfflineRuntime.EvidenceBundleTable)
    val backing: Backing = {
      val b = backingOf match {
        case Some(f) => f(config, fixture, bundleTable)
        case None =>
          Backing.local(config, RuntimeClock.System, fixture, bundleTable) match {
            case Right(b) => b
            case Left(m) => throw new AssertionError(m)
          }
      }
      b.copy(runner = wrap(b.runner), stores = wrapStores(b.stores, fixture))
    }
    val app = new ServiceApp(
      config,
      backing,
      runIds,
      now,
      _ => (),
      m => { logs.add(m); () },
      m => { accessLines.add(m); () }
    )
    val server: ApiServer = app.server(role)
    server.start()
    val base = s"http://127.0.0.1:${server.port}"
    private val client =
      HttpClient
        .newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    def send(
        method: String,
        path: String,
        body: Option[String] = None,
        key: Option[String] = Some(keys.all),
        headers: Vector[(String, String)] = Vector.empty,
        bodyBytes: Option[Array[Byte]] = None
    ): Res = {
      val b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(60))
      key.foreach(k => b.header("Authorization", s"Bearer $k"))
      headers.foreach((k, v) => b.header(k, v))
      val publisher = bodyBytes
        .map(HttpRequest.BodyPublishers.ofByteArray)
        .orElse(body.map(HttpRequest.BodyPublishers.ofString))
        .getOrElse(HttpRequest.BodyPublishers.noBody())
      if (!headers.exists(_._1.equalsIgnoreCase("Content-Type")) && body.isDefined)
        b.header("Content-Type", "application/json")
      b.method(method, publisher)
      val r = client.send(b.build(), HttpResponse.BodyHandlers.ofString())
      val hs = r
        .headers()
        .map()
        .asScala
        .toMap
        .map((k, v) => k.toLowerCase(java.util.Locale.ROOT) -> v.asScala.headOption.getOrElse(""))
      val parsed = scala.util.Try(ujson.read(r.body())).getOrElse(ujson.Null)
      Res(r.statusCode(), parsed, hs, r.body())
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
      backing.close()
    }
  }

  def q(question: String, mode: String = "synchronous", extraFields: String = ""): String =
    ujson.write(ujson.Obj("question" -> question, "mode" -> mode)).dropRight(1) + extraFields + "}"

  /** A verified ranking over the local fixture. */
  val RankingQuestion: String = "Which 3 researchers have the most distinct coauthors?"

  /** A question about an unknown person: a 200 abstention (L9-3). */
  val UnknownPersonQuestion: String = "How many coauthors does Zed Zulu have?"
}
