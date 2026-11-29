package scholarchain.storage.aws

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.*
import scholarchain.storage.embedding.*
import scholarchain.storage.fixtures.EmbeddingFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.{fakeTable, ops, retrier, sha, StoreRoot}
import scholarchain.storage.repo.*
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.testkit.*
import scholarchain.storage.vectors.IndexSchemas

/**
 * An in-memory model of the SQS calls the queue sends, behind the SDK `SqsClient` interface (no
 * network, no credentials, no client built). A logical clock `now` (seconds) drives visibility;
 * every receive increments the message's receive count and issues a new receipt handle, and only
 * the latest handle is valid (`ReceiptHandleIsInvalid` otherwise), as the service documents.
 */
final class StubSqs extends SqsClient {
  final class Msg(val id: String, val body: String) {
    var receives = 0
    var visibleAt = 0L
    var handle: Option[String] = None
  }
  var now = 0L
  val queue = mutable.ArrayBuffer.empty[Msg]
  val dlq = mutable.ArrayBuffer.empty[SendMessageRequest]
  val receives = mutable.ArrayBuffer.empty[ReceiveMessageRequest]
  val deletes = mutable.ArrayBuffer.empty[String]
  val visibilityChanges = mutable.ArrayBuffer.empty[(String, Int)]
  val batchSends = mutable.ArrayBuffer.empty[SendMessageBatchRequest]

  /** Entry IDs to report as failed once each in `sendMessageBatch`. */
  val failOnce = mutable.Set.empty[String]
  private var nextId = 0

  def serviceName(): String = "sqs"
  def close(): Unit = ()

  def put(body: String): Msg = {
    nextId += 1
    val m = new Msg(s"m$nextId", body); queue += m; m
  }

  private def invalid(): Nothing =
    throw ReceiptHandleIsInvalidException
      .builder()
      .statusCode(400)
      .awsErrorDetails(AwsErrorDetails.builder().errorCode("ReceiptHandleIsInvalid").build())
      .build()

  private def byHandle(h: String): Msg = queue.find(_.handle.contains(h)).getOrElse(invalid())

  override def receiveMessage(r: ReceiveMessageRequest): ReceiveMessageResponse = {
    receives += r
    val got = queue.filter(_.visibleAt <= now).take(r.maxNumberOfMessages)
    got.foreach { m =>
      m.receives += 1
      m.visibleAt = now + r.visibilityTimeout.toLong
      m.handle = Some(s"${m.id}#${m.receives}")
    }
    ReceiveMessageResponse
      .builder()
      .messages(got.map { m =>
        Message
          .builder()
          .messageId(m.id)
          .body(m.body)
          .receiptHandle(m.handle.get)
          .attributes(
            Map(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT -> m.receives.toString).asJava
          )
          .build()
      }.asJava)
      .build()
  }

  override def deleteMessage(r: DeleteMessageRequest): DeleteMessageResponse = {
    val m = byHandle(r.receiptHandle)
    queue -= m
    deletes += r.receiptHandle
    DeleteMessageResponse.builder().build()
  }

  override def changeMessageVisibility(
      r: ChangeMessageVisibilityRequest
  ): ChangeMessageVisibilityResponse = {
    val m = byHandle(r.receiptHandle)
    m.visibleAt = now + r.visibilityTimeout.toLong
    visibilityChanges += r.receiptHandle -> r.visibilityTimeout.intValue
    ChangeMessageVisibilityResponse.builder().build()
  }

  override def sendMessage(r: SendMessageRequest): SendMessageResponse = {
    dlq += r
    SendMessageResponse.builder().messageId(s"d${dlq.size}").build()
  }

  override def sendMessageBatch(r: SendMessageBatchRequest): SendMessageBatchResponse = {
    batchSends += r
    val (failed, ok) = r.entries.asScala.toVector.partition(e => failOnce.remove(e.id))
    val okResults = ok.map { e =>
      val m = put(e.messageBody)
      SendMessageBatchResultEntry.builder().id(e.id).messageId(m.id).build()
    }
    SendMessageBatchResponse
      .builder()
      .successful(okResults.asJava)
      .failed(
        failed
          .map(e =>
            BatchResultErrorEntry
              .builder()
              .id(e.id)
              .code("InternalError")
              .senderFault(false)
              .build()
          )
          .asJava
      )
      .build()
  }
}

/** Manual heartbeats: `beatAll()` runs every live heartbeat once. */
final class ManualHeartbeats extends Heartbeats {
  val live = mutable.LinkedHashMap.empty[Int, () => Unit]
  var periods = Vector.empty[Int]
  private var n = 0
  def start(everySeconds: Int)(beat: () => Unit): () => Unit = {
    n += 1
    val id = n
    periods :+= everySeconds
    live(id) = beat
    () => { live.remove(id); () }
  }
  def beatAll(): Unit = live.values.toVector.foreach(_())
}

/**
 * `SqsWorkQueue`, `SqsBatchProducer` and `BatchMessage` (STORAGE.md section 16.4, work order St13-1
 * items 6-8) on [[StubSqs]] and the storage fakes: lease, ack, redelivery, heartbeat, DLQ,
 * duplicate, foreign message, release, producer, factory refusals, and a whole ingest attempt.
 */
class SqsWorkQueueSuite extends FunSuite {

  private val QueueUrl = "https://sqs.us-east-2.amazonaws.com/000000000000/example-embedding"
  private val DlqUrl = "https://sqs.us-east-2.amazonaws.com/000000000000/example-embedding-dlq"
  private val settings = SqsQueueSettings(QueueUrl, DlqUrl, waitTimeSeconds = 0)

  private final class Env {
    val objects = new FakeObjectStore
    val vectors = new FakeVectorStore
    val table = fakeTable()
    val ledgerTable = fakeTable()
    val registry = new ArtifactRegistry(ops(table), () => Now)
    val ledger = new RunLedger(ops(ledgerTable), 300000L)
    val bindings = new IndexBindings(ops(table))
    IndexSchemas.all(EmbDim).toOption.get.foreach(s => vectors.createIndex(s.spec))
    val uri: String = {
      val r = new EmbeddingPlanner(objects, bindings, retrier)
        .plan(request(IngestRun1, PlanBounds(putBatchSize = 2)), corpus)
      assertEquals(r.code, None, r.detail)
      r.manifestUri.get
    }
    val manifest: ReadManifest = ManifestReading.readUri(objects, retrier, uri).toOption.get
    val specs: Vector[BatchSpec] = ManifestWorkQueue.specs(manifest.header).toOption.get
    val sqs = new StubSqs
    val beats = new ManualHeartbeats
    def parts = new ManifestParts(objects, retrier, manifest)
    def queue(history: Map[Int, BatchHistory] = Map()): SqsWorkQueue =
      new SqsWorkQueue(sqs, settings, parts, history, retrier, beats)
    def enqueueAll(): EnqueueResult =
      SqsBatchProducer.enqueue(sqs, QueueUrl, manifest, specs, retrier).toOption.get
    def runner(q: IngestQueueFactory) = new EmbeddingIngestRunner(
      objects,
      vectors,
      registry,
      ledger,
      bindings,
      retrier,
      Retrier.noWait(RetryPolicy(5, 200L, 20000L, 120000L)),
      () => Now,
      IngestConfig(StoreRoot, VStore, "code-v1"),
      q
    )
  }

  test("BatchMessage: canonical v1 body round-trips; other shapes are refused") {
    val m = BatchMessage("s3://b/m/header.json", sha("h"), 3)
    assertEquals(
      m.body,
      s"""{"batch":3,"format":"scholarchain-embedding-batch/v1","headerSha256":"${sha(
          "h"
        )}","manifestUri":"s3://b/m/header.json"}"""
    )
    assertEquals(BatchMessage.parse(m.body), Right(m))
    Vector(
      "",
      "[]",
      "not json",
      m.body.replace("v1", "v2"),
      m.body.replace("\"batch\":3", "\"batch\":-1"),
      m.body.replace("\"batch\":3", "\"batch\":1.5"),
      m.body.replace(sha("h"), "ABC"),
      m.body.dropRight(1) + ",\"extra\":1}"
    ).foreach(b => assert(BatchMessage.parse(b).isLeft, b))
  }

  test("producer: one message per BatchSpec, groups of at most 10, failed entries re-sent") {
    val e = new Env
    e.sqs.failOnce += "b1"
    val r = SqsBatchProducer.enqueue(e.sqs, QueueUrl, e.manifest, e.specs, retrier)
    assertEquals(r.map(_.sent.sorted), Right(e.specs.map(_.number)))
    assertEquals(
      e.sqs.queue.map(_.body).toVector.sorted,
      e.specs.map(b => BatchMessage.of(e.manifest, b).body).sorted
    )
    assertEquals(e.sqs.batchSends.map(_.entries.size).toVector, Vector(e.specs.size, 1))
    assert(e.sqs.batchSends.forall(_.queueUrl == QueueUrl))
    val many = (0 until 23).map(i => BatchSpec(i, "x", i, i)).toVector
    assertEquals(
      SqsBatchProducer.enqueue(e.sqs, QueueUrl, e.manifest, many, retrier).left.map(_.code),
      Left("UNKNOWN_BATCH")
    )
  }

  test(
    "lease = ReceiveMessage with visibility; receiveCount = ApproximateReceiveCount; ack deletes"
  ) {
    val e = new Env
    e.enqueueAll()
    val q = e.queue()
    val leased = q.lease(1).toOption.get
    assertEquals(leased.size, 1)
    val l = leased.head
    assertEquals(l.receiveCount, 1)
    assertEquals(l.batch.units.size, e.specs.find(_.number == l.batch.number).get.size)
    val req = e.sqs.receives.head
    assertEquals(req.queueUrl, QueueUrl)
    assertEquals(req.visibilityTimeout.intValue, 900)
    assertEquals(req.waitTimeSeconds.intValue, 0)
    assertEquals(req.maxNumberOfMessages.intValue, 1)
    assertEquals(
      req.messageSystemAttributeNames.asScala.toVector,
      Vector(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)
    )
    assertEquals(q.ack(l, Vector()), Right(()))
    assertEquals(e.sqs.deletes.size, 1)
    assertEquals(e.sqs.queue.size, e.specs.size - 1)
    assertEquals(q.ack(l, Vector()).left.map(_.code), Left("NOT_LEASED"))
    // Every batch once; then the queue is drained and lease returns nothing.
    var all = Vector(l)
    var next = q.lease(2).toOption.get
    while (next.nonEmpty) {
      next.foreach(x => q.ack(x, Vector())); all ++= next; next = q.lease(2).toOption.get
    }
    assertEquals(all.map(_.batch.number).sorted, e.specs.map(_.number))
    assertEquals(e.sqs.queue.size, 0)
    assertEquals(q.remaining, Vector())
    assertEquals(q.counters("sqs.acked"), e.specs.size.toLong)
  }

  test("redelivery: a retryable failure is Requeued, not deleted; the next attempt sees count 2") {
    val e = new Env
    e.enqueueAll()
    val q1 = e.queue()
    val l = q1.lease(1).toOption.get.head
    assertEquals(q1.fail(l, "RETRIES_EXHAUSTED", retryable = true), Right(LeaseResult.Requeued))
    assertEquals(e.sqs.deletes.size, 0)
    assertEquals(e.sqs.dlq.size, 0)
    assert(e.beats.live.isEmpty, "the heartbeat stops with the lease")
    // In this attempt the batch is not leased again, even when it becomes visible.
    e.sqs.now += 1000
    val again = q1.lease(10).toOption.get.map(_.batch.number)
    assert(!again.contains(l.batch.number), again.toString)
    assert(q1.counters("sqs.duplicatesSkipped") >= 1L)
    // A later attempt (new queue) after the visibility timeout leases it with receive count 3
    // (1 lease, 1 in-attempt re-receipt, then this one: SQS counts every receive).
    e.sqs.now += 1000
    val q2 = e.queue()
    val re = Iterator
      .continually(q2.lease(1).toOption.get)
      .takeWhile(_.nonEmpty)
      .flatten
      .find(_.batch.number == l.batch.number)
    assertEquals(re.map(_.receiveCount), Some(3))
  }

  test("dead letter: non-retryable or receiveCount >= maxReceives sends to the DLQ, then deletes") {
    val e = new Env
    e.enqueueAll()
    val q = e.queue()
    val a = q.lease(1).toOption.get.head
    assertEquals(
      q.fail(a, "EMBEDDING_REJECTED", retryable = false),
      Right(LeaseResult.DeadLettered)
    )
    assertEquals(e.sqs.dlq.size, 1)
    val sent = e.sqs.dlq.head
    assertEquals(sent.queueUrl, DlqUrl)
    assertEquals(BatchMessage.parse(sent.messageBody).map(_.batch), Right(a.batch.number))
    val attrs = sent.messageAttributes.asScala.view.mapValues(_.stringValue).toMap
    assertEquals(attrs("scholarchain-error"), "EMBEDDING_REJECTED")
    assertEquals(attrs("scholarchain-receive-count"), "1")
    assertEquals(attrs("scholarchain-retryable"), "false")
    assert(attrs("scholarchain-source-message-id").startsWith("m"))
    assertEquals(e.sqs.deletes.size, 1)
    // maxReceives (header bound, default 3): a retryable failure at receive count 3 dead-letters.
    val b = q.lease(1).toOption.get.head
    assertEquals(
      q.fail(b.copy(receiveCount = e.manifest.header.bounds.maxReceives), "X", retryable = true),
      Right(LeaseResult.DeadLettered)
    )
    assertEquals(e.sqs.dlq.size, 2)
  }

  test("heartbeat: ChangeMessageVisibility(visibility timeout) while held; stops on ack") {
    val e = new Env
    e.enqueueAll()
    val q = e.queue()
    val l = q.lease(1).toOption.get.head
    assertEquals(e.beats.periods, Vector(300))
    e.sqs.now += 800
    e.beats.beatAll()
    e.sqs.now += 800 // past the first timeout: still invisible thanks to the heartbeat
    assertEquals(e.sqs.visibilityChanges.toVector.map(_._2), Vector(900))
    assertEquals(q.counters("sqs.heartbeats"), 1L)
    val other = q.lease(10).toOption.get
    assert(!other.map(_.batch.number).contains(l.batch.number))
    assertEquals(q.ack(l, Vector()), Right(()))
    assert(!e.beats.live.contains(1))
    q.close()
    assert(e.beats.live.isEmpty, "close stops every heartbeat")
  }

  test("duplicates are not processed: deleted when finished or resumed, skipped while held") {
    val e = new Env
    val target = e.specs.head
    val body = BatchMessage.of(e.manifest, target).body
    e.sqs.put(body)
    e.sqs.put(body) // a second copy (for example a producer rerun)
    val q = e.queue()
    val first = q.lease(1).toOption.get
    assertEquals(first.map(_.batch.number), Vector(target.number))
    // The second copy, received while the first is held, is skipped (not deleted, not leased).
    assertEquals(q.lease(1), Right(Vector()))
    assertEquals(q.counters("sqs.duplicatesSkipped"), 1L)
    assertEquals(q.ack(first.head, Vector()), Right(()))
    e.sqs.now += 1000
    // After the ack, the copy is a duplicate of a finished batch: deleted.
    assertEquals(q.lease(1), Right(Vector()))
    assertEquals(q.counters("sqs.duplicatesDeleted"), 1L)
    assertEquals(e.sqs.queue.size, 0)
    // A batch SUCCEEDED in an earlier attempt (ledger history) is deleted, never processed.
    e.sqs.put(body)
    val resumedQ = e.queue(Map(target.number -> BatchHistory(0, succeeded = true)))
    assertEquals(resumedQ.resumed.map(_.number), Vector(target.number))
    assertEquals(resumedQ.lease(1), Right(Vector()))
    assertEquals(resumedQ.counters("sqs.duplicatesDeleted"), 1L)
  }

  test("foreign and malformed messages are neither processed nor deleted nor changed") {
    val e = new Env
    val b = e.specs.head
    e.sqs.put(BatchMessage("s3://other/manifest.json", e.manifest.sha256, b.number).body)
    e.sqs.put(BatchMessage(e.manifest.uri, sha("other header"), b.number).body)
    e.sqs.put("{\"hello\":1}")
    e.sqs.put(BatchMessage(e.manifest.uri, e.manifest.sha256, 999).body)
    val q = e.queue()
    assertEquals(q.lease(5), Right(Vector()))
    assertEquals(q.counters("sqs.foreignMessages"), 2L)
    assertEquals(q.counters("sqs.malformedMessages"), 2L)
    assertEquals(e.sqs.deletes.size, 0)
    assertEquals(e.sqs.visibilityChanges.size, 0)
    assertEquals(e.sqs.queue.size, 4)
    assertEquals(q.remaining.map(_.number), e.specs.map(_.number))
  }

  test("release: ChangeMessageVisibility(0), receivable at once by a later attempt") {
    val e = new Env
    e.enqueueAll()
    val q = e.queue()
    val l = q.lease(1).toOption.get.head
    assertEquals(q.release(l, "EMBEDDING_FATAL:AccessDenied"), Right(()))
    assertEquals(e.sqs.visibilityChanges.toVector.map(_._2), Vector(0))
    assertEquals(q.counters("sqs.released"), 1L)
    val later = e.queue().lease(10).toOption.get.find(_.batch.number == l.batch.number)
    assertEquals(later.map(_.receiveCount), Some(2)) // SQS counted the releasing receive
  }

  test("factory refuses --verify and invalid settings; settings need both configured URLs") {
    val e = new Env
    val f = SqsWorkQueue.factory(e.sqs, settings, retrier, e.beats)
    assertEquals(
      f.open(e.parts, Map(), verify = true).left.map(_.code),
      Left("SQS_VERIFY_UNSUPPORTED")
    )
    assert(f.open(e.parts, Map(), verify = false).isRight)
    val bad = SqsWorkQueue.factory(e.sqs, settings.copy(heartbeatSeconds = 900), retrier, e.beats)
    assertEquals(bad.open(e.parts, Map(), false).left.map(_.code), Left("INVALID_QUEUE_SETTINGS"))
    assert(settings.copy(dlqUrl = QueueUrl).errors.nonEmpty)
    assert(settings.copy(waitTimeSeconds = 21).errors.nonEmpty)
    assertEquals(settings.errors, Vector())
  }

  test("a whole ingest attempt over SQS: every unit completed, every message deleted, no DLQ") {
    val e = new Env
    e.enqueueAll()
    val r = e
      .runner(SqsWorkQueue.factory(e.sqs, settings, retrier, e.beats))
      .ingest(e.uri, Attempt1, new FakeEmbedder(), allowOffline = true)
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals(r.outcomes.map(_.status).distinct, Vector(UnitStatus.Completed))
    assertEquals(r.counter("completed"), e.manifest.header.unitCount.toLong)
    assertEquals(r.counter("queue.sqs.acked"), e.specs.size.toLong)
    assertEquals(r.counter("queue.sqs.leased"), e.specs.size.toLong)
    assertEquals(e.sqs.queue.size, 0)
    assertEquals(e.sqs.dlq.size, 0)
    assert(e.beats.live.isEmpty)
    // A second attempt of the same ingest run after a producer rerun: every batch SUCCEEDED
    // earlier, so nothing is leased or embedded and no receive is sent; the duplicate messages
    // stay queued (deleted by an attempt that receives them, else expired by queue retention).
    e.enqueueAll()
    val emb = new FakeEmbedder()
    val r2 = e
      .runner(SqsWorkQueue.factory(e.sqs, settings, retrier, e.beats))
      .ingest(e.uri, Attempt2, emb, allowOffline = true)
    assert(r2.succeeded, s"${r2.code} ${r2.detail}")
    assertEquals(r2.counter("batchesResumed"), e.specs.size.toLong)
    assertEquals(r2.counter("queue.sqs.receiveCalls"), 0L)
    assertEquals(emb.calls.size, 0)
    assertEquals(e.sqs.queue.size, e.specs.size)
  }

  test("an attempt whose queue is empty reports every batch as not reached (PENDING)") {
    val e = new Env
    val r = e
      .runner(SqsWorkQueue.factory(e.sqs, settings, retrier, e.beats))
      .ingest(e.uri, Attempt1, new FakeEmbedder(), allowOffline = true)
    assert(!r.succeeded)
    assertEquals(r.code, Some("UNITS_NOT_COMPLETED"))
    assertEquals(r.counter("pending"), e.manifest.header.unitCount.toLong)
    assertEquals(r.counter("queue.sqs.emptyReceives"), settings.maxEmptyReceives.toLong)
  }
}
