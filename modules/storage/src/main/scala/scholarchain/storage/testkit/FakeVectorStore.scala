package scholarchain.storage.testkit

import java.nio.charset.StandardCharsets
import scala.collection.mutable

import scholarchain.core.ids.IdEncoding
import scholarchain.storage.ports.*
import scholarchain.storage.vectors.*

/**
 * In-memory S3 Vectors (STORAGE.md section 5). Limits follow section 5.1 for the configured
 * [[IndexMode]] (`[V9]`): 1-500 vectors per `PutVectors`; dimension equal to the index's; finite
 * values; at most 50 metadata keys with names of at most 63 characters; filterable metadata at most
 * 2,048 bytes (CLASSIC) or 40 KB (ENHANCED); total metadata at most 40 KB (CLASSIC) or 100 KB
 * (ENHANCED); `topK` 1..100 (the design's bound, section 5.6); index settings immutable after
 * creation (there is no update operation; a second `createIndex` of a name is
 * `INDEX_ALREADY_EXISTS`).
 *
 * Design assumptions (`[U]`, section 14 items 15, 16, 26; checked later by `S3VectorsIT`):
 *   - Metadata size is measured as the UTF-8 bytes of the canonical JSON object of the keys counted
 *     (the service's measure is not stated).
 *   - A key that already exists is overwritten (put semantics); two vectors with the same key in
 *     one request reject the whole request (`DUPLICATE_KEYS_IN_REQUEST`).
 *   - The vector key length limit is `maxKeyLength` (default 1,024), not a documented value.
 *   - `$eq` and `$in` on a list-of-strings value match when any element matches.
 *   - Distances: cosine `1 - cos(a, b)`, euclidean the L2 norm of `a - b`.
 *
 * A failed `putVectors` writes nothing (partial batch success is never modelled); throttling and
 * server errors are injected with [[FailureInjector]] (`applied = true` writes the batch and still
 * fails, the case the loader must treat as "nothing written" and rewrite).
 */
final class FakeVectorStore(
    val injector: FailureInjector = new FailureInjector,
    mode: IndexMode = IndexMode.Classic,
    maxKeyLength: Int = 1024
) extends VectorStore {

  private val indexes = mutable.Map.empty[String, IndexSpec]
  private val data = mutable.Map.empty[String, mutable.Map[String, VectorRecord]]

  val filterableBudget: Int = if (mode == IndexMode.Classic) 2048 else 40 * 1024
  val totalBudget: Int = if (mode == IndexMode.Classic) 40 * 1024 else 100 * 1024

  private def invalid(code: String, msg: String) = Left(StoreError.validation(code, msg))

  private def jsonBytes(m: Map[String, MetadataValue]): Int =
    ujson
      .write(ujson.Obj.from(m.toVector.sortBy(_._1).map((k, v) => k -> v.toJson)), indent = -1)
      .getBytes(StandardCharsets.UTF_8)
      .length

  override def createIndex(spec: IndexSpec): Either[StoreError, Unit] = synchronized {
    val errs = IndexSpec.errors(spec)
    if (errs.nonEmpty) invalid("INVALID_INDEX_SPEC", errs.mkString("; "))
    else
      injector.next(FakeVectorStore.Ops.CreateIndex) match {
        case Some(f) => Left(f.error)
        case None if indexes.contains(spec.name) =>
          invalid("INDEX_ALREADY_EXISTS", s"index ${spec.name} exists")
        case None =>
          indexes(spec.name) = IndexSpec.normalized(spec)
          data(spec.name) = mutable.Map.empty
          Right(())
      }
  }

  override def describeIndex(name: String): Either[StoreError, IndexSpec] = synchronized {
    injector.next(FakeVectorStore.Ops.DescribeIndex) match {
      case Some(f) => Left(f.error)
      case None => indexOf(name)
    }
  }

  private def indexOf(name: String): Either[StoreError, IndexSpec] =
    indexes.get(name).toRight(StoreError.missing("INDEX_NOT_FOUND", s"no index $name"))

  private def checkVector(spec: IndexSpec, v: VectorRecord): Either[StoreError, Unit] = {
    val filterable = v.metadata.filter((k, _) => !spec.nonFilterableKeys.contains(k))
    if (v.key.isEmpty || v.key.length > maxKeyLength)
      invalid("INVALID_VECTOR_KEY", s"key length ${v.key.length} is outside 1..$maxKeyLength")
    else if (v.data.size != spec.dimension)
      invalid("DIMENSION_MISMATCH", s"${v.data.size} values != dimension ${spec.dimension}")
    else if (v.data.exists(f => f.isNaN || f.isInfinite))
      invalid("NON_FINITE_VALUE", s"vector ${v.key} has a non-finite value")
    else if (v.metadata.size > FakeVectorStore.MaxMetadataKeys)
      invalid("TOO_MANY_METADATA_KEYS", s"${v.metadata.size} keys > 50")
    else if (v.metadata.keys.exists(_.length > IndexSpec.MaxKeyNameLength))
      invalid("METADATA_KEY_TOO_LONG", "a metadata key name is longer than 63 characters")
    else {
      val fb = jsonBytes(filterable)
      val tb = jsonBytes(v.metadata)
      if (fb > filterableBudget)
        invalid("FILTERABLE_METADATA_TOO_LARGE", s"$fb bytes > $filterableBudget")
      else if (tb > totalBudget) invalid("METADATA_TOO_LARGE", s"$tb bytes > $totalBudget")
      else Right(())
    }
  }

  override def putVectors(
      index: String,
      vectors: Vector[VectorRecord]
  ): Either[StoreError, Unit] = synchronized {
    indexOf(index).flatMap { spec =>
      if (vectors.isEmpty || vectors.size > FakeVectorStore.MaxPutVectors)
        invalid("INVALID_BATCH_SIZE", s"${vectors.size} vectors outside 1..500")
      else if (vectors.map(_.key).distinct.size != vectors.size)
        invalid("DUPLICATE_KEYS_IN_REQUEST", "a key appears twice in one request")
      else
        vectors.map(checkVector(spec, _)).collectFirst { case Left(e) => e } match {
          case Some(e) => Left(e)
          case None =>
            def write(): Unit = vectors.foreach(v => data(index)(v.key) = v)
            injector.next(FakeVectorStore.Ops.PutVectors) match {
              case Some(f) =>
                if (f.applied) write()
                Left(f.error)
              case None => write(); Right(())
            }
        }
    }
  }

  override def getVectors(
      index: String,
      keys: Vector[String]
  ): Either[StoreError, Vector[VectorRecord]] = synchronized {
    indexOf(index).flatMap { _ =>
      injector.next(FakeVectorStore.Ops.GetVectors) match {
        case Some(f) => Left(f.error)
        case None =>
          Right(
            keys.distinct
              .sortWith((a, b) => IdEncoding.compareUtf8(a, b) < 0)
              .flatMap(data(index).get)
          )
      }
    }
  }

  private def matches(f: VectorFilter, m: Map[String, MetadataValue]): Boolean = {
    def eqv(stored: MetadataValue, wanted: MetadataValue): Boolean = (stored, wanted) match {
      case (MetadataValue.StrList(vs), MetadataValue.Str(w)) => vs.contains(w)
      case (a, b) => a == b
    }
    f match {
      case VectorFilter.Eq(k, v) => m.get(k).exists(eqv(_, v))
      case VectorFilter.Ne(k, v) => m.get(k).exists(s => !eqv(s, v))
      case VectorFilter.Range(k, gt, gte, lt, lte) =>
        m.get(k) match {
          case Some(MetadataValue.Num(x)) =>
            gt.forall(x > _) && gte.forall(x >= _) && lt.forall(x < _) && lte.forall(x <= _)
          case _ => false
        }
      case VectorFilter.In(k, vs) => m.get(k).exists(s => vs.exists(eqv(s, _)))
      case VectorFilter.Nin(k, vs) => m.get(k).exists(s => !vs.exists(eqv(s, _)))
      case VectorFilter.Exists(k, e) => m.contains(k) == e
      case VectorFilter.And(fs) => fs.forall(matches(_, m))
      case VectorFilter.Or(fs) => fs.exists(matches(_, m))
    }
  }

  private def distance(metric: DistanceMetric, a: Vector[Float], b: Vector[Float]): Double =
    metric match {
      case DistanceMetric.Euclidean =>
        math.sqrt(a.zip(b).map((x, y) => (x.toDouble - y) * (x.toDouble - y)).sum)
      case DistanceMetric.Cosine =>
        val dot = a.zip(b).map((x, y) => x.toDouble * y).sum
        val na = math.sqrt(a.map(x => x.toDouble * x).sum)
        val nb = math.sqrt(b.map(x => x.toDouble * x).sum)
        if (na == 0.0 || nb == 0.0) 1.0 else 1.0 - dot / (na * nb)
    }

  override def query(
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[VectorFilter],
      returnMetadata: Boolean
  ): Either[StoreError, Vector[VectorMatch]] = synchronized {
    indexOf(index).flatMap { spec =>
      if (topK < 1 || topK > FakeVectorStore.MaxTopK)
        invalid("INVALID_TOP_K", s"topK $topK is outside 1..${FakeVectorStore.MaxTopK}")
      else if (vector.size != spec.dimension)
        invalid("DIMENSION_MISMATCH", s"${vector.size} values != dimension ${spec.dimension}")
      else if (filter.exists(_.keys.exists(spec.nonFilterableKeys.contains)))
        invalid("FILTER_ON_NON_FILTERABLE_KEY", "the filter names a non-filterable key")
      else
        injector.next(FakeVectorStore.Ops.Query) match {
          case Some(f) => Left(f.error)
          case None =>
            val hits = data(index).values.toVector
              .filter(v => filter.forall(matches(_, v.metadata)))
              .map(v => VectorMatch(v.key, distance(spec.metric, vector, v.data), None) -> v)
              .sortWith { (a, b) =>
                if (a._1.distance != b._1.distance) a._1.distance < b._1.distance
                else IdEncoding.compareUtf8(a._1.key, b._1.key) < 0
              }
              .take(topK)
            Right(
              hits.map((m, v) => if (returnMetadata) m.copy(metadata = Some(v.metadata)) else m)
            )
        }
    }
  }

  /** Stored vectors of `index`, in key order (test inspection). */
  def contents(index: String): Vector[VectorRecord] = synchronized {
    data
      .get(index)
      .fold(Vector.empty[VectorRecord])(
        _.values.toVector.sortWith((a, b) => IdEncoding.compareUtf8(a.key, b.key) < 0)
      )
  }
}

object FakeVectorStore {
  val MaxPutVectors: Int = 500
  val MaxMetadataKeys: Int = 50
  val MaxTopK: Int = 100

  /** Operation names for [[FailureInjector]]. */
  object Ops {
    val CreateIndex = "createIndex"
    val DescribeIndex = "describeIndex"
    val PutVectors = "putVectors"
    val GetVectors = "getVectors"
    val Query = "query"
  }
}
