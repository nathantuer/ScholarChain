package scholarchain.spark

import org.apache.hadoop.conf.Configuration
import org.apache.spark.sql.functions.{col, count, expr, lit, max, min}

import scholarchain.core.ids.RunIds
import scholarchain.core.layout.GraphLayout

/**
 * Test-scope utility (work order S5 report, README :1336): prints, for one graph run, the Parquet
 * file count of every output folder, the per-window metric distributions (minimum, median, 90th
 * percentile, maximum; exact `percentile`) of P, C, T, A, M, W and coreness, the community size
 * distribution, and the path evidence and path-length rows. Reads real outputs, so it is a
 * `runMain` utility, not a test (`sparkAnalytics/Test/runMain scholarchain.spark.RunStats <root>
 * <run>`). Collects only aggregates and the bounded benchmark rows.
 */
object RunStats {

  def main(args: Array[String]): Unit = {
    val Array(root, run) = args
    val conf = new Configuration()
    val spark = SparkSessions.local("local[4]", "run-stats", 8, "file:///tmp/run-stats-cp")
    spark.sparkContext.setLogLevel("WARN")
    val label = RunIds.snapshotLabel(run).toOption.get
    val base = GraphLayout.markerBase(root).toOption.get
    val files = Files.listRecursive(base, conf).filter(_.split('/').contains(s"run=$label"))
    files
      .groupBy(p => p.split('/').takeWhile(_ != s"run=$label").mkString("/"))
      .toVector
      .sortBy(_._1)
      .foreach { (dir, fs) =>
        val parquet = fs.count(_.endsWith(".parquet"))
        val csv = fs.count(_.endsWith(".csv"))
        println(s"files $dir parquet=$parquet csv=$csv all=${fs.size}")
      }
    def dirOf(fam: String, tpe: String, w: String) =
      GraphLayout.dir(root, fam, tpe, w, run).toOption.get
    val windows = files
      .filter(_.startsWith("metrics/type=researcher-collaboration/"))
      .map(_.split('/')(2).stripPrefix("window="))
      .distinct
      .sorted
    windows.foreach { w =>
      val m = spark.read.parquet(dirOf("metrics", "researcher-collaboration", w))
      val cols = Vector(
        "publicationCount" -> "P",
        "distinctCoauthorCount" -> "C",
        "totalCoauthorOccurrences" -> "T",
        "averageCoauthorsPerPaper" -> "A",
        "maximumCoauthorsOnOnePaper" -> "M",
        "weightedDegree" -> "W",
        "coreness" -> "coreness",
        "ambiguousCoauthorLinks" -> "ambiguous"
      )
      cols.foreach { (c, n) =>
        val r = m
          .agg(
            min(col(c)).cast("double"),
            expr(s"percentile(cast($c as double), 0.5)"),
            expr(s"percentile(cast($c as double), 0.9)"),
            max(col(c)).cast("double"),
            expr(s"sum(cast($c as double))"),
            count(lit(1))
          )
          .head()
        println(
          s"metric $w $n min=${r.get(0)} median=${r.get(1)} p90=${r.get(2)} max=${r.get(3)} " +
            s"sum=${r.get(4)} rows=${r.get(5)}"
        )
      }
      val sizes = spark.read
        .parquet(dirOf("metrics", "communities", w))
        .groupBy("communityId", "communitySize")
        .count()
      val dist = sizes
        .groupBy("communitySize")
        .agg(count(lit(1)).as("n"))
        .orderBy("communitySize")
        .collect()
        .map(r => s"${r.getLong(0)}:${r.getLong(1)}")
        .mkString(" ")
      println(s"communities $w sizes(size:count) $dist")
      val pe = spark.read.parquet(dirOf("path-evidence", "path-evidence", w))
      pe.orderBy("sourceResearcherId", "targetResearcherId")
        .collect()
        .foreach(r =>
          println(
            s"path $w ${r.getAs[String]("sourceResearcherId")} ${r.getAs[String]("targetResearcherId")} " +
              s"${r.getAs[String]("status")} hops=${Option(r.getAs[Any]("hops")).getOrElse("-")}"
          )
        )
      spark.read
        .parquet(dirOf("metrics", "path-length", w))
        .orderBy(col("componentSize").desc, col("componentId"))
        .collect()
        .foreach(r =>
          println(
            s"pathLength $w ${r.getAs[String]("componentId")} size=${r.getAs[Long]("componentSize")} " +
              s"avg=${r.getAs[Any]("averagePathLength")} d90=${r.getAs[Any]("effectiveDiameter90")} " +
              s"truncated=${r.getAs[Boolean]("truncated")}"
          )
        )
    }
    spark.stop()
  }
}
