package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.rag.runtime.RuntimeTestFixture.*
import scholarchain.rag.runtime.RuntimeTestSupport.*
import scholarchain.storage.load.{LoadError, RecordSource, RowError}
import scholarchain.storage.repo.{KeyValueOps, ResearcherMetricCache}
import scholarchain.storage.testkit.{FakeKeyValueTable, RuntimeFixture}

/** Fixture variants for the R-P9 repairs (placeholders only). */
object RepairFixtures {

  /**
   * The rag fixture with `r`'s coreness removed from every metric record (a null is "not
   * computed").
   */
  def withoutCoreness(r: String): RuntimeFixture =
    patchMetrics(r, _.copy(coreness = None))

  /** The rag fixture with `r`'s stored bridge score (and its measure) removed (R9-4). */
  def withoutMetricBridge(r: String): RuntimeFixture =
    patchMetrics(r, _.copy(bridgeScore = None, bridgeMeasure = None))

  /** The rag fixture with every metric record of `r` changed by `f` (placeholders only). */
  def patchMetrics(r: String, f: ResearcherMetricsV2 => ResearcherMetricsV2): RuntimeFixture = {
    val base = build()
    val patched = base.metrics.map(m => if (m.researcherId == r) f(m) else m)
    val table = new FakeKeyValueTable(RuntimeFixture.MetricTableName)
    val cache = new ResearcherMetricCache(KeyValueOps(table, base.retrier), 300000L)
    patched.foreach(m =>
      cache.put(m).fold(e => throw new IllegalStateException(e.message), identity)
    )
    base.copy(metricTable = table, metrics = patched)
  }

  /**
   * The rag fixture where `r` has no `BridgeMetric` row: its rows are moved to a researcher ID that
   * is not in the graph, so every table file keeps its row count.
   */
  def withoutBridgeRows(r: String): RuntimeFixture = {
    val base = build()
    val elsewhere = RuntimeFixture.researcherId(99)
    val old = base.sources.bridges
    val src = new RecordSource[BridgeMetric] {
      def read(f: LoadFile): Either[LoadError, Vector[Either[RowError, BridgeMetric]]] =
        old
          .read(f)
          .map(_.map(_.map(b => if (b.researcherId == r) b.copy(researcherId = elsewhere) else b)))
    }
    base.copy(sources = base.sources.copy(bridges = src))
  }

  /** The rag fixture with one researcher vertex's identity status replaced. */
  def withIdentityStatus(r: String, status: String): RuntimeFixture = {
    val fx = build()
    val v = fx.graph.snapshot.vertices(r)
    fx.graph.seedVertex(v.copy(properties = v.properties + ("identityStatus" -> status)))
    fx
  }
}

/** Review R-P9 M1 and M2: claim text is always rendered; applied filters always reach the text. */
class ProseRenderingSuite extends FunSuite with WorkflowHelpers {

  import ClaimPredicate as P

  private val names = Map(A -> "Alice Archer", B -> "Bob Baker", C -> "Carol Chen")

  private lazy val breadth = ask("How many distinct coauthors does Alice Archer have?")
  private lazy val team = ask("What is the largest team Alice Archer has worked in?")

  private def find(r: WorkflowResult, p: ClaimPredicate, s: String): ClaimAssertion =
    assertions(r).find(a => a.predicate == p && a.subjectId == s).getOrElse(fail(s"no $p of $s"))

  /**
   * The draft is VERIFIED, its wording is replaced by the template text, the bad text never shows.
   */
  private def rendered(r: WorkflowResult, text: String, bad: String, as: ClaimAssertion*): Unit = {
    val v =
      new ClaimVerifier(VerificationContext(r.bundle, fixture.graphRunId, Vector(), None, names))
    val d = DraftClaim(text, as.flatMap(_.evidenceIds).distinct.sorted.toVector, as.toVector)
    val (vc, o) = v.claim(d, Map())
    assertEquals(o.status, VerificationStatus.Verified, o.failures.toString)
    assertEquals(o.textSource, TextSource.Rendered, text)
    assertEquals(vc.get.text, ClaimRenderer.render(as.toVector, names, Map()))
    assert(!vc.get.text.contains(bad), s"'$bad' in VERIFIED text: ${vc.get.text}")
  }

  test("M1(a): 'coauthors' is never read as the work's author count") {
    val m = find(team, P.MaximumCoauthorsOnOnePaper, A)
    val mt = find(team, P.MaximumTeamWork, A)
    val n = assertions(team).find(a => a.predicate == P.WorkAuthorCount && a.subjectId == W3).get
    assertEquals((m.value, mt.value, n.value), ("4", W3, "5"))
    rendered(
      team,
      s"Alice Archer has 5 coauthors on her maximum-team work $W3.",
      "5 coauthors",
      m,
      mt,
      n
    )
  }

  test("M1(b): two values of one sentence never bind crosswise") {
    val c = find(breadth, P.DistinctCoauthorCount, A)
    val m = find(breadth, P.MaximumCoauthorsOnOnePaper, A)
    assertEquals((c.value, m.value), ("5", "4"))
    rendered(
      breadth,
      "Alice Archer has 4 distinct coauthors, and at most 5 coauthors on one paper.",
      "4 distinct coauthors",
      c,
      m
    )
  }

  test("M1(c): ordinals, number words, negation, comparatives and a lowercase topic never stay") {
    val c = find(breadth, P.DistinctCoauthorCount, A)
    Vector(
      "Alice Archer has 5 distinct coauthors, the 2nd most of any researcher." -> "2nd",
      "Alice Archer has seven distinct coauthors." -> "seven",
      "Alice Archer does not have 5 distinct coauthors." -> "not",
      "Alice Archer has more than 5 distinct coauthors." -> "more than",
      "Alice Archer has the most distinct coauthors: 5." -> "the most",
      "Alice Archer has 5 distinct coauthors in graph mining." -> "graph mining"
    ).foreach((t, bad) => rendered(breadth, t, bad, c))
  }

  test("M1(d): a number equal to a work year is never kept as a metric value") {
    val m = find(team, P.MaximumCoauthorsOnOnePaper, A)
    val y = assertions(team).find(a => a.predicate == P.WorkYear && a.subjectId == W3).get
    assertEquals(y.value, "2019")
    rendered(team, "Alice Archer has 2019 coauthors on one paper.", "2019 coauthors", m, y)
  }

  test("M1: a model-drafted answer never keeps drafted wording, in any status") {
    val q = "How many distinct coauthors does Alice Archer have?"
    val base = ask(q)
    val claims =
      base.answer.claims.map(c => ("Alice Archer is ranked 1st.", c.evidenceIds, c.assertions))
    val t = new ScriptedTransport(Vector(ok(draftJson(claims))))
    val r = ask(q, workflow(build(), synthesizer = new ModelSynthesizer(t, 0.0)))
    floor(r)
    assertEquals(t.calls, 1)
    assert(r.verification.forall(_.textSource != TextSource.Draft), r.verification.toString)
    assert(!r.answer.answerText.contains("ranked 1st"), r.answer.answerText)
    assertEquals(r.answer.claims.map(_.text), base.answer.claims.map(_.text))
  }

  // Human decision G9-6 (R9-6, RAG.md section 13.11) replaced the M2 repair of this case: a draft
  // that drops the applied filter no longer keeps the assertion with a restored sentence; the
  // assertion is rejected, so no stored assertion lacks the filter its text states. The S3
  // sentence is still never shown without the filter (it is never shown for an unfiltered value).
  test("M2 (G9-6): a draft that drops the eligibility filter is rejected, never shown unfiltered") {
    val q = "Which researchers have the most distinct coauthors in distributed systems?"
    val base = ask(q)
    val f = assertions(base).find(_.predicate == P.RankPosition).get.eligibilityFilters.head
    val claims = base.answer.claims
      .map { c =>
        val as = c.assertions
          .filter(_.predicate != P.RankPosition)
          .map(_.copy(eligibilityFilters = Vector()))
        ("Plain whole-window counts.", as.flatMap(_.evidenceIds).distinct.sorted, as)
      }
      .filter(_._3.nonEmpty)
    assert(claims.nonEmpty)
    val t = new ScriptedTransport(Vector(ok(draftJson(claims))))
    val r = ask(q, workflow(build(), synthesizer = new ModelSynthesizer(t, 0.0)))
    floor(r)
    assertEquals(t.calls, 1)
    val sentence = ClaimRenderer.filterSentence(f, Whole)
    assert(sentence.contains("counts cover all their papers in w2016-2026"))
    // No assertion without the filter survives, so no unfiltered value is stated.
    assert(!r.answer.claims.flatMap(_.assertions).exists(_.eligibilityFilters.isEmpty))
    assert(r.verification.forall(o => !o.kept), r.verification.toString)
    assert(
      r.verification.flatMap(_.failures).forall(_.endsWith(ClaimVerifier.FilterOmitted)),
      r.verification.toString
    )
    assert(r.answer.abstained)
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.ClaimRemovedByVerification))
    r.answer.claims.foreach(c => assert(c.text.contains(sentence), c.text))
  }

  test("M2: the applied-filter sentence is derived from the context, not the assertion") {
    val q = "Which researchers have the most distinct coauthors in distributed systems?"
    val r = ask(q)
    val f = assertions(r).find(_.predicate == P.RankPosition).get.eligibilityFilters.head
    val c = find(r, P.DistinctCoauthorCount, G).copy(eligibilityFilters = Vector())
    val withCtx =
      new ClaimVerifier(VerificationContext(r.bundle, fixture.graphRunId, Vector(f), None, names))
    assertEquals(
      withCtx.appliedFilterSentences(Vector(c)),
      Vector(ClaimRenderer.filterSentence(f, Whole))
    )
    // A researcher the filtered ranking does not list gets no filter sentence.
    val outside =
      find(ask("How many distinct coauthors does Alice Archer have?"), P.DistinctCoauthorCount, A)
    assertEquals(withCtx.appliedFilterSentences(Vector(outside)), Vector())
    val noCtx =
      new ClaimVerifier(VerificationContext(r.bundle, fixture.graphRunId, Vector(), None, names))
    assertEquals(noCtx.appliedFilterSentences(Vector(c)), Vector())
  }
}

/** Review R-P9 M3 and m3 on the offline default path; m4 identity status. */
class MissingValueSuite extends FunSuite with WorkflowHelpers {

  import ClaimPredicate as P

  test("M3: a requested coreness with no stored value is INSUFFICIENT_EVIDENCE, never a value") {
    val q = "What is the coreness of Alice Archer?"
    val r = ask(q, workflow(RepairFixtures.withoutCoreness(A)))
    floor(r)
    assertEquals(r.plan.param(PlanParameters.Metric), Some("CORENESS"))
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.InsufficientEvidence))
    assertEquals(r.answer.verificationStatus, VerificationStatus.PartiallySupported)
    assert(
      r.answer.answerText.contains(
        s"The coreness is not computed for $A in $Whole (no stored value), so no coreness value is stated."
      ),
      r.answer.answerText
    )
    assert(!assertions(r).exists(_.predicate == P.Coreness))
    assert(!r.answer.claims.exists(_.text.contains("coreness")), r.answer.answerText)
    // Control: with a stored value the coreness is stated and nothing is noted.
    val ok = ask(q)
    assert(assertions(ok).exists(a => a.predicate == P.Coreness && a.subjectId == A))
    assert(!ok.answer.answerText.contains("not computed"))
    assert(!ok.answer.reasonCodes.contains(AnswerReasonCode.InsufficientEvidence))
  }

  test("M3: BRIDGE_RESEARCHERS with no BridgeMetric row is INSUFFICIENT_EVIDENCE, never a value") {
    val q = "Is Alice Archer a bridge between communities?"
    val r = ask(q, workflow(RepairFixtures.withoutBridgeRows(A)))
    floor(r)
    assert(r.plan.has(QueryOperation.BridgeResearchers), r.plan.ops.toString)
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.InsufficientEvidence))
    assertNotEquals(r.answer.verificationStatus, VerificationStatus.Verified)
    assert(
      r.answer.answerText.contains(
        s"The bridge score (participation coefficient) is not computed for $A in $Whole"
      ),
      r.answer.answerText
    )
    assert(!assertions(r).exists(a => a.predicate == P.BridgeScore && a.subjectId == A))
    val ok = ask(q)
    assert(assertions(ok).exists(a => a.predicate == P.BridgeScore && a.subjectId == A))
    assert(!ok.answer.answerText.contains("not computed"))
  }

  private val bridgeRanking =
    "Which 3 researchers have the most distinct coauthors, and which of them are most important for connecting otherwise separate collaboration communities?"
  private val teamRanking =
    "Which 3 researchers have the most distinct coauthors, and which of them have published papers with the largest author teams?"

  test("R9-4: a ranking with a BRIDGE_RESEARCHERS step discloses a missing stored bridge score") {
    val r = ask(bridgeRanking, workflow(RepairFixtures.withoutMetricBridge(A)))
    floor(r)
    assert(r.plan.has(QueryOperation.BridgeResearchers), r.plan.ops.toString)
    assert(ranks(r).exists(_._1 == A), ranks(r).toString)
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.InsufficientEvidence))
    assertEquals(r.answer.verificationStatus, VerificationStatus.PartiallySupported)
    assert(
      r.answer.answerText.contains(
        s"The bridge score is not computed for $A in $Whole (no stored participation coefficient " +
          "value), so no bridge score value is stated."
      ),
      r.answer.answerText
    )
    assert(!assertions(r).exists(a => a.predicate == P.BridgeScore && a.subjectId == A))
    // The other ranked researchers keep their stored bridge scores.
    assert(assertions(r).exists(a => a.predicate == P.BridgeScore && a.subjectId != A))
  }

  test("R9-4 control: the bridge ranking with every bridge score stored notes nothing") {
    val ok = ask(bridgeRanking)
    floor(ok)
    assert(assertions(ok).exists(a => a.predicate == P.BridgeScore && a.subjectId == A))
    assert(!ok.answer.answerText.contains("not computed"), ok.answer.answerText)
    assert(!ok.answer.reasonCodes.contains(AnswerReasonCode.InsufficientEvidence))
    assertEquals(ok.answer.verificationStatus, VerificationStatus.Verified)
  }

  test("R9-4: a ranking with a MAXIMUM_TEAM_SIZE step discloses a missing team-size value") {
    // Core validation keeps an empty maximum-team work list out of the metric store, so the
    // missing-value case is driven through the stage's gap rule on re-derived facts.
    val ok = ask(teamRanking)
    floor(ok)
    assert(ok.plan.has(QueryOperation.MaximumTeamSize), ok.plan.ops.toString)
    val metricFacts = ok.bundle.items
      .filter(_.evidenceType == EvidenceType.Metric)
      .flatMap(i => EvidenceFacts.of(i, fixture.graphRunId).toOption.getOrElse(Vector()))
    val listed = ranks(ok).map(_._1).distinct
    assert(listed.contains(A), listed.toString)
    def factsOf(r: String) =
      metricFacts.filter(f => f.subjectId == r && f.windowLabel.contains(Whole))
    val dropped = listed.map(r =>
      r -> factsOf(r).filterNot(f =>
        r == A && Set(P.MaximumCoauthorsOnOnePaper, P.MaximumTeamWork).contains(f.predicate)
      )
    )
    val gap = CollaborationMetrics.rankingGaps(
      Set(P.MaximumCoauthorsOnOnePaper, P.MaximumTeamWork),
      dropped,
      Whole,
      None
    )
    assertEquals(
      gap.reasons,
      Vector(AnswerReasonCode.InsufficientEvidence)
    )
    assertEquals(
      gap.notes,
      Vector(
        s"The maximum coauthors on one paper is not computed for $A in $Whole (no stored value), so no maximum coauthors on one paper value is stated.",
        s"The maximum-team work list is not computed for $A in $Whole (no stored value), so no maximum-team work list value is stated."
      )
    )
    // Control: the stored facts of the same researchers produce no gap.
    val full = CollaborationMetrics.rankingGaps(
      Set(P.MaximumCoauthorsOnOnePaper, P.MaximumTeamWork),
      listed.map(r => r -> factsOf(r)),
      Whole,
      None
    )
    assertEquals((full.reasons, full.notes), (Vector(), Vector()))
  }

  test("R9-4: a bridge score of another measure is not the requested measure's value") {
    val ok = ask(bridgeRanking)
    val metricFacts = ok.bundle.items
      .filter(_.evidenceType == EvidenceType.Metric)
      .flatMap(i => EvidenceFacts.of(i, fixture.graphRunId).toOption.getOrElse(Vector()))
      .filter(f => f.subjectId == A && f.windowLabel.contains(Whole))
    assert(metricFacts.exists(_.predicate == P.BridgeScore), metricFacts.toString)
    val other = CollaborationMetrics.rankingGaps(
      Set(P.BridgeScore),
      Vector(A -> metricFacts),
      Whole,
      Some(BridgeMeasure.CrossCommunityDegree)
    )
    assertEquals(
      other.notes,
      Vector(
        s"The bridge score is not computed for $A in $Whole (no stored cross-community degree value), so no bridge score value is stated."
      )
    )
    val same = CollaborationMetrics.rankingGaps(
      Set(P.BridgeScore),
      Vector(A -> metricFacts),
      Whole,
      Some(BridgeMeasure.ParticipationCoefficient)
    )
    assertEquals(same.notes, Vector())
  }

  test("R9-4 control: the team-size ranking with every work list stored notes nothing") {
    val ok = ask(teamRanking)
    floor(ok)
    assert(assertions(ok).exists(a => a.predicate == P.MaximumTeamWork && a.subjectId == A))
    assert(!ok.answer.answerText.contains("not computed"), ok.answer.answerText)
    assert(!ok.answer.reasonCodes.contains(AnswerReasonCode.InsufficientEvidence))
    assertEquals(ok.answer.verificationStatus, VerificationStatus.Verified)
  }

  test("R9-4: the not-computed note names the bridge measure only when one is given") {
    assertEquals(
      CollaborationMetrics
        .notComputedText("bridge score", Vector(A), Whole, Some("cross-community degree")),
      Some(
        s"The bridge score is not computed for $A in $Whole (no stored cross-community degree value), so no bridge score value is stated."
      )
    )
    assertEquals(CollaborationMetrics.notComputedText("bridge score", Vector(), Whole), None)
  }

  test("m3: a cut coauthor listing is BUDGET_EXCEEDED and at most PARTIALLY_SUPPORTED") {
    val q = "Who are the direct coauthors of Alice Archer?"
    def run(limit: Int) =
      ask(q, workflow(build(), RuntimeSettings(budgets = RuntimeBudgets(neighbourLimit = limit))))
    val cut = run(2)
    floor(cut)
    assert(cut.plan.has(QueryOperation.DirectCollaboration))
    assertEquals(
      cut.answer.claims.count(_.assertions.exists(_.predicate == P.DirectCollaboration)),
      2
    )
    assert(cut.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded))
    assertEquals(cut.answer.verificationStatus, VerificationStatus.PartiallySupported)
    assert(cut.answer.answerText.contains("At most 2 direct coauthors are listed"))
    // Alice Archer has exactly 5 coauthors: a bound of 5 lists them all, which is not a cut.
    val full = run(5)
    floor(full)
    assertEquals(
      full.answer.claims.count(_.assertions.exists(_.predicate == P.DirectCollaboration)),
      5
    )
    assert(!full.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded))
    assert(!full.answer.answerText.contains("direct coauthors are listed"))
  }

  test("m3: a cut supporting-work list is BUDGET_EXCEEDED and at most PARTIALLY_SUPPORTED") {
    val q = "Have Alice Archer and Bob Baker collaborated?"
    val cut =
      ask(q, workflow(build(), RuntimeSettings(budgets = RuntimeBudgets(maxSupportingWorks = 1))))
    floor(cut)
    assert(cut.plan.has(QueryOperation.DirectCollaboration))
    assert(cut.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded))
    assertEquals(cut.answer.verificationStatus, VerificationStatus.PartiallySupported)
    assert(cut.answer.answerText.contains("Only some supporting works of the pair are listed"))
    val full = ask(q)
    assert(!full.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded))
  }

  test("m4: a lone SINGLETON_UNDECIDED link is not resolved; the answer abstains and says why") {
    val q = "How many distinct coauthors does Carol Chen have?"
    val r = ask(q, workflow(RepairFixtures.withIdentityStatus(C, "SINGLETON_UNDECIDED")))
    floor(r)
    assertEquals(
      r.resolutions.map(x => (x.status, x.candidates.size, x.selectedResearcherId)),
      Vector((ResolutionStatus.NotFound, 0, None))
    )
    assert(r.answer.abstained)
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.InsufficientEvidence))
    // Core ties NOT_FOUND to IDENTITY_NOT_FOUND; the text does not claim that no researcher matches.
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.IdentityNotFound))
    assert(
      r.answer.answerText.contains(
        s"Carol Chen ($C), whose identity is not decided (SINGLETON_UNDECIDED)"
      )
    )
    assert(!r.answer.answerText.contains("matches no researcher"), r.answer.answerText)
    // SINGLETON and CLUSTERED are decided and resolve.
    Vector("SINGLETON", "CLUSTERED").foreach { s =>
      val ok = ask(q, workflow(RepairFixtures.withIdentityStatus(C, s)))
      assertEquals(ok.resolutions.map(_.selectedResearcherId), Vector(Some(C)), s)
      assert(!ok.answer.abstained, s)
    }
  }
}

/** Review R-P9 m1, m2, n2 and n3: LLM plans get the D1 protections and are audited. */
class LlmPlanRepairSuite extends FunSuite with WorkflowHelpers {

  private val windows = Vector(Early, Late, Whole)
  private val prov = RuntimeProvenance(TraceId, fixture.graphRunId)

  private def llm(json: String) = new ScriptedTransport(Vector(ok(json)))

  private def planWith(q: String, json: String) =
    new QueryPlanner(windows, RuntimeBudgets(), Some(new LlmPlanner(llm(json), 2, 500)))
      .plan(q, TraceId, prov)

  private def plan(steps: String, flag: Boolean = false) =
    s"""{"schemaId":"query-plan-v1","steps":[$steps],"requiresFilterRestrictedMetric":$flag}"""

  // R-P9-3 MINOR-A: an LLM plan's names and filter values must occur in the question, so the
  // question the grammar cannot parse names every value these plans use.
  private val unparsed =
    "zzz unparseable request naming Alice Archer, Bob Baker, databases and Journal of Graphs"

  test("m1: an LLM plan with two filters, or a filter the workflow does not apply, is refused") {
    val two = plan(
      """{"operation":"RESEARCHER_RANKING","parameters":{"metric":"DISTINCT_COAUTHOR_COUNT","limit":"5","topic":"databases","venue":"Journal of Graphs"}}"""
    )
    assertEquals(planWith(unparsed, two).left.map(_.code), Left("UNSUPPORTED_OPERATION"))
    // R10-1R (F2): fixed text; the filter values are not repeated.
    assert(planWith(unparsed, two).left.exists(_.message == QueryPlanner.SeveralFiltersMessage))
    assert(planWith(unparsed, two).left.exists(e => !e.message.contains("Journal of Graphs")))
    val elsewhere = plan(
      """{"operation":"COAUTHOR_BREADTH","parameters":{"researcherName":"Alice Archer","metric":"DISTINCT_COAUTHOR_COUNT","topic":"databases"}}"""
    )
    assert(
      planWith(unparsed, elsewhere).left.exists(_.message == QueryPlanner.SeveralFiltersMessage)
    )
    assert(planWith(unparsed, elsewhere).left.exists(e => !e.message.contains("databases")))
    val twoRankings = plan(
      """{"operation":"RESEARCHER_RANKING","parameters":{"metric":"DISTINCT_COAUTHOR_COUNT","limit":"5"}},{"operation":"RESEARCHER_RANKING","parameters":{"metric":"WEIGHTED_DEGREE","limit":"5"}}"""
    )
    assertEquals(planWith(unparsed, twoRankings).left.map(_.code), Left("UNSUPPORTED_OPERATION"))
    val one = plan(
      """{"operation":"RESEARCHER_RANKING","parameters":{"metric":"DISTINCT_COAUTHOR_COUNT","limit":"5","topic":"databases"}}"""
    )
    assert(planWith(unparsed, one).isRight)
  }

  test("m1: the filter-restricted flag is computed by rag, never taken from the model") {
    val ranked = (flag: Boolean) =>
      plan(
        """{"operation":"RESEARCHER_RANKING","parameters":{"metric":"DISTINCT_COAUTHOR_COUNT","limit":"5","topic":"databases"}}""",
        flag
      )
    val restricted = "zzz only counting papers in databases"
    assertEquals(
      planWith(restricted, ranked(false)).map(_.requiresFilterRestrictedMetric),
      Right(true)
    )
    assertEquals(
      planWith(unparsed, ranked(true)).map(_.requiresFilterRestrictedMetric),
      Right(false)
    )
    val named = plan(
      """{"operation":"COMMUNITY","parameters":{"researcherName":"Alice Archer"}}""",
      true
    )
    assertEquals(planWith(unparsed, named).map(_.requiresFilterRestrictedMetric), Right(false))
  }

  test("m1: an uninterpretable filter phrase is refused on the LLM path too") {
    val valid = plan("""{"operation":"COMMUNITY","parameters":{"researcherName":"Alice Archer"}}""")
    val t = llm(valid)
    val r = new QueryPlanner(windows, RuntimeBudgets(), Some(new LlmPlanner(t, 2, 500)))
      .plan("zzz in graph communities", TraceId, prov)
    assertEquals(t.calls, 1, "the grammar does not parse, so the LLM planner is asked")
    // R10-1R (F2): fixed text; the phrase is not repeated.
    assert(r.left.exists(_.message == QueryPlanner.UninterpretableFilterMessage), r.toString)
  }

  test("n3: researcherId, secondResearcherId and communityId plan parameters are refused") {
    Vector(
      """{"operation":"COMMUNITY","parameters":{"researcherName":"Alice Archer","researcherId":"x"}}""",
      """{"operation":"SHORTEST_PATH","parameters":{"researcherName":"Alice Archer","secondResearcherName":"Bob Baker","secondResearcherId":"x"}}""",
      """{"operation":"COMMUNITY","parameters":{"researcherName":"Alice Archer","communityId":"x"}}"""
    ).foreach { s =>
      val r = planWith(unparsed, plan(s))
      assert(r.left.exists(_.message.contains("is not supported")), s"$s -> $r")
    }
  }

  test("m2: the audit records the LLM planner's prompt version, model ID and token counts") {
    val json = plan("""{"operation":"COMMUNITY","parameters":{"researcherName":"Alice Archer"}}""")
    val t = llm(json)
    val wf = OfflineRuntime.scriptedLlmWorkflow(
      build(),
      new LlmPlanner(t, 2, 500),
      RuntimeSettings(),
      None,
      DeterministicSynthesizer,
      RuntimeClock.fixed(Now)
    )
    val r = ask(unparsed, wf)
    floor(r)
    assertEquals(t.calls, 1)
    assertEquals(r.plan.plan.plannerVersion, RuntimeArtifacts.LlmPlannerVersion)
    assertEquals(
      (r.audit.modelId, r.audit.inputTokens, r.audit.outputTokens),
      ("scripted-test-model", Some(100L), Some(20L))
    )
    assertEquals(r.audit.promptVersions.get(RuntimeArtifacts.PlannerPromptId), Some("v1"))
    assertEquals(
      r.audit.promptVersions.get(RuntimeAudit.PlannerModelKey),
      Some("scripted-test-model")
    )
    // Model synthesis too: token counts are the sum of both calls.
    val t2 = llm(json)
    val s = new ScriptedTransport(Vector(ok("""{"schemaId":"answer-draft-v1","claims":[]}""")))
    val wf2 = OfflineRuntime.scriptedLlmWorkflow(
      build(),
      new LlmPlanner(t2, 2, 500),
      RuntimeSettings(),
      None,
      new ModelSynthesizer(s, 0.0),
      RuntimeClock.fixed(Now)
    )
    val r2 = ask(unparsed, wf2)
    assertEquals((r2.audit.inputTokens, r2.audit.outputTokens), (Some(200L), Some(40L)))
    // The grammar path records no planner entry.
    val g = ask("How many distinct coauthors does Alice Archer have?")
    assert(!g.audit.promptVersions.contains(RuntimeArtifacts.PlannerPromptId))
    assertEquals(g.audit.modelId, QueryAuditRecord.OfflineModelId)
  }

  test("n2: placeholders inside the question or the data are never expanded") {
    val p = RuntimeArtifacts.answerPrompt.toOption.get
    val out = p.render(
      Map(
        "QUESTION" -> "q {{FACTS}} {{{CONTEXT}}}",
        "FACTS" -> "SECRET-FACTS",
        "CONTEXT" -> "ctx {{QUESTION}}"
      )
    )
    assertEquals(out.split("SECRET-FACTS", -1).length, 2, out) // only the FACTS block holds it
    assert(!out.contains("{{"), out)
    assert(out.contains("q { {FACTS} }"), out)
  }
}
