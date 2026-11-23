package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.types.{DataType, DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}

import scholarchain.core.model.*

/**
 * Work order S5, job 9 (temporal analysis): consecutive comparison windows only, a researcher
 * absent in one window, hand-checked deltas, the comparability note, the window-boundary coverage
 * and the invalid-record counter. Values are written out.
 */
class TemporalSuite extends munit.FunSuite {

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
    tmp = JFiles.createTempDirectory("scholarchain-spark-s5-temporal-")
    spark =
      SparkSessions.local("local[2]", "scholarchain-s5-temporal", 4, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null) deleteRecursively(tmp)
  }

  private def rows(df: DataFrame): Vector[Row] = df.collectAsList().asScala.toVector

  private val W0: TimeWindow = win(1985, 2015)

  private def sf(n: String, t: DataType, nullable: Boolean = false) = StructField(n, t, nullable)

  /** The `ResearcherMetricsV2` columns job 9 reads. */
  private val MetricsCols = StructType(
    Array(
      sf("researcherId", DataTypes.StringType),
      sf("windowLabel", DataTypes.StringType),
      sf("publicationCount", DataTypes.LongType),
      sf("distinctCoauthorCount", DataTypes.LongType),
      sf("totalCoauthorOccurrences", DataTypes.LongType),
      sf("averageCoauthorsPerPaper", DataTypes.DoubleType),
      sf("maximumCoauthorsOnOnePaper", DataTypes.LongType),
      sf("weightedDegree", DataTypes.DoubleType),
      sf("bridgeScore", DataTypes.DoubleType, nullable = true),
      sf("coreness", DataTypes.IntegerType, nullable = true)
    )
  )

  /** (researcher, window, P, C, T, M, W, bridge, coreness); A = T / P. */
  private def metrics(ms: Seq[(String, TimeWindow, Long, Long, Long, Long, Double, Double, Int)]) =
    spark.createDataFrame(
      ms.map((r, w, p, c, t, m, wd, b, k) =>
        Row(r, w.label, p, c, t, t.toDouble / p.toDouble, m, wd, b, k)
      ).asJava,
      MetricsCols
    )

  /** researcher -> metric wire -> (from, to, delta) of one window pair. */
  private def changes(out: TemporalOutput, to: TimeWindow) =
    rows(out.tables.find(_.window == to.label).get.rows)
      .map(r =>
        (r.getAs[String]("researcherId"), r.getAs[String]("metric")) -> (
          Option(r.getAs[java.lang.Double]("fromValue")).map(_.doubleValue),
          Option(r.getAs[java.lang.Double]("toValue")).map(_.doubleValue),
          Option(r.getAs[java.lang.Double]("delta")).map(_.doubleValue)
        )
      )
      .toMap

  private val Fixture = Seq(
    // n(1) in all three windows; n(2) only in W0 and W1; n(3) only in W2 (absent in W0 and W1).
    (n(1), W0, 4L, 3L, 6L, 2L, 5.0, 0.5, 2),
    (n(1), W1, 2L, 2L, 4L, 3L, 3.0, 0.0, 1),
    (n(1), W2, 1L, 1L, 1L, 1L, 1.0, 0.0, 1),
    (n(2), W0, 1L, 1L, 1L, 1L, 1.0, 0.0, 1),
    (n(2), W1, 3L, 2L, 3L, 1L, 2.0, 0.5, 1),
    (n(3), W2, 2L, 1L, 2L, 1L, 2.0, 0.0, 1)
  )

  private val Coverage = Map(W0.label -> 100L, W1.label -> 40L, W2.label -> 60L)

  test("consecutive windows only; values, deltas and absent researchers written out") {
    val out = TemporalJob.run(spark, ctx, metrics(Fixture), Vector(W2, W0, W1), Coverage)
    // Two pairs, W0 -> W1 and W1 -> W2; never W0 -> W2.
    assertEquals(out.tables.map(_.window), Vector(W1.label, W2.label))
    val a = changes(out, W1)
    val b = changes(out, W2)
    // 8 measures per researcher present in either window: n(1), n(2) in W0 -> W1.
    assertEquals(a.size, 16)
    // n(1), n(2), n(3) in W1 -> W2.
    assertEquals(b.size, 24)
    assertEquals(a((n(1), "DISTINCT_COAUTHOR_COUNT")), (Some(3.0), Some(2.0), Some(-1.0)))
    assertEquals(a((n(1), "AVERAGE_COAUTHORS_PER_PAPER")), (Some(1.5), Some(2.0), Some(0.5)))
    assertEquals(a((n(1), "MAXIMUM_COAUTHORS_ON_ONE_PAPER")), (Some(2.0), Some(3.0), Some(1.0)))
    assertEquals(a((n(1), "BRIDGE_SCORE")), (Some(0.5), Some(0.0), Some(-0.5)))
    assertEquals(a((n(1), "CORENESS")), (Some(2.0), Some(1.0), Some(-1.0)))
    assertEquals(a((n(2), "PUBLICATION_COUNT")), (Some(1.0), Some(3.0), Some(2.0)))
    // n(3) is absent in W1: fromValue and delta are null.
    assertEquals(b((n(3), "DISTINCT_COAUTHOR_COUNT")), (None, Some(1.0), None))
    assertEquals(b((n(3), "AVERAGE_COAUTHORS_PER_PAPER")), (None, Some(1.0), None))
    // n(2) is absent in W2: toValue and delta are null.
    assertEquals(b((n(2), "WEIGHTED_DEGREE")), (Some(2.0), None, None))
    assert(!a.contains((n(3), "PUBLICATION_COUNT")))
    assertEquals(out.counters("temporal.w1985-2015.w2016-2020.rows"), 16L)
    assertEquals(out.counters("temporal.w2016-2020.w2021-2026.rows"), 24L)
    assertEquals(out.counters("temporal.invalidRecords"), 0L)
  }

  test("the comparability note: lengths, per-year rates, coverage, community IDs") {
    val out = TemporalJob.run(spark, ctx, metrics(Fixture), Vector(W0, W1, W2), Coverage)
    val r = rows(out.tables.find(_.window == W1.label).get.rows)
      .find(r =>
        r.getAs[String]("researcherId") == n(1) && r.getAs[String]("metric") == "PUBLICATION_COUNT"
      )
      .get
    // 4 works over 31 years = 0.1290 per year; 2 over 5 years = 0.4000 per year.
    assertEquals(
      r.getAs[String]("comparabilityNote"),
      "Windows w1985-2015 (31 years) and w2016-2020 (5 years) have unequal lengths. " +
        "Per-year rates: 0.1290 per year in w1985-2015, 0.4000 per year in w2016-2020. " +
        "Sample coverage per window (dated resolved works): 100 in w1985-2015 (3.2258 per year), " +
        "40 in w2016-2020 (8.0000 per year). Community IDs are never compared across windows; " +
        "membership changes are reported in TemporalMembershipChange, which compares only " +
        "member sets, sizes and counts."
    )
    // Data-driven (review R-S5 finding 3): equal coverage is stated as numbers, with no claim of
    // unevenness.
    assert(
      TemporalJob
        .note(W1, W1, Map(W1.label -> 10L), CollaborationMetric.Coreness, None, None)
        .contains("10 in w2016-2020 (2.0000 per year), 10 in w2016-2020 (2.0000 per year)."),
      "equal coverage"
    )
    assert(!r.getAs[String]("comparabilityNote").contains("uneven"))
    assert(!r.getAs[String]("comparabilityNote").contains("overlap is compared"))
    assert(!r.getAs[String]("comparabilityNote").contains("not yet reported"))
    val avg = rows(out.tables.find(_.window == W2.label).get.rows)
      .find(r =>
        r.getAs[String]("researcherId") == n(3) && r.getAs[String]("metric") == "WEIGHTED_DEGREE"
      )
      .get
    assert(
      avg
        .getAs[String]("comparabilityNote")
        .contains("Per-year rates: absent in w2016-2020, 0.3333 per year in w2021-2026."),
      avg.getAs[String]("comparabilityNote")
    )
    val bridge = rows(out.tables.find(_.window == W2.label).get.rows)
      .find(r => r.getAs[String]("metric") == "BRIDGE_SCORE")
      .get
    assert(bridge.getAs[String]("comparabilityNote").contains("not a count, so no per-year rate"))
  }

  test("window boundaries: coverage counts 2015 in w1985-2015, 2016 and 2020 in w2016-2020") {
    val wi = spark.createDataFrame(
      Seq[Integer](1985, 2015, 2016, 2020, 2021, 2026, null).map(y => Row(y)).asJava,
      StructType(Array(sf("year", DataTypes.IntegerType, nullable = true)))
    )
    assertEquals(
      TemporalJob.coverage(wi, Vector(W0, W1, W2)),
      Map(W0.label -> 2L, W1.label -> 2L, W2.label -> 2L)
    )
  }

  test("R-S5 finding 6: release unpersists every frame job 9 cached") {
    val before = spark.sparkContext.getPersistentRDDs.keySet.toSet
    val out = TemporalJob.run(spark, ctx, metrics(Fixture), Vector(W0, W1, W2), Coverage)
    // Materialize the cached rows (as the table writes do).
    out.tables.foreach(t => assert(t.rows.count() > 0L))
    assertNotEquals(spark.sparkContext.getPersistentRDDs.keySet.toSet -- before, Set.empty[Int])
    out.release()
    assertEquals(spark.sparkContext.getPersistentRDDs.keySet.toSet -- before, Set.empty[Int])
  }

  test("fewer than two comparison windows: no table") {
    val out = TemporalJob.run(spark, ctx, metrics(Fixture), Vector(W1), Coverage)
    assertEquals(out.tables, Vector.empty)
  }

  test("an invalid record is counted and not written") {
    // A researcher ID that is not a stable ID fails the core TemporalChange validator; with no
    // valid ID to cite, the record is only counted.
    val bad = Seq(("x1:not-a-researcher", W0, 1L, 1L, 1L, 1L, 1.0, 0.0, 1))
    val out = TemporalJob.run(spark, ctx, metrics(bad ++ Fixture), Vector(W0, W1), Coverage)
    assertEquals(out.counters("temporal.invalidRecords"), 8L)
    assertEquals(out.counters("temporal.w1985-2015.w2016-2020.rows"), 16L)
    assertEquals(out.violations.count(), 0L)
  }

  // ---- Work order S6 Part A: TemporalMembershipChange (DR6-1 option A).

  /**
   * Membership fixture, windows W0 (w1985-2015) -> W1 (w2016-2020):
   *   - W0: one component {1, 2, 3, 4, 5} (ID n(1), size 5); communities {1, 2, 3, 4} (ID n(1),
   *     size 4) and {5} (ID n(5), size 1); communities connected 0, 0, 0, 1, 1 for 1..5.
   *   - W1: community {1, 2, 3, 4} splits into {1, 2} (ID n(1), size 2) and {3, 4, 6} (ID n(3),
   *     size 3), each its own component; 5 is absent; 6 is new (absent in W0); communities
   *     connected 0 for everyone.
   */
  private def membershipIn(extraComponents: Seq[(String, TimeWindow, String, Long)] = Nil) = {
    val S = DataTypes.StringType
    val comps = Seq(
      (n(1), W0, n(1), 5L),
      (n(2), W0, n(1), 5L),
      (n(3), W0, n(1), 5L),
      (n(4), W0, n(1), 5L),
      (n(5), W0, n(1), 5L),
      (n(1), W1, n(1), 2L),
      (n(2), W1, n(1), 2L),
      (n(3), W1, n(3), 3L),
      (n(4), W1, n(3), 3L),
      (n(6), W1, n(3), 3L)
    ) ++ extraComponents
    val comms = Seq(
      (n(1), W0, n(1), 4L),
      (n(2), W0, n(1), 4L),
      (n(3), W0, n(1), 4L),
      (n(4), W0, n(1), 4L),
      (n(5), W0, n(5), 1L),
      (n(1), W1, n(1), 2L),
      (n(2), W1, n(1), 2L),
      (n(3), W1, n(3), 3L),
      (n(4), W1, n(3), 3L),
      (n(6), W1, n(3), 3L)
    )
    val conn = Seq(
      (n(1), W0, 0.0),
      (n(2), W0, 0.0),
      (n(3), W0, 0.0),
      (n(4), W0, 1.0),
      (n(5), W0, 1.0)
    ) ++ Seq(1, 2, 3, 4, 6).map(i => (n(i), W1, 0.0))
    def frame(cols: Seq[(String, DataType)], rs: Seq[Row]) =
      spark.createDataFrame(rs.asJava, StructType(cols.map((c, t) => sf(c, t)).toArray))
    val bridges = conn.flatMap((r, w, v) =>
      Seq(
        Row(r, w.label, "COMMUNITIES_CONNECTED", v),
        Row(r, w.label, "CROSS_COMMUNITY_DEGREE", 9.0),
        Row(r, w.label, "PARTICIPATION_COEFFICIENT", 0.5)
      )
    )
    TemporalJob.MembershipInputs(
      components = frame(
        Seq(
          "researcherId" -> S,
          "windowLabel" -> S,
          "componentId" -> S,
          "componentSize" -> DataTypes.LongType
        ),
        comps.map((r, w, c, z) => Row(r, w.label, c, z))
      ),
      communities = frame(
        Seq(
          "researcherId" -> S,
          "windowLabel" -> S,
          "communityId" -> S,
          "communitySize" -> DataTypes.LongType
        ),
        comms.map((r, w, c, z) => Row(r, w.label, c, z))
      ),
      bridges = frame(
        Seq(
          "researcherId" -> S,
          "windowLabel" -> S,
          "measure" -> S,
          "value" -> DataTypes.DoubleType
        ),
        bridges
      )
    )
  }

  private def dOpt(r: Row, k: String): Option[Double] =
    Option(r.getAs[java.lang.Double](k)).map(_.doubleValue)

  /** (researcher, measure) -> (from, to, delta, overlap) of the W0 -> W1 table. */
  private def membershipOf(out: TemporalOutput) =
    rows(out.tables.find(_.window == W1.label).get.rows)
      .map(r =>
        (r.getAs[String]("researcherId"), r.getAs[String]("measure")) ->
          (dOpt(r, "fromValue"), dOpt(r, "toValue"), dOpt(r, "delta"), dOpt(r, "overlap"))
      )
      .toMap

  private val Pair = Vector(W0, W1)

  test("S6: a community that splits, the Jaccard by hand, and the core reference") {
    val out = TemporalJob.membership(spark, ctx, membershipIn(), Pair, Coverage)
    val m = membershipOf(out)
    // n(1): A = {1, 2, 3, 4} (W0), B = {1, 2} (W1). |A ∩ B| = 2 ({1, 2}), |A ∪ B| = 4 + 2 - 2 = 4,
    // so the overlap is 2 / 4 = 0.5; fromValue and toValue are |A| = 4 and |B| = 2, delta -2.
    assertEquals(
      m((n(1), "COMMUNITY_MEMBERSHIP_JACCARD")),
      (Some(4.0), Some(2.0), Some(-2.0), Some(0.5))
    )
    // n(3): A = {1, 2, 3, 4}, B = {3, 4, 6}. |A ∩ B| = 2 ({3, 4}), |A ∪ B| = 4 + 3 - 2 = 5: 0.4.
    assertEquals(
      m((n(3), "COMMUNITY_MEMBERSHIP_JACCARD")),
      (Some(4.0), Some(3.0), Some(-1.0), Some(0.4))
    )
    assertEquals(m((n(2), "COMMUNITY_MEMBERSHIP_JACCARD"))._4, Some(0.5))
    assertEquals(m((n(4), "COMMUNITY_MEMBERSHIP_JACCARD"))._4, Some(0.4))
    // The same values from core's reference (C1C2R5).
    val a = Set(n(1), n(2), n(3), n(4))
    assertEquals(TemporalMembership.jaccard(n(1), a, Set(n(1), n(2))), Right(0.5))
    assertEquals(TemporalMembership.jaccard(n(3), a, Set(n(3), n(4), n(6))), Right(0.4))
    // 6 researchers present in either window x 4 measures.
    assertEquals(m.size, 24)
    assertEquals(out.counters("temporalMembership.invalidRecords"), 0L)
    Seq("COMPONENT_SIZE", "COMMUNITY_SIZE", "COMMUNITY_MEMBERSHIP_JACCARD", "COMMUNITIES_CONNECTED")
      .foreach(k =>
        assertEquals(out.counters(s"temporalMembership.w1985-2015.w2016-2020.$k.rows"), 6L)
      )
    // Provenance: the researcher and the community IDs used in both windows.
    val r3 = rows(out.tables.head.rows)
      .find(r =>
        r.getAs[String]("researcherId") == n(3) &&
          r.getAs[String]("measure") == "COMMUNITY_MEMBERSHIP_JACCARD"
      )
      .get
    assertEquals(
      OutputRows.provenanceOf(r3.getAs[Row]("provenance")).sourceRecordIds.toSet,
      Set(n(1), n(3))
    )
    val c4 = rows(out.tables.head.rows)
      .find(r =>
        r.getAs[String]("researcherId") == n(4) && r.getAs[String]("measure") == "COMPONENT_SIZE"
      )
      .get
    // n(4), its W0 component n(1) and its W1 component n(3).
    assertEquals(
      OutputRows.provenanceOf(c4.getAs[Row]("provenance")).sourceRecordIds,
      Vector(n(1), n(3), n(4)).sorted
    )
    assertEquals(
      r3.getAs[String]("comparabilityNote"),
      "Windows w1985-2015 (31 years) and w2016-2020 (5 years) have unequal lengths. " +
        "Membership measures are sizes and counts in each window's graph, so no per-year rate is " +
        "given. The overlap is |A ∩ B| / |A ∪ B| over the member researcher IDs of the " +
        "researcher's community in each window; fromValue and toValue are |A| and |B|. " +
        "Sample coverage per window (dated resolved works): 100 in w1985-2015 (3.2258 per year), " +
        "40 in w2016-2020 (8.0000 per year). Community IDs are never compared across windows; " +
        "membership changes are reported in TemporalMembershipChange, which compares only " +
        "member sets, sizes and counts."
    )
    out.release()
  }

  test("S6: a researcher absent in one window: overlap null, one side null") {
    val out = TemporalJob.membership(spark, ctx, membershipIn(), Pair, Coverage)
    val m = membershipOf(out)
    // n(5) is absent in W1; n(6) is absent in W0.
    assertEquals(m((n(5), "COMMUNITY_MEMBERSHIP_JACCARD")), (Some(1.0), None, None, None))
    assertEquals(m((n(6), "COMMUNITY_MEMBERSHIP_JACCARD")), (None, Some(3.0), None, None))
    assertEquals(m((n(5), "COMPONENT_SIZE")), (Some(5.0), None, None, None))
    assertEquals(m((n(6), "COMMUNITIES_CONNECTED")), (None, Some(0.0), None, None))
    assertEquals(out.counters("temporalMembership.w1985-2015.w2016-2020.absentFromWindow"), 1L)
    assertEquals(out.counters("temporalMembership.w1985-2015.w2016-2020.absentToWindow"), 1L)
    out.release()
  }

  test("S6: component-size and community-size deltas; communities connected") {
    val out = TemporalJob.membership(spark, ctx, membershipIn(), Pair, Coverage)
    val m = membershipOf(out)
    assertEquals(m((n(1), "COMPONENT_SIZE")), (Some(5.0), Some(2.0), Some(-3.0), None))
    assertEquals(m((n(3), "COMPONENT_SIZE")), (Some(5.0), Some(3.0), Some(-2.0), None))
    assertEquals(m((n(1), "COMMUNITY_SIZE")), (Some(4.0), Some(2.0), Some(-2.0), None))
    assertEquals(m((n(4), "COMMUNITY_SIZE")), (Some(4.0), Some(3.0), Some(-1.0), None))
    assertEquals(m((n(4), "COMMUNITIES_CONNECTED")), (Some(1.0), Some(0.0), Some(-1.0), None))
    assertEquals(m((n(1), "COMMUNITIES_CONNECTED")), (Some(0.0), Some(0.0), Some(0.0), None))
    out.release()
  }

  test("S6: membership rows are independent of the partition count (2 against 8)") {
    def run(p: Int): Vector[String] = {
      spark.conf.set("spark.sql.shuffle.partitions", p.toString)
      try {
        val in = membershipIn()
        val out = TemporalJob.membership(
          spark,
          ctx,
          TemporalJob.MembershipInputs(
            in.components.repartition(p),
            in.communities.repartition(p),
            in.bridges.repartition(p)
          ),
          Pair,
          Coverage
        )
        val r = rows(out.tables.head.rows).map(_.toString).sorted
        out.release()
        r
      } finally spark.conf.set("spark.sql.shuffle.partitions", "4")
    }
    val two = run(2)
    assertEquals(two.size, 24)
    assertEquals(two, run(8))
  }

  test("S6: an invalid membership row is counted and not written") {
    // A researcher ID that is not a stable ID, present only in W0's components: its four rows
    // fail the core validator (the researcher rule; the three measures without a W0 value also
    // have both values null). With no valid ID to cite, they are only counted.
    val bad = Seq(("x1:not-a-researcher", W0, "x1:not-a-researcher", 1L))
    val out = TemporalJob.membership(spark, ctx, membershipIn(bad), Pair, Coverage)
    assertEquals(out.counters("temporalMembership.invalidRecords"), 4L)
    assertEquals(out.counters("temporalMembership.w1985-2015.w2016-2020.COMPONENT_SIZE.rows"), 6L)
    assertEquals(membershipOf(out).size, 24)
    assertEquals(out.violations.count(), 0L)
    out.release()
  }

  test("S6: release unpersists the membership frames; fewer than two windows: no table") {
    val before = spark.sparkContext.getPersistentRDDs.keySet.toSet
    val out = TemporalJob.membership(spark, ctx, membershipIn(), Pair, Coverage)
    out.tables.foreach(t => assert(t.rows.count() > 0L))
    assertNotEquals(spark.sparkContext.getPersistentRDDs.keySet.toSet -- before, Set.empty[Int])
    out.release()
    assertEquals(spark.sparkContext.getPersistentRDDs.keySet.toSet -- before, Set.empty[Int])
    val none = TemporalJob.membership(spark, ctx, membershipIn(), Vector(W1), Coverage)
    assertEquals(none.tables, Vector.empty)
    assertEquals(none.counters, Map("temporalMembership.invalidRecords" -> 0L))
  }
}
