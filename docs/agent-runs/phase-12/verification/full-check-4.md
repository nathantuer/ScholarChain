# Orchestrator closure full check (§8.2, H12-G1)

- Command: `sbt -batch check` from the repository root, started 2026-11-28 about 00:28 CST in the
  background, log in the session scratchpad (`p12-check-5.log`).
- Exit status: **0**. `[success] Total time: 1699 s (0:28:19.0), completed Nov 28, 2026, 12:57:03 AM`.
- Scala test totals (per module `Passed: Total` lines): 414 (3 ignored), 638 (4 ignored), 152
  (1 ignored), 598, 693, 1444, 132, 257 = **4,328 passed, 0 failed, 0 errors, 8 ignored** (equal to
  full-check-3). No `==> X` failure line.
- Python: `datasetPythonTests: OK: Ran 387 Python tests (exit 0)`.
- `markTestRun`: `wrote .claude/.last-test-run (inputs-sha256=755d7f701c22dbb23498529620455b9615619cb3860f2e826ab1b5c78cc74408 over 777 relevant files)`;
  the before-tests and build-load hashes are the same value, and equal full-check-3: no relevant
  file changed since then.

Offline validation only. The infra and script files are outside the §8.1 hash; they are covered by
the infra suites in this run and were not changed after full-check-3.
