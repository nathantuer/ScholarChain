package scholarchain.services.app

import java.time.Instant
import java.util.concurrent.{
  CountDownLatch,
  ExecutionException,
  Executors,
  FutureTask,
  ScheduledExecutorService,
  TimeUnit,
  TimeoutException
}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicReference}

import scala.util.control.NonFatal

import scholarchain.core.model.{JobError, JobRecord}
import scholarchain.rag.runtime.{QueryRequestError, RequestResult}
import scholarchain.services.http.{ApiError, ErrorCatalog}
import scholarchain.storage.ports.StoreError
import scholarchain.storage.repo.{ClaimPass, JobWrite, Jobs, RecoveryPass}

/**
 * Settings of the asynchronous worker (SERVICES.md section 6, `scholarchain.services.worker`).
 *
 * @param pollMillis
 *   the sleep after an idle step; doubled per further idle step up to `maxPollMillis`.
 * @param claimPageSize
 *   hints read per `claimStep` and `recoveryStep` page (1..1,000; STORAGE.md section 18.2).
 * @param jobTimeoutMillis
 *   the deadline of one job run; after it the run is interrupted.
 * @param progressMillis
 *   how often the heartbeat writes a changed stage.
 * @param renewMillis
 *   how often the heartbeat renews the lease (below the lease, `JobSettings.leaseMillis`).
 * @param finalWriteAttempts
 *   attempts of the final `succeed` or `fail` write before the job is left to lease recovery.
 */
final case class WorkerSettings(
    pollMillis: Long,
    maxPollMillis: Long,
    claimPageSize: Int,
    jobTimeoutMillis: Long,
    progressMillis: Long,
    renewMillis: Long,
    finalWriteAttempts: Int
) {
  require(pollMillis >= 1L && maxPollMillis >= pollMillis, "poll intervals must be positive")
  require(claimPageSize >= 1 && claimPageSize <= 1000, "claimPageSize must be in 1..1000")
  require(jobTimeoutMillis >= 1L, "jobTimeoutMillis must be positive")
  require(progressMillis >= 1L && renewMillis >= progressMillis, "progress <= renew interval")
  require(finalWriteAttempts >= 1 && finalWriteAttempts <= 10, "finalWriteAttempts in 1..10")
}

object WorkerSettings {
  val Default: WorkerSettings = WorkerSettings(1000L, 10000L, 10, 120000L, 500L, 20000L, 3)
}

/** What a worker did with a claimed job. */
enum Processed {

  /** `SUCCEEDED` with the answer. */
  case Succeeded

  /** `FAILED` with a typed error. */
  case Failed

  /**
   * A retryable failure below the attempt bound: the lease is not renewed, so lease-expiry recovery
   * queues the job again (bounded by `JobRecord.MaxAttempts`).
   */
  case Released

  /** The lease was lost to another writer (expiry recovery); nothing more was written. */
  case Lost

  /** The final write failed after every attempt; lease-expiry recovery takes the job back. */
  case Unrecorded
}

/**
 * The asynchronous query worker (decision D10-D4; STORAGE.md section 18.2 "Cursor policy").
 *
 * One [[step]]: one `recoveryStep` page per bucket (lease-expiry recovery), then `claimStep` per
 * bucket, round-robin, until one job is claimed; the claimed job is run to completion. The worker
 * keeps the `ClaimPass` and `RecoveryPass` each step returns. [[run]] repeats steps until [[stop]],
 * sleeping `pollMillis` (backing off to `maxPollMillis`) after an idle step: no unbounded polling,
 * and every store call reads one bounded page.
 *
 * While a job runs, a heartbeat writes the stage reported by the rag progress callback and renews
 * the lease. The callback itself only sets a reference, so it never blocks the run (review MIN-3).
 * One worker instance runs one job at a time; scale out with more workers: conditional claims make
 * two workers never run one claimed job together.
 */
final class QueryWorker(
    jobs: Jobs,
    runner: QueryRunner,
    settings: WorkerSettings,
    buckets: Int,
    val owner: String,
    now: () => Instant,
    log: String => Unit,
    metrics: Option[ServiceMetrics] = None
) {
  require(buckets >= 1 && buckets <= 64, "buckets must be in 1..64")

  private val claimPasses = Array.tabulate(buckets)(ClaimPass.start)
  private val recoveryPasses = Array.tabulate(buckets)(b => RecoveryPass.start(b))
  private var nextBucket = 0
  private val stopLatch = new CountDownLatch(1)
  private val heartbeats: ScheduledExecutorService =
    Executors.newSingleThreadScheduledExecutor { r =>
      val t = new Thread(r, s"worker-heartbeat-$owner")
      t.setDaemon(true)
      t
    }

  /** One bounded step; the claimed job's ID and what was done with it, if a job was claimed. */
  def step(): Option[(String, Processed)] = {
    (0 until buckets).foreach { b =>
      jobs.recoveryStep(recoveryPasses(b), settings.claimPageSize, now()) match {
        case Right((changed, p)) =>
          recoveryPasses(b) = p
          changed.foreach { j =>
            metrics.foreach(_.workerRecovered(j.state.wire))
            log(s"worker recovered job=${j.jobId} state=${j.state.wire}")
          }
        case Left(e) =>
          metrics.foreach(_.workerStepFailed("recovery"))
          log(s"worker recovery step failed code=${e.code}")
      }
    }
    var i = 0
    var out: Option[(String, Processed)] = None
    while (i < buckets && out.isEmpty) {
      val b = (nextBucket + i) % buckets
      jobs.claimStep(claimPasses(b), settings.claimPageSize, owner, now()) match {
        case Right((Some(j), p)) =>
          claimPasses(b) = p
          nextBucket = (b + 1) % buckets
          metrics.foreach(_.workerClaimed())
          val processed = process(j)
          metrics.foreach(_.workerProcessed(processed))
          out = Some(j.jobId -> processed)
        case Right((None, p)) => claimPasses(b) = p
        case Left(e) =>
          metrics.foreach(_.workerStepFailed("claim"))
          log(s"worker claim step failed code=${e.code}")
      }
      i += 1
    }
    out
  }

  /** Runs steps until [[stop]]; sleeps with backoff after idle steps. */
  def run(): Unit = {
    var idle = 0
    while (stopLatch.getCount > 0L) {
      val worked =
        try step().isDefined
        catch {
          case NonFatal(_) =>
            log("worker step failed unexpectedly")
            false
        }
      if (worked) idle = 0
      else {
        val wait = math.min(settings.maxPollMillis, settings.pollMillis << math.min(idle, 16))
        idle += 1
        stopLatch.await(wait, TimeUnit.MILLISECONDS)
      }
    }
  }

  def stop(): Unit = {
    stopLatch.countDown()
    heartbeats.shutdownNow()
    ()
  }

  // ---------------------------------------------------------------------------------------------
  // One job.
  // ---------------------------------------------------------------------------------------------

  private final class Lease(job: JobRecord) {
    val lock = new Object
    var current: JobRecord = job
    var writtenStage: Option[String] = job.stage
    var lastRenew: Instant = now()
    val lost = new AtomicBoolean(false)
    val stage = new AtomicReference[Option[String]](None)

    def write(r: Either[StoreError, JobWrite]): Boolean = r match {
      case Right(JobWrite.Applied(j, _)) => current = j; true
      case Right(JobWrite.Conflict(reason, _)) =>
        lost.set(true)
        log(s"worker lost job=${current.jobId} reason=$reason")
        false
      case Left(e) =>
        log(s"worker heartbeat write failed job=${current.jobId} code=${e.code}")
        false
    }

    def tick(): Unit = lock.synchronized {
      try {
        if (!lost.get) {
          stage.get.filter(s => !writtenStage.contains(s)).foreach { s =>
            if (write(jobs.updateStage(current, owner, s, now()))) writtenStage = Some(s)
          }
          val t = now()
          if (!lost.get && !t.isBefore(lastRenew.plusMillis(settings.renewMillis))) {
            if (write(jobs.renew(current, owner, t))) lastRenew = t
          }
        }
      } catch { case NonFatal(_) => log(s"worker heartbeat failed job=${current.jobId}") }
    }
  }

  private type RunOutcome = Either[ApiError, Either[QueryRequestError, RequestResult]]

  private def runBounded(job: JobRecord, lease: Lease): RunOutcome = {
    val task = new FutureTask[Either[QueryRequestError, RequestResult]](() =>
      runner.run(job.request, job.jobId, s => lease.stage.set(Some(s)))
    )
    val t = new Thread(task, s"job-run-${job.jobId}")
    t.setDaemon(true)
    t.start()
    try Right(task.get(settings.jobTimeoutMillis, TimeUnit.MILLISECONDS))
    catch {
      case _: TimeoutException =>
        task.cancel(true)
        Left(ErrorCatalog("WORKFLOW_TIMEOUT"))
      case _: ExecutionException => Left(ErrorCatalog("INTERNAL_ERROR"))
    }
  }

  private def process(job: JobRecord): Processed = {
    val lease = new Lease(job)
    val beat = heartbeats.scheduleWithFixedDelay(
      () => lease.tick(),
      settings.progressMillis,
      settings.progressMillis,
      TimeUnit.MILLISECONDS
    )
    val outcome = runBounded(job, lease)
    beat.cancel(false)
    lease.lock.synchronized {
      if (lease.lost.get) Processed.Lost
      else
        outcome match {
          case Right(Right(rr)) => finish(lease, Right(rr.result.answer.answerId))
          case Right(Left(QueryRequestError.Rejected(rs))) =>
            finish(lease, Left(QueryWorker.rejectionError(ErrorMapping.rejected(rs))))
          case Right(Left(QueryRequestError.Failed(e))) => failure(lease, ErrorMapping.runtime(e))
          case Left(api) => failure(lease, api)
        }
    }
  }

  private def failure(lease: Lease, api: ApiError): Processed =
    if (api.retryable && lease.current.attempts < JobRecord.MaxAttempts) {
      log(s"worker released job=${lease.current.jobId} code=${api.code} for lease recovery")
      Processed.Released
    } else finish(lease, Left(JobError(api.code, api.message, api.retryable)))

  /** The final write (bounded attempts): `SUCCEEDED` with the answer, or `FAILED`. */
  private def finish(lease: Lease, result: Either[JobError, String]): Processed = {
    @annotation.tailrec
    def attempt(n: Int): Processed = {
      val w = result match {
        case Right(answerId) => jobs.succeed(lease.current, owner, answerId, now())
        case Left(error) => jobs.fail(lease.current, owner, error, now())
      }
      w match {
        case Right(JobWrite.Applied(j, _)) =>
          lease.current = j
          if (result.isRight) Processed.Succeeded else Processed.Failed
        case Right(JobWrite.Conflict(reason, _)) =>
          log(s"worker final write refused job=${lease.current.jobId} reason=$reason")
          Processed.Lost
        case Left(e) if n < settings.finalWriteAttempts =>
          log(s"worker final write failed job=${lease.current.jobId} code=${e.code}; retrying")
          attempt(n + 1)
        case Left(e) =>
          log(s"worker final write failed job=${lease.current.jobId} code=${e.code}; left")
          Processed.Unrecorded
      }
    }
    attempt(1)
  }
}

object QueryWorker {

  /**
   * The job error of a 422 constraint rejection: the catalog's fixed text and the rejected field
   * paths (fixed paths only), within the 500-character `JobError.message` bound.
   */
  def rejectionError(e: ApiError): JobError = {
    val head = e.message + JobsApi.FieldsMarker
    val fields = e.fields.map(_.field).distinct
    val kept = fields.inits
      .find(fs => (head + fs.mkString(", ") + ".").length <= 500)
      .getOrElse(Vector.empty)
    val message = if (kept.isEmpty) e.message else head + kept.mkString(", ") + "."
    JobError(e.code, message, e.retryable)
  }
}
