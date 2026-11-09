package scholarchain.core.config

import scala.jdk.CollectionConverters.*

import com.typesafe.config.{Config, ConfigValueType}
import scholarchain.core.layout.CuratedLayout

/**
 * Configuration of the Hadoop stage (CONTRACTS.md section 8.1; Phase 4 proposal, P4-9). An additive
 * section, `scholarchain.hadoop`, loaded by its own loader ([[HadoopConfigLoader]]): existing
 * configuration files without it keep loading through [[ConfigLoader]] unchanged, and
 * [[ConfigLoader]] ignores this section.
 *
 * @param outputRoot
 *   Hadoop FileSystem root URI of the curated output ([[CuratedLayout.validateRoot]]).
 * @param oversizeTeamThreshold
 *   a team with more authors than this is **flagged and counted** as oversize; it is never dropped,
 *   and all of its n(n-1)/2 pairs are still emitted (detection only).
 * @param maxBlockSize
 *   the largest blocking group expanded in full; a larger group is handled by
 *   `oversizeBlockPolicy`.
 * @param oversizeBlockPolicy
 *   name of the deterministic, documented policy for groups above `maxBlockSize`. Core checks only
 *   its syntax; the Hadoop stage defines the names it implements, rejects any other name at job
 *   setup, and reports every candidate the policy does not emit.
 * @param reduceTasks
 *   reduce-task (partition) count of every job without an override.
 * @param jobReduceTasks
 *   optional per-job overrides, job name to reduce-task count (file only; no environment variable).
 * @param titlePrefixTokens
 *   token count `n` of the title prefix block key (`BlockingKeys.titlePrefix`).
 * @param titleTokenMinLength
 *   minimum token length of the title token block keys (`BlockingKeys.titleTokens`).
 */
final case class HadoopConfig(
    configVersion: Int,
    outputRoot: String,
    oversizeTeamThreshold: Int,
    maxBlockSize: Int,
    oversizeBlockPolicy: String,
    reduceTasks: Int,
    jobReduceTasks: Map[String, Int],
    titlePrefixTokens: Int,
    titleTokenMinLength: Int
) {

  /** The reduce-task count of `job`: its override, or [[reduceTasks]]. */
  def reduceTasksFor(job: String): Int = jobReduceTasks.getOrElse(job, reduceTasks)

  /** True when a team of `authorCount` authors is oversize (flag and count; never drop). */
  def isOversizeTeam(authorCount: Int): Boolean = authorCount > oversizeTeamThreshold
}

/**
 * Loader of the `scholarchain.hadoop` section. Same rules as [[ConfigLoader]] (CONTRACTS.md section
 * 8): precedence environment variable, then the environment file, then `reference.conf`; required
 * keys without defaults; the `SCHOLARCHAIN_` environment-variable mapping; errors accumulate.
 */
object HadoopConfigLoader {

  val KeyOutputRoot = "scholarchain.hadoop.output-root"
  val KeyOversizeTeamThreshold = "scholarchain.hadoop.oversize-team-threshold"
  val KeyMaxBlockSize = "scholarchain.hadoop.max-block-size"
  val KeyOversizeBlockPolicy = "scholarchain.hadoop.oversize-block-policy"
  val KeyReduceTasks = "scholarchain.hadoop.reduce-tasks"
  val KeyJobReduceTasks = "scholarchain.hadoop.job-reduce-tasks"
  val KeyTitlePrefixTokens = "scholarchain.hadoop.blocking.title-prefix-words"
  val KeyTitleTokenMinLength = "scholarchain.hadoop.blocking.title-word-min-length"

  /** Keys with an environment variable (every key except the per-job override object). */
  val Keys: Vector[String] = Vector(
    ConfigLoader.KeyConfigVersion,
    KeyOutputRoot,
    KeyOversizeTeamThreshold,
    KeyMaxBlockSize,
    KeyOversizeBlockPolicy,
    KeyReduceTasks,
    KeyTitlePrefixTokens,
    KeyTitleTokenMinLength
  )

  /** The explicit environment-variable mapping of this section (same rule as [[ConfigLoader]]). */
  val EnvironmentMapping: Vector[(String, String)] =
    Keys.map(k => ConfigLoader.envVarFor(k) -> k)

  /** Highest partition number a part-file name can carry is 99999, so at most 100000 tasks. */
  val MaxReduceTasks: Int = 100000

  private val PolicyPattern = "^[a-z][a-z0-9-]*$".r
  private val JobPattern = "^[a-z][a-z0-9-]*$".r

  def load(
      env: Map[String, String],
      source: ConfigSource
  ): Either[Vector[ConfigError], HadoopConfig] =
    ConfigLoader.loadWith(env, source, EnvironmentMapping)(build)

  private def build(conf: Config): Either[Vector[ConfigError], HadoopConfig] = {
    val r = ConfigLoader.Reader(conf)

    if (conf.hasPath("scholarchain.hadoop"))
      conf
        .getConfig("scholarchain.hadoop")
        .entrySet()
        .asScala
        .map(_.getKey)
        .toVector
        .sorted
        .foreach { k =>
          if (ConfigLoader.SecretLikeKey.matches(k.split('.').last) && !k.endsWith("-arn"))
            r.fail(
              s"scholarchain.hadoop.$k",
              "secret-like keys are not allowed; reference secrets by Secrets Manager ARN (*-arn)"
            )
        }

    val version = r.int(ConfigLoader.KeyConfigVersion)
    version.foreach(v =>
      r.require(
        ConfigLoader.KeyConfigVersion,
        ConfigLoader.SupportedConfigVersions.contains(v),
        s"unsupported config-version $v " +
          s"(supported: ${ConfigLoader.SupportedConfigVersions.toVector.sorted.mkString(", ")})"
      )
    )

    val root = r.string(KeyOutputRoot).flatMap { s =>
      CuratedLayout.validateRoot(s) match {
        case Right(v) => Some(v)
        case Left(m) => r.fail(KeyOutputRoot, m); None
      }
    }

    def atLeast(key: String, min: Int): Option[Int] = r.int(key).flatMap { n =>
      if (n >= min) Some(n) else { r.fail(key, s"must be at least $min, got $n"); None }
    }
    def tasks(key: String, n: Int): Option[Int] =
      if (n >= 1 && n <= MaxReduceTasks) Some(n)
      else { r.fail(key, s"must be in 1..$MaxReduceTasks, got $n"); None }

    val teamThreshold = atLeast(KeyOversizeTeamThreshold, 2)
    val maxBlock = atLeast(KeyMaxBlockSize, 2)
    val policy = r.string(KeyOversizeBlockPolicy).flatMap { s =>
      if (PolicyPattern.matches(s)) Some(s)
      else { r.fail(KeyOversizeBlockPolicy, s"'$s' must match [a-z][a-z0-9-]*"); None }
    }
    val reduce = r.int(KeyReduceTasks).flatMap(tasks(KeyReduceTasks, _))
    val prefixTokens = atLeast(KeyTitlePrefixTokens, 1)
    val minLength = atLeast(KeyTitleTokenMinLength, 1)

    val overrides: Map[String, Int] =
      if (!conf.hasPath(KeyJobReduceTasks)) Map.empty
      else if (conf.getValue(KeyJobReduceTasks).valueType() != ConfigValueType.OBJECT) {
        r.fail(KeyJobReduceTasks, "must be an object of job name to reduce-task count"); Map.empty
      } else {
        val obj = conf.getConfig(KeyJobReduceTasks)
        obj
          .root()
          .keySet()
          .asScala
          .toVector
          .sorted
          .flatMap { job =>
            val key = s"$KeyJobReduceTasks.$job"
            if (!JobPattern.matches(job)) {
              r.fail(key, s"job name '$job' must match [a-z][a-z0-9-]*"); None
            } else
              r.int(key).flatMap(tasks(key, _)).map(job -> _)
          }
          .toMap
      }

    val result = for {
      v <- version
      o <- root
      t <- teamThreshold
      b <- maxBlock
      p <- policy
      n <- reduce
      pt <- prefixTokens
      ml <- minLength
    } yield HadoopConfig(v, o, t, b, p, n, overrides, pt, ml)
    if (r.errors.nonEmpty) Left(r.errors)
    else result.toRight(Vector(ConfigError("(config)", "-", "configuration incomplete")))
  }
}
