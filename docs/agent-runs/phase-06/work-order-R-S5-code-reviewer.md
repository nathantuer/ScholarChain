# Work order R-S5: code-reviewer, review of S5 and C1C2R3

**Read only.** Verdict: APPROVE, REQUEST-CHANGES or BLOCKED-ON, with numbered findings (BLOCKER, MAJOR, MINOR, NIT) and file and line evidence. Never open `gold-set/labels/`. Budget: 60 minutes.

## Sources

- `work-order-S5-spark-engineer.md`, `review-R-S4-2.md`, `spark-common-rules.md`, `decision-register.md`, the end of `progress-ledger.md` (the S5 hand-back summary and O16), and `decision-request-DR6-1-temporal-membership.md`.
- README :1315-1336.
- `modules/core/CONTRACTS.md` §5.13 to §5.16 and §6.3 to §6.8.
- `modules/spark/SPARK.md`: §8, §8e, §8h to §8k, §9.

## Scope

1. **Part 0:** check F1 to F5 of R-S4-2 and the ComponentsJob failure-path unpersist.
   - Is the `splitMaxIterations` test seam in `GraphRun.execute` acceptable in production code?
2. **Job 9:** `TemporalJob.scala` and `TemporalSuite.scala`.
   - Consecutive windows only, deltas, absent researchers, the comparability note, the window-boundary coverage.
   - The missing membership measures are a known blocker (DR6-1). Record them, but do not count them as a new finding.
3. **Job 10:** `SummariesJob.scala` and `SummariesSuite.scala`.
   - Is every number traceable to a computed table? Check `ss1:` against the reviewed formula, evidence IDs sorted and distinct, textRef for text over 2,000 characters, and the parse-back test.
   - The executor-side text writes and their Hadoop configuration.
4. **Job 11:** `ExportJob.scala` and `ExportSuite.scala`.
   - The Parquet schemas against §6.7, the Neptune CSV against §6.8 (headers, quoting, CRLF, cardinality), and the four load manifests (hashes, bytes, counts, schema versions).
   - Are the exclusions correct (author mentions, RESOLVES_TO, intermediates)? `_RUN_COMPLETE.json` must be written last.
5. **GraphRunS5Suite:** the end-to-end test, the two-run ID stability, and the F1 run-level test.
6. **Driver-collection audit** of every new `collect`, `head`, `count`, `limit` and `orderBy…limit` in the new main code: each must be bounded as SPARK.md §8 states.
7. **Release order:** jobs 9 and 10 are built before `analytics.release()`, and job 11 reads only the staged Parquet.
8. **The SPARK.md §9 report** against README :1336. Spot-check its numbers against the evidence files in the scratchpad if they are readable: `<scratchpad>/p6/s5-run1-stats.txt` and `s5-compare-stats.log`.
9. **C1C2R3 (core):**
   - the `communityId <= researcherId` validator;
   - the `%` rejection in `validateRoot`;
   - the Parquet nullability text;
   - the `pe1:`/`ss1:` status wording;
   - their tests.
