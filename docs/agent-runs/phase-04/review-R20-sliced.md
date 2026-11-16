# R20: narrow sliced re-reviews after HX3 (2026-11-14)

Work order: `work-order-R20-sliced-rereviews.md`. Four read-only code-reviewer instances ran in parallel. No editing agent was running, and the marker was current (HX3 orchestrator check `84495e95…c133d7c6d3`). Each had a 60-minute budget under one sleep-proof timer. **The timer fired before any slice reported**, so the orchestrator checked in with all four (§8.3) and asked for immediate reports.

## W1: Refine policy after HX3. STATUS FAILED (overrun); partial verdict BLOCKED-ON (tests not read). 0 BLOCKER, 0 MAJOR, 0 MINOR, 1 NIT

| ID | Severity | File:line | Finding |
|---|---|---|---|
| W1-NIT-1 | NIT | `RefineJob.scala:281-284, 530-543, 379-386, 462` | The `DUPLICATE_ENTRIES` merge combines `l2Keys` only for entries whose shuffle key is equal. A duplicated section-0 entry whose copies have different level-2 keys could make `smallestShared` count a pair twice and drive `n2` below 0. Job 4 cannot produce that input, so this path is defensive only. Fix: document it or assert `n2 >= 0`. |

**Verified correct by reading:**
- Decision 2: level 1 is year-free and level 2 is year-scoped, for both token and prefix blocks, and level 2 is used only inside an oversize level-1 group.
- The self-pair fix: level-2 keys are distinct and sorted, equal entries are merged, and no group holds an ID twice.
- The memory bound: `track()` measures the total, overflow drains one entry at a time, and `chunk1` is flushed early. The bound is max+1 plus the entry being read.
- `name-given-surname-v1` repeats core `surnameInitial` step by step, with a runtime guard.
- The new BlockingJob counters contain no paths.

**Not covered:** `RefineSuite`, the `BlockingSuite` policy test, and whether the tests fail on a revert (R19's main gap, still open).

## W2: Candidates, driver and pipeline tail. STATUS FAILED (overrun), no verdict. 0 BLOCKER, 0 MAJOR, 1 MINOR, 2 NIT

| ID | Severity | File:line | Finding |
|---|---|---|---|
| W2-MINOR-1 | MINOR | `CandidateJobs.scala:618-630`; `RefineSuite.scala:452-468` | The pair-reducer guard is correct, because grouping puts copies next to each other. But it can hide a job 4 or refine defect: the docs say the count is 0 on pipeline output, yet no test asserts that `DUPLICATE_MEMBERS_MERGED == 0`. The reducer call site is also untested: reverting it to a plain append fails nothing. Fix: assert the counter is 0 in the pipeline or sample-run test (or fail the task when it is non-zero), and optionally add a reducer test with crafted input. |
| W2-NIT-1 | NIT | `HadoopPipeline.scala:239, 1204`; `RefineJob.scala:36-42` | The run manifest records the refine function set without its level order, so HP3 output (year first) and HX3 output (year-free first) carry identical policy parameters. Decision 2 is not re-opened. Fix: record the level order in the parameters. |
| W2-NIT-2 | NIT | `RefineJob.scala:665-668` | `TOKEN_SIZE_CHARS` is summed over map tasks, so it grows with the number of splits. The docs should say "per task, summed". |

**Confirmed:**
- No path in any counter; `MAP_OUTPUT_BYTES` is gone.
- `runJob` reports only constant counter groups.
- The manifest and `PolicyVersions` are recorded and validated.
- `HadoopPipeline` from line 940 to the end is sound: promotion, the empty-destination rule, `_SUCCESS`, write-once, streaming.
- V2-NIT-1 is closed: the graph is numbered 1-12 and the inventories are updated.

**Not covered:** `HadoopDriver.scala`, `LocalSampleRun.scala`, and any test that pins the `chunk-sorted-v1` and `skip-oversize-v1` outputs as unchanged (none was found).

## W4: Docs and acceptance evidence. STATUS FAILED (overrun), no verdict. No findings in the part covered

`hx3-acceptance-summary.txt` was read except lines 554-699, the chunk-sorted counters for jobs 1-7, which the summary says match the default run. **Every documented identity holds:**
- Job 4: 145 896 = 1147 + 144 749. Buckets sum to 4310. 95 blocks written = 4310 − 4186 − 29.
- Refine: 21 066 + 476 + 107 759 + 15 448 = 144 749.
- All 29 refined-block lines: implied = n(n−1)/2 = Σ components; the sums match the totals and the counters.
- Job 5: 22 689 = 1147 + 21 542; MM 1362 + WW 2109 = 3471.
- chunk-sorted: 66 096 = 12 630 + 53 466, and 66 096 + 79 800 = 145 896.
- Teams: 544 278 = 25 + 544 227 + 26.
- The byte-comparison listings match their descriptions.

Two questions left open (not findings; owner hadoop-engineer):
- Is `membersWithoutLevel2Key` 0 because it counts only members of oversize level-1 groups? `title-token-year-v1` is 2680, against 2740 work members.
- The counter listing is called "complete", but counters that were never incremented are absent (probably Hadoop omitting zeros).

**Not covered:** the whole HADOOP.md part of the slice (the job 7 table against the code, the HP3 item 0 sections, the HX3 inventories, refine and job 5 sections).

## W3: Team and carry-over tests. STATUS FAILED (overrun), no verdict. 0 BLOCKER, 0 MAJOR, 0 MINOR, 3 NIT (hadoop-engineer)

| ID | Severity | File:line | Finding |
|---|---|---|---|
| W3-NIT-1 | NIT | `HP3CarryOverSuite.scala:127-143` | The comment overclaims. The `scan` assertion with a number value probably passes with or without the read rule, because `idLikeKey` is false for `subject` and `name`; `idLikeKey` itself was not read. V3-MINOR-1 is still closed by the direct `Consumed` pin (`:113-126`). |
| W3-NIT-2 | NIT | `RefineSuite.scala:208-213`; `BlockingJob.scala:634`; `MentionTeamsJob.scala:318` | The item 9 test covers only the pure `Teams.isOversize`. If a call site went back to its own comparison, nothing would fail, because no test checks a team of exactly the threshold size through both jobs. |
| W3-NIT-3 | NIT | `BlockingJob.scala:549-551` vs `MentionTeamsJob.scala:225` | The two jobs use different defaults for the same threshold key. Both are fed the same value (`HadoopPipeline.scala:1282`), so there is no effect today. |

**Closed and sensitive to a revert:**
- U2-MINOR-2: `runC` asserts that the team jobs are not skipped and asserts their exact output; `runA` asserts teams, pairs = Σ n(n-1)/2, and 0 rejects.
- U2-MINOR-3: W105 gives one team with both snapshots and one merged authorship, and 0 rejects. Non-DBLP provenance is checked on every team, authorship and pair in `runA`. Gap: merging pair provenance across two snapshots is not tested, because `runC` has no pairs.
- U1-NIT-4: the test checks the REAL Crossref subjects.
- HX3 item 6: covered by the `Consumed` pin.
- `Teams.isOversize`: used consistently at both call sites.

**Not covered:**
- The HX3 item 7 retention test, which is at `RefineSuite.scala:650` (not in `HP3CarryOverSuite` as the work order said).
- The `MentionTeamsJob` mapper and docs.

## Consolidated (all four slices overran again; each handed back about 65 min after dispatch, when told to stop)

| Slice | Status | BLOCKER | MAJOR | MINOR | NIT | Main gap |
|---|---|---|---|---|---|---|
| W1 | FAILED (overrun) | 0 | 0 | 0 | 1 | RefineSuite, BlockingSuite, whether tests fail on a revert |
| W2 | FAILED (overrun) | 0 | 0 | 1 | 2 | HadoopDriver, LocalSampleRun, a pin on the old policies' outputs |
| W3 | FAILED (overrun) | 0 | 0 | 0 | 3 | HX3 item 7 retention test |
| W4 | FAILED (overrun) | 0 | 0 | 0 | 0 | all of the HADOOP.md part |

Every main code path HX3 touched was verified correct by reading: key order, self-pair fix, memory bound, name-split parity, counters without paths, pipeline tail, teams and provenance tests. The acceptance-summary identities all hold. What remains open is test revert-sensitivity for the refine policy and the pair guard, the driver, and the HADOOP.md doc checks. Under §8.3, the human is asked before another agent starts on these paths.
