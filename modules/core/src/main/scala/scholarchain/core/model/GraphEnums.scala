package scholarchain.core.model

import upickle.default.ReadWriter

/**
 * Identity status of a canonical researcher in the Phase 6 graph (D4-7; CONTRACTS.md sections 1 and
 * 5.15; approved 2026-11-21 (G6-0, DP-4/DP-6)). Phase 6 never clusters identities again; it only
 * labels what Phase 5 produced.
 */
enum IdentityStatus(val wire: String) {

  /** The researcher holds two or more author mentions. */
  case Clustered extends IdentityStatus("CLUSTERED")

  /** A lone mention with at least one UNRESOLVED or CONFLICT decision: identity is uncertain. */
  case SingletonUndecided extends IdentityStatus("SINGLETON_UNDECIDED")

  /** Any other lone mention. */
  case Singleton extends IdentityStatus("SINGLETON")
}

object IdentityStatus {
  def fromWire(s: String): Option[IdentityStatus] = values.find(_.wire == s)
  given ReadWriter[IdentityStatus] = WireEnum.codec("IdentityStatus", values.toSeq, _.wire)

  /**
   * The D4-7 rule: `CLUSTERED` for two or more mentions; `SINGLETON_UNDECIDED` for one mention with
   * an UNRESOLVED or CONFLICT decision among `outcomes` (the decisions that name the mention);
   * otherwise `SINGLETON`. A count below 1 is rejected (a researcher always holds a mention).
   */
  def classify(
      mentionCount: Int,
      outcomes: Iterable[MatchOutcome]
  ): Either[String, IdentityStatus] =
    if (mentionCount < 1) Left(s"mentionCount must be at least 1, got $mentionCount")
    else if (mentionCount >= 2) Right(Clustered)
    else if (outcomes.exists(o => o == MatchOutcome.Unresolved || o == MatchOutcome.Conflict))
      Right(SingletonUndecided)
    else Right(Singleton)
}

/** Bridge measures (D6-1; definitions in CONTRACTS.md section 5.15). None is betweenness. */
enum BridgeMeasure(val wire: String) {

  /** Number of the researcher's neighbours in another community. */
  case CrossCommunityDegree extends BridgeMeasure("CROSS_COMMUNITY_DEGREE")

  /** Number of distinct communities among the neighbours, excluding the researcher's own. */
  case CommunitiesConnected extends BridgeMeasure("COMMUNITIES_CONNECTED")

  /** 1 - sum over communities c of (k_rc / k_r)^2 over unweighted neighbour counts. */
  case ParticipationCoefficient extends BridgeMeasure("PARTICIPATION_COEFFICIENT")
}

object BridgeMeasure {
  def fromWire(s: String): Option[BridgeMeasure] = values.find(_.wire == s)
  given ReadWriter[BridgeMeasure] = WireEnum.codec("BridgeMeasure", values.toSeq, _.wire)
}

/**
 * Membership measures compared across windows by `TemporalMembershipChange` (DR6-1 option A,
 * approved by the human 2026-11-21; CONTRACTS.md section 5.15). Separate from the Phase 3
 * `CollaborationMetric`, which is unchanged. Community IDs are never compared across windows; only
 * sizes, counts and member sets are.
 */
enum TemporalMembershipMeasure(val wire: String) {

  /** Size of the researcher's connected component in each window. */
  case ComponentSize extends TemporalMembershipMeasure("COMPONENT_SIZE")

  /** Size of the researcher's community (after the connected split) in each window. */
  case CommunitySize extends TemporalMembershipMeasure("COMMUNITY_SIZE")

  /**
   * Jaccard overlap of the researcher's community member sets in the two windows; the values are
   * the two set sizes.
   */
  case CommunityMembershipJaccard extends TemporalMembershipMeasure("COMMUNITY_MEMBERSHIP_JACCARD")

  /** The bridge measure `COMMUNITIES_CONNECTED` in each window. */
  case CommunitiesConnected extends TemporalMembershipMeasure("COMMUNITIES_CONNECTED")
}

object TemporalMembershipMeasure {
  def fromWire(s: String): Option[TemporalMembershipMeasure] = values.find(_.wire == s)
  given ReadWriter[TemporalMembershipMeasure] =
    WireEnum.codec("TemporalMembershipMeasure", values.toSeq, _.wire)
}

/** Outcome of one bounded path query (D6-1; CONTRACTS.md section 5.15, `PathEvidence`). */
enum PathStatus(val wire: String) {

  /** A shortest path within the hop bound was found. */
  case Found extends PathStatus("FOUND")

  /** Source and target are in different connected components of the window. */
  case NoPathDifferentComponent extends PathStatus("NO_PATH_DIFFERENT_COMPONENT")

  /** Same component, but no path within `maxHops`. */
  case NotFoundWithinH extends PathStatus("NOT_FOUND_WITHIN_H")

  /** Source equals target. */
  case SameResearcher extends PathStatus("SAME_RESEARCHER")

  /** Source or target is not a researcher of the window graph. */
  case UnknownResearcher extends PathStatus("UNKNOWN_RESEARCHER")
}

object PathStatus {
  def fromWire(s: String): Option[PathStatus] = values.find(_.wire == s)
  given ReadWriter[PathStatus] = WireEnum.codec("PathStatus", values.toSeq, _.wire)
}

/**
 * Subject of a semantic summary (D6-1; `ss1:` ID input). New values are appended last, so existing
 * wire values and ordinals never change.
 */
enum SummarySubjectType(val wire: String) {
  case Researcher extends SummarySubjectType("RESEARCHER")
  case Community extends SummarySubjectType("COMMUNITY")
  case Path extends SummarySubjectType("PATH")
  case Work extends SummarySubjectType("WORK")
  case Topic extends SummarySubjectType("TOPIC")

  /**
   * An institution (`in1:` or `inf1:` subject). Added in Phase 8 (human decision H8-4); additive,
   * no existing `ss1:` ID changes.
   */
  case Institution extends SummarySubjectType("INSTITUTION")
}

object SummarySubjectType {
  def fromWire(s: String): Option[SummarySubjectType] = values.find(_.wire == s)
  given ReadWriter[SummarySubjectType] =
    WireEnum.codec("SummarySubjectType", values.toSeq, _.wire)
}

/** Store a load manifest is for (D6-1). */
enum LoadTarget(val wire: String) {
  case Neptune extends LoadTarget("NEPTUNE")
  case DynamoDb extends LoadTarget("DYNAMODB")
  case S3Vectors extends LoadTarget("S3_VECTORS")
  case S3 extends LoadTarget("S3")
}

object LoadTarget {
  def fromWire(s: String): Option[LoadTarget] = values.find(_.wire == s)
  given ReadWriter[LoadTarget] = WireEnum.codec("LoadTarget", values.toSeq, _.wire)
}
