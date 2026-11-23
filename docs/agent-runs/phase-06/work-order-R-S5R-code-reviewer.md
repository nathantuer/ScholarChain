# Work order R-S5R: code-reviewer, re-review of the S5R repairs

**Read only.** Verdict: APPROVE, REQUEST-CHANGES or BLOCKED-ON, with numbered findings (BLOCKER, MAJOR, MINOR, NIT) and file and line evidence. Never open `gold-set/labels/`. Budget: 45 minutes.

## Sources

- `work-order-S5R-spark-engineer.md`
- `review-R-S5.md`
- `review-R-FINAL-06.md`
- `spark-common-rules.md`
- the end of `progress-ledger.md`

## Scope

Check that each of the 13 S5R items is resolved. Each must be fixed and tested, or documented where the work order allows documentation.

Look in particular at:
1. **Aggregate evidence in summaries:** is the rule recorded in `metricsUsed`? Is the evidence bound of 20 correct, and does `ss1:` stay deterministic?
2. **The test seams** `summaryParams` and `splitMaxIterations`: they must not be reachable from the command line, and they must be recorded in the run manifest.
3. **The comparability note wording:** no false claims, and coverage driven by the data.
4. **Max-team-works in the S3 manifest:** written before job 11; the `spark:MaxTeamWorks` schema key.
5. **Release:** completeness, and the `context.cache.leftoverAfterRelease` counter.
6. **`ExportJob.csvMeasure`:** single-pass correctness (hash, bytes and rows) for CRLF and quoted embedded newlines.
7. **Partition independence** of jobs 9 to 11 (2 against 8).
8. **`SummariesJob.executorConf`:** is the credential filtering sound? Is the filter by key name adequate, or should it be an allowlist?
9. **SPARK.md:** §8j, §8k, §8l and §9 must match the code and the evidence. Evidence is at `<scratchpad>/p6/s5r-diff-1-3.txt`, `s5r-compare.log` and `s5r-run3-stats.txt`, under <scratchpad>/p6.
10. **Driver-collection audit** of any new driver-side action.
