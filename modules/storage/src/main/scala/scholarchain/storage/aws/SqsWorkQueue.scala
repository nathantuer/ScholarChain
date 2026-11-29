package scholarchain.storage.aws

import java.util.concurrent.{Executors, ScheduledExecutorService, ThreadFactory, TimeUnit}
import java.util.concurrent.atomic.AtomicLong

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.{
  ChangeMessageVisibilityRequest,
  DeleteMessageRequest,
  Message,
  MessageAttributeValue,
  MessageSystemAttributeName,
  ReceiveMessageRequest,
  SendMessageBatchRequest,
  SendMessageBatchRequestEntry,
  SendMessageRequest
}
import scholarchain.storage.config.StorageSettings
import scholarchain.storage.embedding.*
import scholarchain.storage.ports.StoreError
import scholarchain.storage.retry.Retrier

/**
 * Settings of the SQS work queue (STORAGE.md section 16.4). `queueUrl` and `dlqUrl` come from
 * `scholarchain.store.queue.embedding-url` and `.embedding-dlq-url` (Terraform outputs).
 * `visibilityTimeoutSeconds` (1..43200) is set on every `ReceiveMessage`; `heartbeatSeconds`
 * (1..visibility − 1) is the period of the `ChangeMessageVisibility` heartbeat of a held lease;
 * `waitTimeSeconds` (0..20) is the long-poll wait; the queue reports no more batches after
 * `maxEmptyReceives` (1..100) consecutive empty receives or `maxReceiveCalls` (1..10000) receives
 * in one `lease` call.
 */
final case class SqsQueueSettings(
    queueUrl: String,
    dlqUrl: String,
    visibilityTimeoutSeconds: Int = 900,
    heartbeatSeconds: Int = 300,
    waitTimeSeconds: Int = 20,
    maxEmptyReceives: Int = 2,
    maxReceiveCalls: Int = 100
) {

  def errors: Vector[String] = Vector(
    Option.when(queueUrl.isBlank || dlqUrl.isBlank)("queue and DLQ URLs are required"),
    Option.when(queueUrl == dlqUrl)("the DLQ must differ from the queue"),
    Option.when(visibilityTimeoutSeconds < 1 || visibilityTimeoutSeconds > 43200)(
      "visibilityTimeoutSeconds is outside 1..43200"
    ),
    Option.when(heartbeatSeconds < 1 || heartbeatSeconds >= visibilityTimeoutSeconds)(
      "heartbeatSeconds must be at least 1 and below the visibility timeout"
    ),
    Option.when(waitTimeSeconds < 0 || waitTimeSeconds > 20)("waitTimeSeconds is outside 0..20"),
    Option.when(maxEmptyReceives < 1 || maxEmptyReceives > 100)(
      "maxEmptyReceives is outside 1..100"
    ),
    Option.when(maxReceiveCalls < 1 || maxReceiveCalls > 10000)(
      "maxReceiveCalls is outside 1..10000"
    )
  ).flatten
}

object SqsQueueSettings {

  /** From the storage settings: both queue URLs must be configured (`QUEUE_NOT_CONFIGURED`). */
  def from(s: StorageSettings): Either[StoreError, SqsQueueSettings] =
    (s.embeddingQueueUrl, s.embeddingDlqUrl) match {
      case (Some(q), Some(d)) => Right(SqsQueueSettings(q, d))
      case _ =>
        Left(
          StoreError.validation(
            "QUEUE_NOT_CONFIGURED",
            "scholarchain.store.queue.embedding-url and .embedding-dlq-url are required for SQS"
          )
        )
    }
}

/**
 * Runs a heartbeat every `everySeconds` until the returned cancel function is called. The SQS queue
 * starts one per held lease.
 */
trait Heartbeats {
  def start(everySeconds: Int)(beat: () => Unit): () => Unit
}

/** A single daemon thread (never blocks JVM exit); `close()` stops every heartbeat. */
final class ScheduledHeartbeats extends Heartbeats with AutoCloseable {
  private val executor: ScheduledExecutorService =
    Executors.newSingleThreadScheduledExecutor(new ThreadFactory {
      def newThread(r: Runnable): Thread = {
        val t = new Thread(r, "scholarchain-sqs-heartbeat"); t.setDaemon(true); t
      }
    })
  def start(everySeconds: Int)(beat: () => Unit): () => Unit = {
    val f = executor.scheduleAtFixedRate(
      () => beat(),
      everySeconds.toLong,
      everySeconds.toLong,
      TimeUnit.SECONDS
    )
    () => { f.cancel(false); () }
  }
  override def close(): Unit = executor.shutdownNow()
}

/**
 * The SQS work queue of one ingest attempt (STORAGE.md section 16.4, work order St13-1 item 6),
 * behind the SDK `SqsClient` interface (tests stub it; production `AwsClients.sqs`). One message
 * per batch ([[BatchMessage]]: manifest URI, header SHA-256, batch number), sent by
 * [[SqsBatchProducer]].
 *
 *   - **lease** = `ReceiveMessage` (at most 10, `VisibilityTimeout`, long poll,
 *     `ApproximateReceiveCount` requested); `receiveCount` = `ApproximateReceiveCount`. Each batch
 *     is leased at most once per attempt. A held lease gets a `ChangeMessageVisibility` heartbeat
 *     (the visibility timeout again) every `heartbeatSeconds`, so a long batch is not redelivered.
 *   - **ack** = `DeleteMessage` of the lease's receipt handle.
 *   - **fail**, non-retryable or `receiveCount ≥ maxReceives` (header bound): **dead letter** =
 *     `SendMessage` of the same body to the DLQ URL (attributes: error, source message ID, receive
 *     count), then `DeleteMessage`; `DeadLettered`. Otherwise `Requeued`: the message is left in
 *     flight and becomes receivable when its visibility timeout lapses; its next receive counts.
 *   - **release** (a fatal provider error) = `ChangeMessageVisibility(0)`: receivable at once by a
 *     later attempt. SQS cannot release without counting a receive: the receive that leased it has
 *     already incremented `ApproximateReceiveCount`, so unlike the manifest queue a released
 *     batch's next receive count is one higher.
 *   - **duplicates**: a message for a batch already acked or dead-lettered in this attempt, or
 *     `SUCCEEDED` or dead-lettered in an earlier attempt (the ledger history), is deleted, not
 *     processed (`duplicatesDeleted`). A second message for a batch leased in this attempt (held,
 *     requeued or released) is neither processed nor deleted (`duplicatesSkipped`).
 *   - **foreign** messages (another manifest URI or header SHA-256) and **malformed** ones (not a
 *     v1 body, or a batch number the header does not define) are neither processed nor deleted nor
 *     changed (`foreignMessages`, `malformedMessages`): they reappear after the visibility timeout
 *     for their own consumer, and each receive counts toward the queue's redrive policy, if one is
 *     configured (Terraform; `[U]`).
 *
 * The attempt ends when every batch the attempt may lease has been leased (`remaining` empty), or
 * after `maxEmptyReceives` consecutive empty receives (in-flight messages of other batches are then
 * reported as not reached), or after `maxReceiveCalls` receives in one `lease` call. `verify` is
 * not supported (the factory refuses it: `--verify` uses the manifest queue). Every SDK call goes
 * through `retrier` (SDK retries are off).
 */
final class SqsWorkQueue(
    client: SqsClient,
    settings: SqsQueueSettings,
    parts: ManifestParts,
    history: Map[Int, BatchHistory],
    retrier: Retrier,
    heartbeats: Heartbeats
) extends IngestQueue {

  private val manifest = parts.manifest
  private val header = manifest.header

  val specsOrError: Either[String, Vector[BatchSpec]] = ManifestWorkQueue.specs(header)
  val specs: Vector[BatchSpec] = specsOrError.getOrElse(Vector())
  private val byNumber = specs.map(b => b.number -> b).toMap
  private val maxReceives = header.bounds.maxReceives

  val resumed: Vector[BatchSpec] = specs.filter(b => history.get(b.number).exists(_.succeeded))

  val deadLettered: Vector[BatchSpec] =
    specs.filter(b =>
      !history.get(b.number).exists(_.succeeded) &&
        history.get(b.number).exists(h => h.deadLettered || h.failedAttempts >= maxReceives)
    )

  private val skippedEarlier = (resumed ++ deadLettered).map(_.number).toSet

  private final case class Held(receiptHandle: String, messageId: String, cancel: () => Unit)

  private val held = mutable.Map.empty[Int, Held]
  private val leasedNow = mutable.Set.empty[Int]
  private val finished = mutable.Set.empty[Int]

  private val counts = mutable.LinkedHashMap.from(
    Vector(
      "receiveCalls",
      "messagesReceived",
      "leased",
      "acked",
      "deadLetterSends",
      "requeued",
      "released",
      "duplicatesDeleted",
      "duplicatesSkipped",
      "foreignMessages",
      "malformedMessages",
      "emptyReceives"
    ).map(_ -> new AtomicLong(0L))
  )
  private val heartbeatsSent = new AtomicLong(0L)
  private val heartbeatFailures = new AtomicLong(0L)
  private def inc(k: String): Unit = counts(k).incrementAndGet()

  override def counters: Map[String, Long] =
    (counts.view.mapValues(_.get).toMap ++ Map(
      "heartbeats" -> heartbeatsSent.get,
      "heartbeatFailures" -> heartbeatFailures.get
    )).map((k, v) => s"sqs.$k" -> v)

  def remaining: Vector[BatchSpec] = synchronized {
    specs.filter(b => !skippedEarlier.contains(b.number) && !leasedNow.contains(b.number))
  }

  private def call[A](body: => A): Either[StoreError, A] = retrier(AwsErrors.call()(body))

  private def receive(max: Int): Either[StoreError, Vector[Message]] = {
    inc("receiveCalls")
    call(
      client.receiveMessage(
        ReceiveMessageRequest
          .builder()
          .queueUrl(settings.queueUrl)
          .maxNumberOfMessages(max)
          .visibilityTimeout(settings.visibilityTimeoutSeconds)
          .waitTimeSeconds(settings.waitTimeSeconds)
          .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)
          .build()
      )
    ).map(r => if (r.hasMessages) r.messages.asScala.toVector else Vector.empty)
  }

  private def delete(receiptHandle: String): Either[StoreError, Unit] =
    call(
      client.deleteMessage(
        DeleteMessageRequest
          .builder()
          .queueUrl(settings.queueUrl)
          .receiptHandle(receiptHandle)
          .build()
      )
    ).map(_ => ())

  private def visibility(receiptHandle: String, seconds: Int): Either[StoreError, Unit] =
    call(
      client.changeMessageVisibility(
        ChangeMessageVisibilityRequest
          .builder()
          .queueUrl(settings.queueUrl)
          .receiptHandle(receiptHandle)
          .visibilityTimeout(seconds)
          .build()
      )
    ).map(_ => ())

  private def receiveCount(m: Message): Either[StoreError, Int] =
    Option(m.attributes())
      .flatMap(a => Option(a.get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)))
      .flatMap(_.toIntOption)
      .filter(_ >= 1)
      .toRight(
        StoreError.validation(
          "SQS_NO_RECEIVE_COUNT",
          s"message ${m.messageId} has no ApproximateReceiveCount"
        )
      )

  /** One received message: a new lease, or `None` after it was classified and handled. */
  private def admit(m: Message): Either[StoreError, Option[Lease]] = synchronized {
    inc("messagesReceived")
    BatchMessage.parse(m.body) match {
      case Left(_) => inc("malformedMessages"); Right(None)
      case Right(bm) if !bm.belongsTo(manifest) => inc("foreignMessages"); Right(None)
      case Right(bm) if !byNumber.contains(bm.batch) => inc("malformedMessages"); Right(None)
      case Right(bm) if skippedEarlier.contains(bm.batch) || finished.contains(bm.batch) =>
        delete(m.receiptHandle).map { _ => inc("duplicatesDeleted"); None }
      case Right(bm) if leasedNow.contains(bm.batch) => inc("duplicatesSkipped"); Right(None)
      case Right(bm) =>
        val b = byNumber(bm.batch)
        for {
          rc <- receiveCount(m)
          units <- parts.units(b.firstUnit, b.lastUnit, b.index)
        } yield {
          val handle = m.receiptHandle
          val cancel = heartbeats.start(settings.heartbeatSeconds) { () =>
            visibility(handle, settings.visibilityTimeoutSeconds) match {
              case Right(_) => heartbeatsSent.incrementAndGet()
              case Left(_) => heartbeatFailures.incrementAndGet()
            }
            ()
          }
          held(b.number) = Held(handle, m.messageId, cancel)
          leasedNow += b.number
          inc("leased")
          Some(Lease(UnitBatch(b.number, b.index, units), rc))
        }
    }
  }

  def lease(max: Int): Either[StoreError, Vector[Lease]] =
    if (max < 1) Left(StoreError.validation("INVALID_LEASE", s"lease $max < 1"))
    else
      specsOrError.left.map(StoreError.validation("INVALID_MANIFEST", _)).flatMap { _ =>
        var out = Vector.empty[Lease]
        var empty = 0
        var calls = 0
        var error: Option[StoreError] = None
        while (
          error.isEmpty && out.size < max && remaining.nonEmpty &&
          empty < settings.maxEmptyReceives && calls < settings.maxReceiveCalls
        ) {
          calls += 1
          receive(math.min(10, max - out.size)) match {
            case Left(e) => error = Some(e)
            case Right(Vector()) => empty += 1; inc("emptyReceives")
            case Right(ms) =>
              empty = 0
              ms.foreach { m =>
                if (error.isEmpty)
                  admit(m) match {
                    case Left(e) => error = Some(e)
                    case Right(l) => out ++= l
                  }
              }
          }
        }
        error.toLeft(out)
      }

  private def heldOf(lease: Lease): Either[StoreError, Held] = synchronized {
    held
      .get(lease.batch.number)
      .toRight(StoreError.validation("NOT_LEASED", s"batch ${lease.batch.number} is not held"))
  }

  private def drop(n: Int, done: Boolean): Unit = synchronized {
    held.remove(n).foreach(_.cancel())
    if (done) finished += n
  }

  def ack(lease: Lease, outcomes: Vector[UnitOutcome]): Either[StoreError, Unit] =
    heldOf(lease).flatMap { h =>
      h.cancel()
      delete(h.receiptHandle).map { _ =>
        drop(lease.batch.number, done = true)
        inc("acked")
      }
    }

  def fail(lease: Lease, error: String, retryable: Boolean): Either[StoreError, LeaseResult] =
    heldOf(lease).flatMap { h =>
      h.cancel()
      if (!retryable || lease.receiveCount >= maxReceives) {
        val body = BatchMessage.of(manifest, byNumber(lease.batch.number)).body
        def attr(v: String) =
          MessageAttributeValue.builder().dataType("String").stringValue(v).build()
        val send = call(
          client.sendMessage(
            SendMessageRequest
              .builder()
              .queueUrl(settings.dlqUrl)
              .messageBody(body)
              .messageAttributes(
                Map(
                  "scholarchain-error" -> attr(error.take(256)),
                  "scholarchain-source-message-id" -> attr(h.messageId),
                  "scholarchain-receive-count" -> attr(lease.receiveCount.toString),
                  "scholarchain-retryable" -> attr(retryable.toString)
                ).asJava
              )
              .build()
          )
        )
        for {
          _ <- send
          _ = inc("deadLetterSends")
          _ <- delete(h.receiptHandle)
        } yield { drop(lease.batch.number, done = true); LeaseResult.DeadLettered }
      } else {
        drop(lease.batch.number, done = false)
        inc("requeued")
        Right(LeaseResult.Requeued)
      }
    }

  def release(lease: Lease, error: String): Either[StoreError, Unit] =
    heldOf(lease).flatMap { h =>
      h.cancel()
      visibility(h.receiptHandle, 0).map { _ =>
        drop(lease.batch.number, done = false)
        inc("released")
      }
    }

  /** Stops every heartbeat; held messages become receivable when their visibility lapses. */
  override def close(): Unit = synchronized {
    held.values.foreach(_.cancel())
    held.clear()
  }
}

object SqsWorkQueue {

  /**
   * The [[IngestQueueFactory]] of the SQS queue. Refuses invalid settings
   * (`INVALID_QUEUE_SETTINGS`) and `verify` (`SQS_VERIFY_UNSUPPORTED`), before any write.
   */
  def factory(
      client: SqsClient,
      settings: SqsQueueSettings,
      retrier: Retrier,
      heartbeats: Heartbeats
  ): IngestQueueFactory =
    (parts: ManifestParts, history: Map[Int, BatchHistory], verify: Boolean) =>
      if (settings.errors.nonEmpty)
        Left(StoreError.validation("INVALID_QUEUE_SETTINGS", settings.errors.mkString("; ")))
      else if (verify)
        Left(
          StoreError.validation(
            "SQS_VERIFY_UNSUPPORTED",
            "--verify leases every batch from the manifest queue, not from SQS"
          )
        )
      else Right(new SqsWorkQueue(client, settings, parts, history, retrier, heartbeats))
}

/** The result of [[SqsBatchProducer.enqueue]]: batch numbers sent and their message IDs. */
final case class EnqueueResult(sent: Vector[Int], messageIds: Vector[String])

/**
 * The producer of the SQS work queue (section 16.4): one [[BatchMessage]] per `BatchSpec`, sent
 * with `SendMessageBatch` in groups of at most 10 (entry ID `b<number>`). Entries the service
 * reports as failed are re-sent, at most `maxAttempts` sends per group in all; then
 * `SQS_SEND_FAILED` (the batches sent so far stay queued). A rerun sends duplicates, which the
 * consumer deletes or skips.
 */
object SqsBatchProducer {

  def enqueue(
      client: SqsClient,
      queueUrl: String,
      manifest: ReadManifest,
      batches: Vector[BatchSpec],
      retrier: Retrier,
      maxAttempts: Int = 3
  ): Either[StoreError, EnqueueResult] = {
    val known = ManifestWorkQueue.specs(manifest.header).getOrElse(Vector()).toSet
    batches.find(b => !known.contains(b)) match {
      case Some(b) =>
        Left(StoreError.validation("UNKNOWN_BATCH", s"batch ${b.number} is not in the manifest"))
      case None =>
        batches
          .grouped(10)
          .foldLeft[Either[StoreError, EnqueueResult]](
            Right(EnqueueResult(Vector(), Vector()))
          ) { (acc, group) =>
            acc.flatMap(done =>
              sendGroup(client, queueUrl, manifest, group, retrier, maxAttempts)
                .map(r => EnqueueResult(done.sent ++ r.sent, done.messageIds ++ r.messageIds))
            )
          }
    }
  }

  private def sendGroup(
      client: SqsClient,
      queueUrl: String,
      manifest: ReadManifest,
      group: Vector[BatchSpec],
      retrier: Retrier,
      maxAttempts: Int
  ): Either[StoreError, EnqueueResult] = {
    var pending = group
    var sent = Vector.empty[(Int, String)]
    var attempts = 0
    var error: Option[StoreError] = None
    while (pending.nonEmpty && error.isEmpty && attempts < maxAttempts) {
      attempts += 1
      val entries = pending.map(b =>
        SendMessageBatchRequestEntry
          .builder()
          .id(s"b${b.number}")
          .messageBody(BatchMessage.of(manifest, b).body)
          .build()
      )
      retrier(
        AwsErrors.call()(
          client.sendMessageBatch(
            SendMessageBatchRequest.builder().queueUrl(queueUrl).entries(entries.asJava).build()
          )
        )
      ) match {
        case Left(e) => error = Some(e)
        case Right(r) =>
          val ok =
            if (r.hasSuccessful) r.successful.asScala.toVector.map(s => s.id -> s.messageId)
            else Vector()
          val okIds = ok.map(_._1).toSet
          sent ++= pending.filter(b => okIds.contains(s"b${b.number}")).map { b =>
            b.number -> ok.find(_._1 == s"b${b.number}").get._2
          }
          pending = pending.filterNot(b => okIds.contains(s"b${b.number}"))
      }
    }
    error match {
      case Some(e) => Left(e)
      case None if pending.nonEmpty =>
        Left(
          StoreError.validation(
            "SQS_SEND_FAILED",
            s"batches ${pending.map(_.number).mkString(",")} not sent after $attempts attempt(s)"
          )
        )
      case None => Right(EnqueueResult(sent.map(_._1), sent.map(_._2)))
    }
  }
}
