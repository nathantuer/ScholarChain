package scholarchain.storage.aws

import java.io.ByteArrayInputStream

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.core.{ResponseBytes, ResponseInputStream}
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.*
import scholarchain.storage.fixtures.StorageFixtures.{sha, utf8}
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.uri.S3Location

/**
 * The S3 adapter's request construction and error mapping on a stub of the `S3Client` interface (no
 * network, no credentials). Each stub method answers from a queue of scripted results.
 */
class S3ObjectStoreSuite extends FunSuite {

  private val run = "run1:00000000-0000-4000-8000-00000000000a"
  private val loc = S3Location("example-store-bucket", "scholarchain/reports/x.json")

  private def err(status: Int, code: String): S3Exception =
    S3Exception
      .builder()
      .statusCode(status)
      .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build())
      .build()
      .asInstanceOf[S3Exception]

  /** Stub client: records requests; each call takes the next scripted outcome. */
  private final class StubS3 extends S3Client {
    val puts = mutable.ArrayBuffer.empty[PutObjectRequest]
    val heads = mutable.ArrayBuffer.empty[HeadObjectRequest]
    val putResults = mutable.Queue.empty[Either[Throwable, Unit]]
    val headResults = mutable.Queue.empty[Either[Throwable, HeadObjectResponse]]
    var getBody: Option[Array[Byte]] = None
    var listResult: ListObjectsV2Response = ListObjectsV2Response.builder().build()
    var lastList: Option[ListObjectsV2Request] = None
    def serviceName(): String = "s3"
    def close(): Unit = ()
    override def putObject(r: PutObjectRequest, body: RequestBody): PutObjectResponse = {
      puts += r
      putResults.dequeue().fold(t => throw t, _ => PutObjectResponse.builder().build())
    }
    override def headObject(r: HeadObjectRequest): HeadObjectResponse = {
      heads += r
      headResults.dequeue().fold(t => throw t, identity)
    }
    override def getObject(r: GetObjectRequest): ResponseInputStream[GetObjectResponse] =
      getBody match {
        case Some(b) =>
          new ResponseInputStream(GetObjectResponse.builder().build(), new ByteArrayInputStream(b))
        case None => throw err(404, "NoSuchKey")
      }
    override def getObjectAsBytes(r: GetObjectRequest): ResponseBytes[GetObjectResponse] =
      getBody match {
        case Some(b) =>
          ResponseBytes.fromByteArray(
            GetObjectResponse.builder().metadata(Map("scholarchain-sha256" -> "h").asJava).build(),
            b
          )
        case None => throw err(404, "NoSuchKey")
      }
    override def listObjectsV2(r: ListObjectsV2Request): ListObjectsV2Response = {
      lastList = Some(r)
      listResult
    }
  }

  private def head(sha256: Option[String]): HeadObjectResponse =
    HeadObjectResponse
      .builder()
      .contentLength(1L)
      .metadata(sha256.fold(Map.empty[String, String])(h => Map("scholarchain-sha256" -> h)).asJava)
      .build()

  test("putIfAbsent sends If-None-Match *, SHA-256 checksum, length and both metadata keys") {
    val c = new StubS3
    c.putResults.enqueue(Right(()))
    assertEquals(
      new S3ObjectStore(c).putIfAbsent(loc, utf8("x"), sha("x"), run),
      Right(PutOutcome.Created)
    )
    val r = c.puts.head
    assertEquals(r.bucket(), "example-store-bucket")
    assertEquals(r.key(), "scholarchain/reports/x.json")
    assertEquals(r.ifNoneMatch(), "*")
    assertEquals(r.checksumAlgorithm(), ChecksumAlgorithm.SHA256)
    assertEquals(r.contentLength(), java.lang.Long.valueOf(1L))
    assertEquals(
      r.metadata().asScala.toMap,
      Map("scholarchain-sha256" -> sha("x"), "scholarchain-run-id" -> run)
    )
  }

  test("412 then head with the same hash is AlreadyPresentSameContent") {
    val c = new StubS3
    c.putResults.enqueue(Left(err(412, "PreconditionFailed")))
    c.headResults.enqueue(Right(head(Some(sha("x")))))
    assertEquals(
      new S3ObjectStore(c).putIfAbsent(loc, utf8("x"), sha("x"), run),
      Right(PutOutcome.AlreadyPresentSameContent)
    )
    assertEquals(c.heads.size, 1)
  }

  test("412 then head with another or no hash is Conflict, never overwritten") {
    val c = new StubS3
    c.putResults.enqueue(Left(err(412, "PreconditionFailed")), Left(err(412, "PreconditionFailed")))
    c.headResults.enqueue(Right(head(Some(sha("y")))), Right(head(None)))
    val s = new S3ObjectStore(c)
    assertEquals(
      s.putIfAbsent(loc, utf8("x"), sha("x"), run),
      Right(PutOutcome.Conflict(Some(sha("y"))))
    )
    assertEquals(s.putIfAbsent(loc, utf8("x"), sha("x"), run), Right(PutOutcome.Conflict(None)))
    assertEquals(c.puts.size, 2)
  }

  test("412 then no object at head is ConditionalWriteRaced OBJECT_VANISHED") {
    val c = new StubS3
    c.putResults.enqueue(Left(err(412, "PreconditionFailed")))
    c.headResults.enqueue(Left(err(404, "NotFound")))
    val r = new S3ObjectStore(c).putIfAbsent(loc, utf8("x"), sha("x"), run)
    assertEquals(
      r.left.map(e => (e.errorClass, e.code)),
      Left((ErrorClass.ConditionalWriteRaced, "OBJECT_VANISHED"))
    )
  }

  test("409 on the conditional put is ConditionalWriteRaced; 503 SlowDown is Throttling") {
    val c = new StubS3
    c.putResults.enqueue(Left(err(409, "ConditionalRequestConflict")), Left(err(503, "SlowDown")))
    val s = new S3ObjectStore(c)
    assertEquals(
      s.putIfAbsent(loc, utf8("x"), sha("x"), run).left.map(_.errorClass),
      Left(ErrorClass.ConditionalWriteRaced)
    )
    assertEquals(
      s.putIfAbsent(loc, utf8("x"), sha("x"), run).left.map(_.errorClass),
      Left(ErrorClass.Throttling)
    )
  }

  test("validation failures send nothing: SHA256_MISMATCH and INVALID_OBJECT_KEY") {
    val c = new StubS3
    val s = new S3ObjectStore(c)
    assertEquals(
      s.putIfAbsent(loc, utf8("x"), sha("y"), run).left.map(_.code),
      Left("SHA256_MISMATCH")
    )
    assertEquals(
      s.putIfAbsent(S3Location("example-store-bucket", "a/../b"), utf8("x"), sha("x"), run)
        .left
        .map(_.code),
      Left("INVALID_OBJECT_KEY")
    )
    assertEquals(c.puts.size, 0)
  }

  test("head maps 404 to None and 403 to an Authorization error") {
    val c = new StubS3
    c.headResults.enqueue(Left(err(404, "NotFound")), Left(err(403, "AccessDenied")))
    val s = new S3ObjectStore(c)
    assertEquals(s.head(loc), Right(None))
    assertEquals(s.head(loc).left.map(_.errorClass), Left(ErrorClass.Authorization))
  }

  test("digest streams the object: byte count and SHA-256; absent is None") {
    val c = new StubS3
    val s = new S3ObjectStore(c)
    assertEquals(s.digest(loc), Right(None))
    val big = Array.fill[Byte](20000)('a'.toByte)
    c.getBody = Some(big)
    assertEquals(
      s.digest(loc),
      Right(Some(ObjectDigest(20000L, scholarchain.core.ids.IdEncoding.sha256Hex(big))))
    )
  }

  test("get returns bytes and user metadata; absent is None") {
    val c = new StubS3
    val s = new S3ObjectStore(c)
    assertEquals(s.get(loc).map(_.isDefined), Right(false))
    c.getBody = Some(utf8("abc"))
    val o = s.get(loc).toOption.flatten.get
    assertEquals(new String(o.bytes, "UTF-8"), "abc")
    assertEquals(o.head, ObjectHead(3L, Map("scholarchain-sha256" -> "h")))
  }

  test("listKeys sends prefix and maxKeys and returns sorted keys and the truncation flag") {
    val c = new StubS3
    c.listResult = ListObjectsV2Response
      .builder()
      .contents(S3Object.builder().key("p/ab").build(), S3Object.builder().key("p/a").build())
      .isTruncated(true)
      .build()
    val s = new S3ObjectStore(c)
    assertEquals(
      s.listKeys("b-bucket", "p/a", 2),
      Right(KeyListing(Vector("p/a", "p/ab"), truncated = true))
    )
    assertEquals(c.lastList.map(r => (r.prefix(), r.maxKeys().intValue)), Some(("p/a", 2)))
    assertEquals(s.listKeys("b-bucket", "p/a", 0).left.map(_.code), Left("INVALID_MAX_KEYS"))
  }
}
