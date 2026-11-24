package scholarchain.core

import scholarchain.core.ids.{IdEncoding, IdKind, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validator}
import scholarchain.core.validation.GraphValidators.given

/**
 * Phase 8 work order D8-1 (CONTRACTS.md section 11.13): the additive
 * `SummarySubjectType.INSTITUTION` value (human decision H8-4) and the four `DocumentType` values
 * for `ch1:` chunk IDs of every summary subject (orchestrator ruling O3). The `ss1:` and `ch1:`
 * formulas are unchanged; the frozen-vector suites (`StableIdSuite`, `StableIdVectorSuite`,
 * `Phase6LayoutSuite`) run unedited.
 *
 * Every literal ID below was recomputed independently by `src/test/python/stable_id_vectors_p8.py`
 * (Python standard library only, no ScholarChain code), which first reproduces the frozen `ch1:`
 * WORK_ABSTRACT and `inf1:` values as a self-check of its encoding.
 */
class Phase8EnumExtensionSuite extends munit.FunSuite {

  private def get(e: Either[String, String]): String =
    e.fold(m => fail(s"unexpected error: $m"), identity)

  private val Inst = "in1:openalex:I1000000001"
  // Frozen inf1 for (OPENALEX, I1000000001), vectors-v1.json.
  private val InstFallback =
    "inf1:aab54e760070bfb24d478794d54807e1de0b55062a41bbc67cf0c770a8f92dc0"
  private val CE = "ce1:0a376fff554688bf70c9bba38916212f0365e6dd9b7e161efbb2e5d6d9979f24"
  private val GE = "ge1:f678f1b3658d216eb66f165e3588060da4d8ea75722821203a148ac095a964f6"
  private val Text = "Institution summary text."
  private val TV = "rag-summary-v1"

  private def ssInst(
      subject: String,
      t: SummarySubjectType = SummarySubjectType.Institution,
      ev: Vector[String] = Vector(GE, CE)
  ) = StableIds.semanticSummary(t, subject, 2020, 2025, TV, IdEncoding.textHash(Text), ev)

  // ---------------------------------------------------------------------------------------------
  // SummarySubjectType.INSTITUTION (H8-4).
  // ---------------------------------------------------------------------------------------------

  test("INSTITUTION is appended last; existing wire values and ordinals are unchanged") {
    assertEquals(
      SummarySubjectType.values.toVector.map(v => v.ordinal -> v.wire),
      Vector(
        0 -> "RESEARCHER",
        1 -> "COMMUNITY",
        2 -> "PATH",
        3 -> "WORK",
        4 -> "TOPIC",
        5 -> "INSTITUTION"
      )
    )
  }

  test("INSTITUTION wire round trip: fromWire and the JSON codec") {
    assertEquals(SummarySubjectType.fromWire("INSTITUTION"), Some(SummarySubjectType.Institution))
    assertEquals(Json.compact(SummarySubjectType.Institution), "\"INSTITUTION\"")
    assertEquals(
      Json.parse[SummarySubjectType]("\"INSTITUTION\""),
      Right(SummarySubjectType.Institution)
    )
    assertEquals(SummarySubjectType.fromWire("institution"), None)
    assert(Json.parse[SummarySubjectType]("\"institution\"").isLeft)
  }

  test("summarySubjectKinds(INSTITUTION) is in1:/inf1:; the other subject kinds are unchanged") {
    assertEquals(
      StableIds.summarySubjectKinds(SummarySubjectType.Institution),
      Set(IdKind.Institution, IdKind.InstitutionFallback)
    )
    assertEquals(
      StableIds.summarySubjectKinds(SummarySubjectType.Researcher),
      Set(IdKind.OrcidResearcher, IdKind.ScholarChainResearcher)
    )
    assertEquals(
      StableIds.summarySubjectKinds(SummarySubjectType.Community),
      Set(IdKind.OrcidResearcher, IdKind.ScholarChainResearcher)
    )
    assertEquals(
      StableIds.summarySubjectKinds(SummarySubjectType.Path),
      Set(IdKind.PathEvidence)
    )
    assertEquals(
      StableIds.summarySubjectKinds(SummarySubjectType.Work),
      Set(IdKind.Work, IdKind.WorkFallback)
    )
    assertEquals(
      StableIds.summarySubjectKinds(SummarySubjectType.Topic),
      Set(IdKind.Topic, IdKind.TopicFallback)
    )
  }

  test("ss1: INSTITUTION subject with in1: and inf1: IDs, literal and deterministic") {
    assertEquals(
      ssInst(Inst),
      Right("ss1:69df6d72d7533739414a945714dfadc475812d60804dd1887fe7325c6a7cee34")
    )
    assertEquals(
      ssInst(InstFallback),
      Right("ss1:27c1cd596185ec1f613ad147ba43e2cb273fa0b6cee1702569570590ac06d140")
    )
    assertEquals(ssInst(Inst), ssInst(Inst))
    // Evidence order and repeats do not matter (formula unchanged).
    assertEquals(ssInst(Inst, ev = Vector(CE, GE, CE)), ssInst(Inst))
    assertEquals(StableIds.kindOf(get(ssInst(Inst))), Some(IdKind.SemanticSummary))
  }

  test("ss1: INSTITUTION rejects every non-institution kind; TOPIC still rejects in1:") {
    val notInstitution = Vector(
      Samples.researcherA,
      Samples.workId,
      Samples.topicId,
      "inf1:not-hex",
      "in1:openalex:W1000000001"
    )
    notInstitution.foreach { id =>
      assert(ssInst(id).left.exists(_.contains("subjectId")), s"$id accepted as INSTITUTION")
    }
    assert(ssInst(Inst, t = SummarySubjectType.Topic).left.exists(_.contains("subjectId")))
    assert(ssInst(InstFallback, t = SummarySubjectType.Topic).left.exists(_.contains("subjectId")))
    assert(ssInst(Inst, t = SummarySubjectType.Researcher).isLeft)
    assert(ssInst(Inst, t = SummarySubjectType.Community).isLeft)
    assert(ssInst(Inst, t = SummarySubjectType.Work).isLeft)
    assert(ssInst(Inst, t = SummarySubjectType.Path).isLeft)
  }

  test("ss1: the subject type is hashed: INSTITUTION differs from every other type's ID") {
    // Same subject string under TOPIC would be rejected, so compare against a hand-built
    // RESEARCHER summary with all other inputs equal: distinct types never share an ID.
    val inst = get(ssInst(Inst))
    val researcher = get(ssInst(Samples.researcherA, t = SummarySubjectType.Researcher))
    assertNotEquals(inst, researcher)
    assertNotEquals(get(ssInst(Inst)), get(ssInst(InstFallback)))
  }

  private def institutionSummary(subject: String): SemanticSummary = {
    val base = Phase6Samples.semanticSummary
    val id = get(
      StableIds.semanticSummary(
        SummarySubjectType.Institution,
        subject,
        2020,
        2025,
        base.templateVersion,
        IdEncoding.textHash(base.text),
        base.evidenceIds
      )
    )
    base.copy(summaryId = id, subjectType = SummarySubjectType.Institution, subjectId = subject)
  }

  private def errorsOf[A: Validator](a: A) = Validation.errors(a)

  test("SemanticSummary validator accepts INSTITUTION subjects and rejects other kinds") {
    assertEquals(errorsOf(institutionSummary(Inst)), Vector.empty)
    assertEquals(errorsOf(institutionSummary(InstFallback)), Vector.empty)
    val wrong = institutionSummary(Inst).copy(subjectId = Samples.topicId)
    assert(errorsOf(wrong).exists(_.path == "$.subjectId"), errorsOf(wrong).mkString("\n"))
    // An in1: subject stored under TOPIC is still rejected.
    val asTopic = institutionSummary(Inst).copy(subjectType = SummarySubjectType.Topic)
    assert(errorsOf(asTopic).exists(_.path == "$.subjectId"), errorsOf(asTopic).mkString("\n"))
    // The record codec round-trips the new subject type.
    val s = institutionSummary(Inst)
    assertEquals(Json.parse[SemanticSummary](Json.compact(s)), Right(s))
    assert(Json.compact(s).contains("\"subjectType\":\"INSTITUTION\""))
  }

  // ---------------------------------------------------------------------------------------------
  // DocumentType values for ch1: (O3).
  // ---------------------------------------------------------------------------------------------

  private val NewTypes: Vector[(DocumentType, String)] = Vector(
    DocumentType.CommunityProfile -> "COMMUNITY_PROFILE",
    DocumentType.CollaborationPath -> "COLLABORATION_PATH",
    DocumentType.TopicSummary -> "TOPIC_SUMMARY",
    DocumentType.InstitutionSummary -> "INSTITUTION_SUMMARY"
  )

  test("DocumentType: four values appended after the original four; ordinals unchanged") {
    assertEquals(
      DocumentType.values.toVector.map(v => v.ordinal -> v.wire),
      Vector(
        0 -> "WORK_ABSTRACT",
        1 -> "WORK_METADATA",
        2 -> "RESEARCHER_PROFILE",
        3 -> "COLLABORATION_SUMMARY",
        4 -> "COMMUNITY_PROFILE",
        5 -> "COLLABORATION_PATH",
        6 -> "TOPIC_SUMMARY",
        7 -> "INSTITUTION_SUMMARY"
      )
    )
  }

  test("DocumentType: wire round trip (fromWire and codec) for every new value") {
    NewTypes.foreach { (t, w) =>
      assertEquals(t.wire, w)
      assertEquals(DocumentType.fromWire(w), Some(t))
      assertEquals(Json.compact(t), s"\"$w\"")
      assertEquals(Json.parse[DocumentType](s"\"$w\""), Right(t))
      assertEquals(DocumentType.fromWire(w.toLowerCase(java.util.Locale.ROOT)), None)
    }
  }

  private val TH = IdEncoding.textHash("Synthetic abstract text about coauthorship contracts.")
  private def ch(t: DocumentType, ordinal: Option[Int]) =
    StableIds.textUnit(Inst, "2026-10-01", t, ordinal, TH)

  test("ch1: each new DocumentType gives a literal, deterministic ID") {
    val expected = Vector(
      (
        DocumentType.CommunityProfile,
        "ch1:4284c659f0540621c74fe81e343b4d8bb184e06144dd50f6e292b87cdddc5196",
        "ch1:e563f77ad45c2c9bf19dcbdcc4c0d02f385effbde4425cc26695ad8fd20638cf"
      ),
      (
        DocumentType.CollaborationPath,
        "ch1:f9907f443263022b8dccc9c3675741cf1ca4a9e5f7b58ff3523eca692e98dcfc",
        "ch1:d856b80448062e4fbd881414d9d553a21067fd5e2cea1d8b8ab39c3b3ebc6f22"
      ),
      (
        DocumentType.TopicSummary,
        "ch1:acf61972630e0771df0c54c790c6460f57ad66f50879f17246f1ea8c54536fa8",
        "ch1:058c68002daaf30ccd24581b63ca21b196826c977dd3099e892d6e6146889ca2"
      ),
      (
        DocumentType.InstitutionSummary,
        "ch1:83648925e70e43c458ea454284ebe5ff107f6b3a4aca50003740aa33a23936e9",
        "ch1:cee3bb72b87709d7c2d0f60ed51b4e14cb0c0eafeab7dccdf8a844059a746ee4"
      )
    )
    expected.foreach { (t, withOrdinal, without) =>
      assertEquals(ch(t, Some(0)), Right(withOrdinal), t.wire)
      assertEquals(ch(t, None), Right(without), t.wire)
      assertEquals(ch(t, Some(0)), ch(t, Some(0)))
    }
  }

  test("ch1: the same inputs with any other DocumentType give a different ID") {
    val all = DocumentType.values.toVector
    Vector(Some(0), Some(3), None).foreach { o =>
      val ids = all.map(t => get(ch(t, o)))
      assertEquals(ids.distinct.size, all.size, s"ordinal $o")
    }
  }
}
