package scholarchain.er.normalize

import java.text.Normalizer
import java.util.Locale

import scholarchain.core.ids.ExternalIds
import scholarchain.core.normalize.{BlockingKeys, TextNormalization}

/**
 * Comparison normalization `er-compare-norm-v1` (entity-resolution-local, decision O2; ER.md
 * section 3). These functions produce **comparison forms only**: they never rewrite a stored
 * record, never replace core `name-norm-v1` or `title-norm-v1`, and never produce an identifier.
 * All functions are pure, deterministic and locale-independent (`Locale.ROOT`).
 */
object CompareNormalization {

  /** Version of this rule set. A rule change is a new version. */
  val Version: String = "er-compare-norm-v1"

  /**
   * The confusable map: Cyrillic and Greek letters, capital and small, that look like a Latin
   * letter. It is applied **before** case folding and only inside a **mixed-script token** (a token
   * that also contains a Latin letter), so a name written wholly in Cyrillic or Greek is never
   * rewritten into Latin. Capitals map to Latin capitals, so Greek capital Nu (`Ν`) gives `N`, and
   * small Greek nu (`ν`) is not mapped at all (it is not a `v` once case is considered).
   */
  val Confusables: Map[Char, Char] = Map(
    // Cyrillic capitals
    '\u0410' -> 'A', // А
    '\u0412' -> 'B', // В
    '\u0415' -> 'E', // Е
    '\u041A' -> 'K', // К
    '\u041C' -> 'M', // М
    '\u041D' -> 'H', // Н
    '\u041E' -> 'O', // О
    '\u0420' -> 'P', // Р
    '\u0421' -> 'C', // С
    '\u0422' -> 'T', // Т
    '\u0425' -> 'X', // Х
    '\u0423' -> 'Y', // У
    '\u0405' -> 'S', // Ѕ
    '\u0406' -> 'I', // І
    '\u0408' -> 'J', // Ј
    // Cyrillic small
    '\u0430' -> 'a', // а
    '\u0435' -> 'e', // е
    '\u043E' -> 'o', // о
    '\u0440' -> 'p', // р
    '\u0441' -> 'c', // с
    '\u0443' -> 'y', // у
    '\u0445' -> 'x', // х
    '\u043A' -> 'k', // к
    '\u0456' -> 'i', // і
    '\u0458' -> 'j', // ј
    '\u0455' -> 's', // ѕ
    '\u0501' -> 'd', // ԁ
    '\u04BB' -> 'h', // һ
    '\u04CF' -> 'l', // ӏ
    // Greek capitals
    '\u0391' -> 'A', // Α
    '\u0392' -> 'B', // Β
    '\u0395' -> 'E', // Ε
    '\u0396' -> 'Z', // Ζ
    '\u0397' -> 'H', // Η
    '\u0399' -> 'I', // Ι
    '\u039A' -> 'K', // Κ
    '\u039C' -> 'M', // Μ
    '\u039D' -> 'N', // Ν
    '\u039F' -> 'O', // Ο
    '\u03A1' -> 'P', // Ρ
    '\u03A4' -> 'T', // Τ
    '\u03A5' -> 'Y', // Υ
    '\u03A7' -> 'X', // Χ
    // Greek small
    '\u03BF' -> 'o', // ο
    '\u03B1' -> 'a', // α
    '\u03B9' -> 'i', // ι
    '\u03BA' -> 'k', // κ
    '\u03C1' -> 'p' // ρ
  )

  /** Hyphen and dash code points mapped to ASCII `-` in names. */
  private val Hyphens: Set[Char] =
    Set('‐', '‑', '‒', '–', '—', '−', '﹣', '－')

  /** Apostrophe-like code points mapped to ASCII `'` in names. */
  private val Apostrophes: Set[Char] = Set('’', '‘', 'ʼ', '`', '´', '＇')

  private def nfkc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC)

  /**
   * Full case folding approximation: upper-case then lower-case with `Locale.ROOT`, so `ß` gives
   * `ss` and final sigma `ς` gives `σ`.
   */
  def caseFold(s: String): String = s.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT)

  /**
   * Diacritic folding: NFD, every mark (`M*`) removed, then the core blocking fold table
   * (`BlockingKeys.FoldTable`: `ł` l, `ø` o, `æ` ae, and so on), then NFC. Reuses core
   * `BlockingKeys.fold`, which also lower-cases.
   */
  def diacriticFold(s: String): String = BlockingKeys.fold(s)

  private def isLatinLetter(cp: Int): Boolean =
    Character.isLetter(cp) && Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN

  /** Applies [[Confusables]] to one token when the token also contains a Latin letter. */
  def unconfuseToken(token: String): String =
    if (token.codePoints().anyMatch(cp => isLatinLetter(cp)) && token.exists(Confusables.contains))
      token.map(c => Confusables.getOrElse(c, c))
    else token

  private def isLetterOrNumber(cp: Int): Boolean =
    Character.isLetter(cp) || Character.isDigit(cp) || Character.getType(
      cp
    ) == Character.OTHER_NUMBER || Character.getType(cp) == Character.LETTER_NUMBER

  /** Replaces every code point for which `keep` is false with a space; drops format (`Cf`). */
  private def spaced(s: String, keep: Int => Boolean): String = {
    val sb = new java.lang.StringBuilder(s.length)
    s.codePoints().forEach { cp =>
      if (Character.getType(cp) == Character.FORMAT) ()
      else if (keep(cp)) sb.appendCodePoint(cp)
      else sb.append(' ')
    }
    sb.toString
  }

  private def tokens(s: String): Vector[String] = s.split(' ').toVector.filter(_.nonEmpty)

  private val LetterRun = "[\\p{L}\\p{M}\\p{N}]+".r

  /**
   * Applies [[unconfuseToken]] to every maximal run of letters, marks and numbers of `s`, before
   * any case folding, so capital look-alikes are seen in their original case.
   */
  def unconfuse(s: String): String =
    LetterRun.replaceAllIn(
      s,
      m => scala.util.matching.Regex.quoteReplacement(unconfuseToken(m.matched))
    )

  /**
   * Comparison text (`er-compare-norm-v1`): NFKC (full-width and compatibility forms), the
   * confusable map inside mixed-script tokens, case folding, diacritic folding, then every code
   * point that is not a letter or number becomes a space (format characters are removed) and runs
   * of spaces collapse. The result may be empty (for example for punctuation only).
   */
  def text(raw: String): String = {
    val folded = diacriticFold(caseFold(unconfuse(nfkc(raw))))
    tokens(spaced(folded, isLetterOrNumber)).mkString(" ")
  }

  /**
   * Comparison title: core `title-norm-v1` (`TextNormalization.title`, which removes markup and
   * decodes entities; not duplicated here), then [[text]]. Rejects a title that is blank or has no
   * letter or number left.
   */
  def title(raw: String): Either[String, String] =
    TextNormalization.title(raw).flatMap { t =>
      val out = text(t)
      if (out.isEmpty) Left(s"title '$raw' has no comparable word") else Right(out)
    }

  /** DOI comparison form: core `ExternalIds.normalizeDoi` (prefixes, case), reused unchanged. */
  def doi(raw: String): Either[String, String] = ExternalIds.normalizeDoi(raw)

  // -----------------------------------------------------------------------------------------------
  // Names
  // -----------------------------------------------------------------------------------------------

  private val DblpSuffix = "^[0-9]{4}$".r

  /** Folds one name piece: confusables, case fold, diacritic fold, letters and digits only. */
  private def foldPiece(piece: String, keepHyphen: Boolean): String = {
    val f = diacriticFold(caseFold(unconfuse(piece)))
    val sb = new java.lang.StringBuilder(f.length)
    f.codePoints().forEach { cp =>
      if (Character.isLetterOrDigit(cp)) sb.appendCodePoint(cp)
      else if (keepHyphen && cp == '-') sb.append('-')
    }
    val out = sb.toString
    if (keepHyphen) out.split('-').filter(_.nonEmpty).mkString("-") else out
  }

  private def firstCodePoint(s: String): String = new String(Character.toChars(s.codePointAt(0)))

  /** A given part written as an initial only: the first code point of its folded form. */
  private def initialOnly(letter: String): Option[GivenPart] = {
    val f = foldPiece(letter, keepHyphen = false)
    if (f.isEmpty) None else Some(GivenPart(firstCodePoint(f), None))
  }

  private def isUpperLetters(s: String): Boolean =
    s.nonEmpty && s.forall(c => Character.isLetter(c) && Character.isUpperCase(c))

  /**
   * Parses one given-name token into parts. `-` splits hyphenated given names (`Jean-Pierre` gives
   * `jean`, `pierre`); `.` splits dotted initials (`J.P.` gives `j`, `p`); a one-letter piece is an
   * initial; a piece of two or three upper-case letters with no dot is run-together initials (`JP`)
   * unless the whole name is upper case.
   */
  private def givenParts(token: String, wholeNameUpper: Boolean): Vector[GivenPart] =
    token.split('-').toVector.filter(_.nonEmpty).flatMap { sub =>
      val dotted = sub.contains('.')
      sub.split('.').toVector.filter(_.nonEmpty).flatMap { piece =>
        val letters = piece.filter(Character.isLetterOrDigit)
        if (letters.isEmpty) Vector.empty
        else if (letters.codePointCount(0, letters.length) == 1) initialOnly(letters).toVector
        else if (!dotted && !wholeNameUpper && letters.length <= 3 && isUpperLetters(letters))
          letters.toVector.flatMap(c => initialOnly(c.toString))
        else {
          val full = foldPiece(piece, keepHyphen = false)
          if (full.isEmpty) Vector.empty else Vector(GivenPart(firstCodePoint(full), Some(full)))
        }
      }
    }

  /**
   * Parses a person name into a structured comparison form (`er-compare-norm-v1`; ER.md section 3):
   *   1. NFKC; Unicode hyphens become `-`, apostrophes `'`; whitespace collapses.
   *   2. A final token of exactly four digits after at least one other token is the DBLP
   *      disambiguation suffix. It is removed **for comparison only** and kept in `dblpSuffix`; the
   *      stored `normalizedName` (core `name-norm-v1`) is never changed.
   *   3. Order: with a comma, the part before the first comma is the family name and the rest the
   *      given names ("Last, First"); without one, the last token is the family name ("First
   *      Last"); a single token is a family name alone.
   *   4. Given names: see [[givenParts]]. Family tokens keep an inner hyphen (`smith-jones`) and
   *      drop apostrophes and dots (`O'Brien` gives `obrien`).
   *   5. Particles (`van`, `de`, `von`) are **not** recognised: they stay where the order rule puts
   *      them (ER.md section 3.4).
   */
  def parseName(raw: String): Either[String, ParsedName] =
    if (raw.strip().isEmpty) Left("name must not be blank")
    else {
      val unified = nfkc(raw).map {
        case c if Hyphens.contains(c) => '-'
        case c if Apostrophes.contains(c) => '\''
        case c => c
      }
      val ws = unified.split("\\s+").toVector.filter(_.nonEmpty)
      val (body, suffix) =
        if (ws.size >= 2 && DblpSuffix.matches(ws.last)) (ws.dropRight(1), Some(ws.last))
        else (ws, None)
      val joined = body.mkString(" ")
      val letters = joined.filter(Character.isLetter)
      val wholeUpper = letters.nonEmpty && letters.forall(Character.isUpperCase)
      val (familyRaw, givenRaw, order) = joined.indexOf(',') match {
        case -1 =>
          if (body.size == 1) (body, Vector.empty[String], NameOrder.Single)
          else (Vector(body.last), body.dropRight(1), NameOrder.GivenFirst)
        case i =>
          val fam = joined.substring(0, i).split(' ').toVector.filter(_.nonEmpty)
          val giv = joined.substring(i + 1).replace(',', ' ').split(' ').toVector.filter(_.nonEmpty)
          (fam, giv, if (giv.isEmpty) NameOrder.Single else NameOrder.FamilyFirst)
      }
      val family = familyRaw.map(foldPiece(_, keepHyphen = true)).filter(_.nonEmpty)
      val givenNames = givenRaw.flatMap(givenParts(_, wholeUpper))
      if (family.isEmpty) Left(s"name '$raw' has no family-name token after folding")
      else Right(ParsedName(givenNames, family, suffix, order))
    }
}

/** How the raw name was ordered. */
enum NameOrder {
  case GivenFirst, FamilyFirst, Single
}

/** One given-name part: its initial, and the full folded name when one was written. */
final case class GivenPart(initial: String, full: Option[String])

/**
 * A parsed name (`er-compare-norm-v1`). `form` drops the source order and the DBLP suffix, so
 * `Doe, J.` and `J. Doe` have equal forms.
 */
final case class ParsedName(
    givenParts: Vector[GivenPart],
    familyTokens: Vector[String],
    dblpSuffix: Option[String],
    order: NameOrder
) {

  /** Full given names, folded, in order (hyphenated names split into parts). */
  def givenTokens: Vector[String] = givenParts.flatMap(_.full)

  /** One initial per given part, in order. */
  def initials: Vector[String] = givenParts.map(_.initial)

  /** The last family token (the surname without leading particles). */
  def surname: String = familyTokens.last

  /** Order-free and suffix-free comparison form. */
  def form: NameForm = NameForm(givenParts, familyTokens)
}

/** The order-free, suffix-free part of a [[ParsedName]]. */
final case class NameForm(givenParts: Vector[GivenPart], familyTokens: Vector[String])

/** Structural comparisons of parsed names (inputs to ER-B features; no decision is made here). */
object NameCompare {

  /** Equal family token sequences. */
  def sameFamily(a: ParsedName, b: ParsedName): Boolean = a.familyTokens == b.familyTokens

  /**
   * Given names compatible: the shorter part list is a prefix of the longer one position by
   * position, each position has the same initial, and where both sides wrote a full name the full
   * names are equal. `J.-P.` and `Jean-Pierre` are compatible; `J.` and `John Michael` are
   * compatible; `Jean` and `John` are not.
   */
  def givenCompatible(a: ParsedName, b: ParsedName): Boolean =
    a.givenParts.zip(b.givenParts).forall { (x, y) =>
      x.initial == y.initial && (x.full.isEmpty || y.full.isEmpty || x.full == y.full)
    }
}
