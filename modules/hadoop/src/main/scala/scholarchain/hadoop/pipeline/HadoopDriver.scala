package scholarchain.hadoop.pipeline

import java.nio.file.Paths
import java.time.Instant

import org.apache.hadoop.conf.{Configuration, Configured}
import org.apache.hadoop.util.{Tool, ToolRunner}
import scholarchain.core.config.{ConfigSource, HadoopConfigLoader}
import scholarchain.core.ids.RunIdGenerator
import scholarchain.core.model.SourceType

/**
 * Command-line driver (Hadoop `Tool`) of the Hadoop pipeline ([[HadoopPipeline]]): README job 1
 * (`dblp-extract`) for DBLP inputs, README job 2 (`source-normalize`, `source-rekey`) for OpenAlex
 * and Crossref inputs, README job 6 (`mention-teams`, `mention-pairs`) for the works of every one
 * of these sources (work order HP2), README job 2 for ORCID (`orcid-normalize`), README job 3
 * (`exact-identifiers`) and README jobs 4 (`candidate-blocking`, and `candidate-refine` under
 * `refine-then-chunk-v1`) and 5.
 *
 * {{{
 * hadoop jar scholarchain-hadoop.jar scholarchain.hadoop.pipeline.HadoopDriver \
 *   --config <hadoop config file (CONTRACTS.md section 8.1)> \
 *   --input <dblp|openalex|crossref|orcid>:<snapshot label>:<file or directory URI> [--input …] \
 *   [--run-id run1:<uuid>] [--started-at <ISO-8601 instant>] [--code-version <text>]
 * }}}
 *
 * Exit status: 0 on success, 1 when the run fails (including a missing `--config`, an unreadable
 * configuration, a malformed `--input` or `--started-at`), 2 on a usage error (an odd argument
 * count, a value where an option is expected, an unknown option, or a repeated option other than
 * `--input`; work order HX5; or a known option where a value is expected, work order HX7). The run
 * ID is injected (`--run-id`); without it a fresh `run1:` ID is drawn from the secure generator and
 * printed. Generic Hadoop options (`-D key=value`) are applied by `ToolRunner`. The driver starts
 * no cluster and reads no credentials; EMR runs use the infra-owned smoke script.
 */
class HadoopDriver extends Configured with Tool {

  private def usage: String =
    "usage: HadoopDriver --config <file> --input <dblp|openalex|crossref|orcid>:<snapshot>:<uri> " +
      "[--input ...] " +
      "[--run-id run1:<uuid>] [--started-at <instant>] [--code-version <text>]"

  override def run(args: Array[String]): Int = {
    val pairs = args.toVector.grouped(2).toVector
    if (args.length % 2 != 0 || pairs.exists(p => !p.head.startsWith("--"))) {
      System.err.println(usage); return 2
    }
    // work order HX5 (R21 M3-NIT-3): an unknown option, or a repeated single-valued one, is a
    // usage error (before, it was ignored, or the last value won)
    val unknown = pairs.map(_.head).filterNot(HadoopDriver.Options).distinct
    val repeated = HadoopDriver.SingleValued.filter(k => pairs.count(_.head == k) > 1)
    // work order HX7 (review R22 F2-NIT-2): a known option given where a value is expected (for
    // example `--input --config x`, a missing value) is a usage error too, not a run failure
    val optionAsValue = pairs.map(_(1)).filter(HadoopDriver.Options).distinct
    if (unknown.nonEmpty || repeated.nonEmpty || optionAsValue.nonEmpty) {
      if (unknown.nonEmpty) System.err.println(s"unknown option(s): ${unknown.mkString(" ")}")
      if (repeated.nonEmpty) System.err.println(s"repeated option(s): ${repeated.mkString(" ")}")
      if (optionAsValue.nonEmpty)
        System.err.println(s"option(s) in a value position: ${optionAsValue.mkString(" ")}")
      System.err.println(usage); return 2
    }
    def all(k: String): Vector[String] = pairs.filter(_.head == k).map(_(1))
    def one(k: String): Option[String] = all(k).lastOption
    val inputs = all("--input").map { s =>
      s.split(":", 3) match {
        case Array(src, snap, uri) if SourceType.fromManifestKey(src).isDefined =>
          Right(PipelineInput(SourceType.fromManifestKey(src).get, snap, uri))
        case _ => Left(s"malformed --input '$s' (expected <source key>:<snapshot>:<uri>)")
      }
    }
    val result = for {
      cfgFile <- one("--config").toRight(usage)
      hc <- HadoopConfigLoader
        .load(sys.env, ConfigSource.File(Paths.get(cfgFile)))
        .left
        .map(_.mkString("; "))
      ins <- inputs.partitionMap(identity) match {
        case (Vector(), ok) => Right(ok)
        case (errs, _) => Left(errs.mkString("; "))
      }
      runId = one("--run-id").getOrElse(RunIdGenerator.secureRandom.nextRunId())
      startedAt <- one("--started-at") match {
        case None => Right(Instant.now())
        case Some(s) => scala.util.Try(Instant.parse(s)).toEither.left.map(_.getMessage)
      }
      r <- HadoopPipeline.run(
        getConf,
        hc,
        runId,
        ins,
        startedAt,
        one("--code-version").getOrElse("scholarchain-hadoop-dev")
      )
    } yield r
    result match {
      case Left(m) =>
        System.err.println(s"HadoopDriver failed: $m"); 1
      case Right(r) =>
        println(PipelineSummary.render(r)); 0
    }
  }
}

object HadoopDriver {

  /** The options taken once each (HX5); `--input` may repeat. */
  val SingleValued: Vector[String] =
    Vector("--config", "--run-id", "--started-at", "--code-version")

  /** Every option the driver takes; any other is a usage error (exit 2). */
  val Options: Set[String] = SingleValued.toSet + "--input"

  def main(args: Array[String]): Unit =
    System.exit(ToolRunner.run(new Configuration(), new HadoopDriver, args))
}

/** Plain-text summary of a run (job graph, partitions, counters, outputs, team summary). */
object PipelineSummary {
  def render(r: PipelineResult): String = {
    val sb = new StringBuilder
    sb ++= s"run ${r.runId}\nmanifest ${r.manifestPath}\n"
    r.jobs.foreach { j =>
      sb ++= s"job ${j.name}: ${if (j.skipped) "SKIPPED (no input)" else "ran"}, " +
        s"reduce tasks ${j.reduceTasks}, launched maps ${j.launchedMaps}, launched reduces " +
        s"${j.launchedReduces}\n"
      j.counters.toVector.sortBy(_._1).foreach { (g, cs) =>
        cs.toVector.sortBy(_._1).foreach((n, v) => sb ++= s"  $g.$n = $v\n")
      }
    }
    r.outputs.toVector.sortBy(_._1).foreach((k, v) => sb ++= s"output $k -> $v\n")
    r.largestTeam.foreach(t =>
      sb ++= s"largest team ${t.maxTeamSize} (${t.sourceRecordId}, ${t.sourceWorkId}), " +
        s"pair expansion ${t.pairCount}, teams ${t.teams}\n"
    )
    // HP2: README job 6 for every source
    r.largestTeamBySource.foreach(t =>
      sb ++= s"largest team ${t.source} ${t.maxTeamSize} (${t.sourceRecordId}, " +
        s"${t.sourceWorkId}), pair expansion ${t.pairCount}, teams ${t.teams}\n"
    )
    // HP3 item 0 (U2-MINOR-4): a count plus the largest few, the source on every line
    if (r.oversizeTeamCount > 0)
      sb ++= s"oversize teams ${r.oversizeTeamCount} (the ${r.oversizeTeams.size} largest " +
        s"listed; all in ${r.outputs.getOrElse("reports/oversize-teams", "")})\n"
    r.oversizeTeams.foreach(o =>
      sb ++= s"oversize team ${o.source} ${o.sourceRecordId} size ${o.teamSize} pairs " +
        s"${o.pairCount} (threshold ${o.threshold})\n"
    )
    r.largestBlocks.foreach(b =>
      sb ++= s"largest block ${b.candidateKind} '${b.blockKey}' size ${b.blockSize} " +
        s"pairs implied ${b.pairsImplied} emitted ${b.pairsEmitted} not emitted " +
        s"${b.pairsNotEmitted}${if (b.oversize) " (oversize)" else ""}\n"
    )
    if (r.oversizeBlockCount > 0)
      sb ++= s"oversize blocks ${r.oversizeBlockCount} (the ${r.oversizeBlocks.size} largest " +
        s"listed; all in ${r.outputs.getOrElse("reports/oversize-blocks", "")})\n"
    r.oversizeBlocks.foreach(b =>
      sb ++= s"oversize block ${b.candidateKind} '${b.blockKey}' size ${b.blockSize} " +
        s"(max ${b.maxBlockSize}, policy ${b.policy}) sub-blocks ${b.subBlocksWritten} " +
        s"pairs implied ${b.pairsImplied} emitted ${b.pairsEmitted} not emitted " +
        s"${b.pairsNotEmitted}" +
        (if (b.pairsDeferred > 0) s" deferred to refinement ${b.pairsDeferred}" else "") + "\n"
    )
    // HP3: refine-then-chunk-v1
    if (r.refinedBlockCount > 0)
      sb ++= s"refined blocks ${r.refinedBlockCount} (the ${r.refinedBlocks.size} largest " +
        s"listed; all in ${r.outputs.getOrElse("reports/refined-blocks", "")})\n"
    r.refinedBlocks.foreach(b =>
      sb ++= s"refined block ${b.candidateKind} '${b.blockKey}' size ${b.blockSize} level-1 " +
        s"groups ${b.level1Groups} (largest ${b.largestLevel1Group}, oversize " +
        s"${b.level1Oversize}) level-2 groups ${b.level2Groups} (largest " +
        s"${b.largestLevel2Group}) largest written ${b.largestWrittenBlock} pairs implied " +
        s"${b.pairsImplied} emitted level-1 ${b.pairsEmittedLevel1} level-2 " +
        s"${b.pairsEmittedLevel2} chunk ${b.pairsEmittedChunk} not emitted level-1 " +
        s"${b.pairsNotEmittedLevel1} level-2 ${b.pairsNotEmittedLevel2} chunk " +
        s"${b.pairsNotEmittedChunk}\n"
    )
    r.matchCandidates.toVector.sortBy(_._1).foreach((k, n) => sb ++= s"match candidates $k $n\n")
    sb.result()
  }
}
