# Work order B7: build-engineer, storage dependencies

Budget: 30 minutes. Write `build.sbt` and `project/Versions.scala` only (structure: adding ledger
entries and dependencies is build-engineer's, `docs/agents.md` §3.2). No application source, no
AWS, no Git writes. Follow the limits in `docs/agent-runs/phase-07/storage-common-rules.md`
(no AWS calls; guard blocks are reported, never retried).

Source: `modules/storage/STORAGE.md` §8 (dependencies) and §1 (packages), and
`docs/agent-runs/phase-07/review-R-D7.md` ruling O9 (m5). Maven Central facts:
`docs/agent-runs/phase-07/aws-docs-verification.md` ("Maven Central").

1. **Ledger** (`project/Versions.scala`): add `awsSdkV2 = "2.46.8"` (the AWS SDK for Java 2.x
   version already on the build through `anthropic-java-bedrock`; one value for every SDK module)
   and `parquet = "1.16.0"` (the parquet-mr version Spark 4.1.3 uses). Comment each entry: what it
   pins, why that value (alignment, decision O2), who may change it.
2. **`storage` project** (`build.sbt`), Compile scope:
   `software.amazon.awssdk` `s3`, `dynamodb`, `s3vectors`, `neptunedata`, `apache-client`, all at
   `Versions.awsSdkV2`. Exclude `netty-nio-client` if it is pulled in (only synchronous clients are
   used). Do not add `sso`, `ssooidc` or `sts` (no approved profile type is known yet).
3. **Parquet reading, `Optional` scope (ruling O9 m5)** in `storage`:
   `org.apache.parquet:parquet-hadoop:Versions.parquet` plus the Hadoop client jars already
   defined (`hadoopClientApi`, `hadoopClientRuntime`, `Versions.hadoop`). `Optional` keeps them off
   the classpath of `rag`, `services` and their assemblies. Add them to `storage`'s Test classpath
   too (so storage tests can read a Parquet fixture). If the shaded Hadoop pair cannot satisfy
   parquet-hadoop, report it with the exact error and fall back to `hadoop-common` with exclusions
   only if that is small; otherwise report BLOCKED with the evidence.
4. **Checks (each with exact command and exit status):**
   - `sbt -batch "storage/update"` and `sbt -batch "storage/Test/compile"`: resolution succeeds;
     report the resolved versions of every `software.amazon.awssdk` artifact on
     `storage/Compile/dependencyClasspath` (all must be 2.46.8) and of parquet and Hadoop.
   - `sbt -batch "services/Compile/dependencyClasspath"`: report that no parquet or Hadoop jar
     appears (prove the Optional scope works). Same for `rag`.
   - `sbt -batch "tests/Test/compile"` (the cross-module project that puts Spark and storage on one
     classpath): succeeds; report any eviction warnings for parquet, Hadoop, Jackson, Netty or the
     AWS SDK.
   - `sbt -batch verifyBuildPolicy` passes (version literals only in the ledger).
   - A one-file compile probe is not allowed (you may not write under `modules/`). The compile of
     parquet classes is proven later by storage-engineer.
5. Check with `ps` that no other sbt JVM is running before each sbt run. Do not run the full
   `check`; the orchestrator runs it.

Report with the `docs/agents.md` §7 contract, including the dependency tree facts above.
