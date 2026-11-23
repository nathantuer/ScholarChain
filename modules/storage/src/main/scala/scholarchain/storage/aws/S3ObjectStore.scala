package scholarchain.storage.aws

import java.io.InputStream
import java.security.MessageDigest

import scala.jdk.CollectionConverters.*

import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.{
  ChecksumAlgorithm,
  GetObjectRequest,
  HeadObjectRequest,
  ListObjectsV2Request,
  PutObjectRequest
}
import scholarchain.core.ids.IdEncoding
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.uri.{S3Location, S3Uri}

/**
 * [[ObjectStore]] on the SDK `S3Client` (STORAGE.md sections 2.3, 2.4). The client must be built
 * with SDK retries off ([[AwsClients]]); this adapter makes one request per call and only
 * classifies errors ([[AwsErrors]]); the caller's `Retrier` retries.
 *
 *   - `putIfAbsent`: `PutObject` with `If-None-Match: *`, checksum algorithm SHA-256 (the SDK
 *     computes and sends the checksum; the adapter never builds the header), user metadata
 *     `scholarchain-sha256` and `scholarchain-run-id`. 412: `HeadObject` and hash compare. 409:
 *     `Left` of class `ConditionalWriteRaced` (at most 3 attempts in all, section 2.4). A 412 whose
 *     head finds no object (deleted in between) is also `ConditionalWriteRaced`.
 *   - `digest`: streamed `GetObject` with an 8 KiB buffer.
 */
final class S3ObjectStore(client: S3Client) extends ObjectStore {

  private def checkKey(loc: S3Location): Either[StoreError, S3Location] =
    S3Uri
      .validateBucket(loc.bucket)
      .flatMap(_ => S3Uri.validateKey(loc.key))
      .left
      .map(e => StoreError.validation("INVALID_OBJECT_KEY", s"${e.reason.code}: ${e.message}"))
      .map(_ => loc)

  override def putIfAbsent(
      loc: S3Location,
      bytes: Array[Byte],
      sha256: String,
      runId: String
  ): Either[StoreError, PutOutcome] =
    for {
      _ <- checkKey(loc)
      _ <-
        if (IdEncoding.sha256Hex(bytes) == sha256) Right(())
        else Left(StoreError.validation("SHA256_MISMATCH", "sha256 does not match the bytes"))
      req = S3ObjectStore.putRequest(loc, bytes.length.toLong, sha256, runId)
      written <- AwsErrors.call(conditionalPut = true) {
        client.putObject(req, RequestBody.fromBytes(bytes))
      } match {
        case Right(_) => Right(true)
        case Left(e) if e.errorClass == ErrorClass.ConditionalCheckFailed => Right(false)
        case Left(e) => Left(e)
      }
      outcome <-
        if (written) Right(PutOutcome.Created)
        else
          head(loc).flatMap {
            case None =>
              Left(
                StoreError(
                  ErrorClass.ConditionalWriteRaced,
                  "OBJECT_VANISHED",
                  "412 Precondition Failed, then no object at the key",
                  Some(412)
                )
              )
            case Some(h) =>
              Right(
                if (h.sha256.contains(sha256)) PutOutcome.AlreadyPresentSameContent
                else PutOutcome.Conflict(h.sha256)
              )
          }
    } yield outcome

  override def head(loc: S3Location): Either[StoreError, Option[ObjectHead]] =
    checkKey(loc).flatMap { _ =>
      val req = HeadObjectRequest.builder().bucket(loc.bucket).key(loc.key).build()
      AwsErrors.call()(client.headObject(req)) match {
        case Right(r) =>
          Right(
            Some(
              ObjectHead(
                Option(r.contentLength()).map(_.longValue).getOrElse(0L),
                if (r.hasMetadata) r.metadata().asScala.toMap else Map.empty
              )
            )
          )
        case Left(e) if e.httpStatus.contains(404) => Right(None)
        case Left(e) => Left(e)
      }
    }

  override def get(loc: S3Location): Either[StoreError, Option[StoredObject]] =
    checkKey(loc).flatMap { _ =>
      val req = GetObjectRequest.builder().bucket(loc.bucket).key(loc.key).build()
      AwsErrors.call()(client.getObjectAsBytes(req)) match {
        case Right(rb) =>
          val r = rb.response()
          val bytes = rb.asByteArray()
          Right(
            Some(
              StoredObject(
                ObjectHead(
                  bytes.length.toLong,
                  if (r.hasMetadata) r.metadata().asScala.toMap else Map.empty
                ),
                bytes
              )
            )
          )
        case Left(e) if e.httpStatus.contains(404) => Right(None)
        case Left(e) => Left(e)
      }
    }

  override def digest(loc: S3Location): Either[StoreError, Option[ObjectDigest]] =
    checkKey(loc).flatMap { _ =>
      val req = GetObjectRequest.builder().bucket(loc.bucket).key(loc.key).build()
      AwsErrors.call() {
        val in = client.getObject(req)
        try S3ObjectStore.streamDigest(in)
        finally in.close()
      } match {
        case Right(d) => Right(Some(d))
        case Left(e) if e.httpStatus.contains(404) => Right(None)
        case Left(e) => Left(e)
      }
    }

  override def listKeys(
      bucket: String,
      prefix: String,
      maxKeys: Int
  ): Either[StoreError, KeyListing] =
    if (maxKeys < 1 || maxKeys > 1000)
      Left(StoreError.validation("INVALID_MAX_KEYS", s"maxKeys $maxKeys is outside 1..1000"))
    else {
      val req =
        ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).maxKeys(maxKeys).build()
      AwsErrors.call()(client.listObjectsV2(req)).map { r =>
        val keys = if (r.hasContents) r.contents().asScala.map(_.key()).toVector else Vector.empty
        KeyListing(
          keys.sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0),
          Option(r.isTruncated).exists(_.booleanValue)
        )
      }
    }
}

object S3ObjectStore {

  /** The conditional create request of section 2.4 (pure; tested with literal values). */
  def putRequest(loc: S3Location, length: Long, sha256: String, runId: String): PutObjectRequest =
    PutObjectRequest
      .builder()
      .bucket(loc.bucket)
      .key(loc.key)
      .ifNoneMatch("*")
      .checksumAlgorithm(ChecksumAlgorithm.SHA256)
      .contentLength(length)
      .metadata(Map(ObjectMetadataKeys.Sha256 -> sha256, ObjectMetadataKeys.RunId -> runId).asJava)
      .build()

  /** Byte count and SHA-256 of a stream, read with an 8 KiB buffer. */
  def streamDigest(in: InputStream): ObjectDigest = {
    val md = MessageDigest.getInstance("SHA-256")
    val buf = new Array[Byte](8192)
    var total = 0L
    var n = in.read(buf)
    while (n >= 0) {
      if (n > 0) { md.update(buf, 0, n); total += n }
      n = in.read(buf)
    }
    ObjectDigest(total, IdEncoding.hex(md.digest()))
  }
}
