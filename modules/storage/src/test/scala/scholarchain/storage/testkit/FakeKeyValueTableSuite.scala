package scholarchain.storage.testkit

import java.util.concurrent.{Callable, CountDownLatch, Executors, TimeUnit}

import munit.FunSuite
import scholarchain.storage.contract.KeyValueTableContractSuite
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass

/** The [[KeyValueTable]] contract on the fake, with the old item returned. */
class FakeKeyValueTableContractSuite extends KeyValueTableContractSuite {
  def newTable(): KeyValueTable = new FakeKeyValueTable("scholarchain-example-run-ledger")
}

/** The same contract with the old item withheld (section 14 item 21, the other answer). */
class FakeKeyValueTableNoOldItemContractSuite extends KeyValueTableContractSuite {
  def newTable(): KeyValueTable =
    new FakeKeyValueTable("scholarchain-example-run-ledger", returnOldItem = false)
}

/** Fake-only DynamoDB behaviour (STORAGE.md sections 4, 9 `FakeKeyValueTableSuite`). */
class FakeKeyValueTableSuite extends FunSuite {

  private def item(p: String, s: String, extra: (String, AttrValue)*): Item =
    Map(ItemKey.Pk -> AttrValue.S(p), ItemKey.Sk -> AttrValue.S(s)) ++ extra
  private val notExists = Some(Condition.AttributeNotExists(ItemKey.Pk))

  test("ConditionFailed carries the old item when returnOldItem = true") {
    val t = new FakeKeyValueTable("t")
    val old = item("p", "s", "contentSha256" -> AttrValue.S("h1"))
    t.put(old, None)
    assertEquals(t.put(item("p", "s"), notExists), Right(WriteOutcome.ConditionFailed(Some(old))))
  }

  test("ConditionFailed carries no old item when returnOldItem = false") {
    val t = new FakeKeyValueTable("t", returnOldItem = false)
    t.put(item("p", "s"), None)
    assertEquals(t.put(item("p", "s"), notExists), Right(WriteOutcome.ConditionFailed(None)))
  }

  test(
    "an ambiguous 500 (applied) writes the item; the retry fails the condition with the same item"
  ) {
    val t = new FakeKeyValueTable("t")
    t.injector.inject(
      FakeKeyValueTable.Ops.Put,
      InjectedFailure(StoreError.serverError(), applied = true)
    )
    val it = item("p", "s", "contentSha256" -> AttrValue.S("h"))
    assertEquals(t.put(it, notExists).left.map(_.errorClass), Left(ErrorClass.ServerError))
    assertEquals(t.put(it, notExists), Right(WriteOutcome.ConditionFailed(Some(it))))
  }

  test("a 500 that was not applied writes nothing; throttling likewise") {
    val t = new FakeKeyValueTable("t")
    t.injector.inject(FakeKeyValueTable.Ops.Put, InjectedFailure(StoreError.serverError()))
    t.injector.inject(FakeKeyValueTable.Ops.Put, InjectedFailure(StoreError.throttled()))
    assert(t.put(item("p", "s"), None).isLeft)
    assertEquals(t.put(item("p", "s"), None).left.map(_.errorClass), Left(ErrorClass.Throttling))
    assertEquals(t.snapshot, Vector.empty)
    assertEquals(t.put(item("p", "s"), None), Right(WriteOutcome.Written))
  }

  test("an ambiguous 500 on update applies it; the read-back shows the intended version") {
    val t = new FakeKeyValueTable("t")
    t.put(item("p", "s", "version" -> AttrValue.N(1)), None)
    t.injector.inject(
      FakeKeyValueTable.Ops.Update,
      InjectedFailure(StoreError.serverError(), applied = true)
    )
    val r = t.update(
      ItemKey("p", "s"),
      Condition.Equals("version", AttrValue.N(1)),
      Map("version" -> AttrValue.N(2)),
      Set.empty
    )
    assert(r.isLeft)
    assertEquals(
      t.get(ItemKey("p", "s"), consistent = true).map(_.flatMap(_.get("version"))),
      Right(Some(AttrValue.N(2)))
    )
  }

  test("get and query return injected throttling") {
    val t = new FakeKeyValueTable("t")
    t.injector.inject(FakeKeyValueTable.Ops.Get, InjectedFailure(StoreError.throttled()))
    t.injector.inject(FakeKeyValueTable.Ops.Query, InjectedFailure(StoreError.throttled()))
    assertEquals(t.get(ItemKey("p", "s"), consistent = true).left.map(_.code), Left("THROTTLED"))
    assertEquals(t.query("p", None, 1, None, consistent = true).left.map(_.code), Left("THROTTLED"))
  }

  test("two concurrent create-only claims on one item: exactly one wins") {
    val t = new FakeKeyValueTable("t")
    val pool = Executors.newFixedThreadPool(8)
    val start = new CountDownLatch(1)
    val results = (1 to 8).map { i =>
      val task: Callable[Either[StoreError, WriteOutcome]] = () => {
        start.await()
        t.put(
          item("NEPTUNE#c1", "OCCUPANT#GRAPH", "loadRunId" -> AttrValue.S(s"l$i")),
          Some(Condition.AttributeNotExists(ItemKey.Sk))
        )
      }
      pool.submit(task)
    }
    start.countDown()
    val outcomes = results.map(_.get(10, TimeUnit.SECONDS))
    pool.shutdown()
    assertEquals(outcomes.count(_ == Right(WriteOutcome.Written)), 1)
    assertEquals(outcomes.count(_.exists(_.isInstanceOf[WriteOutcome.ConditionFailed])), 7)
  }

  test("query sets lastEvaluatedKey when a page is cut by limit, even with no item after it") {
    val t = new FakeKeyValueTable("t")
    Vector("a", "b").foreach(s => t.put(item("p", s), None))
    val p1 = t.query("p", None, 2, None, consistent = true).toOption.get
    assertEquals(p1.lastEvaluatedKey, Some(ItemKey("p", "b")))
    val p2 = t.query("p", None, 2, p1.lastEvaluatedKey, consistent = true).toOption.get
    assertEquals(p2, QueryPage(Vector.empty, None))
    assertEquals(
      t.query("p", None, 3, None, consistent = true).map(_.lastEvaluatedKey),
      Right(None)
    )
  }

  test("query cuts a page at maxPageBytes") {
    val t = new FakeKeyValueTable("t", maxPageBytes = 30L)
    Vector("a", "b", "c").foreach(s => t.put(item("p", s, "x" -> AttrValue.S("0123456789")), None))
    // each item: "pk"+"p" (3) + "sk"+s (3) + "x"+10 (11) = 17 bytes; 2 items pass 30
    val p1 = t.query("p", None, 100, None, consistent = true).toOption.get
    assertEquals(p1.items.size, 1)
    assertEquals(p1.lastEvaluatedKey, Some(ItemKey("p", "a")))
  }

  test("query rejects a limit outside 1..1000 and a start key of another partition") {
    val t = new FakeKeyValueTable("t")
    assertEquals(
      t.query("p", None, 0, None, consistent = true).left.map(_.code),
      Left("INVALID_LIMIT")
    )
    assertEquals(
      t.query("p", None, 1, Some(ItemKey("q", "a")), consistent = true).left.map(_.code),
      Left("INVALID_START_KEY")
    )
  }

  test("an item over maxItemBytes is ITEM_TOO_LARGE and is not written") {
    val t = new FakeKeyValueTable("t", maxItemBytes = 20L)
    // "pk"+"p" = 3, "sk"+"s" = 3, "record" (6) + 9 = 15: 21 bytes
    val big = item("p", "s", "record" -> AttrValue.S("x" * 9))
    assertEquals(
      t.put(big, None).left.map(e => (e.errorClass, e.code)),
      Left((ErrorClass.SizeLimit, "ITEM_TOO_LARGE"))
    )
    assertEquals(
      t.put(item("p", "s", "record" -> AttrValue.S("x" * 8)), None),
      Right(WriteOutcome.Written)
    )
  }

  test("ItemSize estimate of each attribute type, literal") {
    val i: Item = Map(
      "s" -> AttrValue.S("ab"),
      "n" -> AttrValue.N(BigDecimal("12.50")),
      "b" -> AttrValue.Bool(true),
      "l" -> AttrValue.L(Vector(AttrValue.S("x"))),
      "m" -> AttrValue.M(Map("k" -> AttrValue.S("v")))
    )
    // s: 1+2, n: 1+5, b: 1+1, l: 1+3+(1+1), m: 1+3+(1+1+1)
    assertEquals(ItemSize.bytes(i), 3L + 6L + 2L + 6L + 7L)
  }

  test("an item without string pk and sk is MISSING_KEY_ATTRIBUTE; empty keys are EMPTY_KEY") {
    val t = new FakeKeyValueTable("t")
    assertEquals(
      t.put(Map("pk" -> AttrValue.N(1)), None).left.map(_.code),
      Left("MISSING_KEY_ATTRIBUTE")
    )
    assertEquals(t.put(item("", "s"), None).left.map(_.code), Left("EMPTY_KEY"))
  }

  test("update may not set or remove pk or sk") {
    val t = new FakeKeyValueTable("t")
    val r = t.update(
      ItemKey("p", "s"),
      Condition.AttributeNotExists("pk"),
      Map("sk" -> AttrValue.S("x")),
      Set.empty
    )
    assertEquals(r.left.map(_.code), Left("KEY_ATTRIBUTE_UPDATE"))
  }

  test("batchPut writes without conditions and returns injected UnprocessedItems unwritten") {
    val t = new FakeKeyValueTable("t")
    t.put(item("p", "a", "v" -> AttrValue.N(1)), None)
    t.injectUnprocessed(1)
    val batch = Vector(item("p", "a", "v" -> AttrValue.N(2)), item("p", "b"), item("p", "c"))
    assertEquals(t.batchPut(batch), Right(BatchPutOutcome(Vector(item("p", "c")))))
    assertEquals(t.snapshot, Vector(item("p", "a", "v" -> AttrValue.N(2)), item("p", "b")))
    assertEquals(t.batchPut(Vector(item("p", "c"))), Right(BatchPutOutcome(Vector.empty)))
  }

  test("batchPut rejects two puts on one key, an empty batch and more than 25 items") {
    val t = new FakeKeyValueTable("t")
    assertEquals(
      t.batchPut(Vector(item("p", "a"), item("p", "a"))).left.map(_.code),
      Left("DUPLICATE_KEYS_IN_BATCH")
    )
    assertEquals(t.batchPut(Vector.empty).left.map(_.code), Left("INVALID_BATCH_SIZE"))
    assertEquals(
      t.batchPut((1 to 26).map(i => item("p", s"$i")).toVector).left.map(_.code),
      Left("INVALID_BATCH_SIZE")
    )
    assertEquals(t.snapshot, Vector.empty)
  }

  test("batchPut propagates an invalid item and injected throttling") {
    val t = new FakeKeyValueTable("t")
    assertEquals(t.batchPut(Vector(item("p", "s" * 1025))).left.map(_.code), Left("KEY_TOO_LONG"))
    t.injector.inject(FakeKeyValueTable.Ops.BatchPut, InjectedFailure(StoreError.throttled()))
    assertEquals(t.batchPut(Vector(item("p", "a"))).left.map(_.code), Left("THROTTLED"))
  }

  test("TTL: an expired item stays readable until removeExpired removes it") {
    val t = new FakeKeyValueTable("t", ttlAttribute = Some("expiresAt"))
    t.put(item("p", "old", "expiresAt" -> AttrValue.N(100)), None)
    t.put(item("p", "new", "expiresAt" -> AttrValue.N(300)), None)
    t.put(item("p", "none"), None)
    assert(t.get(ItemKey("p", "old"), consistent = true).exists(_.isDefined))
    assertEquals(t.removeExpired(200L), 1)
    assertEquals(t.get(ItemKey("p", "old"), consistent = true), Right(None))
    assertEquals(t.snapshot.flatMap(ItemKey.of).map(_.sk), Vector("new", "none"))
  }

  test("removeExpired is a no-op without a TTL attribute") {
    val t = new FakeKeyValueTable("t")
    t.put(item("p", "old", "expiresAt" -> AttrValue.N(1)), None)
    assertEquals(t.removeExpired(200L), 0)
  }

  test("Or and AttributeExists conditions") {
    val t = new FakeKeyValueTable("t")
    t.put(item("p", "s", "v" -> AttrValue.N(3)), None)
    val c = Condition.Or(
      Vector(Condition.AttributeNotExists("sk"), Condition.Equals("v", AttrValue.N(3)))
    )
    assertEquals(t.put(item("p", "s", "v" -> AttrValue.N(4)), Some(c)), Right(WriteOutcome.Written))
    assert(
      t.put(item("p", "s"), Some(Condition.AttributeExists("missing")))
        .exists(_ != WriteOutcome.Written)
    )
  }
}
