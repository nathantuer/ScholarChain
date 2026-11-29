package scholarchain.services.compose

import scala.jdk.CollectionConverters.*
import scala.util.Try

import com.typesafe.config.{Config, ConfigFactory, ConfigResolveOptions}
import scholarchain.core.config.{ConfigError, ConfigSource}
import scholarchain.rag.runtime.RuntimeSettings
import scholarchain.services.app.{QuerySettings, WorkerSettings}
import scholarchain.services.auth.ApiKeyEntry
import scholarchain.services.http.HttpSettings
import scholarchain.storage.config.{StorageSettings, StorageSettingsLoader}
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

  /**
   * The live AWS stores (Phase 13, SWO-1): the `scholarchain.store` section through storage's
   * `StorageSettingsLoader.loadRuntime`, composed per role by [[Backing.aws]]. Never falls back to
   * the local fakes (H13-1).
   */
  case Aws extends Backend("aws")
}

/**
 * Settings of the `aws` backend (`scholarchain.services.aws`, SERVICES.md section 6).
 *
 * @param useNeptune
 *   query-api and query-worker read graph templates from Neptune (`true`, the default) or only from
 *   the verified graph run's tables (`false`; no Neptune client is then built for the runtime).
 *   graph-api always reads Neptune (its only graph store).
 */
final case class AwsBackendSettings(useNeptune: Boolean = true)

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
 * Secrets Manager secret (D10-D2; in ECS the task definition's `secrets` entry names the secret by
 * ARN, so the deployed configuration holds no `auth.keys-secret-arn`, H13-7). No raw key is ever
 * read from configuration.
 *
 * `storage` is set exactly when `backend = aws`: the `scholarchain.store` section of the same text,
 * loaded by storage's `StorageSettingsLoader.loadRuntime` with the injected environment (the
 * `SCHOLARCHAIN_STORE_*` variables override the file, SERVICES.md section 6). The rag runtime
 * settings are read with the same environment (`SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID`,
 * `SCHOLARCHAIN_RAG_BEDROCK_REGION`).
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
    runtime: RuntimeSettings,
    storage: Option[StorageSettings] = None,
    aws: AwsBackendSettings = AwsBackendSettings()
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
      |  aws { use-neptune = true }
      |}
      |""".stripMargin

  /**
   * One storage configuration error as a services error line: the key and its environment variable
   * only (never the value, which the storage message may repeat).
   */
  def storageError(e: ConfigError): String =
    if (e.key == "(file)") "scholarchain.store: the configuration cannot be read or resolved"
    else s"${e.key} (environment variable ${e.envVar}) is missing or invalid"

  private val ArnPattern =
    "^arn:aws[a-z-]*:secretsmanager:[a-z0-9-]+:[0-9]{12}:secret:[A-Za-z0-9/_+=.@-]+$".r
  private val EnvNamePattern = "^[A-Z][A-Z0-9_]{0,63}$".r
  private val EntryKeys = Set("id", "sha256", "scopes")

  /**
   * The fixed error when `auth.keys-env` names a variable the environment does not hold. It names
   * the setting only, never the variable's name, a hash or a value.
   */
  val KeysEnvAbsent: String =
    s"$Root.auth.keys-env names an environment variable that is not set; " +
      "auth.keys is not used when keys-env is set"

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
    // Review R-P11-1D NIT-6: exactly one error per key. A missing key, a key of the wrong type and
    // a value outside its range all give the key's single message (which names the key only).
    def read[A](key: String)(f: String => A): Option[A] = Try(f(key)).toOption
    def checked[A](key: String, message: String)(f: String => A)(ok: A => Boolean): Option[A] = {
      val v = read(key)(f).filter(ok)
      if (v.isEmpty) errors += s"$Root.$key $message"
      v
    }
    def int(key: String, min: Int, max: Int): Int =
      checked(key, s"must be an integer in $min..$max")(c.getInt)(n => n >= min && n <= max)
        .getOrElse(min)
    def long(key: String, min: Long, max: Long): Long =
      checked(key, s"must be an integer in $min..$max")(c.getLong)(n => n >= min && n <= max)
        .getOrElse(min)
    def oneOf[A](key: String, wires: Vector[String])(f: String => Option[A]): Option[A] =
      checked(key, s"must be one of ${wires.mkString(", ")}")(c.getString)(f(_).isDefined)
        .flatMap(f)

    val role = oneOf("role", ServiceRole.values.toVector.map(_.wire))(ServiceRole.fromWire)
      .getOrElse(ServiceRole.QueryApi)
    val backend = oneOf("backend", Backend.values.toVector.map(_.wire))(Backend.fromWireOpt)
      .getOrElse(Backend.LocalFixture)
    val host = checked("http.host", "must be a non-blank host name or address")(c.getString)(h =>
      h.trim.nonEmpty
    ).getOrElse("")
    val http = HttpSettings(
      host,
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
    val runtime = RuntimeSettings.load(text, env) match {
      case Right(s) => s
      case Left(e) =>
        errors += s"scholarchain.rag.runtime: ${e.code}: ${e.message}"
        RuntimeSettings()
    }
    // SWO-1: the store section only for the aws backend (local-fixture never reads it).
    val storage =
      if (backend != Backend.Aws) None
      else
        StorageSettingsLoader.loadRuntime(env, ConfigSource.Text(text)) match {
          case Right(s) => Some(s)
          case Left(es) =>
            es.map(storageError).distinct.foreach(errors += _)
            None
        }
    val aws = AwsBackendSettings(
      checked("aws.use-neptune", "must be true or false")(c.getBoolean)(_ => true).getOrElse(true)
    )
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
    val rps = checked("rate-limit.requests-per-second", "must be a number in (0, 1000000]")(
      c.getDouble
    )(d => d > 0.0 && d <= 1e6)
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
      runtime,
      storage,
      aws
    )
    val es = errors.result()
    if (es.isEmpty) Right(cfg) else Left(es)
  }

  private def loadKeys(
      c: Config,
      env: Map[String, String],
      errors: collection.mutable.Builder[String, Vector[String]]
  ): Vector[ApiKeyEntry] = {
    // Review R-P11-1D MINOR-3: once `auth.keys-env` is set, the key hashes come only from that
    // variable. A set but invalid name, or a variable that is absent from the environment, is a
    // configuration error; `auth.keys` from the file is then never used (no silent fallback).
    val envSet = c.hasPathOrNull("auth.keys-env")
    val envName = Try(c.getString("auth.keys-env")).toOption.filter(n => EnvNamePattern.matches(n))
    if (envSet && envName.isEmpty)
      errors += s"$Root.auth.keys-env must be an environment variable name"
    envName.filterNot(env.contains).foreach { _ =>
      errors += ServiceConfig.KeysEnvAbsent
    }
    val fromEnv: Option[Vector[(String, String, Vector[String], Set[String])]] =
      envName.flatMap(env.get).map { json =>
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
    val raw =
      if (envSet) fromEnv.getOrElse(Vector.empty)
      else {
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
