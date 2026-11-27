package scholarchain.services.compose

import java.time.Instant
import java.util.UUID

import scholarchain.core.ids.RunIdGenerator
import scholarchain.rag.runtime.{
  DeterministicSynthesizer,
  OfflineRuntime,
  QueryPlanner,
  RuntimeClock,
  RuntimeWorkflow,
  SynthesisMode
}
import scholarchain.services.app.*
import scholarchain.services.auth.{ApiKeys, Scope}
import scholarchain.services.http.{ApiServer, Route, Router}
import scholarchain.services.resilience.{
  BoundedExecutor,
  CircuitBreaker,
  GuardedReads,
  RateLimiter,
  StoreCalls
}
import scholarchain.storage.repo.{ApiIdempotency, Jobs, KeyValueOps, QuerySessions}
import scholarchain.storage.testkit.{FakeKeyValueTable, RuntimeFixture}

/** What the services run against: the stores, the runtime port, and the graph run they read. */
final case class Backing(stores: ServiceStores, runner: QueryRunner, graphRunId: String)

object Backing {

  /**
   * The `local-fixture` backing: [[LocalFixture]] in storage's fakes, the rag workflow built by
   * `RuntimeWorkflow.create` (which refuses an LLM planner and `planner.llm-enabled`, L9-7) with
   * the grammar planner and the deterministic synthesizer. No AWS, no network.
   */
  def local(
      config: ServiceConfig,
      clock: RuntimeClock,
      fx: RuntimeFixture = LocalFixture.build(),
      bundleTable: FakeKeyValueTable = new FakeKeyValueTable(OfflineRuntime.EvidenceBundleTable)
  ): Either[String, Backing] =
    if (config.runtime.mode == SynthesisMode.Live)
      Left("live synthesis is not wired in the services (Phase 10 runs offline only)")
    else {
      val records = OfflineRuntime.records(fx, bundleTable)
      val stages = OfflineRuntime.stages(fx, config.runtime, None, Some(records))
      RuntimeWorkflow
        .create(
          config.runtime,
          stages,
          DeterministicSynthesizer,
          new QueryPlanner(fx.windows, config.runtime.budgets),
          clock
        )
        .left
        .map(e => s"runtime startup refused: ${e.code}")
        .map { wf =>
          val ops = KeyValueOps(fx.sessionTable, fx.retrier)
          Backing(
            ServiceStores(
              new Jobs(ops, Backing.ItemThresholdBytes, config.jobs),
              new ApiIdempotency(
                ops,
                Backing.ItemThresholdBytes,
                config.idempotencyRetentionSeconds
              ),
              new QuerySessions(ops, Backing.ItemThresholdBytes),
              records.bundles,
              records.evidenceIndex,
              records.traces,
              fx.audits,
              fx.exploration
            ),
            QueryRunner.of(wf),
            fx.graphRunId
          )
        }
    }

  /** The `QuerySession` item threshold the runtime uses (300 KB, STORAGE.md section 4). */
  val ItemThresholdBytes: Long = 300000L

  /** The backing of a configuration; `aws` is refused (AWS integration deferred). */
  def of(config: ServiceConfig, clock: RuntimeClock): Either[String, Backing] =
    config.backend match {
      case Backend.LocalFixture => local(config, clock)
      case Backend.Aws =>
        Left(
          "backend aws is not wired in Phase 10: AWS integration is deferred (no AWS calls are " +
            "authorized); use local-fixture"
        )
    }
}

/**
 * The composition of one process (SERVICES.md section 7): resilience components, use cases, routes
 * per role, the HTTP server and the worker. Routes are thin; use cases live in
 * `scholarchain.services.app`.
 */
final class ServiceApp(
    config: ServiceConfig,
    backing: Backing,
    runIds: RunIdGenerator,
    now: () => Instant,
    sleep: Long => Unit,
    log: String => Unit,
    accessLog: String => Unit
) {

  val storePool = new BoundedExecutor("store-call", config.store.threads)
  val storeCalls = new StoreCalls(
    storePool,
    config.store.timeoutMillis,
    config.store.retries,
    config.store.backoffMillis,
    sleep
  )
  val workflowPool = new BoundedExecutor("workflow", config.workflowThreads)
  val breaker = new CircuitBreaker(config.breaker.failureThreshold, config.breaker.openMillis, now)
  val limiter = new RateLimiter(config.rateLimit.requestsPerSecond, config.rateLimit.burst, now)

  /** The breaker of the read APIs' store calls (Evidence, Graph, Explain). */
  val readBreaker =
    new CircuitBreaker(config.breaker.failureThreshold, config.breaker.openMillis, now)
  val reads = new GuardedReads(
    storeCalls,
    readBreaker,
    f => ErrorMapping.isDownstreamFailure(ErrorMapping.read(f))
  )

  val metrics = new ServiceMetrics(config.role.wire)
  metrics.registerPool(storePool)
  metrics.registerPool(workflowPool)
  metrics.registerBreaker("workflow", breaker)
  metrics.registerBreaker("read", readBreaker)

  val queryApi = new QueryApi(
    backing.runner,
    backing.stores,
    storeCalls,
    workflowPool,
    breaker,
    config.query,
    backing.graphRunId,
    runIds,
    now,
    log,
    () => metrics.jobCreated()
  )
  val jobsApi = new JobsApi(backing.stores, storeCalls)
  val evidenceApi = new EvidenceApi(backing.stores, reads)
  val graphApi = new GraphApi(backing.stores, reads, backing.graphRunId)
  val explainApi = new ExplainApi(backing.stores, reads)
  val metricsApi = new MetricsApi(metrics)
  val opsApi = new OpsApi(() => breaker.isClosed && readBreaker.isClosed)

  private val ops = Vector(
    Route("GET", "/healthz", Set.empty, opsApi.healthz),
    Route("GET", "/readyz", Set.empty, opsApi.readyz),
    Route("GET", "/metrics", Set(Scope.Read), metricsApi.handler)
  )
  private val query = Vector(Route("POST", "/v1/query", Set(Scope.Query), queryApi.submit))
  private val jobs = Vector(
    Route("GET", "/v1/jobs/{jobId}", Set(Scope.Query, Scope.Read), jobsApi.status),
    Route("GET", "/v1/jobs/{jobId}/result", Set(Scope.Query, Scope.Read), jobsApi.result)
  )
  private val evidence = Vector(
    Route("GET", "/v1/evidence/{evidenceId}", Set(Scope.Read), evidenceApi.byId),
    Route("GET", "/v1/queries/{queryId}/evidence", Set(Scope.Read), evidenceApi.forQuery)
  )
  private val graph = Vector(
    Route("GET", "/v1/graph/nodes/{nodeId}", Set(Scope.Read), graphApi.node),
    Route("GET", "/v1/graph/nodes/{nodeId}/neighbors", Set(Scope.Read), graphApi.neighbors)
  )
  private val explain =
    Vector(Route("GET", "/v1/explain/{queryId}", Set(Scope.Audit), explainApi.explain))

  /**
   * The routes a role serves; every role, the worker included, serves the ops endpoints
   * (`/healthz`, `/readyz`, and `/metrics` behind the `read` scope, D10-D9).
   */
  def routes(role: ServiceRole): Vector[Route] = role match {
    case ServiceRole.QueryApi => ops ++ query
    case ServiceRole.JobsApi => ops ++ jobs
    case ServiceRole.EvidenceApi => ops ++ evidence
    case ServiceRole.GraphApi => ops ++ graph
    case ServiceRole.ExplainApi => ops ++ explain
    case ServiceRole.QueryWorker => ops
    case ServiceRole.Local => ops ++ query ++ jobs ++ evidence ++ graph ++ explain
  }

  def server(role: ServiceRole): ApiServer = {
    val s = new ApiServer(
      config.http,
      new Router(routes(role)),
      new ApiKeys(config.keys),
      Some(limiter),
      runIds,
      accessLog,
      (route, status, nanos) => metrics.observeRequest(route, status, nanos)
    )
    metrics.registerServer(s)
    s
  }

  def worker(owner: String = s"worker-${UUID.randomUUID()}"): QueryWorker =
    new QueryWorker(
      backing.stores.jobs,
      backing.runner,
      config.worker,
      config.jobs.buckets,
      owner,
      now,
      log,
      Some(metrics)
    )

  def shutdown(): Unit = {
    storePool.shutdown()
    workflowPool.shutdown()
  }
}
