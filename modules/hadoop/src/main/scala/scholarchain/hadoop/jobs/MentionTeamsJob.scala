package scholarchain.hadoop.jobs

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.*
import upickle.default.ReadWriter

/** One line of the oversize-team report (`oversize-team-v1`, hadoop-owned report format). */
final case class OversizeTeamReport(
    format: String,
    runId: String,
    sourceWorkId: String,
    workId: String,
    source: String,
    sourceRecordId: String,
    teamSize: Int,
    pairCount: Long,
    threshold: Int
) derives ReadWriter

object OversizeTeamReport {

  /** Team size descending, then source and source work ID in byte order (deterministic). */
  val ordering: Ordering[OversizeTeamReport] = (a: OversizeTeamReport, b: OversizeTeamReport) =>
    if (a.teamSize != b.teamSize) Integer.compare(b.teamSize, a.teamSize)
    else if (a.source != b.source) scholarchain.core.ids.IdEncoding.compareUtf8(a.source, b.source)
    else scholarchain.core.ids.IdEncoding.compareUtf8(a.sourceWorkId, b.sourceWorkId)

  /**
   * The total number of `xs` and the `k` largest by [[ordering]]; at most `4k` held at once
   * (trimmed on reaching `4k`, work order HX5, R21 M3-NIT-2).
   */
  def countAndTop(xs: Iterator[OversizeTeamReport], k: Int): (Long, Vector[OversizeTeamReport]) = {
    require(k >= 1, s"k must be at least 1, got $k")
    val held = scala.collection.mutable.ArrayBuffer.empty[OversizeTeamReport]
    var n = 0L
    xs.foreach { x =>
      n += 1
      held += x
      if (held.size >= 4 * k) {
        val keep = held.sorted(using ordering).take(k)
        held.clear()
        held ++= keep
      }
    }
    (n, held.sorted(using ordering).take(k).toVector)
  }
}

/** The largest team one reducer wrote (`team-stats-v1`, hadoop-owned report format). */
final case class TeamStats(
    format: String,
    maxTeamSize: Int,
    sourceWorkId: String,
    workId: String,
    sourceRecordId: String,
    pairCount: Long,
    teams: Long
) derives ReadWriter

/**
 * The largest team of one dataset source that one reducer wrote, and that source's team count
 * (`source-team-stats-v1`, hadoop-owned report format; work order HP2). The driver reduces the
 * lines to one per source (largest team size, ties by `sourceWorkId`; teams summed).
 */
final case class SourceTeamStats(
    format: String,
    source: String,
    maxTeamSize: Int,
    sourceWorkId: String,
    workId: String,
    sourceRecordId: String,
    pairCount: Long,
    teams: Long
) derives ReadWriter

object SourceTeamStats {

  /** One line per source: the largest team (ties by `sourceWorkId`), teams summed; by source. */
  def reduce(xs: Vector[SourceTeamStats]): Vector[SourceTeamStats] =
    xs.groupBy(_.source)
      .toVector
      .sortBy(_._1)
      .map { (_, ss) =>
        ss.sortWith((a, b) =>
          a.maxTeamSize > b.maxTeamSize ||
            (a.maxTeamSize == b.maxTeamSize &&
              IdEncoding.compareUtf8(a.sourceWorkId, b.sourceWorkId) < 0)
        ).head
          .copy(teams = ss.map(_.teams).sum)
      }
}

/**
 * MapReduce job 2, `mention-teams` (README Phase 4 job 6, first stage, and the author-mention and
 * source-work-attribute files of job 1). Input: job 1's curated `works` files and job 1's working
 * output `source-work-attributes/source=dblp/snapshot=<label>/`. The driver lists the attribute
 * files under [[JobKeys.AttributeInputs]]; a split whose file is on that list is read as
 * attributes, any other as works (review R2-NIT-3: no path-segment match).
 *
 *   - Map: each works line is parsed and validated as a core `WorkRecord`, each attributes line as
 *     a `SourceWorkAttributes` (else a `SCHEMA_FAILURE` reject naming the input file, its line
 *     offset, and the source and snapshot of its path). Emits `T\t<sw1>` → the work line (the
 *     shuffle keyed by work), for each author `M\t<snapshot>\t<am1>` → the `AuthorMention` line,
 *     and `S\t<snapshot>\t<sw1>` → the attributes line. Values keep their input URI and offset
 *     (`Values.located`).
 *   - Reduce `T`: one `MentionTeam` per source work (ordered mentions; 0 authors gives a team of
 *     0). One source work read from several snapshots of the run gives teams that must be equal
 *     except provenance (upstream snapshots unioned), else `RECORD_CONFLICT` rejects (job 1's
 *     `dblp-snapshot-conflict-v1` already keeps such works out, so this is a safety net). A team
 *     with more authors than `oversize-team-threshold` is flagged (`OVERSIZE_AUTHOR_TEAM`) and
 *     reported (`oversize-teams`), never dropped.
 *   - Reduce `M`: one `AuthorMention` per mention ID and snapshot (identical copies merged).
 *   - Reduce `S`: one `SourceWorkAttributes` per source work ID and snapshot.
 *   - Outputs: `mention-teams/part-*` (sorted by `sourceWorkId`),
 *     `author-mentions/snapshot=<label>/ part-*` (sorted by `mentionId`),
 *     `source-work-attributes/source=dblp/snapshot=<label>/part-*` (sorted by `sourceWorkId`),
 *     `oversize-teams/part-*`, `team-stats/part-*`, `rejects/part-*`.
 *
 * Work order HP2 (D1 item 7, README job 6 for every source): the works input also lists the curated
 * OpenAlex and Crossref `works` files of the run, which `source-normalize` writes (it now runs
 * before this job, followed by `source-rekey`). A work of any source gives its team through the
 * same `T` shuffle, oversize policy and validation; only a DBLP work also emits its `M` author
 * mentions (OpenAlex and Crossref mentions are already curated by `source-rekey`). Per-source
 * counters `ScholarChain.TeamsBySource` (`<SOURCE>:MENTION_TEAMS`, `<SOURCE>:OVERSIZE_AUTHOR_TEAM`)
 * and the per-source report `team-stats-by-source/part-*` ([[SourceTeamStats]]).
 */
object MentionTeamsJob {
  val Name = "mention-teams"
  val OversizeFormat = "oversize-team-v1"
  val TeamStatsFormat = "team-stats-v1"
  val SourceTeamStatsFormat = "source-team-stats-v1"

  /**
   * Oversize teams the driver lists in `counters.json` and the summary (the largest, by
   * `OversizeTeamReport.ordering`); every one stays in `reports/oversize-teams/` (HP3 item 0,
   * review U2-MINOR-4, as R8-MINOR-3 for blocks).
   */
  val ListedOversizeTeams = 10
}

class MentionTeamsMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""
  private var attributesInput = false

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit = {
    val conf = ctx.getConfiguration
    uri = JobSupport.fileUri(ctx.getInputSplit, conf)
    // job 1's working output of source work attributes, as listed by the driver (R2-NIT-3);
    // every other input is a works file. Every input must be one the driver listed.
    attributesInput = JobKeys.attributeInputs(conf).contains(uri)
    if (!attributesInput && !JobKeys.inputs(conf).exists(_.uri == uri))
      throw new IllegalStateException(s"input $uri was not listed by the driver")
  }

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    JobSupport.inc(ctx, Counters.Input)
    val line = value.toString
    def bad(errs: Vector[?]): Unit = {
      val e = JobSupport.lineReject(
        uri,
        offset.get,
        line,
        RejectReasons.SchemaFailure,
        errs.take(5).mkString("; ")
      )
      ctx.write(ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset.get)), Values.env(e))
    }
    import Validators.given
    if (attributesInput)
      Json.parseValidated[SourceWorkAttributes](line) match {
        case Left(errs) => bad(errs)
        case Right(a) =>
          ctx.write(
            ShuffleKeys.of("S", a.provenance.snapshot, a.sourceWorkId),
            Values.located(uri, offset.get, line)
          )
      }
    else
      Json.parseValidated[WorkRecord](line) match {
        case Left(errs) => bad(errs)
        case Right(w) =>
          StableIds.sourceWork(w.source, w.sourceRecordId) match {
            case Left(m) => throw new IllegalStateException(s"no source work ID: $m")
            case Right(sw) =>
              ctx.write(ShuffleKeys.of("T", sw), Values.located(uri, offset.get, line))
          }
          // only DBLP mentions are curated here (HP2): source-rekey writes the others
          if (w.source == SourceType.Dblp)
            w.authors.foreach { a =>
              ctx.write(
                ShuffleKeys.of("M", w.provenance.snapshot, a.mentionId),
                Values.located(uri, offset.get, Json.canonicalLine(a))
              )
            }
      }
  }
}

class MentionTeamsReducer extends Reducer[Text, Text, NullWritable, Text] {
  private var mos: MultipleOutputs[NullWritable, Text] = null
  private var runId = ""
  private var threshold = Int.MaxValue
  private var largest: Option[MentionTeam] = None
  private var teams = 0L
  // HP2: the largest team and the team count per dataset source
  private val largestBySource = scala.collection.mutable.Map.empty[SourceType, MentionTeam]
  private val teamsBySource = scala.collection.mutable.Map.empty[SourceType, Long]

  private def larger(t: MentionTeam, l: MentionTeam): Boolean =
    t.authorCount > l.authorCount ||
      (t.authorCount == l.authorCount && IdEncoding.compareUtf8(t.sourceWorkId, l.sourceWorkId) < 0)

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    mos = new MultipleOutputs(ctx)
    runId = JobKeys.runId(ctx.getConfiguration)
    threshold = JobKeys.oversizeTeamThreshold(ctx.getConfiguration)
  }

  /** The located values of one key, sorted (input URI, then offset). */
  private def lines(values: java.lang.Iterable[Text]): Vector[Values.Loc] =
    values.asScala.map(_.toString).toVector.sorted.map(Values.parseLocated)

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    import Validators.given
    val parts = ShuffleKeys.split(key)
    def reject(e: Envelope, code: String, reason: String): Unit =
      JobSupport.writeReject(ctx, mos, MentionTeamsJob.Name, runId, e, code, reason)
    // every conflicting line is rejected where it was read (review R1 MINOR-2)
    def conflict(ls: Vector[Values.Loc], k: String, msg: String): Unit =
      ls.foreach { l =>
        reject(JobSupport.conflictReject(l, k), RejectReasons.RecordConflict, msg)
        JobSupport.inc(ctx, Counters.Conflict)
      }
    parts.head match {
      case "R" =>
        values.asScala
          .map(v => Envelope.parse(v).toOption.get)
          .toVector
          .sorted(using Envelope.ordering)
          .foreach(e => reject(e, e.reasonCode, e.reason))
      case "M" =>
        val ls = lines(values)
        val snapshot = parts(1)
        if (ls.map(_.line).distinct.size == 1) {
          mos.write(
            Outputs.AuthorMentions,
            NullWritable.get,
            new Text(ls.head.line),
            s"author-mentions/snapshot=$snapshot/part"
          )
          ctx.getCounter(Counters.OutputGroup, Counters.AuthorMentions).increment(1)
          JobSupport.inc(ctx, Counters.Duplicate, (ls.size - 1).toLong)
        } else conflict(ls, parts(2), "author mentions with one ID differ")
      case "S" =>
        // source work attributes (P4-l): re-keyed by sourceWorkId so each snapshot's files are
        // sorted by it (CONTRACTS.md section 6.1); job 1 wrote one record per retained work
        val ls = lines(values)
        val snapshot = parts(1)
        if (ls.map(_.line).distinct.size == 1) {
          mos.write(
            Outputs.Attributes,
            NullWritable.get,
            new Text(ls.head.line),
            s"${DblpExtractJob.attributesBase(snapshot)}/part"
          )
          JobSupport.inc(ctx, Counters.Accepted)
          JobSupport.inc(ctx, Counters.Duplicate, (ls.size - 1).toLong)
          ctx.getCounter(Counters.OutputGroup, Counters.SourceWorkAttributes).increment(1)
        } else conflict(ls, parts(2), "source work attributes with one source work ID differ")
      case "T" =>
        val ls = lines(values)
        val built = ls.map { l =>
          Json.parse[WorkRecord](l.line).flatMap(Teams.teamOf(_, runId))
        }
        val teamOrError = built.partitionMap(identity) match {
          case (Vector(), ts) =>
            Teams.mergeAll[MentionTeam](ts, _.provenance, (t, p) => t.copy(provenance = p))
          case (errs, _) => Left(errs.mkString("; "))
        }
        teamOrError.flatMap(t => Validation.validate(t).left.map(_.take(5).mkString("; "))) match {
          case Left(msg) =>
            conflict(ls, parts(1), s"source work ${parts(1)}: $msg")
          case Right(t) =>
            mos.write(
              Outputs.Teams,
              NullWritable.get,
              new Text(Json.canonicalLine(t)),
              "mention-teams/part"
            )
            JobSupport.inc(ctx, Counters.Accepted, ls.size.toLong)
            ctx.getCounter(Counters.OutputGroup, Counters.MentionTeams).increment(1)
            ctx
              .getCounter(Counters.TeamSizeGroup, Counters.teamSizeBucket(t.authorCount))
              .increment(1)
            teams += 1
            if (largest.forall(larger(t, _))) largest = Some(t)
            ctx
              .getCounter(
                Counters.TeamSourceGroup,
                Counters.teamSource(t.source, Counters.SourceTeams)
              )
              .increment(1)
            teamsBySource(t.source) = teamsBySource.getOrElse(t.source, 0L) + 1
            if (largestBySource.get(t.source).forall(larger(t, _))) largestBySource(t.source) = t
            if (Teams.isOversize(t.authorCount, threshold)) {
              JobSupport.inc(ctx, Counters.OversizeAuthorTeam)
              ctx
                .getCounter(
                  Counters.TeamSourceGroup,
                  Counters.teamSource(t.source, Counters.SourceOversizeTeams)
                )
                .increment(1)
              val r = OversizeTeamReport(
                format = MentionTeamsJob.OversizeFormat,
                runId = runId,
                sourceWorkId = t.sourceWorkId,
                workId = t.workId,
                source = t.source.wire,
                sourceRecordId = t.sourceRecordId,
                teamSize = t.authorCount,
                pairCount = MentionPairs.pairCount(t.authorCount.toLong),
                threshold = threshold
              )
              mos.write(
                Outputs.Oversize,
                NullWritable.get,
                new Text(Json.canonicalLine(r)),
                "oversize-teams/part"
              )
              ctx.getCounter(Counters.OutputGroup, Counters.OversizeTeamReports).increment(1)
            }
        }
      case other => throw new IllegalStateException(s"unknown shuffle tag $other")
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    largest.foreach { t =>
      val s = TeamStats(
        format = MentionTeamsJob.TeamStatsFormat,
        maxTeamSize = t.authorCount,
        sourceWorkId = t.sourceWorkId,
        workId = t.workId,
        sourceRecordId = t.sourceRecordId,
        pairCount = MentionPairs.pairCount(t.authorCount.toLong),
        teams = teams
      )
      mos.write(
        Outputs.TeamStats,
        NullWritable.get,
        new Text(Json.canonicalLine(s)),
        "team-stats/part"
      )
    }
    largestBySource.toVector.sortBy(_._1.wire).foreach { (s, t) =>
      val line = SourceTeamStats(
        format = MentionTeamsJob.SourceTeamStatsFormat,
        source = s.wire,
        maxTeamSize = t.authorCount,
        sourceWorkId = t.sourceWorkId,
        workId = t.workId,
        sourceRecordId = t.sourceRecordId,
        pairCount = MentionPairs.pairCount(t.authorCount.toLong),
        teams = teamsBySource.getOrElse(s, 0L)
      )
      mos.write(
        Outputs.TeamStats,
        NullWritable.get,
        new Text(Json.canonicalLine(line)),
        "team-stats-by-source/part"
      )
    }
    mos.close()
  }
}
