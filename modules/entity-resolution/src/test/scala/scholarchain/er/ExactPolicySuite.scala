package scholarchain.er

import scholarchain.core.model.MatchCandidateKind
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.core.validation.Validators.given
import scholarchain.er.exact.*
import scholarchain.er.exact.ExactNamespace as NS

/** `er-exact-policy-v1`: the conflict matrix and K1 conflict groups (ER.md section 5). */
class ExactPolicySuite extends munit.FunSuite {

  private def decide(level: EntityLevel, l: IdentifierSet, r: IdentifierSet) =
    ExactPolicy.decide(level, ExactIdRules.compareLevel(level, l, r), Set.empty)

  private val W = EntityLevel.Work
  private val R = EntityLevel.Researcher

  test("version label is er-exact-policy-v1") {
    assertEquals(ExactPolicy.Version, "er-exact-policy-v1")
  }

  test("DOI SAME with arXiv DIFFERENT gives CONFLICT naming both namespaces") {
    val l = IdentifierSet.of(NS.Doi -> "10.1000/x", NS.Arxiv -> "2101.00001")
    val r = IdentifierSet.of(NS.Doi -> "10.1000/X", NS.Arxiv -> "2101.00002")
    val o = decide(W, l, r)
    assertEquals(o.kind, ExactOutcomeKind.Conflict)
    assertEquals(o.same, Vector(NS.Doi))
    assertEquals(o.different, Vector(NS.Arxiv))
    assertEquals(o.rulesFired, Vector("path:exact-id", ExactPolicy.ConflictRule))
    assert(o.reasonCodes.contains("EXACT_ID_CONFLICT"))
    assert(o.reasonCodes.contains("EXACT_SAME_DOI"))
    assert(o.reasonCodes.contains("EXACT_DIFFERENT_ARXIV"))
  }

  test("ORCID SAME with OpenAlex-A DIFFERENT gives CONFLICT") {
    val l = IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA, NS.OpenAlexAuthor -> "A1")
    val r = IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA, NS.OpenAlexAuthor -> "A2")
    val o = decide(R, l, r)
    assertEquals(o.kind, ExactOutcomeKind.Conflict)
    assert(o.reasonCodes.contains("EXACT_SAME_ORCID"))
    assert(o.reasonCodes.contains("EXACT_DIFFERENT_OPENALEX_A"))
  }

  test("authoritative SAME without DIFFERENT gives ACCEPT on path exact-id") {
    val l = IdentifierSet.of(NS.Doi -> "10.1000/x")
    val r = IdentifierSet.of(NS.Doi -> "https://doi.org/10.1000/x", NS.Arxiv -> "2101.00002")
    val o = decide(W, l, r)
    assertEquals(o.kind, ExactOutcomeKind.Accept)
    assertEquals(o.rulesFired, Vector("path:exact-id", ExactPolicy.AcceptRule))
    assertEquals(o.reasonCodes.head, "EXACT_ID_SAME")
  }

  test("repository URL alone gives neither ACCEPT nor CONFLICT") {
    val same = IdentifierSet.of(NS.RepositoryUrl -> "https://github.com/o/r")
    val o1 = decide(W, same, IdentifierSet.of(NS.RepositoryUrl -> "github.com/O/R.git"))
    assertEquals(o1.kind, ExactOutcomeKind.NoDecision)
    assertEquals(o1.supportingSame, Vector(NS.RepositoryUrl))
    assert(o1.reasonCodes.contains("SUPPORTING_SAME_REPO_URL"))
    // Repository SAME next to an authoritative DIFFERENT is not a conflict either.
    val o2 = decide(
      W,
      same.add(NS.Doi, "10.1000/a"),
      IdentifierSet.of(NS.RepositoryUrl -> "https://github.com/o/r", NS.Doi -> "10.1000/b")
    )
    assertEquals(o2.kind, ExactOutcomeKind.NoDecision)
    assertEquals(o2.different, Vector(NS.Doi))
  }

  test("cross-level combination gives no conflict: work DOI SAME, researcher ORCID DIFFERENT") {
    val l = IdentifierSet.of(NS.Doi -> "10.1000/x", NS.Orcid -> Fixtures.OrcidA)
    val r = IdentifierSet.of(NS.Doi -> "10.1000/x", NS.Orcid -> Fixtures.OrcidB)
    val all = ExactIdRules.compareLevel(W, l, r) ++ ExactIdRules.compareLevel(R, l, r)
    val researcher = ExactPolicy.decide(R, all, Set.empty)
    assertEquals(researcher.kind, ExactOutcomeKind.NoDecision)
    assertEquals(researcher.different, Vector(NS.Orcid))
    val work = ExactPolicy.decide(W, all, Set.empty)
    assertEquals(work.kind, ExactOutcomeKind.Accept)
    assertEquals(work.different, Vector.empty[NS])
  }

  test("authoritative DIFFERENT alone is negative evidence, not a decision") {
    val o = decide(
      W,
      IdentifierSet.of(NS.Doi -> "10.1000/preprint"),
      IdentifierSet.of(NS.Doi -> "10.1000/published")
    )
    assertEquals(o.kind, ExactOutcomeKind.NoDecision)
    assertEquals(o.rulesFired, Vector.empty[String])
    assert(o.reasonCodes.contains("EXACT_DIFFERENT_DOI"))
  }

  test("MISSING on every namespace gives no decision and no negative evidence") {
    val o = decide(R, IdentifierSet.of(NS.Orcid -> Fixtures.OrcidA), IdentifierSet.empty)
    assertEquals(o.kind, ExactOutcomeKind.NoDecision)
    assertEquals(o.different, Vector.empty[NS])
    assertEquals(o.reasonCodes, Vector("EXACT_NO_AUTHORITATIVE_SAME"))
  }

  test("INVALID never matches: equal invalid ORCIDs give no decision") {
    val bad = "0000-0002-1825-0098"
    val o = decide(R, IdentifierSet.of(NS.Orcid -> bad), IdentifierSet.of(NS.Orcid -> bad))
    assertEquals(o.kind, ExactOutcomeKind.NoDecision)
    assertEquals(o.invalid, Vector(NS.Orcid))
    assert(o.reasonCodes.contains("EXACT_INVALID_ORCID"))
  }

  test("candidate kinds map to their entity level") {
    assertEquals(ExactPolicy.levelOf(MatchCandidateKind.WorkWork), W)
    assertEquals(ExactPolicy.levelOf(MatchCandidateKind.MentionMention), R)
    assertEquals(ExactPolicy.levelOf(MatchCandidateKind.MentionPersonRecord), R)
  }

  test("no rule, reason code or namespace key asserts DBLP-PID equality") {
    val tokens =
      NS.values.toVector.flatMap(n => Vector(n.key, n.reasonLabel)) ++
        Vector(ExactPolicy.PathRule, ExactPolicy.AcceptRule, ExactPolicy.ConflictRule)
    tokens.foreach(t => assert(!Validators.assertsDblpPidEquality(t), t))
  }

  // --- K1 conflict groups -----------------------------------------------------------------------

  private val k1 = "conf/example/K1a"
  private val k2 = "conf/example/K1b"
  private val k3 = "journals/example/K1c"

  test("fixture occurrences are valid core records") {
    val occs = Vector(
      Fixtures.workOcc(k1, "doi", "10.1000/shared"),
      Fixtures.authorOcc(k1, 1, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(k1, 1, "openalex", "A1")
    )
    occs.foreach(o => assertEquals(Validation.errors(o), Vector.empty))
  }

  test("K1: a DOI group whose members disagree on arXiv is a conflict group") {
    val occs = Vector(
      Fixtures.workOcc(k1, "doi", "10.1000/shared"),
      Fixtures.workOcc(k2, "doi", "10.1000/shared"),
      Fixtures.workOcc(k1, "arxiv", "2101.00001"),
      Fixtures.workOcc(k2, "arxiv", "2101.00002"),
      Fixtures.workOcc(k3, "doi", "10.1000/alone")
    )
    val report = ConflictGroups.detect(occs)
    // Keys: doi:10.1000/shared, doi:10.1000/alone, arxiv:2101.00001, arxiv:2101.00002.
    assertEquals(report.groupsExamined, 4)
    assertEquals(report.multiMemberGroups, 1)
    assertEquals(report.conflictGroups.map(_.groupKey), Vector("doi:10.1000/shared"))
    val g = report.conflictGroups.head
    assertEquals(g.members, Vector(Fixtures.sourceWork(k1), Fixtures.sourceWork(k2)).sorted)
    assertEquals(g.disagreements.map(_.namespace), Vector(NS.Arxiv))
  }

  test("K1: researcher-level group on ORCID disagreeing on OpenAlex A") {
    val occs = Vector(
      Fixtures.authorOcc(k1, 1, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(k2, 2, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(k1, 1, "openalex", "A1"),
      Fixtures.authorOcc(k2, 2, "openalex", "A2")
    )
    val report = ConflictGroups.detect(occs)
    assertEquals(
      report.conflictGroups.map(_.groupKey),
      Vector(s"orcid:${Fixtures.OrcidA}")
    )
    assertEquals(report.multiMemberGroups, 1)
    assertEquals(report.conflictGroups.head.level, R)
  }

  test("K1: report order is deterministic whatever the input order") {
    val occs = Vector(
      Fixtures.workOcc(k1, "doi", "10.1000/b"),
      Fixtures.workOcc(k2, "doi", "10.1000/b"),
      Fixtures.workOcc(k1, "doi", "10.1000/a"),
      Fixtures.workOcc(k2, "doi", "10.1000/a"),
      Fixtures.workOcc(k1, "arxiv", "2101.00001"),
      Fixtures.workOcc(k2, "arxiv", "2101.00002")
    )
    val a = ConflictGroups.detect(occs)
    val b = ConflictGroups.detect(occs.reverse)
    assertEquals(a, b)
    assertEquals(a.conflictGroups.map(_.groupKey), Vector("doi:10.1000/a", "doi:10.1000/b"))
  }

  test("K1: dblp keys, RELATED_WORK_ID and agreeing members make no conflict group") {
    val related = Fixtures
      .workOcc(k2, "doi", "10.1000/shared")
      .copy(relation = scholarchain.core.model.IdentifierRelation.RelatedWorkId)
    val occs = Vector(
      Fixtures.workOcc(k1, "doi", "10.1000/shared"),
      related,
      Fixtures.workOcc(k1, "arxiv", "2101.00001"),
      Fixtures.workOcc(k2, "arxiv", "2101.00002"),
      Fixtures.workOcc(k3, "doi", "10.1000/shared"),
      Fixtures.workOcc(k3, "arxiv", "2101.00001")
    )
    val report = ConflictGroups.detect(occs)
    assertEquals(report.conflictGroups, Vector.empty)
    assertEquals(ConflictGroups.classify(related), None)
  }
}
