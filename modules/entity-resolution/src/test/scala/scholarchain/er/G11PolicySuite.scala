package scholarchain.er

import java.nio.file.{Files, Path}

import scala.util.{Random, Using}

import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.adjudication.*
import scholarchain.er.cluster.{ClusterPolicy, Clusters}
import scholarchain.er.decision.{DecisionContext, ExactDecisions, Pipeline}
import scholarchain.er.exact.{ConflictReport, EntityLevel}
import scholarchain.er.scoring.ScoringPolicy

/**
 * Human match-policy decisions G11-1 and G11-2 (review R-P11-1C MAJOR-1, MINOR-1).
 *
 * G11-1 (cannot-link, fail closed): a REJECTED pairwise decision (probabilistic or LLM) between two
 * clusters blocks their union-find merge (`er-cluster-v2`); the shared-ID merge path is tested in
 * [[SharedIdMergeSuite]].
 *
 * G11-2 (weak ACCEPT is abstain): an LLM ACCEPT carrying a code of
 * `AdjudicationVocabulary.WeakEvidenceCodes` maps to UNRESOLVED (`er-adjudication-map-v2`) and is
 * no edge. G11-7 amends G11-2: `COAUTHORS_DISJOINT` is not a weak-evidence code. Synthetic data
 * only; no model is called.
 */
class G11PolicySuite extends munit.FunSuite {

  private val Ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
  private val Model = "g11-scripted-model"
  private val T = Fixtures.right(PromptTemplate.load())

  private def decision(
      c: MatchCandidate,
      outcome: MatchOutcome,
      codes: Vector[String],
      confidence: Double
  ): MatchDecision =
    Fixtures.right(
      ExactDecisions.buildRecord(
        c,
        ExactDecisions.DecisionSpec(
          outcome,
          Map.empty,
          Vector(Pipeline.PathProbabilistic),
          codes,
          confidence,
          ScoringPolicy.V1.version,
          Vector.empty
        ),
        Ctx
      )
    )

  // The three-mention scenario of R-P11-1C MAJOR-1: a, b, c of "Wei Wang" on three works.
  private val pa = paper("conf/g11/WangA20", Vector(Au("Wei Wang"), Au("Ana Alpha")), "Graphs")
  private val pb = paper("conf/g11/WangB21", Vector(Au("Wei Wang"), Au("Ana Alpha")), "Streams")
  private val pc = paper("conf/g11/WangC22", Vector(Au("Wei Wang"), Au("Cid Gamma")), "Proteins")
  private val a = pa.mention(1)
  private val b = pb.mention(1)
  private val c = pc.mention(1)
  private val ab = mm(a, b)
  private val bc = mm(b, c)
  private val ac = mm(a, c)
  private val idx = index(Seq(pa, pb, pc), Seq(ab, bc, ac))

  private val acceptAb = decision(ab, MatchOutcome.Accepted, Vector("SCORE_ACCEPT"), 0.97)
  private val acceptBc = decision(bc, MatchOutcome.Accepted, Vector("SCORE_ACCEPT"), 0.96)
  private val rejectAc = decision(ac, MatchOutcome.Rejected, Vector("SCORE_REJECT"), 0.1)

  private def prior(cand: MatchCandidate): MatchDecision =
    decision(cand, MatchOutcome.Unresolved, Vector("LLM_ELIGIBLE"), 0.7)

  private val Side = SideEvidence(name = Some("Wei Wang"), title = Some("Graphs"))

  private def request(cand: MatchCandidate): AdjudicationRequest =
    Fixtures.right(Adjudication.buildRequest(cand, prior(cand), Side, Side, T))

  private def raw(cand: MatchCandidate, word: String, codes: Vector[String], conf: Double) =
    ujson
      .Obj(
        "candidateIds" -> ujson.Arr(cand.leftId, cand.rightId),
        "citedFields" -> ujson.Arr("left.name"),
        "confidence" -> conf,
        "decision" -> word,
        "reasonCodes" -> ujson.Arr.from(codes.map(ujson.Str(_)))
      )
      .render()

  /** The adjudicated decision of `cand` for a scripted answer. */
  private def adjudicated(
      cand: MatchCandidate,
      word: String,
      codes: Vector[String],
      conf: Double = 0.8
  ): MatchDecision = {
    val p = prior(cand)
    assert(Adjudication.isSendable(p), Adjudication.ineligibility(p).toString)
    val r = request(cand)
    val resp = Fixtures.right(
      AdjudicationResponse.validate(raw(cand, word, codes, conf), r).left.map(_.mkString("; "))
    )
    Fixtures.right(Adjudication.toDecision(cand, p, r, resp, Model, Ctx))
  }

  private def run(ds: Vector[MatchDecision]) =
    Fixtures.right(Clusters.run(idx, ConflictReport.empty, ds))

  private def same(r: scholarchain.er.cluster.ClusterResult, x: String, y: String) =
    r.clusterIndex(x) == r.clusterIndex(y)

  // --- G11-1: union-find cannot-link -----------------------------------------------------------

  test("G11-1: the cluster policy is er-cluster-v2 and names the cannot-link code") {
    assertEquals(ClusterPolicy.Version, "er-cluster-v2")
    assertEquals(ClusterPolicy.ConflictRule, "er-cluster-v2:cluster-conflict")
    assertEquals(ClusterPolicy.RejectedDecisionCode, "CLUSTER_CONFLICT_REJECTED_DECISION")
  }

  test("G11-1 (score REJECT): a-b, b-c ACCEPTED and a-c REJECTED never put a and c together") {
    val out = run(Vector(acceptAb, acceptBc, rejectAc))
    val r = out.researchers
    assert(!same(r, a, c), r.clusters.toString)
    assert(same(r, a, b), "the first edge a-b (0.97) is applied")
    assertEquals(r.applied, Vector(acceptAb.decisionId))
    assertEquals(r.refused.map(_.decisionId), Vector(acceptBc.decisionId))
    val refusal = r.refused.head
    assertEquals(
      refusal.reasonCodes,
      Vector(ClusterPolicy.ConflictCode, ClusterPolicy.RejectedDecisionCode)
    )
    // Causes: the REJECTED decision ID and its sides, without the refused edge's own sides (b, c).
    assertEquals(refusal.causes, Vector(a, rejectAc.decisionId).sorted)
  }

  test("G11-1: the refused edge is rewritten to CONFLICT; the REJECTED decision is unchanged") {
    val out = run(Vector(acceptAb, acceptBc, rejectAc))
    val byId = out.decisions.map(d => d.decisionId -> d).toMap
    assertEquals(byId(rejectAc.decisionId), rejectAc, "the REJECTED decision is not rewritten")
    assertEquals(byId(acceptAb.decisionId), acceptAb)
    val bcOut = byId(acceptBc.decisionId)
    assertEquals(bcOut.decision, MatchOutcome.Conflict)
    assert(bcOut.rulesFired.contains("er-cluster-v2:cluster-conflict"), bcOut.rulesFired)
    assertEquals(bcOut.rulesFired.last, "state:candidate")
    assertEquals(
      bcOut.reasonCodes.take(2),
      Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_REJECTED_DECISION")
    )
    assert(bcOut.reasonCodes.contains(ClusterPolicy.originalScoreCode(0.96)), bcOut.reasonCodes)
    assert(bcOut.provenance.sourceRecordIds.contains(rejectAc.decisionId), "provenance cites it")
    assertEquals(bcOut.decisionId, acceptBc.decisionId, "md1: unchanged")
    assert(Validation.validate(bcOut).isRight, bcOut.toString)
  }

  test("G11-1 (LLM REJECT): an LLM-adjudicated REJECTED a-c blocks the merge the same way") {
    val llmReject = adjudicated(ac, "REJECT", Vector("TITLE_INCONSISTENT", "COAUTHORS_DISJOINT"))
    assertEquals(llmReject.decision, MatchOutcome.Rejected)
    assert(llmReject.rulesFired.contains(AdjudicationVersions.PathRule))
    val r = run(Vector(acceptAb, acceptBc, llmReject)).researchers
    assert(!same(r, a, c), r.clusters.toString)
    assertEquals(r.refused.map(_.decisionId), Vector(acceptBc.decisionId))
    assert(r.refused.head.reasonCodes.contains(ClusterPolicy.RejectedDecisionCode))
    assert(r.refused.head.causes.contains(llmReject.decisionId), r.refused.toString)
  }

  test("G11-1 (Clusters.cluster): the union-find level refuses the edge and reports it") {
    val universe = Clusters.members(idx, EntityLevel.Researcher)
    val r = Clusters.cluster(
      EntityLevel.Researcher,
      universe,
      Vector(acceptAb, acceptBc, rejectAc),
      Map.empty
    )
    assert(!same(r, a, c))
    assertEquals(r.refused.size, 1)
    assert(r.refused.head.causes.contains(rejectAc.decisionId))
  }

  test("G11-1: membership does not depend on input order (shuffles)") {
    val base = run(Vector(acceptAb, acceptBc, rejectAc))
    val rnd = new Random(11)
    (1 to 10).foreach { _ =>
      val out = run(rnd.shuffle(Vector(acceptAb, acceptBc, rejectAc, rejectAc)))
      assertEquals(out.researchers.clusters, base.researchers.clusters)
      assertEquals(out.researchers.refused, base.researchers.refused)
      assertEquals(out.decisions, base.decisions)
    }
  }

  test("G11-1: a REJECTED decision on the very pair of an ACCEPTED edge refuses that edge") {
    // A second decision on a-b under another pairwise policy version, so another md1: ID.
    val other = Fixtures.right(
      ExactDecisions.buildRecord(
        ab,
        ExactDecisions.DecisionSpec(
          MatchOutcome.Rejected,
          Map.empty,
          Vector(Pipeline.PathProbabilistic),
          Vector("SCORE_REJECT"),
          0.1,
          "er-test-g11",
          Vector.empty
        ),
        Ctx
      )
    )
    assertNotEquals(other.decisionId, acceptAb.decisionId)
    val r = run(Vector(acceptAb, other)).researchers
    assert(!same(r, a, b))
    assertEquals(r.refused.map(_.decisionId), Vector(acceptAb.decisionId))
    assertEquals(r.refused.head.causes, Vector(other.decisionId))
  }

  test("G11-1 control: without the REJECTED decision a, b and c form one cluster") {
    val r = run(Vector(acceptAb, acceptBc)).researchers
    assert(same(r, a, b) && same(r, b, c))
    assertEquals(r.applied, Vector(acceptAb.decisionId, acceptBc.decisionId))
    assertEquals(r.refused, Vector.empty)
  }

  test("G11-1 control: UNRESOLVED and CONFLICT a-c are not cannot-links in union-find") {
    Vector(MatchOutcome.Unresolved, MatchOutcome.Conflict).foreach { o =>
      val d = decision(ac, o, Vector("T"), 0.5)
      val r = run(Vector(acceptAb, acceptBc, d)).researchers
      assert(same(r, a, c), s"$o: ${r.clusters}")
      assertEquals(r.refused, Vector.empty, o.toString)
    }
  }

  test("G11-1 control: a REJECTED decision with a side outside the universe blocks nothing") {
    val outside = decision(
      mm(a, Fixtures.mention("conf/g11/Absent", 1)),
      MatchOutcome.Rejected,
      Vector("SCORE_REJECT"),
      0.1
    )
    val r = run(Vector(acceptAb, acceptBc, outside)).researchers
    assert(same(r, a, c))
    assertEquals(r.refused, Vector.empty)
  }

  test("G11-1 work level: x-y, y-z ACCEPTED and x-z REJECTED never put x and z together") {
    val x = paper("conf/g11/WX", Vector(Au("Au X")), "Work X")
    val y = paper("conf/g11/WY", Vector(Au("Au Y")), "Work Y")
    val z = paper("conf/g11/WZ", Vector(Au("Au Z")), "Work Z")
    val (xy, yz, xz) = (ww(x.sw, y.sw), ww(y.sw, z.sw), ww(x.sw, z.sw))
    val ix = index(Seq(x, y, z), Seq(xy, yz, xz))
    val dxy = decision(xy, MatchOutcome.Accepted, Vector("SCORE_ACCEPT"), 0.99)
    val dyz = decision(yz, MatchOutcome.Accepted, Vector("SCORE_ACCEPT"), 0.98)
    val dxz = decision(xz, MatchOutcome.Rejected, Vector("SCORE_REJECT"), 0.05)
    val out = Fixtures.right(Clusters.run(ix, ConflictReport.empty, Vector(dxy, dyz, dxz)))
    val w = out.works
    assert(!same(w, x.sw, z.sw), w.clusters.toString)
    assertEquals(w.refused.map(_.decisionId), Vector(dyz.decisionId))
    assertEquals(
      w.refused.head.reasonCodes,
      Vector(ClusterPolicy.ConflictCode, ClusterPolicy.RejectedDecisionCode)
    )
    assert(w.refused.head.causes.contains(dxz.decisionId))
    assertEquals(
      out.decisions.find(_.decisionId == dyz.decisionId).map(_.decision),
      Some(MatchOutcome.Conflict)
    )
    // Control: without the REJECTED decision, the three works are one cluster.
    val ok = Fixtures.right(Clusters.run(ix, ConflictReport.empty, Vector(dxy, dyz))).works
    assert(same(ok, x.sw, z.sw))
  }

  // --- G11-2: weak ACCEPT is abstain ------------------------------------------------------------

  private val Supporting: Vector[String] = Vector(
    "NAME_CONSISTENT",
    "COAUTHORS_SHARED",
    "AFFILIATION_CONSISTENT",
    "TITLE_CONSISTENT",
    "VENUE_CONSISTENT",
    "YEARS_CONSISTENT",
    "IDENTIFIER_CONSISTENT"
  )

  /** G11-7: neither supporting nor weak; an ACCEPT carrying only these stays ACCEPTED. */
  private val Neutral: Vector[String] = Vector("COAUTHORS_DISJOINT")

  test("G11-2/G11-7: the weak-evidence codes are exactly the eight contradicting or insufficient") {
    assertEquals(AdjudicationVocabulary.WeakEvidenceCodes.size, 8)
    assert(!AdjudicationVocabulary.WeakEvidenceCodes.contains("COAUTHORS_DISJOINT"), "G11-7")
    assertEquals(
      AdjudicationVocabulary.WeakEvidenceCodes.toSet,
      Set(
        "NAME_INCONSISTENT",
        "AFFILIATION_INCONSISTENT",
        "TITLE_INCONSISTENT",
        "VENUE_INCONSISTENT",
        "YEARS_INCONSISTENT",
        "IDENTIFIER_INCONSISTENT",
        "EVIDENCE_TOO_WEAK",
        "EVIDENCE_CONTRADICTORY"
      )
    )
    // Every vocabulary code is classified exactly once: weak, supporting or neutral (G11-7).
    assertEquals(
      (AdjudicationVocabulary.WeakEvidenceCodes ++ Supporting ++ Neutral).sorted,
      AdjudicationVocabulary.ReasonCodes.sorted
    )
    assertEquals(AdjudicationVersions.MappingVersion, "er-adjudication-map-v2")
    assert(!AdjudicationVocabulary.ReasonCodes.contains(AdjudicationVocabulary.LlmWeakAccept))
  }

  AdjudicationVocabulary.WeakEvidenceCodes.foreach { code =>
    test(s"G11-2: an ACCEPT carrying $code maps to UNRESOLVED (abstain) and is no edge") {
      val d = adjudicated(ac, "ACCEPT", Vector("NAME_CONSISTENT", code), 0.9)
      assertEquals(d.decision, MatchOutcome.Unresolved)
      assertEquals(d.reasonCodes.take(2), Vector("LLM_ABSTAIN", "LLM_ACCEPT_WEAK_EVIDENCE"))
      assert(!d.reasonCodes.contains("LLM_ACCEPT"), d.reasonCodes)
      assert(d.reasonCodes.contains(code) && d.reasonCodes.contains("NAME_CONSISTENT"))
      assert(!d.reasonCodes.contains("LLM_ELIGIBLE"))
      assertEquals(
        d.rulesFired,
        Vector("path:llm-adjudicated", "er-adjudication-map-v2", "state:candidate")
      )
      assertEquals(d.confidence, 0.9)
      assertEquals(d.decisionId, prior(ac).decisionId, "replaces the prior")
      assert(Validation.validate(d).isRight, d.toString)
      assert(!Adjudication.isSendable(d), "an adjudicated decision is never resent")
      val r = run(Vector(d)).researchers
      assertEquals(r.applied, Vector.empty)
      assert(!same(r, a, c))
    }
  }

  test("G11-7: an ACCEPT with only COAUTHORS_DISJOINT stays ACCEPTED and is an edge") {
    Vector(Vector("COAUTHORS_DISJOINT"), Vector("NAME_CONSISTENT", "COAUTHORS_DISJOINT"))
      .foreach { codes =>
        val d = adjudicated(ac, "ACCEPT", codes, 0.9)
        assertEquals(d.decision, MatchOutcome.Accepted, codes.toString)
        assertEquals(d.reasonCodes.head, "LLM_ACCEPT", codes.toString)
        assert(!d.reasonCodes.contains("LLM_ABSTAIN"), d.reasonCodes)
        assert(!d.reasonCodes.contains("LLM_ACCEPT_WEAK_EVIDENCE"), d.reasonCodes)
        assert(d.reasonCodes.contains("COAUTHORS_DISJOINT"), "the response code stays recorded")
        assertEquals(
          d.rulesFired,
          Vector("path:llm-adjudicated", "er-adjudication-map-v2", "state:candidate")
        )
        assert(Validation.validate(d).isRight, d.toString)
        val r = run(Vector(d)).researchers
        assertEquals(r.applied, Vector(d.decisionId))
        assert(same(r, a, c))
      }
    assertEquals(
      AdjudicationVocabulary.mapping("ACCEPT", Vector("COAUTHORS_DISJOINT")),
      Some((MatchOutcome.Accepted, Vector("LLM_ACCEPT")))
    )
  }

  AdjudicationVocabulary.WeakEvidenceCodes.foreach { code =>
    test(s"G11-7: an ACCEPT with COAUTHORS_DISJOINT plus $code still abstains") {
      val d = adjudicated(ac, "ACCEPT", Vector("COAUTHORS_DISJOINT", code), 0.9)
      assertEquals(d.decision, MatchOutcome.Unresolved)
      assertEquals(d.reasonCodes.take(2), Vector("LLM_ABSTAIN", "LLM_ACCEPT_WEAK_EVIDENCE"))
      assert(!d.reasonCodes.contains("LLM_ACCEPT"), d.reasonCodes)
      assertEquals(run(Vector(d)).researchers.applied, Vector.empty)
    }
  }

  test("G11-7: REJECT and ABSTAIN with COAUTHORS_DISJOINT are unchanged") {
    val rj = adjudicated(ac, "REJECT", Vector("COAUTHORS_DISJOINT"))
    assertEquals(rj.decision, MatchOutcome.Rejected)
    assertEquals(rj.reasonCodes.head, "LLM_REJECT")
    val ab0 = adjudicated(ac, "ABSTAIN", Vector("COAUTHORS_DISJOINT"))
    assertEquals(ab0.decision, MatchOutcome.Unresolved)
    assertEquals(ab0.reasonCodes.head, "LLM_ABSTAIN")
    assert(!ab0.reasonCodes.contains("LLM_ACCEPT_WEAK_EVIDENCE"))
  }

  test("G11-2: the review's input (EVIDENCE_TOO_WEAK, NAME_INCONSISTENT, 0.1) is UNRESOLVED") {
    val d = adjudicated(ac, "ACCEPT", Vector("EVIDENCE_TOO_WEAK", "NAME_INCONSISTENT"), 0.1)
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assertEquals(run(Vector(d)).researchers.applied, Vector.empty)
  }

  test("G11-2 control: an ACCEPT with only supporting codes stays ACCEPTED and is an edge") {
    Supporting.foreach { code =>
      val d = adjudicated(ac, "ACCEPT", Vector(code), 0.8)
      assertEquals(d.decision, MatchOutcome.Accepted, code)
      assertEquals(d.reasonCodes.head, "LLM_ACCEPT", code)
      assert(!d.reasonCodes.contains("LLM_ACCEPT_WEAK_EVIDENCE"), code)
    }
    val all = adjudicated(ac, "ACCEPT", Supporting, 0.8)
    assertEquals(all.decision, MatchOutcome.Accepted)
    val r = run(Vector(all)).researchers
    assertEquals(r.applied, Vector(all.decisionId))
    assert(same(r, a, c))
  }

  test("G11-2 control: REJECT and ABSTAIN are unchanged by weak-evidence codes") {
    val rj = adjudicated(ac, "REJECT", Vector("EVIDENCE_TOO_WEAK"))
    assertEquals(rj.decision, MatchOutcome.Rejected)
    assertEquals(rj.reasonCodes.head, "LLM_REJECT")
    val ab0 = adjudicated(ac, "ABSTAIN", Vector("EVIDENCE_TOO_WEAK"))
    assertEquals(ab0.decision, MatchOutcome.Unresolved)
    assertEquals(ab0.reasonCodes.head, "LLM_ABSTAIN")
    assert(!ab0.reasonCodes.contains("LLM_ACCEPT_WEAK_EVIDENCE"))
  }

  test("G11-2: the mapping table") {
    import AdjudicationVocabulary.mapping
    assertEquals(
      mapping("ACCEPT", Vector("NAME_CONSISTENT")),
      Some((MatchOutcome.Accepted, Vector("LLM_ACCEPT")))
    )
    assertEquals(
      mapping("ACCEPT", Vector("NAME_CONSISTENT", "EVIDENCE_CONTRADICTORY")),
      Some((MatchOutcome.Unresolved, Vector("LLM_ABSTAIN", "LLM_ACCEPT_WEAK_EVIDENCE")))
    )
    assertEquals(
      mapping("REJECT", Vector("NAME_CONSISTENT")),
      Some((MatchOutcome.Rejected, Vector("LLM_REJECT")))
    )
    assertEquals(
      mapping("ABSTAIN", Vector("NAME_CONSISTENT")),
      Some((MatchOutcome.Unresolved, Vector("LLM_ABSTAIN")))
    )
    assertEquals(mapping("MAYBE", Vector.empty), None)
  }

  // A billable adjudicator of kind Live (no network): its answers may be persisted.
  private final class LiveDouble(f: AdjudicationRequest => String) extends Adjudicator {
    val modelId: String = Model
    val billable: Boolean = true
    val kind: AdjudicatorKind = AdjudicatorKind.Live
    def call(r: AdjudicationRequest, p: String): Either[AdjudicatorFailure, String] = Right(f(r))
  }

  private def withTmp(f: Path => Unit): Unit = {
    val d = Files.createTempDirectory("er-g11-")
    try f(d)
    finally
      Using.resource(Files.walk(d))(
        _.sorted(java.util.Comparator.reverseOrder()).forEach(p => Files.deleteIfExists(p))
      )
  }

  test("G11-2: a weak ACCEPT through the runner counts as abstained and passes persist-verify") {
    val item = AdjudicationItem(ac, prior(ac), Side, Side)
    val live = LiveDouble { r =>
      s"""{"candidateIds":["${r.candidateIds._1}","${r.candidateIds._2}"],""" +
        """"citedFields":["left.name"],"confidence":0.6,"decision":"ACCEPT",""" +
        """"reasonCodes":["NAME_CONSISTENT","EVIDENCE_TOO_WEAK"]}"""
    }
    val budget = AdjudicationBudget(100, 10000000L, 10000000L, 1)
    val (rs, summary) =
      Fixtures.right(AdjudicationRunner.run(Vector(item), live, budget, None, T, Ctx))
    assertEquals(summary.accepted, 0)
    assertEquals(summary.abstained, 1)
    val adj = rs.head match {
      case ItemResult.Adjudicated(x) => x
      case other => fail(s"expected Adjudicated, got $other")
    }
    assertEquals(adj.decision.decision, MatchOutcome.Unresolved)
    assertEquals(adj.provenance.responseDecision, "ACCEPT", "the model's answer stays recorded")
    assertEquals(adj.provenance.mappingVersion, "er-adjudication-map-v2")
    withTmp { d =>
      val permit = Fixtures.right(ProvenanceStore(d).persistThenVerify(adj))
      assertEquals(permit.decision, adj.decision)
    }
  }
}
