package scholarchain.tests.services

import java.nio.charset.StandardCharsets

import scholarchain.tests.services.ApiHarness.Res

/**
 * Work order T10-2 item 3: an independent reader of the services' OpenAPI document (JSON subset of
 * YAML, read with ujson) and a small structural schema checker: `$ref`, `type`, `nullable`, `enum`
 * (including `null`), `required`, `properties`, `additionalProperties: false`, `items`, `allOf`,
 * `pattern`, `minLength`/`maxLength`, `minimum`/`maximum`, `maxItems`. It checks every observed
 * response against the documented operation, status and schema.
 */
object OpenApiShapes {

  val Resource = "/openapi/scholarchain-v1.yaml"

  lazy val raw: String = {
    val in = getClass.getResourceAsStream(Resource)
    require(in != null, s"$Resource is not on the test classpath")
    try new String(in.readAllBytes(), StandardCharsets.UTF_8)
    finally in.close()
  }

  lazy val doc: ujson.Value = ujson.read(raw)

  def resolve(v: ujson.Value): ujson.Value =
    v.objOpt.flatMap(_.get("$ref")).flatMap(_.strOpt) match {
      case Some(ref) =>
        resolve(ref.stripPrefix("#/").split("/").foldLeft(doc)((cur, k) => cur(k)))
      case None => v
    }

  /** (method, template, operation) for every documented operation. */
  lazy val operations: Vector[(String, String, ujson.Value)] =
    doc("paths").obj.toVector.flatMap { (p, item) =>
      item.obj.toVector.map((m, op) => (m.toUpperCase(java.util.Locale.ROOT), p, op))
    }

  def opId(op: ujson.Value): String = op("operationId").str

  /** The documented operation of a concrete request path (query string ignored). */
  def operationOf(method: String, path: String): Option[(String, ujson.Value)] = {
    val parts = path.takeWhile(_ != '?').split("/", -1).toVector.drop(1)
    operations.collectFirst {
      case (m, t, op) if m == method && {
            val ts = t.split("/", -1).toVector.drop(1)
            ts.size == parts.size && ts
              .zip(parts)
              .forall((a, b) => (a.startsWith("{") && b.nonEmpty) || a == b)
          } =>
        (t, op)
    }
  }

  def statuses(op: ujson.Value): Set[Int] = op("responses").obj.keySet.map(_.toInt).toSet

  def errorCodes(op: ujson.Value): Set[String] =
    op.obj.get("x-error-codes").toVector.flatMap(_.arr.map(_.str)).toSet ++
      doc("x-path-errors").arr.map(_.str).toSet

  lazy val catalog: Map[String, (Int, Boolean, String)] =
    doc("x-error-catalog").obj.toMap.map((k, v) =>
      k -> (v("status").num.toInt, v("retryable").bool, v("message").str)
    )

  /** Structural check of `v` against `schema`; the list of violations (empty: valid). */
  def check(schema0: ujson.Value, v: ujson.Value, at: String = "$"): Vector[String] = {
    val schema = resolve(schema0)
    val s = schema.objOpt.getOrElse(collection.mutable.LinkedHashMap.empty[String, ujson.Value])
    val nullable = s.get("nullable").exists(_.boolOpt.contains(true))
    val enumOk = s.get("enum").forall(e => e.arr.contains(v))
    if (v == ujson.Null) {
      if (nullable || s.get("enum").exists(_.arr.contains(ujson.Null)) || s.isEmpty) Vector.empty
      else Vector(s"$at: null not allowed")
    } else {
      val all = s.get("allOf").toVector.flatMap(_.arr).flatMap(x => check(x, v, at))
      val typed: Vector[String] = s.get("type").flatMap(_.strOpt) match {
        case Some("object") =>
          v.objOpt match {
            case None => Vector(s"$at: expected object")
            case Some(o) =>
              val props = s.get("properties").flatMap(_.objOpt).map(_.toMap).getOrElse(Map.empty)
              val req = s.get("required").toVector.flatMap(_.arr.map(_.str))
              val missing = req.filterNot(o.contains).map(k => s"$at: missing required '$k'")
              val closed = s.get("additionalProperties").exists(_.boolOpt.contains(false))
              val extra =
                if (closed) o.keys.filterNot(props.contains).map(k => s"$at: undocumented '$k'")
                else Vector.empty
              val addl =
                s.get("additionalProperties").filter(_.objOpt.isDefined).toVector.flatMap { as =>
                  o.toVector
                    .filterNot((k, _) => props.contains(k))
                    .flatMap((k, x) => check(as, x, s"$at.$k"))
                }
              val nested = o.toVector.flatMap((k, x) =>
                props.get(k).toVector.flatMap(ps => check(ps, x, s"$at.$k"))
              )
              missing ++ extra ++ addl ++ nested
          }
        case Some("array") =>
          v.arrOpt match {
            case None => Vector(s"$at: expected array")
            case Some(xs) =>
              val max = s.get("maxItems").map(_.num.toInt)
              val min = s.get("minItems").map(_.num.toInt)
              max.filter(xs.size > _).map(m => s"$at: more than $m items").toVector ++
                min.filter(xs.size < _).map(m => s"$at: fewer than $m items").toVector ++
                s.get("items")
                  .toVector
                  .flatMap(is =>
                    xs.toVector.zipWithIndex.flatMap((x, i) => check(is, x, s"$at[$i]"))
                  )
          }
        case Some("string") =>
          v.strOpt match {
            case None => Vector(s"$at: expected string")
            case Some(str) =>
              s.get("pattern")
                .map(_.str)
                .filterNot(p => p.r.findFirstIn(str).isDefined)
                .map(p => s"$at: '$str' does not match $p")
                .toVector ++
                s.get("maxLength")
                  .map(_.num.toInt)
                  .filter(str.length > _)
                  .map(m => s"$at: longer than $m")
                  .toVector ++
                s.get("minLength")
                  .map(_.num.toInt)
                  .filter(str.length < _)
                  .map(m => s"$at: shorter than $m")
                  .toVector
          }
        case Some("integer") =>
          v.numOpt match {
            case Some(n) if n.isWhole =>
              s.get("minimum").map(_.num).filter(n < _).map(m => s"$at: below $m").toVector ++
                s.get("maximum").map(_.num).filter(n > _).map(m => s"$at: above $m").toVector
            case _ => Vector(s"$at: expected integer")
          }
        case Some("number") =>
          if (v.numOpt.isDefined) Vector.empty else Vector(s"$at: expected number")
        case Some("boolean") =>
          if (v.boolOpt.isDefined) Vector.empty else Vector(s"$at: expected boolean")
        case _ => Vector.empty
      }
      all ++ typed ++ (if (enumOk) Vector.empty else Vector(s"$at: $v not in enum"))
    }
  }

  /**
   * Every violation of one observed response: the route and status are documented, the code of an
   * error is documented for the operation and has the catalog status, message and retryable flag,
   * the trace ID is a `run1:` ID equal to `X-Trace-Id`, and a JSON body validates against the
   * documented schema.
   */
  def violations(method: String, path: String, r: Res): Vector[String] =
    operationOf(method, path) match {
      case None =>
        // An undocumented path: only the path errors are allowed.
        if (r.status == 404 || r.status == 405)
          errorBody(r, doc("x-path-errors").arr.map(_.str).toSet)
        else Vector(s"$method $path: undocumented route answered ${r.status}")
      case Some((_, op)) =>
        val tag = s"$method $path ${r.status}"
        if (r.status == 405 || (r.status == 404 && r.code == "NOT_FOUND"))
          errorBody(r, errorCodes(op))
        else if (!statuses(op).contains(r.status)) Vector(s"$tag: status not documented")
        else {
          val resp = resolve(op("responses")(r.status.toString))
          val content = resp.obj.get("content").map(_.obj)
          val json = content.flatMap(_.get("application/json"))
          val ctype = r.header("Content-Type").getOrElse("")
          val schemaErrors = json match {
            case Some(m) =>
              (if (!ctype.startsWith("application/json")) Vector(s"$tag: content type $ctype")
               else Vector.empty) ++ check(m("schema"), r.body).map(e => s"$tag: $e")
            case None =>
              val texts = content.toVector.flatMap(_.keys)
              if (texts.contains(ctype)) Vector.empty else Vector(s"$tag: content type $ctype")
          }
          val errs =
            if (r.status >= 400) errorBody(r, errorCodes(op)).map(e => s"$tag: $e")
            else Vector.empty
          val trace = r.header("X-Trace-Id").getOrElse("")
          val traceOk =
            if (trace.startsWith("run1:")) Vector.empty else Vector(s"$tag: X-Trace-Id '$trace'")
          schemaErrors ++ errs ++ traceOk
        }
    }

  /** Error body checks: documented code, catalog text, trace ID. */
  def errorBody(r: Res, allowed: Set[String]): Vector[String] = {
    val b = r.body
    if (b.objOpt.isEmpty) Vector(s"error body is not JSON: ${r.raw.take(200)}")
    else {
      val code = r.code
      val trace = b.obj.get("traceId").flatMap(_.strOpt).getOrElse("")
      Vector(
        Option.when(!allowed.contains(code))(s"code $code not documented for the operation"),
        Option.when(!catalog.get(code).exists(_._1 == r.status))(
          s"code $code has status ${r.status}, catalog ${catalog.get(code).map(_._1)}"
        ),
        Option.when(!catalog.get(code).exists(_._3 == b("message").strOpt.getOrElse("")))(
          s"code $code message is not the catalog text"
        ),
        Option.when(
          !catalog.get(code).exists(c => b.obj.get("retryable").contains(ujson.Bool(c._2)))
        )(
          s"code $code retryable flag differs from the catalog"
        ),
        Option.when(!trace.startsWith("run1:"))(s"traceId '$trace' is not a run1: ID"),
        Option.when(!r.header("X-Trace-Id").contains(trace))(
          s"traceId '$trace' differs from X-Trace-Id ${r.header("X-Trace-Id")}"
        )
      ).flatten ++ check(doc("components")("schemas")("Error"), b)
    }
  }
}
