package scholarchain.storage.embedding

import munit.FunSuite
import scholarchain.core.model.SummarySubjectType
import scholarchain.storage.fixtures.EmbeddingFixtures.*
import scholarchain.storage.fixtures.LoaderFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.repo.*
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.testkit.*
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.*

/** The retrieval port (STORAGE.md sections 16.7, 16.11 `SemanticRetrievalSuite`), on the fakes. */
class SemanticRetrievalSuite extends FunSuite {

  private final class Env {
    val objects = new FakeObjectStore
    val vectors = new FakeVectorStore
    val table = fakeTable()
    val registry = new ArtifactRegistry(ops(table), () => Now)
    val bindings = new IndexBindings(ops(table))
    IndexSchemas.all(EmbDim).toOption.get.foreach(s => vectors.createIndex(s.spec))
    private val uri =
      new EmbeddingPlanner(objects, bindings, retrier).plan(request(), corpus).manifestUri.get
    val ingested: IngestResult = new EmbeddingIngestRunner(
      objects,
      vectors,
      registry,
      new RunLedger(ops(fakeTable()), 300000L),
      bindings,
      retrier,
      Retrier.noWait(RetryPolicy.Default),
      () => Now,
      IngestConfig(StoreRoot, VStore, "code-v1")
    ).ingest(uri, Attempt1, new FakeEmbedder(), allowOffline = true)
    val bound: Vector[RetrievalBinding] =
      IndexSchemas
        .all(EmbDim)
        .toOption
        .get
        .map(s => RetrievalBinding(s.name, descriptor.version, GraphRunId))
    def retrieval(bs: Vector[RetrievalBinding] = bound, maxBytes: Long = 1024L * 1024L) =
      new SemanticRetrieval(vectors, objects, retrier, EmbDim, bs, maxBytes)
  }

  private lazy val env = new Env

  private def q(text: String) = FakeEmbedder.vectorOf(text, EmbDim)

  private def req(
      index: String = IndexSchemas.ResearcherProfile,
      f: SearchFilters = SearchFilters(),
      k: Int = 10
  ) =
    SearchRequest(index, q(researcherSummary.text), descriptor, f, k)

  test("the stored corpus is searchable; the nearest hit of a summary's own text is that summary") {
    assert(env.ingested.succeeded, env.ingested.detail)
    val hits = env.retrieval().search(req()).toOption.get
    assertEquals(hits.size, 5)
    assertEquals(hits.head.key, researcherSummary.summaryId)
    assert(hits.head.score > 0.999, hits.head.score.toString)
    assertEquals(hits.head.subjectType, Some(SummarySubjectType.Researcher))
    assertEquals(hits.head.role, "DESCRIPTIVE_CONTEXT")
    assertEquals(hits.map(_.distance), hits.map(_.distance).sorted)
    val used = Set(
      IndexSchemas.ResearcherProfile,
      IndexSchemas.PaperAbstract,
      IndexSchemas.TopicInstitutionSummary
    )
    val ok = env.retrieval(env.bound.filter(b => used.contains(b.index)))
    assertEquals(ok.checkBindings(VStore, env.bindings), Right(()))
    // An index with no ingest has no stored binding.
    assertEquals(
      env.retrieval().checkBindings(VStore, env.bindings).left.map(_.code),
      Left("INDEX_NOT_BOUND")
    )
  }

  test("model and dimension compatibility: MODEL_MISMATCH, DIMENSION_MISMATCH before any call") {
    val r = env.retrieval()
    val calls = env.vectors.injector.calls(FakeVectorStore.Ops.Query)
    val titan = descriptor.copy(
      provider = EmbeddingProvider.Bedrock,
      modelId = "amazon.titan-embed-text-v2:0"
    )
    assertEquals(r.search(req().copy(queryModel = titan)).left.map(_.code), Left("MODEL_MISMATCH"))
    assertEquals(
      r.search(req().copy(queryVector = Vector(1f, 0f))).left.map(_.code),
      Left("DIMENSION_MISMATCH")
    )
    assertEquals(env.vectors.injector.calls(FakeVectorStore.Ops.Query), calls)
    val other = env.bound.map(_.copy(embeddingModel = "emb1;other"))
    assertEquals(
      env.retrieval(other).checkBindings(VStore, env.bindings).left.map(_.code),
      Left("BINDING_MISMATCH")
    )
  }

  test("topK 0 and 101 refused; 1 and 100 accepted") {
    val r = env.retrieval()
    assertEquals(r.search(req(k = 0)).left.map(_.code), Left("TOPK_OUT_OF_RANGE"))
    assertEquals(r.search(req(k = 101)).left.map(_.code), Left("TOPK_OUT_OF_RANGE"))
    assertEquals(r.search(req(k = 1)).map(_.size), Right(1))
    assertEquals(r.search(req(k = 100)).map(_.size), Right(5))
  }

  test("every SearchFilters field narrows results; an unsupported filter is FILTER_NOT_SUPPORTED") {
    val r = env.retrieval()
    def keys(index: String, f: SearchFilters) = r.search(req(index, f)).map(_.map(_.key).toSet)
    val rp = IndexSchemas.ResearcherProfile
    assertEquals(
      keys(rp, SearchFilters(subjectId = Some(researcherA))),
      Right(Set(researcherSummary.summaryId))
    )
    assertEquals(
      keys(rp, SearchFilters(researcherId = Some(researcherA))),
      Right(Set(researcherSummary.summaryId))
    )
    assertEquals(
      keys(rp, SearchFilters(communityId = Some(researcherA))),
      Right(Set(researcherSummary.summaryId))
    )
    assertEquals(
      keys(rp, SearchFilters(windowLabel = Some("w2020-2025"))),
      Right(longChunks.map(_.chunkId).toSet)
    )
    assertEquals(
      keys(rp, SearchFilters(yearRange = Some(1980 -> 1990))),
      Right(Set(researcherSummary.summaryId, researcherSummaryB.summaryId))
    )
    assertEquals(
      keys(rp, SearchFilters(topicIds = Vector(topicId))),
      Right(Set(researcherSummary.summaryId))
    )
    assertEquals(
      keys(rp, SearchFilters(documentType = Some("researcher-profile"))).map(_.size),
      Right(5)
    )
    assertEquals(
      keys(rp, SearchFilters(sourceDataset = Some("scholarchain"))).map(_.size),
      Right(5)
    )
    assertEquals(keys(rp, SearchFilters(sourceDataset = Some("dblp"))), Right(Set()))
    val ti = IndexSchemas.TopicInstitutionSummary
    assertEquals(
      keys(ti, SearchFilters(topicIds = Vector(topicId))),
      Right(Set(topicSummary.summaryId))
    )
    assertEquals(keys(ti, SearchFilters(institutionIds = Vector("in1:x"))), Right(Set()))
    assertEquals(
      r.search(
        req(IndexSchemas.CollaborationCommunity, SearchFilters(researcherId = Some(researcherA)))
      ).left
        .map(_.code),
      Left("FILTER_NOT_SUPPORTED")
    )
    assertEquals(
      r.search(req(IndexSchemas.PaperAbstract, SearchFilters(institutionIds = Vector("in1:x"))))
        .left
        .map(_.code),
      Left("FILTER_NOT_SUPPORTED")
    )
  }

  test("STALE_MODEL_IN_RESULT: a hit with another model fails the search") {
    val e = new Env
    val stale = e.vectors.contents(IndexSchemas.PaperAbstract).head
    // Bypass the mandatory filter: a store that returns a hit of another model.
    val lying = new scholarchain.storage.ports.VectorStore {
      def createIndex(spec: IndexSpec) = e.vectors.createIndex(spec)
      def describeIndex(name: String) = e.vectors.describeIndex(name)
      def putVectors(index: String, vs: Vector[VectorRecord]) = e.vectors.putVectors(index, vs)
      def getVectors(index: String, keys: Vector[String]) = e.vectors.getVectors(index, keys)
      def query(
          index: String,
          vector: Vector[Float],
          topK: Int,
          filter: Option[VectorFilter],
          returnMetadata: Boolean
      ) =
        Right(
          Vector(
            VectorMatch(
              stale.key,
              0.1,
              Some(stale.metadata + ("embeddingModel" -> MetadataValue.Str("emb1;old")))
            )
          )
        )
    }
    val r = new SemanticRetrieval(lying, e.objects, retrier, EmbDim, e.bound)
    assertEquals(
      r.search(req(IndexSchemas.PaperAbstract)).left.map(_.code),
      Left("STALE_MODEL_IN_RESULT")
    )
  }

  test("SearchHit carries no metric values: no metricsUsed, no pathLength, score is similarity") {
    val fields = classOf[SearchHit].getDeclaredFields.map(_.getName).toSet
    assert(!fields.exists(_.toLowerCase.contains("metric")), fields.toString)
    val hits = env.retrieval().search(req(IndexSchemas.PaperAbstract)).toOption.get
    assert(hits.forall(_.metadata.keySet.subsetOf(SemanticRetrieval.HitMetadataKeys)))
    assert(!SemanticRetrieval.HitMetadataKeys.contains("pathLength"))
    val doc = env.retrieval().fetchText(hits.head).toOption.get
    assert(!classOf[SemanticDocument].getDeclaredFields.map(_.getName).exists(_.contains("metric")))
    assertEquals(doc.role, "DESCRIPTIVE_CONTEXT")
  }

  test("fetchText: a summary round trip with evidence IDs; a chunk verifies its parent (MINOR-1)") {
    val r = env.retrieval()
    val hit = r.search(req(f = SearchFilters(subjectId = Some(researcherA)))).toOption.get.head
    val doc = r.fetchText(hit).toOption.get
    assertEquals(
      (doc.text, doc.evidenceIds),
      (researcherSummary.text, researcherSummary.evidenceIds)
    )
    val chunkHit = r
      .search(req(f = SearchFilters(windowLabel = Some("w2020-2025"))))
      .toOption
      .get
      .find(_.key == longChunks(1).chunkId)
      .get
    val c = r.fetchText(chunkHit).toOption.get
    assertEquals(c.text, longChunks(1).text)
    assertEquals(
      (c.parentSummaryId, c.startChar, c.endChar),
      (Some(longSummary.summaryId), Some(7), Some(27))
    )
    assertEquals(c.evidenceIds, longSummary.evidenceIds)
  }

  test(
    "fetchText failures: TEXT_HASH_MISMATCH, DOCUMENT_NOT_FOUND, DOCUMENT_KEY_MISMATCH, DOCUMENT_TOO_LARGE"
  ) {
    val e = new Env
    val r = e.retrieval()
    val hit = r.search(req(f = SearchFilters(subjectId = Some(researcherA)))).toOption.get.head
    assertEquals(
      r.fetchText(hit.copy(textHash = "sha256:" + "0" * 64)).left.map(_.code),
      Left("TEXT_HASH_MISMATCH")
    )
    assertEquals(
      r.fetchText(hit.copy(textS3Uri = hit.textS3Uri.replace(".json", "0.json"))).left.map(_.code),
      Left("DOCUMENT_NOT_FOUND")
    )
    assertEquals(
      r.fetchText(hit.copy(key = researcherSummaryB.summaryId)).left.map(_.code),
      Left("DOCUMENT_KEY_MISMATCH")
    )
    assertEquals(
      e.retrieval(maxBytes = 10L).fetchText(hit).left.map(_.code),
      Left("DOCUMENT_TOO_LARGE")
    )
    // A tampered stored document: its text no longer hashes to textHash.
    val loc = S3Uri.parse(hit.textS3Uri).toOption.get
    val tampered = scholarchain.core.json.Json.canonical(researcherSummary.copy(text = "Tampered."))
    e.objects.seed(loc, tampered.getBytes("UTF-8"), Map.empty)
    assertEquals(r.fetchText(hit).left.map(_.code), Left("TEXT_HASH_MISMATCH"))
    // A chunk whose parent was tampered.
    val ch = r.search(req(f = SearchFilters(windowLabel = Some("w2020-2025")))).toOption.get.head
    val ploc = S3Uri.parse(ch.evidenceRef).toOption.get
    e.objects.seed(
      ploc,
      scholarchain.core.json.Json.canonical(longSummary.copy(text = "x")).getBytes("UTF-8"),
      Map.empty
    )
    assertEquals(r.fetchText(ch).left.map(_.code), Left("DOCUMENT_KEY_MISMATCH"))
  }
}
