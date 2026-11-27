package scholarchain.core.json

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.IdEncoding
import scholarchain.core.ids.IdEncoding.Field
import scholarchain.core.model.{ApiIdempotencyRecord, ApiQueryRequest}

/**
 * Content hashes of the Phase 10 API contracts (work order D10-1; CONTRACTS.md section 5.18). Like
 * `AnswerHash`, these are content hashes for comparison and lookup, **not stable IDs**: no ID kind,
 * prefix or ID formula is derived from them, and no stable ID changes.
 */
object ApiHashes {

  /** The canonical form of a request that is hashed: its canonical line JSON (section 6.1). */
  def requestCanonicalForm(request: ApiQueryRequest): String = Json.canonicalLine(request)

  /**
   * SHA-256 (64 lowercase hex) of the UTF-8 bytes of [[requestCanonicalForm]]. Every key is written
   * (null for an absent optional, `[]` for an absent list, `synchronous` for an absent mode), so
   * two requests that read to the same value hash the same, whatever their key order, whitespace or
   * omitted keys.
   */
  def requestSha256(request: ApiQueryRequest): String =
    IdEncoding.sha256Hex(requestCanonicalForm(request).getBytes(StandardCharsets.UTF_8))

  /** Domain tag of [[idempotencyKeySha256]] (not an ID kind). */
  val IdempotencyKeyTag: String = "scholarchain/api-idempotency-key-v1"

  /**
   * SHA-256 of the section 3.1 field encoding of (tag, `callerScope`, `key`): two length-prefixed
   * string fields, so a scope and key pair is never confused with another split of the same
   * characters. `callerScope` is the non-secret identity of the caller (for example the API key ID
   * or principal name, never the raw API key); `key` is the `Idempotency-Key` header value
   * ([[ApiIdempotencyRecord.isValidKey]]). The raw key is never stored.
   */
  def idempotencyKeySha256(callerScope: String, key: String): Either[String, String] =
    if (callerScope.isEmpty || callerScope != callerScope.strip())
      Left("callerScope must be non-empty without leading or trailing whitespace")
    else if (!ApiIdempotencyRecord.isValidKey(key))
      Left(
        s"an Idempotency-Key is 1..${ApiIdempotencyRecord.MaxKeyLength} " +
          "visible ASCII characters"
      )
    else Right(IdEncoding.digest(IdempotencyKeyTag, Seq(Field.Str(callerScope), Field.Str(key))))
}
