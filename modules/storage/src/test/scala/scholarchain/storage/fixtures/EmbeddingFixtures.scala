package scholarchain.storage.fixtures

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.model.*
import scholarchain.storage.embedding.*
import scholarchain.storage.fixtures.LoaderFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.repo.StoreInstance
import scholarchain.storage.testkit.{FakeEmbedder, FakeObjectStore}
import scholarchain.storage.vectors.IndexSchemas

/** Hand-checkable Phase 8 fixtures (STORAGE.md section 16.11). Placeholders only. */
object EmbeddingFixtures {

  val VectorBucket = "example-vector-bucket"
  val VStore: StoreInstance = StoreInstance(LoadTarget.S3Vectors, VectorBucket)
  val CorpusRun = "run1:00000000-0000-4000-8000-0000000000c1"
  val IngestRun1 = "run1:00000000-0000-4000-8000-000000000101"
  val IngestRun2 = "run1:00000000-0000-4000-8000-000000000102"
  val Attempt1 = "run1:00000000-0000-4000-8000-0000000000a1"
  val Attempt2 = "run1:00000000-0000-4000-8000-0000000000a2"
  val Attempt3 = "run1:00000000-0000-4000-8000-0000000000a3"
  val Attempt4 = "run1:00000000-0000-4000-8000-0000000000a4"
  val Now = "2026-11-23T10:00:00Z"
  val EmbDim = 4
  val ChunkVersion = "chunk-v1-20-5"

  val descriptor: EmbeddingModelDescriptor = FakeEmbedder.descriptor(dimension = EmbDim)

  val Ref: SourceRef =
    SourceRef(s"s3://$Bucket/output/graph/summaries/part-00000.parquet", "a" * 64)

  val sc: Vector[String] = Vector("scholarchain")

  def unit(
      s: SemanticSummary,
      index: String,
      documentType: String,
      extra: UnitMetadata = UnitMetadata(sc),
      chunks: Vector[ChunkSpec] = Vector(),
      refs: Vector[SourceRef] = Vector(Ref)
  ): CorpusUnit = CorpusUnit(s, index, documentType, extra, chunks, refs)

  val rUnit: CorpusUnit = unit(
    researcherSummary,
    IndexSchemas.ResearcherProfile,
    "researcher-profile",
    UnitMetadata(
      sc,
      researcherId = Some(researcherA),
      communityId = Some(researcherA),
      topicIds = Vector(topicId)
    )
  )

  val rBUnit: CorpusUnit = unit(
    researcherSummaryB,
    IndexSchemas.ResearcherProfile,
    "researcher-profile",
    UnitMetadata(sc, researcherId = Some(researcherB))
  )

  val wUnit: CorpusUnit = unit(
    workSummary,
    IndexSchemas.PaperAbstract,
    "paper-abstract",
    UnitMetadata(
      sc,
      workId = Some(workId),
      year = Some(2020),
      topicIds = Vector(topicId),
      source = Some("DBLP")
    )
  )

  val tUnit: CorpusUnit =
    unit(topicSummary, IndexSchemas.TopicInstitutionSummary, "topic-summary")

  /** A longer summary with a non-BMP character (U+1D538) before its chunks. */
  val longSummary: SemanticSummary = summary(
    SummarySubjectType.Researcher,
    researcherB,
    "𝔸 alpha. Beta gamma delta. Epsilon zeta eta.",
    Vector(researcherB, coauthorEdgeId),
    window = "w2020-2025"
  )

  val longLength: Int = longSummary.text.codePointCount(0, longSummary.text.length)

  def chunk(parent: SemanticSummary, ordinal: Int, start: Int, end: Int): ChunkSpec = {
    val text = Corpus.codePointSlice(parent.text, start, end).get
    val dt = Corpus.chunkDocumentType(parent.subjectType)
    ChunkSpec(
      get(
        StableIds
          .textUnit(parent.summaryId, ChunkVersion, dt, Some(ordinal), IdEncoding.textHash(text))
      ),
      parent.summaryId,
      ChunkVersion,
      dt,
      ordinal,
      start,
      end,
      text
    )
  }

  /** Three overlapping chunks covering the long summary: [0,9), [7,27), [20,len). */
  val longChunks: Vector[ChunkSpec] =
    Vector(
      chunk(longSummary, 0, 0, 9),
      chunk(longSummary, 1, 7, 27),
      chunk(longSummary, 2, 20, longLength)
    )

  val chunkedUnit: CorpusUnit = unit(
    longSummary,
    IndexSchemas.ResearcherProfile,
    "researcher-profile",
    UnitMetadata(sc, researcherId = Some(researcherB)),
    longChunks
  )

  /** The corpus of the runner tests: 4 summary units and 3 chunk units = 7 vectors. */
  val corpus: Vector[CorpusUnit] = Vector(rUnit, rBUnit, wUnit, tUnit, chunkedUnit)

  def request(
      ingest: String = IngestRun1,
      bounds: PlanBounds = PlanBounds(),
      d: EmbeddingModelDescriptor = descriptor,
      createdAt: String = Now
  ): PlanRequest =
    PlanRequest(
      GraphRunId,
      CorpusRun,
      ingest,
      StoreRoot,
      VStore,
      d,
      createdAt,
      "code-v1",
      bounds,
      Vector(Ref)
    )

  def objects(): FakeObjectStore = new FakeObjectStore
}
