package scholarchain.core

import scholarchain.core.ids.{Namespace, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, RecordKeys}
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, ValidationError}
import scholarchain.core.validation.Validators.given

/**
 * D1 item (b), approved 2026-11-12: `PersonRecord`, ORCID only in v1, F1 (`src1:orcid:`) deferred
 * (CONTRACTS.md sections 5.9 and 7.1). Values are synthetic (personal-data note).
 */
class PersonRecordSuite extends munit.FunSuite {

  private val P = Phase4Samples.personRecord
  private val W = P.claimedWorks.head
  private val neg = Contracts.Dir + "negative/"

  private def errs(p: PersonRecord): Vector[String] = Validation.errors(p).map(_.toString)
  private def assertError(p: PersonRecord, path: String, text: String)(using
      munit.Location
  ): Unit = {
    val es = Validation.errors(p)
    assert(es.exists(e => e.path == path && e.message.contains(text)), es.mkString("\n"))
  }
  private def withWork(w: ClaimedWork): PersonRecord = P.copy(claimedWorks = Vector(w))

  test("the frozen example validates and is keyed by the ORCID iD") {
    assertEquals(errs(P), Vector.empty)
    assertEquals(RecordKeys.personRecord(P), Samples.Orcid)
    assertEquals(P.provenance.sourceType, SourceType.Orcid)
  }

  test("JSON: round trip; nullable names, title and year are required keys") {
    assertEquals(Json.parse[PersonRecord](Json.compact(P)), Right(P))
    assertEquals(Json.parse[PersonRecord](Json.canonicalLine(P)), Right(P))
    val minimal = P.copy(
      givenNames = None,
      familyName = None,
      employmentOrganizations = Vector.empty,
      claimedWorks = Vector(ClaimedWork(None, None, Vector.empty, Vector.empty))
    )
    assertEquals(errs(minimal), Vector.empty)
    assertEquals(Json.parse[PersonRecord](Json.compact(minimal)), Right(minimal))
    val js = ujson.read(Json.compact(minimal))
    js("claimedWorks")(0).obj.remove("title")
    val r = Json.parse[PersonRecord](ujson.write(js))
    assert(r.left.exists(_.contains("title")), r)
  }

  test("personal data: names and employers only; no biography, email, address or keywords") {
    val fields = P.productElementNames.toVector ++ W.productElementNames.toVector
    Vector("biography", "email", "address", "keyword", "url", "phone", "country")
      .foreach(w =>
        assert(!fields.exists(_.toLowerCase(java.util.Locale.ROOT).contains(w)), s"$w: $fields")
      )
  }

  test("source: ORCID only in v1") {
    Vector(SourceType.Dblp, SourceType.OpenAlex, SourceType.Crossref, SourceType.ScholarChain)
      .foreach(s =>
        assertError(
          P.copy(source = s),
          "$.source",
          s"person records support source ORCID only in v1, got ${s.wire}"
        )
      )
  }

  test("sourceRecordId: a valid ORCID iD in normal form") {
    assertError(P.copy(sourceRecordId = "0000-0002-1825-0098"), "$.sourceRecordId", "check")
    assertError(
      P.copy(sourceRecordId = "https://orcid.org/0000-0002-1825-0097"),
      "$.sourceRecordId",
      "not in normalized form (expected '0000-0002-1825-0097')"
    )
  }

  test("names: given and family names non-blank when present; normalizedName is name-norm-v1") {
    assertError(P.copy(givenNames = Some(" ")), "$.givenNames", "must not be blank")
    assertError(P.copy(familyName = Some("")), "$.familyName", "must not be blank")
    assertError(P.copy(rawName = "  "), "$.rawName", "must not be blank")
    // R11b-1 MINOR-C: not blank to `strip` (U+00A0 and U+202F are not Java whitespace), but
    // name-norm-v1 maps both to spaces and strips them, so the name normalizes to empty.
    assertEquals(
      Validation.errors(P.copy(rawName = "  ")),
      Vector(
        ValidationError("$.rawName", "name '  ' normalizes to the empty string")
      )
    )
    assertError(
      P.copy(normalizedName = "Josiah Carberry"),
      "$.normalizedName",
      "must be name-norm-v1 of rawName (expected 'josiah carberry')"
    )
    val spaced = P.copy(rawName = "Josiah  CARBERRY 0001", normalizedName = "josiah carberry 0001")
    assertEquals(errs(spaced), Vector.empty)
  }

  test("employment organizations: names, non-blank, document order kept") {
    val orgs = Vector("Example University", "Another Example Institute", "Example University")
    assertEquals(errs(P.copy(employmentOrganizations = orgs)), Vector.empty)
    assertError(
      P.copy(employmentOrganizations = Vector("Example University", " ")),
      "$.employmentOrganizations[1]",
      "must not be blank"
    )
  }

  test("claimed works: non-work-namespace IDs live on the person record, never as occurrences") {
    // R11-MINOR-1 (CD2): ClaimedWork.externalIds accept any core section 2 namespace in normal
    // form, so a claimed ID in orcid, dblp-pid or openalex with a letter other than W (here A and,
    // per R13a-NIT-1, I) has a valid home.
    val nonWork = Vector(
      ExternalId("orcid", "0000-0002-1694-233X"),
      ExternalId("dblp-pid", Samples.DblpPid),
      ExternalId("openalex", "A1000000001"),
      ExternalId("openalex", "I1000000001")
    )
    val p =
      withWork(W.copy(externalIds = nonWork, relationships = Vector.fill(nonWork.size)("self")))
    assertEquals(errs(p), Vector.empty)
    assertEquals(Json.parse[PersonRecord](Json.compact(p)), Right(p))
    // The occurrence rule is unchanged: none of them is a valid CLAIMED_WORK_ID or
    // RELATED_WORK_ID occurrence (work namespaces only, openalex W).
    val claimed = Phase4Samples.exactIdentifierOccurrence.copy(
      relation = IdentifierRelation.ClaimedWorkId,
      source = SourceType.Orcid,
      sourceRecordId = Samples.Orcid,
      sourceWorkId = None,
      position = None,
      mentionId = None,
      fieldPath = "activities-summary.works.group[0].work-summary[0].external-ids.external-id[0]",
      provenance = Phase4Samples.orcidProvenance
    )
    assertEquals(
      Validation.errors(claimed.copy(namespace = "doi", value = Samples.Doi)),
      Vector.empty
    )
    Vector(IdentifierRelation.ClaimedWorkId, IdentifierRelation.RelatedWorkId).foreach { r =>
      nonWork.foreach { e =>
        val es =
          Validation.errors(claimed.copy(relation = r, namespace = e.namespace, value = e.id))
        val expected =
          if (e.namespace == "openalex")
            ValidationError(
              "$.value",
              s"${r.wire} in openalex must have the entity letter 'W', got '${e.id}'"
            )
          else
            ValidationError(
              "$.namespace",
              s"${r.wire} allows only doi, arxiv, dblp, openalex (openalex: W IDs), " +
                s"got '${e.namespace}'"
            )
        assertEquals(es, Vector(expected), s"$r ${e.namespace}")
      }
    }
  }

  test("claimed works: title, year, IDs in normal form, one relationship per ID") {
    assertError(withWork(W.copy(title = Some(" "))), "$.claimedWorks[0].title", "must not be blank")
    assertError(withWork(W.copy(year = Some(999))), "$.claimedWorks[0].year", "outside 1000..9999")
    assertError(
      withWork(W.copy(externalIds = Vector(ExternalId("doi", "10.5555/ABC")))),
      "$.claimedWorks[0].externalIds[0].id",
      "not in normalized form"
    )
    assertError(
      withWork(W.copy(externalIds = Vector(ExternalId("isbn", "978-0")))),
      "$.claimedWorks[0].externalIds[0].namespace",
      "unknown namespace 'isbn'"
    )
    assertError(
      withWork(W.copy(externalIds = Vector(ExternalId("orcid", "0000-0002-1694-233x")))),
      "$.claimedWorks[0].externalIds[0].id",
      "not in normalized form (expected '0000-0002-1694-233X')"
    )
    assertError(
      withWork(W.copy(relationships = Vector("self", "part-of"))),
      "$.claimedWorks[0].relationships",
      "must give one relationship per external ID (1), got 2"
    )
    assertError(
      withWork(W.copy(relationships = Vector("part of"))),
      "$.claimedWorks[0].relationships[0]",
      "must not contain whitespace or control characters"
    )
    // R11b-1 MINOR-C: an empty relationship token.
    assertEquals(
      Validation.errors(withWork(W.copy(relationships = Vector("")))).map(_.toString),
      Vector("$.claimedWorks[0].relationships[0]: must not be empty")
    )
    val two = W.copy(
      externalIds = Vector(ExternalId("doi", Samples.Doi), ExternalId("arxiv", "2401.01234")),
      relationships = Vector("self", "version-of")
    )
    assertEquals(errs(withWork(two)), Vector.empty)
  }

  test("provenance: the source's own, citing the iD") {
    assertError(
      P.copy(provenance = Samples.dblpProvenance),
      "$.provenance.sourceType",
      "a person record is read from its source: provenance must be ORCID"
    )
    assertError(
      P.copy(provenance = P.provenance.copy(sourceRecordIds = Vector("0000-0002-1694-233X"))),
      "$.provenance.sourceRecordIds",
      s"must contain the record '${Samples.Orcid}'"
    )
  }

  test("F1 deferred: no src1:orcid: form, MatchCandidateKind unchanged") {
    assert(StableIds.sourceRecord(Namespace.Orcid, Samples.Orcid).isLeft)
    assertEquals(
      MatchCandidateKind.values.map(_.wire).toVector,
      Vector("MENTION_MENTION", "WORK_WORK", "MENTION_PERSON_RECORD")
    )
  }

  test("layout: a source-normalized directory person-records") {
    assertEquals(CuratedLayout.RecordTypes.PersonRecords, "person-records")
    assert(CuratedLayout.RecordTypes.All.contains("person-records"))
    assertEquals(
      CuratedLayout.sourceNormalized(
        "file:///tmp/sc-out",
        CuratedLayout.RecordTypes.PersonRecords,
        SourceType.Orcid,
        Phase4Samples.OrcidSnapshot,
        Samples.BatchRunId
      ),
      Right(
        "file:///tmp/sc-out/curated/person-records/source=orcid/" +
          s"snapshot=${Phase4Samples.OrcidSnapshot}/run=${Samples.BatchRunSnapshot}/"
      )
    )
  }

  test("negative fixtures: each carries exactly one defect, reported with its message") {
    val cases = Vector(
      "person-record-non-orcid-source.json" ->
        ("$.source", "person records support source ORCID only in v1, got DBLP"),
      "person-record-wrong-normalized-name.json" ->
        ("$.normalizedName", "must be name-norm-v1 of rawName"),
      "person-record-relationship-count.json" ->
        ("$.claimedWorks[0].relationships", "must give one relationship per external ID")
    )
    cases.foreach { case (f, (path, text)) =>
      val json = Contracts.resource(neg + f)
      val es = Validation.errors(Json.parse[PersonRecord](json).toOption.get)
      assertEquals(es.map(_.path), Vector(path), f)
      assert(es.head.message.contains(text), s"$f: ${es.head}")
      assert(Json.parseValidated[PersonRecord](json).isLeft, f)
    }
  }
}
