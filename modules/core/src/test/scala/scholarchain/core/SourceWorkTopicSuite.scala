package scholarchain.core

import scholarchain.core.ids.StableIds
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, RecordKeys}
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, ValidationError}
import scholarchain.core.validation.Validators.given

/**
 * D1 item (c), approved 2026-11-12: `SourceWorkTopic` (CONTRACTS.md sections 5.10 and 7.1). Keyed
 * by `<sourceWorkId> <fieldPath>`; no new stable-ID formula. Values are synthetic.
 */
class SourceWorkTopicSuite extends munit.FunSuite {

  private val T = Phase4Samples.sourceWorkTopic
  private val neg = Contracts.Dir + "negative/"

  private def errs(t: SourceWorkTopic): Vector[String] = Validation.errors(t).map(_.toString)
  private def assertError(t: SourceWorkTopic, path: String, text: String)(using
      munit.Location
  ): Unit = {
    val es = Validation.errors(t)
    assert(es.exists(e => e.path == path && e.message.contains(text)), es.mkString("\n"))
  }

  /** A Crossref `subject` label without a topic ID or score. */
  private val crossrefSubject = SourceWorkTopic(
    sourceWorkId =
      StableIds.sourceWork(SourceType.Crossref, Phase4Samples.CrossrefDoi).toOption.get,
    schemaVersion = 1,
    source = SourceType.Crossref,
    sourceRecordId = Phase4Samples.CrossrefDoi,
    workId = Samples.workId,
    fieldPath = "subject[0]",
    topicId = None,
    label = "Example Studies",
    sourceScore = None,
    provenance = Phase4Samples.crossrefProvenance
  )

  test("the frozen OpenAlex example validates; sourceWorkId is the approved sw1:") {
    assertEquals(errs(T), Vector.empty)
    assertEquals(Right(T.sourceWorkId), StableIds.sourceWork(SourceType.OpenAlex, "W1000000001"))
    assertEquals(T.topicId, Some(Samples.topicId))
  }

  test("JSON: round trip; topicId and sourceScore are nullable but required keys") {
    assertEquals(Json.parse[SourceWorkTopic](Json.compact(T)), Right(T))
    assertEquals(Json.parse[SourceWorkTopic](Json.canonicalLine(T)), Right(T))
    assertEquals(errs(crossrefSubject), Vector.empty)
    assertEquals(Json.parse[SourceWorkTopic](Json.compact(crossrefSubject)), Right(crossrefSubject))
    val js = ujson.read(Json.compact(crossrefSubject))
    js.obj.remove("sourceScore")
    val r = Json.parse[SourceWorkTopic](ujson.write(js))
    assert(r.left.exists(_.contains("sourceScore")), r)
  }

  test("source and key: a dataset source, normalized record ID, recomputed sw1:") {
    assertError(T.copy(source = SourceType.ScholarChain), "$.source", "must be a dataset source")
    assertError(
      T.copy(sourceRecordId = "w1000000001"),
      "$.sourceRecordId",
      "not in normalized form (expected 'W1000000001')"
    )
    assertError(
      T.copy(sourceWorkId = Phase4Samples.sourceWorkId),
      "$.sourceWorkId",
      "does not match its formula"
    )
    assertError(
      T.copy(workId = T.sourceWorkId),
      "$.workId",
      s"'${T.sourceWorkId}' is not a valid Work or WorkFallback ID"
    )
  }

  test("fieldPath: section 5.6 convention") {
    Vector("primary_topic", "topics[2]", "subject[0]").foreach(p =>
      assertEquals(errs(T.copy(fieldPath = p)), Vector.empty, p)
    )
    assertError(T.copy(fieldPath = ""), "$.fieldPath", "must not be empty")
    assertError(T.copy(fieldPath = "topics [0]"), "$.fieldPath", "whitespace or control")
    assertError(T.copy(fieldPath = "/topics/0"), "$.fieldPath", "must not start with '/'")
    // R11b-1 MINOR-A: Unicode space separators (not all Java whitespace) are rejected too.
    Vector(" ", " ", " ", "　").foreach { c =>
      assertEquals(
        Validation.errors(T.copy(fieldPath = s"topics${c}[0]")),
        Vector(
          ValidationError("$.fieldPath", "must not contain whitespace or control characters")
        ),
        f"U+${c.head.toInt}%04X"
      )
    }
  }

  test("topicId: tp1: or tpf1: when present; label always required and non-blank") {
    val tpf = StableIds.topicFallback(SourceType.OpenAlex, "T10001").toOption
    assertEquals(errs(T.copy(topicId = tpf)), Vector.empty)
    assertError(
      T.copy(topicId = Some(Samples.institutionId)),
      "$.topicId",
      s"'${Samples.institutionId}' is not a valid Topic or TopicFallback ID"
    )
    assertError(
      T.copy(topicId = Some("tp1:openalex:W1")),
      "$.topicId",
      "malformed Topic ID 'tp1:openalex:W1'"
    )
    assertError(T.copy(label = ""), "$.label", "must not be blank")
    assertError(crossrefSubject.copy(label = " \t"), "$.label", "must not be blank")
  }

  test("sourceScore: the source's own value, finite when present") {
    Vector(0.0, 1.0, 37.5, -0.25).foreach(d =>
      assertEquals(errs(T.copy(sourceScore = Some(d))), Vector.empty, d.toString)
    )
    Vector(Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity).foreach(d =>
      assertError(T.copy(sourceScore = Some(d)), "$.sourceScore", "must be finite")
    )
  }

  test("provenance: the source's own, citing the record") {
    assertError(
      T.copy(provenance = Phase4Samples.crossrefProvenance),
      "$.provenance.sourceType",
      "a work-topic link is read from its source: provenance must be OPENALEX"
    )
    assertError(
      T.copy(provenance = T.provenance.copy(sourceRecordIds = Vector("W1000000002"))),
      "$.provenance.sourceRecordIds",
      "must contain the record 'W1000000001'"
    )
  }

  test("file key <sourceWorkId> <fieldPath>; layout work-topics") {
    assertEquals(RecordKeys.sourceWorkTopic(T), s"${T.sourceWorkId} topics[0]")
    assertEquals(CuratedLayout.RecordTypes.WorkTopics, "work-topics")
    assert(CuratedLayout.RecordTypes.All.contains("work-topics"))
    assertEquals(
      CuratedLayout.sourceNormalized(
        "file:///tmp/sc-out",
        CuratedLayout.RecordTypes.WorkTopics,
        SourceType.OpenAlex,
        Samples.OpenAlexSnapshot,
        Samples.BatchRunId
      ),
      Right(
        "file:///tmp/sc-out/curated/work-topics/source=openalex/" +
          s"snapshot=${Samples.OpenAlexSnapshot}/run=${Samples.BatchRunSnapshot}/"
      )
    )
  }

  test("negative fixtures: each carries exactly one defect, reported with its message") {
    val cases = Vector(
      "source-work-topic-wrong-source-work-id.json" ->
        ("$.sourceWorkId", "does not match its formula"),
      "source-work-topic-blank-label.json" -> ("$.label", "must not be blank"),
      "source-work-topic-topic-id-not-topic.json" ->
        ("$.topicId", "'in1:openalex:I1000000001' is not a valid Topic or TopicFallback ID")
    )
    cases.foreach { case (f, (path, text)) =>
      val json = Contracts.resource(neg + f)
      val es = Validation.errors(Json.parse[SourceWorkTopic](json).toOption.get)
      assertEquals(es.map(_.path), Vector(path), f)
      assert(es.head.message.contains(text), s"$f: ${es.head}")
      assert(Json.parseValidated[SourceWorkTopic](json).isLeft, f)
    }
  }
}
