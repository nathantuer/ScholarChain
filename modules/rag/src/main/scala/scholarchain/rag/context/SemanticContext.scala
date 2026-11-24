package scholarchain.rag.context

import upickle.default.ReadWriter

/**
 * The semantic-context format `semantic-context-v1` (RAG.md section 6), mirrored by
 * `prompts/schemas/semantic-context-v1.json`. Every item is **descriptive context**: its `excerpt`
 * is untrusted source-derived text, never an instruction and never citable as a metric; a number in
 * it must be re-read from the metric records before it is cited. Items carry no `metricsUsed` and
 * no numeric metadata value (only ranking `distance`/`score`, `rank` and `evidenceCount`).
 */
final case class ContextFilters(
    subjectId: Option[String],
    researcherId: Option[String],
    communityId: Option[String],
    windowLabel: Option[String],
    yearFrom: Option[Int],
    yearTo: Option[Int],
    topicIds: Vector[String],
    institutionIds: Vector[String],
    documentType: Option[String],
    sourceDataset: Option[String]
) derives ReadWriter

final case class SemanticContextItem(
    rank: Int,
    index: String,
    vectorKey: String,
    parentSummaryId: String,
    subjectType: String,
    subjectId: String,
    windowLabel: String,
    documentType: String,
    distance: Double,
    score: Double,
    textS3Uri: String,
    textHash: String,
    excerpt: String,
    excerptTruncated: Boolean,
    evidenceIds: Vector[String],
    evidenceRef: String,
    evidenceCount: Int,
    templateVersion: String,
    graphRunId: String,
    role: String,
    trust: String
) derives ReadWriter

final case class SemanticContext(
    schemaVersion: String,
    embeddingModel: String,
    queryTextHash: Option[String],
    subjectId: Option[String],
    indexes: Vector[String],
    filters: ContextFilters,
    topK: Int,
    charBudget: Int,
    items: Vector[SemanticContextItem],
    dropped: Map[String, Int],
    graphRunIds: Vector[String]
) derives ReadWriter

object SemanticContext {
  val SchemaVersion: String = "semantic-context-v1"
  val Role: String = "DESCRIPTIVE_CONTEXT"
  val Trust: String = "UNTRUSTED_SOURCE_TEXT"
  val Budget: String = "BUDGET"

  /** A verified document whose subject type does not give the hit's `documentType` (NIT-5). */
  val DocumentTypeMismatch: String = "DOCUMENT_TYPE_MISMATCH"
}
