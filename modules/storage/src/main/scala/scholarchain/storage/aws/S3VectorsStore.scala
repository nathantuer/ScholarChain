package scholarchain.storage.aws

import scala.jdk.CollectionConverters.*

import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.{
  CreateIndexRequest,
  GetIndexRequest,
  GetVectorsRequest,
  MetadataConfiguration,
  PutInputVector,
  PutVectorsRequest,
  QueryVectorsRequest,
  VectorData
}
import scholarchain.core.ids.IdEncoding
import scholarchain.storage.load.IssueCodes
import scholarchain.storage.ports.{StoreError, VectorStore}
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.vectors.*

/**
 * `VectorStore` on the SDK `S3VectorsClient` (STORAGE.md sections 1, 5). One request per call; the
 * caller's `Retrier` retries (SDK retries are off, `AwsClients`). Errors are classified by
 * [[AwsErrors]] (429 throttling, 500/503 server, 408 timeout, 400 validation, 403 authorization,
 * 404 missing, 402 quota `[V9]`). `describeIndex` uses `GetIndex` (the operation and its fields are
 * `[U]`, section 14 item 26, checked by `S3VectorsIT`); a missing index is `INDEX_NOT_FOUND`.
 * `createIndex` builds a `CreateIndex` request but is called only by tests against stubs: indexes
 * come from Terraform (section 5.2). Local checks before sending (nothing sent on failure): 1-500
 * vectors per `PutVectors` and no key twice in one request; `topK` in 1..100.
 */
final class S3VectorsStore(client: S3VectorsClient, vectorBucket: String) extends VectorStore {

  import S3VectorsStore.*

  private def invalid(code: String, msg: String) = Left(StoreError.validation(code, msg))

  override def createIndex(spec: IndexSpec): Either[StoreError, Unit] =
    IndexSpec.errors(spec) match {
      case Vector() =>
        AwsErrors
          .call()(client.createIndex(createIndexRequest(vectorBucket, spec)))
          .left
          .map(e => if (e.httpStatus.contains(409)) e.copy(code = "INDEX_ALREADY_EXISTS") else e)
          .map(_ => ())
      case es => invalid("INVALID_INDEX_SPEC", es.mkString("; "))
    }

  override def describeIndex(name: String): Either[StoreError, IndexSpec] =
    AwsErrors
      .call()(
        client.getIndex(
          GetIndexRequest.builder().vectorBucketName(vectorBucket).indexName(name).build()
        )
      )
      .left
      .map(e =>
        if (e.errorClass == ErrorClass.MissingResource)
          StoreError.missing("INDEX_NOT_FOUND", s"no index $name (${IssueCodes.clean(e.code)})")
        else e
      )
      .flatMap { r =>
        val i = r.index()
        DistanceMetric.values.find(_.wire == i.distanceMetricAsString()) match {
          case None =>
            invalid(
              "UNKNOWN_DISTANCE_METRIC",
              s"index $name has metric ${i.distanceMetricAsString()}"
            )
          case Some(m) =>
            val keys = Option(i.metadataConfiguration())
              .filter(_.hasNonFilterableMetadataKeys)
              .fold(Vector.empty[String])(_.nonFilterableMetadataKeys().asScala.toVector)
            Right(
              IndexSpec(
                i.indexName(),
                i.dimension().intValue,
                m,
                i.dataTypeAsString(),
                keys.sorted
              )
            )
        }
      }

  override def putVectors(
      index: String,
      vectors: Vector[VectorRecord]
  ): Either[StoreError, Unit] =
    if (vectors.isEmpty || vectors.size > MaxPutVectors)
      invalid("INVALID_BATCH_SIZE", s"${vectors.size} vectors outside 1..$MaxPutVectors")
    else if (vectors.map(_.key).distinct.size != vectors.size)
      invalid("DUPLICATE_KEYS_IN_REQUEST", "a key appears twice in one request")
    else
      AwsErrors
        .call()(client.putVectors(putVectorsRequest(vectorBucket, index, vectors)))
        .map(_ => ())

  override def getVectors(
      index: String,
      keys: Vector[String]
  ): Either[StoreError, Vector[VectorRecord]] = get(index, keys, withData = true)

  /** `GetVectors` with `returnData(false)`: records carry empty `data` (NIT-6). */
  override def getVectorMetadata(
      index: String,
      keys: Vector[String]
  ): Either[StoreError, Vector[VectorRecord]] = get(index, keys, withData = false)

  private def get(
      index: String,
      keys: Vector[String],
      withData: Boolean
  ): Either[StoreError, Vector[VectorRecord]] =
    if (keys.isEmpty) Right(Vector.empty)
    else
      AwsErrors
        .call()(
          client.getVectors(
            GetVectorsRequest
              .builder()
              .vectorBucketName(vectorBucket)
              .indexName(index)
              .keys(keys.distinct.asJava)
              .returnData(withData)
              .returnMetadata(true)
              .build()
          )
        )
        .flatMap { r =>
          val out = r.vectors().asScala.toVector.map { v =>
            metadataFrom(v.metadata()).map(md =>
              VectorRecord(
                v.key(),
                if (withData && v.data() != null) floats(v.data()) else Vector.empty,
                md
              )
            )
          }
          out.collectFirst { case Left(e) => e } match {
            case Some(e) => Left(e)
            case None =>
              Right(
                out
                  .collect { case Right(v) => v }
                  .sortWith((a, b) => IdEncoding.compareUtf8(a.key, b.key) < 0)
              )
          }
        }

  override def query(
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter],
      returnMetadata: Boolean
  ): Either[StoreError, Vector[VectorMatch]] =
    if (topK < 1 || topK > VectorQuery.MaxTopK)
      invalid("INVALID_TOP_K", s"topK $topK is outside 1..${VectorQuery.MaxTopK}")
    else
      AwsErrors
        .call()(
          client.queryVectors(
            queryVectorsRequest(vectorBucket, index, vector, topK, filter, returnMetadata)
          )
        )
        .flatMap { r =>
          val out = r.vectors().asScala.toVector.map { v =>
            val md =
              if (returnMetadata) metadataFrom(v.metadata()).map(Some(_)) else Right(None)
            md.map(m => VectorMatch(v.key(), Option(v.distance()).fold(0.0)(_.toDouble), m))
          }
          out.collectFirst { case Left(e) => e } match {
            case Some(e) => Left(e)
            case None =>
              Right(out.collect { case Right(m) => m }.sortWith { (a, b) =>
                if (a.distance != b.distance) a.distance < b.distance
                else IdEncoding.compareUtf8(a.key, b.key) < 0
              })
          }
        }
}

object S3VectorsStore {

  val MaxPutVectors: Int = 500

  /** The `CreateIndex` request of `spec` (tests only; never sent outside tests, section 5.2). */
  def createIndexRequest(bucket: String, spec: IndexSpec): CreateIndexRequest = {
    val b = CreateIndexRequest
      .builder()
      .vectorBucketName(bucket)
      .indexName(spec.name)
      .dataType(spec.dataType)
      .dimension(Integer.valueOf(spec.dimension))
      .distanceMetric(spec.metric.wire)
    if (spec.nonFilterableKeys.isEmpty) b.build()
    else
      b.metadataConfiguration(
        MetadataConfiguration
          .builder()
          .nonFilterableMetadataKeys(spec.nonFilterableKeys.sorted.asJava)
          .build()
      ).build()
  }

  def putVectorsRequest(
      bucket: String,
      index: String,
      vectors: Vector[VectorRecord]
  ): PutVectorsRequest =
    PutVectorsRequest
      .builder()
      .vectorBucketName(bucket)
      .indexName(index)
      .vectors(
        vectors.map { v =>
          PutInputVector
            .builder()
            .key(v.key)
            .data(vectorData(v.data))
            .metadata(metadataDocument(v.metadata))
            .build()
        }.asJava
      )
      .build()

  def queryVectorsRequest(
      bucket: String,
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter],
      returnMetadata: Boolean
  ): QueryVectorsRequest = {
    val b = QueryVectorsRequest
      .builder()
      .vectorBucketName(bucket)
      .indexName(index)
      .topK(Integer.valueOf(topK))
      .queryVector(vectorData(vector))
      .returnMetadata(java.lang.Boolean.valueOf(returnMetadata))
      .returnDistance(java.lang.Boolean.TRUE)
    filter.fold(b)(f => b.filter(document(Filter.toJson(f)))).build()
  }

  def vectorData(data: Vector[Float]): VectorData =
    VectorData.builder().float32(data.map(java.lang.Float.valueOf).asJava).build()

  private def floats(d: VectorData): Vector[Float] =
    Option(d)
      .filter(_.hasFloat32)
      .fold(Vector.empty[Float])(_.float32().asScala.toVector.map(_.floatValue))

  /** A JSON value as an SDK `Document` (whole numbers as long, others as double). */
  def document(v: ujson.Value): Document = v match {
    case ujson.Str(s) => Document.fromString(s)
    case ujson.Num(n) =>
      if (n.isWhole && math.abs(n) < 9.007199254740992e15) Document.fromNumber(n.toLong)
      else Document.fromNumber(n)
    case ujson.Bool(b) => Document.fromBoolean(b)
    case ujson.Arr(xs) => Document.fromList(xs.toVector.map(document).asJava)
    case ujson.Obj(m) =>
      val jm = new java.util.LinkedHashMap[String, Document]()
      m.toVector.sortBy(_._1).foreach((k, x) => jm.put(k, document(x)))
      Document.fromMap(jm)
    case ujson.Null => Document.fromNull()
  }

  def metadataDocument(md: Map[String, MetadataValue]): Document =
    document(ujson.Obj.from(md.toVector.sortBy(_._1).map((k, v) => k -> v.toJson)))

  /** Metadata read back from a `Document`; a value of another shape is `CORRUPT_METADATA`. */
  def metadataFrom(d: Document): Either[StoreError, Map[String, MetadataValue]] =
    if (d == null || d.isNull) Right(Map.empty)
    else if (!d.isMap) Left(StoreError.validation("CORRUPT_METADATA", "metadata is not an object"))
    else {
      val entries = d.asMap().asScala.toVector.map { (k, v) =>
        val mv: Option[MetadataValue] =
          if (v.isString) Some(MetadataValue.Str(v.asString()))
          else if (v.isNumber) Some(MetadataValue.Num(v.asNumber().doubleValue()))
          else if (v.isBoolean) Some(MetadataValue.Bool(v.asBoolean()))
          else if (v.isList && v.asList().asScala.forall(_.isString))
            Some(MetadataValue.StrList(v.asList().asScala.toVector.map(_.asString())))
          else None
        mv.toRight(
          StoreError.validation("CORRUPT_METADATA", s"metadata key $k has an unsupported value")
        ).map(k -> _)
      }
      entries
        .collectFirst { case Left(e) => e }
        .toLeft(entries.collect { case Right(p) => p }.toMap)
    }
}
