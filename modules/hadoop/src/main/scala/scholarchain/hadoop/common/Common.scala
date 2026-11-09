package scholarchain.hadoop.common

import java.io.{DataInput, DataOutput, OutputStream}
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPOutputStream

import org.apache.hadoop.io.{NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat
import org.apache.hadoop.mapreduce.{Partitioner, RecordWriter, TaskAttemptContext}
import upickle.default.ReadWriter

/** Reject reason codes of `reject-v1` (see [[RejectRecord]]). */
object RejectReasons {
  val UnclosedRecord = "UNCLOSED_RECORD"
  val OversizeRecord = "OVERSIZE_RECORD"
  val UndefinedEntity = "UNDEFINED_ENTITY"
  val XmlParseError = "XML_PARSE_ERROR"
  val MissingKey = "MISSING_KEY"
  val MalformedKey = "MALFORMED_KEY"
  val UnsupportedRecordType = "UNSUPPORTED_RECORD_TYPE"
  val MalformedMdate = "MALFORMED_MDATE"
  val MalformedYear = "MALFORMED_YEAR"
  val EmptyAuthor = "EMPTY_AUTHOR"
  val InvalidOrcid = "INVALID_ORCID"
  val MissingTitle = "MISSING_TITLE"
  val UnnormalizableTitle = "UNNORMALIZABLE_TITLE"
  val SchemaFailure = "SCHEMA_FAILURE"
  val DuplicateKeyConflict = "DUPLICATE_KEY_CONFLICT"
  val RecordConflict = "RECORD_CONFLICT"

  val All: Vector[String] = Vector(
    UnclosedRecord,
    OversizeRecord,
    UndefinedEntity,
    XmlParseError,
    MissingKey,
    MalformedKey,
    UnsupportedRecordType,
    MalformedMdate,
    MalformedYear,
    EmptyAuthor,
    InvalidOrcid,
    MissingTitle,
    UnnormalizableTitle,
    SchemaFailure,
    DuplicateKeyConflict,
    RecordConflict
  )
}

/**
 * Hadoop counters of the ScholarChain jobs (README Phase 4 "Required operational behavior").
 *
 * Group [[Group]] holds the required counters, by these definitions (per job):
 *   - `INPUT_RECORDS`: records read by the mappers (scanned DBLP records; JSON lines of the
 *     previous job's output);
 *   - `ACCEPTED_RECORDS`: input records that produced output (job 1: work records written);
 *   - `REJECTED_RECORDS`: reject lines written; each reject line is also counted under its reason
 *     in [[ReasonGroup]];
 *   - `DUPLICATE_RECORDS`: identical extra copies merged into one record;
 *   - `CONFLICT_RECORDS`: records rejected because another record with the same key differs;
 *   - `OVERSIZE_BLOCK`: defined now for package D (blocking); always 0 in these jobs;
 *   - `OVERSIZE_AUTHOR_TEAM`: teams with more authors than the configured threshold (flagged and
 *     counted only; every pair is still emitted);
 *   - `EMITTED_PAIRS`: mention pair candidates written;
 *   - `MISSING_KEY`: rejects whose record had no key;
 *   - `SCHEMA_FAILURE`: rejects whose record failed core validation.
 *
 * So for job 1: `INPUT_RECORDS = ACCEPTED_RECORDS + REJECTED_RECORDS + DUPLICATE_RECORDS`.
 */
object Counters {
  val Group = "ScholarChain"
  val Input = "INPUT_RECORDS"
  val Accepted = "ACCEPTED_RECORDS"
  val Rejected = "REJECTED_RECORDS"
  val Duplicate = "DUPLICATE_RECORDS"
  val Conflict = "CONFLICT_RECORDS"
  val OversizeBlock = "OVERSIZE_BLOCK"
  val OversizeAuthorTeam = "OVERSIZE_AUTHOR_TEAM"
  val EmittedPairs = "EMITTED_PAIRS"
  val MissingKey = "MISSING_KEY"
  val SchemaFailure = "SCHEMA_FAILURE"

  /** Every counter of [[Group]], in documentation order. */
  val Required: Vector[String] = Vector(
    Input,
    Accepted,
    Rejected,
    Duplicate,
    Conflict,
    OversizeBlock,
    OversizeAuthorTeam,
    EmittedPairs,
    MissingKey,
    SchemaFailure
  )

  /** Reject reason group: one counter per reason code. */
  val ReasonGroup = "ScholarChain.RejectReason"

  /** Records written per output. */
  val OutputGroup = "ScholarChain.Output"
  val WorkRecords = "WORK_RECORDS"
  val AuthorMentions = "AUTHOR_MENTIONS"
  val MentionTeams = "MENTION_TEAMS"
  val MentionAuthorships = "MENTION_AUTHORSHIPS"
  val MentionPairCandidates = "MENTION_PAIR_CANDIDATES"
  val OversizeTeamReports = "OVERSIZE_TEAM_REPORT_LINES"
  val PairsExpanded = "PAIRS_EXPANDED_BEFORE_CONSOLIDATION"

  /** Scanned DBLP records per element name. */
  val RecordTypeGroup = "ScholarChain.DblpRecordType"

  /** `ee` link statistics. */
  val LinkGroup = "ScholarChain.Links"

  /** Team-size histogram buckets (teams written by job 6). */
  val TeamSizeGroup = "ScholarChain.TeamSize"

  def teamSizeBucket(n: Int): String =
    if (n <= 4) f"SIZE_$n%04d"
    else if (n < 10) "SIZE_0005_0009"
    else if (n < 50) "SIZE_0010_0049"
    else if (n < 100) "SIZE_0050_0099"
    else if (n < 1000) "SIZE_0100_0999"
    else "SIZE_1000_PLUS"
}

/**
 * The reject record, format `reject-v1` (owned by hadoop-engineer). One JSON object per line,
 * rendered with `Json.canonicalLine` (keys sorted, no whitespace), gzip part files
 * `part-r-NNNNN.jsonl.gz` under `{root}/rejects/{job}/run=run-<uuid>/` with `_SUCCESS` last.
 *
 * @param format
 *   always `reject-v1`
 * @param job
 *   the job that rejected the record (`dblp-extract`, `mention-teams`, `mention-pairs`)
 * @param source
 *   `SourceType` wire value of the input (`DBLP`, or `SCHOLARCHAIN` for derived inputs)
 * @param snapshot
 *   snapshot label of the input
 * @param runId
 *   the run that rejected it
 * @param inputUri
 *   the file read
 * @param locator
 *   where in the file: `byte-offset=<n>` (DBLP record start), `line-offset=<n>` (JSON line), or
 *   `key=<record key>` for a reduce-side conflict
 * @param recordId
 *   the record's key when one was readable (raw, possibly malformed), else null
 * @param reasonCode
 *   a code of [[RejectReasons]]
 * @param reason
 *   a human-readable message
 * @param excerpt
 *   at most [[RejectRecord.ExcerptChars]] characters from the start of the raw record; never
 *   abstract text (the DBLP bulk XML has none, and derived inputs carry only abstract references)
 * @param excerptTruncated
 *   true when the record was longer than the excerpt
 */
final case class RejectRecord(
    format: String,
    job: String,
    source: String,
    snapshot: String,
    runId: String,
    inputUri: String,
    locator: String,
    recordId: Option[String],
    reasonCode: String,
    reason: String,
    excerpt: String,
    excerptTruncated: Boolean
) derives ReadWriter

object RejectRecord {
  val Format = "reject-v1"
  val ExcerptChars = 240

  /** The bounded excerpt of a raw record and whether it was cut. */
  def excerptOf(raw: String): (String, Boolean) = {
    val cps = raw.codePointCount(0, raw.length)
    if (cps <= ExcerptChars) (raw, false)
    else (raw.substring(0, raw.offsetByCodePoints(0, ExcerptChars)), true)
  }

  /** Bounded reason text (messages can quote input). */
  def boundedReason(s: String): String = if (s.length <= 1000) s else s.take(1000) + "..."
}

/**
 * Map-output value of every job: a tag character then the payload. `L` + a canonical record line;
 * `J` + an [[Envelope]] in JSON. Internal to one job (never a stage boundary).
 */
object Values {
  val Line = 'L'
  val Env = 'J'
  def line(s: String): Text = new Text(s"$Line$s")
  def env(e: Envelope): Text = new Text(s"$Env${upickle.default.write(e)}")
}

/**
 * Map-output envelope (internal to one job): an accepted record (`ok`, `line` = its canonical JSON
 * line) or a reject (`reasonCode`, `reason`), with its locator and excerpt for reject records.
 */
final case class Envelope(
    ok: Boolean,
    inputUri: String,
    locator: String,
    sortOffset: Long,
    source: String,
    snapshot: String,
    recordId: Option[String],
    digest: String,
    line: String,
    reasonCode: String,
    reason: String,
    excerpt: String,
    excerptTruncated: Boolean
) derives ReadWriter

object Envelope {
  def parse(t: Text): Either[String, Envelope] = {
    val s = t.toString
    if (s.isEmpty || s.charAt(0) != Values.Env) Left("not an envelope")
    else
      try Right(upickle.default.read[Envelope](s.substring(1)))
      catch { case e: Exception => Left(e.getMessage) }
  }

  /** Deterministic order of the values of one reduce group. */
  val ordering: Ordering[Envelope] =
    Ordering.by[Envelope, (String, Long, String)](e => (e.inputUri, e.sortOffset, e.digest))

  def sha256(s: String): String = {
    val md = java.security.MessageDigest.getInstance("SHA-256")
    md.digest(s.getBytes(StandardCharsets.UTF_8)).map(b => f"${b & 0xff}%02x").mkString
  }
}

/**
 * Shuffle keys. Every map-output key is `<tag>\t<parts…>`, a `Text` sorted by Hadoop's raw byte
 * comparator, which is byte-wise UTF-8 order (CONTRACTS.md section 6.1 line order). The tag
 * separates record kinds that share one job; inside one tag the order is the order of the record
 * key, so each part file of one output is sorted by its record key.
 */
object ShuffleKeys {
  val Sep = "\t"
  def of(tag: String, parts: String*): Text = new Text((tag +: parts).mkString(Sep))
  def split(key: Text): Vector[String] = key.toString.split(Sep, -1).toVector

  /** Zero-padded offset so that numeric order equals byte order. */
  def offset(n: Long): String = f"$n%020d"
}

/**
 * The partition strategy of every ScholarChain job (explicit and documented, README Phase 4).
 *
 * `partition = (FNV-1a 32-bit hash of the UTF-8 bytes of the whole shuffle key) mod reduceTasks`,
 * as a non-negative integer. The hash is computed from the key bytes only, so it is the same in
 * every JVM, run and cluster (unlike `String.hashCode` on other types, or object identity). The
 * shuffle key determines the record key one-to-one inside a tag (for example `P\t<pairId>`), so one
 * record key never spans two part files. The reduce-task count comes from `HadoopConfig`
 * (`reduce-tasks`, overridden per job by `job-reduce-tasks.<job>`).
 */
object StablePartition {
  def of(bytes: Array[Byte], length: Int, partitions: Int): Int = {
    var h = 0x811c9dc5
    var i = 0
    while (i < length) {
      h ^= (bytes(i) & 0xff)
      h *= 0x01000193
      i += 1
    }
    ((h & 0x7fffffff) % partitions)
  }
}

/** Hadoop [[Partitioner]] applying [[StablePartition]] to the whole `Text` key. */
class StableKeyPartitioner extends Partitioner[Text, Text] {
  override def getPartition(key: Text, value: Text, numPartitions: Int): Int =
    StablePartition.of(key.getBytes, key.getLength, numPartitions)
}

/**
 * Output format of every curated and reject file: each value is one line (UTF-8, followed by
 * exactly one `\n`), gzip-compressed as one stream per file with `java.util.zip.GZIPOutputStream`
 * (header without file name or time, so equal content gives equal bytes; readable by Hadoop's
 * `GzipCodec` and Spark), in `<base>-r-NNNNN.jsonl.gz`. The key is ignored.
 */
class JsonLinesOutputFormat extends FileOutputFormat[NullWritable, Text] {
  override def getRecordWriter(ctx: TaskAttemptContext): RecordWriter[NullWritable, Text] = {
    val file = getDefaultWorkFile(ctx, ".jsonl.gz")
    val fs = file.getFileSystem(ctx.getConfiguration)
    val out: OutputStream = new GZIPOutputStream(fs.create(file, false), 64 * 1024)
    new RecordWriter[NullWritable, Text] {
      override def write(k: NullWritable, v: Text): Unit = {
        out.write(v.getBytes, 0, v.getLength)
        out.write('\n')
      }
      override def close(c: TaskAttemptContext): Unit = out.close()
    }
  }
}

/** Small helpers for `Writable` fields. */
object WritableIo {
  def writeString(out: DataOutput, s: String): Unit = { Text.writeString(out, s); () }
  def readString(in: DataInput): String = Text.readString(in)
}
