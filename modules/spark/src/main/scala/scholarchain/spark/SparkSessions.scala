package scholarchain.spark

import org.apache.spark.SparkConf
import org.apache.spark.sql.SparkSession

/**
 * Factory for the SparkSessions of tests, local runs and cluster runs (work orders S0 and S6 Part
 * C).
 *
 * Local masters (`local`, `local[...]`, `local-cluster[...]`): Spark UI disabled,
 * `spark.sql.session.timeZone=UTC`, driver bound to the loopback address ([[FixedConf]]). Cluster
 * masters (for example `yarn` from `spark-submit --master yarn --deploy-mode client` on EMR): the
 * master comes from `spark-submit` and the driver address is left to Spark, so executors on other
 * nodes can reach the driver ([[ClusterConf]]: UI off and UTC only). No AWS or remote-filesystem
 * configuration is set here; jobs that read S3 get that configuration from the EMR runtime, never
 * from this factory.
 *
 * `SparkSession.builder().getOrCreate()` returns an already active session when one exists, and
 * then static settings (master, UI) of the existing session win. Callers stop the session they
 * created before creating another one with different static settings.
 */
object SparkSessions {

  /** Settings this factory always applies to a local master; exposed so tests can assert them. */
  val FixedConf: Map[String, String] = Map(
    "spark.ui.enabled" -> "false",
    "spark.sql.session.timeZone" -> "UTC",
    "spark.driver.host" -> "127.0.0.1",
    "spark.driver.bindAddress" -> "127.0.0.1"
  )

  /** Settings applied to a cluster master: [[FixedConf]] without the loopback driver address. */
  val ClusterConf: Map[String, String] =
    FixedConf -- Seq("spark.driver.host", "spark.driver.bindAddress")

  /** True for Spark's local masters, which run the executors inside the driver's JVM or host. */
  def isLocal(master: String): Boolean = master == "local" || master.startsWith("local[") ||
    master.startsWith("local-cluster[")

  /**
   * How a session is built.
   *
   * @param master
   *   the master given to the builder; None leaves the `spark.master` already set (by
   *   `spark-submit`) in place
   * @param effectiveMaster
   *   the master the session will run on
   * @param conf
   *   the fixed settings ([[FixedConf]] for a local master, [[ClusterConf]] otherwise)
   * @param source
   *   where the master came from: `argument` (`--master`), `spark-conf` (a pre-set `spark.master`)
   *   or `default` ([[GraphRunArgs.DefaultMaster]])
   */
  final case class SessionPlan(
      master: Option[String],
      effectiveMaster: String,
      conf: Map[String, String],
      source: String
  )

  /**
   * Chooses the master and the fixed settings (work order S6 Part C). A pre-set `spark.master`
   * (`spark-submit` sets it as a system property before it calls `main`) is respected: the builder
   * gets no master. `--master` equal to the pre-set master is accepted; a different one is a usage
   * error. Without either, the default `local[*]`. The loopback driver address is forced only for a
   * local master.
   */
  def plan(masterArg: Option[String], preset: Option[String]): Either[String, SessionPlan] =
    (masterArg, preset.filter(_.strip().nonEmpty)) match {
      case (Some(m), Some(p)) if m != p =>
        Left(
          s"--master '$m' differs from spark.master '$p' already set (by spark-submit); " +
            "omit --master on a cluster"
        )
      case (_, Some(p)) => Right(SessionPlan(None, p, confFor(p), "spark-conf"))
      case (Some(m), None) => Right(SessionPlan(Some(m), m, confFor(m), "argument"))
      case (None, None) =>
        val m = GraphRunArgs.DefaultMaster
        Right(SessionPlan(Some(m), m, confFor(m), "default"))
    }

  private def confFor(master: String): Map[String, String] =
    if (isLocal(master)) FixedConf else ClusterConf

  /** The `spark.master` already set in this JVM (system properties), if any. */
  def presetMaster(conf: SparkConf = new SparkConf()): Option[String] =
    conf.getOption("spark.master")

  /**
   * Creates (or returns the active) local SparkSession with [[FixedConf]] (tests and local runs).
   *
   * @param master
   *   Spark master URL, for example `local[2]`
   * @param appName
   *   application name
   * @param shufflePartitions
   *   value of `spark.sql.shuffle.partitions`; must be positive
   * @param checkpointDir
   *   directory set as the SparkContext checkpoint directory
   * @param extraConf
   *   additional settings; they cannot override [[FixedConf]]
   */
  def local(
      master: String,
      appName: String,
      shufflePartitions: Int,
      checkpointDir: String,
      extraConf: Map[String, String] = Map.empty
  ): SparkSession = {
    require(master.nonEmpty, "master must not be empty")
    session(
      SessionPlan(Some(master), master, FixedConf, "argument"),
      appName,
      shufflePartitions,
      checkpointDir,
      extraConf
    )
  }

  /** Creates (or returns the active) SparkSession of a [[SessionPlan]]. */
  def session(
      plan: SessionPlan,
      appName: String,
      shufflePartitions: Int,
      checkpointDir: String,
      extraConf: Map[String, String] = Map.empty
  ): SparkSession = {
    require(appName.nonEmpty, "appName must not be empty")
    require(shufflePartitions > 0, s"shufflePartitions must be positive, got $shufflePartitions")
    require(checkpointDir.nonEmpty, "checkpointDir must not be empty")
    val overridden = extraConf.keySet.intersect(FixedConf.keySet)
    require(overridden.isEmpty, s"extraConf must not override fixed settings: $overridden")

    val conf =
      extraConf ++ plan.conf + ("spark.sql.shuffle.partitions" -> shufflePartitions.toString)
    val base = plan.master.fold(SparkSession.builder())(m => SparkSession.builder().master(m))
    val builder = conf.foldLeft(base.appName(appName)) { case (b, (k, v)) => b.config(k, v) }
    val spark = builder.getOrCreate()
    spark.sparkContext.setCheckpointDir(checkpointDir)
    spark
  }
}
