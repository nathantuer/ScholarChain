package scholarchain.services.app

import java.time.Instant
import java.time.temporal.ChronoUnit

import scholarchain.core.ids.StableIds
import scholarchain.core.json.ApiHashes
import scholarchain.core.model.*
import scholarchain.rag.runtime.{
  QueryRequestError,
  RequestResult,
  RuntimeProvenance,
  RuntimeWorkflow
}
import scholarchain.storage.repo.{
  ApiIdempotency,
  EvidenceBundles,
  EvidenceIndex,
  ExecutionTraces,
  Jobs,
  QueryAudits,
  QuerySessions
}
import scholarchain.storage.runtime.GraphExploration

/**
 * The runtime port of the services: one request run of `request` under the request run `runId`
 * (`run1:`), with the advisory stage callback. The production implementation is [[QueryRunner.of]]
 * over `RuntimeWorkflow.runRequest`; routes never call the workflow directly.
 */
trait QueryRunner {
  def run(
      request: ApiQueryRequest,
      runId: String,
      onStage: String => Unit
  ): Either[QueryRequestError, RequestResult]
}

object QueryRunner {

  /**
   * The workflow as a runner. The workflow must come from `RuntimeWorkflow.create` (the services'
   * startup path), which refuses an LLM planner and `planner.llm-enabled = true` (L9-7).
   */
  def of(workflow: RuntimeWorkflow): QueryRunner =
    (request, runId, onStage) => workflow.runRequest(request, runId, onStage)
}

/**
 * The stores the services use (STORAGE.md sections 17 and 18; all in existing tables): the same
 * repositories the runtime writes (bundles, evidence index, traces, audits, sessions), so every
 * read API serves stored records only.
 */
final case class ServiceStores(
    jobs: Jobs,
    idempotency: ApiIdempotency,
    sessions: QuerySessions,
    bundles: EvidenceBundles,
    evidenceIndex: EvidenceIndex,
    traces: ExecutionTraces,
    audits: QueryAudits,
    exploration: GraphExploration
)

/**
 * Builders of the services' own records (jobs and idempotency records, CONTRACTS.md section 5.18).
 * Provenance is the request run's `SCHOLARCHAIN` provenance citing the query ID, with the graph run
 * as the upstream snapshot.
 */
object ApiRecords {

  /** Policy version of the records the services write. */
  val PolicyVersion: String = "scholarchain-services-v1"

  /** Timestamps the services write: UTC, millisecond precision. */
  def stamp(now: Instant): String = now.truncatedTo(ChronoUnit.MILLIS).toString

  def provenance(runId: String, graphRunId: String, queryId: String): Either[String, Provenance] =
    RuntimeProvenance(runId, graphRunId)
      .of(Vector(queryId))
      .map(_.copy(policyVersion = Some(PolicyVersion)))

  def queryId(runId: String, request: ApiQueryRequest): Either[String, String] =
    StableIds.queryPlan(runId, request.question)

  /** The `QUEUED` job of an asynchronous request (version 1, attempts 0). */
  def job(
      request: ApiQueryRequest,
      runId: String,
      graphRunId: String,
      createdAt: String
  ): Either[String, JobRecord] =
    for {
      qid <- queryId(runId, request)
      prov <- provenance(runId, graphRunId, qid)
    } yield JobRecord(
      jobId = runId,
      schemaVersion = 1,
      queryId = qid,
      request = request,
      requestSha256 = ApiHashes.requestSha256(request),
      state = JobState.Queued,
      stage = None,
      createdAt = createdAt,
      updatedAt = createdAt,
      attempts = 0,
      leaseOwner = None,
      leaseExpiresAt = None,
      answerId = None,
      error = None,
      version = 1L,
      provenance = prov
    )

  /**
   * The idempotency record stored before a request runs: synchronous in progress, or the
   * asynchronous outcome (202 and the job ID = the run ID).
   */
  def idempotency(
      keySha256: String,
      request: ApiQueryRequest,
      runId: String,
      graphRunId: String,
      createdAt: String
  ): Either[String, ApiIdempotencyRecord] =
    for {
      qid <- queryId(runId, request)
      prov <- provenance(runId, graphRunId, qid)
    } yield {
      val async = request.mode == ExecutionMode.Asynchronous
      ApiIdempotencyRecord(
        keySha256 = keySha256,
        schemaVersion = 1,
        requestSha256 = ApiHashes.requestSha256(request),
        runId = runId,
        queryId = qid,
        mode = request.mode,
        createdAt = createdAt,
        httpStatus = Option.when(async)(202),
        answerId = None,
        jobId = Option.when(async)(runId),
        errorCode = None,
        provenance = prov
      )
    }
}
