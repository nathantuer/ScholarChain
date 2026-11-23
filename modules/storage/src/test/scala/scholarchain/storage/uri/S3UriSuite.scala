package scholarchain.storage.uri

import munit.FunSuite

/** STORAGE.md sections 2.2, 2.5: the `s3a://` to `s3://` translation and every rejection. */
class S3UriSuite extends FunSuite {

  private def reason(uri: String) = S3Uri.parse(uri).left.map(_.reason)

  test("s3a:// round trip: same bucket and key, rendered as s3://") {
    val in =
      "s3a://scholarchain-emr-run-x/output/graph/graph/neptune/vertices-researcher/part-00000.csv"
    assertEquals(
      S3Uri.parse(in),
      Right(
        S3Location(
          "scholarchain-emr-run-x",
          "output/graph/graph/neptune/vertices-researcher/part-00000.csv"
        )
      )
    )
    assertEquals(
      S3Uri.toSdkUri(in),
      Right(
        "s3://scholarchain-emr-run-x/output/graph/graph/neptune/vertices-researcher/part-00000.csv"
      )
    )
  }

  test("s3:// parses and renders unchanged; keys keep '=', ':' free segments and non-ASCII") {
    val in = "s3://example-store-bucket/scholarchain/graph/run=run-1/caf\u00e9 x+y.json"
    assertEquals(S3Uri.parse(in).map(_.render), Right(in))
    assertEquals(S3Location("b-1", "k").render, "s3://b-1/k")
  }

  test("a key of exactly 1,024 UTF-8 bytes passes and 1,025 is KEY_TOO_LONG") {
    assertEquals(S3Uri.parse("s3://bucket/" + "k" * 1024).map(_.key.length), Right(1024))
    assertEquals(reason("s3://bucket/" + "k" * 1025), Left(UriRejection.KeyTooLong))
    // 512 two-byte characters = 1,024 bytes; one more ASCII byte is over
    assertEquals(S3Uri.validateKey("\u00e9" * 512).map(_.length), Right(512))
    assertEquals(
      S3Uri.validateKey("\u00e9" * 512 + "k").left.map(_.reason),
      Left(UriRejection.KeyTooLong)
    )
  }

  test("every scheme other than lower-case s3 and s3a is UNSUPPORTED_SCHEME") {
    Vector(
      "s3n://bucket/k",
      "file:///tmp/k",
      "http://bucket/k",
      "https://bucket.s3.amazonaws.com/k",
      "S3://bucket/k",
      "S3A://bucket/k",
      "bucket/k",
      "s3:/bucket/k"
    ).foreach(u => assertEquals(reason(u), Left(UriRejection.UnsupportedScheme), u))
  }

  test("an empty URI is EMPTY_URI") {
    assertEquals(reason(""), Left(UriRejection.Empty))
  }

  test("a missing bucket is MISSING_BUCKET; a missing key is MISSING_KEY") {
    assertEquals(reason("s3:///k"), Left(UriRejection.MissingBucket))
    assertEquals(reason("s3://bucket"), Left(UriRejection.MissingKey))
    assertEquals(reason("s3://bucket/"), Left(UriRejection.MissingKey))
  }

  test("invalid bucket names are INVALID_BUCKET") {
    Vector("ab", "a" * 64, "Bucket", "bu_cket", "-bucket", "bucket-", "buc..ket", "bucket.")
      .foreach(b => assertEquals(reason(s"s3://$b/k"), Left(UriRejection.InvalidBucket), b))
    assertEquals(S3Uri.validateBucket("abc"), Right("abc"))
    assertEquals(S3Uri.validateBucket("a" * 63).map(_.length), Right(63))
  }

  test("'.' and '..' segments are DOT_SEGMENT; '.x' and 'a..b' are allowed") {
    Vector("s3://bucket/a/./b", "s3://bucket/a/../b", "s3://bucket/..", "s3://bucket/a/.")
      .foreach(u => assertEquals(reason(u), Left(UriRejection.DotSegment), u))
    assertEquals(S3Uri.parse("s3://bucket/.x/a..b").map(_.key), Right(".x/a..b"))
  }

  test("query strings and fragments are QUERY_OR_FRAGMENT") {
    assertEquals(reason("s3://bucket/k?versionId=1"), Left(UriRejection.QueryOrFragment))
    assertEquals(reason("s3://bucket/k#frag"), Left(UriRejection.QueryOrFragment))
    assertEquals(S3Uri.validateKey("a?b").left.map(_.reason), Left(UriRejection.QueryOrFragment))
  }

  test("percent-encoded keys are PERCENT_ENCODED") {
    assertEquals(reason("s3://bucket/a%2Fb"), Left(UriRejection.PercentEncoded))
    assertEquals(S3Uri.validateKey("a%20b").left.map(_.reason), Left(UriRejection.PercentEncoded))
  }

  test("control characters and unpaired surrogates are INVALID_CHARACTER") {
    assertEquals(reason("s3://bucket/a\nb"), Left(UriRejection.InvalidCharacter))
    assertEquals(reason("s3://bucket/a\u0000b"), Left(UriRejection.InvalidCharacter))
    assertEquals(
      S3Uri.validateKey("a\ud800b").left.map(_.reason),
      Left(UriRejection.InvalidCharacter)
    )
    assertEquals(
      S3Uri.validateKey("a\udc00").left.map(_.reason),
      Left(UriRejection.InvalidCharacter)
    )
    assertEquals(S3Uri.validateKey("a\ud83d\ude00").map(_.length), Right(3))
  }

  test("an empty key is MISSING_KEY in validateKey") {
    assertEquals(S3Uri.validateKey("").left.map(_.reason), Left(UriRejection.MissingKey))
  }

  test("rejection wire codes are fixed") {
    assertEquals(
      UriRejection.values.toVector.map(_.code),
      Vector(
        "EMPTY_URI",
        "UNSUPPORTED_SCHEME",
        "MISSING_BUCKET",
        "INVALID_BUCKET",
        "MISSING_KEY",
        "KEY_TOO_LONG",
        "DOT_SEGMENT",
        "QUERY_OR_FRAGMENT",
        "PERCENT_ENCODED",
        "INVALID_CHARACTER"
      )
    )
  }
}
