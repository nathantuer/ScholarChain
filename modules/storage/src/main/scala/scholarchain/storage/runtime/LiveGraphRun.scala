package scholarchain.storage.runtime

import java.nio.file.{Files, LinkOption, Path, Paths}

import scala.collection.concurrent.TrieMap
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import scholarchain.core.layout.GraphLayout
import scholarchain.core.model.{LoadFile, LoadManifest, LoadTarget, TimeWindow}
import scholarchain.storage.config.StorageSettings
import scholarchain.storage.load.{
  LoadError,
  ManifestRead,
  ManifestReader,
  RecordSource,
  S3ManifestVerifier,
  Verification
}
import scholarchain.storage.parquet.{ParquetGraphTables, ParquetRows}
import scholarchain.storage.ports.{ObjectStore, StoreError}
import scholarchain.storage.repo.{ArtifactRegistry, RegistryRunState, StoreInstance}
import scholarchain.storage.retry.{ErrorClass, Retrier}
import scholarchain.storage.uri.S3Uri

/**
 * The registry partitions [[LiveGraphRun.open]] reads (STORAGE.md section 17.11).
 *
 *   - `activeStore`: whose `ACTIVE` item names the graph run to serve. `ACTIVE` is the metric
 *     cache's, `DYNAMODB#<table prefix>` (sections 4.2, 15.2, R-P7 m6); its `RUN#` entry must be
 *     `LOADED`.
 *   - `tablesStore`: whose `RUN#<graphRunId>` registration names the graph run's `S3` load
 *     manifest. The only loader that registers the `S3` manifest is the entity-link loader, under
 *     `DYNAMODB#<table prefix>-entity-link-cache` (section 4.2); its entry must be `LOADED`, which
 *     is also the section 4.2 rule that the runtime checks the entity-link `RUN#` state before it
 *     uses the cache for the active run.
 */
final case class LiveGraphRunStores(activeStore: StoreInstance, tablesStore: StoreInstance)

object LiveGraphRunStores {

  /** The two partitions for the configured table prefix. */
  def of(s: StorageSettings): LiveGraphRunStores =
    LiveGraphRunStores(
      StoreInstance(LoadTarget.DynamoDb, s.tablePrefix),
      StoreInstance(LoadTarget.DynamoDb, s.tableName("entity-link-cache"))
    )
}

/**
 * The opened, verified graph run the runtime serves (STORAGE.md section 17.11): its ID, the
 * verified `S3` load manifest (with the URI and SHA-256 as read), the windows, the policy version,
 * the per-window table reader over `sources` with downloads under `downloadDir`, and the
 * verification counters. Provenance: `graphRunId`, `manifestRead.uri` and `manifestRead.sha256`
 * identify every row the reader returns (each row also names its file and SHA-256, `TableRow`).
 *
 * `windows` are derived, not configured: the distinct `window=<label>` segments of the manifest's
 * `metrics/type=researcher-collaboration/` files (core `GraphLayout.dir`), each a valid core
 * `TimeWindow` label, ordered by start year then end year. `all` and other tables' windows are not
 * included. `close()` deletes the download directory.
 */
final class LiveGraphRun private[runtime] (
    val graphRunId: String,
    val manifestRead: ManifestRead,
    val windows: Vector[TimeWindow],
    val tables: GraphTableReader,
    val downloadDir: Path,
    val verification: Verification
) extends AutoCloseable {

  def manifest: LoadManifest = manifestRead.manifest

  def policyVersion: String = manifest.policyVersion

  def windowLabels: Vector[String] = windows.map(_.label)

  /** Deletes the download directory and its files (never follows links); errors are ignored. */
  override def close(): Unit = LiveGraphRun.deleteTree(downloadDir)
}

object LiveGraphRun {

  /** The only writable path of the runtime task (decision O13-3, task definition): `/tmp`. */
  val DefaultDownloadParent: Path = Paths.get("/tmp")

  private def fail(code: String, msg: String): Left[StoreError, Nothing] =
    Left(StoreError.validation(code, msg))

  private def fromLoad(e: LoadError): StoreError =
    StoreError(ErrorClass.Validation, e.code, e.detail)

  /**
   * Opens the active graph run, fail closed, in this order:
   *
   *   1. `ACTIVE` of `stores.activeStore` (`NO_ACTIVE_RUN` when absent); every store in
   *      `consistentWith` (for example `NEPTUNE#<cluster resource ID>`) must name the same run
   *      (`ACTIVE_RUN_MISMATCH`, or `NO_ACTIVE_RUN` when it has none);
   *   1. the active store's `RUN#` entry is `LOADED` (`RUN_NOT_LOADED`);
   *   1. the `RUN#` registration of `stores.tablesStore` exists (`TABLES_NOT_REGISTERED`), has an
   *      intact content hash (`CONTENT_HASH_MISMATCH`) and is `LOADED` (`RUN_NOT_LOADED`);
   *   1. its manifest URI is read with `ManifestReader` (target `S3`; its codes, for example
   *      `MANIFEST_NOT_FOUND`, `TARGET_MISMATCH`), and the bytes' SHA-256 must equal the registered
   *      one (`MANIFEST_SHA_MISMATCH`), its run the active run (`GRAPH_RUN_MISMATCH`) and its
   *      policy version the registered one (`POLICY_VERSION_MISMATCH`);
   *   1. `S3ManifestVerifier` (marker, sizes, hashes; one streamed `GetObject` per file) must
   *      reject nothing (`MANIFEST_VERIFICATION_FAILED`, naming the first reasons); `checkRunId`
   *      names the check in rejected records (the caller's startup run ID);
   *   1. at least one window (`NO_WINDOWS`);
   *   1. a new download directory under `downloadParent` (`LOCAL_WRITE_FAILED`).
   *
   * `sources` builds the row readers from the download function (production:
   * `ParquetGraphTables.sources`, which hash-checks each download again); each downloaded file is
   * deleted as soon as its rows are read (the reader keeps the rows). No store is written.
   */
  def open(
      registry: ArtifactRegistry,
      objects: ObjectStore,
      retrier: Retrier,
      graphRoot: String,
      stores: LiveGraphRunStores,
      checkRunId: String,
      downloadParent: Path = DefaultDownloadParent,
      maxRows: Long = 50000L,
      sources: (LoadFile => Either[LoadError, Path]) => GraphTableSources =
        ParquetGraphTables.sources,
      consistentWith: Vector[StoreInstance] = Vector.empty
  ): Either[StoreError, LiveGraphRun] =
    for {
      run <- ActiveGraphRun.of(registry, stores.activeStore)
      _ <- consistentWith.foldLeft[Either[StoreError, Unit]](Right(())) { (acc, st) =>
        acc.flatMap(_ =>
          ActiveGraphRun.of(registry, st).flatMap { other =>
            if (other == run) Right(())
            else fail("ACTIVE_RUN_MISMATCH", s"${st.pk} ACTIVE is $other, not $run")
          }
        )
      }
      v <- verifyRun(registry, objects, retrier, graphRoot, stores, run, checkRunId)
      dir <-
        try Right(Files.createTempDirectory(downloadParent, "scholarchain-graph-run-"))
        catch {
          case NonFatal(e) => fail("LOCAL_WRITE_FAILED", e.getClass.getSimpleName)
        }
    } yield {
      val tables =
        new GraphTableReader(
          v.manifestRead.manifest,
          graphRoot,
          cleaned(sources, objects, retrier, dir),
          maxRows
        )
      new LiveGraphRun(run, v.manifestRead, v.windows, tables, dir, v.verification)
    }

  /** The result of [[verifyRun]]: the verified `S3` manifest, its verification and its windows. */
  final case class VerifiedRun(
      graphRunId: String,
      manifestRead: ManifestRead,
      verification: Verification,
      windows: Vector[TimeWindow]
  )

  /**
   * Steps 2 to 6 of [[open]] for a named graph run `run`, without the `ACTIVE` lookup and without a
   * download directory: the active store's `RUN#` entry is `LOADED`, the `tablesStore` registration
   * is intact and `LOADED`, its `S3` manifest is the registered one (SHA-256, run, policy version),
   * `S3ManifestVerifier` rejects nothing and at least one window exists. The same codes as
   * [[open]]. `open` calls it after `ACTIVE`, and the `activate` CLI ([[GraphRunActivation]]) calls
   * it before it writes `ACTIVE`, so an activated run passes these checks. No store is written.
   */
  def verifyRun(
      registry: ArtifactRegistry,
      objects: ObjectStore,
      retrier: Retrier,
      graphRoot: String,
      stores: LiveGraphRunStores,
      run: String,
      checkRunId: String
  ): Either[StoreError, VerifiedRun] =
    for {
      active <- registry.registryRun(stores.activeStore, run)
      _ <- active match {
        case Some(r) if r.state == RegistryRunState.Loaded.wire => Right(())
        case other =>
          fail(
            "RUN_NOT_LOADED",
            s"${stores.activeStore.pk} RUN#$run is ${other.fold("absent")(_.state)}"
          )
      }
      reg <- registry
        .registeredRun(stores.tablesStore, run)
        .flatMap(
          _.toRight(
            StoreError.missing(
              "TABLES_NOT_REGISTERED",
              s"no RUN#$run at ${stores.tablesStore.pk} (the S3 load manifest)"
            )
          )
        )
      _ <-
        if (reg.run.state == RegistryRunState.Loaded.wire) Right(())
        else fail("RUN_NOT_LOADED", s"${stores.tablesStore.pk} RUN#$run is ${reg.run.state}")
      read <- ManifestReader
        .read(objects, retrier, reg.registration.manifestUri, Some(LoadTarget.S3))
        .left
        .map(fromLoad)
      _ <-
        if (read.sha256 == reg.registration.manifestSha256) Right(())
        else fail("MANIFEST_SHA_MISMATCH", s"${read.uri} is not the registered manifest")
      _ <-
        if (read.manifest.runId == run) Right(())
        else fail("GRAPH_RUN_MISMATCH", s"the manifest is run ${read.manifest.runId}, not $run")
      _ <-
        if (read.manifest.policyVersion == reg.registration.policyVersion) Right(())
        else
          fail(
            "POLICY_VERSION_MISMATCH",
            s"manifest ${read.manifest.policyVersion}, registered ${reg.registration.policyVersion}"
          )
      verification <- S3ManifestVerifier
        .verify(objects, retrier, read, graphRoot, checkRunId)
        .left
        .map(fromLoad)
      _ <-
        if (verification.ok) Right(())
        else
          fail(
            "MANIFEST_VERIFICATION_FAILED",
            s"${verification.rejected.size} file(s) rejected: " +
              verification.rejected.map(_.reason).distinct.take(5).mkString(", ")
          )
      windows <- windowsOf(read.manifest, graphRoot)
      _ <- if (windows.nonEmpty) Right(()) else fail("NO_WINDOWS", "no researcher-metrics window")
    } yield VerifiedRun(run, read, verification, windows)

  /**
   * The windows of the manifest (see [[LiveGraphRun]]): the `window=` segment of every
   * researcher-metrics file, validated with the core layout and `TimeWindow.parse`.
   */
  def windowsOf(
      manifest: LoadManifest,
      graphRoot: String
  ): Either[StoreError, Vector[TimeWindow]] = {
    val t = GraphTable.ResearcherMetrics
    val labels = manifest.files.flatMap { f =>
      S3Uri.parse(f.path).toOption.toVector.flatMap { loc =>
        loc.key.split('/').toVector.collectFirst {
          case seg if seg.startsWith("window=") => seg.stripPrefix("window=")
        }
      }
    }.distinct
    labels
      .foldLeft[Either[StoreError, Vector[TimeWindow]]](Right(Vector.empty)) { (acc, label) =>
        acc.flatMap { ws =>
          TimeWindow.parse(label) match {
            case Left(_) => Right(ws) // `all` and the windows of other layouts are not windows
            case Right(w) =>
              val under = for {
                dir <- GraphLayout.dir(graphRoot, t.family, t.tpe, label, manifest.runId).toOption
                base <- S3Uri.parse(dir + "x").toOption
              } yield manifest.files.exists(f =>
                S3Uri
                  .parse(f.path)
                  .toOption
                  .exists(l => l.bucket == base.bucket && l.key.startsWith(base.key.dropRight(1)))
              )
              Right(if (under.contains(true)) ws :+ w else ws)
          }
        }
      }
      .map(_.sortBy(w => (w.startYear, w.endYear)))
  }

  /**
   * Row readers whose downloads land in `dir` and are deleted right after their rows are read.
   */
  private def cleaned(
      sources: (LoadFile => Either[LoadError, Path]) => GraphTableSources,
      objects: ObjectStore,
      retrier: Retrier,
      dir: Path
  ): GraphTableSources = {
    val fetched = TrieMap.empty[String, Vector[Path]]
    val download = ParquetRows.downloader(objects, retrier, dir)
    val fetch: LoadFile => Either[LoadError, Path] = f =>
      download(f).map { p =>
        fetched.updateWith(f.path)(ps => Some(ps.getOrElse(Vector.empty) :+ p)); p
      }
    def wrap[A](src: RecordSource[A]): RecordSource[A] = (file: LoadFile) =>
      try src.read(file)
      finally
        fetched
          .remove(file.path)
          .foreach(_.foreach { p =>
            try Files.deleteIfExists(p)
            catch { case NonFatal(_) => () }
          })
    val s = sources(fetch)
    GraphTableSources(
      wrap(s.metrics),
      wrap(s.components),
      wrap(s.communities),
      wrap(s.crossCommunityEdges),
      wrap(s.bridges),
      wrap(s.kcore),
      wrap(s.pathEvidence)
    )
  }

  private[runtime] def deleteTree(root: Path): Unit =
    if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
      val paths =
        try {
          val walk = Files.walk(root)
          try walk.iterator().asScala.toVector
          finally walk.close()
        } catch { case NonFatal(_) => Vector(root) }
      paths.sortBy(-_.getNameCount).foreach { p =>
        try Files.deleteIfExists(p)
        catch { case NonFatal(_) => () }
      }
    }
}
