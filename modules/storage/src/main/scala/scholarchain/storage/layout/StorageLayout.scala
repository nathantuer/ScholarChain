package scholarchain.storage.layout

import scholarchain.core.ids.{IdKind, RunIds, StableIds}
import scholarchain.core.layout.CuratedLayout
import scholarchain.core.model.{LoadTarget, TimeWindow}
import scholarchain.storage.uri.S3Uri

/**
 * Storage-owned layout, version `storage-layout-v1` (STORAGE.md section 2.2): the
 * `semantic-context`, `reports` and `logs` keys under the store root. Every key is run-scoped or
 * content-derived, so a new run never writes an existing key; every segment is colon-free (IDs with
 * `:` are written by their hex body or as `run-<uuid>`). Every rendered URI is checked with
 * [[S3Uri.parse]] (scheme, bucket, key of at most 1,024 UTF-8 bytes, no `.` or `..` segment) and
 * rejected, never truncated (`INVALID_OBJECT_KEY`).
 *
 * {{{
 * {root}/semantic-context/type=summary-doc/window=<w>/run=run-<graph uuid>/<ss1 hex>.json
 * {root}/reports/storage-load/target=<t>/graph-run=run-<uuid>/load=run-<uuid>/load-report.json
 * {root}/reports/storage-load/target=<t>/graph-run=run-<uuid>/load=run-<uuid>/rejected-records.jsonl
 * {root}/reports/storage-load/target=<t>/graph-run=run-<uuid>/load=run-<uuid>/run-manifest.json
 * {root}/reports/evidence-bundles/<eb1 hex>.json
 * {root}/logs/storage-load/load=run-<uuid>/loader.log
 * }}}
 */
object StorageLayout {

  val Version: String = "storage-layout-v1"

  val SemanticContextZone: String = "semantic-context"
  val ReportsZone: String = "reports"
  val LogsZone: String = "logs"

  val LoadReportFile: String = "load-report.json"
  val RejectedRecordsFile: String = "rejected-records.jsonl"
  val RunManifestFile: String = "run-manifest.json"
  val LoaderLogFile: String = "loader.log"

  /** The `target=<t>` value of a load target (section 2.2). */
  def targetSegment(t: LoadTarget): String = t match {
    case LoadTarget.Neptune => "neptune"
    case LoadTarget.DynamoDb => "dynamodb"
    case LoadTarget.S3Vectors => "s3-vectors"
    case LoadTarget.S3 => "s3"
  }

  private def checked(uri: String): Either[String, String] =
    S3Uri.parse(uri) match {
      case Right(_) => Right(uri)
      case Left(e) => Left(s"INVALID_OBJECT_KEY: ${e.reason.code}: ${e.message}")
    }

  private def root(r: String): Either[String, String] =
    CuratedLayout.validateRoot(r).flatMap { v =>
      if (v.startsWith("s3://") || v.startsWith("s3a://")) Right(v)
      else Left(s"store root '$r' must be an s3:// or s3a:// URI")
    }

  private def hexBody(kind: IdKind, id: String): Either[String, String] =
    StableIds.validate(kind, id).map(_ => id.substring(kind.prefix.length))

  /** The semantic-context summary document of one `ss1:` summary (section 5.4). */
  def summaryDoc(
      storeRoot: String,
      windowLabel: String,
      graphRunId: String,
      summaryId: String
  ): Either[String, String] =
    for {
      r <- root(storeRoot)
      w <- TimeWindow.parse(windowLabel).map(_.label)
      g <- RunIds.snapshotLabel(graphRunId)
      h <- hexBody(IdKind.SemanticSummary, summaryId)
      u <- checked(s"$r/$SemanticContextZone/type=summary-doc/window=$w/run=$g/$h.json")
    } yield u

  /** The per-invocation report folder (section 2.2), ending in `/`. */
  def loadReportDir(
      storeRoot: String,
      target: LoadTarget,
      graphRunId: String,
      loadRunId: String
  ): Either[String, String] =
    for {
      r <- root(storeRoot)
      g <- RunIds.snapshotLabel(graphRunId)
      l <- RunIds.snapshotLabel(loadRunId)
    } yield s"$r/$ReportsZone/storage-load/target=${targetSegment(target)}/graph-run=$g/load=$l/"

  def loadReport(
      storeRoot: String,
      target: LoadTarget,
      graphRunId: String,
      loadRunId: String
  ): Either[String, String] =
    loadReportDir(storeRoot, target, graphRunId, loadRunId).flatMap(d =>
      checked(d + LoadReportFile)
    )

  def rejectedRecords(
      storeRoot: String,
      target: LoadTarget,
      graphRunId: String,
      loadRunId: String
  ): Either[String, String] =
    loadReportDir(storeRoot, target, graphRunId, loadRunId).flatMap(d =>
      checked(d + RejectedRecordsFile)
    )

  def loadRunManifest(
      storeRoot: String,
      target: LoadTarget,
      graphRunId: String,
      loadRunId: String
  ): Either[String, String] =
    loadReportDir(storeRoot, target, graphRunId, loadRunId).flatMap(d =>
      checked(d + RunManifestFile)
    )

  /** An oversize evidence bundle (section 4.4), keyed by its content-derived `eb1:` ID. */
  def evidenceBundle(storeRoot: String, bundleId: String): Either[String, String] =
    for {
      r <- root(storeRoot)
      h <- hexBody(IdKind.EvidenceBundle, bundleId)
      u <- checked(s"$r/$ReportsZone/evidence-bundles/$h.json")
    } yield u

  /** The loader log of one invocation (no secrets, no record text). */
  def loaderLog(storeRoot: String, loadRunId: String): Either[String, String] =
    for {
      r <- root(storeRoot)
      l <- RunIds.snapshotLabel(loadRunId)
      u <- checked(s"$r/$LogsZone/storage-load/load=$l/$LoaderLogFile")
    } yield u
}
