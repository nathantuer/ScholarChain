package scholarchain.core.model

import upickle.default.ReadWriter

/**
 * One occurrence of a supported external identifier in one source record (README Phase 4 job 3; D1
 * item (a), **approved 2026-11-12** with K1; CONTRACTS.md section 5.8; schema version 1). A
 * pre-entity-resolution, source-normalized record, one line per occurrence, so entity resolution
 * can group exact keys (DOI, arXiv, ORCID, OpenAlex, DBLP) across sources without the Hadoop stage
 * deciding anything.
 *
 * **K1:** there is no per-key group or conflict record. The record carries no score, verdict or
 * conflict field; entity resolution groups occurrences by (`namespace`, `value`) and decides
 * conflicts (P4-2). It introduces **no** stable-ID formula: `sourceWorkId` and `mentionId` are the
 * approved `sw1:` and `am1:` IDs, recomputed by validation.
 *
 * @param namespace
 *   a section 2 namespace key (`doi`, `arxiv`, `dblp`, `dblp-pid`, `openalex`, `orcid`).
 * @param value
 *   the identifier in its section 2 normal form (`normalize(namespace, value) == value`).
 * @param relation
 *   how the identifier relates to the carrying record.
 * @param source
 *   dataset source of the carrying record (never `SCHOLARCHAIN`).
 * @param sourceRecordId
 *   the carrying record's ID in the section 2.1 normal form of `source`.
 * @param sourceWorkId
 *   the `sw1:` ID of (`source`, `sourceRecordId`); null exactly for person records (v1: `ORCID`).
 * @param position
 *   1-based author position; set exactly for `AUTHOR_ID`.
 * @param mentionId
 *   the `am1:` ID of (`source`, `sourceRecordId`, `position`); set exactly for `AUTHOR_ID`.
 * @param fieldPath
 *   where the value sits in the source record (CONTRACTS.md section 5.6 convention, segments in
 *   `path-segment-v1`).
 * @param provenance
 *   the source's own provenance: `sourceType` = `source`, `sourceRecordIds` contains
 *   `sourceRecordId`.
 */
final case class ExactIdentifierOccurrence(
    schemaVersion: Int,
    namespace: String,
    value: String,
    relation: IdentifierRelation,
    source: SourceType,
    sourceRecordId: String,
    sourceWorkId: Option[String],
    position: Option[Int],
    mentionId: Option[String],
    fieldPath: String,
    provenance: Provenance
) derives ReadWriter

/** Person-record sources (D1 item (b)); v1 has ORCID only. */
object PersonRecordSources {
  val All: Set[SourceType] = Set(SourceType.Orcid)
  def contains(s: SourceType): Boolean = All.contains(s)
}
