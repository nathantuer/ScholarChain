package scholarchain.storage.testkit

import scala.collection.mutable

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.ports.*
import scholarchain.storage.uri.{S3Location, S3Uri}

/**
 * In-memory [[ObjectStore]] modelling S3 conditional writes (STORAGE.md section 2.4):
 *
 *   - `putIfAbsent` on an absent key creates it (200); on a present key the conditional write fails
 *     with 412 `[V8]`, and the fake then compares the stored `scholarchain-sha256` as the adapter
 *     does after its `HeadObject`.
 *   - A 409 (a delete raced the write `[V8]`) is modelled by injecting an error of class
 *     `ConditionalWriteRaced` on [[FakeObjectStore.Ops.Put]]; with `applied = true` the object is
 *     written and the error still returned.
 *   - Throttling and 500 are injected the same way on any operation.
 *
 * Buckets are created implicitly. Keys are validated with [[S3Uri.validateKey]]; an invalid key is
 * `Left` with code `INVALID_OBJECT_KEY`. Not thread-safe across JVMs; safe across threads.
 */
final class FakeObjectStore(val injector: FailureInjector = new FailureInjector)
    extends ObjectStore {

  private val objects = mutable.Map.empty[S3Location, StoredObject]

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
  ): Either[StoreError, PutOutcome] = synchronized {
    for {
      _ <- checkKey(loc)
      _ <-
        if (IdEncoding.sha256Hex(bytes) == sha256) Right(())
        else Left(StoreError.validation("SHA256_MISMATCH", "sha256 does not match the bytes"))
      outcome <- injector.next(FakeObjectStore.Ops.Put) match {
        case Some(f) =>
          if (f.applied && !objects.contains(loc)) store(loc, bytes, sha256, runId)
          Left(f.error)
        case None =>
          objects.get(loc) match {
            case None =>
              store(loc, bytes, sha256, runId)
              Right(PutOutcome.Created)
            case Some(existing) =>
              existing.head.sha256 match {
                case Some(h) if h == sha256 => Right(PutOutcome.AlreadyPresentSameContent)
                case other => Right(PutOutcome.Conflict(other))
              }
          }
      }
    } yield outcome
  }

  private def store(loc: S3Location, bytes: Array[Byte], sha256: String, runId: String): Unit =
    objects(loc) = StoredObject(
      ObjectHead(
        bytes.length.toLong,
        Map(ObjectMetadataKeys.Sha256 -> sha256, ObjectMetadataKeys.RunId -> runId)
      ),
      bytes.clone()
    )

  /**
   * Test setup only: writes an object unconditionally with arbitrary metadata (for example an
   * object written by another tool without `scholarchain-sha256`). Not part of the port.
   */
  def seed(loc: S3Location, bytes: Array[Byte], userMetadata: Map[String, String]): Unit =
    synchronized {
      objects(loc) = StoredObject(ObjectHead(bytes.length.toLong, userMetadata), bytes.clone())
    }

  override def head(loc: S3Location): Either[StoreError, Option[ObjectHead]] = synchronized {
    checkKey(loc).flatMap { _ =>
      injector.next(FakeObjectStore.Ops.Head) match {
        case Some(f) => Left(f.error)
        case None => Right(objects.get(loc).map(_.head))
      }
    }
  }

  override def get(loc: S3Location): Either[StoreError, Option[StoredObject]] = synchronized {
    checkKey(loc).flatMap { _ =>
      injector.next(FakeObjectStore.Ops.Get) match {
        case Some(f) => Left(f.error)
        case None => Right(objects.get(loc).map(o => o.copy(bytes = o.bytes.clone())))
      }
    }
  }

  override def digest(loc: S3Location): Either[StoreError, Option[ObjectDigest]] = synchronized {
    checkKey(loc).flatMap { _ =>
      injector.next(FakeObjectStore.Ops.Digest) match {
        case Some(f) => Left(f.error)
        case None =>
          Right(
            objects
              .get(loc)
              .map(o => ObjectDigest(o.bytes.length.toLong, IdEncoding.sha256Hex(o.bytes)))
          )
      }
    }
  }

  override def listKeys(
      bucket: String,
      prefix: String,
      maxKeys: Int
  ): Either[StoreError, KeyListing] = synchronized {
    if (maxKeys < 1 || maxKeys > 1000)
      Left(StoreError.validation("INVALID_MAX_KEYS", s"maxKeys $maxKeys is outside 1..1000"))
    else
      injector.next(FakeObjectStore.Ops.List) match {
        case Some(f) => Left(f.error)
        case None =>
          val all = objects.keys
            .filter(l => l.bucket == bucket && l.key.startsWith(prefix))
            .map(_.key)
            .toVector
            .sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0)
          Right(KeyListing(all.take(maxKeys), all.size > maxKeys))
      }
  }

  /** Every stored location, byte-wise sorted by bucket then key (test inspection). */
  def locations: Vector[S3Location] = synchronized {
    objects.keys.toVector.sortWith { (a, b) =>
      val c = IdEncoding.compareUtf8(a.bucket, b.bucket)
      if (c != 0) c < 0 else IdEncoding.compareUtf8(a.key, b.key) < 0
    }
  }
}

object FakeObjectStore {

  /** Operation names for [[FailureInjector]]. */
  object Ops {
    val Put = "putIfAbsent"
    val Head = "head"
    val Get = "get"
    val Digest = "digest"
    val List = "listKeys"
  }
}
