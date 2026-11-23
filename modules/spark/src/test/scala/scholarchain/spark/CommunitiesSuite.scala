package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.{DataFrame, Row, SparkSession}
import org.apache.spark.storage.StorageLevel

import scholarchain.core.ids.Pairs
import scholarchain.core.model.*

/**
 * Work orders S4 and S4R, jobs 6 (communities, `lpa-weighted-sync-selfvote-v1` with the connected
 * split) and 7 (bridges): hand-checkable window graphs with the expected values written out.
 * Researchers are `n(i)` (byte-wise order = number).
 */
class CommunitiesSuite extends munit.FunSuite {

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
    tmp = JFiles.createTempDirectory("scholarchain-spark-s4-comm-")
    spark = SparkSessions.local("local[2]", "scholarchain-s4-comm", 4, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null) deleteRecursively(tmp)
  }

  private def rows(df: DataFrame): Vector[Row] = df.collectAsList().asScala.toVector

  /** Job 2's edge projection with explicit weights (`jointPublicationCount`). */
  private def weighted(es: Seq[(TimeWindow, String, String, Long)]): DataFrame =
    spark.createDataFrame(
      es.map { (w, a, b, k) =>
        val (x, y) = Pairs.canonical(a, b).fold(m => throw new IllegalStateException(m), identity)
        Row(w.label, x, y, k, edgeId(w, a, b))
      }.asJava,
      CoauthorshipJob.EdgeStatsSchema
    )

  private def runFrames(
      vs: DataFrame,
      es: DataFrame,
      windows: Vector[TimeWindow],
      maxIterations: Int
  ): CommunitiesOutput =
    CommunitiesJob
      .run(spark, ctx, vs, es, windows, 2, maxIterations, 100)
      .fold(m => fail(m), identity)

  private def run(
      es: Seq[(TimeWindow, String, String)],
      extra: Seq[(TimeWindow, String)] = Nil,
      windows: Vector[TimeWindow] = Vector(W1),
      maxIterations: Int = 20
  ): CommunitiesOutput = {
    val vs = vertices(spark, extra ++ es.flatMap((w, a, b) => Seq(w -> a, w -> b)))
    runFrames(vs, edges(spark, es), windows, maxIterations)
  }

  private def table(out: CommunitiesOutput, tpe: String, w: TimeWindow = W1): Vector[Row] =
    rows(out.tables.find(t => t.tpe == tpe && t.window == w.label).get.rows)

  /** researcher -> (communityId, size, iterations, converged). */
  private def members(out: CommunitiesOutput, w: TimeWindow = W1) =
    table(out, "communities", w)
      .map(r =>
        r.getAs[String]("researcherId") -> (
          r.getAs[String]("communityId"),
          r.getAs[Long]("communitySize"),
          r.getAs[Int]("iterations"),
          r.getAs[Boolean]("converged")
        )
      )
      .toMap

  /** (researcher, measure) -> value. */
  private def bridges(out: CommunitiesOutput, w: TimeWindow = W1): Map[(String, String), Double] =
    table(out, "bridges", w)
      .map(r =>
        (r.getAs[String]("researcherId"), r.getAs[String]("measure")) -> r.getAs[Double]("value")
      )
      .toMap

  /**
   * Invariant: every community is connected through edges whose two ends are its members (a
   * breadth-first search on the fixture edges from the community ID, which is a member).
   */
  private def assertConnected(
      out: CommunitiesOutput,
      es: Seq[(TimeWindow, String, String)],
      w: TimeWindow = W1
  ): Unit = {
    val inWindow = es.filter(_._1 == w).map((_, a, b) => (a, b))
    members(out, w).groupBy(_._2._1).foreach { (cid, ms) =>
      val set = ms.keySet
      var seen = Set(cid)
      var frontier = Set(cid)
      while (frontier.nonEmpty) {
        val next = inWindow.flatMap { (a, b) =>
          if (frontier(a) && set(b)) Seq(b) else if (frontier(b) && set(a)) Seq(a) else Nil
        }.toSet -- seen
        seen ++= next
        frontier = next
      }
      assertEquals(seen, set, s"community $cid is not connected")
    }
  }

  private def clique(w: TimeWindow, ids: Seq[Int]): Seq[(TimeWindow, String, String)] =
    for {
      i <- ids
      j <- ids
      if i < j
    } yield (w, n(i), n(j))

  /** Two 4-cliques n(1)..n(4) and n(5)..n(8), joined by the edge n(4) - n(5). */
  private val TwoCliques = clique(W1, 1 to 4) ++ clique(W1, 5 to 8) :+ ((W1, n(4), n(5)))

  /** A star: centre n(3), leaves n(1), n(2), n(4), n(5). */
  private val Star = Seq(1, 2, 4, 5).map(i => (W1, n(3), n(i)))

  test("K2 with weight 3: one community, converged in 1 iteration") {
    // Iteration 1: n(1) scores n(1) 3 (self) and n(2) 3: tie, n(1); n(2) scores n(2) 3 (self) and
    // n(1) 3: tie, n(1). Iteration 2 changes nothing.
    val vs = vertices(spark, Seq(W1 -> n(1), W1 -> n(2)))
    val out = runFrames(vs, weighted(Seq((W1, n(1), n(2), 3L))), Vector(W1), 20)
    assertEquals(members(out), Map(n(1) -> (n(1), 2L, 1, true), n(2) -> (n(1), 2L, 1, true)))
    assertEquals(out.iterations, Map("w2016-2020" -> 1))
    assertEquals(out.converged, Map("w2016-2020" -> true))
    assertEquals(out.counters("communities.iterationsRun"), 2L)
    assertEquals(out.counters("communities.w2016-2020.crossCommunityEdges"), 0L)
    assertEquals(table(out, "cross-community-edges").size, 0)
    assertEquals(
      table(out, "communities").head.getAs[String]("algorithm"),
      "lpa-weighted-sync-selfvote-v1"
    )
  }

  test("a star with 4 leaves: one community, converged in 2 iterations") {
    // Iteration 1: n(3) -> n(1) (five labels tie at 1); n(1) keeps n(1), n(2) keeps n(2) (self ties
    // n(3), smaller); n(4), n(5) -> n(3). Iteration 2: n(3) scores n(1) 2 (self + n(1)) and n(3) 2
    // (n(4), n(5)): tie, n(1); every leaf scores its own label 1 and n(1) 1: n(1). Iteration 3
    // changes nothing.
    val out = run(Star)
    (1 to 5).foreach(i => assertEquals(members(out)(n(i)), (n(1), 5L, 2, true)))
    assertEquals(out.counters("communities.w2016-2020.communities"), 1L)
    assertEquals(out.counters("communities.w2016-2020.splitLabelGroups"), 0L)
    assertConnected(out, Star)
  }

  test("the 3-path: one community, converged") {
    // Iteration 1: n(1), n(1), n(2); iteration 2: all n(1); iteration 3 changes nothing.
    val es = path(W1, 1, 3)
    val out = run(es)
    (1 to 3).foreach(i => assertEquals(members(out)(n(i)), (n(1), 3L, 2, true)))
    assertEquals(out.converged, Map("w2016-2020" -> true))
    assertConnected(out, es)
  }

  test("K2,2: one community, converged in 2 iterations") {
    // n(1), n(2) | n(3), n(4). Iteration 1: n(1) n(1), n(2) n(2) (self ties, smaller wins), n(3)
    // n(1), n(4) n(1). Iteration 2: n(2) scores n(2) 1 and n(1) 2: n(1); all n(1).
    val es = Seq((W1, n(1), n(3)), (W1, n(1), n(4)), (W1, n(2), n(3)), (W1, n(2), n(4)))
    val out = run(es)
    (1 to 4).foreach(i => assertEquals(members(out)(n(i)), (n(1), 4L, 2, true)))
    assertEquals(out.iterations, Map("w2016-2020" -> 2))
    assertEquals(out.counters("communities.w2016-2020.converged"), 1L)
    assertEquals(table(out, "cross-community-edges").size, 0)
  }

  test("two 4-cliques joined by one edge: 2 communities, 1 cross-community edge") {
    val out = run(TwoCliques)
    val m = members(out)
    // Iteration 1: n(1) to n(4) -> n(1); n(5) -> n(4) (n(4) the smallest of five tied labels);
    // n(6) to n(8) -> n(5). Iteration 2: n(4) scores n(1) 4 (n(1), n(2), n(3) and its own label
    // n(1), weight 1) against n(4) 1 (n(5)); n(5) scores n(5) 3 (n(6) to n(8)) against n(4) 1 (its
    // own label, self-vote weight 1) and n(1) 1 (n(4)): two communities. Iteration 3 changes
    // nothing.
    (1 to 4).foreach(i => assertEquals(m(n(i)), (n(1), 4L, 2, true)))
    (5 to 8).foreach(i => assertEquals(m(n(i)), (n(5), 4L, 2, true)))
    val cross = table(out, "cross-community-edges")
    assertEquals(cross.size, 1)
    val e = cross.head
    assertEquals(
      (e.getAs[String]("communityA"), e.getAs[String]("communityB")),
      (n(1), n(5))
    )
    assertEquals(e.getAs[Long]("jointPublicationCount"), 1L)
    // Provenance: the two community IDs and the one crossing edge.
    assertEquals(
      e.getAs[Row]("provenance").getAs[scala.collection.Seq[String]]("sourceRecordIds").toVector,
      Vector(edgeId(W1, n(4), n(5)), n(1), n(5)).sorted
    )
    assertEquals(out.iterations, Map("w2016-2020" -> 2))
    assertEquals(out.converged, Map("w2016-2020" -> true))
    assertEquals(out.counters("communities.w2016-2020.communities"), 2L)
    assertEquals(out.counters("communities.w2016-2020.researchers"), 8L)
    assertEquals(out.counters("communities.w2016-2020.largest"), 4L)
    assertEquals(out.counters("communities.w2016-2020.crossCommunityEdges"), 1L)
    assertEquals(out.counters("communities.w2016-2020.iterations"), 2L)
    assertEquals(out.counters("communities.w2016-2020.converged"), 1L)
    assertEquals(out.counters("communities.w2016-2020.labelGroups"), 2L)
    assertEquals(out.counters("communities.w2016-2020.splitLabelGroups"), 0L)
    assertEquals(out.counters("communities.iterationsRun"), 3L)
    // R-S4-2 F2: the split propagates over the 12 clique edges: iteration 1 gives n(1) and n(5)
    // to every member, iteration 2 changes nothing.
    assertEquals(out.counters("communities.splitIterations"), 2L)
    assertEquals(out.counters("communities.invalidRecords"), 0L)
    assertEquals(out.splitLabelGroups, Map("w2016-2020" -> 0L))
    assertConnected(out, TwoCliques)
  }

  test("connected split: a disconnected label group becomes connected communities") {
    // The star with the iteration cap forced to 1: after iteration 1 the labels are n(1): n(1),
    // n(3); n(2): n(2); n(3): n(4), n(5). The n(3) group {n(4), n(5)} has no edge inside it, so it
    // is split into {n(4)} and {n(5)}.
    val vs = vertices(spark, Star.flatMap((w, a, b) => Seq(w -> a, w -> b)))
    val p = CommunitiesJob.propagate(
      spark,
      vs.select(col("windowLabel"), col("researcherId").as("v")).distinct(),
      edges(spark, Star)
        .select(
          col("windowLabel"),
          col("researcherA").as("v"),
          col("researcherB").as("n"),
          col("jointPublicationCount").as("w")
        )
        .union(
          edges(spark, Star).select(
            col("windowLabel"),
            col("researcherB").as("v"),
            col("researcherA").as("n"),
            col("jointPublicationCount").as("w")
          )
        ),
      Vector(W1.label),
      2,
      1
    )
    val labels = rows(p.labels).map(r => r.getAs[String]("v") -> r.getAs[String]("label")).toMap
    // Without the split, n(4) and n(5) would form one community with no edge between them.
    assertEquals((labels(n(4)), labels(n(5))), (n(3), n(3)))
    val out = run(Star, maxIterations = 1)
    assertEquals(
      members(out),
      Map(
        n(1) -> (n(1), 2L, 1, false),
        n(3) -> (n(1), 2L, 1, false),
        n(2) -> (n(2), 1L, 1, false),
        n(4) -> (n(4), 1L, 1, false),
        n(5) -> (n(5), 1L, 1, false)
      )
    )
    assertEquals(out.counters("communities.w2016-2020.labelGroups"), 3L)
    assertEquals(out.counters("communities.w2016-2020.splitLabelGroups"), 1L)
    assertEquals(out.counters("communities.w2016-2020.splitParts"), 2L)
    assertEquals(out.counters("communities.w2016-2020.communities"), 4L)
    // R-S4-2 F2: the only same-label edge is n(1) - n(3): iteration 1 gives n(3) the label n(1),
    // iteration 2 changes nothing.
    assertEquals(out.counters("communities.splitIterations"), 2L)
    assertEquals(out.splitLabelGroups, Map("w2016-2020" -> 1L))
    // n(3) - n(2), n(3) - n(4), n(3) - n(5) cross communities.
    assertEquals(
      table(out, "cross-community-edges")
        .map(r => (r.getAs[String]("communityA"), r.getAs[String]("communityB")))
        .toSet,
      Set((n(1), n(2)), (n(1), n(4)), (n(1), n(5)))
    )
    assertConnected(out, Star)
  }

  test("bridges: the bridge researcher n(4) has cross degree 1, 1 community, 0.375") {
    val b = bridges(run(TwoCliques))
    // n(4): neighbours n(1), n(2), n(3) (own community) and n(5): 1 - ((3/4)^2 + (1/4)^2).
    assertEquals(b((n(4), "CROSS_COMMUNITY_DEGREE")), 1.0)
    assertEquals(b((n(4), "COMMUNITIES_CONNECTED")), 1.0)
    assertEquals(b((n(4), "PARTICIPATION_COEFFICIENT")), 0.375)
    assertEquals(b((n(5), "PARTICIPATION_COEFFICIENT")), 0.375)
    // n(1): every neighbour in its own community.
    assertEquals(b((n(1), "CROSS_COMMUNITY_DEGREE")), 0.0)
    assertEquals(b((n(1), "COMMUNITIES_CONNECTED")), 0.0)
    assertEquals(b((n(1), "PARTICIPATION_COEFFICIENT")), 0.0)
    // Three measures for each of the 8 researchers.
    assertEquals(b.size, 24)
    // The same values as the core reference (BridgeMeasures.compute).
    assertEquals(
      BridgeMeasures.compute(n(1), Seq(n(1), n(1), n(1), n(5)))(
        BridgeMeasure.ParticipationCoefficient
      ),
      0.375
    )
  }

  test("bridges: parameters, definition and an isolated researcher") {
    val out = run(TwoCliques, extra = Seq(W1 -> n(9)))
    val rs = table(out, "bridges")
    val r4 = rs.find(r => r.getAs[String]("researcherId") == n(4)).get
    assertEquals(r4.getAs[String]("definitionRef"), "CONTRACTS.md#5.15-bridge-measures")
    assertEquals(
      r4.getAs[scala.collection.Map[String, String]]("parameters").toMap,
      Map(
        "communityAlgorithm" -> "lpa-weighted-sync-selfvote-v1",
        "communityIterations" -> "2",
        "communityConverged" -> "true",
        "communityMaxIterations" -> "20",
        "neighbourCounts" -> "unweighted-distinct"
      )
    )
    val b = bridges(out)
    assertEquals(b((n(9), "PARTICIPATION_COEFFICIENT")), 0.0)
    assertEquals(b((n(9), "CROSS_COMMUNITY_DEGREE")), 0.0)
    // The singleton keeps its own label: a community of one named by its member.
    assertEquals(members(out)(n(9)), (n(9), 1L, 2, true))
    // The participation scores handed to the final metrics.
    val scores = rows(out.bridgeScores)
      .map(r => r.getAs[String]("researcherId") -> r.getAs[Double]("participation"))
      .toMap
    assertEquals(scores(n(4)), 0.375)
    assertEquals(scores.size, 9)
  }

  test("weighted votes and the self-vote: heavier labels win; ties go to the smallest label") {
    // One iteration (cap 1):
    // - n(5): n(1) weight 1, n(3) weight 2; self n(5) 2 (its heaviest edge). n(3) and n(5) tie at
    //   2 and beat n(1) (smaller but lighter): n(5) takes n(3).
    // - n(20): n(11) 2, n(12) 2, self 2: a three-way tie, n(11).
    // - n(30): n(31) 1, n(37) 3, self 3: n(30) and n(37) tie, n(30) keeps its label (without the
    //   self-vote it would take n(37)).
    val es = weighted(
      Seq(
        (W1, n(5), n(1), 1L),
        (W1, n(5), n(3), 2L),
        (W1, n(20), n(11), 2L),
        (W1, n(20), n(12), 2L),
        (W1, n(30), n(31), 1L),
        (W1, n(30), n(37), 3L)
      )
    )
    val vs = ComponentsJob
      .adjacency(es)
      .select(col("windowLabel"), col("v"))
      .distinct()
    val wadj = es
      .select(
        col("windowLabel"),
        col("researcherA").as("v"),
        col("researcherB").as("n"),
        col("jointPublicationCount").as("w")
      )
      .union(
        es.select(
          col("windowLabel"),
          col("researcherB").as("v"),
          col("researcherA").as("n"),
          col("jointPublicationCount").as("w")
        )
      )
    val p = CommunitiesJob.propagate(spark, vs, wadj, Vector(W1.label), 2, 1)
    val labels = rows(p.labels).map(r => r.getAs[String]("v") -> r.getAs[String]("label")).toMap
    assertEquals(labels(n(5)), n(3))
    assertEquals(labels(n(20)), n(11))
    assertEquals(labels(n(30)), n(30))
    // Leaves: n(1) keeps n(1) (self 1 ties n(5) 1); n(3) keeps n(3) (self 2 ties n(5) 2); n(12)
    // keeps n(12) (smaller than n(20)); n(37) takes n(30) (3 against its own 3, smaller).
    assertEquals(labels(n(1)), n(1))
    assertEquals(labels(n(3)), n(3))
    assertEquals(labels(n(12)), n(12))
    assertEquals(labels(n(37)), n(30))
    assertEquals(p.iterations, Map("w2016-2020" -> 1))
    assertEquals(p.converged, Map("w2016-2020" -> false))
    assertEquals(p.iterationsRun, 1)
  }

  test("windows are independent and converge on their own") {
    val es = TwoCliques :+ ((W2, n(1), n(2)))
    val out = run(es, windows = Vector(W1, W2))
    assertEquals(out.converged, Map("w2016-2020" -> true, "w2021-2026" -> true))
    assertEquals(out.iterations, Map("w2016-2020" -> 2, "w2021-2026" -> 1))
    assertEquals(members(out)(n(4)), (n(1), 4L, 2, true))
    assertEquals(members(out, W2)(n(2)), (n(1), 2L, 1, true))
  }

  test("an invalid record is counted, not written, and recorded as a violation") {
    val out = run(TwoCliques, extra = Seq(W1 -> "not-a-researcher-id"))
    assertEquals(out.counters("communities.invalidRecords"), 1L)
    assertEquals(out.counters("bridges.invalidRecords"), 3L)
    assertEquals(members(out).size, 8)
    // The bad ID is not a stable ID, so the violation cites none and is only counted.
    assertEquals(out.violations.count(), 0L)
  }

  test("R-S4 F3: invalid membership, cross-community edge and bridges give OUTPUT_RECORD_INVALID") {
    // x is a valid stable ID (a ge1: edge ID) but not a researcher ID. The triangle n(1), n(2),
    // n(3) has weight 5; x hangs on n(1) with weight 1. Iteration 1: the triangle takes n(1); x
    // scores x 1 (self) and n(1) 1: x (byte-wise "ge1:" < "r1:"). So x is a community of its own,
    // and the edge x - n(1) is a cross-community edge whose communityA is not a researcher ID.
    val x = edgeId(W1, n(8), n(9))
    val es = weighted(Seq((W1, n(1), n(2), 5L), (W1, n(1), n(3), 5L), (W1, n(2), n(3), 5L)))
      .union(
        spark.createDataFrame(
          Seq(Row(W1.label, x, n(1), 1L, edgeId(W1, n(1), n(9)))).asJava,
          CoauthorshipJob.EdgeStatsSchema
        )
      )
    val vs = vertices(spark, Seq(n(1), n(2), n(3), x).map(W1 -> _))
    val out = runFrames(vs, es, Vector(W1), 20)
    assertEquals(out.counters("communities.invalidRecords"), 1L)
    assertEquals(out.counters("crossCommunityEdges.invalidRecords"), 1L)
    assertEquals(out.counters("bridges.invalidRecords"), 3L)
    assertEquals(members(out).keySet, Set(n(1), n(2), n(3)))
    assertEquals(table(out, "cross-community-edges").size, 0)
    val vs2 = out.violations.collect().toVector
    assertEquals(vs2.map(_.code).distinct, Vector("OUTPUT_RECORD_INVALID"))
    assertEquals(vs2.size, 5)
    assertEquals(vs2.count(_.entityIds == Vector(x)), 4)
    val cross = vs2.filter(_.detail.startsWith("cross-community edge of window w2016-2020"))
    assertEquals(cross.map(_.entityIds), Vector(Vector(x, n(1)).sorted))
    assertEquals(
      vs2.count(_.detail.startsWith("community membership of window w2016-2020 failed")),
      1
    )
  }

  test("R-S4 F4: release unpersists the adjacency list, vertices and output frames") {
    val out = run(TwoCliques)
    out.tables.foreach(t => rows(t.rows))
    val (adj, verts) = (out.cached(0), out.cached(1))
    assertNotEquals(adj.storageLevel, StorageLevel.NONE)
    assertNotEquals(verts.storageLevel, StorageLevel.NONE)
    out.release()
    out.cached.foreach(df => assertEquals(df.storageLevel, StorageLevel.NONE))
  }

  test("R-S4-2 F1: the split cap fails the run; the job's frames are released") {
    // TwoCliques: label propagation converges (2 groups); the split needs 2 iterations (1 changes
    // every label but n(1) and n(5), the second confirms), so a split cap of 1 fails.
    val vs = vertices(spark, TwoCliques.flatMap((w, a, b) => Seq(w -> a, w -> b)))
    val es = edges(spark, TwoCliques)
    rows(vs)
    rows(es)
    val before = spark.sparkContext.getPersistentRDDs.keySet.toSet
    val res = CommunitiesJob.run(spark, ctx, vs, es, Vector(W1), 2, 20, 1)
    res match {
      case Right(_) => fail("expected the split cap to fail the job")
      case Left(m) =>
        assert(
          m.startsWith(
            "community split: connected components did not converge within 1 iterations " +
              "(components.max-iterations); "
          ),
          m
        )
    }
    // The adjacency list, the vertices, the propagation labels and the split's labels are
    // unpersisted before the failure is returned.
    // No RDD persisted by the failed job is still persisted (older ones may have been cleaned).
    assertEquals(spark.sparkContext.getPersistentRDDs.keySet.toSet -- before, Set.empty[Int])
  }

  test("identical outputs with 2 and 8 partitions") {
    def snapshot(p: Int): Vector[String] = {
      spark.conf.set("spark.sql.shuffle.partitions", p.toString)
      val es = TwoCliques ++ path(W2, 10, 17) ++ clique(W2, 20 to 23) ++ Star
      val out = run(es, extra = Seq(W1 -> n(9)), windows = Vector(W1, W2), maxIterations = 1)
      out.tables.flatMap(t => rows(t.rows).map(r => s"${t.name} $r")).sorted
    }
    try assertEquals(snapshot(2), snapshot(8))
    finally spark.conf.set("spark.sql.shuffle.partitions", "4")
  }
}
