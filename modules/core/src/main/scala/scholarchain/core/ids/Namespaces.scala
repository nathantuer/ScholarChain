package scholarchain.core.ids

import java.util.Locale

/**
 * External identifier namespaces (shared contract S2) and the normalization of each namespace's
 * source ID (CONTRACTS.md section 2). Every normalizer is idempotent: normalizing an already
 * normalized ID returns it unchanged. Status: approved by the human 2026-11-07 (D1, CONTRACTS.md
 * section 10 item 3). Semantic Scholar has no namespace yet (P4-k, verification pending).
 */
enum Namespace(val key: String) {
  case Dblp extends Namespace("dblp")
  case DblpPid extends Namespace("dblp-pid")
  case Doi extends Namespace("doi")
  case OpenAlex extends Namespace("openalex")
  case Orcid extends Namespace("orcid")
  case Arxiv extends Namespace("arxiv")
}

object Namespace {
  def fromKey(s: String): Option[Namespace] = values.find(_.key == s)
}

object ExternalIds {

  private def stripPrefixIgnoreCase(s: String, prefixes: Seq[String]): String =
    prefixes
      .find(p => s.regionMatches(true, 0, p, 0, p.length))
      .map(p => s.substring(p.length))
      .getOrElse(s)

  private def prepare(raw: String): String = IdEncoding.nfc(raw).strip()

  /**
   * The non-breaking spaces that Java `Character.isWhitespace` excludes by definition but that a
   * DOI must not contain: U+00A0 NO-BREAK SPACE, U+2007 FIGURE SPACE, U+202F NARROW NO-BREAK SPACE
   * (CONTRACTS.md section 2, review 02 NEW-N2).
   */
  val DoiExtraWhitespace: Set[Char] = Set('\u00a0', '\u2007', '\u202f')

  /**
   * The DOI whitespace rejection set (CONTRACTS.md section 2): Java `Character.isWhitespace`, Java
   * `Character.isISOControl` (U+0000-U+001F, U+007F-U+009F), and [[DoiExtraWhitespace]].
   */
  def isDoiRejectedWhitespace(c: Char): Boolean =
    Character.isWhitespace(c) || Character.isISOControl(c) || DoiExtraWhitespace.contains(c)

  private def hasWhitespaceOrControl(s: String): Boolean = s.exists(isDoiRejectedWhitespace)

  private val DoiPattern = "^10\\.[0-9]{4,9}(\\.[0-9]+)*/[^\\s]+$".r

  /**
   * DOI: NFC, strip surrounding whitespace, strip one leading `https://doi.org/`,
   * `http://doi.org/`, `https://dx.doi.org/`, `http://dx.doi.org/` or `doi:` (case-insensitive),
   * lower-case with `Locale.ROOT`, then require the prefix `10.` plus 4 to 9 digits (optionally
   * followed by dot-separated digit groups), a slash, and a non-empty suffix without whitespace.
   */
  def normalizeDoi(raw: String): Either[String, String] = {
    val s = stripPrefixIgnoreCase(
      prepare(raw),
      Seq(
        "https://doi.org/",
        "http://doi.org/",
        "https://dx.doi.org/",
        "http://dx.doi.org/",
        "doi:"
      )
    ).toLowerCase(Locale.ROOT)
    if (hasWhitespaceOrControl(s)) Left(s"malformed DOI '$raw': contains whitespace")
    else if (DoiPattern.matches(s)) Right(s)
    else Left(s"malformed DOI '$raw': expected 10.<registrant>/<suffix>")
  }

  /** ISO 7064 MOD 11-2 check character for the first 15 ORCID digits. */
  def orcidCheckCharacter(first15Digits: String): Char = {
    val total = first15Digits.foldLeft(0)((acc, c) => (acc + (c - '0')) * 2)
    val result = (12 - (total % 11)) % 11
    if (result == 10) 'X' else ('0' + result).toChar
  }

  private val OrcidHyphenated = "^([0-9]{4})-([0-9]{4})-([0-9]{4})-([0-9]{3}[0-9X])$".r
  private val OrcidCompact = "^([0-9]{4})([0-9]{4})([0-9]{4})([0-9]{3}[0-9X])$".r

  /**
   * ORCID: NFC, strip whitespace, strip one leading `https://orcid.org/`, `http://orcid.org/` or
   * `orcid.org/` (case-insensitive), upper-case a trailing `x`, accept the hyphenated
   * `0000-0000-0000-000X` or the 16-character compact form, render hyphenated, and require a
   * correct ISO 7064 MOD 11-2 check character.
   */
  def normalizeOrcid(raw: String): Either[String, String] = {
    val s = stripPrefixIgnoreCase(
      prepare(raw),
      Seq("https://orcid.org/", "http://orcid.org/", "orcid.org/")
    ).toUpperCase(Locale.ROOT)
    val groups = s match {
      case OrcidHyphenated(a, b, c, d) => Some((a, b, c, d))
      case OrcidCompact(a, b, c, d) => Some((a, b, c, d))
      case _ => None
    }
    groups match {
      case None => Left(s"malformed ORCID '$raw': expected 0000-0000-0000-000X")
      case Some((a, b, c, d)) =>
        val digits = a + b + c + d
        val expected = orcidCheckCharacter(digits.take(15))
        if (digits.last != expected)
          Left(s"invalid ORCID '$raw': check character ${digits.last}, expected $expected")
        else Right(s"$a-$b-$c-$d")
    }
  }

  private val OpenAlexPattern = "^([WAIST])([1-9][0-9]*)$".r

  /**
   * OpenAlex: NFC, strip whitespace, strip one leading `https://openalex.org/` (case-insensitive),
   * upper-case the entity letter, require `W|A|I|S|T` followed by digits without a leading zero.
   * When `entity` is given, the letter must equal it (W work, A author, I institution, S source, T
   * topic).
   */
  def normalizeOpenAlex(raw: String, entity: Option[Char] = None): Either[String, String] = {
    val stripped = stripPrefixIgnoreCase(prepare(raw), Seq("https://openalex.org/"))
    val s =
      if (stripped.nonEmpty) s"${stripped.head.toUpper}${stripped.tail}" else stripped
    s match {
      case OpenAlexPattern(letter, _) =>
        entity match {
          case Some(e) if e != letter.head =>
            Left(s"OpenAlex ID '$raw' is not a '$e' entity")
          case _ => Right(s)
        }
      case _ => Left(s"malformed OpenAlex ID '$raw': expected [WAIST]<digits>")
    }
  }

  private def segmentsValid(s: String, minSegments: Int): Boolean = {
    val segs = s.split("/", -1)
    segs.length >= minSegments &&
    segs.forall(seg => seg.nonEmpty && seg.forall(c => c > 0x20 && c < 0x7f && c != '/'))
  }

  /**
   * DBLP record key (also used for DBLP venue stream keys such as `conf/abc`): NFC, strip
   * whitespace, case preserved; at least two non-empty `/`-separated segments of printable ASCII
   * without spaces.
   */
  def normalizeDblpKey(raw: String): Either[String, String] = {
    val s = prepare(raw)
    if (segmentsValid(s, 2)) Right(s)
    else Left(s"malformed DBLP key '$raw': expected '/'-separated printable ASCII segments")
  }

  /** DBLP person PID: same rule as a DBLP key (for example `00/0000`). */
  def normalizeDblpPid(raw: String): Either[String, String] = {
    val s = prepare(raw)
    if (segmentsValid(s, 2)) Right(s)
    else Left(s"malformed DBLP PID '$raw': expected '/'-separated printable ASCII segments")
  }

  private val ArxivNew = "^([0-9]{4}\\.[0-9]{4,5})(v[0-9]+)?$".r
  private val ArxivOld = "^([a-z]+(?:-[a-z]+)*(?:\\.[A-Z]{2})?/[0-9]{7})(v[0-9]+)?$".r

  /**
   * arXiv: NFC, strip whitespace, strip one leading `https://arxiv.org/abs/`,
   * `http://arxiv.org/abs/` or `arXiv:` (case-insensitive), accept the new form `YYMM.NNNNN` or the
   * old form `archive[.XX]/YYMMNNN`, and drop a trailing version `vN` (a work ID names the paper,
   * not one version).
   */
  def normalizeArxiv(raw: String): Either[String, String] = {
    val s = stripPrefixIgnoreCase(
      prepare(raw),
      Seq("https://arxiv.org/abs/", "http://arxiv.org/abs/", "arxiv:")
    )
    s match {
      case ArxivNew(id, _) => Right(id)
      case ArxivOld(id, _) => Right(id)
      case _ => Left(s"malformed arXiv ID '$raw'")
    }
  }

  /** Normalizes a source ID in the given namespace. */
  def normalize(ns: Namespace, raw: String): Either[String, String] = ns match {
    case Namespace.Dblp => normalizeDblpKey(raw)
    case Namespace.DblpPid => normalizeDblpPid(raw)
    case Namespace.Doi => normalizeDoi(raw)
    case Namespace.OpenAlex => normalizeOpenAlex(raw)
    case Namespace.Orcid => normalizeOrcid(raw)
    case Namespace.Arxiv => normalizeArxiv(raw)
  }
}
