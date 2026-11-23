package scholarchain.core.layout

import scholarchain.core.ids.RunIds
import scholarchain.core.model.TimeWindow

/**
 * Entity-resolution run layout, version `er-layout-v1` (D4-2; CONTRACTS.md section 6.5; approved
 * 2026-11-21 (G6-0, DP-4/DP-6)). It renders the layout that the entity-resolution runner already
 * writes (ER.md sections 11.2 and 13.5), unchanged:
 *
 * {{{
 * {root}/derived/entity-resolution/run=run-<uuid>/
 * }}}
 *
 * with the record folders [[Dirs]] and the run files [[Files]]. Pure rendering; the root is
 * validated by [[CuratedLayout.validateRoot]] and never rewritten.
 */
object ResolutionLayout {

  val Version: String = "er-layout-v1"

  /** Zone and stage segments under the root. */
  val Zone: String = "derived"
  val Stage: String = "entity-resolution"

  /** JSON Lines record folders of one run (each has `_SUCCESS`; section 6.3 reading rule). */
  object Dirs {
    val MatchDecisions = "match-decisions"
    val ResolvedDecisions = "resolved-decisions"
    val CanonicalResearchers = "canonical-researchers"
    val Authorships = "authorships"
    val ResolvedWorks = "resolved-works"

    val All: Vector[String] =
      Vector(MatchDecisions, ResolvedDecisions, CanonicalResearchers, Authorships, ResolvedWorks)
  }

  /** Files directly in the run folder. */
  object Files {
    val RunManifest = "run-manifest.json"
    val Summary = "summary.json"
    val Coverage = "coverage.json"
    val ConflictGroups = "conflict-groups.json"
    val ClusterReport = "cluster-report.json"

    /** The run completion marker (section 6.4), written last. */
    val RunComplete: String = RunCompletion.FileName

    val All: Vector[String] =
      Vector(RunManifest, Summary, Coverage, ConflictGroups, ClusterReport, RunComplete)
  }

  /** The run folder: `{root}/derived/entity-resolution/run=run-<uuid>/`. */
  def runDir(root: String, runId: String): Either[String, String] =
    for {
      r <- CuratedLayout.validateRoot(root)
      label <- RunIds.snapshotLabel(runId)
    } yield s"$r/$Zone/$Stage/run=$label/"

  /** One record folder of the run, for a name in [[Dirs.All]]. */
  def dir(root: String, runId: String, name: String): Either[String, String] =
    if (!Dirs.All.contains(name))
      Left(s"'$name' is not an entity-resolution record folder (${Dirs.All.mkString(", ")})")
    else runDir(root, runId).map(_ + name + "/")

  /** One run file, for a name in [[Files.All]]. */
  def file(root: String, runId: String, name: String): Either[String, String] =
    if (!Files.All.contains(name))
      Left(s"'$name' is not an entity-resolution run file (${Files.All.mkString(", ")})")
    else runDir(root, runId).map(_ + name)
}

/**
 * Graph output layout, version `graph-layout-v1` (D6-1; CONTRACTS.md section 6.6; approved
 * 2026-11-21 (G6-0, DP-4/DP-6)):
 *
 * {{{
 * {root}/graph/<family>/type=<type>/window=<label>/run=run-<uuid>/
 * {root}/graph/run=run-<uuid>/run-manifest.json
 * {root}/graph/run=run-<uuid>/_RUN_COMPLETE.json
 * }}}
 *
 * Colon-free under the same convention as [[CuratedLayout]]. `<label>` is a window label
 * (`w<start>-<end>`) or `all` for a table that is not windowed.
 */
object GraphLayout {

  val Version: String = "graph-layout-v1"

  val Zone: String = "graph"

  object Families {
    val Nodes = "nodes"
    val Edges = "edges"
    val Metrics = "metrics"
    val PathEvidence = "path-evidence"
    val SemanticSummaries = "semantic-summaries"
    val IntegrityViolations = "integrity-violations"
    val LoadManifests = "load-manifests"
    val Exports = "exports"

    val All: Vector[String] = Vector(
      Nodes,
      Edges,
      Metrics,
      PathEvidence,
      SemanticSummaries,
      IntegrityViolations,
      LoadManifests,
      Exports
    )
  }

  /** The documented types; the set is open (any `[a-z][a-z0-9-]*` type renders). */
  object Types {
    val Researcher = "researcher"
    val Work = "work"
    val Topic = "topic"
    val Venue = "venue"
    val Institution = "institution"
    val AuthorMention = "author-mention"
    val Authored = "authored"
    val ResolvesTo = "resolves-to"
    val CoauthoredWith = "coauthored-with"
    val HasTopic = "has-topic"
    val PublishedIn = "published-in"
    val AffiliatedWith = "affiliated-with"
    val ResearcherCollaboration = "researcher-collaboration"
    val Components = "components"
    val ComponentSummary = "component-summary"
    val Communities = "communities"
    val CrossCommunityEdges = "cross-community-edges"
    val Bridges = "bridges"
    val Kcore = "kcore"
    val PathLength = "path-length"
    val Temporal = "temporal"

    /**
     * `TemporalMembershipChange` rows (DR6-1 option A): family `metrics`, window segment = the
     * row's `toWindow`, as for [[Temporal]].
     */
    val TemporalMembership = "temporal-membership"
    val NeptuneCsv = "neptune-csv"

    val Documented: Vector[String] = Vector(
      Researcher,
      Work,
      Topic,
      Venue,
      Institution,
      AuthorMention,
      Authored,
      ResolvesTo,
      CoauthoredWith,
      HasTopic,
      PublishedIn,
      AffiliatedWith,
      ResearcherCollaboration,
      Components,
      ComponentSummary,
      Communities,
      CrossCommunityEdges,
      Bridges,
      Kcore,
      PathLength,
      Temporal,
      TemporalMembership,
      NeptuneCsv
    )
  }

  val RunManifestFile: String = "run-manifest.json"

  private val TypePattern = "^[a-z][a-z0-9-]*$".r

  /** A window segment value: a window label or `all`. */
  def windowSegment(label: String): Either[String, String] =
    if (label == TimeWindow.AllLabel) Right(label) else TimeWindow.parse(label).map(_.label)

  /** One output folder: `{root}/graph/<family>/type=<type>/window=<label>/run=run-<uuid>/`. */
  def dir(
      root: String,
      family: String,
      tpe: String,
      windowLabel: String,
      runId: String
  ): Either[String, String] =
    for {
      r <- CuratedLayout.validateRoot(root)
      f <-
        if (Families.All.contains(family)) Right(family)
        else Left(s"'$family' is not a graph family (${Families.All.mkString(", ")})")
      t <-
        if (TypePattern.matches(tpe)) Right(tpe)
        else Left(s"graph type '$tpe' must match [a-z][a-z0-9-]*")
      w <- windowSegment(windowLabel)
      label <- RunIds.snapshotLabel(runId)
    } yield s"$r/$Zone/$f/type=$t/window=$w/run=$label/"

  /** The run folder of the run manifest and the marker: `{root}/graph/run=run-<uuid>/`. */
  def runDir(root: String, runId: String): Either[String, String] =
    for {
      r <- CuratedLayout.validateRoot(root)
      label <- RunIds.snapshotLabel(runId)
    } yield s"$r/$Zone/run=$label/"

  def runManifest(root: String, runId: String): Either[String, String] =
    runDir(root, runId).map(_ + RunManifestFile)

  def runComplete(root: String, runId: String): Either[String, String] =
    runDir(root, runId).map(_ + RunCompletion.FileName)

  /**
   * The base of the graph marker's relative paths: `{root}/graph/` (section 6.6). The graph files
   * of one run lie in many folders, so the marker lists every file whose path has the segment
   * `run=run-<uuid>`, relative to this base.
   */
  def markerBase(root: String): Either[String, String] =
    CuratedLayout.validateRoot(root).map(r => s"$r/$Zone/")

  /** The marker's own path relative to [[markerBase]]: `run=run-<uuid>/_RUN_COMPLETE.json`. */
  def markerRelativePath(runId: String): Either[String, String] =
    RunIds.snapshotLabel(runId).map(l => s"run=$l/${RunCompletion.FileName}")
}
