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
  SourceReject,
  UnroutedIdentifiers
}

/**
 * Work order C5 (review R6) for README Phase 4 job 2, as unit tests of the normalizers:
 *
 *   - item 1: the generic backstop ([[UnroutedIdentifiers]]) on the REAL Phase 3 samples and the
 *     Phase 4 fixtures (exact hit and exclusion sets), an injected identifier at depth 3, key-only
 *     hits, exclusions, the per-record bound;
 *   - item 2 (R6-MAJOR-1): OpenAlex `volume.id`, `best_oa_location`, `institutions[]`; Crossref
 *     `update-policy`, `assertion[]`, `funder[].award[]`, `reference[].ISSN`/`ISBN`,
 *     `clinical-trial-number[]`;
 *   - item 3 (R6-MINOR-1): the `MALFORMED_YEAR` reason is stripped and bounded;
 *   - item 4 (NIT-1): member keys with whitespace become `path-segment-v1` segments;
 *   - item 5 (NIT-3): a nested list in a Crossref affiliation `id` is `UNEXPECTED_SHAPE`.
 */
class SourceC5Suite extends munit.FunSuite {

  private val runId = TestSupport.runId(2601L)
  private val snap = TestSupport.SyntheticSnapshot
  private val inUri = "file:///synthetic/c5/input.jsonl"

  private def oa(o: ujson.Value): Either[SourceReject, NormalizedWork] =
    OpenAlexNormalizer.normalize(ujson.write(o), inUri, snap, runId)
  private def cr(o: ujson.Value): Either[SourceReject, NormalizedWork] =
    CrossrefNormalizer.normalize(ujson.write(o), inUri, snap, runId)
  private def ok(e: Either[SourceReject, NormalizedWork]): NormalizedWork =
    e.fold(r => fail(r.toString), identity)
  private def rejected(e: Either[SourceReject, NormalizedWork]): SourceReject =
    e.fold(identity, n => fail(s"expected a reject, got ${n.work.sourceRecordId}"))

  private val Unrouted = SourceDiagnosticCodes.UnroutedIdentifierField
  private val Supported = SourceDiagnosticCodes.SupportedIdNotPreserved
  private val Related = SourceDiagnosticCodes.RelatedWorkIdNotPreserved
  private val Unsupp = UnsupportedIdentifierReason.UnsupportedNamespace
  private val Invalid = UnsupportedIdentifierReason.InvalidForNamespace

  private def unrouted(n: NormalizedWork) =
    n.issues.filter(_.code == Unrouted).map(i => i.field -> i.rawValue)
  private def unsupported(n: NormalizedWork) =
    n.unsupported.map(u => (u.fieldPath, u.rawNamespace, u.rawValue, u.reason))
  private def js(vs: String*): String = ujson.write(ujson.Arr.from(vs.map(ujson.Str(_))))

  private val Orcid1 = "https://orcid.org/0000-0002-1825-0097"

  private def oaBase: ujson.Obj = ujson.Obj(
    "id" -> "https://openalex.org/W77",
    "doi" -> "https://doi.org/10.5555/c5-own",
    "title" -> "Synthetic Crafted Title",
    "type" -> "article",
    "publication_year" -> 2020
  )

  private def crBase: ujson.Obj = ujson.Obj(
    "DOI" -> "10.5555/scholarchain-synthetic-c5",
    "type" -> "journal-article",
    "title" -> ujson.Arr("Synthetic Crafted")
  )

  // ---------------------------------------------------------------- item 1: samples and fixtures

  private def lines(rel: String): Vector[String] =
    Files.readString(TestSupport.sample(rel)).split("\n").toVector.filter(_.strip().nonEmpty)

  /** Every kept work of a file: (backstop hit patterns, excluded patterns, unrouted counts). */
  private def scanFile(source: SourceType, rel: String) = {
    val ns = lines(rel).flatMap { l =>
      (source match {
        case SourceType.OpenAlex => OpenAlexNormalizer.normalize(l, inUri, snap, runId)
        case _ => CrossrefNormalizer.normalize(l, inUri, snap, runId)
      }).toOption
    }
    (
      ns.flatMap(unrouted).map(_._1).toSet,
      ns.flatMap(_.unroutedExcluded).toSet,
      ns.flatMap(_.unrouted).groupMapReduce(_._1)(_._2)(_ + _),
      ns.size
    )
  }

  test(
    "C5 item 1: backstop hit set on the REAL OpenAlex and Crossref samples is exactly the documented one"
  ) {
    val (oaHits, oaExcl, oaCounts, oaN) =
      scanFile(SourceType.OpenAlex, "openalex/openalex-works.real.jsonl")
    assertEquals(oaN, 5)
    // documented expected set (HADOOP.md, "Generic backstop"): no unrouted field
    assertEquals(oaHits, Set.empty[String])
    // R7-MINOR-1: the primary_location copy of a locations[] link is a conditional exclusion now
    // (it was consumed whether or not it was read)
    assertEquals(oaExcl, Set("keywords[].id", "primary_location.landing_page_url"))
    assertEquals(oaCounts.keySet, Set(UnroutedIdentifiers.Excluded))
    // 21 keyword IDs + 5 primary landing-page DOI URLs in 5 works
    assertEquals(oaCounts(UnroutedIdentifiers.Excluded), 26L)
    val (crHits, crExcl, crCounts, crN) =
      scanFile(SourceType.Crossref, "crossref/crossref-works.real.jsonl")
    assertEquals(crN, 5)
    assertEquals(crHits, Set.empty[String])
    assertEquals(crExcl, Set("member", "prefix", "isbn-type[].value"))
    assertEquals(crCounts, Map(UnroutedIdentifiers.Excluded -> 20L)) // 5 + 5 + 10
  }

  test("C5 item 1: backstop hit set on the Phase 4 fixtures (valid and malformed) is empty") {
    Vector(
      SourceType.OpenAlex -> "openalex/phase4/openalex-works-phase4.synthetic.jsonl",
      SourceType.OpenAlex -> "openalex/phase4/malformed/openalex-works-phase4.synthetic.malformed.jsonl",
      SourceType.OpenAlex -> "openalex/malformed/openalex-works.synthetic.malformed.jsonl",
      SourceType.Crossref -> "crossref/phase4/crossref-works-phase4.synthetic.jsonl",
      SourceType.Crossref -> "crossref/phase4/malformed/crossref-works-phase4.synthetic.malformed.jsonl",
      SourceType.Crossref -> "crossref/malformed/crossref-works.synthetic.malformed.jsonl"
    ).foreach { (s, rel) =>
      val (hits, excl, counts, _) = scanFile(s, rel)
      assertEquals(hits, Set.empty[String], rel)
      assertEquals(excl, Set.empty[String], rel)
      assertEquals(counts, Map.empty[String, Long], rel)
    }
  }

  test("C5 item 1: an injected unknown identifier member at depth 3 is reported and counted") {
    val o = oaBase
    o("extra") = ujson.Obj("deep" -> ujson.Obj("thing" -> Orcid1, "label" -> "not an id"))
    o("other") = ujson.Obj("x" -> ujson.Obj("grant_id" -> "G-1", "count" -> 3))
    o("abstract_inverted_index") = ujson.Obj("10.5555/in-abstract" -> ujson.Arr(0))
    val n = ok(oa(o))
    assertEquals(
      unrouted(n),
      Vector("extra.deep.thing" -> js(Orcid1), "other.x.grant_id" -> js("G-1"))
    )
    assertEquals(n.unrouted, Vector("KEY" -> 1L, "ORCID" -> 1L))
    assert(n.issues.filter(_.code == Unrouted).forall(_.message.startsWith("1 value(s) at ")))
    // Crossref, in a list at depth 3, numbers by key
    val c = crBase
    c("custom") = ujson.Arr(
      ujson.Obj("inner" -> ujson.Obj("ref" -> "https://doi.org/10.5555/x", "pmid" -> 12345))
    )
    val m = ok(cr(c))
    assertEquals(
      unrouted(m),
      Vector(
        "custom[].inner.pmid" -> js("12345"),
        "custom[].inner.ref" -> js("https://doi.org/10.5555/x")
      )
    )
    assertEquals(m.unrouted, Vector("DOI" -> 1L, "KEY" -> 1L))
  }

  test("C5 item 1: value shapes, identifier-like keys, exclusions and consumed fields") {
    assertEquals(UnroutedIdentifiers.valueKind("https://ror.org/021nxhr62"), Some("ROR"))
    assertEquals(
      UnroutedIdentifiers.valueKind("https://www.wikidata.org/wiki/Q1"),
      Some("WIKIDATA")
    )
    assertEquals(UnroutedIdentifiers.valueKind("https://openalex.org/P1"), Some("OPENALEX"))
    assertEquals(
      UnroutedIdentifiers.valueKind("https://pubmed.ncbi.nlm.nih.gov/1"),
      Some("RESOLVER_URL")
    )
    assertEquals(UnroutedIdentifiers.valueKind("2601.99021"), Some("ARXIV"))
    assertEquals(UnroutedIdentifiers.valueKind("1234-567X"), Some("ISSN"))
    assertEquals(UnroutedIdentifiers.valueKind("978-0-387-31439-6"), Some("ISBN"))
    assertEquals(UnroutedIdentifiers.valueKind("0-387-31439-1"), Some("ISBN"))
    Vector("application/pdf", "S12", "729-737", "https://link.springer.com/x", "2014", "")
      .foreach(v => assertEquals(UnroutedIdentifiers.valueKind(v), None, v))
    Vector("id", " ID ", "DOI", "issn_l", "funder_id", "alternative-id", "member", "prefix")
      .foreach(k => assert(UnroutedIdentifiers.idLikeKey(k), k))
    Vector("display_name", "id-type", "authenticated-orcid", "score", "URL")
      .foreach(k => assert(!UnroutedIdentifiers.idLikeKey(k), k))
    // an excluded pattern is counted under EXCLUDED, never reported; a consumed field is silent
    val c = crBase
    c("member") = "297"
    c("prefix") = "10.5555"
    c("page") = "1234-5678"
    c("URL") = "https://doi.org/10.5555/scholarchain-synthetic-c5"
    val m = ok(cr(c))
    assertEquals(unrouted(m), Vector.empty)
    assertEquals(m.unrouted, Vector(UnroutedIdentifiers.Excluded -> 3L))
    assertEquals(m.unroutedExcluded.toSet, Set("member", "prefix", "page"))
    // every exclusion has a reason
    UnroutedIdentifiers.Exclusions.values.flatten.foreach((p, r) => assert(r.strip().nonEmpty, p))
  }

  test("C5 item 1: bounded per record: 16 patterns, the rest in one `*` diagnostic, all counted") {
    val o = oaBase
    (0 until 20).foreach(i => o(f"zz$i%02d") = ujson.Obj("id" -> s"x$i"))
    val n = ok(oa(o))
    val u = n.issues.filter(_.code == Unrouted)
    assertEquals(u.size, UnroutedIdentifiers.MaxPatterns + 1)
    assertEquals(u.take(16).map(_.field), (0 until 16).map(i => f"zz$i%02d.id").toVector)
    assertEquals(u.last.field, UnroutedIdentifiers.OverflowField)
    assertEquals(u.last.rawValue, js("x16", "x17", "x18", "x19"))
    assert(u.last.message.startsWith("4 value(s) in 4 further field pattern(s)"), u.last.message)
    assertEquals(n.unrouted, Vector("KEY" -> 20L))
    // deterministic: member order does not change the result
    val shuffled = ujson.Obj.from(o.value.toVector.reverse)
    assertEquals(ok(oa(shuffled)).issues, n.issues)
  }

  test("C5 item 1: the job 2 counter bound with the backstop group stays under 120") {
    val np = NotPreservedCounters.all
    assertEquals(np.size, 34)
    val ur = UnroutedIdentifiers.counterNames
    assertEquals(ur.size, 22)
    assert((np ++ ur).forall(_.length <= NotPreservedCounters.MaxNameChars))
    // work order HP1 adds two reject codes (ORCID), the four ScholarChain.NonCanonicalId names
    // job 2 can write (OPENALEX and CROSSREF, doi and orcid) and the ScholarChain.Output counter
    // IDENTIFIER_OCCURRENCE_LINES (review R16 S4-2): 104 + 2 + 4 + 1, from the named lists
    val nc = scholarchain.hadoop.common.NonCanonicalIds.jobTwoNames
    assertEquals(nc.size, 4)
    val out = scholarchain.hadoop.jobs.SourceNormalizeJob.OutputCounters
    assertEquals(out.size, 5)
    assert(out.contains(scholarchain.hadoop.jobs.JobSupport.OccurrenceLines))
    val total = Counters.Required.size + RejectReasons.All.size + out.size + 2 +
      SourceDiagnosticCodes.All.size + np.size + ur.size + nc.size
    assertEquals(total, 111)
    val names = scholarchain.hadoop.jobs.SourceNormalizeJob.counterNames
    assertEquals(names.size, 111)
    assertEquals(names.distinct.size, names.size)
    assert(names.size <= 120)
  }

  // ---------------------------------------------------------------- item 2: R6-MAJOR-1 routing

  test("C5 item 2 (R6-MAJOR-1) OpenAlex: volume.id, best_oa_location, institutions[]") {
    val o = oaBase
    o("volume") = ujson.Obj("id" -> "https://openalex.org/W2138554385", "display_name" -> "V")
    o("best_oa_location") = ujson.Obj(
      "doi" -> "https://doi.org/10.5555/c5-oa",
      "id" -> "pmh:oai:x:1",
      "landing_page_url" -> "https://doi.org/10.5555/c5-oa",
      "source" -> ujson.Obj(
        "id" -> "https://openalex.org/S9",
        "issn_l" -> "1234-567X",
        "host_organization" -> "https://openalex.org/P5"
      )
    )
    o("authorships") = ujson.Arr(
      ujson.Obj(
        "raw_author_name" -> "Crafted Synthetic",
        "institutions" -> ujson.Arr(ujson.Obj("id" -> "https://openalex.org/I9"))
      )
    )
    o("institutions") = ujson.Arr(
      ujson.Obj(
        "id" -> "https://openalex.org/I9", // held by the mention
        "ror" -> "https://ror.org/00x",
        "lineage" -> ujson.Arr("https://openalex.org/I9", "https://openalex.org/I10")
      ),
      ujson.Obj("id" -> "https://openalex.org/I11")
    )
    val n = ok(oa(o))
    assertEquals(unrouted(n), Vector.empty)
    val np = n.issues.filter(i => i.code == Supported || i.code == Related)
    assertEquals(
      np.map(i => (i.code, i.field, i.rawValue)).toSet,
      Set(
        (Related, "volume.id", js("https://openalex.org/W2138554385")),
        (Supported, "best_oa_location.doi", js("https://doi.org/10.5555/c5-oa")),
        (Supported, "best_oa_location.source.id", js("https://openalex.org/S9")),
        (Supported, "institutions[].lineage[]", js("https://openalex.org/I10")),
        (Supported, "institutions[].id", js("https://openalex.org/I11"))
      )
    )
    assertEquals(
      n.notPreserved,
      Vector(
        NotPreservedCounters.Institutions -> 2L,
        "locations[].doi" -> 1L,
        "locations[].source.id" -> 1L,
        "volume.id" -> 1L
      ).sortBy(_._1)
    )
    n.notPreserved.foreach((p, _) =>
      assertNotEquals(NotPreservedCounters.name(SourceType.OpenAlex, p), "OPENALEX:OTHER", p)
    )
    assertEquals(
      unsupported(n).toSet,
      Set(
        ("best_oa_location.id", "pmh", "pmh:oai:x:1", Unsupp),
        ("best_oa_location.source.issn_l", "issn_l", "1234-567X", Unsupp),
        (
          "best_oa_location.source.host_organization",
          "host_organization",
          "https://openalex.org/P5",
          Unsupp
        ),
        ("institutions[0].ror", "ror", "https://ror.org/00x", Unsupp)
      )
    )
    // a non-object best_oa_location or volume is UNEXPECTED_SHAPE
    val bad = oaBase; bad("best_oa_location") = "x"; bad("volume") = ujson.Arr(1)
    assertEquals(
      ok(oa(bad)).issues.map(i => i.code -> i.field),
      Vector(
        SourceDiagnosticCodes.UnexpectedShape -> "best_oa_location",
        SourceDiagnosticCodes.UnexpectedShape -> "volume"
      )
    )
  }

  test(
    "C5 item 2 (R6-MAJOR-1) Crossref: update-policy, assertion, award, reference ISSN/ISBN, trials"
  ) {
    val c = crBase
    c("update-policy") = "https://doi.org/10.1007/springer_crossmark_policy"
    c("assertion") = ujson.Arr(
      ujson.Obj("name" -> "first_online", "value" -> "5 February 2016", "label" -> "First Online"),
      ujson.Obj(
        "name" -> "orcid",
        "value" -> Orcid1,
        "URL" -> "https://www.springer.com/policy",
        "explanation" -> ujson.Obj("URL" -> "https://ror.org/021nxhr62")
      )
    )
    c("funder") = ujson.Arr(
      ujson.Obj(
        "name" -> "F",
        "DOI" -> "10.13039/100000001",
        "award" -> ujson.Arr("R01-1", "R01-2")
      )
    )
    c("reference") = ujson.Arr(
      ujson.Obj(
        "key" -> "r1",
        "ISSN" -> "http://id.crossref.org/issn/1234-567X",
        "ISBN" -> "9780387314396"
      )
    )
    c("clinical-trial-number") = ujson.Arr(
      ujson.Obj(
        "clinical-trial-number" -> "NCT00000001",
        "registry" -> "10.18810/clinical-trials-gov",
        "type" -> "preResults"
      )
    )
    val n = ok(cr(c))
    assertEquals(unrouted(n), Vector.empty)
    assertEquals(
      n.notPreserved,
      Vector(
        NotPreservedCounters.Assertions -> 1L,
        NotPreservedCounters.ClinicalTrials -> 1L,
        "funder[].DOI" -> 1L,
        "update-policy" -> 1L
      ).sortBy(_._1)
    )
    n.notPreserved.foreach((p, _) =>
      assertNotEquals(NotPreservedCounters.name(SourceType.Crossref, p), "CROSSREF:OTHER", p)
    )
    assertEquals(
      unsupported(n).toSet,
      Set(
        ("assertion[1].explanation.URL", "URL", "https://ror.org/021nxhr62", Unsupp),
        (
          "clinical-trial-number[0].clinical-trial-number",
          "clinical-trial-number",
          "NCT00000001",
          Unsupp
        ),
        ("funder[0].award[0]", "award", "R01-1", Unsupp),
        ("funder[0].award[1]", "award", "R01-2", Unsupp),
        ("reference[0].ISBN", "ISBN", "9780387314396", Unsupp),
        ("reference[0].ISSN", "ISSN", "http://id.crossref.org/issn/1234-567X", Unsupp)
      )
    )
    // an update-policy that is not a DOI is INVALID_FOR_NAMESPACE (doi)
    val bad = crBase; bad("update-policy") = "https://www.elsevier.com/policy"
    val b = ok(cr(bad))
    assertEquals(
      b.unsupported.map(u => (u.fieldPath, u.reason, u.coreNamespace)),
      Vector(("update-policy", Invalid, Some("doi")))
    )
    assertEquals(unrouted(b), Vector.empty)
  }

  // ---------------------------------------------------------------- item 3: R6-MINOR-1

  private val Secret = "SECRET ABSTRACT TEXT"
  private def clean(s: String): Unit = {
    assert(!s.contains("SECRET"), s)
    assert(!s.toLowerCase(Locale.ROOT).contains("abstract"), s)
  }

  test("C5 item 3 (R6-MINOR-1): the MALFORMED_YEAR reason is abstract-stripped and bounded") {
    val o = oaBase
    o("publication_year") = ujson.Obj("abstract" -> Secret, "pad" -> ("p" * 300))
    val r = rejected(oa(o))
    assertEquals(r.reasonCode, RejectReasons.MalformedYear)
    clean(r.reason)
    assert(r.reason.length <= 80 + 40, r.reason)
    assert(r.reason.startsWith("year {\"pad\":\"ppp"), r.reason)
    val c = crBase
    c("issued") = ujson.Obj(
      "date-parts" -> ujson.Arr(ujson.Arr(ujson.Obj("Abstract" -> Secret, "y" -> 2020)))
    )
    val s = rejected(cr(c))
    assertEquals(s.reasonCode, RejectReasons.MalformedYear)
    clean(s.reason)
    assertEquals(s.reason, "year {\"y\":2020} is not an integer in 1000..9999")
    val d = crBase
    d("issued") = ujson.Obj("date-parts" -> ujson.Obj("abstract" -> Secret))
    clean(rejected(cr(d)).reason)
  }

  // ---------------------------------------------------------------- item 4: NIT-1

  test(
    "C5 item 4 (NIT-1): member keys with whitespace become path-segment-v1 segments, no SCHEMA_FAILURE"
  ) {
    val o = oaBase
    o("ids") = ujson.Obj("pm id" -> "123", "" -> "456", "a.b" -> "7")
    o("funders") = ujson.Arr(ujson.Obj(" doi" -> "10.13039/100000001", "funder id" -> "x"))
    o("awards") = ujson.Arr(ujson.Obj("award_id\t" -> "G1"))
    val n = ok(oa(o))
    assertEquals(
      unsupported(n),
      Vector(
        ("awards[0].award_id%09", "award_id\t", "G1", Unsupp),
        ("ids.", "ids", "456", Unsupp), // blank key: label = the holding field's name
        ("ids.a%2Eb", "a.b", "7", Unsupp),
        ("ids.pm%20id", "pm id", "123", Unsupp)
      )
    )
    assertEquals(
      n.issues.filter(_.code == Supported).map(_.field),
      Vector("funders[].%20doi")
    )
    // `funder id` is not an ID member; nothing is unrouted (its value is not identifier-shaped)
    assertEquals(unrouted(n), Vector.empty)
    n.unsupported.foreach(u => assert(!u.fieldPath.exists(Character.isWhitespace), u.fieldPath))
    val c = crBase
    c("relation") = ujson.Obj(
      "has preprint" -> ujson.Arr(ujson.Obj("id-type" -> "uri", "id" -> "https://x.org/1"))
    )
    assertEquals(
      unsupported(ok(cr(c))),
      Vector(("relation.has%20preprint[0].id", "uri", "https://x.org/1", Unsupp))
    )
  }

  test("C5 item 5 (NIT-2): cut folds Unicode case per character, as now documented") {
    // U+017F LATIN SMALL LETTER LONG S upper-cases to `S`, so `regionMatches(true, …)` matches it
    assertEquals(JsonExcerpt.cut("{\"DOI\": 1, abſtract: x"), "{\"DOI\": 1, ")
    assertEquals(JsonExcerpt.cut("{\"DOI\": 1, ABSTRACT: x"), "{\"DOI\": 1, ")
  }

  // ---------------------------------------------------------------- item 5: NIT-3

  test("C5 item 5 (NIT-3): a nested list in a Crossref affiliation id is UNEXPECTED_SHAPE") {
    val c = crBase
    c("author") = ujson.Arr(
      ujson.Obj(
        "family" -> "Synthetic",
        "affiliation" -> ujson.Arr(ujson.Obj("id" -> ujson.Arr(ujson.Arr("https://ror.org/00x"))))
      )
    )
    val n = ok(cr(c))
    assertEquals(
      n.issues.map(i => (i.code, i.field, i.rawValue)),
      Vector(
        (
          SourceDiagnosticCodes.UnexpectedShape,
          "author[0].affiliation[0].id[0]",
          """["https://ror.org/00x"]"""
        )
      )
    )
    assertEquals(n.unsupported, Vector.empty)
  }
}
