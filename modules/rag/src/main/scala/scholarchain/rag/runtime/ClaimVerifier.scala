package scholarchain.rag.runtime

import scholarchain.core.json.RankingEvidence
import scholarchain.core.model.*
import scholarchain.core.validation.RuntimeValidators

/** One assertion's verification result. */
enum AssertionResult {
  case Verified
  case Unsupported(reason: String)
  case Conflicting(reason: String)
}

/**
 * What the verifier knows besides the drafts: the bundle, the graph run, the eligibility filters
 * the workflow applied, the bridge measure requested, and display names (RAG.md section 13.8).
 */
final case class VerificationContext(
    bundle: EvidenceBundle,
    graphRunId: String,
    appliedFilters: Vector[EligibilityFilter],
    requestedBridgeMeasure: Option[BridgeMeasure],
    names: Map[String, String]
)

/** A verified claim before IDs are assigned. */
final case class VerifiedClaim(
    text: String,
    status: VerificationStatus,
    assertions: Vector[ClaimAssertion],
    evidenceIds: Vector[String],
    uncertainty: Option[String]
)

/**
 * ClaimVerifier (README Phase 9 stage 9; RAG.md section 13.8): deterministic code, no model. For
 * every assertion it checks the relationship, not mere presence: the cited items exist in the
 * bundle and in the claim, are deterministic and of a type the predicate allows (core
 * `ClaimPredicate.supportingEvidence`), and their stored content (re-read from the item, of this
 * graph run) states exactly this subject, object, measure, window and value. Ranks go through core
 * `rankPositionSupport` plus completeness (N1), the bridge measure (N6) and exclusions (N2); paths
 * through core `pathSupport`; filters must be ones the workflow applied with the subject in that
 * filtered ranking. Team size: a work's author count must equal M_r + 1 for the same claim's
 * maximum-team work. The core floor (`answerAgainstBundle`) is applied to the assembled answer by
 * the workflow.
 */
final class ClaimVerifier(ctx: VerificationContext) {

  import ClaimPredicate as P

  private val items: Map[String, EvidenceItem] = ctx.bundle.items.map(i => i.evidenceId -> i).toMap

  /** Facts of every bundle item, derived here from the item content. */
  val facts: Map[String, Either[String, Vector[Fact]]] =
    ctx.bundle.items.map(i => i.evidenceId -> EvidenceFacts.of(i, ctx.graphRunId)).toMap

  private val rankings: Vector[RankingRecord] =
    ctx.bundle.items
      .filter(_.evidenceType == EvidenceType.Ranking)
      .flatMap(i => RankingEvidence.record(i).toOption)

  private def lists(k: RankingRecord, r: String): Boolean =
    (k.rows ++ k.tiesAtCut).exists(_.researcherId == r)

  /**
   * True when a complete ranking with exactly filter `f`, in the assertion's own window, lists the
   * assertion's subject (rows or ties at the cut) (R-P9-3 MINOR-B: filter, window and subject).
   */
  private def eligibleUnder(f: EligibilityFilter, a: ClaimAssertion): Boolean =
    rankings.exists(k =>
      k.complete && k.eligibilityFilter.contains(f) && a.windowLabel.contains(k.windowLabel) &&
        lists(k, a.subjectId)
    )

  /**
   * The applied filters under which a windowed assertion's subject was selected in the assertion's
   * own window: a ranking with that filter, in that window, lists the subject. The same rule as
   * [[appliedFilterSentences]], so a sentence is owed exactly when the filter is required.
   */
  private def selectedUnder(a: ClaimAssertion): Vector[EligibilityFilter] =
    if (!a.predicate.windowed) Vector.empty
    else
      ctx.appliedFilters.filter(f =>
        rankings.exists(k =>
          k.eligibilityFilter.contains(f) && a.windowLabel.contains(k.windowLabel) &&
            lists(k, a.subjectId)
        )
      )

  /**
   * The S3 filter sentences owed by `kept` because of the filters the workflow applied (review R-P9
   * M2, R-P9-2 NIT-1): for every applied filter and every windowed assertion whose subject is
   * listed by a ranking with that filter in the assertion's own window, the fixed sentence of that
   * filter in that window. Only the subject counts: the sentence qualifies the subject's counts, so
   * a pair claim whose object alone was ranked gets none. Derived from `ctx.appliedFilters` and the
   * bundle, never from the draft.
   */
  def appliedFilterSentences(kept: Vector[ClaimAssertion]): Vector[String] =
    ctx.appliedFilters.flatMap { f =>
      val ranked = rankings.filter(_.eligibilityFilter.contains(f))
      kept
        .filter(_.predicate.windowed)
        .flatMap { a =>
          ranked
            .filter(k =>
              a.windowLabel.contains(k.windowLabel) &&
                (k.rows ++ k.tiesAtCut).exists(_.researcherId == a.subjectId)
            )
            .map(k => ClaimRenderer.filterSentence(f, k.windowLabel))
        }
    }.distinct

  /** The result of one assertion, and whether the claim can be at most partially supported. */
  def assertion(a: ClaimAssertion, claimEvidence: Vector[String]): (AssertionResult, Boolean) = {
    import AssertionResult.*
    val structural = RuntimeValidators.claimAssertion("$", a)
    val cited = a.evidenceIds.flatMap(items.get)
    val allowed = cited.filter(i =>
      i.evidenceType.evidenceClass == EvidenceClass.Deterministic &&
        a.predicate.supportingEvidence.contains(i.evidenceType)
    )
    // R-P9-2 MINOR-1: a structural failure names only the failing fields (fixed paths), never the
    // validator message, which can quote the drafted value.
    if (structural.nonEmpty)
      (Unsupported(ClaimVerifier.invalidAssertionMessage(structural.map(_.path))), false)
    else if (!a.evidenceIds.forall(claimEvidence.contains))
      (Unsupported("cites evidence the claim does not cite"), false)
    else if (cited.size != a.evidenceIds.size)
      (Unsupported("cites evidence not in the bundle"), false)
    else if (allowed.isEmpty)
      (Unsupported(s"no deterministic ${a.predicate.wire} evidence is cited"), false)
    else if (a.metricScope.exists(_ != MetricScope.WholeWindow))
      (Unsupported("only WHOLE_WINDOW metrics are computed (S3, L9-1)"), false)
    else if (
      !a.eligibilityFilters
        .forall(f => ctx.appliedFilters.contains(f) && eligibleUnder(f, a))
    ) (Unsupported(ClaimVerifier.FilterNotApplied), false)
    // RAG.md section 13.11 (empty stored eligibilityFilters): an assertion whose subject was
    // selected under an applied filter in its own window must carry that filter. It is rejected,
    // never repaired, so every kept assertion matches the filter sentences of its text.
    else if (!selectedUnder(a).forall(a.eligibilityFilters.contains))
      (Unsupported(ClaimVerifier.FilterOmitted), false)
    else
      a.predicate match {
        case P.RankPosition => rank(a, allowed)
        case P.PathLength | P.PathHop =>
          allowed match {
            case Vector(one) =>
              val es = one.graphPath.fold(Vector("GRAPH_PATH without graphPath"))(gp =>
                RuntimeValidators.pathSupport("$", a, gp).map(_.toString)
              )
              if (es.nonEmpty) (Unsupported(es.head), false) else (byFacts(a, allowed), false)
            case xs =>
              (Unsupported(s"a path assertion cites ${xs.size} GRAPH_PATH items, not 1"), false)
          }
        case _ => (byFacts(a, allowed), false)
      }
  }

  private def rank(a: ClaimAssertion, allowed: Vector[EvidenceItem]): (AssertionResult, Boolean) = {
    import AssertionResult.*
    allowed match {
      case Vector(one) =>
        RankingEvidence.record(one) match {
          case Left(m) => (Unsupported(m), false)
          case Right(r) =>
            val core = RuntimeValidators.rankPositionSupport("$", a, r)
            val measureOk = r.metric != CollaborationMetric.BridgeScore ||
              ctx.requestedBridgeMeasure.forall(m => r.bridgeMeasure.contains(m))
            if (r.graphRunId != ctx.graphRunId) (Unsupported("ranking of another graph run"), false)
            else if (!r.complete) (Unsupported("RANKING_INCOMPLETE: no rank is stated (N1)"), false)
            else if (core.nonEmpty) (Unsupported(core.head.toString), false)
            else if (!measureOk)
              (
                Unsupported("the ranking's bridge measure differs from the one requested (N6)"),
                false
              )
            else {
              val partial = r.excluded.exists(_.reason == RankingExclusionReason.NoMetricValue)
              (Verified, partial)
            }
        }
      case xs => (Unsupported(s"RANK_POSITION cites ${xs.size} RANKING items, not 1"), false)
    }
  }

  private def byFacts(a: ClaimAssertion, allowed: Vector[EvidenceItem]): AssertionResult = {
    import AssertionResult.*
    val key = (a.predicate, a.subjectId, a.objectId, a.measure, a.windowLabel)
    val read = allowed.map(i => facts.getOrElse(i.evidenceId, Left("not in bundle")))
    read.collectFirst { case Left(m) => m } match {
      case Some(m) => Unsupported(s"evidence content unreadable: $m")
      case None =>
        val same = read.flatMap(_.toOption.get).filter(_.key == key)
        if (same.isEmpty)
          Unsupported(
            s"no cited evidence states ${a.predicate.wire} of this subject in this window"
          )
        else if (ClaimVerifier.MultiValued.contains(a.predicate))
          // A set-valued relation (one work among the pair's works): membership, never a conflict.
          if (same.exists(_.value == a.value)) Verified
          else Unsupported(s"the cited evidence does not list this value for ${a.predicate.wire}")
        else if (same.forall(_.value == a.value)) Verified
        else if (same.exists(_.value == a.value))
          Conflicting(s"cited evidence items disagree on ${a.predicate.wire}")
        else
          Conflicting(
            s"evidence states ${a.predicate.wire} = ${same.map(_.value).distinct.mkString("/")}, " +
              s"the claim states ${ClaimVerifier.statedValue(a)}"
          )
    }
  }

  /**
   * Team-size cross-check (safeguard 3): in one claim, a work's verified author count must equal
   * M_r + 1 for a researcher whose verified maximum-team work it is. Author counts are only read
   * where the work's author list is complete (a `WORK_AUTHOR_COUNT` fact exists only then).
   */
  private def teamSizeConflicts(as: Vector[ClaimAssertion]): Set[Int] = {
    val counts = as.zipWithIndex.filter(_._1.predicate == P.WorkAuthorCount)
    as.filter(_.predicate == P.MaximumTeamWork)
      .flatMap { mt =>
        as.find(m =>
          m.predicate == P.MaximumCoauthorsOnOnePaper && m.subjectId == mt.subjectId &&
            m.windowLabel == mt.windowLabel
        ).toVector
          .flatMap { m =>
            counts.collect {
              case (c, i) if c.subjectId == mt.value && c.value != (m.value.toLong + 1).toString =>
                i
            }
          }
      }
      .toSet
  }

  /**
   * Fixed notes of the rankings a claim's verified ranks cite: the bridge measure of a bridge
   * ranking (N6) and, when researchers without a value were excluded, that the rank holds only
   * among researchers with a recorded value and how many were excluded (N2).
   */
  def rankNotes(kept: Vector[ClaimAssertion]): Map[String, String] =
    kept
      .filter(_.predicate == P.RankPosition)
      .flatMap(_.evidenceIds.flatMap(items.get))
      .flatMap(i => RankingEvidence.record(i).toOption)
      .distinct
      .flatMap { r =>
        val n = r.excluded.count(_.reason == RankingExclusionReason.NoMetricValue)
        Vector(
          r.bridgeMeasure.map(m =>
            s"rank-measure-${m.wire}" ->
              s"The bridge ranking uses the measure ${ClaimRenderer.measureName(Some(m.wire))}."
          ),
          Option.when(n > 0)(
            s"rank-excluded-${r.metric.wire}" ->
              (s"The rank is among researchers with a recorded value; $n researcher(s) without a " +
                "recorded value are excluded.")
          )
        ).flatten
      }
      .toMap

  /** Verifies one drafted claim. `None` when no assertion verifies (the claim is removed). */
  def claim(d: DraftClaim, notes: Map[String, String]): (Option[VerifiedClaim], ClaimOutcome) = {
    val evidenceOk = d.evidenceIds.nonEmpty && d.evidenceIds.forall(items.contains)
    val results0 = d.assertions.map(a =>
      if (!evidenceOk)
        (AssertionResult.Unsupported("claim cites evidence not in the bundle"), false)
      else assertion(a, d.evidenceIds)
    )
    val verifiedIdx = results0.zipWithIndex.collect { case ((AssertionResult.Verified, _), i) => i }
    val teamConflict = teamSizeConflicts(verifiedIdx.map(d.assertions))
      .map(i => verifiedIdx(i))
    val results = results0.zipWithIndex.map { case ((r, p), i) =>
      if (teamConflict.contains(i))
        (AssertionResult.Conflicting("work author count differs from M_r + 1"), p)
      else (r, p)
    }
    val kept = d.assertions.zip(results).collect { case (a, (AssertionResult.Verified, _)) => a }
    val failures = results.zipWithIndex.collect {
      case ((AssertionResult.Unsupported(m), _), i) => s"${d.assertions(i).predicate.wire}: $m"
      case ((AssertionResult.Conflicting(m), _), i) => s"${d.assertions(i).predicate.wire}: $m"
    }
    val conflicting = results.exists(_._1.isInstanceOf[AssertionResult.Conflicting])
    val partialOnly = results.exists((r, p) => r == AssertionResult.Verified && p)
    if (kept.isEmpty) {
      // Nothing verified: the claim is removed (its status records whether evidence contradicted it).
      val st = if (conflicting) VerificationStatus.Conflicting else VerificationStatus.Unsupported
      (None, ClaimOutcome(-1, st, false, TextSource.Removed, failures))
    } else {
      val status =
        if (conflicting) VerificationStatus.Conflicting
        else if (kept.size < d.assertions.size || partialOnly) VerificationStatus.PartiallySupported
        else VerificationStatus.Verified
      val allNotes = notes ++ rankNotes(kept)
      // Safeguard 2 (review R-P9 M1; human: "prefer rendering verified typed assertions when
      // unrestricted prose cannot be reliably validated"): the text of every kept claim is
      // rendered from its verified assertions by the fixed templates. Drafted wording is never
      // kept; a draft only selects and orders claims and their assertions.
      val rendered = ClaimRenderer.render(kept, ctx.names, Map.empty)
      val proseNote = Option
        .when(d.text != rendered)(
          "prose: drafted wording not kept; the text is rendered from the verified assertions"
        )
        .toVector
      // The filter sentences and fixed notes are appended to every text (S3, N2, N6). Filter
      // sentences come from the assertions' own filters and, for every subject listed by a
      // filtered ranking the workflow applied, from that applied filter (R-P9 M2). A draft that
      // drops a filter has that assertion rejected (FilterOmitted), so the sentences of a kept
      // claim always match its assertions' own filters.
      val body = ClaimRenderer.withMandatory(rendered, kept, allNotes, appliedFilterSentences(kept))
      val prefix = status match {
        case VerificationStatus.Verified => ""
        case VerificationStatus.PartiallySupported => "[Partially supported] "
        case VerificationStatus.Conflicting => "[Conflicting evidence] "
        case VerificationStatus.Unsupported => "[Unsupported] "
      }
      val uncertainty = Option.when(status != VerificationStatus.Verified) {
        val parts = Vector(
          Option.when(failures.nonEmpty)(
            s"${failures.size} assertion(s) did not verify and were removed: ${failures.mkString("; ")}."
          ),
          Option.when(partialOnly)(
            "The ranking excludes researchers without a recorded value (NO_METRIC_VALUE); a missing " +
              "value may mean the value was not computed, so the rank holds only among researchers " +
              "with a recorded value."
          )
        ).flatten
        if (parts.isEmpty) "Some of the claim could not be verified." else parts.mkString(" ")
      }
      (
        Some(
          VerifiedClaim(
            prefix + body,
            status,
            kept,
            kept.flatMap(_.evidenceIds).distinct.sorted,
            uncertainty
          )
        ),
        ClaimOutcome(
          -1,
          status,
          true,
          TextSource.Rendered,
          failures ++ proseNote
        )
      )
    }
  }
}

object ClaimVerifier {

  /** The fixed failure of a filter the workflow did not apply to this subject in this window. */
  val FilterNotApplied: String = "an eligibility filter was not applied to this subject"

  /** The fixed failure of an assertion that omits the filter its subject was selected under. */
  val FilterOmitted: String =
    "the assertion omits the eligibility filter its subject was selected under"

  /** Longest drafted value a failure message may repeat (R-P9-2 MINOR-1). */
  val MaxEchoedValueLength: Int = 64

  /**
   * The drafted value of `a` as a failure message may state it (R-P9-2 MINOR-1): the value itself
   * only when it meets its predicate's value grammar (`INTEGER`, `DECIMAL`, `YEAR` or an ID; core
   * `assertionValue`) and is at most [[MaxEchoedValueLength]] characters; otherwise, and always for
   * a `TEXT` value, the fixed words "a different value". Model-written prose never reaches a
   * response field this way.
   */
  def statedValue(a: ClaimAssertion): String =
    if (
      a.predicate.valueFormat != ClaimValueFormat.Text &&
      a.value.length <= MaxEchoedValueLength &&
      RuntimeValidators.assertionValue("$", a.predicate, a.value).isEmpty
    ) a.value
    else "a different value"

  /**
   * The fixed message of an assertion that fails the core structural rules (R-P9-2 MINOR-1): the
   * failing field paths only (built by core from fixed field names and indices), at most three.
   */
  def invalidAssertionMessage(paths: Vector[String]): String = {
    val ps = paths.distinct
    val shown = ps.take(3).mkString(", ")
    val more = if (ps.size > 3) s" and ${ps.size - 3} more" else ""
    s"invalid assertion: $shown$more does not meet the assertion contract"
  }

  /** Predicates whose subject (and object) may hold several values, each checked by membership. */
  val MultiValued: Set[ClaimPredicate] = Set(
    ClaimPredicate.SupportingWork,
    ClaimPredicate.MaximumTeamWork,
    ClaimPredicate.TopicOf,
    ClaimPredicate.InstitutionOf,
    ClaimPredicate.AuthoredWork
  )
}
