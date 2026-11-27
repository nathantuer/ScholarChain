package scholarchain.core

import java.nio.charset.StandardCharsets

import scholarchain.core.model.*
import scholarchain.core.validation.{
  ApiValidators,
  GraphValidators,
  RuntimeValidators,
  Validator,
  Validators
}
import upickle.default.ReadWriter

/** One frozen wire example: its resource file and the sample value it must equal. */
final case class Contract[A](file: String, sample: A)(using
    val rw: ReadWriter[A],
    val validator: Validator[A]
)

object Contracts {
  import Validators.given
  import GraphValidators.given
  import RuntimeValidators.given
  import ApiValidators.given

  val Dir = "/contracts/v1/"

  /** The accepted Phase 3 v1 record types (21 files; unchanged in Phase 4). */
  val accepted: Vector[Contract[?]] = Vector(
    Contract("provenance.json", Samples.dblpProvenance),
    Contract("author-mention.json", Samples.linkedAuthorMention2),
    Contract("work-record.json", Samples.workRecord),
    Contract("canonical-researcher.json", Samples.canonicalResearcher),
    Contract("authorship-record.json", Samples.authorship),
    Contract("publication-team.json", Samples.publicationTeam),
    Contract("coauthor-pair-candidate.json", Samples.pairCandidate),
    Contract("coauthor-edge.json", Samples.coauthorEdge),
    Contract("researcher-metrics.json", Samples.researcherMetrics),
    Contract("venue.json", Samples.venue),
    Contract("institution.json", Samples.institution),
    Contract("topic.json", Samples.topic),
    Contract("match-decision.json", Samples.matchDecision),
    Contract("graph-node.json", Samples.graphNode),
    Contract("graph-edge.json", Samples.graphEdge),
    Contract("evidence-item.json", Samples.chunkEvidence),
    Contract("evidence-bundle.json", Samples.evidenceBundle),
    Contract("query-plan.json", Samples.queryPlan),
    Contract("answer-claim.json", Samples.answerClaim),
    Contract("answer-response.json", Samples.answerResponse),
    Contract("run-manifest.json", Samples.runManifest)
  )

  /**
   * Phase 4 pre-entity-resolution record types (CONTRACTS.md sections 5.3, 5.6 and 5.7; additive,
   * schema version 1; P4-l `source-work-attributes.json` approved 2026-11-08 (P4-l)).
   */
  val phase4: Vector[Contract[?]] = Vector(
    Contract("mention-team.json", Phase4Samples.mentionTeam),
    Contract("mention-authorship.json", Phase4Samples.mentionAuthorship),
    Contract("mention-pair-candidate.json", Phase4Samples.mentionPair),
    Contract("match-candidate.json", Phase4Samples.matchCandidate),
    Contract("unsupported-identifier.json", Phase4Samples.unsupportedIdentifier),
    Contract("source-work-attributes.json", Phase4Samples.sourceWorkAttributes),
    // D1 (approved 2026-11-12; CONTRACTS.md sections 5.8-5.11).
    Contract("exact-identifier-occurrence.json", Phase4Samples.exactIdentifierOccurrence),
    Contract("person-record.json", Phase4Samples.personRecord),
    Contract("source-work-topic.json", Phase4Samples.sourceWorkTopic),
    Contract("source-mention-attributes.json", Phase4Samples.sourceMentionAttributes)
  )

  /**
   * Phase 6 record types, schema version 1 (CONTRACTS.md sections 5.12 and 5.15; approved
   * 2026-11-21 (G6-0, DP-4/DP-6)).
   */
  val phase6: Vector[Contract[?]] = Vector(
    Contract("resolved-work.json", Phase6Samples.resolvedWork),
    Contract("component-membership.json", Phase6Samples.componentMembership),
    Contract("component-summary.json", Phase6Samples.componentSummary),
    Contract("community-membership.json", Phase6Samples.communityMembership),
    Contract("cross-community-edge.json", Phase6Samples.crossCommunityEdge),
    Contract("bridge-metric.json", Phase6Samples.bridgeMetric),
    Contract("coreness.json", Phase6Samples.coreness),
    Contract("path-evidence.json", Phase6Samples.pathEvidence),
    Contract("path-length-estimate.json", Phase6Samples.pathLengthEstimate),
    Contract("temporal-change.json", Phase6Samples.temporalChange),
    // DR6-1 option A (approved by the human 2026-11-21).
    Contract("temporal-membership-change.json", Phase6Samples.temporalMembershipChange),
    Contract("semantic-summary.json", Phase6Samples.semanticSummary),
    Contract("integrity-violation.json", Phase6Samples.integrityViolation),
    Contract("load-manifest.json", Phase6Samples.loadManifest)
  )

  /**
   * Phase 9 record types, schema version 1 (CONTRACTS.md section 5.17; work order D9-1). The helper
   * types `ClaimAssertion` and `ResearcherResolution` are covered by `answer-claim.json` and
   * `query-audit-record.json`.
   */
  val phase9: Vector[Contract[?]] = Vector(
    Contract("query-audit-record.json", Phase9Samples.auditRecord),
    // D9-2 (review R-C9 M2): the exact ranking carried by RANKING evidence.
    Contract("ranking-record.json", Phase9Samples.rankingRecord)
  )

  /**
   * Phase 10 record types, schema version 1 (CONTRACTS.md section 5.18; work order D10-1). The
   * request `ApiQueryRequest` has no schema version of its own (it is versioned by the `/v1/` path
   * and covered by `job-record.json`), so its frozen example is [[apiRequest]], outside [[all]].
   */
  val phase10: Vector[Contract[?]] = Vector(
    Contract("job-record.json", Phase10Samples.runningJob),
    Contract("api-idempotency-record.json", Phase10Samples.asyncIdempotency),
    Contract("query-execution-trace.json", Phase10Samples.executionTrace),
    Contract("evidence-index-entry.json", Phase10Samples.evidenceIndexEntry)
  )

  val all: Vector[Contract[?]] = accepted ++ phase4 ++ phase6 ++ phase9 ++ phase10

  /** The frozen `POST /v1/query` request (canonical form, every key written). */
  val apiRequest: Contract[ApiQueryRequest] =
    Contract("api-query-request.json", Phase10Samples.asyncRequest)

  /** Schema version 2 examples, in their own directory (section 9.1). */
  val DirV2 = "/contracts/v2/"

  val v2: Vector[Contract[?]] = Vector(
    Contract("researcher-metrics.json", Phase6Samples.metricsV2)
  )

  /** The run completion marker example (section 6.4): one canonical line plus a line feed. */
  val RunCompleteFile = "/contracts/markers/run-complete.json"

  /** Reads a test resource as UTF-8 text, exactly as stored. */
  def resource(path: String): String = {
    val in = getClass.getResourceAsStream(path)
    assert(in != null, s"missing test resource $path")
    try new String(in.readAllBytes(), StandardCharsets.UTF_8)
    finally in.close()
  }
}
