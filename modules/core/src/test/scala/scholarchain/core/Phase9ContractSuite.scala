package scholarchain.core

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.json.{AnswerHash, Json}
import scholarchain.core.model.*
import scholarchain.core.validation.{RuntimeValidators, Validation, ValidationError, Validator}
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.RuntimeValidators.given

/** Phase 9 runtime contracts (work order D9-1; CONTRACTS.md sections 5.17 and 7.3). */
class Phase9ContractSuite extends munit.FunSuite {
  import Samples.*
  import Phase9Samples.*

  private def errs[A: Validator](a: A): Vector[ValidationError] = Validation.errors(a)

  private def assertRejects[A: Validator](a: A, path: String, fragment: String)(using
      munit.Location
  ): Unit = {
    val es = errs(a)
    assert(
      es.exists(e => e.path == path && e.message.contains(fragment)),
      s"expected an error at $path containing '$fragment', got: ${es.mkString("; ")}"
    )
  }

  private def assertValid[A: Validator](a: A)(using munit.Location): Unit =
    assertEquals(errs(a), Vector.empty)

  // -----------------------------------------------------------------------------------------------
  // Enums.
  // -----------------------------------------------------------------------------------------------

  test("H9-2: VerificationStatus is exactly the four README values") {
    assertEquals(
      VerificationStatus.values.toVector.map(_.wire),
      Vector("VERIFIED", "PARTIALLY_SUPPORTED", "UNSUPPORTED", "CONFLICTING")
    )
    assertEquals(
      VerificationStatus.values.toVector.filter(_.requiresEvidence).map(_.wire),
      Vector("VERIFIED", "PARTIALLY_SUPPORTED", "CONFLICTING")
    )
    Vector("SUPPORTED", "CONTRADICTED", "UNVERIFIABLE").foreach { old =>
      val r = Json.parse[VerificationStatus](s"\"$old\"")
      assert(r.left.exists(_.contains(s"unknown VerificationStatus value '$old'")), r)
    }
  }

  test("QueryOperation: README planner operations appended; existing ordinals unchanged") {
    assertEquals(
      QueryOperation.values.toVector.map(v => v.ordinal -> v.wire),
      Vector(
        0 -> "RESEARCHER_LOOKUP",
        1 -> "COAUTHOR_BREADTH",
        2 -> "MAXIMUM_TEAM_SIZE",
        3 -> "DIRECT_COLLABORATION",
        4 -> "SHORTEST_PATH",
        5 -> "CONNECTED_COMPONENT",
        6 -> "COMMUNITY",
        7 -> "BRIDGE_RESEARCHERS",
        8 -> "TEMPORAL_CHANGE",
        9 -> "TOPIC_PROFILE",
        10 -> "INSTITUTION_PROFILE",
        11 -> "EVIDENCE_LOOKUP",
        12 -> "RESEARCHER_RANKING",
        13 -> "SEMANTIC_EXPLANATION"
      )
    )
  }

  test("EvidenceType: COMMUNITY and RANKING appended; only TEXT_CHUNK is descriptive") {
    assertEquals(
      EvidenceType.values.toVector.map(v => v.ordinal -> v.wire),
      Vector(
        0 -> "WORK_METADATA",
        1 -> "AUTHORSHIP",
        2 -> "COAUTHOR_EDGE",
        3 -> "GRAPH_PATH",
        4 -> "TEXT_CHUNK",
        5 -> "METRIC",
        6 -> "MATCH_DECISION",
        7 -> "AFFILIATION",
        8 -> "TOPIC_ASSIGNMENT",
        9 -> "COMMUNITY",
        10 -> "RANKING"
      )
    )
    assertEquals(
      EvidenceType.values.toVector.filter(_.evidenceClass == EvidenceClass.Descriptive),
      Vector(EvidenceType.TextChunk)
    )
    assertEquals(EvidenceType.Ranking.evidenceClass, EvidenceClass.Deterministic)
    assertEquals(EvidenceType.Community.evidenceClass, EvidenceClass.Deterministic)
  }

  test("existing ev1: IDs are unchanged; the new types give their own IDs") {
    // Frozen values (answer-claim.json, query-audit-record.json).
    assertEquals(
      edgeEvidence.evidenceId,
      "ev1:b51ca6e4c416e150aa60e35aa4605e2dca3dec6c056d07859ab04f73c80fa016"
    )
    assertEquals(
      chunkEvidence.evidenceId,
      "ev1:1b4029b1657bb6a3f69892627f2adc1cbfdc609a50a7188c0f0453633452f2df"
    )
    val uri = "s3://example-derived-bucket-placeholder/derived/communities/part-00000.json"
    val ids = Vector(EvidenceType.Community, EvidenceType.Ranking, EvidenceType.Metric).map(t =>
      StableIds.evidence(t, uri, None, None, None).toOption.get
    )
    assertEquals(ids.distinct.size, 3)
    ids.foreach(i => assert(StableIds.validate(IdKind.Evidence, i).isRight, i))
  }

  // -----------------------------------------------------------------------------------------------
  // JSON.
  // -----------------------------------------------------------------------------------------------

  test("M4 (a): the Phase 9 keys are always written and required on read") {
    val claimKeys = ujson.read(Json.compact(answerClaim)).obj.keySet
    assertEquals(claimKeys.size, answerClaim.productArity)
    val bare = answerClaim.copy(assertions = Vector.empty)
    assert(ujson.read(Json.compact(bare)).obj.contains("assertions"))
    val answerKeys = ujson.read(Json.compact(answerResponse)).obj.keySet
    assertEquals(answerKeys.size, answerResponse.productArity)
    assert(ujson.read(Json.compact(answerResponse)).obj.contains("abstained"))
    // A missing key is a read error that names the key (section 9.1); no reader default.
    def missing[A: upickle.default.ReadWriter](json: String, key: String)(using munit.Location) = {
      val o = ujson.read(json).obj
      o.remove(key)
      val r = Json.parse[A](ujson.write(o))
      assert(r.left.exists(_.contains(key)), s"expected a read error naming '$key', got $r")
    }
    missing[AnswerClaim](Json.compact(answerClaim), "assertions")
    missing[AnswerResponse](Json.compact(answerResponse), "reasonCodes")
    missing[AnswerResponse](Json.compact(answerResponse), "abstained")
    missing[AnswerClaim](Json.compact(answerClaim), "uncertainty")
    // A missing nested claim key fails the whole answer.
    val a = ujson.read(Json.compact(answerResponse)).obj
    a("claims").arr(0).obj.remove("assertions")
    assert(Json.parse[AnswerResponse](ujson.write(a)).left.exists(_.contains("assertions")))
  }

  test("round trips: assertion, resolution, audit record, abstained answer") {
    def rt[A: upickle.default.ReadWriter](a: A)(using munit.Location): Unit = {
      assertEquals(Json.parse[A](Json.compact(a)), Right(a))
      assertEquals(Json.parse[A](Json.canonical(a)), Right(a))
      assertEquals(Json.parse[A](Json.canonicalLine(a)), Right(a))
    }
    rt(answerClaim.assertions.head)
    rt(EligibilityFilter(FilterKind.Topic, "distributed systems", Some(topicId)))
    rt(resolutionA)
    rt(ambiguous)
    rt(notFound)
    rt(auditRecord)
    rt(abstainedAnswer)
    rt(
      auditRecord.copy(modelId = "example-model", inputTokens = Some(12L), outputTokens = Some(3L))
    )
  }

  test("an unknown predicate, scope, status or reason code is rejected on read") {
    val js = ujson.read(Json.compact(answerClaim.assertions.head)).obj
    js("predicate") = ujson.Str("TEAM_SIZE")
    assert(Json.parse[ClaimAssertion](ujson.write(js)).left.exists(_.contains("ClaimPredicate")))
    assert(Json.parse[MetricScope]("\"TOPIC_RESTRICTED\"").isLeft)
    assert(Json.parse[ResolutionStatus]("\"MAYBE\"").isLeft)
    assert(Json.parse[AnswerReasonCode]("\"OTHER\"").isLeft)
  }

  // -----------------------------------------------------------------------------------------------
  // Claim values and assertions.
  // -----------------------------------------------------------------------------------------------

  test("ClaimValues: canonical INTEGER, DECIMAL (scale 4, HALF_UP), YEAR renderings") {
    assertEquals(ClaimValues.integer(0), Right("0"))
    assertEquals(ClaimValues.integer(142), Right("142"))
    assert(ClaimValues.integer(-1).isLeft)
    assertEquals(ClaimValues.decimal(4.6), Right("4.6000"))
    assertEquals(ClaimValues.decimal(55.0 / 12.0), Right("4.5833"))
    assertEquals(ClaimValues.decimal(0.00005), Right("0.0001"))
    assertEquals(ClaimValues.decimal(0.0), Right("0.0000"))
    assert(ClaimValues.decimal(Double.NaN).isLeft)
    assert(ClaimValues.decimal(-0.5).isLeft)
    assertEquals(ClaimValues.wholeNumber(211.0), Right("211"))
    assert(ClaimValues.wholeNumber(2.5).isLeft)
    assertEquals(ClaimValues.year(2024), Right("2024"))
    assert(ClaimValues.year(999).isLeft)
  }

  private val W = "w2020-2025"
  private val E = Vector(edgeEvidence.evidenceId)
  private val community = researcherA // a community ID is a researcher ID (section 5.15)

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
      E
    )

  /** One valid assertion per predicate. */
  private val validByPredicate: Map[ClaimPredicate, ClaimAssertion] = {
    import ClaimPredicate.*
    Map(
      PublicationCount -> asr(researcherA, PublicationCount, "87"),
      DistinctCoauthorCount -> asr(researcherA, DistinctCoauthorCount, "142"),
      TotalCoauthorOccurrences -> asr(researcherA, TotalCoauthorOccurrences, "400"),
      AverageCoauthorsPerPaper -> asr(researcherA, AverageCoauthorsPerPaper, "4.5977"),
      MaximumCoauthorsOnOnePaper -> asr(researcherA, MaximumCoauthorsOnOnePaper, "27"),
      MaximumTeamWork -> asr(researcherA, MaximumTeamWork, workId),
      WorkAuthorCount -> asr(workId, WorkAuthorCount, "28"),
      WeightedDegree -> asr(researcherA, WeightedDegree, "211"),
      ComponentMembership -> asr(researcherB, ComponentMembership, researcherA),
      ComponentSize -> asr(researcherA, ComponentSize, "2"),
      CommunityMembership -> asr(researcherB, CommunityMembership, community),
      CommunitySize -> asr(community, CommunitySize, "2"),
      BridgeScore -> asr(
        researcherA,
        BridgeScore,
        "0.5000",
        measure = Some("PARTICIPATION_COEFFICIENT")
      ),
      Coreness -> asr(researcherA, Coreness, "1"),
      DirectCollaboration -> asr(researcherA, DirectCollaboration, "2", Some(researcherB)),
      PathLength -> asr(researcherB, PathLength, "1", Some(researcherA)),
      PathHop -> asr(researcherB, PathHop, "1", Some(researcherA)),
      RankPosition -> asr(
        researcherA,
        RankPosition,
        "1",
        measure = Some("DISTINCT_COAUTHOR_COUNT")
      ),
      IdentityResolution -> asr(researcherA, IdentityResolution, "Josiah Carberry"),
      WorkTitle -> asr(workId, WorkTitle, "A Synthetic Title"),
      WorkYear -> asr(workId, WorkYear, "2024"),
      TopicOf -> asr(workId, TopicOf, topicId),
      InstitutionOf -> asr(researcherA, InstitutionOf, institutionId),
      AuthoredWork -> asr(researcherA, AuthoredWork, workId),
      WorkVenue -> asr(workId, WorkVenue, venueId),
      CrossCommunityEdge -> asr(researcherA, CrossCommunityEdge, "3", Some(researcherB)),
      SupportingWork -> asr(researcherA, SupportingWork, workId, Some(researcherB)),
      IdentityMatchConfidence -> asr(researcherA, IdentityMatchConfidence, "0.9700")
    )
  }

  test("every predicate has a valid example; required predicates are distinct values") {
    assertEquals(validByPredicate.keySet, ClaimPredicate.values.toSet)
    validByPredicate.values.foreach(a => assertValid(a))
    // M_r (coauthors) and the author count of a work are different predicates and subjects.
    val m = ClaimPredicate.MaximumCoauthorsOnOnePaper
    val n = ClaimPredicate.WorkAuthorCount
    assertNotEquals(m.wire, n.wire)
    assertEquals(m.subject, AssertionRole.Researcher)
    assertEquals(n.subject, AssertionRole.Work)
    assertEquals(n.minValue, 1L)
    assertEquals(
      ClaimPredicate.values.toVector.map(_.wire).toSet,
      Set(
        "PUBLICATION_COUNT",
        "DISTINCT_COAUTHOR_COUNT",
        "TOTAL_COAUTHOR_OCCURRENCES",
        "AVERAGE_COAUTHORS_PER_PAPER",
        "MAXIMUM_COAUTHORS_ON_ONE_PAPER",
        "MAXIMUM_TEAM_WORK",
        "WORK_AUTHOR_COUNT",
        "WEIGHTED_DEGREE",
        "COMPONENT_MEMBERSHIP",
        "COMPONENT_SIZE",
        "COMMUNITY_MEMBERSHIP",
        "COMMUNITY_SIZE",
        "BRIDGE_SCORE",
        "CORENESS",
        "DIRECT_COLLABORATION",
        "PATH_LENGTH",
        "PATH_HOP",
        "RANK_POSITION",
        "IDENTITY_RESOLUTION",
        "WORK_TITLE",
        "WORK_YEAR",
        "TOPIC",
        "INSTITUTION",
        "AUTHORED_WORK",
        "WORK_VENUE",
        "CROSS_COMMUNITY_EDGE",
        "SUPPORTING_WORK",
        "IDENTITY_MATCH_CONFIDENCE"
      )
    )
  }

  test("assertion subject, object and value formats are enforced") {
    import ClaimPredicate.*
    assertRejects(asr(researcherA, WorkAuthorCount, "28"), "$.subjectId", "")
    assertRejects(asr(workId, WorkAuthorCount, "0"), "$.value", "at least 1")
    assertRejects(asr(researcherA, PublicationCount, "087"), "$.value", "leading zeros")
    assertRejects(asr(researcherA, PublicationCount, "-1"), "$.value", "non-negative INTEGER")
    assertRejects(asr(researcherA, PublicationCount, "4.0"), "$.value", "INTEGER")
    assertRejects(asr(researcherA, AverageCoauthorsPerPaper, "4.6"), "$.value", "exactly 4")
    assertRejects(asr(workId, WorkYear, "999"), "$.value", "YEAR")
    assertRejects(asr(workId, WorkYear, "0999"), "$.value", "YEAR")
    assertRejects(asr(researcherA, MaximumTeamWork, researcherB), "$.value", "")
    assertRejects(asr(workId, WorkTitle, " padded"), "$.value", "leading or trailing")
    assertRejects(asr(workId, WorkTitle, "line\nbreak"), "$.value", "control characters")
    assertRejects(asr(workId, WorkTitle, "x" * 1001), "$.value", "at most 1000")
    assertRejects(asr(workId, WorkTitle, "é"), "$.value", "NFC")
    assertRejects(asr(researcherA, PathLength, "1"), "$.objectId", "requires an objectId")
    assertRejects(asr(researcherA, Coreness, "1", Some(researcherB)), "$.objectId", "no objectId")
    assertRejects(
      asr(researcherA, PathHop, "1", Some(researcherA)),
      "$.objectId",
      "must differ from subjectId"
    )
    // Direct collaboration is an undirected pair: canonical order, never swapped.
    assertRejects(
      asr(researcherB, DirectCollaboration, "2", Some(researcherA)),
      "$.objectId",
      "canonical order"
    )
    // A path hop keeps path order.
    assertValid(asr(researcherA, PathHop, "2", Some(researcherB)))
  }

  test("assertion measure rules: bridge measure, ranking key, none otherwise") {
    import ClaimPredicate.*
    assertRejects(asr(researcherA, BridgeScore, "0.5000"), "$.measure", "requires a bridge measure")
    assertRejects(
      asr(researcherA, BridgeScore, "0.5000", measure = Some("WEIGHTED_DEGREE")),
      "$.measure",
      "bridge measure"
    )
    assertRejects(asr(researcherA, RankPosition, "1"), "$.measure", "ranking key")
    assertRejects(
      asr(researcherA, RankPosition, "1", measure = Some("BETWEENNESS")),
      "$.measure",
      "ranking key"
    )
    // D9-2 (M2): only rankable metrics; one name per bridge ranking (BRIDGE_SCORE).
    assertValid(asr(researcherA, RankPosition, "3", measure = Some("BRIDGE_SCORE")))
    Vector("COMMUNITIES_CONNECTED", "PARTICIPATION_COEFFICIENT", "CROSS_COMMUNITY_DEGREE").foreach(
      m =>
        assertRejects(
          asr(researcherA, RankPosition, "3", measure = Some(m)),
          "$.measure",
          "rankable CollaborationMetric"
        )
    )
    Vector("JOINT_PUBLICATION_COUNT", "SHORTEST_PATH_LENGTH", "COMPONENT_ID", "COMMUNITY_ID")
      .foreach(m =>
        assertRejects(
          asr(researcherA, RankPosition, "1", measure = Some(m)),
          "$.measure",
          "rankable"
        )
      )
    Rankings.RankableMetrics.foreach(m =>
      assertValid(asr(researcherA, RankPosition, "1", measure = Some(m.wire)))
    )
    assertRejects(
      asr(researcherA, Coreness, "1", measure = Some("CORENESS")),
      "$.measure",
      "takes no measure"
    )
  }

  test("S3: window and metric scope; FILTER_RESTRICTED rejected; eligibility filters separate") {
    import ClaimPredicate.*
    val c = asr(researcherA, DistinctCoauthorCount, "142")
    assertRejects(c.copy(windowLabel = None), "$.windowLabel", "requires a windowLabel")
    assertRejects(c.copy(windowLabel = Some("all")), "$.windowLabel", "not windowed")
    assertRejects(c.copy(windowLabel = Some("2020-2025")), "$.windowLabel", "w<start>-<end>")
    assertRejects(c.copy(metricScope = None), "$.metricScope", "requires a metricScope")
    assertRejects(
      c.copy(metricScope = Some(MetricScope.FilterRestricted)),
      "$.metricScope",
      "FILTER_RESTRICTED metrics are not computed (decision S3, limitation L9-1)"
    )
    val t = asr(workId, WorkTitle, "A Synthetic Title")
    assertRejects(t.copy(windowLabel = Some(W)), "$.windowLabel", "is not windowed")
    assertRejects(
      t.copy(metricScope = Some(MetricScope.WholeWindow)),
      "$.metricScope",
      "is not a metric"
    )
    // A topic filter that selected the researcher: the count stays WHOLE_WINDOW.
    val selected = c.copy(eligibilityFilters =
      Vector(EligibilityFilter(FilterKind.Topic, "distributed systems", Some(topicId)))
    )
    assertValid(selected)
    assertEquals(selected.metricScope, Some(MetricScope.WholeWindow))
    assertRejects(
      c.copy(eligibilityFilters = Vector(EligibilityFilter(FilterKind.Venue, "x", Some(topicId)))),
      "$.eligibilityFilters[0].resolvedId",
      ""
    )
    assertRejects(
      c.copy(eligibilityFilters = Vector.fill(2)(selected.eligibilityFilters.head)),
      "$.eligibilityFilters",
      "duplicates"
    )
    assertRejects(
      c.copy(eligibilityFilters = Vector(EligibilityFilter(FilterKind.Institution, " ", None))),
      "$.eligibilityFilters[0].value",
      "blank"
    )
    assertEquals(MetricScope.values.toVector.filter(_.computed), Vector(MetricScope.WholeWindow))
  }

  test("assertion evidence: non-empty, sorted, distinct, and a subset of the claim's") {
    val a = answerClaim.assertions.head
    assertRejects(a.copy(evidenceIds = Vector.empty), "$.evidenceIds", "must cite evidence")
    val two = evidenceIds
    assertRejects(a.copy(evidenceIds = two.sorted.reverse), "$.evidenceIds[1]", "sorted")
    val notCited = answerClaim.copy(assertions = Vector(a.copy(evidenceIds = two.sorted)))
    val chunkIndex = two.sorted.indexOf(chunkEvidence.evidenceId)
    assertRejects(
      notCited,
      s"$$.assertions[0].evidenceIds[$chunkIndex]",
      "is not among the claim's evidenceIds"
    )
    assertRejects(
      answerClaim.copy(assertions = Vector(a.copy(value = "02"))),
      "$.assertions[0].value",
      "leading zeros"
    )
  }

  test("a VERIFIED claim states at least one typed assertion; other statuses need none") {
    val c = answerClaim.copy(assertions = Vector.empty)
    assertRejects(c, "$.assertions", "VERIFIED requires at least one typed assertion")
    assertValid(
      c.copy(
        verificationStatus = VerificationStatus.PartiallySupported,
        uncertainty = Some("Only the count is supported.")
      )
    )
    assertValid(
      c.copy(
        verificationStatus = VerificationStatus.Conflicting,
        uncertainty = Some("The cited edge records 3 works, not 2.")
      )
    )
  }

  // -----------------------------------------------------------------------------------------------
  // Researcher resolution.
  // -----------------------------------------------------------------------------------------------

  test("resolution: RESOLVED selects one of its candidates") {
    assertValid(resolutionA)
    assertValid(resolutionB)
    assertRejects(
      resolutionA.copy(selectedResearcherId = None),
      "$.selectedResearcherId",
      "RESOLVED requires a selection"
    )
    assertRejects(
      resolutionA.copy(selectedResearcherId = Some(researcherB)),
      "$.selectedResearcherId",
      "not one of the candidates"
    )
    assertRejects(
      resolutionA.copy(candidates = Vector.empty),
      "$.candidates",
      "RESOLVED requires at least one candidate"
    )
  }

  test("resolution: AMBIGUOUS has at least two candidates and no selection") {
    assertValid(ambiguous)
    assertRejects(
      ambiguous.copy(candidates = ambiguous.candidates.take(1)),
      "$.candidates",
      "AMBIGUOUS requires at least two candidates, got 1"
    )
    assertRejects(
      ambiguous.copy(selectedResearcherId = Some(researcherA)),
      "$.selectedResearcherId",
      "AMBIGUOUS must not select"
    )
    assertRejects(
      ambiguous.copy(candidates = ambiguous.candidates.reverse),
      "$.candidates[1]",
      "confidence descending"
    )
    val tie = ambiguous.candidates.map(_.copy(confidence = 0.5))
    assertValid(ambiguous.copy(candidates = tie))
    assertRejects(ambiguous.copy(candidates = tie.reverse), "$.candidates[1]", "researcherId")
    assertRejects(
      ambiguous.copy(candidates = Vector.fill(2)(ambiguous.candidates.head)),
      "$.candidates",
      "duplicates"
    )
  }

  test("resolution: NOT_FOUND has no candidate and no selection") {
    assertValid(notFound)
    assertRejects(
      notFound.copy(candidates = resolutionA.candidates),
      "$.candidates",
      "NOT_FOUND has no candidates, got 1"
    )
    assertRejects(
      notFound.copy(selectedResearcherId = Some(researcherA)),
      "$.selectedResearcherId",
      "NOT_FOUND must not select"
    )
    assertRejects(notFound.copy(mention = " "), "$.mention", "blank")
  }

  test("resolution candidates: IDs, context, confidence, evidence") {
    val c = resolutionA.candidates.head
    assertRejects(c.copy(researcherId = workId), "$.researcherId", "")
    assertRejects(c.copy(confidence = 1.2), "$.confidence", "outside [0, 1]")
    assertRejects(c.copy(evidenceIds = Vector.empty), "$.evidenceIds", "must cite evidence")
    assertRejects(
      c.copy(coauthorContextIds = Vector(researcherA)),
      "$.coauthorContextIds",
      "the candidate itself"
    )
    assertRejects(
      c.copy(affiliationInstitutionIds = Vector(topicId)),
      "$.affiliationInstitutionIds[0]",
      ""
    )
    assertRejects(c.copy(displayName = ""), "$.displayName", "blank")
    assertRejects(
      c.copy(sourceIdentifiers = Vector(ExternalId("orcid", "not-an-orcid"))),
      "$.sourceIdentifiers[0].id",
      ""
    )
  }

  // -----------------------------------------------------------------------------------------------
  // Abstention.
  // -----------------------------------------------------------------------------------------------

  test("abstention: UNSUPPORTED, a reason code, an uncertainty statement, no VERIFIED claim") {
    assertValid(abstainedAnswer)
    assertRejects(
      abstainedAnswer.copy(verificationStatus = VerificationStatus.PartiallySupported),
      "$.verificationStatus",
      "an abstained answer must be UNSUPPORTED, got PARTIALLY_SUPPORTED"
    )
    assertRejects(
      abstainedAnswer.copy(reasonCodes = Vector.empty),
      "$.reasonCodes",
      "requires at least one reason code"
    )
    assertRejects(
      abstainedAnswer.copy(uncertainty = None),
      "$.uncertainty",
      "an abstained answer requires an uncertainty statement"
    )
    assertRejects(
      abstainedAnswer.copy(claims = Vector(answerClaim)),
      "$.claims[0].verificationStatus",
      "no VERIFIED claim"
    )
    assertRejects(
      abstainedAnswer.copy(reasonCodes = Vector.fill(2)(AnswerReasonCode.IdentityAmbiguous)),
      "$.reasonCodes",
      "duplicates"
    )
    // A non-abstained partial answer may carry reason codes.
    val partial = answerResponse.copy(
      verificationStatus = VerificationStatus.PartiallySupported,
      uncertainty = Some("The ranking stopped at its candidate cap."),
      reasonCodes = Vector(AnswerReasonCode.RankingIncomplete)
    )
    assertValid(partial)
    assertEquals(AnswerReasonCode.values.size, 11)
  }

  // -----------------------------------------------------------------------------------------------
  // Plan parameters.
  // -----------------------------------------------------------------------------------------------

  private def planWith(params: Map[String, String]): QueryPlan =
    queryPlan.copy(steps = Vector(QueryStep(QueryOperation.ResearcherRanking, params)))

  test("plan parameters: only allowlisted keys") {
    assertValid(queryPlan)
    assertRejects(
      planWith(Map("names" -> "Josiah Carberry|Alex Sample")),
      "$.steps[0].parameters.names",
      "'names' is not an allowlisted plan parameter key"
    )
    assertRejects(
      planWith(Map("cypher" -> "MATCH (n) RETURN n")),
      "$.steps[0].parameters.cypher",
      "not an allowlisted"
    )
    assertEquals(PlanParameters.Keys.distinct.size, 16)
  }

  test("plan parameters: every allowlisted key accepts a value of its format") {
    val valid = Map(
      "researcherName" -> "Josiah Carberry",
      "researcherId" -> researcherA,
      "secondResearcherName" -> "Alex Sample",
      "secondResearcherId" -> researcherB,
      "metric" -> "DISTINCT_COAUTHOR_COUNT",
      "bridgeMeasure" -> "PARTICIPATION_COEFFICIENT",
      "limit" -> "10",
      "windowStartYear" -> "2015",
      "windowEndYear" -> "2026",
      "fromWindow" -> "w2016-2020",
      "toWindow" -> "w2021-2026",
      "topic" -> "distributed systems",
      "venue" -> "Example Conference",
      "institution" -> "Example University",
      "communityId" -> researcherA,
      "maxHops" -> "3"
    )
    assertEquals(valid.keySet, PlanParameters.Keys.toSet)
    assertValid(planWith(valid))
    // Values are data: query-language text in a name is just a (valid) name string.
    assertValid(planWith(Map("researcherName" -> "MATCH (n) DETACH DELETE n")))
  }

  test("plan parameters: invalid values are rejected per key") {
    val at = "$.steps[0].parameters."
    def bad(k: String, v: String, frag: String)(using munit.Location) =
      assertRejects(planWith(Map(k -> v)), at + k, frag)
    bad("metric", "TEAM_SIZE", "CollaborationMetric")
    bad("bridgeMeasure", "BETWEENNESS", "BridgeMeasure")
    bad("limit", "0", "1..100")
    bad("limit", "101", "1..100")
    bad("limit", "010", "1..100")
    bad("limit", "ten", "1..100")
    bad("maxHops", "4", "1..3")
    bad("maxHops", "0", "1..3")
    bad("windowStartYear", "15", "four-digit year")
    bad("fromWindow", "2015-2020", "w<start>-<end>")
    bad("researcherId", "Josiah Carberry", "")
    bad("communityId", workId, "")
    bad("topic", " distributed", "leading or trailing")
    bad("researcherName", "a\u0000b", "control characters")
    bad("venue", "v" * 201, "at most 200")
  }

  // -----------------------------------------------------------------------------------------------
  // Audit record and answer hash.
  // -----------------------------------------------------------------------------------------------

  test("answer hash: SHA-256 of the canonical line JSON of the answer") {
    val form = AnswerHash.canonicalForm(answerResponse)
    assert(!form.contains("\n"))
    assertEquals(form, Json.canonicalLine(answerResponse))
    // Independently recomputed with Python json.dumps(sort_keys=True, separators=(',', ':')).
    assertEquals(answerSha256, "e01f7b07b1e3b4bbedb84140ce2ea678c6373dcc379828797df7043fa52a735f")
    assertNotEquals(AnswerHash.sha256(answerResponse.copy(abstained = true)), answerSha256)
  }

  test("audit record: keys, plan, resolutions, evidence and windows") {
    val r = auditRecord
    assertValid(r)
    assertRejects(r.copy(queryId = answerResponse.answerId), "$.queryId", "")
    assertRejects(r.copy(answerId = queryId), "$.answerId", "")
    val otherPlan = queryPlan.copy(
      question = "Another question?",
      queryId = StableIds.queryPlan(RuntimeRunId, "Another question?").toOption.get
    )
    assertRejects(r.copy(plan = otherPlan), "$.plan.queryId", "must equal the audit queryId")
    assertRejects(
      r.copy(plan = queryPlan.copy(steps = Vector.empty)),
      "$.plan.steps",
      "must not be empty"
    )
    assertRejects(
      r.copy(resolvedResearcherIds = r.resolvedResearcherIds.reverse),
      "$.resolvedResearcherIds[1]",
      "sorted"
    )
    assertRejects(
      r.copy(resolvedResearcherIds = Vector(researcherA)),
      "$.resolutions[1].selectedResearcherId",
      "missing from resolvedResearcherIds"
    )
    assertRejects(
      r.copy(resolutions = Vector(ambiguous.copy(selectedResearcherId = Some(researcherA)))),
      "$.resolutions[0].selectedResearcherId",
      "AMBIGUOUS must not select"
    )
    assertRejects(r.copy(evidenceIds = r.evidenceIds.reverse), "$.evidenceIds[1]", "sorted")
    assertRejects(r.copy(evidenceBundleId = queryId), "$.evidenceBundleId", "")
    assertRejects(r.copy(windowLabels = Vector("all")), "$.windowLabels[0]", "not windowed")
    assertRejects(
      r.copy(metricPolicyVersions = Map("graph" -> " ")),
      "$.metricPolicyVersions.graph",
      ""
    )
  }

  test("audit record: graph run, model, tokens, latency, hash, timestamp, provenance") {
    val r = auditRecord
    assertRejects(r.copy(graphRunId = "run-x"), "$.graphRunId", "")
    assertRejects(
      r.copy(graphRunId = RuntimeRunId),
      "$.provenance.upstreamSnapshots",
      "must list the graph run's snapshot"
    )
    assertRejects(
      r.copy(inputTokens = Some(5L)),
      "$.inputTokens",
      "offline-deterministic path calls no model"
    )
    assertValid(r.copy(modelId = "example-model", inputTokens = Some(5L), outputTokens = None))
    assertRejects(
      r.copy(modelId = "example-model", outputTokens = Some(-1L)),
      "$.outputTokens",
      "must not be negative"
    )
    assertRejects(r.copy(modelId = ""), "$.modelId", "must not be empty")
    assertRejects(
      r.copy(stageLatencyMs = r.stageLatencyMs + ("verify" -> 31L)),
      "$.stageLatencyMs.verify",
      "exceeds totalLatencyMs 30"
    )
    assertRejects(r.copy(totalLatencyMs = -1L), "$.totalLatencyMs", "must not be negative")
    assertRejects(
      r.copy(jsonSchemaVersions = Map.empty),
      "$.jsonSchemaVersions",
      "must not be empty"
    )
    assertRejects(
      r.copy(answerSha256 = answerSha256.toUpperCase),
      "$.answerSha256",
      "lowercase hex"
    )
    assertRejects(r.copy(recordedAt = "2026-11-24 12:00"), "$.recordedAt", "ISO-8601")
    assertRejects(
      r.copy(provenance = r.provenance.copy(sourceType = SourceType.Dblp)),
      "$.provenance.sourceType",
      "SCHOLARCHAIN"
    )
    val otherRun = "run1:00000000-0000-4000-8000-000000000001"
    assertRejects(
      r.copy(provenance =
        r.provenance.copy(runId = otherRun, snapshot = "run-00000000-0000-4000-8000-000000000001")
      ),
      "$.plan.provenance.runId",
      "same runId"
    )
  }

  test("audit record: abstention rules match the answer's") {
    val r = auditRecord.copy(abstained = true)
    assertRejects(r, "$.verificationStatus", "must be UNSUPPORTED")
    assertRejects(r, "$.reasonCodes", "requires at least one reason code")
    assertValid(
      r.copy(
        verificationStatus = VerificationStatus.Unsupported,
        reasonCodes = Vector(AnswerReasonCode.IdentityAmbiguous)
      )
    )
    assertRejects(
      auditRecord.copy(reasonCodes = Vector.fill(2)(AnswerReasonCode.ModelUnavailable)),
      "$.reasonCodes",
      "duplicates"
    )
  }

  test("validators are reachable through RuntimeValidators for every new type") {
    assertEquals(RuntimeValidators.claimAssertion("$", answerClaim.assertions.head), Vector.empty)
    assertEquals(RuntimeValidators.planParameters("$", Map.empty), Vector.empty)
    assertEquals(
      RuntimeValidators.roleKinds(AssertionRole.Community),
      StableIds.ResearcherKinds
    )
  }
}
