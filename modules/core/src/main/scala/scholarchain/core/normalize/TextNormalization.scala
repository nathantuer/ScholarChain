package scholarchain.core.normalize

import java.text.Normalizer
import java.util.Locale
import scala.util.matching.Regex

/**
 * The shared title and name normalization (CONTRACTS.md section 2.2; Phase 4 proposal, awaiting
 * human sign-off as a normalization rule). `WorkRecord.normalizedTitle` and
 * `AuthorMention.normalizedName` are produced by these functions in every job and every language;
 * other implementations cite this rule rather than redefine it. Both functions are pure,
 * deterministic, locale-independent (`Locale.ROOT`) and idempotent, and both reject input that is
 * blank or normalizes to the empty string.
 */
object TextNormalization {

  /** Version of the title rule. A rule change is a new version. */
  val TitleRuleVersion: String = "title-norm-v1"

  /** Version of the name rule. A rule change is a new version. */
  val NameRuleVersion: String = "name-norm-v1"

  private def nfc(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC)

  /**
   * Markup tag: `<name>`, `</name>` or `<name/>`, where name is an XML name (letters, digits, `_`,
   * `-`, `.`, `:`; for example `i`, `sub`, `jats:italic`, `mml:mi`), with only `name="value"` or
   * `name='value'` attributes. Text such as `a<b and c>d` is not a tag and is kept.
   */
  private val Tag: Regex =
    ("</?[A-Za-z_][A-Za-z0-9_.:-]*" +
      "(?:\\s+[A-Za-z_:][A-Za-z0-9_.:-]*\\s*=\\s*(?:\"[^\"]*\"|'[^']*'))*\\s*/?>").r

  /** The five predefined XML entities and numeric character references. */
  private val Entity: Regex = "&(?:(amp|lt|gt|quot|apos)|#([0-9]{1,7})|#[xX]([0-9A-Fa-f]{1,6}));".r

  private def decodeEntities(s: String): String =
    Entity.replaceAllIn(
      s,
      m => {
        val decoded: Option[String] =
          if (m.group(1) != null)
            Some(m.group(1) match {
              case "amp" => "&"
              case "lt" => "<"
              case "gt" => ">"
              case "quot" => "\""
              case _ => "'"
            })
          else {
            val cp =
              if (m.group(2) != null) Integer.parseInt(m.group(2))
              else Integer.parseInt(m.group(3), 16)
            if (cp > 0 && cp <= 0x10ffff && !(cp >= 0xd800 && cp <= 0xdfff))
              Some(new String(Character.toChars(cp)))
            else None
          }
        Regex.quoteReplacement(decoded.getOrElse(m.matched))
      }
    )

  private def isFormat(cp: Int): Boolean = Character.getType(cp) == Character.FORMAT

  private def isLetterMarkOrNumber(cp: Int): Boolean = Character.getType(cp) match {
    case Character.UPPERCASE_LETTER | Character.LOWERCASE_LETTER | Character.TITLECASE_LETTER |
        Character.MODIFIER_LETTER | Character.OTHER_LETTER | Character.NON_SPACING_MARK |
        Character.ENCLOSING_MARK | Character.COMBINING_SPACING_MARK |
        Character.DECIMAL_DIGIT_NUMBER | Character.LETTER_NUMBER | Character.OTHER_NUMBER =>
      true
    case _ => false
  }

  private def isSpaceLike(cp: Int): Boolean =
    Character.isWhitespace(cp) || Character.isSpaceChar(cp) || Character.isISOControl(cp)

  /**
   * Maps each code point: when `dropFormat`, format characters (Unicode `Cf`, for example U+00AD
   * soft hyphen and U+200B zero-width space) are removed; `keep` code points are kept; every other
   * code point becomes a space. Then runs of spaces collapse to one and the ends are stripped.
   */
  private def collapse(s: String, keep: Int => Boolean, dropFormat: Boolean): String = {
    val sb = new java.lang.StringBuilder(s.length)
    var pendingSpace = false
    s.codePoints().forEach { cp =>
      if (dropFormat && isFormat(cp)) ()
      else if (keep(cp)) {
        if (pendingSpace && sb.length > 0) sb.append(' ')
        pendingSpace = false
        sb.appendCodePoint(cp)
      } else pendingSpace = true
    }
    sb.toString
  }

  /**
   * Normalized title (rule `title-norm-v1`), in this order:
   *   1. Unicode NFC.
   *   2. Markup tags (see [[Tag]]) are removed, keeping their text: `H<sub>2</sub>O` gives `H2O`.
   *   3. The five predefined XML entities (`&amp;`, `&lt;`, `&gt;`, `&quot;`, `&apos;`) and numeric
   *      character references (`&#233;`, `&#xE9;`) are decoded **once**; decoded text is not
   *      scanned again. Parsers have already decoded DTD entities (for example DBLP `&uuml;`).
   *   4. NFC again, then lower case with `Locale.ROOT` (`String.toLowerCase`; no full case folding,
   *      so `ß` stays `ß`).
   *   5. Format characters (`Cf`) are removed. Every code point that is not a letter (`L*`), a mark
   *      (`M*`) or a number (`N*`) is replaced by a space: all punctuation (`P*`), symbols (`S*`),
   *      separators (`Z*`), controls (`Cc`), private-use, surrogate and unassigned code points.
   *      Runs of spaces collapse to one space; leading and trailing spaces are removed.
   *   6. NFC.
   *
   * Diacritics are kept (`Café` gives `café`). Blank input, or input that normalizes to the empty
   * string (for example only punctuation or only markup), is rejected.
   */
  def title(raw: String): Either[String, String] =
    if (raw.strip().isEmpty) Left("title must not be blank")
    else {
      val untagged = Tag.replaceAllIn(nfc(raw), "")
      val lowered = nfc(decodeEntities(untagged)).toLowerCase(Locale.ROOT)
      val out = nfc(collapse(lowered, isLetterMarkOrNumber, dropFormat = true))
      if (out.isEmpty) Left(s"title '$raw' normalizes to the empty string") else Right(out)
    }

  /**
   * Normalized author name (rule `name-norm-v1`):
   *   1. Unicode NFC.
   *   2. Whitespace (Java `Character.isWhitespace`), space separators (`Z*`, including U+00A0) and
   *      controls (`Cc`) become a space; runs collapse to one space; the ends are stripped. Format
   *      characters (`Cf`, for example U+200C and U+200D, which some scripts need) are kept.
   *   3. Lower case with `Locale.ROOT`, then NFC.
   *
   * Nothing else changes. **DBLP disambiguation suffixes (for example `0001` in `Irene Cheng 0001`)
   * are preserved**, so `Irene Cheng` and `Irene Cheng 0001` stay different names; punctuation
   * (hyphens, apostrophes, periods, commas) and diacritics are kept; name order is not changed. A
   * diacritic-folded, initials or suffix-free form is a separate blocking-key function
   * ([[BlockingKeys]]), never the normalized name. Blank input is rejected.
   */
  def name(raw: String): Either[String, String] =
    if (raw.strip().isEmpty) Left("name must not be blank")
    else {
      val out = nfc(
        collapse(nfc(raw), cp => !isSpaceLike(cp), dropFormat = false).toLowerCase(Locale.ROOT)
      )
      if (out.isEmpty) Left(s"name '$raw' normalizes to the empty string") else Right(out)
    }
}

/**
 * Blocking-key primitives for Hadoop job 4 (CONTRACTS.md section 2.3; Phase 4 proposal). Pure and
 * deterministic. Hadoop decides which keys to emit and how to bound blocks (configuration
 * `scholarchain.hadoop.*`); entity resolution decides what a candidate means.
 *
 * A block key is `<function>:<value>`, where the function name matches `[a-z][a-z0-9-]*-v[0-9]+`
 * and carries the key function's version, and the value is non-empty, has no leading or trailing
 * whitespace and no control character. Other key functions (coauthor context, venue, year,
 * affiliation) may be defined by the Hadoop stage under the same syntax.
 */
object BlockingKeys {

  /** Version of this set of key functions. */
  val Version: String = "blocking-keys-v1"

  /** Function name of [[surnameInitial]]. */
  val SurnameInitialFunction: String = "name-surname-initial-v1"

  /** Function name of [[titleTokens]]. */
  val TitleTokenFunction: String = "title-token-v1"

  /** Function name of [[titlePrefix]] for `n` tokens: `title-prefix<n>-v1`. */
  def titlePrefixFunction(n: Int): String = s"title-prefix$n-v1"

  private val FunctionPattern = "^[a-z][a-z0-9-]*-v[0-9]+$".r

  /** Why `key` is not a syntactically valid block key, or None. */
  def syntaxError(key: String): Option[String] = key.split(":", 2) match {
    case Array(fn, value) =>
      if (!FunctionPattern.matches(fn))
        Some(s"block key '$key': function '$fn' must match [a-z][a-z0-9-]*-v[0-9]+")
      else if (value.isEmpty) Some(s"block key '$key' has an empty value")
      else if (value != value.strip())
        Some(s"block key '$key' has leading or trailing whitespace")
      else if (value.exists(c => Character.isISOControl(c)))
        Some(s"block key '$key' contains a control character")
      else None
    case _ => Some(s"block key '$key' must be <function>:<value>")
  }

  /**
   * Letters that NFD does not decompose, folded to ASCII for blocking only: `ł` l, `ø` o, `đ` d,
   * `ð` d, `þ` th, `æ` ae, `œ` oe, `ß` ss, `ı` i, `ħ` h. Applied after lower-casing.
   */
  val FoldTable: Map[Char, String] = Map(
    'ł' -> "l",
    'ø' -> "o",
    'đ' -> "d",
    'ð' -> "d",
    'þ' -> "th",
    'æ' -> "ae",
    'œ' -> "oe",
    'ß' -> "ss",
    'ı' -> "i",
    'ħ' -> "h"
  )

  /**
   * Blocking fold of an already-normalized string: NFD, every mark (`M*`) removed, lower case with
   * `Locale.ROOT`, [[FoldTable]] applied, NFC. `Müller` gives `muller`; `Łukasz` gives `lukasz`.
   */
  def fold(s: String): String = {
    val decomposed = Normalizer.normalize(s, Normalizer.Form.NFD)
    val sb = new java.lang.StringBuilder(decomposed.length)
    decomposed.codePoints().forEach { cp =>
      Character.getType(cp) match {
        case Character.NON_SPACING_MARK | Character.ENCLOSING_MARK |
            Character.COMBINING_SPACING_MARK =>
          ()
        case _ => sb.appendCodePoint(cp)
      }
    }
    val lowered = sb.toString.toLowerCase(Locale.ROOT)
    Normalizer.normalize(
      lowered.flatMap(c => FoldTable.getOrElse(c, c.toString)),
      Normalizer.Form.NFC
    )
  }

  /** Keeps only letters and numbers of a folded token (`o'brien` gives `obrien`). */
  private def clean(token: String): String = {
    val sb = new java.lang.StringBuilder(token.length)
    token.codePoints().forEach { cp =>
      if (Character.isLetterOrDigit(cp)) sb.appendCodePoint(cp)
    }
    sb.toString
  }

  private val DblpSuffix = "^(.*\\S)\\s+[0-9]{4}$".r

  /**
   * Surname plus first initial (`name-surname-initial-v1:<surname> <initial>`):
   *   1. [[TextNormalization.name]], then [[fold]].
   *   2. A trailing DBLP disambiguation suffix (a final space-separated token of exactly four
   *      digits, when something precedes it) is **ignored by this key only**, so `Irene Cheng` and
   *      `Irene Cheng 0001` share a block. The suffix stays in `normalizedName`, where it remains a
   *      distinguishing feature; the key never claims the two names are equal.
   *   3. Name order: with a comma, the part before the first comma holds the surname and the part
   *      after it the given names (`Dupont, Jean`); otherwise the last token is the surname.
   *   4. The surname is the last space-separated token of its part; the initial is the first letter
   *      or digit of the first given token. Tokens keep only letters and digits (`O'Brien` gives
   *      `obrien`, `Jean-Pierre` gives `jeanpierre`).
   *   5. With no given token (a single-token name), the key is the surname alone.
   *
   * `Jan van der Berg` and `van der Berg, Jan` both give `name-surname-initial-v1:berg j`. Rejects
   * a name whose surname token is empty after cleaning.
   */
  def surnameInitial(rawName: String): Either[String, String] =
    TextNormalization.name(rawName).flatMap { normalized =>
      val folded = fold(normalized) match {
        case DblpSuffix(rest) => rest
        case other => other
      }
      def tokens(s: String): Vector[String] =
        s.split(' ').toVector.map(clean).filter(_.nonEmpty)
      val (familyPart, givenPart) = folded.indexOf(',') match {
        case -1 =>
          val ts = tokens(folded)
          (ts.lastOption.toVector, ts.dropRight(1))
        case i => (tokens(folded.substring(0, i)), tokens(folded.substring(i + 1)))
      }
      familyPart.lastOption match {
        case None => Left(s"name '$rawName' has no surname token for a blocking key")
        case Some(surname) =>
          val initial =
            givenPart.headOption.map(t => new String(Character.toChars(t.codePointAt(0))))
          Right(s"$SurnameInitialFunction:${(surname +: initial.toVector).mkString(" ")}")
      }
    }

  private def titleTokenList(rawTitle: String): Either[String, Vector[String]] =
    TextNormalization.title(rawTitle).map(t => fold(t).split(' ').toVector.filter(_.nonEmpty))

  /**
   * Title prefix (`title-prefix<n>-v1:<first n folded title tokens, space-separated>`): the
   * normalized title ([[TextNormalization.title]]), [[fold]]ed, split on spaces; the first `n`
   * tokens (all of them when the title has fewer). `n` comes from the caller's configuration and
   * must be at least 1.
   *
   * Rejected (`Left`, never a key with an empty value; review A m1): a title with no usable word
   * after folding. The normalized title keeps marks (`M*`), and the fold removes them, so a title
   * made only of combining marks normalizes to a non-empty string but folds to no word. Every key
   * returned passes [[syntaxError]].
   */
  def titlePrefix(rawTitle: String, n: Int): Either[String, String] =
    if (n < 1) Left(s"title prefix token count must be at least 1, got $n")
    else
      titleTokenList(rawTitle).flatMap { ts =>
        if (ts.isEmpty) Left(s"title '$rawTitle' has no usable word after folding")
        else {
          val key = s"${titlePrefixFunction(n)}:${ts.take(n).mkString(" ")}"
          syntaxError(key).toLeft(key)
        }
      }

  /**
   * Title token keys (`title-token-v1:<token>`): one key per distinct folded title token whose
   * length is at least `minLength` code points, sorted byte-wise (UTF-8) and distinct. `minLength`
   * comes from the caller's configuration and must be at least 1. The result may be empty, for
   * example for a title made only of combining marks or only of words shorter than `minLength`; it
   * never contains a key with an empty value.
   */
  def titleTokens(rawTitle: String, minLength: Int): Either[String, Vector[String]] =
    if (minLength < 1) Left(s"title token minimum length must be at least 1, got $minLength")
    else
      titleTokenList(rawTitle).map(ts =>
        scholarchain.core.ids.IdEncoding.sortedDistinct(
          ts.filter(t => t.codePointCount(0, t.length) >= minLength)
            .map(t => s"$TitleTokenFunction:$t")
        )
      )
}
