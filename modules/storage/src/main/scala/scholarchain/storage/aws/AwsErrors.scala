package scholarchain.storage.aws

import java.io.IOException

import scala.util.control.NonFatal

import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.{
  ApiCallAttemptTimeoutException,
  ApiCallTimeoutException,
  SdkClientException
}
import scholarchain.storage.ports.StoreError
import scholarchain.storage.retry.ErrorClass

/**
 * Maps AWS SDK errors to [[StoreError]] and its [[ErrorClass]] (STORAGE.md sections 4.7 and 7). The
 * class alone decides whether the retry layer retries. Error codes first (the DynamoDB codes are
 * `[V7]`), then the HTTP status. Messages carry the service code and status only, never request
 * content or credentials.
 */
object AwsErrors {

  /** DynamoDB throttling and capacity codes, retried (section 4.7 `[V7]`). */
  val ThrottlingCodes: Set[String] = Set(
    "ProvisionedThroughputExceededException",
    "ThrottlingException",
    "RequestLimitExceeded",
    "LimitExceededException",
    "ReplicatedWriteConflictException",
    "SlowDown",
    "TooManyRequestsException"
  )

  /**
   * Permanent size codes, never retried (review R-P7 n3):
   * `ItemCollectionSizeLimitExceededException` means an item collection passed 10 GB, which only a
   * table with a local secondary index can reach (STORAGE.md section 4 tables have none); a retry
   * hits the same limit.
   */
  val SizeLimitCodes: Set[String] = Set("ItemCollectionSizeLimitExceededException")

  /** Server-side codes, retried. */
  val ServerCodes: Set[String] =
    Set("InternalServerError", "ServiceUnavailable", "InternalError", "InternalServerException")

  /** Credential and signature codes: never retried (section 4.7: `UnrecognizedClientException`). */
  val AuthorizationCodes: Set[String] = Set(
    "AccessDeniedException",
    "AccessDenied",
    "UnrecognizedClientException",
    "InvalidSignatureException",
    "SignatureDoesNotMatch",
    "MissingAuthenticationTokenException",
    "IncompleteSignatureException",
    "ExpiredTokenException",
    "ExpiredToken",
    "InvalidAccessKeyId",
    "InvalidClientTokenId"
  )

  /** Missing-resource codes, never retried. */
  val MissingCodes: Set[String] =
    Set("ResourceNotFoundException", "NoSuchBucket", "NoSuchKey", "NotFound")

  /**
   * Classifies a service error by code, then status. `conditionalPut` marks an S3 `PutObject` with
   * `If-None-Match`, where 409 means a delete raced the write (section 2.4, `[V8]`).
   */
  def classify(status: Int, code: Option[String], conditionalPut: Boolean = false): ErrorClass =
    code match {
      case Some("ConditionalCheckFailedException") => ErrorClass.ConditionalCheckFailed
      case Some("TransactionConflictException") => ErrorClass.ConditionalWriteRaced
      case Some("ValidationException") => ErrorClass.Validation
      case Some("ResourceInUseException") => ErrorClass.Validation
      case Some(c) if SizeLimitCodes.contains(c) => ErrorClass.SizeLimit
      case Some(c) if ThrottlingCodes.contains(c) => ErrorClass.Throttling
      case Some(c) if ServerCodes.contains(c) => ErrorClass.ServerError
      case Some(c) if AuthorizationCodes.contains(c) => ErrorClass.Authorization
      case Some(c) if MissingCodes.contains(c) => ErrorClass.MissingResource
      case _ =>
        status match {
          case 412 => ErrorClass.ConditionalCheckFailed
          case 409 if conditionalPut => ErrorClass.ConditionalWriteRaced
          case 429 => ErrorClass.Throttling
          case 408 => ErrorClass.Timeout
          case 403 | 401 => ErrorClass.Authorization
          case 404 => ErrorClass.MissingResource
          case 402 => ErrorClass.Quota
          case s if s >= 500 && s <= 599 => ErrorClass.ServerError
          case _ => ErrorClass.Validation
        }
    }

  /** The error of a throwable raised by an SDK call. */
  def fromThrowable(t: Throwable, conditionalPut: Boolean = false): StoreError = t match {
    case e: AwsServiceException =>
      val code = Option(e.awsErrorDetails()).flatMap(d => Option(d.errorCode()))
      val status = e.statusCode()
      StoreError(
        classify(status, code, conditionalPut),
        code.getOrElse(s"HTTP_$status"),
        s"service error ${code.getOrElse("(no code)")} with HTTP status $status",
        Some(status)
      )
    case _: ApiCallAttemptTimeoutException | _: ApiCallTimeoutException =>
      StoreError(ErrorClass.Timeout, "API_CALL_TIMEOUT", "the API call timed out")
    case e: SdkClientException if causedByIo(e) =>
      StoreError(ErrorClass.Timeout, "IO_ERROR", s"I/O error: ${e.getClass.getSimpleName}")
    case e: SdkClientException =>
      StoreError(
        ErrorClass.Validation,
        "CLIENT_ERROR",
        s"SDK client error (not retried): ${e.getClass.getSimpleName}"
      )
    case e =>
      StoreError(ErrorClass.Validation, "UNEXPECTED_ERROR", e.getClass.getSimpleName)
  }

  private def causedByIo(t: Throwable): Boolean = {
    var c = t.getCause
    var depth = 0
    var io = false
    while (c != null && depth < 10 && !io) {
      io = c.isInstanceOf[IOException]
      c = c.getCause
      depth += 1
    }
    io
  }

  /** Runs an SDK call and maps any non-fatal throwable. */
  def call[A](conditionalPut: Boolean = false)(body: => A): Either[StoreError, A] =
    try Right(body)
    catch { case NonFatal(t) => Left(fromThrowable(t, conditionalPut)) }
}
