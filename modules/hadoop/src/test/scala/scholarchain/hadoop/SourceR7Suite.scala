package scholarchain.hadoop

import scholarchain.core.model.*
import scholarchain.hadoop.common.FieldDiagnostic
import scholarchain.hadoop.source.{
  CrossrefNormalizer,
  JsonExcerpt,
  NormalizedWork,
  OpenAlexNormalizer,
  SourceDiagnosticCodes,
  SourceReject,
  UnroutedIdentifiers
}

/**
 * Work order PD1 item 0: the README job 2 cleanups of review R7 (MINOR-1, the hadoop side of
 * MINOR-2, NIT-1 to NIT-6), as unit tests of the normalizers and the generic backstop.
 */
class SourceR7Suite extends munit.FunSuite {

  private val runId = TestSupport.runId(2701L)
  private val snap = TestSupport.SyntheticSnapshot
  private val inUri = "file:///synthetic/r7/input.jsonl"

  private def oa(o: ujson.Value): Either[SourceReject, NormalizedWork] =
    OpenAlexNormalizer.normalize(ujson.write(o), inUri, snap, runId)
  private def cr(o: ujson.Value): Either[SourceReject, NormalizedWork] =
    CrossrefNormalizer.normalize(ujson.write(o), inUri, snap, runId)
  private def ok(e: Either[SourceReject, NormalizedWork]): NormalizedWork =
    e.fold(r => fail(r.toString), identity)

  private val Unrouted = SourceDiagnosticCodes.UnroutedIdentifierField
  private def unrouted(n: NormalizedWork) =
    n.issues.filter(_.code == Unrouted).map(i => i.field -> i.rawValue)
  private def js(vs: String*): String = ujson.write(ujson.Arr.from(vs.map(ujson.Str(_))))
  private val Doi1 = "https://doi.org/10.5555/r7-other"
  private val Orcid1 = "https://orcid.org/0000-0002-1825-0097"

  private def oaBase: ujson.Obj = ujson.Obj(
    "id" -> "https://openalex.org/W78",
    "doi" -> "https://doi.org/10.5555/r7-own",
    "title" -> "Synthetic Crafted Title",
    "type" -> "article",
    "publication_year" -> 2020
  )

  private def crBase: ujson.Obj = ujson.Obj(
    "DOI" -> "10.5555/scholarchain-synthetic-r7",
    "type" -> "journal-article",
    "title" -> ujson.Arr("Synthetic Crafted")
  )

  // ------------------------------------------------------------------------------- MINOR-1

  test("R7-MINOR-1: primary_location links are consumed only when they are read; else excluded") {
    // locations is a list: links are read there, so the primary copies are a documented exclusion
    val o = oaBase
    o("primary_location") = ujson.Obj("landing_page_url" -> Doi1, "pdf_url" -> Doi1)
    o("locations") = ujson.Arr(ujson.Obj("landing_page_url" -> "https://example.org/a"))
    val n = ok(oa(o))
    assertEquals(unrouted(n), Vector.empty)
    assertEquals(n.unrouted, Vector(UnroutedIdentifiers.Excluded -> 2L))
    assertEquals(
      n.unroutedExcluded.toSet,
      Set("primary_location.landing_page_url", "primary_location.pdf_url")
    )
    // no locations list: the primary links are read (consumed, silent, not excluded)
    val p = oaBase
    p("primary_location") = ujson.Obj("landing_page_url" -> Doi1)
    val m = ok(oa(p))
    assertEquals(unrouted(m), Vector.empty)
    assertEquals(m.unrouted, Vector.empty)
    assertEquals(m.attributes.links, Vector(Doi1))
  }

  test("R7-MINOR-1: display_name is consumed only without a title; else a documented exclusion") {
    val o = oaBase
    o("display_name") = Doi1
    val n = ok(oa(o))
    assertEquals(unrouted(n), Vector.empty)
    assertEquals(n.unroutedExcluded, Vector("display_name"))
    assertEquals(n.unrouted, Vector(UnroutedIdentifiers.Excluded -> 1L))
    // without title text, display_name is the title (read, silent)
    val p = oaBase
    p.value.remove("title")
    p("display_name") = "Synthetic Display Title"
    val m = ok(oa(p))
    assertEquals(m.work.title, "Synthetic Display Title")
    assertEquals(m.unrouted, Vector.empty)
  }

  test("R7-MINOR-1: an object-valued title or updated_date is walked, not consumed") {
    val o = oaBase
    o("title") = ujson.Obj("orcid_like" -> Orcid1)
    o("display_name") = "Synthetic Display Title"
    o("updated_date") = ujson.Obj("doi" -> Doi1)
    val n = ok(oa(o))
    assertEquals(
      unrouted(n),
      Vector("title.orcid_like" -> js(Orcid1), "updated_date.doi" -> js(Doi1))
    )
  }

  test("R7-MINOR-1: Crossref published is consumed only when it gives the year; else excluded") {
    val c = crBase
    c("issued") = ujson.Obj("date-parts" -> ujson.Arr(ujson.Arr(2020)))
    c("published") = ujson.Obj("date-parts" -> ujson.Arr(ujson.Arr(2019)), "ref" -> Doi1)
    val n = ok(cr(c))
    assertEquals(n.work.year, Some(2020))
    assertEquals(unrouted(n), Vector.empty)
    assertEquals(n.unroutedExcluded, Vector("published.ref"))
    // issued without date-parts: published gives the year and is consumed
    val d = crBase
    d("published") = ujson.Obj("date-parts" -> ujson.Arr(ujson.Arr(2019)), "ref" -> Doi1)
    val m = ok(cr(d))
    assertEquals(m.work.year, Some(2019))
    assertEquals(m.unrouted, Vector.empty)
    // a Crossref title element that is an object is walked (title[] reads text only)
    val e = crBase
    e("title") = ujson.Arr("Synthetic Crafted", ujson.Obj("doi" -> Doi1))
    assertEquals(unrouted(ok(cr(e))), Vector("title[].doi" -> js(Doi1)))
  }

  // ------------------------------------------------------------------------------- MINOR-2

  test("R7-MINOR-2: grants are reported when funders and awards are absent; else excluded") {
    val o = oaBase
    o("grants") = ujson.Arr(
      ujson.Obj("funder" -> "https://openalex.org/F4320332161", "award_id" -> "G-7")
    )
    val n = ok(oa(o))
    assertEquals(
      unrouted(n),
      Vector(
        "grants[].award_id" -> js("G-7"),
        "grants[].funder" -> js("https://openalex.org/F4320332161")
      )
    )
    assertEquals(n.unroutedExcluded, Vector.empty)
    // with a non-empty funders list, grants is the documented legacy alias (excluded)
    val p = ujson.Obj.from(o.value.toSeq)
    p("funders") = ujson.Arr(ujson.Obj("display_name" -> "Synthetic Funder"))
    val m = ok(oa(p))
    assertEquals(unrouted(m), Vector.empty)
    assertEquals(m.unroutedExcluded.toSet, Set("grants[].award_id", "grants[].funder"))
    // an empty funders list does not make grants an alias
    val q = ujson.Obj.from(o.value.toSeq)
    q("funders") = ujson.Arr()
    assertEquals(unrouted(ok(oa(q))).map(_._1), Vector("grants[].award_id", "grants[].funder"))
  }

  // ------------------------------------------------------------------------------- NITs

  test("R7-NIT-1: a whitespace-only ids key gets rawNamespace ids (the holding field)") {
    val o = oaBase
    o("ids") = ujson.Obj(" " -> "abc-1", "" -> "abc-2")
    val n = ok(oa(o))
    val us = n.unsupported.map(u => (u.fieldPath, u.rawNamespace, u.rawValue))
    assertEquals(us, Vector(("ids.", "ids", "abc-2"), ("ids.%20", "ids", "abc-1")))
  }

  test("R7-NIT-2: a year range is not ISSN-shaped; an ISSN still is") {
    assertEquals(UnroutedIdentifiers.valueKind("2019-2020"), None)
    assertEquals(UnroutedIdentifiers.valueKind("1999-1999"), None)
    assertEquals(UnroutedIdentifiers.valueKind("1234-567X"), Some("ISSN"))
    assertEquals(UnroutedIdentifiers.valueKind("2020-2019"), Some("ISSN")) // not a range
    assertEquals(UnroutedIdentifiers.valueKind("0028-0836"), Some("ISSN"))
    val o = oaBase
    o("extra") = ujson.Obj("years" -> "2019-2020")
    assertEquals(unrouted(ok(oa(o))), Vector.empty)
    // Crossref assertion: a year range is not an identifier (no unsupported identifier)
    val c = crBase
    c("assertion") = ujson.Arr(ujson.Obj("value" -> "2019-2020"))
    assertEquals(ok(cr(c)).unsupported, Vector.empty)
  }

  test("R7-NIT-3: a DOI in award, reference ISSN/ISBN or trial number is routed, not unsupported") {
    val c = crBase
    c("funder") = ujson.Arr(ujson.Obj("award" -> ujson.Arr("10.5555/award-doi", "R01-9")))
    c("reference") =
      ujson.Arr(ujson.Obj("ISSN" -> "10.5555/ref-doi", "ISBN" -> "978-0-387-31439-6"))
    c("clinical-trial-number") =
      ujson.Arr(ujson.Obj("clinical-trial-number" -> "10.5555/trial-doi"))
    val n = ok(cr(c))
    assertEquals(
      n.unsupported.map(u => (u.fieldPath, u.rawNamespace, u.rawValue, u.reason)),
      Vector(
        (
          "funder[0].award[1]",
          "award",
          "R01-9",
          UnsupportedIdentifierReason.UnsupportedNamespace
        ),
        (
          "reference[0].ISBN",
          "ISBN",
          "978-0-387-31439-6",
          UnsupportedIdentifierReason.UnsupportedNamespace
        )
      )
    )
    val diag = n.issues.map(i => (i.code, i.field, i.rawValue)).toSet
    assert(
      diag.contains(
        (SourceDiagnosticCodes.SupportedIdNotPreserved, "funder[].award[]", js("10.5555/award-doi"))
      ),
      diag.toString
    )
    assert(
      diag.contains(
        (SourceDiagnosticCodes.RelatedWorkIdNotPreserved, "reference[].ISSN", js("10.5555/ref-doi"))
      ),
      diag.toString
    )
    assert(
      diag.contains(
        (
          SourceDiagnosticCodes.SupportedIdNotPreserved,
          "clinical-trial-number[].clinical-trial-number",
          js("10.5555/trial-doi")
        )
      ),
      diag.toString
    )
    assertEquals(
      n.notPreserved.toMap,
      Map("funder[].DOI" -> 1L, "reference[].DOI" -> 1L, "clinical-trial-number[].*" -> 1L)
    )
  }

  test("R7-NIT-4: pathological nesting is bounded: no stack overflow, reported, excerpt bounded") {
    val depth = 100000
    val deep = "[" * depth + "\"" + Orcid1 + "\"" + "]" * depth
    val line = ujson.write(oaBase).dropRight(1) + ",\"deep\":" + deep + "}"
    val n =
      OpenAlexNormalizer.normalize(line, inUri, snap, runId).fold(r => fail(r.toString), x => x)
    val shapes = n.issues.filter(_.code == SourceDiagnosticCodes.UnexpectedShape)
    assertEquals(shapes.size, 1)
    assertEquals(shapes.head.rawValue, JsonExcerpt.DeepMarker)
    assert(shapes.head.field.startsWith("deep[0][0]"))
    assertEquals(shapes.head.field.count(_ == '['), JsonExcerpt.MaxDepth - 1)
    assertEquals(unrouted(n), Vector.empty)
    // the excerpt of the same line renders without overflow and stays bounded
    val (ex, cut) = JsonExcerpt.of(line)
    assert(cut)
    assert(ex.length <= 240)
    // strip bounds the depth of what it returns
    def depthOf(v: ujson.Value): Int = v match {
      case ujson.Arr(xs) => 1 + xs.map(depthOf).maxOption.getOrElse(0)
      case _ => 0
    }
    assertEquals(
      depthOf(JsonExcerpt.strip(ujson.read("[" * 300 + "]" * 300))),
      JsonExcerpt.MaxDepth + 1
    )
  }

  test("R7-NIT-5: an identifier under a nested abstract key is not scanned (documented residual)") {
    val o = oaBase
    o("extra") = ujson.Obj("Abstract" -> ujson.Obj("doi" -> Doi1))
    val n = ok(oa(o))
    assertEquals(unrouted(n), Vector.empty)
    assertEquals(n.unrouted, Vector.empty)
  }

  test("R7-NIT-6: the field diagnostic message is capped at 1000 characters") {
    val o = oaBase
    (0 until 30).foreach(i => o(f"k$i%02d" + "x" * 300) = ujson.Obj("id" -> s"v$i"))
    val n = ok(oa(o))
    val star = n.issues.find(_.field == UnroutedIdentifiers.OverflowField).get
    assert(star.message.length > FieldDiagnostic.MaxMessageChars, star.message.length.toString)
    val b = FieldDiagnostic.boundedMessage(star.message)
    assertEquals(b.length, FieldDiagnostic.MaxMessageChars + 3)
    assert(b.endsWith("..."))
    assertEquals(FieldDiagnostic.boundedMessage("short"), "short")
  }

  test("R8-MINOR-5: both diagnostic-writing jobs apply the message and value bounds") {
    val o = oaBase
    (0 until 30).foreach(i => o(f"k$i%02d" + "x" * 300) = ujson.Obj("id" -> s"v$i"))
    val star = ok(oa(o)).issues.find(_.field == UnroutedIdentifiers.OverflowField).get
    assert(star.message.length > FieldDiagnostic.MaxMessageChars)
    def parsed(line: String): FieldDiagnostic =
      scholarchain.core.json.Json.parse[FieldDiagnostic](line).fold(m => fail(m), identity)
    val s = parsed(
      scholarchain.hadoop.jobs.SourceNormalizeJob.diagnosticLine(
        star,
        SourceType.OpenAlex,
        snap,
        runId,
        inUri,
        "line-offset=0",
        "W78"
      )
    )
    assertEquals(s.message, FieldDiagnostic.boundedMessage(star.message))
    assertEquals(s.message.length, FieldDiagnostic.MaxMessageChars + 3)
    assertEquals((s.job, s.source), ("source-normalize", "OPENALEX"))
    val issue = scholarchain.hadoop.dblp.DblpFieldIssue(
      "INVALID_ATTRIBUTE",
      "ee[0]",
      "v" * 1500,
      "m" * 5000
    )
    val d = parsed(
      scholarchain.hadoop.jobs.DblpExtractJob
        .diagnosticLine(issue, snap, runId, inUri, "byte-offset=0", "journals/x/y")
    )
    assertEquals(d.message, "m" * FieldDiagnostic.MaxMessageChars + "...")
    assertEquals((d.rawValue.length, d.rawValueTruncated), (FieldDiagnostic.MaxValueChars, true))
    assertEquals((d.job, d.source, d.recordId), ("dblp-extract", "DBLP", "journals/x/y"))
  }

  test("R8-NIT-2: with an empty locations list the primary_location links are reported") {
    val o = oaBase
    o("primary_location") = ujson.Obj("landing_page_url" -> Doi1, "pdf_url" -> Doi1)
    o("locations") = ujson.Arr()
    val n = ok(oa(o))
    // not read (locations is a list) and not a copy (the list is empty): walked and reported
    assertEquals(
      unrouted(n).map(_._1).toSet,
      Set("primary_location.landing_page_url", "primary_location.pdf_url")
    )
    assertEquals(n.unroutedExcluded, Vector.empty)
    assertEquals(n.attributes.links, Vector.empty)
  }
}
