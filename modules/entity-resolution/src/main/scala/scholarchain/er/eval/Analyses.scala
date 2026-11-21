package scholarchain.er.eval

import scholarchain.core.model.{MatchDecision, MatchOutcome}
import scholarchain.er.cluster.ClusterPolicy
import scholarchain.er.decision.Pipeline
import scholarchain.er.scoring.{ScoringPolicy, Thresholds}

/**
 * The evaluation analyses of work order ER-E2b (ER.md sections 16.7-16.10): threshold sensitivity
 * on the dev split, error analysis on the reported split, the recall caveat and the threats to
 * validity. Report only: nothing here changes a policy value, a threshold, the scoring, the queue
 * selection or [[Evaluation.MinTestRows]].
 */
object Analyses {

  // --- 1. threshold sensitivity (dev split only) ------------------------------------------------

  /** The accept thresholds of the grid. */
  val AcceptGrid: Vector[Double] = Vector(0.5, 0.6, 0.7, 0.8, 0.9, 0.95, 0.99)

  /** The reject thresholds of the grid; a pair is kept only when reject <= accept. */
  val RejectGrid: Vector[Double] = Vector(0.05, 0.1, 0.2, 0.3, 0.4, 0.5)

  final case class Pair(accept: Double, reject: Double)

  /** One grid point: the (accept, reject) pair applied to each kind. */
  final case class GridPoint(researcher: Pair, work: Pair) {
    def of(kind: String): Pair = if (kind == "work") work else researcher
  }

  /** The frozen policy's own point (its accept and reject per kind). */
  def frozenPoint(p: ScoringPolicy): GridPoint =
    GridPoint(
      Pair(p.researcher.thresholds.accept, p.researcher.thresholds.reject),
      Pair(p.work.thresholds.accept, p.work.thresholds.reject)
    )

  /**
   * The grid: every uniform pair (the same accept and reject for both kinds) from [[AcceptGrid]]
   * and [[RejectGrid]] with reject <= accept, plus the frozen policy's point when it is not one of
   * them.
   */
  def grid(p: ScoringPolicy): Vector[GridPoint] = {
    val uniform = for {
      a <- AcceptGrid
      r <- RejectGrid if r <= a
    } yield GridPoint(Pair(a, r), Pair(a, r))
    val f = frozenPoint(p)
    if (uniform.contains(f)) uniform else uniform :+ f
  }

  val GridDefinition: String =
    s"accept in ${AcceptGrid.mkString("{", ", ", "}")} x reject in " +
      s"${RejectGrid.mkString("{", ", ", "}")}, reject <= accept, the same pair for both kinds; " +
      "plus the frozen policy's own pair per kind when it is not on the grid"

  /**
   * Reason codes that show a cap on a stored probabilistic decision: a recomputed ACCEPTED becomes
   * UNRESOLVED, as in the pipeline. The pipeline drops cap reasons from a REJECTED decision, so a
   * stored REJECTED that a grid point would accept has an unknown cap (`capUnknownAccepts`).
   */
  val CapReasons: Set[String] = Set(
    Pipeline.Reasons.ScoreAcceptCapped,
    Pipeline.Reasons.LlmBandCapped,
    Pipeline.Reasons.SplitCaveat,
    Pipeline.Reasons.DoiVersionCaveat,
    Pipeline.Reasons.NameOnlyEvidence,
    Pipeline.Reasons.GenericWorkEvidence
  )

  /** A recomputed outcome; `capUnknown` marks a stored REJECTED that is now ACCEPTED. */
  final case class Recomputed(outcome: String, capUnknown: Boolean)

  /**
   * The prefix of the reason code that `Clusters.rewrite` adds with the confidence before the
   * rewrite (`ORIGINAL_SCORE:<s>`), derived from [[ClusterPolicy.originalScoreCode]] so the string
   * is not copied.
   */
  val OriginalScorePrefix: String = {
    val probe = 0.0
    ClusterPolicy.originalScoreCode(probe).stripSuffix(probe.toString)
  }

  /** The confidence before a cluster rewrite, from the first `ORIGINAL_SCORE:` code, if any. */
  def originalScore(d: MatchDecision): Option[Double] =
    d.reasonCodes
      .find(_.startsWith(OriginalScorePrefix))
      .flatMap(_.stripPrefix(OriginalScorePrefix).toDoubleOption)

  /**
   * True for a decision the cluster stage rewrote or refused (R-ER-E2b MAJOR-1): stored as
   * CONFLICT, carrying [[ClusterPolicy.ConflictRule]], or carrying an `ORIGINAL_SCORE:` code (its
   * `confidence` is then 1.0, not the pairwise score). Such a decision keeps its stored outcome.
   */
  def clusterRewritten(d: MatchDecision): Boolean =
    d.decision == MatchOutcome.Conflict ||
      d.rulesFired.contains(ClusterPolicy.ConflictRule) ||
      d.reasonCodes.exists(_.startsWith(OriginalScorePrefix))

  /**
   * The outcome of one decision at a grid point. Only the probabilistic path is re-thresholded,
   * from the stored score (`confidence`) with the policy's own boundary convention
   * ([[ScoringPolicy.outcome]]). Exact-ID, deterministic-bibliographic, conflict (stored CONFLICT,
   * [[ClusterPolicy.ConflictRule]] or an `ORIGINAL_SCORE:` code, [[clusterRewritten]]),
   * LLM-adjudicated and unknown-path decisions keep their stored outcome. An
   * `INSUFFICIENT_EVIDENCE` decision stays UNRESOLVED; a capped decision is never ACCEPTED.
   * **Limit:** a recomputed outcome is not run through the cluster check again, so an accept that a
   * grid point newly creates could have been refused by the cluster stage.
   */
  def recompute(d: MatchDecision, kind: String, pt: GridPoint): Recomputed =
    if (Evaluation.pathOf(d) != "probabilistic") Recomputed(d.decision.wire, false)
    else if (clusterRewritten(d)) Recomputed(d.decision.wire, false)
    else if (d.reasonCodes.contains(Pipeline.Reasons.InsufficientEvidence))
      Recomputed(d.decision.wire, false)
    else {
      val t = pt.of(kind)
      // llmBandMin = llmBandMax = reject: the band is empty, so only the accept and reject
      // boundaries matter (an in-band score is UNRESOLVED either way).
      val raw =
        ScoringPolicy.outcome(Thresholds(t.accept, t.reject, t.reject, t.reject), d.confidence)
      val o = raw.decision.wire
      if (o == "ACCEPTED" && d.reasonCodes.exists(CapReasons.contains))
        Recomputed("UNRESOLVED", false)
      else Recomputed(o, o == "ACCEPTED" && d.decision.wire == "REJECTED")
    }

  /** One evaluated row with its decision. */
  final case class Scored(row: Row, decision: MatchDecision)

  val SensitivityNote: String =
    "dev split only: test-split rows never enter this section. Only probabilistic-path decisions " +
      "are re-thresholded, from their stored scores; exact-ID, deterministic-bibliographic, " +
      "conflict (stored CONFLICT, the cluster-conflict rule or an ORIGINAL_SCORE code), " +
      "LLM-adjudicated and unknown-path decisions keep their stored outcome. Limit: recomputed " +
      "outcomes are not run through the cluster check again, so an accept that a grid point " +
      "newly creates could have been refused by the cluster stage. Same " +
      "weighting (dev rows per cell: w_c = available_c / m_c) and Wilson method as the main " +
      "report. Report only: no policy value or threshold is changed; choosing a threshold from " +
      "this section would be tuning on the dev split and needs a new policy version"

  /** The dev rows re-thresholded at one point. */
  def at(dev: Vector[Scored], pt: GridPoint): Vector[(Row, Recomputed)] =
    dev.map(s => s.row -> recompute(s.decision, s.row.kind, pt))

  /**
   * The sensitivity section over `dev` (dev-split rows only; the caller builds them with
   * [[Evaluation.rowsFor]] on the dev split). Not computed when `dev` is empty.
   */
  def sensitivity(dev: Vector[Scored], policy: ScoringPolicy): ujson.Obj = {
    val f = frozenPoint(policy)
    val base = ujson.Obj(
      "split" -> "dev",
      "note" -> SensitivityNote,
      "grid" -> GridDefinition,
      "policyVersion" -> policy.version,
      "policyDigest" -> ScoringPolicy.digest(policy),
      "frozen" -> pointJson(f)
    )
    if (dev.isEmpty) {
      base("computed") = false
      base("reason") =
        "not computed: no evaluated dev rows (no dev labels with an eligible decision); no figure " +
          "is reported"
      base
    } else {
      val prob = dev.count(s => Evaluation.pathOf(s.decision) == "probabilistic")
      val frozenMismatch = at(dev, f).count((r, x) => x.outcome != r.outcome)
      base("computed") = true
      base("devRows") = dev.size
      base("probabilisticDevRows") = prob
      base("otherPolicyVersionRows") = dev.count(_.decision.policyVersion != policy.version)
      base("frozenNotReproduced") = frozenMismatch
      base("devAtStoredOutcomes") = Evaluation.both(dev.map(_.row))
      base("points") = ujson.Arr.from(grid(policy).map { pt =>
        val xs = at(dev, pt)
        val o = pointJson(pt)
        o("frozenPolicy") = pt == f
        o("changedFromStored") = xs.count((r, x) => x.outcome != r.outcome)
        o("capUnknownAccepts") = xs.count(_._2.capUnknown)
        o("metrics") = Evaluation.both(xs.map((r, x) => r.copy(outcome = x.outcome)))
        o
      })
      base
    }
  }

  private def pointJson(pt: GridPoint): ujson.Obj = ujson.Obj(
    "researcher" -> ujson.Obj("accept" -> pt.researcher.accept, "reject" -> pt.researcher.reject),
    "work" -> ujson.Obj("accept" -> pt.work.accept, "reject" -> pt.work.reject)
  )

  // --- 2. error analysis (reported split, frozen policy) ----------------------------------------

  /** The number of false positives and false negatives listed per kind. */
  val ErrorListCap: Int = 10

  def isFalsePositive(r: Row): Boolean = r.outcome == "ACCEPTED" && r.label == "NON_MATCH"

  /** A false negative: a MATCH not ACCEPTED (UNRESOLVED and CONFLICT included, as in recall). */
  def isFalseNegative(r: Row): Boolean = r.label == "MATCH" && r.outcome != "ACCEPTED"

  def fewerNote(n: Int): String =
    if (n < ErrorListCap) s"fewer than $ErrorListCap available: $n"
    else s"the first $ErrorListCap of $n, by item ID"

  private def entry(s: Scored, item: Option[SealedItem]): ujson.Value = {
    val o = ujson.Obj(
      "itemId" -> s.row.itemId,
      "stratum" -> s.row.stratum,
      "path" -> s.row.path,
      "outcome" -> s.row.outcome,
      "score" -> s.decision.confidence,
      "reasonCodes" -> ujson.Arr.from(s.decision.reasonCodes.map(ujson.Str(_))),
      "decisionId" -> s.decision.decisionId,
      "policyVersion" -> s.decision.policyVersion,
      "candidateSourceRecordIds" ->
        ujson.Arr.from(item.toVector.flatMap(_.sourceRecordIds).map(ujson.Str(_))),
      "decisionSourceRecordIds" ->
        ujson.Arr.from(s.decision.provenance.sourceRecordIds.map(ujson.Str(_)))
    )
    // NIT-3: `score` stays as stored; a cluster-rewritten decision also shows its original score.
    originalScore(s.decision).foreach(v => o("originalScore") = v)
    o
  }

  /**
   * The error analysis over the reported (test) rows at the frozen policy (the stored outcomes):
   * per kind, the false positives and false negatives in item-ID order, at most [[ErrorListCap]]
   * each, with their evidence. Not computed when there is no row.
   */
  def errors(rows: Vector[Scored], items: Map[String, SealedItem]): ujson.Obj =
    if (rows.isEmpty)
      ujson.Obj(
        "split" -> "test",
        "computed" -> false,
        "reason" -> "not computed: no evaluated test rows; no error is listed"
      )
    else {
      def list(xs: Vector[Scored]): ujson.Value = {
        val sorted = xs.sortBy(_.row.itemId)
        ujson.Obj(
          "total" -> sorted.size,
          "listed" -> math.min(sorted.size, ErrorListCap),
          "note" -> fewerNote(sorted.size),
          "items" -> ujson.Arr.from(
            sorted.take(ErrorListCap).map(s => entry(s, items.get(s.row.itemId)))
          )
        )
      }
      ujson.Obj(
        "split" -> "test",
        "computed" -> true,
        "policy" -> "frozen: the stored outcomes of the resolution run",
        "order" -> "item ID",
        "cap" -> ErrorListCap,
        "byKind" -> ujson.Obj.from(Evaluation.Kinds.map { k =>
          val ks = rows.filter(_.row.kind == k)
          k -> (ujson.Obj(
            "falsePositives" -> list(ks.filter(s => isFalsePositive(s.row))),
            "falseNegatives" -> list(ks.filter(s => isFalseNegative(s.row)))
          ): ujson.Value)
        })
      )
    }

  // --- 3. recall caveat (constant text; source HP5) ---------------------------------------------

  val HP5Source: String =
    "docs/agent-runs/phase-05/HP5-report-and-verification.md (\"Blocking and recall bound\", " +
      "\"Consequences for Phase 5\")"

  /** NOT_EMITTED pairs and pairs implied in oversize blocks, per candidate kind (HP5). */
  val NotEmitted: Vector[(String, Int, Int)] =
    Vector(("MENTION_MENTION", 39271, 42424), ("WORK_WORK", 62327, 63356))

  def recallCaveat: ujson.Obj = ujson.Obj(
    "candidateLevelRecall" ->
      ("every recall figure in this report is candidate-level: it is measured over sampled " +
        "candidates that blocking generated, and says nothing about pairs blocking never emitted"),
    "blockingLoss" -> ujson.Obj(
      "source" -> HP5Source,
      "note" -> ("NOT_EMITTED pairs in oversize blocks: an upper bound on recall lost to " +
        "blocking in those blocks (constant text from HP5, not computed here)"),
      "notEmitted" -> ujson.Obj.from(
        NotEmitted.map((k, n, of) =>
          k -> (ujson
            .Obj("notEmittedPairs" -> n, "impliedPairsInOversizeBlocks" -> of): ujson.Value)
        )
      )
    ),
    "unmeasurable" ->
      ("pairs never generated as candidates cannot be measured by this gold set: the queue samples " +
        "candidates only. Same-person pairs split across level-1 refine groups (for example " +
        "different given-name forms) are a further, unmeasured loss (HP5)")
  )

  // --- 4. threats to validity (fixed section) ---------------------------------------------------

  val Threats: Vector[(String, String)] = Vector(
    "cohortBias" -> ("all 18 oversize mention blocks are East Asian surname-plus-initial keys " +
      "(HP5; R-DS1 F2): blocking loss and errors may concentrate in that cohort"),
    "singleLabeler" -> ("one human labels the gold set: no inter-annotator agreement is " +
      "measured, and labeler error is not estimated"),
    "dblpSuffixCircularity" -> ("DBLP homonym suffixes (for example `Wei Wang 0001`) are DBLP's " +
      "own disambiguation; a label that copies the suffix grades the pipeline against DBLP, not " +
      "against the evidence (LABELING.md A4, approved H24)"),
    "labelerBlinding" -> ("H24 A10: a single labeler; blinding is by protocol only (nothing " +
      "enforces it), and the labeler has read reports that describe the strata"),
    "workCellSize" -> ("H24 A11: work cells hold 1 to 5 items each, so work per-path intervals " +
      "are very wide and indicative only"),
    "unverifiedTitleSearch" -> ("the 12 OpenAlex title-search works for DBLP records without a " +
      "DOI are unverified first hits (DS1); pairs involving them may be wrong at the source"),
    "llmPathNotExercised" -> ("the LLM adjudication path ran live once, bounded and targeted " +
      "(H30, H31): only the 17-item LLM band of the t360 base run, one model and prompt version " +
      "(er-adjudication-prompt-v1, er-eval-compat-v3); its per-path rows rest on very few labeled " +
      "test items, so they are indicative only and not evidence of its quality in general"),
    "estimatorAssumptions" -> ("the weighted estimator rests on PROPOSED assumptions: " +
      "sampling-hash order stands in for random selection, labels and test membership are " +
      "missing at random within each cell, Kish n_eff with Wilson is approximate, and uncovered " +
      "and NOT EVALUABLE cells are excluded"),
    "goldSetSize" -> (s"the gold set needs ${Evaluation.MinTestRows} evaluated test rows " +
      "(README.md:464, :1230); a 168-pair exception is unverified (H19, H20) and is not applied")
  )

  def threatsJson: ujson.Obj = ujson.Obj.from(Threats.map((k, v) => k -> ujson.Str(v)))
}
