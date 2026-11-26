package scholarchain.core.json

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.IdEncoding
import scholarchain.core.model.AnswerResponse

/**
 * The answer hash of `QueryAuditRecord.answerSha256` (Phase 9, D9-1; CONTRACTS.md section 5.17):
 * SHA-256 of the UTF-8 bytes of the answer's canonical line JSON ([[Json.canonicalLine]]: every
 * object's keys sorted, no insignificant whitespace, no line terminator), as 64 lowercase hex
 * characters. A content hash for tamper evidence, not a stable ID: it names nothing and no ID is
 * derived from it.
 */
object AnswerHash {

  /** The canonical form that is hashed. */
  def canonicalForm(answer: AnswerResponse): String = Json.canonicalLine(answer)

  def sha256(answer: AnswerResponse): String =
    IdEncoding.sha256Hex(canonicalForm(answer).getBytes(StandardCharsets.UTF_8))
}
