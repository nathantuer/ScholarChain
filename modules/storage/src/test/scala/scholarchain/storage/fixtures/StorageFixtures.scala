package scholarchain.storage.fixtures

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.{IdEncoding, Namespace, Pairs, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.RunCompletion
import scholarchain.core.model.*
import scholarchain.storage.ports.*
import scholarchain.storage.repo.KeyValueOps
import scholarchain.storage.retry.{ErrorClass, Retrier, RetryPolicy}
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore, InjectedFailure}
import scholarchain.storage.uri.S3Location

/** Hand-checkable fixtures for the S7-2 suites. Placeholders only; every record validates. */
object StorageFixtures {

  def get[A](e: Either[String, A]): A = e.fold(m => throw new AssertionError(m), identity)

  val GraphRunId = "run1:5a1e3c00-0000-4000-8000-00000000e301"
  val GraphRunLabel = "run-5a1e3c00-0000-4000-8000-00000000e301"
  val LoadRunA = "run1:00000000-0000-4000-8000-00000000000a"
  val LoadRunB = "run1:00000000-0000-4000-8000-00000000000b"
  val LoadRunC = "run1:00000000-0000-4000-8000-00000000000c"
  val OtherGraphRunId = "run1:00000000-0000-4000-8000-0000000000f2"
  val RuntimeRunId = "run1:7a0d5e62-1c3b-4f8e-a4d9-2b6c8e1f0a35"
  val RuntimeRunLabel = "run-7a0d5e62-1c3b-4f8e-a4d9-2b6c8e1f0a35"
  val GraphPolicy = "graph-policy-1"

  val Bucket = "example-graph-bucket"
  val GraphRoot = s"s3a://$Bucket/output/graph"
  val StoreRoot = "s3://example-store-bucket/scholarchain"

  val retrier: Retrier = Retrier.noWait(RetryPolicy.Default)

  def ops(t: KeyValueTable): KeyValueOps = KeyValueOps(t, retrier)

  def fakeTable(returnOldItem: Boolean = true): FakeKeyValueTable =
    new FakeKeyValueTable("scholarchain-example-test", returnOldItem = returnOldItem)

  def utf8(s: String): Array[Byte] = s.getBytes(StandardCharsets.UTF_8)
  def sha(s: String): String = IdEncoding.sha256Hex(utf8(s))

  val serverError: InjectedFailure = InjectedFailure(StoreError.serverError())
  val appliedServerError: InjectedFailure =
    InjectedFailure(StoreError.serverError(), applied = true)
  val raced: InjectedFailure =
    InjectedFailure(StoreError(ErrorClass.ConditionalWriteRaced, "Conflict", "409", Some(409)))

  // Researchers, works, provenance (the shapes of core's Samples).
  val Orcid = "0000-0002-1825-0097"
  val researcherA: String = get(StableIds.researcherFromOrcid(Orcid))
  val researcherB: String =
    get(
      StableIds.scholarChainResearcher(scholarchain.core.ids.IdentityAnchor.DblpPerson("00/0001"))
    )
  val workId: String = get(StableIds.work(Namespace.Doi, "10.5555/12345678"))
  val coauthorEdgeId: String =
    get(StableIds.coauthorEdge(researcherA, researcherB, 2020, 2025, GraphPolicy))

  val upstream: Vector[SnapshotRef] = Vector(
    SnapshotRef(SourceType.Dblp, "2026-10-01"),
    SnapshotRef(SourceType.OpenAlex, "2026-09-30")
  )

  def graphProvenance(ids: Vector[String], schemaVersion: Int = 1): Provenance =
    Provenance(
      SourceType.ScholarChain,
      GraphRunLabel,
      ids,
      GraphRunId,
      schemaVersion,
      upstream,
      Some(GraphPolicy)
    )

  def runtimeProvenance(ids: Vector[String]): Provenance =
    Provenance(
      SourceType.ScholarChain,
      RuntimeRunLabel,
      ids,
      RuntimeRunId,
      1,
      Vector(SnapshotRef(SourceType.ScholarChain, GraphRunLabel)),
      None
    )

  def metrics(
      windowLabel: String,
      start: Int,
      end: Int,
      researcher: String = researcherA
  ): ResearcherMetricsV2 =
    ResearcherMetricsV2(
      researcherId = researcher,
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
      windowStartYear = start,
      windowEndYear = end,
      policyVersion = GraphPolicy,
      excludedUndatedWorkCount = 0L,
      provenance = graphProvenance(Vector(coauthorEdgeId), 2),
      windowLabel = windowLabel,
      maxTeamWorkIds = Vector(workId),
      maxTeamWorkIdsComplete = true,
      maxTeamWorksRef = None,
      ambiguousCoauthorLinks = 0L,
      bridgeMeasure = Some(BridgeMeasure.ParticipationCoefficient),
      identityStatus = IdentityStatus.Clustered
    )

  // Runtime records.
  val Question = "Have Josiah Carberry and Alex Sample published together between 2020 and 2025?"
  val queryId: String = get(StableIds.queryPlan(RuntimeRunId, Question))

  val queryPlan: QueryPlan = QueryPlan(
    queryId = queryId,
    schemaVersion = 1,
    question = Question,
    steps = Vector(QueryStep(QueryOperation.DirectCollaboration, Map.empty)),
    researcherIds = Vector(researcherA, researcherB),
    windowStartYear = Some(2020),
    windowEndYear = Some(2025),
    plannerVersion = "planner-prompt-1",
    provenance = runtimeProvenance(Vector(researcherA, researcherB))
  )

  val EvidenceUri = "s3://example-store-bucket/scholarchain/graph/works/w.json"

  /** One WORK_METADATA evidence item whose optional `text` pads the bundle to a chosen size. */
  def evidence(text: Option[String], uri: String = EvidenceUri): EvidenceItem = EvidenceItem(
    evidenceId = get(StableIds.evidence(EvidenceType.WorkMetadata, uri, Some(workId), None, None)),
    schemaVersion = 1,
    evidenceType = EvidenceType.WorkMetadata,
    workId = Some(workId),
    sourceUri = uri,
    chunkId = None,
    graphPath = None,
    score = 1.0,
    text = text,
    provenance = runtimeProvenance(Vector(workId))
  )

  def bundle(text: Option[String], uri: String = EvidenceUri): EvidenceBundle = {
    val item = evidence(text, uri)
    EvidenceBundle(
      bundleId = get(StableIds.evidenceBundle(queryId, Vector(item.evidenceId))),
      schemaVersion = 1,
      queryId = queryId,
      items = Vector(item),
      provenance = runtimeProvenance(Vector(item.evidenceId))
    )
  }

  def canonicalBytes(b: EvidenceBundle): Long = utf8(Json.canonical(b)).length.toLong

  val AnswerText = "Yes. They coauthored 2 works in the 2020-2025 window."
  val ClaimText = "They coauthored 2 works."

  val EdgeEvidenceUri = "s3://example-store-bucket/scholarchain/graph/edges/coauthor.json"

  /**
   * The COAUTHOR_EDGE evidence item of the researcherA-researcherB edge (R-C9 n2): `graphPath` is
   * the canonical pair; it supports the fixture's DIRECT_COLLABORATION assertion.
   */
  val coauthorEdgeEvidence: EvidenceItem = {
    val (x, y) = get(Pairs.canonical(researcherA, researcherB))
    EvidenceItem(
      evidenceId = get(
        StableIds
          .evidence(EvidenceType.CoauthorEdge, EdgeEvidenceUri, None, None, Some(Vector(x, y)))
      ),
      schemaVersion = 1,
      evidenceType = EvidenceType.CoauthorEdge,
      workId = None,
      sourceUri = EdgeEvidenceUri,
      chunkId = None,
      graphPath = Some(Vector(x, y)),
      score = 1.0,
      text = None,
      provenance = runtimeProvenance(Vector(coauthorEdgeId))
    )
  }

  /** The bundle the fixture answer cites: one WORK_METADATA and one COAUTHOR_EDGE item. */
  val answerBundle: EvidenceBundle = {
    val items = Vector(evidence(None), coauthorEdgeEvidence)
    EvidenceBundle(
      bundleId = get(StableIds.evidenceBundle(queryId, items.map(_.evidenceId))),
      schemaVersion = 1,
      queryId = queryId,
      items = items,
      provenance = runtimeProvenance(items.map(_.evidenceId))
    )
  }

  val answerResponse: AnswerResponse = {
    val b = answerBundle
    val workEv = evidence(None).evidenceId
    val edgeEv = coauthorEdgeEvidence.evidenceId
    val claim = AnswerClaim(
      claimId = get(StableIds.claim(queryId, 0, ClaimText)),
      schemaVersion = 1,
      queryId = queryId,
      ordinal = 0,
      text = ClaimText,
      evidenceIds = Vector(workEv, edgeEv),
      verificationStatus = VerificationStatus.Verified,
      uncertainty = None,
      provenance = runtimeProvenance(Vector(workEv, edgeEv)),
      // D9-1: a VERIFIED claim states at least one typed assertion (CONTRACTS.md section 7.3).
      // D9-2 / R-C9 n2: DIRECT_COLLABORATION is supported by a COAUTHOR_EDGE item.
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
          evidenceIds = Vector(edgeEv)
        )
      )
    )
    AnswerResponse(
      answerId = get(StableIds.answer(queryId, b.bundleId, AnswerText)),
      schemaVersion = 1,
      queryId = queryId,
      answerText = AnswerText,
      claims = Vector(claim),
      evidenceBundleId = b.bundleId,
      verificationStatus = VerificationStatus.Verified,
      uncertainty = None,
      modelVersion = "example-answer-model-placeholder",
      provenance = runtimeProvenance(Vector(b.bundleId)),
      // D9-2 (M4 option a): required on read, no defaults.
      reasonCodes = Vector.empty,
      abstained = false
    )
  }

  // An e301-shaped NEPTUNE load manifest with two CSV parts and a marker.
  val ManifestKey =
    s"output/graph/graph/load-manifests/type=neptune/window=all/run=$GraphRunLabel/load-manifest.json"
  val ManifestUri = s"s3a://$Bucket/$ManifestKey"
  val CsvDir = s"output/graph/graph/exports/type=neptune-csv/window=all/run=$GraphRunLabel"
  val Part0Key = s"$CsvDir/vertices-researcher/part-00000.csv"
  val Part1Key = s"$CsvDir/vertices-researcher/part-00001.csv"
  val Part0 = "~id,displayName:String(single)\r\nr1:0000-0002-1825-0097,Josiah Carberry\r\n"
  val Part1 = "~id,displayName:String(single)\r\n"

  val dsIds: Vector[String] = Vector("ds1:dblp:2026-10-01", "ds1:openalex:2026-09-30")

  def loadManifest(files: Vector[LoadFile]): LoadManifest = LoadManifest(
    target = LoadTarget.Neptune,
    schemaVersion = 1,
    format = "neptune-gremlin-csv",
    runId = GraphRunId,
    files = files,
    schemaVersions = Map("GraphEdge" -> 1, "GraphNode" -> 1),
    policyVersion = GraphPolicy,
    provenance = graphProvenance(dsIds)
  )

  val files: Vector[LoadFile] = Vector(
    LoadFile(s"s3a://$Bucket/$Part0Key", sha(Part0), utf8(Part0).length.toLong, 1L),
    LoadFile(s"s3a://$Bucket/$Part1Key", sha(Part1), utf8(Part1).length.toLong, 0L)
  )

  val manifest: LoadManifest = loadManifest(files)
  val manifestLine: String = Json.canonicalLine(manifest)

  val MarkerKey = s"output/graph/graph/run=$GraphRunLabel/_RUN_COMPLETE.json"

  def rel(key: String): String = key.stripPrefix("output/graph/graph/")

  def marker(entries: Vector[RunCompleteFile]): String =
    RunCompletion.render(
      get(
        RunCompletion
          .build(GraphRunId, "graph", Vector.empty, Map("graph" -> GraphPolicy), "code-v1", entries)
          .left
          .map(_.mkString("; "))
      )
    )

  def markerEntries(manifestText: String): Vector[RunCompleteFile] = Vector(
    RunCompleteFile(rel(ManifestKey), utf8(manifestText).length.toLong, sha(manifestText), None),
    RunCompleteFile(rel(Part0Key), utf8(Part0).length.toLong, sha(Part0), None),
    RunCompleteFile(rel(Part1Key), utf8(Part1).length.toLong, sha(Part1), None)
  )

  /** A fake store holding the manifest, both parts and a marker that lists all three. */
  def graphStore(): FakeObjectStore = {
    val s = new FakeObjectStore
    def put(key: String, text: String) = s.seed(S3Location(Bucket, key), utf8(text), Map.empty)
    put(ManifestKey, manifestLine)
    put(Part0Key, Part0)
    put(Part1Key, Part1)
    put(MarkerKey, marker(markerEntries(manifestLine)))
    s
  }
}
