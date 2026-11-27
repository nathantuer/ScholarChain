package scholarchain.er

import scholarchain.core.ids.{Namespace, StableIds}
import scholarchain.core.model.*
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.cluster.{
  CanonicalResearchers,
  ClusterPolicy,
  ClusterUnmergeable,
  Clusters,
  SharedId,
  SharedIdMerge
}
import scholarchain.er.decision.{DecisionContext, ExactDecisions, Pipeline}
import scholarchain.er.exact.{ConflictGroups, ExactNamespace, ExactPolicy}
import scholarchain.er.input.CuratedIndex
import scholarchain.er.scoring.ScoringPolicy

/**
 * ER-F1R (review R-ER-F1): the DP-5 merge (ER.md section 12.7) does not treat a K1 conflict-group
 * key as a verified shared ID (MAJOR-1), refuses a merge across a CONFLICT decision, merges whole
 * transitive components (MINOR-2), applies the every-carrier rule (MINOR-3) and fails closed
 * explicitly (NIT-4). Synthetic fixtures only; K1 is built with `ConflictGroups.detect`.
 */
class SharedIdMergeSuite extends munit.FunSuite {

  private val Ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)

  private def decision(
      c: MatchCandidate,
      path: String,
      codes: Vector[String],
      outcome: MatchOutcome = MatchOutcome.Accepted
  ): MatchDecision =
    Fixtures
      .right(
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
      .copy(decision = outcome)

  private def solo(key: String, au: Au): Paper = paper(key, Vector(au), title = s"Solo $key")

  private def doiPaper(key: String, doi: Option[String], workDoi: String, arxiv: Option[String]) = {
    val p = paper(key, Vector(Au(s"Au $key")), title = s"Doi $key", doi = doi)
    val id = Fixtures.right(StableIds.work(Namespace.Doi, workDoi))
    p.copy(
      work = p.work.copy(
        workId = id,
        arxivId = arxiv,
        authors = p.work.authors.map(_.copy(workId = id))
      ),
      team = p.team.copy(workId = id)
    )
  }

  private def run(idx: CuratedIndex, ds: Vector[MatchDecision]) =
    Fixtures.right(Clusters.run(idx, ConflictGroups.detect(idx.occurrences), ds))

  private def resolveFails(idx: CuratedIndex, ds: Vector[MatchDecision]): ResolveRun.Collision =
    ResolveRun.resolveClusters(
      ResolveRun.Resolution(idx, ConflictGroups.detect(idx.occurrences), ds),
      Ctx
    ) match {
      case Left(Right(col)) => col
      case other => fail(s"expected a fail-closed collision, got $other")
    }

  // --- MAJOR-1: a K1 conflict-group key is not a verified shared ID ---------------------------

  // The reviewer's example: a {A100, O1}, b {A100}, c {A100, O2} in another cluster (with d {O2}).
  private val ka =
    solo("conf/k1/A", Au("Ko Ra", orcid = Some(Fixtures.OrcidA), openAlexA = Some("A100")))
  private val kb = solo("conf/k1/B", Au("Ko Ra", openAlexA = Some("A100")))
  private val kc =
    solo("conf/k1/C", Au("Ko Ra", orcid = Some(Fixtures.OrcidB), openAlexA = Some("A100")))
  private val kd = solo("conf/k1/D", Au("Ko Ra", orcid = Some(Fixtures.OrcidB)))
  private val cd = mm(kc.mention(1), kd.mention(1))
  private val dCD =
    decision(cd, "path:exact-id", Vector(CanonicalResearchers.orcidSameCode(Fixtures.OrcidB)))
  private def researcherOccs(withC: Boolean) = Vector(
    Fixtures.authorOcc("conf/k1/A", 1, "openalex", "A100"),
    Fixtures.authorOcc("conf/k1/A", 1, "orcid", Fixtures.OrcidA),
    Fixtures.authorOcc("conf/k1/B", 1, "openalex", "A100")
  ) ++ (if (withC)
          Vector(
            Fixtures.authorOcc("conf/k1/C", 1, "openalex", "A100"),
            Fixtures.authorOcc("conf/k1/C", 1, "orcid", Fixtures.OrcidB)
          )
        else Vector.empty)
  private val k1Researcher = index(Seq(ka, kb, kc, kd), Seq(cd), researcherOccs(withC = true))
  private val a100Key = ExactPolicy.groupKeyOf(ExactNamespace.OpenAlexAuthor, "A100").get

  test("MAJOR-1 researcher: a shared OpenAlex A ID that is a K1 group key is not merged") {
    val k1 = ConflictGroups.detect(k1Researcher.occurrences)
    assert(k1.groupKeys.contains(a100Key), k1.toString)
    val r = run(k1Researcher, Vector(dCD))
    assertEquals(r.researchers.applied, Vector(dCD.decisionId), "c and d are one r1: cluster")
    assertEquals(r.researchers.merges, Vector.empty)
    val u = r.researchers.unmergeable
    assertEquals(u.size, 1)
    assertEquals(
      u.head.reasonCodes,
      Vector(SharedIdMerge.UnverifiedCode, ClusterPolicy.groupCode(a100Key))
    )
    assertEquals(u.head.sharedIds.map(_.namespace), Vector("sr1:openalex"))
    assertEquals(u.head.clusters, Vector(ka.mention(1), kb.mention(1)).sorted)
    val built = CanonicalResearchers.build(k1Researcher, r, Ctx)
    assert(built.left.exists(_.startsWith(CanonicalResearchers.CollisionPrefix)), built.toString)
  }

  test("MAJOR-1 researcher: the K1 case fails closed in resolveClusters") {
    val col = resolveFails(k1Researcher, Vector(dCD))
    assert(col.message.startsWith(CanonicalResearchers.CollisionPrefix), col.message)
    assert(col.message.contains(ResolveRun.UnmergeablePrefix), col.message)
    val u = col.diagnostic("clusterReport")("researchers")("unmergeable")
    assertEquals(u(0)("reasonCodes")(0).str, SharedIdMerge.UnverifiedCode)
    assertEquals(col.diagnostic("clusterReport")("researchers")("merges").arr.size, 0)
  }

  test("MAJOR-1 researcher control: without the disagreeing c, A100 is no K1 key and a, b merge") {
    val ix = index(Seq(ka, kb, kc, kd), Seq(cd), researcherOccs(withC = false))
    assert(!ConflictGroups.detect(ix.occurrences).groupKeys.contains(a100Key))
    val r = run(ix, Vector(dCD))
    assertEquals(r.researchers.unmergeable, Vector.empty)
    assertEquals(
      r.researchers.merges.map(_.clusters),
      Vector(Vector(ka.mention(1), kb.mention(1)).sorted)
    )
  }

  // The work-level analogue: x {DOI D, arXiv 1}, y {DOI D}, z {DOI D, arXiv 2} under another w1:.
  private val dK = "10.1000/k1shared"
  private val wx = doiPaper("conf/k1/WX", Some(dK), dK, Some("2101.00001"))
  private val wy = doiPaper("conf/k1/WY", Some(dK), dK, None)
  private val wz0 =
    paper("conf/k1/WZ", Vector(Au("Au WZ")), title = "Doi conf/k1/WZ", doi = Some(dK))
  private val wz = wz0.copy(work = wz0.work.copy(arxivId = Some("2101.00002")))
  private val k1Work = index(
    Seq(wx, wy, wz),
    Seq.empty,
    Vector(
      Fixtures.workOcc("conf/k1/WX", "doi", dK),
      Fixtures.workOcc("conf/k1/WX", "arxiv", "2101.00001"),
      Fixtures.workOcc("conf/k1/WY", "doi", dK),
      Fixtures.workOcc("conf/k1/WZ", "doi", dK),
      Fixtures.workOcc("conf/k1/WZ", "arxiv", "2101.00002")
    )
  )
  private val doiKey = ExactPolicy.groupKeyOf(ExactNamespace.Doi, dK).get

  test("MAJOR-1 work: a shared DOI record work ID that is a K1 group key is not merged") {
    assert(ConflictGroups.detect(k1Work.occurrences).groupKeys.contains(doiKey))
    assertNotEquals(wz.work.workId, wx.work.workId, "z is under another w1:")
    val r = run(k1Work, Vector.empty)
    assertEquals(r.works.merges, Vector.empty)
    val u = r.works.unmergeable
    assertEquals(u.size, 1)
    assertEquals(
      u.head.reasonCodes,
      Vector(SharedIdMerge.UnverifiedCode, ClusterPolicy.groupCode(doiKey))
    )
    assertEquals(u.head.sharedIds, Vector(SharedId("w1:doi", wx.work.workId)))
    assertEquals(u.head.clusters, Vector(wx.sw, wy.sw).sorted)
    assert(!SharedIdMerge.verifiedWorkId(k1Work, wx.sw, wx.work.workId, Set(doiKey)))
    assert(SharedIdMerge.verifiedWorkId(k1Work, wx.sw, wx.work.workId, Set.empty))
  }

  test("MAJOR-1 work: the K1 case fails closed in resolveClusters") {
    val col = resolveFails(k1Work, Vector.empty)
    assert(col.message.contains(ResolveRun.UnmergeablePrefix), col.message)
    val u = col.diagnostic("clusterReport")("works")("unmergeable")
    assertEquals(u.arr.size, 1)
    assertEquals(u(0)("reasonCodes")(0).str, SharedIdMerge.UnverifiedCode)
  }

  // --- MAJOR-1: a CONFLICT decision between the clusters blocks the merge ---------------------

  private val ca = solo("conf/cd/A", Au("Ve Xu", openAlexA = Some("A200")))
  private val cb = solo("conf/cd/B", Au("V. Xu", openAlexA = Some("A200")))
  private val cab = mm(ca.mention(1), cb.mention(1))
  private val cIdx = index(Seq(ca, cb), Seq(cab))

  test("MAJOR-1 researcher: a CONFLICT decision between the clusters blocks the merge") {
    val conflict = decision(cab, Pipeline.PathProbabilistic, Vector("T"), MatchOutcome.Conflict)
    val r = run(cIdx, Vector(conflict))
    assertEquals(r.researchers.merges, Vector.empty)
    val u = r.researchers.unmergeable
    assertEquals(u.size, 1)
    assertEquals(
      u.head.reasonCodes,
      Vector(SharedIdMerge.ConflictCode, SharedIdMerge.ConflictDecisionCode)
    )
    assert(u.head.causes.contains(conflict.decisionId), u.head.causes.toString)
    // Pairwise decisions are not changed.
    assertEquals(r.decisions, Vector(conflict))
  }

  // G11-1 (human decision, closes Q5; replaces the ER-F1R test "Q5 stays open: a REJECTED
  // decision between the clusters does not block the merge", which expected one merge and no
  // unmergeable entry): cannot-link, fail closed, on the shared-ID merge path.
  test("G11-1 researcher: a REJECTED decision between the clusters blocks the shared-ID merge") {
    val rejected = decision(cab, Pipeline.PathProbabilistic, Vector("T"), MatchOutcome.Rejected)
    val r = run(cIdx, Vector(rejected))
    assertEquals(r.researchers.merges, Vector.empty)
    val u = r.researchers.unmergeable
    assertEquals(u.size, 1)
    assertEquals(
      u.head.reasonCodes,
      Vector(SharedIdMerge.ConflictCode, SharedIdMerge.RejectedDecisionCode)
    )
    assertEquals(SharedIdMerge.RejectedDecisionCode, "CLUSTER_CONFLICT_REJECTED_DECISION")
    assertEquals(
      u.head.causes,
      Vector(rejected.decisionId, ca.mention(1), cb.mention(1)).sorted,
      "the REJECTED decision ID and both of its sides"
    )
    assertEquals(u.head.clusters, Vector(ca.mention(1), cb.mention(1)).sorted)
    assertEquals(u.head.sharedIds.map(_.namespace), Vector("sr1:openalex"))
    // The pairwise decision is not rewritten, and the clusters stay apart.
    assertEquals(r.decisions, Vector(rejected))
    assertNotEquals(
      r.researchers.clusterIndex(ca.mention(1)),
      r.researchers.clusterIndex(cb.mention(1))
    )
  }

  test("G11-1 researcher: the REJECTED-blocked collision fails closed in resolveClusters") {
    val rejected = decision(cab, Pipeline.PathProbabilistic, Vector("T"), MatchOutcome.Rejected)
    val col = resolveFails(cIdx, Vector(rejected))
    assert(col.message.startsWith(CanonicalResearchers.CollisionPrefix), col.message)
    assert(col.message.contains(ResolveRun.UnmergeablePrefix), col.message)
    val u = col.diagnostic("clusterReport")("researchers")("unmergeable")
    assertEquals(u.arr.size, 1)
    assertEquals(
      u(0)("reasonCodes").arr.map(_.str).toVector,
      Vector(SharedIdMerge.ConflictCode, SharedIdMerge.RejectedDecisionCode)
    )
    assert(u(0)("causes").arr.map(_.str).contains(rejected.decisionId), u.toString)
  }

  test("G11-1 researcher: CONFLICT and REJECTED between the clusters report both codes") {
    val cc = solo("conf/cd/C", Au("V. Xu", openAlexA = Some("A200")))
    val ix = index(Seq(ca, cb, cc), Seq(cab, mm(cb.mention(1), cc.mention(1))))
    val rejected = decision(cab, Pipeline.PathProbabilistic, Vector("T"), MatchOutcome.Rejected)
    val conflict = decision(
      mm(cb.mention(1), cc.mention(1)),
      Pipeline.PathProbabilistic,
      Vector("T"),
      MatchOutcome.Conflict
    )
    val u = run(ix, Vector(rejected, conflict)).researchers.unmergeable
    assertEquals(u.size, 1)
    assertEquals(
      u.head.reasonCodes,
      Vector(
        SharedIdMerge.ConflictCode,
        SharedIdMerge.ConflictDecisionCode,
        SharedIdMerge.RejectedDecisionCode
      )
    )
    assert(
      u.head.causes.contains(rejected.decisionId) && u.head.causes.contains(conflict.decisionId)
    )
  }

  test("G11-1 control: UNRESOLVED or ACCEPTED decisions between the clusters do not block") {
    val unresolved =
      decision(cab, Pipeline.PathProbabilistic, Vector("T"), MatchOutcome.Unresolved)
    val r = run(cIdx, Vector(unresolved))
    assertEquals(r.researchers.unmergeable, Vector.empty)
    assertEquals(r.researchers.merges.size, 1)
    assertEquals(run(cIdx, Vector.empty).researchers.merges.size, 1, "no decision at all")
  }

  test("G11-1 work: a REJECTED work decision between the clusters blocks the shared-ID merge") {
    val x = doiPaper("conf/rj/WX", Some("10.1000/rj"), "10.1000/rj", None)
    val y = doiPaper("conf/rj/WY", Some("10.1000/rj"), "10.1000/rj", None)
    val link = ww(x.sw, y.sw)
    val ix = index(Seq(x, y), Seq(link))
    val rejected = decision(link, Pipeline.PathProbabilistic, Vector("T"), MatchOutcome.Rejected)
    val r = run(ix, Vector(rejected))
    assertEquals(r.works.merges, Vector.empty)
    val u = r.works.unmergeable
    assertEquals(u.size, 1)
    assertEquals(
      u.head.reasonCodes,
      Vector(SharedIdMerge.ConflictCode, SharedIdMerge.RejectedDecisionCode)
    )
    assertEquals(u.head.clusters, Vector(x.sw, y.sw).sorted)
    assertEquals(u.head.causes, Vector(rejected.decisionId, x.sw, y.sw).sorted)
    assertEquals(r.decisions, Vector(rejected), "the REJECTED decision is not rewritten")
    // Control: without the REJECTED decision the two clusters merge.
    assertEquals(run(ix, Vector.empty).works.merges.size, 1)
  }

  test("MAJOR-1 work: a CONFLICT work decision between the clusters blocks the merge") {
    val x = doiPaper("conf/cd/WX", Some("10.1000/cd"), "10.1000/cd", None)
    val y = doiPaper("conf/cd/WY", Some("10.1000/cd"), "10.1000/cd", None)
    val link = ww(x.sw, y.sw)
    val ix = index(Seq(x, y), Seq(link))
    val conflict = decision(link, Pipeline.PathProbabilistic, Vector("T"), MatchOutcome.Conflict)
    val r = run(ix, Vector(conflict))
    assertEquals(r.works.merges, Vector.empty)
    val u = r.works.unmergeable
    assertEquals(u.size, 1)
    assertEquals(
      u.head.reasonCodes,
      Vector(SharedIdMerge.ConflictCode, SharedIdMerge.ConflictDecisionCode)
    )
    assertEquals(u.head.clusters, Vector(x.sw, y.sw).sorted)
    // Without the CONFLICT decision the two clusters merge.
    assertEquals(run(ix, Vector.empty).works.merges.size, 1)
  }

  // --- MINOR-2: transitive components ---------------------------------------------------------

  private def chain(xArxiv: Option[String], wArxiv: Option[String]) = {
    val x = doiPaper("conf/tc/X", Some("10.1000/t1"), "10.1000/t1", xArxiv)
    val y = doiPaper("conf/tc/Y", Some("10.1000/t1"), "10.1000/t1", None)
    val z = doiPaper("conf/tc/Z", Some("10.1000/t2"), "10.1000/t2", None)
    val w = doiPaper("conf/tc/W", Some("10.1000/t2"), "10.1000/t2", wArxiv)
    val yz = ww(y.sw, z.sw)
    val ix = index(Seq(x, y, z, w), Seq(yz))
    val d = decision(yz, Pipeline.PathProbabilistic, Vector("T"))
    (Vector(x, y, z, w), ix, d)
  }

  test("MINOR-2: three work clusters joined through two shared IDs merge as one component") {
    val (ps, ix, d) = chain(None, None)
    val r = run(ix, Vector(d))
    assertEquals(r.works.applied, Vector(d.decisionId), "{y, z} is one cluster")
    assertEquals(r.works.clusters, Vector(ps.map(_.sw).sorted))
    val m = r.works.merges
    assertEquals(m.size, 1)
    assertEquals(m.head.clusters.size, 3)
    assertEquals(m.head.size, 4)
    assertEquals(m.head.sharedIds.map(_.id), Vector(ps(0).work.workId, ps(3).work.workId).sorted)
    assertEquals(r.works.unmergeable, Vector.empty)
  }

  test("MINOR-2: a component whose 2-cluster subset passes but whole fails is refused whole") {
    val (ps, ix, d) = chain(Some("2101.00011"), Some("2101.00012"))
    val r = run(ix, Vector(d))
    assertEquals(r.works.merges, Vector.empty, "no partial merge")
    assertEquals(r.works.clusters.size, 3, "x, {y, z}, w stay apart")
    val u = r.works.unmergeable
    assertEquals(u.size, 1, u.toString)
    assertEquals(
      u.head.reasonCodes,
      Vector(SharedIdMerge.ConflictCode, "CLUSTER_CONFLICT", "CLUSTER_CONFLICT_ARXIV")
    )
    assertEquals(u.head.clusters.size, 3)
    // The 2-cluster subset x + {y, z} alone would pass: drop w and it merges.
    val sub = index(ps.take(3), Seq(ww(ps(1).sw, ps(2).sw)))
    assertEquals(run(sub, Vector(d)).works.merges.size, 1)
  }

  test("MINOR-2: a researcher group of three clusters merges as one") {
    val ps =
      Vector("A", "B", "C").map(k => solo(s"conf/r3/$k", Au("Wu Yi", openAlexA = Some("A300"))))
    val r = run(index(ps, Seq.empty), Vector.empty)
    val m = r.researchers.merges
    assertEquals(m.size, 1)
    assertEquals(m.head.clusters, ps.map(_.mention(1)).sorted)
    assertEquals(m.head.size, 3)
    assertEquals(r.researchers.unmergeable, Vector.empty)
  }

  // --- MINOR-3: every carrier must verify the shared ID ----------------------------------------

  test("MINOR-3: a w1:doi:X carried by a record without DOI X is unverified") {
    val x = doiPaper("conf/ec/X", Some("10.1000/ec"), "10.1000/ec", None)
    val y = doiPaper("conf/ec/Y", None, "10.1000/ec", None)
    val ix = index(Seq(x, y), Seq.empty)
    assertEquals(y.work.workId, x.work.workId)
    assert(!SharedIdMerge.verifiedWorkId(ix, y.sw, y.work.workId, Set.empty))
    val r = run(ix, Vector.empty)
    assertEquals(r.works.merges, Vector.empty)
    assertEquals(
      r.works.unmergeable.map(_.reasonCodes),
      Vector(Vector(SharedIdMerge.UnverifiedCode))
    )
    assertEquals(r.works.unmergeable.head.sharedIds.map(_.namespace), Vector("w1:doi"))
  }

  // --- NIT-4: explicit fail-closed check ------------------------------------------------------

  test("NIT-4: unmergeableMessage is None without and Some with an unmergeable entry") {
    val r = run(cIdx, Vector.empty)
    assertEquals(ResolveRun.unmergeableMessage(r), None)
    val u = ClusterUnmergeable(
      Vector(SharedId("sr1:openalex", "x")),
      Vector("a", "b"),
      Vector(SharedIdMerge.UnverifiedCode),
      Vector.empty
    )
    val bad = r.copy(works = r.works.copy(unmergeable = Vector(u)))
    val msg = ResolveRun.unmergeableMessage(bad)
    assert(msg.exists(_.startsWith(ResolveRun.UnmergeablePrefix)), msg.toString)
    assert(msg.exists(_.contains("1 work and 0 researcher")), msg.toString)
  }
}
