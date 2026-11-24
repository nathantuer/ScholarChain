package scholarchain.storage.load

import java.nio.charset.StandardCharsets

import scala.collection.mutable
import scala.util.boundary
import scala.util.boundary.break

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.{LoadFile, LoadTarget, SemanticSummary, SummarySubjectType}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.GraphValidators.given
import scholarchain.storage.layout.StorageLayout
import scholarchain.storage.ports.{ObjectStore, PutOutcome, VectorStore}
import scholarchain.storage.repo.*
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.*

/**
 * The embedding port (STORAGE.md section 5; P7-0): turns one summary into its float32 vector for an
 * index. Phase 8 implements it with the chosen model; Phase 7 has only test fixtures, so no
 * embedding is generated and no index is populated in Phase 7. `model` is the model ID and version
 * written to `embeddingModel`.
 */
trait EmbeddingSource {
  def model: String
  def embed(summary: SemanticSummary, index: IndexSchema): Either[String, Vector[Float]]
}

/** Settings of [[VectorLoader]]; `store` is `S3_VECTORS#<vector bucket>` (section 4.5). */
final case class VectorLoaderConfig(
    storeRoot: String,
    graphRoot: String,
    store: StoreInstance,
    dimension: Int,
    batchSize: Int,
    maxPayloadBytes: Long,
    validator: VectorValidator,
    codeVersion: String
) {
  def parameters(model: String): Map[String, String] = Map(
    "vectors.store" -> store.pk,
    "vectors.dimension" -> dimension.toString,
    "vectors.metric" -> DistanceMetric.Cosine.wire,
    "vectors.batchSize" -> batchSize.toString,
    "vectors.maxPayloadBytes" -> maxPayloadBytes.toString,
    "vectors.filterableBudgetBytes" -> validator.filterableBudget.toString,
    "vectors.totalBudgetBytes" -> validator.totalBudget.toString,
    "vectors.maxKeyLength" -> validator.maxKeyLength.toString,
    "vectors.embeddingModel" -> model
  )
}

/**
 * `VectorLoader` (STORAGE.md sections 5.2-5.5, 4.5). Steps:
 *
 *   1. read the `S3_VECTORS` manifest, write the run manifest, start the ledger header, verify the
 *      marker and every file (section 2.4). Files ending in `.txt` are the long-text copies
 *      (SPARK.md section 8k); every other file holds `SemanticSummary` rows read through the
 *      [[RecordSource]];
 *   1. per summary, before any write: core validation (`INVALID_RECORD`), the graph run
 *      (`GRAPH_RUN_MISMATCH`), `textRef` read back equal to `text` (`TEXT_HASH_MISMATCH`), the
 *      summary document key (`INVALID_OBJECT_KEY`), the metadata ([[VectorMetadataBuilder]]), the
 *      embedding (`EMBEDDING_FAILED`) and the section 5.3 validator; then in-run duplicate keys
 *      ([[VectorDuplicates]]: repeats `duplicateSkipped`, conflicts `DUPLICATE_KEY_CONFLICT`). Any
 *      rejection fails the load with nothing written (`VALIDATION_FAILED`);
 *   1. `describeIndex` of every index that receives vectors equals its [[IndexSpec]]
 *      (`INDEX_NOT_FOUND`, `INDEX_SPEC_MISMATCH` with every differing field), all checked before
 *      the first write;
 *   1. register the run; per index in name order: **claim** its occupant (`OCCUPANT#<index>`),
 *      after the first claim **append this invocation to `loadRunIds`** (R-D7-2 MINOR-1), write the
 *      summary documents (`putIfAbsent`: `created`, `unchanged`; other content is
 *      `SUMMARY_DOC_CONFLICT`), then the batches ([[VectorBatcher]]); **before each `PutVectors`**
 *      the holder is re-checked (`OCCUPANT_LOST`, R-D7-2 MINOR-2). A failed batch is treated as
 *      nothing written and retried whole by the retrier (put semantics `[U]`, section 5.5); on
 *      exhaustion every vector of the batch is rejected `RETRIES_EXHAUSTED`, a non-retryable error
 *      `SERVICE_REJECTED`, and the load fails. Index done: occupant `LOADED`;
 *   1. `RUN#` state, ledger header, load report. On failure every claimed index this invocation
 *      still holds goes to `FAILED`.
 */
final class VectorLoader(
    objects: ObjectStore,
    vectors: VectorStore,
    registry: ArtifactRegistry,
    ledger: RunLedger,
    retrier: Retrier,
    now: () => String,
    config: VectorLoaderConfig
) {

  private final case class Candidate(
      file: LoadFile,
      schema: IndexSchema,
      summary: SemanticSummary,
      docUri: String,
      record: VectorRecord
  )

  def load(
      manifestUri: String,
      loadRunId: String,
      source: RecordSource[SemanticSummary],
      embeddings: EmbeddingSource,
      venues: Map[String, VenueLink] = Map.empty,
      paths: Map[String, PathEndpoints] = Map.empty
  ): LoadResult = {
    val startedAt = now()
    ManifestReader.read(objects, retrier, manifestUri, Some(LoadTarget.S3Vectors)) match {
      case Left(e) => LoadBook.unreadable(e)
      case Right(read) =>
        val book = new LoadBook(
          objects,
          ledger,
          retrier,
          config.storeRoot,
          config.codeVersion,
          read,
          loadRunId,
          startedAt,
          config.parameters(embeddings.model)
        )
        val held = mutable.LinkedHashSet.empty[String]
        var registered = false
        val result = boundary[Either[LoadStop, Unit]] {
          def ok[A](e: Either[LoadStop, A]): A = e.fold(s => break(Left(s)), identity)
          val schemas = ok(
            IndexSchemas
              .all(config.dimension)
              .left
              .map(LoadStop("INVALID_DIMENSION", _))
          )
          ok(book.begin())
          ok(book.verify(config.graphRoot))
          val candidates = ok(prepare(book, schemas, source, embeddings, venues, paths))
          val byIndex = candidates.groupBy(_.schema.name).toVector.sortBy(_._1)
          byIndex.foreach((_, cs) => ok(checkIndex(cs.head.schema)))
          val reg = RunRegistration(
            book.graphRunId,
            read.uri,
            read.sha256,
            read.manifest.files.size.toLong,
            read.manifest.files.map(_.records).sum,
            read.manifest.policyVersion
          )
          ok(book.store(registry.registerRun(config.store, reg)).map(book.tracked)) match {
            case IdempotentOutcome.Conflict(r, _) => break(Left(LoadStop("REGISTRY_CONFLICT", r)))
            case _ => ()
          }
          byIndex.foreach { (name, cs) =>
            val slot = OccupantSlot.Index(name)
            book.tracked(
              ok(book.refusal(registry.claim(config.store, slot, book.graphRunId, loadRunId)))
            )
            held += name
            if (!registered) {
              book.tracked(
                ok(book.refusal(registry.appendLoadRun(config.store, book.graphRunId, loadRunId)))
              )
              registered = true
              ok(outcome(book, RegistryRunState.Loading))
            }
            cs.foreach(c => ok(writeDoc(book, c)))
            ok(writeBatches(book, slot, cs))
            book.tracked(ok(book.refusal(registry.markLoaded(config.store, slot, loadRunId))))
            held -= name
            book.count("indexesLoaded")
          }
          if (registered) ok(outcome(book, RegistryRunState.Loaded))
          Right(())
        }
        val abandon = Vector.newBuilder[String]
        result.left.foreach { stop =>
          val release = if (stop.holderLost) held.toVector.dropRight(1) else held.toVector
          release.foreach { n =>
            val slot = OccupantSlot.Index(n)
            registry.markFailed(config.store, slot, loadRunId) match {
              case Right(t) => book.tracked(t)
              case Left(e) =>
                abandon += LoadBook.abandonCommand(config.store, slot, loadRunId, book.graphRunId)
                book.cleanupIssue(
                  true,
                  "OCCUPANT_NOT_RELEASED",
                  LoadBook.occupantDetail(
                    config.store,
                    slot,
                    loadRunId,
                    book.graphRunId,
                    LoadBook.cause(e)
                  )
                )
            }
          }
          if (registered)
            outcome(book, RegistryRunState.Failed).left.foreach(s =>
              book.cleanupIssue(
                true,
                "RUN_OUTCOME_NOT_RECORDED",
                LoadBook.runOutcomeDetail(
                  config.store,
                  book.graphRunId,
                  RegistryRunState.Failed,
                  s"${s.code}: ${s.detail}",
                  LoadBook.RetryStep
                )
              )
            )
        }
        val pending = abandon.result()
        book.finish(
          result,
          now(),
          if (pending.isEmpty) LoadBook.RetryStep
          else s"check with status; if an index is still LOADING, run ${pending.mkString("; ")}"
        )
    }
  }

  private def outcome(book: LoadBook, state: RegistryRunState): Either[LoadStop, Unit] =
    book.store(registry.registryRun(config.store, book.graphRunId)).flatMap {
      case None => Left(LoadStop("NOT_REGISTERED", s"no RUN#${book.graphRunId}"))
      case Some(r) =>
        book
          .refusal(registry.recordRunOutcome(config.store, book.graphRunId, state, r.version))
          .map(book.tracked)
    }

  /** `describeIndex` against the spec (section 5.2); nothing is written on a difference. */
  private def checkIndex(schema: IndexSchema): Either[LoadStop, Unit] =
    retrier(vectors.describeIndex(schema.name)) match {
      case Left(e) if e.code == "INDEX_NOT_FOUND" =>
        Left(LoadStop("INDEX_NOT_FOUND", s"${schema.name}: ${e.message}"))
      case Left(e) =>
        Left(
          LoadStop(IssueCodes.code(e), IssueCodes.message(e, s"describeIndex ${schema.name}: "))
        )
      case Right(live) =>
        IndexSchemas.differences(schema.spec, live) match {
          case Vector() => Right(())
          case ds => Left(LoadStop("INDEX_SPEC_MISMATCH", s"${schema.name}: ${ds.mkString("; ")}"))
        }
    }

  private def prepare(
      book: LoadBook,
      schemas: Vector[IndexSchema],
      source: RecordSource[SemanticSummary],
      embeddings: EmbeddingSource,
      venues: Map[String, VenueLink],
      paths: Map[String, PathEndpoints]
  ): Either[LoadStop, Vector[Candidate]] = boundary {
    val out = Vector.newBuilder[Candidate]
    val (textCopies, summaryFiles) = book.read.manifest.files.partition(_.path.endsWith(".txt"))
    book.count("textCopies", textCopies.size.toLong)
    summaryFiles.foreach { file =>
      val rows = source.read(file) match {
        case Left(e) => break(Left(LoadStop(e.code, e.detail)))
        case Right(rs) => rs
      }
      book.count("summariesRead", rows.size.toLong)
      if (rows.size.toLong != file.records)
        book.reject(
          book.rejected(
            file,
            "",
            "ROW_COUNT_MISMATCH",
            s"read ${rows.size}, manifest ${file.records}"
          )
        )
      rows.foreach {
        case Left(e) => book.reject(book.rejected(file, e.recordId, e.reason, e.detail))
        case Right(s) =>
          candidate(book, schemas, file, s, embeddings, venues, paths) match {
            case Left(r) =>
              book.reject(
                book.rejected(
                  file,
                  s.summaryId,
                  r.reason,
                  r.detail,
                  IndexSchemas.forSubject(schemas, s.subjectType).map(_.name)
                )
              )
            case Right(c) => out += c
          }
      }
    }
    val dup =
      VectorDuplicates.detect(out.result())(c => s"${c.schema.name} ${c.record.key}", _.record)
    book.count("duplicateSkipped", dup.skipped.size.toLong)
    dup.conflicting.foreach(c =>
      book.reject(
        book.rejected(
          c.file,
          c.record.key,
          "DUPLICATE_KEY_CONFLICT",
          "the key appears with different content in this run",
          Some(c.schema.name)
        )
      )
    )
    if (book.rejectedSoFar > 0)
      Left(LoadStop("VALIDATION_FAILED", s"${book.rejectedSoFar} record(s) rejected"))
    else Right(dup.kept)
  }

  private def candidate(
      book: LoadBook,
      schemas: Vector[IndexSchema],
      file: LoadFile,
      s: SemanticSummary,
      embeddings: EmbeddingSource,
      venues: Map[String, VenueLink],
      paths: Map[String, PathEndpoints]
  ): Either[VectorRejection, Candidate] =
    for {
      _ <-
        if (s.provenance.runId == book.graphRunId) Right(())
        else Left(VectorRejection("GRAPH_RUN_MISMATCH", s"record run ${s.provenance.runId}"))
      _ <- Validation
        .validate(s)
        .left
        .map(es => VectorRejection("INVALID_RECORD", es.map(_.toString).mkString("; ")))
      schema <- IndexSchemas
        .forSubject(schemas, s.subjectType)
        .toRight(VectorRejection("MALFORMED_METADATA", s"no index for ${s.subjectType.wire}"))
      _ <- checkTextRef(s)
      doc <- StorageLayout
        .summaryDoc(config.storeRoot, s.windowLabel, book.graphRunId, s.summaryId)
        .flatMap(u => S3Uri.parse(u).left.map(_.message).map(S3Uri.render))
        .left
        .map(VectorRejection("INVALID_OBJECT_KEY", _))
      venue = if (s.subjectType == SummarySubjectType.Work) venues.get(s.subjectId) else None
      _ = if (s.subjectType == SummarySubjectType.Work && venue.isEmpty) book.count("venueOmitted")
      md <- VectorMetadataBuilder.build(
        schema,
        s,
        // Section 16.1 (S8-1): the frozen Phase 7 path has no ingest run; ingestRunId is the graph
        // run, so a reload of the same run stays byte-identical (gate 5, T7); sourceDatasets
        // from the summary's provenance.
        VectorContext(
          doc,
          embeddings.model,
          venue,
          paths.get(s.subjectId),
          ingestRunId = Some(book.graphRunId)
        )
      )
      data <- embeddings.embed(s, schema).left.map(VectorRejection("EMBEDDING_FAILED", _))
      record = VectorRecord(s.summaryId, data, md)
      _ <- config.validator.validate(schema, record, Some(s.text))
    } yield Candidate(file, schema, s, doc, record)

  /** `textRef` (text over 2,000 code points) must read back equal to `text` (section 5.4). */
  private def checkTextRef(s: SemanticSummary): Either[VectorRejection, Unit] =
    s.textRef match {
      case None => Right(())
      case Some(ref) =>
        def mismatch(d: String) = Left(VectorRejection("TEXT_HASH_MISMATCH", d))
        S3Uri.parse(ref) match {
          case Left(e) => mismatch(s"textRef: ${e.message}")
          case Right(loc) =>
            retrier(objects.get(loc)) match {
              case Left(e) => mismatch(s"textRef unreadable: ${e.code}")
              case Right(None) => mismatch("textRef object is missing")
              case Right(Some(o)) =>
                if (new String(o.bytes, StandardCharsets.UTF_8) == s.text) Right(())
                else mismatch("textRef object differs from text")
            }
        }
    }

  private def writeDoc(book: LoadBook, c: Candidate): Either[LoadStop, Unit] = {
    val bytes = Json.canonical(c.summary).getBytes(StandardCharsets.UTF_8)
    for {
      loc <- S3Uri.parse(c.docUri).left.map(e => LoadStop("INVALID_OBJECT_KEY", e.message))
      out <- book.store(
        retrier(objects.putIfAbsent(loc, bytes, IdEncoding.sha256Hex(bytes), book.loadRunId))
      )
      _ <- out match {
        case PutOutcome.Created => book.count("docsCreated"); Right(())
        case PutOutcome.AlreadyPresentSameContent => book.count("docsUnchanged"); Right(())
        case PutOutcome.Conflict(h) =>
          book.reject(
            book.rejected(
              c.file,
              c.record.key,
              "SUMMARY_DOC_CONFLICT",
              s"${c.docUri} holds other content (${h.getOrElse("no hash")})",
              Some(c.schema.name)
            )
          )
          Left(LoadStop("SUMMARY_DOC_CONFLICT", c.docUri))
      }
    } yield ()
  }

  private def writeBatches(
      book: LoadBook,
      slot: OccupantSlot,
      cs: Vector[Candidate]
  ): Either[LoadStop, Unit] = boundary {
    def ok[A](e: Either[LoadStop, A]): A = e.fold(s => break(Left(s)), identity)
    val byKey = cs.map(c => c.record.key -> c).toMap
    val batches = ok(
      VectorBatcher
        .batches(cs.map(_.record), config.batchSize, config.maxPayloadBytes)
        .left
        .map(LoadStop("INVALID_BATCH_SETTINGS", _))
    )
    batches.foreach { batch =>
      ok(book.refusal(registry.confirmHolder(config.store, slot, book.loadRunId)))
      val index = slot match {
        case OccupantSlot.Index(n) => n
        case OccupantSlot.Graph => ""
      }
      retrier(vectors.putVectors(index, batch)) match {
        case Right(()) =>
          book.count("batches")
          book.count("vectorsWritten", batch.size.toLong)
        case Left(e) =>
          val reason = if (e.errorClass.retryable) "RETRIES_EXHAUSTED" else "SERVICE_REJECTED"
          batch.foreach { v =>
            val c = byKey(v.key)
            book.reject(
              book.rejected(c.file, v.key, reason, IssueCodes.cause(e), Some(index))
            )
          }
          break(Left(LoadStop(reason, s"$index: batch of ${batch.size}: ${IssueCodes.cause(e)}")))
      }
    }
    Right(())
  }
}
