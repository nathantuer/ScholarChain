package scholarchain.hadoop.common

import scholarchain.core.ids.{IdEncoding, Namespace, StableIds}
import scholarchain.core.layout.RecordKeys
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validators}

/**
 * Non-canonical identifier values (work order HP1, D1 item 5; `datasets/schemas`, "Identifier read
 * rules" of the four source schema notes). A value is **non-canonical** in its namespace when core
 * section 2 accepts it but it differs from its normal form beyond the carrier its source format
 * defines. The canonical-form rule follows the dataset validator (`datasets/scripts/parsers.py`,
 * `is_canonical_in_carrier`):
 *
 *   - values a source always delivers as URLs (DBLP `ee`, OpenAlex `doi`, Crossref
 *     `author[].ORCID`, OpenAlex `authorships[].author.orcid`): canonical means exactly one
 *     lower-case carrier prefix ([[DoiUrlCarriers]], [[OrcidUrlCarriers]]) followed by the normal
 *     form;
 *   - every other field (Crossref `DOI`, DBLP `author/@orcid`, ORCID `common:path` and work
 *     `external-id-value`): canonical means exactly the normal form as written;
 *   - XML element text that Java `String.strip` changed (DBLP `ee`, ORCID `common:path`, ORCID
 *     `external-id-value`) is non-canonical.
 *
 * Non-canonical values are accepted, normalized and counted, never rejected. Counter group
 * [[Group]], one counter per `<SOURCE>:<namespace>`, counted once per value in every record the
 * normalizer accepted (before the duplicate policy). DBLP, OpenAlex and Crossref write at most
 * `doi` and `orcid`; ORCID writes `orcid` (its iD) and the namespace of every claimed-work external
 * ID in a core namespace (`doi`, `arxiv`, `dblp`, `dblp-pid`, `openalex`, `orcid`; review R16
 * S6-MINOR-1), so the ORCID names are bounded by the core namespace keys. Stated differences from
 * the dataset validator (DS3, review R16 S4-4): the validator applies no NFC and strips nothing
 * from XML attributes and JSON strings, so a value with surrounding whitespace there is malformed
 * for the validator and non-canonical here (core section 2 strips it); the validator requires the
 * OpenAlex `doi` to be a DOI URL, so a bare or `doi:`-prefixed DOI there is malformed for the
 * validator and non-canonical here.
 *
 * **ORCID external-ID rule (human decision HP1-3: Hadoop's rule is the reference).** The ORCID
 * claimed-work values checked (for `MALFORMED_DOI` and for non-canonical values) are exactly the
 * `common:external-id` elements directly under each group's own `common:external-ids`
 * (`activities:activities-summary/activities:works/activities:group/common:external-ids/common:external-id`);
 * `common:external-id` elements at any other depth (for example inside a `work:work-summary`) are
 * not read. The type is `common:external-id-type` with surrounding whitespace stripped, matched
 * against the core namespace keys case-insensitively (`DOI` is `doi`). A missing, empty or
 * whitespace-only value is skipped for every type. The dataset validator follows this rule: work
 * order DS4 aligned the group-level reading and the case-insensitive type (tested on the DS4
 * external-id-rule fixture, which Hadoop also reads: `OrcidJobSuite`), and work order DS5 aligned
 * the non-canonical check for every core namespace and the skipped blank value (review R16
 * S6-MINOR-1, S6-MINOR-2; the Hadoop side is pinned by `OrcidNormalizerSuite` "R17-T4-2: …" and
 * `OrcidJobSuite` "HP2 item 0: …"). The only stated differences from the validator are the two DS3
 * ones above (NFC and stripping; the OpenAlex `doi` carrier).
 */
object NonCanonicalIds {
  val Group = "ScholarChain.NonCanonicalId"

  /** Policy label of this rule in the run manifest (`noncanonical-rule`; review R16 S5-NIT-3). */
  val RuleVersion = "noncanonical-carrier-v1"

  val DoiUrlCarriers: Vector[String] =
    Vector("https://doi.org/", "http://doi.org/", "https://dx.doi.org/", "http://dx.doi.org/")
  val OrcidUrlCarriers: Vector[String] = Vector("https://orcid.org/", "http://orcid.org/")

  /** True when `raw` is not one carrier prefix followed by exactly `normal`. */
  def notInCarrier(raw: String, normal: String, carriers: Vector[String]): Boolean =
    !carriers.exists(c => raw == c + normal)

  /** True when `raw` differs from its normal form as written. */
  def notAsWritten(raw: String, normal: String): Boolean = raw != normal

  def counterName(source: SourceType, namespace: String): String = s"${source.wire}:$namespace"

  /** Every counter name job 2 can write (two sources, two namespaces). */
  def jobTwoNames: Vector[String] =
    for {
      s <- Vector(SourceType.OpenAlex, SourceType.Crossref)
      n <- Vector(Namespace.Doi.key, Namespace.Orcid.key)
    } yield counterName(s, n)
}

/**
 * Builds [[ExactIdentifierOccurrence]] records (CONTRACTS.md section 5.8) for the normalizers of
 * README jobs 1 and 2 and the ORCID normalizer, which know the exact source field path of every
 * value they read. Each occurrence is validated by core before it is kept; `sourceWorkId` and
 * `mentionId` are the approved `sw1:` and `am1:` IDs (no new formula).
 */
object Occurrences {

  def of(
      namespace: Namespace,
      value: String,
      relation: IdentifierRelation,
      source: SourceType,
      sourceRecordId: String,
      position: Option[Int],
      fieldPath: String,
      provenance: Provenance
  ): Either[String, ExactIdentifierOccurrence] = {
    import Validators.given
    for {
      sw <-
        if (PersonRecordSources.contains(source)) Right(None)
        else StableIds.sourceWork(source, sourceRecordId).map(Some(_))
      mention <- position match {
        case Some(p) => StableIds.authorMention(source, sourceRecordId, p).map(Some(_))
        case None => Right(None)
      }
      o = ExactIdentifierOccurrence(
        schemaVersion = SchemaVersions.Current,
        namespace = namespace.key,
        value = value,
        relation = relation,
        source = source,
        sourceRecordId = sourceRecordId,
        sourceWorkId = sw,
        position = position,
        mentionId = mention,
        fieldPath = fieldPath,
        provenance = provenance
      )
      ok <- Validation.validate(o).left.map(es => es.take(5).mkString("; "))
    } yield ok
  }

  /** All of `xs`, or the first error. */
  def all(
      xs: Vector[Either[String, ExactIdentifierOccurrence]]
  ): Either[String, Vector[ExactIdentifierOccurrence]] =
    xs.foldLeft[Either[String, Vector[ExactIdentifierOccurrence]]](Right(Vector.empty)) {
      (acc, x) => acc.flatMap(v => x.map(v :+ _))
    }

  /** Sorted by file key (`RecordKeys.exactIdentifier`), byte-wise UTF-8. */
  def sorted(xs: Vector[ExactIdentifierOccurrence]): Vector[ExactIdentifierOccurrence] =
    xs.sortWith((a, b) =>
      IdEncoding.compareUtf8(RecordKeys.exactIdentifier(a), RecordKeys.exactIdentifier(b)) < 0
    )

  /** Whether `ns`/`value` may be a work relation (`doi`, `arxiv`, `dblp`, `openalex` W). */
  def isWorkId(ns: Namespace, value: String): Boolean =
    Validators.WorkIdNamespaces.contains(ns) &&
      (ns != Namespace.OpenAlex || value.headOption.contains('W'))
}
