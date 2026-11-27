package scholarchain.services

import munit.FunSuite
import scholarchain.core.ids.RunIds
import scholarchain.core.model.{AnswerReasonCode, JobError}
import scholarchain.core.validation.ValidationError
import scholarchain.rag.runtime.{ConstraintRejection, RequestConstraints, RuntimeError}
import scholarchain.services.app.{ErrorMapping, JobsApi, QueryWorker}
import scholarchain.services.http.{ErrorCatalog, FieldIssue}
import scholarchain.storage.ports.StoreError
import scholarchain.services.resilience.StoreFailure

/** The typed error model (README "Error model"): fixed text by code, trace IDs, no echo. */
class ErrorModelSuite extends FunSuite {

  private val Sentinel = "zqxj-sentinel-9031"

  test("the catalog covers every README status class, and every entry has fixed text") {
    val statuses = ErrorCatalog.Entries.values.map(_.status).toSet
    assert(Set(400, 401, 403, 404, 409, 422, 429, 500, 502, 503, 504).subsetOf(statuses))
    ErrorCatalog.Entries.foreach { (code, e) =>
      assert(code.matches("^[A-Z][A-Z0-9_]*$"), code)
      assert(e.message.nonEmpty && e.message.length <= 500, code)
    }
    assertEquals(ErrorCatalog(s"UNKNOWN_$Sentinel").code, "INTERNAL_ERROR")
  }

  test("every error body carries error, message, traceId and retryable") {
    val trace = "run1:00000000-0000-4000-8000-000000000123"
    val b = ErrorCatalog("WORKFLOW_TIMEOUT").body(trace)
    assertEquals(b.obj.keySet.toSet, Set("error", "message", "traceId", "retryable"))
    assertEquals(b("traceId").str, trace)
    assert(RunIds.isValid(b("traceId").str))
    assertEquals(b("retryable").bool, true)
  }

  test("every runtime error code maps by code; no runtime message is ever forwarded") {
    val codes = ErrorMapping.RuntimeCodes.toVector ++
      Vector("THROTTLED", "API_CALL_TIMEOUT", "UNLISTED_CODE", s"ODD_$Sentinel")
    codes.foreach { c =>
      Vector(None, Some(AnswerReasonCode.UnsupportedOperation)).foreach { rc =>
        val e = ErrorMapping.runtime(RuntimeError(c, s"message with $Sentinel", rc, Some("qp1:x")))
        val json = ujson.write(e.body("run1:00000000-0000-4000-8000-000000000123"))
        assert(!json.contains(Sentinel), s"$c: $json")
        assert(ErrorCatalog.contains(e.code), c)
        if (ErrorMapping.RuntimeCodes.contains(c)) assertEquals(e.code, c)
      }
    }
    assertEquals(
      ErrorMapping
        .runtime(RuntimeError("X_Y", "m", Some(AnswerReasonCode.UnsupportedOperation)))
        .status,
      422
    )
    assertEquals(ErrorMapping.runtime(RuntimeError("UNSUPPORTED_OPERATION", "m")).status, 422)
    assertEquals(ErrorMapping.runtime(RuntimeError("EMPTY_QUESTION", "m")).status, 400)
  }

  test("constraint rejections keep fixed paths and fixed reasons only") {
    val e = ErrorMapping.rejected(
      Vector(
        ConstraintRejection("constraints.topics[0]", RequestConstraints.OneFilterOnly),
        ConstraintRejection("retrieval.graphLimit", RequestConstraints.exceedsLimit(100)),
        ConstraintRejection(s"constraints.$Sentinel value", s"reason $Sentinel"),
        ConstraintRejection("analysis.includePaths", RequestConstraints.DisagreesWithQuestion)
      )
    )
    assertEquals(e.status, 422)
    assertEquals(
      e.fields,
      Vector(
        FieldIssue("constraints.topics[0]", Some(RequestConstraints.OneFilterOnly)),
        FieldIssue("retrieval.graphLimit", Some("exceeds the runtime limit of 100")),
        FieldIssue("request", Some(ErrorMapping.GenericReason)),
        FieldIssue("analysis.includePaths", Some(RequestConstraints.DisagreesWithQuestion))
      )
    )
  }

  test("validation and reader failures name field paths, never messages") {
    val e = ErrorMapping.invalid(
      Vector(
        ValidationError("$.question", s"must be NFC, got '$Sentinel'"),
        ValidationError("$.constraints.topics[1]", s"duplicate '$Sentinel'"),
        ValidationError("$.question", "again")
      )
    )
    assertEquals(e.fields.map(_.field), Vector("question", "constraints.topics[1]"))
    assert(!ujson.write(e.body("t")).contains(Sentinel))
    assertEquals(
      ErrorMapping.unreadable(Some(s"constraints: unknown key '$Sentinel'")).fields.map(_.field),
      Vector("constraints")
    )
    assertEquals(ErrorMapping.unreadable(Some(s"duplicate key '$Sentinel'")).fields, Vector.empty)
    assertEquals(ErrorMapping.unreadable(Some(s"$Sentinel: x")).fields, Vector.empty)
    assertEquals(ErrorMapping.unreadable(None).code, "INVALID_REQUEST")
  }

  test("store failures map to fixed downstream classes") {
    assertEquals(ErrorMapping.store(StoreFailure.Store(StoreError.throttled(Sentinel))).status, 503)
    assertEquals(
      ErrorMapping.store(StoreFailure.Store(StoreError.serverError(Sentinel))).status,
      502
    )
    assertEquals(ErrorMapping.store(StoreFailure.Timeout).code, "DOWNSTREAM_TIMEOUT")
    assertEquals(ErrorMapping.store(StoreFailure.Saturated).status, 429)
    assertEquals(ErrorMapping.store(StoreFailure.Crashed).status, 500)
    assert(
      !ErrorMapping
        .store(StoreFailure.Store(StoreError.serverError(Sentinel)))
        .message
        .contains(Sentinel)
    )
  }

  test("job errors: 422 field paths survive the job record; the stored message never does") {
    val e = ErrorMapping.rejected(
      Vector(
        ConstraintRejection("retrieval.vectorLimit", RequestConstraints.VectorLimitUnsupported),
        ConstraintRejection("analysis.includeTeamSize", RequestConstraints.DisagreesWithQuestion)
      )
    )
    val je = QueryWorker.rejectionError(e)
    assert(je.message.length <= 500)
    val back = JobsApi.toApi(je)
    assertEquals(back.status, 422)
    assertEquals(
      back.fields.map(_.field),
      Vector("retrieval.vectorLimit", "analysis.includeTeamSize")
    )
    val forged =
      JobsApi.toApi(JobError("UNSUPPORTED_CONSTRAINT", s"x Fields: $Sentinel <b>, q.", false))
    assertEquals(forged.fields.map(_.field), Vector("request", "q"))
    val other = JobsApi.toApi(JobError("WORKFLOW_TIMEOUT", s"text $Sentinel", true))
    assertEquals(other.message, ErrorCatalog("WORKFLOW_TIMEOUT").message)
    val many = ErrorMapping.rejected(
      (0 until 60).toVector.map(i => ConstraintRejection(s"constraints.topics[$i]", "r"))
    )
    assert(QueryWorker.rejectionError(many).message.length <= 500)
  }
}
