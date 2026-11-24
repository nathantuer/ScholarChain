package scholarchain.storage.repo

import java.util.concurrent.atomic.AtomicLong

import scholarchain.storage.ports.*

/**
 * A [[KeyValueTable]] that counts every request it forwards (review R-P8 MINOR-4): each `get`,
 * `put`, `update`, `query` page and `batchPut` is one request sent, whether it succeeds or not.
 * Placed below the retrier, so retries are counted. The count feeds the `dynamodbRequests` cost
 * line; nothing else changes.
 */
final class CountingKeyValueTable(inner: KeyValueTable, counter: AtomicLong) extends KeyValueTable {

  def tableName: String = inner.tableName

  def get(key: ItemKey, consistent: Boolean): Either[StoreError, Option[Item]] = {
    counter.incrementAndGet()
    inner.get(key, consistent)
  }

  def put(item: Item, condition: Option[Condition]): Either[StoreError, WriteOutcome] = {
    counter.incrementAndGet()
    inner.put(item, condition)
  }

  def update(
      key: ItemKey,
      condition: Condition,
      set: Map[String, AttrValue],
      remove: Set[String]
  ): Either[StoreError, WriteOutcome] = {
    counter.incrementAndGet()
    inner.update(key, condition, set, remove)
  }

  def query(
      pk: String,
      skPrefix: Option[String],
      limit: Int,
      exclusiveStartKey: Option[ItemKey],
      consistent: Boolean
  ): Either[StoreError, QueryPage] = {
    counter.incrementAndGet()
    inner.query(pk, skPrefix, limit, exclusiveStartKey, consistent)
  }

  def batchPut(items: Vector[Item]): Either[StoreError, BatchPutOutcome] = {
    counter.incrementAndGet()
    inner.batchPut(items)
  }
}
