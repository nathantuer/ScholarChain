package scholarchain.core.json

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.model.{EvidenceItem, EvidenceType, Provenance, RankingRecord}

/**
 * How a `RANKING` [[EvidenceItem]] carries a [[RankingRecord]] (D9-2, review R-C9 M2; CONTRACTS.md
 * section 5.17). **No new stable-ID formula:** the item keeps the existing `ev1:` formula. The
 * record travels in the item's fields:
 *
 *   - `text` = [[payload]]: the canonical line JSON of the record ([[Json.canonicalLine]]).
 *   - `sourceUri` = [[sourceUri]]: `urn:scholarchain:ranking:sha256:<hex>`, where `<hex>` is the
 *     SHA-256 (64 lowercase hex) of the UTF-8 bytes of `text`. A content address of the payload,
 *     not an ID kind; unlike the answer hash (`AnswerHash`, never an ID input) it is the
 *     `sourceUri` input of the existing `ev1:` formula, so two different rankings never share an
 *     evidence ID and the evidence ID depends on the payload bytes (uPickle 4.4.3 encoding plus
 *     [[Json.canonicalLine]]). Approved by the human (G9-3); pinned by the vector
 *     `stable-ids/vectors-p9-ranking.json` (CONTRACTS.md section 5.17).
 *   - `workId`, `chunkId` and `graphPath` are null.
 *
 * The `EvidenceItem` validator enforces all of this for every `RANKING` item.
 */
object RankingEvidence {

  /** The URI prefix of a ranking's content address. */
  val UriPrefix: String = "urn:scholarchain:ranking:sha256:"

  /** The `text` of the item: the canonical line JSON of the record. */
  def payload(r: RankingRecord): String = Json.canonicalLine(r)

  /** SHA-256 of the UTF-8 bytes of a payload, 64 lowercase hex characters. */
  def payloadSha256(payload: String): String =
    IdEncoding.sha256Hex(payload.getBytes(StandardCharsets.UTF_8))

  /** The `sourceUri` of the item that carries `payload`. */
  def sourceUriOf(payload: String): String = UriPrefix + payloadSha256(payload)

  /** The `sourceUri` of the item that carries `r`. */
  def sourceUri(r: RankingRecord): String = sourceUriOf(payload(r))

  /**
   * The `RANKING` evidence item that carries `r` (score 1.0, schema version 1). Validate the result
   * with the `EvidenceItem` validator; the provenance must satisfy the common rules.
   */
  def item(r: RankingRecord, provenance: Provenance): Either[String, EvidenceItem] = {
    val text = payload(r)
    val uri = sourceUriOf(text)
    StableIds
      .evidence(EvidenceType.Ranking, uri, None, None, None)
      .map(id =>
        EvidenceItem(
          evidenceId = id,
          schemaVersion = 1,
          evidenceType = EvidenceType.Ranking,
          workId = None,
          sourceUri = uri,
          chunkId = None,
          graphPath = None,
          score = 1.0,
          text = Some(text),
          provenance = provenance
        )
      )
  }

  /** The record carried by a `RANKING` item (parse only; the item validator checks the rest). */
  def record(e: EvidenceItem): Either[String, RankingRecord] =
    if (e.evidenceType != EvidenceType.Ranking)
      Left(s"${e.evidenceType.wire} evidence carries no ranking")
    else
      e.text match {
        case None => Left("RANKING evidence requires text (the ranking record)")
        case Some(t) => Json.parse[RankingRecord](t)
      }
}
