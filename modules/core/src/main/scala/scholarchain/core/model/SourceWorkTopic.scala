package scholarchain.core.model

import upickle.default.ReadWriter

/**
 * One topic link of one source work record (D1 item (c), **approved 2026-11-12**; CONTRACTS.md
 * section 5.10; schema version 1): OpenAlex `topics[]` and `primary_topic`, Crossref `subject[]`. A
 * pre-entity-resolution, source-normalized record keyed by `<sourceWorkId> <fieldPath>`. It
 * introduces **no** stable-ID formula.
 *
 * @param sourceWorkId
 *   the `sw1:` ID of (`source`, `sourceRecordId`); recomputed by validation.
 * @param workId
 *   the work ID (`w1:` or `wf1:`) of the source's `WorkRecord` for the same record.
 * @param fieldPath
 *   where the link sits (for example `topics[2]`, `primary_topic`, `subject[0]`; CONTRACTS.md
 *   section 5.6 convention).
 * @param topicId
 *   `tp1:` or `tpf1:`; null when the source gives a label without a topic ID (Crossref `subject`).
 * @param label
 *   the source's topic label, non-blank.
 * @param sourceScore
 *   the source's own relevance value (OpenAlex `score`), finite; null when absent. Not a
 *   ScholarChain score, threshold or decision.
 */
final case class SourceWorkTopic(
    sourceWorkId: String,
    schemaVersion: Int,
    source: SourceType,
    sourceRecordId: String,
    workId: String,
    fieldPath: String,
    topicId: Option[String],
    label: String,
    sourceScore: Option[Double],
    provenance: Provenance
) derives ReadWriter
