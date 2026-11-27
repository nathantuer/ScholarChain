package scholarchain.core.model

import upickle.default.ReadWriter

/*
 * Pre-entity-resolution records, wire schema version 1 (Phase 4 proposal; CONTRACTS.md section
 * 5.3). Phase 4 runs before any researcher exists, so these records are keyed on author mentions
 * (`am1:`) and source work records (`sw1:`), never on researchers. They are additive: no accepted
 * v1 record, field, meaning or ID changes. Every one is a derived (`SCHOLARCHAIN`) record of the
 * Hadoop run that wrote it. The ID formulas `sw1:`, `mp1:` and `mc1:` were approved by the human
 * 2026-11-08 (G2-1, CONTRACTS.md section 10.2).
 */

/**
 * The ordered author mentions of one source work record (README Phase 4 job 6: "one
 * publication-team record containing the ordered author mentions for every retained work").
 *
 * @param sourceWorkId
 *   `sw1:` of (`source`, `sourceRecordId`); the record's key.
 * @param source
 *   dataset source of the work record (never `SCHOLARCHAIN`).
 * @param sourceRecordId
 *   the work's source record ID in the section 2.1 normal form of `source`.
 * @param workId
 *   the work ID of the `WorkRecord` (`w1:` or `wf1:`).
 * @param year
 *   publication year, null when the work is undated.
 * @param mentionIds
 *   the `am1:` IDs of positions 1..n, in position order (not sorted).
 * @param authorCount
 *   n, the number of author positions; equals the number of mention IDs. 0 records a retained work
 *   without author positions, so the team output has one record per retained work.
 */
final case class MentionTeam(
    sourceWorkId: String,
    schemaVersion: Int,
    source: SourceType,
    sourceRecordId: String,
    workId: String,
    year: Option[Int],
    mentionIds: Vector[String],
    authorCount: Int,
    provenance: Provenance
) derives ReadWriter

/**
 * One author-paper record (README Phase 4 job 6: "author-paper records keyed by author mention and
 * work ID"). Keyed by `mentionId`, which names exactly one position on one source work record.
 * `authorCount` is the team size of that work, so Phase 6 can compute team-size statistics without
 * re-reading teams.
 */
final case class MentionAuthorship(
    mentionId: String,
    schemaVersion: Int,
    sourceWorkId: String,
    source: SourceType,
    sourceRecordId: String,
    workId: String,
    position: Int,
    authorCount: Int,
    year: Option[Int],
    provenance: Provenance
) derives ReadWriter

/**
 * One unordered pair of author mentions on one source work record (README Phase 4 job 6). A team of
 * n authors gives exactly n(n-1)/2 of these. (`mentionA`, `mentionB`) is the canonical pair order
 * (CONTRACTS.md section 4), and `positionA`/`positionB` are the positions of `mentionA`/`mentionB`
 * (so `positionA` may exceed `positionB`). `teamSize` is the work's author count, so later phases
 * can filter large teams without re-reading teams.
 */
final case class MentionPairCandidate(
    pairId: String,
    schemaVersion: Int,
    mentionA: String,
    mentionB: String,
    positionA: Int,
    positionB: Int,
    teamSize: Int,
    sourceWorkId: String,
    source: SourceType,
    sourceRecordId: String,
    workId: String,
    year: Option[Int],
    provenance: Provenance
) derives ReadWriter

/**
 * A pre-entity-resolution match candidate (README Phase 4 job 5; consumed by Phase 5): two compared
 * records, the block keys that produced the pair, and deterministic preliminary features under a
 * feature-set version. It carries **no decision, score or threshold**: those belong to entity
 * resolution.
 *
 * @param candidateKind
 *   what is compared ([[MatchCandidateKind]]).
 * @param leftId
 *   left compared record; for symmetric kinds the smaller of the canonical pair.
 * @param rightId
 *   right compared record.
 * @param blockKeys
 *   the sorted (byte-wise UTF-8), distinct, non-empty block keys that produced the candidate.
 * @param features
 *   feature name to finite value; JSON renders it with sorted keys.
 * @param featureSetVersion
 *   version of the feature definitions; an input of the candidate ID.
 */
final case class MatchCandidate(
    candidateId: String,
    schemaVersion: Int,
    candidateKind: MatchCandidateKind,
    leftId: String,
    rightId: String,
    blockKeys: Vector[String],
    features: Map[String, Double],
    featureSetVersion: String,
    provenance: Provenance
) derives ReadWriter
