package scholarchain.storage.repo

import java.nio.charset.StandardCharsets

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.ports.*
import scholarchain.storage.retry.{ErrorClass, Retrier}

/** Attribute names shared by every table (STORAGE.md section 4, common rules). */
object Attr {
  val Record = "record"
  val ContentSha256 = "contentSha256"
  val SchemaVersion = "schemaVersion"
  val RunId = "runId"
  val ProvenanceIds = "provenanceIds"
  val State = "state"
  val Version = "version"
}

/** Typed reads of item attributes, with `CORRUPT_ITEM` errors naming the attribute. */
object ItemRead {

  private def corrupt(name: String, what: String): StoreError =
    StoreError.validation("CORRUPT_ITEM", s"attribute '$name' is missing or not $what")

  def s(item: Item, name: String): Either[StoreError, String] = item.get(name) match {
    case Some(AttrValue.S(v)) => Right(v)
    case _ => Left(corrupt(name, "a string"))
  }

  def optS(item: Item, name: String): Either[StoreError, Option[String]] = item.get(name) match {
    case None => Right(None)
    case Some(AttrValue.S(v)) => Right(Some(v))
    case _ => Left(corrupt(name, "a string"))
  }

  def n(item: Item, name: String): Either[StoreError, Long] = item.get(name) match {
    case Some(AttrValue.N(v)) if v.isValidLong => Right(v.toLongExact)
    case _ => Left(corrupt(name, "an integer"))
  }

  def strings(item: Item, name: String): Either[StoreError, Vector[String]] =
    item.get(name) match {
      case None => Right(Vector.empty)
      case Some(AttrValue.L(xs)) =>
        val ss = xs.collect { case AttrValue.S(v) => v }
        if (ss.size == xs.size) Right(ss) else Left(corrupt(name, "a list of strings"))
      case _ => Left(corrupt(name, "a list of strings"))
    }
}

/** Builders of the common attributes and the size check (section 4). */
object ItemCodec {

  def sha256(text: String): String = IdEncoding.sha256Hex(text.getBytes(StandardCharsets.UTF_8))

  def strList(xs: Iterable[String]): AttrValue = AttrValue.L(xs.toVector.map(AttrValue.S(_)))

  def num(n: Long): AttrValue = AttrValue.N(BigDecimal(n))

  def key(k: ItemKey): Item = Map(ItemKey.Pk -> AttrValue.S(k.pk), ItemKey.Sk -> AttrValue.S(k.sk))

  /**
   * The common attributes of section 4: `record` (canonical core JSON), `contentSha256` (hex
   * SHA-256 of `record`), `schemaVersion`, `runId`, `provenanceIds`.
   */
  def common(
      key: ItemKey,
      recordJson: String,
      schemaVersion: Int,
      runId: String,
      provenanceIds: Iterable[String]
  ): Item =
    ItemCodec.key(key) ++ Map(
      Attr.Record -> AttrValue.S(recordJson),
      Attr.ContentSha256 -> AttrValue.S(sha256(recordJson)),
      Attr.SchemaVersion -> num(schemaVersion.toLong),
      Attr.RunId -> AttrValue.S(runId),
      Attr.ProvenanceIds -> strList(provenanceIds)
    )

  /**
   * Validates both key lengths (`KEY_TOO_LONG`, `EMPTY_KEY`) and the serialized size estimate
   * against `thresholdBytes` (`ITEM_TOO_LARGE`, section 4: default 300 KB). Never truncates.
   */
  def checkSize(item: Item, thresholdBytes: Long): Either[StoreError, Item] =
    ItemKey.of(item) match {
      case None => Left(StoreError.validation("MISSING_KEY_ATTRIBUTE", "item needs pk and sk"))
      case Some(k) =>
        ItemKey.validate(k).flatMap { _ =>
          val size = ItemSize.bytes(item)
          if (size > thresholdBytes)
            Left(
              StoreError.sizeLimit(
                "ITEM_TOO_LARGE",
                s"item ${k.pk} / ${k.sk} has $size bytes > threshold $thresholdBytes"
              )
            )
          else Right(item)
        }
    }

  /** Checks the stored `contentSha256` against the stored `record` (`CONTENT_HASH_MISMATCH`). */
  def verifiedRecord(item: Item): Either[StoreError, String] =
    for {
      rec <- ItemRead.s(item, Attr.Record)
      h <- ItemRead.s(item, Attr.ContentSha256)
      _ <-
        if (sha256(rec) == h) Right(())
        else
          Left(
            StoreError.validation(
              "CONTENT_HASH_MISMATCH",
              "the stored record does not match its contentSha256"
            )
          )
    } yield rec
}

/** Outcome of [[KeyValueOps.putIdempotent]] (section 4). */
enum IdempotentOutcome(val wire: String) {

  /** The item did not exist and was written. */
  case Created extends IdempotentOutcome("CREATED")

  /** An item with the same `contentSha256` exists (idempotent rerun); nothing written. */
  case Unchanged extends IdempotentOutcome("UNCHANGED")

  /**
   * An item exists with different content (`CONTENT_CONFLICT`), or the item vanished between the
   * failed condition and the read (`ITEM_VANISHED`). Recorded, never retried or overwritten.
   */
  case Conflict(reason: String, existingSha256: Option[String])
      extends IdempotentOutcome("CONFLICT")
}

/**
 * A put or update result plus `ambiguous`: an earlier attempt failed with a server error or a
 * timeout and may have been applied (section 4, "Ambiguous 500"). Repositories count these in
 * `ambiguousRetries`.
 */
final case class Tracked[A](value: A, ambiguous: Boolean)

/** Outcome of a conditional update with read-back. */
enum UpdateOutcome {
  case Applied
  case Refused(current: Option[Item])
}

/** The conditional-write and paging rules every repository shares (section 4). */
final class KeyValueOps(val table: KeyValueTable, val retrier: Retrier) {

  /**
   * `putIdempotent` of section 4: `PutItem` with `attribute_not_exists(pk)` and
   * `ReturnValuesOnConditionCheckFailure = ALL_OLD`. On a failed condition the old item's
   * `contentSha256` is compared (from the exception when present, else from a strongly consistent
   * `GetItem`): equal `Unchanged`, different `Conflict(CONTENT_CONFLICT)`, absent
   * `Conflict(ITEM_VANISHED)`. Transient errors are retried by the retrier; a 500 followed by a
   * failed condition with an equal hash is `Unchanged` with `ambiguous = true`.
   */
  def putIdempotent(item: Item): Either[StoreError, Tracked[IdempotentOutcome]] = {
    val mine = item.get(Attr.ContentSha256)
    val (result, earlier) =
      retrier.tracked(table.put(item, Some(Condition.AttributeNotExists(ItemKey.Pk))))
    val ambiguous = earlier.exists(Retrier.mayHaveApplied)
    def compare(old: Item): IdempotentOutcome =
      old.get(Attr.ContentSha256) match {
        case h @ Some(_) if h == mine => IdempotentOutcome.Unchanged
        case Some(AttrValue.S(h)) => IdempotentOutcome.Conflict("CONTENT_CONFLICT", Some(h))
        case _ => IdempotentOutcome.Conflict("CONTENT_CONFLICT", None)
      }
    result.flatMap {
      case WriteOutcome.Written => Right(Tracked(IdempotentOutcome.Created, ambiguous))
      case WriteOutcome.ConditionFailed(Some(old)) => Right(Tracked(compare(old), ambiguous))
      case WriteOutcome.ConditionFailed(None) =>
        ItemKey.of(item) match {
          case None => Left(StoreError.validation("MISSING_KEY_ATTRIBUTE", "item needs pk and sk"))
          case Some(k) =>
            retrier(table.get(k, consistent = true)).map {
              case Some(old) => Tracked(compare(old), ambiguous)
              case None => Tracked(IdempotentOutcome.Conflict("ITEM_VANISHED", None), ambiguous)
            }
        }
    }
  }

  /**
   * A conditional `UpdateItem`. When the condition fails after an attempt that may have been
   * applied (server error, timeout), a strongly consistent `GetItem` decides: if `applied(item)`
   * holds (the item already has the intended state and version), the update counts as applied
   * (`ambiguous = true`); otherwise `Refused` with the current item. A condition that fails without
   * an earlier ambiguous attempt is `Refused` with the current item read back.
   */
  def updateWithReadBack(
      key: ItemKey,
      condition: Condition,
      set: Map[String, AttrValue],
      remove: Set[String],
      applied: Item => Boolean
  ): Either[StoreError, Tracked[UpdateOutcome]] = {
    val (result, earlier) = retrier.tracked(table.update(key, condition, set, remove))
    val ambiguous = earlier.exists(Retrier.mayHaveApplied)
    result.flatMap {
      case WriteOutcome.Written => Right(Tracked(UpdateOutcome.Applied, ambiguous))
      case WriteOutcome.ConditionFailed(_) =>
        retrier(table.get(key, consistent = true)).map { current =>
          if (ambiguous && current.exists(applied)) Tracked(UpdateOutcome.Applied, true)
          else Tracked(UpdateOutcome.Refused(current), ambiguous)
        }
    }
  }

  /** Strongly consistent or eventually consistent `GetItem`, retried. */
  def get(key: ItemKey, consistent: Boolean = true): Either[StoreError, Option[Item]] =
    retrier(table.get(key, consistent))

  /**
   * Every item of `pk` (optionally `begins_with(sk, prefix)`), following `LastEvaluatedKey` until
   * it is absent (section 4, "Paging"). At most `bound` items are returned: the pages ask for at
   * most one item beyond the bound, and finding it is `RESULT_BOUND_EXCEEDED`, never a silent cut.
   * `pageLimit` is the per-request `Limit` (1-1,000).
   */
  def queryAll(
      pk: String,
      skPrefix: Option[String],
      bound: Int,
      pageLimit: Int = 100,
      consistent: Boolean = true
  ): Either[StoreError, Vector[Item]] = {
    @annotation.tailrec
    def loop(
        acc: Vector[Item],
        start: Option[ItemKey],
        pages: Int
    ): Either[StoreError, Vector[Item]] =
      if (acc.size > bound)
        Left(
          StoreError(
            ErrorClass.Validation,
            "RESULT_BOUND_EXCEEDED",
            s"more than $bound items under pk '$pk'${skPrefix.fold("")(p => s" with prefix '$p'")}"
          )
        )
      else if (pages > 0 && start.isEmpty) Right(acc)
      else {
        val limit = math.max(1, math.min(pageLimit, bound + 1 - acc.size))
        retrier(table.query(pk, skPrefix, limit, start, consistent)) match {
          case Left(e) => Left(e)
          case Right(page) => loop(acc ++ page.items, page.lastEvaluatedKey, pages + 1)
        }
      }
    if (bound < 1) Left(StoreError.validation("INVALID_BOUND", s"bound $bound is below 1"))
    else loop(Vector.empty, None, 0)
  }
}
