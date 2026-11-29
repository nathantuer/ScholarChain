package scholarchain.storage.load

import java.nio.charset.StandardCharsets

import scala.collection.mutable
import scala.util.boundary
import scala.util.boundary.break

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.LoadTarget
import scholarchain.storage.config.StorageSettings
import scholarchain.storage.graph.*
import scholarchain.storage.layout.StorageLayout
import scholarchain.storage.ports.*
import scholarchain.storage.repo.*
import scholarchain.storage.retry.{ErrorClass, MonotonicClock, Retrier, Sleeper}
import scholarchain.storage.uri.S3Uri

/**
 * Settings of [[NeptuneLoader]] (STORAGE.md sections 3.1, 3.2). `store` names the Neptune cluster
 * in `ArtifactRegistry` (`NEPTUNE#<cluster resource ID>`).
 */
final case class NeptuneLoaderConfig(
    storeRoot: String,
    graphRoot: String,
    store: StoreInstance,
    loaderRoleArn: String,
    bucketRegion: String,
    parallelism: String,
    inFlight: Int,
    listLoaderJobsLimit: Int,
    pollInitialMillis: Long,
    pollMaxMillis: Long,
    pollTimeoutMillis: Long,
    maxSubmissions: Int,
    codeVersion: String
) {

  /** The run-manifest `parameters` (every setting that changes output, section 2.3). */
  def parameters: Map[String, String] = Map(
    "neptune.store" -> store.pk,
    "neptune.format" -> "csv",
    "neptune.mode" -> "NEW",
    "neptune.failOnError" -> "TRUE",
    "neptune.parallelism" -> parallelism,
    "neptune.updateSingleCardinalityProperties" -> "TRUE",
    "neptune.queueRequest" -> "TRUE",
    "neptune.inFlight" -> inFlight.toString,
    "neptune.maxSubmissions" -> maxSubmissions.toString,
    "neptune.pollTimeoutMillis" -> pollTimeoutMillis.toString,
    "neptune.listLoaderJobsLimit" -> listLoaderJobsLimit.toString
  )
}

object NeptuneLoaderConfig {

  /**
   * From the validated settings: poll 5 s doubling to 60 s, at most 3 submissions per file. Fails
   * closed (`IllegalArgumentException`) on settings without a loader role ARN, which only
   * `StorageSettingsLoader.loadRuntime` produces (the runtime never loads).
   */
  def from(
      s: StorageSettings,
      clusterResourceId: String,
      codeVersion: String
  ): NeptuneLoaderConfig = {
    require(
      s.loaderRoleArn.nonEmpty,
      "the Neptune loader needs scholarchain.store.neptune.loader-role-arn (StorageSettingsLoader.load)"
    )
    NeptuneLoaderConfig(
      storeRoot = s.storeRoot,
      graphRoot = s.graphRoot,
      store = StoreInstance(LoadTarget.Neptune, clusterResourceId),
      loaderRoleArn = s.loaderRoleArn,
      bucketRegion = s.bucketRegion,
      parallelism = s.loaderParallelism.wire,
      inFlight = s.loaderInFlight,
      listLoaderJobsLimit = s.listLoaderJobsLimit,
      pollInitialMillis = 5000L,
      pollMaxMillis = 60000L,
      pollTimeoutMillis = s.loadPollTimeoutMinutes.toLong * 60000L,
      maxSubmissions = 3,
      codeVersion = codeVersion
    )
  }
}

/**
 * The result of one invocation. `code` is the failure reason (for example `VALIDATION_FAILED`,
 * `GRAPH_HOLDS_OTHER_RUN`, `OCCUPANT_LOST`, `AMBIGUOUS_LOAD`, `ELEMENT_COUNT_MISMATCH`); `report`
 * is `None` only when the manifest itself could not be read.
 */
final case class NeptuneLoadResult(
    outcome: LoadOutcome,
    code: Option[String],
    detail: String,
    report: Option[LoadReport],
    reportUri: Option[String],
    rejected: Vector[RejectedRecord],
    loadIds: Vector[String],
    reportError: Option[String]
)

/**
 * `NeptuneLoader` (STORAGE.md sections 3.1, 3.2, 4.1, 4.5). Steps:
 *
 *   1. read the manifest, write the invocation's run manifest, start the `RunLedger` header;
 *   1. verify the marker and every file (`S3ManifestVerifier`), download and validate the CSV
 *      (`NeptuneCsvValidator`), plan (`NeptuneLoadPlan`) and check `SOURCE_PREFIX_NOT_UNIQUE`. Any
 *      failure: no load request;
 *   1. register the run, **claim** the graph (`ArtifactRegistry.claim`), then **append this
 *      invocation to `loadRunIds` before the first request** (R-D7-2 MINOR-1);
 *   1. vertex files, then edge files, at most `inFlight` at a time: before every `StartLoaderJob`
 *      the holder is re-checked (`OCCUPANT_LOST`, R-D7-2 MINOR-2); each load ID is recorded in the
 *      file's step as soon as it returns; an ambiguous `StartLoaderJob` is reconciled
 *      (`ListLoaderJobs`, untracked loads of the same source) before any resubmission; loads
 *      recorded by an earlier invocation of the same run and manifest that never finished (header
 *      `STARTED`), or whose step ended `TIMED_OUT`, `FAILED` or still `RUNNING`, are adopted, not
 *      resubmitted, while Neptune reports them running or completed for the same source (R-P7 m1);
 *   1. poll each load (5 s doubling to 60 s, per-load bound) and classify every status (section
 *      3.2); retryable statuses are resubmitted, at most `maxSubmissions` per file;
 *   1. the success check: one count per label equals the manifest records
 *      (`ELEMENT_COUNT_MISMATCH`); `totalRecords` differences are warnings only;
 *   1. occupant `LOADED` (or `FAILED`), `RUN#` outcome, ledger header, load report.
 */
final class NeptuneLoader(
    objects: ObjectStore,
    bulk: GraphBulkLoader,
    graph: GraphQuery,
    registry: ArtifactRegistry,
    ledger: RunLedger,
    retrier: Retrier,
    sleeper: Sleeper,
    clock: MonotonicClock,
    now: () => String,
    config: NeptuneLoaderConfig
) {

  import NeptuneLoader.*

  private val Slot = OccupantSlot.Graph
  private val Target = LoadTarget.Neptune

  /** Loads the graph run of the `NEPTUNE` manifest at `manifestUri` (`s3://` or `s3a://`). */
  def load(
      manifestUri: String,
      loadRunId: String,
      s3ManifestUri: Option[String] = None
  ): NeptuneLoadResult = {
    val startedAt = now()
    ManifestReader.read(objects, retrier, manifestUri, Some(Target)) match {
      case Left(e) =>
        NeptuneLoadResult(
          LoadOutcome.Failed,
          Some(e.code),
          e.detail,
          None,
          None,
          Vector.empty,
          Vector.empty,
          None
        )
      case Right(read) => new Invocation(read, loadRunId, s3ManifestUri, startedAt).run()
    }
  }

  private final class Invocation(
      read: ManifestRead,
      loadRunId: String,
      s3ManifestUri: Option[String],
      startedAt: String
  ) {
    private val m = read.manifest
    private val graphRunId = m.runId
    private val counters = mutable.LinkedHashMap.empty[String, Long]
    private val issues = Vector.newBuilder[ReportIssue]
    private val rejected = Vector.newBuilder[RejectedRecord]
    private val loadIds = Vector.newBuilder[String]
    private var ledgerStarted = false
    private var claimed = false
    private var firstLoad = false

    private def count(k: String, n: Long = 1L): Unit = counters(k) = counters.getOrElse(k, 0L) + n
    private def warn(code: String, detail: String): Unit =
      issues += IssueCodes.issue(IssueSeverity.Warning, code, detail)
    private def tracked[A](t: Tracked[A]): A = {
      if (t.ambiguous) count("ambiguousRetries"); t.value
    }

    private def store[A](e: Either[StoreError, A]): Either[Stop, A] =
      e.left.map(x => Stop(IssueCodes.code(x), IssueCodes.detail(x)))
    private def refusal[A](e: Either[Either[StoreError, Refusal], A]): Either[Stop, A] =
      e.left.map {
        case Left(x) => Stop(IssueCodes.code(x), IssueCodes.detail(x))
        case Right(r) => Stop(r.code, r.detail, holderLost = r.code == "OCCUPANT_LOST")
      }
    private def loadErr[A](e: Either[LoadError, A]): Either[Stop, A] =
      e.left.map(x => Stop(x.code, x.detail))

    def run(): NeptuneLoadResult = {
      val result = boundary[Either[Stop, NeptuneLoadPlan]] {
        def ok[A](e: Either[Stop, A]): A = e.fold(s => break(Left(s)), identity)
        val runManifest =
          ok(
            loadErr(
              StorageRunManifest.build(
                read,
                loadRunId,
                config.codeVersion,
                startedAt,
                config.parameters
              )
            )
          )
        ok(loadErr(StorageRunManifest.write(objects, retrier, config.storeRoot, read, runManifest)))
        ok(store(ledger.start(runManifest, graphRunId, read.uri, read.sha256)).map(tracked)) match {
          case IdempotentOutcome.Conflict(r, _) => break(Left(Stop("LEDGER_CONFLICT", r)))
          case _ => ledgerStarted = true
        }
        prepare()
      }.flatMap(plan => loadPlan(plan))
      finish(result)
    }

    /** Verification, download, validation, plan and prefix check: nothing is sent to Neptune. */
    private def prepare(): Either[Stop, NeptuneLoadPlan] = boundary {
      def ok[A](e: Either[Stop, A]): A = e.fold(s => break(Left(s)), identity)
      val verification =
        ok(loadErr(S3ManifestVerifier.verify(objects, retrier, read, config.graphRoot, loadRunId)))
      verification.counters.foreach((k, v) => count(k, v))
      if (!verification.ok) {
        rejected ++= verification.rejected.map(IssueCodes.reason)
        break(Left(Stop("VERIFICATION_FAILED", s"${verification.rejected.size} file(s) rejected")))
      }
      val files = m.files.zipWithIndex.map { (f, i) =>
        val loc = ok(S3Uri.parse(f.path).left.map(e => Stop("INVALID_URI", e.message)))
        val obj = ok(store(retrier(objects.get(loc))))
        CsvFile(i, f, obj.fold(Array.emptyByteArray)(_.bytes))
      }
      val s3Manifest = s3ManifestUri.map { u =>
        val r = ok(loadErr(ManifestReader.read(objects, retrier, u, Some(LoadTarget.S3))))
        if (r.manifest.runId != graphRunId)
          break(Left(Stop("S3_MANIFEST_RUN_MISMATCH", s"S3 manifest run ${r.manifest.runId}")))
        r.manifest
      }
      val validation = NeptuneCsvValidator.validate(m, files, s3Manifest, loadRunId)
      count("rowsChecked", validation.counters.getOrElse("rowsChecked", 0L))
      if (!validation.ok) {
        rejected ++= validation.rejected.map(IssueCodes.reason)
        break(Left(Stop("VALIDATION_FAILED", s"${validation.rejected.size} record(s) rejected")))
      }
      val plan = NeptuneLoadPlan.build(m) match {
        case Left(ps) =>
          ps.foreach(p => rejected += planReject(p))
          break(Left(Stop("PLAN_INVALID", s"${ps.size} file(s) cannot be planned")))
        case Right(p) => p
      }
      val prefixProblems = ok(store(NeptuneLoadPlan.checkPrefixes(objects, retrier, plan)))
      if (prefixProblems.nonEmpty) {
        prefixProblems.foreach(p => rejected += planReject(p))
        break(Left(Stop("SOURCE_PREFIX_NOT_UNIQUE", s"${prefixProblems.size} source(s)")))
      }
      count("filesPlanned", plan.all.size.toLong)
      Right(plan)
    }

    private def planReject(p: PlanProblem): RejectedRecord = {
      val sha = m.files.find(_.path == p.path).map(_.sha256).getOrElse(read.sha256)
      val path = if (p.path.isEmpty) read.uri else p.path
      IssueCodes.reason(
        RejectedRecord(Target, None, path, p.code, p.detail, path, sha, graphRunId, loadRunId)
      )
    }

    /** Claim, register the invocation, load vertices then edges, success check, LOADED. */
    private def loadPlan(plan: NeptuneLoadPlan): Either[Stop, Unit] = boundary {
      def ok[A](e: Either[Stop, A]): A = e.fold(s => break(Left(s)), identity)
      val reg = RunRegistration(
        graphRunId,
        read.uri,
        read.sha256,
        m.files.size.toLong,
        m.files.map(_.records).sum,
        m.policyVersion
      )
      ok(store(registry.registerRun(config.store, reg)).map(tracked)) match {
        case IdempotentOutcome.Conflict(r, _) => break(Left(Stop("REGISTRY_CONFLICT", r)))
        case _ => ()
      }
      firstLoad = ok(store(registry.occupant(config.store, Slot))).isEmpty
      tracked(ok(refusal(registry.claim(config.store, Slot, graphRunId, loadRunId))))
      claimed = true
      tracked(ok(refusal(registry.appendLoadRun(config.store, graphRunId, loadRunId))))
      ok(recordOutcome(RegistryRunState.Loading))
      plan.all.foreach { p =>
        tracked(ok(store(ledger.recordFileStep(loadRunId, graphRunId, Target, p.index, p.file))))
      }
      tracked(ok(store(ledger.recordTaskStep(loadRunId, graphRunId, Target, SuccessCheckTask))))
      val prior = ok(priorLoads())
      ok(runPhase(plan.vertices, prior))
      ok(runPhase(plan.edges, prior))
      ok(successCheck(plan))
      tracked(ok(refusal(registry.markLoaded(config.store, Slot, loadRunId))))
      ok(recordOutcome(RegistryRunState.Loaded))
      Right(())
    }

    private def recordOutcome(state: RegistryRunState): Either[Stop, Unit] =
      store(registry.registryRun(config.store, graphRunId)).flatMap {
        case None => Left(Stop("NOT_REGISTERED", s"no RUN#$graphRunId"))
        case Some(r) =>
          refusal(registry.recordRunOutcome(config.store, graphRunId, state, r.version))
            .map(tracked)
      }

    /**
     * Load IDs recorded per file index by earlier invocations of this run for the same manifest
     * bytes, which a retry adopts when Neptune still reports them running or completed (and of the
     * same source, checked in `adoptOrSubmit`):
     *
     *   - every step of an invocation that never finished (ledger header still `STARTED`): a
     *     crashed holder's loads;
     *   - the steps of any other earlier invocation that ended without success: `TIMED_OUT` (the
     *     load was not cancelled and may still run, review R-P7 m1), `FAILED`, and `RUNNING`
     *     (submitted, not yet polled when another file stopped the target). Its `SUCCEEDED` steps
     *     are not adopted, so a reload of a finished run resubmits (idempotent reload, section
     *     3.1).
     */
    private def priorLoads(): Either[Stop, Map[Int, Vector[String]]] =
      store(registry.registryRun(config.store, graphRunId)).flatMap { r =>
        val others = r.fold(Vector.empty[String])(_.loadRunIds).filterNot(_ == loadRunId)
        others.foldLeft[Either[Stop, Map[Int, Vector[String]]]](Right(Map.empty)) { (acc, lr) =>
          acc.flatMap { found =>
            store(ledger.header(lr)).flatMap {
              case Some(h) if h.get("manifestSha256").contains(AttrValue.S(read.sha256)) =>
                val crashed = h.get(Attr.State).contains(AttrValue.S(RunState.Started.wire))
                store(ledger.steps(lr, Target, stepBound)).map { steps =>
                  steps
                    .filter(s => crashed || AdoptableStepStates.contains(s.state))
                    .foldLeft(found) { (f, s) =>
                      val ids = ItemRead.strings(s.item, "neptuneLoadIds").getOrElse(Vector.empty)
                      s.item.get("fileIndex") match {
                        case Some(AttrValue.N(i)) if ids.nonEmpty =>
                          f.updated(i.toInt, f.getOrElse(i.toInt, Vector.empty) ++ ids)
                        case _ => f
                      }
                    }
                }
              case _ => Right(found)
            }
          }
        }
      }

    private def stepBound: Int = m.files.size + 10

    /** Every load ID recorded by any invocation of this graph run (section 3.1 "recorded"). */
    private def recordedLoadIds(): Either[Stop, Set[String]] =
      store(registry.registryRun(config.store, graphRunId)).flatMap { r =>
        r.fold(Vector.empty[String])(_.loadRunIds)
          .foldLeft[Either[Stop, Set[String]]](Right(Set.empty)) { (acc, lr) =>
            acc.flatMap(found =>
              store(ledger.steps(lr, Target, stepBound)).map(_.foldLeft(found) { (f, s) =>
                f ++ ItemRead.strings(s.item, "neptuneLoadIds").getOrElse(Vector.empty)
              })
            )
          }
      }

    private final class FileRun(val p: PlannedLoad) {
      var submissions: Int = 0
      var loadId: Option[String] = None
    }

    private def runPhase(
        loads: Vector[PlannedLoad],
        prior: Map[Int, Vector[String]]
    ): Either[Stop, Unit] =
      loads.grouped(math.max(1, config.inFlight)).foldLeft[Either[Stop, Unit]](Right(())) {
        (acc, wave) =>
          acc.flatMap { _ =>
            val runs = wave.map(new FileRun(_))
            val started = runs.foldLeft[Either[Stop, Unit]](Right(())) { (a, fr) =>
              a.flatMap(_ => adoptOrSubmit(fr, prior.getOrElse(fr.p.index, Vector.empty)))
            }
            started.flatMap(_ =>
              runs.foldLeft[Either[Stop, Unit]](Right(()))((a, fr) => a.flatMap(_ => poll(fr)))
            )
          }
      }

    private def step(p: PlannedLoad): Either[Stop, StepItem] =
      store(ledger.step(loadRunId, StepRef.File(Target, p.index))).flatMap(
        _.toRight(Stop("STEP_MISSING", s"no step for file ${p.index}"))
      )

    /** Records a submitted or adopted load ID in the file step (`PENDING|FAILED → RUNNING`). */
    private def recordStart(fr: FileRun, id: String, adopted: Boolean): Either[Stop, Unit] =
      step(fr.p).flatMap { s =>
        val ids = ItemRead.strings(s.item, "neptuneLoadIds").getOrElse(Vector.empty) :+ id
        store(
          ledger.advanceStep(
            loadRunId,
            StepRef.File(Target, fr.p.index),
            s.state,
            StepState.Running,
            s.version,
            Map(
              "neptuneLoadId" -> AttrValue.S(id),
              "neptuneLoadIds" -> ItemCodec.strList(ids),
              "adopted" -> AttrValue.Bool(adopted)
            )
          )
        ).map { t =>
          tracked(t)
          fr.loadId = Some(id)
          loadIds += id
          if (adopted) count("adoptedLoads")
        }
      }

    private def endStep(
        fr: FileRun,
        to: StepState,
        state: Option[LoaderJobState],
        error: Option[String]
    ): Either[Stop, Unit] =
      step(fr.p).flatMap { s =>
        val extra = state.fold(Map.empty[String, AttrValue]) { st =>
          Map(
            "neptuneStatus" -> AttrValue.S(st.status.wire),
            "totalRecords" -> ItemCodec.num(st.totalRecords),
            "totalDuplicates" -> ItemCodec.num(st.totalDuplicates),
            "neptuneErrors" -> AttrValue.S(errorsJson(st.errors))
          )
        } ++ error.map(e => "lastError" -> AttrValue.S(e))
        if (s.state == to) Right(())
        else
          store(
            ledger.advanceStep(
              loadRunId,
              StepRef.File(Target, fr.p.index),
              s.state,
              to,
              s.version,
              extra
            )
          ).map(tracked)
      }

    /** Adopts a crashed invocation's load of this file when Neptune still has it, else submits. */
    private def adoptOrSubmit(fr: FileRun, prior: Vector[String]): Either[Stop, Unit] =
      prior.lastOption match {
        case None => submit(fr)
        case Some(id) =>
          store(retrier(bulk.loadStatus(id, 1))) match {
            // R-P7-2 NIT-3 (S8-1): a load is adopted only when Neptune names its source and it is
            // this file; a running or completed load whose source cannot be read is never adopted
            // and never resubmitted over (AMBIGUOUS_LOAD, as reconciliation, section 14 item 22).
            case Right(st) =>
              val adoptable = LoaderStatus.classify(st) match {
                case StatusClass.Succeeded | StatusClass.Continue => true
                case _ => false
              }
              st.sourceUri match {
                case Some(src) if src == fr.p.source && adoptable =>
                  recordStart(fr, id, adopted = true)
                case None if adoptable =>
                  Left(
                    Stop("AMBIGUOUS_LOAD", s"the source URI of recorded load $id cannot be read")
                  )
                case _ => submit(fr)
              }
            case _ => submit(fr)
          }
      }

    private def request(p: PlannedLoad): LoaderRequest =
      LoaderRequest.forFile(p.source, config.loaderRoleArn, config.bucketRegion, config.parallelism)

    /**
     * One submission: holder re-check, `StartLoaderJob`, record. An ambiguous outcome is reconciled
     * first; no match (twice) is a resubmission that counts as an attempt.
     */
    private def submit(fr: FileRun): Either[Stop, Unit] =
      if (fr.submissions >= config.maxSubmissions)
        Left(Stop("SUBMISSIONS_EXHAUSTED", s"${fr.p.file.path}: ${fr.submissions} submissions"))
      else
        refusal(registry.confirmHolder(config.store, Slot, loadRunId)) match {
          case Left(stop) =>
            step(fr.p)
              .flatMap { s =>
                if (s.state == StepState.Pending)
                  store(
                    ledger.advanceStep(
                      loadRunId,
                      StepRef.File(Target, fr.p.index),
                      s.state,
                      StepState.Failed,
                      s.version,
                      Map("lastError" -> AttrValue.S(stop.code))
                    )
                  ).map(tracked)
                else Right(())
              }
              .flatMap(_ => Left(stop))
          case Right(_) =>
            fr.submissions += 1
            count("submissions")
            val r = retrier(bulk.startLoad(request(fr.p)).left.map { e =>
              if (AmbiguousClasses.contains(e.errorClass))
                e.copy(errorClass = ErrorClass.NeptuneLoadAmbiguous)
              else e
            })
            r match {
              case Right(id) => recordStart(fr, id, adopted = false)
              case Left(e) if e.errorClass == ErrorClass.NeptuneLoadAmbiguous =>
                count("ambiguousSubmissions")
                reconcile(fr.p).flatMap {
                  case Some(id) => recordStart(fr, id, adopted = true)
                  case None => submit(fr)
                }
              case Left(e) =>
                Left(Stop(IssueCodes.code(e), IssueCodes.message(e, "StartLoaderJob: ")))
            }
        }

    /**
     * Section 3.1 reconciliation: untracked recent loads of this source. One match: its ID; none,
     * also one poll interval later: `None` (resubmit); more, or a source that cannot be read:
     * `AMBIGUOUS_LOAD`.
     */
    private def reconcile(p: PlannedLoad): Either[Stop, Option[String]] = {
      def matches(): Either[Stop, Vector[String]] =
        for {
          recorded <- recordedLoadIds()
          listed <- store(retrier(bulk.listLoads(config.listLoaderJobsLimit)))
          sources <- listed
            .filterNot(recorded.contains)
            .foldLeft[Either[Stop, Vector[(String, Option[String])]]](Right(Vector.empty)) {
              (acc, id) =>
                acc.flatMap(v =>
                  store(retrier(bulk.loadStatus(id, 1))).map(s => v :+ (id -> s.sourceUri))
                )
            }
          _ <- sources.collectFirst { case (id, None) => id } match {
            case Some(id) =>
              Left(Stop("AMBIGUOUS_LOAD", s"the source URI of untracked load $id cannot be read"))
            case None => Right(())
          }
        } yield sources.collect { case (id, Some(s)) if s == p.source => id }
      def decide(ids: Vector[String]): Either[Stop, Option[String]] =
        if (ids.size > 1)
          Left(Stop("AMBIGUOUS_LOAD", s"untracked loads of ${p.source}: ${ids.mkString(", ")}"))
        else Right(ids.headOption)
      matches().flatMap(decide).flatMap {
        case some @ Some(_) => Right(some)
        case None =>
          sleeper.sleep(config.pollInitialMillis)
          matches().flatMap(decide)
      }
    }

    /** Polls one load until a terminal status; resubmits retryable statuses within the bound. */
    private def poll(fr: FileRun): Either[Stop, Unit] = {
      val id = fr.loadId.getOrElse("")
      val start = clock.nowMillis()
      @annotation.tailrec
      def loop(interval: Long): Either[Stop, LoaderJobState] =
        store(retrier(bulk.loadStatus(id, 1))) match {
          case Left(s) => Left(s)
          case Right(st) =>
            LoaderStatus.classify(st) match {
              case StatusClass.Continue =>
                if (clock.nowMillis() - start + interval > config.pollTimeoutMillis) {
                  endStep(fr, StepState.TimedOut, Some(st), Some("LOAD_TIMED_OUT")).left
                    .foreach(stepNotRecorded(s"file ${fr.p.index} (load $id) TIMED_OUT", _))
                  Left(Stop("LOAD_TIMED_OUT", s"$id still ${st.status.wire}; not cancelled"))
                } else {
                  sleeper.sleep(interval)
                  loop(math.min(interval * 2, config.pollMaxMillis))
                }
              case _ => Right(st)
            }
        }
      loop(config.pollInitialMillis).flatMap { st =>
        LoaderStatus.classify(st) match {
          case StatusClass.Succeeded =>
            count("filesLoaded")
            count("totalRecords", st.totalRecords)
            count("totalDuplicates", st.totalDuplicates)
            if (st.totalRecords != fr.p.file.records)
              warn(
                "TOTAL_RECORDS_MISMATCH",
                s"$id totalRecords ${st.totalRecords}, manifest records ${fr.p.file.records}"
              )
            if (firstLoad && st.totalDuplicates != 0L)
              warn("DUPLICATES_ON_FIRST_LOAD", s"$id totalDuplicates ${st.totalDuplicates}")
            endStep(fr, StepState.Succeeded, Some(st), None)
          case StatusClass.Retryable =>
            count("retryableStatuses")
            endStep(fr, StepState.Failed, Some(st), Some(st.status.wire)).flatMap { _ =>
              if (fr.submissions >= config.maxSubmissions)
                Left(Stop("RETRIES_EXHAUSTED", s"${fr.p.file.path}: last ${st.status.wire}"))
              else submit(fr).flatMap(_ => poll(fr))
            }
          case StatusClass.Failed(code) =>
            val errorCodes = st.errors.map(_.errorCode).distinct
            endStep(fr, StepState.Failed, Some(st), Some(code)).flatMap(_ =>
              Left(
                Stop(
                  code,
                  s"$id ${st.status.wire}" +
                    (if (errorCodes.isEmpty) "" else s"; errors ${errorCodes.mkString(", ")}")
                )
              )
            )
          case StatusClass.Continue => Left(Stop("INTERNAL", "unreachable"))
        }
      }
    }

    /** One count per label against the manifest records (section 3.2). */
    private def successCheck(plan: NeptuneLoadPlan): Either[Stop, Unit] = {
      val ref = StepRef.Task(Target, SuccessCheckTask)
      def advance(from: StepState, to: StepState, extra: Map[String, AttrValue]) =
        store(ledger.step(loadRunId, ref))
          .flatMap {
            case Some(s) => store(ledger.advanceStep(loadRunId, ref, from, to, s.version, extra))
            case None => Left(Stop("STEP_MISSING", SuccessCheckTask))
          }
          .map(tracked)
      val expected = plan.expectedCounts.toVector.sortBy(_._1)
      val counted = advance(StepState.Pending, StepState.Running, Map.empty).flatMap { _ =>
        expected.foldLeft[Either[Stop, Vector[(String, Long, Long)]]](Right(Vector.empty)) {
          case (acc, (label, want)) =>
            acc.flatMap { v =>
              store(
                CypherQueries
                  .count(label, graphRunId)
                  .flatMap(c => retrier(CypherQueries.run(graph, c)))
                  .flatMap(CypherQueries.decodeCount)
              ).map(got => v :+ (label, want, got))
            }
        }
      }
      counted match {
        case Left(stop) =>
          advance(
            StepState.Running,
            StepState.Failed,
            Map("lastError" -> AttrValue.S(stop.code))
          ).left
            .foreach(stepNotRecorded(s"$SuccessCheckTask FAILED", _))
          Left(stop)
        case Right(rows) =>
          count("elementsExpected", rows.map(_._2).sum)
          count("elementsCounted", rows.map(_._3).sum)
          val off = rows.filter((_, w, g) => w != g)
          if (off.isEmpty) advance(StepState.Running, StepState.Succeeded, Map.empty)
          else {
            val detail = off.map((l, w, g) => s"$l expected $w counted $g").mkString("; ")
            advance(
              StepState.Running,
              StepState.Failed,
              Map("lastError" -> AttrValue.S(s"ELEMENT_COUNT_MISMATCH: $detail"))
            ).left.foreach(stepNotRecorded(s"$SuccessCheckTask FAILED", _))
            Left(Stop("ELEMENT_COUNT_MISMATCH", detail))
          }
      }
    }

    /** A ledger step transition on a failure path that could not be written (R-P7 m1, m2). */
    private def stepNotRecorded(what: String, stop: Stop): Unit =
      issues += ReportIssue(
        IssueSeverity.Error,
        "STEP_NOT_RECORDED",
        s"the RunLedger step of $what was not recorded (${stop.code}: ${stop.detail}); the " +
          "report is the outcome of record"
      )

    /** Final transitions, ledger header and report; failed cleanup writes are issues (R-P7 m2). */
    private def finish(result: Either[Stop, Unit]): NeptuneLoadResult = {
      val abandon = LoadBook.abandonCommand(config.store, Slot, loadRunId, graphRunId)
      var occupantHeld = false
      result.left.foreach { stop =>
        issues += IssueCodes.issue(IssueSeverity.Error, stop.code, stop.detail)
        if (claimed && !stop.holderLost) {
          registry.markFailed(config.store, Slot, loadRunId) match {
            case Right(t) => tracked(t)
            case Left(e) =>
              occupantHeld = true
              issues += ReportIssue(
                IssueSeverity.Error,
                "OCCUPANT_NOT_RELEASED",
                LoadBook.occupantDetail(
                  config.store,
                  Slot,
                  loadRunId,
                  graphRunId,
                  LoadBook.cause(e)
                )
              )
          }
          recordOutcome(RegistryRunState.Failed).left.foreach { s =>
            issues += ReportIssue(
              IssueSeverity.Error,
              "RUN_OUTCOME_NOT_RECORDED",
              LoadBook.runOutcomeDetail(
                config.store,
                graphRunId,
                RegistryRunState.Failed,
                s"${s.code}: ${s.detail}",
                if (occupantHeld) s"run $abandon, then rerun the load of the same graph run"
                else LoadBook.RetryStep
              )
            )
          }
        }
      }
      val outcome = if (result.isRight) LoadOutcome.Succeeded else LoadOutcome.Failed
      val endedAt = now()
      val rej = rejected.result()
      count("rejectedRecords", rej.size.toLong)
      if (ledgerStarted)
        LoadBook
          .finishLedger(
            ledger,
            loadRunId,
            if (result.isRight) RunState.Succeeded else RunState.Failed,
            endedAt,
            counters.toMap,
            tracked
          )
          .left
          .foreach { e =>
            issues += ReportIssue(
              if (result.isLeft) IssueSeverity.Error else IssueSeverity.Warning,
              "LEDGER_NOT_FINISHED",
              LoadBook.ledgerDetail(
                loadRunId,
                e,
                if (result.isLeft) s"check with status; if the graph is still LOADING, run $abandon"
                else
                  "none for the graph (LOADED); a same-run retry treats the invocation as " +
                    "unfinished and adopts its recorded loads"
              )
            )
          }
      val report = LoadReport(
        schemaVersion = LoadReport.SchemaVersion,
        layoutVersion = StorageLayout.Version,
        loadRunId = loadRunId,
        graphRunId = graphRunId,
        target = Target,
        manifestUri = read.uri,
        manifestSha256 = read.sha256,
        outcome = outcome,
        startedAt = startedAt,
        endedAt = endedAt,
        counters = counters.toMap,
        rejectedRecords = rej.size.toLong,
        issues = issues.result(),
        parameters = config.parameters,
        provenanceIds = IdEncoding.sortedDistinct(m.provenance.sourceRecordIds :+ graphRunId)
      )
      val written = writeReport(report, rej)
      NeptuneLoadResult(
        outcome,
        result.left.toOption.map(_.code),
        result.left.toOption.fold("")(_.detail),
        Some(report),
        written.toOption,
        rej,
        loadIds.result(),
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

    private def writeReport(
        report: LoadReport,
        rej: Vector[RejectedRecord]
    ): Either[String, String] =
      for {
        _ <- LoadReport.errors(report) match {
          case Vector() => Right(())
          case es => Left(s"REPORT_INVALID: ${es.mkString("; ")}")
        }
        _ <-
          if (rej.isEmpty) Right("")
          else
            put(
              StorageLayout.rejectedRecords(config.storeRoot, Target, graphRunId, loadRunId),
              rej.map(r => RejectedRecord.toLine(r) + "\n").mkString
            )
        u <- put(
          StorageLayout.loadReport(config.storeRoot, Target, graphRunId, loadRunId),
          LoadReport.toJson(report)
        )
      } yield u
  }
}

object NeptuneLoader {

  /** The success-check task step name (section 4.1 `STEP#NEPTUNE#TASK#success-check`). */
  val SuccessCheckTask: String = "success-check"

  /**
   * `StartLoaderJob` outcomes that may have started a load (section 3.1): never resubmitted blind.
   */
  val AmbiguousClasses: Set[ErrorClass] =
    Set(ErrorClass.NeptuneLoadAmbiguous, ErrorClass.ServerError, ErrorClass.Timeout)

  /**
   * Step states of a finished earlier invocation whose recorded loads a same-run retry may adopt
   * (R-P7 m1): the load may still run (`TIMED_OUT`, `RUNNING`) or have completed after the step was
   * written (`FAILED` after a retryable status is checked again).
   */
  val AdoptableStepStates: Set[StepState] =
    Set(StepState.TimedOut, StepState.Failed, StepState.Running)

  /** Why a target stopped; `holderLost` means the occupant is no longer this invocation's. */
  final case class Stop(code: String, detail: String, holderLost: Boolean = false)

  /** The first error page as canonical JSON (section 4.1 `neptuneErrors`). */
  def errorsJson(errors: Vector[LoadErrorDetail]): String =
    Json.canonicalLine[ujson.Value](
      ujson.Arr.from(
        errors.map(e =>
          ujson.Obj(
            "errorCode" -> e.errorCode,
            "errorMessage" -> e.errorMessage,
            "fileName" -> e.fileName
          )
        )
      )
    )
}
