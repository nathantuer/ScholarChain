package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.types.{DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validation

/**
 * Work order S3, job 5 (connectivity and path support): hand-checkable window graphs with the
 * expected values written out, and random graphs checked against a single-machine breadth-first
 * search written here (a test oracle on fixtures only).
 */
class PathsSuite extends munit.FunSuite {

  import AnalyticsFixtures.*
  import GraphFixtures.{ErRun, GraphRunId, HadoopRun, deleteRecursively}

  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(5, "min")

  private var tmp: Path = scala.compiletime.uninitialized
  private var spark: SparkSession = scala.compiletime.uninitialized

  private val ctx: RunContext =
    RunContext
      .of(GraphRunId, ErRun, HadoopRun)
      .fold(m => throw new IllegalStateException(m), identity)

  override def beforeAll(): Unit = {
    tmp = JFiles.createTempDirectory("scholarchain-spark-s3-paths-")
    spark = SparkSessions.local("local[2]", "scholarchain-s3-paths", 4, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null) deleteRecursively(tmp)
  }

  private def rows(df: DataFrame): Vector[Row] = df.collectAsList().asScala.toVector

  private def params(
      maxHops: Int = 6,
      estimateMaxHops: Int = 50,
      minSize: Long = 10L,
      k: Int = 16
  ): PathParams = PathParams(maxHops, estimateMaxHops, minSize, k, 20261121L)

  private def analyze(
      es: Seq[(TimeWindow, String, String)],
      pairs: Seq[(String, String)],
      windows: Vector[TimeWindow] = Vector(W1),
      extra: Seq[(TimeWindow, String)] = Nil,
      p: PathParams = params()
  ): PathsOutput = {
    val e = edges(spark, es)
    val vs = vertices(spark, extra ++ es.flatMap((w, a, b) => Seq(w -> a, w -> b)))
    val comp = ComponentsJob
      .run(spark, ctx, vs, e, windows, 2, 100)
      .fold(m => fail(m), identity)
    PathsJob.run(
      spark,
      ctx,
      e,
      comp.membership,
      windows,
      PathsJob.everyWindow(windows, pairs.map((s, t) => BenchmarkPair(s, t)).toVector),
      p
    )
  }

  private def ev(out: PathsOutput, w: TimeWindow, s: String, t: String): PathEvidence =
    out.evidence
      .find(e => e.windowLabel == w.label && e.sourceResearcherId == s && e.targetResearcherId == t)
      .getOrElse(fail(s"no evidence $s $t in ${w.label}"))

  test("path a-b-c-d-e: 4 hops, unique path, count 1, one ge1: edge per hop") {
    val out = analyze(path(W1, 1, 5), Seq(n(1) -> n(5)))
    val e = ev(out, W1, n(1), n(5))
    assertEquals(e.status, PathStatus.Found)
    assertEquals(e.hops, Some(4))
    assertEquals(e.researcherIds, Vector(n(1), n(2), n(3), n(4), n(5)))
    assertEquals(e.shortestPathCount, Some(1L))
    assertEquals(
      e.edgeIds,
      Vector(
        edgeId(W1, n(1), n(2)),
        edgeId(W1, n(2), n(3)),
        edgeId(W1, n(3), n(4)),
        edgeId(W1, n(4), n(5))
      )
    )
    assertEquals(e.maxHops, 6)
    assertEquals(e.tieBreak, "smallest-parent-researcher-id")
    assertEquals(Validation.errors(e), Vector.empty)
    assertEquals(out.counters("paths.w2016-2020.FOUND"), 1L)
    assertEquals(out.counters("paths.invalidRecords"), 0L)
    // The written table holds the record.
    val t = rows(out.tables.find(_.family == "path-evidence").get.rows)
    assertEquals(t.map(_.getAs[String]("pathId")), Vector(e.pathId))
  }

  test("diamond a-b-d, a-c-d: 2 hops through b (the smaller parent), count 2") {
    val es = Seq((W1, n(1), n(2)), (W1, n(1), n(3)), (W1, n(2), n(4)), (W1, n(3), n(4)))
    val e = ev(analyze(es, Seq(n(1) -> n(4))), W1, n(1), n(4))
    assertEquals(e.status, PathStatus.Found)
    assertEquals(e.researcherIds, Vector(n(1), n(2), n(4)))
    assertEquals(e.hops, Some(2))
    assertEquals(e.shortestPathCount, Some(2L))
  }

  test("two components: NO_PATH_DIFFERENT_COMPONENT without a search") {
    val es = Seq((W1, n(1), n(2)), (W1, n(3), n(4)))
    val out = analyze(es, Seq(n(1) -> n(4)))
    val e = ev(out, W1, n(1), n(4))
    assertEquals(e.status, PathStatus.NoPathDifferentComponent)
    assertEquals(
      (e.hops, e.researcherIds, e.edgeIds, e.shortestPathCount),
      (None, Vector(), Vector(), None)
    )
    // No breadth-first search ran for the benchmark.
    assert(!out.counters.contains("paths.hopsRun"), out.counters.toString)
    assertEquals(out.counters("paths.w2016-2020.NO_PATH_DIFFERENT_COMPONENT"), 1L)
    // Provenance cites both researchers and both component IDs (here the researchers' own).
    assertEquals(e.provenance.sourceRecordIds, IdEncoding.sortedDistinct(Seq(n(1), n(3), n(4))))
  }

  test("a 5-hop path with H = 3: NOT_FOUND_WITHIN_H; the ID depends on H") {
    val out3 = analyze(path(W1, 1, 6), Seq(n(1) -> n(6)), p = params(maxHops = 3))
    val e3 = ev(out3, W1, n(1), n(6))
    assertEquals(e3.status, PathStatus.NotFoundWithinH)
    assertEquals(e3.maxHops, 3)
    assertEquals(e3.hops, None)
    assertEquals(out3.counters("paths.hopsRun"), 3L)
    assertEquals(Validation.errors(e3), Vector.empty)
    val e6 = ev(analyze(path(W1, 1, 6), Seq(n(1) -> n(6))), W1, n(1), n(6))
    assertEquals(e6.status, PathStatus.Found)
    assertEquals(e6.hops, Some(5))
    assertNotEquals(e3.pathId, e6.pathId)
  }

  test("self-pair: SAME_RESEARCHER (0 hops); unknown ID: UNKNOWN_RESEARCHER") {
    val out = analyze(path(W1, 1, 3), Seq(n(1) -> n(1), PathsJob.UnknownResearcher -> n(1)))
    val self = ev(out, W1, n(1), n(1))
    assertEquals(
      (self.status, self.hops, self.researcherIds, self.shortestPathCount),
      (PathStatus.SameResearcher, Some(0), Vector(n(1)), Some(1L))
    )
    val unk = ev(out, W1, PathsJob.UnknownResearcher, n(1))
    assertEquals(
      (unk.status, unk.hops, unk.researcherIds),
      (PathStatus.UnknownResearcher, None, Vector())
    )
    assertEquals(Validation.errors(self) ++ Validation.errors(unk), Vector.empty)
    assertEquals(out.counters("paths.w2016-2020.SAME_RESEARCHER"), 1L)
    assertEquals(out.counters("paths.w2016-2020.UNKNOWN_RESEARCHER"), 1L)
  }

  test("an edge present only in w2016-2020: the path differs between windows") {
    val es = Seq(
      (W1, n(1), n(2)),
      (W1, n(2), n(3)),
      (W1, n(3), n(4)),
      (W2, n(1), n(2)),
      (W2, n(2), n(3)),
      (W2, n(3), n(4)),
      (W1, n(1), n(4))
    )
    val out = analyze(es, Seq(n(1) -> n(4)), windows = Vector(W1, W2))
    val a = ev(out, W1, n(1), n(4))
    val b = ev(out, W2, n(1), n(4))
    assertEquals((a.hops, a.researcherIds), (Some(1), Vector(n(1), n(4))))
    assertEquals(a.edgeIds, Vector(edgeId(W1, n(1), n(4))))
    assertEquals((b.hops, b.researcherIds), (Some(3), Vector(n(1), n(2), n(3), n(4))))
    assertEquals(b.edgeIds.head, edgeId(W2, n(1), n(2)))
  }

  /** Single-machine breadth-first search (test oracle): distance, count, smallest-parent path. */
  private def oracle(
      adj: Map[String, Set[String]],
      s: String
  ): Map[String, (Int, Long, Vector[String])] = {
    val dist = scala.collection.mutable.Map(s -> 0)
    val cnt = scala.collection.mutable.Map(s -> 1L)
    val parent = scala.collection.mutable.Map.empty[String, String]
    var frontier = Vector(s)
    var h = 0
    while (frontier.nonEmpty) {
      h += 1
      val next = scala.collection.mutable.LinkedHashSet.empty[String]
      frontier.foreach(u =>
        adj.getOrElse(u, Set.empty).foreach { v =>
          if (!dist.contains(v) || dist(v) == h) {
            if (!dist.contains(v)) { dist(v) = h; cnt(v) = 0L; next += v }
            cnt(v) += cnt(u)
            if (!parent.contains(v) || IdEncoding.compareUtf8(u, parent(v)) < 0) parent(v) = u
          }
        }
      )
      frontier = next.toVector
    }
    dist.keys.map { v =>
      var p = Vector(v)
      while (p.head != s) p = parent(p.head) +: p
      v -> (dist(v), cnt(v), p)
    }.toMap
  }

  test("random 30-node graphs (fixed seeds): every searched distance equals the oracle's") {
    Seq(7L, 11L).foreach { seed =>
      val rnd = new scala.util.Random(seed)
      val es = for {
        i <- 1 to 30
        j <- (i + 1) to 30
        if rnd.nextDouble() < 0.08
      } yield (W1, n(i), n(j))
      val adj = es
        .flatMap((_, a, b) => Seq(a -> b, b -> a))
        .groupBy(_._1)
        .map((k, v) => k -> v.map(_._2).toSet)
      val all = (1 to 30).map(n)
      val sources = Seq(1, 5, 9, 17, 30).map(n)
      val pairs = for { s <- sources; t <- all if t != s } yield s -> t
      val out = analyze(es, pairs, extra = all.map(W1 -> _), p = params(maxHops = 30))
      sources.foreach { s =>
        val o = oracle(adj, s)
        all.filter(_ != s).foreach { t =>
          val e = ev(out, W1, s, t)
          o.get(t) match {
            case Some((d, c, p)) =>
              assertEquals(e.status, PathStatus.Found, s"$seed $s $t")
              assertEquals(e.hops, Some(d), s"$seed $s $t")
              assertEquals(e.shortestPathCount, Some(c), s"$seed $s $t")
              assertEquals(e.researcherIds, p, s"$seed $s $t")
            case None =>
              assertEquals(e.status, PathStatus.NoPathDifferentComponent, s"$seed $s $t")
          }
          assertEquals(Validation.errors(e), Vector.empty)
        }
      }
      assertEquals(out.counters("paths.invalidRecords"), 0L)
      assert(out.counters("paths.symmetryChecked") > 0L)
      // No asymmetric distance and no hop without an edge.
      assertEquals(out.violations.collect().toVector.map(_.code), Vector.empty[String])
    }
  }

  test("estimate on a path graph with k = all nodes equals the exact average; truncation") {
    val es = path(W1, 1, 5) ++ Seq((W1, n(10), n(11)))
    val out = analyze(es, Nil, p = params(minSize = 5L, k = 5))
    val est = rows(out.tables.find(_.tpe == "path-length").get.rows)
    // Only the 5-node component is large enough.
    assertEquals(est.size, 1)
    val r = est.head
    assertEquals(r.getAs[String]("componentId"), n(1))
    assertEquals(r.getAs[Long]("sampledSources"), 5L)
    assertEquals(r.getAs[Double]("averagePathLength"), 2.0)
    assertEquals(r.getAs[Double]("effectiveDiameter90"), 3.0)
    assertEquals(
      r.getAs[scala.collection.Seq[Row]]("hopHistogram")
        .map(h => (h.getInt(0), h.getLong(1)))
        .toVector,
      Vector((1, 8L), (2, 6L), (3, 4L), (4, 2L))
    )
    assertEquals(r.getAs[Boolean]("truncated"), false)
    assertEquals(r.getAs[Int]("maxHops"), 50)
    assertEquals(r.getAs[Long]("seed"), 20261121L)
    // From n(1) the last member (n(5)) is reached at hop 4; hop 5 finds an empty frontier.
    assertEquals(out.counters("pathLength.hopsRun"), 5L)
    assertEquals(out.counters("pathLength.w2016-2020.components"), 1L)
    assertEquals(out.counters("pathLength.w2016-2020.truncated"), 0L)
    // Hop cap 2: truncated, histogram up to 2 hops.
    val cut = analyze(es, Nil, p = params(minSize = 5L, k = 5, estimateMaxHops = 2))
    val c = rows(cut.tables.find(_.tpe == "path-length").get.rows).head
    assertEquals(c.getAs[Boolean]("truncated"), true)
    assertEquals(c.getAs[Double]("averagePathLength"), 1.4285714285714286)
    assertEquals(c.getAs[Double]("effectiveDiameter90"), 2.0)
    assertEquals(cut.counters("pathLength.w2016-2020.truncated"), 1L)
    assertEquals(cut.counters("pathLength.hopsRun"), 2L)
  }

  test("estimate: k smaller than the component samples k sources by the seeded hash") {
    val out = analyze(path(W1, 1, 12), Nil, p = params(minSize = 10L, k = 3))
    val r = rows(out.tables.find(_.tpe == "path-length").get.rows).head
    assertEquals(r.getAs[Long]("sampledSources"), 3L)
    assertEquals(r.getAs[Long]("componentSize"), 12L)
    // 3 sources reach the 11 other members each.
    val h = r.getAs[scala.collection.Seq[Row]]("hopHistogram").map(_.getLong(1)).sum
    assertEquals(h, 33L)
    assertEquals(
      r.getAs[Row]("provenance").getAs[scala.collection.Seq[String]]("sourceRecordIds").size,
      4
    )
  }

  test("invalid records are counted: a malformed pair ID and a malformed component") {
    val out = analyze(path(W1, 1, 3), Seq("bogus" -> n(1)))
    assertEquals(out.counters("paths.invalidRecords"), 1L)
    assertEquals(rows(out.tables.find(_.family == "path-evidence").get.rows), Vector.empty)
    val membership = spark.createDataFrame(
      (1 to 10).map(i => Row(W1.label, n(i), "bad-component", 10L, true)).asJava,
      StructType(
        Array(
          StructField("windowLabel", DataTypes.StringType, false),
          StructField("researcherId", DataTypes.StringType, false),
          StructField("componentId", DataTypes.StringType, false),
          StructField("componentSize", DataTypes.LongType, false),
          StructField("isLargest", DataTypes.BooleanType, false)
        )
      )
    )
    val bad = PathsJob.run(
      spark,
      ctx,
      edges(spark, path(W1, 1, 10)),
      membership,
      Vector(W1),
      Vector.empty,
      params()
    )
    assertEquals(bad.counters("pathLength.invalidRecords"), 1L)
  }

  test("PATH_HOP_WITHOUT_EDGE: a hop whose edge is missing is a violation; the record is invalid") {
    val es = path(W1, 1, 3)
    val e = edges(spark, es)
    val links = ComponentsJob.adjacency(e)
    val membership = spark.createDataFrame(
      (1 to 3).map(i => Row(W1.label, n(i), n(1))).asJava,
      StructType(
        Array(
          StructField("windowLabel", DataTypes.StringType, false),
          StructField("researcherId", DataTypes.StringType, false),
          StructField("componentId", DataTypes.StringType, false)
        )
      )
    )
    val (records, vs, _) = PathsJob.benchmark(
      spark,
      ctx,
      links,
      e.filter(col("researcherB") =!= n(3)),
      membership,
      Vector(W1),
      Vector(BenchmarkQuery(W1, BenchmarkPair(n(1), n(3)))),
      6
    )
    assertEquals(vs.map(_.code), Vector("PATH_HOP_WITHOUT_EDGE"))
    assertEquals(vs.head.entityIds, IdEncoding.sortedDistinct(Seq(n(2), n(3))))
    assertEquals(records.head.edgeIds.size, 1)
    assert(Validation.errors(records.head).nonEmpty)
  }

  test("PATH_DISTANCE_ASYMMETRIC: the symmetry check reports differing distances") {
    val d = Map(
      ("w", n(1), n(2)) -> Some(2),
      ("w", n(2), n(1)) -> Some(3),
      ("w", n(1), n(3)) -> Some(1),
      ("w", n(3), n(1)) -> Some(1),
      ("w", n(1), n(4)) -> None
    )
    assertEquals(PathsJob.asymmetries(d), Vector(("w", n(1), n(2))))
    assertEquals(
      PathsJob.hopsWithoutEdge(Vector(n(1), n(2), n(3)), Map((n(1), n(2)) -> "e")),
      Vector((n(2), n(3)))
    )
  }

  test("benchmark pairs file: parsed, comments skipped; bad IDs and too many sources rejected") {
    val text = s"# benchmark\n${n(1)} ${n(2)}\n\n${n(2)}\t${n(3)}\n${n(1)} ${n(2)}\n"
    assertEquals(
      PathsJob.parsePairs(text, 50),
      Right(Vector(BenchmarkPair(n(1), n(2)), BenchmarkPair(n(2), n(3))))
    )
    assertEquals(
      PathsJob.parsePairs(s"${n(1)} x\n${n(1)}\n", 50).left.toOption.get.map(_.take(30)),
      Vector("benchmark pairs line 1: not a ", "benchmark pairs line 2: expect")
    )
    assertEquals(
      PathsJob.parsePairs(text, 1),
      Left(Vector("benchmark pairs: 2 distinct sources exceed paths.max-sources (1)"))
    )
  }

  private val MetricsSchema = StructType(
    Array(
      StructField("windowLabel", DataTypes.StringType, false),
      StructField("researcherId", DataTypes.StringType, false),
      StructField("weightedDegree", DataTypes.DoubleType, false)
    )
  )

  private val MembershipSchema = StructType(
    Array(
      StructField("windowLabel", DataTypes.StringType, false),
      StructField("researcherId", DataTypes.StringType, false),
      StructField("componentId", DataTypes.StringType, false),
      StructField("componentSize", DataTypes.LongType, false),
      StructField("isLargest", DataTypes.BooleanType, false)
    )
  )

  test("O10 default benchmark: per window top 5 by W_r, 3 other components, self, unknown") {
    // W1: n(1)..n(7) in the largest component with W 1..7 (n(6) and n(7) tie at 6); n(20) is
    // outside. W2: its own largest component n(40)..n(42) (W 3, 2, 1) and one other component.
    val w1 = Seq(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 6.0).zipWithIndex
      .map((x, i) => Row(W1.label, n(i + 1), x)) :+ Row(W1.label, n(20), 100.0)
    val w2 = Seq(Row(W2.label, n(40), 3.0), Row(W2.label, n(41), 2.0), Row(W2.label, n(42), 1.0))
    val metrics = spark.createDataFrame((w1 ++ w2).asJava, MetricsSchema)
    val ms = (1 to 7).map(i => Row(W1.label, n(i), n(1), 7L, true)) ++ Seq(
      Row(W1.label, n(20), n(20), 2L, false),
      Row(W1.label, n(21), n(20), 2L, false),
      Row(W1.label, n(30), n(30), 1L, false),
      Row(W1.label, n(31), n(31), 1L, false),
      Row(W1.label, n(32), n(32), 1L, false),
      Row(W2.label, n(40), n(40), 3L, true),
      Row(W2.label, n(41), n(40), 3L, true),
      Row(W2.label, n(42), n(40), 3L, true),
      Row(W2.label, n(50), n(50), 1L, false)
    )
    val membership = spark.createDataFrame(ms.asJava, MembershipSchema)
    val (queries, skipped) =
      PathsJob.defaultQueries(metrics, membership, Vector(W1, W2), maxSources = 50)
    val top = Vector(n(6), n(7), n(5), n(4), n(3))
    val all = for { i <- 0 until 5; j <- (i + 1) until 5 } yield BenchmarkPair(top(i), top(j))
    val u = PathsJob.UnknownResearcher
    assertEquals(
      queries,
      (all.toVector ++ Vector(
        BenchmarkPair(n(6), n(20)),
        BenchmarkPair(n(6), n(30)),
        BenchmarkPair(n(6), n(31)),
        BenchmarkPair(n(6), n(6)),
        BenchmarkPair(u, n(6))
      )).map(BenchmarkQuery(W1, _)) ++ Vector(
        BenchmarkPair(n(40), n(41)),
        BenchmarkPair(n(40), n(42)),
        BenchmarkPair(n(41), n(42)),
        BenchmarkPair(n(40), n(50)),
        BenchmarkPair(n(40), n(40)),
        BenchmarkPair(u, n(40))
      ).map(BenchmarkQuery(W2, _))
    )
    assertEquals(skipped, Vector.empty[String])
    // W1 needs 5 sources (n(6), n(7), n(5), n(4), unknown); W2 would add 2 more (n(40), n(41)).
    val (capped, skippedCapped) =
      PathsJob.defaultQueries(metrics, membership, Vector(W1, W2), maxSources = 6)
    assertEquals(capped.map(_.window).distinct, Vector(W1))
    assertEquals(skippedCapped, Vector(W2.label))
    // A window with no researcher gets no query.
    val (none, _) = PathsJob.defaultQueries(metrics, membership, Vector(win(2001, 2002)), 50)
    assertEquals(none, Vector.empty[BenchmarkQuery])
  }

  test("R-S3 F1: the cache stays bounded during a 10-hop search and is empty after release") {
    val links = ComponentsJob.adjacency(edges(spark, path(W1, 1, 13)))
    val sources = spark.createDataFrame(
      java.util.List.of(Row(W1.label, n(1))),
      StructType(
        Array(
          StructField("windowLabel", DataTypes.StringType, false),
          StructField("source", DataTypes.StringType, false)
        )
      )
    )
    val before = spark.sparkContext.getPersistentRDDs.size
    val res = PathsJob.search(spark, links, sources, None, 10)
    assertEquals(res.hopsRun, 10)
    assertEquals(res.frontierSizes, Vector.fill(10)(1L))
    val during = spark.sparkContext.getPersistentRDDs.size
    // At most the adjacency list, the last visited, next/frontier and truncated tables.
    assert(during - before <= 4, s"persisted RDDs grew from $before to $during")
    // n(11) is reached at hop 10 with a non-empty frontier, so the search is truncated.
    assertEquals(rows(res.truncated).map(_.getString(1)), Vector(n(1)))
    assertEquals(res.visited.count(), 11L)
    res.release()
    assertEquals(spark.sparkContext.getPersistentRDDs.size, before)
  }

  test("R-S3 F2: symmetryChecked counts the searched pairs whose reverse was searched") {
    // (n(1), n(3)) and (n(3), n(5)) are searched; n(3) is a source, so (n(3), n(1)) is added.
    val out = analyze(path(W1, 1, 5), Seq(n(1) -> n(3), n(3) -> n(5)))
    assertEquals(out.counters("paths.symmetryChecked"), 1L)
    assertEquals(out.counters("paths.hopsRun"), 2L)
    assertEquals(out.counters("paths.benchmarkPairs"), 2L)
    assertEquals(out.counters("paths.benchmarkQueries"), 2L)
  }

  test("R-S3 F2: PATH_DISTANCE_ASYMMETRIC through its record builder") {
    val d = Map(
      (W1.label, n(1), n(2)) -> Some(2),
      (W1.label, n(2), n(1)) -> Some(3),
      (W1.label, n(1), n(3)) -> Some(1),
      (W1.label, n(3), n(1)) -> Some(1)
    )
    val (vs, checked) = PathsJob.asymmetryViolations(ctx, d)
    assertEquals(checked, 2L)
    assertEquals(vs.map(_.code), Vector("PATH_DISTANCE_ASYMMETRIC"))
    assertEquals(vs.head.windowLabel, "w2016-2020")
    assertEquals(vs.head.entityIds, IdEncoding.sortedDistinct(Seq(n(1), n(2))))
    assertEquals(
      vs.head.detail,
      s"distance ${n(1)} to ${n(2)} in w2016-2020 (2) differs from ${n(2)} to ${n(1)} (3)"
    )
    assertEquals(Validation.errors(vs.head), Vector.empty)
  }

  test("R-S3 F2: analytics counters fire; a rejected analytics violation fails the run") {
    val good = PathsJob
      .asymmetryViolations(
        ctx,
        Map((W1.label, n(1), n(2)) -> Some(2), (W1.label, n(2), n(1)) -> Some(3))
      )
      ._1
      .head
    val hop = good.copy(code = "PATH_HOP_WITHOUT_EDGE")
    val invalid = good.copy(code = "OUTPUT_RECORD_INVALID", windowLabel = "all")
    val rejected = good.copy(entityIds = Vector.empty)
    val out = GraphRun.analyticsOutput(
      spark,
      Vector.empty,
      spark.sparkContext.parallelize(Seq(good, hop, invalid, rejected), 2),
      Map.empty,
      Vector(W1),
      GraphRun.AnalyticsRun(0, 0, 0, Vector.empty, Map.empty, Map.empty, 0)
    )
    assertEquals(out.counters("analytics.violations.PATH_DISTANCE_ASYMMETRIC"), 1L)
    assertEquals(out.counters("analytics.violations.PATH_HOP_WITHOUT_EDGE"), 1L)
    assertEquals(out.counters("analytics.violations.OUTPUT_RECORD_INVALID"), 1L)
    assertEquals(out.counters("analytics.violations.rejectedByValidator"), 1L)
    // Tables: one per label (all and the window); the rejected record is not written.
    assertEquals(out.tables.map(_.window), Vector("all", "w2016-2020"))
    assertEquals(out.tables.map(t => t.rows.count()).sum, 3L)
    assertEquals(
      GraphRun.validatorRejections(out.counters),
      Left(
        RunFailure(
          1,
          Vector("1 integrity-violation record(s) failed the core validator; nothing is published")
        )
      )
    )
  }

  test("identical outputs with 2 and 8 partitions") {
    def snapshot(p: Int): Vector[String] = {
      spark.conf.set("spark.sql.shuffle.partitions", p.toString)
      val es = path(W1, 1, 12) ++ Seq((W1, n(1), n(5)), (W1, n(3), n(9)))
      val out = analyze(es, Seq(n(1) -> n(12), n(2) -> n(10)), p = params(minSize = 5L, k = 4))
      out.tables.flatMap(t => rows(t.rows).map(r => s"${t.name} $r")).sorted
    }
    try assertEquals(snapshot(2), snapshot(8))
    finally spark.conf.set("spark.sql.shuffle.partitions", "4")
  }
}
