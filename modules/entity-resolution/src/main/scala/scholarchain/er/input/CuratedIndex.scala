package scholarchain.er.input

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*
import scala.util.Using

import scholarchain.core.ids.{IdEncoding, Namespace, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, JsonLinesFiles, RecordKeys}
import scholarchain.core.model.{
  AuthorMention,
  ExactIdentifierOccurrence,
  Institution,
  MatchCandidate,
  MentionAuthorship,
  MentionTeam,
  PersonRecord,
  SourceMentionAttributes,
  SourceType,
  SourceWorkAttributes,
  Venue,
  WorkRecord
}
import scholarchain.core.validation.Validator
import scholarchain.core.validation.Validators.given
import scholarchain.er.exact.{ConflictGroups, EntityLevel, ExactNamespace, IdentifierSet}
import upickle.default.ReadWriter

/** Source coverage of one exact namespace in the loaded input (H5; ER.md section 4.4). */
final case class CoverageEntry(namespace: ExactNamespace, valueCount: Int, status: String)

/**
 * Coverage of one curated record type that the `er-features-v1` features read (ER.md section 8.1).
 * A record type with no record is reported as `no-records-in-input`; the features that need it are
 * omitted per pair (reason `MISSING_<FEATURE>`), never treated as an error.
 */
final case class RecordCoverage(recordType: String, recordCount: Int, status: String)

/**
 * Bibliographic context of the compared entities (ER.md section 8.1), read through core types.
 * Every map holds one record per key; when a key occurs more than once, the copy with the smallest
 * canonical JSON (byte-wise UTF-8) is kept, so the result never depends on input order.
 *
 * @param mentions
 *   `am1:` to its `AuthorMention` (from `author-mentions` and from `WorkRecord.authors`).
 * @param works
 *   `sw1:` to its `WorkRecord`.
 * @param teams
 *   `sw1:` to its `MentionTeam` (ordered mention IDs).
 * @param authorships
 *   `am1:` to its `MentionAuthorship` (source work, position, team size, year).
 * @param mentionAttributes
 *   `am1:` to its `SourceMentionAttributes` (affiliation texts).
 * @param workAttributes
 *   `sw1:` to its `SourceWorkAttributes` (venue text).
 * @param venues
 *   venue ID to its `Venue`.
 * @param institutions
 *   institution ID to its `Institution`.
 */
final case class Bibliography(
    mentions: Map[String, AuthorMention] = Map.empty,
    works: Map[String, WorkRecord] = Map.empty,
    teams: Map[String, MentionTeam] = Map.empty,
    authorships: Map[String, MentionAuthorship] = Map.empty,
    mentionAttributes: Map[String, SourceMentionAttributes] = Map.empty,
    workAttributes: Map[String, SourceWorkAttributes] = Map.empty,
    venues: Map[String, Venue] = Map.empty,
    institutions: Map[String, Institution] = Map.empty,
    differingDuplicates: Vector[(String, Int)] = Vector.empty
) {
  // differingDuplicates (review R-ER-B1 MINOR-8): per record type, the number of keys whose copies
  // differ in content; one copy is kept by the smallest-canonical rule. Record types without such a
  // key are not listed. Reported by InspectRun; never silent.

  /** Records per feature-relevant record type, in a fixed order (ER.md section 8.1). */
  def coverage: Vector[RecordCoverage] = {
    val rt = CuratedLayout.RecordTypes
    Vector(
      rt.AuthorMentions -> mentions.size,
      rt.Works -> works.size,
      rt.MentionTeams -> teams.size,
      rt.MentionAuthorships -> authorships.size,
      rt.SourceMentionAttributes -> mentionAttributes.size,
      rt.SourceWorkAttributes -> workAttributes.size,
      rt.Venues -> venues.size,
      rt.Institutions -> institutions.size
    ).map((t, n) =>
      RecordCoverage(t, n, if (n > 0) Coverage.Available else Coverage.NoRecords)
    ) :+ RecordCoverage("citations", 0, Coverage.CitationsUnavailable)
  }
}

object Bibliography {

  /**
   * One record per key: the copy with the smallest canonical JSON (byte-wise UTF-8) wins, so the
   * choice does not depend on input order.
   */
  def byKey[A: ReadWriter](records: Iterable[A], key: A => Option[String]): Map[String, A] =
    byKeyCounted(records, key)._1

  /** [[byKey]] and the number of keys whose copies differ in content (MINOR-8). */
  def byKeyCounted[A: ReadWriter](
      records: Iterable[A],
      key: A => Option[String]
  ): (Map[String, A], Int) = {
    val groups = records.toVector.flatMap(r => key(r).map(k => (k, r))).groupBy(_._1)
    (
      groups.view.mapValues(rs => CuratedIndex.smallestCanonical(rs.map(_._2))).toMap,
      groups.values.count(rs => rs.map(_._2).distinct.size > 1)
    )
  }

  /** The `sw1:` of a work record, when its source and record ID are valid. */
  def sourceWorkOf(w: WorkRecord): Option[String] =
    StableIds.sourceWork(w.source, w.sourceRecordId).toOption

  def build(
      mentions: Vector[AuthorMention],
      works: Vector[WorkRecord],
      teams: Vector[MentionTeam],
      authorships: Vector[MentionAuthorship],
      mentionAttributes: Vector[SourceMentionAttributes],
      workAttributes: Vector[SourceWorkAttributes],
      venues: Vector[Venue],
      institutions: Vector[Institution]
  ): Bibliography = {
    val rt = CuratedLayout.RecordTypes
    val (m, dm) =
      byKeyCounted[AuthorMention](mentions ++ works.flatMap(_.authors), x => Some(x.mentionId))
    val (w, dw) = byKeyCounted[WorkRecord](works, sourceWorkOf)
    val (t, dt) = byKeyCounted[MentionTeam](teams, x => Some(x.sourceWorkId))
    val (a, da) = byKeyCounted[MentionAuthorship](authorships, x => Some(x.mentionId))
    val (ma, dma) =
      byKeyCounted[SourceMentionAttributes](mentionAttributes, x => Some(x.mentionId))
    val (wa, dwa) = byKeyCounted[SourceWorkAttributes](workAttributes, x => Some(x.sourceWorkId))
    val (v, dv) = byKeyCounted[Venue](venues, x => Some(x.venueId))
    val (i, di) = byKeyCounted[Institution](institutions, x => Some(x.institutionId))
    Bibliography(
      mentions = m,
      works = w,
      teams = t,
      authorships = a,
      mentionAttributes = ma,
      workAttributes = wa,
      venues = v,
      institutions = i,
      differingDuplicates = Vector(
        rt.AuthorMentions -> dm,
        rt.Works -> dw,
        rt.MentionTeams -> dt,
        rt.MentionAuthorships -> da,
        rt.SourceMentionAttributes -> dma,
        rt.SourceWorkAttributes -> dwa,
        rt.Venues -> dv,
        rt.Institutions -> di
      ).filter(_._2 > 0)
    )
  }
}

object Coverage {
  val Available: String = "available"
  val NoValues: String = "no-values-in-input"
  val Unavailable: String = "coverage-unavailable: no curated record type carries this namespace"
  val NoRecords: String = "no-records-in-input"
  val CitationsUnavailable: String =
    "coverage-unavailable: no curated record type carries citations in v1 inputs"
}

/**
 * Deterministic in-memory indexes over one Hadoop run of a local curated root (ER.md section 7).
 * Everything is read through core types and validated with the core validators; nothing depends on
 * the hadoop module.
 *
 * @param candidates
 *   match candidates sorted by `candidateId`, distinct by ID.
 * @param mentionIdentifiers
 *   `am1:` to researcher-level identifiers (ORCID and OpenAlex `A` from `AuthorMention`, both the
 *   `author-mentions` records and `WorkRecord.authors`, and from `AUTHOR_ID` occurrences;
 *   `dblp-pid` is never used, CONTRACTS.md section 3.6), with the stable IDs of the supplying
 *   records as origins.
 * @param workIdentifiers
 *   `sw1:` to work-level identifiers (DOI, arXiv, OpenAlex `W` from `WorkRecord` and from
 *   `RECORD_ID`/`WORK_ID` occurrences), with origins.
 * @param personIdentifiers
 *   ORCID person record iD to its ORCID identifier set.
 * @param occurrences
 *   exact-identifier occurrences sorted by their record key.
 * @param errors
 *   `<file>:<line>: <message>` for every line that failed to parse or validate, and every duplicate
 *   candidate ID whose copies differ, sorted.
 * @param skippedDirectories
 *   directories of the selected run without `_SUCCESS`, and directories without a `run=` segment,
 *   which are never read, sorted.
 * @param run
 *   the run label (`run-<uuid>`) whose directories were read; None when built from records.
 * @param unreadRuns
 *   run labels of other runs found under the root and not read, sorted and distinct.
 * @param duplicateCandidates
 *   candidate IDs that occurred more than once, with their occurrence counts, sorted by ID. One
 *   copy is kept; copies with different content are also reported in `errors`.
 * @param blankLines
 *   part files that held blank lines, with the number of blank lines in each, sorted by file.
 */
final case class CuratedIndex(
    candidates: Vector[MatchCandidate],
    mentionIdentifiers: Map[String, IdentifierSet],
    workIdentifiers: Map[String, IdentifierSet],
    personIdentifiers: Map[String, IdentifierSet],
    occurrences: Vector[ExactIdentifierOccurrence],
    errors: Vector[String],
    skippedDirectories: Vector[String],
    run: Option[String] = None,
    unreadRuns: Vector[String] = Vector.empty,
    duplicateCandidates: Vector[(String, Int)] = Vector.empty,
    blankLines: Vector[(String, Int)] = Vector.empty,
    bibliography: Bibliography = Bibliography()
) {

  /** Coverage of the record types the `er-features-v1` features read (ER.md section 8.1). */
  def recordCoverage: Vector[RecordCoverage] = bibliography.coverage

  /** Total blank lines skipped across all part files. */
  def blankLineCount: Int = blankLines.map(_._2).sum

  /** Identifiers of a compared entity (`am1:` or `sw1:`), empty when unknown. */
  def identifiersOf(id: String): IdentifierSet =
    mentionIdentifiers.getOrElse(id, workIdentifiers.getOrElse(id, IdentifierSet.empty))

  /**
   * Coverage per namespace: values seen in this input, `no-values-in-input`, or
   * `coverage-unavailable` for namespaces no curated record type can carry (Semantic Scholar,
   * repository URL).
   */
  def coverage: Vector[CoverageEntry] = {
    val all =
      (mentionIdentifiers.values ++ workIdentifiers.values ++ personIdentifiers.values).toVector
    ExactNamespace.values.toVector.map { ns =>
      val n = all.map(_.get(ns).size).sum
      val status =
        if (CuratedIndex.Uncarried.contains(ns)) Coverage.Unavailable
        else if (n > 0) Coverage.Available
        else Coverage.NoValues
      CoverageEntry(ns, n, status)
    }
  }
}

object CuratedIndex {

  /** The record types [[load]] reads, in reading order (one tuple, so each slot is named). */
  private val ReadRecordTypesTuple
      : (String, String, String, String, String, String, String, String, String, String, String) = {
    val rt = CuratedLayout.RecordTypes
    (
      rt.MatchCandidates,
      rt.AuthorMentions,
      rt.Works,
      rt.ExactIdentifiers,
      rt.PersonRecords,
      rt.MentionTeams,
      rt.MentionAuthorships,
      rt.SourceMentionAttributes,
      rt.SourceWorkAttributes,
      rt.Venues,
      rt.Institutions
    )
  }

  /**
   * Every curated record type [[load]] reads (review R-ER-B2 MAJOR-1). The runner's manifest
   * `inputs` and its `_SUCCESS` check use this same list.
   */
  val ReadRecordTypes: Vector[String] =
    ReadRecordTypesTuple.toList.toVector

  /** Namespaces with no core namespace key, so no curated record can carry them (H5). */
  val Uncarried: Set[ExactNamespace] =
    Set(
      ExactNamespace.S2Paper,
      ExactNamespace.S2Corpus,
      ExactNamespace.S2Author,
      ExactNamespace.RepositoryUrl
    )

  private def sortedById[A](xs: Vector[A], key: A => String): Vector[A] =
    xs.sortWith((a, b) => IdEncoding.compareUtf8(key(a), key(b)) < 0)

  /**
   * The copy with the smallest canonical JSON line (byte-wise UTF-8) of a non-empty group, so a
   * choice between copies never depends on input order (review R-ER-AR NIT-R4).
   */
  def smallestCanonical[A: ReadWriter](copies: Vector[A]): A =
    copies
      .map(c => (Json.canonicalLine(c), c))
      .sortWith((a, b) => IdEncoding.compareUtf8(a._1, b._1) < 0)
      .head
      ._2

  /** One identifier value of one entity, with the stable IDs of the records that supplied it. */
  private type Entry = (String, ExactNamespace, String, Vector[String])

  private def merge(entries: Vector[Entry]): Map[String, IdentifierSet] =
    entries.foldLeft(Map.empty[String, IdentifierSet]) { case (acc, (id, ns, v, by)) =>
      acc.updated(id, acc.getOrElse(id, IdentifierSet.empty).add(ns, v, by))
    }

  /** `src1:dblp:<key>` for a DBLP record key, when it is a valid reference. */
  private def dblpRef(source: SourceType, key: String): Vector[String] =
    if (source == SourceType.Dblp) StableIds.sourceRecord(Namespace.Dblp, key).toOption.toVector
    else Vector.empty

  /** Stable IDs citing a mention as supplier: the mention and its DBLP source records. */
  private def mentionCites(m: AuthorMention): Vector[String] =
    m.mentionId +: m.provenance.sourceRecordIds.flatMap(dblpRef(m.provenance.sourceType, _))

  /** Stable IDs citing an occurrence's record: its `sw1:` work, `am1:` mention and DBLP record. */
  private def occurrenceCites(o: ExactIdentifierOccurrence): Vector[String] =
    o.sourceWorkId.toVector ++ o.mentionId.toVector ++ dblpRef(o.source, o.sourceRecordId)

  /**
   * Distinct candidates sorted by ID; the IDs that occurred more than once with their counts; and
   * an error for every duplicated ID whose copies differ.
   */
  private def dedupe(
      candidates: Vector[MatchCandidate]
  ): (Vector[MatchCandidate], Vector[(String, Int)], Vector[String]) = {
    val sorted = sortedById(candidates, _.candidateId)
    val groups = sorted.groupBy(_.candidateId)
    val dups = sortedById(
      groups.collect { case (id, cs) if cs.size > 1 => (id, cs.size) }.toVector,
      _._1
    )
    val differing = dups.collect {
      case (id, n) if groups(id).distinct.size > 1 =>
        s"duplicate candidate $id: $n copies with different content"
    }
    // NIT-R4: of differing copies, the smallest canonical JSON is kept, whatever the input order.
    val kept = sortedById(groups.values.map(cs => smallestCanonical(cs)).toVector, _.candidateId)
    (kept, dups, differing)
  }

  /** Builds the indexes from already-read records (used by [[load]] and by tests). */
  def build(
      candidates: Vector[MatchCandidate],
      mentions: Vector[AuthorMention],
      works: Vector[WorkRecord],
      occurrences: Vector[ExactIdentifierOccurrence],
      persons: Vector[PersonRecord],
      errors: Vector[String] = Vector.empty,
      skippedDirectories: Vector[String] = Vector.empty,
      run: Option[String] = None,
      unreadRuns: Vector[String] = Vector.empty,
      blankLines: Vector[(String, Int)] = Vector.empty,
      bibliography: Bibliography = Bibliography()
  ): CuratedIndex = {
    // MINOR-8: the same mention population as `Bibliography.mentions` (author-mentions and
    // WorkRecord.authors), so an ORCID carried only on a work's author list still reaches DB-A1.
    val allMentions = mentions ++ works.flatMap(_.authors)
    val mentionEntries: Vector[Entry] = allMentions.flatMap { m =>
      val by = mentionCites(m)
      m.orcid.map(o => (m.mentionId, ExactNamespace.Orcid, o, by)).toVector ++
        m.sourceAuthorIds.collect {
          case e if e.namespace == Namespace.Orcid.key =>
            (m.mentionId, ExactNamespace.Orcid, e.id, by)
          case e if e.namespace == Namespace.OpenAlex.key && e.id.startsWith("A") =>
            (m.mentionId, ExactNamespace.OpenAlexAuthor, e.id, by)
        }
    }
    val workEntries: Vector[Entry] = works.flatMap { w =>
      StableIds.sourceWork(w.source, w.sourceRecordId).toOption.toVector.flatMap { sw =>
        val by = sw +: dblpRef(w.source, w.sourceRecordId)
        w.doi.map(d => (sw, ExactNamespace.Doi, d, by)).toVector ++
          w.arxivId.map(a => (sw, ExactNamespace.Arxiv, a, by)).toVector ++
          (if (w.source == SourceType.OpenAlex && w.sourceRecordId.startsWith("W"))
             Vector((sw, ExactNamespace.OpenAlexWork, w.sourceRecordId, by))
           else Vector.empty)
      }
    }
    val occEntries = occurrences.flatMap(o => ConflictGroups.classify(o).map(c => (o, c)))
    val occMention: Vector[Entry] = occEntries.collect {
      case (o, (ns, id)) if ns.level == EntityLevel.Researcher =>
        (id, ns, o.value, occurrenceCites(o))
    }
    val occWork: Vector[Entry] = occEntries.collect {
      case (o, (ns, id)) if ns.level == EntityLevel.Work => (id, ns, o.value, occurrenceCites(o))
    }
    val personEntries: Vector[Entry] =
      persons.map(p => (p.sourceRecordId, ExactNamespace.Orcid, p.sourceRecordId, Vector.empty))
    val (distinctCandidates, dups, dupErrors) = dedupe(candidates)
    CuratedIndex(
      candidates = distinctCandidates,
      mentionIdentifiers = merge(mentionEntries ++ occMention),
      workIdentifiers = merge(workEntries ++ occWork),
      personIdentifiers = merge(personEntries),
      occurrences = sortedById(occurrences, RecordKeys.exactIdentifier),
      errors = IdEncoding.sortedDistinct(errors ++ dupErrors),
      skippedDirectories = IdEncoding.sortedDistinct(skippedDirectories),
      run = run,
      unreadRuns = IdEncoding.sortedDistinct(unreadRuns),
      duplicateCandidates = dups,
      blankLines = sortedById(blankLines.filter(_._2 > 0), _._1),
      bibliography = bibliography
    )
  }

  /** Every directory under `base` that holds a part file, sorted. */
  private def outputDirectories(base: Path): Vector[Path] =
    if (!Files.isDirectory(base)) Vector.empty
    else
      Using.resource(Files.walk(base)) { s =>
        s.iterator()
          .asScala
          .filter(p =>
            Files.isRegularFile(p) && JsonLinesFiles.partitionOf(p.getFileName.toString).isDefined
          )
          .map(_.getParent)
          .toVector
          .distinct
          .sortBy(_.toString)
      }

  /** The label of the `run=<label>` segment of a directory path, when it has one. */
  private def runOf(dir: Path): Option[String] =
    dir.iterator().asScala.map(_.toString).toVector.reverse.collectFirst {
      case seg if seg.startsWith("run=") => seg.stripPrefix("run=")
    }

  private final case class Read[A](
      records: Vector[A],
      errors: Vector[String],
      skipped: Vector[String],
      otherRuns: Vector[String],
      blank: Vector[(String, Int)]
  )

  private def readType[A: ReadWriter: Validator](
      root: Path,
      recordType: String,
      runLabel: String
  ): Read[A] = {
    val all = outputDirectories(root.resolve(CuratedLayout.Zone).resolve(recordType))
    val dirs = all.filter(d => runOf(d).contains(runLabel))
    val otherRuns = all.flatMap(runOf).filterNot(_ == runLabel)
    val noRun = all.filter(d => runOf(d).isEmpty).map(d => s"$d (no run= segment)")
    val (complete, incomplete) =
      dirs.partition(d => Files.isRegularFile(d.resolve(JsonLinesFiles.SuccessMarker)))
    val parts = complete.flatMap { d =>
      Using
        .resource(Files.list(d))(_.iterator().asScala.toVector)
        .filter(p => JsonLinesFiles.partitionOf(p.getFileName.toString).isDefined)
        .sortBy(_.getFileName.toString)
    }
    val perFile = parts.map { file =>
      Using.resource(
        new BufferedReader(
          new InputStreamReader(
            new GZIPInputStream(Files.newInputStream(file)),
            StandardCharsets.UTF_8
          )
        )
      ) { r =>
        val lines = r.lines().iterator().asScala.zipWithIndex.toVector
        val parsed = lines
          .filter(_._1.strip().nonEmpty)
          .map { case (line, i) =>
            Json.parseValidated[A](line).left.map(es => s"$file:${i + 1}: ${es.mkString("; ")}")
          }
        (parsed, (file.toString, lines.count(_._1.strip().isEmpty)))
      }
    }
    val results = perFile.flatMap(_._1)
    Read(
      results.collect { case Right(a) => a },
      results.collect { case Left(e) => e },
      incomplete.map(_.toString) ++ noRun,
      otherRuns,
      perFile.map(_._2)
    )
  }

  /**
   * Loads one Hadoop run of a local curated root
   * (`<root>/curated/<record-type>/.../run=<label>/part-r-NNNNN.jsonl.gz`). `hadoopRun` is the run
   * ID (`run1:<uuid>`) or its label (`run-<uuid>`). Only directories whose `run=` segment is that
   * run and that hold `_SUCCESS` are read; the labels of other runs found are listed in
   * `unreadRuns`. Lines are parsed and validated with the core codecs and validators; invalid lines
   * are reported in `errors`, never dropped silently; blank lines are counted per file. A malformed
   * run is a Left.
   */
  def load(root: Path, hadoopRun: String): Either[String, CuratedIndex] = {
    val label =
      if (RunIds.isRunSnapshotLabel(hadoopRun)) Right(hadoopRun)
      else RunIds.snapshotLabel(hadoopRun)
    label.map { runLabel =>
      // Every record type is named from ReadRecordTypes (review R-ER-B2 MAJOR-1), the list the
      // runner also uses for the manifest inputs, so the two cannot drift.
      val (cT, mT, wT, oT, pT, tT, aT, maT, waT, vT, iT) = ReadRecordTypesTuple
      val c = readType[MatchCandidate](root, cT, runLabel)
      val m = readType[AuthorMention](root, mT, runLabel)
      val w = readType[WorkRecord](root, wT, runLabel)
      val o = readType[ExactIdentifierOccurrence](root, oT, runLabel)
      val p = readType[PersonRecord](root, pT, runLabel)
      val t = readType[MentionTeam](root, tT, runLabel)
      val a = readType[MentionAuthorship](root, aT, runLabel)
      val ma = readType[SourceMentionAttributes](root, maT, runLabel)
      val wa = readType[SourceWorkAttributes](root, waT, runLabel)
      val v = readType[Venue](root, vT, runLabel)
      val i = readType[Institution](root, iT, runLabel)
      val all = Vector[Read[?]](c, m, w, o, p, t, a, ma, wa, v, i)
      build(
        c.records,
        m.records,
        w.records,
        o.records,
        p.records,
        all.flatMap(_.errors),
        all.flatMap(_.skipped),
        Some(runLabel),
        all.flatMap(_.otherRuns),
        all.flatMap(_.blank),
        Bibliography.build(
          m.records,
          w.records,
          t.records,
          a.records,
          ma.records,
          wa.records,
          v.records,
          i.records
        )
      )
    }
  }
}
