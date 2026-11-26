package scholarchain.storage.repo

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.QueryAuditRecord
import scholarchain.core.validation.Validation
import scholarchain.core.validation.RuntimeValidators.given
import scholarchain.storage.ports.*

/**
 * Query audit records (core `QueryAuditRecord`, CONTRACTS.md section 5.17; STORAGE.md section
 * 17.8), stored as an item type of the existing `QuerySession` table (section 4.3): `pk`
 * `AUDIT#<qp1:…>`, `sk` `AUDIT`. One audit per query ID; the plan and answer items of the request
 * stay under the request run's partition. Written with `putIdempotent` (put-if-absent with hash
 * compare, as section 2.4): the same record again is `Unchanged`, another record for the same query
 * is `Conflict(CONTENT_CONFLICT)`, never overwritten. No TTL (an audit is never disposable). Read
 * by query ID with one strongly consistent `GetItem`, hash-checked and validated.
 */
final class QueryAudits(ops: KeyValueOps, itemThresholdBytes: Long) {

  import QueryAudits.*

  def item(r: QueryAuditRecord): Either[StoreError, Item] =
    Validation.validate(r) match {
      case Left(es) =>
        Left(StoreError.validation("INVALID_RECORD", es.map(_.toString).mkString("; ")))
      case Right(_) =>
        val json = Json.canonical(r)
        ItemCodec.checkSize(
          ItemCodec.common(
            key(r.queryId),
            json,
            r.schemaVersion,
            r.provenance.runId,
            r.provenance.sourceRecordIds
          ) ++ Map(
            "itemType" -> AttrValue.S(ItemType),
            "queryId" -> AttrValue.S(r.queryId),
            "answerId" -> AttrValue.S(r.answerId),
            "graphRunId" -> AttrValue.S(r.graphRunId),
            "answerSha256" -> AttrValue.S(r.answerSha256),
            "recordedAt" -> AttrValue.S(r.recordedAt)
          ),
          itemThresholdBytes
        )
    }

  /** Put-if-absent with hash compare. */
  def put(r: QueryAuditRecord): Either[StoreError, Tracked[IdempotentOutcome]] =
    item(r).flatMap(ops.putIdempotent)

  /** The audit of a query, or `None`. */
  def get(queryId: String): Either[StoreError, Option[QueryAuditRecord]] =
    StableIds.validate(IdKind.QueryPlan, queryId) match {
      case Left(m) => Left(StoreError.validation("INVALID_QUERY_ID", m))
      case Right(_) =>
        ops.get(key(queryId), consistent = true).flatMap {
          case None => Right(None)
          case Some(i) =>
            for {
              json <- ItemCodec.verifiedRecord(i)
              r <- Json
                .parse[QueryAuditRecord](json)
                .left
                .map(m => StoreError.validation("CORRUPT_ITEM", m))
              _ <- Validation
                .validate(r)
                .left
                .map(es =>
                  StoreError.validation("INVALID_RECORD", es.map(_.toString).mkString("; "))
                )
              _ <-
                if (r.queryId == queryId) Right(())
                else Left(StoreError.validation("CORRUPT_ITEM", "the audit names another query"))
            } yield Some(r)
        }
    }
}

object QueryAudits {

  val PkPrefix: String = "AUDIT#"
  val Sk: String = "AUDIT"
  val ItemType: String = "QUERY_AUDIT"

  def key(queryId: String): ItemKey = ItemKey(PkPrefix + queryId, Sk)
}
