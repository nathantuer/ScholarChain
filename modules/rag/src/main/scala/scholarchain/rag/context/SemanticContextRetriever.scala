package scholarchain.rag.context

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.embedding.*

/**
 * A Phase 9 query for semantic context (RAG.md section 7). `text` or `filters.subjectId` must be
 * present; with only a subject, the probe text is the subject ID and the `subjectId` filter makes
 * the result exact (the vector only orders the subject's windows).
 */
final case class SemanticQuery(
    text: Option[String],
    indexes: Vector[String],
    filters: SearchFilters = SearchFilters(),
    topK: Int = 8,
    charBudget: Int = 8000
)

/**
 * The Phase 9 entry point (RAG.md section 7): embed the query once with the configured descriptor
 * (purpose `QUERY`), search each index through storage's `SemanticRetrieval` (which refuses a model
 * mismatch, an unsupported filter and an out-of-range `topK`), merge by score descending then key
 * byte-wise, keep `topK`, fetch and verify every document through storage's `fetchText` (text hash,
 * key, and for a chunk its parent and the substring, R-D8-2 MINOR-1), and build bounded excerpts. A
 * hit whose fetch fails is dropped and counted by storage's error code, never served unverified.
 */
final class SemanticContextRetriever(
    embedder: Embedder,
    retrieval: SemanticRetrieval,
    excerptChars: Int = 1200,
    maxListedEvidence: Int = 50,
    clockNanos: () => Long = () => System.nanoTime()
) {

  import SemanticContext.*

  private def fail(c: String, d: String) = Left(RetrievalError(c, d))

  private val schemas =
    scholarchain.storage.vectors.IndexSchemas
      .all(embedder.descriptor.dimension)
      .getOrElse(Vector())

  private val timingLog = scala.collection.mutable.ArrayBuffer.empty[RetrievalTiming]

  /**
   * The timing of every retrieval so far, in call order (the most recent
   * [[SemanticContextRetriever.MaxTimings]] are kept): query-embedding millis and storage query
   * millis per call (review R-P8 MINOR-4; README live latency samples). Never part of the semantic
   * context itself.
   */
  def timings: Vector[RetrievalTiming] = synchronized(timingLog.toVector)

  private def recordTiming(t: RetrievalTiming): Unit = synchronized {
    timingLog += t
    if (timingLog.size > SemanticContextRetriever.MaxTimings) timingLog.remove(0)
  }

  /** [[retrieve]] with the timing of this call (also recorded in [[timings]]). */
  def retrieveMeasured(
      q: SemanticQuery
  ): (Either[RetrievalError, SemanticContext], RetrievalTiming) = {
    var embedNanos = 0L
    var searchNanos = 0L
    var searches = 0
    var queryCalls = 0
    val t0 = clockNanos()
    val r = run(
      q,
      (f: () => Either[RetrievalError, Vector[Float]]) => {
        val s = clockNanos(); val v = f(); embedNanos += clockNanos() - s; v
      },
      req => {
        val s = clockNanos()
        val v = retrieval.searchMeasured(req)
        searchNanos += clockNanos() - s
        searches += 1
        v.foreach(x => queryCalls += x.measurement.queryCalls)
        v.map(_.hits)
      }
    )
    val t = RetrievalTiming(
      embedMillis = embedNanos / 1000000L,
      searchMillis = searchNanos / 1000000L,
      totalMillis = (clockNanos() - t0) / 1000000L,
      searches = searches,
      queryCalls = queryCalls,
      ok = r.isRight,
      code = r.left.toOption.map(_.code)
    )
    recordTiming(t)
    (r, t)
  }

  def retrieve(q: SemanticQuery): Either[RetrievalError, SemanticContext] =
    retrieveMeasured(q)._1

  private def run(
      q: SemanticQuery,
      timedEmbed: (() => Either[RetrievalError, Vector[Float]]) => Either[
        RetrievalError,
        Vector[Float]
      ],
      search: SearchRequest => Either[RetrievalError, Vector[SearchHit]]
  ): Either[RetrievalError, SemanticContext] =
    for {
      probe <- (q.text.filter(_.trim.nonEmpty), q.filters.subjectId) match {
        case (Some(t), _) => Right(t)
        case (None, Some(s)) => Right(s)
        case _ => fail("QUERY_EMPTY", "a query needs text or a subjectId filter")
      }
      _ <-
        if (q.topK < 1 || q.topK > 100)
          fail("TOPK_OUT_OF_RANGE", s"topK ${q.topK} is outside 1..100")
        else if (q.charBudget < 1) fail("BUDGET_INVALID", "charBudget must be positive")
        else if (q.indexes.isEmpty) fail("NO_INDEX", "at least one index is required")
        else Right(())
      vector <- timedEmbed(() =>
        embedder
          .embed(Vector(probe), EmbedPurpose.Query)
          .left
          .map(e => RetrievalError(s"EMBEDDING_FAILED", s"${e.safeCode}: ${e.message}"))
          .flatMap(r =>
            EmbeddingChecks
              .check(embedder.descriptor, Vector(probe), r)
              .left
              .map(f => RetrievalError(f.code, f.detail))
              .map(_ => r.vectors.head)
          )
      )
      hits <- q.indexes.distinct.foldLeft[Either[RetrievalError, Vector[SearchHit]]](
        Right(Vector())
      ) { (acc, ix) =>
        acc.flatMap(v =>
          search(SearchRequest(ix, vector, embedder.descriptor, q.filters, q.topK)).map(v ++ _)
        )
      }
    } yield assemble(q, hits)

  private def assemble(q: SemanticQuery, all: Vector[SearchHit]): SemanticContext = {
    val ranked = all
      .sortWith((a, b) =>
        if (a.score != b.score) a.score > b.score else IdEncoding.compareUtf8(a.key, b.key) < 0
      )
      .take(q.topK)
    val dropped = scala.collection.mutable.TreeMap.empty[String, Int]
    def drop(code: String) = dropped(code) = dropped.getOrElse(code, 0) + 1
    var used = 0
    var full = false
    val items = Vector.newBuilder[SemanticContextItem]
    var rank = 0
    ranked.foreach { h =>
      retrieval.fetchText(h) match {
        case Left(e) => drop(e.code)
        case Right(doc) =>
          // NIT-5: documentType from the verified document's subject type and the index schema;
          // a hit whose stored documentType disagrees is dropped, never served.
          val verifiedType =
            schemas.find(_.name == h.index).flatMap(_.documentTypeOf(doc.subjectType))
          val (excerpt, cut) = SemanticContextRetriever.excerpt(doc.text, excerptChars)
          val len = excerpt.codePointCount(0, excerpt.length)
          if (!verifiedType.contains(h.documentType)) drop(DocumentTypeMismatch)
          else if (full || used + len > q.charBudget) { full = true; drop(Budget) }
          else {
            used += len
            rank += 1
            items += SemanticContextItem(
              rank = rank,
              index = h.index,
              vectorKey = h.key,
              parentSummaryId = doc.parentSummaryId.getOrElse(h.key),
              subjectType = doc.subjectType.wire,
              subjectId = doc.subjectId,
              windowLabel = doc.windowLabel,
              documentType = verifiedType.get,
              distance = h.distance,
              score = h.score,
              textS3Uri = h.textS3Uri,
              textHash = h.textHash,
              excerpt = excerpt,
              excerptTruncated = cut,
              evidenceIds =
                if (doc.evidenceIds.size <= maxListedEvidence) doc.evidenceIds else Vector.empty,
              evidenceRef = h.evidenceRef,
              evidenceCount = doc.evidenceIds.size,
              templateVersion = doc.templateVersion,
              graphRunId = doc.graphRunId,
              role = Role,
              trust = Trust
            )
          }
      }
    }
    val f = q.filters
    val kept = items.result()
    SemanticContext(
      schemaVersion = SchemaVersion,
      embeddingModel = embedder.descriptor.version,
      queryTextHash = q.text.filter(_.trim.nonEmpty).map(IdEncoding.textHash),
      subjectId = f.subjectId,
      indexes = q.indexes.distinct,
      filters = ContextFilters(
        f.subjectId,
        f.researcherId,
        f.communityId,
        f.windowLabel,
        f.yearRange.map(_._1),
        f.yearRange.map(_._2),
        f.topicIds,
        f.institutionIds,
        f.documentType,
        f.sourceDataset
      ),
      topK = q.topK,
      charBudget = q.charBudget,
      items = kept,
      dropped = dropped.toMap,
      // NIT-5: the graph runs of the items served, not of dropped hits.
      graphRunIds = IdEncoding.sortedDistinct(kept.map(_.graphRunId))
    )
  }
}

/**
 * The timing of one retrieval (review R-P8 MINOR-4): query-embedding millis, storage search millis
 * (summed over the indexes; `SemanticRetrieval.searchMeasured`), the whole call, the searches and
 * `QueryVectors` calls sent, and the error code when it failed. Measurements, never assertions of
 * performance.
 */
final case class RetrievalTiming(
    embedMillis: Long,
    searchMillis: Long,
    totalMillis: Long,
    searches: Int,
    queryCalls: Int,
    ok: Boolean,
    code: Option[String]
)

object SemanticContextRetriever {

  /** Timings kept per retriever instance (older ones are dropped). */
  val MaxTimings: Int = 10000

  /**
   * At most `max` code points of `text`, cut at the last whitespace when the text is longer (a hard
   * cut when there is none); the flag says whether the text was cut.
   */
  def excerpt(text: String, max: Int): (String, Boolean) = {
    val n = text.codePointCount(0, text.length)
    if (n <= max) (text, false)
    else {
      val hard = text.substring(0, text.offsetByCodePoints(0, max))
      val ws = hard.lastIndexWhere(Character.isWhitespace(_))
      ((if (ws > 0) hard.substring(0, ws) else hard), true)
    }
  }
}
