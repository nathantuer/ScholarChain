package scholarchain.storage.runtime

import scholarchain.core.ids.{IdEncoding, RunIds}
import scholarchain.core.json.RankingEvidence
import scholarchain.core.model.*
import scholarchain.core.validation.{RuntimeValidators, Validation}
import scholarchain.core.validation.Validators.given
import scholarchain.storage.graph.{CandidateCap, CypherQueries, RuntimeCypher}
import scholarchain.storage.ports.{GraphQuery, StoreError}
import scholarchain.storage.repo.{ArtifactRegistry, ResearcherMetricCache, StoreInstance}
import scholarchain.storage.retry.ErrorClass

/** A ranking request (section 17.2). `filter`, when set, must carry exactly one resolved ID. */
final case class RankingRequest(
    metric: CollaborationMetric,
    windowLabel: String,
    filter: Option[EligibilityFilter],
    limit: Int
)

/** The active graph run of a store (section 4.5, `ACTIVE`); `NO_ACTIVE_RUN` when none is set. */
object ActiveGraphRun {
  def of(registry: ArtifactRegistry, store: StoreInstance): Either[StoreError, String] =
    registry
      .active(store)
      .flatMap(
        _.toRight(StoreError.missing("NO_ACTIVE_RUN", s"no ACTIVE graph run for ${store.pk}"))
      )
}

/**
 * Exact rankings over the complete eligible set of one window (STORAGE.md section 17.2;
 * human-retained safeguard 1, decision S3), never a filter over a globally truncated top-K.
 *
 *   - Unfiltered: the candidates are every `ResearcherMetricsV2` row of the window, read from the
 *     graph run's `metrics/type=researcher-collaboration/window=<w>/` table ([[GraphTableReader]]).
 *     The manifest's `records` counts give the set size before any download; above the cap the
 *     result is incomplete and nothing is read.
 *   - Filtered (topic, venue, institution): the eligible set comes from the Neptune eligibility
 *     templates E1-E3 (`RuntimeCypher`, one row beyond the cap detects overflow); every eligible
 *     researcher's metrics are then read from `ResearcherMetricCache` with
 *     [[ResearcherMetricCache.getMany]] (one `GetItem` each, never a `Scan`).
 *
 * Values are always whole-window values; the filter only selects eligibility.
 *
 * The result is the core [[RankingRecord]] itself (D9-2, review R-C9 M2): `position` (the place in
 * the total order), the competition `rank`, the canonical `valueText` ([[Rankings.render]]), the
 * value source ([[RankingSourceRef]], `S3` or `DYNAMODB`) and every eligible researcher without a
 * row in `excluded`, with its reason (review R-C9 M1):
 *
 *   - `MISSING_METRIC_RECORD`: eligible, but no metric record exists. The ranking is incomplete
 *     (`complete = false`, `incompleteReason = MISSING_METRICS`, no rows).
 *   - `NO_METRIC_VALUE`: the record exists but has no value for the metric (no coreness, no bridge
 *     score). The ranking stays complete over the rankable researchers and carries the exclusion,
 *     which a consumer must disclose.
 *
 * Order and ties are decided on the canonical value (a `BigDecimal` of `valueText`), never on the
 * raw double (review R-C9 m8). Every returned record passes the core `rankingRecord` validator;
 * [[ExactRankings.evidence]] wraps it in its `RANKING` evidence item.
 */
final class ExactRankings(
    tables: GraphTableReader,
    graph: Option[GraphQuery],
    metricCache: ResearcherMetricCache,
    metricTableName: String,
    val candidateCap: Int
) {

  require(
    candidateCap >= 1 && candidateCap <= CandidateCap.Max,
    s"candidate cap $candidateCap is outside 1..${CandidateCap.Max}"
  )

  def graphRunId: String = tables.graphRunId

  private def bad(code: String, msg: String) = Left(StoreError.validation(code, msg))

  private case class Candidate(
      m: ResearcherMetricsV2,
      source: RankingSourceRef
  )

  def rank(req: RankingRequest): Either[StoreError, RankingRecord] =
    for {
      _ <- ExactRankings
        .valueOf(req.metric)
        .toRight(
          StoreError.validation(
            "UNSUPPORTED_RANKING_METRIC",
            s"${req.metric.wire} is not a rankable metric (core Rankings.RankableMetrics)"
          )
        )
      _ <-
        if (req.limit >= 1 && req.limit <= ExactRankings.MaxLimit) Right(())
        else bad("INVALID_LIMIT", s"limit ${req.limit} is outside 1..${ExactRankings.MaxLimit}")
      _ <-
        if (TimeWindow.isWindowLabel(req.windowLabel)) Right(())
        else bad("INVALID_WINDOW_LABEL", s"'${req.windowLabel}' is not a window label")
      _ <-
        if (RunIds.isValid(graphRunId)) Right(())
        else bad("INVALID_RUN_ID", s"'$graphRunId' is not a run ID")
      out <- req.filter match {
        case None => unfiltered(req)
        case Some(f) => filtered(req, f)
      }
      checked <- ExactRankings.validated(out)
    } yield checked

  private def empty(req: RankingRequest, source: String): RankingRecord =
    RankingRecord(
      schemaVersion = Rankings.SchemaVersion,
      metric = req.metric,
      bridgeMeasure = Option.when(req.metric == CollaborationMetric.BridgeScore)(
        ExactRankings.DefaultBridgeMeasure
      ),
      windowLabel = req.windowLabel,
      graphRunId = graphRunId,
      metricPolicyVersion = None,
      metricScope = MetricScope.WholeWindow,
      eligibilityFilter = req.filter,
      source = source,
      candidateCap = candidateCap,
      limit = req.limit,
      eligibleSetSize = None,
      evaluated = 0L,
      complete = false,
      incompleteReason = None,
      rows = Vector.empty,
      tiesAtCut = Vector.empty,
      excluded = Vector.empty
    )

  private def unfiltered(req: RankingRequest): Either[StoreError, RankingRecord] =
    tables.recordCount(GraphTable.ResearcherMetrics, req.windowLabel).flatMap { n =>
      val base = empty(req, ExactRankings.SourceS3WindowTable).copy(eligibleSetSize = Some(n))
      if (n > candidateCap.toLong)
        Right(base.copy(incompleteReason = Some(ExactRankings.CapExceeded)))
      else
        tables.metrics(req.windowLabel).flatMap { rows =>
          if (rows.size.toLong != n)
            bad(
              "RECORD_COUNT_MISMATCH",
              s"the manifest lists $n metric records for ${req.windowLabel}, the table has " +
                s"${rows.size}"
            )
          else {
            val cs = rows.map(r =>
              Candidate(
                r.record,
                RankingSourceRef(
                  "S3",
                  r.file.path,
                  s"${r.record.researcherId}#${req.windowLabel}",
                  r.file.sha256
                )
              )
            )
            ranked(req, base, cs, Vector.empty)
          }
        }
    }

  private def filtered(
      req: RankingRequest,
      f: EligibilityFilter
  ): Either[StoreError, RankingRecord] =
    for {
      id <- f.resolvedId.toRight(
        StoreError.validation(
          "FILTER_NOT_RESOLVED",
          s"the ${f.kind.wire} filter has no resolved ID (resolve it first; ambiguity is the caller's)"
        )
      )
      g <- graph.toRight(
        StoreError(
          ErrorClass.MissingResource,
          "GRAPH_UNAVAILABLE",
          "filtered rankings need the Neptune eligibility queries"
        )
      )
      cap <- CandidateCap.forCap(candidateCap)
      call <- RuntimeCypher.eligible(f.kind, Vector(id), req.windowLabel, graphRunId, cap)
      rows <- CypherQueries.run(g, call)
      eligible <- RuntimeCypher.decodeEligible(rows)
      base = empty(req, ExactRankings.SourceNeptuneDynamoDb)
      out <-
        if (eligible.size > candidateCap)
          Right(base.copy(incompleteReason = Some(ExactRankings.CapExceeded)))
        else
          metricCache.getMany(eligible, graphRunId, req.windowLabel, candidateCap).flatMap { b =>
            val cs = b.found.map(h =>
              Candidate(
                h.record,
                RankingSourceRef(
                  "DYNAMODB",
                  metricTableName,
                  s"${h.key.pk}|${h.key.sk}",
                  h.contentSha256
                )
              )
            )
            ranked(req, base.copy(eligibleSetSize = Some(eligible.size.toLong)), cs, b.missing)
          }
    } yield out

  private def ranked(
      req: RankingRequest,
      base: RankingRecord,
      cs: Vector[Candidate],
      missingMetrics: Vector[String]
  ): Either[StoreError, RankingRecord] = {
    val value = ExactRankings.valueOf(req.metric).get
    val policies = cs.map(_.m.policyVersion).distinct
    val measures =
      if (req.metric == CollaborationMetric.BridgeScore)
        cs.filter(c => value(c.m).isDefined).flatMap(_.m.bridgeMeasure).distinct
      else Vector.empty
    val ids = cs.map(_.m.researcherId) ++ missingMetrics
    val wrongWindow = cs.find(c => c.m.windowLabel != req.windowLabel)
    val wrongRun = cs.find(c => c.m.provenance.runId != graphRunId)
    if (wrongWindow.isDefined)
      bad("WINDOW_MISMATCH", s"a candidate record is of window ${wrongWindow.get.m.windowLabel}")
    else if (wrongRun.isDefined)
      bad("GRAPH_RUN_MISMATCH", "a candidate record is of another graph run")
    else if (ids.distinct.size != ids.size)
      bad("DUPLICATE_RECORD", "a researcher has more than one candidate metric record")
    else if (policies.size > 1)
      bad("POLICY_MISMATCH", s"candidate records carry policies ${policies.sorted.mkString(", ")}")
    else if (measures.size > 1)
      bad(
        "MEASURE_MISMATCH",
        s"bridge scores of measures ${measures.map(_.wire).sorted.mkString(", ")}"
      )
    else {
      val excluded = (
        missingMetrics.map(RankingExclusion(_, RankingExclusionReason.MissingMetricRecord)) ++
          cs.filter(c => value(c.m).isEmpty)
            .map(c => RankingExclusion(c.m.researcherId, RankingExclusionReason.NoMetricValue))
      ).sortWith((a, b) => IdEncoding.compareUtf8(a.researcherId, b.researcherId) < 0)
      val described = base.copy(
        bridgeMeasure = base.bridgeMeasure.map(d => measures.headOption.getOrElse(d)),
        metricPolicyVersion = policies.headOption,
        evaluated = cs.size.toLong,
        excluded = excluded
      )
      if (missingMetrics.nonEmpty)
        // R-C9 M1: an eligible researcher was not evaluated, so the ranking is not exact.
        Right(described.copy(incompleteReason = Some(ExactRankings.MissingMetrics)))
      else
        canonicalOrder(req, cs.flatMap(c => value(c.m).map(v => (c, v)))).map { all =>
          val top = all.take(req.limit)
          val ties = top.lastOption.fold(Vector.empty[RankingRow])(last =>
            all.drop(req.limit).takeWhile(r => ExactRankings.sameValue(r, last))
          )
          described.copy(complete = true, rows = top, tiesAtCut = ties)
        }
    }
  }

  /**
   * Renders every value with [[Rankings.render]], then orders on the canonical value (descending)
   * and researcher ID (ascending, byte-wise), with positions and competition ranks (R-C9 m8).
   */
  private def canonicalOrder(
      req: RankingRequest,
      withValue: Vector[(Candidate, Double)]
  ): Either[StoreError, Vector[RankingRow]] = {
    val rendered = withValue.map { (c, v) =>
      Rankings.render(req.metric, v).map(t => (c, t, BigDecimal(t)))
    }
    rendered.collectFirst { case Left(m) => m } match {
      case Some(m) => bad("UNRENDERABLE_VALUE", m)
      case None =>
        val sorted =
          rendered.collect { case Right(x) => x }.sortWith { case ((a, _, va), (b, _, vb)) =>
            val c = va.compare(vb)
            if (c != 0) c > 0
            else IdEncoding.compareUtf8(a.m.researcherId, b.m.researcherId) < 0
          }
        val values = sorted.map(_._3)
        Right(sorted.zipWithIndex.map { case ((c, text, v), i) =>
          RankingRow(
            position = i + 1,
            rank = values.indexWhere(_.compare(v) == 0) + 1,
            researcherId = c.m.researcherId,
            valueText = text,
            source = c.source,
            sourceRecordIds = c.m.provenance.sourceRecordIds
          )
        })
    }
  }
}

object ExactRankings {

  /** Largest `limit` (core `PlanParameters.MaxLimit`). */
  val MaxLimit: Int = PlanParameters.MaxLimit

  /** Default candidate cap. */
  val DefaultCandidateCap: Int = 5000

  /** `incompleteReason`: the eligible set (or the window table) is larger than the cap. */
  val CapExceeded: String = "CANDIDATE_CAP_EXCEEDED"

  /** `incompleteReason`: an eligible researcher has no metric record (R-C9 M1). */
  val MissingMetrics: String = "MISSING_METRICS"

  val SourceS3WindowTable: String = "S3_WINDOW_TABLE"
  val SourceNeptuneDynamoDb: String = "NEPTUNE_ELIGIBILITY_DYNAMODB_METRICS"

  /**
   * The `bridgeMeasure` of a `BRIDGE_SCORE` ranking when no evaluated record carries a bridge score
   * (for example an incomplete ranking that read nothing). Phase 6 writes every
   * `ResearcherMetricsV2.bridgeScore` under `PARTICIPATION_COEFFICIENT`
   * (`metrics.bridge-score-measure`); when records carry a measure, theirs is used.
   */
  val DefaultBridgeMeasure: BridgeMeasure = BridgeMeasure.ParticipationCoefficient

  /**
   * The value of a rankable metric, or `None` for a metric outside core `Rankings.RankableMetrics`.
   */
  def valueOf(metric: CollaborationMetric): Option[ResearcherMetricsV2 => Option[Double]] =
    if (!Rankings.RankableMetrics.contains(metric)) None
    else
      metric match {
        case CollaborationMetric.PublicationCount => Some(m => Some(m.publicationCount.toDouble))
        case CollaborationMetric.DistinctCoauthorCount =>
          Some(m => Some(m.distinctCoauthorCount.toDouble))
        case CollaborationMetric.TotalCoauthorOccurrences =>
          Some(m => Some(m.totalCoauthorOccurrences.toDouble))
        case CollaborationMetric.AverageCoauthorsPerPaper =>
          Some(m => Some(m.averageCoauthorsPerPaper))
        case CollaborationMetric.MaximumCoauthorsOnOnePaper =>
          Some(m => Some(m.maximumCoauthorsOnOnePaper.toDouble))
        case CollaborationMetric.WeightedDegree => Some(m => Some(m.weightedDegree))
        case CollaborationMetric.BridgeScore => Some(_.bridgeScore)
        case CollaborationMetric.Coreness => Some(_.coreness.map(_.toDouble))
        case _ => None
      }

  /** Whether two rows hold the same canonical value. */
  def sameValue(a: RankingRow, b: RankingRow): Boolean =
    BigDecimal(a.valueText).compare(BigDecimal(b.valueText)) == 0

  /** The record when it passes the core `rankingRecord` rules, else `INVALID_RANKING_RECORD`. */
  def validated(r: RankingRecord): Either[StoreError, RankingRecord] = {
    val es = RuntimeValidators.rankingRecord("$", r)
    if (es.isEmpty) Right(r)
    else
      Left(StoreError.validation("INVALID_RANKING_RECORD", es.map(_.toString).mkString("; ")))
  }

  /**
   * The `RANKING` evidence item that carries `r` (core `RankingEvidence.item`), checked with the
   * core `EvidenceItem` rules. `provenance` is the runtime provenance of the request that read the
   * ranking (its `sourceRecordIds` name the graph run or the ranked records).
   */
  def evidence(r: RankingRecord, provenance: Provenance): Either[StoreError, EvidenceItem] =
    for {
      _ <- validated(r)
      item <- RankingEvidence
        .item(r, provenance)
        .left
        .map(m => StoreError.validation("INVALID_RANKING_EVIDENCE", m))
      ok <- Validation
        .validate(item)
        .left
        .map(es =>
          StoreError.validation("INVALID_RANKING_EVIDENCE", es.map(_.toString).mkString("; "))
        )
    } yield ok
}
