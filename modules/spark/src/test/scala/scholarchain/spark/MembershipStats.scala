package scholarchain.spark

import org.apache.spark.sql.functions.{col, count, lit, sum, when}

import scholarchain.core.ids.RunIds

/**
 * Evidence tool (test scope, not a test; work order S6 real-data runs): reads a published graph
 * run's `metrics/type=temporal-membership/` tables with Spark and prints the row counts per window
 * pair and measure, the absent-researcher counts, and the Jaccard overlap distribution (min,
 * median, p90, max; exact, nearest-rank over the non-null overlaps). The overlaps are collected to
 * the driver: a local evidence tool over a sample-sized table, never production code.
 *
 * Usage: `sparkAnalytics/Test/runMain scholarchain.spark.MembershipStats <graph root> <graph run>`
 */
object MembershipStats {

  def main(args: Array[String]): Unit = {
    val Array(root, run) = args
    val label = RunIds.snapshotLabel(run).fold(m => throw new IllegalArgumentException(m), identity)
    // The checkpoint folder is never used (no checkpoint); it stays out of the graph root.
    val cp = java.nio.file.Files.createTempDirectory("membership-stats-cp").toUri.toString
    val spark = SparkSessions.local("local[2]", "membership-stats", 4, cp)
    try {
      val df = spark.read
        .option("basePath", s"$root/graph/metrics/type=temporal-membership/")
        .parquet(s"$root/graph/metrics/type=temporal-membership/")
        .filter(col("run") === label) // snapshotLabel is already `run-<uuid>`
      println(s"rows total ${df.count()}")
      df.groupBy("fromWindow", "toWindow", "measure")
        .agg(count(lit(1)).as("rows"))
        .orderBy("fromWindow", "measure")
        .collect()
        .foreach(r =>
          println(s"rows ${r.getString(0)}>${r.getString(1)} ${r.getString(2)} ${r.getLong(3)}")
        )
      val j = df.filter(col("measure") === "COMMUNITY_MEMBERSHIP_JACCARD")
      j.groupBy("fromWindow", "toWindow")
        .agg(
          sum(when(col("fromValue").isNull, 1L).otherwise(0L)).as("absentFrom"),
          sum(when(col("toValue").isNull, 1L).otherwise(0L)).as("absentTo"),
          sum(when(col("overlap").isNotNull, 1L).otherwise(0L)).as("withOverlap")
        )
        .orderBy("fromWindow")
        .collect()
        .foreach(r =>
          println(
            s"absent ${r.getString(0)}>${r.getString(1)} absentFromWindow=${r.getLong(2)} " +
              s"absentToWindow=${r.getLong(3)} withOverlap=${r.getLong(4)}"
          )
        )
      def dist(name: String, xs: Vector[Double]): Unit =
        if (xs.isEmpty) println(s"jaccard $name none")
        else {
          val s = xs.sorted
          def rank(p: Double) = s(math.max(0, math.ceil(p * s.size).toInt - 1))
          println(
            f"jaccard $name n=${s.size} min=${s.head}%.4f median=${rank(0.5)}%.4f " +
              f"p90=${rank(0.9)}%.4f max=${s.last}%.4f ones=${s.count(_ == 1.0)}"
          )
        }
      val overlaps = j
        .filter(col("overlap").isNotNull)
        .select("fromWindow", "toWindow", "overlap")
        .collect()
        .toVector
        .map(r => (s"${r.getString(0)}>${r.getString(1)}", r.getDouble(2)))
      dist("all", overlaps.map(_._2))
      overlaps.groupBy(_._1).toVector.sortBy(_._1).foreach((k, v) => dist(k, v.map(_._2)))
    } finally spark.stop()
  }
}
