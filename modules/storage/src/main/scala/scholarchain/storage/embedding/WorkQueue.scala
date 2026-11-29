package scholarchain.storage.embedding

import scala.collection.mutable

import scholarchain.storage.ports.StoreError

/**
 * A batch's place in the manifest (section 16.4), computed from the header alone: batch `number`,
 * its index and its unit range `firstUnit..lastUnit` (inclusive).
 */
final case class BatchSpec(number: Int, index: String, firstUnit: Int, lastUnit: Int) {
  def size: Int = lastUnit - firstUnit + 1
  def toJson: ujson.Obj = ujson.Obj(
    "firstUnit" -> firstUnit,
    "index" -> index,
    "lastUnit" -> lastUnit,
    "number" -> number,
    "units" -> size
  )
}

/** Consecutive units of one index, fixed by the manifest (section 16.4), loaded when leased. */
final case class UnitBatch(number: Int, index: String, units: Vector[ManifestUnit])

/**
 * A leased batch with its receive count (1 + earlier attempts in which it ended `FAILED`, not
 * counting attempts stopped by a fatal provider error).
 */
final case class Lease(batch: UnitBatch, receiveCount: Int)

enum LeaseResult {
  case Requeued
  case DeadLettered
}

/** Unit outcome statuses (section 16.5, A13). */
enum UnitStatus(val wire: String) {
  case Completed extends UnitStatus("COMPLETED")
  case SkippedUnchanged extends UnitStatus("SKIPPED_UNCHANGED")
  case Rejected extends UnitStatus("REJECTED")
  case Failed extends UnitStatus("FAILED")
  case DeadLettered extends UnitStatus("DEAD_LETTERED")
  case Pending extends UnitStatus("PENDING")
}

/**
 * One unit's outcome in one attempt: status, reason, the call retries of its batch, the attempt.
 */
final case class UnitOutcome(
    unitIndex: Int,
    vectorKey: String,
    index: String,
    status: UnitStatus,
    reason: Option[String],
    retries: Int,
    attempt: String
) {
  def toJson: ujson.Obj = ujson.Obj(
    "attempt" -> attempt,
    "index" -> index,
    "reason" -> reason.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
    "retries" -> retries,
    "status" -> status.wire,
    "unitIndex" -> unitIndex,
    "vectorKey" -> vectorKey
  )
}

object UnitOutcome {
  def fromJson(j: ujson.Value): Either[String, UnitOutcome] =
    try
      UnitStatus.values
        .find(_.wire == j("status").str)
        .toRight("unknown status")
        .map(s =>
          UnitOutcome(
            j("unitIndex").num.toInt,
            j("vectorKey").str,
            j("index").str,
            s,
            j("reason") match {
              case ujson.Str(r) => Some(r)
              case _ => None
            },
            j("retries").num.toInt,
            j("attempt").str
          )
        )
    catch { case e: Exception => Left(s"malformed outcome: ${e.getClass.getSimpleName}") }
}

/**
 * The queue port (section 16.4, H8-3). [[ManifestWorkQueue]] (the default) and
 * `scholarchain.storage.aws.SqsWorkQueue` (lease = `ReceiveMessage`, ack = `DeleteMessage`,
 * `receiveCount` = `ApproximateReceiveCount`, dead letter = a send to the DLQ URL) implement it.
 */
trait WorkQueue {
  def lease(max: Int): Either[StoreError, Vector[Lease]]
  def ack(lease: Lease, outcomes: Vector[UnitOutcome]): Either[StoreError, Unit]
  def fail(lease: Lease, error: String, retryable: Boolean): Either[StoreError, LeaseResult]

  /**
   * Returns a leased batch without counting a receive (a fatal provider error, review R-P8
   * MAJOR-1): the batch stays receivable for a later attempt (SQS: the visibility timeout lapses).
   */
  def release(lease: Lease, error: String): Either[StoreError, Unit]
}

/**
 * The queue of one ingest attempt as the runner sees it (section 16.4, work order St13-1 item 7):
 * the [[WorkQueue]] operations plus the batch bookkeeping the runner reports. `specs`: every batch
 * of the manifest; `resumed`: batches `SUCCEEDED` in an earlier attempt (not processed again);
 * `deadLettered`: batches dead-lettered by earlier attempts; `remaining`: batches neither leased in
 * this attempt nor skipped. `counters` are queue-specific counts added to the attempt's counters
 * (for example SQS duplicates and foreign messages); `close()` stops any background work (SQS
 * visibility heartbeats).
 */
trait IngestQueue extends WorkQueue with AutoCloseable {
  def specs: Vector[BatchSpec]
  def resumed: Vector[BatchSpec]
  def deadLettered: Vector[BatchSpec]
  def remaining: Vector[BatchSpec]
  def counters: Map[String, Long] = Map.empty
  override def close(): Unit = ()
}

/**
 * Opens the [[IngestQueue]] of one attempt, after the manifest header, the index checks and the
 * earlier attempts' history were read, and before any write. `Left` stops the attempt before any
 * write (code and message).
 */
trait IngestQueueFactory {
  def open(
      parts: ManifestParts,
      history: Map[Int, BatchHistory],
      verify: Boolean
  ): Either[StoreError, IngestQueue]
}

object IngestQueueFactory {

  /** The manifest-backed queue (the default, `RagCorpusMain ingest --queue manifest`). */
  val manifest: IngestQueueFactory =
    (parts: ManifestParts, history: Map[Int, BatchHistory], verify: Boolean) =>
      Right(new ManifestWorkQueue(parts, history, verify))
}

/**
 * What earlier attempts of the same ingest run recorded for one batch (from RunLedger steps).
 * `failedAttempts` counts `FAILED` steps that were not stopped by a fatal provider error.
 */
final case class BatchHistory(
    failedAttempts: Int,
    succeeded: Boolean,
    deadLettered: Boolean = false,
    rejected: Long = 0L
)

/**
 * The manifest-backed queue (section 16.4): batch `n` is at most `putBatchSize` consecutive units
 * of one index, fixed by the manifest header, so identical in every attempt. Single consumer (the
 * index occupant is the lock). A batch `SUCCEEDED` in an earlier attempt is not leased (`resumed`),
 * unless `verify`; a batch that failed in `maxReceives` earlier attempts is dead-lettered and never
 * leased again in this ingest run. Each batch is leased at most once per attempt. Units are loaded
 * only when their batch is leased, through [[ManifestParts]] (at most one part resident, review
 * R-P8 MAJOR-2).
 */
final class ManifestWorkQueue(
    parts: ManifestParts,
    history: Map[Int, BatchHistory],
    verify: Boolean
) extends IngestQueue {

  private val header = parts.manifest.header

  /** Every batch of the manifest (from the header; `Left` makes every lease fail). */
  val specsOrError: Either[String, Vector[BatchSpec]] = ManifestWorkQueue.specs(header)
  val specs: Vector[BatchSpec] = specsOrError.getOrElse(Vector())
  private val maxReceives = header.bounds.maxReceives

  /** Batches that succeeded in an earlier attempt and are not leased again. */
  val resumed: Vector[BatchSpec] =
    if (verify) Vector() else specs.filter(b => history.get(b.number).exists(_.succeeded))

  /** Batches dead-lettered by earlier attempts (never leased again in this ingest run). */
  val deadLettered: Vector[BatchSpec] =
    specs.filter(b =>
      !history.get(b.number).exists(_.succeeded) &&
        history.get(b.number).exists(h => h.deadLettered || h.failedAttempts >= maxReceives)
    )

  private val skipped = (resumed ++ deadLettered).map(_.number).toSet
  private val pending = mutable.Queue.from(specs.filterNot(b => skipped.contains(b.number)))
  val acked: mutable.ArrayBuffer[(Int, Int)] = mutable.ArrayBuffer.empty
  val failed: mutable.ArrayBuffer[(Int, LeaseResult)] = mutable.ArrayBuffer.empty
  val released: mutable.ArrayBuffer[(Int, String)] = mutable.ArrayBuffer.empty

  /** Batches not leased yet in this attempt (after a stop: never reached). */
  def remaining: Vector[BatchSpec] = pending.toVector

  private def receiveCount(b: BatchSpec) = 1 + history.get(b.number).fold(0)(_.failedAttempts)

  def lease(max: Int): Either[StoreError, Vector[Lease]] =
    if (max < 1) Left(StoreError.validation("INVALID_LEASE", s"lease $max < 1"))
    else
      specsOrError.left.map(StoreError.validation("INVALID_MANIFEST", _)).flatMap { _ =>
        Vector
          .fill(math.min(max, pending.size))(pending.dequeue())
          .foldLeft[Either[StoreError, Vector[Lease]]](Right(Vector())) { (acc, b) =>
            acc.flatMap(v =>
              parts
                .units(b.firstUnit, b.lastUnit, b.index)
                .map(us => v :+ Lease(UnitBatch(b.number, b.index, us), receiveCount(b)))
            )
          }
      }

  def ack(lease: Lease, outcomes: Vector[UnitOutcome]): Either[StoreError, Unit] = {
    acked += lease.batch.number -> outcomes.size
    Right(())
  }

  def fail(lease: Lease, error: String, retryable: Boolean): Either[StoreError, LeaseResult] = {
    val r =
      if (!retryable || lease.receiveCount >= maxReceives) LeaseResult.DeadLettered
      else LeaseResult.Requeued
    failed += lease.batch.number -> r
    Right(r)
  }

  def release(lease: Lease, error: String): Either[StoreError, Unit] = {
    released += lease.batch.number -> error
    Right(())
  }
}

object ManifestWorkQueue {

  /**
   * The fixed batches of a manifest, from the header alone: units are ordered by index (byte-wise
   * UTF-8), so each index is a contiguous range of `units` units, cut into `putBatchSize` batches.
   * Numbers and ranges equal those of the units themselves; [[ManifestParts.units]] checks every
   * loaded unit's index against its batch.
   */
  def specs(h: ManifestHeader): Either[String, Vector[BatchSpec]] =
    if (h.indexes.map(_.units.toLong).sum != h.unitCount.toLong)
      Left("unitCount differs from the indexes")
    else if (h.bounds.errors.nonEmpty) Left(s"bounds: ${h.bounds.errors.mkString("; ")}")
    else {
      val size = h.bounds.putBatchSize
      val ordered =
        h.indexes.sortWith((a, b) =>
          scholarchain.core.ids.IdEncoding.compareUtf8(a.name, b.name) < 0
        )
      val out = Vector.newBuilder[BatchSpec]
      var first = 0
      var n = 0
      ordered.foreach { i =>
        var start = first
        val end = first + i.units
        while (start < end) {
          val last = math.min(start + size, end) - 1
          out += BatchSpec(n, i.name, start, last)
          n += 1
          start = last + 1
        }
        first = end
      }
      Right(out.result())
    }
}
