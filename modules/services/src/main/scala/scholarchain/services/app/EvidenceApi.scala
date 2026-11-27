package scholarchain.services.app

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.model.{EvidenceBundle, EvidenceItem, Provenance}
import scholarchain.services.http.{Reply, RequestContext}
import scholarchain.services.resilience.GuardedReads

/**
 * The Evidence API (README "GET /v1/evidence/{evidenceId}"; SERVICES.md section 2). Every item is
 * served from the stored bundle that holds it and is always presented as that bundle's and that
 * query's copy (STORAGE.md section 18.4, per-occurrence index; CONTRACTS.md section 5.18: the same
 * `ev1:` ID in two queries has the same identity but may have another score or provenance).
 *
 *   - `GET /v1/evidence/{evidenceId}`: the occurrence the index returns first, the one with the
 *     byte-wise smallest (`queryId`, `bundleId`) (`occurrence` = `FIRST_BY_QUERY_ID`). A later
 *     query whose ID sorts lower can change which occurrence is shown, never the item's identity.
 *   - `GET /v1/queries/{queryId}/evidence`: the exact items of that query's own stored bundles
 *     (`occurrence` = `QUERY`), never another query's copy.
 */
final class EvidenceApi(stores: ServiceStores, reads: GuardedReads) {

  private def valid(kind: IdKind, id: Option[String], code: String): Either[Reply, String] =
    id.filter(s => StableIds.validate(kind, s).isRight).toRight(Reply.error(code))

  private def read[A](op: => Either[scholarchain.storage.ports.StoreError, A]): Either[Reply, A] =
    reads.call(op).left.map(f => Reply.Error(ErrorMapping.read(f)))

  /** `GET /v1/evidence/{evidenceId}`. */
  def byId(ctx: RequestContext): Reply =
    (for {
      id <- valid(IdKind.Evidence, ctx.params.get("evidenceId"), "INVALID_EVIDENCE_ID")
      entry <- read(stores.evidenceIndex.lookup(id))
        .flatMap(_.toRight(Reply.error("EVIDENCE_NOT_FOUND")))
      bundle <- read(stores.bundles.get(entry.queryId, entry.bundleId))
        // The index is written after its bundle (RAG.md 13.14), so a missing bundle or item is
        // an inconsistency, never a "not found".
        .flatMap(_.toRight(Reply.error("INTERNAL_ERROR")))
      item <- bundle.items.find(_.evidenceId == id).toRight(Reply.error("INTERNAL_ERROR"))
    } yield EvidenceApi.render(item, bundle, EvidenceApi.FirstByQueryId)).fold(
      identity,
      Reply.Json(200, _)
    )

  /** `GET /v1/queries/{queryId}/evidence`. */
  def forQuery(ctx: RequestContext): Reply =
    (for {
      qid <- valid(IdKind.QueryPlan, ctx.params.get("queryId"), "INVALID_QUERY_ID")
      bundles <- read(stores.bundles.forQuery(qid))
      _ <- Either.cond(bundles.nonEmpty, (), Reply.error("QUERY_NOT_FOUND"))
    } yield {
      val sorted = bundles.sortBy(_.bundleId)
      ujson.Obj(
        "queryId" -> qid,
        "bundleIds" -> ujson.Arr.from(sorted.map(b => ujson.Str(b.bundleId))),
        "evidence" -> ujson.Arr.from(
          sorted.flatMap(b => b.items.map(i => EvidenceApi.render(i, b, EvidenceApi.QueryScoped)))
        ),
        "links" -> ujson.Obj("explain" -> Rendering.explainPath(qid))
      )
    }).fold(identity, Reply.Json(200, _))
}

object EvidenceApi {

  /** `occurrence` of the bare route: the index's first occurrence by (`queryId`, `bundleId`). */
  val FirstByQueryId: String = "FIRST_BY_QUERY_ID"

  /** `occurrence` of the per-query route: exactly the named query's copy. */
  val QueryScoped: String = "QUERY"

  /** Longest `text` served ("compact supporting content"); `textTruncated` says when cut. */
  val MaxTextChars: Int = 2000

  /**
   * README evidence fields that no stored record holds. They are listed in `notStored` instead of
   * being filled: no per-item text hash or text object URI is stored (`chunkId` is the text pointer
   * of a `TEXT_CHUNK`; the `sourceUri` of a `RANKING` is the content address of its text).
   */
  val NotStored: Vector[String] = Vector("textHash", "textS3Uri")

  private def opt(s: Option[String]): ujson.Value = s.fold(ujson.Null)(ujson.Str(_))

  def provenance(p: Provenance): ujson.Value = upickle.default.writeJs(p)

  /** One stored item, as the copy of `bundle` and its query. */
  def render(i: EvidenceItem, bundle: EvidenceBundle, occurrence: String): ujson.Value = {
    val text = i.text.map(_.take(MaxTextChars))
    ujson.Obj(
      "evidenceId" -> i.evidenceId,
      "queryId" -> bundle.queryId,
      "bundleId" -> bundle.bundleId,
      "occurrence" -> occurrence,
      "evidenceType" -> i.evidenceType.wire,
      "workId" -> opt(i.workId),
      "sourceDataset" -> i.provenance.sourceType.wire,
      "sourceRecordIds" -> ujson.Arr.from(i.provenance.sourceRecordIds.map(ujson.Str(_))),
      "snapshot" -> i.provenance.snapshot,
      "sourceUri" -> i.sourceUri,
      "chunkId" -> opt(i.chunkId),
      "graphPath" -> i.graphPath.fold(ujson.Null)(gp => ujson.Arr.from(gp.map(ujson.Str(_)))),
      "text" -> opt(text),
      "textTruncated" -> i.text.exists(_.length > MaxTextChars),
      "score" -> i.score,
      "provenance" -> provenance(i.provenance),
      "notStored" -> ujson.Arr.from(NotStored.map(ujson.Str(_))),
      "links" -> ujson.Obj(
        "self" -> Rendering.evidencePath(i.evidenceId),
        "queryEvidence" -> Rendering.queryEvidencePath(bundle.queryId),
        "explain" -> Rendering.explainPath(bundle.queryId)
      )
    )
  }
}
