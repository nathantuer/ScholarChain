package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*

/** R10-1R item 1 (F1; D10-D8, G9-10): a metric named after "by" is never dropped. */
class ByMetricNounSuite extends FunSuite with EntryGateHelpers with WorkflowHelpers {

  import CollaborationMetric as M

  test("F1: a bare metric noun after 'by' is the ranking metric, with the fixed note") {
    Vector(
      "Which researchers have the most distinct coauthors by publications?",
      "Which researchers have the most distinct coauthors by papers?",
      "Which researchers have the most distinct coauthors by their papers?"
    ).foreach { q =>
      assertEquals(metricOf(q), Some(M.PublicationCount.wire), q)
      assertEquals(
        plan(q).map(_.metricNote),
        Right(Some(QueryPlanner.byMetricNote(M.PublicationCount, Vector(M.DistinctCoauthorCount)))),
        q
      )
    }
  }

  test("F1: the bare forms of every other ranking metric are read after 'by'") {
    Vector(
      "Please rank researchers by publications" -> M.PublicationCount,
      "Please rank researchers by papers" -> M.PublicationCount,
      "Please rank researchers by coauthors" -> M.DistinctCoauthorCount,
      "Please rank researchers by collaborators" -> M.DistinctCoauthorCount,
      "Please rank researchers by joint publications" -> M.WeightedDegree,
      "Please rank researchers by teams" -> M.MaximumCoauthorsOnOnePaper,
      "Please rank researchers by occurrences" -> M.TotalCoauthorOccurrences,
      "Please rank researchers by core" -> M.Coreness,
      "Please rank researchers by brokerage" -> M.BridgeScore
    ).foreach { (q, m) =>
      assertEquals(metricOf(q), Some(m.wire), s"$q: ${plan(q)}")
      assertEquals(plan(q).map(_.metricNote), Right(None), q)
    }
  }

  test("F1: two 'by' metrics, bare or not, are refused with fixed text") {
    Vector(
      "Which researchers rank highest by publications and by distinct coauthors?",
      "Which researchers rank highest by distinct coauthors and by publications?",
      "Please rank researchers by papers and coauthors",
      "Please rank researchers by coauthors, then by papers"
    ).foreach { q =>
      // "then" is not a lexicon word, so the residue gate may refuse first; both are fixed text.
      refused(q, QueryPlanner.TwoByMetricsMessage, QueryPlanner.UnaccountedWordsMessage)
      assert(plan(q).left.exists(e => !e.message.contains("publications")), q)
    }
  }

  test("F1: a metric noun is never accepted by the residue check outside a metric phrase") {
    Vector(
      "Which researchers have the most distinct coauthors with publications?",
      "Which researchers have the most distinct coauthors and papers?",
      "Which researchers have the most distinct coauthors, coreness included?"
    ).foreach(q =>
      refused(
        q,
        QueryPlanner.UnaccountedWordsMessage,
        QueryPlanner.PopulationQualifierMessage,
        QueryPlanner.SeveralMetricsMessage
      )
    )
    assertEquals(
      PlanGrammar.unaccountedWords(
        "Which researchers have the most distinct coauthors and papers?"
      ),
      Vector("papers")
    )
    // Whatever follows "by" must be read as a metric; anything else leaves "by" unaccounted.
    assertEquals(
      PlanGrammar.unaccountedWords("Which researchers have the most distinct coauthors by count?"),
      Vector("by")
    )
  }

  test("F1 controls: metric nouns in a context that is not a ranking key still plan") {
    Vector(
      "Which researchers have the most distinct coauthors, only counting papers in distributed systems?",
      "Which researchers have the most coauthors counting only papers in the topic databases?",
      "Which researchers have the highest average number of coauthors per paper?",
      "Which researchers have published the most papers?"
    ).foreach(q => assert(plan(q).isRight, s"$q: ${plan(q)}"))
  }

  test("F1 end to end: 'by publications' ranks by publication count and shows the note") {
    val r = ask("Which researchers have the most distinct coauthors by publications?")
    floor(r)
    val note = QueryPlanner.byMetricNote(M.PublicationCount, Vector(M.DistinctCoauthorCount))
    assert(r.answer.uncertainty.exists(_.contains(note)), r.answer.uncertainty)
    assertEquals(ranks(r), ranks(ask("Which researchers rank highest by the number of papers?")))
  }
}

/** R10-1R item 2 (F2): no refusal message contains question text. */
class RefusalEchoSuite extends FunSuite with EntryGateHelpers {

  test("F2: the uninterpretable-filter refusal is fixed text") {
    Vector(
      "Which researchers have the most distinct coauthors in graph communities?",
      "How many coauthors does Alice Archer have in community paths?"
    ).foreach { q =>
      refused(q, QueryPlanner.UninterpretableFilterMessage)
      assert(plan(q).left.exists(e => !e.message.contains("communit")), q)
    }
  }

  test("F2: on a ranking question with quoted text the quoted-text gate decides the message") {
    Vector(
      "Which 'graph mining' researchers have the most distinct coauthors?",
      "Which ‘graph mining’ researchers have the most distinct coauthors?"
    ).foreach { q =>
      refused(q, QueryPlanner.QuotedTextMessage)
      assert(plan(q).left.exists(e => !e.message.contains("mining")), q)
    }
  }

  test("F2: limit and year refusals repeat no number of the question") {
    val big = plan("Which 500 researchers have the most distinct coauthors?")
    assertEquals(big.left.map(_.code), Left("LIMIT_OUT_OF_RANGE"))
    assert(big.left.exists(e => !e.message.contains("500")), big)
    val empty = plan("How many coauthors does Alice Archer have since 2024 until 2017?")
    assertEquals(empty.left.map(_.code), Left("WINDOW_NOT_COMPUTED"))
    assert(empty.left.exists(e => !e.message.contains("2024") && !e.message.contains("2017")))
    val uncovered = plan("How many coauthors does Alice Archer have since 1950?")
    assertEquals(uncovered.left.map(_.code), Left("WINDOW_NOT_COMPUTED"))
    assert(uncovered.left.exists(e => !e.message.contains("1950")), uncovered)
  }
}

/** R10-1R item 4 (R2; L9-7): a supplied LLM planner is refused, whatever the settings say. */
class SuppliedLlmPlannerSuite extends FunSuite {

  private def llmPlanner =
    new LlmPlanner(new ScriptedTransport(Vector(RuntimeTestSupport.ok("{}"))), 2, 500)

  test("R2: create and the constructor refuse a planner holding an LLM planner, typed") {
    Vector(SynthesisMode.Offline, SynthesisMode.Live).foreach { m =>
      val fx = build()
      val stages = OfflineRuntime.stages(fx, RuntimeSettings(), None)
      val planner = new QueryPlanner(fx.windows, RuntimeBudgets(), Some(llmPlanner))
      assert(planner.holdsLlmPlanner)
      // llmPlannerEnabled = false: the flag says nothing about the supplied planner.
      val s =
        if (m == SynthesisMode.Offline) RuntimeSettings()
        else
          RuntimeSettings(
            mode = SynthesisMode.Live,
            bedrock = Some(BedrockSettings("example-model", "eu-west-1", 100, 0.0, 10))
          )
      assertEquals(
        RuntimeWorkflow.create(s, stages, DeterministicSynthesizer, planner),
        Left(RuntimeWorkflow.LlmPlannerSuppliedError)
      )
      val thrown = intercept[RuntimeConfigException](
        new RuntimeWorkflow(s, stages, DeterministicSynthesizer, planner)
      )
      assertEquals(thrown.error.code, RuntimeSettings.LlmPlannerDisabledCode)
      assertEquals(thrown.error, RuntimeWorkflow.LlmPlannerSuppliedError)
    }
  }

  test("R2 (R10-2R MIN-1): the test-only scripted wiring keeps the scripted planner offline only") {
    val fx = build()
    assert(
      scala.util
        .Try(OfflineRuntime.scriptedLlmWorkflow(fx, llmPlanner, RuntimeSettings()))
        .isSuccess
    )
    val live = RuntimeSettings(
      mode = SynthesisMode.Live,
      bedrock = Some(BedrockSettings("example-model", "eu-west-1", 100, 0.0, 10))
    )
    val thrown = intercept[RuntimeConfigException](
      OfflineRuntime.scriptedLlmWorkflow(fx, llmPlanner, live)
    )
    assertEquals(thrown.error, RuntimeWorkflow.LlmPlannerSuppliedError)
  }

  test("R10-2R MIN-1: the public offline wiring takes no LLM planner (type-level)") {
    // The sixth parameter of OfflineRuntime.workflow has the type None.type: no planner fits.
    assert(
      compileErrors(
        "OfflineRuntime.workflow(build(), RuntimeSettings(), None, DeterministicSynthesizer, " +
          "RuntimeClock.System, Some(llmPlanner))"
      ).nonEmpty
    )
    assert(
      compileErrors("OfflineRuntime.workflow(build(), noLlmPlanner = Some(llmPlanner))").nonEmpty
    )
    // The public wiring holds the grammar planner only and still accepts None positionally.
    val wf = OfflineRuntime.workflow(
      build(),
      RuntimeSettings(),
      None,
      DeterministicSynthesizer,
      RuntimeClock.System,
      None
    )
    assert(wf.run("Who is Alice Archer?", TraceId).isRight)
  }

  test("R2 control: a planner without an LLM planner is accepted by create") {
    val fx = build()
    val stages = OfflineRuntime.stages(fx, RuntimeSettings(), None)
    val planner = new QueryPlanner(fx.windows, RuntimeBudgets())
    assert(!planner.holdsLlmPlanner)
    assert(
      RuntimeWorkflow.create(RuntimeSettings(), stages, DeterministicSynthesizer, planner).isRight
    )
  }
}
