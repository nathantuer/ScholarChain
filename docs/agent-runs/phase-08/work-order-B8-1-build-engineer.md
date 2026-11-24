# Work order B8-1: build-engineer, rag dependencies for Phase 8

Budget: 40 minutes wall clock. Write `build.sbt` and `project/*` (structure; ledger entries) only.
Follow `docs/agent-runs/phase-08/phase8-common-rules.md`. No AWS calls (fetching artifacts from
Maven Central is allowed), no Git writes. Report with the `docs/agents.md` §7 contract.

## Changes

1. **Bedrock runtime for rag:** `software.amazon.awssdk:bedrockruntime` at `Versions.awsSdkV2`
   (2.46.8; the same value as the other SDK modules; one literal), plus the HTTP client module the
   storage project already uses (`apache-client`) if rag needs it explicitly. rag uses
   `BedrockRuntimeClient.invokeModel` for Amazon Titan Text Embeddings V2 (RAG.md §5.1).
   No Secrets Manager module (ruling O7, O-5: Voyage key by environment variable only).
2. **Parquet reading from rag:** rag reads Phase 6 Parquet tables through storage's
   `ParquetRows` (module graph rag → storage). Storage has parquet-hadoop and the shaded Hadoop
   jars in `Optional` scope (Phase 7 ruling O9), which do not flow to dependants. Make them
   available to rag's Compile, Test and `run` classpaths in the same scope and with the same
   exclusions as storage (no new versions), so that `rag/Test` can read a Parquet fixture and a
   local `rag/runMain` dry run can read a `file://` graph root. Do not change storage's settings.
3. **Offline tests for rag:** rag's `Test / envVars` (and forking, if storage forks) get the same
   AWS-credential isolation storage and entityResolution use (blank `AWS_*`, including
   `AWS_BEARER_TOKEN_BEDROCK`, and the profile variables), plus `VOYAGE_API_KEY` blanked, so no
   rag test can reach AWS or Voyage. Keep `RequiresAws` excluded from `sbt check` for rag as for
   every project.
4. Keep the module graph unchanged and every build-policy check (`verifyBuildPolicy`, single
   ledger, no ranges) passing; update the policy if it enumerates allowed SDK modules.

5. Update the build.sbt comment near the storage Parquet/Hadoop `Optional` settings (about lines
   305-309) that says those jars stay out of rag (review R-D8-2 NIT-8).

## State of the tree

D8-1 has **not** run yet; the tree compiles. Run `sbt -batch "storage/Test/compile"` too and report
it green.

## Validation

- `sbt -batch "rag/Test/compile"` and `sbt -batch "verifyBuildPolicy"` (or the policy task's real
  name), each short; report exit codes. Show `rag/dependencyTree` lines (or `show
  rag/Compile/dependencyClasspath` filtered) proving bedrockruntime 2.46.8 and parquet-hadoop are
  present and that no second AWS SDK version appears.
- `sbt -batch "storage/Test/compile"` may fail because D8-1 added an enum case that storage matches
  exhaustively (S8-1 fixes it); report it but do not act on it.
