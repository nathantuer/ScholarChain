package scholarchain.hadoop

import java.nio.file.Files

import scholarchain.core.ids.AbstractRefs
import scholarchain.core.model.*
import scholarchain.hadoop.common.RejectReasons
import scholarchain.hadoop.source.{
  CrossrefNormalizer,
  JsonExcerpt,
  NormalizedWork,
  OpenAlexNormalizer,
  SourceDiagnosticCodes
}

/**
 * Unit tests of README Phase 4 job 2's normalizers (`openalex-works-v1`, `crossref-works-v1`) on
 * the SYNTHETIC Phase 4 fixtures and on small crafted records. No Hadoop job runs here.
 */
class SourceNormalizerSuite extends munit.FunSuite {

  private val runId = TestSupport.runId(2001L)
  private val snap = TestSupport.SyntheticSnapshot
  private val oaFile = "openalex/phase4/openalex-works-phase4.synthetic.jsonl"
  private val crFile = "crossref/phase4/crossref-works-phase4.synthetic.jsonl"
  private val oaBad = "openalex/phase4/malformed/openalex-works-phase4.synthetic.malformed.jsonl"
  private val crBad = "crossref/phase4/malformed/crossref-works-phase4.synthetic.malformed.jsonl"
  private def uri(rel: String) = TestSupport.sample(rel).toUri.toString
  private def lines(rel: String) =
    Files.readString(TestSupport.sample(rel)).split("\n").toVector.filter(_.nonEmpty)

  private def oa(i: Int): NormalizedWork =
    OpenAlexNormalizer
      .normalize(lines(oaFile)(i), uri(oaFile), snap, runId)
      .fold(r => fail(s"line ${i + 1}: $r"), identity)
  private def cr(i: Int): NormalizedWork =
    CrossrefNormalizer
      .normalize(lines(crFile)(i), uri(crFile), snap, runId)
      .fold(r => fail(s"line ${i + 1}: $r"), identity)

  private def unsupported(n: NormalizedWork) =
    n.unsupported.map(u => (u.fieldPath, u.rawNamespace, u.reason, u.coreNamespace))

  test("OpenAlex: every valid fixture line normalizes; IDs, provenance, mentions, entities") {
    (0 until 7).foreach(oa)
    val n = oa(0)
    val w = n.work
    assertEquals(w.sourceRecordId, "W99990000000001")
    assertEquals(w.workId, "w1:doi:10.5555/scholarchain-synthetic-p4-0003")
    assertEquals(w.doi, Some("10.5555/scholarchain-synthetic-p4-0003"))
    assertEquals(w.arxivId, None)
    assertEquals(w.year, Some(2024))
    assertEquals(w.provenance.sourceType, SourceType.OpenAlex)
    assertEquals(w.provenance.snapshot, snap)
    assertEquals(w.provenance.sourceRecordIds, Vector("W99990000000001"))
    assertEquals(w.provenance.runId, runId)
    assertEquals(w.authors.map(_.rawName).head, "Linkage Synthetic-First")
    assertEquals(w.authors.map(_.position), Vector(1, 2, 3))
    assertEquals(w.authors.head.orcid, Some("0000-0000-0001-1042"))
    assertEquals(
      w.authors.map(_.sourceAuthorIds),
      Vector(1, 2, 3).map(k => Vector(ExternalId("openalex", s"A9999000000000$k")))
    )
    assert(w.authors.forall(_.institutionIds == Vector("in1:openalex:I99990000000001")))
    assertEquals(n.institutions.map(_.institutionId), Vector("in1:openalex:I99990000000001"))
    assertEquals(n.institutions.head.provenance.sourceRecordIds, Vector("I99990000000001"))
    assertEquals(
      n.topics.map(t => (t.topicId, t.parentTopicId)),
      Vector("tp1:openalex:T999900001" -> None)
    )
    assertEquals(n.venues, Vector.empty)
    assertEquals(
      unsupported(n),
      Vector(
        ("ids.mag", "mag", UnsupportedIdentifierReason.UnsupportedNamespace, None),
        ("ids.pmid", "pmid", UnsupportedIdentifierReason.UnsupportedNamespace, None)
      )
    )
    assertEquals(n.unsupported.map(_.rawValue).head, "999900000001")
    // abstract: a reference to the field actually read, never the text
    val ref = w.abstractTextRef.get
    assertEquals(AbstractRefs.recordError(ref, SourceType.OpenAlex, "W99990000000001"), None)
    assert(ref.startsWith(uri(oaFile) + "#abstract-ref-v1;"), ref)
    assert(ref.endsWith("field=abstract_inverted_index"), ref)
    assert(!scholarchain.core.json.Json.canonicalLine(w).contains("SYNTHETIC ABSTRACT"))
    assertEquals(n.attributes.recordType, "article")
    assertEquals(n.attributes.url, Some("https://openalex.org/W99990000000001"))
    assertEquals(
      n.attributes.sourceWorkId,
      scholarchain.core.ids.StableIds
        .sourceWork(SourceType.OpenAlex, "W99990000000001")
        .toOption
        .get
    )
    // abstracts on lines 1, 3 and 6 only (sidecar abstract_records = 3)
    assertEquals((0 until 7).count(i => oa(i).work.abstractTextRef.isDefined), 3)
  }

  test("OpenAlex: no DOI gives w1:openalex; synthetic-only ids keys and pmcid are preserved") {
    val n = oa(4)
    assertEquals(n.work.workId, "w1:openalex:W99990000000005")
    assertEquals(n.work.doi, None)
    assertEquals(n.work.authors.head.sourceAuthorIds, Vector.empty)
    assertEquals(
      unsupported(n).map(_._1),
      Vector("ids.scholarchain_unknown_namespace", "ids.semantic_scholar_style")
    )
    assertEquals(n.unsupported.map(_.rawValue)(1), "CorpusId:999999999005")
    assertEquals(unsupported(oa(6)).map(_._1), Vector("ids.pmcid"))
    // the upper-case DOI of line 4 normalizes to the DOI of line 3: one work ID, two source records
    assertEquals(oa(2).work.workId, oa(3).work.workId)
    assertNotEquals(oa(2).attributes.sourceWorkId, oa(3).attributes.sourceWorkId)
  }

  private val oaBase = ujson.Obj(
    "id" -> "https://openalex.org/W77",
    "title" -> "Synthetic Crafted Title",
    "type" -> "article",
    "publication_year" -> 2020,
    "authorships" -> ujson.Arr(
      ujson.Obj(
        "raw_author_name" -> "Crafted Synthetic",
        "author" -> ujson.Obj(
          "id" -> "https://openalex.org/I5",
          "orcid" -> "https://orcid.org/0000-0000-0001-1010"
        ),
        "institutions" -> ujson.Arr(
          ujson.Obj(
            "id" -> "https://openalex.org/I9",
            "ror" -> "https://ror.org/00x",
            "country_code" -> "us"
          )
        )
      )
    ),
    "topics" -> ujson.Arr(
      ujson.Obj(
        "id" -> "https://openalex.org/T1",
        "display_name" -> "Crafted Topic",
        "subfield" -> ujson.Obj("id" -> "https://openalex.org/subfields/1702")
      )
    ),
    "primary_location" -> ujson.Obj(
      "landing_page_url" -> "https://example.org/landing",
      "source" -> ujson.Obj(
        "id" -> "https://openalex.org/S3",
        "display_name" -> "Crafted Journal",
        "type" -> "journal",
        "issn_l" -> "0000-0000"
      )
    ),
    "updated_date" -> "2026-02-30T00:00:00"
  )

  test("OpenAlex: invalid ORCID keeps the work; wrong entity letters, ror, ISSN, hierarchy IDs") {
    val n = OpenAlexNormalizer
      .normalize(ujson.write(oaBase), uri(oaFile), snap, runId)
      .fold(r => fail(r.toString), identity)
    val m = n.work.authors.head
    assertEquals(m.orcid, None)
    assertEquals(m.sourceAuthorIds, Vector.empty)
    assertEquals(m.institutionIds, Vector("in1:openalex:I9"))
    assertEquals(n.institutions, Vector.empty) // no display_name: ID kept, no record
    assertEquals(n.work.venueId, Some("vn1:openalex:S3"))
    assertEquals(
      n.venues.map(v => (v.venueId, v.name, v.venueType)),
      Vector(("vn1:openalex:S3", "Crafted Journal", VenueType.Journal))
    )
    assertEquals(n.attributes.links, Vector("https://example.org/landing"))
    assertEquals(n.attributes.venueText, Some("Crafted Journal"))
    assertEquals(n.attributes.sourceModified, None)
    assertEquals(
      unsupported(n),
      Vector(
        (
          "authorships[0].author.orcid",
          "orcid",
          UnsupportedIdentifierReason.InvalidForNamespace,
          Some("orcid")
        ),
        (
          "authorships[0].institutions[0].ror",
          "ror",
          UnsupportedIdentifierReason.UnsupportedNamespace,
          None
        ),
        (
          "primary_location.source.issn_l",
          "issn_l",
          UnsupportedIdentifierReason.UnsupportedNamespace,
          None
        ),
        (
          "topics[0].subfield.id",
          "id", // no source label: the field name (CONTRACTS.md section 5.6, R5-MINOR-3)
          UnsupportedIdentifierReason.UnsupportedNamespace,
          None
        )
      )
    )
    assertEquals(
      n.issues.map(i => (i.code, i.field)).toSet,
      Set(
        (SourceDiagnosticCodes.WrongEntityLetter, "authorships[0].author.id"),
        (SourceDiagnosticCodes.InvalidCountryCode, "authorships[0].institutions[0].country_code"),
        (SourceDiagnosticCodes.EntityWithoutName, "authorships[0].institutions[0].display_name"),
        (SourceDiagnosticCodes.MalformedSourceDate, "updated_date")
      )
    )
  }

  test("OpenAlex: six malformed fixture cases are rejected, one reason each; line 7 is kept") {
    val rs = lines(oaBad).map(OpenAlexNormalizer.normalize(_, uri(oaBad), snap, runId))
    assertEquals(
      rs.map(_.left.toOption.map(_.reasonCode)),
      Vector(
        Some(RejectReasons.MalformedJson), // truncated JSON
        Some(RejectReasons.NotAnObject), // not an object
        Some(RejectReasons.MissingKey), // missing id
        Some(RejectReasons.MalformedDoi), // malformed doi (not 10.)
        Some(RejectReasons.MalformedAuthors), // authorships not a list
        Some(RejectReasons.EmptyAuthor), // the invalid-ORCID case also has an author without a name
        None // DS1 R4-MINOR-4: only an invalid author ORCID, so the work is kept
      )
    )
    assertEquals(rs(3).left.toOption.get.recordId, Some("W99990000000904"))
    // R4-MINOR-4 keep-the-work path on the fixture: the ORCID is dropped and reported
    val kept = rs(6).fold(r => fail(r.toString), identity)
    assertEquals(kept.work.sourceRecordId, "W99990000000907")
    assertEquals(kept.work.workId, "w1:doi:10.5555/scholarchain-synthetic-p4-0907")
    assertEquals(kept.work.authors.map(_.orcid), Vector(None))
    assertEquals(
      unsupported(kept),
      Vector(
        (
          "authorships[0].author.orcid",
          "orcid",
          UnsupportedIdentifierReason.InvalidForNamespace,
          Some("orcid")
        )
      )
    )
    assertEquals(kept.unsupported.map(_.rawValue), Vector("https://orcid.org/0000-0000-0001-1010"))
    // R12-NIT-2: the kept work has no other defect (no diagnostic, nothing left out, no backstop hit)
    assertEquals(kept.issues, Vector.empty)
    assertEquals(kept.notPreserved, Vector.empty)
    assertEquals(kept.unrouted, Vector.empty)
  }

  test("Crossref: valid fixture lines; DOI key, raw names, abstract ref, venue text") {
    (0 until 7).foreach(cr)
    val n = cr(0)
    val w = n.work
    assertEquals(w.sourceRecordId, "10.5555/scholarchain-synthetic-p4-0003")
    assertEquals(w.workId, "w1:doi:10.5555/scholarchain-synthetic-p4-0003")
    assertEquals(
      w.authors.map(_.rawName),
      Vector("Linkage Synthetic-First", "Linkage Synthetic-Second", "Linkage Synthetic-Third")
    )
    assertEquals(w.authors.head.orcid, Some("0000-0000-0001-1042"))
    assertEquals(w.year, Some(2024))
    assertEquals(w.venueId, None)
    assertEquals(n.attributes.venueText, Some("Synthetic Conference Proceedings"))
    assertEquals(n.attributes.recordType, "proceedings-article")
    assertEquals(n.attributes.url, Some("https://doi.org/10.5555/scholarchain-synthetic-p4-0003"))
    assert(w.abstractTextRef.get.endsWith(";field=abstract"), w.abstractTextRef.get)
    assertEquals((0 until 7).count(i => cr(i).work.abstractTextRef.isDefined), 3)
    // the upper-case DOI of line 6 has the lower-case key of line 5
    assertEquals(cr(5).work.sourceRecordId, cr(4).work.sourceRecordId)
    // JATS-style markup and &amp; in the title (fixture note, CONTRACTS.md section 2.2)
    assertEquals(cr(6).work.normalizedTitle, "on h2o synthetic x2 graphs")
  }

  test(
    "Crossref: alternative-id and relation uri preserved; relation arXiv never becomes arxivId"
  ) {
    val n = cr(3)
    assertEquals(n.work.arxivId, None)
    assertEquals(
      unsupported(n),
      Vector(
        (
          "alternative-id[0]",
          "alternative-id",
          UnsupportedIdentifierReason.UnsupportedNamespace,
          None
        ),
        (
          "alternative-id[1]",
          "alternative-id",
          UnsupportedIdentifierReason.UnsupportedNamespace,
          None
        ),
        (
          "relation.is-supplemented-by[0].id",
          "uri",
          UnsupportedIdentifierReason.UnsupportedNamespace,
          None
        )
      )
    )
    assertEquals(n.unsupported.head.rawValue, "CorpusId:999999999021")
    // C3 (R4-MAJOR-1), changed by design: one diagnostic per record and field pattern, so the
    // field is the pattern `relation.has-preprint[].id` (was the path `...[0].id`); counted under
    // `relation.*[].id`
    assertEquals(
      n.issues.map(i => (i.code, i.field, i.rawValue)),
      Vector(
        (
          SourceDiagnosticCodes.RelatedWorkIdNotPreserved,
          "relation.has-preprint[].id",
          "[\"2601.99021\"]"
        )
      )
    )
    assertEquals(n.notPreserved, Vector(CrossrefNormalizer.RelationCounted -> 1L))
  }

  test("Crossref: rawName composition crossref-raw-name-v1") {
    def name(o: ujson.Obj) = CrossrefNormalizer.rawName(o)
    assertEquals(
      name(ujson.Obj("name" -> "Synthetic Consortium", "family" -> "X")),
      Some("Synthetic Consortium")
    )
    assertEquals(
      name(ujson.Obj("given" -> " Ada ", "family" -> "Synthetic ")),
      Some("Ada Synthetic")
    )
    assertEquals(name(ujson.Obj("family" -> "Synthetic")), Some("Synthetic"))
    assertEquals(name(ujson.Obj("given" -> "Only-Given")), None)
    assertEquals(name(ujson.Obj("given" -> "A", "family" -> "  ")), None)
  }

  test("Crossref: seven malformed fixture cases are rejected, one reason each; line 8 is kept") {
    val rs = lines(crBad).map(CrossrefNormalizer.normalize(_, uri(crBad), snap, runId))
    assertEquals(
      rs.map(_.left.toOption.map(_.reasonCode)),
      Vector(
        Some(RejectReasons.MalformedJson), // truncated JSON
        Some(RejectReasons.MissingKey), // missing DOI
        Some(RejectReasons.MalformedKey), // DOI with a space
        Some(RejectReasons.MalformedAuthors), // author not a list
        Some(RejectReasons.EmptyAuthor), // author without family or name
        Some(RejectReasons.MissingTitle), // the invalid-ORCID case also has no title
        Some(RejectReasons.MalformedTitle), // title not a list
        None // DS1 R4-MINOR-4: only an invalid author ORCID, so the work is kept
      )
    )
    // R4-MINOR-4 keep-the-work path on the fixture: the ORCID is dropped and reported
    val kept = rs(7).fold(r => fail(r.toString), identity)
    assertEquals(kept.work.sourceRecordId, "10.5555/scholarchain-synthetic-p4-0918")
    assertEquals(kept.work.workId, "w1:doi:10.5555/scholarchain-synthetic-p4-0918")
    assertEquals(kept.work.authors.map(_.orcid), Vector(None))
    assertEquals(
      unsupported(kept),
      Vector(
        ("author[0].ORCID", "ORCID", UnsupportedIdentifierReason.InvalidForNamespace, Some("orcid"))
      )
    )
    assertEquals(kept.unsupported.map(_.rawValue), Vector("https://orcid.org/0000-0000-0001-1010"))
    // R12-NIT-2: the kept work has no other defect (no diagnostic, nothing left out, no backstop hit)
    assertEquals(kept.issues, Vector.empty)
    assertEquals(kept.notPreserved, Vector.empty)
    assertEquals(kept.unrouted, Vector.empty)
  }

  test("Crossref: an invalid author ORCID keeps the work and is preserved") {
    val o = ujson.Obj(
      "DOI" -> "10.5555/SCHOLARCHAIN-SYNTHETIC-CRAFTED",
      "type" -> "journal-article",
      "title" -> ujson.Arr("Synthetic Crafted"),
      "author" -> ujson.Arr(
        ujson.Obj("family" -> "Bad", "ORCID" -> "https://orcid.org/0000-0000-0001-1010")
      ),
      "ISSN" -> ujson.Arr("0000-0000")
    )
    val n = CrossrefNormalizer
      .normalize(ujson.write(o), uri(crFile), snap, runId)
      .fold(r => fail(r.toString), identity)
    assertEquals(n.work.sourceRecordId, "10.5555/scholarchain-synthetic-crafted")
    assertEquals(n.work.authors.head.orcid, None)
    assertEquals(
      unsupported(n),
      Vector(
        ("ISSN[0]", "ISSN", UnsupportedIdentifierReason.UnsupportedNamespace, None),
        ("author[0].ORCID", "ORCID", UnsupportedIdentifierReason.InvalidForNamespace, Some("orcid"))
      )
    )
  }

  test("reject excerpts never contain abstract text") {
    (lines(oaFile) ++ lines(crFile)).foreach { l =>
      val (ex, _) = JsonExcerpt.of(l)
      assert(!ex.contains("SYNTHETIC ABSTRACT") && !ex.contains("placeholder"), ex)
    }
    val (cut, _) =
      JsonExcerpt.of("{\"DOI\": \"10.5555/x\", \"abstract\": \"SYNTHETIC ABSTRACT words")
    assertEquals(cut, "{\"DOI\": \"10.5555/x\", \"")
  }
}
