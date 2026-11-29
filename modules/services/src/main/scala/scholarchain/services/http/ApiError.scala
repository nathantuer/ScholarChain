package scholarchain.services.http

/**
 * One typed API error (README "Error model"; SERVICES.md section 3). `message` is always fixed text
 * chosen by `code` from [[ErrorCatalog]]: no error body ever repeats client input (the question, a
 * header, a path segment, a reader message) or a runtime or store message. `fields` lists request
 * field paths (fixed key names and indices only) and, for a 422, the fixed reason of each.
 */
final case class ApiError(
    status: Int,
    code: String,
    message: String,
    retryable: Boolean,
    fields: Vector[FieldIssue] = Vector.empty
) {

  /** The README error body, with the request's trace ID. */
  def body(traceId: String): ujson.Value = {
    val base = ujson.Obj(
      "error" -> code,
      "message" -> message,
      "traceId" -> traceId,
      "retryable" -> retryable
    )
    if (fields.nonEmpty)
      base("fields") = ujson.Arr.from(fields.map { f =>
        val o = ujson.Obj("field" -> f.field)
        f.reason.foreach(r => o("reason") = r)
        o
      })
    base
  }
}

/** A request field named by an error: a fixed path and, for a 422, a fixed reason. */
final case class FieldIssue(field: String, reason: Option[String] = None)

/**
 * The fixed error catalog: code to (HTTP status, fixed message, retryable). Codes the runtime
 * produces keep their typed code (for example `UNSUPPORTED_OPERATION`); their message is replaced
 * by the catalog text (review MIN-4, R-P10-1c NIT-5).
 */
object ErrorCatalog {

  final case class Entry(status: Int, message: String, retryable: Boolean)

  private def e(status: Int, message: String, retryable: Boolean = false): Entry =
    Entry(status, message, retryable)

  val Entries: Map[String, Entry] = Map(
    // 400: malformed request or invalid field.
    "INVALID_JSON" -> e(400, "The request body is not valid UTF-8 JSON."),
    "INVALID_REQUEST" -> e(400, "The request does not match the query request contract."),
    "REQUEST_TOO_LARGE" -> e(400, "The request body exceeds the maximum accepted size."),
    "INVALID_CONTENT_TYPE" -> e(400, "The request body must be sent as application/json."),
    "INVALID_IDEMPOTENCY_KEY" -> e(
      400,
      "The Idempotency-Key header must be 1 to 255 visible ASCII characters."
    ),
    "DUPLICATE_HEADER" -> e(
      400,
      "The Authorization and Idempotency-Key headers may each be sent at most once."
    ),
    "INVALID_JOB_ID" -> e(400, "The job ID is not a well-formed job ID."),
    "EMPTY_QUESTION" -> e(400, "The question is blank."),
    "QUESTION_TOO_LONG" -> e(400, "The question exceeds the maximum length."),
    "INVALID_EVIDENCE_ID" -> e(400, "The evidence ID is not a well-formed evidence ID."),
    "INVALID_QUERY_ID" -> e(400, "The query ID is not a well-formed query ID."),
    "INVALID_NODE_ID" -> e(400, "The node ID is not the ID of a graph node kind."),
    "INVALID_QUERY_PARAMETER" -> e(
      400,
      "A query parameter is unknown, repeated or not correctly encoded."
    ),
    "INVALID_DEPTH" -> e(400, "The depth must be an integer from 1 to 3."),
    "INVALID_LIMIT" -> e(400, "The limit must be an integer from 1 to 200."),
    "INVALID_DIRECTION" -> e(400, "The direction must be out, in or both."),
    "INVALID_EDGE_TYPE" -> e(
      400,
      "The edge types must be 1 to 5 of AFFILIATED_WITH, AUTHORED, COAUTHORED_WITH, HAS_TOPIC, " +
        "PUBLISHED_IN, separated by commas."
    ),
    "INVALID_CURSOR" -> e(400, "The cursor is not valid for this request."),
    // 401 and 403.
    "AUTH_REQUIRED" -> e(401, "Authentication is required: send an API key as a Bearer token."),
    "AUTH_INVALID" -> e(401, "The API key is not valid."),
    "FORBIDDEN" -> e(403, "The API key is not authorized for this operation."),
    // 404 and 405.
    "NOT_FOUND" -> e(404, "No resource exists at this path."),
    "JOB_NOT_FOUND" -> e(404, "No job exists with this ID."),
    "EVIDENCE_NOT_FOUND" -> e(404, "No stored evidence exists with this ID."),
    "QUERY_NOT_FOUND" -> e(404, "No stored query record exists with this ID."),
    "NODE_NOT_FOUND" -> e(404, "No graph node exists with this ID in the active graph run."),
    "METHOD_NOT_ALLOWED" -> e(405, "This method is not allowed on this path."),
    // 409.
    "IDEMPOTENCY_CONFLICT" -> e(
      409,
      "The Idempotency-Key was already used with a different request."
    ),
    "IDEMPOTENCY_IN_PROGRESS" -> e(
      409,
      "A request with this Idempotency-Key is still in progress; retry later.",
      retryable = true
    ),
    "JOB_NOT_FINISHED" -> e(409, "The job has not finished; poll the job status.", true),
    // 422: valid JSON the runtime cannot honour.
    "UNSUPPORTED_CONSTRAINT" -> e(
      422,
      "A request field cannot be honoured or disagrees with the plan computed from the question."
    ),
    "UNSUPPORTED_OPERATION" -> e(
      422,
      "The question asks for an operation, qualifier or phrasing the runtime does not support."
    ),
    "LIMIT_OUT_OF_RANGE" -> e(422, "The requested result limit is outside the supported range."),
    "WINDOW_NOT_COMPUTED" -> e(
      422,
      "No computed graph window covers the requested years."
    ),
    "PLAN_INVALID" -> e(422, "The question could not be turned into a valid query plan."),
    "QUERY_BOUND_EXCEEDED" -> e(
      422,
      "The graph exploration reached more nodes than one hop may expand; use a smaller depth " +
        "or fewer edge types."
    ),
    // 429.
    "RATE_LIMITED" -> e(429, "The request rate limit for this API key was exceeded.", true),
    "SERVICE_SATURATED" -> e(429, "The service is at capacity; retry later.", true),
    // 500.
    "INTERNAL_ERROR" -> e(500, "An unexpected internal error occurred."),
    "REQUEST_INTERRUPTED" -> e(
      500,
      "The earlier request with this Idempotency-Key was interrupted before it finished; " +
        "send the request again with a new Idempotency-Key.",
      retryable = true
    ),
    "INVALID_TRACE_ID" -> e(500, "The service produced an invalid trace ID."),
    "EVIDENCE_INVALID" -> e(500, "The evidence bundle failed its contract check."),
    "CLAIM_INVALID" -> e(500, "A claim failed its contract check, so no answer is returned."),
    "ANSWER_INVALID" -> e(500, "The answer could not be assembled, so no answer is returned."),
    "ANSWER_CONTRACT_VIOLATION" -> e(
      500,
      "The answer failed the answer contract or the evidence floor, so it is not returned."
    ),
    "AUDIT_INVALID" -> e(500, "The audit record failed its contract check."),
    "TRACE_INVALID" -> e(500, "The execution trace failed its contract check."),
    "ATTEMPTS_EXHAUSTED" -> e(
      500,
      "The job's lease expired after its last allowed attempt; it will not be retried."
    ),
    // 502: downstream failure.
    "DOWNSTREAM_FAILURE" -> e(502, "A downstream dependency failed.", true),
    "BUNDLE_NOT_PERSISTED" -> e(502, "The evidence bundle could not be stored.", true),
    "EVIDENCE_INDEX_NOT_PERSISTED" -> e(502, "The evidence index could not be stored.", true),
    "TRACE_NOT_PERSISTED" -> e(502, "The execution trace could not be stored.", true),
    "AUDIT_NOT_PERSISTED" -> e(502, "The audit record could not be stored.", true),
    "PLAN_NOT_PERSISTED" -> e(502, "The query plan could not be stored.", true),
    "ANSWER_NOT_PERSISTED" -> e(502, "The answer could not be stored.", true),
    // 503.
    "SERVICE_UNAVAILABLE" -> e(
      503,
      "A dependency is temporarily unavailable (circuit open); retry later.",
      true
    ),
    "DOWNSTREAM_THROTTLED" -> e(503, "A downstream dependency is throttling requests.", true),
    "NOT_READY" -> e(503, "The service is not ready."),
    // 504.
    "WORKFLOW_TIMEOUT" -> e(504, "The query workflow did not finish within its time limit.", true),
    "DOWNSTREAM_TIMEOUT" -> e(504, "A downstream dependency did not answer in time.", true)
  )

  /**
   * The fixed message of a replayed retryable failure (review SWO-2 MINOR-2, H13-14). A synchronous
   * request whose stored outcome is a retryable error (for example `SERVICE_SATURATED`,
   * `SERVICE_UNAVAILABLE`, `WORKFLOW_TIMEOUT`) replays that outcome for the record's whole
   * retention; resending with the same Idempotency-Key cannot succeed. The replay keeps the code,
   * the status and `retryable = true`, and its message says so (documented in the OpenAPI document
   * as `x-replayed-retryable-message`). `REQUEST_INTERRUPTED` keeps its own catalog text, which
   * already says the same.
   */
  val ReplayedRetryableMessage: String =
    "This is the replayed outcome of an earlier request with this Idempotency-Key, which failed " +
      "with a retryable error; send the request again with a new Idempotency-Key."

  /**
   * The error of a replayed stored failure: a retryable code other than `REQUEST_INTERRUPTED` gets
   * [[ReplayedRetryableMessage]]; every other code keeps its catalog error.
   */
  def replayed(code: String): ApiError = {
    val e = apply(code)
    if (e.retryable && e.code != "REQUEST_INTERRUPTED") e.copy(message = ReplayedRetryableMessage)
    else e
  }

  /** The error of a catalog code; an unknown code is `INTERNAL_ERROR`. */
  def apply(code: String, fields: Vector[FieldIssue] = Vector.empty): ApiError =
    Entries.get(code) match {
      case Some(en) => ApiError(en.status, code, en.message, en.retryable, fields)
      case None =>
        val en = Entries("INTERNAL_ERROR")
        ApiError(en.status, "INTERNAL_ERROR", en.message, en.retryable, fields)
    }

  def contains(code: String): Boolean = Entries.contains(code)
}
