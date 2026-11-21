package scholarchain.er.eval.synthetic

import java.nio.file.{Files, Path}

import scala.util.Using

import scholarchain.core.model.{MatchDecision, MatchOutcome}
import scholarchain.er.cluster.{ClusterPolicy, ClusterRefusal, Clusters}
import scholarchain.er.decision.Pipeline
import scholarchain.er.eval.*
import scholarchain.er.review.{QueueRun, ReviewQueue}
import scholarchain.er.review.synthetic.SyntheticQueueFixtures
import scholarchain.er.scoring.ScoringPolicy
import scholarchain.er.eval.synthetic.SyntheticEvalFixtures.*

/**
 * Work order ER-E2b: threshold sensitivity, error analysis, recall caveat, threats to validity and
 * NIT-B. SYNTHETIC rows, decisions and labels only, in memory or in temporary directories; never
 * gold labels and never reported as results.
 */
class AnalysesSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-e2b-synthetic-analyses-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private val Eps = 1e-9
  private val V1 = ScoringPolicy.V1

  private def right[A](e: Either[String, A]): A = e.fold(m => fail(m), identity)

  private def dec(
      id: String,
      path: String,
      o: MatchOutcome,
      score: Double,
      reasons: Vector[String] = Vector.empty
  ): MatchDecision =
    SyntheticQueueFixtures.decision(s"$id-a", s"$id-b", path, o, score, reasons)

  private def scored(
      id: String,
      label: String,
      d: MatchDecision,
      kind: String = "researcher"
  ): Analyses.Scored =
    Analyses.Scored(
      Row(id, "s", kind, Evaluation.pathOf(d), d.decision.wire, label, 1.0, ReviewQueue.Bands(0)),
      d
    )

  private val P = "path:probabilistic"

  /** SYNTHETIC dev rows whose stored outcomes follow er-v1 (accept 0.95, reject 0.2). */
  private val hand: Vector[Analyses.Scored] = Vector(
    scored("a", "MATCH", dec("a", P, MatchOutcome.Accepted, 0.97)),
    scored("b", "MATCH", dec("b", P, MatchOutcome.Unresolved, 0.85)),
    scored("c", "NON_MATCH", dec("c", P, MatchOutcome.Unresolved, 0.6)),
    scored("d", "NON_MATCH", dec("d", P, MatchOutcome.Unresolved, 0.25)),
    scored("e", "NON_MATCH", dec("e", P, MatchOutcome.Rejected, 0.1)),
    scored("f", "MATCH", dec("f", "path:exact-id", MatchOutcome.Accepted, 1.0)),
    scored(
      "g",
      "NON_MATCH",
      dec("g", P, MatchOutcome.Unresolved, 0.96, Vector(Pipeline.Reasons.ScoreAcceptCapped))
    ),
    scored(
      "h",
      "MATCH",
      dec("h", P, MatchOutcome.Unresolved, 0.99, Vector(Pipeline.Reasons.InsufficientEvidence))
    )
  )

  private def point(s: ujson.Value, a: Double, r: Double): ujson.Value =
    s("points").arr
      .find(p => p("researcher")("accept").num == a && p("researcher")("reject").num == r)
      .getOrElse(fail(s"no grid point $a/$r"))

  private def sample(p: ujson.Value, k: String): Double = p("metrics")("sample")(k)("value").num

  test("item 1: the grid holds the frozen pair; the grid recomputation matches hand counts") {
    val g = Analyses.grid(V1)
    assertEquals(g.size, 42)
    assert(g.contains(Analyses.frozenPoint(V1)))
    val s = Analyses.sensitivity(hand, V1)
    assert(s("computed").bool)
    assertEquals(s("split").str, "dev")
    assertEquals(s("points").arr.count(_("frozenPolicy").bool), 1)
    // (0.8, 0.3): b becomes ACCEPTED, d REJECTED; g stays capped, h insufficient, f exact.
    val p = point(s, 0.8, 0.3)
    assertEquals(p("changedFromStored").num, 2.0)
    assertEqualsDouble(sample(p, "precision"), 1.0, Eps) // a, b, f all MATCH
    assertEqualsDouble(sample(p, "recall"), 3.0 / 4.0, Eps) // a, b, f of a, b, f, h
    assertEqualsDouble(sample(p, "coverage"), 5.0 / 8.0, Eps) // a, b, d, e, f
    assertEqualsDouble(sample(p, "unresolvedRate"), 3.0 / 8.0, Eps) // c, g, h
    // (0.5, 0.05): c becomes ACCEPTED (NON_MATCH), e UNRESOLVED.
    val q = point(s, 0.5, 0.05)
    assertEquals(q("changedFromStored").num, 3.0)
    assertEqualsDouble(sample(q, "precision"), 3.0 / 4.0, Eps)
    assertEqualsDouble(sample(q, "unresolvedRate"), 4.0 / 8.0, Eps) // d, e, g, h
    // A capped decision is never ACCEPTED; a non-probabilistic one keeps its outcome.
    val low = Analyses.GridPoint(Analyses.Pair(0.05, 0.05), Analyses.Pair(0.05, 0.05))
    assertEquals(Analyses.recompute(hand(6).decision, "researcher", low).outcome, "UNRESOLVED")
    assertEquals(Analyses.recompute(hand(7).decision, "researcher", low).outcome, "UNRESOLVED")
    val rej = dec("x", "path:exact-id", MatchOutcome.Rejected, 0.0)
    assertEquals(Analyses.recompute(rej, "researcher", low).outcome, "REJECTED")
    // A stored REJECTED that a point accepts has an unknown cap and is flagged.
    assertEquals(
      Analyses.recompute(hand(4).decision, "researcher", low),
      Analyses.Recomputed("ACCEPTED", true)
    )
  }

  test("item 1: the frozen-policy point equals the dev figures at the stored outcomes") {
    val s = Analyses.sensitivity(hand, V1)
    assertEquals(s("frozenNotReproduced").num, 0.0)
    val f = s("points").arr.find(_("frozenPolicy").bool).get
    assertEquals(f("changedFromStored").num, 0.0)
    assertEquals(f("metrics"), s("devAtStoredOutcomes"))
    assertEquals(f("metrics"), Evaluation.both(hand.map(_.row)))
  }

  test("item 1: no dev rows means no figure, stated plainly") {
    val s = Analyses.sensitivity(Vector.empty, V1)
    assertEquals(s("computed").bool, false)
    assert(s("reason").str.startsWith("not computed"), s("reason").str)
    assert(!s.obj.contains("points"))
    val e = Analyses.errors(Vector.empty, Map.empty)
    assertEquals(e("computed").bool, false)
  }

  test("item 2: FP and FN lists are capped, in item-ID order, deterministic, with evidence") {
    val fps = (0 until 12).map(i =>
      scored(f"fp$i%02d", "NON_MATCH", dec(f"fp$i%02d", P, MatchOutcome.Accepted, 0.97))
    )
    val fns = (0 until 3).map(i =>
      scored(f"fn$i%02d", "MATCH", dec(f"fn$i%02d", P, MatchOutcome.Unresolved, 0.5))
    )
    val tn = scored("tn", "NON_MATCH", dec("tn", P, MatchOutcome.Rejected, 0.1))
    val xs = (fps ++ fns :+ tn).toVector
    val items = xs
      .map(s =>
        s.row.itemId -> SealedItem(
          s.row.itemId,
          s"mc1:${s.row.itemId}",
          "test",
          "s",
          Vector(s"${s.row.itemId}-a", s"${s.row.itemId}-b")
        )
      )
      .toMap
    val e = Analyses.errors(xs.reverse, items)
    assertEquals(e, Analyses.errors(xs, items))
    val r = e("byKind")("researcher")
    val fp = r("falsePositives")
    assertEquals(fp("total").num, 12.0)
    assertEquals(fp("listed").num, 10.0)
    assertEquals(fp("note").str, "the first 10 of 12, by item ID")
    assertEquals(
      fp("items").arr.map(_("itemId").str).toVector,
      (0 until 10).map(i => f"fp$i%02d").toVector
    )
    val fn = r("falseNegatives")
    assertEquals(fn("note").str, "fewer than 10 available: 3")
    val first = fn("items")(0)
    assertEquals(
      first("candidateSourceRecordIds").arr.map(_.str).toVector,
      Vector("fn00-a", "fn00-b")
    )
    assertEquals(first("path").str, "probabilistic")
    assertEqualsDouble(first("score").num, 0.5, Eps)
    assert(first.obj.contains("reasonCodes") && first.obj.contains("decisionSourceRecordIds"))
    assertEquals(
      e("byKind")("work")("falsePositives")("note").str,
      "fewer than 10 available: 0"
    )
  }

  test("NIT-B: labeled test items of NOT EVALUABLE cells are counted apart") {
    val none = Cell("researcher|undecided", ReviewQueue.NoBand, 40, 3)
    val cells = Vector(Cell("s", "b0", 5, 2), none)
    val xs = Vector(
      labeled("test", "s", "a", "MATCH", "b0"),
      labeled("test", "s", "n", "MATCH", "b0"),
      labeled("test", "researcher|undecided", "u", "MATCH", ReviewQueue.NoBand)
    )
    val d = Map("mc1:a" -> dec("a", P, MatchOutcome.Accepted, 0.97))
    val b =
      Evaluation.rows(xs, d ++ Map("mc1:u" -> dec("u", P, MatchOutcome.Accepted, 0.97)), cells)
    assertEquals((b.noDecision, b.notEvaluableLabels), (1, 1))
  }

  // --- R-ER-E2b MAJOR-1 and NIT-3: cluster-rewritten decisions ---------------------------------

  /**
   * SYNTHETIC: a `path:probabilistic` ACCEPTED decision at score 0.97, rewritten by the real
   * [[scholarchain.er.cluster.Clusters.rewrite]] (CONFLICT, confidence 1.0, ConflictRule,
   * `ORIGINAL_SCORE:0.97`). The base record is a core-valid exact-ID decision from the shared test
   * fixtures with its path entry and score replaced, so the rewrite's core validation passes.
   */
  private lazy val rewritten: MatchDecision = {
    import scholarchain.er.Fixtures
    import scholarchain.er.decision.{DecisionContext, ExactDecisions}
    import scholarchain.er.exact.{ConflictReport, ExactNamespace, IdentifierSet}
    val c = Fixtures.MentionCandidate
    val ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
    val l = IdentifierSet.of(ExactNamespace.Orcid -> Fixtures.OrcidA)
    val r = IdentifierSet.of(ExactNamespace.Orcid -> s"https://orcid.org/${Fixtures.OrcidA}")
    val exact = Fixtures.right(ExactDecisions.decide(c, l, r, ConflictReport.empty, ctx))._2.get
    val accepted = exact.copy(
      rulesFired = exact.rulesFired.map(x => if (x == "path:exact-id") P else x),
      confidence = 0.97
    )
    assertEquals(accepted.decision, MatchOutcome.Accepted)
    right(
      Clusters.rewrite(
        accepted,
        ClusterRefusal(accepted.decisionId, Vector(ClusterPolicy.ConflictCode), Vector(c.leftId))
      )
    )
  }

  private val lowPoint = Analyses.GridPoint(Analyses.Pair(0.05, 0.05), Analyses.Pair(0.05, 0.05))

  test("MAJOR-1: a cluster-rewritten probabilistic CONFLICT keeps CONFLICT at every point") {
    val d = rewritten
    // The shape Clusters.rewrite produces.
    assertEquals(d.decision, MatchOutcome.Conflict)
    assertEquals(Evaluation.pathOf(d), "probabilistic")
    assertEqualsDouble(d.confidence, 1.0, Eps)
    assert(d.rulesFired.contains(ClusterPolicy.ConflictRule), d.rulesFired.toString)
    assert(d.reasonCodes.contains(ClusterPolicy.originalScoreCode(0.97)), d.reasonCodes.toString)
    assertEquals(Analyses.OriginalScorePrefix, "ORIGINAL_SCORE:")
    assertEquals(Analyses.originalScore(d), Some(0.97))
    assert(Analyses.clusterRewritten(d))
    val frozen = Analyses.frozenPoint(V1)
    assertEquals(
      Analyses.recompute(d, "researcher", frozen),
      Analyses.Recomputed("CONFLICT", false)
    )
    assertEquals(
      Analyses.recompute(d, "researcher", lowPoint),
      Analyses.Recomputed("CONFLICT", false)
    )
    Analyses
      .grid(V1)
      .foreach(pt =>
        assertEquals(Analyses.recompute(d, "researcher", pt).outcome, "CONFLICT", pt.toString)
      )
  }

  test("MAJOR-1: each of the three markers alone keeps the stored outcome") {
    // SYNTHETIC mirrors: stored CONFLICT only; ConflictRule only; ORIGINAL_SCORE only.
    val conflictOnly = dec("k1", P, MatchOutcome.Conflict, 0.97)
    val ruleOnly = {
      val x = dec("k2", P, MatchOutcome.Unresolved, 1.0)
      x.copy(rulesFired = x.rulesFired :+ ClusterPolicy.ConflictRule)
    }
    val scoreOnly =
      dec("k3", P, MatchOutcome.Unresolved, 1.0, Vector(ClusterPolicy.originalScoreCode(0.6)))
    val frozen = Analyses.frozenPoint(V1)
    Vector(conflictOnly, ruleOnly, scoreOnly).foreach { d =>
      assert(Analyses.clusterRewritten(d), d.decisionId)
      Vector(frozen, lowPoint).foreach(pt =>
        assertEquals(Analyses.recompute(d, "researcher", pt).outcome, d.decision.wire, d.decisionId)
      )
    }
    assertEquals(Analyses.originalScore(scoreOnly), Some(0.6))
    assert(!Analyses.clusterRewritten(hand(0).decision))
  }

  test("MAJOR-1: with a cluster CONFLICT dev row the frozen point still reproduces the stored") {
    val withConflict = hand :+ scored("i", "MATCH", rewritten)
    val s = Analyses.sensitivity(withConflict, V1)
    assertEquals(s("frozenNotReproduced").num, 0.0)
    val f = s("points").arr.find(_("frozenPolicy").bool).get
    assertEquals(f("changedFromStored").num, 0.0)
    assertEquals(f("metrics"), s("devAtStoredOutcomes"))
    // At the lowest point the conflict is not counted as an accept: the same changes as before.
    assertEquals(point(s, 0.5, 0.05)("changedFromStored").num, 3.0)
    assert(s("note").str.contains("not run through the cluster check again"), s("note").str)
  }

  test("NIT-3: an error item shows originalScore when ORIGINAL_SCORE is present; score as stored") {
    val fn = scored("fn-conflict", "MATCH", rewritten)
    val plain = scored("fn-plain", "MATCH", dec("fn-plain", P, MatchOutcome.Unresolved, 0.5))
    val e = Analyses.errors(Vector(fn, plain), Map.empty)
    val items = e("byKind")("researcher")("falseNegatives")("items").arr
    val byId = items.map(i => i("itemId").str -> i).toMap
    val c = byId("fn-conflict")
    assertEquals(c("outcome").str, "CONFLICT")
    assertEqualsDouble(c("score").num, 1.0, Eps)
    assertEqualsDouble(c("originalScore").num, 0.97, Eps)
    assert(!byId("fn-plain").obj.contains("originalScore"))
    assertEqualsDouble(byId("fn-plain")("score").num, 0.5, Eps)
  }

  // --- the report on the synthetic queue -------------------------------------------------------

  private def labelSet(rows: Vector[Vector[String]]): LabelSet =
    LabelSet(
      rows.zipWithIndex.map((r, i) => Label(r(0), r(1), r(2), r(3), r(4), "synthetic.csv", i + 2)),
      0,
      Vector.empty,
      false
    )

  private def flip(r: Vector[String]): Vector[String] =
    r.updated(1, if (r(1) == "MATCH") "NON_MATCH" else "MATCH")

  /** The report over SYNTHETIC alternating labels; `edit` changes the label rows first. */
  private def report(
      root: Path,
      edit: Vector[Vector[String]] => Vector[Vector[String]]
  ): ujson.Obj = {
    val e = env(root)
    val q = right(readSealedTrusting(e.sealedDir))
    val ls = labelSet(edit(alternating(q.items.map(_.itemId))))
    val res = right(QueueRun.readResolution(e.run, HadoopRun))
    right(Evaluation.report(q, ls, right(Evaluation.joinLabels(ls, q)), res, "FULL"))
  }

  tmp.test("item 1: a test-split label change never changes the sensitivity; a dev one does") {
    root =>
      val q = right(readSealedTrusting(env(root.resolve("q")).sealedDir))
      val base = report(root.resolve("a"), identity)
      val s = base("thresholdSensitivity")
      assert(s("computed").bool, "the synthetic queue must give dev rows")
      val testRow = base("errorAnalysis")("byKind").obj.values
        .flatMap(k => k("falsePositives")("items").arr ++ k("falseNegatives")("items").arr)
        .head("itemId")
        .str
      assertEquals(q.items.find(_.itemId == testRow).map(_.split), Some("test"))
      val t = report(root.resolve("b"), _.map(r => if (r(0) == testRow) flip(r) else r))
      assertNotEquals(t("pooled"), base("pooled")) // the flip mattered to the test metrics
      assertEquals(t("thresholdSensitivity"), s)
      // Positive control: flipping every dev label changes the sensitivity.
      val dev = q.items.filter(_.split == "dev").map(_.itemId).toSet
      val d = report(root.resolve("c"), _.map(r => if (dev.contains(r(0))) flip(r) else r))
      assertNotEquals(d("thresholdSensitivity"), s)
      assertEquals(d("pooled"), base("pooled"))
  }

  tmp.test("items 3-4: recall caveat and threats sections are in the JSON and the Markdown") {
    root =>
      val rep = report(root, identity)
      val c = rep("recallCaveat")
      val mm = c("blockingLoss")("notEmitted")("MENTION_MENTION")
      assertEquals(
        (mm("notEmittedPairs").num, mm("impliedPairsInOversizeBlocks").num),
        (39271.0, 42424.0)
      )
      val ww = c("blockingLoss")("notEmitted")("WORK_WORK")
      assertEquals(
        (ww("notEmittedPairs").num, ww("impliedPairsInOversizeBlocks").num),
        (62327.0, 63356.0)
      )
      assert(c("blockingLoss")("source").str.contains("HP5-report-and-verification.md"))
      assert(c("unmeasurable").str.contains("cannot be measured by this gold set"))
      assertEquals(
        rep("threatsToValidity").obj.keySet.toSet,
        Set(
          "cohortBias",
          "singleLabeler",
          "dblpSuffixCircularity",
          "labelerBlinding",
          "workCellSize",
          "unverifiedTitleSearch",
          "llmPathNotExercised",
          "estimatorAssumptions",
          "goldSetSize"
        )
      )
      assert(rep("threatsToValidity")("goldSetSize").str.contains("168-pair"))
      // ER-G4 MINOR-3: A4 is approved (no PROPOSED), and A10 and A11 are stated.
      val th = rep("threatsToValidity")
      assert(!th("dblpSuffixCircularity").str.contains("PROPOSED"))
      assert(th("labelerBlinding").str.contains("A10"))
      assert(th("labelerBlinding").str.contains("blinding is by protocol only"))
      assert(th("labelerBlinding").str.contains("describe the strata"))
      assert(th("workCellSize").str.contains("A11"))
      assert(th("workCellSize").str.contains("1 to 5 items"))
      // ER-K1 item 2: the LLM threat reflects the bounded live run (H30, H31), not DP-3.
      assert(th("llmPathNotExercised").str.contains("ran live once"))
      assert(th("llmPathNotExercised").str.contains("H31"))
      assert(th("llmPathNotExercised").str.contains("indicative only"))
      assert(th("llmPathNotExercised").str.contains("er-eval-compat-v3"))
      assert(!th("llmPathNotExercised").str.contains("pending"))
      assert(!th("llmPathNotExercised").str.contains("DP-3"))
      val md = Evaluation.markdown(rep)
      Vector(
        "## Threshold sensitivity (dev split only)",
        "**frozen**",
        "## Error analysis (test split, frozen policy)",
        "## Recall caveat",
        "MENTION_MENTION: NOT_EMITTED 39271 of 42424",
        "WORK_WORK: NOT_EMITTED 62327 of 63356",
        "## Threats to validity",
        "**cohortBias:**"
      ).foreach(t => assert(md.contains(t), t))
      assert(rep("exclusions").obj.contains("testLabelsInNotEvaluableCells"))
  }
}
