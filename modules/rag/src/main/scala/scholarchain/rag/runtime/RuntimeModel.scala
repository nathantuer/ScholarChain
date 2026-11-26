package scholarchain.rag.runtime

import scholarchain.core.model.*
import scholarchain.rag.context.SemanticContextItem

/*
 * Rag-internal types of the Phase 9 runtime workflow (RAG.md section 13). Shared contracts (plan,
 * claim, answer, bundle, audit) are the core records; these types stay inside rag.
 */

/**
 * A runtime failure that produces no answer (RAG.md section 13.11). `reasonCode` is set when the
 * failure is one of the answer reason codes (for example a refused question is
 * `UNSUPPORTED_OPERATION`); `queryId` when a plan ID was already derived.
 */
final case class RuntimeError(
    code: String,
    message: String,
    reasonCode: Option[AnswerReasonCode] = None,
    queryId: Option[String] = None
)

/** Stage names: the keys of `QueryAuditRecord.stageLatencyMs` (RAG.md section 13.10). */
object Stages {
  val Plan = "plan"
  val Resolve = "resolve"
  val Metrics = "metrics"
  val Paths = "paths"
  val Communities = "communities"
  val Semantic = "semantic"
  val Evidence = "evidence"
  val Synthesis = "synthesis"
  val Verification = "verification"
  val Audit = "audit"

  val All: Vector[String] =
    Vector(
      Plan,
      Resolve,
      Metrics,
      Paths,
      Communities,
      Semantic,
      Evidence,
      Synthesis,
      Verification,
      Audit
    )
}

/**
 * A validated core [[QueryPlan]] with the rag-only facts the planner derived (RAG.md section 13.2).
 *
 * @param windowLabel
 *   the computed graph window every windowed read uses.
 * @param requiresFilterRestrictedMetric
 *   true when the question asks for a metric restricted to a topic, venue or institution (decision
 *   S3, limitation L9-1): the answer is then qualified with `FILTER_RESTRICTED_METRIC_UNAVAILABLE`.
 * @param windowNote
 *   how the window was chosen (fixed text naming the requested years), when it differs from an
 *   exact request.
 * @param llmPlanner
 *   the LLM planner's model ID and token counts when it produced the plan (audited, R-P9 m2).
 */
final case class RuntimePlan(
    plan: QueryPlan,
    windowLabel: String,
    requiresFilterRestrictedMetric: Boolean,
    windowNote: Option[String],
    llmPlanner: Option[PlannerUsage] = None
) {
  def steps: Vector[QueryStep] = plan.steps
  def ops: Vector[QueryOperation] = plan.steps.map(_.operation)
  def has(op: QueryOperation): Boolean = ops.contains(op)
  def param(key: String): Option[String] = plan.steps.flatMap(_.parameters.get(key)).headOption
  def params(key: String): Vector[String] = plan.steps.flatMap(_.parameters.get(key)).distinct
}

/** The result of one workflow run: the answer, its bundle, the audit record and the context. */
final case class WorkflowResult(
    plan: RuntimePlan,
    resolutions: Vector[ResearcherResolution],
    bundle: EvidenceBundle,
    answer: AnswerResponse,
    audit: QueryAuditRecord,
    descriptiveContext: Vector[SemanticContextItem],
    verification: Vector[ClaimOutcome]
)

/** The verifier's outcome for one drafted claim (RAG.md section 13.8). */
final case class ClaimOutcome(
    draftIndex: Int,
    status: VerificationStatus,
    kept: Boolean,
    textSource: String,
    failures: Vector[String]
)

object TextSource {

  /**
   * Drafted text kept as the claim text. Never produced since review R-P9 M1: every kept claim is
   * rendered from its verified assertions. Kept as a value so outcomes stay comparable.
   */
  val Draft = "DRAFT"

  /** The text was rendered from the verified assertions by fixed templates. */
  val Rendered = "RENDERED"

  /** The claim was removed. */
  val Removed = "REMOVED"
}
