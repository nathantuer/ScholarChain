package scholarchain.storage.load

import munit.FunSuite
import scholarchain.core.model.LoadTarget
import scholarchain.storage.fixtures.ServiceErrors
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.StoreError
import scholarchain.storage.retry.ErrorClass

/** Stable report codes for service errors (STORAGE.md section 7.1, work order repair-03). */
class IssueCodesSuite extends FunSuite {

  test("each real-looking service code maps to STORE_ plus its class; the original is kept") {
    val got = Vector(
      ServiceErrors.AccessDenied,
      ServiceErrors.Throttling,
      ServiceErrors.Provisioned,
      ServiceErrors.NoSuchBucket
    ).map(e => (IssueCodes.code(e), IssueCodes.detail(e)))
    assertEquals(
      got,
      Vector(
        "STORE_AUTHORIZATION" ->
          ("AUTHORIZATION: service error AccessDeniedException with HTTP status 400; " +
            "serviceCode=AccessDeniedException"),
        "STORE_THROTTLING" ->
          ("THROTTLING: service error ThrottlingException with HTTP status 400; " +
            "serviceCode=ThrottlingException"),
        "STORE_THROTTLING" ->
          ("THROTTLING: service error ProvisionedThroughputExceededException with HTTP status " +
            "400; serviceCode=ProvisionedThroughputExceededException"),
        "STORE_MISSING_RESOURCE" ->
          ("MISSING_RESOURCE: service error NoSuchBucket with HTTP status 404; " +
            "serviceCode=NoSuchBucket")
      )
    )
    got.foreach((c, _) => assert(Codes.isCode(c), c))
  }

  test("every error class gives a valid mapped code") {
    ErrorClass.values.foreach { c =>
      val code = IssueCodes.code(StoreError(c, "SomeServiceCode", "m"))
      assertEquals(code, "STORE_" + c.wire)
      assert(Codes.isCode(code), code)
    }
  }

  test("an upper snake code is kept unchanged, with no serviceCode suffix") {
    val e = StoreError.throttled()
    assertEquals(IssueCodes.code(e), "THROTTLED")
    assertEquals(IssueCodes.detail(e), "THROTTLING: throttled")
    assertEquals(IssueCodes.message(e, "ctx: "), "ctx: throttled")
    assertEquals(IssueCodes.cause(e), "THROTTLED: throttled")
    assertEquals(IssueCodes.mapped(e), false)
  }

  test("message and cause keep the original code for a mapped error") {
    val e = ServiceErrors.NoSuchBucket
    assertEquals(
      IssueCodes.message(e, "describeIndex x: "),
      "describeIndex x: service error NoSuchBucket with HTTP status 404; serviceCode=NoSuchBucket"
    )
    assertEquals(
      IssueCodes.cause(e),
      "STORE_MISSING_RESOURCE: service error NoSuchBucket with HTTP status 404; " +
        "serviceCode=NoSuchBucket"
    )
  }

  test("clean keeps [A-Za-z0-9._:-], bounds the length, and names an empty code") {
    assertEquals(IssueCodes.clean("Access Denied\n<x>"), "AccessDeniedx")
    assertEquals(IssueCodes.clean("a" * 300).length, IssueCodes.MaxKeptCode)
    assertEquals(IssueCodes.clean("  "), "(empty)")
    assertEquals(IssueCodes.clean("HTTP_403"), "HTTP_403")
  }

  test("safety net: a non-code issue or reason becomes STORE_UNMAPPED_CODE with originalCode") {
    assertEquals(
      IssueCodes.issue(IssueSeverity.Error, "NoSuchKey", "d"),
      ReportIssue(IssueSeverity.Error, "STORE_UNMAPPED_CODE", "d; originalCode=NoSuchKey")
    )
    assertEquals(
      IssueCodes.issue(IssueSeverity.Warning, "OK_CODE", "d"),
      ReportIssue(IssueSeverity.Warning, "OK_CODE", "d")
    )
    val rec = RejectedRecord(
      LoadTarget.DynamoDb,
      None,
      "id",
      "SlowDown",
      "d",
      "s3a://b/k",
      sha("x"),
      GraphRunId,
      LoadRunA
    )
    val fixed = IssueCodes.reason(rec)
    assertEquals((fixed.reason, fixed.detail), ("STORE_UNMAPPED_CODE", "d; originalCode=SlowDown"))
    assertEquals(RejectedRecord.errors(fixed), Vector())
    assertEquals(IssueCodes.reason(fixed), fixed)
  }

  test("LoadError.store maps a service code (manifest reader and verifier path)") {
    assertEquals(
      LoadError.store(ServiceErrors.AccessDenied),
      LoadError(
        "STORE_AUTHORIZATION",
        "AUTHORIZATION: service error AccessDeniedException with HTTP status 400; " +
          "serviceCode=AccessDeniedException"
      )
    )
  }
}
