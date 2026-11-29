package scholarchain.storage.aws

import java.nio.file.Path
import java.time.Duration

import scala.util.control.NonFatal

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import scholarchain.core.model.{LoadFile, LoadTarget}
import scholarchain.storage.config.StorageSettings
import scholarchain.storage.load.LoadError
import scholarchain.storage.parquet.ParquetGraphTables
import scholarchain.storage.ports.*
import scholarchain.storage.repo.{ArtifactRegistry, KeyValueOps, StoreInstance}
import scholarchain.storage.retry.Retrier
import scholarchain.storage.runtime.{GraphTableSources, LiveGraphRun, LiveGraphRunStores}

/**
 * Builds the four SDK clients of the runtime. Each method is called at most once, on first use of
 * the matching store ([[AwsRuntimeStores]]); tests pass stubs of the client interfaces.
 */
trait RuntimeClientFactory {
  def s3(): S3Client
  def dynamoDb(): DynamoDbClient
  def s3Vectors(): S3VectorsClient
  def neptune(): NeptunedataClient
}

object RuntimeClientFactory {

  /**
   * The SDK clients with one shared credentials provider (the configured mode, `AwsClients`), the
   * API call bound `apiCallTimeout` (Neptune: `neptune.query-timeout-seconds`, as the loader CLI).
   */
  def aws(
      s: StorageSettings,
      credentials: AwsCredentialsProvider,
      apiCallTimeout: Duration = AwsClients.DefaultApiCallTimeout
  ): RuntimeClientFactory =
    new RuntimeClientFactory {
      def s3(): S3Client = AwsClients.s3(s, credentials, apiCallTimeout)
      def dynamoDb(): DynamoDbClient = AwsClients.dynamoDb(s, credentials, apiCallTimeout)
      def s3Vectors(): S3VectorsClient = AwsClients.s3Vectors(s, credentials, apiCallTimeout)
      def neptune(): NeptunedataClient =
        NeptuneData.client(s, credentials, Duration.ofSeconds(s.queryTimeoutSeconds.toLong))
    }
}

/**
 * The live runtime stores (STORAGE.md section 1.1, work order St13-1 item 4): the store ports over
 * the real SDK adapters for one validated [[StorageSettings]] (normally from
 * `StorageSettingsLoader.loadRuntime`, `credentials = container` in ECS).
 *
 *   - `table(suffix)`: `DynamoDbTable` on `<prefix>-<suffix>` (for example `artifact-registry`,
 *     `run-ledger`, `researcher-metric-cache`, `entity-link-cache`, `query-session`,
 *     `evidence-bundle`, section 4);
 *   - `objects`: `S3ObjectStore`; `vectors`: `S3VectorsStore` on `vectors.bucket`; `graph`:
 *     `NeptuneDataQuery` on `neptune.endpoint:port` (read-only openCypher; no bulk loader is
 *     exposed);
 *   - `retrier` and `dynamoDbRetrier`: `Retrier.production` of the configured policies;
 *   - `registry(now)`, `graphRunStores`, `openGraphRun(...)`: `LiveGraphRun.open` over these
 *     stores.
 *
 * Constructing it sends no request and builds no client: each client is built on first use of its
 * store (so a role that never touches Neptune never builds a Neptune client), and building a client
 * sends no request either. `close()` closes the clients built so far.
 */
final class AwsRuntimeStores(val settings: StorageSettings, clients: RuntimeClientFactory)
    extends AutoCloseable {

  private lazy val s3Client = clients.s3()
  private lazy val ddbClient = clients.dynamoDb()
  private lazy val s3vClient = clients.s3Vectors()
  private lazy val neptuneClient = clients.neptune()
  @volatile private var built = Vector.empty[AutoCloseable]
  private def track[A <: AutoCloseable](a: A): A = synchronized { built :+= a; a }

  lazy val objects: ObjectStore = new S3ObjectStore(track(s3Client))
  lazy val vectors: VectorStore = new S3VectorsStore(track(s3vClient), settings.vectorBucket)
  lazy val graph: GraphQuery = new NeptuneDataQuery(track(neptuneClient))
  private lazy val ddb = track(ddbClient)

  /** The DynamoDB table `<prefix>-<suffix>`. */
  def table(suffix: String): KeyValueTable = new DynamoDbTable(ddb, settings.tableName(suffix))

  val retrier: Retrier = Retrier.production(settings.retry)
  val dynamoDbRetrier: Retrier = Retrier.production(settings.dynamoDbRetry)

  def registry(now: () => String): ArtifactRegistry =
    new ArtifactRegistry(KeyValueOps(table("artifact-registry"), dynamoDbRetrier), now)

  def graphRunStores: LiveGraphRunStores = LiveGraphRunStores.of(settings)

  /** `S3_VECTORS#<vector bucket>` (section 4.5). */
  def vectorStore: StoreInstance = StoreInstance(LoadTarget.S3Vectors, settings.vectorBucket)

  /** [[LiveGraphRun.open]] with these stores, the configured graph root and the table prefix. */
  def openGraphRun(
      checkRunId: String,
      now: () => String,
      downloadParent: Path = LiveGraphRun.DefaultDownloadParent,
      maxRows: Long = 50000L,
      consistentWith: Vector[StoreInstance] = Vector.empty,
      sources: (LoadFile => Either[LoadError, Path]) => GraphTableSources =
        ParquetGraphTables.sources
  ): Either[StoreError, LiveGraphRun] =
    LiveGraphRun.open(
      registry(now),
      objects,
      retrier,
      settings.graphRoot,
      graphRunStores,
      checkRunId,
      downloadParent,
      maxRows,
      sources,
      consistentWith
    )

  override def close(): Unit = {
    val cs = synchronized { val c = built; built = Vector.empty; c }
    cs.foreach(c =>
      try c.close()
      catch { case NonFatal(_) => () }
    )
  }
}

object AwsRuntimeStores {

  /**
   * The production stores: one credentials provider of the settings' mode (`AwsClients`), the SDK
   * client builders of [[RuntimeClientFactory.aws]]. Sends no request.
   */
  def apply(
      settings: StorageSettings,
      apiCallTimeout: Duration = AwsClients.DefaultApiCallTimeout
  ): AwsRuntimeStores =
    new AwsRuntimeStores(
      settings,
      RuntimeClientFactory.aws(settings, AwsClients.credentialsProvider(settings), apiCallTimeout)
    )
}
