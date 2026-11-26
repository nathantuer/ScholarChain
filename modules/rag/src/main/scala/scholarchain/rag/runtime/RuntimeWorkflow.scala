package scholarchain.rag.runtime

import java.time.Instant
import java.time.temporal.ChronoUnit

import scala.collection.mutable

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.AnswerHash
import scholarchain.core.model.*
import scholarchain.core.validation.{RuntimeValidators, Validation}
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.RuntimeValidators.given
import scholarchain.rag.context.SemanticContextItem
import scholarchain.storage.repo.{QueryAudits, QuerySessions}
import scholarchain.storage.runtime.GraphAnalyticsReads

/** Time sources of the workflow (injected, so tests and the benchmark runner are deterministic). */
final case class RuntimeClock(nanoTime: () => Long, now: () => Instant)

object RuntimeClock {
  val System: RuntimeClock = RuntimeClock(() => java.lang.System.nanoTime(), () => Instant.now())

  /** A clock that never advances: every latency is 0 and every timestamp is `at`. */
  def fixed(at: Instant): RuntimeClock = RuntimeClock(() => 0L, () => at)
}

/**
 * Per-request stage timing: latency per stage (milliseconds, summed when a stage runs twice), the
 * elapsed time since the request began, and whether any stage ran past its budget.
 */
final class StageTimer(clock: RuntimeClock, stageTimeoutMs: Long) {
  private val t0 = clock.nanoTime()
  private val latency = mutable.LinkedHashMap.empty[String, Long]
  private var over = false

  def apply[A](stage: String)(f: => A): A = {
    val s = clock.nanoTime()
    val a = f
    val ms = math.max(0L, (clock.nanoTime() - s) / 1000000L)
    latency(stage) = latency.getOrElse(stage, 0L) + ms
    if (ms > stageTimeoutMs) over = true
    a
  }

  def elapsedMs: Long = math.max(0L, (clock.nanoTime() - t0) / 1000000L)
  def overBudget: Boolean = over

  /** Every stage of [[Stages.All]], 0 when it did not run. */
  def latencies: Map[String, Long] = Stages.All.map(s => s -> latency.getOrElse(s, 0L)).toMap
}

/** The read stages of one graph run, built by a wiring (offline fixture or, later, AWS stores). */
final case class RuntimeStages(
    graphRunId: String,
    windows: Vector[String],
    metricPolicyVersions: Map[String, String],
    resolver: ResearcherResolver,
    metrics: CollaborationMetrics,
    paths: PathFinder,
    communities: CommunityAnalyst,
    analytics: GraphAnalyticsReads,
    semantic: Option[SemanticContextStage],
    audits: QueryAudits,
    sessions: QuerySessions
)

/**
 * The Phase 9 runtime workflow (README Phase 9; RAG.md section 13): plan, resolve, read metrics,
 * paths, communities and semantic context, build the bounded bundle, synthesize, verify, assemble
 * the answer from verified claims by fixed templates, check it against the core contract floor
 * (`Validation`, `answerAgainstBundle`), and persist the audit record, the plan and the answer.
 */
final class RuntimeWorkflow(
    settings: RuntimeSettings,
    stages: RuntimeStages,
    synthesizer: Synthesizer,
    planner: QueryPlanner,
    clock: RuntimeClock = RuntimeClock.System
) {

  private val budgets = settings.budgets

  /** The answer of `question` for the request run `traceId` (a `run1:` ID). */
  def answer(question: String, traceId: String): Either[RuntimeError, AnswerResponse] =
    run(question, traceId).map(_.answer)

  def run(question: String, traceId: String): Either[RuntimeError, WorkflowResult] =
    if (!RunIds.isValid(traceId))
      Left(RuntimeError("INVALID_TRACE_ID", "the trace ID must be a run1: request run ID"))
    else {
      val timed = new StageTimer(clock, budgets.stageTimeoutMs)
      val prov = RuntimeProvenance(traceId, stages.graphRunId)
      for {
        plan <- timed(Stages.Plan)(planner.plan(question, traceId, prov))
        resolvedAll <- timed(Stages.Resolve)(resolveAll(plan, prov))
        result <- continue(question, plan, resolvedAll, prov, timed)
      } yield result
    }

  private def resolveAll(
      plan: RuntimePlan,
      prov: RuntimeProvenance
  ): Either[RuntimeError, (Vector[ResearcherResolution], StageOutput)] = {
    val mentions = (plan.params(PlanParameters.ResearcherName) ++ plan.params(
      PlanParameters.SecondResearcherName
    )).distinct
    StageSupport
      .all(mentions)(m =>
        stages.resolver.resolve(m, plan.windowLabel, prov, Some(plan.plan.question))
      )
      .left
      .map(e =>
        RuntimeError(
          e.code,
          s"researcher resolution failed: ${e.message}",
          None,
          Some(plan.plan.queryId)
        )
      )
      .map(rs => (rs.map(_._1), rs.map(_._2).foldLeft(StageOutput.empty)(_ ++ _)))
  }

  private def filterFor(plan: RuntimePlan): (Option[EligibilityFilter], StageOutput) =
    plan.steps.find(_.operation == QueryOperation.ResearcherRanking) match {
      case None => (None, StageOutput.empty)
      case Some(s) =>
        val all = Vector(
          PlanParameters.Topic -> FilterKind.Topic,
          PlanParameters.Venue -> FilterKind.Venue,
          PlanParameters.Institution -> FilterKind.Institution
        ).collect { case (k, kind) if s.parameters.contains(k) => (kind, s.parameters(k)) }
        // Defence in depth for R-P9 m1 (the planner refuses such plans): two filters are never
        // reduced to one; no filter is applied and no ranking is stated.
        val wanted = if (all.size > 1) None else all.headOption
        if (all.size > 1)
          (
            None,
            StageOutput(
              reasons = Vector(AnswerReasonCode.InsufficientEvidence),
              notes = Vector(
                "Only one topic, venue or institution filter can be applied to a ranking; " +
                  "none was applied, so no ranking is stated."
              )
            )
          )
        else
          wanted match {
            case None => (None, StageOutput.empty)
            case Some((kind, text)) =>
              stages.analytics.resolveFilter(kind, text) match {
                case Left(e) => (None, StageOutput.failed(s"${kind.wire.toLowerCase} filter", e))
                case Right(r) if r.status == ResolutionStatus.Resolved =>
                  (r.eligibilityFilter, StageOutput.empty)
                case Right(r) =>
                  val what = kind.wire.toLowerCase
                  // R-P9-3 MINOR-A (defence in depth; the planner refuses such plans): the filter
                  // text is quoted only when it occurs in the question.
                  val shown =
                    if (PlanGrammar.occursIn(plan.plan.question, text)) s"$what \"$text\""
                    else s"requested $what"
                  (
                    None,
                    StageOutput(
                      reasons = Vector(AnswerReasonCode.InsufficientEvidence),
                      notes =
                        Vector(
                          if (r.status == ResolutionStatus.Ambiguous)
                            s"The $shown matches ${r.matches.size} stored entities (" +
                              r.matches
                                .map(m => m.name.fold(m.id)(n => s"$n (${m.id})"))
                                .mkString(", ") +
                              "); none is selected, so no ranking is stated."
                          else
                            s"The $shown matches no stored entity, so no ranking is stated."
                        )
                    )
                  )
              }
          }
    }

  private def continue(
      question: String,
      plan: RuntimePlan,
      resolvedAll: (Vector[ResearcherResolution], StageOutput),
      prov: RuntimeProvenance,
      timed: StageTimer
  ): Either[RuntimeError, WorkflowResult] = {
    val (resolutions, identityOut) = resolvedAll
    val resolved = resolutions.flatMap(r => r.selectedResearcherId.map(r.mention -> _)).toMap
    val unresolved = resolutions.filter(_.status != ResolutionStatus.Resolved)
    // An undecided identity (R-P9 m4) is NOT_FOUND, which core ties to IDENTITY_NOT_FOUND; its
    // own note and INSUFFICIENT_EVIDENCE say why, and the generic "matches no researcher" text is
    // left out for it (see `assemble`).
    val identityCodes = unresolved
      .map(r =>
        if (r.status == ResolutionStatus.Ambiguous) AnswerReasonCode.IdentityAmbiguous
        else AnswerReasonCode.IdentityNotFound
      )
    val abstainForIdentity = unresolved.nonEmpty
    val readOut =
      if (abstainForIdentity) StageOutput.empty
      else {
        val (filter, filterOut) = timed(Stages.Metrics)(filterFor(plan))
        val m = timed(Stages.Metrics)(stages.metrics.run(plan, resolved, filter, prov))
        val p = timed(Stages.Paths)(stages.paths.run(plan, resolved, prov))
        val c = timed(Stages.Communities)(stages.communities.run(plan, resolved, prov))
        filterOut ++ m ++ p ++ c
      }
    val wantsSemantic =
      plan.has(QueryOperation.SemanticExplanation) || plan.has(QueryOperation.TopicProfile)
    val (context, semanticOut) =
      stages.semantic match {
        case Some(s) if timed.elapsedMs < budgets.totalTimeoutMs =>
          timed(Stages.Semantic)(
            s.run(
              plan.plan.question,
              resolved.values.toVector.sorted.headOption,
              plan.windowLabel,
              prov
            )
          )
        case Some(_) =>
          (
            Vector.empty[SemanticContextItem],
            StageOutput(
              reasons = Vector(AnswerReasonCode.BudgetExceeded),
              budgetLimits = Vector(AnswerText.TimeBudget)
            )
          )
        case None => (Vector.empty[SemanticContextItem], StageOutput.empty)
      }
    val out = identityOut ++ readOut ++ semanticOut
    val qid = plan.plan.queryId
    timed(Stages.Evidence) {
      val det = out.items.filter(_.evidenceType.evidenceClass == EvidenceClass.Deterministic)
      val desc = out.items.filter(_.evidenceType.evidenceClass == EvidenceClass.Descriptive)
      EvidenceBuilder.build(qid, det, desc, budgets.maxEvidenceItems, prov)
    }.left.map(m => RuntimeError("EVIDENCE_INVALID", m, None, Some(qid))).flatMap { built =>
      val bundle = built.bundle
      val facts: Map[String, Vector[Fact]] = bundle.items.flatMap { i =>
        EvidenceFacts
          .of(i, stages.graphRunId)
          .toOption
          .map(fs => i.evidenceId -> (fs ++ RankFacts.of(i)))
      }.toMap
      val grouped = out.groups
        .map { g =>
          RuntimeWorkflow.withTeamWorkCounts(
            FactGroup(
              g.kind,
              g.picks.flatMap { p =>
                facts
                  .getOrElse(p.evidenceId, Vector.empty)
                  .filter(f =>
                    p.predicates.contains(f.predicate) && p.subjectId.forall(_ == f.subjectId)
                  )
                  .map(f => p.evidenceId -> f)
              },
              g.filters
            )
          )
        }
        .filter(_._1.refs.nonEmpty)
      val groups = grouped.map(_._1)
      val teamWorkNotes = grouped.flatMap(_._2).distinct
      val synth = timed(Stages.Synthesis) {
        if (abstainForIdentity)
          SynthesisOutput(
            Vector.empty,
            QueryAuditRecord.OfflineModelId,
            RuntimeArtifacts.DeterministicVersion,
            None,
            None,
            Vector.empty,
            Map(RuntimeArtifacts.TemplatesId -> RuntimeArtifacts.TemplatesVersion)
          )
        else
          synthesizer.synthesize(
            SynthesisInput(question, plan, bundle, facts, groups, out.names, context, budgets)
          )
      }
      val verified = timed(Stages.Verification) {
        val v = new ClaimVerifier(
          VerificationContext(
            bundle,
            stages.graphRunId,
            out.filters,
            plan.param(PlanParameters.BridgeMeasureKey).flatMap(BridgeMeasure.fromWire),
            out.names
          )
        )
        synth.claims.zipWithIndex.map { (d, i) =>
          val (c, o) = v.claim(d, Map.empty)
          (c, o.copy(draftIndex = i))
        }
      }
      val kept = verified.flatMap(_._1)
      val removed = verified.count(_._1.isEmpty)
      val reasons0 = (identityCodes ++ out.reasons ++ synth.reasonCodes ++
        Option.when(plan.requiresFilterRestrictedMetric)(
          AnswerReasonCode.FilterRestrictedMetricUnavailable
        ) ++
        Option.when(plan.windowNote.isDefined)(AnswerReasonCode.InsufficientEvidence) ++
        Option.when(removed > 0)(AnswerReasonCode.ClaimRemovedByVerification) ++
        Option.when(
          plan.ops.forall(o =>
            o == QueryOperation.SemanticExplanation || o == QueryOperation.TopicProfile
          )
        )(AnswerReasonCode.SemanticContextOnly) ++
        Option.when(built.budgetExceeded || timed.overBudget)(
          AnswerReasonCode.BudgetExceeded
        )).distinct
      val abstained = abstainForIdentity || kept.isEmpty
      val reasons =
        if (!abstained || reasons0.exists(AnswerReasonCode.PreventsVerified.contains)) reasons0
        else if (wantsSemantic && context.nonEmpty)
          (reasons0 :+ AnswerReasonCode.SemanticContextOnly).distinct
        else (reasons0 :+ AnswerReasonCode.InsufficientEvidence).distinct
      val keptClaims = if (abstained) Vector.empty else kept
      // R-P9-2 NIT-2: the BUDGET_EXCEEDED sentence names the limits that were reached.
      val limits = (out.budgetLimits ++
        Option.when(built.budgetExceeded)(
          s"the evidence limit of ${budgets.maxEvidenceItems} items"
        ) ++
        Option.when(timed.overBudget)(AnswerText.TimeBudget) ++
        Option.when(synth.reasonCodes.contains(AnswerReasonCode.BudgetExceeded))(
          AnswerText.SynthesisBudget
        )).distinct
      assemble(
        plan,
        resolutions,
        bundle,
        keptClaims,
        reasons,
        abstained,
        synth,
        out.copy(notes = (out.notes ++ teamWorkNotes).distinct, budgetLimits = limits),
        context,
        verified.map(_._2),
        timed,
        prov
      )
    }
  }

  private def rankOf(s: VerificationStatus): Int = s match {
    case VerificationStatus.Verified => 3
    case VerificationStatus.PartiallySupported => 2
    case VerificationStatus.Conflicting => 1
    case VerificationStatus.Unsupported => 0
  }

  private def assemble(
      plan: RuntimePlan,
      resolutions: Vector[ResearcherResolution],
      bundle: EvidenceBundle,
      kept: Vector[VerifiedClaim],
      reasons: Vector[AnswerReasonCode],
      abstained: Boolean,
      synth: SynthesisOutput,
      out: StageOutput,
      context: Vector[SemanticContextItem],
      outcomes: Vector[ClaimOutcome],
      timed: StageTimer,
      prov: RuntimeProvenance
  ): Either[RuntimeError, WorkflowResult] = {
    val qid = plan.plan.queryId
    def err(code: String)(m: String) = RuntimeError(code, m, None, Some(qid))
    val status0 =
      if (abstained) VerificationStatus.Unsupported
      else kept.map(_.status).minBy(rankOf)
    val status =
      if (
        // M3(a), plus a rag policy: an answer cut by a budget is not complete, so not VERIFIED.
        status0 == VerificationStatus.Verified && reasons.exists(r =>
          AnswerReasonCode.PreventsVerified.contains(r) || r == AnswerReasonCode.BudgetExceeded
        )
      )
        VerificationStatus.PartiallySupported
      else status0
    val decidedNotFound = resolutions.exists(r =>
      r.status == ResolutionStatus.NotFound && !out.undecidedMentions.contains(r.mention)
    )
    val uncertaintyLines = AnswerText.uncertainty(
      plan.plan.question,
      if (decidedNotFound) reasons else reasons.filterNot(_ == AnswerReasonCode.IdentityNotFound),
      resolutions.filterNot(r => out.undecidedMentions.contains(r.mention)),
      out.notes,
      plan.windowNote,
      out.budgetLimits
    )
    val uncertainty =
      if (uncertaintyLines.nonEmpty) Some(uncertaintyLines.mkString(" "))
      else
        Option.when(status != VerificationStatus.Verified)(
          "Some of the answer could not be verified."
        )
    val text = AnswerText.render(plan, stages.graphRunId, kept, abstained, uncertaintyLines)
    val built = for {
      claims <- StageSupport
        .all(kept.zipWithIndex) { (c, i) =>
          (for {
            id <- StableIds.claim(qid, i, c.text)
            p <- prov.of(c.evidenceIds)
          } yield AnswerClaim(
            id,
            1,
            qid,
            i,
            c.text,
            c.evidenceIds,
            c.status,
            c.uncertainty,
            p,
            c.assertions
          )).left
            .map(m => scholarchain.storage.ports.StoreError.validation("CLAIM_INVALID", m))
        }
        .left
        .map(e => err("CLAIM_INVALID")(e.message))
      aid <- StableIds.answer(qid, bundle.bundleId, text).left.map(err("ANSWER_INVALID"))
      ap <- prov.of(Vector(bundle.bundleId)).left.map(err("ANSWER_INVALID"))
      answer = AnswerResponse(
        aid,
        1,
        qid,
        text,
        claims,
        bundle.bundleId,
        status,
        uncertainty,
        synth.modelVersion,
        ap,
        reasons,
        abstained
      )
      _ <- Validation
        .validate(answer)
        .left
        .map(es => err("ANSWER_CONTRACT_VIOLATION")(es.map(_.toString).mkString("; ")))
      floor = RuntimeValidators.answerAgainstBundle(answer, bundle)
      _ <-
        if (floor.isEmpty) Right(())
        else Left(err("ANSWER_CONTRACT_VIOLATION")(floor.map(_.toString).mkString("; ")))
    } yield answer
    built.flatMap { answer =>
      // The audit stage's own latency is the time to assemble the record (measured first).
      timed(Stages.Audit)(
        RuntimeAudit.record(
          plan,
          resolutions,
          bundle,
          answer,
          synth,
          stages,
          prov,
          Map.empty,
          0L,
          clock.now()
        )
      )
      val stagesMs = timed.latencies
      val audit = RuntimeAudit.record(
        plan,
        resolutions,
        bundle,
        answer,
        synth,
        stages,
        prov,
        stagesMs,
        math.max(timed.elapsedMs, stagesMs.values.max),
        clock.now()
      )
      for {
        a <- audit.left.map(err("AUDIT_INVALID"))
        _ <- Validation
          .validate(a)
          .left
          .map(es => err("AUDIT_INVALID")(es.map(_.toString).mkString("; ")))
        _ <- stages.audits.put(a).left.map(e => err("AUDIT_NOT_PERSISTED")(e.code))
        createdAt = a.recordedAt
        _ <- stages.sessions
          .savePlan(plan.plan, createdAt)
          .left
          .map(e => err("PLAN_NOT_PERSISTED")(e.code))
        _ <- stages.sessions
          .saveAnswer(answer, createdAt)
          .left
          .map(e => err("ANSWER_NOT_PERSISTED")(e.code))
      } yield WorkflowResult(plan, resolutions, bundle, answer, a, context, outcomes)
    }
  }
}

object RuntimeWorkflow {

  /**
   * Safeguard 3 inside one claim: when a claim group carries work author counts, a maximum-team
   * work is stated only together with its author count. A maximum-team work whose work record was
   * not read (the stage reads at most three per researcher) is left out, and a fixed note says that
   * the list is a subset, with how many works are not listed. Groups without author counts are
   * unchanged.
   */
  def withTeamWorkCounts(g: FactGroup): (FactGroup, Vector[String]) = {
    val counted = g.refs.collect {
      case (_, f) if f.predicate == ClaimPredicate.WorkAuthorCount => f.subjectId
    }.toSet
    if (counted.isEmpty) (g, Vector.empty)
    else {
      val (keep, drop) = g.refs.partition((_, f) =>
        f.predicate != ClaimPredicate.MaximumTeamWork || counted.contains(f.value)
      )
      val notes = drop
        .map(_._2)
        .groupBy(_.subjectId)
        .toVector
        .sortBy(_._1)
        .map { (r, fs) =>
          val n = fs.map(_.value).distinct.size
          s"$r has $n further maximum-team work(s) not listed (work records are read for at most " +
            "three per researcher), so the maximum-team works shown are a subset."
        }
      (g.copy(refs = keep), notes)
    }
  }
}

/** Builds the audit record (README Phase 9 stage 10; RAG.md section 13.10). */
object RuntimeAudit {

  /** `promptVersions` key of the LLM planner's model ID (review R-P9 m2; no core change). */
  val PlannerModelKey: String = "query-planner-model"

  def record(
      plan: RuntimePlan,
      resolutions: Vector[ResearcherResolution],
      bundle: EvidenceBundle,
      answer: AnswerResponse,
      synth: SynthesisOutput,
      stages: RuntimeStages,
      prov: RuntimeProvenance,
      stageLatencyMs: Map[String, Long],
      totalLatencyMs: Long,
      at: Instant
  ): Either[String, QueryAuditRecord] = {
    val windows = (plan.windowLabel +: plan.steps.flatMap(s =>
      Vector(PlanParameters.FromWindow, PlanParameters.ToWindow).flatMap(s.parameters.get)
    )).distinct.sorted
    val offline = synth.modelId == QueryAuditRecord.OfflineModelId
    // Review R-P9 m2: when the LLM planner made the plan, its prompt version and model ID are
    // recorded in `promptVersions` (`query-planner`, `query-planner-model`) and its tokens are
    // added to the request's token counts; with the offline synthesizer, `modelId` is then the
    // planner's model (the only model the request called).
    val planner = plan.llmPlanner
    def sum(a: Option[Long], b: Option[Long]) =
      if (a.isEmpty && b.isEmpty) None else Some(a.getOrElse(0L) + b.getOrElse(0L))
    val (modelId, inTok, outTok) = planner match {
      case None =>
        (
          synth.modelId,
          Option.when(!offline)(synth.inputTokens).flatten,
          Option.when(!offline)(synth.outputTokens).flatten
        )
      case Some(u) if offline =>
        (u.modelId, u.inputTokens.orElse(Some(0L)), u.outputTokens.orElse(Some(0L)))
      case Some(u) =>
        (
          synth.modelId,
          sum(synth.inputTokens, u.inputTokens),
          sum(synth.outputTokens, u.outputTokens)
        )
    }
    val prompts = synth.promptVersions ++ planner.fold(Map.empty[String, String])(u =>
      Map(
        RuntimeArtifacts.PlannerPromptId -> RuntimeArtifacts.PromptVersion,
        RuntimeAudit.PlannerModelKey -> u.modelId
      )
    )
    for {
      p <- prov.of(Vector(answer.answerId))
    } yield QueryAuditRecord(
      queryId = plan.plan.queryId,
      answerId = answer.answerId,
      schemaVersion = 1,
      plan = plan.plan,
      resolvedResearcherIds =
        IdEncoding.sortedDistinct(resolutions.flatMap(_.selectedResearcherId)),
      resolutions = resolutions,
      evidenceBundleId = bundle.bundleId,
      evidenceIds = IdEncoding.sortedDistinct(bundle.items.map(_.evidenceId)),
      metricPolicyVersions = stages.metricPolicyVersions,
      windowLabels = windows,
      graphRunId = stages.graphRunId,
      promptVersions = prompts,
      jsonSchemaVersions = Map(
        RuntimeArtifacts.AnswerDraftSchemaId -> RuntimeArtifacts.PromptVersion,
        RuntimeArtifacts.QueryPlanSchemaId -> RuntimeArtifacts.PromptVersion
      ),
      modelId = modelId,
      modelVersion = synth.modelVersion,
      inputTokens = inTok,
      outputTokens = outTok,
      stageLatencyMs = stageLatencyMs,
      totalLatencyMs = totalLatencyMs,
      verificationStatus = answer.verificationStatus,
      reasonCodes = answer.reasonCodes,
      abstained = answer.abstained,
      answerSha256 = AnswerHash.sha256(answer),
      recordedAt = at.truncatedTo(ChronoUnit.SECONDS).toString,
      provenance = p
    )
  }
}

/** Fixed answer text: headings, claims, definitions and uncertainty (RAG.md section 13.8). */
object AnswerText {

  import ClaimPredicate as P

  private val ReasonText: Map[AnswerReasonCode, String] = Map(
    AnswerReasonCode.IdentityAmbiguous -> "A researcher name matches more than one researcher; no researcher was chosen.",
    AnswerReasonCode.IdentityNotFound -> "A researcher name matches no researcher of this graph run.",
    AnswerReasonCode.InsufficientEvidence -> "The stored evidence does not support a complete answer.",
    AnswerReasonCode.UnsupportedOperation -> "The question asks for an operation that is not supported.",
    AnswerReasonCode.FilterRestrictedMetricUnavailable ->
      ("Metrics restricted to a topic, venue or institution are not computed; the values shown are " +
        "whole-window values of the selected researchers."),
    AnswerReasonCode.RankingIncomplete -> "The ranking is incomplete, so no rank is stated.",
    AnswerReasonCode.BudgetExceeded -> "A context, evidence, listing, time or token budget was reached; the answer is cut.",
    AnswerReasonCode.ModelOutputInvalid -> "The model's output was invalid; the deterministic synthesizer answered instead.",
    AnswerReasonCode.ModelUnavailable -> "The model was unavailable; the deterministic synthesizer answered instead.",
    AnswerReasonCode.ClaimRemovedByVerification -> "Claims that did not verify against the evidence were removed.",
    AnswerReasonCode.SemanticContextOnly ->
      "Only descriptive semantic context was found; it supports no count, edge, path, component or metric."
  )

  /** Fixed, number-free definitions of the measures the claims use. */
  def definitions(ps: Set[ClaimPredicate]): Vector[String] = Vector(
    Option.when(ps.contains(P.DistinctCoauthorCount))(
      "Collaboration breadth: distinct coauthors counts different coauthors in the window."
    ),
    Option.when(ps.contains(P.WeightedDegree) || ps.contains(P.TotalCoauthorOccurrences))(
      "Collaboration intensity: weighted degree sums joint publications over coauthors, and total coauthor occurrences sums each paper's coauthors."
    ),
    Option.when(ps.contains(P.MaximumCoauthorsOnOnePaper) || ps.contains(P.WorkAuthorCount))(
      "Team size: maximum coauthors on one paper counts the coauthors on the researcher's largest-team paper (its author count minus one); a work's author count is stated separately."
    ),
    Option.when(ps.contains(P.PathLength) || ps.contains(P.ComponentMembership))(
      "Connectivity: a shortest path counts coauthorship hops inside the window; a connected component holds every researcher reachable by such hops."
    ),
    Option.when(ps.contains(P.CommunityMembership) || ps.contains(P.CrossCommunityEdge))(
      "Communities are the window's detected collaboration communities; a community is named by its smallest member's researcher ID, and IDs are not compared across windows."
    ),
    Option.when(ps.contains(P.BridgeScore))(
      "Bridge importance: the participation coefficient measures how evenly a researcher's coauthors spread over communities; cross-community degree and communities connected count neighbours and communities outside the researcher's own. These measures depend on the community method and are not betweenness. Many direct coauthors (high degree) is not the same as structural bridge importance."
    ),
    Option.when(ps.contains(P.Coreness))(
      "Coreness is the largest k for which the researcher belongs to a part of the window's graph where everyone has at least k coauthors."
    ),
    Option.when(ps.contains(P.RankPosition))(
      "Ranks are competition ranks over the complete eligible set: equal values share a rank."
    )
  ).flatten

  /** Fixed name of the request and stage time budgets (R-P9-2 NIT-2). */
  val TimeBudget: String = "the time budget"

  /** Fixed name of the synthesizer's claim and context limits (R-P9-2 NIT-2). */
  val SynthesisBudget: String = "the synthesizer's claim or context limit"

  /**
   * The `BUDGET_EXCEEDED` sentence (R-P9-2 NIT-2): the limits reached, in the fixed words the
   * stages and the workflow record, or the generic sentence when none is recorded.
   */
  def budgetText(limits: Vector[String]): String =
    if (limits.isEmpty) ReasonText(AnswerReasonCode.BudgetExceeded)
    else s"A budget was reached (${limits.distinct.mkString("; ")}); the answer is cut."

  /** The NOT_FOUND line of a mention that does not occur in the question (R-P9-3 MINOR-A). */
  val UnquotedNotFound: String = "A requested researcher name matches no researcher."

  /**
   * The uncertainty lines. A mention is quoted only when it occurs in `question` on token
   * boundaries (`PlanGrammar.occursIn`, R-P9-3 MINOR-A); otherwise the line is fixed text.
   */
  def uncertainty(
      question: String,
      reasons: Vector[AnswerReasonCode],
      resolutions: Vector[ResearcherResolution],
      notes: Vector[String],
      windowNote: Option[String],
      budgetLimits: Vector[String] = Vector.empty
  ): Vector[String] = {
    val ident = resolutions.filter(_.status != ResolutionStatus.Resolved).map { r =>
      val quoted = PlanGrammar.occursIn(question, r.mention)
      if (r.status == ResolutionStatus.NotFound)
        if (quoted) s"The name \"${r.mention}\" matches no researcher." else UnquotedNotFound
      else
        (if (quoted) s"The name \"${r.mention}\"" else "A requested researcher name") +
          s" matches ${r.candidates.size} researchers: " +
          r.candidates.map(c => s"${c.displayName} (${c.researcherId})").mkString(", ") +
          ". None was chosen."
    }
    reasons.flatMap(r =>
      if (r == AnswerReasonCode.BudgetExceeded) Some(budgetText(budgetLimits))
      else ReasonText.get(r)
    ) ++ ident ++ windowNote.toVector ++ notes
  }

  def render(
      plan: RuntimePlan,
      graphRunId: String,
      kept: Vector[VerifiedClaim],
      abstained: Boolean,
      uncertainty: Vector[String]
  ): String = {
    val head = s"ScholarChain answer (graph run $graphRunId, window ${plan.windowLabel})."
    if (abstained)
      (Vector(head, "No answer is given.") ++ uncertainty.map("- " + _)).mkString("\n")
    else {
      val claims = kept.zipWithIndex.map((c, i) => s"[${i + 1}] ${c.text}")
      val defs = definitions(kept.flatMap(_.assertions.map(_.predicate)).toSet)
      (Vector(head) ++ claims ++
        Option.when(defs.nonEmpty)("Definitions:").toVector ++ defs.map("- " + _) ++
        Option.when(uncertainty.nonEmpty)("Uncertainty:").toVector ++ uncertainty.map("- " + _))
        .mkString("\n")
    }
  }
}
