package scholarchain.storage.graph

import scholarchain.core.ids.{IdKind, StableIds}
import scholarchain.core.model.{GraphEdgeType, GraphNodeType, NeptuneCsv}
import scholarchain.core.validation.Validators

/**
 * One Neptune CSV file set of the Phase 6 export (SPARK.md section 8k; STORAGE.md section 3.1): the
 * folder name, the `~label` its rows carry, whether it holds vertices, and its exact header.
 *
 * The Researcher, Work, `COAUTHORED_WITH` and `AUTHORED` headers are core `NeptuneCsv`. The other
 * six follow the CONTRACTS.md section 5.16 rule (section 6.8 "Other vertex and edge files follow
 * the same rule"): vertex columns `<key>:<type>(single)`, edge columns `<key>:<type>`, then
 * `policyVersion` and `runId`. AuthorMention and `RESOLVES_TO` are not file sets (human decision
 * H7-1 option A, a scoped deferral, section 3.9: they are served from `EntityLinkCache`; option C
 * is to be reconsidered before Phase 14), nor are `DERIVED_FROM`, `SUPPORTED_BY`, `DatasetSnapshot`
 * or `TextChunk` (section 3.10): a manifest file in any other folder is rejected
 * `UNKNOWN_FILE_SET`.
 */
final case class NeptuneFileSet(
    name: String,
    label: String,
    vertex: Boolean,
    header: Vector[String]
) {

  /** Stable-ID kinds of `~id` (vertex kinds by node type; every edge is a `ge1:`). */
  def idKinds: Set[IdKind] =
    if (vertex) GraphNodeType.fromWire(label).fold(Set.empty[IdKind])(Validators.nodeKinds)
    else Set(IdKind.GraphEdge)

  /** Endpoint (from, to) vertex labels of an edge file set (CONTRACTS.md section 5.2). */
  def endpointLabels: (Set[String], Set[String]) =
    NeptuneFileSets.EndpointLabels.getOrElse(label, (Set.empty, Set.empty))
}

object NeptuneFileSets {

  private def vertexHeader(keys: (String, String)*): Vector[String] =
    Vector("~id", "~label") ++ keys.map((k, t) => s"$k:$t(single)") ++
      Vector("policyVersion:String(single)", "runId:String(single)")

  private def edgeHeader(keys: (String, String)*): Vector[String] =
    Vector("~id", "~from", "~to", "~label") ++ keys.map((k, t) => s"$k:$t") ++
      Vector("policyVersion:String", "runId:String")

  val Researcher: NeptuneFileSet = NeptuneFileSet(
    "vertices-researcher",
    GraphNodeType.Researcher.wire,
    true,
    NeptuneCsv.ResearcherVertexHeader
  )
  val Work: NeptuneFileSet =
    NeptuneFileSet("vertices-work", GraphNodeType.Work.wire, true, NeptuneCsv.WorkVertexHeader)
  val Topic: NeptuneFileSet = NeptuneFileSet(
    "vertices-topic",
    GraphNodeType.Topic.wire,
    true,
    vertexHeader("name" -> "String")
  )
  val Venue: NeptuneFileSet = NeptuneFileSet(
    "vertices-venue",
    GraphNodeType.Venue.wire,
    true,
    vertexHeader("name" -> "String", "venueType" -> "String")
  )
  val Institution: NeptuneFileSet = NeptuneFileSet(
    "vertices-institution",
    GraphNodeType.Institution.wire,
    true,
    vertexHeader("name" -> "String", "countryCode" -> "String")
  )
  val Authored: NeptuneFileSet = NeptuneFileSet(
    "edges-authored",
    GraphEdgeType.Authored.wire,
    false,
    NeptuneCsv.AuthoredEdgeHeader
  )
  val CoauthoredWith: NeptuneFileSet = NeptuneFileSet(
    "edges-coauthored-with",
    GraphEdgeType.CoauthoredWith.wire,
    false,
    NeptuneCsv.CoauthoredWithEdgeHeader
  )
  val HasTopic: NeptuneFileSet = NeptuneFileSet(
    "edges-has-topic",
    GraphEdgeType.HasTopic.wire,
    false,
    edgeHeader("score" -> "Double")
  )
  val PublishedIn: NeptuneFileSet =
    NeptuneFileSet("edges-published-in", GraphEdgeType.PublishedIn.wire, false, edgeHeader())
  val AffiliatedWith: NeptuneFileSet = NeptuneFileSet(
    "edges-affiliated-with",
    GraphEdgeType.AffiliatedWith.wire,
    false,
    edgeHeader("year" -> "Int")
  )

  /** Every file set, vertices first (section 3.1 table order within each group). */
  val All: Vector[NeptuneFileSet] = Vector(
    Researcher,
    Work,
    Topic,
    Institution,
    Venue,
    Authored,
    CoauthoredWith,
    HasTopic,
    AffiliatedWith,
    PublishedIn
  )

  /**
   * Endpoint vertex labels per edge label (CONTRACTS.md section 5.2). `AFFILIATED_WITH` may also
   * start at an author mention, which is not loaded (H7-1), so only researchers are accepted here.
   */
  val EndpointLabels: Map[String, (Set[String], Set[String])] = Map(
    GraphEdgeType.Authored.wire -> (Set("Researcher"), Set("Work")),
    GraphEdgeType.CoauthoredWith.wire -> (Set("Researcher"), Set("Researcher")),
    GraphEdgeType.PublishedIn.wire -> (Set("Work"), Set("Venue")),
    GraphEdgeType.AffiliatedWith.wire -> (Set("Researcher"), Set("Institution")),
    GraphEdgeType.HasTopic.wire -> (Set("Work", "Researcher"), Set("Topic"))
  )

  /** The export folder segment that every Neptune CSV path holds. */
  val ExportSegment: String = "/exports/type=neptune-csv/"

  private val PartName = "^part-[0-9]{5}\\.csv$".r

  /**
   * The file set of a manifest path (`…/exports/type=neptune-csv/window=all/run=<r>/<set>/part-
   * NNNNN.csv`), or `None` when the path is not in a known file set.
   */
  def of(path: String): Option[NeptuneFileSet] =
    if (!path.contains(ExportSegment)) None
    else {
      val parts = path.split("/").toVector
      if (parts.size < 2 || !PartName.matches(parts.last)) None
      else All.find(_.name == parts(parts.size - 2))
    }

  /** True when `id` is a valid stable ID of one of `kinds`. */
  def validId(kinds: Set[IdKind], id: String): Boolean = StableIds.validateAny(kinds, id).isRight
}
