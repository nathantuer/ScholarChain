# Agent report B7 (build-engineer), verbatim

```text
STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: B7. Add the ledger entries awsSdkV2 = "2.46.8" and parquet = "1.16.0". Add the AWS SDK v2 sync clients (s3, dynamodb, s3vectors, neptunedata, apache-client) to storage in Compile scope. Add parquet-hadoop and the shaded Hadoop client pair to storage in Optional scope. Show that rag and services do not get them. Run the listed checks.
FILES CREATED: none
FILES MODIFIED: project/Versions.scala, build.sbt
COMMANDS RUN (I checked with ps for running sbt JVMs before every sbt run and found none each time. Logs are in <scratchpad>/b7-*.log):
1. sbt -batch "storage/update": exit 0 ("[success] Total time: 4 s").
2. sbt -batch "export storage/Compile/dependencyClasspath" "export storage/Test/dependencyClasspath" "export storage/Runtime/dependencyClasspath": exit 0.
3. sbt -batch "storage/Test/compile": exit 0 ("[success] Total time: 3 s"). Zinc compiled nothing new because the existing storage sources were already up to date. No storage source references org.apache.parquet or org.apache.hadoop yet (grep found nothing).
4. sbt -batch "export services/Compile/dependencyClasspath" "export services/Runtime/fullClasspath" "export rag/Compile/dependencyClasspath" "export rag/Runtime/fullClasspath" "export services/assembly/fullClasspath": exit 0. The last export printed nothing, so I reran that check with command 5.
5. sbt -batch "show services/assembly/fullClasspath": exit 0.
6. sbt -batch "tests/Test/compile": exit 0 ("[success] Total time: 8 s"). It printed no warnings at all, so no eviction warnings.
7. sbt -batch "tests/evicted" "export tests/Test/dependencyClasspath": exit 0.
8. sbt -batch verifyBuildPolicy scalafmtSbtCheck: exit 0. Output: "[info] verifyBuildPolicy: module graph, 23 pinned dependencies, 0 pinned overrides, plugin and sbt pins, meta-build files, image digest, PyYAML pin, scalafmt mirror, and forked AWS-isolated tests OK", then the scalafmt check passed ("[success]").
TEST RESULTS: not run. The work order forbids the full check and asks for no test runs; the orchestrator runs `sbt -batch check`.
VALIDATION RESULTS:
- Storage resolution and the AWS SDK version: storage Compile, Test and Runtime dependencyClasspath each have the same 34 software.amazon.awssdk artifacts, all at 2.46.8: annotations, apache-client, apache5-client, arns, auth, aws-core, aws-json-protocol, aws-query-protocol, aws-xml-protocol, checksums, checksums-spi, crt-core, dynamodb, endpoints-spi, http-auth, http-auth-aws, http-auth-aws-eventstream, http-auth-spi, http-client-spi, identity-spi, json-utils, metrics-spi, neptunedata, profiles, protocol-core, regions, retries, retries-spi, s3, s3vectors, sdk-core, third-party-jackson-core, utils, utils-lite. netty-nio-client: 0 occurrences. sso, ssooidc, sts: absent. apache-client exists at 2.46.8 (resolved), which settles that open question in STORAGE.md section 8.
- Parquet and Hadoop on all three storage classpaths (Compile, Test, Runtime): parquet-hadoop, parquet-column, parquet-common, parquet-encoding, parquet-format-structures, parquet-jackson: all 1.16.0. hadoop-client-api 3.4.2 and hadoop-client-runtime 3.4.2. Codec libraries: snappy-java 1.1.10.7, zstd-jni 1.5.7-3, aircompressor 2.0.2, commons-pool 1.6. The shaded Hadoop pair resolves together with parquet-hadoop, so no fallback to hadoop-common was needed. Whether parquet-mr links against it at compile time and at run time is not proven yet. That is left to storage-engineer, as the work order says.
- The Optional scope works: these classpaths have 0 parquet, hadoop, snappy, zstd, aircompressor or commons-pool entries: services Compile/dependencyClasspath (56 entries), services Runtime/fullClasspath (59), rag Compile/dependencyClasspath (55), rag Runtime/fullClasspath (56) and services/assembly/fullClasspath (59). Each of these still has the AWS SDK (s3vectors 2.46.8 present), as intended.
- tests/Test/compile: succeeded with no eviction warnings. Parquet: one version, 1.16.0. Hadoop: client-api and client-runtime 3.4.2 only. AWS SDK: 34 artifacts, all 2.46.8. Netty: 4.2.7.Final only, from Spark; no SDK Netty. `tests/evicted` lists (at info level, except one): slf4j-api 2.0.17 over {2.0.16, 1.7.36} (the one [warn] "suspected binary incompatible"; the 1.7.36 comes from the AWS SDK utils, sdk-core and regions and from httpclient5; SLF4J 2 is backward compatible with 1.7 callers); jackson-core and jackson-databind 2.19.4 over 2.17.2; commons-codec 1.17.1 over 1.11; httpcore 4.4.16 over 4.4.13; httpcore5 5.4.2 over 5.4; Kotlin stdlib, stdlib-jdk8 and reflect; scala3-library 3.3.9 over {3.3.1, 3.3.7}. No eviction for parquet, Hadoop, the AWS SDK or Netty. Jackson on the tests classpath is mixed: core and databind 2.21.2 (from Spark), with datatype-jdk8 and module-kotlin at 2.19.4 (from the Anthropic SDK). The AWS SDK and parquet use shaded Jackson (third-party-jackson-core, parquet-jackson).
- verifyBuildPolicy passed (all version literals are in the ledger). scalafmtSbtCheck passed.
- git status shows that I modified only build.sbt and project/Versions.scala.
ASSUMPTIONS:
- sbt's Optional configuration is on storage's own CompileInternal, RuntimeInternal and TestInternal classpaths, and dependsOn(storage) (compile->compile) does not pass it on. I confirmed this from the classpath exports above, not from documentation.
- The slf4j, Jackson, httpcore and Kotlin evictions I did not attribute are probably older than this change, because entityResolution already brings in the AWS SDK core and the Anthropic SDK. I did not run a baseline before the change to confirm it.
RISKS:
- The AWS SDK also brings in apache5-client (httpclient5 5.6.1 and httpcore5) and crt-core along with apache-client. These are SDK dependencies and I did not exclude them. Only netty-nio-client is excluded, and it was not pulled in anyway.
- commons-logging resolves to 1.3.0 on storage (from parquet and the Hadoop path) but 1.2 on rag. Harmless, but storage and services use different versions.
- The mixed Jackson minor versions on the tests classpath may matter if a cross-module test uses Anthropic SDK classes together with Spark. Not caused by this change.
- Untested: linking the parquet-mr Group reader against the shaded Hadoop pair (Configuration, Path, HadoopInputFile, codecs), and a local read of a Phase 6 fixture. storage-engineer has to prove both.
- The full `sbt check` was not run.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The orchestrator runs `sbt -batch check` (docs/agents.md §8.2) and code review. storage-engineer then proves that the parquet reader compiles and runs against these jars.
```
