package scholarchain.services.compose

import scala.util.control.NonFatal

import scholarchain.core.ids.RunIdGenerator
import scholarchain.rag.runtime.{
  LiveRuntime,
  OfflineRuntime,
  QueryRequestError,
  RuntimeClock,
  RuntimeError,
  RuntimeRecords,
  RuntimeSettings,
  RuntimeWorkflow
}
import scholarchain.services.app.{ApiRecords, QueryRunner, ServiceStores}
import scholarchain.storage.aws.AwsRuntimeStores
import scholarchain.storage.config.StorageSettings
import scholarchain.storage.ports.{GraphQuery, KeyValueTable, ObjectStore, StoreError}
import scholarchain.storage.repo.{
  ApiIdempotency,
  ArtifactRegistry,
  EvidenceBundles,
  EvidenceIndex,
  ExecutionTraces,
  Jobs,
  KeyValueOps,
  QueryAudits,
  QuerySessions,
  RegistryRunState
}
import scholarchain.storage.retry.Retrier
import scholarchain.storage.runtime.{ActiveGraphRun, GraphExploration, LiveGraphRunStores}

/**
 * The query runtime opened for query-api and query-worker: the active graph run's ID, the live
 * workflow (`LiveRuntime`, grammar planner only), the records it writes (bundles, evidence index,
 * traces), and `release` (deletes the graph run's download directory).
 */
final case class OpenedRuntime(
    graphRunId: String,
    workflow: RuntimeWorkflow,
    records: RuntimeRecords,
    release: () => Unit
)

/**
 * What the `aws` backing reads (SWO-1). Production: [[AwsBackingPort.live]] over storage's
 * `AwsRuntimeStores` and rag's `LiveRuntime.aws`. Tests implement it over storage's in-memory
 * fakes; the production path never does (H13-1: no fallback to fakes).
 *
 * Nothing here is called at construction; each role calls only what its task role is granted (S13-1
 * M6): see [[Backing.aws]].
 */
trait AwsBackingPort extends AutoCloseable {
  def settings: StorageSettings

  /** The DynamoDB table `<prefix>-<suffix>`. */
  def table(suffix: String): KeyValueTable
  def objects: ObjectStore

  /** The Neptune openCypher port (built on first use). */
  def graph: GraphQuery
  def objectRetrier: Retrier
  def dynamoDbRetrier: Retrier
  def registry(now: () => String): ArtifactRegistry

  /**
   * Opens and verifies the ACTIVE graph run and composes the live runtime over it (query roles).
   * Left: the refusal code and a fixed description (no value).
   */
  def openRuntime(
      checkRunId: String,
      runtime: RuntimeSettings,
      useNeptune: Boolean,
      now: () => String,
      clock: RuntimeClock
  ): Either[String, OpenedRuntime]
}

object AwsBackingPort {

  /**
   * The production port: storage's `AwsRuntimeStores` (clients of the configured credential mode;
   * `credentials = container` in ECS, H13-13), `LiveGraphRun.open` under `/tmp`, and
   * `LiveRuntime.aws`. Building it sends no request and builds no client.
   */
  def live(settings: StorageSettings): AwsBackingPort = new Live(AwsRuntimeStores(settings))

  private final class Live(stores: AwsRuntimeStores) extends AwsBackingPort {
    def settings: StorageSettings = stores.settings
    def table(suffix: String): KeyValueTable = stores.table(suffix)
    def objects: ObjectStore = stores.objects
    def graph: GraphQuery = stores.graph
    def objectRetrier: Retrier = stores.retrier
    def dynamoDbRetrier: Retrier = stores.dynamoDbRetrier
    def registry(now: () => String): ArtifactRegistry = stores.registry(now)

    def openRuntime(
        checkRunId: String,
        runtime: RuntimeSettings,
        useNeptune: Boolean,
        now: () => String,
        clock: RuntimeClock
    ): Either[String, OpenedRuntime] =
      stores
        .openGraphRun(checkRunId, now)
        .left
        .map(e => s"the active graph run was not opened (${e.code})")
        .flatMap { run =>
          LiveRuntime.aws(stores, run, runtime, useNeptune, clock) match {
            case Left(e) =>
              run.close()
              Left(s"the live runtime was refused (${e.code})")
            case Right(lr) =>
              Right(OpenedRuntime(run.graphRunId, lr.workflow, lr.records, () => run.close()))
          }
        }

    override def close(): Unit = stores.close()
  }
}

/** Why the `aws` backing was not composed. */
enum AwsBackingFailure(val message: String) {

  /** The configuration cannot be served on the aws backend (startup fails, exit 2). */
  case Refused(m: String) extends AwsBackingFailure(m)

  /**
   * A store or the active graph run is not usable now (for example `NO_ACTIVE_RUN`): the process
   * serves only the ops endpoints and is never ready (SERVICES.md section 7).
   */
  case NotReady(m: String) extends AwsBackingFailure(m)
}

/**
 * The role-scoped `aws` backing (work order Sv13-1 item 1, S13-1 M6). Every role uses the real
 * repositories over `<prefix>-query-session` (jobs, idempotency, sessions, audits, traces) and
 * `<prefix>-evidence-bundle` (bundles and the evidence index; large bundles under the store root);
 * no repository call happens at composition except those listed per role:
 *
 *   - query-api, query-worker: [[AwsBackingPort.openRuntime]] (artifact registry, S3 manifest and
 *     graph tables, the runtime's tables, Neptune when `aws.use-neptune`); the stores the runtime
 *     writes are the ones the routes read;
 *   - graph-api: the artifact registry's `ACTIVE` item of `DYNAMODB#<prefix>` and its `RUN#` entry
 *     (`LOADED`), then Neptune per request; the graph run is not opened;
 *   - jobs-api, evidence-api, explain-api: nothing at startup; their routes read only their tables
 *     (and S3 for large bundles). They do not open the graph run (their task roles lack those
 *     grants), and they run no query (the runner refuses).
 *   - local: refused (the all-routes role runs only on `local-fixture`).
 *
 * Fails closed: an offline placeholder table name or store root (rag `LiveRuntime`) is refused, a
 * missing `ACTIVE` run or a store failure is [[AwsBackingFailure.NotReady]]; never a fallback to
 * the fakes.
 */
object AwsBacking {

  val QuerySessionSuffix: String = LiveRuntime.QuerySessionSuffix
  val EvidenceBundleSuffix: String = LiveRuntime.EvidenceBundleSuffix

  /** The runner of the roles that run no query (never routed; a typed refusal if ever called). */
  val NotServed: QueryRunner = (_, _, _) =>
    Left(QueryRequestError.Failed(RuntimeError("QUERY_NOT_SERVED", "this role runs no query")))

  private val TableSuffixes = Vector(
    LiveRuntime.EntityLinkSuffix,
    LiveRuntime.MetricCacheSuffix,
    LiveRuntime.QuerySessionSuffix,
    LiveRuntime.EvidenceBundleSuffix,
    LiveRuntime.ArtifactRegistrySuffix
  )

  /** Table names and roots of `s` that are offline placeholders (empty when none). */
  def placeholders(s: StorageSettings): Vector[String] =
    (TableSuffixes.map(s.tableName) ++ Vector(s.storeRoot, s.graphRoot).map(_.stripSuffix("/")))
      .filter(n =>
        LiveRuntime.OfflinePlaceholders.contains(n) || n.contains("example-fixture-bucket") ||
          n == OfflineRuntime.StoreRoot
      )

  /** A lazy Neptune port: no client is built until the first graph request. */
  private def lazyGraph(port: AwsBackingPort): GraphQuery = new GraphQuery {
    private lazy val g = port.graph
    def query(text: String, parameters: ujson.Obj) = g.query(text, parameters)
  }

  private def stores(
      config: ServiceConfig,
      port: AwsBackingPort,
      records: Option[RuntimeRecords]
  ): ServiceStores = {
    val s = port.settings
    val t = s.itemInlineThresholdBytes.toLong
    val sessions = KeyValueOps(port.table(QuerySessionSuffix), port.dynamoDbRetrier)
    val bundles = KeyValueOps(port.table(EvidenceBundleSuffix), port.dynamoDbRetrier)
    val recs = records.getOrElse(
      RuntimeRecords(
        new EvidenceBundles(
          bundles,
          port.objects,
          port.objectRetrier,
          s.storeRoot.stripSuffix("/"),
          t,
          s.evidenceBundleResultBound
        ),
        new EvidenceIndex(bundles, t),
        new ExecutionTraces(sessions, t)
      )
    )
    ServiceStores(
      new Jobs(sessions, t, config.jobs),
      new ApiIdempotency(sessions, t, config.idempotencyRetentionSeconds),
      new QuerySessions(sessions, t),
      recs.bundles,
      recs.evidenceIndex,
      recs.traces,
      new QueryAudits(sessions, t),
      new GraphExploration(lazyGraph(port))
    )
  }

  private def storeFailure(what: String, e: StoreError): AwsBackingFailure =
    AwsBackingFailure.NotReady(s"$what (${e.code})")

  /** The `ACTIVE` graph run of `DYNAMODB#<prefix>`, whose `RUN#` entry must be `LOADED`. */
  def activeRun(port: AwsBackingPort, now: () => String): Either[AwsBackingFailure, String] = {
    val registry = port.registry(now)
    val store = LiveGraphRunStores.of(port.settings).activeStore
    for {
      run <- ActiveGraphRun
        .of(registry, store)
        .left
        .map(storeFailure("no usable ACTIVE graph run", _))
      entry <- registry
        .registryRun(store, run)
        .left
        .map(storeFailure("the ACTIVE run's registry entry was not read", _))
      _ <- entry match {
        case Some(r) if r.state == RegistryRunState.Loaded.wire => Right(())
        case _ =>
          Left(AwsBackingFailure.NotReady("the ACTIVE graph run is not LOADED (RUN_NOT_LOADED)"))
      }
    } yield run
  }

  /**
   * The backing of `config.role` over `port` (which this method closes on any failure). `runIds`
   * names the startup verification (the `checkRunId` of `LiveGraphRun.open`).
   */
  def compose(
      config: ServiceConfig,
      port: AwsBackingPort,
      clock: RuntimeClock,
      runIds: RunIdGenerator
  ): Either[AwsBackingFailure, Backing] = {
    val now = () => ApiRecords.stamp(clock.now())
    def closePort(): Unit =
      try port.close()
      catch { case NonFatal(_) => () }
    val result: Either[AwsBackingFailure, Backing] =
      try
        placeholders(port.settings) match {
          case ps if ps.nonEmpty =>
            Left(
              AwsBackingFailure.Refused(
                s"the aws backend refuses offline placeholder stores (${LiveRuntime.PlaceholderStoreCode})"
              )
            )
          case _ =>
            config.role match {
              case ServiceRole.Local =>
                Left(AwsBackingFailure.Refused("role local runs only on the local-fixture backend"))
              case ServiceRole.QueryApi | ServiceRole.QueryWorker =>
                port
                  .openRuntime(
                    runIds.nextRunId(),
                    config.runtime,
                    config.aws.useNeptune,
                    now,
                    clock
                  )
                  .left
                  .map(AwsBackingFailure.NotReady(_))
                  .map { rt =>
                    Backing(
                      stores(config, port, Some(rt.records)),
                      QueryRunner.of(rt.workflow),
                      rt.graphRunId,
                      () => { rt.release(); closePort() }
                    )
                  }
              case ServiceRole.GraphApi =>
                activeRun(port, now).map { run =>
                  Backing(stores(config, port, None), NotServed, run, () => closePort())
                }
              case ServiceRole.JobsApi | ServiceRole.EvidenceApi | ServiceRole.ExplainApi =>
                Right(Backing(stores(config, port, None), NotServed, "", () => closePort()))
            }
        }
      catch {
        case NonFatal(e) =>
          Left(
            AwsBackingFailure.NotReady(s"store composition failed (${e.getClass.getSimpleName})")
          )
      }
    if (result.isLeft) closePort()
    result
  }
}
