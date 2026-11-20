package scholarchain.er

import scholarchain.er.normalize.{CompareNormalization as N, GivenPart, NameCompare, NameOrder}

/** `er-compare-norm-v1`: Unicode, punctuation, titles, DOI and name parsing (ER.md section 3). */
class CompareNormalizationSuite extends munit.FunSuite {

  private def parse(s: String) = Fixtures.right(N.parseName(s))

  test("version label is er-compare-norm-v1") {
    assertEquals(N.Version, "er-compare-norm-v1")
  }

  test("NFKC folds full-width letters to ASCII") {
    assertEquals(N.text("Ｊｏｈｎ Ｄｏｅ"), "john doe")
  }

  test("combining and precomposed characters compare equal and fold diacritics") {
    val combining = "José Müller"
    val precomposed = "José Müller"
    assertEquals(N.text(combining), N.text(precomposed))
    assertEquals(N.text(precomposed), "jose muller")
  }

  test("case folding handles sharp s and final sigma") {
    assertEquals(N.text("STRASSE"), N.text("straße"))
    assertEquals(N.caseFold("ς"), "σ")
  }

  test("confusables: Cyrillic and Greek look-alikes inside a Latin token map to Latin") {
    // Cyrillic small a (U+0430) and Greek small omicron (U+03BF) inside Latin words.
    assertEquals(N.text("Dаvid Rοss"), "david ross")
  }

  test("confusables: a wholly Cyrillic or Greek token is not rewritten") {
    val cyr = "асе" // three Cyrillic letters only
    assertEquals(N.text(cyr), cyr)
    val greek = "ανα"
    assertEquals(N.text(greek), greek)
  }

  test("confusables before folding: Greek capital Nu in 'Nick' equals Nick, never Vick") {
    val nu = "Νick" // Greek capital Nu, then Latin "ick"
    assertEquals(N.text(nu), "nick")
    assertEquals(N.text(nu), N.text("Nick"))
    assertNotEquals(N.text(nu), N.text("Vick"))
    val parsed = Fixtures.right(N.parseName(s"$nu Doe"))
    assertEquals(parsed.givenTokens, Vector("nick"))
    // Small Greek nu is no longer mapped to v.
    assertEquals(N.Confusables.get('ν'), None)
  }

  test("confusables: Cyrillic capitals inside a Latin token map to Latin") {
    // Cyrillic capitals Ve, En, Te, Em, Ka inside Latin words.
    assertEquals(N.text("Вob"), "bob")
    assertEquals(N.text("JOНN"), "john")
    assertEquals(N.text("Тom Мark Кim"), "tom mark kim")
    assertEquals(
      Fixtures.right(N.parseName("Вob SmiТh")).form,
      Fixtures.right(N.parseName("Bob Smith")).form
    )
  }

  test("confusables: a wholly Cyrillic name, capitals included, is unchanged") {
    val name = "МАРК" // four Cyrillic capitals only
    assertEquals(N.text(name), N.caseFold(name))
    assert(
      N.text(name).forall(c => Character.UnicodeScript.of(c) == Character.UnicodeScript.CYRILLIC)
    )
    val greek = "ΝΙΚΗ" // four Greek capitals only
    assert(
      N.text(greek).forall(c => Character.UnicodeScript.of(c) == Character.UnicodeScript.GREEK)
    )
  }

  test("punctuation and whitespace collapse; format characters are removed") {
    assertEquals(N.text("  Hello,  world!!​  (2024) "), "hello world 2024")
    assertEquals(N.text("..."), "")
  }

  test("title reuses core title-norm-v1 for markup, then folds") {
    assertEquals(Fixtures.right(N.title("H<sub>2</sub>O &amp; Café")), "h2o cafe")
    assert(N.title("   ").isLeft)
    assert(N.title("<i></i>").isLeft)
  }

  test("DOI reuses the core normalizer, including prefixes and case") {
    assertEquals(Fixtures.right(N.doi("https://doi.org/10.1000/ABC")), "10.1000/abc")
    assertEquals(Fixtures.right(N.doi("doi:10.1000/abc")), "10.1000/abc")
    assert(N.doi("11.1000/abc").isLeft)
  }

  test("name order: 'Doe, J.' and 'J. Doe' have equal forms") {
    val a = parse("Doe, J.")
    val b = parse("J. Doe")
    assertEquals(a.form, b.form)
    assertEquals(a.order, NameOrder.FamilyFirst)
    assertEquals(b.order, NameOrder.GivenFirst)
    assertEquals(a.familyTokens, Vector("doe"))
    assertEquals(a.initials, Vector("j"))
  }

  test("'Last, First' and 'First Last' give the same structured name") {
    assertEquals(parse("Doe, John").form, parse("John Doe").form)
    assertEquals(parse("John Doe").givenTokens, Vector("john"))
  }

  test("dotted, run-together and spaced initials are parsed alike") {
    val expected = Vector(GivenPart("j", None), GivenPart("p", None))
    assertEquals(parse("J.P. Doe").givenParts, expected)
    assertEquals(parse("J. P. Doe").givenParts, expected)
    assertEquals(parse("JP Doe").givenParts, expected)
    assertEquals(parse("Doe, J.P.").givenParts, expected)
  }

  test("an all-upper-case name keeps short given names as names, not initials") {
    assertEquals(parse("LI WEI").givenTokens, Vector("li"))
  }

  test("hyphenated given names: 'J.-P.' and 'Jean-Pierre' share initials and are compatible") {
    val abbreviated = parse("J.-P. Dupont")
    val full = parse("Jean-Pierre Dupont")
    assertEquals(abbreviated.initials, Vector("j", "p"))
    assertEquals(full.initials, Vector("j", "p"))
    assertEquals(full.givenTokens, Vector("jean", "pierre"))
    assertEquals(abbreviated.givenTokens, Vector.empty[String])
    assert(NameCompare.givenCompatible(abbreviated, full))
    assert(NameCompare.sameFamily(abbreviated, full))
  }

  test("given-name compatibility rejects different full names with one initial") {
    assert(!NameCompare.givenCompatible(parse("Jean Dupont"), parse("John Dupont")))
    assert(NameCompare.givenCompatible(parse("J. Dupont"), parse("John Michael Dupont")))
  }

  test("DBLP suffix is removed for comparison only and kept in dblpSuffix") {
    val withSuffix = parse("Irene Cheng 0001")
    val without = parse("Irene Cheng")
    assertEquals(withSuffix.form, without.form)
    assertEquals(withSuffix.dblpSuffix, Some("0001"))
    assertEquals(without.dblpSuffix, None)
    // A lone four-digit token is not a suffix.
    assertEquals(parse("2024").familyTokens, Vector("2024"))
  }

  test("particles are left unchanged: position follows the order rule") {
    val givenFirst = parse("Jan van der Berg")
    val familyFirst = parse("van der Berg, Jan")
    assertEquals(givenFirst.familyTokens, Vector("berg"))
    assertEquals(givenFirst.givenTokens, Vector("jan", "van", "der"))
    assertEquals(familyFirst.familyTokens, Vector("van", "der", "berg"))
    assertEquals(givenFirst.surname, familyFirst.surname)
    assertNotEquals(givenFirst.form, familyFirst.form)
  }

  test("family names keep inner hyphens and drop apostrophes; Unicode dashes unify") {
    assertEquals(parse("Mary O’Brien").familyTokens, Vector("obrien"))
    assertEquals(parse("Ann Smith‐Jones").familyTokens, Vector("smith-jones"))
    assertEquals(parse("Ann Smith-Jones").form, parse("Ann Smith–Jones").form)
  }

  test("names fold diacritics, full-width forms and confusables") {
    assertEquals(parse("Jürgen Müller").form, parse("Jurgen Muller").form)
    assertEquals(parse("Ｊｏｈｎ Doe").form, parse("John Doe").form)
    assertEquals(parse("Jоhn Dоe").form, parse("John Doe").form)
  }

  test("blank names and names without a family token are rejected") {
    assert(N.parseName("  ").isLeft)
    assert(N.parseName("--").isLeft)
  }
}
