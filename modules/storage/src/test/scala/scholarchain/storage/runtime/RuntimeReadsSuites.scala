package scholarchain.storage.runtime

import munit.FunSuite
import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.RankingEvidence
import scholarchain.core.model.*
import scholarchain.core.validation.RuntimeValidators
import scholarchain.storage.graph.{CandidateCap, CypherQueries, RuntimeCypher}
import scholarchain.storage.repo.{
  IdempotentOutcome,
  KeyValueOps,
  MetricBatch,
  QueryAudits,
  ResearcherMetricCache
}
import scholarchain.storage.testkit.{FakeKeyValueTable, RuntimeFixture}
import scholarchain.storage.testkit.RuntimeFixture.*

/** The S9-1 scenario: a global top-K by coauthor breadth that holds no topic researcher. */
object RuntimeScenario {
  val W = "w2020-2025"
  val r: Vector[String] = (1 to 8).toVector.map(researcherId)
  val graphDb: String = topicId(1)
  val quantumA: String = topicId(3)
  val quantumB: String = topicId(4)
  val venue1: String = venueId(1)
  val inst1: String = institutionId(1)

  def build(): RuntimeFixture = {
    val b = RuntimeFixture.builder()
    r.zipWithIndex.foreach((id, i) => b.researcher(id, s"Fixture Researcher ${i + 1}"))
    b.topic(graphDb, "Graph Databases")
      .topic(quantumA, "Quantum Computing")
      .topic(quantumB, "QUANTUM COMPUTING")
      .venue(venue1, "Journal of Fixtures")
      .institution(inst1, "Example University")
      // A five-author work: r1..r5 each get 4 distinct coauthors (the global top-K).
      .work(workId(1), "Big team work", 2021, r.take(5))
      // Graph Databases works: r6-r7 and r7-r8 (r7 has 2 coauthors, r6 and r8 one each).
      .work(workId(2), "Topic work one", 2022, Vector(r(5), r(6)), topics = Vector(graphDb))
      .work(workId(3), "Topic work two", 2023, Vector(r(6), r(7)), Vector(graphDb), Some(venue1))
      // Outside the window: never counted.
      .work(workId(4), "Old work", 2010, Vector(r(5), r(0)), Vector(graphDb))
      .affiliation(r(0), inst1)
      .affiliation(r(7), inst1)
      .window(W)
      .path(W, r(5), r(7))
      .path(W, r(0), r(7))
      .build()
  }
}

class ExactRankingSuite extends FunSuite {
  import RuntimeScenario.*

  private val fx = build()
  private val breadth = CollaborationMetric.DistinctCoauthorCount
  private def topicFilter = EligibilityFilter(FilterKind.Topic, "Graph Databases", Some(graphDb))

  private def get[A](e: Either[?, A]): A = e.fold(x => fail(s"unexpected $x"), identity)

  /** Rankings whose metric cache holds exactly `ms` (filtered rankings read the cache). */
  private def rankingsWith(ms: Vector[ResearcherMetricsV2]): ExactRankings = {
    val t = new FakeKeyValueTable("custom-metric-cache")
    val cache = new ResearcherMetricCache(KeyValueOps(t, fx.retrier), 300000L)
    ms.foreach(m => get(cache.put(m)))
    new ExactRankings(fx.tables(), Some(fx.graph), cache, "custom-metric-cache", 100)
  }

  private def topicMetrics: Vector[ResearcherMetricsV2] =
    Vector(r(5), r(6), r(7)).map(id => fx.metric(id, W).get)

  private def valid(rec: RankingRecord): Unit =
    assertEquals(RuntimeValidators.rankingRecord("$", rec), Vector.empty)

  test("unfiltered: the global top 3 by coauthor breadth holds no Graph Databases researcher") {
    val out = get(fx.rankings().rank(RankingRequest(breadth, W, None, 3)))
    valid(out)
    assert(out.complete)
    assertEquals(out.schemaVersion, Rankings.SchemaVersion)
    assertEquals(out.source, ExactRankings.SourceS3WindowTable)
    assertEquals(out.eligibleSetSize, Some(8L))
    assertEquals(out.evaluated, 8L)
    val top5 = IdEncoding.sortedDistinct(r.take(5))
    assertEquals(out.rows.map(_.researcherId), top5.take(3))
    assertEquals(out.rows.map(_.valueText), Vector("4", "4", "4"))
    assertEquals(out.rows.map(_.rank), Vector(1, 1, 1))
    assertEquals(out.rows.map(_.position), Vector(1, 2, 3))
    // Ties at the cut: the other two of r1..r5 share the value 4; positions continue.
    assertEquals(out.tiesAtCut.map(_.researcherId), top5.drop(3))
    assertEquals(out.tiesAtCut.map(x => (x.position, x.rank)), Vector((4, 1), (5, 1)))
    assert(!out.rows.exists(x => Set(r(5), r(6), r(7)).contains(x.researcherId)))
    assertEquals(out.metricScope, MetricScope.WholeWindow)
    assertEquals(out.metricPolicyVersion, Some(DefaultPolicy))
    assertEquals(out.bridgeMeasure, None)
    assertEquals(out.excluded, Vector.empty)
    assertEquals(out.rows.head.source.store, "S3")
    assertEquals(out.rows.head.valueText, "4")
  }

  test("filtered by topic: exact over the complete eligible set, outside the global top-K") {
    val out = get(fx.rankings().rank(RankingRequest(breadth, W, Some(topicFilter), 1)))
    valid(out)
    assert(out.complete)
    assertEquals(out.source, ExactRankings.SourceNeptuneDynamoDb)
    assertEquals(out.eligibleSetSize, Some(3L))
    assertEquals(out.evaluated, 3L)
    assertEquals(out.rows.map(r => (r.researcherId, r.valueText, r.rank)), Vector((r(6), "2", 1)))
    assertEquals(out.tiesAtCut, Vector.empty)
    assertEquals(out.eligibilityFilter, Some(topicFilter))
    // Whole-window value: r7's breadth counts every work of the window, not only topic works.
    assertEquals(out.rows.head.valueText, fx.metric(r(6), W).get.distinctCoauthorCount.toString)
    assertEquals(out.metricScope, MetricScope.WholeWindow)
    val src = out.rows.head.source
    assertEquals(src.store, "DYNAMODB")
    assertEquals(src.location, MetricTableName)
    assertEquals(src.recordKey, s"${r(6)}|${fx.graphRunId}#$W")
    assertEquals(out.rows.head.sourceRecordIds, fx.metric(r(6), W).get.provenance.sourceRecordIds)
  }

  test("ties at the cut are reported and the order is total (value desc, then ID asc)") {
    val out = get(fx.rankings().rank(RankingRequest(breadth, W, Some(topicFilter), 2)))
    valid(out)
    val ones = IdEncoding.sortedDistinct(Vector(r(5), r(7)))
    assertEquals(out.rows.map(_.researcherId), Vector(r(6), ones(0)))
    assertEquals(out.rows.map(_.rank), Vector(1, 2))
    assertEquals(
      out.tiesAtCut.map(x => (x.researcherId, x.rank, x.position)),
      Vector((ones(1), 2, 3))
    )
  }

  test("R-C9 m8: order and ties use the canonical value, not the raw double") {
    // Two bridge scores that differ only below the rendered scale (4 decimals). The researcher
    // with the larger raw value has the larger ID, so a raw-double order would put it first and
    // give the other a strictly worse rank; the canonical order ties them and orders by ID.
    val ones = IdEncoding.sortedDistinct(Vector(r(5), r(7)))
    val ms = topicMetrics.map { m =>
      val v =
        if (m.researcherId == r(6)) 0.9
        else if (m.researcherId == ones(0)) 0.50001
        else 0.50004
      m.copy(bridgeScore = Some(v))
    }
    val out = get(
      rankingsWith(ms).rank(
        RankingRequest(CollaborationMetric.BridgeScore, W, Some(topicFilter), 2)
      )
    )
    valid(out)
    assertEquals(out.bridgeMeasure, Some(BridgeMeasure.ParticipationCoefficient))
    assertEquals(
      (out.rows ++ out.tiesAtCut).map(x => (x.researcherId, x.valueText, x.position, x.rank)),
      Vector((r(6), "0.9000", 1, 1), (ones(0), "0.5000", 2, 2), (ones(1), "0.5000", 3, 2))
    )
  }

  test("candidate cap: filtered eligible set above the cap is incomplete with no rows") {
    val out =
      get(fx.rankings(candidateCap = 2).rank(RankingRequest(breadth, W, Some(topicFilter), 1)))
    valid(out)
    assert(!out.complete)
    assertEquals(out.incompleteReason, Some(ExactRankings.CapExceeded))
    assertEquals(out.evaluated, 0L)
    assertEquals(out.eligibleSetSize, None)
    assertEquals(out.rows, Vector.empty)
    assertEquals(out.candidateCap, 2)
  }

  test("candidate cap: unfiltered window above the cap is incomplete, nothing read") {
    val out = get(fx.rankings(candidateCap = 7).rank(RankingRequest(breadth, W, None, 3)))
    valid(out)
    assert(!out.complete)
    assertEquals(out.eligibleSetSize, Some(8L))
    assertEquals(out.evaluated, 0L)
    assertEquals(out.rows, Vector.empty)
    val exact = get(fx.rankings(candidateCap = 8).rank(RankingRequest(breadth, W, None, 3)))
    assert(exact.complete)
    // A BRIDGE_SCORE ranking that read nothing still names its measure (core rule).
    val bridge = get(
      fx.rankings(candidateCap = 7)
        .rank(RankingRequest(CollaborationMetric.BridgeScore, W, None, 3))
    )
    valid(bridge)
    assertEquals(bridge.bridgeMeasure, Some(ExactRankings.DefaultBridgeMeasure))
  }

  test("venue and institution filters select eligibility only") {
    val v = EligibilityFilter(FilterKind.Venue, "Journal of Fixtures", Some(venue1))
    val outV = get(fx.rankings().rank(RankingRequest(breadth, W, Some(v), 10)))
    valid(outV)
    assertEquals(outV.rows.map(_.researcherId).toSet, Set(r(6), r(7)))
    val i = EligibilityFilter(FilterKind.Institution, "Example University", Some(inst1))
    val outI = get(fx.rankings().rank(RankingRequest(breadth, W, Some(i), 10)))
    valid(outI)
    assertEquals(
      outI.rows.map(x => (x.researcherId, x.valueText)),
      Vector((r(0), "4"), (r(7), "1"))
    )
  }

  test("R-C9 M1: eligible researchers without metric records make the ranking incomplete") {
    // No metric record at all: nothing evaluated, nothing ranked, every researcher listed.
    val none =
      get(rankingsWith(Vector.empty).rank(RankingRequest(breadth, W, Some(topicFilter), 3)))
    valid(none)
    assert(!none.complete)
    assertEquals(none.incompleteReason, Some(ExactRankings.MissingMetrics))
    assertEquals(none.rows, Vector.empty)
    assertEquals(none.tiesAtCut, Vector.empty)
    assertEquals(none.eligibleSetSize, Some(3L))
    assertEquals(none.evaluated, 0L)
    assertEquals(
      none.excluded,
      IdEncoding
        .sortedDistinct(Vector(r(5), r(6), r(7)))
        .map(RankingExclusion(_, RankingExclusionReason.MissingMetricRecord))
    )
    // One record present, two missing: still incomplete (the old code ranked the one, complete).
    val some = get(
      rankingsWith(topicMetrics.filter(_.researcherId == r(6)))
        .rank(RankingRequest(breadth, W, Some(topicFilter), 3))
    )
    valid(some)
    assert(!some.complete)
    assertEquals(some.incompleteReason, Some(ExactRankings.MissingMetrics))
    assertEquals(some.rows, Vector.empty)
    assertEquals(some.evaluated, 1L)
    assertEquals(
      some.excluded.map(x => (x.researcherId, x.reason)),
      IdEncoding
        .sortedDistinct(Vector(r(5), r(7)))
        .map(_ -> RankingExclusionReason.MissingMetricRecord)
    )
  }

  test("R-C9 M1: a record without the ranked value is a carried NO_METRIC_VALUE exclusion") {
    val ms = topicMetrics.map(m => if (m.researcherId == r(6)) m.copy(coreness = None) else m)
    val out = get(
      rankingsWith(ms).rank(RankingRequest(CollaborationMetric.Coreness, W, Some(topicFilter), 5))
    )
    valid(out)
    assert(out.complete)
    assertEquals(out.evaluated, 3L)
    assertEquals(out.rows.map(_.researcherId).toSet, Set(r(5), r(7)))
    assertEquals(out.excluded, Vector(RankingExclusion(r(6), RankingExclusionReason.NoMetricValue)))
  }

  test("refusals: unresolved filter, non-rankable metric, limit, no graph for a filter") {
    val unresolved = EligibilityFilter(FilterKind.Topic, "Graph Databases", None)
    assertEquals(
      fx.rankings().rank(RankingRequest(breadth, W, Some(unresolved), 3)).left.map(_.code),
      Left("FILTER_NOT_RESOLVED")
    )
    Vector(
      CollaborationMetric.CommunityId,
      CollaborationMetric.ComponentId,
      CollaborationMetric.JointPublicationCount,
      CollaborationMetric.ShortestPathLength
    ).foreach { m =>
      assert(!Rankings.RankableMetrics.contains(m))
      assertEquals(
        fx.rankings().rank(RankingRequest(m, W, None, 3)).left.map(_.code),
        Left("UNSUPPORTED_RANKING_METRIC")
      )
    }
    assertEquals(
      fx.rankings().rank(RankingRequest(breadth, W, None, 101)).left.map(_.code),
      Left("INVALID_LIMIT")
    )
    assertEquals(
      fx.rankings(withGraph = false)
        .rank(RankingRequest(breadth, W, Some(topicFilter), 3))
        .left
        .map(_.code),
      Left("GRAPH_UNAVAILABLE")
    )
  }

  test("a decimal metric is rendered with the core DECIMAL rule") {
    val out = get(
      fx.rankings().rank(RankingRequest(CollaborationMetric.AverageCoauthorsPerPaper, W, None, 1))
    )
    assertEquals(out.rows.head.valueText, "4.0000")
  }

  test("every rankable metric produces a valid core ranking record") {
    Rankings.RankableMetrics.foreach { m =>
      valid(get(fx.rankings().rank(RankingRequest(m, W, None, 3))))
      valid(get(fx.rankings().rank(RankingRequest(m, W, Some(topicFilter), 3))))
    }
  }

  test("the ranking wraps into a valid RANKING evidence item that round-trips") {
    val out = get(fx.rankings().rank(RankingRequest(breadth, W, Some(topicFilter), 2)))
    val prov =
      scholarchain.storage.fixtures.StorageFixtures.runtimeProvenance(Vector(fx.graphRunId))
    val item = get(ExactRankings.evidence(out, prov))
    assertEquals(item.evidenceType, EvidenceType.Ranking)
    assertEquals(item.sourceUri, RankingEvidence.sourceUri(out))
    assertEquals(RankingEvidence.record(item), Right(out))
    assertEquals(
      ExactRankings.evidence(out.copy(rows = out.rows.reverse), prov).left.map(_.code),
      Left("INVALID_RANKING_RECORD")
    )
  }
}

class RuntimeCypherSuite extends FunSuite {
  import RuntimeScenario.*

  private val fx = build()
  private val run = fx.graphRunId

  test("eligibility parameters: literal canonical encoding, cap variant literal in the text") {
    val c = RuntimeCypher.eligible(FilterKind.Topic, Vector(graphDb), W, run, CandidateCap.C100)
    val call = c.toOption.get
    assertEquals(
      call.parametersJson,
      s"""{"runId":"$run","topicIds":["$graphDb"],"windowEndYear":2025,"windowStartYear":2020}"""
    )
    assert(call.text.endsWith("LIMIT 101"))
    assert(RuntimeCypher.EligibleByVenue(CandidateCap.C5000).endsWith("LIMIT 5001"))
    assertEquals(CandidateCap.forCap(101).map(_.value), Right(1000))
    assertEquals(CandidateCap.forCap(5001).left.map(_.code), Left("INVALID_CANDIDATE_CAP"))
  }

  test("every template filters by runId, has a literal LIMIT and no SKIP or LIMIT $") {
    RuntimeCypher.All.foreach { t =>
      assert(t.contains("$runId"), t)
      assert("LIMIT [0-9]+$".r.findFirstIn(t).isDefined, t)
      assert(!t.contains("SKIP") && !t.contains("LIMIT $"), t)
    }
  }

  test("R-C9 m6: every matched vertex and edge of every template is filtered by runId") {
    // Every `(x:Label)` and `[x:TYPE]` of the MATCH line carries a run; each needs its filter.
    val element = """[\(\[]([a-z]+):[A-Za-z_]+[\)\]]""".r
    RuntimeCypher.All.foreach { t =>
      val matchLine = t.linesIterator.find(_.startsWith("MATCH")).getOrElse(fail(t))
      val vars = element.findAllMatchIn(matchLine).map(_.group(1)).toVector
      assert(vars.nonEmpty, t)
      vars.foreach(v => assert(t.contains(s"$v.runId = $$runId"), s"$v in\n$t"))
    }
    Vector(
      RuntimeCypher.EligibleByTopic -> "t.runId = $runId",
      RuntimeCypher.EligibleByVenue -> "v.runId = $runId",
      RuntimeCypher.EligibleByInstitution -> "i.runId = $runId"
    ).foreach((m, f) => CandidateCap.values.foreach(c => assert(m(c).contains(f), m(c))))
  }

  test("R-C9 m6: a topic, venue or institution vertex of another run makes no one eligible") {
    val other = "run1:00000000-0000-4000-8000-0000000000f2"
    Vector(
      (FilterKind.Topic, graphDb, 3),
      (FilterKind.Venue, venue1, 2),
      (FilterKind.Institution, inst1, 2)
    ).foreach { (kind, id, n) =>
      val fx2 = build()
      val call =
        RuntimeCypher.eligible(kind, Vector(id), W, fx2.graphRunId, CandidateCap.C100).toOption.get
      assertEquals(CypherQueries.run(fx2.graph, call).map(_.size), Right(n))
      val v = fx2.graph.snapshot.vertices(id)
      fx2.graph.seedVertex(v.copy(properties = v.properties + ("runId" -> other)))
      assertEquals(CypherQueries.run(fx2.graph, call).map(_.size), Right(0))
    }
  }

  test("name, affiliation and work parameters: literal canonical encodings") {
    assertEquals(
      RuntimeCypher.byName(FilterKind.Topic, "  Graph   Databases ", run).map(_.parametersJson),
      Right(s"""{"name":"graph databases","runId":"$run"}""")
    )
    assertEquals(
      RuntimeCypher.affiliations(r(0), run).map(_.parametersJson),
      Right(s"""{"researcherId":"${r(0)}","runId":"$run"}""")
    )
    assertEquals(
      RuntimeCypher.researcherWorks(r(0), W, run).map(_.parametersJson),
      Right(
        s"""{"researcherId":"${r(0)}","runId":"$run","windowEndYear":2025,"windowStartYear":2020}"""
      )
    )
    assertEquals(
      RuntimeCypher.worksById(Vector(workId(2), workId(1)), run).map(_.parametersJson),
      Right(
        s"""{"runId":"$run","workIds":${IdEncoding
            .sortedDistinct(Vector(workId(1), workId(2)))
            .map(w => s"\"$w\"")
            .mkString("[", ",", "]")}}"""
      )
    )
  }

  test("injection-shaped values stay data: the text is the constant, the value a parameter") {
    val evil = "x') DETACH DELETE n RETURN n // $runId"
    val call = RuntimeCypher.byName(FilterKind.Venue, evil, run).toOption.get
    assertEquals(call.text, RuntimeCypher.VenuesByName)
    assertEquals(
      call.parametersJson,
      s"""{"name":"x') detach delete n return n // $$runid","runId":"$run"}"""
    )
    assertEquals(CypherQueries.run(fx.graph, call).map(_.size), Right(0))
    assertEquals(
      RuntimeCypher
        .eligible(FilterKind.Topic, Vector("tp1:x' OR 1=1"), W, run, CandidateCap.C100)
        .left
        .map(_.code),
      Left("INVALID_FILTER_IDS")
    )
    assertEquals(
      RuntimeCypher.affiliations("r1:' OR 1=1", run).left.map(_.code),
      Left("INVALID_RESEARCHER_ID")
    )
    assertEquals(
      RuntimeCypher.byName(FilterKind.Topic, "a\u0000b", run).left.map(_.code),
      Left("INVALID_FILTER_NAME")
    )
    assertEquals(
      RuntimeCypher.byName(FilterKind.Topic, "   ", run).left.map(_.code),
      Left("INVALID_FILTER_NAME")
    )
  }
}

class GraphAnalyticsReadsSuite extends FunSuite {
  import RuntimeScenario.*

  private val fx = build()
  private val a = fx.analytics()

  private def get[A](e: Either[?, A]): A = e.fold(x => fail(s"unexpected $x"), identity)

  test("filter names: resolved, ambiguous (every match with its ID), not found") {
    val one = get(a.resolveFilter(FilterKind.Topic, "graph databases"))
    assertEquals(one.status, ResolutionStatus.Resolved)
    assertEquals(one.matches.map(_.id), Vector(graphDb))
    assertEquals(
      one.eligibilityFilter,
      Some(EligibilityFilter(FilterKind.Topic, "graph databases", Some(graphDb)))
    )
    val two = get(a.resolveFilter(FilterKind.Topic, "Quantum Computing"))
    assertEquals(two.status, ResolutionStatus.Ambiguous)
    assertEquals(two.matches.map(_.id), IdEncoding.sortedDistinct(Vector(quantumA, quantumB)))
    assertEquals(two.eligibilityFilter, None)
    assertEquals(get(a.resolveFilter(FilterKind.Venue, "Nope")).status, ResolutionStatus.NotFound)
  }

  test("works with total author counts, distinct from M_r") {
    val ws = get(a.researcherWorks(r(0), W)).works
    assertEquals(ws.map(w => (w.workId, w.authorCount)), Vector((workId(1), Some(5L))))
    val m = fx.metric(r(0), W).get
    assertEquals(m.maximumCoauthorsOnOnePaper, 4L)
    assertEquals(get(a.works(m.maxTeamWorkIds)).map(_.authorCount), Vector(Some(5L)))
  }

  test("affiliations, community, component, coreness, bridges") {
    assertEquals(get(a.affiliations(r(7))).map(_.institutionId), Vector(inst1))
    val c = get(a.community(r(6), W)).get.record
    assertEquals(c.communitySize, 3L)
    assertEquals(c.communityId, IdEncoding.sortedDistinct(Vector(r(5), r(6), r(7))).head)
    assertEquals(get(a.component(r(0), W)).get.record.componentSize, 5L)
    assertEquals(get(a.coreness(r(0), W)).get.record.coreness, 4)
    val bs = get(a.bridges(r(6), W))
    assertEquals(bs.size, 3)
    assert(bs.forall(_.record.definitionRef == BridgeDefinitionRef))
    assertEquals(get(a.community(researcherId(99), W)), None)
  }

  test("cross-community edges are bounded and ordered") {
    val fx2 = RuntimeFixture
      .builder()
      .researcher(r(0), "A")
      .researcher(r(1), "B")
      .researcher(r(2), "C")
      .work(workId(1), "x", 2021, Vector(r(0), r(1)))
      .work(workId(2), "y", 2022, Vector(r(1), r(2)))
      .work(workId(3), "z", 2023, Vector(r(1), r(2)))
      .window(W)
      .communities(W, Vector(Set(r(0)), Set(r(1)), Set(r(2))))
      .build()
    val e = get(fx2.analytics().crossCommunityEdges(r(1), W, 1))
    assertEquals(e.total, 2)
    assert(!e.complete)
    assertEquals(e.rows.map(_.record.jointPublicationCount), Vector(2L))
    assertEquals(
      fx2.analytics().crossCommunityEdges(r(1), W, 0).left.map(_.code),
      Left("INVALID_LIMIT")
    )
    // R-C9 n1: the cross-community bound is its own constant.
    val max = RuntimeCypher.MaxCrossCommunityEdges
    assert(fx2.analytics().crossCommunityEdges(r(1), W, max).isRight)
    assertEquals(
      fx2.analytics().crossCommunityEdges(r(1), W, max + 1).left.map(_.code),
      Left("INVALID_LIMIT")
    )
  }

  test("R-C9 m2: a reversed-pair record is flagged, never silently reoriented") {
    val fwd = get(a.pathEvidence(r(5), r(7), W)).get
    assert(!fwd.reversed)
    assertEquals(fwd.researcherIdsFromRequestedSource, Vector(r(5), r(6), r(7)))
    val rev = get(a.pathEvidence(r(7), r(5), W)).get
    assert(rev.reversed)
    assertEquals((rev.requestedSourceId, rev.requestedTargetId), (r(7), r(5)))
    // The stored record keeps its direction (the direction of its GRAPH_PATH evidence).
    assertEquals((rev.record.sourceResearcherId, rev.record.targetResearcherId), (r(5), r(7)))
    assertEquals(rev.record.researcherIds, Vector(r(5), r(6), r(7)))
    assertEquals(rev.researcherIdsFromRequestedSource, Vector(r(7), r(6), r(5)))
    assertEquals(rev.row, fwd.row)
  }

  test("precomputed path evidence (pe1:) in either order; different component") {
    val p = get(a.pathEvidence(r(7), r(5), W)).get.record
    assertEquals(p.status, PathStatus.Found)
    assertEquals(p.hops, Some(2))
    assertEquals(p.researcherIds, Vector(r(5), r(6), r(7)))
    assert(p.pathId.startsWith("pe1:"))
    assertEquals(
      get(a.pathEvidence(r(0), r(7), W)).get.record.status,
      PathStatus.NoPathDifferentComponent
    )
    assertEquals(get(a.pathEvidence(r(0), r(1), W)), None)
  }

  test("a table above the row bound is RESULT_BOUND_EXCEEDED before any read") {
    val t = fx.tables(maxRows = 7L)
    assertEquals(t.metrics(W).left.map(_.code), Left("RESULT_BOUND_EXCEEDED"))
  }

  test("no graph: Neptune reads say GRAPH_UNAVAILABLE, S3 reads still work") {
    val off = fx.analytics(withGraph = false)
    assertEquals(off.affiliations(r(0)).left.map(_.code), Left("GRAPH_UNAVAILABLE"))
    assert(off.community(r(0), W).isRight)
  }
}

class MetricBatchSuite extends FunSuite {
  import RuntimeScenario.*

  private val fx = build()

  test("batch metric read: found in byte-wise order, missing per researcher") {
    val ids = Vector(r(2), researcherId(99), r(0), r(2))
    val b = fx.metricCache.getMany(ids, fx.graphRunId, W).toOption.get
    assertEquals(b.found.map(_.record.researcherId), IdEncoding.sortedDistinct(Vector(r(0), r(2))))
    assertEquals(b.missing, Vector(researcherId(99)))
    assert(b.found.forall(h => h.contentSha256.length == 64))
  }

  test("batch metric read: bound, window and ID checks") {
    val c = fx.metricCache
    assertEquals(
      c.getMany(r, fx.graphRunId, W, bound = 7).left.map(_.code),
      Left("RESULT_BOUND_EXCEEDED")
    )
    assertEquals(
      c.getMany(r, fx.graphRunId, "w2025-2020").left.map(_.code),
      Left("INVALID_WINDOW_LABEL")
    )
    assertEquals(
      c.getMany(Vector("x"), fx.graphRunId, W).left.map(_.code),
      Left("INVALID_RESEARCHER_ID")
    )
    assertEquals(
      c.getMany(Vector.empty, fx.graphRunId, W),
      Right(MetricBatch(Vector.empty, Vector.empty))
    )
  }
}

class QueryAuditsSuite extends FunSuite {
  import scholarchain.storage.fixtures.StorageFixtures.*
  import scholarchain.core.json.AnswerHash

  private val audit: QueryAuditRecord = QueryAuditRecord(
    queryId = queryId,
    answerId = answerResponse.answerId,
    schemaVersion = 1,
    plan = queryPlan,
    resolvedResearcherIds = IdEncoding.sortedDistinct(Vector(researcherA, researcherB)),
    resolutions = Vector.empty,
    evidenceBundleId = answerResponse.evidenceBundleId,
    evidenceIds = answerBundle.items.map(_.evidenceId),
    metricPolicyVersions = Map("graph" -> GraphPolicy),
    windowLabels = Vector("w2020-2025"),
    graphRunId = GraphRunId,
    promptVersions = Map("answer-synthesis" -> "1"),
    jsonSchemaVersions = Map("answer-response" -> "1"),
    modelId = QueryAuditRecord.OfflineModelId,
    modelVersion = "offline-deterministic-1",
    inputTokens = None,
    outputTokens = None,
    stageLatencyMs = Map("plan" -> 1L),
    totalLatencyMs = 2L,
    verificationStatus = VerificationStatus.Verified,
    reasonCodes = Vector.empty,
    abstained = false,
    answerSha256 = AnswerHash.sha256(answerResponse),
    recordedAt = "2026-11-24T12:00:00Z",
    provenance = runtimeProvenance(Vector(answerResponse.answerId))
  )

  test("put-if-absent: created, unchanged on the same record, conflict on another") {
    val t = fakeTable()
    val a = new QueryAudits(ops(t), 300000L)
    assertEquals(a.put(audit).map(_.value), Right(IdempotentOutcome.Created))
    assertEquals(a.put(audit).map(_.value), Right(IdempotentOutcome.Unchanged))
    a.put(audit.copy(totalLatencyMs = 3L)).map(_.value) match {
      case Right(IdempotentOutcome.Conflict("CONTENT_CONFLICT", Some(_))) => ()
      case other => fail(s"expected a conflict, got $other")
    }
    assertEquals(a.get(queryId), Right(Some(audit)))
    assertEquals(t.snapshot.size, 1)
    assertEquals(
      t.snapshot.head.get("pk"),
      Some(scholarchain.storage.ports.AttrValue.S(s"AUDIT#$queryId"))
    )
  }

  test("R-C9 n2: the fixture answer cites a COAUTHOR_EDGE item and passes answerAgainstBundle") {
    import scholarchain.core.validation.Validation
    import scholarchain.core.validation.Validators.given
    assertEquals(Validation.errors(answerResponse), Vector.empty)
    assertEquals(Validation.errors(answerBundle), Vector.empty)
    assertEquals(RuntimeValidators.answerAgainstBundle(answerResponse, answerBundle), Vector.empty)
    val a = answerResponse.claims.head.assertions.head
    assertEquals(
      a.evidenceIds.flatMap(e => answerBundle.items.find(_.evidenceId == e)).map(_.evidenceType),
      Vector(EvidenceType.CoauthorEdge)
    )
    // The S9-1 shape (citing only WORK_METADATA) is refused by the D9-2 rule.
    val workOnly = answerResponse.copy(claims =
      answerResponse.claims.map(c =>
        c.copy(assertions =
          c.assertions.map(_.copy(evidenceIds = Vector(answerBundle.items.head.evidenceId)))
        )
      )
    )
    assert(RuntimeValidators.answerAgainstBundle(workOnly, answerBundle).nonEmpty)
  }

  test("get by query ID: absent, invalid ID, invalid record refused") {
    val a = new QueryAudits(ops(fakeTable()), 300000L)
    assertEquals(a.get(queryId), Right(None))
    assertEquals(a.get("not-a-query").left.map(_.code), Left("INVALID_QUERY_ID"))
    assertEquals(a.put(audit.copy(answerSha256 = "x")).left.map(_.code), Left("INVALID_RECORD"))
  }
}
