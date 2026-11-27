package scholarchain.services.app

import scholarchain.core.model.*
import scholarchain.rag.runtime.{OutputSelection, RequestConstraints}
import scholarchain.services.http.ErrorCatalog

/**
 * Response bodies (SERVICES.md section 2). Everything rendered comes from stored or computed
 * records (answer, claims, evidence bundle, job), never from client input; a job error is rendered
 * by its code with the catalog's fixed text.
 */
object Rendering {

  /**
   * README stage names of the Jobs API, one per `JobStages.All` entry (storage accepts only the rag
   * stage keys; the README example shows `CLAIM_VERIFICATION`).
   */
  val StageNames: Map[String, String] = Map(
    "plan" -> "QUERY_PLANNING",
    "resolve" -> "IDENTITY_RESOLUTION",
    "metrics" -> "METRIC_RETRIEVAL",
    "paths" -> "PATH_RETRIEVAL",
    "communities" -> "COMMUNITY_RETRIEVAL",
    "semantic" -> "SEMANTIC_RETRIEVAL",
    "evidence" -> "EVIDENCE_ASSEMBLY",
    "synthesis" -> "ANSWER_SYNTHESIS",
    "verification" -> "CLAIM_VERIFICATION",
    "audit" -> "AUDIT"
  )

  def jobPath(jobId: String): String = s"/v1/jobs/$jobId"
  def resultPath(jobId: String): String = s"/v1/jobs/$jobId/result"
  def explainPath(queryId: String): String = s"/v1/explain/$queryId"
  def evidencePath(evidenceId: String): String = s"/v1/evidence/$evidenceId"
  def queryEvidencePath(queryId: String): String = s"/v1/queries/$queryId/evidence"

  /** The output selection of a request (null fields are true); used again on replays. */
  def outputOf(request: ApiQueryRequest): OutputSelection =
    RequestConstraints
      .output(request.output)
      .getOrElse(OutputSelection(includeEvidence = true, includeScores = true, true))

  private def opt(s: Option[String]): ujson.Value = s.fold(ujson.Null)(ujson.Str(_))

  /** Longest evidence excerpt in a query response (the Evidence API serves the full item). */
  val MaxExcerptChars: Int = 500

  /**
   * The answer body of a synchronous response, a replay, or a job result. `bundle` supplies the
   * evidence items when `output.includeEvidence`; scores are included when `output.includeScores`.
   */
  def answer(
      mode: ExecutionMode,
      answer: AnswerResponse,
      bundle: Option[EvidenceBundle],
      output: OutputSelection,
      jobId: Option[String]
  ): ujson.Value = {
    val cited = answer.claims.flatMap(_.evidenceIds).distinct
    val body = ujson.Obj(
      "queryId" -> answer.queryId,
      "mode" -> mode.wire,
      "answer" -> ujson.Obj(
        "answerId" -> answer.answerId,
        "summary" -> answer.answerText,
        "verificationStatus" -> answer.verificationStatus.wire,
        "abstained" -> answer.abstained,
        "reasonCodes" -> ujson.Arr.from(answer.reasonCodes.map(r => ujson.Str(r.wire))),
        "uncertainty" -> opt(answer.uncertainty),
        "evidenceBundleId" -> answer.evidenceBundleId,
        "modelVersion" -> answer.modelVersion
      ),
      "claims" -> ujson.Arr.from(answer.claims.sortBy(_.ordinal).map { c =>
        ujson.Obj(
          "claimId" -> c.claimId,
          "ordinal" -> c.ordinal,
          "text" -> c.text,
          "evidenceIds" -> ujson.Arr.from(c.evidenceIds.map(ujson.Str(_))),
          "verificationStatus" -> c.verificationStatus.wire,
          "uncertainty" -> opt(c.uncertainty)
        )
      }),
      "links" -> ujson.Obj(
        "evidence" -> queryEvidencePath(answer.queryId),
        "explain" -> explainPath(answer.queryId)
      )
    )
    jobId.foreach(j => body("jobId") = j)
    if (output.includeEvidence) {
      val items = bundle.toVector.flatMap(_.items).filter(i => cited.contains(i.evidenceId))
      body("evidence") = ujson.Arr.from(items.map { i =>
        val o = ujson.Obj(
          "evidenceId" -> i.evidenceId,
          "evidenceType" -> i.evidenceType.wire,
          "workId" -> opt(i.workId),
          "sourceUri" -> i.sourceUri,
          "excerpt" -> opt(i.text.map(_.take(MaxExcerptChars))),
          "href" -> evidencePath(i.evidenceId)
        )
        if (output.includeScores) o("score") = i.score
        o
      })
    }
    body
  }

  /** The asynchronous 202 body (README "Asynchronous response"). */
  def accepted(job: JobRecord): ujson.Value =
    ujson.Obj(
      "queryId" -> job.queryId,
      "mode" -> ExecutionMode.Asynchronous.wire,
      "jobId" -> job.jobId,
      "status" -> job.state.wire,
      "statusUrl" -> jobPath(job.jobId)
    )

  /** `GET /v1/jobs/{jobId}` (README "GET /v1/jobs/{jobId}"). */
  def jobStatus(j: JobRecord): ujson.Value =
    ujson.Obj(
      "jobId" -> j.jobId,
      "queryId" -> j.queryId,
      "state" -> j.state.wire,
      "stage" -> opt(j.stage.map(s => StageNames.getOrElse(s, "UNKNOWN"))),
      "attempts" -> j.attempts,
      "maxAttempts" -> JobRecord.MaxAttempts,
      "createdAt" -> j.createdAt,
      "updatedAt" -> j.updatedAt,
      "resultUrl" -> (if (j.state.terminal) ujson.Str(resultPath(j.jobId)) else ujson.Null),
      "error" -> j.error.fold(ujson.Null)(e => jobError(e))
    )

  /** A job error by its code: the catalog's fixed text, never the stored message. */
  def jobError(e: JobError): ujson.Value = {
    val known = ErrorCatalog.contains(e.code)
    ujson.Obj(
      "code" -> (if (known) e.code else "INTERNAL_ERROR"),
      "message" -> ErrorCatalog(e.code).message,
      "retryable" -> e.retryable
    )
  }
}
