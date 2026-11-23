package scholarchain.storage.load

import munit.FunSuite
import scholarchain.core.json.Json
import scholarchain.core.model.{LoadFile, LoadTarget, SnapshotRef, SourceType}
import scholarchain.storage.fixtures.ServiceErrors
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.*
import scholarchain.storage.retry.ErrorClass
import scholarchain.storage.testkit.{FakeObjectStore, InjectedFailure}
import scholarchain.storage.uri.S3Location

/** Put-if-absent through the retry layer (section 2.4, section 9 `PutIfAbsentSuite`). */
class PutIfAbsentSuite extends FunSuite {

  private val loc = S3Location("example-store-bucket", "scholarchain/reports/r.json")
  private val run = LoadRunA

  test("created, then the same content AlreadyPresentSameContent, then other content Conflict") {
    val s = new FakeObjectStore
    assertEquals(retrier(s.putIfAbsent(loc, utf8("a"), sha("a"), run)), Right(PutOutcome.Created))
    assertEquals(
      retrier(s.putIfAbsent(loc, utf8("a"), sha("a"), LoadRunB)),
      Right(PutOutcome.AlreadyPresentSameContent)
    )
    assertEquals(
      retrier(s.putIfAbsent(loc, utf8("b"), sha("b"), run)),
      Right(PutOutcome.Conflict(Some(sha("a"))))
    )
    assertEquals(s.get(loc).map(_.map(o => new String(o.bytes, "UTF-8"))), Right(Some("a")))
  }

  test("a 409 is retried: the second attempt creates the object") {
    val s = new FakeObjectStore
    s.injector.inject(FakeObjectStore.Ops.Put, raced)
    assertEquals(retrier(s.putIfAbsent(loc, utf8("a"), sha("a"), run)), Right(PutOutcome.Created))
    assertEquals(s.injector.calls(FakeObjectStore.Ops.Put), 2)
  }

  test("three 409s exhaust the 3 attempts: RETRIES_EXHAUSTED, never silently skipped") {
    val s = new FakeObjectStore
    s.injector.inject(FakeObjectStore.Ops.Put, raced, raced, raced, raced)
    val r = retrier(s.putIfAbsent(loc, utf8("a"), sha("a"), run))
    assertEquals(
      r.left.map(e => (e.code, e.errorClass)),
      Left(("RETRIES_EXHAUSTED", ErrorClass.ConditionalWriteRaced))
    )
    assertEquals(s.injector.calls(FakeObjectStore.Ops.Put), 3)
    assertEquals(s.head(loc), Right(None))
  }

  test("a 500 whose write in fact succeeded: the retry gets 412 and the same hash") {
    val s = new FakeObjectStore
    s.injector.inject(FakeObjectStore.Ops.Put, appliedServerError)
    assertEquals(
      retrier(s.putIfAbsent(loc, utf8("a"), sha("a"), run)),
      Right(PutOutcome.AlreadyPresentSameContent)
    )
  }

  test("412 is never retried: a foreign object without the hash metadata is Conflict(None)") {
    val s = new FakeObjectStore
    s.seed(loc, utf8("a"), Map.empty)
    assertEquals(
      retrier(s.putIfAbsent(loc, utf8("a"), sha("a"), run)),
      Right(PutOutcome.Conflict(None))
    )
    assertEquals(s.injector.calls(FakeObjectStore.Ops.Put), 1)
  }
}

/** `ManifestReader` (section 9 `ManifestReaderSuite`). */
class ManifestReaderSuite extends FunSuite {

  test("an e301-shaped NEPTUNE manifest is read with its literal s3a paths, hash and size") {
    val r = ManifestReader.read(graphStore(), retrier, ManifestUri, Some(LoadTarget.Neptune))
    val m = r.toOption.get
    assertEquals(m.uri, ManifestUri)
    assertEquals(m.sha256, sha(manifestLine))
    assertEquals(m.bytes, utf8(manifestLine).length.toLong)
    assertEquals(
      m.manifest.files.map(_.path),
      Vector(
        s"s3a://example-graph-bucket/output/graph/graph/exports/type=neptune-csv/window=all/run=$GraphRunLabel/vertices-researcher/part-00000.csv",
        s"s3a://example-graph-bucket/output/graph/graph/exports/type=neptune-csv/window=all/run=$GraphRunLabel/vertices-researcher/part-00001.csv"
      )
    )
    assertEquals(m.manifest.files.map(_.records), Vector(1L, 0L))
  }

  test("missing object, bad JSON, invalid manifest, wrong target and a bad URI are rejected") {
    val s = new FakeObjectStore
    val key = "m/load-manifest.json"
    val uri = s"s3://$Bucket/$key"
    assertEquals(
      ManifestReader.read(s, retrier, uri, None).left.map(_.code),
      Left("MANIFEST_NOT_FOUND")
    )
    s.seed(S3Location(Bucket, key), utf8("{"), Map.empty)
    assertEquals(
      ManifestReader.read(s, retrier, uri, None).left.map(_.code),
      Left("MANIFEST_INVALID_JSON")
    )
    assertEquals(
      ManifestReader
        .parse(uri, utf8(Json.canonicalLine(loadManifest(Vector.empty))), None)
        .left
        .map(_.code),
      Left("MANIFEST_INVALID")
    )
    assertEquals(
      ManifestReader.parse(uri, utf8(manifestLine), Some(LoadTarget.DynamoDb)).left.map(_.code),
      Left("TARGET_MISMATCH")
    )
    assertEquals(
      ManifestReader.read(s, retrier, "https://x/y", None).left.map(_.code),
      Left("INVALID_URI")
    )
  }

  test("a store error is reported with its mapped code; the service code stays in the detail") {
    val s = graphStore()
    s.injector.inject(
      FakeObjectStore.Ops.Get,
      InjectedFailure(StoreError.missing("NoSuchBucket", "no bucket"))
    )
    assertEquals(
      ManifestReader.read(s, retrier, ManifestUri, None),
      Left(
        LoadError(
          "STORE_MISSING_RESOURCE",
          "MISSING_RESOURCE: no bucket; serviceCode=NoSuchBucket"
        )
      )
    )
  }
}

/** `S3ManifestVerifier` (section 2.4). */
class S3ManifestVerifierSuite extends FunSuite {

  private def read(s: FakeObjectStore) =
    ManifestReader.read(s, retrier, ManifestUri, None).toOption.get

  private def verify(s: FakeObjectStore) =
    S3ManifestVerifier.verify(s, retrier, read(s), GraphRoot, LoadRunA)

  private def reasons(s: FakeObjectStore): Vector[(String, String)] =
    verify(s).toOption.get.rejected.map(r =>
      (r.reason, r.recordId.substring(r.recordId.lastIndexOf('/') + 1))
    )

  test("every file and the manifest match the marker and the bytes: verified, counters literal") {
    val v = verify(graphStore()).toOption.get
    assert(v.ok)
    assertEquals(
      v.counters,
      Map(
        "filesChecked" -> 2L,
        "filesVerified" -> 2L,
        "bytesVerified" -> (utf8(Part0).length + utf8(Part1).length).toLong
      )
    )
  }

  test(
    "a changed file is HASH_MISMATCH; a truncated one SIZE_MISMATCH; a missing one FILE_MISSING"
  ) {
    val s1 = graphStore()
    s1.seed(S3Location(Bucket, Part1Key), utf8(Part1.replace("display", "dispaly")), Map.empty)
    assertEquals(reasons(s1), Vector("HASH_MISMATCH" -> "part-00001.csv"))
    val s2 = graphStore()
    s2.seed(S3Location(Bucket, Part0Key), utf8("~id\r\n"), Map.empty)
    assertEquals(reasons(s2), Vector("SIZE_MISMATCH" -> "part-00000.csv"))
    val s3 = new FakeObjectStore
    val src = graphStore()
    Vector(ManifestKey, MarkerKey, Part0Key).foreach { k =>
      val o = src.get(S3Location(Bucket, k)).toOption.flatten.get
      s3.seed(S3Location(Bucket, k), o.bytes, Map.empty)
    }
    assertEquals(reasons(s3), Vector("FILE_MISSING" -> "part-00001.csv"))
  }

  test("the rejected record carries the file path as written, its manifest hash and both runs") {
    val s = graphStore()
    s.seed(S3Location(Bucket, Part1Key), utf8("x"), Map.empty)
    val r = verify(s).toOption.get.rejected.head
    assertEquals(
      r,
      RejectedRecord(
        LoadTarget.Neptune,
        None,
        files(1).path,
        "SIZE_MISMATCH",
        "read 1 bytes, manifest 32",
        files(1).path,
        files(1).sha256,
        GraphRunId,
        LoadRunA
      )
    )
    assertEquals(RejectedRecord.errors(r), Vector.empty)
  }

  test("marker missing, unparseable, or of another run fails the whole target") {
    val s1 = graphStore()
    val noMarker = new FakeObjectStore
    Vector(ManifestKey, Part0Key, Part1Key).foreach { k =>
      noMarker.seed(
        S3Location(Bucket, k),
        s1.get(S3Location(Bucket, k)).toOption.flatten.get.bytes,
        Map.empty
      )
    }
    assertEquals(verify(noMarker).left.map(_.code), Left("MARKER_MISSING"))
    s1.seed(S3Location(Bucket, MarkerKey), utf8("{}\n"), Map.empty)
    assertEquals(verify(s1).left.map(_.code), Left("MARKER_INVALID"))
    val s2 = graphStore()
    val other = marker(markerEntries(manifestLine)).replace(GraphRunId, OtherGraphRunId)
    s2.seed(S3Location(Bucket, MarkerKey), utf8(other), Map.empty)
    assertEquals(verify(s2).left.map(_.code), Left("MARKER_RUN_MISMATCH"))
  }

  test("a file not in the marker, or listed with another size or hash, is rejected") {
    val s = graphStore()
    val entries = markerEntries(manifestLine)
    val changed = Vector(
      entries(0),
      entries(1).copy(sha256 = sha("other")),
      entries(2).copy(bytes = 99L)
    )
    s.seed(S3Location(Bucket, MarkerKey), utf8(marker(changed)), Map.empty)
    assertEquals(
      reasons(s),
      Vector(
        "RUN_COMPLETE_HASH_MISMATCH" -> "part-00000.csv",
        "RUN_COMPLETE_SIZE_MISMATCH" -> "part-00001.csv"
      )
    )
    val s2 = graphStore()
    s2.seed(S3Location(Bucket, MarkerKey), utf8(marker(entries.take(2))), Map.empty)
    assertEquals(reasons(s2), Vector("NOT_IN_RUN_COMPLETE" -> "part-00001.csv"))
    val s3 = graphStore()
    s3.seed(S3Location(Bucket, MarkerKey), utf8(marker(entries.drop(1))), Map.empty)
    assertEquals(reasons(s3), Vector("NOT_IN_RUN_COMPLETE" -> "load-manifest.json"))
  }

  test("a file outside the graph root is FILE_OUTSIDE_GRAPH_ROOT") {
    val s = graphStore()
    val outside =
      LoadFile("s3a://other-bucket/x/part.csv", sha(Part0), utf8(Part0).length.toLong, 1L)
    s.seed(S3Location("other-bucket", "x/part.csv"), utf8(Part0), Map.empty)
    val m = loadManifest(files :+ outside)
    val r = ManifestRead(m, ManifestUri, sha(manifestLine), utf8(manifestLine).length.toLong)
    val v = S3ManifestVerifier.verify(s, retrier, r, GraphRoot, LoadRunA).toOption.get
    assertEquals(v.rejected.map(_.reason), Vector("FILE_OUTSIDE_GRAPH_ROOT"))
    assertEquals(v.counters("filesVerified"), 2L)
  }

  test("a store error while digesting is a load error, after the retries") {
    val s = graphStore()
    s.injector.inject(
      FakeObjectStore.Ops.Digest,
      InjectedFailure(
        StoreError(ErrorClass.Authorization, "AccessDenied", "denied", Some(403))
      )
    )
    // repair-03: a mixed-case service code is mapped; the original stays in the detail.
    assertEquals(verify(s).left.map(_.code), Left("STORE_AUTHORIZATION"))
  }

  test("repair-03: a service code on the marker read is mapped and kept in the detail") {
    val s = graphStore()
    val r = read(s)
    s.injector.inject(FakeObjectStore.Ops.Get, InjectedFailure(ServiceErrors.NoSuchBucket))
    val e = S3ManifestVerifier.verify(s, retrier, r, GraphRoot, LoadRunA).left.toOption.get
    assertEquals(e.code, "STORE_MISSING_RESOURCE")
    assertEquals(
      e.detail,
      "MISSING_RESOURCE: service error NoSuchBucket with HTTP status 404; serviceCode=NoSuchBucket"
    )
  }

  test("repair-03: each real-looking digest error gives an upper snake code with the original") {
    val cases = Vector(
      (ServiceErrors.AccessDenied, 1, "STORE_AUTHORIZATION", "AccessDeniedException"),
      (ServiceErrors.NoSuchBucket, 1, "STORE_MISSING_RESOURCE", "NoSuchBucket"),
      (ServiceErrors.Throttling, 5, "RETRIES_EXHAUSTED", "ThrottlingException"),
      (ServiceErrors.Provisioned, 5, "RETRIES_EXHAUSTED", "ProvisionedThroughputExceededException")
    )
    cases.foreach { (err, n, code, original) =>
      val s = graphStore()
      val r = read(s)
      s.injector.inject(FakeObjectStore.Ops.Digest, ServiceErrors.times(err, n)*)
      val e = S3ManifestVerifier.verify(s, retrier, r, GraphRoot, LoadRunA).left.toOption.get
      assertEquals(e.code, code, original)
      assert(Codes.isCode(e.code), e.code)
      assert(e.detail.contains(original), e.detail)
    }
  }
}

/** The storage-load run manifest (sections 1, 2.3). */
class StorageRunManifestSuite extends FunSuite {

  private val mr = ManifestReader.parse(ManifestUri, utf8(manifestLine), None).toOption.get

  test("built from the load manifest: stage, parent, ds1 inputs, parameters, provenance") {
    val rm = StorageRunManifest
      .build(mr, LoadRunA, "code-v1", "2026-11-23T10:00:00Z", Map("batchSize" -> "25"))
      .toOption
      .get
    assertEquals(rm.stage, "storage-load")
    assertEquals(rm.parentRunIds, Vector(GraphRunId))
    assertEquals(
      rm.inputs.map(i => (i.sourceType, i.snapshot, i.uri)),
      Vector(
        (SourceType.Dblp, "2026-10-01", ManifestUri),
        (SourceType.OpenAlex, "2026-09-30", ManifestUri)
      )
    )
    assertEquals(
      rm.provenance.sourceRecordIds,
      Vector("ds1:dblp:2026-10-01", "ds1:openalex:2026-09-30")
    )
    assertEquals(rm.provenance.snapshot, "run-00000000-0000-4000-8000-00000000000a")
    assertEquals(
      rm.parameters,
      Map(
        "batchSize" -> "25",
        "target" -> "NEPTUNE",
        "manifestUri" -> ManifestUri,
        "manifestSha256" -> sha(manifestLine)
      )
    )
    assertEquals(
      rm.policyVersions,
      Map("graph" -> GraphPolicy, "storage-layout" -> "storage-layout-v1")
    )
  }

  test("written once under the invocation's report folder; rerun accepted, other content refused") {
    val s = new FakeObjectStore
    val rm = StorageRunManifest
      .build(mr, LoadRunA, "code-v1", "2026-11-23T10:00:00Z", Map.empty)
      .toOption
      .get
    val expected =
      s"s3://example-store-bucket/scholarchain/reports/storage-load/target=neptune/graph-run=$GraphRunLabel/load=run-00000000-0000-4000-8000-00000000000a/run-manifest.json"
    assertEquals(
      StorageRunManifest.write(s, retrier, StoreRoot, mr, rm),
      Right(expected -> PutOutcome.Created)
    )
    assertEquals(
      StorageRunManifest.write(s, retrier, StoreRoot, mr, rm).map(_._2),
      Right(PutOutcome.AlreadyPresentSameContent)
    )
    assertEquals(
      StorageRunManifest
        .write(s, retrier, StoreRoot, mr, rm.copy(codeVersion = "code-v2"))
        .left
        .map(_.code),
      Left("RUN_MANIFEST_CONFLICT")
    )
    val stored = s
      .get(S3Location("example-store-bucket", expected.stripPrefix("s3://example-store-bucket/")))
      .toOption
      .flatten
      .get
    assertEquals(stored.head.runId, Some(LoadRunA))
    assertEquals(new String(stored.bytes, "UTF-8"), Json.canonical(rm))
  }

  test("ds1 parsing and refusals: non-ds1 provenance, the graph run as load run, an invalid run") {
    assertEquals(
      StorageRunManifest.parseDatasetSnapshot("ds1:scholarchain:run-x"),
      Right(SnapshotRef(SourceType.ScholarChain, "run-x"))
    )
    assertEquals(StorageRunManifest.parseDatasetSnapshot("ds1:nope:x").isLeft, true)
    assertEquals(StorageRunManifest.parseDatasetSnapshot("ds1:dblp").isLeft, true)
    val bad = mr.copy(manifest =
      loadManifest(files).copy(provenance = graphProvenance(Vector(coauthorEdgeId)))
    )
    assertEquals(
      StorageRunManifest
        .build(bad, LoadRunA, "c", "2026-11-23T10:00:00Z", Map.empty)
        .left
        .map(_.code),
      Left("MANIFEST_PROVENANCE_NOT_DS1")
    )
    assertEquals(
      StorageRunManifest
        .build(mr, GraphRunId, "c", "2026-11-23T10:00:00Z", Map.empty)
        .left
        .map(_.code),
      Left("INVALID_RUN_ID")
    )
    assertEquals(
      StorageRunManifest.build(mr, LoadRunA, "c", "yesterday", Map.empty).left.map(_.code),
      Left("RUN_MANIFEST_INVALID")
    )
  }
}
