package scholarchain.storage.embedding

import scholarchain.core.ids.{IdEncoding, IdKind, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{DocumentType, SemanticSummary, SummarySubjectType}
import scholarchain.storage.ports.{ObjectStore, VectorStore}
import scholarchain.storage.repo.StoreInstance
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.*

/**
 * Typed filters (section 16.7; names shared with rag, ruling O9 M2). `windowLabel` is equality; a
 * year range matches windows that overlap `[fromYear, toYear]`; `topicIds` and `institutionIds`
 * match any listed ID (`$in`); `sourceDataset` matches `sourceDatasets` with a one-value `$in`
 * (behaviour on lists `[U]`, R-D8-2 MINOR-4).
 */
final case class SearchFilters(
    subjectId: Option[String] = None,
    researcherId: Option[String] = None,
    communityId: Option[String] = None,
    windowLabel: Option[String] = None,
    yearRange: Option[(Int, Int)] = None,
    topicIds: Vector[String] = Vector.empty,
    institutionIds: Vector[String] = Vector.empty,
    documentType: Option[String] = None,
    sourceDataset: Option[String] = None
)

final case class SearchRequest(
    index: String,
    queryVector: Vector[Float],
    queryModel: EmbeddingModelDescriptor,
    filters: SearchFilters = SearchFilters(),
    topK: Int = 10
)

/** The configured binding of one index: the stored model version and graph run (section 16.7). */
final case class RetrievalBinding(index: String, embeddingModel: String, graphRunId: String)

final case class RetrievalError(code: String, detail: String)

/**
 * One hit (section 16.7). `score` = 1 − distance (cosine; the service's definition `[U]`), a
 * similarity, never evidence of an edge, count, path, component or bridge. `metadata` holds only
 * the typed filter keys (IDs, window, year, source), never a metric value (`pathLength` and every
 * `metricsUsed` value are left out, G5). `subjectType` is derived from `documentType`.
 */
final case class SearchHit(
    index: String,
    key: String,
    distance: Double,
    score: Double,
    subjectId: String,
    subjectType: Option[SummarySubjectType],
    documentType: String,
    windowLabel: String,
    metadata: Map[String, MetadataValue],
    textS3Uri: String,
    textHash: String,
    evidenceRef: String,
    evidenceCount: Int,
    embeddingModel: String,
    graphRunId: String,
    role: String = SemanticRetrieval.Role
)

/**
 * A fetched, verified document. For a chunk: its text, the parent's evidence IDs, and
 * `parentSummaryId`, `startChar`, `endChar` (R-D8-2 MINOR-1). Document text is untrusted
 * descriptive text: printed numbers are not citable as metrics (m10).
 */
final case class SemanticDocument(
    key: String,
    text: String,
    evidenceIds: Vector[String],
    templateVersion: String,
    graphRunId: String,
    subjectType: SummarySubjectType,
    subjectId: String,
    windowLabel: String,
    parentSummaryId: Option[String] = None,
    startChar: Option[Int] = None,
    endChar: Option[Int] = None,
    role: String = SemanticRetrieval.Role
)

/**
 * The retrieval port for Phase 9 (STORAGE.md section 16.7). Before any call: the index is known
 * (`UNKNOWN_INDEX`) and bound (`INDEX_NOT_BOUND`), the query model's version equals the bound one
 * (`MODEL_MISMATCH`), the vector has the index dimension (`DIMENSION_MISMATCH`), `topK` is 1..100
 * (`TOPK_OUT_OF_RANGE`) and every filter is filterable on the index (`FILTER_NOT_SUPPORTED`). Every
 * query adds `embeddingModel $eq <version>` and `runId $eq <graph run>`; every hit is checked again
 * (`STALE_MODEL_IN_RESULT` fails the search). No exact metric leaves this port as authoritative.
 */
final class SemanticRetrieval(
    vectors: VectorStore,
    objects: ObjectStore,
    retrier: Retrier,
    dimension: Int,
    bindings: Vector[RetrievalBinding],
    maxDocumentBytes: Long = 1024L * 1024L,
    clockNanos: () => Long = () => System.nanoTime()
) {

  import SemanticRetrieval.*

  private def fail(code: String, d: String) = Left(RetrievalError(code, d))

  private val queryCalls = new java.util.concurrent.atomic.AtomicLong(0L)
  private val log = scala.collection.mutable.ArrayBuffer.empty[QueryMeasurement]
  private var searches = 0L

  /** `QueryVectors` calls go through this wrapper, which counts each call sent. */
  private val counted: VectorStore = new VectorStore {
    def createIndex(spec: IndexSpec) = vectors.createIndex(spec)
    def describeIndex(name: String) = vectors.describeIndex(name)
    def putVectors(index: String, vs: Vector[VectorRecord]) = vectors.putVectors(index, vs)
    def getVectors(index: String, keys: Vector[String]) = vectors.getVectors(index, keys)
    def query(
        index: String,
        vector: Vector[Float],
        topK: Int,
        filter: Option[VectorFilter],
        returnMetadata: Boolean
    ) = {
      queryCalls.incrementAndGet()
      vectors.query(index, vector, topK, filter, returnMetadata)
    }
  }

  /**
   * Every search measured so far, in call order (the most recent [[MaxMeasurements]] are kept;
   * `totals` counts all).
   */
  def measurements: Vector[QueryMeasurement] = synchronized(log.toVector)

  /** Searches, `QueryVectors` calls sent and the summed wall-clock millis of all searches. */
  def totals: QueryTotals = synchronized(
    QueryTotals(searches, queryCalls.get(), totalMillis)
  )

  private var totalMillis = 0L

  private def record(m: QueryMeasurement): Unit = synchronized {
    searches += 1
    totalMillis += m.millis
    log += m
    if (log.size > MaxMeasurements) log.remove(0)
  }

  /**
   * [[search]] with its measurement (review R-P8 MINOR-4): wall-clock millis of the whole search
   * (validation, `QueryVectors`, hit checks) and the `QueryVectors` calls it sent. Failed searches
   * are measured too (`ok = false`, with their code).
   */
  def searchMeasured(req: SearchRequest): Either[RetrievalError, SearchResult] = {
    val calls0 = queryCalls.get()
    val t0 = clockNanos()
    val r = searchOnly(req)
    val m = QueryMeasurement(
      req.index,
      (clockNanos() - t0) / 1000000L,
      (queryCalls.get() - calls0).toInt,
      r.isRight,
      r.left.toOption.map(_.code)
    )
    record(m)
    r.map(hits => SearchResult(hits, m))
  }

  private val schemas: Vector[IndexSchema] = IndexSchemas.all(dimension).getOrElse(Vector())

  /**
   * The start check: each configured binding equals the stored index binding when the registry is
   * reachable (`BINDING_MISMATCH`, `INDEX_NOT_BOUND`).
   */
  def checkBindings(store: StoreInstance, stored: IndexBindings): Either[RetrievalError, Unit] =
    bindings.foldLeft[Either[RetrievalError, Unit]](Right(())) { (acc, b) =>
      acc.flatMap(_ =>
        stored.get(store, b.index) match {
          case Left(e) => fail(e.code, e.message)
          case Right(None) => fail("INDEX_NOT_BOUND", s"${b.index} has no stored binding")
          case Right(Some(s))
              if s.embeddingModel != b.embeddingModel || s.graphRunId != b.graphRunId =>
            fail("BINDING_MISMATCH", s"${b.index}: stored ${s.embeddingModel} / ${s.graphRunId}")
          case Right(Some(_)) => Right(())
        }
      )
    }

  /** The hits of [[searchMeasured]] (the measurement is still recorded in [[measurements]]). */
  def search(req: SearchRequest): Either[RetrievalError, Vector[SearchHit]] =
    searchMeasured(req).map(_.hits)

  private def searchOnly(req: SearchRequest): Either[RetrievalError, Vector[SearchHit]] =
    for {
      schema <- schemas
        .find(_.name == req.index)
        .toRight(RetrievalError("UNKNOWN_INDEX", req.index))
      b <- bindings.find(_.index == req.index).toRight(RetrievalError("INDEX_NOT_BOUND", req.index))
      _ <-
        if (req.queryModel.version != b.embeddingModel)
          fail(
            "MODEL_MISMATCH",
            s"query model ${req.queryModel.version} != stored ${b.embeddingModel}"
          )
        else Right(())
      _ <-
        if (req.queryVector.size != dimension || req.queryModel.dimension != dimension)
          fail("DIMENSION_MISMATCH", s"${req.queryVector.size} values, index dimension $dimension")
        else Right(())
      _ <-
        if (req.topK < 1 || req.topK > VectorQuery.MaxTopK)
          fail("TOPK_OUT_OF_RANGE", s"topK ${req.topK} is outside 1..${VectorQuery.MaxTopK}")
        else Right(())
      filter <- filterOf(schema, b, req.filters)
      matches <- VectorQuery(schema)
        .run(counted, req.queryVector, req.topK, Some(filter), returnMetadata = true)
        .left
        .map(e => RetrievalError(e.code, e.message))
      hits <- matches.foldLeft[Either[RetrievalError, Vector[SearchHit]]](Right(Vector())) {
        (acc, m) =>
          acc.flatMap(v => hit(schema, b, m).map(v :+ _))
      }
    } yield hits.sortWith((x, y) =>
      if (x.distance != y.distance) x.distance < y.distance
      else IdEncoding.compareUtf8(x.key, y.key) < 0
    )

  private def filterOf(
      schema: IndexSchema,
      b: RetrievalBinding,
      f: SearchFilters
  ): Either[RetrievalError, VectorFilter] = {
    val parts: Vector[(String, VectorFilter)] = Vector(
      f.subjectId.map(v => "subjectId" -> Filter.eq("subjectId", v)),
      f.researcherId.map(v => "researcherId" -> Filter.eq("researcherId", v)),
      f.communityId.map(v => "communityId" -> Filter.eq("communityId", v)),
      f.windowLabel.map(v => "windowLabel" -> Filter.eq("windowLabel", v)),
      f.yearRange.map((from, to) =>
        "windowStartYear" -> Filter.and(
          Filter.range("windowStartYear", None, Some(to.toDouble)),
          Filter.range("windowEndYear", Some(from.toDouble), None)
        )
      ),
      Option.when(f.topicIds.nonEmpty)("topicIds" -> Filter.in("topicIds", f.topicIds)),
      Option.when(f.institutionIds.nonEmpty)(
        "institutionIds" -> Filter.in("institutionIds", f.institutionIds)
      ),
      f.documentType.map(v => "documentType" -> Filter.eq("documentType", v)),
      f.sourceDataset.map(v => "sourceDatasets" -> Filter.in("sourceDatasets", Vector(v)))
    ).flatten
    parts.find((k, _) => !schema.filterableKeys.contains(k)) match {
      case Some((k, _)) => fail("FILTER_NOT_SUPPORTED", s"$k is not a filter of ${schema.name}")
      case None =>
        if (f.yearRange.exists((a, z) => a > z)) fail("FILTER_INVALID", "year range is reversed")
        else
          Right(
            VectorFilter.And(
              Vector(
                Filter.eq("embeddingModel", b.embeddingModel),
                Filter.eq("runId", b.graphRunId)
              ) ++ parts.map(_._2)
            )
          )
    }
  }

  private def hit(
      schema: IndexSchema,
      b: RetrievalBinding,
      m: VectorMatch
  ): Either[RetrievalError, SearchHit] = {
    val md = m.metadata.getOrElse(Map.empty)
    def str(k: String) = md.get(k).collect { case MetadataValue.Str(s) => s }
    def num(k: String) = md.get(k).collect { case MetadataValue.Num(n) => n }
    if (!str("embeddingModel").contains(b.embeddingModel) || !str("runId").contains(b.graphRunId))
      fail("STALE_MODEL_IN_RESULT", s"${m.key} has another embeddingModel or runId")
    else
      (for {
        dt <- str("documentType")
        sid <- str("subjectId")
        w <- str("windowLabel")
        uri <- str("textS3Uri")
        th <- str("textHash")
        ev <- str("evidenceRef")
        ec <- num("evidenceCount")
      } yield SearchHit(
        schema.name,
        m.key,
        m.distance,
        1.0 - m.distance,
        sid,
        schema.subjectOf(dt),
        dt,
        w,
        md.filter((k, _) => HitMetadataKeys.contains(k)),
        uri,
        th,
        ev,
        ec.toInt,
        b.embeddingModel,
        b.graphRunId
      )).toRight(RetrievalError("MALFORMED_METADATA", s"${m.key} lacks required metadata"))
  }

  private def read(uri: String): Either[RetrievalError, String] =
    for {
      loc <- S3Uri.parse(uri).left.map(e => RetrievalError("INVALID_OBJECT_KEY", e.message))
      head <- retrier(objects.head(loc)).left.map(e => RetrievalError(e.code, e.message))
      _ <- head match {
        case None => fail("DOCUMENT_NOT_FOUND", uri)
        case Some(h) if h.sizeBytes > maxDocumentBytes =>
          fail("DOCUMENT_TOO_LARGE", s"${h.sizeBytes} bytes > $maxDocumentBytes")
        case Some(_) => Right(())
      }
      obj <- retrier(objects.get(loc)).left
        .map(e => RetrievalError(e.code, e.message))
        .flatMap(_.toRight(RetrievalError("DOCUMENT_NOT_FOUND", uri)))
      _ <-
        if (obj.bytes.length.toLong > maxDocumentBytes) fail("DOCUMENT_TOO_LARGE", uri)
        else Right(())
    } yield new String(obj.bytes, "UTF-8")

  private def summaryAt(uri: String, key: String): Either[RetrievalError, SemanticSummary] =
    read(uri)
      .flatMap(t =>
        Json
          .parse[SemanticSummary](t)
          .left
          .map(m => RetrievalError("DOCUMENT_MALFORMED", m.take(200)))
      )
      .flatMap { s =>
        Corpus.summaryId(s) match {
          case Right(id) if id == key && s.summaryId == key => Right(s)
          case _ => fail("DOCUMENT_KEY_MISMATCH", s"the document at $uri is not $key")
        }
      }

  /**
   * Reads the document of a hit and verifies it: size bound (`DOCUMENT_TOO_LARGE`), presence
   * (`DOCUMENT_NOT_FOUND`), the text hash (`TEXT_HASH_MISMATCH`) and the key recomputed from the
   * document's stored inputs (`DOCUMENT_KEY_MISMATCH`). A chunk also reads its parent through
   * `evidenceRef`, recomputes the parent's `ss1:`, and checks the chunk text equals
   * `parent.text[startChar, endChar)` (`CHUNK_NOT_IN_PARENT`).
   */
  def fetchText(h: SearchHit): Either[RetrievalError, SemanticDocument] =
    if (StableIds.validate(IdKind.TextUnit, h.key).isRight) fetchChunk(h)
    else
      for {
        text <- read(h.textS3Uri)
        s <- Json
          .parse[SemanticSummary](text)
          .left
          .map(m => RetrievalError("DOCUMENT_MALFORMED", m.take(200)))
        _ <-
          if (VectorMetadataBuilder.textHash(s.text) != h.textHash)
            fail("TEXT_HASH_MISMATCH", s"${h.key}: document text differs from textHash")
          else Right(())
        _ <- Corpus.summaryId(s) match {
          case Right(id) if id == h.key && s.summaryId == h.key => Right(())
          case _ => fail("DOCUMENT_KEY_MISMATCH", s"the document is not ${h.key}")
        }
      } yield SemanticDocument(
        h.key,
        s.text,
        s.evidenceIds,
        s.templateVersion,
        h.graphRunId,
        s.subjectType,
        s.subjectId,
        s.windowLabel
      )

  private def fetchChunk(h: SearchHit): Either[RetrievalError, SemanticDocument] =
    for {
      raw <- read(h.textS3Uri)
      j <-
        try Right(ujson.read(raw))
        catch { case _: Exception => fail("DOCUMENT_MALFORMED", h.textS3Uri) }
      fields <-
        try
          Right(
            (
              j("text").str,
              j("entityId").str,
              j("sourceVersion").str,
              j("documentType").str,
              j("ordinal").num.toInt,
              j("startChar").num.toInt,
              j("endChar").num.toInt,
              j("parentSummaryId").str
            )
          )
        catch { case _: Exception => fail("DOCUMENT_MALFORMED", h.textS3Uri) }
      (text, entity, version, dtWire, ordinal, start, end, parentId) = fields
      _ <-
        if (VectorMetadataBuilder.textHash(text) != h.textHash)
          fail("TEXT_HASH_MISMATCH", s"${h.key}: chunk text differs from textHash")
        else Right(())
      dt <- DocumentType.fromWire(dtWire).toRight(RetrievalError("DOCUMENT_MALFORMED", dtWire))
      _ <- StableIds.textUnit(entity, version, dt, Some(ordinal), IdEncoding.textHash(text)) match {
        case Right(id) if id == h.key && entity == parentId => Right(())
        case _ => fail("DOCUMENT_KEY_MISMATCH", s"the chunk document is not ${h.key}")
      }
      parent <- summaryAt(h.evidenceRef, parentId)
      _ <-
        if (Corpus.codePointSlice(parent.text, start, end).contains(text)) Right(())
        else fail("CHUNK_NOT_IN_PARENT", s"${h.key} is not parent[$start, $end)")
    } yield SemanticDocument(
      h.key,
      text,
      parent.evidenceIds,
      parent.templateVersion,
      h.graphRunId,
      parent.subjectType,
      parent.subjectId,
      parent.windowLabel,
      Some(parentId),
      Some(start),
      Some(end)
    )
}

/**
 * One search's measurement (review R-P8 MINOR-4): index, wall-clock millis, `QueryVectors` calls
 * sent, success, and the error code when it failed.
 */
final case class QueryMeasurement(
    index: String,
    millis: Long,
    queryCalls: Int,
    ok: Boolean,
    code: Option[String]
)

/** Totals over every search of one [[SemanticRetrieval]]. */
final case class QueryTotals(searches: Long, queryCalls: Long, millis: Long)

/** The hits of one search with its measurement. */
final case class SearchResult(hits: Vector[SearchHit], measurement: QueryMeasurement)

object SemanticRetrieval {

  /** Measurements kept in memory per retrieval instance (older ones are dropped, not totals). */
  val MaxMeasurements: Int = 10000

  val Role: String = "DESCRIPTIVE_CONTEXT"

  /** Metadata keys a hit carries: IDs, window bounds, year, source; no metric (`pathLength`). */
  val HitMetadataKeys: Set[String] = Set(
    "researcherId",
    "communityId",
    "topicIds",
    "institutionIds",
    "startResearcherId",
    "endResearcherId",
    "workId",
    "year",
    "venueId",
    "source",
    "sourceDatasets",
    "windowStartYear",
    "windowEndYear",
    "parentSummaryId",
    "ordinal",
    "ingestRunId",
    "templateVersion"
  )
}
