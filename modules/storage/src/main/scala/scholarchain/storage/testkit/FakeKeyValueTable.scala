package scholarchain.storage.testkit

import scala.collection.mutable

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.ports.*

/**
 * In-memory [[KeyValueTable]] modelling the DynamoDB semantics STORAGE.md section 4 relies on.
 * Every behaviour marked `[U]` below is the design's assumption, checked later by `DynamoDbIT`.
 *
 *   - Conditional `put` and `update`: a failed condition writes nothing and returns
 *     `ConditionFailed`. Whether the exception carries the old item with
 *     `ReturnValuesOnConditionCheckFailure = ALL_OLD` is `[U]` (section 14 item 21): with
 *     `returnOldItem = true` the fake returns it, with `false` it returns `None`, so both adapter
 *     paths are testable. A conditional write is atomic against concurrent writers of the same item
 *     `[U]` (item 24): every operation holds the table lock.
 *   - `UpdateItem` condition semantics equal `PutItem`'s `[U]` (item 13); an update of an absent
 *     item whose condition passes creates it.
 *   - `batchPut`: 1-25 puts, no conditions; two puts on the same key reject the whole request
 *     `[V7]`; [[FakeKeyValueTable.injectUnprocessed]] makes the last `n` items of the next batch
 *     come back in `UnprocessedItems` unwritten.
 *   - Throttling and 500: injected with [[FailureInjector]]. An injected failure with `applied =
 *     true` performs the write (if its condition passes) and still returns the error: the ambiguous
 *     500 `[V7]`.
 *   - `query`: items of one `pk` in byte-wise `sk` order, at most `limit` per page and at most
 *     `maxPageBytes` (default 1 MB `[U]`, item 25). `lastEvaluatedKey` is present whenever the page
 *     was cut by `limit` or by size, even when no item follows (`[U]`): callers page until it is
 *     absent.
 *   - Item size: [[ItemSize]] estimate against `maxItemBytes` (default 400 KB `[V7]`),
 *     `ITEM_TOO_LARGE`; key lengths `KEY_TOO_LONG` (2,048 and 1,024 bytes `[V7]`).
 *   - TTL: when `ttlAttribute` is set, expired items stay readable until
 *     [[FakeKeyValueTable.removeExpired]] removes them (deletion happens "within a few days"
 *     `[V7]`). No table uses TTL now (section 4.3); the fake keeps the behaviour for transient
 *     session state that service-engineer may define.
 */
final class FakeKeyValueTable(
    val tableName: String,
    val injector: FailureInjector = new FailureInjector,
    returnOldItem: Boolean = true,
    maxItemBytes: Long = ItemSize.MaxItemBytes.toLong,
    maxPageBytes: Long = 1024L * 1024L,
    ttlAttribute: Option[String] = None
) extends KeyValueTable {

  private val items = mutable.Map.empty[ItemKey, Item]
  private val unprocessed = mutable.Queue.empty[Int]

  private def holds(c: Condition, item: Option[Item]): Boolean = c match {
    case Condition.AttributeNotExists(n) => item.forall(i => !i.contains(n))
    case Condition.AttributeExists(n) => item.exists(_.contains(n))
    case Condition.Equals(n, v) => item.exists(_.get(n).contains(v))
    case Condition.And(cs) => cs.forall(holds(_, item))
    case Condition.Or(cs) => cs.exists(holds(_, item))
  }

  private def checkItem(item: Item): Either[StoreError, ItemKey] =
    ItemKey.of(item) match {
      case None =>
        Left(StoreError.validation("MISSING_KEY_ATTRIBUTE", "item needs string pk and sk"))
      case Some(k) =>
        ItemKey.validate(k).flatMap { _ =>
          val size = ItemSize.bytes(item)
          if (size > maxItemBytes)
            Left(StoreError.sizeLimit("ITEM_TOO_LARGE", s"item has $size bytes > $maxItemBytes"))
          else Right(k)
        }
    }

  override def get(key: ItemKey, consistent: Boolean): Either[StoreError, Option[Item]] =
    synchronized {
      ItemKey.validate(key).flatMap { _ =>
        injector.next(FakeKeyValueTable.Ops.Get) match {
          case Some(f) => Left(f.error)
          case None => Right(items.get(key))
        }
      }
    }

  override def put(item: Item, condition: Option[Condition]): Either[StoreError, WriteOutcome] =
    synchronized {
      checkItem(item).flatMap { key =>
        val existing = items.get(key)
        val passes = condition.forall(holds(_, existing))
        injector.next(FakeKeyValueTable.Ops.Put) match {
          case Some(f) =>
            if (f.applied && passes) items(key) = item
            Left(f.error)
          case None =>
            if (passes) { items(key) = item; Right(WriteOutcome.Written) }
            else Right(WriteOutcome.ConditionFailed(if (returnOldItem) existing else None))
        }
      }
    }

  override def update(
      key: ItemKey,
      condition: Condition,
      set: Map[String, AttrValue],
      remove: Set[String]
  ): Either[StoreError, WriteOutcome] = synchronized {
    val touchesKey = set.keySet.exists(k => k == ItemKey.Pk || k == ItemKey.Sk) ||
      remove.exists(k => k == ItemKey.Pk || k == ItemKey.Sk)
    if (touchesKey)
      Left(StoreError.validation("KEY_ATTRIBUTE_UPDATE", "pk and sk cannot be updated"))
    else
      ItemKey.validate(key).flatMap { _ =>
        val existing = items.get(key)
        val base: Item =
          existing.getOrElse(
            Map(ItemKey.Pk -> AttrValue.S(key.pk), ItemKey.Sk -> AttrValue.S(key.sk))
          )
        val updated = (base -- remove) ++ set
        checkItem(updated).flatMap { _ =>
          val passes = holds(condition, existing)
          injector.next(FakeKeyValueTable.Ops.Update) match {
            case Some(f) =>
              if (f.applied && passes) items(key) = updated
              Left(f.error)
            case None =>
              if (passes) { items(key) = updated; Right(WriteOutcome.Written) }
              else Right(WriteOutcome.ConditionFailed(if (returnOldItem) existing else None))
          }
        }
      }
  }

  private def itemBytes(i: Item): Long = ItemSize.bytes(i)

  override def query(
      pk: String,
      skPrefix: Option[String],
      limit: Int,
      exclusiveStartKey: Option[ItemKey],
      consistent: Boolean
  ): Either[StoreError, QueryPage] = synchronized {
    if (limit < 1 || limit > 1000)
      Left(StoreError.validation("INVALID_LIMIT", s"limit $limit is outside 1..1000"))
    else if (exclusiveStartKey.exists(_.pk != pk))
      Left(StoreError.validation("INVALID_START_KEY", "exclusiveStartKey has another pk"))
    else
      injector.next(FakeKeyValueTable.Ops.Query) match {
        case Some(f) => Left(f.error)
        case None =>
          val matching = items.toVector
            .collect { case (k, v) if k.pk == pk && skPrefix.forall(k.sk.startsWith) => k -> v }
            .sortWith((a, b) => IdEncoding.compareUtf8(a._1.sk, b._1.sk) < 0)
            .filter((k, _) => exclusiveStartKey.forall(s => IdEncoding.compareUtf8(k.sk, s.sk) > 0))
          val page = mutable.ArrayBuffer.empty[(ItemKey, Item)]
          var bytes = 0L
          var cut = false
          val it = matching.iterator
          while (!cut && it.hasNext) {
            val next = it.next()
            val b = itemBytes(next._2)
            if (page.nonEmpty && bytes + b > maxPageBytes) cut = true
            else {
              page += next
              bytes += b
              if (page.size == limit) cut = true
            }
          }
          val lek =
            if (cut || (page.size == limit && page.nonEmpty)) page.lastOption.map(_._1) else None
          Right(QueryPage(page.map(_._2).toVector, lek))
      }
  }

  /** Makes the last `n` items of the next `batchPut` come back unprocessed (not written). */
  def injectUnprocessed(n: Int): Unit = synchronized { unprocessed.enqueue(n) }

  override def batchPut(batch: Vector[Item]): Either[StoreError, BatchPutOutcome] = synchronized {
    if (batch.isEmpty || batch.size > FakeKeyValueTable.MaxBatchItems)
      Left(
        StoreError.validation(
          "INVALID_BATCH_SIZE",
          s"batch of ${batch.size} is outside 1..${FakeKeyValueTable.MaxBatchItems}"
        )
      )
    else {
      val keys = batch.map(checkItem)
      keys.collectFirst { case Left(e) => e } match {
        case Some(e) => Left(e)
        case None =>
          val ks = keys.collect { case Right(k) => k }
          if (ks.distinct.size != ks.size)
            Left(
              StoreError.validation("DUPLICATE_KEYS_IN_BATCH", "two puts on the same item")
            )
          else
            injector.next(FakeKeyValueTable.Ops.BatchPut) match {
              case Some(f) => Left(f.error)
              case None =>
                val n = if (unprocessed.isEmpty) 0 else math.min(unprocessed.dequeue(), batch.size)
                val (done, rest) = batch.splitAt(batch.size - n)
                done.zip(ks).foreach((i, k) => items(k) = i)
                Right(BatchPutOutcome(rest))
            }
      }
    }
  }

  /** Removes every item whose TTL attribute (epoch seconds) is below `nowEpochSeconds`. */
  def removeExpired(nowEpochSeconds: Long): Int = synchronized {
    ttlAttribute.fold(0) { attr =>
      val expired = items.collect {
        case (k, i) if i.get(attr).exists {
              case AttrValue.N(n) => n < BigDecimal(nowEpochSeconds)
              case _ => false
            } =>
          k
      }.toVector
      expired.foreach(items.remove)
      expired.size
    }
  }

  /** Every item, byte-wise sorted by pk then sk (test inspection). */
  def snapshot: Vector[Item] = synchronized {
    items.toVector
      .sortWith { (a, b) =>
        val c = IdEncoding.compareUtf8(a._1.pk, b._1.pk)
        if (c != 0) c < 0 else IdEncoding.compareUtf8(a._1.sk, b._1.sk) < 0
      }
      .map(_._2)
  }
}

object FakeKeyValueTable {

  /** `BatchWriteItem` limit `[V7]`. */
  val MaxBatchItems: Int = 25

  /** Operation names for [[FailureInjector]]. */
  object Ops {
    val Get = "get"
    val Put = "put"
    val Update = "update"
    val Query = "query"
    val BatchPut = "batchPut"
  }
}
