package scholarchain.storage.testkit

import munit.FunSuite
import scholarchain.storage.contract.VectorStoreContractSuite
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.vectors.*

/** The [[VectorStore]] contract on the fake. */
class FakeVectorStoreContractSuite extends VectorStoreContractSuite {
  def newStore(): VectorStore = new FakeVectorStore
}

/** Fake-only S3 Vectors behaviour (section 5.1 limits, section 5.5 assumptions). */
class FakeVectorStoreSuite extends FunSuite {

  private val spec =
    IndexSpec(
      "researcher-profile-v1",
      2,
      DistanceMetric.Euclidean,
      IndexSpec.Float32,
      Vector("textS3Uri")
    )
  private def store(mode: IndexMode = IndexMode.Classic): FakeVectorStore = {
    val s = new FakeVectorStore(mode = mode)
    s.createIndex(spec)
    s
  }
  private def v(
      key: String,
      meta: Map[String, MetadataValue] = Map.empty,
      data: Vector[Float] = Vector(0f, 1f)
  ) =
    VectorRecord(key, data, meta)
  private def code(r: Either[StoreError, ?]) = r.left.map(_.code)

  test("createIndex of an existing name is INDEX_ALREADY_EXISTS; the spec stays immutable") {
    val s = store()
    val changed = spec.copy(dimension = 8)
    assertEquals(code(s.createIndex(changed)), Left("INDEX_ALREADY_EXISTS"))
    assertEquals(s.describeIndex(spec.name), Right(spec))
  }

  test("createIndex validates every IndexSpec field") {
    val s = new FakeVectorStore
    val bad = Vector(
      spec.copy(name = "Bad_Name"),
      spec.copy(name = "ab"),
      spec.copy(dimension = 0),
      spec.copy(dimension = 4097),
      spec.copy(dataType = "float16"),
      spec.copy(nonFilterableKeys = (1 to 11).map(i => s"k$i").toVector),
      spec.copy(nonFilterableKeys = Vector("a", "a")),
      spec.copy(nonFilterableKeys = Vector("k" * 64))
    )
    bad.foreach(b => assertEquals(code(s.createIndex(b)), Left("INVALID_INDEX_SPEC"), b.toString))
    assertEquals(IndexSpec.errors(spec), Vector.empty)
  }

  test("describeIndex sorts the non-filterable keys") {
    val s = new FakeVectorStore
    s.createIndex(
      spec.copy(name = "paper-abstract-v1", nonFilterableKeys = Vector("textS3Uri", "evidenceRef"))
    )
    assertEquals(
      s.describeIndex("paper-abstract-v1").map(_.nonFilterableKeys),
      Right(Vector("evidenceRef", "textS3Uri"))
    )
  }

  test("an existing key is overwritten (put semantics assumption)") {
    val s = store()
    s.putVectors(spec.name, Vector(v("k1", data = Vector(1f, 0f))))
    s.putVectors(spec.name, Vector(v("k1", data = Vector(0f, 1f))))
    assertEquals(s.contents(spec.name), Vector(v("k1", data = Vector(0f, 1f))))
  }

  test("a key twice in one request is DUPLICATE_KEYS_IN_REQUEST and nothing is written") {
    val s = store()
    assertEquals(
      code(s.putVectors(spec.name, Vector(v("k1"), v("k2"), v("k1")))),
      Left("DUPLICATE_KEYS_IN_REQUEST")
    )
    assertEquals(s.contents(spec.name), Vector.empty)
  }

  test("batch size 1..500") {
    val s = store()
    assertEquals(code(s.putVectors(spec.name, Vector.empty)), Left("INVALID_BATCH_SIZE"))
    assertEquals(
      code(s.putVectors(spec.name, (1 to 501).map(i => v(s"k$i")).toVector)),
      Left("INVALID_BATCH_SIZE")
    )
    assertEquals(s.putVectors(spec.name, (1 to 500).map(i => v(s"k$i")).toVector), Right(()))
  }

  test("dimension, non-finite value and key length are rejected") {
    val s = new FakeVectorStore(maxKeyLength = 68)
    s.createIndex(spec)
    assertEquals(
      code(s.putVectors(spec.name, Vector(v("k", data = Vector(1f))))),
      Left("DIMENSION_MISMATCH")
    )
    assertEquals(
      code(s.putVectors(spec.name, Vector(v("k", data = Vector(Float.NaN, 0f))))),
      Left("NON_FINITE_VALUE")
    )
    assertEquals(
      code(s.putVectors(spec.name, Vector(v("k", data = Vector(Float.PositiveInfinity, 0f))))),
      Left("NON_FINITE_VALUE")
    )
    assertEquals(code(s.putVectors(spec.name, Vector(v("k" * 69)))), Left("INVALID_VECTOR_KEY"))
    assertEquals(code(s.putVectors(spec.name, Vector(v("")))), Left("INVALID_VECTOR_KEY"))
    assertEquals(s.putVectors(spec.name, Vector(v("k" * 68))), Right(()))
  }

  test("metadata key count (50) and key name length (63)") {
    val s = store()
    val fifty = (1 to 50).map(i => s"k$i" -> MetadataValue.Bool(true)).toMap
    assertEquals(s.putVectors(spec.name, Vector(v("a", fifty))), Right(()))
    assertEquals(
      code(s.putVectors(spec.name, Vector(v("b", fifty + ("k51" -> MetadataValue.Bool(true)))))),
      Left("TOO_MANY_METADATA_KEYS")
    )
    assertEquals(
      code(s.putVectors(spec.name, Vector(v("c", Map("x" * 64 -> MetadataValue.Num(1)))))),
      Left("METADATA_KEY_TOO_LONG")
    )
    assertEquals(
      s.putVectors(spec.name, Vector(v("d", Map("x" * 63 -> MetadataValue.Num(1))))),
      Right(())
    )
  }

  test("filterable budget 2,048 bytes CLASSIC: at the limit passes, one byte over fails") {
    val s = store()
    // {"f":"<n x>"} is n + 8 bytes
    val at = Map("f" -> MetadataValue.Str("x" * 2040))
    val over = Map("f" -> MetadataValue.Str("x" * 2041))
    assertEquals(s.putVectors(spec.name, Vector(v("a", at))), Right(()))
    assertEquals(
      code(s.putVectors(spec.name, Vector(v("b", over)))),
      Left("FILTERABLE_METADATA_TOO_LARGE")
    )
    assertEquals(s.filterableBudget, 2048)
  }

  test("non-filterable metadata counts only towards the total budget (40,960 CLASSIC)") {
    val s = store()
    // {"textS3Uri":"<n x>"} is n + 16 bytes
    val at = Map("textS3Uri" -> MetadataValue.Str("x" * (40960 - 16)))
    val over = Map("textS3Uri" -> MetadataValue.Str("x" * (40960 - 15)))
    assertEquals(s.putVectors(spec.name, Vector(v("a", at))), Right(()))
    assertEquals(code(s.putVectors(spec.name, Vector(v("b", over)))), Left("METADATA_TOO_LARGE"))
  }

  test("ENHANCED mode raises the budgets to 40 KB filterable and 100 KB total") {
    val s = store(IndexMode.Enhanced)
    assertEquals((s.filterableBudget, s.totalBudget), (40960, 102400))
    assertEquals(
      s.putVectors(spec.name, Vector(v("a", Map("f" -> MetadataValue.Str("x" * 3000))))),
      Right(())
    )
  }

  test("query: topK 1..100, dimension, filter only on filterable keys, unknown index") {
    val s = store()
    assertEquals(
      code(s.query(spec.name, Vector(0f, 1f), 0, None, returnMetadata = false)),
      Left("INVALID_TOP_K")
    )
    assertEquals(
      code(s.query(spec.name, Vector(0f, 1f), 101, None, returnMetadata = false)),
      Left("INVALID_TOP_K")
    )
    assertEquals(
      code(s.query(spec.name, Vector(0f), 1, None, returnMetadata = false)),
      Left("DIMENSION_MISMATCH")
    )
    val nf = Some(VectorFilter.Exists("textS3Uri", exists = true))
    assertEquals(
      code(s.query(spec.name, Vector(0f, 1f), 1, nf, returnMetadata = false)),
      Left("FILTER_ON_NON_FILTERABLE_KEY")
    )
    assertEquals(
      code(s.query("absent-v1", Vector(0f, 1f), 1, None, returnMetadata = false)),
      Left("INDEX_NOT_FOUND")
    )
    assertEquals(code(s.putVectors("absent-v1", Vector(v("a")))), Left("INDEX_NOT_FOUND"))
    assertEquals(code(s.getVectors("absent-v1", Vector("a"))), Left("INDEX_NOT_FOUND"))
  }

  test("filters: Ne, Range, In, Nin, Exists, And, Or and list membership; euclidean ties by key") {
    val s = store()
    def m(year: Double, topics: Vector[String]) =
      Map("year" -> MetadataValue.Num(year), "topicIds" -> MetadataValue.StrList(topics))
    s.putVectors(
      spec.name,
      Vector(
        v("b", m(2001, Vector("tp1:a"))),
        v("a", m(2010, Vector("tp1:b", "tp1:c"))),
        v("c", Map("x" -> MetadataValue.Bool(true)))
      )
    )
    def keys(f: VectorFilter) =
      s.query(spec.name, Vector(0f, 1f), 10, Some(f), returnMetadata = false).map(_.map(_.key))
    assertEquals(keys(VectorFilter.Eq("topicIds", MetadataValue.Str("tp1:c"))), Right(Vector("a")))
    assertEquals(keys(VectorFilter.Ne("topicIds", MetadataValue.Str("tp1:c"))), Right(Vector("b")))
    assertEquals(
      keys(VectorFilter.Range("year", Some(2001), None, None, Some(2010))),
      Right(Vector("a"))
    )
    assertEquals(
      keys(VectorFilter.Range("year", None, Some(2001), Some(2010), None)),
      Right(Vector("b"))
    )
    assertEquals(
      keys(VectorFilter.In("topicIds", Vector(MetadataValue.Str("tp1:a")))),
      Right(Vector("b"))
    )
    assertEquals(
      keys(VectorFilter.Nin("topicIds", Vector(MetadataValue.Str("tp1:a")))),
      Right(Vector("a"))
    )
    assertEquals(keys(VectorFilter.Exists("year", exists = false)), Right(Vector("c")))
    assertEquals(
      keys(
        VectorFilter.And(
          Vector(
            VectorFilter.Exists("year", exists = true),
            VectorFilter.Range("year", None, None, Some(2005), None)
          )
        )
      ),
      Right(Vector("b"))
    )
    assertEquals(
      keys(
        VectorFilter.Or(
          Vector(
            VectorFilter.Exists("x", exists = true),
            VectorFilter.Eq("year", MetadataValue.Num(2010))
          )
        )
      ),
      Right(Vector("a", "c"))
    )
  }

  test("injected throttling on put writes nothing; an applied failure writes and still fails") {
    val s = store()
    s.injector.inject(FakeVectorStore.Ops.PutVectors, InjectedFailure(StoreError.throttled()))
    assertEquals(
      s.putVectors(spec.name, Vector(v("a"))).left.map(_.errorClass),
      Left(ErrorClass.Throttling)
    )
    assertEquals(s.contents(spec.name), Vector.empty)
    s.injector.inject(
      FakeVectorStore.Ops.PutVectors,
      InjectedFailure(StoreError.serverError(), applied = true)
    )
    assert(s.putVectors(spec.name, Vector(v("a"))).isLeft)
    assertEquals(s.contents(spec.name).map(_.key), Vector("a"))
  }

  test("injected failures on createIndex, describeIndex, getVectors and query") {
    val s = store()
    Vector(
      FakeVectorStore.Ops.CreateIndex,
      FakeVectorStore.Ops.DescribeIndex,
      FakeVectorStore.Ops.GetVectors,
      FakeVectorStore.Ops.Query
    )
      .foreach(op => s.injector.inject(op, InjectedFailure(StoreError.throttled())))
    assertEquals(code(s.createIndex(spec.copy(name = "other-v1"))), Left("THROTTLED"))
    assertEquals(code(s.describeIndex(spec.name)), Left("THROTTLED"))
    assertEquals(code(s.getVectors(spec.name, Vector("a"))), Left("THROTTLED"))
    assertEquals(
      code(s.query(spec.name, Vector(0f, 1f), 1, None, returnMetadata = false)),
      Left("THROTTLED")
    )
  }

  test("cosine distance of a zero vector is 1.0") {
    val s = new FakeVectorStore
    s.createIndex(spec.copy(name = "cos-v1", metric = DistanceMetric.Cosine))
    s.putVectors("cos-v1", Vector(v("z", data = Vector(0f, 0f))))
    assertEquals(
      s.query("cos-v1", Vector(1f, 0f), 1, None, returnMetadata = false).map(_.map(_.distance)),
      Right(Vector(1.0))
    )
  }

  test("FailureInjector counts calls and pending entries") {
    val i = new FailureInjector
    i.inject(
      "op",
      InjectedFailure(StoreError.throttled()),
      InjectedFailure(StoreError.serverError())
    )
    assertEquals(i.pending("op"), 2)
    assertEquals(i.next("op").map(_.error.code), Some("THROTTLED"))
    assertEquals(i.next("op").map(_.error.code), Some("INTERNAL_ERROR"))
    assertEquals(i.next("op"), None)
    assertEquals((i.calls("op"), i.pending("op"), i.calls("other")), (3, 0, 0))
  }
}
