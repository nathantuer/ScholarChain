package scholarchain.hadoop.jobs

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.layout.RecordKeys
import scholarchain.core.model.*
import scholarchain.core.validation.Validators
import scholarchain.hadoop.common.*

/**
 * MapReduce job `source-rekey` (second stage of README job 2): job 2 writes its author mentions,
 * source work attributes, venues, institutions and topics in the order of its own shuffle (by
 * source record ID); this job re-sorts each by its own record key (CONTRACTS.md section 6.1) and
 * merges the copies of one entity that several works embed.
 *
 *   - Map input: job 2's working files `rekey/<record type>/source=<key>/snapshot=<S>/part-*`; the
 *     record type of each file comes from the driver's list ([[JobKeys.RekeyInputs]]), never from
 *     path text; an unlisted file fails the task.
 *   - Map: parse and validate the line as its record type (else a `SCHEMA_FAILURE` reject naming
 *     the file and line offset); key `<record type>\t<SOURCE>\t<snapshot>\t<record key>`, value the
 *     located line.
 *   - Reduce: identical lines are one record (`DUPLICATE_RECORDS` += copies - 1); lines that differ
 *     are all rejected with `RECORD_CONFLICT` (for example one OpenAlex institution embedded with
 *     two different names). Output `<record type>/source=<key>/snapshot=<S>/part-*`.
 */
object SourceRekeyJob {
  val Name = "source-rekey"

  /** The output counter of each record type. */
  val OutputCounter: Map[String, String] = Map(
    RecordTypes.AuthorMentions -> Counters.AuthorMentions,
    RecordTypes.SourceWorkAttributes -> Counters.SourceWorkAttributes,
    RecordTypes.Venues -> Counters.Venues,
    RecordTypes.Institutions -> Counters.Institutions,
    RecordTypes.Topics -> Counters.Topics,
    RecordTypes.WorkTopics -> Counters.WorkTopics,
    RecordTypes.SourceMentionAttributes -> Counters.SourceMentionAttributes
  )

  /** Parses and validates one line of `recordType`: (source, snapshot, record key) or errors. */
  def keyOf(recordType: String, line: String): Either[String, (SourceType, String, String)] = {
    import Validators.given
    def ok[A](e: Either[Vector[?], A])(f: A => (SourceType, String, String)) =
      e.left.map(_.take(5).mkString("; ")).map(f)
    recordType match {
      case RecordTypes.AuthorMentions =>
        ok(Json.parseValidated[AuthorMention](line))(m =>
          (m.provenance.sourceType, m.provenance.snapshot, RecordKeys.authorMention(m))
        )
      case RecordTypes.SourceWorkAttributes =>
        ok(Json.parseValidated[SourceWorkAttributes](line))(a =>
          (a.source, a.provenance.snapshot, RecordKeys.sourceWorkAttributes(a))
        )
      case RecordTypes.Venues =>
        ok(Json.parseValidated[Venue](line))(v =>
          (v.provenance.sourceType, v.provenance.snapshot, RecordKeys.venue(v))
        )
      case RecordTypes.Institutions =>
        ok(Json.parseValidated[Institution](line))(i =>
          (i.provenance.sourceType, i.provenance.snapshot, RecordKeys.institution(i))
        )
      case RecordTypes.Topics =>
        ok(Json.parseValidated[Topic](line))(t =>
          (t.provenance.sourceType, t.provenance.snapshot, RecordKeys.topic(t))
        )
      // work order HP2: work-topic links (key `<sourceWorkId> <fieldPath>`) and mention attributes
      case RecordTypes.WorkTopics =>
        ok(Json.parseValidated[SourceWorkTopic](line))(t =>
          (t.source, t.provenance.snapshot, RecordKeys.sourceWorkTopic(t))
        )
      case RecordTypes.SourceMentionAttributes =>
        ok(Json.parseValidated[SourceMentionAttributes](line))(a =>
          (a.source, a.provenance.snapshot, RecordKeys.sourceMentionAttributes(a))
        )
      case other => Left(s"source-rekey does not read record type '$other'")
    }
  }
}

class SourceRekeyMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""
  private var recordType = ""

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit = {
    val conf = ctx.getConfiguration
    uri = JobSupport.fileUri(ctx.getInputSplit, conf)
    recordType = JobKeys
      .rekeyInputs(conf)
      .getOrElse(uri, throw new IllegalStateException(s"input $uri was not listed by the driver"))
  }

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    JobSupport.inc(ctx, Counters.Input)
    val line = value.toString
    SourceRekeyJob.keyOf(recordType, line) match {
      case Left(m) =>
        val e = JobSupport.lineReject(uri, offset.get, line, RejectReasons.SchemaFailure, m)
        ctx.write(ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset.get)), Values.env(e))
      case Right((source, snapshot, k)) =>
        ctx.write(
          ShuffleKeys.of(recordType, source.wire, snapshot, k),
          Values.located(uri, offset.get, line)
        )
    }
  }
}

class SourceRekeyReducer extends Reducer[Text, Text, NullWritable, Text] {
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
    val parts = ShuffleKeys.split(key)
    def reject(e: Envelope, code: String, reason: String): Unit =
      JobSupport.writeReject(ctx, mos, SourceRekeyJob.Name, runId, e, code, reason)
    if (parts.head == "R")
      values.asScala
        .map(v => Envelope.parse(v).fold(m => throw new IllegalStateException(m), identity))
        .toVector
        .sorted(using Envelope.ordering)
        .foreach(e => reject(e, e.reasonCode, e.reason))
    else {
      val Vector(rt, sourceWire, snapshot, k) = parts: @unchecked
      val ls = values.asScala.map(_.toString).toVector.sorted.map(Values.parseLocated)
      if (ls.map(_.line).distinct.size == 1) {
        val source = SourceType.fromWire(sourceWire).get
        mos.write(
          Outputs.Rekey,
          NullWritable.get,
          new Text(ls.head.line),
          s"${SourceNormalizeJob.partBase(rt, source, snapshot)}/part"
        )
        JobSupport.inc(ctx, Counters.Accepted)
        JobSupport.inc(ctx, Counters.Duplicate, (ls.size - 1).toLong)
        ctx.getCounter(Counters.OutputGroup, SourceRekeyJob.OutputCounter(rt)).increment(1)
      } else
        ls.foreach { l =>
          reject(
            JobSupport.conflictReject(l, k),
            RejectReasons.RecordConflict,
            s"$rt records with key '$k' differ (not only in where they were read)"
          )
          JobSupport.inc(ctx, Counters.Conflict)
        }
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}
