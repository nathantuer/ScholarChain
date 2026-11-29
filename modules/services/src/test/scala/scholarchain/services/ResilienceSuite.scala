package scholarchain.services

import java.time.Instant
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}

import munit.FunSuite
import scholarchain.rag.runtime.{QueryRequestError, RuntimeError}
import scholarchain.services.TestSupport.*
import scholarchain.services.app.QueryRunner
import scholarchain.services.resilience.*
import scholarchain.storage.ports.StoreError
import scholarchain.storage.testkit.{FakeKeyValueTable, InjectedFailure}

/**
 * Timeouts, downstream failures, bounded retries, the circuit breaker (README "Required tests").
 */
class ResilienceSuite extends FunSuite {

  private def failingWith(code: String): QueryRunner => QueryRunner = _ =>
    (_, _, _) => Left(QueryRequestError.Failed(RuntimeError(code, s"zqxj runtime text for $code")))

  test("a synchronous workflow past its deadline is 504 WORKFLOW_TIMEOUT") {
    val slow: QueryRunner => QueryRunner =
      r => (req, id, st) => { Thread.sleep(10000); r.run(req, id, st) }
    val s = new Harness(extra = "scholarchain.services.query.sync-timeout-ms = 100", wrap = slow)
    try {
      val started = System.nanoTime()
      val r = s.query(q(RankingQuestion))
      assert((System.nanoTime() - started) / 1000000L < 5000L)
      assertEquals(r.status, 504, r.raw)
      assertEquals(r.code, "WORKFLOW_TIMEOUT")
      assertEquals(r.body("retryable").bool, true)
      assertEquals(r.body("traceId").str, r.header("X-Trace-Id").get)
    } finally s.close()
  }

  test("downstream failures: 502 with the typed code, 503 throttled, 504 timeout; never the text") {
    val cases = Vector(
      "AUDIT_NOT_PERSISTED" -> (502, "AUDIT_NOT_PERSISTED"),
      "BUNDLE_NOT_PERSISTED" -> (502, "BUNDLE_NOT_PERSISTED"),
      "THROTTLED" -> (503, "DOWNSTREAM_THROTTLED"),
      "API_CALL_TIMEOUT" -> (504, "DOWNSTREAM_TIMEOUT"),
      "SOME_STORE_CODE" -> (502, "DOWNSTREAM_FAILURE"),
      "CLAIM_INVALID" -> (500, "CLAIM_INVALID"),
      "TRACE_INVALID" -> (500, "TRACE_INVALID"),
      "ANSWER_INVALID" -> (500, "ANSWER_INVALID")
    )
    cases.foreach { case (runtimeCode, (status, code)) =>
      val s = new Harness(
        extra = "scholarchain.services.breaker.failure-threshold = 100",
        wrap = failingWith(runtimeCode)
      )
      try {
        val r = s.query(q(RankingQuestion))
        assertEquals(r.status, status, s"$runtimeCode: ${r.raw}")
        assertEquals(r.code, code)
        assert(!r.raw.contains("zqxj"), r.raw)
      } finally s.close()
    }
  }

  test("an unexpected exception in the runtime is 500 INTERNAL_ERROR with a trace ID") {
    val throwing: QueryRunner => QueryRunner =
      _ => (_, _, _) => throw new IllegalStateException("zqxj internal detail")
    val s = new Harness(wrap = throwing)
    try {
      val r = s.query(q(RankingQuestion))
      assertEquals(r.status, 500, r.raw)
      assertEquals(r.code, "INTERNAL_ERROR")
      assertEquals(r.body("traceId").str, r.header("X-Trace-Id").get)
      assert(!r.raw.contains("zqxj"))
      val id = s.query(q(RankingQuestion, "asynchronous")).body("jobId").str
      assertEquals(s.app.worker("worker-a").step().map(_._2), Some(app.Processed.Failed))
      val result = s.get(s"/v1/jobs/$id/result")
      assertEquals(result.status, 500)
      assertEquals(result.code, "INTERNAL_ERROR")
      assert(!result.raw.contains("zqxj"))
    } finally s.close()
  }

  test("the circuit breaker opens after consecutive failures (503), then a trial closes it") {
    val clock = new ManualClock(Instant.parse("2026-11-26T12:00:00Z"))
    val failing = new AtomicBoolean(true)
    val calls = new AtomicInteger(0)
    val toggled: QueryRunner => QueryRunner = r =>
      (req, id, st) => {
        calls.incrementAndGet()
        if (failing.get)
          Left(QueryRequestError.Failed(RuntimeError("ANSWER_NOT_PERSISTED", "x")))
        else r.run(req, id, st)
      }
    val s = new Harness(
      extra = "scholarchain.services.breaker { failure-threshold = 2, open-ms = 1000 }",
      wrap = toggled,
      clock = Some(clock)
    )
    try {
      assertEquals(s.query(q(RankingQuestion)).status, 502)
      assertEquals(s.query(q(RankingQuestion)).status, 502)
      val open = s.query(q(RankingQuestion))
      assertEquals(open.status, 503, open.raw)
      assertEquals(open.code, "SERVICE_UNAVAILABLE")
      assertEquals(open.header("Retry-After"), Some("1"))
      assertEquals(calls.get, 2, "an open breaker does not call the runtime")
      assertEquals(s.get("/readyz", key = None).status, 503)
      assertEquals(s.get("/healthz", key = None).status, 200)
      // A 422 or an abstention is not a downstream failure and never opens the breaker.
      clock.advanceMillis(1001L)
      failing.set(false)
      assertEquals(s.query(q(RankingQuestion)).status, 200)
      assertEquals(s.get("/readyz", key = None).status, 200)
      assertEquals(
        s.query(q(RankingQuestion, extraFields = ""","retrieval":{"vectorLimit":3}""")).status,
        422
      )
      assertEquals(
        s.query(q(RankingQuestion, extraFields = ""","retrieval":{"vectorLimit":3}""")).status,
        422
      )
      assertEquals(s.get("/readyz", key = None).status, 200)
    } finally s.close()
  }

  test("SWO-2 MINOR-1: readyNow is side-effect free and true once the open window has elapsed") {
    val clock = new ManualClock(Instant.parse("2026-11-26T12:00:00Z"))
    val b = new CircuitBreaker(1, 1000L, () => clock.now())
    assert(b.readyNow)
    b.recordFailure()
    assert(!b.readyNow && !b.isClosed)
    clock.advanceMillis(999L)
    assert(!b.readyNow)
    clock.advanceMillis(1L)
    // Half open: ready, but the probe neither closes it nor consumes the single trial.
    (1 to 5).foreach(_ => assert(b.readyNow))
    assert(!b.isClosed)
    assert(b.allow(), "the trial is still available after readiness probes")
    assert(!b.allow(), "one trial at a time")
    assert(b.readyNow)
    b.recordFailure()
    assert(!b.readyNow, "a failed trial opens it again")
    clock.advanceMillis(1000L)
    assert(b.allow())
    b.recordSuccess()
    assert(b.readyNow && b.isClosed)
  }

  test("SWO-2 MINOR-1: /readyz recovers after the open window without any traffic") {
    val clock = new ManualClock(Instant.parse("2026-11-26T12:00:00Z"))
    val s = new Harness(
      extra = "scholarchain.services.breaker { failure-threshold = 1, open-ms = 1000 }",
      wrap = failingWith("ANSWER_NOT_PERSISTED"),
      clock = Some(clock)
    )
    try {
      assertEquals(s.query(q(RankingQuestion)).status, 502)
      assertEquals(s.get("/readyz", key = None).status, 503)
      clock.advanceMillis(1000L)
      (1 to 3).foreach(_ => assertEquals(s.get("/readyz", key = None).status, 200))
      assert(!s.app.breaker.isClosed, "readiness probes do not close the breaker")
      // The trial was not consumed by the probes: the next query reaches the runtime.
      assertEquals(s.query(q(RankingQuestion)).status, 502)
      assertEquals(s.get("/readyz", key = None).status, 503)
    } finally s.close()
  }

  test("store failures on the Jobs API: bounded retries of retryable errors, then 503 or 502") {
    val s = new Harness()
    try {
      val id = "run1:00000000-0000-4000-8000-0000000000bb"
      val inj = s.fixture.sessionTable.injector
      val throttled = InjectedFailure(StoreError.throttled())
      // Storage retries 5 attempts per call; the services retry once more (store.retries = 1).
      inj.inject(FakeKeyValueTable.Ops.Get, Vector.fill(10)(throttled)*)
      val before = inj.calls(FakeKeyValueTable.Ops.Get)
      val r = s.get(s"/v1/jobs/$id")
      assertEquals(r.status, 503, r.raw)
      assertEquals(r.code, "DOWNSTREAM_THROTTLED")
      assertEquals(inj.calls(FakeKeyValueTable.Ops.Get) - before, 10)
      // A non-retryable store error is not retried by the services.
      inj.inject(FakeKeyValueTable.Ops.Get, InjectedFailure(StoreError.validation("BAD", "zqxj")))
      val before2 = inj.calls(FakeKeyValueTable.Ops.Get)
      val r2 = s.get(s"/v1/jobs/$id")
      assertEquals(r2.status, 502)
      assertEquals(r2.code, "DOWNSTREAM_FAILURE")
      assert(!r2.raw.contains("zqxj"))
      assertEquals(inj.calls(FakeKeyValueTable.Ops.Get) - before2, 1)
      // Recovered store: 404 for the unknown job.
      assertEquals(s.get(s"/v1/jobs/$id").status, 404)
    } finally s.close()
  }

  test("an idempotency store failure is a typed downstream error, and nothing runs") {
    val calls = new AtomicInteger(0)
    val counting: QueryRunner => QueryRunner =
      r => (req, id, st) => { calls.incrementAndGet(); r.run(req, id, st) }
    val s = new Harness(wrap = counting)
    try {
      val inj = s.fixture.sessionTable.injector
      inj.inject(FakeKeyValueTable.Ops.Put, InjectedFailure(StoreError.validation("DENIED", "x")))
      val r = s.query(q(RankingQuestion), headers = Vector("Idempotency-Key" -> "k-store"))
      assertEquals(r.status, 502, r.raw)
      assertEquals(r.code, "DOWNSTREAM_FAILURE")
      assertEquals(calls.get, 0)
    } finally s.close()
  }

  test("StoreCalls: retries only retryable errors, bounded; deadline and saturation are typed") {
    val pool = new BoundedExecutor("t", 2)
    try {
      val calls = new AtomicInteger(0)
      val sc = new StoreCalls(pool, 1000L, 2, 0L, _ => ())
      assertEquals(
        sc.call { calls.incrementAndGet(); Left(StoreError.serverError()) },
        Left(StoreFailure.Store(StoreError.serverError()))
      )
      assertEquals(calls.get, 3)
      calls.set(0)
      assert(sc.call { calls.incrementAndGet(); Left(StoreError.missing("X", "y")) }.isLeft)
      assertEquals(calls.get, 1)
      calls.set(0)
      assertEquals(sc.call { calls.incrementAndGet(); Right(7) }, Right(7))
      val slow = new StoreCalls(pool, 50L, 0, 0L, _ => ())
      assertEquals(slow.call { Thread.sleep(5000); Right(1) }, Left(StoreFailure.Timeout))
      assertEquals(
        sc.call[Int](throw new IllegalStateException("boom")),
        Left(StoreFailure.Crashed)
      )
    } finally pool.shutdown()
  }

  test("BoundedExecutor refuses at once when every thread is busy") {
    val pool = new BoundedExecutor("t", 1)
    try {
      val gate = new java.util.concurrent.CountDownLatch(1)
      val t = new Thread(() => { pool.run(10000L)(gate.await()); () })
      t.start()
      Thread.sleep(100)
      assertEquals(pool.run(1000L)(1), Bounded.Saturated)
      gate.countDown()
      t.join(5000)
      assertEquals(pool.run(1000L)(2), Bounded.Done(2))
    } finally pool.shutdown()
  }

  test("CircuitBreaker: threshold, open interval, a single half-open trial") {
    val clock = new ManualClock(Instant.parse("2026-11-26T12:00:00Z"))
    val b = new CircuitBreaker(2, 1000L, () => clock.now())
    assert(b.allow()); b.recordFailure()
    assert(b.isClosed)
    assert(b.allow()); b.recordFailure()
    assert(!b.isClosed)
    assert(!b.allow())
    clock.advanceMillis(1000L)
    assert(b.allow(), "trial admitted")
    assert(!b.allow(), "only one trial at a time")
    b.recordFailure()
    assert(!b.allow(), "a failed trial opens it again")
    clock.advanceMillis(1000L)
    assert(b.allow())
    b.recordSuccess()
    assert(b.isClosed && b.allow())
    // A success between failures resets the count.
    b.recordFailure(); b.recordSuccess(); b.recordFailure()
    assert(b.isClosed)
  }

  test("RateLimiter: burst, then refill over time, per key") {
    val clock = new ManualClock(Instant.parse("2026-11-26T12:00:00Z"))
    val l = new RateLimiter(2.0, 2, () => clock.now())
    assert(l.tryAcquire("a") && l.tryAcquire("a"))
    assert(!l.tryAcquire("a"))
    assert(l.tryAcquire("b"))
    clock.advanceMillis(500L)
    assert(l.tryAcquire("a"))
    assert(!l.tryAcquire("a"))
  }
}
