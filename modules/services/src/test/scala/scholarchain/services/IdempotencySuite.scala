package scholarchain.services

import java.time.Instant
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger

import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

import munit.FunSuite
import scholarchain.core.ids.RunIdGenerator
import scholarchain.core.json.ApiHashes
import scholarchain.core.model.{ApiQueryRequest, ExecutionMode, JobState}
import scholarchain.services.TestSupport.*
import scholarchain.services.app.{ApiRecords, QueryRunner}
import scholarchain.services.http.ErrorCatalog
import scholarchain.storage.repo.IdempotencyPut

/** `Idempotency-Key` on `POST /v1/query` (README "Idempotent repeated request"; review Q6). */
class IdempotencySuite extends FunSuite {

  private given ExecutionContext = ExecutionContext.global

  private final class Counting {
    val calls = new AtomicInteger(0)
    val wrap: QueryRunner => QueryRunner = r =>
      (req, id, st) => { calls.incrementAndGet(); r.run(req, id, st) }
  }

  private def key(k: String) = Vector("Idempotency-Key" -> k)

  test("the same key and request replays the stored answer without running again") {
    val c = new Counting
    val s = new Harness(wrap = c.wrap)
    try {
      val first = s.query(q(RankingQuestion), headers = key("k-replay-1"))
      assertEquals(first.status, 200, first.raw)
      val second = s.query(q(RankingQuestion), headers = key("k-replay-1"))
      assertEquals(second.status, 200, second.raw)
      assertEquals(second.body("answer")("answerId"), first.body("answer")("answerId"))
      assertEquals(second.body("claims"), first.body("claims"))
      assertEquals(second.body("evidence"), first.body("evidence"))
      assertEquals(second.header("Idempotent-Replayed"), Some("true"))
      assertEquals(first.header("Idempotent-Replayed"), None)
      assertEquals(second.header("X-Trace-Id"), first.header("X-Trace-Id"))
      assertEquals(c.calls.get, 1)
      // Key order and whitespace do not change the request hash.
      val reordered = s"""{ "mode" : "synchronous", "question" : "$RankingQuestion" }"""
      assertEquals(s.query(reordered, headers = key("k-replay-1")).status, 200)
      assertEquals(c.calls.get, 1)
    } finally s.close()
  }

  test("the same key with a different request is 409 IDEMPOTENCY_CONFLICT") {
    val s = new Harness()
    try {
      assertEquals(s.query(q(RankingQuestion), headers = key("k-conflict")).status, 200)
      val other = s.query(q(UnknownPersonQuestion), headers = key("k-conflict"))
      assertEquals(other.status, 409, other.raw)
      assertEquals(other.code, "IDEMPOTENCY_CONFLICT")
      assert(!other.raw.contains("Zed Zulu"))
      val asAsync = s.query(q(RankingQuestion, "asynchronous"), headers = key("k-conflict"))
      assertEquals(asAsync.code, "IDEMPOTENCY_CONFLICT", "mode is part of the request hash")
    } finally s.close()
  }

  test("keys are scoped per API key: another caller's equal key is independent") {
    val c = new Counting
    val s = new Harness(wrap = c.wrap)
    try {
      assertEquals(s.query(q(RankingQuestion), Some(s.keys.all), key("shared")).status, 200)
      assertEquals(s.query(q(UnknownPersonQuestion), Some(s.keys.query), key("shared")).status, 200)
      assertEquals(c.calls.get, 2)
    } finally s.close()
  }

  test("an invalid Idempotency-Key is 400 and not echoed") {
    val s = new Harness()
    try {
      val spaced = s.query(q(RankingQuestion), headers = key("has space zqxj"))
      assertEquals(spaced.status, 400)
      assertEquals(spaced.code, "INVALID_IDEMPOTENCY_KEY")
      assert(!spaced.raw.contains("zqxj"))
      assertEquals(
        s.query(q(RankingQuestion), headers = key("k" * 256)).code,
        "INVALID_IDEMPOTENCY_KEY"
      )
    } finally s.close()
  }

  test("concurrent requests with one key: one runs, the other is 409 in progress, then replays") {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val calls = new AtomicInteger(0)
    val gated: QueryRunner => QueryRunner = r =>
      (req, id, st) => {
        calls.incrementAndGet()
        entered.countDown()
        release.await(30, TimeUnit.SECONDS)
        r.run(req, id, st)
      }
    val s = new Harness(wrap = gated)
    try {
      val first = Future(s.query(q(RankingQuestion), headers = key("k-concurrent")))
      assert(entered.await(30, TimeUnit.SECONDS))
      val second = s.query(q(RankingQuestion), headers = key("k-concurrent"))
      assertEquals(second.status, 409, second.raw)
      assertEquals(second.code, "IDEMPOTENCY_IN_PROGRESS")
      assertEquals(second.body("retryable").bool, true)
      assertEquals(second.header("Retry-After"), Some("1"))
      release.countDown()
      val done = Await.result(first, 60.seconds)
      assertEquals(done.status, 200)
      val third = s.query(q(RankingQuestion), headers = key("k-concurrent"))
      assertEquals(third.body("answer")("answerId"), done.body("answer")("answerId"))
      assertEquals(calls.get, 1)
    } finally { release.countDown(); s.close() }
  }

  test("many concurrent requests with one key run the workflow exactly once") {
    val c = new Counting
    val s = new Harness(wrap = c.wrap)
    try {
      val rs = Await.result(
        Future.sequence(
          (1 to 8).map(_ => Future(s.query(q(RankingQuestion), headers = key("k-many"))))
        ),
        120.seconds
      )
      assert(rs.forall(r => r.status == 200 || r.code == "IDEMPOTENCY_IN_PROGRESS"), rs.map(_.raw))
      assertEquals(rs.filter(_.status == 200).map(_.body("answer")("answerId")).distinct.size, 1)
      assertEquals(c.calls.get, 1)
    } finally s.close()
  }

  test("a failed synchronous outcome replays its typed error") {
    val c = new Counting
    val s = new Harness(wrap = c.wrap)
    try {
      val body = q(RankingQuestion, extraFields = ""","retrieval":{"vectorLimit":30}""")
      assertEquals(s.query(body, headers = key("k-failed")).status, 422)
      val again = s.query(body, headers = key("k-failed"))
      assertEquals(again.status, 422)
      assertEquals(again.code, "UNSUPPORTED_CONSTRAINT")
      assertEquals(again.header("Idempotent-Replayed"), Some("true"))
      assertEquals(c.calls.get, 1)
    } finally s.close()
  }

  test("SWO-2 MINOR-2: a replayed retryable failure says so and asks for a new Idempotency-Key") {
    val slow: QueryRunner => QueryRunner =
      r => (req, id, st) => { Thread.sleep(10000); r.run(req, id, st) }
    val s = new Harness(extra = "scholarchain.services.query.sync-timeout-ms = 100", wrap = slow)
    try {
      val first = s.query(q(RankingQuestion), headers = key("k-timeout"))
      assertEquals(first.status, 504, first.raw)
      assertEquals(first.code, "WORKFLOW_TIMEOUT")
      assertEquals(first.body("message").str, ErrorCatalog("WORKFLOW_TIMEOUT").message)
      val again = s.query(q(RankingQuestion), headers = key("k-timeout"))
      assertEquals(again.status, 504, again.raw)
      assertEquals(again.code, "WORKFLOW_TIMEOUT")
      assertEquals(again.body("retryable").bool, true)
      assertEquals(again.body("message").str, ErrorCatalog.ReplayedRetryableMessage)
      assertEquals(again.header("Idempotent-Replayed"), Some("true"))
      // A new key runs the request again (the runner is reached; it times out again here).
      assertEquals(
        s.query(q(RankingQuestion), headers = key("k-timeout-2")).body("message").str,
        ErrorCatalog("WORKFLOW_TIMEOUT").message
      )
    } finally s.close()
  }

  test("SWO-2 MINOR-2: replay text for each retryable code; non-retryable codes keep their text") {
    Vector("SERVICE_SATURATED", "SERVICE_UNAVAILABLE", "WORKFLOW_TIMEOUT", "DOWNSTREAM_FAILURE")
      .foreach { c =>
        val e = ErrorCatalog.replayed(c)
        assertEquals((e.code, e.status, e.retryable), (c, ErrorCatalog(c).status, true))
        assertEquals(e.message, ErrorCatalog.ReplayedRetryableMessage)
      }
    Vector("REQUEST_INTERRUPTED", "UNSUPPORTED_CONSTRAINT", "INTERNAL_ERROR").foreach { c =>
      assertEquals(ErrorCatalog.replayed(c), ErrorCatalog(c))
    }
    // A stored downstream failure replays with the replay text too.
    val s = new Harness(
      extra = "scholarchain.services.breaker.failure-threshold = 100",
      wrap = _ =>
        (_, _, _) =>
          Left(
            scholarchain.rag.runtime.QueryRequestError
              .Failed(scholarchain.rag.runtime.RuntimeError("AUDIT_NOT_PERSISTED", "x"))
          )
    )
    try {
      assertEquals(s.query(q(RankingQuestion), headers = key("k-502")).status, 502)
      val again = s.query(q(RankingQuestion), headers = key("k-502"))
      assertEquals((again.status, again.code), (502, "AUDIT_NOT_PERSISTED"))
      assertEquals(again.body("message").str, ErrorCatalog.ReplayedRetryableMessage)
    } finally s.close()
  }

  test("Q6: a synchronous record stuck in progress replays 409 until stale, then 500 once") {
    val clock = new ManualClock(Instant.parse("2026-11-26T12:00:00Z"))
    val s = new Harness(clock = Some(clock))
    try {
      val k = "k-stuck"
      val sha = ApiHashes.idempotencyKeySha256("all-client", k).toOption.get
      val runId = RunIdGenerator.seeded(7L).nextRunId()
      val req = ApiQueryRequest.of(RankingQuestion)
      val rec = ApiRecords
        .idempotency(sha, req, runId, s.backing.graphRunId, ApiRecords.stamp(clock.now()))
        .toOption
        .get
      // A crash after the record was written: in progress, no outcome.
      assert(
        s.backing.stores.idempotency
          .put(rec, clock.now())
          .toOption
          .get
          .value
          .isInstanceOf[IdempotencyPut.Created]
      )
      val fresh = s.query(q(RankingQuestion), headers = key(k))
      assertEquals(fresh.code, "IDEMPOTENCY_IN_PROGRESS")
      clock.advanceMillis(s.config.query.inProgressStaleMillis + 1L)
      val stale = s.query(q(RankingQuestion), headers = key(k))
      assertEquals(stale.status, 500, stale.raw)
      assertEquals(stale.code, "REQUEST_INTERRUPTED")
      assertEquals(stale.body("retryable").bool, true)
      assertEquals(stale.body("traceId").str, runId)
      val stored = s.backing.stores.idempotency.get(sha, clock.now()).toOption.flatten.get
      assertEquals(stored.httpStatus, Some(500))
      assertEquals(stored.errorCode, Some("REQUEST_INTERRUPTED"))
      assertEquals(s.query(q(RankingQuestion), headers = key(k)).code, "REQUEST_INTERRUPTED")
      // A new key runs the request.
      assertEquals(s.query(q(RankingQuestion), headers = key("k-new")).status, 200)
    } finally s.close()
  }

  test("asynchronous replay returns the same job; a missing job is re-created on replay") {
    val s = new Harness()
    try {
      val first = s.query(q(RankingQuestion, "asynchronous"), headers = key("k-async"))
      assertEquals(first.status, 202, first.raw)
      val again = s.query(q(RankingQuestion, "asynchronous"), headers = key("k-async"))
      assertEquals(again.status, 202)
      assertEquals(again.body("jobId"), first.body("jobId"))
      assertEquals(again.header("Idempotent-Replayed"), Some("true"))

      // STORAGE.md 18.2 "Across repositories": a crash after the idempotency record and before
      // the job. The replay creates the job.
      val k = "k-orphan"
      val sha = ApiHashes.idempotencyKeySha256("all-client", k).toOption.get
      val runId = RunIdGenerator.seeded(11L).nextRunId()
      val req = ApiQueryRequest.of(RankingQuestion).copy(mode = ExecutionMode.Asynchronous)
      val rec = ApiRecords
        .idempotency(sha, req, runId, s.backing.graphRunId, ApiRecords.stamp(Instant.now()))
        .toOption
        .get
      s.backing.stores.idempotency.put(rec, Instant.now())
      assertEquals(s.backing.stores.jobs.get(runId), Right(None))
      val repaired = s.query(q(RankingQuestion, "asynchronous"), headers = key(k))
      assertEquals(repaired.status, 202, repaired.raw)
      assertEquals(repaired.body("jobId").str, runId)
      val job = s.backing.stores.jobs.get(runId).toOption.flatten.get
      assertEquals(job.state, JobState.Queued)
      assertEquals(job.createdAt, rec.createdAt)
    } finally s.close()
  }
}
