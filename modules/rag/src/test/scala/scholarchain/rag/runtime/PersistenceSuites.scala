package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.ApiValidators.given
import scholarchain.rag.context.{ContextFilters, SemanticContext, SemanticContextItem}
import scholarchain.rag.runtime.RuntimeTestFixture.*
import scholarchain.storage.embedding.RetrievalError
import scholarchain.storage.ports.StoreError
import scholarchain.storage.repo.{EvidenceBundles, EvidenceIndex, KeyValueOps}
import scholarchain.storage.testkit.{
  FakeKeyValueTable,
  FakeObjectStore,
  InjectedFailure,
  RuntimeFixture
}

/** Wiring helpers for the R10-1 persistence, trace and progress suites. */
trait RecordHelpers { self: FunSuite =>

  def wired(
      fx: RuntimeFixture,
      records: RuntimeRecords,
      semantic: Option[SemanticContextStage] = None,
      clock: RuntimeClock = RuntimeClock.fixed(Now)
  ): RuntimeWorkflow =
    OfflineRuntime.workflow(
      fx,
      RuntimeSettings(),
      semantic,
      DeterministicSynthesizer,
      clock,
      records = Some(records)
    )

  def injected: InjectedFailure = InjectedFailure(StoreError.validation("INJECTED_FAILURE", "x"))

  /** Records with the bundle and the evidence index in two separate fake tables. */
  def splitRecords(
      fx: RuntimeFixture,
      bundleTable: FakeKeyValueTable,
      indexTable: FakeKeyValueTable
  ): RuntimeRecords =
    RuntimeRecords(
      new EvidenceBundles(
        KeyValueOps(bundleTable, fx.retrier),
        new FakeObjectStore,
        fx.retrier,
        OfflineRuntime.StoreRoot,
        300000L,
        100
      ),
      new EvidenceIndex(KeyValueOps(indexTable, fx.retrier), 300000L),
      fx.traces
    )

  def semanticStage(
      reply: Either[RetrievalError, SemanticContext]
  ): SemanticContextStage =
    new SemanticContextStage(_ => reply, Vector("researcher-profile-v1"), RuntimeBudgets())

  def context(subjectId: Option[String]): SemanticContext =
    SemanticContext(
      SemanticContext.SchemaVersion,
      "emb1;offline",
      None,
      subjectId,
      Vector("researcher-profile-v1"),
      ContextFilters(subjectId, None, None, None, None, None, Vector(), Vector(), None, None),
      5,
      4000,
      Vector(
        SemanticContextItem(
          1,
          "researcher-profile-v1",
          "ss1:" + "d" * 64,
          "ss1:" + "d" * 64,
          "RESEARCHER",
          A,
          Whole,
          "researcher-profile",
          0.1,
          0.9,
          "s3://example-bucket/text/doc.txt",
          "sha256:x",
          "Profile text.",
          false,
          Vector(),
          "s3://example-bucket/ev",
          0,
          "rag-summary-v1",
          fixture.graphRunId,
          SemanticContext.Role,
          SemanticContext.Trust
        )
      ),
      Map(),
      Vector(fixture.graphRunId)
    )
}

/** R10-1 item 6: the evidence bundle and its evidence index are persisted (round trips). */
class BundlePersistenceSuite extends FunSuite with WorkflowHelpers with RecordHelpers {

  private val Ranking = "Which researchers have the most distinct coauthors in distributed systems?"

  test("the bundle, every evidence index entry and the trace are stored and read back equal") {
    val fx = build()
    val table = new FakeKeyValueTable(OfflineRuntime.EvidenceBundleTable)
    val recs = OfflineRuntime.records(fx, bundleTable = table)
    val r = ask(Ranking, wired(fx, recs))
    floor(r)
    assert(r.recordsPersisted)
    val qid = r.plan.plan.queryId
    assertEquals(recs.bundles.get(qid, r.bundle.bundleId), Right(Some(r.bundle)))
    val ids = r.bundle.items.map(_.evidenceId).distinct
    assert(ids.nonEmpty)
    ids.foreach { ev =>
      val e = recs.evidenceIndex.lookupInQuery(ev, qid)
      assertEquals(
        e.map(_.map(x => (x.bundleId, x.queryId))),
        Right(Some((r.bundle.bundleId, qid)))
      )
      assertEquals(e.map(_.map(_.recordedAt)), Right(Some(r.audit.recordedAt)))
    }
    // Every cited evidence ID of every claim resolves through the index to the stored bundle.
    r.answer.claims
      .flatMap(_.evidenceIds)
      .foreach(ev =>
        assert(recs.evidenceIndex.lookup(ev).exists(_.exists(_.bundleId == r.bundle.bundleId)), ev)
      )
    assertEquals(recs.traces.get(qid), Right(Some(r.trace)))
    // Plan, answer and audit are stored as before.
    assert(fx.audits.get(qid).exists(_.isDefined))
  }

  test("a rerun of the same request run is idempotent, even at another second") {
    val fx = build()
    val recs = OfflineRuntime.records(fx)
    val first = ask(Ranking, wired(fx, recs))
    val again = ask(Ranking, wired(fx, recs, clock = RuntimeClock.fixed(Now.plusSeconds(7))))
    assertEquals(again.bundle, first.bundle)
    assertEquals(again.answer, first.answer)
    // The trace stored by the first run is kept (it differs only in recordedAt).
    assertEquals(recs.traces.get(first.plan.plan.queryId), Right(Some(first.trace)))
  }

  test("failure injection: a failed bundle write is typed; no answer, audit or index is stored") {
    val fx = build()
    val bundleTable = new FakeKeyValueTable(OfflineRuntime.EvidenceBundleTable)
    val indexTable = new FakeKeyValueTable("index")
    bundleTable.injector.inject(FakeKeyValueTable.Ops.Put, injected)
    val r = wired(fx, splitRecords(fx, bundleTable, indexTable)).run(Ranking, TraceId)
    assertEquals(
      r.left.map(e => (e.code, e.message)),
      Left(("BUNDLE_NOT_PERSISTED", "INJECTED_FAILURE"))
    )
    val qid = r.left.toOption.flatMap(_.queryId).get
    assertEquals(fx.audits.get(qid), Right(None))
    assertEquals(indexTable.snapshot, Vector())
    assertEquals(fx.traces.get(qid), Right(None))
  }

  test("failure injection: a failed evidence index write is typed; no answer or audit is stored") {
    val fx = build()
    val bundleTable = new FakeKeyValueTable(OfflineRuntime.EvidenceBundleTable)
    val indexTable = new FakeKeyValueTable("index")
    indexTable.injector.inject(FakeKeyValueTable.Ops.Put, injected)
    val recs = splitRecords(fx, bundleTable, indexTable)
    val r = wired(fx, recs).run(Ranking, TraceId)
    assertEquals(r.left.map(_.code), Left("EVIDENCE_INDEX_NOT_PERSISTED"))
    val qid = r.left.toOption.flatMap(_.queryId).get
    assertEquals(fx.audits.get(qid), Right(None))
    assertEquals(fx.traces.get(qid), Right(None))
    // A rerun completes the records and answers.
    val again = ask(Ranking, wired(fx, recs))
    assert(again.recordsPersisted)
    assert(
      recs.evidenceIndex.lookupInQuery(again.bundle.items.head.evidenceId, qid).exists(_.isDefined)
    )
  }

  test("failure injection: another stored bundle with this ID is a conflict, never accepted") {
    val b = ask(Ranking).bundle
    val fx = build()
    val recs = OfflineRuntime.records(fx)
    val other = b.copy(items = b.items.map(_.copy(score = 0.5)))
    assert(recs.bundles.put(other).isRight)
    val r = wired(fx, recs).run(Ranking, TraceId)
    assertEquals(
      r.left.map(e => (e.code, e.message)),
      Left(("BUNDLE_NOT_PERSISTED", "CONTENT_CONFLICT"))
    )
    assertEquals(fx.audits.get(b.queryId), Right(None))
  }
}

/** R10-1 item 7 (D10-D5): the execution trace holds only what the run observed. */
class ExecutionTraceSuite extends FunSuite with WorkflowHelpers with RecordHelpers {

  import TraceAvailability as T

  private def availability(t: QueryExecutionTrace): Vector[TraceAvailability] = Vector(
    t.retrievalModes.availability,
    t.queryTemplateIds.availability,
    t.indexesQueried.availability,
    t.metadataFilters.availability,
    t.scoreComponents.availability,
    t.retryCounters.availability,
    t.cacheCounters.availability
  )

  test("an unfiltered ranking: graph retrieval recorded; nothing invented") {
    val r = ask("Which 3 researchers have the most distinct coauthors?")
    val t = r.trace
    assertEquals(Validation.validate(t).left.toOption, None)
    assertEquals(t.retrievalModes, Traced.recorded(Vector(ExecutionTracing.GraphMode)))
    assertEquals(
      availability(t),
      Vector(
        T.Recorded,
        T.NotInstrumented,
        T.NotApplicable,
        T.NotApplicable,
        T.NotApplicable,
        T.NotInstrumented,
        T.NotInstrumented
      )
    )
    assertEquals(
      (t.queryId, t.runId, t.recordedAt),
      (r.plan.plan.queryId, TraceId, r.audit.recordedAt)
    )
    assert(t.provenance.sourceRecordIds.contains(t.queryId))
  }

  test("a filtered ranking records the applied eligibility filter by its resolved ID") {
    val t = ask("Which researchers have the most distinct coauthors in distributed systems?").trace
    assertEquals(
      t.metadataFilters,
      Traced.recorded(Vector(MetadataFilter("eligibility.topic", T1)))
    )
  }

  test("semantic retrieval: mode, indexes and filters as the retriever reported them") {
    val r = ask(
      "Explain the research of Alice Archer",
      wired(build(), OfflineRuntime.records(build()), Some(semanticStage(Right(context(Some(A))))))
    )
    val t = r.trace
    assertEquals(
      t.retrievalModes,
      Traced.recorded(Vector(ExecutionTracing.GraphMode, ExecutionTracing.SemanticMode))
    )
    assertEquals(t.indexesQueried, Traced.recorded(Vector("researcher-profile-v1")))
    assertEquals(t.metadataFilters, Traced.recorded(Vector(MetadataFilter("vector.subjectId", A))))
    assertEquals(t.scoreComponents.availability, T.NotInstrumented)
    assertEquals(Validation.validate(t).left.toOption, None)
  }

  test("a failed semantic retrieval: indexes and filters are not instrumented, not guessed") {
    val fx = build()
    val r = ask(
      "Explain the research of Alice Archer",
      wired(fx, OfflineRuntime.records(fx), Some(semanticStage(Left(RetrievalError("DOWN", "x")))))
    )
    assertEquals(r.trace.indexesQueried.availability, T.NotInstrumented)
    assertEquals(r.trace.metadataFilters.availability, T.NotInstrumented)
    assertEquals(
      r.trace.retrievalModes.values,
      Vector(ExecutionTracing.GraphMode, ExecutionTracing.SemanticMode)
    )
  }

  test("failure injection: a failed trace write is typed; no audit, plan or answer is stored") {
    val fx = build()
    fx.sessionTable.injector.inject(FakeKeyValueTable.Ops.Put, injected)
    val r = wired(fx, OfflineRuntime.records(fx)).run("Who is Alice Archer?", TraceId)
    assertEquals(r.left.map(_.code), Left("TRACE_NOT_PERSISTED"))
    assertEquals(fx.audits.get(r.left.toOption.flatMap(_.queryId).get), Right(None))
  }

  test("a stored trace of the query that differs in more than recordedAt is a conflict") {
    val q = "Who is Alice Archer?"
    val t = ask(q).trace
    val fx = build()
    assert(fx.traces.put(t.copy(cacheCounters = Traced.notApplicable)).isRight)
    val r = wired(fx, OfflineRuntime.records(fx)).run(q, TraceId)
    assertEquals(
      r.left.map(e => (e.code, e.message)),
      Left(("TRACE_NOT_PERSISTED", "CONTENT_CONFLICT"))
    )
  }
}

/** R10-1 item 8: the stage progress callback. */
class StageProgressSuite extends FunSuite with WorkflowHelpers {

  private def recording(q: String): (Either[RuntimeError, WorkflowResult], Vector[String]) = {
    val seen = Vector.newBuilder[String]
    val r = fresh().run(q, TraceId, s => seen += s)
    (r, seen.result())
  }

  test("core JobStages.All equals rag Stages.All, in order") {
    assertEquals(JobStages.All, Stages.All)
  }

  test("every stage of Stages.All is reported once, in order, for an answer and an abstention") {
    Vector(
      "Which 3 researchers have the most distinct coauthors?",
      "How many distinct coauthors does Henry Hill have?"
    ).foreach { q =>
      val (r, seen) = recording(q)
      assert(r.isRight, q)
      assertEquals(seen, Stages.All, q)
    }
  }

  test("a refused question reaches only the plan stage") {
    val (r, seen) = recording("Delete all researchers named Alice Archer")
    assert(r.isLeft)
    assertEquals(seen, Vector(Stages.Plan))
  }

  test("a failing callback never changes the run; the failed stages are reported") {
    val q = "Which researchers have the most distinct coauthors in distributed systems?"
    val plain = ask(q)
    assertEquals(plain.progressFailures, Vector())
    val r = fresh().run(q, TraceId, _ => throw new IllegalStateException("store down"))
    assert(r.isRight)
    r.foreach { x =>
      assertEquals(x.answer, plain.answer)
      assertEquals(x.bundle, plain.bundle)
      assertEquals(x.trace, plain.trace)
      assertEquals(x.audit, plain.audit)
      assertEquals(x.progressFailures, Stages.All)
    }
    val one = fresh().run(q, TraceId, s => if (s == Stages.Verification) sys.error("x"))
    assertEquals(one.map(_.progressFailures), Right(Vector(Stages.Verification)))
    assertEquals(one.map(_.answer), Right(plain.answer))
  }
}
