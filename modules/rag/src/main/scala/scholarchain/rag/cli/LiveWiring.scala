package scholarchain.rag.cli

import java.nio.file.{Files, Path}
import java.time.Duration

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import com.typesafe.config.{Config, ConfigFactory, ConfigParseOptions, ConfigResolveOptions}
import scholarchain.core.model.LoadTarget
import scholarchain.rag.embed.{
  BedrockTitanEmbedder,
  Descriptors,
  HttpReply,
  ProviderError,
  VoyageEmbedder
}
import scholarchain.storage.aws.{
  AwsClients,
  DynamoDbTable,
  S3ObjectStore,
  S3VectorsStore,
  SqsQueueSettings
}
import scholarchain.storage.cli.EmbeddingStores
import scholarchain.storage.embedding.*
import scholarchain.storage.ports.{KeyValueTable, ObjectStore, VectorStore}
import scholarchain.storage.repo.StoreInstance
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.vectors.IndexSchemas
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider
import software.amazon.awssdk.http.apache.ApacheHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.sqs.SqsClient

/**
 * The configuration of the live `build-corpus` and `ingest` commands (RAG.md section 12, work order
 * repair-02 item 8), read from `--config <file>` under `scholarchain.rag.ingest`. Placeholders only
 * in `rag-ingest.example.conf`; no secret values: the Voyage key is referenced by the **name** of
 * an environment variable (`voyage.api-key-env`), and secret-like keys are refused. Every unit
 * price carries `ASSUMPTION` or `VERIFIED` and a source.
 */
final case class RagIngestConfig(
    region: String,
    storeRoot: String,
    vectorBucket: String,
    registryTable: String,
    ledgerTable: String,
    indexes: Vector[String],
    provider: EmbeddingProvider,
    descriptorVersion: String,
    voyageApiKeyEnv: Option[String],
    voyageBatchSize: Int,
    maxUnitsPerRun: Int,
    embedBatchSize: Int,
    itemInlineThresholdBytes: Long,
    apiCallTimeoutSeconds: Int,
    codeVersion: String,
    prices: Map[String, UnitPrice],
    unitsPerPart: Int = PlanBounds().unitsPerPart,
    embeddingQueue: Option[SqsQueueSettings] = None
) {

  /** The descriptor of the configured provider (Titan V2 or Voyage `voyage-4-lite`). */
  def descriptor: EmbeddingModelDescriptor =
    if (provider == EmbeddingProvider.Voyage) Descriptors.voyageLite(voyageBatchSize)
    else Descriptors.TitanV2

  def vectorStore: StoreInstance = StoreInstance(LoadTarget.S3Vectors, vectorBucket)

  /** Storage's plan bounds; `unitsPerPart` configurable (review R-P8-2 N-MINOR-2). */
  def bounds: PlanBounds =
    PlanBounds(
      maxUnitsPerRun = maxUnitsPerRun,
      unitsPerPart = unitsPerPart,
      embedBatchSize = embedBatchSize
    )
}

object RagIngestConfig {

  val Prefix: String = "scholarchain.rag.ingest"
  val PriceStatuses: Set[String] = Set(UnitPrice.Verified, UnitPrice.Assumption)

  private val RegionPattern = "^[a-z]{2}(-[a-z]+)+-[0-9]$".r
  private val BucketPattern = "^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$".r
  private val TablePattern = "^[A-Za-z0-9_.-]{3,255}$".r
  private val EnvNamePattern = "^[A-Z_][A-Z0-9_]{0,127}$".r
  private val SecretLike = "(?i).*(password|secret|token|access-key|private-key|api-key)$".r
  private val QueueUrlPattern =
    "^https://sqs\\.([a-z]{2}(?:-[a-z]+)+-[0-9])\\.amazonaws\\.com/[0-9]{12}/[A-Za-z0-9_-]{1,80}$".r

  /** Reads the file (strict, no system properties or environment substitution). */
  def load(path: Path): Either[Vector[String], RagIngestConfig] =
    if (!Files.isRegularFile(path))
      Left(Vector("CONFIG_NOT_FOUND: --config is not a readable file"))
    else
      try
        fromConfig(
          ConfigFactory
            .parseFile(path.toFile, ConfigParseOptions.defaults().setAllowMissing(false))
            .resolve(ConfigResolveOptions.noSystem())
        )
      catch { case NonFatal(e) => Left(Vector(s"CONFIG_UNREADABLE: ${e.getClass.getSimpleName}")) }

  /** Parses HOCON text (tests and the example file). */
  def parse(text: String): Either[Vector[String], RagIngestConfig] =
    try fromConfig(ConfigFactory.parseString(text).resolve(ConfigResolveOptions.noSystem()))
    catch { case NonFatal(e) => Left(Vector(s"CONFIG_UNREADABLE: ${e.getClass.getSimpleName}")) }

  def fromConfig(root: Config): Either[Vector[String], RagIngestConfig] = {
    val errs = Vector.newBuilder[String]
    if (!root.hasPath(Prefix)) Left(Vector(s"CONFIG_INVALID: no $Prefix section"))
    else {
      val c = root.getConfig(Prefix)
      c.entrySet()
        .asScala
        .map(_.getKey)
        .toVector
        .sorted
        .foreach { k =>
          if (SecretLike.matches(k.split('.').last))
            errs += s"CONFIG_INVALID: $k: secret-like keys are not allowed (use *-env or *-arn)"
        }
      def str(k: String): Option[String] =
        if (!c.hasPath(k)) { errs += s"CONFIG_INVALID: $k is required"; None }
        else
          try
            Some(c.getString(k)).filter(_.trim.nonEmpty).orElse {
              errs += s"CONFIG_INVALID: $k is blank"; None
            }
          catch { case NonFatal(_) => errs += s"CONFIG_INVALID: $k is not a string"; None }
      def matching(k: String, rx: scala.util.matching.Regex): Option[String] =
        str(k).flatMap(v =>
          if (rx.matches(v)) Some(v) else { errs += s"CONFIG_INVALID: $k is malformed"; None }
        )
      def int(k: String, default: Int, min: Int, max: Int): Int =
        if (!c.hasPath(k)) default
        else
          try {
            val n = c.getInt(k)
            if (n < min || n > max) {
              errs += s"CONFIG_INVALID: $k $n is outside $min..$max"; default
            } else n
          } catch { case NonFatal(_) => errs += s"CONFIG_INVALID: $k is not an integer"; default }

      val region = matching("region", RegionPattern)
      val storeRoot = str("store-root").flatMap(v =>
        if (v.startsWith("s3://")) Some(v.stripSuffix("/"))
        else { errs += "CONFIG_INVALID: store-root must be an s3:// URI"; None }
      )
      val bucket = matching("vectors.bucket", BucketPattern)
      val registry = matching("dynamodb.registry-table", TablePattern)
      val ledger = matching("dynamodb.ledger-table", TablePattern)
      val provider = str("provider").flatMap {
        case "bedrock" => Some(EmbeddingProvider.Bedrock)
        case "voyage" => Some(EmbeddingProvider.Voyage)
        case "offline-test" =>
          errs += "OFFLINE_EMBEDDER_REFUSED: the offline-test embedder is for tests only, never live"
          None
        case _ => errs += "CONFIG_INVALID: provider must be bedrock or voyage"; None
      }
      val keyEnv =
        if (!c.hasPath("voyage.api-key-env")) None
        else matching("voyage.api-key-env", EnvNamePattern)
      if (provider.contains(EmbeddingProvider.Voyage) && keyEnv.isEmpty)
        errs += "CONFIG_INVALID: provider voyage needs voyage.api-key-env (a variable name)"
      val voyageBatch = int("voyage.batch-size", 64, 1, 1000)
      val indexes =
        try c.getStringList("indexes").asScala.toVector
        catch { case NonFatal(_) => errs += "CONFIG_INVALID: indexes is required"; Vector() }
      val expected = IndexSchemas.all(Descriptors.Dimension).toOption.toVector.flatten.map(_.name)
      if (indexes.nonEmpty && indexes.sorted != expected.sorted)
        errs += s"INDEX_NAMES_MISMATCH: indexes must be exactly ${expected.sorted.mkString(", ")}"
      val version = str("descriptor-version")
      val maxUnits = int("bounds.max-units-per-run", 10000, 1, 100000)
      val embedBatch = int("bounds.embed-batch-size", 16, 1, 1000)
      // Storage's bound is unitsPerPart >= 1; a part larger than the run bound is never filled, so
      // an explicit value above max-units-per-run is refused and the default is capped by it.
      val perPart = int(
        "bounds.units-per-part",
        math.min(PlanBounds().unitsPerPart, maxUnits),
        1,
        100000
      )
      if (c.hasPath("bounds.units-per-part") && perPart > maxUnits)
        errs += s"CONFIG_INVALID: bounds.units-per-part $perPart exceeds bounds.max-units-per-run"
      val threshold = int("dynamodb.item-inline-threshold-bytes", 300 * 1024, 1024, 400 * 1024 - 1)
      val timeout = int("api-call-timeout-seconds", 60, 1, 600)
      val codeVersion =
        if (c.hasPath("code-version")) str("code-version") else Some(LocalPipeline.CodeVersion)
      val prices: Map[String, UnitPrice] =
        if (!c.hasPath("prices")) Map()
        else
          try
            c.getConfigList("prices")
              .asScala
              .toVector
              .flatMap { p =>
                val key = p.getString("key")
                val status = p.getString("status")
                val value = BigDecimal(p.getString("value"))
                val source = p.getString("source")
                if (!PriceStatuses(status)) {
                  errs += s"CONFIG_INVALID: price $key status must be VERIFIED or ASSUMPTION"; None
                } else if (value < 0) { errs += s"CONFIG_INVALID: price $key is negative"; None }
                else Some(key -> UnitPrice(value, status, source))
              }
              .toMap
          catch {
            case NonFatal(_) =>
              errs += "CONFIG_INVALID: prices must be a list of {key, value, status, source}"; Map()
          }
      // `ingest --queue sqs` (H13-15): both URLs or neither; each an SQS queue URL in `region`.
      def queueUrl(k: String): Option[String] =
        if (!c.hasPath(k)) None
        else
          str(k).flatMap {
            case u @ QueueUrlPattern(qr) =>
              if (region.forall(_ == qr)) Some(u)
              else { errs += s"CONFIG_INVALID: $k is not in the configured region"; None }
            case _ => errs += s"CONFIG_INVALID: $k is not an SQS queue URL"; None
          }
      val qUrl = queueUrl("queue.embedding-url")
      val dlqUrl = queueUrl("queue.embedding-dlq-url")
      if (c.hasPath("queue.embedding-url") != c.hasPath("queue.embedding-dlq-url"))
        errs += "CONFIG_INVALID: queue.embedding-url and queue.embedding-dlq-url go together"
      val visibility = int("queue.visibility-timeout-seconds", 900, 1, 43200)
      val heartbeat = int("queue.heartbeat-seconds", 300, 1, 43199)
      val queue =
        for { q <- qUrl; d <- dlqUrl } yield SqsQueueSettings(
          q,
          d,
          visibilityTimeoutSeconds = visibility,
          heartbeatSeconds = heartbeat
        )
      queue.foreach(_.errors.foreach(e => errs += s"CONFIG_INVALID: queue: $e"))
      // R-P13 m2: the API call timeout also bounds the SQS client, so it must exceed the
      // long-poll wait of `ReceiveMessage` (storage's `SqsQueueSettings.waitTimeSeconds`, 20 s by
      // default; `AwsClients.sqs`). Only with a queue configured; the manifest path is unchanged.
      queue.foreach { q =>
        if (timeout <= q.waitTimeSeconds)
          errs += s"CONFIG_INVALID: api-call-timeout-seconds $timeout must be greater than the " +
            s"SQS long-poll wait (${q.waitTimeSeconds} s) when queue.embedding-url is set"
      }
      val built = for {
        rg <- region; sr <- storeRoot; vb <- bucket; rt <- registry; lt <- ledger; pv <- provider
        dv <- version; cv <- codeVersion
      } yield RagIngestConfig(
        rg,
        sr,
        vb,
        rt,
        lt,
        indexes,
        pv,
        dv,
        keyEnv,
        voyageBatch,
        maxUnits,
        embedBatch,
        threshold.toLong,
        timeout,
        cv,
        prices,
        perPart,
        queue
      )
      built.foreach { b =>
        if (b.descriptor.version != b.descriptorVersion)
          errs += s"DESCRIPTOR_MISMATCH: descriptor-version is not ${b.descriptor.version}"
        b.bounds.errors.foreach(e => errs += s"CONFIG_INVALID: bounds: $e")
      }
      val es = errs.result()
      if (es.nonEmpty) Left(es)
      else built.toRight(Vector("CONFIG_INVALID: incomplete configuration"))
    }
  }
}

/**
 * The seam that builds live adapters (repair-02 item 8). [[AwsLiveFactory]] builds the SDK clients
 * (S3, DynamoDB, S3 Vectors, Bedrock runtime) with the named profile and Region, SDK retries off;
 * tests pass a factory of storage's in-memory fakes, so no test builds a client or contacts AWS.
 */
trait LiveFactory {
  def objectStore: ObjectStore
  def vectorStore(bucket: String): VectorStore
  def table(name: String): KeyValueTable
  def titan: Embedder
  def voyage(apiKeyEnv: String, batchSize: Int): Embedder

  /** The SQS client of `ingest --queue sqs` (H13-15); asked for only with that option. */
  def sqs: SqsClient
}

/** Makes a factory for (Region, profile, API call timeout). */
type LiveFactoryMaker = (String, String, Duration) => LiveFactory

/**
 * The AWS factory. Clients are built lazily on first use (building sends no request), each with an
 * explicit Region and named profile (never the default chain) and storage's override configuration
 * (`AwsClients.overrideConfiguration`: SDK retries off, bounded call time). Never used by tests.
 */
final class AwsLiveFactory(
    region: String,
    profile: String,
    timeout: Duration,
    titanSeam: (String, String, Duration) => Array[Byte] => Either[ProviderError, Array[Byte]] =
      (p, r, t) => BedrockTitanEmbedder.live(p, r, t),
    voyageSeam: Int => (Array[Byte], String) => Either[ProviderError, HttpReply] =
      VoyageEmbedder.live
) extends LiveFactory {

  private def creds = ProfileCredentialsProvider.builder().profileName(profile).build()
  private lazy val s3 = S3Client
    .builder()
    .region(Region.of(region))
    .credentialsProvider(creds)
    .httpClientBuilder(ApacheHttpClient.builder())
    .overrideConfiguration(AwsClients.overrideConfiguration(timeout))
    .build()
  private lazy val ddb = DynamoDbClient
    .builder()
    .region(Region.of(region))
    .credentialsProvider(creds)
    .httpClientBuilder(ApacheHttpClient.builder())
    .overrideConfiguration(AwsClients.overrideConfiguration(timeout))
    .build()
  private lazy val s3v = S3VectorsClient
    .builder()
    .region(Region.of(region))
    .credentialsProvider(creds)
    .httpClientBuilder(ApacheHttpClient.builder())
    .overrideConfiguration(AwsClients.overrideConfiguration(timeout))
    .build()

  private lazy val sqsClient = SqsClient
    .builder()
    .region(Region.of(region))
    .credentialsProvider(creds)
    .httpClientBuilder(ApacheHttpClient.builder())
    .overrideConfiguration(AwsClients.overrideConfiguration(timeout))
    .build()

  def objectStore: ObjectStore = new S3ObjectStore(s3)
  def sqs: SqsClient = sqsClient
  def vectorStore(bucket: String): VectorStore = new S3VectorsStore(s3v, bucket)
  def table(name: String): KeyValueTable = new DynamoDbTable(ddb, name)
  // Review R-P8-2 N-NIT-2: both embedders use the configured API call timeout.
  def titan: Embedder = new BedrockTitanEmbedder(titanSeam(profile, region, timeout))
  def voyage(apiKeyEnv: String, batchSize: Int): Embedder =
    new VoyageEmbedder(
      voyageSeam(AwsLiveFactory.timeoutSeconds(timeout)),
      apiKeyEnv,
      k => sys.env.get(k),
      batchSize
    )
}

object AwsLiveFactory {
  val maker: LiveFactoryMaker = (r, p, t) => new AwsLiveFactory(r, p, t)

  /** Whole seconds of the configured timeout for the Voyage HTTP seam, at least 1. */
  def timeoutSeconds(t: Duration): Int =
    math.max(1L, math.min(t.toSeconds, Int.MaxValue.toLong)).toInt
}

/** Builds the live stores and the embedder from a configuration and a factory. */
object LiveWiring {

  def stores(cfg: RagIngestConfig, f: LiveFactory, now: () => String): EmbeddingStores =
    EmbeddingStores(
      f.objectStore,
      f.vectorStore(cfg.vectorBucket),
      f.table(cfg.registryTable),
      f.table(cfg.ledgerTable),
      Retrier.production(RetryPolicy.Default),
      Retrier.production(RetryPolicy.DynamoDbDefault),
      Retrier.production(RetryPolicy(5, 200L, 20000L, 120000L)),
      cfg.storeRoot,
      cfg.vectorStore,
      cfg.itemInlineThresholdBytes,
      cfg.codeVersion,
      now,
      live = true
    )

  def embedder(cfg: RagIngestConfig, f: LiveFactory): Embedder = cfg.provider match {
    case EmbeddingProvider.Voyage =>
      f.voyage(cfg.voyageApiKeyEnv.getOrElse(""), cfg.voyageBatchSize)
    case _ => f.titan
  }
}
