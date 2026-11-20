package scholarchain.er.review

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

import scholarchain.core.model.{MatchCandidate, MatchCandidateKind, MatchDecision, MatchOutcome}
import scholarchain.core.model.{SourceType, WorkRecord}
import scholarchain.er.input.CuratedIndex

/** A stratum of the review queue and its documented quota (ER.md section 15.2). */
final case class Stratum(name: String, quota: Int)

/**
 * Counts of one stratum in one generated queue. Descriptive only: a quota stratum's `available` is
 * its whole membership, and its leftovers are also in `fill`'s `available`, so these counts overlap
 * and are never used as weights. The weighting design is [[CellCount]] (H19 Q1, H20 Q1).
 */
final case class StratumCount(name: String, quota: Int, available: Int, sampled: Int)

/**
 * One weighting cell (review R-ER-E2a-2 MAJOR-1, H20 Q1 option (a)): a (primary stratum, band)
 * pair. The primary stratum of a candidate is its hard-case stratum when it has one, else
 * `<kind>|<path-outcome>`, or `<kind>|undecided` without a decision; the band is the score band of
 * its decision, or [[ReviewQueue.NoBand]] without one. Every classified candidate is in exactly one
 * cell, including candidates of groups without a quota, so the `available` counts sum to the
 * classified total.
 *
 * `members` = `available` = the cell's candidates; `sampled` = every queue item of the cell,
 * whether the quota phase or `fill` picked it. Within a cell the quota picks are the cell's
 * lowest-sampling-hash prefix, and the fill picks are the next-lowest members below fill's global
 * hash cutoff, so together they are the cell's lowest-hash prefix: under the hash-as-random
 * assumption every member of a cell had the same chance of selection.
 *
 * A cell of band [[ReviewQueue.NoBand]] has no eligible decision and is NOT EVALUABLE (H20 Q2).
 */
final case class CellCount(
    stratum: String,
    band: String,
    members: Int,
    available: Int,
    sampled: Int
)

/**
 * One queue item. `row` is the blinded item a human sees; `candidateId`,
 * `candidateSourceRecordIds`, `split`, `stratum` (the sampling reason: a quota stratum or `fill`),
 * and the weighting cell (`primary` stratum, `band`) are kept apart and are written only to
 * `sealed/strata.jsonl`, never to a queue row (O21 Q1, O22 Q1, H20 Q1).
 */
final case class QueueItem(
    itemId: String,
    candidateId: String,
    split: String,
    stratum: String,
    row: ujson.Obj,
    candidateSourceRecordIds: Vector[String],
    band: String,
    primary: String
)

/**
 * A generated queue. `joined` counts the candidates that have a decision of the resolution run
 * (review R-ER-E1 MINOR-3: the runner refuses a queue whose join rate is below
 * [[ReviewQueue.MinJoinRate]]).
 */
final case class Queue(
    items: Vector[QueueItem],
    strata: Vector[StratumCount],
    candidates: Int,
    joined: Int,
    cells: Vector[CellCount] = Vector.empty
) {
  def testItems: Int = items.count(_.split == "test")
  def joinRate: Double = if (candidates == 0) 1.0 else joined.toDouble / candidates
}

/**
 * The review queue generator `er-review-queue-v1` (work order ER-E deliverable 1; ER.md section
 * 15). Deterministic: it reads only the candidates and bibliography of a [[CuratedIndex]] and the
 * decisions of one resolution run; it never reads a label. Sampling and the split use sha256 of the
 * queue version and the candidate ID only.
 */
object ReviewQueue {

  /**
   * Kept at `er-review-queue-v1` when the target moved from 300 to 360 (H22, work order ER-F3): the
   * sampling, split and item hashes all include this string, so keeping it keeps every quota pick,
   * item ID and split of the 300-item queue (ER.md section 15.2).
   */
  val Version: String = "er-review-queue-v1"

  /**
   * The queue size (H22: 300 to about 360, provisionally approved). Only `fill` grows: the quotas
   * are unchanged, and fill takes the next-lowest leftover sampling hashes, so the queue at a
   * smaller target is a subset of the queue at a larger one ([[build]] with `target`).
   */
  val Target: Int = 360

  /** The target of the first real queue (ER-F2, superseded by [[Target]]); tests only compare. */
  val PreviousTarget: Int = 300
  val DevPercent: Int = 30

  val HardSurnameInitial: String = "hard:surname-initial-different-given"
  val HardDblpSuffix: String = "hard:dblp-suffix-differs"
  val HardCrossSource: String = "hard:same-name-cross-source"
  val HardWorkTitleDoi: String = "hard:work-title-similar-doi-differs"
  val Fill: String = "fill"

  /** Path-and-outcome groups, in stratum order. */
  val PathOutcomes: Vector[String] = Vector(
    "exact",
    "deterministic",
    "probabilistic-accepted",
    "probabilistic-rejected",
    "unresolved",
    "llm-eligible",
    "conflict"
  )

  private val ResearcherQuotas = Vector(10, 10, 20, 20, 20, 15, 15)
  private val WorkQuotas = Vector(5, 10, 10, 10, 10, 5, 5)

  /** The strata with quotas, in sampling order; `fill` takes what is left up to [[Target]]. */
  val Strata: Vector[Stratum] = strataFor(Target)

  /**
   * The strata for a given target: the fixed quotas are the same for every target; only the `fill`
   * quota (`target` minus the fixed quotas) changes.
   */
  def strataFor(target: Int): Vector[Stratum] = {
    val hard = Vector(
      Stratum(HardSurnameInitial, 30),
      Stratum(HardDblpSuffix, 30),
      Stratum(HardCrossSource, 30),
      Stratum(HardWorkTitleDoi, 30)
    )
    val r = PathOutcomes.zip(ResearcherQuotas).map((p, q) => Stratum(s"researcher|$p", q))
    val w = PathOutcomes.zip(WorkQuotas).map((p, q) => Stratum(s"work|$p", q))
    val fixed = hard ++ r ++ w
    fixed :+ Stratum(Fill, target - fixed.map(_.quota).sum)
  }

  /** Score bands of the stored score (or confidence), in round-robin order. */
  val Bands: Vector[String] = Vector("b0:[0,0.25)", "b1:[0.25,0.5)", "b2:[0.5,0.75)", "b3:[0.75,1]")

  /** The band of a candidate without a decision (no score); its cell is NOT EVALUABLE (H20 Q2). */
  val NoBand: String = "none"

  def sha256Hex(s: String): String =
    MessageDigest
      .getInstance("SHA-256")
      .digest(s.getBytes(StandardCharsets.UTF_8))
      .map(b => f"${b & 0xff}%02x")
      .mkString

  /** Sampling order: sha256 of `(queue version, candidate ID)`. */
  def sampleHash(candidateId: String): String = sha256Hex(s"$Version\n$candidateId")

  /** The split, frozen at generation: a hash of the candidate ID only (never a label). */
  def splitOf(candidateId: String): String = {
    val h = sha256Hex(s"$Version/split\n$candidateId")
    if (java.lang.Long.parseLong(h.take(8), 16) % 100 < DevPercent) "dev" else "test"
  }

  /**
   * Item ID and queue order: sha256 of `(queue version + "/item", candidate ID)`, a hash separate
   * from [[sampleHash]] (review R-ER-E1 MAJOR-1). Sampling takes the lowest sampling hashes of each
   * stratum, so ordering by the sampling hash would put plentiful strata first; this hash is
   * independent of sampling, so the order reveals neither the stratum nor its size.
   */
  def itemHash(candidateId: String): String = sha256Hex(s"$Version/item\n$candidateId")

  def itemIdOf(candidateId: String): String = "rq1:" + itemHash(candidateId).take(24)

  /** The minimum share of candidates that must join a decision (MINOR-3); below it, exit 1. */
  val MinJoinRate: Double = 0.9

  /** Below this many test items the runner warns and records it (MINOR-4, O21 Q3). */
  val MinTestItems: Int = 200

  /** Warnings recorded in the sealed manifest and printed on stderr. */
  def warnings(q: Queue): Vector[String] =
    if (q.testItems < MinTestItems)
      Vector(
        s"only ${q.testItems} test items (fewer than $MinTestItems); the target stays $Target, " +
          "the human decides the target and labeling effort (O21 Q3)"
      )
    else Vector.empty

  def kindOf(c: MatchCandidate): String =
    if (c.candidateKind == MatchCandidateKind.WorkWork) "work" else "researcher"

  def pathOutcome(d: MatchDecision): String =
    if (d.decision == MatchOutcome.Conflict) "conflict"
    else if (
      d.reasonCodes.contains("LLM_ELIGIBLE") || d.rulesFired.contains("path:llm-adjudicated")
    ) "llm-eligible"
    else if (d.rulesFired.contains("path:exact-id")) "exact"
    else if (d.rulesFired.contains("path:deterministic-bibliographic")) "deterministic"
    else
      d.decision match {
        case MatchOutcome.Accepted => "probabilistic-accepted"
        case MatchOutcome.Rejected => "probabilistic-rejected"
        case _ => "unresolved"
      }

  def bandOf(d: MatchDecision): String = {
    val s = d.features.getOrElse("score", d.confidence)
    if (s < 0.25) Bands(0) else if (s < 0.5) Bands(1) else if (s < 0.75) Bands(2) else Bands(3)
  }

  // --- names -----------------------------------------------------------------------------------

  private val SuffixPattern = "^(.*\\S)\\s+([0-9]{4})$".r

  /** A DBLP homonym suffix (`Wei Wang 0001`) split from a name as written. */
  def splitSuffix(raw: String): (String, Option[String]) = raw.strip() match {
    case SuffixPattern(b, n) => (b, Some(n))
    case s => (s, None)
  }

  /** Accent-folded, lower-case, punctuation-free form used only for the hard-case strata. */
  def fold(s: String): String =
    Normalizer
      .normalize(s, Normalizer.Form.NFKD)
      .replaceAll("\\p{M}+", "")
      .toLowerCase(Locale.ROOT)
      .replaceAll("[^\\p{L}\\p{N}]+", " ")
      .strip()

  def tokens(s: String): Vector[String] = fold(s).split(" ").toVector.filter(_.nonEmpty)

  /** Token Jaccard similarity of two titles (folded). */
  def titleSimilarity(a: String, b: String): Double = {
    val (x, y) = (tokens(a).toSet, tokens(b).toSet)
    if (x.isEmpty && y.isEmpty) 0.0 else x.intersect(y).size.toDouble / x.union(y).size
  }

  val TitleSimilarityMin: Double = 0.8

  /** The hard-case stratum of a researcher pair of names, if any (ER.md section 15.2). */
  def hardNames(
      left: String,
      leftSource: Option[SourceType],
      right: String,
      rightSource: Option[SourceType]
  ): Option[String] = {
    val ((lb, ls), (rb, rs)) = (splitSuffix(left), splitSuffix(right))
    val (ln, rn) = (fold(lb), fold(rb))
    val (lt, rt) = (tokens(lb), tokens(rb))
    val bothDblp = leftSource.contains(SourceType.Dblp) && rightSource.contains(SourceType.Dblp)
    if (ln.nonEmpty && ln == rn && bothDblp && ls != rs && (ls.isDefined || rs.isDefined))
      Some(HardDblpSuffix)
    else if (
      lt.size >= 2 && rt.size >= 2 && lt.last == rt.last && lt.head.take(1) == rt.head.take(1) &&
      lt.head.length > 1 && rt.head.length > 1 && lt.head != rt.head
    ) Some(HardSurnameInitial)
    else if (
      ln.nonEmpty && ln == rn && leftSource.isDefined && rightSource.isDefined &&
      leftSource != rightSource
    ) Some(HardCrossSource)
    else None
  }

  /** The hard-case stratum of a work pair, if any. */
  def hardWorks(l: WorkRecord, r: WorkRecord): Option[String] =
    (l.doi, r.doi) match {
      case (Some(a), Some(b))
          if a.toLowerCase(Locale.ROOT) != b.toLowerCase(Locale.ROOT) &&
            titleSimilarity(l.title, r.title) >= TitleSimilarityMin =>
        Some(HardWorkTitleDoi)
      case _ => None
    }

  private def hardOf(c: MatchCandidate, idx: CuratedIndex): Option[String] = {
    val bib = idx.bibliography
    if (c.candidateKind == MatchCandidateKind.WorkWork)
      for {
        l <- bib.works.get(c.leftId)
        r <- bib.works.get(c.rightId)
        h <- hardWorks(l, r)
      } yield h
    else
      for {
        l <- bib.mentions.get(c.leftId)
        r <- bib.mentions.get(c.rightId)
        h <- hardNames(
          l.rawName,
          Some(l.provenance.sourceType),
          r.rawName,
          Some(r.provenance.sourceType)
        )
      } yield h
  }

  // --- sampling --------------------------------------------------------------------------------

  private final case class Classified(
      c: MatchCandidate,
      primary: String,
      band: String,
      hash: String
  )

  /**
   * Joins decisions to candidates (review R-ER-E1 NIT-5). A decision joins the candidate whose
   * `mc1:` ID its provenance cites, when it cites one; otherwise the candidate with its pair
   * (either orientation). Two decisions for one candidate are an error, never silently dropped.
   */
  def join(
      idx: CuratedIndex,
      ds: Vector[MatchDecision]
  ): Either[String, Map[String, MatchDecision]] = {
    val ids = idx.candidates.map(_.candidateId).toSet
    val byPair = idx.candidates
      .flatMap(c =>
        Vector((c.leftId, c.rightId) -> c.candidateId, (c.rightId, c.leftId) -> c.candidateId)
      )
      .groupBy(_._1)
      .map((k, v) => k -> v.map(_._2).distinct)
    val keyed = ds.sortBy(_.decisionId).flatMap { d =>
      d.provenance.sourceRecordIds.find(ids.contains) match {
        case Some(c) => Vector(c -> d)
        case None => byPair.getOrElse((d.sourceId, d.targetId), Vector.empty).map(_ -> d)
      }
    }
    val dup = keyed.groupBy(_._1).collect { case (c, v) if v.size > 1 => c }.toVector.sorted
    if (dup.nonEmpty)
      Left(s"more than one decision for candidate(s): ${dup.take(5).mkString(", ")}")
    else Right(keyed.toMap)
  }

  /** Round robin over the bands, each band in hash order. */
  private def roundRobin(xs: Vector[Classified]): Vector[Classified] = {
    val byBand = Bands.map(b => xs.filter(_.band == b).sortBy(_.hash)) :+
      xs.filterNot(x => Bands.contains(x.band)).sortBy(_.hash)
    val n = if (byBand.isEmpty) 0 else byBand.map(_.size).max
    (0 until n).toVector.flatMap(i => byBand.flatMap(_.lift(i)))
  }

  /**
   * Builds the queue. Every candidate is classified once: its hard-case stratum when it has one,
   * else `<kind>|<path-outcome>`; a candidate without a decision and without a hard-case stratum is
   * classified `<kind>|undecided` and can enter only through `fill`. An undecided candidate with a
   * hard-case stratum can also take that stratum's quota slots (band `none`, NOT EVALUABLE;
   * R-ER-E2a-3 NIT-D). Each stratum takes up to its quota (round robin over score bands, hash order
   * within a band); `fill` then takes the remaining candidates in hash order up to [[Target]].
   * Items are ordered by item ID, a hash independent of sampling ([[itemHash]]), so the order
   * reveals neither the stratum nor its size. Throws when [[join]] fails; the runner uses
   * [[buildChecked]].
   */
  def build(idx: CuratedIndex, decisions: Vector[MatchDecision], target: Int = Target): Queue =
    buildChecked(idx, decisions, target).fold(e => throw new IllegalArgumentException(e), identity)

  /**
   * `target` defaults to [[Target]]; the runner always uses the default. Another target changes
   * only the `fill` quota ([[strataFor]]), so a queue built at a smaller target is a subset of one
   * built at a larger target, with the same item IDs, splits, sampling reasons, primary strata and
   * bands.
   */
  def buildChecked(
      idx: CuratedIndex,
      decisions: Vector[MatchDecision],
      target: Int = Target
  ): Either[String, Queue] =
    join(idx, decisions).map(byCandidate => buildJoined(idx, byCandidate, target))

  private def buildJoined(
      idx: CuratedIndex,
      byCandidate: Map[String, MatchDecision],
      target: Int
  ): Queue = {
    val strata = strataFor(target)
    val classified = idx.candidates.map { c =>
      val d = byCandidate.get(c.candidateId)
      val group = s"${kindOf(c)}|${d.map(pathOutcome).getOrElse("undecided")}"
      Classified(
        c,
        hardOf(c, idx).getOrElse(group),
        d.map(bandOf).getOrElse(NoBand),
        sampleHash(c.candidateId)
      )
    }
    val fixed = strata.filterNot(_.name == Fill)
    val picked = fixed.foldLeft(Vector.empty[(Classified, String)]) { (acc, s) =>
      acc ++ roundRobin(classified.filter(_.primary == s.name)).take(s.quota).map(_ -> s.name)
    }
    val taken = picked.map(_._1.c.candidateId).toSet
    val fill = classified
      .filterNot(x => taken.contains(x.c.candidateId))
      .sortBy(_.hash)
      .take(math.max(0, target - picked.size))
      .map(_ -> Fill)
    val all = picked ++ fill
    val counts = strata.map { s =>
      val available =
        if (s.name == Fill) classified.size - picked.size
        else classified.count(_.primary == s.name)
      StratumCount(s.name, s.quota, available, all.count(_._2 == s.name))
    }
    // H20 Q1 (a): one weighting cell per (primary stratum, band) of every classified candidate;
    // sampled counts quota and fill items alike (see CellCount). Selection is unchanged.
    val order = fixed.map(_.name).zipWithIndex.toMap
    val bandOrder = (Bands :+ NoBand).zipWithIndex.toMap
    val cells = classified
      .groupBy(x => (x.primary, x.band))
      .toVector
      .sortBy { case ((p, b), _) =>
        (order.getOrElse(p, order.size), p, bandOrder.getOrElse(b, bandOrder.size), b)
      }
      .map { case ((p, b), members) =>
        val n = all.count((x, _) => x.primary == p && x.band == b)
        CellCount(p, b, members.size, members.size, n)
      }
    val items = all
      .map((x, s) =>
        QueueItem(
          itemIdOf(x.c.candidateId),
          x.c.candidateId,
          splitOf(x.c.candidateId),
          s,
          Evidence.row(x.c, idx),
          x.c.provenance.sourceRecordIds,
          x.band,
          x.primary
        )
      )
      .sortBy(_.itemId)
    Queue(
      items,
      counts,
      classified.size,
      idx.candidates.count(c => byCandidate.contains(c.candidateId)),
      cells
    )
  }
}
