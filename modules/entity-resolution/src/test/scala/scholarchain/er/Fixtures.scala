package scholarchain.er

import scholarchain.core.ids.{IdEncoding, Pairs, RunIdGenerator, RunIds, StableIds}
import scholarchain.core.model.*

/** Synthetic, valid core records for entity-resolution tests. No real person or work is named. */
object Fixtures {

  val HadoopRun: String = RunIdGenerator.seeded(7L).nextRunId()
  val ErRun: String = RunIdGenerator.seeded(11L).nextRunId()
  val DecidedAt: String = "2026-11-15T12:00:00Z"
  val DblpSnapshot: String = "2026-10-01"
  val OpenAlexSnapshot: String = "2026-09-30"
  val FeatureSet: String = "hadoop-preliminary-features-v1"

  // ORCID's documented example iD (fictional researcher), and a second valid iD.
  val OrcidA: String = "0000-0002-1825-0097"
  val OrcidB: String = "0000-0001-5109-3700"

  def right[A](e: Either[String, A]): A = e.fold(m => throw new AssertionError(m), identity)

  def mention(key: String, position: Int, source: SourceType = SourceType.Dblp): String =
    right(StableIds.authorMention(source, key, position))

  def sourceWork(key: String, source: SourceType = SourceType.Dblp): String =
    right(StableIds.sourceWork(source, key))

  def candidate(kind: MatchCandidateKind, x: String, y: String): MatchCandidate = {
    val (l, r) = right(Pairs.canonical(x, y))
    MatchCandidate(
      candidateId = right(StableIds.matchCandidate(kind, l, r, FeatureSet)),
      schemaVersion = 1,
      candidateKind = kind,
      leftId = l,
      rightId = r,
      blockKeys = Vector(
        if (kind == MatchCandidateKind.WorkWork) "title-prefix3-v1:a synthetic study"
        else "name-surname-initial-v1:doe j"
      ),
      features = Map("sameSource" -> 0.0, "blockKeyCount" -> 1.0),
      featureSetVersion = FeatureSet,
      provenance = Provenance(
        sourceType = SourceType.ScholarChain,
        snapshot = right(RunIds.snapshotLabel(HadoopRun)),
        sourceRecordIds = IdEncoding.sortedDistinct(Vector(l, r)),
        runId = HadoopRun,
        schemaVersion = 1,
        upstreamSnapshots = Vector(
          SnapshotRef(SourceType.Dblp, DblpSnapshot),
          SnapshotRef(SourceType.OpenAlex, OpenAlexSnapshot)
        ),
        policyVersion = None
      )
    )
  }

  val MentionA: String = mention("conf/example/DoeA24", 1)
  val MentionB: String = mention("conf/example/DoeB25", 2)
  val WorkA: String = sourceWork("conf/example/DoeA24")
  val WorkB: String = sourceWork("journals/example/DoeB25")

  val MentionCandidate: MatchCandidate =
    candidate(MatchCandidateKind.MentionMention, MentionA, MentionB)
  val WorkCandidate: MatchCandidate = candidate(MatchCandidateKind.WorkWork, WorkA, WorkB)

  private def sourceProvenance(source: SourceType, key: String): Provenance =
    Provenance(
      sourceType = source,
      snapshot = if (source == SourceType.OpenAlex) OpenAlexSnapshot else DblpSnapshot,
      sourceRecordIds = Vector(key),
      runId = HadoopRun,
      schemaVersion = 1,
      upstreamSnapshots = Vector.empty,
      policyVersion = None
    )

  /** A work-level occurrence (`WORK_ID`) on a DBLP record. */
  def workOcc(key: String, namespace: String, value: String): ExactIdentifierOccurrence =
    ExactIdentifierOccurrence(
      schemaVersion = 1,
      namespace = namespace,
      value = value,
      relation = IdentifierRelation.WorkId,
      source = SourceType.Dblp,
      sourceRecordId = key,
      sourceWorkId = Some(sourceWork(key)),
      position = None,
      mentionId = None,
      fieldPath = s"ee[0].$namespace",
      provenance = sourceProvenance(SourceType.Dblp, key)
    )

  /** An author-level occurrence (`AUTHOR_ID`) at a position of a DBLP record. */
  def authorOcc(
      key: String,
      position: Int,
      namespace: String,
      value: String
  ): ExactIdentifierOccurrence =
    ExactIdentifierOccurrence(
      schemaVersion = 1,
      namespace = namespace,
      value = value,
      relation = IdentifierRelation.AuthorId,
      source = SourceType.Dblp,
      sourceRecordId = key,
      sourceWorkId = Some(sourceWork(key)),
      position = Some(position),
      mentionId = Some(mention(key, position)),
      fieldPath = s"author[${position - 1}].$namespace",
      provenance = sourceProvenance(SourceType.Dblp, key)
    )
}
