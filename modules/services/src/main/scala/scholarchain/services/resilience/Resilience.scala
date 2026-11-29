package scholarchain.services.resilience

import java.time.Instant
import java.util.concurrent.{
  Callable,
  ExecutionException,
  Future,
  RejectedExecutionException,
  SynchronousQueue,
  ThreadFactory,
  ThreadPoolExecutor,
  TimeUnit,
  TimeoutException
}
import java.util.concurrent.atomic.AtomicInteger

import scala.collection.mutable

import scholarchain.storage.ports.StoreError

/**
 * A consecutive-failure circuit breaker (SERVICES.md section 4). `Closed`: calls pass; after
 * `failureThreshold` consecutive downstream failures it opens. `Open`: calls are refused (HTTP 503)
 * until `openMillis` have passed. Then one trial call is admitted (half open): success closes it,
 * failure opens it again. Thread-safe.
 */
final class CircuitBreaker(failureThreshold: Int, openMillis: Long, now: () => Instant) {
  require(failureThreshold >= 1, "failureThreshold must be at least 1")
  require(openMillis >= 1L, "openMillis must be at least 1")

  private var failures = 0
  private var openedAt: Option[Instant] = None
  private var trialInFlight = false
  private var opened = 0L

  /** How many times the breaker has opened since the process started (for `/metrics`). */
  def openedTotal: Long = synchronized(opened)

  /** True when a call may proceed now (in half open, only one trial at a time). */
  def allow(): Boolean = synchronized {
    openedAt match {
      case None => true
      case Some(t) =>
        if (!now().isBefore(t.plusMillis(openMillis)) && !trialInFlight) {
          trialInFlight = true
          true
        } else false
    }
  }

  def recordSuccess(): Unit = synchronized {
    failures = 0
    openedAt = None
    trialInFlight = false
  }

  def recordFailure(): Unit = synchronized {
    failures += 1
    if (trialInFlight || failures >= failureThreshold) {
      if (openedAt.isEmpty || trialInFlight) opened += 1
      openedAt = Some(now())
    }
    trialInFlight = false
  }

  /** Releases an admitted call that never reached the dependency (for example saturation). */
  def release(): Unit = synchronized { trialInFlight = false }

  /** True when the breaker is closed. */
  def isClosed: Boolean = synchronized(openedAt.isEmpty)

  /**
   * Readiness (`/readyz`, review SWO-2 MINOR-1, H13-14): true when the breaker is closed, or when
   * it is open and its open window has elapsed (half open: the next call would be admitted as the
   * trial). Side-effect free: it admits no trial and changes no state, so a readiness probe never
   * consumes the half-open trial, and readiness no longer stays latched false on a service that
   * receives no traffic after the window (the previous `isClosed` latch).
   */
  def readyNow: Boolean = synchronized {
    openedAt match {
      case None => true
      case Some(t) => !now().isBefore(t.plusMillis(openMillis))
    }
  }
}

/**
 * A per-key token bucket (HTTP 429 `RATE_LIMITED`): `burst` tokens, refilled at
 * `requestsPerSecond`. Keys are the configured API key IDs (only authenticated callers are
 * limited), so the number of buckets is bounded by the configuration.
 */
final class RateLimiter(requestsPerSecond: Double, burst: Int, now: () => Instant) {
  require(requestsPerSecond > 0.0, "requestsPerSecond must be positive")
  require(burst >= 1, "burst must be at least 1")

  private final class Bucket(var tokens: Double, var at: Long)
  private val buckets = mutable.Map.empty[String, Bucket]

  def tryAcquire(key: String): Boolean = synchronized {
    val t = now().toEpochMilli
    val b = buckets.getOrElseUpdate(key, new Bucket(burst.toDouble, t))
    val elapsed = math.max(0L, t - b.at)
    b.tokens = math.min(burst.toDouble, b.tokens + elapsed * requestsPerSecond / 1000.0)
    b.at = t
    if (b.tokens >= 1.0) { b.tokens -= 1.0; true }
    else false
  }
}

/** Outcome of [[BoundedExecutor.run]]. */
enum Bounded[+A] {
  case Done(value: A)

  /** Every worker thread is busy (HTTP 429 `SERVICE_SATURATED`). */
  case Saturated

  /** The task did not finish within the deadline; it was interrupted (HTTP 504). */
  case TimedOut

  /** The task threw. */
  case Crashed(error: Throwable)
}

/**
 * A fixed pool of `threads` daemon threads with no queue: a task runs only when a thread is free,
 * otherwise it is refused at once ([[Bounded.Saturated]]). [[run]] waits for the task at most
 * `timeoutMillis` and interrupts it after that.
 */
final class BoundedExecutor(name: String, threads: Int) {
  require(threads >= 1, "threads must be at least 1")

  private val counter = new AtomicInteger(0)
  private val factory: ThreadFactory = r => {
    val t = new Thread(r, s"$name-${counter.incrementAndGet()}")
    t.setDaemon(true)
    t
  }
  private val pool = new ThreadPoolExecutor(
    threads,
    threads,
    60L,
    TimeUnit.SECONDS,
    new SynchronousQueue[Runnable](),
    factory,
    new ThreadPoolExecutor.AbortPolicy()
  )

  private val rejected = new java.util.concurrent.atomic.AtomicLong(0L)
  private val timedOut = new java.util.concurrent.atomic.AtomicLong(0L)

  /** The pool's name (the `pool` label of `/metrics`). */
  def poolName: String = name

  /** The pool size. */
  def capacity: Int = threads

  /** Threads running a task now (a real pool reading). */
  def active: Int = pool.getActiveCount

  /** Tasks refused because every thread was busy ([[Bounded.Saturated]]). */
  def rejectedTotal: Long = rejected.get

  /** Tasks interrupted at their deadline ([[Bounded.TimedOut]]). */
  def timedOutTotal: Long = timedOut.get

  def run[A](timeoutMillis: Long)(task: => A): Bounded[A] = {
    val f: Either[Unit, Future[A]] =
      try Right(pool.submit(new Callable[A] { def call(): A = task }))
      catch { case _: RejectedExecutionException => Left(()) }
    f match {
      case Left(_) =>
        rejected.incrementAndGet()
        Bounded.Saturated
      case Right(fut) =>
        try Bounded.Done(fut.get(timeoutMillis, TimeUnit.MILLISECONDS))
        catch {
          case _: TimeoutException =>
            fut.cancel(true)
            timedOut.incrementAndGet()
            Bounded.TimedOut
          case e: ExecutionException => Bounded.Crashed(Option(e.getCause).getOrElse(e))
        }
    }
  }

  def shutdown(): Unit = { pool.shutdownNow(); () }
}

/**
 * Store calls from the services (SERVICES.md section 4): a per-call deadline (`timeoutMillis`, HTTP
 * 504 `DOWNSTREAM_TIMEOUT` when exceeded) and bounded retries of retryable store errors only
 * (`retries` extra attempts, `backoffMillis` apart; storage's own retrier already retries inside
 * each call, so the default here is small). Non-retryable errors and typed outcomes are returned at
 * once.
 */
final class StoreCalls(
    executor: BoundedExecutor,
    timeoutMillis: Long,
    retries: Int,
    backoffMillis: Long,
    sleep: Long => Unit
) {
  require(retries >= 0 && retries <= 5, "retries must be in 0..5")

  def call[A](op: => Either[StoreError, A]): Either[StoreFailure, A] = {
    @annotation.tailrec
    def loop(left: Int): Either[StoreFailure, A] =
      executor.run(timeoutMillis)(op) match {
        case Bounded.Done(Right(a)) => Right(a)
        case Bounded.Done(Left(e)) if e.errorClass.retryable && left > 0 =>
          sleep(backoffMillis)
          loop(left - 1)
        case Bounded.Done(Left(e)) => Left(StoreFailure.Store(e))
        case Bounded.TimedOut => Left(StoreFailure.Timeout)
        case Bounded.Saturated => Left(StoreFailure.Saturated)
        case Bounded.Crashed(_) => Left(StoreFailure.Crashed)
      }
    loop(retries)
  }
}

/**
 * A failed store call: a store error, a deadline, saturation of the store-call pool, a crash, or
 * (read APIs, [[GuardedReads]]) an open circuit.
 */
enum StoreFailure {
  case Store(error: StoreError)
  case Timeout
  case Saturated
  case Crashed
  case CircuitOpen
}

/**
 * Store reads of the Evidence, Graph and Explain APIs (SERVICES.md section 4): [[StoreCalls]]
 * (deadline, bounded retries of retryable classes) behind the read circuit breaker. A failure that
 * `isDownstreamFailure` classifies as downstream (the services' rule: 502, 504 or throttled 503)
 * counts against the breaker; a typed answer (found, not found, a 400 or 422 refusal) closes it;
 * saturation of the store-call pool releases an admitted trial without counting. While open, calls
 * are refused with [[StoreFailure.CircuitOpen]] (HTTP 503) without reaching the store.
 */
final class GuardedReads(
    calls: StoreCalls,
    val breaker: CircuitBreaker,
    isDownstreamFailure: StoreFailure => Boolean
) {

  def call[A](op: => Either[StoreError, A]): Either[StoreFailure, A] =
    if (!breaker.allow()) Left(StoreFailure.CircuitOpen)
    else {
      val r = calls.call(op)
      r match {
        case Right(_) => breaker.recordSuccess()
        case Left(StoreFailure.Saturated) => breaker.release()
        case Left(f) if isDownstreamFailure(f) => breaker.recordFailure()
        case Left(_) => breaker.recordSuccess()
      }
      r
    }
}
