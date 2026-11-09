package scholarchain.hadoop.jobs

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.model.*

/**
 * Pure functions of job 6 (README Phase 4 job 6), used by the mappers and reducers and tested
 * directly. They reproduce the reference semantics of core's `MentionPairs` (CONTRACTS.md section
 * 4.5) without materializing a whole team's pairs in memory.
 */
object Teams {

  /** Derived (`SCHOLARCHAIN`) provenance of a record built from one source work (section 5.1). */
  def derivedProvenance(
      sourceWorkId: String,
      upstream: SnapshotRef,
      runId: String
  ): Either[String, Provenance] =
    RunIds.snapshotLabel(runId).map { label =>
      Provenance(
        sourceType = SourceType.ScholarChain,
        snapshot = label,
        sourceRecordIds = Vector(sourceWorkId),
        runId = runId,
        schemaVersion = SchemaVersions.Current,
        upstreamSnapshots = Vector(upstream),
        policyVersion = None
      )
    }

  /** The team of one work: its `am1:` mention IDs in position order. */
  def teamOf(w: WorkRecord, runId: String): Either[String, MentionTeam] =
    for {
      sw <- StableIds.sourceWork(w.source, w.sourceRecordId)
      p <- derivedProvenance(sw, SnapshotRef(w.source, w.provenance.snapshot), runId)
    } yield MentionTeam(
      sourceWorkId = sw,
      schemaVersion = SchemaVersions.Current,
      source = w.source,
      sourceRecordId = w.sourceRecordId,
      workId = w.workId,
      year = w.year,
      mentionIds = w.authors.map(_.mentionId),
      authorCount = w.authors.size,
      provenance = p
    )

  /** The author-paper record of position `i` (0-based) of a team. */
  def authorship(t: MentionTeam, i: Int): MentionAuthorship =
    MentionAuthorship(
      mentionId = t.mentionIds(i),
      schemaVersion = SchemaVersions.Current,
      sourceWorkId = t.sourceWorkId,
      source = t.source,
      sourceRecordId = t.sourceRecordId,
      workId = t.workId,
      position = i + 1,
      authorCount = t.authorCount,
      year = t.year,
      provenance = t.provenance
    )

  /**
   * The pair of positions `i < j` (0-based) of a team, in canonical mention order (CONTRACTS.md
   * section 4): the same record `MentionPairs.expand` builds for that pair.
   */
  def pair(t: MentionTeam, i: Int, j: Int): Either[String, MentionPairCandidate] = {
    val (x, y) = (t.mentionIds(i), t.mentionIds(j))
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
        teamSize = t.authorCount,
        sourceWorkId = t.sourceWorkId,
        source = t.source,
        sourceRecordId = t.sourceRecordId,
        workId = t.workId,
        year = t.year,
        provenance = t.provenance
      )
    }
  }

  /**
   * Calls `f` for every unordered pair of positions of the team, in position order (i, then j);
   * exactly n(n-1)/2 calls. Returns the number of pairs, or the first error.
   */
  def foreachPair(t: MentionTeam)(f: MentionPairCandidate => Unit): Either[String, Long] = {
    val n = t.authorCount
    var count = 0L
    var i = 0
    while (i < n) {
      var j = i + 1
      while (j < n) {
        pair(t, i, j) match {
          case Left(m) => return Left(m)
          case Right(p) => f(p); count += 1
        }
        j += 1
      }
      i += 1
    }
    Right(count)
  }

  private def snapshotKey(s: SnapshotRef): String = s"${s.sourceType.wire}\u0000${s.snapshot}"

  /**
   * Union of two derived provenances of the same record read from two source snapshots: every field
   * but `sourceRecordIds` and `upstreamSnapshots` must be equal, those two are unioned and sorted
   * (the CONTRACTS.md section 4.3 provenance merge, which core keeps private). Used only when one
   * source work appears in several input snapshots of one run.
   */
  def mergeProvenance(x: Provenance, y: Provenance): Either[String, Provenance] =
    if (
      x.sourceType != y.sourceType || x.snapshot != y.snapshot || x.runId != y.runId ||
      x.schemaVersion != y.schemaVersion || x.policyVersion != y.policyVersion
    ) Left("provenance differs in a field other than sourceRecordIds and upstreamSnapshots")
    else
      Right(
        x.copy(
          sourceRecordIds = IdEncoding.sortedDistinct(x.sourceRecordIds ++ y.sourceRecordIds),
          upstreamSnapshots = (x.upstreamSnapshots ++ y.upstreamSnapshots).distinct
            .sortWith((p, q) => IdEncoding.compareUtf8(snapshotKey(p), snapshotKey(q)) < 0)
        )
      )

  /** Merges records that must be equal except for provenance (else a conflict message). */
  def mergeAll[A](
      xs: Vector[A],
      provenance: A => Provenance,
      withProvenance: (A, Provenance) => A
  ): Either[String, A] =
    xs.tail.foldLeft[Either[String, A]](Right(xs.head)) { (acc, x) =>
      acc.flatMap { a =>
        if (withProvenance(a, provenance(x)) != x)
          Left("records with the same key differ in fields other than provenance")
        else mergeProvenance(provenance(a), provenance(x)).map(withProvenance(a, _))
      }
    }
}
