package scholarchain.storage.aws

import munit.Tag
import scholarchain.storage.contract.{PortContractSuite, VectorStoreContractSuite}
import scholarchain.storage.ports.VectorStore
import scholarchain.storage.vectors.*

/**
 * `S3VectorsIT` (STORAGE.md section 9; never run in Phase 7). Create-free: it uses the test index
 * that Terraform pre-creates in the integration stack's vector bucket
 * (`StorageSettings.vectorBucket` of the `SCHOLARCHAIN_STORAGE_IT_CONFIG` file) with the spec
 * [[S3VectorsIT.TestIndex]]: name `scholarchain-it-test-v1`, dimension 8, cosine, float32,
 * non-filterable keys `textHash` and `textS3Uri`. It runs the `VectorStoreContractSuite` on the
 * real adapter (describeIndex equals the spec, put and get, put of the same vectors twice, a
 * filtered query, a wrong-dimension rejection; every key and query carries the test run prefix) and
 * checks the `[U]` behaviours of section 14 items 16 and 26: `GetIndex` behind `describeIndex`, and
 * put semantics for 20 vectors put twice. Bound: at most 20 vectors plus the contract's 3; 2
 * `PutVectors` of 20 and a few queries; under 2 minutes. Enabled only by the section 9 variables;
 * cleanup: the index is destroyed with the stack.
 */
class S3VectorsIT extends VectorStoreContractSuite {

  override def contractTags: Set[Tag] = Set(PortContractSuite.RequiresAws)
  override def uniquePrefix: String = s"it-${AwsIntegration.prefix}"
  override def createsIndexes: Boolean = false
  override def spec: IndexSpec = S3VectorsIT.TestIndex

  def newStore(): VectorStore =
    new S3VectorsStore(
      AwsClients.s3Vectors(AwsIntegration.it.settings),
      AwsIntegration.it.settings.vectorBucket
    )

  contract("describeIndex of the test index equals its IndexSpec; a different spec is a mismatch") {
    val live = newStore().describeIndex(spec.name)
    assertEquals(live.map(IndexSchemas.differences(spec, _)), Right(Vector()))
    assert(
      live.map(IndexSchemas.differences(spec.copy(dimension = 4), _).nonEmpty).getOrElse(false)
    )
  }

  contract("20 vectors put twice: same state after the second put (put semantics, item 16)") {
    val s = newStore()
    val vs = Vector.tabulate(20) { i =>
      VectorRecord(
        f"$uniquePrefix-$i%064x",
        Vector.tabulate(8)(j => if (j == i % 8) 1f else 0.01f * (i + 1)),
        Map("testRun" -> MetadataValue.Str(uniquePrefix), "n" -> MetadataValue.Num(i.toDouble))
      )
    }
    assertEquals(s.putVectors(spec.name, vs), Right(()))
    val first = s.getVectors(spec.name, vs.map(_.key))
    assertEquals(s.putVectors(spec.name, vs), Right(()))
    assertEquals(s.getVectors(spec.name, vs.map(_.key)), first)
    assertEquals(first.map(_.size), Right(20))
    val top = s.query(
      spec.name,
      vs.head.data,
      5,
      Some(VectorFilter.Eq("testRun", MetadataValue.Str(uniquePrefix))),
      returnMetadata = true
    )
    assertEquals(top.map(_.size), Right(5))
  }
}

object S3VectorsIT {

  /** The Terraform-created test index of the integration stack (infra-engineer copies it). */
  val TestIndex: IndexSpec =
    IndexSpec(
      "scholarchain-it-test-v1",
      8,
      DistanceMetric.Cosine,
      IndexSpec.Float32,
      Vector("textHash", "textS3Uri")
    )
}
