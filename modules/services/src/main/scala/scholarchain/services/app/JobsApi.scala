package scholarchain.services.app

import scholarchain.core.ids.RunIds
import scholarchain.core.model.{ExecutionMode, JobError, JobRecord, JobState}
import scholarchain.services.http.{ApiError, ErrorCatalog, FieldIssue, Reply, RequestContext}
import scholarchain.services.resilience.StoreCalls

/**
 * The Jobs API use cases (README "GET /v1/jobs/{jobId}"; decision D10-D4; SERVICES.md section 2):
 * the job status and, once the job has finished, its result. Job IDs are request run IDs (`run1:`,
 * D10-D3): random version-4 UUIDs, unguessable, so knowing the ID is what grants access to the job
 * beyond the route scope (SERVICES.md section 5).
 */
final class JobsApi(stores: ServiceStores, storeCalls: StoreCalls) {

  private def load(ctx: RequestContext): Either[Reply, JobRecord] =
    ctx.params.get("jobId").filter(RunIds.isValid) match {
      case None => Left(Reply.error("INVALID_JOB_ID"))
      case Some(id) =>
        storeCalls.call(stores.jobs.get(id)) match {
          case Left(f) => Left(Reply.Error(ErrorMapping.store(f)))
          case Right(None) => Left(Reply.error("JOB_NOT_FOUND"))
          case Right(Some(j)) => Right(j)
        }
    }

  /** `GET /v1/jobs/{jobId}`. */
  def status(ctx: RequestContext): Reply =
    load(ctx).fold(identity, j => Reply.Json(200, Rendering.jobStatus(j), Some(j.jobId)))

  /**
   * `GET /v1/jobs/{jobId}/result`: 409 `JOB_NOT_FINISHED` while `QUEUED` or `RUNNING`; the answer
   * (as a synchronous answer, with `mode` asynchronous and the `jobId`) when `SUCCEEDED`; the job's
   * typed error, with the status of its code, when `FAILED`.
   */
  def result(ctx: RequestContext): Reply =
    load(ctx).fold(
      identity,
      j =>
        j.state match {
          case JobState.Queued | JobState.Running =>
            Reply.Error(
              ErrorCatalog("JOB_NOT_FINISHED"),
              Some(j.jobId),
              Vector("Retry-After" -> "1", "Location" -> Rendering.jobPath(j.jobId))
            )
          case JobState.Failed =>
            Reply.Error(j.error.fold(ErrorCatalog("INTERNAL_ERROR"))(JobsApi.toApi), Some(j.jobId))
          case JobState.Succeeded => answered(j)
        }
    )

  private def answered(j: JobRecord): Reply = {
    val output = Rendering.outputOf(j.request)
    (for {
      answerId <- j.answerId.toRight(ErrorCatalog("INTERNAL_ERROR"))
      answer <- storeCalls
        .call(stores.sessions.answer(j.jobId, answerId))
        .left
        .map(ErrorMapping.store)
        .flatMap(_.toRight(ErrorCatalog("INTERNAL_ERROR")))
      bundle <-
        if (!output.includeEvidence) Right(None)
        else
          storeCalls
            .call(stores.bundles.get(answer.queryId, answer.evidenceBundleId))
            .left
            .map(ErrorMapping.store)
    } yield Rendering.answer(
      ExecutionMode.Asynchronous,
      answer,
      bundle,
      output,
      Some(j.jobId)
    )) match {
      case Right(body) => Reply.Json(200, body, Some(j.jobId))
      case Left(e) => Reply.Error(e, Some(j.jobId))
    }
  }
}

object JobsApi {

  /** Marker before the field paths in a job error message written by the worker. */
  val FieldsMarker: String = " Fields: "

  /**
   * A stored job error as an API error: by its code, with the catalog's fixed text. For
   * `UNSUPPORTED_CONSTRAINT`, the field paths the worker wrote after [[FieldsMarker]] are kept,
   * each re-checked as a plain fixed path (`ErrorMapping.safeField`).
   */
  def toApi(e: JobError): ApiError = {
    val fields =
      if (e.code != "UNSUPPORTED_CONSTRAINT") Vector.empty
      else {
        val i = e.message.indexOf(FieldsMarker)
        if (i < 0) Vector.empty
        else
          e.message
            .substring(i + FieldsMarker.length)
            .stripSuffix(".")
            .split(", ")
            .toVector
            .map(ErrorMapping.safeField)
            .distinct
            .map(FieldIssue(_))
      }
    ErrorCatalog(e.code, fields)
  }
}
