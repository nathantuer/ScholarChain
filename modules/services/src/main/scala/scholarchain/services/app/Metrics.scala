package scholarchain.services.app

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.{AtomicReference, LongAdder}

import scala.jdk.CollectionConverters.*

import scholarchain.services.http.{ApiServer, Reply, RequestContext}
import scholarchain.services.resilience.{BoundedExecutor, CircuitBreaker}

/**
 * In-process counters of one service process for `GET /metrics` (decision D10-D9; SERVICES.md
 * section 9). Every value is read from a real counter or a live pool reading at scrape time:
 * request counts and latency observed by the HTTP server, executor and handler-pool readings,
 * circuit breaker state, the jobs this process created and the worker's claim, outcome and recovery
 * counts. Nothing is estimated, sampled from configuration or carried across restarts: every
 * counter starts at zero when the process starts. Job counts are transitions this process made, not
 * the number of jobs in the store (that would need a table scan, which D10-D4 forbids).
 */
final class ServiceMetrics(val role: String) {

  /** Upper bounds (seconds) of the request latency histogram. */
  val LatencyBuckets: Vector[Double] =
    Vector(0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0, 30.0, 60.0)

  private final class Histogram {
    val buckets: Vector[LongAdder] = LatencyBuckets.map(_ => new LongAdder)
    val count = new LongAdder
    val sumNanos = new LongAdder
  }

  private val requests = new ConcurrentHashMap[(String, String), LongAdder]()
  private val latency = new ConcurrentHashMap[String, Histogram]()
  private val counters = new ConcurrentHashMap[(String, String), LongAdder]()
  private val pools = new ConcurrentHashMap[String, BoundedExecutor]()
  private val breakers = new ConcurrentHashMap[String, CircuitBreaker]()
  private val http = new AtomicReference[Option[ApiServer]](None)

  /** The counters below, pre-registered at zero so a scrape always lists them. */
  ServiceMetrics.Counters.foreach((name, labels) => counters.put((name, labels), new LongAdder))

  /** One finished HTTP request: route template (or `unmatched`), status, duration. */
  def observeRequest(route: String, status: Int, nanos: Long): Unit = {
    val cls = s"${status / 100}xx"
    requests.computeIfAbsent((route, cls), _ => new LongAdder).increment()
    val h = latency.computeIfAbsent(route, _ => new Histogram)
    val seconds = nanos.toDouble / 1e9
    LatencyBuckets.indices.foreach(i => if (seconds <= LatencyBuckets(i)) h.buckets(i).increment())
    h.count.increment()
    h.sumNanos.add(math.max(0L, nanos))
  }

  private def inc(name: String, labels: String): Unit =
    counters.computeIfAbsent((name, labels), _ => new LongAdder).increment()

  /** A job this process's Query API created (a new `QUEUED` record, not a replay). */
  def jobCreated(): Unit = inc("scholarchain_jobs_created_total", "")

  /** A job this worker claimed (`QUEUED` to `RUNNING`). */
  def workerClaimed(): Unit = inc("scholarchain_worker_claims_total", "")

  /** What this worker did with a claimed job. */
  def workerProcessed(p: Processed): Unit =
    inc("scholarchain_worker_jobs_total", s"""outcome="${ServiceMetrics.outcome(p)}"""")

  /** A job this worker's lease-expiry recovery moved, by its new state. */
  def workerRecovered(state: String): Unit =
    inc("scholarchain_worker_recovered_total", s"""state="${ServiceMetrics.escape(state)}"""")

  /** A failed worker store step (`claim` or `recovery`). */
  def workerStepFailed(step: String): Unit =
    inc("scholarchain_worker_step_errors_total", s"""step="${ServiceMetrics.escape(step)}"""")

  def registerPool(p: BoundedExecutor): Unit = { pools.put(p.poolName, p); () }
  def registerBreaker(name: String, b: CircuitBreaker): Unit = { breakers.put(name, b); () }
  def registerServer(s: ApiServer): Unit = http.set(Some(s))

  /** The Prometheus text exposition (format 0.0.4) of every counter and reading. */
  def render(): String = {
    val out = new StringBuilder
    def family(name: String, tpe: String, help: String)(lines: Iterable[String]): Unit = {
      out ++= s"# HELP $name $help\n# TYPE $name $tpe\n"
      lines.foreach { l =>
        out ++= l
        out += '\n'
      }
    }
    def lbl(pairs: (String, String)*): String =
      pairs.map((k, v) => s"""$k="${ServiceMetrics.escape(v)}"""").mkString("{", ",", "}")
    val roleL = ("service", role)

    family(
      "scholarchain_http_requests_total",
      "counter",
      "HTTP requests by route and status class."
    )(
      requests.asScala.toVector.sortBy(_._1).map { case ((r, c), n) =>
        s"scholarchain_http_requests_total${lbl(roleL, "route" -> r, "status_class" -> c)} ${n.sum}"
      }
    )
    family(
      "scholarchain_http_request_duration_seconds",
      "histogram",
      "HTTP request latency by route, measured by the server."
    )(latency.asScala.toVector.sortBy(_._1).flatMap { (r, h) =>
      val bs = LatencyBuckets.indices.map { i =>
        s"scholarchain_http_request_duration_seconds_bucket" +
          s"${lbl(roleL, "route" -> r, "le" -> ServiceMetrics.num(LatencyBuckets(i)))} " +
          s"${h.buckets(i).sum}"
      }
      bs ++ Vector(
        s"scholarchain_http_request_duration_seconds_bucket${lbl(roleL, "route" -> r, "le" -> "+Inf")} " +
          s"${h.count.sum}",
        s"scholarchain_http_request_duration_seconds_sum${lbl(roleL, "route" -> r)} " +
          s"${ServiceMetrics.num(h.sumNanos.sum.toDouble / 1e9)}",
        s"scholarchain_http_request_duration_seconds_count${lbl(roleL, "route" -> r)} ${h.count.sum}"
      )
    })
    val server = http.get.toVector
    family("scholarchain_http_handler_threads_active", "gauge", "HTTP handler threads busy now.")(
      server.map(s => s"scholarchain_http_handler_threads_active${lbl(roleL)} ${s.activeHandlers}")
    )
    family("scholarchain_http_handler_threads", "gauge", "HTTP handler pool size.")(
      server.map(s => s"scholarchain_http_handler_threads${lbl(roleL)} ${s.handlerThreads}")
    )
    family("scholarchain_http_queue_depth", "gauge", "Requests waiting for a handler thread now.")(
      server.map(s => s"scholarchain_http_queue_depth${lbl(roleL)} ${s.queuedRequests}")
    )
    family("scholarchain_http_queue_capacity", "gauge", "Capacity of the handler wait queue.")(
      server.map(s => s"scholarchain_http_queue_capacity${lbl(roleL)} ${s.queueCapacity}")
    )
    family(
      "scholarchain_http_saturated_total",
      "counter",
      "Requests refused with 429 SERVICE_SATURATED because the handler pool and queue were full."
    )(server.map(s => s"scholarchain_http_saturated_total${lbl(roleL)} ${s.saturatedTotal}"))

    val ps = pools.asScala.toVector.sortBy(_._1)
    family("scholarchain_executor_threads_active", "gauge", "Executor threads busy now.")(
      ps.map((n, p) =>
        s"scholarchain_executor_threads_active${lbl(roleL, "pool" -> n)} ${p.active}"
      )
    )
    family("scholarchain_executor_threads", "gauge", "Executor pool size (no queue).")(
      ps.map((n, p) => s"scholarchain_executor_threads${lbl(roleL, "pool" -> n)} ${p.capacity}")
    )
    family(
      "scholarchain_executor_rejected_total",
      "counter",
      "Tasks refused because every executor thread was busy."
    )(
      ps.map((n, p) =>
        s"scholarchain_executor_rejected_total${lbl(roleL, "pool" -> n)} ${p.rejectedTotal}"
      )
    )
    family(
      "scholarchain_executor_timeouts_total",
      "counter",
      "Tasks interrupted at their deadline."
    )(
      ps.map((n, p) =>
        s"scholarchain_executor_timeouts_total${lbl(roleL, "pool" -> n)} ${p.timedOutTotal}"
      )
    )

    val bs = breakers.asScala.toVector.sortBy(_._1)
    family("scholarchain_circuit_breaker_open", "gauge", "1 when the circuit breaker is open.")(
      bs.map((n, b) =>
        s"scholarchain_circuit_breaker_open${lbl(roleL, "breaker" -> n)} ${
            if (b.isClosed) 0 else 1
          }"
      )
    )
    family(
      "scholarchain_circuit_breaker_opened_total",
      "counter",
      "Times the circuit breaker opened."
    )(
      bs.map((n, b) =>
        s"scholarchain_circuit_breaker_opened_total${lbl(roleL, "breaker" -> n)} ${b.openedTotal}"
      )
    )

    val cs = counters.asScala.toVector.sortBy(_._1)
    ServiceMetrics.Help.foreach { (name, help) =>
      family(name, "counter", help)(cs.collect {
        case ((n, l), v) if n == name =>
          val all = if (l.isEmpty) lbl(roleL) else lbl(roleL).dropRight(1) + "," + l + "}"
          s"$name$all ${v.sum}"
      })
    }
    out.result()
  }
}

object ServiceMetrics {

  /** Prometheus text exposition 0.0.4. */
  val ContentType: String = "text/plain; version=0.0.4; charset=utf-8"

  def outcome(p: Processed): String = p match {
    case Processed.Succeeded => "succeeded"
    case Processed.Failed => "failed"
    case Processed.Released => "released"
    case Processed.Lost => "lost"
    case Processed.Unrecorded => "unrecorded"
  }

  private[app] val Help: Vector[(String, String)] = Vector(
    "scholarchain_jobs_created_total" -> "Asynchronous jobs this process's Query API created.",
    "scholarchain_worker_claims_total" -> "Jobs this process's worker claimed.",
    "scholarchain_worker_jobs_total" -> "Claimed jobs by what this worker did with them.",
    "scholarchain_worker_recovered_total" ->
      "Jobs this worker's lease-expiry recovery moved, by their new state.",
    "scholarchain_worker_step_errors_total" -> "Failed worker store steps."
  )

  private[app] val Counters: Vector[(String, String)] =
    Vector("scholarchain_jobs_created_total" -> "", "scholarchain_worker_claims_total" -> "") ++
      Processed.values.toVector.map(p =>
        "scholarchain_worker_jobs_total" -> s"""outcome="${outcome(p)}""""
      ) ++
      Vector("QUEUED", "FAILED").map(s =>
        "scholarchain_worker_recovered_total" -> s"""state="$s""""
      ) ++
      Vector("claim", "recovery").map(s =>
        "scholarchain_worker_step_errors_total" -> s"""step="$s""""
      )

  /** A label value with `\`, `"` and newline escaped (exposition format). */
  def escape(s: String): String =
    s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")

  def num(d: Double): String =
    if (d.isWhole && math.abs(d) < 1e15) d.toLong.toString else java.lang.Double.toString(d)
}

/** `GET /metrics` (`read` scope, D10-D9): the text exposition of [[ServiceMetrics]]. */
final class MetricsApi(metrics: ServiceMetrics) {
  val handler: RequestContext => Reply = _ =>
    Reply.Text(200, metrics.render(), ServiceMetrics.ContentType)
}
