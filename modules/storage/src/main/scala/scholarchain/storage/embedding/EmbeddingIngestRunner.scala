package scholarchain.storage.embedding

import scala.collection.mutable
import scala.util.boundary
import scala.util.boundary.break

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{
  LoadTarget,
  Provenance,
  RunInput,
  RunManifest,
  SnapshotRef,
  SourceType
}
import scholarchain.storage.layout.StorageLayout
import scholarchain.storage.load.IssueCodes
import scholarchain.storage.ports.*
import scholarchain.storage.repo.*
import scholarchain.storage.retry.{ErrorClass, Retrier}
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.*

/** A configured unit price (section 16.5, `scholarchain.store.cost.*`). */
final case class UnitPrice(value: BigDecimal, status: String, source: String)

object UnitPrice {
  val Verified = "VERIFIED"
  val Assumption = "ASSUMPTION"
}

/**
 * Settings of the runner. `vectorStore` is `S3_VECTORS#<vector bucket>`. `dynamoDbRequests` reads a
 * counter of DynamoDB requests actually sent (`CountingKeyValueTable`); without it the cost line is
 * `NOT_COUNTED`.
 */
final case class IngestConfig(
    storeRoot: String,
    vectorStore: StoreInstance,
    codeVersion: String,
    maxConsecutiveFailedBatches: Int = 3,
    prices: Map[String, UnitPrice] = Map.empty,
    dynamoDbRequests: Option[() => Long] = None
)

/** The result of one attempt: outcome, stop code, outcomes, counters, report and cost section. */
final case class IngestResult(
    succeeded: Boolean,
    code: Option[String],
    detail: String,
    attemptRunId: String,
    outcomes: Vector[UnitOutcome],
    counters: Map[String, Long],
    report: Option[ujson.Obj],
    reportUri: Option[String]
) {
  def counter(k: String): Long = counters.getOrElse(k, 0L)
}

/**
 * The runner (STORAGE.md section 16.5). Per attempt, in order: read and check the manifest header
 * (`INVALID_MANIFEST`) → the embedder's descriptor equals the header's (`EMBEDDER_MISMATCH`) and is
 * not `offline-test` unless `allowOffline` (tests) → `describeIndex` each index against its spec
 * (`INDEX_NOT_FOUND`, `INDEX_SPEC_MISMATCH`) → index binding (`INDEX_MODEL_MISMATCH`,
 * `INDEX_HOLDS_OTHER_RUN`) → earlier attempts (fail closed) → ledger header (`manifestSha256` of
 * the header) → register the ingest run (m11) → claim each index occupant → append the attempt to
 * the ingest registration's `loadRunIds` → append the ingest run to each binding → batches → final
 * occupant transitions, ledger header (fail closed) and reports.
 *
 * Units are read part by part when their batch is leased (at most one part resident; each part
 * verified when loaded, `HASH_MISMATCH` stops the attempt before that part's batches).
 *
 * Per batch (m6): `getVectors` without data first (equal `textHash` and `embeddingModel`:
 * `SKIPPED_UNCHANGED`; other `textHash`: `KEY_TEXT_CONFLICT`; other model: `STALE_MODEL`), then
 * documents (`putIfAbsent`; other bytes `SUMMARY_DOC_CONFLICT`; a chunk's parent from its carrier,
 * else checked by `head`), then embedding (`DOCUMENT`) in sub-batches of `min(embedBatchSize,
 * maxBatchSize)` with the section 16.1 checks, the occupant re-check (`OCCUPANT_LOST`), and
 * `PutVectors`. A fatal error (a `FATAL` embedding error; authorization, missing resource or quota
 * from a store) stops the attempt with `FAIL_FAST` and releases the batch without a dead letter.
 * `verify` is read-only: no ledger, registry, document, embedding or put; every unit must be
 * `SKIPPED_UNCHANGED`, and every batch is checked (no fail-fast).
 */
final class EmbeddingIngestRunner(
    objects: ObjectStore,
    vectors: VectorStore,
    registry: ArtifactRegistry,
    ledger: RunLedger,
    bindings: IndexBindings,
    retrier: Retrier,
    embedRetrier: Retrier,
    now: () => String,
    config: IngestConfig,
    queues: IngestQueueFactory = IngestQueueFactory.manifest
) {

  import EmbeddingIngestRunner.*

  /** The store instance of an ingest run's registration (section 16.5). */
  def ingestStore(ingestRunId: String): Either[String, StoreInstance] =
    RunIds
      .snapshotLabel(ingestRunId)
      .map(l => StoreInstance(LoadTarget.S3Vectors, s"${config.vectorStore.instance}#ingest=$l"))

  /** Reads the manifest header at `manifestUri`, then [[ingestManifest]]. */
  def ingest(
      manifestUri: String,
      attemptRunId: String,
      embedder: Embedder,
      verify: Boolean = false,
      allowOffline: Boolean = false
  ): IngestResult =
    ManifestReading.readUri(objects, retrier, manifestUri) match {
      case Left(e) =>
        val c = new Counters
        IngestResult(
          false,
          Some(IssueCodes.code(e)),
          IssueCodes.message(e),
          attemptRunId,
          Vector(),
          c.snapshot,
          None,
          None
        )
      case Right(m) => ingestManifest(m, attemptRunId, embedder, verify, allowOffline)
    }

  /** One attempt over a manifest whose header is already read (the header is not read again). */
  def ingestManifest(
      m: ReadManifest,
      attemptRunId: String,
      embedder: Embedder,
      verify: Boolean = false,
      allowOffline: Boolean = false
  ): IngestResult = {
    val c = new Counters
    val outcomes = mutable.LinkedHashMap.empty[Int, UnitOutcome]
    val claimed = mutable.LinkedHashSet.empty[String]
    val reached = mutable.Set.empty[Int]
    val confirmedParents = mutable.Set.empty[String]
    val cost = new CostBook
    val startedAt = now()
    val dynamo0 = config.dynamoDbRequests.map(_())
    var ledgerStarted = false
    var queueOpt: Option[IngestQueue] = None
    var providerCode: Option[String] = None
    val h = m.header
    c.set("unitsPlanned", h.unitCount.toLong)

    val result: Either[Stop, Unit] = boundary {
      def ok[A](e: Either[Stop, A]): A = e.fold(s => break(Left(s)), identity)
      def store[A](e: Either[StoreError, A]): Either[Stop, A] =
        e.left.map(x => Stop(IssueCodes.code(x), IssueCodes.message(x)))
      def refusal[A](e: Either[Either[StoreError, Refusal], A]): Either[Stop, A] =
        e.left.map {
          case Left(x) => Stop(IssueCodes.code(x), IssueCodes.message(x))
          case Right(r) => Stop(r.code, r.detail)
        }
      if (!RunIds.isValid(attemptRunId)) break(Left(Stop("INVALID_RUN_ID", "attempt run ID")))
      if (embedder.descriptor != h.descriptor)
        break(
          Left(
            Stop(
              "EMBEDDER_MISMATCH",
              s"embedder ${embedder.descriptor.version} != manifest ${h.descriptor.version}"
            )
          )
        )
      if (!allowOffline)
        EmbeddingChecks
          .refuseOffline(embedder.descriptor)
          .left
          .foreach(m => break(Left(Stop("OFFLINE_EMBEDDER_REFUSED", m))))
      ManifestWorkQueue.specs(h).left.foreach(d => break(Left(Stop("INVALID_MANIFEST", d))))
      val schemas =
        ok(IndexSchemas.all(h.descriptor.dimension).left.map(Stop("INVALID_DESCRIPTOR", _)))
      val indexNames = h.indexes.map(_.name)
      val schemaOf = indexNames.map(n => n -> schemas.find(_.name == n)).toMap
      indexNames.foreach { n =>
        val schema = ok(schemaOf(n).toRight(Stop("UNKNOWN_INDEX", n)))
        c.inc("describeCalls")
        retrier(vectors.describeIndex(n)) match {
          case Left(e) if e.code == "INDEX_NOT_FOUND" => break(Left(Stop("INDEX_NOT_FOUND", n)))
          case Left(e) =>
            break(Left(Stop(IssueCodes.code(e), IssueCodes.message(e, s"describeIndex $n: "))))
          case Right(live) =>
            IndexSchemas.differences(schema.spec, live) match {
              case Vector() => ()
              case ds => break(Left(Stop("INDEX_SPEC_MISMATCH", s"$n: ${ds.mkString("; ")}")))
            }
        }
      }
      // Binding check before any write (read only).
      indexNames.foreach { n =>
        ok(store(bindings.get(config.vectorStore, n))).foreach { b =>
          if (b.graphRunId != h.graphRunId)
            break(Left(Stop("INDEX_HOLDS_OTHER_RUN", s"$n is bound to ${b.graphRunId}")))
          if (
            b.embeddingModel != h.descriptor.version || b.dimension != h.descriptor.dimension || b.metric != h.descriptor.metric
          )
            break(Left(Stop("INDEX_MODEL_MISMATCH", s"$n is bound to ${b.embeddingModel}")))
        }
      }
      val iStore = ok(ingestStore(h.ingestRunId).left.map(Stop("INVALID_RUN_ID", _)))
      // Earlier attempts, fail closed (review R-P8 MINOR-2): any read error stops before writes.
      val earlier = ok(
        history(iStore, h, m.sha256, attemptRunId).left.map(e =>
          Stop("HISTORY_READ_FAILED", s"${IssueCodes.code(e)}: ${IssueCodes.message(e)}")
        )
      )
      val queue = ok(
        store(queues.open(new ManifestParts(objects, retrier, m), earlier, verify))
      )
      queueOpt = Some(queue)
      c.set(
        "earlierRejected",
        if (verify) 0L else queue.resumed.map(b => earlier.get(b.number).fold(0L)(_.rejected)).sum
      )
      if (!verify) {
        ok(
          store(
            ledger.start(
              attemptManifest(m, attemptRunId, startedAt),
              h.graphRunId,
              m.uri,
              m.sha256
            )
          )
        )
        ledgerStarted = true
        val reg = RunRegistration(
          h.graphRunId,
          m.uri,
          m.sha256,
          h.parts.size.toLong,
          h.unitCount.toLong,
          "embedding-ingest-v1"
        )
        ok(store(registry.registerRun(iStore, reg))) match {
          case Tracked(IdempotentOutcome.Conflict(r, _), _) =>
            break(Left(Stop("REGISTRY_CONFLICT", r)))
          case _ => ()
        }
        indexNames.sorted.foreach { n =>
          ok(
            refusal(
              registry.claim(config.vectorStore, OccupantSlot.Index(n), h.graphRunId, attemptRunId)
            )
          )
          claimed += n
        }
        ok(refusal(registry.appendLoadRun(iStore, h.graphRunId, attemptRunId)))
        indexNames.foreach { n =>
          ok(refusal(bindings.bind(config.vectorStore, n, h.graphRunId, h.descriptor)))
          ok(refusal(bindings.appendIngestRun(config.vectorStore, n, h.ingestRunId)))
        }
      }
      c.set("batchesResumed", queue.resumed.size.toLong)
      c.set("unitsResumed", queue.resumed.map(_.size.toLong).sum)
      c.set("batchesDeadLetteredEarlier", queue.deadLettered.size.toLong)
      c.set("unitsDeadLetteredEarlier", queue.deadLettered.map(_.size.toLong).sum)
      var consecutiveFailed = 0
      var leases = ok(store(queue.lease(1)))
      while (leases.nonEmpty) {
        val lease = leases.head
        val b = lease.batch
        reached += b.number
        if (!verify) {
          ok(
            store(
              ledger.recordBatchStep(
                attemptRunId,
                h.graphRunId,
                LoadTarget.S3Vectors,
                b.number,
                Map(
                  "index" -> AttrValue.S(b.index),
                  "firstUnit" -> ItemCodec.num(b.units.head.unitIndex.toLong),
                  "lastUnit" -> ItemCodec.num(b.units.last.unitIndex.toLong),
                  "receiveCount" -> ItemCodec.num(lease.receiveCount.toLong)
                )
              )
            )
          )
          ok(advance(attemptRunId, b.number, StepState.Pending, StepState.Running, Map()))
        }
        val t0 = System.nanoTime()
        val run = runBatch(b, h, embedder, attemptRunId, verify, c, cost, confirmedParents)
        c.add(s"batchMillis", (System.nanoTime() - t0) / 1000000L)
        run.outcomes.foreach(o => outcomes(o.unitIndex) = o)
        val failedUnits = run.outcomes.filter(_.status == UnitStatus.Failed)
        val counts = Map(
          "completed" -> run.outcomes.count(_.status == UnitStatus.Completed).toLong,
          "skippedUnchanged" -> run.outcomes.count(_.status == UnitStatus.SkippedUnchanged).toLong,
          "rejected" -> run.outcomes.count(_.status == UnitStatus.Rejected).toLong,
          "failed" -> failedUnits.size.toLong
        )
        val stepAttrs = counts.map((k, v) => k -> ItemCodec.num(v)) ++ Map(
          "retries" -> ItemCodec.num(run.retries.toLong)
        )
        run.fatal match {
          case Some(fatal) =>
            // FAIL_FAST before any dead letter; the batch stays receivable (MAJOR-1).
            providerCode = Some(fatal)
            val err = fatal
            ok(store(queue.release(lease, err)))
            if (!verify)
              ok(
                advance(
                  attemptRunId,
                  b.number,
                  StepState.Running,
                  StepState.Failed,
                  stepAttrs ++ Map(
                    "lastError" -> AttrValue.S(err),
                    "fatal" -> AttrValue.Bool(true),
                    "deadLettered" -> AttrValue.Bool(false)
                  )
                )
              )
            break(
              Left(
                run.stop
                  .getOrElse(Stop("FAIL_FAST", fatal))
                  .copy(detail =
                    s"$fatal on batch ${b.number}; the batch stays receivable for a later attempt"
                  )
              )
            )
          case None => ()
        }
        if (failedUnits.isEmpty && run.stop.isEmpty) {
          consecutiveFailed = 0
          ok(store(queue.ack(lease, run.outcomes)))
          if (!verify)
            ok(advance(attemptRunId, b.number, StepState.Running, StepState.Succeeded, stepAttrs))
        } else {
          consecutiveFailed += 1
          val err = run.stop
            .map(_.code)
            .orElse(failedUnits.flatMap(_.reason).headOption)
            .getOrElse("FAILED")
          val lr = ok(store(queue.fail(lease, err, run.retryable)))
          if (!verify && lr == LeaseResult.DeadLettered)
            failedUnits.foreach(o =>
              outcomes(o.unitIndex) = o.copy(status = UnitStatus.DeadLettered)
            )
          if (!verify)
            ok(
              advance(
                attemptRunId,
                b.number,
                StepState.Running,
                StepState.Failed,
                stepAttrs ++ Map(
                  "lastError" -> AttrValue.S(err),
                  "deadLettered" -> AttrValue.Bool(lr == LeaseResult.DeadLettered)
                )
              )
            )
          run.stop.foreach(s => break(Left(s)))
          // Verify reports every missing unit: no fail-fast in verify mode (NIT-8).
          if (!verify && consecutiveFailed >= config.maxConsecutiveFailedBatches)
            break(Left(Stop("FAIL_FAST", s"$consecutiveFailed consecutive failed batches")))
        }
        leases = ok(store(queue.lease(1)))
      }
      Right(())
    }
    // Stop queue background work (SQS heartbeats) and add its counters (section 16.4).
    queueOpt.foreach { q =>
      q.close()
      q.counters.foreach((k, v) => c.set(s"queue.$k", v))
    }
    // Batches never reached in this attempt (after a stop), reported by range, not per unit.
    val unreached = queueOpt.fold(Vector.empty[BatchSpec]) { q =>
      val skipped = (q.resumed ++ q.deadLettered).map(_.number).toSet
      q.specs.filter(b => !reached.contains(b.number) && !skipped.contains(b.number))
    }
    val deadEarlier = queueOpt.fold(Vector.empty[BatchSpec])(_.deadLettered)
    val all = outcomes.values.toVector.sortBy(_.unitIndex)
    UnitStatus.values.foreach(s => c.set(statusCounter(s), all.count(_.status == s).toLong))
    c.add("deadLettered", deadEarlier.map(_.size.toLong).sum)
    c.add("pending", unreached.map(_.size.toLong).sum)
    val everyUnitDone = queueOpt.isDefined &&
      c.get("completed") + c.get("skippedUnchanged") + c.get("unitsResumed") == h.unitCount.toLong
    val earlierRejected = c.get("earlierRejected")
    val provisional =
      result.isRight && everyUnitDone && c.get("rejected") == 0L && earlierRejected == 0L
    var stop = result.left.toOption.orElse(
      Option.when(!provisional)(
        if (c.get("deadLettered") > 0)
          Stop("DEAD_LETTERED", s"${c.get("deadLettered")} unit(s) dead-lettered")
        else if (c.get("rejected") > 0 || earlierRejected > 0)
          Stop(
            "UNITS_REJECTED",
            s"${c.get("rejected") + earlierRejected} unit(s) rejected ($earlierRejected in earlier attempts)"
          )
        else Stop("UNITS_NOT_COMPLETED", "not every unit is completed or unchanged")
      )
    )
    var succeeded = provisional
    // DynamoDB requests measured before the ledger finish, so the ledger header and the result
    // carry the same counter (STORAGE.md §16.0 item 28); the finish itself is measured below and
    // reported only in `costAndObjects.dynamodbFinishRequests`.
    def dynamoNow(): Option[Long] = (dynamo0, config.dynamoDbRequests) match {
      case (Some(d0), Some(f)) => Some(f() - d0)
      case _ => None
    }
    // Final occupant transitions and ledger header (never in verify), fail closed (MINOR-2).
    if (!verify && ledgerStarted) {
      val version = ledger.header(attemptRunId) match {
        case Right(Some(i)) => ItemRead.n(i, Attr.Version).toOption
        case _ => None
      }
      if (version.isEmpty) {
        succeeded = false
        if (stop.isEmpty) stop = Some(Stop("LEDGER_READ_FAILED", "the attempt's ledger header"))
      }
      claimed.foreach { n =>
        val slot = OccupantSlot.Index(n)
        val t =
          if (succeeded) registry.markLoaded(config.vectorStore, slot, attemptRunId)
          else registry.markFailed(config.vectorStore, slot, attemptRunId)
        t.left.foreach { _ =>
          c.inc("occupantTransitionsFailed")
          if (succeeded) {
            succeeded = false
            stop = Some(Stop("OCCUPANT_TRANSITION_FAILED", s"$n was not marked LOADED"))
          }
        }
      }
      dynamoNow().foreach(n => c.set("dynamodbRequests", n))
      version.foreach { v =>
        ledger.finishRun(
          attemptRunId,
          if (succeeded) RunState.Succeeded else RunState.Failed,
          v,
          now(),
          c.snapshot
        ) match {
          case Right(_) => ()
          case Left(e) =>
            c.inc("ledgerFinishFailed")
            if (succeeded) {
              succeeded = false
              stop = Some(Stop("LEDGER_FINISH_FAILED", IssueCodes.code(e)))
            }
        }
      }
    }
    // In verify mode (no ledger) the counter is set here; otherwise the requests after the counter
    // was set (the ledger finish) go to the cost section only.
    if (verify || !ledgerStarted) dynamoNow().foreach(n => c.set("dynamodbRequests", n))
    dynamoNow().foreach(n => cost.dynamoFinish(n - c.get("dynamodbRequests")))
    val report =
      buildReport(
        m,
        attemptRunId,
        verify,
        succeeded,
        stop,
        c,
        cost,
        embedder.descriptor,
        all,
        unreached,
        deadEarlier,
        providerCode
      )
    val reportUri =
      if (verify) None
      else writeReports(m, attemptRunId, report, all, startedAt).toOption
    IngestResult(
      succeeded,
      stop.map(_.code),
      stop.fold("")(_.detail),
      attemptRunId,
      all,
      c.snapshot,
      Some(report),
      reportUri
    )
  }

  private def advance(
      attempt: String,
      n: Int,
      from: StepState,
      to: StepState,
      extra: Map[String, AttrValue]
  ): Either[Stop, Unit] =
    ledger.step(attempt, StepRef.Batch(LoadTarget.S3Vectors, n)) match {
      case Left(e) => Left(Stop(IssueCodes.code(e), IssueCodes.message(e)))
      case Right(None) => Left(Stop("STEP_MISSING", s"batch $n"))
      case Right(Some(s)) =>
        ledger
          .advanceStep(attempt, StepRef.Batch(LoadTarget.S3Vectors, n), from, to, s.version, extra)
          .left
          .map(e => Stop(IssueCodes.code(e), IssueCodes.message(e)))
          .map(_ => ())
    }

  /**
   * Earlier attempts of the ingest run with the same `manifestSha256`: per-batch history, with the
   * units rejected in a batch's succeeding step. Any read error or malformed step is a `Left`.
   */
  private def history(
      iStore: StoreInstance,
      h: ManifestHeader,
      sha: String,
      attempt: String
  ): Either[StoreError, Map[Int, BatchHistory]] =
    registry.registryRun(iStore, h.graphRunId).flatMap { r =>
      val others = r.fold(Vector.empty[String])(_.loadRunIds).filterNot(_ == attempt)
      others.foldLeft[Either[StoreError, Map[Int, BatchHistory]]](Right(Map.empty)) { (acc, lr) =>
        acc.flatMap { found =>
          ledger.header(lr).flatMap {
            case Some(hd) if hd.get("manifestSha256").contains(AttrValue.S(sha)) =>
              ledger.steps(lr, LoadTarget.S3Vectors, h.unitCount + 10).flatMap { steps =>
                steps
                  .filter(_.sk.contains("#BATCH#"))
                  .foldLeft[Either[StoreError, Map[Int, BatchHistory]]](Right(found)) { (facc, s) =>
                    facc.flatMap { f =>
                      batchNumber(s.sk)
                        .toRight(StoreError.validation("CORRUPT_STEP_KEY", s.sk.take(80)))
                        .flatMap { n =>
                          val prev = f.getOrElse(n, BatchHistory(0, false))
                          val dead = s.item.get("deadLettered").contains(AttrValue.Bool(true))
                          val fatal = s.item.get("fatal").contains(AttrValue.Bool(true))
                          (s.state match {
                            case StepState.Succeeded =>
                              ItemRead
                                .n(s.item, "rejected")
                                .map(rj => prev.copy(succeeded = true, rejected = rj))
                            case StepState.Failed if fatal => Right(prev)
                            case StepState.Failed =>
                              Right(
                                prev.copy(
                                  failedAttempts = prev.failedAttempts + 1,
                                  deadLettered = prev.deadLettered || dead
                                )
                              )
                            case _ => Right(prev)
                          }).map(f.updated(n, _))
                        }
                    }
                  }
              }
            case _ => Right(found)
          }
        }
      }
    }

  private final case class BatchRun(
      outcomes: Vector[UnitOutcome],
      retries: Int,
      retryable: Boolean,
      stop: Option[Stop],
      fatal: Option[String]
  )

  private def runBatch(
      b: UnitBatch,
      h: ManifestHeader,
      embedder: Embedder,
      attempt: String,
      verify: Boolean,
      c: Counters,
      cost: CostBook,
      confirmedParents: mutable.Set[String]
  ): BatchRun = {
    val d = h.descriptor
    val out = mutable.LinkedHashMap.empty[Int, (UnitStatus, Option[String])]
    var retries = 0
    // A batch is retryable only if every failure in it is retryable (MINOR-1).
    var retryable = true
    var stop: Option[Stop] = None
    var fatal: Option[String] = None
    def set(u: ManifestUnit, s: UnitStatus, r: Option[String] = None) = out(u.unitIndex) = s -> r
    def failure(e: StoreError, context: String): String = {
      retryable = retryable && e.errorClass.retryable
      if (FatalClasses.contains(e.errorClass)) {
        val reason = s"$StoreFatalPrefix${EmbedError.safeCode(e.code)}"
        fatal = Some(reason)
        stop = Some(Stop("FAIL_FAST", s"$context${e.errorClass.wire}"))
        reason
      } else {
        if (e.errorClass == ErrorClass.Validation)
          stop = Some(Stop("FAIL_FAST", IssueCodes.message(e, context)))
        if (e.errorClass.retryable) "RETRIES_EXHAUSTED" else IssueCodes.code(e)
      }
    }
    boundary {
      // 1. getVectors (metadata only, NIT-6).
      val found = mutable.Map.empty[String, VectorRecord]
      b.units.map(_.vectorKey).grouped(h.bounds.getBatchSize).foreach { keys =>
        c.inc("getCalls")
        val (r, earlier) = retrier.tracked(vectors.getVectorMetadata(b.index, keys))
        retries += earlier.size
        r match {
          case Right(vs) => vs.foreach(v => found(v.key) = v)
          case Left(e) =>
            val reason = failure(e, "GetVectors: ")
            b.units.foreach(u => set(u, UnitStatus.Failed, Some(reason)))
            break(())
        }
      }
      val todo = b.units.filter { u =>
        found.get(u.vectorKey) match {
          case None => true
          case Some(v) =>
            val hash = v.metadata.get("textHash")
            val model = v.metadata.get("embeddingModel")
            if (
              hash.contains(MetadataValue.Str(u.textHash)) && model.contains(
                MetadataValue.Str(d.version)
              )
            )
              set(u, UnitStatus.SkippedUnchanged)
            else if (!hash.contains(MetadataValue.Str(u.textHash)))
              set(u, UnitStatus.Rejected, Some("KEY_TEXT_CONFLICT"))
            else set(u, UnitStatus.Rejected, Some("STALE_MODEL"))
            false
        }
      }
      if (verify) {
        todo.foreach(u => set(u, UnitStatus.Failed, Some("NOT_INGESTED")))
        retryable = false
        break(())
      }
      // 2. Documents (parent first), put-if-absent; a parent without content is checked.
      def put(u: ManifestUnit, doc: PlannedDocument): Boolean = {
        val bytes = doc.content.getBytes("UTF-8")
        val kind =
          if (doc.uri.contains("/type=chunk-doc/")) "chunkDocuments" else "summaryDocuments"
        S3Uri.parse(doc.uri) match {
          case Left(_) => set(u, UnitStatus.Rejected, Some("INVALID_OBJECT_KEY")); false
          case Right(loc) =>
            // Every PutObject sent counts (N-NIT-6): created, 412 already present, and retries.
            retrier {
              c.inc(S3PutRequests); objects.putIfAbsent(loc, bytes, doc.sha256, attempt)
            } match {
              case Right(PutOutcome.Created) =>
                c.inc("documentsCreated"); cost.obj(kind, bytes.length.toLong); true
              case Right(PutOutcome.AlreadyPresentSameContent) =>
                c.inc("documentsUnchanged"); true
              case Right(PutOutcome.Conflict(_)) =>
                set(u, UnitStatus.Rejected, Some("SUMMARY_DOC_CONFLICT")); false
              case Left(e) =>
                set(u, UnitStatus.Failed, Some(failure(e, "PutObject: "))); false
            }
        }
      }
      def parentOk(u: ManifestUnit, p: ParentDocument): Boolean =
        if (confirmedParents.contains(p.uri)) true
        else
          p.planned match {
            case Some(doc) =>
              val r = put(u, doc)
              if (r) confirmedParents += p.uri
              r
            case None =>
              S3Uri.parse(p.uri) match {
                case Left(_) => set(u, UnitStatus.Rejected, Some("INVALID_OBJECT_KEY")); false
                case Right(loc) =>
                  c.inc("parentChecks")
                  retrier(objects.head(loc)) match {
                    case Right(Some(hd)) if hd.sha256.contains(p.sha256) =>
                      confirmedParents += p.uri; true
                    case Right(Some(_)) =>
                      set(u, UnitStatus.Rejected, Some("SUMMARY_DOC_CONFLICT")); false
                    case Right(None) =>
                      set(u, UnitStatus.Failed, Some("PARENT_DOCUMENT_MISSING")); false
                    case Left(e) =>
                      set(u, UnitStatus.Failed, Some(failure(e, "HeadObject: "))); false
                  }
              }
          }
      val docsOk = todo.filter { u =>
        u.parentDocument.forall(p => fatal.isEmpty && parentOk(u, p)) &&
        fatal.isEmpty && put(u, u.document)
      }
      if (stop.isDefined) break(())
      // 3. Embedding.
      val sub = math.max(1, math.min(h.bounds.embedBatchSize, d.maxBatchSize))
      val records = Vector.newBuilder[(ManifestUnit, VectorRecord)]
      docsOk.grouped(sub).foreach { group =>
        val texts = group.map(_.text.getOrElse(""))
        var calls = 0
        var provider: Option[EmbedError] = None
        val (r, earlier) = embedRetrier.tracked {
          calls += 1
          embedder.embed(texts, EmbedPurpose.Document).left.map { e =>
            provider = Some(e)
            StoreError(
              e.errorClass match {
                case EmbedErrorClass.Transient => ErrorClass.Throttling
                case EmbedErrorClass.Fatal => ErrorClass.Authorization
                case EmbedErrorClass.Invalid => ErrorClass.Validation
              },
              e.code,
              e.message
            )
          }
        }
        c.add("embedCalls", calls.toLong)
        c.add("embedRetries", earlier.size.toLong)
        retries += earlier.size
        r.flatMap(res =>
          EmbeddingChecks
            .check(d, texts, res)
            .left
            .map(f => StoreError.validation(f.code, f.detail))
            .map(_ => res)
        ) match {
          case Right(res) =>
            res.inputTokens match {
              case Some(t) => c.add("inputTokens", t)
              case None => c.inc("inputTokensUnreported")
            }
            c.add("inputChars", res.inputChars)
            group
              .zip(res.vectors)
              .foreach((u, v) => records += u -> VectorRecord(u.vectorKey, v, u.metadata))
          case Left(e) =>
            val code = EmbedError.safeCode(e.code)
            provider.filter(_ => r.isLeft) match {
              case Some(pe) if pe.fatal =>
                // MAJOR-1: stop the attempt before any dead letter; record the provider code.
                fatal = Some(s"$FatalPrefix$code")
                stop = Some(Stop("FAIL_FAST", s"embedding provider error $code (FATAL)"))
                group.foreach(u => set(u, UnitStatus.Failed, fatal))
                break(())
              case _ =>
                val reason =
                  if (e.errorClass.retryable) "RETRIES_EXHAUSTED"
                  else if (CheckCodes.contains(e.code)) e.code
                  else s"EMBEDDING_REJECTED:$code"
                group.foreach(u => set(u, UnitStatus.Failed, Some(reason)))
                retryable = retryable && e.errorClass.retryable
            }
        }
      }
      val recs = records.result()
      if (recs.isEmpty) break(())
      // 4. Occupant re-check, then PutVectors.
      registry.confirmHolder(config.vectorStore, OccupantSlot.Index(b.index), attempt) match {
        case Left(_) =>
          recs.foreach((u, _) => set(u, UnitStatus.Failed, Some("OCCUPANT_LOST")))
          stop = Some(Stop("OCCUPANT_LOST", s"${b.index} is no longer held by $attempt"))
          break(())
        case Right(_) => ()
      }
      val byKey = recs.map((u, v) => v.key -> u).toMap
      VectorBatcher.batches(recs.map(_._2), h.bounds.putBatchSize) match {
        case Left(m) => stop = Some(Stop("INVALID_BATCH_SETTINGS", m))
        case Right(puts) =>
          puts.foreach { batch =>
            if (fatal.isEmpty) {
              val bytes = batch.map(VectorBatcher.payloadBytes).sum
              var calls = 0
              val (r, earlier) = retrier.tracked { calls += 1; vectors.putVectors(b.index, batch) }
              c.add("putCalls", calls.toLong)
              c.add("putRetries", earlier.size.toLong)
              c.add("putRequestBytes", bytes * calls)
              retries += earlier.size
              r match {
                case Right(()) =>
                  c.add("vectorsWritten", batch.size.toLong)
                  cost.vectors(b.index, batch.size.toLong)
                  batch.foreach(v => set(byKey(v.key), UnitStatus.Completed))
                case Left(e) =>
                  val classified = failure(e, "PutVectors: ")
                  val reason =
                    if (FatalClasses.contains(e.errorClass)) classified
                    else if (e.errorClass.retryable) "RETRIES_EXHAUSTED"
                    else "SERVICE_REJECTED"
                  batch.foreach(v => set(byKey(v.key), UnitStatus.Failed, Some(reason)))
              }
            }
          }
      }
    }
    val outcomes = b.units.map { u =>
      val (s, r) = out.getOrElse(u.unitIndex, UnitStatus.Pending -> None)
      UnitOutcome(u.unitIndex, u.vectorKey, u.index, s, r, retries, attempt)
    }
    BatchRun(outcomes, retries, retryable, stop, fatal)
  }

  private def attemptManifest(m: ReadManifest, attempt: String, startedAt: String): RunManifest = {
    val h = m.header
    val ingestLabel = RunIds.snapshotLabel(h.ingestRunId).getOrElse("")
    val ds = StableIds.datasetSnapshot(SourceType.ScholarChain, ingestLabel).getOrElse("")
    RunManifest(
      runId = attempt,
      schemaVersion = 1,
      stage = Stage,
      codeVersion = config.codeVersion,
      startedAt = startedAt,
      inputs = Vector(RunInput(SourceType.ScholarChain, ingestLabel, m.uri)),
      parentRunIds = Vector(h.graphRunId, h.ingestRunId),
      policyVersions = Map("storage-layout" -> StorageLayout.Version, "embedding-manifest" -> "v1"),
      parameters = Map(
        "manifestUri" -> m.uri,
        "manifestSha256" -> m.sha256,
        "embeddingModel" -> h.descriptor.version,
        "corpusRunId" -> h.corpusRunId,
        "ingestRunId" -> h.ingestRunId
      ),
      provenance = Provenance(
        SourceType.ScholarChain,
        RunIds.snapshotLabel(attempt).getOrElse(""),
        Vector(ds),
        attempt,
        1,
        Vector(
          SnapshotRef(SourceType.ScholarChain, RunIds.snapshotLabel(h.graphRunId).getOrElse(""))
        ),
        None
      )
    )
  }

  /** Size of `plan-rejected.jsonl` next to the header (a `HeadObject`), when it can be read. */
  private def planRejectedBytes(m: ReadManifest): Option[Long] =
    if (!m.uri.endsWith("/" + EmbeddingLayout.HeaderFile)) None
    else
      S3Uri
        .parse(m.uri.stripSuffix(EmbeddingLayout.HeaderFile) + EmbeddingLayout.PlanRejectedFile)
        .toOption
        .flatMap(loc => retrier(objects.head(loc)).toOption.flatten)
        .map(_.sizeBytes)

  private def buildReport(
      m: ReadManifest,
      attempt: String,
      verify: Boolean,
      succeeded: Boolean,
      stop: Option[Stop],
      c: Counters,
      cost: CostBook,
      d: EmbeddingModelDescriptor,
      all: Vector[UnitOutcome],
      unreached: Vector[BatchSpec],
      deadEarlier: Vector[BatchSpec],
      providerCode: Option[String]
  ): ujson.Obj = {
    val h = m.header
    // Report objects written by this attempt: load report, unit outcomes, rejected, run manifest.
    if (!verify) {
      cost.obj("reportObjects", 0L, 4L)
      // The four report PUTs are sent after the ledger header is finished and after this report is
      // built: they are not in the `s3PutRequests` counter (which must equal the ledger header),
      // only in `costAndObjects.reportPutRequests`, one request each; a retry of a report PUT
      // cannot appear in the report it carries (STORAGE.md §16.0 item 28).
      cost.reportPuts(4L)
    }
    ujson.Obj(
      "attemptRunId" -> attempt,
      "code" -> stop.fold[ujson.Value](ujson.Null)(s => ujson.Str(s.code)),
      "costAndObjects" -> cost.toJson(
        c,
        h,
        config.prices,
        m.headerBytes,
        planRejectedBytes(m),
        config.dynamoDbRequests.isDefined
      ),
      "counters" -> ujson.Obj.from(
        c.snapshot.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.toDouble))
      ),
      "deadLetteredEarlierBatches" -> ujson.Arr.from(deadEarlier.map(_.toJson)),
      "descriptor" -> EmbeddingModelDescriptor.toJson(d),
      "detail" -> stop.fold("")(_.detail),
      "documentRole" -> "DESCRIPTIVE_CONTEXT",
      "graphRunId" -> h.graphRunId,
      "indexes" -> ujson.Arr.from(
        h.indexes.map(i => ujson.Obj("name" -> i.name, "units" -> i.units))
      ),
      "ingestRunId" -> h.ingestRunId,
      "manifestSha256" -> m.sha256,
      "manifestUri" -> m.uri,
      "mode" -> h.mode,
      "outcome" -> (if (succeeded) "SUCCEEDED" else "FAILED"),
      "fatalError" -> providerCode.fold[ujson.Value](ujson.Null)(ujson.Str(_)),
      "rejectedRecords" -> all.count(o =>
        o.status == UnitStatus.Rejected || o.status == UnitStatus.Failed || o.status == UnitStatus.DeadLettered
      ),
      "unreachedBatches" -> ujson.Arr.from(unreached.map(_.toJson)),
      "verify" -> verify
    )
  }

  private def writeReports(
      m: ReadManifest,
      attempt: String,
      report: ujson.Obj,
      all: Vector[UnitOutcome],
      startedAt: String
  ): Either[String, String] =
    EmbeddingLayout
      .attemptDir(config.storeRoot, m.header.graphRunId, m.header.ingestRunId, attempt)
      .flatMap { dir =>
        def put(name: String, s: String) = {
          val b = s.getBytes("UTF-8")
          S3Uri
            .parse(dir + name)
            .left
            .map(_.message)
            .flatMap(loc =>
              retrier(objects.putIfAbsent(loc, b, IdEncoding.sha256Hex(b), attempt)).left
                .map(_.code)
            )
        }
        val rejected = all.filter(o =>
          o.status == UnitStatus.Rejected || o.status == UnitStatus.Failed || o.status == UnitStatus.DeadLettered
        )
        for {
          _ <- put(
            EmbeddingLayout.UnitOutcomesFile,
            all.map(o => Json.canonicalLine[ujson.Value](o.toJson) + "\n").mkString
          )
          _ <- put(
            StorageLayout.RejectedRecordsFile,
            rejected
              .map(o =>
                Json.canonicalLine[ujson.Value](
                  ujson.Obj(
                    "index" -> o.index,
                    "reason" -> o.reason.getOrElse(o.status.wire),
                    "recordId" -> o.vectorKey,
                    "status" -> o.status.wire
                  )
                ) + "\n"
              )
              .mkString
          )
          _ <- put(
            StorageLayout.RunManifestFile,
            Json.canonical(attemptManifest(m, attempt, startedAt))
          )
          _ <- put(StorageLayout.LoadReportFile, Json.canonical[ujson.Value](report))
        } yield dir + StorageLayout.LoadReportFile
      }
}

object EmbeddingIngestRunner {

  val Stage: String = "embedding-ingest"

  /** The reason prefix of units in a batch stopped by a fatal error (`EMBEDDING_FATAL:<code>`). */
  val FatalPrefix: String = "EMBEDDING_FATAL:"

  /** The reason prefix for a fatal store error (authorization, missing resource, quota). */
  val StoreFatalPrefix: String = "STORE_FATAL:"

  /** Store error classes that stop the attempt and release the batch (no dead letter). */
  val FatalClasses: Set[ErrorClass] =
    Set(ErrorClass.Authorization, ErrorClass.MissingResource, ErrorClass.Quota)

  /** The section 16.1 answer checks, kept as the unit reason. */
  val CheckCodes: Set[String] =
    Set("EMBEDDING_COUNT_MISMATCH", "DIMENSION_MISMATCH", "NON_FINITE_VALUE", "NOT_NORMALIZED")

  private val BatchStepKey = "^STEP#S3_VECTORS#BATCH#([0-9]{1,9})$".r

  /** The batch number of a step key, or `None` when it is malformed (NIT-7). */
  def batchNumber(sk: String): Option[Int] = sk match {
    case BatchStepKey(n) => n.toIntOption
    case _ => None
  }

  private[embedding] final case class Stop(code: String, detail: String)

  def statusCounter(s: UnitStatus): String = s match {
    case UnitStatus.Completed => "completed"
    case UnitStatus.SkippedUnchanged => "skippedUnchanged"
    case UnitStatus.Rejected => "rejected"
    case UnitStatus.Failed => "failed"
    case UnitStatus.DeadLettered => "deadLettered"
    case UnitStatus.Pending => "pending"
  }

  private[embedding] final class Counters {
    private val m = mutable.Map.empty[String, Long]
    def inc(k: String): Unit = add(k, 1L)
    def add(k: String, n: Long): Unit = m(k) = m.getOrElse(k, 0L) + n
    def set(k: String, n: Long): Unit = m(k) = n
    def get(k: String): Long = m.getOrElse(k, 0L)
    def snapshot: Map[String, Long] = m.toMap
  }

  val NotCounted: String = "NOT_COUNTED"

  /**
   * Counter of S3 `PutObject` requests the runner sends before it finishes the ledger header
   * (review R-P8-2 N-NIT-6, repair-06): every document PUT attempt (created, already present with
   * the same content, conflict, and each retry). The same value is in the ledger header and the
   * result. The report-object PUTs come later and are `costAndObjects.reportPutRequests`; the
   * priced `s3PutRequests` cost line (`s3.put-requests.per-thousand`) is the sum of both.
   */
  val S3PutRequests: String = "s3PutRequests"

  /**
   * The `costAndObjects` section (G6, M4): S3 objects written by kind with bytes, vectors per
   * index, embedding, put, get and query calls, DynamoDB requests, and a cost estimate from
   * configured unit prices, each line labelled `VERIFIED`, `ASSUMPTION`, `UNPRICED` or, when the
   * quantity was not measured, `NOT_COUNTED` (never a zero standing in for an unknown).
   */
  private[embedding] final class CostBook {
    private val objects = mutable.Map.empty[String, (Long, Long)]
    private val perIndex = mutable.Map.empty[String, Long]
    private var reportPutRequests = 0L
    private var dynamoFinishRequests = 0L
    def reportPuts(n: Long): Unit = reportPutRequests += n
    def dynamoFinish(n: Long): Unit = dynamoFinishRequests += n
    def obj(kind: String, bytes: Long, n: Long = 1L): Unit = {
      val (c, b) = objects.getOrElse(kind, (0L, 0L))
      objects(kind) = (c + n, b + bytes)
    }
    def vectors(index: String, n: Long): Unit = perIndex(index) = perIndex.getOrElse(index, 0L) + n

    def toJson(
        c: Counters,
        h: ManifestHeader,
        prices: Map[String, UnitPrice],
        headerBytes: Long,
        planRejectedBytes: Option[Long],
        dynamoCounted: Boolean
    ): ujson.Obj = {
      val GiB = BigDecimal(1024L * 1024L * 1024L)
      val lines: Vector[(String, String, Option[BigDecimal])] = Vector(
        (
          "embeddingInputTokens",
          "embedding.input-tokens.per-million",
          Some(BigDecimal(c.get("inputTokens")) / BigDecimal(1000000))
        ),
        (
          "s3PutRequests",
          "s3.put-requests.per-thousand",
          Some(BigDecimal(c.get(S3PutRequests) + reportPutRequests) / BigDecimal(1000))
        ),
        (
          "s3VectorsPutBytes",
          "s3vectors.put.per-gib",
          Some(BigDecimal(c.get("putRequestBytes")) / GiB)
        ),
        (
          "s3VectorsGetCalls",
          "s3vectors.get-requests.per-thousand",
          Some(BigDecimal(c.get("getCalls")) / BigDecimal(1000))
        ),
        (
          "dynamodbRequests",
          "dynamodb.requests.per-million",
          Option.when(dynamoCounted)(
            BigDecimal(c.get("dynamodbRequests") + dynamoFinishRequests) / BigDecimal(1000000)
          )
        )
      )
      val priced = lines.map { (name, key, qty) =>
        (qty, prices.get(key)) match {
          case (None, _) =>
            ujson.Obj("line" -> name, "priceKey" -> key, "status" -> NotCounted) -> None
          case (Some(q), Some(p)) =>
            ujson.Obj(
              "line" -> name,
              "priceKey" -> key,
              "quantity" -> q.toDouble,
              "unitPrice" -> p.value.toDouble,
              "status" -> p.status,
              "source" -> p.source,
              "cost" -> (q * p.value).toDouble
            ) -> Some(q * p.value)
          case (Some(q), None) =>
            ujson.Obj(
              "line" -> name,
              "priceKey" -> key,
              "quantity" -> q.toDouble,
              "status" -> "UNPRICED"
            ) -> None
        }
      }
      def entry(count: Long, bytes: Option[Long]): ujson.Obj = bytes match {
        case Some(b) => ujson.Obj("count" -> count.toDouble, "bytes" -> b.toDouble)
        case None =>
          ujson.Obj("count" -> count.toDouble, "bytes" -> ujson.Null, "bytesStatus" -> NotCounted)
      }
      ujson.Obj(
        "s3Objects" -> ujson.Obj.from(
          (objects.toVector.map((k, v) => k -> entry(v._1, Some(v._2))) ++ Vector(
            "manifestHeader" -> entry(1L, Some(headerBytes)),
            "manifestParts" -> entry(h.parts.size.toLong, Some(h.parts.map(_.bytes).sum)),
            "planRejected" -> entry(1L, planRejectedBytes)
          )).sortBy(_._1)
        ),
        "vectorsPerIndex" -> ujson.Obj.from(
          perIndex.toVector.sortBy(_._1).map((k, v) => k -> ujson.Num(v.toDouble))
        ),
        "embedCalls" -> c.get("embedCalls").toDouble,
        "inputTokens" -> c.get("inputTokens").toDouble,
        "inputTokensUnreported" -> c.get("inputTokensUnreported").toDouble,
        "inputChars" -> c.get("inputChars").toDouble,
        "s3PutRequests" -> c.get(S3PutRequests).toDouble,
        "reportPutRequests" -> reportPutRequests.toDouble,
        "putVectorsCalls" -> c.get("putCalls").toDouble,
        "putVectorsRequestBytes" -> c.get("putRequestBytes").toDouble,
        "getVectorsCalls" -> c.get("getCalls").toDouble,
        // The runner never calls QueryVectors: a measured count, not a placeholder.
        "queryCalls" -> c.get("queryCalls").toDouble,
        "dynamodbRequests" -> (if (dynamoCounted) ujson.Num(c.get("dynamodbRequests").toDouble)
                               else ujson.Str(NotCounted)),
        "dynamodbFinishRequests" -> (if (dynamoCounted) ujson.Num(dynamoFinishRequests.toDouble)
                                     else ujson.Str(NotCounted)),
        "costEstimate" -> ujson.Obj(
          "label" -> "ESTIMATE",
          "lines" -> ujson.Arr.from(priced.map(_._1)),
          "pricedTotal" -> priced.flatMap(_._2).sum.toDouble,
          "unpricedLines" -> priced.count(_._2.isEmpty),
          "notCountedLines" -> lines.count(_._3.isEmpty)
        )
      )
    }
  }
}
