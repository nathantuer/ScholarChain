package scholarchain.storage.aws

import scala.jdk.CollectionConverters.*

import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  AttributeValue,
  BatchWriteItemRequest,
  ConditionalCheckFailedException,
  GetItemRequest,
  PutItemRequest,
  PutRequest,
  QueryRequest,
  ReturnValuesOnConditionCheckFailure,
  UpdateItemRequest,
  WriteRequest
}
import scholarchain.core.ids.IdEncoding
import scholarchain.storage.ports.*

/**
 * A rendered expression: the text with `#n<i>` name and `:v<i>` value placeholders, and the
 * placeholder maps. Every attribute name goes through a placeholder, so reserved words (`state`,
 * `version`) are safe and no caller writes expression text.
 */
final case class Rendered(
    text: String,
    names: Map[String, String],
    values: Map[String, AttrValue]
)

/** Deterministic placeholder allocation: names and values numbered in rendering order. */
final class ExpressionBuilder {
  private val names = scala.collection.mutable.LinkedHashMap.empty[String, String]
  private val values = scala.collection.mutable.LinkedHashMap.empty[String, AttrValue]

  def name(n: String): String = names.getOrElseUpdate(n, s"#n${names.size}")
  def value(v: AttrValue): String = {
    val p = s":v${values.size}"
    values(p) = v
    p
  }
  def nameMap: Map[String, String] = names.map((n, p) => p -> n).toMap
  def valueMap: Map[String, AttrValue] = values.toMap

  def condition(c: Condition): String = c match {
    case Condition.AttributeNotExists(n) => s"attribute_not_exists(${name(n)})"
    case Condition.AttributeExists(n) => s"attribute_exists(${name(n)})"
    case Condition.Equals(n, v) =>
      val nn = name(n)
      s"$nn = ${value(v)}"
    case Condition.And(cs) => cs.map(x => s"(${condition(x)})").mkString(" AND ")
    case Condition.Or(cs) => cs.map(x => s"(${condition(x)})").mkString(" OR ")
  }

  /** `SET #a = :v, … REMOVE #b, …` with attributes in byte-wise name order. */
  def update(set: Map[String, AttrValue], remove: Set[String]): Option[String] = {
    def sorted(xs: Iterable[String]) =
      xs.toVector.sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0)
    val s = sorted(set.keys).map { k =>
      val nn = name(k)
      s"$nn = ${value(set(k))}"
    }
    val r = sorted(remove).map(name)
    val parts = Vector(
      Option.when(s.nonEmpty)("SET " + s.mkString(", ")),
      Option.when(r.nonEmpty)("REMOVE " + r.mkString(", "))
    ).flatten
    Option.when(parts.nonEmpty)(parts.mkString(" "))
  }
}

/**
 * [[KeyValueTable]] on the SDK low-level `DynamoDbClient` (STORAGE.md section 4). One request per
 * call; errors are classified by [[AwsErrors]] and retried by the caller's `Retrier`. Conditional
 * writes are `PutItem` and `UpdateItem` with `ReturnValuesOnConditionCheckFailure = ALL_OLD`
 * `[V7]`; `ConditionalCheckFailedException` becomes `ConditionFailed` with the old item when the
 * exception carries one (`[U]`, section 14 item 21). Keys and item size are checked before any
 * request (`KEY_TOO_LONG`, `ITEM_TOO_LARGE` against the 400 KB limit `[V7]`). No `Scan`.
 */
final class DynamoDbTable(client: DynamoDbClient, val tableName: String) extends KeyValueTable {

  import DynamoDbTable.*

  private def checkItem(item: Item): Either[StoreError, ItemKey] =
    ItemKey.of(item) match {
      case None =>
        Left(StoreError.validation("MISSING_KEY_ATTRIBUTE", "item needs string pk and sk"))
      case Some(k) =>
        ItemKey.validate(k).flatMap { _ =>
          val size = ItemSize.bytes(item)
          if (size > ItemSize.MaxItemBytes)
            Left(
              StoreError
                .sizeLimit("ITEM_TOO_LARGE", s"item has $size bytes > ${ItemSize.MaxItemBytes}")
            )
          else Right(k)
        }
    }

  override def get(key: ItemKey, consistent: Boolean): Either[StoreError, Option[Item]] =
    ItemKey.validate(key).flatMap { _ =>
      AwsErrors.call()(client.getItem(getRequest(tableName, key, consistent))).flatMap { r =>
        if (!r.hasItem || r.item().isEmpty) Right(None) else fromSdkItem(r.item()).map(Some(_))
      }
    }

  override def put(item: Item, condition: Option[Condition]): Either[StoreError, WriteOutcome] =
    checkItem(item).flatMap { _ =>
      val req = putRequest(tableName, item, condition)
      writeCatching(client.putItem(req))
    }

  override def update(
      key: ItemKey,
      condition: Condition,
      set: Map[String, AttrValue],
      remove: Set[String]
  ): Either[StoreError, WriteOutcome] = {
    val touchesKey = set.keySet.exists(k => k == ItemKey.Pk || k == ItemKey.Sk) ||
      remove.exists(k => k == ItemKey.Pk || k == ItemKey.Sk)
    if (touchesKey)
      Left(StoreError.validation("KEY_ATTRIBUTE_UPDATE", "pk and sk cannot be updated"))
    else
      ItemKey.validate(key).flatMap { _ =>
        writeCatching(client.updateItem(updateRequest(tableName, key, condition, set, remove)))
      }
  }

  private def writeCatching(body: => Any): Either[StoreError, WriteOutcome] =
    try {
      body
      Right(WriteOutcome.Written)
    } catch {
      case e: ConditionalCheckFailedException => fromConditionFailure(e)
      case scala.util.control.NonFatal(t) =>
        val e = AwsErrors.fromThrowable(t)
        if (e.errorClass == scholarchain.storage.retry.ErrorClass.ConditionalCheckFailed)
          Right(WriteOutcome.ConditionFailed(None))
        else Left(e)
    }

  override def query(
      pk: String,
      skPrefix: Option[String],
      limit: Int,
      exclusiveStartKey: Option[ItemKey],
      consistent: Boolean
  ): Either[StoreError, QueryPage] =
    if (limit < 1 || limit > 1000)
      Left(StoreError.validation("INVALID_LIMIT", s"limit $limit is outside 1..1000"))
    else if (exclusiveStartKey.exists(_.pk != pk))
      Left(StoreError.validation("INVALID_START_KEY", "exclusiveStartKey has another pk"))
    else
      AwsErrors
        .call()(
          client.query(queryRequest(tableName, pk, skPrefix, limit, exclusiveStartKey, consistent))
        )
        .flatMap { r =>
          val items =
            if (r.hasItems) r.items().asScala.toVector.map(fromSdkItem) else Vector.empty
          items.collectFirst { case Left(e) => e } match {
            case Some(e) => Left(e)
            case None =>
              val lek =
                if (r.hasLastEvaluatedKey && !r.lastEvaluatedKey().isEmpty)
                  fromSdkItem(r.lastEvaluatedKey()).toOption.flatMap(ItemKey.of)
                else None
              Right(QueryPage(items.collect { case Right(i) => i }, lek))
          }
        }

  override def batchPut(items: Vector[Item]): Either[StoreError, BatchPutOutcome] =
    if (items.isEmpty || items.size > MaxBatchItems)
      Left(
        StoreError.validation(
          "INVALID_BATCH_SIZE",
          s"batch of ${items.size} is outside 1..$MaxBatchItems"
        )
      )
    else {
      val keys = items.map(checkItem)
      keys.collectFirst { case Left(e) => e } match {
        case Some(e) => Left(e)
        case None =>
          val ks = keys.collect { case Right(k) => k }
          if (ks.distinct.size != ks.size)
            Left(StoreError.validation("DUPLICATE_KEYS_IN_BATCH", "two puts on the same item"))
          else
            AwsErrors.call()(client.batchWriteItem(batchRequest(tableName, items))).flatMap { r =>
              val un =
                if (r.hasUnprocessedItems)
                  Option(r.unprocessedItems().get(tableName))
                    .map(_.asScala.toVector)
                    .getOrElse(Vector.empty)
                else Vector.empty
              val back = un.map(w => fromSdkItem(w.putRequest().item()))
              back.collectFirst { case Left(e) => e } match {
                case Some(e) => Left(e)
                case None => Right(BatchPutOutcome(back.collect { case Right(i) => i }))
              }
            }
      }
    }
}

object DynamoDbTable {

  /** `BatchWriteItem` limit `[V7]`. */
  val MaxBatchItems: Int = 25

  def toSdk(v: AttrValue): AttributeValue = v match {
    case AttrValue.S(s) => AttributeValue.fromS(s)
    case AttrValue.N(n) => AttributeValue.fromN(n.bigDecimal.toPlainString)
    case AttrValue.Bool(b) => AttributeValue.fromBool(b)
    case AttrValue.L(xs) => AttributeValue.fromL(xs.map(toSdk).asJava)
    case AttrValue.M(fs) => AttributeValue.fromM(fs.map((k, x) => k -> toSdk(x)).asJava)
  }

  def toSdkItem(item: Item): java.util.Map[String, AttributeValue] =
    item.map((k, v) => k -> toSdk(v)).asJava

  def fromSdk(v: AttributeValue): Either[StoreError, AttrValue] = v.`type`() match {
    case AttributeValue.Type.S => Right(AttrValue.S(v.s()))
    case AttributeValue.Type.N => Right(AttrValue.N(BigDecimal(v.n())))
    case AttributeValue.Type.BOOL => Right(AttrValue.Bool(v.bool().booleanValue))
    case AttributeValue.Type.L =>
      val xs = v.l().asScala.toVector.map(fromSdk)
      xs.collectFirst { case Left(e) => e }.toLeft(AttrValue.L(xs.collect { case Right(x) => x }))
    case AttributeValue.Type.M =>
      val fs = v.m().asScala.toVector.map((k, x) => fromSdk(x).map(k -> _))
      fs.collectFirst { case Left(e) => e }
        .toLeft(AttrValue.M(fs.collect { case Right(kv) => kv }.toMap))
    case other =>
      Left(
        StoreError.validation(
          "UNSUPPORTED_ATTRIBUTE_TYPE",
          s"attribute type $other is not used by storage (S, N, BOOL, L, M only)"
        )
      )
  }

  def fromSdkItem(m: java.util.Map[String, AttributeValue]): Either[StoreError, Item] = {
    val fs = m.asScala.toVector.map((k, v) => fromSdk(v).map(k -> _))
    fs.collectFirst { case Left(e) => e }.toLeft(fs.collect { case Right(kv) => kv }.toMap)
  }

  private def keyMap(key: ItemKey): java.util.Map[String, AttributeValue] =
    Map(
      ItemKey.Pk -> AttributeValue.fromS(key.pk),
      ItemKey.Sk -> AttributeValue.fromS(key.sk)
    ).asJava

  def fromConditionFailure(e: ConditionalCheckFailedException): Either[StoreError, WriteOutcome] =
    if (e.hasItem && !e.item().isEmpty)
      fromSdkItem(e.item()).map(i => WriteOutcome.ConditionFailed(Some(i)))
    else Right(WriteOutcome.ConditionFailed(None))

  def getRequest(table: String, key: ItemKey, consistent: Boolean): GetItemRequest =
    GetItemRequest.builder().tableName(table).key(keyMap(key)).consistentRead(consistent).build()

  def putRequest(table: String, item: Item, condition: Option[Condition]): PutItemRequest = {
    val b = PutItemRequest
      .builder()
      .tableName(table)
      .item(toSdkItem(item))
      .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)
    condition.foreach { c =>
      val eb = new ExpressionBuilder
      val text = eb.condition(c)
      b.conditionExpression(text).expressionAttributeNames(eb.nameMap.asJava)
      if (eb.valueMap.nonEmpty)
        b.expressionAttributeValues(eb.valueMap.map((k, v) => k -> toSdk(v)).asJava)
    }
    b.build()
  }

  def updateRequest(
      table: String,
      key: ItemKey,
      condition: Condition,
      set: Map[String, AttrValue],
      remove: Set[String]
  ): UpdateItemRequest = {
    val eb = new ExpressionBuilder
    val upd = eb.update(set, remove)
    val cond = eb.condition(condition)
    val b = UpdateItemRequest
      .builder()
      .tableName(table)
      .key(keyMap(key))
      .conditionExpression(cond)
      .expressionAttributeNames(eb.nameMap.asJava)
      .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)
    upd.foreach(b.updateExpression)
    if (eb.valueMap.nonEmpty)
      b.expressionAttributeValues(eb.valueMap.map((k, v) => k -> toSdk(v)).asJava)
    b.build()
  }

  def queryRequest(
      table: String,
      pk: String,
      skPrefix: Option[String],
      limit: Int,
      exclusiveStartKey: Option[ItemKey],
      consistent: Boolean
  ): QueryRequest = {
    val eb = new ExpressionBuilder
    val pkPart = s"${eb.name(ItemKey.Pk)} = ${eb.value(AttrValue.S(pk))}"
    val text = skPrefix.fold(pkPart) { p =>
      val sk = eb.name(ItemKey.Sk)
      s"$pkPart AND begins_with($sk, ${eb.value(AttrValue.S(p))})"
    }
    val b = QueryRequest
      .builder()
      .tableName(table)
      .keyConditionExpression(text)
      .expressionAttributeNames(eb.nameMap.asJava)
      .expressionAttributeValues(eb.valueMap.map((k, v) => k -> toSdk(v)).asJava)
      .limit(limit)
      .consistentRead(consistent)
    exclusiveStartKey.foreach(k => b.exclusiveStartKey(keyMap(k)))
    b.build()
  }

  def batchRequest(table: String, items: Vector[Item]): BatchWriteItemRequest =
    BatchWriteItemRequest
      .builder()
      .requestItems(
        Map(
          table -> items
            .map(i =>
              WriteRequest
                .builder()
                .putRequest(PutRequest.builder().item(toSdkItem(i)).build())
                .build()
            )
            .asJava
        ).asJava
      )
      .build()
}
