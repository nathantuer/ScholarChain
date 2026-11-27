package scholarchain.tests.runtime

import java.time.Instant

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.*
import scholarchain.storage.repo.{KeyValueOps, QuerySessions}
import scholarchain.storage.testkit.RuntimeFixture
import scholarchain.tests.runtime.T9Data.*

/**
 * Work order T10-1R, item 2: independent tests of the R-P10-1 repairs (review R-P10-1: MAJ-1,
 * MAJ-2, MIN-1, MIN-2, MIN-3, NIT-C). Expectations come from the review text and [[T9Oracle]],
 * never from rag's own tests. Everything runs on the offline wiring and the storage fakes; no
 * network, no AWS, no model.
 */

// -------------------------------------------------------------------------------------------------
// MAJ-1: prepositions, determiners and "top N" outside the allowlist qualify the ranked population.
// -------------------------------------------------------------------------------------------------

class T10PrepositionQualifierSuite extends FunSuite with T10Helpers {

  /** The reviewer's four questions (R-P10-1 MAJ-1), verbatim. */
  private val reviewer = Vector(
    "Which researchers have the most distinct coauthors from the top authors?" ->
      Vector("top authors"),
    "Which researchers, from the top authors, have the most distinct coauthors?" ->
      Vector("top authors"),
    "Which researchers have the most distinct coauthors from our network?" ->
      Vector("our network"),
    "Which researchers have the most distinct coauthors from top 5 authors?" ->
      Vector("top 5", "5 authors")
  )

  reviewer.foreach { (q, fr) =>
    test(s"MAJ-1 reviewer form: never an unfiltered VERIFIED ranking: ${q.take(80)}") {
      neverRanked(q, fr)
    }
  }

  /**
   * The MAJ-1 property (work order T10-1R): never a VERIFIED ranking. A refusal must be a fixed,
   * non-echoing refusal (the T10-1 `refusedSafely` checks); an answer is tolerated only when it is
   * not VERIFIED and carries no rank assertion (for example a filter phrase that does not resolve,
   * answered UNSUPPORTED with no ranking).
   */
  private def neverRanked(q: String, fr: Vector[String]): Unit =
    run(q)._2 match {
      case Right(r) =>
        assertEquals(ranks(r), Vector(), s"rank assertions returned: $q")
        assertNotEquals(
          r.answer.verificationStatus,
          VerificationStatus.Verified,
          s"VERIFIED: $q -> steps ${r.plan.steps}; text: ${r.answer.answerText.take(300)}"
        )
      case Left(_) => refusedSafely(q, fr)
    }

  /** Own variants: other prepositions, determiners, possessives, "leading", "top N". */
  private val variants = Vector(
    // other prepositions
    "Which researchers have the most distinct coauthors through the top authors?",
    "Which researchers have the most distinct coauthors across the top authors?",
    "Which researchers have the most distinct coauthors as the top authors?",
    "Which researchers have the most distinct coauthors like the top authors?",
    "Which researchers have the most distinct coauthors into the top authors?",
    "Which researchers have the most distinct coauthors across their communities?",
    "Which researchers have the most distinct coauthors as first authors?",
    "Which researchers have the most distinct coauthors through their students?",
    "Which researchers, through the top authors, have the most distinct coauthors?",
    "Which researchers, across our network, have the most distinct coauthors?",
    // before / after without a year
    "Which researchers have the most distinct coauthors before their first paper?",
    "Which researchers have the most distinct coauthors after the merger?",
    "Which researchers have the most distinct coauthors before the top authors?",
    "Which researchers have the most distinct coauthors after their move?",
    // possessives
    "Which researchers have the most distinct coauthors from my network?",
    "Which researchers have the most distinct coauthors from their network?",
    "Which researchers have the most distinct coauthors in our network?",
    "Which researchers have the most distinct coauthors with my group?",
    "Which of my researchers have the most distinct coauthors?",
    "Which of our researchers have the most distinct coauthors?",
    // determiners
    "Which researchers have the most distinct coauthors from these authors?",
    "Which researchers have the most distinct coauthors from those authors?",
    "Which researchers have the most distinct coauthors from some authors?",
    "Which of these researchers have the most distinct coauthors?",
    "Which of those researchers have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors among those authors?",
    "Which researchers have the most distinct coauthors among some researchers?",
    "Which researchers have the most distinct coauthors among these researchers?",
    // "the leading researchers", "leading N"
    "Which researchers have the most distinct coauthors from the leading researchers?",
    "Which researchers have the most distinct coauthors among the leading researchers?",
    "Which researchers have the most distinct coauthors with the leading researchers?",
    "Which researchers, among the leading researchers, have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors from leading 5 authors?",
    "Which researchers have the most distinct coauthors among the leading 5 researchers?",
    // "among" + an adjective before the population noun
    "Which researchers have the most distinct coauthors among the top researchers?",
    "Which researchers have the most distinct coauthors among the senior researchers?",
    "Which researchers have the most distinct coauthors among the most prolific researchers?",
    "Which researchers have the most distinct coauthors among the best researchers?",
    "Which researchers have the most distinct coauthors among young researchers?",
    "Which researchers have the most distinct coauthors among all leading researchers?",
    "Which researchers have the most distinct coauthors among researchers like Nadia Novak?",
    // "top N" after a preposition
    "Which researchers have the most distinct coauthors with the top 3 authors?",
    "Which researchers have the most distinct coauthors through top 3 researchers?",
    "Which researchers have the most distinct coauthors among the top 7 researchers?",
    "Which researchers have the most distinct coauthors from the top 4 researchers?",
    "Which researchers, from top 6 authors, have the most distinct coauthors?"
  )

  variants.foreach { q =>
    test(s"MAJ-1 variant: never an unfiltered VERIFIED ranking: ${q.take(80)}") {
      neverRanked(
        q,
        Vector("top authors", "network", "leading", "these authors", "those authors", "students")
      )
    }
  }

  /** "top N" after a preposition: N is never the ranking limit of an answered ranking. */
  private val topAfterPreposition = Vector(
    "Which researchers have the most distinct coauthors from top 5 authors?" -> 5,
    "Which researchers have the most distinct coauthors with the top 3 authors?" -> 3,
    "Which researchers have the most distinct coauthors through top 3 researchers?" -> 3,
    "Which researchers have the most distinct coauthors among the top 7 researchers?" -> 7,
    "Which researchers have the most distinct coauthors from the top 4 researchers?" -> 4,
    "Which researchers, from top 6 authors, have the most distinct coauthors?" -> 6,
    "Which researchers have the most distinct coauthors from leading 5 authors?" -> 5
  )

  topAfterPreposition.foreach { (q, n) =>
    test(s"MAJ-1: 'top $n' after a preposition never sets the ranking limit: ${q.take(70)}") {
      run(q)._2 match {
        case Left(_) => ()
        case Right(r) =>
          r.plan.steps
            .filter(_.operation == QueryOperation.ResearcherRanking)
            .foreach(s =>
              assertNotEquals(s.parameters.get(PlanParameters.Limit), Some(n.toString), q)
            )
          assert(ranks(r).size != n || ranks(r).isEmpty, s"$n ranked rows: $q")
      }
    }
  }

  // ---- controls: the allowlisted forms still answer and match the oracle ----

  private def oracleRanking(
      q: String,
      window: String,
      metric: String,
      limit: Int = 10
  ): Unit = {
    val r = ok(q)
    assertEquals(r.plan.windowLabel, window, s"window: $q")
    assertEquals(
      rankMap(r),
      expected(T9Oracle(window).ranking(metric, limit)),
      s"oracle ranking: $q"
    )
    assert(ranks(r).nonEmpty, q)
    assert(ranks(r).forall(_.measure.contains(metric)), s"measure: ${ranks(r).map(_.measure)}")
    assert(ranks(r).forall(_.eligibilityFilters.isEmpty), s"no filter: $q")
    assertEquals(r.answer.verificationStatus, VerificationStatus.Verified, q)
  }

  test("MAJ-1 control: a year after a time preposition still answers (since, from-to, between)") {
    oracleRanking(
      "Which researchers have the most distinct coauthors since 2020?",
      Late,
      DistinctWire
    )
    oracleRanking(
      "Which researchers have the most distinct coauthors from 2015 to 2019?",
      Early,
      DistinctWire
    )
    oracleRanking(
      "Which researchers have the most distinct coauthors between 2020 and 2024?",
      Late,
      DistinctWire
    )
    oracleRanking(
      "Which researchers have the most distinct coauthors since 2015?",
      Whole,
      DistinctWire
    )
  }

  test("MAJ-1 control: 'in terms of' + metric still answers") {
    oracleRanking(
      "Which researchers rank highest in terms of distinct coauthors?",
      Whole,
      DistinctWire
    )
  }

  test("MAJ-1 control: 'per' in a metric phrase still answers") {
    oracleRanking(
      "Which researchers have the highest average number of coauthors per paper?",
      Whole,
      CollaborationMetric.AverageCoauthorsPerPaper.wire
    )
  }

  test("MAJ-1 control: 'by' + metric still answers") {
    oracleRanking("Who are the top researchers by distinct coauthors?", Whole, DistinctWire)
    oracleRanking("Which researchers rank highest by publications?", Whole, PublicationWire)
  }

  test("MAJ-1 control: 'among' + the population noun still answers") {
    oracleRanking(
      "Which researchers have the most distinct coauthors among all researchers?",
      Whole,
      DistinctWire
    )
  }

  test("MAJ-1 control: a number directly before the population noun is still the limit") {
    oracleRanking("Which 3 researchers have the most distinct coauthors?", Whole, DistinctWire, 3)
    oracleRanking("Who are the top 5 researchers by distinct coauthors?", Whole, DistinctWire, 5)
  }
}

// -------------------------------------------------------------------------------------------------
// MAJ-2: the trace records `deterministic-graph` only when a deterministic read was issued.
// -------------------------------------------------------------------------------------------------

class T10RetrievalModeEvidenceSuite extends FunSuite with T10Helpers {

  private def withSemantic(q: String): (WorkflowResult, T9Fixture.SemanticStub) = {
    val fx = T9Fixture.build()
    val stub = new T9Fixture.SemanticStub(fx.graphRunId)
    val r = T9Fixture
      .workflow(fx, semantic = Some(stub.stage))
      .run(q, Trace)
      .fold(e => fail(s"refused: $q -> $e"), identity)
    (r, stub)
  }

  private val semanticOnly = Vector(
    "Explain the research on graph mining topics",
    "Explain the research on graph mining topics?",
    "Explain the research on query optimization topics"
  )

  semanticOnly.foreach { q =>
    test(s"MAJ-2: a semantic-only, name-free question never records deterministic-graph: $q") {
      val (r, _) = withSemantic(q)
      assert(
        !r.plan.steps.exists(s =>
          s.operation == QueryOperation.ResearcherRanking ||
            s.parameters.contains(PlanParameters.ResearcherName)
        ),
        s"precondition: a semantic-only, name-free plan: ${r.plan.steps}"
      )
      assert(r.resolutions.isEmpty, s"precondition: no researcher resolved: ${r.resolutions}")
      assert(
        !r.trace.retrievalModes.values.contains(ExecutionTracing.GraphMode),
        s"deterministic-graph recorded without a deterministic read: ${r.trace.retrievalModes}"
      )
    }
  }

  test("MAJ-2 control: an unfiltered ranking records deterministic-graph") {
    val r = ok("Which 3 researchers have the most distinct coauthors?")
    assert(r.trace.retrievalModes.values.contains(ExecutionTracing.GraphMode), r.trace.toString)
    assertEquals(r.trace.retrievalModes.availability, TraceAvailability.Recorded)
  }

  test("MAJ-2 control: a named question records deterministic-graph (with or without semantic)") {
    val q = "How many distinct coauthors does Nadia Novak have?"
    val plain = ok(q)
    assert(plain.trace.retrievalModes.values.contains(ExecutionTracing.GraphMode))
    val (sem, stub) = withSemantic(q)
    assertEquals(stub.queries.size, 1, "the semantic stage ran")
    assertEquals(
      sem.trace.retrievalModes.values.toSet,
      Set(ExecutionTracing.GraphMode, ExecutionTracing.SemanticMode)
    )
  }

  test("MAJ-2 control: a topic-filtered ranking records deterministic-graph") {
    val r = ok("Which researchers have the most distinct coauthors in graph mining?")
    assert(r.trace.retrievalModes.values.contains(ExecutionTracing.GraphMode))
  }
}

// -------------------------------------------------------------------------------------------------
// MIN-1: no public construction outside package scholarchain.rag.runtime accepts an LLM planner.
// -------------------------------------------------------------------------------------------------

class T10LlmPlannerAccessSuite extends FunSuite {

  private val transport: ModelTransport = new T9ScriptedTransport(Vector("{}"))
  private val fx: RuntimeFixture = T9Fixture.build()
  locally((transport, fx))

  test("MIN-1 control: the grammar-only public constructions compile here") {
    assertEquals(
      compileErrors(
        "new QueryPlanner(Vector(\"w2015-2024\"), RuntimeBudgets()); " +
          "new QueryPlanner(Vector(\"w2015-2024\"), RuntimeBudgets(), None); " +
          "OfflineRuntime.workflow(fx, RuntimeSettings(), None, DeterministicSynthesizer, " +
          "RuntimeClock.System, None)"
      ),
      ""
    )
  }

  test("MIN-1: LlmPlanner cannot be constructed outside the runtime package") {
    assertNotEquals(compileErrors("new LlmPlanner(transport, 2, 2000)"), "")
  }

  test("MIN-1: no public QueryPlanner constructor accepts Some(LlmPlanner)") {
    assertNotEquals(
      compileErrors(
        "new QueryPlanner(Vector(\"w2015-2024\"), RuntimeBudgets(), " +
          "Some(null.asInstanceOf[LlmPlanner]))"
      ),
      ""
    )
    assertNotEquals(
      compileErrors(
        "new QueryPlanner(Vector(\"w2015-2024\"), RuntimeBudgets(), " +
          "Option(null.asInstanceOf[LlmPlanner]))"
      ),
      ""
    )
  }

  test("MIN-1: OfflineRuntime.workflow accepts no LLM planner") {
    assertNotEquals(
      compileErrors(
        "OfflineRuntime.workflow(fx, RuntimeSettings(), None, DeterministicSynthesizer, " +
          "RuntimeClock.System, Some(null.asInstanceOf[LlmPlanner]))"
      ),
      ""
    )
  }

  test("MIN-1: the test-only scripted wiring is not reachable outside the runtime package") {
    assertNotEquals(
      compileErrors("OfflineRuntime.scriptedLlmWorkflow(fx, null.asInstanceOf[LlmPlanner])"),
      ""
    )
  }

  test("MIN-1: the RuntimeWorkflow constructor with the scripted-LLM flag is not public") {
    assertNotEquals(
      compileErrors(
        "new RuntimeWorkflow(RuntimeSettings(), OfflineRuntime.stages(fx, RuntimeSettings(), " +
          "None, None), DeterministicSynthesizer, new QueryPlanner(Vector(), RuntimeBudgets()), " +
          "RuntimeClock.System, true)"
      ),
      ""
    )
  }
}

// -------------------------------------------------------------------------------------------------
// MIN-2: a conflicting stored audit gives AUDIT_NOT_PERSISTED and no answer; timing-only is kept.
// -------------------------------------------------------------------------------------------------

class T10AuditConflictSuite extends FunSuite with T10Helpers {

  private val Q = "Which 3 researchers have the most distinct coauthors?"

  /** The audit and answer of a clean first run (fixed clock). */
  private lazy val first: WorkflowResult = ok(Q)

  private def sessions(fx: RuntimeFixture): QuerySessions =
    new QuerySessions(KeyValueOps(fx.sessionTable, fx.retrier), 300000L)

  /** Runs `Q` on a fresh fixture whose audit table already holds `planted`. */
  private def rerunWith(
      planted: QueryAuditRecord
  ): (RuntimeFixture, Either[RuntimeError, WorkflowResult]) = {
    val fx = T9Fixture.build()
    assert(fx.audits.put(planted).isRight, "precondition: the planted audit is stored")
    assertEquals(fx.audits.get(planted.queryId).toOption.flatten, Some(planted), "precondition")
    (fx, T9Fixture.workflow(fx).run(Q, Trace))
  }

  private def conflict(name: String, planted: QueryAuditRecord): Unit =
    test(s"MIN-2: a conflicting stored audit ($name) gives AUDIT_NOT_PERSISTED and no answer") {
      assertNotEquals(planted, first.audit, "precondition: the planted audit differs")
      val (fx, out) = rerunWith(planted)
      val e = out.fold(identity, r => fail(s"answered beside a conflicting audit: ${r.answer}"))
      assertEquals(e.code, "AUDIT_NOT_PERSISTED", e.toString)
      e.queryId.foreach(qid => assertEquals(qid, first.audit.queryId))
      assertEquals(fx.audits.get(first.audit.queryId), Right(Some(planted)), "stored audit kept")
      assertEquals(sessions(fx).session(Trace).map(_.size), Right(0), "no plan or answer stored")
    }

  conflict(
    "another answer hash",
    first.audit.copy(answerSha256 = "f" * 64)
  )
  conflict(
    "another verification status",
    first.audit.copy(
      verificationStatus = VerificationStatus.PartiallySupported,
      reasonCodes = Vector(AnswerReasonCode.InsufficientEvidence)
    )
  )
  conflict(
    "another evidence list",
    first.audit.copy(evidenceIds = first.audit.evidenceIds.drop(1))
  )
  conflict(
    "a timing change together with another answer hash",
    first.audit.copy(totalLatencyMs = first.audit.totalLatencyMs + 7, answerSha256 = "e" * 64)
  )

  test("MIN-2: a stored audit that differs only in timing and recordedAt is accepted") {
    val a = first.audit
    val planted = a.copy(
      stageLatencyMs = a.stageLatencyMs.map((k, v) => k -> (v + 11L)),
      totalLatencyMs = a.totalLatencyMs + 4321L,
      recordedAt = Instant.parse(a.recordedAt).minusSeconds(90).toString
    )
    assertNotEquals(planted, a, "precondition: the planted audit differs in timing")
    val (fx, out) = rerunWith(planted)
    val r = out.fold(e => fail(s"refused a timing-only difference: $e"), identity)
    assertEquals(r.answer, first.answer, "same answer as the first attempt")
    assertEquals(r.answer.verificationStatus, VerificationStatus.Verified)
    assertEquals(fx.audits.get(a.queryId), Right(Some(planted)), "the first writer's audit stays")
    assertEquals(sessions(fx).session(Trace).map(_.size).map(_ > 0), Right(true), "stored")
  }

  test("MIN-2 control: the same run twice on one fixture is accepted (idempotent audit)") {
    val fx = T9Fixture.build()
    val wf = T9Fixture.workflow(fx)
    val a = wf.run(Q, Trace).fold(e => fail(e.toString), identity)
    val b = wf.run(Q, Trace).fold(e => fail(s"second attempt refused: $e"), identity)
    assertEquals(b.answer, a.answer)
    assertEquals(fx.audits.get(a.audit.queryId), Right(Some(a.audit)))
  }
}

// -------------------------------------------------------------------------------------------------
// MIN-3: a slow progress callback changes no status, evidence or BUDGET_EXCEEDED.
// -------------------------------------------------------------------------------------------------

class T10SlowProgressSuite extends FunSuite with T10Helpers {

  /** A clock that advances only when told to (deterministic "slowness", no sleeping). */
  private final class ManualClock {
    @volatile var nanos: Long = 0L
    def advanceMs(ms: Long): Unit = nanos += ms * 1000000L
    val clock: RuntimeClock = RuntimeClock(() => nanos, () => Now)
  }

  /** Far beyond the default stage (10 s) and total (60 s) budgets. */
  private val SlowMs = 5L * 60L * 1000L

  private def runWith(
      q: String,
      slowCallback: Boolean,
      semantic: Boolean
  ): (WorkflowResult, Option[T9Fixture.SemanticStub], Vector[String]) = {
    val fx = T9Fixture.build()
    val mc = new ManualClock
    val stub = Option.when(semantic)(new T9Fixture.SemanticStub(fx.graphRunId))
    val wf = OfflineRuntime.workflow(
      fx,
      RuntimeSettings(),
      stub.map(_.stage),
      DeterministicSynthesizer,
      mc.clock
    )
    val seen = scala.collection.mutable.ArrayBuffer.empty[String]
    val cb: String => Unit = s => { seen += s; if (slowCallback) mc.advanceMs(SlowMs) }
    val r = wf.run(q, Trace, cb).fold(e => fail(s"refused: $q -> $e"), identity)
    (r, stub, seen.toVector)
  }

  private def sameRun(q: String, semantic: Boolean): Unit = {
    val (fast, fastStub, _) = runWith(q, slowCallback = false, semantic)
    val (slow, slowStub, seen) = runWith(q, slowCallback = true, semantic)
    assertEquals(seen, Stages.All, "the slow callback was called for every stage")
    assertEquals(slow.answer.verificationStatus, fast.answer.verificationStatus, "status")
    assertEquals(slow.answer.reasonCodes, fast.answer.reasonCodes, "reason codes")
    assert(
      !slow.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded),
      s"BUDGET_EXCEEDED from a slow callback: ${slow.answer.reasonCodes}"
    )
    assertEquals(slow.answer, fast.answer, "answer")
    assertEquals(slow.bundle, fast.bundle, "evidence bundle")
    assertEquals(slow.descriptiveContext, fast.descriptiveContext, "semantic context")
    assertEquals(slow.trace, fast.trace, "execution trace")
    assertEquals(slow.audit.verificationStatus, fast.audit.verificationStatus)
    assertEquals(slow.audit.reasonCodes, fast.audit.reasonCodes)
    assertEquals(slow.audit.evidenceIds, fast.audit.evidenceIds)
    assertEquals(
      slowStub.map(_.queries.size),
      fastStub.map(_.queries.size),
      "the semantic stage ran (or not) in both runs"
    )
    // The wall clock stays honest: the callback time is in the audit's total latency.
    assert(slow.audit.totalLatencyMs >= SlowMs, s"total latency ${slow.audit.totalLatencyMs}")
  }

  test("MIN-3: a slow callback does not change a ranking run") {
    sameRun("Which 3 researchers have the most distinct coauthors?", semantic = false)
  }

  test("MIN-3: a slow callback does not skip the semantic stage or add BUDGET_EXCEEDED") {
    sameRun("How many distinct coauthors does Nadia Novak have?", semantic = true)
  }

  test("MIN-3 positive control: a slow stage itself still gives BUDGET_EXCEEDED") {
    val fx = T9Fixture.build()
    val mc = new ManualClock
    val stub = new T9Fixture.SemanticStub(fx.graphRunId)
    val slowStage = new SemanticContextStage(
      q => { mc.advanceMs(SlowMs); stub.retrieve(q) },
      Vector("researcher-profile-v1"),
      RuntimeBudgets()
    )
    val r = OfflineRuntime
      .workflow(fx, RuntimeSettings(), Some(slowStage), DeterministicSynthesizer, mc.clock)
      .run("How many distinct coauthors does Nadia Novak have?", Trace)
      .fold(e => fail(e.toString), identity)
    assert(
      r.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded),
      s"a slow stage must exceed the budget: ${r.answer.reasonCodes}"
    )
    assertNotEquals(r.answer.verificationStatus, VerificationStatus.Verified)
  }
}

// -------------------------------------------------------------------------------------------------
// NIT-C: no refusal or error message reachable from a question repeats question text.
// -------------------------------------------------------------------------------------------------

class T10RefusalNoEchoSuite extends FunSuite with T10Helpers {

  /** Distinctive tokens that no fixed message, name, topic or label contains. */
  private val Tokens =
    Vector("zorblax", "flimwick", "quandoodle", "snerkle", "vexmorrow", "9876543", "2091")

  private val grammarQuestions = Vector(
    // qualifiers (MAJ-1 class)
    "Which researchers have the most distinct coauthors from the zorblax network?",
    "Which researchers, from the flimwick authors, have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors through quandoodle?",
    "Which researchers have the most distinct coauthors across snerkle labs?",
    "Which researchers in the zorblax community have the most distinct coauthors?",
    "Which researchers with only one zorblax paper have the most distinct coauthors?",
    "Which zorblax researchers have the most distinct coauthors?",
    "Which zorblax flimwick researchers have the most distinct coauthors?",
    "Which researchers in zorblax flimwick have the most distinct coauthors?",
    "Which researchers at Zorblax Institute have the most distinct coauthors?",
    "Which researchers published in Flimwick Letters have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors on vexmorrow?",
    // unaccounted words
    "Which researchers have the most distinct coauthors quandoodle?",
    "Which researchers snerkle the most distinct coauthors?",
    // quoted and bracketed
    "Which \"zorblax\" researchers have the most distinct coauthors?",
    "Which 'flimwick' researchers have the most distinct coauthors?",
    "Which researchers (quandoodle) have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors [snerkle]?",
    "Which “vexmorrow” researchers have the most distinct coauthors?",
    // metrics
    "Which researchers rank highest by zorblax?",
    "Which researchers rank highest by zorblax and by distinct coauthors?",
    "Which researchers have the most distinct coauthors and the most flimwick?",
    "Which researchers rank highest by publications and by distinct coauthors with zorblax?",
    // limits and years
    "Which 9876543 researchers have the most distinct coauthors?",
    "Who are the top 9876543 researchers by distinct coauthors?",
    "Which researchers have the most distinct coauthors since 2091?",
    "Which researchers have the most distinct coauthors between 2091 and 2016?",
    "Which researchers have the most distinct coauthors from 2091 to 2095?",
    // names
    "How many distinct coauthors does Zorblax Flimwick have?",
    "What is the shortest path between Zorblax Flimwick and Nadia Novak?",
    "How did the distinct coauthors of Zorblax Flimwick change between 2015-2019 and 2020-2024?",
    "Which community is Quandoodle Snerkle in?",
    // not a question the grammar reads
    "zorblax flimwick quandoodle?",
    "Snerkle vexmorrow zorblax.",
    "Tell me about zorblax.",
    // over-long
    ("zorblax " * 300).trim + "?",
    ("Which researchers have the most distinct coauthors from flimwick " * 40).trim + "?"
  )

  private def leaks(text: String): Vector[String] =
    Tokens.filter(t => text.toLowerCase.contains(t))

  test("NIT-C: no refusal or error of the grammar path repeats a question token") {
    var refused = 0
    grammarQuestions.foreach { q =>
      val (fx, out) = run(q)
      out match {
        case Left(e) =>
          refused += 1
          assertEquals(
            leaks(e.code + " " + e.message),
            Vector(),
            s"echoed in the refusal: $q -> $e"
          )
          e.queryId.foreach(qid =>
            fx.audits
              .get(qid)
              .toOption
              .flatten
              .foreach(a =>
                assertEquals(
                  leaks(a.reasonCodes.map(_.wire).mkString(" ")),
                  Vector(),
                  s"audit reason codes: $q"
                )
              )
          )
        case Right(_) => ()
      }
    }
    assert(refused >= 25, s"the fuzz set must reach refusals: only $refused refused")
  }

  test("NIT-C: the request entry point's refusals repeat no question token") {
    // T11-1 (review R-P11-1D NIT-1): the refusals are counted, so the test cannot pass vacuously
    // when runRequest answers everything. (Before: no count.) The request entry point must refuse
    // exactly the questions the question entry point (`run`) refuses, and at least one.
    var refused = 0
    val viaRun = grammarQuestions.take(12).filter(q => run(q)._2.isLeft)
    val viaRequest = Vector.newBuilder[String]
    grammarQuestions.take(12).foreach { q =>
      val fx = T9Fixture.build()
      val req = T10RefusalNoEchoSuite.request(q)
      T9Fixture.workflow(fx).runRequest(req, Trace) match {
        case Left(QueryRequestError.Failed(e)) =>
          refused += 1; viaRequest += q
          assertEquals(leaks(e.code + " " + e.message), Vector(), s"echoed: $q -> $e")
        case Left(QueryRequestError.Rejected(rs)) =>
          refused += 1; viaRequest += q
          assertEquals(leaks(rs.toString), Vector(), s"echoed in a rejection: $q -> $rs")
        case Right(_) => ()
      }
    }
    assert(refused >= 1, "the request entry point must reach refusals: none refused")
    assertEquals(viaRequest.result(), viaRun, "both entry points refuse the same questions")
  }

  test("NIT-C: no refusal of the scripted LLM path repeats a question or model token") {
    val q = "Tell me something about zorblax flimwick collaborations, quandoodle."
    val replies = Vector(
      "not json zorblax flimwick",
      T9ClosingData.planReply("COAUTHOR_BREADTH" -> Map("researcherName" -> "zorblax flimwick")),
      T9ClosingData.planReply("RESEARCHER_RANKING" -> Map("metric" -> "ZORBLAX", "limit" -> "10")),
      T9ClosingData.planReply(
        "RESEARCHER_RANKING" -> Map(
          "metric" -> "DISTINCT_COAUTHOR_COUNT",
          "topic" -> "quandoodle",
          "limit" -> "10"
        )
      ),
      T9ClosingData.planReply(
        "RESEARCHER_RANKING" -> Map("metric" -> "DISTINCT_COAUTHOR_COUNT", "limit" -> "9876543")
      ),
      T9ClosingData.planReply(
        "COAUTHOR_BREADTH" -> Map(
          "researcherName" -> "Zorblax Flimwick",
          "windowStartYear" -> "2091",
          "windowEndYear" -> "2016"
        )
      ),
      T9ClosingData.planReply("COAUTHOR_BREADTH" -> Map()),
      T9ClosingData.planReply("ZORBLAX_LOOKUP" -> Map("researcherName" -> "zorblax"))
    )
    var refused = 0
    replies.foreach { reply =>
      val fx = T9Fixture.build()
      val t = new T9ScriptedTransport(Vector(reply))
      val out = T10ScriptedLlmWiring
        .scriptedWorkflow(
          fx,
          t,
          RuntimeSettings(),
          None,
          DeterministicSynthesizer,
          T9Fixture.Clock
        )
        .run(q, Trace)
      assert(t.calls >= 1, s"precondition: the LLM planner was asked for '$q'")
      out match {
        case Left(e) =>
          refused += 1
          assertEquals(leaks(e.code + " " + e.message), Vector(), s"echoed: $reply -> $e")
        case Right(_) => ()
      }
    }
    assert(refused >= 4, s"the scripted replies must reach refusals: only $refused refused")
  }
}

object T10RefusalNoEchoSuite {

  /** A minimal valid request for `q` (no constraints). */
  def request(q: String): ApiQueryRequest =
    ApiQueryRequest(
      q,
      QueryConstraints.Empty,
      AnalysisOptions.Empty,
      RetrievalOptions.Empty,
      OutputOptions.Empty,
      ExecutionMode.Synchronous
    )
}
