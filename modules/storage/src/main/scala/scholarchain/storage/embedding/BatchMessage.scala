package scholarchain.storage.embedding

import scala.util.control.NonFatal

import scholarchain.core.ids.IdEncoding

/**
 * The body of one work-queue message (STORAGE.md section 16.4): the embedding manifest's URI, the
 * SHA-256 of its header bytes and the batch number. Provenance: the pair (URI, SHA-256) names the
 * immutable manifest; the batch's units follow from the header alone (`ManifestWorkQueue.specs`).
 * Wire form: one canonical JSON object with sorted keys and `format` =
 * `scholarchain-embedding-batch/v1`; no unit text is carried.
 */
final case class BatchMessage(manifestUri: String, headerSha256: String, batch: Int) {

  def body: String =
    ujson.write(
      ujson.Obj(
        "batch" -> batch,
        "format" -> BatchMessage.Format,
        "headerSha256" -> headerSha256,
        "manifestUri" -> manifestUri
      )
    )

  /** True when the message belongs to the manifest `m` (same URI and header SHA-256). */
  def belongsTo(m: ReadManifest): Boolean = manifestUri == m.uri && headerSha256 == m.sha256
}

object BatchMessage {

  val Format: String = "scholarchain-embedding-batch/v1"

  /** SQS allows 256 KiB bodies; a batch message is far smaller, a larger body is malformed. */
  val MaxBodyChars: Int = 8192

  def of(m: ReadManifest, b: BatchSpec): BatchMessage = BatchMessage(m.uri, m.sha256, b.number)

  /** Parses a body; anything but the v1 object with exactly these four fields is `Left`. */
  def parse(body: String): Either[String, BatchMessage] =
    if (body == null || body.length > MaxBodyChars) Left("body missing or too large")
    else
      try {
        val o = ujson.read(body).obj
        if (o.keySet != Set("batch", "format", "headerSha256", "manifestUri"))
          Left("unexpected fields")
        else if (o("format").str != Format) Left(s"unknown format")
        else {
          val n = o("batch").num
          val sha = o("headerSha256").str
          if (n != n.floor || n < 0 || n > Int.MaxValue) Left("batch is not a batch number")
          else if (!IdEncoding.isSha256Hex(sha)) Left("headerSha256 is not 64 lowercase hex")
          else Right(BatchMessage(o("manifestUri").str, sha, n.toInt))
        }
      } catch { case NonFatal(e) => Left(s"not a batch message: ${e.getClass.getSimpleName}") }
}
