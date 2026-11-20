package scholarchain.er

import scholarchain.core.ids.{Namespace, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.{MatchCandidateKind, MatchOutcome}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.decision.{DecisionContext, ExactDecisions}
import scholarchain.er.exact.*
import scholarchain.er.exact.ExactNamespace as NS
import scholarchain.er.input.CuratedIndex

/** Review R-ER-A repairs (work order ER-AR): K1 blocking, encodings, multi-valued IDs, evidence. */
class ExactRepairSuite extends munit.FunSuite {

  private val ctx = DecisionContext(Fixtures.ErRun, Fixtures.DecidedAt)
  private val W = EntityLevel.Work
  private val R = EntityLevel.Researcher

  private def decide(level: EntityLevel, l: IdentifierSet, r: IdentifierSet) =
    ExactPolicy.decide(level, ExactIdRules.compareLevel(level, l, r), Set.empty)

  // --- MAJOR-1: K1 conflict groups block exact acceptance ---------------------------------------

  private val ka = "conf/example/K1a"
  private val kb = "conf/example/K1b"
  private val kc = "journals/example/K1c"

  /** Works a, b, c share DOI X; a has arXiv P1, c has P2, b has none. */
  private val workOccs = Vector(
    Fixtures.workOcc(ka, "doi", "10.1000/x"),
    Fixtures.workOcc(kb, "doi", "10.1000/x"),
    Fixtures.workOcc(kc, "doi", "10.1000/x"),
    Fixtures.workOcc(ka, "arxiv", "2101.00001"),
    Fixtures.workOcc(kc, "arxiv", "2101.00002")
  )

  private def workPair(idx: CuratedIndex, report: ConflictReport, x: String, y: String) = {
    val cand =
      Fixtures.candidate(
        MatchCandidateKind.WorkWork,
        Fixtures.sourceWork(x),
        Fixtures.sourceWork(y)
      )
    val (o, d) = Fixtures.right(
      ExactDecisions.decide(
        cand,
        idx.identifiersOf(cand.leftId),
        idx.identifiersOf(cand.rightId),
        report,
        ctx
      )
    )
    (o, d.get)
  }

  test("MAJOR-1: a/b/c sharing DOI X: no pair is ACCEPTED; every pair is CONFLICT") {
    val idx = CuratedIndex.build(Vector.empty, Vector.empty, Vector.empty, workOccs, Vector.empty)
    val report = ConflictGroups.detect(workOccs)
    assertEquals(report.conflictGroups.map(_.groupKey), Vector("doi:10.1000/x"))
    for ((x, y) <- Vector(ka -> kb, kb -> kc, ka -> kc)) {
      val (o, d) = workPair(idx, report, x, y)
      assertEquals(d.decision, MatchOutcome.Conflict, s"$x $y")
      assertEquals(o.conflictGroupKeys, Vector("doi:10.1000/x"))
      assert(d.reasonCodes.contains("EXACT_ID_CONFLICT_GROUP"))
      assert(d.reasonCodes.contains("EXACT_ID_CONFLICT_GROUP:doi:10.1000/x"))
      assert(d.rulesFired.contains(ExactPolicy.ConflictGroupRule))
      assertEquals(d.rulesFired.count(_.startsWith("path:")), 1)
      assertEquals(Validation.errors(d), Vector.empty)
    }
    // (a,c) is also a pairwise conflict (arXiv DIFFERENT); (a,b) and (b,c) only through the group.
    assert(workPair(idx, report, ka, kc)._2.reasonCodes.contains("EXACT_ID_CONFLICT"))
    assert(!workPair(idx, report, ka, kb)._2.reasonCodes.contains("EXACT_ID_CONFLICT"))
    // Without the K1 report, (a,b) would be ACCEPTED: the report is what blocks it.
    assertEquals(workPair(idx, ConflictReport.empty, ka, kb)._2.decision, MatchOutcome.Accepted)
  }

  test("MAJOR-1: researcher analogue: shared ORCID, OpenAlex A disagreeing in the group") {
    val occs = Vector(
      Fixtures.authorOcc(ka, 1, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(kb, 2, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(kc, 1, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(ka, 1, "openalex", "A1"),
      Fixtures.authorOcc(kc, 1, "openalex", "A2")
    )
    val idx = CuratedIndex.build(Vector.empty, Vector.empty, Vector.empty, occs, Vector.empty)
    val report = ConflictGroups.detect(occs)
    val key = s"orcid:${Fixtures.OrcidA}"
    assertEquals(report.groupKeys, Set(key))
    val a = Fixtures.mention(ka, 1)
    val b = Fixtures.mention(kb, 2)
    val c = Fixtures.mention(kc, 1)
    for ((x, y) <- Vector(a -> b, b -> c, a -> c)) {
      val cand = Fixtures.candidate(MatchCandidateKind.MentionMention, x, y)
      val (o, d) = Fixtures.right(
        ExactDecisions.decide(
          cand,
          idx.identifiersOf(cand.leftId),
          idx.identifiersOf(cand.rightId),
          report,
          ctx
        )
      )
      assertEquals(o.kind, ExactOutcomeKind.Conflict)
      assertEquals(d.get.decision, MatchOutcome.Conflict)
      assert(d.get.reasonCodes.contains(s"EXACT_ID_CONFLICT_GROUP:$key"))
    }
  }

  test("MAJOR-1: a conflict group of another value does not block an unrelated SAME") {
    val l = IdentifierSet.of(NS.Doi -> "10.1000/y")
    val o = ExactPolicy.decide(W, ExactIdRules.compareLevel(W, l, l), Set("doi:10.1000/x"))
    assertEquals(o.kind, ExactOutcomeKind.Accept)
    assertEquals(o.conflictGroupKeys, Vector.empty[String])
  }

  test("MINOR-7: a K1 member missing the other namespace is not a disagreement") {
    val occs = Vector(
      Fixtures.workOcc(ka, "doi", "10.1000/x"),
      Fixtures.workOcc(kb, "doi", "10.1000/x"),
      Fixtures.workOcc(ka, "arxiv", "2101.00001")
    )
    val report = ConflictGroups.detect(occs)
    assertEquals(report.multiMemberGroups, 1)
    assertEquals(report.conflictGroups, Vector.empty)
  }

  // --- MINOR-3: INVALID is not on the negative scale ---------------------------------------------

  test("MINOR-3: features encode SAME 1, DIFFERENT -1, MISSING 0 and omit INVALID") {
    assertEquals(ComparisonState.Same.featureCode, Some(1.0))
    assertEquals(ComparisonState.Different.featureCode, Some(-1.0))
    assertEquals(ComparisonState.Missing.featureCode, Some(0.0))
    assertEquals(ComparisonState.Invalid.featureCode, None)
    val bad = "0000-0002-1825-0098"
    val l = IdentifierSet.of(NS.Orcid -> bad, NS.OpenAlexAuthor -> "A1")
    val r = IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA, NS.OpenAlexAuthor -> "A1")
    val (o, d) = Fixtures.right(
      ExactDecisions.decide(Fixtures.MentionCandidate, l, r, ConflictReport.empty, ctx)
    )
    assertEquals(o.kind, ExactOutcomeKind.Accept)
    val rec = d.get
    assertEquals(rec.features.get("exactId.orcid"), None)
    assertEquals(rec.features("exactId.openalex-a"), 1.0)
    assertEquals(rec.features("exactId.s2-author"), 0.0)
    assert(rec.reasonCodes.contains("EXACT_INVALID_ORCID"))
    assert(rec.features.values.forall(v => v >= -1.0 && v <= 1.0))
  }

  test("MINOR-7: INVALID with one valid side is INVALID, never a match") {
    val bad = "0000-0002-1825-0098"
    val c = ExactIdRules.compare(NS.Orcid, Vector(bad), Vector(Fixtures.OrcidA))
    assertEquals(c.state, ComparisonState.Invalid)
    assertEquals(c.leftValues, Vector.empty[String])
    assertEquals(c.rightValues, Vector(Fixtures.OrcidA))
    assertEquals(c.invalidLeft, Vector(bad))
    val o =
      decide(R, IdentifierSet.of(NS.Orcid -> bad), IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA))
    assertEquals(o.kind, ExactOutcomeKind.NoDecision)
    assertEquals(o.invalid, Vector(NS.Orcid))
  }

  // --- MINOR-4: multi-valued authoritative identifiers -------------------------------------------

  test("MINOR-4: two ORCIDs on one side are flagged and never accepted on ORCID alone") {
    val o = decide(
      R,
      IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA, NS.Orcid -> Fixtures.OrcidB),
      IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA)
    )
    assertEquals(o.kind, ExactOutcomeKind.NoDecision)
    assertEquals(o.multiValued, Vector(NS.Orcid))
    assert(o.reasonCodes.contains("EXACT_MULTI_VALUED_ORCID"))
    assertEquals(o.reasonCodes.head, "EXACT_SAME_ONLY_MULTI_VALUED")
  }

  test("MINOR-4: a single-valued SAME beside a multi-valued one still accepts, flagged") {
    val o = decide(
      R,
      IdentifierSet
        .of(NS.Orcid -> Fixtures.OrcidA, NS.Orcid -> Fixtures.OrcidB, NS.OpenAlexAuthor -> "A1"),
      IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA, NS.OpenAlexAuthor -> "A1")
    )
    assertEquals(o.kind, ExactOutcomeKind.Accept)
    assert(o.reasonCodes.contains("EXACT_MULTI_VALUED_ORCID"))
  }

  test("MINOR-4: OpenAlex W and S2 author are single-valued; DOI and arXiv may be multi-valued") {
    val ow = decide(
      W,
      IdentifierSet.of(NS.OpenAlexWork -> "W1", NS.OpenAlexWork -> "W2"),
      IdentifierSet.of(NS.OpenAlexWork -> "W1")
    )
    assertEquals(ow.kind, ExactOutcomeKind.NoDecision)
    assert(ow.reasonCodes.contains("EXACT_MULTI_VALUED_OPENALEX_W"))
    val s2 = decide(
      R,
      IdentifierSet.of(NS.S2Author -> "1", NS.S2Author -> "2"),
      IdentifierSet.of(NS.S2Author -> "2")
    )
    assertEquals(s2.kind, ExactOutcomeKind.NoDecision)
    assertEquals(s2.multiValued, Vector(NS.S2Author))
    val doi = decide(
      W,
      IdentifierSet.of(NS.Doi -> "10.1000/a", NS.Doi -> "10.1000/b"),
      IdentifierSet.of(NS.Doi -> "10.1000/a")
    )
    assertEquals(doi.kind, ExactOutcomeKind.Accept)
    assertEquals(doi.multiValued, Vector.empty[NS])
  }

  // --- MINOR-5: evidence in the decision ----------------------------------------------------------

  test("MINOR-5: the decision names the matching value and cites the supplying records") {
    val idx = CuratedIndex.build(Vector.empty, Vector.empty, Vector.empty, workOccs, Vector.empty)
    val (_, d) = workPair(idx, ConflictReport.empty, ka, kb)
    assertEquals(d.decision, MatchOutcome.Accepted)
    assert(d.reasonCodes.contains("EXACT_SAME_DOI"))
    assert(d.reasonCodes.contains("EXACT_SAME_DOI:10.1000/x"))
    val srcA = Fixtures.right(StableIds.sourceRecord(Namespace.Dblp, ka))
    val srcB = Fixtures.right(StableIds.sourceRecord(Namespace.Dblp, kb))
    assert(d.provenance.sourceRecordIds.contains(srcA))
    assert(d.provenance.sourceRecordIds.contains(srcB))
    // Work c supplied DOI X too, but is not part of this pair, so it is not cited.
    val srcC = Fixtures.right(StableIds.sourceRecord(Namespace.Dblp, kc))
    assert(!d.provenance.sourceRecordIds.contains(srcC))
    assertEquals(d.provenance.sourceRecordIds, d.provenance.sourceRecordIds.sorted.distinct)
    assertEquals(Validation.errors(d), Vector.empty)
  }

  test("MINOR-5: a CONFLICT cites the records behind the DIFFERENT values as well") {
    val idx = CuratedIndex.build(Vector.empty, Vector.empty, Vector.empty, workOccs, Vector.empty)
    val (o, d) = workPair(idx, ConflictReport.empty, ka, kc)
    assertEquals(o.kind, ExactOutcomeKind.Conflict)
    val c = ExactIdRules.compareSets(
      NS.Arxiv,
      idx.identifiersOf(Fixtures.sourceWork(ka)),
      idx.identifiersOf(Fixtures.sourceWork(kc))
    )
    assertEquals(c.state, ComparisonState.Different)
    assert(c.sources.nonEmpty)
    assert(c.sources.forall(d.provenance.sourceRecordIds.contains))
  }

  // --- MINOR-7: repository SAME beside an authoritative SAME --------------------------------------

  test("MINOR-7: a repository SAME beside an authoritative SAME only adds a supporting code") {
    val repo = "https://github.com/o/r"
    val l = IdentifierSet.of(NS.Doi -> "10.1000/x", NS.RepositoryUrl -> repo)
    val r = IdentifierSet.of(NS.Doi -> "10.1000/x", NS.RepositoryUrl -> "github.com/O/R.git")
    val withRepo = decide(W, l, r)
    val without =
      decide(W, IdentifierSet.of(NS.Doi -> "10.1000/x"), IdentifierSet.of(NS.Doi -> "10.1000/x"))
    assertEquals(withRepo.kind, without.kind)
    assertEquals(withRepo.rulesFired, without.rulesFired)
    assertEquals(withRepo.same, Vector(NS.Doi))
    assertEquals(withRepo.reasonCodes.filterNot(_.startsWith("SUPPORTING_")), without.reasonCodes)
    assert(withRepo.reasonCodes.contains("SUPPORTING_SAME_REPO_URL"))
  }

  // --- MINOR-7: determinism under permuted inputs -------------------------------------------------

  test("MINOR-7: shuffled identifier values and occurrence order give byte-identical decisions") {
    val rnd = new scala.util.Random(3L)
    def run(occs: Vector[scholarchain.core.model.ExactIdentifierOccurrence]): Vector[String] = {
      val idx = CuratedIndex.build(Vector.empty, Vector.empty, Vector.empty, occs, Vector.empty)
      val report = ConflictGroups.detect(occs)
      Vector(ka -> kb, kb -> kc, ka -> kc).map((x, y) =>
        Json.canonicalLine(workPair(idx, report, x, y)._2)
      )
    }
    val base = run(workOccs)
    (1 to 5).foreach(_ => assertEquals(run(rnd.shuffle(workOccs)), base))
    val l =
      Vector(NS.Orcid -> Fixtures.OrcidA, NS.OpenAlexAuthor -> "A1", NS.OpenAlexAuthor -> "a1")
    val r = Vector(NS.Orcid -> s"https://orcid.org/${Fixtures.OrcidA}", NS.OpenAlexAuthor -> "A1")
    def dec(ls: Vector[(NS, String)], rs: Vector[(NS, String)]) = Json.canonicalLine(
      Fixtures
        .right(
          ExactDecisions.decide(
            Fixtures.MentionCandidate,
            IdentifierSet.of(ls*),
            IdentifierSet.of(rs*),
            ConflictReport.empty,
            ctx
          )
        )
        ._2
        .get
    )
    val first = dec(l, r)
    (1 to 5).foreach(_ => assertEquals(dec(rnd.shuffle(l), rnd.shuffle(r)), first))
  }

  // --- NIT-8: Semantic Scholar paper and corpus ---------------------------------------------------

  test("NIT-8: s2-paper SAME with s2-corpus DIFFERENT is neither CONFLICT nor ACCEPT") {
    val paper = "0123456789abcdef0123456789abcdef01234567"
    val o = decide(
      W,
      IdentifierSet.of(NS.S2Paper -> paper, NS.S2Corpus -> "1"),
      IdentifierSet.of(NS.S2Paper -> paper, NS.S2Corpus -> "2")
    )
    assertEquals(o.kind, ExactOutcomeKind.NoDecision)
    assertEquals(o.reasonCodes.head, "EXACT_SAME_WITH_SIBLING_DIFFERENT")
    // Another authoritative DIFFERENT still makes the pair a conflict.
    val o2 = decide(
      W,
      IdentifierSet.of(NS.S2Paper -> paper, NS.Doi -> "10.1000/a"),
      IdentifierSet.of(NS.S2Paper -> paper, NS.Doi -> "10.1000/b")
    )
    assertEquals(o2.kind, ExactOutcomeKind.Conflict)
  }

  // --- NIT-9: repository URLs ----------------------------------------------------------------------

  test("NIT-9: .git before /tree/ and old GitLab paths without /-/ normalize to the project") {
    def n(s: String) = Fixtures.right(RepositoryUrls.normalize(s))
    assertEquals(n("https://github.com/Owner/Repo.git/tree/main"), "https://github.com/owner/repo")
    assertEquals(n("https://gitlab.com/Group/Repo/tree/main/src"), "https://gitlab.com/group/repo")
    assertEquals(
      n("https://gitlab.com/Group/Sub/Repo/blob/main/x"),
      "https://gitlab.com/group/sub/repo"
    )
    assertEquals(
      n("https://gitlab.com/group/repo.git/-/tree/main"),
      "https://gitlab.com/group/repo"
    )
  }
}
