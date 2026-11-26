package scholarchain.core.validation

import java.text.Normalizer

import scholarchain.core.ids.{IdKind, Pairs, RunIds, StableIds}
import scholarchain.core.json.{Json, RankingEvidence}
import scholarchain.core.model.*

/**
 * Validators of the Phase 9 runtime contracts (work order D9-1; CONTRACTS.md sections 5.17 and
 * 7.3). Import `RuntimeValidators.given` beside `Validators.given` for the new record types. The
 * claim-assertion, plan-parameter and answer rules are also called from `Validators`, so the
 * `AnswerClaim`, `AnswerResponse` and `QueryPlan` validators apply them with `Validators.given`
 * alone.
 */
object RuntimeValidators {
  import Validators.*
  import Validators.given

  private val IntegerPattern = "^(0|[1-9][0-9]{0,17})$".r
  private val DecimalPattern = s"^(0|[1-9][0-9]{0,17})\\.[0-9]{${ClaimValues.DecimalScale}}$$".r
  private val YearPattern = "^[0-9]{4}$".r
  private val Sha256Pattern = "^[0-9a-f]{64}$".r

  /** The ID kinds of an assertion role (community and component IDs are researcher IDs). */
  def roleKinds(role: AssertionRole): Set[IdKind] = role match {
    case AssertionRole.Researcher | AssertionRole.Community | AssertionRole.Component =>
      StableIds.ResearcherKinds
    case AssertionRole.Work => StableIds.WorkKinds
    case AssertionRole.ResearcherOrWork => StableIds.ResearcherKinds ++ StableIds.WorkKinds
    case AssertionRole.Topic => StableIds.TopicKinds
    case AssertionRole.Institution => StableIds.InstitutionKinds
    case AssertionRole.Venue => StableIds.VenueKinds
  }

  /** The ID kinds a resolved eligibility filter may name. */
  def filterKinds(kind: FilterKind): Set[IdKind] = kind match {
    case FilterKind.Topic => StableIds.TopicKinds
    case FilterKind.Venue => StableIds.VenueKinds
    case FilterKind.Institution => StableIds.InstitutionKinds
  }

  /**
   * A text value: non-blank, no surrounding whitespace, NFC, no ISO control characters, at most
   * `maxLength` UTF-16 code units.
   */
  def text(path: String, s: String, maxLength: Int): Errors =
    if (s.strip().isEmpty) err(path, "must not be blank")
    else
      check(s == s.strip(), path, "must not have leading or trailing whitespace") ++
        check(
          Normalizer.isNormalized(s, Normalizer.Form.NFC),
          path,
          "must be in Unicode NFC form"
        ) ++
        check(!s.exists(Character.isISOControl), path, "must not contain control characters") ++
        check(s.length <= maxLength, path, s"must be at most $maxLength characters")

  private def sortedDistinctIds(path: String, kinds: Set[IdKind], xs: Vector[String]): Errors =
    ids(path, kinds, xs) ++ sortedDistinct(path, xs)

  private def tokenMap(path: String, m: Map[String, String]): Errors =
    mapKeys(path, m.keys) ++ m.toVector.sortBy(_._1).flatMap((k, v) => token(s"$path.$k", v))

  // ---------------------------------------------------------------------------------------------
  // Claim assertions.
  // ---------------------------------------------------------------------------------------------

  /** The value of an assertion in its predicate's format. */
  def assertionValue(path: String, p: ClaimPredicate, v: String): Errors =
    p.valueFormat match {
      case ClaimValueFormat.Integer =>
        if (!IntegerPattern.matches(v))
          err(
            path,
            s"${p.wire} value must be a non-negative INTEGER without leading zeros, got '$v'"
          )
        else
          check(
            v.toLong >= p.minValue,
            path,
            s"${p.wire} value must be at least ${p.minValue}, got $v"
          )
      case ClaimValueFormat.Decimal =>
        if (!DecimalPattern.matches(v))
          err(
            path,
            s"${p.wire} value must be a non-negative DECIMAL with exactly " +
              s"${ClaimValues.DecimalScale} fraction digits, got '$v'"
          )
        else
          p.maxDecimal.fold(ok)(max =>
            check(BigDecimal(v) <= max, path, s"${p.wire} value must be at most $max, got $v")
          )
      case ClaimValueFormat.Year =>
        check(
          YearPattern.matches(v) && v.toInt >= 1000,
          path,
          s"${p.wire} value must be a YEAR in 1000..9999, got '$v'"
        )
      case ClaimValueFormat.Id =>
        p.valueRole.fold(err(path, s"${p.wire} has no value role"))(r =>
          idAny(path, roleKinds(r), v)
        )
      case ClaimValueFormat.Text => text(path, v, ClaimValues.MaxTextLength)
    }

  private val bridgeWires: Set[String] = BridgeMeasure.values.map(_.wire).toSet
  private val metricWires: Set[String] = CollaborationMetric.values.map(_.wire).toSet
  private val rankableWires: Vector[String] = Rankings.RankableMetrics.map(_.wire)

  def eligibilityFilter(path: String, f: EligibilityFilter): Errors =
    text(s"$path.value", f.value, PlanParameters.MaxTextLength) ++
      optId(s"$path.resolvedId", filterKinds(f.kind), f.resolvedId)

  /** Every rule of one assertion (CONTRACTS.md section 7.3). */
  def claimAssertion(path: String, a: ClaimAssertion): Errors = {
    val p = a.predicate
    idAny(s"$path.subjectId", roleKinds(p.subject), a.subjectId) ++
      assertionValue(s"$path.value", p, a.value) ++
      (p.objectRole match {
        case None =>
          check(a.objectId.isEmpty, s"$path.objectId", s"${p.wire} takes no objectId")
        case Some(role) =>
          a.objectId match {
            case None => err(s"$path.objectId", s"${p.wire} requires an objectId")
            case Some(o) =>
              idAny(s"$path.objectId", roleKinds(role), o) ++
                check(
                  o != a.subjectId,
                  s"$path.objectId",
                  s"${p.wire} objectId must differ from subjectId"
                ) ++
                (if (p.canonicalPair)
                   Pairs.check(a.subjectId, o).fold(ok)(m => err(s"$path.objectId", m))
                 else ok)
          }
      }) ++
      (p.measureRule match {
        case MeasureRule.Absent =>
          check(a.measure.isEmpty, s"$path.measure", s"${p.wire} takes no measure")
        case MeasureRule.Bridge =>
          check(
            a.measure.exists(bridgeWires.contains),
            s"$path.measure",
            s"${p.wire} requires a bridge measure (${BridgeMeasure.values.map(_.wire).mkString(", ")})"
          )
        case MeasureRule.RankingKey =>
          check(
            a.measure.exists(rankableWires.contains),
            s"$path.measure",
            s"${p.wire} requires a ranking key (a rankable CollaborationMetric: " +
              s"${rankableWires.mkString(", ")})"
          ) ++
            check(
              a.eligibilityFilters.size <= 1,
              s"$path.eligibilityFilters",
              s"${p.wire} identifies one ranking, which has at most one eligibility filter"
            )
      }) ++
      (if (p.windowed)
         a.windowLabel.fold(err(s"$path.windowLabel", s"${p.wire} requires a windowLabel"))(l =>
           GraphValidators.windowLabel(s"$path.windowLabel", l)
         ) ++
           (a.metricScope match {
             case None => err(s"$path.metricScope", s"${p.wire} requires a metricScope")
             case Some(s) =>
               check(
                 s.computed,
                 s"$path.metricScope",
                 s"${s.wire} metrics are not computed (decision S3, limitation L9-1); a filter " +
                   "that selected the subject is an eligibility filter of a WHOLE_WINDOW metric"
               )
           })
       else
         check(a.windowLabel.isEmpty, s"$path.windowLabel", s"${p.wire} is not windowed") ++
           check(a.metricScope.isEmpty, s"$path.metricScope", s"${p.wire} is not a metric")) ++
      a.eligibilityFilters.zipWithIndex.flatMap((f, i) =>
        eligibilityFilter(s"$path.eligibilityFilters[$i]", f)
      ) ++
      check(
        a.eligibilityFilters.distinct.size == a.eligibilityFilters.size,
        s"$path.eligibilityFilters",
        "must not contain duplicates"
      ) ++
      check(a.evidenceIds.nonEmpty, s"$path.evidenceIds", "an assertion must cite evidence") ++
      sortedDistinctIds(s"$path.evidenceIds", Set(IdKind.Evidence), a.evidenceIds)
  }

  /**
   * The Phase 9 rules of a claim: every assertion valid and citing only the claim's evidence IDs; a
   * `VERIFIED` claim states at least one assertion.
   */
  def claimAssertionRules(path: String, c: AnswerClaim): Errors = {
    val claimEvidence = c.evidenceIds.toSet
    c.assertions.zipWithIndex.flatMap { (a, i) =>
      val ap = s"$path.assertions[$i]"
      claimAssertion(ap, a) ++
        a.evidenceIds.zipWithIndex.flatMap((e, j) =>
          check(
            claimEvidence.contains(e),
            s"$ap.evidenceIds[$j]",
            s"'$e' is not among the claim's evidenceIds"
          )
        )
    } ++ check(
      c.verificationStatus != VerificationStatus.Verified || c.assertions.nonEmpty,
      s"$path.assertions",
      "VERIFIED requires at least one typed assertion"
    )
  }

  /**
   * M3(a) (D9-2): a `VERIFIED` answer carries no reason code of
   * [[AnswerReasonCode.PreventsVerified]].
   */
  def verifiedReasonCodes(
      path: String,
      status: VerificationStatus,
      codes: Vector[AnswerReasonCode]
  ): Errors =
    if (status != VerificationStatus.Verified) ok
    else {
      val bad = codes.filter(AnswerReasonCode.PreventsVerified.contains)
      check(
        bad.isEmpty,
        s"$path.verificationStatus",
        s"VERIFIED is not allowed with reason codes that admit missing support: " +
          s"${bad.map(_.wire).mkString(", ")} (at most PARTIALLY_SUPPORTED, or abstain)"
      )
    }

  /**
   * The Phase 9 rules of an answer: reason codes distinct; no `VERIFIED` status with a reason code
   * that admits missing support (M3(a)); an abstained answer has status `UNSUPPORTED`, at least one
   * reason code, no `VERIFIED` claim (and an uncertainty statement, a rule every non-`VERIFIED`
   * status already has).
   */
  def answerAbstentionRules(path: String, a: AnswerResponse): Errors =
    check(
      a.reasonCodes.distinct.size == a.reasonCodes.size,
      s"$path.reasonCodes",
      "must not contain duplicates"
    ) ++
      verifiedReasonCodes(path, a.verificationStatus, a.reasonCodes) ++
      (if (!a.abstained) ok
       else
         check(
           a.verificationStatus == VerificationStatus.Unsupported,
           s"$path.verificationStatus",
           s"an abstained answer must be UNSUPPORTED, got ${a.verificationStatus.wire}"
         ) ++
           check(
             a.reasonCodes.nonEmpty,
             s"$path.reasonCodes",
             "an abstained answer requires at least one reason code"
           ) ++
           check(
             a.uncertainty.isDefined,
             s"$path.uncertainty",
             "an abstained answer requires an uncertainty statement"
           ) ++
           a.claims.zipWithIndex.flatMap((c, i) =>
             check(
               c.verificationStatus != VerificationStatus.Verified,
               s"$path.claims[$i].verificationStatus",
               "an abstained answer has no VERIFIED claim"
             )
           ))

  // ---------------------------------------------------------------------------------------------
  // Plan parameters.
  // ---------------------------------------------------------------------------------------------

  private def boundedInt(path: String, v: String, min: Int, max: Int): Errors =
    check(
      IntegerPattern.matches(v) && v.length <= 9 && v.toInt >= min && v.toInt <= max,
      path,
      s"must be an integer in $min..$max, got '$v'"
    )

  /** One plan parameter: an allowlisted key and a value of that key's format. */
  def planParameter(path: String, key: String, value: String): Errors = {
    val at = s"$path.$key"
    import PlanParameters as P
    key match {
      case k if P.TextKeys.contains(k) => text(at, value, P.MaxTextLength)
      case P.ResearcherId | P.SecondResearcherId | P.CommunityId =>
        idAny(at, StableIds.ResearcherKinds, value)
      case P.Metric =>
        check(
          metricWires.contains(value),
          at,
          s"must be a CollaborationMetric wire value, got '$value'"
        )
      case P.BridgeMeasureKey =>
        check(bridgeWires.contains(value), at, s"must be a BridgeMeasure wire value, got '$value'")
      case P.Limit => boundedInt(at, value, 1, P.MaxLimit)
      case P.MaxHops => boundedInt(at, value, 1, P.MaxHopsLimit)
      case P.WindowStartYear | P.WindowEndYear =>
        check(
          YearPattern.matches(value) && value.toInt >= 1000,
          at,
          s"must be a four-digit year, got '$value'"
        )
      case P.FromWindow | P.ToWindow => GraphValidators.windowLabel(at, value)
      case other =>
        err(
          at,
          s"'$other' is not an allowlisted plan parameter key (allowed: ${P.Keys.mkString(", ")})"
        )
    }
  }

  /** Every parameter of one step, in key order. */
  def planParameters(path: String, params: Map[String, String]): Errors =
    params.toVector.sortBy(_._1).flatMap((k, v) => planParameter(path, k, v))

  /**
   * One plan step at `path` (`$.steps[i]`): its parameters, and (D9-2, M2) the `metric` of a
   * `RESEARCHER_RANKING` step is a rankable metric ([[Rankings.RankableMetrics]]).
   */
  def planStep(path: String, step: QueryStep): Errors =
    planParameters(s"$path.parameters", step.parameters) ++
      (if (step.operation != QueryOperation.ResearcherRanking) ok
       else
         step.parameters
           .get(PlanParameters.Metric)
           .filter(metricWires.contains)
           .fold(ok)(m =>
             check(
               rankableWires.contains(m),
               s"$path.parameters.${PlanParameters.Metric}",
               s"'$m' is not a rankable metric (rankable: ${rankableWires.mkString(", ")})"
             )
           ))

  // ---------------------------------------------------------------------------------------------
  // Researcher resolution.
  // ---------------------------------------------------------------------------------------------

  given Validator[ResolutionCandidate] = (c, path) =>
    idAny(s"$path.researcherId", StableIds.ResearcherKinds, c.researcherId) ++
      nonBlank(s"$path.displayName", c.displayName) ++
      externalIds(s"$path.sourceIdentifiers", c.sourceIdentifiers) ++
      sortedDistinctIds(
        s"$path.affiliationInstitutionIds",
        StableIds.InstitutionKinds,
        c.affiliationInstitutionIds
      ) ++
      sortedDistinctIds(
        s"$path.coauthorContextIds",
        StableIds.ResearcherKinds,
        c.coauthorContextIds
      ) ++
      check(
        !c.coauthorContextIds.contains(c.researcherId),
        s"$path.coauthorContextIds",
        "must not contain the candidate itself"
      ) ++
      confidence(s"$path.confidence", c.confidence) ++
      check(c.evidenceIds.nonEmpty, s"$path.evidenceIds", "a candidate must cite evidence") ++
      sortedDistinctIds(s"$path.evidenceIds", Set(IdKind.Evidence), c.evidenceIds)

  given Validator[ResearcherResolution] = (r, path) => {
    val candV = summon[Validator[ResolutionCandidate]]
    val n = r.candidates.size
    text(s"$path.mention", r.mention, PlanParameters.MaxTextLength) ++
      r.candidates.zipWithIndex.flatMap((c, i) => candV.errors(c, s"$path.candidates[$i]")) ++
      distinct(s"$path.candidates", r.candidates.map(_.researcherId)) ++
      r.candidates.zip(r.candidates.drop(1)).zipWithIndex.flatMap { case ((a, b), i) =>
        check(
          a.confidence > b.confidence ||
            (a.confidence == b.confidence && Pairs.isCanonical(a.researcherId, b.researcherId)),
          s"$path.candidates[${i + 1}]",
          "candidates must be ordered by confidence descending, then researcherId ascending"
        )
      } ++
      (r.status match {
        case ResolutionStatus.Resolved =>
          check(n >= 1, s"$path.candidates", "RESOLVED requires at least one candidate") ++
            (r.selectedResearcherId match {
              case None => err(s"$path.selectedResearcherId", "RESOLVED requires a selection")
              case Some(s) =>
                check(
                  r.candidates.exists(_.researcherId == s),
                  s"$path.selectedResearcherId",
                  s"'$s' is not one of the candidates"
                )
            })
        case ResolutionStatus.Ambiguous =>
          check(
            n >= 2,
            s"$path.candidates",
            s"AMBIGUOUS requires at least two candidates, got $n"
          ) ++
            check(
              r.selectedResearcherId.isEmpty,
              s"$path.selectedResearcherId",
              "AMBIGUOUS must not select a researcher"
            )
        case ResolutionStatus.NotFound =>
          check(n == 0, s"$path.candidates", s"NOT_FOUND has no candidates, got $n") ++
            check(
              r.selectedResearcherId.isEmpty,
              s"$path.selectedResearcherId",
              "NOT_FOUND must not select a researcher"
            )
      })
  }

  given Validator[ClaimAssertion] = (a, path) => claimAssertion(path, a)

  // ---------------------------------------------------------------------------------------------
  // Exact rankings (D9-2, review R-C9 M2).
  // ---------------------------------------------------------------------------------------------

  private def numeric(v: String): Option[BigDecimal] =
    if (IntegerPattern.matches(v) || DecimalPattern.matches(v)) Some(BigDecimal(v)) else None

  private def rankingValue(path: String, fmt: Option[ClaimValueFormat], v: String): Errors =
    fmt match {
      case Some(ClaimValueFormat.Decimal) =>
        check(
          DecimalPattern.matches(v),
          path,
          s"must be a non-negative DECIMAL with exactly ${ClaimValues.DecimalScale} fraction " +
            s"digits, got '$v'"
        )
      case Some(_) =>
        check(
          IntegerPattern.matches(v),
          path,
          s"must be a non-negative INTEGER without leading zeros, got '$v'"
        )
      case None => ok // the unrankable metric is reported at `metric`
    }

  def rankingSourceRef(path: String, s: RankingSourceRef): Errors =
    check(
      Rankings.SourceStores.contains(s.store),
      s"$path.store",
      s"must be one of ${Rankings.SourceStores.toVector.sorted.mkString(", ")}, got '${s.store}'"
    ) ++
      token(s"$path.location", s.location) ++
      token(s"$path.recordKey", s.recordKey) ++
      check(
        Sha256Pattern.matches(s.contentSha256),
        s"$path.contentSha256",
        s"must be 64 lowercase hex characters, got '${s.contentSha256}'"
      )

  private def rankingRow(path: String, fmt: Option[ClaimValueFormat], r: RankingRow): Errors =
    idAny(s"$path.researcherId", StableIds.ResearcherKinds, r.researcherId) ++
      rankingValue(s"$path.valueText", fmt, r.valueText) ++
      rankingSourceRef(s"$path.source", r.source) ++
      check(r.sourceRecordIds.nonEmpty, s"$path.sourceRecordIds", "must not be empty") ++
      r.sourceRecordIds.zipWithIndex.flatMap((x, i) => token(s"$path.sourceRecordIds[$i]", x)) ++
      distinct(s"$path.sourceRecordIds", r.sourceRecordIds)

  /**
   * Order, position and competition-rank rules over `rows ++ tiesAtCut`, decided on the canonical
   * value (`valueText`), never the raw double.
   */
  private def rankingOrder(path: String, r: RankingRecord): Errors = {
    val all = r.rows ++ r.tiesAtCut
    val n = r.rows.size
    val vs = all.map(x => numeric(x.valueText))
    if (vs.exists(_.isEmpty)) ok // value formats are reported per row
    else {
      val v = vs.flatten
      all.zipWithIndex.flatMap { (row, i) =>
        val rp = if (i < n) s"$path.rows[$i]" else s"$path.tiesAtCut[${i - n}]"
        val expectedRank = v.indexWhere(_ == v(i)) + 1
        check(
          row.position == i + 1,
          s"$rp.position",
          s"positions are 1, 2, ... in order (rows, then tiesAtCut); expected ${i + 1}, got " +
            s"${row.position}"
        ) ++
          (if (i == 0) ok
           else
             check(
               v(i - 1) > v(i) ||
                 (v(i - 1) == v(i) && Pairs.isCanonical(all(i - 1).researcherId, row.researcherId)),
               rp,
               "rows are ordered by canonical value descending, then researcherId ascending " +
                 "(byte-wise)"
             )) ++
          check(
            row.rank == expectedRank,
            s"$rp.rank",
            s"the competition rank is 1 + the number of strictly greater values = $expectedRank, " +
              s"got ${row.rank}"
          ) ++
          (if (i >= n && n > 0)
             check(
               v(i) == v(n - 1),
               s"$rp.valueText",
               s"a tie at the cut has the value of the last row (${r.rows.last.valueText}), got " +
                 s"${row.valueText}"
             )
           else ok)
      } ++ check(
        r.tiesAtCut.isEmpty || n == r.limit,
        s"$path.tiesAtCut",
        s"ties at the cut exist only when the rows fill the limit (${r.limit}), got $n rows"
      )
    }
  }

  /** Every rule of one ranking record (CONTRACTS.md section 7.3). */
  def rankingRecord(path: String, r: RankingRecord): Errors = {
    val fmt = Rankings.valueFormat(r.metric)
    val noValue = r.excluded.count(_.reason == RankingExclusionReason.NoMetricValue).toLong
    val missing = r.excluded.exists(_.reason == RankingExclusionReason.MissingMetricRecord)
    val listed = (r.rows ++ r.tiesAtCut).map(_.researcherId) ++ r.excluded.map(_.researcherId)
    schemaVersionIn(s"$path.schemaVersion", r.schemaVersion, Set(Rankings.SchemaVersion)) ++
      check(
        fmt.isDefined,
        s"$path.metric",
        s"'${r.metric.wire}' is not a rankable metric (rankable: ${rankableWires.mkString(", ")})"
      ) ++
      (if (r.metric == CollaborationMetric.BridgeScore)
         check(
           r.bridgeMeasure.isDefined,
           s"$path.bridgeMeasure",
           "a BRIDGE_SCORE ranking names the bridge measure of its values"
         )
       else
         check(
           r.bridgeMeasure.isEmpty,
           s"$path.bridgeMeasure",
           s"only a BRIDGE_SCORE ranking has a bridge measure, got ${r.metric.wire}"
         )) ++
      GraphValidators.windowLabel(s"$path.windowLabel", r.windowLabel) ++
      id(s"$path.graphRunId", IdKind.Run, r.graphRunId) ++
      r.metricPolicyVersion.fold(ok)(token(s"$path.metricPolicyVersion", _)) ++
      check(
        r.rows.isEmpty || r.metricPolicyVersion.isDefined,
        s"$path.metricPolicyVersion",
        "required when the ranking has rows"
      ) ++
      check(
        r.metricScope == MetricScope.WholeWindow,
        s"$path.metricScope",
        "a ranking ranks WHOLE_WINDOW values; a filter selects eligibility only (S3, L9-1)"
      ) ++
      r.eligibilityFilter.fold(ok)(f =>
        eligibilityFilter(s"$path.eligibilityFilter", f) ++
          check(
            f.resolvedId.isDefined,
            s"$path.eligibilityFilter.resolvedId",
            "a ranking's eligibility filter is resolved to exactly one ID"
          )
      ) ++
      token(s"$path.source", r.source) ++
      check(
        r.candidateCap >= 1,
        s"$path.candidateCap",
        s"must be at least 1, got ${r.candidateCap}"
      ) ++
      check(
        r.limit >= 1 && r.limit <= PlanParameters.MaxLimit,
        s"$path.limit",
        s"must be in 1..${PlanParameters.MaxLimit}, got ${r.limit}"
      ) ++
      r.eligibleSetSize.fold(ok)(nonNegative(s"$path.eligibleSetSize", _)) ++
      nonNegative(s"$path.evaluated", r.evaluated) ++
      r.eligibleSetSize.fold(ok)(n =>
        check(
          r.evaluated <= n,
          s"$path.evaluated",
          s"evaluated ${r.evaluated} exceeds eligibleSetSize $n"
        )
      ) ++
      check(
        noValue <= r.evaluated,
        s"$path.excluded",
        s"$noValue NO_METRIC_VALUE exclusions exceed the ${r.evaluated} evaluated records"
      ) ++
      (if (r.complete) {
         val ranked = r.evaluated - noValue
         val expectedRows = math.min(r.limit.toLong, math.max(ranked, 0L))
         check(
           r.incompleteReason.isEmpty,
           s"$path.incompleteReason",
           "must be null when the ranking is complete"
         ) ++
           (r.eligibleSetSize match {
             case None =>
               err(s"$path.eligibleSetSize", "a complete ranking knows its eligible-set size")
             case Some(n) =>
               check(
                 r.evaluated == n,
                 s"$path.evaluated",
                 s"a complete ranking evaluated every eligible researcher: evaluated " +
                   s"${r.evaluated}, eligibleSetSize $n"
               ) ++
                 check(
                   n <= r.candidateCap,
                   s"$path.eligibleSetSize",
                   s"eligible set $n exceeds candidateCap ${r.candidateCap}; the ranking " +
                     "cannot be complete"
                 )
           }) ++
           check(
             !missing,
             s"$path.complete",
             "an eligible researcher without a metric record (MISSING_METRIC_RECORD) makes the " +
               "ranking incomplete"
           ) ++
           check(
             r.rows.size.toLong == expectedRows,
             s"$path.rows",
             s"a complete ranking lists min(limit, ranked) = $expectedRows rows, got ${r.rows.size}"
           ) ++
           check(
             r.rows.size.toLong + r.tiesAtCut.size <= math.max(ranked, 0L),
             s"$path.tiesAtCut",
             s"rows and ties exceed the $ranked ranked researchers"
           )
       } else
         r.incompleteReason.fold(
           err(s"$path.incompleteReason", "an incomplete ranking states its reason")
         )(token(s"$path.incompleteReason", _)) ++
           check(
             r.rows.isEmpty,
             s"$path.rows",
             "an incomplete ranking has no rows (it is never presented as a ranking)"
           ) ++
           check(r.tiesAtCut.isEmpty, s"$path.tiesAtCut", "an incomplete ranking has no ties")) ++
      r.rows.zipWithIndex.flatMap((row, i) => rankingRow(s"$path.rows[$i]", fmt, row)) ++
      r.tiesAtCut.zipWithIndex.flatMap((row, i) => rankingRow(s"$path.tiesAtCut[$i]", fmt, row)) ++
      rankingOrder(path, r) ++
      r.excluded.zipWithIndex.flatMap((x, i) =>
        idAny(s"$path.excluded[$i].researcherId", StableIds.ResearcherKinds, x.researcherId)
      ) ++
      sortedDistinct(s"$path.excluded", r.excluded.map(_.researcherId)) ++
      check(
        listed.distinct.size == listed.size,
        s"$path.excluded",
        "a researcher appears more than once among rows, tiesAtCut and excluded"
      )
  }

  given Validator[RankingRecord] = (r, path) => rankingRecord(path, r)

  /**
   * The type-specific rules of a `RANKING` evidence item (`json.RankingEvidence`): `text` is the
   * canonical line JSON of a valid [[RankingRecord]] (its errors are reported under `$.text`),
   * `sourceUri` is the content address of `text`, and `workId`, `chunkId`, `graphPath` are null.
   */
  def rankingEvidence(path: String, e: EvidenceItem): Errors =
    check(e.workId.isEmpty, s"$path.workId", "RANKING evidence has no workId") ++
      check(e.chunkId.isEmpty, s"$path.chunkId", "RANKING evidence has no chunkId") ++
      check(e.graphPath.isEmpty, s"$path.graphPath", "RANKING evidence has no graphPath") ++
      (e.text match {
        case None =>
          err(
            s"$path.text",
            "RANKING evidence requires text (the canonical line JSON of a RankingRecord)"
          )
        case Some(t) =>
          Json.parse[RankingRecord](t) match {
            case Left(m) => err(s"$path.text", s"RANKING text is not a RankingRecord: $m")
            case Right(r) =>
              rankingRecord(s"$path.text", r) ++
                check(
                  RankingEvidence.payload(r) == t,
                  s"$path.text",
                  "RANKING text must be the canonical line JSON of the record"
                ) ++
                check(
                  e.sourceUri == RankingEvidence.sourceUriOf(t),
                  s"$path.sourceUri",
                  s"RANKING sourceUri must be the content address of text, " +
                    s"${RankingEvidence.sourceUriOf(t)}"
                )
          }
      })

  /**
   * Whether `r` supports the `RANK_POSITION` assertion `a` at `path` (usable by the verifier; empty
   * means supported): the ranking is complete; `measure`, `windowLabel`, `metricScope` and the
   * eligibility filter equal the ranking's; the subject is among `rows` or `tiesAtCut`, and the
   * value is its competition rank.
   */
  def rankPositionSupport(path: String, a: ClaimAssertion, r: RankingRecord): Errors =
    check(
      a.predicate == ClaimPredicate.RankPosition,
      s"$path.predicate",
      s"a ranking supports only RANK_POSITION, got ${a.predicate.wire}"
    ) ++
      check(
        r.complete,
        s"$path.evidenceIds",
        s"the cited ranking is incomplete (complete = false, " +
          s"${r.incompleteReason.getOrElse("no reason")}); it never supports VERIFIED"
      ) ++
      check(
        a.measure.contains(r.metric.wire),
        s"$path.measure",
        s"must equal the ranking's metric ${r.metric.wire}, got ${a.measure.getOrElse("null")}"
      ) ++
      check(
        a.windowLabel.contains(r.windowLabel),
        s"$path.windowLabel",
        s"must equal the ranking's window ${r.windowLabel}"
      ) ++
      check(
        a.metricScope.contains(r.metricScope),
        s"$path.metricScope",
        s"must equal the ranking's scope ${r.metricScope.wire}"
      ) ++
      check(
        a.eligibilityFilters == r.eligibilityFilter.toVector,
        s"$path.eligibilityFilters",
        "must equal the ranking's eligibility filter " +
          r.eligibilityFilter.fold("(none)")(f => s"(${f.kind.wire} '${f.value}')")
      ) ++
      ((r.rows ++ r.tiesAtCut).find(_.researcherId == a.subjectId) match {
        case None =>
          err(s"$path.subjectId", "the subject is not among the ranking's rows or ties at the cut")
        case Some(row) =>
          check(
            a.value == row.rank.toString,
            s"$path.value",
            s"must equal the subject's competition rank ${row.rank} (position ${row.position}), " +
              s"got ${a.value}"
          )
      })

  /**
   * Whether the cited path `gp` (source to target) supports the `PATH_LENGTH` or `PATH_HOP`
   * assertion `a` in canonical direction (D9-2, m2; empty means supported). Both predicates count
   * researcher-to-researcher hops, so every node of `gp` must be a researcher ID
   * (`StableIds.ResearcherKinds`, review R-C9-2 N5): a `GRAPH_PATH` item through a work, venue or
   * other node is a valid evidence item (§7.3) but never supports a path assertion. An empty path
   * supports nothing.
   */
  def pathSupport(path: String, a: ClaimAssertion, gp: Vector[String]): Errors =
    a.predicate match {
      case ClaimPredicate.PathLength | ClaimPredicate.PathHop =>
        val nonResearcher = gp.zipWithIndex.filter((n, _) =>
          StableIds.validateAny(StableIds.ResearcherKinds, n).isLeft
        )
        if (gp.isEmpty)
          err(
            s"$path.evidenceIds",
            s"${a.predicate.wire} cannot be supported by an empty graphPath"
          )
        else if (nonResearcher.nonEmpty)
          nonResearcher.flatMap((n, i) =>
            err(
              s"$path.evidenceIds",
              s"${a.predicate.wire} needs a researcher-only graphPath; graphPath($i) '$n' is not " +
                "a researcher ID"
            )
          )
        else researcherPathSupport(path, a, gp)
      case other => err(s"$path.predicate", s"${other.wire} is not a path predicate")
    }

  /** [[pathSupport]] once every node of `gp` is known to be a researcher ID. */
  private def researcherPathSupport(path: String, a: ClaimAssertion, gp: Vector[String]): Errors =
    a.predicate match {
      case ClaimPredicate.PathLength =>
        check(
          gp.headOption.contains(a.subjectId),
          s"$path.subjectId",
          "PATH_LENGTH subject must be the first researcher (source) of the cited graphPath"
        ) ++
          check(
            a.objectId.isDefined && gp.lastOption == a.objectId,
            s"$path.objectId",
            "PATH_LENGTH object must be the last researcher (target) of the cited graphPath"
          ) ++
          check(
            a.value == (gp.size - 1).toString,
            s"$path.value",
            s"PATH_LENGTH must equal the cited path's hop count ${gp.size - 1}, got ${a.value}"
          )
      case ClaimPredicate.PathHop =>
        a.value.toIntOption match {
          case Some(i) if i >= 1 && i < gp.size =>
            check(
              gp(i - 1) == a.subjectId,
              s"$path.subjectId",
              s"PATH_HOP $i subject must be graphPath(${i - 1}) '${gp(i - 1)}' (path order)"
            ) ++
              check(
                a.objectId.contains(gp(i)),
                s"$path.objectId",
                s"PATH_HOP $i object must be graphPath($i) '${gp(i)}' (path order)"
              )
          case _ =>
            err(
              s"$path.value",
              s"PATH_HOP index must be in 1..${gp.size - 1} of the cited path, got ${a.value}"
            )
        }
      case other => err(s"$path.predicate", s"${other.wire} is not a path predicate")
    }

  /**
   * The rules of one assertion against the bundle items it cites (`cited`), for a claim of
   * `status`. A `VERIFIED` assertion cites at least one `DETERMINISTIC` item of a type in
   * `ClaimPredicate.supportingEvidence`. `PATH_LENGTH` and `PATH_HOP` are bound to exactly one
   * cited `GRAPH_PATH` item, and `RANK_POSITION` to exactly one cited `RANKING` item, whenever the
   * status requires evidence; when `VERIFIED`, that item must support the assertion
   * ([[pathSupport]], [[rankPositionSupport]]).
   */
  def assertionAgainstEvidence(
      path: String,
      status: VerificationStatus,
      a: ClaimAssertion,
      cited: Vector[EvidenceItem]
  ): Errors = {
    val p = a.predicate
    val verified = status == VerificationStatus.Verified
    def bound(t: EvidenceType): Either[Errors, EvidenceItem] =
      cited.filter(_.evidenceType == t) match {
        case Vector(one) => Right(one)
        case xs =>
          Left(
            err(
              s"$path.evidenceIds",
              s"${p.wire} is bound to exactly one cited ${t.wire} item, got ${xs.size}"
            )
          )
      }
    (if (!verified) ok
     else {
       val allowed = p.supportingEvidence
       check(
         cited.exists(e =>
           e.evidenceType.evidenceClass == EvidenceClass.Deterministic &&
             allowed.contains(e.evidenceType)
         ),
         s"$path.evidenceIds",
         s"a VERIFIED ${p.wire} assertion must cite at least one DETERMINISTIC item of type " +
           allowed.map(_.wire).toVector.sorted.mkString(" or ")
       )
     }) ++
      (p match {
        case ClaimPredicate.PathLength | ClaimPredicate.PathHop if status.requiresEvidence =>
          bound(EvidenceType.GraphPath).fold(
            identity,
            one => if (verified) one.graphPath.fold(ok)(gp => pathSupport(path, a, gp)) else ok
          )
        case ClaimPredicate.RankPosition if status.requiresEvidence =>
          bound(EvidenceType.Ranking).fold(
            identity,
            one =>
              if (!verified) ok
              else
                RankingEvidence
                  .record(one)
                  .fold(m => err(s"$path.evidenceIds", m), r => rankPositionSupport(path, a, r))
          )
        case _ => ok
      })
  }

  /**
   * An answer against the evidence bundle it names (D9-2, review R-C9 M3(b)); paths start at `$`
   * (the answer). The answer's `evidenceBundleId` and `queryId` equal the bundle's; every claim and
   * assertion evidence ID is an item of the bundle; every assertion satisfies
   * [[assertionAgainstEvidence]] for its claim's status. Validate the answer and the bundle on
   * their own as well; this rule checks only their relationship.
   */
  def answerAgainstBundle(answer: AnswerResponse, bundle: EvidenceBundle): Errors = {
    val path = "$"
    val items = bundle.items.map(i => i.evidenceId -> i).toMap
    def inBundle(p: String, e: String): Errors =
      check(items.contains(e), p, s"'$e' is not in evidence bundle ${bundle.bundleId}")
    check(
      answer.evidenceBundleId == bundle.bundleId,
      s"$path.evidenceBundleId",
      s"must equal the bundle's bundleId ${bundle.bundleId}"
    ) ++
      check(
        answer.queryId == bundle.queryId,
        s"$path.queryId",
        s"must equal the bundle's queryId ${bundle.queryId}"
      ) ++
      answer.claims.zipWithIndex.flatMap { (c, i) =>
        val cp = s"$path.claims[$i]"
        c.evidenceIds.zipWithIndex.flatMap((e, j) => inBundle(s"$cp.evidenceIds[$j]", e)) ++
          c.assertions.zipWithIndex.flatMap { (a, k) =>
            val ap = s"$cp.assertions[$k]"
            a.evidenceIds.zipWithIndex.flatMap((e, l) => inBundle(s"$ap.evidenceIds[$l]", e)) ++
              assertionAgainstEvidence(
                ap,
                c.verificationStatus,
                a,
                a.evidenceIds.flatMap(items.get)
              )
          }
      }
  }

  // ---------------------------------------------------------------------------------------------
  // Audit record.
  // ---------------------------------------------------------------------------------------------

  given Validator[QueryAuditRecord] = (r, path) => {
    val planV = summon[Validator[QueryPlan]]
    val resV = summon[Validator[ResearcherResolution]]
    val p = r.provenance
    common(path, r.schemaVersion, p) ++
      check(
        p.sourceType == SourceType.ScholarChain,
        s"$path.provenance.sourceType",
        "an audit record is a SCHOLARCHAIN runtime record"
      ) ++
      id(s"$path.queryId", IdKind.QueryPlan, r.queryId) ++
      id(s"$path.answerId", IdKind.Answer, r.answerId) ++
      planV.errors(r.plan, s"$path.plan") ++
      check(r.plan.queryId == r.queryId, s"$path.plan.queryId", "must equal the audit queryId") ++
      check(
        r.plan.provenance.runId == p.runId,
        s"$path.plan.provenance.runId",
        "the plan must come from the audited runtime request (same runId)"
      ) ++
      sortedDistinctIds(
        s"$path.resolvedResearcherIds",
        StableIds.ResearcherKinds,
        r.resolvedResearcherIds
      ) ++
      r.resolutions.zipWithIndex.flatMap { (res, i) =>
        val rp = s"$path.resolutions[$i]"
        resV.errors(res, rp) ++
          res.selectedResearcherId.fold(ok)(s =>
            check(
              r.resolvedResearcherIds.contains(s),
              s"$rp.selectedResearcherId",
              s"'$s' is missing from resolvedResearcherIds"
            )
          )
      } ++
      id(s"$path.evidenceBundleId", IdKind.EvidenceBundle, r.evidenceBundleId) ++
      sortedDistinctIds(s"$path.evidenceIds", Set(IdKind.Evidence), r.evidenceIds) ++
      tokenMap(s"$path.metricPolicyVersions", r.metricPolicyVersions) ++
      r.windowLabels.zipWithIndex.flatMap((l, i) =>
        GraphValidators.windowLabel(s"$path.windowLabels[$i]", l)
      ) ++
      sortedDistinct(s"$path.windowLabels", r.windowLabels) ++
      id(s"$path.graphRunId", IdKind.Run, r.graphRunId) ++
      (RunIds.snapshotLabel(r.graphRunId) match {
        case Right(label) =>
          check(
            p.upstreamSnapshots.contains(SnapshotRef(SourceType.ScholarChain, label)),
            s"$path.provenance.upstreamSnapshots",
            s"must list the graph run's snapshot SCHOLARCHAIN $label"
          )
        case Left(_) => ok // the malformed run ID is reported at graphRunId
      }) ++
      tokenMap(s"$path.promptVersions", r.promptVersions) ++
      tokenMap(s"$path.jsonSchemaVersions", r.jsonSchemaVersions) ++
      check(r.jsonSchemaVersions.nonEmpty, s"$path.jsonSchemaVersions", "must not be empty") ++
      token(s"$path.modelId", r.modelId) ++
      token(s"$path.modelVersion", r.modelVersion) ++
      r.inputTokens.fold(ok)(nonNegative(s"$path.inputTokens", _)) ++
      r.outputTokens.fold(ok)(nonNegative(s"$path.outputTokens", _)) ++
      (if (r.modelId == QueryAuditRecord.OfflineModelId)
         check(
           r.inputTokens.isEmpty && r.outputTokens.isEmpty,
           s"$path.inputTokens",
           s"the ${QueryAuditRecord.OfflineModelId} path calls no model, so it has no token counts"
         )
       else ok) ++
      mapKeys(s"$path.stageLatencyMs", r.stageLatencyMs.keys) ++
      r.stageLatencyMs.toVector.sortBy(_._1).flatMap { (k, v) =>
        nonNegative(s"$path.stageLatencyMs.$k", v) ++
          check(
            v <= r.totalLatencyMs,
            s"$path.stageLatencyMs.$k",
            s"stage latency $v exceeds totalLatencyMs ${r.totalLatencyMs}"
          )
      } ++
      nonNegative(s"$path.totalLatencyMs", r.totalLatencyMs) ++
      check(
        r.reasonCodes.distinct.size == r.reasonCodes.size,
        s"$path.reasonCodes",
        "must not contain duplicates"
      ) ++
      verifiedReasonCodes(path, r.verificationStatus, r.reasonCodes) ++
      r.resolutions.zipWithIndex.flatMap { (res, i) =>
        // m5 (D9-2): an unresolved mention the answer required (every listed mention) gives the
        // matching IDENTITY_* reason code and never a VERIFIED answer.
        val needed = res.status match {
          case ResolutionStatus.Ambiguous => Some(AnswerReasonCode.IdentityAmbiguous)
          case ResolutionStatus.NotFound => Some(AnswerReasonCode.IdentityNotFound)
          case ResolutionStatus.Resolved => None
        }
        needed.fold(ok)(code =>
          check(
            r.reasonCodes.contains(code),
            s"$path.resolutions[$i].status",
            s"a ${res.status.wire} resolution requires reason code ${code.wire}"
          ) ++
            check(
              r.verificationStatus != VerificationStatus.Verified,
              s"$path.resolutions[$i].status",
              s"a ${res.status.wire} resolution never gives a VERIFIED answer"
            )
        )
      } ++
      (if (!r.abstained) ok
       else
         check(
           r.verificationStatus == VerificationStatus.Unsupported,
           s"$path.verificationStatus",
           s"an abstained answer must be UNSUPPORTED, got ${r.verificationStatus.wire}"
         ) ++
           check(
             r.reasonCodes.nonEmpty,
             s"$path.reasonCodes",
             "an abstained answer requires at least one reason code"
           )) ++
      check(
        Sha256Pattern.matches(r.answerSha256),
        s"$path.answerSha256",
        s"must be 64 lowercase hex characters, got '${r.answerSha256}'"
      ) ++
      utcInstant(s"$path.recordedAt", r.recordedAt)
  }
}
