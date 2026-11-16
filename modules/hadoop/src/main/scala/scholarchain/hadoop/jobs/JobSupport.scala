package scholarchain.hadoop.jobs

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.{NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Counter, InputSplit, TaskInputOutputContext}
import scholarchain.core.json.Json
import scholarchain.hadoop.common.{Counters, Envelope, PathInfo, RejectRecord, Values}
import upickle.default.ReadWriter

/** One input file of a run and its snapshot label. */
final case class InputFile(uri: String, snapshot: String) derives ReadWriter

/** Configuration keys passed from the driver to every task (read-only in tasks). */
object JobKeys {
  val RunId = "scholarchain.hadoop.run-id"
  val Inputs = "scholarchain.hadoop.input-files"
  val OversizeTeamThreshold = "scholarchain.hadoop.oversize-team-threshold"

  /**
   * Job 2: the qualified URIs (`JobSupport.qualified`) of the input files that hold job 1's source
   * work attributes, as listed by the driver (review R2-NIT-3). Every other input of job 2 is a
   * works file. The mapper compares its split's file with this list, never with path segments.
   */
  val AttributeInputs = "scholarchain.hadoop.attribute-input-files"

  /** Job 2: the dataset source (`SourceType` wire value) of each input URI, set by the driver. */
  val InputSources = "scholarchain.hadoop.input-sources"

  /** `source-rekey`: the record type of each input URI, set by the driver. */
  val RekeyInputs = "scholarchain.hadoop.rekey-input-types"

  def setInputSources(conf: Configuration, m: Map[String, String]): Unit =
    conf.set(InputSources, upickle.default.write(m))

  def inputSources(conf: Configuration): Map[String, String] =
    Option(conf.get(InputSources))
      .map(upickle.default.read[Map[String, String]](_))
      .getOrElse(Map.empty)

  def setRekeyInputs(conf: Configuration, m: Map[String, String]): Unit =
    conf.set(RekeyInputs, upickle.default.write(m))

  def rekeyInputs(conf: Configuration): Map[String, String] =
    Option(conf.get(RekeyInputs))
      .map(upickle.default.read[Map[String, String]](_))
      .getOrElse(Map.empty)

  def setInputs(conf: Configuration, files: Vector[InputFile]): Unit =
    conf.set(Inputs, upickle.default.write(files))

  def setAttributeInputs(conf: Configuration, uris: Vector[String]): Unit =
    conf.set(AttributeInputs, upickle.default.write(uris))

  def attributeInputs(conf: Configuration): Set[String] =
    Option(conf.get(AttributeInputs))
      .map(upickle.default.read[Vector[String]](_).toSet)
      .getOrElse(Set.empty)

  def inputs(conf: Configuration): Vector[InputFile] =
    Option(conf.get(Inputs)).map(upickle.default.read[Vector[InputFile]](_)).getOrElse(Vector.empty)

  def runId(conf: Configuration): String =
    Option(conf.get(RunId)).getOrElse(throw new IllegalStateException(s"$RunId is not set"))

  /**
   * The `oversize-team-threshold` the driver set (core `HadoopConfig`: at least 2). One reader,
   * with no default, for both jobs that apply `Teams.isOversize` (`mention-teams` and job 4's
   * coauthor contexts; work order HX4, review W3-NIT-3): an unset or smaller value fails the task's
   * setup.
   */
  def oversizeTeamThreshold(conf: Configuration): Int = {
    val v = conf.getInt(OversizeTeamThreshold, 0)
    if (v < 2)
      throw new IllegalStateException(s"$OversizeTeamThreshold is not set (or is below 2)")
    v
  }
}

/** Helpers shared by the mappers and reducers. Tasks keep no state shared with other tasks. */
object JobSupport {

  /**
   * A Hadoop `Path` of a URI string, parsed as a URI (review R3-NIT-1). `new Path(String)` would
   * escape the `%` of an already encoded URI a second time (`a%20b` becoming a directory literally
   * named `a%20b`), so every URI string the pipeline renders or receives is turned into a `Path`
   * here, never through `new Path(String)`. Glob characters (`* ? [ ] { }`) in an input path are
   * not supported: `FileInputFormat` expands them.
   */
  def path(uri: String): Path = new Path(new java.net.URI(uri))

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

  /** Base path, under a job's working output, of its occurrence lines (work order HP1). */
  def occurrencesBase(source: scholarchain.core.model.SourceType, snapshot: String): String =
    s"occurrences/source=${source.manifestKey}/snapshot=$snapshot"

  /** Output counter of the working occurrence lines (input of README job 3). */
  val OccurrenceLines = "IDENTIFIER_OCCURRENCE_LINES"

  /**
   * Writes the occurrence lines of a retained record (`e.occurrences`) to the working output
   * `occurrences/source=<k>/snapshot=<S>/` (README job 3 reads them) and counts them.
   */
  def writeOccurrences(
      ctx: TaskInputOutputContext[?, ?, ?, ?],
      mos: MultipleOutputs[NullWritable, Text],
      e: Envelope,
      source: scholarchain.core.model.SourceType,
      snapshot: String
  ): Unit =
    e.occurrences.foreach { o =>
      mos.write(
        Outputs.Occurrences,
        NullWritable.get,
        new Text(o),
        s"${occurrencesBase(source, snapshot)}/part"
      )
      ctx.getCounter(Counters.OutputGroup, OccurrenceLines).increment(1)
    }

  /** Counts non-canonical values (`NonCanonicalIds`) of one accepted record. */
  def countNonCanonical(
      ctx: TaskInputOutputContext[?, ?, ?, ?],
      source: scholarchain.core.model.SourceType,
      noncanonical: Vector[(String, String)]
  ): Unit =
    noncanonical.foreach { (ns, _) =>
      ctx
        .getCounter(
          scholarchain.hadoop.common.NonCanonicalIds.Group,
          scholarchain.hadoop.common.NonCanonicalIds.counterName(source, ns)
        )
        .increment(1)
    }

  /**
   * A reject envelope for an input line that could not be read as a record. `source` and `snapshot`
   * come from the input path (`PathInfo`), never a hard-coded value (review R1 MINOR-2).
   */
  def lineReject(
      uri: String,
      offset: Long,
      line: String,
      code: String,
      reason: String
  ): Envelope = {
    val (ex, cut) = RejectRecord.excerptOf(line)
    Envelope(
      ok = false,
      inputUri = uri,
      locator = s"line-offset=$offset",
      sortOffset = offset,
      source = PathInfo.source(uri),
      snapshot = PathInfo.snapshot(uri),
      recordId = None,
      digest = Envelope.sha256(line),
      line = "",
      reasonCode = code,
      reason = reason,
      excerpt = ex,
      excerptTruncated = cut
    )
  }

  /**
   * A reduce-side reject envelope for one record line of a conflicting key: the input URI and line
   * offset where the line was read, and the source and snapshot of that input (review R1 MINOR-2).
   */
  def conflictReject(loc: Values.Loc, key: String): Envelope = {
    val (ex, cut) = RejectRecord.excerptOf(loc.line)
    Envelope(
      ok = false,
      inputUri = loc.uri,
      locator = s"line-offset=${loc.offset}",
      sortOffset = loc.offset,
      source = PathInfo.source(loc.uri),
      snapshot = PathInfo.snapshot(loc.uri),
      recordId = Some(key),
      digest = Envelope.sha256(loc.line),
      line = "",
      reasonCode = "",
      reason = "",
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
  val Attributes = "attributes"
  val Unsupported = "unsupported"
  val Diagnostics = "diagnostics"

  /** Job 2's working output of records that `source-rekey` sorts by their own record key. */
  val Rekey = "rekey"

  /** README job 4 (`candidate-blocking`): blocks (working output) and the two block reports. */
  val Blocks = "blocks"
  val OversizeBlocks = "oversizeblocks"
  val LargestBlocks = "largestblocks"

  /** Work order HP3: the hand-over to `candidate-refine` and its report. */
  val OversizeMembers = "oversizemembers"
  val TokenSizes = "tokensizes"
  val RefinedBlocks = "refinedblocks"

  /** README job 5: joined members and pair occurrences (working output), match candidates. */
  val Members = "members"
  val PairOccurrences = "pairoccurrences"
  val MatchCandidates = "matchcandidates"

  /** Work order HP1: working occurrence lines (jobs 1, 2, `orcid-normalize`), input of job 3. */
  val Occurrences = "occurrences"

  /** `orcid-normalize`: person records. */
  val Persons = "persons"

  /** README job 3 (`exact-identifiers`): occurrences and the two group reports. */
  val ExactIds = "exactids"
  val LargestIdGroups = "largestidgroups"
  val IdConflicts = "idconflicts"
}
