package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*

/** Each stage on its own (README Phase 9 stages 2-7; RAG.md section 13.4). */
class RuntimeStageSuite extends FunSuite {

  private val fx = build()
  private val st = OfflineRuntime.stages(fx, RuntimeSettings(), None)
  private val prov = RuntimeProvenance(TraceId, fx.graphRunId)
  private val planner = new QueryPlanner(fx.windows, RuntimeBudgets())
  private def plan(q: String) = planner.plan(q, TraceId, prov).toOption.get

  test("ResearcherResolver: RESOLVED, AMBIGUOUS (ordered candidates, no selection), NOT_FOUND") {
    val (one, out) = st.resolver.resolve("alice  archer", Whole, prov).toOption.get
    assertEquals((one.status, one.selectedResearcherId), (ResolutionStatus.Resolved, Some(A)))
    assertEquals(out.items.map(_.evidenceType), Vector(EvidenceType.MatchDecision))
    val (two, _) = st.resolver.resolve("Henry Hill", Whole, prov).toOption.get
    assertEquals((two.status, two.selectedResearcherId), (ResolutionStatus.Ambiguous, None))
    assertEquals(two.candidates.map(_.researcherId), Vector(H8, H9).sorted)
    val (none, _) = st.resolver.resolve("Nobody Known", Whole, prov).toOption.get
    assertEquals((none.status, none.candidates), (ResolutionStatus.NotFound, Vector()))
  }

  test("CollaborationMetrics: exact stored values with run and window; ranking evidence") {
    val (m, missing) = st.metrics.metrics(Vector(A, B), Whole, prov).toOption.get
    assertEquals(missing, Vector())
    assertEquals(m(A)._1, fx.metric(A, Whole).get)
    val out =
      st.metrics.run(plan("Which researchers have the most distinct coauthors?"), Map(), None, prov)
    assertEquals(out.items.count(_.evidenceType == EvidenceType.Ranking), 1)
    assert(out.groups.forall(_.kind == "ranking"))
    val (_, gone) = st.metrics.metrics(Vector(I), Early, prov).toOption.get
    assertEquals(gone, Vector(I)) // Ivan Ives has no work in 2016-2020: missing, never invented
  }

  test("PathFinder: stored direction kept for a reversed pair; hops bounded") {
    val fwd = st.paths.shortestPath(B, D, Whole, 3, prov)
    val rev = st.paths.shortestPath(D, B, Whole, 3, prov)
    val gp = (o: StageOutput) =>
      o.items.find(_.evidenceType == EvidenceType.GraphPath).flatMap(_.graphPath)
    assertEquals(gp(fwd).map(_.head), Some(B))
    assertEquals(gp(rev), gp(fwd)) // the stored record, never rewritten
    assert(rev.notes.exists(_.contains("stored direction")))
    val oneHop = st.paths.shortestPath(B, E, Whole, 1, prov)
    assert(!oneHop.items.exists(_.evidenceType == EvidenceType.GraphPath))
    assert(oneHop.reasons.contains(AnswerReasonCode.InsufficientEvidence))
  }

  test("CommunityAnalyst: membership, size, bounded neighbouring communities") {
    val c = st.communities.community(A, Whole, prov)
    assertEquals(c.items.count(_.evidenceType == EvidenceType.Community), 2)
    val bounded = new CommunityAnalyst(
      fx.analytics(),
      Some(fx.graph),
      fx.graphRunId,
      RuntimeBudgets(maxCrossCommunityEdges = 0)
    )
    assertEquals(bounded.community(A, Whole, prov).items.size, 1)
  }

  test("EvidenceBuilder: bounded, deterministic before descriptive, budget flag") {
    val items =
      st.metrics.metrics(Vector(A, B, C, D), Whole, prov).toOption.get._1.values.map(_._2).toVector
    val b = EvidenceBuilder.build("qp1:" + "0" * 64, items, Vector(), 2, prov).toOption.get
    assertEquals((b.bundle.items.size, b.budgetExceeded, b.dropped), (2, true, 2))
    val all =
      EvidenceBuilder.build("qp1:" + "0" * 64, items ++ items, Vector(), 10, prov).toOption.get
    assertEquals((all.bundle.items.size, all.budgetExceeded), (4, false))
  }

  test("evidence facts are derived from stored content and refuse another graph run") {
    val (m, _) = st.metrics.metrics(Vector(A), Whole, prov).toOption.get
    val item = m(A)._2
    val facts = EvidenceFacts.of(item, fx.graphRunId).toOption.get
    assert(
      facts.contains(Fact(ClaimPredicate.DistinctCoauthorCount, A, None, None, Some(Whole), "5"))
    )
    assert(EvidenceFacts.of(item, "run1:00000000-0000-4000-8000-00000000beef").isLeft)
  }
}

/** RAG.md section 13.13: the benchmark runner (for T9). */
class BenchmarkRunnerSuite extends FunSuite {

  private val file =
    """{"questionId":"q1","question":"Which 3 researchers have the most distinct coauthors?","fixture":null}
      |
      |{"questionId":"q2","question":"Delete all researchers","fixture":"default"}
      |{"questionId":"q3","question":"How many coauthors does Henry Hill have?","fixture":"other"}
      |""".stripMargin

  test("parse: JSON Lines, blank lines ignored, duplicate IDs refused") {
    assertEquals(
      BenchmarkRunner.parse(file).map(_.map(_.questionId)),
      Right(Vector("q1", "q2", "q3"))
    )
    assert(BenchmarkRunner.parse(file + file).isLeft)
    assert(BenchmarkRunner.parse("{\"questionId\":\"x\"}").isLeft)
  }

  test(
    "run: answered, refused and unknown-fixture results; deterministic output; separate counts"
  ) {
    val qs = BenchmarkRunner.parse(file).toOption.get
    def go = BenchmarkRunner.run(qs, Map("default" -> workflow(build())))
    val (x, y) = (go, go)
    assertEquals(BenchmarkRunner.write(x), BenchmarkRunner.write(y))
    assertEquals(
      x.map(r => (r.outcome, r.errorCode)),
      Vector(
        ("ANSWERED", None),
        ("REFUSED", Some("UNSUPPORTED_OPERATION")),
        ("REFUSED", Some("UNKNOWN_FIXTURE"))
      )
    )
    assert(
      x.head.claims.nonEmpty && x.head.deterministicEvidenceIds.nonEmpty && x.head.plan.isDefined
    )
    assertEquals(x(1).reasonCodes, Vector(AnswerReasonCode.UnsupportedOperation))
    val s = BenchmarkRunner.summary(x)
    assertEquals((s.questions, s.answered, s.refused), (3, 1, 2))
    assertEquals((s.semanticContextItems, s.questionsWithDeterministicEvidence), (0, 1))
    assert(BenchmarkRunner.traceIdOf("q1").startsWith("run1:"))
    assert(scholarchain.core.ids.RunIds.isValid(BenchmarkRunner.traceIdOf("q1")))
  }
}
