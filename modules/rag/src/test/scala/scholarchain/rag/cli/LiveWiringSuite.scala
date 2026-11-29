package scholarchain.rag.cli

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.time.Duration

import scala.collection.mutable

import munit.FunSuite
import scholarchain.rag.RagFixtures.*
import scholarchain.rag.context.RetrievalFixture
import scholarchain.core.ids.IdEncoding
import scholarchain.rag.embed.{Descriptors, OfflineHashedEmbedder, ProviderError}
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.cli.{EmbeddingCommands, EmbeddingStores}
import scholarchain.storage.embedding.*
import scholarchain.storage.ports.{KeyValueTable, ObjectStore, VectorStore}
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore, FakeVectorStore}
import scholarchain.storage.vectors.IndexSchemas

/**
 * A fake of the live factory (repair-02 item 8): storage's in-memory fakes and a Titan-descriptor
 * embedder made of the offline vectors. Records every adapter it is asked for. Never AWS.
 */
final class FakeLiveFactory extends LiveFactory {
  val calls: mutable.ArrayBuffer[String] = mutable.ArrayBuffer.empty
  val objects = new FakeObjectStore
  val vectors = new FakeVectorStore
  val tables: mutable.Map[String, FakeKeyValueTable] = mutable.Map.empty
  IndexSchemas.all(Descriptors.Dimension).toOption.get.foreach(x => vectors.createIndex(x.spec))

  /** Titan's descriptor; deterministic unit vectors (test-only stand-in, never semantic). */
  val titanFake: Embedder = new Embedder {
    val descriptor: EmbeddingModelDescriptor = Descriptors.TitanV2
    def embed(texts: Vector[String], purpose: EmbedPurpose): Either[EmbedError, EmbedResult] =
      Right(
        EmbedResult(
          texts.map(t => OfflineHashedEmbedder.vector(t, Descriptors.Dimension).toOption.get),
          Some(texts.size.toLong),
          texts.map(t => EmbeddingChecks.codePoints(t).toLong).sum
        )
      )
  }

  def objectStore: ObjectStore = { calls += "s3"; objects }
  def vectorStore(bucket: String): VectorStore = { calls += s"s3vectors:$bucket"; vectors }
  def table(name: String): KeyValueTable = {
    calls += s"dynamodb:$name"
    tables.getOrElseUpdate(name, new FakeKeyValueTable(name))
  }
  def titan: Embedder = { calls += "titan"; titanFake }
  def voyage(apiKeyEnv: String, batchSize: Int): Embedder = {
    calls += s"voyage:$apiKeyEnv:$batchSize"; titanFake
  }

  /** The test-only SQS stub (R13-1, `ingest --queue sqs`). */
  val sqsStub = new StubSqsClient
  def sqs: software.amazon.awssdk.services.sqs.SqsClient = { calls += "sqs"; sqsStub }
}

object LiveWiringSuite {

  def configText(provider: String = "bedrock", extra: String = ""): String = {
    val version =
      if (provider == "voyage") Descriptors.voyageLite(32).version else Descriptors.TitanV2.version
    s"""scholarchain.rag.ingest {
       |  region = "us-east-2"
       |  store-root = "s3://example-store-bucket/scholarchain"
       |  vectors.bucket = "example-vector-bucket"
       |  dynamodb.registry-table = "example-artifact-registry"
       |  dynamodb.ledger-table = "example-run-ledger"
       |  indexes = [${IndexSchemas
        .all(1024)
        .toOption
        .get
        .map(x => "\"" + x.name + "\"")
        .mkString(", ")}]
       |  provider = "$provider"
       |  descriptor-version = "$version"
       |  voyage.api-key-env = "EXAMPLE_VOYAGE_KEY_VAR"
       |  voyage.batch-size = 32
       |  bounds.max-units-per-run = 500
       |  prices = [{ key = "embedding.input-tokens.per-million", value = "0.02", status = "ASSUMPTION", source = "placeholder" }]
       |  $extra
       |}""".stripMargin
  }

  def write(text: String): Path = {
    val d = Files.createTempDirectory("rag-live-config")
    val p = d.resolve("rag-ingest.conf")
    Files.write(p, text.getBytes(StandardCharsets.UTF_8))
    p
  }
}

/** Repair-02 items 8 and 7 (NIT-2, NIT-9): configuration, live wiring with fakes, temp deletion. */
class LiveWiringSuite extends FunSuite {

  import LiveWiringSuite.*

  private val Attempt = "run1:00000000-0000-4000-8000-0000000002a9"
  private val IngestRun = "run1:00000000-0000-4000-8000-0000000002b9"

  test("the example configuration parses: placeholders, prices labelled, Titan descriptor") {
    val text = new String(
      getClass.getClassLoader
        .getResourceAsStream("scholarchain/rag/rag-ingest.example.conf")
        .readAllBytes(),
      StandardCharsets.UTF_8
    )
    val cfg = RagIngestConfig.parse(text).toOption.get
    assertEquals(cfg.provider, EmbeddingProvider.Bedrock)
    assertEquals(cfg.descriptor, Descriptors.TitanV2)
    assertEquals(cfg.vectorBucket, "example-vector-bucket")
    assertEquals(cfg.registryTable, "scholarchain-example-artifact-registry")
    assertEquals(cfg.bounds.maxUnitsPerRun, 10000)
    assertEquals(cfg.prices.size, 5)
    assert(cfg.prices.values.forall(p => RagIngestConfig.PriceStatuses(p.status)))
    assertEquals(cfg.voyageApiKeyEnv, Some("SCHOLARCHAIN_VOYAGE_API_KEY"))
  }

  test("configuration refusals: secret-like key, descriptor, index names, offline, price status") {
    def errs(t: String) = RagIngestConfig.parse(t).left.toOption.get.mkString("\n")
    assert(errs(configText(extra = "voyage.api-key = \"x\"")).contains("secret-like"))
    assert(
      errs(configText().replace(Descriptors.TitanV2.version, "emb1;other")).contains(
        "DESCRIPTOR_MISMATCH"
      )
    )
    assert(
      errs(configText().replace("\"paper-abstract-v1\"", "\"paper-v9\"")).contains(
        "INDEX_NAMES_MISMATCH"
      )
    )
    assert(
      errs(configText().replace("provider = \"bedrock\"", "provider = \"offline-test\"")).contains(
        "OFFLINE_EMBEDDER_REFUSED"
      )
    )
    assert(errs(configText().replace("ASSUMPTION", "GUESS")).contains("VERIFIED or ASSUMPTION"))
    assert(errs(configText().replace("s3://example", "file://example")).contains("store-root"))
    assert(
      RagIngestConfig
        .load(Path.of("/nonexistent/rag.conf"))
        .left
        .toOption
        .get
        .head
        .startsWith("CONFIG_NOT_FOUND")
    )
  }

  test("wiring: stores and embedder built from the configuration through the factory") {
    val cfg = RagIngestConfig.parse(configText()).toOption.get
    val f = new FakeLiveFactory
    val s = LiveWiring.stores(cfg, f, () => "2026-11-23T00:00:00Z")
    assert(s.live)
    assertEquals(s.storeRoot, "s3://example-store-bucket/scholarchain")
    assertEquals(s.vectorStore, cfg.vectorStore)
    assertEquals(s.itemThresholdBytes, 307200L)
    assertEquals(
      f.calls.toVector,
      Vector(
        "s3",
        "s3vectors:example-vector-bucket",
        "dynamodb:example-artifact-registry",
        "dynamodb:example-run-ledger"
      )
    )
    assertEquals(LiveWiring.embedder(cfg, f).descriptor, Descriptors.TitanV2)
    val voyage = RagIngestConfig.parse(configText("voyage")).toOption.get
    LiveWiring.embedder(voyage, f)
    assertEquals(f.calls.last, "voyage:EXAMPLE_VOYAGE_KEY_VAR:32")
    assertEquals(voyage.descriptor, Descriptors.voyageLite(32))
  }

  test("ingest: runs storage's runner against the factory's stores; LIVE_WIRING_NOT_BUILT gone") {
    val path = write(configText())
    val cfg = RagIngestConfig.load(path).toOption.get
    val f = new FakeLiveFactory
    val planStores = EmbeddingStores(
      f.objects,
      f.vectors,
      f.table(cfg.registryTable),
      f.table(cfg.ledgerTable),
      Retrier.noWait(RetryPolicy.Default),
      Retrier.noWait(RetryPolicy.Default),
      Retrier.noWait(RetryPolicy.Default),
      cfg.storeRoot,
      cfg.vectorStore,
      cfg.itemInlineThresholdBytes,
      cfg.codeVersion,
      () => "2026-11-23T00:00:00Z",
      live = false
    )
    val plan = EmbeddingCommands
      .plan(
        PlanRequest(
          GraphRun,
          CorpusRun,
          IngestRun,
          cfg.storeRoot,
          cfg.vectorStore,
          Descriptors.TitanV2,
          "2026-11-23T00:00:00Z",
          cfg.codeVersion,
          cfg.bounds,
          Vector(ref("load-manifests"))
        ),
        RetrievalFixture.corpus().units,
        planStores
      )
      .toOption
      .get
    val uri = plan.manifestUri.get
    f.calls.clear()
    var made: Option[(String, String, Duration)] = None
    val out = mutable.ArrayBuffer.empty[String]
    val code = RagCorpusMain.run(
      Vector(
        "ingest",
        "--config",
        path.toString,
        "--manifest",
        uri,
        "--attempt-run",
        Attempt,
        "--provider",
        "bedrock",
        "--profile",
        "example-profile",
        "--confirm-run",
        GraphRun
      ),
      out += _,
      (r, p, t) => { made = Some((r, p, t)); f }
    )
    assertEquals(code, 0, out.mkString("\n"))
    assertEquals(made, Some(("us-east-2", "example-profile", Duration.ofSeconds(60))))
    assert(f.calls.contains("titan"))
    val j = ujson.read(out.last)
    assertEquals(j("succeeded").bool, true)
    assertEquals(j("counters")("vectorsWritten").num, 15.0)
    assertEquals(j("embeddingModel").str, Descriptors.TitanV2.version)
    assert(!out.exists(_.contains("LIVE_WIRING_NOT_BUILT")))
    // A second CLI refusal: the confirm-run must equal the manifest's graph run (storage check).
    val other = "run1:00000000-0000-4000-8000-0000000000f9"
    val out2 = mutable.ArrayBuffer.empty[String]
    val code2 = RagCorpusMain.run(
      Vector(
        "ingest",
        "--config",
        path.toString,
        "--manifest",
        uri,
        "--attempt-run",
        "run1:00000000-0000-4000-8000-0000000002c9",
        "--provider",
        "bedrock",
        "--profile",
        "example-profile",
        "--confirm-run",
        other
      ),
      out2 += _,
      (_, _, _) => f
    )
    assertEquals(code2, 2)
    assert(out2.head.contains("CONFIRM_RUN_MISMATCH"), out2.head)
  }

  test("ingest refuses a provider other than the configured one; build-corpus checks the root") {
    val path = write(configText())
    val out = mutable.ArrayBuffer.empty[String]
    val f = new FakeLiveFactory
    val args = Vector(
      "--config",
      path.toString,
      "--profile",
      "example-profile",
      "--confirm-run",
      GraphRun
    )
    val c1 = RagCorpusMain.run(
      Vector(
        "ingest",
        "--manifest",
        "s3://b/m",
        "--attempt-run",
        Attempt,
        "--provider",
        "voyage"
      ) ++
        args,
      out += _,
      (_, _, _) => f
    )
    assertEquals(c1, 2)
    assert(out.last.contains("PROVIDER_MISMATCH"), out.last)
    val bc = Vector(
      "build-corpus",
      "--graph-root",
      Root,
      "--graph-run",
      GraphRun,
      "--run-id",
      CorpusRun,
      "--ingest-run",
      IngestRun
    ) ++ args
    val c2 =
      RagCorpusMain.run(bc ++ Vector("--store-root", "s3://other/root"), out += _, (_, _, _) => f)
    assertEquals(c2, 2)
    assert(out.last.contains("STORE_ROOT_MISMATCH"), out.last)
    assert(f.calls.isEmpty) // refused before any adapter is built
    // With matching arguments, build-corpus reads the graph root through the factory's store:
    // the fake store holds no graph run, so it fails with the reader's code after wiring.
    val c3 = RagCorpusMain.run(
      bc ++ Vector("--store-root", "s3://example-store-bucket/scholarchain"),
      out += _,
      (_, _, _) => f
    )
    assertEquals(c3, 1)
    assert(out.last.startsWith("FAILED: NOT_FOUND"), out.last)
    assert(f.calls.contains("s3"))
  }

  test("N-MINOR-2: bounds.units-per-part configurable within storage's bound") {
    val dflt = RagIngestConfig.parse(configText()).toOption.get
    // Default 5,000 capped by this configuration's max-units-per-run (500).
    assertEquals(dflt.bounds.unitsPerPart, 500)
    assertEquals(
      RagIngestConfig
        .parse(configText().replace("max-units-per-run = 500", "max-units-per-run = 9000"))
        .toOption
        .get
        .bounds
        .unitsPerPart,
      PlanBounds().unitsPerPart
    )
    val set = RagIngestConfig.parse(configText(extra = "bounds.units-per-part = 250")).toOption.get
    assertEquals(set.bounds.unitsPerPart, 250)
    assertEquals(set.bounds.maxUnitsPerRun, 500)
    def errs(x: String) =
      RagIngestConfig.parse(configText(extra = x)).left.toOption.getOrElse(Vector()).mkString
    assert(errs("bounds.units-per-part = 0").contains("bounds.units-per-part 0 is outside"))
    assert(errs("bounds.units-per-part = 501").contains("exceeds bounds.max-units-per-run"))
    assert(errs("bounds.units-per-part = \"x\"").contains("not an integer"))
  }

  test("N-NIT-2: both embedders receive the configured API call timeout") {
    var titanArgs: Option[(String, String, Duration)] = None
    var voyageSeconds: Option[Int] = None
    val f = new AwsLiveFactory(
      "us-east-2",
      "example-profile",
      Duration.ofSeconds(17),
      (p, r, t) => {
        titanArgs = Some((p, r, t))
        _ => Left(ProviderError("NOT_CALLED", None, "test seam"))
      },
      s => {
        voyageSeconds = Some(s)
        (_, _) => Left(ProviderError("NOT_CALLED", None, "test seam"))
      }
    )
    assertEquals(f.titan.descriptor, Descriptors.TitanV2)
    assertEquals(titanArgs, Some(("example-profile", "us-east-2", Duration.ofSeconds(17))))
    f.voyage("EXAMPLE_VOYAGE_KEY_VAR", 8)
    assertEquals(voyageSeconds, Some(17))
    assertEquals(AwsLiveFactory.timeoutSeconds(Duration.ofMillis(10)), 1)
  }

  private def liveStores(cfg: RagIngestConfig, f: FakeLiveFactory): EmbeddingStores =
    LiveWiring.stores(cfg, f, () => "2026-11-23T00:00:00Z")

  test(
    "N-MINOR-5: build-corpus writes corpus-rejected.jsonl beside the manifest, before the plan"
  ) {
    val cfg = RagIngestConfig.parse(configText()).toOption.get
    val f = new FakeLiveFactory
    val r = RagCorpusMain
      .planTables(
        tables(),
        CorpusRun,
        IngestRun,
        cfg,
        liveStores(cfg, f),
        "example-profile",
        Some(GraphRun)
      )
      .toOption
      .get
    val manifest = r("manifestUri").str
    val uri = r("corpusRejected")("file").str
    assertEquals(
      uri,
      manifest.stripSuffix(EmbeddingLayout.HeaderFile) + CorpusRejectedFile.FileName
    )
    val stored = f.objects.get(S3Uri.parse(uri).toOption.get).toOption.flatten.get
    val lines = new String(stored.bytes, StandardCharsets.UTF_8).split("\n").toVector
    assertEquals(r("corpusRejected")("sha256").str, IdEncoding.sha256Hex(stored.bytes))
    assertEquals(stored.head.runId, Some(IngestRun))
    val js = lines.map(ujson.read(_))
    // The fixture's four dropped source records, with IDs, reason and provenance; counts stay.
    assertEquals(
      js.map(j => (j("reason").str, j("subjectId").str, j("windowLabel").str)).toSet,
      Set(
        (
          "COMMUNITY_BELOW_MIN_SIZE",
          if (IdEncoding.compareUtf8(A, B) < 0) A else B,
          "w1985-2015"
        ),
        ("COMMUNITY_BELOW_MIN_SIZE", F, "w2016-2020"),
        ("INSTITUTION_WITHOUT_FACTS", I2, "w1985-2026"),
        ("WORK_UNDATED", Wk4, "w1985-2026")
      )
    )
    assert(js.forall(j => j("stage").str == "corpus-build-excluded" && j("recordId").isNull))
    assert(js.forall(j => j("graphRunId").str == GraphRun && j("corpusRunId").str == CorpusRun))
    assertEquals(lines, lines.sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0))
    assertEquals(r("corpusRejected")("records").num, 4.0)
    assertEquals(r("corpusRejected")("byReason")("COMMUNITY_BELOW_MIN_SIZE").num, 2.0)
    assertEquals(r("buildExcluded").num, 4.0)
    assertEquals(r("titanTokenBoundRejected").num, 0.0)
    assertEquals(r("shard"), ujson.Null)
  }

  test("N-MINOR-5: other content at corpus-rejected.jsonl refuses before any manifest write") {
    val cfg = RagIngestConfig.parse(configText()).toOption.get
    val f = new FakeLiveFactory
    val uri = CorpusRejectedFile.uri(cfg.storeRoot, GraphRun, IngestRun).toOption.get
    val other = "other\n".getBytes(StandardCharsets.UTF_8)
    f.objects.putIfAbsent(
      S3Uri.parse(uri).toOption.get,
      other,
      IdEncoding.sha256Hex(other),
      IngestRun
    )
    val r = RagCorpusMain.planTables(
      tables(),
      CorpusRun,
      IngestRun,
      cfg,
      liveStores(cfg, f),
      "example-profile",
      Some(GraphRun)
    )
    assert(r.left.toOption.get.message.startsWith("FAILED: CORPUS_REJECTED_CONFLICT"), r.toString)
    val header = EmbeddingLayout.header(cfg.storeRoot, GraphRun, IngestRun).toOption.get
    assertEquals(f.objects.get(S3Uri.parse(header).toOption.get).toOption.flatten, None)
  }

  test("N-MINOR-2: a shard builds only its subjects; the shards together give the whole corpus") {
    val cfg = RagIngestConfig.parse(configText()).toOption.get
    val runs = Vector(
      "run1:00000000-0000-4000-8000-0000000003a9",
      "run1:00000000-0000-4000-8000-0000000003b9"
    )
    val f = new FakeLiveFactory
    val rs = runs.zipWithIndex.map { (run, i) =>
      RagCorpusMain
        .planTables(
          tables(),
          CorpusRun,
          run,
          cfg,
          liveStores(cfg, f),
          "example-profile",
          Some(GraphRun),
          Some(i -> 2)
        )
        .toOption
        .get
    }
    assertEquals(rs.map(_("shard").str), Vector("0/2", "1/2"))
    val whole = new scholarchain.rag.corpus.CorpusBuilder(tables(), CorpusRun).build()
    assertEquals(rs.map(_("plannedUnits").num.toInt).sum, whole.units.size)
    assert(rs.forall(_("plannedUnits").num > 0), rs.map(_("plannedUnits")).toString)
  }

  test("N-MINOR-5: Titan-guarded units are lines with the summary ID") {
    val units = RetrievalFixture.corpus().units
    val big = units.head.copy(summary = units.head.summary.copy(text = "€" * 2700))
    val (_, guarded) = RagCorpusMain.tokenGuard(Descriptors.TitanV2, big +: units.tail)
    val built = scholarchain.rag.corpus.CorpusBuild(units, Map(), Vector(), 0, 0)
    val ls = CorpusRejectedFile.lines(GraphRun, CorpusRun, built, guarded)
    assertEquals(ls.size, 1)
    val j = ujson.read(ls.head)
    assertEquals(j("stage").str, "titan-token-guard")
    assertEquals(j("reason").str, "TITAN_TOKEN_BOUND")
    assertEquals(j("recordId").str, big.summary.summaryId)
    assertEquals(j("subjectId").str, big.summary.subjectId)
    assert(!ls.head.contains("€€"), "the text is never copied")
  }

  test("NIT-9: the plan-time Titan guard rejects over-bound units only for Bedrock") {
    val units = RetrievalFixture.corpus().units
    val big = units.head.copy(summary = units.head.summary.copy(text = "€" * 2700))
    val (kept, rejected) = RagCorpusMain.tokenGuard(Descriptors.TitanV2, big +: units.tail)
    assertEquals(kept, units.tail)
    assertEquals(rejected.map(_.reason), Vector("TITAN_TOKEN_BOUND"))
    assertEquals(
      RagCorpusMain.tokenGuard(Descriptors.voyageLite(), big +: units.tail)._1.size,
      units.size
    )
  }

  test("NIT-2: the temporary directory is deleted without recursion; others are kept") {
    val d = Files.createTempDirectory("rag-tmp-suite")
    Files.write(d.resolve("part-1.parquet"), Array[Byte](1))
    Files.write(d.resolve("part-2.parquet"), Array[Byte](2))
    val r = TempDir.delete(d)
    assertEquals(r("filesDeleted").num, 2.0)
    assertEquals(r("directoryRemoved").bool, true)
    val d2 = Files.createTempDirectory("rag-tmp-suite")
    Files.createDirectory(d2.resolve("sub"))
    Files.write(d2.resolve("sub/keep.txt"), Array[Byte](3))
    Files.write(d2.resolve("x.parquet"), Array[Byte](4))
    val r2 = TempDir.delete(d2)
    assertEquals((r2("filesDeleted").num, r2("entriesKept").num), (1.0, 1.0))
    assertEquals(r2("directoryRemoved").bool, false)
    assert(Files.exists(d2.resolve("sub/keep.txt")))
  }
}
