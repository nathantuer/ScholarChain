package scholarchain.storage.layout

import munit.FunSuite
import scholarchain.core.model.LoadTarget

/** STORAGE.md section 2.2: `storage-layout-v1` keys, literal. */
class StorageLayoutSuite extends FunSuite {

  private val root = "s3://example-store-bucket/scholarchain"
  private val graph = "run1:5a1e3c00-0000-4000-8000-00000000e301"
  private val load = "run1:0f0e0d0c-0000-4000-8000-000000000001"
  private val ss = "ss1:" + "ab" * 32
  private val eb = "eb1:" + "cd" * 32

  test("version") {
    assertEquals(StorageLayout.Version, "storage-layout-v1")
  }

  test("summary document key") {
    assertEquals(
      StorageLayout.summaryDoc(root, "w1985-2026", graph, ss),
      Right(
        "s3://example-store-bucket/scholarchain/semantic-context/type=summary-doc/window=w1985-2026/" +
          s"run=run-5a1e3c00-0000-4000-8000-00000000e301/${"ab" * 32}.json"
      )
    )
  }

  test("report keys per target, graph run and load invocation") {
    val dir = "s3://example-store-bucket/scholarchain/reports/storage-load/target=s3-vectors/" +
      "graph-run=run-5a1e3c00-0000-4000-8000-00000000e301/load=run-0f0e0d0c-0000-4000-8000-000000000001/"
    assertEquals(
      StorageLayout.loadReport(root, LoadTarget.S3Vectors, graph, load),
      Right(dir + "load-report.json")
    )
    assertEquals(
      StorageLayout.rejectedRecords(root, LoadTarget.S3Vectors, graph, load),
      Right(dir + "rejected-records.jsonl")
    )
    assertEquals(
      StorageLayout.loadRunManifest(root, LoadTarget.S3Vectors, graph, load),
      Right(dir + "run-manifest.json")
    )
  }

  test("target segments") {
    assertEquals(
      LoadTarget.values.toVector.map(StorageLayout.targetSegment),
      Vector("neptune", "dynamodb", "s3-vectors", "s3")
    )
  }

  test("evidence bundle and loader log keys") {
    assertEquals(
      StorageLayout.evidenceBundle(root, eb),
      Right(s"s3://example-store-bucket/scholarchain/reports/evidence-bundles/${"cd" * 32}.json")
    )
    assertEquals(
      StorageLayout.loaderLog(root, load),
      Right(
        "s3://example-store-bucket/scholarchain/logs/storage-load/load=run-0f0e0d0c-0000-4000-8000-000000000001/loader.log"
      )
    )
  }

  test("every key below the root is colon-free and a new load run gives a new report folder") {
    val load2 = "run1:0f0e0d0c-0000-4000-8000-000000000002"
    val keys = Vector(
      StorageLayout.summaryDoc(root, "w2016-2020", graph, ss),
      StorageLayout.loadReport(root, LoadTarget.Neptune, graph, load),
      StorageLayout.loadReport(root, LoadTarget.Neptune, graph, load2),
      StorageLayout.evidenceBundle(root, eb),
      StorageLayout.loaderLog(root, load)
    ).map(_.toOption.get.stripPrefix("s3://"))
    keys.foreach(k => assert(!k.contains(":"), k))
    assertNotEquals(keys(1), keys(2))
  }

  test("an s3a:// root is accepted and kept") {
    assert(
      StorageLayout.loaderLog("s3a://example-store-bucket/x", load).exists(_.startsWith("s3a://"))
    )
  }

  test("invalid inputs are rejected with a reason") {
    assert(StorageLayout.summaryDoc(root, "all", graph, ss).isLeft)
    assert(StorageLayout.summaryDoc(root, "w1985-2026", "run1:bad", ss).isLeft)
    assert(StorageLayout.summaryDoc(root, "w1985-2026", graph, eb).isLeft)
    assert(StorageLayout.evidenceBundle(root, ss).isLeft)
    assert(StorageLayout.loadReport(root, LoadTarget.S3, graph, "run-x").isLeft)
    assert(StorageLayout.loaderLog("s3://example-store-bucket/x/", load).isLeft)
    assert(StorageLayout.loaderLog("hdfs://namenode/x", load).left.exists(_.contains("s3://")))
    assert(
      StorageLayout
        .loaderLog("s3://Bad_Bucket/x", load)
        .left
        .exists(_.startsWith("INVALID_OBJECT_KEY"))
    )
  }

  test("a root that makes a key longer than 1,024 bytes is INVALID_OBJECT_KEY, never truncated") {
    val longRoot = "s3://example-store-bucket/" + Vector.fill(100)("abcdefghij").mkString("/")
    val r = StorageLayout.evidenceBundle(longRoot, eb)
    assert(r.left.exists(_.startsWith("INVALID_OBJECT_KEY: KEY_TOO_LONG")), r.toString)
  }
}
