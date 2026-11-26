package scholarchain.tests.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.tests.runtime.T9Data.*

/**
 * Work order T9-5: independent regressions for review R-P9-4 MAJOR-1 (population nouns other than
 * the four plurals, and the singular) and MINOR-1 (an LLM plan that drops a filter phrase the
 * question carries). Requirement (correctness safeguard 1, decision S3, the T9 D1 rule): a phrase
 * that qualifies the ranked population is either applied as the ranking's eligibility filter or the
 * question is refused or abstains; it never produces an unfiltered VERIFIED ranking.
 *
 * Expectations come only from the requirement and [[T9Oracle]]; never from rag's planner or rag's
 * own tests. The ranked limit is read from the plan only to size the oracle ranking (rows and ties
 * at the cut); the expected ranks are the oracle's.
 */
class T9PopulationNounSuite extends FunSuite with T9ClosingHelpers {

  import ClaimPredicate as P
  import T9RepairData.topicSentence

  private val C = "DISTINCT_COAUTHOR_COUNT"
  private val Wh = T9Oracle(Whole)

  private val DistinctLimits = Vector(10)

  private type Ranking = (Vector[T9Oracle.Ranked], Vector[T9Oracle.Ranked])

  private def expectedMap(rk: Ranking): Map[String, String] =
    (rk._1 ++ rk._2).map(x => x.researcherId -> x.rank.toString).toMap

  private def unfiltered(limit: Int): Map[String, String] = expectedMap(Wh.ranking(C, limit))
  private def byTopic(t: String, limit: Int): Map[String, String] =
    expectedMap(Wh.ranking(C, limit, Some(Wh.eligibleByTopic(t))))

  private def run(q: String): Either[RuntimeError, WorkflowResult] =
    T9Fixture.workflow(T9Fixture.build(), RuntimeSettings(budgets = Wide)).run(q, Trace)

  private def rankAssertions(r: WorkflowResult): Vector[ClaimAssertion] =
    as(r).filter(_.predicate == P.RankPosition)

  private def rankMap(r: WorkflowResult): Map[String, String] =
    rankAssertions(r).map(a => a.subjectId -> a.value).toMap

  /** The ranking step's limit (the size of the ranking the oracle must reproduce). */
  private def limitOf(r: WorkflowResult): Int =
    r.plan.steps
      .filter(_.operation == QueryOperation.ResearcherRanking)
      .flatMap(_.parameters.get(PlanParameters.Limit))
      .headOption
      .map(_.toInt)
      .getOrElse(fail(s"a ranking without a limit: ${r.plan.steps}"))

  private def describe(r: WorkflowResult): String =
    s"status=${r.answer.verificationStatus.wire} abstained=${r.answer.abstained} " +
      s"reasons=${r.answer.reasonCodes.map(_.wire)} plan=${r.plan.steps}\n" +
      tuples(r).filter(_.startsWith("RANK_POSITION")).mkString("\n") +
      "\n" + r.answer.answerText

  /**
   * No VERIFIED rank assertion without a filter, and the unfiltered oracle never stated VERIFIED.
   */
  private def neverUnfilteredVerified(r: WorkflowResult): Unit = {
    val bad = verifiedClaims(r)
      .flatMap(_.assertions)
      .filter(a => a.predicate == P.RankPosition && a.eligibilityFilters.isEmpty)
    assert(bad.isEmpty, s"VERIFIED unfiltered rank assertions: ${describe(r)}")
    val stated = rankMap(r)
    // Only limit 10: at limits 1 and 3 the oracle graph mining ranking equals the unfiltered one,
    // so an exact filtered short ranking is told apart only by its filter (the first check).
    val asUnfiltered = DistinctLimits.exists(l => stated.nonEmpty && stated == unfiltered(l))
    assert(
      !(r.answer.verificationStatus == VerificationStatus.Verified && asUnfiltered),
      s"the unfiltered oracle ranking is stated as VERIFIED: ${describe(r)}"
    )
  }

  /**
   * Refused; or answered with no rank stated and not VERIFIED; or exactly the oracle's ranking
   * filtered by topic `t` (TOPIC filter with the resolved ID on every rank assertion, the S3
   * sentence for `label`, G9-6 consistency). Never an unfiltered VERIFIED ranking.
   */
  private def topicFilteredOrNoRanking(
      out: Either[RuntimeError, WorkflowResult],
      t: String,
      label: String
  ): Unit =
    out match {
      case Left(_) => ()
      case Right(r) =>
        floor(r)
        neverUnfilteredVerified(r)
        val ranks = rankAssertions(r)
        if (ranks.isEmpty)
          assertNotEquals(
            r.answer.verificationStatus,
            VerificationStatus.Verified,
            s"no rank stated, yet VERIFIED: ${describe(r)}"
          )
        else {
          val expected = byTopic(t, limitOf(r))
          assertEquals(rankMap(r), expected, s"not the oracle's filtered ranking: ${describe(r)}")
          assertEquals(ranks.size, expected.size, describe(r))
          ranks.foreach(a =>
            assertEquals(
              keys(a.eligibilityFilters),
              Set((FilterKind.Topic, Some(t))),
              s"rank of ${a.subjectId} lacks the TOPIC filter: ${describe(r)}"
            )
          )
          assert(ranks.forall(_.measure.contains(C)), describe(r))
          assert(
            r.answer.answerText.contains(topicSentence(label, Whole)),
            s"the S3 eligibility sentence is missing: ${describe(r)}"
          )
          filterConsistency(r)
        }
    }

  test(
    "oracle precondition: topic rankings differ from the unfiltered ranking at limit 10"
  ) {
    for {
      t <- Vector(GraphMining, Stream)
      l <- DistinctLimits
    } assertNotEquals(byTopic(t, l), unfiltered(l), s"$t at limit $l")
  }

  // ---- 1. MAJOR-1: singular and other population nouns ----

  private val nounQuestions: Vector[(String, String, String)] = Vector(
    // From the review.
    ("Which graph mining researcher has the most distinct coauthors?", GraphMining, "graph mining"),
    ("Which graph mining experts have the most distinct coauthors?", GraphMining, "graph mining"),
    ("Which graph mining scholars have the most distinct coauthors?", GraphMining, "graph mining"),
    // Nouns chosen by test-engineer (T9-5).
    ("Which graph mining academics have the most distinct coauthors?", GraphMining, "graph mining"),
    (
      "Please rank graph mining investigators by distinct coauthors",
      GraphMining,
      "graph mining"
    ),
    (
      "Which stream processing specialists have the most distinct coauthors?",
      Stream,
      "stream processing"
    ),
    (
      "Which stream processing scientist has the most distinct coauthors?",
      Stream,
      "stream processing"
    ),
    ("Who is the top graph mining academic by distinct coauthors?", GraphMining, "graph mining")
  )

  nounQuestions.foreach { (q, t, label) =>
    test(s"1 (MAJOR-1): '$q' is topic-filtered exactly as the oracle, or refused/abstains") {
      topicFilteredOrNoRanking(run(q), t, label)
    }
  }

  // ---- 2. MINOR-1: LLM path, a scripted plan that drops the question's filter phrase ----

  private def rankingPlan(extra: (String, String)*): String =
    T9ClosingData.planReply(
      "RESEARCHER_RANKING" -> (Map("metric" -> C, "limit" -> "10") ++ extra)
    )

  private val llmQuestions: Vector[(String, String, String)] = Vector(
    ("Give me information regarding graph mining researchers", GraphMining, "graph mining"),
    ("Give me information regarding graph mining scholars", GraphMining, "graph mining"),
    ("Give me information regarding stream processing researchers", Stream, "stream processing")
  )

  llmQuestions.foreach { (q, t, label) =>
    test(
      s"2 (MINOR-1): an unfiltered LLM ranking plan for '$q' is never an unfiltered VERIFIED ranking"
    ) {
      val (out, _, _) = planned(q, rankingPlan())
      out.foreach(r =>
        assert(
          !(rankAssertions(r).nonEmpty && rankAssertions(r).forall(_.eligibilityFilters.isEmpty) &&
            verifiedClaims(r).exists(_.assertions.exists(_.predicate == P.RankPosition))),
          s"the LLM plan dropped the question's filter and ranks are VERIFIED: ${describe(r)}"
        )
      )
      topicFilteredOrNoRanking(out, t, label)
    }
  }

  Vector(
    "Give me information regarding graph mining researchers",
    "Give me information regarding researchers in graph mining"
  ).foreach { q =>
    test(s"2 control (MINOR-1): the LLM plan carrying the topic of '$q' is the oracle ranking") {
      control(q)
    }
  }

  private def control(q: String): Unit = {
    val (out, _, _) = planned(q, rankingPlan("topic" -> "graph mining"))
    val r = out.fold(e => fail(s"refused a plan that carries the question's filter: $e"), identity)
    floor(r)
    assert(r.plan.llmPlanner.isDefined, "the LLM plan was used")
    val expected = byTopic(GraphMining, 10)
    assertEquals(rankMap(r), expected, s"not the oracle's filtered ranking: ${describe(r)}")
    assertEquals(rankAssertions(r).size, expected.size, describe(r))
    rankAssertions(r).foreach(a =>
      assertEquals(keys(a.eligibilityFilters), Set((FilterKind.Topic, Some(GraphMining))))
    )
    assert(r.answer.answerText.contains(topicSentence("graph mining", Whole)), describe(r))
    assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, describe(r))
    filterConsistency(r)
  }

  // ---- 3. No regression: unqualified population nouns ----

  private val plain = Vector(
    "Please rank researchers by distinct coauthors",
    "Which researcher has the most distinct coauthors?",
    "Who are the top researchers by distinct coauthors?"
  )

  plain.foreach { q =>
    test(s"3: '$q' gives the unfiltered oracle ranking with no filter") {
      val r = run(q).fold(e => fail(s"refused: $e"), identity)
      floor(r)
      assert(rankAssertions(r).nonEmpty, s"no ranks stated: ${describe(r)}")
      assert(rankAssertions(r).forall(_.measure.contains(C)), describe(r))
      val expected = unfiltered(limitOf(r))
      assertEquals(rankMap(r), expected, s"not the unfiltered oracle ranking: ${describe(r)}")
      assertEquals(rankAssertions(r).size, expected.size, describe(r))
      rankAssertions(r).foreach(a =>
        assertEquals(a.eligibilityFilters, Vector(), s"filter on ${a.subjectId}: ${describe(r)}")
      )
      assert(
        rankings(r).forall(_._2.eligibilityFilter.isEmpty),
        s"filtered RANKING: ${describe(r)}"
      )
      T9ClosingData.FilterValues.foreach(v =>
        assert(
          T9ClosingData.filterWindows(r.answer.answerText, v).isEmpty,
          s"eligibility sentence for '$v': ${describe(r)}"
        )
      )
      assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, describe(r))
    }
  }

  // ---- 4. Post-nominal qualifiers (T9-5 scenario 4 probes promoted to gate assertions, T9-6) ----

  // Human decision G9-10 (fail closed fully): a ranking question is answered only when every
  // content word is consumed by a known element; a leftover phrase that reads as a filter is the
  // single eligibility filter, otherwise the question is refused. A ranking is never returned when
  // a question word is unaccounted for. T9-5 observed unfiltered VERIFIED rankings for all three
  // questions below; they are now strict assertions (work order T9-6 scenario 1).

  /**
   * A qualifier that names nothing the fixture knows (no topic, venue or institution of that name):
   * the oracle's filtered ranking is empty, so the question is refused, or answered with no rank
   * stated and not VERIFIED. Never an unfiltered VERIFIED ranking, and no RANK_POSITION at all (any
   * stated rank would differ from the oracle's empty ranking).
   */
  private def noRanking(out: Either[RuntimeError, WorkflowResult]): Unit =
    out match {
      case Left(e) => assert(e.code.nonEmpty, s"refusal without a code: $e")
      case Right(r) =>
        floor(r)
        neverUnfilteredVerified(r)
        assertEquals(rankAssertions(r), Vector(), s"a rank is stated: ${describe(r)}")
        assertNotEquals(
          r.answer.verificationStatus,
          VerificationStatus.Verified,
          s"no rank stated, yet VERIFIED: ${describe(r)}"
        )
        assert(
          rankings(r).forall(_._2.eligibilityFilter.isDefined),
          s"an unfiltered RANKING item: ${describe(r)}"
        )
    }

  /**
   * Refused; or no rank stated and not VERIFIED; or exactly the oracle's ranking restricted to
   * `eligible`, with filter `(kind, id)` on every rank assertion and an eligibility sentence naming
   * `value` for the whole window. Never an unfiltered VERIFIED ranking.
   */
  private def filteredOrNoRanking(
      out: Either[RuntimeError, WorkflowResult],
      kind: FilterKind,
      id: String,
      value: String,
      eligible: Set[String]
  ): Unit =
    out match {
      case Left(e) => assert(e.code.nonEmpty, s"refusal without a code: $e")
      case Right(r) =>
        floor(r)
        neverUnfilteredVerified(r)
        val ranks = rankAssertions(r)
        if (ranks.isEmpty)
          assertNotEquals(
            r.answer.verificationStatus,
            VerificationStatus.Verified,
            s"no rank stated, yet VERIFIED: ${describe(r)}"
          )
        else {
          val expected = expectedMap(Wh.ranking(C, limitOf(r), Some(eligible)))
          assertEquals(rankMap(r), expected, s"not the oracle's filtered ranking: ${describe(r)}")
          assertEquals(ranks.size, expected.size, describe(r))
          ranks.foreach(a =>
            assertEquals(
              keys(a.eligibilityFilters),
              Set((kind, Some(id))),
              s"rank of ${a.subjectId} lacks the ${kind.wire} filter: ${describe(r)}"
            )
          )
          assert(ranks.forall(_.measure.contains(C)), describe(r))
          assert(
            T9ClosingData.filterWindows(r.answer.answerText, value).contains(Whole),
            s"no eligibility sentence names '$value' for $Whole: ${describe(r)}"
          )
          filterConsistency(r)
        }
    }

  test("4 (G9-10): 'Which researchers from industry have the most distinct coauthors?'") {
    noRanking(run("Which researchers from industry have the most distinct coauthors?"))
  }

  test(
    "4 (G9-10): 'Which researchers from graph mining have the most distinct coauthors?' is " +
      "topic-filtered exactly as the oracle, or refused/abstains"
  ) {
    topicFilteredOrNoRanking(
      run("Which researchers from graph mining have the most distinct coauthors?"),
      GraphMining,
      "graph mining"
    )
  }

  test(
    "4 (G9-10): 'Which researchers working at universities have the most distinct coauthors?'"
  ) {
    noRanking(run("Which researchers working at universities have the most distinct coauthors?"))
  }

  // ---- 5. G9-10: qualifiers chosen by test-engineer (T9-6 scenario 2) ----

  /** Qualifiers that resolve to a fixture topic: the oracle's topic ranking, or refused. */
  private val ownTopicQualified: Vector[(String, String, String, String)] = Vector(
    (
      "relative clause",
      "Which researchers who publish on graph mining have the most distinct coauthors?",
      GraphMining,
      "graph mining"
    ),
    (
      "trailing phrase",
      "Which researchers have the most distinct coauthors among stream processing people?",
      Stream,
      "stream processing"
    ),
    (
      "parenthetical",
      "Which researchers (graph mining only) have the most distinct coauthors?",
      GraphMining,
      "graph mining"
    ),
    (
      "trailing sentence",
      "Which researchers have the most distinct coauthors? Only stream processing researchers.",
      Stream,
      "stream processing"
    )
  )

  ownTopicQualified.foreach { (pos, q, t, label) =>
    test(s"5 (G9-10, $pos): '$q' is topic-filtered exactly as the oracle, or refused/abstains") {
      topicFilteredOrNoRanking(run(q), t, label)
    }
  }

  test(
    "5 (G9-10, relative clause, institution): 'Which researchers who are employed at Eastlake " +
      "Institute ...' is institution-filtered exactly as the oracle, or refused/abstains"
  ) {
    filteredOrNoRanking(
      run(
        "Which researchers who are employed at Eastlake Institute have the most distinct coauthors?"
      ),
      FilterKind.Institution,
      Eastlake,
      "Eastlake Institute",
      Wh.eligibleByInstitution(Eastlake)
    )
  }

  /** Qualifiers naming nothing the fixture knows, or an unknown word: never a ranking stated. */
  private val ownUnknownQualified: Vector[(String, String)] = Vector(
    "relative clause" -> "Which researchers that work in industry have the most distinct coauthors?",
    "trailing phrase" -> "Which researchers have the most distinct coauthors outside academia?",
    "parenthetical" -> "Which researchers (excluding students) have the most distinct coauthors?",
    "adverbial" -> "Which researchers have, excluding postdocs, the most distinct coauthors?",
    "adverbial, sentence-initial" -> "Internationally, which researchers have the most distinct coauthors?",
    "unknown word before the noun" -> "Which tenured researchers have the most distinct coauthors?",
    "unknown word in a rank-by form" -> "Please rank senior researchers by distinct coauthors",
    "unknown word in a top form" -> "Who are the top European researchers by distinct coauthors?",
    "unknown word after the metric" -> "Which researchers have the most distinct coauthors overseas?",
    "trailing sentence" -> "Which researchers have the most distinct coauthors? Only those in startups.",
    "limit form with a qualifier" -> "Which 3 researchers from hospitals have the most distinct coauthors?"
  )

  ownUnknownQualified.foreach { (pos, q) =>
    test(s"5 (G9-10, $pos): '$q' never states a ranking") {
      noRanking(run(q))
    }
  }

  // ---- 6. No regression (T9-6 scenario 3): supported filtered forms stay filtered and answered ----

  Vector(
    (
      "Which researchers have the most distinct coauthors in graph mining?",
      GraphMining,
      "graph mining"
    ),
    (
      "Which graph mining researchers have the most distinct coauthors?",
      GraphMining,
      "graph mining"
    )
  ).foreach { (q, t, label) =>
    test(s"6 (no regression): '$q' is answered with the oracle's topic ranking, VERIFIED") {
      val r = run(q).fold(e => fail(s"refused a supported filtered form: $e"), identity)
      topicFilteredOrNoRanking(Right(r), t, label)
      assert(rankAssertions(r).nonEmpty, s"no ranks stated: ${describe(r)}")
      assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, describe(r))
    }
  }

  test(
    "6 (no regression): 'Which researchers at Eastlake Institute have the most distinct " +
      "coauthors?' is answered with the oracle's institution ranking, VERIFIED"
  ) {
    val q = "Which researchers at Eastlake Institute have the most distinct coauthors?"
    val r = run(q).fold(e => fail(s"refused a supported filtered form: $e"), identity)
    filteredOrNoRanking(
      Right(r),
      FilterKind.Institution,
      Eastlake,
      "Eastlake Institute",
      Wh.eligibleByInstitution(Eastlake)
    )
    assert(rankAssertions(r).nonEmpty, s"no ranks stated: ${describe(r)}")
    assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, describe(r))
  }

  // ---- 7. LLM path (T9-6 scenario 4): a post-nominal question with a scripted plan ----

  private val llmPostNominal: Vector[(String, String, String)] = Vector(
    (
      "Give me information regarding researchers from stream processing",
      Stream,
      "stream processing"
    ),
    (
      "Give me information regarding researchers who publish on graph mining",
      GraphMining,
      "graph mining"
    )
  )

  llmPostNominal.foreach { (q, t, label) =>
    test(
      s"7 (G9-10, LLM): an unfiltered ranking plan for '$q' never states an unfiltered ranking"
    ) {
      val (out, _, _) = planned(q, rankingPlan())
      out.foreach(r =>
        assert(
          !rankAssertions(r).exists(_.eligibilityFilters.isEmpty),
          s"the LLM plan dropped the question's filter and ranks are stated: ${describe(r)}"
        )
      )
      topicFilteredOrNoRanking(out, t, label)
    }

    test(s"7 (G9-10, LLM): the plan carrying the topic of '$q' is the oracle ranking or refused") {
      val (out, _, _) = planned(q, rankingPlan("topic" -> label))
      out.foreach { r =>
        assert(r.plan.llmPlanner.isDefined, "the LLM plan was used")
        assert(rankAssertions(r).nonEmpty, s"accepted, yet no ranks stated: ${describe(r)}")
        assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, describe(r))
      }
      topicFilteredOrNoRanking(out, t, label)
    }
  }
}
