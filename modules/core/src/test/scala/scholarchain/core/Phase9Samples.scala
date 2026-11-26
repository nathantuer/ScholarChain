package scholarchain.core

import scholarchain.core.ids.{IdEncoding, IdentityAnchor, StableIds}
import scholarchain.core.json.{AnswerHash, RankingEvidence}
import scholarchain.core.model.*

/**
 * Synthetic Phase 9 runtime samples (work order D9-1; CONTRACTS.md section 5.17). Built on the
 * Phase 3 runtime samples in [[Samples]]; every value is valid, and tests derive invalid variants
 * with `copy`. No real researcher, model call or measurement is claimed: the latencies and versions
 * are placeholders.
 */
object Phase9Samples {
  import Samples.*

  val resolutionA: ResearcherResolution = ResearcherResolution(
    mention = "Josiah Carberry",
    status = ResolutionStatus.Resolved,
    candidates = Vector(
      ResolutionCandidate(
        researcherId = researcherA,
        displayName = "Josiah Carberry",
        sourceIdentifiers = Vector(ExternalId("orcid", Orcid)),
        affiliationInstitutionIds = Vector(institutionId),
        coauthorContextIds = Vector(researcherB),
        confidence = 0.97,
        evidenceIds = Vector(edgeEvidence.evidenceId)
      )
    ),
    selectedResearcherId = Some(researcherA)
  )

  val resolutionB: ResearcherResolution = ResearcherResolution(
    mention = "Alex Sample",
    status = ResolutionStatus.Resolved,
    candidates = Vector(
      ResolutionCandidate(
        researcherId = researcherB,
        displayName = "Alex Sample",
        sourceIdentifiers = Vector(ExternalId("dblp-pid", DblpPid)),
        affiliationInstitutionIds = Vector.empty,
        coauthorContextIds = Vector(researcherA),
        confidence = 0.9,
        evidenceIds = Vector(edgeEvidence.evidenceId)
      )
    ),
    selectedResearcherId = Some(researcherB)
  )

  /** Two candidates, no selection: the resolver abstains (README ResearcherResolver). */
  val ambiguous: ResearcherResolution = ResearcherResolution(
    mention = "J. Carberry",
    status = ResolutionStatus.Ambiguous,
    candidates = Vector(
      resolutionA.candidates.head.copy(confidence = 0.55),
      resolutionB.candidates.head.copy(confidence = 0.45)
    ),
    selectedResearcherId = None
  )

  val notFound: ResearcherResolution =
    ResearcherResolution("Nobody Known", ResolutionStatus.NotFound, Vector.empty, None)

  val answerSha256: String = AnswerHash.sha256(answerResponse)

  val auditRecord: QueryAuditRecord = QueryAuditRecord(
    queryId = queryId,
    answerId = answerResponse.answerId,
    schemaVersion = 1,
    plan = queryPlan,
    resolvedResearcherIds = Vector(researcherA, researcherB),
    resolutions = Vector(resolutionA, resolutionB),
    evidenceBundleId = evidenceBundle.bundleId,
    evidenceIds = IdEncoding.sortedDistinct(evidenceIds),
    metricPolicyVersions = Map("graph" -> GraphPolicy),
    windowLabels = Vector("w2020-2025"),
    graphRunId = BatchRunId,
    promptVersions = Map("answer-synthesis" -> "1", "query-planner" -> "1"),
    jsonSchemaVersions = Map("answer-response" -> "1", "query-plan" -> "1"),
    modelId = QueryAuditRecord.OfflineModelId,
    modelVersion = "offline-deterministic-1",
    inputTokens = None,
    outputTokens = None,
    stageLatencyMs = Map("plan" -> 3L, "resolve" -> 5L, "retrieve" -> 12L, "synthesize" -> 4L),
    totalLatencyMs = 30L,
    verificationStatus = VerificationStatus.Verified,
    reasonCodes = Vector.empty,
    abstained = false,
    answerSha256 = answerSha256,
    recordedAt = "2026-11-24T12:00:00Z",
    provenance = runtimeProvenance(Vector(answerResponse.answerId))
  )

  // -----------------------------------------------------------------------------------------------
  // D9-2: exact ranking, RANKING evidence and an answer that cites it (synthetic).
  // -----------------------------------------------------------------------------------------------

  val researcherC: String =
    StableIds.scholarChainResearcher(IdentityAnchor.DblpPerson("00/0002")).toOption.get
  val researcherD: String =
    StableIds.scholarChainResearcher(IdentityAnchor.DblpPerson("00/0003")).toOption.get

  /** researcherB and researcherC tie; in byte-wise ID order. */
  val tiedPair: Vector[String] =
    Vector(researcherB, researcherC).sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0)

  val rankingFilter: EligibilityFilter =
    EligibilityFilter(FilterKind.Topic, "distributed systems", Some(topicId))

  private def ref(researcher: String): RankingSourceRef = RankingSourceRef(
    store = "DYNAMODB",
    location = "example-researcher-metric-cache-placeholder",
    recordKey = s"METRIC#$researcher|w2020-2025",
    contentSha256 = IdEncoding.sha256Hex(researcher.getBytes("UTF-8"))
  )

  private def row(position: Int, rank: Int, researcher: String, value: String): RankingRow =
    RankingRow(position, rank, researcher, value, ref(researcher), Vector(researcher))

  /**
   * A complete, topic-filtered DISTINCT_COAUTHOR_COUNT ranking of five eligible researchers, limit
   * 2: researcherA (7) is rank 1; researcherB and researcherC tie at 5 (rank 2), one in the rows
   * and one at the cut.
   */
  val rankingRecord: RankingRecord = RankingRecord(
    schemaVersion = 1,
    metric = CollaborationMetric.DistinctCoauthorCount,
    bridgeMeasure = None,
    windowLabel = "w2020-2025",
    graphRunId = BatchRunId,
    metricPolicyVersion = Some(GraphPolicy),
    metricScope = MetricScope.WholeWindow,
    eligibilityFilter = Some(rankingFilter),
    source = "NEPTUNE_ELIGIBILITY_DYNAMODB_METRICS",
    candidateCap = 1000,
    limit = 2,
    eligibleSetSize = Some(5L),
    evaluated = 5L,
    complete = true,
    incompleteReason = None,
    rows = Vector(row(1, 1, researcherA, "7"), row(2, 2, tiedPair(0), "5")),
    tiesAtCut = Vector(row(3, 2, tiedPair(1), "5")),
    excluded = Vector.empty
  )

  val rankingEvidence: EvidenceItem = RankingEvidence
    .item(
      rankingRecord,
      derivedProvenance(
        IdEncoding.sortedDistinct(Vector(researcherA, researcherB, researcherC)),
        Some(GraphPolicy)
      )
    )
    .toOption
    .get

  val PathUri =
    s"s3://example-derived-bucket-placeholder/derived/scholarchain/snapshot=$BatchRunSnapshot/paths/part-00000.json"

  /** A path from researcherB to researcherD through researcherA (source to target). */
  val graphPath: Vector[String] = Vector(researcherB, researcherA, researcherD)

  val pathEvidenceItem: EvidenceItem = EvidenceItem(
    evidenceId =
      StableIds.evidence(EvidenceType.GraphPath, PathUri, None, None, Some(graphPath)).toOption.get,
    schemaVersion = 1,
    evidenceType = EvidenceType.GraphPath,
    workId = None,
    sourceUri = PathUri,
    chunkId = None,
    graphPath = Some(graphPath),
    score = 1.0,
    text = None,
    provenance = derivedProvenance(Vector(researcherA), Some(GraphPolicy))
  )

  val bundleItems: Vector[EvidenceItem] =
    Vector(edgeEvidence, chunkEvidence, rankingEvidence, pathEvidenceItem)

  val rankingBundle: EvidenceBundle = EvidenceBundle(
    bundleId = StableIds.evidenceBundle(queryId, bundleItems.map(_.evidenceId)).toOption.get,
    schemaVersion = 1,
    queryId = queryId,
    items = bundleItems,
    provenance = runtimeProvenance(IdEncoding.sortedDistinct(bundleItems.map(_.evidenceId)))
  )

  /** A claim of `queryId` with an ID that matches its ordinal and text. */
  def claim(
      ordinal: Int,
      text: String,
      status: VerificationStatus,
      assertions: Vector[ClaimAssertion]
  ): AnswerClaim = {
    val ev = IdEncoding.sortedDistinct(assertions.flatMap(_.evidenceIds))
    AnswerClaim(
      claimId = StableIds.claim(queryId, ordinal, text).toOption.get,
      schemaVersion = 1,
      queryId = queryId,
      ordinal = ordinal,
      text = text,
      evidenceIds = ev,
      verificationStatus = status,
      uncertainty =
        if (status == VerificationStatus.Verified) None else Some("Not every part is supported."),
      provenance = runtimeProvenance(ev),
      assertions = assertions
    )
  }

  /** A VERIFIED RANK_POSITION assertion of the tied researcher at the cut (competition rank 2). */
  val rankAssertion: ClaimAssertion = ClaimAssertion(
    subjectId = tiedPair(1),
    predicate = ClaimPredicate.RankPosition,
    value = "2",
    objectId = None,
    measure = Some("DISTINCT_COAUTHOR_COUNT"),
    windowLabel = Some("w2020-2025"),
    metricScope = Some(MetricScope.WholeWindow),
    eligibilityFilters = Vector(rankingFilter),
    evidenceIds = Vector(rankingEvidence.evidenceId)
  )

  /** A VERIFIED PATH_HOP assertion: hop 2 of `graphPath` (researcherA to researcherD). */
  val hopAssertion: ClaimAssertion = ClaimAssertion(
    subjectId = researcherA,
    predicate = ClaimPredicate.PathHop,
    value = "2",
    objectId = Some(researcherD),
    measure = None,
    windowLabel = Some("w2020-2025"),
    metricScope = Some(MetricScope.WholeWindow),
    eligibilityFilters = Vector.empty,
    evidenceIds = Vector(pathEvidenceItem.evidenceId)
  )

  val RankingAnswerText = "Among topic researchers, the tied researcher ranks second."

  /** A VERIFIED answer over `rankingBundle`: the collaboration claim, a rank and a path hop. */
  def answerOver(claims: Vector[AnswerClaim]): AnswerResponse = AnswerResponse(
    answerId = StableIds.answer(queryId, rankingBundle.bundleId, RankingAnswerText).toOption.get,
    schemaVersion = 1,
    queryId = queryId,
    answerText = RankingAnswerText,
    claims = claims,
    evidenceBundleId = rankingBundle.bundleId,
    verificationStatus =
      if (claims.forall(_.verificationStatus == VerificationStatus.Verified))
        VerificationStatus.Verified
      else VerificationStatus.PartiallySupported,
    uncertainty =
      if (claims.forall(_.verificationStatus == VerificationStatus.Verified)) None
      else Some("Some claims are only partly supported."),
    modelVersion = "offline-deterministic-1",
    provenance = runtimeProvenance(Vector(rankingBundle.bundleId)),
    reasonCodes = Vector.empty,
    abstained = false
  )

  val rankingAnswer: AnswerResponse = answerOver(
    Vector(
      answerClaim,
      claim(
        1,
        "The tied researcher ranks second.",
        VerificationStatus.Verified,
        Vector(rankAssertion)
      ),
      claim(2, "Hop 2 of the path is A to D.", VerificationStatus.Verified, Vector(hopAssertion))
    )
  )

  /** An abstaining answer: identity ambiguous, no claims (valid). */
  val AbstainText = "The name 'J. Carberry' matches more than one researcher; no answer is given."

  val abstainedAnswer: AnswerResponse = {
    AnswerResponse(
      answerId = StableIds.answer(queryId, evidenceBundle.bundleId, AbstainText).toOption.get,
      schemaVersion = 1,
      queryId = queryId,
      answerText = AbstainText,
      claims = Vector.empty,
      evidenceBundleId = evidenceBundle.bundleId,
      verificationStatus = VerificationStatus.Unsupported,
      uncertainty = Some("Researcher identity is ambiguous; see the resolution candidates."),
      modelVersion = "offline-deterministic-1",
      provenance = runtimeProvenance(Vector(evidenceBundle.bundleId)),
      reasonCodes = Vector(AnswerReasonCode.IdentityAmbiguous),
      abstained = true
    )
  }
}
