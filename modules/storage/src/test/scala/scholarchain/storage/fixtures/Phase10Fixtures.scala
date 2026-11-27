package scholarchain.storage.fixtures

import java.time.Instant

import scholarchain.core.ids.StableIds
import scholarchain.core.json.ApiHashes
import scholarchain.core.model.*

/**
 * Synthetic Phase 10 records for the storage tests (shapes of core `Phase10Samples`, which storage
 * tests cannot see). Times, worker names, caller scopes and keys are placeholders, not credentials.
 */
object Phase10Fixtures {
  import StorageFixtures.*

  val JobQuestion: String = "Which researchers have the most distinct coauthors since 2015?"

  val asyncRequest: ApiQueryRequest =
    ApiQueryRequest.of(JobQuestion).copy(mode = ExecutionMode.Asynchronous)

  /** A request run ID `run1:` with a placeholder UUID ending in `n`. */
  def runId(n: Int): String = f"run1:00000000-0000-4000-8000-${n}%012x"

  def provenanceOf(run: String, ids: Vector[String]): Provenance =
    Provenance(
      SourceType.ScholarChain,
      "run-" + run.stripPrefix("run1:"),
      ids,
      run,
      1,
      Vector(SnapshotRef(SourceType.ScholarChain, GraphRunLabel)),
      None
    )

  val T0: Instant = Instant.parse("2026-09-14T18:00:00Z")

  /** A new `QUEUED` job of request run `run`. */
  def queuedJob(run: String = RuntimeRunId, createdAt: Instant = T0): JobRecord = {
    val q = get(StableIds.queryPlan(run, JobQuestion))
    JobRecord(
      jobId = run,
      schemaVersion = 1,
      queryId = q,
      request = asyncRequest,
      requestSha256 = ApiHashes.requestSha256(asyncRequest),
      state = JobState.Queued,
      stage = None,
      createdAt = createdAt.toString,
      updatedAt = createdAt.toString,
      attempts = 0,
      leaseOwner = None,
      leaseExpiresAt = None,
      answerId = None,
      error = None,
      version = 1L,
      provenance = provenanceOf(run, Vector(q))
    )
  }

  def answerIdOf(j: JobRecord): String =
    get(StableIds.answer(j.queryId, answerBundle.bundleId, "Synthetic answer text."))

  val CallerScope = "caller-placeholder-query"
  val RawKey = "example-idempotency-key-0001"
  val keySha: String = get(ApiHashes.idempotencyKeySha256(CallerScope, RawKey))

  val syncRequest: ApiQueryRequest = ApiQueryRequest.of(JobQuestion)

  def syncInProgress(createdAt: Instant = T0, run: String = RuntimeRunId): ApiIdempotencyRecord = {
    val q = get(StableIds.queryPlan(run, JobQuestion))
    ApiIdempotencyRecord(
      keySha256 = keySha,
      schemaVersion = 1,
      requestSha256 = ApiHashes.requestSha256(syncRequest),
      runId = run,
      queryId = q,
      mode = ExecutionMode.Synchronous,
      createdAt = createdAt.toString,
      httpStatus = None,
      answerId = None,
      jobId = None,
      errorCode = None,
      provenance = provenanceOf(run, Vector(q))
    )
  }

  def asyncIdempotency(run: String): ApiIdempotencyRecord = {
    val j = queuedJob(run)
    syncInProgress(run = run).copy(
      requestSha256 = j.requestSha256,
      mode = ExecutionMode.Asynchronous,
      httpStatus = Some(202),
      jobId = Some(run)
    )
  }

  val trace: QueryExecutionTrace = QueryExecutionTrace(
    queryId = queryId,
    schemaVersion = 1,
    runId = RuntimeRunId,
    retrievalModes = Traced.recorded(Vector("GRAPH")),
    queryTemplateIds = Traced.recorded(Vector("q2-pair-edge")),
    indexesQueried = Traced.notApplicable,
    metadataFilters = Traced.recorded(Vector(MetadataFilter("windowLabel", "w2020-2025"))),
    scoreComponents = Traced.notInstrumented,
    retryCounters = Traced.recorded(Vector(RetryCounter("graph", 0L))),
    cacheCounters = Traced.notInstrumented,
    recordedAt = "2026-09-14T18:00:20Z",
    provenance = runtimeProvenance(Vector(queryId))
  )

  /** A second query of the runtime run whose bundle holds the same first evidence item. */
  val otherQueryId: String = get(StableIds.queryPlan(RuntimeRunId, "Another synthetic question?"))

  val otherBundle: EvidenceBundle = {
    val items = Vector(evidence(None))
    EvidenceBundle(
      bundleId = get(StableIds.evidenceBundle(otherQueryId, items.map(_.evidenceId))),
      schemaVersion = 1,
      queryId = otherQueryId,
      items = items,
      provenance = runtimeProvenance(items.map(_.evidenceId))
    )
  }
}
