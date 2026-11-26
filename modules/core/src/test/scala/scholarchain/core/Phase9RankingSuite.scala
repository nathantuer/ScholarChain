package scholarchain.core

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.json.{Json, RankingEvidence}
import scholarchain.core.model.*
import scholarchain.core.validation.{RuntimeValidators, Validation, ValidationError, Validator}
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.RuntimeValidators.given

/**
 * Phase 9 repair D9-2 (review R-C9 M2, M3, m1, m2, m3, m5, n3; CONTRACTS.md sections 5.17 and 7.3):
 * exact ranking records, RANKING evidence, rank and path support, answer-against-bundle rules, the
 * new predicates and the reason-code rules.
 */
class Phase9RankingSuite extends munit.FunSuite {
  import Samples.*
  import Phase9Samples.*

  private def errs[A: Validator](a: A): Vector[ValidationError] = Validation.errors(a)

  private def has(es: Vector[ValidationError], path: String, fragment: String)(using
      munit.Location
  ): Unit =
    assert(
      es.exists(e => e.path == path && e.message.contains(fragment)),
      s"expected an error at $path containing '$fragment', got: ${es.mkString("; ")}"
    )

  private def assertRejects[A: Validator](a: A, path: String, fragment: String)(using
      munit.Location
  ): Unit = has(errs(a), path, fragment)

  private def assertValid[A: Validator](a: A)(using munit.Location): Unit =
    assertEquals(errs(a), Vector.empty)

  private val W = "w2020-2025"
  private val r = rankingRecord

  // -----------------------------------------------------------------------------------------------
  // m1 and n3: new predicates.
  // -----------------------------------------------------------------------------------------------

  private def asr(
      subject: String,
      p: ClaimPredicate,
      value: String,
      obj: Option[String] = None,
      measure: Option[String] = None
  ): ClaimAssertion =
    ClaimAssertion(
      subject,
      p,
      value,
      obj,
      measure,
      if (p.windowed) Some(W) else None,
      if (p.windowed) Some(MetricScope.WholeWindow) else None,
      Vector.empty,
      Vector(edgeEvidence.evidenceId)
    )

  test("m1: new predicates are appended last; existing ordinals unchanged") {
    val wires = ClaimPredicate.values.toVector.map(_.wire)
    assertEquals(wires.size, 28)
    assertEquals(wires.indexOf("INSTITUTION"), 22)
    assertEquals(
      wires.drop(23),
      Vector(
        "AUTHORED_WORK",
        "WORK_VENUE",
        "CROSS_COMMUNITY_EDGE",
        "SUPPORTING_WORK",
        "IDENTITY_MATCH_CONFIDENCE"
      )
    )
  }

  test("m1: AUTHORED_WORK and WORK_VENUE value roles") {
    import ClaimPredicate.*
    assertValid(asr(researcherA, AuthoredWork, workId))
    assertRejects(asr(researcherA, AuthoredWork, researcherB), "$.value", "")
    assertRejects(asr(workId, AuthoredWork, workId), "$.subjectId", "")
    assertValid(asr(workId, WorkVenue, venueId))
    assertRejects(asr(workId, WorkVenue, topicId), "$.value", "")
    assertRejects(asr(researcherA, WorkVenue, venueId), "$.subjectId", "")
  }

  test("m1: CROSS_COMMUNITY_EDGE: windowed, canonical community pair, count at least 1") {
    import ClaimPredicate.*
    val ok = asr(researcherA, CrossCommunityEdge, "3", Some(researcherB))
    assertValid(ok)
    assertRejects(
      asr(researcherB, CrossCommunityEdge, "3", Some(researcherA)),
      "$.objectId",
      "canonical order"
    )
    assertRejects(ok.copy(value = "0"), "$.value", "at least 1")
    assertRejects(ok.copy(windowLabel = None), "$.windowLabel", "requires a windowLabel")
  }

  test("m1: SUPPORTING_WORK: an undirected pair in canonical order and a work value") {
    import ClaimPredicate.*
    assertValid(asr(researcherA, SupportingWork, workId, Some(researcherB)))
    assertRejects(
      asr(researcherB, SupportingWork, workId, Some(researcherA)),
      "$.objectId",
      "canonical order"
    )
    assertRejects(asr(researcherA, SupportingWork, workId), "$.objectId", "requires an objectId")
    assertRejects(
      asr(researcherA, SupportingWork, topicId, Some(researcherB)),
      "$.value",
      ""
    )
  }

  test("m1: IDENTITY_MATCH_CONFIDENCE is a DECIMAL in 0.0000..1.0000") {
    import ClaimPredicate.*
    assertValid(asr(researcherA, IdentityMatchConfidence, "1.0000"))
    assertValid(asr(researcherA, IdentityMatchConfidence, "0.0000"))
    assertRejects(asr(researcherA, IdentityMatchConfidence, "1.0001"), "$.value", "at most 1")
    assertRejects(asr(researcherA, IdentityMatchConfidence, "0.97"), "$.value", "exactly 4")
  }

  test("n3: BRIDGE_SCORE renders every measure, integer ones included, as DECIMAL") {
    import ClaimPredicate.*
    assertValid(asr(researcherA, BridgeScore, "3.0000", measure = Some("CROSS_COMMUNITY_DEGREE")))
    assertRejects(
      asr(researcherA, BridgeScore, "3", measure = Some("CROSS_COMMUNITY_DEGREE")),
      "$.value",
      "DECIMAL"
    )
  }

  test("M3(b): every predicate names deterministic supporting evidence types") {
    ClaimPredicate.values.foreach { p =>
      assert(p.supportingEvidence.nonEmpty, p.wire)
      assert(
        p.supportingEvidence.forall(_.evidenceClass == EvidenceClass.Deterministic),
        p.wire
      )
    }
    assertEquals(
      ClaimPredicate.DirectCollaboration.supportingEvidence,
      Set(EvidenceType.CoauthorEdge)
    )
    assertEquals(ClaimPredicate.RankPosition.supportingEvidence, Set(EvidenceType.Ranking))
    assertEquals(ClaimPredicate.PathHop.supportingEvidence, Set(EvidenceType.GraphPath))
  }

  // Review R-P9-4 MINOR-2: the complete allowed-evidence table, transcribed row by row as wire
  // literals from the human-approved CONTRACTS.md section 5.17 table (G9-4). Not computed from code.
  private val allowedEvidenceTable: Map[String, Set[String]] = {
    val metric = Set("METRIC")
    val community = Set("COMMUNITY")
    val workMetadata = Set("WORK_METADATA")
    Map(
      "PUBLICATION_COUNT" -> metric,
      "DISTINCT_COAUTHOR_COUNT" -> metric,
      "TOTAL_COAUTHOR_OCCURRENCES" -> metric,
      "AVERAGE_COAUTHORS_PER_PAPER" -> metric,
      "MAXIMUM_COAUTHORS_ON_ONE_PAPER" -> metric,
      "MAXIMUM_TEAM_WORK" -> metric,
      "WEIGHTED_DEGREE" -> metric,
      "COMPONENT_MEMBERSHIP" -> metric,
      "COMPONENT_SIZE" -> metric,
      "BRIDGE_SCORE" -> metric,
      "CORENESS" -> metric,
      "COMMUNITY_MEMBERSHIP" -> community,
      "COMMUNITY_SIZE" -> community,
      "CROSS_COMMUNITY_EDGE" -> community,
      "WORK_AUTHOR_COUNT" -> Set("WORK_METADATA", "AUTHORSHIP"),
      "DIRECT_COLLABORATION" -> Set("COAUTHOR_EDGE"),
      "PATH_LENGTH" -> Set("GRAPH_PATH"),
      "PATH_HOP" -> Set("GRAPH_PATH"),
      "RANK_POSITION" -> Set("RANKING"),
      "IDENTITY_RESOLUTION" -> Set("MATCH_DECISION", "AUTHORSHIP"),
      "IDENTITY_MATCH_CONFIDENCE" -> Set("MATCH_DECISION"),
      "WORK_TITLE" -> workMetadata,
      "WORK_YEAR" -> workMetadata,
      "WORK_VENUE" -> workMetadata,
      "TOPIC" -> Set("TOPIC_ASSIGNMENT"),
      "INSTITUTION" -> Set("AFFILIATION"),
      "AUTHORED_WORK" -> Set("AUTHORSHIP"),
      "SUPPORTING_WORK" -> Set("COAUTHOR_EDGE", "AUTHORSHIP")
    )
  }

  test("MINOR-2: the table names 28 predicates, exactly the ClaimPredicate values") {
    assertEquals(allowedEvidenceTable.size, 28)
    assertEquals(ClaimPredicate.values.length, 28)
    assertEquals(allowedEvidenceTable.keySet, ClaimPredicate.values.map(_.wire).toSet)
    val evidenceWires = EvidenceType.values.map(_.wire).toSet
    allowedEvidenceTable.foreach { case (p, ts) =>
      assert(ts.nonEmpty, p)
      assert(ts.subsetOf(evidenceWires), s"$p names an unknown evidence type: $ts")
    }
  }

  test(
    "MINOR-2: supportingEvidence equals the CONTRACTS.md section 5.17 table for every predicate"
  ) {
    allowedEvidenceTable.foreach { case (wire, expected) =>
      val p = ClaimPredicate.fromWire(wire)
      assert(p.isDefined, s"no ClaimPredicate with wire $wire")
      assertEquals(p.get.supportingEvidence.map(_.wire), expected, wire)
    }
  }

  test("MINOR-2: TEXT_CHUNK verifies no predicate") {
    assert(allowedEvidenceTable.values.forall(!_.contains("TEXT_CHUNK")))
    ClaimPredicate.values.foreach { p =>
      assert(!p.supportingEvidence.contains(EvidenceType.TextChunk), p.wire)
    }
  }

  // -----------------------------------------------------------------------------------------------
  // m3: maxHops.
  // -----------------------------------------------------------------------------------------------

  test("m3: plan maxHops is 1..3") {
    assertEquals(PlanParameters.MaxHopsLimit, 3)
    val at = "$.steps[0].parameters.maxHops"
    def plan(v: String) =
      queryPlan.copy(steps = Vector(QueryStep(QueryOperation.ShortestPath, Map("maxHops" -> v))))
    assertValid(plan("1"))
    assertValid(plan("3"))
    assertRejects(plan("4"), at, "1..3")
    assertRejects(plan("6"), at, "1..3")
  }

  // -----------------------------------------------------------------------------------------------
  // M2: ranking keys and records.
  // -----------------------------------------------------------------------------------------------

  test("M2: rankable metrics, their value formats and renderings") {
    assertEquals(
      Rankings.RankableMetrics.map(_.wire),
      Vector(
        "PUBLICATION_COUNT",
        "DISTINCT_COAUTHOR_COUNT",
        "TOTAL_COAUTHOR_OCCURRENCES",
        "AVERAGE_COAUTHORS_PER_PAPER",
        "MAXIMUM_COAUTHORS_ON_ONE_PAPER",
        "WEIGHTED_DEGREE",
        "BRIDGE_SCORE",
        "CORENESS"
      )
    )
    assertEquals(
      Rankings.valueFormat(CollaborationMetric.BridgeScore),
      Some(ClaimValueFormat.Decimal)
    )
    assertEquals(Rankings.valueFormat(CollaborationMetric.Coreness), Some(ClaimValueFormat.Integer))
    assertEquals(Rankings.valueFormat(CollaborationMetric.CommunityId), None)
    assertEquals(
      Rankings.render(CollaborationMetric.AverageCoauthorsPerPaper, 4.6),
      Right("4.6000")
    )
    assertEquals(Rankings.render(CollaborationMetric.WeightedDegree, 211.0), Right("211"))
    assert(Rankings.render(CollaborationMetric.WeightedDegree, 2.5).isLeft)
    assert(Rankings.render(CollaborationMetric.ShortestPathLength, 1.0).isLeft)
  }

  test("M2: a RESEARCHER_RANKING step ranks only a rankable metric") {
    def plan(op: QueryOperation, m: String) =
      queryPlan.copy(steps = Vector(QueryStep(op, Map("metric" -> m))))
    assertValid(plan(QueryOperation.ResearcherRanking, "CORENESS"))
    assertRejects(
      plan(QueryOperation.ResearcherRanking, "COMMUNITY_ID"),
      "$.steps[0].parameters.metric",
      "not a rankable metric"
    )
    assertValid(plan(QueryOperation.Community, "COMMUNITY_ID"))
  }

  test("M2: the sample ranking is valid and round trips") {
    assertValid(r)
    assertEquals(Json.parse[RankingRecord](Json.compact(r)), Right(r))
    assertEquals(Json.parse[RankingRecord](Json.canonicalLine(r)), Right(r))
    assertEquals(r.rows.map(_.rank) ++ r.tiesAtCut.map(_.rank), Vector(1, 2, 2))
  }

  test("M2: ranking identity fields") {
    assertRejects(r.copy(schemaVersion = 2), "$.schemaVersion", "unsupported schema version 2")
    assertRejects(r.copy(metric = CollaborationMetric.CommunityId), "$.metric", "not a rankable")
    assertRejects(
      r.copy(bridgeMeasure = Some(BridgeMeasure.ParticipationCoefficient)),
      "$.bridgeMeasure",
      "only a BRIDGE_SCORE ranking"
    )
    val bridge = r.copy(
      metric = CollaborationMetric.BridgeScore,
      rows = r.rows.map(x => x.copy(valueText = x.valueText + ".0000")),
      tiesAtCut = r.tiesAtCut.map(x => x.copy(valueText = x.valueText + ".0000"))
    )
    assertRejects(bridge, "$.bridgeMeasure", "names the bridge measure")
    assertValid(bridge.copy(bridgeMeasure = Some(BridgeMeasure.ParticipationCoefficient)))
    assertRejects(r.copy(windowLabel = "all"), "$.windowLabel", "not windowed")
    assertRejects(r.copy(graphRunId = "run-x"), "$.graphRunId", "")
    assertRejects(r.copy(metricPolicyVersion = None), "$.metricPolicyVersion", "required")
    assertRejects(
      r.copy(metricScope = MetricScope.FilterRestricted),
      "$.metricScope",
      "WHOLE_WINDOW"
    )
    assertRejects(
      r.copy(eligibilityFilter = Some(rankingFilter.copy(resolvedId = None))),
      "$.eligibilityFilter.resolvedId",
      "resolved"
    )
    assertRejects(r.copy(limit = 101), "$.limit", "1..100")
    assertRejects(r.copy(candidateCap = 0), "$.candidateCap", "at least 1")
    assertRejects(r.copy(source = " x"), "$.source", "whitespace")
  }

  test("M2: completeness rules (complete = false never has rows)") {
    assertRejects(
      r.copy(incompleteReason = Some("X")),
      "$.incompleteReason",
      "null when the ranking is complete"
    )
    assertRejects(r.copy(evaluated = 4L), "$.evaluated", "evaluated every eligible researcher")
    assertRejects(
      r.copy(eligibleSetSize = None),
      "$.eligibleSetSize",
      "knows its eligible-set size"
    )
    assertRejects(
      r.copy(eligibleSetSize = Some(5000L), evaluated = 5000L, candidateCap = 1000),
      "$.eligibleSetSize",
      "exceeds candidateCap"
    )
    // M1 (storage): an eligible researcher without a metric record makes the ranking incomplete.
    val missing = Vector(RankingExclusion(researcherD, RankingExclusionReason.MissingMetricRecord))
    assertRejects(r.copy(excluded = missing), "$.complete", "MISSING_METRIC_RECORD")
    val incomplete = r.copy(
      eligibleSetSize = Some(6L),
      complete = false,
      incompleteReason = Some("MISSING_METRIC_RECORDS"),
      rows = Vector.empty,
      tiesAtCut = Vector.empty,
      excluded = missing
    )
    assertValid(incomplete)
    assertValid(
      incomplete.copy(
        eligibleSetSize = None,
        evaluated = 0L,
        incompleteReason = Some("CANDIDATE_CAP_EXCEEDED"),
        excluded = Vector.empty
      )
    )
    assertRejects(incomplete.copy(rows = r.rows), "$.rows", "incomplete ranking has no rows")
    assertRejects(incomplete.copy(tiesAtCut = r.tiesAtCut), "$.tiesAtCut", "no ties")
    assertRejects(incomplete.copy(incompleteReason = None), "$.incompleteReason", "its reason")
    // A NO_METRIC_VALUE exclusion is carried in a complete ranking.
    val noValue = Vector(RankingExclusion(researcherD, RankingExclusionReason.NoMetricValue))
    assertValid(r.copy(excluded = noValue))
    assertRejects(
      r.copy(excluded = noValue, evaluated = 0L, eligibleSetSize = Some(0L)),
      "$.excluded",
      "exceed the 0 evaluated"
    )
  }

  test("M2: rows: count, order, position and competition rank on the canonical value") {
    assertRejects(r.copy(limit = 3), "$.rows", "min(limit, ranked) = 3")
    assertRejects(r.copy(limit = 3), "$.tiesAtCut", "only when the rows fill the limit")
    // Position is not the rank: a tied researcher keeps the rank of its group.
    assertRejects(
      r.copy(tiesAtCut = r.tiesAtCut.map(_.copy(rank = 3))),
      "$.tiesAtCut[0].rank",
      "= 2, got 3"
    )
    assertRejects(r.copy(rows = r.rows.reverse), "$.rows[1]", "ordered by canonical value")
    assertRejects(
      r.copy(rows = Vector(r.rows(0), r.rows(1).copy(position = 3))),
      "$.rows[1].position",
      "expected 2"
    )
    // Equal canonical values tie in researcher ID order.
    val swapped = r.copy(
      rows = Vector(r.rows(0), r.tiesAtCut(0).copy(position = 2)),
      tiesAtCut = Vector(r.rows(1).copy(position = 3))
    )
    assertRejects(swapped, "$.tiesAtCut[0]", "researcherId ascending")
    // A tie at the cut equals the last row's value.
    assertRejects(
      r.copy(tiesAtCut = r.tiesAtCut.map(_.copy(valueText = "4", rank = 3))),
      "$.tiesAtCut[0].valueText",
      "value of the last row"
    )
    assertRejects(
      r.copy(rows = Vector(r.rows(0).copy(valueText = "7.0"), r.rows(1))),
      "$.rows[0].valueText",
      "INTEGER"
    )
    assertRejects(
      r.copy(metric = CollaborationMetric.AverageCoauthorsPerPaper),
      "$.rows[0].valueText",
      "DECIMAL"
    )
    assertRejects(
      r.copy(excluded =
        Vector(RankingExclusion(researcherA, RankingExclusionReason.NoMetricValue))
      ),
      "$.excluded",
      "more than once"
    )
  }

  test("M2: row source references") {
    val row0 = r.rows(0)
    def withRef(f: RankingSourceRef => RankingSourceRef) =
      r.copy(rows = Vector(row0.copy(source = f(row0.source)), r.rows(1)))
    assertRejects(withRef(_.copy(store = "REDIS")), "$.rows[0].source.store", "DYNAMODB, S3")
    assertRejects(
      withRef(_.copy(contentSha256 = "ABC")),
      "$.rows[0].source.contentSha256",
      "64 lowercase hex"
    )
    assertRejects(withRef(_.copy(recordKey = "")), "$.rows[0].source.recordKey", "empty")
    assertRejects(
      r.copy(rows = Vector(row0.copy(sourceRecordIds = Vector.empty), r.rows(1))),
      "$.rows[0].sourceRecordIds",
      "must not be empty"
    )
  }

  // -----------------------------------------------------------------------------------------------
  // M2: RANKING evidence.
  // -----------------------------------------------------------------------------------------------

  test("M2: a RANKING item carries the canonical record; no new ID formula") {
    val e = rankingEvidence
    assertValid(e)
    assertEquals(e.text, Some(Json.canonicalLine(r)))
    assertEquals(
      e.sourceUri,
      RankingEvidence.UriPrefix + IdEncoding.sha256Hex(Json.canonicalLine(r).getBytes("UTF-8"))
    )
    assertEquals(
      Right(e.evidenceId),
      StableIds.evidence(EvidenceType.Ranking, e.sourceUri, None, None, None)
    )
    assertEquals(RankingEvidence.record(e), Right(r))
    // Two different rankings never share an evidence ID.
    val other =
      RankingEvidence.item(r.copy(limit = 3, rows = r.rows, tiesAtCut = Vector.empty), e.provenance)
    assertNotEquals(other.map(_.evidenceId), Right(e.evidenceId))
    assert(RankingEvidence.record(edgeEvidence).isLeft)
  }

  // N3 (D9-4; human decision G9-3): a literal vector for one RANKING item, recomputed independently
  // by `src/test/python/stable_id_vectors_p9_ranking.py` from the frozen ranking-record.json sample.
  // A change of uPickle encoding, of Json.canonicalLine or of the ev1 encoding fails this test.
  private val N3Sha256 = "e9d4a31841d6ce4f02fc0c28f53efdd72015234a646e563f2b2db0eac45beb8d"
  private val N3SourceUri = "urn:scholarchain:ranking:sha256:" + N3Sha256
  private val N3EvidenceId = "ev1:af238bd67f4bbd686f7210a2e1f6582558d6990fddf36766d8cd0fd1ae5e100f"

  test("N3: the pinned RANKING vector (payload, SHA-256, sourceUri, ev1 ID) matches Scala") {
    val doc = ujson.read(Contracts.resource("/stable-ids/vectors-p9-ranking.json"))
    assertEquals(doc("formulaFamily").str, "hash-v1")
    val v = doc("rankingEvidence")
    assertEquals(v("payloadSource").str, "contracts/v1/ranking-record.json")
    assertEquals(v("payloadSha256").str, N3Sha256)
    assertEquals(v("sourceUri").str, N3SourceUri)
    assertEquals(v("evidenceId").str, N3EvidenceId)
    val literal = v("payload").str
    // The vector's payload is the frozen sample, and Scala renders the sample to the same bytes.
    assertEquals(
      Json.parse[RankingRecord](Contracts.resource("/contracts/v1/ranking-record.json")),
      Right(r)
    )
    val payload = RankingEvidence.payload(r)
    assertEquals(payload, Json.canonicalLine(r))
    assert(
      java.util.Arrays.equals(payload.getBytes("UTF-8"), literal.getBytes("UTF-8")),
      s"payload bytes differ from the pinned vector:\n$payload\n$literal"
    )
    assertEquals(RankingEvidence.payloadSha256(payload), N3Sha256)
    assertEquals(IdEncoding.sha256Hex(literal.getBytes("UTF-8")), N3Sha256)
    assertEquals(RankingEvidence.sourceUri(r), N3SourceUri)
    assertEquals(
      StableIds.evidence(EvidenceType.Ranking, N3SourceUri, None, None, None),
      Right(N3EvidenceId)
    )
    // The ev1 entry of the vector file states the same inputs and ID.
    val vectors = doc("vectors").arr.toVector
    assertEquals(vectors.size, 1)
    assertEquals(vectors(0)("kind").str, "ev1")
    assertEquals(
      vectors(0)("inputs"),
      ujson.Arr("RANKING", N3SourceUri, ujson.Null, ujson.Null, ujson.Null)
    )
    assertEquals(vectors(0)("expected").str, N3EvidenceId)
    // RankingEvidence.item produces exactly this item (provenance and score are not ID inputs).
    val prov = rankingEvidence.provenance
    val expected = EvidenceItem(
      evidenceId = N3EvidenceId,
      schemaVersion = 1,
      evidenceType = EvidenceType.Ranking,
      workId = None,
      sourceUri = N3SourceUri,
      chunkId = None,
      graphPath = None,
      score = 1.0,
      text = Some(literal),
      provenance = prov
    )
    assertEquals(RankingEvidence.item(r, prov), Right(expected))
    assertEquals(rankingEvidence, expected)
    assertValid(expected)
    assertEquals(RankingEvidence.record(expected), Right(r))
  }

  test("M2: RANKING item rules") {
    val e = rankingEvidence
    assertRejects(e.copy(text = None), "$.text", "requires text")
    assertRejects(e.copy(text = Some("{}")), "$.text", "not a RankingRecord")
    assertRejects(e.copy(text = Some(Json.canonical(r))), "$.text", "canonical line JSON")
    // A text change without a new sourceUri (and ID) is detected.
    val changed = Json.canonicalLine(r.copy(limit = 3, tiesAtCut = Vector.empty))
    assertRejects(e.copy(text = Some(changed)), "$.sourceUri", "content address")
    // The record's own errors are reported under $.text.
    val bad = r.copy(metricScope = MetricScope.FilterRestricted)
    val badItem = RankingEvidence.item(bad, e.provenance).toOption.get
    assertRejects(badItem, "$.text.metricScope", "WHOLE_WINDOW")
    assertRejects(e.copy(workId = Some(workId)), "$.workId", "RANKING evidence has no workId")
  }

  // -----------------------------------------------------------------------------------------------
  // M2: RANK_POSITION support.
  // -----------------------------------------------------------------------------------------------

  test("M2: RANK_POSITION is the competition rank in a complete, identically filtered ranking") {
    val a = rankAssertion
    assertValid(a)
    assertEquals(RuntimeValidators.rankPositionSupport("$", a, r), Vector.empty)
    def rejects(x: ClaimAssertion, rec: RankingRecord, path: String, frag: String)(using
        munit.Location
    ) = has(RuntimeValidators.rankPositionSupport("$", x, rec), path, frag)
    // Value is the competition rank, never the position.
    rejects(a.copy(value = "3"), r, "$.value", "competition rank 2 (position 3)")
    rejects(a.copy(eligibilityFilters = Vector.empty), r, "$.eligibilityFilters", "TOPIC")
    rejects(a, r.copy(eligibilityFilter = None), "$.eligibilityFilters", "(none)")
    rejects(a.copy(measure = Some("CORENESS")), r, "$.measure", "DISTINCT_COAUTHOR_COUNT")
    rejects(a.copy(windowLabel = Some("w2021-2025")), r, "$.windowLabel", W)
    rejects(a.copy(subjectId = researcherD), r, "$.subjectId", "not among")
    val incomplete = r.copy(complete = false, incompleteReason = Some("CANDIDATE_CAP_EXCEEDED"))
    rejects(a, incomplete, "$.evidenceIds", "incomplete")
    // One ranking: at most one eligibility filter.
    assertRejects(
      a.copy(eligibilityFilters =
        Vector(rankingFilter, EligibilityFilter(FilterKind.Venue, "Example Conference", None))
      ),
      "$.eligibilityFilters",
      "at most one eligibility filter"
    )
  }

  // -----------------------------------------------------------------------------------------------
  // M3: answer against bundle, reason codes.
  // -----------------------------------------------------------------------------------------------

  private def bundleOf(items: Vector[EvidenceItem]): EvidenceBundle = EvidenceBundle(
    bundleId = StableIds.evidenceBundle(queryId, items.map(_.evidenceId)).toOption.get,
    schemaVersion = 1,
    queryId = queryId,
    items = items,
    provenance = runtimeProvenance(IdEncoding.sortedDistinct(items.map(_.evidenceId)))
  )

  private def against(claims: Vector[AnswerClaim], b: EvidenceBundle = rankingBundle) =
    RuntimeValidators.answerAgainstBundle(answerOver(claims).copy(evidenceBundleId = b.bundleId), b)

  test("M3(b): the sample answer is valid on its own and against its bundle") {
    assertValid(rankingBundle)
    assertValid(rankingAnswer)
    assertEquals(RuntimeValidators.answerAgainstBundle(rankingAnswer, rankingBundle), Vector.empty)
  }

  test("M3(b): bundle and query IDs match; every cited ID is in the bundle") {
    has(
      RuntimeValidators.answerAgainstBundle(rankingAnswer, evidenceBundle),
      "$.evidenceBundleId",
      "must equal the bundle's bundleId"
    )
    val otherQuery = StableIds.queryPlan(RuntimeRunId, "Another question?").toOption.get
    has(
      RuntimeValidators
        .answerAgainstBundle(rankingAnswer, rankingBundle.copy(queryId = otherQuery)),
      "$.queryId",
      "must equal the bundle's queryId"
    )
    val es = RuntimeValidators.answerAgainstBundle(rankingAnswer, evidenceBundle)
    has(es, "$.claims[1].evidenceIds[0]", "is not in evidence bundle")
    has(es, "$.claims[1].assertions[0].evidenceIds[0]", "is not in evidence bundle")
  }

  test("M3(b): a VERIFIED assertion cites a DETERMINISTIC item of a type its predicate allows") {
    val collab = answerClaim.assertions.head
    def withEvidence(e: EvidenceItem) =
      claim(
        0,
        ClaimText,
        VerificationStatus.Verified,
        Vector(collab.copy(evidenceIds = Vector(e.evidenceId)))
      )
    // Descriptive context never verifies.
    has(
      against(Vector(withEvidence(chunkEvidence))),
      "$.claims[0].assertions[0].evidenceIds",
      "DETERMINISTIC item of type COAUTHOR_EDGE"
    )
    // Deterministic evidence of another type does not verify a collaboration either.
    has(
      against(Vector(withEvidence(rankingEvidence))),
      "$.claims[0].assertions[0].evidenceIds",
      "COAUTHOR_EDGE"
    )
    assertEquals(against(Vector(withEvidence(edgeEvidence))), Vector.empty)
    // A non-VERIFIED claim may cite only context.
    val partial = claim(
      0,
      ClaimText,
      VerificationStatus.PartiallySupported,
      Vector(collab.copy(evidenceIds = Vector(chunkEvidence.evidenceId)))
    )
    assertEquals(against(Vector(partial)), Vector.empty)
  }

  test("M2/M3(b): RANK_POSITION binds exactly one RANKING item, complete for VERIFIED") {
    val incomplete = RankingEvidence
      .item(
        r.copy(
          complete = false,
          eligibleSetSize = None,
          evaluated = 0L,
          incompleteReason = Some("CANDIDATE_CAP_EXCEEDED"),
          rows = Vector.empty,
          tiesAtCut = Vector.empty
        ),
        rankingEvidence.provenance
      )
      .toOption
      .get
    assertValid(incomplete)
    val b = bundleOf(Vector(edgeEvidence, rankingEvidence, incomplete))
    def rankClaim(ids: Vector[String], s: VerificationStatus) =
      claim(
        1,
        "The tied researcher ranks second.",
        s,
        Vector(rankAssertion.copy(evidenceIds = ids))
      )
    has(
      against(
        Vector(answerClaim, rankClaim(Vector(incomplete.evidenceId), VerificationStatus.Verified)),
        b
      ),
      "$.claims[1].assertions[0].evidenceIds",
      "incomplete"
    )
    val both = IdEncoding.sortedDistinct(Vector(incomplete.evidenceId, rankingEvidence.evidenceId))
    has(
      against(Vector(answerClaim, rankClaim(both, VerificationStatus.Verified)), b),
      "$.claims[1].assertions[0].evidenceIds",
      "exactly one cited RANKING item, got 2"
    )
    // Partially supported: still bound to one ranking, which may be incomplete.
    assertEquals(
      against(
        Vector(
          answerClaim,
          rankClaim(Vector(incomplete.evidenceId), VerificationStatus.PartiallySupported)
        ),
        b
      ),
      Vector.empty
    )
    has(
      against(
        Vector(
          answerClaim,
          rankClaim(Vector(edgeEvidence.evidenceId), VerificationStatus.PartiallySupported)
        ),
        b
      ),
      "$.claims[1].assertions[0].evidenceIds",
      "exactly one cited RANKING item, got 0"
    )
  }

  test("m2: PATH_LENGTH and PATH_HOP follow the cited path's direction (source to target)") {
    val pe = Vector(pathEvidenceItem.evidenceId)
    def pathClaim(a: ClaimAssertion) =
      against(Vector(answerClaim, claim(1, "Path claim.", VerificationStatus.Verified, Vector(a))))
    val length = hopAssertion.copy(
      predicate = ClaimPredicate.PathLength,
      subjectId = researcherB,
      objectId = Some(researcherD),
      value = "2",
      evidenceIds = pe
    )
    assertEquals(pathClaim(length), Vector.empty)
    assertEquals(pathClaim(hopAssertion), Vector.empty)
    val ap = "$.claims[1].assertions[0]"
    // Reversed direction is rejected, never swapped.
    has(
      pathClaim(length.copy(subjectId = researcherD, objectId = Some(researcherB))),
      s"$ap.subjectId",
      "first researcher (source)"
    )
    has(pathClaim(length.copy(value = "3")), s"$ap.value", "hop count 2")
    has(
      pathClaim(hopAssertion.copy(subjectId = researcherD, objectId = Some(researcherA))),
      s"$ap.subjectId",
      "path order"
    )
    has(
      pathClaim(hopAssertion.copy(value = "1")),
      s"$ap.subjectId",
      "PATH_HOP 1 subject must be graphPath(0)"
    )
    has(pathClaim(hopAssertion.copy(value = "3")), s"$ap.value", "1..2")
    // Bound to exactly one GRAPH_PATH item.
    val noPath = hopAssertion.copy(evidenceIds = Vector(edgeEvidence.evidenceId))
    has(pathClaim(noPath), s"$ap.evidenceIds", "exactly one cited GRAPH_PATH item, got 0")
  }

  test("N5: PATH_LENGTH and PATH_HOP need a researcher-only graphPath (R-C9-2)") {
    // A GRAPH_PATH item through a work node stays a valid evidence item (frozen §7.3 rule) ...
    val mixed = Vector(researcherB, workId, researcherD)
    val mixedItem = pathEvidenceItem.copy(
      evidenceId =
        StableIds.evidence(EvidenceType.GraphPath, PathUri, None, None, Some(mixed)).toOption.get,
      graphPath = Some(mixed)
    )
    assertValid(mixedItem)
    // ... but supports no path assertion. Under the old rule this PATH_LENGTH (2 "hops" through a
    // work) and this PATH_HOP (a hop from a work node) were accepted.
    val length = hopAssertion.copy(
      predicate = ClaimPredicate.PathLength,
      subjectId = researcherB,
      objectId = Some(researcherD),
      value = "2",
      evidenceIds = Vector(mixedItem.evidenceId)
    )
    val hop = length.copy(predicate = ClaimPredicate.PathHop, subjectId = workId)
    val msg = "researcher-only graphPath; graphPath(1)"
    has(RuntimeValidators.pathSupport("$", length, mixed), "$.evidenceIds", msg)
    has(RuntimeValidators.pathSupport("$", hop, mixed), "$.evidenceIds", msg)
    // Exactly one error per non-researcher node, and the hop rules are not evaluated.
    val twoBad = Vector(researcherB, workId, venueId, researcherD)
    assertEquals(
      RuntimeValidators.pathSupport("$", length.copy(value = "3"), twoBad).map(_.message),
      Vector(
        s"PATH_LENGTH needs a researcher-only graphPath; graphPath(1) '$workId' is not a " +
          "researcher ID",
        s"PATH_LENGTH needs a researcher-only graphPath; graphPath(2) '$venueId' is not a " +
          "researcher ID"
      )
    )
    has(
      RuntimeValidators.pathSupport("$", length, Vector.empty),
      "$.evidenceIds",
      "empty graphPath"
    )
    // Through the bundle rule, for a VERIFIED claim only.
    val b = bundleOf(Vector(edgeEvidence, mixedItem))
    def pathClaim(a: ClaimAssertion, s: VerificationStatus) =
      against(Vector(answerClaim, claim(1, "Path claim.", s, Vector(a))), b)
    has(
      pathClaim(length, VerificationStatus.Verified),
      "$.claims[1].assertions[0].evidenceIds",
      msg
    )
    assertEquals(pathClaim(length, VerificationStatus.PartiallySupported), Vector.empty)
    // The researcher-only sample path is unaffected.
    assertEquals(RuntimeValidators.pathSupport("$", hopAssertion, graphPath), Vector.empty)
  }

  test("M3(a): a VERIFIED answer carries no reason code admitting missing support") {
    assertEquals(
      AnswerReasonCode.PreventsVerified.map(_.wire),
      Set(
        "RANKING_INCOMPLETE",
        "INSUFFICIENT_EVIDENCE",
        "IDENTITY_AMBIGUOUS",
        "IDENTITY_NOT_FOUND",
        "FILTER_RESTRICTED_METRIC_UNAVAILABLE",
        "SEMANTIC_CONTEXT_ONLY",
        "CLAIM_REMOVED_BY_VERIFICATION"
      )
    )
    AnswerReasonCode.PreventsVerified.foreach { c =>
      assertRejects(
        answerResponse.copy(reasonCodes = Vector(c)),
        "$.verificationStatus",
        s"VERIFIED is not allowed with reason codes that admit missing support: ${c.wire}"
      )
      assertValid(
        answerResponse.copy(
          reasonCodes = Vector(c),
          verificationStatus = VerificationStatus.PartiallySupported,
          uncertainty = Some("Partly supported.")
        )
      )
    }
    // Codes that do not admit missing support are allowed on a VERIFIED answer.
    (AnswerReasonCode.values.toSet -- AnswerReasonCode.PreventsVerified).foreach(c =>
      assertValid(answerResponse.copy(reasonCodes = Vector(c)))
    )
    assertRejects(
      auditRecord.copy(reasonCodes = Vector(AnswerReasonCode.RankingIncomplete)),
      "$.verificationStatus",
      "RANKING_INCOMPLETE"
    )
  }

  test("m5: an AMBIGUOUS or NOT_FOUND resolution needs its IDENTITY_* code and no VERIFIED") {
    val amb = auditRecord.copy(resolutions = Vector(resolutionA, ambiguous))
    assertRejects(amb, "$.resolutions[1].status", "requires reason code IDENTITY_AMBIGUOUS")
    assertRejects(amb, "$.resolutions[1].status", "never gives a VERIFIED answer")
    assertValid(
      amb.copy(
        resolvedResearcherIds = Vector(researcherA),
        verificationStatus = VerificationStatus.PartiallySupported,
        reasonCodes = Vector(AnswerReasonCode.IdentityAmbiguous)
      )
    )
    val nf = auditRecord.copy(
      resolutions = Vector(notFound),
      resolvedResearcherIds = Vector.empty,
      verificationStatus = VerificationStatus.Unsupported,
      abstained = true,
      reasonCodes = Vector(AnswerReasonCode.IdentityAmbiguous)
    )
    assertRejects(nf, "$.resolutions[0].status", "requires reason code IDENTITY_NOT_FOUND")
    assertValid(nf.copy(reasonCodes = Vector(AnswerReasonCode.IdentityNotFound)))
  }
}
