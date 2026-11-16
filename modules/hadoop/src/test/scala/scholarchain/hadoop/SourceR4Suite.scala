package scholarchain.hadoop

import scholarchain.core.model.*
import scholarchain.hadoop.common.{RejectReasons, RejectRecord}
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
 * Review R4 corrections to README Phase 4 job 2 (work orders C3 and C3B), as unit tests of the
 * normalizers on small crafted records (no Hadoop job):
 *
 *   - R4-MAJOR-1: every identifier-bearing field is read; invalid values become
 *     `UnsupportedIdentifier` `INVALID_FOR_NAMESPACE`; valid values that no record holds give one
 *     diagnostic per record and field pattern and a count per counted pattern; a value the record
 *     already holds is not reported;
 *   - R4-MAJOR-3: no abstract text in any reject excerpt;
 *   - R4-MAJOR-2 (normalizer part): `MISSING_RECORD_TYPE`, `MALFORMED_YEAR`,
 *     `UNNORMALIZABLE_TITLE`, `BLANK_IDENTIFIER`, `IDENTIFIER_DIFFERS`, `UNEXPECTED_SHAPE`;
 *     R4-NIT-4 (bounded reason).
 */
class SourceR4Suite extends munit.FunSuite {

  private val runId = TestSupport.runId(2401L)
  private val snap = TestSupport.SyntheticSnapshot
  private val inUri = "file:///synthetic/c3/input.jsonl"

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

  /** The not-preserved `rawValue` of `vs`: a JSON array of strings (review NIT-1). */
  private def js(vs: String*): String = ujson.write(ujson.Arr.from(vs.map(ujson.Str(_))))

  private val Orcid1 =
    "https://orcid.org/0000-0002-1825-0097" // valid (ORCID documentation example)
  private val Orcid2 = "https://orcid.org/0000-0000-0001-1042" // valid (fixture ORCID)

  private def oaBase: ujson.Obj = ujson.Obj(
    "id" -> "https://openalex.org/W77",
    "title" -> "Synthetic Crafted Title",
    "type" -> "article",
    "publication_year" -> 2020
  )

  private def crBase: ujson.Obj = ujson.Obj(
    "DOI" -> "10.5555/scholarchain-synthetic-c3",
    "type" -> "journal-article",
    "title" -> ujson.Arr("Synthetic Crafted")
  )

  // ---------------------------------------------------------------- R4-MAJOR-1, OpenAlex

  private def oaIds: ujson.Obj = {
    val o = oaBase
    o("ids") = ujson.Obj("arxiv" -> "2601.99021", "ARXIV" -> "2601.99022")
    o("referenced_works") = ujson.Arr(
      "https://openalex.org/W1",
      "https://openalex.org/W3",
      "https://openalex.org/Wxyz",
      "https://openalex.org/A5"
    )
    o("related_works") = ujson.Arr("https://openalex.org/W2", ujson.Null)
    o("primary_location") = ujson.Obj(
      "source" -> ujson.Obj("id" -> "https://openalex.org/S3", "display_name" -> "Crafted Journal")
    )
    o("locations") = ujson.Arr(
      ujson.Obj("source" -> ujson.Obj("id" -> "https://openalex.org/S3")),
      ujson.Obj("source" -> ujson.Obj("id" -> "https://openalex.org/S4"))
    )
    o("authorships") = ujson.Arr(
      ujson.Obj(
        "raw_author_name" -> "Crafted Synthetic",
        "author" -> ujson.Obj(
          "id" -> "https://openalex.org/A7",
          "orcid" -> Orcid1,
          "observed_orcids" -> ujson.Arr(Orcid1, Orcid2, "0000-0000-0001-1010")
        ),
        "institutions" -> ujson.Arr(
          ujson.Obj(
            "id" -> "https://openalex.org/I9",
            "display_name" -> "Crafted University",
            "lineage" -> ujson.Arr(
              "https://openalex.org/I9",
              "https://openalex.org/I10",
              "not-an-id"
            )
          )
        ),
        "affiliations" -> ujson.Arr(
          ujson.Obj(
            "raw_affiliation_string" -> "Crafted University",
            "institution_ids" -> ujson.Arr("https://openalex.org/I9", "https://openalex.org/I11")
          )
        )
      )
    )
    o
  }

  test("R4-MAJOR-1 OpenAlex: invalid values are INVALID_FOR_NAMESPACE unsupported identifiers") {
    val n = ok(oa(oaIds))
    assertEquals(
      unsupported(n),
      Vector(
        (
          "authorships[0].author.observed_orcids[2]",
          "observed_orcids",
          "0000-0000-0001-1010",
          UnsupportedIdentifierReason.InvalidForNamespace,
          Some("orcid")
        ),
        (
          "authorships[0].institutions[0].lineage[2]",
          "lineage",
          "not-an-id",
          UnsupportedIdentifierReason.InvalidForNamespace,
          Some("openalex")
        ),
        (
          "referenced_works[2]",
          "referenced_works",
          "https://openalex.org/Wxyz",
          UnsupportedIdentifierReason.InvalidForNamespace,
          Some("openalex")
        )
      )
    )
    // every unsupported identifier carries the record's own provenance
    n.unsupported.foreach { u =>
      assertEquals(u.sourceRecordId, "W77")
      assertEquals(u.provenance.sourceRecordIds, Vector("W77"))
      assertEquals(u.provenance.snapshot, snap)
    }
  }

  test("R4-MAJOR-1 OpenAlex: valid unheld values give one diagnostic per pattern and a count") {
    val n = ok(oa(oaIds))
    assertEquals(
      n.notPreserved,
      Vector(
        "authorships[].affiliations[].institution_ids[]" -> 1L,
        "authorships[].author.observed_orcids[]" -> 1L,
        "authorships[].institutions[].lineage[]" -> 1L,
        "ids.ARXIV" -> 1L,
        "ids.arxiv" -> 1L,
        "locations[].source.id" -> 1L,
        "referenced_works[]" -> 2L,
        "related_works[]" -> 1L
      )
    )
    val np = issues(n).filter((c, _, _) =>
      c == SourceDiagnosticCodes.SupportedIdNotPreserved ||
        c == SourceDiagnosticCodes.RelatedWorkIdNotPreserved
    )
    assertEquals(
      np.toSet,
      Set(
        (SourceDiagnosticCodes.SupportedIdNotPreserved, "ids.ARXIV", js("2601.99022")),
        (SourceDiagnosticCodes.SupportedIdNotPreserved, "ids.arxiv", js("2601.99021")),
        (
          SourceDiagnosticCodes.RelatedWorkIdNotPreserved,
          "referenced_works[]",
          js("https://openalex.org/W1", "https://openalex.org/W3")
        ),
        (
          SourceDiagnosticCodes.RelatedWorkIdNotPreserved,
          "related_works[]",
          js("https://openalex.org/W2")
        ),
        (
          SourceDiagnosticCodes.SupportedIdNotPreserved,
          "locations[].source.id",
          js("https://openalex.org/S4")
        ),
        (
          SourceDiagnosticCodes.SupportedIdNotPreserved,
          "authorships[].institutions[].lineage[]",
          js("https://openalex.org/I10")
        ),
        (
          SourceDiagnosticCodes.SupportedIdNotPreserved,
          "authorships[].affiliations[].institution_ids[]",
          js("https://openalex.org/I11")
        ),
        (
          SourceDiagnosticCodes.SupportedIdNotPreserved,
          "authorships[].author.observed_orcids[]",
          js(Orcid2)
        )
      )
    )
    assertEquals(np.size, 8, "one diagnostic per record and field pattern")
    // a valid ID of another entity type in referenced_works is WRONG_ENTITY_LETTER, not counted
    assert(
      issues(n).contains(
        (SourceDiagnosticCodes.WrongEntityLetter, "referenced_works[3]", "https://openalex.org/A5")
      )
    )
    // the mention keeps exactly what it holds
    val m = n.work.authors.head
    assertEquals(m.orcid, Some("0000-0002-1825-0097"))
    assertEquals(m.institutionIds, Vector("in1:openalex:I9"))
    assertEquals(n.work.venueId, Some("vn1:openalex:S3"))
  }

  test("R4-MAJOR-1 OpenAlex: a value the record already holds is not reported") {
    val n = ok(oa(oaIds))
    // not-preserved diagnostics list their values as a JSON array (NIT-1); others hold one value
    val reported = n.issues.flatMap { i =>
      if (
        i.code == SourceDiagnosticCodes.SupportedIdNotPreserved ||
        i.code == SourceDiagnosticCodes.RelatedWorkIdNotPreserved
      ) ujson.read(i.rawValue).arr.map(_.str)
      else Vector(i.rawValue)
    }
    // I9 (the mention's institution) in lineage and institution_ids, S3 (the venue) in locations,
    // the mention's own ORCID in observed_orcids
    assert(!reported.contains("https://openalex.org/I9"), reported)
    assert(!reported.contains("https://openalex.org/S3"), reported)
    assert(!reported.contains(Orcid1), reported)
    // a record without any of these fields reports and counts nothing
    val plain = ok(oa(oaBase))
    assertEquals(plain.notPreserved, Vector.empty)
    assertEquals(plain.issues, Vector.empty)
  }

  // ---------------------------------------------------------------- R4-MAJOR-1, Crossref

  private def crIds: ujson.Obj = {
    val o = crBase
    o("reference") = ujson.Arr(
      ujson.Obj("key" -> "ref1", "DOI" -> "10.5555/cited-1"),
      ujson.Obj("key" -> "ref2", "DOI" -> "not a doi"),
      ujson.Obj("key" -> "ref3", "unstructured" -> "A citation without a DOI")
    )
    o("update-to") = ujson.Arr(ujson.Obj("DOI" -> "10.5555/updated-1", "type" -> "correction"))
    o("funder") = ujson.Arr(
      ujson.Obj("name" -> "Synthetic Funder", "DOI" -> "10.13039/100000001"),
      ujson.Obj("name" -> "Blank Funder", "DOI" -> " ")
    )
    o("relation") = ujson.Obj(
      "is-preprint-of" -> ujson.Arr(
        ujson.Obj("id-type" -> "doi", "id" -> "10.5555/published-1"),
        ujson.Obj("id-type" -> "arxiv", "id" -> "2601.99021")
      ),
      "has-review" -> ujson.Arr(ujson.Obj("id-type" -> "doi", "id" -> "10.5555/review-1"))
    )
    o
  }

  test("R4-MAJOR-1 Crossref: reference, update-to, funder and relation DOIs") {
    val n = ok(cr(crIds))
    assertEquals(
      unsupported(n),
      Vector(
        (
          "reference[1].DOI",
          "DOI",
          "not a doi",
          UnsupportedIdentifierReason.InvalidForNamespace,
          Some("doi")
        )
      )
    )
    assertEquals(
      n.notPreserved,
      Vector(
        "funder[].DOI" -> 1L,
        "reference[].DOI" -> 1L,
        CrossrefNormalizer.RelationCounted -> 3L,
        "update-to[].DOI" -> 1L
      ).sortBy(_._1)
    )
    assertEquals(
      issues(n).toSet,
      Set(
        (SourceDiagnosticCodes.BlankIdentifier, "funder[1].DOI", " "),
        (
          SourceDiagnosticCodes.RelatedWorkIdNotPreserved,
          "relation.has-review[].id",
          js("10.5555/review-1")
        ),
        (
          SourceDiagnosticCodes.RelatedWorkIdNotPreserved,
          "relation.is-preprint-of[].id",
          js("10.5555/published-1", "2601.99021")
        ),
        (SourceDiagnosticCodes.RelatedWorkIdNotPreserved, "reference[].DOI", js("10.5555/cited-1")),
        (
          SourceDiagnosticCodes.RelatedWorkIdNotPreserved,
          "update-to[].DOI",
          js("10.5555/updated-1")
        ),
        (SourceDiagnosticCodes.SupportedIdNotPreserved, "funder[].DOI", js("10.13039/100000001"))
      )
    )
    assertEquals(n.issues.size, 6)
    // related IDs never become the record's own identifiers
    assertEquals(n.work.arxivId, None)
    assertEquals(n.work.doi, Some("10.5555/scholarchain-synthetic-c3"))
  }

  test(
    "R4-MAJOR-1: the not-preserved diagnostic value is bounded by the report, the count is not"
  ) {
    val o = oaBase
    o("referenced_works") = ujson.Arr.from((1 to 200).map(i => s"https://openalex.org/W$i"))
    val n = ok(oa(o))
    assertEquals(n.notPreserved, Vector("referenced_works[]" -> 200L))
    val d = n.issues.filter(_.field == "referenced_works[]")
    assertEquals(d.size, 1)
    assert(d.head.message.startsWith("200 valid identifier(s)"), d.head.message)
    // the mapper cuts rawValue at FieldDiagnostic.MaxValueChars (rawValueTruncated = true)
    assert(d.head.rawValue.length > scholarchain.hadoop.common.FieldDiagnostic.MaxValueChars)
  }

  test("R4-MAJOR-1: IdNotPreserved counter names are bounded, at most 64 characters") {
    val all = NotPreservedCounters.all
    assert(all.forall(_.length <= NotPreservedCounters.MaxNameChars), all.toString)
    assertEquals(all.distinct.size, all.size)
    // R5-MAJOR-1: 19 OpenAlex and 8 Crossref patterns, plus one OTHER per source; work order C5
    // adds 2 OpenAlex (`volume.id`, `institutions[].*`) and 3 Crossref patterns
    assertEquals(all.size, 34)
    assertEquals(
      NotPreservedCounters
        .name(SourceType.OpenAlex, "authorships[].affiliations[].institution_ids[]"),
      "OPENALEX:authorships[].affiliations[].institution_ids[]"
    )
    assertEquals(NotPreservedCounters.name(SourceType.OpenAlex, "ids.arxiv"), "OPENALEX:ids.arxiv")
    // a pattern from input text that is not on the list (an ids key case variant) is OTHER
    assertEquals(NotPreservedCounters.name(SourceType.OpenAlex, "ids.ARXIV"), "OPENALEX:OTHER")
    assertEquals(
      NotPreservedCounters.name(SourceType.Crossref, CrossrefNormalizer.RelationCounted),
      "CROSSREF:relation.*[].id"
    )
    assertEquals(
      NotPreservedCounters.name(SourceType.Crossref, "referenced_works[]"),
      "CROSSREF:OTHER"
    )
    // every pattern the crafted records count is on the list, apart from the case variant
    val counted = ok(oa(oaIds)).notPreserved.map(_._1) ++ ok(cr(crIds)).notPreserved.map(_._1)
    assertEquals(
      counted.filter(p => !NotPreservedCounters.Known.values.flatten.toSet.contains(p)),
      Vector("ids.ARXIV")
    )
  }

  // ---------------------------------------------------------------- R4-MAJOR-3

  private val Secret = "SECRET ABSTRACT TEXT"

  private def noAbstract(line: String): String = {
    val (ex, _) = JsonExcerpt.of(line)
    assert(!ex.contains("SECRET"), ex)
    assert(!ex.toLowerCase(java.util.Locale.ROOT).contains("\"abstract"), ex)
    ex
  }

  test("R4-MAJOR-3: enveloped, paged, array and deeply nested abstracts are stripped") {
    val enveloped =
      s"""{"message":{"DOI":"10.5555/x","abstract":"$Secret","title":["T"]},"status":"ok"}"""
    val items =
      s"""{"items":[{"DOI":"10.5555/a","abstract":"$Secret"},""" +
        s"""{"id":"W1","abstract_inverted_index":{"SECRET":[0],"ABSTRACT":[1]}}]}"""
    val array =
      s"""[{"id":"W1","abstract":"$Secret"},{"abstract_inverted_index":{"SECRET":[0]}},3]"""
    val deep = s"""{"a":{"b":[{"c":{"d":[[{"abstract":"$Secret","keep":"yes"}]]}}]}}"""
    val escaped = s"""{"\\u0061bstract":"$Secret","id":"W1"}"""
    assertEquals(
      noAbstract(enveloped),
      """{"message":{"DOI":"10.5555/x","title":["T"]},"status":"ok"}"""
    )
    assertEquals(noAbstract(items), """{"items":[{"DOI":"10.5555/a"},{"id":"W1"}]}""")
    assertEquals(noAbstract(array), """[{"id":"W1"},{},3]""")
    assertEquals(noAbstract(deep), """{"a":{"b":[{"c":{"d":[[{"keep":"yes"}]]}}]}}""")
    assertEquals(noAbstract(escaped), """{"id":"W1"}""")
    // these lines are all rejected by both normalizers, so their excerpt reaches a reject record
    Vector(enveloped, items, array, deep).foreach { l =>
      val a = OpenAlexNormalizer.normalize(l, inUri, snap, runId)
      val b = CrossrefNormalizer.normalize(l, inUri, snap, runId)
      assert(a.isLeft && b.isLeft, l)
    }
  }

  test("R4-MAJOR-3: an unparsable line is cut before the first abstract key or \\u escape") {
    val l1 = s"""{"DOI": "10.5555/x", "Abstract": "$Secret"""
    assertEquals(noAbstract(l1), """{"DOI": "10.5555/x", """")
    val l2 = s"""{"message": {"x": "\\u0041", "abstract": "$Secret"""
    assertEquals(noAbstract(l2), """{"message": {"x": """")
    val l3 = s"""{"id": "W1", "\\u0061bstract": "$Secret"""
    assertEquals(noAbstract(l3), """{"id": "W1", """")
    // what the doc comment claims for the cut path: the excerpt is a prefix of the line with no
    // `"abstract` (any case) and no `\u` escape, then at most ExcerptChars characters
    Vector(l1, l2, l3, "{\"no\": \"abstract key here").foreach { l =>
      val (ex, _) = JsonExcerpt.of(l)
      assert(l.startsWith(ex), ex)
      assert(!ex.contains("\\u"), ex)
      assert(!ex.toLowerCase(java.util.Locale.ROOT).contains("\"abstract"), ex)
    }
    // documented residual: text under another key of an unparsable line is not recognised
    val (other, _) = JsonExcerpt.of("{\"summary\": \"plain text")
    assertEquals(other, "{\"summary\": \"plain text")
    // the bound applies after stripping
    val long = s"""{"abstract":"$Secret","x":"${"y" * 500}"}"""
    val (ex, cut) = JsonExcerpt.of(long)
    assert(cut && ex.length == RejectRecord.ExcerptChars && !ex.contains("SECRET"), ex)
  }

  // ---------------------------------------------------------------- R4-MAJOR-2 / NIT-2 / NIT-4

  test("R4-MAJOR-2: MISSING_RECORD_TYPE (bounded reason), MALFORMED_YEAR, UNNORMALIZABLE_TITLE") {
    val noType = oaBase; noType.value.remove("type")
    val r1 = rejected(oa(noType))
    assertEquals((r1.reasonCode, r1.recordId), (RejectReasons.MissingRecordType, Some("W77")))
    val longType = crBase; longType("type") = "journal article " + ("z" * 500)
    val r2 = rejected(cr(longType))
    assertEquals(r2.reasonCode, RejectReasons.MissingRecordType)
    assert(r2.reason.length < 200, s"R4-NIT-4: reason not bounded: ${r2.reason.length}")
    val badYear = oaBase; badYear("publication_year") = "2020"
    assertEquals(rejected(oa(badYear)).reasonCode, RejectReasons.MalformedYear)
    val oldYear = crBase; oldYear("issued") = ujson.Obj("date-parts" -> ujson.Arr(ujson.Arr(999)))
    assertEquals(rejected(cr(oldYear)).reasonCode, RejectReasons.MalformedYear)
    val oaTitle = oaBase; oaTitle("title") = "!?!"
    assertEquals(rejected(oa(oaTitle)).reasonCode, RejectReasons.UnnormalizableTitle)
    val crTitle = crBase; crTitle("title") = ujson.Arr("!?!")
    val r3 = rejected(cr(crTitle))
    assertEquals(
      (r3.reasonCode, r3.recordId),
      (RejectReasons.UnnormalizableTitle, Some("10.5555/scholarchain-synthetic-c3"))
    )
  }

  test("R4-MAJOR-2: BLANK_IDENTIFIER and IDENTIFIER_DIFFERS keep the work") {
    val o = oaBase
    o("doi") = "https://doi.org/10.5555/c3-a"
    o("ids") = ujson.Obj(
      "openalex" -> "https://openalex.org/W78",
      "doi" -> "https://doi.org/10.5555/c3-b",
      "pmid" -> "  "
    )
    o("authorships") = ujson.Arr(
      ujson.Obj(
        "raw_author_name" -> "Crafted Synthetic",
        "author" -> ujson.Obj("orcid" -> Orcid1),
        "raw_orcid" -> Orcid2
      )
    )
    val n = ok(oa(o))
    assertEquals(n.work.doi, Some("10.5555/c3-a"))
    assertEquals(n.work.authors.head.orcid, Some("0000-0002-1825-0097"))
    assertEquals(
      issues(n).toSet,
      Set(
        (SourceDiagnosticCodes.BlankIdentifier, "ids.pmid", "  "),
        (SourceDiagnosticCodes.IdentifierDiffers, "ids.openalex", "https://openalex.org/W78"),
        (SourceDiagnosticCodes.IdentifierDiffers, "ids.doi", "https://doi.org/10.5555/c3-b"),
        (SourceDiagnosticCodes.IdentifierDiffers, "authorships[0].raw_orcid", "0000-0000-0001-1042")
      )
    )
    assertEquals(n.unsupported, Vector.empty)
    // equal copies are not reported
    val same = oaBase
    same("doi") = "10.5555/c3-a"
    same("ids") = ujson.Obj("openalex" -> "W77", "doi" -> "https://doi.org/10.5555/C3-A")
    assertEquals(ok(oa(same)).issues, Vector.empty)
  }

  test("R4-NIT-2: UNEXPECTED_SHAPE for relation, relation entries, institutions and ID lists") {
    val c = crBase
    c("relation") = ujson.Obj(
      "cites" -> "not a list",
      "has-version" -> ujson.Arr(ujson.Obj("id" -> "10.5555/v"), "plain string")
    )
    val n = ok(cr(c))
    assertEquals(
      issues(n).map((code, f, _) => (code, f)).toSet,
      Set(
        (SourceDiagnosticCodes.UnexpectedShape, "relation.cites"),
        (SourceDiagnosticCodes.UnexpectedShape, "relation.has-version[0]"),
        (SourceDiagnosticCodes.UnexpectedShape, "relation.has-version[1]")
      )
    )
    val c2 = crBase; c2("relation") = ujson.Arr(); c2("reference") = ujson.Obj("DOI" -> "10.5555/r")
    assertEquals(
      ok(cr(c2)).issues.map(i => (i.code, i.field)).toSet,
      Set(
        (SourceDiagnosticCodes.UnexpectedShape, "relation"),
        (SourceDiagnosticCodes.UnexpectedShape, "reference")
      )
    )
    val o = oaBase
    o("ids") = ujson.Arr("x")
    o("referenced_works") = "https://openalex.org/W1"
    o("authorships") = ujson.Arr(
      ujson.Obj(
        "raw_author_name" -> "Crafted Synthetic",
        "institutions" -> ujson.Arr("https://openalex.org/I9")
      )
    )
    val m = ok(oa(o))
    assertEquals(
      m.issues.map(i => (i.code, i.field)).toSet,
      Set(
        (SourceDiagnosticCodes.UnexpectedShape, "ids"),
        (SourceDiagnosticCodes.UnexpectedShape, "referenced_works"),
        (SourceDiagnosticCodes.UnexpectedShape, "authorships[0].institutions[0]")
      )
    )
    assertEquals(m.notPreserved, Vector.empty)
    assertEquals(m.work.authors.head.institutionIds, Vector.empty)
  }
}
