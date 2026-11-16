# Work order R8: code-reviewer, review of PD1 (R7 cleanups and README job 4 blocking)

**Read-only.** Owner: code-reviewer. **Budget: 60 minutes.** Dispatched only after the orchestrator's `sbt -batch check` for PD1 passes (hash in `PD1-report-and-verification.md`). No editing agent runs.

Inputs: `work-order-PD1-hadoop-engineer.md`, `PD1-report-and-verification.md`, `review-R7-code-reviewer.md`, README Phase 4 job 4 and "Required operational behavior", `decision-register.md` (P4-2, P4-9), CONTRACTS.md §2.2, §2.3, §5.3, §7.1, §8.1, `modules/hadoop/HADOOP.md` (in particular "Job 4: researcher and work blocking" and the job-number mapping).

Scope: `modules/hadoop/src/main/scala/scholarchain/hadoop/jobs/BlockingJob.scala`, `jobs/JobSupport.scala`, `pipeline/HadoopPipeline.scala`, `pipeline/HadoopDriver.scala`, `source/UnroutedIdentifiers.scala`, `source/SourceRecords.scala`, `source/CrossrefNormalizer.scala`, `common/Common.scala`, `jobs/SourceNormalizeJob.scala`, `jobs/DblpExtractJob.scala`, and the tests `BlockingSuite`, `SourceR7Suite`, `SourceC5Suite`, `SourceJobPolicySuite`, `RunLayoutSuite`, `TestSupport`, `LocalSampleRun`.

Check:
1. **R7 items:** MINOR-1, the hadoop side of MINOR-2, NIT-1 to NIT-6. Is each fixed, and would a test fail if the fix were removed? Do the new `ReadRule`s or conditional exclusions hide any identifier the normalizer does not actually route?
2. **Job 4 correctness:**
   - Do the key functions match core `blocking-keys-v1` (§2.3) exactly, or reuse core functions rather than reimplement them?
   - Is the secondary sort (partitioner and grouping comparator) correct, so that every member of a block reaches one reduce call, for any number of reduce tasks?
   - Is the reducer's memory bounded (at most max+1 members), including duplicates?
3. **P4-9 policy:** Are `chunk-sorted-v1` and `skip-oversize-v1` deterministic and documented? Is every pair that is not emitted counted (IMPLIED = EMITTED + NOT_EMITTED_BY_POLICY), including at exactly max, at max+1 and for very large blocks? Are unknown policy names rejected at setup before any output?
4. **Boundaries (P4-2):** no score, confidence, threshold or decision; no new curated record type or core contract; outputs only under `_work/` and `reports/`.
5. **Operational behaviour:** the counters (including the README-required names and `LARGEST_BLOCK_SIZE`), partitioning, compression, the largest-groups report; counter bound.
6. **Determinism and tests:** is the determinism test meaningful (independent recomputation, byte-identical rerun)? Do the tests cover the common-name and giant-team fixtures?
7. **Regressions** against R4-R7-verified behaviour, and whether the changed pinned expectations (`OPENALEX:EXCLUDED` 21 → 26, retention sets) are justified.

Out of scope: the items pending with the human (CP proposals; ORCID fixture; R4-MINOR-1, MINOR-2, MINOR-4, NIT-3; R5-NIT-4; R6-MINOR-2; R7-MINOR-3, MINOR-4).

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; what you could not verify; the `docs/agents.md` §7 contract.
