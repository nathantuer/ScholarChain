package scholarchain.storage.aws

import java.io.IOException

import scala.util.control.NonFatal

import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.{
  ApiCallAttemptTimeoutException,
  ApiCallTimeoutException,
  SdkClientException
}
import scholarchain.storage.load.IssueCodes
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
        s"service error ${code.fold("(no code)")(IssueCodes.clean)} with HTTP status $status",
        Some(status)
      )
    case _: ApiCallAttemptTimeoutException | _: ApiCallTimeoutException =>
      StoreError(ErrorClass.Timeout, "API_CALL_TIMEOUT", "the API call timed out")
    // Checked before I/O: a credential chain whose instance-metadata step failed to connect
    // carries an I/O cause, but no retry can repair missing or expired credentials.
    case e: SdkClientException if credentialFailure(e) =>
      StoreError(
        ErrorClass.Authorization,
        CredentialsUnavailable,
        s"credential provider failure (not retried): ${e.getClass.getSimpleName}"
      )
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

  /** The code of a credential-provider failure (review R-P8-2 N-MINOR-1). */
  val CredentialsUnavailable: String = "CREDENTIALS_UNAVAILABLE"

  /**
   * Packages whose classes resolve credentials or SSO tokens. SDK 2.x exposes no dedicated
   * credential exception type: the providers throw a plain `SdkClientException`. A throwable in the
   * cause chain whose own class is in one of these packages, or whose first [[MaxFrames]] stack
   * frames were raised by one, is a credential failure.
   */
  val CredentialPackages: Vector[String] = Vector(
    "software.amazon.awssdk.auth.credentials.",
    "software.amazon.awssdk.auth.token.",
    "software.amazon.awssdk.services.sso.",
    "software.amazon.awssdk.services.ssooidc.",
    "software.amazon.awssdk.services.sts.auth.",
    "software.amazon.awssdk.profiles."
  )

  /**
   * Bounded, documented message check (lower-cased, first [[MaxMessageChars]] characters of each
   * message in the cause chain), used when no frame identifies the provider. The message is only
   * matched, never copied into the [[StoreError]].
   */
  val CredentialMessageMarkers: Vector[String] = Vector(
    "unable to load credentials",
    "failed to load credentials",
    "unable to load aws credentials",
    "contained no credentials for profile",
    "profile file contained no credentials",
    "sso session associated with this profile has expired",
    "unable to load sso token",
    "token is expired",
    "the security token included in the request is expired",
    "access key id cannot be blank",
    "secret access key cannot be blank"
  )

  val MaxFrames: Int = 16
  val MaxMessageChars: Int = 512
  private val MaxCauseDepth = 10

  private def causeChain(t: Throwable): Vector[Throwable] =
    Iterator.iterate(t)(_.getCause).takeWhile(_ != null).take(MaxCauseDepth).toVector

  /** True when an SDK client error comes from the credential provider chain (N-MINOR-1). */
  def credentialFailure(t: Throwable): Boolean =
    causeChain(t).exists { c =>
      def inPackage(name: String) = CredentialPackages.exists(p => name.startsWith(p))
      val msg =
        Option(c.getMessage).fold("")(_.take(MaxMessageChars).toLowerCase(java.util.Locale.ROOT))
      inPackage(c.getClass.getName) ||
      c.getStackTrace.iterator.take(MaxFrames).exists(f => inPackage(f.getClassName)) ||
      CredentialMessageMarkers.exists(msg.contains)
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
