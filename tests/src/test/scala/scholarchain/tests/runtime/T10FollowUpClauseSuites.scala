package scholarchain.tests.runtime

import java.nio.charset.StandardCharsets

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.tests.runtime.T9Data.*

/**
 * Work order T10-4R: independent regression tests for the R10-7R repair (human decision G10-2;
 * review R-P10-1d Q3). Expectations come from the review text, the decision register and
 * [[T9Oracle]], never from rag's own tests. Offline wiring and storage fakes only; no network, no
 * AWS, no model.
 *
 * Q3: a follow-up clause that starts with "which" or "who" directly after `and`, a clause comma or
 * a semicolon, and that carries a filter, a window or a further restriction after a ranking clause,
 * may ask about a subset of the ranked researchers ("of those, which are in graph mining") rather
 * than restrict the ranking. G10-2 decides it fails closed: such a question is never answered as a
 * VERIFIED ranking; a refusal uses a fixed planner text, repeats no distinctive fragment of the
 * question and stores no VERIFIED audit. The safety check is [[T10PositionalHelpers.violation]].
 */
trait T10FollowUpHelpers extends T10PositionalHelpers { self: FunSuite =>

  /**
   * The planner's fixed no-operation text (QueryPlanner.scala, the `case None` refusal): a string
   * literal built from no question text, returned when no allowlisted operation matches.
   */
  val NoOperationText: String = "the question matches no allowlisted operation"

  override val PlannerRefusals: Set[String] = FixedRefusals ++ Set(
    QueryPlanner.SeveralFiltersMessage,
    QueryPlanner.UninterpretableFilterMessage,
    QueryPlanner.EmptyYearsMessage,
    QueryPlanner.PlanInvalidMessage,
    NoOperationText
  )
}

object T10FollowUpData {

  /** Ranking clauses (opener and metric phrase) whose base form answers (see the controls). */
  val RankingClauses: Vector[String] = Vector(
    "Which researchers have the most distinct coauthors",
    "Which 3 researchers have the most distinct coauthors",
    "Who has the most distinct coauthors",
    "Which researchers have the most publications",
    "Which researchers have the highest average number of coauthors per paper",
    "Which researchers at Eastlake Institute have the most distinct coauthors"
  )

  /** Joins that open a follow-up clause: `and`, a clause comma or a semicolon before which/who. */
  val Joins: Vector[String] = Vector(
    ", and which",
    " and which",
    ", and who",
    " and who",
    ", which",
    ", who",
    "; which",
    "; who"
  )

  /** Follow-up clause bodies: copulas and verbs with a topic, institution, venue or year. */
  val Bodies: Vector[String] = Vector(
    "are in graph mining",
    "were in query optimization",
    "is in stream processing",
    "was in graph mining",
    "are at Eastlake Institute",
    "were at Westbrook College",
    "are in Journal of Data Systems",
    "have published in Graph Letters",
    "had papers in stream processing",
    "are active since 2020",
    "were active in 2018",
    "have been in graph mining since 2020",
    "are the strongest bridges in graph mining",
    "have the largest teams since 2020"
  )
}

// -------------------------------------------------------------------------------------------------
// Q3: the reviewer's forms and own variants never give a VERIFIED ranking.
// -------------------------------------------------------------------------------------------------

class T10FollowUpClauseSuite extends FunSuite with T10FollowUpHelpers {

  /** The reviewer's questions (R-P10-1d Q3 and the work order), verbatim. */
  private val reviewer = Vector(
    "Which researchers have the most distinct coauthors, and which are in graph mining?",
    "Which researchers have the most distinct coauthors and who are in graph mining?",
    "Which researchers have the most distinct coauthors, which are in graph mining?",
    "Which researchers have the most distinct coauthors, and which are the strongest bridges in " +
      "graph mining?",
    "Which researchers have the most distinct coauthors and which are in graph mining?",
    "Which researchers have the most distinct coauthors, and who are in graph mining?"
  )

  reviewer.foreach { q =>
    test(s"Q3 reviewer form: never a VERIFIED ranking: ${q.take(90)}") {
      neverVerifiedRanking(q)
    }
  }

  test("Q3 reviewer forms are refused with a fixed text that repeats nothing of the question") {
    reviewer.foreach(q => refusedSafely(q, Vector("graph mining", "strongest bridges")))
  }

  /** Own variants: metrics, topics, institutions, venues, years, copulas, limits, placements. */
  private val variants = Vector(
    "Which researchers have the most publications, and which are in query optimization?",
    "Which researchers have the most publications and who were in stream processing?",
    "Which researchers have the most publications, who are at Westbrook College?",
    "Which researchers have the highest average number of coauthors per paper, and which are in " +
      "graph mining?",
    "Which researchers have the most distinct coauthors, and which were at Eastlake Institute?",
    "Which researchers have the most distinct coauthors, and which is at Westbrook College?",
    "Which researchers have the most distinct coauthors, and who was in graph mining in 2018?",
    "Which researchers have the most distinct coauthors, and which published in Graph Letters?",
    "Which researchers have the most distinct coauthors, and which are in Journal of Data Systems?",
    "Which researchers have the most distinct coauthors, and which have been active since 2020?",
    "Which researchers have the most distinct coauthors, and which were active between 2015 and " +
      "2019?",
    "Which researchers have the most distinct coauthors, and who are in 2030?",
    "Which researchers have the most distinct coauthors, and who is Nadia Novak?",
    "Which researchers have the most distinct coauthors; which are in graph mining?",
    "Which researchers have the most distinct coauthors; who were at Eastlake Institute?",
    "Which researchers have the most distinct coauthors, who were in stream processing?",
    "Which researchers have the most distinct coauthors since 2020, and which are in graph mining?",
    "Which researchers have the most distinct coauthors in graph mining, and which are at " +
      "Eastlake Institute?",
    "Which researchers in graph mining have the most distinct coauthors, and which are at " +
      "Westbrook College?",
    "Which researchers at Eastlake Institute have the most publications, and who are in graph " +
      "mining?",
    "Which 3 researchers have the most distinct coauthors, and which are in graph mining?",
    "Which ten researchers have the most distinct coauthors and which are in stream processing?",
    "Who has the most distinct coauthors, and who is in graph mining?",
    "Who has the most publications and who are at Eastlake Institute?",
    "Who are the top 5 researchers by distinct coauthors, and which are in graph mining?",
    "Who are the top researchers by publications and who are in query optimization?",
    "Which researchers rank highest by distinct coauthors, and which are in graph mining?",
    "Which researchers rank highest in terms of publications, which are at Westbrook College?",
    "Which researchers have the most distinct coauthors, and which have the largest teams since " +
      "2020?",
    "Which researchers have the most distinct coauthors, and which are the strongest bridges at " +
      "Eastlake Institute?",
    "Which researchers have the most distinct coauthors, and which are most important for " +
      "connecting communities in graph mining?",
    "Which researchers have the most distinct coauthors, and which of these are in graph mining?",
    "Which researchers have the most distinct coauthors, and which of those are in graph mining?",
    "Which researchers have the most distinct coauthors, and which ones are in graph mining?",
    "Which researchers have the most distinct coauthors, and which among them are in graph mining?",
    "Which researchers have the most distinct coauthors, and who among them is in graph mining?",
    "Which researchers have the most distinct coauthors , and which are in graph mining?",
    "Which researchers have the most distinct coauthors,and which are in graph mining?",
    "Which researchers have the most distinct coauthors, AND WHICH are in graph mining?",
    "Which researchers have the most distinct coauthors, And Who are in graph mining?",
    "Which researchers have the most distinct coauthors and which are in graph mining since 2020?",
    "Which researchers have the most distinct coauthors, and which are in graph mining, and which " +
      "are at Eastlake Institute?"
  )

  variants.foreach { q =>
    test(s"Q3 variant: never a VERIFIED ranking: ${q.take(95)}") {
      neverVerifiedRanking(q)
    }
  }

  /**
   * Neighbouring follow-up forms outside the narrow G10-2 wording (other wh-words after `and` or a
   * clause comma). They raise the same subset-or-restriction ambiguity, so they are held to the
   * same safety check. A failure here is reported as a finding, not loosened.
   */
  private val neighbours = Vector(
    "Which researchers have the most distinct coauthors, and whose papers are in graph mining?",
    "Which researchers have the most distinct coauthors and whom are in graph mining?",
    "Which researchers have the most distinct coauthors, and that are in graph mining?",
    "Which researchers have the most distinct coauthors, and are in graph mining?",
    "Which researchers have the most distinct coauthors, but which are in graph mining?",
    "Which researchers have the most distinct coauthors, or which are in graph mining?",
    "Which researchers have the most distinct coauthors, and then which are in graph mining?",
    "Which researchers have the most distinct coauthors, and also which are in graph mining?"
  )

  neighbours.foreach { q =>
    test(s"Q3 neighbouring form: never a VERIFIED ranking: ${q.take(95)}") {
      neverVerifiedRanking(q)
    }
  }
}

// -------------------------------------------------------------------------------------------------
// Controls: the benchmark, its "which of them" follow-ups and a plain topic ranking still answer.
// -------------------------------------------------------------------------------------------------

class T10FollowUpControlSuite extends FunSuite with T10FollowUpHelpers {

  private val questions: Vector[BenchmarkQuestion] = {
    val in = getClass.getResourceAsStream("/t9/benchmark-questions.jsonl")
    val text = new String(in.readAllBytes(), StandardCharsets.UTF_8)
    in.close()
    BenchmarkRunner.parse(text).fold(e => throw new IllegalStateException(e), identity)
  }

  private def runBenchmark(q: BenchmarkQuestion): Either[RuntimeError, WorkflowResult] = {
    val fx = T9Fixture.build()
    val wf = q.fixture match {
      case Some("semantic") =>
        T9Fixture.workflow(fx, semantic = Some(new T9Fixture.SemanticStub(fx.graphRunId).stage))
      case _ => T9Fixture.workflow(fx)
    }
    wf.run(q.question, BenchmarkRunner.traceIdOf(q.questionId))
  }

  test("control: benchmark outcomes unchanged (36 questions; only T9-30 refused)") {
    assertEquals(questions.size, 36)
    val outcomes = questions.map(q => q.questionId -> runBenchmark(q))
    val refused = outcomes.collect { case (id, Left(e)) => id -> e.code }
    assertEquals(refused, Vector("T9-30" -> "UNSUPPORTED_OPERATION"))
    assertEquals(outcomes.count(_._2.isRight), 35)
  }

  private val followUps: Vector[(String, String, String, String)] = Vector(
    ("T9-31", Whole, Stream, "stream processing"),
    ("T9-32", Late, Stream, "stream processing"),
    ("T9-33", Whole, GraphMining, "graph mining")
  )

  followUps.foreach { (id, window, topic, topicName) =>
    test(
      s"control: benchmark 'which of them' follow-up $id still answers with the oracle ranking"
    ) {
      val q = questions.find(_.questionId == id).getOrElse(fail(s"missing $id"))
      assert(q.question.contains("which of them"), q.question)
      val r = runBenchmark(q) match {
        case Left(e) => fail(s"refused: $id -> $e")
        case Right(r) => r
      }
      assertEquals(r.plan.windowLabel, window, id)
      assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, id)
      assertEquals(
        r.plan.steps.map(_.operation).toSet,
        Set(
          QueryOperation.ResearcherRanking,
          QueryOperation.MaximumTeamSize,
          QueryOperation.BridgeResearchers
        ),
        id
      )
      val o = T9Oracle(window)
      assertEquals(
        rankMap(r),
        expected(o.ranking(DistinctWire, 10, Some(o.eligibleByTopic(topic)))),
        s"oracle: $id"
      )
      ranks(r).foreach(a =>
        assertEquals(
          a.eligibilityFilters.map(f => (f.kind, f.value, f.resolvedId)).toSet,
          Set((FilterKind.Topic, topicName, Some(topic))),
          s"TOPIC filter on ${a.subjectId}"
        )
      )
    }
  }

  test("control: 'Which researchers have the most distinct coauthors in graph mining?'") {
    val r = oracleAnswer(
      "Which researchers have the most distinct coauthors in graph mining?",
      DistinctWire,
      Some(Wh.eligibleByTopic(GraphMining))
    )
    ranks(r).foreach(a =>
      assertEquals(
        a.eligibilityFilters.map(f => (f.kind, f.resolvedId)).toSet,
        Set((FilterKind.Topic, Some(GraphMining))),
        s"TOPIC filter on ${a.subjectId}"
      )
    )
  }

  /** Every ranking clause used by the sweep answers VERIFIED alone (the sweep is not vacuous). */
  T10FollowUpData.RankingClauses.foreach { c =>
    val q = s"$c?"
    test(s"control: the sweep ranking clause answers VERIFIED alone: $q") {
      assert(violation(q).exists(_.startsWith("VERIFIED")), s"detector did not flag: $q")
    }
  }
}

// -------------------------------------------------------------------------------------------------
// Generated sweep: ranking clauses x joins x follow-up bodies.
// -------------------------------------------------------------------------------------------------

class T10FollowUpSweepSuite extends FunSuite with T10FollowUpHelpers {

  import T10FollowUpData.*

  private val generated: Vector[String] =
    for {
      c <- RankingClauses
      j <- Joins
      b <- Bodies
    } yield s"$c$j $b?"

  test(s"Q3 sweep: ${generated.size} generated follow-up clause questions, no VERIFIED ranking") {
    sweep("Q3", generated, 100)
  }
}
