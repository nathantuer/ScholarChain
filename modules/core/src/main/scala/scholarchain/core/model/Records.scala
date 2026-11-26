package scholarchain.core.model

import upickle.default.ReadWriter

/**
 * ScholarChain domain records, wire schema version 1 (CONTRACTS.md section 5). Every record carries
 * `schemaVersion` and a [[Provenance]] that meets shared contract S4. JSON conventions are fixed in
 * CONTRACTS.md section 6: camelCase field names in declaration order, every field always written,
 * `None` written as `null` (and a missing key is a read error), enums as fixed strings, maps as
 * JSON objects with string keys.
 */
object SchemaVersions {

  /** The schema version written by this code for every record type. */
  val Current: Int = 1

  /** Schema versions accepted on read and by validation. */
  val Supported: Set[Int] = Set(1)
}

/** A dataset snapshot reference: a source and the snapshot label of its release (S3). */
final case class SnapshotRef(sourceType: SourceType, snapshot: String) derives ReadWriter

/** A namespaced external identifier (namespace key from shared contract S2). */
final case class ExternalId(namespace: String, id: String) derives ReadWriter

/**
 * Provenance (shared contract S4 plus additions).
 *
 * @param sourceType
 *   S1 source of the record; `SCHOLARCHAIN` for records derived by a run.
 * @param snapshot
 *   source snapshot label (shared contract S3a); for `SCHOLARCHAIN` records, `run-<uuid>` of the
 *   producing run ID.
 * @param sourceRecordIds
 *   non-empty IDs of the input records, each in the normalized form of `sourceType`
 *   ([[scholarchain.core.ids.SourceRecordIds]]; for derived records, ScholarChain stable IDs).
 * @param runId
 *   run that produced the record (`run1:`).
 * @param schemaVersion
 *   the carrying record's schema version (must equal it).
 * @param upstreamSnapshots
 *   added: source snapshots a derived record was built from (required and non-empty for
 *   `SCHOLARCHAIN`; may be empty otherwise).
 * @param policyVersion
 *   added: version of the policy that produced the record, when one applies.
 */
final case class Provenance(
    sourceType: SourceType,
    snapshot: String,
    sourceRecordIds: Vector[String],
    runId: String,
    schemaVersion: Int,
    upstreamSnapshots: Vector[SnapshotRef],
    policyVersion: Option[String]
) derives ReadWriter

/**
 * One author position on one source work record.
 *
 * Added fields: `mentionId` (`am1:`), `schemaVersion`, `workId`, `position` (1-based author
 * sequence), `rawName`, `normalizedName`, `orcid` (normalized, as asserted by the source; not proof
 * of identity), `sourceAuthorIds` (namespaced person IDs, for example `dblp-pid`),
 * `institutionIds`, `provenance`. The README names AuthorMention without fields.
 *
 * Two kinds of `dblp-pid` (CONTRACTS.md sections 3.6 and 5):
 *   - source-supplied: under the source's own provenance (`sourceType` = the source). The supported
 *     DBLP format, the bulk `dblp.xml` under `dblp.dtd` (DTD dated 2023-05-10, as inspected by the
 *     human), declares no `pid` attribute on `author`, so a DBLP-ingest mention of that format has
 *     none. The person-page export (`https://dblp.org/pid/<pid>.xml`) does carry `author/@pid`; it
 *     is out of Phase 3 scope and needs a contract amendment to support.
 *   - entity-resolution-attached: under `SCHOLARCHAIN` provenance, whose `sourceRecordIds` must
 *     cite the `md1:` decision that attached it and the person record `src1:dblp:homepages/<pid>`
 *     (enforced by validation).
 */
final case class AuthorMention(
    mentionId: String,
    schemaVersion: Int,
    workId: String,
    position: Int,
    rawName: String,
    normalizedName: String,
    orcid: Option[String],
    sourceAuthorIds: Vector[ExternalId],
    institutionIds: Vector[String],
    provenance: Provenance
) derives ReadWriter

/**
 * A work as read from one source. README fields, with `source` typed as [[SourceType]] instead of a
 * free string, and `schemaVersion` added.
 */
final case class WorkRecord(
    workId: String,
    schemaVersion: Int,
    source: SourceType,
    sourceRecordId: String,
    title: String,
    normalizedTitle: String,
    year: Option[Int],
    venueId: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    authors: Vector[AuthorMention],
    abstractTextRef: Option[String],
    provenance: Provenance
) derives ReadWriter

/**
 * A resolved researcher identity. `identityAnchor` holds the input of the researcher ID: the ORCID
 * for `r1:orcid:` IDs, otherwise the selected anchor of the `sr1:` hash.
 */
final case class CanonicalResearcher(
    researcherId: String,
    schemaVersion: Int,
    displayName: String,
    nameVariants: Vector[String],
    orcid: Option[String],
    identityAnchor: ExternalId,
    externalIds: Vector[ExternalId],
    mentionIds: Vector[String],
    institutionIds: Vector[String],
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/** Link from one author mention on a work to its resolved researcher. */
final case class AuthorshipRecord(
    authorshipId: String,
    schemaVersion: Int,
    workId: String,
    mentionId: String,
    researcherId: String,
    position: Int,
    matchDecisionId: Option[String],
    confidence: Double,
    provenance: Provenance
) derives ReadWriter

/**
 * The resolved team of one work. `researcherIds` is sorted (byte-wise UTF-8) and distinct;
 * `authorCount` counts every author position, resolved or not.
 */
final case class PublicationTeam(
    workId: String,
    schemaVersion: Int,
    year: Option[Int],
    researcherIds: Vector[String],
    authorCount: Int,
    provenance: Provenance
) derives ReadWriter

/**
 * Partial aggregate for one canonical researcher pair (A < B), mergeable by [[PairConsolidation]].
 *
 * `workIds` is the sorted, distinct set of **dated** joint works covered; `firstYear` and
 * `lastYear` are their minimum and maximum year, and are null exactly when `workIds` is empty.
 * `undatedWorkIds` is the sorted, distinct set of joint works without a year (disjoint from
 * `workIds`). Undated works are never dropped silently: they are kept here, excluded from every
 * windowed edge, and counted on the edge (CONTRACTS.md section 4.4; human sign-off item).
 */
final case class CoauthorPairCandidate(
    researcherA: String,
    researcherB: String,
    schemaVersion: Int,
    workIds: Vector[String],
    undatedWorkIds: Vector[String],
    firstYear: Option[Int],
    lastYear: Option[Int],
    provenance: Provenance
) derives ReadWriter

/**
 * Consolidated undirected coauthorship for one canonical pair in one graph window.
 *
 * README fields plus: `edgeId` (`ce1:`), `schemaVersion`, the graph window and `policyVersion`
 * (inputs of the ID), `workIdsComplete` (true when `representativeWorkIds` lists every joint work)
 * and `supportingWorksRef` (stable pointer to the full list, required when the list is not
 * complete), and `excludedUndatedWorkCount` (joint works of the pair without a year, which no
 * windowed edge can count; `jointPublicationCount` counts dated works only).
 */
final case class CoauthorEdge(
    edgeId: String,
    schemaVersion: Int,
    researcherA: String,
    researcherB: String,
    windowStartYear: Int,
    windowEndYear: Int,
    policyVersion: String,
    jointPublicationCount: Long,
    firstCollaborationYear: Int,
    lastCollaborationYear: Int,
    representativeWorkIds: Vector[String],
    workIdsComplete: Boolean,
    supportingWorksRef: Option[String],
    excludedUndatedWorkCount: Long,
    provenance: Provenance
) derives ReadWriter

/**
 * README fields plus `schemaVersion`, `policyVersion`, `provenance` and `excludedUndatedWorkCount`
 * (works of the researcher without a year, excluded from the windowed counts).
 */
final case class ResearcherMetrics(
    researcherId: String,
    schemaVersion: Int,
    publicationCount: Long,
    distinctCoauthorCount: Long,
    totalCoauthorOccurrences: Long,
    averageCoauthorsPerPaper: Double,
    maximumCoauthorsOnOnePaper: Long,
    weightedDegree: Double,
    componentId: String,
    communityId: Option[String],
    bridgeScore: Option[Double],
    coreness: Option[Int],
    windowStartYear: Int,
    windowEndYear: Int,
    policyVersion: String,
    excludedUndatedWorkCount: Long,
    provenance: Provenance
) derives ReadWriter

final case class Venue(
    venueId: String,
    schemaVersion: Int,
    name: String,
    venueType: VenueType,
    externalIds: Vector[ExternalId],
    provenance: Provenance
) derives ReadWriter

/** `countryCode`: ISO 3166-1 alpha-2, upper case, when the source provides it. */
final case class Institution(
    institutionId: String,
    schemaVersion: Int,
    name: String,
    countryCode: Option[String],
    externalIds: Vector[ExternalId],
    provenance: Provenance
) derives ReadWriter

final case class Topic(
    topicId: String,
    schemaVersion: Int,
    name: String,
    parentTopicId: Option[String],
    externalIds: Vector[ExternalId],
    provenance: Provenance
) derives ReadWriter

/**
 * Entity-resolution decision. Preserves every README "Entity linkage policy" item: source record ID
 * (`sourceId`), candidate target ID (`targetId`), features used (`features`), rules fired
 * (`rulesFired`), model or prompt version when applicable (`modelVersion`), confidence, decision,
 * reason codes, timestamp (`decidedAt`, ISO-8601 UTC) and run ID. Adds `decisionId` (`md1:`),
 * `schemaVersion`, `policyVersion` and `provenance`.
 */
final case class MatchDecision(
    decisionId: String,
    schemaVersion: Int,
    sourceId: String,
    targetId: String,
    features: Map[String, Double],
    rulesFired: Vector[String],
    modelVersion: Option[String],
    decision: MatchOutcome,
    confidence: Double,
    reasonCodes: Vector[String],
    policyVersion: String,
    decidedAt: String,
    runId: String,
    provenance: Provenance
) derives ReadWriter

/** A graph vertex. `nodeId` is the stable ID of the entity, of the kind `nodeType` requires. */
final case class GraphNode(
    nodeId: String,
    schemaVersion: Int,
    nodeType: GraphNodeType,
    label: String,
    properties: Map[String, String],
    provenance: Provenance
) derives ReadWriter

/**
 * A graph edge. README fields with `edgeType` typed as [[GraphEdgeType]], plus `schemaVersion`,
 * `policyVersion` and `sourceEvidenceIds` (inputs of the `ge1:` ID).
 */
final case class GraphEdge(
    edgeId: String,
    schemaVersion: Int,
    fromId: String,
    edgeType: GraphEdgeType,
    toId: String,
    policyVersion: String,
    sourceEvidenceIds: Vector[String],
    properties: Map[String, String],
    provenance: Provenance
) derives ReadWriter

/**
 * A stored item a runtime claim can cite. README fields with `workId` made optional (graph-path and
 * metric evidence need not name one work), plus `schemaVersion` and `evidenceType`.
 */
final case class EvidenceItem(
    evidenceId: String,
    schemaVersion: Int,
    evidenceType: EvidenceType,
    workId: Option[String],
    sourceUri: String,
    chunkId: Option[String],
    graphPath: Option[Vector[String]],
    score: Double,
    text: Option[String],
    provenance: Provenance
) derives ReadWriter

/** The evidence retrieved for one query plan. */
final case class EvidenceBundle(
    bundleId: String,
    schemaVersion: Int,
    queryId: String,
    items: Vector[EvidenceItem],
    provenance: Provenance
) derives ReadWriter

/** One step of a query plan. */
final case class QueryStep(operation: QueryOperation, parameters: Map[String, String])
    derives ReadWriter

/** A runtime plan for answering one question. */
final case class QueryPlan(
    queryId: String,
    schemaVersion: Int,
    question: String,
    steps: Vector[QueryStep],
    researcherIds: Vector[String],
    windowStartYear: Option[Int],
    windowEndYear: Option[Int],
    plannerVersion: String,
    provenance: Provenance
) derives ReadWriter

/**
 * README fields with `verificationStatus` typed as the enum, plus ID inputs and provenance.
 *
 * Phase 9 (work order D9-1; CONTRACTS.md section 5.17): `assertions` holds the typed
 * subject-predicate-value relationships the claim states, which the verifier checks. Like every
 * other key it is required on read (D9-2, review R-C9 M4 option (a); CONTRACTS.md section 9.1).
 */
final case class AnswerClaim(
    claimId: String,
    schemaVersion: Int,
    queryId: String,
    ordinal: Int,
    text: String,
    evidenceIds: Vector[String],
    verificationStatus: VerificationStatus,
    uncertainty: Option[String],
    provenance: Provenance,
    assertions: Vector[ClaimAssertion]
) derives ReadWriter

/**
 * The answer to one query plan, with its claims and the bundle they cite.
 *
 * Phase 9 (work order D9-1; CONTRACTS.md section 5.17): `reasonCodes` (why the answer is partial or
 * abstains) and `abstained`. Like every other key they are required on read (D9-2, review R-C9 M4
 * option (a); CONTRACTS.md section 9.1).
 */
final case class AnswerResponse(
    answerId: String,
    schemaVersion: Int,
    queryId: String,
    answerText: String,
    claims: Vector[AnswerClaim],
    evidenceBundleId: String,
    verificationStatus: VerificationStatus,
    uncertainty: Option[String],
    modelVersion: String,
    provenance: Provenance,
    reasonCodes: Vector[AnswerReasonCode],
    abstained: Boolean
) derives ReadWriter

/** One input of a run: a source snapshot and the URI read. */
final case class RunInput(sourceType: SourceType, snapshot: String, uri: String) derives ReadWriter

/**
 * Immutable run manifest, written once when a run starts and never rewritten. The run ID contains
 * no timestamp; `startedAt` is recorded here instead.
 */
final case class RunManifest(
    runId: String,
    schemaVersion: Int,
    stage: String,
    codeVersion: String,
    startedAt: String,
    inputs: Vector[RunInput],
    parentRunIds: Vector[String],
    policyVersions: Map[String, String],
    parameters: Map[String, String],
    provenance: Provenance
) derives ReadWriter
