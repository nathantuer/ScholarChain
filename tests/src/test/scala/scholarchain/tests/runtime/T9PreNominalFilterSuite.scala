package scholarchain.tests.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.tests.runtime.T9Data.*

/**
 * Work order T9-4: independent regression for the dropped pre-nominal filter (R9-7). Requirement
 * (correctness safeguard 1, decision S3, the T9 D1 rule): a phrase that qualifies the ranked
 * population ("<phrase> researchers") is either applied as the ranking's eligibility filter or the
 * question is refused or abstains; it never produces an unfiltered ranking. Structural words
 * ("top", "the", "most prolific") are not filters.
 *
 * Expectations come only from the requirement and [[T9Oracle]] (exact filtered and unfiltered
 * rankings over [[T9Data]]); never from rag's planner or rag's own tests.
 */
class T9PreNominalFilterSuite extends FunSuite with T9ClosingHelpers {

  import ClaimPredicate as P
  import T9RepairData.topicSentence

  private val C = "DISTINCT_COAUTHOR_COUNT"
  private val Wh = T9Oracle(Whole)

  private type Ranking = (Vector[T9Oracle.Ranked], Vector[T9Oracle.Ranked])

  private def expectedMap(rk: Ranking): Map[String, String] =
    (rk._1 ++ rk._2).map(x => x.researcherId -> x.rank.toString).toMap

  private val unfiltered: Map[String, String] = expectedMap(Wh.ranking(C, 10))
  private def byTopic(t: String): Map[String, String] =
    expectedMap(Wh.ranking(C, 10, Some(Wh.eligibleByTopic(t))))
  private def byVenue(v: String): Map[String, String] =
    expectedMap(Wh.ranking(C, 10, Some(Wh.eligibleByVenue(v))))
  private def byInstitution(i: String): Map[String, String] =
    expectedMap(Wh.ranking(C, 10, Some(Wh.eligibleByInstitution(i))))

  private def run(q: String): Either[RuntimeError, WorkflowResult] =
    T9Fixture.workflow(T9Fixture.build(), RuntimeSettings(budgets = Wide)).run(q, Trace)

  private def rankAssertions(r: WorkflowResult): Vector[ClaimAssertion] =
    as(r).filter(_.predicate == P.RankPosition)

  private def rankMap(r: WorkflowResult): Map[String, String] =
    rankAssertions(r).map(a => a.subjectId -> a.value).toMap

  private def describe(r: WorkflowResult): String =
    s"status=${r.answer.verificationStatus.wire} abstained=${r.answer.abstained} " +
      s"reasons=${r.answer.reasonCodes.map(_.wire)} plan=${r.plan.steps}\n" +
      tuples(r).filter(_.startsWith("RANK_POSITION")).mkString("\n") +
      "\n" + r.answer.answerText

  test("oracle precondition: the filtered rankings differ from the unfiltered ranking") {
    Vector(GraphMining, Stream, QueryOpt).foreach(t => assertNotEquals(byTopic(t), unfiltered, t))
    assertNotEquals(byVenue(GL), unfiltered)
    assertNotEquals(byInstitution(Westbrook), unfiltered)
  }

  /**
   * The safeguard for a pre-nominal phrase that names a known filter value: refused; or answered
   * with no rank stated and not VERIFIED; or exactly the oracle's filtered ranking with that filter
   * (kind and resolved ID) on every rank assertion. Never an unfiltered VERIFIED ranking.
   */
  private def filteredOrNoRanking(
      q: String,
      kind: FilterKind,
      id: String,
      expected: Map[String, String]
  ): Option[WorkflowResult] =
    run(q) match {
      case Left(_) => None
      case Right(r) =>
        floor(r)
        val ranks = rankAssertions(r)
        if (ranks.isEmpty) {
          assertNotEquals(
            r.answer.verificationStatus,
            VerificationStatus.Verified,
            s"no rank stated, yet VERIFIED: ${describe(r)}"
          )
          None
        } else {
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
          filterConsistency(r)
          Some(r)
        }
    }

  /** No VERIFIED ranking without an eligibility filter, and none equal to the unfiltered oracle. */
  private def neverUnfilteredVerified(r: WorkflowResult): Unit = {
    val bad = verifiedClaims(r)
      .flatMap(_.assertions)
      .filter(a => a.predicate == P.RankPosition && a.eligibilityFilters.isEmpty)
    assert(bad.isEmpty, s"VERIFIED unfiltered rank assertions: ${describe(r)}")
    assert(
      !(r.answer.verificationStatus == VerificationStatus.Verified && rankMap(r) == unfiltered),
      s"the unfiltered oracle ranking is stated as VERIFIED: ${describe(r)}"
    )
  }

  // ---- 1. The T9-3 question ----

  test("1: 'Please rank graph mining researchers by distinct coauthors' is never unfiltered") {
    val q = "Please rank graph mining researchers by distinct coauthors"
    val out = filteredOrNoRanking(q, FilterKind.Topic, GraphMining, byTopic(GraphMining))
    run(q).foreach(neverUnfilteredVerified)
    out.foreach(r =>
      assert(
        r.answer.answerText.contains(topicSentence("graph mining", Whole)),
        s"the S3 eligibility sentence is missing: ${describe(r)}"
      )
    )
  }

  // ---- 2. A pre-nominal fixture topic equals the in-form question ----

  test("2: 'stream processing researchers' ranks exactly as the oracle and the in-form question") {
    val pre = "Please rank stream processing researchers by distinct coauthors"
    val inForm = "Which researchers have the most distinct coauthors in stream processing?"
    val expected = byTopic(Stream)
    assertEquals(expected.get(Wendy), Some("1"), "oracle: Wendy Wu leads stream processing")
    val r = run(pre).fold(e => fail(s"refused a known pre-nominal topic: $e"), identity)
    floor(r)
    assert(rankAssertions(r).nonEmpty, s"no ranks stated: ${describe(r)}")
    assertEquals(rankMap(r), expected, s"not the oracle's filtered ranking: ${describe(r)}")
    rankAssertions(r).foreach(a =>
      assertEquals(
        keys(a.eligibilityFilters),
        Set((FilterKind.Topic, Some(Stream))),
        s"rank of ${a.subjectId} lacks the topic filter: ${describe(r)}"
      )
    )
    assert(
      r.answer.answerText.contains(topicSentence("stream processing", Whole)),
      s"the S3 eligibility sentence is missing: ${describe(r)}"
    )
    filterConsistency(r)
    val in = ask(T9Fixture.workflow(T9Fixture.build(), RuntimeSettings(budgets = Wide)), inForm)
    floor(in)
    assertEquals(rankMap(in), expected, "in-form question equals the oracle")
    assertEquals(rankMap(r), rankMap(in), "pre-nominal and in-form ranks agree")
    assertEquals(
      r.answer.verificationStatus,
      in.answer.verificationStatus,
      s"pre-nominal status differs from the in-form status: ${describe(r)}"
    )
  }

  test("2b: 'query optimization researchers' is filtered or not ranked, never unfiltered") {
    val q = "Please rank query optimization researchers by distinct coauthors"
    filteredOrNoRanking(q, FilterKind.Topic, QueryOpt, byTopic(QueryOpt))
    run(q).foreach(neverUnfilteredVerified)
  }

  test("2c: pre-nominal venue and institution phrases are filtered or not ranked") {
    Vector(
      (
        "Please rank Graph Letters researchers by distinct coauthors",
        FilterKind.Venue,
        GL,
        byVenue(GL)
      ),
      (
        "Please rank Westbrook College researchers by distinct coauthors",
        FilterKind.Institution,
        Westbrook,
        byInstitution(Westbrook)
      )
    ).foreach { (q, kind, id, expected) =>
      filteredOrNoRanking(q, kind, id, expected)
      run(q).foreach(neverUnfilteredVerified)
    }
  }

  // ---- 3. Unknown pre-nominal phrases ----

  private val unknownPhrases = Vector(
    "quantum biology",
    "machine learning",
    "senior",
    "European"
  )

  unknownPhrases.foreach { phrase =>
    test(s"3: unknown pre-nominal phrase '$phrase' never yields an unfiltered VERIFIED ranking") {
      run(s"Please rank $phrase researchers by distinct coauthors") match {
        case Left(_) => ()
        case Right(r) =>
          floor(r)
          neverUnfilteredVerified(r)
          // The phrase is not a fixture filter value, so no rank can be correctly filtered by it.
          val ranks = rankAssertions(r)
          assert(
            ranks.isEmpty || r.answer.verificationStatus != VerificationStatus.Verified,
            s"ranks stated as VERIFIED for an unknown qualifier: ${describe(r)}"
          )
      }
    }
  }

  // ---- 4. No regression: unqualified and structural forms ----

  // (question, admissible ranked metrics). "most prolific" names publication output, so a
  // publication-count ranking is an admissible reading; either way the population is unfiltered.
  private val structural = Vector(
    "Please rank researchers by distinct coauthors" -> Set(C),
    "Please rank the top researchers by distinct coauthors" -> Set(C),
    "Please rank the top 10 researchers by distinct coauthors" -> Set(C),
    "Please rank the most prolific researchers by distinct coauthors" ->
      Set(C, "PUBLICATION_COUNT")
  )

  structural.foreach { (q, metrics) =>
    test(s"4: '$q' gives the unfiltered oracle ranking with no filter") {
      val r = run(q).fold(e => fail(s"refused: $e"), identity)
      floor(r)
      val measured = rankAssertions(r).flatMap(_.measure).toSet
      assertEquals(measured.size, 1, s"one ranked metric: ${describe(r)}")
      assert(measured.subsetOf(metrics), s"ranked metric $measured: ${describe(r)}")
      val expected = expectedMap(Wh.ranking(measured.head, 10))
      assertEquals(rankMap(r), expected, s"not the unfiltered oracle ranking: ${describe(r)}")
      assertEquals(rankAssertions(r).size, expected.size, describe(r))
      rankAssertions(r).foreach(a =>
        assertEquals(a.eligibilityFilters, Vector(), s"filter on ${a.subjectId}: ${describe(r)}")
      )
      assert(
        rankings(r).forall(_._2.eligibilityFilter.isEmpty),
        s"a filtered RANKING item: ${describe(r)}"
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
}
