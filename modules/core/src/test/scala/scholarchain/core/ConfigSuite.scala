package scholarchain.core

import java.nio.file.Files

import scholarchain.core.config.*
import scholarchain.core.model.SourceType

class ConfigSuite extends munit.FunSuite {

  private val example = ConfigSource.Resource("config/local-example.conf")
  private val exampleText = Contracts.resource("/config/local-example.conf")

  private def load(env: Map[String, String], src: ConfigSource = example) =
    ConfigLoader.load(env, src)

  private def ok(env: Map[String, String] = Map.empty, src: ConfigSource = example)(using
      munit.Location
  ): ScholarChainConfig =
    load(env, src).fold(es => fail(s"unexpected errors: ${es.mkString("; ")}"), identity)

  private def errorsFor(r: Either[Vector[ConfigError], ScholarChainConfig], key: String) =
    r.left.toOption.getOrElse(Vector.empty).filter(_.key == key)

  test("the example environment file loads and validates") {
    val c = ok()
    assertEquals(c.configVersion, 1)
    assertEquals(c.runMode, RunMode.Local)
    assertEquals(c.storage.rawBucket, "example-raw-bucket-placeholder")
    assertEquals(c.graph.windowStartYear, 2000)
    assertEquals(c.entityResolution.acceptThreshold, 0.9)
    assertEquals(c.bridge.seed, 12345L)
    assertEquals(c.runtime.graphEndpoint, "https://graph.example.invalid:8182")
  }

  test("reference.conf defaults: only config-version, run-mode and log-level") {
    val c = ok()
    assertEquals(c.logLevel, "INFO", "log-level comes from reference.conf")
    val ref =
      com.typesafe.config.ConfigFactory.parseResources(getClass.getClassLoader, "reference.conf")
    val keys = ref
      .getConfig("scholarchain")
      .entrySet()
      .toArray
      .toVector
      .map(_.asInstanceOf[java.util.Map.Entry[String, ?]].getKey)
      .sorted
    assertEquals(keys, Vector("config-version", "log-level", "run-mode"))
  }

  test("with no environment file every deployment-specific key is reported missing") {
    val r = load(Map.empty, ConfigSource.NoFile)
    val keys = r.left.toOption.get.map(_.key).toSet
    val required = ConfigLoader.Keys.toSet -- Set(
      ConfigLoader.KeyConfigVersion,
      ConfigLoader.KeyRunMode,
      ConfigLoader.KeyLogLevel
    )
    assertEquals(keys, required)
    val raw = errorsFor(r, ConfigLoader.KeyRawBucket).head
    assertEquals(raw.envVar, "SCHOLARCHAIN_STORAGE_RAW_BUCKET")
    assert(
      raw.message.contains("missing required key scholarchain.storage.raw-bucket"),
      raw.message
    )
    assert(raw.message.contains("SCHOLARCHAIN_STORAGE_RAW_BUCKET"), raw.message)
  }

  test("environment variables alone can supply every required key") {
    val env = Map(
      "SCHOLARCHAIN_STORAGE_RAW_BUCKET" -> "env-raw-placeholder",
      "SCHOLARCHAIN_STORAGE_CURATED_BUCKET" -> "env-curated-placeholder",
      "SCHOLARCHAIN_STORAGE_DERIVED_BUCKET" -> "env-derived-placeholder",
      "SCHOLARCHAIN_GRAPH_WINDOW_START_YEAR" -> "2010",
      "SCHOLARCHAIN_GRAPH_WINDOW_END_YEAR" -> "2020",
      "SCHOLARCHAIN_GRAPH_POLICY_VERSION" -> "g",
      "SCHOLARCHAIN_ENTITY_RESOLUTION_ACCEPT_THRESHOLD" -> "0.8",
      "SCHOLARCHAIN_ENTITY_RESOLUTION_REVIEW_THRESHOLD" -> "0.5",
      "SCHOLARCHAIN_ENTITY_RESOLUTION_POLICY_VERSION" -> "e",
      "SCHOLARCHAIN_BRIDGE_ALGORITHM" -> "b",
      "SCHOLARCHAIN_BRIDGE_SAMPLE_FRACTION" -> "1.0",
      "SCHOLARCHAIN_BRIDGE_TOP_K" -> "3",
      "SCHOLARCHAIN_BRIDGE_SEED" -> "1",
      "SCHOLARCHAIN_RUNTIME_ANSWER_MODEL_ID" -> "m",
      "SCHOLARCHAIN_RUNTIME_EMBEDDING_MODEL_ID" -> "n",
      "SCHOLARCHAIN_RUNTIME_GRAPH_ENDPOINT" -> "https://graph.example.invalid",
      "SCHOLARCHAIN_RUNTIME_VECTOR_INDEX_NAME" -> "v"
    )
    val c = ok(env, ConfigSource.NoFile)
    assertEquals(c.graph, GraphConfig(2010, 2020, "g"))
    assertEquals(c.bridge, BridgeConfig("b", 1.0, 3, 1L))
  }

  test("precedence: environment variable over file over reference.conf") {
    // File over reference: the file sets run-mode; reference.conf also sets it.
    val fileOverRef =
      ok(src = ConfigSource.Text(exampleText + "\nscholarchain.log-level = \"DEBUG\"\n"))
    assertEquals(fileOverRef.logLevel, "DEBUG")
    // Environment over file.
    val env = Map(
      "SCHOLARCHAIN_STORAGE_RAW_BUCKET" -> "env-raw-placeholder",
      "SCHOLARCHAIN_LOG_LEVEL" -> "WARN",
      "SCHOLARCHAIN_GRAPH_WINDOW_END_YEAR" -> "2024"
    )
    val c = ok(env, ConfigSource.Text(exampleText + "\nscholarchain.log-level = \"DEBUG\"\n"))
    assertEquals(c.storage.rawBucket, "env-raw-placeholder")
    assertEquals(c.logLevel, "WARN")
    assertEquals(c.graph.windowEndYear, 2024)
    assertEquals(c.storage.curatedBucket, "example-curated-bucket-placeholder")
  }

  test("only mapped environment variables are read; others are ignored") {
    val c = ok(
      Map(
        "SCHOLARCHAIN_UNKNOWN" -> "x",
        "HOME" -> "/nowhere",
        "scholarchain.storage.raw-bucket" -> "nope"
      )
    )
    assertEquals(c.storage.rawBucket, "example-raw-bucket-placeholder")
  }

  test("file substitutions do not read the process environment") {
    // PATH is set in every test JVM. With noSystem resolution ${?PATH} is undefined, so HOCON
    // leaves the earlier file value in place instead of taking the process PATH.
    val text = exampleText + "\nscholarchain.runtime.vector-index-name = ${?PATH}\n"
    assertEquals(
      ok(Map.empty, ConfigSource.Text(text)).runtime.vectorIndexName,
      "example-vector-index-placeholder"
    )
    // A required key whose only assignment is an undefined substitution is reported missing.
    val required = exampleText.replace(
      "vector-index-name = \"example-vector-index-placeholder\"",
      "vector-index-name = ${?PATH}"
    )
    assertNotEquals(required, exampleText)
    val r = load(Map.empty, ConfigSource.Text(required))
    assertEquals(errorsFor(r, ConfigLoader.KeyVectorIndex).size, 1, r)
  }

  test("an explicitly given file path is loaded; a missing file is an error") {
    val f = Files.createTempFile("scholarchain-config", ".conf")
    try {
      Files.writeString(f, exampleText)
      assertEquals(
        ok(src = ConfigSource.File(f)).storage.derivedBucket,
        "example-derived-bucket-placeholder"
      )
    } finally Files.delete(f)
    val missing = load(Map.empty, ConfigSource.File(f))
    assert(missing.left.exists(_.head.message.contains("cannot read configuration")), missing)
  }

  test("unsupported or unknown config-version is rejected") {
    val r = load(Map("SCHOLARCHAIN_CONFIG_VERSION" -> "2"))
    val e = errorsFor(r, ConfigLoader.KeyConfigVersion)
    assert(e.exists(_.message.contains("unsupported config-version 2 (supported: 1)")), r)
    val bad = load(Map("SCHOLARCHAIN_CONFIG_VERSION" -> "one"))
    assertEquals(errorsFor(bad, ConfigLoader.KeyConfigVersion).size, 1, bad)
  }

  test("inverted graph window is rejected") {
    val r = load(Map("SCHOLARCHAIN_GRAPH_WINDOW_START_YEAR" -> "2030"))
    assert(
      errorsFor(r, ConfigLoader.KeyWindowStart)
        .exists(_.message.contains("start year 2030 exceeds end year 2025")),
      r
    )
  }

  test("thresholds outside [0, 1], NaN, and review above accept are rejected") {
    def thresholdErrors(env: Map[String, String]) =
      load(env).left.toOption.getOrElse(Vector.empty).map(_.toString).mkString("; ")
    assert(
      thresholdErrors(Map("SCHOLARCHAIN_ENTITY_RESOLUTION_ACCEPT_THRESHOLD" -> "1.01"))
        .contains("outside [0, 1]")
    )
    assert(
      thresholdErrors(Map("SCHOLARCHAIN_ENTITY_RESOLUTION_REVIEW_THRESHOLD" -> "-0.01"))
        .contains("outside [0, 1]")
    )
    assert(
      thresholdErrors(Map("SCHOLARCHAIN_ENTITY_RESOLUTION_ACCEPT_THRESHOLD" -> "NaN"))
        .contains("finite")
    )
    assert(
      thresholdErrors(Map("SCHOLARCHAIN_ENTITY_RESOLUTION_REVIEW_THRESHOLD" -> "0.95"))
        .contains("exceeds accept-threshold")
    )
    assert(
      ok(
        Map(
          "SCHOLARCHAIN_ENTITY_RESOLUTION_ACCEPT_THRESHOLD" -> "1",
          "SCHOLARCHAIN_ENTITY_RESOLUTION_REVIEW_THRESHOLD" -> "0"
        )
      ).entityResolution.reviewThreshold == 0.0
    )
  }

  test("other invalid values: bucket names, endpoint, run mode, bridge parameters, blanks") {
    def keysWithErrors(env: Map[String, String]) = load(env).left.toOption.get.map(_.key).toSet
    assert(
      keysWithErrors(Map("SCHOLARCHAIN_STORAGE_RAW_BUCKET" -> "Not_A_Bucket"))
        .contains(ConfigLoader.KeyRawBucket)
    )
    assert(
      keysWithErrors(Map("SCHOLARCHAIN_RUNTIME_GRAPH_ENDPOINT" -> "not a uri"))
        .contains(ConfigLoader.KeyGraphEndpoint)
    )
    assert(keysWithErrors(Map("SCHOLARCHAIN_RUN_MODE" -> "prod")).contains(ConfigLoader.KeyRunMode))
    assert(
      keysWithErrors(Map("SCHOLARCHAIN_BRIDGE_SAMPLE_FRACTION" -> "0"))
        .contains(ConfigLoader.KeyBridgeSampleFraction)
    )
    assert(
      keysWithErrors(Map("SCHOLARCHAIN_BRIDGE_TOP_K" -> "0")).contains(ConfigLoader.KeyBridgeTopK)
    )
    assert(
      keysWithErrors(Map("SCHOLARCHAIN_GRAPH_POLICY_VERSION" -> "  "))
        .contains(ConfigLoader.KeyGraphPolicy)
    )
    assert(
      keysWithErrors(Map("SCHOLARCHAIN_LOG_LEVEL" -> "LOUD")).contains(ConfigLoader.KeyLogLevel)
    )
  }

  test("errors accumulate across keys") {
    val r = load(
      Map(
        "SCHOLARCHAIN_BRIDGE_TOP_K" -> "0",
        "SCHOLARCHAIN_CONFIG_VERSION" -> "9",
        "SCHOLARCHAIN_STORAGE_RAW_BUCKET" -> "X"
      )
    )
    assertEquals(
      r.left.toOption.get.map(_.key).toSet,
      Set(ConfigLoader.KeyBridgeTopK, ConfigLoader.KeyConfigVersion, ConfigLoader.KeyRawBucket)
    )
  }

  test("secret-like keys are rejected; ARN references are allowed") {
    val withSecret = exampleText + "\nscholarchain.runtime.api-token = \"x\"\n"
    val r = load(Map.empty, ConfigSource.Text(withSecret))
    assert(errorsFor(r, "scholarchain.runtime.api-token").nonEmpty, r)
    val withArn =
      exampleText + "\nscholarchain.runtime.api-token-arn = \"arn:aws:secretsmanager:example\"\n"
    assert(load(Map.empty, ConfigSource.Text(withArn)).isRight)
  }

  test("environment variable mapping is explicit, complete and mechanical") {
    assertEquals(
      ConfigLoader.envVarFor("scholarchain.storage.raw-bucket"),
      "SCHOLARCHAIN_STORAGE_RAW_BUCKET"
    )
    assertEquals(ConfigLoader.EnvironmentMapping.size, ConfigLoader.Keys.size)
    assertEquals(ConfigLoader.EnvironmentMapping.map(_._1).distinct.size, ConfigLoader.Keys.size)
    ConfigLoader.EnvironmentMapping.foreach { (v, k) =>
      assert(v.matches("^SCHOLARCHAIN_[A-Z0-9_]+$"), v)
      assert(k.startsWith("scholarchain."), k)
    }
    assert(ConfigLoader.Keys.contains("scholarchain.storage.raw-bucket"), "shared contract S3 key")
  }

  test("storage prefixes follow shared contract S3") {
    val s = ok().storage
    assertEquals(
      s.prefix(Zone.Raw, SourceType.Dblp, "2026-10-01"),
      Right("s3://example-raw-bucket-placeholder/raw/dblp/snapshot=2026-10-01/")
    )
    assertEquals(
      s.prefix(Zone.Curated, SourceType.SemanticScholar, "2026-01-01"),
      Right("s3://example-curated-bucket-placeholder/curated/semantic_scholar/snapshot=2026-01-01/")
    )
    assertEquals(
      s.runPrefix(Zone.Derived, "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"),
      Right(
        "s3://example-derived-bucket-placeholder/derived/scholarchain/" +
          "snapshot=run-3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21/"
      )
    )
  }

  test("M2/M3: no rendered raw, curated or derived prefix has ':' in any path segment") {
    val s = ok().storage
    val labels = Vector(
      SourceType.Dblp -> "rolling-2026-11-05",
      SourceType.Orcid -> "orcid-public-data-file-2026",
      SourceType.OpenAlex -> "2026-10-14",
      SourceType.Crossref -> "api-2026-11-05",
      SourceType.ScholarChain -> "run-3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"
    )
    for (zone <- Zone.values.toVector; (src, label) <- labels) {
      val r = s.prefix(zone, src, label)
      assert(r.isRight, s"$zone $src $label: $r")
      val segments = r.toOption.get.stripPrefix("s3://").split('/').toVector
      assert(segments.forall(!_.contains(':')), s"colon in a segment of ${r.toOption.get}")
    }
    Zone.values.foreach { zone =>
      val r = s.runPrefix(zone, "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21")
      assert(r.exists(_.stripPrefix("s3://").split('/').forall(!_.contains(':'))), r)
    }
  }

  test("M2/M3: prefixes reject labels with ':' and non-run SCHOLARCHAIN labels") {
    val s = ok().storage
    val runId = "run1:3f1c2a9e-5b7d-4c11-9e2a-6d8b0f4a7c21"
    assert(s.prefix(Zone.Derived, SourceType.ScholarChain, runId).isLeft)
    assert(s.prefix(Zone.Raw, SourceType.Dblp, "release:2026").isLeft)
    assert(s.prefix(Zone.Raw, SourceType.Orcid, "ORCID Public Data File 2026").isLeft)
    assert(s.prefix(Zone.Raw, SourceType.Dblp, "unresolved").isLeft)
    assert(s.prefix(Zone.Derived, SourceType.ScholarChain, "2026-10-01").isLeft)
    assert(s.runPrefix(Zone.Derived, "run-42").isLeft)
  }
}
