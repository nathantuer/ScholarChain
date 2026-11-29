# Phase 14 full check 2 (§8.2, H14-18): PASSED

- Command: `sbt -batch check` in `~/ScholarChain`, run by the orchestrator in the background. Log:
  `<scratchpad>/full-check-2.log`.
- Start 2026-11-29T15:28:24Z, end 16:06:02Z. sbt total time 2244 s (37 min 24 s).
- **EXIT=0.**
- markTestRun: `inputs-sha256=d3779240e2c5c7d45e358dd078a5a627c4bc8e158c55dc611bd2c4e18e7d061d over 800
  files` before the tests and at build load; `wrote .claude/.last-test-run (inputs-sha256=d3779240…
  over 800 relevant files)`. The marker file reads timestamp 2026-11-29T16:06:01Z and the same hash.
- Inputs: 985e03c plus the uncommitted St14-2, IN14-1, IN14-2, T14-1, T14-2 and St14-3 changes.
  `git status` after the run shows the same 15 entries (8 modified, 7 untracked); `git diff --stat`
  8 files changed, 821 insertions, 85 deletions (tracked files only).

## Module totals (in the order printed)

| Total | Passed | Failed | Other |
|---|---|---|---|
| 693 | 693 | 0 | |
| 257 | 257 | 0 | |
| 598 | 598 | 0 | |
| 687 (storage) | 685 | 0 | 2 skipped (gated LocalPhase6ParquetSuite), 4 ignored |
| 152 | 152 | 0 | 1 ignored |
| 430 | 430 | 0 | 3 ignored |
| 152 | 152 | 0 | |
| 1568 (tests) | 1568 | 0 | |
| **4537** | **4535** | **0** | 2 skipped, 8 ignored |

- `ApprovalTreeCheckSuite`, including both M1 regression tests, passed.
- `T10ApiContractSuite` passed inside the full run. Full check 1's three T10 failures were not
  reproduced; with this pass and the isolated rerun (8/8), they are consistent with load during the
  4139 s run, as H14-18 permits stating only now. The cause was not otherwise proven.
- A Stop-hook `sbt check` overlapped this run at about 09:46-09:59 and was stopped at its budget
  (decision register). The run passed regardless.

## Guard block during the analysis (not retried)

A compound `cat … ; cat .claude/.last-test-run` was blocked (B2 over-block). The marker was read with
the Read tool and the log with a separate grep, the documented workaround.

## Still required before X′ is final

- Human: `/usr/local/bin/bash -n scripts/deploy.sh` (R-P14-2 condition (b); no agent or test checks it).
- Human decision on R-P14-2 mi1-mi4.
