package scholarchain.hadoop.jobs

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.io.{LongWritable, NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.{Mapper, Reducer}
import scholarchain.core.json.Json
import scholarchain.core.model.*
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.*

/**
 * MapReduce job 3, `mention-pairs` (README Phase 4 job 6, second stage). Input: job 2's curated
 * `mention-teams` files.
 *
 *   - Map: each line is parsed and validated as a core `MentionTeam` (else `SCHEMA_FAILURE`). Emits
 *     `A\t<am1>` → its `MentionAuthorship` (one per position) and `P\t<mp1>` → its
 *     `MentionPairCandidate` for every unordered pair of positions: exactly n(n-1)/2 per team,
 *     generated one at a time ([[Teams.foreachPair]]), never dropped, whatever the team size
 *     (`PAIRS_EXPANDED_BEFORE_CONSOLIDATION`).
 *   - Reduce `P`: core `MentionPairs.consolidate` over the records of one pair ID (identical except
 *     provenance merge; any other difference is a `RECORD_CONFLICT` reject), then core validation;
 *     written to `mention-pair-candidates` (`EMITTED_PAIRS`). Reduce `A`: the same rule for
 *     authorships.
 *   - Outputs: `mention-authorships/part-*` (sorted by `mentionId`),
 *     `mention-pair-candidates/part-*` (sorted by `pairId`), `rejects/part-*`.
 *   - Work order HP2: teams of every source (DBLP, OpenAlex, Crossref); per-source counters
 *     `ScholarChain.TeamsBySource` (`<SOURCE>:MENTION_AUTHORSHIPS`,
 *     `<SOURCE>:PAIRS_EXPANDED_BEFORE_CONSOLIDATION`, `<SOURCE>:MENTION_PAIR_CANDIDATES`).
 */
object MentionPairsJob {
  val Name = "mention-pairs"
}

class MentionPairsMapper extends Mapper[LongWritable, Text, Text, Text] {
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
    Json.parseValidated[MentionTeam](line) match {
      case Left(errs) =>
        val e = JobSupport.lineReject(
          uri,
          offset.get,
          line,
          RejectReasons.SchemaFailure,
          errs.take(5).mkString("; ")
        )
        ctx.write(ShuffleKeys.of("R", uri, ShuffleKeys.offset(offset.get)), Values.env(e))
      case Right(t) =>
        JobSupport.inc(ctx, Counters.Accepted)
        (0 until t.authorCount).foreach { i =>
          val a = Teams.authorship(t, i)
          ctx.write(
            ShuffleKeys.of("A", a.mentionId),
            Values.located(uri, offset.get, Json.canonicalLine(a))
          )
        }
        val key = new Text()
        Teams.foreachPair(t) { p =>
          key.set(s"P${ShuffleKeys.Sep}${p.pairId}")
          ctx.write(key, Values.located(uri, offset.get, Json.canonicalLine(p)))
        } match {
          case Left(m) => throw new IllegalStateException(s"pair expansion failed: $m")
          case Right(n) =>
            ctx.getCounter(Counters.OutputGroup, Counters.PairsExpanded).increment(n)
            // HP2: per dataset source (n(n-1)/2 per team of that source)
            ctx
              .getCounter(
                Counters.TeamSourceGroup,
                Counters.teamSource(t.source, Counters.SourcePairsExpanded)
              )
              .increment(n)
        }
    }
  }
}

class MentionPairsReducer extends Reducer[Text, Text, NullWritable, Text] {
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
    import Validators.given
    val parts = ShuffleKeys.split(key)
    def reject(e: Envelope, code: String, reason: String): Unit =
      JobSupport.writeReject(ctx, mos, MentionPairsJob.Name, runId, e, code, reason)
    // every conflicting line is rejected where it was read (review R1 MINOR-2)
    def conflict(ls: Vector[Values.Loc], msg: String): Unit =
      ls.foreach { l =>
        reject(JobSupport.conflictReject(l, parts(1)), RejectReasons.RecordConflict, msg)
        JobSupport.inc(ctx, Counters.Conflict)
      }
    def located: Vector[Values.Loc] =
      values.asScala.map(_.toString).toVector.sorted.map(Values.parseLocated)
    parts.head match {
      case "R" =>
        values.asScala
          .map(v => Envelope.parse(v).toOption.get)
          .toVector
          .sorted(using Envelope.ordering)
          .foreach(e => reject(e, e.reasonCode, e.reason))
      case "P" =>
        val ls = located
        val parsed = ls.map(l => Json.parse[MentionPairCandidate](l.line)).partitionMap(identity)
        val merged = parsed match {
          case (Vector(), ps) => MentionPairs.consolidate(ps).left.map(_.mkString("; "))
          case (errs, _) => Left(errs.mkString("; "))
        }
        merged.flatMap {
          case Vector(p) => Validation.validate(p).left.map(_.take(5).mkString("; "))
          case other => Left(s"consolidation gave ${other.size} records for one pair ID")
        } match {
          case Left(msg) => conflict(ls, s"mention pair ${parts(1)}: $msg")
          case Right(p) =>
            mos.write(
              Outputs.Pairs,
              NullWritable.get,
              new Text(Json.canonicalLine(p)),
              "mention-pair-candidates/part"
            )
            JobSupport.inc(ctx, Counters.EmittedPairs)
            JobSupport.inc(ctx, Counters.Duplicate, (ls.size - 1).toLong)
            ctx.getCounter(Counters.OutputGroup, Counters.MentionPairCandidates).increment(1)
            ctx
              .getCounter(
                Counters.TeamSourceGroup,
                Counters.teamSource(p.source, Counters.SourcePairs)
              )
              .increment(1)
        }
      case "A" =>
        val ls = located
        val parsed = ls.map(l => Json.parse[MentionAuthorship](l.line)).partitionMap(identity)
        val merged = parsed match {
          case (Vector(), as) =>
            Teams.mergeAll[MentionAuthorship](as, _.provenance, (a, p) => a.copy(provenance = p))
          case (errs, _) => Left(errs.mkString("; "))
        }
        merged.flatMap(a => Validation.validate(a).left.map(_.take(5).mkString("; "))) match {
          case Left(msg) => conflict(ls, s"mention authorship ${parts(1)}: $msg")
          case Right(a) =>
            mos.write(
              Outputs.Authorships,
              NullWritable.get,
              new Text(Json.canonicalLine(a)),
              "mention-authorships/part"
            )
            JobSupport.inc(ctx, Counters.Duplicate, (ls.size - 1).toLong)
            ctx.getCounter(Counters.OutputGroup, Counters.MentionAuthorships).increment(1)
            ctx
              .getCounter(
                Counters.TeamSourceGroup,
                Counters.teamSource(a.source, Counters.SourceAuthorships)
              )
              .increment(1)
        }
      case other => throw new IllegalStateException(s"unknown shuffle tag $other")
    }
  }

  override def cleanup(ctx: Reducer[Text, Text, NullWritable, Text]#Context): Unit = mos.close()
}
