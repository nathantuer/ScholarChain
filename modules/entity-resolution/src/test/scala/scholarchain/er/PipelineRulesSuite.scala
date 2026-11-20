package scholarchain.er

import scholarchain.core.model.*
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.decision.{DecisionContext, Pipeline}
import scholarchain.er.exact.{ConflictGroups, ExactNamespace, ExactPolicy}
import scholarchain.er.features.{Features, Views}
import scholarchain.er.input.CuratedIndex
import scholarchain.er.normalize.CompareNormalization
import scholarchain.er.scoring.{PipelineRules, ScoringPolicy, Thresholds}

/**
 * Work order ER-B1R4 (review R-ER-B1-2): tests of the `er-pipeline-v1` rule set. Synthetic fixtures
 * only; no real person or work.
 */
class PipelineRulesSuite extends munit.FunSuite {

  private val P = ScoringPolicy.V1
  private val Ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
  private val Det = Pipeline.PathDeterministic
  private val Prob = Pipeline.PathProbabilistic
  private val HighWork = P.copy(version = "er-test-high-work", work = P.work.copy(bias = 10.0))
  private val HighBoth =
    HighWork.copy(version = "er-test-high-both", researcher = P.researcher.copy(bias = 10.0))

  private def run(idx: CuratedIndex, policy: ScoringPolicy = P): Vector[MatchDecision] =
    Fixtures.right(Pipeline.decideAll(idx, ConflictGroups.detect(idx.occurrences), policy, Ctx))

  private def only(ds: Vector[MatchDecision], c: MatchCandidate): MatchDecision = {
    val xs = ds.filter(d => d.sourceId == c.leftId && d.targetId == c.rightId)
    assertEquals(xs.size, 1, s"one decision for ${c.candidateId}")
    xs.head
  }

  private def path(d: MatchDecision): String = d.rulesFired.head

  /** The comparison form of a title, as the pipeline sees it. */
  private def cmp(title: String): String = Fixtures.right(CompareNormalization.title(title))

  /** A DBLP and an OpenAlex record of one paper with one title and the same three authors. */
  private def sameTitlePair(title: String): (Paper, Paper) = (
    paper("conf/x/Syn24", team(Jane), title = title),
    paper("W100", team(Jane), title = title, source = SourceType.OpenAlex)
  )

  private val GenericLong = "Preface to the Special Issue on Graph Algorithms"
  private val SpecificLong = "Special Issue on Graph Algorithms"

  // --- MAJOR-A: generic-title list and stopwords -----------------------------------------------

  test("MAJOR-A: titleTokens drops stopwords and keeps order") {
    assertEquals(
      PipelineRules.titleTokens(cmp(GenericLong)),
      Vector("preface", "special", "issue", "graph", "algorithms")
    )
    assertEquals(PipelineRules.titleTokens("the analysis of graphs"), Vector("analysis", "graphs"))
    assertEquals(PipelineRules.titleTokens(""), Vector.empty[String])
    assertEquals(PipelineRules.titleTokens("  of  the "), Vector.empty[String])
  }

  test("MAJOR-A: stopword boundary: 'The Analysis of Graphs' counts 2 tokens, fails the minimum") {
    val t = cmp("The Analysis of Graphs")
    assertEquals(PipelineRules.titleTokens(t).size, 2)
    assert(!PipelineRules.isGenericTitle(t))
    assert(!PipelineRules.titleSpecific(t))
    val (a, b) = sameTitlePair("The Analysis of Graphs")
    val c = ww(a.sw, b.sw)
    val d = only(run(index(Seq(a, b), Seq(c))), c)
    assertEquals(path(d), Prob)
    assert(d.reasonCodes.contains(Pipeline.Reasons.WorkGuardTitle))
  }

  test("MAJOR-A: isGenericTitle looks at the first non-stopword token only") {
    assert(PipelineRules.isGenericTitle(cmp(GenericLong)))
    assert(PipelineRules.isGenericTitle(cmp("The Editorial Board of Graph Theory Letters")))
    assert(PipelineRules.isGenericTitle("preface"))
    assert(!PipelineRules.isGenericTitle(cmp(SpecificLong)))
    assert(!PipelineRules.isGenericTitle(cmp("Graph Algorithms: a Preface")), "not first token")
    assert(!PipelineRules.isGenericTitle(""))
    PipelineRules.GenericTitleWords.foreach(w =>
      assert(PipelineRules.isGenericTitle(s"$w graph algorithms survey"), w)
    )
    assert(!PipelineRules.titleSpecific(cmp(GenericLong)), "generic despite 5 tokens")
    assert(PipelineRules.titleSpecific(cmp(SpecificLong)), "4 tokens, not generic")
  }

  test("MAJOR-A: genericWorkPair over titles and author counts") {
    val s = Some(cmp(SpecificLong))
    val g = Some(cmp(GenericLong))
    assert(!PipelineRules.genericWorkPair(s, s, Some(2), Some(3)), "specific, two authors each")
    assert(PipelineRules.genericWorkPair(g, g, Some(3), Some(3)), "generic title")
    assert(PipelineRules.genericWorkPair(s, g, Some(3), Some(3)), "one side generic")
    assert(PipelineRules.genericWorkPair(s, None, Some(3), Some(3)), "a title missing")
    assert(PipelineRules.genericWorkPair(s, s, Some(1), Some(3)), "a single-author work")
    assert(PipelineRules.genericWorkPair(s, s, Some(3), None), "an author count unknown")
    assert(PipelineRules.genericWorkPair(Some("graph algorithms"), s, Some(3), Some(3)), "short")
  }

  test("MAJOR-A: a long title with a generic first word gets no DB-W1, a guard miss, and a cap") {
    val (a, b) = sameTitlePair(GenericLong)
    val c = ww(a.sw, b.sw)
    val idx = index(Seq(a, b), Seq(c))
    val d = only(run(idx), c)
    assertEquals(path(d), Prob)
    assert(!d.rulesFired.contains(Pipeline.Rules.WorkAccept))
    assertEquals(
      d.reasonCodes.filter(_.startsWith("DETERMINISTIC_WORK_GUARD")),
      Vector(Pipeline.Reasons.WorkGuardTitle)
    )
    val h = only(run(idx, HighWork), c)
    assert(h.confidence >= HighWork.work.thresholds.accept, s"score ${h.confidence} crosses accept")
    assertEquals(h.decision, MatchOutcome.Unresolved)
    assert(h.reasonCodes.contains(Pipeline.Reasons.GenericWorkEvidence))
    assert(h.reasonCodes.contains(Pipeline.Reasons.ScoreAcceptCapped))
    assert(h.rulesFired.contains(Pipeline.genericWorkCapRule(HighWork)))
  }

  test("MAJOR-A control: the same title without the generic word fires DB-W1, and is not capped") {
    val (a, b) = sameTitlePair(SpecificLong)
    val c = ww(a.sw, b.sw)
    val d = only(run(index(Seq(a, b), Seq(c))), c)
    assertEquals(path(d), Det)
    assert(d.rulesFired.contains(Pipeline.Rules.WorkAccept))
    assertEquals(d.decision, MatchOutcome.Accepted)
    // The years differ, so DB-W1 cannot fire; the probabilistic path is then not capped.
    val (x, y) =
      (
        a,
        paper(
          "W101",
          team(Jane),
          title = SpecificLong,
          year = Some(2023),
          source = SourceType.OpenAlex
        )
      )
    val c2 = ww(x.sw, y.sw)
    val p = only(run(index(Seq(x, y), Seq(c2)), HighWork), c2)
    assertEquals(path(p), Prob)
    assertEquals(p.decision, MatchOutcome.Accepted)
    assert(!p.reasonCodes.contains(Pipeline.Reasons.GenericWorkEvidence))
  }

  // --- MINOR-B: the same name on two single-author Preface works -------------------------------

  test("MINOR-B: 'Wei Wang' on two single-author Preface works gives no DB-M1 and no ACCEPTED") {
    val a = paper("conf/x/PrefA24", Vector(Au("Wei Wang")), title = "Preface")
    val b = paper("conf/x/PrefB24", Vector(Au("Wei Wang")), title = "Preface")
    val wc = ww(a.sw, b.sw)
    val mc = mm(a.mention(1), b.mention(1))
    for (policy <- Seq(P, HighWork, HighBoth)) {
      val ds = run(index(Seq(a, b), Seq(wc, mc)), policy)
      val m = only(ds, mc)
      // The name and position conditions of DB-M1 hold; only the verified work link is missing.
      assertEquals(m.features.get(Features.R.NameSurname), Some(1.0), policy.version)
      assertEquals(m.features.get(Features.R.NameGiven), Some(1.0), policy.version)
      assertEquals(m.features.get(Features.R.OrderPosition), Some(1.0), policy.version)
      assert(!m.rulesFired.contains(Pipeline.Rules.MentionAccept), policy.version)
      assertEquals(Pipeline.verifiedLinks(ds), Map.empty, policy.version)
      ds.foreach(d => assertNotEquals(d.decision, MatchOutcome.Accepted, policy.version))
    }
    val m = only(run(index(Seq(a, b), Seq(wc, mc)), HighBoth), mc)
    assert(m.confidence >= HighBoth.researcher.thresholds.accept, s"score ${m.confidence}")
    assert(m.reasonCodes.contains(Pipeline.Reasons.NameOnlyEvidence))
    assert(m.reasonCodes.contains(Pipeline.Reasons.ScoreAcceptCapped))
  }

  // --- MINOR-D: end-to-end name-only pairs ------------------------------------------------------

  /** Two single-author DBLP papers, same name and suffix, same venue: strong name-only evidence. */
  private def namePair(): (Paper, Paper, MatchCandidate) = {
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
    (a, b, mm(a.mention(1), b.mention(1)))
  }

  private def withOrcids(i: CuratedIndex, id: String, vs: String*): CuratedIndex =
    i.copy(mentionIdentifiers =
      i.mentionIdentifiers.updated(
        id,
        vs.foldLeft(i.identifiersOf(id))(_.add(ExactNamespace.Orcid, _))
      )
    )

  test("MINOR-D: ORCID {A,B} against {A} with strong name evidence ends UNRESOLVED") {
    val (a, b, c) = namePair()
    val base = index(Seq(a, b), Seq(c))
    val idx = withOrcids(
      withOrcids(base, c.leftId, Fixtures.OrcidA, Fixtures.OrcidB),
      c.rightId,
      Fixtures.OrcidA
    )
    val d = only(run(idx), c)
    assertEquals(path(d), Prob)
    assert(d.confidence >= P.researcher.thresholds.accept, s"score ${d.confidence} crosses accept")
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(!d.features.contains("exactId.orcid"))
    assert(d.reasonCodes.contains(Features.MultiValuedCode))
    assert(d.reasonCodes.contains(Pipeline.Reasons.NameOnlyEvidence))
    assert(d.reasonCodes.contains(Pipeline.Reasons.ScoreAcceptCapped))
    // Control: a single-valued ORCID SAME is the exact ACCEPTED.
    val single = withOrcids(withOrcids(base, c.leftId, Fixtures.OrcidA), c.rightId, Fixtures.OrcidA)
    val e = only(run(single), c)
    assertEquals(path(e), ExactPolicy.PathRule)
    assertEquals(e.decision, MatchOutcome.Accepted)
  }

  test("MINOR-D: a name-only pair in the LLM band stays LLM_ELIGIBLE (soft cap)") {
    val (a, b, c) = namePair()
    val idx = index(Seq(a, b), Seq(c))
    val s0 = only(run(idx), c).confidence
    assert(s0 > 0.0 && s0 < 1.0, s"score $s0")
    val t = Thresholds(math.nextUp(s0), math.nextDown(s0), s0, math.nextUp(s0))
    val d =
      only(
        run(idx, P.copy(version = "er-test-band", researcher = P.researcher.copy(thresholds = t))),
        c
      )
    assertEquals(path(d), Prob)
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains("LLM_ELIGIBLE"))
    assert(d.reasonCodes.contains(Pipeline.Reasons.NameOnlyEvidence))
    assert(!d.reasonCodes.contains(Pipeline.Reasons.LlmBandCapped))
  }

  // --- MINOR-C: multi-valued detection on normalized, valid values (as ExactPolicy) ------------

  private def orcidFeatures(left: Seq[String], right: Seq[String]) = {
    val (a, b, c) = namePair()
    val idx =
      withOrcids(withOrcids(index(Seq(a, b), Seq(c)), c.leftId, left*), c.rightId, right*)
    Features.researcher(Views.mention(idx, c.leftId), Views.mention(idx, c.rightId), Map.empty)
  }

  private val OrcidAUrl = s"https://orcid.org/${Fixtures.OrcidA}"
  private val OrcidInvalid = "0000-0002-1825-0098"

  test("MINOR-C: two spellings of one ORCID are single-valued: SAME and DIFFERENT are kept") {
    assertEquals(ExactNamespace.Orcid.normalize(OrcidAUrl), Right(Fixtures.OrcidA))
    val same = orcidFeatures(Seq(Fixtures.OrcidA, OrcidAUrl), Seq(Fixtures.OrcidA))
    assertEquals(same.values.get("exactId.orcid"), Some(1.0))
    assert(!same.missingCodes.contains(Features.MultiValuedCode))
    val diff = orcidFeatures(Seq(Fixtures.OrcidA, OrcidAUrl), Seq(Fixtures.OrcidB))
    assert(diff.values.contains("exactId.orcid"), "the DIFFERENT is kept")
    assertEquals(diff.values("exactId.orcid"), -1.0, "NIT-B: the DIFFERENT is kept as -1")
    assert(!diff.missingCodes.contains(Features.MultiValuedCode))
  }

  test("MINOR-C: one valid plus one invalid ORCID is single-valued; two valid values are not") {
    assert(ExactNamespace.Orcid.normalize(OrcidInvalid).isLeft, "fixture value is invalid")
    val f = orcidFeatures(Seq(Fixtures.OrcidA, OrcidInvalid), Seq(Fixtures.OrcidA))
    assertEquals(f.values.get("exactId.orcid"), Some(1.0))
    assert(!f.missingCodes.contains(Features.MultiValuedCode))
    val multi = orcidFeatures(Seq(Fixtures.OrcidA, Fixtures.OrcidB), Seq(Fixtures.OrcidA))
    assert(!multi.values.contains("exactId.orcid"), "control: genuinely multi-valued")
    assert(multi.missingCodes.contains(Features.MultiValuedCode))
  }

  // --- MINOR-G (review R-ER-B1-3): a single-valued SAME never reaches the probabilistic path ----

  private def orcidDecision(left: Seq[String], right: Seq[String]): MatchDecision = {
    val (a, b, c) = namePair()
    val idx =
      withOrcids(withOrcids(index(Seq(a, b), Seq(c)), c.leftId, left*), c.rightId, right*)
    only(run(idx), c)
  }

  private def assertExactAccepted(d: MatchDecision): Unit = {
    assertEquals(path(d), "path:exact-id")
    assertEquals(d.decision, MatchOutcome.Accepted)
    assertEquals(d.policyVersion, ExactPolicy.Version)
    assert(d.reasonCodes.contains("EXACT_ID_SAME"), d.reasonCodes.mkString(","))
    assert(!d.rulesFired.contains(Prob), "never on the probabilistic path")
    assertEquals(d.features.get("exactId.orcid"), Some(1.0))
  }

  test("MINOR-G: ORCID {A, A-url} against {A} is an exact-id ACCEPTED") {
    assertExactAccepted(orcidDecision(Seq(Fixtures.OrcidA, OrcidAUrl), Seq(Fixtures.OrcidA)))
  }

  test("MINOR-G: ORCID {A, invalid} against {A} is an exact-id ACCEPTED") {
    assertExactAccepted(orcidDecision(Seq(Fixtures.OrcidA, OrcidInvalid), Seq(Fixtures.OrcidA)))
  }

  test("MINOR-G: control: ORCID {A, B} against {A} is not on the exact path") {
    val d = orcidDecision(Seq(Fixtures.OrcidA, Fixtures.OrcidB), Seq(Fixtures.OrcidA))
    assertNotEquals(path(d), "path:exact-id")
    assertNotEquals(d.decision, MatchOutcome.Accepted)
  }

  // --- MINOR-E: digest coverage ----------------------------------------------------------------

  test("MINOR-E: the DB rules, the person-record deferral and the feature caps are digest lines") {
    val lines = PipelineRules.canonicalLines
    val text = ScoringPolicy.canonicalText(P)
    val expected = Vector(
      "pipeline.dbW1.features=title.normalizedEqual=1.0,work.authorSurnameAgreement=1.0," +
        "year.distance=0.0",
      "pipeline.dbM1.features=name.givenCompatible=1.0,name.surnameJaroWinkler=1.0," +
        "order.positionEqual=1.0",
      "pipeline.dbM1.blockingFeatures=name.dblpSuffixRelation=-1.0",
      s"pipeline.features.sharedCoauthorCap=${Features.SharedCoauthorCap}",
      s"pipeline.features.yearDistanceCap=${Features.YearDistanceCap}"
    )
    expected.foreach(l => assert(lines.contains(l), l))
    for (
      prefix <- Seq(
        "pipeline.dbW1.conditions=",
        "pipeline.dbM1.conditions=",
        "pipeline.dbM2.conditions=",
        "pipeline.mentionPersonRecord=",
        "pipeline.features.affiliationStopwords="
      )
    ) assertEquals(lines.count(_.startsWith(prefix)), 1, prefix)
    val stop = lines.find(_.startsWith("pipeline.features.affiliationStopwords=")).get
    Features.AffiliationStopwords.foreach(w => assert(stop.split('=')(1).split(',').contains(w), w))
    lines.foreach(l => assert(text.linesIterator.contains(l), l))
    assertEquals(lines, lines.sorted.distinct)
  }

  test("MINOR-E: allHold and anyHolds need the feature present with exactly the value") {
    val c = Vector("a" -> 1.0, "b" -> 0.0)
    assert(PipelineRules.allHold(Map("a" -> 1.0, "b" -> 0.0, "x" -> 3.0), c))
    assert(!PipelineRules.allHold(Map("a" -> 1.0), c), "b missing")
    assert(!PipelineRules.allHold(Map("a" -> 1.0, "b" -> 0.5), c))
    assert(PipelineRules.anyHolds(Map("b" -> 0.0), c))
    assert(!PipelineRules.anyHolds(Map.empty, c))
  }

  // --- MINOR-A (tests only): hasNonNameEvidence pins the current "any value above 0" rule -------

  test("MINOR-A: affiliation-only, coauthor-only or an exact-ID SAME each lift the name-only cap") {
    import Features.R
    val name = Map(R.NameForm -> 1.0, R.NameSurname -> 1.0, R.NameGiven -> 1.0)
    assert(!PipelineRules.hasNonNameEvidence(Map.empty))
    assert(!PipelineRules.hasNonNameEvidence(name), "name only")
    for (f <- Seq(R.AffText, R.AffInstitution, R.CoauthorJaccard, R.CoauthorShared))
      assert(PipelineRules.hasNonNameEvidence(name.updated(f, 0.01)), s"$f above 0 lifts the cap")
    assert(PipelineRules.hasNonNameEvidence(name.updated("exactId.orcid", 1.0)), "exactId = 1")
    assert(PipelineRules.hasNonNameEvidence(name.updated("exactId.openalex-a", 1.0)))
  }

  test("MINOR-A: 0.0 values, an exact-ID DIFFERENT and name-side features do not lift the cap") {
    import Features.R
    val name = Map(R.NameForm -> 1.0)
    for (f <- Seq(R.AffText, R.AffInstitution, R.CoauthorJaccard, R.CoauthorShared))
      assert(!PipelineRules.hasNonNameEvidence(name.updated(f, 0.0)), s"$f = 0")
    assert(!PipelineRules.hasNonNameEvidence(name.updated("exactId.orcid", 0.0)), "exactId = 0")
    assert(!PipelineRules.hasNonNameEvidence(name.updated("exactId.orcid", -1.0)), "exactId = -1")
    val nameSide = Seq(R.NameSuffix, R.OrderPosition, R.Year, R.VenueId, R.SourcePrior)
    nameSide.foreach(f => assert(!PipelineRules.hasNonNameEvidence(name.updated(f, 1.0)), f))
  }
}
