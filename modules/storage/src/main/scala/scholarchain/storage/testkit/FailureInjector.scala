package scholarchain.storage.testkit

import scala.collection.mutable

import scholarchain.storage.ports.StoreError

/**
 * One injected failure. `applied = true` models an ambiguous outcome: the operation takes effect
 * and the caller still receives `error` (for example a DynamoDB 500 on a write that "may have
 * succeeded" `[V7]`, or a `StartLoaderJob` timeout after the load started).
 */
final case class InjectedFailure(error: StoreError, applied: Boolean = false)

/**
 * A per-operation FIFO of injected failures, shared by every fake. Each call of operation `op`
 * consumes at most one entry. Thread-safe. `calls` counts every call per operation, including
 * failed ones, so tests can assert that nothing was sent.
 */
final class FailureInjector {
  private val queues = mutable.Map.empty[String, mutable.Queue[InjectedFailure]]
  private val counts = mutable.Map.empty[String, Int]

  def inject(op: String, failures: InjectedFailure*): Unit = synchronized {
    queues.getOrElseUpdate(op, mutable.Queue.empty) ++= failures
  }

  /** Records a call of `op` and returns the next injected failure, if any. */
  def next(op: String): Option[InjectedFailure] = synchronized {
    counts(op) = counts.getOrElse(op, 0) + 1
    queues.get(op).flatMap(q => if (q.isEmpty) None else Some(q.dequeue()))
  }

  /** Calls of `op` so far. */
  def calls(op: String): Int = synchronized(counts.getOrElse(op, 0))

  /** Injected failures of `op` not yet consumed. */
  def pending(op: String): Int = synchronized(queues.get(op).fold(0)(_.size))
}
