package scholarchain.storage.embedding

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.*
import scholarchain.storage.fixtures.EmbeddingFixtures.*
import scholarchain.storage.fixtures.LoaderFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.testkit.FakeObjectStore
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.*

/**
 * Corpus validation, manifest and planner (STORAGE.md sections 16.2, 16.3, 16.11:
 * `CorpusUnitValidationSuite`, `EmbeddingManifestSuite`, `EmbeddingPlannerSuite`).
 */
class EmbeddingPlannerSuite extends FunSuite {

  private val CorpusLabel = "run-" + CorpusRun.stripPrefix("run1:")

  private def planner(
      o: FakeObjectStore = objects(),
      t: scholarchain.storage.ports.KeyValueTable = fakeTable()
  ) =
    new EmbeddingPlanner(o, new IndexBindings(ops(t)), retrier)

  private def reasons(us: Vector[CorpusUnit], req: PlanRequest = request()): Vector[String] =
    planner().plan(req, us).rejected.map(_.reason)

  test("a corpus of 4 summaries and 1 chunked summary plans 7 units; header, parts, reading") {
    val o = objects()
    val r = planner(o).plan(request(), corpus)
    assertEquals(r.code, None, r.detail)
    assertEquals(r.rejected, Vector())
    val h = r.header.get
    assertEquals(h.unitCount, 7)
    assertEquals(h.corpusRunId, CorpusRun)
    assertEquals(h.ingestRunId, IngestRun1)
    assertEquals(h.descriptor, descriptor)
    assertEquals(
      h.indexes.map(i => i.name -> i.units),
      Vector(
        "researcher-profile-v1" -> 5,
        "paper-abstract-v1" -> 1,
        "topic-institution-summary-v1" -> 1
      )
    )
    assertEquals(h.parts.size, 1)
    assertEquals(h.templateVersions, Vector("p6-summary-v1"))
    assertEquals(
      r.manifestUri.get,
      s"$StoreRoot/semantic-context/type=embedding-manifest/graph-run=$GraphRunLabel/ingest=run-00000000-0000-4000-8000-000000000101/manifest.json"
    )
    // Units ordered by (index, vectorKey) byte-wise, unitIndex 0..6.
    assertEquals(r.units.map(_.unitIndex), (0 until 7).toVector)
    val order = r.units.map(u => (u.index, u.vectorKey))
    assertEquals(
      order,
      order.sortWith((a, b) =>
        if (a._1 != b._1) IdEncoding.compareUtf8(a._1, b._1) < 0
        else IdEncoding.compareUtf8(a._2, b._2) < 0
      )
    )
    val read = ManifestReading.readUri(o, retrier, r.manifestUri.get).toOption.get
    assertEquals(ManifestReading.readUnits(o, retrier, read), Right(r.units))
    assertEquals(read.headerBytes, ManifestHeader.bytes(h).length.toLong)
    assertEquals(read.sha256, r.manifestSha256.get)
    assertEquals(read.header, h)
    // Nothing but the manifest was written: no document, no vector.
    assertEquals(
      o.locations.map(_.key.split("/").last).sorted,
      Vector("manifest.json", "part-00000.jsonl", "plan-rejected.jsonl")
    )
  }

  test("unit line and header round trips; textS3Uri parses to the document object") {
    val r = planner().plan(request(), corpus)
    r.units.foreach { u =>
      assertEquals(ManifestUnit.fromLine(ManifestUnit.line(u)), Right(u))
      assertEquals(S3Uri.parse(u.textS3Uri).map(S3Uri.render), Right(u.textS3Uri))
      assertEquals(u.document.uri, u.textS3Uri)
      assertEquals(u.document.sha256, IdEncoding.sha256Hex(u.document.content.getBytes("UTF-8")))
      assertEquals(u.textHash, VectorMetadataBuilder.textHash(u.text.toOption.get))
    }
    val h = r.header.get
    assertEquals(ManifestHeader.fromBytes(ManifestHeader.bytes(h)), Right(h))
    assert(!ManifestUnit.line(r.units.head).contains("\n"))
  }

  test(
    "the chunk document holds every ch1: input, the offsets and the parent; parent rides along"
  ) {
    val r = planner().plan(request(), Vector(chunkedUnit))
    assertEquals(r.units.size, 3)
    val c1 = r.units.find(_.vectorKey == longChunks(1).chunkId).get
    val j = ujson.read(c1.document.content)
    assertEquals(j("entityId").str, longSummary.summaryId)
    assertEquals(j("sourceVersion").str, ChunkVersion)
    assertEquals(j("documentType").str, "RESEARCHER_PROFILE")
    assertEquals(j("ordinal").num, 1.0)
    assertEquals(j("textHash").str, IdEncoding.textHash(longChunks(1).text))
    assertEquals((j("startChar").num, j("endChar").num), (7.0, 27.0))
    assertEquals(j("parentSummaryId").str, longSummary.summaryId)
    assertEquals(j("evidenceRef").str, c1.parentDocument.get.uri)
    assert(c1.textS3Uri.contains("/type=chunk-doc/window=w2020-2025/run=" + GraphRunLabel + "/"))
    assertEquals(c1.metadata("parentSummaryId"), MetadataValue.Str(longSummary.summaryId))
    assertEquals(c1.metadata("ordinal"), MetadataValue.Num(1))
    assertEquals(c1.metadata("chunkCount"), MetadataValue.Num(3))
    assertEquals(c1.metadata("evidenceRef"), MetadataValue.Str(c1.parentDocument.get.uri))
    assertEquals(
      c1.slot,
      s"researcher-profile-v1|RESEARCHER|$researcherB|w2020-2025|researcher-profile|1"
    )
  }

  test("chunk offsets are code points: the non-BMP character counts once; overlap accepted") {
    assertEquals(longChunks.head.text, "𝔸 alpha. ")
    assertEquals(longChunks(1).text.take(2), ". ")
    assertEquals(reasons(Vector(chunkedUnit)), Vector())
  }

  test(
    "CHUNK_NOT_IN_PARENT: trimmed, prefixed, outside, non-increasing; INVALID_CHUNK_ID; WRONG_DOCUMENT_TYPE"
  ) {
    def withChunk(c: ChunkSpec, i: Int = 0) = chunkedUnit.copy(chunks = longChunks.updated(i, c))
    def respec(c: ChunkSpec, text: String) = {
      val id = scholarchain.core.ids.StableIds
        .textUnit(
          c.entityId,
          c.sourceVersion,
          c.documentType,
          Some(c.ordinal),
          IdEncoding.textHash(text)
        )
        .toOption
        .get
      c.copy(text = text, chunkId = id)
    }
    val c0 = longChunks.head
    assertEquals(
      reasons(Vector(withChunk(respec(c0, c0.text.trim)))),
      Vector("CHUNK_NOT_IN_PARENT")
    )
    assertEquals(
      reasons(Vector(withChunk(respec(c0, "x" + c0.text)))),
      Vector("CHUNK_NOT_IN_PARENT")
    )
    assertEquals(
      reasons(Vector(withChunk(c0.copy(endChar = longLength + 5)))),
      Vector("CHUNK_NOT_IN_PARENT")
    )
    assertEquals(
      reasons(Vector(chunkedUnit.copy(chunks = longChunks.reverse))),
      Vector("CHUNK_NOT_IN_PARENT")
    )
    assertEquals(
      reasons(Vector(withChunk(c0.copy(chunkId = longChunks(1).chunkId)))),
      Vector("INVALID_CHUNK_ID")
    )
    assertEquals(
      reasons(Vector(withChunk(c0.copy(entityId = researcherSummary.summaryId)))),
      Vector("INVALID_CHUNK_ID")
    )
    assertEquals(
      reasons(Vector(withChunk(c0.copy(documentType = DocumentType.WorkAbstract)))),
      Vector("WRONG_DOCUMENT_TYPE")
    )
  }

  test("unit validation: every section 16.2 reason, one per root cause") {
    val other = "run1:00000000-0000-4000-8000-0000000000ee"
    val cases = Vector(
      rUnit.copy(summary =
        researcherSummary.copy(summaryId = researcherSummaryB.summaryId)
      ) -> "INVALID_RECORD",
      rUnit.copy(summary =
        researcherSummary.copy(provenance =
          researcherSummary.provenance
            .copy(runId = other, snapshot = "run-" + other.stripPrefix("run1:"))
        )
      ) -> "CORPUS_RUN_MISMATCH",
      rUnit.copy(summary =
        researcherSummary.copy(provenance =
          researcherSummary.provenance
            .copy(runId = CorpusRun, snapshot = CorpusLabel) // datasets only
        )
      ) -> "CORPUS_RUN_MISMATCH",
      rUnit.copy(index = "no-such-index-v1") -> "UNKNOWN_INDEX",
      rUnit.copy(index = IndexSchemas.PaperAbstract) -> "SUBJECT_NOT_IN_INDEX",
      rUnit.copy(documentType = "paper-abstract") -> "WRONG_DOCUMENT_TYPE",
      rUnit.copy(extra = rUnit.extra.copy(sourceDatasets = Vector())) -> "MISSING_SOURCE_DATASETS",
      rUnit.copy(extra = rUnit.extra.copy(sourceDatasets = Vector("wikipedia"))) -> "INVALID_EXTRA",
      rUnit.copy(extra = rUnit.extra.copy(researcherId = Some(researcherB))) -> "INVALID_EXTRA",
      rUnit.copy(extra = rUnit.extra.copy(topicIds = Vector.fill(6)(topicId))) -> "INVALID_EXTRA",
      wUnit.copy(extra = wUnit.extra.copy(source = Some("dblp"))) -> "INVALID_EXTRA",
      tUnit.copy(extra = tUnit.extra.copy(topicIds = Vector(workId))) -> "INVALID_EXTRA",
      rUnit.copy(sourceRefs = Vector()) -> "MISSING_SOURCE_REFERENCE",
      rUnit.copy(sourceRefs = Vector(Ref.copy(sha256 = "x"))) -> "MISSING_SOURCE_REFERENCE"
    )
    cases.foreach((u, want) => assertEquals(reasons(Vector(u)), Vector(want), want))
    // A rag record of the corpus run whose upstream snapshots name the graph run is accepted.
    val rag = researcherSummary.copy(provenance =
      researcherSummary.provenance.copy(
        runId = CorpusRun,
        snapshot = CorpusLabel,
        upstreamSnapshots = Vector(SnapshotRef(SourceType.ScholarChain, GraphRunLabel))
      )
    )
    assertEquals(reasons(Vector(rUnit.copy(summary = rag))), Vector())
  }

  test("TEXT_TOO_LONG_FOR_MODEL at plan time; malformed metadata rejected before any write") {
    val o = objects()
    val small = request(d = descriptor.copy(maxInputChars = 10))
    val r = planner(o).plan(small, Vector(rUnit))
    assertEquals(r.rejected.map(_.reason), Vector("TEXT_TOO_LONG_FOR_MODEL"))
    // A 600-character community ID: METADATA_VALUE_TOO_LONG from the section 5.3 validator.
    val long =
      rUnit.copy(extra = rUnit.extra.copy(communityId = None, venueId = Some("vn1:" + "v" * 600)))
    assertEquals(reasons(Vector(long)), Vector("INVALID_EXTRA"))
  }

  test("missing optional source omits the key and is counted, not rejected") {
    val r = planner().plan(request(), Vector(wUnit.copy(extra = wUnit.extra.copy(source = None))))
    assertEquals(r.rejected, Vector())
    assertEquals(r.header.get.sourceOmitted, 1L)
    assert(!r.units.head.metadata.contains("source"))
  }

  test(
    "duplicates: identical repeat planned once; same key different content conflicts; two keys one slot"
  ) {
    val r1 = planner().plan(request(), Vector(rUnit, rUnit, tUnit))
    assertEquals((r1.header.get.unitCount, r1.header.get.duplicateSkipped), (2, 1))
    val changed = rUnit.copy(extra = rUnit.extra.copy(communityId = None))
    val r2 = planner().plan(request(), Vector(rUnit, changed, tUnit))
    assertEquals(
      r2.rejected.map(_.reason),
      Vector("DUPLICATE_KEY_CONFLICT", "DUPLICATE_KEY_CONFLICT")
    )
    assertEquals(r2.header.get.unitCount, 1)
    val sameSlot = summary(
      SummarySubjectType.Researcher,
      researcherA,
      "Josiah Carberry, other text.",
      Vector(researcherA)
    )
    val r3 = planner().plan(request(), Vector(rUnit, rUnit.copy(summary = sameSlot), tUnit))
    assertEquals(
      r3.rejected.map(_.reason),
      Vector("DUPLICATE_SLOT_CONFLICT", "DUPLICATE_SLOT_CONFLICT")
    )
  }

  test("MANIFEST_BOUND_EXCEEDED writes nothing and never truncates; bounds validated") {
    val o = objects()
    val r = planner(o).plan(request(bounds = PlanBounds(maxUnitsPerRun = 6)), corpus)
    assertEquals(r.code, Some("MANIFEST_BOUND_EXCEEDED"))
    assertEquals(o.locations, Vector())
    assertEquals(
      planner().plan(request(bounds = PlanBounds(maxUnitsPerRun = 100001)), corpus).code,
      Some("INVALID_BOUNDS")
    )
    assertEquals(
      planner().plan(request(bounds = PlanBounds(putBatchSize = 501)), corpus).code,
      Some("INVALID_BOUNDS")
    )
    assertEquals(
      planner().plan(request(bounds = PlanBounds(maxUnitsPerRun = 7)), corpus).code,
      None
    )
  }

  test(
    "parts split at unitsPerPart; keys never overwritten (a different header is MANIFEST_CONFLICT)"
  ) {
    val o = objects()
    val r = planner(o).plan(request(bounds = PlanBounds(unitsPerPart = 2)), corpus)
    assertEquals(r.header.get.parts.map(_.units), Vector(2, 2, 2, 1))
    val again = planner(o).plan(
      request(bounds = PlanBounds(unitsPerPart = 2), createdAt = "2026-11-24T00:00:00Z"),
      corpus
    )
    assertEquals(again.code, Some("MANIFEST_CONFLICT"))
    assertEquals(
      ManifestReading.readUri(o, retrier, r.manifestUri.get).map(_.header),
      Right(r.header.get)
    )
  }

  test("vector-key stability: the same corpus planned twice gives byte-identical parts and keys") {
    val (o1, o2) = (objects(), objects())
    val a = planner(o1).plan(request(), corpus)
    val b = planner(o2).plan(request(), corpus.reverse)
    assertEquals(a.units.map(_.vectorKey), b.units.map(_.vectorKey))
    assertEquals(a.header.get.parts.map(_.sha256), b.header.get.parts.map(_.sha256))
    assertEquals(a.manifestSha256, b.manifestSha256)
  }

  test("tampered part: reading its units fails HASH_MISMATCH; the header alone still reads") {
    val o = objects()
    val r = planner(o).plan(request(), corpus)
    val p = S3Uri.parse(r.header.get.parts.head.uri).toOption.get
    o.seed(p, "{}\n".getBytes("UTF-8"), Map.empty)
    val m = ManifestReading.readUri(o, retrier, r.manifestUri.get)
    assert(m.isRight)
    assertEquals(
      m.flatMap(ManifestReading.readUnits(o, retrier, _)).left.map(_.code),
      Left("HASH_MISMATCH")
    )
  }

  test("an inconsistent header (part counts differ from unitCount) is INVALID_MANIFEST") {
    val o = objects()
    val r = planner(o).plan(request(), corpus)
    val h = r.header.get.copy(unitCount = 8, ingestRunId = IngestRun2)
    val uri = r.manifestUri.get.replace("ingest=", "ingest=x")
    val b = ManifestHeader.bytes(h)
    o.seed(S3Uri.parse(uri).toOption.get, b, Map.empty)
    assertEquals(
      ManifestReading.readUri(o, retrier, uri).left.map(_.code),
      Left("INVALID_MANIFEST")
    )
  }

  test("SLOT_KEY_CHANGED against the newest earlier manifest of the binding only") {
    val o = objects()
    val t = fakeTable()
    val p = planner(o, t)
    val r1 = p.plan(request(), corpus)
    val b = new IndexBindings(ops(t))
    assert(b.bind(VStore, IndexSchemas.ResearcherProfile, GraphRunId, descriptor).isRight)
    assert(b.appendIngestRun(VStore, IndexSchemas.ResearcherProfile, IngestRun1).isRight)
    val edited = summary(
      SummarySubjectType.Researcher,
      researcherA,
      "Josiah Carberry, a new text.",
      researcherSummary.evidenceIds,
      researcherSummary.metricsUsed
    )
    val r2 = p.plan(request(ingest = IngestRun2), Vector(rUnit.copy(summary = edited), rBUnit))
    assertEquals(
      r2.rejected.map(r => r.reason -> r.summaryId),
      Vector("SLOT_KEY_CHANGED" -> edited.summaryId)
    )
    assertEquals(r2.units.map(_.vectorKey), Vector(researcherSummaryB.summaryId))
    assert(r1.units.exists(_.vectorKey == researcherSummary.summaryId))
  }
}
