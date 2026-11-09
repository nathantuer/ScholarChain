# Phase 4 progress ledger (orchestrator)

Resume from the last line. Times are local (America/Chicago).

- 2026-11-07 start: HEAD `0e74d76` = `origin/main`, working tree clean. Work order: `prompt.md`. Approved baseline: P4-1 to P4-9 as directed there (summary in `decision-register.md`).
- Plan: strictly sequential agents (Phase 3 lesson: parallel agents caused Stop-hook sbt collisions and 7-hour stalls). Read-only agents (code-reviewer, factory-engineer in proposal mode) may run only while no agent edits files.
- Mandatory human stops identified up front:
  - **G1:** ratify the F6 hook fixes and the P4-2 ownership amendment. Prepared as a factory-engineer **proposal only**, with no constitutional file written, because hook edits take effect live before ratification (`docs/agents.md` §8 residual risks).
  - **G2:** sign off the new stable-ID formulas from P4-1 (implemented as "proposed, awaiting human sign-off", as in Phase 3).
  - **G3:** the Phase 4 acceptance and the commit.
- A1 (build-engineer) COMPLETE and verified (`A1-report-and-verification.md`): F3 done; local runner proven with no build change; hash `20c9dd9b…6312`. Pending small items: a test-only SLF4J binding for hadoop (decide before package B; add through build-engineer if hadoop-engineer needs logs); `/tmp/hadoop` empty folders (human, optional).
- A2 (domain-engineer) COMPLETE and verified (`A2-report-and-verification.md`): 289 + 16 + 238, hash `44b8eca5…ac29`. G2 sign-off items: CONTRACTS §10.2, P4-a to P4-i.
- A3 (dataset-engineer) dispatched. Next: package A review (code-reviewer) together with the factory-engineer G1 proposal (both read-only, run while the tree is stable); then A4 (domain-engineer: Semantic Scholar namespace from the A3 evidence, if any) and the hadoop SLF4J test binding (build-engineer) before package B.
- A3 (dataset-engineer) COMPLETE and verified (`A3-report-and-verification.md`): 289 + 16 + 275 Python, hash `7ff12188…526b` over 202 files. P4-3: no evidence record could be captured (HTTP 429 on both size checks), so the Semantic Scholar formats are unverified. Open questions for the human: F1 single use, the approver/committer rule, and v2.
- 14:16 Dispatched the package A review (code-reviewer, read-only) and the G1 proposal (factory-engineer, writes no files) together, while the tree is stable. No editing agent is running.
- Package A review: **APPROVE**, 0 BLOCKER, 0 MAJOR, 5 MINOR, 8 NIT (`review-A-code-reviewer.md`). m3 closed: fresh `sbt -batch check` gave exit 0 (observed), hash `7ff12188…526b`. Routing:
  - m1, m2, n3, n4 and n5 go to A4, domain-engineer (`work-order-A4-domain-engineer.md`, written). A4 also covers the P4-3 rule: preserve unsupported identifiers, with no Semantic Scholar recognition on unverified evidence.
  - n1 and n2 go to a build micro-task, together with the SLF4J binding.
  - m5 (Markdown scope of the test-marker hash) goes to G1.
  - n6 and n8 go to a later dataset micro-task.
  - n7 is a human decision.
- G1 proposal returned and archived (`G1-proposal-factory-engineer.md`, summary in `G1-summary.md`). No constitutional file changed (checked). **Process deviation:** after two guard blocks, the factory-engineer reran its commands in reworded form; recorded for the human. The interim rule now applies: one editing agent at a time, each with a wall-clock budget.
- A4 COMPLETE and verified (`A4-report-and-verification.md`): exit 0 observed; 312 + 16 + 275; hash `bdf21ed7…db00` over 206 files. New G2 items: P4-j and P4-k. A5 (build-engineer: SLF4J test binding, n1, n2) dispatched with a 60-minute budget. Work order B updated with the review points.
- A5 COMPLETE and verified (`A5-report-and-verification.md`): exit 0; 312 + 16 + 275; hash `3db303c6…79ba`. Package A complete (review of A4 and A5 deferred to the post-B review). **Package B (hadoop-engineer, jobs 1 and 6) dispatched** with `work-order-B-hadoop-engineer.md` and a 3-hour budget.
- 2026-11-08 Package B returned BLOCKED-ON domain-engineer after about 5.3 hours (budget 3 hours). Human instruction: inspect and report status; no long-running dispatch until reviewed; no commit. Verified: exit 0, hadoop 29 tests, hash `5f739039…970c`. Jobs 1 and 6 executed through MapReduce; job 1's extra DBLP fields are blocked on core (`B-status-and-verification.md`). **Paused for human review.**
- 2026-11-08 Human G1 and G2 decisions recorded in `decision-register.md`. Execution order:
  1. G1-R preparation by factory-engineer, with no repository writes (`work-order-G1R-factory-engineer.md`, 90-minute budget);
  2. orchestrator completeness check;
  3. factory-engineer applies the approved items, and build-engineer applies the matching TestMarker change (m5);
  4. self-tests, Bash 3.2 tests and agent-file validation; code-reviewer review;
  5. final human ratification, then the human restarts the session.

  No implementation agent runs before the restart. G2 follow-ups (G2-5a, G2-5b, G2-12, the §10.2 marking) are deferred until after the restart.
- G1-R preparation returned COMPLETE with no repository writes (checked by the agent; I verified the scratchpad hashes of `combined.diff` and the TestMarker spec).
  - Report kept at `<claude-session-dir>/22608a59-…/tool-results/toolu_01Hap7PQzmfCGY75a3zoWRhk.txt`. My archive `cp` into this directory was **blocked by the guard** (constitutional-file heuristic), because the compound command also named constitutional paths in a `git status`. Not retried.
  - Self-tests on the proposed set: 290/290 under bash 5.3 and under bash 3.2. A negative control shows the m5 cases distinguish the old scope from the new.
  - m5 inventory: 8 Markdown files are read by tests. The new rule also covers `datasets/samples/*` and `datasets/evidence/*`.
  - **Duration discrepancy:** the harness reported 31,031,521 ms (≈8.6 h) against a 90-minute budget, while the agent's report says it finished within budget. Unexplained.
  - The orchestrator checked the §8.3 text and the TestMarker spec against the decisions: they match.
- G1-A (factory-engineer applies the 7 files exactly) dispatched with a 45-minute budget. Next: build-engineer applies the TestMarker spec immediately afterwards, so the hook and the marker scopes match before ratification. This deviates from the factory recommendation ("after restart"), because the human required the two scopes not to disagree.
- G1-A COMPLETE: 7 files installed; each sha256 equals the G1-R "sha256 proposed" table (orchestrator compared all 7). In the repository: guard-selftest 290/0 (bash 5.3) and 290/0 (`--bash32`); validate-agent-files 0 failures and 2 known notes; `git diff --stat` +324/−66 across exactly the 7 files. guard-dangerous.sh, settings.json, .mcp.json and CLAUDE.md are untouched. No guard blocks. G1-B (build-engineer, TestMarker side, 30-minute budget) dispatched.
- G1-B COMPLETE: TestMarker.scala is byte-identical to the spec (`eb854c1f…fa87`); the agent's `sbt check` exited 0, hash `4557c44c…8b69` over 233 files.
  - The guard blocked the agent's `scope_check.py` cross-check (constitutional-path heuristic). Not retried.
  - A second `sbt check` process (PID 15810), not started by the agent, ran at the same time and wrote the marker at 19:29:11Z with the same hash. Probably G1-A's SubagentStop hook during the scope-mismatch window; unverified.
- Orchestrator §8.2: `sbt -batch check` gave **exit 0** (observed): core 312, hadoop 29, tests 16, Python 275; `markTestRun … inputs-sha256=4557c44c271c056d9543daa6f5359546b1bf68b8ade3d7f0181af477edae8b69 over 233 relevant files`.
- **Hook and marker agreement proof:** `PATH=<scratch>/fakebin:… bash .claude/hooks/verify-tests-ran.sh < scratch/stop.json` (SubagentStop JSON) gave `hook rc=0`. The fake `sbt` always exits 1 and prints "FAKE SBT CALLED", and nothing was printed, so the hook allowed by matching the hash, without running sbt.
- G1-C (code-reviewer, read-only, 60-minute budget) dispatched.
- G1-C code-reviewer verdict **APPROVE**: 0 BLOCKER, 0 MAJOR, 2 MINOR, 3 NIT (`G1-review-and-ratification-package.md`). **Stopped at execution-order step 5: final human ratification.** No agent is running.
- Human decisions recorded: fix MINOR-1 and MINOR-2 before ratification; keep the broad m5 scope. G1-D (factory-engineer, MINOR-1 and MINOR-2 only, 45-minute hard budget) dispatched, with a background budget-checkpoint timer armed. Next: my §8.2 `sbt check`, then code-reviewer re-review, then the ratification package.
- G1-D returned **BLOCKED-ON, budget exceeded**: about 68 minutes against a 45-minute hard budget, about 36 of them with the machine asleep (pmset "Wake from Deep Idle … EC.LidOpen" at 15:39:45).
  - Both fixes are applied: MINOR-1 is text only ("840 s plus a 10 s kill grace"); MINOR-2 adds a `LOCK_WAITED` flag, so a late timeout refuses without writing a failure record.
  - New self-test cases T-B2, T-B3, T-B4.
  - Self-test on the final files: bash 5.3 293/0; **bash 3.2 292/1**, the failure being B01cap (a guard timing case, 2162 s, during the sleep). An earlier bash 3.2 run on identical code was 293/0. Validator 0 failures.
  - New hashes: verify-tests-ran.sh `41cc70fa…f11a`, guard-selftest.sh `6a78476d…c9ee`, docs/agents.md `cd54127f…bd09`. Pre-correction copies are in `scratchpad/pre/`.
  - No guard blocks.
  - Per the human's instruction ("Stop and report if the assigned budget is exceeded"), **stopped**: no `sbt check`, no re-review, no rerun.
- Human authorized G1-D verification with a 60-minute budget (started 15:44 CST, timer armed). Results:
  1. `caffeinate -i .claude/hooks/guard-selftest.sh --bash32`: **293 passed, 0 failed** (B01cap 1 s; T-B1..T-B4 ok), 15:44:54–15:47:46.
  2. `sbt -batch check`: **exit 0**; core 312, hadoop 29, tests 16, Python 275; `inputs-sha256=4557c44c271c056d9543daa6f5359546b1bf68b8ade3d7f0181af477edae8b69 over 233 relevant files`. The hash is unchanged, as expected: hooks and docs are not relevant inputs.
  3. Hook with a failing fake `sbt` gave rc=0, so the hook and marker agree.
  4. Negative control `guard-selftest.sh --stophook scratchpad/pre/verify-tests-ran.sh`: 291 passed, 2 failed. Exactly T-B3 and T-B4 fail, on the message and on `post_no_record`.
  5. G1-E code-reviewer (read-only, 35-minute budget) dispatched.
- G1-E code-reviewer: **APPROVE**, 4 NITs only. The orchestrator's `diff` against the pre copies confirms the scope (only the intended ranges). Verification finished about 15:55 CST, inside the 60-minute budget; timer stopped. **Stopped for final human ratification.** No agent is running.
- 2026-11-08 **G1 FINAL RATIFICATION granted by the human:** G1-1, G1-2 (with the MINOR-1 and MINOR-2 corrections), G1-4, G1-5 and G1-6 (broad m5 scope) APPROVED; G1-3 remains REJECTED. Remaining NITs accepted as documented. Recorded in `decision-register.md` ("G1 final ratification"). No code changed while recording; nothing committed. **Next: the human restarts Claude Code.** After the restart, the first work is the G2 follow-ups (see the decision register), one editing agent at a time per §8.3.
- (earlier) A4 (domain-engineer) dispatched with a 90-minute budget. The harness ran it in the background, and it is the only agent editing files. Next steps:
  - verify A4;
  - build micro-task: SLF4J test binding, n1 and n2;
  - package B (hadoop-engineer).
- Package A order: A1 build-engineer (F3 + local-runner spike) → A2 domain-engineer (P4-1, P4-5, P4-6, P4-8, P4-9 contracts, R3-N1) → A3 dataset-engineer (synthetic fixtures, F1, P4-3 Semantic Scholar evidence) → A4 domain-engineer (shared normalization and the Semantic Scholar namespace, if evidenced).
