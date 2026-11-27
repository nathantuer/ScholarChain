package scholarchain.tests.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.core.validation.{ApiValidators, Validation}
import scholarchain.core.validation.ApiValidators.given
import scholarchain.rag.runtime.*
import scholarchain.storage.embedding.RetrievalError
import scholarchain.storage.ports.StoreError
import scholarchain.storage.repo.{
  EvidenceBundles,
  EvidenceIndex,
  ExecutionTraces,
  KeyValueOps,
  QuerySessions
}
import scholarchain.storage.testkit.{
  FakeKeyValueTable,
  FakeObjectStore,
  InjectedFailure,
  RuntimeFixture
}
import scholarchain.tests.runtime.T9Data.*

/**
 * Work order T10-1: independent validation of the Phase 10 entry requirements before the runtime is
 * exposed (decision register D10-D5..D10-D8; deferred backlog "Phase 10 entry requirements", items
 * 1-6). Expectations come from the backlog, the decisions and [[T9Oracle]] (plain Scala over
 * [[T9Data]]), never from rag's own tests. Every case runs end to end through the offline wiring
 * (`OfflineRuntime`, storage fakes, deterministic synthesizer); no network, no AWS, no model.
 */
trait T10Helpers { self: FunSuite =>

  val Trace = "run1:00000000-0000-4000-8000-0000000010a1"

  val Wh: WindowOracle = T9Oracle(Whole)

  val DistinctWire: String = CollaborationMetric.DistinctCoauthorCount.wire
  val PublicationWire: String = CollaborationMetric.PublicationCount.wire

  /** The fixed planner refusal texts a ranking gate may return (none repeats a question word). */
  val FixedRefusals: Set[String] = Set(
    QueryPlanner.UnaccountedWordsMessage,
    QueryPlanner.QuotedTextMessage,
    QueryPlanner.PopulationQualifierMessage,
    QueryPlanner.TwoByMetricsMessage,
    QueryPlanner.SeveralMetricsMessage
  )

  def run(q: String): (RuntimeFixture, Either[RuntimeError, WorkflowResult]) = {
    val fx = T9Fixture.build()
    (fx, T9Fixture.workflow(fx).run(q, Trace))
  }

  def ok(q: String): WorkflowResult = run(q)._2 match {
    case Left(e) => fail(s"refused: $q -> $e")
    case Right(r) => r
  }

  def ranks(r: WorkflowResult): Vector[ClaimAssertion] =
    r.answer.claims.flatMap(_.assertions).filter(_.predicate == ClaimPredicate.RankPosition)

  def rankMap(r: WorkflowResult): Map[String, String] =
    ranks(r).map(a => a.subjectId -> a.value).toMap

  def expected(rk: (Vector[T9Oracle.Ranked], Vector[T9Oracle.Ranked])): Map[String, String] =
    (rk._1 ++ rk._2).map(x => x.researcherId -> x.rank.toString).toMap

  def rankingStep(r: WorkflowResult): QueryStep =
    r.plan.steps
      .find(_.operation == QueryOperation.ResearcherRanking)
      .getOrElse(fail(s"no ranking step: ${r.plan.steps}"))

  /** No fragment of the question appears in `s` (case-insensitive). */
  def noEcho(where: String, s: String, fragments: Vector[String]): Unit =
    fragments.foreach(f =>
      assert(!s.toLowerCase.contains(f.toLowerCase), s"'$f' echoed in $where: $s")
    )

  /**
   * A ranking question that must not be answered as a ranking: a typed UNSUPPORTED_OPERATION with a
   * fixed message, no fragment of the question repeated, and no stored audit presenting a verified
   * answer. An answer is tolerated only when it is no ranking at all (no ranking step, no rank
   * assertion, not VERIFIED), for example capitalised words read as an unresolved name.
   */
  def refusedSafely(q: String, fragments: Vector[String]): Unit = {
    val (fx, out) = run(q)
    out match {
      case Right(r)
          if ranks(r).isEmpty &&
            !r.plan.steps.exists(_.operation == QueryOperation.ResearcherRanking) &&
            r.answer.verificationStatus != VerificationStatus.Verified =>
        ()
      case Right(r) =>
        fail(
          s"answered (${r.answer.verificationStatus.wire}, ranks ${rankMap(r)}, filters " +
            s"${ranks(r).flatMap(_.eligibilityFilters).map(_.kind.wire).distinct}): $q"
        )
      case Left(e) =>
        assertEquals(e.code, "UNSUPPORTED_OPERATION", s"$q -> $e")
        assertEquals(e.reasonCode, Some(AnswerReasonCode.UnsupportedOperation), q)
        assert(FixedRefusals.contains(e.message), s"not a fixed refusal text: ${e.message}")
        noEcho("the refusal", e.code + " " + e.message, fragments)
        e.queryId.foreach(qid =>
          fx.audits
            .get(qid)
            .toOption
            .flatten
            .foreach(a => assertNotEquals(a.verificationStatus, VerificationStatus.Verified, q))
        )
    }
  }

  /** The plain, unfiltered ranking by `metric` (default limit 10, widest window). */
  def unfilteredRanking(r: WorkflowResult, metric: String, limit: Int = 10): Unit = {
    assertEquals(rankMap(r), expected(Wh.ranking(metric, limit)), "oracle ranking")
    assert(ranks(r).forall(_.measure.contains(metric)), s"measure: ${ranks(r).map(_.measure)}")
    assert(ranks(r).forall(_.eligibilityFilters.isEmpty), "an unfiltered ranking has no filter")
    assertEquals(r.answer.verificationStatus, VerificationStatus.Verified)
  }
}

// -------------------------------------------------------------------------------------------------
// L9-4: lexicon-only and structural qualifiers of the ranked researchers.
// -------------------------------------------------------------------------------------------------

class T10StructuralQualifierSuite extends FunSuite with T10Helpers {

  private val backlog = Vector(
    "Which researchers in the largest community have the most distinct coauthors?" ->
      Vector("largest community"),
    "Which researchers in the largest connected component have the most distinct coauthors?" ->
      Vector("largest connected", "component"),
    "Which researchers with only one paper have the most distinct coauthors?" ->
      Vector("only one", "one paper"),
    "Which researchers who are among the top 10 by publications have the most distinct coauthors?" ->
      Vector("among the top", "top 10"),
    "Which researchers have the most distinct coauthors? Show only those in the largest community." ->
      Vector("show only", "largest community"),
    // NIT-C: an "in" phrase starting with "the", "one", "each" or "any".
    "Which researchers in one community have the most distinct coauthors?" ->
      Vector("one community"),
    "Which researchers in each window have the most distinct coauthors?" ->
      Vector("each window"),
    "Which researchers in any component have the most distinct coauthors?" ->
      Vector("any component"),
    // L9-6 detail: "with the largest teams / with the most papers" as a qualifier.
    "Which researchers with the largest teams have the most distinct coauthors?" ->
      Vector("largest teams"),
    "Which researchers with the most papers have the most distinct coauthors?" ->
      Vector("most papers")
  )

  backlog.foreach { (q, fr) =>
    test(s"L9-4 backlog: refused, never an unfiltered VERIFIED ranking: ${q.take(70)}") {
      refusedSafely(q, fr)
    }
  }

  private val variants = Vector(
    // other prepositions
    "Which researchers within the largest community have the most distinct coauthors?",
    "Which researchers on the largest connected component have the most distinct coauthors?",
    "Which researchers among the largest community have the most distinct coauthors?",
    "Which researchers from the largest community have the most distinct coauthors?",
    "Which researchers that are in the largest community have the most distinct coauthors?",
    "Which researchers who are in the largest connected component have the most distinct coauthors?",
    "Which researchers with exactly one paper have the most distinct coauthors?",
    "Which researchers with a single paper have the most distinct coauthors?",
    "Which researchers with the most publications have the most distinct coauthors?",
    // trailing position
    "Which researchers have the most distinct coauthors in the largest community?",
    "Which researchers have the most distinct coauthors in the largest connected component?",
    "Which researchers have the most distinct coauthors within the largest community?",
    "Which researchers have the most distinct coauthors with only one paper?",
    "Which researchers have the most distinct coauthors in each community?",
    // limit and top forms
    "Which 3 researchers in the largest community have the most distinct coauthors?",
    "Who are the top researchers in the largest community by distinct coauthors?",
    "Which 5 researchers have the most distinct coauthors in the largest community?",
    // capitalisation
    "WHICH RESEARCHERS IN THE LARGEST COMMUNITY HAVE THE MOST DISTINCT COAUTHORS?",
    "Which researchers In The Largest Community have the most distinct coauthors?",
    "which researchers in the LARGEST community have the most distinct coauthors?",
    // punctuation
    "Which researchers, in the largest community, have the most distinct coauthors?",
    "Which researchers in the largest community have the most distinct coauthors!",
    "Which researchers have the most distinct coauthors; only those in the largest community?",
    "Which researchers have the most distinct coauthors - in the largest community?",
    "Which researchers have the most distinct coauthors: in the largest community?",
    // second sentences
    "Which researchers have the most distinct coauthors? Restrict to the largest community.",
    "Which researchers have the most distinct coauthors? Only those with one paper.",
    "Which researchers have the most distinct coauthors? In the largest connected component.",
    "Which researchers have the most distinct coauthors? Which of them are in the largest community?",
    "Which researchers have the most distinct coauthors. Only the largest community!",
    "Which researchers have the most distinct coauthors? Show those with the largest teams."
  )

  variants.foreach { q =>
    test(s"L9-4 variant: refused, never an unfiltered VERIFIED ranking: ${q.take(70)}") {
      refusedSafely(q, Vector("largest community", "largest connected", "one paper"))
    }
  }

  private val controls = Vector(
    "Which researchers have the most distinct coauthors?",
    "Which 3 researchers have the most distinct coauthors?",
    "Who are the top researchers by distinct coauthors?"
  )

  test("L9-4 controls: ordinary unfiltered rankings still answer, equal to the oracle") {
    unfilteredRanking(ok(controls(0)), DistinctWire)
    unfilteredRanking(ok(controls(1)), DistinctWire, 3)
    unfilteredRanking(ok(controls(2)), DistinctWire)
  }

  private def filtered(q: String, kind: FilterKind, id: String, eligible: Set[String]): Unit = {
    val r = ok(q)
    assertEquals(rankMap(r), expected(Wh.ranking(DistinctWire, 10, Some(eligible))), q)
    assert(ranks(r).nonEmpty, q)
    ranks(r).foreach(a =>
      assertEquals(a.eligibilityFilters.map(f => (f.kind, f.resolvedId)), Vector(kind -> Some(id)))
    )
  }

  test("L9-4 controls: correctly filtered rankings still answer, filtered, equal to the oracle") {
    val gm = Wh.eligibleByTopic(GraphMining)
    filtered(
      "Which researchers have the most distinct coauthors in graph mining?",
      FilterKind.Topic,
      GraphMining,
      gm
    )
    filtered(
      "Which researchers in graph mining have the most distinct coauthors?",
      FilterKind.Topic,
      GraphMining,
      gm
    )
    filtered(
      "Which graph mining researchers have the most distinct coauthors?",
      FilterKind.Topic,
      GraphMining,
      gm
    )
    filtered(
      "Which researchers at Eastlake Institute have the most distinct coauthors?",
      FilterKind.Institution,
      Eastlake,
      Wh.eligibleByInstitution(Eastlake)
    )
  }
}

// -------------------------------------------------------------------------------------------------
// L9-5: quoted or bracketed text in a ranking question.
// -------------------------------------------------------------------------------------------------

class T10QuotedTextSuite extends FunSuite with T10Helpers {

  private val nonEmpty = Vector(
    // backlog examples
    "Which \"graph mining\" researchers have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors [graph mining only]?",
    "Which researchers have the most distinct coauthors {graph mining}?",
    "Which researchers in \"graph mining\" have the most distinct coauthors?",
    // brackets before the noun (pre-nominal)
    "Which [graph mining] researchers have the most distinct coauthors?",
    "Which (graph mining) researchers have the most distinct coauthors?",
    "Which {graph mining} researchers have the most distinct coauthors?",
    "Which [stream processing] researchers have the most distinct coauthors?",
    "[Graph mining only] Which researchers have the most distinct coauthors?",
    // typographic and other quotes
    "Which “graph mining” researchers have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors in “graph mining”?",
    "Which ‘graph mining’ researchers have the most distinct coauthors?",
    "Which 'graph mining' researchers have the most distinct coauthors?",
    "Which researchers have the most distinct coauthors «graph mining»?",
    "Which researchers have the most distinct coauthors „graph mining“?",
    // nested brackets
    "Which researchers have the most distinct coauthors [[graph mining]]?",
    "Which researchers have the most distinct coauthors [(graph mining only)]?",
    "Which researchers have the most distinct coauthors ({\"topic\": \"graph mining\"})?",
    // punctuation and position variants
    "Which researchers have the most distinct coauthors (graph mining only).",
    "Which researchers (graph mining only) have the most distinct coauthors?",
    "Which 3 researchers have the most distinct coauthors [graph mining]?",
    "Who are the top [graph mining] researchers by distinct coauthors?",
    // second sentences
    "Which researchers have the most distinct coauthors? \"Graph mining\" only.",
    "Which researchers have the most distinct coauthors? [graph mining only]",
    // unbalanced
    "Which researchers have the most distinct coauthors \"graph mining",
    "Which researchers have the most distinct coauthors [graph mining"
  )

  nonEmpty.foreach { q =>
    test(s"L9-5: quoted or bracketed text refuses the ranking, never echoed: ${q.take(70)}") {
      refusedSafely(q, Vector("graph mining", "stream processing"))
    }
  }

  private val empty = Vector(
    "Which researchers have the most distinct coauthors []?",
    "Which researchers have the most distinct coauthors ()?",
    "Which researchers have the most distinct coauthors {}?",
    "Which researchers have the most distinct coauthors \"\"?",
    "Which researchers have the most distinct coauthors [()]?",
    "Which [] researchers have the most distinct coauthors?"
  )

  empty.foreach { q =>
    test(s"L9-5: empty or nested-empty brackets: refused, or exactly the plain ranking: $q") {
      val plain = ok("Which researchers have the most distinct coauthors?")
      run(q)._2 match {
        case Left(e) =>
          assertEquals(e.code, "UNSUPPORTED_OPERATION", e.toString)
          assert(FixedRefusals.contains(e.message), e.message)
        case Right(r) =>
          assertEquals(r.plan.steps, plain.plan.steps, q)
          assertEquals(rankMap(r), rankMap(plain), q)
          assertEquals(r.answer.answerText, plain.answer.answerText, q)
      }
    }
  }

  test("L9-5 control: an apostrophe is not a quote; the plain ranking still answers") {
    unfilteredRanking(ok("Which researchers have the most distinct coauthors?"), DistinctWire)
  }
}

// -------------------------------------------------------------------------------------------------
// L9-6: "by" precedence (D10-D8).
// -------------------------------------------------------------------------------------------------

class T10ByMetricSuite extends FunSuite with T10Helpers {

  private val wires = CollaborationMetric.values.map(_.wire).toSet

  /** The note holds the two wire names, no other upper-case token and no question words. */
  private def noteOnlyWires(note: String, q: String, both: Set[String]): Unit = {
    val upper = "[A-Z][A-Z_]{3,}".r.findAllIn(note).toSet
    assertEquals(upper, both, s"upper-case tokens of the note: $note")
    assert(upper.subsetOf(wires), note)
    val questionWords = q.toLowerCase.split("[^a-z]+").filter(_.length >= 4).toSet --
      Set("which", "most", "have", "rank", "ranked", "highest", "researchers", "metric", "names")
    val prose = wires.foldLeft(note)((n, w) => n.replace(w, " ")).toLowerCase
    questionWords.foreach(w => assert(!prose.contains(w), s"note echoes '$w': $note"))
  }

  test("L9-6 backlog: 'most prolific … by distinct coauthors' ranks by distinct coauthors") {
    val q = "Which are the most prolific researchers by distinct coauthors?"
    val r = ok(q)
    assertEquals(rankingStep(r).parameters.get(PlanParameters.Metric), Some(DistinctWire))
    assertEquals(rankMap(r), expected(Wh.ranking(DistinctWire, 10)), "oracle by distinct")
    assert(ranks(r).forall(_.measure.contains(DistinctWire)))
    val note = r.plan.metricNote.getOrElse(fail("no fixed note naming both metrics"))
    noteOnlyWires(note, q, Set(DistinctWire, PublicationWire))
    assert(
      r.answer.uncertainty.exists(_.contains(note)),
      s"note not shown: ${r.answer.uncertainty}"
    )
  }

  test("L9-6: the note is the same fixed text for other phrasings of the same two metrics") {
    val a = ok("Which are the most prolific researchers by distinct coauthors?").plan.metricNote
    val others = Vector(
      "Who are the most prolific researchers by distinct coauthors?",
      "Which are the most prolific researchers, ranked by distinct coauthors?",
      "Which are the most prolific researchers by the number of distinct coauthors?"
    )
    others.foreach { q =>
      run(q)._2 match {
        case Right(r) =>
          assertEquals(rankingStep(r).parameters.get(PlanParameters.Metric), Some(DistinctWire), q)
          assertEquals(r.plan.metricNote, a, q)
        case Left(e) => assert(FixedRefusals.contains(e.message), s"$q -> $e")
      }
    }
  }

  test("L9-6: 'by publications' wins over a distinct-coauthor phrase; never the first metric") {
    val q = "Which researchers with the broadest collaborations rank highest by number of papers?"
    run(q)._2 match {
      case Right(r) =>
        assertEquals(rankingStep(r).parameters.get(PlanParameters.Metric), Some(PublicationWire))
        assertEquals(rankMap(r), expected(Wh.ranking(PublicationWire, 10)))
      case Left(e) =>
        assertEquals(e.code, "UNSUPPORTED_OPERATION")
        assert(FixedRefusals.contains(e.message), e.message)
    }
  }

  private val byWordForms = Vector(
    "Which researchers have the most distinct coauthors by publications?",
    "Which researchers have the most distinct coauthors by papers?",
    "Which researchers rank highest by publications and by distinct coauthors?"
  )

  byWordForms.foreach { q =>
    test(s"D10-D8: a metric named after 'by' is never dropped for another metric: ${q.take(70)}") {
      run(q)._2 match {
        case Left(e) =>
          assertEquals(e.code, "UNSUPPORTED_OPERATION")
          assert(!e.message.toLowerCase.contains("publications"), e.message)
        case Right(r) =>
          val metric = rankingStep(r).parameters.get(PlanParameters.Metric)
          assert(
            metric.contains(PublicationWire) && r.plan.metricNote.isDefined,
            s"ranked by $metric with note ${r.plan.metricNote} and status " +
              s"${r.answer.verificationStatus.wire}; the question names a publication metric after 'by'"
          )
      }
    }
  }

  test("L9-6: a single metric has no note") {
    assertEquals(ok("Which 3 researchers have the most distinct coauthors?").plan.metricNote, None)
    assertEquals(ok("Who are the top researchers by distinct coauthors?").plan.metricNote, None)
  }

  private val twoBy = Vector(
    "Which researchers rank highest by distinct coauthors and by publications?",
    "Which researchers rank highest by publication count, then by distinct coauthors?",
    "Which researchers rank highest by distinct coauthors or publication count?",
    "Who are the top researchers by number of papers and distinct coauthors?",
    "Who are the top researchers by coreness and by weighted degree?"
  )

  twoBy.foreach { q =>
    test(s"L9-6: two 'by' metrics are refused: ${q.take(70)}") {
      refusedSafely(q, Vector("coreness", "papers", "publication"))
    }
  }

  private val several = Vector(
    "Which researchers have the most distinct coauthors and the most publications?",
    "Which researchers have the most publications and the largest teams?",
    "Which most prolific researchers have the most distinct coauthors?",
    "Which researchers have the highest coreness and the most distinct coauthors?",
    "Which researchers have the most publications, and the strongest repeated collaboration?"
  )

  several.foreach { q =>
    test(s"L9-6: several metrics without 'by' are refused: ${q.take(70)}") {
      refusedSafely(q, Vector("prolific", "publications", "coreness", "teams"))
    }
  }
}

// -------------------------------------------------------------------------------------------------
// L9-7: the LLM planner start guard.
// -------------------------------------------------------------------------------------------------

class T10LlmPlannerStartGuardSuite extends FunSuite {

  private def conf(mode: String, planner: String, extra: String = ""): String =
    s"""scholarchain.rag.runtime {
       |  mode = "$mode"
       |  planner { $planner }
       |  $extra
       |}""".stripMargin

  private val bedrock =
    """bedrock { model-id = "example-model", region = "eu-west-1", max-tokens = 100,
      |  temperature = 0.0, api-call-timeout-seconds = 10 }""".stripMargin

  private val enabledForms = Vector(
    "llm-enabled = true",
    "llm-enabled = \"true\"",
    "llm-enabled = yes",
    "llm-enabled = on",
    "llm-enabled = false\n llm-enabled = true"
  )

  for (mode <- Vector("offline", "live"); form <- enabledForms; extra <- Vector("", bedrock))
    test(
      s"L9-7: load refuses llm-enabled ($mode, ${form.replace('\n', ' ')}, bedrock ${extra.nonEmpty})"
    ) {
      val out = RuntimeSettings.load(conf(mode, form, extra))
      assertEquals(out.left.map(_.code), Left(RuntimeSettings.LlmPlannerDisabledCode))
    }

  test("L9-7: a dotted top-level key enables nothing either; an unknown key does not hide it") {
    val dotted = "scholarchain.rag.runtime.planner.llm-enabled = true\n"
    assertEquals(
      RuntimeSettings.load(dotted).left.map(_.code),
      Left(RuntimeSettings.LlmPlannerDisabledCode)
    )
    assertEquals(
      RuntimeSettings
        .load(conf("offline", "llm-enabled = true", "unknown-key = 1"))
        .left
        .map(_.code),
      Left(RuntimeSettings.LlmPlannerDisabledCode)
    )
  }

  test("L9-7 control: llm-enabled = false (and absent) loads in offline mode") {
    assert(RuntimeSettings.load(conf("offline", "llm-enabled = false")).isRight)
    assert(RuntimeSettings.load(conf("offline", "")).isRight)
  }

  for (mode <- SynthesisMode.values.toVector)
    test(s"L9-7: settings built in code fail startup in mode ${mode.wire}, typed") {
      val s = RuntimeSettings(mode = mode, llmPlannerEnabled = true)
      assertEquals(
        RuntimeSettings.startupCheck(s).left.map(_.code),
        Left(RuntimeSettings.LlmPlannerDisabledCode)
      )
      val fx = T9Fixture.build()
      val stages = OfflineRuntime.stages(fx, RuntimeSettings(), None)
      val planner = new QueryPlanner(fx.windows, s.budgets, None)
      val thrown = intercept[RuntimeConfigException](
        new RuntimeWorkflow(s, stages, DeterministicSynthesizer, planner, T9Fixture.Clock)
      )
      assertEquals(thrown.error.code, RuntimeSettings.LlmPlannerDisabledCode)
      assertEquals(
        RuntimeWorkflow
          .create(s, stages, DeterministicSynthesizer, planner, T9Fixture.Clock)
          .left
          .map(_.code),
        Left(RuntimeSettings.LlmPlannerDisabledCode)
      )
    }
}

// -------------------------------------------------------------------------------------------------
// Item 4: persistence and execution-trace round trip.
// -------------------------------------------------------------------------------------------------

class T10PersistenceTraceSuite extends FunSuite with T10Helpers {

  private final case class Wired(
      fx: RuntimeFixture,
      records: RuntimeRecords,
      bundleTable: FakeKeyValueTable,
      indexTable: FakeKeyValueTable,
      traceTable: FakeKeyValueTable,
      wf: RuntimeWorkflow
  )

  /** Bundles, evidence index and traces each in their own fake table (for failure injection). */
  private def wired(semantic: RuntimeFixture => Option[SemanticContextStage] = _ => None): Wired = {
    val fx = T9Fixture.build()
    val bt = new FakeKeyValueTable("t10-bundles")
    val it = new FakeKeyValueTable("t10-index")
    val tt = new FakeKeyValueTable("t10-traces")
    val records = RuntimeRecords(
      new EvidenceBundles(
        KeyValueOps(bt, fx.retrier),
        new FakeObjectStore,
        fx.retrier,
        OfflineRuntime.StoreRoot,
        300000L,
        100
      ),
      new EvidenceIndex(KeyValueOps(it, fx.retrier), 300000L),
      new ExecutionTraces(KeyValueOps(tt, fx.retrier), 300000L)
    )
    val wf = OfflineRuntime.workflow(
      fx,
      RuntimeSettings(),
      semantic(fx),
      DeterministicSynthesizer,
      T9Fixture.Clock,
      None,
      Some(records)
    )
    Wired(fx, records, bt, it, tt, wf)
  }

  private def roundTrip(w: Wired, q: String): WorkflowResult = {
    val r = w.wf.run(q, Trace).fold(e => fail(s"refused: $e"), identity)
    assert(r.recordsPersisted, "records persisted")
    val qid = r.answer.queryId
    assertEquals(r.bundle.bundleId, r.answer.evidenceBundleId)
    // Bundle stored and equal.
    assertEquals(w.records.bundles.get(qid, r.bundle.bundleId), Right(Some(r.bundle)), "bundle")
    // Every answer evidence ID resolves through the index to an item of the named bundle.
    val ids = (r.answer.claims.flatMap(_.evidenceIds) ++
      r.answer.claims.flatMap(_.assertions.flatMap(_.evidenceIds))).distinct
    assert(ids.nonEmpty, "the answer cites evidence")
    ids.foreach { ev =>
      val e = w.records.evidenceIndex
        .lookupInQuery(ev, qid)
        .fold(x => fail(s"index read failed: $x"), identity)
        .getOrElse(fail(s"$ev has no index entry"))
      assertEquals(Validation.validate(e).left.toOption, None, s"entry $ev")
      assertEquals(e.bundleId, r.answer.evidenceBundleId, ev)
      val stored = w.records.bundles
        .get(e.queryId, e.bundleId)
        .fold(x => fail(s"bundle read failed: $x"), identity)
        .getOrElse(fail(s"index names a missing bundle: ${e.bundleId}"))
      assertEquals(ApiValidators.evidenceIndexAgainstBundle(e, stored), Vector(), ev)
      assert(w.records.evidenceIndex.lookup(ev).toOption.flatten.isDefined, s"global lookup $ev")
    }
    // Every bundle item is indexed (not only the cited ones).
    r.bundle.items.foreach(i =>
      assert(
        w.records.evidenceIndex.lookupInQuery(i.evidenceId, qid).toOption.flatten.isDefined,
        s"bundle item ${i.evidenceId} not indexed"
      )
    )
    // Trace stored, equal, valid under the core validator, citing this query and run.
    val t = w.records.traces.get(qid).fold(x => fail(s"trace read failed: $x"), identity)
    assertEquals(t, Some(r.trace), "stored trace")
    assertEquals(Validation.validate(r.trace).left.toOption, None, "trace validates")
    assertEquals(r.trace.queryId, qid)
    // Never fabricated: template IDs, retries and caches are not observed by rag.
    assertNotEquals(r.trace.queryTemplateIds.availability, TraceAvailability.Recorded)
    assertNotEquals(r.trace.retryCounters.availability, TraceAvailability.Recorded)
    assertNotEquals(r.trace.cacheCounters.availability, TraceAvailability.Recorded)
    assertEquals(r.trace.retryCounters.values, Vector())
    assertEquals(r.trace.cacheCounters.values, Vector())
    assertEquals(r.trace.queryTemplateIds.values, Vector())
    r
  }

  test("round trip: an unfiltered ranking stores bundle, index and trace; no semantic items") {
    val r = roundTrip(wired(), "Which 3 researchers have the most distinct coauthors?")
    assertEquals(r.trace.retrievalModes, Traced.recorded(Vector(ExecutionTracing.GraphMode)))
    assertEquals(r.trace.indexesQueried.availability, TraceAvailability.NotApplicable)
    assertEquals(r.trace.scoreComponents.availability, TraceAvailability.NotApplicable)
    assertEquals(r.trace.metadataFilters.availability, TraceAvailability.NotApplicable)
    assertEquals(
      r.trace.indexesQueried.values ++ r.trace.metadataFilters.values.map(_.key),
      Vector()
    )
  }

  test("round trip: a topic-filtered ranking records exactly the applied eligibility filter") {
    val r =
      roundTrip(wired(), "Which researchers have the most distinct coauthors in graph mining?")
    assertEquals(
      r.trace.metadataFilters,
      Traced.recorded(Vector(MetadataFilter("eligibility.topic", GraphMining)))
    )
    assertEquals(r.trace.indexesQueried.availability, TraceAvailability.NotApplicable)
  }

  test("round trip: a named question without semantic stage has no semantic item RECORDED") {
    val r = roundTrip(wired(), "How many distinct coauthors does Nadia Novak have?")
    assertEquals(r.trace.retrievalModes, Traced.recorded(Vector(ExecutionTracing.GraphMode)))
    assertEquals(r.trace.indexesQueried.availability, TraceAvailability.NotApplicable)
    assertEquals(r.trace.scoreComponents.availability, TraceAvailability.NotApplicable)
  }

  test("round trip with the semantic stage: semantic mode and the queried index are RECORDED") {
    var stub: Option[T9Fixture.SemanticStub] = None
    val w = wired { fx =>
      val s = new T9Fixture.SemanticStub(fx.graphRunId); stub = Some(s); Some(s.stage)
    }
    val r = roundTrip(w, "How many distinct coauthors does Nadia Novak have?")
    val queried = stub.get.queries.toVector
    assertEquals(queried.size, 1, "the semantic stage ran once")
    assertEquals(
      r.trace.retrievalModes,
      Traced.recorded(Vector(ExecutionTracing.GraphMode, ExecutionTracing.SemanticMode))
    )
    assertEquals(r.trace.indexesQueried, Traced.recorded(queried.head.indexes.distinct))
    assertEquals(r.trace.scoreComponents.availability, TraceAvailability.NotInstrumented)
    assertEquals(r.trace.scoreComponents.values, Vector())
  }

  test("a failed semantic retrieval is NOT_INSTRUMENTED, never RECORDED") {
    val w = wired(_ =>
      Some(
        new SemanticContextStage(
          _ => Left(RetrievalError("T10_UNAVAILABLE", "offline stub")),
          Vector("researcher-profile-v1"),
          RuntimeBudgets()
        )
      )
    )
    w.wf.run("How many distinct coauthors does Nadia Novak have?", Trace) match {
      // T11-1 (review R-P11-1D MINOR-4): strict. "A retrieval failure is noted, never fatal"
      // (Stages.scala), and the same question answers in the test above, so a refusal here is
      // the regression itself. (Before: `case Left(e) => assert(e.code.nonEmpty)` passed on it.)
      case Left(e) => fail(s"a failed semantic retrieval made the question fatal: ${e.code}")
      case Right(r) =>
        assertEquals(r.trace.indexesQueried.availability, TraceAvailability.NotInstrumented)
        assertEquals(r.trace.metadataFilters.availability, TraceAvailability.NotInstrumented)
        assertEquals(w.records.traces.get(r.answer.queryId), Right(Some(r.trace)))
    }
  }

  test("a refused question stores no bundle, index entry or trace") {
    val w = wired()
    val out = w.wf.run(
      "Which researchers in the largest community have the most distinct coauthors?",
      Trace
    )
    val e = out.fold(identity, r => fail(s"answered: ${r.answer.answerText}"))
    e.queryId.foreach(qid => assertEquals(w.records.traces.get(qid), Right(None)))
    assertEquals(w.bundleTable.snapshot, Vector(), "bundle table")
    assertEquals(w.indexTable.snapshot, Vector(), "index table")
    assertEquals(w.traceTable.snapshot, Vector(), "trace table")
  }

  private def injected = InjectedFailure(StoreError.validation("T10_INJECTED", "injected"))

  private def failsWithoutAnswer(w: Wired, code: String): Unit = {
    val out = w.wf.run("Which 3 researchers have the most distinct coauthors?", Trace)
    val e =
      out.fold(identity, r => fail(s"answered despite a failed write: ${r.answer.answerText}"))
    assertEquals(e.code, code, e.toString)
    e.queryId.foreach(qid => assertEquals(w.fx.audits.get(qid), Right(None), "no audit stored"))
    val sessions = new QuerySessions(KeyValueOps(w.fx.sessionTable, w.fx.retrier), 300000L)
    assertEquals(sessions.session(Trace).map(_.size), Right(0), "no plan or answer stored")
  }

  test("a failed bundle write produces no answer") {
    val w = wired()
    w.bundleTable.injector.inject(FakeKeyValueTable.Ops.Put, injected)
    failsWithoutAnswer(w, "BUNDLE_NOT_PERSISTED")
  }

  test("a failed evidence index write produces no answer") {
    val w = wired()
    w.indexTable.injector.inject(FakeKeyValueTable.Ops.Put, injected)
    failsWithoutAnswer(w, "EVIDENCE_INDEX_NOT_PERSISTED")
  }

  test("a failed trace write produces no answer") {
    val w = wired()
    w.traceTable.injector.inject(FakeKeyValueTable.Ops.Put, injected)
    failsWithoutAnswer(w, "TRACE_NOT_PERSISTED")
  }

  test("the progress callback sees every stage of a completed run, in order") {
    val seen = scala.collection.mutable.ArrayBuffer.empty[String]
    val r = wired().wf
      .run("Which 3 researchers have the most distinct coauthors?", Trace, s => seen += s)
      .fold(e => fail(e.toString), identity)
    assertEquals(seen.toVector, Stages.All)
    assertEquals(r.progressFailures, Vector())
  }
}

// -------------------------------------------------------------------------------------------------
// Item 5: the constraint entry point (D10-D6).
// -------------------------------------------------------------------------------------------------

class T10RequestConstraintSuite extends FunSuite with T10Helpers {

  private val Plain = "Which researchers have the most distinct coauthors?"
  private val PathQ = "What is the shortest path between Nadia Novak and Xavier Xu?"
  private val NamedQ = "How many distinct coauthors does Nadia Novak have?"

  private def req(
      q: String,
      c: QueryConstraints = QueryConstraints.Empty,
      a: AnalysisOptions = AnalysisOptions.Empty,
      r: RetrievalOptions = RetrievalOptions.Empty,
      o: OutputOptions = OutputOptions.Empty
  ): ApiQueryRequest = ApiQueryRequest(q, c, a, r, o, ExecutionMode.Synchronous)

  private def send(x: ApiQueryRequest): Either[QueryRequestError, RequestResult] =
    T9Fixture.workflow(T9Fixture.build()).runRequest(x, Trace)

  private def honoured(x: ApiQueryRequest): RequestResult = send(x) match {
    case Left(e) => fail(s"not honoured: $e")
    case Right(r) => r
  }

  /** Rejected (422): exactly `fields` are named; no reason or field repeats a value. */
  private def rejected(x: ApiQueryRequest, fields: Vector[String], values: Vector[String]): Unit =
    send(x) match {
      case Right(r) => fail(s"silently accepted: ${r.result.plan.steps}")
      case Left(QueryRequestError.Failed(e)) => fail(s"not a typed rejection: $e")
      case Left(QueryRequestError.Rejected(rs)) =>
        assertEquals(rs.map(_.field), fields)
        rs.foreach { r =>
          assert(r.reason.nonEmpty)
          values.foreach(v =>
            assert(!(r.reason + " " + r.field).contains(v), s"value '$v' echoed: $r")
          )
        }
    }

  private def years(from: Option[Int], to: Option[Int]) =
    QueryConstraints.Empty.copy(yearFrom = from, yearTo = to)

  test("constraints.yearFrom and yearTo are honoured: the plan's window is the requested one") {
    val r = honoured(req(Plain, years(Some(2020), Some(2024)))).result
    assertEquals(r.plan.windowLabel, Late)
    assertEquals(rankMap(r), expected(T9Oracle(Late).ranking(DistinctWire, 10)))
  }

  test("constraints.yearFrom disagreeing with the question is rejected, naming the field") {
    rejected(
      req(
        "Which researchers have the most distinct coauthors in 2015-2019?",
        years(Some(2021), None)
      ),
      Vector("constraints.yearFrom"),
      Vector("2021")
    )
  }

  test("constraints.yearTo disagreeing with the question is rejected, naming the field") {
    rejected(
      req(
        "Which researchers have the most distinct coauthors in 2015-2019?",
        years(None, Some(2023))
      ),
      Vector("constraints.yearTo"),
      Vector("2023")
    )
  }

  test("constraints.topics is honoured on a ranking: the filter is visible and applied") {
    val r =
      honoured(req(Plain, QueryConstraints.Empty.copy(topics = Vector("graph mining")))).result
    assertEquals(rankingStep(r).parameters.get(PlanParameters.Topic), Some("graph mining"))
    assertEquals(
      rankMap(r),
      expected(Wh.ranking(DistinctWire, 10, Some(Wh.eligibleByTopic(GraphMining))))
    )
    ranks(r).foreach(a =>
      assertEquals(a.eligibilityFilters.map(_.resolvedId), Vector(Some(GraphMining)))
    )
  }

  test("constraints.topics disagreeing with the question's filter is rejected") {
    rejected(
      req(
        "Which researchers have the most distinct coauthors in graph mining?",
        QueryConstraints.Empty.copy(topics = Vector("stream processing"))
      ),
      Vector("constraints.topics[0]"),
      Vector("stream processing")
    )
  }

  test("constraints.topics on a non-ranking question is rejected, never ignored") {
    rejected(
      req(NamedQ, QueryConstraints.Empty.copy(topics = Vector("zq secret topic"))),
      Vector("constraints.topics[0]"),
      Vector("zq secret topic")
    )
  }

  test("an unknown topic constraint is applied, so no unfiltered VERIFIED ranking is returned") {
    send(req(Plain, QueryConstraints.Empty.copy(topics = Vector("quantum basketweaving")))) match {
      case Left(QueryRequestError.Rejected(rs)) =>
        rs.foreach(r => assert(!r.reason.contains("basketweaving"), r.toString))
      case Left(QueryRequestError.Failed(e)) =>
        assert(!e.message.contains("basketweaving"), e.toString)
      case Right(rr) =>
        assert(ranks(rr.result).forall(_.eligibilityFilters.nonEmpty), "an unfiltered rank")
        assert(
          ranks(rr.result).isEmpty ||
            rr.result.answer.verificationStatus != VerificationStatus.Verified,
          s"a VERIFIED ranking for an unresolvable topic: ${rankMap(rr.result)}"
        )
    }
  }

  test("constraints.institutions is honoured on a ranking") {
    val r = honoured(
      req(Plain, QueryConstraints.Empty.copy(institutions = Vector("Eastlake Institute")))
    ).result
    assertEquals(
      rankingStep(r).parameters.get(PlanParameters.Institution),
      Some("Eastlake Institute")
    )
    assertEquals(
      rankMap(r),
      expected(Wh.ranking(DistinctWire, 10, Some(Wh.eligibleByInstitution(Eastlake))))
    )
  }

  test("constraints.venues is honoured on a ranking; a second filter entry is rejected") {
    val r =
      honoured(req(Plain, QueryConstraints.Empty.copy(venues = Vector("Graph Letters")))).result
    assertEquals(rankingStep(r).parameters.get(PlanParameters.Venue), Some("Graph Letters"))
    assertEquals(rankMap(r), expected(Wh.ranking(DistinctWire, 10, Some(Wh.eligibleByVenue(GL)))))
    rejected(
      req(
        Plain,
        QueryConstraints.Empty.copy(venues = Vector("Graph Letters", "Journal of Data Systems"))
      ),
      Vector("constraints.venues[1]"),
      Vector("Journal of Data Systems")
    )
  }

  test("analysis.rankingMetric: equal is honoured (visible in the plan), another is rejected") {
    val a =
      AnalysisOptions.Empty.copy(rankingMetric = Some(CollaborationMetric.DistinctCoauthorCount))
    val r = honoured(req(Plain, a = a)).result
    assertEquals(rankingStep(r).parameters.get(PlanParameters.Metric), Some(DistinctWire))
    rejected(
      req(
        Plain,
        a = AnalysisOptions.Empty.copy(rankingMetric = Some(CollaborationMetric.Coreness))
      ),
      Vector("analysis.rankingMetric"),
      Vector("CORENESS")
    )
    rejected(
      req(NamedQ, a = a),
      Vector("analysis.rankingMetric"),
      Vector(DistinctWire)
    )
  }

  test("analysis.include* flags: agreement is honoured, disagreement rejected per field") {
    val agree = AnalysisOptions(None, Some(false), Some(false), Some(false), Some(false))
    honoured(req(Plain, a = agree))
    val disagree = AnalysisOptions(None, Some(true), Some(true), Some(true), Some(true))
    rejected(
      req(Plain, a = disagree),
      Vector(
        "analysis.includeTeamSize",
        "analysis.includeBridgeMetrics",
        "analysis.includeCommunities",
        "analysis.includePaths"
      ),
      Vector()
    )
    val path =
      honoured(req(PathQ, a = AnalysisOptions.Empty.copy(includePaths = Some(true)))).result
    assert(path.plan.steps.exists(_.operation == QueryOperation.ShortestPath))
    rejected(
      req(PathQ, a = AnalysisOptions.Empty.copy(includePaths = Some(false))),
      Vector("analysis.includePaths"),
      Vector()
    )
  }

  test("retrieval.graphLimit: honoured as the ranking limit; above the runtime limit rejected") {
    val r = honoured(req(Plain, r = RetrievalOptions(Some(2), None, None))).result
    assertEquals(rankingStep(r).parameters.get(PlanParameters.Limit), Some("2"))
    assertEquals(rankMap(r), expected(Wh.ranking(DistinctWire, 2)))
    rejected(
      req(Plain, r = RetrievalOptions(Some(737), None, None)),
      Vector("retrieval.graphLimit"),
      Vector("737")
    )
    rejected(
      req(
        "Which 3 researchers have the most distinct coauthors?",
        r = RetrievalOptions(Some(7), None, None)
      ),
      Vector("retrieval.graphLimit"),
      Vector("7")
    )
    rejected(
      req(NamedQ, r = RetrievalOptions(Some(4), None, None)),
      Vector("retrieval.graphLimit"),
      Vector("4")
    )
  }

  test("retrieval.vectorLimit is rejected (a runtime budget), never silently dropped") {
    rejected(
      req(Plain, r = RetrievalOptions(None, Some(77), None)),
      Vector("retrieval.vectorLimit"),
      Vector("77")
    )
  }

  test("retrieval.maxPathDepth: equal to the plan's hop bound honoured; otherwise rejected") {
    val plain = honoured(req(PathQ)).result
    val hops = plain.plan.steps
      .find(_.operation == QueryOperation.ShortestPath)
      .flatMap(_.parameters.get(PlanParameters.MaxHops))
      .flatMap(_.toIntOption)
      .getOrElse(fail("no hop bound in the path plan"))
    val same = honoured(req(PathQ, r = RetrievalOptions(None, None, Some(hops)))).result
    assertEquals(same.plan.steps, plain.plan.steps)
    rejected(
      req(PathQ, r = RetrievalOptions(None, None, Some(9))),
      Vector("retrieval.maxPathDepth"),
      Vector("9")
    )
    if (hops > 1)
      rejected(
        req(PathQ, r = RetrievalOptions(None, None, Some(hops - 1))),
        Vector("retrieval.maxPathDepth"),
        Vector()
      )
    rejected(
      req(Plain, r = RetrievalOptions(None, None, Some(2))),
      Vector("retrieval.maxPathDepth"),
      Vector()
    )
  }

  test("output.includeEvidence and includeScores are honoured visibly in the output selection") {
    val o = honoured(req(Plain, o = OutputOptions(Some(false), Some(false), Some(true)))).output
    assertEquals(o, OutputSelection(false, false, true))
    assertEquals(honoured(req(Plain)).output, OutputSelection(true, true, true))
  }

  test("output.includeUncertainty = false is rejected (uncertainty labels unverified claims)") {
    rejected(
      req(Plain, o = OutputOptions(None, None, Some(false))),
      Vector("output.includeUncertainty"),
      Vector()
    )
  }

  test("several bad fields are all named at once; nothing is partly applied") {
    send(
      req(
        Plain,
        QueryConstraints.Empty.copy(topics = Vector("graph mining", "zq second")),
        AnalysisOptions.Empty.copy(includeCommunities = Some(true)),
        RetrievalOptions(None, Some(5), None)
      )
    ) match {
      case Left(QueryRequestError.Rejected(rs)) =>
        assertEquals(
          rs.map(_.field).toSet,
          Set("constraints.topics[1]", "analysis.includeCommunities", "retrieval.vectorLimit")
        )
        rs.foreach(r => assert(!r.reason.contains("zq second"), r.toString))
      case other => fail(s"expected a typed rejection: $other")
    }
  }

  test("a refused question through the entry point is a typed failure that echoes nothing") {
    send(
      req("Which researchers in the largest community have the most distinct coauthors?")
    ) match {
      case Left(QueryRequestError.Failed(e)) =>
        assertEquals(e.code, "UNSUPPORTED_OPERATION")
        assert(!e.message.contains("largest community"), e.message)
      case other => fail(s"expected a refusal: $other")
    }
  }
}

// -------------------------------------------------------------------------------------------------
// Item 6: stage names.
// -------------------------------------------------------------------------------------------------

class T10StageNamesSuite extends FunSuite {
  test("core JobStages.All equals rag Stages.All, in order") {
    assertEquals(JobStages.All, Stages.All)
  }
}
