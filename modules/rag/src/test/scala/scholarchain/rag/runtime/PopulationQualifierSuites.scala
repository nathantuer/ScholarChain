package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*
import scholarchain.rag.runtime.RuntimeTestSupport.ok

/**
 * R9-8 (R-P9-4 MAJOR-1, MINOR-1, NIT-1; safeguard 1, T9 D1): in a ranking question a phrase that
 * qualifies the ranked population is applied as the eligibility filter or the question is refused,
 * whatever the noun; it is never dropped into an unfiltered ranking. An LLM plan must carry the
 * filter the question states.
 */
class PopulationQualifierSuite extends FunSuite with WorkflowHelpers {

  private val windows = Vector(Early, Late, Whole)
  private val prov = RuntimeProvenance(TraceId, fixture.graphRunId)
  private def plan(q: String) = new QueryPlanner(windows, RuntimeBudgets()).plan(q, TraceId, prov)

  private def neverUnfilteredVerified(q: String): Unit =
    fresh().run(q, TraceId) match {
      case Left(_) => ()
      case Right(r) =>
        floor(r)
        assertEquals(ranks(r), Vector(), q)
        assertNotEquals(r.answer.verificationStatus, VerificationStatus.Verified, q)
    }

  test("R9-8: singular and further recognised nouns read the pre-nominal phrase as the TOPIC") {
    Vector(
      "Which graph mining researcher has the most distinct coauthors?",
      "Which graph mining experts have the most distinct coauthors?",
      "Rank graph mining scholars by distinct coauthors",
      "Which graph mining academic has the most distinct coauthors?",
      "Which graph mining person has the most distinct coauthors?",
      "Who is the graph mining author with the most distinct coauthors?"
    ).foreach { q =>
      val r = plan(q)
      assert(r.isRight, s"$q: $r")
      assertEquals(r.toOption.get.ops.headOption, Some(QueryOperation.ResearcherRanking), q)
      assertEquals(r.toOption.get.param(PlanParameters.Topic), Some("graph mining"), q)
      neverUnfilteredVerified(q)
    }
    // Read exactly like the in-form.
    assertEquals(
      plan("Which graph mining researcher has the most distinct coauthors?").map(_.plan.steps),
      plan("Which researchers in graph mining have the most distinct coauthors?").map(_.plan.steps)
    )
  }

  test(
    "R9-8: an unconsumed qualifier of any other noun is refused with fixed text, never dropped"
  ) {
    val questions = Vector(
      "Which graph mining folks have the most distinct coauthors?",
      "Which graph mining practitioner has the most distinct coauthors?",
      "Rank database engineers by distinct coauthors",
      "Top 5 stream processing specialists by distinct coauthors",
      "Which biologists have the most distinct coauthors?",
      "Who are the most prolific graph mining folks?",
      "Which of the stream processing engineers has the most distinct coauthors?",
      "Who has the most distinct coauthors among graph mining folks?",
      "Please rank the leading database people-watchers by distinct coauthors"
    )
    questions.foreach { q =>
      val r = plan(q)
      assertEquals(
        r.left.map(e => (e.code, e.reasonCode, e.message)),
        Left(
          (
            "UNSUPPORTED_OPERATION",
            Some(AnswerReasonCode.UnsupportedOperation),
            QueryPlanner.PopulationQualifierMessage
          )
        ),
        q
      )
      neverUnfilteredVerified(q)
    }
    // The refusal names none of the question's words.
    assert(!QueryPlanner.PopulationQualifierMessage.contains("folks"))
  }

  test("R9-8: the population check reads every recognised noun phrase without a list") {
    // Directly: the unconsumed subject words, for an unlisted noun, singular or plural.
    assertEquals(
      PlanGrammar.populationQualifiers("Which graph mining folk has the most coauthors?", true),
      Vector("graph mining folk")
    )
    assertEquals(
      PlanGrammar.populationQualifiers("Which researchers have the most coauthors?", true),
      Vector()
    )
    // A topic read as a filter is consumed, so nothing is left over.
    assertEquals(
      PlanGrammar
        .populationQualifiers("Which graph mining researchers have the most coauthors?", true),
      Vector()
    )
    // Without a subject head, the start of a grammar ranking question is the subject.
    assertEquals(
      PlanGrammar.populationQualifiers("Graph mining folks with the most distinct coauthors", true),
      Vector("Graph mining folks")
    )
  }

  test("R9-8: structural rankings stay unfiltered (no regression), the benchmark wording too") {
    Vector(
      "Please rank researchers by distinct coauthors",
      "Who are the top researchers by distinct coauthors?",
      "Which researcher has the most distinct coauthors?",
      "Which researchers have the most distinct coauthors?",
      "Which 3 researchers have the most distinct coauthors?",
      "Which 3 researchers have the strongest repeated collaboration?",
      "Which researchers are the strongest bridges between communities?",
      "Who has the most distinct coauthors?",
      "Who is the researcher with the most distinct coauthors?",
      "Which author has the most publications?",
      "Rank the researchers by distinct coauthors",
      "Who are the most prolific researchers?",
      "Researchers with the most distinct coauthors",
      "Which ten researchers have the broadest coauthorship networks in stream processing since " +
        "2016, which of them have published papers with the largest author teams, and which of " +
        "them are most important for connecting otherwise separate collaboration communities?"
    ).foreach { q =>
      val r = plan(q)
      assert(r.isRight, s"$q: $r")
      assertEquals(r.toOption.get.ops.headOption, Some(QueryOperation.ResearcherRanking), q)
    }
    Vector(
      "Please rank researchers by distinct coauthors",
      "Who are the top researchers by distinct coauthors?",
      "Which researcher has the most distinct coauthors?"
    ).foreach { q =>
      assertEquals(PlanGrammar.FilterKeys.flatMap(k => plan(q).toOption.get.param(k)), Vector(), q)
      val r = ask(q)
      floor(r)
      assert(ranks(r).nonEmpty, q)
    }
    // Filters that are applied stay applied.
    Vector(
      "Which researchers have the most distinct coauthors in stream processing?",
      "Which researchers at Eastlake Institute have the most distinct coauthors?",
      "Which researchers have the most publications published in Journal of Data Systems?"
    ).foreach(q => assert(plan(q).isRight, s"$q: ${plan(q)}"))
  }

  // MINOR-1: the LLM-planner path.
  private def llmPlan(steps: String) =
    s"""{"schemaId":"query-plan-v1","steps":[$steps],"requiresFilterRestrictedMetric":false}"""

  private val unfilteredRanking = llmPlan(
    """{"operation":"RESEARCHER_RANKING","parameters":{"metric":"DISTINCT_COAUTHOR_COUNT","limit":"5"}}"""
  )

  private def llmPlanner(json: String) =
    new LlmPlanner(new ScriptedTransport(Vector(ok(json))), 2, 500)

  test("R9-8 MINOR-1: an LLM ranking plan without the question's filter is refused") {
    val q = "Give me information regarding graph mining researchers"
    assert(PlanGrammar.parse(q, 10, 3).isEmpty, "the grammar does not parse the question")
    val t = new ScriptedTransport(Vector(ok(unfilteredRanking)))
    val r = new QueryPlanner(windows, RuntimeBudgets(), Some(new LlmPlanner(t, 2, 500)))
      .plan(q, TraceId, prov)
    assertEquals(t.calls, 1, "the LLM planner is asked")
    assertEquals(
      r.left.map(e => (e.code, e.message)),
      Left(("UNSUPPORTED_OPERATION", QueryPlanner.MissingFilterPlanMessage))
    )
    // End to end through the workflow: refused, never a VERIFIED unfiltered ranking.
    val wf = OfflineRuntime.scriptedLlmWorkflow(
      build(),
      llmPlanner(unfilteredRanking),
      RuntimeSettings(),
      None,
      DeterministicSynthesizer,
      RuntimeClock.fixed(Now)
    )
    wf.run(q, TraceId) match {
      case Left(e) => assertEquals(e.message, QueryPlanner.MissingFilterPlanMessage)
      case Right(res) => fail(s"answered: ${res.answer.verificationStatus} ${ranks(res)}")
    }
  }

  test("R9-8 MINOR-1: the LLM plan must carry the question's filter with the same text") {
    // R10-1R (F1): without "ranked", since "ranked by coauthors" is now a grammar ranking.
    val q = "zzz, graph mining researchers by coauthors"
    assert(PlanGrammar.parse(q, 10, 3).isEmpty, "the grammar does not parse the question")
    def withTopic(t: String) = llmPlan(
      s"""{"operation":"RESEARCHER_RANKING","parameters":{"metric":"DISTINCT_COAUTHOR_COUNT","limit":"5","topic":"$t"}}"""
    )
    def planLlm(json: String) =
      new QueryPlanner(windows, RuntimeBudgets(), Some(llmPlanner(json))).plan(q, TraceId, prov)
    assertEquals(
      planLlm(withTopic("graph mining")).map(_.param(PlanParameters.Topic)),
      Right(Some("graph mining")),
      planLlm(withTopic("graph mining")).left.map(_.message)
    )
    assertEquals(
      planLlm(withTopic("Graph Mining")).map(_.plan.plannerVersion),
      Right(RuntimeArtifacts.LlmPlannerVersion)
    )
    assert(
      planLlm(unfilteredRanking).left.exists(_.message == QueryPlanner.MissingFilterPlanMessage)
    )
    // A filter that is a part of the question's topic is not the question's filter.
    assert(
      planLlm(withTopic("mining")).left.exists(_.message == QueryPlanner.MissingFilterPlanMessage)
    )
    // An in-form filter, too.
    val inForm = "zzz, researchers in stream processing, by coauthors"
    assert(PlanGrammar.parse(inForm, 10, 3).isEmpty, "the grammar does not parse the question")
    assert(
      new QueryPlanner(windows, RuntimeBudgets(), Some(llmPlanner(unfilteredRanking)))
        .plan(inForm, TraceId, prov)
        .left
        .exists(_.message == QueryPlanner.MissingFilterPlanMessage)
    )
  }

  Vector(
    "Give me information regarding graph mining researchers",
    "Give me information regarding researchers in graph mining",
    "Give me details concerning graph mining scholars"
  ).foreach { q =>
    test(s"R9-9: the LLM plan carrying the question's topic is accepted for '$q'") {
      def withTopic(t: String) = llmPlan(
        s"""{"operation":"RESEARCHER_RANKING","parameters":{"metric":"DISTINCT_COAUTHOR_COUNT","limit":"10","topic":"$t"}}"""
      )
      def planLlm(json: String) =
        new QueryPlanner(windows, RuntimeBudgets(), Some(llmPlanner(json))).plan(q, TraceId, prov)
      assert(PlanGrammar.parse(q, 10, 3).isEmpty, "the grammar does not parse the question")
      val accepted = planLlm(withTopic("graph mining"))
      assertEquals(accepted.map(_.param(PlanParameters.Topic)), Right(Some("graph mining")))
      assertEquals(accepted.map(_.plan.plannerVersion), Right(RuntimeArtifacts.LlmPlannerVersion))
      assertEquals(
        planLlm(withTopic("Graph  Mining")).map(_.param(PlanParameters.Topic)),
        Right(Some("Graph  Mining"))
      )
      // Still refused: no filter, or a different filter (a part of the topic).
      Vector(unfilteredRanking, withTopic("mining")).foreach { json =>
        assertEquals(
          planLlm(json).left.map(e => (e.code, e.message)),
          Left(("UNSUPPORTED_OPERATION", QueryPlanner.MissingFilterPlanMessage)),
          json
        )
      }
      // A topic that is not in the question is refused (ungrounded, MINOR-A).
      assertEquals(
        planLlm(withTopic("stream processing")).left.map(_.code),
        Left("UNSUPPORTED_OPERATION")
      )
      // The filter is applied end to end: every rank carries the topic filter.
      val wf = OfflineRuntime.scriptedLlmWorkflow(
        build(),
        llmPlanner(withTopic("graph mining")),
        RuntimeSettings(),
        None,
        DeterministicSynthesizer,
        RuntimeClock.fixed(Now)
      )
      wf.run(q, TraceId) match {
        case Left(e) => fail(s"refused: ${e.message}")
        case Right(res) => assertEquals(res.plan.param(PlanParameters.Topic), Some("graph mining"))
      }
    }
  }

  test("R9-9: the grammar path still reads the uncut pre-nominal phrase") {
    // The connector cut is used only by the LLM-plan check; the grammar's own reading of the
    // whole pre-nominal phrase is unchanged.
    val q = "Which information regarding graph mining researchers have the most distinct coauthors?"
    val r = new QueryPlanner(windows, RuntimeBudgets()).plan(q, TraceId, prov)
    assertEquals(
      r.map(_.param(PlanParameters.Topic)),
      Right(Some("information regarding graph mining"))
    )
    assertEquals(r.map(_.plan.plannerVersion), Right(RuntimeArtifacts.GrammarPlannerVersion))
  }

  test("R9-8 MINOR-1: an LLM ranking plan for an unconsumed population qualifier is refused") {
    val q = "zzz which graph mining folks ranked by coauthors"
    val r = new QueryPlanner(windows, RuntimeBudgets(), Some(llmPlanner(unfilteredRanking)))
      .plan(q, TraceId, prov)
    assertEquals(r.left.map(_.message), Left(QueryPlanner.PopulationQualifierMessage))
  }

  test(
    "R9-8 NIT-1: the undecided-identity note quotes a mention only as it occurs in the question"
  ) {
    val st = OfflineRuntime.stages(
      RepairFixtures.withIdentityStatus(C, "SINGLETON_UNDECIDED"),
      RuntimeSettings(),
      None
    )
    def note(mention: String, question: Option[String]) =
      st.resolver.resolve(mention, Whole, prov, question).toOption.get._2.notes.mkString
    val q = "How many distinct coauthors does Carol Chen have?"
    assert(note("Carol Chen", Some(q)).startsWith("The name \"Carol Chen\" matches one researcher"))
    // A spelling that differs from the question (case, whitespace) is not echoed.
    Vector("carol  CHEN", "Carol Chen").foreach { m =>
      val n = note(m, Some("How many distinct coauthors does she have?"))
      assert(n.startsWith("A requested researcher name matches one researcher"), n)
      assert(!n.contains(s"\"$m\""), n)
    }
    assert(note("carol  CHEN", None).startsWith("A requested researcher name"))
  }
}
