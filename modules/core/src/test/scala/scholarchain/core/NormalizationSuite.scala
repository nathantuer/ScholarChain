package scholarchain.core

import scholarchain.core.normalize.{BlockingKeys, TextNormalization}

/** Shared title and name normalization and blocking keys (CONTRACTS.md sections 2.2 and 2.3). */
class NormalizationSuite extends munit.FunSuite {

  private def title(s: String) = TextNormalization.title(s)
  private def name(s: String) = TextNormalization.name(s)

  /**
   * The code point `cp` as a string. Invisible inputs (format characters, no-break and other
   * non-ASCII spaces, line separators) are built with it, so that no raw invisible character is in
   * this source file (review R-P11-1A F5).
   */
  private def ch(cp: Int): String = new String(Character.toChars(cp))

  // ---------------------------------------------------------------------------------------------
  // Titles.
  // ---------------------------------------------------------------------------------------------

  test("title: the frozen sample's normalizedTitle is what the rule produces") {
    assertEquals(title(Samples.workRecord.title), Right(Samples.workRecord.normalizedTitle))
  }

  test("title: NFC and NFD inputs give equal output; diacritics are kept") {
    val composed = "Café Résumés"
    val decomposed = "Café Résumés"
    assertEquals(title(composed), title(decomposed))
    assertEquals(title(composed), Right("café résumés"))
  }

  test("title: DTD-entity-decoded text (as the XML parser delivers it) normalizes as text") {
    // DBLP writes M&uuml;ller; the parser delivers the decoded letter.
    assertEquals(title("Müller's Theorem"), Right("müller s theorem"))
  }

  test("title: markup tags are removed, keeping their text; tag-like text is not a tag") {
    assertEquals(title("<i>Deep</i> Learning of H<sub>2</sub>O"), Right("deep learning of h2o"))
    assertEquals(
      title("""A <jats:italic>Study</jats:italic> of <span class="x">Graphs</span><br/>"""),
      Right("a study of graphs")
    )
    assertEquals(title("<mml:math><mml:mi>x</mml:mi></mml:math>-Trees"), Right("x trees"))
    // `<b and c>` has attributes without values: not a tag; its characters become spaces.
    assertEquals(title("If a<b and c>d"), Right("if a b and c d"))
  }

  test("title: entities are decoded exactly once") {
    assertEquals(title("Rock &amp; Roll"), Right("rock roll"))
    assertEquals(title("caf&#233; &#xE9;t&#xe9;"), Right("café été"))
    // `&amp;lt;` decodes once to the text `&lt;`, which is not decoded again.
    assertEquals(title("a &amp;lt; b"), Right("a lt b"))
    // Invalid references stay as text.
    assertEquals(title("x &#0; y &#xD800; z"), Right("x 0 y xd800 z"))
  }

  test("title: punctuation, symbols, controls and every kind of whitespace collapse") {
    assertEquals(
      title("  Graphs:\tA" + ch(0xa0) + "Survey—(2nd ed.) " + ch(0x2028) + " C++ & © 2020!  "),
      Right("graphs a survey 2nd ed c 2020")
    )
    // Soft hyphen and zero-width space (format characters) are removed, not spaced.
    assertEquals(title("opti" + ch(0xad) + "miza" + ch(0x200b) + "tion"), Right("optimization"))
    assertEquals(title("Straße"), Right("straße"), "no full case folding")
    assertEquals(title("İstanbul"), title("i̇stanbul"))
  }

  test("title: blank input, or input that normalizes to nothing, is rejected") {
    assert(title("").isLeft)
    assert(title(" \t\n").isLeft)
    assert(title("<i></i>").left.exists(_.contains("normalizes to the empty string")))
    assert(title("?!").isLeft)
  }

  private val corpus = Vector(
    "A Synthetic Study of Coauthorship Contracts",
    "<i>Deep</i> Learning of H<sub>2</sub>O",
    "Café &amp; Résumé",
    "İstanbul ßTRASSE ΣΟΦΙΑ",
    "a &amp;lt; b",
    "x" + ch(0xa0) + ch(0x2003) + "y" + ch(0x200b) + "z"
  )

  test("title and name normalization are idempotent") {
    corpus.foreach { s =>
      val t = title(s).toOption.get
      assertEquals(title(t), Right(t), s)
      val n = name(s).toOption.get
      assertEquals(name(n), Right(n), s)
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Names.
  // ---------------------------------------------------------------------------------------------

  test("name: the frozen samples' normalizedName values are what the rule produces") {
    Samples.workRecord.authors.foreach(m => assertEquals(name(m.rawName), Right(m.normalizedName)))
  }

  test("name: DBLP disambiguation suffixes are preserved, never stripped") {
    assertEquals(name("Irene Cheng 0001"), Right("irene cheng 0001"))
    assertNotEquals(name("Irene Cheng 0001"), name("Irene Cheng"))
    assertNotEquals(name("Irene Cheng 0001"), name("Irene Cheng 0002"))
  }

  test("name: NFC and NFD equal; diacritics and punctuation kept; whitespace collapsed") {
    assertEquals(name("José Müller"), name("José Müller"))
    assertEquals(
      name("  José" + ch(0xa0) + "\t Müller-O'Brien,  Jr.  "),
      Right("josé müller-o'brien, jr.")
    )
    assertNotEquals(name("José Müller"), name("Jose Muller"), "no diacritic folding")
  }

  test("name: format characters that some scripts need are kept") {
    val withZwnj = "می" + ch(0x200c) + "خواهم"
    assertEquals(name(withZwnj), Right(withZwnj))
  }

  test("name: blank input is rejected") {
    assert(name("").isLeft)
    assert(name(ch(0xa0) + " \t").isLeft)
  }

  // ---------------------------------------------------------------------------------------------
  // Blocking keys.
  // ---------------------------------------------------------------------------------------------

  private def key(s: String) = BlockingKeys.surnameInitial(s)

  test("surname-initial key: versioned function name; name orders agree") {
    assertEquals(key("Alex Sample"), Right("name-surname-initial-v1:sample a"))
    assertEquals(key("Jan van der Berg"), Right("name-surname-initial-v1:berg j"))
    assertEquals(key("van der Berg, Jan"), key("Jan van der Berg"))
    assertEquals(key("J. R. R. Tolkien"), Right("name-surname-initial-v1:tolkien j"))
    assertEquals(key("Plato"), Right("name-surname-initial-v1:plato"))
  }

  test("surname-initial key: folds diacritics for blocking only") {
    assertEquals(key("Hans Müller"), Right("name-surname-initial-v1:muller h"))
    assertEquals(key("Müller, Hans"), key("Hans Müller"))
    assertEquals(key("Łukasz Kowalski"), Right("name-surname-initial-v1:kowalski l"))
    assertEquals(key("Søren Kierkegaard"), Right("name-surname-initial-v1:kierkegaard s"))
    assertEquals(key("Jean-Pierre O'Brien"), Right("name-surname-initial-v1:obrien j"))
    // The normalized name keeps its diacritics.
    assertEquals(name("Hans Müller"), Right("hans müller"))
  }

  test("surname-initial key: a DBLP suffix is ignored by the key, never by the name") {
    assertEquals(key("Irene Cheng 0001"), key("Irene Cheng"))
    assertEquals(key("Irene Cheng 0001"), Right("name-surname-initial-v1:cheng i"))
    assertNotEquals(name("Irene Cheng 0001"), name("Irene Cheng"))
    // A lone four-digit token is not treated as a suffix.
    assertEquals(key("0001"), Right("name-surname-initial-v1:0001"))
  }

  test("surname-initial key: rejects blank input and names without a surname token") {
    assert(key("").isLeft)
    assert(key("--- , ---").isLeft)
  }

  test("title keys: prefix and tokens are folded, versioned and deterministic") {
    val t = "<i>Café</i> Graphs: A Study of Graphs"
    assertEquals(BlockingKeys.titlePrefix(t, 3), Right("title-prefix3-v1:cafe graphs a"))
    assertEquals(BlockingKeys.titlePrefix("Short", 3), Right("title-prefix3-v1:short"))
    assert(BlockingKeys.titlePrefix(t, 0).isLeft)
    assertEquals(
      BlockingKeys.titleTokens(t, 5),
      Right(Vector("title-token-v1:graphs", "title-token-v1:study"))
    )
    assertEquals(BlockingKeys.titleTokens("A b", 5), Right(Vector.empty))
    assert(BlockingKeys.titleTokens(t, 0).isLeft)
    assertEquals(BlockingKeys.titlePrefix(t, 3), BlockingKeys.titlePrefix(t, 3))
  }

  test("every key the core functions produce is syntactically valid") {
    val keys = Vector("Alex Sample", "Irene Cheng 0001", "van der Berg, Jan").map(key) ++
      Vector(BlockingKeys.titlePrefix(Samples.workRecord.title, 2)) ++
      BlockingKeys.titleTokens(Samples.workRecord.title, 1).toOption.get.map(Right(_))
    keys.foreach(k => assertEquals(BlockingKeys.syntaxError(k.toOption.get), None, k.toString))
    assertEquals(BlockingKeys.Version, "blocking-keys-v1")
  }

  test("block key syntax rejects missing function, bad function name, empty or padded value") {
    assert(BlockingKeys.syntaxError("plain").isDefined)
    assert(BlockingKeys.syntaxError("name:x").isDefined, "function must carry -v<version>")
    assert(BlockingKeys.syntaxError("name-v1:").isDefined)
    assert(BlockingKeys.syntaxError("name-v1: x").isDefined)
    assert(BlockingKeys.syntaxError("name-v1:a\nb").isDefined)
    assertEquals(BlockingKeys.syntaxError("coauthor-context-v2:x:y"), None)
  }

  // ---------------------------------------------------------------------------------------------
  // Review A m1: no key with an empty value.
  // ---------------------------------------------------------------------------------------------

  test("m1: a title made only of combining marks gives no title-prefix key (Left)") {
    val marks = "́̂ ̈⃝"
    // The normalized title keeps marks, so it is non-empty; the fold removes them.
    assert(title(marks).isRight, title(marks).toString)
    val r = BlockingKeys.titlePrefix(marks, 3)
    assert(r.isLeft, r.toString)
    assert(r.left.exists(_.contains("no usable word")), r.toString)
    assertEquals(BlockingKeys.titleTokens(marks, 1), Right(Vector.empty))
    assert(BlockingKeys.surnameInitial(marks).isLeft)
  }

  test("m1: a title made only of format characters is rejected") {
    val fmt = Seq(0x200b, 0xad, 0x200d, 0x2060, 0xfeff).map(ch).mkString
    assert(title(fmt).isLeft)
    assert(BlockingKeys.titlePrefix(fmt, 2).isLeft)
    assert(BlockingKeys.titleTokens(fmt, 1).isLeft)
  }

  test("m1: a title made only of punctuation is rejected") {
    val punct = "?!... --- ( ) [ ] / \\ * & ; :"
    assert(BlockingKeys.titlePrefix(punct, 2).isLeft)
    assert(BlockingKeys.titleTokens(punct, 1).isLeft)
  }

  test("m1: a title made only of short words keeps a valid prefix and no token keys") {
    val short = "A b, C! d"
    val p = BlockingKeys.titlePrefix(short, 3)
    assertEquals(p, Right("title-prefix3-v1:a b c"))
    assertEquals(BlockingKeys.syntaxError(p.toOption.get), None)
    assertEquals(BlockingKeys.titleTokens(short, 3), Right(Vector.empty))
  }

  test("m1: marks mixed with letters fold to the letters; every produced key is valid") {
    val inputs = Vector(
      "́Café ̈",
      "́ ̂ Ab",
      "é̂̃",
      ch(0x200b) + "A" + ch(0x200b) + " ́",
      "İstanbul Iğdır",
      "ǅemal ß"
    )
    inputs.foreach { t =>
      (1 to 4).foreach { n =>
        BlockingKeys.titlePrefix(t, n).foreach { k =>
          assertEquals(BlockingKeys.syntaxError(k), None, k)
          assert(!k.endsWith(":"), k)
        }
      }
      BlockingKeys
        .titleTokens(t, 1)
        .foreach(_.foreach { k =>
          assertEquals(BlockingKeys.syntaxError(k), None, k)
        })
    }
    assertEquals(BlockingKeys.titlePrefix("́ ̂ Ab", 2), Right("title-prefix2-v1:ab"))
  }

  // ---------------------------------------------------------------------------------------------
  // Review A n4: the JVM default locale does not change any result.
  // ---------------------------------------------------------------------------------------------

  private val localeInputs = Vector(
    "TITLE WITH I AND İ AND ı",
    "IŞIK İzmir DİYARBAKIR",
    "Irene Cheng 0001",
    "Ömer Iğdırlı",
    "INFORMATION Retrieval ıI",
    "Dupont, Jean-Pierre"
  )

  private def everything(): Vector[String] =
    localeInputs.flatMap { s =>
      Vector(
        title(s).toString,
        name(s).toString,
        BlockingKeys.fold(s),
        BlockingKeys.surnameInitial(s).toString,
        BlockingKeys.titlePrefix(s, 3).toString,
        BlockingKeys.titleTokens(s, 2).toString,
        scholarchain.core.ids.AbstractRefs.pct(s)
      )
    }

  private def underDefaultLocale[A](l: java.util.Locale)(body: => A): A = {
    import java.util.Locale.Category
    val saved = java.util.Locale.getDefault
    val savedDisplay = java.util.Locale.getDefault(Category.DISPLAY)
    val savedFormat = java.util.Locale.getDefault(Category.FORMAT)
    try {
      java.util.Locale.setDefault(l)
      body
    } finally {
      java.util.Locale.setDefault(saved)
      java.util.Locale.setDefault(Category.DISPLAY, savedDisplay)
      java.util.Locale.setDefault(Category.FORMAT, savedFormat)
    }
  }

  test("n4: normalization and blocking give the same results under tr and az default locales") {
    val before = java.util.Locale.getDefault
    val baseline = underDefaultLocale(java.util.Locale.ROOT)(everything())
    Vector(java.util.Locale.forLanguageTag("tr-TR"), java.util.Locale.forLanguageTag("az-AZ"))
      .foreach { l =>
        val (results, upperIUnderLocale) = underDefaultLocale(l) {
          (everything(), "I".toLowerCase)
        }
        // The locale really was active: default lower-casing of I gives dotless ı.
        assertEquals(upperIUnderLocale, "ı", l.toString)
        assertEquals(results, baseline, l.toString)
      }
    // Spot checks: I lower-cases to i (not ı), as under Locale.ROOT.
    underDefaultLocale(java.util.Locale.forLanguageTag("tr-TR")) {
      assertEquals(title("INFORMATION"), Right("information"))
      assertEquals(name("IRENE CHENG"), Right("irene cheng"))
      assertEquals(
        BlockingKeys.surnameInitial("IRENE ISIK"),
        Right("name-surname-initial-v1:isik i")
      )
    }
    assertEquals(java.util.Locale.getDefault, before, "the default locale was restored")
  }
}
