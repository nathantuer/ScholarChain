package scholarchain.hadoop.jobs

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.model.SourceType
import scholarchain.hadoop.common.*
import scholarchain.hadoop.dblp.DblpRawRecord
import scholarchain.hadoop.orcid.OrcidNormalizer

/**
 * MapReduce job `orcid-normalize`: README Phase 4 **job 2 for ORCID** (work order HP1). ORCID
 * record summary XML ([[scholarchain.hadoop.orcid.OrcidXmlInputFormat]]) to core `PersonRecord`s
 * (`source = ORCID`), `UnsupportedIdentifier`s (organization IDs, unsupported external-id types,
 * invalid values) and the working identifier occurrences that README job 3 reads.
 *
 *   - Map input: `(record start byte offset, raw record)`; snapshot from the driver's list.
 *   - Map: [[OrcidNormalizer]]. Key `W\tORCID\t<iD>` for a record whose iD is valid (kept or
 *     rejected later), else `R\t<input URI>\t<20-digit offset>`; value an [[Envelope]].
 *   - Reduce: per snapshot the duplicate policy `source-duplicate-key-v1` ([[KeyPolicy]]):
 *     identical valid records merge (`DUPLICATE_RECORDS`), otherwise every copy is rejected, valid
 *     ones with `DUPLICATE_KEY_CONFLICT`. Person records have no team, so the snapshot-conflict
 *     rule never applies (each snapshot writes its own directory).
 *   - Outputs: `person-records/source=orcid/snapshot=<S>/part-*` (sorted by iD),
 *     `unsupported-identifiers/source=orcid/snapshot=<S>/part-*` (sorted by `<iD> <fieldPath>`),
 *     `occurrences/source=orcid/snapshot=<S>/part-*` (working), `rejects/part-*`.
 *   - Counters: the shared groups; `ScholarChain.Output` / `PERSON_RECORDS`,
 *     `UNSUPPORTED_IDENTIFIERS`, `IDENTIFIER_OCCURRENCE_LINES`; `ScholarChain.NonCanonicalId` /
 *     `ORCID:<namespace>`; `ScholarChain.Orcid` / `CLAIMED_IDS_WITHOUT_RELATIONSHIP`,
 *     `SPLITS_WITHOUT_RECORDS`, `FILES_WITHOUT_RECORDS` (R16 S1-1).
 *   - Map keys: `RECORD_PATH_MISMATCH` and every reject without a trusted iD are keyed by location
 *     ([[IdKeyedRejects]], R16 S1-3b).
 */
object OrcidNormalizeJob {
  val Name = "orcid-normalize"
  val PersonRecords = "PERSON_RECORDS"
  val Group = "ScholarChain.Orcid"
  val WithoutRelationship = "CLAIMED_IDS_WITHOUT_RELATIONSHIP"

  /** Map splits that held no `record:record` start (review R16 S1-1). */
  val SplitsWithoutRecords = "SPLITS_WITHOUT_RECORDS"

  /** Input files read as one split that held no `record:record` start (review R16 S1-1). */
  val FilesWithoutRecords = "FILES_WITHOUT_RECORDS"

  /**
   * Reject codes whose record still meets the other records of its iD in the reducer (key
   * `W\tORCID\t<iD>`). Every other reject, `RECORD_PATH_MISMATCH` included (review R16 S1-3b), is
   * keyed by its file location (`R\t<input URI>\t<offset>`) and written as it is.
   */
  val IdKeyedRejects: Set[String] = Set(
    RejectReasons.MalformedDoi,
    OrcidNormalizer.NameNotPublic,
    RejectReasons.SchemaFailure
  )

  def partBase(recordType: String, snapshot: String): String =
    s"$recordType/source=${SourceType.Orcid.manifestKey}/snapshot=$snapshot"
}

class OrcidNormalizeMapper extends Mapper[LongWritable, DblpRawRecord, Text, Text] {
  private var uri = ""
  private var snapshot = ""
  private var runId = ""
  private var records = 0L
  private var wholeFile = false

  override def setup(ctx: Mapper[LongWritable, DblpRawRecord, Text, Text]#Context): Unit = {
    val conf = ctx.getConfiguration
    runId = JobKeys.runId(conf)
    uri = JobSupport.fileUri(ctx.getInputSplit, conf)
    val split = ctx.getInputSplit.asInstanceOf[org.apache.hadoop.mapreduce.lib.input.FileSplit]
    val length = split.getPath.getFileSystem(conf).getFileStatus(split.getPath).getLen
    wholeFile = split.getStart == 0L && split.getLength >= length
    snapshot = JobKeys
      .inputs(conf)
      .find(_.uri == uri)
      .map(_.snapshot)
      .getOrElse(throw new IllegalStateException(s"input $uri was not listed by the driver"))
  }

  override def map(
      offset: LongWritable,
      raw: DblpRawRecord,
      ctx: Mapper[LongWritable, DblpRawRecord, Text, Text]#Context
  ): Unit = {
    records += 1
    JobSupport.inc(ctx, Counters.Input)
    ctx.getCounter(Counters.SourceGroup, SourceType.Orcid.wire).increment(1)
    // names and other free text masked (human decision HP1-2)
    val (excerpt, cut) = OrcidNormalizer.maskedExcerpt(raw.text)
    val base = Envelope(
      ok = false,
      inputUri = uri,
      locator = s"byte-offset=${offset.get}",
      sortOffset = offset.get,
      source = SourceType.Orcid.wire,
      snapshot = snapshot,
      recordId = None,
      digest = Envelope.sha256(s"${raw.status.code}\u0000${raw.text}"),
      line = "",
      reasonCode = "",
      reason = "",
      excerpt = excerpt,
      excerptTruncated = cut
    )
    val env = OrcidNormalizer.normalize(raw.text, raw.status, snapshot, runId) match {
      case Right(n) =>
        JobSupport.countNonCanonical(ctx, SourceType.Orcid, n.noncanonical)
        if (n.withoutRelationship > 0)
          ctx
            .getCounter(OrcidNormalizeJob.Group, OrcidNormalizeJob.WithoutRelationship)
            .increment(n.withoutRelationship.toLong)
        base.copy(
          ok = true,
          recordId = Some(n.person.sourceRecordId),
          line = Json.canonicalLine(n.person),
          unsupported = n.unsupported.map(Json.canonicalLine(_)),
          occurrences = n.occurrences.map(Json.canonicalLine(_))
        )
      case Left(r) => base.copy(recordId = r.recordId, reasonCode = r.reasonCode, reason = r.reason)
    }
    // a record with a valid iD meets the other records of its iD; others are keyed by location.
    // RECORD_PATH_MISMATCH is keyed by location (review R16 S1-3b): the iD in `common:path` of a
    // corrupt record is not trusted, so such a reject can never knock out the valid record of that
    // iD. MALFORMED_DOI, NAME_NOT_PUBLIC and SCHEMA_FAILURE keep the iD key: a real second copy of
    // one iD stays a duplicate conflict (`source-duplicate-key-v1`).
    val validKey =
      env.recordId.filter(_ => env.ok || OrcidNormalizeJob.IdKeyedRejects.contains(env.reasonCode))
    val key = validKey match {
      case Some(k) => ShuffleKeys.of("W", SourceType.Orcid.wire, k)
      case None => ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset.get))
    }
    ctx.write(key, Values.env(env))
  }

  /**
   * Review R16 S1-1: the scanner matches the literal `<record:record`, so a file whose records use
   * another prefix or a default namespace yields no record at all. Such input is counted, never
   * silent: `SPLITS_WITHOUT_RECORDS` for every split that held no record start, and
   * `FILES_WITHOUT_RECORDS` when that split was the whole file (an ORCID summary file is small and
   * is read as one split).
   */
  override def cleanup(ctx: Mapper[LongWritable, DblpRawRecord, Text, Text]#Context): Unit =
    if (records == 0L) {
      ctx.getCounter(OrcidNormalizeJob.Group, OrcidNormalizeJob.SplitsWithoutRecords).increment(1)
      if (wholeFile)
        ctx.getCounter(OrcidNormalizeJob.Group, OrcidNormalizeJob.FilesWithoutRecords).increment(1)
    }
}

class OrcidNormalizeReducer extends Reducer[Text, Text, NullWritable, Text] {
  private var mos: MultipleOutputs[NullWritable, Text] = null
  private var runId = ""

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    mos = new MultipleOutputs(ctx)
    runId = JobKeys.runId(ctx.getConfiguration)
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
      JobSupport.writeReject(ctx, mos, OrcidNormalizeJob.Name, runId, e, code, reason)
      if (code == RejectReasons.DuplicateKeyConflict) JobSupport.inc(ctx, Counters.Conflict)
    }
    val parts = ShuffleKeys.split(key)
    if (parts.head == "R") envs.foreach(e => reject(e, e.reasonCode, e.reason))
    else
      KeyPolicy
        .decide(
          envs,
          parts(2),
          SourceNormalizeJob.DuplicatePolicy,
          SourceNormalizeJob.SnapshotConflictPolicy
        )
        .foreach {
          case (_, KeyPolicy.Outcome.Rejected(rs)) => rs.foreach((e, c, r) => reject(e, c, r))
          case (s, KeyPolicy.Outcome.Retained(cs)) => retain(ctx, s, cs)
        }
  }

  private def retain(
      ctx: Reducer[Text, Text, NullWritable, Text]#Context,
      snapshot: String,
      copies: Vector[Envelope]
  ): Unit = {
    val e = copies.head
    mos.write(
      Outputs.Persons,
      NullWritable.get,
      new Text(e.line),
      s"${OrcidNormalizeJob.partBase(RecordTypes.PersonRecords, snapshot)}/part"
    )
    JobSupport.inc(ctx, Counters.Accepted)
    JobSupport.inc(ctx, Counters.Duplicate, (copies.size - 1).toLong)
    ctx.getCounter(Counters.OutputGroup, OrcidNormalizeJob.PersonRecords).increment(1)
    e.unsupported.foreach { u =>
      mos.write(
        Outputs.Unsupported,
        NullWritable.get,
        new Text(u),
        s"${OrcidNormalizeJob.partBase(RecordTypes.UnsupportedIdentifiers, snapshot)}/part"
      )
      ctx.getCounter(Counters.OutputGroup, Counters.UnsupportedIdentifiers).increment(1)
    }
    JobSupport.writeOccurrences(ctx, mos, e, SourceType.Orcid, snapshot)
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}
