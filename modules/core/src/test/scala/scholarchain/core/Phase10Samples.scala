package scholarchain.core

import scholarchain.core.ids.StableIds
import scholarchain.core.json.ApiHashes
import scholarchain.core.model.*

/**
 * Synthetic Phase 10 API samples (work order D10-1; CONTRACTS.md section 5.18). Built on the
 * runtime samples in [[Samples]]; every value is valid, and tests derive invalid variants with
 * `copy`. The request is the README `POST /v1/query` example; times, worker names, cache and
 * dependency names are placeholders, not measurements.
 */
object Phase10Samples {
  import Samples.*

  private def get[A](e: Either[String, A]): A = e.fold(m => throw new AssertionError(m), identity)

  /** The README request question. */
  val ReadmeQuestion: String =
    "Which researchers have the most distinct coauthors in distributed systems since 2015, which " +
      "of them participated in the largest author teams, and which are the strongest bridges " +
      "between collaboration communities?"

  /** The README `POST /v1/query` example, as a client sends it (no `mode`: synchronous). */
  val ReadmeRequestJson: String =
    s"""{
       |  "question": "$ReadmeQuestion",
       |  "constraints": {
       |    "yearFrom": 2015,
       |    "yearTo": 2026,
       |    "topics": ["distributed systems"],
       |    "institutions": [],
       |    "venues": []
       |  },
       |  "analysis": {
       |    "rankingMetric": "DISTINCT_COAUTHOR_COUNT",
       |    "includeTeamSize": true,
       |    "includeBridgeMetrics": true,
       |    "includeCommunities": true,
       |    "includePaths": true
       |  },
       |  "retrieval": {
       |    "graphLimit": 100,
       |    "vectorLimit": 30,
       |    "maxPathDepth": 6
       |  },
       |  "output": {
       |    "includeEvidence": true,
       |    "includeScores": true,
       |    "includeUncertainty": true
       |  }
       |}""".stripMargin

  /** The README request read: every section set, mode synchronous (the default). */
  val readmeRequest: ApiQueryRequest = ApiQueryRequest(
    question = ReadmeQuestion,
    constraints = QueryConstraints(
      yearFrom = Some(2015),
      yearTo = Some(2026),
      topics = Vector("distributed systems"),
      institutions = Vector.empty,
      venues = Vector.empty
    ),
    analysis = AnalysisOptions(
      rankingMetric = Some(CollaborationMetric.DistinctCoauthorCount),
      includeTeamSize = Some(true),
      includeBridgeMetrics = Some(true),
      includeCommunities = Some(true),
      includePaths = Some(true)
    ),
    retrieval = RetrievalOptions(Some(100), Some(30), Some(6)),
    output = OutputOptions(Some(true), Some(true), Some(true)),
    mode = ExecutionMode.Synchronous
  )

  /** The same request, asynchronous (the frozen `api-query-request.json`). */
  val asyncRequest: ApiQueryRequest = readmeRequest.copy(mode = ExecutionMode.Asynchronous)

  /** The job of `asyncRequest`: the request run ID is the job ID (D10-D3). */
  val jobId: String = RuntimeRunId
  val jobQueryId: String = get(StableIds.queryPlan(jobId, ReadmeQuestion))

  val queuedJob: JobRecord = JobRecord(
    jobId = jobId,
    schemaVersion = 1,
    queryId = jobQueryId,
    request = asyncRequest,
    requestSha256 = ApiHashes.requestSha256(asyncRequest),
    state = JobState.Queued,
    stage = None,
    createdAt = "2026-09-14T18:00:00Z",
    updatedAt = "2026-09-14T18:00:00Z",
    attempts = 0,
    leaseOwner = None,
    leaseExpiresAt = None,
    answerId = None,
    error = None,
    version = 1L,
    provenance = runtimeProvenance(Vector(jobQueryId))
  )

  /** Claimed by a worker, now in claim verification (the README job example). */
  val runningJob: JobRecord = queuedJob.copy(
    state = JobState.Running,
    stage = Some("verification"),
    updatedAt = "2026-09-14T18:00:12Z",
    attempts = 1,
    leaseOwner = Some("worker-placeholder-1"),
    leaseExpiresAt = Some("2026-09-14T18:01:12Z"),
    version = 3L
  )

  /** An answer ID of `jobQueryId` (synthetic bundle and text). */
  val jobAnswerId: String =
    get(StableIds.answer(jobQueryId, evidenceBundle.bundleId, "Synthetic answer text."))

  val succeededJob: JobRecord = runningJob.copy(
    state = JobState.Succeeded,
    stage = Some("audit"),
    updatedAt = "2026-09-14T18:00:20Z",
    leaseOwner = None,
    leaseExpiresAt = None,
    answerId = Some(jobAnswerId),
    version = 4L
  )

  val failedJob: JobRecord = runningJob.copy(
    state = JobState.Failed,
    updatedAt = "2026-09-14T18:00:20Z",
    leaseOwner = None,
    leaseExpiresAt = None,
    error = Some(JobError("DOWNSTREAM_TIMEOUT", "A downstream dependency timed out.", true)),
    version = 4L
  )

  /** Placeholder caller scope and key (not credentials). */
  val CallerScope = "caller-placeholder-query"
  val IdempotencyKey = "example-idempotency-key-0001"

  val idempotencyKeySha256: String = get(
    ApiHashes.idempotencyKeySha256(CallerScope, IdempotencyKey)
  )

  /** The idempotency record of the asynchronous request: replayed as 202 with the job. */
  val asyncIdempotency: ApiIdempotencyRecord = ApiIdempotencyRecord(
    keySha256 = idempotencyKeySha256,
    schemaVersion = 1,
    requestSha256 = ApiHashes.requestSha256(asyncRequest),
    runId = jobId,
    queryId = jobQueryId,
    mode = ExecutionMode.Asynchronous,
    createdAt = "2026-09-14T18:00:00Z",
    httpStatus = Some(202),
    answerId = None,
    jobId = Some(jobId),
    errorCode = None,
    provenance = runtimeProvenance(Vector(jobQueryId))
  )

  /** A synchronous request still executing. */
  val syncInProgress: ApiIdempotencyRecord = asyncIdempotency.copy(
    requestSha256 = ApiHashes.requestSha256(readmeRequest),
    mode = ExecutionMode.Synchronous,
    httpStatus = None,
    jobId = None
  )

  val syncAnswered: ApiIdempotencyRecord =
    syncInProgress.copy(httpStatus = Some(200), answerId = Some(jobAnswerId))

  val syncFailed: ApiIdempotencyRecord =
    syncInProgress.copy(httpStatus = Some(504), errorCode = Some("WORKFLOW_TIMEOUT"))

  /** A trace with every availability marker (placeholder tokens, not measurements). */
  val executionTrace: QueryExecutionTrace = QueryExecutionTrace(
    queryId = jobQueryId,
    schemaVersion = 1,
    runId = jobId,
    retrievalModes = Traced.recorded(Vector("GRAPH", "METRIC_LOOKUP")),
    queryTemplateIds = Traced.recorded(Vector("researcher-ranking-v1")),
    indexesQueried = Traced.notApplicable,
    metadataFilters = Traced.recorded(Vector(MetadataFilter("windowLabel", "w2015-2026"))),
    scoreComponents = Traced.notInstrumented,
    retryCounters = Traced.recorded(Vector(RetryCounter("metric-store", 0L))),
    cacheCounters = Traced.notInstrumented,
    recordedAt = "2026-09-14T18:00:20Z",
    provenance = runtimeProvenance(Vector(jobQueryId))
  )

  /** The index entry of the first item of the Phase 3 bundle. */
  val evidenceIndexEntry: EvidenceIndexEntry = EvidenceIndexEntry(
    evidenceId = edgeEvidence.evidenceId,
    schemaVersion = 1,
    queryId = queryId,
    bundleId = evidenceBundle.bundleId,
    recordedAt = "2026-11-24T12:00:00Z",
    provenance = runtimeProvenance(Vector(evidenceBundle.bundleId))
  )
}
