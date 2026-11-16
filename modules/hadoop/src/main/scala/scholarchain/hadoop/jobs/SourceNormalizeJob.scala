package scholarchain.hadoop.jobs

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import scholarchain.core.json.Json
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.model.SourceType
import scholarchain.hadoop.common.*
import scholarchain.hadoop.source.{
  CrossrefNormalizer,
  JsonExcerpt,
  NormalizedWork,
  NotPreservedCounters,
  OpenAlexNormalizer,
  SourceReject,
  UnroutedIdentifiers
}

/**
 * MapReduce job `source-normalize`: README Phase 4 **job 2** (external source normalization) for
 * OpenAlex and Crossref works in JSON Lines (gzip accepted; `TextInputFormat` decompresses by
 * extension and does not split compressed files).
 *
 *   - Map input: `(line offset, line)`; the source of the file comes from the driver's list
 *     ([[JobKeys.InputSources]]), its snapshot from [[JobKeys.Inputs]]; an unlisted file fails the
 *     task.
 *   - Map: [[OpenAlexNormalizer]] or [[CrossrefNormalizer]]. Output key `W\t<SOURCE>\t<source
 *     record ID>` for a record with a valid key, else `R\t<input URI>\t<20-digit offset>`; value an
 *     [[Envelope]] (the work line, attributes line, unsupported-identifier lines, the re-keyed
 *     records `<record type>\t<line>`, diagnostic lines, team signature; or a reject).
 *   - Reduce: per snapshot, policy `source-duplicate-key-v1` (identical raw lines, SHA-256, merge
 *     into one record, `DUPLICATE_RECORDS` += copies - 1; otherwise every copy is rejected, valid
 *     ones with `DUPLICATE_KEY_CONFLICT`); across snapshots, policy `source-snapshot-conflict-v1`
 *     (retained copies whose work ID, year or author count differ are all rejected with
 *     `SNAPSHOT_CONFLICT`). The same rules as job 1's DBLP policies.
 *   - Outputs: `works/source=<key>/snapshot=<S>/part-*`, `unsupported-identifiers/source=<key>/
 *     snapshot=<S>/part-*` (both sorted by their record key, because the shuffle key orders
 *     `sourceRecordId` and a record's unsupported identifiers are sorted by field path),
 *     `rekey/<record type>/source=<key>/snapshot=<S>/part-*` (working output of
 *     [[SourceRekeyJob]]), `field-diagnostics/part-*`, `rejects/part-*`.
 *   - Counters: besides the shared groups, `ScholarChain.IdNotPreserved` counts the valid
 *     identifiers that no record holds, per bounded name ([[NotPreservedCounters]]), for every
 *     retained copy (review R4-MAJOR-1).
 */
object SourceNormalizeJob {
  val Name = "source-normalize"
  val DuplicatePolicy = "source-duplicate-key-v1"
  val SnapshotConflictPolicy = "source-snapshot-conflict-v1"

  /** Sources this job reads. */
  val Sources: Set[SourceType] = Set(SourceType.OpenAlex, SourceType.Crossref)

  /** Every `ScholarChain.Output` counter this job writes (review R16 S4-2). */
  val OutputCounters: Vector[String] = Vector(
    Counters.WorkRecords,
    Counters.AbstractRefs,
    Counters.UnsupportedIdentifiers,
    Counters.FieldDiagnostics,
    JobSupport.OccurrenceLines
  )

  /**
   * Every (group, name) counter this job can create, from the named lists the code writes from
   * (review R16 S4-2): the bound against Hadoop's `mapreduce.job.counters.max` (120) is its size,
   * 111 (HADOOP.md, "Job 2 counter total").
   */
  def counterNames: Vector[(String, String)] =
    Counters.Required.map(Counters.Group -> _) ++
      RejectReasons.All.map(Counters.ReasonGroup -> _) ++
      OutputCounters.map(Counters.OutputGroup -> _) ++
      Sources.toVector.map(_.wire).sorted.map(Counters.SourceGroup -> _) ++
      scholarchain.hadoop.source.SourceDiagnosticCodes.All.map(Counters.DiagnosticGroup -> _) ++
      NotPreservedCounters.all.map(Counters.IdNotPreservedGroup -> _) ++
      UnroutedIdentifiers.counterNames.map(Counters.UnroutedIdentifierGroup -> _) ++
      NonCanonicalIds.jobTwoNames.map(NonCanonicalIds.Group -> _)

  /**
   * The `field-diagnostic-v1` line of one normalizer issue of a kept record: the raw value cut at
   * `FieldDiagnostic.MaxValueChars` and the message bounded by `FieldDiagnostic.boundedMessage`
   * (review R7-NIT-6; tested in `SourceR7Suite`, R8-MINOR-5).
   */
  def diagnosticLine(
      i: scholarchain.hadoop.source.SourceIssue,
      source: SourceType,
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
        source = source.wire,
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

  /** Record types written to `rekey/` and re-sorted by [[SourceRekeyJob]]. */
  val RekeyTypes: Vector[String] = Vector(
    RecordTypes.AuthorMentions,
    RecordTypes.SourceWorkAttributes,
    RecordTypes.Venues,
    RecordTypes.Institutions,
    RecordTypes.Topics,
    // work order HP2 (D1 (c), (g))
    RecordTypes.WorkTopics,
    RecordTypes.SourceMentionAttributes
  )

  def partBase(recordType: String, source: SourceType, snapshot: String): String =
    s"$recordType/source=${source.manifestKey}/snapshot=$snapshot"

  def rekeyBase(recordType: String, source: SourceType, snapshot: String): String =
    s"rekey/${partBase(recordType, source, snapshot)}"

  /** Normalizes one line of `source`. */
  def normalize(
      source: SourceType,
      line: String,
      uri: String,
      snapshot: String,
      runId: String
  ): Either[SourceReject, NormalizedWork] = source match {
    case SourceType.OpenAlex => OpenAlexNormalizer.normalize(line, uri, snapshot, runId)
    case SourceType.Crossref => CrossrefNormalizer.normalize(line, uri, snapshot, runId)
    case other =>
      Left(SourceReject(RejectReasons.SchemaFailure, s"job 2 does not read ${other.wire}", None))
  }
}

class SourceNormalizeMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""
  private var snapshot = ""
  private var source: SourceType = SourceType.OpenAlex
  private var runId = ""

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit = {
    val conf = ctx.getConfiguration
    runId = JobKeys.runId(conf)
    uri = JobSupport.fileUri(ctx.getInputSplit, conf)
    snapshot = JobKeys
      .inputs(conf)
      .find(_.uri == uri)
      .map(_.snapshot)
      .getOrElse(throw new IllegalStateException(s"input $uri was not listed by the driver"))
    source = JobKeys
      .inputSources(conf)
      .get(uri)
      .flatMap(SourceType.fromWire)
      .filter(SourceNormalizeJob.Sources)
      .getOrElse(
        throw new IllegalStateException(s"no OpenAlex or Crossref source registered for $uri")
      )
  }

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    val line = value.toString
    // a blank line is not a record (JSON Lines); it is neither read nor counted
    if (line.strip().nonEmpty) {
      JobSupport.inc(ctx, Counters.Input)
      ctx.getCounter(Counters.SourceGroup, source.wire).increment(1)
      val (excerpt, cut) = JsonExcerpt.of(line)
      val base = Envelope(
        ok = false,
        inputUri = uri,
        locator = s"line-offset=${offset.get}",
        sortOffset = offset.get,
        source = source.wire,
        snapshot = snapshot,
        recordId = None,
        digest = Envelope.sha256(line),
        line = "",
        reasonCode = "",
        reason = "",
        excerpt = excerpt,
        excerptTruncated = cut
      )
      val env = SourceNormalizeJob.normalize(source, line, uri, snapshot, runId) match {
        case Right(n) =>
          val w = n.work
          val diagnostics = n.issues.map(i =>
            SourceNormalizeJob
              .diagnosticLine(i, source, snapshot, runId, uri, base.locator, w.sourceRecordId)
          )
          JobSupport.countNonCanonical(ctx, source, n.noncanonical)
          def tagged[A: upickle.default.ReadWriter](rt: String, xs: Vector[A]): Vector[String] =
            xs.map(x => s"$rt\t${Json.canonicalLine(x)}")
          base.copy(
            ok = true,
            recordId = Some(w.sourceRecordId),
            line = Json.canonicalLine(w),
            unsupported = n.unsupported.map(Json.canonicalLine(_)),
            occurrences = n.occurrences.map(Json.canonicalLine(_)),
            diagnostics = diagnostics,
            notPreserved = n.notPreserved,
            unrouted = n.unrouted,
            teamSignature =
              s"${w.workId}\u0000${w.year.fold("")(_.toString)}\u0000${w.authors.size}",
            rekey = tagged(RecordTypes.AuthorMentions, w.authors) ++
              tagged(RecordTypes.SourceWorkAttributes, Vector(n.attributes)) ++
              tagged(RecordTypes.Venues, n.venues) ++
              tagged(RecordTypes.Institutions, n.institutions) ++
              tagged(RecordTypes.Topics, n.topics) ++
              tagged(RecordTypes.WorkTopics, n.workTopics) ++
              tagged(RecordTypes.SourceMentionAttributes, n.mentionAttributes)
          )
        case Left(r) =>
          base.copy(recordId = r.recordId, reasonCode = r.reasonCode, reason = r.reason)
      }
      // a record with a valid key (kept or not) meets the other records of its key, as in job 1;
      // a record without one (no or a malformed key, not JSON, not an object) is keyed by location
      val validKey =
        env.recordId.filter(_ => env.ok || env.reasonCode != RejectReasons.MalformedKey)
      val key = validKey match {
        case Some(k) => ShuffleKeys.of("W", source.wire, k)
        case None => ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset.get))
      }
      ctx.write(key, Values.env(env))
    }
  }
}

class SourceNormalizeReducer extends Reducer[Text, Text, NullWritable, Text] {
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
      JobSupport.writeReject(ctx, mos, SourceNormalizeJob.Name, runId, e, code, reason)
      if (code == RejectReasons.DuplicateKeyConflict || code == RejectReasons.SnapshotConflict)
        JobSupport.inc(ctx, Counters.Conflict)
    }
    val parts = ShuffleKeys.split(key)
    if (parts.head == "R") envs.foreach(e => reject(e, e.reasonCode, e.reason))
    else {
      val source = SourceType.fromWire(parts(1)).get
      val k = parts(2)
      KeyPolicy
        .decide(
          envs,
          k,
          SourceNormalizeJob.DuplicatePolicy,
          SourceNormalizeJob.SnapshotConflictPolicy
        )
        .foreach {
          case (_, KeyPolicy.Outcome.Rejected(rs)) => rs.foreach((e, c, r) => reject(e, c, r))
          case (s, KeyPolicy.Outcome.Retained(cs)) => retain(ctx, source, s, cs)
        }
    }
  }

  private def retain(
      ctx: Reducer[Text, Text, NullWritable, Text]#Context,
      source: SourceType,
      snapshot: String,
      copies: Vector[Envelope]
  ): Unit = {
    val e = copies.head
    mos.write(
      Outputs.Works,
      NullWritable.get,
      new Text(e.line),
      s"${SourceNormalizeJob.partBase(RecordTypes.Works, source, snapshot)}/part"
    )
    JobSupport.inc(ctx, Counters.Accepted)
    JobSupport.inc(ctx, Counters.Duplicate, (copies.size - 1).toLong)
    // every ScholarChain.Output name written here is in SourceNormalizeJob.OutputCounters
    ctx.getCounter(Counters.OutputGroup, Counters.WorkRecords).increment(1)
    if (e.line.contains("\"abstractTextRef\":\""))
      ctx.getCounter(Counters.OutputGroup, Counters.AbstractRefs).increment(1)
    e.unsupported.foreach { u =>
      mos.write(
        Outputs.Unsupported,
        NullWritable.get,
        new Text(u),
        s"${SourceNormalizeJob.partBase(RecordTypes.UnsupportedIdentifiers, source, snapshot)}/part"
      )
      ctx.getCounter(Counters.OutputGroup, Counters.UnsupportedIdentifiers).increment(1)
    }
    // README job 3 input (work order HP1): the retained record's identifier occurrences
    JobSupport.writeOccurrences(ctx, mos, e, source, snapshot)
    e.rekey.foreach { r =>
      val tab = r.indexOf('\t')
      val rt = r.substring(0, tab)
      mos.write(
        Outputs.Rekey,
        NullWritable.get,
        new Text(r.substring(tab + 1)),
        s"${SourceNormalizeJob.rekeyBase(rt, source, snapshot)}/part"
      )
    }
    copies.foreach { c =>
      c.diagnostics.foreach { d =>
        mos.write(Outputs.Diagnostics, NullWritable.get, new Text(d), "field-diagnostics/part")
        ctx.getCounter(Counters.OutputGroup, Counters.FieldDiagnostics).increment(1)
        ctx
          .getCounter(Counters.DiagnosticGroup, upickle.default.read[FieldDiagnostic](d).code)
          .increment(1)
      }
      // valid identifiers left out (R4-MAJOR-1): counted for every retained copy, like its
      // diagnostics, under a bounded name
      c.notPreserved.foreach { (pattern, n) =>
        ctx
          .getCounter(Counters.IdNotPreservedGroup, NotPreservedCounters.name(source, pattern))
          .increment(n)
      }
      // backstop hits (C5): counted for every retained copy under a fixed `<SOURCE>:<kind>` name
      c.unrouted.foreach { (kind, n) =>
        ctx
          .getCounter(
            Counters.UnroutedIdentifierGroup,
            UnroutedIdentifiers.counterName(source, kind)
          )
          .increment(n)
      }
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}

/**
 * The per-key decision of job 2, the same rules as job 1's `dblp-duplicate-key-v1` and
 * `dblp-snapshot-conflict-v1` (see `DblpExtractReducer`), as a pure function: values sorted by
 * input URI and offset, one outcome per snapshot (sorted by label). No record is chosen by input
 * order.
 */
object KeyPolicy {
  enum Outcome {
    case Retained(copies: Vector[Envelope])
    case Rejected(rejects: Vector[(Envelope, String, String)])
  }

  def decide(
      envs: Vector[Envelope],
      key: String,
      duplicatePolicy: String,
      snapshotPolicy: String
  ): Vector[(String, Outcome)] = {
    val perSnapshot = envs.groupBy(_.snapshot).toVector.sortBy(_._1).map { (snapshot, es) =>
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
                s"${es.size} records share key '$key' in snapshot $snapshot and are not all " +
                  s"identical valid records (policy $duplicatePolicy)"
              )
            else (e, e.reasonCode, e.reason)
          })
      snapshot -> outcome
    }
    val retained = perSnapshot.collect { case (s, Outcome.Retained(cs)) => s -> cs }
    if (retained.map(_._2.head.teamSignature).distinct.size <= 1) perSnapshot
    else {
      val snaps = retained.map(_._1).mkString(", ")
      perSnapshot.map {
        case (s, Outcome.Retained(cs)) =>
          s -> Outcome.Rejected(cs.map { e =>
            (
              e,
              RejectReasons.SnapshotConflict,
              s"key '$key' is retained in snapshots $snaps with different work ID, year or " +
                s"author count (policy $snapshotPolicy)"
            )
          })
        case other => other
      }
    }
  }
}
