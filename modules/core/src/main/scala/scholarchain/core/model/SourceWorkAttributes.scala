package scholarchain.core.model

import upickle.default.ReadWriter

/**
 * Source attributes of one work record as read from one source, which no other core record carries
 * (Phase 4 item P4-l, **approved 2026-11-08 (P4-l)**; CONTRACTS.md section 5.7; schema version 1).
 * A pre-entity-resolution, source-normalized record written next to the source's [[WorkRecord]]
 * (for DBLP, by Hadoop job 1). It is keyed by the source work ID `sw1:` (approved formula,
 * CONTRACTS.md section 3.5); it introduces **no** stable-ID formula.
 *
 * It carries bibliographic metadata only. It has no abstract field and no other free-text field
 * beyond the venue name: abstracts are referenced through `WorkRecord.abstractTextRef` (section
 * 5.4), never copied. It derives nothing: no venue ID (`WorkRecord.venueId` stays null for DBLP; no
 * `vn1:dblp:` rule exists), no DOI or arXiv ID (those stay on the `WorkRecord`).
 *
 * @param sourceWorkId
 *   `sw1:` ID of (`source`, `sourceRecordId`); recomputed by validation.
 * @param source
 *   dataset source (never `SCHOLARCHAIN`).
 * @param sourceRecordId
 *   the work's record ID in the section 2.1 normal form of `source`.
 * @param workId
 *   the work ID (`w1:` or `wf1:`) of the source's `WorkRecord` for the same record.
 * @param recordType
 *   the source's own record type, as a string (DBLP: the record element name, for example `article`
 *   or `inproceedings`). Not an enum: core does not restrict the source's vocabulary.
 * @param links
 *   every electronic-edition link of the record (DBLP: each `ee`), in document order, trimmed and
 *   otherwise unmodified; duplicates kept. Includes the links whose DOI or arXiv ID the
 *   `WorkRecord` already holds. May be empty.
 * @param url
 *   the source's own location of the record (DBLP: `url`, which may be a relative path, for example
 *   `db/conf/example/example2024.html#CarberryS24`), as given; null when absent.
 * @param venueText
 *   the venue name text as given (DBLP: `journal`, or `booktitle` when there is no `journal`); null
 *   when absent. Never a venue ID.
 * @param crossrefKey
 *   the record this one is part of (DBLP: `crossref`): in the section 2.1 DBLP normal form when it
 *   is a DBLP key, otherwise as given; null when absent.
 * @param publtype
 *   the source's publication subtype (DBLP: `@publtype`, for example `informal`), as given; null
 *   when absent.
 * @param sourceModified
 *   the source's last-modified date of the record (DBLP: `@mdate`), ISO-8601 `YYYY-MM-DD`; null
 *   when absent.
 * @param provenance
 *   the source's own provenance (like [[WorkRecord]]): `sourceType` = `source`, `sourceRecordIds`
 *   contains `sourceRecordId`.
 */
final case class SourceWorkAttributes(
    sourceWorkId: String,
    schemaVersion: Int,
    source: SourceType,
    sourceRecordId: String,
    workId: String,
    recordType: String,
    links: Vector[String],
    url: Option[String],
    venueText: Option[String],
    crossrefKey: Option[String],
    publtype: Option[String],
    sourceModified: Option[String],
    provenance: Provenance
) derives ReadWriter
