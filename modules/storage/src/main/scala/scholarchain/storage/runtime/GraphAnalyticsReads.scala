package scholarchain.storage.runtime

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.model.*
import scholarchain.storage.graph.{
  AffiliationRow,
  CypherQueries,
  FilterEntityRow,
  RuntimeCypher,
  WorkAuthorCountRow
}
import scholarchain.storage.ports.{GraphQuery, StoreError}
import scholarchain.storage.retry.ErrorClass

/**
 * The resolution of a topic, venue or institution filter text (STORAGE.md section 17.4): every
 * match with its ID, in ID order. `RESOLVED` with one match, `AMBIGUOUS` with two or more (never
 * resolved silently), `NOT_FOUND` with none.
 */
final case class FilterResolution(
    kind: FilterKind,
    text: String,
    status: ResolutionStatus,
    matches: Vector[FilterEntityRow]
) {

  /** The core eligibility filter when exactly one entity matched. */
  def eligibilityFilter: Option[EligibilityFilter] =
    Option.when(status == ResolutionStatus.Resolved)(
      EligibilityFilter(kind, text, matches.headOption.map(_.id))
    )
}

/** A bounded list of cross-community edges of one community (section 17.6). */
final case class CommunityEdges(
    communityId: String,
    windowLabel: String,
    total: Int,
    complete: Boolean,
    rows: Vector[TableRow[CrossCommunityEdge]]
)

/**
 * A precomputed `PathEvidence` read for a requested pair (STORAGE.md section 17.6; review R-C9 m2).
 * `row` is the stored record, unchanged: its `sourceResearcherId`, `targetResearcherId`,
 * `researcherIds` and `pathId` keep the stored direction, which is the direction of any
 * `GRAPH_PATH` evidence built from it (core: `PATH_LENGTH` and `PATH_HOP` follow the cited path's
 * direction). `reversed` is true when the stored record is for the reversed pair (stored source =
 * requested target); hop indices of the stored path then count from the requested target, never
 * silently from the requested source.
 */
final case class PathEvidenceRead(
    requestedSourceId: String,
    requestedTargetId: String,
    row: TableRow[PathEvidence],
    reversed: Boolean
) {

  /** The stored record. */
  def record: PathEvidence = row.record

  /**
   * The path's researcher IDs from the requested source to the requested target (the stored
   * `researcherIds`, reversed when [[reversed]]); empty when no path was found. For display only:
   * evidence and hop assertions use the stored order.
   */
  def researcherIdsFromRequestedSource: Vector[String] =
    if (reversed) row.record.researcherIds.reverse else row.record.researcherIds
}

/** The works of a researcher in a window, with total author counts (section 17.6). */
final case class ResearcherWorks(
    researcherId: String,
    windowLabel: String,
    works: Vector[WorkAuthorCountRow]
)

/**
 * Graph analytics reads of one graph run (STORAGE.md section 17.6). Source per item:
 *
 *   - S3 Phase 6 tables ([[GraphTableReader]]): community membership and size, cross-community
 *     edges, bridge metrics (measure and `definitionRef`), coreness, component membership and size,
 *     precomputed `PathEvidence` (`pe1:`). Run-scoped, immutable, cached after the first read.
 *   - Neptune (`RuntimeCypher`): filter-name resolution, researcher affiliations, works of a
 *     researcher with total author counts, works by ID. `GRAPH_UNAVAILABLE` without a graph.
 *
 * Every lookup is bounded; no value is ever presented as filter-restricted.
 */
final class GraphAnalyticsReads(tables: GraphTableReader, graph: Option[GraphQuery]) {

  def graphRunId: String = tables.graphRunId

  private def g: Either[StoreError, GraphQuery] =
    graph.toRight(
      StoreError(ErrorClass.MissingResource, "GRAPH_UNAVAILABLE", "this read needs Neptune")
    )

  private def researcher(id: String): Either[StoreError, String] =
    StableIds
      .validateAny(StableIds.ResearcherKinds, id)
      .left
      .map(m => StoreError.validation("INVALID_RESEARCHER_ID", m))
      .map(_ => id)

  private def one[A](
      rows: Vector[TableRow[A]],
      what: String
  ): Either[StoreError, Option[TableRow[A]]] =
    if (rows.size > 1)
      Left(StoreError.validation("DUPLICATE_RECORD", s"more than one $what row"))
    else Right(rows.headOption)

  /** Community membership (with `communitySize`) of a researcher in a window. */
  def community(
      researcherId: String,
      windowLabel: String
  ): Either[StoreError, Option[TableRow[CommunityMembership]]] =
    researcher(researcherId).flatMap(_ =>
      tables
        .communities(windowLabel)
        .flatMap(rs => one(rs.filter(_.record.researcherId == researcherId), "community"))
    )

  /** Component membership (with `componentSize`) of a researcher in a window. */
  def component(
      researcherId: String,
      windowLabel: String
  ): Either[StoreError, Option[TableRow[ComponentMembership]]] =
    researcher(researcherId).flatMap(_ =>
      tables
        .components(windowLabel)
        .flatMap(rs => one(rs.filter(_.record.researcherId == researcherId), "component"))
    )

  /** k-core number of a researcher in a window. */
  def coreness(
      researcherId: String,
      windowLabel: String
  ): Either[StoreError, Option[TableRow[Coreness]]] =
    researcher(researcherId).flatMap(_ =>
      tables
        .kcore(windowLabel)
        .flatMap(rs => one(rs.filter(_.record.researcherId == researcherId), "kcore"))
    )

  /** Every bridge measure of a researcher in a window, in measure wire order. */
  def bridges(
      researcherId: String,
      windowLabel: String
  ): Either[StoreError, Vector[TableRow[BridgeMetric]]] =
    researcher(researcherId).flatMap(_ =>
      tables.bridges(windowLabel).flatMap { rs =>
        val mine = rs.filter(_.record.researcherId == researcherId).sortBy(_.record.measure.wire)
        if (mine.map(_.record.measure).distinct.size != mine.size)
          Left(StoreError.validation("DUPLICATE_RECORD", "a bridge measure repeats"))
        else Right(mine)
      }
    )

  /**
   * Cross-community edges of a community in a window, ordered by joint publication count
   * descending, then the other community ID ascending (byte-wise); at most `limit` (1..100) rows,
   * `complete = false` when more exist.
   */
  def crossCommunityEdges(
      communityId: String,
      windowLabel: String,
      limit: Int
  ): Either[StoreError, CommunityEdges] =
    if (limit < 1 || limit > RuntimeCypher.MaxCrossCommunityEdges)
      Left(
        StoreError.validation(
          "INVALID_LIMIT",
          s"limit $limit is outside 1..${RuntimeCypher.MaxCrossCommunityEdges}"
        )
      )
    else
      researcher(communityId).flatMap(_ =>
        tables.crossCommunityEdges(windowLabel).map { rs =>
          def other(e: CrossCommunityEdge) =
            if (e.communityA == communityId) e.communityB else e.communityA
          val mine = rs
            .filter(r => r.record.communityA == communityId || r.record.communityB == communityId)
            .sortWith { (a, b) =>
              val (ja, jb) = (a.record.jointPublicationCount, b.record.jointPublicationCount)
              if (ja != jb) ja > jb
              else IdEncoding.compareUtf8(other(a.record), other(b.record)) < 0
            }
          CommunityEdges(communityId, windowLabel, mine.size, mine.size <= limit, mine.take(limit))
        }
      )

  /**
   * Precomputed `PathEvidence` of a pair in a window: the record with this source and target, or
   * failing that the record of the reversed pair (`None` when Phase 6 computed neither). The result
   * says which one it is ([[PathEvidenceRead.reversed]]); the stored record is never rewritten.
   */
  def pathEvidence(
      sourceId: String,
      targetId: String,
      windowLabel: String
  ): Either[StoreError, Option[PathEvidenceRead]] =
    for {
      _ <- researcher(sourceId)
      _ <- researcher(targetId)
      rs <- tables.pathEvidence(windowLabel)
      exact <- one(
        rs.filter(r =>
          r.record.sourceResearcherId == sourceId && r.record.targetResearcherId == targetId
        ),
        "path evidence"
      )
      reversed <- one(
        rs.filter(r =>
          r.record.sourceResearcherId == targetId && r.record.targetResearcherId == sourceId
        ),
        "path evidence"
      )
    } yield exact
      .map(PathEvidenceRead(sourceId, targetId, _, reversed = false))
      .orElse(reversed.map(PathEvidenceRead(sourceId, targetId, _, reversed = true)))

  /** N1-N3: every topic, venue or institution whose name matches `text`. */
  def resolveFilter(kind: FilterKind, text: String): Either[StoreError, FilterResolution] =
    for {
      q <- g
      call <- RuntimeCypher.byName(kind, text, graphRunId)
      rows <- CypherQueries.run(q, call)
      ms <- RuntimeCypher.decodeFilterEntities(rows)
    } yield FilterResolution(
      kind,
      text,
      ms.size match {
        case 0 => ResolutionStatus.NotFound
        case 1 => ResolutionStatus.Resolved
        case _ => ResolutionStatus.Ambiguous
      },
      ms
    )

  /** A1: institutions of a researcher (identity disambiguation). */
  def affiliations(researcherId: String): Either[StoreError, Vector[AffiliationRow]] =
    for {
      q <- g
      call <- RuntimeCypher.affiliations(researcherId, graphRunId)
      rows <- CypherQueries.run(q, call)
      out <- RuntimeCypher.decodeAffiliations(rows)
    } yield out

  /** W1: works of a researcher in a window with total author counts (at most 100). */
  def researcherWorks(
      researcherId: String,
      windowLabel: String
  ): Either[StoreError, ResearcherWorks] =
    for {
      q <- g
      call <- RuntimeCypher.researcherWorks(researcherId, windowLabel, graphRunId)
      rows <- CypherQueries.run(q, call)
      ws <- RuntimeCypher.decodeWorks(rows, RuntimeCypher.MaxResearcherWorks)
    } yield ResearcherWorks(researcherId, windowLabel, ws)

  /**
   * W2: works by ID with total author counts, for example the `maxTeamWorkIds` of a metric record
   * (team-size evidence: the author count is not M_r, which is authors - 1). A requested work that
   * is not in the graph run is absent from the result.
   */
  def works(workIds: Vector[String]): Either[StoreError, Vector[WorkAuthorCountRow]] =
    for {
      q <- g
      call <- RuntimeCypher.worksById(workIds, graphRunId)
      rows <- CypherQueries.run(q, call)
      ws <- RuntimeCypher.decodeWorks(rows, RuntimeCypher.MaxWorkIds)
    } yield ws
}
