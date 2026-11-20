package scholarchain.er.eval

import java.io.{ByteArrayOutputStream, PrintStream}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*
import scala.util.Using

import scholarchain.er.eval.synthetic.SyntheticEvalFixtures.*
import scholarchain.er.review.ReviewQueue

/**
 * Work order ER-E2a item 5: the runner `EvaluateRun`, its exit codes, the empty-labels refusal and
 * the output refusals. SYNTHETIC queue and SYNTHETIC labels in temporary directories only.
 */
class EvaluateRunSuite extends munit.FunSuite {

  private val tmp = FunFixture[Path](
    setup = _ => Files.createTempDirectory("er-e2a-synthetic-run-"),
    teardown = dir =>
      Using.resource(Files.walk(dir))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  )

  private def exec(as: Seq[String]): (Int, String, String) = {
    val (o, e) = (new ByteArrayOutputStream, new ByteArrayOutputStream)
    val code = Using.resources(
      new PrintStream(o, true, StandardCharsets.UTF_8),
      new PrintStream(e, true, StandardCharsets.UTF_8)
    )((po, pe) => EvaluateRun.execute(as, po, pe))
    (code, o.toString(StandardCharsets.UTF_8), e.toString(StandardCharsets.UTF_8))
  }

  /** The hash the human records at hand-out (H19 Q4); zeros when there is no manifest. */
  private def shaOf(sealedDir: Path): String = {
    val m = sealedDir.resolve(Evaluation.QueueManifestFile)
    if (Files.isRegularFile(m)) Labels.sha256Hex(Files.readAllBytes(m)) else "0" * 64
  }

  private def args(sealedDir: Path, labels: Path, run: Path, out: Path): Seq[String] =
    Seq(
      "--sealed",
      sealedDir.toString,
      EvaluateRun.QueueShaFlag,
      shaOf(sealedDir),
      "--labels",
      labels.toString,
      "--resolution-run",
      run.toString,
      "--output",
      out.toString
    )

  /** The labels directory of these tests: a synthetic name, never a `labels` path. */
  private def labelDir(root: Path): Path = Files.createDirectories(root.resolve("synthetic-lab"))

  tmp.test("item 5: exit 2 on a missing, unknown or repeated flag") { root =>
    val a = args(root, root, root, root.resolve("o"))
    assertEquals(exec(a.take(6))._1, EvaluateRun.ExitUsage)
    assertEquals(exec(a ++ Seq("--extra", "x"))._1, EvaluateRun.ExitUsage)
    assertEquals(exec(a ++ Seq("--output", "y"))._1, EvaluateRun.ExitUsage)
    assertEquals(exec(a ++ Seq("--partial", "--partial"))._1, EvaluateRun.ExitUsage)
    assertEquals(EvaluateRun.parseArgs(a :+ "--partial").map(_.partial), Right(true))
  }

  tmp.test("item 5: an empty labels directory prints BLOCKED ON HUMAN LABELING, exit 4") { root =>
    val e = env(root)
    val labels = labelDir(root)
    val out = root.resolve("out")
    val (code, stdout, stderr) = exec(args(e.sealedDir, labels, e.run, out))
    assertEquals(code, EvaluateRun.ExitBlocked, stderr)
    assert(stdout.startsWith("BLOCKED ON HUMAN LABELING: labels total=0 dev=0 test=0"), stdout)
    assert(stdout.contains("qualifying-test(non-UNSURE)=0 required=200"), stdout)
    assert(!Files.exists(out), "nothing is written when blocked")
    assertEquals(snapshot(labels).size, 1)
  }

  tmp.test("item 5: exit 3 for a labels output, an output inside the labels dir, non-empty") {
    root =>
      val labels = labelDir(root)
      val missing = root.resolve("no-such-sealed")
      val (c1, _, e1) = exec(args(missing, labels, missing, root.resolve("gold-set/labels/out")))
      assertEquals(c1, EvaluateRun.ExitOutput, e1)
      assert(!Files.exists(root.resolve("gold-set")))
      val (c2, _, e2) = exec(args(missing, labels, missing, labels.resolve("out")))
      assertEquals(c2, EvaluateRun.ExitOutput, e2)
      assert(e2.contains("inside the labels directory"), e2)
      val full = Files.createDirectories(root.resolve("full"))
      writeText(full.resolve("x"), "x")
      val (c3, _, e3) = exec(args(missing, labels, missing, full))
      assertEquals(c3, EvaluateRun.ExitOutput, e3)
      assert(e3.contains("not an empty directory"), e3)
      assertEquals(snapshot(labels).size, 1)
  }

  tmp.test("item 5: exit 1 on a tampered sealed queue; nothing is written") { root =>
    val e = env(root)
    Files.writeString(e.sealedDir.resolve("strata.jsonl"), "{}\n")
    val (code, _, stderr) = exec(args(e.sealedDir, labelDir(root), e.run, root.resolve("out")))
    assertEquals(code, EvaluateRun.ExitInput, stderr)
    assert(!Files.exists(root.resolve("out")))
  }

  tmp.test("item 5: below 200 test labels exit 4 without --partial and 5 with it") { root =>
    val e = env(root)
    val labels = labelDir(root)
    val ids = e.queue.items.filter(_.split == "test").take(10).map(_.itemId)
    writeText(labels.resolve("synthetic.csv"), csv(alternating(ids)))
    labelManifest(labels) // H20 Q3: PARTIAL needs a valid label manifest too
    val before = snapshot(labels)
    val a = args(e.sealedDir, labels, e.run, root.resolve("out"))
    val (c4, o4, _) = exec(a)
    assertEquals(c4, EvaluateRun.ExitBlocked)
    assert(o4.contains("qualifying-test(non-UNSURE)=10"), o4)
    assert(!Files.exists(root.resolve("out")))
    val (c5, o5, e5) = exec(a :+ "--partial")
    assertEquals(c5, EvaluateRun.ExitPartial, e5)
    assert(o5.contains("PARTIAL"), o5)
    val json = ujson.read(Files.readString(root.resolve("out/evaluation.json")))
    assertEquals(json("status").str, "PARTIAL")
    assertEquals(json("counts")("qualifyingTest").num, 10.0)
    assert(Files.readString(root.resolve("out/evaluation.md")).contains("**PARTIAL:**"))
    assertEquals(snapshot(labels), before)
  }

  tmp.test("item 5: a FULL synthetic evaluation exits 0 and leaves the labels unchanged") { root =>
    val e = env(root)
    assert(e.queue.testItems >= 200, s"synthetic queue has ${e.queue.testItems} test items")
    val labels = labelDir(root)
    val ids = e.queue.items.map(_.itemId)
    val (x, y) = ids.splitAt(ids.size / 2)
    writeText(labels.resolve("a.csv"), csv(alternating(x)))
    writeText(labels.resolve("b.csv"), csv(alternating(y)))
    labelManifest(labels)
    val before = snapshot(labels)
    val out = root.resolve("out")
    val (code, stdout, stderr) = exec(args(e.sealedDir, labels, e.run, out))
    assertEquals(code, EvaluateRun.ExitWritten, stderr)
    assert(stdout.contains("FULL"), stdout)
    val json = ujson.read(Files.readString(out.resolve("evaluation.json")))
    assertEquals(json("evaluationVersion").str, Evaluation.Version)
    assertEquals(json("inputs")("labelFilesSha256").obj.keySet.toSet, Set("a.csv", "b.csv"))
    assertEquals(json("pooled")("sample")("n").num, e.queue.testItems.toDouble)
    assertEquals(snapshot(labels), before)
    assertEquals(
      Using.resource(Files.list(out))(_.iterator().asScala.map(_.getFileName.toString).toSet),
      Set("evaluation.json", "evaluation.md")
    )
  }

  // --- ER-E2aR ---------------------------------------------------------------------------------

  private def withSha(a: Seq[String], sha: String): Seq[String] =
    a.updated(a.indexOf(EvaluateRun.QueueShaFlag) + 1, sha)

  tmp.test("Q4: a missing or malformed queue-manifest sha256 is usage (2); a mismatch is 1") {
    root =>
      val e = env(root)
      val labels = labelDir(root)
      val out = root.resolve("out")
      val a = args(e.sealedDir, labels, e.run, out)
      val i = a.indexOf(EvaluateRun.QueueShaFlag)
      assertEquals(exec(a.patch(i, Nil, 2))._1, EvaluateRun.ExitUsage)
      assertEquals(exec(withSha(a, e.queueSha.toUpperCase))._1, EvaluateRun.ExitUsage)
      assertEquals(exec(withSha(a, e.queueSha.take(63)))._1, EvaluateRun.ExitUsage)
      val (c, _, err) = exec(withSha(a, "f" * 64))
      assertEquals(c, EvaluateRun.ExitInput, err)
      assert(err.contains(EvaluateRun.QueueShaFlag), err)
      assert(!Files.exists(out))
  }

  private def fullLabels(root: Path, e: Env): Path = {
    val labels = labelDir(root)
    writeText(labels.resolve("a.csv"), csv(alternating(e.queue.items.map(_.itemId))))
    labels
  }

  tmp.test("H20 Q3: without a label manifest FULL and --partial are both refused (exit 1)") {
    root =>
      val e = env(root)
      val labels = fullLabels(root, e)
      val out = root.resolve("out")
      val (c1, _, e1) = exec(args(e.sealedDir, labels, e.run, out))
      assertEquals(c1, EvaluateRun.ExitInput, e1)
      assert(e1.contains(Labels.ManifestFile), e1)
      assert(!Files.exists(out))
      val (c5, _, e5) = exec(args(e.sealedDir, labels, e.run, out) :+ "--partial")
      assertEquals(c5, EvaluateRun.ExitInput, e5)
      assert(e5.contains(Labels.ManifestFile), e5)
      assert(!Files.exists(out), "nothing is written")
  }

  tmp.test("H20 Q3: --partial below 200 labels with a missing manifest is exit 1, no output") {
    root =>
      val e = env(root)
      val labels = labelDir(root)
      val ids = e.queue.items.filter(_.split == "test").take(10).map(_.itemId)
      writeText(labels.resolve("synthetic.csv"), csv(alternating(ids)))
      val before = snapshot(labels)
      val out = root.resolve("out")
      val (c, _, err) = exec(args(e.sealedDir, labels, e.run, out) :+ "--partial")
      assertEquals(c, EvaluateRun.ExitInput, err)
      assert(err.contains(Labels.ManifestFile), err)
      assert(!Files.exists(out))
      assertEquals(snapshot(labels), before)
  }

  tmp.test("Q3: an invalid or mismatched label manifest is exit 1; nothing is written") { root =>
    val e = env(root)
    val labels = fullLabels(root, e)
    val out = root.resolve("out")
    writeText(labels.resolve(Labels.ManifestFile), "not json")
    val (c1, _, e1) = exec(args(e.sealedDir, labels, e.run, out) :+ "--partial")
    assertEquals(c1, EvaluateRun.ExitInput, e1)
    labelManifest(labels)
    writeText(labels.resolve("a.csv"), csv(alternating(e.queue.items.map(_.itemId)).reverse))
    val (c2, _, e2) = exec(args(e.sealedDir, labels, e.run, out))
    assertEquals(c2, EvaluateRun.ExitInput, e2)
    assert(e2.contains("mismatch"), e2)
    assert(!Files.exists(out))
  }

  tmp.test("MINOR-1: 200 labels but fewer than 200 rows after the join: exit 4, or 5 --partial") {
    root =>
      // SYNTHETIC: every third decision is dropped, so some sealed items have no decision.
      val e = env(root, i => i % 3 != 0)
      val decided = ReviewQueue.join(World.index, e.decisions).fold(m => fail(m), _.keySet)
      val (dec, undec) =
        e.queue.items.filter(_.split == "test").partition(i => decided.contains(i.candidateId))
      assert(undec.nonEmpty && dec.size + undec.size >= 200, s"${dec.size} ${undec.size}")
      val pick = (undec ++ dec).take(200).map(_.itemId)
      val labels = labelDir(root)
      writeText(labels.resolve("a.csv"), csv(alternating(pick)))
      labelManifest(labels)
      val out = root.resolve("out")
      val (c4, o4, e4) = exec(args(e.sealedDir, labels, e.run, out))
      assertEquals(c4, EvaluateRun.ExitBlocked, e4)
      assert(o4.contains("qualifying-test(non-UNSURE)=200"), o4)
      assert(o4.contains("evaluated-test-rows=") && o4.contains("required-rows=200"), o4)
      assert(!Files.exists(out))
      val (c5, _, e5) = exec(args(e.sealedDir, labels, e.run, out) :+ "--partial")
      assertEquals(c5, EvaluateRun.ExitPartial, e5)
      val json = ujson.read(Files.readString(out.resolve("evaluation.json")))
      assert(json("evaluatedTestRows").num < 200, json("evaluatedTestRows").toString)
      // NIT-B: undecided items sit in NOT EVALUABLE cells and are counted apart.
      // NIT-2 (R-ER-E2b): each counter is pinned to its exact expected count, computed from the
      // picked items: band `none` is a NOT EVALUABLE cell; otherwise no joined decision counts as
      // without decision.
      val picked = (undec ++ dec).take(200)
      val expNotEvaluable = picked.count(_.band == ReviewQueue.NoBand)
      val expNoDecision =
        picked.count(i => i.band != ReviewQueue.NoBand && !decided.contains(i.candidateId))
      assert(expNoDecision + expNotEvaluable > 0, s"$expNoDecision $expNotEvaluable")
      val ex = json("exclusions")
      assertEquals(
        (ex("testLabelsWithoutDecision").num.toInt, ex("testLabelsInNotEvaluableCells").num.toInt),
        (expNoDecision, expNotEvaluable)
      )
      // ER-E2b: with test labels only, no dev figure is fabricated.
      assertEquals(json("thresholdSensitivity")("computed").bool, false)
      assert(json("errorAnalysis")("computed").bool)
  }

  tmp.test("MINOR-1: exactly 200 evaluated rows with a label manifest is FULL (exit 0)") { root =>
    val e = env(root)
    val pick = e.queue.items.filter(_.split == "test").take(200).map(_.itemId)
    val labels = labelDir(root)
    writeText(labels.resolve("a.csv"), csv(alternating(pick)))
    labelManifest(labels)
    val out = root.resolve("out")
    val (c, _, err) = exec(args(e.sealedDir, labels, e.run, out))
    assertEquals(c, EvaluateRun.ExitWritten, err)
    val json = ujson.read(Files.readString(out.resolve("evaluation.json")))
    assertEquals(json("status").str, "FULL")
    assertEquals(json("evaluatedTestRows").num, 200.0)
    assertEquals(json("labelManifest").str, Evaluation.manifestNote(true))
  }

  tmp.test("MINOR-2: an output reached through a link into the labels directory is exit 3") {
    root =>
      val labels = labelDir(root)
      val alias = Files.createSymbolicLink(root.resolve("alias"), labels)
      val missing = root.resolve("no-such-sealed")
      val (c, _, err) = exec(args(missing, labels, missing, alias.resolve("out")))
      assertEquals(c, EvaluateRun.ExitOutput, err)
      assert(err.contains("inside the labels directory"), err)
      assertEquals(snapshot(labels).size, 1)
  }

  // --- ER-G1 item 3: er-eval-compat-v1 (PROPOSED); SYNTHETIC runs only ------------------------

  private type MD = scholarchain.core.model.MatchDecision
  private type RM = scholarchain.core.model.RunManifest
  private val AdjRun = "er-synthetic-run-adjudicated"
  private val llm: MD => MD = d => d.copy(rulesFired = d.rulesFired :+ "path:llm-adjudicated")

  /** The SYNTHETIC env of the compatibility tests: decisions cite their `mc1:` candidates. */
  private def cenv(root: Path): Env = env(root, citeCandidates = true)

  /** The `QueueLlmBandList` selection of the synthetic queue and base run (ER-G2, HQ4). */
  private def selection(e: Env): Vector[String] =
    Compatibility
      .recomputedList(
        readSealedTrusting(e.sealedDir).fold(m => throw new AssertionError(m), identity),
        e.decisions
      )
      .fold(m => throw new AssertionError(m), identity)

  /**
   * A SYNTHETIC adjudicated copy of the base run, in its own directory, with its own run ID (ER-G2,
   * HQ1): the decision of the first selected candidate is changed by `target` (an LLM adjudication
   * by default), `extra` untargeted decisions get `path:llm-adjudicated` too, and `edit` may change
   * the decisions further. The manifest records `mode`, the list sha256 and the
   * `adjudication.base-run` record (or `baseRecord`), then `manifest` may change it. Returns the
   * run directory and the list file (the full selection, or `listText`).
   */
  private def adjudicated(
      root: Path,
      e: Env,
      mode: String = "replay",
      extra: Int = 0,
      listSha: Option[String] = None,
      target: MD => MD = llm,
      runId: String = AdjRun,
      baseRecord: Option[String] = None,
      listText: Option[String] = None,
      edit: Vector[MD] => Vector[MD] = identity,
      manifest: RM => RM = identity
  ): (Path, Path) = {
    val sel = selection(e)
    assert(sel.nonEmpty, "the synthetic queue has LLM-eligible sendable items")
    val cites = (d: MD, ids: Set[String]) => d.provenance.sourceRecordIds.exists(ids.contains)
    val isTarget = (d: MD) => cites(d, Set(sel.head))
    assert(e.decisions.count(isTarget) == 1, "one decision per targeted candidate")
    val others =
      e.decisions.filterNot(cites(_, sel.toSet)).take(extra).map(_.decisionId).toSet
    val ds = edit(
      e.decisions.map(d =>
        if (isTarget(d)) target(d) else if (others.contains(d.decisionId)) llm(d) else d
      )
    )
    val dir = Files.createTempDirectory(root, "adj-")
    val list = writeText(dir.resolve("list.txt"), listText.getOrElse(sel.mkString("\n") + "\n"))
    val run = resolutionRun(dir.resolve("run"), ds, runId)
    val base = scholarchain.er.review.QueueRun
      .readResolution(e.run, HadoopRun)
      .fold(m => throw new AssertionError(m), identity)
    val mf = run.resolve("run-manifest.json")
    val m = upickle.default.read[RM](Files.readString(mf).strip())
    val params = m.parameters ++ Map(
      "adjudication.mode" -> mode,
      "adjudication.input.adjudicate-only-sha256" ->
        listSha.getOrElse(Labels.sha256Hex(Files.readAllBytes(list))),
      Compatibility.BaseRunParameter -> baseRecord.getOrElse(
        scholarchain.er.ResolveRun.baseRunRecord(base.runId, base.partSha256)
      )
    )
    Files.writeString(mf, upickle.default.write(manifest(m.copy(parameters = params))) + "\n")
    (run, list)
  }

  private def compatArgs(e: Env, labels: Path, run: Path, list: Path, out: Path): Seq[String] =
    args(e.sealedDir, labels, run, out) ++
      Seq(EvaluateRun.BaseRunFlag, e.run.toString, EvaluateRun.AdjudicateOnlyFlag, list.toString)

  /** Runs EvaluateRun on an adjudicated copy; exit code, stderr and the compatibility record. */
  private def evalCompat(
      root: Path,
      e: Env,
      labels: Path,
      run: Path,
      list: Path
  ): (Int, String, Option[ujson.Value]) = {
    val out = Files.createTempDirectory(root, "eval-").resolve("out")
    val (c, _, err) = exec(compatArgs(e, labels, run, list, out))
    val f = out.resolve("evaluation.json")
    val comp =
      Option.when(Files.exists(f))(ujson.read(Files.readString(f))("inputs")("compatibility"))
    (c, err, comp)
  }

  private def labelled(root: Path, e: Env): Path = {
    val labels = fullLabels(root, e)
    labelManifest(labels)
    labels
  }

  private def refusedWith(root: Path, e: Env, labels: Path, rl: (Path, Path), needle: String) = {
    val (c, err, comp) = evalCompat(root, e, labels, rl._1, rl._2)
    assertEquals(c, EvaluateRun.ExitInput, err)
    assert(err.contains(needle), s"expected '$needle' in: $err")
    assert(comp.isEmpty, "nothing is written")
  }

  tmp.test("ER-G2 compat: an adjudicated run with its own run ID passes, recorded (v2)") { root =>
    val e = cenv(root)
    val labels = labelled(root, e)
    val (run, list) = adjudicated(root, e)
    // Without the rule a run with another run ID is refused, as before.
    val (c0, _, e0) = exec(args(e.sealedDir, labels, run, root.resolve("o0")))
    assertEquals(c0, EvaluateRun.ExitInput, e0)
    assert(e0.contains("is not the queue's run"), e0)
    val (c, err, comp) = evalCompat(root, e, labels, run, list)
    assertEquals(c, EvaluateRun.ExitWritten, err)
    val r = comp.get
    // ER-G3: the rule is v3; a v2 case behaves the same (no recomputation for a synthetic run
    // without entity outputs and without an unexplained change; nothing is cluster-caused).
    assert(r("rule").str.startsWith("er-eval-compat-v3"), r.toString)
    assertEquals(r("clusterCaused")("count").num, 0.0)
    assertEquals(r("recomputation")("performed").bool, false)
    assertEquals((r("changedDecisions").num, r("llmAdjudicated").num), (1.0, 1.0))
    assertEquals(r("listed").num.toInt, selection(e).size)
    assertEquals(r("adjudicatedRunId").str, AdjRun)
    assertEquals(r("fallback")("count").num, 0.0)
    assertEquals(r("adjudicationMode").str, "replay")
    assert(r("listEqualsRecomputedSelection").bool)
  }

  tmp.test("ER-I1 MINOR-N1: an undeclared cluster-stage file forces the recomputation") { root =>
    val e = cenv(root)
    val labels = labelled(root, e)
    val (run, list) = adjudicated(root, e)
    assert(!Compatibility.hasClusterOutputFiles(run), "fixture: no cluster-stage file")
    // The v2 pass case above, plus one cluster-stage output that the manifest does not declare.
    Files.writeString(run.resolve(scholarchain.er.ResolveRun.ClusterReportFile), "{}\n")
    val m = upickle.default.read[RM](Files.readString(run.resolve("run-manifest.json")).strip())
    assert(!Compatibility.declaresClusterOutputs(m), "fixture: nothing declared")
    assert(Compatibility.hasClusterOutputFiles(run))
    refusedWith(root, e, labels, (run, list), "deterministic cluster recomputation")
  }

  tmp.test("ER-G2 MINOR-1: a targeted fallback (keepUnresolved) passes and is recorded apart") {
    root =>
      val e = cenv(root)
      val labels = labelled(root, e)
      Compatibility.FallbackCodes.foreach { code =>
        val fb: MD => MD = d => d.copy(reasonCodes = (d.reasonCodes :+ code).distinct)
        val (run, list) = adjudicated(root, e, target = fb)
        val (c, err, comp) = evalCompat(root, e, labels, run, list)
        assertEquals(c, EvaluateRun.ExitWritten, s"$code: $err")
        val r = comp.get
        assertEquals((r("fallback")("count").num, r("llmAdjudicated").num), (1.0, 0.0))
        assertEquals(r("fallback")("reportedAs").str, "UNRESOLVED")
        assertEquals(r("fallback")("decisions")(0)("code").str, code)
      }
      // Any other change to the targeted pair is refused: a fallback plus a changed confidence,
      // LLM_DISABLED (never a result), or a fallback code on a decision outside the list.
      val (fbBad, lBad) = adjudicated(
        root,
        e,
        target = d => d.copy(reasonCodes = d.reasonCodes :+ "LLM_INVALID_OUTPUT", confidence = 0.99)
      )
      refusedWith(root, e, labels, (fbBad, lBad), "other than by an LLM adjudication or a fallback")
      refusedWith(
        root,
        e,
        labels,
        adjudicated(root, e, target = d => d.copy(reasonCodes = d.reasonCodes :+ "LLM_DISABLED")),
        "other than by an LLM adjudication or a fallback"
      )
  }

  tmp.test("ER-G2 HQ1: the base-run record must name the sealed base run; same run ID refused") {
    root =>
      val e = cenv(root)
      val labels = labelled(root, e)
      refusedWith(root, e, labels, adjudicated(root, e, runId = RunId), "its own run ID")
      refusedWith(
        root,
        e,
        labels,
        adjudicated(root, e, baseRecord = Some(ResolveRunRecord.other)),
        "base-run record"
      )
      refusedWith(
        root,
        e,
        labels,
        adjudicated(
          root,
          e,
          manifest = m => m.copy(parameters = m.parameters - "adjudication.base-run")
        ),
        "base-run record"
      )
      val (okRun, okList) = adjudicated(root, e)
      val (c, err, _) = evalCompat(root, e, labels, okRun, okList)
      assertEquals(c, EvaluateRun.ExitWritten, err)
  }

  private object ResolveRunRecord {
    def other: String = scholarchain.er.ResolveRun.baseRunRecord(RunId, Vector(PartRel -> "0" * 64))
  }

  tmp.test("ER-G2 HQ4: a hand-modified list is refused even when the manifest records it") { root =>
    val e = cenv(root)
    val labels = labelled(root, e)
    val sel = selection(e)
    assert(sel.size >= 2, sel.toString)
    // A subset (the targeted ID only), with its own sha256 recorded in the manifest.
    refusedWith(
      root,
      e,
      labels,
      adjudicated(root, e, listText = Some(sel.head + "\n")),
      "QueueLlmBandList selection"
    )
    // A superset with another sendable-looking candidate ID.
    val extraId = e.queue.items.map(_.candidateId).filterNot(sel.contains).min
    refusedWith(
      root,
      e,
      labels,
      adjudicated(root, e, listText = Some((sel :+ extraId).sorted.mkString("\n") + "\n")),
      "QueueLlmBandList selection"
    )
  }

  tmp.test("ER-G2 NIT-2: disabled mode, other inputs, parent run, parameters, policy, md1 set") {
    root =>
      val e = cenv(root)
      val labels = labelled(root, e)
      refusedWith(root, e, labels, adjudicated(root, e, mode = "disabled"), "never evaluated")
      refusedWith(root, e, labels, adjudicated(root, e, mode = "fake"), "never evaluated")
      val differs = "differs from the base run in its Hadoop run, inputs, policy or parameters"
      refusedWith(
        root,
        e,
        labels,
        adjudicated(
          root,
          e,
          manifest = m =>
            m.copy(inputs =
              Vector(
                scholarchain.core.model.RunInput(
                  scholarchain.core.model.SourceType.Dblp,
                  "synthetic-other",
                  "file:///synthetic/other"
                )
              )
            )
        ),
        differs
      )
      refusedWith(
        root,
        e,
        labels,
        adjudicated(
          root,
          e,
          manifest = m => m.copy(parentRunIds = m.parentRunIds :+ "synthetic-x")
        ),
        differs
      )
      refusedWith(
        root,
        e,
        labels,
        adjudicated(
          root,
          e,
          manifest = m => m.copy(parameters = m.parameters + ("policy.digest" -> "x"))
        ),
        differs
      )
      refusedWith(
        root,
        e,
        labels,
        adjudicated(
          root,
          e,
          manifest = m => m.copy(policyVersions = m.policyVersions + ("scoring" -> "x"))
        ),
        differs
      )
      // The run-ID argument and the output root are set aside (HQ1).
      val (ok, okList) = adjudicated(
        root,
        e,
        manifest = m =>
          m.copy(parameters =
            m.parameters ++ Map("arg.run-id" -> AdjRun, "arg.output-root" -> "/o")
          )
      )
      assertEquals(evalCompat(root, e, labels, ok, okList)._1, EvaluateRun.ExitWritten)
      // A different md1 set: one decision dropped, or one decision ID changed.
      refusedWith(root, e, labels, adjudicated(root, e, edit = _.drop(1)), "same decisions")
      refusedWith(
        root,
        e,
        labels,
        adjudicated(
          root,
          e,
          edit = ds => ds.updated(ds.size - 1, ds.last.copy(decisionId = "md-synthetic:changed"))
        ),
        "same md1 decision IDs"
      )
  }

  tmp.test("ER-G1 compat: refused for a change outside the list, a fake mode, or another list") {
    root =>
      val e = cenv(root)
      val labels = labelled(root, e)
      refusedWith(root, e, labels, adjudicated(root, e, extra = 1), "outside the adjudicate-only")
      refusedWith(root, e, labels, adjudicated(root, e, mode = "fake"), "never evaluated")
      refusedWith(
        root,
        e,
        labels,
        adjudicated(root, e, mode = "live", listSha = Some("0" * 64)),
        "not the one the run manifest records"
      )
      // The base run must be the sealed run: an adjudicated run given as the base is refused.
      val (r1, _) = adjudicated(root, e)
      val (r4, l4) = adjudicated(root, e, mode = "live")
      val out = root.resolve("o-base")
      val a = args(e.sealedDir, labels, r4, out) ++
        Seq(EvaluateRun.BaseRunFlag, r1.toString, EvaluateRun.AdjudicateOnlyFlag, l4.toString)
      val (c, _, err) = exec(a)
      assertEquals(c, EvaluateRun.ExitInput, err)
      assert(err.contains("not the sealed run"), err)
  }

  tmp.test("ER-G3 MINOR-A: a fake- model ID or modelVersion is refused even as replay or live") {
    root =>
      val e = cenv(root)
      val labels = labelled(root, e)
      Vector("replay", "live").foreach { mode =>
        refusedWith(
          root,
          e,
          labels,
          adjudicated(
            root,
            e,
            mode = mode,
            manifest = m =>
              m.copy(parameters = m.parameters + ("adjudication.model-id" -> "fake-abstain-v1"))
          ),
          "MINOR-A"
        )
        refusedWith(
          root,
          e,
          labels,
          adjudicated(
            root,
            e,
            mode = mode,
            target = d => llm(d).copy(modelVersion = Some("FAKE-abstain-v1@prompt"))
          ),
          "MINOR-A"
        )
      }
      // A non-fake model ID passes.
      val (ok, okList) = adjudicated(
        root,
        e,
        manifest =
          m => m.copy(parameters = m.parameters + ("adjudication.model-id" -> "synthetic-model"))
      )
      assertEquals(evalCompat(root, e, labels, ok, okList)._1, EvaluateRun.ExitWritten)
  }

  tmp.test("ER-G3 NIT-3: a targeted LLM decision may differ only in the toDecision fields") {
    root =>
      val e = cenv(root)
      val labels = labelled(root, e)
      val needle = "other than by an LLM adjudication or a fallback"
      refusedWith(
        root,
        e,
        labels,
        adjudicated(root, e, target = d => llm(d).copy(features = d.features + ("x" -> 0.5))),
        needle
      )
      refusedWith(
        root,
        e,
        labels,
        adjudicated(root, e, target = d => llm(d).copy(decidedAt = "2030-01-01T00:00:00Z")),
        needle
      )
      // The toDecision fields themselves may change.
      val (ok, okList) = adjudicated(
        root,
        e,
        target = d =>
          llm(d).copy(
            decision = scholarchain.core.model.MatchOutcome.Accepted,
            confidence = 0.42,
            reasonCodes = Vector("LLM_ACCEPT"),
            modelVersion = Some("synthetic-model@prompt")
          )
      )
      assertEquals(evalCompat(root, e, labels, ok, okList)._1, EvaluateRun.ExitWritten)
      val b = e.decisions.head
      assert(Compatibility.isLlmChange(b, llm(b).copy(confidence = 0.1)))
      assert(!Compatibility.isLlmChange(b, b.copy(confidence = 0.1)), "needs the LLM path")
      assert(!Compatibility.isLlmChange(b, llm(b).copy(targetId = "x")))
      assert(
        !Compatibility.isLlmChange(b, llm(b).copy(provenance = b.provenance.copy(snapshot = "x")))
      )
  }

  tmp.test(
    "ER-G3 NIT-1: the harness copy refuses a labels segment, the repository, an existing path"
  ) { root =>
    val repo = Files.createDirectories(root.resolve("synthetic-repo"))
    val ok = CompatibilityHarness.safeCopyTarget(root.resolve("copy"), Some(repo))
    assertEquals(ok, Right(root.resolve("copy").toAbsolutePath.normalize))
    Vector("labels", "LABELS", "Labels").foreach { seg =>
      assert(CompatibilityHarness.safeCopyTarget(root.resolve(seg).resolve("c"), Some(repo)).isLeft)
    }
    assert(CompatibilityHarness.safeCopyTarget(repo.resolve("c"), Some(repo)).isLeft)
    val alias = Files.createSymbolicLink(root.resolve("alias"), repo)
    assert(CompatibilityHarness.safeCopyTarget(alias.resolve("c"), Some(repo)).isLeft)
    assert(CompatibilityHarness.safeCopyTarget(repo, Some(repo)).isLeft)
    assert(CompatibilityHarness.safeCopyTarget(root.resolve("copy"), None).isLeft)
    assert(CompatibilityHarness.safeCopyTarget(root, Some(repo)).isLeft, "exists")
  }

  tmp.test("ER-G1 compat: the two flags go together; empty labels still exit 4 first") { root =>
    val e = cenv(root)
    val (run, list) = adjudicated(root, e)
    val a = args(e.sealedDir, labelDir(root), run, root.resolve("out"))
    assertEquals(exec(a ++ Seq(EvaluateRun.BaseRunFlag, e.run.toString))._1, EvaluateRun.ExitUsage)
    assertEquals(exec(a ++ Seq(EvaluateRun.AdjudicateOnlyFlag, list.toString))._1, 2)
    val (c, o, _) = exec(compatArgs(e, labelDir(root), run, list, root.resolve("out")))
    assertEquals(c, EvaluateRun.ExitBlocked)
    assert(o.startsWith("BLOCKED ON HUMAN LABELING"), o)
  }
}
