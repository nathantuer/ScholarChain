# Phase 14 full check 1 (§8.2, H14-11): FAILED, not accepted

- Command: `sbt -batch check` in `~/ScholarChain`, run by the orchestrator in the background. Log:
  `<scratchpad>/full-check-p14.log`, 107,773 lines.
- Start 2026-11-29T07:42:41Z, end 08:51:40Z. Real time 4139.03 s, about twice the Phase 13 run of
  2283 s. Hook-started `sbt check` runs (Stop hook) and R-P14-1 ran during it.
- **EXIT=1.**
- inputs-sha256 before the tests:
  `9c0b58bbc50319e0e205244d1c8dd9e478644f0e419f01d56c2f4848560357f4` over 800 files. `markTestRun`
  did not mark the run, because the tests failed.
- Inputs: 985e03c plus the uncommitted St14-2 changes (`modules/storage/**`), IN14-1 (`scripts/**`,
  `infra/terraform/README.md`) and T14-1 (`tests/**`).

## Module totals (observed)

The per-module totals in the order printed:
- 598 passed; 257 passed; 693 passed;
- 430 passed, 3 ignored; 152 passed;
- **storage 687 total: 685 passed, 2 skipped (gated LocalPhase6ParquetSuite), 4 ignored**;
- 152 passed, 1 ignored;
- **tests 1568 total: 1563 passed, 5 failed.**

## Failures

| Suite.test | Cause | Assessment |
|---|---|---|
| `ApprovalTreeCheckSuite` "binding: a multi-line plan or SHA value cannot satisfy the binding" (`:477`) | ComparisonFailException | **A real defect, M1** (R-P14-1). Predicted by the review. The production fix belongs to infra-engineer |
| `ApprovalTreeCheckSuite` "check_approval: a reference with a newline is refused" (`:495`) | ComparisonFailException | **A real defect, M1(b).** Same owner |
| `T10ApiContractSuite` C4 429 rate limit | `HttpTimeoutException` after 1114.3 s | Load-induced: see the rerun below |
| `T10ApiContractSuite` C5 5xx | ComparisonFailException at `ApiSupport.scala:48`, after C4 | Cascade from C4 under load |
| `T10ApiContractSuite` C6 documented statuses observed | "documented but never observed" (explainQuery 5xx …) | Cascade: C5 did not complete |

## Isolated rerun of T10ApiContractSuite (orchestrator, 2026-11-29 about 02:55 CST)

- Command: `sbt -batch "tests/testOnly scholarchain.tests.services.T10ApiContractSuite"`.
- **EXIT=0, Passed: Total 8, Failed 0**, real time 17.63 s.
- No services source changed in Phase 14. These failures are attributed to machine load during the
  4139 s run, not to a code defect. The next full check must pass T10 for acceptance.

## Guard block during the analysis (not retried)

`sed 's/\x1b\[[0-9;]*m//g' … | grep …` was blocked as a possible test-marker write: the B3/B10
over-block. A plain fixed-pattern `grep` of the log was used instead, which is the documented
workaround.
