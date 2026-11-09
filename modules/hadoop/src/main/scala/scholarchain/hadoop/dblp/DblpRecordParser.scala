package scholarchain.hadoop.dblp

import java.io.StringReader
import java.util.Locale
import javax.xml.stream.{XMLInputFactory, XMLStreamConstants, XMLStreamException}

import scala.util.matching.Regex

import scholarchain.core.ids.{ExternalIds, Namespace, SourceRecordIds, StableIds}
import scholarchain.core.model.*
import scholarchain.core.normalize.TextNormalization
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.RejectReasons

/** One `author` element: its text (whitespace-trimmed) and its raw `orcid` attribute. */
final case class DblpAuthor(name: String, orcid: Option[String])

/**
 * Every field job 1 extracts from one DBLP record (README Phase 4 job 1: key, title, author
 * sequence, year, venue fields, ee links, URLs and record type). Values are as published after
 * entity decoding; nothing is normalized here.
 *
 * @param titleText
 *   all inner text of `title`, markup removed (display form)
 * @param titleXml
 *   the inner XML of `title`, DTD entities resolved to numeric references, markup and predefined
 *   entities kept; this is the input of `TextNormalization.title`, which removes markup and decodes
 *   predefined entities exactly once (CONTRACTS.md section 2.2, step 3)
 */
final case class ParsedDblpRecord(
    recordType: String,
    key: String,
    mdate: Option[String],
    publtype: Option[String],
    authors: Vector[DblpAuthor],
    editors: Vector[String],
    titleText: Option[String],
    titleXml: Option[String],
    year: Option[String],
    journal: Option[String],
    booktitle: Option[String],
    ee: Vector[String],
    urls: Vector[String],
    crossref: Option[String]
)

/** Why a record was rejected: a reason code of [[RejectReasons]] and a message. */
final case class DblpReject(reasonCode: String, reason: String, recordId: Option[String])

/** Link statistics of one record (counters only). */
final case class LinkStats(doiLinks: Int, invalidDoiLinks: Int, arxivLinks: Int, invalidArxiv: Int)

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
 *   6. `mdate` not `YYYY-MM-DD` is `MALFORMED_MDATE`; `year` not four digits in 1000..9999 is
 *      `MALFORMED_YEAR`;
 *   7. an author with blank text is `EMPTY_AUTHOR`; an `orcid` attribute that core's ORCID rule
 *      rejects is `INVALID_ORCID` (the whole record, not only the field);
 *   8. a publication without title text is `MISSING_TITLE`; a title that normalizes to the empty
 *      string is `UNNORMALIZABLE_TITLE`;
 *   9. the built [[WorkRecord]] must pass core validation, else `SCHEMA_FAILURE`.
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
  private val TitleXml: Regex = "(?s)<title(?:\\s[^>]*)?>(.*?)</title\\s*>".r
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
              titleXml = TitleXml.findFirstMatchIn(resolved).map(_.group(1)),
              year = first("year"),
              journal = first("journal"),
              booktitle = first("booktitle"),
              ee = texts("ee"),
              urls = texts("url"),
              crossref = first("crossref")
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
        case None if p.mdate.exists(d => !Date.matches(d)) =>
          reject(RejectReasons.MalformedMdate, s"malformed mdate '${p.mdate.get}'", key)
        case None if p.year.exists(y => !Year.matches(y) || y.toInt < 1000) =>
          reject(RejectReasons.MalformedYear, s"malformed year '${p.year.get}'", key)
        case None if p.authors.exists(_.name.isEmpty) =>
          reject(RejectReasons.EmptyAuthor, "empty author element", key)
        case None =>
          p.authors.flatMap(_.orcid).find(o => ExternalIds.normalizeOrcid(o).isLeft) match {
            case Some(o) =>
              reject(RejectReasons.InvalidOrcid, s"invalid ORCID attribute '$o'", key)
            case None if p.titleText.forall(_.isEmpty) =>
              reject(RejectReasons.MissingTitle, "missing title", key)
            case None => Right(p)
          }
      }
  }

  private val DoiPrefixes =
    Vector("https://doi.org/", "http://doi.org/", "https://dx.doi.org/", "http://dx.doi.org/")
  private val ArxivPrefixes = Vector("https://arxiv.org/abs/", "http://arxiv.org/abs/")

  private def hasPrefix(s: String, ps: Vector[String]): Boolean = {
    val l = s.toLowerCase(Locale.ROOT)
    ps.exists(l.startsWith)
  }

  /**
   * Builds the core work record of a parsed publication.
   *
   *   - `workId`: CONTRACTS.md section 3.5 default precedence. The first DOI `ee` link in document
   *     order (`https://doi.org/` or `https://dx.doi.org/`, http or https) gives `w1:doi:`; else
   *     the first arXiv abstract link gives `w1:arxiv:`; else `w1:dblp:<key>`. `doi` and `arxivId`
   *     hold the first valid DOI and arXiv ID. Links that fail core's rule are counted and ignored.
   *   - `venueId` is null: core has no rule that derives a DBLP venue key from a record, and none
   *     is invented here (the `journal`/`booktitle` text is extracted but has no WorkRecord field).
   *   - mentions: position i (1-based, document order) of `author`; `am1:` of (DBLP, key, i);
   *     `rawName` the trimmed text, `normalizedName` by `name-norm-v1`, `orcid` normalized from the
   *     attribute; no `sourceAuthorIds` (the bulk XML supplies no PID, CONTRACTS.md section 3.6).
   *   - provenance: DBLP, the input file's snapshot, `[key]`, the run ID, schema version 1.
   */
  def toWorkRecord(
      p: ParsedDblpRecord,
      snapshot: String,
      runId: String
  ): Either[DblpReject, (WorkRecord, LinkStats)] = {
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
    val built: Either[String, WorkRecord] = for {
      workId <- doi
        .map(StableIds.work(Namespace.Doi, _))
        .orElse(arxiv.map(StableIds.work(Namespace.Arxiv, _)))
        .getOrElse(StableIds.work(Namespace.Dblp, p.key))
      normalizedTitle <- TextNormalization.title(p.titleXml.getOrElse(p.titleText.get))
      mentions <- p.authors.zipWithIndex.foldLeft[Either[String, Vector[AuthorMention]]](
        Right(Vector.empty)
      ) { case (acc, (a, i)) =>
        for {
          ms <- acc
          id <- StableIds.authorMention(SourceType.Dblp, p.key, i + 1)
          nn <- TextNormalization.name(a.name)
          orcid <- a.orcid match {
            case None => Right(None)
            case Some(o) => ExternalIds.normalizeOrcid(o).map(Some(_))
          }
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
    built match {
      case Left(m) if m.startsWith("title") =>
        reject(RejectReasons.UnnormalizableTitle, m, key)
      case Left(m) => reject(RejectReasons.SchemaFailure, m, key)
      case Right(w) =>
        import Validators.given
        Validation.validate(w) match {
          case Left(errs) =>
            reject(RejectReasons.SchemaFailure, errs.take(5).mkString("; "), key)
          case Right(ok) => Right((ok, stats))
        }
    }
  }
}
