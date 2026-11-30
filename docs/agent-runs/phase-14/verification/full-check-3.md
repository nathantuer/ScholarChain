# Phase 14 full check 3 (§8.2): PASSED

- Command: `sbt -batch check` in `~/ScholarChain`, run by the orchestrator in the background. Log:
  `<scratchpad>/full-check-3.log`.
- Start 2026-11-29T22:05:18Z (16:05 CST), end 22:45:40Z. sbt total time 2407 s.
- **EXIT=0.**
- markTestRun: `inputs-sha256=42b9cf1e442a2d5cf6703c6120ea2e74eaf0fd54f2c1701c8af53e5849d4dd07 over
  802 files` before the tests and at build load. `wrote .claude/.last-test-run` with the same hash.
- Inputs: commit A `58399dc` plus the uncommitted changes:
  - IN14-3 (`scripts/smoke-test.sh`);
  - IN14-4 (network, the loader-host root, `scripts/check.sh`, docs);
  - Sv14-1 (`application.aws.conf`, AwsBackingSuite);
  - T14-3 (four modified suites, two new).

## Module totals (in the order printed)

| Total | Passed | Failed | Ignored / skipped |
|---|---|---|---|
| 598 | 598 | 0 | |
| 257 | 257 | 0 | |
| 693 | 693 | 0 | |
| 430 | 430 | 0 | 3 ignored |
| 152 | 152 | 0 | 1 ignored |
| 154 (services) | 154 | 0 | |
| 1607 (tests) | 1607 | 0 | |
| 687 (storage) | 685 | 0 | 2 skipped (gated), 4 ignored |
| **4578** | **4576** | **0** | 2 skipped, 8 ignored |

- The scalafmt check passed, so T14-3's unconfirmed formatting risk is resolved.
- Stop-hook `sbt check` runs overlapped this run at about 16:06-16:20 and were stopped at their
  budget. Disclosed; the run passed regardless.

## Not yet accepted

R-P14-3b is **REQUEST-CHANGES** (MA1: the effective output-token bound is 2000, not 1024). Sv14-1 is
therefore not accepted until MA1 is fixed (and covered by one more full check) or the human accepts
it explicitly. IN14-3, IN14-4 and T14-3 have no open major finding; IN14-4 is still subject to the
loader-access decision (the SSM SCP denial).
