package scholarchain.storage.load

import java.nio.charset.StandardCharsets

import scholarchain.core.layout.{GraphLayout, RunCompleteMismatch, RunCompletion}
import scholarchain.core.model.{RunComplete, RunCompleteFile}
import scholarchain.storage.ports.{ObjectStore, StoreError}
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.{S3Location, S3Uri}

/**
 * Result of [[S3ManifestVerifier.verify]]: `rejected` lists every failed file (empty means the
 * target may be loaded); `counters` are `filesChecked`, `filesVerified`, `bytesVerified`.
 */
final case class Verification(rejected: Vector[RejectedRecord], counters: Map[String, Long]) {
  def ok: Boolean = rejected.isEmpty
}

/**
 * `S3ManifestVerifier` (STORAGE.md section 2.4). Before any store write of a target:
 *
 *   1. the graph run's `_RUN_COMPLETE.json` (core `GraphLayout.runComplete`) must exist and parse
 *      (core `RunCompletion.parse`), and its `runId` must be the manifest's (`MARKER_MISSING`,
 *      `MARKER_INVALID`, `MARKER_RUN_MISMATCH`: the whole target fails);
 *   1. every `LoadFile` (and the manifest itself) must lie under the graph marker base and be
 *      listed in the marker with the same size and SHA-256 (core `RunCompletion.verify` on the
 *      manifest's subset: `NOT_IN_RUN_COMPLETE`, `RUN_COMPLETE_SIZE_MISMATCH`,
 *      `RUN_COMPLETE_HASH_MISMATCH`, `FILE_OUTSIDE_GRAPH_ROOT`);
 *   1. every `LoadFile` is read with a streamed `GetObject` (port `digest`) and its byte count and
 *      SHA-256 compared with the manifest (`FILE_MISSING`, `SIZE_MISMATCH`, `HASH_MISMATCH`).
 *
 * Each failed file is one [[RejectedRecord]] with the file path as written (`s3a://` kept). Phase 6
 * objects are never re-uploaded.
 */
object S3ManifestVerifier {

  private def rel(base: S3Location, path: String): Either[String, String] =
    S3Uri.parse(path) match {
      case Left(e) => Left(s"${e.reason.code}: ${e.message}")
      case Right(l) if l.bucket == base.bucket && l.key.startsWith(base.key) =>
        Right(l.key.substring(base.key.length))
      case Right(_) => Left(s"'$path' is not under the graph root")
    }

  def verify(
      store: ObjectStore,
      retrier: Retrier,
      read: ManifestRead,
      graphRoot: String,
      loadRunId: String
  ): Either[LoadError, Verification] = {
    val m = read.manifest
    def reject(path: String, sha: String, reason: String, detail: String) =
      RejectedRecord(m.target, None, path, reason, detail, path, sha, m.runId, loadRunId)

    for {
      markerUri <- GraphLayout
        .runComplete(graphRoot, m.runId)
        .left
        .map(LoadError("INVALID_GRAPH_ROOT", _))
      baseUri <- GraphLayout.markerBase(graphRoot).left.map(LoadError("INVALID_GRAPH_ROOT", _))
      base <- S3Uri
        .parse(baseUri + "x")
        .map(l => l.copy(key = l.key.dropRight(1)))
        .left
        .map(e => LoadError("INVALID_GRAPH_ROOT", e.message))
      markerLoc <- S3Uri.parse(markerUri).left.map(e => LoadError("INVALID_GRAPH_ROOT", e.message))
      markerObj <- retrier(store.get(markerLoc)).left.map(LoadError.store)
      markerBytes <- markerObj.toRight(LoadError("MARKER_MISSING", s"no marker at $markerUri"))
      marker <- RunCompletion
        .parse(new String(markerBytes.bytes, StandardCharsets.UTF_8))
        .left
        .map(es => LoadError("MARKER_INVALID", es.mkString("; ")))
      _ <-
        if (marker.runId == m.runId) Right(())
        else
          Left(LoadError("MARKER_RUN_MISMATCH", s"marker run ${marker.runId}, manifest ${m.runId}"))
      result <- checkFiles(store, retrier, read, base, marker, reject)
    } yield result
  }

  private def checkFiles(
      store: ObjectStore,
      retrier: Retrier,
      read: ManifestRead,
      base: S3Location,
      marker: RunComplete,
      reject: (String, String, String, String) => RejectedRecord
  ): Either[LoadError, Verification] = {
    val m = read.manifest
    val byPath = marker.files.map(f => f.path -> f).toMap
    // (path as written, sha256, bytes) of the manifest itself and of every file.
    val entries =
      (read.uri, read.sha256, read.bytes) +: m.files.map(f => (f.path, f.sha256, f.bytes))

    val markerRejects: Vector[RejectedRecord] = entries.flatMap { (path, sha, bytes) =>
      rel(base, path) match {
        case Left(msg) => Vector(reject(path, sha, "FILE_OUTSIDE_GRAPH_ROOT", msg))
        case Right(r) =>
          val listing = Vector(RunCompleteFile(r, bytes, sha, byPath.get(r).flatMap(_.records)))
          val subset = marker.copy(files = byPath.get(r).toVector)
          RunCompletion.verify(subset, listing).flatMap {
            case RunCompleteMismatch.Extra(p) =>
              Vector(reject(path, sha, "NOT_IN_RUN_COMPLETE", s"'$p' is not listed in the marker"))
            case RunCompleteMismatch.Size(_, e, a) =>
              Vector(
                reject(path, sha, "RUN_COMPLETE_SIZE_MISMATCH", s"marker $e bytes, manifest $a")
              )
            case RunCompleteMismatch.Hash(_, e, a) =>
              Vector(reject(path, sha, "RUN_COMPLETE_HASH_MISMATCH", s"marker $e, manifest $a"))
            case _ => Vector.empty
          }
      }
    }

    val digests: Either[LoadError, Vector[Option[RejectedRecord]]] =
      m.files.foldLeft[Either[LoadError, Vector[Option[RejectedRecord]]]](Right(Vector.empty)) {
        (acc, f) =>
          acc.flatMap { done =>
            S3Uri.parse(f.path) match {
              case Left(_) => Right(done :+ None) // reported above as FILE_OUTSIDE_GRAPH_ROOT
              case Right(loc) =>
                retrier(store.digest(loc)) match {
                  case Left(e: StoreError) => Left(LoadError.store(e))
                  case Right(None) =>
                    Right(done :+ Some(reject(f.path, f.sha256, "FILE_MISSING", "no object")))
                  case Right(Some(d)) if d.sizeBytes != f.bytes =>
                    Right(
                      done :+ Some(
                        reject(
                          f.path,
                          f.sha256,
                          "SIZE_MISMATCH",
                          s"read ${d.sizeBytes} bytes, manifest ${f.bytes}"
                        )
                      )
                    )
                  case Right(Some(d)) if d.sha256 != f.sha256 =>
                    Right(
                      done :+ Some(
                        reject(f.path, f.sha256, "HASH_MISMATCH", s"read sha256 ${d.sha256}")
                      )
                    )
                  case Right(Some(_)) => Right(done :+ None)
                }
            }
          }
      }

    digests.map { ds =>
      val rejected = markerRejects ++ ds.flatten
      val failedPaths = rejected.map(_.sourcePath).toSet
      val verified = m.files.filterNot(f => failedPaths.contains(f.path))
      Verification(
        rejected,
        Map(
          "filesChecked" -> m.files.size.toLong,
          "filesVerified" -> verified.size.toLong,
          "bytesVerified" -> verified.map(_.bytes).sum
        )
      )
    }
  }
}
