package scholarchain.storage.fixtures

import java.nio.file.{Files, Path}

import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.storage.fixtures.LoaderFixtures.manifestKey
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.parquet.ParquetTestFiles
import scholarchain.storage.repo.*
import scholarchain.storage.runtime.LiveGraphRunStores
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore}
import scholarchain.storage.uri.S3Location

/**
 * One graph run on the storage fakes as the three loaders leave it (STORAGE.md section 4.5,
 * activation): real Parquet researcher-metrics files (parquet-mr, test only) under an `S3` and a
 * `DYNAMODB` load manifest, the Neptune manifest and CSV parts of [[StorageFixtures]], one run
 * marker that lists every file, and helpers that register each store's `RUN#` entry and the Neptune
 * occupant. The table prefix and graph root are those of `storage.example.conf`.
 */
final class ActivationFixture(dir: Path) {

  val Prefix = "scholarchain-example"
  val Cluster = "cluster-example"
  val stores: LiveGraphRunStores = LiveGraphRunStores(
    StoreInstance(LoadTarget.DynamoDb, Prefix),
    StoreInstance(LoadTarget.DynamoDb, s"$Prefix-entity-link-cache")
  )
  val neptune: StoreInstance = StoreInstance(LoadTarget.Neptune, Cluster)

  val objects = new FakeObjectStore
  val table: FakeKeyValueTable = fakeTable()
  val registry = new ArtifactRegistry(ops(table), () => "2026-11-28T09:00:00Z")

  private def metricsKey(w: String) =
    s"output/graph/graph/metrics/type=researcher-collaboration/window=$w/run=$GraphRunLabel/part-00000.parquet"

  private def parquet(name: String, rows: Vector[ResearcherMetricsV2]): Array[Byte] = {
    val p = dir.resolve(name)
    ParquetTestFiles.write(p, ParquetTestFiles.MetricsSchema, rows)
    val b = Files.readAllBytes(p); Files.delete(p); b
  }

  private val metricFiles: Vector[(String, Array[Byte], Long)] = Vector(
    (metricsKey("w2016-2020"), parquet("a.parquet", Vector(metrics("w2016-2020", 2016, 2020))), 1L),
    (
      metricsKey("w2021-2025"),
      parquet("b.parquet", Vector(metrics("w2021-2025", 2021, 2025, researcherB))),
      1L
    )
  )

  private def loadFiles(cs: Vector[(String, Array[Byte], Long)]): Vector[LoadFile] =
    cs.map((k, b, n) => LoadFile(s"s3a://$Bucket/$k", IdEncoding.sha256Hex(b), b.length.toLong, n))
      .sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)

  private def manifestOf(target: LoadTarget): LoadManifest =
    loadManifest(loadFiles(metricFiles)).copy(
      target = target,
      format = "parquet",
      schemaVersions = Map("ResearcherMetricsV2" -> 2)
    )

  val s3Line: String = Json.canonicalLine(manifestOf(LoadTarget.S3))
  val dynamoLine: String = Json.canonicalLine(manifestOf(LoadTarget.DynamoDb))
  val s3Key: String = manifestKey(LoadTarget.S3)
  val dynamoKey: String = manifestKey(LoadTarget.DynamoDb)
  val s3Uri = s"s3a://$Bucket/$s3Key"
  val dynamoUri = s"s3a://$Bucket/$dynamoKey"

  private def seed(key: String, bytes: Array[Byte]): Unit =
    objects.seed(S3Location(Bucket, key), bytes, Map.empty)

  seed(s3Key, utf8(s3Line))
  seed(dynamoKey, utf8(dynamoLine))
  seed(ManifestKey, utf8(manifestLine))
  seed(Part0Key, utf8(Part0))
  seed(Part1Key, utf8(Part1))
  metricFiles.foreach((k, b, _) => seed(k, b))

  private val entries: Vector[RunCompleteFile] =
    (Vector(s3Key -> utf8(s3Line), dynamoKey -> utf8(dynamoLine)).map((k, b) =>
      RunCompleteFile(rel(k), b.length.toLong, IdEncoding.sha256Hex(b), None)
    ) ++ markerEntries(manifestLine) ++ metricFiles.map((k, b, _) =>
      RunCompleteFile(rel(k), b.length.toLong, IdEncoding.sha256Hex(b), None)
    )).sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)
  seed(MarkerKey, utf8(marker(entries)))

  /**
   * Registers `RUN#` of `store` for the run (state `VERIFIED`) and, when `loaded`, sets `LOADED`.
   */
  def register(
      store: StoreInstance,
      uri: String,
      line: String,
      loaded: Boolean,
      policy: String = GraphPolicy,
      run: String = GraphRunId
  ): Unit = {
    registry.registerRun(store, RunRegistration(run, uri, sha(line), 2L, 2L, policy))
    if (loaded) registry.recordRunOutcome(store, run, RegistryRunState.Loaded, 1L)
  }

  def registerDynamo(loaded: Boolean = true): Unit =
    register(stores.activeStore, dynamoUri, dynamoLine, loaded)
  def registerTables(loaded: Boolean = true): Unit =
    register(stores.tablesStore, s3Uri, s3Line, loaded)

  /** The Neptune `RUN#` entry and occupant `OCCUPANT#GRAPH`: claimed by `LoadRunA`, then loaded. */
  def loadNeptune(loaded: Boolean = true, run: String = GraphRunId): Unit = {
    register(neptune, ManifestUri, manifestLine, loaded, run = run)
    registry.claim(neptune, OccupantSlot.Graph, run, LoadRunA)
    if (loaded) registry.markLoaded(neptune, OccupantSlot.Graph, LoadRunA)
  }

  /** Metric cache and entity links loaded (the runtime's two stores). */
  def standard(): ActivationFixture = { registerDynamo(); registerTables(); this }
}
