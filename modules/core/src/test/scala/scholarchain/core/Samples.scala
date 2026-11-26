package scholarchain.core

import scholarchain.core.ids.{IdEncoding, IdentityAnchor, Namespace, StableIds}
import scholarchain.core.model.*

/**
 * Synthetic sample records (not real dataset records). Identifiers use syntax-only placeholders:
 * the DOI uses Crossref's example prefix 10.5555, the ORCID is ORCID's documented example ID
 * (fictional researcher Josiah Carberry), and DBLP keys, OpenAlex IDs and buckets are invented
 * placeholders. Every sample is valid; tests derive invalid variants with `copy`.
 */
object Samples {

  private def get[A](e: Either[String, A]): A = e.fold(m => throw new AssertionError(m), identity)

  val BatchRunId = "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"
  val RuntimeRunId = "run1:7a0d5e62-1c3b-4f8e-a4d9-2b6c8e1f0a35"
  // Snapshot labels of derived records: run-<uuid> of the run ID (shared contract S3a).
  val BatchRunSnapshot = "run-3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"
  val RuntimeRunSnapshot = "run-7a0d5e62-1c3b-4f8e-a4d9-2b6c8e1f0a35"
  val DblpSnapshot = "2026-10-01"
  val OpenAlexSnapshot = "2026-09-30"
  val GraphPolicy = "graph-policy-1"
  val ErPolicy = "er-policy-1"
  val DblpKey = "conf/example/CarberryS24"
  val DblpKey2 = "journals/example/CarberryS23"

  val dblpProvenance: Provenance = Provenance(
    sourceType = SourceType.Dblp,
    snapshot = DblpSnapshot,
    sourceRecordIds = Vector(DblpKey),
    runId = BatchRunId,
    schemaVersion = 1,
    upstreamSnapshots = Vector.empty,
    policyVersion = None
  )

  def derivedProvenance(sourceIds: Vector[String], policy: Option[String]): Provenance =
    Provenance(
      sourceType = SourceType.ScholarChain,
      snapshot = BatchRunSnapshot,
      sourceRecordIds = sourceIds,
      runId = BatchRunId,
      schemaVersion = 1,
      upstreamSnapshots = Vector(
        SnapshotRef(SourceType.Dblp, DblpSnapshot),
        SnapshotRef(SourceType.OpenAlex, OpenAlexSnapshot)
      ),
      policyVersion = policy
    )

  def runtimeProvenance(sourceIds: Vector[String]): Provenance = Provenance(
    sourceType = SourceType.ScholarChain,
    snapshot = RuntimeRunSnapshot,
    sourceRecordIds = sourceIds,
    runId = RuntimeRunId,
    schemaVersion = 1,
    upstreamSnapshots = Vector(SnapshotRef(SourceType.ScholarChain, BatchRunSnapshot)),
    policyVersion = None
  )

  val Doi = "10.5555/12345678"
  val workId: String = get(StableIds.work(Namespace.Doi, Doi))
  val workId2: String = get(StableIds.work(Namespace.Dblp, DblpKey2))
  val venueId: String = get(StableIds.venue(Namespace.Dblp, "conf/example"))
  val institutionId: String = get(StableIds.institution("I1000000001"))
  val topicId: String = get(StableIds.topic("T10001"))
  val Orcid = "0000-0002-1825-0097"
  val researcherA: String = get(StableIds.researcherFromOrcid(Orcid))
  // Synthetic placeholder PID and the synthetic DBLP person record that yields it (CONTRACTS.md
  // section 3.6). No real DBLP person record or real-world match is claimed.
  val DblpPid = "00/0001"
  val DblpPersonKey = "homepages/00/0001"
  val dblpPersonRecordRef: String = get(StableIds.dblpPersonRecord(DblpPid))
  val anchorB: IdentityAnchor = IdentityAnchor.DblpPerson(DblpPid)
  val researcherB: String = get(StableIds.scholarChainResearcher(anchorB))
  val mention1: String = get(StableIds.authorMention(SourceType.Dblp, DblpKey, 1))
  val mention2: String = get(StableIds.authorMention(SourceType.Dblp, DblpKey, 2))

  val authorMention1: AuthorMention = AuthorMention(
    mentionId = mention1,
    schemaVersion = 1,
    workId = workId,
    position = 1,
    rawName = "Josiah Carberry",
    normalizedName = "josiah carberry",
    orcid = Some(Orcid),
    sourceAuthorIds = Vector.empty,
    institutionIds = Vector(institutionId),
    provenance = dblpProvenance
  )

  val authorMention2: AuthorMention = AuthorMention(
    mentionId = mention2,
    schemaVersion = 1,
    workId = workId,
    position = 2,
    rawName = "Alex Sample",
    normalizedName = "alex sample",
    orcid = None,
    // The supported DBLP format, the bulk XML (dblp.xml under dblp.dtd), declares no pid
    // attribute on author, so a DBLP-ingest mention of that format carries no source-supplied PID
    // (CONTRACTS.md section 3.6, review 02 NEW-L7; audit 05 finding 1).
    sourceAuthorIds = Vector.empty,
    institutionIds = Vector.empty,
    provenance = dblpProvenance
  )

  val workRecord: WorkRecord = WorkRecord(
    workId = workId,
    schemaVersion = 1,
    source = SourceType.Dblp,
    sourceRecordId = DblpKey,
    title = "A Synthetic Study of Coauthorship Contracts",
    normalizedTitle = "a synthetic study of coauthorship contracts",
    year = Some(2024),
    venueId = Some(venueId),
    doi = Some(Doi),
    arxivId = None,
    authors = Vector(authorMention1, authorMention2),
    abstractTextRef = None,
    provenance = dblpProvenance
  )

  val matchDecisionId: String =
    get(StableIds.matchDecision(mention2, researcherB, ErPolicy, BatchRunId))

  /**
   * The same mention after entity resolution linked a DBLP person record to it (CONTRACTS.md
   * section 3.6, review 02 NEW-L7). Only this derived form carries a `dblp-pid`, and it is
   * entity-resolution-attached by a name-based decision, not supplied by the source. Its provenance
   * makes the link visible: a SCHOLARCHAIN record of the entity-resolution policy, built from the
   * ingest mention, the recorded match decision (`md1:`) and the DBLP person record that yields the
   * PID (`src1:dblp:homepages/00/0001`, review 03 R3-L1).
   */
  val linkedAuthorMention2: AuthorMention = authorMention2.copy(
    sourceAuthorIds = Vector(ExternalId("dblp-pid", DblpPid)),
    provenance = derivedProvenance(
      IdEncoding.sortedDistinct(Vector(mention2, matchDecisionId, dblpPersonRecordRef)),
      Some(ErPolicy)
    )
  )

  val canonicalResearcher: CanonicalResearcher = CanonicalResearcher(
    researcherId = researcherB,
    schemaVersion = 1,
    displayName = "Alex Sample",
    // Only the name the cited mention carries; no unsourced variant (audit 05 finding 7).
    nameVariants = Vector("Alex Sample"),
    orcid = None,
    identityAnchor = ExternalId("dblp-pid", DblpPid),
    externalIds = Vector(ExternalId("dblp-pid", DblpPid)),
    mentionIds = IdEncoding.sortedDistinct(Vector(mention2)),
    institutionIds = Vector.empty,
    policyVersion = ErPolicy,
    provenance = derivedProvenance(
      IdEncoding.sortedDistinct(Vector(mention2, matchDecisionId, dblpPersonRecordRef)),
      Some(ErPolicy)
    )
  )

  val authorship: AuthorshipRecord = AuthorshipRecord(
    authorshipId = get(StableIds.authorship(workId, mention2, researcherB)),
    schemaVersion = 1,
    workId = workId,
    mentionId = mention2,
    researcherId = researcherB,
    position = 2,
    matchDecisionId = Some(matchDecisionId),
    confidence = 0.98,
    provenance = derivedProvenance(Vector(mention2), Some(ErPolicy))
  )

  val publicationTeam: PublicationTeam = PublicationTeam(
    workId = workId,
    schemaVersion = 1,
    year = Some(2024),
    researcherIds = IdEncoding.sortedDistinct(Vector(researcherB, researcherA)),
    authorCount = 2,
    provenance = derivedProvenance(Vector(workId), Some(ErPolicy))
  )

  val pairCandidate: CoauthorPairCandidate = CoauthorPairCandidate(
    researcherA = researcherA,
    researcherB = researcherB,
    schemaVersion = 1,
    workIds = IdEncoding.sortedDistinct(Vector(workId, workId2)),
    undatedWorkIds = Vector.empty,
    firstYear = Some(2023),
    lastYear = Some(2024),
    provenance =
      derivedProvenance(IdEncoding.sortedDistinct(Vector(workId, workId2)), Some(GraphPolicy))
  )

  val coauthorEdgeId: String =
    get(StableIds.coauthorEdge(researcherA, researcherB, 2020, 2025, GraphPolicy))

  val coauthorEdge: CoauthorEdge = CoauthorEdge(
    edgeId = coauthorEdgeId,
    schemaVersion = 1,
    researcherA = researcherA,
    researcherB = researcherB,
    windowStartYear = 2020,
    windowEndYear = 2025,
    policyVersion = GraphPolicy,
    jointPublicationCount = 2L,
    firstCollaborationYear = 2023,
    lastCollaborationYear = 2024,
    representativeWorkIds = IdEncoding.sortedDistinct(Vector(workId, workId2)),
    workIdsComplete = true,
    supportingWorksRef = None,
    excludedUndatedWorkCount = 0L,
    provenance =
      derivedProvenance(IdEncoding.sortedDistinct(Vector(workId, workId2)), Some(GraphPolicy))
  )

  val researcherMetrics: ResearcherMetrics = ResearcherMetrics(
    researcherId = researcherA,
    schemaVersion = 1,
    publicationCount = 3L,
    distinctCoauthorCount = 2L,
    totalCoauthorOccurrences = 4L,
    averageCoauthorsPerPaper = 4.0 / 3.0,
    maximumCoauthorsOnOnePaper = 2L,
    weightedDegree = 3.0,
    componentId = "component-0001",
    communityId = Some("community-0007"),
    bridgeScore = Some(0.25),
    coreness = Some(1),
    windowStartYear = 2020,
    windowEndYear = 2025,
    policyVersion = GraphPolicy,
    excludedUndatedWorkCount = 0L,
    provenance = derivedProvenance(Vector(coauthorEdgeId), Some(GraphPolicy))
  )

  val venue: Venue = Venue(
    venueId = venueId,
    schemaVersion = 1,
    name = "Example Conference on Synthetic Records",
    venueType = VenueType.Conference,
    externalIds = Vector(ExternalId("dblp", "conf/example")),
    provenance = dblpProvenance
  )

  private val openAlexProvenance: Provenance = Provenance(
    sourceType = SourceType.OpenAlex,
    snapshot = OpenAlexSnapshot,
    sourceRecordIds = Vector("I1000000001"),
    runId = BatchRunId,
    schemaVersion = 1,
    upstreamSnapshots = Vector.empty,
    policyVersion = None
  )

  val institution: Institution = Institution(
    institutionId = institutionId,
    schemaVersion = 1,
    name = "Example Institute of Placeholder Studies",
    countryCode = Some("CA"),
    externalIds = Vector(ExternalId("openalex", "I1000000001")),
    provenance = openAlexProvenance
  )

  val topic: Topic = Topic(
    topicId = topicId,
    schemaVersion = 1,
    name = "Synthetic Collaboration Networks",
    parentTopicId = None,
    externalIds = Vector(ExternalId("openalex", "T10001")),
    provenance = openAlexProvenance.copy(sourceRecordIds = Vector("T10001"))
  )

  /**
   * The decision that links the DBLP-ingest mention (am1, position 2), which has no source-supplied
   * PID, to the researcher anchored on PID 00/0001 (review 03 R3-L1). Its only feature is candidate
   * name evidence: the mention's exact name string, suffix included, equals a name on the DBLP
   * person record `homepages/00/0001`. Name equality is not PID evidence and not by itself proof of
   * identity (CONTRACTS.md section 3.6). Both inputs are cited in provenance.
   *
   * `ACCEPTED` with confidence 0.98 is an illustrative placeholder for a Phase 5 policy outcome,
   * not a claim that name equality proves identity; whether name evidence suffices to accept is
   * Phase 5 policy and a human decision (audit 05 finding 3). The PID on the linked mention was
   * attached by this name-based decision, not supplied by the source. The researcher's PID anchor
   * names the person record (the PID is its key, which is source-backed), while the mention's
   * membership in the cluster is name-based. The feature, rule and reason-code names are
   * illustrative of the Phase 5 policy, not the policy itself; the person record and the match are
   * synthetic.
   */
  val matchDecision: MatchDecision = MatchDecision(
    decisionId = matchDecisionId,
    schemaVersion = 1,
    sourceId = mention2,
    targetId = researcherB,
    features = Map("dblpPersonNameExact" -> 1.0),
    rulesFired = Vector("exact-dblp-person-name"),
    modelVersion = None,
    decision = MatchOutcome.Accepted,
    confidence = 0.98,
    reasonCodes = Vector("DBLP_PERSON_NAME_EXACT"),
    policyVersion = ErPolicy,
    decidedAt = "2026-11-05T12:00:00Z",
    runId = BatchRunId,
    provenance = derivedProvenance(
      IdEncoding.sortedDistinct(Vector(mention2, dblpPersonRecordRef)),
      Some(ErPolicy)
    )
  )

  val graphNode: GraphNode = GraphNode(
    nodeId = researcherA,
    schemaVersion = 1,
    nodeType = GraphNodeType.Researcher,
    label = "Josiah Carberry",
    properties = Map("orcid" -> Orcid),
    provenance = derivedProvenance(Vector(mention1), Some(ErPolicy))
  )

  val graphEdge: GraphEdge = GraphEdge(
    edgeId = get(
      StableIds.graphEdge(
        GraphEdgeType.CoauthoredWith,
        researcherA,
        researcherB,
        GraphPolicy,
        Vector(coauthorEdgeId)
      )
    ),
    schemaVersion = 1,
    fromId = researcherA,
    edgeType = GraphEdgeType.CoauthoredWith,
    toId = researcherB,
    policyVersion = GraphPolicy,
    sourceEvidenceIds = Vector(coauthorEdgeId),
    properties = Map(
      "jointPublicationCount" -> "2",
      "firstCollaborationYear" -> "2023",
      "lastCollaborationYear" -> "2024",
      "supportingWorkIds" -> IdEncoding.sortedDistinct(Vector(workId, workId2)).mkString(" ")
    ),
    provenance = derivedProvenance(Vector(coauthorEdgeId), Some(GraphPolicy))
  )

  val AbstractText = "Synthetic abstract text about coauthorship contracts."
  val chunkId: String = get(
    StableIds.textUnit(
      workId,
      DblpSnapshot,
      DocumentType.WorkAbstract,
      Some(0),
      IdEncoding.textHash(AbstractText)
    )
  )

  val EdgeUri =
    s"s3://example-derived-bucket-placeholder/derived/scholarchain/snapshot=$BatchRunSnapshot/coauthor-edges/part-00000.json"
  val ChunkUri =
    s"s3://example-derived-bucket-placeholder/derived/scholarchain/snapshot=$BatchRunSnapshot/chunks/part-00000.json"

  val edgeEvidence: EvidenceItem = EvidenceItem(
    evidenceId = get(
      StableIds.evidence(
        EvidenceType.CoauthorEdge,
        EdgeUri,
        None,
        None,
        Some(Vector(researcherA, researcherB))
      )
    ),
    schemaVersion = 1,
    evidenceType = EvidenceType.CoauthorEdge,
    workId = None,
    sourceUri = EdgeUri,
    chunkId = None,
    graphPath = Some(Vector(researcherA, researcherB)),
    score = 1.0,
    text = None,
    provenance = derivedProvenance(Vector(coauthorEdgeId), Some(GraphPolicy))
  )

  val chunkEvidence: EvidenceItem = EvidenceItem(
    evidenceId =
      get(StableIds.evidence(EvidenceType.TextChunk, ChunkUri, Some(workId), Some(chunkId), None)),
    schemaVersion = 1,
    evidenceType = EvidenceType.TextChunk,
    workId = Some(workId),
    sourceUri = ChunkUri,
    chunkId = Some(chunkId),
    graphPath = None,
    score = 0.82,
    text = Some(AbstractText),
    provenance = derivedProvenance(Vector(workId), None)
  )

  val Question = "Have Josiah Carberry and Alex Sample published together between 2020 and 2025?"
  val queryId: String = get(StableIds.queryPlan(RuntimeRunId, Question))

  val queryPlan: QueryPlan = QueryPlan(
    queryId = queryId,
    schemaVersion = 1,
    question = Question,
    steps = Vector(
      QueryStep(
        QueryOperation.ResearcherLookup,
        Map("researcherName" -> "Josiah Carberry", "secondResearcherName" -> "Alex Sample")
      ),
      QueryStep(QueryOperation.DirectCollaboration, Map.empty)
    ),
    researcherIds = Vector(researcherA, researcherB),
    windowStartYear = Some(2020),
    windowEndYear = Some(2025),
    plannerVersion = "planner-prompt-1",
    provenance = runtimeProvenance(Vector(researcherA, researcherB))
  )

  val evidenceIds: Vector[String] = Vector(edgeEvidence.evidenceId, chunkEvidence.evidenceId)

  val evidenceBundle: EvidenceBundle = EvidenceBundle(
    bundleId = get(StableIds.evidenceBundle(queryId, evidenceIds)),
    schemaVersion = 1,
    queryId = queryId,
    items = Vector(edgeEvidence, chunkEvidence),
    provenance = runtimeProvenance(IdEncoding.sortedDistinct(evidenceIds))
  )

  val ClaimText = "Josiah Carberry and Alex Sample coauthored 2 works, in 2023 and 2024."

  val answerClaim: AnswerClaim = AnswerClaim(
    claimId = get(StableIds.claim(queryId, 0, ClaimText)),
    schemaVersion = 1,
    queryId = queryId,
    ordinal = 0,
    text = ClaimText,
    evidenceIds = Vector(edgeEvidence.evidenceId),
    verificationStatus = VerificationStatus.Verified,
    uncertainty = None,
    provenance = runtimeProvenance(Vector(edgeEvidence.evidenceId)),
    assertions = Vector(
      ClaimAssertion(
        subjectId = researcherA,
        predicate = ClaimPredicate.DirectCollaboration,
        value = "2",
        objectId = Some(researcherB),
        measure = None,
        windowLabel = Some("w2020-2025"),
        metricScope = Some(MetricScope.WholeWindow),
        eligibilityFilters = Vector.empty,
        evidenceIds = Vector(edgeEvidence.evidenceId)
      )
    )
  )

  val AnswerText = "Yes. They coauthored 2 works in the 2020-2025 window (2023 and 2024)."

  val answerResponse: AnswerResponse = AnswerResponse(
    answerId = get(StableIds.answer(queryId, evidenceBundle.bundleId, AnswerText)),
    schemaVersion = 1,
    queryId = queryId,
    answerText = AnswerText,
    claims = Vector(answerClaim),
    evidenceBundleId = evidenceBundle.bundleId,
    verificationStatus = VerificationStatus.Verified,
    uncertainty = None,
    modelVersion = "example-answer-model-placeholder",
    provenance = runtimeProvenance(Vector(evidenceBundle.bundleId)),
    reasonCodes = Vector.empty,
    abstained = false
  )

  val RawUri = s"s3://example-raw-bucket-placeholder/raw/dblp/snapshot=$DblpSnapshot/"

  val runManifest: RunManifest = RunManifest(
    runId = BatchRunId,
    schemaVersion = 1,
    stage = "hadoop-ingest",
    codeVersion = "example-code-version",
    startedAt = "2026-11-05T12:00:00Z",
    inputs = Vector(RunInput(SourceType.Dblp, DblpSnapshot, RawUri)),
    parentRunIds = Vector.empty,
    policyVersions = Map("graph" -> GraphPolicy),
    parameters = Map("maxListedWorks" -> "100"),
    provenance = Provenance(
      sourceType = SourceType.ScholarChain,
      snapshot = BatchRunSnapshot,
      sourceRecordIds = Vector(s"ds1:dblp:$DblpSnapshot"),
      runId = BatchRunId,
      schemaVersion = 1,
      upstreamSnapshots = Vector(SnapshotRef(SourceType.Dblp, DblpSnapshot)),
      policyVersion = None
    )
  )
}
