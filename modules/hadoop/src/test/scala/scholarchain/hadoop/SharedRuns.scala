package scholarchain.hadoop

import java.nio.file.Path
import java.time.Instant

import scholarchain.core.model.SourceType
import scholarchain.hadoop.pipeline.{HadoopPipeline, PipelineInput, PipelineResult}

/**
 * Pipeline runs shared by several suites of the one forked test JVM (review R9-MINOR-4, test
 * runtime). [[phase4]] is the full local-runner pipeline over the Phase 4 fixtures (records, giant
 * team, common name, OpenAlex, Crossref) with max-block-size [[MaxBlock]]: `BlockingSuite` (job 4)
 * and `MatchCandidateSuite` (job 5) both read it instead of running it twice. Suites must write
 * reruns into their own scratch directories, never under [[phase4]]'s directory, and must not
 * delete it; it is deleted when the test JVM exits.
 */
object SharedRuns {
  val MaxBlock = 40
  val StartedAt: Instant = Instant.parse("2026-11-07T00:00:00Z")

  def phase4Inputs: Vector[PipelineInput] = {
    def in(s: SourceType, rel: String) =
      PipelineInput(s, TestSupport.SyntheticSnapshot, TestSupport.sample(rel).toUri.toString)
    Vector(
      in(SourceType.Dblp, TestSupport.Records),
      in(SourceType.Dblp, TestSupport.Giant),
      in(SourceType.Dblp, TestSupport.CommonName),
      in(SourceType.OpenAlex, "openalex/phase4/openalex-works-phase4.synthetic.jsonl"),
      in(SourceType.Crossref, "crossref/phase4/crossref-works-phase4.synthetic.jsonl")
    ) ++ orcidInputs.map(in(SourceType.Orcid, _))
  }

  /**
   * Work order HP1: the ORCID Phase 4 fixtures (four summaries, the non-canonical fixture and the
   * malformed fixture), read by `orcid-normalize`; README job 3 runs over every source.
   */
  val orcidInputs: Vector[String] = Vector(
    "orcid/phase4/synthetic/018/0000-0000-0001-1018-summary.synthetic.xml",
    "orcid/phase4/synthetic/026/0000-0000-0001-1026-summary.synthetic.xml",
    "orcid/phase4/synthetic/034/0000-0000-0001-1034-summary.synthetic.xml",
    "orcid/phase4/synthetic/042/0000-0000-0001-1042-summary.synthetic.xml",
    "orcid/phase4/noncanonical/orcid-records-phase4.synthetic.noncanonical.xml",
    "orcid/phase4/malformed/orcid-records-phase4.synthetic.malformed.xml"
  )

  /** (result, output root, scratch directory) of the shared Phase 4 run. */
  lazy val phase4: (PipelineResult, Path, Path) = {
    val dir = TestSupport.tempDir("scholarchain-shared-phase4")
    Runtime.getRuntime.addShutdownHook(new Thread(() => TestSupport.deleteTree(dir)))
    val out = dir.resolve("out")
    val hc = TestSupport.hadoopConfig(TestSupport.rootUri(out), maxBlockSize = MaxBlock)
    val r = HadoopPipeline
      .run(
        TestSupport.localConf(dir),
        hc,
        TestSupport.runId(4401L),
        phase4Inputs,
        StartedAt,
        "test"
      )
      .fold(m => throw new AssertionError(s"shared pipeline failed: $m"), identity)
    (r, out, dir)
  }
}
