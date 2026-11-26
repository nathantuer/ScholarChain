package scholarchain.rag.runtime

import scholarchain.storage.repo.{EntityLink, EntityLinkCache, KeyValueOps, LinkKind, QuerySessions}
import scholarchain.storage.testkit.{FakeKeyValueTable, RuntimeFixture}

/**
 * The local offline wiring (RAG.md section 13.12): the whole workflow over storage's in-memory
 * `RuntimeFixture` (S9-1), the deterministic synthesizer and no network. The fixture has no
 * entity-link cache, so one is filled here from its `Researcher` vertices: one `name:` link per
 * researcher, keyed by the normalized display name (two researchers with one name share a key,
 * which is how an ambiguous name is tested). Placeholders only; nothing here is real data.
 */
object OfflineRuntime {

  val EntityLinkTable: String = "scholarchain-example-entity-link-cache"

  /** The entity-link cache of the fixture's researchers. */
  def links(fx: RuntimeFixture): EntityLinkCache = {
    val table = new FakeKeyValueTable(EntityLinkTable)
    val cache = new EntityLinkCache(KeyValueOps(table, fx.retrier), 300000L, 20)
    fx.graph.snapshot.vertices.values.toVector
      .filter(_.label == "Researcher")
      .sortBy(_.id)
      .foreach { v =>
        val name = v.properties.getOrElse("displayName", v.id)
        EntityLink.nameKey(name).foreach { key =>
          cache
            .put(
              EntityLink(
                key,
                fx.graphRunId,
                v.id,
                v.properties.getOrElse("identityStatus", "CLUSTERED"),
                name,
                LinkKind.Name,
                Vector(v.id)
              )
            )
            .fold(e => throw new IllegalStateException(e.message), identity)
        }
      }
    cache
  }

  /** The read stages over the fixture. */
  def stages(
      fx: RuntimeFixture,
      settings: RuntimeSettings,
      semantic: Option[SemanticContextStage]
  ): RuntimeStages = {
    val b = settings.budgets
    val analytics = fx.analytics()
    val graph = Some(fx.graph)
    RuntimeStages(
      graphRunId = fx.graphRunId,
      windows = fx.windows,
      metricPolicyVersions = Map("graph-policy" -> fx.policyVersion),
      resolver = new ResearcherResolver(links(fx), analytics, graph, fx.graphRunId),
      metrics = new CollaborationMetrics(
        fx.rankings(b.rankingCandidateCap),
        fx.metricCache,
        RuntimeFixture.MetricTableName,
        analytics,
        graph,
        fx.graphRunId,
        b
      ),
      paths = new PathFinder(analytics, graph, fx.graphRunId, b),
      communities = new CommunityAnalyst(analytics, graph, fx.graphRunId, b),
      analytics = analytics,
      semantic = semantic,
      audits = fx.audits,
      sessions = new QuerySessions(KeyValueOps(fx.sessionTable, fx.retrier), 300000L)
    )
  }

  /** The workflow over the fixture (offline settings unless given). */
  def workflow(
      fx: RuntimeFixture,
      settings: RuntimeSettings = RuntimeSettings(),
      semantic: Option[SemanticContextStage] = None,
      synthesizer: Synthesizer = DeterministicSynthesizer,
      clock: RuntimeClock = RuntimeClock.System,
      llmPlanner: Option[LlmPlanner] = None
  ): RuntimeWorkflow =
    new RuntimeWorkflow(
      settings,
      stages(fx, settings, semantic),
      synthesizer,
      new QueryPlanner(fx.windows, settings.budgets, llmPlanner),
      clock
    )
}
