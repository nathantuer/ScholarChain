package scholarchain.er

import scala.util.Random

import scholarchain.core.ids.{IdentityAnchor, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.cluster.{
  CanonicalResearchers,
  ClusterPolicy,
  Clusters,
  SharedId,
  SharedIdMerge
}
import scholarchain.er.decision.{DecisionContext, ExactDecisions, Pipeline}
import scholarchain.er.exact.ConflictGroups
import scholarchain.er.input.CuratedIndex
import scholarchain.er.scoring.ScoringPolicy

/** ER-C1: canonical researchers (ER.md section 12.4). Synthetic fixtures only. */
class CanonicalResearcherSuite extends munit.FunSuite {

  private val Ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)

  private def solo(key: String, au: Au): Paper = paper(key, Vector(au), title = s"Solo $key")

  private def accepted(c: MatchCandidate, path: String, codes: Vector[String]): MatchDecision =
    Fixtures.right(
      ExactDecisions.buildRecord(
        c,
        ExactDecisions.DecisionSpec(
          MatchOutcome.Accepted,
          Map.empty,
          Vector(path),
          codes,
          0.99,
          ScoringPolicy.V1.version,
          Vector.empty
        ),
        Ctx
      )
    )

  private def pipeline(idx: CuratedIndex): Vector[CanonicalResearcher] = {
    val k1 = ConflictGroups.detect(idx.occurrences)
    val ds = Fixtures.right(Pipeline.decideAll(idx, k1, ScoringPolicy.V1, Ctx))
    canon(idx, ds)
  }

  private def canon(idx: CuratedIndex, ds: Vector[MatchDecision]): Vector[CanonicalResearcher] = {
    val k1 = ConflictGroups.detect(idx.occurrences)
    val run = Fixtures.right(Clusters.run(idx, k1, ds))
    Fixtures.right(CanonicalResearchers.build(idx, run, Ctx))
  }

  private def holding(rs: Vector[CanonicalResearcher], m: String): CanonicalResearcher =
    rs.find(_.mentionIds.contains(m)).get

  // Two papers whose first authors share ORCID A: an exact, verified ACCEPTED.
  private val orcidA1 = solo("conf/r/O1", Au("Ida Jung", orcid = Some(Fixtures.OrcidA)))
  private val orcidA2 = solo("conf/r/O2", Au("I. Jung", orcid = Some(Fixtures.OrcidA)))
  private val orcidIdx =
    index(Seq(orcidA1, orcidA2), Seq(mm(orcidA1.mention(1), orcidA2.mention(1))))

  test("r1:orcid: when a verified exact ACCEPTED supports the cluster's single ORCID") {
    val rs = pipeline(orcidIdx)
    assertEquals(rs.size, 1)
    val r = rs.head
    assertEquals(r.researcherId, s"r1:orcid:${Fixtures.OrcidA}")
    assertEquals(r.orcid, Some(Fixtures.OrcidA))
    assertEquals(r.identityAnchor, ExternalId("orcid", Fixtures.OrcidA))
    assertEquals(r.mentionIds.size, 2)
    assert(Validation.validate(r).isRight, Validation.validate(r).toString)
  }

  test("sr1: for a singleton that carries an ORCID but has no verified decision") {
    val rs = canon(orcidIdx, Vector.empty)
    assertEquals(rs.size, 2)
    rs.foreach { r =>
      assert(r.researcherId.startsWith("sr1:"), r.researcherId)
      assertEquals(r.orcid, None)
      assert(r.externalIds.contains(ExternalId("orcid", Fixtures.OrcidA)), "asserted ORCID kept")
      assertEquals(r.identityAnchor.namespace, "mention")
    }
  }

  test("sr1: when the ORCID is supported only by a candidate (probabilistic) ACCEPTED") {
    val c = mm(orcidA1.mention(1), orcidA2.mention(1))
    val codes = Vector(CanonicalResearchers.orcidSameCode(Fixtures.OrcidA))
    val rs = canon(orcidIdx, Vector(accepted(c, Pipeline.PathProbabilistic, codes)))
    assertEquals(rs.size, 1)
    assert(rs.head.researcherId.startsWith("sr1:"))
    assertEquals(rs.head.orcid, None)
    // The same edge on the verified exact path gives r1:.
    val verified = canon(orcidIdx, Vector(accepted(c, "path:exact-id", codes)))
    assertEquals(verified.head.researcherId, s"r1:orcid:${Fixtures.OrcidA}")
  }

  test("verifiesOrcid needs ACCEPTED, the exact path, state:verified and the ORCID code") {
    val c = mm(orcidA1.mention(1), orcidA2.mention(1))
    val code = Vector(CanonicalResearchers.orcidSameCode(Fixtures.OrcidA))
    val ok = accepted(c, "path:exact-id", code)
    assert(CanonicalResearchers.verifiesOrcid(ok, Fixtures.OrcidA))
    assert(!CanonicalResearchers.verifiesOrcid(ok, Fixtures.OrcidB))
    assert(
      !CanonicalResearchers.verifiesOrcid(
        ok.copy(decision = MatchOutcome.Conflict),
        Fixtures.OrcidA
      )
    )
    assert(
      !CanonicalResearchers.verifiesOrcid(
        accepted(c, "path:exact-id", Vector("X")),
        Fixtures.OrcidA
      )
    )
    assert(
      !CanonicalResearchers.verifiesOrcid(
        accepted(c, "path:deterministic-bibliographic", code),
        Fixtures.OrcidA
      )
    )
  }

  test("sr1: anchor prefers an OpenAlex author ID over mention IDs and recomputes") {
    val a = solo("conf/r/X1", Au("Jo Kim", openAlexA = Some("A100")))
    val b = solo("conf/r/X2", Au("Jo Kim"))
    val c = mm(a.mention(1), b.mention(1))
    val idx = index(Seq(a, b), Seq(c))
    val rs = canon(idx, Vector(accepted(c, Pipeline.PathProbabilistic, Vector("T"))))
    assertEquals(rs.size, 1)
    val expected =
      Fixtures.right(StableIds.scholarChainResearcher(IdentityAnchor.OpenAlexAuthor("A100")))
    assertEquals(rs.head.researcherId, expected)
    assertEquals(rs.head.identityAnchor, ExternalId("openalex", "A100"))
  }

  test("sr1: without external IDs the anchor is the smallest member am1:") {
    val a = solo("conf/r/Y1", Au("Lu Ma"))
    val b = solo("conf/r/Y2", Au("Lu Ma"))
    val c = mm(a.mention(1), b.mention(1))
    val idx = index(Seq(a, b), Seq(c))
    val rs = canon(idx, Vector(accepted(c, Pipeline.PathProbabilistic, Vector("T"))))
    val smallest = Vector(a.mention(1), b.mention(1)).min
    assertEquals(rs.head.identityAnchor, ExternalId("mention", smallest))
    assertEquals(
      rs.head.researcherId,
      Fixtures.right(StableIds.scholarChainResearcher(IdentityAnchor.Mention(smallest)))
    )
  }

  test("every mention belongs to exactly one researcher; unmatched mentions are singletons") {
    val p =
      paper("conf/r/Team", Vector(Au("Mo Ng"), Au("Ny Oh"), Au("Pa Qi")), title = "Team Paper")
    val idx = index(Seq(p, orcidA1, orcidA2), Seq(mm(orcidA1.mention(1), orcidA2.mention(1))))
    val rs = pipeline(idx)
    val all = rs.flatMap(_.mentionIds)
    assertEquals(all.size, all.distinct.size)
    assertEquals(all.toSet, idx.bibliography.mentions.keySet)
    assertEquals(rs.size, 4, "three singletons and one merged pair")
    rs.foreach(r => assert(Validation.validate(r).isRight, r.researcherId))
    assertEquals(rs.map(_.researcherId), rs.map(_.researcherId).sorted)
  }

  test("display name, name variants, external IDs and institutions are deterministic") {
    val inst1 = Fixtures.right(StableIds.institutionFallback(SourceType.Dblp, "conf/r/I1"))
    val inst2 = Fixtures.right(StableIds.institutionFallback(SourceType.Dblp, "conf/r/I2"))
    val a = solo("conf/r/N1", Au("Rae Sun", openAlexA = Some("A300"), institutions = Vector(inst2)))
    val b = solo("conf/r/N2", Au("R. Sun", institutions = Vector(inst1)))
    val c = solo("conf/r/N3", Au("R. Sun", orcid = Some(Fixtures.OrcidB)))
    val ab = mm(a.mention(1), b.mention(1))
    val bc = mm(b.mention(1), c.mention(1))
    val idx = index(Seq(a, b, c), Seq(ab, bc))
    val ds = Vector(
      accepted(ab, Pipeline.PathProbabilistic, Vector("T")),
      accepted(bc, Pipeline.PathProbabilistic, Vector("T"))
    )
    val r = canon(idx, ds).head
    assertEquals(r.displayName, "R. Sun", "the most frequent raw name")
    assertEquals(r.nameVariants, Vector("R. Sun", "Rae Sun"))
    assertEquals(
      r.externalIds,
      Vector(ExternalId("openalex", "A300"), ExternalId("orcid", Fixtures.OrcidB))
    )
    assertEquals(r.institutionIds, Vector(inst1, inst2).sorted)
    assertEquals(r.policyVersion, ClusterPolicy.Version)
    ds.foreach(d => assert(r.provenance.sourceRecordIds.contains(d.decisionId)))
    assertEquals(CanonicalResearchers.displayName(Vector("B", "A")), Some("A"), "tie: smallest")
  }

  test("researcher IDs and records are stable under permuted input") {
    val papers =
      Seq(orcidA1, orcidA2, solo("conf/r/Z1", Au("Ty Uz")), solo("conf/r/Z2", Au("Ty Uz")))
    val cands = Seq(
      mm(orcidA1.mention(1), orcidA2.mention(1)),
      mm(papers(2).mention(1), papers(3).mention(1))
    )
    val base = pipeline(index(papers, cands)).map(Json.canonicalLine(_))
    val rnd = new Random(7L)
    (1 to 5).foreach { _ =>
      val out = pipeline(index(rnd.shuffle(papers), rnd.shuffle(cands))).map(Json.canonicalLine(_))
      assertEquals(out, base)
    }
  }

  private def build(idx: CuratedIndex, ds: Vector[MatchDecision]) = {
    val k1 = ConflictGroups.detect(idx.occurrences)
    CanonicalResearchers.build(idx, Fixtures.right(Clusters.run(idx, k1, ds)), Ctx)
  }

  test("BLOCKER-1: two unjoined clusters sharing OpenAlex A100 (exact CONFLICT) give a Left") {
    val a = solo("conf/c1/A", Au("Ke Lo", orcid = Some(Fixtures.OrcidA), openAlexA = Some("A100")))
    val b = solo("conf/c1/B", Au("Ke Lo", orcid = Some(Fixtures.OrcidB), openAlexA = Some("A100")))
    val idx = index(Seq(a, b), Seq(mm(a.mention(1), b.mention(1))))
    val k1 = ConflictGroups.detect(idx.occurrences)
    val ds = Fixtures.right(Pipeline.decideAll(idx, k1, ScoringPolicy.V1, Ctx))
    assertEquals(ds.map(_.decision), Vector(MatchOutcome.Conflict), "the exact path: CONFLICT")
    val out = build(idx, ds)
    assert(out.isLeft, out.toString)
    val msg = out.left.toOption.get
    assert(msg.startsWith(CanonicalResearchers.CollisionPrefix), msg)
    assert(msg.contains(a.mention(1)) && msg.contains(b.mention(1)), msg)
    assert(msg.contains("anchor openalex:A100"), msg)
  }

  // ER-F1 (H21, DP-5 option b): this case failed the run before; it now merges.
  test(
    "DP-5 (b): two unjoined clusters, each with ORCID X and a verified edge, merge into one r1:"
  ) {
    val ps = Vector("A", "B", "C", "D").map(k =>
      solo(s"conf/c2/$k", Au("Le Mu", orcid = Some(Fixtures.OrcidA)))
    )
    val e1 = mm(ps(0).mention(1), ps(1).mention(1))
    val e2 = mm(ps(2).mention(1), ps(3).mention(1))
    val idx = index(ps, Seq(e1, e2))
    val code = Vector(CanonicalResearchers.orcidSameCode(Fixtures.OrcidA))
    val ds = Vector(accepted(e1, "path:exact-id", code), accepted(e2, "path:exact-id", code))
    val run = Fixtures.right(Clusters.run(idx, ConflictGroups.detect(idx.occurrences), ds))
    val out = Fixtures.right(build(idx, ds))
    assertEquals(out.size, 1)
    assertEquals(out.head.researcherId, s"r1:orcid:${Fixtures.OrcidA}")
    assertEquals(out.head.orcid, Some(Fixtures.OrcidA))
    assertEquals(out.head.mentionIds, ps.map(_.mention(1)).sorted)
    // Provenance of the merge: rule, shared ID and namespace, the joined clusters.
    val m = run.researchers.merges
    assertEquals(m.size, 1)
    assertEquals(m.head.rule, SharedIdMerge.Rule)
    assertEquals(m.head.rule, "er-cluster-v1:merge-shared-verified-id")
    assertEquals(m.head.sharedIds, Vector(SharedId("r1:orcid", s"r1:orcid:${Fixtures.OrcidA}")))
    assertEquals(m.head.clusters.size, 2)
    assertEquals(m.head.size, 4)
    assertEquals(run.researchers.unmergeable, Vector.empty)
    // The pairwise decisions are unchanged by the merge.
    assertEquals(
      run.decisions.map(Json.canonical(_)),
      ds.sortBy(_.decisionId).map(Json.canonical(_))
    )
    // Shuffled input: byte-identical researchers and merge record.
    val rnd = new Random(11L)
    (1 to 5).foreach { _ =>
      val ix2 = index(rnd.shuffle(ps), rnd.shuffle(Seq(e1, e2)))
      val ds2 = rnd.shuffle(ds)
      val run2 = Fixtures.right(Clusters.run(ix2, ConflictGroups.detect(ix2.occurrences), ds2))
      assertEquals(run2.researchers.merges, m)
      assertEquals(
        Fixtures.right(build(ix2, ds2)).map(Json.canonicalLine(_)),
        out.map(Json.canonicalLine(_))
      )
    }
  }

  test("DP-5 (b): a shared OpenAlex A ID with two different asserted ORCIDs is not merged") {
    val a = solo("conf/c5/A", Au("Ke Lo", orcid = Some(Fixtures.OrcidA), openAlexA = Some("A100")))
    val b = solo("conf/c5/B", Au("Ke Lo", orcid = Some(Fixtures.OrcidB), openAlexA = Some("A100")))
    val idx = index(Seq(a, b), Seq.empty)
    val run =
      Fixtures.right(Clusters.run(idx, ConflictGroups.detect(idx.occurrences), Vector.empty))
    assertEquals(run.researchers.merges, Vector.empty)
    val u = run.researchers.unmergeable
    assertEquals(u.size, 1)
    assertEquals(
      u.head.reasonCodes.take(3),
      Vector(SharedIdMerge.ConflictCode, "CLUSTER_CONFLICT", "CLUSTER_CONFLICT_ORCID")
    )
    assertEquals(u.head.sharedIds.map(_.namespace), Vector("sr1:openalex"))
    val out = build(idx, Vector.empty)
    assert(out.left.exists(_.startsWith("RESEARCHER_ID_COLLISION_UNMERGEABLE:")), out.toString)
  }

  test("DP-5 (b): a shared OpenAlex A ID with no conflict merges into one sr1:") {
    val a = solo("conf/c6/A", Au("Ke Lo", openAlexA = Some("A100")))
    val b = solo("conf/c6/B", Au("K. Lo", openAlexA = Some("A100")))
    val idx = index(Seq(a, b), Seq.empty)
    val out = Fixtures.right(build(idx, Vector.empty))
    assertEquals(out.size, 1)
    assertEquals(out.head.identityAnchor, ExternalId("openalex", "A100"))
    assertEquals(out.head.mentionIds, Vector(a.mention(1), b.mention(1)).sorted)
  }

  test("BLOCKER-1 control: distinct anchors give a Right") {
    val a = solo("conf/c3/A", Au("Mi No", openAlexA = Some("A100")))
    val b = solo("conf/c3/B", Au("Mi No", openAlexA = Some("A200")))
    val idx = index(Seq(a, b), Seq(mm(a.mention(1), b.mention(1))))
    val out = build(idx, Vector.empty)
    assert(out.isRight, out.toString)
    assertEquals(out.toOption.get.map(_.researcherId).distinct.size, 2)
  }

  test("MAJOR-2: a(X), b, c(X) with the verified exact edge redundant still gives r1:") {
    val a = solo("conf/c4/A", Au("Na Ok", orcid = Some(Fixtures.OrcidA)))
    val b = solo("conf/c4/B", Au("Na Ok"))
    val c = solo("conf/c4/C", Au("Na Ok", orcid = Some(Fixtures.OrcidA)))
    val ab = mm(a.mention(1), b.mention(1))
    val bc = mm(b.mention(1), c.mention(1))
    val ac = mm(a.mention(1), c.mention(1))
    val idx = index(Seq(a, b, c), Seq(ab, bc, ac))
    def acc(cand: MatchCandidate, path: String, codes: Vector[String], conf: Double) =
      Fixtures.right(
        ExactDecisions.buildRecord(
          cand,
          ExactDecisions.DecisionSpec(
            MatchOutcome.Accepted,
            Map.empty,
            Vector(path),
            codes,
            conf,
            ScoringPolicy.V1.version,
            Vector.empty
          ),
          Ctx
        )
      )
    // Verified bibliographic edges at 1.0 come first, so the exact edge (0.99) is redundant.
    val det = Pipeline.PathDeterministic
    val exact =
      acc(ac, "path:exact-id", Vector(CanonicalResearchers.orcidSameCode(Fixtures.OrcidA)), 0.99)
    val ds = Vector(acc(ab, det, Vector("T"), 1.0), acc(bc, det, Vector("T"), 1.0), exact)
    val k1 = ConflictGroups.detect(idx.occurrences)
    val run = Fixtures.right(Clusters.run(idx, k1, ds))
    assertEquals(run.researchers.redundant, Vector(exact.decisionId))
    val rs = Fixtures.right(CanonicalResearchers.build(idx, run, Ctx))
    assertEquals(rs.map(_.researcherId), Vector(s"r1:orcid:${Fixtures.OrcidA}"))
    ds.foreach(d => assert(rs.head.provenance.sourceRecordIds.contains(d.decisionId), "NIT-5"))
  }

  test("a cluster-refused edge does not merge researchers and gives no r1:") {
    val a = solo("conf/r/C1", Au("Vi Wo", orcid = Some(Fixtures.OrcidA)))
    val b = solo("conf/r/C2", Au("Vi Wo", orcid = Some(Fixtures.OrcidB)))
    val c = mm(a.mention(1), b.mention(1))
    val idx = index(Seq(a, b), Seq(c))
    val rs = canon(idx, Vector(accepted(c, Pipeline.PathProbabilistic, Vector("T"))))
    assertEquals(rs.size, 2)
    assert(rs.forall(_.researcherId.startsWith("sr1:")))
    assertEquals(holding(rs, a.mention(1)).mentionIds, Vector(a.mention(1)))
  }
}
