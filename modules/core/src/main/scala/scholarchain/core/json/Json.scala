package scholarchain.core.json

import scala.util.control.NonFatal

import scholarchain.core.validation.{Validation, ValidationError, Validator}
import upickle.core.TraceVisitor
import upickle.default.{ReadWriter, read, write, writeJs}

/**
 * JSON entry points (uPickle 4.4.3 only). Wire conventions are fixed in CONTRACTS.md section 6.
 *
 *   - `compact`: uPickle's default rendering; fields in declaration order.
 *   - `canonical`: the frozen-contract rendering: every object's keys sorted by Java `String` order
 *     (UTF-16 code units; all ScholarChain keys are ASCII), two-space indentation, a final newline.
 *     Two equal values always render to identical bytes.
 */
object Json {

  def compact[A: ReadWriter](a: A): String = write(a)

  private def sortKeys(v: ujson.Value): ujson.Value = v match {
    case ujson.Obj(fields) =>
      val sorted = fields.toVector.sortBy(_._1).map((k, x) => k -> sortKeys(x))
      ujson.Obj.from(sorted)
    case ujson.Arr(items) => ujson.Arr.from(items.map(sortKeys))
    case other => other
  }

  def canonical[A: ReadWriter](a: A): String =
    ujson.write(sortKeys(writeJs(a)), indent = 2) + "\n"

  /** Parses JSON into `A`, with the JSON path of the failure in the message. Never throws. */
  def parse[A: ReadWriter](json: String): Either[String, A] =
    try Right(read[A](json, trace = true))
    catch {
      case e: TraceVisitor.TraceException =>
        val cause = Option(e.getCause).map(c => s"${c.getClass.getSimpleName}: ${c.getMessage}")
        Left(s"JSON error at ${e.jsonPath}: ${cause.getOrElse(e.getMessage)}")
      case NonFatal(e) => Left(s"JSON error: ${e.getClass.getSimpleName}: ${e.getMessage}")
    }

  /** Parses then validates; JSON errors are reported at path `$`. */
  def parseValidated[A: ReadWriter: Validator](json: String): Either[Vector[ValidationError], A] =
    parse[A](json).left
      .map(m => Vector(ValidationError("$", m)))
      .flatMap(Validation.validate(_))
}
