package scholarchain.storage.retry

import scholarchain.storage.ports.StoreError

/**
 * Error classes of STORAGE.md section 7. Each adapter maps a service error to one class; the class
 * alone decides whether [[RetryPolicy]] retries it. `attemptCap` is a per-class bound on the total
 * number of attempts (the first included) that applies below the policy's `maxAttempts`.
 */
enum ErrorClass(val wire: String, val retryable: Boolean, val attemptCap: Option[Int]) {

  /** S3 503 `SlowDown` `[U]`, DynamoDB throughput errors `[V7]`, S3 Vectors 429 `[V9]`. */
  case Throttling extends ErrorClass("THROTTLING", true, None)

  /** HTTP 500, 502, 503, 504 and the services' internal errors `[V7]` `[V9]`. */
  case ServerError extends ErrorClass("SERVER_ERROR", true, None)

  /** API call attempt timeouts, I/O errors, S3 Vectors 408 `[V9]`. */
  case Timeout extends ErrorClass("TIMEOUT", true, None)

  /** S3 409 on a conditional `PutObject` `[V8]`: at most 3 attempts in all (section 2.4). */
  case ConditionalWriteRaced extends ErrorClass("CONDITIONAL_WRITE_RACED", true, Some(3))

  /** DynamoDB `UnprocessedItems` `[V7]`: retry the unprocessed part only. */
  case PartialBatch extends ErrorClass("PARTIAL_BATCH", true, None)

  /**
   * Neptune `LOAD_COMMITTED_W_WRITE_CONFLICTS`, `LOAD_DATA_DEADLOCK`, `LOAD_S3_READ_ERROR` (section
   * 3.2): resubmit the same file, at most 3 submissions in all.
   */
  case NeptuneLoadTransient extends ErrorClass("NEPTUNE_LOAD_TRANSIENT", true, Some(3))

  /**
   * A `StartLoaderJob` with an ambiguous outcome (section 3.1): never retried by the policy; the
   * loader reconciles first.
   */
  case NeptuneLoadAmbiguous extends ErrorClass("NEPTUNE_LOAD_AMBIGUOUS", false, None)

  /** DynamoDB `ConditionalCheckFailedException` `[V7]`, S3 412 `[V8]`: a typed outcome. */
  case ConditionalCheckFailed extends ErrorClass("CONDITIONAL_CHECK_FAILED", false, None)

  /** `ValidationException`, HTTP 400, our own validation, `LOAD_FAILED_INVALID_REQUEST`. */
  case Validation extends ErrorClass("VALIDATION", false, None)

  /** Neptune query bounds `[V4]` (`QUERY_BOUND_EXCEEDED`, section 3.6): a retry hits it again. */
  case QueryBound extends ErrorClass("QUERY_BOUND", false, None)

  /** `AccessDeniedException`, HTTP 403, signature and credential errors. */
  case Authorization extends ErrorClass("AUTHORIZATION", false, None)

  /** `ResourceNotFoundException`, `NoSuchBucket`, S3 Vectors `NotFoundException`. */
  case MissingResource extends ErrorClass("MISSING_RESOURCE", false, None)

  /** S3 Vectors 402 `ServiceQuotaExceededException` `[V9]`. */
  case Quota extends ErrorClass("QUOTA", false, None)

  /** Item, key, object key or metadata over its limit. */
  case SizeLimit extends ErrorClass("SIZE_LIMIT", false, None)
}

/** Injectable sleep, so tests never wait. */
trait Sleeper {
  def sleep(millis: Long): Unit
}

object Sleeper {

  /** Production sleeper (`Thread.sleep`). Never used by tests. */
  val real: Sleeper = (millis: Long) => if (millis > 0) Thread.sleep(millis)
}

/** Injectable monotonic clock in milliseconds. */
trait MonotonicClock {
  def nowMillis(): Long
}

object MonotonicClock {

  /** Production clock (`System.nanoTime`). */
  val system: MonotonicClock = () => System.nanoTime() / 1000000L
}

/**
 * Jitter source: a uniformly distributed value in `[0, maxInclusive]`. Injected and seeded so
 * delays are reproducible.
 */
trait Jitter {
  def uniform(maxInclusive: Long): Long
}

object Jitter {

  /** Seeded jitter (`java.util.SplittableRandom(seed)`): the same seed gives the same delays. */
  def seeded(seed: Long): Jitter = {
    val rnd = new java.util.SplittableRandom(seed)
    (maxInclusive: Long) => if (maxInclusive <= 0) 0L else rnd.nextLong(0L, maxInclusive + 1L)
  }

  /** Always the upper bound (hand-checkable delays in tests). */
  val upper: Jitter = (maxInclusive: Long) => math.max(0L, maxInclusive)

  /** Always zero. */
  val zero: Jitter = (_: Long) => 0L
}

/** Why a retried operation stopped. */
enum RetryStop(val wire: String) {

  /** The last error's class is not retryable. */
  case NotRetryable extends RetryStop("NOT_RETRYABLE")

  /** `maxAttempts` (or the class's `attemptCap`) reached. */
  case AttemptsExhausted extends RetryStop("RETRIES_EXHAUSTED")

  /** The next delay would pass the total wall-clock bound. */
  case TotalBoundReached extends RetryStop("TOTAL_BOUND_REACHED")
}

/** The final failure of a retried operation: the last error, the attempts made, why it stopped. */
final case class RetryFailure(error: StoreError, attempts: Int, stop: RetryStop)

/**
 * Bounded exponential backoff with full jitter (STORAGE.md section 7). The delay before attempt `n`
 * (`n >= 2`) is uniform in `[0, min(maxDelayMillis, baseDelayMillis * 2^(n-2))]`, so the first
 * retry waits at most `baseDelay`, the second at most `2 * baseDelay`, and so on. Section 7 writes
 * the same schedule with `n` counting retries.
 *
 * @param maxAttempts
 *   attempts in all, the first included (1-20).
 * @param baseDelayMillis
 *   10 ms to 5 s.
 * @param maxDelayMillis
 *   1 s to 60 s, at least `baseDelayMillis`.
 * @param totalBoundMillis
 *   wall-clock bound of the whole operation, measured on the injected clock (1 s to 10 min).
 */
final case class RetryPolicy(
    maxAttempts: Int,
    baseDelayMillis: Long,
    maxDelayMillis: Long,
    totalBoundMillis: Long
) {

  /** The jitter cap of the delay before attempt `attempt` (2-based; 0 for the first attempt). */
  def delayCap(attempt: Int): Long =
    if (attempt <= 1) 0L
    else {
      val shift = math.min(attempt - 2, 40)
      val raw = baseDelayMillis * (1L << shift)
      if (raw <= 0L) maxDelayMillis else math.min(maxDelayMillis, raw)
    }

  /** The attempt limit for errors of class `c`. */
  def attemptsFor(c: ErrorClass): Int = c.attemptCap.fold(maxAttempts)(math.min(maxAttempts, _))

  /**
   * Runs `op(attempt)` (attempt numbers start at 1) until it succeeds, its error is not retryable,
   * the attempts run out, or the next delay would pass the total bound. Never sleeps after the last
   * attempt.
   */
  def run[A](sleeper: Sleeper, clock: MonotonicClock, jitter: Jitter)(
      op: Int => Either[StoreError, A]
  ): Either[RetryFailure, A] = {
    val start = clock.nowMillis()
    @annotation.tailrec
    def loop(attempt: Int): Either[RetryFailure, A] =
      op(attempt) match {
        case Right(a) => Right(a)
        case Left(e) if !e.errorClass.retryable =>
          Left(RetryFailure(e, attempt, RetryStop.NotRetryable))
        case Left(e) if attempt >= attemptsFor(e.errorClass) =>
          Left(RetryFailure(e, attempt, RetryStop.AttemptsExhausted))
        case Left(e) =>
          val delay = jitter.uniform(delayCap(attempt + 1))
          val elapsed = clock.nowMillis() - start
          if (elapsed + delay > totalBoundMillis)
            Left(RetryFailure(e, attempt, RetryStop.TotalBoundReached))
          else {
            sleeper.sleep(delay)
            loop(attempt + 1)
          }
      }
    loop(1)
  }
}

object RetryPolicy {

  /** Section 7 defaults: 5 attempts, 100 ms base, 20 s cap, 120 s total. */
  val Default: RetryPolicy = RetryPolicy(5, 100L, 20000L, 120000L)

  /** Section 4.7 DynamoDB defaults: base 50 ms, total 60 s. */
  val DynamoDbDefault: RetryPolicy = RetryPolicy(5, 50L, 20000L, 60000L)

  /** Range checks of every bound; the messages name the field. */
  def validate(p: RetryPolicy): Vector[String] =
    Vector(
      Option.when(p.maxAttempts < 1 || p.maxAttempts > 20)(
        s"maxAttempts ${p.maxAttempts} is outside 1..20"
      ),
      Option.when(p.baseDelayMillis < 10L || p.baseDelayMillis > 5000L)(
        s"baseDelayMillis ${p.baseDelayMillis} is outside 10..5000"
      ),
      Option.when(p.maxDelayMillis < 1000L || p.maxDelayMillis > 60000L)(
        s"maxDelayMillis ${p.maxDelayMillis} is outside 1000..60000"
      ),
      Option.when(p.maxDelayMillis < p.baseDelayMillis)(
        s"maxDelayMillis ${p.maxDelayMillis} is below baseDelayMillis ${p.baseDelayMillis}"
      ),
      Option.when(p.totalBoundMillis < 1000L || p.totalBoundMillis > 600000L)(
        s"totalBoundMillis ${p.totalBoundMillis} is outside 1000..600000"
      )
    ).flatten
}
