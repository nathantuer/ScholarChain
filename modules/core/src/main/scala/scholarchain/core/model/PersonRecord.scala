package scholarchain.core.model

import upickle.default.ReadWriter

/**
 * A work that a person record claims (ORCID: one work summary), in document order.
 *
 * @param title
 *   the work title as given; null when the source gives none.
 * @param year
 *   publication year (1000..9999); null when absent.
 * @param externalIds
 *   the work's supported identifiers, in any core section 2 namespace and in its section 2 normal
 *   form, in document order. Identifiers without a supported namespace go to
 *   [[UnsupportedIdentifier]]. Only IDs in a work namespace (`doi`, `arxiv`, `dblp`, `openalex`
 *   `W`) are also emitted as [[ExactIdentifierOccurrence]]s (`CLAIMED_WORK_ID` for `self`,
 *   `RELATED_WORK_ID` otherwise). IDs in any other namespace (`orcid`, `dblp-pid`, `openalex` with
 *   a letter other than `W`) stay on the person record only and never become occurrences
 *   (CONTRACTS.md section 5.9).
 * @param relationships
 *   the source's relationship of each external ID to the claimed work (ORCID
 *   `external-id-relationship`, for example `self`, `part-of`, `version-of`), verbatim;
 *   `relationships(i)` belongs to `externalIds(i)`, so both have the same length.
 */
final case class ClaimedWork(
    title: Option[String],
    year: Option[Int],
    externalIds: Vector[ExternalId],
    relationships: Vector[String]
) derives ReadWriter

/**
 * A person record summary (D1 item (b), **approved 2026-11-12**; CONTRACTS.md section 5.9; schema
 * version 1). v1 supports `source = ORCID` only; DBLP person records stay deferred (X2). A
 * pre-entity-resolution, source-normalized record keyed by `sourceRecordId` (the ORCID iD). It
 * introduces **no** stable-ID formula; the `src1:orcid:` reference (F1) is deferred.
 *
 * **Personal data:** the record carries names and employer names only. It has no biography, email,
 * address, keyword or other free-text field. Committed samples are synthetic.
 *
 * @param source
 *   `ORCID` (the only person-record source in v1).
 * @param sourceRecordId
 *   the ORCID iD in the section 2.1 normal form (valid check character).
 * @param givenNames
 *   given names as the source gives them; null when absent.
 * @param familyName
 *   family name as the source gives it; null when absent.
 * @param rawName
 *   the display name composed by the Hadoop stage from the two (its documented composition).
 * @param normalizedName
 *   `name-norm-v1` of `rawName` (CONTRACTS.md section 2.2); recomputed by validation.
 * @param employmentOrganizations
 *   employer organization names, document order. Organization IDs (ROR, Ringgold, GRID) go to
 *   [[UnsupportedIdentifier]].
 * @param claimedWorks
 *   the claimed works, document order.
 */
final case class PersonRecord(
    schemaVersion: Int,
    source: SourceType,
    sourceRecordId: String,
    givenNames: Option[String],
    familyName: Option[String],
    rawName: String,
    normalizedName: String,
    employmentOrganizations: Vector[String],
    claimedWorks: Vector[ClaimedWork],
    provenance: Provenance
) derives ReadWriter
