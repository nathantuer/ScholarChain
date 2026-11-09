package scholarchain.core

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, RecordKeys}
import scholarchain.core.model.*
import scholarchain.core.normalize.BlockingKeys
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given

/**
 * P4-3: unsupported identifiers are preserved as opaque, labelled values and reported, never
 * silently dropped, never stable-ID inputs or match keys (CONTRACTS.md section 5.6; proposed,
 * awaiting human sign-off). Values are synthetic, in the shapes of
 * `datasets/schemas/phase4-fixtures.md`.
 */
class UnsupportedIdentifierSuite extends munit.FunSuite {

  private val P = Phase4Samples
  private val U = P.unsupportedIdentifier
  private val neg = Contracts.Dir + "negative/"

  private def errs(u: UnsupportedIdentifier): Vector[String] =
    Validation.errors(u).map(_.toString)
  private def assertError(u: UnsupportedIdentifier, path: String, text: String)(using
      munit.Location
  ): Unit = {
    val es = Validation.errors(u)
    assert(es.exists(e => e.path == path && e.message.contains(text)), es.mkString("\n"))
  }

  private val openAlexProvenance: Provenance = P.crossrefProvenance.copy(
    sourceType = SourceType.OpenAlex,
    snapshot = Samples.OpenAlexSnapshot,
    sourceRecordIds = Vector(P.OpenAlexWork)
  )

  private def openAlex(path: String, label: String, value: String): UnsupportedIdentifier =
    U.copy(
      source = SourceType.OpenAlex,
      sourceRecordId = P.OpenAlexWork,
      fieldPath = path,
      rawNamespace = label,
      rawValue = value,
      provenance = openAlexProvenance
    )

  test("the frozen Semantic Scholar-style example validates and keeps its raw value") {
    assertEquals(errs(U), Vector.empty)
    assertEquals(U.rawValue, "CorpusId:999999999001")
    assertEquals(U.reason, UnsupportedIdentifierReason.UnsupportedNamespace)
  }

  test("unsupported shapes are preserved opaque: CorpusId, 40-hex, unknown keys, mag, pmid") {
    val cases = Vector(
      openAlex("ids.semantic_scholar_style", "semantic_scholar_style", "CorpusId:999999999002"),
      openAlex("ids.scholarchain_unknown_namespace", "scholarchain_unknown_namespace", "x-1"),
      openAlex("ids.mag", "mag", "2999999901"),
      openAlex("ids.pmid", "pmid", "https://pubmed.ncbi.nlm.nih.gov/99999901"),
      openAlex("ids.pmcid", "pmcid", " PMC9999901 "),
      U.copy(fieldPath = "alternative-id[1]", rawValue = "f" * 40),
      U.copy(fieldPath = "relation.is-supplement-to[0].id", rawNamespace = "uri", rawValue = "x:y")
    )
    cases.foreach { u =>
      assertEquals(errs(u), Vector.empty, u.toString)
      // A canonical JSON line round trips the raw value byte for byte (whitespace included).
      val back = Json.parse[UnsupportedIdentifier](Json.canonicalLine(u))
      assertEquals(back, Right(u))
      assertEquals(back.toOption.get.rawValue, u.rawValue)
    }
  }

  test("a malformed value of a supported namespace is reported as INVALID_FOR_NAMESPACE") {
    val bad = U.copy(
      fieldPath = "relation.has-preprint[0].id",
      rawNamespace = "doi",
      rawValue = "10.55/too-short-registrant",
      reason = UnsupportedIdentifierReason.InvalidForNamespace,
      coreNamespace = Some("doi")
    )
    assertEquals(errs(bad), Vector.empty)
    // A value that does normalize is supported: it must be an ExternalId, not a report.
    assertError(bad.copy(rawValue = "https://doi.org/10.5555/ABC"), "$.rawValue", "supported")
    assertError(bad.copy(coreNamespace = None), "$.coreNamespace", "must name a core namespace")
    assertError(bad.copy(coreNamespace = Some("mag")), "$.coreNamespace", "unknown core namespace")
  }

  test("negative fixture: a supported namespace label reported as unsupported is rejected") {
    val json = Contracts.resource(neg + "unsupported-identifier-supported-namespace.json")
    val parsed = Json.parse[UnsupportedIdentifier](json).toOption.get
    assertEquals(parsed.rawNamespace, "DOI")
    assertEquals(
      Validation.errors(parsed).map(_.path),
      Vector("$.rawNamespace"),
      Validation.errors(parsed).mkString("\n")
    )
    Vector("doi", " Orcid ", "ARXIV", "dblp-pid", "openalex", "dblp").foreach { l =>
      assertError(U.copy(rawNamespace = l), "$.rawNamespace", "is the core namespace")
    }
  }

  test("field rules: source, record ID, field path, label, value, coreNamespace") {
    assertError(U.copy(source = SourceType.ScholarChain), "$.source", "not SCHOLARCHAIN")
    assertError(U.copy(sourceRecordId = "10.5555/ABC"), "$.sourceRecordId", "normalized form")
    assertError(
      U.copy(source = SourceType.SemanticScholar),
      "$.sourceRecordId",
      ""
    )
    assertError(U.copy(fieldPath = ""), "$.fieldPath", "must not be empty")
    assertError(U.copy(fieldPath = "ids. mag"), "$.fieldPath", "whitespace")
    assertError(U.copy(fieldPath = "ids.mag\u0000"), "$.fieldPath", "control")
    assertError(U.copy(fieldPath = "/ids/mag"), "$.fieldPath", "must not start with '/'")
    assertError(U.copy(rawNamespace = " "), "$.rawNamespace", "must not be blank")
    assertError(U.copy(rawValue = ""), "$.rawValue", "must not be blank")
    assertError(U.copy(coreNamespace = Some("doi")), "$.coreNamespace", "must be null")
  }

  test("provenance is the source's own and cites the carrying record") {
    assertError(
      U.copy(provenance = Phase4Samples.hadoopProvenance(Vector(P.sourceWorkId), P.dblpUpstream)),
      "$.provenance.sourceType",
      "must be CROSSREF"
    )
    assertError(
      U.copy(provenance = U.provenance.copy(sourceRecordIds = Vector("10.5555/other"))),
      "$.provenance.sourceRecordIds",
      "carrying record"
    )
  }

  test("reason wire values; unknown values are rejected on read") {
    assertEquals(
      UnsupportedIdentifierReason.values.map(_.wire).toVector,
      Vector("UNSUPPORTED_NAMESPACE", "INVALID_FOR_NAMESPACE")
    )
    val json = Json.compact(U).replace("UNSUPPORTED_NAMESPACE", "SEMANTIC_SCHOLAR_ID")
    val r = Json.parse[UnsupportedIdentifier](json)
    assert(r.left.exists(_.contains("unknown UnsupportedIdentifierReason value")), r)
  }

  test("never a stable ID, a block key or a match key; the file key excludes the raw value") {
    // The record has no ID field, and nothing in it is a ScholarChain stable ID.
    val fields = U.productElementNames.toVector
    assertEquals(fields.filter(_.endsWith("Id")), Vector("sourceRecordId"))
    assertEquals(StableIds.kindOf(U.rawValue), None)
    assert(!IdKind.values.exists(_.toString.toLowerCase.contains("unsupported")))
    assert(!IdKind.values.exists(_.code.toLowerCase.contains("semantic")))
    // The raw value is not a block key.
    assert(BlockingKeys.syntaxError(U.rawValue).isDefined)
    // File key: record ID and field path, unique per located value, without the raw value.
    assertEquals(RecordKeys.unsupportedIdentifier(U), "10.5555/12345678 alternative-id[0]")
    assert(!RecordKeys.unsupportedIdentifier(U).contains(U.rawValue))
    assertNotEquals(
      RecordKeys.unsupportedIdentifier(U),
      RecordKeys.unsupportedIdentifier(U.copy(fieldPath = "alternative-id[1]"))
    )
  }

  test("layout: a source-normalized directory per source snapshot") {
    assertEquals(
      CuratedLayout.sourceNormalized(
        "file:///tmp/sc-out",
        CuratedLayout.RecordTypes.UnsupportedIdentifiers,
        SourceType.Crossref,
        P.CrossrefSnapshot,
        Samples.BatchRunId
      ),
      Right(
        "file:///tmp/sc-out/curated/unsupported-identifiers/source=crossref/" +
          s"snapshot=${P.CrossrefSnapshot}/run=${Samples.BatchRunSnapshot}/"
      )
    )
    assert(CuratedLayout.RecordTypes.All.contains("unsupported-identifiers"))
  }
}
