package scholarchain.rag.runtime

import scala.jdk.CollectionConverters.*
import scala.util.Try

import com.typesafe.config.{Config, ConfigFactory, ConfigResolveOptions}

/**
 * Budgets of one runtime query (RAG.md section 13.9). Every bound is enforced; reaching one adds
 * `BUDGET_EXCEEDED` to the answer (the work is cut, never silently).
 *
 * @param contextChars
 *   largest synthesis prompt (characters) sent to a model; larger is never sent.
 * @param maxEvidenceItems
 *   largest evidence bundle; items beyond it are dropped in the builder's priority order.
 * @param maxOutputTokens
 *   `maxTokens` of a model call.
 * @param maxRetries
 *   retries of malformed structured output (at most 2, the `StructuredOutputPolicy`).
 * @param stageTimeoutMs
 *   per-stage time budget (milliseconds); a stage that ends past its budget adds `BUDGET_EXCEEDED`
 *   and the optional stages after it are skipped.
 * @param totalTimeoutMs
 *   whole-query budget; optional stages (semantic context) are skipped once it is spent.
 * @param maxHops
 *   largest path search (1..3, core `PlanParameters.MaxHopsLimit`).
 * @param defaultLimit
 *   ranking size when the question names none.
 * @param neighbourLimit
 *   most direct coauthors listed (Q1 variant rounded up; cut in Scala).
 * @param rankingCandidateCap
 *   storage's exact-ranking candidate cap (1..5,000).
 * @param maxClaims
 *   most drafted claims.
 * @param maxSupportingWorks
 *   most supporting works per coauthor edge shown (titles read with W2).
 * @param maxCrossCommunityEdges
 *   most neighbouring communities listed per community.
 * @param semanticTopK
 *   semantic hits requested.
 * @param semanticCharBudget
 *   characters of semantic excerpts kept.
 */
final case class RuntimeBudgets(
    contextChars: Int = 24000,
    maxEvidenceItems: Int = 200,
    maxOutputTokens: Int = 2000,
    maxRetries: Int = 2,
    stageTimeoutMs: Long = 10000L,
    totalTimeoutMs: Long = 60000L,
    maxHops: Int = 3,
    defaultLimit: Int = 10,
    neighbourLimit: Int = 25,
    rankingCandidateCap: Int = 5000,
    maxClaims: Int = 60,
    maxSupportingWorks: Int = 5,
    maxCrossCommunityEdges: Int = 5,
    semanticTopK: Int = 5,
    semanticCharBudget: Int = 4000
) {

  /** Every violated bound (empty when the budgets are usable). */
  def errors: Vector[String] = Vector(
    Option.when(contextChars < 1000)("contextChars must be at least 1000"),
    Option.when(maxEvidenceItems < 1 || maxEvidenceItems > 1000)(
      "maxEvidenceItems must be in 1..1000"
    ),
    Option.when(maxOutputTokens < 1 || maxOutputTokens > 8000)(
      "maxOutputTokens must be in 1..8000"
    ),
    Option.when(maxRetries < 0 || maxRetries > StructuredOutputPolicy.MaxRetries)(
      s"maxRetries must be in 0..${StructuredOutputPolicy.MaxRetries}"
    ),
    Option.when(stageTimeoutMs < 1)("stageTimeoutMs must be positive"),
    Option.when(totalTimeoutMs < stageTimeoutMs)("totalTimeoutMs must be at least stageTimeoutMs"),
    Option.when(maxHops < 1 || maxHops > 3)("maxHops must be in 1..3"),
    Option.when(defaultLimit < 1 || defaultLimit > 100)("defaultLimit must be in 1..100"),
    Option.when(neighbourLimit < 1 || neighbourLimit > 100)("neighbourLimit must be in 1..100"),
    Option.when(rankingCandidateCap < 1 || rankingCandidateCap > 5000)(
      "rankingCandidateCap must be in 1..5000"
    ),
    Option.when(maxClaims < 1 || maxClaims > 500)("maxClaims must be in 1..500"),
    Option.when(maxSupportingWorks < 0 || maxSupportingWorks > 20)(
      "maxSupportingWorks must be in 0..20"
    ),
    Option.when(maxCrossCommunityEdges < 0 || maxCrossCommunityEdges > 100)(
      "maxCrossCommunityEdges must be in 0..100"
    ),
    Option.when(semanticTopK < 1 || semanticTopK > 100)("semanticTopK must be in 1..100"),
    Option.when(semanticCharBudget < 1)("semanticCharBudget must be positive")
  ).flatten
}

/** Which synthesizer answers (RAG.md section 13.7). `Live` calls Bedrock; never the default. */
enum SynthesisMode(val wire: String) {
  case Offline extends SynthesisMode("offline")
  case Live extends SynthesisMode("live")
}

/**
 * Bedrock Converse settings (human decision H9-1: Claude Haiku 4.5, configurable). Every value
 * comes from configuration; the example file holds placeholders only (`<BEDROCK_MODEL_ID>`), and
 * model availability is unverified, so no model ID is asserted anywhere in code.
 */
final case class BedrockSettings(
    modelId: String,
    region: String,
    maxTokens: Int,
    temperature: Double,
    apiCallTimeoutSeconds: Int
) {
  def errors: Vector[String] = Vector(
    Option.when(RuntimeSettings.isPlaceholder(modelId) || modelId.strip().isEmpty)(
      "bedrock.model-id is a placeholder"
    ),
    Option.when(modelId.startsWith("fake-"))("bedrock.model-id must not start with fake-"),
    Option.when(RuntimeSettings.isPlaceholder(region) || region.strip().isEmpty)(
      "bedrock.region is a placeholder"
    ),
    Option.when(maxTokens < 1 || maxTokens > 8000)("bedrock.max-tokens must be in 1..8000"),
    Option.when(temperature < 0.0 || temperature > 1.0)("bedrock.temperature must be in 0..1"),
    Option.when(apiCallTimeoutSeconds < 1 || apiCallTimeoutSeconds > 300)(
      "bedrock.api-call-timeout-seconds must be in 1..300"
    )
  ).flatten
}

/**
 * Runtime configuration (RAG.md section 13.9). `mode = offline` is the default and needs no Bedrock
 * values; `mode = live` requires every Bedrock value to be set (no placeholder) and is not
 * authorized in Phase 9. `llmPlannerEnabled = true` is refused in every mode (R10-1, L9-7, G9-14):
 * startup fails with the typed error `LLM_PLANNER_DISABLED` until the human enables the live
 * planner in a later phase.
 */
final case class RuntimeSettings(
    mode: SynthesisMode = SynthesisMode.Offline,
    bedrock: Option[BedrockSettings] = None,
    budgets: RuntimeBudgets = RuntimeBudgets(),
    llmPlannerEnabled: Boolean = false,
    semantic: SemanticSettings = SemanticSettings()
) {
  def errors: Vector[String] =
    budgets.errors ++ (mode match {
      case SynthesisMode.Offline => Vector.empty
      case SynthesisMode.Live =>
        bedrock.fold(Vector("mode = live requires the bedrock block"))(_.errors)
    }) ++ semantic.errors ++
      Option.when(llmPlannerEnabled)(RuntimeSettings.LlmPlannerDisabledMessage).toVector
}

/**
 * The semantic-context stage of the live composition (R13-1, `LiveRuntime.semanticStage`): off by
 * default (`semantic.enabled = false`, the stage is absent and answers carry no descriptive
 * context). When on, `semantic.indexes` names one or more of storage's S3 Vectors index schemas,
 * each at most once; the stage embeds the query with Titan V2 and searches those indexes.
 */
final case class SemanticSettings(
    enabled: Boolean = false,
    indexes: Vector[String] = Vector.empty
) {

  def errors: Vector[String] =
    if (!enabled) Vector.empty
    else {
      val known = SemanticSettings.knownIndexes
      Vector(
        Option.when(indexes.isEmpty)(
          "semantic.indexes must name at least one index when semantic.enabled = true"
        ),
        Option.when(indexes.distinct.size != indexes.size)("semantic.indexes lists an index twice"),
        Option.when(indexes.exists(i => !known.contains(i)))(
          s"semantic.indexes must be among ${known.toVector.sorted.mkString(", ")}"
        )
      ).flatten
    }
}

object SemanticSettings {

  /** Storage's index schema names at the Titan V2 dimension. */
  def knownIndexes: Set[String] =
    scholarchain.storage.vectors.IndexSchemas
      .all(scholarchain.rag.embed.Descriptors.Dimension)
      .toOption
      .toVector
      .flatten
      .map(_.name)
      .toSet
}

object RuntimeSettings {

  /** Error code of a configuration that enables the LLM planner (R10-1, L9-7). */
  val LlmPlannerDisabledCode: String = "LLM_PLANNER_DISABLED"

  /** Error code of a configuration that does not parse or validate. */
  val InvalidConfigCode: String = "INVALID_RUNTIME_CONFIG"

  /** The fixed message of `planner.llm-enabled = true` (R10-1, L9-7, G9-14). */
  val LlmPlannerDisabledMessage: String =
    "planner.llm-enabled = true is refused in every mode: the live LLM planner stays disabled " +
      "until the human enables it in a later phase (L9-7)"

  /**
   * The startup check of settings built in code (R10-1): `LLM_PLANNER_DISABLED` when the LLM
   * planner is enabled (checked first, in every mode), `INVALID_RUNTIME_CONFIG` for any other
   * violated bound.
   */
  def startupCheck(s: RuntimeSettings): Either[RuntimeConfigError, RuntimeSettings] =
    if (s.llmPlannerEnabled)
      Left(RuntimeConfigError(LlmPlannerDisabledCode, LlmPlannerDisabledMessage))
    else if (s.errors.nonEmpty) Left(RuntimeConfigError(InvalidConfigCode, s.errors.mkString("; ")))
    else Right(s)

  /**
   * [[parse]] with a typed error for startup (R10-1): `LLM_PLANNER_DISABLED` whenever the
   * configuration sets `planner.llm-enabled = true`, whatever else it holds; otherwise
   * `INVALID_RUNTIME_CONFIG` with the parse error.
   */
  def load(text: String): Either[RuntimeConfigError, RuntimeSettings] = load(text, Map.empty)

  /**
   * [[load]] with the narrow environment override (R13-1, [[BedrockModelIdEnv]] and
   * [[BedrockRegionEnv]] only; see [[withEnvironment]]). `env` is injected: the process environment
   * is never read here (the caller passes `sys.env` in production).
   */
  def load(text: String, env: Map[String, String]): Either[RuntimeConfigError, RuntimeSettings] = {
    val llmEnabled =
      Try(ConfigFactory.parseString(text).resolve(ConfigResolveOptions.noSystem())).toOption
        .exists { c =>
          val k = "scholarchain.rag.runtime.planner.llm-enabled"
          Try(c.hasPath(k) && c.getBoolean(k)).getOrElse(false)
        }
    if (llmEnabled) Left(RuntimeConfigError(LlmPlannerDisabledCode, LlmPlannerDisabledMessage))
    else parse(text, env).left.map(RuntimeConfigError(InvalidConfigCode, _))
  }

  /**
   * The environment variable that overrides `bedrock.model-id` (R13-1): the deployment passes the
   * Bedrock model or inference-profile ID here (Terraform task environment), so no account-specific
   * ID is written into the image's configuration. Non-secret.
   */
  val BedrockModelIdEnv: String = "SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID"

  /** The environment variable that overrides `bedrock.region` (R13-1). Non-secret. */
  val BedrockRegionEnv: String = "SCHOLARCHAIN_RAG_BEDROCK_REGION"

  private val ModelIdPattern = "^[A-Za-z0-9][A-Za-z0-9:._/-]{0,2047}$".r
  private val RegionPattern = "^[a-z]{2}(-[a-z]+)+-[0-9]$".r

  /**
   * Applies the environment override (R13-1) to a parsed configuration: only [[BedrockModelIdEnv]]
   * (onto `bedrock.model-id`) and [[BedrockRegionEnv]] (onto `bedrock.region`) are read; every
   * other variable is ignored and every other key keeps the strict parsing. A set variable must be
   * well formed (model or inference-profile ID characters `A-Z a-z 0-9 : . _ / -`, at most 2,048; a
   * lower-case Region name), and it needs a `bedrock` block to override; errors never repeat the
   * value. An unset or empty variable changes nothing.
   */
  def withEnvironment(root: Config, env: Map[String, String]): Either[String, Config] = {
    val block = "scholarchain.rag.runtime.bedrock"
    val set = Vector(
      (BedrockModelIdEnv, "model-id", ModelIdPattern),
      (BedrockRegionEnv, "region", RegionPattern)
    ).flatMap((name, key, rx) => env.get(name).filter(_.nonEmpty).map(v => (name, key, rx, v)))
    set.find((_, _, rx, v) => !rx.matches(v)) match {
      case Some((name, _, _, _)) => Left(s"$name is malformed")
      case None if set.nonEmpty && !Try(root.hasPath(block)).getOrElse(false) =>
        Left(s"${set.head._1} is set but the configuration has no bedrock block")
      case None =>
        Right(set.foldLeft(root) { case (c, (_, key, _, v)) =>
          c.withValue(s"$block.$key", com.typesafe.config.ConfigValueFactory.fromAnyRef(v))
        })
    }
  }

  /** A `<...>` placeholder value of the example file. */
  def isPlaceholder(v: String): Boolean = v.strip().startsWith("<") && v.strip().endsWith(">")

  private val SecretWords = Vector("secret", "token", "password", "credential", "apikey", "api-key")

  /** Keys that may contain a secret-like word because they are budgets, not secrets. */
  private val AllowedSecretLike = Set("budgets.max-output-tokens", "bedrock.max-tokens")

  private val Known: Set[String] = Set(
    "mode",
    "planner.llm-enabled",
    "bedrock.model-id",
    "bedrock.region",
    "bedrock.max-tokens",
    "bedrock.temperature",
    "bedrock.api-call-timeout-seconds",
    "budgets.context-chars",
    "budgets.max-evidence-items",
    "budgets.max-output-tokens",
    "budgets.max-retries",
    "budgets.stage-timeout-ms",
    "budgets.total-timeout-ms",
    "budgets.max-hops",
    "budgets.default-limit",
    "budgets.neighbour-limit",
    "budgets.ranking-candidate-cap",
    "budgets.max-claims",
    "budgets.max-supporting-works",
    "budgets.max-cross-community-edges",
    "budgets.semantic-top-k",
    "budgets.semantic-char-budget",
    "semantic.enabled",
    "semantic.indexes"
  )

  /**
   * Parses the `scholarchain.rag.runtime` block (strict: unknown keys, secret-like keys and, in
   * live mode, placeholders are refused; no system or environment substitution).
   */
  def parse(text: String): Either[String, RuntimeSettings] = parse(text, Map.empty)

  /** [[parse]] with the environment override of [[withEnvironment]] (R13-1). */
  def parse(text: String, env: Map[String, String]): Either[String, RuntimeSettings] =
    Try(ConfigFactory.parseString(text).resolve(ConfigResolveOptions.noSystem())).toEither.left
      .map(e => s"configuration does not parse: ${e.getClass.getSimpleName}")
      .flatMap(fromConfig(_, env))

  /** [[fromConfig]] after [[withEnvironment]] (R13-1). */
  def fromConfig(root: Config, env: Map[String, String]): Either[String, RuntimeSettings] =
    withEnvironment(root, env).flatMap(fromConfig)

  def fromConfig(root: Config): Either[String, RuntimeSettings] = {
    val path = "scholarchain.rag.runtime"
    if (!root.hasPath(path)) Left(s"missing $path")
    else {
      val c = root.getConfig(path)
      val keys = c.entrySet().asScala.map(_.getKey).toVector.sorted
      val unknown = keys.filterNot(Known.contains)
      val secretLike = keys.filter(k =>
        !AllowedSecretLike.contains(k) && SecretWords.exists(w => k.toLowerCase.contains(w))
      )
      if (secretLike.nonEmpty) Left(s"secret-like keys are refused: ${secretLike.mkString(", ")}")
      else if (unknown.nonEmpty) Left(s"unknown keys: ${unknown.mkString(", ")}")
      else
        Try {
          def int(k: String, d: Int) = if (c.hasPath(k)) c.getInt(k) else d
          def long(k: String, d: Long) = if (c.hasPath(k)) c.getLong(k) else d
          val d = RuntimeBudgets()
          val budgets = RuntimeBudgets(
            int("budgets.context-chars", d.contextChars),
            int("budgets.max-evidence-items", d.maxEvidenceItems),
            int("budgets.max-output-tokens", d.maxOutputTokens),
            int("budgets.max-retries", d.maxRetries),
            long("budgets.stage-timeout-ms", d.stageTimeoutMs),
            long("budgets.total-timeout-ms", d.totalTimeoutMs),
            int("budgets.max-hops", d.maxHops),
            int("budgets.default-limit", d.defaultLimit),
            int("budgets.neighbour-limit", d.neighbourLimit),
            int("budgets.ranking-candidate-cap", d.rankingCandidateCap),
            int("budgets.max-claims", d.maxClaims),
            int("budgets.max-supporting-works", d.maxSupportingWorks),
            int("budgets.max-cross-community-edges", d.maxCrossCommunityEdges),
            int("budgets.semantic-top-k", d.semanticTopK),
            int("budgets.semantic-char-budget", d.semanticCharBudget)
          )
          val mode = if (c.hasPath("mode")) c.getString("mode") else "offline"
          val bedrock =
            if (!c.hasPath("bedrock")) None
            else
              Some(
                BedrockSettings(
                  c.getString("bedrock.model-id"),
                  c.getString("bedrock.region"),
                  // A placeholder number cannot parse; it reads as 0 and fails validation in live.
                  Try(c.getInt("bedrock.max-tokens")).getOrElse(0),
                  Try(c.getDouble("bedrock.temperature")).getOrElse(-1.0),
                  Try(c.getInt("bedrock.api-call-timeout-seconds")).getOrElse(0)
                )
              )
          val llm = c.hasPath("planner.llm-enabled") && c.getBoolean("planner.llm-enabled")
          val semantic = SemanticSettings(
            c.hasPath("semantic.enabled") && c.getBoolean("semantic.enabled"),
            if (c.hasPath("semantic.indexes")) c.getStringList("semantic.indexes").asScala.toVector
            else Vector.empty
          )
          (mode, budgets, bedrock, llm, semantic)
        }.toEither.left
          .map(e => s"configuration value error: ${e.getClass.getSimpleName}")
          .flatMap { (mode, budgets, bedrock, llm, semantic) =>
            SynthesisMode.values.find(_.wire == mode) match {
              case None => Left(s"mode must be offline or live, got '$mode'")
              case Some(m) =>
                val s = RuntimeSettings(m, bedrock, budgets, llm, semantic)
                val es = s.errors
                if (es.isEmpty) Right(s) else Left(es.mkString("; "))
            }
          }
    }
  }
}
