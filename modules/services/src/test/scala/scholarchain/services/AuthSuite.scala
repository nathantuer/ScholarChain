package scholarchain.services

import java.nio.charset.StandardCharsets

import munit.FunSuite
import scholarchain.services.TestSupport.*
import scholarchain.services.auth.{ApiKeyEntry, ApiKeys, Scope}

/** Authentication and authorization (D10-D2): scoped static keys, hashes only, constant time. */
class AuthSuite extends FunSuite {

  private val h = FunFixture[Harness](_ => new Harness(), _.close())

  private def assertAuthError(r: Res, status: Int, code: String): Unit = {
    assertEquals(r.status, status, r.raw)
    assertEquals(r.code, code)
    assertEquals(r.body("traceId").str, r.header("X-Trace-Id").get)
  }

  h.test("a missing key is 401 AUTH_REQUIRED with a Bearer challenge") { s =>
    val r = s.query(q(RankingQuestion), key = None)
    assertAuthError(r, 401, "AUTH_REQUIRED")
    assertEquals(r.header("WWW-Authenticate"), Some("Bearer realm=\"scholarchain\""))
    assertAuthError(
      s.get("/v1/jobs/run1:00000000-0000-4000-8000-000000000001", key = None),
      401,
      "AUTH_REQUIRED"
    )
  }

  h.test("an invalid or malformed key is 401 AUTH_INVALID and the key is never echoed") { s =>
    val wrong = freshKey()
    val r = s.query(q(RankingQuestion), key = Some(wrong))
    assertAuthError(r, 401, "AUTH_INVALID")
    assert(!r.raw.contains(wrong))
    val basic = s.send(
      "POST",
      "/v1/query",
      Some(q(RankingQuestion)),
      key = None,
      headers = Vector("Authorization" -> s"Basic $wrong")
    )
    assertAuthError(basic, 401, "AUTH_INVALID")
    // The hash of a configured key is not itself a key.
    val hashAsKey = s.query(q(RankingQuestion), key = Some(ApiKeys.sha256Hex(s.keys.query)))
    assertAuthError(hashAsKey, 401, "AUTH_INVALID")
  }

  h.test("a valid key without the route's scope is 403 FORBIDDEN") { s =>
    assertAuthError(s.query(q(RankingQuestion), key = Some(s.keys.read)), 403, "FORBIDDEN")
    assertAuthError(s.query(q(RankingQuestion), key = Some(s.keys.audit)), 403, "FORBIDDEN")
    val job = "/v1/jobs/run1:00000000-0000-4000-8000-000000000001"
    assertAuthError(s.get(job, key = Some(s.keys.audit)), 403, "FORBIDDEN")
    // query and read keys may read jobs (unknown job: 404, after authorization).
    assertEquals(s.get(job, key = Some(s.keys.read)).status, 404)
    assertEquals(s.get(job, key = Some(s.keys.query)).status, 404)
    assertEquals(s.query(q(UnknownPersonQuestion), key = Some(s.keys.query)).status, 200)
  }

  test("the per-key rate limit is 429 RATE_LIMITED with Retry-After") {
    val s = new Harness(extra =
      "scholarchain.services.rate-limit { requests-per-second = 0.001, burst = 2 }"
    )
    try {
      val job = "/v1/jobs/run1:00000000-0000-4000-8000-000000000001"
      assertEquals(s.get(job, key = Some(s.keys.read)).status, 404)
      assertEquals(s.get(job, key = Some(s.keys.read)).status, 404)
      val limited = s.get(job, key = Some(s.keys.read))
      assertAuthError(limited, 429, "RATE_LIMITED")
      assertEquals(limited.header("Retry-After"), Some("1"))
      assertEquals(s.get(job, key = Some(s.keys.query)).status, 404, "the limit is per key")
      assertEquals(s.get("/healthz", key = None).status, 200, "ops endpoints are not limited")
    } finally s.close()
  }

  test("constant-time comparison helper: equal and unequal inputs, any length") {
    val a = "a" * 64
    assert(
      ApiKeys.constantTimeEquals(
        a.getBytes(StandardCharsets.US_ASCII),
        a.getBytes(StandardCharsets.US_ASCII)
      )
    )
    assert(!ApiKeys.constantTimeEquals(a.getBytes, ("a" * 63 + "b").getBytes))
    assert(!ApiKeys.constantTimeEquals(a.getBytes, ("b" + "a" * 63).getBytes))
    assert(!ApiKeys.constantTimeEquals(a.getBytes, ("a" * 63).getBytes))
    assert(!ApiKeys.constantTimeEquals(a.getBytes, Array.emptyByteArray))
  }

  test("authentication checks every entry and matches by hash only") {
    val k1 = freshKey()
    val k2 = freshKey()
    val keys = new ApiKeys(
      Vector(
        ApiKeyEntry("first", ApiKeys.sha256Hex(k1), Set(Scope.Read)),
        ApiKeyEntry("second", ApiKeys.sha256Hex(k2), Set(Scope.Query, Scope.Audit))
      )
    )
    assertEquals(keys.authenticate(Some(s"Bearer $k1")).map(_.keyId), Right("first"))
    assertEquals(
      keys.authenticate(Some(s"bearer $k2")).map(_.scopes),
      Right(Set(Scope.Query, Scope.Audit))
    )
    assertEquals(keys.authenticate(Some(s"Bearer $k1 ")).left.map(_.code), Left("AUTH_INVALID"))
    assertEquals(keys.authenticate(Some("Bearer ")).left.map(_.code), Left("AUTH_INVALID"))
    assertEquals(
      keys.authenticate(Some("Bearer " + "x" * 600)).left.map(_.code),
      Left("AUTH_INVALID")
    )
    assertEquals(keys.authenticate(None).left.map(_.code), Left("AUTH_REQUIRED"))
    assertEquals(ApiKeys.bearerToken(s"Bearer $k1"), Some(k1))
    assertEquals(ApiKeys.bearerToken("Bearer aé"), None)
  }

  test("key entries: hashes only, known scopes, distinct ids") {
    val sha = ApiKeys.sha256Hex(freshKey())
    assert(ApiKeyEntry.validated("svc-1", sha, Vector("query")).isRight)
    assert(ApiKeyEntry.validated("svc-1", "not-a-hash", Vector("query")).isLeft)
    assert(ApiKeyEntry.validated("svc-1", sha.toUpperCase, Vector("query")).isLeft)
    assert(ApiKeyEntry.validated("svc-1", sha, Vector("admin")).isLeft)
    assert(ApiKeyEntry.validated("svc-1", sha, Vector.empty).isLeft)
    assert(ApiKeyEntry.validated("Has Space", sha, Vector("read")).isLeft)
    ApiKeyEntry.validated("svc-1", "zz" * 32, Vector("read")).left.foreach { m =>
      assert(!m.contains("zz" * 32), "a reason never repeats the configured value")
    }
    intercept[IllegalArgumentException] {
      new ApiKeys(
        Vector(ApiKeyEntry("x", sha, Set(Scope.Read)), ApiKeyEntry("x", sha, Set(Scope.Read)))
      )
    }
  }
}
