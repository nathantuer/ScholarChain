# Review R-C8 (code-reviewer, read-only): closing changes

Archived by the orchestrator from the reviewer's report (2026-11-24). Commands: none. Relied on the
orchestrator's final check (exit 0, 2,258 passed, 0 failed, 8 ignored, `cb160459…2814`).

**Verdict: APPROVE. No blocking findings.**

- **B8-2 / H8-6 (`project/AwsIntegrationTest.scala`, `project/BuildPolicy.scala`, `build.sbt`):**
  PASS.
  - Default builds stay isolated: fork, `awsIsolationEnv` and the tag exclusion in every project.
    `verifyBuildPolicy` asserts the exclusion, that no `--include-tags` is present, and the
    isolation floor, and runs a gate self-check.
  - The gate is exact: `SCHOLARCHAIN_AWS_IT` must be exactly "1", the profile must be named (not
    `default` or `scholarchain-no-aws`), and the Region must match the pattern. Without that, the
    command refuses before any task runs.
  - `--dry-run` cannot reach AWS.
  - Settings changes are transient (`appendWithoutSession`).
  - The command never runs `markTestRun` and reads no credentials.
  - Only the two `/dev/null` config-file overrides are released in the fork; metadata and the
    static, container and Anthropic credentials stay blocked.
  - Every listed suite exists, and the `check` alias does not include the command.
- **I8-2 / H8-7:** PASS.
  - `WriteVectors` now names only the test index (`iam.tf:109-114`). The runtime role and the
    Phase 8 roles are unchanged.
  - Confirmed in code: no loader path needs `PutVectors` or `GetVectors` on a production index.
    `load-vectors` refuses first; `status` and `abandon-load --store s3-vectors` use only DynamoDB;
    `embedding-status` uses only DynamoDB; `verify-embedding-manifest` uses only S3;
    `S3VectorsIT` uses only the test index.
  - The plan counts are labelled derived, and the arithmetic checks.
- **I8-3 runbook:** PASS. It matches the code.
- **S8-7:** PASS. `STORAGE.md:43` is redacted. The only private-path hits are under the gitignored
  `.terraform/plugin_path` files. The orchestrator confirmed with `git check-ignore`: `.gitignore:72`.

## Findings (deferred to before the AWS window; owners)

- **MINOR-1 (build-engineer; runbook: infra-engineer):** a live run can report success with zero
  tests executed. Rag live suites `assume`-skip when their variables are unset, and success does
  not check the counts. Fix: fail or log when no test ran; the runbook should tell the human to
  check the executed and skipped counts.
- **MINOR-2 (build-engineer):** no policy check asserts that the `check` alias excludes the
  command. It holds today by inspection.
- **MINOR-3 (build-engineer):** no unit tests for `AwsIntegrationTest.parse` and for some gate
  cases (`scholarchain-no-aws`, malformed Region, wrong-project suite, `--dry-run` combinations).
- **NIT-1 (build-engineer):** `gate(sys.env)` reads the sbt JVM's environment, so a long-lived
  `sbt --client` server keeps an exported opt-in. The runbook uses `sbt -batch`.
- **NIT-2 (infra-engineer):** README.md:1010-1013 still says the loader subcommands are "not
  verified"; this review verified them. The `iam.tf:5` header comment should say "test index only".

Risk: the opt-in path has never run end to end (H8-5). The first approved window should start with
`--dry-run` and then a single suite, and check the executed counts.
