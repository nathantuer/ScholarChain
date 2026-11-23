package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.{DataFrame, Row, SparkSession}

import scholarchain.core.model.TimeWindow

/**
 * Work order S3, job 4 (connected components): hand-checkable window graphs with the expected
 * values written out.
 */
class ComponentsSuite extends munit.FunSuite {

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
    tmp = JFiles.createTempDirectory("scholarchain-spark-s3-cc-")
    spark = SparkSessions.local("local[2]", "scholarchain-s3-cc", 4, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null) deleteRecursively(tmp)
  }

  private def rows(df: DataFrame): Vector[Row] = df.collectAsList().asScala.toVector

  private def run(
      es: Seq[(TimeWindow, String, String)],
      extra: Seq[(TimeWindow, String)],
      windows: Vector[TimeWindow] = Vector(W1),
      maxIterations: Int = 100,
      checkpointInterval: Int = 2
  ): Either[String, ComponentsOutput] = {
    val e = edges(spark, es)
    val vs = vertices(spark, extra ++ es.flatMap((w, a, b) => Seq(w -> a, w -> b)))
    ComponentsJob.run(spark, ctx, vs, e, windows, checkpointInterval, maxIterations)
  }

  private def ok(x: Either[String, ComponentsOutput]): ComponentsOutput =
    x.fold(m => fail(m), identity)

  /** researcher -> (componentId, componentSize, isLargest) of one window. */
  private def members(out: ComponentsOutput, w: TimeWindow): Map[String, (String, Long, Boolean)] =
    rows(out.tables.find(t => t.tpe == "components" && t.window == w.label).get.rows)
      .map(r =>
        r.getAs[String]("researcherId") -> (
          r.getAs[String]("componentId"),
          r.getAs[Long]("componentSize"),
          r.getAs[Boolean]("isLargest")
        )
      )
      .toMap

  private def summary(out: ComponentsOutput, w: TimeWindow): Row =
    rows(out.tables.find(t => t.tpe == "component-summary" && t.window == w.label).get.rows).head

  private val Triangles = Seq(
    (W1, n(1), n(2)),
    (W1, n(2), n(3)),
    (W1, n(1), n(3)),
    (W1, n(4), n(5)),
    (W1, n(5), n(6)),
    (W1, n(4), n(6))
  )

  test("two triangles plus one isolated researcher: 3 components (3, 3, 1), fraction 3/7") {
    val out = ok(run(Triangles, Seq(W1 -> n(7))))
    val m = members(out, W1)
    assertEquals(m.size, 7)
    Seq(1, 2, 3).foreach(i => assertEquals(m(n(i)), (n(1), 3L, true)))
    // Equal sizes: the largest is the one with the smaller component ID (n(1) < n(4)).
    Seq(4, 5, 6).foreach(i => assertEquals(m(n(i)), (n(4), 3L, false)))
    assertEquals(m(n(7)), (n(7), 1L, false))
    val s = summary(out, W1)
    assertEquals(s.getAs[Long]("researchers"), 7L)
    assertEquals(s.getAs[Long]("components"), 3L)
    assertEquals(s.getAs[Long]("largestComponentSize"), 3L)
    assertEquals(s.getAs[Double]("largestComponentFraction"), 0.42857142857142855)
    assertEquals(s.getAs[Long]("singletons"), 1L)
    // One changing iteration, one that changes nothing.
    assertEquals(out.iterations, 2)
    assertEquals(out.counters("components.iterations"), 2L)
    assertEquals(out.counters("components.w2016-2020.researchers"), 7L)
    assertEquals(out.counters("components.w2016-2020.components"), 3L)
    assertEquals(out.counters("components.w2016-2020.largest"), 3L)
    assertEquals(out.counters("components.w2016-2020.singletons"), 1L)
    assertEquals(out.counters("components.invalidRecords"), 0L)
    // Provenance: the researcher and its incident ge1: edges.
    val p = rows(out.tables.find(_.tpe == "components").get.rows)
      .find(_.getAs[String]("researcherId") == n(7))
      .get
      .getAs[Row]("provenance")
    assertEquals(p.getAs[scala.collection.Seq[String]]("sourceRecordIds").toVector, Vector(n(7)))
    val p1 = rows(out.tables.find(_.tpe == "components").get.rows)
      .find(_.getAs[String]("researcherId") == n(1))
      .get
      .getAs[Row]("provenance")
    assertEquals(
      p1.getAs[scala.collection.Seq[String]]("sourceRecordIds").toVector,
      Vector(edgeId(W1, n(1), n(2)), edgeId(W1, n(1), n(3)), n(1)).sorted
    )
  }

  test("a path of length 6 needs several iterations; the label travels from one end") {
    val out = ok(run(path(W1, 1, 7), Nil, checkpointInterval = 2))
    val m = members(out, W1)
    (1 to 7).foreach(i => assertEquals(m(n(i)), (n(1), 7L, true)))
    // 6 changing iterations (one hop each), then one without change.
    assertEquals(out.iterations, 7)
    assertEquals(summary(out, W1).getAs[Double]("largestComponentFraction"), 1.0)
  }

  test("R-S4-2 F4: release unpersists every cached frame of job 4") {
    // Interval 3: the final labels (iteration 2) are a persisted cut, not a checkpoint.
    val out = ok(run(Triangles, Seq(W1 -> n(9)), checkpointInterval = 3))
    out.tables.foreach(t => rows(t.rows))
    assertEquals(out.cached.size, 6)
    out.cached.foreach(df =>
      assertNotEquals(df.storageLevel, org.apache.spark.storage.StorageLevel.NONE)
    )
    out.release()
    out.cached.foreach(df =>
      assertEquals(df.storageLevel, org.apache.spark.storage.StorageLevel.NONE)
    )
  }

  test("the iteration cap fails the run when reached without convergence") {
    val res = run(path(W1, 1, 7), Nil, maxIterations = 3)
    assert(res.isLeft)
    assert(
      res.left.toOption.get.startsWith(
        "connected components did not converge within 3 iterations (components.max-iterations)"
      ),
      res.toString
    )
  }

  test("windows are independent: an edge only in w2016-2020 joins two components there") {
    val es = Seq((W1, n(1), n(2)), (W2, n(1), n(2)), (W1, n(2), n(3)))
    val out = ok(run(es, Seq(W2 -> n(3)), windows = Vector(W1, W2)))
    assertEquals(members(out, W1)(n(3)), (n(1), 3L, true))
    assertEquals(members(out, W2)(n(3)), (n(3), 1L, false))
    assertEquals(summary(out, W2).getAs[Long]("components"), 2L)
    assertEquals(summary(out, W2).getAs[Double]("largestComponentFraction"), 0.6666666666666666)
  }

  test("an invalid membership record is counted and not written") {
    val out = ok(run(Triangles, Seq(W1 -> "not-a-researcher-id")))
    assertEquals(out.counters("components.invalidRecords"), 1L)
    assertEquals(members(out, W1).size, 6)
    // Review R-S3 F7 (documented, SPARK.md §8c): the summary describes the labelled graph, so the
    // researcher whose row failed validation still counts there (7 researchers, 6 rows written).
    assertEquals(summary(out, W1).getAs[Long]("researchers"), 7L)
    assertEquals(summary(out, W1).getAs[Long]("components"), 3L)
  }

  test("R-S3 F6: a membership row cites at most 20 incident edges, the first byte-wise") {
    // A star: n(1) with 25 neighbours.
    val star = (2 to 26).map(i => (W1, n(1), n(i)))
    val out = ok(run(star, Nil))
    val hub = rows(out.tables.find(_.tpe == "components").get.rows)
      .find(_.getAs[String]("researcherId") == n(1))
      .get
    val cited = hub
      .getAs[Row]("provenance")
      .getAs[scala.collection.Seq[String]]("sourceRecordIds")
      .toVector
    val all = (2 to 26).map(i => edgeId(W1, n(1), n(i))).sorted
    assertEquals(cited, (all.take(20) :+ n(1)).sorted)
  }

  test("convergence and determinism: identical outputs with 2 and 8 partitions") {
    def snapshot(p: Int): Vector[String] = {
      spark.conf.set("spark.sql.shuffle.partitions", p.toString)
      val out = ok(run(Triangles ++ path(W2, 10, 17), Seq(W1 -> n(7)), Vector(W1, W2)))
      out.tables.flatMap(t => rows(t.rows).map(r => s"${t.name} $r")).sorted
    }
    try assertEquals(snapshot(2), snapshot(8))
    finally spark.conf.set("spark.sql.shuffle.partitions", "4")
  }
}
