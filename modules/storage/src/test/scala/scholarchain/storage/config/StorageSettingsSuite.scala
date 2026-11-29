package scholarchain.storage.config

import munit.FunSuite
import scholarchain.core.config.{ConfigLoader, ConfigSource}
import scholarchain.storage.retry.RetryPolicy
import scholarchain.storage.vectors.IndexMode

/** STORAGE.md section 1: `StorageSettings`, its loader and `storage.example.conf`. */
class StorageSettingsSuite extends FunSuite {

  private val example = ConfigSource.Resource("scholarchain/storage/storage.example.conf")

  private val minimal =
    """scholarchain.store {
      |  root = "s3://example-store-bucket/scholarchain"
      |  graph-root = "s3a://example-graph-bucket/output/graph"
      |  region = "us-east-2"
      |  bucket-region = "us-east-2"
      |  profile = "example-profile"
      |  dynamodb.table-prefix = "scholarchain-example"
      |  vectors.bucket = "example-vector-bucket"
      |  neptune.endpoint = "example.cluster-x.us-east-2.neptune.amazonaws.com"
      |  neptune.loader-role-arn = "arn:aws:iam::000000000000:role/example-loader"
      |}
      |""".stripMargin

  private def load(text: String, env: Map[String, String] = Map.empty) =
    StorageSettingsLoader.load(env, ConfigSource.Text(text))

  private def errorKeys(text: String, env: Map[String, String] = Map.empty): Vector[String] =
    load(text, env).left.toOption.get.map(_.key)

  test("the example file loads to literal settings") {
    assertEquals(
      StorageSettingsLoader.load(Map.empty, example),
      Right(
        StorageSettings(
          configVersion = 1,
          storeRoot = "s3://example-store-bucket/scholarchain",
          graphRoot = "s3a://example-graph-bucket/output/graph",
          region = "us-east-2",
          bucketRegion = "us-east-2",
          profile = "scholarchain-example-profile",
          tablePrefix = "scholarchain-example",
          vectorBucket = "example-vector-bucket",
          vectorIndexMode = IndexMode.Classic,
          filterableMetadataBudget = 2048,
          totalMetadataBudget = 40960,
          vectorBatchSize = 100,
          maxVectorKeyLength = 1024,
          neptuneEndpoint = "example-cluster.cluster-example.us-east-2.neptune.amazonaws.com",
          neptunePort = 8182,
          loaderRoleArn = "arn:aws:iam::000000000000:role/example-neptune-loader",
          loaderParallelism = LoaderParallelism.Low,
          loaderInFlight = 8,
          listLoaderJobsLimit = 50,
          loadPollTimeoutMinutes = 30,
          loaderErrorPages = 5,
          queryTimeoutSeconds = 10,
          itemInlineThresholdBytes = 307200,
          dynamoDbConcurrency = 4,
          entityLinkResultBound = 20,
          evidenceBundleResultBound = 100,
          retry = RetryPolicy.Default,
          dynamoDbRetry = RetryPolicy.DynamoDbDefault
        )
      )
    )
  }

  test("the minimal file takes every design default; example and minimal agree on limits") {
    val m = load(minimal).toOption.get
    val e = StorageSettingsLoader.load(Map.empty, example).toOption.get
    assertEquals(
      m.copy(
        storeRoot = "",
        graphRoot = "",
        profile = "",
        neptuneEndpoint = "",
        loaderRoleArn = ""
      ),
      e.copy(storeRoot = "", graphRoot = "", profile = "", neptuneEndpoint = "", loaderRoleArn = "")
    )
    assertEquals(m.tableName("run-ledger"), "scholarchain-example-run-ledger")
  }

  test("an environment variable overrides the file") {
    val env = Map(
      "SCHOLARCHAIN_STORE_VECTORS_BATCH_SIZE" -> "250",
      "SCHOLARCHAIN_STORE_NEPTUNE_LOADER_PARALLELISM" -> "MEDIUM",
      "SCHOLARCHAIN_STORE_RETRY_DYNAMODB_BASE_DELAY_MILLIS" -> "75"
    )
    val s = load(minimal, env).toOption.get
    assertEquals(s.vectorBatchSize, 250)
    assertEquals(s.loaderParallelism, LoaderParallelism.Medium)
    assertEquals(s.dynamoDbRetry.baseDelayMillis, 75L)
    assertEquals(
      ConfigLoader.envVarFor(StorageSettingsLoader.KeyTablePrefix),
      "SCHOLARCHAIN_STORE_DYNAMODB_TABLE_PREFIX"
    )
  }

  test("every required key is reported when missing, with its environment variable") {
    val errs = load("").left.toOption.get
    assertEquals(
      errs.map(_.key),
      Vector(
        StorageSettingsLoader.KeyRoot,
        StorageSettingsLoader.KeyGraphRoot,
        StorageSettingsLoader.KeyRegion,
        StorageSettingsLoader.KeyBucketRegion,
        StorageSettingsLoader.KeyProfile,
        StorageSettingsLoader.KeyTablePrefix,
        StorageSettingsLoader.KeyVectorBucket,
        StorageSettingsLoader.KeyNeptuneEndpoint,
        StorageSettingsLoader.KeyLoaderRoleArn
      )
    )
    assertEquals(errs.head.envVar, "SCHOLARCHAIN_STORE_ROOT")
  }

  test("every limit is range-checked at both ends") {
    val cases = Vector(
      StorageSettingsLoader.KeyItemInlineThreshold -> ("1023", "409600"),
      StorageSettingsLoader.KeyDynamoDbConcurrency -> ("0", "33"),
      StorageSettingsLoader.KeyEntityLinkBound -> ("0", "1001"),
      StorageSettingsLoader.KeyEvidenceBundleBound -> ("0", "1001"),
      StorageSettingsLoader.KeyFilterableBudget -> ("0", "2049"),
      StorageSettingsLoader.KeyTotalBudget -> ("0", "40961"),
      StorageSettingsLoader.KeyVectorBatchSize -> ("0", "501"),
      StorageSettingsLoader.KeyMaxVectorKeyLength -> ("0", "1025"),
      StorageSettingsLoader.KeyNeptunePort -> ("0", "65536"),
      StorageSettingsLoader.KeyLoaderInFlight -> ("0", "33"),
      StorageSettingsLoader.KeyListLoaderJobsLimit -> ("0", "1025"),
      StorageSettingsLoader.KeyLoadPollTimeout -> ("0", "241"),
      StorageSettingsLoader.KeyLoaderErrorPages -> ("0", "21"),
      StorageSettingsLoader.KeyQueryTimeout -> ("0", "61"),
      StorageSettingsLoader.RetryKeys(0) -> ("0", "21"),
      StorageSettingsLoader.RetryKeys(1) -> ("9", "5001"),
      StorageSettingsLoader.RetryKeys(2) -> ("999", "60001"),
      StorageSettingsLoader.RetryKeys(3) -> ("999", "600001"),
      StorageSettingsLoader.DynamoDbRetryKeys(0) -> ("0", "21")
    )
    cases.foreach { case (key, (low, high)) =>
      Vector(low, high).foreach { v =>
        val env = Map(ConfigLoader.envVarFor(key) -> v)
        assert(errorKeys(minimal, env).contains(key), s"$key = $v")
      }
    }
  }

  test("a non-numeric limit is reported") {
    assertEquals(
      errorKeys(minimal + "scholarchain.store.vectors.batch-size = many\n"),
      Vector(StorageSettingsLoader.KeyVectorBatchSize)
    )
  }

  test("ENHANCED raises the metadata budget ranges; filterable may not exceed total") {
    val enhanced = minimal +
      "scholarchain.store.vectors { index-mode = ENHANCED, filterable-metadata-budget-bytes = 40960, total-metadata-budget-bytes = 102400 }\n"
    val s = load(enhanced).toOption.get
    assertEquals(
      (s.vectorIndexMode, s.filterableMetadataBudget, s.totalMetadataBudget),
      (IndexMode.Enhanced, 40960, 102400)
    )
    val classicOver =
      minimal + "scholarchain.store.vectors.filterable-metadata-budget-bytes = 4096\n"
    assertEquals(errorKeys(classicOver), Vector(StorageSettingsLoader.KeyFilterableBudget))
    val inverted =
      minimal + "scholarchain.store.vectors { filterable-metadata-budget-bytes = 2048, total-metadata-budget-bytes = 1000 }\n"
    assertEquals(errorKeys(inverted), Vector(StorageSettingsLoader.KeyFilterableBudget))
  }

  test("unknown index mode and loader parallelism values are refused (HIGH is not allowed)") {
    assertEquals(
      errorKeys(minimal + "scholarchain.store.vectors.index-mode = FAST\n"),
      Vector(StorageSettingsLoader.KeyIndexMode)
    )
    assertEquals(
      errorKeys(minimal + "scholarchain.store.neptune.loader-parallelism = HIGH\n"),
      Vector(StorageSettingsLoader.KeyLoaderParallelism)
    )
  }

  test("the bucket Region must equal the Region") {
    val env = Map("SCHOLARCHAIN_STORE_BUCKET_REGION" -> "us-west-2")
    assertEquals(errorKeys(minimal, env), Vector(StorageSettingsLoader.KeyBucketRegion))
  }

  test("malformed names, roots, endpoint and ARN are refused") {
    val cases = Vector(
      StorageSettingsLoader.KeyRoot -> "s3://example-store-bucket/x/",
      StorageSettingsLoader.KeyRoot -> "hdfs://namenode/x",
      StorageSettingsLoader.KeyGraphRoot -> "not a uri",
      StorageSettingsLoader.KeyRegion -> "Ohio",
      StorageSettingsLoader.KeyProfile -> "has space",
      StorageSettingsLoader.KeyTablePrefix -> "ab",
      StorageSettingsLoader.KeyVectorBucket -> "Example_Vectors",
      StorageSettingsLoader.KeyNeptuneEndpoint -> "https://example.neptune.amazonaws.com",
      StorageSettingsLoader.KeyLoaderRoleArn -> "arn:aws:iam::123:role/x",
      StorageSettingsLoader.KeyLoaderRoleArn -> "arn:aws:iam::000000000000:user/x",
      StorageSettingsLoader.KeyProfile -> "  "
    )
    cases.foreach { (key, v) =>
      val keys = errorKeys(minimal, Map(ConfigLoader.envVarFor(key) -> v))
      assert(keys.contains(key), s"$key = $v gave $keys")
    }
  }

  test("a secret-like key is refused; an -arn key is allowed") {
    assertEquals(
      errorKeys(minimal + "scholarchain.store.api-token = x\n"),
      Vector("scholarchain.store.api-token")
    )
    assert(load(minimal + "scholarchain.store.credentials-secret-arn = x\n").isRight)
  }

  test("an unsupported config-version and an unreadable file are reported") {
    assertEquals(
      errorKeys(minimal + "scholarchain.config-version = 2\n"),
      Vector(ConfigLoader.KeyConfigVersion)
    )
    val missing = StorageSettingsLoader.load(
      Map.empty,
      ConfigSource.Resource("scholarchain/storage/absent.conf")
    )
    assertEquals(missing.left.map(_.map(_.key)), Left(Vector("(file)")))
    assertEquals(load("scholarchain.store {").left.map(_.map(_.key)), Left(Vector("(file)")))
    assertEquals(load("a = ${missing}").left.map(_.map(_.key)), Left(Vector("(file)")))
  }

  test("environment mapping covers every key exactly once") {
    assertEquals(StorageSettingsLoader.EnvironmentMapping.map(_._2), StorageSettingsLoader.Keys)
    assertEquals(StorageSettingsLoader.Keys.distinct.size, StorageSettingsLoader.Keys.size)
  }

  test("the example file holds placeholders only: no 12-digit account ID other than zeros") {
    val text = scala.io.Source
      .fromInputStream(
        getClass.getClassLoader.getResourceAsStream("scholarchain/storage/storage.example.conf"),
        "UTF-8"
      )
      .mkString
    val accounts = "[0-9]{12}".r.findAllIn(text).toSet
    assertEquals(accounts, Set("000000000000"))
    assert(text.contains("example-store-bucket"))
  }

  // St13-1 (decision H13-13): credential mode, runtime settings and the SQS queue URLs.

  private val runtimeOnly =
    """scholarchain.store {
      |  root = "s3://example-store-bucket/scholarchain"
      |  graph-root = "s3a://example-graph-bucket/output/graph"
      |  region = "us-east-2"
      |  bucket-region = "us-east-2"
      |  credentials = container
      |  dynamodb.table-prefix = "scholarchain-example"
      |  vectors.bucket = "example-vector-bucket"
      |  neptune.endpoint = "example.cluster-x.us-east-2.neptune.amazonaws.com"
      |}
      |""".stripMargin

  private def runtime(text: String, env: Map[String, String] = Map.empty) =
    StorageSettingsLoader.loadRuntime(env, ConfigSource.Text(text))

  private val Q = "https://sqs.us-east-2.amazonaws.com/000000000000/example-embedding"
  private val Dlq = "https://sqs.us-east-2.amazonaws.com/000000000000/example-embedding-dlq"

  test("credentials default to profile; the example and minimal files keep the loaders' contract") {
    val m = load(minimal).toOption.get
    assertEquals(m.credentials, CredentialMode.Profile)
    assertEquals((m.embeddingQueueUrl, m.embeddingDlqUrl), (None, None))
    assertEquals(
      StorageSettingsLoader.load(Map.empty, example).map(_.credentials),
      Right(CredentialMode.Profile)
    )
    assertEquals(
      ConfigLoader.envVarFor(StorageSettingsLoader.KeyCredentials),
      "SCHOLARCHAIN_STORE_CREDENTIALS"
    )
    assertEquals(
      ConfigLoader.envVarFor(StorageSettingsLoader.KeyQueueEmbeddingUrl),
      "SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_URL"
    )
    assertEquals(
      ConfigLoader.envVarFor(StorageSettingsLoader.KeyQueueEmbeddingDlqUrl),
      "SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_DLQ_URL"
    )
  }

  test("loaders and CLIs refuse container credentials and still require profile and role ARN") {
    assertEquals(
      errorKeys(minimal, Map("SCHOLARCHAIN_STORE_CREDENTIALS" -> "container")),
      Vector(StorageSettingsLoader.KeyCredentials)
    )
    assertEquals(
      load(runtimeOnly).left.map(_.map(_.key).toSet),
      Left(
        Set(
          StorageSettingsLoader.KeyCredentials,
          StorageSettingsLoader.KeyProfile,
          StorageSettingsLoader.KeyLoaderRoleArn
        )
      )
    )
  }

  test("runtime with container credentials needs neither profile nor loader role ARN") {
    val s = runtime(runtimeOnly).fold(es => fail(es.mkString("; ")), identity)
    assertEquals(s.credentials, CredentialMode.Container)
    assertEquals((s.profile, s.loaderRoleArn), ("", ""))
    assertEquals(s.tableName("query-session"), "scholarchain-example-query-session")
    // The same settings through the environment variable (ConfigLoader.envVarFor path).
    val viaEnv = runtime(
      runtimeOnly.replace("  credentials = container\n", ""),
      Map("SCHOLARCHAIN_STORE_CREDENTIALS" -> "container")
    )
    assertEquals(viaEnv.map(_.credentials), Right(CredentialMode.Container))
    // A present role ARN or profile is still validated.
    val bad = runtimeOnly.replace(
      "}\n",
      "  neptune.loader-role-arn = \"arn:aws:iam::123:role/x\"\n  profile = \"has space\"\n}\n"
    )
    assertEquals(
      runtime(bad).left.map(_.map(_.key).toSet),
      Left(Set(StorageSettingsLoader.KeyLoaderRoleArn, StorageSettingsLoader.KeyProfile))
    )
  }

  test("runtime with profile credentials requires the profile; unknown modes are refused") {
    val profileMode = runtimeOnly.replace("credentials = container", "credentials = profile")
    assertEquals(
      runtime(profileMode).left.map(_.map(_.key)),
      Left(Vector(StorageSettingsLoader.KeyProfile))
    )
    assertEquals(runtime(minimal).map(_.profile), Right("example-profile"))
    assertEquals(
      runtime(runtimeOnly.replace("credentials = container", "credentials = default-chain")).left
        .map(_.map(_.key)),
      Left(Vector(StorageSettingsLoader.KeyCredentials))
    )
  }

  test("the SQS queue URLs are set together, valid, distinct and in the configured Region") {
    def env(q: String, d: String) = Map(
      "SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_URL" -> q,
      "SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_DLQ_URL" -> d
    )
    val ok = load(minimal, env(Q, Dlq)).toOption.get
    assertEquals((ok.embeddingQueueUrl, ok.embeddingDlqUrl), (Some(Q), Some(Dlq)))
    assertEquals(
      errorKeys(minimal, Map("SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_URL" -> Q)),
      Vector(StorageSettingsLoader.KeyQueueEmbeddingDlqUrl)
    )
    assertEquals(
      errorKeys(minimal, Map("SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_DLQ_URL" -> Dlq)),
      Vector(StorageSettingsLoader.KeyQueueEmbeddingUrl)
    )
    assertEquals(
      errorKeys(minimal, env(Q, Q)),
      Vector(StorageSettingsLoader.KeyQueueEmbeddingDlqUrl)
    )
    assertEquals(
      errorKeys(minimal, env(Q.replace("us-east-2", "us-west-2"), Dlq)),
      Vector(StorageSettingsLoader.KeyQueueEmbeddingUrl)
    )
    Vector(
      "http://sqs.us-east-2.amazonaws.com/000000000000/q",
      "https://sqs.us-east-2.amazonaws.com/123/q",
      "https://example.com/000000000000/q",
      "https://sqs.us-east-2.amazonaws.com/000000000000/has space"
    ).foreach { bad =>
      assert(
        errorKeys(minimal, env(bad, Dlq)).contains(StorageSettingsLoader.KeyQueueEmbeddingUrl),
        bad
      )
    }
  }

  test("NeptuneLoaderConfig.from fails closed on runtime settings without a loader role ARN") {
    val s = runtime(runtimeOnly).toOption.get
    intercept[IllegalArgumentException](
      scholarchain.storage.load.NeptuneLoaderConfig.from(s, "cluster-EXAMPLE", "code-v1")
    )
    val l = load(minimal).toOption.get
    assertEquals(
      scholarchain.storage.load.NeptuneLoaderConfig.from(l, "cluster-EXAMPLE", "v").loaderRoleArn,
      "arn:aws:iam::000000000000:role/example-loader"
    )
  }
}
