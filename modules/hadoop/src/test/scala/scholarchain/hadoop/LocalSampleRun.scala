package scholarchain.hadoop

import java.nio.file.Path
import java.time.Instant

import scholarchain.core.model.SourceType
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineSummary}

/**
 * The bounded local pipeline over every committed DBLP sample (test scope, local runner only): the
 * REAL samples `dblp-head.real.xml` and `dblp-head-multi-author-doi.real.xml` (snapshot
 * `rolling-2026-11-05`), the SYNTHETIC Phase 3 person and malformed samples (`synthetic-phase3`),
 * and the SYNTHETIC Phase 4 fixtures (`synthetic-phase4`).
 *
 * Usage: `LocalSampleRun <empty scratch directory> <run ID> <oversize threshold> <reduce tasks>`.
 * It prints the run summary (job graph, partition counts, counters, outputs, largest team).
 */
object LocalSampleRun {
  def main(args: Array[String]): Unit = {
    val Array(dirArg, runId, threshold, reduces) = args
    val dir = Path.of(dirArg).toAbsolutePath
    val conf = TestSupport.localConf(dir)
    val hc = TestSupport.hadoopConfig(
      TestSupport.rootUri(dir.resolve("out")),
      threshold.toInt,
      reduces.toInt
    )
    def in(rel: String, snap: String) =
      PipelineInput(SourceType.Dblp, snap, TestSupport.sample(rel).toUri.toString)
    val inputs = Vector(
      in("dblp/dblp-head.real.xml", "rolling-2026-11-05"),
      in("dblp/dblp-head-multi-author-doi.real.xml", "rolling-2026-11-05"),
      in("dblp/dblp-persons.synthetic.xml", "synthetic-phase3"),
      in("dblp/malformed/dblp.synthetic.malformed.xml", "synthetic-phase3"),
      in(TestSupport.Records, TestSupport.SyntheticSnapshot),
      in(TestSupport.Giant, TestSupport.SyntheticSnapshot),
      in(TestSupport.CommonName, TestSupport.SyntheticSnapshot),
      in(TestSupport.SplitStress, TestSupport.SyntheticSnapshot),
      in(TestSupport.Malformed4, TestSupport.SyntheticSnapshot)
    )
    val started = System.nanoTime()
    HadoopPipeline.run(conf, hc, runId, inputs, Instant.now(), "local-sample-run") match {
      case Left(m) =>
        System.err.println(s"FAILED: $m"); sys.exit(1)
      case Right(r) =>
        println(PipelineSummary.render(r))
        println(s"elapsed ${(System.nanoTime() - started) / 1000000} ms")
    }
  }
}
