package scholarchain.hadoop.orcid

import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.xml.stream.{XMLInputFactory, XMLStreamConstants, XMLStreamException}

import scala.collection.mutable.ArrayBuffer

import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.LongWritable
import org.apache.hadoop.io.compress.CompressionCodecFactory
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.{InputSplit, JobContext, RecordReader, TaskAttemptContext}
import scholarchain.core.ids.{ExternalIds, IdEncoding, Namespace}
import scholarchain.core.layout.RecordKeys
import scholarchain.core.model.*
import scholarchain.core.normalize.TextNormalization
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.{NonCanonicalIds, Occurrences, RejectReasons}
import scholarchain.hadoop.dblp.{DblpRawRecord, DblpRecordReader, RecordStatus}

/**
 * Input format of ORCID record summary XML (`<iD>-summary.xml`, one record per file, or several
 * `record:record` elements in one file such as the repository fixtures). It reuses the DBLP
 * record-synchronizing scanner (`DblpRecordScanner`) with the single record element `record:record`
 * and no root element: a record starts at every `<record:record` followed by whitespace, `>` or
 * `/`, so every split reader sees the same record starts and every record is read exactly once,
 * whatever the split size. Compressed files are not split. The per-record byte limit is
 * `scholarchain.hadoop.dblp.max-record-bytes` (shared with job 1).
 */
class OrcidXmlInputFormat extends FileInputFormat[LongWritable, DblpRawRecord] {
  override protected def isSplitable(context: JobContext, file: Path): Boolean =
    new CompressionCodecFactory(context.getConfiguration).getCodec(file) == null

  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, DblpRawRecord] =
    new DblpRecordReader(OrcidNormalizer.RecordTypes, None)
}

/** Everything one ORCID record summary normalizes to (work order HP1, README job 2 for ORCID). */
final case class NormalizedPerson(
    person: PersonRecord,
    unsupported: Vector[UnsupportedIdentifier],
    occurrences: Vector[ExactIdentifierOccurrence],
    noncanonical: Vector[(String, String)],
    /** Claimed-work identifiers without an `external-id-relationship` (no occurrence; counted). */
    withoutRelationship: Int
)

/** A refused ORCID record: a `reject-v1` reason code, a message, its raw iD when readable. */
final case class OrcidReject(reasonCode: String, reason: String, recordId: Option[String])

/**
 * The ORCID normalizer `orcid-summary-v1` (work order HP1; CONTRACTS.md sections 5.8 and 5.9;
 * `datasets/schemas/orcid.md`). Parses one `record:record` with the JDK StAX parser (DTD and
 * external entities off, not namespace-aware: elements are matched by their qualified names as the
 * ORCID 3.0 dump writes them, for example `common:path`). Checks, in order (the first failure
 * decides the reject code):
 *
 *   1. an unclosed or oversize record: `UNCLOSED_RECORD`, `OVERSIZE_RECORD`;
 *   2. well-formed XML with root `record:record`: else `XML_PARSE_ERROR`;
 *   3. `common:orcid-identifier/common:path` present with text: else `MISSING_KEY`;
 *   4. the iD valid under core section 2 (`orcid`, check character verified): else `MALFORMED_KEY`;
 *   5. `record:record/@path` (without its leading `/`), when present, names the same iD after core
 *      normalization: else `RECORD_PATH_MISMATCH`;
 *   6. every claimed-work identifier of type `doi` is a valid DOI under core section 2 (a leading
 *      `doi:` or DOI URL is stripped): else `MALFORMED_DOI` (the dataset validator's rule; other
 *      invalid values in a core namespace are `INVALID_FOR_NAMESPACE` unsupported identifiers);
 *   7. a public name: else `NAME_NOT_PUBLIC` (`PersonRecord.rawName` is required);
 *   8. core validation of every record: else `SCHEMA_FAILURE`.
 *
 * Mapping (`PersonRecord`, source `ORCID`):
 *   - `sourceRecordId`: the iD in its core normal form; `RECORD_ID` occurrence at
 *     `orcid-identifier.path`.
 *   - `givenNames`, `familyName`: `person:person/person:name/personal-details:given-names` and
 *     `family-name`, stored after surrounding whitespace is stripped (`String.strip`; inner text
 *     unchanged; a stated deviation from "as the source gives it", R15a NIT-4); null when absent or
 *     blank. `rawName` (`orcid-raw-name-v1`): given names + one space + family name when both
 *     exist, otherwise the one that exists.
 *   - `employmentOrganizations`: `common:organization/common:name` of every
 *     `employment:employment-summary` (document order, stripped, blank names left out). An
 *     organization ID (`common:disambiguated-organization-identifier`, label
 *     `common:disambiguation-source`, for example `ROR`, `RINGGOLD`, `GRID`) is an
 *     `UNSUPPORTED_NAMESPACE` unsupported identifier at
 *     `activities-summary.employments.employment-summary[e].organization.disambiguated-organization.disambiguated-organization-identifier`
 *     (`e` 0-based among the record's employment summaries).
 *   - `claimedWorks`: one per `activities:works/activities:group` (document order, index `k`):
 *     `title` and `year` from the group's first `work:work-summary`; `externalIds` and
 *     `relationships` from the group's own `common:external-ids/common:external-id` elements (index
 *     `x`; external IDs at any other depth are not read): a type (stripped, matched
 *     case-insensitively) that is a core namespace key and a value that normalizes is an
 *     `ExternalId` (Hadoop's rule is the reference, human decision HP1-3; see `NonCanonicalIds`);
 *     its relationship is `external-id-relationship` (stripped), or the token [[Unspecified]] when
 *     absent or blank. Other types are `UNSUPPORTED_NAMESPACE` (`rawNamespace` = the type after
 *     surrounding whitespace is stripped, case kept: a stated deviation from "as the source gives
 *     it", R15a NIT-4), invalid values in a core namespace other than `doi` are
 *     `INVALID_FOR_NAMESPACE`, both at
 *     `activities-summary.works.group[k].external-ids.external-id[x].external-id-value` (`rawValue`
 *     verbatim). A blank value is not an identifier and is left out.
 *   - Occurrences: an external ID in a work namespace (`doi`, `arxiv`, `dblp`, `openalex` W) is a
 *     `CLAIMED_WORK_ID` (relationship exactly [[Self]], case-sensitive after stripping) or
 *     `RELATED_WORK_ID` (any other given relationship) at the path above; an absent relationship
 *     gives none (counted). IDs in other namespaces (`orcid`, `dblp-pid`, `openalex` not W) stay on
 *     the person record only (CD2).
 *   - Non-canonical (dataset rule): the iD text or an external-id value that differs from its
 *     normal form as written (including whitespace that `String.strip` removed).
 *   - Personal data: names and employer names only; keywords, biographies, emails, addresses and
 *     other free text are never read. Reject excerpts are masked ([[maskedExcerpt]]).
 */
object OrcidNormalizer {
  val MappingVersion = "orcid-summary-v1"
  val RawNameRule = "orcid-raw-name-v1"

  /** Reject codes added for this source (additive, before Phase 4 acceptance). */
  val RecordPathMismatch: String = RejectReasons.RecordPathMismatch
  val NameNotPublic: String = RejectReasons.NameNotPublic

  /**
   * The relationship token stored in `ClaimedWork.relationships` when `external-id-relationship` is
   * absent or blank (core requires one non-empty token per external ID). Absence is decided on the
   * source element, never on this token (R15a NIT-3): a source that literally gives `unspecified`
   * is a given relationship and yields a `RELATED_WORK_ID`; only in the stored person record are
   * the two indistinguishable (documented collision, tested). ORCID 3.0 enumerates `self`,
   * `part-of`, `version-of` and `funded-by`, so the collision needs out-of-schema data.
   */
  val Unspecified = "unspecified"

  /**
   * The relationship that makes a claimed ID a `CLAIMED_WORK_ID`: matched exactly (case-sensitive)
   * against the relationship text after surrounding whitespace is stripped; `SELF` or `Self` is a
   * different, verbatim relationship and yields a `RELATED_WORK_ID`.
   */
  val Self = "self"

  val RecordElement = "record:record"
  val RecordTypes: Vector[(String, Array[Byte])] =
    Vector(RecordElement -> RecordElement.getBytes(StandardCharsets.US_ASCII))

  private val Year = "^[0-9]{4}$".r

  /**
   * The `path` attribute of the record's own start tag only (review R16 S1-7: anchored at the
   * record start, so a later element's `path`, such as `person:person path="/…/person"`, or an
   * attribute merely ending in `path` is never taken).
   */
  private val PathGuess = "\\A<record:record\\s(?:[^>]*?\\s)?path=\"/?([^\"]*)\"".r

  private final class Node(val name: String, val attrs: Map[String, String]) {
    val children = ArrayBuffer.empty[Node]
    val text = new java.lang.StringBuilder
    def all(n: String): Vector[Node] = children.iterator.filter(_.name == n).toVector
    def first(n: String): Option[Node] = children.find(_.name == n)
    def path(ns: String*): Option[Node] =
      ns.foldLeft(Option(this))((acc, n) => acc.flatMap(_.first(n)))
    def descendants(n: String): Vector[Node] =
      children.toVector.flatMap(c =>
        (if (c.name == n) Vector(c) else Vector.empty) ++ c.descendants(n)
      )
    def string: String = text.toString
  }

  /**
   * One configured StAX factory per thread (review R16 S1-6: not one per record). Configuration is
   * fixed at creation (DTD and external entities off, not namespace-aware, coalescing); a factory
   * is not shared between threads.
   */
  private val factories: ThreadLocal[XMLInputFactory] = ThreadLocal.withInitial { () =>
    val f = XMLInputFactory.newDefaultFactory()
    f.setProperty(XMLInputFactory.SUPPORT_DTD, java.lang.Boolean.FALSE)
    f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, java.lang.Boolean.FALSE)
    f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, java.lang.Boolean.FALSE)
    f.setProperty(XMLInputFactory.IS_COALESCING, java.lang.Boolean.TRUE)
    f
  }

  private def factory: XMLInputFactory = factories.get()

  private def parseXml(text: String): Either[String, Node] =
    try {
      val r = factory.createXMLStreamReader(new StringReader(text))
      try {
        var stack = List.empty[Node]
        var root: Node = null
        while (r.hasNext) {
          r.next() match {
            case XMLStreamConstants.START_ELEMENT =>
              val attrs = (0 until r.getAttributeCount)
                .map(i => r.getAttributeLocalName(i) -> r.getAttributeValue(i))
                .toMap
              val n = new Node(r.getLocalName, attrs)
              stack.headOption.foreach(_.children += n)
              if (root == null) root = n
              stack = n :: stack
            case XMLStreamConstants.END_ELEMENT => stack = stack.tail
            case XMLStreamConstants.CHARACTERS | XMLStreamConstants.CDATA |
                XMLStreamConstants.SPACE =>
              stack.headOption.foreach(_.text.append(r.getText))
            case _ => ()
          }
        }
        Option(root).toRight("no root element")
      } finally r.close()
    } catch {
      // a fixed reason with the parser's location only (review R16 S1-2): a StAX message can
      // quote text of the record, such as a name fragment, and reject reasons are not masked
      case e: XMLStreamException =>
        val at = Option(e.getLocation)
          .map(l => s" at line ${l.getLineNumber}, column ${l.getColumnNumber}")
          .getOrElse("")
        Left(s"XML parse error$at (parser message withheld: it can quote record text)")
    }

  /** The raw iD of a record for a reject (the `path` attribute), when readable. */
  def keyGuess(chunk: String): Option[String] =
    PathGuess.findFirstMatchIn(chunk.take(4096)).map(_.group(1)).filter(_.nonEmpty)

  /** The mask that replaces free text in an ORCID reject excerpt. */
  val Masked = "[masked]"

  /** Elements whose text is an identifier and is kept in a reject excerpt. */
  val ExcerptTextElements: Set[String] = Set(
    "common:path",
    "common:uri",
    "common:host",
    "common:external-id-type",
    "common:external-id-value",
    "common:external-id-normalized",
    "common:external-id-relationship",
    "common:disambiguated-organization-identifier",
    "common:disambiguation-source"
  )

  /**
   * The ORCID 3.0 namespace prefixes whose element names are kept in a reject excerpt (review R16
   * S1-5): a qualified name with any other prefix, such as tag-like text `<x:secret>` inside a
   * malformed record, is masked like an unqualified name.
   */
  val ExcerptPrefixes: Set[String] = Set(
    "record",
    "common",
    "person",
    "personal-details",
    "other-name",
    "researcher-url",
    "email",
    "address",
    "keyword",
    "external-identifier",
    "activities",
    "employment",
    "education",
    "qualification",
    "invited-position",
    "distinction",
    "membership",
    "service",
    "funding",
    "peer-review",
    "research-resource",
    "work",
    "history",
    "preferences",
    "deprecated",
    "bulk",
    "error"
  )

  /** True for `prefix:local` with a prefix of [[ExcerptPrefixes]] and a non-empty local part. */
  private def keptElementName(name: String): Boolean = {
    val c = name.indexOf(':')
    c > 0 && c < name.length - 1 && ExcerptPrefixes.contains(name.substring(0, c))
  }

  /** Attributes whose value is kept in a reject excerpt (identifiers and fixed tokens). */
  private def keptAttribute(name: String): Boolean =
    name == "path" || name == "put-code" || name == "visibility" || name == "display-index" ||
      name == "xmlns" || name.startsWith("xmlns:")

  private val NameStart = (c: Char) => c.isLetter || c == '_'
  private val NameChar = (c: Char) =>
    c.isLetterOrDigit || c == '_' || c == '-' || c == '.' || c == ':'

  /**
   * The reject excerpt of an ORCID record (human decision HP1-2): the record with every piece of
   * free text masked, then cut to [[RejectRecord.ExcerptChars]] characters. Kept: element names
   * that are qualified with an ORCID prefix ([[ExcerptPrefixes]]; other names, such as a fixture
   * wrapper or text that only looks like a tag, with or without a colon, are masked; R16 S1-5), the
   * text of the identifier elements [[ExcerptTextElements]], whitespace, the values of the
   * attributes `path`, `put-code`, `visibility`, `display-index` and namespace declarations, and
   * the XML declaration. Masked with [[Masked]]: all other element text (so every
   * `personal-details` name, credit name, other name, title, organization name, keyword,
   * biography), every other attribute value, comments, CDATA outside an identifier element,
   * processing instructions and DTD declarations. Works on malformed or truncated records too: it
   * never parses the XML, it only scans tags.
   */
  def maskedExcerpt(raw: String): (String, Boolean) = {
    val (masked, all) = mask(raw, 2 * scholarchain.hadoop.common.RejectRecord.ExcerptChars)
    val (ex, cut) = scholarchain.hadoop.common.RejectRecord.excerptOf(masked)
    (ex, cut || !all)
  }

  /**
   * The masked text of `raw` (see [[maskedExcerpt]]), scanning until the output exceeds `limit`
   * characters; returns it and whether all of `raw` was scanned.
   */
  private[hadoop] def mask(raw: String, limit: Int = Int.MaxValue): (String, Boolean) = {
    val out = new java.lang.StringBuilder
    val n = raw.length
    var i = 0
    var keepText = false
    def upTo(end: String, from: Int): Int = {
      val e = raw.indexOf(end, from)
      if (e < 0) n else e + end.length
    }
    def isTagStart(j: Int): Boolean =
      j + 1 < n && (NameStart(raw.charAt(j + 1)) ||
        (raw.charAt(j + 1) == '/' && j + 2 < n && NameStart(raw.charAt(j + 2))))
    while (i < n && out.length <= limit) {
      if (raw.startsWith("<!--", i)) {
        out.append("<!--").append(Masked).append("-->")
        i = upTo("-->", i + 4)
        keepText = false
      } else if (raw.startsWith("<![CDATA[", i)) {
        val e = upTo("]]>", i + 9)
        if (keepText) out.append(raw, i, e)
        else out.append("<![CDATA[").append(Masked).append("]]>")
        i = e
      } else if (raw.startsWith("<?", i)) {
        val e = upTo("?>", i + 2)
        if (raw.startsWith("<?xml ", i)) out.append(raw, i, e)
        else out.append("<?").append(Masked).append("?>")
        i = e
        keepText = false
      } else if (raw.startsWith("<!", i)) {
        out.append("<!").append(Masked).append('>')
        i = upTo(">", i + 2)
        keepText = false
      } else if (raw.charAt(i) == '<' && isTagStart(i)) {
        i = maskTag(raw, i, out) match {
          case (next, name, start) =>
            keepText = start && ExcerptTextElements.contains(name)
            next
        }
      } else {
        // a text run: up to the next tag-like `<` (a stray `<` is part of the text)
        var j = i + 1
        while (
          j < n && !(raw.charAt(j) == '<' && (isTagStart(j) || raw.startsWith("<!", j) ||
            raw.startsWith("<?", j)))
        ) j += 1
        val text = raw.substring(i, j)
        if (keepText || text.isBlank) out.append(text) else out.append(Masked)
        i = j
      }
    }
    (out.toString, i >= n)
  }

  /**
   * Appends the masked form of the tag at `from` (a `<` followed by a name start or `/`) and
   * returns (the index after it, its element name, whether it is a start tag that is not
   * self-closing).
   */
  private def maskTag(
      raw: String,
      from: Int,
      out: java.lang.StringBuilder
  ): (Int, String, Boolean) = {
    val n = raw.length
    var i = from + 1
    val end = raw.charAt(i) == '/'
    if (end) i += 1
    val nameFrom = i
    while (i < n && NameChar(raw.charAt(i))) i += 1
    val name = raw.substring(nameFrom, i)
    out.append('<')
    if (end) out.append('/')
    out.append(if (keptElementName(name)) name else Masked)
    var selfClosing = false
    var done = false
    while (!done && i < n) {
      val c = raw.charAt(i)
      if (c == '>') { out.append('>'); i += 1; done = true }
      else if (c == '/' && i + 1 < n && raw.charAt(i + 1) == '>') {
        out.append("/>"); i += 2; selfClosing = true; done = true
      } else if (c.isWhitespace) { out.append(c); i += 1 }
      else if (NameStart(c)) {
        val a = i
        while (i < n && NameChar(raw.charAt(i))) i += 1
        val attr = raw.substring(a, i)
        while (i < n && raw.charAt(i).isWhitespace) i += 1
        if (i < n && raw.charAt(i) == '=') {
          i += 1
          while (i < n && raw.charAt(i).isWhitespace) i += 1
          if (i < n && (raw.charAt(i) == '"' || raw.charAt(i) == '\'')) {
            val q = raw.charAt(i)
            val close = raw.indexOf(q, i + 1)
            val stop = if (close < 0) n else close + 1
            out.append(attr).append('=')
            if (keptAttribute(attr)) out.append(raw, i, stop)
            else out.append(q).append(Masked).append(q)
            i = stop
          } else { out.append(attr).append('=').append(Masked); i = skipToTagEnd(raw, i) }
        } else out.append(if (keptAttribute(attr)) attr else Masked)
      } else { out.append(Masked); i = skipToTagEnd(raw, i) }
    }
    (i, name, !end && !selfClosing && done)
  }

  /** The index of the next `>` or `/>` from `i` (where the tag loop resumes), or the end. */
  private def skipToTagEnd(raw: String, i: Int): Int = {
    var j = i
    while (j < raw.length && raw.charAt(j) != '>' && !raw.startsWith("/>", j)) j += 1
    j
  }

  private def reject(code: String, msg: String, key: Option[String]) =
    Left(OrcidReject(code, msg, key))

  private def nonBlank(s: String): Option[String] = Some(s.strip()).filter(_.nonEmpty)

  /** Normalizes one scanned record. */
  def normalize(
      text: String,
      status: RecordStatus,
      snapshot: String,
      runId: String
  ): Either[OrcidReject, NormalizedPerson] = status match {
    case RecordStatus.Unclosed =>
      reject(RejectReasons.UnclosedRecord, "record:record has no end tag", keyGuess(text))
    case RecordStatus.Oversize =>
      reject(RejectReasons.OversizeRecord, "record:record exceeds the byte limit", keyGuess(text))
    case RecordStatus.Complete =>
      parseXml(text) match {
        case Left(m) => reject(RejectReasons.XmlParseError, m, keyGuess(text))
        case Right(root) if root.name != RecordElement =>
          reject(
            RejectReasons.XmlParseError,
            s"root element '${root.name}' is not <$RecordElement>",
            None
          )
        case Right(root) => fromTree(root, snapshot, runId)
      }
  }

  private def fromTree(
      root: Node,
      snapshot: String,
      runId: String
  ): Either[OrcidReject, NormalizedPerson] = {
    val rootPath = root.attrs.get("path").map(_.stripPrefix("/")).filter(_.nonEmpty)
    root.path("common:orcid-identifier", "common:path").map(_.string) match {
      case None =>
        reject(RejectReasons.MissingKey, "missing common:orcid-identifier/common:path", rootPath)
      case Some(raw) if raw.strip().isEmpty =>
        reject(RejectReasons.MissingKey, "empty common:orcid-identifier/common:path", rootPath)
      case Some(raw) =>
        ExternalIds.normalizeOrcid(raw) match {
          case Left(m) =>
            reject(RejectReasons.MalformedKey, s"invalid ORCID iD: $m", Some(raw.strip()))
          case Right(id) =>
            rootPath match {
              case Some(p) if ExternalIds.normalizeOrcid(p).getOrElse(p) != id =>
                reject(
                  RecordPathMismatch,
                  s"record path '/$p' disagrees with common:path '${raw.strip()}'",
                  Some(id)
                )
              case _ => keyed(root, raw, id, snapshot, runId)
            }
        }
    }
  }

  private def keyed(
      root: Node,
      rawId: String,
      id: String,
      snapshot: String,
      runId: String
  ): Either[OrcidReject, NormalizedPerson] = {
    import Validators.given
    val key = Some(id)
    val source = SourceType.Orcid
    val prov = Provenance(
      sourceType = source,
      snapshot = snapshot,
      sourceRecordIds = Vector(id),
      runId = runId,
      schemaVersion = SchemaVersions.Current,
      upstreamSnapshots = Vector.empty,
      policyVersion = None
    )
    val nc = Vector.newBuilder[(String, String)]
    if (NonCanonicalIds.notAsWritten(rawId, id))
      nc += Namespace.Orcid.key -> "orcid-identifier.path"
    val unsupported = Vector.newBuilder[UnsupportedIdentifier]
    def unsupportedId(f: String, label: String, value: String, ns: Option[Namespace]): Unit =
      unsupported += UnsupportedIdentifier(
        schemaVersion = SchemaVersions.Current,
        source = source,
        sourceRecordId = id,
        fieldPath = f,
        rawNamespace = label,
        rawValue = value,
        reason =
          if (ns.isDefined) UnsupportedIdentifierReason.InvalidForNamespace
          else UnsupportedIdentifierReason.UnsupportedNamespace,
        coreNamespace = ns.map(_.key),
        provenance = prov
      )
    val activities = root.first("activities:activities-summary")
    // employers (names) and their organization IDs (unsupported identifiers)
    val employments = activities.toVector
      .flatMap(_.first("activities:employments").toVector)
      .flatMap(_.descendants("employment:employment-summary"))
    val organizations = employments.zipWithIndex.flatMap { (e, i) =>
      val org = e.first("common:organization")
      org.flatMap(_.first("common:disambiguated-organization")).foreach { d =>
        val v = d.first("common:disambiguated-organization-identifier").map(_.string.strip())
        val label = d
          .first("common:disambiguation-source")
          .flatMap(s => nonBlank(s.string))
          .getOrElse("disambiguated-organization-identifier")
        v.filter(_.nonEmpty).foreach { value =>
          unsupportedId(
            s"activities-summary.employments.employment-summary[$i].organization." +
              "disambiguated-organization.disambiguated-organization-identifier",
            label,
            value,
            None
          )
        }
      }
      org.flatMap(_.first("common:name")).flatMap(n => nonBlank(n.string)).toVector
    }
    // claimed works, one per group
    val groups = activities.toVector
      .flatMap(_.first("activities:works").toVector)
      .flatMap(_.all("activities:group"))
    var withoutRelationship = 0
    val occurrences = Vector.newBuilder[Either[String, ExactIdentifierOccurrence]]
    occurrences += Occurrences.of(
      Namespace.Orcid,
      id,
      IdentifierRelation.RecordId,
      source,
      id,
      None,
      "orcid-identifier.path",
      prov
    )
    val works: Either[OrcidReject, Vector[ClaimedWork]] =
      groups.zipWithIndex.foldLeft[Either[OrcidReject, Vector[ClaimedWork]]](Right(Vector.empty)) {
        case (acc, (g, k)) =>
          acc.flatMap { ws =>
            val summary = g.first("work:work-summary")
            val title =
              summary.flatMap(_.path("work:title", "common:title")).flatMap(t => nonBlank(t.string))
            val year = summary
              .flatMap(_.path("common:publication-date", "common:year"))
              .map(_.string.strip())
              .filter(y => Year.matches(y) && y.toInt >= 1000)
              .map(_.toInt)
            val exts = g.path("common:external-ids").toVector.flatMap(_.all("common:external-id"))
            exts.zipWithIndex
              .foldLeft[Either[OrcidReject, Vector[(ExternalId, String)]]](Right(Vector.empty)) {
                case (acc2, (x, i)) =>
                  acc2.flatMap { ids =>
                    val f = s"activities-summary.works.group[$k].external-ids.external-id[$i]" +
                      ".external-id-value"
                    val typeText =
                      x.first("common:external-id-type").map(_.string.strip()).getOrElse("")
                    val raw = x.first("common:external-id-value").map(_.string).getOrElse("")
                    // absent is None, kept apart from every given value (R15a NIT-3): only the
                    // stored token falls back to `unspecified`
                    val givenRel = x
                      .first("common:external-id-relationship")
                      .flatMap(r => nonBlank(r.string))
                    val rel = givenRel.getOrElse(Unspecified)
                    if (raw.strip().isEmpty) Right(ids)
                    else
                      Namespace.fromKey(typeText.toLowerCase(Locale.ROOT)) match {
                        case None =>
                          unsupportedId(
                            f,
                            if (typeText.isEmpty) "external-id-value" else typeText,
                            raw,
                            None
                          )
                          Right(ids)
                        case Some(ns) =>
                          ExternalIds.normalize(ns, raw) match {
                            case Left(m) if ns == Namespace.Doi =>
                              reject(RejectReasons.MalformedDoi, s"$f: $m", key)
                            case Left(_) =>
                              unsupportedId(f, typeText, raw, Some(ns))
                              Right(ids)
                            case Right(v) =>
                              if (NonCanonicalIds.notAsWritten(raw, v)) nc += ns.key -> f
                              if (Occurrences.isWorkId(ns, v)) {
                                if (givenRel.isEmpty) withoutRelationship += 1
                                else
                                  occurrences += Occurrences.of(
                                    ns,
                                    v,
                                    if (givenRel.contains(Self)) IdentifierRelation.ClaimedWorkId
                                    else IdentifierRelation.RelatedWorkId,
                                    source,
                                    id,
                                    None,
                                    f,
                                    prov
                                  )
                              }
                              Right(ids :+ (ExternalId(ns.key, v) -> rel))
                          }
                      }
                  }
              }
              .map(ids => ws :+ ClaimedWork(title, year, ids.map(_._1), ids.map(_._2)))
          }
      }
    val person = root.path("person:person", "person:name")
    val givenNames =
      person.flatMap(_.first("personal-details:given-names")).flatMap(n => nonBlank(n.string))
    val familyName =
      person.flatMap(_.first("personal-details:family-name")).flatMap(n => nonBlank(n.string))
    val rawName = (givenNames, familyName) match {
      case (Some(g), Some(f)) => Some(s"$g $f")
      case (g, f) => g.orElse(f)
    }
    for {
      claimed <- works
      name <- rawName.toRight(
        OrcidReject(NameNotPublic, "the record has no public given or family name", key)
      )
      // a fixed reason (review R16 S1-2): core's message quotes the raw name
      normalizedName <- TextNormalization
        .name(name)
        .left
        .map(_ =>
          OrcidReject(
            RejectReasons.SchemaFailure,
            "name: the public name does not normalize under name-norm (name withheld)",
            key
          )
        )
      p = PersonRecord(
        schemaVersion = SchemaVersions.Current,
        source = source,
        sourceRecordId = id,
        givenNames = givenNames,
        familyName = familyName,
        rawName = name,
        normalizedName = normalizedName,
        employmentOrganizations = organizations,
        claimedWorks = claimed,
        provenance = prov
      )
      // fail closed (review R17 T2-NIT-1): the three core-validation steps below (person record,
      // unsupported identifiers, occurrences) reject the whole record with SCHEMA_FAILURE. With the
      // normalizer's own output they are unreachable (every value was normalized or checked on the
      // way in), so no fixture reaches them; the name branch above is the reachable SCHEMA_FAILURE
      // (tested in OrcidJobSuite). They guard against a future mapping change writing a record core
      // refuses: such a record is rejected and counted, never written.
      person <- Validation
        .validate(p)
        .left
        .map(es => OrcidReject(RejectReasons.SchemaFailure, es.take(5).mkString("; "), key))
      us = unsupported
        .result()
        .sortWith((a, b) =>
          IdEncoding.compareUtf8(
            RecordKeys.unsupportedIdentifier(a),
            RecordKeys.unsupportedIdentifier(b)
          ) < 0
        )
      _ <- us.flatMap(Validation.errors(_)) match {
        case Vector() => Right(())
        case es => Left(OrcidReject(RejectReasons.SchemaFailure, es.take(5).mkString("; "), key))
      }
      occ <- Occurrences
        .all(occurrences.result())
        .left
        .map(m => OrcidReject(RejectReasons.SchemaFailure, s"identifier occurrence: $m", key))
    } yield NormalizedPerson(person, us, Occurrences.sorted(occ), nc.result(), withoutRelationship)
  }
}
