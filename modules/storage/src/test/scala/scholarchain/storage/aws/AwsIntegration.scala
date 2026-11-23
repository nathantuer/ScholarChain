package scholarchain.storage.aws

import java.nio.file.Paths

import munit.Tag
import scholarchain.core.config.ConfigSource
import scholarchain.core.ids.RunIds
import scholarchain.storage.config.{StorageSettings, StorageSettingsLoader}
import scholarchain.storage.contract.{
  KeyValueTableContractSuite,
  ObjectStoreContractSuite,
  PortContractSuite
}
import scholarchain.storage.ports.{KeyValueTable, ObjectStore}
import scholarchain.storage.uri.S3Uri

/**
 * Settings of the `RequiresAws` suites (STORAGE.md section 9). Read only inside a test body, never
 * when the suite is constructed, so `sbt check` (which excludes the tag) never reads the
 * environment or builds a client. A run needs a separate human approval (B-25) and all of
 * `SCHOLARCHAIN_STORAGE_IT_PROFILE` (the approved profile), `SCHOLARCHAIN_STORAGE_IT_CONFIRM` (the
 * test run ID, used in every key) and `SCHOLARCHAIN_STORAGE_IT_CONFIG` (a storage configuration
 * file of the integration stack).
 */
object AwsIntegration {

  final case class It(settings: StorageSettings, testRunId: String)

  def load(): It = {
    def env(k: String) =
      sys.env.get(k).filter(_.nonEmpty).getOrElse(throw new IllegalStateException(s"$k is not set"))
    val profile = env("SCHOLARCHAIN_STORAGE_IT_PROFILE")
    val confirm = env("SCHOLARCHAIN_STORAGE_IT_CONFIRM")
    require(RunIds.isValid(confirm), "SCHOLARCHAIN_STORAGE_IT_CONFIRM must be a run1: test run ID")
    val s = StorageSettingsLoader
      .load(Map.empty, ConfigSource.File(Paths.get(env("SCHOLARCHAIN_STORAGE_IT_CONFIG"))))
      .fold(es => throw new IllegalStateException(es.mkString("; ")), identity)
    It(s.copy(profile = profile), confirm)
  }

  lazy val it: It = load()

  def prefix: String =
    RunIds.snapshotLabel(it.testRunId).fold(m => throw new IllegalStateException(m), identity)
}

/** `S3ObjectStoreIT`: the object-store contract on the real adapter (never run in Phase 7). */
class S3ObjectStoreIT extends ObjectStoreContractSuite {
  override def contractTags: Set[Tag] = Set(PortContractSuite.RequiresAws)
  override def uniquePrefix: String = s"it/${AwsIntegration.prefix}"
  def newStore(): ObjectStore = new S3ObjectStore(AwsClients.s3(AwsIntegration.it.settings))
  def bucket: String =
    S3Uri
      .parse(AwsIntegration.it.settings.storeRoot + "/x")
      .fold(e => throw new IllegalStateException(e.message), _.bucket)
}

/**
 * `DynamoDbIT`: the key-value contract on the real adapter, run-ledger table (never run in Phase
 * 7).
 */
class DynamoDbTableIT extends KeyValueTableContractSuite {
  override def contractTags: Set[Tag] = Set(PortContractSuite.RequiresAws)
  override def uniquePrefix: String = s"it#${AwsIntegration.it.testRunId}"
  def newTable(): KeyValueTable =
    new DynamoDbTable(
      AwsClients.dynamoDb(AwsIntegration.it.settings),
      AwsIntegration.it.settings.tableName("run-ledger")
    )

  contract("two concurrent claims of one ArtifactRegistry occupant: exactly one wins (item 24)") {
    import java.util.concurrent.{Callable, Executors, TimeUnit}
    import scholarchain.core.model.LoadTarget
    import scholarchain.storage.repo.*
    import scholarchain.storage.retry.Retrier
    val s = AwsIntegration.it.settings
    val table = new DynamoDbTable(AwsClients.dynamoDb(s), s.tableName("artifact-registry"))
    val reg = new ArtifactRegistry(
      KeyValueOps(table, Retrier.production(s.dynamoDbRetry)),
      () => "2026-01-01T00:00:00Z"
    )
    val store = StoreInstance(LoadTarget.Neptune, s"it-${AwsIntegration.prefix}")
    val graph = AwsIntegration.it.testRunId
    val loads = Vector(
      "run1:00000000-0000-4000-8000-0000000000a1",
      "run1:00000000-0000-4000-8000-0000000000a2"
    )
    val pool = Executors.newFixedThreadPool(2)
    try {
      val fs = loads.map(l =>
        pool.submit(new Callable[Boolean] {
          def call(): Boolean = reg.claim(store, OccupantSlot.Graph, graph, l).isRight
        })
      )
      assertEquals(fs.map(_.get(60, TimeUnit.SECONDS)).count(identity), 1)
    } finally pool.shutdownNow()
  }
}
