package scholarchain.storage.cli

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.collection.mutable

import munit.FunSuite
import scholarchain.core.ids.RunIdGenerator
import scholarchain.storage.config.StorageSettings
import scholarchain.storage.embedding.*
import scholarchain.storage.fixtures.EmbeddingFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.KeyValueTable
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.testkit.*
import scholarchain.storage.vectors.IndexSchemas

/**
 * `EmbeddingCommands` refusals and the two read-only `StorageLoadMain` subcommands (STORAGE.md
 * section 16.10; R-D8-2 MINOR-3). Everything runs on the fakes; a live wiring is never built.
 */
class EmbeddingCommandsSuite extends FunSuite {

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

  private final class World {
    val objects = new FakeObjectStore
    val vectors = new FakeVectorStore
    val tables = mutable.Map.empty[String, FakeKeyValueTable]
    def table(s: String): KeyValueTable = tables.getOrElseUpdate(s, fakeTable())
    IndexSchemas.all(EmbDim).toOption.get.foreach(s => vectors.createIndex(s.spec))
    def stores(live: Boolean) = EmbeddingStores(
      objects,
      vectors,
      table("artifact-registry"),
      table("run-ledger"),
      retrier,
      retrier,
      Retrier.noWait(RetryPolicy.Default),
      StoreRoot,
      VStore,
      300000L,
      "code-v1",
      () => Now,
      live
    )
    val out = mutable.ArrayBuffer.empty[String]
    val err = mutable.ArrayBuffer.empty[String]
    val wiring: CliWiring = (_: StorageSettings) =>
      Right(
        CliServices(
          objects,
          table,
          vectors,
          new FakeGraph(objects),
          new FakeGraph(objects),
          retrier,
          retrier,
          (_: Long) => (),
          () => 0L
        )
      )
    def run(args: String*): Int = StorageLoadMain.run(
      args.toVector,
      StorageLoadMain.Io(
        Map.empty,
        wiring,
        out += _,
        err += _,
        RunIdGenerator.seeded(7L),
        () => Now,
        "code-v1"
      )
    )
  }

  private val noWiring: CliWiring = _ => throw new AssertionError("no client may be built")

  test(
    "plan and ingest on non-live stores need no profile; the offline embedder is allowed there"
  ) {
    val w = new World
    val p = EmbeddingCommands.plan(request(), corpus, w.stores(live = false)).toOption.get
    assertEquals(p.code, None)
    val r = EmbeddingCommands.ingest(
      p.manifestUri.get,
      new FakeEmbedder(),
      w.stores(false),
      verify = false,
      Attempt1
    )
    assert(r.exists(_.succeeded), r.toString)
    // DynamoDB requests are counted through the stores' tables (R-P8 MINOR-4), never a fake zero.
    val co = r.toOption.get.report.get("costAndObjects")
    val counted = co("dynamodbRequests").num.toLong
    assert(counted > 0L, counted.toString)
    assertEquals(r.toOption.get.counter("dynamodbRequests"), counted)
    // repair-06: the counter is measured before the ledger finish, so the ledger header carries the
    // same value as the result; the finish requests are reported separately and priced with it.
    val ledgerCounters = w
      .stores(false)
      .ledger
      .header(Attempt1)
      .toOption
      .flatten
      .flatMap(_.get("counters")) match {
      case Some(scholarchain.storage.ports.AttrValue.M(m)) =>
        m.collect { case (k, scholarchain.storage.ports.AttrValue.N(n)) => k -> n.toLong }
      case _ => Map.empty
    }
    assertEquals(ledgerCounters, r.toOption.get.counters)
    assert(co("dynamodbFinishRequests").num > 0.0, co.toString)
    val v = EmbeddingCommands.ingest(
      p.manifestUri.get,
      new FakeEmbedder(),
      w.stores(false),
      verify = true,
      Attempt2
    )
    assertEquals(
      v.map(_.outcomes.map(_.status).distinct),
      Right(Vector(UnitStatus.SkippedUnchanged))
    )
  }

  test(
    "live stores: profile and --confirm-run (= graph run) required; offline-test refused; nothing written"
  ) {
    val w = new World
    val live = w.stores(live = true)
    def code(e: Either[CommandRefusal, ?]) =
      e.left.map(r => r.exitCode -> r.message.takeWhile(_ != ':'))
    assertEquals(code(EmbeddingCommands.plan(request(), corpus, live)), Left(2 -> "REFUSED"))
    assertEquals(
      code(EmbeddingCommands.plan(request(), corpus, live, Some("p"))),
      Left(2 -> "REFUSED")
    )
    val mismatch = EmbeddingCommands.plan(request(), corpus, live, Some("p"), Some(LoadRunA))
    assert(mismatch.left.exists(_.message.contains("CONFIRM_RUN_MISMATCH")), mismatch.toString)
    val offline = EmbeddingCommands.plan(request(), corpus, live, Some("p"), Some(GraphRunId))
    assert(offline.left.exists(_.message.contains("OFFLINE_EMBEDDER_REFUSED")), offline.toString)
    assertEquals(w.objects.locations, Vector())
    // Ingest: the manifest's graph run must equal --confirm-run.
    val uri =
      EmbeddingCommands.plan(request(), corpus, w.stores(false)).toOption.get.manifestUri.get
    val before = w.objects.locations
    val i1 = EmbeddingCommands.ingest(
      uri,
      new FakeEmbedder(),
      live,
      false,
      Attempt1,
      Some("p"),
      Some(LoadRunA)
    )
    assert(i1.left.exists(_.message.contains("CONFIRM_RUN_MISMATCH")), i1.toString)
    val i2 = EmbeddingCommands.ingest(
      uri,
      new FakeEmbedder(),
      live,
      false,
      Attempt1,
      Some("p"),
      Some(GraphRunId)
    )
    assert(i2.left.exists(_.message.contains("OFFLINE_EMBEDDER_REFUSED")), i2.toString)
    assertEquals(w.objects.locations, before)
  }

  test("the two new read-only subcommands refuse without --profile, before any client") {
    Vector(
      Vector(
        "embedding-status",
        "--config",
        configFile.toString,
        "--ingest-run",
        IngestRun1,
        "--graph-run",
        GraphRunId
      ),
      Vector("verify-embedding-manifest", "--config", configFile.toString, "--manifest", "s3://b/k")
    ).foreach { args =>
      val err = mutable.ArrayBuffer.empty[String]
      val io = StorageLoadMain.Io(
        Map.empty,
        noWiring,
        _ => (),
        err += _,
        RunIdGenerator.seeded(7L),
        () => Now,
        "c"
      )
      assertEquals(StorageLoadMain.run(args, io), 2, args.head)
      assert(err.last.contains("requires --profile"), err.last)
    }
    assert(StorageLoadMain.Subcommands.contains("embedding-status"))
    assert(!StorageLoadMain.Writing.exists(_.startsWith("embedding")))
  }

  test("verify-embedding-manifest and embedding-status on the fakes") {
    val w = new World
    val uri =
      EmbeddingCommands.plan(request(), corpus, w.stores(false)).toOption.get.manifestUri.get
    EmbeddingCommands.ingest(uri, new FakeEmbedder(), w.stores(false), false, Attempt1)
    assertEquals(
      w.run(
        "verify-embedding-manifest",
        "--config",
        configFile.toString,
        "--profile",
        "p",
        "--manifest",
        uri
      ),
      0
    )
    assert(w.out.contains("hashes: OK"), w.out.toString)
    assert(w.out.exists(_.startsWith("units=7 parts=1")), w.out.toString)
    w.out.clear()
    assertEquals(
      w.run(
        "embedding-status",
        "--config",
        configFile.toString,
        "--profile",
        "p",
        "--ingest-run",
        IngestRun1,
        "--graph-run",
        GraphRunId
      ),
      0
    )
    assertEquals(w.out.head, s"ingest RUN#$GraphRunId: VERIFIED attempts=1")
    assert(w.out(1).startsWith(s"attempt $Attempt1: SUCCEEDED"), w.out(1))
    assert(
      w.out.exists(
        _.startsWith(
          s"binding researcher-profile-v1: $GraphRunId ${descriptor.version} ingestRuns=1"
        )
      ),
      w.out.toString
    )
    assertEquals(
      w.run(
        "embedding-status",
        "--config",
        configFile.toString,
        "--profile",
        "p",
        "--ingest-run",
        "x",
        "--graph-run",
        GraphRunId
      ),
      2
    )
  }
}
