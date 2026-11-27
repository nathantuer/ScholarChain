package scholarchain.rag.runtime

import java.time.Instant
import java.time.temporal.ChronoUnit

import scala.collection.mutable
import scala.util.control.NonFatal

import scholarchain.core.ids.{IdEncoding, RunIds, StableIds}
import scholarchain.core.json.AnswerHash
import scholarchain.core.model.*
import scholarchain.core.validation.{RuntimeValidators, Validation}
import scholarchain.core.validation.Validators.given
import scholarchain.core.validation.RuntimeValidators.given
import scholarchain.rag.context.SemanticContextItem
import scholarchain.core.validation.ApiValidators.given
import scholarchain.storage.repo.{
  EvidenceBundles,
  EvidenceIndex,
  ExecutionTraces,
  IdempotentOutcome,
  QueryAudits,
  QuerySessions
}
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
 *
 * R10-2R (MIN-3): time spent outside the run's own work ([[outsideBudget]], the progress callback)
 * is not on the budget clock: [[budgetElapsedMs]] excludes it, and the workflow's budget decisions
 * read only [[budgetElapsedMs]] and the per-stage latencies (which never include it), so a slow
 * callback cannot change a status, a reason code or the evidence. [[elapsedMs]] stays the wall time
 * of the request (the audit's `totalLatencyMs`).
 */
final class StageTimer(clock: RuntimeClock, stageTimeoutMs: Long) {
  private val t0 = clock.nanoTime()
  private val latency = mutable.LinkedHashMap.empty[String, Long]
  private var over = false
  private var excludedNs = 0L

  /** Runs `f` off the budget clock: its time is subtracted from [[budgetElapsedMs]]. */
  def outsideBudget[A](f: => A): A = {
    val s = clock.nanoTime()
    try f
    finally excludedNs += math.max(0L, clock.nanoTime() - s)
  }

  /** The elapsed time of the run's own work: wall time minus [[outsideBudget]] time. */
  def budgetElapsedMs: Long = math.max(0L, (clock.nanoTime() - t0 - excludedNs) / 1000000L)

  def apply[A](stage: String)(f: => A): A = {
    if (!latency.contains(stage)) latency(stage) = 0L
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

  /** The stages that ran, in the order they first ran (R10-1 trace instrumentation). */
  def ran: Vector[String] = latency.keys.toVector
}

/**
 * The optional stage progress callback (R10-1 item 8), used by the asynchronous worker to update
 * the job stage. It is called once per stage of [[Stages.All]], in that order, when the run reaches
 * the stage, before the stage's work (also for a stage that has nothing to do for this plan); a run
 * that stops early (a refused question, a failed write) reaches fewer stages.
 *
 * Rule: progress is advisory and can never change the run. A callback that throws a non-fatal
 * exception is caught, the stage is recorded in `WorkflowResult.progressFailures`, and the run
 * continues exactly as without a callback (same plan, evidence, claims, statuses, records). A fatal
 * error (for example `InterruptedException`, a `VirtualMachineError`) is not caught and ends the
 * run without an answer and without any write the run had not yet made. The callback's own time
 * counts in the request's wall-clock total latency (the audit's `totalLatencyMs`), but since R10-2R
 * (MIN-3) it is off the run's budget clock (`StageTimer.outsideBudget`) and outside every stage
 * latency, so a slow callback cannot change a status, a reason code or the evidence.
 */
final class StageProgress(onStage: String => Unit, timer: Option[StageTimer] = None) {
  private val failed = Vector.newBuilder[String]
  private var reached = Set.empty[String]

  def enter(stage: String): Unit =
    if (!reached.contains(stage)) {
      reached += stage
      def call(): Unit =
        try onStage(stage)
        catch { case NonFatal(_) => failed += stage }
      timer.fold(call())(_.outsideBudget(call()))
    }

  def failures: Vector[String] = failed.result()
}

/**
 * The stores of the evidence bundle, its evidence index and the execution trace (R10-1 items 6 and
 * 7; STORAGE.md sections 4.4, 18.4, 18.5). The index lives in the bundle's table.
 */
final case class RuntimeRecords(
    bundles: EvidenceBundles,
    evidenceIndex: EvidenceIndex,
    traces: ExecutionTraces
)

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
    sessions: QuerySessions,
    records: Option[RuntimeRecords] = None
)

/**
 * The Phase 9 runtime workflow (README Phase 9; RAG.md section 13): plan, resolve, read metrics,
 * paths, communities and semantic context, build the bounded bundle, synthesize, verify, assemble
 * the answer from verified claims by fixed templates, check it against the core contract floor
 * (`Validation`, `answerAgainstBundle`), and persist (R10-1, RAG.md section 13.14) the evidence
 * bundle, its evidence index entries, the execution trace, the audit record, the plan and the
 * answer. The public constructor fails startup (`RuntimeConfigException`, `LLM_PLANNER_DISABLED`)
 * when the settings enable the LLM planner or, since R10-1R (R2), when the supplied `QueryPlanner`
 * holds an LLM planner, whatever the settings flag says (L9-7). The package-private constructor's
 * `offlineScriptedLlm` is set only by the package-private, test-only
 * `OfflineRuntime.scriptedLlmWorkflow` (in-memory fakes, offline mode; R10-2R, MIN-1), which keeps
 * the Phase 9 scripted-planner tests of the LLM path runnable. No public path accepts an LLM
 * planner (`QueryPlanner` and `LlmPlanner` construction with a planner is package-private).
 */
final class RuntimeWorkflow private[runtime] (
    settings: RuntimeSettings,
    stages: RuntimeStages,
    synthesizer: Synthesizer,
    planner: QueryPlanner,
    clock: RuntimeClock,
    offlineScriptedLlm: Boolean
) {

  /** The services' wiring: an LLM planner is refused whatever the settings say (L9-7, R2). */
  def this(
      settings: RuntimeSettings,
      stages: RuntimeStages,
      synthesizer: Synthesizer,
      planner: QueryPlanner,
      clock: RuntimeClock = RuntimeClock.System
  ) = this(settings, stages, synthesizer, planner, clock, false)

  RuntimeSettings.startupCheck(settings).left.foreach(e => throw new RuntimeConfigException(e))
  if (planner.holdsLlmPlanner && !(offlineScriptedLlm && settings.mode == SynthesisMode.Offline))
    throw new RuntimeConfigException(RuntimeWorkflow.LlmPlannerSuppliedError)

  private val budgets = settings.budgets

  /** The answer of `question` for the request run `traceId` (a `run1:` ID). */
  def answer(question: String, traceId: String): Either[RuntimeError, AnswerResponse] =
    run(question, traceId).map(_.answer)

  /**
   * One run of `question` for the request run `traceId`. `onStage` is the optional progress
   * callback ([[StageProgress]]): called once per stage of [[Stages.All]], in order; a failing
   * callback never changes the run.
   */
  def run(
      question: String,
      traceId: String,
      onStage: String => Unit = RuntimeWorkflow.NoProgress
  ): Either[RuntimeError, WorkflowResult] =
    execute[RuntimeError](traceId, onStage, identity)((prov, _) =>
      planner.plan(question, traceId, prov)
    )

  /**
   * The services' entry point (R10-1 item 9, D10-D6): runs a core `ApiQueryRequest`, or returns a
   * typed error. `QueryRequestError.Rejected` (services: HTTP 422) names every request field that
   * cannot be honoured or that disagrees with the plan computed from the question, with fixed
   * reasons that never repeat a value ([[RequestConstraints]], RAG.md section 13.14);
   * `QueryRequestError.Failed` is a runtime error (a refused question, a failed write). A field is
   * never silently dropped: it is honoured and visible in the plan (`RequestResult.result.plan`) or
   * in `RequestResult.output`, or rejected. The request's `mode` is the services' concern.
   */
  def runRequest(
      request: ApiQueryRequest,
      traceId: String,
      onStage: String => Unit = RuntimeWorkflow.NoProgress
  ): Either[QueryRequestError, RequestResult] =
    Validation.validate(request) match {
      case Left(es) =>
        Left(
          QueryRequestError.Failed(
            RuntimeError(
              "INVALID_REQUEST",
              s"the request is invalid at ${es.map(_.path).distinct.mkString(", ")}"
            )
          )
        )
      case Right(_) =>
        RequestConstraints.output(request.output) match {
          case Left(rs) => Left(QueryRequestError.Rejected(rs))
          case Right(output) =>
            execute[QueryRequestError](traceId, onStage, QueryRequestError.Failed(_)) { (prov, _) =>
              planner
                .plan(request.question, traceId, prov)
                .left
                .map(QueryRequestError.Failed(_))
                .flatMap { plan0 =>
                  RequestConstraints.check(request, plan0, budgets) match {
                    case Left(rs) => Left(QueryRequestError.Rejected(rs))
                    case Right(o) if o.isEmpty => Right(plan0)
                    case Right(o) =>
                      planner
                        .plan(request.question, traceId, prov, o)
                        .left
                        .map(QueryRequestError.Failed(_))
                  }
                }
            }.map(RequestResult(_, output))
        }
    }

  private def execute[E](traceId: String, onStage: String => Unit, lift: RuntimeError => E)(
      planStage: (RuntimeProvenance, StageTimer) => Either[E, RuntimePlan]
  ): Either[E, WorkflowResult] =
    if (!RunIds.isValid(traceId))
      Left(lift(RuntimeError("INVALID_TRACE_ID", "the trace ID must be a run1: request run ID")))
    else {
      val timed = new StageTimer(clock, budgets.stageTimeoutMs)
      val progress = new StageProgress(onStage, Some(timed))
      val prov = RuntimeProvenance(traceId, stages.graphRunId)
      // R10-2R (MAJ-2, D10-D5): the deterministic reads this run issues are counted here.
      val reads = new ReadLog
      ReadLog.within(reads) {
        for {
          plan <- { progress.enter(Stages.Plan); timed(Stages.Plan)(planStage(prov, timed)) }
          resolvedAll <- {
            progress.enter(Stages.Resolve)
            timed(Stages.Resolve)(resolveAll(plan, prov)).left.map(lift)
          }
          result <- continue(
            plan.plan.question,
            plan,
            resolvedAll,
            prov,
            timed,
            progress,
            reads
          ).left
            .map(lift)
        } yield result.copy(progressFailures = progress.failures)
      }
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
        // R10-2R (NIT-C): the store's message can quote the lookup key, which is the normalized
        // mention (question text), so only the store error code is kept.
        RuntimeError(
          e.code,
          s"${RuntimeWorkflow.ResolutionFailedMessage} (${e.code})",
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
              ReadLog.read(stages.analytics.resolveFilter(kind, text)) match {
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
                                .map(m => DisplayText.label(m.id, m.name))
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
      timed: StageTimer,
      progress: StageProgress,
      reads: ReadLog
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
      if (abstainForIdentity) {
        Vector(Stages.Metrics, Stages.Paths, Stages.Communities).foreach(progress.enter)
        StageOutput.empty
      } else {
        progress.enter(Stages.Metrics)
        val (filter, filterOut) = timed(Stages.Metrics)(filterFor(plan))
        val m = timed(Stages.Metrics)(stages.metrics.run(plan, resolved, filter, prov))
        progress.enter(Stages.Paths)
        val p = timed(Stages.Paths)(stages.paths.run(plan, resolved, prov))
        progress.enter(Stages.Communities)
        val c = timed(Stages.Communities)(stages.communities.run(plan, resolved, prov))
        filterOut ++ m ++ p ++ c
      }
    val wantsSemantic =
      plan.has(QueryOperation.SemanticExplanation) || plan.has(QueryOperation.TopicProfile)
    progress.enter(Stages.Semantic)
    val (context, semanticOut, semanticSeen) =
      stages.semantic match {
        case Some(s) if timed.budgetElapsedMs < budgets.totalTimeoutMs =>
          val (c, o, seen) = timed(Stages.Semantic)(
            s.runObserved(
              plan.plan.question,
              resolved.values.toVector.sorted.headOption,
              plan.windowLabel,
              prov
            )
          )
          (c, o, Some(seen))
        case Some(_) =>
          (
            Vector.empty[SemanticContextItem],
            StageOutput(
              reasons = Vector(AnswerReasonCode.BudgetExceeded),
              budgetLimits = Vector(AnswerText.TimeBudget)
            ),
            None
          )
        case None => (Vector.empty[SemanticContextItem], StageOutput.empty, None)
      }
    // R-P11-1D MINOR-1: stored names and titles reach the synthesizer, the verifier and the
    // rendered text only when they pass DisplayText.safe; a withheld one adds the fixed note.
    val out = DisplayText.screen(identityOut ++ readOut ++ semanticOut)
    val qid = plan.plan.queryId
    progress.enter(Stages.Evidence)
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
      progress.enter(Stages.Synthesis)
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
      progress.enter(Stages.Verification)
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
        out.copy(
          notes = (out.notes ++ teamWorkNotes ++ plan.metricNote).distinct,
          budgetLimits = limits
        ),
        context,
        verified.map(_._2),
        timed,
        prov,
        progress,
        TraceObservations(
          // R10-2R (MAJ-2): only when a stage actually issued a deterministic read; a read stage
          // that ran with nothing to read for this plan does not count.
          graphReadsRan = reads.issued > 0,
          semantic = semanticSeen,
          appliedFilters = out.filters
        )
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
      prov: RuntimeProvenance,
      progress: StageProgress,
      observed: TraceObservations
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
        // R10-4R (NIT-3): fixed text and a fixed rule identifier, never the validator's text.
        .map(_ =>
          err("CLAIM_INVALID")(
            RuntimeWorkflow.contractMessage(RuntimeWorkflow.ClaimInvalidMessage, "CLAIM_CONTRACT")
          )
        )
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
        .map(_ =>
          err("ANSWER_CONTRACT_VIOLATION")(
            RuntimeWorkflow
              .contractMessage(RuntimeWorkflow.AnswerContractMessage, "ANSWER_CONTRACT")
          )
        )
      floor = RuntimeValidators.answerAgainstBundle(answer, bundle)
      _ <-
        if (floor.isEmpty) Right(())
        else
          Left(
            err("ANSWER_CONTRACT_VIOLATION")(
              RuntimeWorkflow
                .contractMessage(RuntimeWorkflow.AnswerContractMessage, "EVIDENCE_FLOOR")
            )
          )
    } yield answer
    built.flatMap { answer =>
      progress.enter(Stages.Audit)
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
      // R10-1 (RAG.md section 13.14): every record is written before the answer is returned, in
      // the order bundle, evidence index, trace, audit, plan, answer. Any failed write is a typed
      // RuntimeError and no answer is returned, so no claim (verified or not) is ever reported
      // without its stored evidence. Writes made before the failure stay (each is idempotent).
      for {
        a <- audit.left.map(_ =>
          err("AUDIT_INVALID")(
            RuntimeWorkflow.contractMessage(RuntimeWorkflow.AuditInvalidMessage, "AUDIT_RECORD")
          )
        )
        _ <- Validation
          .validate(a)
          .left
          .map(_ =>
            err("AUDIT_INVALID")(
              RuntimeWorkflow.contractMessage(RuntimeWorkflow.AuditInvalidMessage, "AUDIT_CONTRACT")
            )
          )
        trace <- ExecutionTracing
          .build(qid, prov, observed, a.recordedAt)
          .left
          .map(err("TRACE_INVALID"))
        _ <- stages.records.fold[Either[RuntimeError, Unit]](Right(()))(r =>
          RuntimeWorkflow.persistRecords(r, bundle, trace, a.recordedAt).left.map {
            case (code, detail) => err(code)(detail)
          }
        )
        _ <- RuntimeWorkflow.persistAudit(stages.audits, a).left.map(err("AUDIT_NOT_PERSISTED"))
        createdAt = a.recordedAt
        _ <- stages.sessions
          .savePlan(plan.plan, createdAt)
          .left
          .map(e => err("PLAN_NOT_PERSISTED")(e.code))
        _ <- stages.sessions
          .saveAnswer(answer, createdAt)
          .left
          .map(e => err("ANSWER_NOT_PERSISTED")(e.code))
      } yield WorkflowResult(
        plan,
        resolutions,
        bundle,
        answer,
        a,
        context,
        outcomes,
        trace,
        stages.records.isDefined
      )
    }
  }
}

object RuntimeWorkflow {

  /**
   * R10-4R (NIT-3): the fixed texts of CLAIM_INVALID, ANSWER_CONTRACT_VIOLATION and AUDIT_INVALID.
   * The validators' messages can quote a value (evidence or template text), so, as for
   * PLAN_INVALID, a refusal names only a fixed rule identifier ([[ContractRuleIds]]).
   */
  val ClaimInvalidMessage: String =
    "a claim does not satisfy the core AnswerClaim contract, so no answer is returned"

  val AnswerContractMessage: String =
    "the answer does not satisfy the answer contract or the evidence floor, so it is not returned"

  val AuditInvalidMessage: String =
    "the audit record does not satisfy the core contract, so no answer is returned"

  /**
   * The rule identifiers these refusals may name: the core claim contract (ID or provenance), the
   * core answer contract, the evidence floor (`RuntimeValidators.answerAgainstBundle`), the audit
   * record assembly and the core audit contract.
   */
  val ContractRuleIds: Vector[String] =
    Vector("CLAIM_CONTRACT", "ANSWER_CONTRACT", "EVIDENCE_FLOOR", "AUDIT_RECORD", "AUDIT_CONTRACT")

  /** A fixed refusal text naming one rule of [[ContractRuleIds]] (never a value). */
  def contractMessage(base: String, rule: String): String =
    s"$base (violated rule: ${if (ContractRuleIds.contains(rule)) rule else "OTHER"})"

  /** The default progress callback: nothing. */
  val NoProgress: String => Unit = _ => ()

  /**
   * The startup path of a service wiring (R10-1): the workflow, or a typed error when the settings
   * enable the LLM planner (`LLM_PLANNER_DISABLED`, L9-7), are otherwise invalid
   * (`INVALID_RUNTIME_CONFIG`), or the stages have no [[RuntimeRecords]] (`RECORDS_NOT_CONFIGURED`:
   * the bundle, evidence index and trace would not be stored).
   */
  def create(
      settings: RuntimeSettings,
      stages: RuntimeStages,
      synthesizer: Synthesizer,
      planner: QueryPlanner,
      clock: RuntimeClock = RuntimeClock.System
  ): Either[RuntimeConfigError, RuntimeWorkflow] =
    RuntimeSettings.startupCheck(settings).flatMap { s =>
      if (planner.holdsLlmPlanner) Left(LlmPlannerSuppliedError)
      else if (stages.records.isEmpty)
        Left(
          RuntimeConfigError(
            RecordsNotConfiguredCode,
            "the runtime stages have no evidence bundle, evidence index and trace stores"
          )
        )
      else Right(new RuntimeWorkflow(s, stages, synthesizer, planner, clock))
    }

  val RecordsNotConfiguredCode: String = "RECORDS_NOT_CONFIGURED"

  /** The fixed start of a failed researcher resolution (R10-2R, NIT-C); the store code follows. */
  val ResolutionFailedMessage: String = "researcher resolution failed"

  /** The fixed message of a supplied `QueryPlanner` that holds an LLM planner (R10-1R, R2). */
  val LlmPlannerSuppliedMessage: String =
    "the supplied query planner holds an LLM planner, which is refused in every mode: the live " +
      "LLM planner stays disabled until the human enables it in a later phase (L9-7)"

  /** The typed startup error of a supplied LLM planner (code `LLM_PLANNER_DISABLED`, R2). */
  val LlmPlannerSuppliedError: RuntimeConfigError =
    RuntimeConfigError(RuntimeSettings.LlmPlannerDisabledCode, LlmPlannerSuppliedMessage)

  /**
   * Writes the bundle (`EvidenceBundles.put`), then its evidence index entries
   * (`EvidenceIndex.putBundle`, after the bundle so an entry never names a missing bundle), then
   * the trace (`ExecutionTraces.put`). A failure is `(code, store error code)`:
   * `BUNDLE_NOT_PERSISTED` (also when another bundle with this ID is stored: the claims were
   * verified against this one), `EVIDENCE_INDEX_NOT_PERSISTED`, `TRACE_NOT_PERSISTED`. A stored
   * trace of the same query that differs only in `recordedAt` (an earlier attempt of the same
   * request run, for example a job retried after its lease expired) is kept; any other stored trace
   * is a conflict.
   */
  def persistRecords(
      r: RuntimeRecords,
      bundle: EvidenceBundle,
      trace: QueryExecutionTrace,
      recordedAt: String
  ): Either[(String, String), Unit] =
    for {
      b <- r.bundles.put(bundle).left.map(e => ("BUNDLE_NOT_PERSISTED", e.code))
      _ <- b._2.value match {
        case IdempotentOutcome.Conflict(code, _) => Left(("BUNDLE_NOT_PERSISTED", code))
        case _ => Right(())
      }
      _ <- r.evidenceIndex
        .putBundle(bundle, recordedAt)
        .left
        .map(e => ("EVIDENCE_INDEX_NOT_PERSISTED", e.code))
      t <- r.traces.put(trace).left.map(e => ("TRACE_NOT_PERSISTED", e.code))
      _ <- t.value match {
        case IdempotentOutcome.Conflict(code, _) =>
          r.traces.get(trace.queryId) match {
            case Right(Some(stored)) if stored.copy(recordedAt = trace.recordedAt) == trace =>
              Right(())
            case Right(_) => Left(("TRACE_NOT_PERSISTED", code))
            case Left(e) => Left(("TRACE_NOT_PERSISTED", e.code))
          }
        case _ => Right(())
      }
    } yield ()

  /**
   * Writes the audit record (R10-2R, MIN-2; as for the trace in [[persistRecords]]). A stored audit
   * of the same query that differs only in its timing fields (`stageLatencyMs`, `totalLatencyMs`)
   * or `recordedAt` (an earlier attempt of the same request run, for example a job retried after
   * its lease expired) is kept. Any other stored audit (another answer, plan, evidence or status)
   * is a conflict: `Left(store error code)`, and the workflow returns `AUDIT_NOT_PERSISTED` and no
   * answer, so an answer is never returned beside an audit of a different answer.
   */
  def persistAudit(audits: QueryAudits, a: QueryAuditRecord): Either[String, Unit] =
    audits.put(a).left.map(_.code).flatMap { t =>
      t.value match {
        case IdempotentOutcome.Conflict(code, _) =>
          audits.get(a.queryId) match {
            case Right(Some(stored)) if sameExceptTiming(stored, a) => Right(())
            case Right(_) => Left(code)
            case Left(e) => Left(e.code)
          }
        case _ => Right(())
      }
    }

  /** True when the two audits differ at most in their timing fields and `recordedAt`. */
  def sameExceptTiming(stored: QueryAuditRecord, a: QueryAuditRecord): Boolean =
    stored.copy(
      stageLatencyMs = a.stageLatencyMs,
      totalLatencyMs = a.totalLatencyMs,
      recordedAt = a.recordedAt
    ) == a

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
        // R-P11-1D NIT-3: a count the provider did not report stays absent, never 0.
        (u.modelId, u.inputTokens, u.outputTokens)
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
          r.candidates
            .map(c => DisplayText.label(c.researcherId, Some(c.displayName)))
            .mkString(", ") +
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
