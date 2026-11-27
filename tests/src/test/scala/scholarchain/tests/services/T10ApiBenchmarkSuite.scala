package scholarchain.tests.services

import java.nio.charset.StandardCharsets

import scala.collection.mutable

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.{BenchmarkQuestion, BenchmarkRunner, WorkflowResult}
import scholarchain.tests.runtime.{Probe, T9Fixture, T9Oracle}
import scholarchain.tests.runtime.T9Data.*
import scholarchain.tests.services.ApiHarness.*

/**
 * Work order T10-2 item 5: the 36-question T9 benchmark through `POST /v1/query` over HTTP, on the
 * T9 fixture with its fixed clock. For every question:
 *
 *   - the HTTP outcome matches a direct `RuntimeWorkflow.run` of the same question on an identical
 *     fixture (the run the T9 benchmark checks): refusal code, or answer status, abstention, reason
 *     codes, answer text, claim texts and statuses, and the claim assertions;
 *   - the API's own run is checked against the independent T9 oracle ([[T9Oracle]]) for status and,
 *     for ranking questions, the ranked rows and ties;
 *   - every cited evidence ID in the response resolves through the Evidence API.
 *
 * The three semantic questions (T9-34..36) run on a harness whose runtime has the T9 semantic stub
 * stage (the services' `Backing.local` wires none; the stage is the runtime's, behind the same
 * `QueryRunner` port).
 */
class T10ApiBenchmarkSuite extends FunSuite {

  override val munitTimeout = scala.concurrent.duration.Duration(240, "s")

  import AnswerReasonCode as RC
  import VerificationStatus as VS

  private val questions: Vector[BenchmarkQuestion] = {
    val in = getClass.getResourceAsStream("/t9/benchmark-questions.jsonl")
    val text =
      try new String(in.readAllBytes(), StandardCharsets.UTF_8)
      finally in.close()
    BenchmarkRunner.parse(text).fold(e => throw new IllegalStateException(e), identity)
  }

  private val Wh = T9Oracle(Whole)
  private val La = T9Oracle(Late)
  private val C = "DISTINCT_COAUTHOR_COUNT"

  private val verified = (Vector(1 to 10, 12 to 15, 18 to 23, 31 to 33).flatten :+ 35).toSet
  private val notVerified = Set(11, 16, 17, 24, 34, 36)
  private val reasons: Map[Int, Set[AnswerReasonCode]] = Map(
    11 -> Set(RC.InsufficientEvidence),
    16 -> Set(RC.InsufficientEvidence),
    17 -> Set(RC.InsufficientEvidence),
    24 -> Set(RC.InsufficientEvidence),
    25 -> Set(RC.IdentityAmbiguous),
    26 -> Set(RC.IdentityAmbiguous),
    27 -> Set(RC.IdentityNotFound),
    28 -> Set(RC.FilterRestrictedMetricUnavailable),
    29 -> Set(RC.FilterRestrictedMetricUnavailable),
    34 -> Set(RC.SemanticContextOnly),
    36 -> Set(RC.SemanticContextOnly)
  )
  private val abstains = Set(25, 26, 27)

  /**
   * T11-1 (review R-P11-1D NIT-2): which questions the runtime refuses, from the T9 benchmark's
   * independent expectations (T9BenchmarkSuite: only T9-30, UNSUPPORTED_OPERATION); every other
   * question answers. (Before: the outcome kind came only from the direct run, so a runtime that
   * refused every question passed with status and code parity.)
   */
  private val refusedByOracle = Set(30)
  private val rankings: Map[Int, (String, (Vector[T9Oracle.Ranked], Vector[T9Oracle.Ranked]))] =
    Map(
      1 -> (C, Wh.ranking(C, 3)),
      2 -> ("WEIGHTED_DEGREE", Wh.ranking("WEIGHTED_DEGREE", 3)),
      3 -> ("BRIDGE_SCORE", Wh.ranking("BRIDGE_SCORE", 10)),
      4 -> (C, Wh.ranking(C, 10, Some(Wh.eligibleByTopic(Stream)))),
      5 -> (
        "PUBLICATION_COUNT",
        Wh.ranking("PUBLICATION_COUNT", 10, Some(Wh.eligibleByVenue(JDS)))
      ),
      6 -> (C, Wh.ranking(C, 10, Some(Wh.eligibleByInstitution(Eastlake)))),
      31 -> (C, Wh.ranking(C, 10, Some(Wh.eligibleByTopic(Stream)))),
      32 -> (C, La.ranking(C, 10, Some(La.eligibleByTopic(Stream)))),
      33 -> (C, Wh.ranking(C, 10, Some(Wh.eligibleByTopic(GraphMining))))
    )

  // Harnesses: the default fixture, and the semantic fixture with the T9 stub stage.
  private lazy val default =
    new ApiHarness(fixture = () => T9Fixture.build(), clock = T9Fixture.Clock)
  private lazy val semantic = new ApiHarness(
    fixture = () => T9Fixture.build(),
    clock = T9Fixture.Clock,
    semantic = fx => Some(new T9Fixture.SemanticStub(fx.graphRunId).stage)
  )
  private lazy val baseline = Map(
    "default" -> T9Fixture.workflow(T9Fixture.build()),
    "semantic" -> {
      val fx = T9Fixture.build()
      T9Fixture.workflow(fx, semantic = Some(new T9Fixture.SemanticStub(fx.graphRunId).stage))
    }
  )

  private val passed = mutable.LinkedHashMap.empty[String, Boolean]

  private def tuples(r: WorkflowResult) =
    r.answer.claims
      .flatMap(_.assertions)
      .map(a => (a.predicate, a.subjectId, a.objectId, a.value, a.windowLabel, a.measure))

  test("the benchmark file has 36 questions") {
    assertEquals(questions.size, 36)
  }

  questions.foreach { bq =>
    val n = bq.questionId.stripPrefix("T9-").toInt
    test(s"API ${bq.questionId}: ${bq.question.take(80)}") {
      passed(bq.questionId) = false
      val name = bq.fixture.getOrElse("default")
      val h = if (name == "semantic") semantic else default
      val direct = baseline(name).run(bq.question, BenchmarkRunner.traceIdOf(bq.questionId))
      val r = h.query(q(bq.question), Some(h.keys.query))
      val trace = r.header("X-Trace-Id").get
      val apiRun = Option(h.outcomes.get(trace)).getOrElse(fail(s"no run for $trace: $r"))
      assertEquals(
        direct.isLeft,
        refusedByOracle.contains(n),
        s"${bq.questionId}: refused by the runtime vs the T9 expectation: ${direct.left.toOption}"
      )
      assertEquals(r.status != 200, refusedByOracle.contains(n), s"${bq.questionId}: $r")
      direct match {
        case Left(e) =>
          // Refused by the runtime: the typed status and code, nothing stored to explain.
          val (status, _, _) = OpenApiShapes.catalog(e.code)
          ApiSupport.assertError(r, status, e.code)
          assert(apiRun.isLeft, apiRun.toString)
          if (n == 30) assertEquals(e.code, "UNSUPPORTED_OPERATION")
        case Right(d) =>
          assertEquals(r.status, 200, r.raw)
          val api = apiRun match {
            case Right(rr) => rr.result
            case Left(x) => fail(s"API run refused: $x")
          }
          val b = r.body
          assertEquals(b("answer")("verificationStatus").str, d.answer.verificationStatus.wire)
          assertEquals(b("answer")("abstained").bool, d.answer.abstained)
          assertEquals(
            b("answer")("reasonCodes").arr.map(_.str).toVector,
            d.answer.reasonCodes.map(_.wire)
          )
          assertEquals(b("answer")("summary").str, d.answer.answerText, "answer text")
          assertEquals(
            b("claims").arr.map(_("text").str).toVector,
            d.answer.claims.sortBy(_.ordinal).map(_.text)
          )
          assertEquals(
            b("claims").arr.map(_("verificationStatus").str).toVector,
            d.answer.claims.sortBy(_.ordinal).map(_.verificationStatus.wire)
          )
          assertEquals(tuples(api), tuples(d), "claim assertions")
          assertEquals(api.answer.answerId, b("answer")("answerId").str)
          // The independent oracle on the API's own run.
          val p = new Probe(Right(api), h.fx)
          if (verified.contains(n)) p.verified()
          if (notVerified.contains(n)) p.notVerified()
          if (n == 25) p.status(Set(VS.Unsupported))
          if (n == 28 || n == 29) p.status(Set(VS.PartiallySupported, VS.Unsupported))
          if (abstains.contains(n)) p.abstained(true)
          reasons.get(n).foreach(rs => p.reasons(rs))
          rankings.get(n).foreach((metric, rk) => p.ranks(metric, rk))
          val failed = p.checks.filterNot(_.ok)
          assert(
            failed.isEmpty,
            failed
              .map(c => s"[${c.kind}] ${c.label}: expected ${c.expected}; actual ${c.actual}")
              .mkString("\n")
          )
          // Every cited evidence ID resolves through the Evidence API.
          val cited = b("claims").arr.toVector.flatMap(_("evidenceIds").arr.map(_.str)).distinct
          cited.foreach { id =>
            val ev = h.get(s"/v1/evidence/$id", Some(h.keys.read))
            assertEquals(ev.status, 200, ev.raw)
          }
          assertEquals(
            b.obj.get("evidence").toVector.flatMap(_.arr.map(_("evidenceId").str)).toSet,
            cited.toSet
          )
      }
      passed(bq.questionId) = true
    }
  }

  test("every response of the benchmark validates against the OpenAPI document") {
    ApiSupport.assertContract(default)
    ApiSupport.assertContract(semantic)
  }

  override def afterAll(): Unit = {
    val ok = passed.count(_._2)
    println(
      s"T10-2 API benchmark: $ok / ${passed.size} questions matched (status, text, assertions, oracle)"
    )
    println(s"T10-2 API benchmark failures: ${passed.filterNot(_._2).keys.mkString(",")}")
    default.close()
    semantic.close()
  }
}
