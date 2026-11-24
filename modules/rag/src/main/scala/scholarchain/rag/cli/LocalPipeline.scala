package scholarchain.rag.cli

import scholarchain.core.model.LoadTarget
import scholarchain.rag.context.SemanticContextRetriever
import scholarchain.rag.embed.OfflineHashedEmbedder
import scholarchain.storage.cli.{EmbeddingCommands, EmbeddingStores}
import scholarchain.storage.embedding.*
import scholarchain.storage.repo.StoreInstance
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore, FakeVectorStore}
import scholarchain.storage.vectors.IndexSchemas

/**
 * What the dry run keeps of a plan (review R-P8 MAJOR-2): the manifest URI, hash and header, the
 * number of planned units and the rejections. The planned units themselves (`PlanResult.units`,
 * which embed every document) are not retained.
 */
final case class PlanSummary(
    manifestUri: String,
    manifestSha256: Option[String],
    header: Option[ManifestHeader],
    plannedUnits: Int,
    rejected: Vector[PlanRejection]
)

/**
 * One local plan-and-ingest: the fakes, the plan summary, the ingest result (per-unit outcomes are
 * not retained: `outcomeCount` keeps their number) and a retriever over the fakes.
 */
final case class LocalRun(
    embedder: OfflineHashedEmbedder,
    objects: FakeObjectStore,
    vectors: FakeVectorStore,
    plan: PlanSummary,
    result: IngestResult,
    outcomeCount: Int,
    retrieval: SemanticRetrieval,
    retriever: SemanticContextRetriever
) {
  def manifestUri: String = plan.manifestUri
}

/**
 * The dry run's storage wiring (RAG.md section 9): storage's planner and runner through
 * `EmbeddingCommands` against storage's **in-memory** fakes (`live = false`), with the offline
 * embedder. Used by the `dry-run` subcommand and by the retrieval smoke tests, so both exercise the
 * same path. Never touches AWS. The in-memory fakes necessarily hold every stored object (manifest
 * parts, documents, vectors); rag adds no further whole-corpus copy.
 */
object LocalPipeline {

  val Now: String = "2026-11-23T00:00:00Z"
  val StoreRoot: String = "s3://dry-run-store/scholarchain"
  val VStore: StoreInstance = StoreInstance(LoadTarget.S3Vectors, "dry-run-vector-bucket")
  val CodeVersion: String = "scholarchain-rag/r8-1"

  def run(
      units: Vector[CorpusUnit],
      corpusInputs: Vector[SourceRef],
      graphRunId: String,
      corpusRunId: String,
      ingestRunId: String,
      attemptRunId: String,
      dimension: Int,
      retrier: Retrier = Retrier.noWait(RetryPolicy.Default)
  ): Either[String, LocalRun] = {
    val embedder = new OfflineHashedEmbedder(dimension)
    val objects = new FakeObjectStore
    val vectors = new FakeVectorStore
    val schemas = IndexSchemas.all(dimension).toOption.toVector.flatten
    schemas.foreach(x => vectors.createIndex(x.spec))
    val stores = EmbeddingStores(
      objects,
      vectors,
      new FakeKeyValueTable("dry-run-registry"),
      new FakeKeyValueTable("dry-run-ledger"),
      retrier,
      retrier,
      Retrier.noWait(RetryPolicy(5, 200L, 20000L, 120000L)),
      StoreRoot,
      VStore,
      300000L,
      CodeVersion,
      () => Now,
      live = false
    )
    val req = PlanRequest(
      graphRunId,
      corpusRunId,
      ingestRunId,
      StoreRoot,
      VStore,
      embedder.descriptor,
      Now,
      CodeVersion,
      PlanBounds(),
      corpusInputs
    )
    for {
      summary <- planOnly(req, units, stores)
      res <- EmbeddingCommands
        .ingest(summary.manifestUri, embedder, stores, verify = false, attemptRunId)
        .left
        .map(_.message)
    } yield {
      val bindings =
        schemas.map(x => RetrievalBinding(x.name, embedder.descriptor.version, graphRunId))
      val retrieval = new SemanticRetrieval(vectors, objects, retrier, dimension, bindings)
      LocalRun(
        embedder,
        objects,
        vectors,
        summary,
        res.copy(outcomes = Vector.empty),
        res.outcomes.size,
        retrieval,
        new SemanticContextRetriever(embedder, retrieval)
      )
    }
  }

  /** Plans and keeps only the [[PlanSummary]]; the `PlanResult` is released on return. */
  private def planOnly(
      req: PlanRequest,
      units: Vector[CorpusUnit],
      stores: EmbeddingStores
  ): Either[String, PlanSummary] =
    EmbeddingCommands.plan(req, units, stores).left.map(_.message).flatMap { plan =>
      plan.manifestUri
        .toRight(s"PLAN_FAILED: ${plan.code.getOrElse("")} ${plan.detail}")
        .map(uri =>
          PlanSummary(uri, plan.manifestSha256, plan.header, plan.units.size, plan.rejected)
        )
    }
}
