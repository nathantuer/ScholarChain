package scholarchain.core

import scholarchain.core.ids.{IdEncoding, Namespace, StableIds}
import scholarchain.core.model.*

/**
 * Synthetic Phase 6 samples (CONTRACTS.md sections 5.12-5.16; approved 2026-11-21 (G6-0,
 * DP-4/DP-6)). Placeholders only, built on [[Samples]]. Every sample is valid.
 */
object Phase6Samples {

  private def get[A](e: Either[String, A]): A = e.fold(m => throw new AssertionError(m), identity)

  import Samples.{researcherA, researcherB, workId, GraphPolicy, BatchRunId, RuntimeRunId}

  val Window: TimeWindow = get(TimeWindow.of(2020, 2025))
  val CommunityPolicy = "graph-community-policy-1"
  val EmptySha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
  val PartSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

  def provenance(sourceIds: Vector[String]): Provenance =
    Samples.derivedProvenance(sourceIds, Some(GraphPolicy))

  // Section 5.12.
  val swDblp: String = get(StableIds.sourceWork(SourceType.Dblp, Samples.DblpKey))
  val swCrossref: String = get(StableIds.sourceWork(SourceType.Crossref, Samples.Doi))
  val dblpWorkId: String = get(StableIds.work(Namespace.Dblp, Samples.DblpKey))

  val resolvedWork: ResolvedWork = ResolvedWork(
    sourceWorkId = swDblp,
    schemaVersion = 1,
    recordWorkId = dblpWorkId,
    resolvedWorkId = workId,
    clusterSourceWorkIds = IdEncoding.sortedDistinct(Vector(swDblp, swCrossref)),
    matchDecisionIds = Vector(Samples.matchDecisionId),
    policyVersion = ResolvedWork.PolicyVersion,
    runId = BatchRunId
  )

  // Section 6.4.
  val runComplete: RunComplete = RunComplete(
    format = "run-complete-v1",
    runId = BatchRunId,
    stage = "entity-resolution",
    parentRunIds = IdEncoding.sortedDistinct(Vector(RuntimeRunId)),
    policyVersions =
      Map("cluster" -> "er-cluster-v1", "resolved-works" -> ResolvedWork.PolicyVersion),
    codeVersion = "scholarchain-entity-resolution/example",
    files = Vector(
      RunCompleteFile("authorships/_SUCCESS", 0L, EmptySha, None),
      RunCompleteFile("authorships/part-00000.jsonl.gz", 120L, PartSha, Some(2L)),
      RunCompleteFile("run-manifest.json", 900L, PartSha, None)
    )
  )

  // Section 5.14.
  val metricsV2: ResearcherMetricsV2 = ResearcherMetricsV2(
    researcherId = researcherA,
    schemaVersion = 2,
    publicationCount = 3L,
    distinctCoauthorCount = 2L,
    totalCoauthorOccurrences = 4L,
    averageCoauthorsPerPaper = 4.0 / 3.0,
    maximumCoauthorsOnOnePaper = 2L,
    weightedDegree = 3.0,
    componentId = researcherA,
    communityId = Some(researcherA),
    bridgeScore = Some(0.5),
    coreness = Some(1),
    windowStartYear = 2020,
    windowEndYear = 2025,
    policyVersion = GraphPolicy,
    excludedUndatedWorkCount = 0L,
    provenance = provenance(Vector(Samples.coauthorEdgeId)).copy(schemaVersion = 2),
    windowLabel = "w2020-2025",
    maxTeamWorkIds = Vector(workId),
    maxTeamWorkIdsComplete = true,
    maxTeamWorksRef = None,
    ambiguousCoauthorLinks = 0L,
    bridgeMeasure = Some(BridgeMeasure.ParticipationCoefficient),
    identityStatus = IdentityStatus.Clustered
  )

  // Section 5.15.
  val componentMembership: ComponentMembership = ComponentMembership(
    researcherId = researcherB,
    schemaVersion = 1,
    windowLabel = Window.label,
    componentId = researcherA,
    componentSize = 2L,
    isLargest = true,
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )

  val componentSummary: ComponentSummary = ComponentSummary(
    windowLabel = Window.label,
    schemaVersion = 1,
    researchers = 2L,
    components = 1L,
    largestComponentSize = 2L,
    largestComponentFraction = 1.0,
    singletons = 0L,
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )

  val communityMembership: CommunityMembership = CommunityMembership(
    researcherId = researcherB,
    schemaVersion = 1,
    windowLabel = Window.label,
    communityId = researcherA,
    communitySize = 2L,
    algorithm = "label-propagation-v1",
    iterations = 3,
    converged = true,
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )

  val crossCommunityEdge: CrossCommunityEdge = CrossCommunityEdge(
    schemaVersion = 1,
    windowLabel = Window.label,
    communityA = researcherA,
    communityB = researcherB,
    jointPublicationCount = 1L,
    policyVersion = CommunityPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )

  val bridgeMetric: BridgeMetric = BridgeMetric(
    researcherId = researcherB,
    schemaVersion = 1,
    windowLabel = Window.label,
    measure = BridgeMeasure.ParticipationCoefficient,
    value = 0.5,
    parameters = Map("communityAlgorithm" -> "label-propagation-v1"),
    definitionRef = "CONTRACTS.md#5.15-bridge-measures",
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )

  val coreness: Coreness = Coreness(
    researcherId = researcherB,
    schemaVersion = 1,
    windowLabel = Window.label,
    coreness = 1,
    algorithm = "kcore-peeling-v1",
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )

  val pathId: String = get(
    StableIds.pathEvidence(
      2020,
      2025,
      GraphPolicy,
      6,
      researcherA,
      researcherB,
      PathStatus.Found,
      Vector(researcherA, researcherB)
    )
  )

  val pathEvidence: PathEvidence = PathEvidence(
    pathId = pathId,
    schemaVersion = 1,
    windowLabel = Window.label,
    sourceResearcherId = researcherA,
    targetResearcherId = researcherB,
    status = PathStatus.Found,
    hops = Some(1),
    researcherIds = Vector(researcherA, researcherB),
    edgeIds = Vector(Samples.graphEdge.edgeId),
    shortestPathCount = Some(1L),
    maxHops = 6,
    tieBreak = "smallest-researcher-id-sequence-v1",
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.graphEdge.edgeId))
  )

  val pathLengthEstimate: PathLengthEstimate = PathLengthEstimate(
    windowLabel = Window.label,
    schemaVersion = 1,
    componentId = researcherA,
    componentSize = 2L,
    sampledSources = 2L,
    seed = 42L,
    maxHops = 6,
    averagePathLength = Some(1.0),
    effectiveDiameter90 = Some(1.0),
    hopHistogram = Vector(HopCount(1, 2L)),
    truncated = false,
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )

  val temporalChange: TemporalChange = TemporalChange(
    researcherId = researcherB,
    schemaVersion = 1,
    fromWindow = "w2016-2020",
    toWindow = "w2021-2026",
    metric = CollaborationMetric.PublicationCount,
    fromValue = Some(1.0),
    toValue = Some(3.0),
    delta = Some(2.0),
    comparabilityNote = "Windows differ in length (5 and 6 years); counts are not normalized.",
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )

  /**
   * DR6-1 option A: researcher B's community is {A, B} in w2016-2020 and {B, C, D} in w2021-2026,
   * so |A| = 2, |B| = 3, |A ∩ B| = 1, |A ∪ B| = 4 and the overlap is 1/4.
   */
  val temporalMembershipChange: TemporalMembershipChange = TemporalMembershipChange(
    researcherId = researcherB,
    schemaVersion = 1,
    fromWindow = "w2016-2020",
    toWindow = "w2021-2026",
    measure = TemporalMembershipMeasure.CommunityMembershipJaccard,
    fromValue = Some(2.0),
    toValue = Some(3.0),
    delta = Some(1.0),
    overlap = Some(0.25),
    comparabilityNote =
      "Member sets are compared, never community IDs; windows differ in length (5 and 6 years).",
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )

  val SummaryTemplate = "researcher-summary-template-v1"
  val SummaryText = "Josiah Carberry has 3 works and 2 distinct coauthors in w2020-2025."

  val summaryId: String = get(
    StableIds.semanticSummary(
      SummarySubjectType.Researcher,
      researcherA,
      2020,
      2025,
      SummaryTemplate,
      IdEncoding.textHash(SummaryText),
      Samples.evidenceIds
    )
  )

  val semanticSummary: SemanticSummary = SemanticSummary(
    summaryId = summaryId,
    schemaVersion = 1,
    windowLabel = Window.label,
    subjectType = SummarySubjectType.Researcher,
    subjectId = researcherA,
    text = SummaryText,
    textRef = None,
    evidenceIds = IdEncoding.sortedDistinct(Samples.evidenceIds),
    metricsUsed = Map("distinctCoauthorCount" -> "2", "publicationCount" -> "3"),
    templateVersion = SummaryTemplate,
    policyVersion = GraphPolicy,
    provenance = provenance(IdEncoding.sortedDistinct(Samples.evidenceIds))
  )

  /** Position 2 of the Crossref source record of the sample work (section 5.15, D6-3 evidence). */
  val crossrefMention2: String = get(StableIds.authorMention(SourceType.Crossref, Samples.Doi, 2))

  val integrityViolation: IntegrityViolation = IntegrityViolation(
    code = IntegrityViolation.DuplicateSlotSplitIdentity,
    schemaVersion = 1,
    windowLabel = Window.label,
    entityIds = IdEncoding.sortedDistinct(
      Vector(researcherA, researcherB, Samples.mention2, crossrefMention2)
    ),
    detail = s"slot ($workId, position 2) is held by two researchers; source records " +
      s"$swDblp (authorCount 2) and $swCrossref (authorCount 2)",
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.authorship.authorshipId))
  )

  val LoadUri: String =
    "s3://example-graph-bucket-placeholder/graph/exports/type=neptune-csv/window=all/" +
      s"run=${Samples.BatchRunSnapshot}/researcher-vertices.csv"

  val loadManifest: LoadManifest = LoadManifest(
    target = LoadTarget.Neptune,
    schemaVersion = 1,
    format = "neptune-gremlin-csv-v1",
    runId = BatchRunId,
    files = Vector(LoadFile(LoadUri, PartSha, 512L, 2L)),
    schemaVersions = Map("GraphEdge" -> 1, "GraphNode" -> 1),
    policyVersion = GraphPolicy,
    provenance = provenance(Vector(Samples.coauthorEdgeId))
  )
}
