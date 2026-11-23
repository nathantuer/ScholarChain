package scholarchain.storage.repo

import scholarchain.core.ids.RunIds
import scholarchain.core.json.Json
import scholarchain.core.model.ResearcherMetricsV2
import scholarchain.core.validation.Validation
import scholarchain.core.validation.GraphValidators.given
import scholarchain.storage.ports.*

/**
 * `ResearcherMetricCache` (STORAGE.md section 4.6): per-window metrics for a bounded lookup without
 * a graph traversal. `pk` the researcher ID, `sk` `<graphRunId>#<windowLabel>` (the graph run
 * prefix keeps run B from overwriting run A). `record` is the core `ResearcherMetricsV2` JSON
 * (schema version 2); `provenanceIds` are the record's `provenance.sourceRecordIds`. Loaded with
 * `putIdempotent` (never `BatchWriteItem`, which cannot carry a condition `[V7]`).
 */
final class ResearcherMetricCache(
    ops: KeyValueOps,
    itemThresholdBytes: Long,
    windowBound: Int = 32
) {

  def item(m: ResearcherMetricsV2): Either[StoreError, Item] =
    Validation.validate(m) match {
      case Left(es) =>
        Left(StoreError.validation("INVALID_RECORD", es.map(_.toString).mkString("; ")))
      case Right(_) =>
        val graphRunId = m.provenance.runId
        val key = ItemKey(m.researcherId, s"$graphRunId#${m.windowLabel}")
        ItemCodec.checkSize(
          ItemCodec.common(
            key,
            Json.canonical(m),
            m.schemaVersion,
            graphRunId,
            m.provenance.sourceRecordIds
          ) ++ Map(
            "windowLabel" -> AttrValue.S(m.windowLabel),
            "windowStartYear" -> ItemCodec.num(m.windowStartYear.toLong),
            "windowEndYear" -> ItemCodec.num(m.windowEndYear.toLong),
            "graphRunId" -> AttrValue.S(graphRunId)
          ),
          itemThresholdBytes
        )
    }

  def put(m: ResearcherMetricsV2): Either[StoreError, Tracked[IdempotentOutcome]] =
    item(m).flatMap(ops.putIdempotent)

  private def decode(i: Item): Either[StoreError, ResearcherMetricsV2] =
    ItemCodec
      .verifiedRecord(i)
      .flatMap(j =>
        Json.parse[ResearcherMetricsV2](j).left.map(e => StoreError.validation("CORRUPT_ITEM", e))
      )

  /** Metrics of a researcher in one window of a graph run: one `GetItem`. */
  def get(
      researcherId: String,
      graphRunId: String,
      windowLabel: String
  ): Either[StoreError, Option[ResearcherMetricsV2]] =
    if (!RunIds.isValid(graphRunId))
      Left(StoreError.validation("INVALID_RUN_ID", s"'$graphRunId' is not a run ID"))
    else
      ops.get(ItemKey(researcherId, s"$graphRunId#$windowLabel"), consistent = false).flatMap {
        case None => Right(None)
        case Some(i) => decode(i).map(Some(_))
      }

  /** Metrics of a researcher in every window of a graph run: `Query … begins_with(sk, :run#)`. */
  def allWindows(
      researcherId: String,
      graphRunId: String
  ): Either[StoreError, Vector[ResearcherMetricsV2]] =
    if (!RunIds.isValid(graphRunId))
      Left(StoreError.validation("INVALID_RUN_ID", s"'$graphRunId' is not a run ID"))
    else
      ops.queryAll(researcherId, Some(s"$graphRunId#"), windowBound, consistent = false).flatMap {
        items =>
          val ms = items.map(decode)
          ms.collectFirst { case Left(e) => e }.toLeft(ms.collect { case Right(m) => m })
      }
}
