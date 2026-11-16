package scholarchain.hadoop.jobs

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import scholarchain.core.json.Json
import scholarchain.core.model.SourceType
import scholarchain.hadoop.common.*
import scholarchain.hadoop.dblp.{DblpRawRecord, DblpRecordParser, RecordStatus}

/**
 * Job 1, `dblp-extract` (README Phase 4 job 1): DBLP XML to core `WorkRecord`s (with their ordered
 * `AuthorMention`s), `SourceWorkAttributes` (P4-l), `UnsupportedIdentifier`s (invalid ORCIDs,
 * CONTRACTS.md section 5.6), `field-diagnostic-v1` lines and `reject-v1` records.
 *
 *   - Map input: `(byte offset, DblpRawRecord)` from
 *     [[scholarchain.hadoop.dblp.DblpXmlInputFormat]].
 *   - Map output: key `W\t<record key>` for every record whose `key` attribute is readable (valid
 *     or not), else `R\t<input URI>\t<20-digit offset>`; value an [[Envelope]] (`ok` with the work
 *     record's canonical line, its attributes line, its unsupported-identifier lines, its
 *     diagnostic lines and its team signature; or a reject).
 *   - Reduce (one call per key, every snapshot of the run together; values sorted by input URI and
 *     offset):
 *     1. per snapshot, the duplicate-key policy `dblp-duplicate-key-v1`: one record writes its work
 *        or reject; several records whose raw text is identical (SHA-256 of the decoded record) and
 *        valid are merged into one work (`DUPLICATE_RECORDS` += copies - 1); otherwise every record
 *        of the key is rejected, valid ones with `DUPLICATE_KEY_CONFLICT` (`CONFLICT_RECORDS`),
 *        invalid ones with their own reason. No record is chosen by input order.
 *     2. across snapshots, the policy `dblp-snapshot-conflict-v1` (review R1 MINOR-3): when the
 *        works retained in different snapshots would give different mention teams (work ID, year or
 *        author count differ), every copy in every snapshot is rejected with `SNAPSHOT_CONFLICT`
 *        (`CONFLICT_RECORDS`). So every written work gets its team in job 2.
 *   - Outputs: `works/snapshot=<label>/part-*` (lines sorted by `sourceRecordId`),
 *     `unsupported-identifiers/snapshot=<label>/part-*` (sorted by `<sourceRecordId> <fieldPath>`,
 *     the same order because DBLP keys have no character below `!`),
 *     `source-work-attributes/source=dblp/snapshot=<label>/part-*` (working output, re-sorted by
 *     `sourceWorkId` in job 2), `field-diagnostics/part-*`, `rejects/part-*`.
 */
object DblpExtractJob {
  val Name = "dblp-extract"
  val DuplicatePolicy = "dblp-duplicate-key-v1"
  val SnapshotConflictPolicy = "dblp-snapshot-conflict-v1"

  /** `ScholarChain.Links` counter names (review R16 S4-2: one named list, written from it). */
  val DoiLinks = "DOI_LINKS"
  val InvalidDoiLinks = "INVALID_DOI_LINKS"
  val ArxivLinks = "ARXIV_LINKS"
  val InvalidArxivLinks = "INVALID_ARXIV_LINKS"
  val LinkCounters: Vector[String] =
    Vector(DoiLinks, InvalidDoiLinks, ArxivLinks, InvalidArxivLinks)

  /** Every `ScholarChain.Output` counter this job writes (review R16 S4-2). */
  val OutputCounters: Vector[String] = Vector(
    Counters.WorkRecords,
    Counters.SourceWorkAttributes,
    Counters.UnsupportedIdentifiers,
    JobSupport.OccurrenceLines,
    Counters.FieldDiagnostics
  )

  /** `ScholarChain.NonCanonicalId` names this job can write (`DBLP:doi`, `DBLP:orcid`). */
  val NonCanonicalCounters: Vector[String] =
    Vector(scholarchain.core.ids.Namespace.Doi.key, scholarchain.core.ids.Namespace.Orcid.key)
      .map(NonCanonicalIds.counterName(SourceType.Dblp, _))

  /**
   * Every (group, name) counter this job can create, from the named lists the code writes from
   * (review R16 S4-2): 57, under Hadoop's `mapreduce.job.counters.max` (120).
   */
  def counterNames: Vector[(String, String)] =
    Counters.Required.map(Counters.Group -> _) ++
      RejectReasons.All.map(Counters.ReasonGroup -> _) ++
      scholarchain.hadoop.dblp.DblpRecordTypes.All.map(Counters.RecordTypeGroup -> _) ++
      LinkCounters.map(Counters.LinkGroup -> _) ++
      OutputCounters.map(Counters.OutputGroup -> _) ++
      DiagnosticCodes.All.map(Counters.DiagnosticGroup -> _) ++
      NonCanonicalCounters.map(NonCanonicalIds.Group -> _)

  /** Base path (under the job's working output) of the attributes, read by job 2. */
  def attributesBase(snapshot: String): String =
    s"source-work-attributes/source=${SourceType.Dblp.manifestKey}/snapshot=$snapshot"

  /**
   * The `field-diagnostic-v1` line of one parser issue of a kept record: the raw value cut at
   * `FieldDiagnostic.MaxValueChars` and the message bounded by `FieldDiagnostic.boundedMessage`
   * (review R7-NIT-6; tested in `SourceR7Suite`, R8-MINOR-5).
   */
  def diagnosticLine(
      i: scholarchain.hadoop.dblp.DblpFieldIssue,
      snapshot: String,
      runId: String,
      uri: String,
      locator: String,
      recordId: String
  ): String = {
    val v = i.rawValue
    val truncated = v.length > FieldDiagnostic.MaxValueChars
    Json.canonicalLine(
      FieldDiagnostic(
        format = FieldDiagnostic.Format,
        job = Name,
        source = SourceType.Dblp.wire,
        snapshot = snapshot,
        runId = runId,
        inputUri = uri,
        locator = locator,
        recordId = recordId,
        code = i.code,
        field = i.field,
        rawValue = if (truncated) v.take(FieldDiagnostic.MaxValueChars) else v,
        rawValueTruncated = truncated,
        message = FieldDiagnostic.boundedMessage(i.message)
      )
    )
  }
}

class DblpExtractMapper extends Mapper[LongWritable, DblpRawRecord, Text, Text] {
  private var parser: DblpRecordParser = null
  private var uri: String = ""
  private var snapshot: String = ""
  private var runId: String = ""

  override def setup(ctx: Mapper[LongWritable, DblpRawRecord, Text, Text]#Context): Unit = {
    val conf = ctx.getConfiguration
    parser = new DblpRecordParser
    runId = JobKeys.runId(conf)
    uri = JobSupport.fileUri(ctx.getInputSplit, conf)
    snapshot = JobKeys
      .inputs(conf)
      .find(_.uri == uri)
      .map(_.snapshot)
      .getOrElse(
        throw new IllegalStateException(
          s"no snapshot registered for input $uri; registered: ${JobKeys.inputs(conf).map(_.uri).mkString(", ")}"
        )
      )
  }

  override def map(
      offset: LongWritable,
      raw: DblpRawRecord,
      ctx: Mapper[LongWritable, DblpRawRecord, Text, Text]#Context
  ): Unit = {
    JobSupport.inc(ctx, Counters.Input)
    ctx.getCounter(Counters.RecordTypeGroup, raw.recordType).increment(1)
    val (excerpt, cut) = RejectRecord.excerptOf(raw.text)
    val digest = Envelope.sha256(s"${raw.status.code}\u0000${raw.text}")
    val locator = s"byte-offset=${offset.get}"
    val base = Envelope(
      ok = false,
      inputUri = uri,
      locator = locator,
      sortOffset = offset.get,
      source = SourceType.Dblp.wire,
      snapshot = snapshot,
      recordId = None,
      digest = digest,
      line = "",
      reasonCode = "",
      reason = "",
      excerpt = excerpt,
      excerptTruncated = cut
    )
    val result = parser
      .parse(raw.text, raw.recordType, raw.status)
      .flatMap(p => parser.toWorkRecord(p, snapshot, runId))
    val envelope = result match {
      case Right(x) =>
        val links = ctx.getCounter(Counters.LinkGroup, _: String)
        links(DblpExtractJob.DoiLinks).increment(x.stats.doiLinks.toLong)
        links(DblpExtractJob.InvalidDoiLinks).increment(x.stats.invalidDoiLinks.toLong)
        links(DblpExtractJob.ArxivLinks).increment(x.stats.arxivLinks.toLong)
        links(DblpExtractJob.InvalidArxivLinks).increment(x.stats.invalidArxiv.toLong)
        val w = x.work
        val diagnostics = x.issues.map(i =>
          DblpExtractJob.diagnosticLine(i, snapshot, runId, uri, locator, w.sourceRecordId)
        )
        JobSupport.countNonCanonical(ctx, SourceType.Dblp, x.noncanonical)
        base.copy(
          ok = true,
          recordId = Some(w.sourceRecordId),
          line = Json.canonicalLine(w),
          attributes = Json.canonicalLine(x.attributes),
          unsupported = x.unsupported.map(Json.canonicalLine(_)),
          occurrences = x.occurrences.map(Json.canonicalLine(_)),
          diagnostics = diagnostics,
          teamSignature = s"${w.workId}\u0000${w.year.fold("")(_.toString)}\u0000${w.authors.size}"
        )
      case Left(r) =>
        base.copy(
          recordId = r.recordId.orElse(
            if (raw.status == RecordStatus.Complete) None else parser.keyGuess(raw.text)
          ),
          reasonCode = r.reasonCode,
          reason = r.reason
        )
    }
    val key = envelope.recordId match {
      case Some(k) => ShuffleKeys.of("W", k)
      case None => ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset.get))
    }
    ctx.write(key, Values.env(envelope))
  }
}

class DblpExtractReducer extends Reducer[Text, Text, NullWritable, Text] {
  private var mos: MultipleOutputs[NullWritable, Text] = null
  private var runId: String = ""

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    mos = new MultipleOutputs(ctx)
    runId = JobKeys.runId(ctx.getConfiguration)
  }

  /** The outcome of one snapshot's records of one key. */
  private enum Outcome {

    /** One work is written from `copies.head`; `copies` are identical valid records. */
    case Retained(copies: Vector[Envelope])

    /** Every record is rejected with the given code and reason. */
    case Rejected(rejects: Vector[(Envelope, String, String)])
  }

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    val envs = values.asScala
      .map(v => Envelope.parse(v).fold(m => throw new IllegalStateException(m), identity))
      .toVector
      .sorted(using Envelope.ordering)
    def reject(e: Envelope, code: String, reason: String): Unit = {
      JobSupport.writeReject(ctx, mos, DblpExtractJob.Name, runId, e, code, reason)
      if (code == RejectReasons.DuplicateKeyConflict || code == RejectReasons.SnapshotConflict)
        JobSupport.inc(ctx, Counters.Conflict)
    }
    if (ShuffleKeys.split(key).head == "R") envs.foreach(e => reject(e, e.reasonCode, e.reason))
    else {
      val k = envs.head.recordId.getOrElse("")
      // 1. per snapshot: dblp-duplicate-key-v1
      val perSnapshot: Vector[(String, Outcome)] =
        envs.groupBy(_.snapshot).toVector.sortBy(_._1).map { (snapshot, es) =>
          val outcome =
            if (es.size == 1 && es.head.ok) Outcome.Retained(es)
            else if (es.size == 1)
              Outcome.Rejected(Vector((es.head, es.head.reasonCode, es.head.reason)))
            else if (es.forall(_.ok) && es.map(_.digest).distinct.size == 1) Outcome.Retained(es)
            else
              Outcome.Rejected(es.map { e =>
                if (e.ok)
                  (
                    e,
                    RejectReasons.DuplicateKeyConflict,
                    s"${es.size} records share key '$k' in snapshot $snapshot and are not all " +
                      s"identical valid records (policy ${DblpExtractJob.DuplicatePolicy})"
                  )
                else (e, e.reasonCode, e.reason)
              })
          snapshot -> outcome
        }
      // 2. across snapshots: dblp-snapshot-conflict-v1
      val retained = perSnapshot.collect { case (s, Outcome.Retained(cs)) => s -> cs }
      val signatures = retained.map(_._2.head.teamSignature).distinct
      val decided =
        if (signatures.size <= 1) perSnapshot
        else {
          val snaps = retained.map(_._1).mkString(", ")
          perSnapshot.map {
            case (s, Outcome.Retained(cs)) =>
              s -> Outcome.Rejected(cs.map { e =>
                (
                  e,
                  RejectReasons.SnapshotConflict,
                  s"key '$k' is retained in snapshots $snaps with different work ID, year or " +
                    s"author count, so their mention teams would differ " +
                    s"(policy ${DblpExtractJob.SnapshotConflictPolicy})"
                )
              })
            case other => other
          }
        }
      decided.foreach {
        case (_, Outcome.Rejected(rs)) => rs.foreach((e, c, r) => reject(e, c, r))
        case (s, Outcome.Retained(cs)) => retain(ctx, s, cs)
      }
    }
  }

  private def retain(
      ctx: Reducer[Text, Text, NullWritable, Text]#Context,
      snapshot: String,
      copies: Vector[Envelope]
  ): Unit = {
    val e = copies.head
    mos.write(Outputs.Works, NullWritable.get, new Text(e.line), s"works/snapshot=$snapshot/part")
    JobSupport.inc(ctx, Counters.Accepted)
    JobSupport.inc(ctx, Counters.Duplicate, (copies.size - 1).toLong)
    ctx.getCounter(Counters.OutputGroup, Counters.WorkRecords).increment(1)
    mos.write(
      Outputs.Attributes,
      NullWritable.get,
      new Text(e.attributes),
      s"${DblpExtractJob.attributesBase(snapshot)}/part"
    )
    // counted here too (review R3-MINOR-1(c)): job 1's working lines and job 2's curated lines are
    // compared separately
    ctx.getCounter(Counters.OutputGroup, Counters.SourceWorkAttributes).increment(1)
    e.unsupported.foreach { u =>
      mos.write(
        Outputs.Unsupported,
        NullWritable.get,
        new Text(u),
        s"unsupported-identifiers/snapshot=$snapshot/part"
      )
      ctx.getCounter(Counters.OutputGroup, Counters.UnsupportedIdentifiers).increment(1)
    }
    // README job 3 input (work order HP1): the retained record's identifier occurrences
    JobSupport.writeOccurrences(ctx, mos, e, SourceType.Dblp, snapshot)
    // every copy read is reported: each is an input record with the value left out
    copies.foreach { c =>
      c.diagnostics.foreach { d =>
        mos.write(Outputs.Diagnostics, NullWritable.get, new Text(d), "field-diagnostics/part")
        ctx.getCounter(Counters.OutputGroup, Counters.FieldDiagnostics).increment(1)
        val code = upickle.default.read[FieldDiagnostic](d).code
        ctx.getCounter(Counters.DiagnosticGroup, code).increment(1)
      }
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}
