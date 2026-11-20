package scholarchain.er

import scholarchain.core.model.*
import scholarchain.er.exact.{ConflictGroups, ExactPolicy, IdentifierSet}
import scholarchain.er.features.{Features, MentionView, Similarity, WorkView}
import scholarchain.er.input.CuratedIndex
import scholarchain.er.normalize.CompareNormalization
import scholarchain.er.scoring.{ScoringPolicy, Thresholds}

/** ER-B1 (partial): similarity, features, scoring policy, thresholds, NIT-R4 and NIT-R6. */
class ScoringFeatureSuite extends munit.FunSuite {

  private val P = ScoringPolicy.V1
  private val T = P.researcher.thresholds

  private def name(s: String) = Fixtures.right(CompareNormalization.parseName(s))

  private def mv(id: String, n: String, source: SourceType = SourceType.Dblp) = MentionView(
    mentionId = id,
    source = Some(source),
    sourceWorkId = None,
    workId = None,
    position = Some(1),
    authorCount = None,
    year = None,
    name = Some(name(n)),
    team = None,
    institutionIds = Vector.empty,
    affiliationTexts = Vector.empty,
    venueId = None,
    venueName = None,
    identifiers = IdentifierSet.empty
  )

  test("Jaro-Winkler and Levenshtein similarity: identity, disjoint and a known value") {
    assertEquals(Similarity.jaroWinkler("li", "li"), 1.0)
    assertEquals(Similarity.jaroWinkler("abc", "xyz"), 0.0)
    assertEqualsDouble(Similarity.jaroWinkler("martha", "marhta"), 0.9611, 1e-4)
    assertEquals(Similarity.levenshtein("kitten", "sitting"), 3)
    assertEquals(Similarity.levenshteinSimilarity("", ""), 1.0)
    assertEquals(Similarity.jaccard(Set.empty[String], Set.empty[String]), None)
  }

  test("researcher features: present values and omitted features with MISSING_ codes") {
    val f = Features.researcher(
      mv(Fixtures.MentionA, "Jane Doe 0001"),
      mv(Fixtures.MentionB, "Jane Doe 0002"),
      P.researcherSourcePriors
    )
    assertEquals(f.values(Features.R.NameForm), 1.0)
    assertEquals(f.values(Features.R.NameGiven), 1.0)
    assertEquals(f.values(Features.R.NameSuffix), -1.0)
    assertEquals(f.values(Features.R.SourcePrior), 0.5)
    assertEquals(f.values("exactId.orcid"), 0.0)
    assert(!f.values.contains(Features.R.CoauthorJaccard))
    assert(!f.values.contains(Features.R.Citation))
    assert(f.missingCodes.contains("MISSING_COAUTHOR_JACCARD"))
    assert(f.missingCodes.contains("MISSING_CITATION_NEIGHBOURHOOD_JACCARD"))
    assert(f.missingCodes.contains("MISSING_YEAR_DISTANCE"))
    assert(
      f.values.keys.forall(k => !scholarchain.core.validation.Validators.assertsDblpPidEquality(k))
    )
  }

  test("given names: incompatible is -1; initials only omit givenFullEqual") {
    val f = Features.researcher(mv("x", "Jean Doe"), mv("y", "John Doe"), Map.empty)
    assertEquals(f.values(Features.R.NameGiven), -1.0)
    assertEquals(f.values(Features.R.NameGivenFull), 0.0)
    val g = Features.researcher(mv("x", "J. Doe"), mv("y", "J. Doe"), Map.empty)
    assert(g.missing.contains(Features.R.NameGivenFull))
    assert(g.missing.contains(Features.R.NameSuffix))
  }

  test("work features: title equality, year distance capped, author agreement missing") {
    def wv(id: String, t: String, y: Int) =
      WorkView(id, Some(SourceType.Dblp), Some(t), Some(y), None, None, None, IdentifierSet.empty)
    val f = Features.work(wv("a", "a study", 1990), wv("b", "a study", 2026), P.workSourcePriors)
    assertEquals(f.values(Features.W.TitleEqual), 1.0)
    assertEquals(f.values(Features.W.Year), 30.0)
    assertEquals(f.values(Features.W.SourcePrior), -0.5)
    assert(f.missingCodes.contains("MISSING_WORK_AUTHOR_SURNAME_AGREEMENT"))
  }

  test("thresholds: the invariant is checked at construction") {
    intercept[IllegalArgumentException](Thresholds(0.5, 0.6, 0.6, 0.6))
    intercept[IllegalArgumentException](Thresholds(0.9, 0.1, 0.6, 0.5))
    intercept[IllegalArgumentException](Thresholds(1.1, 0.1, 0.2, 0.3))
    assert(Thresholds.validated(0.9, 0.1, 0.95, 0.96).isLeft)
    assert(Thresholds.validated(0.9, 0.1, 0.5, 0.9).isRight)
  }

  test("boundary convention: exactly and just around accept, reject and the LLM band") {
    def o(s: Double) = ScoringPolicy.outcome(T, s)
    val up = math.nextUp(_: Double)
    val down = math.nextDown(_: Double)
    assertEquals(o(T.accept).decision, MatchOutcome.Accepted)
    assertEquals(o(down(T.accept)).reasonCode, "LLM_ELIGIBLE")
    assertEquals(o(T.reject).reasonCode, "SCORE_UNRESOLVED")
    assertEquals(o(down(T.reject)).decision, MatchOutcome.Rejected)
    assertEquals(o(T.llmBandMin).reasonCode, "LLM_ELIGIBLE")
    assertEquals(o(down(T.llmBandMin)).reasonCode, "SCORE_UNRESOLVED")
    assertEquals(o(up(T.reject)).decision, MatchOutcome.Unresolved)
    assertEquals(o(up(T.accept)).decision, MatchOutcome.Accepted)
  }

  test("score is logistic over present weighted features only") {
    assertEqualsDouble(
      ScoringPolicy.score(P.researcher, Map.empty),
      ScoringPolicy.logistic(-5.0),
      1e-12
    )
    val s = ScoringPolicy.score(P.researcher, Map(Features.R.NameForm -> 1.0, "unweighted" -> 9.0))
    assertEqualsDouble(s, ScoringPolicy.logistic(-3.0), 1e-12)
  }

  test("policy digest is pinned: a value change without a new version fails") {
    // Re-pinned in ER-B1R2: the digest now covers the er-pipeline-v1 rule parameters (MINOR-3).
    // Re-pinned in ER-B1R3a (item 1, generic-work cap): was aec03d0f...995ee.
    // Re-pinned in ER-B1R4 (MINOR-E: DB-W1, DB-M1, DB-M2 conditions, the person-record deferral,
    // the feature caps and affiliation stopwords added): was 2e7f618b...18942.
    val pinned = Map("er-v1" -> "47477ab6730df09c465f266a59b0e362d3cdcf2a17cea7c0710ee5ee48c70320")
    assertEquals(pinned.get(P.version), Some(ScoringPolicy.digest(P)))
    val changed = P.copy(researcher = P.researcher.copy(bias = -4.0))
    assertNotEquals(ScoringPolicy.digest(changed), ScoringPolicy.digest(P))
  }

  test("NIT-R4: of differing duplicate candidates the kept copy does not depend on input order") {
    val a = Fixtures.MentionCandidate
    val b = a.copy(features = Map("sameSource" -> 1.0, "blockKeyCount" -> 1.0))
    def kept(cs: Vector[MatchCandidate]) =
      CuratedIndex.build(cs, Vector.empty, Vector.empty, Vector.empty, Vector.empty)
    val x = kept(Vector(a, b))
    val y = kept(Vector(b, a))
    assertEquals(x.candidates, y.candidates)
    assertEquals(x.errors.size, 1)
  }

  test("NIT-R6: openalex W and openalex A conflict-group hits") {
    val (k1, k2) = ("conf/example/OaA", "conf/example/OaB")
    val wocc = Vector(
      Fixtures.workOcc(k1, "openalex", "W1"),
      Fixtures.workOcc(k2, "openalex", "W1"),
      Fixtures.workOcc(k1, "doi", "10.1000/p"),
      Fixtures.workOcc(k2, "doi", "10.1000/q")
    )
    assertEquals(
      ConflictGroups.detect(wocc).groupKeys,
      Set("openalex:W1")
    )
    val aocc = Vector(
      Fixtures.authorOcc(k1, 1, "openalex", "A7"),
      Fixtures.authorOcc(k2, 1, "openalex", "A7"),
      Fixtures.authorOcc(k1, 1, "orcid", Fixtures.OrcidA),
      Fixtures.authorOcc(k2, 1, "orcid", Fixtures.OrcidB)
    )
    assertEquals(ConflictGroups.detect(aocc).groupKeys, Set("openalex:A7"))
    assert(
      ExactPolicy
        .groupKeyOf(scholarchain.er.exact.ExactNamespace.OpenAlexWork, "W1")
        .contains("openalex:W1")
    )
  }
}
