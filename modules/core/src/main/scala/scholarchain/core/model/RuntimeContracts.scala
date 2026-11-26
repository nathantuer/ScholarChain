package scholarchain.core.model

import java.math.{BigDecimal as JBigDecimal, RoundingMode}

import upickle.default.ReadWriter

/*
 * Phase 9 runtime contracts (work order D9-1; CONTRACTS.md section 5.17). Shared by storage, rag,
 * the cross-module tests and (Phase 10) services. Rag-internal types do not live here.
 *
 * No new stable-ID formula is introduced: claims, answers, plans, bundles and evidence keep their
 * existing IDs, and the audit record is keyed by the existing query and answer IDs.
 */

/**
 * The kind of identifier or text an assertion slot holds (CONTRACTS.md section 5.17). Community and
 * component IDs are researcher IDs (the smallest member, section 5.15); the predicate gives them
 * their meaning.
 */
enum AssertionRole(val wire: String) {
  case Researcher extends AssertionRole("RESEARCHER")
  case Work extends AssertionRole("WORK")
  case ResearcherOrWork extends AssertionRole("RESEARCHER_OR_WORK")
  case Community extends AssertionRole("COMMUNITY")
  case Component extends AssertionRole("COMPONENT")
  case Topic extends AssertionRole("TOPIC")
  case Institution extends AssertionRole("INSTITUTION")

  /** A venue (`vn1:`, `vnf1:`); appended by D9-2 for `WORK_VENUE`. */
  case Venue extends AssertionRole("VENUE")
}

/** The canonical string format of an assertion value (CONTRACTS.md section 5.17). */
enum ClaimValueFormat(val wire: String) {

  /** A non-negative decimal integer without sign or leading zeros (`0`, `17`). */
  case Integer extends ClaimValueFormat("INTEGER")

  /** A non-negative decimal with exactly [[ClaimValues.DecimalScale]] fraction digits. */
  case Decimal extends ClaimValueFormat("DECIMAL")

  /** A four-digit year, 1000..9999. */
  case Year extends ClaimValueFormat("YEAR")

  /** A ScholarChain stable ID of the predicate's value role. */
  case Id extends ClaimValueFormat("ID")

  /** Text: NFC, non-blank, no surrounding whitespace, no control characters, bounded length. */
  case Text extends ClaimValueFormat("TEXT")
}

/** What the `measure` field of an assertion must hold for a predicate. */
enum MeasureRule {

  /** `measure` must be null. */
  case Absent

  /** `measure` is a [[BridgeMeasure]] wire value. */
  case Bridge

  /**
   * `measure` is the wire value of a rankable [[CollaborationMetric]]
   * ([[Rankings.RankableMetrics]], the ranking key). A [[BridgeMeasure]] is never a ranking key:
   * the bridge ranking is named `BRIDGE_SCORE` only, and its measure is carried by the ranking
   * (D9-2, review R-C9 M2).
   */
  case RankingKey
}

/**
 * The relationship a typed claim assertion states (CONTRACTS.md section 5.17). Each predicate fixes
 * the role of its subject, whether it has an object (and its role), the value format (and the
 * value's role for `ID` values), whether it is windowed (then `windowLabel` and `metricScope` are
 * required), the `measure` rule, and the least integer value.
 *
 * Author versus coauthor quantities are distinct predicates: `MAXIMUM_COAUTHORS_ON_ONE_PAPER` is
 * M_r (coauthors = authors on the work minus one); `WORK_AUTHOR_COUNT` is the total number of
 * authors of one work.
 */
enum ClaimPredicate(
    val wire: String,
    val subject: AssertionRole,
    val objectRole: Option[AssertionRole],
    val valueFormat: ClaimValueFormat,
    val valueRole: Option[AssertionRole],
    val windowed: Boolean,
    val measureRule: MeasureRule,
    val minValue: Long
) {

  /** P_r: publications of the researcher in the window. */
  case PublicationCount
      extends ClaimPredicate(
        "PUBLICATION_COUNT",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        0
      )

  /** C_r: distinct coauthors of the researcher in the window. */
  case DistinctCoauthorCount
      extends ClaimPredicate(
        "DISTINCT_COAUTHOR_COUNT",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        0
      )

  /** T_r: sum over the researcher's works of (authors - 1). */
  case TotalCoauthorOccurrences
      extends ClaimPredicate(
        "TOTAL_COAUTHOR_OCCURRENCES",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        0
      )

  /** A_r = T_r / P_r, rendered as a `DECIMAL`. */
  case AverageCoauthorsPerPaper
      extends ClaimPredicate(
        "AVERAGE_COAUTHORS_PER_PAPER",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Decimal,
        None,
        true,
        MeasureRule.Absent,
        0
      )

  /** M_r: the most coauthors on one work (authors minus one), never the author count. */
  case MaximumCoauthorsOnOnePaper
      extends ClaimPredicate(
        "MAXIMUM_COAUTHORS_ON_ONE_PAPER",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        0
      )

  /** One work (value) that attains M_r for the researcher (subject); one assertion per work. */
  case MaximumTeamWork
      extends ClaimPredicate(
        "MAXIMUM_TEAM_WORK",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Id,
        Some(AssertionRole.Work),
        true,
        MeasureRule.Absent,
        0
      )

  /** The total number of authors (author positions) of one work: a different quantity than M_r. */
  case WorkAuthorCount
      extends ClaimPredicate(
        "WORK_AUTHOR_COUNT",
        AssertionRole.Work,
        None,
        ClaimValueFormat.Integer,
        None,
        false,
        MeasureRule.Absent,
        1
      )

  /** W_r: sum of joint-publication counts over the researcher's coauthor edges (whole number). */
  case WeightedDegree
      extends ClaimPredicate(
        "WEIGHTED_DEGREE",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        0
      )

  /** The connected component (value) of the researcher (subject). */
  case ComponentMembership
      extends ClaimPredicate(
        "COMPONENT_MEMBERSHIP",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Id,
        Some(AssertionRole.Component),
        true,
        MeasureRule.Absent,
        0
      )

  /** The number of researchers in a component (subject). */
  case ComponentSize
      extends ClaimPredicate(
        "COMPONENT_SIZE",
        AssertionRole.Component,
        None,
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        1
      )

  /** The community (value) of the researcher (subject). */
  case CommunityMembership
      extends ClaimPredicate(
        "COMMUNITY_MEMBERSHIP",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Id,
        Some(AssertionRole.Community),
        true,
        MeasureRule.Absent,
        0
      )

  /** The number of researchers in a community (subject). */
  case CommunitySize
      extends ClaimPredicate(
        "COMMUNITY_SIZE",
        AssertionRole.Community,
        None,
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        1
      )

  /** A bridge score of the researcher; `measure` names the [[BridgeMeasure]]. */
  case BridgeScore
      extends ClaimPredicate(
        "BRIDGE_SCORE",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Decimal,
        None,
        true,
        MeasureRule.Bridge,
        0
      )

  /** The k-core number of the researcher. */
  case Coreness
      extends ClaimPredicate(
        "CORENESS",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        0
      )

  /**
   * Direct collaboration: the joint-publication count (value) of the pair subject and object, in
   * canonical pair order (subject < object, CONTRACTS.md section 4; never swapped).
   */
  case DirectCollaboration
      extends ClaimPredicate(
        "DIRECT_COLLABORATION",
        AssertionRole.Researcher,
        Some(AssertionRole.Researcher),
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        0
      )

  /**
   * The shortest-path hop count (value) from the subject to the object researcher. Canonical
   * direction (D9-2, m2): subject = the first and object = the last researcher of the `graphPath`
   * of the one cited `GRAPH_PATH` item, and value = its length minus one. Never pair-canonicalized.
   */
  case PathLength
      extends ClaimPredicate(
        "PATH_LENGTH",
        AssertionRole.Researcher,
        Some(AssertionRole.Researcher),
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        1
      )

  /**
   * Subject and object are adjacent on a path; value is the 1-based hop index `i`, in path order
   * (D9-2, m2): subject = `graphPath(i - 1)` and object = `graphPath(i)` of the one cited
   * `GRAPH_PATH` item (source to target). Never pair-canonicalized.
   */
  case PathHop
      extends ClaimPredicate(
        "PATH_HOP",
        AssertionRole.Researcher,
        Some(AssertionRole.Researcher),
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        1
      )

  /**
   * The competition rank (value) of the researcher in one exact ranking (D9-2, review R-C9 M2): 1 +
   * the number of researchers whose canonical value is strictly greater, so tied researchers share
   * a rank and the next rank skips (1, 1, 3). Never the position. The ranking is identified by
   * `measure` (a rankable `CollaborationMetric`, [[Rankings.RankableMetrics]]), `windowLabel`,
   * `metricScope` (`WHOLE_WINDOW`) and the eligibility filter (at most one), which must equal those
   * of the one cited `RANKING` item ([[RankingRecord]]); only a complete ranking supports
   * `VERIFIED`.
   */
  case RankPosition
      extends ClaimPredicate(
        "RANK_POSITION",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.RankingKey,
        1
      )

  /** The user's mention (value, `TEXT`) resolves to the researcher (subject). */
  case IdentityResolution
      extends ClaimPredicate(
        "IDENTITY_RESOLUTION",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Text,
        None,
        false,
        MeasureRule.Absent,
        0
      )

  /** The title (value, `TEXT`) of the work (subject). */
  case WorkTitle
      extends ClaimPredicate(
        "WORK_TITLE",
        AssertionRole.Work,
        None,
        ClaimValueFormat.Text,
        None,
        false,
        MeasureRule.Absent,
        0
      )

  /** The publication year (value) of the work (subject). */
  case WorkYear
      extends ClaimPredicate(
        "WORK_YEAR",
        AssertionRole.Work,
        None,
        ClaimValueFormat.Year,
        None,
        false,
        MeasureRule.Absent,
        0
      )

  /** A topic (value) of the researcher or work (subject). */
  case TopicOf
      extends ClaimPredicate(
        "TOPIC",
        AssertionRole.ResearcherOrWork,
        None,
        ClaimValueFormat.Id,
        Some(AssertionRole.Topic),
        false,
        MeasureRule.Absent,
        0
      )

  /** An institution (value) of the researcher (subject). */
  case InstitutionOf
      extends ClaimPredicate(
        "INSTITUTION",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Id,
        Some(AssertionRole.Institution),
        false,
        MeasureRule.Absent,
        0
      )

  // D9-2 (review R-C9 m1): appended after the D9-1 predicates.

  /** The researcher (subject) is an author of the work (value). */
  case AuthoredWork
      extends ClaimPredicate(
        "AUTHORED_WORK",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Id,
        Some(AssertionRole.Work),
        false,
        MeasureRule.Absent,
        0
      )

  /** The venue (value) of the work (subject). */
  case WorkVenue
      extends ClaimPredicate(
        "WORK_VENUE",
        AssertionRole.Work,
        None,
        ClaimValueFormat.Id,
        Some(AssertionRole.Venue),
        false,
        MeasureRule.Absent,
        0
      )

  /**
   * The joint-publication count (value, at least 1) between two communities (subject and object) in
   * the window: a `CrossCommunityEdge` (section 5.15), in canonical pair order (subject < object).
   */
  case CrossCommunityEdge
      extends ClaimPredicate(
        "CROSS_COMMUNITY_EDGE",
        AssertionRole.Community,
        Some(AssertionRole.Community),
        ClaimValueFormat.Integer,
        None,
        true,
        MeasureRule.Absent,
        1
      )

  /**
   * A work (value) both researchers (subject and object) authored: a supporting work of their
   * collaboration or of one path hop between them. The pair is undirected, so subject < object in
   * canonical pair order (section 4), also for a path hop.
   */
  case SupportingWork
      extends ClaimPredicate(
        "SUPPORTING_WORK",
        AssertionRole.Researcher,
        Some(AssertionRole.Researcher),
        ClaimValueFormat.Id,
        Some(AssertionRole.Work),
        false,
        MeasureRule.Absent,
        0
      )

  /**
   * The confidence (value, `DECIMAL` in 0.0000..1.0000) of the cited entity-resolution match
   * decision that links a source record to the researcher (subject).
   */
  case IdentityMatchConfidence
      extends ClaimPredicate(
        "IDENTITY_MATCH_CONFIDENCE",
        AssertionRole.Researcher,
        None,
        ClaimValueFormat.Decimal,
        None,
        false,
        MeasureRule.Absent,
        0
      )

  /**
   * True for predicates whose subject and object form an undirected pair, stored in canonical pair
   * order (section 4; never swapped).
   */
  def canonicalPair: Boolean =
    this == ClaimPredicate.DirectCollaboration || this == ClaimPredicate.CrossCommunityEdge ||
      this == ClaimPredicate.SupportingWork

  /** The largest `DECIMAL` value, when the predicate bounds it. */
  def maxDecimal: Option[BigDecimal] =
    if (this == ClaimPredicate.IdentityMatchConfidence) Some(BigDecimal(1)) else None

  /**
   * The evidence types that can verify this predicate (D9-2, review R-C9 M3(b); CONTRACTS.md
   * section 5.17). A `VERIFIED` assertion cites at least one `DETERMINISTIC` item of one of these
   * types. Every type listed is deterministic.
   */
  def supportingEvidence: Set[EvidenceType] = {
    import EvidenceType as T
    this match {
      case PublicationCount | DistinctCoauthorCount | TotalCoauthorOccurrences |
          AverageCoauthorsPerPaper | MaximumCoauthorsOnOnePaper | MaximumTeamWork | WeightedDegree |
          ComponentMembership | ComponentSize | BridgeScore | Coreness =>
        Set(T.Metric)
      case CommunityMembership | CommunitySize | CrossCommunityEdge => Set(T.Community)
      case WorkAuthorCount => Set(T.WorkMetadata, T.Authorship)
      case DirectCollaboration => Set(T.CoauthorEdge)
      case PathLength | PathHop => Set(T.GraphPath)
      case RankPosition => Set(T.Ranking)
      case IdentityResolution => Set(T.MatchDecision, T.Authorship)
      case IdentityMatchConfidence => Set(T.MatchDecision)
      case WorkTitle | WorkYear | WorkVenue => Set(T.WorkMetadata)
      case TopicOf => Set(T.TopicAssignment)
      case InstitutionOf => Set(T.Affiliation)
      case AuthoredWork => Set(T.Authorship)
      case SupportingWork => Set(T.CoauthorEdge, T.Authorship)
    }
  }
}

object ClaimPredicate {
  def fromWire(s: String): Option[ClaimPredicate] = values.find(_.wire == s)
  given ReadWriter[ClaimPredicate] = WireEnum.codec("ClaimPredicate", values.toSeq, _.wire)
}

/**
 * Scope of a windowed metric (human decision S3). Phase 6 computes only `WHOLE_WINDOW` metrics, so
 * `FILTER_RESTRICTED` is rejected by validation until a contract change lifts it (limitation L9-1).
 * A topic, venue or institution filter that selected the subject is an [[EligibilityFilter]], never
 * a metric scope.
 */
enum MetricScope(val wire: String, val computed: Boolean) {

  /** The metric counts every work of the subject in the window. */
  case WholeWindow extends MetricScope("WHOLE_WINDOW", true)

  /** The metric counts only works that pass a filter. Not computed (S3, L9-1). */
  case FilterRestricted extends MetricScope("FILTER_RESTRICTED", false)
}

object MetricScope {
  def fromWire(s: String): Option[MetricScope] = values.find(_.wire == s)
  given ReadWriter[MetricScope] = WireEnum.codec("MetricScope", values.toSeq, _.wire)
}

/** The kind of an eligibility filter (README: topic, venue and institution are filters). */
enum FilterKind(val wire: String) {
  case Topic extends FilterKind("TOPIC")
  case Venue extends FilterKind("VENUE")
  case Institution extends FilterKind("INSTITUTION")
}

object FilterKind {
  def fromWire(s: String): Option[FilterKind] = values.find(_.wire == s)
  given ReadWriter[FilterKind] = WireEnum.codec("FilterKind", values.toSeq, _.wire)
}

/**
 * A filter that selected the assertion's subject (human decision S3). It never restricts the
 * metric: a whole-window count of a topic-selected researcher stays a whole-window count.
 *
 * @param value
 *   the filter text as planned (a `TEXT` value).
 * @param resolvedId
 *   the stable ID the filter resolved to, when it did: `tp1:`/`tpf1:` for `TOPIC`, `vn1:`/`vnf1:`
 *   for `VENUE`, `in1:`/`inf1:` for `INSTITUTION`.
 */
final case class EligibilityFilter(kind: FilterKind, value: String, resolvedId: Option[String])
    derives ReadWriter

/**
 * One typed relationship stated by a claim (CONTRACTS.md section 5.17). The verifier checks the
 * subject, predicate, value, object, window, scope and measure against the cited evidence, not the
 * mere presence of names and numbers. A helper value type inside [[AnswerClaim]] (covered by its
 * schema version).
 *
 * @param subjectId
 *   a stable ID of the predicate's subject role.
 * @param value
 *   the canonical string of the predicate's value format ([[ClaimValues]]).
 * @param objectId
 *   the second researcher, required exactly when the predicate has an object role.
 * @param measure
 *   the bridge measure or ranking key, per the predicate's [[MeasureRule]]; otherwise null.
 * @param windowLabel
 *   the section 5.13 window label, required exactly when the predicate is windowed.
 * @param metricScope
 *   required exactly when the predicate is windowed; only `WHOLE_WINDOW` is accepted (S3).
 * @param eligibilityFilters
 *   the filters that selected the subject (S3), distinct; may be empty.
 * @param evidenceIds
 *   the `ev1:` IDs this assertion cites; non-empty, sorted, distinct, and a subset of the claim's.
 */
final case class ClaimAssertion(
    subjectId: String,
    predicate: ClaimPredicate,
    value: String,
    objectId: Option[String],
    measure: Option[String],
    windowLabel: Option[String],
    metricScope: Option[MetricScope],
    eligibilityFilters: Vector[EligibilityFilter],
    evidenceIds: Vector[String]
) derives ReadWriter

/** Canonical renderings of assertion values (CONTRACTS.md section 5.17). */
object ClaimValues {

  /** Fraction digits of every `DECIMAL` value. */
  val DecimalScale: Int = 4

  /** Longest `TEXT` value, in UTF-16 code units. */
  val MaxTextLength: Int = 1000

  /** `INTEGER` rendering of a non-negative count. */
  def integer(n: Long): Either[String, String] =
    if (n < 0) Left(s"INTEGER values are non-negative, got $n") else Right(n.toString)

  /**
   * `DECIMAL` rendering: `java.math.BigDecimal.valueOf(d)` (the shortest decimal string of the
   * double), rounded HALF_UP to [[DecimalScale]] digits, as a plain string (`4.6` gives `4.6000`).
   */
  def decimal(d: Double): Either[String, String] =
    if (d.isNaN || d.isInfinite) Left(s"DECIMAL values must be finite, got $d")
    else if (d < 0.0) Left(s"DECIMAL values are non-negative, got $d")
    else Right(JBigDecimal.valueOf(d).setScale(DecimalScale, RoundingMode.HALF_UP).toPlainString)

  /**
   * `INTEGER` rendering of a whole-valued double (W_r is stored as a double but is a sum of integer
   * counts, CONTRACTS.md section 5.14).
   */
  def wholeNumber(d: Double): Either[String, String] =
    if (d.isNaN || d.isInfinite || d < 0.0 || d != math.rint(d) || d > 9.0e15)
      Left(s"not a non-negative whole number: $d")
    else Right(d.toLong.toString)

  /** `YEAR` rendering. */
  def year(y: Int): Either[String, String] =
    if (y >= 1000 && y <= 9999) Right(y.toString) else Left(s"year $y is outside 1000..9999")
}

/** Outcome of resolving one user mention to canonical researchers (README ResearcherResolver). */
enum ResolutionStatus(val wire: String) {

  /** Exactly one researcher is selected. */
  case Resolved extends ResolutionStatus("RESOLVED")

  /** Two or more candidates remain; none is selected (abstain, never guess). */
  case Ambiguous extends ResolutionStatus("AMBIGUOUS")

  /** No candidate was found. */
  case NotFound extends ResolutionStatus("NOT_FOUND")
}

object ResolutionStatus {
  def fromWire(s: String): Option[ResolutionStatus] = values.find(_.wire == s)
  given ReadWriter[ResolutionStatus] = WireEnum.codec("ResolutionStatus", values.toSeq, _.wire)
}

/**
 * One candidate researcher for a mention, with the context used for disambiguation.
 *
 * @param sourceIdentifiers
 *   namespaced source identifiers of the researcher (section 2 normalized forms), distinct.
 * @param affiliationInstitutionIds
 *   institution IDs (`in1:`/`inf1:`), sorted, distinct.
 * @param coauthorContextIds
 *   researcher IDs of coauthors used as context, sorted, distinct, never the candidate itself.
 * @param confidence
 *   the resolver's confidence in [0, 1].
 * @param evidenceIds
 *   `ev1:` IDs of the records the candidate was built from; non-empty, sorted, distinct.
 */
final case class ResolutionCandidate(
    researcherId: String,
    displayName: String,
    sourceIdentifiers: Vector[ExternalId],
    affiliationInstitutionIds: Vector[String],
    coauthorContextIds: Vector[String],
    confidence: Double,
    evidenceIds: Vector[String]
) derives ReadWriter

/**
 * The resolution of one user mention (a helper value type; carried by [[QueryAuditRecord]]).
 * Candidates are ordered by confidence descending, then researcher ID byte-wise ascending.
 * `selectedResearcherId` is set only when `RESOLVED`, and names one of the candidates.
 */
final case class ResearcherResolution(
    mention: String,
    status: ResolutionStatus,
    candidates: Vector[ResolutionCandidate],
    selectedResearcherId: Option[String]
) derives ReadWriter

/** Why an answer is partial or abstains (CONTRACTS.md section 5.17). */
enum AnswerReasonCode(val wire: String) {

  /** A researcher mention matched two or more candidates. */
  case IdentityAmbiguous extends AnswerReasonCode("IDENTITY_AMBIGUOUS")

  /** A researcher mention matched no candidate. */
  case IdentityNotFound extends AnswerReasonCode("IDENTITY_NOT_FOUND")

  /** The deterministic evidence does not support an answer. */
  case InsufficientEvidence extends AnswerReasonCode("INSUFFICIENT_EVIDENCE")

  /** The question needs an operation outside the allowlist. */
  case UnsupportedOperation extends AnswerReasonCode("UNSUPPORTED_OPERATION")

  /** The question needs a topic-, venue- or institution-restricted metric (S3, L9-1). */
  case FilterRestrictedMetricUnavailable
      extends AnswerReasonCode("FILTER_RESTRICTED_METRIC_UNAVAILABLE")

  /** A ranking stopped at its candidate cap, so it may be incomplete. */
  case RankingIncomplete extends AnswerReasonCode("RANKING_INCOMPLETE")

  /** A context, token, time or cost budget was exhausted. */
  case BudgetExceeded extends AnswerReasonCode("BUDGET_EXCEEDED")

  /** Model output failed schema validation within the retry policy. */
  case ModelOutputInvalid extends AnswerReasonCode("MODEL_OUTPUT_INVALID")

  /** The model was unavailable; the offline deterministic fallback was used. */
  case ModelUnavailable extends AnswerReasonCode("MODEL_UNAVAILABLE")

  /** Verification removed at least one claim. */
  case ClaimRemovedByVerification extends AnswerReasonCode("CLAIM_REMOVED_BY_VERIFICATION")

  /** Only descriptive semantic context was found; no deterministic evidence. */
  case SemanticContextOnly extends AnswerReasonCode("SEMANTIC_CONTEXT_ONLY")
}

object AnswerReasonCode {
  def fromWire(s: String): Option[AnswerReasonCode] = values.find(_.wire == s)

  /**
   * Reason codes that admit missing support (D9-2, review R-C9 M3(a)): an answer (or audit record)
   * carrying any of them is never `VERIFIED`; it is at most `PARTIALLY_SUPPORTED`, or abstains.
   */
  val PreventsVerified: Set[AnswerReasonCode] = Set(
    RankingIncomplete,
    InsufficientEvidence,
    IdentityAmbiguous,
    IdentityNotFound,
    FilterRestrictedMetricUnavailable,
    SemanticContextOnly,
    ClaimRemovedByVerification
  )

  given ReadWriter[AnswerReasonCode] = WireEnum.codec("AnswerReasonCode", values.toSeq, _.wire)
}

/**
 * The allowlisted keys of `QueryStep.parameters` (CONTRACTS.md section 5.17). Any other key is
 * rejected by validation. Values are data with a per-key format; no value is ever interpreted as
 * code (query text, Cypher, Gremlin or an AWS operation).
 */
object PlanParameters {
  val ResearcherName = "researcherName"
  val ResearcherId = "researcherId"
  val SecondResearcherName = "secondResearcherName"
  val SecondResearcherId = "secondResearcherId"
  val Metric = "metric"
  val BridgeMeasureKey = "bridgeMeasure"
  val Limit = "limit"
  val WindowStartYear = "windowStartYear"
  val WindowEndYear = "windowEndYear"
  val FromWindow = "fromWindow"
  val ToWindow = "toWindow"
  val Topic = "topic"
  val Venue = "venue"
  val Institution = "institution"
  val CommunityId = "communityId"
  val MaxHops = "maxHops"

  /** Every allowed key, in documentation order. */
  val Keys: Vector[String] = Vector(
    ResearcherName,
    ResearcherId,
    SecondResearcherName,
    SecondResearcherId,
    Metric,
    BridgeMeasureKey,
    Limit,
    WindowStartYear,
    WindowEndYear,
    FromWindow,
    ToWindow,
    Topic,
    Venue,
    Institution,
    CommunityId,
    MaxHops
  )

  /** Keys whose value is free `TEXT` (names and filter text). */
  val TextKeys: Set[String] = Set(ResearcherName, SecondResearcherName, Topic, Venue, Institution)

  /** Largest `limit`. */
  val MaxLimit: Int = 100

  /** Largest `maxHops`: the Phase 6 path bound and the storage path templates (D9-2, m3). */
  val MaxHopsLimit: Int = 3

  /** Longest text parameter value, in UTF-16 code units. */
  val MaxTextLength: Int = 200
}

/**
 * Audit record of one runtime query (README Phase 9, audit stage; CONTRACTS.md section 5.17). Keyed
 * by the existing `queryId` (`qp1:`) and `answerId` (`an1:`); no new ID formula.
 *
 * @param plan
 *   the validated query plan (its `queryId` equals `queryId`).
 * @param resolvedResearcherIds
 *   researcher IDs used by the answer, sorted, distinct; includes every `RESOLVED` selection.
 * @param resolutions
 *   one entry per researcher mention of the question.
 * @param evidenceIds
 *   the `ev1:` IDs of the bundle, sorted, distinct.
 * @param metricPolicyVersions
 *   metric policy name to version (for example the graph policy of the metric records read).
 * @param windowLabels
 *   the section 5.13 window labels used, sorted, distinct.
 * @param graphRunId
 *   the batch graph run read (`run1:`); its `run-<uuid>` is in provenance `upstreamSnapshots`.
 * @param promptVersions
 *   prompt ID to version.
 * @param jsonSchemaVersions
 *   JSON schema ID to version; non-empty.
 * @param modelId
 *   the model ID, or [[QueryAuditRecord.OfflineModelId]] for the offline deterministic path.
 * @param inputTokens
 *   input tokens when the provider reports them; null for the offline path.
 * @param stageLatencyMs
 *   per-stage latency in milliseconds; each at most `totalLatencyMs`.
 * @param answerSha256
 *   SHA-256 of the answer's canonical line JSON (`json.AnswerHash`), 64 lowercase hex.
 * @param recordedAt
 *   ISO-8601 UTC instant ending in `Z`.
 */
final case class QueryAuditRecord(
    queryId: String,
    answerId: String,
    schemaVersion: Int,
    plan: QueryPlan,
    resolvedResearcherIds: Vector[String],
    resolutions: Vector[ResearcherResolution],
    evidenceBundleId: String,
    evidenceIds: Vector[String],
    metricPolicyVersions: Map[String, String],
    windowLabels: Vector[String],
    graphRunId: String,
    promptVersions: Map[String, String],
    jsonSchemaVersions: Map[String, String],
    modelId: String,
    modelVersion: String,
    inputTokens: Option[Long],
    outputTokens: Option[Long],
    stageLatencyMs: Map[String, Long],
    totalLatencyMs: Long,
    verificationStatus: VerificationStatus,
    reasonCodes: Vector[AnswerReasonCode],
    abstained: Boolean,
    answerSha256: String,
    recordedAt: String,
    provenance: Provenance
) derives ReadWriter

object QueryAuditRecord {

  /** `modelId` of the offline deterministic implementation (no model call, no token counts). */
  val OfflineModelId: String = "offline-deterministic"
}

// -------------------------------------------------------------------------------------------------
// Exact rankings (D9-2, review R-C9 M2; CONTRACTS.md section 5.17). Mirrors storage's
// `ExactRanking`, so storage produces a `RankingRecord` directly. Carried by a `RANKING`
// `EvidenceItem` (its `text` is the canonical line JSON of the record; `json.RankingEvidence`); no
// new stable-ID formula.
// -------------------------------------------------------------------------------------------------

/** Why an eligible researcher has no row in a [[RankingRecord]]. */
enum RankingExclusionReason(val wire: String) {

  /**
   * Eligible, but no metric record exists for the graph run and window: the researcher was not
   * evaluated, so the ranking is incomplete (`complete = false`).
   */
  case MissingMetricRecord extends RankingExclusionReason("MISSING_METRIC_RECORD")

  /**
   * Evaluated, but the metric record has no value for the ranked metric (for example no coreness or
   * no bridge score): the researcher is not rankable under this metric. Carried explicitly; allowed
   * in a complete ranking, which ranks every researcher that has a value.
   */
  case NoMetricValue extends RankingExclusionReason("NO_METRIC_VALUE")
}

object RankingExclusionReason {
  def fromWire(s: String): Option[RankingExclusionReason] = values.find(_.wire == s)
  given ReadWriter[RankingExclusionReason] =
    WireEnum.codec("RankingExclusionReason", values.toSeq, _.wire)
}

/** One eligible researcher without a ranking row, with the reason. */
final case class RankingExclusion(researcherId: String, reason: RankingExclusionReason)
    derives ReadWriter

/**
 * Where a ranked value was read (storage `SourceRecordRef`). `store` is `S3` (location = the table
 * file path, key = `<researcherId>#<windowLabel>`, hash = the file's SHA-256 from the load
 * manifest) or `DYNAMODB` (location = the table name, key = `<pk>|<sk>`, hash = the item's
 * `contentSha256`).
 */
final case class RankingSourceRef(
    store: String,
    location: String,
    recordKey: String,
    contentSha256: String
) derives ReadWriter

/**
 * One row of an exact ranking.
 *
 * @param position
 *   the 1-based place in the total order: canonical value descending, then researcher ID ascending
 *   (byte-wise UTF-8, section 4).
 * @param rank
 *   the competition rank: 1 + the number of researchers whose canonical value is strictly greater.
 *   Tied researchers (equal canonical `valueText`) share a rank.
 * @param valueText
 *   the [[Rankings.render]] rendering of the value (`INTEGER` or `DECIMAL`, per the metric). Ties
 *   and order are decided on this canonical value, never on the raw double.
 * @param sourceRecordIds
 *   the metric record's provenance source records; non-empty.
 */
final case class RankingRow(
    position: Int,
    rank: Int,
    researcherId: String,
    valueText: String,
    source: RankingSourceRef,
    sourceRecordIds: Vector[String]
) derives ReadWriter

/**
 * An exact ranking over the complete eligible set of one window (human-retained safeguard 1,
 * decision S3; storage `ExactRanking`). A helper payload with its own `schemaVersion` (1), carried
 * in the `text` of a `RANKING` `EvidenceItem` (whose provenance covers it).
 *
 * @param metric
 *   the ranking key: one of [[Rankings.RankableMetrics]].
 * @param bridgeMeasure
 *   the measure of the ranked bridge scores; required exactly when `metric` is `BRIDGE_SCORE`.
 * @param metricPolicyVersion
 *   the policy version shared by the evaluated metric records; required when `rows` is non-empty.
 * @param metricScope
 *   always `WHOLE_WINDOW` (S3): a filter selects eligibility only.
 * @param eligibilityFilter
 *   the filter that selected the eligible set, with its `resolvedId` set; null when unfiltered.
 * @param source
 *   how the eligible set and values were read (a storage token, for example `S3_WINDOW_TABLE`).
 * @param eligibleSetSize
 *   the size of the complete eligible set, when known; required when complete.
 * @param evaluated
 *   the number of metric records read and evaluated (including `NO_METRIC_VALUE` exclusions).
 * @param complete
 *   true only when every eligible researcher was evaluated. A ranking with `complete = false` has
 *   no rows and never supports a `VERIFIED` claim.
 * @param incompleteReason
 *   a token, set exactly when `complete` is false (for example `CANDIDATE_CAP_EXCEEDED`).
 * @param rows
 *   the first `limit` researchers of the total order.
 * @param tiesAtCut
 *   researchers beyond `limit` whose canonical value equals that of the last row (positions
 *   continue, rank equals the last row's rank).
 * @param excluded
 *   eligible researchers without a row, sorted by researcher ID, distinct.
 */
final case class RankingRecord(
    schemaVersion: Int,
    metric: CollaborationMetric,
    bridgeMeasure: Option[BridgeMeasure],
    windowLabel: String,
    graphRunId: String,
    metricPolicyVersion: Option[String],
    metricScope: MetricScope,
    eligibilityFilter: Option[EligibilityFilter],
    source: String,
    candidateCap: Int,
    limit: Int,
    eligibleSetSize: Option[Long],
    evaluated: Long,
    complete: Boolean,
    incompleteReason: Option[String],
    rows: Vector[RankingRow],
    tiesAtCut: Vector[RankingRow],
    excluded: Vector[RankingExclusion]
) derives ReadWriter

/** Ranking keys and value renderings (CONTRACTS.md section 5.17). */
object Rankings {

  /** The schema version of [[RankingRecord]]. */
  val SchemaVersion: Int = 1

  /**
   * The metrics storage can rank (per-researcher numeric values of `ResearcherMetricsV2`), with
   * exactly one name per ranking: the bridge ranking is `BRIDGE_SCORE` (the metric record's bridge
   * score; its `BridgeMeasure` is carried in [[RankingRecord.bridgeMeasure]]).
   */
  val RankableMetrics: Vector[CollaborationMetric] = Vector(
    CollaborationMetric.PublicationCount,
    CollaborationMetric.DistinctCoauthorCount,
    CollaborationMetric.TotalCoauthorOccurrences,
    CollaborationMetric.AverageCoauthorsPerPaper,
    CollaborationMetric.MaximumCoauthorsOnOnePaper,
    CollaborationMetric.WeightedDegree,
    CollaborationMetric.BridgeScore,
    CollaborationMetric.Coreness
  )

  /** Value stores of [[RankingSourceRef.store]]. */
  val SourceStores: Set[String] = Set("S3", "DYNAMODB")

  /** The value format of a rankable metric: `DECIMAL` for A_r and bridge scores, else `INTEGER`. */
  def valueFormat(metric: CollaborationMetric): Option[ClaimValueFormat] =
    if (!RankableMetrics.contains(metric)) None
    else if (
      metric == CollaborationMetric.AverageCoauthorsPerPaper ||
      metric == CollaborationMetric.BridgeScore
    ) Some(ClaimValueFormat.Decimal)
    else Some(ClaimValueFormat.Integer)

  /**
   * The canonical `valueText` of a ranked value: [[ClaimValues.decimal]] for `DECIMAL` metrics,
   * [[ClaimValues.wholeNumber]] otherwise (W_r is a whole-valued double).
   */
  def render(metric: CollaborationMetric, v: Double): Either[String, String] =
    valueFormat(metric) match {
      case None => Left(s"${metric.wire} is not a rankable metric")
      case Some(ClaimValueFormat.Decimal) => ClaimValues.decimal(v)
      case Some(_) => ClaimValues.wholeNumber(v)
    }
}
