package scholarchain.er

import scholarchain.core.model.*
import scholarchain.er.PipelineFixtures.*
import scholarchain.er.decision.{DecisionContext, Pipeline}
import scholarchain.er.exact.{ConflictGroups, ExactNamespace, IdentifierSet}
import scholarchain.er.features.{Features, MentionView, Views}
import scholarchain.core.layout.CuratedLayout
import scholarchain.er.input.{Bibliography, CuratedIndex}
import scholarchain.er.normalize.CompareNormalization
import scholarchain.er.scoring.{ScoringPolicy, Thresholds}

/**
 * ER-B1R3a item 3: tests for the ER-B1R2 fixes that shipped untested (review R-ER-B1 MINOR-1,
 * MINOR-2, MINOR-4, MINOR-5 and MINOR-8). Synthetic fixtures only.
 */
class RepairCoverageSuite extends munit.FunSuite {

  private val P = ScoringPolicy.V1
  private val Ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)

  private def run(idx: CuratedIndex, policy: ScoringPolicy = P): Vector[MatchDecision] =
    Fixtures.right(Pipeline.decideAll(idx, ConflictGroups.detect(idx.occurrences), policy, Ctx))

  private def only(ds: Vector[MatchDecision], c: MatchCandidate): MatchDecision = {
    val xs = ds.filter(d => d.sourceId == c.leftId && d.targetId == c.rightId)
    assertEquals(xs.size, 1, s"one decision for ${c.candidateId}")
    xs.head
  }

  /** A DBLP and an OpenAlex record of one paper with the same three authors. */
  private def twoRecords(
      dblpFirst: Au = Jane,
      oaFirst: Au = Jane,
      oaYear: Option[Int] = Some(2024),
      dblpDoi: Option[String] = None,
      oaDoi: Option[String] = None
  ): (Paper, Paper) = (
    paper("conf/x/Syn24", team(dblpFirst), doi = dblpDoi),
    paper("W100", team(oaFirst), year = oaYear, source = SourceType.OpenAlex, doi = oaDoi)
  )

  /** Thresholds that put score `s` exactly at the bottom of the LLM band, below accept. */
  private def bandAt(s: Double): Thresholds =
    Thresholds(math.nextUp(s), math.nextDown(s), s, math.nextUp(s))

  // --- MINOR-1 (O9 Q8): multi-valued exact IDs ------------------------------------------------

  test("MINOR-1: a multi-valued ORCID side omits exactId.orcid, MISSING_EXACT_ID_MULTI_VALUED") {
    def mv(id: String, orcids: String*) = MentionView(
      mentionId = id,
      source = Some(SourceType.Dblp),
      sourceWorkId = None,
      workId = None,
      position = None,
      authorCount = None,
      year = None,
      name = Some(Fixtures.right(CompareNormalization.parseName("Jane Doe"))),
      team = None,
      institutionIds = Vector.empty,
      affiliationTexts = Vector.empty,
      venueId = None,
      venueName = None,
      identifiers = orcids.foldLeft(IdentifierSet.empty)(_.add(ExactNamespace.Orcid, _))
    )
    val multi =
      Features.researcher(
        mv("x", Fixtures.OrcidA, Fixtures.OrcidB),
        mv("y", Fixtures.OrcidA),
        Map.empty
      )
    assert(!multi.values.contains("exactId.orcid"))
    assert(multi.missingCodes.contains(Features.MultiValuedCode))
    assertEquals(Features.MultiValuedCode, "MISSING_EXACT_ID_MULTI_VALUED")
    assert(
      ScoringPolicy.score(P.researcher, multi.values) <
        ScoringPolicy.score(P.researcher, multi.values.updated("exactId.orcid", 1.0)),
      "the omitted SAME carries no weight"
    )
    val single = Features.researcher(mv("x", Fixtures.OrcidA), mv("y", Fixtures.OrcidA), Map.empty)
    assertEquals(single.values("exactId.orcid"), 1.0)
    assert(!single.missingCodes.contains(Features.MultiValuedCode))
  }

  // --- MINOR-2 (O9 Q8): capped pairs in the band -----------------------------------------------

  test("MINOR-2: an O8 split cap in the band is SCORE_LLM_BAND_CAPPED, never LLM_ELIGIBLE") {
    val (a, b) =
      highScorePair(Jane.copy(openAlexA = Some("A101")), Jane.copy(openAlexA = Some("A202")))
    val c = mm(a.mention(1), b.mention(1))
    val idx = index(Seq(a, b), Seq(c))
    val s = only(run(idx), c).confidence
    assert(s > 0.0 && s < 1.0, s"score $s")
    val policy =
      P.copy(version = "er-test-band", researcher = P.researcher.copy(thresholds = bandAt(s)))
    assertEquals(ScoringPolicy.outcome(bandAt(s), s).reasonCode, "LLM_ELIGIBLE", "uncapped control")
    val d = only(run(idx, policy), c)
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains(Pipeline.Reasons.LlmBandCapped))
    assert(d.reasonCodes.contains(Pipeline.Reasons.SplitCaveat))
    assert(!d.reasonCodes.contains("LLM_ELIGIBLE"))
  }

  test("MINOR-2: a DOI-version cap in the band is SCORE_LLM_BAND_CAPPED, never LLM_ELIGIBLE") {
    val (a, b) = twoRecords(dblpDoi = Some("10.1000/a"), oaDoi = Some("10.1000/b"))
    val c = ww(a.sw, b.sw)
    val idx = index(Seq(a, b), Seq(c))
    val s = only(run(idx), c).confidence
    assert(s > 0.0 && s < 1.0, s"score $s")
    val d = only(
      run(idx, P.copy(version = "er-test-band", work = P.work.copy(thresholds = bandAt(s)))),
      c
    )
    assertEquals(d.decision, MatchOutcome.Unresolved)
    assert(d.reasonCodes.contains(Pipeline.Reasons.LlmBandCapped))
    assert(d.reasonCodes.contains(Pipeline.Reasons.DoiVersionCaveat))
    assert(!d.reasonCodes.contains("LLM_ELIGIBLE"))
  }

  // --- MINOR-4: DB-M1 and DB-M2 with authorships loaded ----------------------------------------

  /**
   * An index whose mentions carry no provenance record ID, so the MINOR-4 fallback cannot derive a
   * source work: the `sw1:` comes only from the loaded `MentionAuthorship` records.
   */
  private def indexWithAuthorships(papers: Seq[Paper], cs: Seq[MatchCandidate]): CuratedIndex = {
    val stripped = papers.map { p =>
      p.copy(work =
        p.work.copy(authors =
          p.work.authors.map(m =>
            m.copy(provenance = m.provenance.copy(sourceRecordIds = Vector.empty))
          )
        )
      )
    }
    val works = stripped.map(_.work).toVector
    val authorships = stripped.toVector.flatMap { p =>
      p.work.authors.map(m =>
        MentionAuthorship(
          mentionId = m.mentionId,
          schemaVersion = 1,
          sourceWorkId = p.sw,
          source = p.work.source,
          sourceRecordId = p.work.sourceRecordId,
          workId = p.work.workId,
          position = m.position,
          authorCount = p.work.authors.size,
          year = p.work.year,
          provenance = derivedProvenance(p.work.source, p.sw)
        )
      )
    }
    def build(as: Vector[MentionAuthorship]) = CuratedIndex.build(
      cs.toVector,
      Vector.empty,
      works,
      Vector.empty,
      Vector.empty,
      bibliography = Bibliography.build(
        Vector.empty,
        works,
        stripped.map(_.team).toVector,
        as,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty
      )
    )
    val without = build(Vector.empty)
    stripped.foreach(p =>
      assertEquals(
        Views.mention(without, p.mention(1)).sourceWorkId,
        None,
        "no fallback source work"
      )
    )
    val idx = build(authorships)
    stripped.foreach(p => assertEquals(Views.mention(idx, p.mention(1)).sourceWorkId, Some(p.sw)))
    idx
  }

  test("MINOR-4: DB-M1 accepts on a linked work pair with authorships loaded (no fallback)") {
    val (a, b) = twoRecords()
    val wc = ww(a.sw, b.sw)
    val mc = mm(a.mention(1), b.mention(1))
    val ds = run(indexWithAuthorships(Seq(a, b), Seq(wc, mc)))
    val m = only(ds, mc)
    assertEquals(m.decision, MatchOutcome.Accepted)
    assert(m.rulesFired.contains(Pipeline.Rules.MentionAccept))
    assert(m.provenance.sourceRecordIds.contains(only(ds, wc).decisionId))
  }

  test("MINOR-4: DB-M2 rejects two positions of one work with authorships loaded (no fallback)") {
    val p = paper("conf/x/Team24", Vector(Au("Ann Roe"), Au("Bob Poe")))
    val c = mm(p.mention(1), p.mention(2))
    val d = only(run(indexWithAuthorships(Seq(p), Seq(c))), c)
    assertEquals(d.decision, MatchOutcome.Rejected)
    assert(d.rulesFired.contains(Pipeline.Rules.SameWorkReject))
    assert(d.provenance.sourceRecordIds.contains(p.sw))
  }

  // --- MINOR-5: feature sources cited ----------------------------------------------------------

  test("MINOR-5: feature sources are populated and cited in decision provenance") {
    val (h1, h2) = highScorePair()
    val mc = mm(h1.mention(1), h2.mention(1))
    val (a, b) = twoRecords(oaYear = Some(2023))
    val wc = ww(a.sw, b.sw)
    val idx = index(Seq(h1, h2, a, b), Seq(mc, wc))
    val ds = run(idx)
    val fm =
      Features.researcher(Views.mention(idx, mc.leftId), Views.mention(idx, mc.rightId), Map.empty)
    assertEquals(fm.sources.toSet, Set(mc.leftId, mc.rightId, h1.sw, h2.sw))
    fm.sources.foreach(s => assert(only(ds, mc).provenance.sourceRecordIds.contains(s), s))
    val fw = Features.work(Views.work(idx, wc.leftId), Views.work(idx, wc.rightId), Map.empty)
    assertEquals(fw.sources.toSet, Set(a.sw, b.sw))
    fw.sources.foreach(s => assert(only(ds, wc).provenance.sourceRecordIds.contains(s), s))
  }

  // --- MINOR-8: identifiers from WorkRecord.authors; differing duplicates ----------------------

  test("MINOR-8: an ORCID carried only on WorkRecord.authors reaches the index and DB-A1") {
    val (a, b) = highScorePair(
      Jane.copy(orcid = Some(Fixtures.OrcidA)),
      Jane.copy(orcid = Some(Fixtures.OrcidB))
    )
    val c = mm(a.mention(1), b.mention(1))
    val works = Vector(a.work, b.work)
    val idx = CuratedIndex.build(
      Vector(c),
      Vector.empty, // no author-mentions records: only WorkRecord.authors
      works,
      Vector.empty,
      Vector.empty,
      bibliography = Bibliography.build(
        Vector.empty,
        works,
        Vector(a.team, b.team),
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty
      )
    )
    assertEquals(idx.identifiersOf(a.mention(1)).get(ExactNamespace.Orcid), Vector(Fixtures.OrcidA))
    assertEquals(idx.identifiersOf(b.mention(1)).get(ExactNamespace.Orcid), Vector(Fixtures.OrcidB))
    val d = only(run(idx), c)
    assertEquals(d.decision, MatchOutcome.Rejected)
    assert(d.rulesFired.contains(Pipeline.Rules.OrcidDifferentReject))
  }

  test("MINOR-8: differing duplicate copies are counted per record type, order-independently") {
    val p = paper("conf/x/Dup24", Vector(Au("Ann Roe"), Au("Bob Poe")))
    val other = p.work.copy(title = "A Different Title of the Same Key")
    def build(ws: Vector[WorkRecord]) =
      Bibliography.build(
        Vector.empty,
        ws,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty,
        Vector.empty
      )
    val x = build(Vector(p.work, other))
    val y = build(Vector(other, p.work))
    assertEquals(x.differingDuplicates, Vector(CuratedLayout.RecordTypes.Works -> 1))
    assertEquals(x.works, y.works)
    assertEquals(x.differingDuplicates, y.differingDuplicates)
    // Identical copies are not a differing duplicate (mentions repeat in author-mentions and works).
    val same = Bibliography.build(
      p.work.authors,
      Vector(p.work, p.work),
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Vector.empty,
      Vector.empty
    )
    assertEquals(same.differingDuplicates, Vector.empty)
    assertEquals(same.mentions.size, 2)
  }
}
