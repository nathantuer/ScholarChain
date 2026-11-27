package scholarchain.services.compose

import scala.jdk.CollectionConverters.*
import scala.util.Try

import com.typesafe.config.{Config, ConfigFactory, ConfigResolveOptions}
import scholarchain.rag.runtime.RuntimeSettings
import scholarchain.services.app.{QuerySettings, WorkerSettings}
import scholarchain.services.auth.ApiKeyEntry
import scholarchain.services.http.HttpSettings
import scholarchain.storage.repo.{ApiIdempotency, JobSettings}

/** The service a process runs (one main, selected by role; SERVICES.md section 7). */
enum ServiceRole(val wire: String) {
  case QueryApi extends ServiceRole("query-api")
  case QueryWorker extends ServiceRole("query-worker")
  case JobsApi extends ServiceRole("jobs-api")

  /** The Evidence API (and the ops endpoints). */
  case EvidenceApi extends ServiceRole("evidence-api")

  /** The Graph exploration API (and the ops endpoints). */
  case GraphApi extends ServiceRole("graph-api")

  /** The Explain and audit API (and the ops endpoints). */
  case ExplainApi extends ServiceRole("explain-api")

  /** Every route and the worker in one process: the only role of the local fixture backend. */
  case Local extends ServiceRole("local")
}

object ServiceRole {
  def fromWire(s: String): Option[ServiceRole] = values.find(_.wire == s)
}

/** Where the runtime's stores come from. */
enum Backend(val wire: String) {

  /** The in-memory placeholder graph and storage fakes ([[LocalFixture]]); no AWS, no network. */
  case LocalFixture extends Backend("local-fixture")

  /** The AWS stores: not wired in Phase 10 (AWS integration deferred); startup refuses it. */
  case Aws extends Backend("aws")
}

final case class RateLimitSettings(requestsPerSecond: Double, burst: Int)
final case class BreakerSettings(failureThreshold: Int, openMillis: Long)
final case class StoreCallSettings(
    timeoutMillis: Long,
    retries: Int,
    backoffMillis: Long,
    threads: Int
)

/**
 * The services configuration (`scholarchain.services`, SERVICES.md section 6), with the rag runtime
 * settings (`scholarchain.rag.runtime`) read from the same text by `RuntimeSettings.load`, which
 * refuses `planner.llm-enabled = true` (L9-7).
 *
 * API keys: only SHA-256 hashes, from `auth.keys` (local and tests) or, when deployed, from the
 * environment variable named by `auth.keys-env`, which the container platform fills from the
 * Secrets Manager secret `auth.keys-secret-arn` (D10-D2). No raw key is ever read from
 * configuration.
 */
final case class ServiceConfig(
    role: ServiceRole,
    backend: Backend,
    http: HttpSettings,
    keys: Vector[ApiKeyEntry],
    keysSecretArn: Option[String],
    rateLimit: RateLimitSettings,
    breaker: BreakerSettings,
    store: StoreCallSettings,
    query: QuerySettings,
    workflowThreads: Int,
    idempotencyRetentionSeconds: Long,
    jobs: JobSettings,
    worker: WorkerSettings,
    runtime: RuntimeSettings
)

object ServiceConfig {

  val Root: String = "scholarchain.services"

  /** Defaults (documented in SERVICES.md section 6); a configuration file overrides any of them. */
  val Defaults: String =
    """scholarchain.services {
      |  role = "query-api"
      |  backend = "local-fixture"
      |  http { host = "0.0.0.0", port = 8080, handler-threads = 16, handler-queue = 64,
      |         max-body-bytes = 65536, backlog = 0 }
      |  auth { keys = [] }
      |  rate-limit { requests-per-second = 20, burst = 40 }
      |  breaker { failure-threshold = 5, open-ms = 30000 }
      |  store { timeout-ms = 5000, retries = 1, backoff-ms = 100, threads = 16 }
      |  query { sync-timeout-ms = 30000, in-progress-stale-ms = 120000, workflow-threads = 4 }
      |  idempotency { retention-seconds = 86400 }
      |  jobs { buckets = 4, lease-ms = 60000, hint-retention-seconds = 1209600,
      |         skew-allowance-ms = 300000 }
      |  worker { poll-ms = 1000, max-poll-ms = 10000, claim-page-size = 10,
      |           job-timeout-ms = 120000, progress-ms = 500, renew-ms = 20000,
      |           final-write-attempts = 3 }
      |}
      |""".stripMargin

  private val ArnPattern =
    "^arn:aws[a-z-]*:secretsmanager:[a-z0-9-]+:[0-9]{12}:secret:[A-Za-z0-9/_+=.@-]+$".r
  private val EnvNamePattern = "^[A-Z][A-Z0-9_]{0,63}$".r
  private val EntryKeys = Set("id", "sha256", "scopes")

  /**
   * Reads the configuration text (no system properties, no `${?VAR}` environment substitution) and
   * the injected environment (only the variable named by `auth.keys-env` is read). Every error is
   * collected; no error repeats a key, a hash or a secret value.
   */
  def load(text: String, env: Map[String, String]): Either[Vector[String], ServiceConfig] =
    Try(
      ConfigFactory
        .parseString(text)
        .withFallback(ConfigFactory.parseString(Defaults))
        .resolve(ConfigResolveOptions.noSystem())
    ).toEither.left
      .map(e => Vector(s"configuration does not parse: ${e.getClass.getSimpleName}"))
      .flatMap(c => build(c, text, env))

  private def build(
      root: Config,
      text: String,
      env: Map[String, String]
  ): Either[Vector[String], ServiceConfig] = {
    val c = root.getConfig(Root)
    val errors = Vector.newBuilder[String]
    def get[A](key: String)(f: String => A): Option[A] =
      Try(f(key)).toOption.orElse { errors += s"$Root.$key is missing or has the wrong type"; None }
    def int(key: String, min: Int, max: Int): Int =
      get(key)(c.getInt).filter(n => n >= min && n <= max).getOrElse {
        errors += s"$Root.$key must be an integer in $min..$max"; min
      }
    def long(key: String, min: Long, max: Long): Long =
      get(key)(c.getLong).filter(n => n >= min && n <= max).getOrElse {
        errors += s"$Root.$key must be an integer in $min..$max"; min
      }
    def str(key: String): String = get(key)(c.getString).getOrElse("")

    val role = ServiceRole.fromWire(str("role")).getOrElse {
      errors += s"$Root.role must be one of ${ServiceRole.values.map(_.wire).mkString(", ")}"
      ServiceRole.QueryApi
    }
    val backend = Backend.fromWireOpt(str("backend")).getOrElse {
      errors += s"$Root.backend must be one of ${Backend.values.map(_.wire).mkString(", ")}"
      Backend.LocalFixture
    }
    val http = HttpSettings(
      str("http.host"),
      int("http.port", 0, 65535),
      int("http.handler-threads", 1, 512),
      int("http.handler-queue", 0, 10000),
      int("http.max-body-bytes", 1024, 1048576),
      int("http.backlog", 0, 10000)
    )
    val arn = Try(c.getString("auth.keys-secret-arn")).toOption.filter(_.nonEmpty)
    arn.filterNot(a => ArnPattern.matches(a)).foreach { _ =>
      errors += s"$Root.auth.keys-secret-arn must be a Secrets Manager secret ARN"
    }
    val keys = loadKeys(c, env, errors)
    val runtime = RuntimeSettings.load(text) match {
      case Right(s) => s
      case Left(e) =>
        errors += s"scholarchain.rag.runtime: ${e.code}: ${e.message}"
        RuntimeSettings()
    }
    val jobs = JobSettings(
      int("jobs.buckets", 1, 64),
      long("jobs.lease-ms", 1000L, 900000L),
      long("jobs.hint-retention-seconds", 86400L, 365L * 86400L),
      long("jobs.skew-allowance-ms", 1000L, 3600000L)
    )
    val syncTimeout = long("query.sync-timeout-ms", 1L, 600000L)
    val stale = long("query.in-progress-stale-ms", 2L, 86400000L)
    if (stale <= syncTimeout)
      errors += s"$Root.query.in-progress-stale-ms must exceed sync-timeout-ms"
    val w = (
      long("worker.poll-ms", 1L, 600000L),
      long("worker.max-poll-ms", 1L, 3600000L),
      int("worker.claim-page-size", 1, 1000),
      long("worker.job-timeout-ms", 1L, 3600000L),
      long("worker.progress-ms", 1L, 600000L),
      long("worker.renew-ms", 1L, 900000L),
      int("worker.final-write-attempts", 1, 10)
    )
    if (w._2 < w._1) errors += s"$Root.worker.max-poll-ms must be at least poll-ms"
    if (w._6 < w._5) errors += s"$Root.worker.renew-ms must be at least progress-ms"
    if (w._6 >= jobs.leaseMillis) errors += s"$Root.worker.renew-ms must be below jobs.lease-ms"
    val retention = long(
      "idempotency.retention-seconds",
      ApiIdempotency.MinRetentionSeconds,
      ApiIdempotency.MaxRetentionSeconds
    )
    val rps = get("rate-limit.requests-per-second")(c.getDouble).filter(d => d > 0.0 && d <= 1e6)
    if (rps.isEmpty) errors += s"$Root.rate-limit.requests-per-second must be positive"
    val cfg = ServiceConfig(
      role,
      backend,
      http,
      keys,
      arn,
      RateLimitSettings(rps.getOrElse(1.0), int("rate-limit.burst", 1, 100000)),
      BreakerSettings(
        int("breaker.failure-threshold", 1, 1000),
        long("breaker.open-ms", 1L, 3600000L)
      ),
      StoreCallSettings(
        long("store.timeout-ms", 1L, 600000L),
        int("store.retries", 0, 5),
        long("store.backoff-ms", 0L, 60000L),
        int("store.threads", 1, 512)
      ),
      QuerySettings(syncTimeout, math.max(stale, syncTimeout + 1L)),
      int("query.workflow-threads", 1, 512),
      retention,
      jobs,
      WorkerSettings(
        w._1,
        math.max(w._1, w._2),
        w._3,
        w._4,
        w._5,
        math.max(w._5, w._6),
        w._7
      ),
      runtime
    )
    val es = errors.result()
    if (es.isEmpty) Right(cfg) else Left(es)
  }

  private def loadKeys(
      c: Config,
      env: Map[String, String],
      errors: collection.mutable.Builder[String, Vector[String]]
  ): Vector[ApiKeyEntry] = {
    val envName = Try(c.getString("auth.keys-env")).toOption.filter(_.nonEmpty)
    envName.filterNot(n => EnvNamePattern.matches(n)).foreach { _ =>
      errors += s"$Root.auth.keys-env must be an environment variable name"
    }
    val fromEnv: Option[Vector[(String, String, Vector[String], Set[String])]] =
      envName.filter(n => EnvNamePattern.matches(n)).flatMap(env.get).map { json =>
        Try(ujson.read(json)).toOption match {
          case Some(ujson.Arr(xs)) =>
            xs.toVector.map {
              case ujson.Obj(m) =>
                (
                  m.get("id").flatMap(_.strOpt).getOrElse(""),
                  m.get("sha256").flatMap(_.strOpt).getOrElse(""),
                  m.get("scopes").flatMap(_.arrOpt).toVector.flatten.flatMap(_.strOpt),
                  m.keySet.toSet
                )
              case _ => ("", "", Vector.empty, Set.empty[String])
            }
          case _ =>
            errors += s"the API key environment variable is not a JSON array of key entries"
            Vector.empty
        }
      }
    val raw = fromEnv.getOrElse {
      Try(c.getConfigList("auth.keys").asScala.toVector).toOption
        .getOrElse {
          errors += s"$Root.auth.keys must be a list of {id, sha256, scopes}"
          Vector.empty
        }
        .map { k =>
          (
            Try(k.getString("id")).getOrElse(""),
            Try(k.getString("sha256")).getOrElse(""),
            Try(k.getStringList("scopes").asScala.toVector).getOrElse(Vector.empty),
            k.root().keySet().asScala.toSet
          )
        }
    }
    val entries = raw.flatMap { (id, sha, scopes, fields) =>
      if (!fields.subsetOf(EntryKeys)) {
        errors += s"$Root.auth.keys entries may hold only id, sha256 and scopes (never a raw key)"
        None
      } else
        ApiKeyEntry.validated(id, sha, scopes) match {
          case Left(m) => errors += m; None
          case Right(e) => Some(e)
        }
    }
    if (entries.map(_.id).distinct.size != entries.size) errors += "API key ids must be distinct"
    entries
  }
}

object Backend {
  def fromWireOpt(s: String): Option[Backend] = values.find(_.wire == s)
}
