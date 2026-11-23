package scholarchain.storage.fixtures

import java.nio.charset.StandardCharsets

import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException
import software.amazon.awssdk.services.s3.model.S3Exception
import scholarchain.storage.aws.AwsErrors
import scholarchain.storage.load.{
  Codes,
  IssueSeverity,
  LoadOutcome,
  LoadReport,
  LoadResult,
  NeptuneLoadResult,
  RejectedRecord
}
import scholarchain.storage.ports.{ObjectStore, StoreError}
import scholarchain.storage.testkit.InjectedFailure
import scholarchain.storage.uri.S3Uri

/**
 * Real-looking AWS service errors for the repair-03 tests (STORAGE.md section 7.1): each is built
 * from an SDK exception (no network) and mapped by the production `AwsErrors.fromThrowable`, so its
 * `code` is the service's own mixed-case code, as a live store would return it.
 */
object ServiceErrors extends munit.Assertions {

  private def ddb(status: Int, code: String): StoreError =
    AwsErrors.fromThrowable(
      DynamoDbException
        .builder()
        .statusCode(status)
        .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build())
        .build()
    )

  private def s3(status: Int, code: String): StoreError =
    AwsErrors.fromThrowable(
      S3Exception
        .builder()
        .statusCode(status)
        .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build())
        .build()
    )

  val AccessDenied: StoreError = ddb(400, "AccessDeniedException")
  val Throttling: StoreError = ddb(400, "ThrottlingException")
  val Provisioned: StoreError = ddb(400, "ProvisionedThroughputExceededException")
  val NoSuchBucket: StoreError = s3(404, "NoSuchBucket")

  /** `n` injected failures of `e` (5 exhausts `RetryPolicy.Default`). */
  def times(e: StoreError, n: Int): Vector[InjectedFailure] = Vector.fill(n)(InjectedFailure(e))

  private def text(store: ObjectStore, uri: String): Option[String] =
    S3Uri
      .parse(uri)
      .toOption
      .flatMap(l => store.get(l).toOption.flatten)
      .map(o => new String(o.bytes, StandardCharsets.UTF_8))

  /** The load report stored at `uri`, parsed and validated by `LoadReport.parse`. */
  def storedReport(store: ObjectStore, uri: String): Either[Vector[String], LoadReport] =
    text(store, uri).toRight(Vector(s"no object at $uri")).flatMap(LoadReport.parse)

  /**
   * Asserts a failed load whose report is valid and written: the result code is `code`, the stored
   * report equals the returned one and parses, every issue code is upper snake, and the `ERROR`
   * issue `code` keeps `original` (the service's own code) in its detail.
   */
  def assertWritten(
      store: ObjectStore,
      outcome: LoadOutcome,
      resultCode: Option[String],
      report: Option[LoadReport],
      reportUri: Option[String],
      reportError: Option[String],
      code: String,
      original: String
  )(using munit.Location): LoadReport = {
    assertEquals(outcome, LoadOutcome.Failed)
    assertEquals(resultCode, Some(code))
    assertEquals(reportError, None)
    val uri = reportUri.getOrElse(fail("no report URI"))
    val stored = storedReport(store, uri)
    assertEquals(stored, report.toRight(Vector("no report returned")))
    val r = stored.toOption.get
    assert(r.issues.forall(i => Codes.isCode(i.code)), r.issues.toString)
    val issue = r.issues
      .find(i => i.code == code && i.severity == IssueSeverity.Error)
      .getOrElse(fail(s"no ERROR issue $code in ${r.issues}"))
    assert(issue.detail.contains(original), issue.detail)
    r
  }

  def assertWritten(store: ObjectStore, r: LoadResult, code: String, original: String)(using
      munit.Location
  ): LoadReport =
    assertWritten(store, r.outcome, r.code, r.report, r.reportUri, r.reportError, code, original)

  def assertWritten(store: ObjectStore, r: NeptuneLoadResult, code: String, original: String)(using
      munit.Location
  ): LoadReport =
    assertWritten(store, r.outcome, r.code, r.report, r.reportUri, r.reportError, code, original)

  /** The rejected records stored at `uri`, each parsed and validated. */
  def storedRejected(
      store: ObjectStore,
      uri: String
  ): Vector[Either[Vector[String], RejectedRecord]] =
    text(store, uri).toVector.flatMap(_.split("\n").toVector).map(RejectedRecord.parseLine)
}
