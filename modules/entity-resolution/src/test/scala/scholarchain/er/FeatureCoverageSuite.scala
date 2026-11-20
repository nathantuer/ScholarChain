package scholarchain.er

import scholarchain.core.model.SourceType
import scholarchain.er.exact.IdentifierSet
import scholarchain.er.features.{FeatureVector, Features, MentionView, Similarity, WorkView}
import scholarchain.er.normalize.{CompareNormalization, ParsedName}

/**
 * ER-B1R3a item 2 (review R-ER-B1 MAJOR-3): per-feature tests of `er-features-v1`, each with a
 * present value, the missing case (omitted, with its `MISSING_` reason code) and an edge case.
 * Synthetic values only.
 */
class FeatureCoverageSuite extends munit.FunSuite {

  import Features.{R, W}

  private def name(s: String): ParsedName = Fixtures.right(CompareNormalization.parseName(s))

  private def mv(id: String, n: String = "Jane Doe"): MentionView = MentionView(
    mentionId = id,
    source = Some(SourceType.Dblp),
    sourceWorkId = None,
    workId = None,
    position = None,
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

  private def wv(id: String): WorkView =
    WorkView(id, Some(SourceType.Dblp), None, None, None, None, None, IdentifierSet.empty)

  private def r(l: MentionView, rr: MentionView): FeatureVector =
    Features.researcher(l, rr, Map.empty)

  private def w(l: WorkView, rr: WorkView): FeatureVector = Features.work(l, rr, Map.empty)

  private def assertMissing(f: FeatureVector, feature: String): Unit = {
    assert(!f.values.contains(feature), s"$feature must be omitted")
    assert(f.missing.contains(feature), s"$feature must be listed as missing")
    assert(f.missingCodes.contains(Features.missingCode(feature)), Features.missingCode(feature))
  }

  private val L = "m-left"
  private val Rt = "m-right"

  // --- order.* ---------------------------------------------------------------------------------

  test("order.positionEqual: equal 1, different 0, missing when a position is unknown") {
    def at(p: Option[Int], q: Option[Int]) =
      r(mv(L).copy(position = p), mv(Rt).copy(position = q))
    assertEquals(at(Some(2), Some(2)).values(R.OrderPosition), 1.0)
    assertEquals(at(Some(1), Some(2)).values(R.OrderPosition), 0.0)
    assertMissing(at(Some(1), None), R.OrderPosition)
    assertEquals(Features.missingCode(R.OrderPosition), "MISSING_ORDER_POSITION_EQUAL")
  }

  test("order.relativePositionDistance: values, n = 1, and positions outside 1..n (NIT-4)") {
    def at(p: Int, n: Int, q: Int, m: Int) =
      r(
        mv(L).copy(position = Some(p), authorCount = Some(n)),
        mv(Rt).copy(position = Some(q), authorCount = Some(m))
      )
    assertEqualsDouble(at(2, 3, 1, 3).values(R.OrderRelative), 0.5, 1e-12)
    assertEqualsDouble(at(3, 3, 1, 5).values(R.OrderRelative), 1.0, 1e-12)
    // n = 1: the single author is at relative position 0.
    assertEquals(at(1, 1, 1, 1).values(R.OrderRelative), 0.0)
    assertEquals(at(1, 1, 4, 4).values(R.OrderRelative), 1.0)
    // NIT-4: a position outside 1..n is inconsistent evidence and is omitted.
    for ((p, n) <- Seq((4, 3), (0, 3), (-1, 3), (2, 1))) {
      val f = at(p, n, 1, 3)
      assertMissing(f, R.OrderRelative)
      assertEquals(f.values(R.OrderPosition), if (p == 1) 1.0 else 0.0, s"position $p of $n")
    }
    assertMissing(
      r(mv(L).copy(position = Some(1)), mv(Rt).copy(position = Some(1))),
      R.OrderRelative
    )
    assertEquals(
      Features.missingCode(R.OrderRelative),
      "MISSING_ORDER_RELATIVE_POSITION_DISTANCE"
    )
  }

  // --- affiliation.* ---------------------------------------------------------------------------

  test("affiliation.institutionJaccard: overlap, disjoint, and missing when a side has none") {
    def at(a: Vector[String], b: Vector[String]) =
      r(mv(L).copy(institutionIds = a), mv(Rt).copy(institutionIds = b))
    assertEqualsDouble(
      at(Vector("i1", "i2"), Vector("i2", "i3")).values(R.AffInstitution),
      1.0 / 3,
      1e-12
    )
    assertEquals(at(Vector("i1"), Vector("i9")).values(R.AffInstitution), 0.0)
    assertEquals(at(Vector("i1", "i1"), Vector("i1")).values(R.AffInstitution), 1.0)
    assertMissing(at(Vector("i1"), Vector.empty), R.AffInstitution)
    assertMissing(at(Vector.empty, Vector.empty), R.AffInstitution)
  }

  test("affiliation.textTokenJaccard: stopwords removed; stopword-only text counts as missing") {
    def at(a: Vector[String], b: Vector[String]) =
      r(mv(L).copy(affiliationTexts = a), mv(Rt).copy(affiliationTexts = b))
    val same = at(
      Vector("University of Toronto, Department of Computer Science"),
      Vector("Dept. Computer Science, Univ. Toronto")
    )
    assertEquals(same.values(R.AffText), 1.0)
    val half = at(Vector("Toronto Graph Group"), Vector("Toronto"))
    assertEqualsDouble(half.values(R.AffText), 1.0 / 3, 1e-12)
    assertEquals(at(Vector("Toronto"), Vector("Kyoto")).values(R.AffText), 0.0)
    assertMissing(at(Vector("University of Science and Technology"), Vector("Toronto")), R.AffText)
    assertMissing(at(Vector("Toronto"), Vector.empty), R.AffText)
    assertEquals(Features.missingCode(R.AffText), "MISSING_AFFILIATION_TEXT_TOKEN_JACCARD")
  }

  // --- venue.* (researcher and work) -----------------------------------------------------------

  test("venue.idEqual and venue.nameTokenJaccard: values, missing and a no-word name") {
    def at(ids: (Option[String], Option[String]), ns: (Option[String], Option[String])) =
      r(
        mv(L).copy(venueId = ids._1, venueName = ns._1),
        mv(Rt).copy(venueId = ids._2, venueName = ns._2)
      )
    val f = at(
      (Some("ven-x"), Some("ven-x")),
      (Some("Graph Theory Conference"), Some("Conference Graph Theory Workshop"))
    )
    assertEquals(f.values(R.VenueId), 1.0)
    assertEqualsDouble(f.values(R.VenueName), 0.75, 1e-12)
    val g = at((Some("ven-x"), Some("ven-y")), (Some("Alpha"), Some("Beta")))
    assertEquals(g.values(R.VenueId), 0.0)
    assertEquals(g.values(R.VenueName), 0.0)
    val m = at((Some("ven-x"), None), (None, Some("Beta")))
    assertMissing(m, R.VenueId)
    assertMissing(m, R.VenueName)
    assertMissing(at((None, None), (Some("!!!"), Some("???"))), R.VenueName)
    val wf = w(
      wv("a").copy(venueId = Some("v1"), venueName = Some("Graph Days")),
      wv("b").copy(venueId = Some("v2"), venueName = Some("Graph Days"))
    )
    assertEquals(wf.values(W.VenueId), 0.0)
    assertEquals(wf.values(W.VenueName), 1.0)
    assertMissing(w(wv("a"), wv("b")), W.VenueId)
    assertMissing(w(wv("a"), wv("b")), W.VenueName)
  }

  // --- coauthor.* ------------------------------------------------------------------------------

  test("coauthor.*: shared coauthors present; a team holding only the pair counts as missing") {
    def team(self: String, others: String*) =
      Some((self, Some(name("Jane Doe"))) +: others.toVector.map(o => (s"t-$o", Some(name(o)))))
    val f = r(
      mv(L).copy(team = team(L, "Ali Kaya", "Mei Lin")),
      mv(Rt).copy(team = team(Rt, "Ali Kaya", "Bo Chen"))
    )
    assertEqualsDouble(f.values(R.CoauthorJaccard), 1.0 / 3, 1e-12)
    assertEquals(f.values(R.CoauthorShared), 1.0)
    // Only the pair itself: both mentions on one team, nothing else.
    val pairOnly = Some(Vector((L, Some(name("Jane Doe"))), (Rt, Some(name("Jane Doe")))))
    val p = r(mv(L).copy(team = pairOnly), mv(Rt).copy(team = pairOnly))
    assertMissing(p, R.CoauthorJaccard)
    assertMissing(p, R.CoauthorShared)
    // Single-author works (each team holds only its own mention).
    val solo = r(mv(L).copy(team = team(L)), mv(Rt).copy(team = team(Rt)))
    assertMissing(solo, R.CoauthorJaccard)
    assertMissing(solo, R.CoauthorShared)
    // Coauthors whose names do not parse are not evidence.
    val unparsed = Some(Vector((L, Some(name("Jane Doe"))), ("t-x", None)))
    assertMissing(r(mv(L).copy(team = unparsed), mv(Rt).copy(team = unparsed)), R.CoauthorJaccard)
    // The shared count is capped.
    val many =
      Seq("Ann Abel", "Ben Bader", "Cy Cole", "Di Dunn", "Ed Ewing", "Flo Ford", "Gus Gray")
    val c = r(mv(L).copy(team = team(L, many*)), mv(Rt).copy(team = team(Rt, many*)))
    assertEquals(c.values(R.CoauthorShared), Features.SharedCoauthorCap.toDouble)
  }

  // --- title.* and work.* ----------------------------------------------------------------------

  test("title.tokenJaccard and title.levenshteinSimilarity values, and missing titles") {
    val f = w(
      wv("a").copy(title = Some("graph algorithms")),
      wv("b").copy(title = Some("graph algorithms survey"))
    )
    assertEquals(f.values(W.TitleEqual), 0.0)
    assertEqualsDouble(f.values(W.TitleJaccard), 2.0 / 3, 1e-12)
    assertEqualsDouble(f.values(W.TitleChars), 1.0 - 7.0 / 23, 1e-12)
    val same = w(wv("a").copy(title = Some("trees")), wv("b").copy(title = Some("trees")))
    assertEquals(same.values(W.TitleJaccard), 1.0)
    assertEquals(same.values(W.TitleChars), 1.0)
    val disjoint = w(wv("a").copy(title = Some("abc")), wv("b").copy(title = Some("xyz")))
    assertEquals(disjoint.values(W.TitleJaccard), 0.0)
    assertEquals(disjoint.values(W.TitleChars), 0.0)
    val m = w(wv("a").copy(title = Some("trees")), wv("b"))
    Seq(W.TitleEqual, W.TitleJaccard, W.TitleChars).foreach(assertMissing(m, _))
    assertEquals(Features.missingCode(W.TitleChars), "MISSING_TITLE_LEVENSHTEIN_SIMILARITY")
  }

  test("work.authorCountRatio: smaller over larger; missing for unknown or empty author lists") {
    def names(xs: String*) = Some(xs.toVector.map(x => Some(name(x))))
    def at(a: Option[Vector[Option[ParsedName]]], b: Option[Vector[Option[ParsedName]]]) =
      w(wv("a").copy(authors = a), wv("b").copy(authors = b))
    val f = at(names("Ann Roe", "Bob Poe"), names("Ann Roe", "Bob Poe", "Cy Doe", "Di Fox"))
    assertEquals(f.values(W.AuthorCount), 0.5)
    assertEquals(f.values(W.AuthorSurnames), 0.5)
    assertEquals(at(names("Ann Roe"), names("Bo Lee")).values(W.AuthorCount), 1.0)
    assertMissing(at(names("Ann Roe"), None), W.AuthorCount)
    val empty = at(Some(Vector.empty), names("Ann Roe"))
    assertMissing(empty, W.AuthorCount)
    assertMissing(empty, W.AuthorSurnames)
    assertEquals(Features.missingCode(W.AuthorCount), "MISSING_WORK_AUTHOR_COUNT_RATIO")
  }

  test("surname agreement with unparsable names: they never agree, and names that fail parse") {
    assert(CompareNormalization.parseName("   ").isLeft)
    val doe = Some(name("Ann Doe"))
    val f = w(
      wv("a").copy(authors = Some(Vector(doe, None))),
      wv("b").copy(authors = Some(Vector(doe, None)))
    )
    // Position 2 is unparsable on both sides: it does not count as agreement.
    assertEquals(f.values(W.AuthorSurnames), 0.5)
    assertEquals(f.values(W.AuthorCount), 1.0)
    val none = w(
      wv("a").copy(authors = Some(Vector(None))),
      wv("b").copy(authors = Some(Vector(None)))
    )
    assertEquals(none.values(W.AuthorSurnames), 0.0)
    // A researcher whose name does not parse has no name features.
    val g = r(mv(L).copy(name = None), mv(Rt))
    Seq(R.NameForm, R.NameSurname, R.NameGiven, R.NameGivenFull, R.NameSuffix)
      .foreach(assertMissing(g, _))
  }

  // --- Unicode supplementary characters --------------------------------------------------------

  test("Jaro-Winkler and Levenshtein count supplementary characters as one code point each") {
    def cp(i: Int) = new String(Character.toChars(i))
    val dA = cp(0x1d538) // MATHEMATICAL DOUBLE-STRUCK CAPITAL A, two UTF-16 units
    val dB = cp(0x1d539)
    assertEquals(dA.length, 2)
    assertEquals(Similarity.levenshtein(dA, dB), 1)
    assertEquals(Similarity.levenshteinSimilarity(dA + "x", dB + "x"), 0.5)
    assertEquals(Similarity.levenshtein(dA + "bc", "abc"), 1)
    assertEquals(Similarity.jaro(dA + dB, dA + dB), 1.0)
    assertEqualsDouble(
      Similarity.jaroWinkler(dA + "bc", dA + "bd"),
      Similarity.jaroWinkler("abc", "abd"),
      1e-12
    )
    // Two emoji that share a UTF-16 high surrogate are still different code points.
    val e1 = cp(0x1f600)
    val e2 = cp(0x1f601)
    assertEquals(e1.charAt(0), e2.charAt(0))
    assertEquals(Similarity.jaro(e1, e2), 0.0)
    assertEquals(Similarity.jaroWinkler(e1, e2), 0.0)
    assertEquals(Similarity.levenshteinSimilarity(e1, e2), 0.0)
  }
}
