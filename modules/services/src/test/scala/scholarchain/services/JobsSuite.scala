package scholarchain.services

import java.time.Instant
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger

import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

import munit.FunSuite
import scholarchain.core.model.{JobRecord, JobStages, JobState}
import scholarchain.rag.runtime.{QueryRequestError, RuntimeError, Stages}
import scholarchain.services.TestSupport.*
import scholarchain.services.app.{Processed, QueryRunner, Rendering}
import scholarchain.storage.repo.JobWrite

/** Asynchronous queries: the Jobs API and the worker (D10-D4; README "Asynchronous query path"). */
class JobsSuite extends FunSuite {

  private given ExecutionContext = ExecutionContext.global

  private def submit(s: Harness, body: String = q(RankingQuestion, "asynchronous")): String = {
    val r = s.query(body)
    assertEquals(r.status, 202, r.raw)
    assertEquals(r.body("mode").str, "asynchronous")
    assertEquals(r.body("status").str, "QUEUED")
    val id = r.body("jobId").str
    assertEquals(r.body("statusUrl").str, s"/v1/jobs/$id")
    assertEquals(r.header("Location"), Some(s"/v1/jobs/$id"))
    assertEquals(r.header("X-Trace-Id"), Some(id), "the job ID is the request run ID (D10-D3)")
    id
  }

  private def stored(s: Harness, id: String): JobRecord =
    s.backing.stores.jobs.get(id).toOption.flatten.get

  test("202, QUEUED, RUNNING with a stage, SUCCEEDED, then the evidence-backed result") {
    val atMetrics = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val gated: QueryRunner => QueryRunner = r =>
      (req, id, st) =>
        r.run(
          req,
          id,
          stage => {
            st(stage)
            if (stage == Stages.Metrics) {
              atMetrics.countDown()
              release.await(30, TimeUnit.SECONDS)
            }
          }
        )
    val s = new Harness(wrap = gated)
    try {
      val id = submit(s)
      val queued = s.get(s"/v1/jobs/$id")
      assertEquals(queued.status, 200)
      assertEquals(queued.body("state").str, "QUEUED")
      assertEquals(queued.body("stage"), ujson.Null)
      assertEquals(queued.body("attempts").num, 0.0)
      assertEquals(queued.body("resultUrl"), ujson.Null)
      assertEquals(queued.body("error"), ujson.Null)
      assert(queued.body("queryId").str.startsWith("qp1:"))
      assertEquals(s.get(s"/v1/jobs/$id/result").code, "JOB_NOT_FINISHED")

      val worker = s.app.worker("worker-a")
      val step = Future(worker.step())
      assert(atMetrics.await(30, TimeUnit.SECONDS))
      var running = s.get(s"/v1/jobs/$id")
      val deadline = System.nanoTime() + 20000000000L
      while (
        running.body("stage").strOpt != Some("METRIC_RETRIEVAL") && System.nanoTime() < deadline
      ) {
        Thread.sleep(10)
        running = s.get(s"/v1/jobs/$id")
      }
      assertEquals(running.body("state").str, "RUNNING")
      assertEquals(running.body("stage").str, "METRIC_RETRIEVAL")
      assertEquals(running.body("attempts").num, 1.0)
      val notYet = s.get(s"/v1/jobs/$id/result")
      assertEquals(notYet.status, 409)
      assertEquals(notYet.code, "JOB_NOT_FINISHED")
      assertEquals(notYet.body("retryable").bool, true)
      release.countDown()
      assertEquals(Await.result(step, 60.seconds), Some(id -> Processed.Succeeded))

      val done = s.get(s"/v1/jobs/$id")
      assertEquals(done.body("state").str, "SUCCEEDED")
      assertEquals(done.body("resultUrl").str, s"/v1/jobs/$id/result")
      val result = s.get(s"/v1/jobs/$id/result")
      assertEquals(result.status, 200, result.raw)
      assertEquals(result.body("mode").str, "asynchronous")
      assertEquals(result.body("jobId").str, id)
      assertEquals(result.body("queryId"), done.body("queryId"))
      assertEquals(result.body("answer")("verificationStatus").str, "VERIFIED")
      assert(result.body("claims").arr.forall(_("evidenceIds").arr.nonEmpty))
      assert(result.body("evidence").arr.nonEmpty)
      assertEquals(Some(result.body("answer")("answerId").str), stored(s, id).answerId)
    } finally { release.countDown(); s.close() }
  }

  test("a rejected constraint fails the job; the result is the typed 422 with its fields") {
    val s = new Harness()
    try {
      val id = submit(
        s,
        q(RankingQuestion, "asynchronous", ""","retrieval":{"vectorLimit":30}""")
      )
      assertEquals(s.app.worker("worker-a").step(), Some(id -> Processed.Failed))
      val job = s.get(s"/v1/jobs/$id")
      assertEquals(job.body("state").str, "FAILED")
      assertEquals(job.body("error")("code").str, "UNSUPPORTED_CONSTRAINT")
      assertEquals(job.body("error")("retryable").bool, false)
      val result = s.get(s"/v1/jobs/$id/result")
      assertEquals(result.status, 422, result.raw)
      assertEquals(result.code, "UNSUPPORTED_CONSTRAINT")
      assertEquals(
        result.body("fields").arr.map(_("field").str).toVector,
        Vector("retrieval.vectorLimit")
      )
      assertEquals(result.body("traceId").str, id)
    } finally s.close()
  }

  test("unknown and malformed job IDs: 404 and 400, never echoed") {
    val s = new Harness()
    try {
      val unknown = "run1:00000000-0000-4000-8000-0000000000aa"
      assertEquals(s.get(s"/v1/jobs/$unknown").code, "JOB_NOT_FOUND")
      assertEquals(s.get(s"/v1/jobs/$unknown").status, 404)
      assertEquals(s.get(s"/v1/jobs/$unknown/result").status, 404)
      val bad = s.get("/v1/jobs/zqxj-not-a-job")
      assertEquals(bad.status, 400)
      assertEquals(bad.code, "INVALID_JOB_ID")
      assert(!bad.raw.contains("zqxj"))
    } finally s.close()
  }

  test("lease-expiry recovery: a job abandoned by a crashed worker is run by another") {
    val clock = new ManualClock(Instant.now())
    val s = new Harness(clock = Some(clock))
    try {
      val id = submit(s)
      val jobs = s.backing.stores.jobs
      // A worker claims the job and dies without writing anything more.
      jobs.claim(stored(s, id), "crashed-worker", clock.now()) match {
        case Right(JobWrite.Applied(j, _)) => assertEquals(j.state, JobState.Running)
        case other => fail(s"claim: $other")
      }
      val worker = s.app.worker("worker-b")
      assertEquals(worker.step(), None, "a live lease is not taken over")
      assertEquals(stored(s, id).leaseOwner, Some("crashed-worker"))
      clock.advanceMillis(s.config.jobs.leaseMillis + 1L)
      assertEquals(worker.step(), Some(id -> Processed.Succeeded))
      val job = stored(s, id)
      assertEquals(job.state, JobState.Succeeded)
      assertEquals(job.attempts, 2)
      assertEquals(s.get(s"/v1/jobs/$id/result").status, 200)
    } finally s.close()
  }

  test("two workers and one job: exactly one runs it") {
    val calls = new AtomicInteger(0)
    val counting: QueryRunner => QueryRunner =
      r => (req, id, st) => { calls.incrementAndGet(); Thread.sleep(50); r.run(req, id, st) }
    val s = new Harness(wrap = counting)
    try {
      val id = submit(s)
      val a = s.app.worker("worker-a")
      val b = s.app.worker("worker-b")
      val start = new CountDownLatch(1)
      val fa = Future { start.await(); a.step() }
      val fb = Future { start.await(); b.step() }
      start.countDown()
      val outcomes = Vector(Await.result(fa, 60.seconds), Await.result(fb, 60.seconds)).flatten
      assertEquals(outcomes, Vector(id -> Processed.Succeeded))
      assertEquals(calls.get, 1)
      assertEquals(stored(s, id).attempts, 1)
      assertEquals(a.step(), None)
      assertEquals(b.step(), None)
    } finally s.close()
  }

  test("a retryable failure is released to lease recovery, and fails at the last attempt") {
    val clock = new ManualClock(Instant.now())
    val failing: QueryRunner => QueryRunner = _ =>
      (_, _, _) =>
        Left(QueryRequestError.Failed(RuntimeError("BUNDLE_NOT_PERSISTED", "zqxj store text")))
    val s = new Harness(wrap = failing, clock = Some(clock))
    try {
      val id = submit(s)
      val w = s.app.worker("worker-a")
      assertEquals(w.step(), Some(id -> Processed.Released))
      assertEquals(stored(s, id).state, JobState.Running)
      clock.advanceMillis(s.config.jobs.leaseMillis + 1L)
      assertEquals(w.step(), Some(id -> Processed.Released))
      clock.advanceMillis(s.config.jobs.leaseMillis + 1L)
      assertEquals(w.step(), Some(id -> Processed.Failed))
      val job = stored(s, id)
      assertEquals(job.attempts, JobRecord.MaxAttempts)
      assertEquals(job.error.map(_.code), Some("BUNDLE_NOT_PERSISTED"))
      val status = s.get(s"/v1/jobs/$id")
      assertEquals(status.body("error")("code").str, "BUNDLE_NOT_PERSISTED")
      assert(!status.raw.contains("zqxj"))
      val result = s.get(s"/v1/jobs/$id/result")
      assertEquals(result.status, 502)
      assert(!result.raw.contains("zqxj"))
    } finally s.close()
  }

  test("a job whose leases all expire fails ATTEMPTS_EXHAUSTED (bounded attempts)") {
    val clock = new ManualClock(Instant.now())
    val s = new Harness(clock = Some(clock))
    try {
      val id = submit(s)
      val jobs = s.backing.stores.jobs
      (1 to JobRecord.MaxAttempts).foreach { n =>
        jobs.claim(stored(s, id), s"crashed-$n", clock.now())
        clock.advanceMillis(s.config.jobs.leaseMillis + 1L)
        jobs.recover(stored(s, id), clock.now())
      }
      val job = stored(s, id)
      assertEquals(job.state, JobState.Failed)
      assertEquals(job.error.map(_.code), Some(JobRecord.AttemptsExhaustedCode))
      val result = s.get(s"/v1/jobs/$id/result")
      assertEquals(result.status, 500)
      assertEquals(result.code, "ATTEMPTS_EXHAUSTED")
      assertEquals(s.app.worker("worker-a").step(), None)
    } finally s.close()
  }

  test("a job that overruns its deadline is interrupted and released (WORKFLOW_TIMEOUT)") {
    val slow: QueryRunner => QueryRunner =
      r => (req, id, st) => { Thread.sleep(10000); r.run(req, id, st) }
    val s = new Harness(extra = "scholarchain.services.worker.job-timeout-ms = 100", wrap = slow)
    try {
      val id = submit(s)
      val started = System.nanoTime()
      assertEquals(s.app.worker("worker-a").step(), Some(id -> Processed.Released))
      assert((System.nanoTime() - started) / 1000000L < 5000L)
      assert(s.logs.toArray.exists(_.toString.contains("code=WORKFLOW_TIMEOUT")))
    } finally s.close()
  }

  test("the worker loop sleeps when idle and stops on request (no unbounded polling)") {
    val s = new Harness()
    try {
      val w = s.app.worker("worker-loop")
      val t = new Thread(() => w.run())
      t.start()
      val id = submit(s)
      val deadline = System.nanoTime() + 30000000000L
      while (stored(s, id).state != JobState.Succeeded && System.nanoTime() < deadline)
        Thread.sleep(10)
      assertEquals(stored(s, id).state, JobState.Succeeded)
      w.stop()
      t.join(5000)
      assert(!t.isAlive)
    } finally s.close()
  }

  test("every job stage has a README stage name (CLAIM_VERIFICATION for verification)") {
    assertEquals(JobStages.All, Stages.All)
    assertEquals(Rendering.StageNames.keySet, JobStages.All.toSet)
    assertEquals(Rendering.StageNames("verification"), "CLAIM_VERIFICATION")
    assertEquals(Rendering.StageNames.values.toSet.size, JobStages.All.size)
  }
}
