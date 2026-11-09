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
 * `AuthorMention`s) and `reject-v1` records.
 *
 *   - Map input: `(byte offset, DblpRawRecord)` from
 *     [[scholarchain.hadoop.dblp.DblpXmlInputFormat]].
 *   - Map output: key `W\t<snapshot>\t<record key>` for every record whose `key` attribute is
 *     readable (valid or not), else `R\t<input URI>\t<20-digit offset>`; value an [[Envelope]]
 *     (`ok` with the work record's canonical line, or a reject).
 *   - Reduce (one call per key, values sorted by input URI and offset): the duplicate-key policy
 *     `dblp-duplicate-key-v1`: one record writes its work or reject; several records whose raw text
 *     is identical (SHA-256 of the decoded record) and valid are merged into one work
 *     (`DUPLICATE_RECORDS` += copies - 1); otherwise every record of the key is rejected, valid
 *     ones with `DUPLICATE_KEY_CONFLICT` (`CONFLICT_RECORDS`), invalid ones with their own reason.
 *     No record is chosen by input order.
 *   - Outputs: `works/snapshot=<label>/part-r-NNNNN.jsonl.gz` (lines sorted by `sourceRecordId`
 *     within a snapshot), `rejects/part-r-NNNNN.jsonl.gz`.
 */
object DblpExtractJob {
  val Name = "dblp-extract"
  val DuplicatePolicy = "dblp-duplicate-key-v1"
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
    val base = Envelope(
      ok = false,
      inputUri = uri,
      locator = s"byte-offset=${offset.get}",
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
      case Right((work, stats)) =>
        val links = ctx.getCounter(Counters.LinkGroup, _: String)
        links("DOI_LINKS").increment(stats.doiLinks.toLong)
        links("INVALID_DOI_LINKS").increment(stats.invalidDoiLinks.toLong)
        links("ARXIV_LINKS").increment(stats.arxivLinks.toLong)
        links("INVALID_ARXIV_LINKS").increment(stats.invalidArxiv.toLong)
        base.copy(ok = true, recordId = Some(work.sourceRecordId), line = Json.canonicalLine(work))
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
      case Some(k) => ShuffleKeys.of("W", snapshot, k)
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

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    val envs = values.asScala
      .map(v => Envelope.parse(v).fold(m => throw new IllegalStateException(m), identity))
      .toVector
      .sorted(using Envelope.ordering)
    def reject(e: Envelope, code: String, reason: String): Unit =
      JobSupport.writeReject(ctx, mos, DblpExtractJob.Name, runId, e, code, reason)
    def work(e: Envelope): Unit = {
      mos.write(
        Outputs.Works,
        NullWritable.get,
        new Text(e.line),
        s"works/snapshot=${e.snapshot}/part"
      )
      JobSupport.inc(ctx, Counters.Accepted)
      ctx.getCounter(Counters.OutputGroup, Counters.WorkRecords).increment(1)
    }
    if (envs.size == 1) {
      val e = envs.head
      if (e.ok) work(e) else reject(e, e.reasonCode, e.reason)
    } else if (envs.forall(_.ok) && envs.map(_.digest).distinct.size == 1) {
      work(envs.head)
      JobSupport.inc(ctx, Counters.Duplicate, (envs.size - 1).toLong)
    } else {
      val k = envs.head.recordId.getOrElse("")
      envs.foreach { e =>
        if (e.ok) {
          reject(
            e,
            RejectReasons.DuplicateKeyConflict,
            s"${envs.size} records share key '$k' in snapshot ${e.snapshot} and are not all " +
              s"identical valid records ($DblpExtractJobPolicyNote)"
          )
          JobSupport.inc(ctx, Counters.Conflict)
        } else reject(e, e.reasonCode, e.reason)
      }
    }
  }

  private val DblpExtractJobPolicyNote = s"policy ${DblpExtractJob.DuplicatePolicy}"

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}
