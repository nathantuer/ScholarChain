package scholarchain.services.app

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.model.{AnswerResponse, QueryAuditRecord, QueryExecutionTrace}
import scholarchain.services.http.{Reply, RequestContext}
import scholarchain.services.resilience.GuardedReads
import scholarchain.storage.ports.StoreError

/**
 * The Explain and audit API (README "GET /v1/explain/{queryId}", `audit` scope; decision D10-D5;
 * SERVICES.md section 2). It returns stored records only, serialized exactly as stored with the
 * core codec:
 *
 *   - `audit`: the `QueryAuditRecord` (plan, resolutions, evidence IDs, prompt, schema and model
 *     versions, token counts, stage and total latency, verification status, reason codes);
 *   - `plan`: the audit's normalized `QueryPlan` (the same record, at the top level);
 *   - `executionTrace`: the `QueryExecutionTrace` with every item's availability marker as stored
 *     (`RECORDED`, `NOT_APPLICABLE`, `NOT_INSTRUMENTED`); nothing is filled, inferred or defaulted;
 *   - `claimVerification`: each stored claim's verification outcome and evidence IDs.
 *
 * A record that is not stored is reported with the explicit marker `NOT_STORED` and a null value,
 * never reconstructed. No prompt text, credential or model reasoning is stored, so none can be
 * returned. A query with no stored audit (unknown, or refused before an answer: RAG.md 13.10) is
 * 404 `QUERY_NOT_FOUND`.
 */
final class ExplainApi(stores: ServiceStores, reads: GuardedReads) {

  private def read[A](op: => Either[StoreError, A]): Either[Reply, A] =
    reads.call(op).left.map(f => Reply.Error(ErrorMapping.read(f)))

  /** `GET /v1/explain/{queryId}`. */
  def explain(ctx: RequestContext): Reply =
    (for {
      qid <- ctx.params
        .get("queryId")
        .filter(s => StableIds.validate(IdKind.QueryPlan, s).isRight)
        .toRight(Reply.error("INVALID_QUERY_ID"))
      audit <- read(stores.audits.get(qid)).flatMap(_.toRight(Reply.error("QUERY_NOT_FOUND")))
      trace <- read(stores.traces.get(qid))
      answer <- read(stores.sessions.answer(audit.provenance.runId, audit.answerId))
    } yield ExplainApi.render(audit, trace, answer)).fold(identity, Reply.Json(200, _))
}

object ExplainApi {

  val Stored: String = "STORED"
  val NotStored: String = "NOT_STORED"

  def render(
      audit: QueryAuditRecord,
      trace: Option[QueryExecutionTrace],
      answer: Option[AnswerResponse]
  ): ujson.Value =
    ujson.Obj(
      "queryId" -> audit.queryId,
      "runId" -> audit.provenance.runId,
      "answerId" -> audit.answerId,
      "verificationStatus" -> audit.verificationStatus.wire,
      "plan" -> upickle.default.writeJs(audit.plan),
      "audit" -> upickle.default.writeJs(audit),
      "executionTraceStatus" -> (if (trace.isDefined) Stored else NotStored),
      "executionTrace" -> trace.fold(ujson.Null)(t => upickle.default.writeJs(t)),
      "claimVerification" -> ujson.Obj(
        "status" -> (if (answer.isDefined) Stored else NotStored),
        "claims" -> answer.fold(ujson.Null) { a =>
          ujson.Arr.from(a.claims.sortBy(_.ordinal).map { c =>
            ujson.Obj(
              "claimId" -> c.claimId,
              "ordinal" -> c.ordinal,
              "verificationStatus" -> c.verificationStatus.wire,
              "evidenceIds" -> ujson.Arr.from(c.evidenceIds.map(ujson.Str(_))),
              "uncertainty" -> c.uncertainty.fold(ujson.Null)(ujson.Str(_))
            )
          })
        }
      ),
      "links" -> ujson.Obj("evidence" -> Rendering.queryEvidencePath(audit.queryId))
    )
}
