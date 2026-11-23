package scholarchain.core.validation

import scholarchain.core.ids.{IdEncoding, IdKind, Pairs, RunIds, StableIds}
import scholarchain.core.layout.RunCompletion
import scholarchain.core.model.*

/**
 * Validation rules of the Phase 6 contracts (CONTRACTS.md sections 5.12-5.16 and 7.2; approved
 * 2026-11-21 (G6-0, DP-4/DP-6)). Import `GraphValidators.given` beside `Validators.given`. Errors
 * accumulate, as in [[Validators]].
 */
object GraphValidators {
  import Validators.*

  /** Supported schema versions of `ResearcherMetricsV2`. */
  val MetricsV2Supported: Set[Int] = Set(ResearcherMetricsV2.SchemaVersion)

  /** Relative tolerance of derived doubles (A_r = T_r / P_r and the other ratios). */
  val RelativeTolerance: Double = 1e-9

  private def close(actual: Double, expected: Double): Boolean =
    math.abs(actual - expected) <= RelativeTolerance * math.max(1.0, math.abs(expected))

  /** A window label `w<start>-<end>` (never `all`). */
  def windowLabel(path: String, label: String): Errors =
    TimeWindow.parse(label).fold(m => err(path, m), _ => ok)

  /** A window label or `all` (tables that may be unwindowed). */
  def windowOrAll(path: String, label: String): Errors =
    if (label == TimeWindow.AllLabel) ok else windowLabel(path, label)

  /** `label` must be the label of the years. */
  def windowMatches(path: String, label: String, start: Int, end: Int): Errors =
    TimeWindow.of(start, end) match {
      case Left(_) => ok // reported by the window rule
      case Right(w) =>
        check(w.label == label, path, s"'$label' does not match the window years (${w.label})")
    }

  /** Common rules of the Phase 6 graph records: schema version 1, provenance, `SCHOLARCHAIN`. */
  private def graphCommon(path: String, version: Int, policy: String, p: Provenance): Errors =
    common(path, version, p) ++ nonBlank(s"$path.policyVersion", policy) ++
      check(
        p.sourceType == SourceType.ScholarChain,
        s"$path.provenance.sourceType",
        "a graph-stage record is a SCHOLARCHAIN record"
      )

  private def researcher(path: String, id: String): Errors =
    idAny(path, StableIds.ResearcherKinds, id)

  // ---------------------------------------------------------------------------------------------
  // ResolvedWork (section 5.12).
  // ---------------------------------------------------------------------------------------------

  /** Rank of a work ID in `w1:` precedence: doi 0, arxiv 1, dblp 2, openalex 3, `wf1:` 4. */
  def workRank(workId: String): Int = {
    val ns = StableIds.preferredWorkNamespaces.map(_.key)
    if (workId.startsWith("w1:")) {
      val i = ns.indexOf(workId.stripPrefix("w1:").takeWhile(_ != ':'))
      if (i >= 0) i else ns.size + 1
    } else if (workId.startsWith("wf1:")) ns.size
    else ns.size + 1
  }

  given Validator[ResolvedWork] = (w, path) =>
    schemaVersion(s"$path.schemaVersion", w.schemaVersion) ++
      id(s"$path.sourceWorkId", IdKind.SourceWork, w.sourceWorkId) ++
      idAny(s"$path.recordWorkId", StableIds.WorkKinds, w.recordWorkId) ++
      idAny(s"$path.resolvedWorkId", StableIds.WorkKinds, w.resolvedWorkId) ++
      check(
        workRank(w.resolvedWorkId) <= workRank(w.recordWorkId),
        s"$path.resolvedWorkId",
        "ranks below the record work ID (w1: precedence doi > arxiv > dblp > openalex > wf1:)"
      ) ++
      check(w.clusterSourceWorkIds.nonEmpty, s"$path.clusterSourceWorkIds", "must not be empty") ++
      ids(s"$path.clusterSourceWorkIds", Set(IdKind.SourceWork), w.clusterSourceWorkIds) ++
      sortedDistinct(s"$path.clusterSourceWorkIds", w.clusterSourceWorkIds) ++
      check(
        w.clusterSourceWorkIds.contains(w.sourceWorkId),
        s"$path.clusterSourceWorkIds",
        "must contain the source work"
      ) ++
      ids(s"$path.matchDecisionIds", Set(IdKind.MatchDecision), w.matchDecisionIds) ++
      sortedDistinct(s"$path.matchDecisionIds", w.matchDecisionIds) ++
      check(
        w.matchDecisionIds.isEmpty || w.clusterSourceWorkIds.size >= 2,
        s"$path.matchDecisionIds",
        "a singleton cluster cites no decision"
      ) ++
      check(
        w.policyVersion == ResolvedWork.PolicyVersion,
        s"$path.policyVersion",
        s"must be '${ResolvedWork.PolicyVersion}', got '${w.policyVersion}'"
      ) ++
      id(s"$path.runId", IdKind.Run, w.runId)

  // ---------------------------------------------------------------------------------------------
  // RunComplete (section 6.4).
  // ---------------------------------------------------------------------------------------------

  given Validator[RunComplete] = (m, path) =>
    RunCompletion.errors(m).map((p, msg) => ValidationError(path + p.drop(1), msg))

  // ---------------------------------------------------------------------------------------------
  // ResearcherMetrics v2 (section 5.14).
  // ---------------------------------------------------------------------------------------------

  given Validator[ResearcherMetricsV2] = (m, path) => {
    val p = m.publicationCount
    val t = m.totalCoauthorOccurrences
    schemaVersionIn(s"$path.schemaVersion", m.schemaVersion, MetricsV2Supported) ++
      versionedProvenance(s"$path.provenance", m.provenance, m.schemaVersion, MetricsV2Supported) ++
      researcher(s"$path.researcherId", m.researcherId) ++
      check(p >= 1, s"$path.publicationCount", s"must be at least 1, got $p") ++
      nonNegative(s"$path.distinctCoauthorCount", m.distinctCoauthorCount) ++
      nonNegative(s"$path.totalCoauthorOccurrences", t) ++
      nonNegative(s"$path.maximumCoauthorsOnOnePaper", m.maximumCoauthorsOnOnePaper) ++
      nonNegativeFinite(s"$path.averageCoauthorsPerPaper", m.averageCoauthorsPerPaper) ++
      nonNegativeFinite(s"$path.weightedDegree", m.weightedDegree) ++
      check(
        m.distinctCoauthorCount.toDouble <= m.weightedDegree,
        s"$path.distinctCoauthorCount",
        s"C_r ${m.distinctCoauthorCount} must not exceed W_r ${m.weightedDegree}"
      ) ++
      (if (p >= 1) {
         val expected = t.toDouble / p.toDouble
         check(
           close(m.averageCoauthorsPerPaper, expected),
           s"$path.averageCoauthorsPerPaper",
           s"A_r must equal T_r / P_r ($expected)"
         )
       } else ok) ++
      check(
        m.maximumCoauthorsOnOnePaper <= t,
        s"$path.maximumCoauthorsOnOnePaper",
        s"M_r ${m.maximumCoauthorsOnOnePaper} must not exceed T_r $t"
      ) ++
      check(
        m.averageCoauthorsPerPaper <= m.maximumCoauthorsOnOnePaper.toDouble ||
          close(m.averageCoauthorsPerPaper, m.maximumCoauthorsOnOnePaper.toDouble),
        s"$path.averageCoauthorsPerPaper",
        s"A_r ${m.averageCoauthorsPerPaper} must not exceed M_r ${m.maximumCoauthorsOnOnePaper}"
      ) ++
      researcher(s"$path.componentId", m.componentId) ++
      m.communityId.fold(ok)(researcher(s"$path.communityId", _)) ++
      m.bridgeScore.fold(ok)(finite(s"$path.bridgeScore", _)) ++
      check(
        m.bridgeScore.isDefined == m.bridgeMeasure.isDefined,
        s"$path.bridgeMeasure",
        "bridgeScore and bridgeMeasure must both be set or both be null"
      ) ++
      m.coreness.fold(ok)(c => nonNegative(s"$path.coreness", c.toLong)) ++
      window(s"$path.window", m.windowStartYear, m.windowEndYear) ++
      windowLabel(s"$path.windowLabel", m.windowLabel) ++
      windowMatches(s"$path.windowLabel", m.windowLabel, m.windowStartYear, m.windowEndYear) ++
      nonBlank(s"$path.policyVersion", m.policyVersion) ++
      nonNegative(s"$path.excludedUndatedWorkCount", m.excludedUndatedWorkCount) ++
      check(m.maxTeamWorkIds.nonEmpty, s"$path.maxTeamWorkIds", "must not be empty") ++
      check(
        m.maxTeamWorkIds.size <= ResearcherMetricsV2.MaxListedWorks,
        s"$path.maxTeamWorkIds",
        s"lists ${m.maxTeamWorkIds.size} works; at most ${ResearcherMetricsV2.MaxListedWorks}"
      ) ++
      ids(s"$path.maxTeamWorkIds", StableIds.WorkKinds, m.maxTeamWorkIds) ++
      sortedDistinct(s"$path.maxTeamWorkIds", m.maxTeamWorkIds) ++
      optUri(s"$path.maxTeamWorksRef", m.maxTeamWorksRef) ++
      check(
        m.maxTeamWorkIdsComplete || m.maxTeamWorksRef.isDefined,
        s"$path.maxTeamWorksRef",
        "is required when maxTeamWorkIdsComplete is false"
      ) ++
      nonNegative(s"$path.ambiguousCoauthorLinks", m.ambiguousCoauthorLinks)
  }

  /**
   * The D6-2 counted diagnostic `W_r - ambiguousCoauthorLinks <= T_r`: true when it holds. Not a
   * validation rule (a run never fails on it); a breach is counted and reported, with an
   * `IntegrityViolation` of code `WEIGHTED_DEGREE_EXCEEDS_POSITIONAL`.
   */
  def positionalBoundHolds(m: ResearcherMetricsV2): Boolean =
    m.weightedDegree - m.ambiguousCoauthorLinks.toDouble <= m.totalCoauthorOccurrences.toDouble ||
      close(
        m.weightedDegree - m.ambiguousCoauthorLinks.toDouble,
        m.totalCoauthorOccurrences.toDouble
      )

  // ---------------------------------------------------------------------------------------------
  // Graph analytics records (section 5.15).
  // ---------------------------------------------------------------------------------------------

  given Validator[ComponentMembership] = (c, path) =>
    graphCommon(path, c.schemaVersion, c.policyVersion, c.provenance) ++
      researcher(s"$path.researcherId", c.researcherId) ++
      windowLabel(s"$path.windowLabel", c.windowLabel) ++
      researcher(s"$path.componentId", c.componentId) ++
      check(
        IdEncoding.compareUtf8(c.componentId, c.researcherId) <= 0,
        s"$path.componentId",
        "must be the smallest member researcher ID (byte-wise), so not above researcherId"
      ) ++
      check(c.componentSize >= 1, s"$path.componentSize", "must be at least 1") ++
      check(
        c.componentSize != 1 || c.componentId == c.researcherId,
        s"$path.componentId",
        "a singleton component is named by its only member"
      )

  given Validator[ComponentSummary] = (s, path) => {
    val n = s.researchers
    graphCommon(path, s.schemaVersion, s.policyVersion, s.provenance) ++
      windowLabel(s"$path.windowLabel", s.windowLabel) ++
      nonNegative(s"$path.researchers", n) ++
      nonNegative(s"$path.components", s.components) ++
      nonNegative(s"$path.largestComponentSize", s.largestComponentSize) ++
      nonNegative(s"$path.singletons", s.singletons) ++
      check(s.components <= n, s"$path.components", "must not exceed researchers") ++
      check(
        (n == 0) == (s.components == 0),
        s"$path.components",
        "is 0 exactly when researchers is 0"
      ) ++
      check(
        s.largestComponentSize <= n && (n == 0 || s.largestComponentSize >= 1),
        s"$path.largestComponentSize",
        "must lie in 1..researchers (0 when there are no researchers)"
      ) ++
      check(s.singletons <= s.components, s"$path.singletons", "must not exceed components") ++
      nonNegativeFinite(s"$path.largestComponentFraction", s.largestComponentFraction) ++
      check(
        close(
          s.largestComponentFraction,
          if (n == 0) 0.0 else s.largestComponentSize.toDouble / n.toDouble
        ),
        s"$path.largestComponentFraction",
        "must equal largestComponentSize / researchers (0 when there are no researchers)"
      )
  }

  given Validator[CommunityMembership] = (c, path) =>
    graphCommon(path, c.schemaVersion, c.policyVersion, c.provenance) ++
      researcher(s"$path.researcherId", c.researcherId) ++
      windowLabel(s"$path.windowLabel", c.windowLabel) ++
      researcher(s"$path.communityId", c.communityId) ++
      check(
        IdEncoding.compareUtf8(c.communityId, c.researcherId) <= 0,
        s"$path.communityId",
        "must be the smallest member researcher ID of the community (byte-wise), so not above " +
          "researcherId"
      ) ++
      check(c.communitySize >= 1, s"$path.communitySize", "must be at least 1") ++
      check(
        c.communitySize != 1 || c.communityId == c.researcherId,
        s"$path.communityId",
        "a community of one is labelled by its only member"
      ) ++
      token(s"$path.algorithm", c.algorithm) ++
      nonNegative(s"$path.iterations", c.iterations.toLong)

  given Validator[CrossCommunityEdge] = (e, path) =>
    graphCommon(path, e.schemaVersion, e.policyVersion, e.provenance) ++
      windowLabel(s"$path.windowLabel", e.windowLabel) ++
      researcher(s"$path.communityA", e.communityA) ++
      researcher(s"$path.communityB", e.communityB) ++
      Pairs.check(e.communityA, e.communityB).fold(ok)(m => err(s"$path.communityB", m)) ++
      check(e.jointPublicationCount >= 1, s"$path.jointPublicationCount", "must be at least 1")

  private val WholeMeasures: Set[BridgeMeasure] =
    Set(BridgeMeasure.CrossCommunityDegree, BridgeMeasure.CommunitiesConnected)

  given Validator[BridgeMetric] = (b, path) =>
    graphCommon(path, b.schemaVersion, b.policyVersion, b.provenance) ++
      researcher(s"$path.researcherId", b.researcherId) ++
      windowLabel(s"$path.windowLabel", b.windowLabel) ++
      nonNegativeFinite(s"$path.value", b.value) ++
      (if (WholeMeasures.contains(b.measure))
         check(
           b.value.isWhole,
           s"$path.value",
           s"${b.measure.wire} is a count, got ${b.value}"
         )
       else
         check(
           b.value <= 1.0,
           s"$path.value",
           s"a participation coefficient must lie in [0, 1], got ${b.value}"
         )) ++
      mapKeys(s"$path.parameters", b.parameters.keys) ++
      token(s"$path.definitionRef", b.definitionRef)

  given Validator[Coreness] = (c, path) =>
    graphCommon(path, c.schemaVersion, c.policyVersion, c.provenance) ++
      researcher(s"$path.researcherId", c.researcherId) ++
      windowLabel(s"$path.windowLabel", c.windowLabel) ++
      nonNegative(s"$path.coreness", c.coreness.toLong) ++
      token(s"$path.algorithm", c.algorithm)

  private def pathEdgeIds(path: String, xs: Vector[String]): Errors =
    ids(path, Set(IdKind.GraphEdge), xs)

  private def noPath(path: String, e: PathEvidence): Errors =
    check(e.hops.isEmpty, s"$path.hops", s"must be null for ${e.status.wire}") ++
      check(
        e.researcherIds.isEmpty,
        s"$path.researcherIds",
        s"must be empty for ${e.status.wire}"
      ) ++
      check(e.edgeIds.isEmpty, s"$path.edgeIds", s"must be empty for ${e.status.wire}") ++
      check(
        e.shortestPathCount.isEmpty,
        s"$path.shortestPathCount",
        s"must be null for ${e.status.wire}"
      )

  /** The per-status consistency rules of `PathEvidence` (section 5.15). */
  def pathStatusErrors(path: String, e: PathEvidence): Errors = e.status match {
    case PathStatus.Found =>
      val n = e.researcherIds.size - 1
      check(
        e.sourceResearcherId != e.targetResearcherId,
        s"$path.targetResearcherId",
        "FOUND needs two different researchers"
      ) ++
        check(n >= 1, s"$path.researcherIds", "FOUND needs at least two researchers") ++
        check(e.hops.contains(n), s"$path.hops", s"FOUND needs hops = |researcherIds| - 1 ($n)") ++
        check(
          e.researcherIds.headOption.contains(e.sourceResearcherId) &&
            e.researcherIds.lastOption.contains(e.targetResearcherId),
          s"$path.researcherIds",
          "FOUND path must start at the source and end at the target"
        ) ++
        distinct(s"$path.researcherIds", e.researcherIds) ++
        check(
          n <= e.maxHops,
          s"$path.hops",
          s"FOUND path of $n hops exceeds maxHops ${e.maxHops}"
        ) ++
        check(
          e.edgeIds.size == math.max(n, 0),
          s"$path.edgeIds",
          s"FOUND needs one edge ID per hop ($n), got ${e.edgeIds.size}"
        ) ++
        pathEdgeIds(s"$path.edgeIds", e.edgeIds) ++
        e.shortestPathCount.fold(ok)(c =>
          check(c >= 1, s"$path.shortestPathCount", "must be at least 1 for FOUND")
        )
    case PathStatus.SameResearcher =>
      check(
        e.sourceResearcherId == e.targetResearcherId,
        s"$path.targetResearcherId",
        "SAME_RESEARCHER needs source = target"
      ) ++
        check(e.hops.contains(0), s"$path.hops", "SAME_RESEARCHER needs hops = 0") ++
        check(
          e.researcherIds == Vector(e.sourceResearcherId),
          s"$path.researcherIds",
          "SAME_RESEARCHER lists exactly the one researcher"
        ) ++
        check(e.edgeIds.isEmpty, s"$path.edgeIds", "SAME_RESEARCHER has no edge") ++
        e.shortestPathCount.fold(ok)(c =>
          check(c == 1, s"$path.shortestPathCount", "must be 1 for SAME_RESEARCHER")
        )
    case PathStatus.NoPathDifferentComponent | PathStatus.NotFoundWithinH =>
      check(
        e.sourceResearcherId != e.targetResearcherId,
        s"$path.targetResearcherId",
        s"${e.status.wire} needs two different researchers"
      ) ++ noPath(path, e)
    case PathStatus.UnknownResearcher => noPath(path, e)
  }

  given Validator[PathEvidence] = (e, path) =>
    graphCommon(path, e.schemaVersion, e.policyVersion, e.provenance) ++
      windowLabel(s"$path.windowLabel", e.windowLabel) ++
      researcher(s"$path.sourceResearcherId", e.sourceResearcherId) ++
      researcher(s"$path.targetResearcherId", e.targetResearcherId) ++
      ids(s"$path.researcherIds", StableIds.ResearcherKinds, e.researcherIds) ++
      check(e.maxHops >= 1, s"$path.maxHops", "must be at least 1") ++
      token(s"$path.tieBreak", e.tieBreak) ++
      pathStatusErrors(path, e) ++
      (TimeWindow.parse(e.windowLabel) match {
        case Right(w) =>
          recomputed(
            s"$path.pathId",
            e.pathId,
            StableIds.pathEvidence(
              w.startYear,
              w.endYear,
              e.policyVersion,
              e.maxHops,
              e.sourceResearcherId,
              e.targetResearcherId,
              e.status,
              e.researcherIds
            )
          )
        case Left(_) => ok
      })

  given Validator[PathLengthEstimate] = (e, path) => {
    val total = e.hopHistogram.map(_.pairs).sum
    graphCommon(path, e.schemaVersion, e.policyVersion, e.provenance) ++
      windowLabel(s"$path.windowLabel", e.windowLabel) ++
      researcher(s"$path.componentId", e.componentId) ++
      check(e.componentSize >= 1, s"$path.componentSize", "must be at least 1") ++
      check(
        e.sampledSources >= 0 && e.sampledSources <= e.componentSize,
        s"$path.sampledSources",
        "must lie in 0..componentSize"
      ) ++
      check(e.maxHops >= 1, s"$path.maxHops", "must be at least 1") ++
      e.hopHistogram.zipWithIndex.flatMap { (h, i) =>
        check(
          h.hops >= 1 && h.hops <= e.maxHops,
          s"$path.hopHistogram[$i].hops",
          s"must lie in 1..maxHops (${e.maxHops})"
        ) ++ check(h.pairs >= 1, s"$path.hopHistogram[$i].pairs", "must be at least 1")
      } ++
      e.hopHistogram.zip(e.hopHistogram.drop(1)).zipWithIndex.flatMap { case ((a, b), i) =>
        check(a.hops < b.hops, s"$path.hopHistogram[${i + 1}]", "must be sorted by hops, distinct")
      } ++
      e.averagePathLength.fold(ok)(nonNegativeFinite(s"$path.averagePathLength", _)) ++
      e.effectiveDiameter90.fold(ok)(d =>
        nonNegativeFinite(s"$path.effectiveDiameter90", d) ++
          check(d <= e.maxHops.toDouble, s"$path.effectiveDiameter90", "must not exceed maxHops")
      ) ++
      (if (e.hopHistogram.isEmpty)
         check(
           e.averagePathLength.isEmpty && e.effectiveDiameter90.isEmpty,
           s"$path.averagePathLength",
           "must be null when the histogram is empty"
         )
       else {
         val mean = e.hopHistogram.map(h => h.hops.toDouble * h.pairs).sum / total.toDouble
         check(
           e.averagePathLength.exists(close(_, mean)),
           s"$path.averagePathLength",
           s"must equal the histogram mean ($mean)"
         )
       })
  }

  /** Measures that a temporal change may compare (pair and label measures are excluded, D6-4). */
  val TemporalMetrics: Set[CollaborationMetric] = Set(
    CollaborationMetric.PublicationCount,
    CollaborationMetric.DistinctCoauthorCount,
    CollaborationMetric.TotalCoauthorOccurrences,
    CollaborationMetric.AverageCoauthorsPerPaper,
    CollaborationMetric.MaximumCoauthorsOnOnePaper,
    CollaborationMetric.WeightedDegree,
    CollaborationMetric.BridgeScore,
    CollaborationMetric.Coreness
  )

  given Validator[TemporalChange] = (c, path) =>
    graphCommon(path, c.schemaVersion, c.policyVersion, c.provenance) ++
      researcher(s"$path.researcherId", c.researcherId) ++
      windowLabel(s"$path.fromWindow", c.fromWindow) ++
      windowLabel(s"$path.toWindow", c.toWindow) ++
      check(c.fromWindow != c.toWindow, s"$path.toWindow", "must differ from fromWindow") ++
      check(
        TemporalMetrics.contains(c.metric),
        s"$path.metric",
        s"${c.metric.wire} is not compared across windows (IDs and pair measures are not)"
      ) ++
      c.fromValue.fold(ok)(finite(s"$path.fromValue", _)) ++
      c.toValue.fold(ok)(finite(s"$path.toValue", _)) ++
      ((c.fromValue, c.toValue) match {
        case (Some(f), Some(t)) =>
          check(c.delta.exists(close(_, t - f)), s"$path.delta", s"must equal toValue - fromValue")
        case _ => check(c.delta.isEmpty, s"$path.delta", "must be null unless both values are set")
      }) ++
      nonBlank(s"$path.comparabilityNote", c.comparabilityNote)

  /**
   * One side of a `TemporalMembershipChange` (section 5.15): finite, a whole number, at least 1 for
   * the size measures (`COMPONENT_SIZE`, `COMMUNITY_SIZE`, and the community sizes of
   * `COMMUNITY_MEMBERSHIP_JACCARD`) and at least 0 for `COMMUNITIES_CONNECTED`.
   */
  private def membershipValue(
      path: String,
      m: TemporalMembershipMeasure,
      v: Double
  ): Errors =
    if (!v.isFinite) err(path, s"must be finite, got $v")
    else {
      val min = if (m == TemporalMembershipMeasure.CommunitiesConnected) 0 else 1
      check(v.isWhole, path, s"${m.wire} is a count, got $v") ++
        check(v >= min, path, s"${m.wire} must be at least $min when set, got $v")
    }

  /**
   * Rules of `TemporalMembershipChange` (section 5.15; DR6-1 option A). The measure is known by
   * construction: an unknown wire value is rejected on read by the enum codec.
   */
  given Validator[TemporalMembershipChange] = (c, path) => {
    val jaccard = c.measure == TemporalMembershipMeasure.CommunityMembershipJaccard
    graphCommon(path, c.schemaVersion, c.policyVersion, c.provenance) ++
      researcher(s"$path.researcherId", c.researcherId) ++
      windowLabel(s"$path.fromWindow", c.fromWindow) ++
      windowLabel(s"$path.toWindow", c.toWindow) ++
      check(c.fromWindow != c.toWindow, s"$path.toWindow", "must differ from fromWindow") ++
      check(
        c.fromValue.isDefined || c.toValue.isDefined,
        s"$path.fromValue",
        "fromValue and toValue must not both be null (the researcher is in at least one window)"
      ) ++
      c.fromValue.fold(ok)(membershipValue(s"$path.fromValue", c.measure, _)) ++
      c.toValue.fold(ok)(membershipValue(s"$path.toValue", c.measure, _)) ++
      ((c.fromValue, c.toValue) match {
        case (Some(f), Some(t)) =>
          check(c.delta.exists(close(_, t - f)), s"$path.delta", "must equal toValue - fromValue")
        case _ => check(c.delta.isEmpty, s"$path.delta", "must be null unless both values are set")
      }) ++
      (if (!jaccard)
         check(
           c.overlap.isEmpty,
           s"$path.overlap",
           s"must be null for ${c.measure.wire} (only COMMUNITY_MEMBERSHIP_JACCARD has an overlap)"
         )
       else
         ((c.fromValue, c.toValue, c.overlap) match {
           case (Some(_), Some(_), None) =>
             err(s"$path.overlap", "must be set when the researcher is present in both windows")
           case (Some(a), Some(b), Some(o)) =>
             if (!o.isFinite || o < 0.0 || o > 1.0)
               err(s"$path.overlap", s"must lie in [0, 1], got $o")
             else if (!(a.isFinite && a.isWhole && a >= 1.0 && b.isFinite && b.isWhole && b >= 1.0))
               ok // the sizes are reported by their own rule
             else {
               // The researcher is in both sets: 1 <= |A ∩ B| <= min, max <= |A ∪ B| <= a + b - 1.
               val lo = 1.0 / (a + b - 1.0)
               val hi = math.min(a, b) / math.max(a, b)
               check(
                 (o >= lo || close(o, lo)) && (o <= hi || close(o, hi)),
                 s"$path.overlap",
                 s"$o is impossible for community sizes $a and $b that share the researcher " +
                   s"(must lie in [$lo, $hi])"
               )
             }
           case (_, _, Some(_)) =>
             err(s"$path.overlap", "must be null unless the researcher is present in both windows")
           case _ => ok
         })) ++
      nonBlank(s"$path.comparabilityNote", c.comparabilityNote)
  }

  given Validator[SemanticSummary] = (s, path) =>
    graphCommon(path, s.schemaVersion, s.policyVersion, s.provenance) ++
      windowLabel(s"$path.windowLabel", s.windowLabel) ++
      idAny(s"$path.subjectId", StableIds.summarySubjectKinds(s.subjectType), s.subjectId) ++
      nonBlank(s"$path.text", s.text) ++
      optUri(s"$path.textRef", s.textRef) ++
      check(s.evidenceIds.nonEmpty, s"$path.evidenceIds", "must not be empty") ++
      s.evidenceIds.zipWithIndex.flatMap((x, i) =>
        check(
          StableIds.kindOf(x).isDefined,
          s"$path.evidenceIds[$i]",
          s"'$x' is not a ScholarChain stable ID"
        )
      ) ++
      sortedDistinct(s"$path.evidenceIds", s.evidenceIds) ++
      mapKeys(s"$path.metricsUsed", s.metricsUsed.keys) ++
      token(s"$path.templateVersion", s.templateVersion) ++
      (TimeWindow.parse(s.windowLabel) match {
        case Right(w) =>
          recomputed(
            s"$path.summaryId",
            s.summaryId,
            StableIds.semanticSummary(
              s.subjectType,
              s.subjectId,
              w.startYear,
              w.endYear,
              s.templateVersion,
              IdEncoding.textHash(s.text),
              s.evidenceIds
            )
          )
        case Left(_) => ok
      })

  private val CodePattern = "^[A-Z][A-Z0-9_]*$".r

  given Validator[IntegrityViolation] = (v, path) =>
    graphCommon(path, v.schemaVersion, v.policyVersion, v.provenance) ++
      check(
        CodePattern.matches(v.code),
        s"$path.code",
        s"must match [A-Z][A-Z0-9_]*, got '${v.code}'"
      ) ++
      windowOrAll(s"$path.windowLabel", v.windowLabel) ++
      check(v.entityIds.nonEmpty, s"$path.entityIds", "must not be empty") ++
      v.entityIds.zipWithIndex.flatMap((x, i) =>
        check(
          StableIds.kindOf(x).isDefined,
          s"$path.entityIds[$i]",
          s"'$x' is not a ScholarChain stable ID"
        )
      ) ++
      sortedDistinct(s"$path.entityIds", v.entityIds) ++
      nonBlank(s"$path.detail", v.detail) ++
      (if (v.code == IntegrityViolation.DuplicateSlotSplitIdentity) duplicateSlotErrors(path, v)
       else ok)

  /** A `sw1:` source work ID token inside free text (not part of a longer word or hex run). */
  private val SourceWorkToken = "(?<![0-9A-Za-z])sw1:[0-9a-f]{64}(?![0-9A-Za-z])".r

  /**
   * Extra rules of a `DUPLICATE_SLOT_SPLIT_IDENTITY` violation (section 5.15, D6-3): `entityIds`
   * hold only the researcher IDs and the author mention IDs (`am1:`) involved, at least two of
   * each, and `detail` contains at least one `sw1:` token (`sw1:` followed by 64 lowercase hex
   * characters, a syntactically valid source work ID) and the substring `authorCount`. The check is
   * textual: it does not verify that the `sw1:` IDs are the records holding the slot, nor that
   * every such record or count is named.
   */
  private def duplicateSlotErrors(path: String, v: IntegrityViolation): Errors = {
    val kinds = v.entityIds.map(StableIds.kindOf)
    val researchers = kinds.count(_.exists(StableIds.ResearcherKinds.contains))
    val mentions = kinds.count(_.contains(IdKind.AuthorMention))
    check(
      researchers + mentions == v.entityIds.size && researchers >= 2 && mentions >= 2,
      s"$path.entityIds",
      "DUPLICATE_SLOT_SPLIT_IDENTITY lists only researcher IDs and author mention IDs, " +
        s"at least two of each (got $researchers researcher and $mentions mention IDs " +
        s"of ${v.entityIds.size})"
    ) ++
      check(
        SourceWorkToken
          .findAllIn(v.detail)
          .exists(t => StableIds.kindOf(t).contains(IdKind.SourceWork)),
        s"$path.detail",
        "DUPLICATE_SLOT_SPLIT_IDENTITY detail must contain at least one sw1: source work ID"
      ) ++
      check(
        v.detail.contains("authorCount"),
        s"$path.detail",
        "DUPLICATE_SLOT_SPLIT_IDENTITY detail names the source records and their authorCount"
      )
  }

  given Validator[LoadManifest] = (m, path) =>
    graphCommon(path, m.schemaVersion, m.policyVersion, m.provenance) ++
      token(s"$path.format", m.format) ++
      id(s"$path.runId", IdKind.Run, m.runId) ++
      check(m.runId == m.provenance.runId, s"$path.runId", "must equal provenance.runId") ++
      check(m.files.nonEmpty, s"$path.files", "must not be empty") ++
      m.files.zipWithIndex.flatMap { (f, i) =>
        absoluteUri(s"$path.files[$i].path", f.path) ++
          check(
            IdEncoding.isSha256Hex(f.sha256),
            s"$path.files[$i].sha256",
            "must be 64 lowercase hex characters"
          ) ++
          nonNegative(s"$path.files[$i].bytes", f.bytes) ++
          nonNegative(s"$path.files[$i].records", f.records)
      } ++
      sortedDistinct(s"$path.files", m.files.map(_.path)) ++
      mapKeys(s"$path.schemaVersions", m.schemaVersions.keys) ++
      m.schemaVersions.toVector
        .sortBy(_._1)
        .flatMap((k, v) => check(v >= 1, s"$path.schemaVersions.$k", s"must be at least 1, got $v"))

  /**
   * Phase 6 checks of a `COAUTHORED_WITH` graph edge beyond the v1 GraphEdge rules (section 5.16):
   * `windowLabel` is a window label and `ambiguousWorkCount` an integer in
   * `0..jointPublicationCount`. Other edge types give no error. The v1 validator is unchanged.
   */
  def coauthoredWithPhase6Errors(e: GraphEdge, path: String = "$"): Errors =
    if (e.edgeType != GraphEdgeType.CoauthoredWith) ok
    else {
      val p = s"$path.properties"
      val count = e.properties.get("jointPublicationCount").flatMap(_.toLongOption)
      (e.properties.get("windowLabel") match {
        case None => err(p, "COAUTHORED_WITH requires windowLabel")
        case Some(l) => windowLabel(s"$p.windowLabel", l)
      }) ++
        (e.properties.get("ambiguousWorkCount").map(_.toLongOption) match {
          case None => err(p, "COAUTHORED_WITH requires ambiguousWorkCount")
          case Some(None) => err(s"$p.ambiguousWorkCount", "must be an integer")
          case Some(Some(a)) =>
            check(
              a >= 0 && count.forall(a <= _),
              s"$p.ambiguousWorkCount",
              "must lie in 0..jointPublicationCount"
            )
        })
    }

  /**
   * The section 6.5 discovery checks that core can decide from records alone, as messages (empty =
   * pass): the entity-resolution manifest has stage `entity-resolution`, records `hadoopRunId` in
   * `parentRunIds`, carries every expected policy version with the expected value, and its run ID
   * equals the marker's; the marker validates. `_SUCCESS` and the listing check
   * ([[scholarchain.core.layout.RunCompletion.verify]]) need the file system and stay with the
   * caller. Any message stops the run before any output is written.
   */
  def discoveryErrors(
      erManifest: RunManifest,
      erRunId: String,
      hadoopRunId: String,
      expectedPolicyVersions: Map[String, String],
      marker: RunComplete
  ): Vector[String] = {
    val b = Vector.newBuilder[String]
    if (!RunIds.isValid(erRunId)) b += s"entity-resolution run ID '$erRunId' is not a run1: ID"
    if (!RunIds.isValid(hadoopRunId)) b += s"Hadoop run ID '$hadoopRunId' is not a run1: ID"
    if (erManifest.runId != erRunId)
      b += s"run manifest runId '${erManifest.runId}' is not the given run '$erRunId'"
    if (erManifest.stage != ResolutionStage)
      b += s"run manifest stage '${erManifest.stage}' is not '$ResolutionStage'"
    if (!erManifest.parentRunIds.contains(hadoopRunId))
      b += s"run manifest parentRunIds does not record the Hadoop run '$hadoopRunId'"
    expectedPolicyVersions.toVector.sortBy(_._1).foreach { (k, v) =>
      erManifest.policyVersions.get(k) match {
        case None => b += s"run manifest has no policy version '$k' (expected '$v')"
        case Some(x) if x != v => b += s"policy version '$k' is '$x', expected '$v'"
        case _ => ()
      }
    }
    RunCompletion.errors(marker).foreach((p, m) => b += s"marker $p: $m")
    if (marker.runId != erRunId)
      b += s"marker runId '${marker.runId}' is not the given run '$erRunId'"
    b.result()
  }

  /** The `stage` of an entity-resolution run manifest (ER.md section 11.2). */
  val ResolutionStage: String = "entity-resolution"
}
