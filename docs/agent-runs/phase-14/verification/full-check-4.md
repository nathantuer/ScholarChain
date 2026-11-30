# Phase 14 full check 4 (§8.2): PASSED

- Command: `sbt -batch check` in `~/ScholarChain`, run by the orchestrator in the background. Log:
  `<scratchpad>/full-check-4.log`, 107,701 lines.
- Start 2026-11-30T00:07:46Z (18:07 CST), end 00:46:46Z. sbt total time 2323 s.
- **EXIT=0.**
- markTestRun: `inputs-sha256=f7d4cf2131b2584d8391128f945552fa75a003705fe5a6ce14802b7cb0c25b7e over
  803 files` before the tests and at build load. `wrote .claude/.last-test-run` with the same hash.
- Inputs: commit A `58399dc` plus the uncommitted IN14-3, IN14-4, Sv14-1, Sv14-2, T14-3 and T14-4
  changes.

## Module totals (in the order printed)

| Total | Passed | Failed | Other |
|---|---|---|---|
| 693 | 693 | 0 | |
| 257 | 257 | 0 | |
| 598 | 598 | 0 | |
| 687 (storage) | 685 | 0 | 2 skipped, 4 ignored |
| 430 | 430 | 0 | 3 ignored |
| 154 (services) | 154 | 0 | |
| 152 | 152 | 0 | 1 ignored |
| 1614 (tests) | 1614 | 0 | |
| **4585** | **4583** | **0** | 2 skipped, 8 ignored |

- R-P14-3c's condition (full check 4 EXIT=0) is met, so **R-P14-3c is APPROVE.**
- Stop-hook `sbt check` runs overlapped this run at about 18:20-18:35 and were stopped at their
  budget. Disclosed; this run passed.
- An earlier orchestrator `grep` of the log returned nothing, because the log contains ANSI bytes and
  grep treated it as binary. `grep -a` was used for the lines above.
