package scholarchain.rag.runtime

/**
 * A validator for the subset of JSON Schema 2020-12 that the runtime schemas use (the `-v1.json`
 * files under `prompts/schemas`, RAG.md section 13.6): `$ref` into `$defs`, `type` (one or a list),
 * `const`, `enum`, `properties`, `required`, `additionalProperties` (boolean), `items`, `minItems`,
 * `maxItems`, `minLength`, `maxLength`, `pattern`, `minimum`, `maximum`. Any other keyword in a
 * schema is refused at construction, so a schema can never silently be checked less strictly than
 * written. Every model output is checked with it before use.
 */
final class JsonSchemaLite private (root: ujson.Value) {

  /** Every violation of `v`, with its JSON path; empty when `v` is valid. */
  def violations(v: ujson.Value): Vector[String] = check(v, root, "$")

  private def resolve(s: ujson.Value): ujson.Value =
    s.obj.get("$ref") match {
      case Some(ujson.Str(r)) if r.startsWith("#/$defs/") =>
        root("$defs")(r.stripPrefix("#/$defs/"))
      case _ => s
    }

  private def typeOk(v: ujson.Value, types: Set[String]): Boolean = v match {
    case ujson.Null => types("null")
    case ujson.Str(_) => types("string")
    case ujson.Bool(_) => types("boolean")
    case ujson.Num(n) => types("number") || (types("integer") && n.isWhole)
    case ujson.Arr(_) => types("array")
    case ujson.Obj(_) => types("object")
  }

  private def check(v: ujson.Value, s0: ujson.Value, path: String): Vector[String] = {
    val o = resolve(s0).obj
    val out = Vector.newBuilder[String]
    o.get("const").foreach(c => if (c != v) out += s"$path: must be ${c.render()}")
    o.get("enum").foreach(e => if (!e.arr.contains(v)) out += s"$path: value is not allowed")
    o.get("type").foreach { t =>
      val types = t match {
        case ujson.Arr(xs) => xs.map(_.str).toSet
        case x => Set(x.str)
      }
      if (!typeOk(v, types)) out += s"$path: must be of type ${types.toVector.sorted.mkString("|")}"
    }
    v match {
      case ujson.Num(n) =>
        o.get("minimum").foreach(m => if (n < m.num) out += s"$path: below ${m.num}")
        o.get("maximum").foreach(m => if (n > m.num) out += s"$path: above ${m.num}")
      case ujson.Str(s) =>
        val n = s.codePointCount(0, s.length)
        o.get("minLength").foreach(m => if (n < m.num) out += s"$path: shorter than ${m.num}")
        o.get("maxLength").foreach(m => if (n > m.num) out += s"$path: longer than ${m.num}")
        o.get("pattern").foreach(p => if (p.str.r.findFirstIn(s).isEmpty) out += s"$path: pattern")
      case ujson.Arr(xs) =>
        o.get("minItems").foreach(m => if (xs.size < m.num) out += s"$path: fewer than ${m.num}")
        o.get("maxItems").foreach(m => if (xs.size > m.num) out += s"$path: more than ${m.num}")
        o.get("items")
          .foreach(is => xs.zipWithIndex.foreach((x, i) => out ++= check(x, is, s"$path[$i]")))
      case ujson.Obj(m) =>
        val props = o.get("properties").map(_.obj).getOrElse(Map.empty[String, ujson.Value])
        m.foreach { (k, x) =>
          props.get(k) match {
            case Some(ps) => out ++= check(x, ps, s"$path.$k")
            case None =>
              if (o.get("additionalProperties").contains(ujson.Bool(false)))
                out += s"$path.$k: is not allowed"
          }
        }
        o.get("required")
          .foreach(_.arr.foreach { r =>
            if (!m.contains(r.str)) out += s"$path.${r.str}: is missing"
          })
      case _ =>
    }
    out.result()
  }
}

object JsonSchemaLite {

  /** Keywords the validator implements, plus annotations it ignores. */
  val Supported: Set[String] = Set(
    "$schema",
    "$id",
    "$ref",
    "$defs",
    "title",
    "description",
    "type",
    "const",
    "enum",
    "properties",
    "required",
    "additionalProperties",
    "items",
    "minItems",
    "maxItems",
    "minLength",
    "maxLength",
    "pattern",
    "minimum",
    "maximum"
  )

  private def unsupported(s: ujson.Value, path: String): Vector[String] = s match {
    case ujson.Obj(m) =>
      m.toVector.flatMap { (k, v) =>
        val here = if (Supported.contains(k)) Vector.empty else Vector(s"$path.$k")
        val nested = k match {
          case "properties" | "$defs" =>
            v.obj.toVector.flatMap((n, x) => unsupported(x, s"$path.$k.$n"))
          case "items" => unsupported(v, s"$path.$k")
          case "additionalProperties" =>
            if (v.isInstanceOf[ujson.Bool]) Vector.empty else Vector(s"$path.$k (not boolean)")
          case _ => Vector.empty
        }
        here ++ nested
      }
    case _ => Vector(s"$path (not an object)")
  }

  /** A validator for `schemaText`, refused when it uses any unsupported keyword. */
  def apply(schemaText: String): Either[String, JsonSchemaLite] =
    scala.util
      .Try(ujson.read(schemaText))
      .toEither
      .left
      .map(_ => "schema is not JSON")
      .flatMap { s =>
        val bad = unsupported(s, "$")
        if (bad.nonEmpty) Left(s"unsupported schema keywords: ${bad.mkString(", ")}")
        else Right(new JsonSchemaLite(s))
      }
}
