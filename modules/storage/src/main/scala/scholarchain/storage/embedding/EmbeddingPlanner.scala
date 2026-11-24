package scholarchain.storage.embedding

import scholarchain.core.ids.{IdEncoding, RunIds}
import scholarchain.core.model.SummarySubjectType
import scholarchain.storage.ports.{ObjectStore, PutOutcome, StoreError}
import scholarchain.storage.repo.StoreInstance
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.*

/**
 * A plan request (section 16.2): the graph run, rag's corpus run, the new ingest run that names the
 * manifest, the store root and vector store, the model descriptor and the bounds. `corpusInputs`
 * are the graph load manifests and tables read (URI and SHA-256).
 */
final case class PlanRequest(
    graphRunId: String,
    corpusRunId: String,
    ingestRunId: String,
    storeRoot: String,
    vectorStore: StoreInstance,
    descriptor: EmbeddingModelDescriptor,
    createdAt: String,
    codeVersion: String,
    bounds: PlanBounds = PlanBounds(),
    corpusInputs: Vector[SourceRef] = Vector.empty
)

/**
 * The result of planning: the header URI and SHA-256 when a manifest was written, the planned
 * units, the rejections (also in `plan-rejected.jsonl`), and a stop code when nothing was written.
 */
final case class PlanResult(
    manifestUri: Option[String],
    manifestSha256: Option[String],
    header: Option[ManifestHeader],
    units: Vector[ManifestUnit],
    rejected: Vector[PlanRejection],
    code: Option[String],
    detail: String
)

/**
 * The planner (sections 16.2, 16.3): validates every unit before any write (one reason per root
 * cause), builds and validates the complete metadata (A9), detects duplicates (same key once,
 * `DUPLICATE_KEY_CONFLICT`, `KEY_IN_TWO_INDEXES`, `DUPLICATE_SLOT_CONFLICT`) and `SLOT_KEY_CHANGED`
 * against the newest earlier manifest of each index binding, enforces `maxUnitsPerRun`
 * (`MANIFEST_BOUND_EXCEEDED`, nothing written, never truncated), then writes the parts,
 * `plan-rejected.jsonl` and the header last, each put-if-absent with its SHA-256.
 */
final class EmbeddingPlanner(
    objects: ObjectStore,
    bindings: IndexBindings,
    retrier: Retrier,
    validator: VectorValidator = VectorValidator()
) {

  private final case class Planned(unit: ManifestUnit, summaryId: String) {
    def content: String = ManifestUnit.line(unit.copy(unitIndex = 0))
  }

  private def stop(code: String, detail: String, rejected: Vector[PlanRejection] = Vector()) =
    PlanResult(None, None, None, Vector(), rejected, Some(code), detail)

  def plan(req: PlanRequest, corpus: Vector[CorpusUnit]): PlanResult = {
    val d = req.descriptor
    val runIds = Vector(req.graphRunId, req.corpusRunId, req.ingestRunId)
    if (runIds.exists(r => !RunIds.isValid(r)))
      stop("INVALID_RUN_ID", "graph, corpus and ingest run IDs must be run1: IDs")
    else if (EmbeddingModelDescriptor.errors(d).nonEmpty)
      stop("INVALID_DESCRIPTOR", EmbeddingModelDescriptor.errors(d).mkString("; "))
    else if (req.bounds.errors.nonEmpty) stop("INVALID_BOUNDS", req.bounds.errors.mkString("; "))
    else
      IndexSchemas.all(d.dimension) match {
        case Left(m) => stop("INVALID_DESCRIPTOR", m)
        case Right(schemas) => planWith(req, corpus, schemas)
      }
  }

  private def planWith(
      req: PlanRequest,
      corpus: Vector[CorpusUnit],
      schemas: Vector[IndexSchema]
  ): PlanResult = {
    val rejected = Vector.newBuilder[PlanRejection]
    var sourceOmitted = 0L
    val planned = corpus.flatMap { u =>
      def reject(code: String, detail: String) = {
        rejected += PlanRejection(u.summary.summaryId, u.index, code, detail)
        Vector.empty[Planned]
      }
      Corpus.validateUnit(u, schemas, req.graphRunId, req.corpusRunId) match {
        case Left((c, dt)) => reject(c, dt)
        case Right(schema) =>
          expand(req, u, schema) match {
            case Left((c, dt)) => reject(c, dt)
            case Right(ps) =>
              if (u.summary.subjectType == SummarySubjectType.Work && u.extra.source.isEmpty)
                sourceOmitted += 1
              ps
          }
      }
    }
    // Duplicates by key, then by slot (section 16.3).
    val dupRejected = Vector.newBuilder[PlanRejection]
    var duplicateSkipped = 0
    val byKey = planned.groupBy(_.unit.vectorKey)
    val keptByKey = planned.map(_.unit.vectorKey).distinct.flatMap { k =>
      val copies = byKey(k)
      def all(code: String, d: String) = {
        copies.foreach(p => dupRejected += PlanRejection(k, p.unit.index, code, d))
        None
      }
      if (copies.map(_.unit.index).distinct.size > 1)
        all("KEY_IN_TWO_INDEXES", "the key is planned for more than one index")
      else if (copies.map(_.content).distinct.size > 1)
        all("DUPLICATE_KEY_CONFLICT", "the key appears with different content in this corpus")
      else {
        duplicateSkipped += copies.size - 1
        Some(copies.head)
      }
    }
    val bySlot = keptByKey.groupBy(_.unit.slot)
    val kept = keptByKey.filter { p =>
      val n = bySlot(p.unit.slot).size
      if (n > 1)
        dupRejected += PlanRejection(
          p.unit.vectorKey,
          p.unit.index,
          "DUPLICATE_SLOT_CONFLICT",
          s"$n keys for slot ${p.unit.slot}"
        )
      n == 1
    }
    earlierSlots(req, kept.map(_.unit.index).distinct.sorted) match {
      case Left(e) => stop(e.code, s"reading the earlier manifest: ${e.message}")
      case Right(earlier) =>
        val (changed, fine) =
          kept.partition(p => earlier.get(p.unit.slot).exists(_ != p.unit.vectorKey))
        changed.foreach(p =>
          dupRejected += PlanRejection(
            p.unit.vectorKey,
            p.unit.index,
            "SLOT_KEY_CHANGED",
            "the newest earlier manifest of the index binding has another key for this slot"
          )
        )
        val allRejected =
          (rejected.result() ++ dupRejected.result()).sortBy(r => (r.reason, r.summaryId, r.index))
        if (fine.size > req.bounds.maxUnitsPerRun)
          stop(
            "MANIFEST_BOUND_EXCEEDED",
            s"${fine.size} units > maxUnitsPerRun ${req.bounds.maxUnitsPerRun}; nothing written",
            allRejected
          )
        else write(req, schemas, fine, allRejected, duplicateSkipped, sourceOmitted)
    }
  }

  /** The planned vectors of one valid unit, or the first reason it cannot be planned. */
  private def expand(
      req: PlanRequest,
      u: CorpusUnit,
      schema: IndexSchema
  ): Either[(String, String), Vector[Planned]] = {
    val s = u.summary
    val d = req.descriptor
    def key(e: Either[String, String]) = e.left.map(m => "INVALID_OBJECT_KEY" -> m)
    for {
      sumUri <- key(
        EmbeddingLayout.summaryDoc(req.storeRoot, s.windowLabel, s.provenance.runId, s.summaryId)
      )
      sumBytes = SemanticDocuments.summaryBytes(s)
      sumDoc = PlannedDocument(
        sumUri,
        new String(sumBytes, "UTF-8"),
        IdEncoding.sha256Hex(sumBytes)
      )
      targets <-
        if (u.chunks.isEmpty) Right(Vector((s.summaryId, s.text, sumDoc, None)))
        else
          u.chunks.foldLeft[Either[(String, String), Vector[
            (String, String, PlannedDocument, Option[ChunkSpec])
          ]]](
            Right(Vector())
          ) { (acc, c) =>
            acc.flatMap { v =>
              key(
                EmbeddingLayout
                  .chunkDoc(req.storeRoot, s.windowLabel, s.provenance.runId, c.chunkId)
              ).map { uri =>
                val b = SemanticDocuments.chunkBytes(c, s, sumUri)
                v :+ (
                  c.chunkId,
                  c.text,
                  PlannedDocument(uri, new String(b, "UTF-8"), IdEncoding.sha256Hex(b)),
                  Some(c)
                )
              }
            }
          }
      out <- targets.foldLeft[Either[(String, String), Vector[Planned]]](Right(Vector())) {
        case (acc, (vk, text, doc, chunk)) =>
          acc.flatMap { v =>
            val chars = EmbeddingChecks.codePoints(text)
            if (chars > d.maxInputChars)
              Left("TEXT_TOO_LONG_FOR_MODEL" -> s"$chars code points > ${d.maxInputChars}")
            else
              Corpus
                .metadata(
                  u,
                  schema,
                  req.graphRunId,
                  req.ingestRunId,
                  d.version,
                  doc.uri,
                  sumUri,
                  text,
                  chunk
                )
                .left
                .map(m => "MALFORMED_METADATA" -> m)
                .flatMap { md =>
                  validator
                    .validate(
                      schema,
                      VectorRecord(vk, Vector.fill(d.dimension)(0f), md),
                      Some(text)
                    )
                    .left
                    .map(r => r.reason -> r.detail)
                    .map { _ =>
                      val mu = ManifestUnit(
                        0,
                        vk,
                        schema.name,
                        Corpus.slot(schema.name, s, u.documentType, chunk.map(_.ordinal)),
                        doc.uri,
                        VectorMetadataBuilder.textHash(text),
                        chars,
                        md,
                        chunk.map(c =>
                          ujson.Obj(
                            "count" -> u.chunks.size,
                            "documentType" -> c.documentType.wire,
                            "endChar" -> c.endChar,
                            "entityId" -> c.entityId,
                            "ordinal" -> c.ordinal,
                            "parentSummaryId" -> s.summaryId,
                            "sourceVersion" -> c.sourceVersion,
                            "startChar" -> c.startChar
                          )
                        ),
                        s.evidenceIds.size,
                        s.templateVersion,
                        u.sourceRefs,
                        doc,
                        chunk.map(_ => ParentDocument.of(sumDoc))
                      )
                      v :+ Planned(mu, s.summaryId)
                    }
                }
          }
      }
    } yield out
  }

  /**
   * slot → key of the newest earlier manifest of each index's binding (O9 cut: only that one; each
   * planned unit of it counts, written or not). The earlier manifest is streamed one part at a time
   * and only slot and key of that index are kept (review R-P8 MAJOR-2).
   */
  private def earlierSlots(
      req: PlanRequest,
      indexes: Vector[String]
  ): Either[StoreError, Map[String, String]] =
    indexes.foldLeft[Either[StoreError, Map[String, String]]](Right(Map.empty)) { (acc, index) =>
      acc.flatMap { found =>
        bindings.get(req.vectorStore, index).flatMap {
          case Some(b) if b.ingestRunIds.nonEmpty =>
            ManifestReading
              .read(objects, retrier, req.storeRoot, b.graphRunId, b.ingestRunIds.last)
              .flatMap { m =>
                val slots = Map.newBuilder[String, String]
                ManifestReading
                  .foreachUnit(objects, retrier, m) { u =>
                    if (u.index == index) slots += u.slot -> u.vectorKey
                  }
                  .map(_ => found ++ slots.result())
              }
          case _ => Right(found)
        }
      }
    }

  private def write(
      req: PlanRequest,
      schemas: Vector[IndexSchema],
      units: Vector[Planned],
      rejected: Vector[PlanRejection],
      duplicateSkipped: Int,
      sourceOmitted: Long
  ): PlanResult = {
    val carried = scala.collection.mutable.Set.empty[String]
    val sorted = units
      .sortWith { (a, b) =>
        val c = IdEncoding.compareUtf8(a.unit.index, b.unit.index)
        if (c != 0) c < 0 else IdEncoding.compareUtf8(a.unit.vectorKey, b.unit.vectorKey) < 0
      }
      .zipWithIndex
      .map { (p, i) =>
        // The parent document's content is stored once: on its first chunk in manifest order.
        val parent =
          p.unit.parentDocument.map(d => if (carried.add(d.uri)) d else d.copy(content = None))
        p.unit.copy(unitIndex = i, parentDocument = parent)
      }
    val parts = sorted.grouped(req.bounds.unitsPerPart).toVector
    def put(uri: String, bytes: Array[Byte]): Either[(String, String), Unit] =
      S3Uri.parse(uri).left.map(e => "INVALID_OBJECT_KEY" -> e.message).flatMap { loc =>
        retrier(
          objects.putIfAbsent(loc, bytes, IdEncoding.sha256Hex(bytes), req.ingestRunId)
        ) match {
          case Left(e) => Left(e.code -> e.message)
          case Right(PutOutcome.Conflict(_)) =>
            Left("MANIFEST_CONFLICT" -> s"$uri holds other content")
          case Right(_) => Right(())
        }
      }
    val result = for {
      partMeta <- parts.zipWithIndex.foldLeft[Either[(String, String), Vector[ManifestPart]]](
        Right(Vector())
      ) { case (acc, (p, n)) =>
        acc.flatMap { v =>
          val bytes = p.map(u => ManifestUnit.line(u) + "\n").mkString.getBytes("UTF-8")
          EmbeddingLayout
            .part(req.storeRoot, req.graphRunId, req.ingestRunId, n)
            .left
            .map("INVALID_OBJECT_KEY" -> _)
            .flatMap(uri =>
              put(uri, bytes).map(_ =>
                v :+ ManifestPart(uri, IdEncoding.sha256Hex(bytes), p.size, bytes.length.toLong)
              )
            )
        }
      }
      rejUri <- EmbeddingLayout
        .planRejected(req.storeRoot, req.graphRunId, req.ingestRunId)
        .left
        .map("INVALID_OBJECT_KEY" -> _)
      _ <- put(
        rejUri,
        rejected
          .map(r => scholarchain.core.json.Json.canonicalLine[ujson.Value](r.toJson) + "\n")
          .mkString
          .getBytes("UTF-8")
      )
      header = ManifestHeader(
        req.ingestRunId,
        req.graphRunId,
        req.corpusRunId,
        req.createdAt,
        req.descriptor,
        schemas
          .filter(s => sorted.exists(_.index == s.name))
          .map(s =>
            ManifestIndex(
              s.name,
              sorted.count(_.index == s.name),
              EmbeddingPlanner.specJson(s.spec)
            )
          ),
        partMeta,
        sorted.size,
        rejected.size,
        duplicateSkipped,
        sourceOmitted,
        req.bounds,
        req.corpusInputs,
        sorted.map(_.templateVersion).distinct.sorted,
        req.codeVersion
      )
      hUri <- EmbeddingLayout
        .header(req.storeRoot, req.graphRunId, req.ingestRunId)
        .left
        .map("INVALID_OBJECT_KEY" -> _)
      hBytes = ManifestHeader.bytes(header)
      _ <- put(hUri, hBytes)
    } yield PlanResult(
      Some(hUri),
      Some(IdEncoding.sha256Hex(hBytes)),
      Some(header),
      sorted,
      rejected,
      None,
      ""
    )
    result.fold((c, m) => PlanResult(None, None, None, sorted, rejected, Some(c), m), identity)
  }
}

object EmbeddingPlanner {

  /** The `IndexSpec` values in the header (what Terraform copies). */
  def specJson(s: IndexSpec): ujson.Obj = ujson.Obj(
    "dataType" -> s.dataType,
    "dimension" -> s.dimension,
    "metric" -> s.metric.wire,
    "name" -> s.name,
    "nonFilterableKeys" -> ujson.Arr.from(s.nonFilterableKeys.sorted.map(ujson.Str(_)))
  )
}
