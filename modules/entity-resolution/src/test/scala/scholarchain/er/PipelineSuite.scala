package scholarchain.er

import scala.util.Random

import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.decision.{DecisionContext, ExactDecisions, Pipeline}
import scholarchain.er.exact.{ConflictGroups, ExactNamespace, ExactPolicy}
import scholarchain.er.features.{Features, Views}
import scholarchain.er.input.CuratedIndex
import scholarchain.er.scoring.{ScoringPolicy, Thresholds}

/** ER-B1R: the decision pipeline (ER.md section 10). Synthetic fixtures only. */
class PipelineSuite extends munit.FunSuite {

  private val P = ScoringPolicy.V1
  private val Ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
  private val Det = Pipeline.PathDeterministic
  private val Prob = Pipeline.PathProbabilistic

  private def run(
      idx: CuratedIndex,
      policy: ScoringPolicy = P,
      conflicts: Option[scholarchain.er.exact.ConflictReport] = None
  ): Vector[MatchDecision] =
    Fixtures.right(
      Pipeline.decideAll(
        idx,
        conflicts.getOrElse(ConflictGroups.detect(idx.occurrences)),
        policy,
        Ctx
      )
    )

  private def only(ds: Vector[MatchDecision], c: MatchCandidate): MatchDecision = {
    val xs = ds.filter(d => d.sourceId == c.leftId && d.targetId == c.rightId)
    assertEquals(xs.size, 1, s"one decision for ${c.candidateId}")
    xs.head
  }

  private def path(d: MatchDecision): String = d.rulesFired.head
  private def states(d: MatchDecision): Vector[String] = d.rulesFired.filter(_.startsWith("state:"))

  /** A DBLP and an OpenAlex record of one paper, with the same three authors. */
  private def twoRecords(
      dblpFirst: Au = Jane,
      oaFirst: Au = Jane,
      oaYear: Option[Int] = Some(2024),
      oaTitle: String = "A Synthetic Study of Graph Algorithms",
      dblpDoi: Option[String] = None,
      oaDoi: Option[String] = None,
      oaAuthors: Option[Vector[Au]] = None
  ): (Paper, Paper) = (
    paper("conf/x/Syn24", team(dblpFirst), doi = dblpDoi),
    paper(
      "W100",
      oaAuthors.getOrElse(team(oaFirst)),
      title = oaTitle,
      year = oaYear,
      source = SourceType.OpenAlex,
      doi = oaDoi
    )
  )

  // --- deterministic-bibliographic: works ------------------------------------------------------

  test("DB-W1: equal title, year and author sequence give a verified work ACCEPTED") {
    val (a, b) = twoRecords()
    val c = ww(a.sw, b.sw)
    val d = only(run(index(Seq(a, b), Seq(c))), c)
    assertEquals(d.decision, MatchOutcome.Accepted)
    assertEquals(path(d), Det)
    assert(d.rulesFired.contains(Pipeline.Rules.WorkAccept))
    assert(d.reasonCodes.contains(Pipeline.Reasons.WorkBibliographicEqual))
    assertEquals(d.confidence, 1.0)
    assertEquals(states(d), Vector(ExactDecisions.StateVerified))
    assertEquals(d.policyVersion, "er-v1")
  }

  test("DB-W1 does not fire when the years differ or one year is missing") {
    for (y <- Seq(Some(2023), None)) {
      val (a, b) = twoRecords(oaYear = y)
      val c = ww(a.sw, b.sw)
      val d = only(run(index(Seq(a, b), Seq(c))), c)
      assertEquals(path(d), Prob, s"year $y")
      assert(!d.rulesFired.contains(Pipeline.Rules.WorkAccept))
    }
  }

  test("DB-W1 does not fire when the author sequences disagree") {
    val (a, b) =
      twoRecords(oaAuthors = Some(Vector(Au("Mei Lin"), Au("Jane Doe"), Au("Ali Kaya"))))
    val c = ww(a.sw, b.sw)
    assertEquals(path(only(run(index(Seq(a, b), Seq(c))), c)), Prob)
  }

  test("MAJOR-1: single-author Preface records by two Wangs give no DB-W1 and no DB-M1") {
    val a = paper("conf/x/PrefA24", Vector(Au("Wei Wang")), title = "Preface")
    val b = paper("conf/x/PrefB24", Vector(Au("Li Wang")), title = "Preface")
    val wc = ww(a.sw, b.sw)
    val mc = mm(a.mention(1), b.mention(1))
    val ds = run(index(Seq(a, b), Seq(wc, mc)))
    val w = only(ds, wc)
    assertEquals(path(w), Prob)
    assert(w.reasonCodes.contains(Pipeline.Reasons.WorkGuardTitle))
    assert(w.reasonCodes.contains(Pipeline.Reasons.WorkGuardAuthors))
    assert(!only(ds, mc).rulesFired.contains(Pipeline.Rules.MentionAccept))
  }

  test("MAJOR-1: a short title gives no DB-W1; a specific title with two authors is the control") {
    val (a, b) = twoRecords()
    val short = (
      a.copy(work = a.work.copy(title = "Graph Algorithms")),
      b.copy(work = b.work.copy(title = "Graph Algorithms"))
    )
    val c = ww(a.sw, b.sw)
    val d = only(run(index(Seq(short._1, short._2), Seq(c))), c)
    assertEquals(path(d), Prob)
    assertEquals(
      d.reasonCodes.filter(_.startsWith("DETERMINISTIC_WORK_GUARD")),
      Vector(Pipeline.Reasons.WorkGuardTitle)
    )
    assertEquals(path(only(run(index(Seq(a, b), Seq(c))), c)), Det, "positive control")
  }

  // --- ER-B1R3a item 1: generic-work cap on the probabilistic path (O9 Q3 extended) -------------

  private val HighWork = P.copy(version = "er-test-high-work", work = P.work.copy(bias = 10.0))
  private val HighBoth =
    HighWork.copy(version = "er-test-high-both", researcher = P.researcher.copy(bias = 10.0))

  private def prefacePair(): (Paper, Paper) = (
    paper("conf/x/PrefA24", Vector(Au("Wei Wang")), title = "Preface"),
    paper("conf/x/PrefB24", Vector(Au("Li Wang")), title = "Preface")
  )

  test("item 1: single-author Preface records by two Wangs give no ACCEPTED on any path") {
    val (a, b) = prefacePair()
    val wc = ww(a.sw, b.sw)
    val mc = mm(a.mention(1), b.mention(1))
    for (policy <- Seq(P, HighWork, HighBoth)) {
      val ds = run(index(Seq(a, b), Seq(wc, mc)), policy)
      ds.foreach(d => assertNotEquals(d.decision, MatchOutcome.Accepted, s"${policy.version}"))
      val w = only(ds, wc)
      assertEquals(path(w), Prob)
      assert(w.reasonCodes.contains(Pipeline.Reasons.GenericWorkEvidence), policy.version)
      assertEquals(Pipeline.verifiedLinks(ds), Map.empty)
    }
    val w = only(run(index(Seq(a, b), Seq(wc)), HighWork), wc)
    assert(w.confidence >= HighWork.work.thresholds.accept, s"score ${w.confidence} crosses accept")
    assertEquals(w.decision, MatchOutcome.Unresolved)
    assert(w.reasonCodes.contains(Pipeline.Reasons.ScoreAcceptCapped))
    assert(!w.reasonCodes.contains("SCORE_ACCEPT"))
    assert(w.rulesFired.contains(Pipeline.genericWorkCapRule(HighWork)))
  }

  test("item 1: a generic title alone (two authors each) or one single-author side is capped") {
    val (a, b) = twoRecords()
    val generic = (
      a.copy(work = a.work.copy(title = "Editorial")),
      b.copy(work = b.work.copy(title = "Editorial"))
    )
    val c = ww(a.sw, b.sw)
    val d = only(run(index(Seq(generic._1, generic._2), Seq(c)), HighWork), c)
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains(Pipeline.Reasons.GenericWorkEvidence))
    val solo = paper("conf/x/Solo24", Vector(Jane))
    val c2 = ww(a.sw, solo.sw)
    val d2 = only(run(index(Seq(a, solo), Seq(c2)), HighWork), c2)
    assertEquals(d2.decision, MatchOutcome.Unresolved)
    assert(d2.reasonCodes.contains(Pipeline.Reasons.GenericWorkEvidence))
  }

  test("item 1: a specific, multi-author work pair is not capped (probabilistic ACCEPTED)") {
    val (a, b) = twoRecords(oaYear = Some(2023))
    val c = ww(a.sw, b.sw)
    val d = only(run(index(Seq(a, b), Seq(c)), HighWork), c)
    assertEquals(path(d), Prob)
    assertEquals(d.decision, MatchOutcome.Accepted)
    assert(d.reasonCodes.contains("SCORE_ACCEPT"))
    assert(!d.reasonCodes.contains(Pipeline.Reasons.GenericWorkEvidence))
    assert(!d.rulesFired.contains(Pipeline.genericWorkCapRule(HighWork)))
  }

  test("item 1: a generic work pair inside the LLM band stays LLM_ELIGIBLE") {
    val (a, b) = prefacePair()
    val c = ww(a.sw, b.sw)
    val idx = index(Seq(a, b), Seq(c))
    val s0 = only(run(idx), c).confidence
    assert(s0 > 0.0 && s0 < 1.0, s"score $s0")
    val t = Thresholds(math.nextUp(s0), math.nextDown(s0), s0, math.nextUp(s0))
    val d = only(run(idx, P.copy(version = "er-test-band", work = P.work.copy(thresholds = t))), c)
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains("LLM_ELIGIBLE"))
    assert(d.reasonCodes.contains(Pipeline.Reasons.GenericWorkEvidence))
  }

  test("MAJOR-2: same DBLP name and suffix, same venue, no other evidence is UNRESOLVED") {
    val a = paper(
      "conf/x/WangA24",
      Vector(Au("Wei Wang 0001")),
      title = "Alpha Graphs",
      venueId = Some("ven-x")
    )
    val b = paper(
      "conf/x/WangB24",
      Vector(Au("Wei Wang 0001")),
      title = "Beta Trees",
      venueId = Some("ven-x")
    )
    val c = mm(a.mention(1), b.mention(1))
    val d = only(run(index(Seq(a, b), Seq(c))), c)
    assert(d.confidence >= ScoringPolicy.logistic(3.0), s"score ${d.confidence} crosses accept")
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains(Pipeline.Reasons.NameOnlyEvidence))
    assert(d.reasonCodes.contains(Pipeline.Reasons.ScoreAcceptCapped))
    assert(!d.reasonCodes.contains("SCORE_ACCEPT"))
    assert(d.rulesFired.contains(Pipeline.nameOnlyCapRule(P)))
    assert(d.rulesFired.contains(scholarchain.er.scoring.PipelineRules.Version))
  }

  // --- deterministic-bibliographic: mentions ---------------------------------------------------

  test("work before mention: DB-M1 accepts a mention pair on a DB-W1 linked work pair") {
    val (a, b) = twoRecords()
    val wc = ww(a.sw, b.sw)
    val mc = mm(a.mention(1), b.mention(1))
    val ds = run(index(Seq(a, b), Seq(mc, wc)))
    val w = only(ds, wc)
    val m = only(ds, mc)
    assertEquals(m.decision, MatchOutcome.Accepted)
    assertEquals(path(m), Det)
    assert(m.rulesFired.contains(Pipeline.Rules.MentionAccept))
    assert(m.reasonCodes.contains(Pipeline.Reasons.MentionLinkedWork))
    assert(m.provenance.sourceRecordIds.contains(w.decisionId), "cites the linking work decision")
    assertEquals(states(m), Vector(ExactDecisions.StateVerified))
  }

  test("DB-M1 needs the work link: without the work candidate the pair is probabilistic") {
    val (a, b) = twoRecords()
    val mc = mm(a.mention(1), b.mention(1))
    val m = only(run(index(Seq(a, b), Seq(mc))), mc)
    assertEquals(path(m), Prob)
  }

  test("MINOR-6: DB-M1 needs equal positions; only the position differs (same name, same link)") {
    // The works link through a shared DOI (exact-id path), so the author order may differ.
    val (a, b) = twoRecords(
      oaTitle = "Different Title",
      dblpDoi = Some("10.1000/pos"),
      oaDoi = Some("10.1000/pos"),
      oaAuthors = Some(Vector(Au("Ali Kaya"), Jane, Au("Mei Lin")))
    )
    val wc = ww(a.sw, b.sw)
    val crossPosition = mm(a.mention(1), b.mention(2)) // Jane Doe at 1 and at 2
    val control = mm(a.mention(3), b.mention(3)) // Mei Lin at 3 and at 3
    val ds = run(index(Seq(a, b), Seq(wc, crossPosition, control)))
    assertEquals(path(only(ds, wc)), ExactPolicy.PathRule)
    assertEquals(a.work.authors(0).rawName, b.work.authors(1).rawName, "same name")
    val x = only(ds, crossPosition)
    assert(!x.rulesFired.contains(Pipeline.Rules.MentionAccept))
    assertEquals(path(x), Prob)
    assert(only(ds, control).rulesFired.contains(Pipeline.Rules.MentionAccept), "control")
  }

  test("MINOR-6: a DBLP suffix relation of -1 blocks DB-M1; equal suffixes are the control") {
    def pair(l: String, r: String) = {
      val (a, b) = twoRecords(dblpFirst = Au(l), oaFirst = Au(r))
      val wc = ww(a.sw, b.sw)
      val mc = mm(a.mention(1), b.mention(1))
      val ds = run(index(Seq(a, b), Seq(wc, mc)))
      assertEquals(path(only(ds, wc)), Det, s"$l / $r: works link")
      only(ds, mc)
    }
    val differing = pair("Jane Doe 0001", "Jane Doe 0002")
    assert(!differing.rulesFired.contains(Pipeline.Rules.MentionAccept))
    assertEquals(path(differing), Prob)
    val equal = pair("Jane Doe 0001", "Jane Doe 0001")
    assert(equal.rulesFired.contains(Pipeline.Rules.MentionAccept), "control")
  }

  test("DB-M1 needs compatible names on the linked works") {
    val (c, e) = twoRecords(oaFirst = Au("John Doe"))
    val wc2 = ww(c.sw, e.sw)
    val other = mm(c.mention(1), e.mention(1))
    val ds2 = run(index(Seq(c, e), Seq(wc2, other)))
    // DB-W1 compares surnames only, so the works still link; the given names then block DB-M1.
    assertEquals(path(only(ds2, wc2)), Det, "author sequence agrees on surnames")
    assert(!only(ds2, other).rulesFired.contains(Pipeline.Rules.MentionAccept))
  }

  test("an exact-id work ACCEPTED (shared DOI) also links mentions for DB-M1") {
    val (a, b) = twoRecords(
      oaTitle = "Different Title",
      dblpDoi = Some("10.1000/s"),
      oaDoi = Some("10.1000/s")
    )
    val wc = ww(a.sw, b.sw)
    val mc = mm(a.mention(2), b.mention(2))
    val ds = run(index(Seq(a, b), Seq(wc, mc)))
    assertEquals(path(only(ds, wc)), ExactPolicy.PathRule)
    assert(only(ds, mc).rulesFired.contains(Pipeline.Rules.MentionAccept))
  }

  test("verifiedLinks ignores probabilistic ACCEPTED work decisions (candidates)") {
    val (a, b) = twoRecords(oaYear = Some(2023))
    val wc = ww(a.sw, b.sw)
    val high = P.copy(version = "er-test-high", work = P.work.copy(bias = 10.0))
    val ds = run(index(Seq(a, b), Seq(wc)), high)
    assertEquals(only(ds, wc).decision, MatchOutcome.Accepted)
    assertEquals(path(only(ds, wc)), Prob)
    assertEquals(Pipeline.verifiedLinks(ds), Map.empty)
  }

  test("DB-M2: two positions of one work are REJECTED and cite the work") {
    val p = paper("conf/x/Team24", Vector(Au("Ann Roe"), Au("Bob Poe")))
    val c = mm(p.mention(1), p.mention(2))
    val d = only(run(index(Seq(p), Seq(c))), c)
    assertEquals(d.decision, MatchOutcome.Rejected)
    assertEquals(path(d), Det)
    assert(d.rulesFired.contains(Pipeline.Rules.SameWorkReject))
    assert(d.reasonCodes.contains(Pipeline.Reasons.SameWorkCoauthors))
    assert(d.provenance.sourceRecordIds.contains(p.sw))
    assertEquals(states(d), Vector(ExactDecisions.StateVerified))
    assertEquals(d.confidence, 1.0)
  }

  test("DB-M2 rejects two identical names on one work even under a policy that would accept") {
    val p = paper("conf/x/Twin24", Vector(Jane, Jane))
    val c = mm(p.mention(1), p.mention(2))
    val high = P.copy(version = "er-test-high", researcher = P.researcher.copy(bias = 10.0))
    assertEquals(only(run(index(Seq(p), Seq(c)), high), c).decision, MatchOutcome.Rejected)
  }

  test(
    "exact-id runs before DB-M2: an ORCID SAME on one work is the exact ACCEPTED (data caveat)"
  ) {
    val j = Jane.copy(orcid = Some(Fixtures.OrcidA))
    val p = paper("conf/x/Dup24", Vector(j, j))
    val c = mm(p.mention(1), p.mention(2))
    val d = only(run(index(Seq(p), Seq(c))), c)
    assertEquals(path(d), ExactPolicy.PathRule)
    assertEquals(d.decision, MatchOutcome.Accepted)
  }

  // --- probabilistic path and O8 ---------------------------------------------------------------

  test("the high-score fixture pair is ACCEPTED by er-v1 on the probabilistic path") {
    val (a, b) = highScorePair()
    val c = mm(a.mention(1), b.mention(1))
    val d = only(run(index(Seq(a, b), Seq(c))), c)
    assertEquals(path(d), Prob)
    assertEquals(d.decision, MatchOutcome.Accepted)
    assert(d.reasonCodes.contains("SCORE_ACCEPT"))
    assert(d.confidence >= P.researcher.thresholds.accept)
    assertEquals(states(d), Vector(ExactDecisions.StateCandidate))
  }

  test("O8: ORCID DIFFERENT with a high score is REJECTED, AUTHORITATIVE_DIFFERENT (DB-A1)") {
    val (a, b) = highScorePair(
      Jane.copy(orcid = Some(Fixtures.OrcidA)),
      Jane.copy(orcid = Some(Fixtures.OrcidB))
    )
    val c = mm(a.mention(1), b.mention(1))
    val idx = index(Seq(a, b), Seq(c))
    val f =
      Features.researcher(Views.mention(idx, c.leftId), Views.mention(idx, c.rightId), Map.empty)
    val withoutId = f.values - "exactId.orcid"
    assert(ScoringPolicy.score(P.researcher, withoutId) >= 0.95, "the non-ID score is high")
    val d = only(run(idx), c)
    assertEquals(d.decision, MatchOutcome.Rejected)
    assert(d.rulesFired.contains(Pipeline.Rules.OrcidDifferentReject))
    assert(d.reasonCodes.contains(Pipeline.Reasons.AuthoritativeDifferent))
    assertEquals(states(d), Vector(ExactDecisions.StateVerified))
  }

  test("O8: OpenAlex-A DIFFERENT with a high score is capped at UNRESOLVED, SPLIT_CAVEAT") {
    val (a, b) =
      highScorePair(Jane.copy(openAlexA = Some("A101")), Jane.copy(openAlexA = Some("A202")))
    val c = mm(a.mention(1), b.mention(1))
    val d = only(run(index(Seq(a, b), Seq(c))), c)
    assert(d.confidence >= P.researcher.thresholds.accept, s"score ${d.confidence} is high")
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains(Pipeline.Reasons.SplitCaveat))
    assert(d.rulesFired.contains(Pipeline.capRule(P)))
    assertEquals(path(d), Prob)
  }

  test("O8: Semantic Scholar author DIFFERENT with a high score is capped at UNRESOLVED") {
    val (a, b) = highScorePair()
    val c = mm(a.mention(1), b.mention(1))
    val base = index(Seq(a, b), Seq(c))
    def withS2(i: CuratedIndex, id: String, v: String) =
      i.copy(mentionIdentifiers =
        i.mentionIdentifiers.updated(id, i.identifiersOf(id).add(ExactNamespace.S2Author, v))
      )
    val idx = withS2(withS2(base, c.leftId, "1741101"), c.rightId, "1741102")
    val high = P.copy(version = "er-test-high", researcher = P.researcher.copy(bias = 10.0))
    val d = only(run(idx, high), c)
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains(Pipeline.Reasons.SplitCaveat))
  }

  test("O8: an authoritative researcher DIFFERENT blocks DB-M1 on linked works") {
    val (a, b) =
      twoRecords(Jane.copy(openAlexA = Some("A101")), Jane.copy(openAlexA = Some("A202")))
    val wc = ww(a.sw, b.sw)
    val mc = mm(a.mention(1), b.mention(1))
    val m = only(run(index(Seq(a, b), Seq(wc, mc))), mc)
    assertNotEquals(m.decision, MatchOutcome.Accepted)
    assert(m.reasonCodes.contains(Pipeline.Reasons.SplitCaveat))
    val (x, y) = twoRecords(
      Jane.copy(orcid = Some(Fixtures.OrcidA)),
      Jane.copy(orcid = Some(Fixtures.OrcidB))
    )
    val mc2 = mm(x.mention(1), y.mention(1))
    val m2 = only(run(index(Seq(x, y), Seq(ww(x.sw, y.sw), mc2))), mc2)
    assertEquals(m2.decision, MatchOutcome.Rejected)
  }

  test("O8: a work DOI DIFFERENT with a high score is capped at UNRESOLVED, DOI_VERSION_CAVEAT") {
    val (a, b) = twoRecords(dblpDoi = Some("10.1000/a"), oaDoi = Some("10.1000/b"))
    val c = ww(a.sw, b.sw)
    val high = P.copy(version = "er-test-high", work = P.work.copy(bias = 10.0))
    for (policy <- Seq(P, high)) {
      val d = only(run(index(Seq(a, b), Seq(c)), policy), c)
      assertEquals(path(d), Prob, "DB-W1 is blocked by the DIFFERENT")
      assertNotEquals(d.decision, MatchOutcome.Accepted)
    }
    val d = only(run(index(Seq(a, b), Seq(c)), high), c)
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains(Pipeline.Reasons.DoiVersionCaveat))
    assert(d.rulesFired.contains(Pipeline.capRule(high)))
  }

  // --- CONFLICT precedence ---------------------------------------------------------------------

  test("CONFLICT stays CONFLICT: ORCID SAME with OpenAlex-A DIFFERENT on linked works") {
    val (a, b) = twoRecords(
      Jane.copy(orcid = Some(Fixtures.OrcidA), openAlexA = Some("A101")),
      Jane.copy(orcid = Some(Fixtures.OrcidA), openAlexA = Some("A202"))
    )
    val wc = ww(a.sw, b.sw)
    val mc = mm(a.mention(1), b.mention(1))
    val high = P.copy(version = "er-test-high", researcher = P.researcher.copy(bias = 10.0))
    val m = only(run(index(Seq(a, b), Seq(wc, mc)), high), mc)
    assertEquals(m.decision, MatchOutcome.Conflict)
    assertEquals(path(m), ExactPolicy.PathRule)
    assertEquals(m.rulesFired.count(_.startsWith("path:")), 1)
    assertEquals(states(m), Vector(ExactDecisions.StateCandidate))
  }

  test("CONFLICT stays CONFLICT: a K1 conflict-group hit with a high score") {
    val (k1, k2, k3) = ("conf/x/K1a", "conf/x/K1b", "conf/x/K1c")
    val papers = Seq(k1, k2, k3).map(k => paper(k, team(Jane), title = s"Paper $k"))
    val occ = Vector(
      Fixtures.authorOcc(k1, 1, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(k2, 1, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(k3, 1, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(k1, 1, "openalex", "A101"),
      Fixtures.authorOcc(k2, 1, "openalex", "A202")
    )
    val c = mm(papers(0).mention(1), papers(2).mention(1))
    val high = P.copy(version = "er-test-high", researcher = P.researcher.copy(bias = 10.0))
    val d = only(run(index(papers, Seq(c), occ), high), c)
    assertEquals(d.decision, MatchOutcome.Conflict)
    assert(d.rulesFired.contains(ExactPolicy.ConflictGroupRule))
  }

  // --- X3, confidence, features ----------------------------------------------------------------

  test("X3: exactly one state entry; verified only for exact or deterministic ACCEPT/REJECT") {
    val (a, b) = twoRecords()
    val p = paper("conf/x/Team24", Vector(Au("Ann Roe"), Au("Bob Poe")))
    val (h1, h2) = highScorePair()
    val cs = Seq(
      ww(a.sw, b.sw),
      mm(a.mention(1), b.mention(1)),
      mm(p.mention(1), p.mention(2)),
      mm(h1.mention(1), h2.mention(1)),
      mm(h1.mention(3), p.mention(2))
    )
    val ds = run(index(Seq(a, b, p, h1, h2), cs))
    ds.foreach { d =>
      assertEquals(states(d).size, 1, d.decisionId)
      val verified = (path(d) == Det || path(d) == ExactPolicy.PathRule) &&
        (d.decision == MatchOutcome.Accepted || d.decision == MatchOutcome.Rejected)
      assertEquals(
        states(d).head,
        if (verified) ExactDecisions.StateVerified else ExactDecisions.StateCandidate
      )
    }
    assertEquals(ds.map(path).toSet, Set(Det, Prob))
  }

  test("confidence is the er-v1 score on the probabilistic path and 1.0 on deterministic paths") {
    val (h1, h2) = highScorePair()
    val p = paper("conf/x/Team24", Vector(Au("Ann Roe"), Au("Bob Poe")))
    val c = mm(h1.mention(2), p.mention(1))
    val idx = index(Seq(h1, h2, p), Seq(c, mm(p.mention(1), p.mention(2))))
    val ds = run(idx)
    val d = only(ds, c)
    val f = Features.researcher(
      Views.mention(idx, c.leftId),
      Views.mention(idx, c.rightId),
      P.researcherSourcePriors
    )
    assertEquals(path(d), Prob)
    assertEquals(d.confidence, ScoringPolicy.score(P.researcher, f.values))
    assertEquals(d.features, f.values)
    assert(f.missingCodes.forall(d.reasonCodes.contains))
    ds.filter(x => path(x) == Det).foreach(x => assertEquals(x.confidence, 1.0))
  }

  test("a pair without name evidence is UNRESOLVED INSUFFICIENT_EVIDENCE, never a bias REJECT") {
    val m1 = Fixtures.mention("conf/x/Ghost1", 1)
    val m2 = Fixtures.mention("conf/x/Ghost2", 1)
    val c = mm(m1, m2)
    val d = only(run(index(Seq.empty, Seq(c))), c)
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains(Pipeline.Reasons.InsufficientEvidence))
  }

  test("MENTION_PERSON_RECORD without an exact decision is UNRESOLVED and deferred") {
    val p = paper("conf/x/Solo24", Vector(Jane))
    val person = Fixtures.right(
      scholarchain.core.ids.StableIds.sourceRecord(
        scholarchain.core.ids.Namespace.Dblp,
        "homepages/00/0001"
      )
    )
    val c = Fixtures.candidate(MatchCandidateKind.MentionPersonRecord, p.mention(1), person)
    val d = only(run(index(Seq(p), Seq(c))), c)
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assertEquals(path(d), ExactPolicy.PathRule)
    assert(d.reasonCodes.contains(Pipeline.Reasons.PersonRecordDeferred))
    // MINOR-6 (X3): exactly one state entry, and an UNRESOLVED decision is a candidate.
    assertEquals(states(d), Vector(ExactDecisions.StateCandidate))
  }

  // --- threshold boundaries through the pipeline -----------------------------------------------

  private val (bl, br) = highScorePair()
  private val boundaryCandidate = mm(bl.mention(1), br.mention(1))
  private val boundaryIndex = index(Seq(bl, br), Seq(boundaryCandidate))
  private lazy val s = only(run(boundaryIndex), boundaryCandidate).confidence
  private def at(t: Thresholds) =
    only(
      run(
        boundaryIndex,
        P.copy(version = "er-test-boundary", researcher = P.researcher.copy(thresholds = t))
      ),
      boundaryCandidate
    )
  private val up = math.nextUp(_: Double)

  test(
    "boundary: score exactly accept is ACCEPTED; just below accept in the band is LLM_ELIGIBLE"
  ) {
    assertEquals(at(Thresholds(s, 0.1, 0.2, s)).decision, MatchOutcome.Accepted)
    val below = at(Thresholds(up(s), 0.1, s, up(s)))
    assertEquals(below.decision, MatchOutcome.Unresolved)
    assert(below.reasonCodes.contains("LLM_ELIGIBLE"))
    assertEquals(path(below), Prob)
  }

  test("boundary: score exactly reject is UNRESOLVED; just below reject is REJECTED") {
    val atReject = at(Thresholds(up(s), s, up(s), up(s)))
    assertEquals(atReject.decision, MatchOutcome.Unresolved)
    assert(atReject.reasonCodes.contains("SCORE_UNRESOLVED"))
    val belowReject = at(Thresholds(up(s), up(s), up(s), up(s)))
    assertEquals(belowReject.decision, MatchOutcome.Rejected)
    assert(belowReject.reasonCodes.contains("SCORE_REJECT"))
  }

  test("boundary: just below the band minimum is SCORE_UNRESOLVED, not LLM_ELIGIBLE") {
    val d = at(Thresholds(up(up(s)), 0.1, up(s), up(up(s))))
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains("SCORE_UNRESOLVED"))
    assert(!d.reasonCodes.contains("LLM_ELIGIBLE"))
  }

  // --- whole-run properties --------------------------------------------------------------------

  private def mixed(): (Seq[Paper], Seq[MatchCandidate], Vector[ExactIdentifierOccurrence]) = {
    val (a, b) = twoRecords()
    val p = paper("conf/x/Team24", Vector(Au("Ann Roe"), Au("Bob Poe")))
    val (h1, h2) =
      highScorePair(Jane.copy(openAlexA = Some("A101")), Jane.copy(openAlexA = Some("A202")))
    val o1 = paper("conf/x/Doi24", team(Jane), doi = Some("10.1000/a"))
    val o2 = paper("W200", team(Jane), source = SourceType.OpenAlex, doi = Some("10.1000/b"))
    val papers = Seq(a, b, p, h1, h2, o1, o2)
    val cs = Seq(
      ww(a.sw, b.sw),
      ww(o1.sw, o2.sw),
      mm(a.mention(1), b.mention(1)),
      mm(a.mention(2), b.mention(2)),
      mm(p.mention(1), p.mention(2)),
      mm(h1.mention(1), h2.mention(1)),
      mm(h1.mention(2), p.mention(1))
    )
    val occ = Vector(Fixtures.authorOcc("conf/x/Team24", 1, "orcid", Fixtures.OrcidB))
    (papers, cs, occ)
  }

  test("determinism: shuffled inputs give byte-identical serialized decisions, sorted by ID") {
    val (papers, cs, occ) = mixed()
    val base = run(index(papers, cs, occ)).map(Json.canonicalLine(_))
    for (seed <- 1 to 3) {
      val r = new Random(seed)
      val shuffled =
        run(index(r.shuffle(papers), r.shuffle(cs), r.shuffle(occ))).map(Json.canonicalLine(_))
      assertEquals(shuffled, base, s"seed $seed")
    }
    val ids = run(index(papers, cs, occ)).map(_.decisionId)
    assertEquals(
      ids,
      ids.sortWith((x, y) => scholarchain.core.ids.IdEncoding.compareUtf8(x, y) < 0)
    )
  }

  test("every decision passes the core validator, one per candidate, with no DBLP-PID tokens") {
    val (papers, cs, occ) = mixed()
    val ds = run(index(papers, cs, occ))
    assertEquals(ds.size, cs.size)
    assertEquals(
      ds.map(d => (d.sourceId, d.targetId)).toSet,
      cs.map(c => (c.leftId, c.rightId)).toSet
    )
    ds.foreach { d =>
      assert(Validation.validate(d).isRight, d.decisionId)
      val tokens = d.features.keys ++ d.rulesFired ++ d.reasonCodes
      assert(tokens.forall(t => !scholarchain.core.validation.Validators.assertsDblpPidEquality(t)))
      assertEquals(d.rulesFired.count(_.startsWith("path:")), 1)
      assert(d.rulesFired.head.startsWith("path:"))
    }
  }

  test("decideAll returns a Left for an invalid run context; nothing invalid is returned") {
    val (a, b) = twoRecords()
    val idx = index(Seq(a, b), Seq(ww(a.sw, b.sw)))
    val bad = DecisionContext("not-a-run", Fixtures.DecidedAt)
    assert(Pipeline.decideAll(idx, NoConflicts, P, bad).isLeft)
  }
}
