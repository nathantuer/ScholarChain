package scholarchain.storage.repo

import java.time.Instant
import scala.util.Try

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.validation.{Validation, ValidationError, Validator}
import scholarchain.storage.ports.*
import upickle.default.ReadWriter

/**
 * Shared decoding and validation of the Phase 10 record items (STORAGE.md section 18): every item
 * holds the canonical core JSON in `record` with its `contentSha256` (section 4), is hash-checked
 * on read and decoded with the core codec and validator, so storage adds no second schema.
 */
private[storage] object RecordItems {

  def invalid(es: Vector[ValidationError]): StoreError =
    StoreError.validation("INVALID_RECORD", es.map(_.toString).mkString("; "))

  def validated[A: Validator](a: A): Either[StoreError, A] =
    Validation.validate(a).left.map(invalid)

  /** `record` of `item`, hash-checked, decoded and validated. */
  def decode[A: ReadWriter: Validator](item: Item): Either[StoreError, A] =
    for {
      json <- ItemCodec.verifiedRecord(item)
      a <- Json.parse[A](json).left.map(m => StoreError.validation("CORRUPT_ITEM", m))
      _ <- validated(a)
    } yield a

  def requireId(code: String, kind: IdKind, s: String): Either[StoreError, String] =
    StableIds.validate(kind, s).left.map(m => StoreError.validation(code, m)).map(_ => s)

  /** An ISO-8601 UTC `Z` instant (the core time format). */
  def instant(path: String, s: String): Either[StoreError, Instant] =
    (if (s.endsWith("Z")) Try(Instant.parse(s)).toOption else None)
      .toRight(StoreError.validation("INVALID_TIME", s"$path '$s' is not an ISO-8601 UTC instant"))

  /** Epoch milliseconds as a fixed-width (15 digit) sort-key component: byte order = time order. */
  def sortableMillis(i: Instant): String = f"${i.toEpochMilli}%015d"

  def corrupt(message: String): StoreError = StoreError.validation("CORRUPT_ITEM", message)
}
