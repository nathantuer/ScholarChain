package scholarchain.services

import java.util.concurrent.atomic.AtomicInteger

import munit.FunSuite
import scholarchain.services.TestSupport.*
import scholarchain.services.app.QueryRunner
import scholarchain.services.auth.ApiKeys
import scholarchain.services.compose.ServiceConfig
import scholarchain.services.http.{ApiServer, ErrorCatalog}

/**
 * Phase 11 repairs (work order SV11-1): review R-P11-1D MINOR-3 (no fallback from `auth.keys-env`
 * to `auth.keys`), R-P11-1D NIT-6 (one configuration error per key; `http.host` non-blank) and
 * R-P11-1B NIT-2 (a repeated `Authorization` or `Idempotency-Key` is 400 `DUPLICATE_HEADER`).
 */
class Phase11RepairSuite extends FunSuite {

  private val fileSha = ApiKeys.sha256Hex(freshKey())
  private val envSha = ApiKeys.sha256Hex(freshKey())
  private val Var = "SCHOLARCHAIN_API_KEY_HASHES"
  private val fileKeys =
    s"""scholarchain.services.auth.keys = [{ id = "file-key", sha256 = "$fileSha", scopes = ["query"] }]
       |""".stripMargin
  private def withKeys(extra: String): String = BaseConfig + fileKeys + extra
  private def errorsOf(text: String, env: Map[String, String] = Map.empty): Vector[String] =
    ServiceConfig.load(text, env).left.toOption.getOrElse(fail(s"configuration loaded: $text"))

  // ---------------------------------------------------------------------------------------------
  // R-P11-1D MINOR-3: keys-env.
  // ---------------------------------------------------------------------------------------------

  test("MINOR-3: keys-env set and the variable absent is exactly the fixed error; no fallback") {
    val text = withKeys(s"scholarchain.services.auth.keys-env = \"$Var\"\n")
    val es = errorsOf(text, Map("OTHER_VARIABLE" -> "x"))
    assertEquals(es, Vector(ServiceConfig.KeysEnvAbsent))
    es.foreach { e =>
      assert(!e.contains(fileSha), e)
      assert(!e.contains(Var), "the error names the setting, not the variable")
    }
  }

  test("MINOR-3: keys-env present with an empty array never falls back to the file's keys") {
    val text = withKeys(s"scholarchain.services.auth.keys-env = \"$Var\"\n")
    val c = ServiceConfig.load(text, Map(Var -> "[]")).fold(es => fail(es.mkString("; ")), identity)
    assertEquals(c.keys, Vector.empty)
  }

  test("MINOR-3: keys-env present is the only key source; unset uses auth.keys") {
    val text = withKeys(s"scholarchain.services.auth.keys-env = \"$Var\"\n")
    val env = Map(Var -> s"""[{"id":"env-key","sha256":"$envSha","scopes":["read"]}]""")
    assertEquals(ServiceConfig.load(text, env).map(_.keys.map(_.id)), Right(Vector("env-key")))
    assertEquals(
      ServiceConfig.load(withKeys(""), env).map(_.keys.map(_.id)),
      Right(Vector("file-key"))
    )
  }

  test("MINOR-3: an invalid, blank or null keys-env is an error and never falls back") {
    Vector("\"not a name\"", "\"\"", "null", "{ a = 1 }").foreach { v =>
      val es = errorsOf(withKeys(s"scholarchain.services.auth.keys-env = $v\n"))
      assertEquals(
        es,
        Vector("scholarchain.services.auth.keys-env must be an environment variable name"),
        v
      )
    }
  }

  // ---------------------------------------------------------------------------------------------
  // R-P11-1D NIT-6: one error per key; http.host.
  // ---------------------------------------------------------------------------------------------

  test("NIT-6: a key of the wrong type gives exactly one error, which names the key") {
    Vector(
      "scholarchain.services.http.handler-threads = \"zqxj\"" -> "http.handler-threads",
      "scholarchain.services.http.port = { a = 1 }" -> "http.port",
      "scholarchain.services.store.threads = [1, 2]" -> "store.threads",
      "scholarchain.services.rate-limit.requests-per-second = \"zqxj\"" ->
        "rate-limit.requests-per-second",
      "scholarchain.services.role = { a = 1 }" -> "role",
      "scholarchain.services.backend = [1]" -> "backend",
      "scholarchain.services.http.host = { a = 1 }" -> "http.host"
    ).foreach { (line, key) =>
      val es = errorsOf(withKeys(line + "\n"))
      assertEquals(es.size, 1, s"$line -> $es")
      assert(es.head.startsWith(s"scholarchain.services.$key "), es.head)
      assert(!es.head.contains("zqxj"), "the error never repeats the value")
    }
  }

  test("NIT-6: a value outside its range still gives one error per key") {
    val es = errorsOf(
      withKeys(
        "scholarchain.services.http.handler-threads = 0\n" +
          "scholarchain.services.rate-limit.requests-per-second = -1\n"
      )
    )
    assertEquals(
      es,
      Vector(
        "scholarchain.services.http.handler-threads must be an integer in 1..512",
        "scholarchain.services.rate-limit.requests-per-second must be a number in (0, 1000000]"
      )
    )
  }

  test("NIT-6: http.host must be non-blank; a host name or address loads") {
    Vector("\"\"", "\"   \"").foreach { v =>
      assertEquals(
        errorsOf(withKeys(s"scholarchain.services.http.host = $v\n")),
        Vector("scholarchain.services.http.host must be a non-blank host name or address"),
        v
      )
    }
    Vector("127.0.0.1", "localhost", "0.0.0.0").foreach { h =>
      val c = ServiceConfig.load(withKeys(s"scholarchain.services.http.host = \"$h\"\n"), Map.empty)
      assertEquals(c.map(_.http.host), Right(h))
    }
  }

  // ---------------------------------------------------------------------------------------------
  // R-P11-1B NIT-2: repeated headers.
  // ---------------------------------------------------------------------------------------------

  test("NIT-2: headerView keeps the first value and names every repeated header") {
    val (first, repeated) = ApiServer.headerView(
      Vector(
        "Authorization" -> Vector("Bearer a"),
        "authorization" -> Vector("Bearer b"),
        "Idempotency-key" -> Vector("k1", "k2"),
        "X-request-id" -> Vector("r1", "r2"),
        "Content-type" -> Vector("application/json"),
        "Accept" -> Vector("a, b"),
        "X-empty" -> Vector.empty
      )
    )
    assertEquals(first("authorization"), "Bearer a")
    assertEquals(first("idempotency-key"), "k1")
    assertEquals(first("x-request-id"), "r1")
    assertEquals(first("accept"), "a, b")
    assert(!first.contains("x-empty"))
    assertEquals(repeated, Set("authorization", "idempotency-key", "x-request-id"))
  }

  test("NIT-2: the DUPLICATE_HEADER code is a 400 with fixed text") {
    val e = ErrorCatalog(ApiServer.DuplicateHeader)
    assertEquals((e.status, e.code, e.retryable), (400, "DUPLICATE_HEADER", false))
    assert(e.message.contains("at most once"))
  }

  private def counting(n: AtomicInteger): QueryRunner => QueryRunner =
    inner =>
      (request, runId, onStage) => { n.incrementAndGet(); inner.run(request, runId, onStage) }

  test("NIT-2: two Authorization headers are 400 DUPLICATE_HEADER on every authenticated route") {
    val runs = new AtomicInteger(0)
    val s = new Harness(wrap = counting(runs))
    try {
      val k = s.keys
      Vector(
        Vector(k.read, k.query),
        Vector(k.query, k.query), // the same valid key twice is still refused
        Vector(k.all, freshKey())
      ).foreach { pair =>
        val hs = pair.map(v => "Authorization" -> s"Bearer $v")
        Vector(
          s.send("POST", "/v1/query", Some(q(RankingQuestion)), key = None, headers = hs),
          s.send("GET", "/v1/jobs/run1:00000000-0000-4000-8000-000000000001", None, None, hs),
          s.send("GET", "/metrics", None, None, hs)
        ).foreach { r =>
          assertEquals(r.status, 400, r.raw)
          assertEquals(r.code, "DUPLICATE_HEADER")
          assertEquals(r.body("message").str, ErrorCatalog("DUPLICATE_HEADER").message)
          assertEquals(r.header("WWW-Authenticate"), None)
          pair.foreach(v => assert(!r.raw.contains(v), "no key is echoed"))
        }
      }
      assertEquals(runs.get, 0, "no refused request ran the workflow")
      // A public route reads no Authorization: two headers are ignored there.
      val hs = Vector("Authorization" -> "Bearer a", "Authorization" -> "Bearer b")
      assertEquals(s.send("GET", "/healthz", None, None, hs).status, 200)
      // One Authorization header still works.
      assertEquals(s.query(q(RankingQuestion)).status, 200)
    } finally s.close()
  }

  test("NIT-2: two Idempotency-Key headers are 400 DUPLICATE_HEADER; the workflow never runs") {
    val runs = new AtomicInteger(0)
    val s = new Harness(wrap = counting(runs))
    try {
      Vector(Vector("a-1", "b-1"), Vector("same-1", "same-1")).foreach { keys =>
        val hs = keys.map("Idempotency-Key" -> _)
        Vector("synchronous", "asynchronous").foreach { mode =>
          val r = s.query(q(RankingQuestion, mode), headers = hs)
          assertEquals(r.status, 400, r.raw)
          assertEquals(r.code, "DUPLICATE_HEADER")
          keys.foreach(k => assert(!r.raw.contains(k), "no header value is echoed"))
        }
      }
      assertEquals(runs.get, 0)
      // Neither value was recorded: each key alone is a fresh request, not a replay.
      val first = s.query(q(RankingQuestion), headers = Vector("Idempotency-Key" -> "a-1"))
      assertEquals(first.status, 200, first.raw)
      assertEquals(first.header("Idempotent-Replayed"), None)
      assertEquals(runs.get, 1)
    } finally s.close()
  }

  test("NIT-2: other repeated headers keep their first value (X-Request-Id)") {
    val s = new Harness()
    try {
      val r = s.send(
        "GET",
        "/healthz",
        None,
        None,
        Vector("X-Request-Id" -> "first-id", "X-Request-Id" -> "second-id")
      )
      assertEquals(r.status, 200)
      assertEquals(r.header("X-Request-Id"), Some("first-id"))
    } finally s.close()
  }
}
