package scholarchain.storage.embedding

import scholarchain.core.ids.{IdEncoding, IdKind, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{
  DocumentType,
  SemanticSummary,
  SourceType,
  SummarySubjectType,
  TimeWindow
}
import scholarchain.core.validation.GraphValidators.given
import scholarchain.core.validation.Validation
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.*

/** One table read for a unit: `LoadFile.path` as written and its `sha256` (section 16.2). */
final case class SourceRef(path: String, sha256: String)

/**
 * The extra metadata of a unit (section 16.2; names shared with rag, O9). `sourceDatasets`
 * (required, 1..8 sorted distinct `SourceType.manifestKey` values) means, per unit, the source
 * types of the unit's own provenance `sourceRecordIds` when it has any, otherwise the producing
 * run's datasets (R-D8-2 MINOR-4, ruling O10); rag fills it and counts the run-level fallbacks.
 */
final case class UnitMetadata(
    sourceDatasets: Vector[String],
    researcherId: Option[String] = None,
    communityId: Option[String] = None,
    topicIds: Vector[String] = Vector.empty,
    institutionIds: Vector[String] = Vector.empty,
    startResearcherId: Option[String] = None,
    endResearcherId: Option[String] = None,
    pathLength: Option[Int] = None,
    workId: Option[String] = None,
    year: Option[Int] = None,
    venueId: Option[String] = None,
    venueEdgeId: Option[String] = None,
    source: Option[String] = None
)

/**
 * One chunk of a parent summary (section 16.2, ruling O9 M1): `text` is the exact substring
 * `[startChar, endChar)` of the parent's `text` **as stored**, offsets in Unicode code points, no
 * normalization (R-D8-2 MINOR-2); `chunkId` = `StableIds.textUnit(entityId, sourceVersion,
 * documentType, Some(ordinal), textHash(text))` with `entityId` = the parent `ss1:`.
 */
final case class ChunkSpec(
    chunkId: String,
    entityId: String,
    sourceVersion: String,
    documentType: DocumentType,
    ordinal: Int,
    startChar: Int,
    endChar: Int,
    text: String
)

/**
 * One corpus unit (section 16.2): a core summary, its target index and `documentType` value, the
 * extra metadata, its chunks (empty: one `ss1:` vector; otherwise only the chunks get vectors and
 * the parent is stored as a document) and the source references.
 */
final case class CorpusUnit(
    summary: SemanticSummary,
    index: String,
    documentType: String,
    extra: UnitMetadata,
    chunks: Vector[ChunkSpec] = Vector.empty,
    sourceRefs: Vector[SourceRef] = Vector.empty
)

/** A unit rejected at plan time: one reason per root cause (section 16.2). */
final case class PlanRejection(summaryId: String, index: String, reason: String, detail: String) {
  def toJson: ujson.Obj = ujson.Obj(
    "detail" -> detail,
    "index" -> index,
    "reason" -> reason,
    "recordId" -> summaryId
  )
}

/** Pure helpers of section 16.2: code-point substrings, chunk IDs, document-type mapping. */
object Corpus {

  /** The chunk `DocumentType` of each summary subject (RAG.md §2; R-D8-2 NIT-9). */
  def chunkDocumentType(s: SummarySubjectType): DocumentType = s match {
    case SummarySubjectType.Researcher => DocumentType.ResearcherProfile
    case SummarySubjectType.Community => DocumentType.CommunityProfile
    case SummarySubjectType.Path => DocumentType.CollaborationPath
    case SummarySubjectType.Work => DocumentType.WorkMetadata
    case SummarySubjectType.Topic => DocumentType.TopicSummary
    case SummarySubjectType.Institution => DocumentType.InstitutionSummary
  }

  /** `text[start, end)` in code points, or None when the offsets are outside the text. */
  def codePointSlice(text: String, start: Int, end: Int): Option[String] = {
    val n = text.codePointCount(0, text.length)
    if (start < 0 || end > n || start >= end) None
    else {
      val a = text.offsetByCodePoints(0, start)
      val b = text.offsetByCodePoints(a, end - start)
      Some(text.substring(a, b))
    }
  }

  /** The recomputed `ch1:` of a spec (core formula; `textHash` of the chunk text). */
  def chunkId(c: ChunkSpec): Either[String, String] =
    StableIds.textUnit(
      c.entityId,
      c.sourceVersion,
      c.documentType,
      Some(c.ordinal),
      IdEncoding.textHash(c.text)
    )

  /** The recomputed `ss1:` of a summary (core formula). */
  def summaryId(s: SemanticSummary): Either[String, String] =
    TimeWindow
      .parse(s.windowLabel)
      .flatMap(w =>
        StableIds.semanticSummary(
          s.subjectType,
          s.subjectId,
          w.startYear,
          w.endYear,
          s.templateVersion,
          IdEncoding.textHash(s.text),
          s.evidenceIds
        )
      )

  /** `index|subjectType|subjectId|windowLabel|documentType|ordinal or -` (section 16.3). */
  def slot(index: String, s: SemanticSummary, documentType: String, ordinal: Option[Int]): String =
    Vector(
      index,
      s.subjectType.wire,
      s.subjectId,
      s.windowLabel,
      documentType,
      ordinal.fold("-")(_.toString)
    ).mkString("|")

  /** True for a `run1:` or a `run-<uuid>` label equal to `runId`. */
  def namesRun(snapshot: String, runId: String): Boolean =
    snapshot == runId || RunIds.snapshotLabel(runId).contains(snapshot)

  private val Sha256Pattern = "^[0-9a-f]{64}$".r

  /**
   * The unit-level reasons of section 16.2, in order (first wins): `INVALID_RECORD`,
   * `CORPUS_RUN_MISMATCH`, `UNKNOWN_INDEX`, `SUBJECT_NOT_IN_INDEX`, `WRONG_DOCUMENT_TYPE`,
   * `WINDOW_INVALID`, `MISSING_SOURCE_DATASETS`, `INVALID_EXTRA`, `MISSING_SOURCE_REFERENCE`, then
   * per chunk `WRONG_DOCUMENT_TYPE` (NIT-9), `INVALID_CHUNK_ID`, `CHUNK_NOT_IN_PARENT`.
   */
  def validateUnit(
      u: CorpusUnit,
      schemas: Vector[IndexSchema],
      graphRunId: String,
      corpusRunId: String
  ): Either[(String, String), IndexSchema] = {
    val s = u.summary
    def fail(c: String, d: String) = Left(c -> d)
    def ok = Right(())
    for {
      _ <- Validation
        .validate(s)
        .left
        .map(es => "INVALID_RECORD" -> es.map(_.toString).mkString("; ").take(500))
      _ <- summaryId(s) match {
        case Right(id) if id == s.summaryId => ok
        case Right(_) => fail("INVALID_RECORD", "summaryId differs from the recomputed ss1:")
        case Left(e) => fail("INVALID_RECORD", e)
      }
      _ <-
        if (s.provenance.runId == graphRunId) ok
        else if (s.provenance.runId != corpusRunId)
          fail(
            "CORPUS_RUN_MISMATCH",
            "provenance.runId is neither the graph run nor the corpus run"
          )
        else if (s.provenance.upstreamSnapshots.exists(x => namesRun(x.snapshot, graphRunId))) ok
        else fail("CORPUS_RUN_MISMATCH", "upstreamSnapshots do not name the graph run")
      schema <- schemas.find(_.name == u.index).toRight("UNKNOWN_INDEX" -> s"no index ${u.index}")
      dt <- schema
        .documentTypeOf(s.subjectType)
        .toRight("SUBJECT_NOT_IN_INDEX" -> s"${s.subjectType.wire} is not held by ${u.index}")
      _ <-
        if (u.documentType == dt) ok
        else fail("WRONG_DOCUMENT_TYPE", s"documentType is not $dt for ${s.subjectType.wire}")
      _ <- TimeWindow.parse(s.windowLabel).left.map(e => "WINDOW_INVALID" -> e)
      _ <-
        if (u.extra.sourceDatasets.isEmpty)
          fail("MISSING_SOURCE_DATASETS", "sourceDatasets is empty")
        else ok
      _ <- extraErrors(u, schema).headOption.fold(ok)(d => fail("INVALID_EXTRA", d))
      _ <-
        if (u.sourceRefs.isEmpty) fail("MISSING_SOURCE_REFERENCE", "no source reference")
        else
          u.sourceRefs
            .find(r => S3Uri.parse(r.path).isLeft || !Sha256Pattern.matches(r.sha256)) match {
            case Some(_) => fail("MISSING_SOURCE_REFERENCE", "a source reference is malformed")
            case None => ok
          }
      _ <- chunkErrors(u).fold(ok)(Left(_))
    } yield schema
  }

  private def extraErrors(u: CorpusUnit, schema: IndexSchema): Vector[String] = {
    val x = u.extra
    val s = u.summary
    def kinds(id: String, ks: Set[IdKind]) = StableIds.validateAny(ks, id).isRight
    def anyId(id: String) = StableIds.kindOf(id).isDefined
    val researcherKinds = StableIds.ResearcherKinds
    Vector(
      Option.when(!VectorValidator.sourceDatasetsOk(Some(MetadataValue.StrList(x.sourceDatasets))))(
        "sourceDatasets must be 1..8 sorted distinct dataset manifest keys"
      ),
      Option.when(x.topicIds.size > IndexSchemas.MaxTopicIds)("more than 5 topicIds"),
      Option.when(x.institutionIds.size > IndexSchemas.MaxInstitutionIds)(
        "more than 3 institutionIds"
      ),
      Option.when(!(x.topicIds ++ x.institutionIds).forall(anyId))(
        "a topic or institution ID is not a stable ID"
      ),
      Option.when(x.topicIds != IdEncoding.sortedDistinct(x.topicIds))(
        "topicIds not sorted distinct"
      ),
      Option.when(x.institutionIds != IdEncoding.sortedDistinct(x.institutionIds))(
        "institutionIds not sorted distinct"
      ),
      x.researcherId.flatMap(r =>
        if (!kinds(r, researcherKinds)) Some("researcherId is not a researcher ID")
        else if (s.subjectType == SummarySubjectType.Researcher && r != s.subjectId)
          Some("researcherId differs from the subject")
        else None
      ),
      x.communityId.flatMap(c =>
        Option.when(!kinds(c, researcherKinds))("communityId is not a community ID")
      ),
      x.startResearcherId.flatMap(r =>
        Option.when(!kinds(r, researcherKinds))("startResearcherId is invalid")
      ),
      x.endResearcherId.flatMap(r =>
        Option.when(!kinds(r, researcherKinds))("endResearcherId is invalid")
      ),
      x.pathLength.flatMap(n => Option.when(n < 1)("pathLength < 1")),
      x.year.flatMap(y => Option.when(y < 1000 || y > 9999)("year outside 1000..9999")),
      x.workId.flatMap(w => Option.when(w != s.subjectId)("workId differs from the subject")),
      x.venueId.flatMap(v => Option.when(!anyId(v))("venueId is not a stable ID")),
      x.venueEdgeId.flatMap(v => Option.when(!anyId(v))("venueEdgeId is not a stable ID")),
      x.source.flatMap(v =>
        Option.when(SourceType.fromWire(v).isEmpty)("source is not a SourceType")
      ),
      // R-D8-2 NIT-5: a topic or institution unit lists exactly its subject (filled when empty).
      Option.when(
        s.subjectType == SummarySubjectType.Topic && x.topicIds.nonEmpty && x.topicIds != Vector(
          s.subjectId
        )
      )("a topic unit's topicIds must be [subject]"),
      Option.when(
        s.subjectType == SummarySubjectType.Institution && x.institutionIds.nonEmpty &&
          x.institutionIds != Vector(s.subjectId)
      )("an institution unit's institutionIds must be [subject]"),
      Option.when(schema.name.isEmpty)("index name is empty")
    ).flatten
  }

  private def chunkErrors(u: CorpusUnit): Option[(String, String)] = {
    val s = u.summary
    val want = chunkDocumentType(s.subjectType)
    val cs = u.chunks
    val ordered =
      cs.zip(cs.drop(1)).forall((a, b) => b.ordinal > a.ordinal && b.startChar > a.startChar)
    cs.iterator
      .map { c =>
        if (c.documentType != want)
          Some(
            "WRONG_DOCUMENT_TYPE" -> s"chunk ${c.ordinal}: ${c.documentType.wire} is not ${want.wire}"
          )
        else if (c.entityId != s.summaryId)
          Some("INVALID_CHUNK_ID" -> s"chunk ${c.ordinal}: entityId is not the parent ss1:")
        else if (!chunkId(c).contains(c.chunkId))
          Some(
            "INVALID_CHUNK_ID" -> s"chunk ${c.ordinal}: chunkId differs from the recomputed ch1:"
          )
        else if (!codePointSlice(s.text, c.startChar, c.endChar).contains(c.text))
          Some(
            "CHUNK_NOT_IN_PARENT" -> s"chunk ${c.ordinal}: text is not parent[${c.startChar}, ${c.endChar})"
          )
        else None
      }
      .collectFirst { case Some(e) => e }
      .orElse(
        Option.when(cs.nonEmpty && (cs.head.ordinal != 0 || !ordered))(
          "CHUNK_NOT_IN_PARENT" -> "ordinals must start at 0 and ordinals and starts strictly increase"
        )
      )
  }

  /**
   * The complete section 16.6 metadata of one vector. `runId` is the graph run; `textS3Uri` the
   * document of the embedded text (summary or chunk document); `evidenceRef` the summary document
   * (which holds the evidence IDs).
   */
  def metadata(
      u: CorpusUnit,
      schema: IndexSchema,
      graphRunId: String,
      ingestRunId: String,
      modelVersion: String,
      textS3Uri: String,
      summaryDocUri: String,
      text: String,
      chunk: Option[ChunkSpec]
  ): Either[String, Map[String, MetadataValue]] = {
    import MetadataValue.*
    val s = u.summary
    val x = u.extra
    for {
      w <- TimeWindow.parse(s.windowLabel)
      dt <- schema.documentTypeOf(s.subjectType).toRight("subject not in index")
    } yield {
      def opt(k: String, v: Option[MetadataValue]) = v.map(k -> _).toMap
      def list(k: String, xs: Vector[String]) = if (xs.isEmpty) Map.empty else Map(k -> StrList(xs))
      val topics =
        if (s.subjectType == SummarySubjectType.Topic) Vector(s.subjectId) else x.topicIds
      val institutions =
        if (s.subjectType == SummarySubjectType.Institution) Vector(s.subjectId)
        else x.institutionIds
      Map(
        "documentType" -> Str(dt),
        "subjectId" -> Str(s.subjectId),
        "windowLabel" -> Str(w.label),
        "windowStartYear" -> Num(w.startYear.toDouble),
        "windowEndYear" -> Num(w.endYear.toDouble),
        "runId" -> Str(graphRunId),
        "embeddingModel" -> Str(modelVersion),
        "sourceDatasets" -> StrList(x.sourceDatasets),
        "textS3Uri" -> Str(textS3Uri),
        "textHash" -> Str(VectorMetadataBuilder.textHash(text)),
        "evidenceRef" -> Str(summaryDocUri),
        "evidenceCount" -> Num(s.evidenceIds.size.toDouble),
        "templateVersion" -> Str(s.templateVersion),
        "ingestRunId" -> Str(ingestRunId)
      ) ++ opt("researcherId", x.researcherId.map(Str(_))) ++
        opt("communityId", x.communityId.map(Str(_))) ++
        list("topicIds", topics) ++ list("institutionIds", institutions) ++
        opt("startResearcherId", x.startResearcherId.map(Str(_))) ++
        opt("endResearcherId", x.endResearcherId.map(Str(_))) ++
        opt("pathLength", x.pathLength.map(n => Num(n.toDouble))) ++
        opt("workId", x.workId.map(Str(_))) ++
        opt("year", x.year.map(n => Num(n.toDouble))) ++
        opt("venueId", x.venueId.map(Str(_))) ++
        opt("venueEdgeId", x.venueEdgeId.map(Str(_))) ++
        opt("source", x.source.map(Str(_))) ++
        chunk.fold(Map.empty[String, MetadataValue])(c =>
          Map(
            "parentSummaryId" -> Str(s.summaryId),
            "ordinal" -> Num(c.ordinal.toDouble),
            "chunkCount" -> Num(u.chunks.size.toDouble)
          )
        )
    }
  }
}

/** The documents in ordinary S3 (sections 5.4, 16.3). */
object SemanticDocuments {

  val ChunkDocFormat: String = "scholarchain-chunk-doc/v1"

  /** The summary document: the canonical JSON of the summary (as Phase 7). */
  def summaryBytes(s: SemanticSummary): Array[Byte] = Json.canonical(s).getBytes("UTF-8")

  /** The chunk document: text, every `ch1:` input, offsets, parent and `evidenceRef`. */
  def chunkJson(c: ChunkSpec, parent: SemanticSummary, evidenceRef: String): ujson.Obj =
    ujson.Obj(
      "chunkId" -> c.chunkId,
      "documentType" -> c.documentType.wire,
      "endChar" -> c.endChar,
      "entityId" -> c.entityId,
      "evidenceRef" -> evidenceRef,
      "format" -> ChunkDocFormat,
      "ordinal" -> c.ordinal,
      "parentSummaryId" -> parent.summaryId,
      "sourceVersion" -> c.sourceVersion,
      "startChar" -> c.startChar,
      "templateVersion" -> parent.templateVersion,
      "text" -> c.text,
      "textHash" -> IdEncoding.textHash(c.text),
      "windowLabel" -> parent.windowLabel
    )

  def chunkBytes(c: ChunkSpec, parent: SemanticSummary, evidenceRef: String): Array[Byte] =
    (Json.canonical[ujson.Value](chunkJson(c, parent, evidenceRef))).getBytes("UTF-8")
}
