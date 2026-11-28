# Orchestrator full check after IR12-1 (§8.2; O12-7)

## Attempt 1: stopped (stall, not a result)

- Command: `sbt -batch check` from the repository root, started 2026-11-27 about 13:33 CST in the
  background, log in the session scratchpad (`p12-check-1.log`).
- Output stopped at 13:42 after 151 completed suites (all passed; 387 Python tests passed); no further
  output for more than 30 minutes, sbt JVM idle (CPU about 0 %).
- Read-only thread dump (`jcmd <pid> Thread.print`): the main thread waited on task completion and a
  `sbt.ForkTests$Acceptor` thread waited for a forked test JVM to connect; no child process existed.
  Cause not established (same class as the Phase 11 backgrounded-check stalls).
- The orchestrator stopped its own sbt process (`kill <pid>`); recorded exit `EXIT=143`. No result is
  claimed from this attempt.

## Attempt 2: passed

- Command: `sbt -batch check` from the repository root, background, log `p12-check-2.log`.
- Exit status: **0**. `[success] Total time: 1691 s (0:28:11.0), completed Nov 27, 2026, 2:33:16 PM`.
- Scala test totals (per module `Passed: Total` lines): 693, 598, 257, 638 (4 ignored), 152 (1 ignored),
  414 (3 ignored), 132, 1399 = **4,283 passed, 0 failed, 0 errors, 8 ignored** (Phase 11: 4,177; +106 new
  `scholarchain.tests.infra` tests).
- Python: `datasetPythonTests: OK: Ran 387 Python tests (exit 0)`.
- New suites: SmokeTestScriptSuite 9, BoundedPipelineScriptSuite 23, GuardedScriptsStaticSuite 20,
  PlanScriptSuite 21, TerraformSourceSuite 33; each `0 failed, 0 ignored`.
- `markTestRun`: `wrote .claude/.last-test-run (inputs-sha256=e8285d7f9d270a844f8d258ec04719527bf79fca5d2d73d9561b9ae5b6ea78ec over 776 relevant files)`;
  the before-tests and build-load hashes are the same value.

This is offline validation only. No AWS call, Terraform plan or deployment is implied.
