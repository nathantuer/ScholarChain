package scholarchain.rag.runtime

import scholarchain.core.ids.{IdEncoding, StableIds}
import scholarchain.core.json.RankingEvidence
import scholarchain.core.model.*
import scholarchain.rag.context.{SemanticContext, SemanticQuery}
import scholarchain.rag.context.SemanticContextItem
import scholarchain.storage.embedding.{RetrievalError, SearchFilters}
import scholarchain.storage.graph.{CypherQueries, HopBound, ResultLimit}
import scholarchain.storage.ports.{GraphQuery, StoreError}
import scholarchain.storage.repo.{EntityLink, EntityLinkCache, ResearcherMetricCache}
import scholarchain.storage.runtime.{ExactRankings, GraphAnalyticsReads, RankingRequest, TableRow}

/** Which facts of one bundle item a claim group uses (RAG.md section 13.7). */
final case class Pick(
    evidenceId: String,
    predicates: Set[ClaimPredicate],
    subjectId: Option[String] = None
)

/** One planned claim: picks of facts and the eligibility filters of its windowed assertions. */
final case class GroupSpec(
    kind: String,
    picks: Vector[Pick],
    filters: Vector[EligibilityFilter] = Vector.empty
)

/**
 * What a stage contributes: evidence items, claim groups, display names (researcher, work and
 * institution IDs to names read from stored records), reason codes, and fixed notes for the
 * answer's uncertainty section. `budgetLimits` names, in fixed words, each budget a stage cut its
 * output at (R-P9-2 NIT-2), so the `BUDGET_EXCEEDED` sentence states which limit was reached.
 */
final case class StageOutput(
    items: Vector[EvidenceItem] = Vector.empty,
    groups: Vector[GroupSpec] = Vector.empty,
    names: Map[String, String] = Map.empty,
    reasons: Vector[AnswerReasonCode] = Vector.empty,
    notes: Vector[String] = Vector.empty,
    filters: Vector[EligibilityFilter] = Vector.empty,
    undecidedMentions: Vector[String] = Vector.empty,
    budgetLimits: Vector[String] = Vector.empty
) {
  def ++(o: StageOutput): StageOutput =
    StageOutput(
      items ++ o.items,
      groups ++ o.groups,
      names ++ o.names,
      (reasons ++ o.reasons).distinct,
      (notes ++ o.notes).distinct,
      (filters ++ o.filters).distinct,
      (undecidedMentions ++ o.undecidedMentions).distinct,
      (budgetLimits ++ o.budgetLimits).distinct
    )
}

object StageOutput {
  val empty: StageOutput = StageOutput()

  def failed(stage: String, e: StoreError): StageOutput =
    StageOutput(
      reasons = Vector(AnswerReasonCode.InsufficientEvidence),
      notes = Vector(s"The $stage read failed (${e.code}); its evidence is missing.")
    )
}

/** Shared helpers of the read stages. */
private[runtime] object StageSupport {

  def item(d: EvidenceDraft, prov: RuntimeProvenance): Either[StoreError, EvidenceItem] =
    EvidenceBuilder.item(d, prov).left.map(m => StoreError.validation("EVIDENCE_INVALID", m))

  def items(
      ds: Vector[EvidenceDraft],
      prov: RuntimeProvenance
  ): Either[StoreError, Vector[EvidenceItem]] =
    ds.foldLeft[Either[StoreError, Vector[EvidenceItem]]](Right(Vector.empty))((acc, d) =>
      acc.flatMap(v => item(d, prov).map(v :+ _))
    )

  def all[A, B](xs: Vector[A])(f: A => Either[StoreError, B]): Either[StoreError, Vector[B]] =
    xs.foldLeft[Either[StoreError, Vector[B]]](Right(Vector.empty))((acc, x) =>
      acc.flatMap(v => f(x).map(v :+ _))
    )

  def tableDraft[A: upickle.default.ReadWriter](
      t: EvidenceType,
      row: TableRow[A],
      recordType: String,
      key: String,
      graphRunId: String,
      ids: Vector[String]
  ): EvidenceDraft =
    EvidenceDraft.payload(
      t,
      EvidenceDraft.tableRow(row.file.path, recordType, key),
      graphRunId,
      recordType,
      row.record,
      ids
    )

  def metricDraft(m: ResearcherMetricsV2, sourceUri: String, graphRunId: String): EvidenceDraft =
    EvidenceDraft.payload(
      EvidenceType.Metric,
      sourceUri,
      graphRunId,
      "ResearcherMetricsV2",
      m,
      Vector(m.researcherId)
    )

  def workDrafts(
      graph: GraphAnalyticsReads,
      workIds: Vector[String],
      graphRunId: String
  ): Either[StoreError, Vector[(EvidenceDraft, WorkRead)]] =
    if (workIds.isEmpty) Right(Vector.empty)
    else
      ReadLog
        .read(graph.works(workIds.take(20)))
        .map(_.map { w =>
          val r = WorkRead(w.workId, w.title, w.year, w.authorCount)
          (
            EvidenceDraft.payload(
              EvidenceType.WorkMetadata,
              EvidenceDraft.urn("neptune", graphRunId, "work", w.workId),
              graphRunId,
              "WorkRead",
              r,
              Vector(w.workId),
              workId = Some(w.workId)
            ),
            r
          )
        })

  def edgeDraft(e: CoauthorEdgeRead, graphRunId: String): EvidenceDraft =
    EvidenceDraft.payload(
      EvidenceType.CoauthorEdge,
      EvidenceDraft.urn("neptune", graphRunId, "edge", e.graphEdgeId),
      graphRunId,
      "CoauthorEdgeRead",
      e,
      Vector(e.graphEdgeId, e.coauthorEdgeId),
      graphPath = Some(Vector(e.researcherA, e.researcherB))
    )

  /**
   * A Q1 neighbour-listing edge (R-P11-1D MINOR-2): its own URN part `edge-listing`, so the
   * evidence ID differs from the Q2 [[edgeDraft]] of the same edge, whose content also holds the
   * supporting works. One evidence ID therefore always denotes one content.
   */
  def listingDraft(e: CoauthorEdgeListingRead, graphRunId: String): EvidenceDraft =
    EvidenceDraft.payload(
      EvidenceType.CoauthorEdge,
      EvidenceDraft.urn("neptune", graphRunId, "edge-listing", e.graphEdgeId),
      graphRunId,
      "CoauthorEdgeListingRead",
      e,
      Vector(e.graphEdgeId, e.coauthorEdgeId),
      graphPath = Some(Vector(e.researcherA, e.researcherB))
    )

  def researcherNames(
      graph: Option[GraphQuery],
      ids: Vector[String],
      graphRunId: String
  ): Map[String, String] =
    graph.fold(Map.empty[String, String]) { g =>
      ids.distinct.flatMap { id =>
        CypherQueries
          .researcherVertex(id, graphRunId)
          .flatMap(c => ReadLog.read(CypherQueries.run(g, c)))
          .flatMap(CypherQueries.decodeResearcher)
          .toOption
          .flatten
          .flatMap(r => r.displayName.map(id -> _))
      }.toMap
    }

  def pair(a: String, b: String): (String, String) =
    if (IdEncoding.compareUtf8(a, b) < 0) (a, b) else (b, a)
}

// -------------------------------------------------------------------------------------------------
// Stage 2: ResearcherResolver.
// -------------------------------------------------------------------------------------------------

/**
 * ResearcherResolver (README Phase 9 stage 2; RAG.md section 13.3). A mention is looked up by its
 * `name:` key (core `TextNormalization.name`) in the entity-link cache of the graph run. Rule: the
 * mention is `RESOLVED` only when exactly one researcher of the run carries that normalized name;
 * two or more are `AMBIGUOUS` and none `NOT_FOUND`, and the workflow abstains for that subject
 * (never picks one). Every candidate carries its affiliations (A1), up to five coauthors of the
 * window as context (Q1), the link's evidence, and confidence 1/n for n candidates (name evidence
 * alone cannot tell them apart).
 */
final class ResearcherResolver(
    links: EntityLinkCache,
    analytics: GraphAnalyticsReads,
    graph: Option[GraphQuery],
    graphRunId: String
) {

  def resolve(
      mention: String,
      windowLabel: String,
      prov: RuntimeProvenance,
      question: Option[String] = None
  ): Either[StoreError, (ResearcherResolution, StageOutput)] =
    EntityLink.nameKey(mention) match {
      case Left(_) =>
        Right(
          (
            ResearcherResolution(mention, ResolutionStatus.NotFound, Vector.empty, None),
            StageOutput.empty
          )
        )
      case Right(key) =>
        ReadLog.read(links.lookup(key, graphRunId)).flatMap { ls0 =>
          val ls = ls0
            .distinctBy(_.researcherId)
            .sortWith((a, b) => IdEncoding.compareUtf8(a.researcherId, b.researcherId) < 0)
          val n = ls.size
          StageSupport
            .all(ls) { l =>
              val read = IdentityLinkRead(
                mention,
                l.lookupKey,
                l.researcherId,
                l.displayName,
                l.identityStatus,
                l.linkKind.wire,
                l.evidenceIds
              )
              val d = EvidenceDraft.payload(
                EvidenceType.MatchDecision,
                EvidenceDraft.urn(
                  "dynamodb",
                  "entity-link",
                  l.lookupKey,
                  s"${l.graphRunId}#${l.researcherId}"
                ),
                graphRunId,
                "IdentityLinkRead",
                read,
                (l.researcherId +: l.evidenceIds.filter(e => StableIds.kindOf(e).isDefined))
                  .take(20)
              )
              StageSupport.item(d, prov).map { it =>
                val insts = ReadLog
                  .read(analytics.affiliations(l.researcherId))
                  .toOption
                  .getOrElse(Vector.empty)
                val context = graph
                  .flatMap(g =>
                    (for {
                      lim <- ResultLimit.forRequest(5)
                      call <- CypherQueries.neighbours(l.researcherId, windowLabel, graphRunId, lim)
                      rows <- ReadLog.read(CypherQueries.run(g, call))
                      ns <- CypherQueries.decodeNeighbours(rows, 5)
                    } yield ns.map(_.coauthorId)).toOption
                  )
                  .getOrElse(Vector.empty)
                val cand = ResolutionCandidate(
                  l.researcherId,
                  l.displayName,
                  Vector.empty,
                  IdEncoding.sortedDistinct(insts.map(_.institutionId)),
                  IdEncoding.sortedDistinct(context.filterNot(_ == l.researcherId)),
                  1.0 / n.toDouble,
                  Vector(it.evidenceId)
                )
                (cand, it)
              }
            }
            .map { cs =>
              // Review R-P9 m4: a single link resolves only when its identity status is decided
              // (CLUSTERED or SINGLETON, D4-7). A lone SINGLETON_UNDECIDED researcher (or an
              // unknown status) is not chosen: the mention is NOT_FOUND with no candidate (core
              // requires none), a fixed note names the researcher and status, and the answer
              // abstains with INSUFFICIENT_EVIDENCE.
              val undecided = n == 1 && !ResearcherResolver.Decided.contains(ls.head.identityStatus)
              if (undecided)
                (
                  ResearcherResolution(mention, ResolutionStatus.NotFound, Vector.empty, None),
                  StageOutput(
                    items = cs.map(_._2),
                    names = ls.map(l => l.researcherId -> l.displayName).toMap,
                    reasons = Vector(AnswerReasonCode.InsufficientEvidence),
                    // R9-8 NIT-1: the mention is quoted only when it occurs in the question
                    // (PlanGrammar.occursIn, as for every other quoted mention); otherwise, and
                    // when no question is given, the line opens with fixed text.
                    notes = Vector(
                      (if (question.exists(PlanGrammar.occursIn(_, mention)))
                         s"The name \"$mention\""
                       else "A requested researcher name") +
                        " matches one researcher, " +
                        DisplayText.label(ls.head.researcherId, Some(ls.head.displayName)) +
                        ", whose identity is not decided " +
                        s"(${ls.head.identityStatus}); no researcher was chosen."
                    ),
                    undecidedMentions = Vector(mention)
                  )
                )
              else {
                val cands = cs.map(_._1)
                val status = n match {
                  case 0 => ResolutionStatus.NotFound
                  case 1 => ResolutionStatus.Resolved
                  case _ => ResolutionStatus.Ambiguous
                }
                val selected = Option.when(n == 1)(cands.head.researcherId)
                val groups = selected.toVector.map(r =>
                  GroupSpec(
                    "identity",
                    Vector(
                      Pick(cs.head._2.evidenceId, Set(ClaimPredicate.IdentityResolution), Some(r))
                    )
                  )
                )
                (
                  ResearcherResolution(mention, status, cands, selected),
                  StageOutput(
                    items = cs.map(_._2),
                    groups = groups,
                    names = ls.map(l => l.researcherId -> l.displayName).toMap
                  )
                )
              }
            }
        }
    }
}

object ResearcherResolver {

  /** Identity statuses that are decided (D4-7): only these resolve a single link. */
  val Decided: Set[String] = Set(IdentityStatus.Clustered.wire, IdentityStatus.Singleton.wire)
}

// -------------------------------------------------------------------------------------------------
// Stage 3: CollaborationMetrics.
// -------------------------------------------------------------------------------------------------

/**
 * CollaborationMetrics (README Phase 9 stage 3; RAG.md section 13.4): exact stored
 * `ResearcherMetricsV2` values (DynamoDB `ResearcherMetricCache`, hash-checked) with policy
 * version, window label and graph run, and exact rankings through storage's `ExactRankings` (the
 * complete eligible set; never a filtered global top-K). An incomplete ranking is evidence of its
 * own incompleteness only (`RANKING_INCOMPLETE`): it yields no rank claims.
 */
final class CollaborationMetrics(
    rankings: ExactRankings,
    metricCache: ResearcherMetricCache,
    metricTableName: String,
    analytics: GraphAnalyticsReads,
    graph: Option[GraphQuery],
    graphRunId: String,
    budgets: RuntimeBudgets
) {

  import ClaimPredicate as P

  val Profile: Set[ClaimPredicate] = Set(
    P.PublicationCount,
    P.DistinctCoauthorCount,
    P.TotalCoauthorOccurrences,
    P.AverageCoauthorsPerPaper,
    P.MaximumCoauthorsOnOnePaper,
    P.WeightedDegree
  )

  val TeamSize: Set[ClaimPredicate] = Set(P.MaximumCoauthorsOnOnePaper, P.MaximumTeamWork)
  val WorkFacts: Set[ClaimPredicate] = Set(P.WorkAuthorCount, P.WorkTitle, P.WorkYear)

  /** The predicate that states a rankable metric's value. */
  def predicateOf(m: CollaborationMetric): Option[ClaimPredicate] =
    CollaborationMetrics.predicateOf(m)

  /** Metric items of researchers in a window (missing records are reported, never invented). */
  def metrics(
      ids: Vector[String],
      windowLabel: String,
      prov: RuntimeProvenance
  ): Either[StoreError, (Map[String, (ResearcherMetricsV2, EvidenceItem)], Vector[String])] =
    ReadLog
      .read(
        metricCache.getMany(ids, graphRunId, windowLabel, math.max(1, math.min(5000, ids.size)))
      )
      .flatMap { b =>
        StageSupport
          .all(b.found) { h =>
            val uri = EvidenceDraft.urn("dynamodb", metricTableName, h.key.pk, h.key.sk)
            StageSupport
              .item(StageSupport.metricDraft(h.record, uri, graphRunId), prov)
              .map(i => h.record.researcherId -> (h.record, i))
          }
          .map(xs => (xs.toMap, b.missing))
      }

  /** Max-team works (W2) of the given metric records, at most three per researcher. */
  def teamWorks(
      ms: Vector[ResearcherMetricsV2],
      prov: RuntimeProvenance
  ): Either[StoreError, (Map[String, Vector[EvidenceItem]], Map[String, String])] = {
    val wanted = ms.flatMap(_.maxTeamWorkIds.take(3)).distinct
    StageSupport.workDrafts(analytics, wanted, graphRunId).flatMap { ws =>
      StageSupport.all(ws)((d, w) => StageSupport.item(d, prov).map(i => (w, i))).map { done =>
        val byWork = done.map((w, i) => w.workId -> i).toMap
        (
          ms.map(m => m.researcherId -> m.maxTeamWorkIds.take(3).flatMap(byWork.get)).toMap,
          done.flatMap((w, _) => w.title.map(w.workId -> _)).toMap
        )
      }
    }
  }

  /** True when the metric item states a value of `p` for researcher `r` (re-derived facts). */
  private def hasValue(i: EvidenceItem, p: ClaimPredicate, r: String): Boolean =
    EvidenceFacts
      .of(i, graphRunId)
      .toOption
      .exists(_.exists(f => f.predicate == p && f.subjectId == r))

  /**
   * Review R-P9 M3 (safeguard 4): the researchers whose metric record holds no value of the
   * requested predicate get `INSUFFICIENT_EVIDENCE` and the fixed "not computed" note naming the
   * metric; no value is stated for them (a missing value is never zero, section 13.4).
   */
  private def notComputed(
      metric: String,
      p: ClaimPredicate,
      recs: Vector[(String, EvidenceItem)],
      w: String
  ): StageOutput = {
    val ids = recs.collect { case (r, i) if !hasValue(i, p, r) => r }
    CollaborationMetrics
      .notComputedText(metric, ids, w)
      .fold(StageOutput.empty)(n =>
        StageOutput(reasons = Vector(AnswerReasonCode.InsufficientEvidence), notes = Vector(n))
      )
  }

  def run(
      plan: RuntimePlan,
      resolved: Map[String, String],
      filterOf: Option[EligibilityFilter],
      prov: RuntimeProvenance
  ): StageOutput = {
    val w = plan.windowLabel
    val out = Vector.newBuilder[StageOutput]
    val namedSteps = plan.steps.filter(s =>
      Set(
        QueryOperation.CoauthorBreadth,
        QueryOperation.MaximumTeamSize,
        QueryOperation.BridgeResearchers
      )
        .contains(s.operation) && s.parameters.contains(PlanParameters.ResearcherName)
    )
    plan.steps.find(_.operation == QueryOperation.ResearcherRanking).foreach { rs =>
      out += ranking(plan, rs, filterOf, prov)
    }
    namedSteps.foreach { s =>
      val ids = Vector(PlanParameters.ResearcherName, PlanParameters.SecondResearcherName)
        .flatMap(s.parameters.get)
        .flatMap(resolved.get)
      out += named(s, ids, w, prov)
    }
    plan.steps.filter(_.operation == QueryOperation.TemporalChange).foreach { s =>
      s.parameters.get(PlanParameters.ResearcherName).flatMap(resolved.get).foreach { r =>
        out += temporal(s, r, prov)
      }
    }
    // A coauthor listing also states the total breadth, so a cut list is never read as complete.
    plan.steps
      .filter(s =>
        s.operation == QueryOperation.DirectCollaboration &&
          !s.parameters.contains(PlanParameters.SecondResearcherName)
      )
      .flatMap(_.parameters.get(PlanParameters.ResearcherName))
      .flatMap(resolved.get)
      .foreach { r =>
        out += (metrics(Vector(r), w, prov) match {
          case Left(e) => StageOutput.failed("metrics", e)
          case Right((m, _)) =>
            StageOutput(
              items = m.values.map(_._2).toVector,
              groups = m.values.toVector.map((_, i) =>
                GroupSpec("breadth", Vector(Pick(i.evidenceId, Set(P.DistinctCoauthorCount))))
              )
            )
        })
      }
    out.result().foldLeft(StageOutput.empty)(_ ++ _)
  }

  private def named(
      s: QueryStep,
      ids: Vector[String],
      w: String,
      prov: RuntimeProvenance
  ): StageOutput =
    metrics(ids, w, prov) match {
      case Left(e) => StageOutput.failed("metrics", e)
      case Right((m, missing)) =>
        val base = StageOutput(
          items = m.values.map(_._2).toVector,
          reasons = Option.when(missing.nonEmpty)(AnswerReasonCode.InsufficientEvidence).toVector,
          notes = missing.map(r => s"No metric record exists for $r in $w.")
        )
        s.operation match {
          case QueryOperation.CoauthorBreadth =>
            val requested = s.parameters
              .get(PlanParameters.Metric)
              .flatMap(CollaborationMetric.fromWire)
              .flatMap(x => predicateOf(x).map(x -> _))
            val extra = requested.map(_._2).toSet
            val recs = ids.flatMap(r => m.get(r).map(x => r -> x._2))
            base.copy(groups =
              ids
                .flatMap(m.get)
                .map((_, i) => GroupSpec("profile", Vector(Pick(i.evidenceId, Profile ++ extra))))
            ) ++ requested.fold(StageOutput.empty)((x, p) =>
              notComputed(ClaimRenderer.metricName(Some(x.wire)), p, recs, w)
            )
          case QueryOperation.MaximumTeamSize =>
            teamWorks(ids.flatMap(m.get).map(_._1), prov) match {
              case Left(e) => base ++ StageOutput.failed("works", e)
              case Right((works, titles)) =>
                base.copy(
                  items = base.items ++ works.values.flatten,
                  names = titles,
                  groups = ids.flatMap(m.get).map { (rec, i) =>
                    GroupSpec(
                      "team-size",
                      Pick(i.evidenceId, TeamSize) +: works
                        .getOrElse(rec.researcherId, Vector.empty)
                        .map(wi => Pick(wi.evidenceId, WorkFacts))
                    )
                  }
                )
            }
          case QueryOperation.BridgeResearchers =>
            val bridges = StageSupport.all(ids) { r =>
              ReadLog
                .read(analytics.bridges(r, w))
                .flatMap(rows =>
                  StageSupport
                    .items(
                      rows.map(row =>
                        StageSupport.tableDraft(
                          EvidenceType.Metric,
                          row,
                          "BridgeMetric",
                          s"$r/${row.record.measure.wire}",
                          graphRunId,
                          Vector(r)
                        )
                      ),
                      prov
                    )
                    .map(is => r -> is)
                )
            }
            val measure =
              s.parameters.get(PlanParameters.BridgeMeasureKey).flatMap(BridgeMeasure.fromWire)
            bridges match {
              case Left(e) => base ++ StageOutput.failed("bridge", e)
              case Right(bs) =>
                // R-P9 M3: no stored BridgeMetric row (of the requested measure) is never a value.
                val missingRows = bs.collect {
                  case (r, is)
                      if m.contains(r) && !is.exists(i =>
                        measure.fold(hasValue(i, P.BridgeScore, r))(x =>
                          EvidenceFacts
                            .of(i, graphRunId)
                            .toOption
                            .exists(
                              _.exists(f =>
                                f.predicate == P.BridgeScore && f.subjectId == r &&
                                  f.measure.contains(x.wire)
                              )
                            )
                        )
                      ) =>
                    r
                }
                val label =
                  "bridge score" + measure.fold("")(x =>
                    s" (${ClaimRenderer.measureName(Some(x.wire))})"
                  )
                val gap = CollaborationMetrics
                  .notComputedText(label, missingRows, w)
                  .fold(StageOutput.empty)(n =>
                    StageOutput(
                      reasons = Vector(AnswerReasonCode.InsufficientEvidence),
                      notes = Vector(n)
                    )
                  )
                gap ++ base.copy(
                  items = base.items ++ bs.flatMap(_._2),
                  groups = bs.flatMap { (r, is) =>
                    m.get(r).map { (_, mi) =>
                      GroupSpec(
                        "bridge",
                        Pick(mi.evidenceId, Set(P.DistinctCoauthorCount, P.Coreness)) +: is
                          .map(i => Pick(i.evidenceId, Set(P.BridgeScore)))
                      )
                    }
                  }
                )
            }
          case _ => base
        }
    }

  private def temporal(s: QueryStep, r: String, prov: RuntimeProvenance): StageOutput = {
    val metric = s.parameters
      .get(PlanParameters.Metric)
      .flatMap(CollaborationMetric.fromWire)
      .flatMap(predicateOf)
      .getOrElse(P.DistinctCoauthorCount)
    val windows =
      Vector(PlanParameters.FromWindow, PlanParameters.ToWindow).flatMap(s.parameters.get)
    StageSupport.all(windows)(win =>
      metrics(Vector(r), win, prov).map(x => (win, x._1.get(r)))
    ) match {
      case Left(e) => StageOutput.failed("metrics", e)
      case Right(per) =>
        val found = per.flatMap((_, x) => x)
        val missing = per.collect { case (win, None) => win }
        val metricName = ClaimRenderer.metricName(
          s.parameters
            .get(PlanParameters.Metric)
            .orElse(Some(CollaborationMetric.DistinctCoauthorCount.wire))
        )
        val gaps = per
          .collect { case (win, Some((_, i))) =>
            notComputed(metricName, metric, Vector(r -> i), win)
          }
          .foldLeft(StageOutput.empty)(_ ++ _)
        gaps ++ StageOutput(
          items = found.map(_._2),
          groups = Option
            .when(found.nonEmpty)(
              GroupSpec("temporal", found.map((_, i) => Pick(i.evidenceId, Set(metric))))
            )
            .toVector,
          reasons = Option.when(missing.nonEmpty)(AnswerReasonCode.InsufficientEvidence).toVector,
          notes = missing.map(win => s"$r has no metric record in $win (no works in that window).")
        )
    }
  }

  /**
   * The researchers an incomplete ranking could not evaluate because their metric record is missing
   * (T9 D4): a bounded list by name and ID, with the total when the list is cut. No rank, value or
   * order is stated; the list is sorted by researcher ID, as the `RankingRecord` stores it.
   */
  private def missingRecordNote(r: RankingRecord, w: String): Vector[String] = {
    val ids = r.excluded
      .filter(_.reason == RankingExclusionReason.MissingMetricRecord)
      .map(_.researcherId)
    val shown = ids.take(CollaborationMetrics.MaxListedExclusions)
    CollaborationMetrics
      .missingRecordText(ids, StageSupport.researcherNames(graph, shown, graphRunId), w)
      .toVector
  }

  private def ranking(
      plan: RuntimePlan,
      s: QueryStep,
      filterOf: Option[EligibilityFilter],
      prov: RuntimeProvenance
  ): StageOutput = {
    val w = plan.windowLabel
    val metric = s.parameters.get(PlanParameters.Metric).flatMap(CollaborationMetric.fromWire).get
    val limit =
      s.parameters.get(PlanParameters.Limit).flatMap(_.toIntOption).getOrElse(budgets.defaultLimit)
    val requested =
      s.parameters.get(PlanParameters.BridgeMeasureKey).flatMap(BridgeMeasure.fromWire)
    val filterSet = Vector(PlanParameters.Topic, PlanParameters.Venue, PlanParameters.Institution)
      .exists(s.parameters.contains)
    if (filterSet && filterOf.isEmpty)
      StageOutput.empty // the filter did not resolve (workflow note)
    else
      (for {
        r <- ReadLog.read(rankings.rank(RankingRequest(metric, w, filterOf, limit)))
        rp <- prov
          .of(Vector(graphRunId))
          .left
          .map(m => StoreError.validation("EVIDENCE_INVALID", m))
        ri <- ExactRankings.evidence(r, rp)
      } yield (r, ri)) match {
        case Left(e) => StageOutput.failed("ranking", e)
        case Right((r, ri)) =>
          val base = StageOutput(items = Vector(ri), filters = r.eligibilityFilter.toVector)
          val measureMismatch = metric == CollaborationMetric.BridgeScore && requested
            .exists(m => !r.bridgeMeasure.contains(m))
          if (!r.complete)
            base.copy(
              reasons = Vector(AnswerReasonCode.RankingIncomplete),
              notes = Vector(
                s"The ranking by ${ClaimRenderer.metricName(Some(metric.wire))} in $w is incomplete " +
                  s"(${r.incompleteReason.getOrElse("unknown")}): no rank is stated."
              ) ++ missingRecordNote(r, w)
            )
          else if (measureMismatch)
            base.copy(
              reasons = Vector(AnswerReasonCode.InsufficientEvidence),
              notes = Vector(
                s"Bridge rankings exist only for the measure ${ClaimRenderer.measureName(r.bridgeMeasure.map(_.wire))}; " +
                  s"a ranking by ${ClaimRenderer.measureName(requested.map(_.wire))} is not stored, so no rank is stated."
              )
            )
          else {
            val ranked = (r.rows ++ r.tiesAtCut).map(_.researcherId)
            val extraSteps = plan.steps.filter(x =>
              !x.parameters.contains(
                PlanParameters.ResearcherName
              ) && x.operation != QueryOperation.ResearcherRanking
            )
            val extra: Set[ClaimPredicate] = extraSteps.flatMap { x =>
              x.operation match {
                case QueryOperation.MaximumTeamSize => TeamSize
                case QueryOperation.BridgeResearchers => Set(P.BridgeScore, P.DistinctCoauthorCount)
                case QueryOperation.CoauthorBreadth =>
                  x.parameters
                    .get(PlanParameters.Metric)
                    .flatMap(CollaborationMetric.fromWire)
                    .flatMap(predicateOf)
                    .toSet
                case _ => Set.empty[ClaimPredicate]
              }
            }.toSet
            val wantWorks = extraSteps.exists(_.operation == QueryOperation.MaximumTeamSize)
            metrics(ranked, w, prov) match {
              case Left(e) => base ++ StageOutput.failed("metrics", e)
              case Right((m, missing)) =>
                val works =
                  if (wantWorks) teamWorks(ranked.flatMap(m.get).map(_._1), prov).toOption
                  else None
                val names = StageSupport.researcherNames(graph, ranked, graphRunId)
                val primary = predicateOf(metric).toSet
                // R-P9 M3: a further requested metric without a stored value is disclosed.
                // R-P9 R9-4: every further predicate the answer states per listed researcher
                // (bridge score, maximum team size and its works, a further breadth metric) is
                // checked; the bridge score against the requested measure.
                val recs = ranked.flatMap(id => m.get(id).map(x => id -> x._2))
                val bridgeMeasure = extraSteps
                  .find(_.operation == QueryOperation.BridgeResearchers)
                  .flatMap(_.parameters.get(PlanParameters.BridgeMeasureKey))
                  .flatMap(BridgeMeasure.fromWire)
                val gaps = CollaborationMetrics.rankingGaps(
                  extra -- primary,
                  recs.map((id, i) =>
                    id -> EvidenceFacts.of(i, graphRunId).toOption.getOrElse(Vector.empty)
                  ),
                  w,
                  bridgeMeasure
                )
                gaps ++ base.copy(
                  items =
                    base.items ++ m.values.map(_._2) ++ works.toVector.flatMap(_._1.values.flatten),
                  names = names ++ works.fold(Map.empty[String, String])(_._2),
                  reasons =
                    Option.when(missing.nonEmpty)(AnswerReasonCode.InsufficientEvidence).toVector,
                  // R-P9-2 NIT-3: ranked researchers without a metric record are named (D4 bound).
                  notes = base.notes ++ CollaborationMetrics
                    .rankedWithoutRecordText(ranked.filter(missing.contains), names, w)
                    .toVector,
                  groups = ranked.map { id =>
                    GroupSpec(
                      "ranking",
                      Vector(Pick(ri.evidenceId, Set(P.RankPosition), Some(id))) ++
                        m.get(id).map((_, i) => Pick(i.evidenceId, primary ++ extra)).toVector ++
                        works.toVector
                          .flatMap(_._1.getOrElse(id, Vector.empty))
                          .map(wi => Pick(wi.evidenceId, WorkFacts)),
                      r.eligibilityFilter.toVector
                    )
                  }
                )
            }
          }
      }
  }
}

object CollaborationMetrics {

  import ClaimPredicate as P

  /** The predicate that states a rankable metric's value. */
  def predicateOf(m: CollaborationMetric): Option[ClaimPredicate] = m match {
    case CollaborationMetric.PublicationCount => Some(P.PublicationCount)
    case CollaborationMetric.DistinctCoauthorCount => Some(P.DistinctCoauthorCount)
    case CollaborationMetric.TotalCoauthorOccurrences => Some(P.TotalCoauthorOccurrences)
    case CollaborationMetric.AverageCoauthorsPerPaper => Some(P.AverageCoauthorsPerPaper)
    case CollaborationMetric.MaximumCoauthorsOnOnePaper => Some(P.MaximumCoauthorsOnOnePaper)
    case CollaborationMetric.WeightedDegree => Some(P.WeightedDegree)
    case CollaborationMetric.BridgeScore => Some(P.BridgeScore)
    case CollaborationMetric.Coreness => Some(P.Coreness)
    case _ => None
  }

  /** The name a "not computed" note uses for a further predicate of a ranking answer. */
  def extraName(p: ClaimPredicate): String =
    if (p == P.MaximumTeamWork) "maximum-team work list"
    else
      CollaborationMetric.values
        .find(m => predicateOf(m).contains(p))
        .fold(p.wire.toLowerCase.replace('_', ' '))(m => ClaimRenderer.metricName(Some(m.wire)))

  /**
   * Review R-P9 M3 on the ranking path (work order R9-4): for every further predicate a ranking
   * answer states per listed researcher (`extra`: the bridge score of a `BRIDGE_RESEARCHERS` step,
   * the maximum team size and its works of a `MAXIMUM_TEAM_SIZE` step, a further breadth metric),
   * the researchers whose re-derived metric facts hold no value of it get `INSUFFICIENT_EVIDENCE`
   * and the fixed "not computed" note naming the metric. The bridge score is checked against the
   * requested measure, which the note names. One note per predicate, in predicate wire order.
   */
  def rankingGaps(
      extra: Set[ClaimPredicate],
      facts: Vector[(String, Vector[Fact])],
      window: String,
      bridgeMeasure: Option[BridgeMeasure]
  ): StageOutput =
    extra.toVector
      .sortBy(_.wire)
      .map { p =>
        val measure = Option.when(p == P.BridgeScore)(bridgeMeasure).flatten
        val ids = facts.collect {
          case (r, fs)
              if !fs.exists(f =>
                f.predicate == p && f.subjectId == r &&
                  measure.forall(x => f.measure.contains(x.wire))
              ) =>
            r
        }
        notComputedText(
          extraName(p),
          ids,
          window,
          measure.map(x => ClaimRenderer.measureName(Some(x.wire)))
        )
          .fold(StageOutput.empty)(n =>
            StageOutput(reasons = Vector(AnswerReasonCode.InsufficientEvidence), notes = Vector(n))
          )
      }
      .foldLeft(StageOutput.empty)(_ ++ _)

  /**
   * The fixed "not computed" note (review R-P9 M3; section 13.4 null semantics): the metric, at
   * most [[MaxListedExclusions]] researcher IDs, the number not listed, and the window. It states
   * no value.
   */
  def notComputedText(
      metric: String,
      ids: Vector[String],
      window: String,
      measure: Option[String] = None
  ): Option[String] =
    Option.when(ids.nonEmpty) {
      val shown = ids.take(MaxListedExclusions)
      val more =
        if (ids.size > shown.size) s", and ${ids.size - shown.size} more (${ids.size} in all)"
        else ""
      val stored = measure.fold("no stored value")(x => s"no stored $x value")
      s"The $metric is not computed for ${shown.mkString(", ")}$more in $window ($stored), " +
        s"so no $metric value is stated."
    }

  /**
   * The fixed note for ranked researchers (rows or ties at the cut) whose metric record in the
   * window is missing (R-P9-2 NIT-3; the T9 D4 pattern of [[missingRecordText]]): at most `max`
   * listed by name and ID (the ID alone when no name is known), in rank order, then the number not
   * listed and the total. It states no value; their rank is stated only by the ranking.
   */
  def rankedWithoutRecordText(
      ids: Vector[String],
      names: Map[String, String],
      window: String,
      max: Int = MaxListedExclusions
  ): Option[String] =
    Option.when(ids.nonEmpty) {
      val shown = ids.take(max)
      val listed = shown.map(id => DisplayText.label(id, names.get(id))).mkString(", ")
      val more =
        if (ids.size > shown.size) s", and ${ids.size - shown.size} more (${ids.size} in all)"
        else ""
      s"Ranked researchers whose metric record in $window is missing, so no metric value is " +
        s"stated for them: $listed$more."
    }

  /** At most this many researchers are named in a missing-metric-record note (N7 bound). */
  val MaxListedExclusions: Int = 10

  /**
   * The fixed note for researchers excluded with `MISSING_METRIC_RECORD` (T9 D4): at most `max`
   * listed by name and ID (the ID alone when no name is known), then the number not listed and the
   * total. It states no rank, value or order beyond the stored ID order.
   */
  def missingRecordText(
      ids: Vector[String],
      names: Map[String, String],
      window: String,
      max: Int = MaxListedExclusions
  ): Option[String] =
    Option.when(ids.nonEmpty) {
      val shown = ids.take(max)
      val listed = shown.map(id => DisplayText.label(id, names.get(id))).mkString(", ")
      val more =
        if (ids.size > shown.size) s", and ${ids.size - shown.size} more (${ids.size} in all)"
        else ""
      s"Eligible researchers not evaluated because their metric record in $window is missing " +
        s"(MISSING_METRIC_RECORD): $listed$more."
    }
}

// -------------------------------------------------------------------------------------------------
// Stage 4: PathFinder.
// -------------------------------------------------------------------------------------------------

/**
 * PathFinder (README Phase 9 stage 4; RAG.md section 13.4): precomputed Phase 6 `PathEvidence`
 * first (kept in its stored direction; a reversed record is never rewritten), else the bounded Q3
 * template with the plan's hop bound (1..3). Every hop is read with Q2 (edge weight =
 * joint-publication count, years, supporting works) and its supporting works with W2. Direct
 * collaborators come from Q1 (cut to the configured limit, with the total breadth stated) and Q2.
 */
final class PathFinder(
    analytics: GraphAnalyticsReads,
    graph: Option[GraphQuery],
    graphRunId: String,
    budgets: RuntimeBudgets
) {

  import ClaimPredicate as P

  private def g: Either[StoreError, GraphQuery] =
    graph.toRight(StoreError.missing("GRAPH_UNAVAILABLE", "path and edge reads need Neptune"))

  /** Q2: the edge of a pair in the window, as an evidence draft. */
  def pairEdge(a: String, b: String, w: String): Either[StoreError, Option[CoauthorEdgeRead]] = {
    val (x, y) = StageSupport.pair(a, b)
    for {
      q <- g
      call <- CypherQueries.pairEdge(x, y, w, graphRunId)
      rows <- ReadLog.read(CypherQueries.run(q, call))
      e <- CypherQueries.decodePairEdge(rows)
    } yield e.map(r =>
      CoauthorEdgeRead(
        x,
        y,
        w,
        r.edgeId,
        r.coauthorEdgeId,
        r.jointPublicationCount,
        r.firstYear,
        r.lastYear,
        r.supportingWorkIds,
        r.supportingWorksRef
      )
    )
  }

  private def edgeOutput(
      e: CoauthorEdgeRead,
      prov: RuntimeProvenance
  ): Either[StoreError, StageOutput] = {
    val cut = PathFinder.worksCut(
      e.supportingWorkIds.size,
      budgets.maxSupportingWorks,
      e.supportingWorksRef.isDefined,
      e.jointPublicationCount
    )
    for {
      ei <- StageSupport.item(StageSupport.edgeDraft(e, graphRunId), prov)
      ws <- StageSupport.workDrafts(
        analytics,
        e.supportingWorkIds.take(budgets.maxSupportingWorks),
        graphRunId
      )
      wis <- StageSupport.all(ws)((d, _) => StageSupport.item(d, prov))
    } yield StageOutput(
      items = ei +: wis,
      groups = Vector(
        GroupSpec(
          "edge",
          Pick(ei.evidenceId, Set(P.DirectCollaboration)) +:
            (Option
              .when(budgets.maxSupportingWorks > 0)(Pick(ei.evidenceId, Set(P.SupportingWork)))
              .toVector ++
              wis.map(i => Pick(i.evidenceId, Set(P.WorkTitle, P.WorkYear))))
        )
      ),
      names = ws.flatMap((_, w) => w.title.map(w.workId -> _)).toMap
    ) ++ cut
  }

  private def components(ids: Vector[String], w: String, prov: RuntimeProvenance): StageOutput =
    StageSupport.all(ids)(r => ReadLog.read(analytics.component(r, w))) match {
      case Left(e) => StageOutput.failed("component", e)
      case Right(rows) =>
        StageSupport.items(
          rows.flatten.map(row =>
            StageSupport.tableDraft(
              EvidenceType.Metric,
              row,
              "ComponentMembership",
              row.record.researcherId,
              graphRunId,
              Vector(row.record.researcherId)
            )
          ),
          prov
        ) match {
          case Left(e) => StageOutput.failed("component", e)
          case Right(is) =>
            StageOutput(
              items = is,
              groups = Option
                .when(is.nonEmpty)(
                  GroupSpec(
                    "components",
                    is.map(i => Pick(i.evidenceId, Set(P.ComponentMembership)))
                  )
                )
                .toVector
            )
        }
    }

  def shortestPath(
      a: String,
      b: String,
      w: String,
      hops: Int,
      prov: RuntimeProvenance
  ): StageOutput = {
    val names = StageSupport.researcherNames(graph, Vector(a, b), graphRunId)
    def hopsOut(ids: Vector[String]): StageOutput =
      ids.sliding(2).toVector.foldLeft(StageOutput.empty) { (acc, pr) =>
        pr match {
          case Vector(x, y) =>
            pairEdge(x, y, w).flatMap {
              case None =>
                Right(
                  StageOutput(notes = Vector(s"No stored edge supports the hop $x to $y in $w."))
                )
              case Some(e) => edgeOutput(e, prov)
            } match {
              case Left(e) => acc ++ StageOutput.failed("edge", e)
              case Right(o) => acc ++ o
            }
          case _ => acc
        }
      }
    def found(d: EvidenceDraft, ids: Vector[String]): StageOutput =
      StageSupport.item(d, prov) match {
        case Left(e) => StageOutput.failed("path", e)
        case Right(pi) =>
          StageOutput(
            items = Vector(pi),
            groups =
              Vector(GroupSpec("path", Vector(Pick(pi.evidenceId, Set(P.PathLength, P.PathHop))))),
            names = names ++ StageSupport.researcherNames(graph, ids, graphRunId)
          ) ++ hopsOut(ids)
      }
    ReadLog.read(analytics.pathEvidence(a, b, w)) match {
      case Left(e) => StageOutput.failed("path", e)
      case Right(Some(read)) =>
        val p = read.record
        p.status match {
          case PathStatus.Found =>
            found(
              EvidenceDraft.payload(
                EvidenceType.GraphPath,
                EvidenceDraft.tableRow(read.row.file.path, "PathEvidence", p.pathId),
                graphRunId,
                "PathEvidence",
                p,
                p.pathId +: p.edgeIds,
                graphPath = Some(p.researcherIds)
              ),
              p.researcherIds
            ).copy(
              notes = Option
                .when(read.reversed)(
                  "The stored shortest path runs from the second researcher to the first; hops are numbered in the stored direction."
                )
                .toVector
            )
          case PathStatus.NoPathDifferentComponent =>
            components(Vector(a, b), w, prov) ++ StageOutput(
              names = names,
              notes = Vector(
                s"No coauthorship path exists in $w: the two researchers are in different connected components."
              )
            )
          case other =>
            StageOutput(
              names = names,
              reasons = Vector(AnswerReasonCode.InsufficientEvidence),
              notes = Vector(
                s"No path was found in $w (${other.wire}, within ${p.maxHops} hops); a longer path may exist."
              )
            )
        }
      case Right(None) =>
        (for {
          q <- g
          h <- HopBound.of(hops)
          call <- CypherQueries.path(a, b, w, graphRunId, h)
          rows <- ReadLog.read(CypherQueries.run(q, call))
          path <- CypherQueries.decodePath(rows)
        } yield path) match {
          case Left(e) => StageOutput.failed("path", e)
          case Right(Some(p)) =>
            found(
              EvidenceDraft.payload(
                EvidenceType.GraphPath,
                EvidenceDraft.urn("neptune", graphRunId, "path", w, p.researcherIds.mkString(",")),
                graphRunId,
                "PathRead",
                PathRead(w, a, b, p.researcherIds, p.edgeIds, p.hops, hops),
                p.edgeIds,
                graphPath = Some(p.researcherIds)
              ),
              p.researcherIds
            )
          case Right(None) =>
            val comps = components(Vector(a, b), w, prov)
            val ids =
              Vector(a, b).flatMap(r => ReadLog.read(analytics.component(r, w)).toOption.flatten)
            val separate = ids.size == 2 && ids.map(_.record.componentId).distinct.size == 2
            if (separate)
              comps ++ StageOutput(
                names = names,
                notes = Vector(
                  s"No coauthorship path exists in $w: the two researchers are in different connected components."
                )
              )
            else
              StageOutput(
                names = names,
                reasons = Vector(AnswerReasonCode.InsufficientEvidence),
                notes =
                  Vector(s"No path within $hops hops was found in $w; a longer path may exist.")
              ) ++ comps
        }
    }
  }

  def neighbours(r: String, w: String, prov: RuntimeProvenance): StageOutput = {
    // One row more than the listing bound is read, so a cut is detected exactly (R-P9 m3); at
    // the 100-row maximum a full listing counts as cut.
    val bound = budgets.neighbourLimit
    val probe = math.min(100, bound + 1)
    (for {
      q <- g
      lim <- ResultLimit.forRequest(probe)
      call <- CypherQueries.neighbours(r, w, graphRunId, lim)
      rows <- ReadLog.read(CypherQueries.run(q, call))
      ns <- CypherQueries.decodeNeighbours(rows, probe)
    } yield (ns.take(bound), ns.size > bound || (probe == bound && ns.size >= bound))) match {
      case Left(e) => StageOutput.failed("neighbours", e)
      case Right((ns, cut)) =>
        val reads = ns.map { n =>
          val (x, y) = StageSupport.pair(r, n.coauthorId)
          CoauthorEdgeListingRead(
            x,
            y,
            w,
            n.edgeId,
            n.coauthorEdgeId,
            n.jointPublicationCount,
            n.firstYear,
            n.lastYear
          )
        }
        StageSupport.items(reads.map(StageSupport.listingDraft(_, graphRunId)), prov) match {
          case Left(e) => StageOutput.failed("neighbours", e)
          case Right(is) =>
            StageOutput(
              items = is,
              groups = is.map(i =>
                GroupSpec("neighbour", Vector(Pick(i.evidenceId, Set(P.DirectCollaboration))))
              ),
              names = ns.flatMap(n => n.displayName.map(n.coauthorId -> _)).toMap ++
                StageSupport.researcherNames(graph, Vector(r), graphRunId),
              // A cut listing is a budget cut (R-P9 m3): BUDGET_EXCEEDED, so the answer is at
              // most PARTIALLY_SUPPORTED (section 13.9), with the fixed note.
              reasons = Option.when(cut)(AnswerReasonCode.BudgetExceeded).toVector,
              notes = Option
                .when(cut)(
                  s"At most ${budgets.neighbourLimit} direct coauthors are listed, by joint publications."
                )
                .toVector,
              budgetLimits = Option
                .when(cut)(s"the listing limit of ${budgets.neighbourLimit} direct coauthors")
                .toVector
            )
        }
    }
  }

  def run(
      plan: RuntimePlan,
      resolved: Map[String, String],
      prov: RuntimeProvenance
  ): StageOutput = {
    val w = plan.windowLabel
    plan.steps.foldLeft(StageOutput.empty) { (acc, s) =>
      val a = s.parameters.get(PlanParameters.ResearcherName).flatMap(resolved.get)
      val b = s.parameters.get(PlanParameters.SecondResearcherName).flatMap(resolved.get)
      acc ++ ((s.operation, a, b) match {
        case (QueryOperation.ShortestPath, Some(x), Some(y)) =>
          val hops = s.parameters
            .get(PlanParameters.MaxHops)
            .flatMap(_.toIntOption)
            .getOrElse(budgets.maxHops)
          shortestPath(x, y, w, math.min(hops, budgets.maxHops), prov)
        case (QueryOperation.DirectCollaboration, Some(x), Some(y)) =>
          pairEdge(x, y, w).flatMap {
            case None =>
              Right(
                StageOutput(
                  names = StageSupport.researcherNames(graph, Vector(x, y), graphRunId),
                  reasons = Vector(AnswerReasonCode.InsufficientEvidence),
                  notes =
                    Vector(s"No coauthorship edge between the two researchers is stored for $w.")
                )
              )
            case Some(e) =>
              edgeOutput(e, prov).map(
                _ ++ StageOutput(names =
                  StageSupport.researcherNames(graph, Vector(x, y), graphRunId)
                )
              )
          } match {
            case Left(e) => StageOutput.failed("edge", e)
            case Right(o) => o
          }
        case (QueryOperation.DirectCollaboration, Some(x), None)
            if !s.parameters.contains(PlanParameters.SecondResearcherName) =>
          neighbours(x, w, prov)
        case _ => StageOutput.empty
      })
    }
  }
}

object PathFinder {

  /** The fixed name of the stored supporting-work list limit (R-P9-3 NIT-A). */
  val StoredWorksLimit: String =
    "the graph run's stored list of supporting works per collaborating pair"

  /**
   * The disclosure of a pair's supporting-work list (R-P9 m3; R-P9-3 NIT-A). `stored` works are
   * held inline by the edge, at most `limit` are listed, `overflowRef` says the store keeps the
   * rest behind a reference, and the edge counts `joint` works. A list cut either way is a budget
   * cut (`BUDGET_EXCEEDED` and the fixed note), but the `BUDGET_EXCEEDED` sentence names the
   * listing limit only when the listing itself was cut (`stored > limit`); a list cut only by the
   * store (an overflow reference, or fewer stored works than the edge counts) names the stored list
   * instead.
   */
  def worksCut(stored: Int, limit: Int, overflowRef: Boolean, joint: Long): StageOutput = {
    val listingCut = stored > limit
    val storeCut = overflowRef || stored.toLong < joint
    if (!listingCut && !storeCut) StageOutput.empty
    else
      StageOutput(
        reasons = Vector(AnswerReasonCode.BudgetExceeded),
        notes = Vector(
          s"Only some supporting works of the pair are listed (the edge counts $joint)."
        ),
        budgetLimits =
          if (listingCut)
            Vector(s"the listing limit of $limit supporting works per collaborating pair")
          else Vector(StoredWorksLimit)
      )
  }
}

// -------------------------------------------------------------------------------------------------
// Stage 5: CommunityAnalyst.
// -------------------------------------------------------------------------------------------------

/**
 * CommunityAnalyst (README Phase 9 stage 5; RAG.md section 13.4): community membership and size,
 * neighbouring communities through cross-community edges (bounded), component membership and size,
 * and affiliations. Bridge importance is reported by [[CollaborationMetrics]]; the answer's fixed
 * definitions state the difference between high direct degree and structural bridge importance.
 */
final class CommunityAnalyst(
    analytics: GraphAnalyticsReads,
    graph: Option[GraphQuery],
    graphRunId: String,
    budgets: RuntimeBudgets
) {

  import ClaimPredicate as P

  def community(r: String, w: String, prov: RuntimeProvenance): StageOutput =
    ReadLog.read(analytics.community(r, w)) match {
      case Left(e) => StageOutput.failed("community", e)
      case Right(None) =>
        StageOutput(
          reasons = Vector(AnswerReasonCode.InsufficientEvidence),
          notes = Vector(s"$r has no community record in $w.")
        )
      case Right(Some(row)) =>
        val c = row.record
        (for {
          ci <- StageSupport.item(
            StageSupport.tableDraft(
              EvidenceType.Community,
              row,
              "CommunityMembership",
              r,
              graphRunId,
              Vector(r, c.communityId)
            ),
            prov
          )
          edges <-
            if (budgets.maxCrossCommunityEdges == 0) Right(None)
            else
              ReadLog
                .read(
                  analytics.crossCommunityEdges(c.communityId, w, budgets.maxCrossCommunityEdges)
                )
                .map(Some(_))
          eis <- StageSupport.items(
            edges.toVector
              .flatMap(_.rows)
              .map(er =>
                StageSupport.tableDraft(
                  EvidenceType.Community,
                  er,
                  "CrossCommunityEdge",
                  s"${er.record.communityA}/${er.record.communityB}",
                  graphRunId,
                  Vector(er.record.communityA, er.record.communityB)
                )
              ),
            prov
          )
        } yield (ci, edges, eis)) match {
          case Left(e) => StageOutput.failed("community", e)
          case Right((ci, edges, eis)) =>
            StageOutput(
              items = ci +: eis,
              groups = Vector(
                GroupSpec(
                  "community",
                  Vector(Pick(ci.evidenceId, Set(P.CommunityMembership, P.CommunitySize)))
                )
              ) ++
                Option
                  .when(eis.nonEmpty)(
                    GroupSpec(
                      "cross-community",
                      eis.map(i => Pick(i.evidenceId, Set(P.CrossCommunityEdge)))
                    )
                  )
                  .toVector,
              notes = edges
                .filter(!_.complete)
                .map(e =>
                  s"The community has ${e.total} neighbouring communities; ${e.rows.size} are listed, by joint publications."
                )
                .toVector
            )
        }
    }

  def component(r: String, w: String, prov: RuntimeProvenance): StageOutput =
    ReadLog.read(analytics.component(r, w)) match {
      case Left(e) => StageOutput.failed("component", e)
      case Right(None) =>
        StageOutput(
          reasons = Vector(AnswerReasonCode.InsufficientEvidence),
          notes = Vector(s"$r has no component record in $w.")
        )
      case Right(Some(row)) =>
        StageSupport.item(
          StageSupport
            .tableDraft(EvidenceType.Metric, row, "ComponentMembership", r, graphRunId, Vector(r)),
          prov
        ) match {
          case Left(e) => StageOutput.failed("component", e)
          case Right(i) =>
            StageOutput(
              items = Vector(i),
              groups = Vector(
                GroupSpec(
                  "component",
                  Vector(Pick(i.evidenceId, Set(P.ComponentMembership, P.ComponentSize)))
                )
              )
            )
        }
    }

  def institutions(r: String, prov: RuntimeProvenance): StageOutput =
    ReadLog.read(analytics.affiliations(r)) match {
      case Left(e) => StageOutput.failed("affiliation", e)
      case Right(rows) =>
        StageSupport.items(
          rows.map(a =>
            EvidenceDraft.payload(
              EvidenceType.Affiliation,
              EvidenceDraft.urn("neptune", graphRunId, "edge", a.edgeId),
              graphRunId,
              "AffiliationRead",
              AffiliationRead(r, a.institutionId, a.name, a.edgeId),
              Vector(r, a.institutionId)
            )
          ),
          prov
        ) match {
          case Left(e) => StageOutput.failed("affiliation", e)
          case Right(is) =>
            StageOutput(
              items = is,
              groups = Option
                .when(is.nonEmpty)(
                  GroupSpec("institutions", is.map(i => Pick(i.evidenceId, Set(P.InstitutionOf))))
                )
                .toVector,
              names = rows.flatMap(a => a.name.map(a.institutionId -> _)).toMap,
              reasons = Option.when(is.isEmpty)(AnswerReasonCode.InsufficientEvidence).toVector,
              notes = Option.when(is.isEmpty)(s"No affiliation is stored for $r.").toVector
            )
        }
    }

  def run(
      plan: RuntimePlan,
      resolved: Map[String, String],
      prov: RuntimeProvenance
  ): StageOutput = {
    val w = plan.windowLabel
    def subjects(s: QueryStep) =
      Vector(PlanParameters.ResearcherName, PlanParameters.SecondResearcherName)
        .flatMap(s.parameters.get)
        .flatMap(resolved.get)
    plan.steps.foldLeft(StageOutput.empty) { (acc, s) =>
      acc ++ (s.operation match {
        case QueryOperation.Community =>
          subjects(s).map(community(_, w, prov)).foldLeft(StageOutput.empty)(_ ++ _)
        case QueryOperation.ConnectedComponent =>
          subjects(s).map(component(_, w, prov)).foldLeft(StageOutput.empty)(_ ++ _)
        case QueryOperation.InstitutionProfile =>
          subjects(s).map(institutions(_, prov)).foldLeft(StageOutput.empty)(_ ++ _)
        case _ => StageOutput.empty
      })
    } ++ StageOutput(names =
      StageSupport.researcherNames(graph, resolved.values.toVector, graphRunId)
    )
  }
}

// -------------------------------------------------------------------------------------------------
// Stage 6: SemanticContext.
// -------------------------------------------------------------------------------------------------

/**
 * SemanticContext (README Phase 9 stage 6; RAG.md section 13.4): the Phase 8
 * `SemanticContextRetriever` behind a function, so tests use the offline embedder and storage
 * fakes. Results are descriptive only: chunk hits (`ch1:`) become `TEXT_CHUNK` items of the bundle
 * (never able to verify a claim), and every hit is returned as descriptive context. A retrieval
 * failure is noted, never fatal.
 */
final class SemanticContextStage(
    retrieve: SemanticQuery => Either[RetrievalError, SemanticContext],
    indexes: Vector[String],
    budgets: RuntimeBudgets
) {

  def run(
      question: String,
      subjectId: Option[String],
      windowLabel: String,
      prov: RuntimeProvenance
  ): (Vector[SemanticContextItem], StageOutput) = {
    val (items, out, _) = runObserved(question, subjectId, windowLabel, prov)
    (items, out)
  }

  /**
   * [[run]], with what the retrieval reported (R10-1, D10-D5): the indexes and filters of the
   * retriever's returned `SemanticContext` (`retrieved = true`), or, when the retriever failed,
   * `retrieved = false` with nothing reported (whether an index was reached is then unknown).
   */
  def runObserved(
      question: String,
      subjectId: Option[String],
      windowLabel: String,
      prov: RuntimeProvenance
  ): (Vector[SemanticContextItem], StageOutput, SemanticObservation) = {
    val q = SemanticQuery(
      Some(question.take(1000)),
      indexes,
      SearchFilters(subjectId = subjectId),
      budgets.semanticTopK,
      budgets.semanticCharBudget
    )
    val (items, out, ctx) = retrieved(q, windowLabel, prov)
    (items, out, SemanticObservation.of(ctx))
  }

  private def retrieved(
      q: SemanticQuery,
      windowLabel: String,
      prov: RuntimeProvenance
  ): (Vector[SemanticContextItem], StageOutput, Option[SemanticContext]) =
    retrieve(q) match {
      case Left(e) =>
        (
          Vector.empty,
          StageOutput(notes = Vector(s"Semantic context was not retrieved (${e.code}).")),
          None
        )
      case Right(ctx) =>
        val chunks = ctx.items.filter(i =>
          StableIds.kindOf(i.vectorKey).contains(scholarchain.core.ids.IdKind.TextUnit)
        )
        val drafts = chunks.map(i =>
          EvidenceDraft(
            EvidenceType.TextChunk,
            i.textS3Uri,
            None,
            None,
            i.excerpt,
            Vector(i.vectorKey),
            chunkId = Some(i.vectorKey),
            score = i.score
          )
        )
        // R-P11-1D NIT-4: each chunk is kept or dropped on its own. A chunk whose evidence item
        // fails validation is left out of the bundle and of the context, and a fixed note counts
        // the dropped chunks; the valid chunks and the "descriptive only" note stay.
        val built = chunks.zip(drafts).map((c, d) => (c, StageSupport.item(d, prov)))
        val dropped = built.collect { case (c, Left(_)) => c.vectorKey }.toSet
        val is = built.collect { case (_, Right(i)) => i }
        val kept = ctx.items.filterNot(i => dropped.contains(i.vectorKey))
        (
          kept,
          StageOutput(
            items = is,
            notes = Option
              .when(kept.nonEmpty)(
                s"Semantic context for $windowLabel is descriptive only and supports no number, edge, path, component, community or metric."
              )
              .toVector ++ SemanticContextStage.droppedNote(dropped.size)
          ),
          Some(ctx)
        )
    }
}

object SemanticContextStage {

  /** The fixed note of chunks left out because their evidence item failed validation (NIT-4). */
  def droppedNote(n: Int): Option[String] =
    Option.when(n > 0)(
      s"$n semantic context chunk(s) were left out because their evidence record failed " +
        "validation (EVIDENCE_INVALID)."
    )
}

/**
 * What one semantic retrieval reported (R10-1, D10-D5): `retrieved` is true when the retriever
 * returned a context; `indexes` and `filters` are then the indexes and the non-empty filters that
 * context reports (`SemanticContext.indexes`, `SemanticContext.filters`), never the configuration.
 */
final case class SemanticObservation(
    retrieved: Boolean,
    indexes: Vector[String],
    filters: Vector[MetadataFilter]
)

object SemanticObservation {

  def of(ctx: Option[SemanticContext]): SemanticObservation = ctx match {
    case None => SemanticObservation(false, Vector.empty, Vector.empty)
    case Some(c) =>
      val f = c.filters
      def one(k: String, v: Option[String]) = v.map(x => MetadataFilter(s"vector.$k", x)).toVector
      def many(k: String, vs: Vector[String]) = vs.map(x => MetadataFilter(s"vector.$k", x))
      val filters = one("subjectId", f.subjectId) ++ one("researcherId", f.researcherId) ++
        one("communityId", f.communityId) ++ one("windowLabel", f.windowLabel) ++
        one("yearFrom", f.yearFrom.map(_.toString)) ++ one("yearTo", f.yearTo.map(_.toString)) ++
        many("topicIds", f.topicIds) ++ many("institutionIds", f.institutionIds) ++
        one("documentType", f.documentType) ++ one("sourceDataset", f.sourceDataset)
      SemanticObservation(true, c.indexes.distinct, filters.distinct)
  }
}

/** Rank facts of a complete ranking (used only to draft claims; the verifier uses core rules). */
object RankFacts {
  def of(item: EvidenceItem): Vector[Fact] =
    RankingEvidence.record(item).toOption.filter(_.complete).toVector.flatMap { r =>
      (r.rows ++ r.tiesAtCut).map(row =>
        Fact(
          ClaimPredicate.RankPosition,
          row.researcherId,
          None,
          Some(r.metric.wire),
          Some(r.windowLabel),
          row.rank.toString
        )
      )
    }
}
