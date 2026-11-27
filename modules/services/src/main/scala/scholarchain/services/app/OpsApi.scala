package scholarchain.services.app

import scholarchain.services.http.{Reply, RequestContext}

/**
 * Operations endpoints on every service (README Phase 10 "Operations endpoints"; SERVICES.md
 * section 2). `/healthz`: the process is alive and serving (no dependency is called). `/readyz`:
 * the dependencies were wired at startup and every circuit breaker is closed; otherwise 503
 * `NOT_READY`. Neither reveals configuration, keys, versions or dependency names. `/metrics`
 * (D10-D9, `read` scope) is [[MetricsApi]].
 */
final class OpsApi(ready: () => Boolean) {

  val healthz: RequestContext => Reply = _ => Reply.Json(200, ujson.Obj("status" -> "ok"))

  val readyz: RequestContext => Reply = _ =>
    if (ready()) Reply.Json(200, ujson.Obj("status" -> "ready"))
    else Reply.error("NOT_READY")
}
