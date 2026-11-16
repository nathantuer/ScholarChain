package scholarchain.hadoop.dblp

import java.io.StringReader
import javax.xml.stream.{XMLInputFactory, XMLStreamConstants, XMLStreamException}

import scala.util.matching.Regex

import scholarchain.core.ids.{ExternalIds, IdEncoding, Namespace, SourceRecordIds, StableIds}
import scholarchain.core.layout.RecordKeys
import scholarchain.core.model.*
import scholarchain.core.normalize.TextNormalization
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.{DiagnosticCodes, RejectReasons}

/** One `author` element: its text (whitespace-trimmed) and its raw `orcid` attribute. */
final case class DblpAuthor(name: String, orcid: Option[String])

/**
 * Every field job 1 extracts from one DBLP record (README Phase 4 job 1: key, title, author
 * sequence, year, venue fields, ee links, URLs and record type). Values are as published after
 * entity decoding; nothing is normalized here.
 *
 * @param titleText
 *   all inner text of `title` as the XML parser reports it: markup removed, entities decoded once,
 *   CDATA content kept as text (without its wrapper), comments and processing instructions dropped
 *   (display form). `normalizedTitle` is derived from this same text (work order HX6, see
 *   [[DblpRecordParser.titleNormalizationInput]]).
 */
final case class ParsedDblpRecord(
    recordType: String,
    key: String,
    mdate: Option[String],
    publtype: Option[String],
    authors: Vector[DblpAuthor],
    editors: Vector[String],
    titleText: Option[String],
    year: Option[String],
    journal: Option[String],
    booktitle: Option[String],
    ee: Vector[String],
    urls: Vector[String],
    crossref: Option[String],
    /** Each `ee` text as read, before `String.strip` (non-canonical counting, work order HP1). */
    eeRaw: Vector[String] = Vector.empty
)

/** Why a record was rejected: a reason code of [[RejectReasons]] and a message. */
final case class DblpReject(reasonCode: String, reason: String, recordId: Option[String])

/** Link statistics of one record (counters only). */
final case class LinkStats(doiLinks: Int, invalidDoiLinks: Int, arxivLinks: Int, invalidArxiv: Int)

/**
 * A field value of a kept record that was left out of the curated records (a code of
 * [[scholarchain.hadoop.common.DiagnosticCodes]]); the job adds its location and writes it as a
 * `field-diagnostic-v1` line.
 */
final case class DblpFieldIssue(code: String, field: String, rawValue: String, message: String)

/**
 * Everything job 1 derives from one kept DBLP publication: its work record (with its mentions), its
 * source work attributes (P4-l, CONTRACTS.md section 5.7), the invalid identifiers it carries
 * (CONTRACTS.md section 5.6, sorted by file key), the values left out, and link statistics. Every
 * record here passed core validation.
 */
final case class DblpExtraction(
    work: WorkRecord,
    attributes: SourceWorkAttributes,
    unsupported: Vector[UnsupportedIdentifier],
    issues: Vector[DblpFieldIssue],
    stats: LinkStats,
    /**
     * README job 3 (work order HP1): the record's exact identifier occurrences (`RECORD_ID` at
     * `key`, `WORK_ID` at `ee[i]`, `AUTHOR_ID` at `author[i].orcid`), validated, sorted by file
     * key.
     */
    occurrences: Vector[ExactIdentifierOccurrence] = Vector.empty,
    /** (namespace, field path) of every non-canonical value (`NonCanonicalIds`, work order HP1). */
    noncanonical: Vector[(String, String)] = Vector.empty
)

/**
 * DBLP `ee` link kinds, the rule job 1 has always used for `WorkRecord.doi` and `arxivId`: a DOI
 * link starts with one of [[DoiPrefixes]], an arXiv link with one of [[ArxivPrefixes]] (both
 * compared ignoring case as Java `regionMatches(true, …)` does, see [[hasPrefix]]); the value is
 * the core section 2 normal form of the link. README job 3 uses it for every `ee`, so every valid
 * DOI and arXiv link of a work becomes a `WORK_ID` occurrence (not only the first, which the work
 * record holds).
 */
object DblpLinks {
  val DoiPrefixes: Vector[String] =
    Vector("https://doi.org/", "http://doi.org/", "https://dx.doi.org/", "http://dx.doi.org/")
  val ArxivPrefixes: Vector[String] = Vector("https://arxiv.org/abs/", "http://arxiv.org/abs/")

  /**
   * True when `s` starts with one of `ps`, compared like core's prefix stripping (`Namespaces`) and
   * the dataset validator: Java `String.regionMatches(true, 0, p, 0, p.length)`, which compares
   * char by char after upper- and lower-casing each char (review R16 S4-1). So `httpſ://doi.org/…`
   * (U+017F, whose upper case is `S`) is a DOI link, as it is for core; `toLowerCase` followed by
   * `startsWith` would not match it.
   */
  def hasPrefix(s: String, ps: Vector[String]): Boolean =
    ps.exists(p => s.regionMatches(true, 0, p, 0, p.length))

  /** The DOI of a DOI link, when the link is one and its DOI is valid. */
  def doi(link: String): Option[String] =
    if (hasPrefix(link, DoiPrefixes)) ExternalIds.normalizeDoi(link).toOption else None

  /** The arXiv ID of an arXiv link, when the link is one and its ID is valid. */
  def arxiv(link: String): Option[String] =
    if (hasPrefix(link, ArxivPrefixes)) ExternalIds.normalizeArxiv(link).toOption else None
}

object DblpRecordParser {

  /**
   * The input of `TextNormalization.title` (core `title-norm-v1`) for a DBLP title (work order HX6,
   * defects D1 and D2). `text` is the title as the XML parser reports it: markup already removed,
   * entities already decoded once, CDATA content kept as text, comments and processing instructions
   * dropped. The three XML-significant characters `&`, `<` and `>` are escaped as `&amp;`, `&lt;`
   * and `&gt;`, so the rule finds no tag to remove and its one decoding pass only restores them: no
   * text is decoded twice (`&amp;lt;` in the XML stays the text `&lt;`) and no decoded text is
   * taken for markup (`&lt;i&gt;` stays the words of the text). The rule therefore reads the text
   * stored in `WorkRecord.title` as literal text. Applying the rule to the stored title directly
   * gives the same result only when that text holds no `&`, `<` or `>`; job 4 builds its DBLP title
   * keys through this helper too (work order HX7).
   *
   * Before HX6 the rule was applied to the raw inner XML of `title`, which the rule does not parse:
   * a CDATA wrapper left the word `cdata`, and comment and processing-instruction text was kept.
   */
  def titleNormalizationInput(text: String): String = {
    val b = new java.lang.StringBuilder(text.length + 16)
    text.foreach {
      case '&' => b.append("&amp;")
      case '<' => b.append("&lt;")
      case '>' => b.append("&gt;")
      case c => b.append(c)
    }
    b.toString
  }
}

/**
 * Parses one scanned DBLP record and maps it to a core [[WorkRecord]] (with its ordered
 * [[AuthorMention]]s). One instance per task: the XML factory is not shared between tasks.
 *
 * Parsing (in this order; the first failure decides the reject reason):
 *   1. status: an unclosed or oversize record is rejected (`UNCLOSED_RECORD`, `OVERSIZE_RECORD`);
 *   2. DTD entities are resolved offline ([[DblpEntities]]); an undefined one is
 *      `UNDEFINED_ENTITY`;
 *   3. the record is parsed with the JDK StAX parser, DTD support and external entities disabled
 *      (no network, no expansion attacks); a well-formedness error is `XML_PARSE_ERROR`;
 *   4. key: absent or empty is `MISSING_KEY`; not in the CONTRACTS.md section 2.1 DBLP form is
 *      `MALFORMED_KEY`;
 *   5. `www` records (person and web pages) are not publications and core has no contract for them:
 *      `UNSUPPORTED_RECORD_TYPE`;
 *   6. `year` not four digits in 1000..9999 is `MALFORMED_YEAR`;
 *   7. an author with blank text is `EMPTY_AUTHOR`;
 *   8. a publication without title text is `MISSING_TITLE`; a title that normalizes to the empty
 *      string is `UNNORMALIZABLE_TITLE` (decided by which step failed, never by message text);
 *   9. the built records must pass core validation, else `SCHEMA_FAILURE`.
 *
 * Values that do not reject the record (human decision on review R1 MINOR-4): an `orcid` attribute
 * that core's ORCID rule rejects is left out of the mention (`orcid` null) and preserved as an
 * `UnsupportedIdentifier` (`INVALID_FOR_NAMESPACE`, namespace `orcid`, field path
 * `author[i].orcid`, 0-based `i`); a blank `orcid` attribute and an `mdate` that is not a valid
 * `YYYY-MM-DD` calendar date are left out and reported as field diagnostics (`BLANK_ORCID`,
 * `MALFORMED_MDATE`). The same applies to a source-work-attribute value that core's
 * `SourceWorkAttributes` rule refuses (`INVALID_ATTRIBUTE`) and to `url` elements after the first
 * (`EXTRA_URL`).
 */
final class DblpRecordParser {

  private val factory: XMLInputFactory = {
    val f = XMLInputFactory.newDefaultFactory()
    f.setProperty(XMLInputFactory.SUPPORT_DTD, java.lang.Boolean.FALSE)
    f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, java.lang.Boolean.FALSE)
    f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, java.lang.Boolean.FALSE)
    f.setProperty(XMLInputFactory.IS_COALESCING, java.lang.Boolean.TRUE)
    f
  }

  private val KeyGuess: Regex = "\\bkey\\s*=\\s*\"([^\"]*)\"".r
  private val Date: Regex = "^[0-9]{4}-[0-9]{2}-[0-9]{2}$".r
  private val Year: Regex = "^[0-9]{4}$".r

  /** The `key` attribute as it appears in the raw text, for reject records only. */
  def keyGuess(chunk: String): Option[String] =
    KeyGuess.findFirstMatchIn(chunk).map(_.group(1)).filter(_.nonEmpty)

  private def reject(code: String, msg: String, key: Option[String]): Left[DblpReject, Nothing] =
    Left(DblpReject(code, msg, key))

  /** Parses one scanned record (decoded text) into its extracted fields, or a reject. */
  def parse(
      chunk: String,
      recordType: String,
      status: RecordStatus
  ): Either[DblpReject, ParsedDblpRecord] = {
    val guess = keyGuess(chunk)
    status match {
      case RecordStatus.Unclosed =>
        reject(
          RejectReasons.UnclosedRecord,
          s"<$recordType> record has no end tag before the next record, </dblp> or end of input",
          guess
        )
      case RecordStatus.Oversize =>
        reject(RejectReasons.OversizeRecord, s"<$recordType> record exceeds the byte limit", guess)
      case RecordStatus.Complete =>
        val (resolved, undefined) = DblpEntities.resolve(chunk)
        if (undefined.nonEmpty)
          reject(
            RejectReasons.UndefinedEntity,
            "undefined entity: " + undefined.map(u => s"&$u;").mkString(", "),
            guess
          )
        else xml(resolved, recordType, guess).flatMap(check)
    }
  }

  private final class Child(val name: String, val attrs: Map[String, String]) {
    val text = new java.lang.StringBuilder
  }

  private def xml(
      resolved: String,
      recordType: String,
      guess: Option[String]
  ): Either[DblpReject, ParsedDblpRecord] =
    try {
      val r = factory.createXMLStreamReader(new StringReader(resolved))
      try {
        var depth = 0
        var rootName = ""
        var rootAttrs = Map.empty[String, String]
        val children = Vector.newBuilder[Child]
        var current: Child = null
        def attrs(): Map[String, String] =
          (0 until r.getAttributeCount)
            .map(i => r.getAttributeLocalName(i) -> r.getAttributeValue(i))
            .toMap
        while (r.hasNext) {
          r.next() match {
            case XMLStreamConstants.START_ELEMENT =>
              if (depth == 0) { rootName = r.getLocalName; rootAttrs = attrs() }
              else if (depth == 1) current = new Child(r.getLocalName, attrs())
              depth += 1
            case XMLStreamConstants.END_ELEMENT =>
              depth -= 1
              if (depth == 1 && current != null) { children += current; current = null }
            case XMLStreamConstants.CHARACTERS | XMLStreamConstants.CDATA |
                XMLStreamConstants.SPACE =>
              if (current != null) current.text.append(r.getText)
            case _ => ()
          }
        }
        if (rootName != recordType)
          reject(
            RejectReasons.XmlParseError,
            s"root element '$rootName' is not <$recordType>",
            guess
          )
        else {
          val cs = children.result()
          def texts(n: String): Vector[String] =
            cs.filter(_.name == n).map(_.text.toString.strip())
          def first(n: String): Option[String] = texts(n).headOption
          Right(
            ParsedDblpRecord(
              recordType = recordType,
              key = rootAttrs.getOrElse("key", ""),
              mdate = rootAttrs.get("mdate"),
              publtype = rootAttrs.get("publtype"),
              authors = cs
                .filter(_.name == "author")
                .map(c => DblpAuthor(c.text.toString.strip(), c.attrs.get("orcid"))),
              editors = texts("editor"),
              titleText = first("title"),
              year = first("year"),
              journal = first("journal"),
              booktitle = first("booktitle"),
              ee = texts("ee"),
              urls = texts("url"),
              crossref = first("crossref"),
              eeRaw = cs.filter(_.name == "ee").map(_.text.toString)
            )
          )
        }
      } finally r.close()
    } catch {
      case e: XMLStreamException =>
        reject(
          RejectReasons.XmlParseError,
          s"XML parse error: ${Option(e.getMessage).getOrElse("").replaceAll("\\s+", " ")}",
          guess
        )
    }

  private def check(
      p: ParsedDblpRecord
  ): Either[DblpReject, ParsedDblpRecord] = {
    val key = Option(p.key).filter(_.nonEmpty)
    if (key.isEmpty) reject(RejectReasons.MissingKey, "missing required attribute key", None)
    else
      SourceRecordIds.check(SourceType.Dblp, p.key) match {
        case Some(m) => reject(RejectReasons.MalformedKey, s"malformed DBLP key: $m", key)
        case None if p.recordType == DblpRecordTypes.Www =>
          reject(
            RejectReasons.UnsupportedRecordType,
            "www records are person or web pages, not publications; core defines no record for " +
              "them",
            key
          )
        case None if p.year.exists(y => !Year.matches(y) || y.toInt < 1000) =>
          reject(RejectReasons.MalformedYear, s"malformed year '${p.year.get}'", key)
        case None if p.authors.exists(_.name.isEmpty) =>
          reject(RejectReasons.EmptyAuthor, "empty author element", key)
        case None if p.titleText.forall(_.isEmpty) =>
          reject(RejectReasons.MissingTitle, "missing title", key)
        case None => Right(p)
      }
  }

  /**
   * True when `d` is an ISO-8601 calendar date `YYYY-MM-DD`: the shape and a real date
   * (`2026-02-30` is not). The same test as core's `SourceWorkAttributes.sourceModified` rule
   * (CONTRACTS.md section 7.1); every attributes record is also validated by core.
   */
  def isCalendarDate(d: String): Boolean =
    Date.matches(d) && scala.util.Try(java.time.LocalDate.parse(d)).isSuccess

  private val DoiPrefixes = DblpLinks.DoiPrefixes
  private val ArxivPrefixes = DblpLinks.ArxivPrefixes

  private def hasPrefix(s: String, ps: Vector[String]): Boolean = DblpLinks.hasPrefix(s, ps)

  /**
   * README job 3 (work order HP1): the exact identifier occurrences of a kept publication and its
   * non-canonical values. `RECORD_ID` at `key`; `WORK_ID` for every `ee[i]` that is a valid DOI or
   * arXiv link ([[DblpLinks]]); `AUTHOR_ID` for every valid `author[i].orcid` (position `i + 1`).
   * Non-canonical (dataset rule, `datasets/schemas/dblp.md`): a DOI `ee` whose text was stripped,
   * whose carrier is not one lower-case DOI URL prefix, or whose DOI is not lower case; an `@orcid`
   * that differs from its normal form as written.
   */
  private def identifiers(
      p: ParsedDblpRecord,
      work: WorkRecord,
      provenance: Provenance
  ): Either[String, (Vector[ExactIdentifierOccurrence], Vector[(String, String)])] = {
    import scholarchain.hadoop.common.{NonCanonicalIds, Occurrences}
    val nc = Vector.newBuilder[(String, String)]
    def occ(ns: Namespace, v: String, r: IdentifierRelation, pos: Option[Int], f: String) =
      Occurrences.of(ns, v, r, SourceType.Dblp, p.key, pos, f, provenance)
    val own = occ(Namespace.Dblp, p.key, IdentifierRelation.RecordId, None, "key")
    // fail closed (review R16 S2-NIT-4, S2-MINOR-2): every `ee` has its text as read; without it
    // the strip rule could not be applied, so the publication is rejected (`SCHEMA_FAILURE`)
    // instead of a value silently counted as canonical. The parser always fills both lists.
    if (p.eeRaw.size != p.ee.size)
      return Left(s"ee text as read is missing (${p.eeRaw.size} of ${p.ee.size} ee elements)")
    val links = p.ee.zipWithIndex.flatMap { (l, i) =>
      val raw = p.eeRaw(i)
      DblpLinks.doi(l) match {
        case Some(d) =>
          if (raw != l || NonCanonicalIds.notInCarrier(l, d, NonCanonicalIds.DoiUrlCarriers))
            nc += Namespace.Doi.key -> s"ee[$i]"
          Vector(occ(Namespace.Doi, d, IdentifierRelation.WorkId, None, s"ee[$i]"))
        case None =>
          DblpLinks
            .arxiv(l)
            .toVector
            .map(a => occ(Namespace.Arxiv, a, IdentifierRelation.WorkId, None, s"ee[$i]"))
      }
    }
    val authors = p.authors.zipWithIndex.flatMap { (a, i) =>
      (a.orcid, work.authors.lift(i).flatMap(_.orcid)) match {
        case (Some(raw), Some(n)) =>
          if (NonCanonicalIds.notAsWritten(raw, n)) nc += Namespace.Orcid.key -> s"author[$i].orcid"
          Vector(
            occ(Namespace.Orcid, n, IdentifierRelation.AuthorId, Some(i + 1), s"author[$i].orcid")
          )
        case _ => Vector.empty
      }
    }
    Occurrences.all(own +: (links ++ authors)).map(os => (Occurrences.sorted(os), nc.result()))
  }

  /**
   * Builds the core work record of a parsed publication.
   *
   *   - `workId`: CONTRACTS.md section 3.5 default precedence. The first DOI `ee` link in document
   *     order (`https://doi.org/` or `https://dx.doi.org/`, http or https) gives `w1:doi:`; else
   *     the first arXiv abstract link gives `w1:arxiv:`; else `w1:dblp:<key>`. `doi` and `arxivId`
   *     hold the first valid DOI and arXiv ID. Links that fail core's rule are counted and ignored.
   *   - `venueId` is null: core has no rule that derives a DBLP venue key from a record, and none
   *     is invented here (the `journal`/`booktitle` text goes to the source work attributes).
   *   - mentions: position i (1-based, document order) of `author`; `am1:` of (DBLP, key, i);
   *     `rawName` the trimmed text, `normalizedName` by `name-norm-v1`, `orcid` normalized from the
   *     attribute (null when invalid or blank; see the class comment); no `sourceAuthorIds` (the
   *     bulk XML supplies no PID, CONTRACTS.md section 3.6).
   *   - provenance: DBLP, the input file's snapshot, `[key]`, the run ID, schema version 1; the
   *     same provenance on the attributes and the unsupported identifiers.
   */
  def toWorkRecord(
      p: ParsedDblpRecord,
      snapshot: String,
      runId: String
  ): Either[DblpReject, DblpExtraction] = {
    import Validators.given
    val key = Some(p.key)
    val doiLinks = p.ee.filter(hasPrefix(_, DoiPrefixes))
    val dois = doiLinks.map(ExternalIds.normalizeDoi)
    val arxivLinks = p.ee.filter(hasPrefix(_, ArxivPrefixes))
    val arxivs = arxivLinks.map(ExternalIds.normalizeArxiv)
    val stats = LinkStats(
      doiLinks.size,
      dois.count(_.isLeft),
      arxivLinks.size,
      arxivs.count(_.isLeft)
    )
    val doi = dois.collectFirst { case Right(d) => d }
    val arxiv = arxivs.collectFirst { case Right(a) => a }
    val provenance = Provenance(
      sourceType = SourceType.Dblp,
      snapshot = snapshot,
      sourceRecordIds = Vector(p.key),
      runId = runId,
      schemaVersion = SchemaVersions.Current,
      upstreamSnapshots = Vector.empty,
      policyVersion = None
    )
    val issues = Vector.newBuilder[DblpFieldIssue]
    val unsupported = Vector.newBuilder[UnsupportedIdentifier]
    // R1 MINOR-4 (human decision): an invalid ORCID never rejects the publication.
    def orcidOf(raw: Option[String], i: Int): Option[String] = raw match {
      case None => None
      case Some(o) if o.strip().isEmpty =>
        issues += DblpFieldIssue(
          DiagnosticCodes.BlankOrcid,
          s"author[$i].orcid",
          o,
          "blank orcid attribute left out of the author mention"
        )
        None
      case Some(o) =>
        ExternalIds.normalizeOrcid(o) match {
          case Right(n) => Some(n)
          case Left(_) =>
            unsupported += UnsupportedIdentifier(
              schemaVersion = SchemaVersions.Current,
              source = SourceType.Dblp,
              sourceRecordId = p.key,
              fieldPath = s"author[$i].orcid",
              rawNamespace = "orcid",
              rawValue = o,
              reason = UnsupportedIdentifierReason.InvalidForNamespace,
              coreNamespace = Some(Namespace.Orcid.key),
              provenance = provenance
            )
            None
        }
    }
    // NIT-1: the reject reason follows the step that failed, never the message text.
    // HX6 (D1, D2): the normalized title comes from the same parsed text as `title`.
    val titleStep =
      TextNormalization.title(DblpRecordParser.titleNormalizationInput(p.titleText.get))
    val built: Either[String, WorkRecord] = for {
      workId <- doi
        .map(StableIds.work(Namespace.Doi, _))
        .orElse(arxiv.map(StableIds.work(Namespace.Arxiv, _)))
        .getOrElse(StableIds.work(Namespace.Dblp, p.key))
      normalizedTitle <- titleStep
      mentions <- p.authors.zipWithIndex.foldLeft[Either[String, Vector[AuthorMention]]](
        Right(Vector.empty)
      ) { case (acc, (a, i)) =>
        for {
          ms <- acc
          id <- StableIds.authorMention(SourceType.Dblp, p.key, i + 1)
          nn <- TextNormalization.name(a.name)
          orcid = orcidOf(a.orcid, i)
        } yield ms :+ AuthorMention(
          mentionId = id,
          schemaVersion = SchemaVersions.Current,
          workId = workId,
          position = i + 1,
          rawName = a.name,
          normalizedName = nn,
          orcid = orcid,
          sourceAuthorIds = Vector.empty,
          institutionIds = Vector.empty,
          provenance = provenance
        )
      }
    } yield WorkRecord(
      workId = workId,
      schemaVersion = SchemaVersions.Current,
      source = SourceType.Dblp,
      sourceRecordId = p.key,
      title = p.titleText.get,
      normalizedTitle = normalizedTitle,
      year = p.year.map(_.toInt),
      venueId = None,
      doi = doi,
      arxivId = arxiv,
      authors = mentions,
      abstractTextRef = None,
      provenance = provenance
    )
    def schema(errs: Vector[?]): String = errs.take(5).mkString("; ")
    (titleStep, built) match {
      case (Left(m), _) => reject(RejectReasons.UnnormalizableTitle, m, key)
      case (_, Left(m)) => reject(RejectReasons.SchemaFailure, m, key)
      case (_, Right(w)) =>
        Validation.validate(w) match {
          case Left(errs) => reject(RejectReasons.SchemaFailure, schema(errs), key)
          case Right(work) =>
            attributes(p, work, provenance) match {
              case Left(m) => reject(RejectReasons.SchemaFailure, m, key)
              case Right((attrs, attrIssues)) =>
                val us = unsupported
                  .result()
                  .sortWith((a, b) =>
                    IdEncoding.compareUtf8(
                      RecordKeys.unsupportedIdentifier(a),
                      RecordKeys.unsupportedIdentifier(b)
                    ) < 0
                  )
                (us.flatMap(Validation.errors(_)), identifiers(p, work, provenance)) match {
                  case (Vector(), Right((occ, nc))) =>
                    Right(
                      DblpExtraction(
                        work,
                        attrs,
                        us,
                        issues.result() ++ attrIssues,
                        stats,
                        occ,
                        nc
                      )
                    )
                  case (Vector(), Left(m)) => reject(RejectReasons.SchemaFailure, m, key)
                  case (errs, _) => reject(RejectReasons.SchemaFailure, schema(errs), key)
                }
            }
        }
    }
  }

  /**
   * The source work attributes of a kept publication (P4-l, approved; CONTRACTS.md section 5.7):
   *   - `links`: every `ee` in document order, trimmed, duplicates kept;
   *   - `url`: the first `url` (later ones are reported as `EXTRA_URL`);
   *   - `venueText`: `journal` when it has text, otherwise `booktitle`;
   *   - `crossrefKey`: `crossref`, in the DBLP key normal form when it is one, otherwise as given;
   *   - `publtype`: `@publtype` as given; `recordType`: the record element;
   *   - `sourceModified`: `@mdate` only when it is a valid `YYYY-MM-DD` calendar date (else
   *     `MALFORMED_MDATE`).
   *
   * Each optional value is checked with core's validator on its own (one field set on an otherwise
   * empty record); a value core refuses is left out and reported (`INVALID_ATTRIBUTE`), so a bad
   * link never costs the publication. The complete record is validated again.
   */
  private def attributes(
      p: ParsedDblpRecord,
      work: WorkRecord,
      provenance: Provenance
  ): Either[String, (SourceWorkAttributes, Vector[DblpFieldIssue])] = {
    import Validators.given
    StableIds.sourceWork(SourceType.Dblp, p.key).flatMap { sw =>
      val base = SourceWorkAttributes(
        sourceWorkId = sw,
        schemaVersion = SchemaVersions.Current,
        source = SourceType.Dblp,
        sourceRecordId = p.key,
        workId = work.workId,
        recordType = p.recordType,
        links = Vector.empty,
        url = None,
        venueText = None,
        crossrefKey = None,
        publtype = None,
        sourceModified = None,
        provenance = provenance
      )
      val baseErrors = Validation.errors(base)
      if (baseErrors.nonEmpty) Left(baseErrors.take(5).mkString("; "))
      else {
        val issues = Vector.newBuilder[DblpFieldIssue]
        def keep(field: String, raw: String, candidate: SourceWorkAttributes): Boolean =
          Validation.errors(candidate).isEmpty || {
            issues += DblpFieldIssue(
              DiagnosticCodes.InvalidAttribute,
              field,
              raw,
              s"$field value refused by core's SourceWorkAttributes rule; left out"
            )
            false
          }
        val links = p.ee.zipWithIndex.collect {
          case (l, i) if keep(s"ee[$i]", l, base.copy(links = Vector(l))) => l
        }
        val url = p.urls.headOption.filter(u => keep("url[0]", u, base.copy(url = Some(u))))
        p.urls.zipWithIndex.drop(1).foreach { (u, i) =>
          issues += DblpFieldIssue(
            DiagnosticCodes.ExtraUrl,
            s"url[$i]",
            u,
            "only the first url element is the record's url; this one is left out"
          )
        }
        val venue = p.journal
          .filter(_.nonEmpty)
          .map("journal" -> _)
          .orElse(p.booktitle.filter(_.nonEmpty).map("booktitle" -> _))
          .filter((f, v) => keep(f, v, base.copy(venueText = Some(v))))
          .map(_._2)
        val crossref = p.crossref
          .filter(_.nonEmpty)
          .map(c => ExternalIds.normalizeDblpKey(c).getOrElse(c))
          .filter(c => keep("crossref", c, base.copy(crossrefKey = Some(c))))
        val publtype = p.publtype.filter(t => keep("publtype", t, base.copy(publtype = Some(t))))
        val modified = p.mdate.filter { d =>
          isCalendarDate(d) || {
            issues += DblpFieldIssue(
              DiagnosticCodes.MalformedMdate,
              "mdate",
              d,
              "mdate is not a valid YYYY-MM-DD calendar date; sourceModified left unset"
            )
            false
          }
        }
        val a = base.copy(
          links = links,
          url = url,
          venueText = venue,
          crossrefKey = crossref,
          publtype = publtype,
          sourceModified = modified
        )
        Validation
          .validate(a)
          .left
          .map(_.take(5).mkString("; "))
          .map(_ -> issues.result())
      }
    }
  }
}
