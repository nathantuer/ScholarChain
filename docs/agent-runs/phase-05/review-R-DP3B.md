# Review R-DP3B (code-reviewer, read-only), 2026-11-19

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Part 1, DP3-B (build-engineer): APPROVE.** 2 MINOR and 2 NOTE; none blocks Phase 5.
**Part 2, ER-F4 Markdown (entity-resolution-engineer): APPROVE.** No findings.

## DP3-B agent report (summary, archived here)

- **Pins.** `com.anthropic:anthropic-java` and `anthropic-java-bedrock` are pinned at 2.75.0, the newest release below 3.0.0, which the agent found from Maven metadata.
  - Both are MIT-licensed, released in lockstep, and pinned by one ledger literal.
  - They are wired into `entityResolution` only.
  - The jars contain `com.anthropic.bedrock.backends.BedrockMantleBackend` and `BedrockBackend`.
- **New transitive artifacts:**
  - AWS SDK 2.46.8 core (auth, regions, sdk-core and others), eventstream 1.0.1;
  - Jackson 2.19.4, classmate 1.7.0, victools jsonschema 4.38.0;
  - Kotlin stdlib and reflect 1.9.x, OkHttp 4.12.0, Okio 3.6.0;
  - OpenTelemetry API 1.62.0, swagger-annotations 2.2.50, error_prone_annotations 2.50.0;
  - standardwebhooks 1.2.0, reactive-streams 1.0.4, slf4j-api 2.0.16.
  - Only the Anthropic licenses were verified from the POMs.
- **Checks.** entityResolution/test passed 589. verifyBuildPolicy counts 15 pins.
- **Network.** The agent also fetched Maven metadata and POMs with `curl`. This was read-only, but goes beyond sbt resolution.

## Verified

- The ledger pin and its rationale are in `Versions.scala:43-50`. The coordinates are at `build.sbt:159-163`, and the dependency is wired into entityResolution only (`:243`).
- The module graph (`BuildPolicy.scala:37-55`) is unchanged.
- Test isolation via `commonSettings` (fork, blanked AWS variables, the `RequiresAws` exclusion) still applies.
- The pin count of 15 is consistent. No source uses the SDK yet.
- **Part 2:** the placeholder wording preserves the meaning. No personal path remains in `modules/`, outside `target/`.

## Findings (block Phase 5: no)

- **MINOR-1.** `awsIsolationEnv` does not blank the `ANTHROPIC_API_KEY`, `ANTHROPIC_AUTH_TOKEN` and `ANTHROPIC_BASE_URL` variables (and the related ones the SDK reads). Forked tests inherit the caller's environment, so a future `fromEnv` client could reach the network with a real key. **This must be fixed before the Bedrock adjudicator code lands.** Routed to build-engineer as DP3-B2.
- **MINOR-2.** The comment at `build.sbt:93-94` says no SDK is on the classpath yet. That is now false. Routed to DP3-B2.
- **NOTE-3.** `entityResolution/assembly` has not been exercised. The fat jar may hit META-INF merge conflicts, or a Jackson clash under Hadoop. To be done before Phase 13/15 packaging.
- **NOTE-4.** The orchestrator's ledger said "tests 34 (so no Jackson/Spark conflict)". This is unsupported: no Spark code is loaded by the tests. **Corrected in the ledger:** the conflict is untested, and is a Phase 6 risk.

## Human questions

1. The absolute private paths and the username still appear in phase-05 evidence under `docs/agent-runs/` (and in earlier phases, already committed). Should they be redacted before the commit? The orchestrator reads H23 ("committed documentation") as yes for phase-05. This is planned as a pre-commit step, because live work orders need real paths.
2. Add the `ANTHROPIC_*` isolation now? The orchestrator is doing so (DP3-B2), as a precondition of ER-G1.
3. Run `entityResolution/assembly` before the dependency is accepted for packaging? Deferred to before Phase 13/15. It is not a Phase 5 gate.
