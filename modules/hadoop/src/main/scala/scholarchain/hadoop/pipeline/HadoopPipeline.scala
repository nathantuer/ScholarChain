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
    oversizeTeams: Vector[OversizeTeamReport]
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
    oversizeTeams: Vector[OversizeTeamReport]
) derives ReadWriter

/**
 * The bounded Hadoop pipeline of package B: job 1 and job 6 as three MapReduce jobs, run in order
 * through `Job.waitForCompletion` (no in-memory shortcut).
 *
 * {{{
 * DBLP XML ──[1 dblp-extract]──> works/source=dblp/snapshot=S/run=R/          (+ rejects)
 *   works ──[2 mention-teams]──> mention-teams/…, author-mentions/source=dblp/snapshot=S/…
 *                                 (+ oversize-teams and team-stats reports, rejects)
 *   mention-teams ──[3 mention-pairs]──> mention-authorships/…, mention-pair-candidates/…
 *                                 (+ rejects)
 * }}}
 *
 * Paths (`{root}` = `HadoopConfig.outputRoot`, `R` = `run-<uuid>` of the run ID):
 *   - curated outputs: `CuratedLayout` (CONTRACTS.md section 6.2);
 *   - run manifest: `CuratedLayout.runManifest`, written once before the first job;
 *   - rejects: `{root}/rejects/{job}/run=R/` (`reject-v1`);
 *   - reports: `{root}/reports/hadoop/run=R/` (`counters.json`, `oversize-teams/`, `team-stats/`);
 *   - job working output: `{root}/_work/hadoop/run=R/{job}/` (not data; kept for inspection).
 *
 * Every path contains the run ID (and the snapshot for source-normalized records), so a run never
 * touches another run's files. Nothing is overwritten or deleted: the manifest is created with
 * overwrite disabled (a second run with the same run ID and root fails before any job), and every
 * destination directory must be empty. A job's files are moved from its working output into the
 * destination directory after the job succeeded; `_SUCCESS` is created in each destination last.
 *
 * Map output is compressed with `DefaultCodec` (zlib; proven with the local runner in package A1);
 * final output is gzip JSON Lines ([[JsonLinesOutputFormat]]); speculative execution is off.
 */
object HadoopPipeline {

  val Stage = "hadoop-dblp"

  val PolicyVersions: Map[String, String] = Map(
    "curated-layout" -> CuratedLayout.Version,
    "title-norm" -> TextNormalization.TitleRuleVersion,
    "name-norm" -> TextNormalization.NameRuleVersion,
    "reject-format" -> RejectRecord.Format,
    "dblp-entity-table" -> DblpEntities.Version,
    "dblp-duplicate-policy" -> DblpExtractJob.DuplicatePolicy,
    "partitioner" -> "fnv1a32-shuffle-key-v1"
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
   * Runs jobs 1 and 6 for `inputs` (DBLP only in package B) and returns the job reports, or the
   * first error. `conf` carries the Hadoop settings (`mapreduce.framework.name` and so on).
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
    if (inputs.isEmpty) throw Fail("no inputs")
    inputs.foreach { in =>
      if (in.source != SourceType.Dblp)
        throw Fail(s"package B reads DBLP only, got ${in.source.wire} input ${in.uri}")
      if (!StableIds.isSnapshotLabel(in.snapshot))
        throw Fail(s"malformed snapshot label '${in.snapshot}' for ${in.uri}")
    }
    val rootPath = new Path(root)
    val fs = rootPath.getFileSystem(conf)
    val files = expand(conf, inputs)
    val snapshots = files.map(_.snapshot).distinct.sorted

    val manifestPath = get(CuratedLayout.runManifest(root, runId))
    writeOnce(
      fs,
      new Path(manifestPath),
      Json.canonicalLine(manifest(hc, runId, files, startedAt, codeVersion)) + "\n"
    )

    val work = workDir(root, runId)
    val outputs = Map.newBuilder[String, String]

    // Job 1
    val j1Staging = new Path(s"$work/${DblpExtractJob.Name}")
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
      Vector(Outputs.Works, Outputs.Rejects)
    )
    val r1 = runJob(j1, DblpExtractJob.Name, hc)
    val worksDirs = snapshots.map { s =>
      val d =
        get(CuratedLayout.sourceNormalized(root, RecordTypes.Works, SourceType.Dblp, s, runId))
      promote(fs, new Path(j1Staging, s"works/snapshot=$s"), d)
      outputs += s"works/$s" -> d
      d
    }
    val rej1 = rejectsDir(root, DblpExtractJob.Name, runId)
    promote(fs, new Path(j1Staging, "rejects"), rej1)
    outputs += s"rejects/${DblpExtractJob.Name}" -> rej1

    // Job 2
    val j2Staging = new Path(s"$work/${MentionTeamsJob.Name}")
    val works = worksDirs.flatMap(d => partFiles(fs, new Path(d)))
    val r2 =
      if (works.isEmpty) skipped(MentionTeamsJob.Name, hc)
      else {
        val j = configure(
          conf,
          hc,
          runId,
          MentionTeamsJob.Name,
          j2Staging,
          works.map(p => InputFile(p, "")),
          classOf[TextInputFormat],
          classOf[MentionTeamsMapper],
          classOf[MentionTeamsReducer],
          Vector(
            Outputs.AuthorMentions,
            Outputs.Teams,
            Outputs.Oversize,
            Outputs.TeamStats,
            Outputs.Rejects
          )
        )
        runJob(j, MentionTeamsJob.Name, hc)
      }
    snapshots.foreach { s =>
      val d = get(
        CuratedLayout.sourceNormalized(root, RecordTypes.AuthorMentions, SourceType.Dblp, s, runId)
      )
      promote(fs, new Path(j2Staging, s"author-mentions/snapshot=$s"), d)
      outputs += s"author-mentions/$s" -> d
    }
    val teamsDir = get(CuratedLayout.derived(root, RecordTypes.MentionTeams, runId))
    promote(fs, new Path(j2Staging, "mention-teams"), teamsDir)
    outputs += RecordTypes.MentionTeams -> teamsDir
    val reports = reportsDir(root, runId)
    promote(fs, new Path(j2Staging, "oversize-teams"), s"${reports}oversize-teams/")
    promote(fs, new Path(j2Staging, "team-stats"), s"${reports}team-stats/")
    outputs += "reports/oversize-teams" -> s"${reports}oversize-teams/"
    val rej2 = rejectsDir(root, MentionTeamsJob.Name, runId)
    promote(fs, new Path(j2Staging, "rejects"), rej2)
    outputs += s"rejects/${MentionTeamsJob.Name}" -> rej2

    // Job 3
    val j3Staging = new Path(s"$work/${MentionPairsJob.Name}")
    val teams = partFiles(fs, new Path(teamsDir))
    val r3 =
      if (teams.isEmpty) skipped(MentionPairsJob.Name, hc)
      else {
        val j = configure(
          conf,
          hc,
          runId,
          MentionPairsJob.Name,
          j3Staging,
          teams.map(p => InputFile(p, "")),
          classOf[TextInputFormat],
          classOf[MentionPairsMapper],
          classOf[MentionPairsReducer],
          Vector(Outputs.Authorships, Outputs.Pairs, Outputs.Rejects)
        )
        runJob(j, MentionPairsJob.Name, hc)
      }
    val authorshipsDir = get(CuratedLayout.derived(root, RecordTypes.MentionAuthorships, runId))
    promote(fs, new Path(j3Staging, "mention-authorships"), authorshipsDir)
    outputs += RecordTypes.MentionAuthorships -> authorshipsDir
    val pairsDir = get(CuratedLayout.derived(root, RecordTypes.MentionPairCandidates, runId))
    promote(fs, new Path(j3Staging, "mention-pair-candidates"), pairsDir)
    outputs += RecordTypes.MentionPairCandidates -> pairsDir
    val rej3 = rejectsDir(root, MentionPairsJob.Name, runId)
    promote(fs, new Path(j3Staging, "rejects"), rej3)
    outputs += s"rejects/${MentionPairsJob.Name}" -> rej3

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
    val oversize =
      readLines(fs, s"${reports}oversize-teams/").map(upickle.default.read[OversizeTeamReport](_))

    val jobs = Vector(r1, r2, r3)
    val out = outputs.result()
    val report = RunReport(
      format = "hadoop-run-report-v1",
      runId = runId,
      jobs = jobs.map(j => j.name -> j.counters).toMap,
      skippedJobs = jobs.filter(_.skipped).map(_.name),
      reduceTasks = jobs.map(j => j.name -> j.reduceTasks).toMap,
      outputs = out,
      largestTeam = largest,
      oversizeTeams = oversize
    )
    writeOnce(fs, new Path(s"${reports}counters.json"), Json.canonical(report))
    PipelineResult(runId, manifestPath, jobs, out, largest, oversize)
  }

  /** The run manifest (CONTRACTS.md section 3.7 and 6.1), validated before it is written. */
  def manifest(
      hc: HadoopConfig,
      runId: String,
      files: Vector[InputFile],
      startedAt: Instant,
      codeVersion: String
  ): RunManifest = {
    val runInputs = files.map(f => RunInput(SourceType.Dblp, f.snapshot, f.uri))
    val ds = IdEncoding.sortedDistinct(
      runInputs.map(i => get(StableIds.datasetSnapshot(i.sourceType, i.snapshot)))
    )
    val params = Map(
      "output-root" -> hc.outputRoot,
      "oversize-team-threshold" -> hc.oversizeTeamThreshold.toString,
      "max-block-size" -> hc.maxBlockSize.toString,
      "oversize-block-policy" -> hc.oversizeBlockPolicy,
      "reduce-tasks" -> hc.reduceTasks.toString,
      "blocking.title-prefix-words" -> hc.titlePrefixTokens.toString,
      "blocking.title-word-min-length" -> hc.titleTokenMinLength.toString
    ) ++ Vector(DblpExtractJob.Name, MentionTeamsJob.Name, MentionPairsJob.Name).map(j =>
      s"job-reduce-tasks.$j" -> hc.reduceTasksFor(j).toString
    )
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
          .sortBy(_.snapshot),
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

  /** Input files: each file URI as given, each directory's data files (names not `_`/`.`). */
  private def expand(conf: Configuration, inputs: Vector[PipelineInput]): Vector[InputFile] = {
    val all = inputs.flatMap { in =>
      val p = new Path(in.uri)
      val fs = p.getFileSystem(conf)
      if (!fs.exists(p)) throw Fail(s"input does not exist: ${in.uri}")
      val st = fs.getFileStatus(p)
      val paths =
        if (st.isDirectory)
          fs.listStatus(p).toVector.filter(_.isFile).map(_.getPath).filterNot { q =>
            q.getName.startsWith("_") || q.getName.startsWith(".")
          }
        else Vector(st.getPath)
      paths.map(q => InputFile(JobSupport.qualified(q, conf), in.snapshot))
    }
    val dup = all.groupBy(_.uri).collect { case (u, xs) if xs.size > 1 => u }
    if (dup.nonEmpty)
      throw Fail(s"input files listed more than once: ${dup.toVector.sorted.mkString(", ")}")
    all.sortBy(_.uri)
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
    files.foreach(f => FileInputFormat.addInputPath(job, new Path(f.uri)))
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
    val d = new Path(dest)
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

  private def readLines(fs: FileSystem, dir: String): Vector[String] =
    partFiles(fs, new Path(dir)).flatMap { f =>
      val r = new BufferedReader(
        new InputStreamReader(new GZIPInputStream(fs.open(new Path(f))), StandardCharsets.UTF_8)
      )
      try Iterator.continually(r.readLine()).takeWhile(_ != null).toVector
      finally r.close()
    }
}
