package scholarchain.core.model

import upickle.default.ReadWriter

// -------------------------------------------------------------------------------------------------
// Phase 6 contracts (approved 2026-11-21 (G6-0, DP-4/DP-6); CONTRACTS.md sections 5.12-5.16).
// Every record follows the section 6 wire conventions. Additive: no existing record changed.
// -------------------------------------------------------------------------------------------------

/**
 * One source work (`sw1:`) and the representative work ID of its work cluster: the
 * entity-resolution record `er-resolved-works-v1` (ER.md section 13.2) promoted into core with the
 * same wire format and meaning (D4-6; CONTRACTS.md section 5.12). It has no `provenance` field: its
 * producing run is `runId` and its policy is `policyVersion` (= [[ResolvedWork.PolicyVersion]]).
 */
final case class ResolvedWork(
    sourceWorkId: String,
    schemaVersion: Int,
    recordWorkId: String,
    resolvedWorkId: String,
    clusterSourceWorkIds: Vector[String],
    matchDecisionIds: Vector[String],
    policyVersion: String,
    runId: String
) derives ReadWriter

object ResolvedWork {

  /** The only policy version of schema version 1 (ER.md section 13.2). */
  val PolicyVersion: String = "er-resolved-works-v1"
}

/**
 * One file of a run folder in a run completion marker (D4-4; CONTRACTS.md section 6.4). `path` is
 * relative to the run folder, with `/` separators; `records` is the line count of a JSON Lines file
 * (`.jsonl` or `.jsonl.gz`, counted after decompression) and None for every other file.
 */
final case class RunCompleteFile(path: String, bytes: Long, sha256: String, records: Option[Long])
    derives ReadWriter

/**
 * Run completion marker `_RUN_COMPLETE.json`, format `run-complete-v1` (D4-4; CONTRACTS.md section
 * 6.4). No timestamps: equal outputs give byte-identical markers. `parentRunIds` is sorted
 * (byte-wise UTF-8) and distinct; `files` is sorted by `path` (byte-wise UTF-8), distinct, and
 * covers every file of the run except the marker itself.
 */
final case class RunComplete(
    format: String,
    runId: String,
    stage: String,
    parentRunIds: Vector[String],
    policyVersions: Map[String, String],
    codeVersion: String,
    files: Vector[RunCompleteFile]
) derives ReadWriter

/**
 * `ResearcherMetrics` schema version 2 (D6-1, D6-2, D6-3; CONTRACTS.md section 5.14). The v1
 * fields, with v1 meaning except where section 5.14 defines them exactly, plus `windowLabel`,
 * `maxTeamWorkIds`, `maxTeamWorkIdsComplete`, `maxTeamWorksRef`, `ambiguousCoauthorLinks`,
 * `bridgeMeasure` and `identityStatus`. The v1 record ([[ResearcherMetrics]]) and its codec are
 * kept; a reader dispatches on `schemaVersion` (`scholarchain.core.json.ResearcherMetricsReader`).
 *
 * Symbols of section 5.14: P_r = `publicationCount`, C_r = `distinctCoauthorCount`, T_r =
 * `totalCoauthorOccurrences`, A_r = `averageCoauthorsPerPaper`, M_r = `maximumCoauthorsOnOnePaper`,
 * W_r = `weightedDegree`.
 */
final case class ResearcherMetricsV2(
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
    provenance: Provenance,
    windowLabel: String,
    maxTeamWorkIds: Vector[String],
    maxTeamWorkIdsComplete: Boolean,
    maxTeamWorksRef: Option[String],
    ambiguousCoauthorLinks: Long,
    bridgeMeasure: Option[BridgeMeasure],
    identityStatus: IdentityStatus
) derives ReadWriter

object ResearcherMetricsV2 {

  /** The schema version of this record. */
  val SchemaVersion: Int = 2

  /** Most work IDs listed in `maxTeamWorkIds`; more require `maxTeamWorksRef`. */
  val MaxListedWorks: Int = 20
}

/** Connected-component membership of one researcher in one window (section 5.15). */
final case class ComponentMembership(
    researcherId: String,
    schemaVersion: Int,
    windowLabel: String,
    componentId: String,
    componentSize: Long,
    isLargest: Boolean,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/** Connected components of one window (section 5.15). */
final case class ComponentSummary(
    windowLabel: String,
    schemaVersion: Int,
    researchers: Long,
    components: Long,
    largestComponentSize: Long,
    largestComponentFraction: Double,
    singletons: Long,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/**
 * Community membership of one researcher in one window (section 5.15). A community is one connected
 * part of a final-label group of the label propagation (method `lpa-weighted-sync-selfvote-v1`,
 * orchestrator ruling O12). `communityId` is the smallest member researcher ID of the community,
 * compared byte-wise (UTF-8), so it is never above `researcherId`; a community of one is named by
 * its member.
 */
final case class CommunityMembership(
    researcherId: String,
    schemaVersion: Int,
    windowLabel: String,
    communityId: String,
    communitySize: Long,
    algorithm: String,
    iterations: Int,
    converged: Boolean,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/**
 * Aggregated coauthorship between two communities of one window (section 5.15). It has no ID of its
 * own: its key is (`windowLabel`, `communityA`, `communityB`, `policyVersion`), with `communityA` <
 * `communityB` byte-wise. It is not a `COAUTHORED_WITH` edge and is never path or claim evidence.
 */
final case class CrossCommunityEdge(
    schemaVersion: Int,
    windowLabel: String,
    communityA: String,
    communityB: String,
    jointPublicationCount: Long,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/** One bridge measure of one researcher in one window (section 5.15). */
final case class BridgeMetric(
    researcherId: String,
    schemaVersion: Int,
    windowLabel: String,
    measure: BridgeMeasure,
    value: Double,
    parameters: Map[String, String],
    definitionRef: String,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/** k-core number of one researcher in one window (section 5.15). */
final case class Coreness(
    researcherId: String,
    schemaVersion: Int,
    windowLabel: String,
    coreness: Int,
    algorithm: String,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/** The answer to one bounded path query between two researchers in one window (section 5.15). */
final case class PathEvidence(
    pathId: String,
    schemaVersion: Int,
    windowLabel: String,
    sourceResearcherId: String,
    targetResearcherId: String,
    status: PathStatus,
    hops: Option[Int],
    researcherIds: Vector[String],
    edgeIds: Vector[String],
    shortestPathCount: Option[Long],
    maxHops: Int,
    tieBreak: String,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/** One bucket of a hop histogram: `pairs` sampled (source, target) pairs at distance `hops`. */
final case class HopCount(hops: Int, pairs: Long) derives ReadWriter

/** Sampled path-length estimate of one component in one window (section 5.15). */
final case class PathLengthEstimate(
    windowLabel: String,
    schemaVersion: Int,
    componentId: String,
    componentSize: Long,
    sampledSources: Long,
    seed: Long,
    maxHops: Int,
    averagePathLength: Option[Double],
    effectiveDiameter90: Option[Double],
    hopHistogram: Vector[HopCount],
    truncated: Boolean,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/** Change of one researcher measure between two windows (section 5.15). */
final case class TemporalChange(
    researcherId: String,
    schemaVersion: Int,
    fromWindow: String,
    toWindow: String,
    metric: CollaborationMetric,
    fromValue: Option[Double],
    toValue: Option[Double],
    delta: Option[Double],
    comparabilityNote: String,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/**
 * Change of one membership measure of one researcher between two windows (section 5.15; DR6-1
 * option A, approved by the human 2026-11-21). Additive beside [[TemporalChange]], which is
 * unchanged. `fromValue` and `toValue` are the measure in each window (for
 * `COMMUNITY_MEMBERSHIP_JACCARD`, the community sizes |A| and |B|), null when the researcher is
 * absent from that window; `delta` = to - from when both are set, else null. `overlap` is set only
 * for `COMMUNITY_MEMBERSHIP_JACCARD` with the researcher present in both windows: |A ∩ B| / |A ∪ B|
 * over the member researcher ID sets (community IDs are never compared). Reference:
 * [[TemporalMembership.jaccard]].
 */
final case class TemporalMembershipChange(
    researcherId: String,
    schemaVersion: Int,
    fromWindow: String,
    toWindow: String,
    measure: TemporalMembershipMeasure,
    fromValue: Option[Double],
    toValue: Option[Double],
    delta: Option[Double],
    overlap: Option[Double],
    comparabilityNote: String,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/** A deterministic, evidence-backed template summary (section 5.15). */
final case class SemanticSummary(
    summaryId: String,
    schemaVersion: Int,
    windowLabel: String,
    subjectType: SummarySubjectType,
    subjectId: String,
    text: String,
    textRef: Option[String],
    evidenceIds: Vector[String],
    metricsUsed: Map[String, String],
    templateVersion: String,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

/** One integrity finding of the graph stage (section 5.15). Nothing is merged or dropped. */
final case class IntegrityViolation(
    code: String,
    schemaVersion: Int,
    windowLabel: String,
    entityIds: Vector[String],
    detail: String,
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter

object IntegrityViolation {

  /** The initial codes (D6-3, section 5.15). The set is open: other codes may follow. */
  val DuplicateSlotSplitIdentity = "DUPLICATE_SLOT_SPLIT_IDENTITY"
  val MentionWithoutWork = "MENTION_WITHOUT_WORK"
  val EdgeEndpointMissing = "EDGE_ENDPOINT_MISSING"
  val UndatedWorkExcluded = "UNDATED_WORK_EXCLUDED"
  val WeightedDegreeExceedsPositional = "WEIGHTED_DEGREE_EXCEEDS_POSITIONAL"
  val ResolvedWorkYearDisagreement = "RESOLVED_WORK_YEAR_DISAGREEMENT"

  val InitialCodes: Vector[String] = Vector(
    DuplicateSlotSplitIdentity,
    MentionWithoutWork,
    EdgeEndpointMissing,
    UndatedWorkExcluded,
    WeightedDegreeExceedsPositional,
    ResolvedWorkYearDisagreement
  )
}

/** One file of a load manifest (section 5.15). `path` is an absolute URI. */
final case class LoadFile(path: String, sha256: String, bytes: Long, records: Long)
    derives ReadWriter

/** The files one run prepares for one store (section 5.15). */
final case class LoadManifest(
    target: LoadTarget,
    schemaVersion: Int,
    format: String,
    runId: String,
    files: Vector[LoadFile],
    schemaVersions: Map[String, Int],
    policyVersion: String,
    provenance: Provenance
) derives ReadWriter
