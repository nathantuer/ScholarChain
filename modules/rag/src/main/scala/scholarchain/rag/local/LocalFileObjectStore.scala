package scholarchain.rag.local

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.ports.*
import scholarchain.storage.uri.S3Location

/** `s3://bucket/keyPrefix…` is read from `dir/…` (RAG.md section 9, the dry run's mapping). */
final case class LocalMount(bucket: String, keyPrefix: String, dir: Path)

/**
 * A **read-only** local file `ObjectStore` that rag owns for its dry run (RAG.md section 9; ruling
 * O9: storage has no local mirror). It maps an `s3://` (or `s3a://`, through `S3Uri.parse`)
 * location to a file under a mount, so a `file://` copy of a graph run is read through the same
 * port and the same SHA-256 checks as S3. Every write is refused (`READ_ONLY_STORE`); the dry run
 * writes its documents and manifests to storage's in-memory fake. Paths that escape the mount are
 * refused.
 */
final class LocalFileObjectStore(mounts: Vector[LocalMount]) extends ObjectStore {

  private def fileOf(loc: S3Location): Either[StoreError, Option[Path]] =
    mounts.find(m => m.bucket == loc.bucket && loc.key.startsWith(m.keyPrefix)) match {
      case None => Right(None)
      case Some(m) =>
        val root = m.dir.toAbsolutePath.normalize
        val p = root.resolve(loc.key.stripPrefix(m.keyPrefix)).normalize
        if (!p.startsWith(root))
          Left(StoreError.validation("INVALID_OBJECT_KEY", "key escapes the mount"))
        else Right(Option.when(Files.isRegularFile(p))(p))
    }

  private def io[A](op: => A): Either[StoreError, A] =
    try Right(op)
    catch {
      case NonFatal(e) =>
        Left(StoreError.validation("LOCAL_READ_FAILED", e.getClass.getSimpleName))
    }

  def putIfAbsent(
      loc: S3Location,
      bytes: Array[Byte],
      sha256: String,
      runId: String
  ): Either[StoreError, PutOutcome] =
    Left(StoreError.validation("READ_ONLY_STORE", "the local file store is read-only"))

  def head(loc: S3Location): Either[StoreError, Option[ObjectHead]] =
    fileOf(loc).flatMap(_.fold(Right(None))(p => io(Some(ObjectHead(Files.size(p), Map.empty)))))

  def get(loc: S3Location): Either[StoreError, Option[StoredObject]] =
    fileOf(loc).flatMap(_.fold(Right(None)) { p =>
      io {
        val b = Files.readAllBytes(p)
        Some(StoredObject(ObjectHead(b.length.toLong, Map.empty), b))
      }
    })

  def digest(loc: S3Location): Either[StoreError, Option[ObjectDigest]] =
    get(loc).map(_.map(o => ObjectDigest(o.bytes.length.toLong, IdEncoding.sha256Hex(o.bytes))))

  def listKeys(bucket: String, prefix: String, maxKeys: Int): Either[StoreError, KeyListing] =
    mounts.find(m => m.bucket == bucket && prefix.startsWith(m.keyPrefix)) match {
      case None => Right(KeyListing(Vector(), false))
      case Some(m) =>
        val root = m.dir.toAbsolutePath.normalize
        io {
          val keys = Using.resource(Files.walk(root)) { s =>
            s.iterator.asScala
              .filter(Files.isRegularFile(_))
              .map(p => m.keyPrefix + root.relativize(p).toString.replace('\\', '/'))
              .filter(_.startsWith(prefix))
              .toVector
          }
          val sorted = keys.sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0)
          KeyListing(sorted.take(maxKeys), sorted.size > maxKeys)
        }
    }
}
