package scholarchain.core.model

/**
 * Reference semantics of the bridge measures (D6-1; CONTRACTS.md section 5.15; approved 2026-11-21
 * (G6-0, DP-4/DP-6)). Spark computes them distributed; these pure functions fix the meaning for
 * tests. Neighbour counts are unweighted: each distinct neighbour counts once, whatever its joint
 * publication count. The measures depend on the community method and are not betweenness.
 */
object BridgeMeasures {

  /**
   * Every measure of one researcher in community `own`, whose distinct neighbours are in the
   * communities `neighbourCommunities` (one entry per distinct neighbour).
   */
  def compute(own: String, neighbourCommunities: Seq[String]): Map[BridgeMeasure, Double] = {
    val k = neighbourCommunities.size
    val perCommunity = neighbourCommunities.groupBy(identity).view.mapValues(_.size).toMap
    val cross = neighbourCommunities.count(_ != own)
    val connected = perCommunity.keySet.count(_ != own)
    val participation =
      if (k == 0) 0.0
      else 1.0 - perCommunity.values.map(c => math.pow(c.toDouble / k.toDouble, 2)).sum
    Map(
      BridgeMeasure.CrossCommunityDegree -> cross.toDouble,
      BridgeMeasure.CommunitiesConnected -> connected.toDouble,
      BridgeMeasure.ParticipationCoefficient -> participation
    )
  }
}

/**
 * Reference semantics of the community membership overlap of `TemporalMembershipChange` (DR6-1
 * option A, approved by the human 2026-11-21; CONTRACTS.md section 5.15). Community IDs are never
 * compared: only the member researcher ID sets of the researcher's community in each window.
 */
object TemporalMembership {

  /**
   * |A ∩ B| / |A ∪ B| for the member sets `a` (from window) and `b` (to window) of the community of
   * `researcherId`. The overlap is defined only when the researcher is present in both windows, so
   * both sets must hold `researcherId`; otherwise the call is rejected with `Left` (the from-window
   * set is checked first). Because both sets then hold the researcher, the union is never empty and
   * the result lies in [1/(|A| + |B| - 1), min(|A|, |B|)/max(|A|, |B|)].
   */
  def jaccard(researcherId: String, a: Set[String], b: Set[String]): Either[String, Double] =
    if (!a.contains(researcherId))
      Left(s"the from-window member set does not hold researcher '$researcherId'")
    else if (!b.contains(researcherId))
      Left(s"the to-window member set does not hold researcher '$researcherId'")
    else Right((a intersect b).size.toDouble / (a union b).size.toDouble)
}

/**
 * Property keys of the Phase 6 graph node and edge tables (`GraphNode` and `GraphEdge` v1,
 * unchanged; CONTRACTS.md section 5.16). Keys marked optional in section 5.16 are omitted when the
 * value is absent; all values are strings (the v1 `properties` map).
 */
object GraphProperties {

  val Researcher: Vector[String] = Vector("displayName", "identityStatus", "mentionCount", "orcid")
  val Work: Vector[String] = Vector("title", "year", "teamSize", "sourceWorkCount")
  val Topic: Vector[String] = Vector("name")
  val Venue: Vector[String] = Vector("name", "venueType")
  val Institution: Vector[String] = Vector("name", "countryCode")
  val AuthorMention: Vector[String] =
    Vector("rawName", "position", "sourceType", "sourceWorkId", "identityStatus")

  val Authored: Vector[String] = Vector("authorshipId", "mentionId", "position", "confidence")
  val ResolvesTo: Vector[String] = Vector("confidence", "identityStatus")
  val HasTopic: Vector[String] = Vector("score")
  val PublishedIn: Vector[String] = Vector.empty
  val AffiliatedWith: Vector[String] = Vector("year")
  val CoauthoredWith: Vector[String] = Vector(
    "jointPublicationCount",
    "firstCollaborationYear",
    "lastCollaborationYear",
    "supportingWorkIds",
    "supportingWorksRef",
    "windowLabel",
    "ambiguousWorkCount",
    "excludedUndatedWorkCount"
  )
}

/**
 * Neptune Gremlin bulk-load CSV (CONTRACTS.md section 6.8; approved 2026-11-21 (G6-0, DP-4/DP-6)):
 * one header row, RFC 4180 quoting, UTF-8, rows ending in CRLF. An empty cell means the property is
 * absent. Every vertex property column declares `(single)` cardinality (`name:String(single)`), so
 * a reload does not add a second value to a set; edge property columns carry no cardinality (edge
 * properties are always single in the Gremlin format).
 *
 * Reload limits (review R-C1C2-2 finding 2; for Phase 7): whether a reload **replaces** an existing
 * single-cardinality value depends on the bulk loader's `updateSingleCardinalityProperties` request
 * parameter, which Phase 7 sets (to be verified against AWS documentation by Phase 7). An empty
 * cell cannot clear a value that is already loaded, so Phase 7 must load each run into a fresh
 * graph or clear stale properties before loading.
 */
object NeptuneCsv {

  val ResearcherVertexHeader: Vector[String] = Vector(
    "~id",
    "~label",
    "displayName:String(single)",
    "identityStatus:String(single)",
    "mentionCount:Long(single)",
    "orcid:String(single)",
    "policyVersion:String(single)",
    "runId:String(single)"
  )

  val WorkVertexHeader: Vector[String] = Vector(
    "~id",
    "~label",
    "title:String(single)",
    "year:Int(single)",
    "teamSize:Int(single)",
    "sourceWorkCount:Int(single)",
    "policyVersion:String(single)",
    "runId:String(single)"
  )

  val CoauthoredWithEdgeHeader: Vector[String] = Vector(
    "~id",
    "~from",
    "~to",
    "~label",
    "windowLabel:String",
    "jointPublicationCount:Long",
    "firstCollaborationYear:Int",
    "lastCollaborationYear:Int",
    "supportingWorkIds:String",
    "supportingWorksRef:String",
    "ambiguousWorkCount:Long",
    "excludedUndatedWorkCount:Long",
    "coauthorEdgeId:String",
    "policyVersion:String",
    "runId:String"
  )

  val AuthoredEdgeHeader: Vector[String] = Vector(
    "~id",
    "~from",
    "~to",
    "~label",
    "authorshipId:String",
    "mentionId:String",
    "position:Int",
    "confidence:Double",
    "policyVersion:String",
    "runId:String"
  )

  /** Line terminator of every row (RFC 4180). */
  val LineEnd: String = "\r\n"

  /**
   * One field, quoted per RFC 4180 when it contains a comma, a double quote, CR or LF (or begins or
   * ends with a space); embedded double quotes are doubled.
   */
  def field(s: String): String =
    if (s.exists(c => c == ',' || c == '"' || c == '\r' || c == '\n') || s != s.strip())
      "\"" + s.replace("\"", "\"\"") + "\""
    else s

  /** One row: fields joined by commas, plus [[LineEnd]]. */
  def row(fields: Seq[String]): String = fields.map(field).mkString(",") + LineEnd
}
