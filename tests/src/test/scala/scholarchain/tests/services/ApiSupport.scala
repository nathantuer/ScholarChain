package scholarchain.tests.services

import java.util.concurrent.{CountDownLatch, TimeUnit}

import munit.Assertions.*
import scholarchain.rag.runtime.{QueryRequestError, RuntimeError}
import scholarchain.services.app.QueryRunner
import scholarchain.tests.services.ApiHarness.Res

/** Shared helpers of the T10-2 API suites. */
object ApiSupport {

  /** A runner that answers questions containing a marker with a scripted behaviour. */
  def scripted(rules: (String, () => Unit)*)(inner: QueryRunner): QueryRunner =
    (request, runId, onStage) => {
      rules.find((m, _) => request.question.contains(m)).foreach(_._2())
      inner.run(request, runId, onStage)
    }

  /** A runner whose questions containing `marker` fail with `error`. */
  def failing(marker: String, error: RuntimeError)(inner: QueryRunner): QueryRunner =
    (request, runId, onStage) =>
      if (request.question.contains(marker)) Left(QueryRequestError.Failed(error))
      else inner.run(request, runId, onStage)

  /** Blocks every run whose question contains `marker` until `release` is counted down. */
  final class Gate(marker: String) {
    val entered = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    def wrap(inner: QueryRunner): QueryRunner =
      (request, runId, onStage) => {
        if (request.question.contains(marker)) {
          entered.countDown()
          release.await(30, TimeUnit.SECONDS)
        }
        inner.run(request, runId, onStage)
      }
  }

  /** Every observed response of `h` validates against the OpenAPI document. */
  def assertContract(h: ApiHarness): Unit = {
    import scala.jdk.CollectionConverters.*
    val vs = h.observed.asScala.toVector.flatMap((m, p, r) => OpenApiShapes.violations(m, p, r))
    assert(vs.isEmpty, vs.mkString("\n"))
  }

  def assertError(r: Res, status: Int, code: String): Unit = {
    assertEquals(r.status, status, r.raw)
    assertEquals(r.code, code, r.raw)
    val trace = r.body("traceId").str
    assert(trace.startsWith("run1:"), r.raw)
    assertEquals(r.header("X-Trace-Id"), Some(trace))
  }

  /** Polls `f` until it holds (bounded). */
  def waitUntil(what: String, timeoutMs: Long = 15000L)(f: => Boolean): Unit = {
    val end = System.currentTimeMillis() + timeoutMs
    while (!f && System.currentTimeMillis() < end) Thread.sleep(10)
    assert(f, s"timed out waiting for: $what")
  }

  def hex64(seed: Int): String = f"$seed%064x"

  /** A well-formed `ev1:` ID that no fixture holds. */
  val UnknownEvidence: String = "ev1:" + "ab" * 32
  val UnknownQuery: String = "qp1:" + "cd" * 32
  val UnknownJob: String = "run1:00000000-0000-4000-8000-00000000abcd"
}
