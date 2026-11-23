package scholarchain.storage.ports

import java.nio.charset.StandardCharsets

/**
 * A DynamoDB attribute value without SDK types (STORAGE.md section 4: `S`, `N`, `BOOL`, `L`, `M`).
 * Numbers are `BigDecimal`.
 */
enum AttrValue {
  case S(value: String)
  case N(value: BigDecimal)
  case Bool(value: Boolean)
  case L(items: Vector[AttrValue])
  case M(fields: Map[String, AttrValue])
}

/** The key of an item: generic `pk` and `sk` strings (section 4). */
final case class ItemKey(pk: String, sk: String)

object ItemKey {

  /** Key attribute names. */
  val Pk: String = "pk"
  val Sk: String = "sk"

  /** Partition key value limit in UTF-8 bytes `[V7]`. */
  val MaxPkBytes: Int = 2048

  /** Sort key value limit in UTF-8 bytes `[V7]`. */
  val MaxSkBytes: Int = 1024

  /** The key of `item`, when both key attributes are strings. */
  def of(item: Item): Option[ItemKey] =
    (item.get(Pk), item.get(Sk)) match {
      case (Some(AttrValue.S(p)), Some(AttrValue.S(s))) => Some(ItemKey(p, s))
      case _ => None
    }

  /** `KEY_TOO_LONG` or empty-key validation (section 4). */
  def validate(key: ItemKey): Either[StoreError, ItemKey] = {
    val pb = key.pk.getBytes(StandardCharsets.UTF_8).length
    val sb = key.sk.getBytes(StandardCharsets.UTF_8).length
    if (pb == 0 || sb == 0)
      Left(StoreError.validation("EMPTY_KEY", "pk and sk must be non-empty"))
    else if (pb > MaxPkBytes)
      Left(StoreError.sizeLimit("KEY_TOO_LONG", s"pk has $pb UTF-8 bytes > $MaxPkBytes"))
    else if (sb > MaxSkBytes)
      Left(StoreError.sizeLimit("KEY_TOO_LONG", s"sk has $sb UTF-8 bytes > $MaxSkBytes"))
    else Right(key)
  }
}

/**
 * A typed condition expression. The adapter renders it to a DynamoDB `ConditionExpression` with
 * placeholder names and values; no caller writes expression text.
 */
enum Condition {
  case AttributeNotExists(name: String)
  case AttributeExists(name: String)
  case Equals(name: String, value: AttrValue)
  case And(all: Vector[Condition])
  case Or(any: Vector[Condition])
}

/** Outcome of a conditional write. */
enum WriteOutcome {

  /** The write was applied. */
  case Written

  /**
   * The condition failed (`ConditionalCheckFailedException` `[V7]`). `oldItem` is the item the
   * exception carried with `ReturnValuesOnConditionCheckFailure = ALL_OLD`, if it carried one
   * (`[U]`, section 14 item 21); callers fall back to a strongly consistent `get`.
   */
  case ConditionFailed(oldItem: Option[Item])
}

/** One `Query` page: items in byte-wise `sk` order, and the key to continue from, if any. */
final case class QueryPage(items: Vector[Item], lastEvaluatedKey: Option[ItemKey])

/** Outcome of an unconditioned batch put: the items not processed (`UnprocessedItems` `[V7]`). */
final case class BatchPutOutcome(unprocessed: Vector[Item])

/**
 * DynamoDB table port (STORAGE.md section 4). Conditional writes use `put` or `update` only;
 * `batchPut` carries no conditions `[V7]` and is not used by any repository now (section 4.6). No
 * `Scan`.
 */
trait KeyValueTable {

  /** The physical table name. */
  def tableName: String

  /** `GetItem`; `consistent` requests a strongly consistent read. */
  def get(key: ItemKey, consistent: Boolean): Either[StoreError, Option[Item]]

  /** `PutItem` with an optional condition and `ReturnValuesOnConditionCheckFailure = ALL_OLD`. */
  def put(item: Item, condition: Option[Condition]): Either[StoreError, WriteOutcome]

  /**
   * `UpdateItem` with a condition: sets `set` and removes `remove` on the item at `key` (creating
   * it when absent and the condition allows).
   */
  def update(
      key: ItemKey,
      condition: Condition,
      set: Map[String, AttrValue],
      remove: Set[String]
  ): Either[StoreError, WriteOutcome]

  /**
   * `Query pk = :pk [AND begins_with(sk, :prefix)]` returning at most `limit` items (1-1,000), from
   * `exclusiveStartKey` on. Callers follow `lastEvaluatedKey` (section 4, "Paging").
   */
  def query(
      pk: String,
      skPrefix: Option[String],
      limit: Int,
      exclusiveStartKey: Option[ItemKey],
      consistent: Boolean
  ): Either[StoreError, QueryPage]

  /** `BatchWriteItem` puts (1-25, no two on the same key, no conditions) `[V7]`. */
  def batchPut(items: Vector[Item]): Either[StoreError, BatchPutOutcome]
}

/**
 * Item size estimate (section 4: "computes the serialized item size before every write"). The exact
 * DynamoDB size formula is not in the verification file `[U]`; this estimate counts the UTF-8 bytes
 * of every attribute name and string, the UTF-8 bytes of a number's plain string form, 1 byte per
 * boolean, and 3 bytes plus 1 byte per element for lists and maps. Repositories apply a threshold
 * well below the 400 KB limit (default 300 KB), so the estimate errs safely.
 */
object ItemSize {

  /** DynamoDB item size limit `[V7]` (400 KB). */
  val MaxItemBytes: Int = 400 * 1024

  private def utf8(s: String): Long = s.getBytes(StandardCharsets.UTF_8).length.toLong

  def value(v: AttrValue): Long = v match {
    case AttrValue.S(s) => utf8(s)
    case AttrValue.N(n) => utf8(n.bigDecimal.toPlainString)
    case AttrValue.Bool(_) => 1L
    case AttrValue.L(items) => 3L + items.map(i => 1L + value(i)).sum
    case AttrValue.M(fields) => 3L + fields.map((k, x) => 1L + utf8(k) + value(x)).sum
  }

  def bytes(item: Item): Long = item.map((k, v) => utf8(k) + value(v)).sum
}
