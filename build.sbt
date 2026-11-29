// ScholarChain sbt multi-project build (build-engineer).
//
// Environment input surface. No setting or task in this build reads an environment variable or
// a system property itself (no sys.env, sys.props, or getenv), with two exceptions, each read only
// when it is invoked and depended on by no default task (check never reads them):
//   - the opt-in command awsIntegrationTest (project/AwsIntegrationTest.scala) reads
//     SCHOLARCHAIN_AWS_IT, SCHOLARCHAIN_AWS_IT_PROFILE and SCHOLARCHAIN_AWS_IT_REGION;
//   - dockerLocal and dockerStage (project/DockerLocal.scala) read SCHOLARCHAIN_IMAGE_TAG, the
//     optional local image tag; when set and non-empty it must be a 40-character lowercase hex
//     Git SHA (scripts/package.sh), otherwise the tag is the build version.
// These inputs still affect what the build does, through the tools and launcher it runs:
//   - git (markTestRun's inputs-sha256 file set): GIT_DIR, GIT_WORK_TREE, GIT_INDEX_FILE, and
//     git's global and per-repository excludes (core.excludesFile, .git/info/exclude). The Stop
//     hook (.claude/hooks/verify-tests-ran.sh) runs the same `git ls-files` and shares these
//     inputs, so marker and hook stay consistent; they change which files are certified.
//   - docker (dockerLocal): DOCKER_HOST and DOCKER_CONTEXT select the daemon that receives the
//     build context; the docker CLI's own configuration applies as well. Default: local daemon.
//   - dependency resolution: COURSIER_* variables (for example COURSIER_REPOSITORIES,
//     COURSIER_CACHE), ~/.sbt global settings and global plugins, and ~/.ivy2 or proxy settings
//     can change where artifacts come from. Versions are still the ledger's exact pins.
//   - the JVM running sbt: JAVA_HOME (JDK; Java 17+ required), SBT_OPTS, JAVA_OPTS, and
//     .jvmopts or .sbtopts files if someone adds them.
//   - python3 (DatasetChecks, project/DatasetChecks.scala): the first `python3` on PATH runs the
//     dataset validator and the Python test suite. It must import PyYAML at exactly
//     Versions.pyyaml (checked at run time; the build installs nothing). The child inherits the
//     caller's environment plus PYTHONDONTWRITEBYTECODE=1, so PYTHONPATH, PYTHONHOME,
//     PYTHONNOUSERSITE, PYTHONWARNINGS and the user site directory can change what it imports.
//     Every child runs with -B -P (Python 3.11+ required and checked), so the working directory
//     never comes first on sys.path. This is an environment prerequisite outside sbt's control.
//   - forked test JVMs inherit the caller's whole environment (sbt adds Test / envVars on top; it
//     cannot remove a variable). Test / envVars below overrides the AWS credential and metadata
//     variables in every forked test JVM; see awsIsolationEnv.
//
// Versions: every version literal lives in the ledger (project/Versions.scala,
// project/plugins.sbt, project/build.properties). This file references Versions.* only.
//
// No secrets, cloud endpoints, credentials, registries, or deployment procedures belong here.

// ---------------------------------------------------------------------------------------------
// Commands
// ---------------------------------------------------------------------------------------------
// fmt         rewrite formatting of the build definition and of all sources.
// check       repository definition of done: build policy, format check, compile, all tests
//             (every module plus the cross-module `tests` project, AWS-requiring tests
//             excluded), then markTestRun. Each step aborts the sequence on failure.
//             markTestRun itself re-requires the policy and format checks, checks python3 and the
//             PyYAML pin (datasetPythonEnv), and runs every test plus the Python dataset checks
//             (datasetManifestValidation, datasetPythonTests; human decision D4), so
//             `sbt markTestRun` alone writes a marker only when `check` would pass.
// packageJobs assemble batch job jars (Hadoop and Spark are Provided, so excluded).
// dockerLocal assemble the services jar and build a local image from docker/services, tagged
//             scholarchain-services:<SCHOLARCHAIN_IMAGE_TAG, or the build version when unset>.
// dockerStage assemble and stage the same build context (app.jar, application.conf, Dockerfile)
//             in target/docker/services without running docker.
// awsIntegrationTest [--dry-run] [storage|rag] [Suite ...]
//             opt-in live RequiresAws run (see RequiresAwsTag below); not part of check.
addCommandAlias("fmt", "; scalafmtSbt ; scalafmtAll")
addCommandAlias(
  "check",
  "; verifyBuildPolicy ; scalafmtSbtCheck ; scalafmtCheckAll ; Test/compile ; markTestRun"
)
addCommandAlias(
  "packageJobs",
  "; hadoop/assembly ; entityResolution/assembly ; sparkAnalytics/assembly"
)
addCommandAlias("dockerLocal", "; dockerBuildLocal")
addCommandAlias("dockerStage", "; dockerStageLocal")

// verifyBuildPolicy is declared in project/BuildPolicy.scala and implemented below. markTestRun is
// declared and defined only in project/TestMarker.scala (TestMarker.rootSettings), whose marker
// writer is private to it (review finding R2-N1).
import BuildPolicy.verifyBuildPolicy

lazy val dockerBuildLocal =
  taskKey[String]("Builds the local services image from docker/services (no push).")
lazy val dockerStageLocal =
  taskKey[File]("Stages the services image build context in target/docker/services (no docker).")

// ---------------------------------------------------------------------------------------------
// Shared settings
// ---------------------------------------------------------------------------------------------
ThisBuild / organization := "scholarchain"
ThisBuild / version := Versions.scholarchain
ThisBuild / scalaVersion := Versions.scala3
ThisBuild / scalacOptions ++= Seq(
  "-encoding",
  "utf8",
  "-release",
  Versions.javaRelease,
  "-deprecation",
  "-feature",
  "-unchecked",
  "-Wunused:all",
  "-Werror"
)
ThisBuild / javacOptions ++= Seq("--release", Versions.javaRelease, "-encoding", "UTF-8")

// MUnit tag name for tests that need live AWS. `check` never runs them: every project passes
// --exclude-tags to MUnit. Tests declare it with `munit.Tag("RequiresAws")`.
// The only run path is the explicit opt-in command `awsIntegrationTest` (human decision H8-6,
// project/AwsIntegrationTest.scala). Each live run needs a recorded human approval. The command
// refuses unless SCHOLARCHAIN_AWS_IT=1, SCHOLARCHAIN_AWS_IT_PROFILE (a named profile, not
// `default`) and SCHOLARCHAIN_AWS_IT_REGION are set; it runs only RequiresAws-tagged suites
// (storage and rag) in a transient state, keeps instance metadata disabled and every credential
// variable blank, and never writes the test marker. `check`, `test`, and every default task are
// unchanged, and verifyBuildPolicy asserts the exclusion and the isolation floor.
val RequiresAwsTag = "RequiresAws"
commands += AwsIntegrationTest.command(RequiresAwsTag)

// Defence in depth for every forked test JVM (review finding L2): an untagged test must not reach
// real AWS credentials or instance metadata. sbt starts the forked JVM with the caller's
// environment plus these entries (java.lang.ProcessBuilder environment().put), so each listed
// variable is overridden; it cannot be removed. Credential variables are therefore set to the
// empty string. Paths under /dev/null cannot exist. No value here is a secret.
// The AWS SDK for Java 2.x core (via anthropic-java-bedrock) and the Anthropic Java SDK are on the
// entityResolution classpath (review finding R-DP3B MINOR-2). Whether the AWS SDK treats an empty
// value as unset is unverified. In the Anthropic SDK, empty is not the same as unset where it was
// checked (javap): AnthropicBackend$Builder tests ANTHROPIC_API_KEY only for null and passes ""
// on as the key, and ConfigDir uses a non-null ANTHROPIC_CONFIG_DIR as the directory. A blank key
// therefore carries no credential rather than falling back to another source; how the other
// readers (and the SDK when it receives "") handle an empty value is unverified. For
// that reason ANTHROPIC_CONFIG_DIR is a non-existent path, not "", which would name a directory
// relative to the working directory.
// AWS_BEARER_TOKEN_BEDROCK is the Amazon Bedrock API-key credential read by current AWS SDKs
// (review finding R2-L2) and by the Anthropic Bedrock backends. Deliberately still inherited,
// because they are not credentials: AWS_REGION, AWS_DEFAULT_REGION, and AWS_ENDPOINT_URL /
// AWS_ENDPOINT_URL_<SERVICE>; ANTHROPIC_LOG and ANTHROPIC_OPEN_TELEMETRY* (logging and tracing
// switches). With every credential source above blanked and instance metadata disabled, a region
// or endpoint alone cannot authenticate a request.
// ANTHROPIC_* entries (review finding R-DP3B MINOR-1): every credential, identity, profile,
// configuration-directory and endpoint variable that the Anthropic Java SDK 2.75.0 jars
// (anthropic-java-core, -aws, -bedrock) pass to System.getenv. BuildPolicy.anthropicIsolationFloor
// repeats them, so verifyBuildPolicy fails if one is removed here.
lazy val noAwsFile = "/dev/null/scholarchain-no-aws"
lazy val awsIsolationEnv: Map[String, String] = Map(
  "AWS_EC2_METADATA_DISABLED" -> "true",
  "AWS_CONFIG_FILE" -> s"$noAwsFile/config",
  "AWS_SHARED_CREDENTIALS_FILE" -> s"$noAwsFile/credentials",
  "AWS_PROFILE" -> "scholarchain-no-aws",
  "AWS_DEFAULT_PROFILE" -> "scholarchain-no-aws",
  "AWS_ACCESS_KEY_ID" -> "",
  "AWS_SECRET_ACCESS_KEY" -> "",
  "AWS_SESSION_TOKEN" -> "",
  "AWS_SECURITY_TOKEN" -> "",
  "AWS_BEARER_TOKEN_BEDROCK" -> "",
  "AWS_WEB_IDENTITY_TOKEN_FILE" -> "",
  "AWS_ROLE_ARN" -> "",
  "AWS_CONTAINER_CREDENTIALS_RELATIVE_URI" -> "",
  "AWS_CONTAINER_CREDENTIALS_FULL_URI" -> "",
  "AWS_CONTAINER_AUTHORIZATION_TOKEN" -> "",
  "AWS_CONTAINER_AUTHORIZATION_TOKEN_FILE" -> "",
  "ANTHROPIC_API_KEY" -> "",
  "ANTHROPIC_AUTH_TOKEN" -> "",
  "ANTHROPIC_BASE_URL" -> "",
  "ANTHROPIC_CUSTOM_HEADERS" -> "",
  "ANTHROPIC_WEBHOOK_SIGNING_KEY" -> "",
  "ANTHROPIC_PROFILE" -> "",
  "ANTHROPIC_CONFIG_DIR" -> "/dev/null/scholarchain-no-anthropic",
  "ANTHROPIC_FEDERATION_RULE_ID" -> "",
  "ANTHROPIC_ORGANIZATION_ID" -> "",
  "ANTHROPIC_SERVICE_ACCOUNT_ID" -> "",
  "ANTHROPIC_WORKSPACE_ID" -> "",
  "ANTHROPIC_IDENTITY_TOKEN" -> "",
  "ANTHROPIC_IDENTITY_TOKEN_FILE" -> "",
  "ANTHROPIC_AWS_API_KEY" -> "",
  "ANTHROPIC_AWS_WORKSPACE_ID" -> "",
  "ANTHROPIC_AWS_BASE_URL" -> "",
  "ANTHROPIC_BEDROCK_MANTLE_BASE_URL" -> ""
)

lazy val commonSettings = Seq(
  libraryDependencies += "org.scalameta" %% "munit" % Versions.munit % Test,
  Test / fork := true,
  Test / envVars ++= awsIsolationEnv,
  Test / testOptions += Tests.Argument(TestFrameworks.MUnit, s"--exclude-tags=$RequiresAwsTag")
)

// Spark 4 on Java 17+ needs these module openings when run outside spark-submit (local tests).
// Mirrors Spark's own JavaModuleOptions; JVM flags only, no endpoints.
lazy val sparkTestJavaOptions = Seq(
  "-XX:+IgnoreUnrecognizedVMOptions",
  "--add-opens=java.base/java.lang=ALL-UNNAMED",
  "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
  "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
  "--add-opens=java.base/java.io=ALL-UNNAMED",
  "--add-opens=java.base/java.net=ALL-UNNAMED",
  "--add-opens=java.base/java.nio=ALL-UNNAMED",
  "--add-opens=java.base/java.util=ALL-UNNAMED",
  "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
  "--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED",
  "--add-opens=java.base/jdk.internal.ref=ALL-UNNAMED",
  "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
  "--add-opens=java.base/sun.nio.cs=ALL-UNNAMED",
  "--add-opens=java.base/sun.security.action=ALL-UNNAMED",
  "--add-opens=java.base/sun.util.calendar=ALL-UNNAMED",
  "-Djdk.reflect.useDirectMethodHandle=false",
  "-Dio.netty.tryReflectionSetAccessible=true"
)

// ---------------------------------------------------------------------------------------------
// Dependencies (all versions from the ledger)
// ---------------------------------------------------------------------------------------------
lazy val upickle = "com.lihaoyi" %% "upickle" % Versions.upickle
lazy val typesafeConfig = "com.typesafe" % "config" % Versions.typesafeConfig
lazy val slf4jApi = "org.slf4j" % "slf4j-api" % Versions.slf4j
// SLF4J's own simple provider. Test scope only (hadoop): never on a Compile, Runtime, or assembly
// classpath.
lazy val slf4jSimple = "org.slf4j" % "slf4j-simple" % Versions.slf4j
lazy val logbackClassic = "ch.qos.logback" % "logback-classic" % Versions.logback
// Anthropic Java SDK (OkHttp client) and its Amazon Bedrock backend; entityResolution only.
// Pinned below 3.0.0 for Claude Haiku 4.5 on Bedrock (reason in project/Versions.scala).
lazy val anthropicJava = "com.anthropic" % "anthropic-java" % Versions.anthropicJava
lazy val anthropicJavaBedrock =
  "com.anthropic" % "anthropic-java-bedrock" % Versions.anthropicJava
// Shaded Hadoop client (Java API), the same artifacts Spark 4 builds against.
lazy val hadoopClientApi = "org.apache.hadoop" % "hadoop-client-api" % Versions.hadoop
lazy val hadoopClientRuntime = "org.apache.hadoop" % "hadoop-client-runtime" % Versions.hadoop
// Spark publishes Scala 2.13 artifacts only; Scala 3 consumes them through the 2.13 binary.
lazy val sparkSql =
  ("org.apache.spark" %% "spark-sql" % Versions.spark).cross(CrossVersion.for3Use2_13)
// AWS SDK for Java 2.x synchronous service clients and the one synchronous HTTP client (storage).
// Every module at Versions.awsSdkV2. Only synchronous clients are used, so the Netty async HTTP
// client is excluded wherever a service module pulls it in.
// sqs (work order B13-1, decision H13-1, SWO-3): the SQS client for the embedding-ingest work
// queue, at the same Versions.awsSdkV2 literal.
lazy val awsSdkStorage =
  Seq("s3", "dynamodb", "s3vectors", "neptunedata", "sqs", "apache-client").map { artifact =>
    ("software.amazon.awssdk" % artifact % Versions.awsSdkV2)
      .exclude("software.amazon.awssdk", "netty-nio-client")
  }
// rag (work order B8-1): the Bedrock runtime client (InvokeModel for Amazon Titan Text Embeddings
// V2, RAG.md section 5.1) and the same synchronous Apache HTTP client as storage, both at
// Versions.awsSdkV2 (one literal for every SDK module), Netty excluded as for storage. No Secrets
// Manager module (ruling O7 O-5: the Voyage key comes from an environment variable only).
lazy val awsSdkRag = Seq("bedrockruntime", "apache-client").map { artifact =>
  ("software.amazon.awssdk" % artifact % Versions.awsSdkV2)
    .exclude("software.amazon.awssdk", "netty-nio-client")
}
// parquet-mr reader for Phase 6 Parquet outputs (storage and rag, Optional scope; ruling O9).
lazy val parquetHadoop = "org.apache.parquet" % "parquet-hadoop" % Versions.parquet
// rag's Optional Parquet/Hadoop set (work order B8-1): the same three modules, scope, and versions
// as storage's Optional set (storage's settings are written out in its project and not changed).
lazy val parquetOptional = Seq(
  parquetHadoop % Optional,
  hadoopClientApi % Optional,
  hadoopClientRuntime % Optional
)
// services' Parquet/Hadoop set (work order B13-1, decisions O13-5 and M4): the same three modules
// and versions in the default (compile) scope, so they are on services' Compile and Runtime
// classpaths and in its assembly. The live backend runs storage's ParquetGraphTables reader.
// Batch modules (hadoop, entityResolution, sparkAnalytics) stay out of services.
lazy val parquetRuntime = Seq(parquetHadoop, hadoopClientApi, hadoopClientRuntime)

// ---------------------------------------------------------------------------------------------
// Packaging
// ---------------------------------------------------------------------------------------------
lazy val assemblySettings = Seq(
  assembly / assemblyJarName := s"${name.value}-${version.value}.jar",
  assembly / assemblyMergeStrategy := {
    case PathList("module-info.class") => MergeStrategy.discard
    case PathList("META-INF", "versions", _, "module-info.class") => MergeStrategy.discard
    // GraalVM native-image metadata is unused on the JVM. The AWS SDK's apache-client and
    // apache5-client jars ship different files at the same path, which Deduplicate rejects.
    case PathList("META-INF", "native-image", _*) => MergeStrategy.discard
    // Kotlin module metadata (work order B13-2): okio-jvm and the okio multiplatform jar, both
    // pulled in by the Anthropic SDK's OkHttp client (entityResolution), ship different
    // META-INF/okio.kotlin_module files. They serve the Kotlin compiler and kotlin-reflect only;
    // compiled bytecode does not read them, and nothing on these classpaths uses kotlin-reflect.
    case PathList("META-INF", f) if f.endsWith(".kotlin_module") => MergeStrategy.discard
    // Bundled third-party licence notices (for example META-INF/FastDoubleParser-LICENSE in both
    // parquet-jackson and the AWS SDK's third-party-jackson-core) differ in content; keep every
    // copy by concatenation rather than dropping one.
    case PathList("META-INF", f) if f.endsWith("-LICENSE") || f.endsWith("-NOTICE") =>
      MergeStrategy.concat
    // META-INF/services/** (for example org.apache.hadoop.fs.FileSystem and Parquet's codec and
    // provider registrations) falls through to sbt-assembly's default, filterDistinctLines, which
    // concatenates the entries of every jar instead of keeping one.
    case x =>
      val previous = (assembly / assemblyMergeStrategy).value
      previous(x)
  }
)

// The Spark runtime supplies scala-library 2.13; the job jar keeps only the Scala 3 library.
lazy val sparkJobAssemblySettings = assemblySettings ++ Seq(
  assembly / assemblyExcludedJars := {
    (assembly / fullClasspath).value.filter(_.data.getName.startsWith("scala-library-"))
  }
)

// ---------------------------------------------------------------------------------------------
// Projects. Internal dependsOn follows CLAUDE.md "Module boundaries" exactly; verifyBuildPolicy
// re-checks it on every `sbt check`.
// ---------------------------------------------------------------------------------------------
lazy val core = project
  .in(file("modules/core"))
  .settings(
    commonSettings,
    name := "scholarchain-core",
    libraryDependencies ++= Seq(upickle, typesafeConfig)
  )

// Local-runner tests (decision P4-7, validated in Phase 4 with a throwaway spike on this exact test
// classpath): org.apache.hadoop.mapreduce jobs run through Job.waitForCompletion with
// mapreduce.framework.name=local and fs.defaultFS=file:/// in the forked test JVM on Java 17 with
// the shaded client jars alone: real shuffle and sort with several reducers, a custom Partitioner,
// custom counters, map-output compression (DefaultCodec, GzipCodec, and SnappyCodec through
// snappy-java), and gzip final output. No --add-opens, no minicluster, and no extra dependency are
// needed. Hadoop logs through SLF4J; without a binding the local runner's task exceptions are
// invisible (SLF4J NOP), so the Test classpath alone carries slf4j-simple (Phase 4 A1 note (a)).
// hadoop-client-runtime declares slf4j-api 1.7.36 (runtime scope); slf4j-simple at Versions.slf4j
// brings slf4j-api 2.0.x, which replaces 1.7.36 on the Test classpath only. SLF4J 2.0 is backward
// compatible with 1.7 callers, and the cross-module tests project already runs Hadoop on that API.
// Configure it, if needed, in modules/hadoop/src/test/resources/simplelogger.properties
// (hadoop-engineer). Tests should set hadoop.tmp.dir, mapreduce.cluster.local.dir and
// mapreduce.jobtracker.staging.root.dir to a temporary directory; the last otherwise defaults to
// /tmp/hadoop/mapred/staging.
lazy val hadoop = project
  .in(file("modules/hadoop"))
  .dependsOn(core)
  .settings(
    commonSettings,
    assemblySettings,
    name := "scholarchain-hadoop",
    libraryDependencies ++= Seq(
      hadoopClientApi % Provided,
      hadoopClientRuntime % Provided,
      slf4jSimple % Test
    )
  )

lazy val entityResolution = project
  .in(file("modules/entity-resolution"))
  .dependsOn(core)
  .settings(
    commonSettings,
    assemblySettings,
    name := "scholarchain-entity-resolution",
    // The Bedrock-backed adjudicator client. Tests stay offline: Test / envVars (awsIsolationEnv)
    // blanks every AWS credential source, including AWS_BEARER_TOKEN_BEDROCK, and live calls are
    // only allowed in RequiresAws-tagged tests, which `check` excludes.
    libraryDependencies ++= Seq(anthropicJava, anthropicJavaBedrock)
  )

lazy val sparkAnalytics = project
  .in(file("modules/spark"))
  .dependsOn(core)
  .settings(
    commonSettings,
    sparkJobAssemblySettings,
    name := "scholarchain-spark",
    libraryDependencies += sparkSql % Provided,
    Test / javaOptions ++= sparkTestJavaOptions
  )

lazy val storage = project
  .in(file("modules/storage"))
  .dependsOn(core)
  .settings(
    commonSettings,
    name := "scholarchain-storage",
    // Compile: slf4j-api and the AWS SDK clients (STORAGE.md section 8). No sso, ssooidc, or sts
    // until an approved profile type is known.
    // Optional (ruling O9, finding m5): parquet-hadoop and the shaded Hadoop client pair. sbt puts
    // the Optional configuration on storage's own compile, runtime, and test classpaths
    // (CompileInternal, RuntimeInternal, TestInternal), but dependsOn(storage) maps compile->compile
    // only, so these jars do not flow to dependants. rag declares the same set itself, in the same
    // Optional scope (work order B8-1), because it reads Phase 6 Parquet through storage's
    // ParquetRows. Optional does not flow through rag either, so services declares the same set
    // itself in compile scope (parquetRuntime, work order B13-1): the services classpath and the
    // services assembly carry them for the live ParquetGraphTables reader. The batch job
    // assemblies still never receive them from storage. Only scholarchain.storage.parquet may
    // reference their classes (STORAGE.md section 1).
    libraryDependencies ++= Seq(slf4jApi) ++ awsSdkStorage ++ Seq(
      parquetHadoop % Optional,
      hadoopClientApi % Optional,
      hadoopClientRuntime % Optional
    )
  )

// rag (work order B8-1): Bedrock runtime and Apache HTTP client (awsSdkRag); the Optional
// Parquet/Hadoop set (parquetOptional), so rag's compile, test, and run classpaths can call
// storage's ParquetRows on a file:// graph root. Tests stay offline: commonSettings forks and
// applies awsIsolationEnv (every AWS credential source blanked, including
// AWS_BEARER_TOKEN_BEDROCK); VOYAGE_API_KEY, the default Voyage key variable, is blanked too.
// RequiresAws-tagged tests are excluded by commonSettings.
lazy val rag = project
  .in(file("modules/rag"))
  .dependsOn(core, storage)
  .settings(
    commonSettings,
    name := "scholarchain-rag",
    libraryDependencies ++= Seq(slf4jApi) ++ awsSdkRag ++ parquetOptional,
    Test / envVars ++= Map("VOYAGE_API_KEY" -> "")
  )

lazy val services = project
  .in(file("modules/services"))
  .dependsOn(core, rag, storage)
  .settings(
    commonSettings,
    assemblySettings,
    name := "scholarchain-services",
    // parquetRuntime: the live backend's Parquet graph reader (work order B13-1). Its transitive
    // slf4j-api 1.7.x is evicted by slf4jApi at Versions.slf4j; logback stays the one provider.
    libraryDependencies ++= Seq(
      slf4jApi,
      logbackClassic % Runtime
    ) ++ parquetRuntime
  )

// Cross-module and AWS-free contract tests (tests/**, owned by test-engineer; human decision
// P6). Test sources live in tests/src/test/scala. Nothing may depend on this project.
lazy val tests = project
  .in(file("tests"))
  .dependsOn(core, hadoop, entityResolution, sparkAnalytics, storage, rag, services)
  .settings(
    commonSettings,
    name := "scholarchain-tests",
    publish / skip := true,
    libraryDependencies ++= Seq(
      sparkSql % Test,
      hadoopClientApi % Test,
      hadoopClientRuntime % Test
    ),
    // Exactly one SLF4J provider on this classpath (review finding M1): Spark's
    // log4j-slf4j2-impl. services' Runtime logback would otherwise leak in through dependsOn.
    // Spark's logging setup and log-level control assume the log4j2 backend.
    // One Apache Commons Logging API (review finding R2-N3): keep Spark's jcl-over-slf4j, drop
    // commons-logging, which arrives only through hadoop-client-runtime (runtime scope). Every
    // Spark POM on this classpath excludes commons-logging in favour of jcl-over-slf4j, and
    // jcl-over-slf4j already came first on the classpath, so it was the copy actually loaded.
    excludeDependencies ++= Seq(
      ExclusionRule("ch.qos.logback", "logback-classic"),
      ExclusionRule("ch.qos.logback", "logback-core"),
      ExclusionRule("commons-logging", "commons-logging")
    ),
    Test / javaOptions ++= sparkTestJavaOptions
  )

lazy val modules: Seq[ProjectReference] =
  Seq(core, hadoop, entityResolution, sparkAnalytics, storage, rag, services, tests)

// Aggregating root, project id `scholarchain`. It has no sources and no classpath dependencies.
lazy val scholarchain = project
  .in(file("."))
  .aggregate(modules: _*)
  .settings(
    name := "scholarchain",
    publish / skip := true,
    sourcesInBase := false,
    Compile / unmanagedSourceDirectories := Nil,
    Test / unmanagedSourceDirectories := Nil,
    verifyBuildPolicy := {
      val log = streams.value.log
      val graph = buildDependencies.value.classpath.map { case (ref, deps) =>
        ref.project -> deps.map(_.project.project).toSet
      }
      val root = baseDirectory.value.toPath
      val projectBases = baseDirectory.all(ScopeFilter(inAnyProject)).value.map(_.toPath)
      val allDeps = libraryDependencies.all(ScopeFilter(inAnyProject)).value.flatten
      val overrides = dependencyOverrides.all(ScopeFilter(inAnyProject)).value.flatten
      val scalaVersions = scalaVersion.all(ScopeFilter(inAnyProject)).value
      val testIsolation = Def
        .task(
          (thisProject.value.id, (Test / fork).value, (Test / envVars).value)
        )
        .all(ScopeFilter(inAnyProject))
        .value
      val testTags = Def
        .task((thisProject.value.id, (Test / testOptions).value))
        .all(ScopeFilter(inAnyProject))
        .value
      val problems =
        BuildPolicy.checkGraph(graph) ++
          BuildPolicy.checkRevisions(allDeps) ++
          BuildPolicy.checkRevisions(overrides, "dependencyOverrides") ++
          BuildPolicy.checkScalaVersions(scalaVersions) ++
          BuildPolicy.checkPluginLedger(root) ++
          BuildPolicy.checkSbtVersionLedger(root) ++
          BuildPolicy.checkMetaBuildFiles(root, projectBases) ++
          BuildPolicy.checkImagePin("Versions.javaRuntimeImage", Versions.javaRuntimeImage) ++
          BuildPolicy.checkExactPin("Versions.pyyaml", Versions.pyyaml) ++
          BuildPolicy.checkScalafmtMirror(root, Versions.scalafmt) ++
          BuildPolicy.checkTestIsolation(testIsolation, awsIsolationEnv, Set("scholarchain")) ++
          BuildPolicy.checkTagExclusion(testTags, RequiresAwsTag, Set("scholarchain")) ++
          AwsIntegrationTest.checkPolicy(awsIsolationEnv)
      problems.foreach(p => log.error(s"verifyBuildPolicy: $p"))
      if (problems.nonEmpty)
        throw new MessageOnlyException(s"verifyBuildPolicy: ${problems.size} violation(s)")
      log.info(
        s"verifyBuildPolicy: module graph, ${allDeps.distinct.size} pinned dependencies, " +
          s"${overrides.distinct.size} pinned overrides, plugin and sbt pins, meta-build files, " +
          "image digest, PyYAML pin, scalafmt mirror, forked AWS-isolated tests, " +
          s"$RequiresAwsTag excluded by default, and the awsIntegrationTest opt-in gate OK"
      )
    },
    // markTestRun: load-time hash, policy and format checks, hash before tests (must equal the
    // load-time hash), every Test / test, hash after tests (must equal both), then the marker.
    // Defined only in project/TestMarker.scala; see TestMarker.rootSettings.
    TestMarker.rootSettings,
    // Python dataset checks required by markTestRun (project/DatasetChecks.scala).
    DatasetChecks.rootSettings,
    // DockerLocal.tag validates SCHOLARCHAIN_IMAGE_TAG before anything is staged or built. (sbt
    // runs the services/assembly dependency first.)
    dockerBuildLocal := {
      val tag = DockerLocal.tag(version.value)
      DockerLocal.build(
        baseDirectory.value.toPath,
        "services",
        tag,
        (services / assembly).value.toPath,
        Versions.javaRuntimeImage,
        streams.value.log
      )
    },
    dockerStageLocal := {
      val tag = DockerLocal.tag(version.value)
      val context = DockerLocal.stage(
        baseDirectory.value.toPath,
        "services",
        (services / assembly).value.toPath,
        streams.value.log
      )
      streams.value.log.info(s"dockerStage: image reference would be scholarchain-services:$tag")
      context.toFile
    }
  )
