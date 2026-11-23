package scholarchain.storage.ports

import munit.FunSuite
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.vectors.{IndexSpec, MetadataValue, VectorFilter}

/** Port value types: loader statuses, key validation, error constructors, metadata JSON. */
class PortTypesSuite extends FunSuite {

  test("every section 3.2 loader status maps from its wire value; an unknown one is kept raw") {
    assertEquals(LoaderJobStatus.Known.size, 15)
    LoaderJobStatus.Known.foreach(s => assertEquals(LoaderJobStatus.fromWire(s.wire), s))
    assertEquals(
      LoaderJobStatus.fromWire("LOAD_SOMETHING_NEW"),
      LoaderJobStatus.Unknown("LOAD_SOMETHING_NEW")
    )
    assertEquals(
      LoaderJobStatus.FeedModifiedOrDeleted.wire,
      "LOAD_DATA_FAILED_DUE_TO_FEED_MODIFIED_OR_DELETED"
    )
  }

  test("ItemKey.validate: limits at the boundary, empty keys, non-string keys") {
    assertEquals(ItemKey.validate(ItemKey("p" * 2048, "s" * 1024)).isRight, true)
    assertEquals(ItemKey.validate(ItemKey("p" * 2049, "s")).left.map(_.code), Left("KEY_TOO_LONG"))
    // 513 two-byte characters = 1,026 bytes
    assertEquals(ItemKey.validate(ItemKey("p", "é" * 513)).left.map(_.code), Left("KEY_TOO_LONG"))
    assertEquals(ItemKey.validate(ItemKey("", "s")).left.map(_.code), Left("EMPTY_KEY"))
    assertEquals(ItemKey.of(Map("pk" -> AttrValue.S("p"), "sk" -> AttrValue.N(1))), None)
  }

  test("StoreError constructors carry class, code and status") {
    assertEquals(
      StoreError.validation("C", "m"),
      StoreError(ErrorClass.Validation, "C", "m", Some(400))
    )
    assertEquals(StoreError.sizeLimit("C", "m").errorClass, ErrorClass.SizeLimit)
    assertEquals(StoreError.missing("C", "m").httpStatus, Some(404))
    assertEquals(StoreError.throttled().httpStatus, Some(429))
    assertEquals(StoreError.serverError().errorClass, ErrorClass.ServerError)
  }

  test("ObjectHead exposes the storage metadata keys") {
    val h = ObjectHead(3L, Map("scholarchain-sha256" -> "h", "scholarchain-run-id" -> "r"))
    assertEquals((h.sha256, h.runId), (Some("h"), Some("r")))
    assertEquals(ObjectHead(0L, Map.empty).sha256, None)
  }

  test("metadata JSON forms and filter keys") {
    assertEquals(MetadataValue.StrList(Vector("a")).toJson, ujson.Arr(ujson.Str("a")))
    assertEquals(MetadataValue.Bool(true).toJson, ujson.Bool(true))
    assertEquals(MetadataValue.Num(2.0).toJson, ujson.Num(2.0))
    val f = VectorFilter.Or(
      Vector(
        VectorFilter.And(
          Vector(VectorFilter.Ne("a", MetadataValue.Str("x")), VectorFilter.In("b", Vector.empty))
        ),
        VectorFilter.Nin("c", Vector.empty),
        VectorFilter.Exists("d", exists = true),
        VectorFilter.Range("e", None, None, None, None),
        VectorFilter.Eq("f", MetadataValue.Num(1))
      )
    )
    assertEquals(f.keys, Set("a", "b", "c", "d", "e", "f"))
  }

  test("index names: the five design names are valid") {
    Vector(
      "researcher-profile-v1",
      "collaboration-community-v1",
      "paper-abstract-v1",
      "collaboration-path-v1",
      "topic-institution-summary-v1"
    ).foreach(n => assert(IndexSpec.isValidName(n), n))
    assert(!IndexSpec.isValidName("-bad"))
  }
}
