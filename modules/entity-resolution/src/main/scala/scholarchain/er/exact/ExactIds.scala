package scholarchain.er.exact

import java.net.URI
import java.util.Locale

import scala.util.Try

import scholarchain.core.ids.{ExternalIds, IdEncoding}

/** The entity an identifier names. */
enum EntityLevel {
  case Work, Researcher
}

/**
 * Authority class (ER.md section 4.2). An authoritative identifier names exactly one entity of its
 * level; a supporting identifier (repository URL) can be shared by many entities and never decides
 * a pair on its own.
 */
enum Authority {
  case Authoritative, Supporting
}

/**
 * The exact-identifier namespaces of `er-exact-id-v1`. `key` is the entity-resolution key (used in
 * feature names and reports); `coreKey` is the core namespace key (CONTRACTS.md section 2) when one
 * exists. `reasonLabel` is the upper-case form used in reason codes.
 */
enum ExactNamespace(
    val key: String,
    val level: EntityLevel,
    val authority: Authority,
    val coreKey: Option[String],
    val reasonLabel: String
) {
  case Doi
      extends ExactNamespace("doi", EntityLevel.Work, Authority.Authoritative, Some("doi"), "DOI")
  case Arxiv
      extends ExactNamespace(
        "arxiv",
        EntityLevel.Work,
        Authority.Authoritative,
        Some("arxiv"),
        "ARXIV"
      )
  case OpenAlexWork
      extends ExactNamespace(
        "openalex-w",
        EntityLevel.Work,
        Authority.Authoritative,
        Some("openalex"),
        "OPENALEX_W"
      )
  case S2Paper
      extends ExactNamespace(
        "s2-paper",
        EntityLevel.Work,
        Authority.Authoritative,
        None,
        "S2_PAPER"
      )
  case S2Corpus
      extends ExactNamespace(
        "s2-corpus",
        EntityLevel.Work,
        Authority.Authoritative,
        None,
        "S2_CORPUS"
      )
  case RepositoryUrl
      extends ExactNamespace("repo-url", EntityLevel.Work, Authority.Supporting, None, "REPO_URL")
  case Orcid
      extends ExactNamespace(
        "orcid",
        EntityLevel.Researcher,
        Authority.Authoritative,
        Some("orcid"),
        "ORCID"
      )
  case OpenAlexAuthor
      extends ExactNamespace(
        "openalex-a",
        EntityLevel.Researcher,
        Authority.Authoritative,
        Some("openalex"),
        "OPENALEX_A"
      )
  case S2Author
      extends ExactNamespace(
        "s2-author",
        EntityLevel.Researcher,
        Authority.Authoritative,
        None,
        "S2_AUTHOR"
      )

  def isAuthoritative: Boolean = authority == Authority.Authoritative

  /** Validates and normalizes a raw value of this namespace (`er-exact-id-v1`). */
  def normalize(raw: String): Either[String, String] = this match {
    case ExactNamespace.Doi => ExternalIds.normalizeDoi(raw)
    case ExactNamespace.Arxiv => ExternalIds.normalizeArxiv(raw)
    case ExactNamespace.OpenAlexWork => ExternalIds.normalizeOpenAlex(raw, Some('W'))
    case ExactNamespace.OpenAlexAuthor => ExternalIds.normalizeOpenAlex(raw, Some('A'))
    case ExactNamespace.Orcid => ExternalIds.normalizeOrcid(raw)
    case ExactNamespace.S2Paper => SemanticScholarIds.normalizePaperId(raw)
    case ExactNamespace.S2Corpus => SemanticScholarIds.normalizeCorpusId(raw)
    case ExactNamespace.S2Author => SemanticScholarIds.normalizeAuthorId(raw)
    case ExactNamespace.RepositoryUrl => RepositoryUrls.normalize(raw)
  }
}

object ExactNamespace {
  def fromKey(k: String): Option[ExactNamespace] = values.find(_.key == k)
  def ofLevel(level: EntityLevel): Vector[ExactNamespace] = values.toVector.filter(_.level == level)
}

private[exact] object UrlParts {

  /** Strips `https://` or `http://` (case-insensitive) when present. */
  def stripScheme(s: String): String =
    Seq("https://", "http://")
      .find(p => s.regionMatches(true, 0, p, 0, p.length))
      .map(p => s.substring(p.length))
      .getOrElse(s)

  /** Removes a query and a fragment. */
  def stripQueryFragment(s: String): String = {
    val q = s.indexOf('?')
    val h = s.indexOf('#')
    val cut = Seq(q, h).filter(_ >= 0).minOption.getOrElse(s.length)
    s.substring(0, cut)
  }
}

/**
 * Semantic Scholar identifiers (entity-resolution-local, decision O2; ER.md section 4.1). Core
 * defines no Semantic Scholar namespace (CONTRACTS.md section 2), so no curated record carries one.
 */
object SemanticScholarIds {

  private val Hex40 = "^[0-9a-f]{40}$".r
  private val Digits = "^[0-9]+$".r
  private val Host = "semanticscholar.org/"

  private def prepare(raw: String): String = IdEncoding.nfc(raw).strip()

  /** The path after `[http[s]://][www.]semanticscholar.org/`, or None when `s` is not that URL. */
  private def s2Path(s: String): Option[String] = {
    val noScheme = UrlParts.stripScheme(s)
    val noWww =
      if (noScheme.regionMatches(true, 0, "www.", 0, 4)) noScheme.substring(4) else noScheme
    if (noWww.regionMatches(true, 0, Host, 0, Host.length))
      Some(UrlParts.stripQueryFragment(noWww.substring(Host.length)).stripSuffix("/"))
    else None
  }

  /** The last path segment after `/<kind>/`, when the URL path starts with `<kind>/`. */
  private def lastSegmentOf(kind: String, path: String): Either[String, String] =
    if (!path.regionMatches(true, 0, s"$kind/", 0, kind.length + 1))
      Left(s"Semantic Scholar URL path '$path' is not a /$kind/ URL")
    else
      path.split('/').toVector.filter(_.nonEmpty).lastOption.toRight(s"empty /$kind/ URL")

  private def canonicalDigits(s: String, what: String): Either[String, String] =
    if (!Digits.matches(s)) Left(s"malformed Semantic Scholar $what '$s': expected digits")
    else {
      val trimmed = s.dropWhile(_ == '0')
      if (trimmed.isEmpty) Left(s"Semantic Scholar $what must be positive, got '$s'")
      else if (trimmed.length > 18) Left(s"Semantic Scholar $what '$s' is too long")
      else Right(trimmed)
    }

  /**
   * Paper ID: 40 hexadecimal characters, rendered lower case. Accepts the bare ID or
   * `semanticscholar.org/paper/[<title-slug>/]<id>` with or without scheme and `www.`.
   * `https://www.semanticscholar.org/paper/Some-Title/0123...ABCD` gives `0123...abcd`.
   */
  def normalizePaperId(raw: String): Either[String, String] = {
    val s = prepare(raw)
    val candidate = s2Path(s) match {
      case Some(path) => lastSegmentOf("paper", path)
      case None => Right(s)
    }
    candidate.flatMap { c =>
      val lower = c.toLowerCase(Locale.ROOT)
      if (Hex40.matches(lower)) Right(lower)
      else Left(s"malformed Semantic Scholar paper ID '$raw': expected 40 hexadecimal characters")
    }
  }

  /**
   * Corpus ID: a positive integer without leading zeros. Accepts `CorpusId:<n>` (prefix
   * case-insensitive, for example `CorpusID:215416146`) or bare digits. `CorpusId:00042` gives
   * `42`.
   */
  def normalizeCorpusId(raw: String): Either[String, String] = {
    val s = prepare(raw)
    val p = "corpusid:"
    val body = if (s.regionMatches(true, 0, p, 0, p.length)) s.substring(p.length).strip() else s
    canonicalDigits(body, "corpus ID")
  }

  /**
   * Author ID: a positive integer without leading zeros. Accepts bare digits or
   * `semanticscholar.org/author/[<name-slug>/]<id>`.
   * `https://www.semanticscholar.org/author/J-Doe/1741101` gives `1741101`.
   */
  def normalizeAuthorId(raw: String): Either[String, String] = {
    val s = prepare(raw)
    val candidate = s2Path(s) match {
      case Some(path) => lastSegmentOf("author", path)
      case None => Right(s)
    }
    candidate.flatMap(canonicalDigits(_, "author ID"))
  }
}

/**
 * Repository URLs (entity-resolution-local, decision O2; ER.md section 4.1). Supporting evidence
 * only: one repository can serve many papers.
 */
object RepositoryUrls {

  /** Forges whose owner and repository names are case-insensitive. */
  val KnownForges: Set[String] = Set("github.com", "gitlab.com", "bitbucket.org")

  /**
   * Normal form `https://<host>/<path>`:
   *   1. NFC and strip; a missing scheme is read as `https://`; only `http` and `https` are
   *      accepted, and the scheme becomes `https`.
   *   2. User information is dropped; the host is lower-cased and a leading `www.` removed; a
   *      default port (80, 443) is dropped, another port kept.
   *   3. Query and fragment are removed; trailing `/` and a final `.git` are removed.
   *   4. Known forges (`github.com`, `bitbucket.org`): `https://<host>/<owner>/<repo>`, deeper
   *      segments (`/tree/main`) dropped, case-folded. `gitlab.com` keeps every group segment up to
   *      a `/-/` marker (subgroups exist) and is case-folded.
   *   5. Other hosts: the path is kept with its case.
   *
   * `HTTP://WWW.GitHub.com/Owner/Repo.git/` gives `https://github.com/owner/repo`.
   */
  def normalize(raw: String): Either[String, String] = {
    val s0 = IdEncoding.nfc(raw).strip()
    if (s0.isEmpty || s0.exists(c => Character.isWhitespace(c) || Character.isISOControl(c)))
      Left(s"malformed repository URL '$raw': empty or contains whitespace")
    else {
      val withScheme = if (s0.contains("://")) s0 else s"https://$s0"
      Try(new URI(withScheme)).toOption match {
        case None => Left(s"malformed repository URL '$raw'")
        case Some(u) =>
          val scheme = Option(u.getScheme).map(_.toLowerCase(Locale.ROOT))
          val host0 = Option(u.getHost).map(_.toLowerCase(Locale.ROOT))
          (scheme, host0) match {
            case (Some("http") | Some("https"), Some(h)) if h.contains('.') =>
              val host = h.stripPrefix("www.")
              val port = u.getPort match {
                case -1 | 80 | 443 => ""
                case p => s":$p"
              }
              val rawPath = Option(u.getRawPath).getOrElse("")
              val segs0 = rawPath.split('/').toVector.filter(_.nonEmpty)
              val segs = segs0.lastOption match {
                case Some(l) if l.toLowerCase(Locale.ROOT).endsWith(".git") =>
                  val stem = l.dropRight(4)
                  if (stem.isEmpty) segs0.dropRight(1) else segs0.dropRight(1) :+ stem
                case _ => segs0
              }
              forgePath(host, segs).map(p => s"https://$host$port/$p")
            case _ => Left(s"malformed repository URL '$raw': expected an http(s) URL with a host")
          }
      }
    }
  }

  /**
   * Old GitLab route names that end the project path when no `/-/` marker is present
   * (`gitlab.com/group/repo/tree/main`). A subgroup with one of these names is not supported.
   */
  val GitLabLegacyRoutes: Set[String] =
    Set("tree", "blob", "raw", "commits", "commit", "issues", "merge_requests", "wikis", "tags")

  /** Removes a final `.git` from the last kept segment (it may precede `/tree/...`). */
  private def dropGit(segs: Vector[String]): Vector[String] = segs.lastOption match {
    case Some(l) if l.toLowerCase(Locale.ROOT).endsWith(".git") && l.length > 4 =>
      segs.dropRight(1) :+ l.dropRight(4)
    case _ => segs
  }

  private def forgePath(host: String, segs: Vector[String]): Either[String, String] =
    host match {
      case "github.com" | "bitbucket.org" =>
        if (segs.size < 2) Left(s"a $host repository URL needs /<owner>/<repo>")
        else Right(dropGit(segs.take(2)).map(_.toLowerCase(Locale.ROOT)).mkString("/"))
      case "gitlab.com" =>
        val beforeMarker = segs.takeWhile(_ != "-")
        val kept = dropGit(
          if (beforeMarker.size < segs.size) beforeMarker
          else
            beforeMarker
              .take(2) ++ beforeMarker.drop(2).takeWhile(s => !GitLabLegacyRoutes.contains(s))
        )
        if (kept.size < 2) Left(s"a $host repository URL needs /<group>/<repo>")
        else Right(kept.map(_.toLowerCase(Locale.ROOT)).mkString("/"))
      case _ =>
        if (segs.isEmpty) Left(s"a repository URL on $host needs a path")
        else Right(segs.mkString("/"))
    }
}

/**
 * Per-namespace comparison state of a pair (ER.md section 4.3). `featureCode` is the binding
 * feature encoding for ER-B: SAME 1, DIFFERENT -1, MISSING 0, and **no feature** for INVALID (the
 * reason code `EXACT_INVALID_<NS>` records it instead), so INVALID is never on the negative scale.
 */
enum ComparisonState(val featureCode: Option[Double]) {

  /** Both sides have a valid value, and the normalized value sets share at least one value. */
  case Same extends ComparisonState(Some(1.0))

  /** Both sides have a valid value, and the normalized value sets are disjoint. */
  case Different extends ComparisonState(Some(-1.0))

  /** At least one side has no value at all. Not negative evidence. */
  case Missing extends ComparisonState(Some(0.0))

  /**
   * At least one side has only values that fail validation (and no SAME or DIFFERENT could be
   * established). Reported; never a match; no feature value.
   */
  case Invalid extends ComparisonState(None)
}

/**
 * The comparison of one namespace for one pair. Value vectors are sorted (byte-wise UTF-8) and
 * distinct; `invalidLeft` and `invalidRight` list raw values that failed validation, which are
 * reported whatever the state is. `sources` cites, as sorted distinct ScholarChain stable IDs, the
 * records that supplied the deciding values: the shared values for SAME, every valid value for
 * DIFFERENT, nothing otherwise (empty when the identifier sets carry no origins).
 */
final case class NamespaceComparison(
    namespace: ExactNamespace,
    state: ComparisonState,
    leftValues: Vector[String],
    rightValues: Vector[String],
    sharedValues: Vector[String],
    invalidLeft: Vector[String],
    invalidRight: Vector[String],
    sources: Vector[String] = Vector.empty
)

/**
 * Raw identifier values of one entity, per namespace. Values are kept raw and validated by the
 * comparison, so an invalid value is reported rather than silently dropped. `origins` maps a raw
 * value of a namespace to the stable IDs of the records that supplied it (`sw1:`, `am1:`,
 * `src1:dblp:`), sorted and distinct; it is evidence only and never changes a comparison.
 */
final case class IdentifierSet(
    values: Map[ExactNamespace, Vector[String]],
    origins: Map[ExactNamespace, Map[String, Vector[String]]] = Map.empty
) {
  def get(ns: ExactNamespace): Vector[String] = values.getOrElse(ns, Vector.empty)

  /** The stable IDs that supplied raw `value` of `ns`. */
  def originsOf(ns: ExactNamespace, value: String): Vector[String] =
    origins.getOrElse(ns, Map.empty).getOrElse(value, Vector.empty)

  def add(ns: ExactNamespace, value: String): IdentifierSet =
    copy(values = values.updated(ns, IdEncoding.sortedDistinct(get(ns) :+ value)))

  /** Adds a value together with the stable IDs of the records that supplied it. */
  def add(ns: ExactNamespace, value: String, suppliedBy: Iterable[String]): IdentifierSet = {
    val withValue = add(ns, value)
    if (suppliedBy.isEmpty) withValue
    else {
      val key = IdEncoding.nfc(value)
      val nsOrigins = origins.getOrElse(ns, Map.empty)
      val merged = IdEncoding.sortedDistinct(originsOf(ns, key) ++ suppliedBy)
      withValue.copy(origins = origins.updated(ns, nsOrigins.updated(key, merged)))
    }
  }

  def ++(other: IdentifierSet): IdentifierSet =
    other.values.foldLeft(this) { case (acc, (ns, vs)) =>
      vs.foldLeft(acc)((a, v) => a.add(ns, v, other.originsOf(ns, v)))
    }

  def isEmpty: Boolean = values.values.forall(_.isEmpty)
}

object IdentifierSet {
  val empty: IdentifierSet = IdentifierSet(Map.empty)

  def of(entries: (ExactNamespace, String)*): IdentifierSet =
    entries.foldLeft(empty)((acc, e) => acc.add(e._1, e._2))
}

/** The exact-identifier rules `er-exact-id-v1` (ER.md section 4). */
object ExactIdRules {

  val Version: String = "er-exact-id-v1"

  private def split(ns: ExactNamespace, raw: Iterable[String]): (Vector[String], Vector[String]) = {
    val results = raw.toVector.map(r => r -> ns.normalize(r))
    val valid = IdEncoding.sortedDistinct(results.collect { case (_, Right(v)) => v })
    val invalid = IdEncoding.sortedDistinct(results.collect { case (r, Left(_)) => r })
    (valid, invalid)
  }

  /** Compares one namespace of a pair. */
  def compare(
      ns: ExactNamespace,
      left: Iterable[String],
      right: Iterable[String]
  ): NamespaceComparison = {
    val (lv, li) = split(ns, left)
    val (rv, ri) = split(ns, right)
    val shared = lv.filter(rv.toSet.contains)
    val state =
      if (lv.nonEmpty && rv.nonEmpty)
        if (shared.nonEmpty) ComparisonState.Same else ComparisonState.Different
      else if (li.nonEmpty || ri.nonEmpty) ComparisonState.Invalid
      else ComparisonState.Missing
    NamespaceComparison(ns, state, lv, rv, shared, li, ri)
  }

  /** Compares one namespace of two identifier sets, citing the records behind deciding values. */
  def compareSets(
      ns: ExactNamespace,
      left: IdentifierSet,
      right: IdentifierSet
  ): NamespaceComparison = {
    val c = compare(ns, left.get(ns), right.get(ns))
    val deciding: Set[String] = c.state match {
      case ComparisonState.Same => c.sharedValues.toSet
      case ComparisonState.Different => (c.leftValues ++ c.rightValues).toSet
      case _ => Set.empty
    }
    def cited(side: IdentifierSet): Vector[String] =
      side
        .get(ns)
        .filter(r => ns.normalize(r).toOption.exists(deciding.contains))
        .flatMap(side.originsOf(ns, _))
    c.copy(sources = IdEncoding.sortedDistinct(cited(left) ++ cited(right)))
  }

  /** Compares every namespace of `level` (authoritative and supporting), in declaration order. */
  def compareLevel(
      level: EntityLevel,
      left: IdentifierSet,
      right: IdentifierSet
  ): Vector[NamespaceComparison] =
    ExactNamespace.ofLevel(level).map(ns => compareSets(ns, left, right))
}
