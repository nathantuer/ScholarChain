package scholarchain.core.model

import scholarchain.core.ids.{IdEncoding, Pairs, StableIds}
import scholarchain.core.validation.{Validation, Validators}

/**
 * Deterministic consolidation of duplicate coauthor pairs (CONTRACTS.md section 4.3). Status:
 * approved by the human 2026-11-07 (D1, CONTRACTS.md section 10 item 4).
 *
 * Two candidates for the same canonical pair merge into one: `workIds` (dated works) is the sorted,
 * distinct union (so the same work counted twice is counted once), `firstYear` is the minimum,
 * `lastYear` is the maximum. `undatedWorkIds` is the sorted, distinct union minus any work that is
 * dated in either input. Provenance merges by union of `sourceRecordIds` and `upstreamSnapshots`
 * (sorted); every other provenance field must be equal, otherwise the merge is rejected. The merge
 * is commutative, associative and idempotent, so the result does not depend on input order or on
 * how a distributed job groups its inputs.
 */
object PairConsolidation {

  /**
   * Builds a single-work candidate in canonical order from two researcher IDs in any order. A work
   * without a year (`year = None`) becomes an undated work of the pair (CONTRACTS.md section 4.4).
   */
  def candidate(
      researcherX: String,
      researcherY: String,
      workId: String,
      year: Option[Int],
      provenance: Provenance
  ): Either[String, CoauthorPairCandidate] =
    Pairs
      .canonical(researcherX, researcherY)
      .map((a, b) =>
        year match {
          case Some(y) =>
            CoauthorPairCandidate(
              a,
              b,
              SchemaVersions.Current,
              Vector(workId),
              Vector.empty,
              Some(y),
              Some(y),
              provenance
            )
          case None =>
            CoauthorPairCandidate(
              a,
              b,
              SchemaVersions.Current,
              Vector.empty,
              Vector(workId),
              None,
              None,
              provenance
            )
        }
      )

  private def snapshotKey(s: SnapshotRef): String = s"${s.sourceType.wire}\u0000${s.snapshot}"

  /**
   * The provenance merge of CONTRACTS.md sections 4.3 and 4.5, shared by every stage that merges
   * records read twice: `sourceRecordIds` become the sorted, distinct union (byte-wise UTF-8, NFC)
   * and `upstreamSnapshots` the distinct union sorted by (source wire value, snapshot); every other
   * field must be equal, otherwise the merge is rejected. Commutative, associative and idempotent.
   * Public since Phase 4 C0 (visibility only; behaviour unchanged).
   */
  def mergeProvenance(x: Provenance, y: Provenance): Either[String, Provenance] =
    if (
      x.sourceType != y.sourceType || x.snapshot != y.snapshot || x.runId != y.runId ||
      x.schemaVersion != y.schemaVersion || x.policyVersion != y.policyVersion
    )
      Left("cannot merge provenance from different sources, snapshots, runs, versions or policies")
    else
      Right(
        x.copy(
          sourceRecordIds = IdEncoding.sortedDistinct(x.sourceRecordIds ++ y.sourceRecordIds),
          upstreamSnapshots = (x.upstreamSnapshots ++ y.upstreamSnapshots).distinct
            .sortWith((p, q) => IdEncoding.compareUtf8(snapshotKey(p), snapshotKey(q)) < 0)
        )
      )

  private def minOpt(a: Option[Int], b: Option[Int]): Option[Int] =
    (a.toVector ++ b.toVector).minOption

  private def maxOpt(a: Option[Int], b: Option[Int]): Option[Int] =
    (a.toVector ++ b.toVector).maxOption

  /** Merges two candidates of the same canonical pair. */
  def merge(
      x: CoauthorPairCandidate,
      y: CoauthorPairCandidate
  ): Either[String, CoauthorPairCandidate] =
    if (x.researcherA != y.researcherA || x.researcherB != y.researcherB)
      Left(
        s"cannot merge different pairs (${x.researcherA}, ${x.researcherB}) and " +
          s"(${y.researcherA}, ${y.researcherB})"
      )
    else if (x.schemaVersion != y.schemaVersion)
      Left("cannot merge candidates with different schema versions")
    else
      mergeProvenance(x.provenance, y.provenance).map { p =>
        val dated = IdEncoding.sortedDistinct(x.workIds ++ y.workIds)
        val datedSet = dated.toSet
        x.copy(
          workIds = dated,
          undatedWorkIds =
            IdEncoding.sortedDistinct(x.undatedWorkIds ++ y.undatedWorkIds).filterNot(datedSet),
          firstYear = minOpt(x.firstYear, y.firstYear),
          lastYear = maxOpt(x.lastYear, y.lastYear),
          provenance = p
        )
      }

  /**
   * Consolidates any number of candidates: one result per canonical pair, sorted by (A, B) in
   * byte-wise UTF-8 order. Every candidate must already be canonical: a candidate stored as (B, A)
   * or as a self-pair is reported as an error ([[Pairs.check]]), never swapped and never grouped
   * separately. Fails with every such error, or on the first pair whose candidates cannot be
   * merged.
   */
  def consolidate(
      candidates: Iterable[CoauthorPairCandidate]
  ): Either[String, Vector[CoauthorPairCandidate]] = {
    val all = candidates.toVector
    val pairErrors = all.zipWithIndex.flatMap { (c, i) =>
      Pairs.check(c.researcherA, c.researcherB).map(m => s"candidate $i: $m")
    }
    if (pairErrors.nonEmpty) Left(pairErrors.mkString("; "))
    else {
      val groups = all.groupBy(c => (c.researcherA, c.researcherB))
      val keys = groups.keys.toVector.sortWith { (p, q) =>
        val c = IdEncoding.compareUtf8(p._1, q._1)
        if (c != 0) c < 0 else IdEncoding.compareUtf8(p._2, q._2) < 0
      }
      keys.foldLeft[Either[String, Vector[CoauthorPairCandidate]]](Right(Vector.empty)) {
        (acc, key) =>
          acc.flatMap { done =>
            val group = groups(key)
            group.tail
              .foldLeft[Either[String, CoauthorPairCandidate]](Right(group.head))((m, c) =>
                m.flatMap(merge(_, c))
              )
              .map(done :+ _)
          }
      }
    }
  }

  /**
   * Builds the consolidated CoauthorEdge for a candidate in a graph window. The candidate must be
   * canonical, must have at least one dated work, and its years must lie inside the window (the
   * caller builds the candidate from the window's dated works plus the pair's undated works). Lists
   * at most `maxListedWorks` work IDs (the smallest in byte order); when more exist,
   * `workIdsComplete` is false and `supportingWorksRef` must be given. Undated works are excluded
   * and counted in `excludedUndatedWorkCount`. The result is checked with the CoauthorEdge
   * validator, so a `Right` always validates.
   */
  def toEdge(
      c: CoauthorPairCandidate,
      windowStartYear: Int,
      windowEndYear: Int,
      policyVersion: String,
      maxListedWorks: Int,
      supportingWorksRef: Option[String],
      provenance: Provenance
  ): Either[String, CoauthorEdge] = {
    import Validators.given
    for {
      _ <- Pairs.check(c.researcherA, c.researcherB).toLeft(())
      _ <- if (maxListedWorks < 1) Left("maxListedWorks must be at least 1") else Right(())
      years <- (c.firstYear, c.lastYear) match {
        case (Some(f), Some(l)) if c.workIds.nonEmpty => Right((f, l))
        case _ =>
          Left(
            s"pair (${c.researcherA}, ${c.researcherB}) has no dated joint work; " +
              s"${c.undatedWorkIds.size} undated works are excluded and no windowed edge is built"
          )
      }
      _ <-
        if (years._1 < windowStartYear || years._2 > windowEndYear)
          Left(
            s"candidate years ${years._1}..${years._2} lie outside the window " +
              s"$windowStartYear..$windowEndYear"
          )
        else Right(())
      works = IdEncoding.sortedDistinct(c.workIds)
      complete = works.size <= maxListedWorks
      _ <-
        if (!complete && supportingWorksRef.isEmpty)
          Left("supportingWorksRef is required when the work list is truncated")
        else Right(())
      id <- StableIds.coauthorEdge(
        c.researcherA,
        c.researcherB,
        windowStartYear,
        windowEndYear,
        policyVersion
      )
      edge = CoauthorEdge(
        edgeId = id,
        schemaVersion = SchemaVersions.Current,
        researcherA = c.researcherA,
        researcherB = c.researcherB,
        windowStartYear = windowStartYear,
        windowEndYear = windowEndYear,
        policyVersion = policyVersion,
        jointPublicationCount = works.size.toLong,
        firstCollaborationYear = years._1,
        lastCollaborationYear = years._2,
        representativeWorkIds = works.take(maxListedWorks),
        workIdsComplete = complete,
        supportingWorksRef = supportingWorksRef,
        excludedUndatedWorkCount = c.undatedWorkIds.size.toLong,
        provenance = provenance
      )
      valid <- Validation.validate(edge).left.map(es => es.mkString("; "))
    } yield valid
  }
}
