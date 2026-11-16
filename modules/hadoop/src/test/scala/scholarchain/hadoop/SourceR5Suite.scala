package scholarchain.hadoop

import java.nio.file.Files
import java.util.Locale

import scholarchain.core.model.*
import scholarchain.hadoop.common.{Counters, RejectReasons}
import scholarchain.hadoop.source.{
  CrossrefNormalizer,
  JsonExcerpt,
  NormalizedWork,
  NotPreservedCounters,
  OpenAlexNormalizer,
  SourceDiagnosticCodes,
  SourceReject
}

/**
 * Review R5 corrections to README Phase 4 job 2 (work order C4), as unit tests of the normalizers
 * on the REAL Phase 3 OpenAlex sample and on small crafted records (no Hadoop job):
 *
 *   - R5-MAJOR-1: every identifier-bearing field listed by the review is read (OpenAlex
 *     corresponding IDs, location and source IDs, host organizations, funders, awards, concepts;
 *     Crossref affiliation IDs and editor, chair and translator ORCIDs);
 *   - R5-MINOR-3: `rawNamespace` is the field name when the source gives no label;
 *   - R5-MINOR-1: no abstract text in a diagnostic `rawValue` or a reject reason; a fixed
 *     `MALFORMED_JSON` reason;
 *   - R5-MINOR-2: `cut` without a quote, `strip` case-insensitive;
 *   - NIT-1 (JSON-array `rawValue`), NIT-2 (counter names) and the job 2 counter bound.
 */
class SourceR5Suite extends munit.FunSuite {

  private val runId = TestSupport.runId(2501L)
  private val snap = TestSupport.SyntheticSnapshot
  private val inUri = "file:///synthetic/c4/input.jsonl"

  private def oa(o: ujson.Value): Either[SourceReject, NormalizedWork] =
    OpenAlexNormalizer.normalize(ujson.write(o), inUri, snap, runId)
  private def cr(o: ujson.Value): Either[SourceReject, NormalizedWork] =
    CrossrefNormalizer.normalize(ujson.write(o), inUri, snap, runId)
  private def ok(e: Either[SourceReject, NormalizedWork]): NormalizedWork =
    e.fold(r => fail(r.toString), identity)
  private def rejected(e: Either[SourceReject, NormalizedWork]): SourceReject =
    e.fold(identity, n => fail(s"expected a reject, got ${n.work.sourceRecordId}"))

  private def unsupported(n: NormalizedWork) =
    n.unsupported.map(u => (u.fieldPath, u.rawNamespace, u.rawValue, u.reason, u.coreNamespace))
  private def issues(n: NormalizedWork) = n.issues.map(i => (i.code, i.field, i.rawValue))
  private def js(vs: String*): String = ujson.write(ujson.Arr.from(vs.map(ujson.Str(_))))

  private val Unsupp = UnsupportedIdentifierReason.UnsupportedNamespace
  private val Invalid = UnsupportedIdentifierReason.InvalidForNamespace
  private val Supported = SourceDiagnosticCodes.SupportedIdNotPreserved

  private val Orcid1 = "https://orcid.org/0000-0002-1825-0097" // valid (ORCID documentation)
  private val Orcid2 = "https://orcid.org/0000-0000-0001-1042" // valid (fixture ORCID)

  private def oaBase: ujson.Obj = ujson.Obj(
    "id" -> "https://openalex.org/W77",
    "doi" -> "https://doi.org/10.5555/c4-own",
    "title" -> "Synthetic Crafted Title",
    "type" -> "article",
    "publication_year" -> 2020
  )

  private def crBase: ujson.Obj = ujson.Obj(
    "DOI" -> "10.5555/scholarchain-synthetic-c4",
    "type" -> "journal-article",
    "title" -> ujson.Arr("Synthetic Crafted")
  )

  // ---------------------------------------------------------------- R5-MAJOR-1, real sample

  private val oaReal = "openalex/openalex-works.real.jsonl"
  private def realLines: Vector[String] =
    Files.readString(TestSupport.sample(oaReal)).split("\n").toVector.filter(_.strip().nonEmpty)
  private def real(i: Int): NormalizedWork =
    ok(OpenAlexNormalizer.normalize(realLines(i), inUri, "api-2026-11-05", runId))

  /** The prefixes of the field paths R5-MAJOR-1 added. */
  private val R5Fields = Vector(
    "corresponding_",
    "primary_location.doi",
    "primary_location.id",
    "primary_location.source.host_organization",
    "locations[",
    "funders",
    "awards",
    "concepts"
  )
  private def r5(n: NormalizedWork) =
    unsupported(n).filter(u => R5Fields.exists(u._1.startsWith))

  test("R5-MAJOR-1 real OpenAlex sample: publisher P IDs and concepts are UNSUPPORTED_NAMESPACE") {
    val line = ujson.read(realLines(0)).obj
    val n = real(0)
    val p = "https://openalex.org/P4310319965"
    val concepts = line("concepts").arr.toVector.zipWithIndex.flatMap { (c, i) =>
      Vector(
        (s"concepts[$i].id", "id", c("id").str, Unsupp, None),
        (s"concepts[$i].wikidata", "wikidata", c("wikidata").str, Unsupp, None)
      )
    }
    assertEquals(concepts.size, 8)
    assertEquals(
      r5(n).toSet,
      (Vector(
        ("locations[0].source.host_organization", "host_organization", p, Unsupp, None),
        (
          "locations[0].source.host_organization_lineage[0]",
          "host_organization_lineage",
          p,
          Unsupp,
          None
        ),
        ("primary_location.source.host_organization", "host_organization", p, Unsupp, None),
        (
          "primary_location.source.host_organization_lineage[0]",
          "host_organization_lineage",
          p,
          Unsupp,
          None
        )
      ) ++ concepts).toSet
    )
    // the location DOI and `doi:` id equal the work's own DOI: held, so nothing is reported;
    // corresponding IDs, funders and awards are empty lists in this line; only the C3 patterns
    // (other works, observed ORCIDs) are counted, and (work order C5) the parent work's `volume.id`
    assertEquals(
      n.notPreserved.map(_._1).toSet,
      Set(
        "authorships[].author.observed_orcids[]",
        "referenced_works[]",
        "related_works[]",
        "volume.id"
      )
    )
    n.unsupported.foreach(u => assertEquals(u.provenance.sourceRecordIds, Vector("W4254496137")))
  }

  test("R5-MAJOR-1 real OpenAlex sample: corresponding IDs held by the mentions are not reported") {
    Vector(3, 4).foreach { i =>
      val line = ujson.read(realLines(i)).obj
      assert(line("corresponding_author_ids").arr.nonEmpty, s"line $i")
      assert(line("corresponding_institution_ids").arr.nonEmpty, s"line $i")
      val n = real(i)
      assert(!n.issues.exists(_.field.startsWith("corresponding_")), n.issues.toString)
      assert(!n.unsupported.exists(_.fieldPath.startsWith("corresponding_")))
      assert(!n.notPreserved.exists(_._1.startsWith("corresponding_")), n.notPreserved.toString)
    }
    // every real line still normalizes, and every unsupported identifier passes core validation
    (0 until 5).foreach(real)
  }

  // ---------------------------------------------------------------- R5-MAJOR-1, crafted OpenAlex

  private def oaCrafted: ujson.Obj = {
    val o = oaBase
    o("authorships") = ujson.Arr(
      ujson.Obj(
        "raw_author_name" -> "Crafted Synthetic",
        "author" -> ujson.Obj("id" -> "https://openalex.org/A7"),
        "institutions" -> ujson.Arr(
          ujson.Obj("id" -> "https://openalex.org/I9", "display_name" -> "Crafted University")
        )
      )
    )
    o("corresponding_author_ids") =
      ujson.Arr("https://openalex.org/A7", "https://openalex.org/A8", "https://openalex.org/Ax")
    o("corresponding_institution_ids") =
      ujson.Arr("https://openalex.org/I9", "https://openalex.org/I12")
    o("primary_location") = ujson.Obj(
      "id" -> "doi:10.5555/c4-own",
      "doi" -> "https://doi.org/10.5555/C4-OWN",
      "source" -> ujson.Obj(
        "id" -> "https://openalex.org/S3",
        "display_name" -> "Crafted Journal",
        "host_organization" -> "https://openalex.org/P5",
        "host_organization_lineage" -> ujson.Arr("https://openalex.org/P5")
      )
    )
    o("locations") = ujson.Arr(
      ujson.Obj(
        "id" -> "pmh:oai:arXiv.org:2601.99021",
        "doi" -> "https://doi.org/10.5555/c4-preprint",
        "source" -> ujson.Obj(
          "id" -> "https://openalex.org/S4",
          "issn_l" -> "0000-0019",
          "issn" -> ujson.Arr("0000-0019", ujson.Null),
          "host_organization" -> "https://openalex.org/I20",
          "host_organization_lineage" -> ujson.Arr("https://openalex.org/I20", "not-an-id")
        )
      ),
      ujson.Obj("id" -> "doi:not-a-doi", "doi" -> "not a doi")
    )
    o("funders") = ujson.Arr(
      ujson.Obj(
        "id" -> "https://openalex.org/F4320332161",
        "display_name" -> "Synthetic Funder",
        "ror" -> "https://ror.org/021nxhr62",
        "doi" -> "10.13039/100000001"
      )
    )
    o("awards") = ujson.Arr(
      ujson.Obj(
        "id" -> "https://openalex.org/G1",
        "funder_award_id" -> "R01-0000",
        "funder_id" -> "https://openalex.org/F4320332161",
        "doi" -> "not a doi",
        "display_name" -> "Synthetic award"
      )
    )
    o("concepts") = ujson.Arr(
      ujson.Obj(
        "id" -> "https://openalex.org/C41008148",
        "wikidata" -> "https://www.wikidata.org/wiki/Q21198",
        "display_name" -> "Computer science"
      )
    )
    o
  }

  test("R5-MAJOR-1 OpenAlex: invalid values, unsupported namespaces, labels from the field name") {
    val n = ok(oa(oaCrafted))
    val f = "https://openalex.org/F4320332161"
    assertEquals(
      r5(n),
      Vector(
        ("awards[0].doi", "doi", "not a doi", Invalid, Some("doi")),
        ("awards[0].funder_award_id", "funder_award_id", "R01-0000", Unsupp, None),
        ("awards[0].funder_id", "funder_id", f, Unsupp, None),
        ("awards[0].id", "id", "https://openalex.org/G1", Unsupp, None),
        ("concepts[0].id", "id", "https://openalex.org/C41008148", Unsupp, None),
        (
          "concepts[0].wikidata",
          "wikidata",
          "https://www.wikidata.org/wiki/Q21198",
          Unsupp,
          None
        ),
        (
          "corresponding_author_ids[2]",
          "corresponding_author_ids",
          "https://openalex.org/Ax",
          Invalid,
          Some("openalex")
        ),
        ("funders[0].id", "id", f, Unsupp, None),
        ("funders[0].ror", "ror", "https://ror.org/021nxhr62", Unsupp, None),
        ("locations[0].id", "pmh", "pmh:oai:arXiv.org:2601.99021", Unsupp, None),
        (
          "locations[0].source.host_organization_lineage[1]",
          "host_organization_lineage",
          "not-an-id",
          Unsupp,
          None
        ),
        ("locations[0].source.issn[0]", "issn", "0000-0019", Unsupp, None),
        ("locations[0].source.issn_l", "issn_l", "0000-0019", Unsupp, None),
        ("locations[1].doi", "doi", "not a doi", Invalid, Some("doi")),
        ("locations[1].id", "doi", "doi:not-a-doi", Invalid, Some("doi")),
        (
          "primary_location.source.host_organization",
          "host_organization",
          "https://openalex.org/P5",
          Unsupp,
          None
        ),
        (
          "primary_location.source.host_organization_lineage[0]",
          "host_organization_lineage",
          "https://openalex.org/P5",
          Unsupp,
          None
        )
      )
    )
  }

  test("R5-MAJOR-1 OpenAlex: valid unheld values are reported and counted, held ones are not") {
    val n = ok(oa(oaCrafted))
    assertEquals(
      n.notPreserved,
      Vector(
        NotPreservedCounters.HostOrganization -> 2L,
        "corresponding_author_ids[]" -> 1L,
        "corresponding_institution_ids[]" -> 1L,
        NotPreservedCounters.Funders -> 1L,
        "locations[].doi" -> 1L,
        "locations[].source.id" -> 1L
      ).sortBy(_._1)
    )
    val np = issues(n).filter(_._1 == Supported).toSet
    assertEquals(
      np,
      Set(
        (Supported, "corresponding_author_ids[]", js("https://openalex.org/A8")),
        (Supported, "corresponding_institution_ids[]", js("https://openalex.org/I12")),
        (Supported, "locations[].doi", js("https://doi.org/10.5555/c4-preprint")),
        (Supported, "locations[].source.host_organization", js("https://openalex.org/I20")),
        (
          Supported,
          "locations[].source.host_organization_lineage[]",
          js("https://openalex.org/I20")
        ),
        (Supported, "funders[].doi", js("10.13039/100000001")),
        (Supported, "locations[].source.id", js("https://openalex.org/S4"))
      )
    )
    // held: A7 and I9 (the mention's), the work's own DOI in primary_location.doi and .id
    assert(!n.issues.exists(_.rawValue.contains("A7")), n.issues.toString)
    assert(!n.issues.exists(_.field.startsWith("primary_location.")), n.issues.toString)
    // every counted pattern has a fixed counter name
    n.notPreserved.foreach((p, _) =>
      assertNotEquals(NotPreservedCounters.name(SourceType.OpenAlex, p), "OPENALEX:OTHER", p)
    )
    // the mention and the work keep exactly what they hold
    assertEquals(n.work.doi, Some("10.5555/c4-own"))
    assertEquals(n.work.authors.head.institutionIds, Vector("in1:openalex:I9"))
  }

  // ---------------------------------------------------------------- R5-MAJOR-1, crafted Crossref

  private def crCrafted: ujson.Obj = {
    val o = crBase
    o("author") = ujson.Arr(
      ujson.Obj(
        "given" -> "Crafted",
        "family" -> "Synthetic",
        "ORCID" -> Orcid1,
        "affiliation" -> ujson.Arr(
          ujson.Obj(
            "name" -> "Crafted University",
            "id" -> ujson.Arr(
              ujson.Obj(
                "id" -> "https://ror.org/021nxhr62",
                "id-type" -> "ROR",
                "asserted-by" -> "publisher"
              ),
              ujson.Obj("id" -> "10.13039/100000001", "id-type" -> "DOI"),
              ujson.Obj("id" -> "plain-id-without-type"),
              ujson.Obj("id-type" -> "ROR"),
              "string-entry"
            )
          ),
          ujson.Obj("name" -> "No ID")
        )
      )
    )
    o("editor") = ujson.Arr(
      ujson.Obj(
        "family" -> "Editor",
        "ORCID" -> Orcid2,
        "affiliation" -> ujson.Arr(ujson.Obj("id" -> "https://ror.org/00x"))
      )
    )
    o("chair") = ujson.Arr(ujson.Obj("family" -> "Chair", "ORCID" -> Orcid1))
    o("translator") = ujson.Arr(
      ujson.Obj("family" -> "Translator", "ORCID" -> "https://orcid.org/0000-0000-0000-0000")
    )
    o
  }

  test("R5-MAJOR-1 Crossref: affiliation IDs and editor, chair, translator ORCIDs") {
    val n = ok(cr(crCrafted))
    assertEquals(
      unsupported(n),
      Vector(
        ("author[0].affiliation[0].id[0].id", "ROR", "https://ror.org/021nxhr62", Unsupp, None),
        ("author[0].affiliation[0].id[2].id", "id", "plain-id-without-type", Unsupp, None),
        ("author[0].affiliation[0].id[4]", "id", "string-entry", Unsupp, None),
        ("editor[0].affiliation[0].id", "id", "https://ror.org/00x", Unsupp, None),
        (
          "translator[0].ORCID",
          "ORCID",
          "https://orcid.org/0000-0000-0000-0000",
          Invalid,
          Some("orcid")
        )
      )
    )
    assertEquals(
      n.notPreserved,
      Vector(NotPreservedCounters.Affiliations -> 1L, "editor[].ORCID" -> 1L).sortBy(_._1)
    )
    assertEquals(
      issues(n).toSet,
      Set(
        (
          SourceDiagnosticCodes.UnexpectedShape,
          "author[0].affiliation[0].id[3]",
          """{"id-type":"ROR"}"""
        ),
        (Supported, "author[].affiliation[].id[].id", js("10.13039/100000001")),
        (Supported, "editor[].ORCID", js(Orcid2))
      )
    )
    // the chair's ORCID is the author's: held, not reported
    assertEquals(n.work.authors.head.orcid, Some("0000-0002-1825-0097"))
    n.notPreserved.foreach((p, _) =>
      assertNotEquals(NotPreservedCounters.name(SourceType.Crossref, p), "CROSSREF:OTHER", p)
    )
    // a record without these fields is unchanged
    assertEquals(ok(cr(crBase)).issues, Vector.empty)
    assertEquals(ok(cr(crBase)).unsupported, Vector.empty)
  }

  // ---------------------------------------------------------------- R5-MINOR-3

  test("R5-MINOR-3: rawNamespace is the field name when the source gives no label") {
    val o = oaBase
    o("related_works") = ujson.Arr("https://openalex.org/Wbad")
    o("authorships") = ujson.Arr(
      ujson.Obj(
        "raw_author_name" -> "Crafted Synthetic",
        "author" -> ujson.Obj("id" -> "not-an-author", "orcid" -> "bad-orcid"),
        "raw_orcid" -> "0000-0000-0000-0000",
        "institutions" -> ujson.Arr(ujson.Obj("id" -> "not-an-institution"))
      )
    )
    o("ids") = ujson.Obj("mag" -> "123", "pmid" -> "456")
    val n = ok(oa(o))
    assertEquals(
      unsupported(n).map(u => (u._1, u._2)),
      Vector(
        "authorships[0].author.id" -> "id",
        "authorships[0].author.orcid" -> "orcid",
        "authorships[0].institutions[0].id" -> "id",
        "authorships[0].raw_orcid" -> "raw_orcid",
        "ids.mag" -> "mag", // a source label (the ids key) is kept as given
        "ids.pmid" -> "pmid",
        "related_works[0]" -> "related_works"
      )
    )
    // a Crossref relation keeps its source label (`id-type`)
    val c = crBase
    c("relation") = ujson.Obj("cites" -> ujson.Arr(ujson.Obj("id-type" -> "DOI", "id" -> "x")))
    assertEquals(
      unsupported(ok(cr(c))).map(u => (u._1, u._2)),
      Vector("relation.cites[0].id" -> "DOI")
    )
  }

  // ---------------------------------------------------------------- R5-MINOR-1

  private val Secret = "SECRET ABSTRACT TEXT"
  private def nested: ujson.Obj =
    ujson.Obj("x" -> ujson.Arr(ujson.Obj("abstract" -> Secret, "keep" -> 1)))

  private def clean(s: String): Unit = {
    assert(!s.contains("SECRET"), s)
    assert(!s.toLowerCase(Locale.ROOT).contains("abstract"), s)
  }

  test("R5-MINOR-1: no abstract text in an UNEXPECTED_SHAPE rawValue, at any depth") {
    val o = oaBase
    o("ids") = ujson.Arr(nested)
    o("referenced_works") = nested
    o("locations") = ujson.Arr(nested("x"))
    o("primary_location") = ujson.Arr(nested)
    val n = ok(oa(o))
    val shapes = n.issues.filter(_.code == SourceDiagnosticCodes.UnexpectedShape)
    assertEquals(
      shapes.map(_.field).toSet,
      Set("ids", "referenced_works", "locations[0]", "primary_location")
    )
    shapes.foreach(i => clean(i.rawValue))
    assertEquals(shapes.find(_.field == "ids").get.rawValue, """[{"x":[{"keep":1}]}]""")
    val c = crBase
    c("relation") = ujson.Obj("cites" -> nested, "is-part-of" -> ujson.Arr(nested))
    c("author") = ujson.Arr(
      ujson.Obj("family" -> "Synthetic", "affiliation" -> ujson.Arr(ujson.Obj("id" -> nested)))
    )
    val m = ok(cr(c))
    assertEquals(
      m.issues.map(_.field).toSet,
      Set("relation.cites", "relation.is-part-of[0]", "author[0].affiliation[0].id")
    )
    m.issues.foreach(i => clean(i.rawValue))
  }

  test("R5-MINOR-1: no abstract text in a reject reason (non-string doi, shapes, MALFORMED_JSON)") {
    val doi = oaBase; doi("doi") = nested
    val r1 = rejected(oa(doi))
    assertEquals(r1.reasonCode, RejectReasons.MalformedDoi)
    clean(r1.reason)
    assert(r1.reason.contains("\"keep\":1"), r1.reason)
    val auth = oaBase; auth("authorships") = nested
    val r2 = rejected(oa(auth))
    assertEquals(r2.reasonCode, RejectReasons.MalformedAuthors)
    clean(r2.reason)
    val typ = oaBase; typ("type") = nested
    val r3 = rejected(oa(typ))
    assertEquals(r3.reasonCode, RejectReasons.MissingRecordType)
    clean(r3.reason)
    val crA = crBase; crA("author") = nested
    clean(rejected(cr(crA)).reason)
    val crT = crBase; crT("title") = nested
    val r4 = rejected(cr(crT))
    assertEquals(r4.reasonCode, RejectReasons.MalformedTitle)
    clean(r4.reason)
    // MALFORMED_JSON: a fixed reason with the parser's position, never the parser's message
    val bad = s"""{"id": "W1", "abstract": "$Secret" SECRETWORD"""
    Vector(
      OpenAlexNormalizer.normalize(bad, inUri, snap, runId),
      CrossrefNormalizer.normalize(bad, inUri, snap, runId)
    ).map(rejected).foreach { r =>
      assertEquals(r.reasonCode, RejectReasons.MalformedJson)
      clean(r.reason)
      assert(!r.reason.contains("SECRETWORD"), r.reason)
      assert(r.reason.matches("not valid JSON \\(parse error at character [0-9]+\\)"), r.reason)
    }
    val truncated = rejected(OpenAlexNormalizer.normalize("{\"id\": \"W1\"", inUri, snap, runId))
    assertEquals(truncated.reasonCode, RejectReasons.MalformedJson)
    assert(truncated.reason.startsWith("not valid JSON ("), truncated.reason)
  }

  // ---------------------------------------------------------------- R5-MINOR-2

  test("R5-MINOR-2: an unparsable line is cut before abstract, quoted or not, any case") {
    val single = s"""{'DOI': '10.5555/x', 'abstract': '$Secret'"""
    val unquoted = s"""{DOI: "10.5555/x", Abstract: "$Secret"""
    val upper = s"""{"DOI": "10.5555/x", ABSTRACT_INVERTED_INDEX: {"SECRET": [0]"""
    assertEquals(JsonExcerpt.of(single)._1, """{'DOI': '10.5555/x', '""")
    assertEquals(JsonExcerpt.of(unquoted)._1, """{DOI: "10.5555/x", """)
    assertEquals(JsonExcerpt.of(upper)._1, """{"DOI": "10.5555/x", """)
    Vector(single, unquoted, upper).foreach(l => clean(JsonExcerpt.of(l)._1))
    // the documented residual: abstract text under a key without the letters `abstract`
    assertEquals(JsonExcerpt.cut("{summary: plain text"), "{summary: plain text")
  }

  test("R5-MINOR-2: strip compares keys case-insensitively in a parseable line") {
    val line =
      s"""{"id":"W1","Abstract":"$Secret","x":{"ABSTRACT_Inverted_Index":{"SECRET":[0]}},""" +
        s""""y":[{"aBsTrAcT":"$Secret"}],"abstracts":"kept"}"""
    val (ex, _) = JsonExcerpt.of(line)
    assertEquals(ex, """{"id":"W1","x":{},"y":[{}],"abstracts":"kept"}""")
    assert(!ex.contains("SECRET"), ex)
    // an `Abstract` member is also dropped from a rendered rawValue
    val o = oaBase; o("ids") = ujson.Arr(ujson.Obj("Abstract" -> Secret))
    assertEquals(ok(oa(o)).issues.map(_.rawValue), Vector("[{}]"))
  }

  // ---------------------------------------------------------------- NIT-1, NIT-2, counter bound

  test("NIT-1: the not-preserved rawValue is a JSON array, unambiguous for values with spaces") {
    val o = oaBase
    o("ids") = ujson.Obj("arxiv" -> " 2601.99021 ")
    o("related_works") = ujson.Arr("https://openalex.org/W1 ", " https://openalex.org/W2")
    val n = ok(oa(o))
    val byField = n.issues.map(i => i.field -> i.rawValue).toMap
    assertEquals(
      ujson.read(byField("related_works[]")).arr.map(_.str).toVector,
      Vector("https://openalex.org/W1 ", " https://openalex.org/W2")
    )
    assertEquals(ujson.read(byField("ids.arxiv")).arr.map(_.str).toVector, Vector(" 2601.99021 "))
    assert(n.issues.forall(_.message.contains("JSON array of strings")))
  }

  test("NIT-2 and the job 2 counter bound: names at most 55 characters, total under 120") {
    val all = NotPreservedCounters.all
    val longest = all.maxBy(_.length)
    assertEquals(longest, "OPENALEX:authorships[].affiliations[].institution_ids[]")
    assertEquals(longest.length, 55)
    assert(all.forall(_.length <= NotPreservedCounters.MaxNameChars))
    // every counter job 2 can write: the required group, one per reject reason, its five output
    // counters (SourceNormalizeJob.OutputCounters; review R17 T3-NIT-2), two sources, one per
    // diagnostic code, and the IdNotPreserved names
    // work order C5 adds five IdNotPreserved names, one diagnostic code and the 22 names of the
    // UnroutedIdentifier group (SourceC5Suite pins the total from the named lists, 111 after
    // work order HP1 and review R16 S4-2)
    val total = Counters.Required.size + RejectReasons.All.size +
      scholarchain.hadoop.jobs.SourceNormalizeJob.OutputCounters.size + 2 +
      SourceDiagnosticCodes.All.size + all.size +
      scholarchain.hadoop.source.UnroutedIdentifiers.counterNames.size +
      scholarchain.hadoop.common.NonCanonicalIds.jobTwoNames.size
    assert(total <= 120, s"job 2 can write $total counters")
    assertEquals(all.size, 34)
  }
}
