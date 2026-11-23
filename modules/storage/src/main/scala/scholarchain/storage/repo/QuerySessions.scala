package scholarchain.storage.repo

import scholarchain.core.json.Json
import scholarchain.core.model.{AnswerResponse, QueryPlan}
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.validation.Validators.given
import scholarchain.storage.ports.*
import upickle.default.ReadWriter

/**
 * `QuerySession` (STORAGE.md section 4.3): the runtime's per-request plans and answers. `pk` is the
 * runtime request run ID (the run `StableIds.queryPlan` hashes, `provenance.runId`); `sk` is
 * `PLAN#<qp1:…>` or `ANSWER#<an1:…>`. Nothing a claim cites is disposable: plan and answer items
 * never carry `expiresAt`, and a write that asks for one is refused `TTL_ON_CITED_ITEM` (ruling
 * O9). Saved with `putIdempotent` (the IDs are content-derived); a session is read with a paged
 * `Query` (bound 100).
 */
final class QuerySessions(ops: KeyValueOps, itemThresholdBytes: Long, sessionBound: Int = 100) {

  import QuerySessions.*

  private def save[A: ReadWriter: Validator](
      a: A,
      runId: String,
      sk: String,
      queryId: String,
      provenanceIds: Vector[String],
      createdAt: String,
      expiresAt: Option[Long]
  ): Either[StoreError, Tracked[IdempotentOutcome]] =
    if (expiresAt.isDefined)
      Left(
        StoreError.validation(
          "TTL_ON_CITED_ITEM",
          "plans and answers are cited by claims and never expire (section 4.3)"
        )
      )
    else
      Validation.validate(a) match {
        case Left(es) =>
          Left(StoreError.validation("INVALID_RECORD", es.map(_.toString).mkString("; ")))
        case Right(_) =>
          val item =
            ItemCodec.common(ItemKey(runId, sk), Json.canonical(a), 1, runId, provenanceIds) ++
              Map("queryId" -> AttrValue.S(queryId), "createdAt" -> AttrValue.S(createdAt))
          ItemCodec.checkSize(item, itemThresholdBytes).flatMap(ops.putIdempotent)
      }

  /** Saves a plan under its own request run. `expiresAt` must be `None`. */
  def savePlan(
      plan: QueryPlan,
      createdAt: String,
      expiresAt: Option[Long] = None
  ): Either[StoreError, Tracked[IdempotentOutcome]] =
    save(
      plan,
      plan.provenance.runId,
      PlanPrefix + plan.queryId,
      plan.queryId,
      plan.provenance.sourceRecordIds,
      createdAt,
      expiresAt
    )

  /** Saves an answer under its own request run. `expiresAt` must be `None`. */
  def saveAnswer(
      answer: AnswerResponse,
      createdAt: String,
      expiresAt: Option[Long] = None
  ): Either[StoreError, Tracked[IdempotentOutcome]] =
    save(
      answer,
      answer.provenance.runId,
      AnswerPrefix + answer.answerId,
      answer.queryId,
      answer.provenance.sourceRecordIds :+ answer.evidenceBundleId,
      createdAt,
      expiresAt
    )

  private def read[A: ReadWriter](key: ItemKey): Either[StoreError, Option[A]] =
    ops.get(key, consistent = true).flatMap {
      case None => Right(None)
      case Some(i) =>
        ItemCodec
          .verifiedRecord(i)
          .flatMap(j => Json.parse[A](j).left.map(m => StoreError.validation("CORRUPT_ITEM", m)))
          .map(Some(_))
    }

  def plan(runId: String, queryId: String): Either[StoreError, Option[QueryPlan]] =
    read[QueryPlan](ItemKey(runId, PlanPrefix + queryId))

  def answer(runId: String, answerId: String): Either[StoreError, Option[AnswerResponse]] =
    read[AnswerResponse](ItemKey(runId, AnswerPrefix + answerId))

  /** Every item of a request run, paged, bounded. */
  def session(runId: String): Either[StoreError, Vector[Item]] =
    ops.queryAll(runId, None, sessionBound)
}

object QuerySessions {
  val PlanPrefix = "PLAN#"
  val AnswerPrefix = "ANSWER#"

  /** The TTL attribute name reserved for transient session state only (none is defined now). */
  val ExpiresAt = "expiresAt"
}
