package scholarchain.rag.cli

import java.nio.charset.StandardCharsets
import java.nio.file.Files

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.rag.corpus.GraphReader
import scholarchain.rag.local.{LocalFileObjectStore, LocalMount}
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.uri.S3Location

/** RAG.md section 9, R-D8-2 MINOR-3: argument refusals (no AWS client is ever built). */
class CorpusCliSuite extends FunSuite {

  private val G = "run1:00000000-0000-4000-8000-0000000000e9"
  private val C = "run1:00000000-0000-4000-8000-0000000000c9"

  /**
   * Review R-P8-2 N-NIT-4: every refusal here happens before any adapter is built, so the factory
   * throws if it is ever asked for one (never the default AWS factory).
   */
  private val throwingFactory: LiveFactoryMaker =
    (_, _, _) => throw new AssertionError("a refusal test asked for a live factory")

  private def run(args: String*): (Int, Vector[String]) = {
    val out = Vector.newBuilder[String]
    val code = RagCorpusMain.run(args.toVector, out += _, throwingFactory)
    (code, out.result())
  }

  test("ingest refuses a --manifest outside the configured store root (STORE_ROOT_MISMATCH)") {
    val path = LiveWiringSuite.write(LiveWiringSuite.configText())
    def ingest(m: String) = run(
      "ingest",
      "--config",
      path.toString,
      "--manifest",
      m,
      "--attempt-run",
      C,
      "--provider",
      "bedrock",
      "--profile",
      "p",
      "--confirm-run",
      G
    )
    for (
      m <- Vector(
        "s3://other-bucket/scholarchain/semantic-context/manifest.json",
        "s3://example-store-bucket/scholarchain-other/semantic-context/manifest.json",
        "s3://example-store-bucket/manifest.json"
      )
    ) {
      val (code, out) = ingest(m)
      assertEquals(code, 2, m)
      assert(out.head.contains("STORE_ROOT_MISMATCH"), out.head)
    }
    val root = "s3://example-store-bucket/scholarchain"
    assert(RagCorpusMain.underStoreRoot(s"$root/semantic-context/x/manifest.json", root))
    assert(RagCorpusMain.underStoreRoot(s"s3a://example-store-bucket/scholarchain/m.json", root))
    assert(RagCorpusMain.underStoreRoot("s3://bkt/any/key.json", "s3://bkt"))
    assert(!RagCorpusMain.underStoreRoot("s3://bkt2/any/key.json", "s3://bkt"))
    assert(!RagCorpusMain.underStoreRoot("not a uri", root))
  }

  test("--shard: i/n parsed and bounded; malformed values are refusals") {
    assertEquals(RagCorpusMain.shardArg(Map()), Right(None))
    assertEquals(RagCorpusMain.shardArg(Map("--shard" -> "0/2")), Right(Some(0 -> 2)))
    assertEquals(RagCorpusMain.shardArg(Map("--shard" -> "1023/1024")), Right(Some(1023 -> 1024)))
    Vector("2/2", "-1/2", "0/0", "0/1025", "a/b", "1", "0/2/3").foreach(v =>
      assert(RagCorpusMain.shardArg(Map("--shard" -> v)).isLeft, v)
    )
    val (code, out) = run(
      "dry-run",
      "--graph-root",
      "file:///nonexistent",
      "--graph-run",
      G,
      "--run-id",
      C,
      "--shard",
      "3/2"
    )
    assertEquals(code, 2)
    assert(out.head.contains("--shard must be i/n"), out.head)
  }

  test("ingest refuses offline-test, a missing profile and a missing confirm-run") {
    val (c1, o1) = run(
      "ingest",
      "--manifest",
      "s3://b/m.json",
      "--provider",
      "offline-test",
      "--profile",
      "p",
      "--confirm-run",
      G
    )
    assertEquals(c1, 2)
    assert(o1.head.contains("OFFLINE_EMBEDDER_REFUSED"), o1.head)
    val (c2, o2) =
      run("ingest", "--manifest", "s3://b/m.json", "--provider", "bedrock", "--confirm-run", G)
    assertEquals(c2, 2)
    assert(o2.head.contains("requires --profile"))
    val (c3, o3) = run(
      "ingest",
      "--manifest",
      "s3://b/m.json",
      "--verify",
      "--provider",
      "voyage",
      "--profile",
      "p"
    )
    assertEquals(c3, 2)
    assert(o3.head.contains("--confirm-run"))
    val (c4, o4) = run(
      "ingest",
      "--manifest",
      "s3://b/m.json",
      "--provider",
      "bedrock",
      "--profile",
      "p",
      "--confirm-run",
      G
    )
    assertEquals(c4, 2)
    assert(o4.head.contains("--attempt-run is required"), o4.head)
    val (c5, o5) = run(
      "ingest",
      "--manifest",
      "s3://b/m.json",
      "--provider",
      "bedrock",
      "--profile",
      "p",
      "--confirm-run",
      G,
      "--attempt-run",
      C
    )
    assertEquals(c5, 2)
    assert(o5.head.contains("--config <file> is required"), o5.head)
    assert(!(o1 ++ o2 ++ o3 ++ o4 ++ o5).exists(_.contains("LIVE_WIRING_NOT_BUILT")))
  }

  test("build-corpus: S3 store root needs --profile and --confirm-run equal to the graph run") {
    val base = Vector(
      "build-corpus",
      "--graph-root",
      "s3a://b/output/graph",
      "--graph-run",
      G,
      "--run-id",
      C,
      "--ingest-run",
      C,
      "--store-root",
      "s3://store/root"
    )
    assert(run(base*)._2.head.contains("requires --profile"))
    assert(run((base ++ Vector("--profile", "p"))*)._2.head.contains("--confirm-run"))
    assert(
      run((base ++ Vector("--profile", "p", "--confirm-run", C))*)._2.head
        .contains("CONFIRM_RUN_MISMATCH")
    )
    val (code, out) = run((base ++ Vector("--profile", "p", "--confirm-run", G))*)
    assertEquals(code, 2)
    assert(out.head.contains("--config <file> is required"), out.head)
  }

  test("dry-run reads only file:// roots; argument errors are refusals") {
    assert(
      run("dry-run", "--graph-root", "s3://b/x", "--graph-run", G, "--run-id", C)._2.head
        .contains("file://")
    )
    assert(
      run(
        "dry-run",
        "--graph-root",
        "file:///nonexistent",
        "--graph-run",
        "bad",
        "--run-id",
        C
      )._2.head.contains("run1:")
    )
    assertEquals(run("nope")._1, 2)
    assertEquals(run("dry-run", "--graph-run")._1, 2)
    assertEquals(
      RagCorpusMain.parse(Vector("ingest", "--verify", "--manifest", "m")),
      Right("ingest" -> Map("--verify" -> "true", "--manifest" -> "m"))
    )
  }

  test("dry-run on a root without a run manifest fails without touching anything else") {
    val dir = Files.createTempDirectory("rag-cli-suite")
    val (code, out) =
      run("dry-run", "--graph-root", dir.toUri.toString, "--graph-run", G, "--run-id", C)
    assertEquals(code, 1)
    assert(out.head.contains("RUN_MANIFEST_NOT_FOUND"), out.head)
  }
}

/** The read-only local object store of the dry run. */
class LocalFileObjectStoreSuite extends FunSuite {

  test(
    "maps s3 locations under a mount; read-only; no escape; listing; marker and manifest checks"
  ) {
    val dir = Files.createTempDirectory("rag-local-store")
    Files.createDirectories(dir.resolve("graph/x"))
    Files.write(dir.resolve("graph/x/a.txt"), "hello".getBytes(StandardCharsets.UTF_8))
    val s = new LocalFileObjectStore(Vector(LocalMount("bkt", "output/graph/", dir)))
    val loc = S3Location("bkt", "output/graph/graph/x/a.txt")
    assertEquals(
      s.get(loc).toOption.flatten.map(o => new String(o.bytes, StandardCharsets.UTF_8)),
      Some("hello")
    )
    assertEquals(
      s.digest(loc).toOption.flatten.map(_.sha256),
      Some(IdEncoding.sha256Hex("hello".getBytes("UTF-8")))
    )
    assertEquals(s.get(S3Location("bkt", "output/graph/graph/x/none")).toOption.flatten, None)
    assertEquals(s.get(S3Location("other", "output/graph/graph/x/a.txt")).toOption.flatten, None)
    assertEquals(
      s.putIfAbsent(loc, Array[Byte](1), "0" * 64, G).left.map(_.code),
      Left("READ_ONLY_STORE")
    )
    assert(s.get(S3Location("bkt", "output/graph/../../etc/passwd")).isLeft)
    assertEquals(
      s.listKeys("bkt", "output/graph/graph/", 10).toOption.get.keys,
      Vector("output/graph/graph/x/a.txt")
    )
    // A graph root without a run completion marker is refused before any table is read.
    val r =
      GraphReader.read(s, Retrier.noWait(RetryPolicy.Default), "s3a://bkt/output/graph", G, dir)
    assertEquals(r.left.toOption.map(_.code), Some("NOT_FOUND"))
  }

  private val G = "run1:00000000-0000-4000-8000-0000000000e9"

  test("table classification of manifest paths and window parameters of the run manifest") {
    assertEquals(
      GraphReader.classify(
        "s3a://b/output/graph/graph/edges/type=authored/window=all/run=run-x/part-0.parquet"
      ),
      Some(("edges", "authored", "all"))
    )
    assertEquals(
      GraphReader.classify("s3a://b/output/graph/graph/run=run-x/run-manifest.json"),
      None
    )
    val rm =
      """{"parameters":{"windows.computed":"w1985-2015,w2016-2020,w1985-2026","windows.headline":"w1985-2026"}}"""
    assertEquals(
      GraphReader.windowsOf(rm).map((ws, h) => (ws.map(_.label), h.label)),
      Right((Vector("w1985-2015", "w2016-2020", "w1985-2026"), "w1985-2026"))
    )
    assertEquals(GraphReader.windowsOf("{}").left.map(_.code), Left("RUN_MANIFEST_MALFORMED"))
  }
}
