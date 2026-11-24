package scholarchain.storage.retry

import scholarchain.storage.load.IssueCodes
import scholarchain.storage.ports.StoreError

/**
 * The single retry layer of STORAGE.md section 7: a [[RetryPolicy]] with its injected sleeper,
 * clock and jitter. Adapters only classify errors ([[ErrorClass]]); repositories and loaders run
 * every store call through a `Retrier`, so tests drive it with fakes and never wait.
 */
final case class Retrier(
    policy: RetryPolicy,
    sleeper: Sleeper,
    clock: MonotonicClock,
    jitter: Jitter
) {

  /** Runs `op` under the policy; the result keeps the attempts and why it stopped. */
  def detailed[A](op: => Either[StoreError, A]): Either[RetryFailure, A] =
    policy.run(sleeper, clock, jitter)(_ => op)

  /**
   * Runs `op` under the policy. A failure that stopped because the attempts or the total bound ran
   * out is reported with code `RETRIES_EXHAUSTED` or `TOTAL_BOUND_REACHED` (section 2.4) and the
   * last error's class, code and attempts in the message; a non-retryable error is returned as is.
   */
  def apply[A](op: => Either[StoreError, A]): Either[StoreError, A] =
    detailed(op).left.map(Retrier.toStoreError)

  /**
   * Runs `op` and also returns the errors of the attempts before the last one. Callers use them to
   * detect an ambiguous write: an attempt that failed with a server error or a timeout may have
   * been applied (`[V7]`, section 4 "Ambiguous 500").
   */
  def tracked[A](op: => Either[StoreError, A]): (Either[StoreError, A], Vector[StoreError]) = {
    val seen = Vector.newBuilder[StoreError]
    val result = detailed {
      val r = op
      r.left.foreach(seen += _)
      r
    }
    val all = seen.result()
    result match {
      case Right(a) => (Right(a), all)
      case Left(f) => (Left(Retrier.toStoreError(f)), all.dropRight(1))
    }
  }
}

object Retrier {

  /** Production retrier: real sleeper and clock, unseeded jitter. */
  def production(policy: RetryPolicy): Retrier =
    Retrier(policy, Sleeper.real, MonotonicClock.system, Jitter.seeded(System.nanoTime()))

  /** Test retrier: no sleeping, a fixed clock, zero jitter. */
  def noWait(policy: RetryPolicy): Retrier =
    Retrier(policy, (_: Long) => (), () => 0L, Jitter.zero)

  /** True when an earlier failed write may still have been applied (server error, timeout). */
  def mayHaveApplied(e: StoreError): Boolean =
    e.errorClass == ErrorClass.ServerError || e.errorClass == ErrorClass.Timeout

  def toStoreError(f: RetryFailure): StoreError = f.stop match {
    case RetryStop.NotRetryable => f.error
    case stop =>
      StoreError(
        f.error.errorClass,
        stop.wire,
        s"${IssueCodes.clean(f.error.code)} after ${f.attempts} attempt(s): ${f.error.message}",
        f.error.httpStatus
      )
  }
}
