package scholarchain.hadoop.source

import java.util.Locale

import scholarchain.core.ids.{ExternalIds, Namespace}
import scholarchain.core.model.SourceType

/**
 * The generic no-silent-loss backstop of README job 2 (work order C5): after a record is
 * normalized, every member of the input JSON (abstract members removed first,
 * [[JsonExcerpt.strip]]) that no normalizer rule consumed is checked, at any depth. A string or
 * number leaf is a **hit** when
 *
 *   - (a) its value is identifier-shaped ([[valueKind]]): it normalizes under core's `doi`, `orcid`
 *     or `arxiv` rule, or it is an `http(s)` URL on an identifier resolver host ([[ResolverHosts]]:
 *     OpenAlex, ORCID, DOI, ROR, Wikidata, arXiv, PubMed and others), or it has an ISSN or ISBN
 *     shape; or
 *   - (b) its key (the member name, or for an array element the name of the array) is
 *     identifier-like ([[idLikeKey]]).
 *
 * Consumed means: a field path the normalizer handed to its [[Collector]] (used, preserved or
 * reported, with the subtree below it), or a field pattern of [[Consumed]] (fields the normalizer
 * reads for record output without the collector, such as `title` or `link[].URL`). A hit under a
 * pattern of [[Exclusions]] (each with a documented reason) is counted under `<SOURCE>:EXCLUDED`,
 * never reported and never counted as preserved. Every other hit is reported as one
 * `UNROUTED_IDENTIFIER_FIELD` field diagnostic per record and field pattern (at most
 * [[MaxPatterns]] per record, the rest in one diagnostic with field `*`), its values as a JSON
 * array of strings (at most [[MaxValuesKept]] per diagnostic; the mapper cuts `rawValue` at 1000
 * characters), and counted per value in group `ScholarChain.UnroutedIdentifier` under
 * `<SOURCE>:<kind>` ([[Kinds]], a fixed set). The walk visits object members in key order and array
 * elements in index order, so the result is deterministic; it is linear in the record's size and
 * its recursion is bounded at [[JsonExcerpt.MaxDepth]] levels (a deeper container is reported as
 * `UNEXPECTED_SHAPE` and not scanned; review R7-NIT-4). Identifiers under a nested abstract key are
 * never scanned, because abstract members are removed first (review R7-NIT-5, documented residual).
 * Consumption by [[Consumed]] rules and the [[ConditionalExclusions]] depend on what the normalizer
 * actually read for the record (review R7-MINOR-1, MINOR-2).
 *
 * DBLP keys and PIDs are not value shapes: core's DBLP rule accepts any `/`-separated token, so
 * `application/pdf` would match. A bare OpenAlex ID (`S12`) is not a value shape either (page and
 * issue numbers look the same); its URL form is.
 */
object UnroutedIdentifiers {

  /** The field diagnostic code of a hit. */
  val Code = "UNROUTED_IDENTIFIER_FIELD"

  /** Distinct field patterns reported per record; further patterns share one diagnostic. */
  val MaxPatterns = 16

  /** Values kept in one diagnostic's `rawValue` (all are counted). */
  val MaxValuesKept = 64

  /** The `field` of the diagnostic that holds the patterns beyond [[MaxPatterns]]. */
  val OverflowField = "*"

  /** Counter kinds (a fixed set): value shapes, then `KEY` (key-only hit). */
  val Kinds: Vector[String] =
    Vector("DOI", "ORCID", "ARXIV", "OPENALEX", "ROR", "WIKIDATA", "RESOLVER_URL", "ISSN", "ISBN")
  val KeyOnly = "KEY"

  /** The counter of hits under an excluded pattern. */
  val Excluded = "EXCLUDED"

  /** Sources job 2 scans. */
  val Sources: Vector[SourceType] = Vector(SourceType.OpenAlex, SourceType.Crossref)

  /** Every counter name of group `ScholarChain.UnroutedIdentifier` (22). */
  def counterNames: Vector[String] =
    Sources.flatMap(s => (Kinds :+ KeyOnly :+ Excluded).map(k => s"${s.wire}:$k")).sorted

  /** Identifier-like keys, compared after `strip` and ASCII lower-casing. */
  val IdKeys: Set[String] = Set(
    "id",
    "ids",
    "doi",
    "issn",
    "issn_l",
    "eissn",
    "isbn",
    "orcid",
    "ror",
    "grid",
    "isni",
    "wikidata",
    "pmid",
    "pmcid",
    "mag",
    "arxiv",
    "openalex",
    "dblp",
    "dblp-pid",
    "member",
    "prefix"
  )

  /** Identifier-like key suffixes (after `strip` and ASCII lower-casing). */
  val IdKeySuffixes: Vector[String] = Vector("_id", "_ids", "-id", "-ids")

  def idLikeKey(k: String): Boolean = {
    val l = k.strip().toLowerCase(Locale.ROOT)
    IdKeys.contains(l) || IdKeySuffixes.exists(l.endsWith)
  }

  /** Hosts of identifier resolvers (lower case): a URL on one of them is identifier-shaped. */
  val ResolverHosts: Set[String] = Set(
    "openalex.org",
    "orcid.org",
    "doi.org",
    "dx.doi.org",
    "ror.org",
    "wikidata.org",
    "www.wikidata.org",
    "arxiv.org",
    "pubmed.ncbi.nlm.nih.gov",
    "www.ncbi.nlm.nih.gov",
    "id.crossref.org",
    "isni.org",
    "viaf.org",
    "id.loc.gov",
    "hdl.handle.net",
    "identifiers.org",
    "n2t.net"
  )

  private val UrlHost = "^(?i:https?)://([^/?#:@\\s]+)".r.unanchored
  private val Issn = "^[0-9]{4}-[0-9]{3}[0-9Xx]$".r
  private val Isbn10Hyphenated = "^[0-9]{1,5}[- ][0-9]{1,7}[- ][0-9]{1,7}[- ][0-9Xx]$".r
  private val Isbn13 = "^97[89][- ]?(?:[0-9][- ]?){9}[0-9]$".r

  private val YearRange = "^(1[5-9][0-9]{2}|20[0-9]{2})-(1[5-9][0-9]{2}|20[0-9]{2})$".r

  /**
   * A year range (`2019-2020`): both halves in 1500..2099 and the second not before the first
   * (review R7-NIT-2). It has the ISSN shape, but it is a date, so it is not identifier-shaped.
   * Residual: a real ISSN of this form (for example `1999-2005`) is not a value shape either.
   */
  def yearRange(s: String): Boolean = s match {
    case YearRange(a, b) => b.toInt >= a.toInt
    case _ => false
  }

  private def host(s: String): Option[String] = s match {
    case UrlHost(h) => Some(h.toLowerCase(Locale.ROOT))
    case _ => None
  }

  /** The kind of an identifier-shaped value ([[Kinds]]), if it is one. */
  def valueKind(raw: String): Option[String] = {
    val s = raw.strip()
    if (s.isEmpty) None
    else if (ExternalIds.normalizeDoi(s).isRight) Some("DOI")
    else if (ExternalIds.normalizeOrcid(s).isRight) Some("ORCID")
    else if (ExternalIds.normalizeArxiv(s).isRight) Some("ARXIV")
    else
      host(s) match {
        case Some("openalex.org") => Some("OPENALEX")
        case Some("ror.org") => Some("ROR")
        case Some("wikidata.org" | "www.wikidata.org") => Some("WIKIDATA")
        case Some(h) if ResolverHosts.contains(h) => Some("RESOLVER_URL")
        case _ =>
          if (Issn.matches(s) && !yearRange(s)) Some("ISSN")
          else if (
            (Isbn13.matches(s) && s.count(_.isDigit) == 13) ||
            (Isbn10Hyphenated
              .matches(s) && s.count(ch => ch.isDigit || ch == 'X' || ch == 'x') == 10)
          ) Some("ISBN")
          else None
      }
  }

  /**
   * The core namespace a value normalizes under, by shape: `doi`, `orcid`, `arxiv`, or `openalex`
   * for an OpenAlex URL that normalizes. Used to route fields whose values may or may not be
   * identifiers (Crossref `assertion[]`).
   */
  def namespaceOf(raw: String): Option[Namespace] = valueKind(raw) match {
    case Some("DOI") => Some(Namespace.Doi)
    case Some("ORCID") => Some(Namespace.Orcid)
    case Some("ARXIV") => Some(Namespace.Arxiv)
    case Some("OPENALEX") if ExternalIds.normalizeOpenAlex(raw).isRight => Some(Namespace.OpenAlex)
    case _ => None
  }

  /**
   * A field the normalizer reads for record output without its collector (review R7-MINOR-1): it is
   * consumed only when the normalizer actually read it, that is when `when` holds for the record
   * and, for a `scalar` rule, only when the value is a string or a number (the normalizer reads
   * only text or numbers there, so an object or a list at that path is walked like any other
   * member). A non-scalar rule consumes the subtree.
   */
  final case class ReadRule(
      pattern: String,
      scalar: Boolean = true,
      when: ujson.Obj => Boolean = _ => true
  )

  private def hasArr(o: ujson.Obj, k: String): Boolean =
    o.value.get(k).exists(_.isInstanceOf[ujson.Arr])
  private def nonEmptyArr(o: ujson.Obj, k: String): Boolean = o.value.get(k).exists {
    case ujson.Arr(xs) => xs.nonEmpty
    case _ => false
  }
  private def titleHasText(o: ujson.Obj): Boolean = o.value.get("title").exists {
    case ujson.Str(s) => s.strip().nonEmpty
    case _ => false
  }

  /**
   * The Crossref date field the year is read from: the first of `issued`, `published` that is an
   * object with a non-null `date-parts` (the rule of `CrossrefNormalizer`), if any.
   */
  def crossrefYearField(o: ujson.Obj): Option[String] =
    Vector("issued", "published").find(k =>
      o.value.get(k).exists {
        case d: ujson.Obj => d.value.get("date-parts").exists(_ != ujson.Null)
        case _ => false
      }
    )

  /**
   * Fields the normalizer reads for record output without the collector, each consumed only when it
   * was actually read ([[ReadRule]], review R7-MINOR-1).
   */
  val Consumed: Map[SourceType, Vector[ReadRule]] = Map(
    SourceType.OpenAlex -> Vector(
      ReadRule("id"),
      ReadRule("doi"),
      ReadRule("ids.doi"),
      ReadRule("title"),
      // read only when `title` has no text
      ReadRule("display_name", when = o => !titleHasText(o)),
      ReadRule("publication_year"),
      ReadRule("type"),
      ReadRule("updated_date"),
      ReadRule(OpenAlexNormalizer.AbstractField, scalar = false),
      ReadRule("authorships[].raw_author_name"),
      // a name: the fallback mention name, else the second name (CP gap (g)); always text
      ReadRule("authorships[].author.display_name"),
      ReadRule("authorships[].institutions[].display_name"),
      ReadRule("authorships[].institutions[].country_code"),
      ReadRule("primary_location.source.display_name"),
      ReadRule("primary_location.source.type"),
      // links come from `locations[]` when it is a list, else from `primary_location`
      ReadRule("primary_location.landing_page_url", when = o => !hasArr(o, "locations")),
      ReadRule("primary_location.pdf_url", when = o => !hasArr(o, "locations")),
      ReadRule("locations[].landing_page_url"),
      ReadRule("locations[].pdf_url"),
      ReadRule("topics[].display_name"),
      ReadRule("primary_topic.display_name"),
      // work order HP2: read for work-topic links and source mention attributes (D1 (c), (g))
      ReadRule("topics[].score"),
      ReadRule("primary_topic.score"),
      ReadRule("authorships[].author_position"),
      ReadRule("authorships[].raw_affiliation_strings[]")
    ),
    SourceType.Crossref -> Vector(
      ReadRule("DOI"),
      ReadRule("URL"),
      ReadRule("type"),
      // a Crossref title is a list (else the record is rejected); its text elements are read
      ReadRule("title[]"),
      ReadRule("container-title[]"),
      ReadRule("issued", scalar = false, when = o => crossrefYearField(o).contains("issued")),
      ReadRule(
        "published",
        scalar = false,
        when = o => crossrefYearField(o).contains("published")
      ),
      ReadRule("deposited.date-time"),
      ReadRule(CrossrefNormalizer.AbstractField, scalar = false),
      ReadRule("author[].name"),
      ReadRule("author[].given"),
      ReadRule("author[].family"),
      ReadRule("link[].URL"),
      // work order HP2: read for work-topic links and source mention attributes (D1 (c), (g))
      ReadRule("subject[]"),
      ReadRule("author[].sequence"),
      ReadRule("author[].affiliation[].name")
    )
  )

  /**
   * Work order HP3 item 0 (review U1-MINOR-2): the [[Consumed]] text fields kept as labels or
   * affiliation texts (work order HP2). A value of one of them that is, as a whole,
   * identifier-shaped (any [[valueKind]]) is still kept as text by the normalizer, and is also
   * reported and counted here as before HP2, so that no whole-value identifier disappears silently.
   * Identifiers inside longer text are not reported (as for every other text field).
   */
  val LabelReads: Map[SourceType, Set[String]] = Map(
    SourceType.OpenAlex -> Set("authorships[].raw_affiliation_strings[]"),
    SourceType.Crossref -> Set("subject[]", "author[].affiliation[].name")
  )

  /**
   * Exclusions that hold only under a condition on the record (review R7-MINOR-1 and MINOR-2): a
   * copy the normalizer did not read because it read the original. When the condition fails, the
   * field is walked (consumed by a [[ReadRule]], or reported).
   */
  final case class ConditionalExclusion(
      pattern: String,
      reason: String,
      condition: String,
      when: ujson.Obj => Boolean
  )

  val ConditionalExclusions: Map[SourceType, Vector[ConditionalExclusion]] = Map(
    SourceType.OpenAlex -> Vector(
      ConditionalExclusion(
        "display_name",
        "a copy of the work title; title has text and is read",
        "title has text",
        titleHasText
      ),
      // review R8-NIT-2: only a non-empty locations[] can hold the copy; with an empty list the
      // primary links are neither read nor copied, so the backstop walks and reports them
      ConditionalExclusion(
        "primary_location.landing_page_url",
        "a copy of a locations[] link, read there",
        "locations is a non-empty list",
        o => nonEmptyArr(o, "locations")
      ),
      ConditionalExclusion(
        "primary_location.pdf_url",
        "a copy of a locations[] link, read there",
        "locations is a non-empty list",
        o => nonEmptyArr(o, "locations")
      ),
      ConditionalExclusion(
        "grants",
        "legacy alias of funders[] and awards[], which carry the same funder and award IDs and are routed",
        "funders or awards is a non-empty list",
        o => nonEmptyArr(o, "funders") || nonEmptyArr(o, "awards")
      )
    ),
    SourceType.Crossref -> Vector(
      ConditionalExclusion(
        "published",
        "a publication date; the year is read from issued",
        "issued has date-parts",
        o => crossrefYearField(o).contains("issued")
      )
    )
  )

  /**
   * Field patterns deliberately not routed, each with its reason. A pattern covers its subtree. A
   * hit here is counted under `<SOURCE>:EXCLUDED`; it is not reported and not counted as preserved.
   */
  val Exclusions: Map[SourceType, Vector[(String, String)]] = Map(
    SourceType.OpenAlex -> Vector(
      "keywords[].id" -> "OpenAlex keyword URL: a vocabulary term, not an identity of a work, person, institution or venue",
      "sustainable_development_goals[].id" -> "UN SDG URL: a classification term, not an identity",
      "mesh[].descriptor_ui" -> "MeSH descriptor code: a subject term, not an identity",
      "mesh[].qualifier_ui" -> "MeSH qualifier code: a subject term, not an identity",
      "open_access.oa_url" -> "a copy of a location's landing or PDF URL (a link, read under locations[])",
      "best_oa_location.landing_page_url" -> "a copy of a locations[] link, read there",
      "best_oa_location.pdf_url" -> "a copy of a locations[] link, read there",
      "biblio" -> "volume, issue and page numbers; a page range can look like an ISSN"
    ),
    SourceType.Crossref -> Vector(
      "prefix" -> "the DOI registrant prefix, derivable from DOI",
      "member" -> "Crossref member (depositor account) number, not an identity of the work or a contributor",
      "issn-type" -> "typed copy of ISSN[], which is routed",
      "isbn-type" -> "typed copy of ISBN[], which is routed",
      "page" -> "page range; can look like an ISSN"
    )
  )

  /** One identifier-shaped or identifier-keyed leaf. */
  final case class Hit(field: String, pattern: String, value: String, kind: String)

  /**
   * The backstop result: the diagnostics to append, the counts per counter kind (sorted), the
   * reported hits and the excluded hits (both in walk order).
   */
  final case class Result(
      issues: Vector[SourceIssue],
      counts: Vector[(String, Long)],
      hits: Vector[Hit],
      excluded: Vector[Hit]
  )

  /** Scans `record` of `source` given the field paths its collector consumed. */
  def scan(source: SourceType, record: ujson.Obj, consumed: String => Boolean): Result = {
    // read rules and conditional exclusions that hold for this record (R7-MINOR-1, MINOR-2)
    val active = Consumed.getOrElse(source, Vector.empty).filter(_.when(record))
    val scalarRead = active.filter(_.scalar).map(_.pattern).toSet
    val subtreeRead = active.filterNot(_.scalar).map(_.pattern).toSet
    def read(pat: String, v: ujson.Value): Boolean =
      subtreeRead.contains(pat) || (scalarRead.contains(pat) && (v match {
        case _: ujson.Str | _: ujson.Num => true
        case _ => false
      }))
    val excl = Exclusions.getOrElse(source, Vector.empty).map(_._1).toSet ++
      ConditionalExclusions
        .getOrElse(source, Vector.empty)
        .filter(_.when(record))
        .map(_.pattern)
    val labels = LabelReads.getOrElse(source, Set.empty)
    val hits = Vector.newBuilder[Hit]
    val excluded = Vector.newBuilder[Hit]
    val deep = Vector.newBuilder[SourceIssue]
    def leaf(path: String, key: String, value: String, isText: Boolean, ex: Boolean): Unit = {
      val kind =
        (if (isText) valueKind(value) else None).orElse(Option.when(idLikeKey(key))(KeyOnly))
      kind.foreach { k =>
        val h = Hit(path, Collector.pattern(path), value, k)
        if (ex) excluded += h else hits += h
      }
    }
    // `depth` = nesting level of `v` (a top-level member is 1); bounded (review R7-NIT-4)
    def walk(path: String, key: String, v: ujson.Value, ex: Boolean, depth: Int): Unit = {
      val pat = Collector.pattern(path)
      if (!consumed(path) && !read(pat, v)) {
        val ex2 = ex || excl.contains(pat)
        v match {
          case _: ujson.Obj | _: ujson.Arr if depth >= JsonExcerpt.MaxDepth =>
            deep += SourceIssue(
              SourceDiagnosticCodes.UnexpectedShape,
              path,
              JsonExcerpt.DeepMarker,
              s"nested deeper than ${JsonExcerpt.MaxDepth} levels; not scanned"
            )
          case o: ujson.Obj =>
            o.value.toVector.sortBy(_._1).foreach { (k, x) =>
              walk(s"$path.${Collector.seg(k)}", k, x, ex2, depth + 1)
            }
          case a: ujson.Arr =>
            a.value.zipWithIndex.foreach((x, i) => walk(s"$path[$i]", key, x, ex2, depth + 1))
          case ujson.Str(s) => if (s.strip().nonEmpty) leaf(path, key, s, true, ex2)
          case n: ujson.Num => leaf(path, key, ujson.write(n), false, ex2)
          case _ => ()
        }
      } else if (labels.contains(pat))
        // HP3 item 0 (U1-MINOR-2): a label read as text whose whole value is identifier-shaped
        v match {
          case ujson.Str(s) if s.strip().nonEmpty =>
            valueKind(s).foreach { k =>
              val h = Hit(path, pat, s, k)
              if (ex || excl.contains(pat)) excluded += h else hits += h
            }
          case _ => ()
        }
    }
    JsonExcerpt.strip(record) match {
      case o: ujson.Obj =>
        o.value.toVector.sortBy(_._1).foreach((k, x) => walk(Collector.seg(k), k, x, false, 1))
      case _ => ()
    }
    val hs = hits.result()
    val ex = excluded.result()
    val byPattern = hs.groupBy(_.pattern)
    val order = hs.map(_.pattern).distinct
    def issue(field: String, group: Vector[Hit], what: String): SourceIssue =
      SourceIssue(
        Code,
        field,
        Collector.joined(group.take(MaxValuesKept).map(_.value)),
        s"${group.size} value(s) $what look like identifiers " +
          s"(${group.map(_.kind).distinct.mkString(",")}) " +
          // HX5 (R21 M5-NIT-2): a label field is read by a rule, as text; only no identifier rule
          // reads it. Label hits beyond MaxPatterns go to the overflow entry ("not preserved"
          // there, although their text is kept; HADOOP.md)
          (if (labels.contains(field))
             "but this mapping reads this field only as text (label or affiliation text): " +
               "kept as text only, not as an identifier"
           else "but no rule of this mapping reads them; not preserved") +
          "; rawValue lists them as a JSON array of strings"
      )
    val listed = order.take(MaxPatterns).map(p => issue(p, byPattern(p), s"at $p"))
    val rest = order.drop(MaxPatterns)
    val overflow =
      if (rest.isEmpty) Vector.empty
      else
        Vector(
          issue(
            OverflowField,
            rest.flatMap(byPattern),
            s"in ${rest.size} further field pattern(s) (${rest.take(8).mkString(", ")}" +
              s"${if (rest.size > 8) ", …" else ""})"
          )
        )
    val counts =
      (hs.map(_.kind) ++ ex.map(_ => Excluded))
        .groupMapReduce(identity)(_ => 1L)(_ + _)
        .toVector
        .sortBy(_._1)
    Result(listed ++ overflow ++ deep.result(), counts, hs, ex)
  }

  /** The counter name of `kind` for `source`. */
  def counterName(source: SourceType, kind: String): String = s"${source.wire}:$kind"
}
