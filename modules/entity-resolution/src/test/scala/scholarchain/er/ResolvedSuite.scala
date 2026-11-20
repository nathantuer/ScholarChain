package scholarchain.er

import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.cluster.{
  ClusterMember,
  ClusterPolicy,
  Clusters,
  SharedId,
  SharedIdMerge,
  WorkSlot
}
import scholarchain.er.decision.{DecisionContext, ExactDecisions, Pipeline}
import scholarchain.er.exact.EntityLevel
import scholarchain.er.resolve.{Authorships, ClusterReport, ReferenceCheck, ResolvedWorks}
import scholarchain.er.scoring.ScoringPolicy

/**
 * ER-C2: resolved works, authorships, the F9 reference check, the O12 link-unchecked rewrite and
 * the R-ER-C1-2 carry-overs (ER.md section 13). Synthetic data only.
 */
class ResolvedSuite extends munit.FunSuite {

  private val Ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
  private val Prob = Pipeline.PathProbabilistic

  private def accepted(
      c: MatchCandidate,
      confidence: Double,
      rules: Vector[String] = Vector(Prob)
  ): MatchDecision =
    Fixtures.right(
      ExactDecisions.buildRecord(
        c,
        ExactDecisions.DecisionSpec(
          MatchOutcome.Accepted,
          Map.empty,
          rules,
          Vector("TEST_ACCEPT"),
          confidence,
          ScoringPolicy.V1.version,
          Vector.empty
        ),
        Ctx
      )
    )

  private val a = paper("conf/r/A24", team(Jane), title = "Resolved Alpha Study")
  private val b = paper("conf/r/B24", team(Jane), title = "Resolved Beta Study")
  private val c = paper("conf/r/C24", Vector(Au("Zed Quo")), title = "Resolved Gamma Study")
  private val ab = mm(a.mention(1), b.mention(1))
  private val dAB = accepted(ab, 0.99)
  private val idx = index(Seq(a, b, c), Seq(ab))

  private def resolved(
      ix: scholarchain.er.input.CuratedIndex = idx,
      ds: Vector[MatchDecision] = Vector(dAB)
  ): ResolveRun.Resolved =
    ResolveRun.resolveClusters(ResolveRun.Resolution(ix, NoConflicts, ds), Ctx) match {
      case Right(r) => r
      case Left(e) => fail(s"cluster stage failed: $e")
    }

  // --- w1 representative ----------------------------------------------------------------------

  test("w1 precedence: doi before arxiv before dblp before openalex before wf1") {
    val ids = Vector(
      "wf1:00",
      "w1:openalex:W1",
      "w1:dblp:conf/x/A",
      "w1:arxiv:2101.00001",
      "w1:doi:10.1000/x"
    )
    assertEquals(ResolvedWorks.representative(ids), Some("w1:doi:10.1000/x"))
    assertEquals(ResolvedWorks.representative(ids.take(4)), Some("w1:arxiv:2101.00001"))
    assertEquals(ResolvedWorks.representative(ids.take(3)), Some("w1:dblp:conf/x/A"))
    assertEquals(ResolvedWorks.representative(ids.take(2)), Some("w1:openalex:W1"))
    assertEquals(ResolvedWorks.representative(ids.take(1)), Some("wf1:00"))
    assertEquals(ResolvedWorks.representative(Vector.empty), None)
  }

  test("w1 representative ties are broken byte-wise and do not depend on input order") {
    val ids = Vector("w1:doi:10.1000/b", "w1:doi:10.1000/a", "w1:dblp:conf/x/A")
    assertEquals(ResolvedWorks.representative(ids), Some("w1:doi:10.1000/a"))
    assertEquals(ResolvedWorks.representative(ids.reverse), Some("w1:doi:10.1000/a"))
    assertEquals(ResolvedWorks.Precedence, Vector("doi", "arxiv", "dblp", "openalex"))
  }

  test("resolved works: one record per sw1, one representative per cluster, schema-valid") {
    val wab = ww(a.sw, b.sw)
    val ix = index(Seq(a, b, c), Seq(ab, wab))
    val r = resolved(ix, Vector(dAB, accepted(wab, 0.99)))
    assertEquals(r.works.map(_.sourceWorkId).toSet, Set(a.sw, b.sw, c.sw))
    val byId = r.works.map(w => w.sourceWorkId -> w).toMap
    assertEquals(byId(a.sw).resolvedWorkId, byId(b.sw).resolvedWorkId)
    assertEquals(
      byId(a.sw).resolvedWorkId,
      ResolvedWorks.representative(Vector(a.work.workId, b.work.workId)).get
    )
    assertEquals(byId(c.sw).resolvedWorkId, c.work.workId)
    assertEquals(byId(a.sw).matchDecisionIds.size, 1)
    r.works.foreach(w => assertEquals(ResolvedWorks.errors(w), Vector.empty))
  }

  test("resolved-work schema check rejects a malformed record") {
    val w = resolved().works.head
    assert(ResolvedWorks.errors(w.copy(sourceWorkId = "x")).nonEmpty)
    assert(ResolvedWorks.errors(w.copy(resolvedWorkId = "sw1:abc")).nonEmpty)
    assert(ResolvedWorks.errors(w.copy(clusterSourceWorkIds = Vector.empty)).nonEmpty)
    assert(ResolvedWorks.errors(w.copy(policyVersion = "other")).nonEmpty)
  }

  // --- authorships ----------------------------------------------------------------------------

  test("authorships: one per mention, valid, citing the linking decision; singletons cite none") {
    val r = resolved()
    val mentions = idx.bibliography.mentions.keySet
    assertEquals(r.unplaced, Vector.empty)
    assertEquals(r.authorships.map(_.mentionId).toSet, mentions)
    assertEquals(r.authorships.size, mentions.size)
    r.authorships.foreach(x => assert(Validation.validate(x).isRight, x.authorshipId))
    val jane = r.authorships.filter(x => x.mentionId == a.mention(1) || x.mentionId == b.mention(1))
    assert(jane.forall(_.matchDecisionId.contains(dAB.decisionId)))
    assert(jane.forall(_.confidence == dAB.confidence))
    assertEquals(jane.map(_.researcherId).distinct.size, 1)
    val solo = r.authorships.find(_.mentionId == c.mention(1)).get
    assertEquals(solo.matchDecisionId, None)
    assertEquals(solo.confidence, Authorships.SingletonConfidence)
    assertEquals(solo.workId, c.work.workId)
  }

  test("every output record passes the core validator and the F9 check") {
    val r = resolved()
    r.researchers.foreach(x => assert(Validation.validate(x).isRight))
    r.clusters.decisions.foreach(x => assert(Validation.validate(x).isRight))
    assert(r.authorships.nonEmpty)
    r.authorships.foreach(x => assert(Validation.validate(x).isRight, x.authorshipId))
    r.works.foreach(w => assertEquals(ResolvedWorks.errors(w), Vector.empty))
    assertEquals(
      ReferenceCheck.all(
        r.clusters.decisions,
        r.researchers,
        r.works,
        r.authorships,
        ReferenceCheck.mentionWorks(idx, r.authorships)
      ),
      Vector.empty
    )
  }

  // --- F9 -------------------------------------------------------------------------------------

  /** F9 of `as`, with each mention's own source work read from `ix` (MINOR-B). */
  private def f9(
      r: ResolveRun.Resolved,
      as: Vector[AuthorshipRecord],
      ix: scholarchain.er.input.CuratedIndex = idx3
  ): Vector[String] =
    ReferenceCheck.all(
      r.clusters.decisions,
      r.researchers,
      r.works,
      as,
      ReferenceCheck.mentionWorks(ix, as)
    )

  test("F9: an authorship citing a decision that does not concern its mention is rejected") {
    val other = mm(a.mention(2), b.mention(2))
    val dOther = accepted(other, 0.2).copy(decision = MatchOutcome.Rejected)
    val r = resolved(index(Seq(a, b, c), Seq(ab, other)), Vector(dAB, dOther))
    val solo = r.authorships.find(_.mentionId == c.mention(1)).get
    val bad = solo.copy(matchDecisionId = Some(dOther.decisionId))
    val errs = f9(r, Vector(bad))
    assert(errs.exists(_.contains("does not concern it")), errs.toString)
  }

  test("F9: an authorship citing a decision that is not in the run is rejected") {
    val r = resolved()
    val missing = "md1:" + "0" * 64
    val bad = r.authorships.head.copy(matchDecisionId = Some(missing))
    assert(f9(r, Vector(bad)).exists(_.contains("not a decision of this run")))
  }

  test("F9: an authorship whose researcher or work is not produced in the run is rejected") {
    val r = resolved()
    val x = r.authorships.head
    val noResearcher = x.copy(researcherId = "r1:orcid:0000-0002-1825-0097")
    assert(f9(r, Vector(noResearcher)).exists(_.contains("is not produced in this run")))
    // NIT-D (review R-ER-C2-2): an unproduced work ID is caught by the own-sw1 check.
    val noWork = x.copy(workId = "w1:doi:10.9999/absent")
    assert(
      f9(r, Vector(noWork)).exists(
        _.contains("work w1:doi:10.9999/absent is not the resolvedWorkId")
      )
    )
    val otherResearcher = r.researchers.find(!_.mentionIds.contains(x.mentionId)).get
    val wrongMember = x.copy(researcherId = otherResearcher.researcherId)
    assert(f9(r, Vector(wrongMember)).exists(_.contains("is not a member of")))
  }

  test("F9: a researcher or resolved work citing an unrelated decision is rejected") {
    val r = resolved()
    val ds = r.clusters.decisions.map(d => d.decisionId -> d).toMap
    val solo = r.researchers.find(_.mentionIds == Vector(c.mention(1))).get
    val bad = solo.copy(provenance =
      solo.provenance.copy(sourceRecordIds = solo.provenance.sourceRecordIds :+ dAB.decisionId)
    )
    assert(ReferenceCheck.researcherErrors(bad, ds).exists(_.contains("does not concern it")))
    val w = r.works.find(_.sourceWorkId == c.sw).get
    val badW = w.copy(matchDecisionIds = Vector(dAB.decisionId))
    assert(ReferenceCheck.workErrors(badW, ds).exists(_.contains("does not concern it")))
  }

  // --- R-ER-C2 MAJOR-1: decision-level F9 (O13 P4) --------------------------------------------

  private val la = paper("conf/f/A24", Vector(Au("Ann Lee")), title = "F9 Paper One")
  private val lb = paper("conf/f/B24", Vector(Au("Ann Lee")), title = "F9 Paper Two")
  private val lc = paper("conf/f/C24", Vector(Au("Bo Chan")), title = "F9 Paper Three")
  private val ld = paper("conf/f/D24", Vector(Au("Bo Chan")), title = "F9 Paper Four")
  private val linkAB = ww(la.sw, lb.sw)
  private val linkCD = ww(lc.sw, ld.sw)
  private val menAB = mm(la.mention(1), lb.mention(1))
  private val f9Idx = index(Seq(la, lb, lc, ld), Seq(linkAB, linkCD, menAB))

  private def citing(cand: MatchCandidate, md: String): MatchDecision = {
    val d = accepted(cand, 0.96, Vector(Prob, Pipeline.Rules.MentionAccept))
    d.copy(provenance = d.provenance.copy(sourceRecordIds = d.provenance.sourceRecordIds :+ md))
  }

  test("decision F9 (MAJOR-1): a DB-M1 decision citing its own work link passes, in both files") {
    val dLink = accepted(linkAB, 0.99)
    val ds = Vector(dLink, citing(menAB, dLink.decisionId))
    val cr = Fixtures.right(Clusters.run(f9Idx, NoConflicts, ds))
    assertEquals(
      ReferenceCheck.decisionErrors("match-decisions", ds, f9Idx, cr.works),
      Vector.empty
    )
    assertEquals(
      ReferenceCheck.decisionErrors("resolved-decisions", cr.decisions, f9Idx, cr.works),
      Vector.empty
    )
    val r = resolved(f9Idx, ds)
    assertEquals(r.clusters.researchers.applied.size, 1, "the DB-M1 decision is an edge")
  }

  test("decision F9 (MAJOR-1): a cited md1 not in the run fails, and fails resolveClusters") {
    val missing = "md1:" + "0" * 64
    val ds = Vector(accepted(linkAB, 0.99), citing(menAB, missing))
    val cr = Fixtures.right(Clusters.run(f9Idx, NoConflicts, ds))
    val errs = ReferenceCheck.decisionErrors("match-decisions", ds, f9Idx, cr.works)
    assert(errs.exists(_.contains("which is not a decision of this run")), errs.toString)
    ResolveRun.resolveClusters(ResolveRun.Resolution(f9Idx, NoConflicts, ds), Ctx) match {
      case Left(Left(m)) => assert(m.contains("F9 decision reference errors"), m)
      case other => fail(s"expected an F9 failure, got $other")
    }
  }

  test("decision F9 (MAJOR-1): a cited md1 between unrelated works fails, and fails the stage") {
    val dOther = accepted(linkCD, 0.99)
    val ds = Vector(accepted(linkAB, 0.99), dOther, citing(menAB, dOther.decisionId))
    val cr = Fixtures.right(Clusters.run(f9Idx, NoConflicts, ds))
    val errs = ReferenceCheck.decisionErrors("resolved-decisions", cr.decisions, f9Idx, cr.works)
    assert(errs.exists(_.contains("does not concern it")), errs.toString)
    assert(errs.forall(_.startsWith("resolved-decisions ")), errs.toString)
    ResolveRun.resolveClusters(ResolveRun.Resolution(f9Idx, NoConflicts, ds), Ctx) match {
      case Left(Left(m)) => assert(m.contains("does not concern it"), m)
      case other => fail(s"expected an F9 failure, got $other")
    }
  }

  test(
    "decision F9 (MAJOR-1): a link whose side is a member of the mention's work cluster passes"
  ) {
    // Work clusters {la, lc} and {lb, ld}: a link lc-ld concerns the mentions of la and lb.
    val lac = ww(la.sw, lc.sw)
    val lbd = ww(lb.sw, ld.sw)
    val ix = index(Seq(la, lb, lc, ld), Seq(linkCD, menAB, lac, lbd))
    val (dAC, dBD, dCD) = (accepted(lac, 0.98), accepted(lbd, 0.98), accepted(linkCD, 0.99))
    val cr = Fixtures.right(Clusters.run(ix, NoConflicts, Vector(dAC, dBD)))
    assertEquals(cr.works.clusters.map(_.size), Vector(2, 2))
    val viaCluster = citing(menAB, dCD.decisionId)
    val ds = Vector(dAC, dBD, dCD, viaCluster)
    assertEquals(ReferenceCheck.decisionErrors("x", ds, ix, cr.works), Vector.empty)
    // The same citation against singleton work clusters does not concern the decision.
    val single = Fixtures.right(Clusters.run(ix, NoConflicts, Vector.empty))
    assert(
      ReferenceCheck
        .decisionErrors("x", ds, ix, single.works)
        .exists(_.contains("does not concern"))
    )
  }

  // --- R-ER-C2 MINOR-1: authorship F9 (O13 P4) -------------------------------------------------

  private val d3 = paper("conf/r/D24", team(Jane), title = "Resolved Delta Study")
  private val bd = mm(b.mention(1), d3.mention(1))
  private val dBD = accepted(bd, 0.98)
  private val ac = mm(a.mention(1), c.mention(1))
  private val dACrej = accepted(ac, 0.1).copy(decision = MatchOutcome.Rejected)
  private val idx3 = index(Seq(a, b, c, d3), Seq(ab, bd, ac))
  private def resolved3: ResolveRun.Resolved = resolved(idx3, Vector(dAB, dBD, dACrej))

  private def jane(r: ResolveRun.Resolved, m: String): AuthorshipRecord =
    r.authorships.find(_.mentionId == m).get

  test("authorship F9 (MINOR-1): the valid three-member cluster passes") {
    val r = resolved3
    assertEquals(f9(r, r.authorships), Vector.empty)
  }

  test("authorship F9 (MINOR-1): a matchDecisionId that is not ACCEPTED is rejected") {
    val r = resolved3
    val bad = jane(r, a.mention(1)).copy(matchDecisionId = Some(dACrej.decisionId))
    assert(f9(r, Vector(bad)).exists(_.contains("is REJECTED, not ACCEPTED")), f9(r, Vector(bad)))
  }

  test("authorship F9 (MINOR-1): an ACCEPTED matchDecisionId without the mention as a side") {
    val r = resolved3
    val x = jane(r, a.mention(1))
    val bad = x.copy(matchDecisionId = Some(dBD.decisionId))
    val errs = f9(r, Vector(bad))
    assert(errs.exists(_.contains(s"does not have ${a.mention(1)} as a side")), errs.toString)
  }

  test("authorship F9 (MINOR-1): a workId other than its own sw1's resolvedWorkId is rejected") {
    val r = resolved3
    val x = jane(r, a.mention(1))
    val otherWork = r.works.find(_.sourceWorkId == b.sw).get.resolvedWorkId
    val errs = f9(r, Vector(x.copy(workId = otherWork)))
    assert(errs.exists(_.contains("is not the resolvedWorkId")), errs.toString)
    assert(!errs.exists(_.contains("is not produced in this run")), "the other work is produced")
  }

  test("authorship F9 (MINOR-1): no sw1, two sw1 and an unknown sw1 are rejected") {
    val r = resolved3
    val x = jane(r, a.mention(1))
    def withIds(ids: Vector[String]) =
      x.copy(provenance = x.provenance.copy(sourceRecordIds = ids))
    val noSw = withIds(x.provenance.sourceRecordIds.filterNot(_.startsWith("sw1:")))
    assert(f9(r, Vector(noSw)).exists(_.contains("cites 0 source works")))
    val twoSw = withIds(x.provenance.sourceRecordIds :+ b.sw)
    assert(f9(r, Vector(twoSw)).exists(_.contains("cites 2 source works")))
    val absent = Fixtures.sourceWork("conf/r/Absent24")
    val unknown =
      withIds(x.provenance.sourceRecordIds.map(s => if (s.startsWith("sw1:")) absent else s))
    assert(f9(r, Vector(unknown)).exists(_.contains(s"source work $absent is not produced")))
  }

  test("authorship F9 (MINOR-1): a provenance md1 without the mention as a side is rejected") {
    val r = resolved3
    val x = jane(r, a.mention(1))
    val bad = x.copy(provenance =
      x.provenance.copy(sourceRecordIds = x.provenance.sourceRecordIds :+ dBD.decisionId)
    )
    assert(f9(r, Vector(bad)).exists(_.contains("does not concern it")))
  }

  // --- R-ER-C2-2 MINOR-B (O14): the cited sw1 is the mention's own source work -------------------

  test("authorship F9 (MINOR-B): a mention placed on another produced work is rejected") {
    val r = resolved3
    val x = jane(r, a.mention(1))
    assertEquals(f9(r, Vector(x)), Vector.empty)
    val other = r.works.find(_.sourceWorkId == c.sw).get
    // Another produced work, with a workId consistent with the sw1 it cites.
    val moved = x.copy(
      workId = other.resolvedWorkId,
      provenance = x.provenance.copy(sourceRecordIds =
        x.provenance.sourceRecordIds.map(s => if (s.startsWith("sw1:")) c.sw else s)
      )
    )
    val errs = f9(r, Vector(moved))
    assert(
      errs.exists(e =>
        e.contains(s"source work ${c.sw} is not the source work ${a.sw}") &&
          e.contains(a.mention(1))
      ),
      errs.toString
    )
    assert(!errs.exists(_.contains("is not the resolvedWorkId")), "the workId is consistent")
    assert(!errs.exists(_.contains("is not produced")), "the other work is produced")
  }

  test("authorship F9 (MINOR-B): a mention without a source work in the run is rejected") {
    val r = resolved3
    val x = jane(r, a.mention(1))
    val errs =
      ReferenceCheck.all(r.clusters.decisions, r.researchers, r.works, Vector(x), Map.empty)
    assert(errs.exists(_.contains(s"mention ${a.mention(1)} has no source work")), errs.toString)
    assertEquals(ReferenceCheck.mentionWorks(idx3, Vector(x)), Map(a.mention(1) -> a.sw))
  }

  // --- R-ER-C2 MINOR-4: linking decision in a cluster of three ----------------------------------

  test("linking decision in a cluster of 3: the first applied edge with the mention as a side") {
    val r = resolved3
    val members = Set(a.mention(1), b.mention(1), d3.mention(1))
    assert(r.clusters.researchers.clusters.exists(_.toSet == members))
    val applied = r.clusters.researchers.applied
    assertEquals(applied.toSet, Set(dAB.decisionId, dBD.decisionId))
    val links = Authorships.linkingDecisions(r.clusters)
    // b1 is a side of both edges: it takes the first applied one.
    assertEquals(links(b.mention(1)).decisionId, applied.head)
    assertEquals(links(a.mention(1)).decisionId, dAB.decisionId)
    assertEquals(links(d3.mention(1)).decisionId, dBD.decisionId)
    assertEquals(jane(r, b.mention(1)).matchDecisionId, Some(applied.head))
    assertEquals(jane(r, d3.mention(1)).confidence, dBD.confidence)
  }

  // --- R-ER-C2 MINOR-4: merged researcher and work clusters end to end -----------------------

  test("merged clusters: representative work ID on authorships and a cluster-stage rewrite") {
    val aOA =
      paper("W900", team(Jane), title = "Resolved Alpha Study", source = SourceType.OpenAlex)
    val wl = ww(a.sw, aOA.sw)
    val sameWork = mm(a.mention(2), b.mention(1))
    val ix = index(Seq(a, b, c, aOA), Seq(ab, wl, sameWork))
    val dSame = accepted(sameWork, 0.97)
    val r = resolved(ix, Vector(dAB, accepted(wl, 0.99), dSame))
    assertNotEquals(a.work.workId, aOA.work.workId)
    val rep = ResolvedWorks.representative(Vector(a.work.workId, aOA.work.workId)).get
    assertEquals(rep, a.work.workId, "dblp ranks before openalex")
    val merged = r.works.filter(_.clusterSourceWorkIds.size == 2)
    assertEquals(merged.map(_.recordWorkId).toSet, Set(a.work.workId, aOA.work.workId))
    assert(merged.forall(_.resolvedWorkId == rep))
    val onMerged = r.authorships.filter(x =>
      a.work.authors.map(_.mentionId).contains(x.mentionId) ||
        aOA.work.authors.map(_.mentionId).contains(x.mentionId)
    )
    assertEquals(onMerged.size, 6)
    assert(onMerged.forall(_.workId == rep), onMerged.map(_.workId).toString)
    // One of the two researcher edges into b1's cluster puts a1 and a2 (same work, different
    // positions) together, so the cluster stage refuses it and rewrites it to CONFLICT.
    val conflicts = r.clusters.decisions.filter(_.decision == MatchOutcome.Conflict)
    assertEquals(conflicts.size, 1)
    assert(conflicts.head.rulesFired.contains(ClusterPolicy.ConflictRule))
    assert(Set(dAB.decisionId, dSame.decisionId).contains(conflicts.head.decisionId))
    val sizes = r.clusters.researchers.clusters.map(_.size)
    assert(sizes.max >= 2, sizes.toString)
    assertEquals(f9(r, r.authorships, ix), Vector.empty)
  }

  // --- R-ER-C2 NIT-2, NIT-3, NIT-4 --------------------------------------------------------------

  test("NIT-2: ResolvedWorks.errors rejects a bad record work ID, md1 list and singleton md1") {
    val w = resolved().works.head
    assert(ResolvedWorks.errors(w.copy(recordWorkId = "")).nonEmpty)
    assert(ResolvedWorks.errors(w.copy(matchDecisionIds = Vector("x"))).nonEmpty)
    val md = "md1:" + "1" * 64
    assert(ResolvedWorks.errors(w.copy(matchDecisionIds = Vector(md, md))).nonEmpty)
    assert(
      ResolvedWorks
        .errors(
          w.copy(clusterSourceWorkIds = Vector(w.sourceWorkId), matchDecisionIds = Vector(md))
        )
        .exists(_.contains("a singleton cites decisions"))
    )
    assert(
      ResolvedWorks.errors(w.copy(clusterSourceWorkIds = Vector(w.sourceWorkId, "x"))).nonEmpty
    )
  }

  test("NIT-3: a duplicate authorship ID fails instead of being dropped") {
    val as = resolved().authorships
    assertEquals(Authorships.dedupe(as.reverse), Right(as))
    val dup = Authorships.dedupe(as :+ as.head)
    assert(dup.left.exists(_.contains("duplicate authorship IDs")), dup.toString)
  }

  test("NIT-4: authorship upstreamSnapshots are sorted by source type, then snapshot") {
    resolved3.authorships.foreach { x =>
      val ups = x.provenance.upstreamSnapshots
      assertEquals(ups, ups.sortBy(s => (s.sourceType.wire, s.snapshot)))
    }
  }

  // --- R-ER-C2 MAJOR-3: resolvedWorkId collisions (O13 P3) ------------------------------------

  test("a resolvedWorkId issued to two work clusters fails with a work collision diagnostic") {
    val y0 = paper("conf/w/Y24", Vector(Au("Lu Wen")), title = "Collide Y")
    val x = paper("conf/w/X24", Vector(Au("Mo Tan")), title = "Collide X")
    // y's record carries x's work ID (as a Hadoop stage could), but no link joins them.
    val y = y0.copy(work = y0.work.copy(workId = x.work.workId))
    val ix = index(Seq(x, y), Seq.empty)
    ResolveRun.resolveClusters(ResolveRun.Resolution(ix, NoConflicts, Vector.empty), Ctx) match {
      case Left(Right(col)) =>
        assert(col.message.startsWith("RESOLVED_WORK_ID_COLLISION_UNMERGEABLE:"), col.message)
        assert(!col.message.contains("RESEARCHER_ID_COLLISION"), col.message)
        val wc = col.diagnostic("workCollisions")
        assertEquals(wc("collisionCount").num, 1.0)
        assertEquals(wc("clustersInvolved").num, 2.0)
        assertEquals(wc("collisions")(0)("resolvedWorkId").str, x.work.workId)
        assertEquals(col.diagnostic("diagnostic")("collisionCount").num, 0.0)
        assertEquals(col.diagnostic("clusterReport")("authorships"), ujson.Null)
        assertEquals(col.diagnostic("clusterReport")("mentionsWithoutWork"), ujson.Null)
        assertEquals(col.diagnostic("clusterReport")("resolvedWorks").num, 2.0)
      case other => fail(s"expected a work collision, got $other")
    }
    assertEquals(ResolvedWorks.collisionsOf(resolved().works), Map.empty)
  }

  // --- R-ER-C2-2 Q1 (O14): record work ID collisions ---------------------------------------------

  test("O14 Q1: a record work ID in two work clusters fails even when representatives differ") {
    val x = paper("conf/q/X24", Vector(Au("Mo Tan")), title = "Record X")
    val z0 = paper("conf/q/Z24", Vector(Au("Lu Wen")), title = "Record Z")
    val doi = Fixtures.right(
      scholarchain.core.ids.StableIds.work(scholarchain.core.ids.Namespace.Doi, "10.1000/qz")
    )
    // z ranks first (DOI), so cluster {x, z} is represented by z's ID; y alone carries x's ID.
    val z = z0.copy(work = z0.work.copy(workId = doi))
    val y0 = paper("conf/q/Y24", Vector(Au("Ra Ng")), title = "Record Y")
    val y = y0.copy(work = y0.work.copy(workId = x.work.workId))
    val xz = ww(x.sw, z.sw)
    val ix = index(Seq(x, y, z), Seq(xz))
    val res = ResolveRun.Resolution(ix, NoConflicts, Vector(accepted(xz, 0.99)))
    ResolveRun.resolveClusters(res, Ctx) match {
      case Left(Right(col)) =>
        assert(col.message.startsWith("RECORD_WORK_ID_COLLISION_UNMERGEABLE:"), col.message)
        assert(!col.message.contains("RESOLVED_WORK_ID_COLLISION"), col.message)
        assertEquals(col.diagnostic("workCollisions")("collisionCount").num, 0.0)
        val rc = col.diagnostic("recordWorkCollisions")
        assertEquals(rc("collisionCount").num, 1.0)
        assertEquals(rc("clustersInvolved").num, 2.0)
        val one = rc("collisions")(0)
        assertEquals(one("recordWorkId").str, x.work.workId)
        assertEquals(
          one("clusters").arr.map(_("resolvedWorkId").str).toSet,
          Set(doi, x.work.workId)
        )
        assertEquals(
          one("clusters").arr.flatMap(_("carriedBy").arr.map(_.str)).toSet,
          Set(x.sw, y.sw)
        )
      case other => fail(s"expected a record work ID collision, got $other")
    }
    assertEquals(ResolvedWorks.recordCollisionsOf(resolved().works), Map.empty)
  }

  test("O14 Q1: a shared representative is reported as both a resolved and a record collision") {
    val y0 = paper("conf/w/Y24", Vector(Au("Lu Wen")), title = "Collide Y")
    val x = paper("conf/w/X24", Vector(Au("Mo Tan")), title = "Collide X")
    val y = y0.copy(work = y0.work.copy(workId = x.work.workId))
    val ix = index(Seq(x, y), Seq.empty)
    ResolveRun.resolveClusters(ResolveRun.Resolution(ix, NoConflicts, Vector.empty), Ctx) match {
      case Left(Right(col)) =>
        val parts = col.message.split("; ").toVector
        // ER-F1R NIT-4: the explicit fail-closed part for the unmergeable shared ID comes last.
        assertEquals(parts.size, 3, col.message)
        assert(parts(0).startsWith("RESOLVED_WORK_ID_COLLISION_UNMERGEABLE:"), col.message)
        assert(parts(1).startsWith("RECORD_WORK_ID_COLLISION_UNMERGEABLE:"), col.message)
        assert(parts(2).startsWith(ResolveRun.UnmergeablePrefix), col.message)
        assertEquals(col.diagnostic("recordWorkCollisions")("collisionCount").num, 1.0)
      case other => fail(s"expected a work collision, got $other")
    }
  }

  // --- O12 link-unchecked and O11 link-refused, listed in ClusterResult -----------------------

  test("DB-M1 citing a link outside the universe becomes UNRESOLVED; refused links listed") {
    val wa = paper("conf/l/A24", Vector(Au("Ann Lee")), title = "Link Paper One")
    val wb = paper("conf/l/B24", Vector(Au("Ann Lee")), title = "Link Paper Two")
    val wc = paper("conf/l/C24", Vector(Au("Ann Lee")), title = "Link Paper Three")
    val absent = paper("conf/l/Absent24", Vector(Au("Ann Lee")), title = "Link Paper Absent")
    val occs = Vector(
      Fixtures.workOcc("conf/l/A24", "arxiv", "2101.00001"),
      Fixtures.workOcc("conf/l/C24", "arxiv", "2101.00002")
    )
    val lab = ww(wa.sw, wb.sw)
    val lbc = ww(wb.sw, wc.sw)
    val lout = ww(wa.sw, absent.sw)
    val mbc = mm(wb.mention(1), wc.mention(1))
    val mab = mm(wa.mention(1), wb.mention(1))
    val ix = index(Seq(wa, wb, wc), Seq(lab, lbc, lout, mbc, mab), occs)
    val dLab = accepted(lab, 0.99)
    val dLbc = accepted(lbc, 0.98)
    val dLout = accepted(lout, 0.97)
    def dbm1(cand: MatchCandidate, link: MatchDecision) = {
      val d = accepted(cand, 0.96, Vector(Prob, Pipeline.Rules.MentionAccept))
      d.copy(provenance =
        d.provenance.copy(sourceRecordIds = d.provenance.sourceRecordIds :+ link.decisionId)
      )
    }
    val refusedDbm1 = dbm1(mbc, dLbc)
    val uncheckedDbm1 = dbm1(mab, dLout)
    val out = Fixtures.right(
      Clusters.run(ix, NoConflicts, Vector(dLab, dLbc, dLout, refusedDbm1, uncheckedDbm1))
    )
    assertEquals(out.works.outsideUniverse, Vector(dLout.decisionId))
    assertEquals(out.researchers.linkRefused, Vector(refusedDbm1.decisionId))
    assertEquals(out.researchers.linkUnchecked, Vector(uncheckedDbm1.decisionId))
    val u = out.decisions.find(_.decisionId == uncheckedDbm1.decisionId).get
    assertEquals(u.decision, MatchOutcome.Unresolved)
    assertEquals(u.reasonCodes.head, ClusterPolicy.LinkUncheckedCode)
    assert(u.rulesFired.contains(ClusterPolicy.LinkUncheckedRule))
    assertEquals(u.rulesFired.last, ExactDecisions.StateCandidate)
    assert(u.provenance.sourceRecordIds.contains(dLout.decisionId))
    assert(Validation.validate(u).isRight)
    assertEquals(out.researchers.applied, Vector.empty, "neither DB-M1 decision is an edge")
  }

  // --- R-ER-C2-2 MINOR-C and NIT-C: decision F9 on realistic rewritten decisions --------------

  private def dbm1Citing(cand: MatchCandidate, link: MatchDecision): MatchDecision =
    citing(cand, link.decisionId)

  test("decision F9 (MINOR-C): a link-refused rewritten DB-M1 decision passes, in both files") {
    val wa = paper("conf/l/A24", Vector(Au("Ann Lee")), title = "Link Paper One")
    val wb = paper("conf/l/B24", Vector(Au("Ann Lee")), title = "Link Paper Two")
    val wc = paper("conf/l/C24", Vector(Au("Ann Lee")), title = "Link Paper Three")
    val occs = Vector(
      Fixtures.workOcc("conf/l/A24", "arxiv", "2101.00001"),
      Fixtures.workOcc("conf/l/C24", "arxiv", "2101.00002")
    )
    val (lab, lbc, mbc) = (ww(wa.sw, wb.sw), ww(wb.sw, wc.sw), mm(wb.mention(1), wc.mention(1)))
    val ix = index(Seq(wa, wb, wc), Seq(lab, lbc, mbc), occs)
    val dLbc = accepted(lbc, 0.98)
    val refused = dbm1Citing(mbc, dLbc)
    val ds = Vector(accepted(lab, 0.99), dLbc, refused)
    val cr = Fixtures.right(Clusters.run(ix, NoConflicts, ds))
    assertEquals(cr.researchers.linkRefused, Vector(refused.decisionId))
    val rewritten = cr.decisions.find(_.decisionId == refused.decisionId).get
    assertNotEquals(rewritten.decision, MatchOutcome.Accepted)
    assert(rewritten.provenance.sourceRecordIds.contains(dLbc.decisionId))
    assertEquals(ReferenceCheck.decisionErrors("match-decisions", ds, ix, cr.works), Vector.empty)
    assertEquals(
      ReferenceCheck.decisionErrors("resolved-decisions", cr.decisions, ix, cr.works),
      Vector.empty
    )
    val r = resolved(ix, ds)
    assertEquals(r.clusters.researchers.linkRefused, Vector(refused.decisionId))
  }

  test("decision F9 (MINOR-C): a link-unchecked DB-M1 on a mention outside the universe passes") {
    val wa = paper("conf/u/A24", Vector(Au("Ann Lee")), title = "Unchecked Paper One")
    // The absent paper's mention is loaded, its work is not: the work is outside the universe.
    val absent = paper("conf/u/Absent24", Vector(Au("Ann Lee")), title = "Unchecked Absent")
    val lout = ww(wa.sw, absent.sw)
    val mout = mm(wa.mention(1), absent.mention(1))
    val bib = scholarchain.er.input.Bibliography.build(
      absent.work.authors,
      Vector(wa.work),
      Vector(wa.team),
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Vector.empty
    )
    val ix = scholarchain.er.input.CuratedIndex.build(
      Vector(lout, mout),
      absent.work.authors,
      Vector(wa.work),
      Vector.empty,
      Vector.empty,
      bibliography = bib
    )
    assert(!ix.bibliography.works.contains(absent.sw))
    val dLout = accepted(lout, 0.97)
    val unchecked = dbm1Citing(mout, dLout)
    val ds = Vector(dLout, unchecked)
    val cr = Fixtures.right(Clusters.run(ix, NoConflicts, ds))
    assertEquals(cr.works.outsideUniverse, Vector(dLout.decisionId))
    assertEquals(cr.researchers.linkUnchecked, Vector(unchecked.decisionId))
    assertEquals(ReferenceCheck.decisionErrors("match-decisions", ds, ix, cr.works), Vector.empty)
    assertEquals(
      ReferenceCheck.decisionErrors("resolved-decisions", cr.decisions, ix, cr.works),
      Vector.empty
    )
    val r = resolved(ix, ds)
    assertEquals(r.clusters.researchers.linkUnchecked, Vector(unchecked.decisionId))
  }

  test("decision F9 (NIT-C): a cited link with both sides on one side of the decision fails") {
    // Work cluster {la, lb}; the decision is la1 / lc1, and the cited link la-lb lies wholly on
    // its source side.
    val menAC = mm(la.mention(1), lc.mention(1))
    val ix = index(Seq(la, lb, lc, ld), Seq(linkAB, menAC))
    val dLink = accepted(linkAB, 0.99)
    val ds = Vector(dLink, dbm1Citing(menAC, dLink))
    val cr = Fixtures.right(Clusters.run(ix, NoConflicts, ds))
    assert(cr.works.clusters.exists(_.toSet == Set(la.sw, lb.sw)), cr.works.clusters.toString)
    val errs = ReferenceCheck.decisionErrors("match-decisions", ds, ix, cr.works)
    assert(errs.exists(_.contains("does not concern it")), errs.toString)
    ResolveRun.resolveClusters(ResolveRun.Resolution(ix, NoConflicts, ds), Ctx) match {
      case Left(Left(m)) => assert(m.contains("F9 decision reference errors"), m)
      case other => fail(s"expected an F9 failure, got $other")
    }
  }

  test("differing copies of one decisionId are reported (N-NIT-5)") {
    val copy = dAB.copy(reasonCodes = Vector("TEST_ACCEPT", "TEST_OTHER"))
    val out = Fixtures.right(Clusters.run(idx, NoConflicts, Vector(dAB, copy, dAB)))
    assertEquals(out.differingCopies, Vector(dAB.decisionId))
    val same = Fixtures.right(Clusters.run(idx, NoConflicts, Vector(dAB, dAB)))
    assertEquals(same.differingCopies, Vector.empty)
  }

  // --- N-MINOR-3, N-NIT-3 ---------------------------------------------------------------------

  test("WorkSlot(k, None): an unknown position on a shared work is a co-author (N-MINOR-3)") {
    val (m1, m2) = (a.mention(1), b.mention(1))
    val d = accepted(mm(m1, m2), 0.99)
    def universe(p1: Option[Int], p2: Option[Int]) = Vector(
      ClusterMember(m1, Map.empty, Vector(WorkSlot("sw:shared", p1))),
      ClusterMember(m2, Map.empty, Vector(WorkSlot("sw:shared", p2)))
    )
    val unknown =
      Clusters.cluster(EntityLevel.Researcher, universe(None, Some(1)), Vector(d), Map.empty)
    assertEquals(unknown.applied, Vector.empty)
    assertEquals(
      unknown.refused.map(_.reasonCodes),
      Vector(Vector("CLUSTER_CONFLICT", "CLUSTER_CONFLICT_SAME_WORK"))
    )
    val both = Clusters.cluster(EntityLevel.Researcher, universe(None, None), Vector(d), Map.empty)
    assertEquals(both.applied, Vector.empty)
    val equal =
      Clusters.cluster(EntityLevel.Researcher, universe(Some(1), Some(1)), Vector(d), Map.empty)
    assertEquals(equal.applied, Vector(d.decisionId))
  }

  test("duplicate mention and work records give the same clusters and outputs (N-NIT-3)") {
    val dup = index(Seq(a, a, b, c, c), Seq(ab, ab))
    val r1 = resolved()
    val r2 = resolved(dup, Vector(dAB))
    assertEquals(r2.clusters.researchers.clusters, r1.clusters.researchers.clusters)
    assertEquals(r2.clusters.works.clusters, r1.clusters.works.clusters)
    assertEquals(
      r2.researchers.map(Json.canonicalLine(_)),
      r1.researchers.map(Json.canonicalLine(_))
    )
    assertEquals(
      r2.authorships.map(Json.canonicalLine(_)),
      r1.authorships.map(Json.canonicalLine(_))
    )
    val differing = paper("conf/r/A24", team(Jane), title = "Resolved Alpha Study Revised")
    val ix = index(Seq(a, differing, b, c), Seq(ab))
    assert(ix.bibliography.differingDuplicates.nonEmpty, "a differing copy is counted")
    assertEquals(ix.bibliography.works.size, 3)
  }

  // --- DP-5 collision -------------------------------------------------------------------------

  // ER-F1 (H21): a shared OpenAlex A ID without a conflict merges (it failed before DP-5 (b)).
  test("DP-5 (b): a shared OpenAlex A ID merges; the merge is in the cluster report") {
    val x = paper("conf/d/X24", Vector(Au("Kim Park", openAlexA = Some("A100"))), title = "Dup X")
    val y = paper("conf/d/Y24", Vector(Au("Kim Park", openAlexA = Some("A100"))), title = "Dup Y")
    val ix = index(Seq(x, y), Seq.empty)
    val r = resolved(ix, Vector.empty)
    assertEquals(r.researchers.size, 1)
    assertEquals(r.researchers.head.mentionIds, Vector(x.mention(1), y.mention(1)).sorted)
    // A merged mention has no linking decision: confidence 1.0, no matchDecisionId.
    assert(r.authorships.forall(_.matchDecisionId.isEmpty), r.authorships.toString)
    val rep = ClusterReport.json(r.clusters, Vector.empty, 1, 2, 2, Vector.empty)
    val m = rep("researchers")("merges")
    assertEquals(m.arr.size, 1)
    assertEquals(m(0)("rule").str, SharedIdMerge.Rule)
    assertEquals(m(0)("sharedIds")(0)("namespace").str, "sr1:openalex")
    assertEquals(m(0)("sharedIds")(0)("id").str, r.researchers.head.researcherId)
    assertEquals(
      m(0)("clusters").arr.map(_.str).toVector,
      Vector(x.mention(1), y.mention(1)).sorted
    )
  }

  test("DP-5 (b): a shared OpenAlex A ID on two co-authors of one work is not merged") {
    val x = paper(
      "conf/d/Co24",
      Vector(Au("Kim Park", openAlexA = Some("A100")), Au("Kim Park", openAlexA = Some("A100"))),
      title = "Coauthors"
    )
    val ix = index(Seq(x), Seq.empty)
    ResolveRun.resolveClusters(ResolveRun.Resolution(ix, NoConflicts, Vector.empty), Ctx) match {
      case Left(Right(col)) =>
        assert(col.message.startsWith("RESEARCHER_ID_COLLISION_UNMERGEABLE:"), col.message)
        val u = col.diagnostic("clusterReport")("researchers")("unmergeable")
        assertEquals(u.arr.size, 1)
        assert(
          u(0)("reasonCodes").arr.map(_.str).contains("CLUSTER_CONFLICT_SAME_WORK"),
          u.toString
        )
        assertEquals(u(0)("reasonCodes")(0).str, SharedIdMerge.ConflictCode)
      case other => fail(s"expected an unmergeable collision, got $other")
    }
  }

  private def doiPaper(key: String, au: String, doi: String, arxiv: Option[String] = None) = {
    val p = paper(key, Vector(Au(au)), title = s"Doi $key", doi = Some(doi))
    val id = Fixtures.right(
      scholarchain.core.ids.StableIds.work(scholarchain.core.ids.Namespace.Doi, doi)
    )
    p.copy(
      work = p.work.copy(
        workId = id,
        arxivId = arxiv,
        authors = p.work.authors.map(_.copy(workId = id))
      ),
      team = p.team.copy(workId = id)
    )
  }

  test("DP-5 (b): a shared verified DOI record work ID merges the work clusters") {
    val x = doiPaper("conf/v/X24", "Mo Tan", "10.1000/Shared")
    val y = doiPaper("conf/v/Y24", "Lu Wen", "10.1000/shared")
    val ix = index(Seq(x, y), Seq.empty)
    val r = resolved(ix, Vector.empty)
    assertEquals(r.works.map(_.resolvedWorkId).distinct, Vector(x.work.workId))
    assertEquals(r.works.head.clusterSourceWorkIds, Vector(x.sw, y.sw).sorted)
    val wm = r.clusters.works.merges
    assertEquals(wm.size, 1)
    assertEquals(wm.head.sharedIds, Vector(SharedId("w1:doi", x.work.workId)))
    assertEquals(wm.head.rule, SharedIdMerge.Rule)
    assertEquals(r.clusters.works.unmergeable, Vector.empty)
    // Shuffled input gives byte-identical outputs.
    val r2 = resolved(index(Seq(y, x), Seq.empty), Vector.empty)
    assertEquals(r2.works.map(Json.canonicalLine(_)), r.works.map(Json.canonicalLine(_)))
    assertEquals(
      r2.researchers.map(Json.canonicalLine(_)),
      r.researchers.map(Json.canonicalLine(_))
    )
    assertEquals(
      r2.authorships.map(Json.canonicalLine(_)),
      r.authorships.map(Json.canonicalLine(_))
    )
    assertEquals(r2.clusters.works.merges, wm)
  }

  test("DP-5 (b): a shared DOI with two different arXiv IDs is not merged (fails closed)") {
    val x = doiPaper("conf/v/A24", "Mo Tan", "10.1000/two", Some("2101.00001"))
    val y = doiPaper("conf/v/B24", "Lu Wen", "10.1000/two", Some("2101.00002"))
    val ix = index(Seq(x, y), Seq.empty)
    ResolveRun.resolveClusters(ResolveRun.Resolution(ix, NoConflicts, Vector.empty), Ctx) match {
      case Left(Right(col)) =>
        assert(col.message.contains(ResolvedWorks.RecordCollisionPrefix), col.message)
        val u = col.diagnostic("clusterReport")("works")("unmergeable")
        assertEquals(u.arr.size, 1)
        assertEquals(u(0)("reasonCodes")(0).str, SharedIdMerge.ConflictCode)
        assert(u(0)("reasonCodes").arr.map(_.str).contains("CLUSTER_CONFLICT_ARXIV"), u.toString)
      case other => fail(s"expected an unmergeable collision, got $other")
    }
  }

  test("DP-5 (b): an unverified shared record work ID (w1:dblp) is not merged") {
    val y0 = paper("conf/u/Y24", Vector(Au("Lu Wen")), title = "Unverified Y")
    val x = paper("conf/u/X24", Vector(Au("Mo Tan")), title = "Unverified X")
    val y = y0.copy(work = y0.work.copy(workId = x.work.workId))
    val ix = index(Seq(x, y), Seq.empty)
    ResolveRun.resolveClusters(ResolveRun.Resolution(ix, NoConflicts, Vector.empty), Ctx) match {
      case Left(Right(col)) =>
        assert(col.message.startsWith(ResolvedWorks.CollisionPrefix), col.message)
        val u = col.diagnostic("clusterReport")("works")("unmergeable")
        assertEquals(
          u(0)("reasonCodes").arr.map(_.str).toVector,
          Vector(SharedIdMerge.UnverifiedCode)
        )
        assertEquals(u(0)("sharedIds")(0)("namespace").str, "w1:dblp")
        assertEquals(col.diagnostic("clusterReport")("works")("merges").arr.size, 0)
      case other => fail(s"expected an unmergeable collision, got $other")
    }
  }

  test("a researcherId collision fails the stage with a diagnostic (unmergeable)") {
    val x = paper(
      "conf/d/X24",
      Vector(Au("Kim Park", orcid = Some(Fixtures.OrcidA), openAlexA = Some("A100"))),
      title = "Dup X"
    )
    val y = paper(
      "conf/d/Y24",
      Vector(Au("Kim Park", orcid = Some(Fixtures.OrcidB), openAlexA = Some("A100"))),
      title = "Dup Y"
    )
    val ix = index(Seq(x, y), Seq.empty)
    ResolveRun.resolveClusters(ResolveRun.Resolution(ix, NoConflicts, Vector.empty), Ctx) match {
      case Left(Right(col)) =>
        assert(col.message.startsWith("RESEARCHER_ID_COLLISION_UNMERGEABLE:"), col.message)
        val dg = col.diagnostic("diagnostic")
        assertEquals(dg("collisionCount").num, 1.0)
        assertEquals(dg("collisions")(0)("pairs")(0)("cause").str, "NO_DECISION_BETWEEN_CLUSTERS")
        assertEquals(dg("collisions")(0)("clusters").arr.size, 2)
      case other => fail(s"expected a collision, got $other")
    }
  }
}
