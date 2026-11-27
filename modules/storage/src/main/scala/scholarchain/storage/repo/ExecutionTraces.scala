package scholarchain.storage.repo

import scholarchain.core.ids.IdKind
import scholarchain.core.json.Json
import scholarchain.core.model.QueryExecutionTrace
import scholarchain.core.validation.ApiValidators.given
import scholarchain.storage.ports.*

/**
 * Execution traces (core `QueryExecutionTrace`, CONTRACTS.md section 5.18, decision D10-D5;
 * STORAGE.md section 18.5) in the existing `QuerySession` table: `pk` `TRACE#<qp1:…>`, `sk`
 * `TRACE`. One trace per query: `putIdempotent` (the same trace again is `Unchanged`, another trace
 * for the query `Conflict(CONTENT_CONFLICT)`, never overwritten). Storage stores what the producer
 * recorded and cannot check that a `RECORDED` value happened (rag's obligation). No TTL.
 */
final class ExecutionTraces(ops: KeyValueOps, itemThresholdBytes: Long) {

  import ExecutionTraces.*

  def put(t: QueryExecutionTrace): Either[StoreError, Tracked[IdempotentOutcome]] =
    for {
      _ <- RecordItems.validated(t)
      item <- ItemCodec.checkSize(
        ItemCodec.common(
          key(t.queryId),
          Json.canonical(t),
          t.schemaVersion,
          t.runId,
          t.provenance.sourceRecordIds
        ) ++ Map(
          "itemType" -> AttrValue.S(ItemType),
          "queryId" -> AttrValue.S(t.queryId),
          "recordedAt" -> AttrValue.S(t.recordedAt)
        ),
        itemThresholdBytes
      )
      out <- ops.putIdempotent(item)
    } yield out

  /** The trace of a query (strongly consistent, hash-checked, validated), or `None`. */
  def get(queryId: String): Either[StoreError, Option[QueryExecutionTrace]] =
    RecordItems.requireId("INVALID_QUERY_ID", IdKind.QueryPlan, queryId).flatMap { _ =>
      ops.get(key(queryId), consistent = true).flatMap {
        case None => Right(None)
        case Some(i) =>
          RecordItems.decode[QueryExecutionTrace](i).flatMap { t =>
            if (t.queryId == queryId) Right(Some(t))
            else Left(RecordItems.corrupt("the trace names another query"))
          }
      }
    }
}

object ExecutionTraces {
  val PkPrefix: String = "TRACE#"
  val Sk: String = "TRACE"
  val ItemType: String = "EXECUTION_TRACE"

  def key(queryId: String): ItemKey = ItemKey(PkPrefix + queryId, Sk)
}
