package scholarchain.storage.load

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.{LoadManifest, LoadTarget}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.GraphValidators.given
import scholarchain.storage.ports.{ObjectStore, StoreError}
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri

/**
 * A load failure before any store write, with an upper snake code (for example
 * `MANIFEST_NOT_FOUND`, `HASH_MISMATCH`) and a detail that names files, never record text.
 */
final case class LoadError(code: String, detail: String)

object LoadError {
  def store(e: StoreError): LoadError = LoadError(IssueCodes.code(e), IssueCodes.detail(e))
}

/** A load manifest as read: the record, its URI as given, and the SHA-256 and size of its bytes. */
final case class ManifestRead(manifest: LoadManifest, uri: String, sha256: String, bytes: Long)

/**
 * `ManifestReader` (STORAGE.md sections 1, 3.1): reads a core `LoadManifest` (one canonical JSON
 * line, SPARK.md section 8k) from S3, parses it with the core codec and validates it with the core
 * validator. The URI may be `s3a://` (Phase 6) and is translated only for the SDK call.
 */
object ManifestReader {

  /** Parses and validates manifest bytes. */
  def parse(
      uri: String,
      bytes: Array[Byte],
      expectedTarget: Option[LoadTarget]
  ): Either[LoadError, ManifestRead] = {
    val text = new String(bytes, StandardCharsets.UTF_8)
    for {
      m <- Json.parse[LoadManifest](text).left.map(LoadError("MANIFEST_INVALID_JSON", _))
      _ <- Validation
        .validate(m)
        .left
        .map(es => LoadError("MANIFEST_INVALID", es.map(_.toString).mkString("; ")))
      _ <- expectedTarget match {
        case Some(t) if t != m.target =>
          Left(
            LoadError("TARGET_MISMATCH", s"manifest target ${m.target.wire}, expected ${t.wire}")
          )
        case _ => Right(())
      }
    } yield ManifestRead(m, uri, IdEncoding.sha256Hex(bytes), bytes.length.toLong)
  }

  /** Reads the manifest at `uri` (`s3://` or `s3a://`) through the port. */
  def read(
      store: ObjectStore,
      retrier: Retrier,
      uri: String,
      expectedTarget: Option[LoadTarget]
  ): Either[LoadError, ManifestRead] =
    for {
      loc <- S3Uri
        .parse(uri)
        .left
        .map(e => LoadError("INVALID_URI", s"${e.reason.code}: ${e.message}"))
      obj <- retrier(store.get(loc)).left.map(LoadError.store)
      o <- obj.toRight(LoadError("MANIFEST_NOT_FOUND", s"no object at ${S3Uri.render(loc)}"))
      r <- parse(uri, o.bytes, expectedTarget)
    } yield r
}
