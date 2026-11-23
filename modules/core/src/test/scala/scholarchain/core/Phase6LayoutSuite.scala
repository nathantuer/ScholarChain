package scholarchain.core

import scala.util.Random

import scholarchain.core.ids.{IdEncoding, IdKind, StableIds}
import scholarchain.core.layout.*
import scholarchain.core.model.*

/**
 * Phase 6 layouts, reading rule, run completion marker, time windows, the `pe1:` and `ss1:` IDs and
 * the Neptune CSV helpers (CONTRACTS.md sections 3.5, 5.13, 6.3-6.8; approved 2026-11-21 (G6-0,
 * DP-4/DP-6); the two IDs approved by independent review R-C1C2-2 and signed off by the human on
 * 2026-11-21 (Phase 6 decision register, round 2)).
 */
class Phase6LayoutSuite extends munit.FunSuite {

  private val Run = Samples.BatchRunId
  private val Label = Samples.BatchRunSnapshot
  private val Root = "file:///tmp/sc-out"

  // ---------------------------------------------------------------------------------------------
  // Time windows (section 5.13).
  // ---------------------------------------------------------------------------------------------

  test("TimeWindow: label form, inclusive bounds, rejection of bad windows") {
    assertEquals(TimeWindow.of(2016, 2020), Right(TimeWindow("w2016-2020", 2016, 2020)))
    assertEquals(TimeWindow.parse("w2016-2020").map(_.startYear), Right(2016))
    assert(TimeWindow.of(2016, 2020).toOption.get.contains(2020))
    assert(!TimeWindow.of(2016, 2020).toOption.get.contains(2021))
    assert(TimeWindow.of(2021, 2020).left.exists(_.contains("exceeds end year")))
    assert(TimeWindow.of(999, 2020).isLeft)
    assert(TimeWindow.parse("all").left.exists(_.contains("not windowed")))
    Vector("w16-20", "W2016-2020", "w2016_2020", "w2016-2020 ", "w02016-2020", "")
      .foreach(l => assert(TimeWindow.parse(l).isLeft, l))
    assertEquals(TimeWindow.error(TimeWindow("w2016-2021", 2016, 2020)).isDefined, true)
    assertEquals(TimeWindow.error(TimeWindow("w2016-2020", 2016, 2020)), None)
    // Codec round trip.
    val w = TimeWindow.of(1985, 2026).toOption.get
    assertEquals(
      scholarchain.core.json.Json.parse[TimeWindow](scholarchain.core.json.Json.compact(w)),
      Right(w)
    )
  }

  test("D6-4 defaults on the sample bounds 1985..2026") {
    val plan = TimeWindow.defaults(1985, 2026).toOption.get
    assertEquals(plan.comparison.map(_.label), Vector("w1985-2015", "w2016-2020", "w2021-2026"))
    assertEquals(plan.headline.label, "w1985-2026")
    assertEquals(plan.query.map(_.label), Some("w2015-2026"))
    assertEquals(plan.omitted, Vector.empty)
  }

  test("D6-4 defaults omit and report empty or inverted comparison windows") {
    val late = TimeWindow.defaults(2017, 2019).toOption.get
    assertEquals(late.comparison.map(_.label), Vector("w2016-2020"))
    assertEquals(
      late.omitted.map(o => (o.startYear, o.endYear)),
      Vector((2017, 2015), (2021, 2019))
    )
    assert(late.omitted.forall(_.reason.startsWith("inverted")))
    val early = TimeWindow.defaults(1990, 2010).toOption.get
    assertEquals(early.comparison.map(_.label), Vector("w1990-2015"))
    assertEquals(early.query, None)
    assert(early.omitted.exists(o => o.startYear == 2016 && o.reason.startsWith("empty")))
    val modern = TimeWindow.defaults(2022, 2026).toOption.get
    assertEquals(modern.comparison.map(_.label), Vector("w2021-2026"))
    assert(TimeWindow.defaults(2026, 1985).isLeft)
  }

  // ---------------------------------------------------------------------------------------------
  // Reading rule (section 6.3).
  // ---------------------------------------------------------------------------------------------

  test("reading rule: every non-hidden *.jsonl.gz file is data; no part-file name is required") {
    val names = Vector(
      "_SUCCESS",
      "part-00000.jsonl.gz",
      "resolved-works.jsonl.gz",
      "part-r-00001.jsonl.gz",
      ".part-00000.jsonl.gz.crc",
      "_tmp.jsonl.gz",
      ".hidden.jsonl.gz",
      "notes.json",
      "data.jsonl",
      ".jsonl.gz",
      "a/b.jsonl.gz"
    )
    assertEquals(
      JsonLinesFiles.dataFiles(names),
      Vector("part-00000.jsonl.gz", "part-r-00001.jsonl.gz", "resolved-works.jsonl.gz")
    )
    assertEquals(JsonLinesFiles.readableDataFiles(names).map(_.size), Right(3))
    assert(JsonLinesFiles.readableDataFiles(names.filterNot(_ == "_SUCCESS")).isLeft)
    assertEquals(JsonLinesFiles.readableDataFiles(Vector("_SUCCESS")), Right(Vector.empty))
    // Input order does not matter.
    val rnd = new Random(20261121L)
    (1 to 20).foreach(_ =>
      assertEquals(JsonLinesFiles.dataFiles(rnd.shuffle(names)), JsonLinesFiles.dataFiles(names))
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Entity-resolution layout (section 6.5).
  // ---------------------------------------------------------------------------------------------

  test("ResolutionLayout renders the existing er-layout-v1 paths") {
    assertEquals(ResolutionLayout.Version, "er-layout-v1")
    val dir = s"$Root/derived/entity-resolution/run=$Label/"
    assertEquals(ResolutionLayout.runDir(Root, Run), Right(dir))
    assertEquals(
      ResolutionLayout.dir(Root, Run, ResolutionLayout.Dirs.ResolvedWorks),
      Right(dir + "resolved-works/")
    )
    assertEquals(
      ResolutionLayout.file(Root, Run, ResolutionLayout.Files.RunComplete),
      Right(dir + "_RUN_COMPLETE.json")
    )
    assertEquals(
      ResolutionLayout.Dirs.All,
      Vector(
        "match-decisions",
        "resolved-decisions",
        "canonical-researchers",
        "authorships",
        "resolved-works"
      )
    )
    assertEquals(
      ResolutionLayout.Files.All,
      Vector(
        "run-manifest.json",
        "summary.json",
        "coverage.json",
        "conflict-groups.json",
        "cluster-report.json",
        "_RUN_COMPLETE.json"
      )
    )
    assert(ResolutionLayout.dir(Root, Run, "works").isLeft)
    assert(ResolutionLayout.file(Root, Run, "other.json").isLeft)
    assert(ResolutionLayout.runDir(Root + "/", Run).isLeft)
    assert(ResolutionLayout.runDir("file:///tmp/a:b", Run).isLeft)
    assert(ResolutionLayout.runDir(Root, "run-x").isLeft)
    assertEquals(
      ResolutionLayout.runDir("s3a://example-bucket-placeholder", Run),
      Right(s"s3a://example-bucket-placeholder/derived/entity-resolution/run=$Label/")
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Graph layout (section 6.6).
  // ---------------------------------------------------------------------------------------------

  test("GraphLayout renders colon-free graph-layout-v1 paths") {
    assertEquals(GraphLayout.Version, "graph-layout-v1")
    val p = GraphLayout.dir(Root, "metrics", "researcher-collaboration", "w2016-2020", Run)
    assertEquals(
      p,
      Right(s"$Root/graph/metrics/type=researcher-collaboration/window=w2016-2020/run=$Label/")
    )
    assertEquals(
      GraphLayout.dir(Root, "nodes", "researcher", "all", Run),
      Right(s"$Root/graph/nodes/type=researcher/window=all/run=$Label/")
    )
    assertEquals(
      GraphLayout.runManifest(Root, Run),
      Right(s"$Root/graph/run=$Label/run-manifest.json")
    )
    assertEquals(
      GraphLayout.runComplete(Root, Run),
      Right(s"$Root/graph/run=$Label/_RUN_COMPLETE.json")
    )
    assertEquals(GraphLayout.markerBase(Root), Right(s"$Root/graph/"))
    assertEquals(GraphLayout.markerRelativePath(Run), Right(s"run=$Label/_RUN_COMPLETE.json"))
    assert(GraphLayout.dir(Root, "other", "researcher", "all", Run).isLeft)
    assert(GraphLayout.dir(Root, "nodes", "Researcher", "all", Run).isLeft)
    assert(GraphLayout.dir(Root, "nodes", "researcher", "w2020-2016", Run).isLeft)
    assert(GraphLayout.dir(Root, "nodes", "researcher", "2020", Run).isLeft)
    assertEquals(GraphLayout.Families.All.size, 8)
    assert(GraphLayout.Types.Documented.contains("neptune-csv"))
    // DR6-1 option A: TemporalMembershipChange rows, placed like `temporal` (window = toWindow).
    assertEquals(GraphLayout.Types.TemporalMembership, "temporal-membership")
    assert(GraphLayout.Types.Documented.contains("temporal-membership"))
    assertEquals(GraphLayout.Types.Documented.size, 23)
    assertEquals(GraphLayout.Types.Documented.distinct.size, 23)
    assertEquals(
      GraphLayout.dir(
        Root,
        GraphLayout.Families.Metrics,
        GraphLayout.Types.TemporalMembership,
        "w2021-2026",
        Run
      ),
      Right(s"$Root/graph/metrics/type=temporal-membership/window=w2021-2026/run=$Label/")
    )
    for {
      f <- GraphLayout.Families.All
      t <- GraphLayout.Types.Documented
    } {
      val path = GraphLayout.dir("s3a://example-graph-bucket-placeholder", f, t, "w1985-2026", Run)
      val tail = path.toOption.get.stripPrefix("s3a://")
      assert(!tail.contains(":"), tail)
      assertEquals(
        path,
        GraphLayout.dir("s3a://example-graph-bucket-placeholder", f, t, "w1985-2026", Run)
      )
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Run completion marker (section 6.4).
  // ---------------------------------------------------------------------------------------------

  private def sha(i: Int): String = IdEncoding.sha256Hex(Array(i.toByte))

  private def listing(rnd: Random): Vector[RunCompleteFile] = {
    val dirs = ResolutionLayout.Dirs.All
    val data = dirs.flatMap { d =>
      Vector(
        RunCompleteFile(s"$d/_SUCCESS", 0L, Phase6Samples.EmptySha, None),
        RunCompleteFile(
          s"$d/part-00000.jsonl.gz",
          rnd.nextInt(10000).toLong,
          sha(rnd.nextInt(100)),
          Some(rnd.nextInt(50).toLong)
        )
      )
    }
    val files = ResolutionLayout.Files.All.filterNot(_ == RunCompletion.FileName).map { f =>
      RunCompleteFile(f, rnd.nextInt(5000).toLong, sha(rnd.nextInt(100)), None)
    }
    data ++ files
  }

  private def build(files: Iterable[RunCompleteFile]) =
    RunCompletion.build(
      Run,
      "entity-resolution",
      Vector(Samples.RuntimeRunId),
      Map("cluster" -> "er-cluster-v1"),
      "scholarchain-entity-resolution/example",
      files
    )

  test("marker build: sorted, deterministic, independent of listing order, marker excluded") {
    val rnd = new Random(42L)
    val files = listing(rnd)
    val m = build(files).toOption.get
    assertEquals(m.files.map(_.path), IdEncoding.sortedDistinct(files.map(_.path)))
    assertEquals(m.format, "run-complete-v1")
    val shuffled = (1 to 20).map(_ => build(rnd.shuffle(files)).toOption.get)
    shuffled.foreach(x => assertEquals(RunCompletion.render(x), RunCompletion.render(m)))
    val withMarker = files :+ RunCompleteFile("_RUN_COMPLETE.json", 10L, sha(1), None)
    assertEquals(build(withMarker), Right(m))
    assertEquals(RunCompletion.verify(m, withMarker), Vector.empty)
    assertEquals(RunCompletion.parse(RunCompletion.render(m)), Right(m))
  }

  test("marker build rejects bad entries") {
    val ok = RunCompleteFile("a/part.jsonl.gz", 1L, sha(1), Some(1L))
    def bad(f: RunCompleteFile, msg: String): Unit = {
      val r = build(Vector(f))
      assert(r.left.exists(_.exists(_.contains(msg))), s"$f: $r")
    }
    bad(ok.copy(records = None), "must carry a non-negative line count")
    bad(
      ok.copy(path = "a/x.json", records = Some(1L)),
      "must be null for a file that is not JSON Lines"
    )
    bad(ok.copy(path = "/abs.jsonl.gz"), "must be relative")
    bad(ok.copy(path = "a\\b.jsonl.gz"), "must use '/' separators")
    bad(ok.copy(path = "a/../b.jsonl.gz"), "'..' segment")
    bad(ok.copy(path = "sub/_RUN_COMPLETE.json", records = None), "a marker never lists one")
    bad(ok.copy(bytes = -1L), "must not be negative")
    bad(ok.copy(sha256 = "ABC"), "64 lowercase hex")
    assert(build(Vector(ok, ok)).left.exists(_.exists(_.contains("sorted by path and distinct"))))
    val m = RunCompletion.build(Run, "Bad Stage", Vector(Run), Map.empty, " ", Vector(ok))
    val es = m.left.toOption.get
    assert(es.exists(_.contains("$.stage")), es)
    assert(es.exists(_.contains("own parent")), es)
    assert(es.exists(_.contains("$.codeVersion")), es)
    assert(RunCompletion.build("run-x", "graph", Vector.empty, Map.empty, "c", Vector(ok)).isLeft)
  }

  test("marker verify reports every mismatch: missing, extra, size, hash, count") {
    val m = build(listing(new Random(7L))).toOption.get
    val files = m.files
    val changed = files
      .map {
        case f if f.path == "authorships/part-00000.jsonl.gz" => f.copy(bytes = f.bytes + 1)
        case f if f.path == "summary.json" => f.copy(sha256 = sha(250))
        case f if f.path == "resolved-works/part-00000.jsonl.gz" =>
          f.copy(records = f.records.map(_ + 1))
        case f => f
      }
      .filterNot(_.path == "coverage.json") :+ RunCompleteFile("stray.txt", 1L, sha(3), None)
    val ms = RunCompletion.verify(m, changed)
    val summaryHash = m.files.find(_.path == "summary.json").get.sha256
    assertEquals(
      ms.toSet,
      Set(
        RunCompleteMismatch.Size(
          "authorships/part-00000.jsonl.gz",
          m.files.find(_.path == "authorships/part-00000.jsonl.gz").get.bytes,
          m.files.find(_.path == "authorships/part-00000.jsonl.gz").get.bytes + 1
        ),
        RunCompleteMismatch.Missing("coverage.json"),
        RunCompleteMismatch.Count(
          "resolved-works/part-00000.jsonl.gz",
          m.files.find(_.path == "resolved-works/part-00000.jsonl.gz").get.records,
          m.files.find(_.path == "resolved-works/part-00000.jsonl.gz").get.records.map(_ + 1)
        ),
        RunCompleteMismatch.Extra("stray.txt"),
        RunCompleteMismatch.Hash("summary.json", summaryHash, sha(250))
      )
    )
    assertEquals(ms.map(_.path), IdEncoding.sortedDistinct(ms.map(_.path)))
    assertEquals(RunCompletion.verify(m, m.files), Vector.empty)
  }

  test("graph marker: relative to {root}/graph/, its own path excluded") {
    val markerPath = GraphLayout.markerRelativePath(Run).toOption.get
    val files = Vector(
      RunCompleteFile(
        s"nodes/type=researcher/window=all/run=$Label/_SUCCESS",
        0L,
        Phase6Samples.EmptySha,
        None
      ),
      RunCompleteFile(s"run=$Label/run-manifest.json", 10L, sha(1), None),
      RunCompleteFile(markerPath, 5L, sha(2), None)
    )
    val m = RunCompletion
      .build(Run, "graph", Vector(Samples.RuntimeRunId), Map.empty, "c", files, markerPath)
      .toOption
      .get
    assertEquals(m.files.size, 2)
    assertEquals(RunCompletion.verify(m, files, markerPath), Vector.empty)
  }

  // ---------------------------------------------------------------------------------------------
  // pe1: and ss1: (section 3.5; signed off by the human on 2026-11-21 (Phase 6 decision register,
  // round 2)).
  // ---------------------------------------------------------------------------------------------

  private val A = Samples.researcherA
  private val B = Samples.researcherB
  private val C = StableIds
    .scholarChainResearcher(ids.IdentityAnchor.OpenAlexAuthor("A1000000001"))
    .toOption
    .get

  private def pe(
      s: Int = 2020,
      e: Int = 2025,
      pv: String = "graph-policy-1",
      h: Int = 6,
      src: String = A,
      tgt: String = B,
      st: PathStatus = PathStatus.Found,
      path: Vector[String] = Vector(A, B)
  ) = StableIds.pathEvidence(s, e, pv, h, src, tgt, st, path)

  test("pe1: deterministic, every input changes the ID, path order kept") {
    val base = pe().toOption.get
    assert(base.startsWith("pe1:"))
    assertEquals(pe(), pe())
    assertEquals(StableIds.kindOf(base), Some(IdKind.PathEvidence))
    val variants = Vector(
      pe(s = 2019),
      pe(e = 2026),
      pe(pv = "graph-policy-2"),
      pe(h = 3),
      pe(src = C),
      pe(tgt = C),
      pe(st = PathStatus.NotFoundWithinH),
      pe(path = Vector(A, C, B)),
      pe(src = B, tgt = A, path = Vector(B, A))
    ).map(_.toOption.get)
    assertEquals(variants.distinct.size, variants.size)
    assert(!variants.contains(base))
    // Reversed path list with the same endpoints is a different ID.
    assertNotEquals(pe(path = Vector(B, A)), pe())
  }

  test("pe1: invalid inputs are rejected") {
    assert(pe(s = 2026).left.exists(_.contains("exceeds end year")))
    assert(pe(s = 999).isLeft)
    assert(pe(pv = "").isLeft)
    assert(pe(pv = " p").isLeft)
    assert(pe(h = 0).left.exists(_.contains("maxHops")))
    assert(pe(src = "x").left.exists(_.contains("sourceResearcherId")))
    assert(pe(tgt = Samples.workId).left.exists(_.contains("targetResearcherId")))
    assert(pe(path = Vector(A, "bad")).left.exists(_.contains("researcherIds[1]")))
  }

  private val TH = IdEncoding.textHash("summary")
  private val EvA = IdEncoding.sortedDistinct(Samples.evidenceIds)(0)
  private val EvB = IdEncoding.sortedDistinct(Samples.evidenceIds)(1)

  private def ss(
      t: SummarySubjectType = SummarySubjectType.Researcher,
      id: String = A,
      s: Int = 2020,
      e: Int = 2025,
      tv: String = "template-v1",
      h: String = TH,
      ev: Vector[String] = Vector(EvA, EvB)
  ) = StableIds.semanticSummary(t, id, s, e, tv, h, ev)

  test("ss1: deterministic, every input changes the ID") {
    val base = ss().toOption.get
    assert(base.startsWith("ss1:"))
    assertEquals(ss(), ss())
    assertEquals(StableIds.kindOf(base), Some(IdKind.SemanticSummary))
    val path = pe().toOption.get
    val variants = Vector(
      ss(t = SummarySubjectType.Community),
      ss(t = SummarySubjectType.Path, id = path),
      ss(id = B),
      ss(s = 2019),
      ss(e = 2026),
      ss(tv = "template-v2"),
      ss(h = IdEncoding.textHash("other")),
      ss(ev = Vector(EvA)),
      ss(ev = Vector(EvA, B))
    ).map(_.toOption.get)
    assertEquals(variants.distinct.size, variants.size)
    assert(!variants.contains(base))
    // Evidence IDs are sorted and made distinct by the formula: order and repeats do not matter.
    assertEquals(ss(ev = Vector(EvB, EvA)), ss())
    assertEquals(ss(ev = Vector(EvA, EvB, EvA)), ss())
    // NFC: composed and decomposed text give one text hash, so one ID.
    assertEquals(
      ss(h = IdEncoding.textHash("Caf\u00e9")),
      ss(h = IdEncoding.textHash("Cafe\u0301"))
    )
  }

  test("ss1: invalid inputs are rejected") {
    assert(ss(t = SummarySubjectType.Work).left.exists(_.contains("subjectId")))
    assert(ss(t = SummarySubjectType.Topic).isLeft)
    assert(ss(t = SummarySubjectType.Path).isLeft)
    assert(ss(s = 2026).isLeft)
    assert(ss(tv = "").isLeft)
    assert(ss(h = "ABC").left.exists(_.contains("textHash")))
    assert(ss(ev = Vector.empty).left.exists(_.contains("evidenceIds must not be empty")))
    assert(ss(ev = Vector(EvA, "bad")).left.exists(_.contains("evidenceIds[1]")))
    assertEquals(
      ss(t = SummarySubjectType.Work, id = Samples.workId).map(_.startsWith("ss1:")),
      Right(true)
    )
    assertEquals(
      ss(t = SummarySubjectType.Topic, id = Samples.topicId).map(_.startsWith("ss1:")),
      Right(true)
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Neptune CSV (section 6.8).
  // ---------------------------------------------------------------------------------------------

  test("Neptune CSV headers and RFC 4180 quoting") {
    assertEquals(NeptuneCsv.ResearcherVertexHeader.take(2), Vector("~id", "~label"))
    assertEquals(NeptuneCsv.WorkVertexHeader.take(2), Vector("~id", "~label"))
    assertEquals(
      NeptuneCsv.CoauthoredWithEdgeHeader.take(4),
      Vector("~id", "~from", "~to", "~label")
    )
    assertEquals(NeptuneCsv.AuthoredEdgeHeader.take(4), Vector("~id", "~from", "~to", "~label"))
    // Vertex properties use single cardinality (F7): a reload replaces the value instead of
    // adding to a set. Edge properties have no cardinality suffix in the Gremlin format.
    Vector(NeptuneCsv.ResearcherVertexHeader, NeptuneCsv.WorkVertexHeader).foreach { h =>
      assertEquals(h.distinct, h)
      h.filterNot(_.startsWith("~"))
        .foreach(c => assert(c.matches("^[A-Za-z0-9]+:(String|Int|Long|Double)\\(single\\)$"), c))
    }
    assert(NeptuneCsv.ResearcherVertexHeader.contains("displayName:String(single)"))
    Vector(NeptuneCsv.CoauthoredWithEdgeHeader, NeptuneCsv.AuthoredEdgeHeader).foreach { h =>
      assertEquals(h.distinct, h)
      h.filterNot(_.startsWith("~"))
        .foreach(c => assert(c.matches("^[A-Za-z0-9]+:(String|Int|Long|Double)$"), c))
    }
    assertEquals(NeptuneCsv.field("plain"), "plain")
    assertEquals(NeptuneCsv.field("a,b"), "\"a,b\"")
    assertEquals(NeptuneCsv.field("say \"hi\""), "\"say \"\"hi\"\"\"")
    assertEquals(NeptuneCsv.field("line\nbreak"), "\"line\nbreak\"")
    assertEquals(NeptuneCsv.field(" pad"), "\" pad\"")
    assertEquals(NeptuneCsv.field(""), "")
    assertEquals(
      NeptuneCsv.row(Vector(A, "Researcher", "Carberry, Josiah")),
      s"$A,Researcher,\"Carberry, Josiah\"\r\n"
    )
    assertEquals(GraphNodeType.Researcher.wire, "Researcher")
    assertEquals(GraphEdgeType.CoauthoredWith.wire, "COAUTHORED_WITH")
  }

  test("C1C2R2: RunCompletion.countLines, the section 6.4 line count") {
    def c(text: String): Long = RunCompletion.countLines(text.getBytes("UTF-8"))
    assertEquals(RunCompletion.countLines(Array.emptyByteArray), 0L)
    assertEquals(c("{}\n"), 1L)
    assertEquals(c("{}"), 1L)
    assertEquals(c("{}\n{}\n"), 2L)
    assertEquals(c("{}\n{}"), 2L)
    assertEquals(c("\n"), 1L)
    assertEquals(c("\n\n"), 2L)
    assertEquals(c("{}\r\n{}\r\n"), 2L) // CR is not a line end
    assertEquals(c("{}\r"), 1L)
    assertEquals(c("{\"a\":\"\u00e9\"}\n"), 1L) // multi-byte UTF-8
    // Agrees with the definition on random inputs: newlines, plus 1 for a non-empty unterminated tail.
    val rnd = new Random(42L)
    (0 until 500).foreach { _ =>
      val b = Array.fill(rnd.nextInt(40))(if (rnd.nextInt(4) == 0) '\n'.toByte else 'x'.toByte)
      val nl = b.count(_ == '\n'.toByte).toLong
      val expected = if (b.nonEmpty && b.last != '\n'.toByte) nl + 1 else nl
      assertEquals(RunCompletion.countLines(b), expected)
    }
  }
}
