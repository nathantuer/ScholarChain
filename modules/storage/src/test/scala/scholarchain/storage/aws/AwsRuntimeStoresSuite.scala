package scholarchain.storage.aws

import scala.collection.mutable

import munit.FunSuite
import software.amazon.awssdk.auth.credentials.ContainerCredentialsProvider
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{GetItemRequest, GetItemResponse}
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.{
  ExecuteOpenCypherQueryRequest,
  ExecuteOpenCypherQueryResponse
}
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import scholarchain.core.config.ConfigSource
import scholarchain.core.model.LoadTarget
import scholarchain.storage.config.{CredentialMode, StorageSettings, StorageSettingsLoader}
import scholarchain.storage.ports.ItemKey
import scholarchain.storage.repo.StoreInstance

/**
 * The credential mode (decision H13-13) and `AwsRuntimeStores` (work order St13-1 items 1, 4, 5) on
 * stubs of the SDK client interfaces: no client is built, no request leaves the JVM. The
 * `ContainerCredentialsProvider` is built (building it sends nothing; it would contact the ECS
 * container endpoint only when asked to resolve credentials, which no test does). No
 * `ProfileCredentialsProvider` is built here.
 */
class AwsRuntimeStoresSuite extends FunSuite {

  private val runtimeConf =
    """scholarchain.store {
      |  root = "s3://example-store-bucket/scholarchain"
      |  graph-root = "s3a://example-graph-bucket/output/graph"
      |  region = "us-east-2"
      |  bucket-region = "us-east-2"
      |  credentials = container
      |  dynamodb.table-prefix = "scholarchain-example"
      |  vectors.bucket = "example-vector-bucket"
      |  neptune.endpoint = "example.cluster-x.us-east-2.neptune.amazonaws.com"
      |}
      |""".stripMargin

  private val settings: StorageSettings =
    StorageSettingsLoader.loadRuntime(Map.empty, ConfigSource.Text(runtimeConf)).toOption.get

  private final class Stubs extends RuntimeClientFactory {
    val built = mutable.ArrayBuffer.empty[String]
    val closed = mutable.ArrayBuffer.empty[String]
    val getItems = mutable.ArrayBuffer.empty[GetItemRequest]
    val queries = mutable.ArrayBuffer.empty[ExecuteOpenCypherQueryRequest]
    def s3(): S3Client = {
      built += "s3"
      new S3Client {
        def serviceName(): String = "s3"
        def close(): Unit = closed += "s3"
      }
    }
    def dynamoDb(): DynamoDbClient = {
      built += "dynamodb"
      new DynamoDbClient {
        def serviceName(): String = "dynamodb"
        def close(): Unit = closed += "dynamodb"
        override def getItem(r: GetItemRequest): GetItemResponse = {
          getItems += r; GetItemResponse.builder().build()
        }
      }
    }
    def s3Vectors(): S3VectorsClient = {
      built += "s3vectors"
      new S3VectorsClient {
        def serviceName(): String = "s3vectors"
        def close(): Unit = closed += "s3vectors"
      }
    }
    def neptune(): NeptunedataClient = {
      built += "neptune"
      new NeptunedataClient {
        def serviceName(): String = "neptune-db"
        def close(): Unit = closed += "neptune"
        override def executeOpenCypherQuery(
            r: ExecuteOpenCypherQueryRequest
        ): ExecuteOpenCypherQueryResponse = {
          queries += r
          ExecuteOpenCypherQueryResponse
            .builder()
            .results(
              Document
                .listBuilder()
                .addDocument(Document.mapBuilder().putNumber("n", 1).build())
                .build()
            )
            .build()
        }
      }
    }
  }

  test("container mode builds ContainerCredentialsProvider; profile mode refuses a blank profile") {
    val p = AwsClients.credentialsProvider(CredentialMode.Container, "")
    assert(p.isInstanceOf[ContainerCredentialsProvider], p.getClass.getName)
    p.asInstanceOf[ContainerCredentialsProvider].close()
    assert(AwsClients.credentialsProvider(settings).isInstanceOf[ContainerCredentialsProvider])
    intercept[IllegalArgumentException](AwsClients.credentialsProvider(CredentialMode.Profile, " "))
    intercept[IllegalArgumentException](
      AwsClients.credentialsProvider(settings.copy(credentials = CredentialMode.Profile))
    )
  }

  test("constructing the stores builds no client and sends no request") {
    val st = new Stubs
    val stores = new AwsRuntimeStores(settings, st)
    assertEquals(
      stores.graphRunStores.activeStore,
      StoreInstance(LoadTarget.DynamoDb, "scholarchain-example")
    )
    assertEquals(
      stores.graphRunStores.tablesStore,
      StoreInstance(LoadTarget.DynamoDb, "scholarchain-example-entity-link-cache")
    )
    assertEquals(stores.vectorStore, StoreInstance(LoadTarget.S3Vectors, "example-vector-bucket"))
    assertEquals(st.built.toVector, Vector())
    stores.close()
    assertEquals(st.closed.toVector, Vector())
  }

  test("tables by suffix with the configured prefix; each client built once, on first use") {
    val st = new Stubs
    val stores = new AwsRuntimeStores(settings, st)
    val t = stores.table("query-session")
    assertEquals(t.tableName, "scholarchain-example-query-session")
    assertEquals(stores.table("run-ledger").tableName, "scholarchain-example-run-ledger")
    assertEquals(t.get(ItemKey("p", "s"), consistent = true), Right(None))
    assertEquals(
      st.getItems.map(_.tableName).toVector,
      Vector("scholarchain-example-query-session")
    )
    assertEquals(st.built.toVector, Vector("dynamodb"))
    stores.objects
    stores.vectors
    stores.objects
    assertEquals(st.built.toVector, Vector("dynamodb", "s3", "s3vectors"))
    stores.close()
    assertEquals(st.closed.toVector.sorted, Vector("dynamodb", "s3", "s3vectors"))
  }

  test("graph is NeptuneDataQuery: openCypher text and canonical parameters reach the client") {
    val st = new Stubs
    val stores = new AwsRuntimeStores(settings, st)
    val rows = stores.graph.query("MATCH (n) RETURN 1 AS n LIMIT $k", ujson.Obj("k" -> 1))
    assertEquals(rows.map(_.map(_.view.mapValues(_.num).toMap)), Right(Vector(Map("n" -> 1.0))))
    assertEquals(
      st.queries.map(_.openCypherQuery).toVector,
      Vector("MATCH (n) RETURN 1 AS n LIMIT $k")
    )
    assertEquals(st.queries.head.parameters, """{"k":1}""")
    assertEquals(st.built.toVector, Vector("neptune"))
  }

  test("openGraphRun with no ACTIVE run fails closed (NO_ACTIVE_RUN) after one GetItem") {
    val st = new Stubs
    val stores = new AwsRuntimeStores(settings, st)
    val r = stores.openGraphRun("run1:7a0d5e62-1c3b-4f8e-a4d9-2b6c8e1f0a35", () => "now")
    assertEquals(r.left.map(_.code), Left("NO_ACTIVE_RUN"))
    assertEquals(
      st.getItems.map(_.tableName).toVector,
      Vector("scholarchain-example-artifact-registry")
    )
    // The object store is passed to LiveGraphRun.open, so its client is built (no S3 request:
    // the stub implements no S3 operation, and any call would throw).
    assertEquals(st.built.toVector, Vector("dynamodb", "s3"))
  }

  test("AwsRuntimeStores.apply builds no client (lazy) and uses the settings' mode") {
    val stores = AwsRuntimeStores(settings)
    assertEquals(stores.settings.credentials, CredentialMode.Container)
    stores.close()
  }
}
