package scholarchain.storage.vectors

import scholarchain.core.model.SummarySubjectType

/** Declared type of one metadata key (section 5.2). */
enum KeyType {
  case Str
  case Num
  case StrList(maxElements: Int)

  /** Whether `v` has this type (a list also checks its element count). */
  def accepts(v: MetadataValue): Boolean = (this, v) match {
    case (Str, MetadataValue.Str(_)) => true
    case (Num, MetadataValue.Num(_)) => true
    case (StrList(n), MetadataValue.StrList(xs)) => xs.size <= n
    case _ => false
  }
}

/**
 * One of the five README indexes (STORAGE.md sections 5.2 and 16.6, README :1404-1408): its
 * immutable [[IndexSpec]], the primary `SemanticSummary` subject and its `documentType` value
 * (`subject`, `documentType`: kept for Phase 7 callers, M7), further subjects with their own
 * `documentType` (`extraSubjects`; Phase 8: `INSTITUTION` on `topic-institution-summary-v1`), and
 * every metadata key it may carry with its type. Keys in `spec.nonFilterableKeys` are
 * non-filterable; every other declared key is filterable. Each `documentType` maps to exactly one
 * subject type.
 */
final case class IndexSchema(
    spec: IndexSpec,
    documentType: String,
    subject: SummarySubjectType,
    keys: Map[String, KeyType],
    extraSubjects: Vector[(SummarySubjectType, String)] = Vector.empty
) {
  def name: String = spec.name

  /** Declared keys that a filter may name (every declared key that is not non-filterable). */
  def filterableKeys: Set[String] = keys.keySet -- spec.nonFilterableKeys.toSet

  /** Every (subject, documentType) of the index, primary first. */
  def subjectDocumentTypes: Vector[(SummarySubjectType, String)] =
    (subject -> documentType) +: extraSubjects

  /** Every subject the index holds (section 16.6), primary first. */
  def subjects: Vector[SummarySubjectType] = subjectDocumentTypes.map(_._1)

  /** Every `documentType` value of the index. */
  def documentTypes: Vector[String] = subjectDocumentTypes.map(_._2)

  def documentTypeOf(s: SummarySubjectType): Option[String] =
    subjectDocumentTypes.collectFirst { case (x, d) if x == s => d }

  /** The subject type a `documentType` value names on this index. */
  def subjectOf(documentType: String): Option[SummarySubjectType] =
    subjectDocumentTypes.collectFirst { case (x, d) if d == documentType => x }
}

/**
 * The five indexes (section 5.2). The dimension is not a constant: it is a validated value (1 to
 * 4,096 `[V9]`) that Phase 8's embedding model fixes; every index of one load uses the same one.
 * Distance metric `cosine`, data type `float32`. `paper-abstract-v1` has the eighth non-filterable
 * key `venueEdgeId` (section 16.6). Infra-engineer copies [[IndexSpec]] values from here into
 * Terraform.
 */
object IndexSchemas {

  val ResearcherProfile = "researcher-profile-v1"
  val CollaborationCommunity = "collaboration-community-v1"
  val PaperAbstract = "paper-abstract-v1"
  val CollaborationPath = "collaboration-path-v1"
  val TopicInstitutionSummary = "topic-institution-summary-v1"

  /**
   * The seven non-filterable keys of every index (section 16.6; Phase 7 had six, with
   * `embeddingModel`, which is filterable since Phase 8 so that every query can filter on it).
   */
  val CommonNonFilterable: Vector[String] = Vector(
    "chunkCount",
    "evidenceCount",
    "evidenceRef",
    "ingestRunId",
    "templateVersion",
    "textHash",
    "textS3Uri"
  )

  /** Keys every vector must carry (sections 5.3 and 16.6, A9). */
  val RequiredKeys: Vector[String] = Vector(
    "documentType",
    "subjectId",
    "windowLabel",
    "windowStartYear",
    "windowEndYear",
    "runId",
    "embeddingModel",
    "sourceDatasets",
    "textS3Uri",
    "textHash",
    "evidenceRef",
    "evidenceCount",
    "templateVersion",
    "ingestRunId"
  )

  /** Keys that chunk vectors (`ch1:` keys) carry and summary vectors (`ss1:`) never do. */
  val ChunkKeys: Vector[String] = Vector("parentSummaryId", "ordinal")

  val MaxSourceDatasets: Int = 8

  private val common: Map[String, KeyType] = Map(
    "documentType" -> KeyType.Str,
    "subjectId" -> KeyType.Str,
    "windowLabel" -> KeyType.Str,
    "windowStartYear" -> KeyType.Num,
    "windowEndYear" -> KeyType.Num,
    "runId" -> KeyType.Str,
    "textS3Uri" -> KeyType.Str,
    "textHash" -> KeyType.Str,
    "evidenceRef" -> KeyType.Str,
    "evidenceCount" -> KeyType.Num,
    "embeddingModel" -> KeyType.Str,
    "templateVersion" -> KeyType.Str,
    "sourceDatasets" -> KeyType.StrList(MaxSourceDatasets),
    "ingestRunId" -> KeyType.Str,
    "chunkCount" -> KeyType.Num,
    "parentSummaryId" -> KeyType.Str,
    "ordinal" -> KeyType.Num
  )

  val MaxTopicIds: Int = 5
  val MaxInstitutionIds: Int = 3

  /** The five schemas for `dimension`, or why the dimension is not valid. */
  def all(dimension: Int): Either[String, Vector[IndexSchema]] =
    if (dimension < 1 || dimension > IndexSpec.MaxDimension)
      Left(s"dimension $dimension is outside 1..${IndexSpec.MaxDimension}")
    else {
      def spec(name: String, extraNonFilterable: Vector[String] = Vector.empty) =
        IndexSpec(
          name,
          dimension,
          DistanceMetric.Cosine,
          IndexSpec.Float32,
          (CommonNonFilterable ++ extraNonFilterable).sorted
        )
      Right(
        Vector(
          IndexSchema(
            spec(ResearcherProfile),
            "researcher-profile",
            SummarySubjectType.Researcher,
            common ++ Map(
              "researcherId" -> KeyType.Str,
              "communityId" -> KeyType.Str,
              "topicIds" -> KeyType.StrList(MaxTopicIds),
              "institutionIds" -> KeyType.StrList(MaxInstitutionIds)
            )
          ),
          IndexSchema(
            spec(CollaborationCommunity),
            "collaboration-community",
            SummarySubjectType.Community,
            common ++ Map("communityId" -> KeyType.Str)
          ),
          IndexSchema(
            spec(PaperAbstract, Vector("venueEdgeId")),
            "paper-abstract",
            SummarySubjectType.Work,
            common ++ Map(
              "workId" -> KeyType.Str,
              "year" -> KeyType.Num,
              "venueId" -> KeyType.Str,
              "venueEdgeId" -> KeyType.Str,
              "topicIds" -> KeyType.StrList(MaxTopicIds),
              "source" -> KeyType.Str
            )
          ),
          IndexSchema(
            spec(CollaborationPath),
            "collaboration-path",
            SummarySubjectType.Path,
            common ++ Map(
              "startResearcherId" -> KeyType.Str,
              "endResearcherId" -> KeyType.Str,
              "pathLength" -> KeyType.Num
            )
          ),
          IndexSchema(
            spec(TopicInstitutionSummary),
            "topic-summary",
            SummarySubjectType.Topic,
            common ++ Map(
              "topicIds" -> KeyType.StrList(MaxTopicIds),
              "institutionIds" -> KeyType.StrList(MaxInstitutionIds)
            ),
            Vector(SummarySubjectType.Institution -> "institution-summary")
          )
        )
      )
    }

  /** The schema that holds summaries of `subject` (primary or extra subject). */
  def forSubject(
      schemas: Vector[IndexSchema],
      subject: SummarySubjectType
  ): Option[IndexSchema] = schemas.find(_.subjects.contains(subject))

  /**
   * The fields of `live` that differ from `expected` (empty when equal): `dimension`, `metric`,
   * `dataType`, `nonFilterableKeys` (compared sorted) and `name` (section 5.2,
   * `INDEX_SPEC_MISMATCH`).
   */
  def differences(expected: IndexSpec, live: IndexSpec): Vector[String] = {
    val e = IndexSpec.normalized(expected)
    val l = IndexSpec.normalized(live)
    Vector(
      Option.when(e.name != l.name)(s"name: expected ${e.name}, live ${l.name}"),
      Option.when(e.dimension != l.dimension)(
        s"dimension: expected ${e.dimension}, live ${l.dimension}"
      ),
      Option.when(e.metric != l.metric)(
        s"metric: expected ${e.metric.wire}, live ${l.metric.wire}"
      ),
      Option.when(e.dataType != l.dataType)(
        s"dataType: expected ${e.dataType}, live ${l.dataType}"
      ),
      Option.when(e.nonFilterableKeys != l.nonFilterableKeys)(
        s"nonFilterableKeys: expected ${e.nonFilterableKeys.mkString(",")}, live ${l.nonFilterableKeys
            .mkString(",")}"
      )
    ).flatten
  }
}
