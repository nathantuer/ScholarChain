package scholarchain.core

import scholarchain.core.config.*

/** The additive Hadoop configuration section (CONTRACTS.md section 8.1). */
class HadoopConfigSuite extends munit.FunSuite {

  private val example = ConfigSource.Resource("config/hadoop-local-example.conf")
  private val exampleText = Contracts.resource("/config/hadoop-local-example.conf")
  private val H = HadoopConfigLoader

  private def load(env: Map[String, String] = Map.empty, src: ConfigSource = example) =
    H.load(env, src)

  private def ok(env: Map[String, String] = Map.empty, src: ConfigSource = example)(using
      munit.Location
  ): HadoopConfig =
    load(env, src).fold(es => fail(s"unexpected errors: ${es.mkString("; ")}"), identity)

  private def errorsFor(r: Either[Vector[ConfigError], HadoopConfig], key: String) =
    r.left.toOption.getOrElse(Vector.empty).filter(_.key == key)

  test("the example file loads and validates") {
    val c = ok()
    assertEquals(c.configVersion, 1)
    assertEquals(c.outputRoot, "file:///tmp/scholarchain-example-output")
    assertEquals(c.oversizeTeamThreshold, 100)
    assertEquals(c.maxBlockSize, 500)
    // A policy name the Hadoop stage implements (R8-MINOR-6); core checks its syntax only.
    assertEquals(c.oversizeBlockPolicy, "chunk-sorted-v1")
    assertEquals(c.reduceTasks, 2)
    assertEquals(c.jobReduceTasks, Map("example-job" -> 1))
    assertEquals(c.titlePrefixTokens, 3)
    assertEquals(c.titleTokenMinLength, 4)
  }

  test("oversize detection flags and counts only; per-job reduce tasks fall back to the default") {
    val c = ok()
    assert(!c.isOversizeTeam(100))
    assert(c.isOversizeTeam(101))
    assertEquals(c.reduceTasksFor("example-job"), 1)
    assertEquals(c.reduceTasksFor("other-job"), 2)
  }

  test("every key is required: with no file each one is reported with its environment variable") {
    val r = load(src = ConfigSource.NoFile)
    val missing = r.left.toOption.get.map(_.key).toSet
    assertEquals(missing, H.Keys.toSet - ConfigLoader.KeyConfigVersion)
    r.left.toOption.get.foreach { e =>
      assert(e.message.contains(s"environment variable ${e.envVar}"), e.toString)
    }
  }

  test("environment variables alone can supply every required key, and take precedence") {
    val env = Map(
      "SCHOLARCHAIN_HADOOP_OUTPUT_ROOT" -> "s3a://example-curated-bucket-placeholder",
      "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD" -> "50",
      "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE" -> "200",
      "SCHOLARCHAIN_HADOOP_OVERSIZE_BLOCK_POLICY" -> "env-policy",
      "SCHOLARCHAIN_HADOOP_REDUCE_TASKS" -> "8",
      "SCHOLARCHAIN_HADOOP_BLOCKING_TITLE_PREFIX_WORDS" -> "2",
      "SCHOLARCHAIN_HADOOP_BLOCKING_TITLE_WORD_MIN_LENGTH" -> "5"
    )
    val c = ok(env, ConfigSource.NoFile)
    assertEquals(c.outputRoot, "s3a://example-curated-bucket-placeholder")
    assertEquals(c.reduceTasks, 8)
    assertEquals(c.jobReduceTasks, Map.empty[String, Int])
    val over = ok(Map("SCHOLARCHAIN_HADOOP_REDUCE_TASKS" -> "16"))
    assertEquals(over.reduceTasks, 16, "environment over file")
    assertEquals(over.maxBlockSize, 500, "file value kept")
  }

  test("the environment mapping is explicit and follows the SCHOLARCHAIN_ rule") {
    assertEquals(
      H.EnvironmentMapping.map(_._1),
      Vector(
        "SCHOLARCHAIN_CONFIG_VERSION",
        "SCHOLARCHAIN_HADOOP_OUTPUT_ROOT",
        "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD",
        "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE",
        "SCHOLARCHAIN_HADOOP_OVERSIZE_BLOCK_POLICY",
        "SCHOLARCHAIN_HADOOP_REDUCE_TASKS",
        "SCHOLARCHAIN_HADOOP_BLOCKING_TITLE_PREFIX_WORDS",
        "SCHOLARCHAIN_HADOOP_BLOCKING_TITLE_WORD_MIN_LENGTH"
      )
    )
    // Unmapped variables are ignored.
    assertEquals(
      ok(Map("SCHOLARCHAIN_HADOOP_JOB_REDUCE_TASKS_EXAMPLE_JOB" -> "9")).jobReduceTasks,
      Map("example-job" -> 1)
    )
  }

  test("invalid values are rejected and errors accumulate") {
    val env = Map(
      "SCHOLARCHAIN_HADOOP_OUTPUT_ROOT" -> "file:///tmp/out/",
      "SCHOLARCHAIN_HADOOP_OVERSIZE_TEAM_THRESHOLD" -> "1",
      "SCHOLARCHAIN_HADOOP_MAX_BLOCK_SIZE" -> "1",
      "SCHOLARCHAIN_HADOOP_OVERSIZE_BLOCK_POLICY" -> "Bad Policy",
      "SCHOLARCHAIN_HADOOP_REDUCE_TASKS" -> "0",
      "SCHOLARCHAIN_HADOOP_BLOCKING_TITLE_PREFIX_WORDS" -> "0",
      "SCHOLARCHAIN_HADOOP_BLOCKING_TITLE_WORD_MIN_LENGTH" -> "zero"
    )
    val r = load(env)
    Vector(
      H.KeyOutputRoot -> "must not end with '/'",
      H.KeyOversizeTeamThreshold -> "at least 2",
      H.KeyMaxBlockSize -> "at least 2",
      H.KeyOversizeBlockPolicy -> "must match",
      H.KeyReduceTasks -> "1..100000",
      H.KeyTitlePrefixTokens -> "at least 1",
      H.KeyTitleTokenMinLength -> "invalid value"
    ).foreach { (k, text) =>
      assert(errorsFor(r, k).exists(_.message.contains(text)), s"$k: $r")
    }
    assert(
      errorsFor(
        load(Map("SCHOLARCHAIN_HADOOP_REDUCE_TASKS" -> "100001")),
        H.KeyReduceTasks
      ).nonEmpty
    )
    assert(
      errorsFor(
        load(Map("SCHOLARCHAIN_CONFIG_VERSION" -> "2")),
        ConfigLoader.KeyConfigVersion
      ).nonEmpty
    )
  }

  test("per-job overrides: names and counts are validated; a non-object is rejected") {
    def withJobs(block: String) =
      load(src = ConfigSource.Text(exampleText.replace("example-job = 1", block)))
    assert(errorsFor(withJobs("\"Bad_Job\" = 1"), s"${H.KeyJobReduceTasks}.Bad_Job").nonEmpty)
    assert(errorsFor(withJobs("good-job = 0"), s"${H.KeyJobReduceTasks}.good-job").nonEmpty)
    val notObject = load(src =
      ConfigSource.Text(
        exampleText.replace(
          "job-reduce-tasks {\n      example-job = 1\n    }",
          "job-reduce-tasks = 3"
        )
      )
    )
    assert(errorsFor(notObject, H.KeyJobReduceTasks).nonEmpty, notObject.toString)
  }

  test("secret-like keys in the section are rejected; ARN references are allowed") {
    val withSecret =
      exampleText.replace("reduce-tasks = 2", "reduce-tasks = 2\n    api-token = \"x\"")
    assert(
      errorsFor(load(src = ConfigSource.Text(withSecret)), "scholarchain.hadoop.api-token").nonEmpty
    )
    val withArn = exampleText.replace(
      "reduce-tasks = 2",
      "reduce-tasks = 2\n    api-token-arn = \"arn:aws:secretsmanager:placeholder\""
    )
    assert(load(src = ConfigSource.Text(withArn)).isRight)
  }

  test(
    "existing configuration files keep loading through ConfigLoader, with or without the section"
  ) {
    val main = Contracts.resource("/config/local-example.conf")
    assert(ConfigLoader.load(Map.empty, ConfigSource.Resource("config/local-example.conf")).isRight)
    val both = main + "\n" + exampleText
    val c = ConfigLoader.load(Map.empty, ConfigSource.Text(both))
    assert(c.isRight, c.toString)
    assertEquals(
      c,
      ConfigLoader.load(Map.empty, ConfigSource.Resource("config/local-example.conf"))
    )
    // The Hadoop loader reads the same combined file.
    assertEquals(H.load(Map.empty, ConfigSource.Text(both)).map(_.reduceTasks), Right(2))
    // And the main loader still needs its own keys: the Hadoop example alone is not enough.
    assert(ConfigLoader.load(Map.empty, example).isLeft)
  }
}
