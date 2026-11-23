package scholarchain.storage.contract

import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass

/**
 * Contract of [[KeyValueTable]] (STORAGE.md section 4). Behaviours marked `[U]` in section 14 are
 * asserted only in the form both answers allow (for example, the old item on a failed condition is
 * checked only when present), so the AWS run records rather than breaks on them.
 */
abstract class KeyValueTableContractSuite extends PortContractSuite {

  def newTable(): KeyValueTable

  private def pk(name: String) = s"$uniquePrefix#$name"
  private def item(p: String, s: String, extra: (String, AttrValue)*): Item =
    Map(ItemKey.Pk -> AttrValue.S(p), ItemKey.Sk -> AttrValue.S(s)) ++ extra
  private val notExists = Some(Condition.AttributeNotExists(ItemKey.Pk))

  contract("create-only put writes once; the second put fails the condition and writes nothing") {
    val t = newTable()
    val first = item(pk("a"), "RUN", "contentSha256" -> AttrValue.S("h1"))
    assertEquals(t.put(first, notExists), Right(WriteOutcome.Written))
    val second = item(pk("a"), "RUN", "contentSha256" -> AttrValue.S("h2"))
    t.put(second, notExists) match {
      case Right(WriteOutcome.ConditionFailed(old)) => old.foreach(o => assertEquals(o, first))
      case other => fail(s"expected ConditionFailed, got $other")
    }
    assertEquals(t.get(ItemKey(pk("a"), "RUN"), consistent = true), Right(Some(first)))
  }

  contract("attribute_not_exists(sk) is create-only on a composite key (section 14 item 24)") {
    val t = newTable()
    val c = Some(Condition.AttributeNotExists(ItemKey.Sk))
    assertEquals(t.put(item(pk("b"), "OCCUPANT#GRAPH"), c), Right(WriteOutcome.Written))
    assert(
      t.put(item(pk("b"), "OCCUPANT#GRAPH"), c).exists(_.isInstanceOf[WriteOutcome.ConditionFailed])
    )
    assertEquals(t.put(item(pk("b"), "RUN#x"), c), Right(WriteOutcome.Written))
  }

  contract("conditional update applies on a matching version and fails on a stale one") {
    val t = newTable()
    val k = ItemKey(pk("c"), "OCCUPANT#GRAPH")
    t.put(item(k.pk, k.sk, "state" -> AttrValue.S("LOADING"), "version" -> AttrValue.N(1)), None)
    val cond = Condition.And(
      Vector(
        Condition.Equals("state", AttrValue.S("LOADING")),
        Condition.Equals("version", AttrValue.N(1))
      )
    )
    val set = Map("state" -> AttrValue.S("LOADED"), "version" -> AttrValue.N(2))
    assertEquals(t.update(k, cond, set, Set.empty), Right(WriteOutcome.Written))
    assert(t.update(k, cond, set, Set.empty).exists(_.isInstanceOf[WriteOutcome.ConditionFailed]))
    assertEquals(
      t.get(k, consistent = true).map(_.flatMap(_.get("state"))),
      Right(Some(AttrValue.S("LOADED")))
    )
  }

  contract("update removes attributes and creates an absent item when the condition allows") {
    val t = newTable()
    val k = ItemKey(pk("d"), "ACTIVE")
    val created =
      t.update(k, Condition.AttributeNotExists(ItemKey.Sk), Map("v" -> AttrValue.N(1)), Set.empty)
    assertEquals(created, Right(WriteOutcome.Written))
    t.update(k, Condition.AttributeExists("v"), Map("w" -> AttrValue.Bool(true)), Set("v"))
    assertEquals(
      t.get(k, consistent = true),
      Right(Some(item(k.pk, k.sk, "w" -> AttrValue.Bool(true))))
    )
  }

  contract("query pages in byte-wise sk order with a prefix until lastEvaluatedKey is absent") {
    val t = newTable()
    val p = pk("e")
    Vector(
      "STEP#N#FILE#00002",
      "STEP#N#FILE#00000",
      "RUN",
      "STEP#N#FILE#00001",
      "STEP#D#FILE#00000"
    )
      .foreach(s => t.put(item(p, s), None))
    def all(prefix: Option[String]): Vector[String] = {
      var start: Option[ItemKey] = None
      var out = Vector.empty[String]
      var more = true
      var pages = 0
      while (more && pages < 10) {
        val page = t.query(p, prefix, 2, start, consistent = true).toOption.get
        out ++= page.items.flatMap(i => ItemKey.of(i).map(_.sk))
        start = page.lastEvaluatedKey
        more = start.isDefined
        pages += 1
      }
      out
    }
    assertEquals(
      all(Some("STEP#N#")),
      Vector("STEP#N#FILE#00000", "STEP#N#FILE#00001", "STEP#N#FILE#00002")
    )
    assertEquals(
      all(None),
      Vector(
        "RUN",
        "STEP#D#FILE#00000",
        "STEP#N#FILE#00000",
        "STEP#N#FILE#00001",
        "STEP#N#FILE#00002"
      )
    )
  }

  contract("a partition key over 2,048 bytes or a sort key over 1,024 bytes is KEY_TOO_LONG") {
    val t = newTable()
    val longPk = t.put(item("p" * 2049, "s"), None)
    val longSk = t.put(item(pk("f"), "s" * 1025), None)
    assertEquals(longPk.left.map(_.code), Left("KEY_TOO_LONG"))
    assertEquals(longSk.left.map(_.code), Left("KEY_TOO_LONG"))
    assertEquals(longSk.left.map(_.errorClass), Left(ErrorClass.SizeLimit))
    assertEquals(t.put(item(pk("f"), "s" * 1024), None), Right(WriteOutcome.Written))
  }

  contract("get of an absent item is None") {
    assertEquals(newTable().get(ItemKey(pk("g"), "none"), consistent = true), Right(None))
  }
}
