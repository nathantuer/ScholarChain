package scholarchain.hadoop.jobs

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Counter, InputSplit, TaskInputOutputContext}
import scholarchain.core.json.Json
import scholarchain.hadoop.common.{Counters, Envelope, RejectRecord}
import upickle.default.ReadWriter

/** One input file of a run and its snapshot label. */
final case class InputFile(uri: String, snapshot: String) derives ReadWriter

/** Configuration keys passed from the driver to every task (read-only in tasks). */
object JobKeys {
  val RunId = "scholarchain.hadoop.run-id"
  val Inputs = "scholarchain.hadoop.input-files"
  val OversizeTeamThreshold = "scholarchain.hadoop.oversize-team-threshold"

  def setInputs(conf: Configuration, files: Vector[InputFile]): Unit =
    conf.set(Inputs, upickle.default.write(files))

  def inputs(conf: Configuration): Vector[InputFile] =
    Option(conf.get(Inputs)).map(upickle.default.read[Vector[InputFile]](_)).getOrElse(Vector.empty)

  def runId(conf: Configuration): String =
    Option(conf.get(RunId)).getOrElse(throw new IllegalStateException(s"$RunId is not set"))
}

/** Helpers shared by the mappers and reducers. Tasks keep no state shared with other tasks. */
object JobSupport {

  /** The qualified URI of the file of a split. */
  def fileUri(split: InputSplit, conf: Configuration): String = {
    val p = split.asInstanceOf[FileSplit].getPath
    qualified(p, conf)
  }

  /**
   * One canonical string per file: the qualified URI with an empty authority dropped, so
   * `file:///x` and `file:/x` compare equal.
   */
  def qualified(p: Path, conf: Configuration): String = {
    val u = p.getFileSystem(conf).makeQualified(p).toUri
    val authority = Option(u.getAuthority).filter(_.nonEmpty).orNull
    new java.net.URI(u.getScheme, authority, u.getPath, null, null).toString
  }

  def counter(ctx: TaskInputOutputContext[?, ?, ?, ?], group: String, name: String): Counter =
    ctx.getCounter(group, name)

  def inc(ctx: TaskInputOutputContext[?, ?, ?, ?], name: String, n: Long = 1L): Unit =
    if (n != 0) ctx.getCounter(Counters.Group, name).increment(n)

  /** Writes one reject line to the named output `rejects` and counts it. */
  def writeReject(
      ctx: TaskInputOutputContext[?, ?, ?, ?],
      mos: MultipleOutputs[NullWritable, Text],
      job: String,
      runId: String,
      e: Envelope,
      reasonCode: String,
      reason: String
  ): Unit = {
    val r = RejectRecord(
      format = RejectRecord.Format,
      job = job,
      source = e.source,
      snapshot = e.snapshot,
      runId = runId,
      inputUri = e.inputUri,
      locator = e.locator,
      recordId = e.recordId,
      reasonCode = reasonCode,
      reason = RejectRecord.boundedReason(reason),
      excerpt = e.excerpt,
      excerptTruncated = e.excerptTruncated
    )
    mos.write(Outputs.Rejects, NullWritable.get, new Text(Json.canonicalLine(r)), "rejects/part")
    inc(ctx, Counters.Rejected)
    ctx.getCounter(Counters.ReasonGroup, reasonCode).increment(1)
    if (reasonCode == scholarchain.hadoop.common.RejectReasons.MissingKey)
      inc(ctx, Counters.MissingKey)
    if (reasonCode == scholarchain.hadoop.common.RejectReasons.SchemaFailure)
      inc(ctx, Counters.SchemaFailure)
  }

  /** A reject envelope for an input line that could not be read as a record. */
  def lineReject(
      uri: String,
      offset: Long,
      line: String,
      source: String,
      snapshot: String,
      code: String,
      reason: String
  ): Envelope = {
    val (ex, cut) = RejectRecord.excerptOf(line)
    Envelope(
      ok = false,
      inputUri = uri,
      locator = s"line-offset=$offset",
      sortOffset = offset,
      source = source,
      snapshot = snapshot,
      recordId = None,
      digest = Envelope.sha256(line),
      line = "",
      reasonCode = code,
      reason = reason,
      excerpt = ex,
      excerptTruncated = cut
    )
  }
}

/** Named outputs (MultipleOutputs names: letters and digits only). */
object Outputs {
  val Works = "works"
  val Rejects = "rejects"
  val AuthorMentions = "authormentions"
  val Teams = "teams"
  val Oversize = "oversize"
  val TeamStats = "teamstats"
  val Authorships = "authorships"
  val Pairs = "pairs"
}
