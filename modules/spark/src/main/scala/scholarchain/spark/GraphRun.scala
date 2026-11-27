package scholarchain.spark

import java.nio.charset.StandardCharsets

import scala.util.control.NonFatal

import org.apache.hadoop.conf.Configuration
import org.apache.spark.SparkConf
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.{DataFrame, SparkSession}

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.Json
import scholarchain.core.layout.{GraphLayout, RunCompletion}
import scholarchain.core.model.*
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given

/**
 * A run failure with its exit code: 2 for usage and configuration errors, 1 for everything else.
 */
final case class RunFailure(code: Int, messages: Vector[String])

/**
 * The graph run entry point (work order S1 items 1, 2 and 4). Spark is `Provided`, so a local run
 * goes through `sparkAnalytics/Test/runMain scholarchain.spark.GraphRun ...`.
 *
 * Order: arguments and configuration (exit 2 on error); refusal when the graph run already exists;
 * input discovery (D4-5; exit 1, nothing written under the graph root); SparkSession; readers; job
 * 1; staged writes under `{graph root}/_work/run=run-<uuid>/staging/`; reports and the run
 * manifest; publication by rename into the `GraphLayout` folders; the `_RUN_COMPLETE.json` marker
 * last; removal of the run's `_work/` folder. Publication semantics: SPARK.md, "Publication".
 */
object GraphRun {

  val Stage: String = "spark-graph"

  val CodeVersion: String = "scholarchain-spark/s6"

  def main(args: Array[String]): Unit = {
    // Work order S6 Part C item 3: the configuration used before the session exists (--config,
    // input discovery, the refusal checks, the benchmark file) gets the same spark.hadoop.*
    // settings the session's Hadoop configuration will get.
    val code = run(args.toSeq, launchConfiguration(new Configuration(), new SparkConf().getAll))
    if (code != 0) sys.exit(code)
  }

  /**
   * A copy of `base` (which loads `core-default.xml` and `core-site.xml` from the classpath; on EMR
   * the cluster's `core-site`, for example `fs.s3a.endpoint.region`) with every
   * `spark.hadoop.<key>` entry of `sparkConf` applied as `<key>`, as Spark applies them to the
   * session's Hadoop configuration. `spark-submit` passes its settings (`--conf`,
   * `spark-defaults.conf`) to `main` as system properties, which `new SparkConf()` reads. Other
   * keys are ignored.
   */
  def launchConfiguration(
      base: Configuration,
      sparkConf: Iterable[(String, String)]
  ): Configuration = {
    val c = new Configuration(base)
    sparkConf.foreach { (k, v) =>
      if (k.startsWith(SparkHadoopPrefix) && k.length > SparkHadoopPrefix.length)
        c.set(k.stripPrefix(SparkHadoopPrefix), v)
    }
    c
  }

  val SparkHadoopPrefix: String = "spark.hadoop."

  /** Runs and returns the exit code; messages go to standard error. */
  def run(args: Seq[String], conf: Configuration): Int =
    execute(args, conf) match {
      case Right(summary) =>
        System.out.println(summary)
        0
      case Left(f) =>
        f.messages.foreach(m => System.err.println(s"GraphRun: $m"))
        if (f.code == 2) System.err.println(GraphRunArgs.Usage)
        f.code
    }

  private def usage(ms: Vector[String]) = RunFailure(2, ms)
  private def failure(ms: Vector[String]) = RunFailure(1, ms)

  private def readConfigText(path: String, conf: Configuration): Either[RunFailure, String] =
    try
      Right(
        if (path.contains(":/")) Files.readText(path, conf)
        else
          new String(
            java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path)),
            StandardCharsets.UTF_8
          )
      )
    catch {
      case NonFatal(e) => Left(usage(Vector(s"--config: cannot read '$path': ${e.getMessage}")))
    }

  /** Paths of one graph run (rendered with core `GraphLayout`). */
  final case class RunPaths(base: String, runDirRel: String, workDir: String) {
    def stagingRoot: String = s"${workDir}staging/"
    def checkpointDir: String = s"${workDir}checkpoints"
    def staged(rel: String): String = stagingRoot + rel
    def published(rel: String): String = base + rel
  }

  private def runPaths(graphRoot: String, runId: String): Either[String, RunPaths] =
    for {
      base <- GraphLayout.markerBase(graphRoot)
      runDir <- GraphLayout.runDir(graphRoot, runId)
      label <- RunIds.snapshotLabel(runId)
    } yield RunPaths(
      base,
      runDir.stripPrefix(base),
      s"${graphRoot.stripSuffix("/")}/_work/run=$label/"
    )

  /**
   * The whole run; Right with a one-line summary. Production calls it with the defaults; the other
   * parameters are test seams:
   *   - `countersHook` sees the counters of jobs 1 to 3 before the validator-rejection check
   *     (identity in production; tests use it to reach the F8 call site, review R-S1-2 R2-5(a));
   *   - `splitMaxIterations` lowers the iteration cap of job 6's connected split below
   *     `components.max-iterations` (None in production: the split uses job 4's cap), so a test
   *     reaches the split's non-convergence failure at run level (review R-S4-2 F1, R-S5 finding
   *     7);
   *   - `summaryParams` lowers job 10's minimum community size and long-text threshold
   *     (`SummariesJob.Params.Default` in production) so a small fixture reaches the community
   *     summaries and the text copies (review R-S5 finding 2); the run manifest records the values
   *     used (`summaries.min-community-size`, `summaries.text-ref-threshold`).
   */
  def execute(
      args: Seq[String],
      conf: Configuration,
      countersHook: Map[String, Long] => Map[String, Long] = identity,
      splitMaxIterations: Option[Int] = None,
      summaryParams: SummariesJob.Params = SummariesJob.Params.Default,
      presetMaster: Option[String] = SparkSessions.presetMaster()
  ): Either[RunFailure, String] =
    for {
      a <- GraphRunArgs.parse(args).left.map(usage)
      session <- SparkSessions.plan(a.master, presetMaster).left.map(m => usage(Vector(m)))
      text <- readConfigText(a.configPath, conf)
      cfg <- GraphRunConfig.parse(text).left.map(ms => usage(ms.map(m => s"--config: $m")))
      paths <- runPaths(a.graphRoot, a.graphRunId).left.map(m => usage(Vector(m)))
      // Review R-S3 F8: the benchmark file is read and validated before any input or Spark work.
      benchmark <- benchmarkPairs(cfg, conf).left.map(failure)
      _ <-
        if (Files.exists(paths.published(paths.runDirRel), conf))
          Left(failure(Vector(s"graph run already exists: ${paths.published(paths.runDirRel)}")))
        else if (Files.exists(paths.workDir, conf))
          Left(failure(Vector(s"graph run work folder already exists: ${paths.workDir}")))
        else Right(())
      inputs <- InputDiscovery
        .discover(a.curatedRoot, a.hadoopRunId, a.erRoot, a.erRunId, conf)
        .left
        .map(ms => failure(ms.map(m => s"input discovery: $m")))
      ctx <- RunContext.of(a.graphRunId, a.erRunId, a.hadoopRunId).left.map(m => usage(Vector(m)))
      summary <- runSpark(
        a,
        session,
        cfg,
        paths,
        inputs,
        ctx,
        conf,
        benchmark,
        countersHook,
        splitMaxIterations,
        summaryParams
      )
    } yield summary

  /**
   * The SparkSession already live in this JVM, if any. GraphRun creates and stops its own session
   * and never uses or stops one it did not create (review R-S1 F13).
   */
  private def liveSession: Option[SparkSession] =
    SparkSession.getActiveSession
      .orElse(SparkSession.getDefaultSession)
      .filter(s => !s.sparkContext.isStopped)

  /**
   * Removes the run's work folder after a failure before publication (review R-S1 F6). Best effort:
   * a failed removal is logged to standard error and added to the failure messages.
   */
  private def cleanUp(paths: RunPaths, conf: Configuration, f: RunFailure): RunFailure =
    Files.removeQuietly(paths.workDir, conf) match {
      case None => f
      case Some(m) =>
        System.err.println(s"GraphRun: $m")
        f.copy(messages = f.messages :+ s"cleanup: $m")
    }

  private def runSpark(
      a: GraphRunArgs,
      session: SparkSessions.SessionPlan,
      cfg: GraphRunConfig,
      paths: RunPaths,
      inputs: DiscoveredInputs,
      ctx: RunContext,
      conf: Configuration,
      benchmark: Benchmark,
      countersHook: Map[String, Long] => Map[String, Long],
      splitMaxIterations: Option[Int],
      summaryParams: SummariesJob.Params
  ): Either[RunFailure, String] =
    liveSession match {
      case Some(_) =>
        Left(
          failure(
            Vector(
              "a SparkSession is already live in this JVM; GraphRun creates and stops its own " +
                "session and does not use or stop one it did not create"
            )
          )
        )
      case None =>
        val recorder = new StageRecorder
        // The session's Hadoop configuration (spark.hadoop.* applied), copied before the session
        // stops; stages.json, cleanup and publication use it (review R-S1-2 R2-5(e)). Before the
        // session exists (discovery, refusal checks) only the caller's configuration exists.
        var runConf: Configuration = conf
        val staged: Either[RunFailure, Vector[String]] =
          try {
            val spark = SparkSessions.session(
              plan = session,
              appName = s"scholarchain-graph-${ctx.snapshot}",
              shufflePartitions = cfg.shufflePartitions,
              checkpointDir = paths.checkpointDir
            )
            // The session was created here (no live session existed), so it is stopped here.
            try {
              spark.sparkContext.addSparkListener(recorder)
              runConf = new Configuration(spark.sparkContext.hadoopConfiguration)
              stageOutputs(
                spark,
                a,
                session,
                cfg,
                paths,
                inputs,
                ctx,
                benchmark,
                countersHook,
                splitMaxIterations,
                summaryParams
              )
            } finally spark.stop()
          } catch {
            case NonFatal(e) =>
              Left(failure(Vector(s"run failed: ${e.getClass.getSimpleName}: ${e.getMessage}")))
          }
        val reported = staged.flatMap { rels =>
          // After SparkContext.stop: stopping the context stops its listener bus, which processes
          // every queued event first, so the recorder holds every stage of the run (F7).
          try {
            Files.writeText(
              s"${paths.staged(paths.runDirRel)}reports/stages.json",
              RunReports.stagesJson(ctx.runId, recorder.snapshot),
              runConf
            )
            Right(rels)
          } catch {
            case NonFatal(e) =>
              Left(failure(Vector(s"run failed: ${e.getClass.getSimpleName}: ${e.getMessage}")))
          }
        }
        reported match {
          case Left(f) => Left(cleanUp(paths, runConf, f))
          case Right(rels) =>
            // Publication failures leave published folders without a marker (SPARK.md §7).
            try publish(a, paths, ctx, rels, runConf)
            catch {
              case NonFatal(e) =>
                Left(
                  failure(
                    Vector(s"publication failed: ${e.getClass.getSimpleName}: ${e.getMessage}")
                  )
                )
            }
        }
    }

  /**
   * Fails the run when any integrity-violation record failed the core validator (review R-S1 F8):
   * such a record cannot be written, so the run's violation table would be incomplete.
   */
  def validatorRejections(counters: Map[String, Long]): Either[RunFailure, Unit] =
    (counters.getOrElse("violations.rejectedByValidator", 0L) +
      counters.getOrElse(s"${CollaborationStage.ViolationPrefix}rejectedByValidator", 0L) +
      counters.getOrElse(s"${AnalyticsViolationPrefix}rejectedByValidator", 0L) +
      counters.getOrElse(s"${ContextViolationPrefix}rejectedByValidator", 0L)) match {
      case 0L => Right(())
      case n =>
        Left(
          failure(
            Vector(
              s"$n integrity-violation record(s) failed the core validator; nothing is published"
            )
          )
        )
    }

  private def readAll(spark: SparkSession, inputs: DiscoveredInputs): Map[String, ReadResult] =
    (Readers.Hadoop.map { r =>
      r.recordType -> Readers.read(
        spark,
        r,
        inputs.curatedFolders(r.recordType).flatMap(_.dataFileUris)
      )
    } ++ Readers.Resolution.map { r =>
      r.recordType -> Readers.read(
        spark,
        r,
        inputs.resolution.get(r.recordType).toVector.flatMap(_.dataFileUris)
      )
    }).toMap

  /**
   * Writes every output and report under the staging root; Right with the published relative paths.
   */
  private def stageOutputs(
      spark: SparkSession,
      a: GraphRunArgs,
      session: SparkSessions.SessionPlan,
      cfg: GraphRunConfig,
      paths: RunPaths,
      inputs: DiscoveredInputs,
      ctx: RunContext,
      benchmark: Benchmark,
      countersHook: Map[String, Long] => Map[String, Long],
      splitMaxIterations: Option[Int],
      summaryParams: SummariesJob.Params
  ): Either[RunFailure, Vector[String]] = {
    val read = readAll(spark, inputs)
    val invalid = read.values.toVector.sortBy(_.recordType).filter(_.invalid > 0)
    if (invalid.nonEmpty)
      return Left(
        failure(
          invalid.map(r =>
            s"input ${r.recordType}: ${r.invalid} invalid record(s); first: ${r.invalidSample.mkString(" | ")}"
          )
        )
      )
    import scholarchain.core.layout.CuratedLayout.RecordTypes as RT
    import scholarchain.core.layout.ResolutionLayout.Dirs
    val in = CanonicalInputs(
      works = read(RT.Works).rows,
      mentions = read(RT.AuthorMentions).rows,
      mentionAuthorships = read(RT.MentionAuthorships).rows,
      teams = read(RT.MentionTeams).rows,
      topics = read(RT.Topics).rows,
      workTopics = read(RT.WorkTopics).rows,
      venues = read(RT.Venues).rows,
      institutions = read(RT.Institutions).rows,
      researchers = read(Dirs.CanonicalResearchers).rows,
      authorships = read(Dirs.Authorships).rows,
      resolvedWorks = read(Dirs.ResolvedWorks).rows,
      decisions = read(Dirs.ResolvedDecisions).rows
    )
    val out = CanonicalGraphJob.run(spark, ctx, in)
    validatorRejections(out.counters) match {
      case Left(f) => return Left(f)
      case Right(_) => ()
    }

    // ---- Jobs 2 and 3 over every window of the plan, in one pass (SPARK.md, "Job 2", "Job 3").
    val plan = (out.minYear, out.maxYear) match {
      case (Some(lo), Some(hi)) => TimeWindow.defaults(lo, hi).toOption
      case _ => None
    }
    val windows =
      plan.fold(Vector.empty[TimeWindow])(CollaborationStage.windowsOf(_, cfg.queryWindow))
    def dirOf(family: String, tpe: String, window: String): String =
      GraphLayout
        .dir(a.graphRoot, family, tpe, window, ctx.runId)
        .fold(m => throw new IllegalStateException(m), identity)
    val runDirUri = paths.published(paths.runDirRel)
    val supportingRefs = windows
      .map(w =>
        w.label -> dirOf(GraphLayout.Families.Edges, CoauthorshipJob.CandidatesType, w.label)
      )
      .toMap
    val maxTeamRefs =
      windows.map(w => w.label -> s"$runDirUri$MaxTeamWorksDir/window=${w.label}/").toMap
    val collab = CollaborationStage.run(
      spark,
      ctx,
      CoauthorshipInputs(
        pairs = read(RT.MentionPairCandidates).rows,
        authorships = in.authorships,
        mentionAuthorships = in.mentionAuthorships,
        works = CoauthorshipJob.worksOf(out.workInfo)
      ),
      out.researcherStatus,
      windows,
      supportingRefs,
      maxTeamRefs
    )
    // ---- Jobs 4 to 8 and the final metrics (SPARK.md, "Job 4" to "Job 8"); skipped when the run
    // has no window.
    val analyticsRun: Option[Either[String, AnalyticsOutput]] =
      plan.filter(_ => windows.nonEmpty).map { _ =>
        val partial = collab.partial.map(_._2).reduce(_.union(_))
        val vertices = partial.select("windowLabel", "researcherId")
        for {
          comp <- ComponentsJob.run(
            spark,
            ctx,
            vertices,
            collab.coauthoredWith,
            windows,
            cfg.checkpointInterval,
            cfg.componentsMaxIterations
          )
          (queries, skipped) = benchmark.pairs.fold(
            PathsJob.defaultQueries(partial, comp.membership, windows, cfg.maxSources)
          )(ps => (PathsJob.everyWindow(windows, ps), Vector.empty))
          paths = PathsJob.run(
            spark,
            ctx,
            collab.coauthoredWith,
            comp.membership,
            windows,
            queries,
            PathParams(
              cfg.maxHops,
              cfg.estimateMaxHops,
              cfg.minComponentSize.toLong,
              cfg.sampledSources,
              cfg.sampleSeed
            )
          )
          // The connected split reuses job 4's propagation and its cap (SPARK.md, "Job 6").
          comm <- CommunitiesJob.run(
            spark,
            ctx,
            vertices,
            collab.coauthoredWith,
            windows,
            cfg.checkpointInterval,
            cfg.labelPropagationIterations,
            // Test seam (review R-S4-2 F1): the split cap is job 4's unless a test lowers it.
            splitMaxIterations.getOrElse(cfg.componentsMaxIterations)
          )
          kcore <- KcoreJob.run(
            spark,
            ctx,
            vertices,
            collab.coauthoredWith,
            windows,
            cfg.checkpointInterval,
            cfg.kcoreMaxIterations
          )
        } yield {
          val metrics = ResearcherMetricsJob.run(
            spark,
            ctx,
            partial,
            comp.membership,
            comm.membership,
            comm.bridgeScores,
            kcore.coreness,
            windows
          )
          analyticsOutput(
            spark,
            comp.tables ++ paths.tables ++ comm.tables ++ kcore.tables ++ metrics.tables,
            comp.violations ++ paths.violations ++ comm.violations ++ kcore.violations ++
              metrics.violations,
            comp.counters ++ paths.counters ++ comm.counters ++ kcore.counters ++ metrics.counters,
            windows,
            AnalyticsRun(
              componentIterations = comp.iterations,
              pairCount = queries.map(_.pair).distinct.size,
              queryCount = queries.size,
              skippedWindows = skipped,
              communityIterations = comm.iterations,
              communityConverged = comm.converged,
              kcoreIterations = kcore.iterations,
              communitySplitLabelGroups = comm.splitLabelGroups
            ),
            // Review R-S4 F4: graph-sized frames of jobs 4, 6 and 8 released after the writes.
            () => { comp.release(); comm.release(); kcore.release() }
          )
        }
      }
    val analytics: Option[AnalyticsOutput] = analyticsRun match {
      case Some(Left(m)) => return Left(failure(Vector(m)))
      case Some(Right(x)) => Some(x)
      case None => None
    }
    // ---- Jobs 9 and 10 (SPARK.md, "Job 9", "Job 10"): built from the frames of jobs 1 to 8
    // while they are still cached (review R-S4-2), and written with every other table before
    // `release()`.
    val baseTables = out.tables ++ collab.tables ++ analytics.toVector.flatMap(_.tables)
    val textDirs: Map[String, String] =
      windows
        .map(w =>
          w.label -> dirOf(GraphLayout.Families.SemanticSummaries, SummariesJob.TextType, w.label)
        )
        .toMap
    // Review R-S5 finding 6: the RDDs persisted by jobs 9 and 10 are the ones that appear between
    // here and their release; the run counts any left over (expected 0).
    val persistedBefore = spark.sparkContext.getPersistentRDDs.keySet.toSet
    val context: Option[ContextOutput] = (plan, analytics) match {
      case (Some(p), Some(_)) =>
        Some(
          contextOutput(spark, ctx, baseTables, out.workInfo, p, windows, textDirs, summaryParams)
        )
      case _ => None
    }
    val jobCounters = countersHook(
      out.counters ++ collab.counters ++ analytics.fold(Map.empty[String, Long])(_.counters) ++
        context.fold(Map.empty[String, Long])(_.counters)
    )
    validatorRejections(jobCounters) match {
      case Left(f) => return Left(f)
      case Right(_) => ()
    }

    val allTables = baseTables ++ context.toVector.flatMap(_.tables)
    val tableRels = allTables.map { t =>
      val dir = dirOf(t.family, t.tpe, t.window)
      writeParquet(
        t.rows,
        t.key,
        cfg.shufflePartitions,
        paths.staged(dir.stripPrefix(paths.base)),
        t.extraSort
      )
      dir.stripPrefix(paths.base)
    }
    // Job 10's long-text copies, also read from the cached frames.
    // Review R-FINAL-06 finding 8: only the file-system settings, never credentials.
    val hconfEntries: Map[String, String] =
      SummariesJob.executorConf(spark.sparkContext.hadoopConfiguration)
    val longTexts = context.fold(0L)(x =>
      SummariesJob.writeTexts(x.summaryRows, paths.base, paths.stagingRoot, hconfEntries)
    )
    val textRels = textDirs.values.toVector.sorted
      .filter(d =>
        Files
          .exists(paths.staged(d.stripPrefix(paths.base)), spark.sparkContext.hadoopConfiguration)
      )
      .map(_.stripPrefix(paths.base))
    // Review R-S4-2 F5: the plan reports are explained while the frames are still cached, so they
    // show the plans that were executed (with their InMemoryRelation scans).
    val reports0 = s"${paths.staged(paths.runDirRel)}reports/"
    allTables.foreach(t =>
      Files.writeText(
        s"${reports0}plans/${t.name}.txt",
        RunReports.formattedPlan(t.rows),
        spark.sparkContext.hadoopConfiguration
      )
    )
    // Review R-S4 F4: every table that reads the cached frames of jobs 4 to 8 is written.
    analytics.foreach(_.release())
    // Review R-S5 finding 6: jobs 9 and 10 release their frames (tables and copies are written).
    context.foreach(_.release())
    val contextLeftover = leftoverPersisted(spark, persistedBefore)
    // Job 3's max-team-works table, a permanent part of the run (ruling O8), is written before
    // job 11 so the S3 load manifest lists it (review R-S5 finding 4, R-FINAL-06 finding 9).
    val runStaged = paths.staged(paths.runDirRel)
    collab.maxTeamWorks.foreach((label, df) =>
      writeParquet(
        df,
        "researcherId",
        cfg.shufflePartitions,
        s"$runStaged$MaxTeamWorksDir/window=$label",
        Seq("workId")
      )
    )
    val runTables = collab.maxTeamWorks.map((label, _) =>
      WrittenTable(
        ExportJob.RunFamily,
        MaxTeamWorksDir,
        label,
        s"$runDirUri$MaxTeamWorksDir/window=$label/",
        s"$runStaged$MaxTeamWorksDir/window=$label/",
        ExportJob.MaxTeamWorksSchemaName,
        1
      )
    )
    // ---- Job 11 (SPARK.md, "Job 11"): reads the staged Parquet, never the released frames.
    val exportOut: Option[ExportJob.ExportOutput] =
      if (allTables.isEmpty) None
      else {
        val written = allTables.map { t =>
          val dir = dirOf(t.family, t.tpe, t.window)
          val (rt, sv) = ExportJob.recordTypeOf(t.family, t.tpe)
          WrittenTable(
            t.family,
            t.tpe,
            t.window,
            dir,
            paths.staged(dir.stripPrefix(paths.base)),
            rt,
            sv
          )
        }
        ExportJob.run(
          spark,
          ctx,
          written,
          textRels.map(paths.base + _),
          dirOf(_, _, _),
          (u: String) => paths.staged(u.stripPrefix(paths.base)),
          cfg.shufflePartitions,
          inputSourceIds(inputs),
          spark.sparkContext.hadoopConfiguration,
          runTables
        ) match {
          case Left(es) => return Left(failure(es))
          case Right(x) => Some(x)
        }
      }
    // Job 3's partial metrics table (spark-owned, inside the run folder; SPARK.md, "Job 3").
    collab.partial.foreach((label, df) =>
      writeParquet(
        df,
        "researcherId",
        cfg.shufflePartitions,
        s"$runStaged$PartialMetricsDir/window=$label",
        Seq("windowLabel")
      )
    )
    val reports = s"${runStaged}reports/"
    UnresolvedMentionLine.write(
      out.unresolvedMentions,
      cfg.shufflePartitions,
      s"${reports}unresolved-mentions",
      spark.sparkContext.hadoopConfiguration
    )
    Files.writeText(
      s"${reports}plans/unresolved-mentions.txt",
      RunReports.formattedPlan(out.unresolvedMentions),
      spark.sparkContext.hadoopConfiguration
    )

    val inputCounters = read.values.toVector.flatMap(r =>
      Vector(
        s"input.${r.recordType}.lines" -> r.lines,
        s"input.${r.recordType}.invalid" -> r.invalid
      )
    )
    val counters = jobCounters ++ inputCounters ++
      exportOut.fold(Map.empty[String, Long])(_.counters) + ("summaries.textFiles" -> longTexts) +
      ("context.cache.leftoverAfterRelease" -> contextLeftover)
    val hconf = spark.sparkContext.hadoopConfiguration
    Files.writeText(s"${reports}counters.json", RunReports.countersJson(ctx.runId, counters), hconf)

    val manifest =
      runManifest(
        a,
        session,
        cfg,
        inputs,
        ctx,
        out,
        plan,
        benchmark,
        analytics,
        summaryParams,
        splitMaxIterations
      )
    Validation.validate(manifest) match {
      case Left(es) => return Left(failure(es.map(e => s"graph run manifest is invalid: $e")))
      case Right(_) => ()
    }
    Files.writeText(
      s"${paths.staged(paths.runDirRel)}${GraphLayout.RunManifestFile}",
      Json.canonicalLine(manifest) + "\n",
      hconf
    )
    // stages.json is written by runSpark after the session is stopped (F7).
    Right(
      tableRels ++ textRels ++ exportOut.toVector.flatMap(_.dirs.map(_.stripPrefix(paths.base))) :+
        paths.runDirRel
    )
  }

  /**
   * Writes one table as Parquet: repartitioned by its key (`shuffle-partitions` hash partitions)
   * and sorted within partitions, so the rows of a file are in key order whatever the input
   * partitioning.
   */
  def writeParquet(
      df: DataFrame,
      key: String,
      partitions: Int,
      uri: String,
      extraSort: Seq[String] = Nil
  ): Unit =
    df.repartition(partitions, col(key))
      .sortWithinPartitions((key +: extraSort).map(col)*)
      .write
      .parquet(uri)

  /**
   * The benchmark pairs of job 5: `pairs` None selects the deterministic default (computed after
   * job 4); `sha256` is the hex SHA-256 of the file's UTF-8 text when a file is given.
   */
  final case class Benchmark(pairs: Option[Vector[BenchmarkPair]], sha256: Option[String])

  /**
   * Reads the benchmark-pairs file named by the configuration. Driver memory is bounded by
   * `maxBytes` (default `PathsJob.MaxBenchmarkBytes`, 8 MiB): the file size is checked before the
   * file is read, and a larger file fails closed with a `paths.benchmark-pairs` error (review
   * R-P11-1A F3). The pair count is then bounded by `MaxBenchmarkPairs` when the text is parsed.
   */
  def benchmarkPairs(
      cfg: GraphRunConfig,
      conf: Configuration,
      maxBytes: Long = PathsJob.MaxBenchmarkBytes
  ): Either[Vector[String], Benchmark] =
    if (cfg.defaultBenchmark) Right(Benchmark(None, None))
    else
      (try
        Files
          .readTextBounded(cfg.benchmarkPairsPath, maxBytes, conf)
          .left
          .map(m => Vector(s"paths.benchmark-pairs: '${cfg.benchmarkPairsPath}' is too large: $m"))
      catch {
        case NonFatal(e) =>
          Left(
            Vector(
              s"paths.benchmark-pairs: cannot read '${cfg.benchmarkPairsPath}': ${e.getMessage}"
            )
          )
      }).flatMap { text =>
        PathsJob.parsePairs(text, cfg.maxSources).map { ps =>
          val sha = java.security.MessageDigest
            .getInstance("SHA-256")
            .digest(text.getBytes(StandardCharsets.UTF_8))
            .map(b => f"${b & 0xff}%02x")
            .mkString
          Benchmark(Some(ps), Some(sha))
        }
      }

  /**
   * The counter `context.cache.leftoverAfterRelease`: RDDs persisted now that were not persisted in
   * `before` (review R-S5 finding 6). Bounded: a set of RDD IDs held by the driver (no Spark job).
   */
  def leftoverPersisted(spark: SparkSession, before: Set[Int]): Long =
    (spark.sparkContext.getPersistentRDDs.keySet.toSet -- before).size.toLong

  /** Counter prefix of the violations of jobs 4 and 5. */
  val AnalyticsViolationPrefix: String = "analytics.violations."

  /** Integrity table type of jobs 4 and 5. */
  val AnalyticsIntegrityType: String = "graph-analytics"

  /** Codes jobs 4 and 5 can record. */
  val AnalyticsCodes: Vector[String] =
    Vector(
      PathsJob.PathDistanceAsymmetric,
      PathsJob.PathHopWithoutEdge,
      OutputRows.OutputRecordInvalid
    )

  /** Counter prefix of the violations of jobs 9 and 10. */
  val ContextViolationPrefix: String = "context.violations."

  /** Integrity table type of jobs 9 and 10. */
  val ContextIntegrityType: String = "graph-context"

  /**
   * Jobs 9 and 10 together: their tables (violations included), summary rows and counters.
   * `release` unpersists every frame jobs 9 and 10 cached (review R-S5 finding 6).
   */
  final case class ContextOutput(
      tables: Vector[OutputTable],
      summaryRows: DataFrame,
      counters: Map[String, Long],
      release: () => Unit = () => ()
  )

  /** All frames of one family and type of `tables`, unioned over windows. */
  private def frameOf(
      tables: Vector[OutputTable],
      family: String,
      tpe: String
  ): DataFrame =
    tables
      .filter(t => t.family == family && t.tpe == tpe)
      .map(_.rows)
      .reduceOption(_.unionByName(_))
      .getOrElse(throw new IllegalStateException(s"no $family/$tpe table"))

  /** Runs jobs 9 and 10 over the (still cached) tables of jobs 1 to 8. */
  def contextOutput(
      spark: SparkSession,
      ctx: RunContext,
      tables: Vector[OutputTable],
      workInfo: DataFrame,
      plan: WindowPlan,
      windows: Vector[TimeWindow],
      textDirs: Map[String, String],
      summaryParams: SummariesJob.Params = SummariesJob.Params.Default
  ): ContextOutput = {
    import GraphLayout.Families as F
    import GraphLayout.Types as T
    def fr(f: String, t: String) = frameOf(tables, f, t)
    val metrics = fr(F.Metrics, T.ResearcherCollaboration)
    val comparison = plan.comparison.filter(w => windows.exists(_.label == w.label))
    val coverage = TemporalJob.coverage(workInfo, comparison)
    val temporal = TemporalJob.run(spark, ctx, metrics, comparison, coverage)
    // Work order S6 Part A: the membership measures, from the cached tables of jobs 4, 6 and 7.
    val membership = TemporalJob.membership(
      spark,
      ctx,
      TemporalJob.MembershipInputs(
        components = fr(F.Metrics, T.Components),
        communities = fr(F.Metrics, T.Communities),
        bridges = fr(F.Metrics, T.Bridges)
      ),
      comparison,
      coverage
    )
    val summaries = SummariesJob.run(
      spark,
      ctx,
      SummaryInputs(
        headline = plan.headline,
        windows = windows,
        metrics = metrics,
        components = fr(F.Metrics, T.Components),
        communities = fr(F.Metrics, T.Communities),
        bridges = fr(F.Metrics, T.Bridges),
        crossEdges = fr(F.Metrics, T.CrossCommunityEdges),
        coauthored = fr(F.Edges, T.CoauthoredWith),
        researcherNodes = fr(F.Nodes, T.Researcher),
        workNodes = fr(F.Nodes, T.Work),
        topicNodes = fr(F.Nodes, T.Topic),
        authored = fr(F.Edges, T.Authored),
        hasTopic = fr(F.Edges, T.HasTopic),
        paths = fr(F.PathEvidence, "path-evidence")
      ),
      textDirs,
      summaryParams
    )
    val (rows, rejects) =
      OutputRows.violationsFrame(
        spark,
        temporal.violations ++ membership.violations ++ summaries.violations
      )
    val violations = rows.persist(org.apache.spark.storage.StorageLevel.MEMORY_AND_DISK)
    // Bounded: one row per violation code (an enum-like column).
    val codeCounts = violations
      .groupBy("code")
      .count()
      .collect()
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap
    val vt = OutputTable(
      GraphLayout.Families.IntegrityViolations,
      ContextIntegrityType,
      violations,
      "code",
      TimeWindow.AllLabel,
      Seq("detail")
    )
    ContextOutput(
      temporal.tables ++ membership.tables ++ summaries.tables :+ vt,
      summaries.rows,
      temporal.counters ++ membership.counters ++ summaries.counters ++
        Map(
          s"${ContextViolationPrefix}${OutputRows.OutputRecordInvalid}" ->
            codeCounts.getOrElse(OutputRows.OutputRecordInvalid, 0L),
          // Bounded: a scalar.
          s"${ContextViolationPrefix}rejectedByValidator" -> rejects.count()
        ),
      () => {
        violations.unpersist(blocking = false)
        temporal.release()
        membership.release()
        summaries.release()
      }
    )
  }

  /** The `ds1:` IDs of the run's inputs (the run manifest's provenance source IDs). */
  def inputSourceIds(inputs: DiscoveredInputs): Vector[String] =
    IdEncoding.sortedDistinct(
      inputs.allFolders
        .map(_.input)
        .flatMap(i => StableIds.datasetSnapshot(i.sourceType, i.snapshot).toOption)
    )

  /** Run facts of jobs 4 to 8 recorded in the run manifest. */
  final case class AnalyticsRun(
      componentIterations: Int,
      pairCount: Int,
      queryCount: Int,
      skippedWindows: Vector[String],
      communityIterations: Map[String, Int],
      communityConverged: Map[String, Boolean],
      kcoreIterations: Int,
      communitySplitLabelGroups: Map[String, Long] = Map.empty
  )

  /**
   * Jobs 4 to 8 and the final metrics together: their tables (violations included) and counters.
   */
  final case class AnalyticsOutput(
      tables: Vector[OutputTable],
      counters: Map[String, Long],
      run: AnalyticsRun,
      release: () => Unit = () => ()
  )

  /** Validates the violations of jobs 4 to 8 and adds their tables and counters. */
  def analyticsOutput(
      spark: SparkSession,
      jobTables: Vector[OutputTable],
      jobViolations: org.apache.spark.rdd.RDD[IntegrityViolation],
      jobCounters: Map[String, Long],
      windows: Vector[TimeWindow],
      facts: AnalyticsRun,
      release: () => Unit = () => ()
  ): AnalyticsOutput = {
    val (rows, rejects) = OutputRows.violationsFrame(spark, jobViolations)
    val violations = rows.persist(org.apache.spark.storage.StorageLevel.MEMORY_AND_DISK)
    val tables = (TimeWindow.AllLabel +: windows.map(_.label)).map(l =>
      OutputTable(
        GraphLayout.Families.IntegrityViolations,
        AnalyticsIntegrityType,
        violations.filter(col("windowLabel") === l),
        "code",
        l,
        Seq("detail")
      )
    )
    // Bounded: one row per violation code (an enum-like column).
    val codeCounts = violations
      .groupBy("code")
      .count()
      .collect()
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap
    val c = AnalyticsCodes.map(k => s"$AnalyticsViolationPrefix$k" -> codeCounts.getOrElse(k, 0L))
    AnalyticsOutput(
      jobTables ++ tables,
      jobCounters ++ c.toMap ++
        // Bounded: a scalar.
        Map(s"${AnalyticsViolationPrefix}rejectedByValidator" -> rejects.count()),
      facts,
      () => { violations.unpersist(blocking = false); release() }
    )
  }

  /**
   * Job 3's intermediate tables, relative to the run folder (SPARK.md, "Job 3"). The max-team-works
   * table is a permanent part of the published run (orchestrator ruling O8): `maxTeamWorksRef`
   * points at it.
   */
  val PartialMetricsDir: String = "intermediate/researcher-collaboration-partial"
  val MaxTeamWorksDir: String = "intermediate/max-team-works"

  private def policyVersions: Map[String, String] =
    Map(
      "graph" -> RunContext.PolicyVersion,
      "graph-layout" -> GraphLayout.Version,
      "run-complete" -> RunCompletion.Format
    ) ++ InputDiscovery.ExpectedErPolicyVersions.map((k, v) => s"er.$k" -> v)

  private def runManifest(
      a: GraphRunArgs,
      session: SparkSessions.SessionPlan,
      cfg: GraphRunConfig,
      inputs: DiscoveredInputs,
      ctx: RunContext,
      out: CanonicalOutput,
      plan: Option[WindowPlan],
      benchmark: Benchmark,
      analytics: Option[AnalyticsOutput],
      summaryParams: SummariesJob.Params,
      splitMaxIterations: Option[Int]
  ): RunManifest = {
    val ins = inputs.allFolders.map(_.input)
    val snapshots = ins.map(i => SnapshotRef(i.sourceType, i.snapshot)).distinct
    val windowParams: Map[String, String] = plan match {
      case Some(p) =>
        Map(
          "windows.min-year" -> p.minYear.toString,
          "windows.max-year" -> p.maxYear.toString,
          "windows.comparison" -> p.comparison.map(_.label).mkString(","),
          "windows.headline" -> p.headline.label,
          "windows.query" -> (if (cfg.queryWindow) p.query.fold("none")(_.label) else "off"),
          "windows.omitted" -> p.omitted
            .map(o => s"${o.startYear}-${o.endYear}: ${o.reason}")
            .mkString("; "),
          "windows.computed" -> CollaborationStage
            .windowsOf(p, cfg.queryWindow)
            .map(_.label)
            .mkString(",")
        )
      case None => Map("windows.plan" -> "none: the input has no dated resolved work")
    }
    RunManifest(
      runId = ctx.runId,
      schemaVersion = SchemaVersions.Current,
      stage = Stage,
      codeVersion = CodeVersion,
      startedAt = a.startedAt,
      inputs = ins,
      parentRunIds = IdEncoding.sortedDistinct(Seq(a.hadoopRunId, a.erRunId)),
      policyVersions = policyVersions,
      parameters = cfg.parameters ++ windowParams ++ Map(
        "arg.curated-root" -> a.curatedRoot,
        "arg.hadoop-run" -> a.hadoopRunId,
        "arg.er-root" -> a.erRoot,
        "arg.er-run" -> a.erRunId,
        "arg.graph-root" -> a.graphRoot,
        "arg.master" -> a.master.getOrElse("none"),
        "spark.master" -> session.effectiveMaster,
        "spark.master.source" -> session.source,
        // Review R-S5R NIT 1: the split cap's test seam ("default" = job 4's cap).
        "components.split-max-iterations" -> splitMaxIterations.fold("default")(_.toString),
        "data.undated-resolved-works" -> out.counters.getOrElse("works.undated", 0L).toString,
        "paths.benchmark-pairs.mode" -> (if (benchmark.pairs.isEmpty) "default" else "file"),
        "paths.benchmark-pairs.sha256" -> benchmark.sha256.getOrElse("none"),
        "paths.benchmark-pairs.count" -> analytics.fold("0")(_.run.pairCount.toString),
        "paths.benchmark-queries.count" -> analytics.fold("0")(_.run.queryCount.toString),
        "paths.benchmark-skipped-windows" ->
          analytics.fold("none")(x =>
            if (x.run.skippedWindows.isEmpty) "none" else x.run.skippedWindows.mkString(",")
          ),
        "components.iterations" -> analytics.fold("0")(_.run.componentIterations.toString),
        "kcore.iterations" -> analytics.fold("0")(_.run.kcoreIterations.toString),
        "communities.algorithm" -> CommunitiesJob.Algorithm,
        "kcore.algorithm" -> KcoreJob.Algorithm,
        "metrics.bridge-score-measure" -> ResearcherMetricsJob.BridgeScoreMeasure.wire,
        "temporal.pairs" -> plan.fold("none")(p =>
          TemporalJob
            .consecutive(p.comparison)
            .map((x, y) => s"${x.label}>${y.label}")
            .mkString(",")
        ),
        "temporal.metrics" -> TemporalJob.Measures.map(_._1.wire).mkString(","),
        "temporal.membership-measures" ->
          TemporalMembershipMeasure.values.map(_.wire).mkString(","),
        "summaries.template-version" -> SummariesJob.TemplateVersion,
        "summaries.min-community-size" -> summaryParams.minCommunitySize.toString,
        "summaries.text-ref-threshold" -> summaryParams.textRefThreshold.toString,
        "export.neptune-files" -> ExportJob.Specs.map(_.name).mkString(","),
        "export.dynamodb-key" -> "researcherId,windowLabel"
      ) ++ analytics.toVector.flatMap { x =>
        x.run.communityIterations.toVector.map((w, i) =>
          s"communities.$w.iterations" -> i.toString
        ) ++
          x.run.communityConverged.toVector.map((w, b) =>
            s"communities.$w.converged" -> b.toString
          ) ++
          x.run.communitySplitLabelGroups.toVector.map((w, k) =>
            s"communities.$w.split-label-groups" -> k.toString
          )
      },
      provenance = Provenance(
        sourceType = SourceType.ScholarChain,
        snapshot = ctx.snapshot,
        sourceRecordIds = IdEncoding.sortedDistinct(
          ins.flatMap(i => StableIds.datasetSnapshot(i.sourceType, i.snapshot).toOption)
        ),
        runId = ctx.runId,
        schemaVersion = SchemaVersions.Current,
        upstreamSnapshots = snapshots.sortBy(s => (s.sourceType.wire, s.snapshot)),
        policyVersion = Some(RunContext.PolicyVersion)
      )
    )
  }

  /**
   * Publication: renames every staged folder into its `GraphLayout` place (refusing to replace an
   * existing folder), then writes the marker last (through a file in the work folder and a rename),
   * then removes the run's work folder (staging and checkpoints).
   */
  private def publish(
      a: GraphRunArgs,
      paths: RunPaths,
      ctx: RunContext,
      rels: Vector[String],
      conf: Configuration
  ): Either[RunFailure, String] = {
    val fs = Files.fs(paths.base, conf)
    rels.foreach { rel =>
      val target = Files.path(paths.published(rel))
      if (fs.exists(target))
        throw new IllegalStateException(s"output folder already exists: $target")
      fs.mkdirs(target.getParent)
      if (!fs.rename(Files.path(paths.staged(rel)), target))
        throw new IllegalStateException(s"could not publish ${paths.staged(rel)} to $target")
    }
    val listing = rels.flatMap { rel =>
      Files
        .listRecursive(paths.published(rel), conf)
        .map(p => Files.measure(paths.base, rel + p, conf))
    }
    val markerRel = GraphLayout
      .markerRelativePath(ctx.runId)
      .fold(m => throw new IllegalStateException(m), identity)
    RunCompletion.build(
      runId = ctx.runId,
      stage = Stage,
      parentRunIds = Seq(a.hadoopRunId, a.erRunId),
      policyVersions = policyVersions,
      codeVersion = CodeVersion,
      listing = listing,
      markerPath = markerRel
    ) match {
      case Left(es) => Left(failure(es.map(e => s"run marker is invalid: $e")))
      case Right(marker) =>
        val tmp = s"${paths.workDir}${RunCompletion.FileName}"
        // The marker is written without a checksum side file (a local ChecksumFileSystem would
        // add `._RUN_COMPLETE.json.crc`, a file the marker cannot list).
        val mfs = fs match {
          case c: org.apache.hadoop.fs.ChecksumFileSystem => c.getRawFileSystem
          case other => other
        }
        val out = mfs.create(Files.path(tmp), true)
        try out.write(RunCompletion.render(marker).getBytes(StandardCharsets.UTF_8))
        finally out.close()
        if (!mfs.rename(Files.path(tmp), Files.path(paths.published(markerRel))))
          throw new IllegalStateException(s"could not publish the run marker $tmp")
        fs.delete(Files.path(paths.workDir), true)
        Right(
          s"graph run ${ctx.runId} complete: ${marker.files.size} files, marker ${paths.published(markerRel)}"
        )
    }
  }
}
