package scholarchain.er.eval

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.util.Try

import scholarchain.core.model.MatchDecision
import scholarchain.er.review.{QueueRun, ReviewQueue}
import scholarchain.er.scoring.ScoringPolicy

/**
 * One item of the sealed queue (`sealed/strata.jsonl`), as read by the evaluation. `stratum` is the
 * sampling reason (a quota stratum or `fill`); `primary` and `band` name its weighting cell (H20
 * Q1).
 */
final case class SealedItem(
    itemId: String,
    candidateId: String,
    split: String,
    stratum: String,
    sourceRecordIds: Vector[String],
    band: String = ReviewQueue.NoBand,
    primary: String = ""
) {
  def cell: (String, String) = (primary, band)
}

/**
 * One weighting cell of the sealed manifest (`cells`): a (primary stratum, band) pair (H20 Q1). A
 * cell of band [[ReviewQueue.NoBand]] has no eligible decision and is NOT EVALUABLE (H20 Q2).
 */
final case class Cell(stratum: String, band: String, available: Int, sampled: Int) {
  def key: (String, String) = (stratum, band)
  def evaluable: Boolean = band != ReviewQueue.NoBand
}

/**
 * The sealed queue: its items, the descriptive `available` and `sampled` counts of every stratum,
 * the sampling cells (the weighting design), and the inputs the queue was generated from.
 */
final case class SealedQueue(
    items: Vector[SealedItem],
    strata: Vector[(String, Int, Int)],
    hadoopRun: String,
    resolutionRunId: String,
    partSha256: Map[String, String],
    cells: Vector[Cell] = Vector.empty
)

/** A label joined to its sealed item. */
final case class LabeledItem(item: SealedItem, label: Label)

/** The label counts printed by the refusal and recorded in every report. */
final case class Counts(
    total: Int,
    dev: Int,
    test: Int,
    matches: Int,
    nonMatches: Int,
    unsure: Int,
    blankRows: Int,
    qualifyingTest: Int
) {
  def render: String =
    s"labels total=$total dev=$dev test=$test MATCH=$matches NON_MATCH=$nonMatches " +
      s"UNSURE=$unsure blankRows=$blankRows qualifying-test(non-UNSURE)=$qualifyingTest " +
      s"required=${Evaluation.MinTestLabels}"

  def json: ujson.Obj = ujson.Obj(
    "total" -> total,
    "dev" -> dev,
    "test" -> test,
    "MATCH" -> matches,
    "NON_MATCH" -> nonMatches,
    "UNSURE" -> unsure,
    "blankRows" -> blankRows,
    "qualifyingTest" -> qualifyingTest,
    "required" -> Evaluation.MinTestLabels
  )
}

/** One evaluated test item: label, outcome, kind, path, cell weight and cell band. */
final case class Row(
    itemId: String,
    stratum: String,
    kind: String,
    path: String,
    outcome: String,
    label: String,
    weight: Double,
    band: String = ReviewQueue.NoBand
)

final case class Interval(low: Double, high: Double)

/**
 * A (weighted) rate: `numerator` and `denominator` are weight sums (counts when every weight is 1),
 * `nEff` the Kish effective sample size, `interval` Wilson 95% at (value, nEff).
 */
final case class Rate(
    numerator: Double,
    denominator: Double,
    value: Option[Double],
    nEff: Double,
    interval: Option[Interval]
)

final case class Metrics(
    n: Int,
    confusion: Vector[(String, String, Int)],
    precision: Rate,
    recall: Rate,
    f1: Option[Double],
    coverage: Rate,
    unresolvedRate: Rate,
    abstentions: Int
)

/**
 * The evaluation harness `er-eval-v1` (work order ER-E2a; ER.md section 16). It reads labels
 * read-only, joins them to the sealed queue and to one resolution run, and computes metrics on the
 * test split only. It never writes a label.
 */
object Evaluation {
  val Version: String = "er-eval-v1"

  /**
   * The minimum number of evaluated test rows for a FULL report: non-UNSURE test labels that join
   * an eligible decision (H19 Q2). Source: README.md:464 ("At least 200 manually reviewed
   * entity-match examples in the evaluation gold set") and README.md:1230 ("At least 200 manually
   * reviewed candidate pairs"); H19 Q2 applies the value to evaluated test rows after the join. Do
   * not lower it: a 168-pair exception is unverified (H19). This is the one place the value lives;
   * a later human decision changes this line only.
   */
  val MinTestRows: Int = 200

  /** The early, pre-join refusal on label counts uses the same constant. */
  val MinTestLabels: Int = MinTestRows
  val Z: Double = 1.959964
  val StrataKey: String = s"${QueueRun.SealedDir}/strata.jsonl"
  val QueueManifestFile: String = "queue-manifest.json"

  val Outcomes: Vector[String] = Vector("ACCEPTED", "REJECTED", "UNRESOLVED", "CONFLICT")
  val Kinds: Vector[String] = Vector("researcher", "work")

  /** `unknown`: a decision with no recognised `path:` rule (MINOR-4); never `probabilistic`. */
  val UnknownPath: String = "unknown"

  /**
   * ER-G3 (HQ-B): the reported path of a decision that `Compatibility` classed as cluster-caused
   * (its final form comes from the cluster stage rerun over targeted decisions); never
   * `llm-adjudicated`. Used only for runs evaluated under the compatibility rule.
   */
  val ClusterRewrittenPath: String = "cluster-rewritten"
  val Paths: Vector[String] =
    Vector(
      "exact-id",
      "deterministic-bibliographic",
      "probabilistic",
      "llm-adjudicated",
      ClusterRewrittenPath,
      UnknownPath
    )

  /** The decision IDs a compatibility record classes as cluster-caused (ER-G3). */
  def clusterCausedIds(compatibility: Option[ujson.Obj]): Set[String] =
    compatibility
      .flatMap(_.value.get("clusterCaused"))
      .flatMap(_.objOpt)
      .flatMap(_.get("decisions"))
      .flatMap(_.arrOpt)
      .map(_.flatMap(_.strOpt).toSet)
      .getOrElse(Set.empty)

  val Blocked: String = "BLOCKED ON HUMAN LABELING"

  // --- sealed queue ----------------------------------------------------------------------------

  /** Parses `strata.jsonl` and recomputes the split and item ID of every item (NIT-10). */
  def parseStrata(text: String): Either[String, Vector[SealedItem]] =
    Try(
      text.split("\n").toVector.filter(_.strip().nonEmpty).map { l =>
        val o = ujson.read(l)
        SealedItem(
          o("itemId").str,
          o("candidateId").str,
          o("split").str,
          o("stratum").str,
          o("candidateSourceRecordIds").arr.toVector.map(_.str),
          o("band").str,
          o("primary").str
        )
      }
    ).toEither.left
      .map(_ => "sealed strata.jsonl has an unreadable line")
      .flatMap { items =>
        val bad = items.filter(i =>
          ReviewQueue.splitOf(i.candidateId) != i.split ||
            ReviewQueue.itemIdOf(i.candidateId) != i.itemId
        )
        if (bad.nonEmpty)
          Left(
            "split or item ID recomputed from the candidate ID does not match strata.jsonl: " +
              bad.take(5).map(_.itemId).mkString(", ")
          )
        else if (items.map(_.itemId).distinct.size != items.size)
          Left("duplicate item IDs in strata.jsonl")
        else Right(items)
      }

  /** A lowercase sha256 hex string (64 characters). */
  def isSha256Hex(s: String): Boolean =
    s.length == 64 && s.forall(c => (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))

  /**
   * Reads a sealed directory (`strata.jsonl`, `queue-manifest.json`). First (H19 Q4), the bytes of
   * `queue-manifest.json` are read and their sha256 compared with `manifestSha256`, the hash the
   * human recorded when the queue was handed out; nothing else in the directory is read before
   * that, and the manifest is parsed from the same bytes. Refused: a manifest hash mismatch, an
   * unreadable or foreign manifest, a strata file whose sha256 differs from the manifest, a
   * recomputed split or item ID that differs, strata counts that do not fit the items, and cells
   * that do not fit the items or do not partition `candidates`.
   */
  def readSealed(dir: Path, manifestSha256: String): Either[String, SealedQueue] =
    for {
      mBytes <- Try(Files.readAllBytes(dir.resolve(QueueManifestFile))).toEither.left
        .map(_ => s"cannot read the sealed manifest $QueueManifestFile in $dir")
      got = Labels.sha256Hex(mBytes)
      _ <- Either.cond(
        got == manifestSha256,
        (),
        s"sealed $QueueManifestFile sha256 $got is not the recorded --queue-manifest-sha256 " +
          s"$manifestSha256 (H19 Q4)"
      )
      m <- Try(ujson.read(new String(mBytes, StandardCharsets.UTF_8))).toEither.left
        .map(_ => s"cannot read the sealed manifest $QueueManifestFile in $dir")
      _ <- Either.cond(
        Try(m("queueVersion").str).toOption.contains(ReviewQueue.Version),
        (),
        s"sealed manifest queueVersion is not ${ReviewQueue.Version}"
      )
      bytes <- Try(Files.readAllBytes(dir.resolve("strata.jsonl"))).toEither.left
        .map(_ => "cannot read the sealed strata.jsonl")
      _ <- Either.cond(
        Try(m("files")(StrataKey).str).toOption.contains(Labels.sha256Hex(bytes)),
        (),
        "sealed strata.jsonl does not match its sha256 in queue-manifest.json"
      )
      items <- parseStrata(new String(bytes, StandardCharsets.UTF_8))
      strata <- Try(
        m("strata").arr.toVector.map(s =>
          (s("name").str, s("available").num.toInt, s("sampled").num.toInt)
        )
      ).toEither.left.map(_ => "sealed manifest strata are unreadable")
      inputs <- Try {
        val i = m("inputs")
        (
          i("hadoopRun").str,
          i("resolutionRunId").str,
          i("resolvedDecisionsSha256").obj.toMap.map((k, v) => k -> v.str)
        )
      }.toEither.left.map(_ => "sealed manifest inputs are unreadable")
      sampled = items.groupBy(_.stratum).map((k, v) => k -> v.size)
      badStrata = (sampled.keySet ++ strata.map(_._1)).toVector.sorted.filter { s =>
        val listed = strata.find(_._1 == s)
        !listed.exists((_, a, n) => n == sampled.getOrElse(s, 0) && a >= n)
      }
      _ <- Either.cond(
        badStrata.isEmpty,
        (),
        s"sealed strata counts do not fit strata.jsonl: ${badStrata.take(5).mkString(", ")}"
      )
      cells <- Try(
        m("cells").arr.toVector.map(c =>
          Cell(c("stratum").str, c("band").str, c("available").num.toInt, c("sampled").num.toInt)
        )
      ).toEither.left.map(_ => "sealed manifest cells are unreadable")
      candidates <- Try(m("candidates").num.toInt).toEither.left
        .map(_ => "sealed manifest candidates is unreadable")
      inCell = items.groupBy(_.cell).map((k, v) => k -> v.size)
      badCells = (inCell.keySet ++ cells.map(_.key)).toVector.sorted.filter { k =>
        val listed = cells.filter(_.key == k)
        listed.size != 1 ||
        !listed.exists(c => c.sampled == inCell.getOrElse(k, 0) && c.available >= c.sampled)
      }
      _ <- Either.cond(
        badCells.isEmpty,
        (),
        s"sealed cells do not fit strata.jsonl: ${badCells.take(5).mkString(", ")}"
      )
      _ <- Either.cond(
        cells.map(_.available).sum == candidates,
        (),
        s"sealed cells do not partition the ${candidates} candidates (sum of available " +
          s"${cells.map(_.available).sum})"
      )
    } yield SealedQueue(items, strata, inputs._1, inputs._2, inputs._3, cells)

  // --- labels ----------------------------------------------------------------------------------

  /** Joins labels to sealed items by item ID; an unknown item ID is a refusal. */
  def joinLabels(ls: LabelSet, q: SealedQueue): Either[String, Vector[LabeledItem]] = {
    val byId = q.items.map(i => i.itemId -> i).toMap
    val unknown = ls.labels.filterNot(l => byId.contains(l.itemId)).map(_.itemId)
    if (unknown.nonEmpty)
      Left(s"label item IDs not in the sealed queue: ${unknown.take(5).mkString(", ")}")
    else Right(ls.labels.map(l => LabeledItem(byId(l.itemId), l)))
  }

  def countsOf(xs: Vector[LabeledItem], blankRows: Int): Counts =
    Counts(
      xs.size,
      xs.count(_.item.split == "dev"),
      xs.count(_.item.split == "test"),
      xs.count(_.label.label == "MATCH"),
      xs.count(_.label.label == "NON_MATCH"),
      xs.count(_.label.label == "UNSURE"),
      blankRows,
      xs.count(x => x.item.split == "test" && x.label.label != "UNSURE")
    )

  /** FULL, PARTIAL (only with the flag and at least one qualifying test label) or BLOCKED. */
  def gate(c: Counts, partial: Boolean): String =
    if (c.qualifyingTest >= MinTestLabels) "FULL"
    else if (partial && c.qualifyingTest > 0) "PARTIAL"
    else "BLOCKED"

  def blockedMessage(c: Counts): String = s"$Blocked: ${c.render}"

  // --- decisions -------------------------------------------------------------------------------

  /**
   * Joins decisions to sealed items: by a candidate ID cited in the decision provenance, else by
   * the pair, when the item's candidate source record IDs are exactly two (either orientation). Two
   * decisions for one candidate are a refusal.
   */
  def joinDecisions(
      items: Vector[SealedItem],
      ds: Vector[MatchDecision]
  ): Either[String, Map[String, MatchDecision]] = {
    val ids = items.map(_.candidateId).toSet
    val byPair = items
      .flatMap(i =>
        i.sourceRecordIds match {
          case Vector(a, b) => Vector((a, b) -> i.candidateId, (b, a) -> i.candidateId)
          case _ => Vector.empty
        }
      )
      .groupBy(_._1)
      .map((k, v) => k -> v.map(_._2).distinct)
    val byId = items.map(i => i.candidateId -> i).toMap
    def cites(d: MatchDecision): Vector[String] =
      d.provenance.sourceRecordIds.filter(_.startsWith(CandidatePrefix)).distinct
    // MINOR-3: the pair fallback is only for a decision that cites no `mc1:` ID at all. A decision
    // that cites only unsealed candidates belongs to an unsampled candidate and joins nothing.
    val keyed = ds.sortBy(_.decisionId).flatMap { d =>
      val cited = cites(d)
      cited.find(ids.contains) match {
        case Some(c) => Vector(c -> d)
        case None if cited.nonEmpty => Vector.empty
        case None => byPair.getOrElse((d.sourceId, d.targetId), Vector.empty).map(_ -> d)
      }
    }
    // Resume 2, pair-fallback risk: a pair that names more than one sealed candidate would credit
    // one decision to several items; that is ambiguous and refused, never guessed.
    val ambiguous = ds
      .filter(cites(_).isEmpty)
      .filter(d => byPair.get((d.sourceId, d.targetId)).exists(_.size > 1))
      .map(_.decisionId)
      .sorted
    // MINOR-3: a decision that cites more than one sealed candidate is ambiguous; a cited join
    // must have the item's pair (either orientation) when the item records exactly two IDs.
    val multi = ds.filter(d => cites(d).count(ids.contains) > 1).map(_.decisionId).sorted
    val mispaired = keyed
      .filter { (c, d) =>
        byId(c).sourceRecordIds match {
          case Vector(a, b) => Set(a, b) != Set(d.sourceId, d.targetId)
          case _ => false
        }
      }
      .map(_._2.decisionId)
      .sorted
    val dup = keyed.groupBy(_._1).collect { case (c, v) if v.size > 1 => c }.toVector.sorted
    if (ambiguous.nonEmpty)
      Left(s"pair fallback is ambiguous for decision(s): ${ambiguous.take(5).mkString(", ")}")
    else if (multi.nonEmpty)
      Left(s"decision(s) cite more than one sealed candidate: ${multi.take(5).mkString(", ")}")
    else if (mispaired.nonEmpty)
      Left(
        s"decision(s) cite a sealed candidate whose pair differs: ${mispaired.take(5).mkString(", ")}"
      )
    else if (dup.nonEmpty)
      Left(s"more than one decision for candidate(s): ${dup.take(5).mkString(", ")}")
    else Right(keyed.toMap)
  }

  def kindOf(stratum: String, d: Option[MatchDecision]): String =
    if (stratum.startsWith("work|") || stratum == ReviewQueue.HardWorkTitleDoi) "work"
    else if (stratum.startsWith("researcher|") || stratum.startsWith("hard:")) "researcher"
    else if (d.exists(x => x.sourceId.startsWith("sw1:") && x.targetId.startsWith("sw1:"))) "work"
    else "researcher"

  /** The prefix of a candidate ID cited in decision provenance. */
  val CandidatePrefix: String = "mc1:"

  /**
   * The path of a decision, from `rulesFired` (ER.md rule R1), in the order llm-adjudicated,
   * exact-id, deterministic-bibliographic, probabilistic. A decision with none of these rules is
   * reported under [[UnknownPath]], never counted as `probabilistic` (MINOR-4).
   */
  def pathOf(d: MatchDecision): String =
    if (d.rulesFired.contains("path:llm-adjudicated")) "llm-adjudicated"
    else if (d.rulesFired.contains("path:exact-id")) "exact-id"
    else if (d.rulesFired.contains("path:deterministic-bibliographic"))
      "deterministic-bibliographic"
    else if (d.rulesFired.contains("path:probabilistic")) "probabilistic"
    else UnknownPath

  // --- estimators ------------------------------------------------------------------------------

  /** Wilson score interval at proportion `p` and (effective) sample size `n`; None when n <= 0. */
  def wilson(p: Double, n: Double): Option[Interval] =
    if (n <= 0) None
    else {
      val z2 = Z * Z
      val d = 1 + z2 / n
      val c = (p + z2 / (2 * n)) / d
      val h = Z * math.sqrt(p * (1 - p) / n + z2 / (4 * n * n)) / d
      Some(Interval(math.max(0.0, c - h), math.min(1.0, c + h)))
    }

  /** Weighted rate K/W over `den`, Kish n_eff = W^2 / sum(w^2), Wilson at (K/W, n_eff). */
  def rate(den: Vector[Row], num: Row => Boolean): Rate = {
    val w = den.map(_.weight).sum
    val k = den.filter(num).map(_.weight).sum
    val s2 = den.map(r => r.weight * r.weight).sum
    if (w <= 0 || s2 <= 0) Rate(k, w, None, 0.0, None)
    else {
      val p = k / w
      val n = w * w / s2
      Rate(k, w, Some(p), n, wilson(p, n))
    }
  }

  /**
   * Metrics of a group of rows. Precision = ACCEPTED and MATCH over ACCEPTED; recall = ACCEPTED and
   * MATCH over all MATCH (UNRESOLVED and CONFLICT are non-accepts, reported as abstentions);
   * coverage = (ACCEPTED + REJECTED) over all; unresolved rate = UNRESOLVED over all. With
   * `weighted = false` every weight is 1 (sample figures).
   */
  def metrics(rows: Vector[Row], weighted: Boolean): Metrics = {
    val rs = if (weighted) rows else rows.map(_.copy(weight = 1.0))
    val precision = rate(rs.filter(_.outcome == "ACCEPTED"), _.label == "MATCH")
    val recall = rate(rs.filter(_.label == "MATCH"), _.outcome == "ACCEPTED")
    val f1 = (precision.value, recall.value) match {
      case (Some(p), Some(r)) => Some(if (p + r == 0) 0.0 else 2 * p * r / (p + r))
      case _ => None
    }
    val confusion = for {
      o <- Outcomes
      l <- Vector("MATCH", "NON_MATCH")
    } yield (o, l, rs.count(r => r.outcome == o && r.label == l))
    Metrics(
      rs.size,
      confusion,
      precision,
      recall,
      f1,
      rate(rs, r => r.outcome == "ACCEPTED" || r.outcome == "REJECTED"),
      rate(rs, _.outcome == "UNRESOLVED"),
      rs.count(r => r.outcome == "UNRESOLVED" || r.outcome == "CONFLICT")
    )
  }

  // --- the evaluation --------------------------------------------------------------------------

  /**
   * A cell as used by the evaluation: `rowsUsed` (m_c) counts the evaluated test rows of the cell;
   * `weight` is available_c / m_c, or None when the cell is uncovered (m_c = 0) or NOT EVALUABLE.
   * Uncovered means evaluable, available_c > 0 and m_c = 0; a NOT EVALUABLE cell (H20 Q2) is never
   * uncovered and never covered.
   */
  final case class CellUse(cell: Cell, rowsUsed: Int) {
    def evaluable: Boolean = cell.evaluable
    def weight: Option[Double] =
      if (evaluable && rowsUsed > 0) Some(cell.available.toDouble / rowsUsed) else None
    def uncovered: Boolean = evaluable && cell.available > 0 && rowsUsed == 0
    def covered: Boolean = evaluable && rowsUsed > 0
  }

  final case class Built(
      rows: Vector[Row],
      devExcluded: Int,
      unsureExcluded: Int,
      noDecision: Int,
      cells: Vector[CellUse] = Vector.empty,
      notEvaluableLabels: Int = 0
  ) {
    def uncovered: Vector[CellUse] = cells.filter(_.uncovered)
    def notEvaluable: Vector[CellUse] = cells.filterNot(_.evaluable)

    /** The population the weighted figures describe: covered, evaluable cells only (MINOR-1). */
    def coveredPopulation: Int = cells.filter(_.covered).map(_.cell.available).sum
  }

  /**
   * Builds the test rows: dev labels, UNSURE labels and items without an eligible decision are
   * excluded and counted (H19 Q2); so is an item of a NOT EVALUABLE cell (H20 Q2). The dev split
   * never enters a row. Each row is weighted by its (primary stratum, band) cell (H20 Q1): w_c =
   * available_c / m_c, where m_c is the number of rows built here for cell c (test split, labeled,
   * non-UNSURE, with a decision). A row whose cell is not in `cells` gets weight 1; [[readSealed]]
   * guarantees that every sealed item's cell is listed.
   */
  def rows(
      labeled: Vector[LabeledItem],
      decisions: Map[String, MatchDecision],
      cells: Vector[Cell],
      pathFor: MatchDecision => String = pathOf
  ): Built = rowsFor(labeled, decisions, cells, "test", pathFor)

  /**
   * [[rows]] for one split. The test split feeds every metric of the report; the dev split feeds
   * only the threshold sensitivity (ER-E2b item 1, [[Analyses.sensitivity]]). The two are never
   * mixed: rows of `split` only, weighted by m_c over rows of `split` only. `devExcluded` then
   * counts the labels of the other split. NIT-B (R-ER-E2a-3): non-UNSURE labels of `split` in a NOT
   * EVALUABLE cell are counted in `notEvaluableLabels`, apart from `noDecision`.
   */
  def rowsFor(
      labeled: Vector[LabeledItem],
      decisions: Map[String, MatchDecision],
      cells: Vector[Cell],
      split: String,
      pathFor: MatchDecision => String = pathOf
  ): Built = {
    val test = labeled.filter(_.item.split == split)
    val sure = test.filter(_.label.label != "UNSURE")
    val notEvaluable = cells.filterNot(_.evaluable).map(_.key).toSet
    val (inNotEvaluable, evaluable) = sure.partition(x => notEvaluable.contains(x.item.cell))
    val raw = evaluable.flatMap { x =>
      decisions.get(x.item.candidateId).map { d =>
        x.item.cell -> Row(
          x.item.itemId,
          x.item.stratum,
          kindOf(x.item.stratum, Some(d)),
          pathFor(d),
          d.decision.wire,
          x.label.label,
          1.0,
          x.item.band
        )
      }
    }
    val m = raw.groupBy(_._1).map((k, v) => k -> v.size)
    val uses = cells.map(c => CellUse(c, m.getOrElse(c.key, 0)))
    val w = uses.flatMap(u => u.weight.map(u.cell.key -> _)).toMap
    val rs = raw.map((k, r) => r.copy(weight = w.getOrElse(k, 1.0)))
    Built(
      rs.sortBy(_.itemId),
      labeled.size - test.size,
      test.size - sure.size,
      evaluable.size - rs.size,
      uses,
      inNotEvaluable.size
    )
  }

  /**
   * The status after the join (H19 Q2): FULL needs at least [[MinTestRows]] evaluated test rows;
   * fewer gives PARTIAL with `--partial` (when at least one row exists) and BLOCKED otherwise.
   * Without a verified label manifest (H19 Q3, H20 Q3) neither FULL nor PARTIAL is possible: the
   * status is [[ManifestRequired]] and the runner refuses with exit 1.
   */
  def postJoinStatus(pre: String, rows: Int, partial: Boolean, manifestChecked: Boolean): String =
    if (pre == "BLOCKED" || rows == 0) "BLOCKED"
    else if (!manifestChecked && (partial || pre == "FULL")) ManifestRequired
    else if (pre == "FULL" && rows >= MinTestRows) "FULL"
    else if (partial) "PARTIAL"
    else "BLOCKED"

  /** The status of a run without a verified label manifest (H19 Q3, H20 Q3): a refusal. */
  val ManifestRequired: String = "REFUSED-NO-LABEL-MANIFEST"

  private def num(d: Double): ujson.Value = ujson.Num(d)
  private def opt(o: Option[Double]): ujson.Value = o.fold(ujson.Null: ujson.Value)(num)

  def rateJson(r: Rate): ujson.Obj = ujson.Obj(
    "numerator" -> r.numerator,
    "denominator" -> r.denominator,
    "value" -> opt(r.value),
    "nEff" -> r.nEff,
    "wilson95" -> r.interval.fold(ujson.Null: ujson.Value)(i =>
      ujson.Obj("low" -> i.low, "high" -> i.high)
    )
  )

  def metricsJson(m: Metrics): ujson.Obj = ujson.Obj(
    "n" -> m.n,
    "confusion" -> ujson.Obj.from(
      Outcomes.map(o =>
        o -> (ujson.Obj.from(
          m.confusion.filter(_._1 == o).map((_, l, c) => l -> ujson.Num(c.toDouble))
        ): ujson.Value)
      )
    ),
    "precision" -> rateJson(m.precision),
    "recall" -> rateJson(m.recall),
    "f1" -> opt(m.f1),
    "coverage" -> rateJson(m.coverage),
    "unresolvedRate" -> rateJson(m.unresolvedRate),
    "abstentions" -> m.abstentions
  )

  /** NIT 1: in a `weighted` block the confusion counts and abstentions stay unweighted. */
  val UnweightedCountsNote: String =
    "confusion and abstentions are unweighted row counts; only the rates are weighted"

  private[eval] def both(rs: Vector[Row]): ujson.Obj = {
    val w = metricsJson(metrics(rs, weighted = true))
    w("countsNote") = UnweightedCountsNote
    ujson.Obj("sample" -> metricsJson(metrics(rs, weighted = false)), "weighted" -> w)
  }

  val SampleNote: String = "sample: raw counts of the labeled sample, not a population estimate"
  val WeightedNote: String =
    "weighted: design-weighted estimate under the stated assumptions, not an unbiased " +
      "population estimate. Each test row is weighted by its cell c = (primary stratum, score " +
      "band) (sealed manifest `cells`): w_c = available_c / m_c, m_c = the rows used in c (test " +
      "split, labeled, non-UNSURE, with a decision); p = K/W, Wilson 95% at the Kish effective " +
      "sample size (approximate). Justification: within each cell the quota and fill picks " +
      "together are the cell's lowest sampling-hash prefix, so every member had the same chance " +
      "of selection if hash order stands in for random selection. Assumptions (PROPOSED): " +
      "sampling-hash order stands in for random selection; labels and test membership are " +
      "missing at random within each cell. Excluded: uncovered cells (evaluable, available > 0, " +
      "m_c = 0; see `uncoveredCells`) and NOT EVALUABLE cells (no eligible decision; see " +
      "`notEvaluableCells`), so the weighted figures describe the covered, evaluable population " +
      "only (`coveredPopulation`)"

  /** The label manifest note (H19 Q3, H20 Q3, format approved (H24 A7)). */
  def manifestNote(checked: Boolean): String =
    if (checked) "verified: labels-manifest.json present and every hash matched"
    else "not verified: no labels-manifest.json; the runner refuses FULL and PARTIAL (H20 Q3)"

  /**
   * The report. `status` is the pre-join gate; the report's `status` is [[postJoinStatus]] over the
   * evaluated rows (H19 Q2, Q3). Refused: a resolution run whose run ID or decision part sha256s
   * differ from the sealed inputs, and every [[joinDecisions]] refusal.
   */
  def report(
      q: SealedQueue,
      ls: LabelSet,
      labeled: Vector[LabeledItem],
      res: QueueRun.Resolution,
      status: String,
      partial: Boolean = false,
      policy: ScoringPolicy = ScoringPolicy.V1,
      compatibility: Option[ujson.Obj] = None
  ): Either[String, ujson.Obj] =
    for {
      // ER-G2 (HQ1, PROPOSED): only a run that passed `Compatibility.check` against the sealed base
      // run may have its own run ID and other part sha256s; the check's record goes into
      // `inputs.compatibility`.
      _ <- Either.cond(
        compatibility.isDefined || res.runId == q.resolutionRunId,
        (),
        s"resolution run ${res.runId} is not the queue's run ${q.resolutionRunId}"
      )
      _ <- Either.cond(
        compatibility.isDefined || res.partSha256.toMap == q.partSha256,
        (),
        "resolution decision parts differ from the sha256s sealed in the queue manifest"
      )
      ds <- joinDecisions(q.items, res.decisions)
    } yield {
      // ER-G3 (HQ-B): cluster-caused decisions get their own path, never llm-adjudicated.
      val clusterIds = clusterCausedIds(compatibility)
      val pathFor = (d: MatchDecision) =>
        if (clusterIds.contains(d.decisionId)) ClusterRewrittenPath else pathOf(d)
      val b = rows(labeled, ds, q.cells, pathFor)
      val rs = b.rows
      // ER-E2b: the analyses. Dev rows are built separately and feed only the sensitivity.
      val byItem = q.items.map(i => i.itemId -> i).toMap
      def scored(xs: Vector[Row]): Vector[Analyses.Scored] =
        xs.map(r => Analyses.Scored(r, ds(byItem(r.itemId).candidateId)))
      val dev = rowsFor(labeled, ds, q.cells, "dev")
      def group[K](f: Row => K, keys: Vector[K], name: K => String): ujson.Obj =
        ujson.Obj.from(keys.map(k => name(k) -> (both(rs.filter(r => f(r) == k)): ujson.Value)))
      val strata = rs.map(_.stratum).distinct.sorted
      def cellJson(u: CellUse): ujson.Value = ujson.Obj(
        "stratum" -> u.cell.stratum,
        "band" -> u.cell.band,
        "available" -> u.cell.available,
        "sampled" -> u.cell.sampled,
        "rowsUsed" -> u.rowsUsed,
        "weight" -> opt(u.weight)
      )
      val unc = b.uncovered
      val ne = b.notEvaluable
      ujson.Obj(
        "evaluationVersion" -> Version,
        "status" -> postJoinStatus(status, rs.size, partial, ls.manifestChecked),
        "split" -> "test (the dev split is never mixed into these metrics)",
        "counts" -> countsOf(labeled, ls.blankRows).json,
        "evaluatedTestRows" -> rs.size,
        "requiredTestRows" -> MinTestRows,
        "exclusions" -> ujson.Obj(
          "devLabels" -> b.devExcluded,
          "unsureTestLabels" -> b.unsureExcluded,
          "testLabelsWithoutDecision" -> b.noDecision,
          // NIT-B: labeled, non-UNSURE test items of NOT EVALUABLE cells, counted apart.
          "testLabelsInNotEvaluableCells" -> b.notEvaluableLabels
        ),
        "labelManifest" -> manifestNote(ls.manifestChecked),
        "cells" -> ujson.Arr(b.cells.map(cellJson)*),
        "uncoveredCells" -> ujson.Obj(
          "note" -> ("excluded from every weighted figure: evaluable cells that no evaluated " +
            "test row represents"),
          "cells" -> ujson.Arr(unc.map(cellJson)*),
          "population" -> unc.map(_.cell.available).sum,
          "coveredPopulation" -> b.coveredPopulation
        ),
        // H20 Q2: cells without an eligible decision, reported apart; never covered or uncovered.
        "notEvaluableCells" -> ujson.Obj(
          "note" -> ("NOT EVALUABLE: no eligible decision (band none); excluded from W, from " +
            "every weighted figure and from coveredPopulation"),
          "cells" -> ujson.Arr(ne.map(cellJson)*),
          "population" -> ne.map(_.cell.available).sum,
          "sampled" -> ne.map(_.cell.sampled).sum
        ),
        "inputs" -> ujson.Obj.from(
          Vector[(String, ujson.Value)](
            "queueVersion" -> ujson.Str(ReviewQueue.Version),
            "hadoopRun" -> ujson.Str(q.hadoopRun),
            "resolutionRunId" -> ujson.Str(res.runId),
            "resolvedDecisionsSha256" -> ujson.Obj.from(
              res.partSha256.map((k, v) => k -> ujson.Str(v))
            ),
            "labelFilesSha256" -> ujson.Obj.from(ls.files.map((k, v) => k -> ujson.Str(v))),
            "labelManifestChecked" -> ujson.Bool(ls.manifestChecked)
          ) ++ compatibility.map(c => "compatibility" -> (c: ujson.Value))
        ),
        "notes" -> ujson.Obj("sample" -> SampleNote, "weighted" -> WeightedNote),
        "pooled" -> both(rs),
        "byStratum" -> ujson.Obj.from(
          strata.map(s =>
            s -> (metricsJson(metrics(rs.filter(_.stratum == s), false)): ujson.Value)
          )
        ),
        "byKind" -> group[String](_.kind, Kinds, identity),
        "byPath" -> group[String](_.path, Paths, identity),
        "byKindPath" -> group[(String, String)](
          r => (r.kind, r.path),
          for { k <- Kinds; p <- Paths } yield (k, p),
          (k, p) => s"$k|$p"
        ),
        "thresholdSensitivity" -> Analyses.sensitivity(scored(dev.rows), policy),
        "errorAnalysis" -> Analyses.errors(scored(rs), byItem),
        "recallCaveat" -> Analyses.recallCaveat,
        "threatsToValidity" -> Analyses.threatsJson
      )
    }

  private def fmt(o: ujson.Value): String = o match {
    case ujson.Num(d) => f"$d%.4f"
    case ujson.Null => "n/a"
    case v => v.toString
  }

  /** A short Markdown summary of the report (`evaluation.md`). */
  def markdown(r: ujson.Obj): String = {
    val status = r("status").str
    val sb = new StringBuilder
    sb ++= s"# Evaluation ${Version} (${status})\n\n"
    if (status == "PARTIAL")
      sb ++= s"**PARTIAL:** fewer than $MinTestRows evaluated test rows. Not a result.\n\n"
    sb ++= s"Label manifest: ${r("labelManifest").str}\n\n"
    sb ++= s"Counts: ${r("counts").render()}; evaluated test rows: " +
      s"${fmt(r("evaluatedTestRows"))} (required $MinTestRows)\n\n"
    sb ++= s"Exclusions: ${r("exclusions").render()}\n\n"
    sb ++= s"Uncovered cells (excluded from the weighted figures): " +
      s"${r("uncoveredCells")("cells").arr.size}, population " +
      s"${fmt(r("uncoveredCells")("population"))}; covered, evaluable population " +
      s"${fmt(r("uncoveredCells")("coveredPopulation"))}\n\n"
    sb ++= s"NOT EVALUABLE cells (no eligible decision; excluded from the weighted figures): " +
      s"${r("notEvaluableCells")("cells").arr.size}, population " +
      s"${fmt(r("notEvaluableCells")("population"))}, sampled " +
      s"${fmt(r("notEvaluableCells")("sampled"))}\n\n"
    sb ++= s"- $SampleNote\n- $WeightedNote\n- $UnweightedCountsNote\n\n"
    sb ++= "| group | estimate | n | precision | recall | F1 | coverage | unresolved |\n"
    sb ++= "|---|---|---|---|---|---|---|---|\n"
    def line(g: String, e: String, m: ujson.Value): Unit =
      sb ++= s"| $g | $e | ${fmt(m("n"))} | ${fmt(m("precision")("value"))} | " +
        s"${fmt(m("recall")("value"))} | ${fmt(m("f1"))} | ${fmt(m("coverage")("value"))} | " +
        s"${fmt(m("unresolvedRate")("value"))} |\n"
    def pair(g: String, v: ujson.Value): Unit = {
      line(g, "sample", v("sample")); line(g, "weighted", v("weighted"))
    }
    pair("pooled", r("pooled"))
    Vector("byKind", "byPath", "byKindPath").foreach(k => r(k).obj.foreach((g, v) => pair(g, v)))
    // ER-E2b sections (absent only in reports built before ER-E2b).
    r.obj.get("thresholdSensitivity").foreach { s =>
      sb ++= "\n## Threshold sensitivity (dev split only)\n\n"
      sb ++= s"${s("note").str}\n\nGrid: ${s("grid").str}. Policy ${s("policyVersion").str}.\n\n"
      if (!s("computed").bool) sb ++= s"${s("reason").str}\n"
      else {
        sb ++= s"Dev rows ${fmt(s("devRows"))}, probabilistic ${fmt(s("probabilisticDevRows"))}; " +
          s"frozen point not reproduced: ${fmt(s("frozenNotReproduced"))}; dev rows of another " +
          s"policy version: ${fmt(s("otherPolicyVersionRows"))}\n\n"
        sb ++= "| researcher accept/reject | work accept/reject | frozen | estimate | precision | " +
          "recall | F1 | coverage | unresolved | changed | cap unknown |\n"
        sb ++= "|---|---|---|---|---|---|---|---|---|---|---|\n"
        s("points").arr.foreach { p =>
          def ar(k: String) = s"${fmt(p(k)("accept"))}/${fmt(p(k)("reject"))}"
          Vector("sample", "weighted").foreach { e =>
            val m = p("metrics")(e)
            sb ++= s"| ${ar("researcher")} | ${ar("work")} | " +
              s"${if (p("frozenPolicy").bool) "**frozen**" else ""} | $e | " +
              s"${fmt(m("precision")("value"))} | ${fmt(m("recall")("value"))} | " +
              s"${fmt(m("f1"))} | ${fmt(m("coverage")("value"))} | " +
              s"${fmt(m("unresolvedRate")("value"))} | ${fmt(p("changedFromStored"))} | " +
              s"${fmt(p("capUnknownAccepts"))} |\n"
          }
        }
      }
    }
    r.obj.get("errorAnalysis").foreach { e =>
      sb ++= "\n## Error analysis (test split, frozen policy)\n\n"
      if (!e("computed").bool) sb ++= s"${e("reason").str}\n"
      else
        e("byKind").obj.foreach { (k, v) =>
          Vector("falsePositives" -> "False positives", "falseNegatives" -> "False negatives")
            .foreach { (key, title) =>
              val l = v(key)
              sb ++= s"\n### $k: $title (${l("note").str})\n\n"
              l("items").arr.foreach { i =>
                sb ++= s"- ${i("itemId").str}: path ${i("path").str}, outcome " +
                  s"${i("outcome").str}, score ${fmt(i("score"))}, reasons " +
                  s"${i("reasonCodes").arr.map(_.str).mkString(", ")}, source records " +
                  s"${i("candidateSourceRecordIds").arr.map(_.str).mkString(", ")}; decision " +
                  s"${i("decisionId").str}\n"
              }
            }
        }
    }
    r.obj.get("recallCaveat").foreach { c =>
      sb ++= "\n## Recall caveat\n\n"
      sb ++= s"- ${c("candidateLevelRecall").str}\n"
      sb ++= s"- ${c("blockingLoss")("note").str}. Source: ${c("blockingLoss")("source").str}\n"
      c("blockingLoss")("notEmitted").obj.foreach { (k, v) =>
        sb ++= s"  - $k: NOT_EMITTED ${v("notEmittedPairs").num.toLong} of " +
          s"${v("impliedPairsInOversizeBlocks").num.toLong} pairs implied in oversize blocks\n"
      }
      sb ++= s"- ${c("unmeasurable").str}\n"
    }
    r.obj.get("threatsToValidity").foreach { t =>
      sb ++= "\n## Threats to validity\n\n"
      t.obj.foreach((k, v) => sb ++= s"- **$k:** ${v.str}\n")
    }
    sb.result()
  }
}
