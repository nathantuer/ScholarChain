package scholarchain.spark

import org.apache.hadoop.conf.Configuration

import scholarchain.core.ids.RunIds
import scholarchain.core.layout.GraphLayout

/**
 * Test-scope utility (work order S5, real-data comparison): compares two graph runs by content.
 * Every Parquet table of both runs is read with Spark, each row rendered as JSON with the graph
 * root, the run ID and the run label replaced by placeholders, sorted, and compared; the same for
 * the Neptune CSV files and the load manifests (with `sha256` and `bytes` masked, since files that
 * embed the run ID differ in bytes). Prints one line per table and a summary. Not a test: it reads
 * real outputs (`sparkAnalytics/Test/runMain scholarchain.spark.CompareRuns <root1> <run1> <root2>
 * <run2>`). Collects rows to the driver: sample-sized data only.
 */
object CompareRuns {

  def main(args: Array[String]): Unit = {
    val Array(root1, run1, root2, run2) = args
    val conf = new Configuration()
    val spark = SparkSessions.local("local[4]", "compare-runs", 8, "file:///tmp/compare-runs-cp")
    spark.sparkContext.setLogLevel("WARN")
    def label(run: String) = RunIds.snapshotLabel(run).toOption.get
    def norm(s: String, root: String, run: String): String =
      s.replace(root.stripSuffix("/"), "<root>")
        .replace(run, "<run>")
        .replace(label(run), "<label>")
    def dirs(root: String, run: String): Vector[String] = {
      val base = GraphLayout.markerBase(root).toOption.get
      Files
        .listRecursive(base, conf)
        .filter(_.split('/').contains(s"run=${label(run)}"))
        .map(p =>
          p.split('/').dropRight(1).mkString("/").replace(s"run=${label(run)}", "run=<label>")
        )
        .distinct
    }
    val d1 = dirs(root1, run1)
    val d2 = dirs(root2, run2)
    var same = 0
    var differ = 0
    println(
      s"folders: run1 ${d1.size}, run2 ${d2.size}; only in run1: ${d1.diff(d2)}; only in run2: ${d2.diff(d1)}"
    )
    d1.intersect(d2).sorted.foreach { rel =>
      val b1 = GraphLayout.markerBase(root1).toOption.get + rel.replace(
        "run=<label>",
        s"run=${label(run1)}"
      ) + "/"
      val b2 = GraphLayout.markerBase(root2).toOption.get + rel.replace(
        "run=<label>",
        s"run=${label(run2)}"
      ) + "/"
      val files = Files.fileNames(b1, conf)
      val kind =
        if (files.exists(_.endsWith(".parquet"))) "parquet"
        else if (files.exists(_.endsWith(".csv"))) "csv"
        else if (files.exists(_.endsWith(".json"))) "json"
        else "other"
      def content(b: String, root: String, run: String): Vector[String] = kind match {
        case "parquet" =>
          // Bounded: sample-sized tables (test utility).
          spark.read.parquet(b).toJSON.collect().toVector.map(norm(_, root, run)).sorted
        case _ =>
          Files
            .fileNames(b, conf)
            .filter(p => !p.split('/').last.startsWith("_") && !p.endsWith(".crc"))
            .flatMap { p =>
              val text = norm(Files.readText(b + p, conf), root, run)
              val masked =
                if (p.endsWith("load-manifest.json"))
                  text
                    .replaceAll("\"sha256\":\"[0-9a-f]{64}\"", "\"sha256\":\"<sha>\"")
                    .replaceAll("\"bytes\":[0-9]+", "\"bytes\":<n>")
                    .replaceAll("part-[0-9]{5}-[0-9a-f-]{36}-c000", "part-<uuid>")
                else if (p.endsWith("run-manifest.json"))
                  text.replaceAll("\"arg.graph-run\":\"[^\"]*\"", "")
                else text
              Vector(s"${p.replaceAll("part-([0-9]{5})-[0-9a-f-]{36}-c000", "part-$1")}: " + masked)
            }
            .sorted
      }
      val c1 = content(b1, root1, run1)
      val c2 = content(b2, root2, run2)
      val eq = c1 == c2
      if (eq) same += 1 else differ += 1
      val detail =
        if (eq) ""
        else {
          val only1 = c1.diff(c2).take(2).map(_.take(300))
          val only2 = c2.diff(c1).take(2).map(_.take(300))
          s" run1-only=${c1.diff(c2).size} run2-only=${c2.diff(c1).size} e.g. $only1 vs $only2"
        }
      println(s"${if (eq) "SAME  " else "DIFFER"} $kind $rel rows=${c1.size}$detail")
    }
    println(s"summary: $same identical, $differ different")
    spark.stop()
  }
}
