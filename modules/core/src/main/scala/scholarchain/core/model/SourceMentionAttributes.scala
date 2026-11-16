package scholarchain.core.model

import upickle.default.ReadWriter

/**
 * Source fields of one author position that [[AuthorMention]] does not hold (D1 item (g),
 * **approved 2026-11-12**; mirrors P4-l; CONTRACTS.md section 5.11; schema version 1). A
 * pre-entity-resolution, source-normalized record keyed by `mentionId`, written next to the
 * source's author mentions. It introduces **no** stable-ID formula: `mentionId` is the approved
 * `am1:` ID, recomputed by validation.
 *
 * @param mentionId
 *   `am1:` ID of (`source`, `sourceRecordId`, `position`).
 * @param sourceRecordId
 *   the work's record ID in the section 2.1 normal form of `source`.
 * @param position
 *   1-based author position.
 * @param workId
 *   the work ID (`w1:` or `wf1:`) of the source's `WorkRecord` for the same record.
 * @param givenName
 *   the source's given name; null when absent.
 * @param familyName
 *   the source's family name; null when absent.
 * @param sourceDisplayName
 *   a second display name the source gives (OpenAlex: `author.display_name` beside
 *   `raw_author_name`); null when absent.
 * @param positionLabel
 *   the source's position label, verbatim (OpenAlex `author_position`, Crossref `sequence`); null
 *   when absent.
 * @param affiliationTexts
 *   affiliation strings without an ID, source order; may be empty.
 * @param orcidAuthenticated
 *   Crossref `authenticated-orcid`; null when absent.
 */
final case class SourceMentionAttributes(
    mentionId: String,
    schemaVersion: Int,
    source: SourceType,
    sourceRecordId: String,
    position: Int,
    workId: String,
    givenName: Option[String],
    familyName: Option[String],
    sourceDisplayName: Option[String],
    positionLabel: Option[String],
    affiliationTexts: Vector[String],
    orcidAuthenticated: Option[Boolean],
    provenance: Provenance
) derives ReadWriter
