package scholarchain.tests.phase11

import java.util.concurrent.atomic.AtomicInteger

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.storage.embedding.RetrievalError
import scholarchain.storage.ports.{GraphQuery, StoreError}
import scholarchain.storage.retry.ErrorClass
import scholarchain.tests.runtime.T9Fixture

/**
 * Work order T11-1, categories 15 (Neptune timeout) and 17 (S3 Vectors throttling or transient
 * failure) at the runtime workflow, not only at the storage adapters: a LOCAL FAKE graph port that
 * fails every openCypher call as a Neptune query timeout would, and a LOCAL FAKE semantic retriever
 * that reports S3 Vectors throttling. Nothing here is an AWS result. The adapters' own mapping of
 * the AWS error shapes is pinned by the storage module (NeptuneDataAdaptersSuite,
 * S3VectorsStoreSuite).
 */
class P11StoreFaultSuite extends FunSuite {

  private val Trace = "run1:00000000-0000-4000-8000-0000000011e5"
  private val Secretish = "TimeLimitExceededException zq11neptunedetail"

  /** A local fake: every call fails with the given store error (counts the calls). */
  final class FailingGraph(e: StoreError) extends GraphQuery {
    val calls = new AtomicInteger(0)
    def query(
        text: String,
        parameters: ujson.Obj
    ): Either[StoreError, Vector[Map[String, ujson.Value]]] = { calls.incrementAndGet(); Left(e) }
  }

  private def neptuneTimeout =
    StoreError(ErrorClass.QueryBound, "TimeLimitExceededException", Secretish, Some(500))

  private val questions = Vector(
    "Have Nadia Novak and Omar Ortiz collaborated?",
    "What is the shortest path between Nadia Novak and Xavier Xu?",
    "Who are the direct coauthors of Priya Patel?",
    "Which community is Wendy Wu in?"
  )

  private def tuples(r: WorkflowResult): Set[String] =
    r.answer.claims
      .flatMap(_.assertions)
      .map(a => s"${a.predicate.wire}|${a.subjectId}|${a.objectId}|${a.value}|${a.windowLabel}")
      .toSet

  /**
   * The runtime reads many values from the S3 tables and the DynamoDB cache, not from Neptune, so a
   * graph timeout may still leave verified claims. The invariant: under the timeout every stated
   * assertion is one the healthy run states (nothing invented or changed), a lost assertion makes
   * the answer not VERIFIED with a reason code, and no store detail is echoed.
   */
  questions.foreach { q =>
    test(s"Neptune query timeout (local fake): nothing invented, loss disclosed: ${q.take(60)}") {
      val plain =
        T9Fixture.workflow(T9Fixture.build()).run(q, Trace).fold(e => fail(e.code), identity)
      val fx = T9Fixture.build()
      val g = new FailingGraph(neptuneTimeout)
      val rg = new T9Fixture.RecordingGraph(g)
      T9Fixture.recordingWorkflow(fx, rg).run(q, Trace) match {
        case Left(e) =>
          assert(!e.message.contains("zq11neptunedetail"), s"store detail echoed: $e")
          assert(e.code.nonEmpty)
        case Right(r) =>
          assert(g.calls.get >= 1, "precondition: the graph was asked")
          val extra = tuples(r) -- tuples(plain)
          assertEquals(extra, Set.empty[String], s"assertions not in the healthy run: $extra")
          if (tuples(r) != tuples(plain)) {
            assertNotEquals(
              r.answer.verificationStatus,
              VerificationStatus.Verified,
              r.answer.answerText
            )
            assert(r.answer.abstained || r.answer.reasonCodes.nonEmpty, r.answer.answerText)
          }
          assert(!r.answer.answerText.contains("zq11neptunedetail"), r.answer.answerText)
      }
    }
  }

  test("S3 Vectors throttling (local fake): the graph answer stands, context is NOT_INSTRUMENTED") {
    val q = "How many distinct coauthors does Nadia Novak have?"
    val plain =
      T9Fixture.workflow(T9Fixture.build()).run(q, Trace).fold(e => fail(e.code), identity)
    val throttled = new SemanticContextStage(
      _ => Left(RetrievalError("THROTTLING", "S3 Vectors SlowDown zq11vectorsdetail")),
      Vector("researcher-profile-v1"),
      RuntimeBudgets()
    )
    val r = T9Fixture
      .workflow(T9Fixture.build(), semantic = Some(throttled))
      .run(q, Trace)
      .fold(e => fail(s"a throttled semantic read made the question fatal: ${e.code}"), identity)
    assertEquals(r.answer.verificationStatus, plain.answer.verificationStatus)
    assertEquals(
      r.answer.claims.flatMap(_.assertions).map(a => (a.predicate, a.subjectId, a.value)),
      plain.answer.claims.flatMap(_.assertions).map(a => (a.predicate, a.subjectId, a.value))
    )
    assert(!r.answer.answerText.contains("zq11vectorsdetail"), r.answer.answerText)
    assert(!r.bundle.items.exists(_.evidenceType == EvidenceType.TextChunk))
  }
}
