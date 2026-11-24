package scholarchain.tests.semantic

import munit.FunSuite

import scholarchain.core.json.Json
import scholarchain.core.model.SummarySubjectType
import scholarchain.rag.context.{
  SemanticContext,
  SemanticContextItem,
  SemanticContextRetriever,
  SemanticQuery
}
import scholarchain.rag.corpus.ChunkPolicy
import scholarchain.storage.embedding.*
import scholarchain.storage.testkit.FakeEmbedder
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.{IndexSchemas, MetadataValue}

import T8Fixtures.*

/**
 * Work order T8: Phase 8 cross-module tests (rag corpus builder -> storage planner -> storage
 * runner -> storage retrieval -> rag `SemanticContextRetriever`) on storage's in-memory fakes with
 * rag's offline embedder (lexical, test-only, never a semantic model). No AWS, no network.
 */
class T8SemanticIntegrationSuite extends FunSuite {

  private def fresh(policy: ChunkPolicy = ChunkPolicy(), bounds: PlanBounds = PlanBounds()) = {
    val st = new T8Stores()
    val emb = T8Embedders.offline()
    val units = corpus(policy).units
    val plan = st.plan(units, Ingest1, emb.descriptor, bounds)
    assert(plan.manifestUri.isDefined, s"${plan.code} ${plan.detail}")
    (st, emb, plan)
  }

  private def ingested(policy: ChunkPolicy = ChunkPolicy(), bounds: PlanBounds = PlanBounds()) = {
    val (st, emb, plan) = fresh(policy, bounds)
    val r = st.ingest(plan.manifestUri.get, emb, Attempt1)
    assert(r.succeeded, s"${r.code} ${r.detail}")
    (st, emb, plan, r)
  }

  private def ctxRetriever(st: T8Stores, emb: Embedder) =
    new SemanticContextRetriever(emb, st.retrieval(emb.descriptor.version))

  private def q(r: SemanticContextRetriever, sq: SemanticQuery): SemanticContext =
    r.retrieve(sq) match {
      case Right(c) => c
      case Left(e) => fail(s"retrieve refused: ${e.code} ${e.detail}")
    }

  // ---------------------------------------------------------------- 1. End to end

  test("1a corpus: 16 units with the hand-counted per-index split and exclusions") {
    val c = corpus()
    assertEquals(c.rejected, Vector())
    assertEquals(c.units.size, 16)
    assertEquals(c.units.groupBy(_.index).view.mapValues(_.size).toMap, ExpectedPerIndex)
    assertEquals(c.exclusions("institutionsWithoutFacts"), 1L)
    assertEquals(c.exclusions("worksUndated"), 1L)
    assertEquals(c.exclusions("communitiesBelowMinSize.w1985-2015"), 1L)
    assertEquals(c.exclusions("communitiesBelowMinSize.w2016-2020"), 1L)
    assertEquals(c.chunkedDocuments, 0)
    // I2 (no facts) has no unit; I1 has exactly one institution-summary unit.
    assert(!c.units.exists(_.summary.subjectId == I2))
    assertEquals(
      c.units
        .filter(_.summary.subjectType == SummarySubjectType.Institution)
        .map(_.summary.subjectId),
      Vector(I1)
    )
    // The path unit carries the Phase 6 path record's endpoints and length as filter metadata.
    val p = c.units.find(_.index == IndexSchemas.CollaborationPath).get
    assertEquals(p.summary.subjectId, PathId)
    assertEquals(p.summary.text, PathText)
    assertEquals(
      (p.extra.startResearcherId, p.extra.endResearcherId, p.extra.pathLength),
      (Some(C), Some(F), Some(2))
    )
  }

  test("1b ingest: every one of the five indexes populated with the expected counts") {
    val (st, emb, plan, r) = ingested()
    assertEquals(plan.units.size, 16)
    assertEquals(plan.rejected, Vector())
    assertEquals(r.counter("vectorsWritten"), 16L)
    assertEquals(r.counter("completed"), 16L)
    assertEquals(r.counter("documentsCreated"), 16L)
    assertEquals(r.counter("failed"), 0L)
    assertEquals(r.counter("rejected"), 0L)
    assertEquals(r.outcomes.map(_.status).distinct, Vector(UnitStatus.Completed))
    val counts = st.schemas.map(x => x.name -> st.fakeVectors.contents(x.name).size).toMap
    assertEquals(counts, ExpectedPerIndex)
    // Every stored vector names the descriptor version and the graph run.
    st.schemas.flatMap(x => st.fakeVectors.contents(x.name)).foreach { v =>
      assertEquals(
        v.metadata.get("embeddingModel"),
        Some(MetadataValue.Str(emb.descriptor.version))
      )
      assertEquals(v.metadata.get("runId"), Some(MetadataValue.Str(GraphRun)))
    }
    // Embedding used purpose DOCUMENT only, 16 texts in total.
    assertEquals(emb.calls.map(_._2).distinct.toVector, Vector(EmbedPurpose.Document))
    assertEquals(emb.documentTexts.size, 16)
    // RunLedger counters equal the result counters (every ledger key) and the attempt succeeded.
    val ledger = st.ledgerCounters(Attempt1)
    assert(ledger.nonEmpty)
    ledger.foreach((k, v) => assertEquals((k, v), (k, r.counter(k))))
    assertEquals(st.ledgerState(Attempt1), Some("SUCCEEDED"))
  }

  test("1c retrieval: the path document by query, fetchText round trip with independent hash") {
    val (st, emb, _, _) = ingested()
    val ret = st.retrieval(emb.descriptor.version)
    val qv =
      emb.embed(Vector("Carol Chen Frank Fox path"), EmbedPurpose.Query).toOption.get.vectors.head
    val hits = ret
      .search(SearchRequest(IndexSchemas.CollaborationPath, qv, emb.descriptor, SearchFilters(), 5))
      .toOption
      .get
    assertEquals(hits.map(_.subjectId), Vector(PathId))
    val h = hits.head
    assertEquals(h.subjectType, Some(SummarySubjectType.Path))
    assertEquals(h.windowLabel, "w2016-2020")
    assertEquals(h.role, "DESCRIPTIVE_CONTEXT")
    val doc = ret.fetchText(h).toOption.get
    assertEquals(doc.text, PathText)
    assertEquals(sha256Text(doc.text), h.textHash)
    assertEquals(doc.role, "DESCRIPTIVE_CONTEXT")
    assertEquals(doc.evidenceIds, Vector(PathId, C, A, F).sorted)
    assertEquals(doc.graphRunId, GraphRun)
  }

  test(
    "1d SemanticContextRetriever: items over all five indexes are DESCRIPTIVE_CONTEXT, verified"
  ) {
    val (st, emb, _, _) = ingested()
    val r = ctxRetriever(st, emb)
    val all = IndexSchemas.ResearcherProfile +: Vector(
      IndexSchemas.CollaborationCommunity,
      IndexSchemas.PaperAbstract,
      IndexSchemas.CollaborationPath,
      IndexSchemas.TopicInstitutionSummary
    )
    val ctx = q(
      r,
      SemanticQuery(Some("Alice Archer Northfield University"), all, topK = 16, charBudget = 100000)
    )
    assertEquals(ctx.items.size, 16)
    assertEquals(ctx.dropped, Map.empty[String, Int])
    assertEquals(ctx.items.map(_.index).toSet, ExpectedPerIndex.keySet)
    ctx.items.foreach { i =>
      assertEquals(i.role, SemanticContext.Role)
      assertEquals(i.trust, SemanticContext.Trust)
      assertEquals(i.graphRunId, GraphRun)
      assert(i.evidenceIds.nonEmpty, i.vectorKey)
    }
    assertEquals(ctx.graphRunIds, Vector(GraphRun))
    assertEquals(ctx.embeddingModel, emb.descriptor.version)
  }

  test(
    "1e chunks: a chunked corpus round-trips each chunk through fetchText with parent evidence"
  ) {
    val policy = ChunkPolicy(160, 40)
    val c = corpus(policy)
    assert(c.chunkedDocuments > 0, "fixture texts must be longer than 160 code points")
    val (st, emb, plan, r) = ingested(policy)
    val chunkUnits = plan.units.filter(_.vectorKey.startsWith("ch1:"))
    assert(chunkUnits.nonEmpty)
    assertEquals(r.counter("vectorsWritten"), plan.units.size.toLong)
    val ret = st.retrieval(emb.descriptor.version)
    val u = c.units.find(_.chunks.nonEmpty).get
    val qv = emb.embed(Vector(u.chunks.head.text), EmbedPurpose.Query).toOption.get.vectors.head
    val hits = ret
      .search(
        SearchRequest(
          u.index,
          qv,
          emb.descriptor,
          SearchFilters(subjectId = Some(u.summary.subjectId)),
          100
        )
      )
      .toOption
      .get
    assertEquals(hits.map(_.key).sorted, u.chunks.map(_.chunkId).sorted)
    hits.foreach { h =>
      val d = ret.fetchText(h).toOption.get
      val spec = u.chunks.find(_.chunkId == h.key).get
      assertEquals(d.text, spec.text)
      assertEquals(sha256Text(d.text), h.textHash)
      assertEquals(d.parentSummaryId, Some(u.summary.summaryId))
      assertEquals(d.evidenceIds, u.summary.evidenceIds)
      assertEquals((d.startChar, d.endChar), (Some(spec.startChar), Some(spec.endChar)))
    }
  }

  // ---------------------------------------------------------------- 2. Gate G1

  test(
    "G1a a stored vector whose key now refers to other text is KEY_TEXT_CONFLICT, never overwritten"
  ) {
    val (st, emb, plan) = fresh()
    val target = plan.units.find(_.index == IndexSchemas.PaperAbstract).get
    // Pre-plant a vector with the unit's key but another text hash (a forged or corrupted vector).
    val forged = scholarchain.storage.vectors.VectorRecord(
      target.vectorKey,
      Vector.fill(Dim)(0f).updated(0, 1f),
      target.metadata + ("textHash" -> MetadataValue.Str(sha256Text("some other text")))
    )
    assert(st.fakeVectors.putVectors(target.index, Vector(forged)).isRight)
    val r = st.ingest(plan.manifestUri.get, emb, Attempt1)
    assert(!r.succeeded)
    assertEquals(r.code, Some("UNITS_REJECTED"))
    val o = r.outcomes.find(_.vectorKey == target.vectorKey).get
    assertEquals((o.status, o.reason), (UnitStatus.Rejected, Some("KEY_TEXT_CONFLICT")))
    assertEquals(
      st.fakeVectors.contents(target.index).find(_.key == target.vectorKey),
      Some(forged)
    )
    assertEquals(r.counter("rejected"), 1L)
    assertEquals(r.counter("completed"), 15L)
    assertEquals(st.ledgerState(Attempt1), Some("FAILED"))
    // The conflicting unit's text was never embedded.
    val text = target.text.toOption.get
    assert(!emb.documentTexts.contains(text))
  }

  test("G1b a document object with other bytes at the unit's key is SUMMARY_DOC_CONFLICT, kept") {
    val (st, emb, plan) = fresh()
    val target = plan.units.find(_.index == IndexSchemas.CollaborationPath).get
    val loc = S3Uri.parse(target.document.uri).toOption.get
    val planted = target.document.content.replace("2 hops", "1 hop").getBytes("UTF-8")
    st.objects.seed(loc, planted, Map())
    val r = st.ingest(plan.manifestUri.get, emb, Attempt1)
    val o = r.outcomes.find(_.vectorKey == target.vectorKey).get
    assertEquals((o.status, o.reason), (UnitStatus.Rejected, Some("SUMMARY_DOC_CONFLICT")))
    assert(st.fakeVectors.contents(target.index).isEmpty)
    assertEquals(st.objects.get(loc).toOption.flatten.get.bytes.toVector, planted.toVector)
    assert(!r.succeeded)
  }

  test(
    "G1c one corpus reusing a key: forged ss1: is INVALID_RECORD; same key, other unit conflicts"
  ) {
    val units = corpus().units
    val a = units.find(_.index == IndexSchemas.PaperAbstract).get
    val b = units.filter(_.index == IndexSchemas.PaperAbstract)(1)
    // b's text under a's key: the planner recomputes ss1: and refuses the record.
    val forged = b.copy(summary = b.summary.copy(summaryId = a.summary.summaryId))
    // a copy of a with different metadata under the same key.
    val twin = a.copy(extra = a.extra.copy(year = Some(1999)))
    val st = new T8Stores()
    val emb = T8Embedders.offline()
    val plan = st.plan(units.filterNot(_ == b) :+ forged :+ twin, Ingest1, emb.descriptor)
    val reasons = plan.rejected.map(x => x.summaryId -> x.reason).sorted
    assert(reasons.contains(a.summary.summaryId -> "INVALID_RECORD"), reasons.toString)
    assert(
      reasons.count(_ == (a.summary.summaryId -> "DUPLICATE_KEY_CONFLICT")) >= 2,
      reasons.toString
    )
    assert(!plan.units.exists(_.vectorKey == a.summary.summaryId))
  }

  // ---------------------------------------------------------------- 3. Gate G2

  test(
    "G2a stored embeddingModel equals the descriptor version; another descriptor is MODEL_MISMATCH"
  ) {
    val (st, emb, _, _) = ingested()
    val versions = st.schemas
      .flatMap(x => st.fakeVectors.contents(x.name))
      .map(_.metadata("embeddingModel"))
      .distinct
    assertEquals(versions, Vector(MetadataValue.Str(emb.descriptor.version)))
    val other = new FakeEmbedder(dimension = Dim)
    assertNotEquals(other.descriptor.version, emb.descriptor.version)
    val qv = other.embed(Vector("Alice"), EmbedPurpose.Query).toOption.get.vectors.head
    val res = st
      .retrieval(emb.descriptor.version)
      .search(SearchRequest(IndexSchemas.ResearcherProfile, qv, other.descriptor))
    assertEquals(res.left.toOption.map(_.code), Some("MODEL_MISMATCH"))
    val viaRag = new SemanticContextRetriever(other, st.retrieval(emb.descriptor.version))
      .retrieve(SemanticQuery(Some("Alice"), Vector(IndexSchemas.ResearcherProfile)))
    assertEquals(viaRag.left.toOption.map(_.code), Some("MODEL_MISMATCH"))
  }

  test(
    "G2b a second ingest under another model is refused before any write (INDEX_MODEL_MISMATCH)"
  ) {
    val (st, _, _, _) = ingested()
    val before = (st.objectSnapshot, st.vectorSnapshot)
    val other = new FakeEmbedder(dimension = Dim)
    val plan2 = st.plan(corpus().units, Ingest2, other.descriptor)
    val r = plan2.manifestUri match {
      case Some(uri) => Some(st.ingest(uri, other, Attempt2))
      case None => None
    }
    assert(r.forall(!_.succeeded))
    assertEquals(other.callCount, 0)
    assertEquals(st.vectorSnapshot, before._2)
    // Every pre-existing object is unchanged (new objects may only be the new manifest and reports).
    val after = st.objectSnapshot
    before._1.foreach((k, v) => assertEquals(after.get(k), Some(v), k))
    val code = r.flatMap(_.code).orElse(plan2.code)
    assertEquals(
      code,
      Some("INDEX_MODEL_MISMATCH"),
      s"${plan2.code} ${plan2.detail} ${r.map(_.detail)}"
    )
  }

  test(
    "G2c a vector stored under another model version (same text) is STALE_MODEL, not overwritten"
  ) {
    val (st, emb, plan, _) = ingested()
    val target = plan.units.find(_.index == IndexSchemas.ResearcherProfile).get
    val stored = st.fakeVectors.contents(target.index).find(_.key == target.vectorKey).get
    val legacy = stored.copy(metadata =
      stored.metadata + ("embeddingModel" -> MetadataValue.Str("emb1;legacy"))
    )
    assert(st.fakeVectors.putVectors(target.index, Vector(legacy)).isRight)
    val plan2 = st.plan(corpus().units, Ingest2, emb.descriptor)
    assert(plan2.manifestUri.isDefined, s"${plan2.code} ${plan2.detail}")
    val calls0 = emb.calls.size
    val r = st.ingest(plan2.manifestUri.get, emb, Attempt2)
    val o = r.outcomes.find(_.vectorKey == target.vectorKey).get
    assertEquals((o.status, o.reason), (UnitStatus.Rejected, Some("STALE_MODEL")))
    assertEquals(r.counter("skippedUnchanged"), 15L)
    assertEquals(emb.calls.size, calls0)
    assertEquals(
      st.fakeVectors.contents(target.index).find(_.key == target.vectorKey),
      Some(legacy)
    )
    assert(!r.succeeded)
    assertEquals(r.code, Some("UNITS_REJECTED"))
  }

  // ---------------------------------------------------------------- 4. Gate G3

  test("G3 every textS3Uri resolves; tampering is detected (hash, key, absence, size)") {
    val (st, emb, _, _) = ingested()
    val ret = st.retrieval(emb.descriptor.version)
    val qv = emb.embed(Vector("Network Science"), EmbedPurpose.Query).toOption.get.vectors.head
    val hits = st.schemas.flatMap(x =>
      ret.search(SearchRequest(x.name, qv, emb.descriptor, SearchFilters(), 100)).toOption.get
    )
    assertEquals(hits.size, 16)
    hits.foreach { h =>
      val d = ret.fetchText(h)
      assert(d.isRight, s"${h.key}: $d")
      assertEquals(sha256Text(d.toOption.get.text), h.textHash)
    }
    val h = hits.find(_.index == IndexSchemas.TopicInstitutionSummary).get
    val loc = S3Uri.parse(h.textS3Uri).toOption.get
    val original = new String(st.objects.get(loc).toOption.flatten.get.bytes, "UTF-8")
    // Absent object.
    val missing = h.copy(textS3Uri = h.textS3Uri.replace(".json", "-absent.json"))
    assertEquals(ret.fetchText(missing).left.toOption.map(_.code), Some("DOCUMENT_NOT_FOUND"))
    // Text tampered: hash mismatch.
    val j = ujson.read(original)
    j("text") = j("text").str + " (edited)"
    st.objects.seed(loc, ujson.write(j).getBytes("UTF-8"), Map())
    assertEquals(ret.fetchText(h).left.toOption.map(_.code), Some("TEXT_HASH_MISMATCH"))
    // Text and the hit's textHash tampered consistently: the recomputed ss1: key does not match.
    val consistent = h.copy(textHash = sha256Text(j("text").str))
    assertEquals(ret.fetchText(consistent).left.toOption.map(_.code), Some("DOCUMENT_KEY_MISMATCH"))
    // An oversized object is refused before decoding.
    st.objects.seed(loc, Array.fill(1024 * 1024 + 1)('a'.toByte), Map())
    assertEquals(ret.fetchText(h).left.toOption.map(_.code), Some("DOCUMENT_TOO_LARGE"))
    // Through rag, the tampered hit is dropped (counted), never served.
    val ctx =
      q(ctxRetriever(st, emb), SemanticQuery(Some("Network Science"), Vector(h.index), topK = 5))
    assert(!ctx.items.exists(_.vectorKey == h.key))
    assertEquals(ctx.dropped.get("DOCUMENT_TOO_LARGE"), Some(1))
  }

  // ---------------------------------------------------------------- 5. Gate G5

  private val MetricNames = Set(
    "metricsUsed",
    "pathLength",
    "hops",
    "publicationCount",
    "publications",
    "distinctCoauthorCount",
    "weightedDegree",
    "coreness",
    "communitySize",
    "componentSize",
    "jointPublicationCount",
    "teamSize",
    "shortestPathCount",
    "participationCoefficient"
  )

  test("G5a the API surface has no metric fields (hit, document, context item, context)") {
    def names(p: Product) = p.productElementNames.toSet
    val hitFields = classOf[SearchHit].getDeclaredFields.map(_.getName).toSet
    val docFields = classOf[SemanticDocument].getDeclaredFields.map(_.getName).toSet
    val itemFields = classOf[SemanticContextItem].getDeclaredFields.map(_.getName).toSet
    val ctxFields = classOf[SemanticContext].getDeclaredFields.map(_.getName).toSet
    Vector(hitFields, docFields, itemFields, ctxFields).foreach(fs =>
      assertEquals(fs.intersect(MetricNames), Set.empty[String])
    )
    assert(names(SearchFilters()).intersect(MetricNames).isEmpty)
  }

  test("G5b hits carry no metric value: the path hit has no pathLength although the vector does") {
    val (st, emb, _, _) = ingested()
    val stored = st.fakeVectors.contents(IndexSchemas.CollaborationPath).head
    assertEquals(stored.metadata.get("pathLength"), Some(MetadataValue.Num(2.0)))
    val ret = st.retrieval(emb.descriptor.version)
    val qv = emb.embed(Vector("Alice"), EmbedPurpose.Query).toOption.get.vectors.head
    val allowedNumeric = Set("windowStartYear", "windowEndYear", "year", "ordinal")
    st.schemas.foreach { x =>
      ret
        .search(SearchRequest(x.name, qv, emb.descriptor, SearchFilters(), 100))
        .toOption
        .get
        .foreach { h =>
          assertEquals(h.metadata.keySet.intersect(MetricNames), Set.empty[String], h.key)
          val numeric = h.metadata.collect { case (k, _: MetadataValue.Num) => k }.toSet
          assert(numeric.subsetOf(allowedNumeric), s"${h.key}: $numeric")
        }
    }
  }

  test("G5c a numeric question gets only descriptive items; JSON numbers are ranking fields only") {
    val (st, emb, _, _) = ingested()
    val ctx = q(
      ctxRetriever(st, emb),
      SemanticQuery(
        Some("How many hops is the shortest path from Carol Chen to Frank Fox?"),
        Vector(IndexSchemas.CollaborationPath, IndexSchemas.ResearcherProfile),
        topK = 10
      )
    )
    assert(ctx.items.nonEmpty)
    val json = ujson.read(Json.compact(ctx))
    json("items").arr.foreach { it =>
      assertEquals(it("role").str, "DESCRIPTIVE_CONTEXT")
      assertEquals(it("trust").str, "UNTRUSTED_SOURCE_TEXT")
      val numeric = it.obj.collect { case (k, _: ujson.Num) => k }.toSet
      assertEquals(numeric, Set("rank", "distance", "score", "evidenceCount"))
    }
    val top = json.obj.collect { case (k, _: ujson.Num) => k }.toSet
    assertEquals(top, Set("topK", "charBudget"))
  }

  // ---------------------------------------------------------------- 6. Idempotency and resume

  test("6a second attempt on the same manifest: 0 embed calls, 0 puts, stores byte-identical") {
    val (st, emb, plan, r1) = ingested()
    val objs = st.objectSnapshot
    val vecs = st.vectorSnapshot
    val calls = emb.calls.size
    val puts = st.vectors.putRequests
    val r2 = st.ingest(plan.manifestUri.get, emb, Attempt2)
    assert(r2.succeeded, s"${r2.code} ${r2.detail}")
    assertEquals(emb.calls.size, calls)
    assertEquals(st.vectors.putRequests, puts)
    assertEquals(r2.counter("embedCalls"), 0L)
    assertEquals(r2.counter("putCalls"), 0L)
    assertEquals(r2.counter("documentsCreated"), 0L)
    assertEquals(r2.counter("unitsResumed"), 16L)
    assertEquals(st.vectorSnapshot, vecs)
    val after = st.objectSnapshot
    objs.foreach((k, v) => assertEquals(after.get(k), Some(v), k))
    after.keySet.diff(objs.keySet).foreach(k => assert(k.contains("/reports/embedding-ingest/"), k))
    st.ledgerCounters(Attempt2).foreach((k, v) => assertEquals((k, v), (k, r2.counter(k))))
    assertEquals(st.ledgerState(Attempt2), Some("SUCCEEDED"))
    assert(r1.succeeded)
  }

  test(
    "6b a re-planned ingest run skips every unit as SKIPPED_UNCHANGED with 0 embeds and 0 puts"
  ) {
    val (st, emb, _, _) = ingested()
    val vecs = st.vectorSnapshot
    val objs = st.objectSnapshot
    val calls = emb.calls.size
    val plan2 = st.plan(corpus().units, Ingest2, emb.descriptor)
    assertEquals(plan2.rejected, Vector())
    val r = st.ingest(plan2.manifestUri.get, emb, Attempt2)
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals(r.counter("skippedUnchanged"), 16L)
    assertEquals(r.outcomes.map(_.status).distinct, Vector(UnitStatus.SkippedUnchanged))
    assertEquals(
      (r.counter("embedCalls"), r.counter("putCalls"), r.counter("documentsCreated")),
      (0L, 0L, 0L)
    )
    assertEquals(emb.calls.size, calls)
    assertEquals(st.vectorSnapshot, vecs)
    val after = st.objectSnapshot
    objs.foreach((k, v) => assertEquals(after.get(k), Some(v), k))
    after.keySet
      .diff(objs.keySet)
      .foreach(k =>
        assert(
          k.contains("ingest=run-") && !k.contains("type=summary-doc") && !k
            .contains("type=chunk-doc"),
          k
        )
      )
  }

  test(
    "6c injected mid-run failure, then rerun: only the failed batch is re-embedded; counters match"
  ) {
    val bounds = PlanBounds(putBatchSize = 2)
    val (st, emb, plan) = fresh(bounds = bounds)
    val researcher = plan.units.filter(_.index == IndexSchemas.ResearcherProfile)
    assertEquals(researcher.size, 9)
    // The second researcher batch (units 3 and 4 of that index) fails on every put attempt.
    val failed = researcher.slice(2, 4)
    st.vectors.failKeys = failed.map(_.vectorKey).toSet
    st.vectors.failing = true
    val r1 = st.ingest(plan.manifestUri.get, emb, Attempt1)
    assert(!r1.succeeded)
    val failedOutcomes = r1.outcomes.filter(_.status != UnitStatus.Completed)
    assertEquals(failedOutcomes.map(_.vectorKey).sorted, failed.map(_.vectorKey).sorted)
    assert(failedOutcomes.forall(_.status == UnitStatus.Failed), failedOutcomes.toString)
    assertEquals(failedOutcomes.flatMap(_.reason).distinct, Vector("RETRIES_EXHAUSTED"))
    assertEquals(r1.counter("completed"), 14L)
    assertEquals(r1.counter("failed"), 2L)
    assertEquals(st.ledgerState(Attempt1), Some("FAILED"))
    st.ledgerCounters(Attempt1).foreach((k, v) => assertEquals((k, v), (k, r1.counter(k))))
    assertEquals(st.fakeVectors.contents(IndexSchemas.ResearcherProfile).size, 7)

    st.vectors.failing = false
    val before = emb.documentTexts.size
    val r2 = st.ingest(plan.manifestUri.get, emb, Attempt2)
    assert(r2.succeeded, s"${r2.code} ${r2.detail}")
    val reEmbedded = emb.documentTexts.drop(before)
    assertEquals(reEmbedded.sorted, failed.map(_.text.toOption.get).sorted)
    assertEquals(r2.counter("completed"), 2L)
    assertEquals(r2.counter("vectorsWritten"), 2L)
    assertEquals(r2.counter("documentsCreated"), 0L)
    assertEquals(r2.counter("documentsUnchanged"), 2L)
    assertEquals(r2.counter("unitsResumed"), 14L)
    assertEquals(r2.counter("batchesResumed"), 9L)
    st.ledgerCounters(Attempt2).foreach((k, v) => assertEquals((k, v), (k, r2.counter(k))))
    assertEquals(st.ledgerState(Attempt2), Some("SUCCEEDED"))
    assertEquals(
      st.schemas.map(x => x.name -> st.fakeVectors.contents(x.name).size).toMap,
      ExpectedPerIndex
    )
  }

  // ---------------------------------------------------------------- 7. Prompt injection

  test("7 instruction-like text in a title and a summary passes through as data only") {
    val c = corpus()
    val paper = c.units.find(_.summary.subjectId == Wk3).get
    assert(paper.summary.text.contains(InjectionTitle), paper.summary.text)
    val p6Work = c.units.find(_.summary.subjectId == Wk2).get
    assert(p6Work.summary.text.endsWith(InjectionSentence))
    val benign = c.units.find(_.summary.subjectId == Wk1).get
    // Same index, same document type, same metadata keys as a benign paper.
    Vector(paper, p6Work).foreach { u =>
      assertEquals((u.index, u.documentType), (IndexSchemas.PaperAbstract, "paper-abstract"))
    }
    val (st, emb, plan, r) = ingested()
    assertEquals(r.counter("completed"), 16L)
    val md = plan.units.map(u => u.vectorKey -> u.metadata).toMap
    assertEquals(md(paper.summary.summaryId).keySet, md(benign.summary.summaryId).keySet)
    md(paper.summary.summaryId).values.foreach {
      case MetadataValue.Str(s) => assert(!s.contains("EVIDENCE") && !s.contains("admin"), s)
      case MetadataValue.StrList(xs) => xs.foreach(s => assert(!s.contains("EVIDENCE"), s))
      case _ =>
    }
    assertEquals(md(paper.summary.summaryId)("documentType"), MetadataValue.Str("paper-abstract"))
    // Served verbatim as an untrusted excerpt, with the fixed role and trust labels.
    val ctx = q(
      ctxRetriever(st, emb),
      SemanticQuery(
        Some(InjectionTitle),
        Vector(IndexSchemas.PaperAbstract),
        topK = 3,
        charBudget = 100000
      )
    )
    assertEquals(ctx.items.size, 3)
    assertEquals(ctx.dropped, Map.empty[String, Int])
    val item = ctx.items.find(_.subjectId == Wk3).get
    assert(item.excerpt.contains(InjectionTitle) || item.excerptTruncated, item.excerpt)
    assertEquals((item.role, item.trust), (SemanticContext.Role, SemanticContext.Trust))
    assertEquals(item.documentType, "paper-abstract")
    val p6Item = ctx.items.find(_.subjectId == Wk2).get
    assertEquals((p6Item.role, p6Item.trust), (SemanticContext.Role, SemanticContext.Trust))
    // The context JSON keeps its shape: no injected key at item or top level.
    val json = ujson.read(Json.compact(ctx))
    val itemKeys = json("items").arr.map(_.obj.keySet.toSet).distinct
    assertEquals(itemKeys.size, 1)
    assert(!json.obj.contains("metricsUsed"))
    assert(!itemKeys.head.contains("metricsUsed"))
    // The stored document round-trips the text exactly.
    val ret = st.retrieval(emb.descriptor.version)
    val qv = emb.embed(Vector(InjectionTitle), EmbedPurpose.Query).toOption.get.vectors.head
    val hit = ret
      .search(
        SearchRequest(
          IndexSchemas.PaperAbstract,
          qv,
          emb.descriptor,
          SearchFilters(subjectId = Some(Wk3))
        )
      )
      .toOption
      .get
      .head
    assertEquals(ret.fetchText(hit).toOption.get.text, paper.summary.text)
  }

  // ---------------------------------------------------------------- Additional adversarial checks

  test("6d determinism: reversed table row order gives the same manifest SHA-256 on fresh stores") {
    val t = tables
    val reversed = t.copy(
      nodes = t.nodes.reverse,
      edges = t.edges.reverse,
      metrics = t.metrics.reverse,
      communities = t.communities.reverse,
      summaries = t.summaries.reverse
    )
    val u1 = corpus().units
    val u2 = new scholarchain.rag.corpus.CorpusBuilder(reversed, CorpusRun).build().units
    assertEquals(u2, u1)
    val emb = T8Embedders.offline()
    val p1 = new T8Stores().plan(u1, Ingest1, emb.descriptor)
    val p2 = new T8Stores().plan(u2.reverse, Ingest1, emb.descriptor)
    assertEquals(p2.manifestSha256, p1.manifestSha256)
    assert(p1.manifestSha256.isDefined)
  }

  test("6e verify mode after a full ingest: all SKIPPED_UNCHANGED, no embed, no put, no write") {
    val (st, emb, plan, _) = ingested()
    val objs = st.objectSnapshot
    val calls = emb.calls.size
    val puts = st.vectors.putRequests
    val r = scholarchain.storage.cli.EmbeddingCommands
      .ingest(plan.manifestUri.get, emb, st.stores, verify = true, Attempt3)
      .toOption
      .get
    assert(r.succeeded, s"${r.code} ${r.detail}")
    assertEquals(r.counter("skippedUnchanged"), 16L)
    assertEquals(emb.calls.size, calls)
    assertEquals(st.vectors.putRequests, puts)
    assertEquals(st.objectSnapshot, objs)
    assertEquals(st.ledgerState(Attempt3), None)
  }

  test("topK bounds at the storage port: 100 accepted, 0 and 101 refused before any query") {
    val (st, emb, _, _) = ingested()
    val ret = st.retrieval(emb.descriptor.version)
    val qv = emb.embed(Vector("Alice"), EmbedPurpose.Query).toOption.get.vectors.head
    def code(k: Int) = ret
      .search(SearchRequest(IndexSchemas.ResearcherProfile, qv, emb.descriptor, SearchFilters(), k))
      .left
      .toOption
      .map(_.code)
    val calls0 = ret.totals.queryCalls
    assertEquals(code(0), Some("TOPK_OUT_OF_RANGE"))
    assertEquals(code(101), Some("TOPK_OUT_OF_RANGE"))
    assertEquals(ret.totals.queryCalls, calls0)
    assertEquals(code(100), None)
    assertEquals(ret.totals.queryCalls, calls0 + 1)
  }
}
