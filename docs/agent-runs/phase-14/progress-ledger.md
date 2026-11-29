# Phase 14 progress ledger (orchestrator)

Times are CST. The details of each event are in decision-register.md, and the human's messages are
in prompt.md.

| When | Work order | Event |
|---|---|---|
| 11-28 22:38 | Entry | The human started Phase 14 preparation from 985e03c. The fresh-checkout results were recorded as human-reported (human-reported-prerequisites.md). The orchestrator wrote execution-plan.md. |
| 11-28 22:43 | Human | G2(a) APPROVED (H14-1); G2(b) pending (H14-2); reduced scope for planning only (H14-3); clean-checkout rules kept (H14-4). |
| 11-28 22:45 | ER14-1 | Dispatched to entity-resolution-engineer (60 min). |
| 11-28 22:55 | ER14-1 | **BLOCKED-ON:** the er-cluster-v2 run exited 1 with 426 F9 errors, because the cannot-link citations conflict with the own-sides rule. Nothing was published. The Spark step was not dispatched. |
| 11-28 23:05 | Human, St14-1 | H14-5..H14-8: ER repair policy, repair authorised (isolated workspace first), the e301 historical-v1 exception, option A rejected. St14-1 dispatched, read-only (40 min). |
| 11-28 23:14 | St14-1 | **BLOCKED-ON:** e301 located and its checksums verified; no `activate` CLI exists. |
| 11-28 23:25 | St14-2 | Dispatched to storage-engineer (60 min), under H14-9..H14-14. |
| 11-28 23:52 | St14-2 | COMPLETE (agent-reported). e301 decoded cleanly locally. Three guard denials disclosed; (b) referred to the human. |
| 11-28 23:55 | IN14-1 | Dispatched to infra-engineer (45 min). |
| 11-29 00:42 | IN14-1 | BLOCKED-ON test-engineer. The orchestrator's work-order error (it routed tests to infra-engineer) is acknowledged. |
| 11-29 00:45 | T14-1 | Dispatched to test-engineer (40 min). |
| 11-29 01:42 | T14-1 | **Stalled with no report** (57 of 40 min, §8.3(3) overrun). Its files were present. |
| 11-29 01:43 | Full check 1 | Started. R-P14-1 started in parallel, read-only. |
| 11-29 02:15 | R-P14-1 | **REQUEST-CHANGES:** M1 (newline bypass), M2, M3; m1-m5; n1-n2. |
| 11-29 02:51 | Full check 1 | **FAILED, EXIT=1**, 4139 s: two M1 tests and three T10 timeouts. The isolated T10 rerun passed 8 of 8. |
| 11-29 08:21 | Human | H14-15..H14-19: repair round approved; W4 stays closed until the human confirms. |
| 11-29 08:24 | IN14-2 | Dispatched to infra-engineer (35 min). |
| 11-29 08:48 | IN14-2 | BLOCKED-ON test-engineer: 113 tests, 1 failed (old single-call pin); both M1 tests pass. |
| 11-29 08:50 | T14-2 | Dispatched to test-engineer (30 min) under H14-16. |
| 11-29 09:08 | T14-2 | **Stalled with no report.** The orchestrator verified the focused run: 113 of 113 passed, after the last edit. |
| 11-29 09:10 | St14-3 | Dispatched to storage-engineer, STORAGE.md only (15 min). |
| 11-29 09:28 | St14-3 | COMPLETE (agent-reported). New disclosure: the services do not check Neptune's ACTIVE run. |
| 11-29 09:30 | Full check 2 | Started. R-P14-2 started in parallel, read-only. |
| 11-29 09:55 | R-P14-2 | **APPROVE, conditional;** mi1-mi4 and nt1-nt4 open. |
| 11-29 09:59 | Stop hook | A hook `sbt check` overlapped full check 2 and was stopped at its budget. Disclosed. |
| 11-29 10:06 | Full check 2 | **PASSED, EXIT=0**, 2244 s, 4,537 tests, 0 failed, inputs `d3779240…`, marker written. |
| 11-29 13:25 | Human | Syntax check of the deploy script EXIT=0. H14-20: local acceptance, findings accepted with disclosure, no live smoke test with real credentials. H14-21: W4 closed, Phase 14 closed incomplete against the deployment gate. |
| 11-29 13:30 | Closure | The orchestrator wrote prompt.md, human-gate.md, closure.md, handback.md, this ledger, commit-instructions.md and submission-checklist.md. The commit is the human's. |

Stop-hook refusals: dozens, throughout the phase. They were timeouts at the 840 s budget and reused
failure records, not test failures. Each was answered with a status line.
