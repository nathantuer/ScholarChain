package scholarchain.core.config

import java.net.URI
import java.nio.file.Path
import scala.jdk.CollectionConverters.*
import scala.util.Try

import com.typesafe.config.{
  Config,
  ConfigException,
  ConfigFactory,
  ConfigParseOptions,
  ConfigResolveOptions
}
import scholarchain.core.ids.{RunIds, StableIds}
import scholarchain.core.model.SourceType

/** Storage zone of the S3 prefix convention (shared contract S3). */
enum Zone(val key: String) {
  case Raw extends Zone("raw")
  case Curated extends Zone("curated")
  case Derived extends Zone("derived")
}

final case class StorageConfig(rawBucket: String, curatedBucket: String, derivedBucket: String) {

  def bucket(zone: Zone): String = zone match {
    case Zone.Raw => rawBucket
    case Zone.Curated => curatedBucket
    case Zone.Derived => derivedBucket
  }

  /**
   * `s3://{bucket}/{zone}/{source_key}/snapshot={snapshot}/` (shared contract S3). The snapshot
   * must be a valid label (S3a: no `:`, space or `/`), and a `SCHOLARCHAIN` snapshot must be
   * `run-<uuid>`; otherwise the prefix is rejected, so no rendered path segment contains `:`.
   */
  def prefix(zone: Zone, source: SourceType, snapshot: String): Either[String, String] =
    if (!StableIds.isSnapshotLabel(snapshot))
      Left(s"malformed snapshot label '$snapshot'")
    else if (source == SourceType.ScholarChain && !RunIds.isRunSnapshotLabel(snapshot))
      Left(s"a SCHOLARCHAIN snapshot must be run-<uuid>, got '$snapshot'")
    else Right(s"s3://${bucket(zone)}/${zone.key}/${source.manifestKey}/snapshot=$snapshot/")

  /** Prefix of the records a run derives: `derived/scholarchain/snapshot=run-<uuid>/`. */
  def runPrefix(zone: Zone, runId: String): Either[String, String] =
    RunIds.snapshotLabel(runId).flatMap(prefix(zone, SourceType.ScholarChain, _))
}

final case class GraphConfig(windowStartYear: Int, windowEndYear: Int, policyVersion: String)

/**
 * Entity-resolution thresholds: a candidate at or above `acceptThreshold` may be accepted; below
 * `reviewThreshold` it is rejected; in between it is unresolved or sent to bounded adjudication.
 */
final case class EntityResolutionConfig(
    acceptThreshold: Double,
    reviewThreshold: Double,
    policyVersion: String
)

/** Bridge-researcher algorithm parameters (no defaults; fixed per run by configuration). */
final case class BridgeConfig(algorithm: String, sampleFraction: Double, topK: Int, seed: Long)

final case class RuntimeConfig(
    answerModelId: String,
    embeddingModelId: String,
    graphEndpoint: String,
    vectorIndexName: String
)

enum RunMode(val key: String) {
  case Local extends RunMode("local")
  case Aws extends RunMode("aws")
}

final case class ScholarChainConfig(
    configVersion: Int,
    runMode: RunMode,
    logLevel: String,
    storage: StorageConfig,
    graph: GraphConfig,
    entityResolution: EntityResolutionConfig,
    bridge: BridgeConfig,
    runtime: RuntimeConfig
)

/** One configuration problem, naming the key and its environment variable. */
final case class ConfigError(key: String, envVar: String, message: String) {
  override def toString: String = s"$key (environment variable $envVar): $message"
}

/** Where the environment configuration file comes from (precedence level 2). */
enum ConfigSource {

  /** No environment file: only environment variables and reference.conf. */
  case NoFile

  /** An explicitly given file, for example the value of `-Dconfig.file` read by the caller. */
  case File(path: Path)

  /** A classpath resource (tests and packaged examples). */
  case Resource(name: String)

  /** HOCON text. */
  case Text(hocon: String)
}

/**
 * Versioned HOCON configuration loader (CONTRACTS.md section 8). Status: accepted with Phase 3 by
 * the human 2026-11-07; the Hadoop keys of section 8.1 approved 2026-11-08 (G2-9).
 *
 * Precedence, highest first:
 *   1. an environment variable from [[ConfigLoader.EnvironmentMapping]] (the environment is an
 *      injected map; the loader never reads the process environment itself);
 *   2. the explicitly given environment configuration file ([[ConfigSource]]);
 *   3. `reference.conf` (config version and safe local defaults only).
 *
 * The loader never calls `ConfigFactory.load`, never reads system properties, and resolves
 * substitutions with `ConfigResolveOptions.noSystem()`, so `${?VAR}` in a file does not read the
 * process environment.
 */
object ConfigLoader {

  val SupportedConfigVersions: Set[Int] = Set(1)

  val KeyConfigVersion = "scholarchain.config-version"
  val KeyRunMode = "scholarchain.run-mode"
  val KeyLogLevel = "scholarchain.log-level"
  val KeyRawBucket = "scholarchain.storage.raw-bucket"
  val KeyCuratedBucket = "scholarchain.storage.curated-bucket"
  val KeyDerivedBucket = "scholarchain.storage.derived-bucket"
  val KeyWindowStart = "scholarchain.graph.window-start-year"
  val KeyWindowEnd = "scholarchain.graph.window-end-year"
  val KeyGraphPolicy = "scholarchain.graph.policy-version"
  val KeyAcceptThreshold = "scholarchain.entity-resolution.accept-threshold"
  val KeyReviewThreshold = "scholarchain.entity-resolution.review-threshold"
  val KeyErPolicy = "scholarchain.entity-resolution.policy-version"
  val KeyBridgeAlgorithm = "scholarchain.bridge.algorithm"
  val KeyBridgeSampleFraction = "scholarchain.bridge.sample-fraction"
  val KeyBridgeTopK = "scholarchain.bridge.top-k"
  val KeyBridgeSeed = "scholarchain.bridge.seed"
  val KeyAnswerModel = "scholarchain.runtime.answer-model-id"
  val KeyEmbeddingModel = "scholarchain.runtime.embedding-model-id"
  val KeyGraphEndpoint = "scholarchain.runtime.graph-endpoint"
  val KeyVectorIndex = "scholarchain.runtime.vector-index-name"

  /** Every configuration key, in documentation order. */
  val Keys: Vector[String] = Vector(
    KeyConfigVersion,
    KeyRunMode,
    KeyLogLevel,
    KeyRawBucket,
    KeyCuratedBucket,
    KeyDerivedBucket,
    KeyWindowStart,
    KeyWindowEnd,
    KeyGraphPolicy,
    KeyAcceptThreshold,
    KeyReviewThreshold,
    KeyErPolicy,
    KeyBridgeAlgorithm,
    KeyBridgeSampleFraction,
    KeyBridgeTopK,
    KeyBridgeSeed,
    KeyAnswerModel,
    KeyEmbeddingModel,
    KeyGraphEndpoint,
    KeyVectorIndex
  )

  /**
   * Environment variable name of a key: `SCHOLARCHAIN_` + the path after `scholarchain.`, upper
   * case, with `.` and `-` replaced by `_`. For example `scholarchain.storage.raw-bucket` is
   * `SCHOLARCHAIN_STORAGE_RAW_BUCKET`.
   */
  def envVarFor(key: String): String =
    "SCHOLARCHAIN_" + key
      .stripPrefix("scholarchain.")
      .toUpperCase(java.util.Locale.ROOT)
      .replace('.', '_')
      .replace('-', '_')

  /** The explicit environment-variable mapping: variable name to configuration key. */
  val EnvironmentMapping: Vector[(String, String)] = Keys.map(k => envVarFor(k) -> k)

  private val LogLevels = Vector("TRACE", "DEBUG", "INFO", "WARN", "ERROR")
  private val BucketPattern = "^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$".r
  private[config] val SecretLikeKey = "(?i).*(password|secret|token|access-key|private-key).*".r

  private[config] def parseSource(source: ConfigSource): Either[String, Config] = {
    val strict = ConfigParseOptions.defaults().setAllowMissing(false)
    try
      Right(source match {
        case ConfigSource.NoFile => ConfigFactory.empty()
        case ConfigSource.File(p) => ConfigFactory.parseFile(p.toFile, strict)
        case ConfigSource.Resource(n) =>
          ConfigFactory.parseResources(getClass.getClassLoader, n, strict)
        case ConfigSource.Text(h) => ConfigFactory.parseString(h)
      })
    catch { case e: ConfigException => Left(e.getMessage) }
  }

  private[config] def reference: Config =
    ConfigFactory.parseResources(getClass.getClassLoader, "reference.conf")

  /** Loads, merges by precedence, and validates. Errors accumulate. */
  def load(
      env: Map[String, String],
      source: ConfigSource
  ): Either[Vector[ConfigError], ScholarChainConfig] =
    loadWith(env, source, EnvironmentMapping)(build)

  /**
   * The shared loading procedure: parse the file, overlay the mapped environment variables, fall
   * back to `reference.conf`, resolve without system access, then `build`. Used by [[load]] and by
   * the additive section loaders (for example [[HadoopConfigLoader]]).
   */
  private[config] def loadWith[A](
      env: Map[String, String],
      source: ConfigSource,
      mapping: Vector[(String, String)]
  )(build: Config => Either[Vector[ConfigError], A]): Either[Vector[ConfigError], A] =
    parseSource(source) match {
      case Left(m) => Left(Vector(ConfigError("(file)", "-", s"cannot read configuration: $m")))
      case Right(fileConf) =>
        val envEntries = mapping.collect {
          case (v, k) if env.contains(v) => k -> env(v)
        }.toMap
        val envConf = ConfigFactory.parseMap(envEntries.asJava, "environment variables")
        try {
          val merged = envConf
            .withFallback(fileConf)
            .withFallback(reference)
            .resolve(ConfigResolveOptions.noSystem())
          build(merged)
        } catch {
          case e: ConfigException =>
            Left(
              Vector(ConfigError("(file)", "-", s"cannot resolve configuration: ${e.getMessage}"))
            )
        }
    }

  private[config] final class Reader(conf: Config) {
    var errors: Vector[ConfigError] = Vector.empty

    def fail(key: String, msg: String): Unit =
      errors :+= ConfigError(key, envVarFor(key), msg)

    private def get[A](key: String, f: Config => A): Option[A] =
      if (!conf.hasPath(key)) {
        fail(
          key,
          s"missing required key $key; set it in the environment configuration file or with " +
            s"environment variable ${envVarFor(key)}"
        )
        None
      } else
        try Some(f(conf))
        catch {
          case e: ConfigException =>
            fail(key, s"invalid value: ${e.getMessage}")
            None
        }

    def string(key: String): Option[String] =
      get(key, _.getString(key)).flatMap { s =>
        if (s.strip().isEmpty) { fail(key, "must not be blank"); None }
        else Some(s)
      }

    def int(key: String): Option[Int] = get(key, _.getInt(key))
    def long(key: String): Option[Long] = get(key, _.getLong(key))
    def double(key: String): Option[Double] = get(key, _.getDouble(key)).flatMap { d =>
      if (d.isNaN || d.isInfinite) { fail(key, s"must be finite, got $d"); None }
      else Some(d)
    }

    def require(key: String, cond: Boolean, msg: => String): Unit = if (!cond) fail(key, msg)
  }

  private def build(conf: Config): Either[Vector[ConfigError], ScholarChainConfig] = {
    val r = Reader(conf)

    if (conf.hasPath("scholarchain"))
      conf.getConfig("scholarchain").entrySet().asScala.map(_.getKey).toVector.sorted.foreach { k =>
        val full = s"scholarchain.$k"
        if (SecretLikeKey.matches(k.split('.').last) && !k.endsWith("-arn"))
          r.fail(
            full,
            "secret-like keys are not allowed; reference secrets by Secrets Manager ARN (*-arn)"
          )
      }

    val version = r.int(KeyConfigVersion)
    version.foreach(v =>
      r.require(
        KeyConfigVersion,
        SupportedConfigVersions.contains(v),
        s"unsupported config-version $v (supported: ${SupportedConfigVersions.toVector.sorted.mkString(", ")})"
      )
    )

    val runMode = r.string(KeyRunMode).flatMap { s =>
      val m = RunMode.values.find(_.key == s)
      if (m.isEmpty)
        r.fail(
          KeyRunMode,
          s"unknown run-mode '$s' (allowed: ${RunMode.values.map(_.key).mkString(", ")})"
        )
      m
    }
    val logLevel = r.string(KeyLogLevel).flatMap { s =>
      if (LogLevels.contains(s)) Some(s)
      else {
        r.fail(KeyLogLevel, s"unknown log-level '$s' (allowed: ${LogLevels.mkString(", ")})"); None
      }
    }

    def bucket(key: String): Option[String] = r.string(key).flatMap { b =>
      if (BucketPattern.matches(b) && !b.contains("..")) Some(b)
      else { r.fail(key, s"'$b' is not a valid S3 bucket name"); None }
    }
    val raw = bucket(KeyRawBucket)
    val curated = bucket(KeyCuratedBucket)
    val derived = bucket(KeyDerivedBucket)

    val start = r.int(KeyWindowStart)
    val end = r.int(KeyWindowEnd)
    start.foreach(y =>
      r.require(KeyWindowStart, y >= 1000 && y <= 9999, s"year $y is outside 1000..9999")
    )
    end.foreach(y =>
      r.require(KeyWindowEnd, y >= 1000 && y <= 9999, s"year $y is outside 1000..9999")
    )
    for (s <- start; e <- end)
      r.require(KeyWindowStart, s <= e, s"graph window start year $s exceeds end year $e")
    val graphPolicy = r.string(KeyGraphPolicy)

    def threshold(key: String): Option[Double] = r.double(key).flatMap { d =>
      if (d >= 0.0 && d <= 1.0) Some(d)
      else { r.fail(key, s"threshold $d is outside [0, 1]"); None }
    }
    val accept = threshold(KeyAcceptThreshold)
    val review = threshold(KeyReviewThreshold)
    for (a <- accept; v <- review)
      r.require(KeyReviewThreshold, v <= a, s"review-threshold $v exceeds accept-threshold $a")
    val erPolicy = r.string(KeyErPolicy)

    val algorithm = r.string(KeyBridgeAlgorithm)
    val sampleFraction = r.double(KeyBridgeSampleFraction).flatMap { d =>
      if (d > 0.0 && d <= 1.0) Some(d)
      else { r.fail(KeyBridgeSampleFraction, s"$d is outside (0, 1]"); None }
    }
    val topK = r.int(KeyBridgeTopK).flatMap { k =>
      if (k >= 1) Some(k) else { r.fail(KeyBridgeTopK, s"must be at least 1, got $k"); None }
    }
    val seed = r.long(KeyBridgeSeed)

    val answerModel = r.string(KeyAnswerModel)
    val embeddingModel = r.string(KeyEmbeddingModel)
    val endpoint = r.string(KeyGraphEndpoint).flatMap { s =>
      Try(new URI(s)).toOption.filter(u => u.isAbsolute && u.getHost != null) match {
        case Some(_) => Some(s)
        case None => r.fail(KeyGraphEndpoint, s"'$s' is not an absolute URI with a host"); None
      }
    }
    val vectorIndex = r.string(KeyVectorIndex)

    val result = for {
      v <- version
      m <- runMode
      l <- logLevel
      rb <- raw
      cb <- curated
      db <- derived
      s <- start
      e <- end
      gp <- graphPolicy
      a <- accept
      rv <- review
      ep <- erPolicy
      al <- algorithm
      sf <- sampleFraction
      k <- topK
      sd <- seed
      am <- answerModel
      em <- embeddingModel
      ge <- endpoint
      vi <- vectorIndex
    } yield ScholarChainConfig(
      v,
      m,
      l,
      StorageConfig(rb, cb, db),
      GraphConfig(s, e, gp),
      EntityResolutionConfig(a, rv, ep),
      BridgeConfig(al, sf, k, sd),
      RuntimeConfig(am, em, ge, vi)
    )
    if (r.errors.nonEmpty) Left(r.errors)
    else result.toRight(Vector(ConfigError("(config)", "-", "configuration incomplete")))
  }
}
