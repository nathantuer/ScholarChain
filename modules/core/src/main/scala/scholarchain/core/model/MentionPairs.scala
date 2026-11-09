package scholarchain.core.model

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.validation.{Validation, Validators}

/**
 * Reference semantics of mention-level pair expansion and consolidation (CONTRACTS.md section 4.5;
 * Phase 4 proposal). Hadoop job 6 implements the expansion in MapReduce; these pure functions
 * define what its output must equal and are used by tests on both sides.
 *
 * Expansion: a team of n authors gives exactly n(n-1)/2 [[MentionPairCandidate]] records, one per
 * unordered pair of positions, each in canonical mention order; a team of 0 or 1 gives none. No
 * pair is ever dropped here: oversize teams are only flagged and counted by the Hadoop stage
 * (configuration `scholarchain.hadoop.oversize-team-threshold`).
 *
 * Consolidation: mention pairs are already one per unordered pair per source work record, because
 * an `am1:` ID names one position of one source work. Records with the same `pairId` can only come
 * from reading one source record twice; they must agree on every field except provenance
 * `sourceRecordIds` and `upstreamSnapshots`, which are unioned (sorted), and any other difference
 * is a conflict error, never a silent choice. Consolidation onto researchers (and so across sources
 * and duplicate works) is Phase 6: map each mention to its researcher, drop self-pairs created by
 * identity resolution, and merge with [[PairConsolidation]] by work ID.
 */
object MentionPairs {

  /** n(n-1)/2, the number of unordered pairs of an n-author team (0 for n < 2). */
  def pairCount(n: Long): Long = if (n < 2) 0L else n * (n - 1) / 2

  /**
   * Every pair of the team, sorted by `pairId` (byte-wise UTF-8). `provenance` is the derived
   * provenance of the run that writes them. Each result is validated; an invalid team or provenance
   * gives every error instead of a partial result.
   */
  def expand(
      team: MentionTeam,
      provenance: Provenance
  ): Either[Vector[String], Vector[MentionPairCandidate]] = {
    val teamErrors = Validators.mentionTeamErrors("$", team).map(_.toString)
    if (teamErrors.nonEmpty) Left(teamErrors)
    else {
      val n = team.authorCount
      val built = for {
        i <- 0 until n
        j <- (i + 1) until n
      } yield {
        val (x, y) = (team.mentionIds(i), team.mentionIds(j))
        val swap = IdEncoding.compareUtf8(x, y) > 0
        val (a, pa, b, pb) = if (swap) (y, j + 1, x, i + 1) else (x, i + 1, y, j + 1)
        StableIds.mentionPair(a, b).map { id =>
          MentionPairCandidate(
            pairId = id,
            schemaVersion = SchemaVersions.Current,
            mentionA = a,
            mentionB = b,
            positionA = pa,
            positionB = pb,
            teamSize = n,
            sourceWorkId = team.sourceWorkId,
            source = team.source,
            sourceRecordId = team.sourceRecordId,
            workId = team.workId,
            year = team.year,
            provenance = provenance
          )
        }
      }
      val (failed, pairs) = built.toVector.partitionMap(identity)
      import Validators.given
      val invalid = pairs.flatMap(p => Validation.errors(p).map(e => s"${p.pairId}: $e"))
      if (failed.nonEmpty || invalid.nonEmpty) Left(failed ++ invalid)
      else Right(pairs.sortWith((p, q) => IdEncoding.compareUtf8(p.pairId, q.pairId) < 0))
    }
  }

  /** Merges two records of the same pair (see the object documentation). */
  def merge(
      x: MentionPairCandidate,
      y: MentionPairCandidate
  ): Either[String, MentionPairCandidate] =
    if (x.copy(provenance = y.provenance) != y)
      Left(s"conflicting records for mention pair ${x.pairId}: fields other than provenance differ")
    else
      PairConsolidation.mergeProvenance(x.provenance, y.provenance).map(p => x.copy(provenance = p))

  /** One record per `pairId`, sorted by `pairId`; every conflict is reported. */
  def consolidate(
      pairs: Iterable[MentionPairCandidate]
  ): Either[Vector[String], Vector[MentionPairCandidate]] = {
    val groups = pairs.toVector.groupBy(_.pairId).toVector.sortWith { (p, q) =>
      IdEncoding.compareUtf8(p._1, q._1) < 0
    }
    val merged = groups.map((_, g) =>
      g.tail.foldLeft[Either[String, MentionPairCandidate]](Right(g.head))((acc, c) =>
        acc.flatMap(merge(_, c))
      )
    )
    val (errors, ok) = merged.partitionMap(identity)
    if (errors.nonEmpty) Left(errors) else Right(ok)
  }
}
