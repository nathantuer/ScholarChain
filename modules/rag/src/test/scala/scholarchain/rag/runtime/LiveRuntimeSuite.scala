package scholarchain.rag.runtime

import java.time.Duration

import scala.collection.mutable

import munit.FunSuite
import scholarchain.core.model.{AnswerReasonCode, LoadTarget}
import scholarchain.rag.embed.{Descriptors, OfflineHashedEmbedder}
import scholarchain.rag.runtime.RuntimeTestFixture.*
import scholarchain.storage.embedding.*
import scholarchain.storage.ports.KeyValueTable
import scholarchain.storage.repo.{EntityLink, EntityLinkCache, KeyValueOps, LinkKind, StoreInstance}
import scholarchain.storage.retry.{Retrier, RetryPolicy}
import scholarchain.storage.testkit.{
  FakeKeyValueTable,
  FakeObjectStore,
  FakeVectorStore,
  RuntimeFixture
}
import scholarchain.storage.vectors.IndexSchemas
import software.amazon.awssdk.auth.credentials.AnonymousCredentialsProvider

/**
 * R13-1: the live composition over storage's in-memory fakes (the `LiveFactory` seam pattern): no
 * client is built, no AWS call, no model invocation. The fakes stand in for the adapters
 * `AwsRuntimeStores` provides; the sources are built exactly as `LiveRuntimeSources.of` builds them
 * from a table prefix.
 */
class LiveRuntimeSuite extends FunSuite {

  private val Prefix = "scholarchain-live"
  private val Root = "s3://live-store-bucket/scholarchain"
  private val retrier = Retrier.noWait(RetryPolicy.Default)

  /** The fake world of one live composition: tables by full name, objects, vectors. */
  final class World(prefix: String = Prefix, root: String = Root) {
    val fx: RuntimeFixture = build()
    val requested: mutable.ArrayBuffer[String] = mutable.ArrayBuffer.empty
    val tables: mutable.Map[String, FakeKeyValueTable] = mutable.Map.empty
    val objects = new FakeObjectStore
    val vectors = new FakeVectorStore
    def name(suffix: String): String = s"$prefix-$suffix"
    def table(suffix: String): KeyValueTable = {
      val n = name(suffix)
      requested += n
      tables.getOrElseUpdate(
        n,
        if (suffix == LiveRuntime.MetricCacheSuffix) fx.metricTable else new FakeKeyValueTable(n)
      )
    }
    // The entity-link cache of the live table, filled as the offline wiring fills its fake.
    locally {
      val cache =
        new EntityLinkCache(KeyValueOps(table(LiveRuntime.EntityLinkSuffix), retrier), 300000L, 20)
      fx.graph.snapshot.vertices.values.toVector
        .filter(_.label == "Researcher")
        .sortBy(_.id)
        .foreach { v =>
          val n = v.properties.getOrElse("displayName", v.id)
          EntityLink.nameKey(n).foreach { k =>
            cache.put(
              EntityLink(k, fx.graphRunId, v.id, "CLUSTERED", n, LinkKind.Name, Vector(v.id))
            )
          }
        }
      requested.clear()
    }
    val sources: LiveRuntimeSources = LiveRuntimeSources(
      graphRunId = fx.graphRunId,
      windows = fx.windows,
      policyVersion = fx.policyVersion,
      tables = fx.tables(),
      graph = Some(fx.graph),
      table = table,
      tableName = name,
      objects = objects,
      vectors = vectors,
      vectorStore = StoreInstance(LoadTarget.S3Vectors, "live-vector-bucket"),
      objectRetrier = retrier,
      dynamoDbRetrier = retrier,
      storeRoot = root,
      itemThresholdBytes = 300000L,
      entityLinkResultBound = 20,
      evidenceBundleResultBound = 100
    )
  }

  /** A factory of a scripted transport and a Titan-descriptor offline embedder; counts requests. */
  final class FakeFactory(replies: Vector[Either[ModelFailure, ModelReply]])
      extends LiveRuntimeFactory {
    val transports = mutable.ArrayBuffer.empty[BedrockSettings]
    val embedders = mutable.ArrayBuffer.empty[(String, Duration)]
    val scripted = new ScriptedTransport(replies)
    def transport(bedrock: BedrockSettings): ModelTransport = { transports += bedrock; scripted }
    def queryEmbedder(region: String, timeout: Duration): Embedder = {
      embedders += region -> timeout
      new Embedder {
        val descriptor: EmbeddingModelDescriptor = Descriptors.TitanV2
        def embed(texts: Vector[String], purpose: EmbedPurpose): Either[EmbedError, EmbedResult] =
          Right(
            EmbedResult(
              texts.map(t => OfflineHashedEmbedder.vector(t, Descriptors.Dimension).toOption.get),
              Some(texts.size.toLong),
              texts.map(_.length.toLong).sum
            )
          )
      }
    }
  }

  private val bedrock = BedrockSettings("example-live-model-id", "us-east-2", 2000, 0.0, 30)
  private val live = RuntimeSettings(SynthesisMode.Live, Some(bedrock))

  private def compose(
      w: World,
      settings: RuntimeSettings = RuntimeSettings(),
      f: FakeFactory = new FakeFactory(Vector(RuntimeTestSupport.ok("not json")))
  ) = LiveRuntime.compose(w.sources, settings, f, "us-west-2", RuntimeClock.fixed(Now))

  test("offline mode: the live stages answer over the configured tables, never the placeholders") {
    val w = new World
    val f = new FakeFactory(Vector())
    val rt = compose(w, f = f).fold(e => fail(e.toString), identity)
    assertEquals(rt.synthesizer, DeterministicSynthesizer)
    assert(f.transports.isEmpty && f.embedders.isEmpty, "offline: no transport, no embedder")
    assertEquals(rt.stages.semantic, None)
    assertEquals(rt.stages.graphRunId, w.fx.graphRunId)
    assertEquals(rt.stages.windows, w.fx.windows)
    assertEquals(rt.stages.metricPolicyVersions, Map("graph-policy" -> w.fx.policyVersion))
    val r = rt.workflow
      .run("Have Alice Archer and Bob Baker collaborated?", TraceId)
      .fold(e => fail(e.toString), identity)
    assert(r.answer.claims.nonEmpty, r.answer.answerText)
    assertEquals(r.answer.modelVersion, RuntimeArtifacts.DeterministicVersion)
    val used = w.requested.toSet
    assertEquals(
      used,
      Set(
        "scholarchain-live-entity-link-cache",
        "scholarchain-live-researcher-metric-cache",
        "scholarchain-live-query-session",
        "scholarchain-live-evidence-bundle"
      )
    )
    assert(used.intersect(LiveRuntime.OfflinePlaceholders).isEmpty)
    // The bundle and its index went to the live evidence-bundle table; trace and audit to sessions.
    assert(w.tables("scholarchain-live-evidence-bundle").snapshot.nonEmpty)
    assert(w.tables("scholarchain-live-query-session").snapshot.nonEmpty)
    assert(
      rt.records.bundles
        .get(r.bundle.queryId, r.bundle.bundleId)
        .toOption
        .flatten
        .exists(_.bundleId == r.bundle.bundleId)
    )
  }

  test("the offline wiring's placeholder tables and store root are refused on the live path") {
    def code(w: World) = compose(w).left.toOption.map(_.code)
    assertEquals(
      code(new World(prefix = "scholarchain-example")),
      Some(LiveRuntime.PlaceholderStoreCode)
    )
    assertEquals(
      code(new World(root = OfflineRuntime.StoreRoot)),
      Some(LiveRuntime.PlaceholderStoreCode)
    )
    assertEquals(
      code(new World(root = "s3://example-fixture-bucket/other")),
      Some(LiveRuntime.PlaceholderStoreCode)
    )
    val msg = compose(new World(prefix = "scholarchain-example")).left.toOption.get.message
    assert(msg.contains("scholarchain-example-entity-link-cache"), msg)
    assertEquals(LiveRuntime.placeholderNames(new World().sources), Vector())
  }

  test("live mode: the model synthesizer over the factory transport; a bad draft falls back") {
    val w = new World
    val f = new FakeFactory(Vector(RuntimeTestSupport.ok("not json")))
    val rt = compose(w, live, f).fold(e => fail(e.toString), identity)
    assert(rt.synthesizer.isInstanceOf[ModelSynthesizer])
    assertEquals(f.transports.toVector, Vector(bedrock))
    val r = rt.workflow
      .run("Have Alice Archer and Bob Baker collaborated?", TraceId)
      .fold(e => fail(e.toString), identity)
    // One attempt plus two retries of the invalid reply, then the deterministic fallback.
    assertEquals(f.scripted.calls, 3)
    assert(
      r.answer.reasonCodes.contains(AnswerReasonCode.ModelOutputInvalid),
      r.answer.reasonCodes.toString
    )
    assert(r.answer.claims.nonEmpty)
    assertEquals(r.audit.modelId, f.scripted.modelId)
  }

  test("live mode without a usable bedrock block, and the LLM planner, are refused at startup") {
    val w = new World
    assertEquals(
      compose(w, RuntimeSettings(SynthesisMode.Live, None)).left.toOption.map(_.code),
      Some(RuntimeSettings.InvalidConfigCode)
    )
    assertEquals(
      compose(w, RuntimeSettings(llmPlannerEnabled = true)).left.toOption.map(_.code),
      Some(RuntimeSettings.LlmPlannerDisabledCode)
    )
    assertEquals(
      LiveRuntime
        .synthesizer(
          RuntimeSettings(SynthesisMode.Live, Some(bedrock.copy(modelId = "<X>"))),
          new FakeFactory(Vector())
        )
        .left
        .toOption
        .map(_.code),
      Some(RuntimeSettings.InvalidConfigCode)
    )
  }

  private val semanticOn =
    RuntimeSettings(semantic = SemanticSettings(true, Vector("researcher-profile-v1")))

  test("semantic stage: off by default; on without stored bindings fails closed") {
    val w = new World
    val f = new FakeFactory(Vector())
    val r = compose(w, semanticOn, f)
    assertEquals(r.left.toOption.map(_.code), Some(LiveRuntime.SemanticNotReadyCode))
    assert(r.left.toOption.get.message.startsWith("INDEX_NOT_BOUND"), r.toString)
    // Offline synthesis has no bedrock block: the storage Region and the default bound are used.
    assertEquals(f.embedders.toVector, Vector(("us-west-2", Duration.ofSeconds(60))))
    assert(w.requested.contains("scholarchain-live-artifact-registry"))
  }

  test("semantic stage: bound indexes give a stage searched with the query embedder") {
    val w = new World
    IndexSchemas.all(Descriptors.Dimension).toOption.get.foreach(x => w.vectors.createIndex(x.spec))
    val bindings =
      new IndexBindings(KeyValueOps(w.table(LiveRuntime.ArtifactRegistrySuffix), retrier))
    assert(
      bindings
        .bind(w.sources.vectorStore, "researcher-profile-v1", w.fx.graphRunId, Descriptors.TitanV2)
        .isRight
    )
    val f = new FakeFactory(Vector(RuntimeTestSupport.ok("not json")))
    val settings = live.copy(semantic = semanticOn.semantic)
    val rt = compose(w, settings, f).fold(e => fail(e.toString), identity)
    assert(rt.stages.semantic.isDefined)
    // Live synthesis: the query embedder uses bedrock.region and its API call bound.
    assertEquals(f.embedders.toVector, Vector(("us-east-2", Duration.ofSeconds(30))))
    // A binding of another graph run is refused.
    val other = new World
    new IndexBindings(KeyValueOps(other.table(LiveRuntime.ArtifactRegistrySuffix), retrier))
      .bind(
        other.sources.vectorStore,
        "researcher-profile-v1",
        "run1:00000000-0000-4000-8000-0000000000e1",
        Descriptors.TitanV2
      )
    assertEquals(
      compose(other, settings, f).left.toOption.map(_.message.takeWhile(_ != ':')),
      Some("BINDING_MISMATCH")
    )
  }

  test("credentials (H13-13): the AWS factory takes a provider and builds no client") {
    val f = LiveRuntimeFactory.aws(AnonymousCredentialsProvider.create())
    assertEquals(f.transport(bedrock).modelId, "example-live-model-id")
    assertEquals(
      f.queryEmbedder("us-east-2", Duration.ofSeconds(5)).descriptor,
      Descriptors.TitanV2
    )
    val t = new BedrockConverseTransport(bedrock, AnonymousCredentialsProvider.create())
    assertEquals(t.modelId, bedrock.modelId)
  }

  test("embedder Region and bound: placeholders and out-of-range values are not used") {
    assertEquals(LiveRuntime.embedderRegion(RuntimeSettings(), "eu-west-1"), "eu-west-1")
    assertEquals(
      LiveRuntime
        .embedderRegion(RuntimeSettings(bedrock = Some(bedrock.copy(region = "<R>"))), "eu-west-1"),
      "eu-west-1"
    )
    assertEquals(LiveRuntime.embedderRegion(live, "eu-west-1"), "us-east-2")
    assertEquals(
      LiveRuntime.embedderTimeout(
        RuntimeSettings(bedrock = Some(bedrock.copy(apiCallTimeoutSeconds = 0)))
      ),
      Duration.ofSeconds(60)
    )
  }

  // ---- configuration: semantic block and the narrow environment override

  private def conf(body: String) = s"scholarchain.rag.runtime {\n$body\n}"
  private val liveConf = conf(
    """mode = "live"
      |bedrock { model-id = "<BEDROCK_MODEL_ID>", region = "<AWS_REGION>", max-tokens = 2000,
      |  temperature = 0.0, api-call-timeout-seconds = 30 }""".stripMargin
  )

  test("semantic keys parse; an unknown or repeated index and an empty list are refused") {
    val s = RuntimeSettings.parse(
      conf("semantic { enabled = true, indexes = [\"researcher-profile-v1\"] }")
    )
    assertEquals(s.map(_.semantic), Right(SemanticSettings(true, Vector("researcher-profile-v1"))))
    assertEquals(RuntimeSettings.parse(conf("")).map(_.semantic), Right(SemanticSettings()))
    def err(b: String) = RuntimeSettings.parse(conf(b)).left.toOption.getOrElse("")
    assert(err("semantic { enabled = true, indexes = [\"x-v9\"] }").contains("must be among"))
    assert(err("semantic { enabled = true, indexes = [] }").contains("at least one index"))
    assert(
      err(
        "semantic { enabled = true, indexes = [\"researcher-profile-v1\", \"researcher-profile-v1\"] }"
      )
        .contains("twice")
    )
    assert(err("semantic { other = 1 }").contains("unknown keys"))
    assertEquals(
      RuntimeSettings.parse(conf("semantic { enabled = false, indexes = [\"x\"] }")).isRight,
      true
    )
  }

  test("environment override: model ID and Region only, validated, never echoed") {
    val env = Map(
      RuntimeSettings.BedrockModelIdEnv -> "us.example.model-v1:0",
      RuntimeSettings.BedrockRegionEnv -> "us-east-2",
      "SCHOLARCHAIN_RAG_BEDROCK_TEMPERATURE" -> "0.9"
    )
    // Without the override the placeholders refuse live mode; with it the configuration is usable.
    assert(RuntimeSettings.load(liveConf).isLeft)
    val s = RuntimeSettings.load(liveConf, env).fold(e => fail(e.toString), identity)
    assertEquals(
      s.bedrock.map(b => (b.modelId, b.region, b.temperature)),
      Some(("us.example.model-v1:0", "us-east-2", 0.0))
    )
    val arn = "arn:aws:bedrock:us-east-2:000000000000:inference-profile/us.example.model-v1:0"
    assertEquals(
      RuntimeSettings
        .parse(
          liveConf,
          Map(
            RuntimeSettings.BedrockModelIdEnv -> arn,
            RuntimeSettings.BedrockRegionEnv -> "us-east-2"
          )
        )
        .map(_.bedrock.get.modelId),
      Right(arn)
    )
    val bad =
      RuntimeSettings.load(liveConf, Map(RuntimeSettings.BedrockModelIdEnv -> "bad id; drop"))
    assertEquals(bad.left.toOption.map(_.code), Some(RuntimeSettings.InvalidConfigCode))
    assert(bad.left.toOption.get.message.contains("SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID is malformed"))
    assert(!bad.left.toOption.get.message.contains("drop"))
    assert(
      RuntimeSettings.parse(liveConf, Map(RuntimeSettings.BedrockRegionEnv -> "US-EAST-2")).isLeft
    )
    // No bedrock block to override: refused, not silently ignored.
    assert(
      RuntimeSettings
        .parse(conf(""), Map(RuntimeSettings.BedrockModelIdEnv -> "m"))
        .left
        .toOption
        .exists(_.contains("no bedrock block"))
    )
    // Empty variables change nothing; the LLM planner check still comes first.
    assertEquals(
      RuntimeSettings.parse(conf(""), Map(RuntimeSettings.BedrockModelIdEnv -> "")).isRight,
      true
    )
    assertEquals(
      RuntimeSettings.load(conf("planner.llm-enabled = true"), env).left.toOption.map(_.code),
      Some(RuntimeSettings.LlmPlannerDisabledCode)
    )
  }
}
