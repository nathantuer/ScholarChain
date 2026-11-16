package scholarchain.hadoop.pipeline

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.zip.GZIPInputStream

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.{FileSystem, Path}
import org.apache.hadoop.io.compress.{CompressionCodec, DefaultCodec}
import org.apache.hadoop.io.{NullWritable, Text}
import org.apache.hadoop.mapreduce.lib.input.{FileInputFormat, TextInputFormat}
import org.apache.hadoop.mapreduce.lib.output.{FileOutputFormat, LazyOutputFormat, MultipleOutputs}
import org.apache.hadoop.mapreduce.{InputFormat, Job, JobCounter, Mapper, Reducer, TaskCounter}
import scholarchain.core.config.HadoopConfig
import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.{CuratedLayout, JsonLinesFiles}
import scholarchain.core.layout.CuratedLayout.RecordTypes
import scholarchain.core.model.*
import scholarchain.core.normalize.TextNormalization
import scholarchain.core.validation.{Validation, Validators}
import scholarchain.hadoop.common.*
import scholarchain.hadoop.dblp.{DblpEntities, DblpXmlInputFormat}
import scholarchain.hadoop.jobs.*
import upickle.default.ReadWriter

/** One input of a run: a dataset source, its snapshot label, and a file or directory URI. */
final case class PipelineInput(source: SourceType, snapshot: String, uri: String)

/** What one MapReduce job did. `skipped` jobs had no input file and ran no tasks. */
final case class JobReport(
    name: String,
    skipped: Boolean,
    reduceTasks: Int,
    launchedMaps: Long,
    launchedReduces: Long,
    counters: Map[String, Map[String, Long]]
) {
  def counter(name: String): Long = counters.get(Counters.Group).flatMap(_.get(name)).getOrElse(0L)
  def counter(group: String, name: String): Long =
    counters.get(group).flatMap(_.get(name)).getOrElse(0L)
}

/** The result of one run: job reports, output directories and the team summary. */
final case class PipelineResult(
    runId: String,
    manifestPath: String,
    jobs: Vector[JobReport],
    outputs: Map[String, String],
    largestTeam: Option[TeamStats],
    oversizeTeams: Vector[OversizeTeamReport],
    /**
     * README job 4: the run's largest blocks (size descending), at most `BlockingJob.TopBlocks`.
     */
    largestBlocks: Vector[LargestBlock] = Vector.empty,
    /**
     * README job 4: the largest oversize blocks, at most `BlockingJob.ListedOversizeBlocks`
     * (R8-MINOR-3); every one is in the `reports/oversize-blocks` output.
     */
    oversizeBlocks: Vector[OversizeBlockReport] = Vector.empty,
    /** README job 4: the number of oversize blocks (all of them, listed or not). */
    oversizeBlockCount: Long = 0L,
    /** README job 5: the run's `match-candidates` written per candidate kind (wire value). */
    matchCandidates: Map[String, Long] = Map.empty,
    /** README job 6 for every source (HP2): the largest team and team count per source. */
    largestTeamBySource: Vector[SourceTeamStats] = Vector.empty,
    /** HP3 item 0 (U2-MINOR-4): the number of oversize teams (`oversizeTeams` is capped). */
    oversizeTeamCount: Long = 0L,
    /** HP3: original oversize blocks refined, and the largest few (`refined-block-v1`). */
    refinedBlockCount: Long = 0L,
    refinedBlocks: Vector[RefinedBlockReport] = Vector.empty
) {
  def job(name: String): JobReport = jobs.find(_.name == name).get
}

/** The report written to `counters.json` (`hadoop-run-report-v1`, hadoop-owned report format). */
final case class RunReport(
    format: String,
    runId: String,
    jobs: Map[String, Map[String, Map[String, Long]]],
    skippedJobs: Vector[String],
    reduceTasks: Map[String, Int],
    outputs: Map[String, String],
    largestTeam: Option[TeamStats],
    oversizeTeams: Vector[OversizeTeamReport],
    largestBlocks: Vector[LargestBlock] = Vector.empty,
    /** At most `BlockingJob.ListedOversizeBlocks`, the largest (R8-MINOR-3). */
    oversizeBlocks: Vector[OversizeBlockReport] = Vector.empty,
    /** Every oversize block of the run (additive, R8-MINOR-3). */
    oversizeBlockCount: Long = 0L,
    /** The directory holding every oversize block line (additive, R8-MINOR-3). */
    oversizeBlocksReport: String = "",
    /** README job 6 for every source (additive, HP2): one `source-team-stats-v1` per source. */
    largestTeamBySource: Vector[SourceTeamStats] = Vector.empty,
    /**
     * Every oversize team of the run (additive, HP3 item 0, review U2-MINOR-4): `oversizeTeams`
     * lists at most `MentionTeamsJob.ListedOversizeTeams`, the largest; the report directory holds
     * every one.
     */
    oversizeTeamCount: Long = 0L,
    oversizeTeamsReport: String = "",
    /**
     * Work order HP3 (`refine-then-chunk-v1`, additive): the number of original oversize blocks
     * refined by `candidate-refine`, the largest few (`RefineJob.ListedRefinedBlocks`), and the
     * report directory that holds every `refined-block-v1` line.
     */
    refinedBlockCount: Long = 0L,
    refinedBlocks: Vector[RefinedBlockReport] = Vector.empty,
    refinedBlocksReport: String = ""
) derives ReadWriter

/**
 * The bounded Hadoop pipeline: README job 1 and job 6 as three MapReduce jobs over DBLP inputs,
 * then README job 2 as two MapReduce jobs (`source-normalize`, `source-rekey`) over OpenAlex and
 * Crossref inputs, then README job 2 for ORCID (`orcid-normalize`), then README job 3
 * (`exact-identifiers`) over the occurrence lines of `dblp-extract`, `source-normalize` and
 * `orcid-normalize`, then README job 4 (`candidate-blocking`) over every curated author mention and
 * work of the run, and, under `refine-then-chunk-v1` with an oversize block, `candidate-refine`
 * (README job 4, work order HP3) over job 4's oversize members, then README job 5
 * (`candidate-member-join`, `candidate-pair-features`, `match-candidates`) over the blocks of job 4
 * and `candidate-refine` and the curated records, run in order through `Job.waitForCompletion` (no
 * in-memory shortcut). Jobs without input are skipped. The bracketed numbers below are the run
 * order ([[JobNames]]; HADOOP.md, "Job numbering"), not README job numbers (review R16 S5-MINOR-4).
 *
 * {{{
 * DBLP XML ──[1 dblp-extract]──> works/source=dblp/snapshot=S/run=R/,
 *                                 unsupported-identifiers/source=dblp/snapshot=S/run=R/
 *                                 (+ field-diagnostics report, rejects; attributes to _work)
 * OpenAlex, Crossref JSON Lines ──[2 source-normalize]──> works/source=openalex|crossref/…,
 *                                 unsupported-identifiers/…
 *                                 (+ source-field-diagnostics report, rejects; rekey/ to _work;
 *                                 occurrences to _work)
 *   _work rekey/ ──[3 source-rekey]──> author-mentions/, source-work-attributes/, venues/,
 *                                 institutions/, topics/, work-topics/,
 *                                 source-mention-attributes/ (source=openalex|crossref) (+ rejects)
 *   works (every source), DBLP attributes ──[4 mention-teams]──> mention-teams/…,
 *                                 author-mentions/source=dblp/snapshot=S/…,
 *                                 source-work-attributes/source=dblp/snapshot=S/…
 *                                 (+ oversize-teams, team-stats, team-stats-by-source reports,
 *                                 rejects; work order HP2: teams of every source)
 *   mention-teams ──[5 mention-pairs]──> mention-authorships/…, mention-pair-candidates/…
 *                                 (+ rejects)
 * ORCID summary XML ──[6 orcid-normalize]──> person-records/, unsupported-identifiers/
 *                                 (source=orcid) (+ rejects; occurrences to _work)
 * _work occurrences of dblp-extract, source-normalize, orcid-normalize ──[7 exact-identifiers]──>
 *                                 exact-identifiers/source=k/snapshot=S/run=R/ (+ reports
 *                                 exact-identifier-groups, exact-identifier-conflicts; rejects)
 *                                 (README job 3, work order HP1)
 * author-mentions, works (every source) ──[8 candidate-blocking]──> _work blocks/
 *                                 (+ oversize-blocks and largest-blocks reports, rejects; under
 *                                 refine-then-chunk-v1 also _work oversize-members/, token-sizes/)
 * _work oversize-members/, token-sizes/ ──[9 candidate-refine]──> _work candidate-refine/blocks/
 *                                 (+ refined-blocks report, rejects; work order HP3; skipped
 *                                 under the other policies and when no block is oversize)
 * _work blocks/ (jobs 8 and 9), author-mentions, works, mention-authorships
 *                                 ──[10 candidate-member-join]──> _work members/
 *                                 ──[11 candidate-pair-features]──> _work pairs/
 *                                 ──[12 match-candidates]──> match-candidates/ (+ rejects)
 * }}}
 *
 * Job 1 also writes its occurrence lines to `_work` (`dblp-extract/occurrences/`).
 *
 * Paths (`{root}` = `HadoopConfig.outputRoot`, `R` = `run-<uuid>` of the run ID):
 *   - curated outputs: `CuratedLayout` (CONTRACTS.md section 6.2);
 *   - run manifest: `CuratedLayout.runManifest`, written once before the first job;
 *   - rejects: `{root}/rejects/{job}/run=R/` (`reject-v1`);
 *   - reports: `{root}/reports/hadoop/run=R/` (`counters.json`, `oversize-teams/`, `team-stats/`,
 *     `team-stats-by-source/`, `field-diagnostics/`, `source-field-diagnostics/`,
 *     `oversize-blocks/`, `largest-blocks/`, `refined-blocks/` (HP3), `exact-identifier-groups/`,
 *     `exact-identifier-conflicts/`);
 *   - job working output: `{root}/_work/hadoop/run=R/{job}/` (not data; what remains after
 *     promotion is kept), including `candidate-blocking/blocks/`, and under `refine-then-chunk-v1`
 *     `candidate-blocking/oversize-members/`, `candidate-blocking/token-sizes/` and
 *     `candidate-refine/blocks/` (HP3), each with `_SUCCESS`.
 *
 * Every path contains the run ID (and the snapshot for source-normalized records), so a run never
 * touches another run's files. Nothing is overwritten: the manifest is created with overwrite
 * disabled (a second run with the same run ID and root fails before any job), and every destination
 * directory must be empty. A job's completed part files are moved (output promotion, human decision
 * Option A) from its working output into the destination directory after the job succeeded;
 * `_SUCCESS` is created in each destination last. The driver deletes nothing; Hadoop's committer
 * removes only its own `_temporary/` scratch (HADOOP.md, "Retention and cleanup").
 *
 * Map output is compressed with `DefaultCodec` (zlib; proven with the local runner in package A1);
 * final output is gzip JSON Lines ([[JsonLinesOutputFormat]]); speculative execution is off.
 */
object HadoopPipeline {

  val Stage = "hadoop-ingest"

  /** Every MapReduce job of the pipeline, in run order. */
  val JobNames: Vector[String] = Vector(
    DblpExtractJob.Name,
    // work order HP2: README job 2 runs before the team jobs, which read every source's works
    SourceNormalizeJob.Name,
    SourceRekeyJob.Name,
    MentionTeamsJob.Name,
    MentionPairsJob.Name,
    OrcidNormalizeJob.Name,
    ExactIdentifiersJob.Name,
    BlockingJob.Name,
    // work order HP3: refine-then-chunk-v1 (skipped under the other policies)
    RefineJob.Name,
    CandidateJobs.JoinName,
    CandidateJobs.PairsName,
    CandidateJobs.CandidatesName
  )

  /**
   * Dataset sources the pipeline reads: DBLP (job 1), OpenAlex and Crossref (job 2), ORCID (job 2
   * for ORCID, `orcid-normalize`, work order HP1).
   */
  val Sources: Set[SourceType] =
    Set(SourceType.Dblp, SourceType.Orcid) ++ SourceNormalizeJob.Sources

  val PolicyVersions: Map[String, String] = Map(
    "curated-layout" -> CuratedLayout.Version,
    "title-norm" -> TextNormalization.TitleRuleVersion,
    "name-norm" -> TextNormalization.NameRuleVersion,
    "reject-format" -> RejectRecord.Format,
    "dblp-entity-table" -> DblpEntities.Version,
    "dblp-duplicate-policy" -> DblpExtractJob.DuplicatePolicy,
    "dblp-snapshot-conflict-policy" -> DblpExtractJob.SnapshotConflictPolicy,
    "field-diagnostic-format" -> FieldDiagnostic.Format,
    "partitioner" -> "fnv1a32-shuffle-key-v1",
    "openalex-mapping" -> scholarchain.hadoop.source.OpenAlexNormalizer.MappingVersion,
    "crossref-mapping" -> scholarchain.hadoop.source.CrossrefNormalizer.MappingVersion,
    "crossref-raw-name" -> scholarchain.hadoop.source.CrossrefNormalizer.RawNameRule,
    "source-duplicate-policy" -> SourceNormalizeJob.DuplicatePolicy,
    "source-snapshot-conflict-policy" -> SourceNormalizeJob.SnapshotConflictPolicy,
    "blocking-keys" -> scholarchain.core.normalize.BlockingKeys.Version,
    "candidate-block-format" -> BlockingJob.BlockFormat,
    "refine-key-functions" -> RefineKeys.Functions.mkString(","),
    "refined-block-format" -> RefineJob.RefinedFormat,
    "blocking-partitioner" -> "fnv1a32-group-prefix-v1",
    "feature-set" -> PreliminaryFeatures.Version,
    "candidate-member-format" -> CandidateJobs.MemberFormat,
    "candidate-pair-format" -> CandidateJobs.PairFormat,
    "orcid-mapping" -> scholarchain.hadoop.orcid.OrcidNormalizer.MappingVersion,
    "orcid-raw-name" -> scholarchain.hadoop.orcid.OrcidNormalizer.RawNameRule,
    "noncanonical-rule" -> NonCanonicalIds.RuleVersion,
    "exact-identifier-partitioner" -> "fnv1a32-group-prefix-v1",
    "exact-identifier-report" -> ExactIdentifiersJob.ReportFormat
  )

  private def label(runId: String): String = RunIds.snapshotLabel(runId).toOption.get

  def rejectsDir(root: String, job: String, runId: String): String =
    s"$root/rejects/$job/run=${label(runId)}/"

  def reportsDir(root: String, runId: String): String =
    s"$root/reports/hadoop/run=${label(runId)}/"

  def workDir(root: String, runId: String): String = s"$root/_work/hadoop/run=${label(runId)}"

  private final case class Fail(msg: String) extends Exception(msg)

  private def get[A](e: Either[String, A]): A = e.fold(m => throw Fail(m), identity)

  /**
   * Runs README jobs 1 and 6 (DBLP inputs), README job 2 (OpenAlex and Crossref inputs), README job
   * 2 for ORCID (`orcid-normalize`, ORCID inputs), README job 3 (`exact-identifiers`), README job 4
   * (`candidate-blocking`, then `candidate-refine` under `refine-then-chunk-v1`, HP3) and README
   * job 5 (`candidate-member-join`, `candidate-pair-features`, `match-candidates`), in the order of
   * [[JobNames]] (12 jobs), for `inputs` and returns the job reports, or the first error. `conf`
   * carries the Hadoop settings (`mapreduce.framework.name` and so on).
   */
  def run(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      inputs: Vector[PipelineInput],
      startedAt: Instant,
      codeVersion: String
  ): Either[String, PipelineResult] =
    try Right(runUnsafe(conf, hc, runId, inputs, startedAt, codeVersion))
    catch {
      case Fail(m) => Left(m)
      case NonFatal(e) => Left(s"${e.getClass.getSimpleName}: ${e.getMessage}")
    }

  private def runUnsafe(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      inputs: Vector[PipelineInput],
      startedAt: Instant,
      codeVersion: String
  ): PipelineResult = {
    if (!RunIds.isValid(runId)) throw Fail(s"malformed run ID '$runId'")
    val root = get(CuratedLayout.validateRoot(hc.outputRoot))
    // README job 4 setup (P4-9): an unknown oversize-block policy fails the run before any output
    get(BlockPolicy.parse(hc.oversizeBlockPolicy))
    // work order HX5 (R21 M6-NIT-1): the task-side reader (JobKeys.oversizeTeamThreshold) refuses
    // a threshold below 2; a programmatic caller is refused here too, before any output is written
    if (hc.oversizeTeamThreshold < 2)
      throw Fail(s"oversize-team-threshold must be at least 2, got ${hc.oversizeTeamThreshold}")
    if (inputs.isEmpty) throw Fail("no inputs")
    inputs.foreach { in =>
      if (!Sources.contains(in.source))
        throw Fail(
          s"the Hadoop stage reads DBLP, OpenAlex, Crossref and ORCID, got ${in.source.wire} " +
            s"input ${in.uri}"
        )
      if (!StableIds.isSnapshotLabel(in.snapshot))
        throw Fail(s"malformed snapshot label '${in.snapshot}' for ${in.uri}")
    }
    val rootPath = JobSupport.path(root)
    val fs = rootPath.getFileSystem(conf)
    val sourced = expand(conf, inputs)
    val files = sourced.filter(_._1 == SourceType.Dblp).map(_._2)
    val external = sourced.filter(s => SourceNormalizeJob.Sources.contains(s._1))
    val orcidFiles = sourced.filter(_._1 == SourceType.Orcid)
    val snapshots = files.map(_.snapshot).distinct.sorted

    val manifestPath = get(CuratedLayout.runManifest(root, runId))
    writeOnce(
      fs,
      JobSupport.path(manifestPath),
      Json.canonicalLine(manifest(hc, runId, sourced, startedAt, codeVersion)) + "\n"
    )

    val work = workDir(root, runId)
    val outputs = Map.newBuilder[String, String]
    val reports = reportsDir(root, runId)

    // Job 1 (DBLP inputs only; skipped without them)
    val j1Staging = JobSupport.path(s"$work/${DblpExtractJob.Name}")
    val r1 =
      if (files.isEmpty) skipped(DblpExtractJob.Name, hc)
      else {
        val j1 = configure(
          conf,
          hc,
          runId,
          DblpExtractJob.Name,
          j1Staging,
          files,
          classOf[DblpXmlInputFormat],
          classOf[DblpExtractMapper],
          classOf[DblpExtractReducer],
          Vector(
            Outputs.Works,
            Outputs.Rejects,
            Outputs.Attributes,
            Outputs.Unsupported,
            Outputs.Diagnostics,
            Outputs.Occurrences
          )
        )
        runJob(j1, DblpExtractJob.Name, hc)
      }
    def sourceDir(rt: String, s: String): String =
      get(CuratedLayout.sourceNormalized(root, rt, SourceType.Dblp, s, runId))
    val worksDirs = snapshots.map { s =>
      val d = sourceDir(RecordTypes.Works, s)
      promote(fs, new Path(j1Staging, s"works/snapshot=$s"), d)
      outputs += s"works/$s" -> d
      d
    }
    snapshots.foreach { s =>
      val d = sourceDir(RecordTypes.UnsupportedIdentifiers, s)
      promote(fs, new Path(j1Staging, s"unsupported-identifiers/snapshot=$s"), d)
      outputs += s"${RecordTypes.UnsupportedIdentifiers}/$s" -> d
    }
    if (!r1.skipped) {
      promote(fs, new Path(j1Staging, "field-diagnostics"), s"${reports}field-diagnostics/")
      outputs += "reports/field-diagnostics" -> s"${reports}field-diagnostics/"
      val rej1 = rejectsDir(root, DblpExtractJob.Name, runId)
      promote(fs, new Path(j1Staging, "rejects"), rej1)
      outputs += s"rejects/${DblpExtractJob.Name}" -> rej1
    }

    // README job 2: OpenAlex and Crossref (source-normalize, then source-rekey); skipped without
    // such inputs. Work order HP2: they run before mention-teams, which builds the teams of every
    // source from the curated works (README job 6 for every source, D1 item 7).
    val (r4, r5) = sourceJobs(conf, hc, runId, root, work, reports, external, fs, outputs)
    val externalPairs =
      external.map((s, f) => (s, f.snapshot)).distinct.sortBy((s, l) => (s.wire, l))
    val externalWorksDirs = externalPairs.map((s, l) =>
      get(CuratedLayout.sourceNormalized(root, RecordTypes.Works, s, l, runId))
    )

    // Job mention-teams (works of every source, plus job 1's working output of DBLP attributes)
    val j2Staging = JobSupport.path(s"$work/${MentionTeamsJob.Name}")
    // inputs by role, from the driver's own listing (R2-NIT-3): the mapper compares its split's
    // qualified URI with the attribute list, never a path segment
    def q(u: String): String = JobSupport.qualified(JobSupport.path(u), conf)
    val works =
      (worksDirs ++ externalWorksDirs).flatMap(d => partFiles(fs, JobSupport.path(d))).map(q)
    val attributes = snapshots
      .flatMap(s => partFiles(fs, new Path(j1Staging, DblpExtractJob.attributesBase(s))))
      .map(q)
    val r2 = mentionTeams(conf, hc, runId, works, attributes, j2Staging)
    snapshots.foreach { s =>
      val d = sourceDir(RecordTypes.AuthorMentions, s)
      promote(fs, new Path(j2Staging, s"author-mentions/snapshot=$s"), d)
      outputs += s"author-mentions/$s" -> d
      val a = sourceDir(RecordTypes.SourceWorkAttributes, s)
      promote(fs, new Path(j2Staging, DblpExtractJob.attributesBase(s)), a)
      outputs += s"${RecordTypes.SourceWorkAttributes}/$s" -> a
    }
    val teamsDir = get(CuratedLayout.derived(root, RecordTypes.MentionTeams, runId))
    promote(fs, new Path(j2Staging, "mention-teams"), teamsDir)
    outputs += RecordTypes.MentionTeams -> teamsDir
    promote(fs, new Path(j2Staging, "oversize-teams"), s"${reports}oversize-teams/")
    promote(fs, new Path(j2Staging, "team-stats"), s"${reports}team-stats/")
    promote(fs, new Path(j2Staging, "team-stats-by-source"), s"${reports}team-stats-by-source/")
    outputs += "reports/oversize-teams" -> s"${reports}oversize-teams/"
    outputs += "reports/team-stats-by-source" -> s"${reports}team-stats-by-source/"
    val rej2 = rejectsDir(root, MentionTeamsJob.Name, runId)
    promote(fs, new Path(j2Staging, "rejects"), rej2)
    outputs += s"rejects/${MentionTeamsJob.Name}" -> rej2

    // Job 3
    val j3Staging = JobSupport.path(s"$work/${MentionPairsJob.Name}")
    val teams = partFiles(fs, JobSupport.path(teamsDir)).map(q)
    val r3 = mentionPairs(conf, hc, runId, teams, j3Staging)
    val authorshipsDir = get(CuratedLayout.derived(root, RecordTypes.MentionAuthorships, runId))
    promote(fs, new Path(j3Staging, "mention-authorships"), authorshipsDir)
    outputs += RecordTypes.MentionAuthorships -> authorshipsDir
    val pairsDir = get(CuratedLayout.derived(root, RecordTypes.MentionPairCandidates, runId))
    promote(fs, new Path(j3Staging, "mention-pair-candidates"), pairsDir)
    outputs += RecordTypes.MentionPairCandidates -> pairsDir
    val rej3 = rejectsDir(root, MentionPairsJob.Name, runId)
    promote(fs, new Path(j3Staging, "rejects"), rej3)
    outputs += s"rejects/${MentionPairsJob.Name}" -> rej3

    // README job 2 for ORCID (orcid-normalize, work order HP1); skipped without ORCID inputs
    val rO = orcidJobs(conf, hc, runId, root, work, orcidFiles, fs, outputs)

    // README job 3 (exact-identifiers, work order HP1) over the working occurrence lines that jobs
    // 1, 2 and orcid-normalize wrote for their retained records; skipped when there is none
    val occurrenceDirs: Vector[(String, SourceType, String)] =
      (snapshots.map(s => (DblpExtractJob.Name, SourceType.Dblp, s)) ++
        external.map((s, f) => (SourceNormalizeJob.Name, s, f.snapshot)).distinct ++
        orcidFiles.map((s, f) => (OrcidNormalizeJob.Name, s, f.snapshot)).distinct)
        .sortBy((j, s, l) => (j, s.wire, l))
    val occurrenceInputs = occurrenceDirs.flatMap { (j, s, l) =>
      val d = JobSupport.path(s"$work/$j/${JobSupport.occurrencesBase(s, l)}/")
      // kept working output (input of job 3): complete when _SUCCESS exists, like job 4's blocks
      if (!fs.exists(d) && !fs.mkdirs(d)) throw Fail(s"cannot create $d")
      if (!fs.exists(new Path(d, JsonLinesFiles.SuccessMarker)))
        fs.create(new Path(d, JsonLinesFiles.SuccessMarker), false).close()
      outputs += s"work/occurrences/$j/${s.manifestKey}/$l" -> s"$work/$j/${JobSupport.occurrencesBase(s, l)}/"
      partFiles(fs, d).map(q)
    }
    val xStaging = JobSupport.path(s"$work/${ExactIdentifiersJob.Name}")
    val rX = exactIdentifiers(conf, hc, runId, occurrenceInputs, xStaging)
    if (!rX.skipped) {
      occurrenceDirs.map((_, s, l) => (s, l)).distinct.foreach { (s, l) =>
        val d = get(CuratedLayout.sourceNormalized(root, RecordTypes.ExactIdentifiers, s, l, runId))
        promote(fs, new Path(xStaging, ExactIdentifiersJob.partBase(s, l)), d)
        outputs += s"${RecordTypes.ExactIdentifiers}/${s.manifestKey}/$l" -> d
      }
      Vector("exact-identifier-groups", "exact-identifier-conflicts").foreach { r =>
        promote(fs, new Path(xStaging, r), s"$reports$r/")
        outputs += s"reports/$r" -> s"$reports$r/"
      }
      val rejX = rejectsDir(root, ExactIdentifiersJob.Name, runId)
      promote(fs, new Path(xStaging, "rejects"), rejX)
      outputs += s"rejects/${ExactIdentifiersJob.Name}" -> rejX
    }

    // README job 4 (candidate-blocking) over every curated author-mention and work file of the
    // run, each listed with its role; skipped when there is none
    val curatedPairs =
      (snapshots.map(s => (SourceType.Dblp, s)) ++
        external.map((s, f) => (s, f.snapshot)).distinct).sortBy((s, l) => (s.wire, l))
    val blockingInputs = for {
      (s, l) <- curatedPairs
      (rt, role) <- Vector(
        RecordTypes.AuthorMentions -> BlockingJob.MentionsRole,
        RecordTypes.Works -> BlockingJob.WorksRole
      )
      f <- partFiles(
        fs,
        JobSupport.path(get(CuratedLayout.sourceNormalized(root, rt, s, l, runId)))
      )
    } yield q(f) -> role
    val j6Staging = JobSupport.path(s"$work/${BlockingJob.Name}")
    val r6raw = blocking(conf, hc, runId, blockingInputs, j6Staging)
    val (largestBlocks, (oversizeCount, oversizeBlocks)) =
      if (r6raw.skipped) (Vector.empty[LargestBlock], (0L, Vector.empty[OversizeBlockReport]))
      else {
        promote(fs, new Path(j6Staging, "oversize-blocks"), s"${reports}oversize-blocks/")
        promote(fs, new Path(j6Staging, "largest-blocks"), s"${reports}largest-blocks/")
        outputs += "reports/oversize-blocks" -> s"${reports}oversize-blocks/"
        outputs += "reports/largest-blocks" -> s"${reports}largest-blocks/"
        // the blocks stay in _work/ (input of PD2); _SUCCESS marks them complete
        val blocksDir = s"$work/${BlockingJob.Name}/blocks/"
        val bd = JobSupport.path(blocksDir)
        if (!fs.exists(bd) && !fs.mkdirs(bd)) throw Fail(s"cannot create $blocksDir")
        fs.create(new Path(bd, JsonLinesFiles.SuccessMarker), false).close()
        outputs += "work/candidate-blocks" -> blocksDir
        val rej6 = rejectsDir(root, BlockingJob.Name, runId)
        promote(fs, new Path(j6Staging, "rejects"), rej6)
        outputs += s"rejects/${BlockingJob.Name}" -> rej6
        (
          LargestBlock.top(
            readLines(fs, s"${reports}largest-blocks/")
              .map(upickle.default.read[LargestBlock](_)),
            BlockingJob.TopBlocks
          ),
          // streamed and bounded (R8-MINOR-3): the count and the largest few
          foldLines(fs, s"${reports}oversize-blocks/")(it =>
            OversizeBlockReport.countAndTop(
              it.map(upickle.default.read[OversizeBlockReport](_)),
              BlockingJob.ListedOversizeBlocks
            )
          )
        )
      }
    // the run's largest block size, derived by the driver from the reports (counters only sum)
    val r6 =
      if (r6raw.skipped) r6raw
      else {
        val g = r6raw.counters.getOrElse(BlockingJob.Group, Map.empty) +
          (BlockingJob.LargestBlockSize -> largestBlocks.headOption.map(_.blockSize).getOrElse(0L))
        r6raw.copy(counters = r6raw.counters + (BlockingJob.Group -> g))
      }

    // work order HP3: candidate-refine over the oversize members job 4 handed over under
    // refine-then-chunk-v1; skipped under the other policies or when no block was oversize
    val oversizeMemberFiles =
      if (r6raw.skipped) Vector.empty
      else partFiles(fs, new Path(j6Staging, "oversize-members")).map(q)
    val tokenSizeFiles =
      if (r6raw.skipped) Vector.empty else partFiles(fs, new Path(j6Staging, "token-sizes")).map(q)
    val rRStaging = JobSupport.path(s"$work/${RefineJob.Name}")
    val rRraw = refine(conf, hc, runId, oversizeMemberFiles, tokenSizeFiles, rRStaging)
    if (
      !r6raw.skipped && BlockPolicy
        .parse(hc.oversizeBlockPolicy) == Right(BlockPolicy.RefineThenChunk)
    )
      Vector(
        "work/oversize-members" -> s"$work/${BlockingJob.Name}/oversize-members/",
        "work/title-token-sizes" -> s"$work/${BlockingJob.Name}/token-sizes/"
      ).foreach { (k, d) =>
        val p = JobSupport.path(d)
        if (!fs.exists(p) && !fs.mkdirs(p)) throw Fail(s"cannot create $d")
        fs.create(new Path(p, JsonLinesFiles.SuccessMarker), false).close()
        outputs += k -> d
      }
    val (refinedCount, refinedTop, rR) =
      if (rRraw.skipped) (0L, Vector.empty[RefinedBlockReport], rRraw)
      else {
        promote(fs, new Path(rRStaging, "refined-blocks"), s"${reports}refined-blocks/")
        outputs += "reports/refined-blocks" -> s"${reports}refined-blocks/"
        val bd = new Path(rRStaging, "blocks")
        if (!fs.exists(bd) && !fs.mkdirs(bd)) throw Fail(s"cannot create $bd")
        fs.create(new Path(bd, JsonLinesFiles.SuccessMarker), false).close()
        outputs += "work/refined-blocks" -> s"$work/${RefineJob.Name}/blocks/"
        val rejR = rejectsDir(root, RefineJob.Name, runId)
        promote(fs, new Path(rRStaging, "rejects"), rejR)
        outputs += s"rejects/${RefineJob.Name}" -> rejR
        // streamed and bounded: the count, the largest few, and the two largest sizes
        val (n, top, l1, lw) = foldLines(fs, s"${reports}refined-blocks/")(it =>
          RefinedBlockReport.countAndTop(
            it.map(upickle.default.read[RefinedBlockReport](_)),
            RefineJob.ListedRefinedBlocks
          )
        )
        val g = rRraw.counters.getOrElse(RefineJob.Group, Map.empty) +
          (RefineJob.LargestLevel1Group -> l1) + (RefineJob.LargestWrittenBlock -> lw)
        (n, top, rRraw.copy(counters = rRraw.counters + (RefineJob.Group -> g)))
      }

    // README job 5 (candidate-member-join, candidate-pair-features, match-candidates) over job 4's
    // blocks (and candidate-refine's, HP3) and the curated records the features read; skipped when
    // job 4 was skipped
    val candidateInputs =
      if (r6raw.skipped) Vector.empty
      else
        (partFiles(fs, JobSupport.path(s"$work/${BlockingJob.Name}/blocks/")) ++
          (if (rR.skipped) Vector.empty else partFiles(fs, new Path(rRStaging, "blocks"))))
          .map(f => q(f) -> CandidateJobs.BlocksRole) ++
          blockingInputs.map((u, role) =>
            u -> (if (role == BlockingJob.MentionsRole) CandidateJobs.MentionsRole
                  else CandidateJobs.WorksRole)
          ) ++
          partFiles(fs, JobSupport.path(authorshipsDir)).map(f =>
            q(f) -> CandidateJobs.AuthorshipsRole
          )
    val (r7, r8, r9) = candidateJobs(conf, hc, runId, candidateInputs, work)
    if (!r7.skipped) {
      Vector(CandidateJobs.JoinName, CandidateJobs.PairsName, CandidateJobs.CandidatesName)
        .foreach { j =>
          val d = rejectsDir(root, j, runId)
          promote(fs, JobSupport.path(s"$work/$j/rejects"), d)
          outputs += s"rejects/$j" -> d
        }
      val mcDir = get(CuratedLayout.derived(root, RecordTypes.MatchCandidates, runId))
      promote(
        fs,
        JobSupport.path(s"$work/${CandidateJobs.CandidatesName}/match-candidates"),
        mcDir
      )
      outputs += RecordTypes.MatchCandidates -> mcDir
      // the kept working outputs stay in _work/; _SUCCESS marks them complete (as job 4's blocks)
      Vector(
        "work/candidate-members" -> s"$work/${CandidateJobs.JoinName}/members/",
        "work/candidate-pairs" -> s"$work/${CandidateJobs.PairsName}/pairs/"
      ).foreach { (k, d) =>
        val p = JobSupport.path(d)
        if (!fs.exists(p) && !fs.mkdirs(p)) throw Fail(s"cannot create $d")
        fs.create(new Path(p, JsonLinesFiles.SuccessMarker), false).close()
        outputs += k -> d
      }
    }
    val matchCandidates =
      if (r9.skipped) Map.empty[String, Long]
      else
        Vector(MatchCandidateKind.MentionMention, MatchCandidateKind.WorkWork)
          .map(k =>
            k.wire -> r9.counter(CandidateJobs.CandidatesGroup, CandidateJobs.candidatesOf(k))
          )
          .toMap

    val stats = readLines(fs, s"${reports}team-stats/").map(upickle.default.read[TeamStats](_))
    val largest = stats
      .sortWith { (a, b) =>
        a.maxTeamSize > b.maxTeamSize ||
        (a.maxTeamSize == b.maxTeamSize && IdEncoding.compareUtf8(
          a.sourceWorkId,
          b.sourceWorkId
        ) < 0)
      }
      .headOption
      .map(_.copy(teams = stats.map(_.teams).sum))
    // HP3 item 0 (U2-MINOR-4): streamed and bounded like the oversize blocks (R8-MINOR-3): the
    // count and the largest few; every oversize team stays in reports/oversize-teams/
    val (oversizeTeamCount, oversize) =
      foldLines(fs, s"${reports}oversize-teams/")(it =>
        OversizeTeamReport.countAndTop(
          it.map(upickle.default.read[OversizeTeamReport](_)),
          MentionTeamsJob.ListedOversizeTeams
        )
      )

    val bySource = readLines(fs, s"${reports}team-stats-by-source/")
      .map(upickle.default.read[SourceTeamStats](_))
    val largestBySource = SourceTeamStats.reduce(bySource)

    // run order (HP2): dblp-extract, source-normalize, source-rekey, mention-teams, mention-pairs, …
    val jobs = Vector(r1, r4, r5, r2, r3, rO, rX, r6, rR, r7, r8, r9)
    val out = outputs.result()
    val report = RunReport(
      format = "hadoop-run-report-v1",
      runId = runId,
      jobs = jobs.map(j => j.name -> j.counters).toMap,
      skippedJobs = jobs.filter(_.skipped).map(_.name),
      reduceTasks = jobs.map(j => j.name -> j.reduceTasks).toMap,
      outputs = out,
      largestTeam = largest,
      oversizeTeams = oversize,
      largestBlocks = largestBlocks,
      oversizeBlocks = oversizeBlocks,
      oversizeBlockCount = oversizeCount,
      oversizeBlocksReport = out.getOrElse("reports/oversize-blocks", ""),
      largestTeamBySource = largestBySource,
      oversizeTeamCount = oversizeTeamCount,
      oversizeTeamsReport = out.getOrElse("reports/oversize-teams", ""),
      refinedBlockCount = refinedCount,
      refinedBlocks = refinedTop,
      refinedBlocksReport = out.getOrElse("reports/refined-blocks", "")
    )
    writeOnce(fs, JobSupport.path(s"${reports}counters.json"), Json.canonical(report))
    PipelineResult(
      runId,
      manifestPath,
      jobs,
      out,
      largest,
      oversize,
      largestBlocks,
      oversizeBlocks,
      oversizeCount,
      matchCandidates,
      largestBySource,
      oversizeTeamCount,
      refinedCount,
      refinedTop
    )
  }

  /**
   * README job 5: `candidate-member-join` over (qualified URI, role) inputs, then
   * `candidate-pair-features` over its members and `match-candidates` over its pairs, each writing
   * into `{work}/{job}`; all three skipped when there is no input. Package-visible so tests can
   * rerun the jobs on one run's files (determinism).
   */
  private[hadoop] def candidateJobs(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      inputs: Vector[(String, String)],
      work: String
  ): (JobReport, JobReport, JobReport) =
    if (inputs.isEmpty)
      (
        skipped(CandidateJobs.JoinName, hc),
        skipped(CandidateJobs.PairsName, hc),
        skipped(CandidateJobs.CandidatesName, hc)
      )
    else {
      def files(staging: Path, sub: String): Vector[String] = {
        val fs = staging.getFileSystem(conf)
        partFiles(fs, new Path(staging, sub)).map(f =>
          JobSupport.qualified(JobSupport.path(f), conf)
        )
      }
      val s7 = JobSupport.path(s"$work/${CandidateJobs.JoinName}")
      val r7 = candidateJoin(conf, hc, runId, inputs, s7)

      val s8 = JobSupport.path(s"$work/${CandidateJobs.PairsName}")
      val members = files(s7, "members")
      val r8 =
        if (members.isEmpty) skipped(CandidateJobs.PairsName, hc)
        else candidatePairs(conf, hc, runId, members, s8)

      val s9 = JobSupport.path(s"$work/${CandidateJobs.CandidatesName}")
      val pairs = if (r8.skipped) Vector.empty else files(s8, "pairs")
      val r9 =
        if (pairs.isEmpty) skipped(CandidateJobs.CandidatesName, hc)
        else matchCandidates(conf, hc, runId, pairs, s9)
      (r7, r8, r9)
    }

  private def grouped(j: Job): Unit = {
    j.setPartitionerClass(classOf[GroupPrefixPartitioner])
    j.setGroupingComparatorClass(classOf[GroupPrefixComparator])
  }

  /**
   * Job 5a `candidate-member-join` over (qualified URI, role) inputs, writing into `staging`.
   * Package-visible so tests can run it on crafted inputs (review R9-MINOR-1).
   */
  private[hadoop] def candidateJoin(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      inputs: Vector[(String, String)],
      staging: Path
  ): JobReport = {
    val j = configure(
      conf,
      hc,
      runId,
      CandidateJobs.JoinName,
      staging,
      inputs.map((u, _) => InputFile(u, "")),
      classOf[TextInputFormat],
      classOf[CandidateJoinMapper],
      classOf[CandidateJoinReducer],
      Vector(Outputs.Members, Outputs.Rejects)
    )
    grouped(j)
    CandidateJobs.setRoles(j.getConfiguration, inputs.toMap)
    runJob(j, CandidateJobs.JoinName, hc)
  }

  /**
   * Job 5b `candidate-pair-features` over qualified `candidate-member-v1` files, writing into
   * `staging`. Package-visible so tests can run it on crafted inputs (review R9-MINOR-1).
   */
  private[hadoop] def candidatePairs(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      members: Vector[String],
      staging: Path
  ): JobReport = {
    val j = configure(
      conf,
      hc,
      runId,
      CandidateJobs.PairsName,
      staging,
      members.map(InputFile(_, "")),
      classOf[TextInputFormat],
      classOf[CandidatePairsMapper],
      classOf[CandidatePairsReducer],
      Vector(Outputs.PairOccurrences, Outputs.Rejects)
    )
    grouped(j)
    j.getConfiguration.setInt(BlockingJob.MaxBlockSizeKey, hc.maxBlockSize)
    runJob(j, CandidateJobs.PairsName, hc)
  }

  /**
   * Job 5c `match-candidates` over qualified `candidate-pair-v1` files, writing into `staging`.
   * Package-visible so tests can run it on crafted inputs (review R9-MINOR-1).
   */
  private[hadoop] def matchCandidates(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      pairs: Vector[String],
      staging: Path
  ): JobReport = {
    val j = configure(
      conf,
      hc,
      runId,
      CandidateJobs.CandidatesName,
      staging,
      pairs.map(InputFile(_, "")),
      classOf[TextInputFormat],
      classOf[MatchCandidatesMapper],
      classOf[MatchCandidatesReducer],
      Vector(Outputs.MatchCandidates, Outputs.Rejects)
    )
    grouped(j)
    runJob(j, CandidateJobs.CandidatesName, hc)
  }

  /**
   * MapReduce job `candidate-blocking` (README job 4) over (qualified URI, role) inputs, writing
   * into `staging`; skipped when there is no input. Package-visible so tests can rerun the job on
   * one run's curated files (determinism).
   */
  private[hadoop] def blocking(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      inputs: Vector[(String, String)],
      staging: Path
  ): JobReport =
    if (inputs.isEmpty) skipped(BlockingJob.Name, hc)
    else {
      get(BlockPolicy.parse(hc.oversizeBlockPolicy))
      val j = configure(
        conf,
        hc,
        runId,
        BlockingJob.Name,
        staging,
        inputs.map((u, _) => InputFile(u, "")),
        classOf[TextInputFormat],
        classOf[BlockingMapper],
        classOf[BlockingReducer],
        Vector(
          Outputs.Blocks,
          Outputs.OversizeBlocks,
          Outputs.LargestBlocks,
          Outputs.Rejects,
          Outputs.OversizeMembers,
          Outputs.TokenSizes
        )
      )
      // secondary sort: partition and group by the block, members sorted by entity ID
      j.setPartitionerClass(classOf[GroupPrefixPartitioner])
      j.setGroupingComparatorClass(classOf[GroupPrefixComparator])
      val c = j.getConfiguration
      BlockingJob.setRoles(c, inputs.toMap)
      c.setInt(BlockingJob.MaxBlockSizeKey, hc.maxBlockSize)
      c.set(BlockingJob.PolicyKey, hc.oversizeBlockPolicy)
      c.setInt(BlockingJob.TitlePrefixWordsKey, hc.titlePrefixTokens)
      c.setInt(BlockingJob.TitleWordMinLengthKey, hc.titleTokenMinLength)
      runJob(j, BlockingJob.Name, hc)
    }

  /**
   * MapReduce job `candidate-refine` (work order HP3, `refine-then-chunk-v1`) over job 4's
   * qualified `oversize-member-v1` files, with its `title-token-size-v1` files as side input,
   * writing into `staging`; skipped under another policy or when there is no oversize member.
   * Package-visible for tests (determinism).
   */
  private[hadoop] def refine(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      members: Vector[String],
      tokenSizes: Vector[String],
      staging: Path
  ): JobReport =
    if (
      members.isEmpty ||
      BlockPolicy.parse(hc.oversizeBlockPolicy) != Right(BlockPolicy.RefineThenChunk)
    ) skipped(RefineJob.Name, hc)
    else {
      val j = configure(
        conf,
        hc,
        runId,
        RefineJob.Name,
        staging,
        members.map(InputFile(_, "")),
        classOf[TextInputFormat],
        classOf[RefineMapper],
        classOf[RefineReducer],
        Vector(Outputs.Blocks, Outputs.RefinedBlocks, Outputs.Rejects)
      )
      grouped(j)
      j.getConfiguration.setInt(BlockingJob.MaxBlockSizeKey, hc.maxBlockSize)
      RefineJob.setTokenSizeFiles(j.getConfiguration, tokenSizes)
      runJob(j, RefineJob.Name, hc)
    }

  /**
   * README job 2 over the OpenAlex and Crossref input files: `source-normalize`, promotion of its
   * works, unsupported identifiers, field diagnostics (`reports/…/source-field-diagnostics/`) and
   * rejects, then `source-rekey` over its working records and promotion of author mentions, source
   * work attributes, venues, institutions and topics, per (source, snapshot). Both jobs are skipped
   * (no directories written) when there is no such input.
   */
  private def sourceJobs(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      root: String,
      work: String,
      reports: String,
      external: Vector[(SourceType, InputFile)],
      fs: FileSystem,
      outputs: scala.collection.mutable.Builder[(String, String), Map[String, String]]
  ): (JobReport, JobReport) =
    if (external.isEmpty) (skipped(SourceNormalizeJob.Name, hc), skipped(SourceRekeyJob.Name, hc))
    else {
      val staging = JobSupport.path(s"$work/${SourceNormalizeJob.Name}")
      val r4 = sourceNormalize(conf, hc, runId, external, staging)
      val pairs = external.map((s, f) => (s, f.snapshot)).distinct.sortBy((s, l) => (s.wire, l))
      def dest(rt: String, s: SourceType, l: String): String =
        get(CuratedLayout.sourceNormalized(root, rt, s, l, runId))
      pairs.foreach { (s, l) =>
        Vector(RecordTypes.Works, RecordTypes.UnsupportedIdentifiers).foreach { rt =>
          val d = dest(rt, s, l)
          promote(fs, new Path(staging, SourceNormalizeJob.partBase(rt, s, l)), d)
          outputs += s"$rt/${s.manifestKey}/$l" -> d
        }
      }
      promote(fs, new Path(staging, "field-diagnostics"), s"${reports}source-field-diagnostics/")
      outputs += "reports/source-field-diagnostics" -> s"${reports}source-field-diagnostics/"
      val rej4 = rejectsDir(root, SourceNormalizeJob.Name, runId)
      promote(fs, new Path(staging, "rejects"), rej4)
      outputs += s"rejects/${SourceNormalizeJob.Name}" -> rej4

      val rekeyStaging = JobSupport.path(s"$work/${SourceRekeyJob.Name}")
      val rekeyInputs = for {
        (s, l) <- pairs
        rt <- SourceNormalizeJob.RekeyTypes
        f <- partFiles(fs, new Path(staging, SourceNormalizeJob.rekeyBase(rt, s, l)))
      } yield JobSupport.qualified(JobSupport.path(f), conf) -> rt
      val r5 = sourceRekey(conf, hc, runId, rekeyInputs, rekeyStaging)
      pairs.foreach { (s, l) =>
        SourceNormalizeJob.RekeyTypes.foreach { rt =>
          val d = dest(rt, s, l)
          promote(fs, new Path(rekeyStaging, SourceNormalizeJob.partBase(rt, s, l)), d)
          outputs += s"$rt/${s.manifestKey}/$l" -> d
        }
      }
      val rej5 = rejectsDir(root, SourceRekeyJob.Name, runId)
      promote(fs, new Path(rekeyStaging, "rejects"), rej5)
      outputs += s"rejects/${SourceRekeyJob.Name}" -> rej5
      (r4, r5)
    }

  /** MapReduce job `source-normalize` (README job 2) over (source, file) inputs. */
  private[hadoop] def sourceNormalize(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      inputs: Vector[(SourceType, InputFile)],
      staging: Path
  ): JobReport = {
    val j = configure(
      conf,
      hc,
      runId,
      SourceNormalizeJob.Name,
      staging,
      inputs.map(_._2),
      classOf[TextInputFormat],
      classOf[SourceNormalizeMapper],
      classOf[SourceNormalizeReducer],
      Vector(
        Outputs.Works,
        Outputs.Unsupported,
        Outputs.Rekey,
        Outputs.Diagnostics,
        Outputs.Rejects,
        Outputs.Occurrences
      )
    )
    JobKeys.setInputSources(j.getConfiguration, inputs.map((s, f) => f.uri -> s.wire).toMap)
    runJob(j, SourceNormalizeJob.Name, hc)
  }

  /**
   * README job 2 for ORCID (`orcid-normalize`, work order HP1) over the ORCID input files, then
   * promotion of its person records and unsupported identifiers per snapshot and of its rejects.
   * Its occurrence lines stay in `_work/` (input of README job 3). Skipped without ORCID input.
   */
  private def orcidJobs(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      root: String,
      work: String,
      files: Vector[(SourceType, InputFile)],
      fs: FileSystem,
      outputs: scala.collection.mutable.Builder[(String, String), Map[String, String]]
  ): JobReport =
    if (files.isEmpty) skipped(OrcidNormalizeJob.Name, hc)
    else {
      val staging = JobSupport.path(s"$work/${OrcidNormalizeJob.Name}")
      val r = orcidNormalize(conf, hc, runId, files.map(_._2), staging)
      files.map(_._2.snapshot).distinct.sorted.foreach { l =>
        Vector(RecordTypes.PersonRecords, RecordTypes.UnsupportedIdentifiers).foreach { rt =>
          val d = get(CuratedLayout.sourceNormalized(root, rt, SourceType.Orcid, l, runId))
          promote(fs, new Path(staging, OrcidNormalizeJob.partBase(rt, l)), d)
          outputs += s"$rt/${SourceType.Orcid.manifestKey}/$l" -> d
        }
      }
      val rej = rejectsDir(root, OrcidNormalizeJob.Name, runId)
      promote(fs, new Path(staging, "rejects"), rej)
      outputs += s"rejects/${OrcidNormalizeJob.Name}" -> rej
      r
    }

  /** MapReduce job `orcid-normalize` over ORCID input files. Package-visible for tests. */
  private[hadoop] def orcidNormalize(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      files: Vector[InputFile],
      staging: Path
  ): JobReport = {
    val j = configure(
      conf,
      hc,
      runId,
      OrcidNormalizeJob.Name,
      staging,
      files,
      classOf[scholarchain.hadoop.orcid.OrcidXmlInputFormat],
      classOf[OrcidNormalizeMapper],
      classOf[OrcidNormalizeReducer],
      Vector(Outputs.Persons, Outputs.Unsupported, Outputs.Occurrences, Outputs.Rejects)
    )
    runJob(j, OrcidNormalizeJob.Name, hc)
  }

  /**
   * README job 3 (`exact-identifiers`, work order HP1) over qualified occurrence files, writing
   * into `staging`; skipped when there is none. Partitioned and grouped by `<namespace>:<value>`
   * (`GroupPrefixPartitioner`, `GroupPrefixComparator`). Package-visible for tests (determinism).
   */
  private[hadoop] def exactIdentifiers(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      inputs: Vector[String],
      staging: Path
  ): JobReport =
    if (inputs.isEmpty) skipped(ExactIdentifiersJob.Name, hc)
    else {
      val j = configure(
        conf,
        hc,
        runId,
        ExactIdentifiersJob.Name,
        staging,
        inputs.map(InputFile(_, "")),
        classOf[TextInputFormat],
        classOf[ExactIdentifiersMapper],
        classOf[ExactIdentifiersReducer],
        Vector(Outputs.ExactIds, Outputs.LargestIdGroups, Outputs.IdConflicts, Outputs.Rejects)
      )
      grouped(j)
      runJob(j, ExactIdentifiersJob.Name, hc)
    }

  /** MapReduce job `source-rekey` over (qualified URI, record type) inputs; skipped when empty. */
  private[hadoop] def sourceRekey(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      inputs: Vector[(String, String)],
      staging: Path
  ): JobReport =
    if (inputs.isEmpty) skipped(SourceRekeyJob.Name, hc)
    else {
      val j = configure(
        conf,
        hc,
        runId,
        SourceRekeyJob.Name,
        staging,
        inputs.map((u, _) => InputFile(u, "")),
        classOf[TextInputFormat],
        classOf[SourceRekeyMapper],
        classOf[SourceRekeyReducer],
        Vector(Outputs.Rekey, Outputs.Rejects)
      )
      JobKeys.setRekeyInputs(j.getConfiguration, inputs.toMap)
      runJob(j, SourceRekeyJob.Name, hc)
    }

  /**
   * MapReduce job 2 (`mention-teams`) over qualified input URIs, writing into `staging`; skipped
   * when there is no input. `attributes` are job 1's source-work-attribute files, every other input
   * is in `works` (R2-NIT-3). Used by [[run]]; package-visible so tests can run the job on crafted
   * inputs through the same configuration.
   */
  private[hadoop] def mentionTeams(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      works: Vector[String],
      attributes: Vector[String],
      staging: Path
  ): JobReport =
    if (works.isEmpty && attributes.isEmpty) skipped(MentionTeamsJob.Name, hc)
    else {
      val j = configure(
        conf,
        hc,
        runId,
        MentionTeamsJob.Name,
        staging,
        (works ++ attributes).map(p => InputFile(p, "")),
        classOf[TextInputFormat],
        classOf[MentionTeamsMapper],
        classOf[MentionTeamsReducer],
        Vector(
          Outputs.AuthorMentions,
          Outputs.Attributes,
          Outputs.Teams,
          Outputs.Oversize,
          Outputs.TeamStats,
          Outputs.Rejects
        )
      )
      JobKeys.setAttributeInputs(j.getConfiguration, attributes)
      runJob(j, MentionTeamsJob.Name, hc)
    }

  /** MapReduce job 3 (`mention-pairs`) over qualified team-file URIs; see [[mentionTeams]]. */
  private[hadoop] def mentionPairs(
      conf: Configuration,
      hc: HadoopConfig,
      runId: String,
      teams: Vector[String],
      staging: Path
  ): JobReport =
    if (teams.isEmpty) skipped(MentionPairsJob.Name, hc)
    else {
      val j = configure(
        conf,
        hc,
        runId,
        MentionPairsJob.Name,
        staging,
        teams.map(p => InputFile(p, "")),
        classOf[TextInputFormat],
        classOf[MentionPairsMapper],
        classOf[MentionPairsReducer],
        Vector(Outputs.Authorships, Outputs.Pairs, Outputs.Rejects)
      )
      runJob(j, MentionPairsJob.Name, hc)
    }

  /** The run manifest (CONTRACTS.md section 3.7 and 6.1), validated before it is written. */
  def manifest(
      hc: HadoopConfig,
      runId: String,
      files: Vector[(SourceType, InputFile)],
      startedAt: Instant,
      codeVersion: String
  ): RunManifest = {
    val runInputs = files.map((s, f) => RunInput(s, f.snapshot, f.uri))
    val ds = IdEncoding.sortedDistinct(
      runInputs.map(i => get(StableIds.datasetSnapshot(i.sourceType, i.snapshot)))
    )
    val params = Map(
      "output-root" -> hc.outputRoot,
      "oversize-team-threshold" -> hc.oversizeTeamThreshold.toString,
      "max-block-size" -> hc.maxBlockSize.toString,
      "oversize-block-policy" -> hc.oversizeBlockPolicy,
      // HX4 (W2-NIT-1): the refine level order (free-form parameters; core checks keys only)
      "refine-work-levels" -> RefineKeys.WorkLevels,
      "refine-mention-levels" -> RefineKeys.MentionLevels,
      "reduce-tasks" -> hc.reduceTasks.toString,
      "blocking.title-prefix-words" -> hc.titlePrefixTokens.toString,
      "blocking.title-word-min-length" -> hc.titleTokenMinLength.toString
    ) ++ JobNames.map(j => s"job-reduce-tasks.$j" -> hc.reduceTasksFor(j).toString)
    val m = RunManifest(
      runId = runId,
      schemaVersion = SchemaVersions.Current,
      stage = Stage,
      codeVersion = codeVersion,
      startedAt = DateTimeFormatter.ISO_INSTANT.format(startedAt.truncatedTo(ChronoUnit.SECONDS)),
      inputs = runInputs,
      parentRunIds = Vector.empty,
      policyVersions = PolicyVersions,
      parameters = params,
      provenance = Provenance(
        sourceType = SourceType.ScholarChain,
        snapshot = label(runId),
        sourceRecordIds = ds,
        runId = runId,
        schemaVersion = SchemaVersions.Current,
        upstreamSnapshots = runInputs
          .map(i => SnapshotRef(i.sourceType, i.snapshot))
          .distinct
          .sortBy(r => (r.snapshot, r.sourceType.wire)),
        policyVersion = None
      )
    )
    import Validators.given
    Validation
      .validate(m)
      .left
      .foreach(e => throw Fail(s"invalid run manifest: ${e.mkString("; ")}"))
    m
  }

  /**
   * Input files with their source: each file URI as given, each directory's data files (names not
   * `_`/`.`). Input URIs are parsed as URIs (R3-NIT-1), so a path with a space or `%` must be
   * percent-encoded (`a%20b`); glob characters are not supported.
   */
  private def expand(
      conf: Configuration,
      inputs: Vector[PipelineInput]
  ): Vector[(SourceType, InputFile)] = {
    val all = inputs.flatMap { in =>
      val p = JobSupport.path(in.uri)
      val fs = p.getFileSystem(conf)
      if (!fs.exists(p)) throw Fail(s"input does not exist: ${in.uri}")
      val st = fs.getFileStatus(p)
      val paths =
        if (st.isDirectory)
          fs.listStatus(p).toVector.filter(_.isFile).map(_.getPath).filterNot { q =>
            q.getName.startsWith("_") || q.getName.startsWith(".")
          }
        else Vector(st.getPath)
      paths.map(q => in.source -> InputFile(JobSupport.qualified(q, conf), in.snapshot))
    }
    val dup = all.groupBy(_._2.uri).collect { case (u, xs) if xs.size > 1 => u }
    if (dup.nonEmpty)
      throw Fail(s"input files listed more than once: ${dup.toVector.sorted.mkString(", ")}")
    all.sortBy(_._2.uri)
  }

  private def configure(
      base: Configuration,
      hc: HadoopConfig,
      runId: String,
      name: String,
      staging: Path,
      files: Vector[InputFile],
      inputFormat: Class[? <: InputFormat[?, ?]],
      mapper: Class[? <: Mapper[?, ?, ?, ?]],
      reducer: Class[? <: Reducer[?, ?, ?, ?]],
      namedOutputs: Vector[String]
  ): Job = {
    val conf = new Configuration(base)
    conf.set(JobKeys.RunId, runId)
    conf.setInt(JobKeys.OversizeTeamThreshold, hc.oversizeTeamThreshold)
    JobKeys.setInputs(conf, files)
    conf.setBoolean("mapreduce.map.output.compress", true)
    conf.setClass(
      "mapreduce.map.output.compress.codec",
      classOf[DefaultCodec],
      classOf[CompressionCodec]
    )
    conf.setBoolean("mapreduce.map.speculative", false)
    conf.setBoolean("mapreduce.reduce.speculative", false)
    val job = Job.getInstance(conf, s"scholarchain-$name-${label(runId)}")
    job.setJarByClass(classOf[DblpExtractMapper])
    job.setInputFormatClass(inputFormat)
    job.setMapperClass(mapper)
    job.setReducerClass(reducer)
    job.setPartitionerClass(classOf[StableKeyPartitioner])
    job.setMapOutputKeyClass(classOf[Text])
    job.setMapOutputValueClass(classOf[Text])
    job.setOutputKeyClass(classOf[NullWritable])
    job.setOutputValueClass(classOf[Text])
    job.setNumReduceTasks(hc.reduceTasksFor(name))
    files.foreach(f => FileInputFormat.addInputPath(job, JobSupport.path(f.uri)))
    LazyOutputFormat.setOutputFormatClass(job, classOf[JsonLinesOutputFormat])
    namedOutputs.foreach { n =>
      MultipleOutputs.addNamedOutput(
        job,
        n,
        classOf[JsonLinesOutputFormat],
        classOf[NullWritable],
        classOf[Text]
      )
    }
    FileOutputFormat.setOutputPath(job, staging)
    job
  }

  private val ReportedTaskCounters = Vector(
    TaskCounter.MAP_INPUT_RECORDS,
    TaskCounter.MAP_OUTPUT_RECORDS,
    TaskCounter.REDUCE_INPUT_GROUPS,
    TaskCounter.REDUCE_INPUT_RECORDS
  )

  private def runJob(job: Job, name: String, hc: HadoopConfig): JobReport = {
    if (!job.waitForCompletion(false))
      throw Fail(s"job $name failed: ${job.getStatus.getFailureInfo}")
    val c = job.getCounters
    val ours = c.getGroupNames.asScala.toVector
      .filter(_.startsWith(Counters.Group))
      .map { g =>
        g -> c.getGroup(g).iterator().asScala.map(x => x.getName -> x.getValue).toMap
      }
      .toMap
    val required = Counters.Required.map(_ -> 0L).toMap ++ ours.getOrElse(Counters.Group, Map.empty)
    val task = ReportedTaskCounters.map(t => t.name -> c.findCounter(t).getValue).toMap
    JobReport(
      name = name,
      skipped = false,
      reduceTasks = hc.reduceTasksFor(name),
      launchedMaps = c.findCounter(JobCounter.TOTAL_LAUNCHED_MAPS).getValue,
      launchedReduces = c.findCounter(JobCounter.TOTAL_LAUNCHED_REDUCES).getValue,
      counters = ours + (Counters.Group -> required) + ("TaskCounter" -> task)
    )
  }

  private def skipped(name: String, hc: HadoopConfig): JobReport =
    JobReport(
      name,
      skipped = true,
      hc.reduceTasksFor(name),
      0L,
      0L,
      Map(Counters.Group -> Counters.Required.map(_ -> 0L).toMap)
    )

  private val PartName = "^part-r-[0-9]{5}\\.jsonl\\.gz$".r

  private def partFiles(fs: FileSystem, dir: Path): Vector[String] =
    if (!fs.exists(dir)) Vector.empty
    else
      fs.listStatus(dir)
        .toVector
        .filter(s => s.isFile && PartName.matches(s.getPath.getName))
        .map(s => s.getPath.toUri.toString)
        .sorted

  /**
   * Moves the part files of `staging` (if it exists) into `dest`, which must be empty or absent,
   * then creates `dest/_SUCCESS`.
   */
  private def promote(fs: FileSystem, staging: Path, dest: String): Unit = {
    val d = JobSupport.path(dest)
    if (fs.exists(d) && fs.listStatus(d).nonEmpty)
      throw Fail(s"destination $dest is not empty; a run never overwrites output")
    if (!fs.mkdirs(d)) throw Fail(s"cannot create $dest")
    val parts =
      if (!fs.exists(staging)) Vector.empty
      else
        fs.listStatus(staging)
          .toVector
          .filter(s => s.isFile && PartName.matches(s.getPath.getName))
          .map(_.getPath)
          .sortBy(_.getName)
    parts.foreach { p =>
      if (!fs.rename(p, new Path(d, p.getName))) throw Fail(s"cannot move $p to $dest")
    }
    fs.create(new Path(d, JsonLinesFiles.SuccessMarker), false).close()
  }

  private def writeOnce(fs: FileSystem, p: Path, content: String): Unit = {
    if (fs.exists(p)) throw Fail(s"$p already exists; it is written once and never rewritten")
    val out = fs.create(p, false)
    try out.write(content.getBytes(StandardCharsets.UTF_8))
    finally out.close()
  }

  /**
   * `f` applied to the lines of every part file of `dir`, streamed file by file (one reader open at
   * a time, closed when its file is exhausted or `f` returns).
   */
  private def foldLines[A](fs: FileSystem, dir: String)(f: Iterator[String] => A): A = {
    val files = partFiles(fs, JobSupport.path(dir)).iterator
    var open: BufferedReader = null
    def close(): Unit = if (open != null) { open.close(); open = null }
    val lines = new Iterator[String] {
      private var nextLine: String = null
      private def advance(): Unit =
        while (nextLine == null && (open != null || files.hasNext)) {
          if (open == null)
            open = new BufferedReader(
              new InputStreamReader(
                new GZIPInputStream(fs.open(JobSupport.path(files.next()))),
                StandardCharsets.UTF_8
              )
            )
          nextLine = open.readLine()
          if (nextLine == null) close()
        }
      override def hasNext: Boolean = { advance(); nextLine != null }
      override def next(): String = {
        advance()
        if (nextLine == null) throw new NoSuchElementException("no more lines")
        val s = nextLine
        nextLine = null
        s
      }
    }
    try f(lines)
    finally close()
  }

  private def readLines(fs: FileSystem, dir: String): Vector[String] =
    partFiles(fs, JobSupport.path(dir)).flatMap { f =>
      val r = new BufferedReader(
        new InputStreamReader(
          new GZIPInputStream(fs.open(JobSupport.path(f))),
          StandardCharsets.UTF_8
        )
      )
      try Iterator.continually(r.readLine()).takeWhile(_ != null).toVector
      finally r.close()
    }
}
