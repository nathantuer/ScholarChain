package scholarchain.hadoop.pipeline

import java.nio.file.Paths
import java.time.Instant

import org.apache.hadoop.conf.{Configuration, Configured}
import org.apache.hadoop.util.{Tool, ToolRunner}
import scholarchain.core.config.{ConfigSource, HadoopConfigLoader}
import scholarchain.core.ids.RunIdGenerator
import scholarchain.core.model.SourceType

/**
 * Command-line driver (Hadoop `Tool`) of the package B pipeline: job 1 then job 6.
 *
 * {{{
 * hadoop jar scholarchain-hadoop.jar scholarchain.hadoop.pipeline.HadoopDriver \
 *   --config <hadoop config file (CONTRACTS.md section 8.1)> \
 *   --input dblp:<snapshot label>:<file or directory URI> [--input …] \
 *   [--run-id run1:<uuid>] [--started-at <ISO-8601 instant>] [--code-version <text>]
 * }}}
 *
 * The run ID is injected (`--run-id`); without it a fresh `run1:` ID is drawn from the secure
 * generator and printed. Generic Hadoop options (`-D key=value`) are applied by `ToolRunner`. The
 * driver starts no cluster and reads no credentials; EMR runs use the infra-owned smoke script.
 */
class HadoopDriver extends Configured with Tool {

  private def usage: String =
    "usage: HadoopDriver --config <file> --input dblp:<snapshot>:<uri> [--input ...] " +
      "[--run-id run1:<uuid>] [--started-at <instant>] [--code-version <text>]"

  override def run(args: Array[String]): Int = {
    val pairs = args.toVector.grouped(2).toVector
    if (args.length % 2 != 0 || pairs.exists(p => !p.head.startsWith("--"))) {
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
    r.oversizeTeams.foreach(o =>
      sb ++= s"oversize team ${o.sourceRecordId} size ${o.teamSize} pairs ${o.pairCount} " +
        s"(threshold ${o.threshold})\n"
    )
    sb.result()
  }
}
