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
 * MapReduce job 2, `mention-teams` (README Phase 4 job 6, first stage, and the author-mention files
 * of job 1). Input: job 1's curated `works` files.
 *
 *   - Map: each line is parsed and validated as a core `WorkRecord` (else `SCHEMA_FAILURE` reject).
 *     Emits `T\t<sw1>` → the work line (the shuffle keyed by work), and for each author
 *     `M\t<snapshot>\t<am1>` → the `AuthorMention` line.
 *   - Reduce `T`: one `MentionTeam` per source work (ordered mentions; 0 authors gives a team of
 *     0). One source work read from several snapshots of the run gives teams that must be equal
 *     except provenance (upstream snapshots unioned), else `RECORD_CONFLICT` rejects. A team with
 *     more authors than `oversize-team-threshold` is flagged (`OVERSIZE_AUTHOR_TEAM`) and reported
 *     (`oversize-teams`), never dropped.
 *   - Reduce `M`: one `AuthorMention` per mention ID and snapshot (identical copies merged).
 *   - Outputs: `mention-teams/part-*` (sorted by `sourceWorkId`),
 *     `author-mentions/snapshot=<label>/ part-*` (sorted by `mentionId`), `oversize-teams/part-*`,
 *     `team-stats/part-*`, `rejects/part-*`.
 */
object MentionTeamsJob {
  val Name = "mention-teams"
  val OversizeFormat = "oversize-team-v1"
  val TeamStatsFormat = "team-stats-v1"
}

class MentionTeamsMapper extends Mapper[LongWritable, Text, Text, Text] {
  private var uri = ""

  override def setup(ctx: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    uri = JobSupport.fileUri(ctx.getInputSplit, ctx.getConfiguration)

  override def map(
      offset: LongWritable,
      value: Text,
      ctx: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    JobSupport.inc(ctx, Counters.Input)
    val line = value.toString
    import Validators.given
    Json.parseValidated[WorkRecord](line) match {
      case Left(errs) =>
        val e = JobSupport.lineReject(
          uri,
          offset.get,
          line,
          SourceType.Dblp.wire,
          "",
          RejectReasons.SchemaFailure,
          errs.take(5).mkString("; ")
        )
        ctx.write(ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset.get)), Values.env(e))
      case Right(w) =>
        StableIds.sourceWork(w.source, w.sourceRecordId) match {
          case Left(m) => throw new IllegalStateException(s"no source work ID: $m")
          case Right(sw) => ctx.write(ShuffleKeys.of("T", sw), Values.line(line))
        }
        w.authors.foreach { a =>
          ctx.write(
            ShuffleKeys.of("M", w.provenance.snapshot, a.mentionId),
            Values.line(Json.canonicalLine(a))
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

  override def setup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    mos = new MultipleOutputs(ctx)
    runId = JobKeys.runId(ctx.getConfiguration)
    threshold = ctx.getConfiguration.getInt(JobKeys.OversizeTeamThreshold, Int.MaxValue)
  }

  private def lines(values: java.lang.Iterable[Text]): Vector[String] =
    values.asScala.map(_.toString).toVector.sorted

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      ctx: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    import Validators.given
    val parts = ShuffleKeys.split(key)
    def reject(e: Envelope, code: String, reason: String): Unit =
      JobSupport.writeReject(ctx, mos, MentionTeamsJob.Name, runId, e, code, reason)
    def conflict(ls: Vector[String], k: String, snapshot: String, msg: String): Unit =
      ls.foreach { l =>
        val (ex, cut) = RejectRecord.excerptOf(l.drop(1))
        reject(
          Envelope(
            false,
            "",
            s"key=$k",
            0L,
            SourceType.Dblp.wire,
            snapshot,
            Some(k),
            "",
            "",
            "",
            "",
            ex,
            cut
          ),
          RejectReasons.RecordConflict,
          msg
        )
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
        if (ls.distinct.size == 1) {
          mos.write(
            Outputs.AuthorMentions,
            NullWritable.get,
            new Text(ls.head.drop(1)),
            s"author-mentions/snapshot=$snapshot/part"
          )
          ctx.getCounter(Counters.OutputGroup, Counters.AuthorMentions).increment(1)
          JobSupport.inc(ctx, Counters.Duplicate, (ls.size - 1).toLong)
        } else conflict(ls, parts(2), snapshot, "author mentions with one ID differ")
      case "T" =>
        val ls = lines(values)
        val built = ls.map { l =>
          Json.parse[WorkRecord](l.drop(1)).flatMap(Teams.teamOf(_, runId))
        }
        val teamOrError = built.partitionMap(identity) match {
          case (Vector(), ts) =>
            Teams.mergeAll[MentionTeam](ts, _.provenance, (t, p) => t.copy(provenance = p))
          case (errs, _) => Left(errs.mkString("; "))
        }
        teamOrError.flatMap(t => Validation.validate(t).left.map(_.take(5).mkString("; "))) match {
          case Left(msg) =>
            conflict(ls, parts(1), "", s"source work ${parts(1)}: $msg")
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
            if (
              largest.forall(l =>
                t.authorCount > l.authorCount ||
                  (t.authorCount == l.authorCount &&
                    IdEncoding.compareUtf8(t.sourceWorkId, l.sourceWorkId) < 0)
              )
            ) largest = Some(t)
            if (t.authorCount > threshold) {
              JobSupport.inc(ctx, Counters.OversizeAuthorTeam)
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
    mos.close()
  }
}
