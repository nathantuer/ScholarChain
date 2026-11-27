package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*
import scholarchain.storage.repo.{
  EntityLink,
  EntityLinkCache,
  IdempotentOutcome,
  KeyValueOps,
  LinkKind,
  QuerySessions
}
import scholarchain.storage.testkit.{FakeKeyValueTable, RuntimeFixture}

/**
 * R10-2R item 1 (MAJ-1; L9-4, G9-10): in a ranking question every preposition or determiner-led
 * phrase outside a consumed span is a qualifier unless it stands on the positional allowlist
 * (RAG.md section 13.11), and `top`/`leading` with a number is a limit only in the limit position.
 */
class PrepositionQualifierSuite extends FunSuite with EntryGateHelpers with WorkflowHelpers {

  private val Qualifier = QueryPlanner.PopulationQualifierMessage

  /** The reviewer's four forms (R-P10-1 MAJ-1). */
  private val ReviewerForms = Vector(
    "Which researchers have the most distinct coauthors from the top authors?",
    "Which researchers, from the top authors, have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors from our network?",
    "Which researchers have the most distinct coauthors from top 5 authors?"
  )

  /** Variants: each question and the qualifier word it must report. */
  private val Variants = Vector(
    "Which researchers have the most distinct coauthors through the top authors?" -> "through",
    "Which researchers have the most distinct coauthors across the top authors?" -> "across",
    "Which researchers have the most distinct coauthors as the top authors?" -> "as",
    "Which researchers have the most distinct coauthors like the top authors?" -> "like",
    "Which researchers have the most distinct coauthors into the top authors?" -> "into",
    "Which researchers have the most distinct coauthors across our network?" -> "our",
    "Which of my researchers have the most distinct coauthors?" -> "my",
    "Which researchers have the most distinct coauthors before the top authors?" -> "before",
    "Which researchers have the most distinct coauthors after the top authors?" -> "after",
    "Which researchers have the most distinct coauthors from my network?" -> "from",
    "Which researchers have the most distinct coauthors among top 5 authors?" -> "among",
    "Which researchers have the most distinct coauthors for the top authors?" -> "for",
    "Which researchers have the most distinct coauthors to the top authors?" -> "to",
    "Which researchers have the most distinct coauthors of the top authors?" -> "of"
  )

  test("MAJ-1: the reviewer's four forms are refused with fixed text") {
    ReviewerForms.foreach { q =>
      assert(PlanGrammar.unparsedQualifiers(q).contains("from"), q)
      refused(q, Qualifier)
    }
  }

  test("MAJ-1: 'top 5' after a preposition is not a limit") {
    val q = "Which researchers have the most distinct coauthors from top 5 authors?"
    val parsed = PlanGrammar.parse(q, 10, 3)
    assertEquals(parsed.flatMap(_.statedLimit), None)
    assertEquals(
      parsed.flatMap(_.steps.headOption).flatMap(_.parameters.get(PlanParameters.Limit)),
      Some("10")
    )
    assert(PlanGrammar.unparsedQualifiers(q).contains("top"), q)
    Vector(
      "Which researchers have the most distinct coauthors from the top 5 authors?",
      "Which researchers have the most distinct coauthors among the leading 5 authors?"
    ).foreach { x =>
      assertEquals(PlanGrammar.parse(x, 10, 3).flatMap(_.statedLimit), None, x)
      refused(x, Qualifier)
    }
  }

  test("MAJ-1: preposition and determiner variants are refused, each word reported") {
    Variants.foreach { (q, word) =>
      assert(PlanGrammar.unparsedQualifiers(q).contains(word), s"$q: $word")
      refused(q, Qualifier)
    }
  }

  test("MAJ-1 end to end: no form gives a ranking, and the refusal repeats no question word") {
    (ReviewerForms ++ Variants.map(_._1)).foreach { q =>
      val r = fresh().run(q, TraceId)
      assertEquals(r.left.map(_.message), Left(Qualifier), q)
      Vector("top authors", "network", "authors").foreach(w =>
        assert(r.left.exists(e => !e.message.contains(w)), s"$q echoes $w")
      )
    }
  }

  test("MAJ-1 allowlist: a year after a time preposition, 'in terms of', a metric after 'by'") {
    Vector(
      "Which researchers have the most distinct coauthors since 2015?",
      "Which researchers have the most distinct coauthors from 2015 to 2019?",
      "Which researchers have the most distinct coauthors from 2015 until 2019?",
      "Which researchers have the most distinct coauthors between 2015 and 2019?",
      "Which researchers have the most distinct coauthors before 2020?",
      "Which researchers have the most distinct coauthors after 2015?",
      "Which researchers have the most distinct coauthors through 2020?",
      "Which researchers have the most distinct coauthors in 2018?",
      "Which researchers have the most distinct coauthors during w2021-2026?",
      "Which researchers rank highest in terms of distinct coauthors?",
      "Rank researchers by their publications",
      "Which top 5 researchers have the most distinct coauthors?",
      "Which researchers have the most distinct coauthors, only counting papers in databases?",
      "Which researchers with the largest author teams rank highest?"
    ).foreach(q => assertEquals(PlanGrammar.unparsedQualifiers(q), Vector(), q))
  }

  test("MAJ-1 allowlist: the ranking wording of the T9 benchmark keeps planning") {
    Vector(
      "Which 3 researchers have the most distinct coauthors?",
      "Which 3 researchers have the strongest repeated collaboration?",
      "Which researchers are the strongest bridges between communities?",
      "Which researchers have the most distinct coauthors in stream processing?",
      "Which researchers have the most publications published in Journal of Data Systems?",
      "Which researchers at Eastlake Institute have the most distinct coauthors?",
      "Which researchers have the most distinct coauthors, only counting papers in graph mining?",
      "Which ten researchers have the broadest coauthorship networks in stream processing since " +
        "2015, which of them have published papers with the largest author teams, and which of " +
        "them are most important for connecting otherwise separate collaboration communities?",
      "Which ten researchers have the broadest coauthorship networks in graph mining since 2015, " +
        "which of them have published papers with the largest author teams, and which of them " +
        "are most important for connecting otherwise separate collaboration communities? Show " +
        "direct collaboration counts, shortest-path or bridge evidence, representative papers, " +
        "topics, institutions, and uncertainty in researcher identity resolution."
    ).foreach { q =>
      assertEquals(PlanGrammar.unparsedQualifiers(q), Vector(), q)
      assertEquals(PlanGrammar.unaccountedWords(q), Vector(), q)
    }
  }

  test("MAJ-1: a limit stands only directly before the population noun") {
    def limit(q: String) = PlanGrammar.parse(q, 10, 3).flatMap(_.statedLimit)
    assertEquals(limit("Which top 5 researchers have the most distinct coauthors?"), Some(5))
    assertEquals(limit("Which five researchers have the most distinct coauthors?"), Some(5))
    assertEquals(limit("Top 5 graph mining scientists by distinct coauthors"), Some(5))
    assertEquals(limit("Show the top 3 experts by distinct coauthors"), Some(3))
    // Documented over-refusal (G9-10): "top N" without the population noun after it.
    val q = "Rank the top 3 by distinct coauthors"
    assertEquals(limit(q), None)
    refused(q, Qualifier)
  }
}

/** R10-2R item 2 (MAJ-2; D10-D5): a retrieval mode is recorded only when a read was issued. */
class RetrievalModeSuite extends FunSuite with WorkflowHelpers with RecordHelpers {

  private val SemanticOnly = "Explain the research on graph mining topics"

  test("MAJ-2: a semantic-only, name-free question records no deterministic-graph mode") {
    val r = ask(SemanticOnly)
    assert(r.plan.steps.forall(_.operation == QueryOperation.SemanticExplanation), r.plan.steps)
    assert(!r.trace.retrievalModes.values.contains(ExecutionTracing.GraphMode), r.trace)
    // No retrieval at all ran (no semantic stage is configured): nothing is recorded.
    assertEquals(r.trace.retrievalModes, Traced.notApplicable[String])
  }

  test("MAJ-2: with the semantic stage, only the semantic mode is recorded") {
    val fx = build()
    val r = ask(
      SemanticOnly,
      wired(fx, OfflineRuntime.records(fx), Some(semanticStage(Right(context(None)))))
    )
    assertEquals(r.trace.retrievalModes, Traced.recorded(Vector(ExecutionTracing.SemanticMode)))
  }

  test("MAJ-2 controls: a ranking and a named question record the graph mode") {
    Vector(
      "Which 3 researchers have the most distinct coauthors?",
      "Who is Alice Archer?"
    ).foreach { q =>
      assertEquals(
        ask(q).trace.retrievalModes,
        Traced.recorded(Vector(ExecutionTracing.GraphMode)),
        q
      )
    }
  }

  test("MAJ-2: the read log counts reads only inside a run's scope") {
    val log = new ReadLog
    assertEquals(ReadLog.read(1), 1)
    assertEquals(log.issued, 0)
    ReadLog.within(log) {
      ReadLog.read(())
      ReadLog.read(())
    }
    ReadLog.read(())
    assertEquals(log.issued, 2)
  }
}

/** R10-2R item 4 (MIN-2): an audit conflict is accepted only for timing-only differences. */
class AuditConflictSuite extends FunSuite with WorkflowHelpers with RecordHelpers {

  private val Q = "Which 3 researchers have the most distinct coauthors?"

  private def sessions(fx: RuntimeFixture) =
    new QuerySessions(KeyValueOps(fx.sessionTable, fx.retrier), 300000L)

  test("MIN-2: a stored audit with other content is a typed AUDIT_NOT_PERSISTED, no answer") {
    val a = ask(Q).audit
    val fx = build()
    val other = a.copy(metricPolicyVersions = Map("graph-policy" -> "another-policy"))
    assertEquals(fx.audits.put(other).map(_.value), Right(IdempotentOutcome.Created))
    val r = wired(fx, OfflineRuntime.records(fx)).run(Q, TraceId)
    assertEquals(
      r.left.map(e => (e.code, e.message)),
      Left(("AUDIT_NOT_PERSISTED", "CONTENT_CONFLICT"))
    )
    // The stored audit is unchanged; no plan or answer is stored after the failed audit.
    assertEquals(fx.audits.get(a.queryId), Right(Some(other)))
    assertEquals(sessions(fx).plan(TraceId, a.queryId), Right(None))
    assertEquals(sessions(fx).answer(TraceId, a.answerId), Right(None))
  }

  test("MIN-2: a stored audit that differs only in timing and recordedAt is kept") {
    val a = ask(Q).audit
    val fx = build()
    val earlier = a.copy(
      stageLatencyMs = a.stageLatencyMs.map((k, _) => k -> 7L),
      totalLatencyMs = 99L,
      recordedAt = "2026-11-24T11:59:00Z"
    )
    assert(fx.audits.put(earlier).isRight)
    val r = ask(Q, wired(fx, OfflineRuntime.records(fx)))
    assertEquals(r.audit, a)
    assertEquals(fx.audits.get(a.queryId), Right(Some(earlier)))
    assertEquals(sessions(fx).answer(TraceId, r.answer.answerId), Right(Some(r.answer)))
  }

  test("MIN-2: sameExceptTiming ignores timing fields only") {
    val a = ask(Q).audit
    assert(RuntimeWorkflow.sameExceptTiming(a.copy(totalLatencyMs = 5L), a))
    assert(!RuntimeWorkflow.sameExceptTiming(a.copy(abstained = !a.abstained), a))
    assert(!RuntimeWorkflow.sameExceptTiming(a.copy(answerSha256 = "0" * 64), a))
  }
}

/** R10-2R item 5 (MIN-3): progress-callback time is off the run's budget clock. */
class SlowProgressSuite extends FunSuite with WorkflowHelpers with RecordHelpers {

  private val Q = "Explain the research of Alice Archer"

  /** A clock that advances only when `advance` is called. */
  private final class ManualClock {
    var nanos: Long = 0L
    def advance(ms: Long): Unit = nanos += ms * 1000000L
    val clock: RuntimeClock = RuntimeClock(() => nanos, () => Now)
  }

  private def run(slowMs: Long): WorkflowResult = {
    val fx = build()
    val c = new ManualClock
    val wf = wired(
      fx,
      OfflineRuntime.records(fx),
      Some(semanticStage(Right(context(Some(A))))),
      c.clock
    )
    wf.run(Q, TraceId, _ => c.advance(slowMs)) match {
      case Left(e) => fail(s"refused: $e")
      case Right(r) => r
    }
  }

  test("MIN-3: a callback slower than the total budget changes no status, reason or evidence") {
    val total = RuntimeBudgets().totalTimeoutMs
    val plain = run(0L)
    val slow = run(total * 2)
    assert(!slow.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded), slow.answer)
    assertEquals(slow.answer, plain.answer)
    assertEquals(slow.bundle, plain.bundle)
    assertEquals(slow.descriptiveContext, plain.descriptiveContext)
    assertEquals(slow.trace, plain.trace)
    assertEquals(slow.answer.verificationStatus, plain.answer.verificationStatus)
    assert(slow.trace.retrievalModes.values.contains(ExecutionTracing.SemanticMode))
    // Stage latencies never include the callback; the wall-clock total still does.
    assertEquals(slow.audit.stageLatencyMs, plain.audit.stageLatencyMs)
    assert(slow.audit.totalLatencyMs >= total * 2 * Stages.All.size, slow.audit.totalLatencyMs)
    assert(RuntimeWorkflow.sameExceptTiming(slow.audit, plain.audit))
  }

  test("MIN-3 control: the run's own time still counts against the budget") {
    val t = new StageTimer(RuntimeClock(() => 0L, () => Now), 10L)
    assertEquals(t.budgetElapsedMs, 0L)
    val c = new ManualClock
    val timer = new StageTimer(c.clock, 10L)
    c.advance(30L)
    timer.outsideBudget(c.advance(1000L))
    assertEquals((timer.elapsedMs, timer.budgetElapsedMs), (1030L, 30L))
  }
}

/** R10-2R item 7 (NIT-C): refusals reachable from a question never quote question text. */
class RefusalTextSuite extends FunSuite with WorkflowHelpers {

  test("NIT-C: PLAN_INVALID is fixed text, the reason code kept") {
    val bad =
      """{"schemaId":"query-plan-v1","steps":[{"operation":"RESEARCHER_RANKING","parameters":{"metric":"DISTINCT_COAUTHOR_COUNT","limit":"0"}}],"requiresFilterRestrictedMetric":false}"""
    val planner = new QueryPlanner(
      Vector(Early, Late, Whole),
      RuntimeBudgets(),
      Some(new LlmPlanner(new ScriptedTransport(Vector(RuntimeTestSupport.ok(bad))), 2, 500))
    )
    val r = planner.plan(
      "zzz unparseable request",
      TraceId,
      RuntimeProvenance(TraceId, fixture.graphRunId)
    )
    assertEquals(
      r.left.map(e => (e.code, e.message, e.reasonCode)),
      Left(
        (
          "PLAN_INVALID",
          // R10-3R (F-NIT-C): the fixed message plus a fixed rule identifier ("limit" 0 breaks
          // a parameter rule outside the named text rules, so OTHER).
          s"${QueryPlanner.PlanInvalidMessage} (violated rule: OTHER)",
          Some(AnswerReasonCode.UnsupportedOperation)
        )
      )
    )
  }

  test("NIT-C: a failed researcher resolution keeps the store code, never the mention") {
    val fx = build()
    // An entity-link cache whose result bound (1) the two "Henry Hill" links exceed: the store
    // error message quotes the lookup key (the normalized mention).
    val cache =
      new EntityLinkCache(KeyValueOps(new FakeKeyValueTable("links"), fx.retrier), 300000L, 1)
    fx.graph.snapshot.vertices.values.toVector
      .filter(_.label == "Researcher")
      .sortBy(_.id)
      .foreach { v =>
        val name = v.properties.getOrElse("displayName", v.id)
        EntityLink.nameKey(name).foreach { key =>
          assert(
            cache
              .put(
                EntityLink(
                  key,
                  fx.graphRunId,
                  v.id,
                  v.properties.getOrElse("identityStatus", "CLUSTERED"),
                  name,
                  LinkKind.Name,
                  Vector(v.id)
                )
              )
              .isRight
          )
        }
      }
    val stages = OfflineRuntime
      .stages(fx, RuntimeSettings(), None)
      .copy(resolver = new ResearcherResolver(cache, fx.analytics(), Some(fx.graph), fx.graphRunId))
    val wf = new RuntimeWorkflow(
      RuntimeSettings(),
      stages,
      DeterministicSynthesizer,
      new QueryPlanner(fx.windows, RuntimeBudgets()),
      RuntimeClock.fixed(Now)
    )
    val r = wf.run("How many distinct coauthors does Henry Hill have?", TraceId)
    assertEquals(
      r.left.map(e => (e.code, e.message)),
      Left(
        (
          "RESULT_BOUND_EXCEEDED",
          s"${RuntimeWorkflow.ResolutionFailedMessage} (RESULT_BOUND_EXCEEDED)"
        )
      )
    )
    assert(r.left.exists(e => !e.message.toLowerCase.contains("henry")))
  }
}
