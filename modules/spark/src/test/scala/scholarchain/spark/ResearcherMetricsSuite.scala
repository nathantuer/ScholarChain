package scholarchain.spark

import java.nio.file.{Files as JFiles, Path}

import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.types.{DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}

import scholarchain.core.model.*
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validation

/**
 * Work order S4, final `ResearcherMetricsV2` assembly: job 3's partial row completed with the
 * component, community, participation coefficient and coreness, validated by the core v2 validator;
 * a row without a component is counted and not written.
 */
class ResearcherMetricsSuite extends munit.FunSuite {

  import AnalyticsFixtures.*
  import GraphFixtures.{ErRun, GraphRunId, HadoopRun, WorkW2, deleteRecursively}

  override val munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(5, "min")

  private var tmp: Path = scala.compiletime.uninitialized
  private var spark: SparkSession = scala.compiletime.uninitialized

  private val ctx: RunContext =
    RunContext
      .of(GraphRunId, ErRun, HadoopRun)
      .fold(m => throw new IllegalStateException(m), identity)

  override def beforeAll(): Unit = {
    tmp = JFiles.createTempDirectory("scholarchain-spark-s4-metrics-")
    spark =
      SparkSessions.local("local[2]", "scholarchain-s4-metrics", 4, tmp.resolve("cp").toString)
    spark.sparkContext.setLogLevel("WARN")
  }

  override def afterAll(): Unit = {
    if (spark != null) spark.stop()
    if (tmp != null) deleteRecursively(tmp)
  }

  private def rows(df: DataFrame): Vector[Row] = df.collectAsList().asScala.toVector

  private val S = DataTypes.StringType

  private def frame(cols: Seq[(String, org.apache.spark.sql.types.DataType)], rs: Seq[Row]) =
    spark.createDataFrame(
      rs.asJava,
      StructType(cols.map((c, t) => StructField(c, t, false)).toArray)
    )

  /** Job 3's partial row of researcher `r`: one work of team size 3, two coauthors, W 2. */
  private def partialOf(r: String): Row =
    CollaborationMetricsJob.partialRow(
      CollaborationMetricsJob
        .build(
          ctx,
          W1,
          r,
          Vector(CollaborationMetricsJob.WorkTerm(WorkW2, 3, 0L, Vector.empty, Vector.empty)),
          2L,
          2L,
          0L,
          IdentityStatus.Singleton,
          "file:///graph/max-team/"
        )
        .metrics
    )

  test("final v2 record: component, community, participation coefficient and coreness") {
    val partial = spark.createDataFrame(
      Seq(partialOf(n(1)), partialOf(n(2))).asJava,
      CollaborationMetricsJob.PartialSchema
    )
    val key = Seq("windowLabel" -> S, "researcherId" -> S)
    // n(2) has no component row: the record fails validation and is only counted.
    val comps = frame(key :+ ("componentId" -> S), Seq(Row(W1.label, n(1), n(1))))
    val comms =
      frame(key :+ ("communityId" -> S), Seq(Row(W1.label, n(1), n(1)), Row(W1.label, n(2), n(1))))
    val bridges = frame(
      key :+ ("participation" -> DataTypes.DoubleType),
      Seq(Row(W1.label, n(1), 0.375), Row(W1.label, n(2), 0.0))
    )
    val cores = frame(
      key :+ ("coreness" -> DataTypes.IntegerType),
      Seq(Row(W1.label, n(1), 3), Row(W1.label, n(2), 3))
    )
    val out =
      ResearcherMetricsJob.run(spark, ctx, partial, comps, comms, bridges, cores, Vector(W1, W2))
    val t = rows(out.tables.find(_.window == W1.label).get.rows)
    assertEquals(t.size, 1)
    val r = t.head
    assertEquals(r.getAs[String]("researcherId"), n(1))
    assertEquals(r.getAs[Int]("schemaVersion"), 2)
    assertEquals(r.getAs[String]("componentId"), n(1))
    assertEquals(r.getAs[String]("communityId"), n(1))
    assertEquals(r.getAs[Double]("bridgeScore"), 0.375)
    assertEquals(r.getAs[String]("bridgeMeasure"), "PARTICIPATION_COEFFICIENT")
    assertEquals(r.getAs[Int]("coreness"), 3)
    assertEquals(r.getAs[String]("windowLabel"), "w2016-2020")
    assertEquals(r.getAs[Long]("publicationCount"), 1L)
    assertEquals(r.getAs[Long]("totalCoauthorOccurrences"), 2L)
    assertEquals(r.getAs[Double]("weightedDegree"), 2.0)
    assertEquals(r.getAs[scala.collection.Seq[String]]("maxTeamWorkIds").toVector, Vector(WorkW2))
    assertEquals(r.getAs[Row]("provenance").getAs[Int]("schemaVersion"), 2)
    assertEquals(r.getAs[String]("identityStatus"), "SINGLETON")
    assertEquals(out.counters("metrics.final.invalidRecords"), 1L)
    assertEquals(out.counters("metrics.final.w2016-2020.researchers"), 1L)
    assertEquals(out.counters("metrics.final.w2021-2026.researchers"), 0L)
    val vs = out.violations.collect().toVector
    assertEquals(vs.map(_.code), Vector("OUTPUT_RECORD_INVALID"))
    assertEquals(vs.head.entityIds, Vector(n(2)))
    assertEquals(Validation.errors(vs.head), Vector.empty)
  }
}
