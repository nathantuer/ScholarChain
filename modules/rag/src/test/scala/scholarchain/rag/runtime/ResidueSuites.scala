package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*
import scholarchain.rag.runtime.RuntimeTestSupport.ok

/**
 * R9-10 (human decision G9-10, fail closed fully; T9-5 scenario 4): a ranking question is answered
 * only when every word of the question is consumed by a known element. A leftover phrase is applied
 * as the single eligibility filter when it reads as one (post-nominal `from <topic>`, a link verb
 * before a recognised filter form), otherwise the ranking is refused with fixed text that repeats
 * no question word. The same rule holds on the LLM-planner path for ranking plans.
 */
class ResidueSuite extends FunSuite with WorkflowHelpers {

  private val windows = Vector(Early, Late, Whole)
  private val prov = RuntimeProvenance(TraceId, fixture.graphRunId)
  private def plan(q: String) = new QueryPlanner(windows, RuntimeBudgets()).plan(q, TraceId, prov)

  private def refusedUnaccounted(r: Either[RuntimeError, RuntimePlan], q: String): Unit =
    assertEquals(
      r.left.map(e => (e.code, e.reasonCode, e.message)),
      Left(
        (
          "UNSUPPORTED_OPERATION",
          Some(AnswerReasonCode.UnsupportedOperation),
          QueryPlanner.UnaccountedWordsMessage
        )
      ),
      q
    )

  /** End to end: refused, or a result that states no rank and is not VERIFIED. */
  private def neverUnfilteredVerified(q: String): Unit =
    fresh().run(q, TraceId) match {
      case Left(_) => ()
      case Right(r) =>
        floor(r)
        assert(
          assertions(r)
            .filter(_.predicate == ClaimPredicate.RankPosition)
            .forall(_.eligibilityFilters.nonEmpty),
          s"$q: an unfiltered rank is stated"
        )
    }

  private def filtersOf(q: String): Vector[(String, String)] =
    plan(q).toOption.get.plan.steps
      .filter(_.operation == QueryOperation.ResearcherRanking)
      .flatMap(s => PlanGrammar.FilterKeys.flatMap(k => s.parameters.get(k).map(k -> _)))

  // ---- The three T9-5 scenario-4 questions: filtered exactly or refused, never unfiltered ----

  test("R9-10 scenario 4: 'researchers from graph mining' is the in-form TOPIC filter") {
    val q = "Which researchers from graph mining have the most distinct coauthors?"
    assertEquals(filtersOf(q), Vector(PlanParameters.Topic -> "graph mining"))
    assertEquals(
      plan(q).map(_.plan.steps),
      plan("Which researchers in graph mining have the most distinct coauthors?").map(_.plan.steps)
    )
    neverUnfilteredVerified(q)
  }

  test("R9-10 scenario 4: 'researchers from industry' carries the TOPIC filter, never dropped") {
    val q = "Which researchers from industry have the most distinct coauthors?"
    assertEquals(filtersOf(q), Vector(PlanParameters.Topic -> "industry"))
    // The topic does not resolve in the fixture: no rank is stated and nothing is VERIFIED.
    fresh().run(q, TraceId) match {
      case Left(_) => ()
      case Right(r) =>
        floor(r)
        assertEquals(ranks(r), Vector(), q)
        assertNotEquals(r.answer.verificationStatus, VerificationStatus.Verified, q)
    }
  }

  test("R9-10 scenario 4: 'researchers working at universities' is refused with fixed text") {
    val q = "Which researchers working at universities have the most distinct coauthors?"
    refusedUnaccounted(plan(q), q)
    neverUnfilteredVerified(q)
    assertEquals(PlanGrammar.unaccountedWords(q), Vector("working", "universities"))
  }

  test("R9-10: a post-nominal 'from <topic>' is applied exactly, end to end") {
    val from = ask("Which researchers from distributed systems have the most distinct coauthors?")
    val in = ask("Which researchers have the most distinct coauthors in distributed systems?")
    floor(from)
    assertEquals(from.plan.param(PlanParameters.Topic), Some("distributed systems"))
    assertEquals(ranks(from), ranks(in))
    assert(ranks(from).nonEmpty)
    assert(
      assertions(from)
        .filter(_.predicate == ClaimPredicate.RankPosition)
        .forall(_.eligibilityFilters.map(_.resolvedId) == Vector(Some(T1)))
    )
    assertEquals(from.answer.verificationStatus, in.answer.verificationStatus)
  }

  test("R9-10: a post-nominal 'from' phrase that is not a topic is never accounted for") {
    Vector(
      "Which researchers from the industry have the most distinct coauthors?",
      "Which researchers from communities have the most distinct coauthors?"
    ).foreach(q => refusedUnaccounted(plan(q), q))
  }

  test("R9-10: a 'from' topic beside another filter is refused as two filters, never dropped") {
    Vector(
      "Which researchers from industry have the most distinct coauthors in graph mining?",
      "Which researchers from industry have the most coauthors published in Journal of Graphs?"
    ).foreach { q =>
      val r = plan(q)
      assertEquals(r.left.map(_.code), Left("UNSUPPORTED_OPERATION"), q)
      assert(r.left.exists(_.message.startsWith("only one topic, venue or institution")), s"$q $r")
    }
    // A 'from' phrase that does not end where a filter phrase ends is not read: refused.
    val q =
      "Which researchers from industry at Eastlake Institute have the most distinct coauthors?"
    refusedUnaccounted(plan(q), q)
  }

  // ---- Relative clause, trailing phrase, unknown residue word anywhere ----

  test("R9-10: a relative clause with a recognised filter form is applied as the filter") {
    val q = "Which researchers who work on graph mining have the most distinct coauthors?"
    assertEquals(filtersOf(q), Vector(PlanParameters.Topic -> "graph mining"))
    assertEquals(PlanGrammar.unaccountedWords(q), Vector())
    neverUnfilteredVerified(q)
    // A relative clause without a recognised filter form is refused.
    val other = "Which researchers who teach have the most distinct coauthors?"
    refusedUnaccounted(plan(other), other)
  }

  test("R9-10: a trailing phrase that is not read as a filter is refused") {
    Vector(
      "Which researchers have the most distinct coauthors in the database community?",
      "Which researchers have the most distinct coauthors in graph mining, in the database field?",
      "Please rank researchers by distinct coauthors in their own lab"
    ).foreach { q =>
      refusedUnaccounted(plan(q), q)
      neverUnfilteredVerified(q)
    }
  }

  test("R9-10: an unknown word anywhere in a ranking question is refused, never dropped") {
    Vector(
      "Honestly, which researchers have the most distinct coauthors?",
      "Which researchers really have the most distinct coauthors?",
      "Which researchers have the most distinct coauthors lately?",
      "Which researchers not in graph mining have the most distinct coauthors?",
      "Which researchers with over 50 papers have the most distinct coauthors?",
      "Which researchers have the most distinct coauthors? Only those from industry.",
      "Which researchers have the most distinct coauthors? Show their salaries."
    ).foreach { q =>
      refusedUnaccounted(plan(q), q)
      neverUnfilteredVerified(q)
    }
    // The refusal repeats none of the question's words that were not read.
    Vector("Honestly", "really", "lately", "industry", "salaries").foreach(w =>
      assert(!QueryPlanner.UnaccountedWordsMessage.contains(w), w)
    )
  }

  // ---- No regression ----

  test("R9-10: plain rankings stay unfiltered rankings") {
    Vector(
      "Please rank researchers by distinct coauthors",
      "Which researcher has the most distinct coauthors?",
      "Who are the top researchers by distinct coauthors?",
      "Who are the most prolific researchers?"
    ).foreach { q =>
      assertEquals(PlanGrammar.unaccountedWords(q), Vector(), q)
      assertEquals(filtersOf(q), Vector(), q)
      val r = ask(q)
      floor(r)
      assert(ranks(r).nonEmpty, q)
      assert(
        assertions(r)
          .filter(_.predicate == ClaimPredicate.RankPosition)
          .forall(_.eligibilityFilters.isEmpty),
        q
      )
    }
  }

  test("R9-10: already supported filtered forms stay filtered, the benchmark wording too") {
    Vector(
      "Which researchers have the most distinct coauthors in stream processing?" ->
        (PlanParameters.Topic -> "stream processing"),
      "Which researchers at Eastlake Institute have the most distinct coauthors?" ->
        (PlanParameters.Institution -> "Eastlake Institute"),
      "Which researchers have the most publications published in Journal of Data Systems?" ->
        (PlanParameters.Venue -> "Journal of Data Systems"),
      "Please rank graph mining researchers by distinct coauthors" ->
        (PlanParameters.Topic -> "graph mining"),
      "Which researchers working in graph mining have the most distinct coauthors?" ->
        (PlanParameters.Topic -> "graph mining"),
      "Which researchers have the most distinct coauthors, only counting papers in graph mining?" ->
        (PlanParameters.Topic -> "graph mining"),
      ("Which ten researchers have the broadest coauthorship networks in graph mining since 2016, " +
        "which of them have published papers with the largest author teams, and which of them " +
        "are most important for connecting otherwise separate collaboration communities? Show " +
        "direct collaboration counts, shortest-path or bridge evidence, representative papers, " +
        "topics, institutions, and uncertainty in researcher identity resolution.") ->
        (PlanParameters.Topic -> "graph mining")
    ).foreach { (q, f) =>
      assertEquals(PlanGrammar.unaccountedWords(q), Vector(), q)
      assert(plan(q).isRight, s"$q: ${plan(q)}")
      assertEquals(filtersOf(q), Vector(f), q)
    }
    // An evidence request word in the ranking sentence itself is not accounted for.
    val q = "Which representative researchers with evidence have the most distinct coauthors?"
    assert(PlanGrammar.unaccountedWords(q).contains("evidence"))
  }

  // ---- LLM-planner path ----

  private def llmPlan(steps: String) =
    s"""{"schemaId":"query-plan-v1","steps":[$steps],"requiresFilterRestrictedMetric":false}"""

  private def ranking(extra: String = "") = llmPlan(
    s"""{"operation":"RESEARCHER_RANKING","parameters":{"metric":"DISTINCT_COAUTHOR_COUNT","limit":"10"$extra}}"""
  )

  private def planLlm(q: String, json: String) =
    new QueryPlanner(
      windows,
      RuntimeBudgets(),
      Some(new LlmPlanner(new ScriptedTransport(Vector(ok(json))), 2, 500))
    ).plan(q, TraceId, prov)

  test("R9-10 LLM path: a post-nominal question needs a plan that carries its filter") {
    val q = "Give me information regarding researchers from graph mining"
    assert(PlanGrammar.parse(q, 10, 3).isEmpty, "the grammar does not parse the question")
    // The plan carrying the question's topic is accepted (R9-9 acceptance kept).
    val accepted = planLlm(q, ranking(""","topic":"graph mining""""))
    assertEquals(accepted.map(_.param(PlanParameters.Topic)), Right(Some("graph mining")))
    assertEquals(accepted.map(_.plan.plannerVersion), Right(RuntimeArtifacts.LlmPlannerVersion))
    // An unfiltered plan, or a plan with a part of the topic, is refused.
    Vector(ranking(), ranking(""","topic":"mining"""")).foreach { json =>
      assertEquals(
        planLlm(q, json).left.map(e => (e.code, e.message)),
        Left(("UNSUPPORTED_OPERATION", QueryPlanner.MissingFilterPlanMessage)),
        json
      )
    }
  }

  test("R9-10 LLM path: an unaccounted qualifier the plan does not carry refuses the ranking") {
    val q = "Give me information regarding researchers working at universities"
    assert(PlanGrammar.parse(q, 10, 3).isEmpty, "the grammar does not parse the question")
    refusedUnaccounted(planLlm(q, ranking()), q)
    // A plan that carries the qualifier's text as its filter accounts for it.
    val w = "Give me information regarding researchers with patents"
    refusedUnaccounted(planLlm(w, ranking()), w)
    assertEquals(
      planLlm(w, ranking(""","topic":"patents"""")).map(_.param(PlanParameters.Topic)),
      Right(Some("patents"))
    )
    // Every clause that names the ranked population is read, wherever it is in the question.
    // R10-1R (F1): without "ranked", since "ranked by coauthors" is now a grammar ranking (the
    // bare metric noun after "by" is read), so the question would not reach the LLM path.
    val z = "zzz, graph mining researchers by coauthors with patents"
    assert(PlanGrammar.parse(z, 10, 3).isEmpty, "the grammar does not parse the question")
    refusedUnaccounted(planLlm(z, ranking(""","topic":"graph mining"""")), z)
    // A framing clause without a population noun is not read on this path (RAG.md 13.11).
    val g = "zzz, graph mining researchers by coauthors"
    assert(PlanGrammar.parse(g, 10, 3).isEmpty, "the grammar does not parse the question")
    assertEquals(
      planLlm(g, ranking(""","topic":"graph mining"""")).map(_.param(PlanParameters.Topic)),
      Right(Some("graph mining"))
    )
  }

  test("R9-10 LLM path: R9-9 acceptance of the question's filter is kept") {
    Vector(
      "Give me information regarding graph mining researchers",
      "Give me information regarding researchers in graph mining",
      "Give me details concerning graph mining scholars",
      "Give me information regarding graph mining"
    ).foreach { q =>
      assertEquals(
        planLlm(q, ranking(""","topic":"graph mining"""")).map(_.param(PlanParameters.Topic)),
        Right(Some("graph mining")),
        q
      )
    }
  }
}
