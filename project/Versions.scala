// ScholarChain dependency ledger (docs/agents.md section 3.2, P5).
//
// Every Scala, library, and container-runtime version literal used by build.sbt lives here, and so
// does the PyYAML pin that the Python dataset checks require at run time.
// sbt itself is pinned in project/build.properties; sbt plugins are pinned in project/plugins.sbt.
// Those three files together are the single version ledger.
//
// Ownership: build-engineer owns the structure (adding or removing entries, comments, names).
// dependency-updater may change version values only. Keep each value a plain string literal in
// the form N.N[.N...][-qualifier] so the guard's version masking can admit value-only edits.
// No ranges, no "latest", no "+", no SNAPSHOT dependencies. `sbt check` enforces this
// (verifyBuildPolicy).
object Versions {

  // ScholarChain's own artifact version (not a dependency).
  final val scholarchain = "0.1.0-SNAPSHOT"

  // Scala 3 LTS line. 3.3.9 depends on scala-library 2.13.18; Spark 4.1.3 ships scala-library
  // 2.13.17 (scala.version in the Spark 4.1.3 parent POM). The assembly leaves scala-library
  // out, so the cluster's 2.13.17 is used at run time, one patch below what 3.3.9 was compiled
  // against. That this mismatch is harmless is unverified until the EMR run.
  final val scala3 = "3.3.9"

  // JVM bytecode and API target (javac --release / scalac -release). Spark 4.x requires Java 17+.
  final val javaRelease = "17"

  // JSON: one library for the whole Scala codebase.
  final val upickle = "4.4.3"

  // Configuration: versioned HOCON configuration files, parsed by `core`'s loader
  // (Lightbend/Typesafe Config, Apache-2.0 per its POM; no compile or runtime dependencies).
  final val typesafeConfig = "1.4.9"

  // Tests: MUnit everywhere.
  final val munit = "1.3.6"

  // Logging: API at compile scope, implementation at Runtime scope (services only).
  // slf4j-api matches the slf4j version Spark 4.1.3 ships (2.0.17), so the cross-module tests
  // project (which puts Spark and the runtime modules on one classpath) sees no slf4j eviction.
  // Also the version of slf4j-simple, the Test-only SLF4J provider of the hadoop project
  // (slf4j-api and slf4j-simple are released in lockstep; one literal keeps them together).
  final val slf4j = "2.0.17"
  final val logback = "1.5.38"

  // Official Anthropic Java SDK (com.anthropic:anthropic-java, MIT) and its Amazon Bedrock backend
  // (com.anthropic:anthropic-java-bedrock, MIT), used only by entityResolution (work order DP3-B).
  // Both artifacts are released in lockstep, so one literal pins both.
  // Pinned to the newest release BELOW 3.0.0: SDK releases 3.0.0 and later send API version
  // 2026-10-21, which Amazon Bedrock accepts only for Claude 4.7 and later models; the target
  // model (Claude Haiku 4.5) is earlier. Do not move this pin to 3.x without a model change and
  // human approval.
  final val anthropicJava = "2.75.0"

  // Hadoop and Spark are Provided: the EMR runtime (emr-spark-8.2.0) supplies both. Hadoop is
  // aligned with the hadoop.version that Spark 4.1.3 is built against (3.4.2) so both batch
  // modules see one Hadoop.
  final val hadoop = "3.4.2"
  final val spark = "4.1.3"

  // AWS SDK for Java 2.x (software.amazon.awssdk): one value for every SDK module the build names
  // directly (storage: s3, dynamodb, s3vectors, neptunedata, apache-client; rag: bedrockruntime,
  // apache-client). 2.46.8 is the SDK version already on the build through
  // anthropic-java-bedrock (entityResolution), so the cross-module tests classpath sees one SDK
  // version (Phase 7 decision O2, STORAGE.md section 8).
  // dependency-updater may change the value (all SDK modules move together; a change must keep the
  // anthropic-java-bedrock alignment or report the eviction); build-engineer owns the entry.
  final val awsSdkV2 = "2.46.8"

  // parquet-mr (org.apache.parquet:parquet-hadoop), storage's reader for the Phase 6 Parquet
  // outputs, Optional scope in storage and rag (ruling O9; work order B8-1). 1.16.0 is the
  // parquet-mr version Spark 4.1.3 uses, so the reader matches the writer and the cross-module
  // tests classpath sees one Parquet version (decision O2, STORAGE.md section 8).
  // dependency-updater may change the value only together with a Spark move that keeps this
  // alignment; build-engineer owns the entry.
  final val parquet = "1.16.0"

  // scalafmt core. sbt-scalafmt and the scalafmt CLI read the version from .scalafmt.conf, which
  // must carry the same literal; verifyBuildPolicy (part of `sbt check`) fails when they differ.
  final val scalafmt = "3.11.5"

  // PyYAML for the Python dataset checks that `sbt check` runs (datasets/scripts, datasets/tests;
  // human decision D4). Not a JVM dependency and never installed by the build: DatasetChecks
  // (project/DatasetChecks.scala) requires the `python3` on PATH to import exactly this version.
  final val pyyaml = "6.0.2"

  // Pinned Java runtime base image for local container builds (docker/**), passed to the
  // Dockerfile as a build argument. Tag and index digest verified against registry-1.docker.io.
  final val javaRuntimeImage =
    "eclipse-temurin:17.0.20.1_1-jre-noble@sha256:e13d2fc95a199cda333a2d8ce67a48727029dda50782bb8ecaced710932ac920"
}
