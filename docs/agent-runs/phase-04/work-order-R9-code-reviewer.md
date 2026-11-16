# Work order R9: code-reviewer, review of PD2 (R8 cleanups and README job 5 `MatchCandidate`)

**Read-only.** Owner: code-reviewer. **Budget: 60 minutes.** Dispatched only after the orchestrator's `sbt -batch check` for PD2 passes (hash in `PD2-report-and-verification.md`). No editing agent runs.

Inputs: `work-order-PD2-hadoop-engineer.md`, `PD2-report-and-verification.md`, `review-R8-code-reviewer.md`, README Phase 4 job 5 and "Required operational behavior", `decision-register.md` (P4-2, P4-9), CONTRACTS.md §1 (`MatchCandidateKind`), §3.5 (`mc1:`), §4, §5.3 (the `MatchCandidate` row and the paragraph after it), §7.1 (including the decision-word rule), §8.1, `modules/hadoop/HADOOP.md` ("Job 4" and "Job 5: candidate feature construction").

Scope: `modules/hadoop/src/main/scala/scholarchain/hadoop/jobs/CandidateJobs.scala`, `jobs/BlockingJob.scala`, `jobs/JobSupport.scala`, `jobs/DblpExtractJob.scala`, `jobs/SourceNormalizeJob.scala`, `source/UnroutedIdentifiers.scala`, `pipeline/HadoopPipeline.scala`, `pipeline/HadoopDriver.scala`, and the tests `MatchCandidateSuite`, `BlockingSuite`, `SourceR7Suite`, `RunLayoutSuite`, `SourceJobPolicySuite`, `LocalSampleRun`.

Check:
1. **R8 items** MINOR-1, -2, -3, -5 and NIT-2 to NIT-4: fixed, and would a test fail if the fix were removed?
2. **Job 5 correctness:**
   - `candidateId` uses `StableIds.matchCandidate` with canonical side order; the same pair from different blocks gives one record whose `blockKeys` are the sorted, distinct union.
   - The reduce-side join attaches the right profile to every block member; secondary sort and grouping are correct for any number of reducers.
   - Reducer memory is bounded in all three jobs (including duplicates, hot entities, rejects).
   - Every written record passes the core `MatchCandidate` validator; the curated path and file layout follow §5.6 and the curated layout.
3. **Features (P4-2):** each feature is deterministic, finite, documented, and computed with core normalization (no reimplemented shared normalization). Is any feature effectively a score, threshold or decision? Is the omission rule (omit and count, never NaN; map non-empty) applied everywhere? Is `blockKeyCount` acceptable as a preliminary feature?
4. **Reconciliation and loss:** occurrences equal job 4's emitted pairs; written + merged + rejected equals input; nothing is dropped silently (members without a record, profile conflicts).
5. **Operational behaviour:** counters (bounded set, README-required names), partitioning, compression, `_SUCCESS` markers, retention of the new `_work` outputs.
6. **Determinism and tests:** is the recomputation in the pipeline test independent of the code under test? Byte-identical rerun.
7. **Regressions** against R4-R8-verified behaviour.

Out of scope: the items pending with the human (CP proposals; ORCID fixture; R4-MINOR-1, MINOR-2, MINOR-4, NIT-3; R5-NIT-4; R6-MINOR-2; R7-MINOR-3, MINOR-4; R8-MINOR-4, NIT-1) and R8-MINOR-6 (domain-engineer).

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; what you could not verify; the `docs/agents.md` §7 contract.
