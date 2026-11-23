package scholarchain.storage.fixtures

import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass

/**
 * A [[KeyValueTable]] that delegates to `inner` until `failing` is set; from then on every
 * operation returns `error` (default [[SwitchTable.Denied]], an authorization error, never
 * retried). `beforeOp` runs before each operation with its name (`get`, `put`, `update`, `query`,
 * `batchPut`), so a test can switch tables at an exact point (review R-P7 m2: cleanup-path writes
 * that fail).
 */
final class SwitchTable(inner: KeyValueTable) extends KeyValueTable {
  @volatile var failing: Boolean = false

  /** The error returned while `failing` (repair-03 sets a real-looking service error). */
  @volatile var error: StoreError = SwitchTable.Denied
  var beforeOp: String => Unit = _ => ()

  private def gate[A](op: String)(body: => Either[StoreError, A]): Either[StoreError, A] = {
    beforeOp(op)
    if (failing) Left(error) else body
  }

  def tableName: String = inner.tableName
  def get(key: ItemKey, consistent: Boolean) = gate("get")(inner.get(key, consistent))
  def put(item: Item, condition: Option[Condition]) = gate("put")(inner.put(item, condition))
  def update(key: ItemKey, condition: Condition, set: Map[String, AttrValue], remove: Set[String]) =
    gate("update")(inner.update(key, condition, set, remove))
  def query(
      pk: String,
      skPrefix: Option[String],
      limit: Int,
      exclusiveStartKey: Option[ItemKey],
      consistent: Boolean
  ) = gate("query")(inner.query(pk, skPrefix, limit, exclusiveStartKey, consistent))
  def batchPut(items: Vector[Item]) = gate("batchPut")(inner.batchPut(items))
}

object SwitchTable {
  val Denied: StoreError =
    StoreError(
      ErrorClass.Authorization,
      "ACCESS_DENIED",
      "denied (test; upper snake: the report accepts only such issue codes)",
      Some(400)
    )
}
