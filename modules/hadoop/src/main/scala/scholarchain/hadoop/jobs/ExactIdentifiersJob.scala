package scholarchain.hadoop.jobs

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import scholarchain.core.ids.IdEncoding
import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.layout.RecordKeys
import scholarchain.core.model.*
import scholarchain.core.validation.Validators.given
import scholarchain.hadoop.common.*
import upickle.default.ReadWriter

/**
 * One line of the hadoop-owned report `exact-identifier-group-v1` (README job 3, K1): one
 * identifier (`<namespace>:<value>`) carried by more than one source record (a duplicate group) or
 * with a conflict the job can see cheaply. A report for humans, never an input of a later stage and
 * never a match decision.
 *
 * @param records
 *   distinct (source, source record ID) pairs carrying the identifier
 * @param conflicts
 *   `WORK_ID_SHARED` (the identifier is the `RECORD_ID` or `WORK_ID` of two or more records of one
 *   source snapshot) and/or `AUTHOR_ID_REPEATED` (one author ID at two or more positions of one
 *   work)
 * @param recordIds
 *   `<SOURCE>:<sourceRecordId>` of at most [[ExactIdentifiersJob.ListedRecords]] records, sorted
 */
final case class ExactIdentifierGroup(
    format: String,
    key: String,
    namespace: String,
    records: Long,
    occurrences: Long,
    sources: Vector[String],
    relations: Vector[String],
    conflicts: Vector[String],
    recordIds: Vector[String],
    recordIdsTruncated: Boolean,
    recordsCapped: Boolean = false
) derives ReadWriter

/**
 * The bounded per-identifier state of one job 3 reduce call (R15b MINOR-2). It tracks at most `cap`
 * distinct (source, source record) pairs; an occurrence of a further record is not tracked ([[add]]
 * returns false) and sets [[capped]]. Conflict detection is exact over the tracked records:
 * `WORK_ID_SHARED` keeps at most two holders per (source, snapshot), `AUTHOR_ID_REPEATED` at most
 * two positions per tracked record, which is all either check needs. Memory is O(cap).
 *
 * A tracked record is `<SOURCE>:<sourceRecordId>` without the snapshot (review R16 S3-NIT-3): the
 * same record read from two snapshots of one run counts once in `records` and `recordIds`, while
 * `WORK_ID_SHARED` is still decided per (source, snapshot) and `AUTHOR_ID_REPEATED` per (record,
 * snapshot). `recordIdsTruncated` compares `records` with [[ExactIdentifiersJob.ListedRecords]]
 * (20): with a configured tracking cap at or below 20 it stays false even when the record count was
 * capped, so `recordsCapped` is the flag to read for that case (review R16 S3-NIT-4).
 */
final class IdentifierGroupTracker(cap: Int) {
  require(cap >= 2, s"cap must be at least 2, got $cap")
  private val recordSet = mutable.TreeSet.empty[String](using
    Ordering.fromLessThan[String]((a, b) => IdEncoding.compareUtf8(a, b) < 0)
  )
  val sources: mutable.TreeSet[String] = mutable.TreeSet.empty[String]
  val relations: mutable.TreeSet[String] = mutable.TreeSet.empty[String]
  private val workHolders = mutable.Map.empty[(String, String), mutable.Set[String]]
  private val authorPositions = mutable.Map.empty[(String, String), mutable.Set[Int]]
  private var isCapped = false

  /** Tracks `o`; false when its record is beyond the cap (the occurrence is then not tracked). */
  def add(o: ExactIdentifierOccurrence): Boolean = {
    val rec = s"${o.source.wire}:${o.sourceRecordId}"
    // sources and relations are bounded by their enumerations, so they are kept for every line
    sources += o.source.wire
    relations += o.relation.wire
    if (!recordSet.contains(rec) && recordSet.size >= cap) {
      isCapped = true
      false
    } else {
      recordSet += rec
      o.relation match {
        case IdentifierRelation.RecordId | IdentifierRelation.WorkId =>
          val hs =
            workHolders.getOrElseUpdate((o.source.wire, o.provenance.snapshot), mutable.Set.empty)
          if (hs.size < 2) hs += o.sourceRecordId
        case IdentifierRelation.AuthorId =>
          val ps = authorPositions.getOrElseUpdate((rec, o.provenance.snapshot), mutable.Set.empty)
          if (ps.size < 2) ps += o.position.getOrElse(0)
        case _ => ()
      }
      true
    }
  }

  def capped: Boolean = isCapped

  /** Distinct tracked records (the cap when [[capped]]). */
  def records: Int = recordSet.size

  /** Tracked record IDs `<SOURCE>:<sourceRecordId>`, sorted byte-wise UTF-8. */
  def recordIds: Vector[String] = recordSet.toVector

  def conflicts: Vector[String] =
    (if (workHolders.values.exists(_.size > 1)) Vector(ExactIdentifiersJob.WorkIdShared)
     else Vector.empty) ++
      (if (authorPositions.values.exists(_.size > 1)) Vector(ExactIdentifiersJob.AuthorIdRepeated)
       else Vector.empty)
}

/**
 * MapReduce job `exact-identifiers`: README Phase 4 **job 3** (work order HP1; CONTRACTS.md section
 * 5.8 with K1, section 6.1).
 *
 *   - Input: the working occurrence lines of `dblp-extract`, `source-normalize` and
 *     `orcid-normalize` (`occurrences/source=<k>/snapshot=<S>/`), written by their reducers for the
 *     retained records only, so they describe exactly the curated works, mentions and person
 *     records of the run, each with its exact source field path.
 *   - Map: each line is parsed and validated by core (`SCHEMA_FAILURE` reject otherwise). Key
 *     `<namespace>:<value>\t<SOURCE> <snapshot> <sourceRecordId> <fieldPath>`, value the located
 *     canonical line. Partition and grouping by the part before the tab
 *     ([[GroupPrefixPartitioner]], [[GroupPrefixComparator]]), so every occurrence of one
 *     identifier, of every source and snapshot, reaches one reduce call, sorted by the rest of the
 *     key.
 *   - Reduce: writes each occurrence to `exact-identifiers/source=<k>/snapshot=<S>/part` (identical
 *     copies of one file key merge, `DUPLICATE_RECORDS`; differing copies are all rejected,
 *     `RECORD_CONFLICT`). Because the partition depends only on `<namespace>:<value>`, every
 *     occurrence of one identifier in one output directory is in one part file, and the lines are
 *     sorted by the file key (`RecordKeys.exactIdentifier`: tab and space sort below every
 *     character a key part can hold).
 *   - K1: no group or conflict record. Counters (group [[Group]]) and two report outputs: the
 *     largest duplicate groups (at most [[TopGroups]] per reduce task) and the conflict groups (at
 *     most [[MaxConflictLines]] per reduce task, in key order; `CONFLICT_KEYS` counts them all,
 *     `CONFLICT_REPORT_OMITTED` the ones not listed). Per-identifier memory is bounded by
 *     [[MaxTrackedRecords]] ([[IdentifierGroupTracker]]).
 */
object ExactIdentifiersJob {
  val Name = "exact-identifiers"
  val ReportFormat = "exact-identifier-group-v1"
  val Group = "ScholarChain.ExactIdentifiers"

  val Occurrences = "OCCURRENCES"
  val Keys = "KEYS"
  val DuplicateKeys = "DUPLICATE_KEYS"
  val CrossSourceKeys = "CROSS_SOURCE_KEYS"
  val ConflictKeys = "CONFLICT_KEYS"
  val WorkIdConflictKeys = "WORK_ID_CONFLICT_KEYS"
  val AuthorIdConflictKeys = "AUTHOR_ID_CONFLICT_KEYS"

  val WorkIdShared = "WORK_ID_SHARED"
  val AuthorIdRepeated = "AUTHOR_ID_REPEATED"

  /** Largest duplicate groups listed per reduce task. */
  val TopGroups = 50

  /** Record IDs listed per report line. */
  val ListedRecords = 20

  /** Key-level counters of the memory and report bounds (R15b MINOR-2, MINOR-3). */
  val TrackingCappedKeys = "TRACKING_CAPPED_KEYS"
  val UntrackedOccurrences = "UNTRACKED_OCCURRENCES"
  val ConflictReportOmitted = "CONFLICT_REPORT_OMITTED"

  /**
   * Distinct (source, source record) pairs one reduce call tracks per identifier (R15b MINOR-2).
   * Beyond the cap, occurrences are still written and counted, but their records are not tracked:
   * `records` stops at the cap, `recordsCapped` is set, and the conflict checks cover the tracked
   * records only. Memory per call is O(cap): at most the cap record IDs, two holders per (source,
   * snapshot) and two positions per tracked record.
   */
  val MaxTrackedRecords = 10000
  val MaxTrackedRecordsKey = "scholarchain.hadoop.exact-identifiers.max-tracked-records"

  /** Lines of the `exact-identifier-conflicts` report per reduce task (R15b MINOR-3). */
  val MaxConflictLines = 1000
  val MaxConflictLinesKey = "scholarchain.hadoop.exact-identifiers.max-conflict-lines"

  /** A configured bound, refused below `min` (a wrong setting fails the task, never hides data). */
  def atLeast(key: String, v: Int, min: Int): Int = {
    require(v >= min, s"$key must be at least $min, got $v")
    v
  }

  def namespaceCounter(ns: String): String = s"NS:$ns"
  def relationCounter(ns: String, r: IdentifierRelation): String = s"$ns:${r.wire}"

  def partBase(source: SourceType, snapshot: String): String =
    s"${RecordTypes.ExactIdentifiers}/source=${source.manifestKey}/snapshot=$snapshot"

  /** The shuffle key of one occurrence. */
  def shuffleKey(o: ExactIdentifierOccurrence): String =
    s"${RecordKeys.exactIdentifierPartition(o)}\t${o.source.wire} ${o.provenance.snapshot} " +
      s"${o.sourceRecordId} ${o.fieldPath}"

  /** Report order: more records first, then the key (byte-wise UTF-8). */
  val groupOrdering: Ordering[ExactIdentifierGroup] = (a, b) =>
    if (a.records != b.records) java.lang.Long.compare(b.records, a.records)
    else IdEncoding.compareUtf8(a.key, b.key)
}

class ExactIdentifiersMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    uri = JobSupport.fileUri(ctx.getInputSplit, ctx.getConfiguration)

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    val line = value.toString
    if (line.strip().nonEmpty) {
      JobSupport.inc(ctx, Counters.Input)
      Json.parseValidated[ExactIdentifierOccurrence](line) match {
        case Right(o) =>
          ctx.write(
            new Text(ExactIdentifiersJob.shuffleKey(o)),
            Values.located(uri, offset.get, Json.canonicalLine(o))
          )
        case Left(errs) =>
          val e = JobSupport.lineReject(
            uri,
            offset.get,
            line,
            RejectReasons.SchemaFailure,
            errs.take(5).mkString("; ")
          )
          ctx.write(ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset.get)), Values.env(e))
      }
    }
  }
}

class ExactIdentifiersReducer extends Reducer[Text, Text, NullWritable, Text] {
  import ExactIdentifiersJob as X

  private var mos: MultipleOutputs[NullWritable, Text] = null
  private var runId = ""
  private var top = Vector.empty[ExactIdentifierGroup]
  private var maxTracked = X.MaxTrackedRecords
  private var maxConflictLines = X.MaxConflictLines
  private var conflictLines = 0

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    mos = new MultipleOutputs(ctx)
    val conf = ctx.getConfiguration
    runId = JobKeys.runId(conf)
    maxTracked = X.atLeast(
      X.MaxTrackedRecordsKey,
      conf.getInt(X.MaxTrackedRecordsKey, X.MaxTrackedRecords),
      2
    )
    maxConflictLines = X.atLeast(
      X.MaxConflictLinesKey,
      conf.getInt(X.MaxConflictLinesKey, X.MaxConflictLines),
      0
    )
  }

  private def counter(ctx: Reducer[Text, Text, NullWritable, Text]#Context, name: String) =
    ctx.getCounter(X.Group, name)

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    val k = key.toString
    if (k.startsWith("R\t")) {
      values.asScala.foreach { v =>
        val e = Envelope.parse(v).fold(m => throw new IllegalStateException(m), identity)
        JobSupport.writeReject(ctx, mos, X.Name, runId, e, e.reasonCode, e.reason)
      }
    } else {
      val group = k.substring(0, k.indexOf('\t'))
      val t = new IdentifierGroupTracker(maxTracked)
      var occurrences = 0L
      var namespace = ""
      // copies of one file key are consecutive (secondary sort); decided together
      var pendingKey: String = null
      val pending = Vector.newBuilder[Values.Loc]
      def flush(): Unit = if (pendingKey != null) {
        val copies = pending.result().sortBy(l => (l.uri, l.offset))
        pending.clear()
        if (copies.map(_.line).distinct.size == 1) {
          write(ctx, copies.head.line)
          JobSupport.inc(ctx, Counters.Duplicate, (copies.size - 1).toLong)
        } else
          copies.foreach { l =>
            val o = upickle.default.read[ExactIdentifierOccurrence](l.line)
            val e = JobSupport.conflictReject(l, o.sourceRecordId)
            JobSupport.writeReject(
              ctx,
              mos,
              X.Name,
              runId,
              e,
              RejectReasons.RecordConflict,
              s"${copies.size} differing occurrence lines share the file key " +
                s"'${RecordKeys.exactIdentifier(o)}' in snapshot ${o.provenance.snapshot}"
            )
            JobSupport.inc(ctx, Counters.Conflict)
          }
        pendingKey = null
      }
      def write(c: Reducer[Text, Text, NullWritable, Text]#Context, line: String): Unit = {
        val o = upickle.default.read[ExactIdentifierOccurrence](line)
        mos.write(
          Outputs.ExactIds,
          NullWritable.get,
          new Text(line),
          s"${X.partBase(o.source, o.provenance.snapshot)}/part"
        )
        JobSupport.inc(c, Counters.Accepted)
        counter(c, X.Occurrences).increment(1)
        counter(c, X.namespaceCounter(o.namespace)).increment(1)
        counter(c, X.relationCounter(o.namespace, o.relation)).increment(1)
        occurrences += 1
        namespace = o.namespace
        if (!t.add(o)) counter(c, X.UntrackedOccurrences).increment(1)
      }
      values.asScala.foreach { v =>
        // Hadoop sets `key` to the full shuffle key of the current value (secondary sort), which is
        // unique per (source, snapshot, file key)
        val full = key.toString
        if (pendingKey != null && pendingKey != full) flush()
        pendingKey = full
        pending += Values.parseLocated(v.toString)
      }
      flush()
      if (occurrences > 0) {
        counter(ctx, X.Keys).increment(1)
        if (t.capped) counter(ctx, X.TrackingCappedKeys).increment(1)
        if (t.records > 1) counter(ctx, X.DuplicateKeys).increment(1)
        if (t.sources.size > 1) counter(ctx, X.CrossSourceKeys).increment(1)
        val conflicts = t.conflicts
        if (conflicts.contains(X.WorkIdShared)) counter(ctx, X.WorkIdConflictKeys).increment(1)
        if (conflicts.contains(X.AuthorIdRepeated))
          counter(ctx, X.AuthorIdConflictKeys).increment(1)
        if (t.records > 1 || conflicts.nonEmpty) {
          val g = ExactIdentifierGroup(
            format = X.ReportFormat,
            key = group,
            namespace = namespace,
            records = t.records.toLong,
            occurrences = occurrences,
            sources = t.sources.toVector,
            relations = t.relations.toVector,
            conflicts = conflicts,
            recordIds = t.recordIds.take(X.ListedRecords),
            recordIdsTruncated = t.records > X.ListedRecords,
            recordsCapped = t.capped
          )
          if (conflicts.nonEmpty) {
            counter(ctx, X.ConflictKeys).increment(1)
            if (conflictLines < maxConflictLines) {
              conflictLines += 1
              mos.write(
                Outputs.IdConflicts,
                NullWritable.get,
                new Text(Json.canonicalLine(g)),
                "exact-identifier-conflicts/part"
              )
            } else counter(ctx, X.ConflictReportOmitted).increment(1)
          }
          if (t.records > 1) {
            top = top :+ g
            if (top.size > 2 * X.TopGroups)
              top = top.sorted(using X.groupOrdering).take(X.TopGroups)
          }
        }
      }
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    top.sorted(using X.groupOrdering).take(X.TopGroups).foreach { g =>
      mos.write(
        Outputs.LargestIdGroups,
        NullWritable.get,
        new Text(Json.canonicalLine(g)),
        "exact-identifier-groups/part"
      )
    }
    mos.close()
  }
}
