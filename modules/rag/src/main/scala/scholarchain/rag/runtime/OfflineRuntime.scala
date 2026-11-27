package scholarchain.rag.runtime

import scholarchain.storage.repo.{
  EntityLink,
  EntityLinkCache,
  EvidenceBundles,
  EvidenceIndex,
  KeyValueOps,
  LinkKind,
  QuerySessions
}
import scholarchain.storage.testkit.{FakeKeyValueTable, FakeObjectStore, RuntimeFixture}

/**
 * The local offline wiring (RAG.md section 13.12): the whole workflow over storage's in-memory
 * `RuntimeFixture` (S9-1), the deterministic synthesizer and no network. The fixture has no
 * entity-link cache, so one is filled here from its `Researcher` vertices: one `name:` link per
 * researcher, keyed by the normalized display name (two researchers with one name share a key,
 * which is how an ambiguous name is tested). The bundle, evidence index and trace go to fresh fakes
 * ([[OfflineRuntime.records]]) unless given. Placeholders only; nothing here is real data.
 */
object OfflineRuntime {

  val EntityLinkTable: String = "scholarchain-example-entity-link-cache"

  /** The fake `EvidenceBundle` table of the offline records (bundles and evidence index). */
  val EvidenceBundleTable: String = "scholarchain-example-evidence-bundle"

  /** The placeholder store root of large bundles (written to the fake object store only). */
  val StoreRoot: String = "s3://example-fixture-bucket/scholarchain"

  /**
   * Offline bundle, evidence-index and trace stores (R10-1): a fresh fake `EvidenceBundle` table
   * and object store, and the fixture's `QuerySession` fake for traces (`RuntimeFixture.traces`).
   * Pass `bundleTable` or `objects` to read the records back or to inject failures in tests.
   */
  def records(
      fx: RuntimeFixture,
      bundleTable: FakeKeyValueTable = new FakeKeyValueTable(EvidenceBundleTable),
      objects: FakeObjectStore = new FakeObjectStore
  ): RuntimeRecords = {
    val ops = KeyValueOps(bundleTable, fx.retrier)
    RuntimeRecords(
      new EvidenceBundles(ops, objects, fx.retrier, StoreRoot, 300000L, 100),
      new EvidenceIndex(ops, 300000L),
      fx.traces
    )
  }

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
      semantic: Option[SemanticContextStage],
      records: Option[RuntimeRecords] = None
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
      sessions = new QuerySessions(KeyValueOps(fx.sessionTable, fx.retrier), 300000L),
      records = Some(records.getOrElse(OfflineRuntime.records(fx)))
    )
  }

  /**
   * The workflow over the fixture (offline settings unless given), with the grammar planner only.
   * R10-2R (MIN-1, L9-7): this public wiring accepts no LLM planner. Its sixth parameter has the
   * type `None.type` and exists only so that existing callers that pass `None` positionally keep
   * compiling; it can hold no planner. The workflow is built with the public constructor, so it
   * refuses any LLM planner whatever the mode.
   */
  def workflow(
      fx: RuntimeFixture,
      settings: RuntimeSettings = RuntimeSettings(),
      semantic: Option[SemanticContextStage] = None,
      synthesizer: Synthesizer = DeterministicSynthesizer,
      clock: RuntimeClock = RuntimeClock.System,
      noLlmPlanner: None.type = None,
      records: Option[RuntimeRecords] = None
  ): RuntimeWorkflow =
    new RuntimeWorkflow(
      settings,
      stages(fx, settings, semantic, records),
      synthesizer,
      new QueryPlanner(fx.windows, settings.budgets),
      clock
    )

  /**
   * Test-only (R10-2R, MIN-1): the offline workflow with a scripted LLM planner, so the Phase 9
   * tests of the LLM path keep running on the in-memory fakes. Package-private: only code in
   * package `scholarchain.rag.runtime` reaches it (the rag tests, and a test file of the `tests`
   * project placed in that package); the services cannot. Offline mode only: in live mode the
   * workflow constructor refuses the planner with `LLM_PLANNER_DISABLED`
   * (`RuntimeConfigException`), as does every public construction in every mode.
   */
  private[runtime] def scriptedLlmWorkflow(
      fx: RuntimeFixture,
      llmPlanner: LlmPlanner,
      settings: RuntimeSettings = RuntimeSettings(),
      semantic: Option[SemanticContextStage] = None,
      synthesizer: Synthesizer = DeterministicSynthesizer,
      clock: RuntimeClock = RuntimeClock.System,
      records: Option[RuntimeRecords] = None
  ): RuntimeWorkflow =
    new RuntimeWorkflow(
      settings,
      stages(fx, settings, semantic, records),
      synthesizer,
      new QueryPlanner(fx.windows, settings.budgets, Some(llmPlanner)),
      clock,
      offlineScriptedLlm = true
    )
}
