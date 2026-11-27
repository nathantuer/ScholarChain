package scholarchain.services.http

import java.io.{ByteArrayOutputStream, IOException, InputStream}
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.{
  ArrayBlockingQueue,
  BlockingQueue,
  SynchronousQueue,
  ThreadFactory,
  ThreadPoolExecutor,
  TimeUnit
}
import java.util.concurrent.atomic.AtomicInteger

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import com.sun.net.httpserver.{HttpExchange, HttpServer}
import scholarchain.core.ids.RunIdGenerator
import scholarchain.services.auth.{ApiKeys, Principal}
import scholarchain.services.resilience.RateLimiter

/**
 * HTTP settings (SERVICES.md section 6, `scholarchain.services.http`).
 *
 * @param handlerThreads
 *   the bounded pool that runs request handlers.
 * @param handlerQueue
 *   accepted exchanges waiting for a handler thread (0: none). When the pool and the queue are
 *   full, the exchange is answered at once with 429 `SERVICE_SATURATED`.
 * @param maxBodyBytes
 *   the request body size cap; a larger body is 400 `REQUEST_TOO_LARGE`, read no further.
 */
final case class HttpSettings(
    host: String,
    port: Int,
    handlerThreads: Int,
    handlerQueue: Int,
    maxBodyBytes: Int,
    backlog: Int
)

object HttpSettings {
  val Default: HttpSettings = HttpSettings("0.0.0.0", 8080, 16, 64, 65536, 0)
}

/** The handler pool's threads; a request handled on any other thread is refused (saturation). */
final class HandlerThread(r: Runnable, name: String) extends Thread(r, name)

/**
 * The HTTP server of one service (decision D10-D1: JDK `com.sun.net.httpserver`, no new
 * dependency). Per request: an `X-Request-Id` (a safe client value, else generated) and an
 * `X-Trace-Id` (a fresh `run1:` run ID, or the workflow run ID a handler returns) on every
 * response; path routing; bearer API-key authentication and scope check; a per-key rate limit; the
 * body size cap; JSON responses; one access-log line with no body, no key, no header value and no
 * question text. Every error body is fixed text with a trace ID ([[ApiError]]).
 */
final class ApiServer(
    settings: HttpSettings,
    router: Router,
    keys: ApiKeys,
    limiter: Option[RateLimiter],
    runIds: RunIdGenerator,
    accessLog: String => Unit,
    observe: (String, Int, Long) => Unit = (_, _, _) => ()
) {

  private val saturated = new java.util.concurrent.atomic.AtomicLong(0L)

  private val counter = new AtomicInteger(0)
  private val factory: ThreadFactory =
    r => {
      val t = new HandlerThread(r, s"api-handler-${counter.incrementAndGet()}")
      t.setDaemon(true)
      t
    }
  private val queue: BlockingQueue[Runnable] =
    if (settings.handlerQueue <= 0) new SynchronousQueue[Runnable]()
    else new ArrayBlockingQueue[Runnable](settings.handlerQueue)

  // CallerRunsPolicy: a refused exchange runs on the server's dispatcher thread, where the handler
  // sees a non-HandlerThread and answers 429 at once without reading the body.
  private val pool = new ThreadPoolExecutor(
    settings.handlerThreads,
    settings.handlerThreads,
    60L,
    TimeUnit.SECONDS,
    queue,
    factory,
    new ThreadPoolExecutor.CallerRunsPolicy()
  )

  private val server: HttpServer =
    HttpServer.create(new InetSocketAddress(settings.host, settings.port), settings.backlog)
  server.createContext("/", (ex: HttpExchange) => handle(ex))
  server.setExecutor(pool)

  def start(): Unit = server.start()

  /** The bound port (useful when configured as 0, an ephemeral port). */
  def port: Int = server.getAddress.getPort

  /** Handler threads running a request now (a real pool reading, for `/metrics`). */
  def activeHandlers: Int = pool.getActiveCount

  /** The handler pool size. */
  def handlerThreads: Int = settings.handlerThreads

  /** Accepted exchanges waiting for a handler thread now. */
  def queuedRequests: Int = queue.size

  /** The wait queue's capacity (0: none). */
  def queueCapacity: Int = math.max(0, settings.handlerQueue)

  /** Requests answered 429 `SERVICE_SATURATED` because the pool and queue were full. */
  def saturatedTotal: Long = saturated.get

  def stop(): Unit = {
    server.stop(0)
    pool.shutdownNow()
    ()
  }

  private def headersOf(ex: HttpExchange): (Map[String, String], Set[String]) =
    ApiServer.headerView(
      ex.getRequestHeaders.asScala.toVector.collect {
        case (k, vs) if k != null => k -> vs.asScala.toVector
      }
    )

  private def authorize(
      route: Route,
      headers: Map[String, String],
      repeated: Set[String]
  ): Either[Reply, Option[Principal]] =
    if (route.scopes.isEmpty) Right(None)
    // Review R-P11-1B NIT-2: more than one Authorization value is refused before any key is read.
    else if (repeated.contains("authorization")) Left(Reply.error(ApiServer.DuplicateHeader))
    else
      keys.authenticate(headers.get("authorization")) match {
        case Left(e) =>
          Left(Reply.Error(e, headers = Vector("WWW-Authenticate" -> ApiServer.Challenge)))
        case Right(p) if p.scopes.intersect(route.scopes).isEmpty => Left(Reply.error("FORBIDDEN"))
        case Right(p) if limiter.exists(l => !l.tryAcquire(p.keyId)) =>
          Left(Reply.Error(ErrorCatalog("RATE_LIMITED"), headers = Vector("Retry-After" -> "1")))
        case Right(p) => Right(Some(p))
      }

  private def readBody(
      ex: HttpExchange,
      method: String,
      headers: Map[String, String]
  ): Either[Reply, Array[Byte]] =
    if (method != "POST") Right(Array.emptyByteArray)
    else {
      val max = settings.maxBodyBytes
      val mediaType = headers
        .get("content-type")
        .map(_.takeWhile(_ != ';').trim.toLowerCase(Locale.ROOT))
      val declared = headers.get("content-length").map(_.trim.toLongOption)
      if (mediaType.exists(_ != "application/json")) Left(Reply.error("INVALID_CONTENT_TYPE"))
      else if (declared.exists(_.forall(_ > max))) Left(Reply.error("REQUEST_TOO_LARGE"))
      else {
        val bytes = ApiServer.readAtMost(ex.getRequestBody, max + 1)
        if (bytes.length > max) Left(Reply.error("REQUEST_TOO_LARGE")) else Right(bytes)
      }
    }

  private def handle(ex: HttpExchange): Unit = {
    val started = System.nanoTime()
    val method = ex.getRequestMethod
    val (headers, repeated) = headersOf(ex)
    val requestId =
      headers.get("x-request-id").filter(ApiServer.SafeRequestId.matches).getOrElse {
        UUID.randomUUID().toString
      }
    val traceId = runIds.nextRunId()
    var routeName = "unmatched"
    var keyId = "-"
    val reply: Reply =
      try {
        if (!Thread.currentThread().isInstanceOf[HandlerThread]) {
          saturated.incrementAndGet()
          Reply.Error(ErrorCatalog("SERVICE_SATURATED"), headers = Vector("Retry-After" -> "1"))
        } else {
          // Routing uses the raw path (review T10-2 F1): split on literal "/", then each segment
          // is decoded strictly, so an ID may carry an encoded "/" (%2F).
          val path = Option(ex.getRequestURI.getRawPath).getOrElse("")
          router.resolve(method, path) match {
            case Resolved.NotFound => Reply.error("NOT_FOUND")
            case Resolved.WrongMethod(allowed) =>
              Reply.Error(
                ErrorCatalog("METHOD_NOT_ALLOWED"),
                headers = Vector("Allow" -> allowed.mkString(", "))
              )
            case Resolved.Found(route, params) =>
              routeName = s"${route.method} ${route.template}"
              authorize(route, headers, repeated) match {
                case Left(r) => r
                case Right(principal) =>
                  principal.foreach(p => keyId = p.keyId)
                  readBody(ex, method, headers) match {
                    case Left(r) => r
                    case Right(body) =>
                      route.handler(
                        RequestContext(
                          method,
                          path,
                          headers,
                          params,
                          body,
                          requestId,
                          traceId,
                          principal,
                          QueryString.parse(Option(ex.getRequestURI.getRawQuery)),
                          repeated
                        )
                      )
                  }
              }
          }
        }
      } catch {
        case NonFatal(_) => Reply.error("INTERNAL_ERROR")
      }
    val effectiveTrace = reply.traceId.getOrElse(traceId)
    val json = "application/json; charset=utf-8"
    val (status, contentType, text) = reply match {
      case Reply.Json(s, b, _, _) => (s, json, ujson.write(b))
      case Reply.Error(e, _, _) => (e.status, json, ujson.write(e.body(effectiveTrace)))
      case Reply.Text(s, b, ct, _, _) => (s, ct, b)
    }
    try {
      val h = ex.getResponseHeaders
      h.set("Content-Type", contentType)
      h.set("Cache-Control", "no-store")
      h.set("X-Content-Type-Options", "nosniff")
      h.set("X-Request-Id", requestId)
      h.set("X-Trace-Id", effectiveTrace)
      reply.headers.foreach((k, v) => h.set(k, v))
      val bytes = text.getBytes(StandardCharsets.UTF_8)
      ex.sendResponseHeaders(status, bytes.length.toLong)
      val os = ex.getResponseBody
      try os.write(bytes)
      finally os.close()
    } catch {
      case _: IOException => () // the client went away; nothing to answer
    } finally ex.close()
    val nanos = System.nanoTime() - started
    val ms = nanos / 1000000L
    try observe(routeName, status, nanos)
    catch { case NonFatal(_) => () }
    val m = if (ApiServer.KnownMethods.contains(method)) method else "OTHER"
    accessLog(
      s"access method=$m route=\"$routeName\" status=$status durationMs=$ms " +
        s"requestId=$requestId traceId=$effectiveTrace keyId=$keyId"
    )
  }
}

object ApiServer {

  /** A client `X-Request-Id` is kept only when it matches this; otherwise one is generated. */
  val SafeRequestId: scala.util.matching.Regex = "^[A-Za-z0-9._-]{1,64}$".r

  val Challenge: String = "Bearer realm=\"scholarchain\""

  private val KnownMethods = Set("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS")

  /**
   * The 400 code for a request that sends `Authorization` (on an authenticated route) or
   * `Idempotency-Key` (on `POST /v1/query`) more than once (review R-P11-1B NIT-2).
   */
  val DuplicateHeader: String = "DUPLICATE_HEADER"

  /**
   * The headers a handler sees (review R-P11-1B NIT-2; SERVICES.md section 2): names in lower case
   * with the first value of each name, and the set of lower-case names that arrived with more than
   * one value (separate header lines, counted across every spelling of the name). One line whose
   * value contains a comma is one value. Only `Authorization` and `Idempotency-Key` are refused
   * when repeated; every other header keeps its first value.
   */
  def headerView(raw: Vector[(String, Vector[String])]): (Map[String, String], Set[String]) = {
    val byName = raw
      .groupBy(_._1.toLowerCase(Locale.ROOT))
      .map((k, group) => k -> group.flatMap(_._2).filter(_ != null))
    val first = byName.collect { case (k, vs) if vs.nonEmpty => k -> vs.head }
    val repeated = byName.collect { case (k, vs) if vs.size > 1 => k }.toSet
    (first, repeated)
  }

  /** Reads at most `limit` bytes. */
  def readAtMost(in: InputStream, limit: Int): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    val buf = new Array[Byte](8192)
    var total = 0
    var n = 0
    while (total < limit && { n = in.read(buf, 0, math.min(buf.length, limit - total)); n } > 0) {
      out.write(buf, 0, n)
      total += n
    }
    out.toByteArray
  }
}
