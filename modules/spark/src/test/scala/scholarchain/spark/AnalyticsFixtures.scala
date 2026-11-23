package scholarchain.spark

import scala.jdk.CollectionConverters.*

import org.apache.spark.sql.types.{DataTypes, StructField, StructType}
import org.apache.spark.sql.{DataFrame, Row, SparkSession}

import scholarchain.core.ids.{Pairs, StableIds}
import scholarchain.core.model.{GraphEdgeType, TimeWindow}

/**
 * Hand-built window graphs for jobs 4 and 5 (work order S3). Researchers are `r1:orcid:` IDs whose
 * byte-wise order is their number, so `n(1) < n(2) < ...` and expected component IDs read off the
 * fixture.
 */
object AnalyticsFixtures {

  private def r[A](e: Either[String, A]): A =
    e.fold(m => throw new IllegalStateException(m), identity)

  /** An ORCID with a valid ISO 7064 11,2 check character for the base number `i`. */
  def orcid(i: Int): String = {
    val base = f"$i%015d"
    val total = base.foldLeft(0)((t, ch) => (t + (ch - '0')) * 2)
    val check = (12 - total % 11) % 11
    val d = base + (if (check == 10) "X" else check.toString)
    s"${d.substring(0, 4)}-${d.substring(4, 8)}-${d.substring(8, 12)}-${d.substring(12, 16)}"
  }

  /** Researcher number `i` (`r1:orcid:`). */
  def n(i: Int): String = r(StableIds.researcherFromOrcid(orcid(i)))

  val Policy: String = RunContext.PolicyVersion

  def win(s: Int, e: Int): TimeWindow = r(TimeWindow.of(s, e))
  val W1: TimeWindow = win(2016, 2020)
  val W2: TimeWindow = win(2021, 2026)

  /** The `ge1:` ID of the `COAUTHORED_WITH` edge of (a, b) in window `w` (canonical order). */
  def edgeId(w: TimeWindow, a: String, b: String): String = {
    val (x, y) = r(Pairs.canonical(a, b))
    val ce = r(StableIds.coauthorEdge(x, y, w.startYear, w.endYear, Policy))
    r(StableIds.graphEdge(GraphEdgeType.CoauthoredWith, x, y, Policy, Vector(ce)))
  }

  private val S = DataTypes.StringType

  /** Job 2's edge projection ([[CoauthorshipJob.EdgeStatsSchema]]) of (window, a, b) triples. */
  def edges(spark: SparkSession, es: Seq[(TimeWindow, String, String)]): DataFrame =
    spark.createDataFrame(
      es.map { (w, a, b) =>
        val (x, y) = r(Pairs.canonical(a, b))
        Row(w.label, x, y, 1L, edgeId(w, a, b))
      }.asJava,
      CoauthorshipJob.EdgeStatsSchema
    )

  /** (`windowLabel`, `researcherId`) vertices. */
  def vertices(spark: SparkSession, vs: Seq[(TimeWindow, String)]): DataFrame =
    spark.createDataFrame(
      vs.map((w, v) => Row(w.label, v)).asJava,
      StructType(
        Array(StructField("windowLabel", S, false), StructField("researcherId", S, false))
      )
    )

  /** A path n(from) - n(from + 1) - ... - n(to) in window `w`. */
  def path(w: TimeWindow, from: Int, to: Int): Seq[(TimeWindow, String, String)] =
    (from until to).map(i => (w, n(i), n(i + 1)))
}
