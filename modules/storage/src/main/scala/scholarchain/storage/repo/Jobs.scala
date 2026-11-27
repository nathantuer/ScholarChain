package scholarchain.storage.repo

import java.time.Instant
import java.time.temporal.ChronoUnit

import scholarchain.core.ids.IdKind
import scholarchain.core.json.Json
import scholarchain.core.model.{JobError, JobRecord, JobStages, JobState}
import scholarchain.core.validation.ApiValidators
import scholarchain.core.validation.ApiValidators.given
import scholarchain.storage.ports.*

/**
 * Settings of [[Jobs]] (STORAGE.md section 18.2). `buckets`: queue partitions per kind (1..64);
 * `leaseMillis`: the lease a claim or renewal grants (1 s..15 min); `hintRetentionSeconds`: the
 * `expiresAt` of queue hints (at least one day); `skewAllowanceMillis`: how far before the start of
 * its last complete pass a recovery pass begins (1 s..1 h, default 5 min). It must be at least
 * twice the largest clock difference between job writers and recovery workers (section 18.2,
 * "Cursor policy").
 */
final case class JobSettings(
    buckets: Int,
    leaseMillis: Long,
    hintRetentionSeconds: Long,
    skewAllowanceMillis: Long = JobSettings.DefaultSkewAllowanceMillis
)

object JobSettings {
  val DefaultSkewAllowanceMillis: Long = 300000L

  val Default: JobSettings = JobSettings(4, 60000L, 14L * 24 * 3600)

  def validated(s: JobSettings): Either[StoreError, JobSettings] =
    if (s.buckets < 1 || s.buckets > 64)
      Left(StoreError.validation("INVALID_SETTINGS", s"buckets ${s.buckets} is outside 1..64"))
    else if (s.leaseMillis < 1000L || s.leaseMillis > 900000L)
      Left(
        StoreError
          .validation("INVALID_SETTINGS", s"leaseMillis ${s.leaseMillis} is outside 1..900 s")
      )
    else if (s.hintRetentionSeconds < 86400L)
      Left(StoreError.validation("INVALID_SETTINGS", "hintRetentionSeconds is below one day"))
    else if (s.skewAllowanceMillis < 1000L || s.skewAllowanceMillis > 3600000L)
      Left(
        StoreError.validation(
          "INVALID_SETTINGS",
          s"skewAllowanceMillis ${s.skewAllowanceMillis} is outside 1 s..1 h"
        )
      )
    else Right(s)
}

/**
 * Where a worker continues reading one queue partition: the bucket and the sort key of the last
 * hint it processed (`None`: from the start). Workers keep one cursor per bucket (section 18.2).
 */
final case class JobQueueCursor(bucket: Int, afterSk: Option[String])

/** Outcome of a conditional job write. */
enum JobWrite {

  /** The write was applied; `ambiguous` as in [[Tracked]]. */
  case Applied(job: JobRecord, ambiguous: Boolean)

  /**
   * Refused without a write: `reason` is `VERSION_CONFLICT` (the stored job is not the caller's
   * `prev`), `JOB_NOT_FOUND`, `NOT_QUEUED`, `NOT_RUNNING`, `NOT_LEASE_OWNER`, `LEASE_EXPIRED` or
   * `LEASE_NOT_EXPIRED`. `current` is the stored job when it was read.
   */
  case Conflict(reason: String, current: Option[JobRecord])
}

/** Outcome of [[Jobs.claimNext]]. */
enum ClaimNext {

  /** This worker holds `job`; continue the bucket from `cursor`. */
  case Claimed(job: JobRecord, cursor: JobQueueCursor)

  /** No job claimed from this page; `morePages` when the partition continues after `cursor`. */
  case NoClaim(cursor: JobQueueCursor, morePages: Boolean)
}

/**
 * One page of lease-expiry recovery: the jobs changed (now `QUEUED` or `FAILED`), the cursor, and
 * whether later hints may still need recovery (`morePages`; false once an unexpired lease is met).
 */
final case class RecoveryPage(
    changed: Vector[JobRecord],
    cursor: JobQueueCursor,
    morePages: Boolean
)

/**
 * A worker's claim pass over one bucket (STORAGE.md section 18.2, "Cursor policy"): the cursor and
 * the number of passes completed. A pass starts at the beginning of the queue partition and ends
 * when a page reports no more pages; the next pass then starts at the beginning again, so a hint
 * written behind the cursor (late, or from a skewed clock) is read by the next pass.
 */
final case class ClaimPass(cursor: JobQueueCursor, completedPasses: Long)

object ClaimPass {
  def start(bucket: Int): ClaimPass = ClaimPass(JobQueueCursor(bucket, None), 0L)
}

/**
 * A worker's recovery pass over one bucket's lease partition (section 18.2, "Cursor policy").
 * `startedAt`: the `now` of the first page of the current pass; `lowWater`: the `startedAt` of the
 * last complete pass. A pass starts at `lowWater - skewAllowanceMillis` (as an `ExclusiveStartKey`
 * that names no hint, `[U]`), or at the beginning when there is no low water or `useFloor` is
 * false, and ends at the first unexpired hint or at the end of the partition.
 */
final case class RecoveryPass(
    cursor: JobQueueCursor,
    startedAt: Option[Instant],
    lowWater: Option[Instant],
    completedPasses: Long,
    useFloor: Boolean
)

object RecoveryPass {

  /** A first pass from the beginning of the partition (a worker that has no low water). */
  def start(bucket: Int, useFloor: Boolean = true): RecoveryPass =
    RecoveryPass(JobQueueCursor(bucket, None), None, None, 0L, useFloor)
}

/**
 * Asynchronous jobs (core `JobRecord`, CONTRACTS.md section 5.18; decision D10-D4; STORAGE.md
 * section 18.2), stored in the existing `QuerySession` table through the `KeyValueTable` port only.
 *
 *   - Job item: `pk` `JOB#<run1:…>`, `sk` `JOB`; the authoritative record. Every write is
 *     conditional on the stored `version`, `state` and `contentSha256` equal to the caller's
 *     `prev`, so two writers can never both win; the loser gets [[JobWrite.Conflict]].
 *   - Queue hints (`JOBQ#QUEUED#<bb>`) and lease hints (`JOBQ#LEASE#<bb>`): small items written
 *     with the job, sorted by time, that let workers find queued and expired jobs with one bounded
 *     `Query` page and no `Scan` or index. A hint is only a pointer: every decision is taken on the
 *     job item. Hints are never deleted (the port has no delete); a hint whose job has moved on is
 *     skipped, and `expiresAt` lets TTL remove it once enabled.
 *
 * Every transition is checked with `ApiValidators.jobUpdate(prev, next)` and the record validator
 * before anything is written.
 */
final class Jobs(ops: KeyValueOps, itemThresholdBytes: Long, settings: JobSettings) {

  import Jobs.*

  require(JobSettings.validated(settings).isRight, "invalid JobSettings")

  // ---------------------------------------------------------------------------------------------
  // Items.
  // ---------------------------------------------------------------------------------------------

  private def jobItem(j: JobRecord): Either[StoreError, Item] = {
    val json = Json.canonical(j)
    ItemCodec.checkSize(
      ItemCodec.common(
        key(j.jobId),
        json,
        j.schemaVersion,
        j.jobId,
        j.provenance.sourceRecordIds
      ) ++
        Map(
          "itemType" -> AttrValue.S(JobItemType),
          Attr.State -> AttrValue.S(j.state.wire),
          Attr.Version -> ItemCodec.num(j.version),
          "attempts" -> ItemCodec.num(j.attempts.toLong),
          "queryId" -> AttrValue.S(j.queryId),
          "updatedAt" -> AttrValue.S(j.updatedAt)
        ),
      itemThresholdBytes
    )
  }

  /** The bucket of a job: the first 28 bits of SHA-256(jobId) modulo `buckets`. */
  def bucketOf(jobId: String): Int =
    Integer.parseInt(ItemCodec.sha256(jobId).take(7), 16) % settings.buckets

  private def bucketText(b: Int): String = f"$b%02d"

  def queuePk(bucket: Int): String = QueuePrefix + bucketText(bucket)
  def leasePk(bucket: Int): String = LeasePrefix + bucketText(bucket)

  private def hint(
      pk: String,
      at: Instant,
      j: JobRecord,
      itemType: String,
      extra: Item
  ): Item =
    ItemCodec.key(ItemKey(pk, s"${RecordItems.sortableMillis(at)}#${j.jobId}#${j.attempts}")) ++
      Map(
        "itemType" -> AttrValue.S(itemType),
        "jobId" -> AttrValue.S(j.jobId),
        "attempts" -> ItemCodec.num(j.attempts.toLong),
        QuerySessions.ExpiresAt -> ItemCodec.num(
          at.getEpochSecond + settings.hintRetentionSeconds
        )
      ) ++ extra

  /** The queue hint of a `QUEUED` job: keyed by its `updatedAt` (deterministic, re-puttable). */
  private def queueHint(j: JobRecord): Either[StoreError, Item] =
    RecordItems
      .instant("updatedAt", j.updatedAt)
      .map(at => hint(queuePk(bucketOf(j.jobId)), at, j, QueueHintType, Map.empty))

  /** The lease hint of a `RUNNING` job: keyed by its lease expiry. */
  private def leaseHint(j: JobRecord): Either[StoreError, Item] =
    for {
      e <- j.leaseExpiresAt.toRight(StoreError.validation("INVALID_RECORD", "no lease"))
      at <- RecordItems.instant("leaseExpiresAt", e)
    } yield hint(
      leasePk(bucketOf(j.jobId)),
      at,
      j,
      LeaseHintType,
      Map("leaseExpiresAt" -> AttrValue.S(e))
    )

  /** An unconditioned put of a hint (idempotent: the same hint has the same key and content). */
  private def putHint(item: Item): Either[StoreError, Unit] =
    ItemCodec
      .checkSize(item, itemThresholdBytes)
      .flatMap(i => ops.retrier(ops.table.put(i, None)))
      .map(_ => ())

  // ---------------------------------------------------------------------------------------------
  // Create and read.
  // ---------------------------------------------------------------------------------------------

  /**
   * Creates a `QUEUED` job (version 1, attempts 0): first its queue hint, then the conditional put
   * of the job (`attribute_not_exists(pk)`). Hint first (review MAJ-3): a failure or crash between
   * the two writes leaves only a hint whose job is absent, which `claimNext` passes over; it can
   * never leave a `QUEUED` job without a hint. `Created`: new; `Unchanged`: the same job already
   * exists (an idempotent retry; the hint was put again); `Conflict`: another record holds the job
   * ID and the job item was not written (the hint names that ID and attempts 0, so at most it
   * points at the other record, which `claimNext` checks like any job).
   */
  def create(j: JobRecord): Either[StoreError, Tracked[IdempotentOutcome]] =
    if (j.state != JobState.Queued || j.version != 1L || j.attempts != 0)
      Left(
        StoreError.validation(
          "INVALID_JOB_TRANSITION",
          "a job is created QUEUED with version 1 and attempts 0"
        )
      )
    else
      for {
        _ <- RecordItems.validated(j)
        item <- jobItem(j)
        hintItem <- queueHint(j)
        _ <- putHint(hintItem)
        out <- ops.putIdempotent(item)
      } yield out

  /** The job, read strongly consistent, hash-checked and validated; `None` when absent. */
  def get(jobId: String): Either[StoreError, Option[JobRecord]] =
    RecordItems.requireId("INVALID_JOB_ID", IdKind.Run, jobId).flatMap { _ =>
      ops.get(key(jobId), consistent = true).flatMap {
        case None => Right(None)
        case Some(i) =>
          RecordItems.decode[JobRecord](i).flatMap { j =>
            if (j.jobId == jobId) Right(Some(j))
            else Left(RecordItems.corrupt("the job item names another job"))
          }
      }
    }

  // ---------------------------------------------------------------------------------------------
  // Transitions.
  // ---------------------------------------------------------------------------------------------

  private def at(now: Instant, prev: JobRecord): Either[StoreError, Instant] =
    RecordItems.instant("updatedAt", prev.updatedAt).map { u =>
      val n = now.truncatedTo(ChronoUnit.MILLIS)
      if (n.isBefore(u)) u else n
    }

  private def leaseOf(prev: JobRecord): Either[StoreError, Instant] =
    prev.leaseExpiresAt
      .toRight(RecordItems.corrupt("a RUNNING job without a lease"))
      .flatMap(RecordItems.instant("leaseExpiresAt", _))

  /**
   * Validates `next` and the change, then applies it with one conditional `UpdateItem` on `prev`'s
   * `version`, `state` and `contentSha256`; a refused condition is `Conflict(VERSION_CONFLICT)`
   * with the stored job read back (section 4: an ambiguous retry that already holds `next` counts
   * as applied).
   */
  private def write(prev: JobRecord, next: JobRecord): Either[StoreError, JobWrite] = {
    val change = ApiValidators.jobUpdate(prev, next)
    if (change.nonEmpty)
      Left(
        StoreError.validation("INVALID_JOB_TRANSITION", change.map(_.toString).mkString("; "))
      )
    else
      for {
        _ <- RecordItems.validated(next)
        item <- jobItem(next)
        nextHash = ItemCodec.sha256(Json.canonical(next))
        condition = Condition.And(
          Vector(
            Condition.Equals(Attr.Version, ItemCodec.num(prev.version)),
            Condition.Equals(Attr.State, AttrValue.S(prev.state.wire)),
            Condition.Equals(
              Attr.ContentSha256,
              AttrValue.S(ItemCodec.sha256(Json.canonical(prev)))
            )
          )
        )
        set = item -- Set(ItemKey.Pk, ItemKey.Sk)
        out <- ops.updateWithReadBack(
          key(prev.jobId),
          condition,
          set,
          Set.empty,
          i => i.get(Attr.ContentSha256).contains(AttrValue.S(nextHash))
        )
        result <- out.value match {
          case UpdateOutcome.Applied => Right(JobWrite.Applied(next, out.ambiguous))
          case UpdateOutcome.Refused(None) => Right(JobWrite.Conflict("JOB_NOT_FOUND", None))
          case UpdateOutcome.Refused(Some(i)) =>
            RecordItems
              .decode[JobRecord](i)
              .map(c => JobWrite.Conflict("VERSION_CONFLICT", Some(c)))
        }
      } yield result
  }

  private def owned(
      prev: JobRecord,
      owner: String,
      now: Instant,
      leaseMustHold: Boolean
  ): Either[StoreError, Option[JobWrite]] =
    if (prev.state != JobState.Running) Right(Some(JobWrite.Conflict("NOT_RUNNING", Some(prev))))
    else if (!prev.leaseOwner.contains(owner))
      Right(Some(JobWrite.Conflict("NOT_LEASE_OWNER", Some(prev))))
    else if (leaseMustHold)
      leaseOf(prev)
        .map(l => Option.when(!now.isBefore(l))(JobWrite.Conflict("LEASE_EXPIRED", Some(prev))))
    else Right(None)

  /**
   * Claims a `QUEUED` job for `owner`: `RUNNING`, a lease of `leaseMillis`, attempts + 1, version +
   * 1, in one conditional update on `prev`. The lease hint is written first, so a claimed job is
   * always findable by recovery; a lost claim leaves only a dead hint. Two claimers of one `prev`:
   * exactly one is `Applied`, the other `Conflict(VERSION_CONFLICT)`.
   */
  def claim(prev: JobRecord, owner: String, now: Instant): Either[StoreError, JobWrite] =
    if (prev.state != JobState.Queued) Right(JobWrite.Conflict("NOT_QUEUED", Some(prev)))
    else
      for {
        t <- at(now, prev)
        next = prev.copy(
          state = JobState.Running,
          stage = None,
          updatedAt = t.toString,
          attempts = prev.attempts + 1,
          leaseOwner = Some(owner),
          leaseExpiresAt = Some(t.plusMillis(settings.leaseMillis).toString),
          version = prev.version + 1
        )
        _ <- RecordItems.validated(next)
        h <- leaseHint(next)
        _ <- putHint(h)
        w <- write(prev, next)
      } yield w

  /** Renews the lease of a `RUNNING` job by its owner, before expiry (new lease hint first). */
  def renew(prev: JobRecord, owner: String, now: Instant): Either[StoreError, JobWrite] =
    owned(prev, owner, now, leaseMustHold = true).flatMap {
      case Some(c) => Right(c)
      case None =>
        for {
          t <- at(now, prev)
          next = prev.copy(
            updatedAt = t.toString,
            leaseExpiresAt = Some(t.plusMillis(settings.leaseMillis).toString),
            version = prev.version + 1
          )
          _ <- RecordItems.validated(next)
          h <- leaseHint(next)
          _ <- putHint(h)
          w <- write(prev, next)
        } yield w
    }

  /** Records the current stage (one of `JobStages.All`) by the owner, before expiry. */
  def updateStage(
      prev: JobRecord,
      owner: String,
      stage: String,
      now: Instant
  ): Either[StoreError, JobWrite] =
    if (!JobStages.All.contains(stage))
      Left(StoreError.validation("INVALID_STAGE", "the stage is not one of JobStages.All"))
    else
      owned(prev, owner, now, leaseMustHold = true).flatMap {
        case Some(c) => Right(c)
        case None =>
          at(now, prev).flatMap(t =>
            write(
              prev,
              prev.copy(stage = Some(stage), updatedAt = t.toString, version = prev.version + 1)
            )
          )
      }

  /** `SUCCEEDED` with the answer (`an1:`), by the lease owner. */
  def succeed(
      prev: JobRecord,
      owner: String,
      answerId: String,
      now: Instant
  ): Either[StoreError, JobWrite] =
    owned(prev, owner, now, leaseMustHold = false).flatMap {
      case Some(c) => Right(c)
      case None =>
        at(now, prev).flatMap(t =>
          write(
            prev,
            prev.copy(
              state = JobState.Succeeded,
              updatedAt = t.toString,
              leaseOwner = None,
              leaseExpiresAt = None,
              answerId = Some(answerId),
              version = prev.version + 1
            )
          )
        )
    }

  /**
   * `FAILED` with `error`, by the lease owner. The message must be fixed text chosen by the failing
   * code, never user input (CONTRACTS.md section 5.18; validation checks only its shape).
   */
  def fail(
      prev: JobRecord,
      owner: String,
      error: JobError,
      now: Instant
  ): Either[StoreError, JobWrite] =
    owned(prev, owner, now, leaseMustHold = false).flatMap {
      case Some(c) => Right(c)
      case None =>
        at(now, prev).flatMap(t =>
          write(
            prev,
            prev.copy(
              state = JobState.Failed,
              updatedAt = t.toString,
              leaseOwner = None,
              leaseExpiresAt = None,
              error = Some(error),
              version = prev.version + 1
            )
          )
        )
    }

  /**
   * Lease-expiry recovery of an abandoned `RUNNING` job: back to `QUEUED` (lease and stage cleared,
   * attempts kept) while attempts are below `JobRecord.MaxAttempts`, its queue hint written first
   * (a failure between the writes leaves a hint whose job is still `RUNNING`, which `claimNext`
   * passes over, and the lease hint stays live for the next recovery pass); at the limit `FAILED`
   * with `ATTEMPTS_EXHAUSTED`. A lease that has not expired is `Conflict(LEASE_NOT_EXPIRED)`.
   */
  def recover(prev: JobRecord, now: Instant): Either[StoreError, JobWrite] =
    if (prev.state != JobState.Running) Right(JobWrite.Conflict("NOT_RUNNING", Some(prev)))
    else
      leaseOf(prev).flatMap { lease =>
        if (now.isBefore(lease)) Right(JobWrite.Conflict("LEASE_NOT_EXPIRED", Some(prev)))
        else
          at(now, prev).flatMap { t0 =>
            val t = if (t0.isBefore(lease)) lease else t0
            val base = prev.copy(
              updatedAt = t.toString,
              leaseOwner = None,
              leaseExpiresAt = None,
              version = prev.version + 1
            )
            if (prev.attempts < JobRecord.MaxAttempts) {
              val next = base.copy(state = JobState.Queued, stage = None)
              val change = ApiValidators.jobUpdate(prev, next)
              for {
                _ <-
                  if (change.isEmpty) Right(())
                  else
                    Left(
                      StoreError.validation(
                        "INVALID_JOB_TRANSITION",
                        change.map(_.toString).mkString("; ")
                      )
                    )
                _ <- RecordItems.validated(next)
                h <- queueHint(next)
                _ <- putHint(h)
                w <- write(prev, next)
              } yield w
            } else
              write(
                prev,
                base.copy(
                  state = JobState.Failed,
                  error = Some(JobError(JobRecord.AttemptsExhaustedCode, ExhaustedMessage, false))
                )
              )
          }
      }

  // ---------------------------------------------------------------------------------------------
  // Finding work: one bounded page per call, no Scan.
  // ---------------------------------------------------------------------------------------------

  private def page(
      pk: String,
      cursor: JobQueueCursor,
      limit: Int
  ): Either[StoreError, QueryPage] =
    if (limit < 1 || limit > 1000)
      Left(StoreError.validation("INVALID_LIMIT", s"limit $limit is outside 1..1000"))
    else if (cursor.bucket < 0 || cursor.bucket >= settings.buckets)
      Left(
        StoreError.validation(
          "INVALID_BUCKET",
          s"bucket ${cursor.bucket} is outside 0..${settings.buckets - 1}"
        )
      )
    else
      ops.retrier(
        ops.table.query(pk, None, limit, cursor.afterSk.map(ItemKey(pk, _)), consistent = true)
      )

  private def hintFields(h: Item): Either[StoreError, (String, String, Long)] =
    for {
      k <- ItemKey.of(h).toRight(RecordItems.corrupt("a hint without pk and sk"))
      j <- ItemRead.s(h, "jobId")
      a <- ItemRead.n(h, "attempts")
    } yield (k.sk, j, a)

  /**
   * Reads one page (at most `limit` hints, 1..1,000) of the bucket's queue partition after
   * `cursor`, and claims the first hinted job that is still `QUEUED` with the hint's attempts.
   * Hints of jobs that moved on, and jobs another worker claimed first, are passed over. At most
   * one page, `limit` job reads and, per live hint, one hint put, one conditional update and one
   * read-back.
   */
  def claimNext(
      cursor: JobQueueCursor,
      limit: Int,
      owner: String,
      now: Instant
  ): Either[StoreError, ClaimNext] =
    page(queuePk(cursor.bucket), cursor, limit).flatMap { p =>
      @annotation.tailrec
      def loop(hs: List[Item], last: Option[String]): Either[StoreError, ClaimNext] = hs match {
        case Nil =>
          Right(ClaimNext.NoClaim(cursor.copy(afterSk = last), p.lastEvaluatedKey.isDefined))
        case h :: rest =>
          val step: Either[StoreError, Option[JobRecord]] =
            hintFields(h).flatMap { (_, jobId, attempts) =>
              get(jobId).flatMap {
                case Some(j) if j.state == JobState.Queued && j.attempts.toLong == attempts =>
                  claim(j, owner, now).map {
                    case JobWrite.Applied(c, _) => Some(c)
                    case JobWrite.Conflict(_, _) => None
                  }
                case _ => Right(None)
              }
            }
          val sk = ItemKey.of(h).map(_.sk)
          step match {
            case Left(e) => Left(e)
            case Right(Some(j)) => Right(ClaimNext.Claimed(j, cursor.copy(afterSk = sk)))
            case Right(None) => loop(rest, sk)
          }
      }
      loop(p.items.toList, cursor.afterSk)
    }

  /**
   * Reads one page of the bucket's lease partition after `cursor` (hints in lease-expiry order) and
   * recovers every job whose lease the hint names and which has expired at `now`. Stops at the
   * first unexpired hint, without passing it. A hint whose job is already `QUEUED` with the hint's
   * attempts (recovered, its queue hint possibly not written) gets the queue hint put again, so a
   * recovery interrupted between the two writes is completed by the next pass.
   */
  def recoverExpired(
      cursor: JobQueueCursor,
      limit: Int,
      now: Instant
  ): Either[StoreError, RecoveryPage] =
    page(leasePk(cursor.bucket), cursor, limit).flatMap { p =>
      @annotation.tailrec
      def loop(
          hs: List[Item],
          last: Option[String],
          changed: Vector[JobRecord]
      ): Either[StoreError, RecoveryPage] = hs match {
        case Nil =>
          Right(RecoveryPage(changed, cursor.copy(afterSk = last), p.lastEvaluatedKey.isDefined))
        case h :: rest =>
          val step: Either[StoreError, Option[Option[JobRecord]]] =
            for {
              f <- hintFields(h)
              (_, jobId, attempts) = f
              leaseText <- ItemRead.s(h, "leaseExpiresAt")
              lease <- RecordItems.instant("leaseExpiresAt", leaseText)
              r <-
                if (now.isBefore(lease)) Right(None)
                else
                  get(jobId).flatMap {
                    case Some(j)
                        if j.state == JobState.Running &&
                          j.leaseExpiresAt.contains(leaseText) =>
                      recover(j, now).map {
                        case JobWrite.Applied(c, _) => Some(Some(c))
                        case JobWrite.Conflict(_, _) => Some(None)
                      }
                    case Some(j) if j.state == JobState.Queued && j.attempts.toLong == attempts =>
                      queueHint(j).flatMap(putHint).map(_ => Some(None))
                    case _ => Right(Some(None))
                  }
            } yield r
          step match {
            case Left(e) => Left(e)
            case Right(None) => Right(RecoveryPage(changed, cursor.copy(afterSk = last), false))
            case Right(Some(c)) => loop(rest, ItemKey.of(h).map(_.sk), changed ++ c)
          }
      }
      loop(p.items.toList, cursor.afterSk, Vector.empty)
    }

  // ---------------------------------------------------------------------------------------------
  // Cursor policy (review MIN-6; STORAGE.md section 18.2, "Cursor policy").
  // ---------------------------------------------------------------------------------------------

  /**
   * One step of a claim pass: one [[claimNext]] call from the pass cursor. When the page reports no
   * more pages (the end of the partition), the pass is complete and the returned pass starts at the
   * beginning again; a claim keeps the pass going from the claimed hint. A `Left` leaves the
   * caller's pass unchanged (retry from the same cursor). So every hint, whatever its key, is read
   * by the first pass that starts after it was written: at most two passes.
   */
  def claimStep(
      pass: ClaimPass,
      limit: Int,
      owner: String,
      now: Instant
  ): Either[StoreError, (Option[JobRecord], ClaimPass)] =
    claimNext(pass.cursor, limit, owner, now).map {
      case ClaimNext.Claimed(j, c) => (Some(j), pass.copy(cursor = c))
      case ClaimNext.NoClaim(c, true) => (None, pass.copy(cursor = c))
      case ClaimNext.NoClaim(_, false) =>
        (
          None,
          ClaimPass(JobQueueCursor(pass.cursor.bucket, None), pass.completedPasses + 1)
        )
    }

  /** The cursor a recovery pass starts from (section 18.2, "Cursor policy"). */
  def recoveryStart(bucket: Int, lowWater: Option[Instant], useFloor: Boolean): JobQueueCursor =
    JobQueueCursor(
      bucket,
      if (!useFloor) None
      else
        lowWater.map { lw =>
          val floor = lw.toEpochMilli - settings.skewAllowanceMillis
          RecordItems.sortableMillis(Instant.ofEpochMilli(math.max(0L, floor)))
        }
    )

  /**
   * One step of a recovery pass: one [[recoverExpired]] page from the pass cursor. While pages
   * remain, the pass continues from the returned cursor. When the page stops (first unexpired hint)
   * or reaches the end, the pass is complete: its `startedAt` becomes the low water, and the next
   * pass starts at `lowWater - skewAllowanceMillis` (or at the beginning without a floor). A `Left`
   * leaves the caller's pass unchanged.
   *
   * Why no live lease hint is lost: a complete pass read every hint whose key was below its start
   * when that part of the partition was read; a hint written later has a key of at least its
   * writer's clock plus `leaseMillis`, which is above `lowWater - skewAllowanceMillis` while clocks
   * differ by less than half the allowance.
   */
  def recoveryStep(
      pass: RecoveryPass,
      limit: Int,
      now: Instant
  ): Either[StoreError, (Vector[JobRecord], RecoveryPass)] = {
    val started = pass.startedAt.getOrElse(now)
    recoverExpired(pass.cursor, limit, now).map { page =>
      if (page.morePages) (page.changed, pass.copy(cursor = page.cursor, startedAt = Some(started)))
      else
        (
          page.changed,
          RecoveryPass(
            recoveryStart(pass.cursor.bucket, Some(started), pass.useFloor),
            None,
            Some(started),
            pass.completedPasses + 1,
            pass.useFloor
          )
        )
    }
  }
}

object Jobs {

  val JobPrefix: String = "JOB#"
  val JobSk: String = "JOB"
  val QueuePrefix: String = "JOBQ#QUEUED#"
  val LeasePrefix: String = "JOBQ#LEASE#"
  val JobItemType: String = "JOB"
  val QueueHintType: String = "JOB_QUEUE_HINT"
  val LeaseHintType: String = "JOB_LEASE_HINT"

  /** Fixed text of the `ATTEMPTS_EXHAUSTED` error (never user input). */
  val ExhaustedMessage: String =
    "The job's lease expired after its last allowed attempt; it will not be retried."

  def key(jobId: String): ItemKey = ItemKey(JobPrefix + jobId, JobSk)
}
