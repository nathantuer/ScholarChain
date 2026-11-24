package scholarchain.core

import scholarchain.core.ids.{IdEncoding, IdKind, StableIds}
import scholarchain.core.json.{Json, ResearcherMetricsReader}
import scholarchain.core.layout.RunCompletion
import scholarchain.core.model.*
import scholarchain.core.validation.{GraphValidators, Validation, Validator}
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.GraphValidators.given

/**
 * Phase 6 contracts (CONTRACTS.md sections 5.12-5.16, 6.4; approved 2026-11-21 (G6-0, DP-4/DP-6)):
 * frozen examples outside `contracts/v1`, codecs, and one failing case per validator rule, each
 * asserting its path and message.
 */
class Phase6ContractSuite extends munit.FunSuite {

  private val S = Phase6Samples

  /** Asserts that `a` fails at exactly `path` with a message containing `msg`. */
  private def fails[A: Validator](a: A, path: String, msg: String)(using munit.Location): Unit = {
    val es = Validation.errors(a)
    assert(es.exists(e => e.path == path && e.message.contains(msg)), es.mkString("\n"))
  }

  private def valid[A: Validator](a: A)(using munit.Location): Unit =
    assertEquals(Validation.errors(a), Vector.empty)

  // ---------------------------------------------------------------------------------------------
  // Frozen examples outside contracts/v1.
  // ---------------------------------------------------------------------------------------------

  test("ResearcherMetrics v2: frozen example in its own directory, field set pinned") {
    val c = Contracts.v2.head
    val frozen = Contracts.resource(Contracts.DirV2 + c.file)
    val parsed = Json.parseValidated[ResearcherMetricsV2](frozen)
    assertEquals(parsed, Right(S.metricsV2))
    assertEquals(Json.canonical(S.metricsV2), frozen)
    assertEquals(Json.parse[ResearcherMetricsV2](Json.compact(S.metricsV2)), Right(S.metricsV2))
    assertEquals(ujson.read(frozen)("schemaVersion").num, 2.0)
    val pinned = ujson.read(Contracts.resource(Contracts.DirV2 + "field-sets.json")).obj
    assertEquals(pinned.keySet.toSet, Contracts.v2.map(_.file).toSet)
    val expected = pinned(c.file).arr.toVector.map(_.str)
    assertEquals(ujson.read(frozen).obj.keys.toVector.sorted, expected)
    assertEquals(S.metricsV2.productElementNames.toVector.sorted, expected)
    // v2 = v1 plus exactly the seven section 5.14 fields.
    val v1 = Samples.researcherMetrics.productElementNames.toSet
    assertEquals(
      expected.toSet -- v1,
      Set(
        "windowLabel",
        "maxTeamWorkIds",
        "maxTeamWorkIdsComplete",
        "maxTeamWorksRef",
        "ambiguousCoauthorLinks",
        "bridgeMeasure",
        "identityStatus"
      )
    )
    assert(v1.subsetOf(expected.toSet))
  }

  test("ResearcherMetrics reader dispatches on schemaVersion and keeps the v1 codec") {
    val v1 = Contracts.resource(Contracts.Dir + "researcher-metrics.json")
    val v2 = Contracts.resource(Contracts.DirV2 + "researcher-metrics.json")
    assertEquals(ResearcherMetricsReader.parseValidated(v1), Right(Left(Samples.researcherMetrics)))
    assertEquals(ResearcherMetricsReader.parseValidated(v2), Right(Right(S.metricsV2)))
    assertEquals(ResearcherMetricsReader.parse(v2), Right(Right(S.metricsV2)))
    val v3 = v2.replace("\"schemaVersion\": 2", "\"schemaVersion\": 3")
    assert(ResearcherMetricsReader.parse(v3).left.exists(_.contains("schema version 3")))
    // A v2 record read as v1 is rejected by the v1 validator (section 9.1), never misread.
    val asV1 = Json.parseValidated[ResearcherMetrics](v2)
    assert(asV1.left.exists(_.exists(_.message.contains("unsupported schema version 2"))), asV1)
    // A v1 record under the v2 validator is rejected.
    val v1As2 = S.metricsV2.copy(schemaVersion = 1)
    fails(v1As2, "$.schemaVersion", "unsupported schema version 1 (supported: 2)")
    // A missing v2 key is a read error that names it.
    val missing = ujson.read(v2)
    missing.obj.remove("identityStatus")
    assert(ResearcherMetricsReader.parse(ujson.write(missing)).isLeft)
  }

  test("run completion marker: frozen one-line example, round trip, render") {
    val frozen = Contracts.resource(Contracts.RunCompleteFile)
    assertEquals(RunCompletion.parse(frozen), Right(S.runComplete))
    assertEquals(RunCompletion.render(S.runComplete), frozen)
    assert(frozen.endsWith("}\n") && frozen.count(_ == '\n') == 1)
    assert(!frozen.contains("startedAt") && !frozen.toLowerCase.contains("time"))
    valid(S.runComplete)
    assertEquals(
      ujson.read(frozen).obj.keys.toVector.sorted,
      Vector("codeVersion", "files", "format", "parentRunIds", "policyVersions", "runId", "stage")
    )
    assert(RunCompletion.parse(frozen.dropRight(1)).isLeft)
    assert(RunCompletion.parse(frozen + frozen).isLeft)
  }

  test("run completion marker validator: format, run IDs, policy versions, code version") {
    val m = S.runComplete
    val other = "run1:11111111-2222-4333-8444-555555555555"
    fails(m.copy(format = "run-complete-v2"), "$.format", "must be 'run-complete-v1'")
    fails(m.copy(runId = "run-x"), "$.runId", "must be a run1: run ID")
    fails(m.copy(stage = "Graph"), "$.stage", "[a-z][a-z0-9-]*")
    fails(m.copy(parentRunIds = Vector("x")), "$.parentRunIds[0]", "must be a run1: run ID")
    fails(m.copy(parentRunIds = Vector(m.runId)), "$.parentRunIds[0]", "own parent")
    fails(
      m.copy(parentRunIds = IdEncoding.sortedDistinct(Vector(other, Samples.RuntimeRunId)).reverse),
      "$.parentRunIds[1]",
      "sorted and distinct"
    )
    fails(m.copy(policyVersions = Map("cluster" -> " ")), "$.policyVersions.cluster", "blank")
    fails(m.copy(policyVersions = Map(" k" -> "v")), "$.policyVersions. k", "non-empty token")
    fails(m.copy(codeVersion = ""), "$.codeVersion", "must not be blank")
    fails(
      m.copy(files = m.files.reverse),
      "$.files[1].path",
      "files must be sorted by path and distinct"
    )
  }

  // ---------------------------------------------------------------------------------------------
  // ResolvedWork (section 5.12): same wire format as er-resolved-works-v1.
  // ---------------------------------------------------------------------------------------------

  test("ResolvedWork: a hand-written entity-resolution line parses and re-encodes byte for byte") {
    // Written by hand from ER.md section 13.2 (keys sorted, as Json.canonicalLine writes them).
    val sw1 = S.swDblp
    val sw2 = S.swCrossref
    val cluster = IdEncoding.sortedDistinct(Vector(sw1, sw2))
    val line =
      s"""{"clusterSourceWorkIds":["${cluster(0)}","${cluster(1)}"],""" +
        s""""matchDecisionIds":["${Samples.matchDecisionId}"],""" +
        s""""policyVersion":"er-resolved-works-v1",""" +
        s""""recordWorkId":"${S.dblpWorkId}",""" +
        s""""resolvedWorkId":"${Samples.workId}",""" +
        s""""runId":"${Samples.BatchRunId}",""" +
        s""""schemaVersion":1,""" +
        s""""sourceWorkId":"$sw1"}"""
    val parsed = Json.parseValidated[ResolvedWork](line)
    assertEquals(parsed, Right(S.resolvedWork))
    assertEquals(Json.canonicalLine(parsed.toOption.get), line)
  }

  test("ResolvedWork validator: one failing case per rule") {
    val w = S.resolvedWork
    valid(w)
    fails(w.copy(schemaVersion = 2), "$.schemaVersion", "unsupported schema version 2")
    fails(w.copy(sourceWorkId = Samples.workId), "$.sourceWorkId", "malformed SourceWork ID")
    fails(w.copy(recordWorkId = "w1:bogus:x"), "$.recordWorkId", "")
    fails(w.copy(resolvedWorkId = S.swDblp), "$.resolvedWorkId", "")
    fails(
      w.copy(recordWorkId = Samples.workId, resolvedWorkId = S.dblpWorkId),
      "$.resolvedWorkId",
      "ranks below the record work ID"
    )
    fails(
      w.copy(clusterSourceWorkIds = Vector.empty),
      "$.clusterSourceWorkIds",
      "must not be empty"
    )
    fails(
      w.copy(clusterSourceWorkIds = w.clusterSourceWorkIds :+ Samples.workId),
      "$.clusterSourceWorkIds[2]",
      ""
    )
    fails(
      w.copy(clusterSourceWorkIds = w.clusterSourceWorkIds.reverse),
      "$.clusterSourceWorkIds[1]",
      "must be sorted and distinct"
    )
    val other = StableIds.sourceWork(SourceType.OpenAlex, "W1000000001").toOption.get
    fails(
      w.copy(clusterSourceWorkIds = Vector(other)),
      "$.clusterSourceWorkIds",
      "must contain the source work"
    )
    fails(w.copy(matchDecisionIds = Vector(Samples.workId)), "$.matchDecisionIds[0]", "")
    fails(
      w.copy(matchDecisionIds = Vector(Samples.matchDecisionId, Samples.matchDecisionId)),
      "$.matchDecisionIds[1]",
      "must be sorted and distinct"
    )
    fails(
      w.copy(clusterSourceWorkIds = Vector(w.sourceWorkId)),
      "$.matchDecisionIds",
      "a singleton cluster cites no decision"
    )
    fails(w.copy(policyVersion = "other"), "$.policyVersion", "must be 'er-resolved-works-v1'")
    fails(w.copy(runId = "run-x"), "$.runId", "")
  }

  // ---------------------------------------------------------------------------------------------
  // ResearcherMetrics v2 validator (section 5.14).
  // ---------------------------------------------------------------------------------------------

  test("ResearcherMetrics v2 validator: every hard rule has a failing case") {
    val m = S.metricsV2
    valid(m)
    fails(
      m.copy(publicationCount = 0L, totalCoauthorOccurrences = 0L, averageCoauthorsPerPaper = 0.0),
      "$.publicationCount",
      "must be at least 1"
    )
    fails(m.copy(distinctCoauthorCount = 4L), "$.distinctCoauthorCount", "must not exceed W_r")
    fails(
      m.copy(totalCoauthorOccurrences = -1L),
      "$.totalCoauthorOccurrences",
      "must not be negative"
    )
    fails(
      m.copy(maximumCoauthorsOnOnePaper = -1L),
      "$.maximumCoauthorsOnOnePaper",
      "must not be negative"
    )
    fails(m.copy(averageCoauthorsPerPaper = 1.5), "$.averageCoauthorsPerPaper", "T_r / P_r")
    // F5: M_r <= T_r (each term teamSize - 1 is at least 0, so the maximum is at most the sum).
    fails(
      m.copy(maximumCoauthorsOnOnePaper = 5L),
      "$.maximumCoauthorsOnOnePaper",
      "M_r 5 must not exceed T_r 4"
    )
    valid(m.copy(maximumCoauthorsOnOnePaper = 4L))
    // F11: componentId and communityId are researcher IDs.
    fails(m.copy(componentId = "component-1"), "$.componentId", "")
    fails(m.copy(communityId = Some("community-1")), "$.communityId", "")
    fails(m.copy(componentId = Samples.workId), "$.componentId", "")
    valid(m.copy(componentId = Samples.researcherB, communityId = None))
    // A_r within the 1e-9 relative tolerance passes.
    valid(m.copy(averageCoauthorsPerPaper = (4.0 / 3.0) * (1 + 1e-12)))
    fails(
      m.copy(maximumCoauthorsOnOnePaper = 1L),
      "$.averageCoauthorsPerPaper",
      "must not exceed M_r"
    )
    fails(m.copy(maxTeamWorkIds = Vector.empty), "$.maxTeamWorkIds", "must not be empty")
    fails(m.copy(maxTeamWorkIds = Vector("w1:bogus:1")), "$.maxTeamWorkIds[0]", "")
    fails(
      m.copy(maxTeamWorkIds = Vector(Samples.workId, Samples.workId2)),
      "$.maxTeamWorkIds[1]",
      "must be sorted and distinct"
    )
    val many = (1 to 21).map(i => s"w1:dblp:conf/example/W$i").toVector
    fails(
      m.copy(maxTeamWorkIds = IdEncoding.sortedDistinct(many), maxTeamWorkIdsComplete = false),
      "$.maxTeamWorkIds",
      "at most 20"
    )
    fails(m.copy(maxTeamWorkIdsComplete = false), "$.maxTeamWorksRef", "is required")
    valid(
      m.copy(
        maxTeamWorkIdsComplete = false,
        maxTeamWorksRef = Some("s3://example-graph-bucket-placeholder/max-team/x.jsonl.gz")
      )
    )
    fails(m.copy(windowLabel = "w2020-2024"), "$.windowLabel", "does not match the window years")
    fails(m.copy(windowLabel = "all"), "$.windowLabel", "not windowed")
    fails(m.copy(coreness = Some(-1)), "$.coreness", "must not be negative")
    fails(m.copy(ambiguousCoauthorLinks = -1L), "$.ambiguousCoauthorLinks", "must not be negative")
    fails(m.copy(bridgeMeasure = None), "$.bridgeMeasure", "both be set or both be null")
    fails(
      m.copy(provenance = m.provenance.copy(schemaVersion = 1)),
      "$.provenance.schemaVersion",
      "unsupported schema version 1"
    )
  }

  test("D6-2: W_r - ambiguousCoauthorLinks <= T_r is a counted diagnostic, not a rule") {
    val m = S.metricsV2.copy(weightedDegree = 9.0)
    valid(m)
    assert(!GraphValidators.positionalBoundHolds(m))
    assert(GraphValidators.positionalBoundHolds(m.copy(ambiguousCoauthorLinks = 5L)))
    assert(GraphValidators.positionalBoundHolds(S.metricsV2))
  }

  // ---------------------------------------------------------------------------------------------
  // Graph analytics records (section 5.15).
  // ---------------------------------------------------------------------------------------------

  test("common graph rules: window label, SCHOLARCHAIN provenance, policy version") {
    val c = S.coreness
    fails(c.copy(windowLabel = "w2025-2020"), "$.windowLabel", "exceeds end year")
    fails(c.copy(windowLabel = "2020-2025"), "$.windowLabel", "must be w<start>-<end>")
    fails(c.copy(policyVersion = " "), "$.policyVersion", "must not be blank")
    fails(
      c.copy(provenance = Samples.dblpProvenance),
      "$.provenance.sourceType",
      "SCHOLARCHAIN record"
    )
    fails(c.copy(schemaVersion = 2), "$.schemaVersion", "unsupported schema version 2")
  }

  test("ComponentMembership rules") {
    val c = S.componentMembership
    fails(c.copy(researcherId = "x"), "$.researcherId", "")
    fails(c.copy(componentId = "x"), "$.componentId", "")
    fails(
      c.copy(researcherId = Samples.researcherA, componentId = Samples.researcherB),
      "$.componentId",
      "smallest member"
    )
    fails(c.copy(componentSize = 0L), "$.componentSize", "must be at least 1")
    fails(c.copy(componentSize = 1L), "$.componentId", "singleton component")
  }

  test("ComponentSummary rules") {
    val s = S.componentSummary
    fails(s.copy(researchers = -1L), "$.researchers", "must not be negative")
    fails(s.copy(components = 3L), "$.components", "must not exceed researchers")
    fails(s.copy(components = 0L), "$.components", "is 0 exactly when researchers is 0")
    fails(s.copy(largestComponentSize = 3L), "$.largestComponentSize", "must lie in")
    fails(s.copy(singletons = 2L), "$.singletons", "must not exceed components")
    fails(s.copy(largestComponentFraction = 0.5), "$.largestComponentFraction", "must equal")
    valid(
      s.copy(
        researchers = 0L,
        components = 0L,
        largestComponentSize = 0L,
        largestComponentFraction = 0.0
      )
    )
  }

  test("CommunityMembership rules") {
    val c = S.communityMembership
    fails(c.copy(communityId = "x"), "$.communityId", "")
    // C1C2R3 (R-S4 F2, O12): the community is named by its smallest member, byte-wise.
    fails(
      c.copy(researcherId = Samples.researcherA, communityId = Samples.researcherB),
      "$.communityId",
      "smallest member researcher ID of the community"
    )
    valid(c.copy(researcherId = Samples.researcherA, communityId = Samples.researcherA))
    fails(c.copy(communitySize = 0L), "$.communitySize", "must be at least 1")
    fails(c.copy(communitySize = 1L), "$.communityId", "community of one")
    fails(c.copy(algorithm = ""), "$.algorithm", "must not be empty")
    fails(c.copy(iterations = -1), "$.iterations", "must not be negative")
  }

  test("CrossCommunityEdge rules") {
    val e = S.crossCommunityEdge
    fails(
      e.copy(communityA = e.communityB, communityB = e.communityA),
      "$.communityB",
      "not in canonical order"
    )
    fails(e.copy(jointPublicationCount = 0L), "$.jointPublicationCount", "must be at least 1")
    fails(e.copy(communityA = "x"), "$.communityA", "")
    fails(e.copy(windowLabel = "all"), "$.windowLabel", "not windowed")
    valid(e.copy(windowLabel = "w2016-2020"))
    // F1: no ID of its own; the key is (windowLabel, communityA, communityB, policyVersion).
    assert(!e.productElementNames.contains("edgeId"))
    assert(!ujson.read(Json.canonical(e)).obj.contains("edgeId"))
  }

  test("BridgeMetric rules and the reference semantics of the three measures") {
    val b = S.bridgeMetric
    fails(b.copy(value = -0.1), "$.value", "must not be negative")
    fails(b.copy(value = Double.NaN), "$.value", "must be finite")
    fails(b.copy(value = 1.5), "$.value", "participation coefficient must lie in [0, 1], got 1.5")
    valid(b.copy(value = 1.0))
    fails(
      b.copy(measure = BridgeMeasure.CrossCommunityDegree, value = 1.5),
      "$.value",
      "is a count"
    )
    valid(b.copy(measure = BridgeMeasure.CommunitiesConnected, value = 3.0))
    fails(b.copy(parameters = Map(" k" -> "v")), "$.parameters. k", "")
    fails(b.copy(definitionRef = ""), "$.definitionRef", "must not be empty")
    // Neighbours in communities: own "a" x2, "b" x1, "c" x1 (k_r = 4).
    val m = BridgeMeasures.compute("a", Vector("a", "a", "b", "c"))
    assertEquals(m(BridgeMeasure.CrossCommunityDegree), 2.0)
    assertEquals(m(BridgeMeasure.CommunitiesConnected), 2.0)
    assertEqualsDouble(m(BridgeMeasure.ParticipationCoefficient), 1.0 - (0.25 + 0.0625 * 2), 1e-12)
    val isolated = BridgeMeasures.compute("a", Vector.empty)
    assertEquals(isolated.values.toSet, Set(0.0))
  }

  test("Coreness rules") {
    fails(S.coreness.copy(coreness = -1), "$.coreness", "must not be negative")
    fails(S.coreness.copy(algorithm = " x"), "$.algorithm", "leading or trailing")
  }

  test("PathEvidence: per-status consistency rules") {
    val p = S.pathEvidence
    val A = Samples.researcherA
    val B = Samples.researcherB
    def withId(e: PathEvidence): PathEvidence = {
      val w = TimeWindow.parse(e.windowLabel).toOption.get
      e.copy(pathId =
        StableIds
          .pathEvidence(
            w.startYear,
            w.endYear,
            e.policyVersion,
            e.maxHops,
            e.sourceResearcherId,
            e.targetResearcherId,
            e.status,
            e.researcherIds
          )
          .toOption
          .get
      )
    }
    fails(p.copy(pathId = Samples.coauthorEdgeId), "$.pathId", "")
    fails(withId(p.copy(hops = Some(2))), "$.hops", "hops = |researcherIds| - 1")
    fails(withId(p.copy(researcherIds = Vector(B, A))), "$.researcherIds", "start at the source")
    fails(withId(p.copy(edgeIds = Vector.empty)), "$.edgeIds", "one edge ID per hop")
    fails(withId(p.copy(edgeIds = Vector(A))), "$.edgeIds[0]", "")
    // F6: only ge1: graph edge IDs; a ce1: CoauthorEdge ID is not path evidence.
    fails(withId(p.copy(edgeIds = Vector(Samples.coauthorEdgeId))), "$.edgeIds[0]", "GraphEdge")
    // F2: maxHops is hashed, so a record whose maxHops differs from the hashed value fails.
    fails(p.copy(maxHops = 3), "$.pathId", "does not match its formula")
    valid(withId(p.copy(maxHops = 3)))
    assertNotEquals(withId(p.copy(maxHops = 3)).pathId, p.pathId)
    fails(p.copy(maxHops = 0), "$.maxHops", "must be at least 1")
    fails(withId(p.copy(shortestPathCount = Some(0L))), "$.shortestPathCount", "at least 1")
    fails(
      withId(p.copy(targetResearcherId = A, researcherIds = Vector(A, A))),
      "$.targetResearcherId",
      "two different"
    )
    fails(withId(p.copy(tieBreak = "")), "$.tieBreak", "must not be empty")
    val same = withId(
      p.copy(
        targetResearcherId = A,
        status = PathStatus.SameResearcher,
        hops = Some(0),
        researcherIds = Vector(A),
        edgeIds = Vector.empty
      )
    )
    valid(same)
    fails(withId(same.copy(hops = Some(1))), "$.hops", "SAME_RESEARCHER needs hops = 0")
    fails(withId(same.copy(targetResearcherId = B)), "$.targetResearcherId", "source = target")
    val none = withId(
      p.copy(
        status = PathStatus.NoPathDifferentComponent,
        hops = None,
        researcherIds = Vector.empty,
        edgeIds = Vector.empty,
        shortestPathCount = None
      )
    )
    valid(none)
    valid(withId(none.copy(status = PathStatus.NotFoundWithinH)))
    valid(withId(none.copy(status = PathStatus.UnknownResearcher)))
    fails(withId(none.copy(hops = Some(1))), "$.hops", "must be null")
    fails(withId(none.copy(researcherIds = Vector(A, B))), "$.researcherIds", "must be empty")
    fails(withId(none.copy(shortestPathCount = Some(1L))), "$.shortestPathCount", "must be null")
    fails(withId(none.copy(targetResearcherId = A)), "$.targetResearcherId", "two different")
    // F2: NOT_FOUND_WITHIN_H for H = 3 and H = 6 are different evidence.
    val nf6 = withId(none.copy(status = PathStatus.NotFoundWithinH, maxHops = 6))
    val nf3 = withId(none.copy(status = PathStatus.NotFoundWithinH, maxHops = 3))
    assertNotEquals(nf3.pathId, nf6.pathId)
  }

  test("PathLengthEstimate rules") {
    val e = S.pathLengthEstimate
    fails(e.copy(componentSize = 0L, sampledSources = 0L), "$.componentSize", "at least 1")
    fails(e.copy(sampledSources = 3L), "$.sampledSources", "must lie in 0..componentSize")
    fails(e.copy(hopHistogram = Vector(HopCount(7, 2L))), "$.hopHistogram[0].hops", "1..maxHops")
    fails(e.copy(hopHistogram = Vector(HopCount(1, 0L))), "$.hopHistogram[0].pairs", "at least 1")
    fails(
      e.copy(
        hopHistogram = Vector(HopCount(2, 1L), HopCount(1, 1L)),
        averagePathLength = Some(1.5)
      ),
      "$.hopHistogram[1]",
      "sorted by hops"
    )
    fails(e.copy(averagePathLength = Some(2.0)), "$.averagePathLength", "histogram mean")
    fails(e.copy(effectiveDiameter90 = Some(7.0)), "$.effectiveDiameter90", "maxHops")
    fails(e.copy(hopHistogram = Vector.empty), "$.averagePathLength", "histogram is empty")
    valid(e.copy(hopHistogram = Vector.empty, averagePathLength = None, effectiveDiameter90 = None))
  }

  test("TemporalChange rules") {
    val c = S.temporalChange
    fails(c.copy(toWindow = c.fromWindow), "$.toWindow", "must differ")
    fails(c.copy(metric = CollaborationMetric.CommunityId), "$.metric", "not compared")
    fails(c.copy(delta = Some(1.0)), "$.delta", "toValue - fromValue")
    fails(c.copy(toValue = None), "$.delta", "must be null")
    valid(c.copy(toValue = None, delta = None))
    fails(c.copy(fromValue = Some(Double.PositiveInfinity)), "$.fromValue", "finite")
    fails(c.copy(comparabilityNote = " "), "$.comparabilityNote", "must not be blank")
  }

  // ---------------------------------------------------------------------------------------------
  // TemporalMembershipChange (section 5.15; DR6-1 option A, approved by the human 2026-11-21).
  // Every rule fires on its own; each case asserts the complete error list, literally.
  // ---------------------------------------------------------------------------------------------

  private def errors[A: Validator](a: A): Vector[String] = Validation.errors(a).map(_.toString)

  test("TemporalMembershipChange: the hand-computed Jaccard sample is valid") {
    val t = S.temporalMembershipChange
    valid(t)
    // Community of B: {A, B} in w2016-2020, {B, C, D} in w2021-2026 (placeholder member IDs).
    val a = Set("A", "B")
    val b = Set("B", "C", "D")
    assertEquals((a intersect b).size, 1)
    assertEquals((a union b).size, 4)
    assertEquals(TemporalMembership.jaccard("B", a, b), Right(0.25))
    assertEquals(t.overlap, TemporalMembership.jaccard("B", a, b).toOption)
    assertEquals(t.fromValue, Some(a.size.toDouble))
    assertEquals(t.toValue, Some(b.size.toDouble))
    assertEquals(TemporalMembership.jaccard("B", a, a), Right(1.0))
    assertEquals(TemporalMembership.jaccard("B", Set("B"), Set("B", "C", "D", "E")), Right(0.25))
    // The order of the two sets does not change the overlap.
    assertEquals(TemporalMembership.jaccard("B", b, a), Right(0.25))
    // The overlap of the researcher's community with itself: one member, exactly 1.
    assertEquals(TemporalMembership.jaccard("B", Set("B"), Set("B")), Right(1.0))
    // The sample's validator bounds: 1/(2 + 3 - 1) = 0.25 is the smallest possible overlap.
    assertEquals(TemporalMembership.jaccard("A", a, Set("A", "C", "D")), Right(0.25))
    // The researcher must be in both member sets (C1C2R5; review R-C1C2R4 NIT 2).
    assertEquals(
      TemporalMembership.jaccard("C", a, b),
      Left("the from-window member set does not hold researcher 'C'")
    )
    assertEquals(
      TemporalMembership.jaccard("A", a, b),
      Left("the to-window member set does not hold researcher 'A'")
    )
    assertEquals(
      TemporalMembership.jaccard("Z", a, b),
      Left("the from-window member set does not hold researcher 'Z'")
    )
    assertEquals(
      TemporalMembership.jaccard("B", Set.empty, Set.empty),
      Left("the from-window member set does not hold researcher 'B'")
    )
    assertEquals(
      TemporalMembership.jaccard("B", Set("B"), Set.empty),
      Left("the to-window member set does not hold researcher 'B'")
    )
    // The record does not change TemporalChange (its field set stays pinned in field-sets.json).
    assert(!S.temporalChange.productElementNames.contains("overlap"))
  }

  test("TemporalMembershipChange: windows must differ") {
    val t = S.temporalMembershipChange
    assertEquals(
      errors(t.copy(toWindow = t.fromWindow)),
      Vector("$.toWindow: must differ from fromWindow")
    )
    assertEquals(
      errors(t.copy(fromWindow = "all")),
      Vector("$.fromWindow: 'all' is the label of a table that is not windowed, not a window")
    )
    assertEquals(
      errors(t.copy(toWindow = "2021")),
      Vector("$.toWindow: window label '2021' must be w<start>-<end> with four-digit years")
    )
  }

  test("TemporalMembershipChange: the measure is known (unknown wire values rejected on read)") {
    assertEquals(
      TemporalMembershipMeasure.values.map(_.wire).toVector,
      Vector(
        "COMPONENT_SIZE",
        "COMMUNITY_SIZE",
        "COMMUNITY_MEMBERSHIP_JACCARD",
        "COMMUNITIES_CONNECTED"
      )
    )
    TemporalMembershipMeasure.values.foreach(v =>
      assertEquals(Json.parse[TemporalMembershipMeasure](Json.compact(v)), Right(v))
    )
    val frozen = Contracts.resource(Contracts.Dir + "temporal-membership-change.json")
    // A CollaborationMetric value is not a membership measure.
    val other = frozen.replace("\"COMMUNITY_MEMBERSHIP_JACCARD\"", "\"COMMUNITY_ID\"")
    val r = Json.parse[TemporalMembershipChange](other)
    assert(
      r.left.exists(
        _.contains(
          "unknown TemporalMembershipMeasure value 'COMMUNITY_ID' (allowed: COMPONENT_SIZE, " +
            "COMMUNITY_SIZE, COMMUNITY_MEMBERSHIP_JACCARD, COMMUNITIES_CONNECTED)"
        )
      ),
      r
    )
    assertEquals(TemporalMembershipMeasure.fromWire("COMMUNITY_ID"), None)
  }

  test("TemporalMembershipChange: overlap lies in [0, 1]") {
    val t = S.temporalMembershipChange
    assertEquals(
      errors(t.copy(overlap = Some(1.5))),
      Vector("$.overlap: must lie in [0, 1], got 1.5")
    )
    assertEquals(
      errors(t.copy(overlap = Some(-0.1))),
      Vector("$.overlap: must lie in [0, 1], got -0.1")
    )
    assertEquals(
      errors(t.copy(overlap = Some(Double.NaN))),
      Vector("$.overlap: must lie in [0, 1], got NaN")
    )
  }

  test("TemporalMembershipChange: overlap is set only for the Jaccard measure") {
    val t = S.temporalMembershipChange
    val expected = Map(
      TemporalMembershipMeasure.ComponentSize -> "COMPONENT_SIZE",
      TemporalMembershipMeasure.CommunitySize -> "COMMUNITY_SIZE",
      TemporalMembershipMeasure.CommunitiesConnected -> "COMMUNITIES_CONNECTED"
    )
    expected.foreach { (m, wire) =>
      assertEquals(
        errors(t.copy(measure = m)),
        Vector(
          s"$$.overlap: must be null for $wire (only COMMUNITY_MEMBERSHIP_JACCARD has an overlap)"
        )
      )
      valid(t.copy(measure = m, overlap = None))
    }
  }

  test(
    "TemporalMembershipChange: overlap is null unless both sides are present, set when both are"
  ) {
    val t = S.temporalMembershipChange
    assertEquals(
      errors(t.copy(toValue = None, delta = None)),
      Vector("$.overlap: must be null unless the researcher is present in both windows")
    )
    assertEquals(
      errors(t.copy(fromValue = None, delta = None)),
      Vector("$.overlap: must be null unless the researcher is present in both windows")
    )
    valid(t.copy(toValue = None, delta = None, overlap = None))
    valid(t.copy(fromValue = None, delta = None, overlap = None))
    assertEquals(
      errors(t.copy(overlap = None)),
      Vector("$.overlap: must be set when the researcher is present in both windows")
    )
  }

  test("TemporalMembershipChange: overlap must be possible for the two sizes") {
    val t = S.temporalMembershipChange
    // Sizes 2 and 3 sharing the researcher: overlap in [1/4, 2/3].
    assertEquals(
      errors(t.copy(overlap = Some(0.1))),
      Vector(
        "$.overlap: 0.1 is impossible for community sizes 2.0 and 3.0 that share the researcher " +
          "(must lie in [0.25, 0.6666666666666666])"
      )
    )
    assertEquals(
      errors(t.copy(overlap = Some(0.7))),
      Vector(
        "$.overlap: 0.7 is impossible for community sizes 2.0 and 3.0 that share the researcher " +
          "(must lie in [0.25, 0.6666666666666666])"
      )
    )
    valid(t.copy(overlap = Some(2.0 / 3.0)))
    valid(t.copy(overlap = Some(0.5)))
    // Equal sets of one member: overlap exactly 1.
    valid(
      t.copy(fromValue = Some(1.0), toValue = Some(1.0), delta = Some(0.0), overlap = Some(1.0))
    )
    assertEquals(
      errors(
        t.copy(fromValue = Some(1.0), toValue = Some(1.0), delta = Some(0.0), overlap = Some(0.0))
      ),
      Vector(
        "$.overlap: 0.0 is impossible for community sizes 1.0 and 1.0 that share the researcher " +
          "(must lie in [1.0, 1.0])"
      )
    )
  }

  test(
    "TemporalMembershipChange: sizes are at least 1 when set, communities connected at least 0"
  ) {
    val t = S.temporalMembershipChange
    assertEquals(
      errors(t.copy(fromValue = Some(0.0), delta = Some(3.0))),
      Vector("$.fromValue: COMMUNITY_MEMBERSHIP_JACCARD must be at least 1 when set, got 0.0")
    )
    val size = t.copy(measure = TemporalMembershipMeasure.ComponentSize, overlap = None)
    assertEquals(
      errors(size.copy(toValue = Some(0.0), delta = Some(-2.0))),
      Vector("$.toValue: COMPONENT_SIZE must be at least 1 when set, got 0.0")
    )
    val community = size.copy(measure = TemporalMembershipMeasure.CommunitySize)
    assertEquals(
      errors(community.copy(fromValue = Some(-1.0), delta = Some(4.0))),
      Vector("$.fromValue: COMMUNITY_SIZE must be at least 1 when set, got -1.0")
    )
    val connected = size.copy(measure = TemporalMembershipMeasure.CommunitiesConnected)
    valid(connected.copy(fromValue = Some(0.0), delta = Some(3.0)))
    assertEquals(
      errors(connected.copy(fromValue = Some(-1.0), delta = Some(4.0))),
      Vector("$.fromValue: COMMUNITIES_CONNECTED must be at least 0 when set, got -1.0")
    )
    assertEquals(
      errors(size.copy(toValue = Some(2.5), delta = Some(0.5))),
      Vector("$.toValue: COMPONENT_SIZE is a count, got 2.5")
    )
    assertEquals(
      errors(size.copy(fromValue = Some(Double.PositiveInfinity))),
      Vector("$.fromValue: must be finite, got Infinity")
    )
    // C1C2R5 (review R-C1C2R4 NIT 1): an infinite or non-whole size does not also enter the
    // overlap-bounds check, so the row carries only the size error.
    assertEquals(
      errors(t.copy(fromValue = Some(Double.PositiveInfinity), toValue = Some(3.0))),
      Vector("$.fromValue: must be finite, got Infinity")
    )
    // C1C2R6 (review R-DCB NIT 2): sizes 1.5 and 3 would give the lower bound 1/3.5 ~ 0.286,
    // so overlap 0.25 would also fail the bounds check without the isWhole guard.
    assertEquals(
      errors(
        t.copy(fromValue = Some(1.5), toValue = Some(3.0), delta = Some(1.5), overlap = Some(0.25))
      ),
      Vector("$.fromValue: COMMUNITY_MEMBERSHIP_JACCARD is a count, got 1.5")
    )
  }

  test("TemporalMembershipChange: delta consistency and at least one side present") {
    val t = S.temporalMembershipChange
    assertEquals(
      errors(t.copy(delta = Some(5.0))),
      Vector("$.delta: must equal toValue - fromValue")
    )
    assertEquals(errors(t.copy(delta = None)), Vector("$.delta: must equal toValue - fromValue"))
    assertEquals(
      errors(t.copy(toValue = None, overlap = None)),
      Vector("$.delta: must be null unless both values are set")
    )
    assertEquals(
      errors(t.copy(fromValue = None, toValue = None, delta = None, overlap = None)),
      Vector(
        "$.fromValue: fromValue and toValue must not both be null (the researcher is in at least " +
          "one window)"
      )
    )
  }

  test("TemporalMembershipChange: a non-empty comparability note and the common rules") {
    val t = S.temporalMembershipChange
    assertEquals(
      errors(t.copy(comparabilityNote = " ")),
      Vector("$.comparabilityNote: must not be blank")
    )
    assertEquals(
      errors(t.copy(comparabilityNote = "")),
      Vector("$.comparabilityNote: must not be blank")
    )
    assertEquals(
      errors(t.copy(researcherId = "x")),
      Vector("$.researcherId: 'x' is not a valid OrcidResearcher or ScholarChainResearcher ID")
    )
    // C1C2R6 (review R-DCB NIT 3): literal complete error vectors, as the section comment says.
    assertEquals(
      errors(t.copy(schemaVersion = 2)),
      // The provenance still carries schemaVersion 1, so the cross-check fires as well.
      Vector(
        "$.schemaVersion: unsupported schema version 2 (supported: 1)",
        "$.provenance.schemaVersion: provenance schemaVersion 1 differs from the record's 2"
      )
    )
    assertEquals(errors(t.copy(policyVersion = " ")), Vector("$.policyVersion: must not be blank"))
    assertEquals(
      errors(t.copy(provenance = t.provenance.copy(sourceType = SourceType.Dblp))),
      // The ScholarChain source record ID is then also checked as a DBLP key, and fails.
      Vector(
        "$.provenance.sourceRecordIds[0]: DBLP source record ID: malformed DBLP key " +
          "'ce1:0a376fff554688bf70c9bba38916212f0365e6dd9b7e161efbb2e5d6d9979f24': " +
          "expected '/'-separated printable ASCII segments",
        "$.provenance.sourceType: a graph-stage record is a SCHOLARCHAIN record"
      )
    )
  }

  test("SemanticSummary rules") {
    val s = S.semanticSummary
    fails(s.copy(text = "Changed text."), "$.summaryId", "does not match its formula")
    // F3: the ID is recomputed from the full text; textRef is only a pointer and is not hashed.
    valid(s.copy(textRef = Some("s3://example-graph-bucket-placeholder/summaries/copy.txt")))
    // F9: evidenceIds are hashed.
    fails(s.copy(evidenceIds = s.evidenceIds.take(1)), "$.summaryId", "does not match its formula")
    fails(s.copy(templateVersion = "t2"), "$.summaryId", "does not match its formula")
    fails(s.copy(subjectType = SummarySubjectType.Work), "$.subjectId", "")
    fails(s.copy(evidenceIds = Vector.empty), "$.evidenceIds", "must not be empty")
    fails(
      s.copy(evidenceIds = Vector("not-an-id")),
      "$.evidenceIds[0]",
      "not a ScholarChain stable ID"
    )
    fails(s.copy(evidenceIds = s.evidenceIds.reverse), "$.evidenceIds[1]", "sorted and distinct")
    fails(s.copy(textRef = Some("relative/path")), "$.textRef", "absolute URI")
    fails(s.copy(text = " "), "$.text", "must not be blank")
    fails(s.copy(templateVersion = ""), "$.templateVersion", "must not be empty")
  }

  test("IntegrityViolation rules and the initial codes") {
    val v = S.integrityViolation
    assertEquals(IntegrityViolation.InitialCodes.size, 6)
    assert(IntegrityViolation.InitialCodes.contains("RESOLVED_WORK_YEAR_DISAGREEMENT"))
    valid(v)
    fails(v.copy(code = "lower"), "$.code", "[A-Z][A-Z0-9_]*")
    valid(v.copy(code = "SOME_NEW_CODE"))
    valid(v.copy(windowLabel = "all"))
    fails(v.copy(entityIds = Vector.empty), "$.entityIds", "must not be empty")
    fails(v.copy(entityIds = Vector("x")), "$.entityIds[0]", "not a ScholarChain stable ID")
    fails(v.copy(entityIds = v.entityIds.reverse), "$.entityIds[1]", "sorted and distinct")
    fails(v.copy(detail = ""), "$.detail", "must not be blank")
    // F8: a duplicated-slot violation lists the researcher IDs and the mention IDs, and its
    // detail names the source records and their authorCount.
    val researchersOnly =
      IdEncoding.sortedDistinct(Vector(Samples.researcherA, Samples.researcherB))
    fails(v.copy(entityIds = researchersOnly), "$.entityIds", "at least two of each")
    fails(
      v.copy(entityIds = IdEncoding.sortedDistinct(v.entityIds :+ Samples.workId)),
      "$.entityIds",
      "only researcher IDs and author mention IDs"
    )
    fails(v.copy(detail = "two researchers share a slot"), "$.detail", "authorCount")
    valid(v.copy(code = "OTHER_CODE", entityIds = researchersOnly, detail = "x"))
  }

  test("C1C2R2: DUPLICATE_SLOT_SPLIT_IDENTITY detail needs a sw1: token and authorCount") {
    val v = S.integrityViolation
    val sw = S.swDblp
    assert(StableIds.kindOf(sw).contains(IdKind.SourceWork))
    // Exactly what is checked: at least one sw1: source work ID token, and "authorCount".
    valid(v.copy(detail = s"$sw (authorCount 3)"))
    valid(v.copy(detail = s"records: $sw, authorCount=2"))
    fails(v.copy(detail = "slot held twice (authorCount 2)"), "$.detail", "sw1: source work ID")
    fails(v.copy(detail = s"$sw holds the slot"), "$.detail", "authorCount")
    // A malformed or embedded token does not count.
    val short = sw.dropRight(1)
    fails(v.copy(detail = s"$short (authorCount 2)"), "$.detail", "sw1: source work ID")
    fails(v.copy(detail = s"x${sw} (authorCount 2)"), "$.detail", "sw1: source work ID")
    fails(v.copy(detail = s"${sw}0 (authorCount 2)"), "$.detail", "sw1: source work ID")
    fails(
      v.copy(detail = s"${sw.toUpperCase.replace("SW1:", "sw1:")} (authorCount 2)"),
      "$.detail",
      "sw1: source work ID"
    )
    // The frozen example passes; the rule applies only to this code.
    valid(v)
    valid(v.copy(code = "OTHER_CODE", detail = "no source work named"))
  }

  // ---------------------------------------------------------------------------------------------
  // Resolved work year (section 5.12.1, ruling O3 F4).
  // ---------------------------------------------------------------------------------------------

  test("ResolvedWorkYear: representative dated, other member dated, all undated, disagreement") {
    val w = S.resolvedWork.copy(recordWorkId = S.dblpWorkId) // resolvedWorkId = the DOI work
    val rep = MemberWorkYear(Samples.workId, _) // a member whose record work is the resolved work
    val other = MemberWorkYear(S.dblpWorkId, _)
    // Crossref record carries the DOI work ID (representative); DBLP record does not.
    def years(crossref: Option[Int], dblp: Option[Int]) =
      Map(S.swCrossref -> rep(crossref), S.swDblp -> other(dblp))
    // Representative dated: its year wins, even though the other member is earlier.
    assertEquals(
      ResolvedWorkYear.of(w, years(Some(2021), Some(2020))),
      ResolvedYear(Some(2021), disagreement = true)
    )
    assertEquals(
      ResolvedWorkYear.of(w, years(Some(2021), Some(2021))),
      ResolvedYear(Some(2021), disagreement = false)
    )
    // Representative undated, another member dated: the smallest dated year of all members.
    assertEquals(
      ResolvedWorkYear.of(w, years(None, Some(2019))),
      ResolvedYear(Some(2019), disagreement = false)
    )
    // All undated.
    assertEquals(ResolvedWorkYear.of(w, years(None, None)), ResolvedYear(None, false))
    // A member missing from the map counts as undated.
    assertEquals(
      ResolvedWorkYear.of(w, Map(S.swDblp -> other(Some(2018)))),
      ResolvedYear(Some(2018), false)
    )
    assertEquals(ResolvedWorkYear.of(w, Map.empty), ResolvedYear(None, false))
    // Several representatives: the smallest dated representative year.
    val three = w.copy(clusterSourceWorkIds =
      IdEncoding.sortedDistinct(Vector(S.swDblp, S.swCrossref, "sw1:x"))
    )
    assertEquals(
      ResolvedWorkYear.of(
        three,
        years(Some(2022), Some(2010)) + ("sw1:x" -> rep(Some(2021)))
      ),
      ResolvedYear(Some(2021), disagreement = true)
    )
    // Map entries for source works outside the cluster are ignored.
    assertEquals(
      ResolvedWorkYear.of(w, years(None, None) + ("sw1:y" -> rep(Some(1999)))),
      ResolvedYear(None, false)
    )
    assertEquals(IntegrityViolation.ResolvedWorkYearDisagreement, "RESOLVED_WORK_YEAR_DISAGREEMENT")
  }

  test("C1C2R2: ResolvedWorkYear ignores a member year outside 1000..9999 and flags it") {
    val w = S.resolvedWork.copy(recordWorkId = S.dblpWorkId)
    val rep = MemberWorkYear(Samples.workId, _)
    val other = MemberWorkYear(S.dblpWorkId, _)
    def years(crossref: Option[Int], dblp: Option[Int]) =
      Map(S.swCrossref -> rep(crossref), S.swDblp -> other(dblp))
    assertEquals(ResolvedWorkYear.MinYear, 1000)
    assertEquals(ResolvedWorkYear.MaxYear, 9999)
    assert(ResolvedWorkYear.isValidYear(1000) && ResolvedWorkYear.isValidYear(9999))
    assert(!ResolvedWorkYear.isValidYear(999) && !ResolvedWorkYear.isValidYear(10000))
    // An invalid representative year is ignored; the other member's year is used.
    assertEquals(
      ResolvedWorkYear.of(w, years(Some(20210), Some(2019))),
      ResolvedYear(Some(2019), disagreement = false, invalidYearIgnored = true)
    )
    // An invalid non-representative year neither wins nor causes a disagreement.
    assertEquals(
      ResolvedWorkYear.of(w, years(Some(2021), Some(0))),
      ResolvedYear(Some(2021), disagreement = false, invalidYearIgnored = true)
    )
    // Only invalid years: undated.
    assertEquals(
      ResolvedWorkYear.of(w, years(Some(-5), Some(999))),
      ResolvedYear(None, disagreement = false, invalidYearIgnored = true)
    )
    // Boundary years are valid; the flag defaults to false.
    assertEquals(
      ResolvedWorkYear.of(w, years(Some(1000), Some(9999))),
      ResolvedYear(Some(1000), disagreement = true)
    )
    assertEquals(ResolvedYear(None, false).invalidYearIgnored, false)
    // A member outside the cluster with an invalid year is not considered.
    assertEquals(
      ResolvedWorkYear.of(w, years(None, None) + ("sw1:y" -> rep(Some(1)))),
      ResolvedYear(None, false)
    )
  }

  test("LoadManifest rules and the LoadTarget wire values") {
    val m = S.loadManifest
    assertEquals(
      LoadTarget.values.map(_.wire).toVector,
      Vector("NEPTUNE", "DYNAMODB", "S3_VECTORS", "S3")
    )
    fails(m.copy(format = ""), "$.format", "must not be empty")
    fails(m.copy(runId = Samples.RuntimeRunId), "$.runId", "must equal provenance.runId")
    fails(m.copy(files = Vector.empty), "$.files", "must not be empty")
    val f = m.files.head
    fails(m.copy(files = Vector(f.copy(path = "relative.csv"))), "$.files[0].path", "absolute URI")
    fails(m.copy(files = Vector(f.copy(sha256 = "x"))), "$.files[0].sha256", "64 lowercase hex")
    fails(m.copy(files = Vector(f.copy(bytes = -1L))), "$.files[0].bytes", "must not be negative")
    fails(
      m.copy(files = Vector(f.copy(records = -1L))),
      "$.files[0].records",
      "must not be negative"
    )
    fails(m.copy(files = Vector(f, f)), "$.files[1]", "sorted and distinct")
    fails(
      m.copy(schemaVersions = Map("GraphNode" -> 0)),
      "$.schemaVersions.GraphNode",
      "at least 1"
    )
  }

  test("enum wire values are fixed and unknown values are rejected on read") {
    assertEquals(
      IdentityStatus.values.map(_.wire).toVector,
      Vector("CLUSTERED", "SINGLETON_UNDECIDED", "SINGLETON")
    )
    assertEquals(
      BridgeMeasure.values.map(_.wire).toVector,
      Vector("CROSS_COMMUNITY_DEGREE", "COMMUNITIES_CONNECTED", "PARTICIPATION_COEFFICIENT")
    )
    assertEquals(
      PathStatus.values.map(_.wire).toVector,
      Vector(
        "FOUND",
        "NO_PATH_DIFFERENT_COMPONENT",
        "NOT_FOUND_WITHIN_H",
        "SAME_RESEARCHER",
        "UNKNOWN_RESEARCHER"
      )
    )
    assertEquals(
      SummarySubjectType.values.map(_.wire).toVector,
      // INSTITUTION appended last in Phase 8 (H8-4); the first five keep their order.
      Vector("RESEARCHER", "COMMUNITY", "PATH", "WORK", "TOPIC", "INSTITUTION")
    )
    IdentityStatus.values.foreach(v =>
      assertEquals(Json.parse[IdentityStatus](Json.compact(v)), Right(v))
    )
    assert(Json.parse[PathStatus]("\"MAYBE\"").left.exists(_.contains("unknown PathStatus value")))
    assert(Json.parse[LoadTarget]("\"S3VECTORS\"").isLeft)
  }

  test("D4-7: identity status classification") {
    import MatchOutcome.*
    assertEquals(IdentityStatus.classify(2, Vector.empty), Right(IdentityStatus.Clustered))
    assertEquals(IdentityStatus.classify(3, Vector(Conflict)), Right(IdentityStatus.Clustered))
    assertEquals(
      IdentityStatus.classify(1, Vector(Unresolved)),
      Right(IdentityStatus.SingletonUndecided)
    )
    assertEquals(
      IdentityStatus.classify(1, Vector(Rejected, Conflict)),
      Right(IdentityStatus.SingletonUndecided)
    )
    assertEquals(IdentityStatus.classify(1, Vector(Rejected)), Right(IdentityStatus.Singleton))
    assertEquals(IdentityStatus.classify(1, Vector.empty), Right(IdentityStatus.Singleton))
    assert(IdentityStatus.classify(0, Vector.empty).isLeft)
  }

  test("COAUTHORED_WITH Phase 6 properties: windowLabel and ambiguousWorkCount") {
    val e = Samples.graphEdge
    val props = e.properties ++ Map("windowLabel" -> "w2020-2025", "ambiguousWorkCount" -> "0")
    assertEquals(
      GraphValidators.coauthoredWithPhase6Errors(e.copy(properties = props)),
      Vector.empty
    )
    // The v1 validator still accepts the extended edge unchanged.
    assertEquals(Validation.errors(e.copy(properties = props)), Vector.empty)
    val es = GraphValidators.coauthoredWithPhase6Errors(e)
    assertEquals(
      es.map(_.message).toSet,
      Set(
        "COAUTHORED_WITH requires windowLabel",
        "COAUTHORED_WITH requires ambiguousWorkCount"
      )
    )
    val bad =
      e.copy(properties = props ++ Map("ambiguousWorkCount" -> "99", "windowLabel" -> "all"))
    assertEquals(
      GraphValidators.coauthoredWithPhase6Errors(bad).map(_.path).toSet,
      Set("$.properties.windowLabel", "$.properties.ambiguousWorkCount")
    )
  }

  test("discovery checks: Hadoop parent run, stage, policy versions, marker") {
    val hadoop = Samples.RuntimeRunId
    val er = Samples.BatchRunId
    val manifest = Samples.runManifest.copy(
      runId = er,
      stage = "entity-resolution",
      parentRunIds = Vector(hadoop),
      policyVersions = Map("resolved-works" -> "er-resolved-works-v1")
    )
    val marker = S.runComplete
    val expected = Map("resolved-works" -> "er-resolved-works-v1")
    assertEquals(
      GraphValidators.discoveryErrors(manifest, er, hadoop, expected, marker),
      Vector.empty
    )
    val errs = GraphValidators.discoveryErrors(
      manifest.copy(parentRunIds = Vector.empty, stage = "hadoop-ingest"),
      er,
      hadoop,
      expected ++ Map("cluster" -> "x"),
      marker.copy(runId = "run1:11111111-2222-4333-8444-555555555555")
    )
    assertEquals(errs.size, 4, errs.mkString("\n"))
    assert(errs.exists(_.contains("does not record the Hadoop run")))
    assert(errs.exists(_.contains("stage 'hadoop-ingest'")))
    assert(errs.exists(_.contains("no policy version 'cluster'")))
    assert(errs.exists(_.contains("marker runId")))
  }
}
