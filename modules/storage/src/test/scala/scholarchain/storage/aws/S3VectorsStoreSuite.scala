package scholarchain.storage.aws

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import munit.FunSuite
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.*
import scholarchain.storage.ports.StoreError
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.vectors.{
  DistanceMetric => Metric,
  Filter,
  IndexSpec,
  MetadataValue,
  VectorRecord
}

/**
 * The S3 Vectors adapter's request construction and response mapping on a stub of the
 * `S3VectorsClient` interface (no network, no credentials; section 9).
 */
class S3VectorsStoreSuite extends FunSuite {

  private val Bucket = "example-vector-bucket"
  private val key = "ss1:" + "a" * 64
  private val md = Map(
    "windowLabel" -> MetadataValue.Str("w1985-2026"),
    "windowStartYear" -> MetadataValue.Num(1985),
    "topicIds" -> MetadataValue.StrList(Vector("tp1:openalex:T1"))
  )
  private val rec = VectorRecord(key, Vector(1f, 0.5f), md)
  private val spec =
    IndexSpec("researcher-profile-v1", 2, Metric.Cosine, "float32", Vector("textS3Uri", "textHash"))

  private def err(status: Int, code: String): Throwable =
    S3VectorsException
      .builder()
      .statusCode(status)
      .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build())
      .build()

  private final class Stub extends S3VectorsClient {
    val puts = mutable.ArrayBuffer.empty[PutVectorsRequest]
    val queries = mutable.ArrayBuffer.empty[QueryVectorsRequest]
    val creates = mutable.ArrayBuffer.empty[CreateIndexRequest]
    var fail: Option[Throwable] = None
    var index: Index = Index.builder().build()
    var queryOut: Vector[QueryOutputVector] = Vector.empty
    var getOut: Vector[GetOutputVector] = Vector.empty
    def serviceName(): String = "s3vectors"
    def close(): Unit = ()
    private def maybeFail(): Unit = fail.foreach(t => throw t)
    override def createIndex(r: CreateIndexRequest): CreateIndexResponse = {
      creates += r; maybeFail(); CreateIndexResponse.builder().build()
    }
    override def getIndex(r: GetIndexRequest): GetIndexResponse = {
      maybeFail(); GetIndexResponse.builder().index(index).build()
    }
    override def putVectors(r: PutVectorsRequest): PutVectorsResponse = {
      puts += r; maybeFail(); PutVectorsResponse.builder().build()
    }
    override def queryVectors(r: QueryVectorsRequest): QueryVectorsResponse = {
      queries += r; maybeFail(); QueryVectorsResponse.builder().vectors(queryOut.asJava).build()
    }
    val gets = mutable.ArrayBuffer.empty[GetVectorsRequest]
    override def getVectors(r: GetVectorsRequest): GetVectorsResponse = {
      gets += r; maybeFail(); GetVectorsResponse.builder().vectors(getOut.asJava).build()
    }
  }

  test("PutVectors request: bucket, index, key, float32 data and the metadata document") {
    val s = new Stub
    assertEquals(
      new S3VectorsStore(s, Bucket).putVectors("researcher-profile-v1", Vector(rec)),
      Right(())
    )
    val r = s.puts.head
    assertEquals((r.vectorBucketName, r.indexName), (Bucket, "researcher-profile-v1"))
    val v = r.vectors.asScala.head
    assertEquals(v.key, key)
    assertEquals(v.data.float32.asScala.toVector.map(_.floatValue), Vector(1f, 0.5f))
    val m = v.metadata.asMap.asScala
    assertEquals(m("windowLabel").asString, "w1985-2026")
    assertEquals(m("windowStartYear").asNumber.longValue, 1985L)
    assertEquals(m("topicIds").asList.asScala.map(_.asString).toVector, Vector("tp1:openalex:T1"))
  }

  test("local refusals send nothing: empty batch, 501 vectors, a key twice") {
    val s = new Stub
    val store = new S3VectorsStore(s, Bucket)
    assertEquals(store.putVectors("i", Vector()).left.map(_.code), Left("INVALID_BATCH_SIZE"))
    assertEquals(
      store.putVectors("i", Vector.fill(501)(rec)).left.map(_.code),
      Left("INVALID_BATCH_SIZE")
    )
    assertEquals(
      store.putVectors("i", Vector(rec, rec)).left.map(_.code),
      Left("DUPLICATE_KEYS_IN_REQUEST")
    )
    assertEquals(
      store.query("i", Vector(1f, 0f), 101, None, false).left.map(_.code),
      Left("INVALID_TOP_K")
    )
    assertEquals(s.puts.size + s.queries.size, 0)
  }

  test("QueryVectors request: topK, vector, filter document, returnMetadata, returnDistance") {
    val s = new Stub
    s.queryOut = Vector(
      QueryOutputVector.builder().key("ss1:" + "b" * 64).distance(0.5f).build(),
      QueryOutputVector
        .builder()
        .key(key)
        .distance(0.5f)
        .metadata(S3VectorsStore.metadataDocument(md))
        .build()
    )
    val f = Filter.and(
      Filter.eq("windowLabel", "w1985-2026"),
      Filter.range("windowStartYear", Some(1985), None)
    )
    val out = new S3VectorsStore(s, Bucket).query(
      "researcher-profile-v1",
      Vector(1f, 0f),
      5,
      Some(f),
      returnMetadata = false
    )
    val r = s.queries.head
    assertEquals(
      (r.topK.intValue, r.returnMetadata.booleanValue, r.returnDistance.booleanValue),
      (5, false, true)
    )
    assertEquals(r.queryVector.float32.asScala.toVector.map(_.floatValue), Vector(1f, 0f))
    assertEquals(
      r.filter,
      Document.fromMap(
        Map(
          "$and" -> Document.fromList(
            List(
              Document.fromMap(
                Map(
                  "windowLabel" -> Document.fromMap(
                    Map("$eq" -> Document.fromString("w1985-2026")).asJava
                  )
                ).asJava
              ),
              Document.fromMap(
                Map(
                  "windowStartYear" -> Document.fromMap(
                    Map("$gte" -> Document.fromNumber(1985L)).asJava
                  )
                ).asJava
              )
            ).asJava
          )
        ).asJava
      )
    )
    assertEquals(
      out.map(_.map(m => (m.key, m.distance, m.metadata))),
      Right(Vector((key, 0.5, None), ("ss1:" + "b" * 64, 0.5, None)))
    )
  }

  test("GetIndex maps to IndexSpec; NotFoundException is INDEX_NOT_FOUND") {
    val s = new Stub
    s.index = Index
      .builder()
      .indexName(spec.name)
      .dimension(2)
      .distanceMetric("cosine")
      .dataType("float32")
      .metadataConfiguration(
        MetadataConfiguration.builder().nonFilterableMetadataKeys("textS3Uri", "textHash").build()
      )
      .build()
    val store = new S3VectorsStore(s, Bucket)
    assertEquals(store.describeIndex(spec.name), Right(IndexSpec.normalized(spec)))
    s.fail = Some(err(404, "NotFoundException"))
    assertEquals(
      store.describeIndex(spec.name).left.map(e => (e.errorClass, e.code)),
      Left((ErrorClass.MissingResource, "INDEX_NOT_FOUND"))
    )
  }

  test("CreateIndex request building (tests only, never sent to AWS)") {
    val r = S3VectorsStore.createIndexRequest(Bucket, spec)
    assertEquals(
      (
        r.vectorBucketName,
        r.indexName,
        r.dimension.intValue,
        r.distanceMetricAsString,
        r.dataTypeAsString
      ),
      (Bucket, spec.name, 2, "cosine", "float32")
    )
    assertEquals(
      r.metadataConfiguration.nonFilterableMetadataKeys.asScala.toVector,
      Vector("textHash", "textS3Uri")
    )
    val s = new Stub
    s.fail = Some(err(409, "ConflictException"))
    assertEquals(
      new S3VectorsStore(s, Bucket).createIndex(spec).left.map(_.code),
      Left("INDEX_ALREADY_EXISTS")
    )
  }

  test("error classes: 429 throttling, 503 server, 408 timeout, 400 validation, 403, 402 quota") {
    val cases = Vector(
      (429, "TooManyRequestsException", ErrorClass.Throttling),
      (503, "ServiceUnavailableException", ErrorClass.ServerError),
      (500, "InternalServerException", ErrorClass.ServerError),
      (408, "RequestTimeoutException", ErrorClass.Timeout),
      (400, "ValidationException", ErrorClass.Validation),
      (403, "AccessDeniedException", ErrorClass.Authorization),
      (402, "ServiceQuotaExceededException", ErrorClass.Quota)
    )
    cases.foreach { (status, code, cls) =>
      val s = new Stub
      s.fail = Some(err(status, code))
      val r: Either[StoreError, Unit] = new S3VectorsStore(s, Bucket).putVectors("i", Vector(rec))
      assertEquals(r.left.map(_.errorClass), Left(cls), code)
    }
  }

  test("GetVectors maps keys, data and metadata back, in key order") {
    val s = new Stub
    s.getOut = Vector(
      GetOutputVector
        .builder()
        .key(key)
        .data(S3VectorsStore.vectorData(Vector(1f, 0.5f)))
        .metadata(S3VectorsStore.metadataDocument(md))
        .build()
    )
    assertEquals(new S3VectorsStore(s, Bucket).getVectors("i", Vector(key)), Right(Vector(rec)))
    assertEquals(s.gets.map(_.returnData.booleanValue).toVector, Vector(true))
  }

  test("getVectorMetadata sends returnData(false) and returns records without data (NIT-6)") {
    val s = new Stub
    s.getOut = Vector(
      GetOutputVector
        .builder()
        .key(key)
        .metadata(S3VectorsStore.metadataDocument(md))
        .build()
    )
    assertEquals(
      new S3VectorsStore(s, Bucket).getVectorMetadata("i", Vector(key)),
      Right(Vector(rec.copy(data = Vector.empty)))
    )
    assertEquals(
      s.gets.map(r => (r.returnData.booleanValue, r.returnMetadata.booleanValue)).toVector,
      Vector((false, true))
    )
  }
}
