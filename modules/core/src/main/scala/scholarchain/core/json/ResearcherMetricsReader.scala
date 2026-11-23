package scholarchain.core.json

import scala.util.Try

import scholarchain.core.model.{ResearcherMetrics, ResearcherMetricsV2}
import scholarchain.core.validation.{GraphValidators, ValidationError, Validators}

/**
 * Reader of `ResearcherMetrics` records of every supported schema version (CONTRACTS.md sections
 * 5.14 and 9.1; approved 2026-11-21 (G6-0, DP-4/DP-6)). It dispatches on `schemaVersion` and keeps
 * one codec per version: 1 gives [[ResearcherMetrics]] (Left), 2 gives [[ResearcherMetricsV2]]
 * (Right). Any other version, or a missing or non-integer `schemaVersion`, is an error.
 */
object ResearcherMetricsReader {

  /** Schema versions this reader dispatches. */
  val Versions: Set[Int] = Set(1, ResearcherMetricsV2.SchemaVersion)

  private def versionOf(json: String): Either[String, Int] =
    Try(ujson.read(json)).toEither.left
      .map(e => s"JSON error: ${e.getMessage}")
      .flatMap { v =>
        v.objOpt.flatMap(_.get("schemaVersion")).flatMap(_.numOpt) match {
          case Some(n) if n.isWhole && Versions.contains(n.toInt) => Right(n.toInt)
          case Some(n) =>
            Left(
              s"unsupported ResearcherMetrics schema version $n (supported: ${Versions.toVector.sorted.mkString(", ")})"
            )
          case None => Left("JSON error at $.schemaVersion: missing or not a number")
        }
      }

  /** Parses one record of either version. */
  def parse(json: String): Either[String, Either[ResearcherMetrics, ResearcherMetricsV2]] =
    versionOf(json).flatMap {
      case 1 => Json.parse[ResearcherMetrics](json).map(Left(_))
      case _ => Json.parse[ResearcherMetricsV2](json).map(Right(_))
    }

  /** Parses then validates with the validator of the record's version. */
  def parseValidated(
      json: String
  ): Either[Vector[ValidationError], Either[ResearcherMetrics, ResearcherMetricsV2]] =
    versionOf(json).left.map(m => Vector(ValidationError("$", m))).flatMap {
      case 1 =>
        import Validators.given
        Json.parseValidated[ResearcherMetrics](json).map(Left(_))
      case _ =>
        import GraphValidators.given
        Json.parseValidated[ResearcherMetricsV2](json).map(Right(_))
    }
}
