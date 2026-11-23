package scholarchain.core.layout

import java.net.URI
import scala.util.Try

import scholarchain.core.ids.{AbstractRefs, IdEncoding, RunIds, StableIds}
import scholarchain.core.model.SourceType

/**
 * Curated output layout of the Hadoop stage (CONTRACTS.md section 6.2; Phase 4 proposal, P4-6).
 * Pure path rendering for any Hadoop FileSystem root URI (`file:///…` locally, `s3a://bucket`
 * later); nothing here touches a file system. The same inputs always render the same path, and no
 * segment that this renderer adds contains `:`. That is ScholarChain's colon-free path convention
 * (shared contract S3a plus this renderer), kept for interoperability (Hadoop `Path` parsing,
 * partition discovery, tooling). It is not a storage-system prohibition: S3 object keys may contain
 * `:` (CONTRACTS.md section 6.2, "Reconciliation"; G2-5(b)).
 *
 * {{{
 * {root}/curated/{record-type}/source={source_key}/snapshot={label}/run=run-<uuid>/
 * }}}
 *
 *   - Source-normalized records (works, author mentions, venues, institutions, topics, unsupported
 *     identifiers, source work attributes, and the D1 types exact identifiers, person records, work
 *     topics and source mention attributes, read from one dataset): `source` = the dataset's
 *     manifest key and `snapshot` = its snapshot label.
 *   - Derived records (mention teams, mention authorships, mention pair candidates, match
 *     candidates, run manifests): `source=scholarchain` and `snapshot=run-<uuid>` of the producing
 *     run (shared contract S3a), so `snapshot` and `run` are equal.
 *   - `run=run-<uuid>`: the producing run, colon-free under the convention above (`run1:<uuid>`
 *     contains `:`, so it is never used as a segment).
 *
 * [[scholarchain.core.config.StorageConfig.prefix]] and `runPrefix` are unchanged; this renderer is
 * additional.
 */
object CuratedLayout {

  val Version: String = "curated-layout-v1"

  /** Zone segment directly under the root. */
  val Zone: String = "curated"

  /** Record-type segments of the core record types written by the Hadoop stage. */
  object RecordTypes {
    val Works = "works"
    val AuthorMentions = "author-mentions"
    val Venues = "venues"
    val Institutions = "institutions"
    val Topics = "topics"

    /** Source-normalized; preserved unsupported identifiers (P4-3, CONTRACTS.md section 5.6). */
    val UnsupportedIdentifiers = "unsupported-identifiers"

    /**
     * Source-normalized; source attributes of one work record (P4-l, approved 2026-11-08 (P4-l);
     * CONTRACTS.md section 5.7).
     */
    val SourceWorkAttributes = "source-work-attributes"

    /**
     * Source-normalized; exact identifier occurrences (D1 item (a), approved 2026-11-12;
     * CONTRACTS.md section 5.8). Partitioned by [[RecordKeys.exactIdentifierPartition]].
     */
    val ExactIdentifiers = "exact-identifiers"

    /** Source-normalized; ORCID person records (D1 item (b), approved 2026-11-12; section 5.9). */
    val PersonRecords = "person-records"

    /** Source-normalized; work-topic links (D1 item (c), approved 2026-11-12; section 5.10). */
    val WorkTopics = "work-topics"

    /**
     * Source-normalized; source fields of author positions (D1 item (g), approved 2026-11-12;
     * section 5.11).
     */
    val SourceMentionAttributes = "source-mention-attributes"
    val MentionTeams = "mention-teams"
    val MentionAuthorships = "mention-authorships"
    val MentionPairCandidates = "mention-pair-candidates"
    val MatchCandidates = "match-candidates"
    val RunManifests = "run-manifests"

    /**
     * Every record type defined by core. No code depends on the order (only membership is used);
     * record types added by the D1 contracts (CD1) are appended at the end (CD2, R11b-1 NIT-3), and
     * later additions are appended likewise.
     */
    val All: Vector[String] = Vector(
      Works,
      AuthorMentions,
      Venues,
      Institutions,
      Topics,
      UnsupportedIdentifiers,
      SourceWorkAttributes,
      MentionTeams,
      MentionAuthorships,
      MentionPairCandidates,
      MatchCandidates,
      RunManifests,
      ExactIdentifiers,
      PersonRecords,
      WorkTopics,
      SourceMentionAttributes
    )
  }

  private val RecordTypePattern = "^[a-z][a-z0-9-]*$".r
  private val SchemePattern = "^[a-z][a-z0-9+.-]*$".r

  /**
   * Validates a root URI: absolute, a lower-case scheme, no query, no fragment, no whitespace, no
   * trailing `/`, no `:` in the path, and no empty, `.` or `..` path segment. Encoded segments
   * (CONTRACTS.md section 6.2): a `.` or `..` segment hidden behind percent-encoding (for example
   * `%2E`, `.%2E` or `%2E%2E`, any case) and an encoded path separator (`%2F`, `%5C`, any case) are
   * rejected; every other percent-encoding (for example `%20` or `%25`) stays legal, because real
   * object-store keys use it (Hadoop R3-NIT-1; orchestrator ruling O17). Accepts for example
   * `file:///tmp/scholarchain-out`, `s3a://example-curated-bucket-placeholder` and
   * `hdfs://namenode:8020/scholarchain`. Returns the root unchanged (it is never rewritten).
   */
  def validateRoot(root: String): Either[String, String] =
    if (root.isEmpty || root.exists(c => Character.isWhitespace(c) || Character.isISOControl(c)))
      Left(s"output root '$root' must be non-empty without whitespace")
    else if (root.endsWith("/")) Left(s"output root '$root' must not end with '/'")
    else
      Try(new URI(root)).toOption match {
        case None => Left(s"output root '$root' is not a URI")
        case Some(u) if !u.isAbsolute || u.isOpaque =>
          Left(s"output root '$root' must be an absolute hierarchical URI")
        case Some(u) if !SchemePattern.matches(u.getScheme) =>
          Left(s"output root '$root' must have a lower-case scheme")
        case Some(u) if u.getRawQuery != null || u.getRawFragment != null =>
          Left(s"output root '$root' must have no query and no fragment")
        case Some(u) =>
          val path = Option(u.getRawPath).getOrElse("")
          val segments = path.split("/", -1).toVector.drop(1)
          if (path.contains(":")) Left(s"output root '$root' must have no ':' in its path")
          else if (path.nonEmpty && !path.startsWith("/"))
            Left(s"output root '$root' must have an absolute path")
          else if (segments.exists(s => s.isEmpty || s == "." || s == ".."))
            Left(s"output root '$root' must have no empty, '.' or '..' path segment")
          else if (AbstractRefs.dotSegmentError(root).isDefined)
            Left(
              s"output root '$root' must have no percent-encoded '.' or '..' segment and no " +
                "encoded path separator (%2F or %5C)"
            )
          else if (Option(u.getRawAuthority).isEmpty && path.isEmpty)
            Left(s"output root '$root' must name an authority or a path")
          else Right(root)
      }

  private def recordType(rt: String): Either[String, String] =
    if (RecordTypePattern.matches(rt)) Right(rt)
    else Left(s"record type '$rt' must match [a-z][a-z0-9-]*")

  private def render(
      root: String,
      rt: String,
      source: SourceType,
      snapshot: String,
      runLabel: String
  ): String =
    s"$root/$Zone/$rt/source=${source.manifestKey}/snapshot=$snapshot/run=$runLabel/"

  /**
   * Directory of source-normalized records of one dataset snapshot written by one run. `source`
   * must be a dataset source (not `SCHOLARCHAIN`) and `snapshot` a valid S3a label.
   */
  def sourceNormalized(
      root: String,
      rt: String,
      source: SourceType,
      snapshot: String,
      runId: String
  ): Either[String, String] =
    for {
      r <- validateRoot(root)
      t <- recordType(rt)
      _ <-
        if (source == SourceType.ScholarChain)
          Left("source-normalized records come from a dataset source; use derived for SCHOLARCHAIN")
        else Right(())
      _ <-
        if (StableIds.isSnapshotLabel(snapshot)) Right(())
        else Left(s"malformed snapshot label '$snapshot'")
      run <- RunIds.snapshotLabel(runId)
    } yield render(r, t, source, snapshot, run)

  /** Directory of derived (`SCHOLARCHAIN`) records written by one run. */
  def derived(root: String, rt: String, runId: String): Either[String, String] =
    for {
      r <- validateRoot(root)
      t <- recordType(rt)
      run <- RunIds.snapshotLabel(runId)
    } yield render(r, t, SourceType.ScholarChain, run, run)

  /** Name of the per-run manifest file inside the run's `run-manifests` directory. */
  val RunManifestFile: String = "run-manifest.json"

  /**
   * The run manifest of one run:
   * `{root}/curated/run-manifests/source=scholarchain/snapshot=run-<uuid>/run=run-<uuid>/run-manifest.json`.
   * It holds one [[scholarchain.core.model.RunManifest]] as one canonical JSON line plus `\n`,
   * uncompressed, written once and never rewritten.
   */
  def runManifest(root: String, runId: String): Either[String, String] =
    derived(root, RecordTypes.RunManifests, runId).map(_ + RunManifestFile)
}

/**
 * Curated JSON Lines files (CONTRACTS.md section 6.1; Phase 4 proposal, P4-8).
 *
 *   - One record per line: [[scholarchain.core.json.Json.canonicalLine]] followed by exactly one
 *     `\n` (also after the last record). UTF-8, no byte-order mark.
 *   - Part files `part-r-NNNNN.jsonl.gz` (five-digit, zero-padded partition number from 0), gzip
 *     compressed (one gzip stream per file, Hadoop `GzipCodec` compatible). An empty partition is
 *     an empty part file or no file; readers accept both.
 *   - Inside one part file, lines are sorted by the record's key ([[RecordKeys]]) in byte-wise
 *     UTF-8 order, with no duplicate key.
 *   - `_SUCCESS` (empty) is written last in every output directory, by the job's output committer.
 *     A directory without it is incomplete and must not be read. Files whose names start with `_`
 *     or `.` are not data (Hadoop and Spark skip them).
 */
object JsonLinesFiles {

  val Extension: String = ".jsonl.gz"
  val SuccessMarker: String = "_SUCCESS"

  private val PartPattern = "^part-r-([0-9]{5})\\.jsonl\\.gz$".r

  /** `part-r-NNNNN.jsonl.gz` for a partition number 0..99999. */
  def partFile(partition: Int): Either[String, String] =
    if (partition < 0 || partition > 99999)
      Left(s"partition $partition is outside 0..99999")
    else Right(f"part-r-$partition%05d$Extension")

  /** The partition number of a part-file name, or None when the name is not a part file. */
  def partitionOf(fileName: String): Option[Int] = fileName match {
    case PartPattern(n) => Some(n.toInt)
    case _ => None
  }

  /**
   * The reading rule (D4-3; CONTRACTS.md section 6.3; approved 2026-11-21 (G6-0, DP-4/DP-6)): a
   * file name in a JSON Lines record folder (curated or entity-resolution) is data exactly when it
   * does not start with `_` or `.`, ends in `.jsonl.gz`, and is a plain name (no `/` or `\`). No
   * part-file name is required.
   */
  def isDataFile(fileName: String): Boolean =
    fileName.nonEmpty && !fileName.startsWith("_") && !fileName.startsWith(".") &&
      fileName.endsWith(Extension) && fileName.length > Extension.length &&
      !fileName.contains('/') && !fileName.contains('\\')

  /**
   * The data files of a folder listing (the names of its regular files), sorted byte-wise (UTF-8)
   * and distinct. Pure: the caller lists the folder and passes regular files only.
   */
  def dataFiles(fileNames: Iterable[String]): Vector[String] =
    IdEncoding.sortedDistinct(fileNames.filter(isDataFile))

  /**
   * [[dataFiles]] of a folder that may be read: Left when the listing has no `_SUCCESS` (the folder
   * is incomplete and must not be read). An empty Right is a complete folder with no data.
   */
  def readableDataFiles(fileNames: Iterable[String]): Either[String, Vector[String]] =
    if (fileNames.exists(_ == SuccessMarker)) Right(dataFiles(fileNames))
    else Left(s"folder has no $SuccessMarker marker: it is incomplete and must not be read")
}

/**
 * The key of each curated record type: lines of a part file are sorted by it (byte-wise UTF-8,
 * [[scholarchain.core.ids.IdEncoding.compareUtf8]]), and it is unique inside one output directory.
 * Hadoop partitions by it, so one key never spans two part files.
 */
object RecordKeys {
  import scholarchain.core.model.*

  /** `sourceRecordId`: unique within one source snapshot (the work ID need not be). */
  def work(w: WorkRecord): String = w.sourceRecordId
  def authorMention(m: AuthorMention): String = m.mentionId
  def venue(v: Venue): String = v.venueId
  def institution(i: Institution): String = i.institutionId
  def topic(t: Topic): String = t.topicId
  def mentionTeam(t: MentionTeam): String = t.sourceWorkId
  def mentionAuthorship(a: MentionAuthorship): String = a.mentionId
  def mentionPair(p: MentionPairCandidate): String = p.pairId
  def matchCandidate(c: MatchCandidate): String = c.candidateId

  /**
   * `<sourceRecordId> <fieldPath>` (one space). Neither part contains whitespace, and the field
   * path locates exactly one value of one record, so the key is unique in one source snapshot. It
   * is a file key only: the raw value is not part of it, and it is never a stable ID or a match
   * key.
   */
  def unsupportedIdentifier(u: UnsupportedIdentifier): String =
    s"${u.sourceRecordId} ${u.fieldPath}"

  /**
   * `sourceWorkId` (`sw1:`; P4-l, approved 2026-11-08 (P4-l)): one record per source work record,
   * so the key is unique in one source snapshot.
   */
  def sourceWorkAttributes(a: SourceWorkAttributes): String = a.sourceWorkId

  /**
   * The partition key of an exact identifier occurrence: `<namespace>:<value>` (D1 item (a),
   * approved 2026-11-12; CONTRACTS.md sections 5.8 and 6.1). Hadoop partitions the
   * `exact-identifiers` type by this prefix, not by the whole key, so every occurrence of one
   * identifier in one output directory is in one part file. It is a grouping key only, never a
   * stable ID and never a match decision. Neither part contains whitespace.
   */
  def exactIdentifierPartition(namespace: String, value: String): String = s"$namespace:$value"

  /** [[exactIdentifierPartition]] of one occurrence. */
  def exactIdentifierPartition(o: ExactIdentifierOccurrence): String =
    exactIdentifierPartition(o.namespace, o.value)

  /**
   * The partition key of a rendered [[exactIdentifier]] key: the text before its first space. Lets
   * a partitioner that sees only the key apply the same rule.
   */
  def exactIdentifierPartitionOfKey(key: String): String = key.indexOf(' ') match {
    case -1 => key
    case i => key.substring(0, i)
  }

  /**
   * `<namespace>:<value> <sourceRecordId> <fieldPath>` (single spaces; no part contains
   * whitespace). The field path locates one value of one record, so the key is unique in one source
   * snapshot. Lines sort by it byte-wise; because a space sorts before every other character a key
   * can hold, the occurrences of one identifier are contiguous in a part file.
   */
  def exactIdentifier(o: ExactIdentifierOccurrence): String =
    s"${exactIdentifierPartition(o)} ${o.sourceRecordId} ${o.fieldPath}"

  /** `sourceRecordId` (the ORCID iD): one record per person in one source snapshot. */
  def personRecord(p: PersonRecord): String = p.sourceRecordId

  /** `<sourceWorkId> <fieldPath>` (one space): one link per field path of one work record. */
  def sourceWorkTopic(t: SourceWorkTopic): String = s"${t.sourceWorkId} ${t.fieldPath}"

  /** `mentionId` (`am1:`): one record per author position of one source work record. */
  def sourceMentionAttributes(a: SourceMentionAttributes): String = a.mentionId
}
