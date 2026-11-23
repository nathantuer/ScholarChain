package scholarchain.storage.load

import java.time.Instant
import scala.util.Try

import scholarchain.core.ids.{IdEncoding, RunIds}
import scholarchain.core.json.Json
import scholarchain.core.model.LoadTarget
import scholarchain.storage.layout.StorageLayout
import upickle.default.{ReadWriter, readwriter}

private[storage] object WireCodec {
  def apply[E](typeName: String, values: Seq[E], wire: E => String): ReadWriter[E] = {
    val byWire = values.map(v => wire(v) -> v).toMap
    readwriter[String].bimap[E](
      wire,
      s =>
        byWire.getOrElse(
          s,
          throw new IllegalArgumentException(
            s"unknown $typeName value '$s' (allowed: ${values.map(wire).mkString(", ")})"
          )
        )
    )
  }
}

/** Reason and issue codes are upper snake case (`FILTERABLE_METADATA_TOO_LARGE`). */
private[storage] object Codes {
  private val Pattern = "^[A-Z][A-Z0-9_]*$".r
  def isCode(s: String): Boolean = Pattern.matches(s)
}

/**
 * One rejected input record (STORAGE.md sections 3.7, 5.3): one canonical JSON line in
 * `rejected-records.jsonl`. Never silently dropped: every record that a loader does not write is
 * reported here with its reason code and its provenance (source file and hash, graph run, load
 * run).
 *
 * @param index
 *   the vector index (S3 Vectors only), else `null`.
 * @param recordId
 *   the record's own stable ID as read (not validated: an invalid ID is itself a reason).
 * @param sourcePath
 *   the source `LoadFile.path` as written (`s3a://` kept).
 */
final case class RejectedRecord(
    target: LoadTarget,
    index: Option[String],
    recordId: String,
    reason: String,
    detail: String,
    sourcePath: String,
    sourceSha256: String,
    graphRunId: String,
    loadRunId: String
) derives ReadWriter

object RejectedRecord {

  /** Why `r` is malformed (empty when valid). */
  def errors(r: RejectedRecord): Vector[String] =
    Vector(
      Option.when(r.index.isDefined && r.target != LoadTarget.S3Vectors)(
        "index is set only for S3_VECTORS"
      ),
      Option.when(r.recordId.isEmpty)("recordId is empty"),
      Option.when(!Codes.isCode(r.reason))(s"reason '${r.reason}' is not an upper snake code"),
      Option.when(r.sourcePath.isEmpty)("sourcePath is empty"),
      Option.when(!IdEncoding.isSha256Hex(r.sourceSha256))("sourceSha256 is not 64 lowercase hex"),
      Option.when(!RunIds.isValid(r.graphRunId))(s"graphRunId '${r.graphRunId}' is not a run ID"),
      Option.when(!RunIds.isValid(r.loadRunId))(s"loadRunId '${r.loadRunId}' is not a run ID")
    ).flatten

  /** The JSON Lines form (no line terminator; the writer appends one `\n`). */
  def toLine(r: RejectedRecord): String = Json.canonicalLine(r)

  /** Parses one line and validates it. */
  def parseLine(line: String): Either[Vector[String], RejectedRecord] =
    Json.parse[RejectedRecord](line).left.map(Vector(_)).flatMap { r =>
      val e = errors(r)
      if (e.isEmpty) Right(r) else Left(e)
    }
}

/** Final state of one load invocation for one target. */
enum LoadOutcome(val wire: String) {
  case Succeeded extends LoadOutcome("SUCCEEDED")
  case Failed extends LoadOutcome("FAILED")
}

object LoadOutcome {
  given ReadWriter[LoadOutcome] = WireCodec("LoadOutcome", values.toSeq, _.wire)
}

enum IssueSeverity(val wire: String) {
  case Warning extends IssueSeverity("WARNING")
  case Error extends IssueSeverity("ERROR")
}

object IssueSeverity {
  given ReadWriter[IssueSeverity] = WireCodec("IssueSeverity", values.toSeq, _.wire)
}

/** A reported warning or error (for example `TOTAL_RECORDS_MISMATCH`, `ELEMENT_COUNT_MISMATCH`). */
final case class ReportIssue(severity: IssueSeverity, code: String, detail: String)
    derives ReadWriter

/**
 * The report of one load invocation for one target (STORAGE.md sections 1, 2.2): written as
 * canonical JSON (`Json.canonical`) to `load-report.json` in the invocation's report folder.
 *
 * @param counters
 *   every counter by name (for example `created`, `unchanged`, `conflict`, `ambiguousRetries`).
 * @param rejectedRecords
 *   lines written to `rejected-records.jsonl`.
 * @param parameters
 *   every setting that changes output (section 2.3).
 * @param provenanceIds
 *   the `ds1:` IDs and graph run ID the load derives from, as in the load manifest.
 */
final case class LoadReport(
    schemaVersion: Int,
    layoutVersion: String,
    loadRunId: String,
    graphRunId: String,
    target: LoadTarget,
    manifestUri: String,
    manifestSha256: String,
    outcome: LoadOutcome,
    startedAt: String,
    endedAt: String,
    counters: Map[String, Long],
    rejectedRecords: Long,
    issues: Vector[ReportIssue],
    parameters: Map[String, String],
    provenanceIds: Vector[String]
) derives ReadWriter

object LoadReport {

  val SchemaVersion: Int = 1

  private def instant(s: String): Option[Instant] =
    if (s.endsWith("Z")) Try(Instant.parse(s)).toOption else None

  /** Why `r` is malformed (empty when valid). */
  def errors(r: LoadReport): Vector[String] = {
    val start = instant(r.startedAt)
    val end = instant(r.endedAt)
    Vector(
      Option.when(r.schemaVersion != SchemaVersion)(
        s"schemaVersion ${r.schemaVersion} is not $SchemaVersion"
      ),
      Option.when(r.layoutVersion != StorageLayout.Version)(
        s"layoutVersion '${r.layoutVersion}' is not ${StorageLayout.Version}"
      ),
      Option.when(!RunIds.isValid(r.loadRunId))(s"loadRunId '${r.loadRunId}' is not a run ID"),
      Option.when(!RunIds.isValid(r.graphRunId))(s"graphRunId '${r.graphRunId}' is not a run ID"),
      Option.when(r.loadRunId == r.graphRunId)("loadRunId equals graphRunId"),
      Option.when(r.manifestUri.isEmpty)("manifestUri is empty"),
      Option.when(!IdEncoding.isSha256Hex(r.manifestSha256))(
        "manifestSha256 is not 64 lowercase hex"
      ),
      Option.when(start.isEmpty)(s"startedAt '${r.startedAt}' is not an ISO-8601 UTC instant"),
      Option.when(end.isEmpty)(s"endedAt '${r.endedAt}' is not an ISO-8601 UTC instant"),
      Option.when(start.zip(end).exists((s, e) => e.isBefore(s)))("endedAt is before startedAt"),
      Option.when(r.counters.values.exists(_ < 0L) || r.rejectedRecords < 0L)(
        "a counter is negative"
      ),
      Option.when(r.issues.exists(i => !Codes.isCode(i.code)))(
        "an issue code is not an upper snake code"
      ),
      Option.when(
        r.outcome == LoadOutcome.Succeeded && r.issues.exists(_.severity == IssueSeverity.Error)
      )("a SUCCEEDED report has an ERROR issue"),
      Option.when(r.provenanceIds.isEmpty)("provenanceIds is empty")
    ).flatten
  }

  def toJson(r: LoadReport): String = Json.canonical(r)

  def parse(json: String): Either[Vector[String], LoadReport] =
    Json.parse[LoadReport](json).left.map(Vector(_)).flatMap { r =>
      val e = errors(r)
      if (e.isEmpty) Right(r) else Left(e)
    }
}
