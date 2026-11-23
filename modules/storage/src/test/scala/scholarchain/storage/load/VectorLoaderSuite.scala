package scholarchain.storage.load

import munit.FunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.{LoadTarget, SemanticSummary}
import scholarchain.storage.fixtures.LoaderFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.fixtures.{ServiceErrors, SwitchTable}
import scholarchain.storage.layout.StorageLayout
import scholarchain.storage.ports.*
import scholarchain.storage.repo.*
import scholarchain.storage.testkit.{FakeVectorStore, InjectedFailure}
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.*

/**
 * `VectorLoader` on the fakes (STORAGE.md sections 5.2-5.5, 9 `VectorLoaderSuite`): idempotent
 * reload, occupancy refusals, `describeIndex` against `IndexSpec`, venue, `OCCUPANT_LOST`,
 * validation before write, duplicates and retries. Vectors are small literal arrays from
 * [[FixtureEmbeddings]]; no model is called and nothing leaves the process.
 */
class VectorLoaderSuite extends FunSuite {

  private val Now = "2026-11-23T10:00:00Z"
  private val Bucket = "example-vector-bucket"
  private val Store = StoreInstance(LoadTarget.S3Vectors, Bucket)
  private val Part0 = "output/graph/graph/semantic-summaries/type=researcher/part-00000.parquet"
  private val Part1 = "output/graph/graph/semantic-summaries/type=work/part-00000.parquet"
  private val R = OccupantSlot.Index(IndexSchemas.ResearcherProfile)

  private val config = VectorLoaderConfig(
    StoreRoot,
    GraphRoot,
    Store,
    Dim,
    100,
    VectorBatcher.MaxPayloadBytes,
    VectorValidator(),
    "code-v1"
  )

  private def rows(researchers: Vector[SemanticSummary], others: Vector[SemanticSummary]) =
    Map(Part0 -> researchers, Part1 -> others)

  /** A vector store that delegates to `inner`, with hooks for one test. */
  private class Wrapped(val inner: FakeVectorStore) extends VectorStore {
    var describe: String => Either[StoreError, IndexSpec] = inner.describeIndex
    var afterPut: String => Unit = _ => ()
    val putsTo = scala.collection.mutable.Map.empty[String, Int]
    var puts = 0
    def createIndex(spec: IndexSpec) = inner.createIndex(spec)
    def describeIndex(name: String) = describe(name)
    def putVectors(index: String, vs: Vector[VectorRecord]) = {
      puts += 1
      val r = inner.putVectors(index, vs)
      putsTo(index) = putsTo.getOrElse(index, 0) + 1
      afterPut(index)
      r
    }
    def getVectors(index: String, keys: Vector[String]) = inner.getVectors(index, keys)
    def query(i: String, v: Vector[Float], k: Int, f: Option[VectorFilter], m: Boolean) =
      inner.query(i, v, k, f, m)
  }

  private final class Env(
      researchers: Vector[SemanticSummary] = Vector(researcherSummary, researcherSummaryB),
      others: Vector[SemanticSummary] = Vector(workSummary, topicSummary),
      create: Boolean = true
  ) {
    val fx = targetStore(
      LoadTarget.S3Vectors,
      Vector(
        (Part0, "parquet-researcher", researchers.size.toLong),
        (Part1, "parquet-work", others.size.toLong)
      )
    )
    val fake = new FakeVectorStore
    if (create) schemas.foreach(s => fake.createIndex(s.spec))
    val vectors = new Wrapped(fake)
    val registryTable = new SwitchTable(fakeTable())
    val registry = new ArtifactRegistry(ops(registryTable), () => Now)
    val ledger = new RunLedger(ops(fakeTable()), 300000L)
    val source = scholarchain.storage.fixtures.LoaderFixtures.source(rows(researchers, others))
    def loader(c: VectorLoaderConfig = config) =
      new VectorLoader(fx.store, vectors, registry, ledger, retrier, () => Now, c)
    def load(
        run: String = LoadRunA,
        emb: EmbeddingSource = new FixtureEmbeddings,
        venues: Map[String, VenueLink] = Map.empty,
        c: VectorLoaderConfig = config
    ): LoadResult = loader(c).load(fx.manifestUri, run, source, emb, venues)
    def occupant(slot: OccupantSlot) = registry.occupant(Store, slot).toOption.flatten
  }

  test("first load: 4 vectors in 3 indexes, 4 summary documents created, occupants LOADED") {
    val e = new Env
    val r = e.load()
    assertEquals(r.code, None, r.detail)
    assertEquals(r.outcome, LoadOutcome.Succeeded)
    assertEquals(r.counter("vectorsWritten"), 4L)
    assertEquals(r.counter("docsCreated"), 4L)
    assertEquals(r.counter("indexesLoaded"), 3L)
    assertEquals(r.counter("summariesRead"), 4L)
    assertEquals(r.counter("venueOmitted"), 1L)
    assertEquals(
      e.fake.contents(IndexSchemas.ResearcherProfile).map(_.key).sorted,
      Vector(researcherSummary.summaryId, researcherSummaryB.summaryId).sorted
    )
    assertEquals(e.fake.contents(IndexSchemas.CollaborationCommunity), Vector())
    assertEquals(
      e.occupant(R).map(o => (o.graphRunId, o.state, o.loadRunId)),
      Some((GraphRunId, OccupantState.Loaded, LoadRunA))
    )
    val doc = get(
      StorageLayout.summaryDoc(StoreRoot, "w1985-2026", GraphRunId, researcherSummary.summaryId)
    )
    val stored = e.fx.store.get(get(S3Uri.parse(doc).left.map(_.message))).toOption.flatten.get
    assertEquals(new String(stored.bytes, "UTF-8"), Json.canonical(researcherSummary))
    val md = e.fake
      .contents(IndexSchemas.ResearcherProfile)
      .find(_.key == researcherSummary.summaryId)
      .get
      .metadata
    assertEquals(md("textS3Uri"), MetadataValue.Str(doc))
    assert(r.reportUri.isDefined, r.reportError.toString)
  }

  test("reload of the same run: same state, documents unchanged = 4, vectors re-put = 4") {
    val e = new Env
    e.load()
    val before = schemas.map(s => e.fake.contents(s.name))
    val r = e.load(LoadRunB)
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals(r.counter("docsUnchanged"), 4L)
    assertEquals(r.counter("docsCreated"), 0L)
    assertEquals(r.counter("vectorsWritten"), 4L)
    assertEquals(schemas.map(s => e.fake.contents(s.name)), before)
    assertEquals(e.occupant(R).map(_.loadRunId), Some(LoadRunB))
  }

  test("an index held by another graph run is refused INDEX_HOLDS_OTHER_RUN, also when FAILED") {
    // Indexes load in name order (paper, researcher, topic), each claimed separately (5.5).
    Vector(false, true).foreach { failed =>
      val e = new Env
      e.registry.claim(Store, R, OtherGraphRunId, LoadRunC)
      if (failed) e.registry.markFailed(Store, R, LoadRunC)
      val r = e.load()
      assertEquals(r.code, Some("INDEX_HOLDS_OTHER_RUN"))
      assertEquals(e.vectors.putsTo.get(IndexSchemas.ResearcherProfile), None)
      assertEquals(e.fake.contents(IndexSchemas.ResearcherProfile), Vector())
      assertEquals(e.occupant(R).map(_.graphRunId), Some(OtherGraphRunId))
    }
    val first = OccupantSlot.Index(IndexSchemas.PaperAbstract)
    val e = new Env
    e.registry.claim(Store, first, OtherGraphRunId, LoadRunC)
    assertEquals(e.load().code, Some("INDEX_HOLDS_OTHER_RUN"))
    assertEquals(e.vectors.puts, 0)
  }

  test("INDEX_SPEC_MISMATCH for each IndexSpec field and INDEX_NOT_FOUND: nothing written") {
    val spec = schema(IndexSchemas.ResearcherProfile).spec
    val variants = Vector(
      "dimension" -> spec.copy(dimension = 8),
      "metric" -> spec.copy(metric = DistanceMetric.Euclidean),
      "dataType" -> spec.copy(dataType = "float16"),
      "nonFilterableKeys" -> spec.copy(nonFilterableKeys = Vector("textHash"))
    )
    variants.foreach { (field, live) =>
      val e = new Env
      e.vectors.describe = n => if (n == spec.name) Right(live) else e.fake.describeIndex(n)
      val r = e.load()
      assertEquals(r.code, Some("INDEX_SPEC_MISMATCH"), field)
      assert(r.detail.contains(s"$field:"), r.detail)
      assertEquals(e.vectors.puts, 0)
      assertEquals(e.occupant(R), None)
      assertEquals(r.counter("docsCreated"), 0L)
    }
    val missing = new Env(create = false)
    assertEquals(missing.load().code, Some("INDEX_NOT_FOUND"))
    assertEquals(missing.vectors.puts, 0)
  }

  test("venueId and venueEdgeId come from the PUBLISHED_IN link; omitted for a work without one") {
    val e = new Env
    val edge = "ge1:" + "e" * 64
    val r = e.load(venues = Map(workId -> VenueLink("vn1:example-venue", edge)))
    assertEquals(r.counter("venueOmitted"), 0L)
    val md = e.fake.contents(IndexSchemas.PaperAbstract).head.metadata
    assertEquals(md("venueId"), MetadataValue.Str("vn1:example-venue"))
    assertEquals(md("venueEdgeId"), MetadataValue.Str(edge))
    val e2 = new Env
    e2.load()
    assert(!e2.fake.contents(IndexSchemas.PaperAbstract).head.metadata.contains("venueId"))
  }

  test(
    "OCCUPANT_LOST: abandoned and re-claimed between two batches, the next PutVectors is not sent"
  ) {
    val e = new Env
    e.vectors.afterPut = index =>
      if (index == IndexSchemas.ResearcherProfile && e.vectors.putsTo(index) == 1) {
        e.registry.abandonLoad(Store, R, LoadRunA, GraphRunId)
        e.registry.claim(Store, R, GraphRunId, LoadRunC)
      }
    val r = e.load(c = config.copy(batchSize = 1))
    assertEquals(r.code, Some("OCCUPANT_LOST"))
    assertEquals(e.vectors.putsTo(IndexSchemas.ResearcherProfile), 1)
    assertEquals(e.vectors.putsTo.get(IndexSchemas.TopicInstitutionSummary), None)
    assertEquals(
      e.occupant(R).map(o => (o.state, o.loadRunId)),
      Some((OccupantState.Loading, LoadRunC))
    )
    assertEquals(
      e.registry.markLoaded(Store, R, LoadRunA).left.map(_.map(_.code)),
      Left(Right("OCCUPANT_LOST"))
    )
  }

  test(
    "validation before write: a wrong-dimension embedding is DIMENSION_MISMATCH, nothing written"
  ) {
    val e = new Env
    val bad = new FixtureEmbeddings {
      override def embed(s: SemanticSummary, i: IndexSchema) =
        if (s == topicSummary) Right(Vector(1f, 2f)) else super.embed(s, i)
    }
    val r = e.load(emb = bad)
    assertEquals(r.code, Some("VALIDATION_FAILED"))
    assertEquals(
      r.rejected.map(x => (x.reason, x.index, x.recordId)),
      Vector(
        ("DIMENSION_MISMATCH", Some(IndexSchemas.TopicInstitutionSummary), topicSummary.summaryId)
      )
    )
    assertEquals(e.vectors.puts, 0)
    assertEquals(r.counter("docsCreated"), 0L)
    assertEquals(r.rejected.map(_.sourcePath), Vector(s"s3a://example-graph-bucket/$Part1"))
  }

  test("EMBEDDING_FAILED, GRAPH_RUN_MISMATCH and a textRef that differs (TEXT_HASH_MISMATCH)") {
    val failing = new FixtureEmbeddings {
      override def embed(s: SemanticSummary, i: IndexSchema) = Left("model unavailable")
    }
    assertEquals(
      new Env().load(emb = failing).rejected.map(_.reason).distinct,
      Vector("EMBEDDING_FAILED")
    )
    val other = researcherSummaryB.copy(provenance =
      researcherSummaryB.provenance.copy(
        runId = OtherGraphRunId,
        snapshot = get(scholarchain.core.ids.RunIds.snapshotLabel(OtherGraphRunId))
      )
    )
    assertEquals(
      new Env(researchers = Vector(researcherSummary, other)).load().rejected.map(_.reason),
      Vector("GRAPH_RUN_MISMATCH")
    )
    val ref = researcherSummaryB.copy(textRef =
      Some("s3a://example-graph-bucket/output/graph/graph/summary-text/x.txt")
    )
    assertEquals(
      new Env(researchers = Vector(researcherSummary, ref)).load().rejected.map(_.reason),
      Vector("TEXT_HASH_MISMATCH")
    )
  }

  test("duplicate rows: same content skipped and written once; different content both rejected") {
    val e = new Env(researchers = Vector(researcherSummary, researcherSummary))
    val r = e.load()
    assertEquals(r.outcome, LoadOutcome.Succeeded, r.detail)
    assertEquals(r.counter("duplicateSkipped"), 1L)
    assertEquals(e.fake.contents(IndexSchemas.ResearcherProfile).size, 1)
    val flip = new FixtureEmbeddings {
      override def embed(s: SemanticSummary, i: IndexSchema) =
        if (s == researcherSummary && calls % 2 == 1) {
          calls += 1; Right(Vector(0.5f, 0.5f, 0f, 0f))
        } else super.embed(s, i)
    }
    val e2 = new Env(researchers = Vector(researcherSummary, researcherSummary))
    val r2 = e2.load(emb = flip)
    assertEquals(r2.code, Some("VALIDATION_FAILED"))
    assertEquals(
      r2.rejected.map(_.reason),
      Vector("DUPLICATE_KEY_CONFLICT", "DUPLICATE_KEY_CONFLICT")
    )
    assertEquals(e2.vectors.puts, 0)
  }

  test("throttling past the retry bound: the batch is RETRIES_EXHAUSTED and the occupant FAILED") {
    val e = new Env
    e.fake.injector.inject(
      FakeVectorStore.Ops.PutVectors,
      Vector.fill(5)(InjectedFailure(StoreError.throttled()))*
    )
    val r = e.load()
    assertEquals(r.code, Some("RETRIES_EXHAUSTED"))
    assertEquals(r.rejected.map(_.reason).distinct, Vector("RETRIES_EXHAUSTED"))
    assertEquals(r.rejected.size, 1)
    val failedIndex = r.rejected.head.index.get
    assertEquals(
      e.occupant(OccupantSlot.Index(failedIndex)).map(_.state),
      Some(OccupantState.Failed)
    )
  }

  test(
    "a non-retryable service error is SERVICE_REJECTED; an applied-then-failed batch is rewritten"
  ) {
    val e = new Env
    e.fake.injector.inject(
      FakeVectorStore.Ops.PutVectors,
      InjectedFailure(StoreError.validation("ValidationException", "bad"))
    )
    assertEquals(e.load().code, Some("SERVICE_REJECTED"))
    val e2 = new Env
    e2.fake.injector.inject(
      FakeVectorStore.Ops.PutVectors,
      InjectedFailure(StoreError.serverError(), applied = true)
    )
    val r2 = e2.load()
    assertEquals(r2.outcome, LoadOutcome.Succeeded, r2.detail)
    assertEquals(r2.counter("vectorsWritten"), 4L)
  }

  test(
    "m2: an index occupant and RUN# outcome that cannot be released are issues naming abandon-load"
  ) {
    val e = new Env
    e.fake.injector.inject(
      FakeVectorStore.Ops.PutVectors,
      InjectedFailure(StoreError.validation("ValidationException", "bad"))
    )
    e.vectors.afterPut = _ => e.registryTable.failing = true
    val r = e.load()
    assertEquals(r.code, Some("SERVICE_REJECTED"))
    val issues = r.report.get.issues
    assertEquals(
      issues.map(i => (i.severity, i.code)).toSet,
      Set(
        (IssueSeverity.Error, "SERVICE_REJECTED"),
        (IssueSeverity.Error, "OCCUPANT_NOT_RELEASED"),
        (IssueSeverity.Error, "RUN_OUTCOME_NOT_RECORDED")
      )
    )
    val index = r.rejected.head.index.get
    val abandon =
      s"abandon-load --store s3-vectors --index $index --load-run $LoadRunA --confirm-run $GraphRunId"
    val occ = issues.find(_.code == "OCCUPANT_NOT_RELEASED").get.detail
    assert(occ.contains(abandon), occ)
    assert(r.reportUri.isDefined, r.reportError.toString)
    e.registryTable.failing = false
    assertEquals(
      e.occupant(OccupantSlot.Index(index)).map(o => (o.state, o.loadRunId)),
      Some((OccupantState.Loading, LoadRunA))
    )
    assert(e.registry.abandonLoad(Store, OccupantSlot.Index(index), LoadRunA, GraphRunId).isRight)
  }

  test("an invalid dimension is refused before anything is read") {
    val e = new Env
    assertEquals(e.load(c = config.copy(dimension = 0)).code, Some("INVALID_DIMENSION"))
  }

  // repair-03: real-looking AWS service codes still give a valid, written report.

  test("repair-03: PutVectors AccessDeniedException is SERVICE_REJECTED; records keep the code") {
    val e = new Env
    e.fake.injector.inject(
      FakeVectorStore.Ops.PutVectors,
      InjectedFailure(ServiceErrors.AccessDenied)
    )
    val r = e.load()
    ServiceErrors.assertWritten(e.fx.store, r, "SERVICE_REJECTED", "AccessDeniedException")
    assertEquals(r.rejected.size, 1)
    assertEquals(
      (r.rejected.head.reason, r.rejected.head.detail),
      (
        "SERVICE_REJECTED",
        "STORE_AUTHORIZATION: service error AccessDeniedException with HTTP status 400; " +
          "serviceCode=AccessDeniedException"
      )
    )
    val rejUri = StorageLayout
      .rejectedRecords(StoreRoot, LoadTarget.S3Vectors, GraphRunId, LoadRunA)
      .toOption
      .get
    assertEquals(ServiceErrors.storedRejected(e.fx.store, rejUri), r.rejected.map(Right(_)))
  }

  test("repair-03: PutVectors ThrottlingException past the bound is RETRIES_EXHAUSTED") {
    val e = new Env
    e.fake.injector.inject(
      FakeVectorStore.Ops.PutVectors,
      ServiceErrors.times(ServiceErrors.Throttling, 5)*
    )
    val r = e.load()
    ServiceErrors.assertWritten(e.fx.store, r, "RETRIES_EXHAUSTED", "ThrottlingException")
    assert(r.rejected.head.detail.contains("ThrottlingException"), r.rejected.head.detail)
  }

  test("repair-03: describeIndex NoSuchBucket is STORE_MISSING_RESOURCE, nothing written") {
    val e = new Env
    e.fake.injector.inject(
      FakeVectorStore.Ops.DescribeIndex,
      InjectedFailure(ServiceErrors.NoSuchBucket)
    )
    ServiceErrors.assertWritten(
      e.fx.store,
      e.load(),
      "STORE_MISSING_RESOURCE",
      "serviceCode=NoSuchBucket"
    )
    assertEquals(e.vectors.puts, 0)
  }

  test("repair-03: registry ProvisionedThroughputExceededException past the bound") {
    val e = new Env
    e.registryTable.error = ServiceErrors.Provisioned
    e.registryTable.failing = true
    ServiceErrors.assertWritten(
      e.fx.store,
      e.load(),
      "RETRIES_EXHAUSTED",
      "ProvisionedThroughputExceededException"
    )
    assertEquals(e.vectors.puts, 0)
  }

  test("repair-03: verifier AccessDeniedException is STORE_AUTHORIZATION, report written") {
    val e = new Env
    e.fx.store.injector.inject(
      scholarchain.storage.testkit.FakeObjectStore.Ops.Digest,
      InjectedFailure(ServiceErrors.AccessDenied)
    )
    ServiceErrors.assertWritten(
      e.fx.store,
      e.load(),
      "STORE_AUTHORIZATION",
      "serviceCode=AccessDeniedException"
    )
    assertEquals(e.vectors.puts, 0)
  }
}
