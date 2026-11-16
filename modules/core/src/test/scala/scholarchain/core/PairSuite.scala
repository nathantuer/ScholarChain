package scholarchain.core

import scholarchain.core.ids.{IdEncoding, Pairs}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given

class PairSuite extends munit.FunSuite {

  private val A = Samples.researcherA
  private val B = Samples.researcherB
  private val prov = Samples.pairCandidate.provenance

  test("canonical order is the same for both input orders") {
    assertEquals(Pairs.canonical(A, B), Right((A, B)))
    assertEquals(Pairs.canonical(B, A), Right((A, B)))
    assert(Pairs.isCanonical(A, B))
    assert(!Pairs.isCanonical(B, A))
  }

  test("self-pairs are rejected") {
    assert(Pairs.canonical(A, A).left.exists(_.contains("self-pair")))
    assert(Pairs.check(A, A).exists(_.contains("self-pair")))
    assert(PairConsolidation.candidate(A, A, Samples.workId, Some(2024), prov).isLeft)
  }

  test("order is unsigned byte-wise UTF-8, not UTF-16 or locale order") {
    // U+FF21 (3 UTF-8 bytes, EF BC A1) sorts after U+00E9 (C3 A9) byte-wise; both after ASCII.
    assert(IdEncoding.compareUtf8("a", "é") < 0)
    assert(IdEncoding.compareUtf8("é", "Ａ") < 0)
    // A supplementary character (F0 ...) sorts after U+FF21 byte-wise, although its UTF-16
    // surrogate (D83D) sorts before FF21 in String.compareTo.
    val supplementary = "😀"
    assert(supplementary.compareTo("Ａ") < 0)
    assert(IdEncoding.compareUtf8("Ａ", supplementary) < 0)
    assert(IdEncoding.compareUtf8("ab", "abc") < 0)
    assert(IdEncoding.compareUtf8("B", "a") < 0, "upper-case ASCII sorts before lower-case")
  }

  test("reversed generated pairs canonicalize identically (fixed seed 11)") {
    val rnd = new scala.util.Random(11L)
    (1 to 300).foreach { _ =>
      val x = s"sr1:${rnd.alphanumeric.take(10).mkString}"
      val y = s"sr1:${rnd.alphanumeric.take(10).mkString}"
      if (x != y) {
        val c = Pairs.canonical(x, y)
        assertEquals(Pairs.canonical(y, x), c)
        c.foreach((a, b) => assert(IdEncoding.compareUtf8(a, b) < 0))
      }
    }
  }

  test("candidate built from reversed researcher order is canonical and valid") {
    val c = PairConsolidation.candidate(B, A, Samples.workId, Some(2024), prov).toOption.get
    assertEquals((c.researcherA, c.researcherB), (A, B))
    assertEquals(Validation.errors(c), Vector.empty)
  }

  test("validation rejects a stored pair in the wrong order instead of swapping it") {
    val wrong = Samples.pairCandidate.copy(researcherA = B, researcherB = A)
    val errs = Validation.errors(wrong)
    assert(errs.exists(_.message.contains("not in canonical order")), errs)
    assertEquals(wrong.researcherA, B, "the value is not modified")
    val edge = Samples.coauthorEdge.copy(researcherA = B, researcherB = A)
    assert(Validation.errors(edge).exists(_.message.contains("not in canonical order")))
    val self = Samples.coauthorEdge.copy(researcherB = A)
    assert(Validation.errors(self).exists(_.message.contains("self-pair")))
  }

  private def single(work: String, year: Int): CoauthorPairCandidate =
    PairConsolidation.candidate(A, B, work, Some(year), prov).toOption.get

  test("duplicate pairs consolidate: union of works, min first year, max last year") {
    val w1 = "w1:doi:10.5555/a"
    val w2 = "w1:doi:10.5555/b"
    val w3 = "w1:doi:10.5555/c"
    val inputs = Vector(single(w2, 2021), single(w1, 2019), single(w3, 2024), single(w2, 2021))
    val out = PairConsolidation.consolidate(inputs).toOption.get
    assertEquals(out.size, 1)
    val c = out.head
    assertEquals(c.workIds, Vector(w1, w2, w3))
    assertEquals((c.firstYear, c.lastYear), (Some(2019), Some(2024)))
    assertEquals(Validation.errors(c), Vector.empty)
  }

  test("consolidation is order-independent and idempotent over generated inputs (fixed seed 5)") {
    val rnd = new scala.util.Random(5L)
    val researchers = Vector.tabulate(6)(i => s"sr1:${f"$i%064x"}")
    val inputs = Vector.fill(120) {
      val i = rnd.nextInt(researchers.size)
      val j = (i + 1 + rnd.nextInt(researchers.size - 1)) % researchers.size
      PairConsolidation
        .candidate(
          researchers(i),
          researchers(j),
          s"w1:doi:10.5555/${rnd.nextInt(40)}",
          Option.when(rnd.nextInt(5) != 0)(2000 + rnd.nextInt(20)),
          prov
        )
        .toOption
        .get
    }
    val once = PairConsolidation.consolidate(inputs)
    assert(once.isRight)
    assertEquals(PairConsolidation.consolidate(rnd.shuffle(inputs)), once)
    assertEquals(PairConsolidation.consolidate(inputs.reverse), once)
    assertEquals(PairConsolidation.consolidate(once.toOption.get), once, "idempotent")
    val pairs = once.toOption.get.map(c => (c.researcherA, c.researcherB))
    assertEquals(pairs.distinct, pairs, "one result per canonical pair")
    once.toOption.get.foreach(c => assert(Pairs.isCanonical(c.researcherA, c.researcherB)))
  }

  test("merge rejects different pairs and incompatible provenance") {
    val other = PairConsolidation
      .candidate(A, s"sr1:${"f" * 64}", Samples.workId, Some(2024), prov)
      .toOption
      .get
    assert(PairConsolidation.merge(single(Samples.workId, 2024), other).isLeft)
    val otherRun = single(Samples.workId, 2024).copy(
      provenance = prov.copy(runId = "run1:00000000-0000-4000-8000-000000000000")
    )
    assert(PairConsolidation.merge(single(Samples.workId, 2024), otherRun).isLeft)
  }

  test("toEdge: complete lists, truncated lists with a stable pointer, and edge ID") {
    val ws = Vector("w1:doi:10.5555/a", "w1:doi:10.5555/b", "w1:doi:10.5555/c")
    val c = PairConsolidation.consolidate(ws.map(single(_, 2021))).toOption.get.head
    val p = Samples.coauthorEdge.provenance
    val full = PairConsolidation.toEdge(c, 2020, 2025, "graph-policy-1", 10, None, p).toOption.get
    assertEquals(full.jointPublicationCount, 3L)
    assert(full.workIdsComplete)
    assertEquals(full.edgeId, Samples.coauthorEdgeId)
    assertEquals(Validation.errors(full), Vector.empty)
    assert(PairConsolidation.toEdge(c, 2020, 2025, "graph-policy-1", 2, None, p).isLeft)
    val ref = Some("s3://example-derived-bucket-placeholder/derived/x/works.json")
    val cut = PairConsolidation.toEdge(c, 2020, 2025, "graph-policy-1", 2, ref, p).toOption.get
    assertEquals(cut.representativeWorkIds, ws.take(2))
    assert(!cut.workIdsComplete)
    assertEquals(cut.jointPublicationCount, 3L)
    assertEquals(Validation.errors(cut), Vector.empty)
  }

  private val p = Samples.coauthorEdge.provenance

  test("M4: consolidate rejects a (B, A) candidate instead of grouping or swapping it") {
    val good = single(Samples.workId, 2024)
    val reversed = good.copy(researcherA = B, researcherB = A)
    val r = PairConsolidation.consolidate(Vector(good, reversed))
    assert(r.left.exists(_.contains("candidate 1: pair is not in canonical order")), r)
    assertEquals(reversed.researcherA, B, "the input is not modified")
  }

  test("M4: consolidate rejects self-pairs and reports every bad candidate") {
    val good = single(Samples.workId, 2024)
    val self = good.copy(researcherB = A)
    val reversed = good.copy(researcherA = B, researcherB = A)
    val r = PairConsolidation.consolidate(Vector(self, good, reversed))
    assert(r.left.exists(_.contains("candidate 0: self-pair is not allowed")), r)
    assert(r.left.exists(_.contains("candidate 2: pair is not in canonical order")), r)
  }

  test("M4: toEdge rejects candidate years outside the window and non-canonical pairs") {
    val c = single(Samples.workId, 2019)
    val before = PairConsolidation.toEdge(c, 2020, 2025, "graph-policy-1", 10, None, p)
    assert(before.left.exists(_.contains("outside the window 2020..2025")), before)
    val after =
      PairConsolidation.toEdge(
        single(Samples.workId, 2026),
        2020,
        2025,
        "graph-policy-1",
        10,
        None,
        p
      )
    assert(after.left.exists(_.contains("outside the window")), after)
    val edgeYears = PairConsolidation.toEdge(
      single(Samples.workId, 2020),
      2020,
      2020,
      "graph-policy-1",
      10,
      None,
      p
    )
    assert(edgeYears.isRight, "window boundaries are inclusive")
    val reversed = single(Samples.workId, 2021).copy(researcherA = B, researcherB = A)
    val r = PairConsolidation.toEdge(reversed, 2020, 2025, "graph-policy-1", 10, None, p)
    assert(r.left.exists(_.contains("not in canonical order")), r)
    val self = single(Samples.workId, 2021).copy(researcherB = A)
    assert(PairConsolidation.toEdge(self, 2020, 2025, "graph-policy-1", 10, None, p).isLeft)
  }

  test("M4: every edge toEdge returns passes the CoauthorEdge validator (generated, seed 3)") {
    val rnd = new scala.util.Random(3L)
    (1 to 100).foreach { _ =>
      val n = 1 + rnd.nextInt(6)
      val cs = Vector.fill(n) {
        val year = Option.when(rnd.nextInt(4) != 0)(2015 + rnd.nextInt(12))
        PairConsolidation
          .candidate(B, A, s"w1:doi:10.5555/${rnd.nextInt(10)}", year, prov)
          .toOption
          .get
      }
      val c = PairConsolidation.consolidate(cs).toOption.get.head
      val start = 2014 + rnd.nextInt(6)
      val end = start + rnd.nextInt(8)
      val ref = Option.when(rnd.nextBoolean())("s3://example-derived-bucket-placeholder/x.json")
      PairConsolidation.toEdge(c, start, end, "graph-policy-1", 1 + rnd.nextInt(4), ref, p) match {
        case Right(e) => assertEquals(Validation.errors(e), Vector.empty, e)
        case Left(_) => () // rejected inputs are covered by the tests above
      }
    }
  }

  test("L7: undated works are kept, excluded from windowed edges, and counted") {
    val wDated = "w1:doi:10.5555/a"
    val wUndated = "w1:doi:10.5555/b"
    val dated = single(wDated, 2021)
    val undated = PairConsolidation.candidate(A, B, wUndated, None, prov).toOption.get
    assertEquals(undated.workIds, Vector.empty)
    assertEquals(undated.undatedWorkIds, Vector(wUndated))
    assertEquals((undated.firstYear, undated.lastYear), (None, None))
    assertEquals(Validation.errors(undated), Vector.empty)
    val merged = PairConsolidation.consolidate(Vector(undated, dated)).toOption.get.head
    assertEquals(merged.workIds, Vector(wDated))
    assertEquals(merged.undatedWorkIds, Vector(wUndated))
    assertEquals((merged.firstYear, merged.lastYear), (Some(2021), Some(2021)))
    assertEquals(Validation.errors(merged), Vector.empty)
    val edge = PairConsolidation.toEdge(merged, 2020, 2025, "graph-policy-1", 10, None, p)
    assertEquals(edge.map(_.jointPublicationCount), Right(1L))
    assertEquals(edge.map(_.excludedUndatedWorkCount), Right(1L))
    assertEquals(edge.map(_.representativeWorkIds), Right(Vector(wDated)))
    // A pair with only undated works gets no windowed edge, and the reason names the count.
    val onlyUndated = PairConsolidation.toEdge(undated, 2020, 2025, "graph-policy-1", 10, None, p)
    assert(onlyUndated.left.exists(_.contains("1 undated works are excluded")), onlyUndated)
  }

  test("L7: a work dated in any input is not counted as undated") {
    val w = "w1:doi:10.5555/a"
    val undated = PairConsolidation.candidate(A, B, w, None, prov).toOption.get
    val m = PairConsolidation.merge(undated, single(w, 2022)).toOption.get
    assertEquals(m.workIds, Vector(w))
    assertEquals(m.undatedWorkIds, Vector.empty)
    assertEquals(PairConsolidation.merge(single(w, 2022), undated), Right(m), "commutative")
  }

  test("L7: candidate validation keeps years and dated works consistent") {
    val c = Samples.pairCandidate
    val noYears = c.copy(firstYear = None, lastYear = None)
    assert(Validation.errors(noYears).exists(_.message.contains("required when workIds")))
    val oneYear = c.copy(lastYear = None)
    assert(Validation.errors(oneYear).exists(_.message.contains("both be set or both be null")))
    val overlap = c.copy(undatedWorkIds = Vector(c.workIds.head))
    assert(Validation.errors(overlap).exists(_.message.contains("must not contain a dated work")))
    val empty = c.copy(workIds = Vector.empty, firstYear = None, lastYear = None)
    assert(Validation.errors(empty).exists(_.message.contains("must not both be empty")))
    val e = Samples.coauthorEdge.copy(excludedUndatedWorkCount = -1L)
    assert(Validation.errors(e).exists(_.path == "$.excludedUndatedWorkCount"))
  }

  test("mergeProvenance is public: union and sort, commutative, idempotent, rejects mismatch") {
    val x = Phase4Samples.hadoopProvenance(
      Vector(Phase4Samples.sourceWorkId),
      Vector(SnapshotRef(SourceType.OpenAlex, Samples.OpenAlexSnapshot))
    )
    val y = Phase4Samples.hadoopProvenance(
      Vector(Samples.mention1, Phase4Samples.sourceWorkId),
      Vector(SnapshotRef(SourceType.Dblp, Samples.DblpSnapshot))
    )
    val m = PairConsolidation.mergeProvenance(x, y)
    assertEquals(
      m.map(_.sourceRecordIds),
      Right(IdEncoding.sortedDistinct(Vector(Phase4Samples.sourceWorkId, Samples.mention1)))
    )
    assertEquals(
      m.map(_.upstreamSnapshots),
      Right(
        Vector(
          SnapshotRef(SourceType.Dblp, Samples.DblpSnapshot),
          SnapshotRef(SourceType.OpenAlex, Samples.OpenAlexSnapshot)
        )
      )
    )
    assertEquals(PairConsolidation.mergeProvenance(y, x), m)
    assertEquals(m.flatMap(PairConsolidation.mergeProvenance(_, m.toOption.get)), m)
    assert(PairConsolidation.mergeProvenance(x, x.copy(policyVersion = Some("p"))).isLeft)
    assert(PairConsolidation.mergeProvenance(x, x.copy(runId = Samples.RuntimeRunId)).isLeft)
  }
}
