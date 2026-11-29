package scholarchain.storage.runtime

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.storage.fixtures.LoaderFixtures.manifestKey
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.parquet.ParquetTestFiles
import scholarchain.storage.ports.{AttrValue, ItemKey}
import scholarchain.storage.repo.*
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore}
import scholarchain.storage.uri.S3Location

/**
 * `LiveGraphRun.open` (STORAGE.md section 17.11, work order St13-1 item 3) over the storage fakes
 * and real Parquet files written with parquet-mr (test only): the active run from the registry, the
 * registered `S3` manifest, the verifier, windows derived from the manifest, the production
 * `ParquetGraphTables` reader with downloads in a temporary directory, and every fail-closed path.
 */
class LiveGraphRunSuite extends FunSuite {

  private val Now = "2026-11-28T08:00:00Z"
  private val Prefix = "scholarchain-example"
  private val stores = LiveGraphRunStores(
    StoreInstance(LoadTarget.DynamoDb, Prefix),
    StoreInstance(LoadTarget.DynamoDb, s"$Prefix-entity-link-cache")
  )
  private val m1 = metrics("w2016-2020", 2016, 2020)
  private val m2 = metrics("w2021-2025", 2021, 2025, researcherB)

  private def metricsKey(w: String) =
    s"output/graph/graph/metrics/type=researcher-collaboration/window=$w/run=$GraphRunLabel/part-00000.parquet"
  private val NodesKey =
    s"output/graph/graph/nodes/type=researcher/window=all/run=$GraphRunLabel/part-00000.parquet"

  private final class Env(dir: Path) {
    val objects = new FakeObjectStore
    val table = new FakeKeyValueTable(s"$Prefix-artifact-registry")
    val registry = new ArtifactRegistry(ops(table), () => Now)

    private def parquet(name: String, rows: Vector[ResearcherMetricsV2]): Array[Byte] = {
      val p = dir.resolve(name)
      ParquetTestFiles.write(p, ParquetTestFiles.MetricsSchema, rows)
      val b = Files.readAllBytes(p); Files.delete(p); b
    }
    val contents: Vector[(String, Array[Byte], Long)] = Vector(
      (metricsKey("w2016-2020"), parquet("a.parquet", Vector(m1)), 1L),
      (metricsKey("w2021-2025"), parquet("b.parquet", Vector(m2)), 1L),
      (NodesKey, utf8("not read by the runtime"), 0L)
    )
    val files: Vector[LoadFile] = contents
      .map((k, b, n) => LoadFile(s"s3a://$Bucket/$k", IdEncoding.sha256Hex(b), b.length.toLong, n))
      .sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)
    val manifest: LoadManifest = loadManifest(files).copy(
      target = LoadTarget.S3,
      format = "parquet",
      schemaVersions = Map("ResearcherMetricsV2" -> 2)
    )
    val line: String = Json.canonicalLine(manifest)
    val key: String = manifestKey(LoadTarget.S3)
    val manifestUri = s"s3a://$Bucket/$key"
    objects.seed(S3Location(Bucket, key), utf8(line), Map.empty)
    contents.foreach((k, b, _) => objects.seed(S3Location(Bucket, k), b, Map.empty))
    private val entries =
      (RunCompleteFile(rel(key), utf8(line).length.toLong, sha(line), None) +: contents.map {
        (k, b, _) => RunCompleteFile(rel(k), b.length.toLong, IdEncoding.sha256Hex(b), None)
      }).sortWith((a, b) => IdEncoding.compareUtf8(a.path, b.path) < 0)
    objects.seed(S3Location(Bucket, MarkerKey), utf8(marker(entries)), Map.empty)

    def register(store: StoreInstance, uri: String, sha256: String, loaded: Boolean): Unit = {
      registry.registerRun(
        store,
        RunRegistration(GraphRunId, uri, sha256, files.size.toLong, 2L, GraphPolicy)
      )
      if (loaded) registry.recordRunOutcome(store, GraphRunId, RegistryRunState.Loaded, 1L)
    }
    def standard(): Env = {
      register(stores.activeStore, s"s3a://$Bucket/dynamodb-manifest.json", sha("d"), true)
      register(stores.tablesStore, manifestUri, sha(line), true)
      assert(registry.activate(stores.activeStore, GraphRunId).isRight)
      this
    }
    def open(consistentWith: Vector[StoreInstance] = Vector.empty) =
      LiveGraphRun.open(
        registry,
        objects,
        retrier,
        GraphRoot,
        stores,
        RuntimeRunId,
        downloadParent = dir,
        consistentWith = consistentWith
      )
  }

  private val tmp = FunFixture[Path](
    _ => Files.createTempDirectory("live-graph-run-"),
    d => LiveGraphRun.deleteTree(d)
  )

  private def listed(d: Path): Vector[Path] =
    scala.util.Using.resource(Files.walk(d))(_.iterator.asScala.toVector).filterNot(_ == d)

  tmp.test("opens the ACTIVE run: verified S3 manifest, derived windows, real Parquet rows") { d =>
    val e = new Env(d).standard()
    val run = e.open().fold(err => fail(s"${err.code} ${err.message}"), identity)
    assertEquals(run.graphRunId, GraphRunId)
    assertEquals(run.policyVersion, GraphPolicy)
    assertEquals(run.manifest, e.manifest)
    assertEquals(run.manifestRead.uri, e.manifestUri)
    assertEquals(run.manifestRead.sha256, sha(e.line))
    assertEquals(run.windowLabels, Vector("w2016-2020", "w2021-2025"))
    assertEquals(run.windows.map(w => (w.startYear, w.endYear)), Vector(2016 -> 2020, 2021 -> 2025))
    assert(run.verification.ok)
    assertEquals(run.verification.counters("filesVerified"), 3L)
    assert(run.downloadDir.startsWith(d))
    val rows = run.tables.metrics("w2016-2020").fold(err => fail(err.code), identity)
    assertEquals(rows.map(_.record), Vector(m1))
    assertEquals(rows.map(_.file.path), Vector(s"s3a://$Bucket/${metricsKey("w2016-2020")}"))
    assertEquals(
      listed(run.downloadDir),
      Vector(),
      "each download is deleted after its rows are read"
    )
    assertEquals(run.tables.metrics("w2021-2025").map(_.map(_.record)), Right(Vector(m2)))
    run.close()
    assert(!Files.exists(run.downloadDir))
  }

  tmp.test("no ACTIVE run, or another store's ACTIVE differs: fail closed") { d =>
    val e = new Env(d)
    assertEquals(e.open().left.map(_.code), Left("NO_ACTIVE_RUN"))
    e.standard()
    val neptune = StoreInstance(LoadTarget.Neptune, "cluster-EXAMPLE")
    assertEquals(e.open(Vector(neptune)).left.map(_.code), Left("NO_ACTIVE_RUN"))
    e.table.put(
      Map(
        ItemKey.Pk -> AttrValue.S(neptune.pk),
        ItemKey.Sk -> AttrValue.S("ACTIVE"),
        "graphRunId" -> AttrValue.S(OtherGraphRunId),
        "version" -> AttrValue.N(BigDecimal(1))
      ),
      None
    )
    assertEquals(e.open(Vector(neptune)).left.map(_.code), Left("ACTIVE_RUN_MISMATCH"))
    assertEquals(listed(d), Vector(), "nothing is downloaded or created on a refusal")
  }

  tmp.test("the S3 manifest must be registered, LOADED and unchanged") { d =>
    val e = new Env(d)
    e.register(stores.activeStore, s"s3a://$Bucket/x.json", sha("d"), true)
    e.registry.activate(stores.activeStore, GraphRunId)
    assertEquals(e.open().left.map(_.code), Left("TABLES_NOT_REGISTERED"))
    e.register(stores.tablesStore, e.manifestUri, sha(e.line), loaded = false)
    assertEquals(e.open().left.map(_.code), Left("RUN_NOT_LOADED"))
    e.registry.recordRunOutcome(stores.tablesStore, GraphRunId, RegistryRunState.Loaded, 1L)
    assert(e.open().isRight)
    // The manifest object changed after registration.
    e.objects.seed(S3Location(Bucket, e.key), utf8(e.line + " "), Map.empty)
    assertEquals(e.open().left.map(_.code), Left("MANIFEST_SHA_MISMATCH"))
  }

  tmp.test("a hand-edited registration is refused (content hash)") { d =>
    val e = new Env(d).standard()
    val k = ItemKey(stores.tablesStore.pk, s"RUN#$GraphRunId")
    val item = e.table.get(k, consistent = true).toOption.flatten.get
    e.table.put(item + ("manifestUri" -> AttrValue.S(s"s3a://$Bucket/elsewhere.json")), None)
    assertEquals(e.open().left.map(_.code), Left("CONTENT_HASH_MISMATCH"))
  }

  tmp.test("a file that differs from the manifest fails verification before any download") { d =>
    val e = new Env(d).standard()
    e.objects.seed(S3Location(Bucket, metricsKey("w2016-2020")), utf8("tampered"), Map.empty)
    val r = e.open()
    assertEquals(r.left.map(_.code), Left("MANIFEST_VERIFICATION_FAILED"))
    assert(r.left.toOption.get.message.contains("SIZE_MISMATCH"), r.toString)
  }

  test("windows come only from researcher-metrics files with valid labels") {
    val m = loadManifest(
      Vector(
        LoadFile(s"s3a://$Bucket/${metricsKey("w2021-2025")}", sha("a"), 1, 1),
        LoadFile(s"s3a://$Bucket/${metricsKey("w2000-2015")}", sha("b"), 1, 1),
        LoadFile(s"s3a://$Bucket/$NodesKey", sha("c"), 1, 1),
        LoadFile(
          s"s3a://$Bucket/output/graph/graph/metrics/type=components/window=w1990-1999/run=$GraphRunLabel/p.parquet",
          sha("d"),
          1,
          1
        )
      )
    ).copy(target = LoadTarget.S3)
    assertEquals(
      LiveGraphRun.windowsOf(m, GraphRoot).map(_.map(_.label)),
      Right(Vector("w2000-2015", "w2021-2025"))
    )
    assertEquals(LiveGraphRun.windowsOf(m.copy(files = Vector()), GraphRoot), Right(Vector()))
  }

  test("LiveGraphRunStores.of: ACTIVE of the metric cache prefix, RUN# of the entity-link table") {
    val s = scholarchain.storage.config.StorageSettingsLoader
      .load(
        Map.empty,
        scholarchain.core.config.ConfigSource.Resource("scholarchain/storage/storage.example.conf")
      )
      .toOption
      .get
    assertEquals(LiveGraphRunStores.of(s), stores)
  }
}
