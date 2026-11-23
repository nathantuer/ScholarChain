package scholarchain.storage.repo

import munit.FunSuite
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.testkit.{FakeKeyValueTable, InjectedFailure}

private object KvItems {
  def item(p: String, s: String, extra: (String, AttrValue)*): Item =
    Map(ItemKey.Pk -> AttrValue.S(p), ItemKey.Sk -> AttrValue.S(s)) ++ extra
  def hashed(p: String, s: String, h: String): Item =
    item(p, s, Attr.ContentSha256 -> AttrValue.S(h))
}

/** `putIdempotent` (STORAGE.md section 4, section 9 `PutIdempotentSuite`). */
class PutIdempotentSuite extends FunSuite {
  import KvItems.*

  test("absent item: Created; same hash again: Unchanged with nothing written") {
    val t = fakeTable()
    val o = ops(t)
    assertEquals(
      o.putIdempotent(hashed("p", "s", "h1")),
      Right(Tracked(IdempotentOutcome.Created, false))
    )
    assertEquals(
      o.putIdempotent(hashed("p", "s", "h1")),
      Right(Tracked(IdempotentOutcome.Unchanged, false))
    )
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Get), 0) // old item came with the exception
  }

  test("old item in the exception with another hash: Conflict(CONTENT_CONFLICT), not retried") {
    val t = fakeTable()
    val o = ops(t)
    o.putIdempotent(hashed("p", "s", "h1"))
    assertEquals(
      o.putIdempotent(hashed("p", "s", "h2")),
      Right(Tracked(IdempotentOutcome.Conflict("CONTENT_CONFLICT", Some("h1")), false))
    )
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Put), 2)
    assertEquals(t.snapshot, Vector(hashed("p", "s", "h1")))
  }

  test("exception without the old item: GetItem fallback, equal hash Unchanged") {
    val t = fakeTable(returnOldItem = false)
    val o = ops(t)
    o.putIdempotent(hashed("p", "s", "h1"))
    assertEquals(
      o.putIdempotent(hashed("p", "s", "h1")),
      Right(Tracked(IdempotentOutcome.Unchanged, false))
    )
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Get), 1)
  }

  test("exception without the old item: GetItem fallback, different hash Conflict") {
    val t = fakeTable(returnOldItem = false)
    val o = ops(t)
    o.putIdempotent(hashed("p", "s", "h1"))
    assertEquals(
      o.putIdempotent(hashed("p", "s", "h2")),
      Right(Tracked(IdempotentOutcome.Conflict("CONTENT_CONFLICT", Some("h1")), false))
    )
  }

  test("exception without the old item and no item on GetItem: Conflict(ITEM_VANISHED)") {
    // A table whose condition fails while the strongly consistent read finds no item.
    val vanishing = new KeyValueTable {
      def tableName = "t"
      def get(key: ItemKey, consistent: Boolean) = Right(None)
      def put(item: Item, condition: Option[Condition]) = Right(WriteOutcome.ConditionFailed(None))
      def update(key: ItemKey, c: Condition, s: Map[String, AttrValue], r: Set[String]) =
        Right(WriteOutcome.Written)
      def query(pk: String, p: Option[String], l: Int, s: Option[ItemKey], c: Boolean) =
        Right(QueryPage(Vector.empty, None))
      def batchPut(items: Vector[Item]) = Right(BatchPutOutcome(Vector.empty))
    }
    assertEquals(
      ops(vanishing).putIdempotent(hashed("p", "s", "h1")),
      Right(Tracked(IdempotentOutcome.Conflict("ITEM_VANISHED", None), false))
    )
  }

  test(
    "ambiguous 500 that was applied: the retry fails the condition with an equal hash, Unchanged and ambiguous"
  ) {
    val t = fakeTable()
    t.injector.inject(FakeKeyValueTable.Ops.Put, appliedServerError)
    assertEquals(
      ops(t).putIdempotent(hashed("p", "s", "h1")),
      Right(Tracked(IdempotentOutcome.Unchanged, true))
    )
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Put), 2)
  }

  test("500 not applied: the retry creates the item; still flagged ambiguous") {
    val t = fakeTable()
    t.injector.inject(FakeKeyValueTable.Ops.Put, serverError)
    assertEquals(
      ops(t).putIdempotent(hashed("p", "s", "h1")),
      Right(Tracked(IdempotentOutcome.Created, true))
    )
  }

  test("throttling is retried and not ambiguous; validation is not retried") {
    val t = fakeTable()
    t.injector.inject(FakeKeyValueTable.Ops.Put, InjectedFailure(StoreError.throttled()))
    assertEquals(
      ops(t).putIdempotent(hashed("p", "s", "h1")),
      Right(Tracked(IdempotentOutcome.Created, false))
    )
    t.injector.inject(
      FakeKeyValueTable.Ops.Put,
      InjectedFailure(StoreError.validation("ValidationException", "bad"))
    )
    assertEquals(
      ops(t).putIdempotent(hashed("p", "t", "h1")).left.map(_.code),
      Left("ValidationException")
    )
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Put), 3)
  }

  test("five server errors exhaust the default policy: RETRIES_EXHAUSTED") {
    val t = fakeTable()
    t.injector.inject(FakeKeyValueTable.Ops.Put, Vector.fill(5)(serverError)*)
    val r = ops(t).putIdempotent(hashed("p", "s", "h1"))
    assertEquals(
      r.left.map(e => (e.code, e.errorClass)),
      Left(("RETRIES_EXHAUSTED", ErrorClass.ServerError))
    )
  }
}

/** Paging (section 4 "Paging", section 9 `QueryPagingSuite`). */
class QueryPagingSuite extends FunSuite {
  import KvItems.*

  private def seeded(n: Int): FakeKeyValueTable = {
    val t = fakeTable()
    (0 until n).foreach(i => t.put(item("p", f"S#$i%02d"), None))
    t
  }

  test("three pages are followed to the end; every item once, in sk order") {
    val t = seeded(7)
    val r = ops(t).queryAll("p", Some("S#"), bound = 10, pageLimit = 3)
    assertEquals(
      r.map(_.flatMap(ItemKey.of).map(_.sk)),
      Right(Vector("S#00", "S#01", "S#02", "S#03", "S#04", "S#05", "S#06"))
    )
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Query), 3)
  }

  test("exactly the bound is not an error, even when the last page carries a LastEvaluatedKey") {
    val t = seeded(6)
    assertEquals(ops(t).queryAll("p", None, bound = 6, pageLimit = 3).map(_.size), Right(6))
  }

  test("one item over the bound is RESULT_BOUND_EXCEEDED, never a silent cut") {
    val t = seeded(7)
    assertEquals(
      ops(t).queryAll("p", None, bound = 6, pageLimit = 3).left.map(_.code),
      Left("RESULT_BOUND_EXCEEDED")
    )
  }

  test("a throttled page is retried; an empty partition is an empty result; bound 0 is refused") {
    val t = seeded(2)
    t.injector.inject(FakeKeyValueTable.Ops.Query, InjectedFailure(StoreError.throttled()))
    assertEquals(ops(t).queryAll("p", None, bound = 5).map(_.size), Right(2))
    assertEquals(ops(t).queryAll("none", None, bound = 5), Right(Vector.empty))
    assertEquals(ops(t).queryAll("p", None, bound = 0).left.map(_.code), Left("INVALID_BOUND"))
  }

  test("pages cut by size (1 MB in the fake) are followed too") {
    val t = new FakeKeyValueTable("t", maxPageBytes = 2000L)
    (0 until 4).foreach(i => t.put(item("p", s"S#$i", "pad" -> AttrValue.S("x" * 900)), None))
    assertEquals(ops(t).queryAll("p", None, bound = 10).map(_.size), Right(4))
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Query), 2)
  }
}

/** Size and key checks (section 4, section 9 `ItemSizeSuite`) and the common codec. */
class ItemSizeSuite extends FunSuite {
  import KvItems.*

  test("ITEM_TOO_LARGE above the threshold; at the threshold it passes") {
    val i = item("p", "s", "x" -> AttrValue.S("abc"))
    val size = ItemSize.bytes(i)
    assertEquals(size, 2L + 1 + 2 + 1 + 1 + 3) // pk p, sk s, x abc
    assertEquals(ItemCodec.checkSize(i, size), Right(i))
    assertEquals(
      ItemCodec.checkSize(i, size - 1).left.map(e => (e.code, e.errorClass)),
      Left(("ITEM_TOO_LARGE", ErrorClass.SizeLimit))
    )
  }

  test("KEY_TOO_LONG for pk over 2,048 and sk over 1,024 UTF-8 bytes; at the limits it passes") {
    assertEquals(
      ItemCodec.checkSize(item("p" * 2049, "s"), 1000000L).left.map(_.code),
      Left("KEY_TOO_LONG")
    )
    assertEquals(
      ItemCodec.checkSize(item("p", "é" * 513), 1000000L).left.map(_.code),
      Left("KEY_TOO_LONG")
    )
    assert(ItemCodec.checkSize(item("p" * 2048, "s" * 1024), 1000000L).isRight)
  }

  test("common attributes: record, contentSha256 of record, schemaVersion, runId, provenanceIds") {
    val i =
      ItemCodec.common(ItemKey("p", "s"), "{}\n", 2, GraphRunId, Vector("ds1:dblp:2026-10-01"))
    assertEquals(
      i.get(Attr.ContentSha256),
      Some(AttrValue.S("ca3d163bab055381827226140568f3bef7eaac187cebd76878e0b63e9e442356"))
    )
    assertEquals(i.get(Attr.SchemaVersion), Some(AttrValue.N(2)))
    assertEquals(
      i.get(Attr.ProvenanceIds),
      Some(AttrValue.L(Vector(AttrValue.S("ds1:dblp:2026-10-01"))))
    )
    assertEquals(ItemCodec.verifiedRecord(i), Right("{}\n"))
    val tampered = i.updated(Attr.Record, AttrValue.S("{ }\n"))
    assertEquals(ItemCodec.verifiedRecord(tampered).left.map(_.code), Left("CONTENT_HASH_MISMATCH"))
  }
}
