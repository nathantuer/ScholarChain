package scholarchain.core

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, RecordKeys}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given

/**
 * P4-l: the source attributes of one work record that no other core record carries (CONTRACTS.md
 * sections 5.7 and 7.1; **approved 2026-11-08 (P4-l)**). Keyed by the approved `sw1:` source work
 * ID; no new stable-ID formula. Values are synthetic.
 */
class SourceWorkAttributesSuite extends munit.FunSuite {

  private val A = Phase4Samples.sourceWorkAttributes
  private val neg = Contracts.Dir + "negative/"

  private def errs(a: SourceWorkAttributes): Vector[String] =
    Validation.errors(a).map(_.toString)
  private def assertError(a: SourceWorkAttributes, path: String, text: String)(using
      munit.Location
  ): Unit = {
    val es = Validation.errors(a)
    assert(es.exists(e => e.path == path && e.message.contains(text)), es.mkString("\n"))
  }

  test("the frozen DBLP example validates and is keyed by the approved sw1: source work ID") {
    assertEquals(errs(A), Vector.empty)
    assertEquals(Right(A.sourceWorkId), StableIds.sourceWork(SourceType.Dblp, Samples.DblpKey))
    // One source work, one key: the same sw1: ID as the mention team of the same record.
    assertEquals(A.sourceWorkId, Phase4Samples.mentionTeam.sourceWorkId)
    // The work ID is the one of the source's WorkRecord; that record is unchanged.
    assertEquals(A.workId, Samples.workRecord.workId)
    assertEquals(A.provenance, Samples.workRecord.provenance)
  }

  test("JSON: round trip through compact, canonical and line renderings; nulls are required") {
    assertEquals(Json.parse[SourceWorkAttributes](Json.compact(A)), Right(A))
    assertEquals(Json.parse[SourceWorkAttributes](Json.canonical(A)), Right(A))
    val line = Json.canonicalLine(A)
    assert(!line.contains("\n"))
    assertEquals(Json.parse[SourceWorkAttributes](line), Right(A))
    val minimal = A.copy(
      links = Vector.empty,
      url = None,
      venueText = None,
      crossrefKey = None,
      publtype = None,
      sourceModified = None
    )
    assertEquals(errs(minimal), Vector.empty)
    assertEquals(Json.parse[SourceWorkAttributes](Json.compact(minimal)), Right(minimal))
    assert(Json.compact(minimal).contains("\"url\":null"), Json.compact(minimal))
    // An Option field is still a required key (CONTRACTS.md section 6).
    val js = ujson.read(Json.compact(minimal))
    js.obj.remove("publtype")
    val r = Json.parse[SourceWorkAttributes](ujson.write(js))
    assert(r.left.exists(_.contains("publtype")), r)
  }

  test("links keep document order and duplicates; they are not deduplicated or sorted") {
    val links = Vector("https://example.org/b", "https://example.org/a", "https://example.org/b")
    val a = A.copy(links = links)
    assertEquals(errs(a), Vector.empty)
    assertEquals(Json.parse[SourceWorkAttributes](Json.canonical(a)).map(_.links), Right(links))
  }

  test("the record carries no abstract or other copyrighted text field") {
    val fields = A.productElementNames.toVector
    assert(!fields.exists(_.toLowerCase(java.util.Locale.ROOT).contains("abstract")), fields)
    assert(!fields.contains("title"), fields)
    assertEquals(
      fields.sorted,
      Vector(
        "crossrefKey",
        "links",
        "provenance",
        "publtype",
        "recordType",
        "schemaVersion",
        "source",
        "sourceModified",
        "sourceRecordId",
        "sourceWorkId",
        "url",
        "venueText",
        "workId"
      )
    )
  }

  test("source and key: dataset source, normalized record ID, recomputed sw1:") {
    assertError(A.copy(source = SourceType.ScholarChain), "$.source", "must be a dataset source")
    assertError(
      A.copy(sourceRecordId = "https://dblp.org/rec/conf/example/CarberryS24"),
      "$.sourceRecordId",
      "DBLP source record ID"
    )
    val other = StableIds.sourceWork(SourceType.Dblp, Samples.DblpKey2).toOption.get
    assertError(A.copy(sourceWorkId = other), "$.sourceWorkId", "does not match its formula")
    assertError(A.copy(sourceWorkId = Samples.workId), "$.sourceWorkId", "does not match")
    assertError(A.copy(workId = A.sourceWorkId), "$.workId", "")
  }

  test("record type: the source's own string, non-empty, without whitespace (not an enum)") {
    Vector("article", "inproceedings", "proceedings", "book", "incollection", "phdthesis")
      .foreach(t => assertEquals(errs(A.copy(recordType = t)), Vector.empty, t))
    assertError(A.copy(recordType = ""), "$.recordType", "must not be empty")
    assertError(A.copy(recordType = " article"), "$.recordType", "whitespace")
    assertError(A.copy(recordType = "in proceedings"), "$.recordType", "whitespace")
  }

  test("links and url: non-empty, no whitespace or control characters anywhere") {
    assertError(A.copy(links = Vector("")), "$.links[0]", "must not be empty")
    Vector(
      " https://example.org/x",
      "https://example.org/a b",
      "https://example.org/x\t",
      "https://example.org/a b",
      "https://example.org/a b",
      "https://example.org/\u0000"
    )
      .foreach(l =>
        assertError(A.copy(links = Vector(A.links.head, l)), "$.links[1]", "whitespace or control")
      )
    assertError(A.copy(url = Some("")), "$.url", "must not be empty")
    assertError(A.copy(url = Some("db/conf/x.html #y")), "$.url", "whitespace")
  }

  test("venue text, crossref key and publtype are kept as given, within token rules") {
    assertEquals(errs(A.copy(venueText = Some("Proc. Example Conf. (EXAMPLE)"))), Vector.empty)
    assertError(A.copy(venueText = Some("  ")), "$.venueText", "must not be blank")
    assertEquals(errs(A.copy(crossrefKey = Some("journals/example/2023"))), Vector.empty)
    // Not a DBLP key: kept as given (a token).
    assertEquals(errs(A.copy(crossrefKey = Some("not a dblp key"))), Vector.empty)
    assertError(A.copy(crossrefKey = Some(" conf/example/2024")), "$.crossrefKey", "whitespace")
    assertError(A.copy(crossrefKey = Some("")), "$.crossrefKey", "must not be empty")
    assertEquals(errs(A.copy(publtype = Some("informal"))), Vector.empty)
    assertError(A.copy(publtype = Some("informal ")), "$.publtype", "whitespace")
  }

  test("sourceModified is an ISO-8601 calendar date YYYY-MM-DD") {
    assertEquals(errs(A.copy(sourceModified = Some("2024-02-29"))), Vector.empty)
    Vector("2026-9-15", "2026-02-30", "2026-09-15T00:00:00Z", "15/09/2026", "", "+12026-09-15")
      .foreach(d => assertError(A.copy(sourceModified = Some(d)), "$.sourceModified", "ISO-8601"))
  }

  test("provenance is the source's own, citing the record") {
    assertError(
      A.copy(provenance =
        Phase4Samples.hadoopProvenance(Vector(A.sourceWorkId), Phase4Samples.dblpUpstream)
      ),
      "$.provenance.sourceType",
      "provenance must be DBLP"
    )
    assertError(
      A.copy(provenance = A.provenance.copy(sourceRecordIds = Vector(Samples.DblpKey2))),
      "$.provenance.sourceRecordIds",
      s"must contain the record '${Samples.DblpKey}'"
    )
  }

  test("source-generic: a Crossref work record validates under the same rules") {
    val c = SourceWorkAttributes(
      sourceWorkId =
        StableIds.sourceWork(SourceType.Crossref, Phase4Samples.CrossrefDoi).toOption.get,
      schemaVersion = 1,
      source = SourceType.Crossref,
      sourceRecordId = Phase4Samples.CrossrefDoi,
      workId = Samples.workId,
      recordType = "journal-article",
      links = Vector("https://example.org/full-text"),
      url = None,
      venueText = Some("Journal of Examples"),
      crossrefKey = None,
      publtype = None,
      sourceModified = None,
      provenance = Phase4Samples.crossrefProvenance
    )
    assertEquals(errs(c), Vector.empty)
  }

  test("negative fixtures: each carries exactly one defect") {
    def read(f: String): SourceWorkAttributes =
      Json.parse[SourceWorkAttributes](Contracts.resource(neg + f)).toOption.get
    val cases = Vector(
      "source-work-attributes-wrong-source-work-id.json" -> "$.sourceWorkId",
      "source-work-attributes-link-with-whitespace.json" -> "$.links[1]",
      "source-work-attributes-empty-record-type.json" -> "$.recordType"
    )
    cases.foreach { (f, path) =>
      assertEquals(Validation.errors(read(f)).map(_.path), Vector(path), f)
      assert(Json.parseValidated[SourceWorkAttributes](Contracts.resource(neg + f)).isLeft, f)
    }
  }

  test("layout and file key: a source-normalized directory, keyed by sw1:") {
    assertEquals(CuratedLayout.RecordTypes.SourceWorkAttributes, "source-work-attributes")
    assert(CuratedLayout.RecordTypes.All.contains("source-work-attributes"))
    assertEquals(
      CuratedLayout.sourceNormalized(
        "file:///tmp/sc-out",
        CuratedLayout.RecordTypes.SourceWorkAttributes,
        SourceType.Dblp,
        Samples.DblpSnapshot,
        Samples.BatchRunId
      ),
      Right(
        "file:///tmp/sc-out/curated/source-work-attributes/source=dblp/" +
          s"snapshot=${Samples.DblpSnapshot}/run=${Samples.BatchRunSnapshot}/"
      )
    )
    assert(
      CuratedLayout
        .sourceNormalized(
          "file:///tmp/sc-out",
          CuratedLayout.RecordTypes.SourceWorkAttributes,
          SourceType.ScholarChain,
          Samples.BatchRunSnapshot,
          Samples.BatchRunId
        )
        .isLeft
    )
    assertEquals(RecordKeys.sourceWorkAttributes(A), A.sourceWorkId)
  }
}
