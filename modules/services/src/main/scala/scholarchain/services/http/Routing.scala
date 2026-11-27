package scholarchain.services.http

import scholarchain.services.auth.{Principal, Scope}

/**
 * One request as a route handler sees it. `path` is the raw (percent-encoded) request path;
 * `headers` keys are lower case (first value only; `repeatedHeaders` names, in lower case, every
 * header that arrived with more than one value); `params` are the strictly decoded path parameters
 * of the route template (a parameter that cannot be decoded is absent); `body` is at most the
 * configured size cap. `traceId` is this request's `run1:` trace ID (a handler that starts a
 * workflow uses its own run ID instead, through [[Reply.traceId]]). `query` holds the decoded
 * query-string parameters, every value of each name in order; `None` when the query string is
 * malformed (bad percent-encoding or not UTF-8): a handler that reads parameters refuses it with
 * 400.
 */
final case class RequestContext(
    method: String,
    path: String,
    headers: Map[String, String],
    params: Map[String, String],
    body: Array[Byte],
    requestId: String,
    traceId: String,
    principal: Option[Principal],
    query: Option[Map[String, Vector[String]]] = Some(Map.empty),
    repeatedHeaders: Set[String] = Set.empty
) {
  def header(name: String): Option[String] = headers.get(name.toLowerCase(java.util.Locale.ROOT))

  /** True when the header arrived with more than one value (review R-P11-1B NIT-2). */
  def repeated(name: String): Boolean =
    repeatedHeaders.contains(name.toLowerCase(java.util.Locale.ROOT))
}

object QueryString {

  /**
   * The parameters of a raw query string (`a=1&b=x%2Cy`): names and values percent-decoded as UTF-8
   * (`+` is a space); `None` when any part cannot be decoded. Empty parts are skipped.
   */
  def parse(raw: Option[String]): Option[Map[String, Vector[String]]] =
    raw.filter(_.nonEmpty) match {
      case None => Some(Map.empty)
      case Some(q) =>
        val parts = q.split("&", -1).toVector.filter(_.nonEmpty).map { p =>
          val i = p.indexOf('=')
          if (i < 0) (decode(p), Some(""))
          else (decode(p.substring(0, i)), decode(p.substring(i + 1)))
        }
        if (parts.exists((k, v) => k.isEmpty || v.isEmpty)) None
        else
          Some(
            parts
              .map((k, v) => (k.get, v.get))
              .foldLeft(Map.empty[String, Vector[String]]) { case (m, (k, v)) =>
                m.updated(k, m.getOrElse(k, Vector.empty) :+ v)
              }
          )
    }

  private def decode(s: String): Option[String] = {
    val bytes = new java.io.ByteArrayOutputStream()
    var i = 0
    var ok = true
    while (ok && i < s.length) {
      val c = s.charAt(i)
      if (c == '%') {
        val hex = if (i + 3 <= s.length) s.substring(i + 1, i + 3) else ""
        if (hex.length == 2 && hex.forall(h => Character.digit(h, 16) >= 0)) {
          bytes.write(Integer.parseInt(hex, 16))
          i += 3
        } else ok = false
      } else if (c == '+') { bytes.write(' '.toInt); i += 1 }
      else if (c > 0x7f) ok = false
      else { bytes.write(c.toInt); i += 1 }
    }
    if (!ok) None
    else {
      val decoder = java.nio.charset.StandardCharsets.UTF_8
        .newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
      scala.util
        .Try(decoder.decode(java.nio.ByteBuffer.wrap(bytes.toByteArray)).toString)
        .toOption
    }
  }
}

/** A handler's answer: a JSON body or an [[ApiError]], plus optional trace ID and headers. */
sealed trait Reply {
  def traceId: Option[String]
  def headers: Vector[(String, String)]
}

object Reply {
  final case class Json(
      status: Int,
      body: ujson.Value,
      traceId: Option[String] = None,
      headers: Vector[(String, String)] = Vector.empty
  ) extends Reply

  final case class Error(
      error: ApiError,
      traceId: Option[String] = None,
      headers: Vector[(String, String)] = Vector.empty
  ) extends Reply

  /** A plain-text body (`/metrics` only) with its content type. */
  final case class Text(
      status: Int,
      body: String,
      contentType: String,
      traceId: Option[String] = None,
      headers: Vector[(String, String)] = Vector.empty
  ) extends Reply

  def error(code: String): Reply = Error(ErrorCatalog(code))
}

/** A path template segment: a literal or a named parameter (`{name}`). */
enum Segment {
  case Literal(text: String)
  case Param(name: String)
}

/**
 * One route: method, template (for example `/v1/jobs/{jobId}`), the scopes that may call it (empty:
 * public, the ops endpoints only), and the handler. Routes are thin: a handler parses the request
 * and calls an application service (`scholarchain.services.app`); no retrieval logic lives here.
 */
final case class Route(
    method: String,
    template: String,
    scopes: Set[Scope],
    handler: RequestContext => Reply
) {
  val segments: Vector[Segment] = Router.split(template).map { s =>
    if (s.startsWith("{") && s.endsWith("}")) Segment.Param(s.substring(1, s.length - 1))
    else Segment.Literal(s)
  }

  /**
   * Matches the raw (still percent-encoded) segments of a request path (review T10-2 F1). A literal
   * matches a segment whose strict decoding equals it; a parameter matches any non-empty raw
   * segment, so an ID may carry an encoded `/` (`%2F`) and still fill exactly one segment. A
   * parameter whose segment cannot be decoded strictly ([[PathSegment.decode]]) is left out of the
   * result: every handler then refuses the missing ID with its own 400 code, as for any malformed
   * ID.
   */
  def matchPath(parts: Vector[String]): Option[Map[String, String]] =
    if (parts.size != segments.size) None
    else {
      val pairs = segments.zip(parts)
      if (
        pairs.forall {
          case (Segment.Literal(l), p) => PathSegment.decode(p).contains(l)
          case (Segment.Param(_), p) => p.nonEmpty
        }
      )
        Some(pairs.collect {
          case (Segment.Param(n), p) if PathSegment.decode(p).isDefined =>
            n -> PathSegment.decode(p).get
        }.toMap)
      else None
    }
}

/**
 * Strict percent-encoding of one path segment (RFC 3986 section 3.3; review T10-2 F1). Clients
 * percent-encode `/` (as `%2F`) and `%` inside a node, evidence, query or job ID; the server splits
 * the raw path on literal `/` first, then decodes each segment.
 */
object PathSegment {

  /**
   * The decoded segment: `%XX` triplets as bytes, decoded as UTF-8 (`+` stays `+`). `None` when a
   * `%` is not followed by two hex digits, when a raw character is outside printable ASCII, or when
   * the bytes are not valid UTF-8. Decoding happens once: `%252F` is the text `%2F`, never `/`.
   */
  def decode(s: String): Option[String] = {
    val bytes = new java.io.ByteArrayOutputStream()
    var i = 0
    var ok = true
    while (ok && i < s.length) {
      val c = s.charAt(i)
      if (c == '%') {
        val hex = if (i + 3 <= s.length) s.substring(i + 1, i + 3) else ""
        if (hex.length == 2 && hex.forall(h => Character.digit(h, 16) >= 0)) {
          bytes.write(Integer.parseInt(hex, 16))
          i += 3
        } else ok = false
      } else if (c <= 0x20 || c >= 0x7f) ok = false
      else { bytes.write(c.toInt); i += 1 }
    }
    if (!ok) None
    else {
      val decoder = java.nio.charset.StandardCharsets.UTF_8
        .newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
      scala.util
        .Try(decoder.decode(java.nio.ByteBuffer.wrap(bytes.toByteArray)).toString)
        .toOption
    }
  }

  private val Unencoded: Set[Char] =
    (('A' to 'Z') ++ ('a' to 'z') ++ ('0' to '9') ++ "-._~:@").toSet

  /** The segment form of an ID: every byte outside `A-Z a-z 0-9 - . _ ~ : @` as `%XX`. */
  def encode(s: String): String = {
    val sb = new StringBuilder
    s.getBytes(java.nio.charset.StandardCharsets.UTF_8).foreach { b =>
      val c = (b & 0xff).toChar
      if (Unencoded.contains(c)) sb.append(c) else sb.append(f"%%${b & 0xff}%02X")
    }
    sb.toString
  }
}

/** Outcome of [[Router.resolve]]. */
enum Resolved {
  case Found(route: Route, params: Map[String, String])
  case WrongMethod(allowed: Vector[String])
  case NotFound
}

/** Path-based routing (`/v1/...` versioned paths and the ops endpoints). */
final class Router(val routes: Vector[Route]) {

  /**
   * Resolves a raw (still percent-encoded) request path: split on literal `/`, then each segment
   * matched as [[Route.matchPath]] describes. An unencoded `/` inside an ID adds a segment, so it
   * matches no route.
   */
  def resolve(method: String, path: String): Resolved = {
    val parts = Router.split(path)
    val matching = routes.flatMap(r => r.matchPath(parts).map(p => (r, p)))
    matching.find(_._1.method == method) match {
      case Some((r, p)) => Resolved.Found(r, p)
      case None if matching.nonEmpty => Resolved.WrongMethod(matching.map(_._1.method).distinct)
      case None => Resolved.NotFound
    }
  }
}

object Router {

  /** The segments after the leading `/`; a trailing `/` leaves an empty last segment (no match). */
  def split(path: String): Vector[String] = path.split("/", -1).toVector.drop(1)
}
