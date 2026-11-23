package scholarchain.storage.aws

import java.io.IOException
import java.time.Duration

import munit.FunSuite
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.core.exception.{ApiCallAttemptTimeoutException, SdkClientException}
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException
import software.amazon.awssdk.services.s3.model.S3Exception
import scholarchain.storage.retry.ErrorClass

/** Error classification of STORAGE.md sections 4.7 and 7 (no network). */
class AwsErrorsSuite extends FunSuite {

  private def ddb(status: Int, code: String): DynamoDbException =
    DynamoDbException
      .builder()
      .statusCode(status)
      .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build())
      .build()
      .asInstanceOf[DynamoDbException]

  private def s3(status: Int, code: Option[String]): S3Exception = {
    val b = S3Exception.builder().statusCode(status)
    code.foreach(c => b.awsErrorDetails(AwsErrorDetails.builder().errorCode(c).build()))
    b.build().asInstanceOf[S3Exception]
  }

  test("DynamoDB codes of section 4.7 map to their classes") {
    val expected = Vector(
      "ProvisionedThroughputExceededException" -> ErrorClass.Throttling,
      "ThrottlingException" -> ErrorClass.Throttling,
      "RequestLimitExceeded" -> ErrorClass.Throttling,
      "LimitExceededException" -> ErrorClass.Throttling,
      "ItemCollectionSizeLimitExceededException" -> ErrorClass.SizeLimit,
      "ReplicatedWriteConflictException" -> ErrorClass.Throttling,
      "InternalServerError" -> ErrorClass.ServerError,
      "ServiceUnavailable" -> ErrorClass.ServerError,
      "ConditionalCheckFailedException" -> ErrorClass.ConditionalCheckFailed,
      "ValidationException" -> ErrorClass.Validation,
      "AccessDeniedException" -> ErrorClass.Authorization,
      "UnrecognizedClientException" -> ErrorClass.Authorization,
      "InvalidSignatureException" -> ErrorClass.Authorization,
      "ResourceNotFoundException" -> ErrorClass.MissingResource,
      "ResourceInUseException" -> ErrorClass.Validation,
      "TransactionConflictException" -> ErrorClass.ConditionalWriteRaced
    )
    expected.foreach { (code, cls) =>
      val e = AwsErrors.fromThrowable(ddb(400, code))
      assertEquals((e.code, e.errorClass), (code, cls), code)
    }
  }

  test("UnrecognizedClientException is not retried although listed as retryable") {
    assert(!AwsErrors.fromThrowable(ddb(400, "UnrecognizedClientException")).errorClass.retryable)
  }

  test(
    "ItemCollectionSizeLimitExceededException is permanent: SizeLimit, never retried (R-P7 n3)"
  ) {
    val e = AwsErrors.fromThrowable(ddb(400, "ItemCollectionSizeLimitExceededException"))
    assertEquals(e.errorClass, ErrorClass.SizeLimit)
    assert(!e.errorClass.retryable)
    assert(!AwsErrors.ThrottlingCodes.contains("ItemCollectionSizeLimitExceededException"))
  }

  test("S3 statuses without a known code map by status; 409 only on a conditional put") {
    val cases = Vector(
      (412, false, ErrorClass.ConditionalCheckFailed),
      (409, true, ErrorClass.ConditionalWriteRaced),
      (409, false, ErrorClass.Validation),
      (503, false, ErrorClass.ServerError),
      (500, false, ErrorClass.ServerError),
      (429, false, ErrorClass.Throttling),
      (408, false, ErrorClass.Timeout),
      (403, false, ErrorClass.Authorization),
      (404, false, ErrorClass.MissingResource),
      (402, false, ErrorClass.Quota),
      (400, false, ErrorClass.Validation)
    )
    cases.foreach { (status, cond, cls) =>
      val e = AwsErrors.fromThrowable(s3(status, None), conditionalPut = cond)
      assertEquals(e.errorClass, cls, s"$status $cond")
      assertEquals(e.code, s"HTTP_$status")
      assertEquals(e.httpStatus, Some(status))
    }
  }

  test("S3 503 SlowDown is throttling; NoSuchBucket is a missing resource") {
    assertEquals(
      AwsErrors.fromThrowable(s3(503, Some("SlowDown"))).errorClass,
      ErrorClass.Throttling
    )
    assertEquals(
      AwsErrors.fromThrowable(s3(404, Some("NoSuchBucket"))).errorClass,
      ErrorClass.MissingResource
    )
  }

  test("timeouts and I/O errors are Timeout; other client errors are not retried") {
    val t = ApiCallAttemptTimeoutException.create(Duration.ofSeconds(1).toMillis)
    assertEquals(AwsErrors.fromThrowable(t).errorClass, ErrorClass.Timeout)
    val io = SdkClientException.builder().message("reset").cause(new IOException("reset")).build()
    assertEquals(AwsErrors.fromThrowable(io).code, "IO_ERROR")
    assertEquals(AwsErrors.fromThrowable(io).errorClass, ErrorClass.Timeout)
    val creds = SdkClientException.builder().message("Unable to load credentials").build()
    assertEquals(AwsErrors.fromThrowable(creds).code, "CLIENT_ERROR")
    assert(!AwsErrors.fromThrowable(creds).errorClass.retryable)
    assertEquals(AwsErrors.fromThrowable(new IllegalStateException("x")).code, "UNEXPECTED_ERROR")
  }

  test("client override configuration switches SDK retries off (one attempt)") {
    val c = AwsClients.overrideConfiguration(Duration.ofSeconds(5))
    assertEquals(c.retryStrategy().map(_.maxAttempts()).orElse(-1), 1)
    assertEquals(c.apiCallTimeout().orElse(null), Duration.ofSeconds(5))
  }
}
