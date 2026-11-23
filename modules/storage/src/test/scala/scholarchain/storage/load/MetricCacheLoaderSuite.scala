package scholarchain.storage.load

import munit.FunSuite
import scholarchain.core.model.{LoadTarget, ResearcherMetricsV2}
import scholarchain.storage.fixtures.LoaderFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.fixtures.{ServiceErrors, SwitchTable}
import scholarchain.storage.ports.AttrValue
import scholarchain.storage.repo.*
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore, InjectedFailure}

/**
 * `MetricCacheLoader` on the fakes (STORAGE.md sections 4.6, 9 `MetricCacheLoaderSuite`): two loads
 * give `created = 3` then `unchanged = 3` with equal table state; an ambiguous 500 is counted;
 * invalid rows are rejected before any write; other content under a key is a conflict.
 */
class MetricCacheLoaderSuite extends FunSuite {

  private val Now = "2026-11-23T10:00:00Z"
  private val Store = StoreInstance(LoadTarget.DynamoDb, "scholarchain-example")
  private val P0 =
    "output/graph/graph/metrics/type=researcher-collaboration/window=w2016-2020/part-00000.parquet"
  private val P1 =
    "output/graph/graph/metrics/type=researcher-collaboration/window=w2020-2025/part-00000.parquet"
  private val config = MetricCacheLoaderConfig(StoreRoot, GraphRoot, Store, "code-v1")

  private val m1 = metrics("w2016-2020", 2016, 2020)
  private val m2 = metrics("w2020-2025", 2020, 2025)
  private val m3 = metrics("w2020-2025", 2020, 2025, researcherB)

  private final class Env(
      rowsP0: Vector[ResearcherMetricsV2] = Vector(m1),
      rowsP1: Vector[ResearcherMetricsV2] = Vector(m2, m3)
  ) {
    val fx = targetStore(
      LoadTarget.DynamoDb,
      Vector((P0, "parquet-0", rowsP0.size.toLong), (P1, "parquet-1", rowsP1.size.toLong))
    )
    val table: FakeKeyValueTable = fakeTable()
    val cacheTable = new SwitchTable(table)
    val registryTable = new SwitchTable(fakeTable())
    val ledgerTable = new SwitchTable(fakeTable())
    val cache = new ResearcherMetricCache(ops(cacheTable), 300000L)
    val registry = new ArtifactRegistry(ops(registryTable), () => Now)
    val ledger = new RunLedger(ops(ledgerTable), 300000L)
    var nowHook: Int => Unit = _ => ()
    private var nowCalls = 0
    def load(
        run: String = LoadRunA,
        src: RecordSource[ResearcherMetricsV2] = source(Map(P0 -> rowsP0, P1 -> rowsP1))
    ) =
      new MetricCacheLoader(
        fx.store,
        cache,
        registry,
        ledger,
        retrier,
        () => { nowCalls += 1; nowHook(nowCalls); Now },
        config
      ).load(fx.manifestUri, run, src)
  }

  test(
    "first load created = 3, reload unchanged = 3, same table state, RUN# LOADED with both loads"
  ) {
    val e = new Env
    val r1 = e.load()
    assertEquals(r1.outcome, LoadOutcome.Succeeded, r1.detail)
    assertEquals(
      (r1.counter("created"), r1.counter("unchanged"), r1.counter("rowsRead")),
      (3L, 0L, 3L)
    )
    val state = e.table.snapshot
    val r2 = e.load(LoadRunB)
    assertEquals(r2.outcome, LoadOutcome.Succeeded, r2.detail)
    assertEquals((r2.counter("created"), r2.counter("unchanged")), (0L, 3L))
    assertEquals(e.table.snapshot, state)
    assertEquals(e.cache.get(researcherA, GraphRunId, "w2016-2020"), Right(Some(m1)))
    val run = e.registry.registryRun(Store, GraphRunId).toOption.flatten.get
    assertEquals((run.state, run.loadRunIds), ("LOADED", Vector(LoadRunA, LoadRunB)))
    assert(r1.reportUri.isDefined && r2.reportUri.isDefined)
  }

  test("an ambiguous 500 on a put is retried and counted in ambiguousRetries; created stays 3") {
    val e = new Env
    e.table.injector.inject(FakeKeyValueTable.Ops.Put, appliedServerError)
    val r = e.load()
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals(r.counter("ambiguousRetries") >= 1L, true)
    assertEquals(r.counter("created") + r.counter("unchanged"), 3L)
    assertEquals(e.table.snapshot.size, 3)
  }

  test(
    "invalid rows are rejected before any write: INVALID_RECORD, GRAPH_RUN_MISMATCH, decode errors, row count"
  ) {
    val invalid = m1.copy(windowStartYear = 2017)
    val other = m2.copy(provenance = m2.provenance.copy(runId = OtherGraphRunId))
    val e = new Env(rowsP0 = Vector(invalid), rowsP1 = Vector(other, m3))
    val src = sourceWith(
      Map(
        P0 -> Vector(Right(invalid)),
        P1 -> Vector(Right(other), Right(m3), Left(RowError("r1:x", "ROW_DECODE_FAILED", "bad")))
      )
    )
    val r = e.load(src = src)
    assertEquals(r.code, Some("VALIDATION_FAILED"))
    assertEquals(
      r.rejected.map(_.reason).sorted,
      Vector("GRAPH_RUN_MISMATCH", "INVALID_RECORD", "ROW_COUNT_MISMATCH", "ROW_DECODE_FAILED")
    )
    assertEquals(e.table.snapshot, Vector())
    assertEquals(e.registry.registryRun(Store, GraphRunId), Right(None))
    assert(r.rejected.forall(x => x.graphRunId == GraphRunId && x.loadRunId == LoadRunA))
  }

  test("other content under a key is CONTENT_CONFLICT, never overwritten, and the load fails") {
    val e = new Env
    e.load()
    val changed = m3.copy(bridgeScore = Some(0.25))
    val r = e.load(LoadRunB, source(Map(P0 -> Vector(m1), P1 -> Vector(m2, changed))))
    assertEquals(r.code, Some("CONTENT_CONFLICT"))
    assertEquals((r.counter("unchanged"), r.counter("conflict")), (2L, 1L))
    assertEquals(e.cache.get(researcherB, GraphRunId, "w2020-2025"), Right(Some(m3)))
    assertEquals(
      e.registry.registryRun(Store, GraphRunId).toOption.flatten.map(_.state),
      Some("FAILED")
    )
  }

  test("m5: identical duplicate rows are counted in duplicateSkipped and written once") {
    val e = new Env(rowsP0 = Vector(m1, m2), rowsP1 = Vector(m2, m3))
    val r = e.load()
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals(
      (r.counter("rowsRead"), r.counter("duplicateSkipped"), r.counter("created")),
      (4L, 1L, 3L)
    )
    assertEquals(e.table.snapshot.size, 3)
    assertEquals(e.cache.get(researcherA, GraphRunId, "w2020-2025"), Right(Some(m2)))
  }

  test("m5: differing duplicates are DUPLICATE_KEY_CONFLICT in validation, before any write") {
    val changed = m3.copy(bridgeScore = Some(0.25))
    val e = new Env(rowsP0 = Vector(m1, changed), rowsP1 = Vector(m2, m3))
    val r = e.load()
    assertEquals(r.code, Some("VALIDATION_FAILED"))
    assertEquals(
      r.rejected.map(x => (x.recordId, x.reason)),
      Vector.fill(2)((s"$researcherB#w2020-2025", "DUPLICATE_KEY_CONFLICT"))
    )
    assertEquals(r.rejected.map(_.sourcePath).distinct.size, 2) // one copy per file
    assertEquals(e.table.snapshot, Vector())
    assertEquals(e.registry.registryRun(Store, GraphRunId), Right(None))
    assertEquals(r.counter("conflict"), 0L)
  }

  test("m2: a RUN# outcome and a ledger header that cannot be written are report issues") {
    val e = new Env
    e.cacheTable.beforeOp =
      op => if (op == "put") { e.cacheTable.failing = true; e.registryTable.failing = true }
    e.nowHook = n => if (n == 2) e.ledgerTable.failing = true // endedAt
    val r = e.load()
    assertEquals(r.code, Some("ACCESS_DENIED"))
    val issues = r.report.get.issues
    assertEquals(
      issues.map(i => (i.severity, i.code)).toSet,
      Set(
        (IssueSeverity.Error, "ACCESS_DENIED"),
        (IssueSeverity.Error, "RUN_OUTCOME_NOT_RECORDED"),
        (IssueSeverity.Error, "LEDGER_NOT_FINISHED")
      )
    )
    issues.filter(_.code != "ACCESS_DENIED").foreach { i =>
      assert(i.detail.contains("rerun the load of the same graph run"), i.detail)
    }
    assert(r.reportUri.isDefined, r.reportError.toString)
    e.registryTable.failing = false
    e.ledgerTable.failing = false
    assertEquals(
      e.registry.registryRun(Store, GraphRunId).toOption.flatten.map(_.state),
      Some("LOADING")
    )
    assertEquals(
      e.ledger.header(LoadRunA).toOption.flatten.get.get(Attr.State),
      Some(AttrValue.S("STARTED"))
    )
  }

  test("a manifest of another target or an unreadable manifest writes nothing") {
    val e = new Env
    val wrong =
      new MetricCacheLoader(graphStore(), e.cache, e.registry, e.ledger, retrier, () => Now, config)
        .load(ManifestUri, LoadRunA, source(Map.empty))
    assertEquals(wrong.code, Some("TARGET_MISMATCH"))
    val none = new MetricCacheLoader(
      new FakeObjectStore,
      e.cache,
      e.registry,
      e.ledger,
      retrier,
      () => Now,
      config
    )
      .load(ManifestUri, LoadRunA, source(Map.empty))
    assertEquals(none.code, Some("MANIFEST_NOT_FOUND"))
    assertEquals(e.table.snapshot, Vector())
  }

  // repair-03: real-looking AWS service codes still give a valid, written report.

  test("repair-03: cache put AccessDeniedException is STORE_AUTHORIZATION, report written") {
    val e = new Env
    e.table.injector.inject(FakeKeyValueTable.Ops.Put, InjectedFailure(ServiceErrors.AccessDenied))
    val report = ServiceErrors.assertWritten(
      e.fx.store,
      e.load(),
      "STORE_AUTHORIZATION",
      "serviceCode=AccessDeniedException"
    )
    assertEquals(
      report.issues.find(_.code == "STORE_AUTHORIZATION").map(_.detail),
      Some(
        "AUTHORIZATION: service error AccessDeniedException with HTTP status 400; " +
          "serviceCode=AccessDeniedException"
      )
    )
    assertEquals(
      e.registry.registryRun(Store, GraphRunId).toOption.flatten.map(_.state),
      Some("FAILED")
    )
  }

  test("repair-03: cache put ProvisionedThroughputExceededException past the bound") {
    val e = new Env
    e.table.injector.inject(
      FakeKeyValueTable.Ops.Put,
      ServiceErrors.times(ServiceErrors.Provisioned, 5)*
    )
    ServiceErrors.assertWritten(
      e.fx.store,
      e.load(),
      "RETRIES_EXHAUSTED",
      "ProvisionedThroughputExceededException"
    )
  }

  test("repair-03: registry ThrottlingException past the bound, report written, nothing cached") {
    val e = new Env
    e.registryTable.error = ServiceErrors.Throttling
    e.registryTable.failing = true
    ServiceErrors.assertWritten(e.fx.store, e.load(), "RETRIES_EXHAUSTED", "ThrottlingException")
    assertEquals(e.table.snapshot, Vector())
  }

  test("repair-03: verifier NoSuchBucket is STORE_MISSING_RESOURCE, report written") {
    val e = new Env
    e.fx.store.injector.inject(
      FakeObjectStore.Ops.Digest,
      InjectedFailure(ServiceErrors.NoSuchBucket)
    )
    ServiceErrors.assertWritten(
      e.fx.store,
      e.load(),
      "STORE_MISSING_RESOURCE",
      "serviceCode=NoSuchBucket"
    )
    assertEquals(e.table.snapshot, Vector())
  }
}
