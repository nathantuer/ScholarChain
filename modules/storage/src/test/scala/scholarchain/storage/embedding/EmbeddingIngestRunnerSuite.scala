package scholarchain.storage.embedding

import munit.FunSuite
import scholarchain.core.model.LoadTarget
import scholarchain.storage.fixtures.EmbeddingFixtures.*
import scholarchain.storage.fixtures.LoaderFixtures.*
import scholarchain.storage.fixtures.ServiceErrors
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.*
import scholarchain.storage.repo.*
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.testkit.*
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.*

/**
 * The queue and the runner on the fakes (STORAGE.md sections 16.4, 16.5, 16.11:
 * `ManifestWorkQueueSuite`, `EmbeddingIngestRunnerSuite`). No sleeping: every retrier is `noWait`.
 */
class EmbeddingIngestRunnerSuite extends FunSuite {

  private val embedPolicy = RetryPolicy(5, 200L, 20000L, 120000L)

  private final class Env(createIndexes: Boolean = true) {
    val objects = new FakeObjectStore
    val vectors = new FakeVectorStore
    val table = fakeTable()
    val ledgerTable = fakeTable()
    val registry = new ArtifactRegistry(ops(table), () => Now)
    val ledger = new RunLedger(ops(ledgerTable), 300000L)
    val bindings = new IndexBindings(ops(table))
    if (createIndexes)
      IndexSchemas.all(EmbDim).toOption.get.foreach(s => vectors.createIndex(s.spec))
    def plan(
        units: Vector[CorpusUnit] = corpus,
        ingest: String = IngestRun1,
        bounds: PlanBounds = PlanBounds()
    ): String = {
      val r = new EmbeddingPlanner(objects, bindings, retrier).plan(request(ingest, bounds), units)
      assertEquals(r.code, None, r.detail)
      r.manifestUri.get
    }
    def runner(prices: Map[String, UnitPrice] = Map()) = new EmbeddingIngestRunner(
      objects,
      vectors,
      registry,
      ledger,
      bindings,
      retrier,
      Retrier.noWait(embedPolicy),
      () => Now,
      IngestConfig(StoreRoot, VStore, "code-v1", prices = prices)
    )
    def ingest(uri: String, attempt: String, e: Embedder, verify: Boolean = false): IngestResult =
      runner().ingest(uri, attempt, e, verify, allowOffline = true)
    def stored: Vector[(String, Vector[VectorRecord])] =
      IndexSchemas.all(EmbDim).toOption.get.map(s => s.name -> vectors.contents(s.name))
    def objectBytes: Vector[(String, Vector[Byte])] =
      objects.locations.map(l => l.key -> objects.get(l).toOption.flatten.get.bytes.toVector)
    def units(uri: String): Vector[ManifestUnit] =
      ManifestReading
        .readUri(objects, retrier, uri)
        .flatMap(ManifestReading.readUnits(objects, retrier, _))
        .toOption
        .get
    def header(run: String) = ledger.header(run).toOption.flatten
    def state(run: String) = header(run).flatMap(_.get("state"))
  }

  private def statuses(r: IngestResult) = r.outcomes.map(_.status).distinct

  test("queue: fixed batches per index; receiveCount from earlier attempts; resume; dead letter") {
    val e = new Env
    val uri = e.plan(bounds = PlanBounds(putBatchSize = 2))
    val m = ManifestReading.readUri(e.objects, retrier, uri).toOption.get
    val bs = ManifestWorkQueue.specs(m.header).toOption.get
    assertEquals(
      bs.map(b => b.index -> b.size),
      Vector(
        "paper-abstract-v1" -> 1,
        "researcher-profile-v1" -> 2,
        "researcher-profile-v1" -> 2,
        "researcher-profile-v1" -> 1,
        "topic-institution-summary-v1" -> 1
      )
    )
    assertEquals(ManifestWorkQueue.specs(m.header), Right(bs)) // identical in every attempt
    def parts = new ManifestParts(e.objects, retrier, m)
    val q = new ManifestWorkQueue(
      parts,
      Map(0 -> BatchHistory(0, true), 1 -> BatchHistory(2, false), 2 -> BatchHistory(3, false)),
      false
    )
    assertEquals(q.resumed.map(_.number), Vector(0))
    assertEquals(q.deadLettered.map(_.number), Vector(2))
    val leased = q.lease(10).toOption.get
    assertEquals(leased.map(l => l.batch.number -> l.receiveCount), Vector(1 -> 3, 3 -> 1, 4 -> 1))
    assertEquals(leased.map(_.batch.units.size), Vector(2, 1, 1))
    assertEquals(q.fail(leased.head, "X", retryable = true), Right(LeaseResult.DeadLettered))
    assertEquals(q.fail(leased(1), "X", retryable = true), Right(LeaseResult.Requeued))
    assertEquals(q.fail(leased(2), "X", retryable = false), Right(LeaseResult.DeadLettered))
    assertEquals(q.release(leased(1), "EMBEDDING_FATAL:X"), Right(()))
    assertEquals(q.released.toVector, Vector(3 -> "EMBEDDING_FATAL:X"))
    assertEquals(q.lease(1), Right(Vector()))
    assertEquals(
      new ManifestWorkQueue(parts, Map(0 -> BatchHistory(0, true)), verify = true).resumed,
      Vector()
    )
  }

  test(
    "first run: literal counters, documents before vectors, occupants LOADED, ledger and binding"
  ) {
    val e = new Env
    val uri = e.plan()
    val emb = new FakeEmbedder()
    val r = e.ingest(uri, Attempt1, emb)
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals(statuses(r), Vector(UnitStatus.Completed))
    val c = r.counters
    assertEquals(
      Vector(
        "unitsPlanned",
        "completed",
        "embedCalls",
        "getCalls",
        "putCalls",
        "vectorsWritten",
        "documentsCreated",
        "documentsUnchanged",
        "batchesResumed",
        "embedRetries",
        "putRetries"
      )
        .map(k => k -> c.getOrElse(k, 0L)),
      Vector(
        "unitsPlanned" -> 7L,
        "completed" -> 7L,
        "embedCalls" -> 3L,
        "getCalls" -> 3L,
        "putCalls" -> 3L,
        "vectorsWritten" -> 7L,
        "documentsCreated" -> 8L,
        "documentsUnchanged" -> 0L, // the parent is written once, by its carrier chunk
        "batchesResumed" -> 0L,
        "embedRetries" -> 0L,
        "putRetries" -> 0L
      )
    )
    assertEquals(c("inputChars"), corpusChars)
    assertEquals(emb.calls.map(_._2).distinct.toVector, Vector(EmbedPurpose.Document))
    // Every stored textS3Uri resolves to a stored document (G3).
    e.stored.flatMap(_._2).foreach { v =>
      val MetadataValue.Str(u) = v.metadata("textS3Uri"): @unchecked
      assert(e.objects.get(S3Uri.parse(u).toOption.get).toOption.flatten.isDefined, u)
      assertEquals(v.metadata("embeddingModel"), MetadataValue.Str(descriptor.version))
      assertEquals(v.metadata("ingestRunId"), MetadataValue.Str(IngestRun1))
    }
    assertEquals(
      e.stored.map(x => x._1 -> x._2.size).filter(_._2 > 0),
      Vector(
        "researcher-profile-v1" -> 5,
        "paper-abstract-v1" -> 1,
        "topic-institution-summary-v1" -> 1
      )
    )
    Vector("paper-abstract-v1", "researcher-profile-v1", "topic-institution-summary-v1").foreach {
      n =>
        assertEquals(
          e.registry
            .occupant(VStore, OccupantSlot.Index(n))
            .toOption
            .flatten
            .map(o => (o.state, o.loadRunId)),
          Some(OccupantState.Loaded -> Attempt1)
        )
        assertEquals(
          e.bindings.get(VStore, n).toOption.flatten.map(b => (b.embeddingModel, b.ingestRunIds)),
          Some(descriptor.version -> Vector(IngestRun1))
        )
    }
    assertEquals(e.state(Attempt1), Some(AttrValue.S("SUCCEEDED")))
    val steps = e.ledger.steps(Attempt1, LoadTarget.S3Vectors, 20).toOption.get
    assertEquals(
      steps.map(s => s.sk -> s.state),
      Vector(
        "STEP#S3_VECTORS#BATCH#00000" -> StepState.Succeeded,
        "STEP#S3_VECTORS#BATCH#00001" -> StepState.Succeeded,
        "STEP#S3_VECTORS#BATCH#00002" -> StepState.Succeeded
      )
    )
    // Registration (m11) holds the attempt; its manifestSha256 is the header's.
    val iStore = e.runner().ingestStore(IngestRun1).toOption.get
    assertEquals(
      e.registry.registryRun(iStore, GraphRunId).toOption.flatten.map(_.loadRunIds),
      Some(Vector(Attempt1))
    )
    assert(
      r.reportUri.exists(
        _.endsWith("/attempt=run-00000000-0000-4000-8000-0000000000a1/load-report.json")
      ),
      r.reportUri.toString
    )
  }

  private def corpusChars: Long =
    (Vector(researcherSummary, researcherSummaryB, workSummary, topicSummary).map(
      _.text
    ) ++ longChunks.map(_.text))
      .map(t => t.codePointCount(0, t.length).toLong)
      .sum

  test(
    "rerun of the same manifest: batches resumed, zero embed, get and put calls, store byte-identical"
  ) {
    val e = new Env
    val uri = e.plan()
    e.ingest(uri, Attempt1, new FakeEmbedder())
    val (vs, os) = (e.stored, e.objectBytes.filterNot(_._1.contains("/reports/")))
    val emb = new FakeEmbedder()
    val r = e.ingest(uri, Attempt2, emb)
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals((r.counter("batchesResumed"), r.counter("unitsResumed")), (3L, 7L))
    assertEquals((emb.callCount, r.counter("putCalls"), r.counter("getCalls")), (0, 0L, 0L))
    assertEquals(e.stored, vs)
    assertEquals(e.objectBytes.filterNot(_._1.contains("/reports/")), os)
    // One ledger key per attempt; the first header was never reopened.
    assertEquals(
      (e.state(Attempt1), e.state(Attempt2)),
      (Some(AttrValue.S("SUCCEEDED")), Some(AttrValue.S("SUCCEEDED")))
    )
    assertEquals(e.header(Attempt1).flatMap(_.get("version")), Some(AttrValue.N(2)))
  }

  test("--verify: every unit SKIPPED_UNCHANGED, zero embed and put calls, nothing written") {
    val e = new Env
    val uri = e.plan()
    e.ingest(uri, Attempt1, new FakeEmbedder())
    val before = e.objectBytes
    val emb = new FakeEmbedder()
    val r = e.ingest(uri, Attempt3, emb, verify = true)
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals(statuses(r), Vector(UnitStatus.SkippedUnchanged))
    assertEquals((emb.callCount, r.counter("putCalls"), r.counter("getCalls")), (0, 0L, 3L))
    assertEquals(e.objectBytes, before)
    assertEquals(e.header(Attempt3), None)
    // Verify before any ingest: units are not present.
    val f = new Env
    val v = f.ingest(f.plan(), Attempt1, new FakeEmbedder(), verify = true)
    assert(!v.succeeded)
    assertEquals(v.outcomes.flatMap(_.reason).distinct, Vector("NOT_INGESTED"))
  }

  test(
    "a new ingest run of the same corpus: all SKIPPED_UNCHANGED, no document written, no embedding"
  ) {
    val e = new Env
    e.ingest(e.plan(), Attempt1, new FakeEmbedder())
    val (vs, docs) = (e.stored, e.objectBytes.filter(_._1.contains("-doc/")))
    val emb = new FakeEmbedder()
    val r = e.ingest(e.plan(ingest = IngestRun2), Attempt2, emb)
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals(statuses(r), Vector(UnitStatus.SkippedUnchanged))
    assertEquals((emb.callCount, r.counter("putCalls"), r.counter("documentsCreated")), (0, 0L, 0L))
    assertEquals(e.stored, vs)
    assertEquals(e.objectBytes.filter(_._1.contains("-doc/")), docs)
  }

  test(
    "changed content for a slot in a later run: a new key, the old vector kept, SLOT_KEY_CHANGED planned"
  ) {
    val e = new Env
    e.ingest(e.plan(), Attempt1, new FakeEmbedder())
    val edited = summary(
      scholarchain.core.model.SummarySubjectType.Researcher,
      researcherA,
      "Josiah Carberry, a new text.",
      researcherSummary.evidenceIds,
      researcherSummary.metricsUsed
    )
    val p = new EmbeddingPlanner(e.objects, e.bindings, retrier)
      .plan(request(IngestRun2), Vector(rUnit.copy(summary = edited)))
    assertEquals(p.rejected.map(_.reason), Vector("SLOT_KEY_CHANGED"))
    assert(
      e.vectors
        .contents(IndexSchemas.ResearcherProfile)
        .exists(_.key == researcherSummary.summaryId)
    )
  }

  test("KEY_TEXT_CONFLICT and STALE_MODEL: never overwritten; the run ends FAILED") {
    val e = new Env
    val uri = e.plan(Vector(rUnit, tUnit))
    val us = e.units(uri)
    val r0 = us.find(_.vectorKey == researcherSummary.summaryId).get
    val t0 = us.find(_.vectorKey == topicSummary.summaryId).get
    val forged = VectorRecord(
      r0.vectorKey,
      FakeEmbedder.vectorOf("x", EmbDim),
      r0.metadata + ("textHash" -> MetadataValue.Str("sha256:" + "0" * 64))
    )
    val stale = VectorRecord(
      t0.vectorKey,
      FakeEmbedder.vectorOf("y", EmbDim),
      t0.metadata + ("embeddingModel" -> MetadataValue.Str(
        "emb1;bedrock;old;d4;l2;cosine;in=identity"
      ))
    )
    e.vectors.putVectors(r0.index, Vector(forged))
    e.vectors.putVectors(t0.index, Vector(stale))
    val r = e.ingest(uri, Attempt1, new FakeEmbedder())
    assert(!r.succeeded)
    assertEquals(r.code, Some("UNITS_REJECTED"))
    assertEquals(
      r.outcomes.map(o => o.vectorKey -> o.reason).toSet,
      Set(r0.vectorKey -> Some("KEY_TEXT_CONFLICT"), t0.vectorKey -> Some("STALE_MODEL"))
    )
    assertEquals(e.vectors.contents(r0.index), Vector(forged))
    assertEquals(e.state(Attempt1), Some(AttrValue.S("FAILED")))
    assertEquals(r.counter("documentsCreated"), 0L) // rejected units write no document
  }

  test(
    "refusals before any write: INDEX_MODEL_MISMATCH, INDEX_NOT_FOUND, INDEX_SPEC_MISMATCH, other run, offline, embedder"
  ) {
    val e = new Env
    val uri = e.plan()
    val other = descriptor.copy(modelId = "other-model")
    assert(e.bindings.bind(VStore, IndexSchemas.PaperAbstract, GraphRunId, other).isRight)
    val before = e.objectBytes
    assertEquals(e.ingest(uri, Attempt1, new FakeEmbedder()).code, Some("INDEX_MODEL_MISMATCH"))
    assertEquals(e.objectBytes.filterNot(_._1.contains("/reports/")), before) // a report is written
    assertEquals(e.header(Attempt1), None)
    val f = new Env(createIndexes = false)
    assertEquals(f.ingest(f.plan(), Attempt1, new FakeEmbedder()).code, Some("INDEX_NOT_FOUND"))
    val g = new Env(createIndexes = false)
    IndexSchemas.all(8).toOption.get.foreach(s => g.vectors.createIndex(s.spec))
    assertEquals(g.ingest(g.plan(), Attempt1, new FakeEmbedder()).code, Some("INDEX_SPEC_MISMATCH"))
    val h = new Env
    h.registry.claim(
      VStore,
      OccupantSlot.Index(IndexSchemas.PaperAbstract),
      OtherGraphRunId,
      LoadRunC
    )
    assertEquals(
      h.ingest(h.plan(), Attempt1, new FakeEmbedder()).code,
      Some("INDEX_HOLDS_OTHER_RUN")
    )
    val i = new Env
    val iu = i.plan()
    assertEquals(
      i.runner().ingest(iu, Attempt1, new FakeEmbedder()).code,
      Some("OFFLINE_EMBEDDER_REFUSED")
    )
    assertEquals(
      i.ingest(iu, Attempt1, new FakeEmbedder(dimension = 8)).code,
      Some("EMBEDDER_MISMATCH")
    )
  }

  test("SUMMARY_DOC_CONFLICT: other bytes at a document key reject that unit only") {
    val e = new Env
    val uri = e.plan(Vector(rUnit, tUnit))
    val t0 = e.units(uri).find(_.vectorKey == topicSummary.summaryId).get
    e.objects.seed(S3Uri.parse(t0.document.uri).toOption.get, "other".getBytes("UTF-8"), Map.empty)
    val r = e.ingest(uri, Attempt1, new FakeEmbedder())
    assertEquals(r.outcomes.map(_.reason).flatten, Vector("SUMMARY_DOC_CONFLICT"))
    assertEquals(r.counter("completed"), 1L)
  }

  test("transient embed errors retried 5 times then RETRIES_EXHAUSTED; non-retryable not retried") {
    val e = new Env
    val uri = e.plan(Vector(rUnit))
    val emb = new FakeEmbedder()
    emb.failNext(EmbedError("ThrottlingException", "slow", retryable = true), 5)
    val r = e.ingest(uri, Attempt1, emb)
    assertEquals(
      r.outcomes.map(o => (o.status, o.reason, o.retries)),
      Vector((UnitStatus.Failed, Some("RETRIES_EXHAUSTED"), 4))
    )
    assertEquals((emb.callCount, r.counter("embedCalls"), r.counter("embedRetries")), (5, 5L, 4L))
    val f = new Env
    val emb2 = new FakeEmbedder()
    emb2.failNext(EmbedError("ValidationException", "bad", retryable = false))
    val r2 = f.ingest(f.plan(Vector(rUnit)), Attempt1, emb2)
    assertEquals(
      r2.outcomes.map(o => (o.status, o.reason)),
      Vector((UnitStatus.DeadLettered, Some("EMBEDDING_REJECTED:ValidationException")))
    )
    assertEquals(emb2.callCount, 1)
    assertEquals(r2.code, Some("DEAD_LETTERED"))
  }

  test("transient PutVectors errors are retried with recorded counts; AccessDenied is FAIL_FAST") {
    val e = new Env
    val uri = e.plan(Vector(rUnit))
    e.vectors.injector.inject(FakeVectorStore.Ops.PutVectors, serverError, serverError)
    val r = e.ingest(uri, Attempt1, new FakeEmbedder())
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals((r.counter("putCalls"), r.counter("putRetries")), (3L, 2L))
    assertEquals(r.outcomes.head.retries, 2)
    val f = new Env
    val fu = f.plan(Vector(rUnit))
    f.vectors.injector
      .inject(FakeVectorStore.Ops.PutVectors, InjectedFailure(ServiceErrors.AccessDenied))
    val r2 = f.ingest(fu, Attempt1, new FakeEmbedder())
    assertEquals(r2.code, Some("FAIL_FAST"))
  }

  // N-MINOR-6 (R-P8-2): the store-side fatal path end to end, for a service AccessDenied and for
  // a credential-provider failure mapped by AwsErrors (N-MINOR-1).
  Vector(
    "AccessDenied" -> ServiceErrors.AccessDenied,
    "credential provider" -> scholarchain.storage.aws.AwsErrors.fromThrowable(
      software.amazon.awssdk.core.exception.SdkClientException
        .builder()
        .message("Unable to load credentials from any of the providers in the chain")
        .build()
    )
  ).foreach { (name, err) =>
    test(s"N-MINOR-6: $name on PutVectors is STORE_FATAL, released, completed by a later attempt") {
      val e = new Env
      val uri = e.plan(Vector(rUnit))
      e.vectors.injector.inject(FakeVectorStore.Ops.PutVectors, InjectedFailure(err))
      val r = e.ingest(uri, Attempt1, new FakeEmbedder())
      val reason = s"STORE_FATAL:${err.code}"
      assertEquals((r.succeeded, r.code), (false, Some("FAIL_FAST")))
      assertEquals(
        r.detail,
        s"$reason on batch 0; the batch stays receivable for a later attempt"
      )
      assertEquals(
        r.outcomes.map(o => (o.status, o.reason)),
        Vector(UnitStatus.Failed -> Some(reason))
      )
      assertEquals((r.counter("putCalls"), r.counter("putRetries")), (1L, 0L)) // not retried
      assertEquals((r.counter("deadLettered"), r.counter("vectorsWritten")), (0L, 0L))
      assertEquals(r.report.get("fatalError").str, reason)
      val s0 = e.ledger.step(Attempt1, StepRef.Batch(LoadTarget.S3Vectors, 0)).toOption.flatten.get
      assertEquals(s0.state, StepState.Failed)
      assertEquals(
        Vector("lastError", "fatal", "deadLettered").map(s0.item.get),
        Vector(Some(AttrValue.S(reason)), Some(AttrValue.Bool(true)), Some(AttrValue.Bool(false)))
      )
      assertEquals(e.vectors.contents(IndexSchemas.ResearcherProfile), Vector())
      // Released, not dead-lettered: a later attempt with a working store leases and completes it.
      val ok = new FakeEmbedder()
      val r2 = e.ingest(uri, Attempt2, ok)
      assert(r2.succeeded, s"${r2.code} ${r2.detail}")
      assertEquals(r2.outcomes.map(_.status), Vector(UnitStatus.Completed))
      assertEquals((ok.callCount, r2.counter("deadLettered")), (1, 0L))
      val s1 = e.ledger.step(Attempt2, StepRef.Batch(LoadTarget.S3Vectors, 0)).toOption.flatten.get
      assertEquals(s1.item.get("receiveCount"), Some(AttrValue.N(1)))
      assertEquals(
        e.vectors.contents(IndexSchemas.ResearcherProfile).map(_.key),
        r.outcomes.map(_.vectorKey)
      )
    }
  }

  test("each embedding answer check fails its units: count, dimension, non-finite, normalization") {
    val cases = Vector[(Vector[String] => EmbedResult, String)](
      (_ => EmbedResult(Vector(), None, 1L), "EMBEDDING_COUNT_MISMATCH"),
      (_ => EmbedResult(Vector(Vector(1f, 0f)), None, 1L), "DIMENSION_MISMATCH"),
      (_ => EmbedResult(Vector(Vector(Float.NaN, 0f, 0f, 0f)), None, 1L), "NON_FINITE_VALUE"),
      (_ => EmbedResult(Vector(Vector(2f, 0f, 0f, 0f)), None, 1L), "NOT_NORMALIZED")
    )
    cases.foreach { (f, code) =>
      val e = new Env
      val emb = new FakeEmbedder()
      emb.answer(f)
      val r = e.ingest(e.plan(Vector(rUnit)), Attempt1, emb)
      assertEquals(r.outcomes.flatMap(_.reason), Vector(code), code)
      assertEquals(r.counter("vectorsWritten"), 0L)
    }
  }

  test("OCCUPANT_LOST: abandoned and re-claimed during embedding; nothing put") {
    val e = new Env
    val uri = e.plan(Vector(rUnit))
    val emb = new FakeEmbedder()
    emb.answer { texts =>
      val slot = OccupantSlot.Index(IndexSchemas.ResearcherProfile)
      e.registry.abandonLoad(VStore, slot, Attempt1, GraphRunId)
      e.registry.claim(VStore, slot, GraphRunId, LoadRunC)
      EmbedResult(texts.map(FakeEmbedder.vectorOf(_, EmbDim)), None, 1L)
    }
    val r = e.ingest(uri, Attempt1, emb)
    assertEquals(r.code, Some("OCCUPANT_LOST"))
    assertEquals(e.vectors.contents(IndexSchemas.ResearcherProfile), Vector())
  }

  test(
    "partial run: batch 2 fails, a second attempt embeds only that batch; dead letter after 3 attempts"
  ) {
    val e = new Env
    val uri = e.plan()
    // Batch 0 (paper) succeeds; batch 1 (researcher) exhausts its 5 embed attempts.
    val first = new FakeEmbedder() {
      private var n = 0
      override def embed(texts: Vector[String], purpose: EmbedPurpose) = {
        n += 1
        if (n >= 2 && n <= 6) Left(EmbedError("ThrottlingException", "slow", true))
        else super.embed(texts, purpose)
      }
    }
    val r1 = e.ingest(uri, Attempt1, first)
    assert(!r1.succeeded)
    assertEquals(
      r1.outcomes.groupBy(_.status).view.mapValues(_.size).toMap,
      Map(UnitStatus.Completed -> 2, UnitStatus.Failed -> 5)
    )
    assertEquals(e.state(Attempt1), Some(AttrValue.S("FAILED")))
    val second = new FakeEmbedder()
    val r2 = e.ingest(uri, Attempt2, second)
    assert(r2.succeeded, s"${r2.code} ${r2.detail}")
    assertEquals(
      (second.callCount, r2.counter("batchesResumed"), r2.counter("completed")),
      (1, 2L, 5L)
    )
    // Dead letter: the same batch fails in 3 attempts; the 4th never leases it.
    val f = new Env
    val fu = f.plan()
    def failing = new FakeEmbedder() {
      override def embed(texts: Vector[String], purpose: EmbedPurpose) =
        if (texts.exists(_.contains("Carberry")) || texts.size > 1)
          Left(EmbedError("ThrottlingException", "slow", true))
        else super.embed(texts, purpose)
    }
    Vector(Attempt1, Attempt2, Attempt3).foreach(a => f.ingest(fu, a, failing))
    val last = new FakeEmbedder()
    val r4 = f.ingest(fu, Attempt4, last)
    assertEquals(r4.code, Some("DEAD_LETTERED"))
    assert(r4.counter("deadLettered") > 0L)
    assertEquals(last.callCount, 0)
    assertEquals(f.state(Attempt4), Some(AttrValue.S("FAILED")))
  }

  test(
    "put batches follow putBatchSize: 5 researcher units at 2 per batch are 3 PutVectors calls"
  ) {
    val e = new Env
    val r = e.ingest(e.plan(bounds = PlanBounds(putBatchSize = 2)), Attempt1, new FakeEmbedder())
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals(r.counter("putCalls"), 5L)
    assertEquals(e.ledger.steps(Attempt1, LoadTarget.S3Vectors, 20).toOption.get.size, 5)
  }

  test("costAndObjects: literal counts, UNPRICED and ASSUMPTION labels; report written") {
    val e = new Env
    val uri = e.plan()
    val prices = Map(
      "embedding.input-tokens.per-million" -> UnitPrice(
        BigDecimal("0.02"),
        UnitPrice.Assumption,
        "configured, not verified"
      )
    )
    val r = e.runner(prices).ingest(uri, Attempt1, new FakeEmbedder(), allowOffline = true)
    val co = r.report.get("costAndObjects")
    assertEquals(co("s3Objects")("summaryDocuments")("count").num, 5.0)
    assertEquals(co("s3Objects")("chunkDocuments")("count").num, 3.0)
    assertEquals(co("s3Objects")("reportObjects")("count").num, 4.0)
    assertEquals(co("s3Objects")("manifestParts")("count").num, 1.0)
    assertEquals(co("vectorsPerIndex")("researcher-profile-v1").num, 5.0)
    assertEquals(
      (co("embedCalls").num, co("putVectorsCalls").num, co("getVectorsCalls").num),
      (3.0, 3.0, 3.0)
    )
    val lines = co("costEstimate")("lines").arr.map(l => l("line").str -> l("status").str).toMap
    assertEquals(lines("embeddingInputTokens"), "ASSUMPTION")
    assertEquals(lines("s3VectorsPutBytes"), "UNPRICED")
    assertEquals(co("costEstimate")("label").str, "ESTIMATE")
    assertEquals(r.report.get("documentRole").str, "DESCRIPTIVE_CONTEXT")
    val loc = S3Uri.parse(r.reportUri.get).toOption.get
    assert(e.objects.get(loc).toOption.flatten.isDefined)
    val outcomesUri = r.reportUri.get.replace("load-report.json", "unit-outcomes.jsonl")
    val lines2 = new String(
      e.objects.get(S3Uri.parse(outcomesUri).toOption.get).toOption.flatten.get.bytes,
      "UTF-8"
    ).split("\n").toVector
    assertEquals(
      lines2.map(l => UnitOutcome.fromJson(ujson.read(l)).map(_.status)),
      Vector.fill(7)(Right(UnitStatus.Completed))
    )
    // N-NIT-6, repair-06: 8 document PUTs (7 units, the parent once) in the counter; the 4 report
    // PUTs only in `reportPutRequests`; the priced line is the sum of both.
    assertEquals((co("s3PutRequests").num, r.counter("s3PutRequests")), (8.0, 8L))
    assertEquals(co("reportPutRequests").num, 4.0)
    val putLine = co("costEstimate")("lines").arr.find(_("line").str == "s3PutRequests").get
    assertEquals((putLine("status").str, putLine("quantity").num), ("UNPRICED", 0.012))
  }

  test("N-NIT-6: s3PutRequests counts already-present and retried PUTs, not only created objects") {
    val e = new Env
    val uri = e.plan(Vector(rUnit))
    // Attempt 1 creates the document, then stops on a fatal PutVectors error.
    e.vectors.injector
      .inject(FakeVectorStore.Ops.PutVectors, InjectedFailure(ServiceErrors.AccessDenied))
    val r1 = e.ingest(uri, Attempt1, new FakeEmbedder())
    assertEquals(r1.code, Some("FAIL_FAST"))
    assertEquals((r1.counter("documentsCreated"), r1.counter("s3PutRequests")), (1L, 1L))
    // Attempt 2: the first PUT fails with a server error and is retried; the retry finds the same
    // content already present (a 412 on S3). Two PUT requests, no object created.
    e.objects.injector.inject(FakeObjectStore.Ops.Put, InjectedFailure(StoreError.serverError()))
    val price = UnitPrice(BigDecimal("0.005"), UnitPrice.Assumption, "configured, not verified")
    val r2 = e
      .runner(Map("s3.put-requests.per-thousand" -> price))
      .ingest(uri, Attempt2, new FakeEmbedder(), allowOffline = true)
    assert(r2.succeeded, s"${r2.code} ${r2.detail}")
    assertEquals(
      (r2.counter("documentsCreated"), r2.counter("documentsUnchanged")),
      (0L, 1L)
    )
    val co = r2.report.get("costAndObjects")
    assert(!co("s3Objects").obj.contains("summaryDocuments"), co.toString)
    assertEquals((co("s3PutRequests").num, co("reportPutRequests").num), (2.0, 4.0))
    val line = co("costEstimate")("lines").arr.find(_("line").str == "s3PutRequests").get
    assertEquals((line("status").str, line("quantity").num), ("ASSUMPTION", 0.006))
  }

  private def ledgerCounters(e: Env, attempt: String): Map[String, Long] =
    e.ledger.header(attempt).toOption.flatten.flatMap(_.get("counters")) match {
      case Some(AttrValue.M(m)) => m.collect { case (k, AttrValue.N(n)) => k -> n.toLong }
      case _ => Map.empty
    }

  test("repair-06: RunLedger header counters equal the result counters, s3PutRequests included") {
    // A succeeding attempt, then a failing attempt with a retried document PUT.
    val e = new Env
    val uri = e.plan()
    val r1 = e.ingest(uri, Attempt1, new FakeEmbedder())
    assert(r1.succeeded, s"${r1.code} ${r1.detail}")
    val l1 = ledgerCounters(e, Attempt1)
    assertEquals(l1, r1.counters)
    assertEquals((l1("s3PutRequests"), r1.counter("s3PutRequests")), (8L, 8L))
    assertEquals(r1.report.get("costAndObjects")("reportPutRequests").num, 4.0)

    val e2 = new Env
    val uri2 = e2.plan(Vector(rUnit))
    e2.objects.injector.inject(FakeObjectStore.Ops.Put, InjectedFailure(StoreError.serverError()))
    e2.vectors.injector
      .inject(FakeVectorStore.Ops.PutVectors, InjectedFailure(ServiceErrors.AccessDenied))
    val r2 = e2.ingest(uri2, Attempt1, new FakeEmbedder())
    assertEquals(r2.code, Some("FAIL_FAST"))
    val l2 = ledgerCounters(e2, Attempt1)
    assertEquals(l2, r2.counters)
    assertEquals(l2("s3PutRequests"), 2L)
  }
}
