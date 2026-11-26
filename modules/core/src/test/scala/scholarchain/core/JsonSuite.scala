package scholarchain.core

import scholarchain.core.json.Json
import scholarchain.core.model.*

/** Wire conventions frozen in CONTRACTS.md section 6 (uPickle 4.4.3 behaviour). */
class JsonSuite extends munit.FunSuite {

  private val p = Samples.dblpProvenance

  test("None is written as null and Some as the bare value") {
    val js = ujson.read(Json.compact(p))
    assertEquals(js("policyVersion"), ujson.Null)
    val withPolicy = ujson.read(Json.compact(p.copy(policyVersion = Some("x"))))
    assertEquals(withPolicy("policyVersion"), ujson.Str("x"))
  }

  test("an Option field is a required key: a missing key is a read error, null reads as None") {
    val js = ujson.read(Json.compact(p)).obj
    js.remove("policyVersion")
    val missing = Json.parse[Provenance](ujson.write(js))
    assert(missing.left.exists(_.contains("policyVersion")), missing)
    js("policyVersion") = ujson.Null
    assertEquals(Json.parse[Provenance](ujson.write(js)), Right(p))
  }

  test("every field is always written; there are no omitted defaults") {
    val keys = ujson.read(Json.compact(Samples.coauthorEdge)).obj.keySet
    assertEquals(keys.size, Samples.coauthorEdge.productArity)
  }

  test("field names are camelCase and compact rendering keeps declaration order") {
    val keys = ujson.read(Json.compact(p)).obj.keys.toVector
    assertEquals(
      keys,
      Vector(
        "sourceType",
        "snapshot",
        "sourceRecordIds",
        "runId",
        "schemaVersion",
        "upstreamSnapshots",
        "policyVersion"
      )
    )
  }

  test("enums are written as their fixed wire strings") {
    assertEquals(Json.compact(SourceType.SemanticScholar), "\"SEMANTIC_SCHOLAR\"")
    assertEquals(Json.compact(MatchOutcome.Unresolved), "\"UNRESOLVED\"")
    assertEquals(Json.compact(GraphEdgeType.CoauthoredWith), "\"COAUTHORED_WITH\"")
    assertEquals(Json.compact(GraphNodeType.DatasetSnapshot), "\"DatasetSnapshot\"")
    assertEquals(Json.parse[SourceType]("\"OPENALEX\""), Right(SourceType.OpenAlex))
    assert(Json.parse[SourceType]("\"OpenAlex\"").isLeft, "wire values are case-sensitive")
    assert(Json.parse[SourceType]("\"openalex\"").isLeft, "manifest keys are not wire values")
  }

  test("every enum value round-trips and wire values are unique per enum") {
    def check[E](values: Seq[E], wire: E => String)(using upickle.default.ReadWriter[E]): Unit = {
      assertEquals(values.map(wire).distinct.size, values.size)
      values.foreach(v => assertEquals(Json.parse[E](Json.compact(v)), Right(v)))
    }
    check(SourceType.values.toSeq, _.wire)
    check(MatchOutcome.values.toSeq, _.wire)
    check(EvidenceType.values.toSeq, _.wire)
    check(CollaborationMetric.values.toSeq, _.wire)
    check(QueryOperation.values.toSeq, _.wire)
    check(VerificationStatus.values.toSeq, _.wire)
    check(GraphNodeType.values.toSeq, _.wire)
    check(GraphEdgeType.values.toSeq, _.wire)
    check(DocumentType.values.toSeq, _.wire)
    check(VenueType.values.toSeq, _.wire)
    // Phase 9 (D9-1).
    check(EvidenceClass.values.toSeq, _.wire)
    check(ClaimPredicate.values.toSeq, _.wire)
    check(MetricScope.values.toSeq, _.wire)
    check(FilterKind.values.toSeq, _.wire)
    check(ResolutionStatus.values.toSeq, _.wire)
    check(AnswerReasonCode.values.toSeq, _.wire)
  }

  test("shared contract S1: source manifest keys and wire values") {
    val expected = Vector(
      "dblp" -> "DBLP",
      "openalex" -> "OPENALEX",
      "orcid" -> "ORCID",
      "crossref" -> "CROSSREF",
      "semantic_scholar" -> "SEMANTIC_SCHOLAR",
      "arxiv" -> "ARXIV",
      "opencitations" -> "OPENCITATIONS"
    )
    expected.foreach { (key, wire) =>
      assertEquals(SourceType.fromManifestKey(key).map(_.wire), Some(wire))
    }
    // The only core-defined value outside the S1 table is SCHOLARCHAIN.
    assertEquals(
      SourceType.values.toVector.map(_.wire).filterNot(expected.map(_._2).contains),
      Vector("SCHOLARCHAIN")
    )
  }

  test("README match outcomes are exactly ACCEPTED, REJECTED, UNRESOLVED, CONFLICT") {
    assertEquals(
      MatchOutcome.values.toVector.map(_.wire),
      Vector("ACCEPTED", "REJECTED", "UNRESOLVED", "CONFLICT")
    )
  }

  test("maps are JSON objects with string keys") {
    // Two neutral feature keys (JSON rendering only; not a match policy).
    val d = Samples.matchDecision.copy(features = Map("featureB" -> 1.0, "featureA" -> 0.97))
    val js = ujson.read(Json.compact(d))
    assertEquals(js("features")("featureA").num, 0.97)
    assertEquals(js("features").obj.keySet.toSet, Set("featureA", "featureB"))
  }

  test("numbers: whole doubles render without a fraction; longs above 2^53 render as strings") {
    assertEquals(Json.compact(3.0), "3")
    assertEquals(Json.parse[Double]("3"), Right(3.0))
    assertEquals(Json.compact(9007199254740993L), "\"9007199254740993\"")
    assertEquals(Json.parse[Long]("\"9007199254740993\""), Right(9007199254740993L))
    assertEquals(Json.compact(2L), "2")
  }

  test("unknown keys are ignored on read, so a newer record reaches the version check") {
    val js = ujson.read(Json.compact(p)).obj
    js("futureField") = ujson.Str("ignored")
    assertEquals(Json.parse[Provenance](ujson.write(js)), Right(p))
  }

  test("L8: adding a field bumps schemaVersion; a v1 reader rejects the newer record explicitly") {
    import scholarchain.core.validation.Validators.given
    // A hypothetical v2 Venue with one added optional field.
    val js = ujson.read(Json.compact(Samples.venue)).obj
    js("schemaVersion") = ujson.Num(2)
    js("provenance").obj("schemaVersion") = ujson.Num(2)
    js("homepageUri") = ujson.Null
    val r = Json.parseValidated[Venue](ujson.write(js))
    assert(
      r.left.exists(_.exists(e => e.path == "$.schemaVersion" && e.message.contains("version 2"))),
      r
    )
    // A v1 record without one of its v1 keys is not v1 data: the read fails and names the key,
    // even for an Option field (no silent default to None).
    val v1 = ujson.read(Json.compact(Samples.institution)).obj
    v1.remove("countryCode")
    val missing = Json.parse[Institution](ujson.write(v1))
    assert(missing.left.exists(_.contains("countryCode")), missing)
  }

  test("canonical rendering sorts keys, indents by two spaces, and ends with a newline") {
    val c = Json.canonical(Samples.dblpProvenance)
    assert(c.startsWith("{\n  \"policyVersion\": null,\n  \"runId\": "), c)
    assert(c.endsWith("}\n"))
    val two = Samples.matchDecision.copy(features = Map("featureA" -> 0.97, "featureB" -> 1.0))
    val reordered = two.copy(features = Map("featureB" -> 1.0, "featureA" -> 0.97))
    assertEquals(Json.canonical(reordered), Json.canonical(two))
  }

  test("malformed JSON gives an error, not an exception") {
    assert(Json.parse[Provenance]("{").isLeft)
    assert(Json.parse[Provenance]("[]").isLeft)
    assert(Json.parse[Provenance]("""{"sourceType": 5}""").isLeft)
  }
}
