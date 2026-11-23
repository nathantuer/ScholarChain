package scholarchain.storage.load

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.{IdEncoding, IdKind, RunIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{Provenance, RunInput, RunManifest, SnapshotRef, SourceType}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.storage.layout.StorageLayout
import scholarchain.storage.ports.{ObjectStore, PutOutcome}
import scholarchain.storage.retry.Retrier
import scholarchain.storage.uri.S3Uri

/**
 * The run manifest of one load invocation (STORAGE.md sections 1, 2.2, 2.3): each invocation is
 * itself a run, with a fresh `run1:` ID, a core `RunManifest` with `stage = "storage-load"`,
 * `parentRunIds = [graph run]`, and `inputs` and `provenance.sourceRecordIds` taken from the load
 * manifest's `ds1:` provenance. `parameters` record every setting that changes output. It is
 * written once with `putIfAbsent` to
 * `{root}/reports/storage-load/target=<t>/graph-run=run-<uuid>/load=run-<uuid>/run-manifest.json`.
 */
object StorageRunManifest {

  val Stage: String = "storage-load"

  /** `ds1:<manifest key>:<snapshot>` back to its source and snapshot. */
  def parseDatasetSnapshot(id: String): Either[String, SnapshotRef] = {
    val prefix = IdKind.DatasetSnapshot.prefix
    if (!id.startsWith(prefix)) Left(s"'$id' is not a ds1: dataset snapshot ID")
    else {
      val body = id.substring(prefix.length)
      val i = body.indexOf(':')
      if (i <= 0) Left(s"'$id' has no '<source>:<snapshot>' body")
      else
        SourceType
          .fromManifestKey(body.substring(0, i))
          .toRight(s"'$id' names an unknown source '${body.substring(0, i)}'")
          .map(SnapshotRef(_, body.substring(i + 1)))
    }
  }

  /**
   * Builds and validates the manifest. Every `provenance.sourceRecordIds` entry of the load
   * manifest must be a `ds1:` ID; each becomes one input whose `uri` is the load manifest URI as
   * written (the file this invocation read).
   */
  def build(
      read: ManifestRead,
      loadRunId: String,
      codeVersion: String,
      startedAt: String,
      parameters: Map[String, String]
  ): Either[LoadError, RunManifest] = {
    val m = read.manifest
    val parsed = m.provenance.sourceRecordIds.map(id => parseDatasetSnapshot(id).map(id -> _))
    for {
      _ <-
        if (RunIds.isValid(loadRunId) && loadRunId != m.runId) Right(())
        else Left(LoadError("INVALID_RUN_ID", s"'$loadRunId' is not a fresh load run ID"))
      refs <- parsed.collectFirst { case Left(e) => e } match {
        case Some(e) => Left(LoadError("MANIFEST_PROVENANCE_NOT_DS1", e))
        case None => Right(parsed.collect { case Right(r) => r })
      }
      label <- RunIds.snapshotLabel(loadRunId).left.map(LoadError("INVALID_RUN_ID", _))
      ids = IdEncoding.sortedDistinct(refs.map(_._1))
      snaps = refs
        .map(_._2)
        .distinct
        .sortWith((a, b) =>
          IdEncoding.compareUtf8(
            s"${a.sourceType.manifestKey}:${a.snapshot}",
            s"${b.sourceType.manifestKey}:${b.snapshot}"
          ) < 0
        )
      rm = RunManifest(
        runId = loadRunId,
        schemaVersion = 1,
        stage = Stage,
        codeVersion = codeVersion,
        startedAt = startedAt,
        inputs = snaps.map(s => RunInput(s.sourceType, s.snapshot, read.uri)),
        parentRunIds = Vector(m.runId),
        policyVersions = Map("graph" -> m.policyVersion, "storage-layout" -> StorageLayout.Version),
        parameters = parameters ++ Map(
          "target" -> m.target.wire,
          "manifestUri" -> read.uri,
          "manifestSha256" -> read.sha256
        ),
        provenance = Provenance(
          sourceType = SourceType.ScholarChain,
          snapshot = label,
          sourceRecordIds = ids,
          runId = loadRunId,
          schemaVersion = 1,
          upstreamSnapshots = snaps,
          policyVersion = None
        )
      )
      valid <- Validation
        .validate(rm)
        .left
        .map(es => LoadError("RUN_MANIFEST_INVALID", es.map(_.toString).mkString("; ")))
    } yield valid
  }

  /**
   * Writes the manifest (canonical JSON) with `putIfAbsent`; returns its URI. A rerun with equal
   * content is accepted; other content at the key is `RUN_MANIFEST_CONFLICT` (never overwritten).
   */
  def write(
      store: ObjectStore,
      retrier: Retrier,
      storeRoot: String,
      read: ManifestRead,
      manifest: RunManifest
  ): Either[LoadError, (String, PutOutcome)] =
    for {
      uri <- StorageLayout
        .loadRunManifest(storeRoot, read.manifest.target, read.manifest.runId, manifest.runId)
        .left
        .map(LoadError("INVALID_OBJECT_KEY", _))
      loc <- S3Uri.parse(uri).left.map(e => LoadError("INVALID_OBJECT_KEY", e.message))
      bytes = Json.canonical(manifest).getBytes(StandardCharsets.UTF_8)
      out <- retrier(
        store.putIfAbsent(loc, bytes, IdEncoding.sha256Hex(bytes), manifest.runId)
      ).left
        .map(LoadError.store)
      _ <- out match {
        case PutOutcome.Conflict(h) =>
          Left(
            LoadError(
              "RUN_MANIFEST_CONFLICT",
              s"$uri holds other content (${h.getOrElse("no hash")})"
            )
          )
        case _ => Right(())
      }
    } yield uri -> out
}
