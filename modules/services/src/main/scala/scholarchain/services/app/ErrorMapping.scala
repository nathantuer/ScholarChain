package scholarchain.services.app

import scholarchain.core.model.{AnswerReasonCode, ApiQueryRequest}
import scholarchain.core.validation.ValidationError
import scholarchain.rag.runtime.{ConstraintRejection, RequestConstraints, RuntimeError}
import scholarchain.services.http.{ApiError, ErrorCatalog, FieldIssue}
import scholarchain.services.resilience.StoreFailure
import scholarchain.storage.retry.ErrorClass

/**
 * Maps every internal failure to a typed [[ApiError]] with fixed text (SERVICES.md section 3). No
 * runtime, store, validator or reader message is ever forwarded (review MIN-4, R-P10-1c NIT-5):
 * only codes, fixed request field paths and allowlisted fixed reasons.
 */
object ErrorMapping {

  /** Runtime codes that keep their typed code (their text comes from the catalog). */
  val RuntimeCodes: Set[String] = Set(
    "EMPTY_QUESTION",
    "QUESTION_TOO_LONG",
    "UNSUPPORTED_OPERATION",
    "LIMIT_OUT_OF_RANGE",
    "WINDOW_NOT_COMPUTED",
    "PLAN_INVALID",
    "INVALID_REQUEST",
    "INVALID_TRACE_ID",
    "EVIDENCE_INVALID",
    "CLAIM_INVALID",
    "ANSWER_INVALID",
    "ANSWER_CONTRACT_VIOLATION",
    "AUDIT_INVALID",
    "TRACE_INVALID",
    "BUNDLE_NOT_PERSISTED",
    "EVIDENCE_INDEX_NOT_PERSISTED",
    "TRACE_NOT_PERSISTED",
    "AUDIT_NOT_PERSISTED",
    "PLAN_NOT_PERSISTED",
    "ANSWER_NOT_PERSISTED"
  )

  /** Store error codes that reach a `RuntimeError` code (a failed researcher resolution). */
  private val ThrottleCodes = Set("THROTTLED", "ThrottlingException")
  private val TimeoutCodes = Set("API_CALL_TIMEOUT", "TIMEOUT")

  /** A runtime error: its typed code with catalog text, or a fixed downstream class. */
  def runtime(e: RuntimeError): ApiError =
    if (RuntimeCodes.contains(e.code)) ErrorCatalog(e.code)
    else if (ThrottleCodes.contains(e.code)) ErrorCatalog("DOWNSTREAM_THROTTLED")
    else if (TimeoutCodes.contains(e.code)) ErrorCatalog("DOWNSTREAM_TIMEOUT")
    else if (e.reasonCode.contains(AnswerReasonCode.UnsupportedOperation))
      ErrorCatalog("UNSUPPORTED_OPERATION")
    else ErrorCatalog("DOWNSTREAM_FAILURE")

  private val FieldPath = "^[A-Za-z]+(\\.[A-Za-z]+)*(\\[[0-9]{1,3}\\])?$".r

  /** A request field path as reported, or `request` when it is not a plain fixed path. */
  def safeField(path: String): String = {
    val p = path.stripPrefix("$.").stripPrefix("$")
    if (p.length <= 64 && FieldPath.matches(p)) p else "request"
  }

  private val FixedReasons: Set[String] = Set(
    RequestConstraints.AppliesToRanking,
    RequestConstraints.DisagreesWithQuestion,
    RequestConstraints.OneFilterOnly,
    RequestConstraints.YearsForComparison,
    RequestConstraints.YearOrder,
    RequestConstraints.YearOrderStart,
    RequestConstraints.VectorLimitUnsupported,
    RequestConstraints.PathOnly,
    RequestConstraints.PathDepthDiffers,
    RequestConstraints.UncertaintyRequired
  )
  private val LimitReason = "^exceeds the runtime limit of [0-9]{1,6}$".r

  /** Generic reason for a rejection whose reason is not one of rag's fixed texts. */
  val GenericReason: String = "cannot be honoured"

  def safeReason(r: String): String =
    if (FixedReasons.contains(r) || LimitReason.matches(r)) r else GenericReason

  /** D10-D6: a typed 422 naming every rejected field with its fixed reason. */
  def rejected(rs: Vector[ConstraintRejection]): ApiError =
    ErrorCatalog(
      "UNSUPPORTED_CONSTRAINT",
      rs.map(r => FieldIssue(safeField(r.field), Some(safeReason(r.reason))))
    )

  /** Core validation errors of a request: 400 naming field paths only (never the messages). */
  def invalid(es: Vector[ValidationError]): ApiError =
    ErrorCatalog("INVALID_REQUEST", es.map(e => safeField(e.path)).distinct.map(FieldIssue(_)))

  private val ReaderRoots: Set[String] = ApiQueryRequest.TopLevelKeys.toSet + "request"

  /**
   * A read failure of the strict request reader: 400 with the field path the reader names when it
   * is one of the fixed request paths; the reader's message (which can quote a key or value, MIN-4)
   * is dropped.
   */
  def unreadable(message: Option[String]): ApiError = {
    val field = message
      .map(_.takeWhile(_ != ':'))
      .filter(p =>
        FieldPath.matches(p) && ReaderRoots.contains(p.takeWhile(c => c != '.' && c != '['))
      )
    ErrorCatalog("INVALID_REQUEST", field.toVector.map(FieldIssue(_)))
  }

  /** A failed store call. */
  def store(f: StoreFailure): ApiError = f match {
    case StoreFailure.Store(e) if e.errorClass == ErrorClass.Throttling =>
      ErrorCatalog("DOWNSTREAM_THROTTLED")
    case StoreFailure.Store(e) if e.errorClass == ErrorClass.Timeout =>
      ErrorCatalog("DOWNSTREAM_TIMEOUT")
    case StoreFailure.Store(_) => ErrorCatalog("DOWNSTREAM_FAILURE")
    case StoreFailure.Timeout => ErrorCatalog("DOWNSTREAM_TIMEOUT")
    case StoreFailure.Saturated => ErrorCatalog("SERVICE_SATURATED")
    case StoreFailure.Crashed => ErrorCatalog("INTERNAL_ERROR")
    case StoreFailure.CircuitOpen => ErrorCatalog("SERVICE_UNAVAILABLE")
  }

  /** Typed storage refusals of the read APIs that keep their own 400 code. */
  val ReadRefusals: Set[String] = Set(
    "INVALID_EVIDENCE_ID",
    "INVALID_QUERY_ID",
    "INVALID_NODE_ID",
    "INVALID_DEPTH",
    "INVALID_LIMIT",
    "INVALID_DIRECTION",
    "INVALID_EDGE_TYPE",
    "INVALID_CURSOR"
  )

  /**
   * A failed read of the Evidence, Graph or Explain API: the typed 400 refusals above keep their
   * code, `QUERY_BOUND_EXCEEDED` (a neighbour hop over the frontier cap, never retried) is 422,
   * everything else as [[store]].
   */
  def read(f: StoreFailure): ApiError = f match {
    case StoreFailure.Store(e) if ReadRefusals.contains(e.code) => ErrorCatalog(e.code)
    case StoreFailure.Store(e) if e.code == "QUERY_BOUND_EXCEEDED" =>
      ErrorCatalog("QUERY_BOUND_EXCEEDED")
    case other => store(other)
  }

  /** Whether an outcome counts as a downstream failure for the circuit breaker. */
  def isDownstreamFailure(e: ApiError): Boolean =
    e.status == 502 || e.status == 504 || e.code == "DOWNSTREAM_THROTTLED"
}
