package scholarchain.storage.aws

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  AttributeValue,
  BatchWriteItemRequest,
  BatchWriteItemResponse,
  ConditionalCheckFailedException,
  DynamoDbException,
  GetItemRequest,
  GetItemResponse,
  PutItemRequest,
  PutItemResponse,
  PutRequest,
  QueryRequest,
  QueryResponse,
  ReturnValuesOnConditionCheckFailure,
  UpdateItemRequest,
  UpdateItemResponse,
  WriteRequest
}
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass

/**
 * Request construction and error mapping of the DynamoDB adapter, with literal expected expression
 * texts, on a stub of the `DynamoDbClient` interface (no network, no credentials).
 */
class DynamoDbTableSuite extends FunSuite {

  private def item(p: String, s: String, extra: (String, AttrValue)*): Item =
    Map(ItemKey.Pk -> AttrValue.S(p), ItemKey.Sk -> AttrValue.S(s)) ++ extra

  private final class StubDdb extends DynamoDbClient {
    val puts = mutable.ArrayBuffer.empty[PutItemRequest]
    val updates = mutable.ArrayBuffer.empty[UpdateItemRequest]
    val queries = mutable.ArrayBuffer.empty[QueryRequest]
    val errors = mutable.Queue.empty[Throwable]
    var queryResponse: QueryResponse = QueryResponse.builder().build()
    var getResponse: GetItemResponse = GetItemResponse.builder().build()
    var batchResponse: BatchWriteItemResponse = BatchWriteItemResponse.builder().build()
    def serviceName(): String = "dynamodb"
    def close(): Unit = ()
    private def maybeFail(): Unit = if (errors.nonEmpty) throw errors.dequeue()
    override def putItem(r: PutItemRequest): PutItemResponse = {
      puts += r; maybeFail(); PutItemResponse.builder().build()
    }
    override def updateItem(r: UpdateItemRequest): UpdateItemResponse = {
      updates += r; maybeFail(); UpdateItemResponse.builder().build()
    }
    override def getItem(r: GetItemRequest): GetItemResponse = { maybeFail(); getResponse }
    override def query(r: QueryRequest): QueryResponse = {
      queries += r; maybeFail(); queryResponse
    }
    override def batchWriteItem(r: BatchWriteItemRequest): BatchWriteItemResponse = {
      maybeFail(); batchResponse
    }
  }

  test("conditions render with placeholders in rendering order") {
    val eb = new ExpressionBuilder
    val text = eb.condition(
      Condition.And(
        Vector(
          Condition.Equals("graphRunId", AttrValue.S("run1:x")),
          Condition.Equals("state", AttrValue.S("FAILED")),
          Condition.Equals("version", AttrValue.N(3))
        )
      )
    )
    assertEquals(text, "(#n0 = :v0) AND (#n1 = :v1) AND (#n2 = :v2)")
    assertEquals(eb.nameMap, Map("#n0" -> "graphRunId", "#n1" -> "state", "#n2" -> "version"))
    assertEquals(
      eb.valueMap,
      Map(":v0" -> AttrValue.S("run1:x"), ":v1" -> AttrValue.S("FAILED"), ":v2" -> AttrValue.N(3))
    )
    val eb2 = new ExpressionBuilder
    assertEquals(
      eb2.condition(
        Condition.Or(Vector(Condition.AttributeNotExists("sk"), Condition.AttributeExists("v")))
      ),
      "(attribute_not_exists(#n0)) OR (attribute_exists(#n1))"
    )
  }

  test(
    "putIdempotent's request: attribute_not_exists(pk) and ReturnValuesOnConditionCheckFailure ALL_OLD"
  ) {
    val r = DynamoDbTable.putRequest(
      "t",
      item("p", "s", "n" -> AttrValue.N(BigDecimal("1.50"))),
      Some(Condition.AttributeNotExists(ItemKey.Pk))
    )
    assertEquals(r.tableName(), "t")
    assertEquals(r.conditionExpression(), "attribute_not_exists(#n0)")
    assertEquals(r.expressionAttributeNames().asScala.toMap, Map("#n0" -> "pk"))
    assert(!r.hasExpressionAttributeValues)
    assertEquals(
      r.returnValuesOnConditionCheckFailure(),
      ReturnValuesOnConditionCheckFailure.ALL_OLD
    )
    assertEquals(r.item().get("n").n(), "1.50")
  }

  test("an unconditional put sends no condition") {
    val r = DynamoDbTable.putRequest("t", item("p", "s"), None)
    assertEquals(r.conditionExpression(), null)
  }

  test("update request: SET and REMOVE in byte-wise order, then the condition") {
    val r = DynamoDbTable.updateRequest(
      "t",
      ItemKey("p", "OCCUPANT#GRAPH"),
      Condition.And(
        Vector(
          Condition.Equals("state", AttrValue.S("LOADING")),
          Condition.Equals("version", AttrValue.N(1))
        )
      ),
      Map("version" -> AttrValue.N(2), "state" -> AttrValue.S("LOADED")),
      Set("old")
    )
    assertEquals(r.updateExpression(), "SET #n0 = :v0, #n1 = :v1 REMOVE #n2")
    assertEquals(r.conditionExpression(), "(#n0 = :v2) AND (#n1 = :v3)")
    assertEquals(
      r.expressionAttributeNames().asScala.toMap,
      Map("#n0" -> "state", "#n1" -> "version", "#n2" -> "old")
    )
    assertEquals(r.expressionAttributeValues().get(":v0").s(), "LOADED")
    assertEquals(r.expressionAttributeValues().get(":v3").n(), "1")
    assertEquals(
      r.key().asScala.view.mapValues(_.s()).toMap,
      Map("pk" -> "p", "sk" -> "OCCUPANT#GRAPH")
    )
  }

  test("query request: key condition with begins_with, limit, start key, consistent read") {
    val r = DynamoDbTable.queryRequest(
      "t",
      "run1:a",
      Some("STEP#NEPTUNE#"),
      2,
      Some(ItemKey("run1:a", "RUN")),
      true
    )
    assertEquals(r.keyConditionExpression(), "#n0 = :v0 AND begins_with(#n1, :v1)")
    assertEquals(r.expressionAttributeNames().asScala.toMap, Map("#n0" -> "pk", "#n1" -> "sk"))
    assertEquals(r.expressionAttributeValues().get(":v1").s(), "STEP#NEPTUNE#")
    assertEquals(r.limit().intValue, 2)
    assertEquals(r.consistentRead().booleanValue, true)
    assertEquals(r.exclusiveStartKey().get("sk").s(), "RUN")
  }

  test("attribute values round trip S, N, BOOL, L, M; other types are refused") {
    val v = AttrValue.M(
      Map(
        "s" -> AttrValue.S("x"),
        "n" -> AttrValue.N(BigDecimal(42)),
        "b" -> AttrValue.Bool(true),
        "l" -> AttrValue.L(Vector(AttrValue.S("a"), AttrValue.L(Vector.empty)))
      )
    )
    assertEquals(DynamoDbTable.fromSdk(DynamoDbTable.toSdk(v)), Right(v))
    assertEquals(
      DynamoDbTable.fromSdk(AttributeValue.fromSs(java.util.List.of("a"))).left.map(_.code),
      Left("UNSUPPORTED_ATTRIBUTE_TYPE")
    )
  }

  test("ConditionalCheckFailedException with the old item gives ConditionFailed(Some(old))") {
    val c = new StubDdb
    val old = item("p", "s", "contentSha256" -> AttrValue.S("h1"))
    c.errors.enqueue(
      ConditionalCheckFailedException.builder().item(DynamoDbTable.toSdkItem(old)).build()
    )
    assertEquals(
      new DynamoDbTable(c, "t").put(item("p", "s"), Some(Condition.AttributeNotExists("pk"))),
      Right(WriteOutcome.ConditionFailed(Some(old)))
    )
  }

  test("ConditionalCheckFailedException without the item gives ConditionFailed(None)") {
    val c = new StubDdb
    c.errors.enqueue(ConditionalCheckFailedException.builder().build())
    assertEquals(
      new DynamoDbTable(c, "t")
        .update(ItemKey("p", "s"), Condition.AttributeExists("v"), Map.empty, Set("v")),
      Right(WriteOutcome.ConditionFailed(None))
    )
  }

  test("a 500 and throttling map to retryable classes; validation is not retried") {
    def ddbErr(status: Int, code: String) =
      DynamoDbException
        .builder()
        .statusCode(status)
        .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build())
        .build()
    val c = new StubDdb
    c.errors.enqueue(
      ddbErr(500, "InternalServerError"),
      ddbErr(400, "ProvisionedThroughputExceededException"),
      ddbErr(400, "ValidationException")
    )
    val t = new DynamoDbTable(c, "t")
    assertEquals(t.put(item("p", "s"), None).left.map(_.errorClass), Left(ErrorClass.ServerError))
    assertEquals(t.put(item("p", "s"), None).left.map(_.errorClass), Left(ErrorClass.Throttling))
    assertEquals(t.put(item("p", "s"), None).left.map(_.errorClass), Left(ErrorClass.Validation))
  }

  test("key and size checks happen before any request") {
    val c = new StubDdb
    val t = new DynamoDbTable(c, "t")
    assertEquals(t.put(item("p" * 2049, "s"), None).left.map(_.code), Left("KEY_TOO_LONG"))
    assertEquals(
      t.put(item("p", "s", "big" -> AttrValue.S("x" * (400 * 1024))), None).left.map(_.code),
      Left("ITEM_TOO_LARGE")
    )
    assertEquals(
      t.update(
        ItemKey("p", "s"),
        Condition.AttributeExists("v"),
        Map("pk" -> AttrValue.S("x")),
        Set.empty
      ).left
        .map(_.code),
      Left("KEY_ATTRIBUTE_UPDATE")
    )
    assertEquals(c.puts.size + c.updates.size, 0)
  }

  test("query maps items and LastEvaluatedKey; get maps an empty item to None") {
    val c = new StubDdb
    c.queryResponse = QueryResponse
      .builder()
      .items(DynamoDbTable.toSdkItem(item("p", "a")))
      .lastEvaluatedKey(DynamoDbTable.toSdkItem(item("p", "a")))
      .build()
    val t = new DynamoDbTable(c, "t")
    assertEquals(
      t.query("p", None, 1, None, consistent = true),
      Right(QueryPage(Vector(item("p", "a")), Some(ItemKey("p", "a"))))
    )
    assertEquals(t.get(ItemKey("p", "a"), consistent = true), Right(None))
    c.getResponse = GetItemResponse.builder().item(DynamoDbTable.toSdkItem(item("p", "a"))).build()
    assertEquals(t.get(ItemKey("p", "a"), consistent = true), Right(Some(item("p", "a"))))
  }

  test("batchPut returns UnprocessedItems and refuses duplicate keys and bad sizes") {
    val c = new StubDdb
    val back = WriteRequest
      .builder()
      .putRequest(PutRequest.builder().item(DynamoDbTable.toSdkItem(item("p", "b"))).build())
      .build()
    c.batchResponse = BatchWriteItemResponse
      .builder()
      .unprocessedItems(Map("t" -> java.util.List.of(back)).asJava)
      .build()
    val t = new DynamoDbTable(c, "t")
    assertEquals(
      t.batchPut(Vector(item("p", "a"), item("p", "b"))),
      Right(BatchPutOutcome(Vector(item("p", "b"))))
    )
    assertEquals(
      t.batchPut(Vector(item("p", "a"), item("p", "a"))).left.map(_.code),
      Left("DUPLICATE_KEYS_IN_BATCH")
    )
    assertEquals(t.batchPut(Vector.empty).left.map(_.code), Left("INVALID_BATCH_SIZE"))
    assertEquals(
      DynamoDbTable.batchRequest("t", Vector(item("p", "a"))).requestItems().get("t").size,
      1
    )
  }
}
