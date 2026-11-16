package scholarchain.core

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, RecordKeys}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given

/**
 * D1 item (g), approved 2026-11-12: `SourceMentionAttributes` (CONTRACTS.md sections 5.11 and 7.1).
 * Keyed by the approved `am1:` mention ID; no new stable-ID formula. Values are synthetic.
 */
class SourceMentionAttributesSuite extends munit.FunSuite {

  private val A = Phase4Samples.sourceMentionAttributes
  private val neg = Contracts.Dir + "negative/"

  private def errs(a: SourceMentionAttributes): Vector[String] =
    Validation.errors(a).map(_.toString)
  private def assertError(a: SourceMentionAttributes, path: String, text: String)(using
      munit.Location
  ): Unit = {
    val es = Validation.errors(a)
    assert(es.exists(e => e.path == path && e.message.contains(text)), es.mkString("\n"))
  }

  test("the frozen Crossref example validates; mentionId is the approved am1:") {
    assertEquals(errs(A), Vector.empty)
    assertEquals(
      Right(A.mentionId),
      StableIds.authorMention(SourceType.Crossref, Phase4Samples.CrossrefDoi, 1)
    )
    assertEquals(RecordKeys.sourceMentionAttributes(A), A.mentionId)
  }

  test("JSON: round trip; every nullable field is a required key; an all-null record is valid") {
    assertEquals(Json.parse[SourceMentionAttributes](Json.compact(A)), Right(A))
    assertEquals(Json.parse[SourceMentionAttributes](Json.canonicalLine(A)), Right(A))
    val minimal = A.copy(
      givenName = None,
      familyName = None,
      sourceDisplayName = None,
      positionLabel = None,
      affiliationTexts = Vector.empty,
      orcidAuthenticated = None
    )
    assertEquals(errs(minimal), Vector.empty)
    assertEquals(Json.parse[SourceMentionAttributes](Json.compact(minimal)), Right(minimal))
    val js = ujson.read(Json.compact(minimal))
    js.obj.remove("orcidAuthenticated")
    val r = Json.parse[SourceMentionAttributes](ujson.write(js))
    assert(r.left.exists(_.contains("orcidAuthenticated")), r)
    val f = A.copy(orcidAuthenticated = Some(false))
    assertEquals(Json.parse[SourceMentionAttributes](Json.compact(f)), Right(f))
  }

  test("an OpenAlex author position: second display name and author_position verbatim") {
    val m = StableIds.authorMention(SourceType.OpenAlex, Phase4Samples.OpenAlexWork, 2)
    val o = A.copy(
      mentionId = m.toOption.get,
      source = SourceType.OpenAlex,
      sourceRecordId = Phase4Samples.OpenAlexWork,
      position = 2,
      givenName = None,
      familyName = None,
      sourceDisplayName = Some("Alex Sample"),
      positionLabel = Some("last"),
      orcidAuthenticated = None,
      provenance = Phase4Samples.openAlexProvenance
    )
    assertEquals(errs(o), Vector.empty)
    assertEquals(o.mentionId, Phase4Samples.openAlexMention2)
  }

  test("key: position >= 1 and mentionId recomputed from (source, sourceRecordId, position)") {
    assertError(A.copy(position = 0), "$.position", "must be at least 1, got 0")
    assertError(A.copy(position = 2), "$.mentionId", "does not match its formula")
    assertError(A.copy(mentionId = Samples.mention1), "$.mentionId", "does not match its formula")
    assertError(
      A.copy(mentionId = Phase4Samples.sourceWorkId),
      "$.mentionId",
      s"does not match its formula (expected '${A.mentionId}')"
    )
    assertError(A.copy(source = SourceType.ScholarChain), "$.source", "must be a dataset source")
    assertError(A.copy(sourceRecordId = "10.5555/ABC"), "$.sourceRecordId", "normalized form")
    assertError(
      A.copy(workId = A.mentionId),
      "$.workId",
      s"'${A.mentionId}' is not a valid Work or WorkFallback ID"
    )
  }

  test("text fields: non-blank when present; affiliation texts non-blank, source order kept") {
    assertError(A.copy(givenName = Some(" ")), "$.givenName", "must not be blank")
    assertError(A.copy(familyName = Some("")), "$.familyName", "must not be blank")
    assertError(A.copy(sourceDisplayName = Some("\t")), "$.sourceDisplayName", "must not be blank")
    assertError(A.copy(positionLabel = Some(" ")), "$.positionLabel", "must not be blank")
    val affs = Vector("B Institute", "A University", "B Institute")
    assertEquals(errs(A.copy(affiliationTexts = affs)), Vector.empty)
    assertEquals(
      Json
        .parse[SourceMentionAttributes](Json.canonical(A.copy(affiliationTexts = affs)))
        .map(_.affiliationTexts),
      Right(affs)
    )
    assertError(
      A.copy(affiliationTexts = Vector("A University", "")),
      "$.affiliationTexts[1]",
      "must not be blank"
    )
  }

  test("provenance: the source's own, citing the work record") {
    assertError(
      A.copy(provenance = Samples.dblpProvenance),
      "$.provenance.sourceType",
      "source mention attributes are read from their source: provenance must be CROSSREF"
    )
    assertError(
      A.copy(provenance = A.provenance.copy(sourceRecordIds = Vector("10.5555/other"))),
      "$.provenance.sourceRecordIds",
      s"must contain the record '${Phase4Samples.CrossrefDoi}'"
    )
  }

  test("layout: a source-normalized directory source-mention-attributes") {
    assertEquals(CuratedLayout.RecordTypes.SourceMentionAttributes, "source-mention-attributes")
    assert(CuratedLayout.RecordTypes.All.contains("source-mention-attributes"))
    assertEquals(
      CuratedLayout.sourceNormalized(
        "file:///tmp/sc-out",
        CuratedLayout.RecordTypes.SourceMentionAttributes,
        SourceType.Crossref,
        Phase4Samples.CrossrefSnapshot,
        Samples.BatchRunId
      ),
      Right(
        "file:///tmp/sc-out/curated/source-mention-attributes/source=crossref/" +
          s"snapshot=${Phase4Samples.CrossrefSnapshot}/run=${Samples.BatchRunSnapshot}/"
      )
    )
  }

  test("negative fixtures: each carries exactly one defect, reported with its message") {
    val cases = Vector(
      "source-mention-attributes-wrong-mention-id.json" ->
        ("$.mentionId", "does not match its formula"),
      "source-mention-attributes-blank-affiliation.json" ->
        ("$.affiliationTexts[0]", "must not be blank"),
      "source-mention-attributes-position-zero.json" -> ("$.position", "must be at least 1")
    )
    cases.foreach { case (f, (path, text)) =>
      val json = Contracts.resource(neg + f)
      val es = Validation.errors(Json.parse[SourceMentionAttributes](json).toOption.get)
      assertEquals(es.map(_.path), Vector(path), f)
      assert(es.head.message.contains(text), s"$f: ${es.head}")
      assert(Json.parseValidated[SourceMentionAttributes](json).isLeft, f)
    }
  }
}
