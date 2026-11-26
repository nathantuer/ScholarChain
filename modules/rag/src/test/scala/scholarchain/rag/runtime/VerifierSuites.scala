package scholarchain.rag.runtime

import munit.FunSuite
import scholarchain.core.json.{Json, RankingEvidence}
import scholarchain.core.model.*
import scholarchain.core.validation.Validators.given
import scholarchain.rag.runtime.RuntimeTestFixture.*
import scholarchain.rag.runtime.RuntimeTestSupport.*

/** RAG.md section 13.8: the claim verifier, prose binding and the R-C9-2 obligations N1-N7. */
class ClaimVerifierSuite extends FunSuite with WorkflowHelpers {

  private val names =
    Map(A -> "Alice Archer", B -> "Bob Baker", C -> "Carol Chen", G -> "Grace Green")

  private def verifier(
      r: WorkflowResult,
      measure: Option[BridgeMeasure] = None,
      filters: Vector[EligibilityFilter] = Vector()
  ) =
    new ClaimVerifier(VerificationContext(r.bundle, fixture.graphRunId, filters, measure, names))

  private def find(r: WorkflowResult, p: ClaimPredicate, s: String): ClaimAssertion =
    assertions(r).find(a => a.predicate == p && a.subjectId == s).get

  private def draft(text: String, as: ClaimAssertion*): DraftClaim =
    DraftClaim(text, as.flatMap(_.evidenceIds).distinct.sorted.toVector, as.toVector)

  private lazy val breadth = ask("How many distinct coauthors does Alice Archer have?")
  private lazy val global = ask("Which researchers have the most distinct coauthors?")

  test("prose (R-P9 M1): even correct drafted wording is replaced by the rendered text") {
    val c = find(breadth, ClaimPredicate.DistinctCoauthorCount, A)
    val (vc, o) = verifier(breadth).claim(
      draft("Alice Archer has 5 distinct coauthors in w2016-2026.", c),
      Map()
    )
    assertEquals((o.status, o.textSource), (VerificationStatus.Verified, TextSource.Rendered))
    assertEquals(vc.get.text, ClaimRenderer.render(Vector(c), names, Map()))
    assert(o.failures.exists(_.startsWith("prose: drafted wording not kept")), o.failures.toString)
    // A draft whose text is exactly the template rendering has nothing to replace.
    val same = ClaimRenderer.render(Vector(c), names, Map())
    val (vs, os) = verifier(breadth).claim(draft(same, c), Map())
    assertEquals((vs.get.text, os.failures), (same, Vector()))
  }

  test("prose: right structured claim but a wrong number in the text is re-rendered") {
    val c = find(breadth, ClaimPredicate.DistinctCoauthorCount, A)
    val (vc, o) = verifier(breadth).claim(
      draft("Alice Archer has 6 distinct coauthors in w2016-2026.", c),
      Map()
    )
    assertEquals((o.status, o.textSource), (VerificationStatus.Verified, TextSource.Rendered))
    assert(vc.get.text.contains("distinct coauthors 5") && !vc.get.text.contains(" 6 "))
  }

  test("prose: an extra name, a swapped year and a value from another window are re-rendered") {
    val c = find(breadth, ClaimPredicate.DistinctCoauthorCount, A)
    Vector(
      "Alice Archer and Bob Baker have 5 distinct coauthors in w2016-2026.",
      "Alice Archer has 5 distinct coauthors in 2016-2020.",
      "Alice Archer has 5 distinct coauthors in w2021-2026."
    ).foreach { t =>
      val (_, o) = verifier(breadth).claim(draft(t, c), Map())
      assertEquals(o.textSource, TextSource.Rendered, t)
    }
    val t =
      ask("How did the distinct coauthors of Carol Chen change between 2016-2020 and 2021-2026?")
    val early = assertions(t)
      .find(a =>
        a.predicate == ClaimPredicate.DistinctCoauthorCount && a.windowLabel.contains(Early)
      )
      .get
    val late = assertions(t)
      .find(a =>
        a.predicate == ClaimPredicate.DistinctCoauthorCount && a.windowLabel.contains(Late)
      )
      .get
    val v =
      new ClaimVerifier(VerificationContext(t.bundle, fixture.graphRunId, Vector(), None, names))
    val ok = v
      .claim(
        draft(
          "Carol Chen has 5 distinct coauthors in 2016-2020. Carol Chen has 1 distinct coauthors in 2021-2026.",
          early,
          late
        ),
        Map()
      )
      ._2
    assertEquals(ok.textSource, TextSource.Rendered, ok.failures.toString)
    val swapped = v
      .claim(
        draft(
          "Carol Chen has 1 distinct coauthors in 2016-2020. Carol Chen has 5 distinct coauthors in 2021-2026.",
          early,
          late
        ),
        Map()
      )
      ._2
    assertEquals(swapped.textSource, TextSource.Rendered)
  }

  test("prose: a value bound to the wrong subject is re-rendered") {
    val ca = find(global, ClaimPredicate.DistinctCoauthorCount, A)
    val cg =
      assertions(ask("Which researchers have the most distinct coauthors in distributed systems?"))
        .find(a => a.predicate == ClaimPredicate.DistinctCoauthorCount && a.subjectId == G)
    assert(cg.isDefined, "the filtered ranking states Grace Green's distinct coauthors")
    val both = ask(
      "Which researchers have the most distinct coauthors?",
      workflow(build(), RuntimeSettings(budgets = RuntimeBudgets(defaultLimit = 20)))
    )
    val cg2 = find(both, ClaimPredicate.DistinctCoauthorCount, G)
    val ca2 = find(both, ClaimPredicate.DistinctCoauthorCount, A)
    assertEquals((ca.value, cg2.value), ("5", "2"))
    val v = verifier(both)
    val right = v
      .claim(
        draft(
          "Alice Archer has 5 distinct coauthors. Grace Green has 2 distinct coauthors.",
          ca2,
          cg2
        ),
        Map()
      )
      ._2
    assertEquals(right.textSource, TextSource.Rendered, right.failures.toString)
    val wrong = v
      .claim(
        draft(
          "Alice Archer has 2 distinct coauthors. Grace Green has 5 distinct coauthors.",
          ca2,
          cg2
        ),
        Map()
      )
      ._2
    assertEquals(wrong.textSource, TextSource.Rendered)
  }

  test("CONFLICTING: the evidence contradicts a value; only the verified assertion is kept") {
    val c = find(breadth, ClaimPredicate.DistinctCoauthorCount, A)
    val p = find(breadth, ClaimPredicate.PublicationCount, A).copy(value = "4")
    val (vc, o) = verifier(breadth).claim(draft("x", c, p), Map())
    assertEquals(o.status, VerificationStatus.Conflicting)
    assertEquals(vc.get.assertions, Vector(c))
    assert(vc.get.text.startsWith("[Conflicting evidence]"))
    assert(vc.get.uncertainty.exists(_.contains("PUBLICATION_COUNT = 3, the claim states 4")))
  }

  test("N4: subject, object, value and window are matched against the cited item's content") {
    val r = ask("Have Alice Archer and Bob Baker collaborated?")
    val dc = assertions(r).find(_.predicate == ClaimPredicate.DirectCollaboration).get
    val v = verifier(r)
    val (wa, wb) = if (A < C) (A, C) else (C, A)
    val otherPair = dc.copy(subjectId = wa, objectId = Some(wb))
    assertEquals(v.claim(draft("x", otherPair), Map())._2.kept, false)
    assertEquals(
      v.claim(draft("x", dc.copy(value = "3")), Map())._2.status,
      VerificationStatus.Conflicting
    )
    assertEquals(v.claim(draft("x", dc.copy(windowLabel = Some(Early))), Map())._2.kept, false)
    // The type is right but the subject is not: METRIC of A cited for C's breadth.
    val c = find(breadth, ClaimPredicate.DistinctCoauthorCount, A)
    assertEquals(verifier(breadth).claim(draft("x", c.copy(subjectId = C)), Map())._2.kept, false)
  }

  test("team size: M_r and author count never stand in for each other; count must be M_r + 1") {
    val r = ask("What is the largest team Alice Archer has worked in?")
    val m = find(r, ClaimPredicate.MaximumCoauthorsOnOnePaper, A)
    val n = find(r, ClaimPredicate.WorkAuthorCount, W3)
    val mt = find(r, ClaimPredicate.MaximumTeamWork, A)
    val v = verifier(r)
    assertEquals(v.claim(draft("x", m, mt, n), Map())._2.status, VerificationStatus.Verified)
    // The author count stated as M_r (5 coauthors) conflicts; M_r cited with work metadata is unsupported.
    assertEquals(
      v.claim(draft("x", m.copy(value = "5")), Map())._2.status,
      VerificationStatus.Conflicting
    )
    assertEquals(v.claim(draft("x", m.copy(evidenceIds = n.evidenceIds)), Map())._2.kept, false)
    assertEquals(
      v.claim(draft("x", n.copy(value = "4")), Map())._2.status,
      VerificationStatus.Conflicting
    )
    // A stored author count that is not M_r + 1 makes the same claim CONFLICTING.
    val wi = r.bundle.items.find(i => n.evidenceIds.contains(i.evidenceId)).get
    val tampered = wi.copy(text = wi.text.map(_.replace("\"authorCount\":5", "\"authorCount\":6")))
    val b2 = r.bundle.copy(items =
      r.bundle.items.map(i => if (i.evidenceId == wi.evidenceId) tampered else i)
    )
    val v2 = new ClaimVerifier(VerificationContext(b2, fixture.graphRunId, Vector(), None, names))
    assertEquals(
      v2.claim(draft("x", m, mt, n.copy(value = "6")), Map())._2.status,
      VerificationStatus.Conflicting
    )
  }

  test("N1: no rank is stated from an incomplete ranking, in any status; a wrong rank is dropped") {
    val capped = ask(
      "Which researchers have the most distinct coauthors?",
      workflow(build(), RuntimeSettings(budgets = RuntimeBudgets(rankingCandidateCap = 2)))
    )
    val ri = capped.bundle.items.find(_.evidenceType == EvidenceType.Ranking).get
    val rank = ClaimAssertion(
      A,
      ClaimPredicate.RankPosition,
      "1",
      None,
      Some("DISTINCT_COAUTHOR_COUNT"),
      Some(Whole),
      Some(MetricScope.WholeWindow),
      Vector(),
      Vector(ri.evidenceId)
    )
    val (vc, o) = verifier(capped).claim(draft("x", rank), Map())
    assertEquals((vc, o.kept), (None, false))
    assert(o.failures.exists(_.contains("RANKING_INCOMPLETE")))
    val g = find(global, ClaimPredicate.RankPosition, A)
    assertEquals(verifier(global).claim(draft("x", g.copy(value = "2")), Map())._2.kept, false)
    assertEquals(
      verifier(global).claim(draft("x", g), Map())._2.status,
      VerificationStatus.Verified
    )
  }

  test(
    "N2: NO_METRIC_VALUE exclusions make ranks at most partial, with the excluded count stated"
  ) {
    val r = ask("Which 3 researchers have the most distinct coauthors?")
    val ri = r.bundle.items.find(_.evidenceType == EvidenceType.Ranking).get
    val rec = RankingEvidence.record(ri).toOption.get
    val listed = (rec.rows ++ rec.tiesAtCut).map(_.researcherId).toSet
    val outside = rec.rows.headOption.map(_ => Vector(B, J, H8, I).find(x => !listed(x)).get).get
    val withExcl =
      rec.copy(excluded = Vector(RankingExclusion(outside, RankingExclusionReason.NoMetricValue)))
    val item2 = RankingEvidence.item(withExcl, ri.provenance).toOption.get
    assertEquals(scholarchain.core.validation.Validation.validate(item2).isRight, true)
    val bundle = r.bundle.copy(items = r.bundle.items.filterNot(_ == ri) :+ item2)
    val v =
      new ClaimVerifier(VerificationContext(bundle, fixture.graphRunId, Vector(), None, names))
    val top = rec.rows.head
    val a = ClaimAssertion(
      top.researcherId,
      ClaimPredicate.RankPosition,
      top.rank.toString,
      None,
      Some(rec.metric.wire),
      Some(rec.windowLabel),
      Some(MetricScope.WholeWindow),
      Vector(),
      Vector(item2.evidenceId)
    )
    val (vc, o) = v.claim(draft("x", a), Map())
    assertEquals(o.status, VerificationStatus.PartiallySupported)
    assert(
      vc.get.text.contains(
        "among researchers with a recorded value; 1 researcher(s) without a recorded value are excluded"
      )
    )
    assert(vc.get.uncertainty.exists(_.contains("not computed")))
  }

  test("N6: a bridge ranking names its measure, and a different requested measure states no rank") {
    val r = ask("Which researchers are the strongest bridges between communities?")
    floor(r)
    assert(
      r.answer.claims.head.text
        .contains("The bridge ranking uses the measure participation coefficient.")
    )
    val rk = assertions(r).find(_.predicate == ClaimPredicate.RankPosition).get
    assertEquals(
      verifier(r, Some(BridgeMeasure.CrossCommunityDegree)).claim(draft("x", rk), Map())._2.kept,
      false
    )
    val e2e = ask("Which researchers have the highest cross-community degree?")
    floor(e2e)
    assertEquals(ranks(e2e), Vector())
    assert(e2e.answer.answerText.contains("not stored, so no rank is stated"))
    assertNotEquals(e2e.answer.verificationStatus, VerificationStatus.Verified)
  }

  test("filters: an eligibility filter the workflow did not apply never verifies") {
    val f = EligibilityFilter(FilterKind.Topic, "databases", Some(T2))
    val c =
      find(breadth, ClaimPredicate.DistinctCoauthorCount, A).copy(eligibilityFilters = Vector(f))
    assertEquals(verifier(breadth).claim(draft("x", c), Map())._2.kept, false)
  }
}

/** RAG.md section 13.7: the provider boundary with a fake transport (no network). */
class ModelSynthesisSuite extends FunSuite with WorkflowHelpers {

  private def withModel(t: ModelTransport, budgets: RuntimeBudgets = RuntimeBudgets()) =
    workflow(
      build(),
      RuntimeSettings(budgets = budgets),
      synthesizer = new ModelSynthesizer(t, 0.0)
    )

  private val q = "What is the largest team Alice Archer has worked in?"

  test(
    "malformed output: one attempt plus 2 retries, then the deterministic fallback, verified alike"
  ) {
    val t = new ScriptedTransport(
      Vector(
        ok("not json"),
        ok("{\"schemaId\":\"answer-draft-v1\"}"),
        ok("""{"schemaId":"answer-draft-v1","claims":[],"thinking":"x"}""")
      )
    )
    val r = ask(q, withModel(t))
    floor(r)
    assertEquals(t.calls, 3)
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.ModelOutputInvalid))
    assertEquals(r.answer.claims.map(_.text), ask(q).answer.claims.map(_.text))
    assertEquals(
      (r.audit.modelId, r.audit.inputTokens, r.audit.outputTokens),
      ("scripted-test-model", Some(300L), Some(60L))
    )
    assertEquals(r.answer.verificationStatus, VerificationStatus.Verified)
  }

  test("an unavailable model is not retried: MODEL_UNAVAILABLE and the fallback") {
    val t = new ScriptedTransport(Vector(Left(ModelFailure("MODEL_CALL_FAILED", "x"))))
    val r = ask(q, withModel(t))
    floor(r)
    assertEquals(t.calls, 1)
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.ModelUnavailable))
  }

  test("a valid draft is used and verified; unsupported model claims are removed and labelled") {
    val base = ask(q)
    val good = draftOf(base.answer)
    val wrong = (
      "Alice Archer has 9 coauthors.",
      base.answer.claims.last.evidenceIds,
      Vector(base.answer.claims.last.assertions.head.copy(subjectId = B))
    )
    val t = new ScriptedTransport(Vector(ok(draftJson(good :+ wrong))))
    val r = ask(q, withModel(t))
    floor(r)
    assertEquals(t.calls, 1)
    assertEquals(r.answer.claims.size, good.size)
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.ClaimRemovedByVerification))
    assertEquals(r.answer.verificationStatus, VerificationStatus.PartiallySupported)
    assertEquals(r.verification.count(!_.kept), 1)
  }

  test("prompts: delimited data, bounded RANKING rows and never raw RANKING text (N7)") {
    val t = new ScriptedTransport(Vector(ok("""{"schemaId":"answer-draft-v1","claims":[]}""")))
    val r = ask("Which 3 researchers have the most distinct coauthors?", withModel(t))
    floor(r)
    val prompt = t.prompts.head
    val raw = r.bundle.items.find(_.evidenceType == EvidenceType.Ranking).flatMap(_.text).get
    assert(!prompt.contains(raw) && !prompt.contains("\"candidateCap\""))
    assert(prompt.contains("RANK_POSITION subject="))
    assert(prompt.contains("<facts>") && prompt.contains("</facts>"))
    // No model claims: the answer abstains rather than inventing one.
    assert(r.answer.abstained)
  }

  test(
    "context budget: an over-long prompt is never sent (BUDGET_EXCEEDED, deterministic answer)"
  ) {
    val t = new ScriptedTransport(Vector(ok("""{"schemaId":"answer-draft-v1","claims":[]}""")))
    val r = ask(
      "Which researchers have the most distinct coauthors?",
      withModel(t, RuntimeBudgets(contextChars = 1000))
    )
    floor(r)
    assertEquals(t.calls, 0)
    assert(r.answer.reasonCodes.contains(AnswerReasonCode.BudgetExceeded))
  }

  test("the Converse request is built from configuration only (no client, no network)") {
    val req = BedrockConverseTransport.request("<BEDROCK_MODEL_ID>", ModelRequest("p", 100, 0.0))
    assertEquals(req.modelId(), "<BEDROCK_MODEL_ID>")
    assertEquals(req.inferenceConfig().maxTokens().intValue, 100)
    assertEquals(req.messages().size(), 1)
  }

  test("the structured-output policy never exceeds two retries") {
    var n = 0
    val r = StructuredOutputPolicy.run[Int](5)(() => {
      n += 1; Left(StructuredFailure.Invalid("x"))
    })
    assertEquals((r.isLeft, n), (true, 3))
    assertEquals(Json.canonicalLine(1), "1")
  }
}
