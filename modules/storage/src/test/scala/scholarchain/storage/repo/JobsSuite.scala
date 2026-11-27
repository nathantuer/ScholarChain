package scholarchain.storage.repo

import java.time.Instant
import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

import munit.FunSuite
import scholarchain.core.model.{JobError, JobRecord, JobState}
import scholarchain.core.validation.{ApiValidators, Validation}
import scholarchain.core.validation.ApiValidators.given
import scholarchain.storage.fixtures.{SwitchTable, StorageFixtures}
import scholarchain.storage.fixtures.Phase10Fixtures.*
import scholarchain.storage.fixtures.StorageFixtures.{fakeTable, ops}
import scholarchain.storage.ports.*
import scholarchain.storage.testkit.{FakeKeyValueTable, InjectedFailure}

/** Jobs repository (STORAGE.md section 18.2; decision D10-D4). */
class JobsSuite extends FunSuite {

  private val Lease = JobSettings.Default.leaseMillis
  private val one = JobSettings.Default.copy(buckets = 1)

  private def repo(settings: JobSettings = one): (FakeKeyValueTable, Jobs) = {
    val t = fakeTable()
    (t, new Jobs(ops(t), 300000L, settings))
  }

  private def applied(w: Either[StoreError, JobWrite]): JobRecord = w match {
    case Right(JobWrite.Applied(j, _)) => j
    case other => fail(s"expected Applied, got $other")
  }

  private def stored(r: Jobs, j: JobRecord): JobRecord = r.get(j.jobId).toOption.flatten.get

  private def t(seconds: Long): Instant = T0.plusSeconds(seconds)

  private val denied = InjectedFailure(SwitchTable.Denied)

  /** Every stored job item decodes and passes the core validator. */
  private def allValid(table: FakeKeyValueTable): Unit =
    table.snapshot
      .filter(_.get("itemType").contains(AttrValue.S(Jobs.JobItemType)))
      .foreach(i => assert(RecordItems.decode[JobRecord](i).isRight, i.toString))

  test("create: conditional put, then the queue hint; a retry is Unchanged; another job Conflict") {
    val (table, r) = repo()
    val j = queuedJob()
    assertEquals(r.create(j).map(_.value), Right(IdempotentOutcome.Created))
    assertEquals(r.get(j.jobId), Right(Some(j)))
    val hints = table.snapshot.filter(_.get("itemType").contains(AttrValue.S(Jobs.QueueHintType)))
    assertEquals(hints.size, 1)
    assertEquals(hints.head.get(ItemKey.Pk), Some(AttrValue.S("JOBQ#QUEUED#00")))
    assertEquals(
      hints.head.get(ItemKey.Sk),
      Some(AttrValue.S(s"${f"${T0.toEpochMilli}%015d"}#${j.jobId}#0"))
    )
    assertEquals(r.create(j).map(_.value), Right(IdempotentOutcome.Unchanged))
    val other = queuedJob(createdAt = t(1))
    assert(r.create(other).map(_.value).toOption.exists(_.isInstanceOf[IdempotentOutcome.Conflict]))
    assertEquals(r.get(j.jobId), Right(Some(j)))
  }

  test("create refuses a job that is not new and an invalid record; get rejects a non-run ID") {
    val (table, r) = repo()
    val j = queuedJob()
    assertEquals(r.create(j.copy(version = 2)).left.map(_.code), Left("INVALID_JOB_TRANSITION"))
    assertEquals(
      r.create(j.copy(requestSha256 = "0" * 64)).left.map(_.code),
      Left("INVALID_RECORD")
    )
    assertEquals(table.snapshot, Vector.empty)
    assertEquals(r.get("job-1").left.map(_.code), Left("INVALID_JOB_ID"))
    assertEquals(r.get(j.jobId), Right(None))
  }

  test("claim: RUNNING, lease, attempts + 1, version + 1 in one conditional update") {
    val (table, r) = repo()
    val j = queuedJob()
    r.create(j)
    val c = applied(r.claim(j, "worker-a", t(5)))
    assertEquals(c.state, JobState.Running)
    assertEquals(c.attempts, 1)
    assertEquals(c.version, 2L)
    assertEquals(c.leaseOwner, Some("worker-a"))
    assertEquals(c.leaseExpiresAt, Some(t(5).plusMillis(Lease).toString))
    assertEquals(ApiValidators.jobUpdate(j, c), Vector.empty)
    assertEquals(stored(r, j), c)
    assertEquals(table.injector.calls(FakeKeyValueTable.Ops.Update), 1)
    allValid(table)
  }

  test("two claimers of one job: exactly one wins, the loser gets a typed VERSION_CONFLICT") {
    val (_, r) = repo()
    val j = queuedJob()
    r.create(j)
    val first = r.claim(j, "worker-a", t(5))
    val second = r.claim(j, "worker-b", t(5))
    val winner = applied(first)
    assertEquals(second, Right(JobWrite.Conflict("VERSION_CONFLICT", Some(winner))))
    assertEquals(stored(r, j).leaseOwner, Some("worker-a"))
    assertEquals(stored(r, j).attempts, 1)
  }

  test("eight concurrent claimers of one job: one Applied, seven conflicts, no double claim") {
    val (table, r) = repo()
    val j = queuedJob()
    r.create(j)
    val pool = Executors.newFixedThreadPool(8)
    given ExecutionContext = ExecutionContext.fromExecutor(pool)
    val start = new CountDownLatch(1)
    val results =
      try {
        val fs = (1 to 8).map { n =>
          Future { start.await(); r.claim(j, s"worker-$n", t(5)) }
        }
        start.countDown()
        Await.result(Future.sequence(fs), 30.seconds)
      } finally {
        pool.shutdown(); pool.awaitTermination(10, TimeUnit.SECONDS)
      }
    val wins = results.collect { case Right(JobWrite.Applied(c, _)) => c }
    val losses = results.collect { case Right(JobWrite.Conflict("VERSION_CONFLICT", Some(_))) => 1 }
    assertEquals(wins.size, 1)
    assertEquals(losses.size, 7)
    assertEquals(stored(r, j), wins.head)
    assertEquals(stored(r, j).attempts, 1)
    allValid(table)
  }

  test("a stale-version update is refused with the stored job; nothing is overwritten") {
    val (_, r) = repo()
    val j = queuedJob()
    r.create(j)
    val c = applied(r.claim(j, "worker-a", t(5)))
    val renewed = applied(r.renew(c, "worker-a", t(10)))
    assertEquals(renewed.version, 3L)
    assertEquals(
      r.updateStage(c, "worker-a", "plan", t(11)),
      Right(JobWrite.Conflict("VERSION_CONFLICT", Some(renewed)))
    )
    assertEquals(stored(r, j), renewed)
    val staged = applied(r.updateStage(renewed, "worker-a", "plan", t(11)))
    assertEquals(staged.stage, Some("plan"))
    assertEquals(
      r.updateStage(staged, "worker-a", "plan-x", t(12)).left.map(_.code),
      Left("INVALID_STAGE")
    )
  }

  test(
    "lease renewal by the wrong owner, or after expiry, is a typed conflict and writes nothing"
  ) {
    val (table, r) = repo()
    val j = queuedJob()
    r.create(j)
    val c = applied(r.claim(j, "worker-a", t(5)))
    val before = table.snapshot
    assertEquals(r.renew(c, "worker-b", t(6)), Right(JobWrite.Conflict("NOT_LEASE_OWNER", Some(c))))
    val late = t(5).plusMillis(Lease)
    assertEquals(r.renew(c, "worker-a", late), Right(JobWrite.Conflict("LEASE_EXPIRED", Some(c))))
    assertEquals(
      r.updateStage(c, "worker-b", "plan", t(6)),
      Right(JobWrite.Conflict("NOT_LEASE_OWNER", Some(c)))
    )
    assertEquals(r.renew(j, "worker-a", t(6)), Right(JobWrite.Conflict("NOT_RUNNING", Some(j))))
    assertEquals(table.snapshot, before)
    assertEquals(stored(r, j), c)
  }

  test("completion by the owner: SUCCEEDED with the answer, FAILED with a fixed-text error") {
    val (_, r) = repo()
    val a = queuedJob(runId(1))
    val b = queuedJob(runId(2))
    r.create(a); r.create(b)
    val ca = applied(r.claim(a, "worker-a", t(5)))
    val cb = applied(r.claim(b, "worker-a", t(5)))
    assertEquals(
      r.succeed(ca, "worker-b", answerIdOf(a), t(6)),
      Right(JobWrite.Conflict("NOT_LEASE_OWNER", Some(ca)))
    )
    val s = applied(r.succeed(ca, "worker-a", answerIdOf(a), t(6)))
    assertEquals(
      (s.state, s.answerId, s.leaseOwner),
      (JobState.Succeeded, Some(answerIdOf(a)), None)
    )
    val e = JobError("DOWNSTREAM_TIMEOUT", "A downstream dependency timed out.", true)
    val f = applied(r.fail(cb, "worker-a", e, t(6)))
    assertEquals((f.state, f.error), (JobState.Failed, Some(e)))
    assertEquals(
      r.fail(cb, "worker-a", e.copy(code = "bad code"), t(6)).left.map(_.code),
      Left("INVALID_RECORD")
    )
    assertEquals(
      r.renew(s, "worker-a", t(7)),
      Right(JobWrite.Conflict("NOT_RUNNING", Some(s)))
    )
  }

  test("recovery: an expired lease at attempts 1 and 2 goes back to QUEUED; at attempts 3 FAILED") {
    val (table, r) = repo()
    val j = queuedJob()
    r.create(j)
    var job = j
    var now = t(0)
    (1 to 3).foreach { n =>
      now = now.plusSeconds(1)
      val c = applied(r.claim(job, s"worker-$n", now))
      assertEquals(c.attempts, n)
      assertEquals(r.recover(c, now), Right(JobWrite.Conflict("LEASE_NOT_EXPIRED", Some(c))))
      now = Instant.parse(c.leaseExpiresAt.get)
      val rec = applied(r.recover(c, now))
      assertEquals(ApiValidators.jobUpdate(c, rec), Vector.empty)
      assert(Validation.validate(rec).isRight)
      if (n < 3) {
        assertEquals(rec.state, JobState.Queued)
        assertEquals(rec.attempts, n)
        assertEquals((rec.leaseOwner, rec.leaseExpiresAt, rec.stage), (None, None, None))
      } else {
        assertEquals(rec.state, JobState.Failed)
        assertEquals(rec.attempts, 3)
        assertEquals(rec.error.map(_.code), Some(JobRecord.AttemptsExhaustedCode))
        assertEquals(rec.error.map(_.retryable), Some(false))
      }
      job = rec
    }
    assertEquals(r.claim(job, "worker-4", now), Right(JobWrite.Conflict("NOT_QUEUED", Some(job))))
    allValid(table)
  }

  test("claimNext: one bounded page of the queue partition, dead hints passed over, no scan") {
    val (table, r) = repo()
    val jobs = (1 to 3).map(n => queuedJob(runId(n), t(n.toLong)))
    jobs.foreach(r.create)
    val start = JobQueueCursor(0, None)
    val q0 = table.injector.calls(FakeKeyValueTable.Ops.Query)
    val first = r.claimNext(start, 10, "worker-a", t(10))
    assertEquals(table.injector.calls(FakeKeyValueTable.Ops.Query) - q0, 1)
    val (c1, cur1) = first match {
      case Right(ClaimNext.Claimed(j, c)) => (j, c)
      case other => fail(other.toString)
    }
    assertEquals(c1.jobId, jobs(0).jobId)
    // From the start again: the first hint is dead (its job is RUNNING) and is passed over.
    val again = r.claimNext(start, 10, "worker-b", t(10))
    assertEquals(
      again.map { case ClaimNext.Claimed(j, _) => j.jobId; case x => x.toString },
      Right(jobs(1).jobId)
    )
    // From the cursor, one hint per page: jobs(1) is now RUNNING, so its hint is dead.
    val cur2 = r.claimNext(cur1, 1, "worker-c", t(10)) match {
      case Right(ClaimNext.NoClaim(c, more)) =>
        assert(more)
        assert(c.afterSk.exists(_.contains(jobs(1).jobId)), c.toString)
        c
      case other => fail(other.toString)
    }
    r.claimNext(cur2, 1, "worker-c", t(10)) match {
      case Right(ClaimNext.Claimed(x, _)) => assertEquals(x.jobId, jobs(2).jobId)
      case other => fail(other.toString)
    }
    val done = r.claimNext(start, 10, "worker-d", t(10))
    assert(done.toOption.exists(_.isInstanceOf[ClaimNext.NoClaim]), done.toString)
    assertEquals(table.injector.calls("scan"), 0)
  }

  test("claimNext and recoverExpired validate the page limit (1..1000) and the bucket") {
    val (_, r) = repo(JobSettings.Default)
    Vector(0, 1001).foreach { n =>
      assertEquals(
        r.claimNext(JobQueueCursor(0, None), n, "w", T0).left.map(_.code),
        Left("INVALID_LIMIT")
      )
      assertEquals(
        r.recoverExpired(JobQueueCursor(0, None), n, T0).left.map(_.code),
        Left("INVALID_LIMIT")
      )
    }
    assertEquals(
      r.claimNext(JobQueueCursor(4, None), 1, "w", T0).left.map(_.code),
      Left("INVALID_BUCKET")
    )
    assertEquals(
      JobSettings.validated(JobSettings.Default.copy(buckets = 0)).left.map(_.code),
      Left("INVALID_SETTINGS")
    )
  }

  test("jobs spread over buckets by job ID; each bucket is its own queue partition") {
    val (table, r) = repo(JobSettings.Default)
    val jobs = (1 to 12).map(n => queuedJob(runId(n)))
    jobs.foreach(r.create)
    val pks = table.snapshot
      .filter(_.get("itemType").contains(AttrValue.S(Jobs.QueueHintType)))
      .flatMap(_.get(ItemKey.Pk))
      .collect { case AttrValue.S(p) => p }
    assertEquals(pks.toSet, jobs.map(j => r.queuePk(r.bucketOf(j.jobId))).toSet)
    assert(pks.toSet.size > 1, pks.toString)
    val claimed = (0 until 4).flatMap { b =>
      Iterator
        .iterate(r.claimNext(JobQueueCursor(b, None), 1000, "w", t(1))) {
          case Right(ClaimNext.Claimed(_, c)) => r.claimNext(c, 1000, "w", t(1))
          case other => other
        }
        .takeWhile(_.toOption.exists(_.isInstanceOf[ClaimNext.Claimed]))
        .collect { case Right(ClaimNext.Claimed(j, _)) => j.jobId }
        .toVector
    }
    assertEquals(claimed.sorted, jobs.map(_.jobId).sorted)
  }

  test("recoverExpired: expired leases recovered in expiry order; stops at an unexpired lease") {
    val (_, r) = repo()
    val a = queuedJob(runId(1))
    val b = queuedJob(runId(2))
    r.create(a); r.create(b)
    val ca = applied(r.claim(a, "worker-a", t(1)))
    val cb = applied(r.claim(b, "worker-b", t(30)))
    val at = Instant.parse(ca.leaseExpiresAt.get)
    val page = r.recoverExpired(JobQueueCursor(0, None), 10, at).toOption.get
    assertEquals(page.changed.map(j => (j.jobId, j.state)), Vector(a.jobId -> JobState.Queued))
    assertEquals(page.morePages, false)
    assertEquals(stored(r, b), cb)
    // The cursor is not past the unexpired hint: a later pass from it recovers b.
    val later = Instant.parse(cb.leaseExpiresAt.get)
    val page2 = r.recoverExpired(page.cursor, 10, later).toOption.get
    assertEquals(page2.changed.map(_.jobId), Vector(b.jobId))
    // A renewed lease leaves a dead hint: nothing is recovered from it.
    val c2 = applied(r.claim(stored(r, a), "worker-c", later))
    val renewed = applied(r.renew(c2, "worker-c", later.plusSeconds(1)))
    val mid = Instant.parse(c2.leaseExpiresAt.get)
    val page3 = r.recoverExpired(page2.cursor, 10, mid).toOption.get
    assertEquals(page3.changed, Vector.empty)
    assertEquals(stored(r, a), renewed)
  }

  test(
    "a recovered job without its queue hint (the S10-1 write order) is completed by the sweep"
  ) {
    // S10-1R: `recover` now writes the queue hint before the job, so this state can no longer be
    // produced by `recover`. It is built here directly (the job item of a completed recovery on a
    // sibling table, copied over the RUNNING job) so that tables written by the S10-1 order stay
    // repaired by the sweep.
    val inner = fakeTable()
    val r = new Jobs(ops(inner), 300000L, one)
    val j = queuedJob()
    r.create(j)
    val c = applied(r.claim(j, "worker-a", t(1)))
    val at = Instant.parse(c.leaseExpiresAt.get)
    val sibling = fakeTable()
    val rs = new Jobs(ops(sibling), 300000L, one)
    rs.create(j)
    assertEquals(applied(rs.claim(j, "worker-a", t(1))), c)
    applied(rs.recover(c, at))
    val jobItem =
      sibling.snapshot.find(_.get("itemType").contains(AttrValue.S(Jobs.JobItemType))).get
    inner.put(jobItem, None)
    val queued = stored(r, j)
    assertEquals(queued.state, JobState.Queued)
    assert(Validation.validate(queued).isRight)
    // No live queue hint for the recovered job yet: claimNext finds nothing ...
    assert(
      r.claimNext(JobQueueCursor(0, None), 10, "worker-b", at)
        .toOption
        .exists(_.isInstanceOf[ClaimNext.NoClaim])
    )
    // ... the lease sweep puts it again, then the job is claimable.
    assertEquals(
      r.recoverExpired(JobQueueCursor(0, None), 10, at).map(_.changed),
      Right(Vector.empty)
    )
    val claimed = r.claimNext(JobQueueCursor(0, None), 10, "worker-b", at)
    assertEquals(claimed.map { case ClaimNext.Claimed(x, _) => x.attempts; case _ => -1 }, Right(2))
  }

  test("failure injection: a failed claim write is a typed StoreError and leaves the job QUEUED") {
    val (table, r) = repo()
    val j = queuedJob()
    r.create(j)
    table.injector.inject(FakeKeyValueTable.Ops.Update, denied)
    assertEquals(r.claim(j, "worker-a", t(1)).left.map(_.code), Left("ACCESS_DENIED"))
    assertEquals(stored(r, j), j)
    allValid(table)
    table.injector.inject(FakeKeyValueTable.Ops.Query, denied)
    assertEquals(
      r.claimNext(JobQueueCursor(0, None), 10, "w", t(1)).left.map(_.code),
      Left("ACCESS_DENIED")
    )
    table.injector.inject(FakeKeyValueTable.Ops.Get, denied)
    assertEquals(r.get(j.jobId).left.map(_.code), Left("ACCESS_DENIED"))
    table.injector.inject(FakeKeyValueTable.Ops.Put, denied)
    assertEquals(r.create(queuedJob(runId(9))).left.map(_.code), Left("ACCESS_DENIED"))
    assertEquals(r.get(runId(9)), Right(None))
  }

  test("failure injection: an ambiguous 500 that applied the claim counts as Applied (read-back)") {
    val (table, r) = repo()
    val j = queuedJob()
    r.create(j)
    table.injector.inject(FakeKeyValueTable.Ops.Update, StorageFixtures.appliedServerError)
    r.claim(j, "worker-a", t(1)) match {
      case Right(JobWrite.Applied(c, ambiguous)) =>
        assert(ambiguous)
        assertEquals(stored(r, j), c)
      case other => fail(other.toString)
    }
  }

  test("a corrupted job item is CONTENT_HASH_MISMATCH on read, never decoded") {
    val (table, r) = repo()
    val j = queuedJob()
    r.create(j)
    val item = table.snapshot.find(_.get("itemType").contains(AttrValue.S(Jobs.JobItemType))).get
    table.put(item.updated(Attr.Record, AttrValue.S("{}")), None)
    assertEquals(r.get(j.jobId).left.map(_.code), Left("CONTENT_HASH_MISMATCH"))
  }

  // -----------------------------------------------------------------------------------------------
  // S10-1R: write order (review MAJ-3) and cursor policy (review MIN-6).
  // -----------------------------------------------------------------------------------------------

  private def queueHints(table: FakeKeyValueTable): Vector[Item] =
    table.snapshot.filter(_.get("itemType").contains(AttrValue.S(Jobs.QueueHintType)))

  private def jobItems(table: FakeKeyValueTable): Vector[Item] =
    table.snapshot.filter(_.get("itemType").contains(AttrValue.S(Jobs.JobItemType)))

  /** Claim steps until a claim or `maxSteps`; the claimed job and the pass. */
  private def claimUntil(
      r: Jobs,
      pass: ClaimPass,
      now: Instant,
      maxSteps: Int = 20
  ): (Option[JobRecord], ClaimPass) =
    Iterator
      .iterate((Option.empty[JobRecord], pass)) { (_, p) =>
        r.claimStep(p, 10, "worker-z", now).toOption.get
      }
      .drop(1)
      .take(maxSteps)
      .find(_._1.isDefined)
      .getOrElse((None, pass))

  /** Recovery steps until one pass completes; the jobs changed and the pass. */
  private def recoverPass(
      r: Jobs,
      pass: RecoveryPass,
      now: Instant
  ): (Vector[JobRecord], RecoveryPass) = {
    var p = pass
    var changed = Vector.empty[JobRecord]
    val target = pass.completedPasses + 1
    var steps = 0
    while (p.completedPasses < target && steps < 100) {
      val (c, next) = r.recoveryStep(p, 10, now).toOption.get
      changed ++= c; p = next; steps += 1
    }
    assertEquals(p.completedPasses, target)
    (changed, p)
  }

  test("create writes the queue hint first, then the job (MAJ-3 write order)") {
    val inner = fakeTable()
    val sw = new SwitchTable(inner)
    val r = new Jobs(ops(sw), 300000L, one)
    val seen = scala.collection.mutable.ArrayBuffer.empty[String]
    sw.beforeOp = op => seen += op
    val j = queuedJob()
    assertEquals(r.create(j).map(_.value), Right(IdempotentOutcome.Created))
    // put (hint), put (conditional job put); no read is needed on a fresh key.
    assertEquals(seen.toVector, Vector("put", "put"))
    assertEquals(queueHints(inner).size, 1)
    assertEquals(jobItems(inner).size, 1)
  }

  test("create: the hint write fails: nothing is written, and the retry creates a claimable job") {
    val (table, r) = repo()
    val j = queuedJob()
    table.injector.inject(FakeKeyValueTable.Ops.Put, denied)
    assertEquals(r.create(j).left.map(_.code), Left("ACCESS_DENIED"))
    assertEquals(table.snapshot, Vector.empty)
    assertEquals(r.get(j.jobId), Right(None))
    assertEquals(r.create(j).map(_.value), Right(IdempotentOutcome.Created))
    val (claimed, _) = claimUntil(r, ClaimPass.start(0), t(5))
    assertEquals(claimed.map(_.jobId), Some(j.jobId))
  }

  test(
    "create: the job put fails after the hint: the dead hint is passed over; the retry is claimable"
  ) {
    val j = queuedJob()
    // The first put (the hint) succeeds, the second (the job) fails.
    val inner = fakeTable()
    val sw = new SwitchTable(inner)
    val rs = new Jobs(ops(sw), 300000L, one)
    var puts = 0
    sw.beforeOp = op => if (op == "put") { puts += 1; if (puts == 2) sw.failing = true }
    assertEquals(rs.create(j).left.map(_.code), Left("ACCESS_DENIED"))
    sw.failing = false
    sw.beforeOp = _ => ()
    assertEquals(queueHints(inner).size, 1)
    assertEquals(jobItems(inner), Vector.empty)
    // The dead hint (its job is absent) is passed over, no error.
    assertEquals(
      rs.claimNext(JobQueueCursor(0, None), 10, "worker-a", t(5)).map {
        case ClaimNext.NoClaim(_, more) => more
        case other => fail(other.toString)
      },
      Right(false)
    )
    assertEquals(rs.create(j).map(_.value), Right(IdempotentOutcome.Created))
    assertEquals(queueHints(inner).size, 1)
    val (claimed, _) = claimUntil(rs, ClaimPass.start(0), t(5))
    assertEquals(claimed.map(_.jobId), Some(j.jobId))
  }

  test(
    "create: a crash between the writes never strands a QUEUED job, even behind a worker's cursor"
  ) {
    val inner = fakeTable()
    val sw = new SwitchTable(inner)
    val r = new Jobs(ops(sw), 300000L, one)
    val early = queuedJob(runId(1), t(1))
    val late = queuedJob(runId(2), t(2))
    r.create(early)
    // Crash after the hint of `late`: the process stops, so no later write happens.
    var puts = 0
    sw.beforeOp = op => if (op == "put") { puts += 1; if (puts == 2) sw.failing = true }
    assert(r.create(late).isLeft)
    sw.failing = false
    sw.beforeOp = _ => ()
    assertEquals(jobItems(inner).size, 1)
    // A worker passes over both hints: it claims `early` and skips the dead hint of `late`.
    val (c1, p1) = claimUntil(r, ClaimPass.start(0), t(5))
    assertEquals(c1.map(_.jobId), Some(early.jobId))
    val (none, p2) = r.claimStep(p1, 10, "worker-z", t(5)).toOption.get
    assertEquals(none, None)
    assertEquals(p2.completedPasses, 1L)
    // The client retries; the job's hint key lies behind where that pass read. The next pass
    // finds it: at most one more pass.
    assertEquals(r.create(late).map(_.value), Right(IdempotentOutcome.Created))
    val (c2, p3) = claimUntil(r, p2, t(6))
    assertEquals(c2.map(_.jobId), Some(late.jobId))
    assertEquals(p3.completedPasses, 1L)
  }

  test("claim: a crash after the lease hint leaves the job QUEUED and claimable by the next pass") {
    val inner = fakeTable()
    val sw = new SwitchTable(inner)
    val r = new Jobs(ops(sw), 300000L, one)
    val j = queuedJob()
    r.create(j)
    sw.beforeOp = op => if (op == "update") sw.failing = true
    assert(r.claim(j, "worker-a", t(1)).isLeft)
    sw.failing = false
    sw.beforeOp = _ => ()
    assertEquals(stored(r, j), j)
    // The dead lease hint is passed over by recovery (its job is QUEUED with other attempts).
    val (changed, _) = recoverPass(r, RecoveryPass.start(0), t(1).plusMillis(Lease))
    assertEquals(changed, Vector.empty)
    val (claimed, _) = claimUntil(r, ClaimPass.start(0), t(2))
    assertEquals(claimed.map(c => (c.jobId, c.attempts)), Some((j.jobId, 1)))
  }

  test("renew: a crash after the new lease hint keeps the old lease hint live for recovery") {
    val inner = fakeTable()
    val sw = new SwitchTable(inner)
    val r = new Jobs(ops(sw), 300000L, one)
    val j = queuedJob()
    r.create(j)
    val c = applied(r.claim(j, "worker-a", t(1)))
    sw.beforeOp = op => if (op == "update") sw.failing = true
    assert(r.renew(c, "worker-a", t(2)).isLeft)
    sw.failing = false
    sw.beforeOp = _ => ()
    assertEquals(stored(r, j), c)
    val (changed, _) =
      recoverPass(r, RecoveryPass.start(0), Instant.parse(c.leaseExpiresAt.get))
    assertEquals(changed.map(x => (x.jobId, x.state)), Vector(j.jobId -> JobState.Queued))
  }

  test("recover: the queue-hint write fails: the job stays RUNNING and the next pass recovers it") {
    val (table, r) = repo()
    val j = queuedJob()
    r.create(j)
    val c = applied(r.claim(j, "worker-a", t(1)))
    val at = Instant.parse(c.leaseExpiresAt.get)
    val updates = table.injector.calls(FakeKeyValueTable.Ops.Update)
    table.injector.inject(FakeKeyValueTable.Ops.Put, denied)
    assertEquals(
      r.recoveryStep(RecoveryPass.start(0), 10, at).left.map(_.code),
      Left("ACCESS_DENIED")
    )
    assertEquals(table.injector.calls(FakeKeyValueTable.Ops.Update), updates)
    assertEquals(stored(r, j), c)
    val (changed, _) = recoverPass(r, RecoveryPass.start(0), at)
    assertEquals(changed.map(_.state), Vector(JobState.Queued))
    val (claimed, _) = claimUntil(r, ClaimPass.start(0), at)
    assertEquals(claimed.map(_.attempts), Some(2))
  }

  test(
    "recover: a crash after the queue hint, before the job update: the dead hint is passed over"
  ) {
    val inner = fakeTable()
    val sw = new SwitchTable(inner)
    val r = new Jobs(ops(sw), 300000L, one)
    val j = queuedJob()
    r.create(j)
    val c = applied(r.claim(j, "worker-a", t(1)))
    val at = Instant.parse(c.leaseExpiresAt.get)
    sw.beforeOp = op => if (op == "update") sw.failing = true
    assert(r.recover(c, at).isLeft)
    sw.failing = false
    sw.beforeOp = _ => ()
    assertEquals(stored(r, j), c)
    assertEquals(queueHints(inner).size, 2)
    // Neither queue hint is live while the job is RUNNING.
    val (none, _) = claimUntil(r, ClaimPass.start(0), at)
    assertEquals(none, None)
    // The lease hint is still live: the next recovery pass recovers the job, then it is claimable.
    val (changed, _) = recoverPass(r, RecoveryPass.start(0), at)
    assertEquals(changed.map(_.state), Vector(JobState.Queued))
    val (claimed, _) = claimUntil(r, ClaimPass.start(0), at)
    assertEquals(claimed.map(_.attempts), Some(2))
  }

  test(
    "claim passes restart at the beginning: a late hint behind the cursor is claimed next pass"
  ) {
    val (_, r) = repo()
    val b1 = queuedJob(runId(1), t(10))
    val b2 = queuedJob(runId(2), t(20))
    r.create(b1); r.create(b2)
    val (c1, p1) = claimUntil(r, ClaimPass.start(0), t(30))
    assertEquals(c1.map(_.jobId), Some(b1.jobId))
    // A job written with a skewed (earlier) clock: its hint sorts before the cursor.
    val late = queuedJob(runId(3), t(5))
    r.create(late)
    val (c2, p2) = claimUntil(r, p1, t(30))
    assertEquals(c2.map(_.jobId), Some(b2.jobId))
    assertEquals(p2.completedPasses, 0L)
    val (c3, p3) = claimUntil(r, p2, t(30))
    assertEquals(c3.map(_.jobId), Some(late.jobId))
    assertEquals(p3.completedPasses, 1L)
    // An error leaves the caller's pass unchanged (retry from the same cursor).
    assertEquals(
      r.claimStep(p3.copy(cursor = p3.cursor.copy(bucket = 7)), 10, "w", t(30)).left.map(_.code),
      Left("INVALID_BUCKET")
    )
  }

  test("recovery passes start at the low water minus the allowance: old dead hints are not read") {
    val (table, r) = repo()
    // Twenty jobs claimed and finished long ago: twenty dead lease hints near t(60).
    (1 to 20).foreach { n =>
      val j = queuedJob(runId(100 + n))
      r.create(j)
      val c = applied(r.claim(j, "worker-a", t(1)))
      applied(r.succeed(c, "worker-a", answerIdOf(j), t(2)))
    }
    val r1 = t(10000)
    val (none, p1) = recoverPass(r, RecoveryPass.start(0), r1)
    assertEquals(none, Vector.empty)
    assertEquals(p1.lowWater, Some(r1))
    assertEquals(
      p1.cursor.afterSk,
      Some(f"${r1.toEpochMilli - JobSettings.DefaultSkewAllowanceMillis}%015d")
    )
    // A claimer whose clock is 100 s behind writes a lease hint below the low water.
    val a = queuedJob(runId(1), t(9000))
    r.create(a)
    val ca = applied(r.claim(a, "worker-skewed", r1.minusSeconds(100)))
    assert(Instant.parse(ca.leaseExpiresAt.get).isBefore(r1))
    val gets = table.injector.calls(FakeKeyValueTable.Ops.Get)
    val (changed, p2) = recoverPass(r, p1, r1.plusSeconds(10))
    assertEquals(changed.map(_.jobId), Vector(a.jobId))
    // Only the one hint in the window was read: the twenty dead hints lie below the floor.
    assertEquals(table.injector.calls(FakeKeyValueTable.Ops.Get) - gets, 1)
    assertEquals(p2.completedPasses, 2L)
  }

  test(
    "recovery: skew beyond half the allowance is missed by the floor, found from the beginning"
  ) {
    val (_, r) = repo()
    val r1 = t(10000)
    val (_, p1) = recoverPass(r, RecoveryPass.start(0), r1)
    val a = queuedJob(runId(1), t(9000))
    r.create(a)
    // 400 s behind: the lease hint (expiry r1 - 340 s) lies below the floor r1 - 300 s.
    applied(r.claim(a, "worker-skewed", r1.minusSeconds(400)))
    val (missed, _) = recoverPass(r, p1, r1.plusSeconds(10))
    assertEquals(missed, Vector.empty)
    val (found, _) = recoverPass(r, RecoveryPass.start(0, useFloor = false), r1.plusSeconds(10))
    assertEquals(found.map(_.jobId), Vector(a.jobId))
  }

  test("job settings validate the skew allowance (1 s..1 h)") {
    Vector(999L, 3600001L).foreach(ms =>
      assertEquals(
        JobSettings.validated(JobSettings.Default.copy(skewAllowanceMillis = ms)).left.map(_.code),
        Left("INVALID_SETTINGS")
      )
    )
    assert(JobSettings.validated(JobSettings.Default.copy(skewAllowanceMillis = 1000L)).isRight)
    assertEquals(JobSettings.Default.skewAllowanceMillis, 300000L)
  }
}
