package scholarchain.storage.uri

import java.nio.charset.StandardCharsets

/**
 * Why an S3 URI or an object key is rejected (STORAGE.md section 2.5). `code` is the wire value
 * written into rejected-record reports.
 */
enum UriRejection(val code: String) {

  /** The text is empty. */
  case Empty extends UriRejection("EMPTY_URI")

  /** A scheme other than lower-case `s3` or `s3a` (for example `s3n`, `file`, `https`, `S3`). */
  case UnsupportedScheme extends UriRejection("UNSUPPORTED_SCHEME")

  /** No bucket between `scheme://` and the next `/`. */
  case MissingBucket extends UriRejection("MISSING_BUCKET")

  /** The bucket does not match the bucket-name rule (3-63 of `a-z 0-9 . -`; section 2.5 `[U]`). */
  case InvalidBucket extends UriRejection("INVALID_BUCKET")

  /** No key after the bucket. */
  case MissingKey extends UriRejection("MISSING_KEY")

  /** The key is longer than 1,024 UTF-8 bytes `[V8]`. */
  case KeyTooLong extends UriRejection("KEY_TOO_LONG")

  /** The key has a `.` or `..` path segment `[V8]`. */
  case DotSegment extends UriRejection("DOT_SEGMENT")

  /** The URI has a query string (`?`) or a fragment (`#`). */
  case QueryOrFragment extends UriRejection("QUERY_OR_FRAGMENT")

  /** The URI contains `%`: percent-encoded keys are not accepted. */
  case PercentEncoded extends UriRejection("PERCENT_ENCODED")

  /** A control character, or a character that is not valid UTF-16 (unpaired surrogate). */
  case InvalidCharacter extends UriRejection("INVALID_CHARACTER")
}

/** A rejection with its reason and a message naming the input. */
final case class UriError(reason: UriRejection, message: String)

/** One S3 object location. Bucket and key are kept byte for byte as parsed. */
final case class S3Location(bucket: String, key: String) {

  /** `s3://bucket/key` (the SDK boundary form, section 2.5). */
  def render: String = S3Uri.render(this)
}

/**
 * The single tested `s3a://` to `s3://` translation (STORAGE.md section 2.5; SPARK.md section 8l).
 *
 * `parse` accepts exactly the schemes `s3` and `s3a` (lower case) and rejects everything else with
 * a [[UriRejection]]. `render` always emits `s3://bucket/key`, with bucket and key unchanged.
 * Stored references stay as written; translation happens only at the SDK boundary.
 */
object S3Uri {

  /** Maximum object key length in UTF-8 bytes `[V8]`. */
  val MaxKeyBytes: Int = 1024

  /** Accepted schemes. `s3a` is the Hadoop form written by Phase 6. */
  val Schemes: Vector[String] = Vector("s3", "s3a")

  private val BucketPattern = "^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$".r

  private def fail(reason: UriRejection, msg: String): Left[UriError, Nothing] =
    Left(UriError(reason, msg))

  private def hasInvalidChar(s: String): Boolean = {
    var i = 0
    var bad = false
    while (i < s.length && !bad) {
      val c = s.charAt(i)
      if (Character.isISOControl(c)) bad = true
      else if (Character.isHighSurrogate(c)) {
        if (i + 1 < s.length && Character.isLowSurrogate(s.charAt(i + 1))) i += 1
        else bad = true
      } else if (Character.isLowSurrogate(c)) bad = true
      i += 1
    }
    bad
  }

  /** Validates a bucket name (section 2.5; the rule itself is `[U]`, section 14 item 12). */
  def validateBucket(bucket: String): Either[UriError, String] =
    if (bucket.isEmpty) fail(UriRejection.MissingBucket, "the bucket is empty")
    else if (!BucketPattern.matches(bucket) || bucket.contains(".."))
      fail(UriRejection.InvalidBucket, s"'$bucket' is not a valid S3 bucket name")
    else Right(bucket)

  /**
   * Validates an object key (sections 2.2, 2.5): non-empty, valid UTF-16 without control
   * characters, no `%`, `?` or `#`, at most [[MaxKeyBytes]] UTF-8 bytes, and no `.` or `..`
   * segment. Never truncates.
   */
  def validateKey(key: String): Either[UriError, String] =
    if (key.isEmpty) fail(UriRejection.MissingKey, "the object key is empty")
    else if (hasInvalidChar(key))
      fail(UriRejection.InvalidCharacter, "the object key has a control or invalid character")
    else if (key.contains("%"))
      fail(UriRejection.PercentEncoded, s"the object key '$key' contains '%'")
    else if (key.contains("?") || key.contains("#"))
      fail(UriRejection.QueryOrFragment, s"the object key '$key' contains '?' or '#'")
    else {
      val bytes = key.getBytes(StandardCharsets.UTF_8).length
      if (bytes > MaxKeyBytes)
        fail(UriRejection.KeyTooLong, s"the object key has $bytes UTF-8 bytes > $MaxKeyBytes")
      else if (key.split("/", -1).exists(s => s == "." || s == ".."))
        fail(UriRejection.DotSegment, s"the object key '$key' has a '.' or '..' segment")
      else Right(key)
    }

  /** Parses `s3://bucket/key` or `s3a://bucket/key`. */
  def parse(uri: String): Either[UriError, S3Location] =
    if (uri.isEmpty) fail(UriRejection.Empty, "the URI is empty")
    else if (hasInvalidChar(uri))
      fail(UriRejection.InvalidCharacter, "the URI has a control or invalid character")
    else {
      val sep = uri.indexOf("://")
      val scheme = if (sep < 0) "" else uri.substring(0, sep)
      if (!Schemes.contains(scheme))
        fail(
          UriRejection.UnsupportedScheme,
          s"'$uri' must start with s3:// or s3a:// (lower case)"
        )
      else if (uri.contains("?") || uri.contains("#"))
        fail(UriRejection.QueryOrFragment, s"'$uri' has a query string or a fragment")
      else if (uri.contains("%"))
        fail(UriRejection.PercentEncoded, s"'$uri' contains '%' (percent-encoding)")
      else {
        val rest = uri.substring(sep + 3)
        val slash = rest.indexOf('/')
        val bucket = if (slash < 0) rest else rest.substring(0, slash)
        val key = if (slash < 0) "" else rest.substring(slash + 1)
        for {
          b <- validateBucket(bucket)
          k <- validateKey(key)
        } yield S3Location(b, k)
      }
    }

  /** Always `s3://bucket/key`; bucket and key are emitted unchanged. */
  def render(loc: S3Location): String = s"s3://${loc.bucket}/${loc.key}"

  /** `parse` then `render`: the `s3a://` to `s3://` translation used at the SDK boundary. */
  def toSdkUri(uri: String): Either[UriError, String] = parse(uri).map(render)
}
