package scholarchain.hadoop

import java.nio.file.Path
import java.time.Instant

import scholarchain.core.model.SourceType
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineSummary}

/**
 * The bounded local pipeline over every committed DBLP sample (test scope, local runner only): the
 * REAL samples `dblp-head.real.xml` and `dblp-head-multi-author-doi.real.xml` (snapshot
 * `rolling-2026-11-05`), the SYNTHETIC Phase 3 person and malformed samples (`synthetic-phase3`),
 * and the SYNTHETIC Phase 4 fixtures (`synthetic-phase4`); the OpenAlex and Crossref samples
 * (README job 2); and every SYNTHETIC ORCID sample (README job 2 for ORCID, work order HP1), so
 * README job 3 (`exact-identifiers`) runs over all four sources.
 *
 * Usage: `LocalSampleRun <empty scratch directory> <run ID> <oversize threshold> <reduce tasks>
 * [<max block size> [<oversize block policy> [<started-at instant>]]]` (defaults 500, the Hadoop
 * stage's default policy `BlockPolicy.Default`, `refine-then-chunk-v1` since work order HP3, and
 * the current time). A fixed started-at and run ID make two runs' manifests identical once each
 * run's scratch root path is replaced by a placeholder (the manifest embeds the output root, which
 * lies under the scratch directory; byte-identical only when both runs use one directory). It
 * prints the run summary (job graph, partition counts, counters, outputs, largest team, README job
 * 4's largest and oversize blocks, and README job 5's match candidates per kind, whose job counters
 * hold the reconciliation with job 4 and the feature omissions).
 */
object LocalSampleRun {
  def main(args: Array[String]): Unit = {
    val (dirArg, runId, threshold, reduces) = (args(0), args(1), args(2), args(3))
    val maxBlock = args.lift(4).map(_.toInt).getOrElse(500)
    val policy = args.lift(5).getOrElse(scholarchain.hadoop.jobs.BlockPolicy.Default.name)
    val startedAt = args.lift(6).map(Instant.parse).getOrElse(Instant.now())
    val dir = Path.of(dirArg).toAbsolutePath
    val conf = TestSupport.localConf(dir)
    val hc = TestSupport.hadoopConfig(
      TestSupport.rootUri(dir.resolve("out")),
      threshold.toInt,
      reduces.toInt,
      maxBlock,
      policy
    )
    def in(rel: String, snap: String) =
      PipelineInput(SourceType.Dblp, snap, TestSupport.sample(rel).toUri.toString)
    def src(s: SourceType, rel: String, snap: String) =
      PipelineInput(s, snap, TestSupport.sample(rel).toUri.toString)
    val inputs = Vector(
      in("dblp/dblp-head.real.xml", "rolling-2026-11-05"),
      in("dblp/dblp-head-multi-author-doi.real.xml", "rolling-2026-11-05"),
      in("dblp/dblp-persons.synthetic.xml", "synthetic-phase3"),
      in("dblp/malformed/dblp.synthetic.malformed.xml", "synthetic-phase3"),
      in(TestSupport.Records, TestSupport.SyntheticSnapshot),
      in(TestSupport.Giant, TestSupport.SyntheticSnapshot),
      in(TestSupport.CommonName, TestSupport.SyntheticSnapshot),
      in(TestSupport.SplitStress, TestSupport.SyntheticSnapshot),
      in(TestSupport.Malformed4, TestSupport.SyntheticSnapshot),
      // README job 2 (source-normalize, source-rekey): the REAL Phase 3 API samples (snapshot
      // api-2026-11-05) and the SYNTHETIC Phase 4 fixtures, valid and malformed
      src(SourceType.OpenAlex, "openalex/openalex-works.real.jsonl", "api-2026-11-05"),
      src(SourceType.Crossref, "crossref/crossref-works.real.jsonl", "api-2026-11-05"),
      src(
        SourceType.OpenAlex,
        "openalex/phase4/openalex-works-phase4.synthetic.jsonl",
        TestSupport.SyntheticSnapshot
      ),
      src(
        SourceType.OpenAlex,
        "openalex/phase4/malformed/openalex-works-phase4.synthetic.malformed.jsonl",
        TestSupport.SyntheticSnapshot
      ),
      src(
        SourceType.Crossref,
        "crossref/phase4/crossref-works-phase4.synthetic.jsonl",
        TestSupport.SyntheticSnapshot
      ),
      src(
        SourceType.Crossref,
        "crossref/phase4/malformed/crossref-works-phase4.synthetic.malformed.jsonl",
        TestSupport.SyntheticSnapshot
      )
    ) ++
      // README job 2 for ORCID (orcid-normalize, work order HP1): the SYNTHETIC Phase 3 summaries
      // and malformed fixture (synthetic-phase3) and the Phase 4 summaries, non-canonical and
      // malformed fixtures (synthetic-phase4); README job 3 then reads every source
      Vector(
        "orcid/synthetic/015/0000-0000-0001-0015-summary.synthetic.xml",
        "orcid/synthetic/023/0000-0000-0001-0023-summary.synthetic.xml",
        "orcid/synthetic/031/0000-0000-0001-0031-summary.synthetic.xml",
        "orcid/synthetic/04X/0000-0000-0001-004X-summary.synthetic.xml",
        "orcid/malformed/orcid-records.synthetic.malformed.xml"
      ).map(src(SourceType.Orcid, _, "synthetic-phase3")) ++
      SharedRuns.orcidInputs.map(src(SourceType.Orcid, _, TestSupport.SyntheticSnapshot))
    val started = System.nanoTime()
    HadoopPipeline.run(conf, hc, runId, inputs, startedAt, "local-sample-run") match {
      case Left(m) =>
        System.err.println(s"FAILED: $m"); sys.exit(1)
      case Right(r) =>
        println(PipelineSummary.render(r))
        println(s"elapsed ${(System.nanoTime() - started) / 1000000} ms")
    }
  }
}
