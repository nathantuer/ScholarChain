package scholarchain.storage.repo

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{ResearcherMetricsV2, TimeWindow}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.GraphValidators.given
import scholarchain.storage.ports.*

/** One metric item read by [[ResearcherMetricCache.getMany]], with its key and stored hash. */
final case class MetricHit(record: ResearcherMetricsV2, key: ItemKey, contentSha256: String)

/**
 * Result of a batch metric read (STORAGE.md section 17.7): the items found, in byte-wise researcher
 * ID order, and every requested researcher without an item for the run and window (`missing`).
 */
final case class MetricBatch(found: Vector[MetricHit], missing: Vector[String])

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

  /**
   * Metrics of N researchers in one window of a graph run (STORAGE.md section 17.7): one `GetItem`
   * per distinct researcher, in byte-wise order, refused before any read when more than `bound`
   * (1..5,000) are requested (`RESULT_BOUND_EXCEEDED`). Every item is hash-checked and decoded; an
   * item whose record names another researcher, window or graph run is `CORRUPT_ITEM`. A researcher
   * without an item is listed in `missing`, never dropped silently.
   */
  def getMany(
      researcherIds: Vector[String],
      graphRunId: String,
      windowLabel: String,
      bound: Int = 1000
  ): Either[StoreError, MetricBatch] = {
    val ids = IdEncoding.sortedDistinct(researcherIds)
    if (bound < 1 || bound > ResearcherMetricCache.MaxBatch)
      Left(
        StoreError.validation(
          "INVALID_BOUND",
          s"bound $bound is outside 1..${ResearcherMetricCache.MaxBatch}"
        )
      )
    else if (!RunIds.isValid(graphRunId))
      Left(StoreError.validation("INVALID_RUN_ID", s"'$graphRunId' is not a run ID"))
    else if (!TimeWindow.isWindowLabel(windowLabel))
      Left(StoreError.validation("INVALID_WINDOW_LABEL", s"'$windowLabel' is not a window label"))
    else if (ids.size > bound)
      Left(
        StoreError(
          scholarchain.storage.retry.ErrorClass.Validation,
          "RESULT_BOUND_EXCEEDED",
          s"${ids.size} researchers requested > bound $bound"
        )
      )
    else
      ids.find(i => StableIds.validateAny(StableIds.ResearcherKinds, i).isLeft) match {
        case Some(_) =>
          Left(
            StoreError.validation("INVALID_RESEARCHER_ID", "a requested ID is not a researcher ID")
          )
        case None =>
          ids.foldLeft[Either[StoreError, MetricBatch]](
            Right(MetricBatch(Vector.empty, Vector.empty))
          ) { (acc, id) =>
            acc.flatMap { b =>
              val key = ItemKey(id, s"$graphRunId#$windowLabel")
              ops.get(key, consistent = false).flatMap {
                case None => Right(b.copy(missing = b.missing :+ id))
                case Some(i) =>
                  for {
                    m <- decode(i)
                    h <- ItemRead.s(i, Attr.ContentSha256)
                    _ <-
                      if (
                        m.researcherId == id && m.windowLabel == windowLabel &&
                        m.provenance.runId == graphRunId
                      ) Right(())
                      else
                        Left(
                          StoreError.validation(
                            "CORRUPT_ITEM",
                            s"the item at $id / ${key.sk} holds another researcher, window or run"
                          )
                        )
                  } yield b.copy(found = b.found :+ MetricHit(m, key, h))
              }
            }
          }
      }
  }
}

object ResearcherMetricCache {

  /** Largest batch of [[ResearcherMetricCache.getMany]] (the largest ranking candidate cap). */
  val MaxBatch: Int = 5000
}
