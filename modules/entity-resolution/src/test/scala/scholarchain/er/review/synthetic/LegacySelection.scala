package scholarchain.er.review.synthetic

import scholarchain.core.model.{MatchCandidate, MatchCandidateKind, MatchDecision}
import scholarchain.er.input.CuratedIndex
import scholarchain.er.review.ReviewQueue

/**
 * A frozen copy of the selection logic of `ReviewQueue.buildJoined` as it was before work order
 * ER-E2aR2 (the version reviewed in R-ER-E2a-2, `ReviewQueue.scala:335-387`). ER-E2aR2 changes only
 * the weighting cells and the sealed fields; this copy computes, from that earlier code and not by
 * hand, the item IDs, item order, splits, sampling reasons and selected candidates that the changed
 * generator must still produce. Test code only; it never reads or writes a label.
 */
object LegacySelection {

  /** (item ID, candidate ID, split, sampling reason), in queue order. */
  final case class Item(itemId: String, candidateId: String, split: String, stratum: String)

  private final case class Classified(
      c: MatchCandidate,
      primary: String,
      band: String,
      hash: String
  )

  private def hardOf(c: MatchCandidate, idx: CuratedIndex): Option[String] = {
    val bib = idx.bibliography
    if (c.candidateKind == MatchCandidateKind.WorkWork)
      for {
        l <- bib.works.get(c.leftId)
        r <- bib.works.get(c.rightId)
        h <- ReviewQueue.hardWorks(l, r)
      } yield h
    else
      for {
        l <- bib.mentions.get(c.leftId)
        r <- bib.mentions.get(c.rightId)
        h <- ReviewQueue.hardNames(
          l.rawName,
          Some(l.provenance.sourceType),
          r.rawName,
          Some(r.provenance.sourceType)
        )
      } yield h
  }

  private def roundRobin(xs: Vector[Classified]): Vector[Classified] = {
    val byBand = ReviewQueue.Bands.map(b => xs.filter(_.band == b).sortBy(_.hash)) :+
      xs.filterNot(x => ReviewQueue.Bands.contains(x.band)).sortBy(_.hash)
    val n = if (byBand.isEmpty) 0 else byBand.map(_.size).max
    (0 until n).toVector.flatMap(i => byBand.flatMap(_.lift(i)))
  }

  /**
   * `target` (ER-F3): the earlier code read `ReviewQueue.Target`, which was 300; the frozen copy
   * takes it as a parameter so that the 300-item selection can be computed after the target moved
   * to 360. Nothing else changed.
   */
  def items(
      idx: CuratedIndex,
      decisions: Vector[MatchDecision],
      target: Int = ReviewQueue.Target
  ): Vector[Item] = {
    val byCandidate =
      ReviewQueue.join(idx, decisions).fold(e => throw new AssertionError(e), identity)
    val classified = idx.candidates.map { c =>
      val d = byCandidate.get(c.candidateId)
      val group =
        s"${ReviewQueue.kindOf(c)}|${d.map(ReviewQueue.pathOutcome).getOrElse("undecided")}"
      Classified(
        c,
        hardOf(c, idx).getOrElse(group),
        d.map(ReviewQueue.bandOf).getOrElse(ReviewQueue.NoBand),
        ReviewQueue.sampleHash(c.candidateId)
      )
    }
    val fixed = ReviewQueue.Strata.filterNot(_.name == ReviewQueue.Fill)
    val picked = fixed.foldLeft(Vector.empty[(Classified, String)]) { (acc, s) =>
      acc ++ roundRobin(classified.filter(_.primary == s.name)).take(s.quota).map(_ -> s.name)
    }
    val taken = picked.map(_._1.c.candidateId).toSet
    val fill = classified
      .filterNot(x => taken.contains(x.c.candidateId))
      .sortBy(_.hash)
      .take(math.max(0, target - picked.size))
      .map(_ -> ReviewQueue.Fill)
    (picked ++ fill)
      .map((x, s) =>
        Item(
          ReviewQueue.itemIdOf(x.c.candidateId),
          x.c.candidateId,
          ReviewQueue.splitOf(x.c.candidateId),
          s
        )
      )
      .sortBy(_.itemId)
  }
}
