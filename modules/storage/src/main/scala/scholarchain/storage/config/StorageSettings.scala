package scholarchain.storage.config

import scala.jdk.CollectionConverters.*

import com.typesafe.config.{
  Config,
  ConfigException,
  ConfigFactory,
  ConfigParseOptions,
  ConfigResolveOptions
}
import scholarchain.core.config.{ConfigError, ConfigLoader, ConfigSource}
import scholarchain.core.layout.CuratedLayout
import scholarchain.storage.retry.RetryPolicy
import scholarchain.storage.vectors.IndexMode

/** Neptune bulk loader `parallelism` allowed by the design (section 3.1): `LOW` or `MEDIUM`. */
enum LoaderParallelism(val wire: String) {
  case Low extends LoaderParallelism("LOW")
  case Medium extends LoaderParallelism("MEDIUM")
}

/**
 * How the SDK clients authenticate (`scholarchain.store.credentials`, STORAGE.md section 1.1,
 * decision H13-13). `profile`: the named profile `scholarchain.store.profile` (every CLI and
 * loader, and a local runtime). `container`: the ECS task role through the SDK's
 * `ContainerCredentialsProvider` only (the runtime services in ECS). Never the default chain.
 */
enum CredentialMode(val wire: String) {
  case Profile extends CredentialMode("profile")
  case Container extends CredentialMode("container")
}

/**
 * Storage configuration (STORAGE.md section 1). Names, endpoints, ARNs and the profile come from
 * Terraform outputs and the human; every limit has the design's default and a validated range. The
 * credential mode and region are explicit: adapters never use the default credential chain.
 *
 * Settings from [[StorageSettingsLoader.load]] (CLIs and loaders) always hold `credentials =
 * Profile`, a non-empty `profile` and a non-empty `loaderRoleArn`. Settings from
 * [[StorageSettingsLoader.loadRuntime]] may hold an empty `profile` (only with `credentials =
 * Container`) and an empty `loaderRoleArn` (the runtime starts no bulk load); the client builders
 * and `NeptuneLoaderConfig.from` refuse those empty values, so a loader cannot run on them.
 * `embeddingQueueUrl` and `embeddingDlqUrl` are set together or not at all (section 16.4).
 */
final case class StorageSettings(
    configVersion: Int,
    storeRoot: String,
    graphRoot: String,
    region: String,
    bucketRegion: String,
    profile: String,
    tablePrefix: String,
    vectorBucket: String,
    vectorIndexMode: IndexMode,
    filterableMetadataBudget: Int,
    totalMetadataBudget: Int,
    vectorBatchSize: Int,
    maxVectorKeyLength: Int,
    neptuneEndpoint: String,
    neptunePort: Int,
    loaderRoleArn: String,
    loaderParallelism: LoaderParallelism,
    loaderInFlight: Int,
    listLoaderJobsLimit: Int,
    loadPollTimeoutMinutes: Int,
    loaderErrorPages: Int,
    queryTimeoutSeconds: Int,
    itemInlineThresholdBytes: Int,
    dynamoDbConcurrency: Int,
    entityLinkResultBound: Int,
    evidenceBundleResultBound: Int,
    retry: RetryPolicy,
    dynamoDbRetry: RetryPolicy,
    credentials: CredentialMode = CredentialMode.Profile,
    embeddingQueueUrl: Option[String] = None,
    embeddingDlqUrl: Option[String] = None
) {

  /** Table name of one table (section 4): `<prefix>-<suffix>`. */
  def tableName(suffix: String): String = s"$tablePrefix-$suffix"
}

/**
 * Loader of the `scholarchain.store` section, with the conventions of core `ConfigLoader`:
 * precedence environment variable (from an injected map; the process environment is never read),
 * then the given file ([[ConfigSource]]), then `reference.conf`; resolution without system access;
 * errors accumulate; secret-like keys are refused (secrets are Secrets Manager ARNs only).
 */
object StorageSettingsLoader {

  private val P = "scholarchain.store"
  val KeyRoot = s"$P.root"
  val KeyGraphRoot = s"$P.graph-root"
  val KeyRegion = s"$P.region"
  val KeyBucketRegion = s"$P.bucket-region"
  val KeyProfile = s"$P.profile"
  val KeyTablePrefix = s"$P.dynamodb.table-prefix"
  val KeyItemInlineThreshold = s"$P.dynamodb.item-inline-threshold-bytes"
  val KeyDynamoDbConcurrency = s"$P.dynamodb.concurrency"
  val KeyEntityLinkBound = s"$P.dynamodb.entity-link-result-bound"
  val KeyEvidenceBundleBound = s"$P.dynamodb.evidence-bundle-result-bound"
  val KeyVectorBucket = s"$P.vectors.bucket"
  val KeyIndexMode = s"$P.vectors.index-mode"
  val KeyFilterableBudget = s"$P.vectors.filterable-metadata-budget-bytes"
  val KeyTotalBudget = s"$P.vectors.total-metadata-budget-bytes"
  val KeyVectorBatchSize = s"$P.vectors.batch-size"
  val KeyMaxVectorKeyLength = s"$P.vectors.max-key-length"
  val KeyNeptuneEndpoint = s"$P.neptune.endpoint"
  val KeyNeptunePort = s"$P.neptune.port"
  val KeyLoaderRoleArn = s"$P.neptune.loader-role-arn"
  val KeyLoaderParallelism = s"$P.neptune.loader-parallelism"
  val KeyLoaderInFlight = s"$P.neptune.loader-in-flight"
  val KeyListLoaderJobsLimit = s"$P.neptune.list-loader-jobs-limit"
  val KeyLoadPollTimeout = s"$P.neptune.load-poll-timeout-minutes"
  val KeyLoaderErrorPages = s"$P.neptune.loader-error-pages"
  val KeyQueryTimeout = s"$P.neptune.query-timeout-seconds"
  val KeyCredentials = s"$P.credentials"
  val KeyQueueEmbeddingUrl = s"$P.queue.embedding-url"
  val KeyQueueEmbeddingDlqUrl = s"$P.queue.embedding-dlq-url"
  private def retryKeys(base: String) = Vector(
    s"$base.max-attempts",
    s"$base.base-delay-millis",
    s"$base.max-delay-millis",
    s"$base.total-bound-millis"
  )
  val RetryKeys: Vector[String] = retryKeys(s"$P.retry")
  val DynamoDbRetryKeys: Vector[String] = retryKeys(s"$P.retry.dynamodb")

  /** Every key, each with environment variable `ConfigLoader.envVarFor(key)`. */
  val Keys: Vector[String] = Vector(
    ConfigLoader.KeyConfigVersion,
    KeyRoot,
    KeyGraphRoot,
    KeyRegion,
    KeyBucketRegion,
    KeyProfile,
    KeyTablePrefix,
    KeyItemInlineThreshold,
    KeyDynamoDbConcurrency,
    KeyEntityLinkBound,
    KeyEvidenceBundleBound,
    KeyVectorBucket,
    KeyIndexMode,
    KeyFilterableBudget,
    KeyTotalBudget,
    KeyVectorBatchSize,
    KeyMaxVectorKeyLength,
    KeyNeptuneEndpoint,
    KeyNeptunePort,
    KeyLoaderRoleArn,
    KeyLoaderParallelism,
    KeyLoaderInFlight,
    KeyListLoaderJobsLimit,
    KeyLoadPollTimeout,
    KeyLoaderErrorPages,
    KeyQueryTimeout,
    KeyCredentials,
    KeyQueueEmbeddingUrl,
    KeyQueueEmbeddingDlqUrl
  ) ++ RetryKeys ++ DynamoDbRetryKeys

  val EnvironmentMapping: Vector[(String, String)] = Keys.map(k => ConfigLoader.envVarFor(k) -> k)

  /** CLASSIC and ENHANCED metadata limits `[V9]` (section 5.1). */
  val ClassicFilterableBytes: Int = 2048
  val EnhancedFilterableBytes: Int = 40 * 1024
  val ClassicTotalBytes: Int = 40 * 1024
  val EnhancedTotalBytes: Int = 100 * 1024

  /** The DynamoDB item limit `[V7]`; the inline threshold must stay below it. */
  val ItemLimitBytes: Int = 400 * 1024

  private val RegionPattern = "^[a-z]{2}(-[a-z]+)+-[0-9]$".r
  private val ProfilePattern = "^[A-Za-z0-9_.+-]{1,64}$".r
  private val TablePrefixPattern = "^[A-Za-z0-9_.-]{3,200}$".r
  private val BucketPattern = "^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$".r
  private val HostPattern = "^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$".r
  private val RoleArnPattern = "^arn:aws[a-z-]*:iam::[0-9]{12}:role/[A-Za-z0-9+=,.@_/-]{1,512}$".r

  /** `https://sqs.<region>.amazonaws.com[.cn]/<12-digit account>/<queue name>` (groups: Region). */
  private[storage] val QueueUrlPattern =
    "^https://sqs\\.([a-z]{2}(?:-[a-z]+)+-[0-9])\\.amazonaws\\.com(\\.cn)?/[0-9]{12}/([A-Za-z0-9_-]{1,80})$".r
  private val SecretLike = "(?i).*(password|secret|token|access-key|private-key).*".r

  private def parseSource(source: ConfigSource): Either[String, Config] = {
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

  /**
   * Settings of the CLIs and loaders: `credentials` must be `profile` (a `container` value is an
   * error on `scholarchain.store.credentials`), and `profile` and `neptune.loader-role-arn` are
   * required. Fails closed: every loader and CLI keeps its named profile (H13-13).
   */
  def load(
      env: Map[String, String],
      source: ConfigSource
  ): Either[Vector[ConfigError], StorageSettings] = loadFor(env, source, runtime = false)

  /**
   * Settings of the runtime services (STORAGE.md section 1.1): `credentials` may be `profile` or
   * `container`; `profile` is required only with `profile`; `neptune.loader-role-arn` is optional
   * (validated when present, else empty), because the runtime never starts a bulk load. Every other
   * key and check is that of [[load]].
   */
  def loadRuntime(
      env: Map[String, String],
      source: ConfigSource
  ): Either[Vector[ConfigError], StorageSettings] = loadFor(env, source, runtime = true)

  private def loadFor(
      env: Map[String, String],
      source: ConfigSource,
      runtime: Boolean
  ): Either[Vector[ConfigError], StorageSettings] =
    parseSource(source) match {
      case Left(m) => Left(Vector(ConfigError("(file)", "-", s"cannot read configuration: $m")))
      case Right(fileConf) =>
        val envEntries = EnvironmentMapping.collect {
          case (v, k) if env.contains(v) => k -> env(v)
        }.toMap
        try {
          val merged = ConfigFactory
            .parseMap(envEntries.asJava, "environment variables")
            .withFallback(fileConf)
            .withFallback(ConfigFactory.parseResources(getClass.getClassLoader, "reference.conf"))
            .resolve(ConfigResolveOptions.noSystem())
          build(merged, runtime)
        } catch {
          case e: ConfigException =>
            Left(
              Vector(ConfigError("(file)", "-", s"cannot resolve configuration: ${e.getMessage}"))
            )
        }
    }

  private final class Reader(conf: Config) {
    var errors: Vector[ConfigError] = Vector.empty
    def fail(key: String, msg: String): Unit =
      errors :+= ConfigError(key, ConfigLoader.envVarFor(key), msg)

    def string(key: String): Option[String] =
      if (!conf.hasPath(key)) {
        fail(key, s"missing required key $key (or ${ConfigLoader.envVarFor(key)})"); None
      } else
        try {
          val s = conf.getString(key)
          if (s.strip().isEmpty) { fail(key, "must not be blank"); None }
          else Some(s)
        } catch { case e: ConfigException => fail(key, s"invalid value: ${e.getMessage}"); None }

    def matching(key: String, rx: scala.util.matching.Regex, what: String): Option[String] =
      string(key).flatMap { s =>
        if (rx.matches(s)) Some(s) else { fail(key, s"'$s' is not $what"); None }
      }

    def intIn(key: String, default: Int, min: Int, max: Int): Option[Int] =
      longIn(key, default.toLong, min.toLong, max.toLong).map(_.toInt)

    def longIn(key: String, default: Long, min: Long, max: Long): Option[Long] = {
      val v =
        if (!conf.hasPath(key)) Some(default)
        else
          try Some(conf.getLong(key))
          catch { case e: ConfigException => fail(key, s"invalid value: ${e.getMessage}"); None }
      v.flatMap { n =>
        if (n >= min && n <= max) Some(n) else { fail(key, s"$n is outside $min..$max"); None }
      }
    }

    def choice[E](key: String, default: E, values: Seq[E], wire: E => String): Option[E] =
      if (!conf.hasPath(key)) Some(default)
      else
        string(key).flatMap { s =>
          val found = values.find(wire(_) == s)
          if (found.isEmpty)
            fail(key, s"unknown value '$s' (allowed: ${values.map(wire).mkString(", ")})")
          found
        }
  }

  private def build(
      conf: Config,
      runtime: Boolean
  ): Either[Vector[ConfigError], StorageSettings] = {
    val r = Reader(conf)

    if (conf.hasPath(P))
      conf.getConfig(P).entrySet().asScala.map(_.getKey).toVector.sorted.foreach { k =>
        if (SecretLike.matches(k.split('.').last) && !k.endsWith("-arn"))
          r.fail(
            s"$P.$k",
            "secret-like keys are not allowed; reference secrets by Secrets Manager ARN (*-arn)"
          )
      }

    val version = r.intIn(ConfigLoader.KeyConfigVersion, -1, 1, 1)

    def root(key: String): Option[String] = r.string(key).flatMap { s =>
      CuratedLayout.validateRoot(s) match {
        case Left(m) => r.fail(key, m); None
        case Right(v) if !(v.startsWith("s3://") || v.startsWith("s3a://")) =>
          r.fail(key, s"'$v' must be an s3:// or s3a:// URI"); None
        case Right(v) => Some(v)
      }
    }
    val storeRoot = root(KeyRoot)
    val graphRoot = root(KeyGraphRoot)
    val region = r.matching(KeyRegion, RegionPattern, "an AWS Region name")
    val bucketRegion = r.matching(KeyBucketRegion, RegionPattern, "an AWS Region name")
    for (a <- region; b <- bucketRegion)
      if (a != b)
        r.fail(
          KeyBucketRegion,
          s"bucket Region $b differs from Region $a (the bulk loader needs the same Region)"
        )
    val credentials =
      r.choice(KeyCredentials, CredentialMode.Profile, CredentialMode.values.toSeq, _.wire)
    if (!runtime && credentials.contains(CredentialMode.Container))
      r.fail(
        KeyCredentials,
        "loaders and CLIs authenticate with a named profile (credentials = profile); " +
          "container credentials are for the runtime services only"
      )
    // Optional key: absent is "" (runtime only); present must match.
    def optional(key: String, rx: scala.util.matching.Regex, what: String): Option[String] =
      if (conf.hasPath(key)) r.matching(key, rx, what) else Some("")
    val profileRequired = !runtime || credentials.contains(CredentialMode.Profile)
    val profile =
      if (profileRequired) r.matching(KeyProfile, ProfilePattern, "a profile name")
      else optional(KeyProfile, ProfilePattern, "a profile name")
    val tablePrefix = r.matching(KeyTablePrefix, TablePrefixPattern, "a table name prefix")
    val itemThreshold = r.intIn(KeyItemInlineThreshold, 300 * 1024, 1024, ItemLimitBytes - 1)
    val ddbConcurrency = r.intIn(KeyDynamoDbConcurrency, 4, 1, 32)
    val entityBound = r.intIn(KeyEntityLinkBound, 20, 1, 1000)
    val bundleBound = r.intIn(KeyEvidenceBundleBound, 100, 1, 1000)

    val vectorBucket = r.matching(KeyVectorBucket, BucketPattern, "a vector bucket name")
    val mode = r.choice(KeyIndexMode, IndexMode.Classic, IndexMode.values.toSeq, _.wire)
    val (fMax, tMax) = mode match {
      case Some(IndexMode.Enhanced) => (EnhancedFilterableBytes, EnhancedTotalBytes)
      case _ => (ClassicFilterableBytes, ClassicTotalBytes)
    }
    val filterable = r.intIn(KeyFilterableBudget, ClassicFilterableBytes, 1, fMax)
    val total = r.intIn(KeyTotalBudget, ClassicTotalBytes, 1, tMax)
    for (f <- filterable; t <- total)
      if (f > t) r.fail(KeyFilterableBudget, s"filterable budget $f exceeds total budget $t")
    val batch = r.intIn(KeyVectorBatchSize, 100, 1, 500)
    val maxKey = r.intIn(KeyMaxVectorKeyLength, 1024, 1, 1024)

    val endpoint = r.matching(KeyNeptuneEndpoint, HostPattern, "a lower-case DNS host name")
    val port = r.intIn(KeyNeptunePort, 8182, 1, 65535)
    val roleArn =
      if (runtime) optional(KeyLoaderRoleArn, RoleArnPattern, "an IAM role ARN")
      else r.matching(KeyLoaderRoleArn, RoleArnPattern, "an IAM role ARN")
    val queueUrl = optional(KeyQueueEmbeddingUrl, QueueUrlPattern, "an SQS queue URL")
    val dlqUrl = optional(KeyQueueEmbeddingDlqUrl, QueueUrlPattern, "an SQS queue URL")
    for (q <- queueUrl; d <- dlqUrl) {
      if (q.isEmpty != d.isEmpty)
        r.fail(
          if (q.isEmpty) KeyQueueEmbeddingUrl else KeyQueueEmbeddingDlqUrl,
          s"$KeyQueueEmbeddingUrl and $KeyQueueEmbeddingDlqUrl are set together or not at all"
        )
      if (q.nonEmpty && q == d)
        r.fail(KeyQueueEmbeddingDlqUrl, "the dead-letter queue must differ from the queue")
      for (rg <- region; u <- Vector(KeyQueueEmbeddingUrl -> q, KeyQueueEmbeddingDlqUrl -> d))
        u._2 match {
          case QueueUrlPattern(qr, _, _) if qr != rg =>
            r.fail(u._1, s"queue Region $qr differs from Region $rg")
          case _ => ()
        }
    }
    val parallelism =
      r.choice(KeyLoaderParallelism, LoaderParallelism.Low, LoaderParallelism.values.toSeq, _.wire)
    val inFlight = r.intIn(KeyLoaderInFlight, 8, 1, 32)
    val listLimit = r.intIn(KeyListLoaderJobsLimit, 50, 1, 1024)
    val pollTimeout = r.intIn(KeyLoadPollTimeout, 30, 1, 240)
    val errorPages = r.intIn(KeyLoaderErrorPages, 5, 1, 20)
    val queryTimeout = r.intIn(KeyQueryTimeout, 10, 1, 60)

    def policy(keys: Vector[String], d: RetryPolicy): Option[RetryPolicy] = {
      val attempts = r.intIn(keys(0), d.maxAttempts, 1, 20)
      val base = r.longIn(keys(1), d.baseDelayMillis, 10L, 5000L)
      val max = r.longIn(keys(2), d.maxDelayMillis, 1000L, 60000L)
      val total = r.longIn(keys(3), d.totalBoundMillis, 1000L, 600000L)
      for (b <- base; m <- max) if (m < b) r.fail(keys(2), s"$m is below base delay $b")
      for (a <- attempts; b <- base; m <- max; t <- total) yield RetryPolicy(a, b, m, t)
    }
    val retry = policy(RetryKeys, RetryPolicy.Default)
    val ddbRetry = policy(DynamoDbRetryKeys, RetryPolicy.DynamoDbDefault)

    val result = for {
      v <- version
      sr <- storeRoot
      gr <- graphRoot
      rg <- region
      br <- bucketRegion
      pf <- profile
      tp <- tablePrefix
      vb <- vectorBucket
      md <- mode
      fb <- filterable
      tb <- total
      bs <- batch
      mk <- maxKey
      ep <- endpoint
      pt <- port
      ra <- roleArn
      pl <- parallelism
      inf <- inFlight
      ll <- listLimit
      po <- pollTimeout
      erp <- errorPages
      qt <- queryTimeout
      it <- itemThreshold
      dc <- ddbConcurrency
      eb <- entityBound
      bb <- bundleBound
      rp <- retry
      dp <- ddbRetry
      cm <- credentials
      qu <- queueUrl
      du <- dlqUrl
    } yield StorageSettings(
      v,
      sr,
      gr,
      rg,
      br,
      pf,
      tp,
      vb,
      md,
      fb,
      tb,
      bs,
      mk,
      ep,
      pt,
      ra,
      pl,
      inf,
      ll,
      po,
      erp,
      qt,
      it,
      dc,
      eb,
      bb,
      rp,
      dp,
      cm,
      Option(qu).filter(_.nonEmpty),
      Option(du).filter(_.nonEmpty)
    )
    if (r.errors.nonEmpty) Left(r.errors)
    else result.toRight(Vector(ConfigError("(config)", "-", "configuration incomplete")))
  }
}
