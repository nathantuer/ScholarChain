package scholarchain.storage.cli

import java.util.concurrent.atomic.AtomicLong

import scholarchain.core.ids.RunIds
import scholarchain.storage.embedding.*
import scholarchain.storage.ports.{AttrValue, KeyValueTable, ObjectStore, VectorStore}
import scholarchain.storage.repo.*
import scholarchain.storage.retry.Retrier

/**
 * The stores of one embedding command. `live` is true for AWS adapters (a profile is then required)
 * and false for storage's in-memory fakes or rag's local file store (rag's dry run, O9: storage has
 * no dry run of its own).
 */
final case class EmbeddingStores(
    objects: ObjectStore,
    vectors: VectorStore,
    registryTable: KeyValueTable,
    ledgerTable: KeyValueTable,
    retrier: Retrier,
    dynamoDbRetrier: Retrier,
    embedRetrier: Retrier,
    storeRoot: String,
    vectorStore: StoreInstance,
    itemThresholdBytes: Long,
    codeVersion: String,
    now: () => String,
    live: Boolean
) {

  /** DynamoDB requests sent through these stores (registry and ledger tables), retries included. */
  val dynamoDbRequests: AtomicLong = new AtomicLong(0L)
  private val countedRegistry = new CountingKeyValueTable(registryTable, dynamoDbRequests)
  private val countedLedger = new CountingKeyValueTable(ledgerTable, dynamoDbRequests)

  def registry: ArtifactRegistry =
    new ArtifactRegistry(KeyValueOps(countedRegistry, dynamoDbRetrier), now)
  def ledger: RunLedger =
    new RunLedger(KeyValueOps(countedLedger, dynamoDbRetrier), itemThresholdBytes)
  def bindings: IndexBindings = new IndexBindings(KeyValueOps(countedRegistry, dynamoDbRetrier))
}

/** A refusal with its exit code (2, as `StorageLoadMain`) and message. */
final case class CommandRefusal(exitCode: Int, message: String)

/**
 * Library entry points that rag's `RagCorpusMain` calls (STORAGE.md section 16.10; R-D8-2 MINOR-3):
 * `plan` (rag `build-corpus`, writing the manifest) and `ingest` (rag `ingest --manifest <uri>
 * [--verify] --confirm-run <graph run> --profile <p>`). The refusals live here: against live
 * stores, a call requires `profile` and a `confirmRun` equal to the graph run (the request's for
 * `plan`, the manifest header's for `ingest`), and an `offline-test` descriptor is refused
 * (`OFFLINE_EMBEDDER_REFUSED`). Against non-live stores no profile is needed and the offline
 * embedder is allowed. No command creates, resizes or deletes an index or bucket. `queues` selects
 * the batch queue of `ingest` (default the manifest queue; `aws.SqsWorkQueue.factory` for SQS,
 * section 16.4).
 */
object EmbeddingCommands {

  private def refuse(m: String) = Left(CommandRefusal(2, s"REFUSED: $m"))

  private def liveChecks(
      stores: EmbeddingStores,
      profile: Option[String],
      confirmRun: Option[String],
      graphRunId: String,
      d: EmbeddingModelDescriptor
  ): Either[CommandRefusal, Unit] =
    if (!stores.live) Right(())
    else if (profile.forall(_.isBlank)) refuse("writing to AWS requires --profile")
    else if (confirmRun.isEmpty) refuse("writing to AWS requires --confirm-run <graph run>")
    else if (confirmRun.exists(r => !RunIds.isValid(r)))
      refuse(s"--confirm-run '${confirmRun.get}' is not a run1: graph run ID")
    else if (!confirmRun.contains(graphRunId))
      refuse(s"CONFIRM_RUN_MISMATCH: the graph run is $graphRunId, not --confirm-run")
    else EmbeddingChecks.refuseOffline(d).left.map(m => CommandRefusal(2, s"REFUSED: $m"))

  def plan(
      request: PlanRequest,
      units: Vector[CorpusUnit],
      stores: EmbeddingStores,
      profile: Option[String] = None,
      confirmRun: Option[String] = None
  ): Either[CommandRefusal, PlanResult] =
    liveChecks(stores, profile, confirmRun, request.graphRunId, request.descriptor).map(_ =>
      new EmbeddingPlanner(stores.objects, stores.bindings, stores.retrier).plan(request, units)
    )

  def ingest(
      manifestUri: String,
      embedder: Embedder,
      stores: EmbeddingStores,
      verify: Boolean,
      attemptRunId: String,
      profile: Option[String] = None,
      confirmRun: Option[String] = None,
      prices: Map[String, UnitPrice] = Map.empty,
      queues: IngestQueueFactory = IngestQueueFactory.manifest
  ): Either[CommandRefusal, IngestResult] =
    // The live checks read the header only; the runner reads each part once (R-P8 MAJOR-2).
    ManifestReading
      .readUri(stores.objects, stores.retrier, manifestUri)
      .left
      .map(e => CommandRefusal(1, s"FAILED: ${e.code} ${e.message}"))
      .flatMap(m =>
        liveChecks(stores, profile, confirmRun, m.header.graphRunId, embedder.descriptor).map { _ =>
          new EmbeddingIngestRunner(
            stores.objects,
            stores.vectors,
            stores.registry,
            stores.ledger,
            stores.bindings,
            stores.retrier,
            stores.embedRetrier,
            stores.now,
            IngestConfig(
              stores.storeRoot,
              stores.vectorStore,
              stores.codeVersion,
              prices = prices,
              dynamoDbRequests = Some(() => stores.dynamoDbRequests.get())
            ),
            queues
          ).ingestManifest(m, attemptRunId, embedder, verify, allowOffline = !stores.live)
        }
      )

  /** Read-only: header and part hashes (streamed, one part at a time), bounds and counts. */
  def verifyManifest(
      objects: ObjectStore,
      retrier: Retrier,
      manifestUri: String
  ): Either[String, Vector[String]] =
    ManifestReading
      .readUri(objects, retrier, manifestUri)
      .flatMap(m => ManifestReading.foreachUnit(objects, retrier, m)(_ => ()).map(_ => m)) match {
      case Left(e) => Left(s"${e.code} ${e.message}")
      case Right(m) =>
        val h = m.header
        Right(
          Vector(
            s"manifest: ${m.uri} sha256=${m.sha256}",
            s"graphRun=${h.graphRunId} corpusRun=${h.corpusRunId} ingestRun=${h.ingestRunId}",
            s"embeddingModel=${h.descriptor.version}",
            s"units=${h.unitCount} parts=${h.parts.size} planRejected=${h.planRejected} duplicateSkipped=${h.duplicateSkipped} sourceOmitted=${h.sourceOmitted}",
            s"bounds: maxUnitsPerRun=${h.bounds.maxUnitsPerRun} putBatchSize=${h.bounds.putBatchSize} embedBatchSize=${h.bounds.embedBatchSize} maxReceives=${h.bounds.maxReceives}"
          ) ++ h.indexes.map(i => s"index ${i.name}: ${i.units}") ++ Vector("hashes: OK")
        )
    }

  /**
   * Read-only: the ingest-run registration, its attempts with ledger states and counters, bindings.
   */
  def status(
      registry: ArtifactRegistry,
      ledger: RunLedger,
      bindings: IndexBindings,
      vectorStore: StoreInstance,
      graphRunId: String,
      ingestRunId: String,
      indexes: Vector[String]
  ): Either[String, Vector[String]] =
    for {
      label <- RunIds.snapshotLabel(ingestRunId)
      iStore = StoreInstance(vectorStore.target, s"${vectorStore.instance}#ingest=$label")
      reg <- registry.registryRun(iStore, graphRunId).left.map(e => s"${e.code} ${e.message}")
      attempts <- reg.fold[Either[String, Vector[String]]](Right(Vector())) { r =>
        r.loadRunIds.foldLeft[Either[String, Vector[String]]](Right(Vector())) { (acc, a) =>
          acc.flatMap(v =>
            ledger.header(a).left.map(e => s"${e.code} ${e.message}").map { h =>
              val state =
                h.flatMap(_.get("state")).collect { case AttrValue.S(s) => s }.getOrElse("absent")
              val counters = h
                .flatMap(_.get("counters"))
                .collect { case AttrValue.M(m) => m }
                .getOrElse(Map.empty)
                .toVector
                .sortBy(_._1)
                .collect { case (k, AttrValue.N(n)) => s"$k=$n" }
                .mkString(" ")
              v :+ s"attempt $a: $state $counters".trim
            }
          )
        }
      }
      bs <- indexes.foldLeft[Either[String, Vector[String]]](Right(Vector())) { (acc, n) =>
        acc.flatMap(v =>
          bindings.get(vectorStore, n).left.map(e => s"${e.code} ${e.message}").map(b => v :+ s"binding $n: ${b.fold("absent")(x => s"${x.graphRunId} ${x.embeddingModel} ingestRuns=${x.ingestRunIds.size} v${x.version}")}")
        )
      }
    } yield (s"ingest RUN#$graphRunId: ${reg.fold("absent")(r =>
        s"${r.state} attempts=${r.loadRunIds.size}"
      )}" +: attempts) ++ bs
}
