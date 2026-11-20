package scholarchain.er.eval

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.util.Using

import scholarchain.core.model.MatchOutcome
import scholarchain.er.review.{QueueRun, ReviewQueue}
import scholarchain.er.review.synthetic.SyntheticQueueFixtures
import scholarchain.er.eval.synthetic.SyntheticEvalFixtures.*

/**
 * Work order ER-E2a items 2-4: join, split recompute, refusal gate and metrics arithmetic.
 * SYNTHETIC fixtures and SYNTHETIC labels only, in temporary directories; never reported as
 * results.
 */
class EvaluationSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-e2a-synthetic-eval-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private val Eps = 1e-4

  private def right[A](e: Either[String, A]): A = e.fold(m => fail(m), identity)

  private def labelSet(rows: Vector[Vector[String]]): LabelSet =
    LabelSet(
      rows.zipWithIndex.map((r, i) => Label(r(0), r(1), r(2), r(3), r(4), "synthetic.csv", i + 2)),
      0,
      Vector.empty,
      false
    )

  private def counts(xs: Vector[LabeledItem]): Counts = Evaluation.countsOf(xs, 0)

  // --- item 2 ----------------------------------------------------------------------------------

  tmp.test("item 2: the sealed queue reads back; split and item ID are recomputed and match") {
    root =>
      val e = env(root)
      val q = right(readSealedTrusting(e.sealedDir))
      assertEquals(q.items.size, e.queue.items.size)
      assert(q.items.forall(i => ReviewQueue.splitOf(i.candidateId) == i.split))
      assertEquals(q.resolutionRunId, RunId)
      assertEquals(q.hadoopRun, HadoopRun)
      assertEquals(q.strata.map(_._1), e.queue.strata.map(_.name))
  }

  test("item 2: a split or item ID that differs from the recompute is a refusal") {
    val cid = "mc1:synthetic-0001"
    val good = ujson.Obj(
      "itemId" -> ReviewQueue.itemIdOf(cid),
      "candidateId" -> cid,
      "candidateSourceRecordIds" -> ujson.Arr("a", "b"),
      "split" -> ReviewQueue.splitOf(cid),
      "stratum" -> "fill",
      "primary" -> "researcher|exact",
      "band" -> ReviewQueue.Bands(0)
    )
    assert(Evaluation.parseStrata(ujson.write(good) + "\n").isRight)
    val flipped = ujson.read(ujson.write(good)).obj
    flipped("split") = if (ReviewQueue.splitOf(cid) == "dev") "test" else "dev"
    val e1 = Evaluation.parseStrata(ujson.write(flipped))
    assert(e1.left.exists(_.contains("recomputed from the candidate ID")), e1)
    val renamed = ujson.read(ujson.write(good)).obj
    renamed("itemId") = "rq1:000000000000000000000000"
    assert(Evaluation.parseStrata(ujson.write(renamed)).isLeft)
    val dup = ujson.write(good) + "\n" + ujson.write(good) + "\n"
    assert(Evaluation.parseStrata(dup).left.exists(_.contains("duplicate item IDs")))
  }

  tmp.test("item 2: tampered strata.jsonl and inconsistent strata counts are refusals") { root =>
    val e = env(root)
    val strata = e.sealedDir.resolve("strata.jsonl")
    val original = Files.readString(strata, StandardCharsets.UTF_8)
    Files.writeString(strata, original + "\n")
    val t = readSealedTrusting(e.sealedDir)
    assert(t.left.exists(_.contains("does not match its sha256")), t)
    Files.writeString(strata, original)
    val mPath = e.sealedDir.resolve("queue-manifest.json")
    val m = ujson.read(Files.readString(mPath))
    m("strata").arr(0)("sampled") = m("strata").arr(0)("sampled").num + 1
    Files.writeString(mPath, ujson.write(m))
    val c = readSealedTrusting(e.sealedDir)
    assert(c.left.exists(_.contains("strata counts do not fit")), c)
  }

  tmp.test("item 2: a label whose item ID is not in the sealed queue is a refusal") { root =>
    val q = right(readSealedTrusting(env(root).sealedDir))
    val r = Evaluation.joinLabels(labelSet(Vector(row("rq1:unknown", "MATCH"))), q)
    assert(r.left.exists(_.contains("not in the sealed queue: rq1:unknown")), r)
  }

  test("item 2: two decisions for one candidate are a refusal") {
    val item = SealedItem("rq1:x", "mc1:x", "test", "fill", Vector("am-a", "am-b"))
    val d = SyntheticQueueFixtures.decision(
      "am-a",
      "am-b",
      "path:probabilistic",
      MatchOutcome.Accepted,
      0.9
    )
    val d2 = d.copy(decisionId = "md-synthetic:other", sourceId = "am-b", targetId = "am-a")
    assertEquals(
      Evaluation.joinDecisions(Vector(item), Vector(d)).map(_.keySet),
      Right(Set("mc1:x"))
    )
    val r = Evaluation.joinDecisions(Vector(item), Vector(d, d2))
    assert(r.left.exists(_.contains("more than one decision for candidate(s): mc1:x")), r)
  }

  test("item 2: a cited candidate ID wins; an ambiguous pair fallback is a refusal") {
    val a = SealedItem("rq1:a", "mc1:a", "test", "fill", Vector("am-a", "am-b"))
    val b = SealedItem("rq1:b", "mc1:b", "test", "fill", Vector("am-b", "am-a"))
    val d = SyntheticQueueFixtures.decision(
      "am-a",
      "am-b",
      "path:probabilistic",
      MatchOutcome.Accepted,
      0.9
    )
    val r = Evaluation.joinDecisions(Vector(a, b), Vector(d))
    assert(r.left.exists(_.contains("pair fallback is ambiguous")), r)
    val cited = d.copy(provenance = d.provenance.copy(sourceRecordIds = Vector("mc1:b")))
    assertEquals(
      Evaluation.joinDecisions(Vector(a, b), Vector(cited)).map(_.keySet),
      Right(Set("mc1:b"))
    )
  }

  test("MINOR-3: an unsealed mc1: citation never falls back to the pair; a cited pair must fit") {
    val a = SealedItem("rq1:a", "mc1:a", "test", "fill", Vector("am-a", "am-b"))
    val d = SyntheticQueueFixtures.decision(
      "am-a",
      "am-b",
      "path:probabilistic",
      MatchOutcome.Accepted,
      0.9
    )
    // Cites an unsampled candidate: it belongs to that candidate, so it joins nothing.
    val other = d.copy(provenance = d.provenance.copy(sourceRecordIds = Vector("mc1:unsealed")))
    assertEquals(Evaluation.joinDecisions(Vector(a), Vector(other)), Right(Map.empty))
    assertEquals(Evaluation.joinDecisions(Vector(a), Vector(d)).map(_.keySet), Right(Set("mc1:a")))
    // Cites the sealed candidate but decides another pair: a refusal.
    val wrong = d.copy(
      sourceId = "am-x",
      targetId = "am-y",
      provenance = d.provenance.copy(sourceRecordIds = Vector("mc1:a"))
    )
    val r = Evaluation.joinDecisions(Vector(a), Vector(wrong))
    assert(r.left.exists(_.contains("pair differs")), r)
    // Cites two sealed candidates: a refusal.
    val b = SealedItem("rq1:b", "mc1:b", "test", "fill", Vector("am-a", "am-b"))
    val two = d.copy(provenance = d.provenance.copy(sourceRecordIds = Vector("mc1:a", "mc1:b")))
    val r2 = Evaluation.joinDecisions(Vector(a, b), Vector(two))
    assert(r2.left.exists(_.contains("more than one sealed candidate")), r2)
  }

  tmp.test("Q4: readSealed verifies the recorded manifest sha256 first; cells must fit") { root =>
    val e = env(root)
    assert(Evaluation.readSealed(e.sealedDir, e.queueSha).isRight)
    val bad = Evaluation.readSealed(e.sealedDir, "0" * 64)
    assert(bad.left.exists(_.contains("--queue-manifest-sha256")), bad)
    // The hash is checked before strata.jsonl is read: a missing strata file is not reached.
    Files.delete(e.sealedDir.resolve("strata.jsonl"))
    val first = Evaluation.readSealed(e.sealedDir, "0" * 64)
    assert(first.left.exists(_.contains("--queue-manifest-sha256")), first)
  }

  tmp.test("MAJOR-1: sealed cells that do not fit the items or the candidates are refusals") {
    root =>
      val e = env(root)
      val mPath = e.sealedDir.resolve("queue-manifest.json")
      val original = Files.readString(mPath)
      val m = ujson.read(original)
      m("cells").arr(0)("sampled") = m("cells").arr(0)("sampled").num + 1
      Files.writeString(mPath, ujson.write(m))
      val c = readSealedTrusting(e.sealedDir)
      assert(c.left.exists(_.contains("cells do not fit")), c)
      val m2 = ujson.read(original)
      m2("cells").arr(0)("available") = m2("cells").arr(0)("available").num + 1
      Files.writeString(mPath, ujson.write(m2))
      val p = readSealedTrusting(e.sealedDir)
      assert(p.left.exists(_.contains("do not partition")), p)
  }

  // --- item 3 ----------------------------------------------------------------------------------

  test("item 3: zero labels and 199 qualifying test labels are BLOCKED; 200 is FULL") {
    assertEquals(Evaluation.gate(counts(Vector.empty), partial = false), "BLOCKED")
    assertEquals(Evaluation.gate(counts(Vector.empty), partial = true), "BLOCKED")
    val t199 = (0 until 199).toVector.map(i => labeled("test", "s", s"t$i", "MATCH"))
    val noise = Vector(labeled("dev", "s", "d0", "MATCH"), labeled("test", "s", "u0", "UNSURE"))
    val c199 = counts(t199 ++ noise)
    assertEquals(c199.qualifyingTest, 199)
    assertEquals(Evaluation.gate(c199, partial = false), "BLOCKED")
    val c200 = counts(t199 :+ labeled("test", "s", "t199", "NON_MATCH"))
    assertEquals(Evaluation.gate(c200, partial = false), "FULL")
  }

  test("item 3: --partial gives PARTIAL below 200; the message carries every count") {
    val xs = Vector(
      labeled("test", "s", "a", "MATCH"),
      labeled("test", "s", "b", "NON_MATCH"),
      labeled("test", "s", "c", "UNSURE"),
      labeled("dev", "s", "d", "MATCH")
    )
    val c = Evaluation.countsOf(xs, 3)
    assertEquals(Evaluation.gate(c, partial = true), "PARTIAL")
    assertEquals(
      Evaluation.blockedMessage(c),
      "BLOCKED ON HUMAN LABELING: labels total=4 dev=1 test=3 MATCH=2 NON_MATCH=1 UNSURE=1 " +
        "blankRows=3 qualifying-test(non-UNSURE)=2 required=200"
    )
  }

  // --- item 4 ----------------------------------------------------------------------------------

  test("item 4: Wilson 95% intervals match known values; none at n = 0") {
    val a = Evaluation.wilson(0.5, 100).get
    assertEqualsDouble(a.low, 0.40383, Eps)
    assertEqualsDouble(a.high, 0.59617, Eps)
    val b = Evaluation.wilson(0.0, 10).get
    assertEqualsDouble(b.low, 0.0, Eps)
    assertEqualsDouble(b.high, 0.27753, Eps)
    assertEquals(Evaluation.wilson(0.5, 0), None)
  }

  test("item 4: weighted rate K/W with Kish n_eff; unit weights reduce to plain Wilson") {
    val rs = Vector(
      r("ACCEPTED", "MATCH", 2.0),
      r("ACCEPTED", "NON_MATCH", 1.0),
      r("ACCEPTED", "MATCH", 1.0)
    )
    val w = Evaluation.rate(rs, _.label == "MATCH")
    assertEqualsDouble(w.numerator, 3.0, Eps)
    assertEqualsDouble(w.denominator, 4.0, Eps)
    assertEqualsDouble(w.value.get, 0.75, Eps)
    assertEqualsDouble(w.nEff, 16.0 / 6.0, Eps)
    assertEquals(w.interval, Evaluation.wilson(0.75, 16.0 / 6.0))
    val u = Evaluation.rate(rs.map(_.copy(weight = 1.0)), _.label == "MATCH")
    assertEqualsDouble(u.nEff, 3.0, Eps)
    assertEquals(u.interval, Evaluation.wilson(2.0 / 3.0, 3.0))
    assertEquals(Evaluation.rate(Vector.empty, _ => true).value, None)
  }

  test("item 4: UNRESOLVED and CONFLICT are non-accepts and abstentions; coverage; confusion") {
    val rs = Vector.fill(3)(r("ACCEPTED", "MATCH")) ++ Vector(
      r("ACCEPTED", "NON_MATCH"),
      r("REJECTED", "MATCH"),
      r("REJECTED", "NON_MATCH"),
      r("REJECTED", "NON_MATCH"),
      r("UNRESOLVED", "MATCH"),
      r("CONFLICT", "MATCH"),
      r("UNRESOLVED", "NON_MATCH")
    )
    val m = Evaluation.metrics(rs, weighted = false)
    assertEquals(m.n, 10)
    assertEqualsDouble(m.precision.value.get, 0.75, Eps)
    assertEqualsDouble(m.recall.value.get, 0.5, Eps)
    assertEqualsDouble(m.recall.denominator, 6.0, Eps)
    assertEqualsDouble(m.f1.get, 0.6, Eps)
    assertEqualsDouble(m.coverage.value.get, 0.7, Eps)
    assertEqualsDouble(m.unresolvedRate.value.get, 0.2, Eps)
    assertEquals(m.abstentions, 3)
    assertEquals(m.confusion.size, 8)
    assertEquals(m.confusion.find(c => c._1 == "CONFLICT" && c._2 == "MATCH").map(_._3), Some(1))
    assertEquals(m.confusion.map(_._3).sum, 10)
  }

  test("item 4: weighted metrics use the row weights; sample metrics ignore them") {
    val rs = Vector(r("ACCEPTED", "MATCH", 3.0), r("ACCEPTED", "NON_MATCH", 1.0))
    assertEqualsDouble(Evaluation.metrics(rs, weighted = false).precision.value.get, 0.5, Eps)
    assertEqualsDouble(Evaluation.metrics(rs, weighted = true).precision.value.get, 0.75, Eps)
  }

  // --- ER-E2aR MAJOR-1 (H19 Q1 option (ii)): cell weights over the rows actually used -----------

  private def acc(id: String): (String, scholarchain.core.model.MatchDecision) =
    s"mc1:$id" -> SyntheticQueueFixtures
      .decision(s"$id-a", s"$id-b", "path:probabilistic", MatchOutcome.Accepted, 0.9)

  test("MAJOR-1: w_c = available_c / m_c, m_c = test, labeled, non-UNSURE, decided rows") {
    val cells = Vector(Cell("s", "b0", 10, 4), Cell("s", "b3", 10, 4))
    // Cell b0: 4 sampled, 2 test rows used (one dev, one UNSURE excluded). Cell b3: 4 used.
    val xs = Vector(
      labeled("test", "s", "a", "MATCH", "b0"),
      labeled("test", "s", "b", "MATCH", "b0"),
      labeled("dev", "s", "c", "MATCH", "b0"),
      labeled("test", "s", "d", "UNSURE", "b0")
    ) ++ (0 until 4).map(i => labeled("test", "s", s"e$i", "NON_MATCH", "b3"))
    val ds = (xs.map(_.item.itemId)).map(acc).toMap
    val b = Evaluation.rows(xs, ds, cells)
    val w = b.rows.map(x => x.itemId -> x.weight).toMap
    assertEqualsDouble(w("a"), 5.0, Eps)
    assertEqualsDouble(w("e0"), 2.5, Eps)
    assertEquals(b.cells.map(_.rowsUsed), Vector(2, 4))
    // Unequal test and label fractions change the weighted estimate: precision 10/20, not 2/6.
    assertEqualsDouble(Evaluation.metrics(b.rows, weighted = true).precision.value.get, 0.5, Eps)
    assertEqualsDouble(
      Evaluation.metrics(b.rows, weighted = false).precision.value.get,
      2.0 / 6.0,
      Eps
    )
  }

  test("MAJOR-1 (H20 Q1): hand-built cells; a fill item weighs in its (primary, band) cell") {
    // A stratum with a sparse band (2 members, both picked by the quota) and a dense band (100
    // members: 2 picked by the quota, 4 by fill). The fill items carry their primary stratum and
    // band, so the dense cell has m = 6 and weight 100/6; the sparse band gets 2 of 102.
    val cells = Vector(Cell("s", "b0", 2, 2), Cell("s", "b3", 100, 6))
    val xs = Vector(
      labeled("test", "s", "p0", "MATCH", "b0"),
      labeled("test", "s", "p1", "MATCH", "b0"),
      labeled("test", "s", "q0", "NON_MATCH", "b3"),
      labeled("test", "s", "q1", "NON_MATCH", "b3")
    ) ++ (0 until 4).map(i => labeled("test", "fill", s"f$i", "NON_MATCH", "b3", primary = "s"))
    val ds = xs.map(_.item.itemId).map(acc).toMap
    val b = Evaluation.rows(xs, ds, cells)
    assertEquals(b.cells.map(_.rowsUsed), Vector(2, 6))
    val p = Evaluation.metrics(b.rows, weighted = true).precision
    assertEqualsDouble(p.denominator, 102.0, Eps)
    assertEqualsDouble(p.value.get, 2.0 / 102.0, Eps)
    assert(b.uncovered.isEmpty)
    assertEquals(b.coveredPopulation, 102)
  }

  test("MAJOR-1: an uncovered cell is reported with its population and excluded") {
    val cells = Vector(Cell("s", "b0", 5, 2), Cell("s", "b3", 7, 3), Cell("t", "b1", 0, 0))
    val xs =
      Vector(labeled("test", "s", "a", "MATCH", "b0"), labeled("dev", "s", "z", "MATCH", "b3"))
    val b = Evaluation.rows(xs, Map(acc("a"), acc("z")), cells)
    assertEquals(b.uncovered.map(_.cell), Vector(Cell("s", "b3", 7, 3)))
    assertEquals(b.cells.find(_.cell.stratum == "t").map(_.uncovered), Some(false))
    assertEqualsDouble(b.rows.map(_.weight).sum, 5.0, Eps)
    assertEquals(b.coveredPopulation, 5)
  }

  test("H20 Q2: a band-none cell is NOT EVALUABLE, never uncovered or covered, has no weight") {
    val none = Cell("researcher|undecided", ReviewQueue.NoBand, 40, 3)
    val cells = Vector(Cell("s", "b0", 5, 2), none)
    // Even a (synthetic) decision for an item of a NOT EVALUABLE cell never makes a row.
    val xs = Vector(
      labeled("test", "s", "a", "MATCH", "b0"),
      labeled("test", "researcher|undecided", "u", "MATCH", ReviewQueue.NoBand)
    )
    val b = Evaluation.rows(xs, Map(acc("a"), acc("u")), cells)
    assertEquals(b.rows.map(_.itemId), Vector("a"))
    assertEquals(b.notEvaluable.map(_.cell), Vector(none))
    assert(b.uncovered.isEmpty)
    assertEquals(b.cells.find(_.cell == none).flatMap(_.weight), None)
    assertEquals(b.coveredPopulation, 5)
  }

  test("MINOR-1 (H19 Q2): the minimum is applied after the join; FULL needs a manifest (Q3)") {
    val n = Evaluation.MinTestRows
    assertEquals(n, 200)
    assertEquals(Evaluation.postJoinStatus("FULL", n - 1, false, true), "BLOCKED")
    assertEquals(Evaluation.postJoinStatus("FULL", n - 1, true, true), "PARTIAL")
    assertEquals(Evaluation.postJoinStatus("FULL", n, false, true), "FULL")
    assertEquals(Evaluation.postJoinStatus("FULL", n, false, false), Evaluation.ManifestRequired)
    // H20 Q3: PARTIAL needs a verified label manifest too.
    assertEquals(Evaluation.postJoinStatus("FULL", n, true, false), Evaluation.ManifestRequired)
    assertEquals(
      Evaluation.postJoinStatus("PARTIAL", n - 1, true, false),
      Evaluation.ManifestRequired
    )
    assertEquals(Evaluation.postJoinStatus("PARTIAL", 0, true, true), "BLOCKED")
    assertEquals(Evaluation.postJoinStatus("BLOCKED", n, true, true), "BLOCKED")
  }

  test("item 4: rows keep the test split only; dev, UNSURE and undecided items are excluded") {
    val xs = Vector(
      labeled("test", "researcher|probabilistic:ACCEPTED", "a", "MATCH"),
      labeled("test", "researcher|probabilistic:ACCEPTED", "b", "UNSURE"),
      labeled("test", "work|exact-id:ACCEPTED", "c", "NON_MATCH"),
      labeled("dev", "researcher|probabilistic:ACCEPTED", "d", "MATCH")
    )
    val ds = Map(
      "mc1:a" -> SyntheticQueueFixtures
        .decision("a-a", "a-b", "path:probabilistic", MatchOutcome.Accepted, 0.9),
      "mc1:d" -> SyntheticQueueFixtures.decision(
        "d-a",
        "d-b",
        "path:probabilistic",
        MatchOutcome.Rejected,
        0.1
      )
    )
    val b = Evaluation.rows(
      xs,
      ds,
      Vector(Cell("researcher|probabilistic:ACCEPTED", ReviewQueue.Bands(3), 5, 3))
    )
    assertEquals(b.rows.map(_.itemId), Vector("a"))
    assertEquals(b.rows.head.weight, 5.0)
    assertEquals((b.devExcluded, b.unsureExcluded, b.noDecision), (1, 1, 1))
  }

  test("item 4: kind comes from the stratum or sw1 ids; path from rulesFired in order") {
    val d =
      SyntheticQueueFixtures.decision("sw1:a", "sw1:b", "path:exact-id", MatchOutcome.Accepted, 1.0)
    assertEquals(Evaluation.kindOf("work|exact-id:ACCEPTED", None), "work")
    assertEquals(Evaluation.kindOf(ReviewQueue.HardWorkTitleDoi, None), "work")
    assertEquals(Evaluation.kindOf(ReviewQueue.HardCrossSource, Some(d)), "researcher")
    assertEquals(Evaluation.kindOf(ReviewQueue.Fill, Some(d)), "work")
    assertEquals(Evaluation.pathOf(d), "exact-id")
    assertEquals(
      Evaluation.pathOf(d.copy(rulesFired = Vector("path:exact-id", "path:llm-adjudicated"))),
      "llm-adjudicated"
    )
    // MINOR-4: no recognised path rule is `unknown`, never `probabilistic`.
    assertEquals(Evaluation.pathOf(d.copy(rulesFired = Vector("x"))), Evaluation.UnknownPath)
    assertEquals(Evaluation.pathOf(d.copy(rulesFired = Vector.empty)), Evaluation.UnknownPath)
    assertEquals(
      Evaluation.pathOf(d.copy(rulesFired = Vector("path:probabilistic"))),
      "probabilistic"
    )
  }

  // --- the report on a synthetic queue ---------------------------------------------------------

  private def synthetic(root: Path, includeDev: Boolean): (SealedQueue, ujson.Obj) = {
    val e = env(root)
    val q = right(readSealedTrusting(e.sealedDir))
    // Test items get the same SYNTHETIC labels with or without dev labels; dev labels are inverted.
    val (dev, test) = q.items.partition(_.split == "dev")
    val devRows = alternating(dev.map(_.itemId)).map(r =>
      r.updated(1, if (r(1) == "MATCH") "NON_MATCH" else "MATCH")
    )
    val ls = labelSet(
      alternating(test.map(_.itemId)) ++ (if (includeDev) devRows else Vector.empty)
    )
    val labeledItems = right(Evaluation.joinLabels(ls, q))
    val res = right(QueueRun.readResolution(e.run, HadoopRun))
    (q, right(Evaluation.report(q, ls, labeledItems, res, "FULL")))
  }

  tmp.test("item 4: per-kind and per-path groups partition the pooled test rows") { root =>
    val (_, rep) = synthetic(root, includeDev = false)
    val pooled = rep("pooled")("sample")("n").num
    assert(pooled >= 200, s"pooled $pooled")
    val kinds = Evaluation.Kinds.map(k => rep("byKind")(k)("sample")("n").num)
    assert(kinds.forall(_ > 0), kinds)
    assertEquals(kinds.sum, pooled)
    assertEquals(Evaluation.Paths.map(p => rep("byPath")(p)("sample")("n").num).sum, pooled)
    assertEquals(rep("byKindPath").obj.values.map(_("sample")("n").num).sum, pooled)
    assert(rep("byPath")("exact-id")("sample")("n").num > 0)
    assertEquals(rep("byStratum").obj.values.map(_("n").num).sum, pooled)
  }

  tmp.test("item 4: dev labels never change the test metrics; they are counted as excluded") {
    root =>
      val (_, testOnly) = synthetic(root.resolve("a"), includeDev = false)
      val (q, withDev) = synthetic(root.resolve("b"), includeDev = true)
      assertEquals(withDev("pooled"), testOnly("pooled"))
      assertEquals(withDev("exclusions")("devLabels").num, q.items.count(_.split == "dev").toDouble)
      assertEquals(testOnly("exclusions")("devLabels").num, 0.0)
      assert(withDev("split").str.contains("never mixed"))
  }

  tmp.test("MAJOR-1: the report records cell weights from the rows used and labels figures") {
    root =>
      val (q, rep) = synthetic(root, includeDev = false)
      val cells = rep("cells").arr.toVector
      assertEquals(cells.size, q.cells.size)
      cells.foreach { c =>
        val used = c("rowsUsed").num
        if (used > 0) assertEqualsDouble(c("weight").num, c("available").num / used, Eps)
        else assertEquals(c("weight"), ujson.Null)
      }
      // The cells partition the candidates; the sealed cells are the generator's.
      assertEquals(q.cells.map(_.available).sum, env(root.resolve("x")).queue.candidates)
      val unc = rep("uncoveredCells")
      val ne = rep("notEvaluableCells")
      assertEquals(
        unc("population").num + unc("coveredPopulation").num + ne("population").num,
        q.cells.map(_.available).sum.toDouble
      )
      // H20 Q2: NOT EVALUABLE cells are exactly the band-none cells and are never uncovered.
      assertEquals(
        ne("population").num,
        q.cells.filter(_.band == ReviewQueue.NoBand).map(_.available).sum.toDouble
      )
      assert(unc("cells").arr.forall(_("band").str != ReviewQueue.NoBand))
      assert(Evaluation.markdown(rep).contains("NOT EVALUABLE cells"))
      assertEquals(rep("notes")("sample").str, Evaluation.SampleNote)
      val wn = rep("notes")("weighted").str
      assert(wn.contains("approximate") && wn.contains("not an unbiased"), wn)
      assert(!wn.contains("inclusion-weighted"), wn)
      assertEquals(
        rep("pooled")("weighted")("countsNote").str,
        Evaluation.UnweightedCountsNote
      )
      val md = Evaluation.markdown(rep)
      assert(md.contains("not a population estimate"), md)
  }

  tmp.test("item 4: a foreign resolution run ID or changed decision parts are refusals") { root =>
    val e = env(root)
    val q = right(readSealedTrusting(e.sealedDir))
    val res = right(QueueRun.readResolution(e.run, HadoopRun))
    val ls = labelSet(Vector.empty)
    val a = Evaluation.report(q, ls, Vector.empty, res.copy(runId = "other"), "FULL")
    assert(a.left.exists(_.contains("is not the queue's run")), a)
    val b =
      Evaluation.report(q, ls, Vector.empty, res.copy(partSha256 = Vector("x" -> "y")), "FULL")
    assert(b.left.exists(_.contains("differ from the sha256s sealed")), b)
  }
}
