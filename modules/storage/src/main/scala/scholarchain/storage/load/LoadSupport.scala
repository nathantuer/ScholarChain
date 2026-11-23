package scholarchain.storage.load

import java.nio.charset.StandardCharsets

import scala.collection.mutable

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.{LoadFile, LoadTarget}
import scholarchain.storage.layout.StorageLayout
import scholarchain.storage.ports.{ObjectStore, PutOutcome, StoreError}
import scholarchain.storage.repo.*
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri

/** A row of a source file that could not be decoded: its record ID as read (or the file path). */
final case class RowError(recordId: String, reason: String, detail: String)

/**
 * Rows of one manifest file, decoded into core records (STORAGE.md section 1). Loaders read rows
 * only through this trait, never through a Parquet type; `scholarchain.storage.parquet.ParquetRows`
 * implements it for the CLI, and tests use in-memory sources. A file that cannot be read at all is
 * a `LoadError`; a single undecodable row is a [[RowError]] (reported, never dropped).
 */
trait RecordSource[A] {
  def read(file: LoadFile): Either[LoadError, Vector[Either[RowError, A]]]
}

object RecordSource {

  /** An in-memory source keyed by file path (tests and fixtures). */
  def fromMap[A](rows: Map[String, Vector[Either[RowError, A]]]): RecordSource[A] =
    (file: LoadFile) =>
      rows.get(file.path).toRight(LoadError("SOURCE_FILE_UNREADABLE", s"no rows for ${file.path}"))
}

/**
 * The result of one loader invocation (metric cache, vectors). `code` is the failure reason;
 * `report` is `None` only when the manifest itself could not be read.
 */
final case class LoadResult(
    outcome: LoadOutcome,
    code: Option[String],
    detail: String,
    report: Option[LoadReport],
    reportUri: Option[String],
    rejected: Vector[RejectedRecord],
    reportError: Option[String]
) {
  def counter(name: String): Long = report.flatMap(_.counters.get(name)).getOrElse(0L)
}

/** Why a target stopped; `holderLost` means an occupant is no longer this invocation's. */
final case class LoadStop(code: String, detail: String, holderLost: Boolean = false)

/**
 * The bookkeeping every loader invocation shares (sections 1, 2.2, 4.1): the run manifest
 * (`StorageRunManifest`), the `RunLedger` header, counters, issues and rejected records, the final
 * header transition and the load report with its `rejected-records.jsonl`, written with
 * `putIfAbsent` into the invocation's report folder.
 */
final class LoadBook(
    objects: ObjectStore,
    ledger: RunLedger,
    retrier: Retrier,
    storeRoot: String,
    codeVersion: String,
    val read: ManifestRead,
    val loadRunId: String,
    val startedAt: String,
    val parameters: Map[String, String]
) {
  val target: LoadTarget = read.manifest.target
  val graphRunId: String = read.manifest.runId
  val counters: mutable.LinkedHashMap[String, Long] = mutable.LinkedHashMap.empty
  private val issues = Vector.newBuilder[ReportIssue]
  private val rejectedB = Vector.newBuilder[RejectedRecord]
  private var ledgerStarted = false

  def count(k: String, n: Long = 1L): Unit = counters(k) = counters.getOrElse(k, 0L) + n
  def warn(code: String, detail: String): Unit =
    issues += IssueCodes.issue(IssueSeverity.Warning, code, detail)

  /**
   * A cleanup-path write that failed (review R-P7 m2): an `ERROR` issue on a failed load, a
   * `WARNING` on a succeeded one (a `SUCCEEDED` report carries no `ERROR`).
   */
  def cleanupIssue(failed: Boolean, code: String, detail: String): Unit =
    issues +=
      IssueCodes.issue(if (failed) IssueSeverity.Error else IssueSeverity.Warning, code, detail)
  private var rejectedCount = 0
  def reject(r: RejectedRecord): Unit = { rejectedB += IssueCodes.reason(r); rejectedCount += 1 }
  def rejectedSoFar: Int = rejectedCount
  def tracked[A](t: Tracked[A]): A = { if (t.ambiguous) count("ambiguousRetries"); t.value }

  def store[A](e: Either[StoreError, A]): Either[LoadStop, A] =
    e.left.map(x => LoadStop(IssueCodes.code(x), IssueCodes.detail(x)))
  def refusal[A](e: Either[Either[StoreError, Refusal], A]): Either[LoadStop, A] =
    e.left.map {
      case Left(x) => LoadStop(IssueCodes.code(x), IssueCodes.detail(x))
      case Right(r) => LoadStop(r.code, r.detail, holderLost = r.code == "OCCUPANT_LOST")
    }
  def loadErr[A](e: Either[LoadError, A]): Either[LoadStop, A] =
    e.left.map(x => LoadStop(x.code, x.detail))

  /** A rejected record of this invocation for one file. */
  def rejected(
      file: LoadFile,
      recordId: String,
      reason: String,
      detail: String,
      index: Option[String] = None
  ): RejectedRecord =
    RejectedRecord(
      target,
      index,
      if (recordId.isEmpty) file.path else recordId,
      reason,
      detail,
      file.path,
      file.sha256,
      graphRunId,
      loadRunId
    )

  /** Run manifest (written once) and the ledger header (`STARTED`). */
  def begin(): Either[LoadStop, Unit] =
    for {
      rm <- loadErr(StorageRunManifest.build(read, loadRunId, codeVersion, startedAt, parameters))
      _ <- loadErr(StorageRunManifest.write(objects, retrier, storeRoot, read, rm))
      out <- store(ledger.start(rm, graphRunId, read.uri, read.sha256)).map(tracked)
      _ <- out match {
        case IdempotentOutcome.Conflict(r, _) => Left(LoadStop("LEDGER_CONFLICT", r))
        case _ => ledgerStarted = true; Right(())
      }
    } yield ()

  /** `_RUN_COMPLETE.json` and every file (section 2.4); any rejection stops the target. */
  def verify(graphRoot: String): Either[LoadStop, Unit] =
    loadErr(S3ManifestVerifier.verify(objects, retrier, read, graphRoot, loadRunId)).flatMap { v =>
      v.counters.foreach((k, n) => count(k, n))
      if (v.ok) Right(())
      else {
        v.rejected.foreach(reject)
        Left(LoadStop("VERIFICATION_FAILED", s"${v.rejected.size} file(s) rejected"))
      }
    }

  /**
   * Ledger header, report and rejected records; returns the result. `nextStep` is the human's next
   * step named by a `LEDGER_NOT_FINISHED` issue (for example the `abandon-load` command). With
   * `sortRejected` the rejected records are put in (reason, recordId, sourcePath) byte-wise order
   * before the report is written (`EntityLinkLoader`, review R-P7-3 NIT-3); otherwise they keep the
   * order in which they were recorded.
   */
  def finish(
      result: Either[LoadStop, Unit],
      now: String,
      nextStep: String = LoadBook.RetryStep,
      sortRejected: Boolean = false
  ): LoadResult = {
    result.left.foreach(s => issues += IssueCodes.issue(IssueSeverity.Error, s.code, s.detail))
    val outcome = if (result.isRight) LoadOutcome.Succeeded else LoadOutcome.Failed
    val rej =
      if (sortRejected) LoadBook.sortedRejected(rejectedB.result()) else rejectedB.result()
    counters("rejectedRecords") = rej.size.toLong
    if (ledgerStarted)
      LoadBook
        .finishLedger(
          ledger,
          loadRunId,
          if (result.isRight) RunState.Succeeded else RunState.Failed,
          now,
          counters.toMap,
          tracked
        )
        .left
        .foreach(e =>
          cleanupIssue(
            result.isLeft,
            "LEDGER_NOT_FINISHED",
            LoadBook.ledgerDetail(loadRunId, e, nextStep)
          )
        )
    val report = LoadReport(
      schemaVersion = LoadReport.SchemaVersion,
      layoutVersion = StorageLayout.Version,
      loadRunId = loadRunId,
      graphRunId = graphRunId,
      target = target,
      manifestUri = read.uri,
      manifestSha256 = read.sha256,
      outcome = outcome,
      startedAt = startedAt,
      endedAt = now,
      counters = counters.toMap,
      rejectedRecords = rej.size.toLong,
      issues = issues.result(),
      parameters = parameters,
      provenanceIds =
        IdEncoding.sortedDistinct(read.manifest.provenance.sourceRecordIds :+ graphRunId)
    )
    val written = writeReport(report, rej)
    LoadResult(
      outcome,
      result.left.toOption.map(_.code),
      result.left.toOption.fold("")(_.detail),
      Some(report),
      written.toOption,
      rej,
      written.left.toOption
    )
  }

  private def put(uri: Either[String, String], text: String): Either[String, String] =
    for {
      u <- uri
      loc <- S3Uri.parse(u).left.map(_.message)
      bytes = text.getBytes(StandardCharsets.UTF_8)
      out <- retrier(objects.putIfAbsent(loc, bytes, IdEncoding.sha256Hex(bytes), loadRunId)).left
        .map(e => s"${e.code}: ${e.message}")
      _ <- out match {
        case PutOutcome.Conflict(_) => Left(s"$u holds other content")
        case _ => Right(())
      }
    } yield u

  private def writeReport(report: LoadReport, rej: Vector[RejectedRecord]): Either[String, String] =
    for {
      _ <- LoadReport.errors(report) match {
        case Vector() => Right(())
        case es => Left(s"REPORT_INVALID: ${es.mkString("; ")}")
      }
      _ <-
        if (rej.isEmpty) Right("")
        else
          put(
            StorageLayout.rejectedRecords(storeRoot, target, graphRunId, loadRunId),
            rej.map(r => RejectedRecord.toLine(r) + "\n").mkString
          )
      u <- put(
        StorageLayout.loadReport(storeRoot, target, graphRunId, loadRunId),
        LoadReport.toJson(report)
      )
    } yield u
}

object LoadBook {

  /** Rejected records in (reason, recordId, sourcePath) byte-wise UTF-8 order; stable. */
  def sortedRejected(rs: Vector[RejectedRecord]): Vector[RejectedRecord] =
    rs.sortWith { (a, b) =>
      val r = IdEncoding.compareUtf8(a.reason, b.reason)
      if (r != 0) r < 0
      else {
        val i = IdEncoding.compareUtf8(a.recordId, b.recordId)
        if (i != 0) i < 0 else IdEncoding.compareUtf8(a.sourcePath, b.sourcePath) < 0
      }
    }

  /** The failed result when the manifest itself cannot be read (no report folder is known). */
  def unreadable(e: LoadError): LoadResult =
    LoadResult(LoadOutcome.Failed, Some(e.code), e.detail, None, None, Vector.empty, None)

  /** The next step when the target has no occupant (`DYNAMODB`): a same-run retry. */
  val RetryStep: String =
    "rerun the load of the same graph run; it re-records the RUN# state and its own ledger header"

  /**
   * The human's `abandon-load` command for an occupant this invocation could not release
   * (STORAGE.md section 4.5, transition 5); the occupant stays `LOADING` until it runs.
   */
  def abandonCommand(
      store: StoreInstance,
      slot: OccupantSlot,
      loadRunId: String,
      graphRunId: String
  ): String = {
    val where = slot match {
      case OccupantSlot.Graph => s"--store neptune --neptune-cluster-id ${store.instance}"
      case OccupantSlot.Index(n) => s"--store s3-vectors --index $n"
    }
    s"abandon-load $where --load-run $loadRunId --confirm-run $graphRunId"
  }

  /** The detail of an `OCCUPANT_NOT_RELEASED` issue. */
  def occupantDetail(
      store: StoreInstance,
      slot: OccupantSlot,
      loadRunId: String,
      graphRunId: String,
      cause: String
  ): String =
    s"${store.pk} ${slot.sk} may stay LOADING for load run $loadRunId ($cause); check with " +
      s"status, then run ${abandonCommand(store, slot, loadRunId, graphRunId)}"

  /** The detail of a `RUN_OUTCOME_NOT_RECORDED` issue. */
  def runOutcomeDetail(
      store: StoreInstance,
      graphRunId: String,
      state: RegistryRunState,
      cause: String,
      nextStep: String
  ): String =
    s"RUN#$graphRunId at ${store.pk} was not set to ${state.wire} ($cause); next step: $nextStep"

  /** The detail of a `LEDGER_NOT_FINISHED` issue. */
  def ledgerDetail(loadRunId: String, cause: String, nextStep: String): String =
    s"the RunLedger header of $loadRunId stays STARTED ($cause); this report is the outcome of " +
      s"record; next step: $nextStep"

  /** A store error or a refusal as one short cause. */
  def cause(e: Either[StoreError, Refusal]): String =
    e.fold(
      x =>
        if (IssueCodes.mapped(x))
          s"${IssueCodes.code(x)}: ${x.errorClass.wire}; serviceCode=${IssueCodes.clean(x.code)}"
        else s"${x.code}: ${x.errorClass.wire}",
      r => s"${r.code}: ${r.detail}"
    )

  /**
   * Reads the header version and finishes the run (`STARTED → SUCCEEDED | FAILED`). `Left` names
   * why the header was not finished: a read error, a missing header or version, or the write.
   */
  def finishLedger(
      ledger: RunLedger,
      loadRunId: String,
      to: RunState,
      endedAt: String,
      counters: Map[String, Long],
      tracked: Tracked[Unit] => Unit
  ): Either[String, Unit] =
    for {
      h <- ledger.header(loadRunId).left.map(e => s"${e.code}: ${e.errorClass.wire}")
      item <- h.toRight("HEADER_MISSING")
      v <- ItemRead.n(item, Attr.Version).left.map(_ => "HEADER_VERSION_UNREADABLE")
      t <- ledger.finishRun(loadRunId, to, v, endedAt, counters).left.map { e =>
        s"${e.code}: ${e.errorClass.wire}"
      }
    } yield tracked(t)
}
