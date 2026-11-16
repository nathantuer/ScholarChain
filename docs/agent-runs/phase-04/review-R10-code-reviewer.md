# Review R10 (code-reviewer, read-only): PD3, R9 cleanups, test runtime, final sample run (2026-11-11)

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 1 MINOR, 4 NIT. No files written; no commands run; inside the 45-minute budget; timer stopped.

## Checks

1. **R9 findings:** all fixed, each with a test that would fail on revert (MINOR-1 `MatchCandidateSuite.scala:493-773`; MINOR-2 pinned in `BlockingSuite.scala:500-507` and `MatchCandidateSuite`; MINOR-3 documentation only; MINOR-4 385 s; NIT-1 `CandidateJobs.scala:491-496` asserted 1 and 1; NIT-2 `BlockingSuite.scala:450-498` with an order that differs from content and length order; NIT-4 HADOOP.md:1017-1022). One gap: MINOR-1 below.
2. **Runtime changes:** no assertion relaxed. Determinism tests compare fresh reruns (separate configuration and staging) against the shared output, never a run with itself. The shared run is safe: forked test JVM, suites sequential, Scala 3 lazy val, per-suite cleanup, shutdown-hook removal of the shared directory, either suite order works. No mutable shared state in mappers or reducers; tie-breaking cannot change output. `LocalSampleRun` now also runs tasks in parallel (documented).
3. **`candidateJobs` split:** identical behaviour by reading (no PD2 baseline to diff); supported by the byte-identical job 5 rerun and the unchanged sample numbers.
4. **Counters:** mapping correct, bounded, documented (one wording issue, NIT-3).
5. **Regressions:** none found.

## Findings

| ID | Owner | Finding |
|---|---|---|
| MINOR-1 | hadoop-engineer | The `candidate-member-join` works role has no failure-path test (`CandidateJobs.scala:428-435`), but HADOOP.md:1127 and the test title (`MatchCandidateSuite.scala:643`) say every role is covered. Add a works-role reject case or correct the claim. |
| NIT-1 | hadoop-engineer | Output independence from task scheduling is shown only parallel against parallel; no serial-vs-parallel byte comparison (`TestSupport.scala:57-60`, HADOOP.md:1123-1125). |
| NIT-2 | hadoop-engineer | A failed shared run is retried on every access (about 11 × 70 s), which could exhaust the 840 s Stop-hook budget instead of failing quickly (`SharedRuns.scala:34` and the suites' lazy vals). Never a false pass. |
| NIT-3 | hadoop-engineer | HADOOP.md:965 cites a non-existent test title; `Common.scala:191` describes `EMITTED_PAIRS` as mention pairs only. |
| NIT-4 | hadoop-engineer | The candidate-pair-features reject-order test (`MatchCandidateSuite.scala:705-710`) cannot detect an ordering defect; BlockingSuite NIT-2 is the real pin. |

## Not verified by the reviewer

Test execution and timings (relied on the orchestrator's §8.2 run); the sample-run byte comparison (arithmetic consistent); a diff against PD2; heap use; that the shutdown hook runs.

## Orchestrator disposition

- PD3 accepted. **README jobs 4 and 5 are complete for Phase 4 under the existing contracts**, with the final deterministic sample run in `PD3-report-and-verification.md`, subject to the human's gate and the R8-MINOR-4 (fallback keys) decision.
- R10 MINOR-1 and NIT-1 to NIT-4 are queued for a small hadoop-engineer cleanup order, together with R8-MINOR-6 (domain-engineer, core example config). They are not dispatched yet: the next Phase 4 steps depend on the human's open decisions, which may add hadoop work to the same order.
