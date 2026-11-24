package scholarchain.storage.load

import munit.FunSuite
import scholarchain.core.model.{LoadTarget, NeptuneCsv}
import scholarchain.storage.fixtures.NeptuneFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.fixtures.{ServiceErrors, SwitchTable}
import scholarchain.storage.graph.*
import scholarchain.storage.layout.StorageLayout
import scholarchain.storage.ports.*
import scholarchain.storage.repo.*
import scholarchain.storage.retry.{MonotonicClock, Sleeper}
import scholarchain.storage.testkit.{FakeCypher, FakeGraph, FakeObjectStore, InjectedFailure}
import scholarchain.storage.uri.S3Uri

/**
 * `NeptuneLoader` on the fakes (STORAGE.md sections 3.1, 3.2, 4.1, 4.5; section 9
 * `NeptuneLoaderSuite`), including the gate tests: ID equality (gate 2), evidence trace (gate 3),
 * idempotent reload and another run refused.
 */
class NeptuneLoaderSuite extends FunSuite {

  private val Now = "2026-11-23T10:00:00Z"
  private val Cluster = StoreInstance(LoadTarget.Neptune, "cluster-example")
  private val G = OccupantSlot.Graph
  private val RoleArn = "arn:aws:iam::000000000000:role/example-neptune-loader"

  private val config = NeptuneLoaderConfig(
    storeRoot = StoreRoot,
    graphRoot = GraphRoot,
    store = Cluster,
    loaderRoleArn = RoleArn,
    bucketRegion = "us-east-2",
    parallelism = "LOW",
    inFlight = 8,
    listLoaderJobsLimit = 50,
    pollInitialMillis = 5000L,
    pollMaxMillis = 60000L,
    pollTimeoutMillis = 1800000L,
    maxSubmissions = 3,
    codeVersion = "code-v1"
  )

  /** Fakes wired together; the clock advances only when the loader sleeps. */
  private final class Env(
      val objects: FakeObjectStore = store(),
      val registryTable: SwitchTable = new SwitchTable(fakeTable()),
      val ledgerTable: SwitchTable = new SwitchTable(fakeTable())
  ) {
    val graph = new FakeGraph(objects)
    FakeCypher.register(graph)
    val registry = new ArtifactRegistry(ops(registryTable), () => Now)
    val ledger = new RunLedger(ops(ledgerTable), 300000L)
    var nowHook: Int => Unit = _ => ()
    private var nowCalls = 0
    private val now: () => String = () => { nowCalls += 1; nowHook(nowCalls); Now }
    var time = 0L
    val clock: MonotonicClock = () => time
    val sleeper: Sleeper = (ms: Long) => time += ms

    def loader(
        bulk: GraphBulkLoader = graph,
        cfg: NeptuneLoaderConfig = config
    ): NeptuneLoader =
      new NeptuneLoader(
        objects,
        bulk,
        graph,
        registry,
        ledger,
        retrier,
        sleeper,
        clock,
        now,
        cfg
      )

    def load(run: String, bulk: GraphBulkLoader = graph, cfg: NeptuneLoaderConfig = config) =
      loader(bulk, cfg).load(ManifestUri, run, Some(S3ManifestUri))

    def occupant: Option[(String, OccupantState, String)] =
      registry.occupant(Cluster, G).toOption.flatten.map(o => (o.graphRunId, o.state, o.loadRunId))

    def steps(run: String): Vector[(String, StepState)] =
      ledger.steps(run, LoadTarget.Neptune, 50).toOption.get.map(s => (s.sk, s.state))

    def sources: Vector[String] = graph.requests.map(_.source)
  }

  /**
   * A bulk loader that delegates to `inner` and runs `before(n)` before the n-th start (1-based).
   */
  private class Hooked(inner: GraphBulkLoader, before: Int => Unit = _ => ())
      extends GraphBulkLoader {
    var starts = 0
    def startLoad(r: LoaderRequest): Either[StoreError, String] = {
      starts += 1; before(starts); inner.startLoad(r)
    }
    def loadStatus(id: String, page: Int): Either[StoreError, LoaderJobState] =
      inner.loadStatus(id, page)
    def listLoads(limit: Int): Either[StoreError, Vector[String]] = inner.listLoads(limit)
  }

  private def source(set: String, part: String = "part-00000.csv"): String =
    S3Uri.render(S3Uri.parse(s"s3a://$Bucket/$CsvDir/$set/$part").toOption.get)

  private val vertexSources = Vector(source("vertices-researcher"), source("vertices-work"))
  private val edgeSources = Vector(
    source("edges-authored"),
    source("edges-coauthored-with"),
    source("edges-coauthored-with", "part-00001.csv")
  )

  test("first load: vertices before edges, s3:// sources, section 3.1 parameters, LOADED, report") {
    val env = new Env
    val r = env.load(LoadRunA)
    assertEquals((r.outcome, r.code), (LoadOutcome.Succeeded, None))
    assertEquals(env.sources, vertexSources ++ edgeSources)
    env.graph.requests.foreach { q =>
      assertEquals(
        (
          q.format,
          q.iamRoleArn,
          q.region,
          q.mode,
          q.failOnError,
          q.parallelism,
          q.updateSingleCardinalityProperties,
          q.queueRequest
        ),
        ("csv", RoleArn, "us-east-2", "NEW", "TRUE", "LOW", "TRUE", "TRUE")
      )
    }
    assertEquals(env.occupant, Some((GraphRunId, OccupantState.Loaded, LoadRunA)))
    val run = env.registry.registryRun(Cluster, GraphRunId).toOption.flatten.get
    assertEquals((run.state, run.loadRunIds), ("LOADED", Vector(LoadRunA)))
    assertEquals(env.steps(LoadRunA).map(_._2).distinct, Vector(StepState.Succeeded))
    assertEquals(env.steps(LoadRunA).size, 6)
    val header = env.ledger.header(LoadRunA).toOption.flatten.get
    assertEquals(header.get(Attr.State), Some(AttrValue.S("SUCCEEDED")))
    val report = r.report.get
    assertEquals(report.counters("elementsExpected"), 6L)
    assertEquals(report.counters("elementsCounted"), 6L)
    assertEquals(report.counters("filesLoaded"), 5L)
    assertEquals(report.counters("submissions"), 5L)
    assertEquals(report.issues, Vector.empty)
    assertEquals(
      report.provenanceIds,
      Vector("ds1:dblp:2026-10-01", "ds1:openalex:2026-09-30", GraphRunId)
    )
    val uri =
      StorageLayout.loadReport(StoreRoot, LoadTarget.Neptune, GraphRunId, LoadRunA).toOption.get
    assertEquals(r.reportUri, Some(uri))
    val stored = env.objects.get(S3Uri.parse(uri).toOption.get).toOption.flatten.get
    assertEquals(LoadReport.parse(new String(stored.bytes, "UTF-8")), Right(report))
    assertEquals(r.loadIds.size, 5)
  }

  test(
    "gate 2: Neptune IDs equal the Spark CSV ~id values byte for byte (snapshot, id() in Q1 and Q4)"
  ) {
    val env = new Env
    env.load(LoadRunA)
    val csvIds = defaultFiles().flatMap(f => Rfc4180.parse(f.text).toOption.get.drop(1).map(_.head))
    val snap = env.graph.snapshot
    assertEquals((snap.vertices.keySet ++ snap.edges.keySet), csvIds.toSet)
    snap.vertices.keySet.foreach(id => assert(csvIds.contains(id), id))
    val q4 = CypherQueries.researcherVertex(ResearcherA, GraphRunId).toOption.get
    val v =
      CypherQueries.run(env.graph, q4).flatMap(CypherQueries.decodeResearcher).toOption.flatten.get
    assertEquals(v.researcherId.getBytes("UTF-8").toVector, ResearcherA.getBytes("UTF-8").toVector)
    assertEquals(v.displayName, Some("Josiah Carberry"))
    val q1 = CypherQueries.neighbours(ResearcherA, Window, GraphRunId, ResultLimit.L10).toOption.get
    val n =
      CypherQueries.run(env.graph, q1).flatMap(CypherQueries.decodeNeighbours(_, 10)).toOption.get
    assertEquals(
      n.map(x => (x.coauthorId, x.edgeId, x.coauthorEdgeId)),
      Vector((ResearcherB, Coauthored, coauthorEdgeId))
    )
    assertEquals(snap.vertices(Work).properties("title"), Title)
  }

  test(
    "gate 3: each COAUTHORED_WITH edge resolves to its supporting Work and both AUTHORED edges"
  ) {
    val env = new Env
    env.load(LoadRunA)
    val q2 = CypherQueries.pairEdge(ResearcherA, ResearcherB, Window, GraphRunId).toOption.get
    val edge =
      CypherQueries.run(env.graph, q2).flatMap(CypherQueries.decodePairEdge).toOption.flatten.get
    assertEquals(
      (edge.edgeId, edge.coauthorEdgeId, edge.supportingWorkIds),
      (Coauthored, coauthorEdgeId, Vector(Work))
    )
    val q5 = CypherQueries
      .supportingWorks(ResearcherA, ResearcherB, edge.supportingWorkIds, GraphRunId)
      .toOption
      .get
    val works = CypherQueries.run(env.graph, q5).flatMap(CypherQueries.decodeWorks).toOption.get
    assertEquals(works, Vector(WorkRow(Work, Some(Title), Some(2021L))))
    assertEquals(works.size.toLong, edge.jointPublicationCount)
  }

  test(
    "gate 3: a broken trace (one AUTHORED edge missing) is rejected before any request or claim"
  ) {
    val files = defaultFiles().map(f =>
      if (f.set == "edges-authored")
        f.copy(text = csv(NeptuneCsv.AuthoredEdgeHeader, Vector(authoredRows().head)))
      else f
    )
    val env = new Env(store(files))
    val r = env.load(LoadRunA)
    assertEquals(r.code, Some("VALIDATION_FAILED"))
    assertEquals(r.rejected.map(_.reason), Vector("COAUTHOR_EVIDENCE_MISSING"))
    assertEquals(env.graph.requests, Vector.empty)
    assertEquals(env.occupant, None)
    val rej = StorageLayout
      .rejectedRecords(StoreRoot, LoadTarget.Neptune, GraphRunId, LoadRunA)
      .toOption
      .get
    val lines =
      new String(env.objects.get(S3Uri.parse(rej).toOption.get).toOption.flatten.get.bytes, "UTF-8")
    assertEquals(
      lines.split("\n").toVector.map(RejectedRecord.parseLine(_).map(_.reason)),
      Vector(Right("COAUTHOR_EVIDENCE_MISSING"))
    )
    assertEquals(
      env.ledger.header(LoadRunA).toOption.flatten.get.get(Attr.State),
      Some(AttrValue.S("FAILED"))
    )
  }

  test("idempotent reload of the same run: equal graph, duplicates recorded without a warning") {
    val env = new Env
    env.load(LoadRunA)
    val first = env.graph.snapshot
    val r = env.load(LoadRunB)
    assertEquals(r.outcome, LoadOutcome.Succeeded)
    assertEquals(env.graph.snapshot, first)
    assertEquals(r.report.get.counters("totalDuplicates"), 6L)
    assertEquals(r.report.get.issues, Vector.empty)
    assertEquals(env.occupant, Some((GraphRunId, OccupantState.Loaded, LoadRunB)))
    assertEquals(
      env.registry.registryRun(Cluster, GraphRunId).toOption.flatten.get.loadRunIds,
      Vector(LoadRunA, LoadRunB)
    )
  }

  test(
    "another graph run is refused (GRAPH_HOLDS_OTHER_RUN), also when it FAILED; nothing is sent"
  ) {
    Vector(true, false).foreach { loaded =>
      val env = new Env
      env.registry.claim(Cluster, G, OtherGraphRunId, LoadRunC)
      if (loaded) env.registry.markLoaded(Cluster, G, LoadRunC)
      else env.registry.markFailed(Cluster, G, LoadRunC)
      val r = env.load(LoadRunA)
      assertEquals(r.code, Some("GRAPH_HOLDS_OTHER_RUN"))
      assertEquals(env.graph.requests, Vector.empty)
      assertEquals(env.occupant.map(_._1), Some(OtherGraphRunId))
    }
  }

  test("partial failure then a same-run retry (FAILED -> LOADING) completes the graph") {
    val env = new Env
    env.graph.scriptStatus(source("edges-coauthored-with"), LoaderJobStatus.Failed)
    val r1 = env.load(LoadRunA)
    assertEquals(r1.code, Some("LOAD_FAILED"))
    assertEquals(env.occupant.map(_._2), Some(OccupantState.Failed))
    assert(env.graph.snapshot.edges.contains(AuthoredA)) // data loaded before the failure persists
    val r2 = env.load(LoadRunB)
    assertEquals(r2.outcome, LoadOutcome.Succeeded)
    assertEquals(env.occupant, Some((GraphRunId, OccupantState.Loaded, LoadRunB)))
    assert(env.graph.snapshot.edges.contains(Coauthored))
  }

  test("SOURCE_PREFIX_NOT_UNIQUE: refused before the claim and before any request") {
    val f = defaultFiles().head
    val env = new Env(store(extra = Vector(s"${f.key}.bak" -> "x")))
    val r = env.load(LoadRunA)
    assertEquals(r.code, Some("SOURCE_PREFIX_NOT_UNIQUE"))
    assertEquals(
      r.rejected.map(x => (x.reason, x.sourcePath)),
      Vector(("SOURCE_PREFIX_NOT_UNIQUE", f.path))
    )
    assertEquals((env.graph.requests, env.occupant), (Vector.empty, None))
  }

  test("the invocation is in loadRunIds before the first StartLoaderJob (R-D7-2 MINOR-1)") {
    val env = new Env
    var seen: Option[Vector[String]] = None
    val hooked = new Hooked(
      env.graph,
      n =>
        if (n == 1)
          seen = env.registry.registryRun(Cluster, GraphRunId).toOption.flatten.map(_.loadRunIds)
    )
    assertEquals(env.load(LoadRunA, hooked).outcome, LoadOutcome.Succeeded)
    assertEquals(seen, Some(Vector(LoadRunA)))
  }

  test("ambiguous StartLoaderJob: one untracked match is adopted and not resubmitted") {
    val env = new Env
    env.graph.injector.inject(FakeGraph.Ops.StartLoad, appliedServerError)
    val r = env.load(LoadRunA)
    assertEquals(r.outcome, LoadOutcome.Succeeded)
    assertEquals(env.sources, vertexSources ++ edgeSources)
    val c = r.report.get.counters
    assertEquals((c("adoptedLoads"), c("ambiguousSubmissions")), (1L, 1L))
    val step = env.ledger.step(LoadRunA, StepRef.File(LoadTarget.Neptune, 3)).toOption.flatten.get
    assertEquals(step.item.get("adopted"), Some(AttrValue.Bool(true)))
  }

  test("ambiguous StartLoaderJob: no match in two listings, so the file is resubmitted once") {
    val env = new Env
    env.graph.injector.inject(FakeGraph.Ops.StartLoad, serverError)
    val r = env.load(LoadRunA)
    assertEquals(r.outcome, LoadOutcome.Succeeded)
    assertEquals(env.sources, vertexSources.head +: (vertexSources ++ edgeSources))
    assertEquals(env.graph.injector.calls(FakeGraph.Ops.ListLoads), 2)
    assertEquals(r.report.get.counters("submissions"), 6L)
  }

  test("ambiguous StartLoaderJob: two untracked matches stop the target with AMBIGUOUS_LOAD") {
    val env = new Env
    val req = LoaderRequest.forFile(vertexSources.head, RoleArn, "us-east-2", "LOW")
    env.graph.startLoad(req)
    env.graph.startLoad(req)
    env.graph.injector.inject(FakeGraph.Ops.StartLoad, serverError)
    val r = env.load(LoadRunA)
    assertEquals(r.code, Some("AMBIGUOUS_LOAD"))
    assert(r.detail.contains("load-0001") && r.detail.contains("load-0002"), r.detail)
    assertEquals(env.sources.size, 3)
    assertEquals(env.occupant.map(_._2), Some(OccupantState.Failed))
  }

  test(
    "ambiguous StartLoaderJob: an untracked load whose source cannot be read is AMBIGUOUS_LOAD"
  ) {
    val env = new Env
    env.graph.startLoad(LoaderRequest.forFile(vertexSources.head, RoleArn, "us-east-2", "LOW"))
    env.graph.injector.inject(FakeGraph.Ops.StartLoad, serverError)
    val blind = new Hooked(env.graph) {
      override def loadStatus(id: String, page: Int) =
        env.graph.loadStatus(id, page).map(_.copy(sourceUri = None))
    }
    val r = env.load(LoadRunA, blind)
    assertEquals(r.code, Some("AMBIGUOUS_LOAD"))
    assert(r.detail.contains("cannot be read"), r.detail)
  }

  test("success check: one label off is ELEMENT_COUNT_MISMATCH; totalRecords differences warn") {
    val env = new Env
    env.graph.registerQuery(CypherQueries.CountWork)((_, _) =>
      Right(Vector(Map("c" -> ujson.Num(0))))
    )
    val r = env.load(LoadRunA)
    assertEquals(r.code, Some("ELEMENT_COUNT_MISMATCH"))
    assertEquals(r.detail, "Work expected 1 counted 0")
    assertEquals(env.occupant.map(_._2), Some(OccupantState.Failed))
    val task =
      env.ledger
        .step(LoadRunA, StepRef.Task(LoadTarget.Neptune, "success-check"))
        .toOption
        .flatten
        .get
    assertEquals(task.state, StepState.Failed)

    val env2 = new Env
    val counting = new Hooked(env2.graph) {
      override def loadStatus(id: String, page: Int) =
        env2.graph.loadStatus(id, page).map(s => s.copy(totalRecords = s.totalRecords * 3))
    }
    val r2 = env2.load(LoadRunA, counting)
    assertEquals(r2.outcome, LoadOutcome.Succeeded)
    assertEquals(r2.report.get.issues.map(_.code).distinct, Vector("TOTAL_RECORDS_MISMATCH"))
    assertEquals(r2.report.get.issues.size, 4) // the header-only part has 0 * 3 = 0
  }

  test(
    "a retryable status is resubmitted (at most 3 submissions per file, then RETRIES_EXHAUSTED)"
  ) {
    val env = new Env
    env.graph.scriptStatus(vertexSources(1), LoaderJobStatus.S3ReadError)
    assertEquals(env.load(LoadRunA).outcome, LoadOutcome.Succeeded)
    assertEquals(env.sources.count(_ == vertexSources(1)), 2)
    val step = env.ledger.step(LoadRunA, StepRef.File(LoadTarget.Neptune, 4)).toOption.flatten.get
    assertEquals((step.state, step.attempts), (StepState.Succeeded, 2L))

    val env2 = new Env
    (1 to 3).foreach(_ => env2.graph.scriptStatus(vertexSources(1), LoaderJobStatus.DataDeadlock))
    val r = env2.load(LoadRunA)
    assertEquals(r.code, Some("RETRIES_EXHAUSTED"))
    assertEquals(env2.sources.count(_ == vertexSources(1)), 3)
  }

  test("polling: 5 s doubling; past the per-load bound the step is TIMED_OUT (LOAD_TIMED_OUT)") {
    val env = new Env
    env.graph.setPollsInProgress(1000)
    val r = env.load(LoadRunA, cfg = config.copy(pollTimeoutMillis = 20000L))
    assertEquals(r.code, Some("LOAD_TIMED_OUT"))
    assertEquals(env.time, 15000L) // slept 5 s and 10 s; the next 20 s would pass the bound
    val step = env.ledger.step(LoadRunA, StepRef.File(LoadTarget.Neptune, 3)).toOption.flatten.get
    assertEquals(step.state, StepState.TimedOut)
  }

  test(
    "crash after submit (R-D7-2 MINOR-1): the next invocation adopts recorded loads, no duplicate"
  ) {
    val env = new Env
    val crashing =
      new Hooked(env.graph, n => if (n == 3) throw new RuntimeException("loader process died"))
    intercept[RuntimeException](env.load(LoadRunA, crashing))
    assertEquals(env.occupant, Some((GraphRunId, OccupantState.Loading, LoadRunA)))
    assertEquals(env.sources, vertexSources)
    assertEquals(env.load(LoadRunB).code, Some("OCCUPANT_BUSY"))
    assertEquals(env.sources, vertexSources)
    assert(env.registry.abandonLoad(Cluster, G, LoadRunA, GraphRunId).isRight)
    val r = env.load(LoadRunC)
    assertEquals(r.outcome, LoadOutcome.Succeeded)
    assertEquals(env.sources, vertexSources ++ edgeSources) // each file submitted once overall
    assertEquals(r.report.get.counters("adoptedLoads"), 2L)
    assertEquals(r.report.get.counters("submissions"), 3L)
    assertEquals(env.occupant, Some((GraphRunId, OccupantState.Loaded, LoadRunC)))
  }

  /** A crashed invocation A with both vertex loads recorded, abandoned; ready for a retry. */
  private def crashedAfterVertices(): Env = {
    val env = new Env
    val crashing =
      new Hooked(env.graph, n => if (n == 3) throw new RuntimeException("loader process died"))
    intercept[RuntimeException](env.load(LoadRunA, crashing))
    assert(env.registry.abandonLoad(Cluster, G, LoadRunA, GraphRunId).isRight)
    env
  }

  /** `env.graph` with every status's `sourceUri` replaced by `f(original)`. */
  private def statusSource(env: Env)(f: Option[String] => Option[String]): GraphBulkLoader =
    new Hooked(env.graph) {
      override def loadStatus(id: String, page: Int) =
        env.graph.loadStatus(id, page).map(s => s.copy(sourceUri = f(s.sourceUri)))
    }

  test("NIT-2 (S8-1): an earlier header with another manifestSha256 is not adopted (priorLoads)") {
    val env = crashedAfterVertices()
    val key = ItemKey(LoadRunA, RunLedger.HeaderSk)
    val h = env.ledgerTable.get(key, consistent = true).toOption.flatten.get
    val forged = h.updated("manifestSha256", AttrValue.S("f" * 64))
    assert(env.ledgerTable.put(forged, None).isRight)
    val r = env.load(LoadRunC)
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals(r.report.get.counters.getOrElse("adoptedLoads", 0L), 0L)
    assertEquals(env.sources, vertexSources ++ vertexSources ++ edgeSources)
  }

  test("NIT-2 (S8-1): a recorded load whose Neptune sourceUri is another file is not adopted") {
    val env = crashedAfterVertices()
    val other = source("vertices-other")
    val r = env.load(LoadRunC, statusSource(env)(_.map(_ => other)))
    assertEquals(r.report.flatMap(_.counters.get("adoptedLoads")).getOrElse(0L), 0L)
    assertEquals(env.sources.take(4), vertexSources ++ vertexSources)
  }

  test("NIT-3 (S8-1): a running recorded load with no sourceUri stops AMBIGUOUS_LOAD") {
    val env = crashedAfterVertices()
    val r = env.load(LoadRunC, statusSource(env)(_ => None))
    assertEquals(r.code, Some("AMBIGUOUS_LOAD"))
    assertEquals(env.sources, vertexSources) // nothing resubmitted
  }

  test("OCCUPANT_LOST (R-D7-2 MINOR-2): abandoned and re-claimed between two submissions") {
    val env = new Env
    // The re-claim happens right after the first request returns, before the second re-check.
    val early = new Hooked(env.graph) {
      override def startLoad(r: LoaderRequest) = {
        val out = env.graph.startLoad(r)
        if (env.graph.requests.size == 1) {
          env.registry.abandonLoad(Cluster, G, LoadRunA, GraphRunId)
          env.registry.claim(Cluster, G, GraphRunId, LoadRunC)
        }
        out
      }
    }
    val r = env.load(LoadRunA, early)
    assertEquals(r.code, Some("OCCUPANT_LOST"))
    assertEquals(env.sources, Vector(vertexSources.head))
    assertEquals(env.occupant, Some((GraphRunId, OccupantState.Loading, LoadRunC)))
    val finalTransition = env.registry.markLoaded(Cluster, G, LoadRunA)
    assertEquals(
      finalTransition.left.toOption.flatMap(_.toOption).map(_.code),
      Some("OCCUPANT_LOST")
    )
    val work = env.ledger.step(LoadRunA, StepRef.File(LoadTarget.Neptune, 4)).toOption.flatten.get
    assertEquals(work.state, StepState.Failed)
  }

  test(
    "m1: a timed-out load is adopted by the same-run retry while Neptune runs it, not resubmitted"
  ) {
    val env = new Env
    env.graph.setPollsInProgress(4)
    val r1 = env.load(LoadRunA, cfg = config.copy(pollTimeoutMillis = 20000L))
    assertEquals(r1.code, Some("LOAD_TIMED_OUT"))
    assertEquals(
      env.sources,
      vertexSources
    ) // both vertex loads submitted, then the first timed out
    assertEquals(
      env.steps(LoadRunA).collect { case (sk, st) if sk.endsWith("00003") => st },
      Vector(StepState.TimedOut)
    )
    assertEquals(
      env.steps(LoadRunA).collect { case (sk, st) if sk.endsWith("00004") => st },
      Vector(StepState.Running)
    )
    assertEquals(env.occupant.map(_._2), Some(OccupantState.Failed))
    // load-0001 has 1 in-progress status read left, load-0002 has 4: both still run in Neptune.
    val r2 = env.load(LoadRunB)
    assertEquals(r2.outcome, LoadOutcome.Succeeded, r2.detail)
    assertEquals(env.sources, vertexSources ++ edgeSources) // no vertex file submitted twice
    val c = r2.report.get.counters
    assertEquals((c("adoptedLoads"), c("submissions"), c("filesLoaded")), (2L, 3L, 5L))
    val adopted =
      env.ledger.step(LoadRunB, StepRef.File(LoadTarget.Neptune, 3)).toOption.flatten.get
    assertEquals(
      (adopted.state, adopted.item.get("neptuneLoadId"), adopted.item.get("adopted")),
      (StepState.Succeeded, Some(AttrValue.S("load-0001")), Some(AttrValue.Bool(true)))
    )
    assertEquals(env.occupant, Some((GraphRunId, OccupantState.Loaded, LoadRunB)))
  }

  test("m1: a load recorded FAILED that Neptune reports failed is resubmitted, not adopted") {
    val env = new Env
    env.graph.scriptStatus(vertexSources.head, LoaderJobStatus.Failed)
    assertEquals(env.load(LoadRunA).code, Some("LOAD_FAILED"))
    val r2 = env.load(LoadRunB)
    assertEquals(r2.outcome, LoadOutcome.Succeeded, r2.detail)
    assertEquals(env.sources.count(_ == vertexSources.head), 2)
    assertEquals(r2.report.get.counters.getOrElse("adoptedLoads", 0L), 1L) // load-0002 (RUNNING)
  }

  test("m1, m2: failed cleanup writes after LOAD_TIMED_OUT are report issues naming abandon-load") {
    val env = new Env
    env.graph.setPollsInProgress(1000)
    var reads = 0
    val switching = new Hooked(env.graph) {
      override def loadStatus(id: String, page: Int) = {
        val r = env.graph.loadStatus(id, page)
        reads += 1
        if (reads == 3) { env.registryTable.failing = true; env.ledgerTable.failing = true }
        r
      }
    }
    val r = env.load(LoadRunA, switching, config.copy(pollTimeoutMillis = 20000L))
    assertEquals(r.code, Some("LOAD_TIMED_OUT"))
    val issues = r.report.get.issues
    assertEquals(
      issues.map(i => (i.severity, i.code)),
      Vector(
        (IssueSeverity.Error, "STEP_NOT_RECORDED"),
        (IssueSeverity.Error, "LOAD_TIMED_OUT"),
        (IssueSeverity.Error, "OCCUPANT_NOT_RELEASED"),
        (IssueSeverity.Error, "RUN_OUTCOME_NOT_RECORDED"),
        (IssueSeverity.Error, "LEDGER_NOT_FINISHED")
      )
    )
    val abandon =
      s"abandon-load --store neptune --neptune-cluster-id cluster-example --load-run $LoadRunA " +
        s"--confirm-run $GraphRunId"
    Vector("OCCUPANT_NOT_RELEASED", "RUN_OUTCOME_NOT_RECORDED", "LEDGER_NOT_FINISHED").foreach {
      c =>
        val d = issues.find(_.code == c).get.detail
        assert(d.contains(abandon), s"$c: $d")
    }
    assert(issues.head.detail.contains("file 3 (load load-0001) TIMED_OUT"), issues.head.detail)
    assert(r.reportUri.isDefined, r.reportError.toString) // the report is still written
    env.registryTable.failing = false
    env.ledgerTable.failing = false
    assertEquals(env.occupant, Some((GraphRunId, OccupantState.Loading, LoadRunA)))
    assertEquals(
      env.ledger.header(LoadRunA).toOption.flatten.get.get(Attr.State),
      Some(AttrValue.S("STARTED"))
    )
    // The human's next step works, then the same-run retry adopts the still-running loads.
    assert(env.registry.abandonLoad(Cluster, G, LoadRunA, GraphRunId).isRight)
    env.graph.setPollsInProgress(0)
    val r2 = env.load(LoadRunB, cfg = config.copy(pollTimeoutMillis = 100000000L))
    assertEquals(r2.outcome, LoadOutcome.Succeeded, r2.detail)
    assertEquals(env.sources, vertexSources ++ edgeSources)
  }

  test("m2: a ledger header not finished after a successful load is a WARNING, outcome kept") {
    val env = new Env
    env.nowHook = n => if (n == 2) env.ledgerTable.failing = true // endedAt: after LOADED
    val r = env.load(LoadRunA)
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals(
      r.report.get.issues.map(i => (i.severity, i.code)),
      Vector((IssueSeverity.Warning, "LEDGER_NOT_FINISHED"))
    )
    assert(r.reportUri.isDefined, r.reportError.toString)
    assertEquals(env.occupant, Some((GraphRunId, OccupantState.Loaded, LoadRunA)))
  }

  test("a manifest that cannot be read gives no report and sends nothing") {
    val env = new Env(new FakeObjectStore)
    val r = env.load(LoadRunA)
    assertEquals((r.code, r.report), (Some("MANIFEST_NOT_FOUND"), None))
    assertEquals(env.graph.requests, Vector.empty)
  }

  // repair-03: real-looking AWS service codes still give a valid, written report.

  test("repair-03: StartLoaderJob AccessDeniedException is STORE_AUTHORIZATION, report written") {
    val env = new Env
    env.graph.injector.inject(FakeGraph.Ops.StartLoad, InjectedFailure(ServiceErrors.AccessDenied))
    val r = env.load(LoadRunA)
    val report = ServiceErrors.assertWritten(
      env.objects,
      r,
      "STORE_AUTHORIZATION",
      "serviceCode=AccessDeniedException"
    )
    assertEquals(
      report.issues.map(i => (i.code, i.detail)),
      Vector(
        "STORE_AUTHORIZATION" ->
          ("StartLoaderJob: service error AccessDeniedException with HTTP status 400; " +
            "serviceCode=AccessDeniedException")
      )
    )
    assertEquals(env.occupant.map(_._2), Some(OccupantState.Failed))
  }

  test("repair-03: StartLoaderJob ThrottlingException past the bound is RETRIES_EXHAUSTED") {
    val env = new Env
    env.graph.injector.inject(
      FakeGraph.Ops.StartLoad,
      ServiceErrors.times(ServiceErrors.Throttling, 5)*
    )
    ServiceErrors.assertWritten(
      env.objects,
      env.load(LoadRunA),
      "RETRIES_EXHAUSTED",
      "ThrottlingException"
    )
  }

  test("repair-03: verifier NoSuchBucket is STORE_MISSING_RESOURCE; nothing sent, report written") {
    val env = new Env
    env.objects.injector
      .inject(FakeObjectStore.Ops.Digest, InjectedFailure(ServiceErrors.NoSuchBucket))
    val r = env.load(LoadRunA)
    ServiceErrors.assertWritten(
      env.objects,
      r,
      "STORE_MISSING_RESOURCE",
      "serviceCode=NoSuchBucket"
    )
    assertEquals(env.graph.requests, Vector.empty)
  }

  test(
    "repair-03: registry ProvisionedThroughputExceededException past the bound, report written"
  ) {
    val env = new Env
    env.registryTable.error = ServiceErrors.Provisioned
    env.registryTable.failing = true
    ServiceErrors.assertWritten(
      env.objects,
      env.load(LoadRunA),
      "RETRIES_EXHAUSTED",
      "ProvisionedThroughputExceededException"
    )
    assertEquals(env.graph.requests, Vector.empty)
  }

  test("repair-03: a cleanup write denied with AccessDeniedException keeps the service code") {
    val env = new Env
    env.graph.injector.inject(
      FakeGraph.Ops.StartLoad,
      ServiceErrors.times(ServiceErrors.Throttling, 5)*
    )
    env.registryTable.error = ServiceErrors.AccessDenied
    env.registryTable.beforeOp = _ =>
      if (env.graph.injector.calls(FakeGraph.Ops.StartLoad) >= 5) env.registryTable.failing = true
    val report = ServiceErrors.assertWritten(
      env.objects,
      env.load(LoadRunA),
      "RETRIES_EXHAUSTED",
      "ThrottlingException"
    )
    val occ = report.issues.find(_.code == "OCCUPANT_NOT_RELEASED").get
    assert(occ.detail.contains("STORE_AUTHORIZATION"), occ.detail)
    assert(occ.detail.contains("serviceCode=AccessDeniedException"), occ.detail)
  }
}
