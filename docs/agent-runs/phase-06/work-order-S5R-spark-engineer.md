# Work order S5R: spark-engineer, repairs from R-S5 and R-FINAL-06

**Authority:** G6-0, rulings O17 and O18. **Common rules:** `spark-common-rules.md` (binding). **Budget: 90 minutes, hard.**

Read `review-R-S5.md` and `review-R-FINAL-06.md` first.

**Do NOT implement the job 9 membership measures.** They wait for the human decision on DR6-1 (`decision-request-DR6-1-temporal-membership.md`). Do not change `modules/core/**`.

## Repairs

1. **Summary numbers** (R-S5 finding 1). The community's cross-community count and joint sum, and the topic's work count, are aggregates. Either:
   - write them into a table that the summary cites, or
   - document them precisely as aggregates (source table, key and rule) in the scaladoc and SPARK.md §8j, and make the evidence resolvable: list the cross-community edge IDs, or the counted work IDs when there are at most N of them, otherwise the source table key.

   Remove the claim "every number is a value of a written table" wherever it is no longer true.
2. **Tests** (R-S5 finding 2):
   - a GraphRun-level fixture that produces at least one community summary (size at or above the minimum);
   - a parse-back that reads the actual written tables;
   - the long-text path through GraphRun (`writeTexts` with the session's configuration, and the `.txt` entries in the S3_VECTORS manifest). A test-only lower threshold is acceptable if documented.
3. **Comparability note** (R-S5 finding 3, R-FINAL finding 2):
   - Remove "only membership overlap is compared". State instead that community IDs are not comparable across windows and that membership changes are not yet reported (DR6-1).
   - Make the coverage sentence data-driven: give per-year counts for the two windows, or say "coverage per window" and state the numbers. Do not assert unevenness unconditionally.
   - Update the test literals.
4. **Max-team-works** (R-S5 finding 4, R-FINAL finding 9): write `intermediate/max-team-works` before job 11 and list it in the S3 load manifest, or list it some other provable way. SPARK.md must stop calling it "intermediate" in a way that contradicts O8. A test checks that the manifest lists it.
5. **Release** (R-S5 finding 6): unpersist the job 9 and 10 frames after their use, with a test or an assertion in an existing release test.
6. **Test seam** (R-S5 finding 7): document `splitMaxIterations` in the `execute` scaladoc.
7. **Driver cost** (R-S5 finding 9): document the serial driver-side hashing and counting cost in SPARK.md §8, or reduce the number of reads (for example, count and hash in one pass).
8. **Partition independence** (R-FINAL finding 3): show that the output of jobs 9, 10 and 11 is equal with 2 and 8 shuffle partitions.
9. **Parquet readers** (R-FINAL finding 4): state the reader requirement in SPARK.md §8k, and give the observed pyarrow 19 failure exactly as seen, if it is in the earlier evidence.
   - You may try a writer setting that makes the files readable by common readers, but only if the change is small, tested, and leaves the schemas the same. Otherwise document it.
10. **Executor configuration** (R-FINAL finding 8): send executors only the Hadoop configuration entries they need (filesystem implementation and endpoint settings), or a broadcast `SerializableConfiguration`. Never credentials. Add a test that a key such as `fs.s3a.secret.key` is not in what is sent. Use a placeholder value only, never a real secret.
11. **Input tables** (R-FINAL finding 10): list the input tables with their schema versions in SPARK.md §8j and §8k.
12. **Grammar** (R-FINAL finding 11): correct the singular and plural in the templates ("1 publication", "1 joint publication"). The `ss1:` IDs will change; that is expected before Phase 8.
13. **Phase 7 and 8 notes** (R-FINAL findings 12 and 13, and finding 5): add a "Notes for Phase 7 and 8" subsection to SPARK.md that records:
    - `evidenceIds` as possibly non-filterable metadata in S3 Vectors (unverified);
    - `s3a://` to `s3://` translation for the Neptune loader (unverified);
    - AuthorMention and RESOLVES_TO left out of the Neptune CSV but present in Parquet, as an open scoping question for the human.

## After the tests pass

Rerun the real-data GraphRun once into `<scratchpad>/p6/graph-run-3` with graph run `run1:5a1e3c00-0000-4000-8000-0000000000f9` and otherwise the arguments of graph-run-1 (default master; no square brackets in Bash text).
- Report the changed counters against graph-run-1, and update SPARK.md §9 where the numbers change.
- Do not rerun the two-run comparison unless the code paths it covers changed. If they did, compare graph-run-3 with a graph-run-4 (`…0000000000fa`).

## Report

The common report. Run `sbt -batch "sparkAnalytics/test"` before handing back; the orchestrator runs the full check.
