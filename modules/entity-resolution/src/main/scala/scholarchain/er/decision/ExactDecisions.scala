package scholarchain.er.decision

import java.time.Instant

import scala.util.Try

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.model.{
  MatchCandidate,
  MatchDecision,
  MatchOutcome,
  Provenance,
  SchemaVersions,
  SnapshotRef,
  SourceType
}
import scholarchain.core.validation.Validation
import scholarchain.core.validation.Validators.given
import scholarchain.er.exact.{
  ConflictReport,
  ExactIdRules,
  ExactOutcome,
  ExactOutcomeKind,
  ExactPolicy,
  IdentifierSet,
  NamespaceComparison
}

/**
 * Injected run context of a decision run. `decidedAt` is an ISO-8601 UTC instant ending in `Z`; the
 * logic never reads a clock.
 */
final case class DecisionContext(runId: String, decidedAt: String)

/** Builds v1 `MatchDecision` records for the exact path (convention O1; ER.md section 6). */
object ExactDecisions {

  /**
   * Confidence written on every exact-path decision. It states that the rule outcome follows
   * deterministically from the compared identifiers; it is **not** a match probability (ER.md
   * section 6).
   */
  val ExactConfidence: Double = 1.0

  /** Feature name of one namespace comparison: `exactId.<namespace key>`. */
  def featureName(c: NamespaceComparison): String = s"exactId.${c.namespace.key}"

  /**
   * Features of a decision: `exactId.<namespace key>` to the state's `featureCode` for every
   * namespace of the decision's level; an INVALID namespace has no feature (ER.md section 4.3).
   */
  def features(
      outcome: ExactOutcome,
      comparisons: Vector[NamespaceComparison]
  ): Map[String, Double] =
    comparisons
      .filter(_.namespace.level == outcome.level)
      .flatMap(c => c.state.featureCode.map(featureName(c) -> _))
      .toMap

  /**
   * Stable IDs of the records that supplied the deciding values: the `sources` of every
   * authoritative SAME or DIFFERENT and every supporting SAME namespace of the outcome.
   */
  def evidenceSources(
      outcome: ExactOutcome,
      comparisons: Vector[NamespaceComparison]
  ): Vector[String] = {
    val cited = (outcome.same ++ outcome.different ++ outcome.supportingSame).toSet
    comparisons
      .filter(c => c.namespace.level == outcome.level && cited.contains(c.namespace))
      .flatMap(_.sources)
  }

  private def contextError(ctx: DecisionContext): Option[String] =
    if (!RunIds.isValid(ctx.runId)) Some(s"malformed run ID '${ctx.runId}'")
    else if (!(ctx.decidedAt.endsWith("Z") && Try(Instant.parse(ctx.decidedAt)).isSuccess))
      Some(s"decidedAt must be an ISO-8601 UTC instant ending in Z, got '${ctx.decidedAt}'")
    else None

  private def upstream(c: MatchCandidate): Vector[SnapshotRef] =
    (c.provenance.upstreamSnapshots :+ SnapshotRef(
      SourceType.ScholarChain,
      c.provenance.snapshot
    )).distinct
      .sortWith((a, b) =>
        val k = IdEncoding.compareUtf8(a.sourceType.wire, b.sourceType.wire)
        if (k != 0) k < 0 else IdEncoding.compareUtf8(a.snapshot, b.snapshot) < 0
      )

  /** Path entry of the deterministic-bibliographic path (the single definition; NIT-2). */
  val PathDeterministic: String = "path:deterministic-bibliographic"

  /** X3 state entry of verified outcomes (ER.md section 10.4). */
  val StateVerified: String = "state:verified"

  /** X3 state entry of candidate outcomes (ER.md section 10.4). */
  val StateCandidate: String = "state:candidate"

  /**
   * The X3 state of an outcome on a path: `verified` for an ACCEPTED or REJECTED outcome of the
   * `exact-id` or `deterministic-bibliographic` path; `candidate` for everything else (every
   * probabilistic and LLM outcome, every UNRESOLVED and every CONFLICT).
   */
  def stateOf(pathRule: String, decision: MatchOutcome): String = {
    val verifiedPath = pathRule == ExactPolicy.PathRule || pathRule == PathDeterministic
    val decided = decision == MatchOutcome.Accepted || decision == MatchOutcome.Rejected
    if (verifiedPath && decided) StateVerified else StateCandidate
  }

  /**
   * Everything a decision record needs beyond the candidate and the run context. `rulesFired` must
   * start with the single `path:` entry; [[buildRecord]] appends the X3 state entry.
   */
  final case class DecisionSpec(
      decision: MatchOutcome,
      features: Map[String, Double],
      rulesFired: Vector[String],
      reasonCodes: Vector[String],
      confidence: Double,
      policyVersion: String,
      evidence: Vector[String]
  )

  /**
   * Builds and validates one v1 `MatchDecision` for any path (convention O1): the `md1:` ID of the
   * pair, policy and run; the X3 state entry appended to `rulesFired`; provenance citing the `mc1:`
   * candidate, both compared IDs and `evidence`, sorted and distinct. A validation failure is a
   * Left; nothing invalid is returned.
   */
  def buildRecord(
      candidate: MatchCandidate,
      spec: DecisionSpec,
      ctx: DecisionContext
  ): Either[String, MatchDecision] =
    for {
      _ <- contextError(ctx).toLeft(())
      path <- spec.rulesFired.headOption
        .filter(_.startsWith("path:"))
        .toRight("rulesFired must start with the path: entry")
      id <- StableIds.matchDecision(
        candidate.leftId,
        candidate.rightId,
        spec.policyVersion,
        ctx.runId
      )
      snapshot <- RunIds.snapshotLabel(ctx.runId)
      record = MatchDecision(
        decisionId = id,
        schemaVersion = SchemaVersions.Current,
        sourceId = candidate.leftId,
        targetId = candidate.rightId,
        features = spec.features,
        rulesFired = spec.rulesFired :+ stateOf(path, spec.decision),
        modelVersion = None,
        decision = spec.decision,
        confidence = spec.confidence,
        reasonCodes = spec.reasonCodes,
        policyVersion = spec.policyVersion,
        decidedAt = ctx.decidedAt,
        runId = ctx.runId,
        provenance = Provenance(
          sourceType = SourceType.ScholarChain,
          snapshot = snapshot,
          sourceRecordIds = IdEncoding.sortedDistinct(
            Vector(candidate.candidateId, candidate.leftId, candidate.rightId) ++ spec.evidence
          ),
          runId = ctx.runId,
          schemaVersion = SchemaVersions.Current,
          upstreamSnapshots = upstream(candidate),
          policyVersion = Some(spec.policyVersion)
        )
      )
      valid <- Validation
        .validate(record)
        .left
        .map(es => es.map(e => s"${e.path}: ${e.message}").mkString("; "))
    } yield valid

  /**
   * Builds the decision for an exact outcome, or Right(None) when the outcome is `NoDecision`. The
   * built record is checked with the core validator; a validation failure is a Left.
   */
  def build(
      candidate: MatchCandidate,
      outcome: ExactOutcome,
      comparisons: Vector[NamespaceComparison],
      ctx: DecisionContext
  ): Either[String, Option[MatchDecision]] =
    contextError(ctx).toLeft(()).flatMap { _ =>
      val decision = outcome.kind match {
        case ExactOutcomeKind.Accept => Some(MatchOutcome.Accepted)
        case ExactOutcomeKind.Conflict => Some(MatchOutcome.Conflict)
        case ExactOutcomeKind.NoDecision => None
      }
      decision match {
        case None => Right(None)
        case Some(d) =>
          buildRecord(
            candidate,
            DecisionSpec(
              decision = d,
              features = features(outcome, comparisons),
              rulesFired = outcome.rulesFired,
              reasonCodes = outcome.reasonCodes,
              confidence = ExactConfidence,
              policyVersion = ExactPolicy.Version,
              evidence = evidenceSources(outcome, comparisons)
            ),
            ctx
          ).map(Some(_))
      }
    }

  /**
   * Compares the two sides at the candidate's level, decides, and builds the decision. `conflicts`
   * is the K1 report over the same input (`ConflictGroups.detect`); its group keys block exact
   * acceptance (ER.md section 5.1).
   */
  def decide(
      candidate: MatchCandidate,
      left: IdentifierSet,
      right: IdentifierSet,
      conflicts: ConflictReport,
      ctx: DecisionContext
  ): Either[String, (ExactOutcome, Option[MatchDecision])] = {
    val level = ExactPolicy.levelOf(candidate.candidateKind)
    val comparisons = ExactIdRules.compareLevel(level, left, right)
    val outcome = ExactPolicy.decide(level, comparisons, conflicts.groupKeys)
    build(candidate, outcome, comparisons, ctx).map(d => (outcome, d))
  }
}
