package scholarchain.storage.embedding

import scala.collection.mutable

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
import scholarchain.storage.uri.{S3Location, S3Uri}
import scholarchain.storage.vectors.*

/**
 * Review R-P8 repairs on the fakes (STORAGE.md section 16.0): fatal embedding errors (MAJOR-1),
 * bounded manifest residency and the parent stored once (MAJOR-2), batch retryability (MINOR-1),
 * fail-closed reads (MINOR-2), measured costs and queries (MINOR-4), cross-attempt rejections and
 * fail-fast (MINOR-6), metadata-only gets, step keys and verify (NIT-6, 7, 8). No sleeping.
 */
class EmbeddingRepairSuite extends FunSuite {

  private val embedPolicy = RetryPolicy(5, 200L, 20000L, 120000L)

  /** Counts `get` calls per object key; everything else is forwarded. */
  private final class CountingObjects(val inner: FakeObjectStore) extends ObjectStore {
    val gets: mutable.Map[String, Int] = mutable.Map.empty
    def putIfAbsent(loc: S3Location, bytes: Array[Byte], sha256: String, runId: String) =
      inner.putIfAbsent(loc, bytes, sha256, runId)
    def head(loc: S3Location) = inner.head(loc)
    def get(loc: S3Location) = { gets(loc.key) = gets.getOrElse(loc.key, 0) + 1; inner.get(loc) }
    def digest(loc: S3Location) = inner.digest(loc)
    def listKeys(bucket: String, prefix: String, maxKeys: Int) =
      inner.listKeys(bucket, prefix, maxKeys)
  }

  /** A ledger table whose `get`/`update` of chosen keys fail with AccessDenied once armed. */
  private final class FailingTable(inner: KeyValueTable) extends KeyValueTable {
    val failGet: mutable.Set[ItemKey] = mutable.Set.empty
    val failUpdate: mutable.Set[ItemKey] = mutable.Set.empty
    def tableName: String = inner.tableName
    def get(key: ItemKey, consistent: Boolean) =
      if (failGet.contains(key)) Left(ServiceErrors.AccessDenied) else inner.get(key, consistent)
    def put(item: Item, condition: Option[Condition]) = inner.put(item, condition)
    def update(k: ItemKey, c: Condition, set: Map[String, AttrValue], remove: Set[String]) =
      if (failUpdate.contains(k)) Left(ServiceErrors.AccessDenied)
      else inner.update(k, c, set, remove)
    def query(
        pk: String,
        skPrefix: Option[String],
        limit: Int,
        start: Option[ItemKey],
        consistent: Boolean
    ) = inner.query(pk, skPrefix, limit, start, consistent)
    def batchPut(items: Vector[Item]) = inner.batchPut(items)
  }

  private final class Env {
    val fake = new FakeObjectStore
    val objects = new CountingObjects(fake)
    val vectors = new FakeVectorStore
    val table = fakeTable()
    val ledgerTable = new FailingTable(fakeTable())
    val registry = new ArtifactRegistry(ops(table), () => Now)
    val ledger = new RunLedger(ops(ledgerTable), 300000L)
    val bindings = new IndexBindings(ops(table))
    IndexSchemas.all(EmbDim).toOption.get.foreach(s => vectors.createIndex(s.spec))
    def plan(units: Vector[CorpusUnit] = corpus, bounds: PlanBounds = PlanBounds()): String = {
      val r =
        new EmbeddingPlanner(objects, bindings, retrier).plan(request(IngestRun1, bounds), units)
      assertEquals(r.code, None, r.detail)
      r.manifestUri.get
    }
    def read(uri: String): ReadManifest =
      ManifestReading.readUri(objects, retrier, uri).toOption.get
    def units(uri: String): Vector[ManifestUnit] =
      ManifestReading.readUnits(objects, retrier, read(uri)).toOption.get
    def ingest(uri: String, attempt: String, e: Embedder, verify: Boolean = false): IngestResult =
      new EmbeddingIngestRunner(
        objects,
        vectors,
        registry,
        ledger,
        bindings,
        retrier,
        Retrier.noWait(embedPolicy),
        () => Now,
        IngestConfig(StoreRoot, VStore, "code-v1")
      ).ingest(uri, attempt, e, verify, allowOffline = true)
    def step(attempt: String, n: Int): Option[StepItem] =
      ledger.step(attempt, StepRef.Batch(LoadTarget.S3Vectors, n)).toOption.flatten
    def state(run: String) = ledger.header(run).toOption.flatten.flatMap(_.get("state"))
  }

  private val accessDenied =
    EmbedError(
      "AccessDeniedException",
      "User: arn:example is not authorized",
      EmbedErrorClass.Fatal
    )

  private def transient = EmbedError("ThrottlingException", "slow", retryable = true)

  test("EmbedError: class, derived retryable, the three-argument form, safe provider codes") {
    assertEquals(EmbedError("X", "m", retryable = true).errorClass, EmbedErrorClass.Transient)
    assertEquals(EmbedError("X", "m", retryable = false).errorClass, EmbedErrorClass.Invalid)
    assertEquals((accessDenied.retryable, accessDenied.fatal), (false, true))
    assertEquals(EmbedError.safeCode("Access Denied!<x>"), "AccessDeniedx")
    assertEquals(EmbedError.safeCode(" :;"), "UNKNOWN")
    assertEquals(EmbedError.safeCode("A" * 100).length, 64)
  }

  test(
    "MAJOR-1: AccessDenied on the first batch is FAIL_FAST, nothing dead-lettered, cause recorded"
  ) {
    val e = new Env
    val uri = e.plan()
    val emb = new FakeEmbedder()
    emb.failNext(accessDenied)
    val r = e.ingest(uri, Attempt1, emb)
    assertEquals(r.code, Some("FAIL_FAST"))
    assert(r.detail.contains("EMBEDDING_FATAL:AccessDeniedException"), r.detail)
    assert(!r.detail.contains("arn:example"), r.detail)
    assertEquals(emb.callCount, 1) // not retried
    assertEquals(
      r.outcomes.map(o => (o.status, o.reason)),
      Vector((UnitStatus.Failed, Some("EMBEDDING_FATAL:AccessDeniedException")))
    )
    assertEquals((r.counter("deadLettered"), r.counter("pending")), (0L, 6L))
    val s0 = e.step(Attempt1, 0).get
    assertEquals(s0.state, StepState.Failed)
    assertEquals(
      Vector("lastError", "fatal", "deadLettered").map(s0.item.get),
      Vector(
        Some(AttrValue.S("EMBEDDING_FATAL:AccessDeniedException")),
        Some(AttrValue.Bool(true)),
        Some(AttrValue.Bool(false))
      )
    )
    val rep = r.report.get
    assertEquals(rep("fatalError").str, "EMBEDDING_FATAL:AccessDeniedException")
    assertEquals(rep("unreachedBatches").arr.map(_("number").num.toInt).toVector, Vector(1, 2))
    // Three more fatal attempts never dead-letter the batch (fatal errors are not receives).
    Vector(Attempt2, Attempt3).foreach { a =>
      val f = new FakeEmbedder(); f.failNext(accessDenied)
      assertEquals(e.ingest(uri, a, f).code, Some("FAIL_FAST"))
    }
    val ok = new FakeEmbedder()
    val r4 = e.ingest(uri, Attempt4, ok)
    assert(r4.succeeded, s"${r4.code} ${r4.detail}")
    assertEquals(r4.counter("completed"), 7L)
    assertEquals(e.step(Attempt4, 0).get.item.get("receiveCount"), Some(AttrValue.N(1)))
  }

  test("MINOR-1: a batch with an INVALID then a TRANSIENT failure is not retryable") {
    val e = new Env
    val uri = e.plan(Vector(rUnit, rBUnit), PlanBounds(embedBatchSize = 1))
    val emb = new FakeEmbedder() {
      private var n = 0
      override def embed(texts: Vector[String], purpose: EmbedPurpose) = {
        n += 1
        if (n == 1) Left(EmbedError("ValidationException", "bad", retryable = false))
        else Left(transient)
      }
    }
    val r = e.ingest(uri, Attempt1, emb)
    assertEquals(
      r.outcomes.map(o => (o.status, o.reason)),
      Vector(
        (UnitStatus.DeadLettered, Some("EMBEDDING_REJECTED:ValidationException")),
        (UnitStatus.DeadLettered, Some("RETRIES_EXHAUSTED"))
      )
    )
    assertEquals(r.code, Some("DEAD_LETTERED"))
  }

  test("MINOR-6: rejections of a batch that succeeded earlier carry over to the next attempt") {
    val e = new Env
    val uri = e.plan(Vector(rUnit, tUnit, wUnit))
    val r0 = e.units(uri).find(_.vectorKey == researcherSummary.summaryId).get
    e.vectors.putVectors(
      r0.index,
      Vector(
        VectorRecord(
          r0.vectorKey,
          FakeEmbedder.vectorOf("x", EmbDim),
          r0.metadata + ("textHash" -> MetadataValue.Str("sha256:" + "0" * 64))
        )
      )
    )
    val topicFails = new FakeEmbedder() {
      override def embed(texts: Vector[String], purpose: EmbedPurpose) =
        if (texts.contains(topicSummary.text)) Left(transient) else super.embed(texts, purpose)
    }
    val r1 = e.ingest(uri, Attempt1, topicFails)
    assertEquals(r1.code, Some("UNITS_REJECTED"))
    val emb = new FakeEmbedder()
    val r2 = e.ingest(uri, Attempt2, emb)
    assert(!r2.succeeded)
    assertEquals((r2.code, r2.counter("earlierRejected")), (Some("UNITS_REJECTED"), 1L))
    assertEquals((r2.counter("batchesResumed"), r2.counter("completed")), (2L, 1L))
    assertEquals(emb.callCount, 1)
    assertEquals(e.state(Attempt2), Some(AttrValue.S("FAILED")))
  }

  test("MINOR-6: FAIL_FAST after three consecutive failed batches; the rest unreached") {
    val e = new Env
    val uri = e.plan(bounds = PlanBounds(putBatchSize = 1))
    val emb = new FakeEmbedder() {
      override def embed(texts: Vector[String], purpose: EmbedPurpose) = Left(transient)
    }
    val r = e.ingest(uri, Attempt1, emb)
    assertEquals(r.code, Some("FAIL_FAST"))
    assertEquals(r.detail, "3 consecutive failed batches")
    assertEquals((r.counter("failed"), r.counter("pending")), (3L, 4L))
    assertEquals(r.report.get("unreachedBatches").arr.size, 4)
    assertEquals(e.ledger.steps(Attempt1, LoadTarget.S3Vectors, 20).toOption.get.size, 3)
    assertEquals(r.counter("embedCalls"), 15L) // 3 batches x 5 attempts
  }

  test("NIT-8: --verify checks every batch and lists every missing unit (no fail-fast)") {
    val e = new Env
    val uri = e.plan(bounds = PlanBounds(putBatchSize = 1))
    val v = e.ingest(uri, Attempt1, new FakeEmbedder(), verify = true)
    assertEquals(v.code, Some("UNITS_NOT_COMPLETED"))
    assertEquals(v.outcomes.size, 7)
    assertEquals(v.outcomes.flatMap(_.reason).distinct, Vector("NOT_INGESTED"))
  }

  test("NIT-7: batch step keys are parsed safely; a malformed key fails closed") {
    assertEquals(EmbeddingIngestRunner.batchNumber("STEP#S3_VECTORS#BATCH#00012"), Some(12))
    Vector(
      "STEP#S3_VECTORS#BATCH#",
      "STEP#S3_VECTORS#BATCH#x1",
      "STEP#S3_VECTORS#BATCH#1234567890",
      "STEP#NEPTUNE#BATCH#00001"
    ).foreach(k => assertEquals(EmbeddingIngestRunner.batchNumber(k), None, k))
  }

  test("MINOR-2: an unreadable earlier attempt stops before any write (HISTORY_READ_FAILED)") {
    val e = new Env
    val uri = e.plan()
    assert(e.ingest(uri, Attempt1, new FakeEmbedder()).succeeded)
    e.ledgerTable.failGet += ItemKey(Attempt1, RunLedger.HeaderSk)
    val r = e.ingest(uri, Attempt2, new FakeEmbedder())
    assertEquals(r.code, Some("HISTORY_READ_FAILED"))
    assert(!r.succeeded)
    assertEquals(e.ledger.header(Attempt2), Right(None))
  }

  test("MINOR-2: an unreadable or unwritable own ledger header is never SUCCEEDED") {
    val e = new Env
    val uri = e.plan()
    e.ledgerTable.failGet += ItemKey(Attempt1, RunLedger.HeaderSk)
    val r = e.ingest(uri, Attempt1, new FakeEmbedder())
    assertEquals((r.succeeded, r.code), (false, Some("LEDGER_READ_FAILED")))
    assertEquals(r.report.get("outcome").str, "FAILED")
    val f = new Env
    val fu = f.plan()
    f.ledgerTable.failUpdate += ItemKey(Attempt1, RunLedger.HeaderSk)
    val r2 = f.ingest(fu, Attempt1, new FakeEmbedder())
    assertEquals((r2.succeeded, r2.code), (false, Some("LEDGER_FINISH_FAILED")))
    assertEquals(r2.counter("ledgerFinishFailed"), 1L)
  }

  test("MAJOR-2: the queue loads parts lazily, never more than one part resident") {
    val e = new Env
    // 7 units, 2 per part: 4 parts; the researcher batch [1..3] crosses parts 0 and 1.
    val uri = e.plan(bounds = PlanBounds(unitsPerPart = 2, putBatchSize = 3))
    val m = e.read(uri)
    assertEquals(m.header.parts.map(_.units), Vector(2, 2, 2, 1))
    val parts = new ManifestParts(e.objects, retrier, m)
    val q = new ManifestWorkQueue(parts, Map(), verify = false)
    assertEquals(
      q.specs,
      Vector(
        BatchSpec(0, "paper-abstract-v1", 0, 0),
        BatchSpec(1, "researcher-profile-v1", 1, 3),
        BatchSpec(2, "researcher-profile-v1", 4, 5),
        BatchSpec(3, "topic-institution-summary-v1", 6, 6)
      )
    )
    val leased = q.lease(10).toOption.get
    assertEquals(
      leased.map(_.batch.units.map(_.unitIndex)),
      q.specs.map(s => (s.firstUnit to s.lastUnit).toVector)
    )
    assertEquals(leased.flatMap(_.batch.units), e.units(uri))
    assertEquals(parts.partLoads, 4) // each part read once
    // Batch [1..3] carries unit 1 from part 0 into part 1 (2 units): 1 + 2 = 3 resident, within
    // unitsPerPart + putBatchSize - 1 = 4 (N-NIT-1: the unit peak is the residency measure).
    assertEquals(parts.peakResidentUnits, 3)
    assert(parts.peakResidentUnits <= 2 + 3 - 1, parts.peakResidentUnits.toString)
    // The runner reads the header once and each part once per attempt.
    e.objects.gets.clear()
    val r = e.ingest(uri, Attempt1, new FakeEmbedder())
    assert(r.succeeded, s"${r.code} ${r.detail}")
    val manifestGets = e.objects.gets.filter((k, _) => k.contains("type=embedding-manifest"))
    assertEquals(manifestGets.values.toVector.distinct, Vector(1))
    assertEquals(manifestGets.size, 5)
  }

  test("MAJOR-2: a damaged part stops the attempt with HASH_MISMATCH when it is reached") {
    val e = new Env
    val uri = e.plan(bounds = PlanBounds(unitsPerPart = 2, putBatchSize = 1))
    val p1 = S3Uri.parse(e.read(uri).header.parts(1).uri).toOption.get
    val other = new FakeObjectStore
    e.fake.locations.foreach { l =>
      val bytes =
        if (l == p1) "{}\n".getBytes("UTF-8") else e.fake.get(l).toOption.flatten.get.bytes
      other.seed(l, bytes, e.fake.head(l).toOption.flatten.get.userMetadata)
    }
    val g = new EmbeddingIngestRunner(
      other,
      e.vectors,
      e.registry,
      e.ledger,
      e.bindings,
      retrier,
      Retrier.noWait(embedPolicy),
      () => Now,
      IngestConfig(StoreRoot, VStore, "code-v1")
    ).ingest(uri, Attempt1, new FakeEmbedder(), allowOffline = true)
    assertEquals(g.code, Some("HASH_MISMATCH"))
    assertEquals(g.counter("completed"), 2L) // part 0 only
  }

  test("MAJOR-2: a chunked parent is stored once in the manifest and written once") {
    val e = new Env
    val uri = e.plan(Vector(chunkedUnit))
    val us = e.units(uri)
    assertEquals(us.size, 3)
    assertEquals(us.map(_.parentDocument.get.content.isDefined), Vector(true, false, false))
    assertEquals(us.map(_.parentDocument.get.uri).distinct.size, 1)
    val r = e.ingest(uri, Attempt1, new FakeEmbedder())
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals(
      (r.counter("documentsCreated"), r.counter("documentsUnchanged"), r.counter("parentChecks")),
      (4L, 0L, 0L)
    )
  }

  test(
    "a non-carrier chunk checks its parent by head; a missing parent is PARENT_DOCUMENT_MISSING"
  ) {
    val e = new Env
    val uri = e.plan(Vector(chunkedUnit), PlanBounds(putBatchSize = 1))
    val last = e.units(uri).last
    val lastFails = new FakeEmbedder() {
      override def embed(texts: Vector[String], purpose: EmbedPurpose) =
        if (texts.contains(last.text.toOption.get)) Left(transient) else super.embed(texts, purpose)
    }
    assert(!e.ingest(uri, Attempt1, lastFails).succeeded)
    val r = e.ingest(uri, Attempt2, new FakeEmbedder())
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals((r.counter("parentChecks"), r.counter("completed")), (1L, 1L))
    // The carrier rejected (key conflict): the parent is never written, the others fail.
    val f = new Env
    val fu = f.plan(Vector(chunkedUnit))
    val carrier = f.units(fu).head
    f.vectors.putVectors(
      carrier.index,
      Vector(
        VectorRecord(
          carrier.vectorKey,
          FakeEmbedder.vectorOf("x", EmbDim),
          carrier.metadata + ("textHash" -> MetadataValue.Str("sha256:" + "0" * 64))
        )
      )
    )
    val r2 = f.ingest(fu, Attempt1, new FakeEmbedder())
    assertEquals(
      r2.outcomes.flatMap(_.reason),
      Vector("KEY_TEXT_CONFLICT", "PARENT_DOCUMENT_MISSING", "PARENT_DOCUMENT_MISSING")
    )
  }

  test("MINOR-4: header and plan-rejected bytes measured; DynamoDB NOT_COUNTED without a counter") {
    val e = new Env
    val uri = e.plan()
    val r = e.ingest(uri, Attempt1, new FakeEmbedder())
    val co = r.report.get("costAndObjects")
    def size(u: String) = e.fake.head(S3Uri.parse(u).toOption.get).toOption.flatten.get.sizeBytes
    assertEquals(co("s3Objects")("manifestHeader")("bytes").num.toLong, size(uri))
    assertEquals(
      co("s3Objects")("planRejected")("bytes").num.toLong,
      size(uri.replace("manifest.json", "plan-rejected.jsonl"))
    )
    assertEquals(co("dynamodbRequests").str, "NOT_COUNTED")
    assertEquals(co("queryCalls").num, 0.0)
    val lines = co("costEstimate")("lines").arr.map(l => l("line").str -> l("status").str).toMap
    assertEquals(lines("dynamodbRequests"), "NOT_COUNTED")
    assertEquals(co("costEstimate")("notCountedLines").num, 1.0)
  }

  test("MINOR-4: SemanticRetrieval measures each search: millis and QueryVectors calls") {
    val e = new Env
    assert(e.ingest(e.plan(), Attempt1, new FakeEmbedder()).succeeded)
    val ticks = Iterator(0L, 5000000L, 10000000L, 10000000L)
    val ret = new SemanticRetrieval(
      e.vectors,
      e.objects,
      retrier,
      EmbDim,
      IndexSchemas
        .all(EmbDim)
        .toOption
        .get
        .map(s => RetrievalBinding(s.name, descriptor.version, GraphRunId)),
      clockNanos = () => ticks.next()
    )
    val req = SearchRequest(
      IndexSchemas.ResearcherProfile,
      FakeEmbedder.vectorOf(researcherSummary.text, EmbDim),
      descriptor
    )
    val ok = ret.searchMeasured(req).toOption.get
    assert(ok.hits.nonEmpty)
    assertEquals(
      ok.measurement,
      QueryMeasurement(IndexSchemas.ResearcherProfile, 5L, 1, true, None)
    )
    assertEquals(ret.search(req.copy(topK = 0)).left.map(_.code), Left("TOPK_OUT_OF_RANGE"))
    assertEquals(
      ret.measurements.last,
      QueryMeasurement(IndexSchemas.ResearcherProfile, 0L, 0, false, Some("TOPK_OUT_OF_RANGE"))
    )
    assertEquals(ret.totals, QueryTotals(2L, 1L, 5L))
  }

  test("NIT-6: the unchanged pre-check asks for metadata only") {
    val e = new Env
    val uri = e.plan(Vector(rUnit))
    val seen = mutable.ArrayBuffer.empty[String]
    val spying = new VectorStore {
      def createIndex(spec: IndexSpec) = e.vectors.createIndex(spec)
      def describeIndex(name: String) = e.vectors.describeIndex(name)
      def putVectors(index: String, vs: Vector[VectorRecord]) = e.vectors.putVectors(index, vs)
      def getVectors(index: String, keys: Vector[String]) = {
        seen += "data"; e.vectors.getVectors(index, keys)
      }
      override def getVectorMetadata(index: String, keys: Vector[String]) = {
        seen += "metadata"; e.vectors.getVectors(index, keys)
      }
      def query(i: String, v: Vector[Float], k: Int, f: Option[VectorFilter], md: Boolean) =
        e.vectors.query(i, v, k, f, md)
    }
    val r = new EmbeddingIngestRunner(
      e.objects,
      spying,
      e.registry,
      e.ledger,
      e.bindings,
      retrier,
      Retrier.noWait(embedPolicy),
      () => Now,
      IngestConfig(StoreRoot, VStore, "code-v1")
    ).ingest(uri, Attempt1, new FakeEmbedder(), allowOffline = true)
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals(seen.toVector, Vector("metadata"))
  }
}
