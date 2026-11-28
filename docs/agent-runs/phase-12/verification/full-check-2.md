# Orchestrator final full check (§8.2; H12-E3 item 7, H12-E4)

Covers the final implementation after IR12-2..IR12-5 and T12-2/T12-3. The earlier marker
(`full-check-1.md`) did not cover the changed scripts and is not relied on.

- Command: `sbt -batch check` from the repository root, started 2026-11-27 about 18:30 CST in the
  background, log in the session scratchpad (`p12-check-3.log`).
- Exit status: **0**. `[success] Total time: 1792 s (0:29:52.0), completed Nov 27, 2026, 7:00:40 PM`.
- Scala test totals (per module `Passed: Total` lines): 598, 257, 693, 638 (4 ignored), 414 (3 ignored),
  132, 1442, 152 (1 ignored) = **4,326 passed, 0 failed, 0 errors, 8 ignored** (Phase 11 baseline
  4,177 + 149 `scholarchain.tests.infra` tests). No `==> X` failure line in the log.
- Python: `datasetPythonTests: OK: Ran 387 Python tests (exit 0)`.
- `markTestRun`: `wrote .claude/.last-test-run (inputs-sha256=9c0862800d597e580cbfcc4b14b59146e326d8fb13579c403bf477722ac633cd over 777 relevant files)`;
  the before-tests and build-load hashes are the same value.
- Residual: scripts and Terraform files are not in the §8.1 hash; this run executed every infra suite
  against their current content.

Offline validation only. No AWS call, Terraform plan or deployment is implied.
