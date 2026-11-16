package scholarchain.hadoop.source

import java.util.Locale

import scholarchain.core.ids.{ExternalIds, IdEncoding, Namespace, StableIds}
import scholarchain.core.layout.RecordKeys
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.{DiagnosticCodes, RejectReasons}

/** A value of a kept record that was left out of the curated records (`field-diagnostic-v1`). */
final case class SourceIssue(code: String, field: String, rawValue: String, message: String)

/** A refused input record: a `reject-v1` reason code, a message, and its raw key when readable. */
final case class SourceReject(reasonCode: String, reason: String, recordId: Option[String])

/**
 * Everything one external work record normalizes to (README Phase 4 job 2): its `WorkRecord` (with
 * its ordered `AuthorMention`s), its `SourceWorkAttributes`, its `UnsupportedIdentifier`s (sorted
 * by their file key), the `Venue`, `Institution` and `Topic` records it embeds (each distinct,
 * sorted by ID), its field diagnostics, and the number of valid identifiers left out per counted
 * field pattern (`notPreserved`, counter group `ScholarChain.IdNotPreserved`). Every record carries
 * the source's own provenance.
 */
final case class NormalizedWork(
    work: WorkRecord,
    attributes: SourceWorkAttributes,
    unsupported: Vector[UnsupportedIdentifier],
    venues: Vector[Venue],
    institutions: Vector[Institution],
    topics: Vector[Topic],
    issues: Vector[SourceIssue],
    notPreserved: Vector[(String, Long)],
    /** Backstop hits per counter kind (`UnroutedIdentifiers`, group `UnroutedIdentifier`). */
    unrouted: Vector[(String, Long)] = Vector.empty,
    /** Distinct field patterns of backstop hits under a documented exclusion, in walk order. */
    unroutedExcluded: Vector[String] = Vector.empty,
    /** README job 3 (work order HP1): the record's identifier occurrences, sorted by file key. */
    occurrences: Vector[ExactIdentifierOccurrence] = Vector.empty,
    /** (namespace, field path) of every non-canonical value (`NonCanonicalIds`, HP1). */
    noncanonical: Vector[(String, String)] = Vector.empty,
    /** Work order HP2 (D1 (c)): the record's work-topic links, in field order (`SourceLinks`). */
    workTopics: Vector[SourceWorkTopic] = Vector.empty,
    /** Work order HP2 (D1 (g)): one record per author mention, in position order. */
    mentionAttributes: Vector[SourceMentionAttributes] = Vector.empty
)

/** Field diagnostic codes of job 2 (`source-normalize`), format `field-diagnostic-v1`. */
object SourceDiagnosticCodes {

  /** An identifier field holds an empty or whitespace-only string (not an identifier). */
  val BlankIdentifier = "BLANK_IDENTIFIER"

  /** An OpenAlex ID that is valid but names another entity type than its field implies. */
  val WrongEntityLetter = "WRONG_ENTITY_LETTER"

  /**
   * A second copy of an identifier (`ids.openalex`, `ids.doi`, `raw_orcid`) differs from the one
   * used.
   */
  val IdentifierDiffers = "IDENTIFIER_DIFFERS"

  /**
   * Valid identifiers in a core namespace that no approved record field can hold (for example
   * institution `lineage`, `affiliations[].institution_ids`, `observed_orcids`, Crossref
   * `funder[].DOI`). One diagnostic per record and field pattern (see [[Collector.pattern]]).
   */
  val SupportedIdNotPreserved = "SUPPORTED_ID_NOT_PRESERVED"

  /**
   * Valid DOIs, arXiv IDs or OpenAlex `W` IDs of **other** works (OpenAlex `referenced_works`,
   * `related_works`; Crossref `relation`, `reference[].DOI`, `update-to[].DOI`): they name another
   * work, so they are never the record's own ID, and `UnsupportedIdentifier` cannot hold a valid
   * value (CONTRACTS.md section 5.6). One diagnostic per record and field pattern; kept in this
   * report until contract gap (a)/(h) is decided.
   */
  val RelatedWorkIdNotPreserved = "RELATED_WORK_ID_NOT_PRESERVED"

  /**
   * A field that holds identifiers has an unexpected JSON shape (for example a non-list
   * `relation.<type>`, a `relation` entry without `id-type` or `id`, a non-object `institutions`
   * entry); its contents are not read (review R4-NIT-2).
   */
  val UnexpectedShape = "UNEXPECTED_SHAPE"

  /**
   * A venue or institution with a valid ID but no name: the ID is kept, no entity record is
   * written.
   */
  val EntityWithoutName = "ENTITY_WITHOUT_NAME"

  /** An institution country code that is not ISO 3166-1 alpha-2 upper case; left out. */
  val InvalidCountryCode = "INVALID_COUNTRY_CODE"

  /**
   * A record date that is not a valid `YYYY-MM-DD` calendar date prefix; `sourceModified` unset.
   */
  val MalformedSourceDate = "MALFORMED_SOURCE_DATE"

  /** A source-work-attribute value refused by core's validator (as in job 1). */
  val InvalidAttribute: String = DiagnosticCodes.InvalidAttribute

  /**
   * An input member that no rule of the mapping read holds identifier-shaped values or has an
   * identifier-like key (the generic backstop, [[UnroutedIdentifiers]]; work order C5).
   */
  val UnroutedIdentifierField: String = UnroutedIdentifiers.Code

  val All: Vector[String] = Vector(
    BlankIdentifier,
    WrongEntityLetter,
    IdentifierDiffers,
    SupportedIdNotPreserved,
    RelatedWorkIdNotPreserved,
    UnexpectedShape,
    EntityWithoutName,
    InvalidCountryCode,
    MalformedSourceDate,
    InvalidAttribute,
    UnroutedIdentifierField
  )
}

/**
 * Counter names of group `ScholarChain.IdNotPreserved` (review R4-MAJOR-1): `<SOURCE>:<field
 * pattern>` for the field patterns listed here, `<SOURCE>:OTHER` for any other pattern (for example
 * an `ids` key that is a case variant of a namespace key). The list is fixed, so a job writes at
 * most `Known.size + 2` counters in this group whatever the input holds, and every name is at most
 * [[MaxNameChars]] characters (Hadoop's default `mapreduce.job.counters.counter.name.max`).
 */
object NotPreservedCounters {
  val MaxNameChars = 64
  val Other = "OTHER"

  /** `ids.<key>` of every core namespace except the record's own `openalex` and `doi`. */
  private val openAlexIds: Vector[String] =
    Namespace.values.toVector
      .map(_.key)
      .filterNot(Set(Namespace.OpenAlex.key, Namespace.Doi.key))
      .map(k => s"ids.$k")

  /**
   * One counter for valid core OpenAlex IDs in `host_organization` and `host_organization_lineage`
   * of `primary_location.source` and `locations[].source` (review R5-MAJOR-1).
   */
  val HostOrganization = "*.source.host_organization*"

  /** One counter for valid identifiers in any ID member of an OpenAlex `funders[]` entry. */
  val Funders = "funders[].*"

  /** One counter for valid identifiers in any ID member of an OpenAlex `awards[]` entry. */
  val Awards = "awards[].*"

  /**
   * One counter for valid identifiers in Crossref `author|editor|chair|translator[].affiliation[]
   * .id` (labelled by `id-type`).
   */
  val Affiliations = "*[].affiliation[].id*"

  /**
   * One counter for valid core OpenAlex IDs in the work-level OpenAlex `institutions[]` (`id`,
   * `lineage[]`) that no mention holds (work order C5, R6-MAJOR-1).
   */
  val Institutions = "institutions[].*"

  /** One counter for identifier values in Crossref `assertion[]` (C5, R6-MAJOR-1). */
  val Assertions = "assertion[].*"

  /** One counter for valid registry DOIs in Crossref `clinical-trial-number[]` (C5). */
  val ClinicalTrials = "clinical-trial-number[].*"

  /** The counted field patterns of each source. */
  val Known: Map[SourceType, Vector[String]] = Map(
    SourceType.OpenAlex -> (Vector(
      "referenced_works[]",
      "related_works[]",
      "locations[].source.id",
      "authorships[].institutions[].lineage[]",
      "authorships[].affiliations[].institution_ids[]",
      "authorships[].author.observed_orcids[]",
      "corresponding_author_ids[]",
      "corresponding_institution_ids[]",
      "primary_location.doi",
      "primary_location.id",
      "locations[].doi",
      "locations[].id",
      HostOrganization,
      Funders,
      Awards,
      "volume.id",
      Institutions
    ) ++ openAlexIds),
    SourceType.Crossref -> Vector(
      "relation.*[].id",
      "reference[].DOI",
      "update-to[].DOI",
      "funder[].DOI",
      "editor[].ORCID",
      "chair[].ORCID",
      "translator[].ORCID",
      Affiliations,
      "update-policy",
      Assertions,
      ClinicalTrials
    )
  )

  /** The counter name of `pattern` read from `source`. */
  def name(source: SourceType, pattern: String): String =
    if (Known.getOrElse(source, Vector.empty).contains(pattern)) s"${source.wire}:$pattern"
    else s"${source.wire}:$Other"

  /** Every name this group can hold. */
  def all: Vector[String] =
    Known.toVector.flatMap((s, ps) => (ps :+ Other).map(p => s"${s.wire}:$p")).sorted
}

/** JSON helpers of the source normalizers (ujson trees; no reflection, no default values). */
private[source] object J {

  /** A field that is present and not JSON null. */
  def get(o: ujson.Obj, k: String): Option[ujson.Value] =
    o.value.get(k).filter(_ != ujson.Null)

  def obj(v: ujson.Value): Option[ujson.Obj] = v match {
    case o: ujson.Obj => Some(o)
    case _ => None
  }

  /** A string field's value when it is a string with non-whitespace text. */
  def text(o: ujson.Obj, k: String): Option[String] =
    get(o, k).collect { case ujson.Str(s) if s.strip().nonEmpty => s }

  /**
   * The raw value of a JSON value as text: a string as itself, anything else as its JSON text with
   * every abstract member removed at any depth ([[JsonExcerpt.strip]], review R5-MINOR-1), so no
   * diagnostic `rawValue` or reject reason renders abstract text.
   */
  def raw(v: ujson.Value): String = v match {
    case ujson.Str(s) => s
    case other => json(other)
  }

  /** The JSON text of `v` without any abstract member (for reject reasons and diagnostics). */
  def json(v: ujson.Value): String = ujson.write(JsonExcerpt.strip(v))

  /**
   * The fixed `MALFORMED_JSON` reason (review R5-MINOR-1): the parser's position only, never its
   * message, which can quote input. `ujson.read` wraps its `ParseException` in a trace exception
   * (whose JSON path can name input keys), so the cause chain is searched for the position.
   */
  def malformedJson(e: Throwable): String =
    Iterator
      .iterate(e)(_.getCause)
      .takeWhile(_ != null)
      .take(8)
      .collectFirst { case p: ujson.ParseException => p.index } match {
      case Some(i) => s"not valid JSON (parse error at character $i)"
      case None => "not valid JSON (incomplete or unreadable input)"
    }

  /** An integer year in 1000..9999, `Right(None)` when absent, `Left` when malformed. */
  def year(v: Option[ujson.Value]): Either[String, Option[Int]] = v match {
    case None => Right(None)
    case Some(ujson.Num(d)) if d.isWhole && d >= 1000 && d <= 9999 => Right(Some(d.toInt))
    // stripped of abstract members and bounded (review R6-MINOR-1)
    case Some(other) => Left(s"year ${json(other).take(80)} is not an integer in 1000..9999")
  }

  private val DatePrefix = "^([0-9]{4}-[0-9]{2}-[0-9]{2})(T.*)?$".r

  /** The calendar date `YYYY-MM-DD` that starts an ISO-8601 date or date-time, if valid. */
  def isoDate(s: String): Option[String] = s match {
    case DatePrefix(d, _) if scala.util.Try(java.time.LocalDate.parse(d)).isSuccess => Some(d)
    case _ => None
  }
}

/**
 * Collects the unsupported identifiers and field diagnostics of one record while it is normalized,
 * applying CONTRACTS.md section 5.6: an identifier whose label maps to no core namespace is
 * `UNSUPPORTED_NAMESPACE`; one whose label maps to a namespace but whose value fails that rule is
 * `INVALID_FOR_NAMESPACE`; a valid value in a core namespace is never an unsupported identifier (it
 * is used, or reported as a diagnostic when no approved field holds it). Blank values are not
 * identifiers (`BLANK_IDENTIFIER`).
 */
private[source] final class Collector(
    source: SourceType,
    recordId: String,
    provenance: Provenance
) {
  private val unsupported = Vector.newBuilder[UnsupportedIdentifier]
  private val issues = Vector.newBuilder[SourceIssue]

  // field paths this collector was handed (consumed, with their subtrees; work order C5 backstop)
  private val used = scala.collection.mutable.HashSet.empty[String]

  /** Marks `field` (and its subtree) as read by a rule of the mapping. */
  def use(field: String): Unit = used += field

  /** Whether `field` was handed to this collector ([[UnroutedIdentifiers.scan]]). */
  def consumed(field: String): Boolean = used.contains(field)

  def issue(code: String, field: String, value: String, message: String): Unit = {
    use(field)
    issues += SourceIssue(code, field, value, message)
  }

  private def add(
      field: String,
      label: String,
      value: String,
      reason: UnsupportedIdentifierReason,
      core: Option[String]
  ): Unit = {
    use(field)
    unsupported += UnsupportedIdentifier(
      schemaVersion = SchemaVersions.Current,
      source = source,
      sourceRecordId = recordId,
      fieldPath = field,
      // a blank source label (for example an empty `ids` key) falls back to the field name (C5)
      rawNamespace = if (label.strip().nonEmpty) label else Collector.label(field),
      rawValue = value,
      reason = reason,
      coreNamespace = core,
      provenance = provenance
    )
  }

  // every identifier check starts here, so it also marks the field as consumed (C5)
  private def blank(field: String, value: String): Boolean = {
    use(field)
    value.strip().isEmpty && {
      issue(SourceDiagnosticCodes.BlankIdentifier, field, value, "blank identifier left out")
      true
    }
  }

  // valid identifiers that no record holds, per (diagnostic code, field pattern), in first-seen
  // order: (counted field, raw values)
  private val notPreservedValues =
    scala.collection.mutable.LinkedHashMap.empty[(String, String), (String, Vector[String])]

  /**
   * Records a **valid** identifier at `field` that no approved record field holds (review
   * R4-MAJOR-1). It is reported once per record and field pattern ([[Collector.pattern]]) with
   * diagnostic `code`, all values of that pattern in one `rawValue` (bounded by the field
   * diagnostic's 1000-character limit), and counted per value under `countAs` (default: the
   * pattern).
   */
  def notPreserved(code: String, field: String, value: String, countAs: Option[String]): Unit = {
    use(field)
    val p = Collector.pattern(field)
    val (c, vs) = notPreservedValues.getOrElse((code, p), (countAs.getOrElse(p), Vector.empty))
    notPreservedValues((code, p)) = (c, vs :+ value)
  }

  /**
   * Calls `each(path, value)` for every non-null element of a list field that holds identifiers; an
   * absent field is optional; any other shape is an `UNEXPECTED_SHAPE` diagnostic (not read).
   */
  def list(field: String, v: Option[ujson.Value])(each: (String, ujson.Value) => Unit): Unit =
    v match {
      case None => ()
      case Some(ujson.Arr(xs)) =>
        xs.zipWithIndex.foreach((x, i) => if (x != ujson.Null) each(s"$field[$i]", x))
      case Some(other) =>
        issue(
          SourceDiagnosticCodes.UnexpectedShape,
          field,
          J.raw(other),
          "expected a list; not read"
        )
    }

  /** The objects of a list field; other elements and shapes are `UNEXPECTED_SHAPE`. */
  def objects(field: String, v: Option[ujson.Value]): Vector[(String, ujson.Obj)] = {
    val b = Vector.newBuilder[(String, ujson.Obj)]
    list(field, v) { (p, x) =>
      J.obj(x) match {
        case Some(o) => b += p -> o
        case None =>
          issue(SourceDiagnosticCodes.UnexpectedShape, p, J.raw(x), "expected an object; not read")
      }
    }
    b.result()
  }

  /**
   * An identifier whose label is given by the source. A label that is a core namespace key
   * (stripped, lower-cased) is checked under that namespace: a valid value is reported with
   * `whenValid` through [[notPreserved]] (it is not an unsupported identifier), an invalid one is
   * `INVALID_FOR_NAMESPACE`. Any other label is `UNSUPPORTED_NAMESPACE`.
   */
  def labelled(
      field: String,
      label: String,
      value: String,
      whenValid: String,
      countAs: Option[String] = None,
      held: String => Boolean = _ => false
  ): Unit = {
    use(field)
    if (!blank(field, value))
      Namespace.fromKey(label.strip().toLowerCase(Locale.ROOT)) match {
        case Some(ns) => inNamespace(field, label, value, ns, whenValid, countAs, held)
        case None =>
          add(field, label, value, UnsupportedIdentifierReason.UnsupportedNamespace, None)
      }
  }

  /**
   * A value that may or may not be an identifier (Crossref `assertion[]`; work order C5): one that
   * normalizes under a core namespace by shape ([[UnroutedIdentifiers.namespaceOf]]) is checked
   * there (valid: reported with `whenValid`); another identifier-shaped value
   * ([[UnroutedIdentifiers.valueKind]], for example a ROR URL) is `UNSUPPORTED_NAMESPACE` labelled
   * with the field name; anything else (a date, a label, a policy page URL) is read and is not an
   * identifier.
   */
  def shaped(field: String, value: String, whenValid: String, countAs: Option[String]): Unit = {
    use(field)
    UnroutedIdentifiers.namespaceOf(value) match {
      case Some(ns) =>
        inNamespace(field, Collector.label(field), value, ns, whenValid, countAs)
      case None =>
        if (UnroutedIdentifiers.valueKind(value).isDefined)
          unlabelled(field, value, whenValid, countAs)
    }
  }

  /**
   * A field whose values are usually not in a core namespace (award numbers, ISSNs, ISBNs, trial
   * numbers) but may be (review R7-NIT-3): a value that normalizes under a core namespace by shape
   * ([[UnroutedIdentifiers.namespaceOf]], for example a DOI) is checked there like [[shaped]]
   * (valid: reported with `whenValid` and counted under `countAs`), so it never becomes an
   * `UNSUPPORTED_NAMESPACE` record; any other value is [[unlabelled]] (kept as
   * `UNSUPPORTED_NAMESPACE`, label = the field name), unlike [[shaped]], which drops values that
   * are not identifier-shaped.
   */
  def shapedOrUnlabelled(
      field: String,
      value: String,
      whenValid: String,
      countAs: Option[String]
  ): Unit = {
    use(field)
    UnroutedIdentifiers.namespaceOf(value) match {
      case Some(ns) => inNamespace(field, Collector.label(field), value, ns, whenValid, countAs)
      case None => unlabelled(field, value, whenValid, countAs)
    }
  }

  /**
   * An identifier for which the source gives no label (review R5-MINOR-3, CONTRACTS.md section
   * 5.6): the label is the name of the field that holds the value ([[Collector.fieldName]]), then
   * as [[labelled]].
   */
  def unlabelled(
      field: String,
      value: String,
      whenValid: String,
      countAs: Option[String] = None,
      held: String => Boolean = _ => false
  ): Unit = labelled(field, Collector.fieldName(field), value, whenValid, countAs, held)

  /**
   * An identifier in a known namespace that no approved field holds (see [[labelled]]); a valid
   * value whose normal form is `held` by a record of this work is not reported.
   */
  def inNamespace(
      field: String,
      label: String,
      value: String,
      ns: Namespace,
      whenValid: String,
      countAs: Option[String] = None,
      held: String => Boolean = _ => false
  ): Unit =
    if (!blank(field, value))
      ExternalIds.normalize(ns, value) match {
        case Left(_) =>
          add(field, label, value, UnsupportedIdentifierReason.InvalidForNamespace, Some(ns.key))
        case Right(n) => if (!held(n)) notPreserved(whenValid, field, value, countAs)
      }

  /**
   * A label-less value in a field that holds OpenAlex IDs of entity types core has no namespace
   * letter for (publisher `P`, concept `C`, funder `F` IDs) as well as core ones (for example a
   * repository's `host_organization` is an institution `I` ID): a value that normalizes under
   * core's `openalex` rule is valid (reported with `whenValid` unless `held`); any other value is
   * `UNSUPPORTED_NAMESPACE` with the field name as its label (section 5.6).
   */
  def openAlexOrOther(
      field: String,
      value: String,
      whenValid: String,
      countAs: Option[String] = None,
      held: String => Boolean = _ => false
  ): Unit =
    if (!blank(field, value))
      ExternalIds.normalizeOpenAlex(value) match {
        case Right(n) => if (!held(n)) notPreserved(whenValid, field, value, countAs)
        case Left(_) =>
          add(
            field,
            Collector.fieldName(field),
            value,
            UnsupportedIdentifierReason.UnsupportedNamespace,
            None
          )
      }

  /**
   * A value that must be a valid identifier of `ns` to be used: `Some(normal form)`, or `None`
   * after preserving it (`INVALID_FOR_NAMESPACE`, label = the field name, section 5.6) or reporting
   * it (blank).
   */
  def required(field: String, value: String, ns: Namespace): Option[String] =
    if (blank(field, value)) None
    else
      ExternalIds.normalize(ns, value) match {
        case Right(n) => Some(n)
        case Left(_) =>
          add(
            field,
            Collector.fieldName(field),
            value,
            UnsupportedIdentifierReason.InvalidForNamespace,
            Some(ns.key)
          )
          None
      }

  /**
   * An OpenAlex ID of entity `letter` (A, I, S, T, W): its normal form, or `None` after preserving
   * a malformed value (`INVALID_FOR_NAMESPACE`, label = the field name, section 5.6) or reporting a
   * valid ID of another entity type (`WRONG_ENTITY_LETTER`; section 5.6 forbids preserving a value
   * that normalizes).
   */
  def openAlex(field: String, value: String, letter: Char): Option[String] =
    if (blank(field, value)) None
    else
      ExternalIds.normalizeOpenAlex(value, Some(letter)) match {
        case Right(n) => Some(n)
        case Left(m) =>
          ExternalIds.normalizeOpenAlex(value) match {
            case Right(_) =>
              issue(SourceDiagnosticCodes.WrongEntityLetter, field, value, m)
            case Left(_) =>
              add(
                field,
                Collector.fieldName(field),
                value,
                UnsupportedIdentifierReason.InvalidForNamespace,
                Some(Namespace.OpenAlex.key)
              )
          }
          None
      }

  /**
   * Calls `each(path, value)` for a field that holds one identifier or a list of them: a scalar is
   * read at `field`, a list element at `field[i]` (null elements skipped); an object or a nested
   * list is `UNEXPECTED_SHAPE` (not read).
   */
  def scalars(field: String, v: Option[ujson.Value])(each: (String, String) => Unit): Unit = {
    def one(p: String, x: ujson.Value): Unit = x match {
      case ujson.Null => ()
      case _: ujson.Obj | _: ujson.Arr =>
        issue(
          SourceDiagnosticCodes.UnexpectedShape,
          p,
          J.raw(x),
          "expected an identifier; not read"
        )
      case s => each(p, J.raw(s))
    }
    v match {
      case None => ()
      case Some(ujson.Arr(xs)) => xs.zipWithIndex.foreach((x, i) => one(s"$field[$i]", x))
      case Some(x) => one(field, x)
    }
  }

  def unsupportedResult: Vector[UnsupportedIdentifier] =
    unsupported
      .result()
      .sortWith((a, b) =>
        IdEncoding.compareUtf8(
          RecordKeys.unsupportedIdentifier(a),
          RecordKeys.unsupportedIdentifier(b)
        ) < 0
      )

  /** Direct issues in the order raised, then one not-preserved diagnostic per (code, pattern). */
  def issuesResult: Vector[SourceIssue] =
    issues.result() ++ notPreservedValues.toVector.map { case ((code, p), (_, vs)) =>
      SourceIssue(
        code,
        p,
        Collector.joined(vs),
        s"${vs.size} valid identifier(s) at $p have no approved record field and are not " +
          "preserved (pending contract gap (a)/(h)); rawValue lists them as a JSON array of strings"
      )
    }

  /** Valid identifiers left out, per counted field (summed; sorted by field). */
  def notPreservedCounts: Vector[(String, Long)] =
    notPreservedValues.values
      .groupMapReduce(_._1)(_._2.size.toLong)(_ + _)
      .toVector
      .sortBy(_._1)
}

private[source] object Collector {

  /**
   * The field pattern of a field path: every `[<index>]` becomes `[]`, so
   * `authorships[2].institutions[0].lineage[1]` is `authorships[].institutions[].lineage[]`.
   */
  def pattern(field: String): String = field.replaceAll("\\[[0-9]+\\]", "[]")

  /**
   * The name of the field that holds the value at a field path (CONTRACTS.md section 5.6,
   * `rawNamespace` when the source gives no label; review R5-MINOR-3): the last `.`-separated
   * segment without its `[<index>]` parts, so `referenced_works[3]` is `referenced_works`,
   * `authorships[0].institutions[1].lineage[2]` is `lineage`, `topics[0].subfield.id` is `id`.
   */
  def fieldName(field: String): String = {
    val last = pattern(field).split('.').last
    val name = last.replace("[]", "")
    unseg(if (name.nonEmpty) name else last)
  }

  /**
   * The label of a value without a source label: [[fieldName]], or, when that is blank (a key of
   * whitespace only), the field pattern itself (non-blank; work order C5, NIT-1).
   */
  def label(field: String): String = {
    val n = fieldName(field)
    if (n.strip().nonEmpty) n
    else {
      // review R7-NIT-1: the name of the holding field (`ids` for `ids.%20`), as documented
      val p = pattern(field)
      val parent = p.lastIndexOf('.') match {
        case -1 => ""
        case i => fieldName(p.substring(0, i))
      }
      if (parent.strip().nonEmpty) parent else p
    }
  }

  /**
   * Path segment encoding `path-segment-v1` (work order C5, review R6 NIT-1): a JSON member name
   * becomes a `fieldPath` segment with every whitespace character (Java `isWhitespace` or
   * `isSpaceChar`), ISO control character, `%`, `.`, `[` and `]` replaced by `%XX` per UTF-8 byte
   * (upper-case hex); every other character is kept. So `"pm id"` is `pm%20id`, a path holds no
   * whitespace (core's `fieldPath` rule) and stays unambiguous; [[unseg]] reverses it.
   */
  def seg(k: String): String = {
    def special(cp: Int): Boolean =
      Character.isWhitespace(cp) || Character.isSpaceChar(cp) || Character.isISOControl(cp) ||
        cp == '%' || cp == '.' || cp == '[' || cp == ']'
    if (!k.codePoints().anyMatch(cp => special(cp))) k
    else {
      val b = new StringBuilder
      k.codePoints().forEach { cp =>
        if (special(cp))
          new String(Character.toChars(cp))
            .getBytes(java.nio.charset.StandardCharsets.UTF_8)
            .foreach(x => b.append(f"%%${x & 0xff}%02X"))
        else b.appendAll(Character.toChars(cp))
      }
      b.toString
    }
  }

  /** The member name of a [[seg]]-encoded segment. */
  def unseg(s: String): String =
    if (!s.contains('%')) s
    else {
      val out = new java.io.ByteArrayOutputStream()
      var i = 0
      while (i < s.length) {
        val hex =
          if (s.charAt(i) == '%' && i + 2 < s.length)
            Some(s.substring(i + 1, i + 3))
              .filter(_.forall(ch => Character.digit(ch, 16) >= 0))
              .map(Integer.parseInt(_, 16))
          else None
        hex match {
          case Some(x) =>
            out.write(x)
            i += 3
          case None =>
            val cp = s.codePointAt(i)
            out.writeBytes(
              new String(Character.toChars(cp)).getBytes(java.nio.charset.StandardCharsets.UTF_8)
            )
            i += Character.charCount(cp)
        }
      }
      new String(out.toByteArray, java.nio.charset.StandardCharsets.UTF_8)
    }

  /**
   * The `rawValue` of a not-preserved diagnostic (review NIT-1): the raw values, in the order read,
   * as one JSON array of strings (for example `["W1","W3"]`), so a value that contains a space, a
   * comma or a quote stays unambiguous. The mapper cuts it at `FieldDiagnostic.MaxValueChars`
   * (`rawValueTruncated` = true), after which it is no longer complete JSON.
   */
  def joined(values: Vector[String]): String = ujson.write(ujson.Arr.from(values.map(ujson.Str(_))))
}

/**
 * The `reject-v1` excerpt of one JSON Lines record, which must never contain abstract text (review
 * R4-MAJOR-3):
 *
 *   - a line that parses as JSON (an object, an array or a scalar) is re-rendered with every
 *     `abstract` and `abstract_inverted_index` member removed **at any depth**, inside objects and
 *     inside arrays (so an enveloped `{"message":{…}}`, an `{"items":[…]}` page or a top-level
 *     array is covered); keys are compared after JSON unescaping and ASCII-case-insensitively
 *     (review R5-MINOR-2), so `"abstract"` and `"Abstract"` are removed too;
 *   - a line that does not parse is cut before the earliest of: the first `abstract`
 *     (case-insensitive with Java's per-character Unicode case folding, `regionMatches(true, …)`,
 *     so `abſtract` with a long s matches too; review R6 NIT-2; quoted or not, so a single-quoted
 *     or unquoted key is cut too; review R5-MINOR-2) and the first `\u` escape (a key could be
 *     spelled with escapes). Residual: such a line can still carry abstract text only when that
 *     text sits under a key that does not contain the letters `abstract` (for example `summary`); a
 *     key spelled with any other escape sequence is not JSON; documented in HADOOP.md.
 *
 * Then at most `RejectRecord.ExcerptChars` characters are kept. The same [[strip]] applies to every
 * raw JSON rendering in a diagnostic `rawValue` or a reject reason (`J.raw`, `J.json`; review
 * R5-MINOR-1).
 */
object JsonExcerpt {
  val AbstractKeys: Set[String] = Set("abstract", "abstract_inverted_index")

  /**
   * Nesting bound of [[strip]] and of the backstop walk (review R7-NIT-4): both recurse, so a
   * pathologically nested record could otherwise exhaust the task's stack. A container nested
   * deeper than this (the value itself is level 0) is replaced by [[DeepMarker]] in [[strip]]; the
   * backstop does not descend into a container at this level and reports it as `UNEXPECTED_SHAPE`.
   */
  val MaxDepth: Int = 256

  /** The text that replaces a container nested deeper than [[MaxDepth]] (never input text). */
  val DeepMarker: String = s"(nested deeper than $MaxDepth levels; not rendered)"

  /**
   * `v` without any abstract member (key compared with Java's Unicode lower-casing), at any depth
   * up to [[MaxDepth]]; a deeper container becomes [[DeepMarker]], so no abstract text survives and
   * the result's depth is bounded.
   */
  def strip(v: ujson.Value): ujson.Value = stripAt(v, 0)

  private def stripAt(v: ujson.Value, depth: Int): ujson.Value = v match {
    case _: ujson.Obj | _: ujson.Arr if depth > MaxDepth => ujson.Str(DeepMarker)
    case o: ujson.Obj =>
      ujson.Obj.from(o.value.iterator.collect {
        case (k, x) if !AbstractKeys.contains(k.toLowerCase(Locale.ROOT)) =>
          k -> stripAt(x, depth + 1)
      })
    case a: ujson.Arr => ujson.Arr.from(a.value.iterator.map(stripAt(_, depth + 1)))
    case other => other
  }

  /** The prefix of an unparseable line before any possible abstract key. */
  def cut(line: String): String = {
    val key = "abstract"
    // index-preserving case-insensitive search (lower-casing could change the string's length)
    val a = (0 to line.length - key.length)
      .find(i => line.regionMatches(true, i, key, 0, key.length))
      .getOrElse(-1)
    val u = line.indexOf("\\u")
    val is = Vector(a, u).filter(_ >= 0)
    if (is.isEmpty) line else line.substring(0, is.min)
  }

  def of(line: String): (String, Boolean) = {
    val safe = scala.util.Try(ujson.read(line)).toOption match {
      case Some(v) => ujson.write(strip(v))
      case None => cut(line)
    }
    scholarchain.hadoop.common.RejectRecord.excerptOf(safe)
  }
}

/** Shared construction and validation steps of the OpenAlex and Crossref normalizers. */
private[source] object SourceSupport {

  def provenance(source: SourceType, snapshot: String, id: String, runId: String): Provenance =
    Provenance(
      sourceType = source,
      snapshot = snapshot,
      sourceRecordIds = Vector(id),
      runId = runId,
      schemaVersion = SchemaVersions.Current,
      upstreamSnapshots = Vector.empty,
      policyVersion = None
    )

  def reject(code: String, msg: String, key: Option[String]): Left[SourceReject, Nothing] =
    Left(SourceReject(code, msg, key))

  def schema(errs: Vector[?]): String = errs.take(5).mkString("; ")

  /** Distinct by ID (the first of each ID kept; copies of one entity in one record are equal). */
  def distinctBy[A](xs: Vector[A], id: A => String): Vector[A] =
    xs.groupBy(id)
      .values
      .map(_.head)
      .toVector
      .sortWith((a, b) => IdEncoding.compareUtf8(id(a), id(b)) < 0)

  /**
   * The source work attributes of one kept record (CONTRACTS.md section 5.7, source-generic): each
   * optional value is checked by core's validator on its own and left out with an
   * `INVALID_ATTRIBUTE` diagnostic when refused (as in job 1); the complete record is validated.
   */
  def attributes(
      source: SourceType,
      recordId: String,
      work: WorkRecord,
      recordType: String,
      links: Vector[(String, String)],
      url: Option[(String, String)],
      venueText: Option[(String, String)],
      sourceModified: Option[String],
      provenance: Provenance,
      c: Collector
  ): Either[String, SourceWorkAttributes] = {
    import Validators.given
    StableIds.sourceWork(source, recordId).flatMap { sw =>
      val base = SourceWorkAttributes(
        sourceWorkId = sw,
        schemaVersion = SchemaVersions.Current,
        source = source,
        sourceRecordId = recordId,
        workId = work.workId,
        recordType = recordType,
        links = Vector.empty,
        url = None,
        venueText = None,
        crossrefKey = None,
        publtype = None,
        sourceModified = None,
        provenance = provenance
      )
      val baseErrors = Validation.errors(base)
      if (baseErrors.nonEmpty) Left(schema(baseErrors))
      else {
        def keep(field: String, raw: String, candidate: SourceWorkAttributes): Boolean =
          Validation.errors(candidate).isEmpty || {
            c.issue(
              SourceDiagnosticCodes.InvalidAttribute,
              field,
              raw,
              s"$field value refused by core's SourceWorkAttributes rule; left out"
            )
            false
          }
        val a = base.copy(
          links = links.collect {
            case (f, l) if keep(f, l, base.copy(links = Vector(l))) => l
          },
          url = url.filter((f, u) => keep(f, u, base.copy(url = Some(u)))).map(_._2),
          venueText =
            venueText.filter((f, v) => keep(f, v, base.copy(venueText = Some(v)))).map(_._2),
          sourceModified = sourceModified
        )
        Validation.validate(a).left.map(schema)
      }
    }
  }

  /** Validates every record of a normalized work; the first failures reject the record. */
  def validated(n: NormalizedWork, key: Option[String]): Either[SourceReject, NormalizedWork] = {
    import Validators.given
    val errs = Validation.errors(n.work) ++ Validation.errors(n.attributes) ++
      n.unsupported.flatMap(Validation.errors(_)) ++ n.venues.flatMap(Validation.errors(_)) ++
      n.institutions.flatMap(Validation.errors(_)) ++ n.topics.flatMap(Validation.errors(_)) ++
      n.workTopics.flatMap(Validation.errors(_)) ++ n.mentionAttributes.flatMap(
        Validation.errors(_)
      )
    if (errs.isEmpty) Right(n) else reject(RejectReasons.SchemaFailure, schema(errs), key)
  }

  /** The record type (`type`) as a token, or a `MISSING_RECORD_TYPE` reject. */
  def recordType(o: ujson.Obj, key: Option[String]): Either[SourceReject, String] =
    J.get(o, "type") match {
      case Some(ujson.Str(t)) if t.nonEmpty && !t.exists(ch => ch.isWhitespace || ch.isControl) =>
        Right(t)
      case other =>
        reject(
          RejectReasons.MissingRecordType,
          s"record type 'type' is missing or not a token: ${other.fold("absent")(J.json(_).take(80))}",
          key
        )
    }
}
