package scholarchain.storage.cli

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.collection.mutable

import munit.FunSuite
import scholarchain.core.ids.RunIdGenerator
import scholarchain.core.model.LoadTarget
import scholarchain.storage.config.StorageSettings
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.{KeyValueTable, ObjectStore}
import scholarchain.storage.repo.*
import scholarchain.storage.testkit.{FakeGraph, FakeKeyValueTable, FakeVectorStore}

/**
 * `StorageLoadMain` (STORAGE.md section 1): every AWS-writing subcommand refuses without
 * `--profile` and `--confirm-run` before any client is built (the wiring fails the test if called);
 * a load refuses when the manifest's graph run is not `--confirm-run`; `load-vectors` refuses in
 * Phase 7; `verify`, `status` and `abandon-load` run on the fakes. Never run against AWS.
 */
class StorageLoadMainSuite extends FunSuite {

  private val Cluster = "cluster-example"

  private val configFile: Path = {
    val in =
      getClass.getClassLoader.getResourceAsStream("scholarchain/storage/storage.example.conf")
    val text = try new String(in.readAllBytes(), StandardCharsets.UTF_8)
    finally in.close()
    val p = Files.createTempFile("storage-cli-", ".conf")
    Files.writeString(p, text)
    p.toFile.deleteOnExit()
    p
  }

  private final class Harness(objects: ObjectStore = graphStore()) {
    val out = mutable.ArrayBuffer.empty[String]
    val err = mutable.ArrayBuffer.empty[String]
    var built = 0
    val tables = mutable.Map.empty[String, FakeKeyValueTable]
    val fakeWiring: CliWiring = (_: StorageSettings) => {
      built += 1
      Right(
        CliServices(
          objects,
          (suffix: String) => tables.getOrElseUpdate(suffix, fakeTable()): KeyValueTable,
          new FakeVectorStore,
          new FakeGraph(objects),
          new FakeGraph(objects),
          retrier,
          retrier,
          (_: Long) => (),
          () => 0L
        )
      )
    }
    def io(wiring: CliWiring = fakeWiring) = StorageLoadMain.Io(
      Map.empty,
      wiring,
      out += _,
      err += _,
      RunIdGenerator.seeded(7L),
      () => "2026-11-23T10:00:00Z",
      "code-v1"
    )
    def run(args: String*): Int = StorageLoadMain.run(args.toVector, io())
    def registry =
      new ArtifactRegistry(ops(tables.getOrElseUpdate("artifact-registry", fakeTable())), () => "t")
  }

  private val noWiring: CliWiring = _ => throw new AssertionError("no client may be built")

  test("every AWS-writing subcommand refuses without --profile, and without --confirm-run") {
    StorageLoadMain.Writing.toVector.sorted.foreach { cmd =>
      val h = new Harness
      val io = h.io(noWiring)
      val base = Vector(cmd, "--config", configFile.toString, "--manifest", ManifestUri)
      assertEquals(StorageLoadMain.run(base :+ "--confirm-run" :+ GraphRunId, io), 2, cmd)
      assert(h.err.last.contains("requires --profile"), h.err.last)
      assertEquals(StorageLoadMain.run(base :+ "--profile" :+ "p", io), 2, cmd)
      assert(h.err.last.contains("requires --confirm-run"), h.err.last)
      assertEquals(StorageLoadMain.run(base, io), 2, cmd)
      assert(
        h.err.last.contains("writes to AWS and requires --profile and --confirm-run"),
        h.err.last
      )
    }
  }

  test("read-only subcommands require --profile; a malformed --confirm-run is refused") {
    val h = new Harness
    assertEquals(
      StorageLoadMain.run(
        Vector("verify", "--config", configFile.toString, "--manifest", ManifestUri),
        h.io(noWiring)
      ),
      2
    )
    assert(h.err.last.contains("reads AWS and requires --profile"))
    assertEquals(
      StorageLoadMain
        .run(Vector("load-dynamodb", "--profile", "p", "--confirm-run", "graph-1"), h.io(noWiring)),
      2
    )
    assert(h.err.last.contains("is not a run1: graph run ID"))
  }

  test("usage errors: unknown subcommand, repeated option, missing value") {
    val h = new Harness
    assertEquals(h.run("create-index"), 2)
    assertEquals(h.run("verify", "--profile", "p", "--profile", "q"), 2)
    assertEquals(h.run("verify", "--profile"), 2)
    assertEquals(h.built, 0)
  }

  test(
    "load-vectors refuses in Phase 7 (no EmbeddingSource); an invalid dimension is refused first"
  ) {
    val h = new Harness
    def lv(dim: String) = StorageLoadMain.run(
      Vector(
        "load-vectors",
        "--config",
        configFile.toString,
        "--profile",
        "p",
        "--confirm-run",
        GraphRunId,
        "--manifest",
        ManifestUri,
        "--dimension",
        dim
      ),
      h.io(noWiring)
    )
    assertEquals(lv("1024"), 2)
    assert(h.err.last.contains("Phase 8"), h.err.last)
    assertEquals(lv("0"), 2)
    assert(h.err.last.contains("outside 1..4096"))
  }

  test(
    "a load whose manifest is another graph run than --confirm-run is refused before any write"
  ) {
    val h = new Harness
    val code = h.run(
      "load-neptune",
      "--config",
      configFile.toString,
      "--profile",
      "p",
      "--confirm-run",
      OtherGraphRunId,
      "--manifest",
      ManifestUri,
      "--neptune-cluster-id",
      Cluster
    )
    assertEquals(code, 2)
    assert(h.err.last.contains("CONFIRM_RUN_MISMATCH"), h.err.last)
    assertEquals(h.tables.values.map(_.snapshot.size).sum, 0)
  }

  test("S7-5: load-entity-links refuses without --profile or --confirm-run, before any client") {
    val h = new Harness
    val base =
      Vector("load-entity-links", "--config", configFile.toString, "--manifest", ManifestUri)
    assertEquals(StorageLoadMain.run(base :+ "--confirm-run" :+ GraphRunId, h.io(noWiring)), 2)
    assert(
      h.err.last.contains("load-entity-links writes to AWS and requires --profile"),
      h.err.last
    )
    assertEquals(StorageLoadMain.run(base :+ "--profile" :+ "p", h.io(noWiring)), 2)
    assert(h.err.last.contains("requires --confirm-run"), h.err.last)
    assert(StorageLoadMain.Writing.contains("load-entity-links"))
  }

  test("S7-5: load-entity-links refuses a non-S3 manifest and another graph run; writes nothing") {
    import scholarchain.storage.fixtures.EntityLinkFixtures
    val h = new Harness
    def args(manifest: String, run: String) = Vector(
      "load-entity-links",
      "--config",
      configFile.toString,
      "--profile",
      "p",
      "--confirm-run",
      run,
      "--manifest",
      manifest
    )
    assertEquals(StorageLoadMain.run(args(ManifestUri, GraphRunId), h.io()), 1)
    assert(h.err.last.contains("TARGET_MISMATCH"), h.err.last)
    val s3 = new Harness(
      EntityLinkFixtures.s3Store(
        Map(
          EntityLinkFixtures.ResearcherKey -> 2L,
          EntityLinkFixtures.MentionKey -> 3L,
          EntityLinkFixtures.EdgeKey -> 3L
        )
      )
    )
    assertEquals(
      StorageLoadMain.run(args(EntityLinkFixtures.S3ManifestUri, OtherGraphRunId), s3.io()),
      2
    )
    assert(s3.err.last.contains("CONFIRM_RUN_MISMATCH"), s3.err.last)
    assertEquals(s3.tables.values.map(_.snapshot.size).sum, 0)
    // On the fakes the stand-in files are not Parquet: the reader stops the load with a report.
    assertEquals(
      StorageLoadMain.run(args(EntityLinkFixtures.S3ManifestUri, GraphRunId), s3.io()),
      1
    )
    assert(s3.err.last.contains("PARQUET_UNREADABLE"), s3.err.last)
    assert(s3.out.exists(_.startsWith("report: ")), s3.out.toString)
    assertEquals(s3.tables.get("entity-link-cache").map(_.snapshot.size), Some(0))
  }

  test("verify on the fakes: the e301-shaped manifest passes (exit 0) and prints the counters") {
    val h = new Harness
    assertEquals(
      h.run("verify", "--config", configFile.toString, "--profile", "p", "--manifest", ManifestUri),
      0,
      h.err.mkString
    )
    assertEquals(
      h.out.last,
      """{"bytesVerified":117,"filesChecked":2,"filesVerified":2}""".replace(
        "117",
        (utf8(Part0).length + utf8(Part1).length).toString
      )
    )
  }

  test("status and abandon-load on the fakes: only the named holder moves to FAILED") {
    val h = new Harness
    val store = StoreInstance(LoadTarget.Neptune, Cluster)
    h.registry.claim(store, OccupantSlot.Graph, GraphRunId, LoadRunA)
    assertEquals(
      h.run(
        "status",
        "--config",
        configFile.toString,
        "--profile",
        "p",
        "--store",
        "neptune",
        "--neptune-cluster-id",
        Cluster
      ),
      0
    )
    assertEquals(
      h.out.toVector,
      Vector(s"OCCUPANT#GRAPH: $GraphRunId LOADING $LoadRunA v1", "ACTIVE: none")
    )
    val base = Vector(
      "abandon-load",
      "--config",
      configFile.toString,
      "--profile",
      "p",
      "--store",
      "neptune",
      "--neptune-cluster-id",
      Cluster,
      "--confirm-run",
      GraphRunId
    )
    assertEquals(StorageLoadMain.run(base ++ Vector("--load-run", LoadRunB), h.io()), 2)
    assert(h.err.last.contains("NOT_HOLDER"), h.err.last)
    assertEquals(StorageLoadMain.run(base ++ Vector("--load-run", LoadRunA), h.io()), 0)
    assertEquals(
      h.registry.occupant(store, OccupantSlot.Graph).toOption.flatten.map(_.state),
      Some(OccupantState.Failed)
    )
  }

  test("NIT-7 (S8-1): status --store dynamodb --graph-run shows the entity-link RUN# state") {
    val h = new Harness
    val links = StoreInstance(LoadTarget.DynamoDb, "scholarchain-example-entity-link-cache")
    val args = Vector("status", "--config", configFile.toString, "--profile", "p")
    val dyn = args ++ Vector("--store", "dynamodb", "--graph-run", GraphRunId)
    assertEquals(StorageLoadMain.run(dyn, h.io()), 0)
    assertEquals(h.out.last, s"ENTITY_LINKS RUN#$GraphRunId: absent")
    h.registry.registerRun(links, RunRegistration(GraphRunId, ManifestUri, "a" * 64, 3L, 7L, "p1"))
    h.registry.appendLoadRun(links, GraphRunId, LoadRunA)
    assertEquals(StorageLoadMain.run(dyn, h.io()), 0)
    assertEquals(h.out.last, s"ENTITY_LINKS RUN#$GraphRunId: VERIFIED loads=1 v2")
    val bad = args ++ Vector("--store", "dynamodb", "--graph-run", "nope")
    assertEquals(StorageLoadMain.run(bad, h.io()), 2)
  }

  test("abandon-load refuses DYNAMODB (no occupant) and an s3-vectors call without a valid index") {
    val h = new Harness
    val base = Vector(
      "abandon-load",
      "--config",
      configFile.toString,
      "--profile",
      "p",
      "--confirm-run",
      GraphRunId,
      "--load-run",
      LoadRunA
    )
    assertEquals(StorageLoadMain.run(base ++ Vector("--store", "dynamodb"), h.io(noWiring)), 2)
    assertEquals(
      StorageLoadMain.run(base ++ Vector("--store", "s3-vectors", "--index", "X"), h.io(noWiring)),
      2
    )
    assertEquals(StorageLoadMain.run(base ++ Vector("--store", "neptune"), h.io(noWiring)), 2)
  }

  test(
    "n4: the load-dynamodb temporary directory is deleted after use, also when the body throws"
  ) {
    val parent = Files.createTempDirectory("scholarchain-test-")
    try {
      var seen: Option[Path] = None
      val out = StorageLoadMain.withTempDirectory("scholarchain-load-", Some(parent)) { dir =>
        seen = Some(dir)
        Files.createDirectories(dir.resolve("a/b"))
        Files.write(dir.resolve("a/b/part-00000.parquet"), Array[Byte](1, 2, 3))
        Files.write(dir.resolve("top.parquet"), Array[Byte](4))
        assert(Files.isDirectory(dir))
        42
      }
      assertEquals(out, 42)
      assert(seen.isDefined && !Files.exists(seen.get), seen.toString)
      intercept[IllegalStateException] {
        StorageLoadMain.withTempDirectory("scholarchain-load-", Some(parent)) { dir =>
          seen = Some(dir)
          Files.write(dir.resolve("x.parquet"), Array[Byte](5))
          throw new IllegalStateException("download failed")
        }
      }
      assert(!Files.exists(seen.get), seen.toString)
      val left = Files.list(parent)
      try assertEquals(left.count(), 0L)
      finally left.close()
    } finally StorageLoadMain.deleteTree(parent)
  }

  private def activateArgs(extra: String*): Vector[String] =
    Vector("activate", "--config", configFile.toString, "--profile", "p") ++ extra

  test("St14-2: activate refuses without --profile, --confirm-run or --graph-run; no client") {
    val h = new Harness
    def run(args: Vector[String]) = StorageLoadMain.run(args, h.io(noWiring))
    val noProfile =
      Vector("activate", "--config", configFile.toString, "--graph-run", GraphRunId)
    assertEquals(run(noProfile :+ "--confirm-run" :+ GraphRunId), 2)
    assert(h.err.last.contains("activate writes to AWS and requires --profile"), h.err.last)
    assertEquals(run(activateArgs("--graph-run", GraphRunId)), 2)
    assert(h.err.last.contains("requires --confirm-run"), h.err.last)
    assertEquals(run(activateArgs("--confirm-run", GraphRunId)), 2)
    assert(h.err.last.contains("activate requires --graph-run"), h.err.last)
    val noConfig =
      Vector("activate", "--profile", "p", "--graph-run", GraphRunId, "--confirm-run", GraphRunId)
    assertEquals(run(noConfig), 2)
    assert(h.err.last.contains("activate requires --config"), h.err.last)
    assertEquals(run(activateArgs("--graph-run", "nope", "--confirm-run", GraphRunId)), 2)
    assert(h.err.last.contains("--graph-run 'nope' is not a run1"), h.err.last)
    assertEquals(
      run(
        activateArgs(
          "--graph-run",
          GraphRunId,
          "--confirm-run",
          GraphRunId,
          "--replace-active",
          GraphRunId
        )
      ),
      2
    )
    assert(h.err.last.contains("--replace-active names the run being activated"), h.err.last)
    assert(StorageLoadMain.Writing.contains("activate"))
    assert(StorageLoadMain.Usage.contains("activate: --config"))
  }

  test(
    "St14-2: activate refuses a --confirm-run that differs from --graph-run, before any client"
  ) {
    val h = new Harness
    val code = StorageLoadMain.run(
      activateArgs("--graph-run", GraphRunId, "--confirm-run", OtherGraphRunId),
      h.io(noWiring)
    )
    assertEquals(code, 2)
    assert(h.err.last.contains("CONFIRM_RUN_MISMATCH"), h.err.last)
  }

  test("St14-2: activate refuses an invalid configuration before any client") {
    val bad = Files.createTempFile("storage-cli-bad-", ".conf")
    try {
      Files.writeString(bad, "scholarchain { store { } }")
      val h = new Harness
      val args = Vector("activate", "--config", bad.toString, "--profile", "p") ++
        Vector("--graph-run", GraphRunId, "--confirm-run", GraphRunId)
      assertEquals(StorageLoadMain.run(args, h.io(noWiring)), 2)
      assert(h.err.last.contains("invalid configuration"), h.err.last)
    } finally Files.deleteIfExists(bad)
  }

  test(
    "St14-2: activate on the fakes: refused (no write) until loaded, then ACTIVE, then unchanged"
  ) {
    val dir = Files.createTempDirectory("storage-cli-activate-")
    try {
      val f = new scholarchain.storage.fixtures.ActivationFixture(dir)
      val h = new Harness(f.objects)
      h.tables.update("artifact-registry", f.table)
      val args = activateArgs("--graph-run", GraphRunId, "--confirm-run", GraphRunId)
      assertEquals(StorageLoadMain.run(args, h.io()), 2)
      assert(h.err.last.contains("UNKNOWN_RUN"), h.err.last)
      f.registerDynamo()
      val before = f.table.snapshot
      assertEquals(StorageLoadMain.run(args, h.io()), 2)
      assert(h.err.last.contains("PARTIALLY_LOADED"), h.err.last)
      assertEquals(f.table.snapshot, before)
      f.registerTables()
      assertEquals(StorageLoadMain.run(args, h.io()), 0, h.err.mkString("\n"))
      assertEquals(h.out(0), s"ACTIVE DYNAMODB#scholarchain-example: $GraphRunId (activated)")
      assert(h.out(1).startsWith(s"verified: manifest ${f.s3Uri} sha256 "), h.out(1))
      assertEquals(f.registry.active(f.stores.activeStore), Right(Some(GraphRunId)))
      h.out.clear()
      val after = f.table.snapshot
      assertEquals(StorageLoadMain.run(args, h.io()), 0)
      assertEquals(h.out(0), s"ACTIVE DYNAMODB#scholarchain-example: $GraphRunId (unchanged)")
      assertEquals(f.table.snapshot, after)
      // Neptune named but not loaded: PARTIALLY_LOADED, nothing written.
      val withNeptune = args ++ Vector("--neptune-cluster-id", f.Cluster)
      assertEquals(StorageLoadMain.run(withNeptune, h.io()), 2)
      assert(h.err.last.contains("PARTIALLY_LOADED"), h.err.last)
      assertEquals(f.table.snapshot, after)
    } finally StorageLoadMain.deleteTree(dir)
  }

  test(
    "St14-2: activate refuses to switch from another ACTIVE run unless --replace-active names it"
  ) {
    val dir = Files.createTempDirectory("storage-cli-activate-")
    try {
      val f = new scholarchain.storage.fixtures.ActivationFixture(dir).standard()
      f.registry.registerRun(
        f.stores.activeStore,
        RunRegistration(OtherGraphRunId, f.dynamoUri, "b" * 64, 1L, 1L, GraphPolicy)
      )
      f.registry.recordRunOutcome(
        f.stores.activeStore,
        OtherGraphRunId,
        RegistryRunState.Loaded,
        1L
      )
      assert(f.registry.activate(f.stores.activeStore, OtherGraphRunId).isRight)
      val h = new Harness(f.objects)
      h.tables.update("artifact-registry", f.table)
      val args = activateArgs("--graph-run", GraphRunId, "--confirm-run", GraphRunId)
      val before = f.table.snapshot
      assertEquals(StorageLoadMain.run(args, h.io()), 2)
      assert(h.err.last.contains("OTHER_RUN_ACTIVE"), h.err.last)
      assertEquals(f.table.snapshot, before)
      assertEquals(
        StorageLoadMain.run(args ++ Vector("--replace-active", OtherGraphRunId), h.io()),
        0,
        h.err.mkString("\n")
      )
      assertEquals(
        h.out(0),
        s"ACTIVE DYNAMODB#scholarchain-example: $GraphRunId (replaced $OtherGraphRunId)"
      )
      assertEquals(f.registry.active(f.stores.activeStore), Right(Some(GraphRunId)))
    } finally StorageLoadMain.deleteTree(dir)
  }
}
