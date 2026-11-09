package scholarchain.core

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.model.*

/**
 * Synthetic samples of the Phase 4 pre-entity-resolution records (CONTRACTS.md section 5.3;
 * proposed, awaiting human sign-off). They extend the frozen DBLP sample work of [[Samples]]
 * (`conf/example/CarberryS24`, two authors) and a synthetic OpenAlex work `W1000000001`. Feature
 * names and the feature-set version are illustrative placeholders: the Hadoop stage owns the
 * feature definitions. Every sample is valid; tests derive invalid variants with `copy`.
 */
object Phase4Samples {

  private def get[A](e: Either[String, A]): A = e.fold(m => throw new AssertionError(m), identity)

  val FeatureSet = "example-feature-set-1"
  val OpenAlexWork = "W1000000001"

  val sourceWorkId: String = get(StableIds.sourceWork(SourceType.Dblp, Samples.DblpKey))
  val openAlexMention2: String = get(StableIds.authorMention(SourceType.OpenAlex, OpenAlexWork, 2))

  /** Derived provenance of the Hadoop run (DBLP input only). */
  def hadoopProvenance(sourceIds: Vector[String], upstream: Vector[SnapshotRef]): Provenance =
    Provenance(
      sourceType = SourceType.ScholarChain,
      snapshot = Samples.BatchRunSnapshot,
      sourceRecordIds = IdEncoding.sortedDistinct(sourceIds),
      runId = Samples.BatchRunId,
      schemaVersion = 1,
      upstreamSnapshots = upstream,
      policyVersion = None
    )

  val dblpUpstream: Vector[SnapshotRef] = Vector(SnapshotRef(SourceType.Dblp, Samples.DblpSnapshot))

  val mentionTeam: MentionTeam = MentionTeam(
    sourceWorkId = sourceWorkId,
    schemaVersion = 1,
    source = SourceType.Dblp,
    sourceRecordId = Samples.DblpKey,
    workId = Samples.workId,
    year = Some(2024),
    mentionIds = Vector(Samples.mention1, Samples.mention2),
    authorCount = 2,
    provenance = hadoopProvenance(Vector(sourceWorkId), dblpUpstream)
  )

  val mentionAuthorship: MentionAuthorship = MentionAuthorship(
    mentionId = Samples.mention2,
    schemaVersion = 1,
    sourceWorkId = sourceWorkId,
    source = SourceType.Dblp,
    sourceRecordId = Samples.DblpKey,
    workId = Samples.workId,
    position = 2,
    authorCount = 2,
    year = Some(2024),
    provenance = hadoopProvenance(Vector(sourceWorkId), dblpUpstream)
  )

  /** The single pair of the two-author team, as [[MentionPairs.expand]] builds it. */
  val mentionPair: MentionPairCandidate = {
    val (a, b) = get(scholarchain.core.ids.Pairs.canonical(Samples.mention1, Samples.mention2))
    MentionPairCandidate(
      pairId = get(StableIds.mentionPair(a, b)),
      schemaVersion = 1,
      mentionA = a,
      mentionB = b,
      positionA = if (a == Samples.mention1) 1 else 2,
      positionB = if (b == Samples.mention1) 1 else 2,
      teamSize = 2,
      sourceWorkId = sourceWorkId,
      source = SourceType.Dblp,
      sourceRecordId = Samples.DblpKey,
      workId = Samples.workId,
      year = Some(2024),
      provenance = hadoopProvenance(Vector(sourceWorkId), dblpUpstream)
    )
  }

  val matchCandidate: MatchCandidate = {
    val (l, r) = get(scholarchain.core.ids.Pairs.canonical(Samples.mention2, openAlexMention2))
    MatchCandidate(
      candidateId = get(
        StableIds.matchCandidate(MatchCandidateKind.MentionMention, l, r, FeatureSet)
      ),
      schemaVersion = 1,
      candidateKind = MatchCandidateKind.MentionMention,
      leftId = l,
      rightId = r,
      blockKeys = IdEncoding.sortedDistinct(
        Vector("name-surname-initial-v1:sample a", "title-prefix3-v1:a synthetic study")
      ),
      features = Map("nameExact" -> 1.0, "titleTokenJaccard" -> 1.0, "yearDistance" -> 0.0),
      featureSetVersion = FeatureSet,
      provenance = hadoopProvenance(
        Vector(l, r),
        Vector(
          SnapshotRef(SourceType.Dblp, Samples.DblpSnapshot),
          SnapshotRef(SourceType.OpenAlex, Samples.OpenAlexSnapshot)
        )
      )
    )
  }

  val CrossrefSnapshot = "2026-09-01"
  val CrossrefDoi = "10.5555/12345678"

  /** Provenance of a record read from one Crossref work (the source's own provenance). */
  val crossrefProvenance: Provenance = Provenance(
    sourceType = SourceType.Crossref,
    snapshot = CrossrefSnapshot,
    sourceRecordIds = Vector(CrossrefDoi),
    runId = Samples.BatchRunId,
    schemaVersion = 1,
    upstreamSnapshots = Vector.empty,
    policyVersion = None
  )

  /**
   * A Semantic Scholar-style corpus ID in a Crossref `alternative-id` (P4-3; CONTRACTS.md section
   * 5.6). The value is invented (the `CorpusId:9999999990NN` shape of
   * `datasets/schemas/phase4-fixtures.md`) and is preserved opaque: core does not recognise it.
   */
  val unsupportedIdentifier: UnsupportedIdentifier = UnsupportedIdentifier(
    schemaVersion = 1,
    source = SourceType.Crossref,
    sourceRecordId = CrossrefDoi,
    fieldPath = "alternative-id[0]",
    rawNamespace = "alternative-id",
    rawValue = "CorpusId:999999999001",
    reason = UnsupportedIdentifierReason.UnsupportedNamespace,
    coreNamespace = None,
    provenance = crossrefProvenance
  )
}
