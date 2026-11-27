package scholarchain.services

import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.concurrent.{CountDownLatch, TimeUnit}

import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import scholarchain.core.ids.RunIds
import scholarchain.services.TestSupport.*
import scholarchain.services.app.QueryRunner

/** HTTP foundation: ops endpoints, headers, routing, size cap, strict parsing, no echo. */
class HttpFoundationSuite extends FunSuite {

  private given ExecutionContext = ExecutionContext.global
  private val h = FunFixture[Harness](_ => new Harness(), _.close())

  /** Client input that must never appear in an error body. */
  private val Sentinel = "zqxjsentinel4417"

  private def assertErrorShape(r: Res, status: Int, code: String): Unit = {
    assertEquals(r.status, status, r.raw)
    assertEquals(r.code, code, r.raw)
    assertEquals(r.body("traceId").str, r.header("X-Trace-Id").get)
    assert(RunIds.isValid(r.body("traceId").str))
    assert(r.body("message").str.nonEmpty)
    assert(r.body.obj.contains("retryable"))
    assert(!r.raw.contains(Sentinel), r.raw)
  }

  h.test("health and readiness are public, distinct, and expose nothing else") { s =>
    val health = s.get("/healthz", key = None)
    assertEquals(health.status, 200)
    assertEquals(health.body, ujson.Obj("status" -> "ok"))
    val ready = s.get("/readyz", key = None)
    assertEquals(ready.status, 200)
    assertEquals(ready.body, ujson.Obj("status" -> "ready"))
    (1 to s.config.breaker.failureThreshold).foreach(_ => s.app.breaker.recordFailure())
    val notReady = s.get("/readyz", key = None)
    assertErrorShape(notReady, 503, "NOT_READY")
    assertEquals(s.get("/healthz", key = None).status, 200, "liveness ignores the breaker")
    Vector(health, ready, notReady).foreach { r =>
      assert(!r.raw.contains(s.keys.all) && !r.raw.contains("sha256") && !r.raw.contains("arn:"))
    }
  }

  h.test("every response carries X-Request-Id and a run1: X-Trace-Id") { s =>
    val kept =
      s.send("GET", "/healthz", key = None, headers = Vector("X-Request-Id" -> "abc-123.x"))
    assertEquals(kept.header("X-Request-Id"), Some("abc-123.x"))
    assert(RunIds.isValid(kept.header("X-Trace-Id").get))
    val unsafe = s.send(
      "GET",
      "/healthz",
      key = None,
      headers = Vector("X-Request-Id" -> s"$Sentinel<script>")
    )
    val generated = unsafe.header("X-Request-Id").get
    assert(!generated.contains(Sentinel))
    assert(generated.matches("^[0-9a-f-]{36}$"), generated)
    val missing = s.get("/v1/nothing-here")
    assertErrorShape(missing, 404, "NOT_FOUND")
    assert(missing.header("X-Request-Id").isDefined)
    assertEquals(missing.header("Content-Type"), Some("application/json; charset=utf-8"))
    assertEquals(missing.header("Cache-Control"), Some("no-store"))
  }

  h.test("unknown paths are 404 and a wrong method is 405 with Allow") { s =>
    assertErrorShape(s.get(s"/v1/$Sentinel"), 404, "NOT_FOUND")
    assertErrorShape(s.get("/healthz/"), 404, "NOT_FOUND")
    val wrong = s.get("/v1/query")
    assertErrorShape(wrong, 405, "METHOD_NOT_ALLOWED")
    assertEquals(wrong.header("Allow"), Some("POST"))
  }

  h.test("the body size cap: a larger body is refused (400 REQUEST_TOO_LARGE)") { s =>
    val big = q("x" * (s.config.http.maxBodyBytes + 10) + Sentinel)
    assertErrorShape(s.query(big), 400, "REQUEST_TOO_LARGE")
  }

  h.test("malformed JSON, invalid UTF-8 and a wrong media type are 400") { s =>
    assertErrorShape(s.query(s"""{"question": "$Sentinel" """), 400, "INVALID_JSON")
    assertErrorShape(s.query(""), 400, "INVALID_JSON")
    val badUtf8 = Array[Byte]('{'.toByte, '"'.toByte, 0xc3.toByte, 0x28.toByte, '"'.toByte)
    assertErrorShape(
      s.send(
        "POST",
        "/v1/query",
        bodyBytes = Some(badUtf8),
        headers = Vector("Content-Type" -> "application/json")
      ),
      400,
      "INVALID_JSON"
    )
    assertErrorShape(
      s.send(
        "POST",
        "/v1/query",
        Some(q(RankingQuestion)),
        headers = Vector("Content-Type" -> "text/plain")
      ),
      400,
      "INVALID_CONTENT_TYPE"
    )
  }

  h.test("the strict reader: unknown keys, duplicate keys and bad enums are 400 and never echoed") {
    s =>
      val unknownTop = s.query(s"""{"question": "Who is Alice Archer?", "$Sentinel": 1}""")
      assertErrorShape(unknownTop, 400, "INVALID_REQUEST")
      assertEquals(unknownTop.body("fields").arr.map(_("field").str).toVector, Vector("request"))
      val unknownNested =
        s.query(s"""{"question": "Who is Alice Archer?", "constraints": {"$Sentinel": []}}""")
      assertErrorShape(unknownNested, 400, "INVALID_REQUEST")
      val duplicate = s.query(
        s"""{"question": "Who is Alice Archer?", "question": "$Sentinel"}"""
      )
      assertErrorShape(duplicate, 400, "INVALID_REQUEST")
      val badMode = s.query(s"""{"question": "Who is Alice Archer?", "mode": "$Sentinel"}""")
      assertErrorShape(badMode, 400, "INVALID_REQUEST")
      assertEquals(badMode.body("fields").arr.map(_("field").str).toVector, Vector("mode"))
      val badMetric = s.query(
        s"""{"question": "Who is Alice Archer?", "analysis": {"rankingMetric": "$Sentinel"}}"""
      )
      assertErrorShape(badMetric, 400, "INVALID_REQUEST")
      assertEquals(
        badMetric.body("fields").arr.map(_("field").str).toVector,
        Vector("analysis.rankingMetric")
      )
      val wrongType =
        s.query("""{"question": "Who is Alice Archer?", "constraints": {"yearFrom": "x"}}""")
      assertErrorShape(wrongType, 400, "INVALID_REQUEST")
      assertErrorShape(s.query("""{"mode": "synchronous"}"""), 400, "INVALID_REQUEST")
      assertErrorShape(s.query("[1, 2]"), 400, "INVALID_REQUEST")
  }

  h.test("core validation failures name field paths only (NFD question, year order, lists)") { s =>
    val nfd = Normalizer.normalize(s"Who is Amélie $Sentinel?", Normalizer.Form.NFD)
    val r1 = s.query(ujson.write(ujson.Obj("question" -> nfd)))
    assertErrorShape(r1, 400, "INVALID_REQUEST")
    assertEquals(r1.body("fields").arr.map(_("field").str).toVector, Vector("question"))
    val years = s.query(
      q(RankingQuestion, extraFields = ""","constraints":{"yearFrom":2024,"yearTo":2020}""")
    )
    assertErrorShape(years, 400, "INVALID_REQUEST")
    assert(!years.raw.contains("2024") && !years.raw.contains("2020"), years.raw)
    // Review T10-2 N3: the question's own typed codes, with the field `question`.
    val tooLong = s.query(q("Who is " + ("a" * 1200) + "?"))
    assertErrorShape(tooLong, 400, "QUESTION_TOO_LONG")
    assertEquals(tooLong.body("fields").arr.map(_("field").str).toVector, Vector("question"))
    assertEquals(tooLong.body("message").str, "The question exceeds the maximum length.")
    Vector("", "   ", "\t \n").foreach { blank =>
      val r = s.query(ujson.write(ujson.Obj("question" -> blank)))
      assertErrorShape(r, 400, "EMPTY_QUESTION")
      assertEquals(r.body("fields").arr.map(_("field").str).toVector, Vector("question"))
      assertEquals(r.body("message").str, "The question is blank.")
    }
    // Exactly at the maximum length is not QUESTION_TOO_LONG.
    val atMax = s.query(q("a" * 1000))
    assert(atMax.code != "QUESTION_TOO_LONG" && atMax.code != "EMPTY_QUESTION", atMax.raw)
    // Other question defects stay INVALID_REQUEST (leading whitespace here).
    val padded = s.query(ujson.write(ujson.Obj("question" -> " Who is Alice Archer?")))
    assertErrorShape(padded, 400, "INVALID_REQUEST")
  }

  h.test("the access log has one line per request with no key, body, header value or question") {
    s =>
      s.query(q(s"How many coauthors does $Sentinel have?"))
      s.query(q(RankingQuestion), key = Some("wrong-" + Sentinel))
      val lines = s.accessLines.asScala.toVector
      assertEquals(lines.size, 2)
      lines.foreach { l =>
        assert(l.startsWith("access method=POST route=\"POST /v1/query\""), l)
        assert(!l.contains(Sentinel) && !l.contains(s.keys.all) && !l.contains("Bearer"), l)
        assert(!l.contains("coauthors"), l)
      }
      assert(lines.head.contains("keyId=all-client"))
      assert(lines(1).contains("status=401") && lines(1).contains("keyId=-"))
  }

  test("handler-pool saturation is 429 SERVICE_SATURATED at once") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val slow: QueryRunner => QueryRunner = r =>
      (req, id, st) => {
        entered.countDown()
        release.await(30, TimeUnit.SECONDS)
        r.run(req, id, st)
      }
    val s = new Harness(
      extra = "scholarchain.services.http { handler-threads = 1, handler-queue = 0 }",
      wrap = slow
    )
    try {
      val first = Future(s.query(q(RankingQuestion)))
      assert(entered.await(30, TimeUnit.SECONDS))
      val second = s.get("/healthz", key = None)
      assertEquals(second.status, 429, second.raw)
      assertEquals(second.code, "SERVICE_SATURATED")
      assertEquals(second.header("Retry-After"), Some("1"))
      release.countDown()
      assertEquals(Await.result(first, 60.seconds).status, 200)
    } finally { release.countDown(); s.close() }
  }

  test("workflow-pool saturation is 429 SERVICE_SATURATED") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val slow: QueryRunner => QueryRunner = r =>
      (req, id, st) => {
        entered.countDown()
        release.await(30, TimeUnit.SECONDS)
        r.run(req, id, st)
      }
    val s = new Harness(extra = "scholarchain.services.query.workflow-threads = 1", wrap = slow)
    try {
      val first = Future(s.query(q(RankingQuestion)))
      assert(entered.await(30, TimeUnit.SECONDS))
      val second = s.query(q(RankingQuestion))
      assertEquals(second.status, 429, second.raw)
      assertEquals(second.code, "SERVICE_SATURATED")
      release.countDown()
      assertEquals(Await.result(first, 60.seconds).status, 200)
    } finally { release.countDown(); s.close() }
  }

  test("ApiServer.readAtMost stops at the limit") {
    val in = new java.io.ByteArrayInputStream(("y" * 100).getBytes(StandardCharsets.UTF_8))
    assertEquals(http.ApiServer.readAtMost(in, 10).length, 10)
  }
}
