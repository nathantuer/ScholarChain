package scholarchain.spark

import scala.collection.mutable.ArrayBuffer

import org.apache.spark.scheduler.{SparkListener, SparkListenerStageCompleted}
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.execution.ExplainMode

/** Metrics of one completed Spark stage (`reports/stages.json`). */
final case class StageReport(
    stageId: Int,
    attempt: Int,
    name: String,
    numTasks: Int,
    durationMs: Option[Long],
    inputBytes: Long,
    inputRecords: Long,
    shuffleReadBytes: Long,
    shuffleReadRecords: Long,
    shuffleWriteBytes: Long,
    shuffleWriteRecords: Long,
    failureReason: Option[String]
)

/**
 * Records every completed stage of the run (work order S1 item 4). One entry per stage, so the
 * driver memory it holds is bounded by the number of stages of the run, not by data size.
 */
final class StageRecorder extends SparkListener {

  private val stages = ArrayBuffer.empty[StageReport]

  override def onStageCompleted(event: SparkListenerStageCompleted): Unit = {
    val i = event.stageInfo
    val m = i.taskMetrics
    val duration = for {
      s <- i.submissionTime
      c <- i.completionTime
    } yield c - s
    val r =
      if (m == null)
        StageReport(
          i.stageId,
          i.attemptNumber(),
          i.name,
          i.numTasks,
          duration,
          0,
          0,
          0,
          0,
          0,
          0,
          i.failureReason
        )
      else
        StageReport(
          stageId = i.stageId,
          attempt = i.attemptNumber(),
          name = i.name,
          numTasks = i.numTasks,
          durationMs = duration,
          inputBytes = m.inputMetrics.bytesRead,
          inputRecords = m.inputMetrics.recordsRead,
          shuffleReadBytes = m.shuffleReadMetrics.totalBytesRead,
          shuffleReadRecords = m.shuffleReadMetrics.recordsRead,
          shuffleWriteBytes = m.shuffleWriteMetrics.bytesWritten,
          shuffleWriteRecords = m.shuffleWriteMetrics.recordsWritten,
          failureReason = i.failureReason
        )
    synchronized(stages += r)
  }

  /** The stages recorded so far, sorted by stage ID and attempt. */
  def snapshot: Vector[StageReport] =
    synchronized(stages.toVector).sortBy(s => (s.stageId, s.attempt))
}

/** Rendering of the run reports (`reports/` under the graph run folder; SPARK.md, "Reports"). */
object RunReports {

  val Format: String = "spark-graph-reports-v1"

  def stagesJson(runId: String, stages: Vector[StageReport]): String = {
    val arr = ujson.Arr.from(stages.map { s =>
      ujson.Obj(
        "stageId" -> s.stageId,
        "attempt" -> s.attempt,
        "name" -> s.name,
        "numTasks" -> s.numTasks,
        "durationMs" -> s.durationMs.fold[ujson.Value](ujson.Null)(d => ujson.Num(d.toDouble)),
        "inputBytes" -> s.inputBytes.toDouble,
        "inputRecords" -> s.inputRecords.toDouble,
        "shuffleReadBytes" -> s.shuffleReadBytes.toDouble,
        "shuffleReadRecords" -> s.shuffleReadRecords.toDouble,
        "shuffleWriteBytes" -> s.shuffleWriteBytes.toDouble,
        "shuffleWriteRecords" -> s.shuffleWriteRecords.toDouble,
        "failureReason" -> s.failureReason.fold[ujson.Value](ujson.Null)(ujson.Str(_))
      )
    })
    ujson.write(ujson.Obj("format" -> Format, "runId" -> runId, "stages" -> arr), indent = 2) + "\n"
  }

  /** Counters as one JSON object with sorted keys. */
  def countersJson(runId: String, counters: Map[String, Long]): String = {
    val obj =
      ujson.Obj.from(counters.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.toDouble)))
    ujson.write(
      ujson.Obj("format" -> Format, "runId" -> runId, "counters" -> obj),
      indent = 2
    ) + "\n"
  }

  /** The formatted physical plan of a DataFrame (`explain("formatted")` captured as text). */
  def formattedPlan(df: DataFrame): String =
    df.queryExecution.explainString(ExplainMode.fromString("formatted"))
}

/**
 * One line of the unresolved-mentions report (SPARK.md §5.5; review R-S1 F5): a spark-owned
 * diagnostic format, not a core contract record. Written as canonical JSON lines
 * (`Json.canonicalLine`) in gzip files `part-NNNNN.jsonl.gz`, so the run marker carries a record
 * count for each file.
 */
final case class UnresolvedMentionLine(
    mentionId: String,
    researcherId: String,
    identityStatus: String,
    openDecisionIds: Vector[String],
    openOutcomes: Vector[String],
    runId: String,
    policyVersion: String
) derives upickle.default.ReadWriter

object UnresolvedMentionLine {

  /** Reads one row of `CanonicalGraphJob.UnresolvedSchema`. */
  def of(r: org.apache.spark.sql.Row): UnresolvedMentionLine = {
    def strings(name: String): Vector[String] =
      Option(r.getAs[scala.collection.Seq[String]](name)).map(_.toVector).getOrElse(Vector.empty)
    UnresolvedMentionLine(
      r.getAs[String]("mentionId"),
      r.getAs[String]("researcherId"),
      r.getAs[String]("identityStatus"),
      strings("openDecisionIds"),
      strings("openOutcomes"),
      r.getAs[String]("runId"),
      r.getAs[String]("policyVersion")
    )
  }

  /**
   * Writes the report under `dirUri`: hash partitioned by `mentionId` into `partitions` files,
   * sorted within each file, one canonical JSON line per row (rendered inside executors), gzip,
   * then each `part-NNNNN.gz` renamed to `part-NNNNN.jsonl.gz` (driver-side listing of this one
   * folder, bounded by `partitions`).
   */
  def write(
      rows: org.apache.spark.sql.DataFrame,
      partitions: Int,
      dirUri: String,
      conf: org.apache.hadoop.conf.Configuration
  ): Unit = {
    rows
      .repartition(partitions, org.apache.spark.sql.functions.col("mentionId"))
      .sortWithinPartitions("mentionId")
      .rdd
      .map(r => scholarchain.core.json.Json.canonicalLine(of(r)))
      .saveAsTextFile(dirUri, classOf[org.apache.hadoop.io.compress.GzipCodec])
    Files.renameSuffix(dirUri, ".gz", ".jsonl.gz", conf)
  }
}
