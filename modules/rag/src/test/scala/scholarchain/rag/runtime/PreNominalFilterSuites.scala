package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*

/**
 * R9-7 (T9-3 finding; T9 D1, decision S3 safeguard 1): a pre-nominal population phrase ("graph
 * mining researchers") is the ranking's topic filter, read exactly like "researchers in <topic>",
 * or the question is refused; it is never dropped into an unfiltered ranking.
 */
class PreNominalFilterSuite extends FunSuite with WorkflowHelpers {

  private val windows = Vector(Early, Late, Whole)
  private val prov = RuntimeProvenance(TraceId, fixture.graphRunId)
  private def plan(q: String) = new QueryPlanner(windows, RuntimeBudgets()).plan(q, TraceId, prov)
  private def steps(q: String) = plan(q).toOption.get.plan.steps

  private def refusedUnsupported(q: String): Unit = {
    val r = plan(q)
    assertEquals(
      r.left.map(e => (e.code, e.reasonCode)),
      Left(("UNSUPPORTED_OPERATION", Some(AnswerReasonCode.UnsupportedOperation))),
      q
    )
  }

  test("R9-7: 'rank graph mining researchers' is planned with the TOPIC filter, as the in-form") {
    val pre = "Please rank graph mining researchers by distinct coauthors"
    val in = "Which researchers in graph mining have the most distinct coauthors?"
    val ps = steps(pre)
    assertEquals(ps.map(_.operation), Vector(QueryOperation.ResearcherRanking))
    assertEquals(ps.head.parameters.get(PlanParameters.Topic), Some("graph mining"))
    assertEquals(
      ps.head.parameters.get(PlanParameters.Metric),
      Some(CollaborationMetric.DistinctCoauthorCount.wire)
    )
    assertEquals(ps, steps(in))
    assert(!plan(pre).toOption.get.requiresFilterRestrictedMetric)
    // Other recognised nouns and the 'which ... have' wording read the same phrase.
    Vector(
      "Which graph mining researchers have the most distinct coauthors?",
      "Rank graph mining authors by distinct coauthors",
      "Top 5 graph mining scientists by distinct coauthors"
    ).foreach(q =>
      assertEquals(plan(q).toOption.get.param(PlanParameters.Topic), Some("graph mining"), q)
    )
  }

  test("R9-7: a pre-nominal topic ranks only the topic's eligible researchers, as the in-form") {
    val pre = ask("Please rank distributed systems researchers by distinct coauthors")
    val in = ask("Which researchers in distributed systems have the most distinct coauthors?")
    floor(pre)
    assertEquals(ranks(pre), ranks(in))
    assertEquals(ranks(pre).headOption, Some((G, "1")))
    val ranked = assertions(pre).filter(_.predicate == ClaimPredicate.RankPosition)
    assert(ranked.nonEmpty)
    assert(ranked.forall(_.eligibilityFilters.map(_.resolvedId) == Vector(Some(T1))))
    // The unfiltered global ranking differs (its top 3 hold no distributed-systems researcher).
    assertNotEquals(ranks(pre), ranks(ask("Please rank researchers by distinct coauthors")))
  }

  test("R9-7: the T9-3 question is never answered as an unfiltered VERIFIED ranking") {
    val q = "Please rank graph mining researchers by distinct coauthors"
    fresh().run(q, TraceId) match {
      case Left(_) => () // refused: acceptable
      case Right(r) =>
        floor(r)
        val ranked = assertions(r).filter(_.predicate == ClaimPredicate.RankPosition)
        // "graph mining" is not a topic of the fixture: no researcher may be ranked unfiltered.
        assert(ranked.forall(_.eligibilityFilters.nonEmpty), ranked.toString)
        assertEquals(ranks(r), Vector())
        assertNotEquals(r.answer.verificationStatus, VerificationStatus.Verified)
    }
  }

  test("R9-7: an unknown pre-nominal phrase is never answered as an unfiltered ranking") {
    val q = "Please rank quantum basketweaving researchers by distinct coauthors"
    assertEquals(plan(q).toOption.get.param(PlanParameters.Topic), Some("quantum basketweaving"))
    fresh().run(q, TraceId) match {
      case Left(_) => ()
      case Right(r) =>
        floor(r)
        assertEquals(ranks(r), Vector())
        assertNotEquals(r.answer.verificationStatus, VerificationStatus.Verified)
    }
  }

  test("R9-7: a pre-nominal phrase that cannot be read as a topic is refused, never dropped") {
    Vector(
      "Please rank graph researchers by distinct coauthors", // one structural word
      "Please rank graph community researchers by distinct coauthors", // structural words only
      "Please rank MIT researchers by distinct coauthors", // capitalized
      "Please rank very long winded obscure niche area researchers by distinct coauthors"
    ).foreach { q =>
      refusedUnsupported(q)
      // R10-1R (F2): fixed text that repeats no question word.
      assert(plan(q).left.exists(_.message == QueryPlanner.UninterpretableFilterMessage), q)
      assert(plan(q).left.exists(e => !e.message.toLowerCase.contains("graph")), q)
    }
  }

  test("R9-7: a pre-nominal topic and a different second filter are refused, not combined") {
    Vector(
      "Which graph mining researchers in distributed systems have the most coauthors?",
      "Which graph mining researchers at Northfield University have the most coauthors?"
    ).foreach { q =>
      refusedUnsupported(q)
      assert(plan(q).left.exists(_.message.contains("only one")), q)
    }
    // The same topic written twice is one filter.
    assertEquals(
      plan("Which graph mining researchers in graph mining have the most coauthors?").toOption.get
        .params(PlanParameters.Topic),
      Vector("graph mining")
    )
  }

  test("R9-7: structural words before 'researchers' are not filters (no regression)") {
    Vector(
      "Please rank researchers by distinct coauthors",
      "Who are the top researchers by distinct coauthors?",
      "Rank the researchers by distinct coauthors",
      "Which researchers have the most distinct coauthors?",
      "Which 3 researchers have the most distinct coauthors?",
      "Which ten researchers have the broadest coauthorship networks?",
      "Top 5 researchers by largest author teams",
      "Who are the most prolific researchers?",
      "List the leading researchers by distinct coauthors",
      "Which researchers have the largest number of authors on one paper?"
    ).foreach { q =>
      val r = plan(q)
      assert(r.isRight, s"$q: $r")
      assertEquals(r.toOption.get.ops.headOption, Some(QueryOperation.ResearcherRanking), q)
      assertEquals(
        PlanGrammar.FilterKeys.flatMap(k => r.toOption.get.param(k)),
        Vector(),
        q
      )
    }
    // 'co-authors' is not the noun 'authors' after a word 'co'.
    assertEquals(
      plan("Which researchers have the most distinct co-authors?").toOption.get.param(
        PlanParameters.Topic
      ),
      None
    )
    val r = ask("Please rank researchers by distinct coauthors")
    floor(r)
    assert(ranks(r).nonEmpty)
    assert(
      assertions(r)
        .filter(_.predicate == ClaimPredicate.RankPosition)
        .forall(_.eligibilityFilters.isEmpty)
    )
  }
}
