package scholarchain.core.model

import upickle.default.ReadWriter

/**
 * An external identifier that a source record carries but that core cannot accept as an
 * [[ExternalId]], preserved as an opaque, labelled value and reported, never silently dropped
 * (Phase 4 proposal, P4-3; CONTRACTS.md section 5.6; schema version 1). Written by Hadoop job 2
 * (external source normalization) and job 3 (identifier extraction) next to the records they
 * normalize; the carrying record is kept.
 *
 * The value is **opaque**: it is never normalized, never an input of any stable ID, never a block
 * key, match key or match-candidate feature, and never resolved against an external service. The
 * record has no stable ID; its file key is `RecordKeys.unsupportedIdentifier` (`<sourceRecordId>
 * <fieldPath>`).
 *
 * @param source
 *   dataset source of the carrying record (never `SCHOLARCHAIN`).
 * @param sourceRecordId
 *   the carrying record's ID in the section 2.1 normal form of `source`.
 * @param fieldPath
 *   where the value sits in the source record: the source's field names joined with `.`, with a
 *   0-based `[i]` for each array element (for example `ids.mag`, `alternative-id[1]`,
 *   `external-ids.external-id[2].external-id-value`). It locates exactly one value. No whitespace.
 * @param rawNamespace
 *   the namespace label exactly as the source gives it (for example `mag`, `other-id`, `CorpusId`);
 *   when the source gives no label, the field name that holds the value (for example
 *   `alternative-id`).
 * @param rawValue
 *   the value exactly as read, never normalized (a JSON number is written as its JSON text).
 * @param reason
 *   why it is not an `ExternalId`.
 * @param coreNamespace
 *   for `INVALID_FOR_NAMESPACE`, the section 2 namespace key the label maps to; null otherwise.
 */
final case class UnsupportedIdentifier(
    schemaVersion: Int,
    source: SourceType,
    sourceRecordId: String,
    fieldPath: String,
    rawNamespace: String,
    rawValue: String,
    reason: UnsupportedIdentifierReason,
    coreNamespace: Option[String],
    provenance: Provenance
) derives ReadWriter
