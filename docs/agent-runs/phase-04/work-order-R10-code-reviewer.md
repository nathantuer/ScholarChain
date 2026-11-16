# Work order R10: code-reviewer, review of PD3 (R9 cleanups, test runtime, final sample run)

**Read-only.** Owner: code-reviewer. **Budget: 45 minutes.** Dispatched only after the orchestrator's `sbt -batch check` for PD3 passes (hash in `PD3-report-and-verification.md`). No editing agent runs.

Inputs: `work-order-PD3-hadoop-engineer.md`, `PD3-report-and-verification.md`, `review-R9-code-reviewer.md`, README Phase 4 "Required operational behavior", `modules/hadoop/HADOOP.md` ("Job 4", "Job 5", the counter mapping table).

Scope: `modules/hadoop/src/main/scala/scholarchain/hadoop/common/Common.scala`, `jobs/BlockingJob.scala`, `jobs/CandidateJobs.scala`, `pipeline/HadoopPipeline.scala`, and the tests `SharedRuns.scala`, `TestSupport.scala`, `BlockingSuite.scala`, `MatchCandidateSuite.scala`.

Check:
1. Each R9 finding (MINOR-1 to MINOR-4, NIT-1, NIT-2, NIT-4): fixed, and would a test fail if the fix were removed?
2. **Test runtime changes:** do the parallel local-runner settings or the shared pipeline run weaken any assertion, hide an order dependence, or make a determinism test vacuous (for example, comparing a run with itself)? Is the shared run safe under sbt's test execution (suite order, parallel suites, forked JVM, the cleanup at JVM exit)? Does `LocalSampleRun` behaviour change?
3. The `candidateJobs` split: is behaviour identical to PD2?
4. The `EMITTED_PAIRS` / `CONFLICT_RECORDS` mapping and the new `MEMBERS_ALL_PARTS_CONFLICTED`: correct, bounded counter set, documented.
5. Regressions against R8 and R9-verified behaviour.

Out of scope: the items pending with the human and R8-MINOR-6 (domain-engineer).

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; what you could not verify; the `docs/agents.md` §7 contract.
