package scholarchain.rag.context

import java.nio.file.{Files, Path, Paths}

import munit.FunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.{SemanticSummary, SummarySubjectType}
import scholarchain.rag.RagFixtures.*
import scholarchain.rag.cli.{LocalPipeline, LocalRun}
import scholarchain.rag.corpus.{ChunkPolicy, CorpusBuild, CorpusBuilder}
import scholarchain.rag.embed.OfflineHashedEmbedder
import scholarchain.storage.embedding.*
import scholarchain.storage.uri.S3Uri
import scholarchain.storage.vectors.{IndexSchemas, MetadataValue}

object RetrievalFixture {
  val Ingest = "run1:00000000-0000-4000-8000-0000000001a9"
  val Attempt = "run1:00000000-0000-4000-8000-0000000001b9"

  def corpus(policy: ChunkPolicy = ChunkPolicy()): CorpusBuild =
    new CorpusBuilder(tables(), CorpusRun, policy).build()

  def run(policy: ChunkPolicy = ChunkPolicy()): LocalRun =
    LocalPipeline
      .run(
        corpus(policy).units,
        Vector(ref("load-manifests")),
        GraphRun,
        CorpusRun,
        Ingest,
        Attempt,
        64
      )
      .toOption
      .get
}

/**
 * RAG.md section 8: retrieval smoke tests with the offline embedder (d = 64) and storage's
 * in-memory fakes, over the fixture graph. Expected neighbours are named literally; the lexical
 * offline embedder decides the order, so the orders were observed once and pinned (not semantic).
 */
class RetrievalSmokeSuite extends FunSuite {

  private lazy val lp = RetrievalFixture.run()
  private def ids(ctx: SemanticContext) = ctx.items.map(i => (i.subjectId, i.windowLabel))
  private def q(text: String, index: String, f: SearchFilters = SearchFilters(), topK: Int = 5) =
    lp.retriever.retrieve(SemanticQuery(Some(text), Vector(index), f, topK, 50000)).toOption.get
  private lazy val units = RetrievalFixture.corpus().units
  private def summaryOf(subject: String, window: String): SemanticSummary =
    units
      .find(u => u.summary.subjectId == subject && u.summary.windowLabel == window)
      .map(_.summary)
      .get

  test("ingest of the fixture corpus succeeds: 15 vectors; the plan summary keeps no units") {
    assert(lp.result.succeeded, lp.result.detail)
    assertEquals(lp.result.counter("vectorsWritten"), 15L)
    assertEquals(lp.plan.plannedUnits, 15)
    assertEquals(lp.plan.rejected, Vector())
    assertEquals(lp.outcomeCount, 15)
    assertEquals(lp.result.outcomes, Vector()) // per-unit outcomes are not retained (MAJOR-2)
  }

  test("MINOR-4: per-query embedding and search latency are recorded and exposed") {
    var t = 0L
    val clock = () => { t += 1000000L; t } // every reading advances 1 ms
    val local = RetrievalFixture.run()
    val r = new SemanticContextRetriever(local.embedder, local.retrieval, clockNanos = clock)
    val (ctx, timing) = r.retrieveMeasured(
      SemanticQuery(
        Some("Alice"),
        Vector(IndexSchemas.ResearcherProfile, IndexSchemas.PaperAbstract)
      )
    )
    assert(ctx.isRight)
    // clock readings: t0, embed start/end, search1 start/end, search2 start/end, end
    assertEquals(timing.embedMillis, 1L)
    assertEquals(timing.searchMillis, 2L)
    assertEquals(timing.totalMillis, 7L)
    assertEquals((timing.searches, timing.queryCalls, timing.ok), (2, 2, true))
    val failed =
      r.retrieveMeasured(SemanticQuery(Some("x"), Vector(IndexSchemas.ResearcherProfile), topK = 0))
    assertEquals(failed._2.code, Some("TOPK_OUT_OF_RANGE"))
    assertEquals(failed._2.searches, 0)
    assertEquals(r.timings.size, 2)
    assertEquals(r.timings.map(_.ok), Vector(true, false))
    assertEquals(local.retrieval.totals.searches, 2L)
  }

  test("(a) self-retrieval: A's w2016-2020 profile text returns it at rank 1, distance <= 1e-6") {
    val s = summaryOf(A, "w2016-2020")
    val ctx = q(s.text, IndexSchemas.ResearcherProfile)
    assertEquals(ctx.items.head.vectorKey, s.summaryId)
    assert(ctx.items.head.distance <= 1e-6, ctx.items.head.distance.toString)
  }

  test("(b) a topic's name returns the topic summary at rank 1 (non-self)") {
    val ctx = q("Network Science", IndexSchemas.TopicInstitutionSummary)
    assertEquals(ids(ctx).head, (T1, "w1985-2026"))
  }

  test("(c) the five member names return the community at rank 1") {
    val names = Vector(A, B, C, D, E).map(Names).mkString(" ")
    val ctx = q(names, IndexSchemas.CollaborationCommunity)
    assertEquals(ids(ctx).head, (Comm2, "w2016-2020"))
  }

  test("(d) the institution's name returns its summary at rank 1 (non-self)") {
    val ctx = q("Northfield University", IndexSchemas.TopicInstitutionSummary)
    assertEquals(ids(ctx).head, (I1, "w1985-2026"))
  }

  test(
    "(e) A's w1985-2015 text with windowLabel w2016-2020: only that window, A's profile included"
  ) {
    val s = summaryOf(A, "w1985-2015")
    val ctx = q(
      s.text,
      IndexSchemas.ResearcherProfile,
      SearchFilters(windowLabel = Some("w2016-2020")),
      topK = 6
    )
    // RAG.md section 8 (e) expects A's w2016-2020 profile at rank 1. The lexical offline embedder
    // does not meet that (observed in R8-1: rank 1 F, rank 2 C, both of which name A as a
    // coauthor), so only the filter and membership are asserted here; the rank is a live-suite
    // check with a semantic model.
    assertEquals(ctx.items.map(_.windowLabel).distinct, Vector("w2016-2020"))
    assert(ids(ctx).contains((A, "w2016-2020")))
    assert(!ids(ctx).contains((A, "w1985-2015")))
  }

  test("(g) a paper's title returns its paper summary at rank 1") {
    val ctx = q("Graph mining at scale", IndexSchemas.PaperAbstract)
    assertEquals(ids(ctx).head, (Wk1, "w1985-2026"))
  }

  test("(h) window filter returns only that window; (i) subjectId returns only A's profiles") {
    val h = q(
      "Alice Archer",
      IndexSchemas.ResearcherProfile,
      SearchFilters(windowLabel = Some("w2016-2020")),
      topK = 20
    )
    assertEquals(h.items.map(_.windowLabel).distinct, Vector("w2016-2020"))
    assertEquals(h.items.size, 6)
    val i = lp.retriever
      .retrieve(
        SemanticQuery(
          None,
          Vector(IndexSchemas.ResearcherProfile),
          SearchFilters(subjectId = Some(A)),
          20
        )
      )
      .toOption
      .get
    assertEquals(i.items.map(_.subjectId).distinct, Vector(A))
    assertEquals(
      i.items.map(_.windowLabel).sorted,
      Vector("w1985-2015", "w1985-2026", "w2016-2020")
    )
    assertEquals(i.queryTextHash, None)
  }

  test("result bounds: topK and charBudget (BUDGET counted); invalid queries refused") {
    val k = q("Alice", IndexSchemas.ResearcherProfile, topK = 2)
    assertEquals(k.items.size, 2)
    val first = k.items.head.excerpt.length
    val budget = lp.retriever
      .retrieve(
        SemanticQuery(
          Some("Alice"),
          Vector(IndexSchemas.ResearcherProfile),
          SearchFilters(),
          3,
          first
        )
      )
      .toOption
      .get
    assertEquals(budget.items.size, 1)
    assertEquals(budget.dropped, Map("BUDGET" -> 2))
    def code(sq: SemanticQuery) = lp.retriever.retrieve(sq).left.toOption.map(_.code)
    assertEquals(
      code(SemanticQuery(None, Vector(IndexSchemas.ResearcherProfile))),
      Some("QUERY_EMPTY")
    )
    assertEquals(
      code(SemanticQuery(Some("x"), Vector(IndexSchemas.ResearcherProfile), topK = 101)),
      Some("TOPK_OUT_OF_RANGE")
    )
    assertEquals(
      code(
        SemanticQuery(
          Some("x"),
          Vector(IndexSchemas.CollaborationCommunity),
          SearchFilters(topicIds = Vector(T1))
        )
      ),
      Some("FILTER_NOT_SUPPORTED")
    )
  }

  test("(j) a query with another descriptor is refused: MODEL_MISMATCH") {
    val other = new SemanticContextRetriever(new OfflineHashedEmbedder(32), lp.retrieval)
    assertEquals(
      other
        .retrieve(SemanticQuery(Some("Alice"), Vector(IndexSchemas.ResearcherProfile)))
        .left
        .toOption
        .map(_.code),
      Some("MODEL_MISMATCH")
    )
  }

  test("(k) a tampered document is dropped as TEXT_HASH_MISMATCH, never served") {
    val local = RetrievalFixture.run()
    val s = local.retriever
      .retrieve(SemanticQuery(Some("Graph mining at scale"), Vector(IndexSchemas.PaperAbstract)))
      .toOption
      .get
      .items
      .head
    val loc = S3Uri.parse(s.textS3Uri).toOption.get
    val original = new String(local.objects.get(loc).toOption.flatten.get.bytes, "UTF-8")
    val tampered = original.replace("Graph mining at scale", "Graph mining at scale!")
    local.objects.seed(loc, tampered.getBytes("UTF-8"), Map())
    val ctx = local.retriever
      .retrieve(
        SemanticQuery(
          Some("Graph mining at scale"),
          Vector(IndexSchemas.PaperAbstract),
          SearchFilters(),
          5
        )
      )
      .toOption
      .get
    if (original != tampered) {
      assertEquals(ctx.dropped.get("TEXT_HASH_MISMATCH"), Some(1))
      assert(!ctx.items.exists(_.vectorKey == s.vectorKey))
    } else fail("fixture text not found")
  }

  test("(l) chunks: evidence from the verified parent; a tampered parent drops the chunk") {
    val local = RetrievalFixture.run(ChunkPolicy(120, 30))
    val chunkUnit = RetrievalFixture.corpus(ChunkPolicy(120, 30)).units.find(_.chunks.nonEmpty).get
    val ctx = local.retriever
      .retrieve(
        SemanticQuery(
          None,
          Vector(chunkUnit.index),
          SearchFilters(subjectId = Some(chunkUnit.summary.subjectId)),
          50,
          100000
        )
      )
      .toOption
      .get
    val item = ctx.items.find(_.vectorKey.startsWith("ch1:")).get
    assert(item.parentSummaryId.startsWith("ss1:"))
    assert(item.evidenceIds.nonEmpty)
    assertEquals(item.documentType, chunkUnit.documentType) // from the verified parent (NIT-5)
    val chunksOfParent = ctx.items.count(_.parentSummaryId == item.parentSummaryId)
    // tamper the parent summary document
    val ploc = S3Uri.parse(item.evidenceRef).toOption.get
    val p = new String(local.objects.get(ploc).toOption.flatten.get.bytes, "UTF-8")
    val pj = ujson.read(p)
    pj("text") = pj("text").str + " tampered"
    local.objects.seed(ploc, ujson.write(pj).getBytes("UTF-8"), Map())
    val after = local.retriever
      .retrieve(
        SemanticQuery(
          None,
          Vector(chunkUnit.index),
          SearchFilters(subjectId = Some(item.subjectId)),
          50,
          100000
        )
      )
      .toOption
      .get
    assert(!after.items.exists(_.parentSummaryId == item.parentSummaryId), after.dropped.toString)
    // The tampered parent no longer recomputes to its ss1: key: every chunk of it is dropped with
    // storage's code, and graphRunIds lists only the runs of items served (NIT-5).
    assertEquals(after.dropped, Map("DOCUMENT_KEY_MISMATCH" -> chunksOfParent))
    assertEquals(after.graphRunIds, after.items.map(_.graphRunId).distinct.sorted)
  }

  test("NIT-5: a hit whose stored documentType disagrees with the verified document is dropped") {
    val local = RetrievalFixture.run()
    val hit = local.retrieval
      .search(
        SearchRequest(
          IndexSchemas.TopicInstitutionSummary,
          local.embedder
            .embed(Vector("Network Science"), EmbedPurpose.Query)
            .toOption
            .get
            .vectors
            .head,
          local.embedder.descriptor
        )
      )
      .toOption
      .get
      .head
    // Re-put the hit's vector with documentType of the other subject in the same index.
    val rec = local.vectors.contents(hit.index).find(_.key == hit.key).get
    val other = if (hit.documentType == "topic-summary") "institution-summary" else "topic-summary"
    local.vectors.putVectors(
      hit.index,
      Vector(rec.copy(metadata = rec.metadata + ("documentType" -> MetadataValue.Str(other))))
    )
    val ctx = local.retriever
      .retrieve(SemanticQuery(Some("Network Science"), Vector(hit.index), topK = 5))
      .toOption
      .get
    assert(!ctx.items.exists(_.vectorKey == hit.key))
    assertEquals(ctx.dropped.get("DOCUMENT_TYPE_MISMATCH"), Some(1))
  }

  test("separation of metrics: items carry role, trust and no metric fields") {
    val ctx = q("Alice Archer", IndexSchemas.ResearcherProfile)
    val json = ujson.read(Json.compact(ctx))
    json("items").arr.foreach { it =>
      assertEquals(it("role").str, "DESCRIPTIVE_CONTEXT")
      assertEquals(it("trust").str, "UNTRUSTED_SOURCE_TEXT")
      assert(!it.obj.contains("metricsUsed"))
      val numeric = it.obj.collect { case (k, _: ujson.Num) => k }.toSet
      assertEquals(numeric, Set("rank", "distance", "score", "evidenceCount"))
    }
  }
}

/** RAG.md section 6: the Scala record and `prompts/schemas/semantic-context-v1.json` agree. */
class SemanticContextSuite extends FunSuite {

  private def schemaPath: Path = {
    var d = Paths.get("").toAbsolutePath
    while (d != null && !Files.exists(d.resolve("prompts/schemas/semantic-context-v1.json")))
      d = d.getParent
    assert(
      d != null,
      "prompts/schemas/semantic-context-v1.json not found above the working directory"
    )
    d.resolve("prompts/schemas/semantic-context-v1.json")
  }

  private lazy val schema = ujson.read(Files.readString(schemaPath))

  private val item = SemanticContextItem(
    1,
    "i",
    "ss1:x",
    "ss1:x",
    "RESEARCHER",
    "sr1:a",
    "w1985-2026",
    "researcher-profile",
    0.1,
    0.9,
    "s3://b/k",
    "sha256:x",
    "text",
    false,
    Vector("sr1:a"),
    "s3://b/k",
    1,
    "rag-summary-v1",
    "run1:g",
    SemanticContext.Role,
    SemanticContext.Trust
  )
  private val ctx = SemanticContext(
    SemanticContext.SchemaVersion,
    "emb1;x",
    None,
    None,
    Vector("i"),
    ContextFilters(None, None, None, None, None, None, Vector(), Vector(), None, None),
    8,
    8000,
    Vector(item),
    Map(),
    Vector("run1:g")
  )

  private def keysOf(j: ujson.Value): Set[String] = j.obj.keySet.toSet

  test("codec fields equal the schema's properties and required lists") {
    val json = ujson.read(Json.compact(ctx))
    assertEquals(keysOf(json), keysOf(schema("properties")))
    assertEquals(schema("required").arr.map(_.str).toSet, keysOf(schema("properties")))
    assertEquals(keysOf(json("items")(0)), keysOf(schema("$defs")("item")("properties")))
    assertEquals(schema("$defs")("item")("required").arr.map(_.str).toSet, keysOf(json("items")(0)))
    assertEquals(keysOf(json("filters")), keysOf(schema("$defs")("filters")("properties")))
    assertEquals(schema("additionalProperties").bool, false)
  }

  test("role and trust are schema constants; no metricsUsed anywhere; round trip") {
    assertEquals(schema("$defs")("item")("properties")("role")("const").str, "DESCRIPTIVE_CONTEXT")
    assertEquals(
      schema("$defs")("item")("properties")("trust")("const").str,
      "UNTRUSTED_SOURCE_TEXT"
    )
    assertEquals(schema("properties")("schemaVersion")("const").str, "semantic-context-v1")
    assert(!Files.readString(schemaPath).contains("\"metricsUsed\":"))
    assertEquals(Json.parse[SemanticContext](Json.compact(ctx)), Right(ctx))
  }

  /**
   * A validator for the subset of JSON Schema 2020-12 the schema uses (`$ref` into `$defs`, `type`
   * with lists, `const`, `minimum`, `maximum`, `properties`, `required`, `additionalProperties`,
   * `items`); returns every violation with its path.
   */
  private def violations(v: ujson.Value, s0: ujson.Value, path: String): Vector[String] = {
    val s = s0.obj.get("$ref").fold(s0)(r => schema("$defs")(r.str.stripPrefix("#/$defs/")))
    val o = s.obj
    val errs = Vector.newBuilder[String]
    o.get("const").foreach(c => if (c != v) errs += s"$path: $v is not const $c")
    o.get("type").foreach { t =>
      val types = t match {
        case ujson.Arr(xs) => xs.map(_.str).toSet
        case x => Set(x.str)
      }
      val ok = v match {
        case ujson.Null => types("null")
        case ujson.Str(_) => types("string")
        case ujson.Bool(_) => types("boolean")
        case ujson.Num(n) => types("number") || (types("integer") && n.isWhole)
        case ujson.Arr(_) => types("array")
        case ujson.Obj(_) => types("object")
      }
      if (!ok) errs += s"$path: $v is not of type ${types.mkString("|")}"
    }
    (v, o.get("minimum"), o.get("maximum")) match {
      case (ujson.Num(n), mn, mx) =>
        mn.foreach(m => if (n < m.num) errs += s"$path: $n < ${m.num}")
        mx.foreach(m => if (n > m.num) errs += s"$path: $n > ${m.num}")
      case _ =>
    }
    v match {
      case ujson.Obj(m) =>
        val props = o.get("properties").map(_.obj).getOrElse(Map.empty[String, ujson.Value])
        m.foreach { (k, x) =>
          props.get(k) match {
            case Some(ps) => errs ++= violations(x, ps, s"$path.$k")
            case None =>
              o.get("additionalProperties") match {
                case Some(ujson.Bool(false)) => errs += s"$path.$k is not allowed"
                case Some(ap: ujson.Obj) => errs ++= violations(x, ap, s"$path.$k")
                case _ =>
              }
          }
        }
        o.get("required")
          .foreach(_.arr.foreach { r =>
            if (!m.contains(r.str)) errs += s"$path.${r.str} is missing"
          })
      case ujson.Arr(xs) =>
        o.get("items")
          .foreach(is =>
            xs.zipWithIndex.foreach((x, i) => errs ++= violations(x, is, s"$path[$i]"))
          )
      case _ =>
    }
    errs.result()
  }

  test("MINOR-6: value types validate against the schema; absent options are null") {
    val absent = ujson.read(Json.compact(ctx))
    assertEquals(violations(absent, schema, "$"), Vector())
    assertEquals(absent("queryTextHash"), ujson.Null)
    assertEquals(absent("subjectId"), ujson.Null)
    assertEquals(absent("filters")("yearFrom"), ujson.Null)
    val present = ctx.copy(
      queryTextHash = Some("sha256:q"),
      subjectId = Some("sr1:a"),
      filters = ContextFilters(
        Some("sr1:a"),
        Some("sr1:a"),
        Some("cm1:c"),
        Some("w1985-2026"),
        Some(1985),
        Some(2026),
        Vector("tpf1:t"),
        Vector("inf1:i"),
        Some("researcher-profile"),
        Some("dblp")
      ),
      dropped = Map("BUDGET" -> 2)
    )
    val pj = ujson.read(Json.compact(present))
    assertEquals(violations(pj, schema, "$"), Vector())
    assertEquals(pj("filters")("yearFrom"), ujson.Num(1985))
    // The validator itself rejects wrong types, a broken constant and an unknown field.
    val bad = ujson.read(Json.compact(present))
    bad("topK") = ujson.Str("8")
    bad("items")(0)("role") = ujson.Str("EVIDENCE")
    bad("filters")("extra") = ujson.Num(1)
    bad("dropped")("BUDGET") = ujson.Num(0)
    assertEquals(
      violations(bad, schema, "$").sorted,
      Vector(
        "$.dropped.BUDGET: 0.0 < 1.0",
        "$.filters.extra is not allowed",
        "$.items[0].role: \"EVIDENCE\" is not const \"DESCRIPTIVE_CONTEXT\"",
        "$.topK: \"8\" is not of type integer"
      ).sorted
    )
  }

  test("excerpt: cut at whitespace within the bound, flagged") {
    assertEquals(SemanticContextRetriever.excerpt("alpha beta gamma", 12), ("alpha beta", true))
    assertEquals(SemanticContextRetriever.excerpt("alpha", 12), ("alpha", false))
    assertEquals(SemanticContextRetriever.excerpt("abcdefghijklmnop", 5), ("abcde", true))
  }

  test("subject types in a context item are core wire values") {
    assertEquals(SummarySubjectType.Institution.wire, "INSTITUTION")
  }
}
