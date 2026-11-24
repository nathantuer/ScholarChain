package scholarchain.storage.repo

import munit.FunSuite
import scholarchain.core.model.{LoadFile, LoadTarget, RunManifest}
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.load.{ManifestReader, StorageRunManifest}
import scholarchain.storage.ports.*
import scholarchain.storage.testkit.FakeKeyValueTable

/** `RunLedger` (STORAGE.md section 4.1, section 9 `RunLedgerSuite`). */
class RunLedgerSuite extends FunSuite {

  private val threshold = 300L * 1024L

  private val runManifest: RunManifest = {
    val read = get(ManifestReader.parse(ManifestUri, utf8(manifestLine), None).left.map(_.toString))
    get(
      StorageRunManifest
        .build(read, LoadRunA, "code-v1", "2026-11-23T10:00:00Z", Map.empty)
        .left
        .map(_.toString)
    )
  }

  private def ledger(t: FakeKeyValueTable = fakeTable()) = (t, new RunLedger(ops(t), threshold))

  test("start writes the RUN header once (STARTED, version 1); a rerun is Unchanged") {
    val (t, l) = ledger()
    assertEquals(
      l.start(runManifest, GraphRunId, ManifestUri, sha(manifestLine)).map(_.value),
      Right(IdempotentOutcome.Created)
    )
    assertEquals(
      l.start(runManifest, GraphRunId, ManifestUri, sha(manifestLine)).map(_.value),
      Right(IdempotentOutcome.Unchanged)
    )
    val h = l.header(LoadRunA).toOption.flatten.get
    assertEquals(h.get(Attr.State), Some(AttrValue.S("STARTED")))
    assertEquals(h.get(Attr.Version), Some(AttrValue.N(1)))
    assertEquals(h.get("graphRunId"), Some(AttrValue.S(GraphRunId)))
    assertEquals(h.get("stage"), Some(AttrValue.S("storage-load")))
    assertEquals(t.snapshot.size, 1)
  }

  test("start refuses an invalid manifest, a graph run that is not its parent, and a bad hash") {
    val (_, l) = ledger()
    assertEquals(
      l.start(runManifest.copy(stage = "Bad"), GraphRunId, ManifestUri, sha("x")).left.map(_.code),
      Left("INVALID_RUN_MANIFEST")
    )
    assertEquals(
      l.start(runManifest, OtherGraphRunId, ManifestUri, sha("x")).left.map(_.code),
      Left("GRAPH_RUN_NOT_PARENT")
    )
    assertEquals(
      l.start(runManifest, GraphRunId, ManifestUri, "abc").left.map(_.code),
      Left("INVALID_SHA256")
    )
  }

  test(
    "two header-only parts with equal bytes and SHA-256: two distinct steps, both written, both SUCCEEDED"
  ) {
    val (_, l) = ledger()
    val header = "~id,name:String(single)\r\n"
    val f0 = LoadFile(s"s3a://$Bucket/x/part-00000.csv", sha(header), 25L, 0L)
    val f1 = LoadFile(s"s3a://$Bucket/x/part-00001.csv", sha(header), 25L, 0L)
    assertEquals(
      l.recordFileStep(LoadRunA, GraphRunId, LoadTarget.Neptune, 0, f0).map(_.value),
      Right(IdempotentOutcome.Created)
    )
    assertEquals(
      l.recordFileStep(LoadRunA, GraphRunId, LoadTarget.Neptune, 1, f1).map(_.value),
      Right(IdempotentOutcome.Created)
    )
    Vector(0, 1).foreach { i =>
      val ref = StepRef.File(LoadTarget.Neptune, i)
      assert(l.advanceStep(LoadRunA, ref, StepState.Pending, StepState.Running, 1).isRight)
      assert(l.advanceStep(LoadRunA, ref, StepState.Running, StepState.Succeeded, 2).isRight)
    }
    val steps = l.steps(LoadRunA, LoadTarget.Neptune, 10).toOption.get
    assertEquals(steps.map(_.sk), Vector("STEP#NEPTUNE#FILE#00000", "STEP#NEPTUNE#FILE#00001"))
    assertEquals(steps.map(_.state), Vector(StepState.Succeeded, StepState.Succeeded))
    assertEquals(steps.map(_.attempts), Vector(1L, 1L))
    assertEquals(steps.map(_.version), Vector(3L, 3L))
  }

  test("a recorded step is idempotent; the same index with another file is a Conflict") {
    val (_, l) = ledger()
    val f = files(0)
    l.recordFileStep(LoadRunA, GraphRunId, LoadTarget.Neptune, 0, f)
    assertEquals(
      l.recordFileStep(LoadRunA, GraphRunId, LoadTarget.Neptune, 0, f).map(_.value),
      Right(IdempotentOutcome.Unchanged)
    )
    assert(
      l.recordFileStep(LoadRunA, GraphRunId, LoadTarget.Neptune, 0, files(1))
        .toOption
        .get
        .value
        .isInstanceOf[IdempotentOutcome.Conflict]
    )
  }

  test("illegal transitions are refused before any write; a stale version is TRANSITION_REFUSED") {
    val (t, l) = ledger()
    l.recordTaskStep(LoadRunA, GraphRunId, LoadTarget.Neptune, "success-check")
    val ref = StepRef.Task(LoadTarget.Neptune, "success-check")
    val updates = t.injector.calls(FakeKeyValueTable.Ops.Update)
    assertEquals(
      l.advanceStep(LoadRunA, ref, StepState.Pending, StepState.Succeeded, 1).left.map(_.code),
      Left("ILLEGAL_TRANSITION")
    )
    assertEquals(
      l.advanceStep(LoadRunA, ref, StepState.Succeeded, StepState.Running, 1).left.map(_.code),
      Left("ILLEGAL_TRANSITION")
    )
    assertEquals(t.injector.calls(FakeKeyValueTable.Ops.Update), updates)
    assertEquals(
      l.advanceStep(LoadRunA, ref, StepState.Pending, StepState.Running, 7).left.map(_.code),
      Left("TRANSITION_REFUSED")
    )
    assertEquals(
      l.advanceStep(LoadRunA, ref, StepState.Running, StepState.Failed, 1).left.map(_.code),
      Left("TRANSITION_REFUSED")
    )
    assertEquals(l.step(LoadRunA, ref).map(_.map(_.state)), Right(Some(StepState.Pending)))
  }

  test("retry path: FAILED -> RUNNING counts a second attempt; extra attributes are recorded") {
    val (_, l) = ledger()
    l.recordFileStep(LoadRunA, GraphRunId, LoadTarget.Neptune, 0, files(0))
    val ref = StepRef.File(LoadTarget.Neptune, 0)
    l.advanceStep(
      LoadRunA,
      ref,
      StepState.Pending,
      StepState.Running,
      1,
      Map("neptuneLoadId" -> AttrValue.S("load-1"))
    )
    l.advanceStep(
      LoadRunA,
      ref,
      StepState.Running,
      StepState.Failed,
      2,
      Map("neptuneStatus" -> AttrValue.S("LOAD_DATA_DEADLOCK"))
    )
    assert(l.advanceStep(LoadRunA, ref, StepState.Failed, StepState.Running, 3).isRight)
    val s = l.step(LoadRunA, ref).toOption.flatten.get
    assertEquals((s.state, s.attempts, s.version), (StepState.Running, 2L, 4L))
    assertEquals(s.item.get("neptuneLoadId"), Some(AttrValue.S("load-1")))
    assertEquals(
      l.advanceStep(
        LoadRunA,
        ref,
        StepState.Running,
        StepState.Failed,
        4,
        Map("state" -> AttrValue.S("X"))
      ).left
        .map(_.code),
      Left("RESERVED_ATTRIBUTE")
    )
  }

  test("read-back after an ambiguous 500: the applied update counts once, flagged ambiguous") {
    val (t, l) = ledger()
    l.recordFileStep(LoadRunA, GraphRunId, LoadTarget.Neptune, 0, files(0))
    t.injector.inject(FakeKeyValueTable.Ops.Update, appliedServerError)
    val ref = StepRef.File(LoadTarget.Neptune, 0)
    assertEquals(
      l.advanceStep(LoadRunA, ref, StepState.Pending, StepState.Running, 1),
      Right(Tracked((), true))
    )
    assertEquals(
      l.step(LoadRunA, ref).map(_.map(s => (s.state, s.version, s.attempts))),
      Right(Some((StepState.Running, 2L, 1L)))
    )
  }

  test("finishRun moves STARTED to SUCCEEDED with counters; a second finish is refused") {
    val (_, l) = ledger()
    l.start(runManifest, GraphRunId, ManifestUri, sha(manifestLine))
    assert(
      l.finishRun(LoadRunA, RunState.Succeeded, 1, "2026-11-23T10:05:00Z", Map("created" -> 2L))
        .isRight
    )
    val h = l.header(LoadRunA).toOption.flatten.get
    assertEquals(h.get("counters"), Some(AttrValue.M(Map("created" -> AttrValue.N(2)))))
    assertEquals(
      l.finishRun(LoadRunA, RunState.Failed, 2, "2026-11-23T10:06:00Z", Map.empty).left.map(_.code),
      Left("TRANSITION_REFUSED")
    )
    assertEquals(
      l.finishRun(LoadRunA, RunState.Started, 2, "2026-11-23T10:06:00Z", Map.empty)
        .left
        .map(_.code),
      Left("ILLEGAL_TRANSITION")
    )
  }

  test("readRun pages the header and every step; invalid IDs and names are refused") {
    val (_, l) = ledger()
    l.start(runManifest, GraphRunId, ManifestUri, sha(manifestLine))
    files.zipWithIndex.foreach((f, i) =>
      l.recordFileStep(LoadRunA, GraphRunId, LoadTarget.Neptune, i, f)
    )
    l.recordTaskStep(LoadRunA, GraphRunId, LoadTarget.Neptune, "success-check")
    assertEquals(
      l.readRun(LoadRunA, 4).map(_.flatMap(ItemKey.of).map(_.sk)),
      Right(
        Vector(
          "RUN",
          "STEP#NEPTUNE#FILE#00000",
          "STEP#NEPTUNE#FILE#00001",
          "STEP#NEPTUNE#TASK#success-check"
        )
      )
    )
    assertEquals(l.readRun(LoadRunA, 3).left.map(_.code), Left("RESULT_BOUND_EXCEEDED"))
    assertEquals(
      l.recordFileStep("run-x", GraphRunId, LoadTarget.Neptune, 0, files(0)).left.map(_.code),
      Left("INVALID_RUN_ID")
    )
    assertEquals(
      l.recordFileStep(LoadRunA, GraphRunId, LoadTarget.Neptune, -1, files(0)).left.map(_.code),
      Left("INVALID_FILE_INDEX")
    )
    assertEquals(
      l.recordTaskStep(LoadRunA, GraphRunId, LoadTarget.Neptune, "Bad Name").left.map(_.code),
      Left("INVALID_TASK_NAME")
    )
  }

  test(
    "S8-1: BATCH step kind: STEP#S3_VECTORS#BATCH#<n>, create-only, the existing state machine"
  ) {
    val (_, l) = ledger()
    val ref = StepRef.Batch(LoadTarget.S3Vectors, 7)
    assertEquals(ref.sk, "STEP#S3_VECTORS#BATCH#00007")
    val attrs =
      Map("index" -> AttrValue.S("researcher-profile-v1"), "receiveCount" -> ItemCodec.num(1))
    assertEquals(
      l.recordBatchStep(LoadRunA, GraphRunId, LoadTarget.S3Vectors, 7, attrs).map(_.value),
      Right(IdempotentOutcome.Created)
    )
    assertEquals(
      l.recordBatchStep(LoadRunA, GraphRunId, LoadTarget.S3Vectors, 7, attrs).map(_.value),
      Right(IdempotentOutcome.Unchanged)
    )
    val s = l.step(LoadRunA, ref).toOption.flatten.get
    assertEquals(
      (s.state, s.version, s.item.get("index")),
      (StepState.Pending, 1L, Some(AttrValue.S("researcher-profile-v1")))
    )
    assert(l.advanceStep(LoadRunA, ref, StepState.Pending, StepState.Running, 1L).isRight)
    assertEquals(
      l.advanceStep(LoadRunA, ref, StepState.Running, StepState.Pending, 2L).left.map(_.code),
      Left("ILLEGAL_TRANSITION")
    )
    assert(l.advanceStep(LoadRunA, ref, StepState.Running, StepState.Failed, 2L).isRight)
    assertEquals(
      l.steps(LoadRunA, LoadTarget.S3Vectors, 10).map(_.map(_.sk)),
      Right(Vector(ref.sk))
    )
    assertEquals(
      l.recordBatchStep(LoadRunA, GraphRunId, LoadTarget.S3Vectors, 100000, Map()).left.map(_.code),
      Left("INVALID_BATCH_NUMBER")
    )
    assertEquals(
      l.recordBatchStep(
        LoadRunA,
        GraphRunId,
        LoadTarget.S3Vectors,
        1,
        Map("state" -> AttrValue.S("x"))
      ).left
        .map(_.code),
      Left("RESERVED_ATTRIBUTE")
    )
  }
}
