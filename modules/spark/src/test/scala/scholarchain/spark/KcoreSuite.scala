package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.{DataFrame, Row, SparkSession}

import scholarchain.core.model.TimeWindow

/**
 * Work order S4, job 8 (k-core): hand-checkable graphs with the expected coreness written out, and
 * a random 40-node graph checked against a single-machine peeling written here (a test oracle on
 * fixtures only).
 */
class KcoreSuite extends munit.FunSuite {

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
    tmp = JFiles.createTempDirectory("scholarchain-spark-s4-kcore-")
    spark = SparkSessions.local("local[2]", "scholarchain-s4-kcore", 4, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null) deleteRecursively(tmp)
  }

  private def rows(df: DataFrame): Vector[Row] = df.collectAsList().asScala.toVector

  private def run(
      es: Seq[(TimeWindow, String, String)],
      extra: Seq[(TimeWindow, String)] = Nil,
      windows: Vector[TimeWindow] = Vector(W1),
      maxIterations: Int = 100
  ): Either[String, KcoreOutput] = {
    val vs = vertices(spark, extra ++ es.flatMap((w, a, b) => Seq(w -> a, w -> b)))
    KcoreJob.run(spark, ctx, vs, edges(spark, es), windows, 2, maxIterations)
  }

  private def cores(
      es: Seq[(TimeWindow, String, String)],
      extra: Seq[(TimeWindow, String)] = Nil
  ) = {
    val out = run(es, extra).fold(m => fail(m), identity)
    val t = rows(out.tables.find(_.window == W1.label).get.rows)
    (t.map(r => r.getAs[String]("researcherId") -> r.getAs[Int]("coreness")).toMap, out)
  }

  test("a 4-clique with a pendant chain: clique members 3, chain members 1") {
    val es = Seq(
      (W1, n(1), n(2)),
      (W1, n(1), n(3)),
      (W1, n(1), n(4)),
      (W1, n(2), n(3)),
      (W1, n(2), n(4)),
      (W1, n(3), n(4)),
      (W1, n(4), n(5)),
      (W1, n(5), n(6))
    )
    val (c, out) = cores(es)
    assertEquals(c, Map(n(1) -> 3, n(2) -> 3, n(3) -> 3, n(4) -> 3, n(5) -> 1, n(6) -> 1))
    // Iteration 1: n(4) 4 -> 3, n(5) 2 -> 1; iteration 2 changes nothing.
    assertEquals(out.iterations, 2)
    assertEquals(out.counters("kcore.iterations"), 2L)
    assertEquals(out.counters("kcore.w2016-2020.maxCoreness"), 3L)
    assertEquals(out.counters("kcore.invalidRecords"), 0L)
    val r = rows(out.tables.head.rows).head
    assertEquals(r.getAs[String]("algorithm"), "kcore-hindex-v1")
  }

  test("a triangle plus a pendant: 2, 2, 2, 1") {
    val es = Seq((W1, n(1), n(2)), (W1, n(2), n(3)), (W1, n(1), n(3)), (W1, n(3), n(4)))
    assertEquals(cores(es)._1, Map(n(1) -> 2, n(2) -> 2, n(3) -> 2, n(4) -> 1))
  }

  test("a star: centre 1, leaves 1; an isolated researcher: 0") {
    val es = (2 to 6).map(i => (W1, n(1), n(i)))
    val (c, _) = cores(es, Seq(W1 -> n(9)))
    assertEquals(c, ((1 to 6).map(i => n(i) -> 1) :+ (n(9) -> 0)).toMap)
  }

  test("the iteration cap fails the run when reached without convergence") {
    val es = Seq((W1, n(1), n(2)), (W1, n(2), n(3)), (W1, n(1), n(3)), (W1, n(3), n(4)))
    val res = run(es, maxIterations = 1)
    assert(
      res.left.toOption.exists(
        _.startsWith("k-core did not converge within 1 iterations (kcore.max-iterations)")
      ),
      res.toString
    )
  }

  test(
    "R-S4 F3: an invalid coreness record is counted, not written, and an OUTPUT_RECORD_INVALID"
  ) {
    // x is a valid stable ID (a ge1: edge ID) but not a researcher ID: an isolated vertex.
    val x = edgeId(W1, n(8), n(9))
    val es = Seq((W1, n(1), n(2)), (W1, n(2), n(3)), (W1, n(1), n(3)))
    val out = run(es, extra = Seq(W1 -> x)).fold(m => fail(m), identity)
    assertEquals(out.counters("kcore.invalidRecords"), 1L)
    assertEquals(
      rows(out.tables.head.rows).map(_.getAs[String]("researcherId")).toSet,
      Set(n(1), n(2), n(3))
    )
    val vs = out.violations.collect().toVector
    assertEquals(vs.map(v => (v.code, v.entityIds)), Vector(("OUTPUT_RECORD_INVALID", Vector(x))))
    assert(vs.head.detail.startsWith("coreness of window w2016-2020 failed core validation"))
  }

  test("R-S4 F4: release unpersists the adjacency list, vertices and output frames") {
    val out = run(Seq((W1, n(1), n(2)), (W1, n(2), n(3)))).fold(m => fail(m), identity)
    out.tables.foreach(t => rows(t.rows))
    assertNotEquals(out.cached(0).storageLevel, org.apache.spark.storage.StorageLevel.NONE)
    out.release()
    out.cached.foreach(df =>
      assertEquals(df.storageLevel, org.apache.spark.storage.StorageLevel.NONE)
    )
  }

  /** Single-machine peeling (test oracle): repeatedly remove a vertex of minimum degree. */
  private def peel(vs: Set[String], es: Seq[(String, String)]): Map[String, Int] = {
    val adj =
      scala.collection.mutable.Map(vs.toSeq.map(_ -> scala.collection.mutable.Set.empty[String])*)
    es.foreach { (a, b) => adj(a) += b; adj(b) += a }
    val core = scala.collection.mutable.Map.empty[String, Int]
    var k = 0
    while (adj.nonEmpty) {
      val (v, nb) = adj.minBy((x, s) => (s.size, x))
      k = math.max(k, nb.size)
      core(v) = k
      nb.foreach(u => adj(u) -= v)
      adj.remove(v)
    }
    core.toMap
  }

  test("random 40-node graph (fixed seed): coreness equals single-machine peeling") {
    val rnd = new scala.util.Random(20261121L)
    val pairs = for {
      i <- 1 to 40
      j <- (i + 1) to 40
      if rnd.nextDouble() < 0.12
    } yield (n(i), n(j))
    val all = (1 to 40).map(n)
    val (c, _) = cores(pairs.map((a, b) => (W1, a, b)), all.map(W1 -> _))
    val expected = peel(all.toSet, pairs)
    assertEquals(c, expected)
    // The fixture is not trivial: several coreness values occur.
    assert(expected.values.toSet.size >= 3, expected.values.toVector.sorted.toString)
  }

  test("identical outputs with 2 and 8 partitions") {
    def snapshot(p: Int): Vector[String] = {
      spark.conf.set("spark.sql.shuffle.partitions", p.toString)
      val es = path(W1, 1, 8) ++ Seq((W1, n(1), n(3)), (W1, n(2), n(4)), (W2, n(1), n(2)))
      val out = run(es, windows = Vector(W1, W2)).fold(m => fail(m), identity)
      out.tables.flatMap(t => rows(t.rows).map(r => s"${t.name} $r")).sorted
    }
    try assertEquals(snapshot(2), snapshot(8))
    finally spark.conf.set("spark.sql.shuffle.partitions", "4")
  }
}
