package scholarchain.services

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import java.time.Instant

import scala.util.Try

import org.slf4j.LoggerFactory
import scholarchain.core.ids.RunIdGenerator
import scholarchain.rag.runtime.RuntimeClock
import scholarchain.services.compose.{
  AwsBackingFailure,
  Backend,
  Backing,
  ServiceApp,
  ServiceConfig,
  ServiceRole
}

/**
 * The single entry point of the services jar (SERVICES.md section 7). One main for every service,
 * selected by role, so the jar keeps one `Main-Class` and the image's `java -jar` entry point needs
 * no build change:
 *
 *   - configuration file: the first argument, or the environment variable
 *     `SCHOLARCHAIN_SERVICES_CONFIG` (a path; never a secret);
 *   - role: `SCHOLARCHAIN_SERVICE_ROLE` (query-api, query-worker, jobs-api, evidence-api,
 *     graph-api, explain-api, local) overrides `scholarchain.services.role`.
 *
 * Backends (`scholarchain.services.backend`):
 *
 *   - `local-fixture`: the in-memory placeholder graph (`Backing.local`); no AWS.
 *   - `aws` (Phase 13, SWO-1): the role-scoped live backing (`Backing.aws`) over the
 *     `scholarchain.store` section, loaded with this process's environment (the deployed
 *     configuration `scholarchain/services/application.aws.conf` takes the store root, graph root
 *     and Neptune endpoint from `SCHOLARCHAIN_STORE_ROOT`, `SCHOLARCHAIN_STORE_GRAPH_ROOT`,
 *     `SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT`, and the key hashes from `SCHOLARCHAIN_API_KEY_HASHES`;
 *     credentials are the ECS task role, `credentials = container`). It never falls back to the
 *     fakes (H13-1).
 *
 * Startup fails (exit 2) on an invalid configuration (a missing store variable included), a refused
 * runtime (`RuntimeWorkflow.create`: LLM planner or `planner.llm-enabled`, L9-7), an `aws` backing
 * the configuration cannot serve (role `local`, offline placeholder stores), or no configured key
 * hash (every role, the worker included, serves `/metrics` behind the `read` scope). When the `aws`
 * backing cannot be composed because a store or the ACTIVE graph run is not usable now (for example
 * `NO_ACTIVE_RUN` before the human-approved activation), the process logs one error line naming the
 * code, serves only the ops endpoints (`/healthz` 200, `/readyz` 503 `NOT_READY`), runs no worker,
 * and stays not ready until it is restarted. Error output names configuration keys and codes only,
 * never values.
 */
object Main {

  private val logger = LoggerFactory.getLogger("scholarchain.services")
  private val access = LoggerFactory.getLogger("scholarchain.services.access")

  private def fail(lines: Vector[String]): Nothing = {
    lines.foreach(l => logger.error(l))
    sys.exit(2)
  }

  /** The configuration text with the role override applied (only a known role is accepted). */
  def configText(base: String, roleOverride: Option[String]): Either[String, String] =
    roleOverride match {
      case None => Right(base)
      case Some(r) =>
        ServiceRole
          .fromWire(r)
          .toRight("SCHOLARCHAIN_SERVICE_ROLE is not a known role")
          .map(role => base + s"\nscholarchain.services.role = \"${role.wire}\"\n")
    }

  /**
   * The not-ready process (an `aws` backing that is not usable now): one error line naming the
   * reason code, then only the ops endpoints, never ready, no worker. Blocks until shutdown.
   */
  private def notReady(config: ServiceConfig, reason: String): Nothing = {
    logger.error(s"service ${config.role.wire} is not ready: aws backing not composed: $reason")
    val s = ServiceApp.notReadyServer(
      config,
      RunIdGenerator.secureRandom,
      () => Instant.now(),
      m => access.info(m)
    )
    Runtime.getRuntime.addShutdownHook(new Thread(() => s.stop()))
    s.start()
    logger.info(s"service ${config.role.wire} serving the ops endpoints only on port ${s.port}")
    Thread.currentThread().join()
    sys.exit(2)
  }

  def main(args: Array[String]): Unit = {
    val env = sys.env
    val path = args.headOption.orElse(env.get("SCHOLARCHAIN_SERVICES_CONFIG"))
    val text = path match {
      case None =>
        fail(Vector("no configuration file: pass a path or SCHOLARCHAIN_SERVICES_CONFIG"))
      case Some(p) =>
        Try(new String(Files.readAllBytes(Paths.get(p)), StandardCharsets.UTF_8)).getOrElse {
          fail(Vector("the configuration file cannot be read"))
        }
    }
    val config = configText(text, env.get("SCHOLARCHAIN_SERVICE_ROLE")).left
      .map(Vector(_))
      .flatMap(ServiceConfig.load(_, env))
      .fold(fail, identity)
    if (config.backend == Backend.LocalFixture && config.role != ServiceRole.Local)
      logger.warn("the local-fixture backend keeps state in this process only")
    // Every role serves `/metrics` behind the `read` scope (D10-D9), the worker included.
    if (config.keys.isEmpty)
      fail(Vector("no API key hashes are configured (scholarchain.services.auth)"))
    val backing = config.backend match {
      case Backend.LocalFixture =>
        Backing.local(config, RuntimeClock.System).fold(m => fail(Vector(m)), identity)
      case Backend.Aws =>
        Backing.aws(config, RuntimeClock.System) match {
          case Right(b) => b
          case Left(AwsBackingFailure.Refused(m)) => fail(Vector(s"aws backing refused: $m"))
          case Left(AwsBackingFailure.NotReady(m)) =>
            notReady(config, m)
        }
    }
    val app = new ServiceApp(
      config,
      backing,
      RunIdGenerator.secureRandom,
      () => Instant.now(),
      ms => Thread.sleep(ms),
      m => logger.info(m),
      m => access.info(m)
    )
    val server = Some(app.server(config.role))
    val worker = Option.when(
      config.role == ServiceRole.QueryWorker || config.role == ServiceRole.Local
    )(app.worker())
    Runtime.getRuntime.addShutdownHook(new Thread(() => {
      worker.foreach(_.stop())
      server.foreach(_.stop())
      app.shutdown()
      backing.close()
    }))
    server.foreach { s =>
      s.start()
      logger.info(s"service ${config.role.wire} listening on port ${s.port}")
    }
    worker match {
      case Some(w) => w.run()
      case None => Thread.currentThread().join()
    }
  }
}
