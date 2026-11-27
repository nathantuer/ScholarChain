package scholarchain.rag.runtime

import java.text.Normalizer
import java.util.Locale

import scholarchain.core.model.*

/**
 * One request field that cannot be honoured or that disagrees with the plan computed from the
 * question (R10-1 item 9, D10-D6). `field` is the request path (for example
 * `constraints.topics[0]`, `analysis.rankingMetric`); `reason` is fixed text that never repeats a
 * request value. Services return it as HTTP 422.
 */
final case class ConstraintRejection(field: String, reason: String)

/** The typed error of [[RuntimeWorkflow.runRequest]]. */
sealed trait QueryRequestError

object QueryRequestError {

  /** Fields that cannot be honoured (services: 422); nothing ran beyond planning. */
  final case class Rejected(rejections: Vector[ConstraintRejection]) extends QueryRequestError

  /** A runtime error: a refused question, an invalid request, a failed write. */
  final case class Failed(error: RuntimeError) extends QueryRequestError
}

/**
 * The `output` section as honoured (R10-1, D10-D6): what the services include in the response. The
 * runtime always produces the evidence, scores and uncertainty; `includeEvidence = false` and
 * `includeScores = false` ask the services to leave them out of the response body (claims keep
 * their evidence IDs, and the Evidence API still serves them). Uncertainty is always included.
 */
final case class OutputSelection(
    includeEvidence: Boolean,
    includeScores: Boolean,
    includeUncertainty: Boolean
)

/** A successful request: the workflow result and the honoured output selection. */
final case class RequestResult(result: WorkflowResult, output: OutputSelection)

/**
 * The support matrix of the `ApiQueryRequest` fields (R10-1 item 9, D10-D6; RAG.md section 13.14).
 * Each non-null field is either honoured, and then visible in the plan or in [[OutputSelection]],
 * or rejected with a [[ConstraintRejection]]. A field that disagrees with the plan the runtime
 * computes from the question is rejected, never applied over the question. The question is always
 * planned first, with every planner gate (L9-4..L9-6, G9-10) in force; a compatible constraint is
 * then applied with [[PlanOverrides]] and the question is planned again with the same gates.
 */
object RequestConstraints {

  import PlanParameters as K
  import QueryOperation as Op

  val AppliesToRanking: String = "applies only to a ranking question"
  val DisagreesWithQuestion: String = "disagrees with the plan computed from the question"
  val OneFilterOnly: String = "only one topic, institution or venue filter is supported"
  val YearsForComparison: String =
    "a year constraint is not supported for a comparison of two windows"
  val YearOrder: String = "is before the start year the question states"
  val YearOrderStart: String = "is after the end year the question states"
  val VectorLimitUnsupported: String =
    "is not supported: the semantic retrieval size is a runtime budget"
  val PathOnly: String = "applies only to a shortest-path question"
  val PathDepthDiffers: String =
    "differs from the plan's hop bound; state the bound in the question (within N hops)"
  val UncertaintyRequired: String =
    "cannot be false: uncertainty is always returned, because it labels unverified claims"

  def exceedsLimit(max: Int): String = s"exceeds the runtime limit of $max"

  private def form(s: String): String =
    Normalizer
      .normalize(s, Normalizer.Form.NFC)
      .toLowerCase(Locale.ROOT)
      .split("\\s+")
      .filter(_.nonEmpty)
      .mkString(" ")

  /** The `output` section (R10-1): null means true. */
  def output(o: OutputOptions): Either[Vector[ConstraintRejection], OutputSelection] =
    if (o.includeUncertainty.contains(false))
      Left(Vector(ConstraintRejection("output.includeUncertainty", UncertaintyRequired)))
    else
      Right(
        OutputSelection(o.includeEvidence.getOrElse(true), o.includeScores.getOrElse(true), true)
      )

  /**
   * The plan overrides of `request` against `plan0`, the plan of its question alone, or every
   * rejected field (all of them, in request order).
   */
  def check(
      request: ApiQueryRequest,
      plan0: RuntimePlan,
      budgets: RuntimeBudgets
  ): Either[Vector[ConstraintRejection], PlanOverrides] = {
    val rejected = Vector.newBuilder[ConstraintRejection]
    def reject(field: String, reason: String): Unit = rejected += ConstraintRejection(field, reason)
    val steps = plan0.steps
    val ranking = steps.find(_.operation == Op.ResearcherRanking)
    val first = steps.headOption.map(_.parameters).getOrElse(Map.empty[String, String])

    // constraints.yearFrom, constraints.yearTo: fill the years the question does not state.
    val c = request.constraints
    val temporal = steps.exists(_.parameters.contains(K.FromWindow))
    val statedStart = first.get(K.WindowStartYear).flatMap(_.toIntOption)
    val statedEnd = first.get(K.WindowEndYear).flatMap(_.toIntOption)
    def year(field: String, v: Option[Int], stated: Option[Int]): Option[Int] =
      v.flatMap { y =>
        if (temporal) { reject(field, YearsForComparison); None }
        else if (stated.exists(_ != y)) { reject(field, DisagreesWithQuestion); None }
        else Option.when(stated.isEmpty)(y)
      }
    val startYear = year("constraints.yearFrom", c.yearFrom, statedStart)
    val endYear = year("constraints.yearTo", c.yearTo, statedEnd)
    endYear.foreach(e => if (statedStart.exists(_ > e)) reject("constraints.yearTo", YearOrder))
    startYear.foreach(y =>
      if (statedEnd.exists(_ < y)) reject("constraints.yearFrom", YearOrderStart)
    )

    // constraints.topics, institutions, venues: at most one filter, on the ranking step.
    val entries =
      c.topics.zipWithIndex.map((t, i) => (s"constraints.topics[$i]", K.Topic, t)) ++
        c.institutions.zipWithIndex.map((t, i) =>
          (s"constraints.institutions[$i]", K.Institution, t)
        ) ++
        c.venues.zipWithIndex.map((t, i) => (s"constraints.venues[$i]", K.Venue, t))
    val questionFilter = ranking.flatMap(r =>
      PlanGrammar.FilterKeys.collectFirst {
        case k if r.parameters.contains(k) => (k, r.parameters(k))
      }
    )
    val filter: Option[(String, String)] =
      if (entries.isEmpty) None
      else if (ranking.isEmpty) { entries.foreach(e => reject(e._1, AppliesToRanking)); None }
      else
        questionFilter match {
          case Some((k, v)) =>
            entries.foreach { (field, key, text) =>
              if (key != k || form(text) != form(v)) reject(field, DisagreesWithQuestion)
            }
            None
          case None =>
            entries.drop(1).foreach(e => reject(e._1, OneFilterOnly))
            Option.when(entries.size == 1)((entries.head._2, entries.head._3))
        }

    // analysis: agreement with the plan only.
    val a = request.analysis
    val rankingMetric = ranking.flatMap(_.parameters.get(K.Metric))
    a.rankingMetric.foreach { m =>
      if (ranking.isEmpty) reject("analysis.rankingMetric", AppliesToRanking)
      else if (!rankingMetric.contains(m.wire))
        reject("analysis.rankingMetric", DisagreesWithQuestion)
    }
    def agrees(field: String, wanted: Option[Boolean], present: Boolean): Unit =
      wanted.foreach(w => if (w != present) reject(field, DisagreesWithQuestion))
    val ops = steps.map(_.operation).toSet
    agrees(
      "analysis.includeTeamSize",
      a.includeTeamSize,
      ops.contains(Op.MaximumTeamSize) ||
        rankingMetric.contains(CollaborationMetric.MaximumCoauthorsOnOnePaper.wire)
    )
    agrees(
      "analysis.includeBridgeMetrics",
      a.includeBridgeMetrics,
      ops.contains(Op.BridgeResearchers) ||
        rankingMetric.contains(CollaborationMetric.BridgeScore.wire)
    )
    agrees("analysis.includeCommunities", a.includeCommunities, ops.contains(Op.Community))
    agrees("analysis.includePaths", a.includePaths, ops.contains(Op.ShortestPath))

    // retrieval.
    val r = request.retrieval
    val limit = r.graphLimit.flatMap { n =>
      if (ranking.isEmpty) { reject("retrieval.graphLimit", AppliesToRanking); None }
      else if (n > K.MaxLimit) { reject("retrieval.graphLimit", exceedsLimit(K.MaxLimit)); None }
      else if (plan0.statedLimit.exists(_ != n)) {
        reject("retrieval.graphLimit", DisagreesWithQuestion); None
      } else Option.when(plan0.statedLimit.isEmpty)(n)
    }
    r.vectorLimit.foreach(_ => reject("retrieval.vectorLimit", VectorLimitUnsupported))
    r.maxPathDepth.foreach { d =>
      val hops = steps
        .find(_.operation == Op.ShortestPath)
        .flatMap(_.parameters.get(K.MaxHops))
        .flatMap(_.toIntOption)
      if (d > budgets.maxHops) reject("retrieval.maxPathDepth", exceedsLimit(budgets.maxHops))
      else if (hops.isEmpty) reject("retrieval.maxPathDepth", PathOnly)
      else if (!hops.contains(d)) reject("retrieval.maxPathDepth", PathDepthDiffers)
    }

    val rs = rejected.result()
    if (rs.nonEmpty) Left(rs)
    else Right(PlanOverrides(startYear, endYear, filter, limit))
  }
}
