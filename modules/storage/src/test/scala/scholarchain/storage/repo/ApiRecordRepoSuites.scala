package scholarchain.storage.repo

import munit.FunSuite
import scholarchain.core.model.{EvidenceIndexEntry, ExecutionMode, Traced}
import scholarchain.core.validation.{ApiValidators, Validation}
import scholarchain.core.validation.ApiValidators.given
import scholarchain.storage.fixtures.SwitchTable
import scholarchain.storage.fixtures.Phase10Fixtures.*
import scholarchain.storage.fixtures.StorageFixtures.*
import scholarchain.storage.ports.*
import scholarchain.storage.testkit.{FakeKeyValueTable, InjectedFailure}

private val Denied = InjectedFailure(SwitchTable.Denied)

/** API idempotency repository (STORAGE.md section 18.3). */
class ApiIdempotencySuite extends FunSuite {

  private def repo() = {
    val t = fakeTable()
    (t, new ApiIdempotency(ops(t), 300000L))
  }

  private val rec = syncInProgress()
  private val Day = ApiIdempotency.DefaultRetentionSeconds

  test("first writer wins: a second put returns the existing record, never overwrites it") {
    val (table, r) = repo()
    assertEquals(r.put(rec, T0).map(_.value), Right(IdempotencyPut.Created(rec)))
    val other = rec.copy(requestSha256 = "1" * 64)
    assertEquals(r.put(other, T0.plusSeconds(5)).map(_.value), Right(IdempotencyPut.Existing(rec)))
    assertEquals(r.put(rec, T0.plusSeconds(5)).map(_.value), Right(IdempotencyPut.Existing(rec)))
    assertEquals(r.get(keySha, T0.plusSeconds(5)), Right(Some(rec)))
    assertEquals(table.snapshot.size, 1)
  }

  test("the raw key and caller scope are never stored; expiresAt = createdAt + retention") {
    val (table, r) = repo()
    r.put(rec, T0)
    val item = table.snapshot.head
    val text = item.toString
    assert(!text.contains(RawKey) && !text.contains(CallerScope), text)
    assertEquals(item.get(ItemKey.Pk), Some(AttrValue.S("IDEMPOTENCY#" + keySha)))
    assertEquals(item.get("expiresAt"), Some(AttrValue.N(BigDecimal(T0.getEpochSecond + Day))))
  }

  test("expiry: an expired record reads as absent and its key is taken by the next writer") {
    val (_, r) = repo()
    r.put(rec, T0)
    val expiry = T0.plusSeconds(Day)
    assertEquals(r.get(keySha, expiry.minusSeconds(1)), Right(Some(rec)))
    assertEquals(r.get(keySha, expiry), Right(None))
    val later = syncInProgress(createdAt = expiry)
    assertEquals(r.put(later, expiry).map(_.value), Right(IdempotencyPut.Created(later)))
    assertEquals(r.get(keySha, expiry), Right(Some(later)))
  }

  test("outcome update: in progress to answered, conditional; a stale prev is VERSION_CONFLICT") {
    val (_, r) = repo()
    r.put(rec, T0)
    val answered = rec.copy(httpStatus = Some(200), answerId = Some(answerIdOf(queuedJob())))
    assertEquals(
      r.markAnswered(rec, answerIdOf(queuedJob())),
      Right(IdempotencyUpdate.Applied(answered, false))
    )
    assertEquals(r.get(keySha, T0), Right(Some(answered)))
    assertEquals(
      r.markFailed(rec, 504, "WORKFLOW_TIMEOUT"),
      Right(IdempotencyUpdate.Conflict("VERSION_CONFLICT", Some(answered)))
    )
    assertEquals(
      r.markAnswered(answered, answerIdOf(queuedJob())),
      Right(IdempotencyUpdate.Conflict("NOT_IN_PROGRESS", Some(answered)))
    )
    assert(Validation.validate(r.get(keySha, T0).toOption.flatten.get).isRight)
  }

  test(
    "outcome update: failed with a status and code; an async record or a bad status is refused"
  ) {
    val (_, r) = repo()
    r.put(rec, T0)
    val failed = rec.copy(httpStatus = Some(504), errorCode = Some("WORKFLOW_TIMEOUT"))
    assertEquals(
      r.markFailed(rec, 504, "WORKFLOW_TIMEOUT"),
      Right(IdempotencyUpdate.Applied(failed, false))
    )
    assertEquals(r.markFailed(rec, 302, "X").left.map(_.code), Left("INVALID_RECORD"))
    assertEquals(r.markFailed(rec, 500, "bad code").left.map(_.code), Left("INVALID_RECORD"))
    val async = asyncIdempotency(runId(3))
    assertEquals(async.mode, ExecutionMode.Asynchronous)
    assertEquals(
      r.markAnswered(async, answerIdOf(queuedJob())),
      Right(IdempotencyUpdate.Conflict("NOT_IN_PROGRESS", Some(async)))
    )
  }

  test("an invalid record or key hash is refused before any write") {
    val (table, r) = repo()
    assertEquals(r.put(rec.copy(keySha256 = "x"), T0).left.map(_.code), Left("INVALID_RECORD"))
    assertEquals(r.get("x", T0).left.map(_.code), Left("INVALID_KEY_HASH"))
    assertEquals(table.snapshot, Vector.empty)
  }

  test(
    "failure injection: typed StoreError; a failed outcome update leaves the in-progress record"
  ) {
    val (table, r) = repo()
    table.injector.inject(FakeKeyValueTable.Ops.Put, Denied)
    assertEquals(r.put(rec, T0).left.map(_.code), Left("ACCESS_DENIED"))
    assertEquals(table.snapshot, Vector.empty)
    r.put(rec, T0)
    table.injector.inject(FakeKeyValueTable.Ops.Update, Denied)
    assertEquals(
      r.markAnswered(rec, answerIdOf(queuedJob())).left.map(_.code),
      Left("ACCESS_DENIED")
    )
    assertEquals(r.get(keySha, T0), Right(Some(rec)))
    table.injector.inject(FakeKeyValueTable.Ops.Get, Denied)
    assertEquals(r.get(keySha, T0).left.map(_.code), Left("ACCESS_DENIED"))
  }
}

/** Evidence index repository (STORAGE.md section 18.4). */
class EvidenceIndexSuite extends FunSuite {

  private def repo(t: KeyValueTable = fakeTable()) = new EvidenceIndex(ops(t), 300000L)

  private val At = "2026-09-14T18:00:20Z"

  test("one entry per evidence ID of the bundle; each valid against the bundle; lookup finds it") {
    val t = fakeTable()
    val r = repo(t)
    assertEquals(r.putBundle(answerBundle, At), Right(EvidenceIndexWrite(2, 0, 0)))
    answerBundle.items.foreach { item =>
      val e = r.lookup(item.evidenceId).toOption.flatten.get
      assertEquals(
        (e.evidenceId, e.queryId, e.bundleId),
        (item.evidenceId, queryId, answerBundle.bundleId)
      )
      assertEquals(ApiValidators.evidenceIndexAgainstBundle(e, answerBundle), Vector.empty)
      assert(Validation.validate(e).isRight)
      assertEquals(e.provenance.sourceRecordIds, Vector(answerBundle.bundleId))
    }
    assertEquals(
      t.snapshot.flatMap(_.get(ItemKey.Pk)).collect { case AttrValue.S(p) =>
        p.takeWhile(_ != ':')
      },
      Vector("EVIDENCE#ev1", "EVIDENCE#ev1")
    )
  }

  test("a rerun keeps the first writer's entries, with any recordedAt") {
    val t = fakeTable()
    val r = repo(t)
    r.putBundle(answerBundle, At)
    assertEquals(r.putBundle(answerBundle, At), Right(EvidenceIndexWrite(0, 2, 0)))
    assertEquals(
      r.putBundle(answerBundle, "2026-09-15T00:00:00Z"),
      Right(EvidenceIndexWrite(0, 2, 0))
    )
    assertEquals(
      r.lookup(answerBundle.items.head.evidenceId).map(_.map(_.recordedAt)),
      Right(Some(At))
    )
  }

  test("one evidence ID in two queries: each query keeps its own entry; lookup is deterministic") {
    val r = repo()
    r.putBundle(answerBundle, At)
    r.putBundle(otherBundle, At)
    val ev = otherBundle.items.head.evidenceId
    assertEquals(
      r.lookupInQuery(ev, queryId).map(_.map(_.bundleId)),
      Right(Some(answerBundle.bundleId))
    )
    assertEquals(
      r.lookupInQuery(ev, otherQueryId).map(_.map(_.bundleId)),
      Right(Some(otherBundle.bundleId))
    )
    val smallest = Vector(queryId, otherQueryId).min
    assertEquals(r.lookup(ev).map(_.map(_.queryId)), Right(Some(smallest)))
    val onlyFirst = answerBundle.items.last.evidenceId
    assertEquals(r.lookupInQuery(onlyFirst, otherQueryId), Right(None))
  }

  test("unknown and invalid evidence IDs") {
    val r = repo()
    assertEquals(r.lookup("ev1:" + "0" * 64), Right(None))
    assertEquals(r.lookup("ev-work-33").left.map(_.code), Left("INVALID_EVIDENCE_ID"))
    assertEquals(
      r.lookupInQuery("ev1:" + "0" * 64, "qry-1").left.map(_.code),
      Left("INVALID_QUERY_ID")
    )
  }

  test("an invalid entry (recordedAt) is refused before any write; the entry bound is enforced") {
    val t = fakeTable()
    assertEquals(
      repo(t).putBundle(answerBundle, "yesterday").left.map(_.code),
      Left("INVALID_RECORD")
    )
    assertEquals(t.snapshot, Vector.empty)
    val small = new EvidenceIndex(ops(t), 300000L, maxEntries = 1)
    assertEquals(small.putBundle(answerBundle, At).left.map(_.code), Left("RESULT_BOUND_EXCEEDED"))
  }

  test(
    "failure injection: a failure after the first entry leaves only valid entries; a rerun completes"
  ) {
    val inner = fakeTable()
    val sw = new SwitchTable(inner)
    var puts = 0
    sw.beforeOp = op => { if (op == "put") { puts += 1; if (puts == 2) sw.failing = true } }
    assertEquals(repo(sw).putBundle(answerBundle, At).left.map(_.code), Left("ACCESS_DENIED"))
    assertEquals(inner.snapshot.size, 1)
    inner.snapshot.foreach { i =>
      val e = RecordItems.decode[EvidenceIndexEntry](i).toOption.get
      assertEquals(ApiValidators.evidenceIndexAgainstBundle(e, answerBundle), Vector.empty)
    }
    sw.failing = false
    sw.beforeOp = _ => ()
    assertEquals(repo(sw).putBundle(answerBundle, At), Right(EvidenceIndexWrite(1, 1, 0)))
    val t2 = fakeTable()
    t2.injector.inject(FakeKeyValueTable.Ops.Query, Denied)
    assertEquals(
      repo(t2).lookup(answerBundle.items.head.evidenceId).left.map(_.code),
      Left("ACCESS_DENIED")
    )
  }
}

/** Execution-trace repository (STORAGE.md section 18.5). */
class ExecutionTracesSuite extends FunSuite {

  test("put once per query: the same trace Unchanged, another trace Conflict; get round trip") {
    val t = fakeTable()
    val r = new ExecutionTraces(ops(t), 300000L)
    assertEquals(r.put(trace).map(_.value), Right(IdempotentOutcome.Created))
    assertEquals(r.put(trace).map(_.value), Right(IdempotentOutcome.Unchanged))
    val other = trace.copy(cacheCounters = Traced.notApplicable)
    assert(r.put(other).map(_.value).toOption.exists(_.isInstanceOf[IdempotentOutcome.Conflict]))
    assertEquals(r.get(queryId), Right(Some(trace)))
    assertEquals(t.snapshot.head.get(ItemKey.Pk), Some(AttrValue.S("TRACE#" + queryId)))
    assertEquals(r.get(otherQueryId), Right(None))
    assertEquals(r.get("qry-1").left.map(_.code), Left("INVALID_QUERY_ID"))
  }

  test("an invalid trace (RECORDED with no values) is refused; failure injection is typed") {
    val t = fakeTable()
    val r = new ExecutionTraces(ops(t), 300000L)
    assertEquals(
      r.put(trace.copy(indexesQueried = Traced.recorded(Vector.empty))).left.map(_.code),
      Left("INVALID_RECORD")
    )
    t.injector.inject(FakeKeyValueTable.Ops.Put, Denied)
    assertEquals(r.put(trace).left.map(_.code), Left("ACCESS_DENIED"))
    assertEquals(t.snapshot, Vector.empty)
    r.put(trace)
    val item = t.snapshot.head
    t.put(item.updated(Attr.Record, AttrValue.S("{}")), None)
    assertEquals(r.get(queryId).left.map(_.code), Left("CONTENT_HASH_MISMATCH"))
  }
}
