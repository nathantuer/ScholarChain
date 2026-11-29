package scholarchain.rag.runtime

import java.time.Duration

import scala.util.control.NonFatal

import scholarchain.rag.context.SemanticContextRetriever
import scholarchain.rag.embed.BedrockTitanEmbedder
import scholarchain.storage.aws.{AwsClients, AwsRuntimeStores}
import scholarchain.storage.embedding.{Embedder, IndexBindings, RetrievalBinding, SemanticRetrieval}
import scholarchain.storage.ports.{GraphQuery, KeyValueTable, ObjectStore, VectorStore}
import scholarchain.storage.repo.{
  EntityLinkCache,
  EvidenceBundles,
  EvidenceIndex,
  ExecutionTraces,
  KeyValueOps,
  QueryAudits,
  QuerySessions,
  ResearcherMetricCache,
  StoreInstance
}
import scholarchain.storage.retry.Retrier
import scholarchain.storage.runtime.{
  ExactRankings,
  GraphAnalyticsReads,
  GraphTableReader,
  LiveGraphRun
}
import scholarchain.storage.testkit.RuntimeFixture
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider

/**
 * What the live composition reads and writes (R13-1, RAG.md section 13.15): the opened, verified
 * graph run (ID, windows, policy version, table reader) and the configured stores. Production
 * values come from storage's `AwsRuntimeStores` and `LiveGraphRun` ([[LiveRuntimeSources.of]]);
 * tests build it from storage's in-memory fakes. `table` maps a table suffix (STORAGE.md section 4,
 * for example `entity-link-cache`) to its port, and `tableName` to its full name
 * `<prefix>-<suffix>`. Provenance: every evidence item the stages build names `graphRunId` and the
 * table rows' files.
 */
final case class LiveRuntimeSources(
    graphRunId: String,
    windows: Vector[String],
    policyVersion: String,
    tables: GraphTableReader,
    graph: Option[GraphQuery],
    table: String => KeyValueTable,
    tableName: String => String,
    objects: ObjectStore,
    vectors: VectorStore,
    vectorStore: StoreInstance,
    objectRetrier: Retrier,
    dynamoDbRetrier: Retrier,
    storeRoot: String,
    itemThresholdBytes: Long,
    entityLinkResultBound: Int,
    evidenceBundleResultBound: Int
)

object LiveRuntimeSources {

  /**
   * The sources of one opened graph run over the live stores: tables `<prefix>-<suffix>`, the S3
   * store root, the S3 Vectors bucket, the configured retry policies, item threshold and result
   * bounds. `useNeptune = false` leaves the graph reads to the run's tables (no Neptune client is
   * ever built then). Building the sources sends no request and builds no client.
   */
  def of(
      stores: AwsRuntimeStores,
      run: LiveGraphRun,
      useNeptune: Boolean = true
  ): LiveRuntimeSources = {
    val s = stores.settings
    LiveRuntimeSources(
      graphRunId = run.graphRunId,
      windows = run.windowLabels,
      policyVersion = run.policyVersion,
      tables = run.tables,
      graph = Option.when(useNeptune)(stores.graph),
      table = stores.table,
      tableName = s.tableName,
      objects = stores.objects,
      vectors = stores.vectors,
      vectorStore = stores.vectorStore,
      objectRetrier = stores.retrier,
      dynamoDbRetrier = stores.dynamoDbRetrier,
      storeRoot = s.storeRoot,
      itemThresholdBytes = s.itemInlineThresholdBytes.toLong,
      entityLinkResultBound = s.entityLinkResultBound,
      evidenceBundleResultBound = s.evidenceBundleResultBound
    )
  }
}

/**
 * The live model and query-embedding adapters (R13-1; the `LiveFactory` seam pattern of the CLIs).
 * [[LiveRuntimeFactory.aws]] builds the Bedrock Converse transport and the Titan V2 query embedder
 * with one credentials provider (H13-13); tests pass a scripted transport and an offline embedder,
 * so no test builds a client or contacts AWS.
 */
trait LiveRuntimeFactory {
  def transport(bedrock: BedrockSettings): ModelTransport
  def queryEmbedder(region: String, timeout: Duration): Embedder
}

object LiveRuntimeFactory {

  /**
   * The AWS adapters with `credentials` (in ECS the container provider of the task role, from
   * `AwsClients.credentialsProvider` with `credentials = container`; never the SDK default chain).
   * Clients are built lazily on first call; building the factory sends nothing.
   */
  def aws(credentials: AwsCredentialsProvider): LiveRuntimeFactory =
    new LiveRuntimeFactory {
      def transport(bedrock: BedrockSettings): ModelTransport =
        new BedrockConverseTransport(bedrock, credentials)
      def queryEmbedder(region: String, timeout: Duration): Embedder =
        new BedrockTitanEmbedder(BedrockTitanEmbedder.live(credentials, region, timeout))
    }
}

/** One composed live runtime: its sources, stages, records, synthesizer and the workflow. */
final case class LiveRuntime(
    sources: LiveRuntimeSources,
    stages: RuntimeStages,
    records: RuntimeRecords,
    synthesizer: Synthesizer,
    workflow: RuntimeWorkflow
)

/**
 * The live counterpart of [[OfflineRuntime]] (R13-1, RAG.md section 13.15): the runtime stages over
 * the configured DynamoDB tables, S3 store root, S3 Vectors bucket, Neptune and the opened graph
 * run, never over the offline placeholders. Every step fails closed with a typed
 * [[RuntimeConfigError]]:
 *
 *   - `OFFLINE_PLACEHOLDER_STORE`: a table name or the store root is one of the offline wiring's
 *     placeholders ([[OfflineRuntime]], storage's `RuntimeFixture`);
 *   - `SEMANTIC_NOT_READY`: `semantic.enabled = true` but an index has no stored binding for this
 *     graph run and the query model (storage's `checkBindings`);
 *   - the workflow's own startup codes (`LLM_PLANNER_DISABLED`, `INVALID_RUNTIME_CONFIG`).
 *
 * Synthesis follows `mode`: `offline` keeps the [[DeterministicSynthesizer]] (no model call);
 * `live` wires the [[ModelSynthesizer]] over the factory's transport (Bedrock Converse). The query
 * planner is the grammar planner only (L9-7).
 */
object LiveRuntime {

  val EntityLinkSuffix: String = "entity-link-cache"
  val MetricCacheSuffix: String = "researcher-metric-cache"
  val QuerySessionSuffix: String = "query-session"
  val EvidenceBundleSuffix: String = "evidence-bundle"
  val ArtifactRegistrySuffix: String = "artifact-registry"

  val PlaceholderStoreCode: String = "OFFLINE_PLACEHOLDER_STORE"
  val SemanticNotReadyCode: String = "SEMANTIC_NOT_READY"

  /** The offline wiring's placeholder names, refused on the live path. */
  val OfflinePlaceholders: Set[String] = Set(
    OfflineRuntime.EntityLinkTable,
    OfflineRuntime.EvidenceBundleTable,
    OfflineRuntime.StoreRoot,
    RuntimeFixture.MetricTableName,
    RuntimeFixture.SessionTableName
  )

  private val Suffixes =
    Vector(EntityLinkSuffix, MetricCacheSuffix, QuerySessionSuffix, EvidenceBundleSuffix)

  /** The live table names and store root that equal an offline placeholder (empty when none). */
  def placeholderNames(src: LiveRuntimeSources): Vector[String] =
    (Suffixes.map(src.tableName) :+ src.storeRoot.stripSuffix("/")).filter(n =>
      OfflinePlaceholders.contains(n) || n.startsWith("s3://example-fixture-bucket")
    )

  private def checked(src: LiveRuntimeSources): Either[RuntimeConfigError, Unit] =
    placeholderNames(src) match {
      case Vector() => Right(())
      case ns =>
        Left(
          RuntimeConfigError(
            PlaceholderStoreCode,
            s"the live runtime refuses the offline placeholder store(s): ${ns.mkString(", ")}"
          )
        )
    }

  private def ops(src: LiveRuntimeSources, suffix: String): KeyValueOps =
    KeyValueOps(src.table(suffix), src.dynamoDbRetrier)

  /**
   * The bundle, evidence-index and trace stores: bundles and the index in
   * `<prefix>-evidence-bundle` (large bundles under the store root, `reports/evidence-bundles/`),
   * traces in `<prefix>-query-session` (STORAGE.md sections 4.4, 18.4, 18.5).
   */
  def records(src: LiveRuntimeSources): Either[RuntimeConfigError, RuntimeRecords] =
    checked(src).map { _ =>
      val bundles = ops(src, EvidenceBundleSuffix)
      RuntimeRecords(
        new EvidenceBundles(
          bundles,
          src.objects,
          src.objectRetrier,
          src.storeRoot.stripSuffix("/"),
          src.itemThresholdBytes,
          src.evidenceBundleResultBound
        ),
        new EvidenceIndex(bundles, src.itemThresholdBytes),
        new ExecutionTraces(ops(src, QuerySessionSuffix), src.itemThresholdBytes)
      )
    }

  /**
   * The read stages of the graph run: [[ResearcherResolver]] over `<prefix>-entity-link-cache`,
   * [[CollaborationMetrics]] over the run's tables and `<prefix>-researcher-metric-cache`,
   * [[PathFinder]], [[CommunityAnalyst]], audits and sessions in `<prefix>-query-session`, and the
   * given records and semantic stage.
   */
  def stages(
      src: LiveRuntimeSources,
      settings: RuntimeSettings,
      semantic: Option[SemanticContextStage],
      records: RuntimeRecords
  ): Either[RuntimeConfigError, RuntimeStages] =
    checked(src).flatMap { _ =>
      try {
        val b = settings.budgets
        val analytics = new GraphAnalyticsReads(src.tables, src.graph)
        val metricCache =
          new ResearcherMetricCache(ops(src, MetricCacheSuffix), src.itemThresholdBytes)
        val metricTable = src.tableName(MetricCacheSuffix)
        val links =
          new EntityLinkCache(
            ops(src, EntityLinkSuffix),
            src.itemThresholdBytes,
            src.entityLinkResultBound
          )
        val sessions = ops(src, QuerySessionSuffix)
        Right(
          RuntimeStages(
            graphRunId = src.graphRunId,
            windows = src.windows,
            metricPolicyVersions = Map("graph-policy" -> src.policyVersion),
            resolver = new ResearcherResolver(links, analytics, src.graph, src.graphRunId),
            metrics = new CollaborationMetrics(
              new ExactRankings(
                src.tables,
                src.graph,
                metricCache,
                metricTable,
                b.rankingCandidateCap
              ),
              metricCache,
              metricTable,
              analytics,
              src.graph,
              src.graphRunId,
              b
            ),
            paths = new PathFinder(analytics, src.graph, src.graphRunId, b),
            communities = new CommunityAnalyst(analytics, src.graph, src.graphRunId, b),
            analytics = analytics,
            semantic = semantic,
            audits = new QueryAudits(sessions, src.itemThresholdBytes),
            sessions = new QuerySessions(sessions, src.itemThresholdBytes),
            records = Some(records)
          )
        )
      } catch {
        case NonFatal(e) =>
          Left(
            RuntimeConfigError(
              RuntimeSettings.InvalidConfigCode,
              s"live stages: ${e.getClass.getSimpleName}"
            )
          )
      }
    }

  /**
   * The synthesizer of `mode` (RAG.md section 13.7): `offline` the deterministic synthesizer (the
   * factory is not called), `live` the model synthesizer over `factory.transport(bedrock)` with the
   * configured temperature. Settings that fail [[RuntimeSettings.startupCheck]] are refused.
   */
  def synthesizer(
      settings: RuntimeSettings,
      factory: LiveRuntimeFactory
  ): Either[RuntimeConfigError, Synthesizer] =
    RuntimeSettings.startupCheck(settings).flatMap { s =>
      (s.mode, s.bedrock) match {
        case (SynthesisMode.Offline, _) => Right(DeterministicSynthesizer)
        case (SynthesisMode.Live, Some(b)) =>
          Right(new ModelSynthesizer(factory.transport(b), b.temperature))
        case (SynthesisMode.Live, None) =>
          Left(
            RuntimeConfigError(
              RuntimeSettings.InvalidConfigCode,
              "mode = live requires the bedrock block"
            )
          )
      }
    }

  /** The Region of the query embedder: `bedrock.region` when set, else the storage Region. */
  def embedderRegion(settings: RuntimeSettings, storageRegion: String): String =
    settings.bedrock.map(_.region).filterNot(RuntimeSettings.isPlaceholder).getOrElse(storageRegion)

  /** The query embedder's API call bound: `bedrock.api-call-timeout-seconds`, else 60 s. */
  def embedderTimeout(settings: RuntimeSettings): Duration =
    settings.bedrock
      .map(_.apiCallTimeoutSeconds)
      .filter(n => n >= 1 && n <= 300)
      .fold(AwsClients.DefaultApiCallTimeout)(n => Duration.ofSeconds(n.toLong))

  /**
   * The semantic-context stage (RAG.md section 7) when `semantic.enabled`, else `None` (the
   * embedder is not asked for). The stage embeds the query with `embedder` and searches the
   * configured indexes through storage's `SemanticRetrieval` on the S3 Vectors bucket, bound to
   * this graph run and the embedder's model version. Before it is used, every index's stored
   * binding (`<prefix>-artifact-registry`, `IndexBindings`) must name this graph run and model
   * (`SEMANTIC_NOT_READY` otherwise: fail closed, never a stage over unbound vectors).
   */
  def semanticStage(
      src: LiveRuntimeSources,
      settings: RuntimeSettings,
      embedder: => Embedder
  ): Either[RuntimeConfigError, Option[SemanticContextStage]] =
    if (!settings.semantic.enabled) Right(None)
    else
      checked(src).flatMap { _ =>
        val e = embedder
        val indexes = settings.semantic.indexes
        val retrieval = new SemanticRetrieval(
          src.vectors,
          src.objects,
          src.objectRetrier,
          e.descriptor.dimension,
          indexes.map(i => RetrievalBinding(i, e.descriptor.version, src.graphRunId))
        )
        retrieval
          .checkBindings(
            src.vectorStore,
            new IndexBindings(ops(src, ArtifactRegistrySuffix))
          )
          .left
          .map(r => RuntimeConfigError(SemanticNotReadyCode, s"${r.code}: ${r.detail}"))
          .map { _ =>
            val retriever = new SemanticContextRetriever(e, retrieval)
            Some(new SemanticContextStage(retriever.retrieve, indexes, settings.budgets))
          }
      }

  /**
   * The whole live runtime over `src`: records, the semantic stage (when enabled; its embedder from
   * `factory.queryEmbedder(embedderRegion, embedderTimeout)`), the stages, the synthesizer of
   * `mode`, and the workflow (`RuntimeWorkflow.create`, grammar planner only).
   */
  def compose(
      src: LiveRuntimeSources,
      settings: RuntimeSettings,
      factory: LiveRuntimeFactory,
      storageRegion: String,
      clock: RuntimeClock = RuntimeClock.System
  ): Either[RuntimeConfigError, LiveRuntime] =
    for {
      s <- RuntimeSettings.startupCheck(settings)
      recs <- records(src)
      sem <- semanticStage(
        src,
        s,
        factory.queryEmbedder(embedderRegion(s, storageRegion), embedderTimeout(s))
      )
      st <- stages(src, s, sem, recs)
      syn <- synthesizer(s, factory)
      wf <- RuntimeWorkflow.create(s, st, syn, new QueryPlanner(src.windows, s.budgets), clock)
    } yield LiveRuntime(src, st, recs, syn, wf)

  /**
   * The production composition (services): [[compose]] over [[LiveRuntimeSources.of]] with the AWS
   * factory on the storage settings' credentials mode (`credentials = container` in ECS, H13-13).
   * Building it sends no request beyond the semantic binding check (DynamoDB `GetItem`, only when
   * `semantic.enabled`); model and embedding calls happen per query.
   */
  def aws(
      stores: AwsRuntimeStores,
      run: LiveGraphRun,
      settings: RuntimeSettings,
      useNeptune: Boolean = true,
      clock: RuntimeClock = RuntimeClock.System
  ): Either[RuntimeConfigError, LiveRuntime] =
    compose(
      LiveRuntimeSources.of(stores, run, useNeptune),
      settings,
      LiveRuntimeFactory.aws(AwsClients.credentialsProvider(stores.settings)),
      stores.settings.region,
      clock
    )
}
