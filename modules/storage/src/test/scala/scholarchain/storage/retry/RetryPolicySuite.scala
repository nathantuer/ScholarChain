package scholarchain.storage.retry

import munit.FunSuite
import scholarchain.storage.ports.StoreError

/** STORAGE.md section 7: every error class, delay bounds, total bound, no real sleeping. */
class RetryPolicySuite extends FunSuite {

  /** A fake clock that the fake sleeper advances: nothing ever waits. */
  final class FakeTime {
    var now = 0L
    var sleeps = Vector.empty[Long]
    val sleeper: Sleeper = (ms: Long) => { sleeps :+= ms; now += ms }
    val clock: MonotonicClock = () => now
  }

  private def err(c: ErrorClass) = StoreError(c, c.wire, "x")

  /** Fails with `errors` in order, then succeeds with the attempt number. */
  private def script(errors: StoreError*): (Int => Either[StoreError, Int], () => Int) = {
    var calls = 0
    val op = (attempt: Int) => {
      calls += 1
      if (attempt <= errors.size) Left(errors(attempt - 1)) else Right(attempt)
    }
    (op, () => calls)
  }

  private val policy = RetryPolicy(5, 100L, 20000L, 120000L)

  test("delay caps: 0, 100, 200, 400, 800 ms, capped at maxDelay") {
    assertEquals((1 to 5).map(policy.delayCap).toVector, Vector(0L, 100L, 200L, 400L, 800L))
    assertEquals(RetryPolicy(20, 100L, 1000L, 600000L).delayCap(10), 1000L)
    assertEquals(RetryPolicy(20, 5000L, 60000L, 600000L).delayCap(60), 60000L)
  }

  test("transient classes are retried and the upper-bound jitter sleeps exactly the caps") {
    Vector(
      ErrorClass.Throttling,
      ErrorClass.ServerError,
      ErrorClass.Timeout,
      ErrorClass.PartialBatch
    ).foreach { c =>
      val t = new FakeTime
      val (op, calls) = script(err(c), err(c), err(c))
      assertEquals(policy.run(t.sleeper, t.clock, Jitter.upper)(op), Right(4), c.wire)
      assertEquals(calls(), 4)
      assertEquals(t.sleeps, Vector(100L, 200L, 400L), c.wire)
    }
  }

  test("attempts exhausted after maxAttempts; no sleep after the last attempt") {
    val t = new FakeTime
    val e = err(ErrorClass.Throttling)
    val (op, calls) = script(Vector.fill(10)(e)*)
    assertEquals(
      policy.run(t.sleeper, t.clock, Jitter.upper)(op),
      Left(RetryFailure(e, 5, RetryStop.AttemptsExhausted))
    )
    assertEquals(calls(), 5)
    assertEquals(t.sleeps, Vector(100L, 200L, 400L, 800L))
  }

  test("409 conditional race and Neptune transient load statuses: at most 3 attempts in all") {
    Vector(ErrorClass.ConditionalWriteRaced, ErrorClass.NeptuneLoadTransient).foreach { c =>
      val t = new FakeTime
      val e = err(c)
      val (op, calls) = script(Vector.fill(10)(e)*)
      assertEquals(
        policy.run(t.sleeper, t.clock, Jitter.zero)(op),
        Left(RetryFailure(e, 3, RetryStop.AttemptsExhausted))
      )
      assertEquals(calls(), 3)
      assertEquals(policy.attemptsFor(c), 3)
    }
    assertEquals(
      RetryPolicy(2, 100L, 20000L, 120000L).attemptsFor(ErrorClass.ConditionalWriteRaced),
      2
    )
  }

  test("non-retryable classes stop at the first attempt without sleeping") {
    val nonRetryable = Vector(
      ErrorClass.NeptuneLoadAmbiguous,
      ErrorClass.ConditionalCheckFailed,
      ErrorClass.Validation,
      ErrorClass.QueryBound,
      ErrorClass.Authorization,
      ErrorClass.MissingResource,
      ErrorClass.Quota,
      ErrorClass.SizeLimit
    )
    assertEquals(ErrorClass.values.toVector.filterNot(_.retryable), nonRetryable)
    nonRetryable.foreach { c =>
      val t = new FakeTime
      val e = err(c)
      val (op, calls) = script(e)
      assertEquals(
        policy.run(t.sleeper, t.clock, Jitter.upper)(op),
        Left(RetryFailure(e, 1, RetryStop.NotRetryable))
      )
      assertEquals(calls(), 1)
      assertEquals(t.sleeps, Vector.empty)
    }
  }

  test("a non-retryable error after a retryable one stops there") {
    val t = new FakeTime
    val v = err(ErrorClass.ConditionalCheckFailed)
    val (op, _) = script(err(ErrorClass.Throttling), v)
    assertEquals(
      policy.run(t.sleeper, t.clock, Jitter.upper)(op),
      Left(RetryFailure(v, 2, RetryStop.NotRetryable))
    )
  }

  test("total bound: stops before a sleep that would pass it") {
    val t = new FakeTime
    val e = err(ErrorClass.ServerError)
    val (op, calls) = script(Vector.fill(10)(e)*)
    val tight = RetryPolicy(10, 1000L, 60000L, 2500L)
    // sleeps 1000 (t=1000), then 2000 would reach 3000 > 2500
    assertEquals(
      tight.run(t.sleeper, t.clock, Jitter.upper)(op),
      Left(RetryFailure(e, 2, RetryStop.TotalBoundReached))
    )
    assertEquals(calls(), 2)
    assertEquals(t.sleeps, Vector(1000L))
  }

  test("the total bound counts time spent in the operation itself") {
    val t = new FakeTime
    val e = err(ErrorClass.Timeout)
    val op = (_: Int) => { t.now += 1500L; Left(e) }
    val r = RetryPolicy(10, 100L, 1000L, 2000L).run[Int](t.sleeper, t.clock, Jitter.upper)(op)
    // attempt 1 ends at 1500; 1500 + 100 <= 2000: sleep; attempt 2 ends at 3100 > bound
    assertEquals(r, Left(RetryFailure(e, 2, RetryStop.TotalBoundReached)))
  }

  test("seeded jitter: within [0, cap], and the same seed gives the same delays") {
    def delays(seed: Long): Vector[Long] = {
      val t = new FakeTime
      val (op, _) = script(Vector.fill(4)(err(ErrorClass.Throttling))*)
      policy.run(t.sleeper, t.clock, Jitter.seeded(seed))(op)
      t.sleeps
    }
    val a = delays(42L)
    assertEquals(a, delays(42L))
    assertEquals(a.size, 4)
    a.zip(Vector(100L, 200L, 400L, 800L))
      .foreach((d, cap) => assert(d >= 0L && d <= cap, s"$d > $cap"))
    val draws = Jitter.seeded(7L)
    val sample = (1 to 1000).map(_ => draws.uniform(3L)).toSet
    assertEquals(sample, Set(0L, 1L, 2L, 3L))
    assertEquals(Jitter.seeded(1L).uniform(0L), 0L)
    assertEquals(Jitter.zero.uniform(500L), 0L)
  }

  test("an immediate success makes one call and never sleeps") {
    val t = new FakeTime
    val (op, calls) = script()
    assertEquals(policy.run(t.sleeper, t.clock, Jitter.upper)(op), Right(1))
    assertEquals((calls(), t.sleeps), (1, Vector.empty))
  }

  test("defaults and validation of every bound") {
    assertEquals(RetryPolicy.Default, RetryPolicy(5, 100L, 20000L, 120000L))
    assertEquals(RetryPolicy.DynamoDbDefault, RetryPolicy(5, 50L, 20000L, 60000L))
    assertEquals(RetryPolicy.validate(RetryPolicy.Default), Vector.empty)
    assertEquals(RetryPolicy.validate(RetryPolicy.DynamoDbDefault), Vector.empty)
    assertEquals(
      RetryPolicy.validate(RetryPolicy(0, 9L, 999L, 999L)),
      Vector(
        "maxAttempts 0 is outside 1..20",
        "baseDelayMillis 9 is outside 10..5000",
        "maxDelayMillis 999 is outside 1000..60000",
        "totalBoundMillis 999 is outside 1000..600000"
      )
    )
    assertEquals(
      RetryPolicy.validate(RetryPolicy(21, 5000L, 2000L, 600001L)),
      Vector(
        "maxAttempts 21 is outside 1..20",
        "maxDelayMillis 2000 is below baseDelayMillis 5000",
        "totalBoundMillis 600001 is outside 1000..600000"
      )
    )
  }

  test("error class wire values and the real sleeper and clock exist without being used to wait") {
    assertEquals(ErrorClass.Throttling.wire, "THROTTLING")
    assertEquals(
      RetryStop.values.toVector.map(_.wire),
      Vector("NOT_RETRYABLE", "RETRIES_EXHAUSTED", "TOTAL_BOUND_REACHED")
    )
    Sleeper.real.sleep(0L)
    assert(MonotonicClock.system.nowMillis() >= 0L)
  }

  test("NIT-1 (S8-1): toStoreError sanitises the original code in its message") {
    val f = RetryFailure(
      StoreError(ErrorClass.Throttling, "Slow Down<x>", "throttled", Some(503)),
      3,
      RetryStop.AttemptsExhausted
    )
    val e = Retrier.toStoreError(f)
    assertEquals(e.message, "SlowDownx after 3 attempt(s): throttled")
  }
}
