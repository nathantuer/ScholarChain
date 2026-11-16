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
  val MalformedYear = "MALFORMED_YEAR"
  val EmptyAuthor = "EMPTY_AUTHOR"
  val MissingTitle = "MISSING_TITLE"
  val UnnormalizableTitle = "UNNORMALIZABLE_TITLE"
  val SchemaFailure = "SCHEMA_FAILURE"
  val DuplicateKeyConflict = "DUPLICATE_KEY_CONFLICT"

  /**
   * One DBLP key whose retained records in two or more snapshots of one run would give different
   * mention teams (work ID, year or author count differ): every copy is rejected, so no work is
   * written without its team (review R1 MINOR-3, policy `dblp-snapshot-conflict-v1`).
   */
  val SnapshotConflict = "SNAPSHOT_CONFLICT"
  val RecordConflict = "RECORD_CONFLICT"

  /**
   * Job 2 (`source-normalize`): a JSON Lines line that is not valid JSON (for example truncated).
   */
  val MalformedJson = "MALFORMED_JSON"

  /** Job 2: a line that is valid JSON but not a JSON object. */
  val NotAnObject = "NOT_AN_OBJECT"

  /** Job 2 (OpenAlex): the work's own `doi` fails core's DOI rule (it would decide the work ID). */
  val MalformedDoi = "MALFORMED_DOI"

  /** Job 2: the author list (`authorships`, `author`) is not a list of objects. */
  val MalformedAuthors = "MALFORMED_AUTHORS"

  /** Job 2 (Crossref): `title` is present but not a list. */
  val MalformedTitle = "MALFORMED_TITLE"

  /** Job 2: the source's record type (`type`) is missing or not a token. */
  val MissingRecordType = "MISSING_RECORD_TYPE"

  /** `orcid-normalize` (HP1): `record:record/@path` names another iD than `common:path`. */
  val RecordPathMismatch = "RECORD_PATH_MISMATCH"

  /** `orcid-normalize` (HP1): no public given or family name, so no `PersonRecord.rawName`. */
  val NameNotPublic = "NAME_NOT_PUBLIC"

  /**
   * Every code. `MALFORMED_MDATE` and `INVALID_ORCID` were retired by the human's MINOR-4 decision
   * (review R1): those values no longer reject a record (see [[DiagnosticCodes]]).
   */
  val All: Vector[String] = Vector(
    UnclosedRecord,
    OversizeRecord,
    UndefinedEntity,
    XmlParseError,
    MissingKey,
    MalformedKey,
    UnsupportedRecordType,
    MalformedYear,
    EmptyAuthor,
    MissingTitle,
    UnnormalizableTitle,
    SchemaFailure,
    DuplicateKeyConflict,
    SnapshotConflict,
    RecordConflict,
    MalformedJson,
    NotAnObject,
    MalformedDoi,
    MalformedAuthors,
    MalformedTitle,
    MissingRecordType,
    RecordPathMismatch,
    NameNotPublic
  )
}

/**
 * Codes of `field-diagnostic-v1` (see [[FieldDiagnostic]]): a value of a **kept** record that was
 * left out of the curated records. Not a reject and not an `UnsupportedIdentifier`.
 */
object DiagnosticCodes {

  /** `@mdate` is not a valid `YYYY-MM-DD` calendar date; `sourceModified` is unset. */
  val MalformedMdate = "MALFORMED_MDATE"

  /** An `orcid` attribute with no text; the mention's `orcid` is null. */
  val BlankOrcid = "BLANK_ORCID"

  /** A source-work-attribute value core's validator refuses (for example an `ee` with a space). */
  val InvalidAttribute = "INVALID_ATTRIBUTE"

  /** A `url` element after the first. */
  val ExtraUrl = "EXTRA_URL"

  val All: Vector[String] = Vector(MalformedMdate, BlankOrcid, InvalidAttribute, ExtraUrl)
}

/**
 * The field diagnostic, format `field-diagnostic-v1` (owned by hadoop-engineer; a report, not a
 * curated record and not an input of Spark). One JSON object per line (`Json.canonicalLine`), gzip
 * part files under `{root}/reports/hadoop/run=run-<uuid>/field-diagnostics/` with `_SUCCESS`.
 *
 * @param format
 *   always `field-diagnostic-v1`
 * @param job
 *   the job that read the record (`dblp-extract`)
 * @param source
 *   `SourceType` wire value of the input (`DBLP`)
 * @param snapshot
 *   snapshot label of the input
 * @param runId
 *   the run
 * @param inputUri
 *   the file read
 * @param locator
 *   `byte-offset=<n>` of the record start
 * @param recordId
 *   the record's key (the record was kept, so it is the `sourceRecordId` of its work)
 * @param code
 *   a code of [[DiagnosticCodes]]
 * @param field
 *   the field, named like `UnsupportedIdentifier.fieldPath` (`mdate`, `author[0].orcid`, `ee[2]`);
 *   for job 2's not-preserved codes (`SUPPORTED_ID_NOT_PRESERVED`, `RELATED_WORK_ID_NOT_PRESERVED`)
 *   a field **pattern**, every `[<index>]` written `[]` (`referenced_works[]`,
 *   `relation.has-preprint[].id`), because one diagnostic covers every value of the pattern; for
 *   job 2's backstop code `UNROUTED_IDENTIFIER_FIELD` also a field pattern (segments in
 *   `path-segment-v1`), or `*` for the diagnostic that holds the values of every pattern beyond the
 *   per-record bound of 16 (review R7-NIT-6)
 * @param rawValue
 *   the value as read, at most 1000 characters; for job 2's not-preserved codes, every value of the
 *   pattern in the order read as one JSON array of strings (`["W1","W3"]`), so a value containing a
 *   space, comma or quote stays unambiguous (cut at 1000 characters like any value)
 * @param rawValueTruncated
 *   true when the value was longer
 * @param message
 *   a human-readable message (not a stable value), at most [[FieldDiagnostic.MaxMessageChars]]
 *   characters plus `...` when cut; it can name input-derived field patterns
 */
final case class FieldDiagnostic(
    format: String,
    job: String,
    source: String,
    snapshot: String,
    runId: String,
    inputUri: String,
    locator: String,
    recordId: String,
    code: String,
    field: String,
    rawValue: String,
    rawValueTruncated: Boolean,
    message: String
) derives ReadWriter

object FieldDiagnostic {
  val Format = "field-diagnostic-v1"
  val MaxValueChars = 1000

  /** Bound of `message` (review R7-NIT-6): messages can quote input-derived field patterns. */
  val MaxMessageChars = 1000

  /** `message` cut to [[MaxMessageChars]] characters, with `...` appended when it was cut. */
  def boundedMessage(s: String): String =
    if (s.length <= MaxMessageChars) s else s.take(MaxMessageChars) + "..."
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
 *   - `CONFLICT_RECORDS`: records rejected because another record with the same key differs (job 1:
 *     `DUPLICATE_KEY_CONFLICT` within a snapshot and `SNAPSHOT_CONFLICT` across snapshots; jobs 2
 *     and 3: `RECORD_CONFLICT`);
 *   - `OVERSIZE_BLOCK`: defined now for package D (blocking); always 0 in these jobs;
 *   - `OVERSIZE_AUTHOR_TEAM`: teams with more authors than the configured threshold (flagged and
 *     counted only; every pair is still emitted);
 *   - `EMITTED_PAIRS`: mention pair candidates written (job 4 `candidate-blocking`: pairs written
 *     inside blocks; `candidate-pair-features`: pair occurrences written; `match-candidates`:
 *     candidates written; review R9-MINOR-2, HADOOP.md job 5 "Counters"); `CONFLICT_RECORDS` in
 *     `candidate-member-join` counts profile conflicts (not rejected; their fields are left out);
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
  val SourceWorkAttributes = "SOURCE_WORK_ATTRIBUTES"
  val UnsupportedIdentifiers = "UNSUPPORTED_IDENTIFIERS"
  val FieldDiagnostics = "FIELD_DIAGNOSTICS"
  val Venues = "VENUES"
  val Institutions = "INSTITUTIONS"
  val Topics = "TOPICS"
  val AbstractRefs = "ABSTRACT_REFS"

  /** Work order HP2 (`source-rekey`): work-topic links and source mention attributes written. */
  val WorkTopics = "WORK_TOPICS"
  val SourceMentionAttributes = "SOURCE_MENTION_ATTRIBUTES"

  /**
   * Work order HP2 (README job 6 for every source): teams, oversize teams, authorships, expanded
   * pairs and written pairs per dataset source, `<SOURCE>:<name>` with SOURCE the `SourceType` wire
   * value and name one of [[TeamSourceNames]]. Only DBLP, OpenAlex and Crossref works reach the
   * team jobs, so at most 3 sources x 5 names = 15 counters (HP3 item 0, U3-NIT-1, as HADOOP.md).
   */
  val TeamSourceGroup = "ScholarChain.TeamsBySource"
  val SourceTeams = "MENTION_TEAMS"
  val SourceOversizeTeams = "OVERSIZE_AUTHOR_TEAM"
  val SourceAuthorships = "MENTION_AUTHORSHIPS"
  val SourcePairsExpanded = "PAIRS_EXPANDED_BEFORE_CONSOLIDATION"
  val SourcePairs = "MENTION_PAIR_CANDIDATES"
  val TeamSourceNames: Vector[String] =
    Vector(SourceTeams, SourceOversizeTeams, SourceAuthorships, SourcePairsExpanded, SourcePairs)

  /** The [[TeamSourceGroup]] counter of `name` for `source`. */
  def teamSource(source: scholarchain.core.model.SourceType, name: String): String =
    s"${source.wire}:$name"

  /** Job 2: input records per dataset source (`SourceType` wire value). */
  val SourceGroup = "ScholarChain.SourceRecords"

  /** Field diagnostics written, one counter per code of [[DiagnosticCodes]]. */
  val DiagnosticGroup = "ScholarChain.FieldDiagnostic"

  /**
   * Job 2: valid identifiers that no approved record field holds (review R4-MAJOR-1), one counter
   * per `<SOURCE>:<field pattern>` from a fixed list, anything else under `<SOURCE>:OTHER`
   * (`scholarchain.hadoop.source.NotPreservedCounters`), so the counter names stay bounded.
   */
  val IdNotPreservedGroup = "ScholarChain.IdNotPreserved"

  /**
   * Job 2: values of input members that no mapping rule read and that look like identifiers (the
   * generic backstop, work order C5), one counter per `<SOURCE>:<kind>` from a fixed set
   * (`scholarchain.hadoop.source.UnroutedIdentifiers.counterNames`), including `<SOURCE>:EXCLUDED`.
   */
  val UnroutedIdentifierGroup = "ScholarChain.UnroutedIdentifier"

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
 *   the job that rejected the record (any pipeline job, for example `dblp-extract`,
 *   `source-normalize`, `orcid-normalize`, `exact-identifiers`)
 * @param source
 *   `SourceType` wire value of the input (`DBLP`, `OPENALEX`, `CROSSREF`, `ORCID`, or
 *   `SCHOLARCHAIN` for derived inputs)
 * @param snapshot
 *   snapshot label of the input
 * @param runId
 *   the run that rejected it
 * @param inputUri
 *   the file read
 * @param locator
 *   where in the file: `byte-offset=<n>` (the XML jobs `dblp-extract` and `orcid-normalize`: byte
 *   position of the record's `<` in the decompressed input) or `line-offset=<n>` (every JSON Lines
 *   job: the `TextInputFormat` key, the byte position of the line start in the decompressed file),
 *   also for a reduce-side conflict (review R16 S5-NIT-1)
 * @param recordId
 *   the record's key when one was readable (raw, possibly malformed), else null
 * @param reasonCode
 *   a code of [[RejectReasons]]
 * @param reason
 *   a human-readable message (not masked; ORCID XML parse and name errors use fixed texts, R16
 *   S1-2)
 * @param excerpt
 *   at most [[RejectRecord.ExcerptChars]] characters from the start of the raw record; never
 *   abstract text under an abstract key (the DBLP bulk XML has none, derived inputs carry only
 *   abstract references, and job 2 strips abstract members at any depth or cuts an unparsable line
 *   first: `scholarchain.hadoop.source.JsonExcerpt`); for `orcid-normalize` the record with every
 *   name and other free text masked first (`OrcidNormalizer.maskedExcerpt`, human decision HP1-2;
 *   review R16 S5-NIT-1)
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
 * Map-output value of every job: a tag character then the payload. `K` + a located record line
 * ([[Values.located]]: input URI, line offset, canonical record line; jobs 2 and 3); `J` + an
 * [[Envelope]] in JSON (job 1 records and every map-side reject). Internal to one job (never a
 * stage boundary).
 */
object Values {
  val Env = 'J'
  val Located = 'K'
  def env(e: Envelope): Text = new Text(s"$Env${upickle.default.write(e)}")

  /**
   * `K` + input URI + tab + 20-digit line offset + tab + a canonical record line: a record line
   * that keeps where it was read, so a reduce-side reject names its real input (review R1 MINOR-2).
   * URIs contain no tab (they are percent-encoded). Sorting these values orders them by input URI,
   * then offset.
   */
  def located(uri: String, offset: Long, line: String): Text =
    new Text(s"$Located$uri\t${ShuffleKeys.offset(offset)}\t$line")

  /** A parsed [[located]] value. */
  final case class Loc(uri: String, offset: Long, line: String)

  def parseLocated(s: String): Loc = {
    require(s.nonEmpty && s.charAt(0) == Located, "not a located value")
    val t1 = s.indexOf('\t')
    val t2 = s.indexOf('\t', t1 + 1)
    Loc(s.substring(1, t1), s.substring(t1 + 1, t2).toLong, s.substring(t2 + 1))
  }
}

/**
 * The dataset source and snapshot of a file from the Hive-style `source=` and `snapshot=` segments
 * of its path (curated directories and job 1's working output both carry them), so rejects of jobs
 * 2 and 3 name the real input even when a line cannot be parsed (review R1 MINOR-2).
 */
object PathInfo {
  private def segment(uri: String, name: String): Option[String] =
    new java.net.URI(uri).getPath
      .split('/')
      .toVector
      .reverse
      .collectFirst { case s if s.startsWith(s"$name=") => s.stripPrefix(s"$name=") }

  /** `SourceType` wire value of the `source=` segment (empty when the path has none). */
  def source(uri: String): String =
    segment(uri, "source")
      .flatMap(scholarchain.core.model.SourceType.fromManifestKey)
      .map(_.wire)
      .getOrElse("")

  /** The `snapshot=` label (empty when the path has none). */
  def snapshot(uri: String): String = segment(uri, "snapshot").getOrElse("")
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
    excerptTruncated: Boolean,
    attributes: String = "",
    unsupported: Vector[String] = Vector.empty,
    diagnostics: Vector[String] = Vector.empty,
    teamSignature: String = "",
    /** Job 2 only: `<record type>\t<canonical line>` of each record re-keyed by `source-rekey`. */
    rekey: Vector[String] = Vector.empty,
    /** Job 2 only: valid identifiers left out, per counted field pattern (`NormalizedWork`). */
    notPreserved: Vector[(String, Long)] = Vector.empty,
    /** Job 2 only: backstop hits per counter kind (`NormalizedWork.unrouted`, C5). */
    unrouted: Vector[(String, Long)] = Vector.empty,
    /**
     * Jobs 1, 2 and `orcid-normalize` (work order HP1): the record's `ExactIdentifierOccurrence`
     * lines, written to the job's working `occurrences/` output for a retained copy (README job 3).
     */
    occurrences: Vector[String] = Vector.empty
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
