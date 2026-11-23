package scholarchain.storage.contract

import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.vectors.*

/**
 * Contract of [[VectorStore]] (STORAGE.md section 5). The fake runs every test; the AWS subclass
 * (`S3VectorsIT`) overrides [[createsIndexes]] to `false` and uses an index pre-created by
 * Terraform, so no test creates an index in AWS (section 5.2).
 */
abstract class VectorStoreContractSuite extends PortContractSuite {

  def newStore(): VectorStore

  /** Whether the suite may call `createIndex` (fake only). */
  def createsIndexes: Boolean = true

  /** The test index (dimension 4 here; the AWS test index is created by Terraform). */
  def spec: IndexSpec =
    IndexSpec(
      "contract-test-v1",
      4,
      DistanceMetric.Cosine,
      IndexSpec.Float32,
      Vector("textHash", "textS3Uri")
    )

  private def ready(): VectorStore = {
    val s = newStore()
    if (createsIndexes) assertEquals(s.createIndex(spec), Right(()))
    s
  }

  /** Pads literal 4-value test vectors with zeros to the index dimension (8 for the AWS index). */
  private def pad(data: Vector[Float]): Vector[Float] =
    if (data.size >= 4) data ++ Vector.fill(math.max(0, spec.dimension - data.size))(0f) else data

  /** Vector keys carry the suite prefix, so a live run touches only its own vectors. */
  private def key(c: Char): String = s"$uniquePrefix-" + c.toString * 64

  /** Every query is limited to this run's vectors (the AWS index may hold earlier runs). */
  private def mine: VectorFilter = VectorFilter.Eq("testRun", MetadataValue.Str(uniquePrefix))
  private def only(f: Option[VectorFilter]): Option[VectorFilter] =
    Some(f.fold(mine)(x => VectorFilter.And(Vector(mine, x))))

  private def vec(key: String, data: Vector[Float], window: String): VectorRecord =
    VectorRecord(
      key,
      pad(data),
      Map(
        "testRun" -> MetadataValue.Str(uniquePrefix),
        "windowLabel" -> MetadataValue.Str(window),
        "windowStartYear" -> MetadataValue.Num(1985),
        "textHash" -> MetadataValue.Str("sha256:" + "0" * 64)
      )
    )

  private lazy val a = vec(key('a'), Vector(1f, 0f, 0f, 0f), "w1985-2026")
  private lazy val b = vec(key('b'), Vector(0f, 1f, 0f, 0f), "w1985-2026")
  private lazy val c = vec(key('c'), Vector(0.9f, 0.1f, 0f, 0f), "w2016-2020")

  contract("describeIndex returns the spec the index was created with") {
    val s = ready()
    assertEquals(s.describeIndex(spec.name), Right(IndexSpec.normalized(spec)))
  }

  contract("describeIndex of an absent index is INDEX_NOT_FOUND") {
    val r = newStore().describeIndex("contract-absent-v1")
    assertEquals(
      r.left.map(e => (e.errorClass, e.code)),
      Left((ErrorClass.MissingResource, "INDEX_NOT_FOUND"))
    )
  }

  contract("put then get returns the vectors with their metadata, in key order") {
    val s = ready()
    assertEquals(s.putVectors(spec.name, Vector(b, a)), Right(()))
    assertEquals(
      s.getVectors(spec.name, Vector(b.key, a.key, key('f'))),
      Right(Vector(a, b))
    )
  }

  contract("putting the same vectors twice leaves the same state (put semantics, section 5.5)") {
    val s = ready()
    s.putVectors(spec.name, Vector(a, b, c))
    assertEquals(s.putVectors(spec.name, Vector(a, b, c)), Right(()))
    assertEquals(s.getVectors(spec.name, Vector(a.key, b.key, c.key)), Right(Vector(a, b, c)))
  }

  contract("query returns the nearest vectors first and applies a filterable-key filter") {
    val s = ready()
    s.putVectors(spec.name, Vector(a, b, c))
    val q = pad(Vector(1f, 0f, 0f, 0f))
    assertEquals(
      s.query(spec.name, q, 3, only(None), returnMetadata = false).map(_.map(_.key)),
      Right(Vector(a.key, c.key, b.key))
    )
    val f = Some(VectorFilter.Eq("windowLabel", MetadataValue.Str("w1985-2026")))
    assertEquals(
      s.query(spec.name, q, 3, only(f), returnMetadata = true).map(_.map(_.key)),
      Right(Vector(a.key, b.key))
    )
    assertEquals(
      s.query(spec.name, q, 1, only(f), returnMetadata = true).map(_.flatMap(_.metadata)),
      Right(Vector(a.metadata))
    )
  }

  contract("a vector of the wrong dimension is rejected and nothing is written") {
    val s = ready()
    val bad = vec(key('d'), Vector(1f, 0f), "w1985-2026")
    assertEquals(
      s.putVectors(spec.name, Vector(a, bad)).left.map(_.errorClass),
      Left(ErrorClass.Validation)
    )
    assertEquals(s.getVectors(spec.name, Vector(a.key)), Right(Vector.empty))
  }
}
