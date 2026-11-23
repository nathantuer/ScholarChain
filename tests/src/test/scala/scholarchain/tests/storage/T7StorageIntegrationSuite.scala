package scholarchain.tests.storage

import java.nio.charset.StandardCharsets
import java.nio.file.{Files as JFiles, Path}

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.spark.sql.Row

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.layout.{GraphLayout, RunCompletion}
import scholarchain.core.model.*
import scholarchain.spark.{GraphRun, SparkSessions}
import scholarchain.storage.load.*
import scholarchain.storage.parquet.ParquetRows
import scholarchain.storage.ports.*
import scholarchain.storage.repo.*
import scholarchain.storage.retry.{MonotonicClock, Retrier, RetryPolicy, Sleeper}
import scholarchain.storage.testkit.*
import scholarchain.storage.uri.{S3Location, S3Uri}
import scholarchain.storage.vectors.*

/**
 * Work order T7: the bounded local storage integration suite (README :1420; Phase 7 gate items
 * README :1426-1430 that can be shown locally). A small synthetic Phase 6 graph run is built in the
 * test (`GraphRun`, `local[2]` master, synthetic curated and entity-resolution inputs from
 * [[T7GraphFixtures]]), twice with two graph run IDs (A and B) into one graph root. Its `NEPTUNE`,
 * `DYNAMODB` and `S3_VECTORS` load manifests are then loaded through the storage loaders into the
 * `testkit` fakes, and gates 1-5 (and the local part of gate 6) are asserted.
 *
 * Stand-in for S3 (documented, test-only): every file of the local graph root is seeded into a
 * [[FakeObjectStore]] under `s3a://t7-graph-bucket/output/graph/...` with its bytes unchanged,
 * except the four `load-manifest.json` files, whose `file://` graph-root prefix is replaced by the
 * `s3a://` root (the manifests GraphRun writes on EMR with an `s3a://` root), and the two
 * `_RUN_COMPLETE.json` markers, whose manifest entries are re-measured accordingly. Every data file
 * (Neptune CSV, Parquet) is byte-identical to Spark's output. Local checksum side files (`*.crc`),
 * which S3A never writes, are not seeded. Long-text copies (`textRef`) do not occur: the production
 * job 10 threshold (2,000 code points) is used, so no summary has a `file://` textRef.
 *
 * Embeddings are literal 4-value vectors (no model call). No AWS, no network.
 */
class T7StorageIntegrationSuite extends munit.FunSuite {

  import T7GraphFixtures.*

  // Two full local GraphRuns happen inside the first test that touches the world.
  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(10, "min")

  private def r[A](e: Either[String, A]): A = e.fold(m => fail(m), identity)

  private val RunA = "run1:00000000-0000-4000-8000-0000000000c3"
  private val RunB = "run1:00000000-0000-4000-8000-0000000000c4"
  private val LabelA = "run-00000000-0000-4000-8000-0000000000c3"

  private val GraphBucket = "t7-graph-bucket"
  private val S3GraphRoot = s"s3a://$GraphBucket/output/graph"
  private val StoreRoot = "s3://t7-store-bucket/scholarchain"
  private val Now = "2026-11-23T12:00:00Z"
  private val Dim = 4

  // Load invocation run IDs (each loader invocation is its own run, STORAGE.md section 1).
  private val NeptuneA1 = "run1:00000000-0000-4000-8000-0000000007a1"
  private val MetricsA1 = "run1:00000000-0000-4000-8000-0000000007a2"
  private val VectorsA1 = "run1:00000000-0000-4000-8000-0000000007a3"
  private val NeptuneA2 = "run1:00000000-0000-4000-8000-0000000007a4"
  private val MetricsA2 = "run1:00000000-0000-4000-8000-0000000007a5"
  private val VectorsA2 = "run1:00000000-0000-4000-8000-0000000007a6"
  private val NeptuneB1 = "run1:00000000-0000-4000-8000-0000000007b1"
  private val MetricsB1 = "run1:00000000-0000-4000-8000-0000000007b2"
  private val VectorsB1 = "run1:00000000-0000-4000-8000-0000000007b3"

  private val retrier: Retrier = Retrier.noWait(RetryPolicy.Default)
  private val schemas: Vector[IndexSchema] = r(IndexSchemas.all(Dim))

  private val NeptuneStore = StoreInstance(LoadTarget.Neptune, "t7-cluster")
  private val DynamoStore = StoreInstance(LoadTarget.DynamoDb, "t7-tables")
  private val VectorStoreId = StoreInstance(LoadTarget.S3Vectors, "t7-vector-bucket")

  // ---------------------------------------------------------------------------------------------
  // World: two local graph runs, a Spark oracle, and the seeded fake object store.
  // ---------------------------------------------------------------------------------------------

  /** A Spark `CoauthorEdge` row (the `ce1:` evidence of a `COAUTHORED_WITH` edge). */
  final case class CeRow(
      edgeId: String,
      researcherA: String,
      researcherB: String,
      windowStartYear: Int,
      windowEndYear: Int,
      joint: Long,
      first: Int,
      last: Int,
      works: Vector[String],
      complete: Boolean
  )

  /** What Spark itself reads back from run A's Parquet output (the independent oracle). */
  final case class Oracle(
      windows: Vector[String],
      nodeIds: Map[String, Set[String]],
      edgeIds: Map[String, Set[String]],
      coauthorRows: Vector[CeRow],
      metrics: Map[(String, String), Long],
      summaries: Map[String, (String, String, Option[String])]
  )

  final class World(
      val tmp: Path,
      val tree: Tree,
      val objects: FakeObjectStore,
      val oracle: Oracle,
      val translatedManifests: Int
  )

  private def graphArgs(t: Tree, cfg: Path, run: String): Seq[String] = Seq(
    "--curated-root",
    t.curatedRoot,
    "--hadoop-run",
    HadoopRun,
    "--er-root",
    t.erRoot,
    "--er-run",
    ErRun,
    "--graph-root",
    t.graphRoot,
    "--graph-run",
    run,
    "--started-at",
    "2026-11-21T00:00:00Z",
    "--config",
    cfg.toString,
    "--master",
    "local[2]"
  )

  private def manifestUri(root: String, run: String, tpe: String): String =
    r(GraphLayout.dir(root, "load-manifests", tpe, TimeWindow.AllLabel, run)) + "load-manifest.json"

  private def localOf(fileUri: String): Path = Path.of(new java.net.URI(fileUri))

  private def buildWorld(): World = {
    val tmp = JFiles.createTempDirectory("scholarchain-t7-")
    val tree = T7GraphFixtures.write(JFiles.createDirectories(tmp.resolve("tree")))
    val cfg = tmp.resolve("graph.conf")
    JFiles.writeString(cfg, ConfigText)
    Seq(RunA, RunB).foreach { run =>
      GraphRun.execute(graphArgs(tree, cfg, run), new Configuration()) match {
        case Left(f) => fail(s"GraphRun $run failed: ${f.messages.mkString("; ")}")
        case Right(_) => ()
      }
    }
    val oracle = readOracle(tmp, tree)
    val (objects, translated) = seed(tree)
    new World(tmp, tree, objects, oracle, translated)
  }

  private def readOracle(tmp: Path, tree: Tree): Oracle = {
    val rm = Json
      .parse[RunManifest](
        JFiles
          .readString(localOf(r(GraphLayout.runDir(tree.graphRoot, RunA)) + "run-manifest.json"))
          .stripSuffix("\n")
      )
      .fold(e => fail(e), identity)
    val windows = rm.parameters("windows.computed").split(",").toVector
    val spark = SparkSessions.local("local[2]", "t7-oracle", 2, tmp.resolve("cp-oracle").toString)
    try {
      def rows(uri: String): Vector[Row] = spark.read.parquet(uri).collectAsList().asScala.toVector
      def dir(fam: String, tpe: String, w: String) = r(
        GraphLayout.dir(tree.graphRoot, fam, tpe, w, RunA)
      )
      val nodeTypes =
        Vector("researcher", "work", "topic", "venue", "institution", "author-mention")
      val nodeIds = nodeTypes
        .map(t =>
          t -> rows(dir("nodes", t, TimeWindow.AllLabel)).map(_.getAs[String]("nodeId")).toSet
        )
        .toMap
      val allEdges =
        Vector("authored", "resolves-to", "has-topic", "published-in", "affiliated-with")
      val edgeIds = allEdges
        .map(t =>
          t -> rows(dir("edges", t, TimeWindow.AllLabel)).map(_.getAs[String]("edgeId")).toSet
        )
        .toMap + ("coauthored-with" -> windows
        .flatMap(w => rows(dir("edges", "coauthored-with", w)).map(_.getAs[String]("edgeId")))
        .toSet)
      val ce = windows.flatMap(w =>
        rows(dir("edges", "coauthor-edge", w)).map(x =>
          CeRow(
            x.getAs[String]("edgeId"),
            x.getAs[String]("researcherA"),
            x.getAs[String]("researcherB"),
            x.getAs[Int]("windowStartYear"),
            x.getAs[Int]("windowEndYear"),
            x.getAs[Long]("jointPublicationCount"),
            x.getAs[Int]("firstCollaborationYear"),
            x.getAs[Int]("lastCollaborationYear"),
            x.getAs[scala.collection.Seq[String]]("representativeWorkIds").toVector,
            x.getAs[Boolean]("workIdsComplete")
          )
        )
      )
      val metrics = windows
        .flatMap(w =>
          rows(dir("metrics", "researcher-collaboration", w)).map(x =>
            (x.getAs[String]("researcherId"), x.getAs[String]("windowLabel")) ->
              x.getAs[Long]("publicationCount")
          )
        )
        .toMap
      val vm = Json
        .parse[LoadManifest](
          JFiles
            .readString(localOf(manifestUri(tree.graphRoot, RunA, "s3-vectors")))
            .stripSuffix("\n")
        )
        .fold(e => fail(e), identity)
      val summaries = vm.files
        .filterNot(_.path.endsWith(".txt"))
        .flatMap(f => rows(f.path))
        .map(x =>
          x.getAs[String]("summaryId") -> (
            x.getAs[String]("subjectType"),
            x.getAs[String]("text"),
            Option(x.getAs[String]("textRef"))
          )
        )
        .toMap
      Oracle(windows, nodeIds, edgeIds, ce, metrics, summaries)
    } finally spark.stop()
  }

  /** The file-root prefixes GraphRun may write (`file:///abs` and `file:/abs`). */
  private def translate(tree: Tree, text: String): String = {
    val abs = tree.graphDir.toAbsolutePath.toString
    Vector(tree.graphRoot, s"file://$abs", s"file:$abs").distinct
      .foldLeft(text)((t, p) => t.replace(p, S3GraphRoot))
  }

  private def utf8(s: String): Array[Byte] = s.getBytes(StandardCharsets.UTF_8)

  private def seed(tree: Tree): (FakeObjectStore, Int) = {
    val store = new FakeObjectStore
    val graphDir = tree.graphDir
    var translated = 0
    def translatedManifest(p: Path): Array[Byte] = {
      val t = translate(tree, JFiles.readString(p))
      assert(!t.contains("file:"), s"a file: URI is left in $p")
      utf8(t)
    }
    filesUnder(graphDir).filterNot(_.getFileName.toString.endsWith(".crc")).foreach { p =>
      val rel = graphDir.relativize(p).toString.replace('\\', '/')
      val name = p.getFileName.toString
      val bytes =
        if (name == "load-manifest.json") { translated += 1; translatedManifest(p) }
        else if (name == RunCompletion.FileName) {
          val m = RunCompletion
            .parse(JFiles.readString(p))
            .fold(es => fail(es.mkString("; ")), identity)
          val files = m.files.map { e =>
            if (e.path.endsWith("load-manifest.json")) {
              val b = translatedManifest(graphDir.resolve("graph").resolve(e.path))
              RunCompleteFile(e.path, b.length.toLong, IdEncoding.sha256Hex(b), e.records)
            } else e
          }
          utf8(RunCompletion.render(m.copy(files = files)))
        } else JFiles.readAllBytes(p)
      store.seed(S3Location(GraphBucket, s"output/graph/$rel"), bytes, Map.empty)
    }
    (store, translated)
  }

  private lazy val world: World = buildWorld()

  override def afterAll(): Unit =
    if (worldBuilt) deleteRecursively(world.tmp)

  private var worldBuilt = false
  private def w: World = { val x = world; worldBuilt = true; x }

  // ---------------------------------------------------------------------------------------------
  // Stores: the fakes, wired as the CLI wires the AWS adapters.
  // ---------------------------------------------------------------------------------------------

  /** A [[KeyValueTable]] that records every port operation (gate 4: no scan, key access only). */
  final class RecordingTable(val inner: FakeKeyValueTable) extends KeyValueTable {
    val ops: mutable.ArrayBuffer[String] = mutable.ArrayBuffer.empty
    def tableName: String = inner.tableName
    def get(key: ItemKey, consistent: Boolean): Either[StoreError, Option[Item]] = {
      ops += "get"; inner.get(key, consistent)
    }
    def put(item: Item, condition: Option[Condition]): Either[StoreError, WriteOutcome] = {
      ops += "put"; inner.put(item, condition)
    }
    def update(
        key: ItemKey,
        condition: Condition,
        set: Map[String, AttrValue],
        remove: Set[String]
    ): Either[StoreError, WriteOutcome] = {
      ops += "update"; inner.update(key, condition, set, remove)
    }
    def query(
        pk: String,
        skPrefix: Option[String],
        limit: Int,
        exclusiveStartKey: Option[ItemKey],
        consistent: Boolean
    ): Either[StoreError, QueryPage] = {
      ops += "query"; inner.query(pk, skPrefix, limit, exclusiveStartKey, consistent)
    }
    def batchPut(items: Vector[Item]): Either[StoreError, BatchPutOutcome] = {
      ops += "batchPut"; inner.batchPut(items)
    }
  }

  /** Literal 4-value vectors by subject type; never a model call. */
  object T7Embeddings extends EmbeddingSource {
    val model: String = "t7-fixture-embedding-v0"
    var calls = 0
    def embed(s: SemanticSummary, index: IndexSchema): Either[String, Vector[Float]] = {
      calls += 1
      Right(s.subjectType match {
        case SummarySubjectType.Researcher => Vector(1f, 0f, 0f, 0f)
        case SummarySubjectType.Work => Vector(0f, 1f, 0f, 0f)
        case SummarySubjectType.Path => Vector(0f, 0f, 1f, 0f)
        case _ => Vector(0f, 0f, 0f, 1f)
      })
    }
  }

  final class Stores(val objects: FakeObjectStore, downloads: Path) {
    val graph = new FakeGraph(objects)
    FakeCypher.register(graph)
    val registryT = new RecordingTable(new FakeKeyValueTable("t7-artifact-registry"))
    val ledgerT = new RecordingTable(new FakeKeyValueTable("t7-run-ledger"))
    val metricT = new RecordingTable(new FakeKeyValueTable("t7-researcher-metric-cache"))
    val registry = new ArtifactRegistry(KeyValueOps(registryT, retrier), () => Now)
    val ledger = new RunLedger(KeyValueOps(ledgerT, retrier), 300000L)
    val cache = new ResearcherMetricCache(KeyValueOps(metricT, retrier), 300000L)
    val vectors = new FakeVectorStore
    schemas.foreach(s => vectors.createIndex(s.spec).fold(e => fail(e.message), identity))
    var time = 0L
    val clock: MonotonicClock = () => time
    val sleeper: Sleeper = (ms: Long) => time += ms
    def tables: Vector[RecordingTable] = Vector(registryT, ledgerT, metricT)

    private val neptuneConfig = NeptuneLoaderConfig(
      storeRoot = StoreRoot,
      graphRoot = S3GraphRoot,
      store = NeptuneStore,
      loaderRoleArn = "arn:aws:iam::000000000000:role/t7-placeholder-loader",
      bucketRegion = "us-east-2",
      parallelism = "LOW",
      inFlight = 8,
      listLoaderJobsLimit = 50,
      pollInitialMillis = 5000L,
      pollMaxMillis = 60000L,
      pollTimeoutMillis = 1800000L,
      maxSubmissions = 3,
      codeVersion = "t7-code"
    )

    def loadNeptune(run: String, loadRun: String): NeptuneLoadResult =
      new NeptuneLoader(
        objects,
        graph,
        graph,
        registry,
        ledger,
        retrier,
        sleeper,
        clock,
        () => Now,
        neptuneConfig
      ).load(
        manifestUri(S3GraphRoot, run, "neptune"),
        loadRun,
        Some(manifestUri(S3GraphRoot, run, "s3"))
      )

    private def fetch = ParquetRows.downloader(objects, retrier, downloads)

    def loadMetrics(run: String, loadRun: String): LoadResult =
      new MetricCacheLoader(
        objects,
        cache,
        registry,
        ledger,
        retrier,
        () => Now,
        MetricCacheLoaderConfig(StoreRoot, S3GraphRoot, DynamoStore, "t7-code")
      ).load(manifestUri(S3GraphRoot, run, "dynamodb"), loadRun, ParquetRows.metrics(fetch))

    def loadVectors(run: String, loadRun: String): LoadResult =
      new VectorLoader(
        objects,
        vectors,
        registry,
        ledger,
        retrier,
        () => Now,
        VectorLoaderConfig(
          StoreRoot,
          S3GraphRoot,
          VectorStoreId,
          Dim,
          100,
          VectorBatcher.MaxPayloadBytes,
          VectorValidator(),
          "t7-code"
        )
      ).load(
        manifestUri(S3GraphRoot, run, "s3-vectors"),
        loadRun,
        ParquetRows.summaries(fetch),
        T7Embeddings
      )

    /** Every object under the store root's `semantic-context/` prefix, with its bytes. */
    def semanticDocs: Vector[(String, Vector[Byte])] =
      objects.locations
        .filter(l =>
          l.bucket == "t7-store-bucket" && l.key.startsWith("scholarchain/semantic-context/")
        )
        .map(l => l.key -> objects.get(l).toOption.flatten.get.bytes.toVector)

    def vectorContents: Vector[(String, Vector[VectorRecord])] =
      schemas.map(s => s.name -> vectors.contents(s.name))
  }

  final class FirstLoads(
      val stores: Stores,
      val neptune: NeptuneLoadResult,
      val metrics: LoadResult,
      val vectors: LoadResult
  )

  private lazy val first: FirstLoads = {
    val dl = JFiles.createDirectories(w.tmp.resolve("downloads"))
    val s = new Stores(w.objects, dl)
    val n = s.loadNeptune(RunA, NeptuneA1)
    val m = s.loadMetrics(RunA, MetricsA1)
    val v = s.loadVectors(RunA, VectorsA1)
    new FirstLoads(s, n, m, v)
  }

  private def ok(outcome: LoadOutcome, code: Option[String], detail: String, what: String): Unit =
    assertEquals((outcome, code), (LoadOutcome.Succeeded, None), s"$what: $detail")

  // ---------------------------------------------------------------------------------------------
  // Tests.
  // ---------------------------------------------------------------------------------------------

  test("setup: two local GraphRuns; data files seeded byte-identical; only manifests translated") {
    val o = w.oracle
    assertEquals(o.windows, Vector("w2016-2020", "w2021-2021", "w2019-2021", "w2015-2021"))
    // The Spark suites' literal counts for this fixture (GraphRunSuite, GraphRunS5Suite).
    assertEquals(o.nodeIds("researcher"), Set(Ann, Bob, Cat))
    assertEquals(o.nodeIds("work"), Set(WorkA, WorkW2))
    assertEquals(o.edgeIds("authored").size, 5)
    assertEquals(o.edgeIds("coauthored-with").size, 6)
    // Production job 10 thresholds: 3 researcher, 2 work, 8 path, 1 topic summaries, no community
    // (minimum size 5), and no text copy (every text is under 2,000 code points).
    assertEquals(o.summaries.size, 14)
    assertEquals(o.summaries.values.flatMap(_._3).toVector, Vector.empty)
    // Four manifests per run, two runs.
    assertEquals(w.translatedManifests, 8)
    // Every file a manifest lists is the local file's bytes, unchanged.
    Seq("neptune", "dynamodb", "s3-vectors").foreach { tpe =>
      val local = Json
        .parse[LoadManifest](
          JFiles.readString(localOf(manifestUri(w.tree.graphRoot, RunA, tpe))).stripSuffix("\n")
        )
        .fold(e => fail(e), identity)
      assert(local.files.nonEmpty, tpe)
      local.files.foreach { f =>
        val key = "output/graph/" + w.tree.graphDir.relativize(localOf(f.path)).toString
        val obj = w.objects.get(S3Location(GraphBucket, key)).toOption.flatten.getOrElse(fail(key))
        assertEquals(IdEncoding.sha256Hex(obj.bytes), f.sha256, key)
        assert(java.util.Arrays.equals(obj.bytes, JFiles.readAllBytes(localOf(f.path))), key)
      }
    }
  }

  test("first loads of run A: NEPTUNE, DYNAMODB and S3_VECTORS succeed on the fakes") {
    val f = first
    ok(f.neptune.outcome, f.neptune.code, f.neptune.detail, "neptune")
    ok(f.metrics.outcome, f.metrics.code, f.metrics.detail, "dynamodb")
    ok(f.vectors.outcome, f.vectors.code, f.vectors.detail, "s3-vectors")
    val nr = f.neptune.report.get
    assertEquals(nr.counters("elementsCounted"), nr.counters("elementsExpected"))
    assertEquals(
      nr.counters("elementsExpected"),
      (w.oracle.nodeIds - "author-mention").values.map(_.size.toLong).sum +
        (w.oracle.edgeIds - "resolves-to").values.map(_.size.toLong).sum
    )
    assertEquals(f.metrics.counter("created"), 10L)
    assertEquals(f.metrics.counter("created"), w.oracle.metrics.size.toLong)
    assertEquals(f.metrics.counter("unchanged"), 0L)
    assertEquals(f.vectors.counter("vectorsWritten"), 14L)
    assertEquals(f.vectors.counter("docsCreated"), 14L)
    assertEquals(f.vectors.counter("textCopies"), 0L)
    Seq(f.metrics, f.vectors).foreach(x => assertEquals(x.rejected, Vector.empty))
    assertEquals(f.neptune.rejected, Vector.empty)
  }

  test("storage Parquet reader: Spark-written ResearcherMetricsV2 and SemanticSummary decode") {
    val s = first.stores
    // Every (researcher, window) Spark wrote is one cache item whose record equals Spark's values.
    w.oracle.metrics.foreach { case ((rid, wl), pubs) =>
      val m =
        s.cache.get(rid, RunA, wl).fold(e => fail(e.message), identity).getOrElse(fail(s"$rid $wl"))
      assertEquals(m.publicationCount, pubs, s"$rid $wl")
      assertEquals(m.provenance.runId, RunA)
    }
    val ann = s.cache.get(Ann, RunA, "w2019-2021").toOption.flatten.get
    assertEquals(ann.communityId, Some(Ann))
    assertEquals(ann.coreness, Some(1))
    assertEquals(ann.distinctCoauthorCount, 2L)
    assertEquals(ann.identityStatus, IdentityStatus.Clustered)
    // Every summary stored equals Spark's text for its ID.
    val stored = s.vectorContents.flatMap(_._2).map(_.key).toSet
    assertEquals(stored, w.oracle.summaries.keySet)
  }

  test("gate 2: every Neptune vertex and edge ID equals a Spark Parquet ID, byte for byte") {
    val g = first.stores.graph.snapshot
    val o = w.oracle
    val loadedNodes = (o.nodeIds - "author-mention").values.flatten.toSet
    val loadedEdges = (o.edgeIds - "resolves-to").values.flatten.toSet
    assertEquals(g.vertices.keySet, loadedNodes)
    assertEquals(g.edges.keySet, loadedEdges)
    // No other ID: everything in the graph is in the Parquet output; the IDs Parquet has and the
    // graph lacks are exactly the AuthorMention vertices and RESOLVES_TO edges (H7-1 option A).
    val allParquet = o.nodeIds.values.flatten.toSet ++ o.edgeIds.values.flatten.toSet
    assert((g.vertices.keySet ++ g.edges.keySet).subsetOf(allParquet))
    assertEquals(
      allParquet -- g.vertices.keySet -- g.edges.keySet,
      o.nodeIds("author-mention") ++ o.edgeIds("resolves-to")
    )
    // Byte for byte (UTF-8), not only by string equality.
    val bytesOf = (s: Set[String]) => s.map(x => utf8(x).toVector)
    assertEquals(bytesOf(g.vertices.keySet), bytesOf(loadedNodes))
    assertEquals(bytesOf(g.edges.keySet), bytesOf(loadedEdges))
    // Labels follow the Parquet type folders.
    val labelOf = Map(
      "researcher" -> "Researcher",
      "work" -> "Work",
      "topic" -> "Topic",
      "venue" -> "Venue",
      "institution" -> "Institution"
    )
    labelOf.foreach((t, l) => o.nodeIds(t).foreach(id => assertEquals(g.vertices(id).label, l, id)))
    o.edgeIds("coauthored-with").foreach(id => assertEquals(g.edges(id).label, "COAUTHORED_WITH"))
    o.edgeIds("authored").foreach(id => assertEquals(g.edges(id).label, "AUTHORED"))
    assertEquals(g.vertices.values.count(_.label == "Researcher"), 3)
  }

  test(
    "gate 3: every COAUTHORED_WITH edge resolves to Work vertices, AUTHORED edges, CoauthorEdge"
  ) {
    val g = first.stores.graph.snapshot
    val ceById = w.oracle.coauthorRows.map(c => c.edgeId -> c).toMap
    val co = g.edges.values.filter(_.label == "COAUTHORED_WITH").toVector
    assertEquals(co.size, 6)
    def authored(r: String, work: String) =
      g.edges.values.exists(e => e.label == "AUTHORED" && e.from == r && e.to == work)
    co.foreach { e =>
      val p = e.properties
      val ce = ceById.getOrElse(p("coauthorEdgeId"), fail(s"${e.id}: no CoauthorEdge row"))
      assertEquals((e.from, e.to), (ce.researcherA, ce.researcherB), e.id)
      val tw = r(TimeWindow.parse(p("windowLabel")))
      assertEquals((tw.startYear, tw.endYear), (ce.windowStartYear, ce.windowEndYear), e.id)
      assertEquals(p("jointPublicationCount").toLong, ce.joint, e.id)
      assertEquals(p("firstCollaborationYear").toInt, ce.first, e.id)
      assertEquals(p("lastCollaborationYear").toInt, ce.last, e.id)
      assertEquals(p("runId"), RunA)
      val works = p("supportingWorkIds").split(" ").toVector
      assert(ce.complete, e.id)
      assert(!p.contains("supportingWorksRef"), e.id)
      assertEquals(works, ce.works, e.id)
      assertEquals(works.size.toLong, ce.joint, e.id)
      works.foreach { wk =>
        assertEquals(g.vertices.get(wk).map(_.label), Some("Work"), s"${e.id} $wk")
        assert(authored(e.from, wk), s"${e.id}: ${e.from} has no AUTHORED edge to $wk")
        assert(authored(e.to, wk), s"${e.id}: ${e.to} has no AUTHORED edge to $wk")
      }
    }
    // Literal trace (fixture): Ann - Bob share WorkA (2019); Ann - Cat share WorkW2 (2021).
    val pairs = co.map(e => (Set(e.from, e.to), e.properties("supportingWorkIds"))).toSet
    assertEquals(pairs, Set((Set(Ann, Bob), WorkA), (Set(Ann, Cat), WorkW2)))
  }

  test(
    "gate 1: no summary text in vector metadata; text in S3 at textS3Uri with textHash; CLASSIC"
  ) {
    val s = first.stores
    val byName = schemas.map(x => x.name -> x).toMap
    var n = 0
    s.vectorContents.foreach { (index, vs) =>
      val schema = byName(index)
      vs.foreach { v =>
        n += 1
        val (subject, text, _) = w.oracle.summaries(v.key)
        assertEquals(subject, schema.subject.wire, v.key)
        val strings = v.metadata.values.toVector.flatMap {
          case MetadataValue.Str(x) => Vector(x)
          case MetadataValue.StrList(xs) => xs
          case _ => Vector.empty
        }
        assert(!v.metadata.contains("text"), v.key)
        assert(strings.forall(x => !x.contains(text)), s"${v.key}: metadata holds the summary text")
        // Nor any sentence of the text longer than 20 characters.
        text.split("\\. ").filter(_.length > 20).foreach { sentence =>
          assert(strings.forall(x => !x.contains(sentence)), s"${v.key}: metadata holds a sentence")
        }
        val uri = v.metadata("textS3Uri") match {
          case MetadataValue.Str(x) => x
          case other => fail(s"textS3Uri $other")
        }
        assert(uri.startsWith(s"$StoreRoot/semantic-context/type=summary-doc/"), uri)
        assert(uri.contains(s"/run=$LabelA/"), uri)
        assert(uri.endsWith(v.key.stripPrefix("ss1:") + ".json"), uri)
        val obj = s.objects
          .get(r(S3Uri.parse(uri).left.map(_.message)))
          .toOption
          .flatten
          .getOrElse(fail(s"no object at $uri"))
        val doc = Json
          .parse[SemanticSummary](new String(obj.bytes, StandardCharsets.UTF_8))
          .fold(e => fail(e), identity)
        assertEquals(doc.summaryId, v.key)
        assertEquals(doc.text, text)
        assertEquals(doc.provenance.runId, RunA)
        assertEquals(
          v.metadata("textHash"),
          MetadataValue.Str(VectorMetadataBuilder.textHash(text))
        )
        assertEquals(obj.head.sha256, Some(IdEncoding.sha256Hex(obj.bytes)), uri)
        assertEquals(v.metadata("runId"), MetadataValue.Str(RunA))
        assert(VectorValidator.filterableBytes(schema, v.metadata) <= 2048, v.key)
        assert(VectorValidator.totalBytes(v.metadata) <= 40 * 1024, v.key)
        assert(v.metadata.size <= VectorValidator.MaxMetadataKeys, v.key)
        assertEquals(v.data.size, Dim)
      }
    }
    assertEquals(n, 14)
  }

  test("gate 4: each DynamoDB access pattern is a key lookup or a Query, never a scan") {
    val s = first.stores
    // The port has no scan operation at all.
    assertEquals(
      classOf[KeyValueTable].getMethods
        .map(_.getName)
        .filter(_.toLowerCase.contains("scan"))
        .toVector,
      Vector.empty
    )
    // The loads themselves used only get, put, update and query.
    s.tables.foreach(t =>
      assert(t.ops.toSet.subsetOf(Set("get", "put", "update", "query")), t.ops.toSet.toString)
    )
    def only[A](t: RecordingTable, expected: String)(f: => A): A = {
      t.ops.clear()
      val a = f
      assert(t.ops.nonEmpty, s"no operation for $expected")
      assertEquals(t.ops.toSet, Set(expected))
      a
    }
    // ResearcherMetricCache (section 4.6).
    val m = only(s.metricT, "get")(s.cache.get(Ann, RunA, "w2019-2021")).toOption.flatten.get
    assertEquals((m.researcherId, m.windowLabel), (Ann, "w2019-2021"))
    assertEquals(s.metricT.ops.size, 1)
    val all =
      only(s.metricT, "query")(s.cache.allWindows(Ann, RunA)).fold(e => fail(e.message), identity)
    assertEquals(all.map(_.windowLabel).toSet, w.oracle.windows.toSet)
    val bob =
      only(s.metricT, "query")(s.cache.allWindows(Bob, RunA)).fold(e => fail(e.message), identity)
    assertEquals(bob.map(_.windowLabel).toSet, Set("w2016-2020", "w2019-2021", "w2015-2021"))
    // ArtifactRegistry (section 4.5).
    val occ = only(s.registryT, "get")(
      s.registry.occupant(NeptuneStore, OccupantSlot.Graph)
    ).toOption.flatten.get
    assertEquals(
      (occ.graphRunId, occ.state, occ.loadRunId),
      (RunA, OccupantState.Loaded, NeptuneA1)
    )
    val idx = only(s.registryT, "get")(
      s.registry.occupant(VectorStoreId, OccupantSlot.Index(IndexSchemas.ResearcherProfile))
    ).toOption.flatten.get
    assertEquals((idx.graphRunId, idx.state), (RunA, OccupantState.Loaded))
    val run =
      only(s.registryT, "get")(s.registry.registryRun(DynamoStore, RunA)).toOption.flatten.get
    assertEquals((run.state, run.loadRunIds), ("LOADED", Vector(MetricsA1)))
    val runs = only(s.registryT, "query")(s.registry.runs(VectorStoreId, 10))
      .fold(e => fail(e.message), identity)
    assertEquals(runs.map(_.graphRunId), Vector(RunA))
    only(s.registryT, "get")(s.registry.active(NeptuneStore)).fold(e => fail(e.message), identity)
    // RunLedger (section 4.1).
    val h = only(s.ledgerT, "get")(s.ledger.header(NeptuneA1)).toOption.flatten.get
    assertEquals(h.get(Attr.State), Some(AttrValue.S("SUCCEEDED")))
    only(s.ledgerT, "query")(s.ledger.readRun(NeptuneA1, 200)).fold(e => fail(e.message), identity)
    val steps =
      only(s.ledgerT, "query")(s.ledger.steps(NeptuneA1, LoadTarget.Neptune, 200))
        .fold(e => fail(e.message), identity)
    assert(steps.nonEmpty)
    assert(steps.forall(_.state == StepState.Succeeded), steps.map(_.state).toString)
  }

  test("gate 5: a second load of the same run leaves every data store byte-identical") {
    val f = first
    val s = f.stores
    val graphBefore = s.graph.snapshot
    val metricBefore = s.metricT.inner.snapshot
    val vectorsBefore = s.vectorContents
    val docsBefore = s.semanticDocs
    val n2 = s.loadNeptune(RunA, NeptuneA2)
    val m2 = s.loadMetrics(RunA, MetricsA2)
    val v2 = s.loadVectors(RunA, VectorsA2)
    ok(n2.outcome, n2.code, n2.detail, "neptune reload")
    ok(m2.outcome, m2.code, m2.detail, "dynamodb reload")
    ok(v2.outcome, v2.code, v2.detail, "s3-vectors reload")
    assertEquals(s.graph.snapshot, graphBefore)
    assertEquals(s.graph.snapshot.toString, graphBefore.toString)
    assertEquals(
      n2.report.get.counters("elementsCounted"),
      f.neptune.report.get.counters("elementsCounted")
    )
    assertEquals(s.metricT.inner.snapshot, metricBefore)
    assertEquals(m2.counter("unchanged"), f.metrics.counter("created"))
    assertEquals(m2.counter("created"), 0L)
    assertEquals(m2.counter("conflict"), 0L)
    assertEquals(s.vectorContents, vectorsBefore)
    assertEquals(v2.counter("docsUnchanged"), f.vectors.counter("docsCreated"))
    assertEquals(v2.counter("docsCreated"), 0L)
    assertEquals(v2.counter("vectorsWritten"), f.vectors.counter("vectorsWritten"))
    assertEquals(s.semanticDocs, docsBefore)
    // The registry records both invocations; the occupants stay this run, LOADED.
    val occ = s.registry.occupant(NeptuneStore, OccupantSlot.Graph).toOption.flatten.get
    assertEquals(
      (occ.graphRunId, occ.state, occ.loadRunId),
      (RunA, OccupantState.Loaded, NeptuneA2)
    )
    val run = s.registry.registryRun(NeptuneStore, RunA).toOption.flatten.get
    assertEquals(run.loadRunIds, Vector(NeptuneA1, NeptuneA2))
  }

  test("gate 5: a load of a different graph run is refused (Neptune graph, vector indexes)") {
    val s = first.stores
    val graphBefore = s.graph.snapshot
    val requestsBefore = s.graph.requests.size
    val vectorsBefore = s.vectorContents
    val docsBefore = s.semanticDocs
    val metricBefore = s.metricT.inner.snapshot
    val nb = s.loadNeptune(RunB, NeptuneB1)
    assertEquals(
      (nb.outcome, nb.code),
      (LoadOutcome.Failed, Some("GRAPH_HOLDS_OTHER_RUN")),
      nb.detail
    )
    assertEquals(s.graph.requests.size, requestsBefore)
    assertEquals(s.graph.snapshot, graphBefore)
    val vb = s.loadVectors(RunB, VectorsB1)
    assertEquals(
      (vb.outcome, vb.code),
      (LoadOutcome.Failed, Some("INDEX_HOLDS_OTHER_RUN")),
      vb.detail
    )
    assertEquals(s.vectorContents, vectorsBefore)
    assertEquals(s.semanticDocs, docsBefore)
    val occ = s.registry.occupant(NeptuneStore, OccupantSlot.Graph).toOption.flatten.get
    assertEquals((occ.graphRunId, occ.state), (RunA, OccupantState.Loaded))
    // DYNAMODB has no occupant (STORAGE.md sections 4.5, 4.6): run-scoped keys let runs coexist,
    // so run B loads beside run A and run A's items are unchanged.
    val mb = s.loadMetrics(RunB, MetricsB1)
    ok(mb.outcome, mb.code, mb.detail, "dynamodb run B")
    assertEquals(mb.counter("created"), 10L)
    val after = s.metricT.inner.snapshot
    assertEquals(after.size, metricBefore.size + 10)
    assert(metricBefore.forall(after.contains))
    assertEquals(
      s.cache.get(Ann, RunB, "w2019-2021").toOption.flatten.map(_.provenance.runId),
      Some(RunB)
    )
  }

  test("gate 6 (local part): no test here needs AWS; the AWS isolation environment is in force") {
    val tags = munitTests().flatMap(_.tags.map(_.value)).toSet
    assert(!tags.contains("RequiresAws"), tags.toString)
    // build.sbt awsIsolationEnv, applied to every forked test JVM (values are not printed).
    assert(sys.env.get("AWS_EC2_METADATA_DISABLED").contains("true"), "instance metadata enabled")
    Seq("AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN").foreach(k =>
      assert(sys.env.get(k).forall(_.isEmpty), s"$k is set in the test JVM")
    )
    assertEquals(T7Embeddings.model, "t7-fixture-embedding-v0")
  }
}
