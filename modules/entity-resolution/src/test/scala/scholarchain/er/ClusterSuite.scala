package scholarchain.er

import scala.util.Random

import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.cluster.{ClusterPolicy, Clusters}
import scholarchain.er.decision.{DecisionContext, ExactDecisions, Pipeline}
import scholarchain.er.exact.{ConflictGroups, ConflictReport, EntityLevel}
import scholarchain.er.input.CuratedIndex
import scholarchain.er.scoring.ScoringPolicy

/** ER-C1: clusters and the binding cluster-level conflict check (ER.md section 12). */
class ClusterSuite extends munit.FunSuite {

  private val Ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
  private val Prob = Pipeline.PathProbabilistic
  private val Exact = "path:exact-id"

  /**
   * A valid synthetic ACCEPTED decision on `path` with `confidence`, built by the shared builder.
   */
  private def accepted(c: MatchCandidate, path: String, confidence: Double): MatchDecision =
    Fixtures.right(
      ExactDecisions.buildRecord(
        c,
        ExactDecisions.DecisionSpec(
          MatchOutcome.Accepted,
          Map.empty,
          Vector(path),
          Vector("TEST_ACCEPT"),
          confidence,
          ScoringPolicy.V1.version,
          Vector.empty
        ),
        Ctx
      )
    )

  private def withOutcome(d: MatchDecision, o: MatchOutcome): MatchDecision = d.copy(decision = o)

  private def solo(key: String, au: Au): Paper = paper(key, Vector(au), title = s"Solo $key")

  private def clusterOf(r: scholarchain.er.cluster.ClusterResult, id: String): Vector[String] =
    r.clusters(r.clusterIndex(id))

  private def run(idx: CuratedIndex, ds: Vector[MatchDecision], conflicts: ConflictReport) =
    Fixtures.right(Clusters.run(idx, conflicts, ds))

  // Chained two-key scenario of review R-ER-AR MINOR-R1, through the real pipeline.
  private object Chain {
    val a: Paper = paper("conf/c/A1", team(Au("Ann Lee")), title = "Chain Paper One Of Three")
    val b: Paper = paper("conf/c/B1", team(Au("Ann Lee")), title = "Chain Paper Two Of Three")
    val c: Paper = paper("conf/c/C1", team(Au("Ann Lee")), title = "Chain Paper Three Of Three")
    val occs: Vector[ExactIdentifierOccurrence] = Vector(
      Fixtures.workOcc("conf/c/A1", "doi", "10.1000/chain-x"),
      Fixtures.workOcc("conf/c/B1", "doi", "10.1000/chain-x"),
      Fixtures.workOcc("conf/c/B1", "openalex", "W777"),
      Fixtures.workOcc("conf/c/C1", "openalex", "W777"),
      Fixtures.workOcc("conf/c/A1", "arxiv", "2101.00001"),
      Fixtures.workOcc("conf/c/C1", "arxiv", "2101.00002")
    )
    val cands: Vector[MatchCandidate] = Vector(ww(a.sw, b.sw), ww(b.sw, c.sw), ww(a.sw, c.sw))
    def index(cs: Seq[MatchCandidate] = cands, os: Vector[ExactIdentifierOccurrence] = occs) =
      PipelineFixtures.index(Seq(a, b, c), cs, os)
    def decide(idx: CuratedIndex): (ConflictReport, Vector[MatchDecision]) = {
      val k1 = ConflictGroups.detect(idx.occurrences)
      (k1, Fixtures.right(Pipeline.decideAll(idx, k1, ScoringPolicy.V1, Ctx)))
    }
  }

  test("chained two-key scenario: a and c never share a cluster, one edge becomes CONFLICT") {
    val idx = Chain.index()
    val (k1, ds) = Chain.decide(idx)
    assertEquals(k1.conflictGroups, Vector.empty, "K1 alone does not see the chain")
    val exactAccepts = ds.filter(d => d.decision == MatchOutcome.Accepted)
    assertEquals(exactAccepts.size, 2, "two exact ACCEPTs before clustering")
    val out = run(idx, ds, k1)
    assertNotEquals(clusterOf(out.works, Chain.a.sw), clusterOf(out.works, Chain.c.sw))
    assert(!out.works.clusters.exists(c => c.contains(Chain.a.sw) && c.contains(Chain.c.sw)))
    val conflicts = out.decisions.filter(_.rulesFired.contains(ClusterPolicy.ConflictRule))
    assertEquals(conflicts.size, 1)
    val d = conflicts.head
    assertEquals(d.decision, MatchOutcome.Conflict)
    assertEquals(d.reasonCodes.take(2), Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_ARXIV"))
    assertEquals(out.works.applied.size, 1)
    assertEquals(out.works.refused.map(_.decisionId), Vector(d.decisionId))
  }

  test("MAJOR-1: chain plus an Ann Lee pair across b and c: no merge, the DB-M1 is UNRESOLVED") {
    val bc = mm(Chain.b.mention(1), Chain.c.mention(1))
    val idx = Chain.index(Chain.cands :+ bc)
    val (k1, ds) = Chain.decide(idx)
    val before = ds.find(d => d.sourceId == bc.leftId && d.targetId == bc.rightId).get
    assertEquals(before.decision, MatchOutcome.Accepted, "DB-M1 accepts before clustering")
    assert(before.rulesFired.contains(Pipeline.Rules.MentionAccept))
    val out = run(idx, ds, k1)
    val refusedLink = out.works.refused.map(_.decisionId)
    assertEquals(refusedLink.size, 1)
    val bcLink = ds
      .find(d => Set(d.sourceId, d.targetId) == Set(Chain.b.sw, Chain.c.sw))
      .get
      .decisionId
    assertEquals(refusedLink, Vector(bcLink), "the b-c work link is the refused one")
    val d = out.decisions.find(_.decisionId == before.decisionId).get
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assertEquals(d.reasonCodes.head, ClusterPolicy.LinkRefusedCode)
    assert(d.rulesFired.contains(ClusterPolicy.LinkRefusedRule))
    assertEquals(d.rulesFired.last, ExactDecisions.StateCandidate)
    assert(!d.rulesFired.contains(ExactDecisions.StateVerified))
    assert(d.provenance.sourceRecordIds.contains(bcLink), "the refused link is cited")
    assertEquals(d.decisionId, before.decisionId)
    assert(Validation.validate(d).isRight, Validation.validate(d).toString)
    assert(
      !out.researchers.clusters.exists(c =>
        c.contains(Chain.b.mention(1)) && c.contains(Chain.c.mention(1))
      ),
      "no merge"
    )
    assert(!out.researchers.applied.contains(d.decisionId))
  }

  test("MAJOR-3: homonymous co-authors at positions 1 and 3 of linked DBLP and OpenAlex works") {
    val authors = Vector(Au("Pat Quinn"), Au("Ali Kaya"), Au("Pat Quinn"))
    val p = paper("conf/h/P", authors, title = "Homonym Coauthor Paper")
    val q = paper("W5000", authors, title = "Homonym Coauthor Paper", source = SourceType.OpenAlex)
    val link = ww(p.sw, q.sw)
    val homonyms = mm(p.mention(1), q.mention(3))
    val same = mm(p.mention(1), q.mention(1))
    val idx = index(Seq(p, q), Seq(link, homonyms, same))
    val workEdge = accepted(link, Exact, 1.0)
    val out = run(idx, Vector(workEdge, accepted(homonyms, Prob, 0.99)), NoConflicts)
    assertEquals(out.works.applied, Vector(workEdge.decisionId), "the works are linked")
    assertEquals(out.researchers.applied, Vector.empty)
    assertEquals(
      out.researchers.refused.head.reasonCodes,
      Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_SAME_WORK")
    )
    // Control: the same author position on the linked works still merges.
    val ctl = run(idx, Vector(workEdge, accepted(same, Prob, 0.99)), NoConflicts)
    assertEquals(ctl.researchers.applied.size, 1)
    // Without the work link, the homonyms are not on one work cluster (no same-work refusal).
    val unlinked = run(idx, Vector(accepted(homonyms, Prob, 0.99)), NoConflicts)
    assertEquals(unlinked.researchers.applied.size, 1)
  }

  test("NIT-1 / MINOR-5: duplicate input decisions and records give each decision once") {
    val idx = Chain.index(Chain.cands ++ Chain.cands, Chain.occs ++ Chain.occs)
    val (k1, ds) = Chain.decide(idx)
    val once = run(Chain.index(), Chain.decide(Chain.index())._2, k1)
    val twice = run(idx, ds ++ ds, k1)
    assertEquals(twice.decisions.map(_.decisionId).distinct.size, twice.decisions.size)
    assertEquals(
      twice.decisions.map(Json.canonicalLine(_)),
      once.decisions.map(Json.canonicalLine(_))
    )
    assertEquals(twice.works.clusters, once.works.clusters)
  }

  test("a rewritten decision keeps its md1: ID, passes the validator and cites the causes") {
    val idx = Chain.index()
    val (k1, ds) = Chain.decide(idx)
    val out = run(idx, ds, k1)
    val d = out.decisions.find(_.rulesFired.contains(ClusterPolicy.ConflictRule)).get
    val before = ds.find(_.decisionId == d.decisionId).get
    assertEquals(before.decision, MatchOutcome.Accepted)
    assertEquals(d.policyVersion, before.policyVersion)
    assertEquals(d.features, before.features)
    assert(Validation.validate(d).isRight, Validation.validate(d).toString)
    assertEquals(d.rulesFired.count(_.startsWith("path:")), 1)
    assertEquals(d.rulesFired.count(_.startsWith("state:")), 1)
    assertEquals(d.rulesFired.last, ExactDecisions.StateCandidate)
    assertEquals(d.confidence, 1.0)
    val refusal = out.works.refused.head
    assert(refusal.causes.nonEmpty)
    refusal.causes.foreach(c => assert(d.provenance.sourceRecordIds.contains(c), c))
    assert(!refusal.causes.contains(d.sourceId) || !refusal.causes.contains(d.targetId))
    assertEquals(out.decisions.size, ds.size, "one decision per candidate, none added")
  }

  test("single-key transitive case: ORCID A - none - ORCID B gives one refused edge") {
    val a = solo("conf/s/A", Au("Bo Chen", orcid = Some(Fixtures.OrcidA)))
    val b = solo("conf/s/B", Au("Bo Chen"))
    val c = solo("conf/s/C", Au("Bo Chen", orcid = Some(Fixtures.OrcidB)))
    val ab = mm(a.mention(1), b.mention(1))
    val bc = mm(b.mention(1), c.mention(1))
    val idx = index(Seq(a, b, c), Seq(ab, bc))
    val ds = Vector(accepted(ab, Prob, 0.97), accepted(bc, Prob, 0.96))
    val out = run(idx, ds, NoConflicts)
    assertEquals(clusterOf(out.researchers, a.mention(1)).toSet, Set(a.mention(1), b.mention(1)))
    assertEquals(clusterOf(out.researchers, c.mention(1)), Vector(c.mention(1)))
    val r = out.researchers.refused.head
    assertEquals(r.reasonCodes, Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_ORCID"))
    assert(r.causes.contains(a.mention(1)), "the member that holds the other ORCID is cited")
  }

  test("edge order: verified before candidate, then confidence, then the canonical pair") {
    val a = solo("conf/o/A", Au("Cy Diaz", orcid = Some(Fixtures.OrcidA)))
    val b = solo("conf/o/B", Au("Cy Diaz"))
    val c = solo("conf/o/C", Au("Cy Diaz", orcid = Some(Fixtures.OrcidB)))
    val ab = mm(a.mention(1), b.mention(1))
    val bc = mm(b.mention(1), c.mention(1))
    val idx = index(Seq(a, b, c), Seq(ab, bc))
    // A verified edge with lower confidence wins over a candidate edge.
    val verified = run(idx, Vector(accepted(ab, Prob, 0.99), accepted(bc, Exact, 0.5)), NoConflicts)
    assertEquals(clusterOf(verified.researchers, b.mention(1)).toSet, Set(b, c).map(_.mention(1)))
    // Among candidate edges the higher confidence wins.
    val byConf = run(idx, Vector(accepted(ab, Prob, 0.96), accepted(bc, Prob, 0.99)), NoConflicts)
    assertEquals(clusterOf(byConf.researchers, b.mention(1)).toSet, Set(b, c).map(_.mention(1)))
    // Equal state and confidence: the smaller canonical (sourceId, targetId) pair wins (O11 Q2).
    val ds = Vector(accepted(ab, Prob, 0.97), accepted(bc, Prob, 0.97))
    val first = ds.minBy(d => (d.sourceId, d.targetId))
    val tie = run(idx, ds, NoConflicts)
    assertEquals(tie.researchers.applied, Vector(first.decisionId))
    assertEquals(ClusterPolicy.edgeOrder(ds.reverse).map(_.decisionId).head, first.decisionId)
  }

  test("MAJOR-4: same inputs under different run IDs give the same clusters and researcherIds") {
    val a = solo("conf/q/A", Au("Cy Diaz", orcid = Some(Fixtures.OrcidA)))
    val b = solo("conf/q/B", Au("Cy Diaz"))
    val c = solo("conf/q/C", Au("Cy Diaz", orcid = Some(Fixtures.OrcidB)))
    val ab = mm(a.mention(1), b.mention(1))
    val bc = mm(b.mention(1), c.mention(1))
    val idx = index(Seq(a, b, c), Seq(ab, bc))
    def under(seed: Long) = {
      val ctx = DecisionContext(
        scholarchain.core.ids.RunIdGenerator.seeded(seed).nextRunId(),
        Fixtures.DecidedAt
      )
      def acc(c: MatchCandidate) = Fixtures.right(
        ExactDecisions.buildRecord(
          c,
          ExactDecisions.DecisionSpec(
            MatchOutcome.Accepted,
            Map.empty,
            Vector(Prob),
            Vector("TEST_ACCEPT"),
            0.97,
            ScoringPolicy.V1.version,
            Vector.empty
          ),
          ctx
        )
      )
      val out = run(idx, Vector(acc(ab), acc(bc)), NoConflicts)
      val rs = Fixtures.right(scholarchain.er.cluster.CanonicalResearchers.build(idx, out, ctx))
      (out.researchers.clusters, rs.map(r => r.researcherId -> r.mentionIds))
    }
    val base = under(11L)
    (12L to 30L).foreach(s => assertEquals(under(s), base, s"run seed $s"))
  }

  test("BLOCKER-2: m1 {X}, m2 {X, Y}, m3 {Y} never yields a cluster holding X and Y") {
    val a = solo("conf/b2/A", Au("Bo Chen", orcid = Some(Fixtures.OrcidA)))
    val b = solo("conf/b2/B", Au("Bo Chen", orcid = Some(Fixtures.OrcidA)))
    val c = solo("conf/b2/C", Au("Bo Chen", orcid = Some(Fixtures.OrcidB)))
    val occs = Vector(Fixtures.authorOcc("conf/b2/B", 1, "orcid", Fixtures.OrcidB))
    val ab = mm(a.mention(1), b.mention(1))
    val bc = mm(b.mention(1), c.mention(1))
    val ac = mm(a.mention(1), c.mention(1))
    val idx = index(Seq(a, b, c), Seq(ab, bc, ac), occs)
    val orders = Vector(
      Vector(accepted(ab, Prob, 0.99), accepted(bc, Prob, 0.98), accepted(ac, Prob, 0.97)),
      Vector(accepted(ab, Prob, 0.97), accepted(bc, Prob, 0.99), accepted(ac, Prob, 0.98)),
      Vector(accepted(ab, Exact, 1.0), accepted(bc, Exact, 1.0), accepted(ac, Prob, 0.99))
    )
    orders.foreach { ds =>
      val out = run(idx, ds, NoConflicts)
      val holders = Set(a.mention(1), b.mention(1), c.mention(1))
      out.researchers.clusters.foreach { cl =>
        val withA = cl.contains(a.mention(1)) || cl.contains(b.mention(1))
        val withB = cl.contains(c.mention(1)) || cl.contains(b.mention(1))
        assert(!(cl.count(holders.contains) > 1 && withA && withB), cl.toString)
      }
      assertEquals(clusterOf(out.researchers, b.mention(1)), Vector(b.mention(1)))
      assert(
        !out.researchers.clusters.exists(cl =>
          cl.contains(a.mention(1)) && cl.contains(c.mention(1))
        )
      )
      assertEquals(out.researchers.applied, Vector.empty)
      out.researchers.refused.foreach(r =>
        assertEquals(r.reasonCodes, Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_ORCID"))
      )
    }
  }

  test("BLOCKER-2 / MINOR-1: a real multi-valued member {A100, A200} does not merge with {A200}") {
    val a = solo("conf/m1/A", Au("Hu Ito", openAlexA = Some("A100")))
    val b = solo("conf/m1/B", Au("Hu Ito", openAlexA = Some("A200")))
    val occs = Vector(Fixtures.authorOcc("conf/m1/A", 1, "openalex", "A200"))
    val ab = mm(a.mention(1), b.mention(1))
    val idx = index(Seq(a, b), Seq(ab), occs)
    val member = Clusters
      .members(idx, EntityLevel.Researcher)
      .find(_.id == a.mention(1))
      .get
    assertEquals(member.values.values.flatten.toSet.size, 2, "the member really holds two values")
    val out = run(idx, Vector(accepted(ab, Prob, 0.99)), NoConflicts)
    assertEquals(out.researchers.applied, Vector.empty)
    assertEquals(
      out.researchers.refused.head.reasonCodes,
      Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_OPENALEX_A")
    )
    val d = out.decisions.head
    assertEquals(d.decision, MatchOutcome.Conflict)
    assertEquals(d.reasonCodes.last, ClusterPolicy.originalScoreCode(0.99), "MINOR-3")
  }

  test("co-authors of one work never merge, directly or through a third mention") {
    val p = paper("conf/w/Team", Vector(Au("Di Wu"), Au("Di Wu")), title = "Twin Authors Paper")
    val x = solo("conf/w/X", Au("Di Wu"))
    val direct = mm(p.mention(1), p.mention(2))
    val m1x = mm(p.mention(1), x.mention(1))
    val xm2 = mm(x.mention(1), p.mention(2))
    val idx = index(Seq(p, x), Seq(direct, m1x, xm2))
    val one = run(idx, Vector(accepted(direct, Exact, 1.0)), NoConflicts)
    assertEquals(
      one.researchers.refused.head.reasonCodes,
      Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_SAME_WORK")
    )
    val two = run(idx, Vector(accepted(m1x, Prob, 0.99), accepted(xm2, Prob, 0.98)), NoConflicts)
    assert(
      !two.researchers.clusters.exists(c => c.contains(p.mention(1)) && c.contains(p.mention(2)))
    )
    assertEquals(two.researchers.refused.size, 1)
    assert(two.researchers.refused.head.causes.contains(p.mention(1)))
  }

  test("K1: members that disagree in a conflict group never share a cluster (DOI disagreement)") {
    val a = paper("conf/k/A", team(Au("Ed Fox")), title = "Kay One Graph Paper Title")
    val b = paper("conf/k/B", team(Au("Ed Fox")), title = "Kay Two Graph Paper Title")
    val occs = Vector(
      Fixtures.workOcc("conf/k/A", "openalex", "W900"),
      Fixtures.workOcc("conf/k/B", "openalex", "W900"),
      Fixtures.workOcc("conf/k/A", "doi", "10.1000/k-a"),
      Fixtures.workOcc("conf/k/B", "doi", "10.1000/k-b")
    )
    val ab = ww(a.sw, b.sw)
    val idx = index(Seq(a, b), Seq(ab), occs)
    val k1 = ConflictGroups.detect(idx.occurrences)
    assertEquals(k1.conflictGroups.map(_.groupKey), Vector("openalex:W900"))
    val out = run(idx, Vector(accepted(ab, Prob, 0.99)), k1)
    assertEquals(out.works.applied, Vector.empty)
    assertEquals(
      out.works.refused.head.reasonCodes,
      Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_DOI", "CLUSTER_CONFLICT_GROUP:openalex:W900")
    )
    // Control: without the K1 report, two DOIs alone do not block a work merge (DOI versions).
    val control = run(idx, Vector(accepted(ab, Prob, 0.99)), NoConflicts)
    assertEquals(control.works.applied.size, 1)
  }

  test(
    "only ACCEPTED decisions are edges; mixed-level and outside-universe edges are not applied"
  ) {
    val a = solo("conf/u/A", Au("Fa Gu"))
    val b = solo("conf/u/B", Au("Fa Gu"))
    val ab = mm(a.mention(1), b.mention(1))
    val idx = index(Seq(a, b), Seq(ab))
    for (o <- Vector(MatchOutcome.Rejected, MatchOutcome.Unresolved, MatchOutcome.Conflict)) {
      val out = run(idx, Vector(withOutcome(accepted(ab, Prob, 0.99), o)), NoConflicts)
      assertEquals(out.researchers.clusters.size, 2, o.toString)
    }
    val ghost = mm(a.mention(1), Fixtures.mention("conf/u/Ghost", 1))
    val out = run(idx, Vector(accepted(ghost, Prob, 0.99)), NoConflicts)
    assertEquals(out.researchers.outsideUniverse.size, 1)
    assertEquals(out.researchers.clusters.size, 2)
  }

  test("duplicate decisions and duplicate pair edges do not change the clusters") {
    val a = solo("conf/d/A", Au("Gil Ha"))
    val b = solo("conf/d/B", Au("Gil Ha"))
    val ab = mm(a.mention(1), b.mention(1))
    val idx = index(Seq(a, b), Seq(ab))
    val d = accepted(ab, Prob, 0.99)
    val once = run(idx, Vector(d), NoConflicts)
    val twice = run(idx, Vector(d, d), NoConflicts)
    assertEquals(twice.researchers.clusters, once.researchers.clusters)
    assertEquals(twice.researchers.applied, once.researchers.applied)
    // A second decision on the same pair (another policy, so another md1:) is redundant.
    val other = d.copy(policyVersion = "er-test-other")
    val fixed = other.copy(decisionId =
      Fixtures.right(
        scholarchain.core.ids.StableIds
          .matchDecision(d.sourceId, d.targetId, "er-test-other", d.runId)
      )
    )
    val both = run(idx, Vector(d, fixed), NoConflicts)
    assertEquals(both.researchers.clusters, once.researchers.clusters)
    assertEquals(both.researchers.redundant.size, 1)
  }

  test("clusters and rewritten decisions do not depend on input order") {
    val idx = Chain.index()
    val (k1, ds) = Chain.decide(idx)
    val base = run(idx, ds, k1)
    val rnd = new Random(42L)
    (1 to 5).foreach { _ =>
      val idx2 = Chain.index(rnd.shuffle(Chain.cands), rnd.shuffle(Chain.occs))
      val out = run(idx2, rnd.shuffle(ds), ConflictGroups.detect(idx2.occurrences))
      assertEquals(out.works.clusters, base.works.clusters)
      assertEquals(out.researchers.clusters, base.researchers.clusters)
      assertEquals(
        out.decisions.map(Json.canonicalLine(_)),
        base.decisions.map(Json.canonicalLine(_))
      )
    }
  }

  test("unmatched mentions and works are singletons; every entity is in exactly one cluster") {
    val idx = Chain.index()
    val (k1, ds) = Chain.decide(idx)
    val out = run(idx, ds, k1)
    val mentions = idx.bibliography.mentions.keySet
    assertEquals(out.researchers.clusters.flatten.toSet, mentions)
    assertEquals(out.researchers.clusters.flatten.size, mentions.size)
    assert(out.researchers.clusters.forall(_.size == 1), "no mention decision: all singletons")
    assertEquals(out.works.clusters.flatten.sorted, idx.bibliography.works.keys.toVector.sorted)
  }

  test("equal OpenAlex A values merge; a second distinct value is refused (O11, no overlap rule)") {
    val a = solo("conf/m/A", Au("Hu Ito", openAlexA = Some("A100")))
    val b = solo("conf/m/B", Au("Hu Ito", openAlexA = Some("A100")))
    val c = solo("conf/m/C", Au("Hu Ito", openAlexA = Some("A200")))
    val ab = mm(a.mention(1), b.mention(1))
    val bc = mm(b.mention(1), c.mention(1))
    val idx = index(Seq(a, b, c), Seq(ab, bc))
    val out = run(idx, Vector(accepted(ab, Prob, 0.99), accepted(bc, Prob, 0.98)), NoConflicts)
    assertEquals(clusterOf(out.researchers, a.mention(1)).size, 2)
    assertEquals(
      out.researchers.refused.head.reasonCodes,
      Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_OPENALEX_A")
    )
  }

  test("every output decision passes the core validator, rewritten or not") {
    val idx = Chain.index()
    val (k1, ds) = Chain.decide(idx)
    val out = run(idx, ds, k1)
    out.decisions.foreach(d => assert(Validation.validate(d).isRight, d.decisionId))
    assertEquals(
      out.decisions.map(_.decisionId),
      out.decisions
        .map(_.decisionId)
        .sortWith((x, y) => scholarchain.core.ids.IdEncoding.compareUtf8(x, y) < 0)
    )
  }

  test("cluster levels: am1 pairs are researcher edges, sw1 pairs work edges, others none") {
    val d = accepted(Fixtures.MentionCandidate, Prob, 0.99)
    assertEquals(ClusterPolicy.levelOf(d), Some(EntityLevel.Researcher))
    val w = accepted(Fixtures.WorkCandidate, Prob, 0.99)
    assertEquals(ClusterPolicy.levelOf(w), Some(EntityLevel.Work))
    val pr = d.copy(targetId = "src1:dblp:homepages/00/0001")
    assertEquals(ClusterPolicy.levelOf(pr), None)
  }
}
