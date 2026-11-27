package scholarchain.tests.phase11

import munit.FunSuite
import scholarchain.core.model.*
import scholarchain.er.adjudication.{
  Adjudication,
  AdjudicationResponse,
  AdjudicationVocabulary,
  PromptTemplate,
  SideEvidence
}
import scholarchain.er.cluster.{ClusterResult, ClusterRun, Clusters}
import scholarchain.er.exact.{ConflictReport, EntityLevel}
import scholarchain.tests.phase11.P11.right
import scholarchain.tests.phase11.P11Er.*

/** The three-mention input of review R-P11-1C MAJOR-1 and its LLM adjudication. */
object P11ErScenario {

  val Name = "Wei Wang"
  val A: Paper = paper("conf/p11/WangA20", Vector(Name, "Ana Alpha"), "Graph sketches", 2020)
  val B: Paper = paper("conf/p11/WangB21", Vector(Name, "Ana Alpha"), "Stream sketches", 2021)
  val C: Paper = paper("conf/p11/WangC22", Vector(Name, "Cid Gamma"), "Protein folding", 2022)

  val a: String = A.mention(1)
  val b: String = B.mention(1)
  val c: String = C.mention(1)

  val ab: MatchCandidate = candidate(a, b)
  val bc: MatchCandidate = candidate(b, c)
  val ac: MatchCandidate = candidate(a, c)

  val idx = index(Seq(A, B, C), Seq(ab, bc, ac))

  /** a-b and b-c: probabilistic ACCEPTs (score at or above the accept threshold). */
  val acceptAb: MatchDecision =
    decision(ab, MatchOutcome.Accepted, Vector("SCORE_ACCEPT"), 0.97)
  val acceptBc: MatchDecision =
    decision(bc, MatchOutcome.Accepted, Vector("SCORE_ACCEPT"), 0.96)

  /** a-c: a probabilistic REJECT (score below the reject threshold). */
  val rejectAcScore: MatchDecision =
    decision(ac, MatchOutcome.Rejected, Vector("SCORE_REJECT"), 0.1)

  /** a-c in the LLM band: an UNRESOLVED, LLM_ELIGIBLE prior. */
  def prior(cand: MatchCandidate): MatchDecision =
    decision(cand, MatchOutcome.Unresolved, Vector("LLM_ELIGIBLE"), 0.7)

  private def side(p: Paper, coauthor: String) =
    SideEvidence(
      name = Some(Name),
      title = Some(p.work.title),
      year = p.work.year,
      coauthors = Vector(coauthor)
    )

  /** The adjudicated decision of `cand` for a scripted model answer (no model is called). */
  def adjudicated(
      cand: MatchCandidate,
      left: Paper,
      right: Paper,
      decisionWord: String,
      codes: Vector[String],
      confidence: Double
  ): MatchDecision = {
    val p = prior(cand)
    assert(Adjudication.isSendable(p), Adjudication.ineligibility(p).toString)
    val template = P11.right(PromptTemplate.load())
    val request = P11.right(
      Adjudication.buildRequest(
        cand,
        p,
        side(left, left.work.authors(1).rawName),
        side(right, right.work.authors(1).rawName),
        template
      )
    )
    val raw = ujson
      .Obj(
        "candidateIds" -> ujson.Arr(cand.leftId, cand.rightId),
        "citedFields" -> ujson.Arr("left.name", "right.name"),
        "confidence" -> confidence,
        "decision" -> decisionWord,
        "reasonCodes" -> ujson.Arr.from(codes.map(ujson.Str(_)))
      )
      .render()
    val response = AdjudicationResponse
      .validate(raw, request)
      .fold(es => throw new AssertionError(es.mkString("; ")), identity)
    P11.right(Adjudication.toDecision(cand, p, request, response, "p11-scripted-model", Ctx))
  }

  /** a-c REJECTED by the (scripted) LLM. */
  lazy val rejectAcLlm: MatchDecision =
    adjudicated(ac, A, C, "REJECT", Vector("TITLE_INCONSISTENT", "COAUTHORS_DISJOINT"), 0.9)

  /**
   * Whether a REJECTED pair (x, y) sits silently inside one cluster: both in one cluster and no
   * report names the REJECTED decision. A report is any field of the cluster result (or run), the
   * pairwise decision list excepted, that names the decision ID, or a changed output copy of the
   * REJECTED decision itself. Either acceptable policy (cannot-link, or report and count) passes.
   */
  def silentResult(r: ClusterResult, x: String, y: String, rejected: MatchDecision): Boolean =
    r.clusterIndex(x) == r.clusterIndex(y) && !r.toString.contains(rejected.decisionId)

  def silentRun(out: ClusterRun, x: String, y: String, rejected: MatchDecision): Boolean = {
    val r = out.researchers
    val sameCluster = r.clusterIndex(x) == r.clusterIndex(y)
    val reportText = out.productElementNames
      .zip(out.productIterator)
      .filterNot(_._1 == "decisions")
      .map(_._2.toString)
      .mkString("\n")
    val rewritten = out.decisions.find(_.decisionId == rejected.decisionId).exists(_ != rejected)
    sameCluster && !reportText.contains(rejected.decisionId) && !rewritten
  }
}

/**
 * Review R-P11-1C MAJOR-1 (owner entity-resolution-engineer; fix policy is a human decision): a
 * REJECTED pairwise decision is never silently inside one researcher cluster. These tests are
 * expected to FAIL until the owner repairs the defect; they pass under either policy (a cannot-link
 * rule that keeps a and c apart, or a report that names or counts the contradiction).
 */
class P11ClusterRejectedPairSuite extends FunSuite {
  import P11ErScenario.*

  test("precondition: the scenario's three decisions are valid and the LLM answer is REJECTED") {
    assertEquals(acceptAb.decision, MatchOutcome.Accepted)
    assertEquals(acceptBc.decision, MatchOutcome.Accepted)
    assertEquals(rejectAcScore.decision, MatchOutcome.Rejected)
    assertEquals(rejectAcLlm.decision, MatchOutcome.Rejected)
    assertEquals(rejectAcLlm.decisionId, prior(ac).decisionId, "the md1: ID is the prior's")
    assert(rejectAcLlm.reasonCodes.contains(AdjudicationVocabulary.LlmReject))
    // Control: without the two ACCEPTs, a and c are in different clusters.
    val alone = right(Clusters.run(idx, ConflictReport.empty, Vector(rejectAcScore)))
    assertNotEquals(alone.researchers.clusterIndex(a), alone.researchers.clusterIndex(c))
  }

  test("R-P11-1C MAJOR-1 (Clusters.run): a score REJECT a-c is never silently merged via b") {
    val out =
      right(Clusters.run(idx, ConflictReport.empty, Vector(acceptAb, acceptBc, rejectAcScore)))
    assert(
      !silentRun(out, a, c, rejectAcScore),
      s"a and c share researcher cluster ${out.researchers.clusters(out.researchers.clusterIndex(a))}" +
        s" although ${rejectAcScore.decisionId} is REJECTED, and nothing reports it"
    )
  }

  test("R-P11-1C MAJOR-1 (Clusters.run): an LLM REJECT a-c is never silently merged via b") {
    val out =
      right(Clusters.run(idx, ConflictReport.empty, Vector(acceptAb, acceptBc, rejectAcLlm)))
    assert(
      !silentRun(out, a, c, rejectAcLlm),
      s"a and c share researcher cluster ${out.researchers.clusters(out.researchers.clusterIndex(a))}" +
        s" although the LLM-adjudicated ${rejectAcLlm.decisionId} is REJECTED, and nothing reports it"
    )
  }

  test("R-P11-1C MAJOR-1 (Clusters.cluster): the union-find level gives the same invariant") {
    val universe = Clusters.members(idx, EntityLevel.Researcher)
    val r = Clusters.cluster(
      EntityLevel.Researcher,
      universe,
      Vector(acceptAb, acceptBc, rejectAcScore),
      Map.empty
    )
    assert(
      !silentResult(r, a, c, rejectAcScore),
      s"cluster ${r.clusters(r.clusterIndex(a))}; applied ${r.applied}; refused ${r.refused}"
    )
  }
}

/**
 * Review R-P11-1C MINOR-1, human decision G11-2 (docs/agent-runs/phase-11/decision-register.md): an
 * LLM ACCEPT that carries a weak-evidence or inconsistency reason code is treated as abstain (the
 * existing abstain/UNRESOLVED outcome) and creates no cluster edge. Fail closed.
 *
 * Work order T11-2 item 1 inverted the T11-1 characterization of this suite (which recorded such an
 * ACCEPT as ACCEPTED and applied). The expectations here are written from G11-2 and the response
 * vocabulary alone, never from the module's own weak-code list: the expected outcome is the outcome
 * of a scripted ABSTAIN on the same pair, and the weak codes are every response code that names an
 * inconsistency (`*_INCONSISTENT`, `EVIDENCE_CONTRADICTORY`) or weak evidence
 * (`EVIDENCE_TOO_WEAK`). A supporting-code ACCEPT is the control: it still creates an edge.
 */
class P11LlmWeakAcceptCharacterizationSuite extends FunSuite {
  import P11ErScenario.*

  private val weakCodes = Vector("EVIDENCE_TOO_WEAK", "NAME_INCONSISTENT")

  /** G11-2's codes, derived from the response vocabulary by name (not the module's own list). */
  private val g11WeakCodes: Vector[String] =
    AdjudicationVocabulary.ReasonCodes.filter(c =>
      c.endsWith("_INCONSISTENT") || c == "EVIDENCE_TOO_WEAK" || c == "EVIDENCE_CONTRADICTORY"
    )

  /** Codes that support a match: every `*_CONSISTENT` code and `COAUTHORS_SHARED`. */
  private val supportingCodes: Vector[String] =
    AdjudicationVocabulary.ReasonCodes.filter(c =>
      (c.endsWith("_CONSISTENT") && !c.endsWith("_INCONSISTENT")) || c == "COAUTHORS_SHARED"
    )

  /** The outcome of a scripted ABSTAIN on a-c: the "existing abstain outcome" of G11-2. */
  private lazy val abstainAc: MatchDecision =
    adjudicated(ac, A, C, "ABSTAIN", Vector("EVIDENCE_TOO_WEAK"), 0.5)

  private def assertAbstainLike(d: MatchDecision, label: String): Unit = {
    assertEquals(d.decision, MatchOutcome.Unresolved, s"$label: ${d.reasonCodes}")
    assertEquals(d.decision, abstainAc.decision, s"$label: same outcome as an ABSTAIN")
    assert(d.reasonCodes.contains("LLM_ABSTAIN"), s"$label: ${d.reasonCodes}")
    assert(!d.reasonCodes.contains("LLM_ACCEPT"), s"$label: ${d.reasonCodes}")
    assert(!d.rulesFired.contains("state:verified"), s"$label: ${d.rulesFired}")
  }

  private def assertNoEdge(d: MatchDecision, label: String): Unit = {
    val out = right(Clusters.run(idx, ConflictReport.empty, Vector(d)))
    assert(!out.researchers.applied.contains(d.decisionId), s"$label: ${out.researchers.applied}")
    assertNotEquals(
      out.researchers.clusterIndex(a),
      out.researchers.clusterIndex(c),
      s"$label: a and c must stay apart"
    )
    val universe = Clusters.members(idx, EntityLevel.Researcher)
    val r = Clusters.cluster(EntityLevel.Researcher, universe, Vector(d), Map.empty)
    assert(!r.applied.contains(d.decisionId), s"$label (union-find): ${r.applied}")
    assertNotEquals(r.clusterIndex(a), r.clusterIndex(c), s"$label (union-find)")
  }

  test("precondition: the G11-2 weak codes and the supporting codes are disjoint vocabulary sets") {
    assertEquals(g11WeakCodes.size, 8, g11WeakCodes)
    assertEquals(supportingCodes.size, 7, supportingCodes)
    assert(g11WeakCodes.intersect(supportingCodes).isEmpty)
    weakCodes.foreach(c => assert(g11WeakCodes.contains(c), c))
    assertEquals(abstainAc.decision, MatchOutcome.Unresolved)
  }

  test(
    "G11-2 R-P11-1C MINOR-1: an LLM ACCEPT whose own codes say EVIDENCE_TOO_WEAK " +
      "and NAME_INCONSISTENT (confidence 0.1) is UNRESOLVED, as an abstain"
  ) {
    val d = adjudicated(ac, A, C, "ACCEPT", weakCodes, 0.1)
    assertAbstainLike(d, "review input")
    assertEquals(d.confidence, 0.1)
    weakCodes.foreach(c => assert(d.reasonCodes.contains(c), s"$c is recorded: ${d.reasonCodes}"))
    assertEquals(d.decisionId, prior(ac).decisionId, "the md1: ID is the prior's")
  }

  test("G11-2 R-P11-1C MINOR-1: that weak LLM ACCEPT creates no cluster edge") {
    val d = adjudicated(ac, A, C, "ACCEPT", weakCodes, 0.1)
    val out = right(Clusters.run(idx, ConflictReport.empty, Vector(d)))
    assertEquals(out.researchers.applied, Vector(), "no edge is applied")
    assertNotEquals(out.researchers.clusterIndex(a), out.researchers.clusterIndex(c))
    assertNoEdge(d, "review input")
  }

  test(
    "G11-2: each weak or inconsistency code alone, at confidence 0.99, makes an ACCEPT abstain"
  ) {
    g11WeakCodes.foreach { code =>
      val d = adjudicated(ac, A, C, "ACCEPT", Vector(code), 0.99)
      assertAbstainLike(d, code)
      assertNoEdge(d, code)
    }
  }

  test("G11-2: one weak code among supporting codes still makes the ACCEPT abstain") {
    g11WeakCodes.foreach { code =>
      val codes = Vector("NAME_CONSISTENT", "COAUTHORS_SHARED", code)
      val d = adjudicated(ac, A, C, "ACCEPT", codes, 0.97)
      assertAbstainLike(d, codes.mkString(","))
      assertNoEdge(d, codes.mkString(","))
    }
  }

  test("G11-2: a weak ACCEPT a-c beside an ACCEPTED a-b leaves c in its own cluster") {
    val d = adjudicated(ac, A, C, "ACCEPT", Vector("EVIDENCE_TOO_WEAK"), 0.9)
    val out = right(Clusters.run(idx, ConflictReport.empty, Vector(acceptAb, d)))
    val r = out.researchers
    assertEquals(r.clusterIndex(a), r.clusterIndex(b), "control: the ACCEPTED a-b edge applies")
    assertNotEquals(r.clusterIndex(a), r.clusterIndex(c), r.clusters.toString)
    assert(!r.applied.contains(d.decisionId), r.applied.toString)
  }

  test("control G11-2: a supporting-code LLM ACCEPT is ACCEPTED and creates the edge") {
    val codes = Vector("NAME_CONSISTENT", "COAUTHORS_SHARED")
    val d = adjudicated(ac, A, C, "ACCEPT", codes, 0.95)
    assertEquals(d.decision, MatchOutcome.Accepted, d.reasonCodes)
    assert(d.reasonCodes.contains("LLM_ACCEPT"), d.reasonCodes)
    assert(!d.reasonCodes.contains("LLM_ABSTAIN"), d.reasonCodes)
    // Not verified: the X3 state is candidate, never verified.
    assert(d.rulesFired.contains("state:candidate"), d.rulesFired)
    assert(!d.rulesFired.contains("state:verified"), d.rulesFired)
    val out = right(Clusters.run(idx, ConflictReport.empty, Vector(d)))
    assertEquals(out.researchers.applied, Vector(d.decisionId), "the edge is applied")
    assertEquals(out.researchers.clusterIndex(a), out.researchers.clusterIndex(c))
  }

  test("control G11-2: every supporting code alone keeps an ACCEPT ACCEPTED with an edge") {
    supportingCodes.foreach { code =>
      val d = adjudicated(ac, A, C, "ACCEPT", Vector(code), 0.9)
      assertEquals(d.decision, MatchOutcome.Accepted, s"$code: ${d.reasonCodes}")
      val out = right(Clusters.run(idx, ConflictReport.empty, Vector(d)))
      assertEquals(out.researchers.applied, Vector(d.decisionId), code)
    }
  }

  test("control G11-2: an LLM REJECT is unchanged (REJECTED, no edge)") {
    val d = adjudicated(ac, A, C, "REJECT", Vector("EVIDENCE_TOO_WEAK"), 0.8)
    assertEquals(d.decision, MatchOutcome.Rejected, d.reasonCodes)
    assertNoEdge(d, "REJECT")
  }
}

/**
 * Human decision G11-7 (amends G11-2, docs/agent-runs/phase-11/decision-register.md):
 * COAUTHORS_DISJOINT is not by itself a reason for an LLM ACCEPT to abstain, because disjoint
 * coauthor histories do not show different people. The other fail-closed protections of G11-2 stay.
 *
 * Written from the decision text and the response vocabulary alone, never from the module's own
 * weak-code list: the remaining weak codes are every `*_INCONSISTENT` code, EVIDENCE_TOO_WEAK and
 * EVIDENCE_CONTRADICTORY.
 */
class P11CoauthorsDisjointG117Suite extends FunSuite {
  import P11ErScenario.*

  private val Disjoint = "COAUTHORS_DISJOINT"

  private val remainingWeakCodes: Vector[String] =
    AdjudicationVocabulary.ReasonCodes.filter(c =>
      c.endsWith("_INCONSISTENT") || c == "EVIDENCE_TOO_WEAK" || c == "EVIDENCE_CONTRADICTORY"
    )

  private val supportingCodes: Vector[String] =
    AdjudicationVocabulary.ReasonCodes.filter(c =>
      (c.endsWith("_CONSISTENT") && !c.endsWith("_INCONSISTENT")) || c == "COAUTHORS_SHARED"
    )

  private def edgeApplied(d: MatchDecision, label: String): Unit = {
    val out = right(Clusters.run(idx, ConflictReport.empty, Vector(d)))
    assertEquals(out.researchers.applied, Vector(d.decisionId), s"$label: the edge is applied")
    assertEquals(out.researchers.clusterIndex(a), out.researchers.clusterIndex(c), label)
    val universe = Clusters.members(idx, EntityLevel.Researcher)
    val r = Clusters.cluster(EntityLevel.Researcher, universe, Vector(d), Map.empty)
    assert(r.applied.contains(d.decisionId), s"$label (union-find): ${r.applied}")
    assertEquals(r.clusterIndex(a), r.clusterIndex(c), s"$label (union-find)")
  }

  private def acceptedNotWeak(d: MatchDecision, label: String): Unit = {
    assertEquals(d.decision, MatchOutcome.Accepted, s"$label: ${d.reasonCodes}")
    assert(d.reasonCodes.contains("LLM_ACCEPT"), s"$label: ${d.reasonCodes}")
    assert(!d.reasonCodes.contains("LLM_ABSTAIN"), s"$label: ${d.reasonCodes}")
    assert(!d.reasonCodes.contains("LLM_ACCEPT_WEAK_EVIDENCE"), s"$label: ${d.reasonCodes}")
    assert(d.reasonCodes.contains(Disjoint), s"$label: the model's code is recorded")
    assert(d.rulesFired.contains("state:candidate"), s"$label: ${d.rulesFired}")
    assert(!d.rulesFired.contains("state:verified"), s"$label: ${d.rulesFired}")
    assertEquals(d.decisionId, prior(ac).decisionId, s"$label: the md1: ID is the prior's")
  }

  private def abstainsNoEdge(d: MatchDecision, label: String): Unit = {
    assertEquals(d.decision, MatchOutcome.Unresolved, s"$label: ${d.reasonCodes}")
    assert(d.reasonCodes.contains("LLM_ABSTAIN"), s"$label: ${d.reasonCodes}")
    assert(!d.reasonCodes.contains("LLM_ACCEPT"), s"$label: ${d.reasonCodes}")
    assert(!d.rulesFired.contains("state:verified"), s"$label: ${d.rulesFired}")
    val out = right(Clusters.run(idx, ConflictReport.empty, Vector(d)))
    assert(!out.researchers.applied.contains(d.decisionId), s"$label: ${out.researchers.applied}")
    assertNotEquals(out.researchers.clusterIndex(a), out.researchers.clusterIndex(c), label)
    val universe = Clusters.members(idx, EntityLevel.Researcher)
    val r = Clusters.cluster(EntityLevel.Researcher, universe, Vector(d), Map.empty)
    assert(!r.applied.contains(d.decisionId), s"$label (union-find): ${r.applied}")
    assertNotEquals(r.clusterIndex(a), r.clusterIndex(c), s"$label (union-find)")
  }

  test("precondition G11-7: COAUTHORS_DISJOINT is a response code, neither weak nor supporting") {
    assert(AdjudicationVocabulary.ReasonCodes.contains(Disjoint))
    assert(!remainingWeakCodes.contains(Disjoint))
    assert(!supportingCodes.contains(Disjoint))
    assertEquals(remainingWeakCodes.size, 8, remainingWeakCodes)
    assertEquals(
      (remainingWeakCodes ++ supportingCodes :+ Disjoint).sorted,
      AdjudicationVocabulary.ReasonCodes.sorted,
      "weak, supporting and COAUTHORS_DISJOINT partition the vocabulary"
    )
  }

  test("G11-7: an ACCEPT whose only code is COAUTHORS_DISJOINT stays ACCEPTED with an edge") {
    Vector(0.55, 0.9, 0.99).foreach { conf =>
      val d = adjudicated(ac, A, C, "ACCEPT", Vector(Disjoint), conf)
      acceptedNotWeak(d, s"[$Disjoint] @ $conf")
      assertEquals(d.confidence, conf)
      edgeApplied(d, s"[$Disjoint] @ $conf")
    }
  }

  test("G11-7: COAUTHORS_DISJOINT beside each supporting code stays ACCEPTED with an edge") {
    supportingCodes.foreach { code =>
      Vector(Vector(code, Disjoint), Vector(Disjoint, code)).foreach { codes =>
        val d = adjudicated(ac, A, C, "ACCEPT", codes, 0.9)
        acceptedNotWeak(d, codes.mkString(","))
        edgeApplied(d, codes.mkString(","))
      }
    }
  }

  test("G11-7: COAUTHORS_DISJOINT plus any one remaining weak code still abstains, no edge") {
    remainingWeakCodes.foreach { code =>
      Vector(Vector(Disjoint, code), Vector(code, Disjoint)).foreach { codes =>
        val d = adjudicated(ac, A, C, "ACCEPT", codes, 0.99)
        abstainsNoEdge(d, codes.mkString(","))
        codes.foreach(x => assert(d.reasonCodes.contains(x), s"$x is recorded: ${d.reasonCodes}"))
      }
    }
  }

  test("G11-7: supporting codes, COAUTHORS_DISJOINT and one weak code still abstain, no edge") {
    remainingWeakCodes.foreach { code =>
      val codes = Vector("NAME_CONSISTENT", "COAUTHORS_SHARED", Disjoint, code)
      abstainsNoEdge(adjudicated(ac, A, C, "ACCEPT", codes, 0.97), codes.mkString(","))
    }
  }

  test("G11-7: beside an ACCEPTED a-b, a disjoint-only ACCEPT a-c joins c; a weak one does not") {
    val ok = adjudicated(ac, A, C, "ACCEPT", Vector(Disjoint), 0.9)
    val r1 = right(Clusters.run(idx, ConflictReport.empty, Vector(acceptAb, ok))).researchers
    assertEquals(r1.clusterIndex(a), r1.clusterIndex(b))
    assertEquals(r1.clusterIndex(a), r1.clusterIndex(c), r1.clusters.toString)
    assert(r1.applied.contains(ok.decisionId), r1.applied.toString)

    val weak = adjudicated(ac, A, C, "ACCEPT", Vector(Disjoint, "EVIDENCE_TOO_WEAK"), 0.9)
    val r2 = right(Clusters.run(idx, ConflictReport.empty, Vector(acceptAb, weak))).researchers
    assertEquals(r2.clusterIndex(a), r2.clusterIndex(b), "control: a-b applies")
    assertNotEquals(r2.clusterIndex(a), r2.clusterIndex(c), r2.clusters.toString)
    assert(!r2.applied.contains(weak.decisionId), r2.applied.toString)
  }

  test("G11-7: REJECT and ABSTAIN carrying only COAUTHORS_DISJOINT are unchanged, no edge") {
    val rej = adjudicated(ac, A, C, "REJECT", Vector(Disjoint), 0.9)
    assertEquals(rej.decision, MatchOutcome.Rejected, rej.reasonCodes)
    assert(!rej.reasonCodes.contains("LLM_ACCEPT"), rej.reasonCodes)
    val abs = adjudicated(ac, A, C, "ABSTAIN", Vector(Disjoint), 0.5)
    abstainsNoEdge(abs, "ABSTAIN")
    Vector(rej, abs).foreach { d =>
      val out = right(Clusters.run(idx, ConflictReport.empty, Vector(d)))
      assert(!out.researchers.applied.contains(d.decisionId), out.researchers.applied.toString)
      assertNotEquals(out.researchers.clusterIndex(a), out.researchers.clusterIndex(c))
    }
  }
}
