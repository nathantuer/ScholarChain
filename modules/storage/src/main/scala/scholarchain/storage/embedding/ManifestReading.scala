package scholarchain.storage.embedding

import scala.collection.mutable

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.ports.{ObjectStore, StoreError}
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri

/**
 * A read and verified manifest header (review R-P8 MAJOR-2): the header, its SHA-256 and size.
 * Units are not held here; they are read part by part through [[ManifestParts]] or streamed with
 * [[ManifestReading.foreachUnit]].
 */
final case class ReadManifest(
    uri: String,
    sha256: String,
    header: ManifestHeader,
    headerBytes: Long
)

/**
 * Reads and verifies a manifest (section 16.3: header and part hashes, `HASH_MISMATCH`). The header
 * is read alone ([[readUri]]); parts are read and verified one at a time, when needed.
 */
object ManifestReading {

  private def invalid(code: String, d: String) = StoreError.validation(code, d)

  def read(
      objects: ObjectStore,
      retrier: Retrier,
      storeRoot: String,
      graphRunId: String,
      ingestRunId: String
  ): Either[StoreError, ReadManifest] =
    EmbeddingLayout
      .header(storeRoot, graphRunId, ingestRunId)
      .left
      .map(invalid("INVALID_OBJECT_KEY", _))
      .flatMap(readUri(objects, retrier, _))

  private[embedding] def bytes(objects: ObjectStore, retrier: Retrier, uri: String) =
    S3Uri
      .parse(uri)
      .left
      .map(e => invalid("INVALID_OBJECT_KEY", e.message))
      .flatMap(loc => retrier(objects.get(loc)))
      .flatMap(_.toRight(StoreError.missing("MANIFEST_NOT_FOUND", s"no object at $uri")))
      .map(_.bytes)

  /**
   * Reads the header only and checks it is consistent: the parts' and the indexes' unit counts each
   * sum to `unitCount`, and index names are distinct (`INVALID_MANIFEST`).
   */
  def readUri(
      objects: ObjectStore,
      retrier: Retrier,
      uri: String
  ): Either[StoreError, ReadManifest] =
    for {
      hb <- bytes(objects, retrier, uri)
      h <- ManifestHeader.fromBytes(hb).left.map(invalid("INVALID_MANIFEST", _))
      _ <-
        if (h.parts.map(_.units.toLong).sum != h.unitCount.toLong)
          Left(invalid("INVALID_MANIFEST", "unitCount differs from the parts"))
        else if (h.indexes.map(_.units.toLong).sum != h.unitCount.toLong)
          Left(invalid("INVALID_MANIFEST", "unitCount differs from the indexes"))
        else if (h.indexes.map(_.name).distinct.size != h.indexes.size)
          Left(invalid("INVALID_MANIFEST", "an index is listed twice"))
        else if (h.parts.exists(_.units < 1) || h.indexes.exists(_.units < 1))
          Left(invalid("INVALID_MANIFEST", "a part or index has no unit"))
        else Right(())
    } yield ReadManifest(uri, IdEncoding.sha256Hex(hb), h, hb.length.toLong)

  /**
   * Reads and verifies part `n` (SHA-256, size, unit count, `unitIndex` = `first`, `first + 1`,
   * ...).
   */
  def readPart(
      objects: ObjectStore,
      retrier: Retrier,
      m: ReadManifest,
      n: Int,
      first: Int
  ): Either[StoreError, Vector[ManifestUnit]] = {
    val p = m.header.parts(n)
    bytes(objects, retrier, p.uri).flatMap { b =>
      if (IdEncoding.sha256Hex(b) != p.sha256 || b.length.toLong != p.bytes)
        Left(invalid("HASH_MISMATCH", s"part ${p.uri} differs from the header"))
      else {
        val out = Vector.newBuilder[ManifestUnit]
        var count = 0
        var error: Option[StoreError] = None
        val it = new String(b, "UTF-8").split("\n").iterator.filter(_.nonEmpty)
        while (error.isEmpty && it.hasNext)
          ManifestUnit.fromLine(it.next()) match {
            case Left(msg) => error = Some(invalid("INVALID_MANIFEST", msg))
            case Right(u) if u.unitIndex != first + count =>
              error = Some(invalid("INVALID_MANIFEST", "unitIndex is not 0..n-1 in order"))
            case Right(u) => out += u; count += 1
          }
        error match {
          case Some(e) => Left(e)
          case None if count != p.units =>
            Left(invalid("HASH_MISMATCH", s"part ${p.uri} unit count"))
          case None => Right(out.result())
        }
      }
    }
  }

  /** Streams every unit in order, one part resident at a time. */
  def foreachUnit(objects: ObjectStore, retrier: Retrier, m: ReadManifest)(
      f: ManifestUnit => Unit
  ): Either[StoreError, Unit] =
    m.header.parts.indices
      .foldLeft[Either[StoreError, Int]](Right(0)) { (acc, n) =>
        acc.flatMap(first =>
          readPart(objects, retrier, m, n, first).map { us =>
            us.foreach(f); first + us.size
          }
        )
      }
      .map(_ => ())

  /**
   * Every unit of the manifest in memory. For tests and small manifests only; the runner and the
   * planner never call it (they stream).
   */
  def readUnits(
      objects: ObjectStore,
      retrier: Retrier,
      m: ReadManifest
  ): Either[StoreError, Vector[ManifestUnit]] = {
    val all = Vector.newBuilder[ManifestUnit]
    foreachUnit(objects, retrier, m)(all += _).map(_ => all.result())
  }
}

/**
 * The lazy part reader of one manifest (review R-P8 MAJOR-2). Units are requested in increasing
 * ranges ([[units]]); at most one part is resident: the next part is loaded only after the current
 * one is dropped, and a range that crosses a part boundary keeps only its own slice of the earlier
 * part. `partLoads` and `peakResidentUnits` are measured for the residency test (review R-P8-2
 * N-NIT-1: the former `maxResidentParts` was set to 1 by construction and measured nothing, so it
 * was removed; the unit peak is the meaningful bound). Each part is verified when it is loaded.
 */
final class ManifestParts(objects: ObjectStore, retrier: Retrier, val manifest: ReadManifest) {

  private val parts = manifest.header.parts
  private val starts: Vector[Int] = parts.scanLeft(0)(_ + _.units).init
  private var current: Option[(Int, Vector[ManifestUnit])] = None

  /** Parts read from the object store so far. */
  var partLoads: Int = 0

  /** Most units held at the same time (the resident part plus a crossing range's carried slice). */
  var peakResidentUnits: Int = 0

  private def partOf(unit: Int): Int = {
    val i = starts.lastIndexWhere(_ <= unit)
    if (i < 0) 0 else i
  }

  private def load(n: Int, carried: Int): Either[StoreError, Vector[ManifestUnit]] =
    current match {
      case Some((k, us)) if k == n => Right(us)
      case _ =>
        current = None // drop the resident part before reading the next one
        ManifestReading.readPart(objects, retrier, manifest, n, starts(n)).map { us =>
          current = Some(n -> us)
          partLoads += 1
          peakResidentUnits = math.max(peakResidentUnits, carried + us.size)
          us
        }
    }

  /**
   * Units `first..last` (inclusive, by `unitIndex`), each of index `index` (`INVALID_MANIFEST`
   * otherwise).
   */
  def units(first: Int, last: Int, index: String): Either[StoreError, Vector[ManifestUnit]] =
    if (first < 0 || last < first || last >= manifest.header.unitCount)
      Left(
        StoreError.validation("INVALID_MANIFEST", s"units $first..$last are not in the manifest")
      )
    else {
      val out = mutable.ArrayBuffer.empty[ManifestUnit]
      var error: Option[StoreError] = None
      var p = partOf(first)
      while (error.isEmpty && p < parts.size && starts(p) <= last) {
        load(p, out.size) match {
          case Left(e) => error = Some(e)
          case Right(us) =>
            val from = math.max(first, starts(p)) - starts(p)
            val to = math.min(last, starts(p) + us.size - 1) - starts(p)
            out ++= us.iterator.slice(from, to + 1)
        }
        p += 1
      }
      error match {
        case Some(e) => Left(e)
        case None if out.exists(_.index != index) =>
          Left(StoreError.validation("INVALID_MANIFEST", s"units $first..$last are not all $index"))
        case None if out.size != last - first + 1 =>
          Left(StoreError.validation("INVALID_MANIFEST", s"units $first..$last are incomplete"))
        case None => Right(out.toVector)
      }
    }
}
