package scholarchain.rag.cli

import scala.collection.mutable

import munit.FunSuite
import scholarchain.rag.RagFixtures.*
import scholarchain.rag.context.RetrievalFixture
import scholarchain.rag.embed.Descriptors
import scholarchain.storage.aws.SqsQueueSettings
import scholarchain.storage.cli.{EmbeddingCommands, EmbeddingStores}
import scholarchain.storage.embedding.*
import scholarchain.storage.retry.{Retrier, RetryPolicy}

/**
 * R13-1 item 4 (H13-15): `RagCorpusMain ingest --queue manifest|sqs`, over the fake live factory
 * and the test-only SQS stub. No client is built, no AWS call, no network.
 */
class SqsIngestSuite extends FunSuite {

  import LiveWiringSuite.*

  private val Attempt = "run1:00000000-0000-4000-8000-0000000004a9"
  private val IngestRun = "run1:00000000-0000-4000-8000-0000000004b9"
  private val QueueUrl = "https://sqs.us-east-2.amazonaws.com/000000000000/example-embedding-ingest"
  private val DlqUrl =
    "https://sqs.us-east-2.amazonaws.com/000000000000/example-embedding-ingest-dlq"
  private val queueKeys =
    s"""queue.embedding-url = "$QueueUrl"
       |  queue.embedding-dlq-url = "$DlqUrl"""".stripMargin

  /** A planned manifest in the factory's fake stores; returns its URI. */
  private def planned(f: FakeLiveFactory, cfg: RagIngestConfig): String = {
    val stores = EmbeddingStores(
      f.objects,
      f.vectors,
      f.table(cfg.registryTable),
      f.table(cfg.ledgerTable),
      Retrier.noWait(RetryPolicy.Default),
      Retrier.noWait(RetryPolicy.Default),
      Retrier.noWait(RetryPolicy.Default),
      cfg.storeRoot,
      cfg.vectorStore,
      cfg.itemInlineThresholdBytes,
      cfg.codeVersion,
      () => "2026-11-28T00:00:00Z",
      live = false
    )
    val plan = EmbeddingCommands
      .plan(
        PlanRequest(
          GraphRun,
          CorpusRun,
          IngestRun,
          cfg.storeRoot,
          cfg.vectorStore,
          Descriptors.TitanV2,
          "2026-11-28T00:00:00Z",
          cfg.codeVersion,
          cfg.bounds,
          Vector(ref("load-manifests"))
        ),
        RetrievalFixture.corpus().units,
        stores
      )
      .toOption
      .get
    f.calls.clear()
    plan.manifestUri.get
  }

  private def args(path: String, uri: String, extra: String*) =
    Vector(
      "ingest",
      "--config",
      path,
      "--manifest",
      uri,
      "--attempt-run",
      Attempt,
      "--provider",
      "bedrock",
      "--profile",
      "example-profile",
      "--confirm-run",
      GraphRun
    ) ++ extra

  test("configuration: queue URLs parse together, in the configured region, as SQS URLs") {
    val cfg = RagIngestConfig.parse(configText(extra = queueKeys)).toOption.get
    assertEquals(cfg.embeddingQueue.map(q => (q.queueUrl, q.dlqUrl)), Some((QueueUrl, DlqUrl)))
    assertEquals(cfg.embeddingQueue.map(_.visibilityTimeoutSeconds), Some(900))
    assertEquals(RagIngestConfig.parse(configText()).toOption.get.embeddingQueue, None)
    def errs(x: String) =
      RagIngestConfig.parse(configText(extra = x)).left.toOption.getOrElse(Vector()).mkString("\n")
    assert(errs(s"""queue.embedding-url = "$QueueUrl"""").contains("go together"))
    assert(
      errs(queueKeys.replace("us-east-2.amazonaws", "eu-west-1.amazonaws"))
        .contains("not in the configured region")
    )
    assert(errs(queueKeys.replace("https://sqs", "http://sqs")).contains("not an SQS queue URL"))
    assert(
      errs(queueKeys.replace(DlqUrl, QueueUrl)).contains("the DLQ must differ from the queue")
    )
    assert(errs(queueKeys + "\n queue.heartbeat-seconds = 0").contains("outside 1..43199"))
  }

  test("R-P13 m2: with a queue, api-call-timeout-seconds must exceed the SQS long poll") {
    val longPoll = SqsQueueSettings("q", "d").waitTimeSeconds
    assertEquals(longPoll, 20)
    def parse(x: String) = RagIngestConfig.parse(configText(extra = x))
    def errs(x: String) = parse(x).left.toOption.getOrElse(Vector()).mkString("\n")
    // Refused: equal to and below the long poll.
    for (t <- Vector(1, 5, longPoll)) {
      val e = errs(queueKeys + s"\n api-call-timeout-seconds = $t")
      assert(
        e.contains(
          s"CONFIG_INVALID: api-call-timeout-seconds $t must be greater than the SQS " +
            s"long-poll wait ($longPoll s)"
        ),
        e
      )
    }
    // Accepted: one above the long poll, and the default (60).
    val ok = parse(queueKeys + s"\n api-call-timeout-seconds = ${longPoll + 1}").toOption.get
    assertEquals(ok.apiCallTimeoutSeconds, longPoll + 1)
    assert(ok.embeddingQueue.isDefined)
    assertEquals(parse(queueKeys).toOption.get.apiCallTimeoutSeconds, 60)
    // Manifest path unchanged: without a queue, values at or below the long poll still parse.
    for (t <- Vector(1, longPoll)) {
      val m = parse(s"api-call-timeout-seconds = $t").toOption.get
      assertEquals(m.apiCallTimeoutSeconds, t)
      assertEquals(m.embeddingQueue, None)
    }
  }

  test("refusals before any adapter: unknown queue, --verify or --skip-enqueue, no queue config") {
    val path = write(configText()).toString
    val f = new FakeLiveFactory
    def run(extra: String*) = {
      val out = mutable.ArrayBuffer.empty[String]
      val c = RagCorpusMain.run(
        args(path, "s3://example-store-bucket/scholarchain/m", extra*),
        out += _,
        (_, _, _) => f
      )
      (c, out.last)
    }
    val (c1, o1) = run("--queue", "kafka")
    assertEquals(c1, 2); assert(o1.contains("--queue must be manifest or sqs"), o1)
    val (c2, o2) = run("--queue", "sqs", "--verify")
    assertEquals(c2, 2); assert(o2.contains("SQS_VERIFY_UNSUPPORTED"), o2)
    val (c3, o3) = run("--skip-enqueue")
    assertEquals(c3, 2); assert(o3.contains("--skip-enqueue needs --queue sqs"), o3)
    val (c4, o4) = run("--queue", "sqs")
    assertEquals(c4, 2); assert(o4.contains("QUEUE_NOT_CONFIGURED"), o4)
    assert(f.calls.isEmpty, f.calls.toString)
  }

  test("--queue sqs: one message per batch, consumed by storage's SQS queue; same vectors") {
    val path = write(configText(extra = queueKeys))
    val cfg = RagIngestConfig.load(path).toOption.get
    val f = new FakeLiveFactory
    val uri = planned(f, cfg)
    val out = mutable.ArrayBuffer.empty[String]
    val code =
      RagCorpusMain.run(args(path.toString, uri, "--queue", "sqs"), out += _, (_, _, _) => f)
    assertEquals(code, 0, out.mkString("\n"))
    val j = ujson.read(out.last)
    assertEquals(j("queue").str, "sqs")
    assertEquals(j("succeeded").bool, true)
    assertEquals(j("counters")("vectorsWritten").num, 15.0)
    val sent = f.sqsStub.batchSends.map(_.entries.size).sum
    assert(sent > 0)
    assertEquals(j("enqueued").num.toInt, sent)
    // Every message was acknowledged (deleted); nothing dead-lettered; only the configured queue.
    assertEquals(f.sqsStub.deletes.size, sent)
    assert(f.sqsStub.queue.isEmpty && f.sqsStub.dlq.isEmpty)
    assertEquals(f.sqsStub.queueUrls.toSet, Set(QueueUrl))
    assert(f.calls.contains("sqs") && f.calls.contains("titan"))
  }

  test("--queue sqs --skip-enqueue sends nothing; CONFIRM_RUN_MISMATCH refuses before any send") {
    val path = write(configText(extra = queueKeys))
    val cfg = RagIngestConfig.load(path).toOption.get
    val f = new FakeLiveFactory
    val uri = planned(f, cfg)
    val out = mutable.ArrayBuffer.empty[String]
    val other = "run1:00000000-0000-4000-8000-0000000000f9"
    val bad = args(path.toString, uri, "--queue", "sqs").updated(12, other)
    assertEquals(RagCorpusMain.run(bad, out += _, (_, _, _) => f), 2)
    assert(out.last.contains("CONFIRM_RUN_MISMATCH"), out.last)
    assert(f.sqsStub.batchSends.isEmpty)
    // A consumer of an empty queue: nothing enqueued, nothing leased, the attempt is not complete.
    val code = RagCorpusMain.run(
      args(path.toString, uri, "--queue", "sqs", "--skip-enqueue"),
      out += _,
      (_, _, _) => f
    )
    assert(f.sqsStub.batchSends.isEmpty)
    val j = ujson.read(out.last)
    assertEquals(j("enqueued"), ujson.Null)
    assertEquals(j("queue").str, "sqs")
    assertEquals(code, if (j("succeeded").bool) 0 else 1)
    assertEquals(j("counters").obj.get("vectorsWritten").map(_.num).getOrElse(0.0), 0.0)
  }

  test("--queue manifest (the default) keeps the manifest queue; no SQS client is asked for") {
    val path = write(configText(extra = queueKeys))
    val cfg = RagIngestConfig.load(path).toOption.get
    val f = new FakeLiveFactory
    val uri = planned(f, cfg)
    val out = mutable.ArrayBuffer.empty[String]
    val code =
      RagCorpusMain.run(args(path.toString, uri, "--queue", "manifest"), out += _, (_, _, _) => f)
    assertEquals(code, 0, out.mkString("\n"))
    val j = ujson.read(out.last)
    assertEquals((j("queue").str, j("enqueued")), ("manifest", ujson.Null))
    assertEquals(j("counters")("vectorsWritten").num, 15.0)
    assert(!f.calls.contains("sqs"))
  }
}
