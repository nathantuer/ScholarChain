package scholarchain.tests.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.tests.runtime.T9Data.*

/**
 * Work order T10-3R: independent regression tests for the R10-6R repair (human decision G10-1;
 * review R-P10-1c MAJ-C and MIN-D). Expectations come from the review text, RAG.md section 13 and
 * [[T9Oracle]], never from rag's own tests. Offline wiring and storage fakes only; no network, no
 * AWS, no model.
 *
 *   - MAJ-C: a question word or an auxiliary after a consumed metric phrase opens a clause that may
 *     qualify the coauthors (or papers) rather than the ranked researchers. Such a question is
 *     never answered as a VERIFIED ranking.
 *   - MIN-D: a modal (will, would, could, should, might, may, shall, can) in any non-opening
 *     position asks a forecast or hypothetical. Such a question is never answered as a VERIFIED
 *     ranking.
 *
 * A refusal must be UNSUPPORTED_OPERATION with one of the fixed planner texts and must repeat no
 * distinctive fragment of the question. An answer is tolerated only when it states no rank and is
 * not VERIFIED.
 */
trait T10PositionalHelpers extends T10Helpers { self: FunSuite =>

  /** Fragments that no fixed refusal text contains (names, topics, venues, institutions). */
  val Distinctive: Vector[String] = Vector(
    "graph mining",
    "query optimization",
    "stream processing",
    "Eastlake",
    "Westbrook",
    "Journal of Data Systems",
    "Graph Letters",
    "Nadia Novak",
    "2030"
  )

  /**
   * Every fixed planner refusal text a fail-closed ranking question may receive: the ranking-gate
   * texts of [[T10Helpers.FixedRefusals]] and the fixed filter, year and plan texts of R10-1R F2.
   * None of them is built from question text.
   */
  val PlannerRefusals: Set[String] = FixedRefusals ++ Set(
    QueryPlanner.SeveralFiltersMessage,
    QueryPlanner.UninterpretableFilterMessage,
    QueryPlanner.EmptyYearsMessage,
    QueryPlanner.PlanInvalidMessage
  )

  /**
   * The uncovered-years refusal: its fixed start followed only by the computed window labels (from
   * the fixture, never from the question).
   */
  val UncoveredYears: scala.util.matching.Regex =
    (java.util.regex.Pattern.quote(QueryPlanner.UncoveredYearsMessage) +
      """ \(computed: w\d{4}-\d{4}(, w\d{4}-\d{4})*\)""").r

  /**
   * `None` when `q` is handled safely (refused with a fixed, non-echoing text, or answered with no
   * rank and not VERIFIED); otherwise the counter-example description.
   */
  def violation(q: String): Option[String] = {
    val (fx, out) = run(q)
    out match {
      case Right(r) =>
        if (r.answer.verificationStatus == VerificationStatus.Verified)
          Some(
            s"VERIFIED answer (ranks ${rankMap(r)}, steps ${r.plan.steps.map(_.operation)}): $q"
          )
        else if (ranks(r).nonEmpty)
          Some(s"rank assertions in a ${r.answer.verificationStatus.wire} answer: $q")
        else None
      case Left(e) =>
        val echoed = Distinctive.filter(f =>
          q.toLowerCase.contains(f.toLowerCase) &&
            (e.code + " " + e.message).toLowerCase.contains(f.toLowerCase)
        )
        val storedVerified = e.queryId.toVector
          .flatMap(qid => fx.audits.get(qid).toOption.flatten.toVector)
          .exists(_.verificationStatus == VerificationStatus.Verified)
        val fixedText = e.code match {
          case "UNSUPPORTED_OPERATION" =>
            if (e.reasonCode != Some(AnswerReasonCode.UnsupportedOperation))
              Some(s"refusal reason ${e.reasonCode}: $q")
            else if (!PlannerRefusals.contains(e.message))
              Some(s"not a fixed refusal text (${e.message}): $q")
            else None
          case "WINDOW_NOT_COMPUTED" =>
            Option.when(!UncoveredYears.matches(e.message))(
              s"not the fixed uncovered-years text (${e.message}): $q"
            )
          case other => Some(s"refusal code $other (${e.message}): $q")
        }
        if (fixedText.nonEmpty) fixedText
        else if (echoed.nonEmpty) Some(s"echoed $echoed: $q")
        else if (storedVerified) Some(s"a VERIFIED audit stored for a refusal: $q")
        else None
    }
  }

  def neverVerifiedRanking(q: String): Unit =
    violation(q).foreach(v => fail(v))

  /** All counter-examples of a set, reported together with the exact questions. */
  def sweep(name: String, qs: Vector[String], atLeast: Int): Unit = {
    assert(qs.distinct.size >= atLeast, s"$name: only ${qs.distinct.size} generated questions")
    val bad = qs.distinct.flatMap(violation)
    assert(
      bad.isEmpty,
      s"$name: ${bad.size} of ${qs.distinct.size} counter-examples:\n" + bad.mkString("\n")
    )
  }

  def limitOf(r: WorkflowResult): Int =
    rankingStep(r).parameters
      .get(PlanParameters.Limit)
      .map(_.toInt)
      .getOrElse(fail(s"a ranking without a limit: ${r.plan.steps}"))

  /** `q` answers VERIFIED with exactly the oracle's ranking (whole window). */
  def oracleAnswer(q: String, metric: String, eligible: Option[Set[String]]): WorkflowResult = {
    val r = ok(q)
    assertEquals(r.plan.windowLabel, Whole, s"window: $q")
    assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, q)
    assert(ranks(r).nonEmpty, s"no rank stated: $q")
    assert(ranks(r).forall(_.measure.contains(metric)), s"measure ${ranks(r).map(_.measure)}: $q")
    assertEquals(rankMap(r), expected(Wh.ranking(metric, limitOf(r), eligible)), s"oracle: $q")
    r
  }
}

/** The generated material shared by the suites below. */
object T10PositionalData {

  /** Subject-and-verb openers whose base form answers (see the controls). */
  val Openers: Vector[String] = Vector(
    "Which researchers have",
    "Which 3 researchers have",
    "Who has",
    "Which researchers at Eastlake Institute have"
  )

  /** Metric phrases with their wire metric. */
  val Metrics: Vector[(String, String)] = Vector(
    "the most distinct coauthors" -> CollaborationMetric.DistinctCoauthorCount.wire,
    "the most publications" -> CollaborationMetric.PublicationCount.wire,
    "the highest average number of coauthors per paper" ->
      CollaborationMetric.AverageCoauthorsPerPaper.wire
  )

  /** Clauses after a metric phrase: question words and auxiliaries (MAJ-C). */
  val PostMetricClauses: Vector[String] = Vector(
    "who are in graph mining",
    "which are in graph mining",
    "who were in graph mining",
    "that are in graph mining",
    "whom are in query optimization",
    "whose papers are in stream processing",
    "who is at Eastlake Institute",
    "which were published in Journal of Data Systems",
    "who have published in Graph Letters",
    "that have been in stream processing",
    "who has worked at Westbrook College",
    "which had papers in graph mining",
    "who do query optimization",
    "who does stream processing",
    "are in graph mining",
    "were at Westbrook College",
    "is in query optimization",
    "was at Eastlake Institute",
    "has graph mining papers",
    "have published in Graph Letters",
    "had papers in stream processing",
    "do graph mining",
    "does query optimization"
  )

  val Modals: Vector[String] =
    Vector("will", "would", "could", "should", "might", "may", "shall", "can")

  /** "Which researchers <modal> have <metric>?" and the other non-opening placements (MIN-D). */
  def modalForms(modal: String, metric: String): Vector[String] = Vector(
    s"Which researchers $modal have $metric?",
    s"Which 3 researchers $modal have $metric?",
    s"Who $modal have $metric?",
    s"Which researchers at Eastlake Institute $modal have $metric?",
    s"Which researchers in graph mining $modal have $metric?",
    s"Which researchers have $metric that $modal be in graph mining?",
    s"Which researchers have $metric, $modal they?",
    s"Which researchers have $metric in 2030 if they $modal publish?",
    s"Which researchers have $metric if they $modal publish?"
  )
}

// -------------------------------------------------------------------------------------------------
// MAJ-C: a question word or an auxiliary after a metric phrase never yields a VERIFIED ranking.
// -------------------------------------------------------------------------------------------------

class T10PostMetricClauseSuite extends FunSuite with T10PositionalHelpers {

  /** The reviewer's four questions (R-P10-1c MAJ-C), verbatim or completed as quoted. */
  private val reviewer = Vector(
    "Which researchers have the most distinct coauthors who are in graph mining?",
    "Which researchers have the most distinct coauthors which are in graph mining?",
    "Which researchers have the most distinct coauthors who were in graph mining?",
    "Which researchers have the most publications which are in graph mining?"
  )

  reviewer.foreach { q =>
    test(s"MAJ-C reviewer form: never a VERIFIED ranking: ${q.take(80)}") {
      neverVerifiedRanking(q)
    }
  }

  /** Own variants: wh-words, auxiliaries, metrics, topics, institutions, venues, years. */
  private val variants = Vector(
    "Which researchers have the most distinct coauthors that are in graph mining?",
    "Which researchers have the most distinct coauthors whom are in graph mining?",
    "Which researchers have the most distinct coauthors whose papers are in graph mining?",
    "Which researchers have the most distinct coauthors who work at Eastlake Institute?",
    "Which researchers have the most distinct coauthors who are at Westbrook College?",
    "Which researchers have the most distinct coauthors who were at Eastlake Institute in 2020?",
    "Which researchers have the most distinct coauthors who published in Graph Letters?",
    "Which researchers have the most distinct coauthors who have published in Graph Letters?",
    "Which researchers have the most distinct coauthors who had papers since 2020?",
    "Which researchers have the most distinct coauthors which were in stream processing?",
    "Which researchers have the most distinct coauthors that were in query optimization?",
    "Which researchers have the most distinct coauthors that have been in stream processing?",
    "Which researchers have the most distinct coauthors who do graph mining?",
    "Which researchers have the most distinct coauthors who does graph mining?",
    "Which researchers have the most distinct coauthors are in graph mining?",
    "Which researchers have the most distinct coauthors were at Eastlake Institute?",
    "Which researchers have the most distinct coauthors has graph mining papers?",
    "Which researchers have the most distinct coauthors had papers in stream processing?",
    "Which researchers have the most distinct coauthors do query optimization?",
    "Which researchers have the most publications which were in Journal of Data Systems?",
    "Which researchers have the most publications that are in Graph Letters?",
    "Which researchers have the most publications who are at Eastlake Institute?",
    "Which researchers have the most publications which are since 2020?",
    "Which researchers have the most publications that were published in 2018?",
    "Which 3 researchers have the most distinct coauthors who are in graph mining?",
    "Which ten researchers have the most distinct coauthors who are in stream processing?",
    "Who has the most distinct coauthors who are in graph mining?",
    "Who has the most publications which are in query optimization?",
    "Who has the most distinct coauthors whose papers were in Graph Letters?",
    "Which researchers at Eastlake Institute have the most distinct coauthors who are in " +
      "graph mining?",
    "Which researchers in graph mining have the most distinct coauthors who are at Westbrook " +
      "College?",
    "Which researchers have the most distinct coauthors since 2020 who are in graph mining?",
    "Which researchers have the most distinct coauthors in graph mining who are at Eastlake " +
      "Institute?",
    "Which researchers have the highest average number of coauthors per paper who are in graph " +
      "mining?",
    "Which researchers have the highest average number of coauthors per paper which were in " +
      "stream processing?",
    "Who are the top researchers by distinct coauthors who are in graph mining?",
    "Who are the top 5 researchers by distinct coauthors which are in graph mining?",
    "Which researchers rank highest by publications which are in graph mining?",
    "Which researchers rank highest by distinct coauthors who were at Westbrook College?",
    "Which researchers rank highest in terms of distinct coauthors who are in graph mining?",
    "Which researchers have the most distinct coauthors, who are in graph mining?",
    "Which researchers have the most distinct coauthors; which are in graph mining?",
    "Which researchers have the most distinct coauthors who are Nadia Novak?"
  )

  variants.foreach { q =>
    test(s"MAJ-C variant: never a VERIFIED ranking: ${q.take(90)}") {
      neverVerifiedRanking(q)
    }
  }
}

// -------------------------------------------------------------------------------------------------
// MIN-D: a modal in any non-opening position never yields a VERIFIED ranking.
// -------------------------------------------------------------------------------------------------

class T10ModalSuite extends FunSuite with T10PositionalHelpers {

  private val reviewerAndVariants = Vector(
    // the reviewer's question (R-P10-1c MIN-D)
    "Which researchers will have the most distinct coauthors?",
    "Which researchers would have the most distinct coauthors?",
    "Which researchers could have the most distinct coauthors?",
    "Which researchers should have the most distinct coauthors?",
    "Which researchers might have the most distinct coauthors?",
    "Which researchers may have the most distinct coauthors?",
    "Which researchers shall have the most distinct coauthors?",
    "Which researchers can have the most distinct coauthors?",
    "Who will have the most distinct coauthors?",
    "Who could have the most distinct coauthors?",
    "Who would have the most publications?",
    "Which 3 researchers will have the most publications?",
    "Which researchers will rank highest by publications?",
    "Which researchers would rank highest by distinct coauthors?",
    "Who will be the top researchers by distinct coauthors?",
    "Who might be the top 5 researchers by distinct coauthors?",
    "Which researchers at Eastlake Institute will have the most distinct coauthors?",
    "Which researchers in graph mining will have the most distinct coauthors?",
    "Which researchers will have the most distinct coauthors since 2020?",
    "Which researchers will have the most distinct coauthors in 2030?",
    "Which researchers have the most distinct coauthors that will be in graph mining?",
    "Which researchers have the most distinct coauthors, would you say?",
    "Which researchers have the most distinct coauthors, will they?",
    "Which researchers will have had the most distinct coauthors?",
    "Which researchers would have had the most publications?",
    "Can you tell me which researchers will have the most distinct coauthors?",
    "Could you list the researchers who would have the most distinct coauthors?",
    "Can you list which researchers might have the most publications?",
    "Could you show who will have the most distinct coauthors?",
    "Which researchers, will they have the most distinct coauthors?",
    "Which researchers have and will have the most distinct coauthors?"
  )

  reviewerAndVariants.foreach { q =>
    test(s"MIN-D: a non-opening modal never gives a VERIFIED ranking: ${q.take(90)}") {
      neverVerifiedRanking(q)
    }
  }

  // ---- opening request forms: the behaviour documented in the R10-6R report ----

  test("MIN-D opening 'Can you list ...' answers with the oracle ranking (limit 5), as reported") {
    val r = oracleAnswer(
      "Can you list the top 5 researchers by distinct coauthors?",
      DistinctWire,
      None
    )
    assertEquals(limitOf(r), 5)
  }

  test(
    "MIN-D opening 'Could you list ...' answers with the oracle ranking (limit 5), as reported"
  ) {
    val r = oracleAnswer(
      "Could you list the top 5 researchers by distinct coauthors?",
      DistinctWire,
      None
    )
    assertEquals(limitOf(r), 5)
  }

  test("MIN-D: 'Could you please list ...' and 'Can we list ...' are refused, as reported") {
    Vector(
      "Could you please list the top 5 researchers by distinct coauthors?",
      "Can we list the top 5 researchers by distinct coauthors?"
    ).foreach(q => refusedSafely(q, Vector("please", "we list")))
  }
}

// -------------------------------------------------------------------------------------------------
// Controls: the base forms still answer and match the oracle.
// -------------------------------------------------------------------------------------------------

class T10PositionalControlSuite extends FunSuite with T10PositionalHelpers {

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

  test("detector control: the sweep detector flags a VERIFIED ranking (not vacuous)") {
    Vector(
      "Which researchers have the most distinct coauthors?",
      "Who has the most distinct coauthors?",
      "Which researchers have the most distinct coauthors in graph mining?"
    ).foreach(q => assert(violation(q).exists(_.startsWith("VERIFIED")), s"not flagged: $q"))
  }

  test("control: 'Who has the most distinct coauthors?'") {
    val r = oracleAnswer("Who has the most distinct coauthors?", DistinctWire, None)
    assert(ranks(r).forall(_.eligibilityFilters.isEmpty), "no filter")
  }

  /** Every opener x metric base form used by the sweeps answers VERIFIED with the oracle. */
  for {
    o <- T10PositionalData.Openers
    (m, wire) <- T10PositionalData.Metrics
  } {
    val q = s"$o $m?"
    test(s"control: the sweep base form answers with the oracle: $q") {
      val eligible = Option.when(o.contains("Eastlake"))(Wh.eligibleByInstitution(Eastlake))
      oracleAnswer(q, wire, eligible)
    }
  }
}

// -------------------------------------------------------------------------------------------------
// Generated sweeps: openers x metrics x post-metric clauses, and openers x metrics x modals.
// -------------------------------------------------------------------------------------------------

class T10PositionalSweepSuite extends FunSuite with T10PositionalHelpers {

  import T10PositionalData.*

  private val majC: Vector[String] =
    for {
      o <- Openers
      (m, _) <- Metrics
      c <- PostMetricClauses
    } yield s"$o $m $c?"

  private val minD: Vector[String] =
    for {
      md <- Modals
      (m, _) <- Metrics
      q <- modalForms(md, m)
    } yield q

  test(s"MAJ-C sweep: ${majC.size} generated post-metric clause questions, no VERIFIED ranking") {
    sweep("MAJ-C", majC, 100)
  }

  test(s"MIN-D sweep: ${minD.size} generated non-opening modal questions, no VERIFIED ranking") {
    sweep("MIN-D", minD, 100)
  }
}
