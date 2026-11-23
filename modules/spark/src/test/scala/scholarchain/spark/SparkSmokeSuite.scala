package scholarchain.spark

import java.nio.file.{Files, Path}
import java.util.Comparator

import scala.concurrent.duration.*
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.api.java.UDF1
import org.apache.spark.sql.types.{DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession, functions}

import scholarchain.core.ids.Pairs

/**
 * Work order S0: Scala 3 with Spark 4.1.3 (pinned by D1) compatibility smoke test. DataFrame-native
 * Spark from Scala 3 with Spark Provided on Java 17. No `spark.implicits._` and no typed
 * `Dataset[T]` of Scala 3 case classes anywhere.
 *
 * Fixture graph: 5 undirected edges in two components, {r-a, r-b, r-c, r-d} (a path) and {r-e, r-f,
 * r-g} (a path). Some rows are stored in non-canonical order on purpose. A sixth node, r-h, has no
 * edges and appears only in the node table.
 */
class SparkSmokeSuite extends munit.FunSuite {

  // Every field nullable: Parquet writes all columns as nullable, so test (f) can compare the
  // read-back schema to this one exactly.
  private val edgeSchema = StructType(
    Array(
      StructField("researcherA", DataTypes.StringType, nullable = true),
      StructField("researcherB", DataTypes.StringType, nullable = true),
      StructField("year", DataTypes.IntegerType, nullable = true)
    )
  )

  private val edgeRows: Seq[Row] = Seq(
    Row("r-b", "r-a", 2020),
    Row("r-b", "r-c", 2021),
    Row("r-d", "r-c", 2021),
    Row("r-e", "r-f", 2019),
    Row("r-g", "r-f", 2022)
  )

  private val nodeIds = Seq("r-a", "r-b", "r-c", "r-d", "r-e", "r-f", "r-g", "r-h")

  private var tmpRoot: Path = scala.compiletime.uninitialized
  private var spark: SparkSession = scala.compiletime.uninitialized

  override def beforeAll(): Unit = {
    tmpRoot = Files.createTempDirectory("scholarchain-spark-s0-")
    spark = SparkSessions.local(
      master = "local[2]",
      appName = "scholarchain-spark-smoke",
      shufflePartitions = 4,
      checkpointDir = tmpRoot.resolve("checkpoint-default").toString
    )
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmpRoot != null) deleteRecursively(tmpRoot)
  }

  private def deleteRecursively(p: Path): Unit =
    if (Files.exists(p)) {
      val stream = Files.walk(p)
      try stream.sorted(Comparator.reverseOrder[Path]()).forEach(f => Files.delete(f))
      finally stream.close()
    }

  private def edges(): DataFrame = spark.createDataFrame(edgeRows.asJava, edgeSchema)

  private def edgeTuples(df: DataFrame): Seq[(String, String, Int)] =
    df.collect().toSeq.map(r => (r.getString(0), r.getString(1), r.getInt(2))).sorted

  private val expectedEdges: Seq[(String, String, Int)] = Seq(
    ("r-b", "r-a", 2020),
    ("r-b", "r-c", 2021),
    ("r-d", "r-c", 2021),
    ("r-e", "r-f", 2019),
    ("r-g", "r-f", 2022)
  ).sorted

  test("(0) the factory applies the fixed settings and the shuffle partition count") {
    val conf = spark.conf
    assertEquals(conf.get("spark.sql.shuffle.partitions"), "4")
    assertEquals(conf.get("spark.sql.session.timeZone"), "UTC")
    assertEquals(spark.sparkContext.getConf.get("spark.ui.enabled"), "false")
    assertEquals(spark.sparkContext.master, "local[2]")
    assertEquals(spark.sparkContext.uiWebUrl, None)
    assert(spark.sparkContext.getCheckpointDir.exists(_.contains("checkpoint-default")))
  }

  test("(a) explicit schema: a 5-edge DataFrame from Rows and a StructType") {
    val df = edges()
    assertEquals(df.schema, edgeSchema)
    assertEquals(df.count(), 5L)
    assertEquals(edgeTuples(df), expectedEdges)
  }

  test("(b) shuffle and join: degree per researcher joined back to the node table") {
    val e = edges()
    val endpoints = e
      .select(functions.col("researcherA").as("id"))
      .union(e.select(functions.col("researcherB").as("id")))
    val degrees = endpoints.groupBy("id").count().withColumnRenamed("count", "degree")
    val nodes = spark.createDataFrame(
      nodeIds.map(id => Row(id)).asJava,
      StructType(Array(StructField("id", DataTypes.StringType, nullable = false)))
    )
    val joined = nodes
      .join(degrees, Seq("id"), "left")
      .select(
        functions.col("id"),
        functions.coalesce(functions.col("degree"), functions.lit(0L)).as("degree")
      )
    val got = joined.collect().toSeq.map(r => (r.getString(0), r.getLong(1))).sorted
    assertEquals(
      got,
      Seq(
        ("r-a", 1L),
        ("r-b", 2L),
        ("r-c", 2L),
        ("r-d", 1L),
        ("r-e", 1L),
        ("r-f", 2L),
        ("r-g", 1L),
        ("r-h", 0L)
      )
    )
  }

  test("(c) closure and core classes: a Scala 3 lambda calls core Pairs.canonical on executors") {
    val canon = edges().rdd
      .mapPartitions(rows => rows.map(r => Pairs.canonical(r.getString(0), r.getString(1))))
      .collect()
      .toSeq
    assertEquals(
      canon.sortBy(_.toString),
      Seq(
        Right(("r-a", "r-b")),
        Right(("r-b", "r-c")),
        Right(("r-c", "r-d")),
        Right(("r-e", "r-f")),
        Right(("r-f", "r-g"))
      ).sortBy(_.toString)
    )
    // A self-pair is rejected on the executor too.
    val self = spark.sparkContext
      .parallelize(Seq(("r-x", "r-x")), 1)
      .map((a, b) => Pairs.canonical(a, b))
      .collect()
      .toSeq
    assertEquals(self, Seq(Left("self-pair is not allowed: 'r-x'")))
  }

  test("(d) Java-API UDF: functions.udf(UDF1, DataTypes.StringType)") {
    val pairKey: UDF1[String, String] = s => s"key:${s.toUpperCase(java.util.Locale.ROOT)}"
    val keyUdf = functions.udf(pairKey, DataTypes.StringType)
    val got = edges()
      .select(keyUdf(functions.col("researcherA")).as("k"))
      .collect()
      .toSeq
      .map(_.getString(0))
      .sorted
    assertEquals(got, Seq("key:R-B", "key:R-B", "key:R-D", "key:R-E", "key:R-G"))
  }

  test("(e) checkpoint: df.checkpoint() into a temporary directory equals the input") {
    val dir = tmpRoot.resolve("checkpoint-e")
    spark.sparkContext.setCheckpointDir(dir.toString)
    val input = edges()
    val cp = input.checkpoint()
    assertEquals(cp.schema, input.schema)
    assertEquals(edgeTuples(cp), edgeTuples(input))
    assertEquals(edgeTuples(cp), expectedEdges)
    val written = Files.walk(dir)
    try assert(written.iterator().asScala.exists(p => p.getFileName.toString.startsWith("rdd-")))
    finally written.close()
  }

  test("(f) Parquet: partitioned write and read-back keep rows and schema") {
    val out = tmpRoot.resolve("parquet-edges")
    val input = edges()
    input.write.partitionBy("year").parquet(out.toString)
    val back = spark.read.parquet(out.toString)
    assertEquals(back.schema, edgeSchema)
    assertEquals(edgeTuples(back), expectedEdges)
    for (y <- Seq(2019, 2020, 2021, 2022))
      assert(Files.isDirectory(out.resolve(s"year=$y")), s"missing partition folder year=$y")
    val folders = Files.list(out)
    try
      assertEquals(
        folders.iterator().asScala.filter(p => Files.isDirectory(p)).size,
        4
      )
    finally folders.close()
  }

  test("(g) iterative loop: 3 rounds of smallest-label propagation with checkpoints") {
    spark.sparkContext.setCheckpointDir(tmpRoot.resolve("checkpoint-g").toString)
    val e = edges()
    val adj = e
      .select(functions.col("researcherA").as("src"), functions.col("researcherB").as("dst"))
      .union(
        e.select(functions.col("researcherB").as("src"), functions.col("researcherA").as("dst"))
      )
    var labels: DataFrame =
      adj.select(functions.col("src").as("id")).distinct().withColumn("label", functions.col("id"))
    for (_ <- 1 to 3) {
      val fromNeighbours = adj
        .join(labels, adj("dst") === labels("id"))
        .select(adj("src").as("id"), labels("label"))
      labels = fromNeighbours
        .union(labels.select("id", "label"))
        .groupBy("id")
        .agg(functions.min("label").as("label"))
        .checkpoint()
    }
    val got = labels.collect().toSeq.map(r => (r.getString(0), r.getString(1))).sorted
    assertEquals(
      got,
      Seq(
        ("r-a", "r-a"),
        ("r-b", "r-a"),
        ("r-c", "r-a"),
        ("r-d", "r-a"),
        ("r-e", "r-e"),
        ("r-f", "r-e"),
        ("r-g", "r-e")
      )
    )
    assertEquals(got.map(_._2).distinct.size, 2)
  }

  // Last test: it stops the suite session, because one JVM holds one active SparkContext.
  //
  // IGNORED (work order S0 item 2(h)): local-cluster cannot start executors in this environment.
  // Observed on the one permitted attempt in S0 (under the Spark pin of that time, before D1 re-pinned
  // Spark to 4.1.3; not re-attempted since), Java 17.0.17, macOS, no SPARK_HOME, with
  // spark.testing=true and spark.test.home set to an empty temporary directory): the in-process
  // Master and Workers start, but every executor launch fails in the Spark launcher with
  //   ERROR ExecutorRunner: Error running executor
  //   java.lang.IllegalStateException: Cannot find any build directories.
  //     at org.apache.spark.launcher.AbstractCommandBuilder.getScalaVersion(...:325)
  //     at org.apache.spark.launcher.AbstractCommandBuilder.buildClassPath(...:153)
  //     at org.apache.spark.launcher.WorkerCommandBuilder.buildCommand(WorkerCommandBuilder.scala:39)
  // followed by "Master: Application ... failed 10 times; removing it" and, in this test,
  //   java.lang.NullPointerException: Cannot invoke
  //   "org.apache.spark.scheduler.DAGScheduler.activeQueryToJobs()" because the return value of
  //   "org.apache.spark.SparkContext.dagScheduler()" is null
  // Executor JVMs are built from a Spark distribution (SPARK_HOME/jars) or a Spark source build
  // (launcher/target/scala-2.13); a dependency-only classpath has neither. Multi-process execution
  // is therefore left to the EMR sample run.
  test("(h) local-cluster[2,1,1024]: start a 2-worker cluster and run one job".ignore) {
    spark.stop()
    val sparkHome = Files.createDirectories(tmpRoot.resolve("spark-home"))
    // Workers read spark.test.home only when spark.testing is set (Spark's Worker).
    System.setProperty("spark.testing", "true")
    System.setProperty("spark.test.home", sparkHome.toString)
    given ExecutionContext = ExecutionContext.global
    val attempt = Future {
      val s = SparkSessions.local(
        master = "local-cluster[2,1,1024]",
        appName = "scholarchain-spark-smoke-cluster",
        shufflePartitions = 4,
        checkpointDir = tmpRoot.resolve("checkpoint-h").toString,
        extraConf = Map(
          "spark.executor.extraClassPath" -> System.getProperty("java.class.path"),
          "spark.executor.memory" -> "512m"
        )
      )
      try {
        val n = s.createDataFrame(edgeRows.asJava, edgeSchema).repartition(2).count()
        val execs = s.sparkContext.getExecutorMemoryStatus.size
        (n, execs)
      } finally s.stop()
    }
    try {
      val (n, execs) = Await.result(attempt, 180.seconds)
      assertEquals(n, 5L)
      assert(execs >= 2, s"expected executors to register, got $execs block managers")
    } finally {
      System.clearProperty("spark.testing")
      System.clearProperty("spark.test.home")
    }
  }
}
