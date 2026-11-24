package scholarchain.rag.live

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import java.time.Duration

import munit.FunSuite
import scholarchain.rag.cli.{AwsLiveFactory, LiveWiring, RagIngestConfig}
import scholarchain.rag.context.{SemanticContextRetriever, SemanticQuery}
import scholarchain.rag.embed.{BedrockTitanEmbedder, Descriptors, ProviderErrors, VoyageEmbedder}
import scholarchain.storage.embedding.*

/**
 * Live suites (RAG.md sections 8 and 12; repair-02 item 9). Every test carries
 * `munit.Tag("RequiresAws")`, which `sbt check` excludes; **not run in Phase 8** (H8-5). Each one
 * reads its target only from the environment variables named below, is skipped (`assume`) when they
 * are unset, bounds every loop, and never prints a secret (the Voyage key is read by the embedder
 * from the variable whose **name** is given; this code never reads its value).
 *
 *   - `SCHOLARCHAIN_LIVE_AWS_PROFILE`, `SCHOLARCHAIN_LIVE_AWS_REGION`: the approved profile and
 *     Region (Titan and retrieval).
 *   - `SCHOLARCHAIN_LIVE_RAG_CONFIG`: path of the private `rag-ingest` configuration (retrieval).
 *   - `SCHOLARCHAIN_LIVE_GRAPH_RUN`: the graph run the indexes are bound to (retrieval).
 *   - `SCHOLARCHAIN_LIVE_SMOKE_FILE`: JSON lines `{"name", "text", "index", "expected",
 *     "windowLabel"?}` (at most [[LiveEnv.MaxSmokeQueries]]), the named smoke queries (retrieval).
 *   - `SCHOLARCHAIN_LIVE_RESULTS_DIR`: where the retrieval results file is written (optional).
 *   - `SCHOLARCHAIN_LIVE_VOYAGE_KEY_ENV`: the **name** of the variable holding the Voyage key.
 */
object LiveEnv {
  val RequiresAws: munit.Tag = new munit.Tag("RequiresAws")
  val MaxSmokeQueries: Int = 20
  val LatencySamplesPerIndex: Int = 20

  def get(name: String): Option[String] = sys.env.get(name).filter(_.trim.nonEmpty)

  /** The nearest-rank percentile of `xs` (non-empty), `p` in (0, 100]. */
  def percentile(xs: Vector[Long], p: Double): Long = {
    val s = xs.sorted
    s(math.max(0, math.ceil(p / 100.0 * s.size).toInt - 1))
  }
}

/** Titan V2: one short text; dimension 1,024, norm about 1, token count reported. */
class TitanLiveIT extends FunSuite {
  import LiveEnv.*

  test("one short text: 1,024 values, unit norm, token count".tag(RequiresAws)) {
    val profile = get("SCHOLARCHAIN_LIVE_AWS_PROFILE")
    val region = get("SCHOLARCHAIN_LIVE_AWS_REGION")
    assume(profile.isDefined && region.isDefined, "live profile and Region not set")
    val e = new BedrockTitanEmbedder(
      BedrockTitanEmbedder.live(profile.get, region.get, Duration.ofSeconds(60))
    )
    val r = e.embed(Vector("Graph mining at scale"), EmbedPurpose.Query)
    assert(r.isRight, r.left.toOption.map(x => s"${x.safeCode} ${x.errorClass.wire}").toString)
    val v = r.toOption.get
    assertEquals(v.vectors.size, 1)
    assertEquals(v.vectors.head.size, Descriptors.Dimension)
    assertEqualsDouble(ProviderErrors.norm(v.vectors.head), 1.0, EmbeddingChecks.NormTolerance)
    assert(v.inputTokens.exists(_ > 0L), "inputTextTokenCount missing")
    println(s"TitanLiveIT inputTokens=${v.inputTokens.get} inputChars=${v.inputChars}")
  }
}

/** Voyage `voyage-4-lite`: one text, only when the key variable is named and set. */
class VoyageLiveIT extends FunSuite {
  import LiveEnv.*

  test("one text: 1,024 values, unit norm after client-side normalisation".tag(RequiresAws)) {
    val keyEnv = get("SCHOLARCHAIN_LIVE_VOYAGE_KEY_ENV")
    assume(keyEnv.exists(n => get(n).isDefined), "Voyage key variable not named or not set")
    val e = new VoyageEmbedder(VoyageEmbedder.live(), keyEnv.get, n => sys.env.get(n))
    val r = e.embed(Vector("Graph mining at scale"), EmbedPurpose.Document)
    assert(r.isRight, r.left.toOption.map(x => s"${x.safeCode} ${x.errorClass.wire}").toString)
    val v = r.toOption.get
    assertEquals(v.vectors.head.size, Descriptors.Dimension)
    assertEqualsDouble(ProviderErrors.norm(v.vectors.head), 1.0, EmbeddingChecks.NormTolerance)
    println(s"VoyageLiveIT inputTokens=${v.inputTokens.getOrElse(-1L)}")
  }
}

/**
 * Retrieval against an ingested index: the named smoke queries, latency samples (p50/p95 of
 * query-embedding and search millis over at most 20 queries per index), and the S3 pointer fetch
 * with hash check (every served item went through storage's `fetchText`; no `TEXT_HASH_MISMATCH`).
 * Results are written to a file and printed as counts; latency is never asserted.
 */
class RetrievalLiveIT extends FunSuite {
  import LiveEnv.*

  test("named smoke queries, latency samples, verified pointer fetch".tag(RequiresAws)) {
    val profile = get("SCHOLARCHAIN_LIVE_AWS_PROFILE")
    val conf = get("SCHOLARCHAIN_LIVE_RAG_CONFIG")
    val graphRun = get("SCHOLARCHAIN_LIVE_GRAPH_RUN")
    val smokeFile = get("SCHOLARCHAIN_LIVE_SMOKE_FILE")
    assume(
      profile.isDefined && conf.isDefined && graphRun.isDefined && smokeFile.isDefined,
      "live retrieval variables not set"
    )
    val cfg = RagIngestConfig.load(Paths.get(conf.get)).toOption.get
    val f = AwsLiveFactory.maker(
      cfg.region,
      profile.get,
      Duration.ofSeconds(cfg.apiCallTimeoutSeconds.toLong)
    )
    val stores = LiveWiring.stores(cfg, f, () => java.time.Instant.now().toString)
    val embedder = LiveWiring.embedder(cfg, f)
    val bindings =
      cfg.indexes.map(i => RetrievalBinding(i, embedder.descriptor.version, graphRun.get))
    val retrieval = new SemanticRetrieval(
      stores.vectors,
      stores.objects,
      stores.retrier,
      embedder.descriptor.dimension,
      bindings
    )
    assertEquals(retrieval.checkBindings(cfg.vectorStore, stores.bindings), Right(()))
    val retriever = new SemanticContextRetriever(embedder, retrieval)
    val smokes = Files
      .readAllLines(Paths.get(smokeFile.get), StandardCharsets.UTF_8)
      .toArray(Array.empty[String])
      .toVector
      .filter(_.trim.nonEmpty)
      .take(MaxSmokeQueries)
      .map(ujson.read(_))
    val results = smokes.map { s =>
      val filters = SearchFilters(windowLabel = s.obj.get("windowLabel").map(_.str))
      val (r, t) = retriever.retrieveMeasured(
        SemanticQuery(Some(s("text").str), Vector(s("index").str), filters, topK = 5)
      )
      // Review R-P8-2 N-NIT-7: a failed retrieval reports its code, not a bare `None.get`.
      val ctx = r.fold(
        e => fail(s"smoke query ${s("name").str} failed: ${e.code} ${e.detail.take(200)}"),
        identity
      )
      assert(!ctx.dropped.contains("TEXT_HASH_MISMATCH"), ctx.dropped.toString)
      assert(ctx.items.forall(_.textHash.nonEmpty))
      val rank = ctx.items.indexWhere(_.vectorKey == s("expected").str)
      ujson.Obj(
        "query" -> s("name").str,
        "index" -> s("index").str,
        "expectedRank" -> (if (rank < 0) ujson.Null else ujson.Num(rank + 1.0)),
        "dropped" -> ujson.Obj.from(ctx.dropped.toVector.map((k, v) => k -> ujson.Num(v))),
        "embedMillis" -> t.embedMillis.toDouble,
        "searchMillis" -> t.searchMillis.toDouble
      )
    }
    val latency = cfg.indexes.map { ix =>
      val texts = smokes.map(_("text").str).take(LatencySamplesPerIndex)
      val ts = texts.map(tx =>
        retriever.retrieveMeasured(SemanticQuery(Some(tx), Vector(ix), topK = 5))._2
      )
      val ok = ts.filter(_.ok)
      ix -> (if (ok.isEmpty) ujson.Obj("samples" -> 0)
             else
               ujson.Obj(
                 "samples" -> ok.size,
                 "embedP50" -> percentile(ok.map(_.embedMillis), 50).toDouble,
                 "embedP95" -> percentile(ok.map(_.embedMillis), 95).toDouble,
                 "searchP50" -> percentile(ok.map(_.searchMillis), 50).toDouble,
                 "searchP95" -> percentile(ok.map(_.searchMillis), 95).toDouble
               ))
    }
    val out = ujson.Obj(
      "embeddingModel" -> embedder.descriptor.version,
      "graphRunId" -> graphRun.get,
      "smoke" -> ujson.Arr.from(results),
      "latencyMillis" -> ujson.Obj.from(latency),
      "note" -> "measurements only; never asserted as performance"
    )
    get("SCHOLARCHAIN_LIVE_RESULTS_DIR").foreach { d =>
      Files.write(
        Paths.get(d).resolve("retrieval-live-results.json"),
        ujson.write(out, indent = 2).getBytes(StandardCharsets.UTF_8)
      )
    }
    println(s"RetrievalLiveIT smoke=${results.size} indexes=${latency.size}")
  }
}
