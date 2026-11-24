package scholarchain.storage.vectors

import munit.FunSuite
import scholarchain.core.model.SummarySubjectType
import scholarchain.storage.fixtures.LoaderFixtures.*
import scholarchain.storage.fixtures.StorageFixtures.{GraphRunId, LoadRunA, researcherA, workId}
import scholarchain.storage.testkit.FakeVectorStore

/** Shared builders of the vector suites. */
object VectorTestData {
  val Doc = "s3://example-store-bucket/scholarchain/semantic-context/doc.json"
  val ctx: VectorContext = VectorContext(Doc, "fixture-embedding-v0", ingestRunId = Some(LoadRunA))
  val researcher: IndexSchema = schema(IndexSchemas.ResearcherProfile)
  val paper: IndexSchema = schema(IndexSchemas.PaperAbstract)

  def md(
      s: scholarchain.core.model.SemanticSummary = researcherSummary
  ): Map[String, MetadataValue] =
    VectorMetadataBuilder
      .build(schema(IndexSchemas.forSubject(schemas, s.subjectType).get.name), s, ctx)
      .fold(r => throw new AssertionError(r.toString), identity)

  def rec(
      m: Map[String, MetadataValue] = md(),
      data: Vector[Float] = Vector(1f, 0f, 0f, 0f),
      key: String = researcherSummary.summaryId
  ): VectorRecord = VectorRecord(key, data, m)
}

class IndexSchemasSuite extends FunSuite {

  test("the five indexes: names, cosine, float32, 7 non-filterable keys (8 for paper), S8-1") {
    val all = IndexSchemas.all(1024).toOption.get
    assertEquals(
      all.map(_.name),
      Vector(
        "researcher-profile-v1",
        "collaboration-community-v1",
        "paper-abstract-v1",
        "collaboration-path-v1",
        "topic-institution-summary-v1"
      )
    )
    assert(all.forall(s => IndexSpec.errors(s.spec).isEmpty))
    assert(all.forall(s => s.spec.metric == DistanceMetric.Cosine && s.spec.dataType == "float32"))
    // Migrated deliberately in S8-1 (section 16.6): 6,6,7,6,6 -> 7,7,8,7,7; embeddingModel is
    // filterable now, chunkCount and ingestRunId are new non-filterable keys.
    assertEquals(all.map(_.spec.nonFilterableKeys.size), Vector(7, 7, 8, 7, 7))
    assertEquals(
      all.head.spec.nonFilterableKeys,
      Vector(
        "chunkCount",
        "evidenceCount",
        "evidenceRef",
        "ingestRunId",
        "templateVersion",
        "textHash",
        "textS3Uri"
      )
    )
    assert(all.forall(_.filterableKeys.contains("embeddingModel")))
    val ti = all.last
    assertEquals(
      ti.subjectDocumentTypes,
      Vector(
        SummarySubjectType.Topic -> "topic-summary",
        SummarySubjectType.Institution -> "institution-summary"
      )
    )
    assertEquals(ti.subject, SummarySubjectType.Topic) // T7 compatibility (M7)
    assertEquals(
      SummarySubjectType.values.toVector.map(st => IndexSchemas.forSubject(all, st).map(_.name)),
      Vector(
        Some("researcher-profile-v1"),
        Some("collaboration-community-v1"),
        Some("collaboration-path-v1"),
        Some("paper-abstract-v1"),
        Some("topic-institution-summary-v1"),
        Some("topic-institution-summary-v1")
      )
    )
    assertEquals(all.flatMap(_.documentTypes).distinct.size, 6)
    assertEquals(all.map(_.spec.dimension).distinct, Vector(1024))
    assert(
      all.find(_.name == "paper-abstract-v1").get.spec.nonFilterableKeys.contains("venueEdgeId")
    )
  }

  test("the dimension is validated: 1 and 4096 accepted, 0 and 4097 refused") {
    assert(IndexSchemas.all(1).isRight)
    assert(IndexSchemas.all(4096).isRight)
    assertEquals(IndexSchemas.all(0), Left("dimension 0 is outside 1..4096"))
    assertEquals(IndexSchemas.all(4097), Left("dimension 4097 is outside 1..4096"))
  }

  test("differences names every differing field; key order does not matter") {
    val e = schema(IndexSchemas.ResearcherProfile).spec
    assertEquals(
      IndexSchemas.differences(e, e.copy(nonFilterableKeys = e.nonFilterableKeys.reverse)),
      Vector()
    )
    val live = e.copy(
      dimension = 8,
      metric = DistanceMetric.Euclidean,
      dataType = "float16",
      nonFilterableKeys = Vector("textHash")
    )
    assertEquals(
      IndexSchemas.differences(e, live).map(_.takeWhile(_ != ':')),
      Vector("dimension", "metric", "dataType", "nonFilterableKeys")
    )
  }
}

class VectorMetadataCodecSuite extends FunSuite {

  import VectorTestData.*

  test("researcher metadata: literal keys and values; no text, no evidence IDs") {
    val m = md()
    assertEquals(
      m.keySet,
      Set(
        "documentType",
        "subjectId",
        "windowLabel",
        "windowStartYear",
        "windowEndYear",
        "runId",
        "textS3Uri",
        "textHash",
        "evidenceRef",
        "evidenceCount",
        "embeddingModel",
        "templateVersion",
        "sourceDatasets",
        "ingestRunId",
        "researcherId",
        "communityId",
        "topicIds"
      )
    )
    assertEquals(m("ingestRunId"), MetadataValue.Str(LoadRunA))
    assertEquals(
      m("sourceDatasets"),
      MetadataValue.StrList(Vector(researcherSummary.provenance.sourceType.manifestKey))
    )
    assertEquals(m("documentType"), MetadataValue.Str("researcher-profile"))
    assertEquals(m("researcherId"), MetadataValue.Str(researcherA))
    assertEquals(m("communityId"), MetadataValue.Str(researcherA))
    assertEquals(m("topicIds"), MetadataValue.StrList(Vector(topicId)))
    assertEquals(m("windowStartYear"), MetadataValue.Num(1985))
    assertEquals(m("windowEndYear"), MetadataValue.Num(2026))
    assertEquals(m("runId"), MetadataValue.Str(GraphRunId))
    assertEquals(m("textS3Uri"), MetadataValue.Str(Doc))
    assertEquals(m("evidenceRef"), MetadataValue.Str(Doc))
    assertEquals(m("evidenceCount"), MetadataValue.Num(3))
    assertEquals(
      m("textHash"),
      MetadataValue.Str(
        "sha256:" + scholarchain.core.ids.IdEncoding.textHash(researcherSummary.text)
      )
    )
    assert(!m.values.exists(_ == MetadataValue.Str(researcherSummary.text)))
    assertEquals(
      VectorValidator().validate(researcher, rec(m), Some(researcherSummary.text)),
      Right(())
    )
  }

  test(
    "work metadata: workId, year from metricsUsed, venue from the PUBLISHED_IN link, omitted without"
  ) {
    val withVenue = VectorMetadataBuilder
      .build(
        paper,
        workSummary,
        ctx.copy(venue = Some(VenueLink("vn1:example", "ge1:" + "e" * 64)))
      )
      .toOption
      .get
    assertEquals(withVenue("workId"), MetadataValue.Str(workId))
    assertEquals(withVenue("year"), MetadataValue.Num(2020))
    assertEquals(withVenue("venueId"), MetadataValue.Str("vn1:example"))
    assertEquals(withVenue("venueEdgeId"), MetadataValue.Str("ge1:" + "e" * 64))
    val without = VectorMetadataBuilder.build(paper, workSummary, ctx).toOption.get
    assert(!without.contains("venueId") && !without.contains("venueEdgeId"))
  }

  test(
    "topic metadata carries topicIds = [subject]; a summary in the wrong index is MALFORMED_METADATA"
  ) {
    val t =
      VectorMetadataBuilder.build(schema(IndexSchemas.TopicInstitutionSummary), topicSummary, ctx)
    assertEquals(t.map(_("topicIds")), Right(MetadataValue.StrList(Vector(topicId))))
    assertEquals(
      VectorMetadataBuilder.build(paper, researcherSummary, ctx).left.map(_.reason),
      Left("MALFORMED_METADATA")
    )
  }

  test("a non-numeric metricsUsed year is MALFORMED_METADATA") {
    val bad = workSummary.copy(metricsUsed = Map("year" -> "twenty"))
    assertEquals(
      VectorMetadataBuilder.build(paper, bad, ctx).left.map(_.reason),
      Left("MALFORMED_METADATA")
    )
  }
}

class VectorValidationSuite extends FunSuite {

  import VectorTestData.*

  private val v = VectorValidator()
  private def reason(r: VectorRecord, text: Option[String] = None, vv: VectorValidator = v) =
    vv.validate(researcher, r, text).left.map(_.reason)

  test("INVALID_VECTOR_KEY: not an ss1: ID, and a key over the configured maximum") {
    assertEquals(reason(rec(key = "x1:abc")), Left("INVALID_VECTOR_KEY"))
    assertEquals(reason(rec(), vv = VectorValidator(maxKeyLength = 67)), Left("INVALID_VECTOR_KEY"))
    assertEquals(reason(rec(), vv = VectorValidator(maxKeyLength = 68)), Right(()))
  }

  test("DIMENSION_MISMATCH and NON_FINITE_VALUE") {
    assertEquals(reason(rec(data = Vector(1f, 0f))), Left("DIMENSION_MISMATCH"))
    assertEquals(reason(rec(data = Vector(1f, Float.NaN, 0f, 0f))), Left("NON_FINITE_VALUE"))
    assertEquals(
      reason(rec(data = Vector(1f, Float.PositiveInfinity, 0f, 0f))),
      Left("NON_FINITE_VALUE")
    )
  }

  test("MISSING_REQUIRED_METADATA for each required key") {
    IndexSchemas.RequiredKeys.foreach(k =>
      assertEquals(reason(rec(md() - k)), Left("MISSING_REQUIRED_METADATA"), k)
    )
  }

  test("TOO_MANY_METADATA_KEYS (51 keys) and METADATA_KEY_TOO_LONG (64 characters)") {
    val many = md() ++ (1 to 34).map(i => f"k$i%02d" -> MetadataValue.Str("x"))
    assertEquals(many.size, 51)
    assertEquals(reason(rec(many)), Left("TOO_MANY_METADATA_KEYS"))
    assertEquals(
      reason(rec(md() + ("k" * 64 -> MetadataValue.Str("x")))),
      Left("METADATA_KEY_TOO_LONG")
    )
  }

  test(
    "MALFORMED_METADATA: undeclared key, wrong type, wrong documentType, bad textHash, bad window"
  ) {
    val cases = Vector(
      md() + ("venueId" -> MetadataValue.Str("vn1:x")),
      md() + ("windowStartYear" -> MetadataValue.Str("1985")),
      md() + ("topicIds" -> MetadataValue.StrList(Vector.fill(6)(topicId))),
      md() + ("documentType" -> MetadataValue.Str("paper-abstract")),
      md() + ("textHash" -> MetadataValue.Str("0" * 64)),
      md() + ("runId" -> MetadataValue.Str("run-1")),
      md() + ("windowEndYear" -> MetadataValue.Num(2025))
    )
    cases.foreach(m => assertEquals(reason(rec(m)), Left("MALFORMED_METADATA")))
  }

  test("METADATA_VALUE_TOO_LONG: 512 characters pass, 513 fail (also inside a list)") {
    assertEquals(reason(rec(md() + ("communityId" -> MetadataValue.Str("c" * 512)))), Right(()))
    assertEquals(
      reason(rec(md() + ("communityId" -> MetadataValue.Str("c" * 513)))),
      Left("METADATA_VALUE_TOO_LONG")
    )
    assertEquals(
      reason(rec(md() + ("topicIds" -> MetadataValue.StrList(Vector("t" * 513))))),
      Left("METADATA_VALUE_TOO_LONG")
    )
  }

  test("FILTERABLE_METADATA_TOO_LARGE: at the budget passes, one byte over fails") {
    val m = md()
    val fb = VectorValidator.filterableBytes(researcher, m)
    assertEquals(reason(rec(m), vv = VectorValidator(filterableBudget = fb)), Right(()))
    assertEquals(
      reason(rec(m), vv = VectorValidator(filterableBudget = fb - 1)),
      Left("FILTERABLE_METADATA_TOO_LARGE")
    )
  }

  test("METADATA_TOO_LARGE: at the budget passes, one byte over fails") {
    val m = md()
    val tb = VectorValidator.totalBytes(m)
    assertEquals(reason(rec(m), vv = VectorValidator(totalBudget = tb)), Right(()))
    assertEquals(
      reason(rec(m), vv = VectorValidator(totalBudget = tb - 1)),
      Left("METADATA_TOO_LARGE")
    )
  }

  test(
    "the default CLASSIC budget: a researcher vector with 5 topics and 3 institutions fits 2,048 bytes"
  ) {
    val m = md() ++ Map(
      "topicIds" -> MetadataValue.StrList(Vector.tabulate(5)(i => s"tp1:openalex:T$i" + "0" * 50)),
      "institutionIds" -> MetadataValue.StrList(
        Vector.tabulate(3)(i => s"in1:openalex:I$i" + "0" * 50)
      )
    )
    assert(VectorValidator.filterableBytes(researcher, m) < 2048)
    assertEquals(reason(rec(m)), Right(()))
  }

  test("S8-1 worst case (section 16.6): the CLASSIC filterable measure is exactly 1,412 bytes") {
    val m = Map(
      "communityId" -> MetadataValue.Str("c" * 68),
      "documentType" -> MetadataValue.Str("researcher-profile"),
      "embeddingModel" -> MetadataValue.Str("m" * 96),
      "institutionIds" -> MetadataValue.StrList(Vector.fill(3)("i" * 69)),
      "ordinal" -> MetadataValue.Num(999),
      "parentSummaryId" -> MetadataValue.Str("p" * 68),
      "researcherId" -> MetadataValue.Str("r" * 68),
      "runId" -> MetadataValue.Str("u" * 41),
      "sourceDatasets" -> MetadataValue.StrList(Vector.fill(8)("semantic_scholar")),
      "subjectId" -> MetadataValue.Str("s" * 68),
      "topicIds" -> MetadataValue.StrList(Vector.fill(5)("t" * 69)),
      "windowEndYear" -> MetadataValue.Num(2026),
      "windowLabel" -> MetadataValue.Str("w1985-2026"),
      "windowStartYear" -> MetadataValue.Num(1985),
      // Non-filterable keys do not count.
      "textS3Uri" -> MetadataValue.Str("x" * 400),
      "chunkCount" -> MetadataValue.Num(12)
    )
    assertEquals(VectorValidator.filterableBytes(researcher, m), 1412)
    assert(1412 <= VectorValidator().filterableBudget)
  }

  test(
    "S8-1: a ch1: chunk key needs parentSummaryId and ordinal; an ss1: key must not carry them"
  ) {
    val chunkKey = scholarchain.core.ids.StableIds
      .textUnit(
        researcherSummary.summaryId,
        "p6-summary-v1",
        scholarchain.core.model.DocumentType.ResearcherProfile,
        Some(0),
        "a" * 64
      )
      .toOption
      .get
    val chunkMd = md() ++ Map(
      "parentSummaryId" -> MetadataValue.Str(researcherSummary.summaryId),
      "ordinal" -> MetadataValue.Num(0),
      "chunkCount" -> MetadataValue.Num(2)
    )
    assertEquals(reason(rec(chunkMd, key = chunkKey)), Right(()))
    assertEquals(reason(rec(md(), key = chunkKey)), Left("MISSING_REQUIRED_METADATA"))
    assertEquals(reason(rec(chunkMd)), Left("MALFORMED_METADATA"))
    assertEquals(
      reason(rec(chunkMd + ("ordinal" -> MetadataValue.Num(1.5)), key = chunkKey)),
      Left("MALFORMED_METADATA")
    )
    assertEquals(
      reason(rec(chunkMd + ("parentSummaryId" -> MetadataValue.Str("x")), key = chunkKey)),
      Left("MALFORMED_METADATA")
    )
  }

  test("S8-1: sourceDatasets 1..8 sorted distinct manifest keys; ingestRunId a run ID") {
    def sd(xs: String*) = md() + ("sourceDatasets" -> MetadataValue.StrList(xs.toVector))
    assertEquals(reason(rec(sd("dblp", "openalex"))), Right(()))
    Vector(sd(), sd("openalex", "dblp"), sd("dblp", "dblp"), sd("DBLP"), sd("wikipedia")).foreach {
      m => assertEquals(reason(rec(m)), Left("MALFORMED_METADATA"), m("sourceDatasets").toString)
    }
    assertEquals(
      reason(rec(md() + ("ingestRunId" -> MetadataValue.Str("run-x")))),
      Left("MALFORMED_METADATA")
    )
  }

  test("S8-1: institution summaries go to topic-institution-summary-v1 with institutionIds") {
    val inst = topicSummary.copy(subjectType = SummarySubjectType.Institution)
    val ti = schema(IndexSchemas.TopicInstitutionSummary)
    val m = VectorMetadataBuilder.build(ti, inst, ctx).toOption.get
    assertEquals(m("documentType"), MetadataValue.Str("institution-summary"))
    assertEquals(m("institutionIds"), MetadataValue.StrList(Vector(inst.subjectId)))
    assert(!m.contains("topicIds"))
    val t = VectorMetadataBuilder.build(ti, topicSummary, ctx).toOption.get
    assertEquals(t("documentType"), MetadataValue.Str("topic-summary"))
    assertEquals(
      VectorValidator().validate(ti, rec(t, key = topicSummary.summaryId), None),
      Right(())
    )
    assertEquals(
      VectorValidator()
        .validate(ti, rec(t + ("documentType" -> MetadataValue.Str("paper-abstract"))), None)
        .left
        .map(_.reason),
      Left("MALFORMED_METADATA")
    )
  }

  test("TEXT_HASH_MISMATCH when the document text differs from the hashed text") {
    assertEquals(reason(rec(), Some(researcherSummary.text)), Right(()))
    assertEquals(reason(rec(), Some(researcherSummary.text + ".")), Left("TEXT_HASH_MISMATCH"))
  }
}

class VectorDuplicateKeySuite extends FunSuite {

  import VectorTestData.*

  private val a = rec()
  private val b = rec(key = researcherSummaryB.summaryId, data = Vector(0f, 1f, 0f, 0f))

  test("same key, same content: written once, the repeat counted as skipped") {
    val r = VectorDuplicates.detect(Vector(a, b, a))(_.key, identity)
    assertEquals(r.kept, Vector(a, b))
    assertEquals(r.skipped, Vector(a))
    assertEquals(r.conflicting, Vector())
  }

  test("same key, different content: every record with the key is a conflict, none kept") {
    val a2 = a.copy(data = Vector(0.5f, 0.5f, 0f, 0f))
    val r = VectorDuplicates.detect(Vector(a, b, a2))(_.key, identity)
    assertEquals(r.kept, Vector(b))
    assertEquals(r.conflicting, Vector(a, a2))
  }

  test("across batches: after detection no batch holds a key twice") {
    val kept = VectorDuplicates.detect(Vector(a, b, a, b, a))(_.key, identity).kept
    val bs = VectorBatcher.batches(kept, 1).toOption.get
    assertEquals(bs.map(_.map(_.key)), Vector(Vector(a.key), Vector(b.key)).sortBy(_.head))
    assert(bs.forall(x => x.map(_.key).distinct.size == x.size))
  }
}

class VectorBatcherSuite extends FunSuite {

  import VectorTestData.*

  private def keyed(n: Int) =
    Vector.tabulate(n)(i => rec(key = f"ss1:$i%064x"))

  test("at most the batch size, in byte-wise key order") {
    val bs = VectorBatcher.batches(keyed(5).reverse, 2).toOption.get
    assertEquals(bs.map(_.size), Vector(2, 2, 1))
    assertEquals(bs.flatten.map(_.key), keyed(5).map(_.key))
  }

  test("500 per call at most; 0 and 501 are refused") {
    assertEquals(VectorBatcher.batches(keyed(501), 500).toOption.get.map(_.size), Vector(500, 1))
    assert(VectorBatcher.batches(keyed(1), 0).isLeft)
    assert(VectorBatcher.batches(keyed(1), 501).isLeft)
  }

  test("a batch is cut before its payload passes the bound") {
    val one = VectorBatcher.payloadBytes(keyed(1).head)
    val bs = VectorBatcher.batches(keyed(4), 500, one * 2).toOption.get
    assertEquals(bs.map(_.size), Vector(2, 2))
    assert(VectorBatcher.batches(keyed(1), 1, VectorBatcher.MaxPayloadBytes + 1).isLeft)
  }
}

class VectorQuerySuite extends FunSuite {

  import VectorTestData.*

  private val q = new VectorQuery(researcher)
  private val vec = Vector(1f, 0f, 0f, 0f)
  private def code(topK: Int, f: Option[VectorFilter], v: Vector[Float] = vec) =
    q.check(v, topK, f).left.map(_.code)

  test("topK 1 and 100 pass; 0 and 101 are INVALID_TOP_K") {
    assertEquals(code(1, None), Right(()))
    assertEquals(code(100, None), Right(()))
    assertEquals(code(0, None), Left("INVALID_TOP_K"))
    assertEquals(code(101, None), Left("INVALID_TOP_K"))
  }

  test("the query vector's dimension and values are checked") {
    assertEquals(code(5, None, Vector(1f)), Left("DIMENSION_MISMATCH"))
    assertEquals(code(5, None, Vector(Float.NaN, 0f, 0f, 0f)), Left("NON_FINITE_VALUE"))
  }

  test("filters name only declared filterable keys of the index, with the declared types") {
    assertEquals(code(5, Some(Filter.eq("researcherId", researcherA))), Right(()))
    assertEquals(code(5, Some(Filter.eq("topicIds", topicId))), Right(()))
    assertEquals(code(5, Some(Filter.range("windowStartYear", Some(1985), None))), Right(()))
    assertEquals(code(5, Some(Filter.eq("textHash", "x"))), Left("FILTER_KEY_NOT_FILTERABLE"))
    assertEquals(code(5, Some(Filter.eq("venueId", "x"))), Left("FILTER_KEY_NOT_FILTERABLE"))
    assertEquals(code(5, Some(Filter.eqNum("researcherId", 1))), Left("FILTER_TYPE_MISMATCH"))
    assertEquals(
      code(5, Some(Filter.range("windowLabel", Some(1), None))),
      Left("FILTER_TYPE_MISMATCH")
    )
    assertEquals(code(5, Some(Filter.range("windowStartYear", None, None))), Left("FILTER_INVALID"))
    assertEquals(code(5, Some(Filter.and())), Left("FILTER_INVALID"))
    assertEquals(code(5, Some(Filter.in("windowLabel", Vector()))), Left("FILTER_INVALID"))
  }

  test("filter JSON uses CLASSIC operators (literal)") {
    val f = Filter.and(
      Filter.eq("windowLabel", "w1985-2026"),
      Filter.range("windowStartYear", Some(1985), Some(2000))
    )
    assertEquals(
      ujson.write(Filter.toJson(f)),
      """{"$and":[{"windowLabel":{"$eq":"w1985-2026"}},{"windowStartYear":{"$gte":1985,"$lte":2000}}]}"""
    )
  }

  test("run validates before calling the store, then returns the store's ranking") {
    val s = new FakeVectorStore
    s.createIndex(researcher.spec)
    s.putVectors(
      researcher.name,
      Vector(rec(), rec(key = researcherSummaryB.summaryId, data = Vector(0f, 1f, 0f, 0f)))
    )
    assertEquals(q.run(s, vec, 0, None, false).left.map(_.code), Left("INVALID_TOP_K"))
    assertEquals(s.injector.calls(FakeVectorStore.Ops.Query), 0)
    assertEquals(
      q.run(s, vec, 2, Some(Filter.eq("documentType", "researcher-profile")), false)
        .map(_.map(_.key)),
      Right(Vector(researcherSummary.summaryId, researcherSummaryB.summaryId))
    )
    assertEquals(SummarySubjectType.Researcher, researcher.subject)
  }
}
