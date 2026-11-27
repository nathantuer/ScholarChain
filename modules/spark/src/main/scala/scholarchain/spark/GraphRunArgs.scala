package scholarchain.spark

import java.time.Instant
import java.time.format.DateTimeParseException

import scala.util.control.NonFatal

import com.typesafe.config.{Config, ConfigFactory, ConfigParseOptions, ConfigSyntax}

import scholarchain.core.ids.RunIds
import scholarchain.core.layout.CuratedLayout
import scholarchain.core.model.TimeWindow

/**
 * Parameters of one graph run that come from the configuration file (`--config`, HOCON or JSON).
 * Every key is required except `query-window` (default on). The window cut years must equal the
 * core D6-4 cuts (`TimeWindow.FirstCut` and `SecondCut`): core decides the windows, the
 * configuration only states them so that the run manifest records them.
 */
final case class GraphRunConfig(
    firstWindowEnd: Int,
    secondWindowStart: Int,
    secondWindowEnd: Int,
    thirdWindowStart: Int,
    queryWindow: Boolean,
    shufflePartitions: Int,
    checkpointInterval: Int,
    maxHops: Int,
    maxSources: Int,
    sampledSources: Int,
    labelPropagationIterations: Int,
    benchmarkPairsPath: String,
    maxListedWorks: Int,
    componentsMaxIterations: Int = GraphRunConfig.DefaultComponentsMaxIterations,
    minComponentSize: Int = GraphRunConfig.DefaultMinComponentSize,
    estimateMaxHops: Int = GraphRunConfig.DefaultEstimateMaxHops,
    sampleSeed: Long = GraphRunConfig.DefaultSampleSeed,
    kcoreMaxIterations: Int = GraphRunConfig.DefaultKcoreMaxIterations
) {

  /** True when `paths.benchmark-pairs` selects the deterministic default benchmark. */
  def defaultBenchmark: Boolean = benchmarkPairsPath == GraphRunConfig.DefaultBenchmark

  /** The configuration as run-manifest parameters (`config.<key>`). */
  def parameters: Map[String, String] = Map(
    "config.windows.first-end" -> firstWindowEnd.toString,
    "config.windows.second-start" -> secondWindowStart.toString,
    "config.windows.second-end" -> secondWindowEnd.toString,
    "config.windows.third-start" -> thirdWindowStart.toString,
    "config.windows.query-window" -> queryWindow.toString,
    "config.shuffle-partitions" -> shufflePartitions.toString,
    "config.checkpoint-interval" -> checkpointInterval.toString,
    "config.paths.max-hops" -> maxHops.toString,
    "config.paths.max-sources" -> maxSources.toString,
    "config.paths.sampled-sources" -> sampledSources.toString,
    "config.communities.label-propagation-iterations" -> labelPropagationIterations.toString,
    "config.paths.benchmark-pairs" -> benchmarkPairsPath,
    "config.metrics.max-listed-works" -> maxListedWorks.toString,
    "config.components.max-iterations" -> componentsMaxIterations.toString,
    "config.paths.min-component-size" -> minComponentSize.toString,
    "config.paths.estimate-max-hops" -> estimateMaxHops.toString,
    "config.paths.sample-seed" -> sampleSeed.toString,
    "config.kcore.max-iterations" -> kcoreMaxIterations.toString
  )
}

object GraphRunConfig {

  /** Root object of every key. */
  val Root: String = "scholarchain.graph"

  /** `paths.benchmark-pairs` value that selects the default benchmark (DP-6). */
  val DefaultBenchmark: String = "default"

  /** Defaults of the optional keys (work order S3). */
  val DefaultComponentsMaxIterations: Int = 100
  val DefaultMinComponentSize: Int = 10
  val DefaultEstimateMaxHops: Int = 50
  val DefaultSampleSeed: Long = 20261121L
  val DefaultKcoreMaxIterations: Int = 100

  /**
   * Upper bound of `paths.max-hops` (review R-P11-1A F6): 50. Job 5 rebuilds every found path with
   * one join per hop in a single logical plan (`PathsJob.benchmark`), so the bound caps that plan
   * at 50 chained joins and keeps Catalyst planning and plan depth bounded. 50 is the default hop
   * cap of the estimate searches (`DefaultEstimateMaxHops`), so no benchmark query can search
   * further than the estimates do by default; it is above every configured value (the Phase 6 EMR
   * run used 6) and well above the runtime path bound of 3 hops (CONTRACTS.md, plan parameter
   * `maxHops` 1..3).
   */
  val MaxMaxHops: Int = 50

  /**
   * Parses configuration text. JSON is a subset of HOCON, so one parser reads both. Left with every
   * problem found.
   */
  def parse(text: String): Either[Vector[String], GraphRunConfig] =
    (try
      Right(
        ConfigFactory.parseString(text, ConfigParseOptions.defaults().setSyntax(ConfigSyntax.CONF))
      )
    catch { case NonFatal(e) => Left(Vector(s"configuration does not parse: ${e.getMessage}")) })
      .flatMap(fromConfig)

  private def fromConfig(raw: Config): Either[Vector[String], GraphRunConfig] = {
    val errs = Vector.newBuilder[String]
    def int(key: String): Int =
      try raw.getInt(s"$Root.$key")
      catch {
        case NonFatal(e) =>
          errs += s"$Root.$key: ${e.getMessage}"
          0
      }
    def str(key: String): String =
      try raw.getString(s"$Root.$key")
      catch {
        case NonFatal(e) =>
          errs += s"$Root.$key: ${e.getMessage}"
          ""
      }
    val queryWindow =
      if (raw.hasPath(s"$Root.windows.query-window"))
        try raw.getBoolean(s"$Root.windows.query-window")
        catch {
          case NonFatal(e) =>
            errs += s"$Root.windows.query-window: ${e.getMessage}"
            true
        }
      else true
    def optInt(key: String, default: Int): Int =
      if (raw.hasPath(s"$Root.$key")) int(key) else default
    val seed =
      if (raw.hasPath(s"$Root.paths.sample-seed"))
        try raw.getLong(s"$Root.paths.sample-seed")
        catch {
          case NonFatal(e) =>
            errs += s"$Root.paths.sample-seed: ${e.getMessage}"
            0L
        }
      else DefaultSampleSeed
    val c = GraphRunConfig(
      firstWindowEnd = int("windows.first-end"),
      secondWindowStart = int("windows.second-start"),
      secondWindowEnd = int("windows.second-end"),
      thirdWindowStart = int("windows.third-start"),
      queryWindow = queryWindow,
      shufflePartitions = int("shuffle-partitions"),
      checkpointInterval = int("checkpoint-interval"),
      maxHops = int("paths.max-hops"),
      maxSources = int("paths.max-sources"),
      sampledSources = int("paths.sampled-sources"),
      labelPropagationIterations = int("communities.label-propagation-iterations"),
      benchmarkPairsPath = str("paths.benchmark-pairs"),
      maxListedWorks = int("metrics.max-listed-works"),
      componentsMaxIterations = optInt("components.max-iterations", DefaultComponentsMaxIterations),
      minComponentSize = optInt("paths.min-component-size", DefaultMinComponentSize),
      estimateMaxHops = optInt("paths.estimate-max-hops", DefaultEstimateMaxHops),
      sampleSeed = seed,
      kcoreMaxIterations = optInt("kcore.max-iterations", DefaultKcoreMaxIterations)
    )
    val parsed = errs.result()
    if (parsed.nonEmpty) Left(parsed) else validate(c)
  }

  /** The rules of a configuration, after every key parsed. */
  def validate(c: GraphRunConfig): Either[Vector[String], GraphRunConfig] = {
    val b = Vector.newBuilder[String]
    def need(cond: Boolean, msg: => String): Unit = if (!cond) b += msg
    need(
      c.firstWindowEnd == TimeWindow.FirstCut && c.secondWindowStart == TimeWindow.FirstCut + 1,
      s"windows: the first cut must be ${TimeWindow.FirstCut}/${TimeWindow.FirstCut + 1} (D6-4), " +
        s"got ${c.firstWindowEnd}/${c.secondWindowStart}"
    )
    need(
      c.secondWindowEnd == TimeWindow.SecondCut && c.thirdWindowStart == TimeWindow.SecondCut + 1,
      s"windows: the second cut must be ${TimeWindow.SecondCut}/${TimeWindow.SecondCut + 1} " +
        s"(D6-4), got ${c.secondWindowEnd}/${c.thirdWindowStart}"
    )
    need(
      c.shufflePartitions >= 1,
      s"shuffle-partitions must be at least 1, got ${c.shufflePartitions}"
    )
    need(
      c.checkpointInterval >= 1,
      s"checkpoint-interval must be at least 1, got ${c.checkpointInterval}"
    )
    need(c.maxHops >= 1, s"paths.max-hops must be at least 1, got ${c.maxHops}")
    need(
      c.maxHops <= MaxMaxHops,
      s"paths.max-hops must be at most $MaxMaxHops, got ${c.maxHops}"
    )
    need(c.maxSources >= 0, s"paths.max-sources must not be negative, got ${c.maxSources}")
    need(
      c.sampledSources >= 0,
      s"paths.sampled-sources must not be negative, got ${c.sampledSources}"
    )
    need(
      c.labelPropagationIterations >= 1,
      "communities.label-propagation-iterations must be at least 1, got " +
        c.labelPropagationIterations
    )
    need(c.benchmarkPairsPath.strip().nonEmpty, "paths.benchmark-pairs must not be blank")
    need(
      c.defaultBenchmark || c.benchmarkPairsPath.contains(":/"),
      s"paths.benchmark-pairs must be '$DefaultBenchmark' or an absolute URI, got '${c.benchmarkPairsPath}'"
    )
    need(
      c.componentsMaxIterations >= 1,
      s"components.max-iterations must be at least 1, got ${c.componentsMaxIterations}"
    )
    need(
      c.minComponentSize >= 2,
      s"paths.min-component-size must be at least 2, got ${c.minComponentSize}"
    )
    need(
      c.estimateMaxHops >= 1,
      s"paths.estimate-max-hops must be at least 1, got ${c.estimateMaxHops}"
    )
    need(
      c.kcoreMaxIterations >= 1,
      s"kcore.max-iterations must be at least 1, got ${c.kcoreMaxIterations}"
    )
    need(
      c.maxListedWorks == 20,
      s"metrics.max-listed-works must be 20 (ResearcherMetricsV2.MaxListedWorks), got ${c.maxListedWorks}"
    )
    val es = b.result()
    if (es.isEmpty) Right(c) else Left(es)
  }
}

/** The command line of [[GraphRun]] (work order S1 item 1). */
final case class GraphRunArgs(
    curatedRoot: String,
    hadoopRunId: String,
    erRoot: String,
    erRunId: String,
    graphRoot: String,
    graphRunId: String,
    startedAt: String,
    configPath: String,
    master: Option[String]
)

object GraphRunArgs {

  /**
   * The master of a run started without `--master` and without a `spark.master` already set (by
   * `spark-submit`); see [[SparkSessions.plan]].
   */
  val DefaultMaster: String = "local[*]"

  val Usage: String =
    "usage: GraphRun --curated-root <uri> --hadoop-run <run1:...> --er-root <uri> " +
      "--er-run <run1:...> --graph-root <uri> --graph-run <run1:...> --started-at <ISO-8601 UTC> " +
      "--config <file> [--master <url>]"

  private val Required: Vector[String] = Vector(
    "--curated-root",
    "--hadoop-run",
    "--er-root",
    "--er-run",
    "--graph-root",
    "--graph-run",
    "--started-at",
    "--config"
  )

  private val Known: Set[String] = Required.toSet + "--master"

  /** Parses `--key value` pairs; Left with every problem (a usage error, exit 2). */
  def parse(args: Seq[String]): Either[Vector[String], GraphRunArgs] = {
    val errs = Vector.newBuilder[String]
    val values = scala.collection.mutable.LinkedHashMap.empty[String, String]
    var i = 0
    while (i < args.length) {
      val k = args(i)
      if (!Known.contains(k)) {
        errs += s"unknown argument '$k'"
        i += 1
      } else if (i + 1 >= args.length) {
        errs += s"missing value for $k"
        i += 1
      } else {
        if (values.contains(k)) errs += s"argument $k given twice"
        values(k) = args(i + 1)
        i += 2
      }
    }
    Required.filterNot(values.contains).foreach(k => errs += s"missing required argument $k")
    val early = errs.result()
    if (early.nonEmpty) Left(early)
    else {
      val a = GraphRunArgs(
        curatedRoot = values("--curated-root"),
        hadoopRunId = values("--hadoop-run"),
        erRoot = values("--er-root"),
        erRunId = values("--er-run"),
        graphRoot = values("--graph-root"),
        graphRunId = values("--graph-run"),
        startedAt = values("--started-at"),
        configPath = values("--config"),
        master = values.get("--master")
      )
      val b = Vector.newBuilder[String]
      Seq("--curated-root" -> a.curatedRoot, "--er-root" -> a.erRoot, "--graph-root" -> a.graphRoot)
        .foreach((k, v) => CuratedLayout.validateRoot(v).left.foreach(m => b += s"$k: $m"))
      Seq("--hadoop-run" -> a.hadoopRunId, "--er-run" -> a.erRunId, "--graph-run" -> a.graphRunId)
        .foreach((k, v) => if (!RunIds.isValid(v)) b += s"$k: '$v' is not a run1: run ID")
      val runs = Seq(a.hadoopRunId, a.erRunId, a.graphRunId)
      if (runs.distinct.size != runs.size)
        b += "the Hadoop, entity-resolution and graph run IDs must differ"
      if (!isUtcInstant(a.startedAt))
        b += s"--started-at: '${a.startedAt}' is not an ISO-8601 UTC instant"
      if (a.master.exists(_.strip().isEmpty)) b += "--master must not be blank"
      val es = b.result()
      if (es.isEmpty) Right(a) else Left(es)
    }
  }

  private def isUtcInstant(s: String): Boolean =
    s.endsWith("Z") && (try { Instant.parse(s); true }
    catch { case _: DateTimeParseException => false })
}
