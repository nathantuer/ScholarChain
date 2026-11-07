# Work order: build-engineer, Phase 3 dispatch 01

**Owner:** build-engineer. **Level:** L1. **Scope:** `project/Versions.scala` (one new ledger entry) and `build.sbt` (one new dependency on `core`). Nothing else.

## Why

README Phase 3 (line 1078) requires domain-engineer to build "a configuration loader using environment variables plus versioned HOCON or YAML files". The build pins only uPickle, MUnit, slf4j, logback, Hadoop and Spark (`project/Versions.scala`); none parses HOCON or YAML. Without a parser, domain-engineer cannot meet the requirement inside `modules/core/**`. Orchestrator decision D-P3-1 (`progress-ledger.md`): add the Lightbend/Typesafe Config library (HOCON), which supports file-based configuration with environment-variable substitution.

## Tasks

1. Add a ledger entry to `project/Versions.scala`, for example `final val typesafeConfig = "<version>"`, with a short comment in the file's existing style (purpose; HOCON configuration for `core`; Apache 2.0 license if you confirm it from the artifact's POM).
   - Use the newest **1.4.x** release of `com.typesafe:config` that you can show resolves from Maven Central through sbt's normal resolution. Do not guess a version: show the evidence (for example `sbt -batch "core/update"` resolving it, or the coursier cache path of the downloaded jar and POM).
   - The value must be a plain literal in the `N.N[.N...]` form so dependency-updater can later bump it (`docs/agents.md` §3.2).
2. Add `"com.typesafe" % "config" % Versions.typesafeConfig` to the `core` project's `libraryDependencies` in `build.sbt` (Compile scope). Keep `core` free of project-internal dependencies.
3. Confirm `verifyBuildPolicy` still passes. Its dependency count goes from 11 to 12. If the policy has an allow-list or count that must change, change it only in `project/BuildPolicy.scala` and report it.
4. Run `sbt -batch check` and paste the exit status and the `verifyBuildPolicy` and `markTestRun` lines.

## Constraints

- Do not change any other dependency, plugin, setting, alias, or file. Do not touch `modules/**`, `datasets/**` or `tests/**`.
- No transitive surprises: report the transitive dependencies that `com.typesafe:config` brings in (it is expected to have none).
- Do not stage, commit or push.
- Another agent (dataset-engineer) works in `datasets/**` at the same time and may run `sbt -batch check` near the end of its run. If an sbt run fails because another sbt instance holds the server lock, wait for it to finish and rerun once; report it if it happens.

## Report

Use the report contract in `docs/agents.md` §7. Include the chosen version, the evidence that it resolves, and the exact `sbt -batch check` result.
