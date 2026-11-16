# R19: sliced code reviews of HP3 (2026-11-13/14)

Work order: `work-order-R19-sliced-reviews.md`. Four read-only code-reviewer instances ran in parallel, with no editing agent running and the marker current (HP3 orchestrator check `7f123476…7b6a182`). Budget was 60 min each, with one sleep-proof timer. **The timer fired before any slice reported.** The orchestrator checked in with all four (§8.3) and asked for immediate partial reports.

## V3: R18 carry-overs. STATUS FAILED (overrun), no verdict (it would be REQUEST-CHANGES on the files reviewed)

| ID | Severity | File:line | Finding |
|---|---|---|---|
| V3-MINOR-1 | MINOR | `HP3CarryOverSuite.scala:35-104`; `UnroutedIdentifiers.scala:254, 276, 278, 434-443` | U1-MINOR-1 is only partly closed. Removing a read rule does not make the test fail. Without the rule, `scan` makes the same hit, and the "kept as text only" wording comes from `labels.contains(field)`, not from the rule. The embedded-DOI value is not a hit either way. Nothing in the Crossref fixture exercises the `subject[]` or `affiliation[].name` rules. Requested: a fixture whose behaviour changes when a rule is removed (for example a number value at a label path), or pin `Consumed` for the three patterns directly. Owner: hadoop-engineer. |

**Found closed by reading the code:**
- U1-MINOR-2: the label branch adds one hit per leaf at most, with no double count. Containers are still walked. The sibling `id` is still reported, and exclusions are honoured.
- U1-NIT-2, U1-NIT-3 (the `ujson.Null` branches that remain are reachable), U2-MINOR-4, U2-NIT-3 and U3-NIT-2.

**Closed only against the current code:** U2-MINOR-1. The golden comes from the current code, and the suite says so. It depends on the part-file order and the reducer count of `SharedRuns.phase4`. Identity with the pre-HP2 output still rests only on HP2's sample-run comparison, which the orchestrator did not re-check.

**Not reviewed:** the HP3 changes in `MentionTeamsJob.scala`; `HP2Suite` (U1-NIT-4); `SourceJobPolicySuite` and `SourcePipelineSuite` (U2-MINOR-2/3).

## V4: Docs and acceptance evidence. STATUS FAILED (overrun); partial verdict REQUEST-CHANGES (1 MAJOR, 2 MINOR, 4 NIT; all hadoop-engineer, all in `modules/hadoop/HADOOP.md`)

| ID | Severity | HADOOP.md lines | Finding |
|---|---|---|---|
| V4-MAJOR-1 | MAJOR | 2008-2013, 2032-2033, 2040-2042, 2055-2057, 2079-2082 | The paths, directories, version-label and retention inventory leave out everything HP3 added: the `refined-blocks/` report and its `counters.json` fields; the `_work/` directories `candidate-blocking/oversize-members/`, `candidate-blocking/token-sizes/` and `candidate-refine/blocks/`, which are kept with `_SUCCESS`; and the labels `refined-block-v1`, `oversize-member-v1`, `title-token-size-v1` and `oversize-block-v1`. This inventory backs the retention decision (Option A) and the `_work/` deletion guidance. |
| V4-MINOR-1 | MINOR | 1826, 1919-1920 | The job 5 reconciliation says occurrences equal job 4 `CANDIDATE_PAIRS_EMITTED`. Under the default policy they also include `candidate-refine` `PAIR_OCCURRENCES` (lines 1727-1728 are correct). |
| V4-MINOR-2 | MINOR | 1832-1836, 1862 | The job 5 reducer-memory bound and the `blockKeyCount` definition assume one key per mention pair. Refined and parent-scoped keys break that assumption. |
| V4-NIT-1 | NIT | 1 | The title still says "jobs 1 to 6"; there is now a job 7 section. |
| V4-NIT-2 | NIT | 1502-1505 | "Not emitted in this version" for coauthor and year keys should say "as core keys outside oversize blocks". |
| V4-NIT-3 | NIT | 1730, 1670-1676 | The `refined-block-v1` field list leaves out `format` and `runId`; the `refineLevel` list leaves out `chunk`. |
| V4-NIT-4 | NIT | 1738 | The names `work/…` are keys of the `counters.json` outputs map, not directory paths. |

**Checked against the code and found to match:** the run order and skip rule for `candidate-refine`, its counter names, `pairsDeferred`, `refine-key-functions` in the manifest, the summary lines, and the job 5 inputs.

**Sample-run arithmetic:** it balances under both policies (145 896 = 1147 + 144 749; 144 749 = 4810 + 139 939; 66 096 + 79 800 = 145 896). The figures 907 groups and largest group 50 are not verifiable from the evidence, because no raw output is archived.

**Not covered:**
- the job 7 table's paths, writers and partition columns against the code (the categories are complete against README job 7);
- the HP3 item 0 doc sections (about lines 870-1300);
- the job 5 text, which was only skimmed;
- whether the retention test covers the new `_work` directories.

## V2: Candidate wiring and driver. STATUS FAILED (overrun), no verdict (0 BLOCKER, 0 MAJOR, 0 MINOR, 1 NIT in the code reviewed)

| ID | Severity | File:line | Finding |
|---|---|---|---|
| V2-NIT-1 | NIT | `HadoopPipeline.scala:118-126, 154-158, 167-169, 257-263` | The job-graph diagram and docs leave out `candidate-refine`, so jobs 9 to 11 are misnumbered (they are now 10 to 12). The reports and paths lists leave out `refined-blocks/` and the new `_work` outputs. This matches V4-MAJOR-1 in the code comments. |

**Checked and sound:**
- `parents` and `subKey` grouping: the old bytes are kept when there are no parents, and `\u0002` sorts before tab. This depends on §2.3 keys having no control characters.
- `candidateId` and the feature-set version are unchanged.
- A block key reached under several parents counts once; its extra occurrences are merged as duplicates.
- An unknown policy fails at setup, and the refine skip rule holds.
- The run order and the `_work` paths are correct.
- The refined-block and oversize-team lists are bounded, and the `TeamsBySource` bound is 3 x 5.

**Raised, not checked:** a possible self-pair if `RefineSplitter` puts the same member into one level-2 block twice (two coauthors with the same `name-coauthor-v1` key). `CandidatePairsReducer` has no `left == right` guard (`CandidateJobs.scala:600-606`). This belongs to V1.

**Not covered:**
- `HadoopDriver.scala`, `LocalSampleRun.scala`;
- `HadoopPipeline.scala` from line 940;
- the rest of `Common.scala`;
- whether tests would fail if the `parents` change were reverted;
- whether the `chunk-sorted-v1` and `skip-oversize-v1` outputs are unchanged.

**Timing note:** each of V2, V3 and V4 ran for about 6.2 hours of wall-clock time (about 22.3 M ms) before handing back, against a 60-minute budget. The orchestrator's timer fired at 60 minutes; the overnight gap suggests the reviewers were stalled or the host slept. The cause was not established.

## V1: Refine policy. STATUS FAILED (overrun); partial verdict BLOCKED-ON (incomplete coverage). 0 BLOCKER, 0 MAJOR, 4 MINOR, 2 NIT; all hadoop-engineer

| ID | Severity | File:line | Finding |
|---|---|---|---|
| V1-MINOR-1 | MINOR | `RefineJob.scala:247, 353, 412, 441-466` | The documented bound "at most max+1 entries held" is false. The residual `chunk1` (up to max-1 entries) lives until `endL1`, while `held2` or `chunk2` fill up, so a reducer can hold about 2 x max. That is still O(max). `maxHeld` measures only one buffer, so a test on it cannot catch a regression. Fix: flush `chunk1` when the first section-1 entry arrives, or correct the doc and measure the total. |
| V1-MINOR-2 | MINOR | `RefineJob.scala:255-259, 334-342` | A level-2 pair counts only in the group of its smallest shared key. If that group was chunked apart, the pair is counted as not emitted even when another group emitted it. The identity still holds, but EMITTED is a lower bound and NOT_EMITTED an upper bound. This differs from the wording of HP3 item 1. **Needs a human decision on the definition.** |
| V1-MINOR-3 | MINOR | `BlockingJob.scala:617-626` | Under the default policy, coauthor contexts go into the `candidate-blocking` shuffle for every work with 2 to `teamThreshold` authors. Only members of oversize blocks use them. This extra shuffle volume over all mentions is not measured. |
| V1-MINOR-4 | MINOR | `RefineJob.scala:568-588` | Every refine mapper loads the whole title-token-size map. It grows with the number of distinct tokens and is not measured at full DBLP scale. The agent disclosed this. |
| V1-NIT-1 | NIT | `RefineJob.scala:127` | `title-prefix-year-v1` does not record the prefix length `<n>`. Identity stays unique through `parents`. |
| V1-NIT-2 | NIT | `BlockingJob.scala:617` | Not checked: whether `<= teamThreshold` agrees with `MentionTeamsJob`'s definition of an oversize team. |

**Checked and correct by reading:**
- The per-block loss identity (implied = e1 + e2 + ec + n1 + n2 + nc, and occurrences = emitted + repeated).
- The rarest-token order is a strict total order and deterministic.
- The shuffle sort order.
- The hand-over from `candidate-blocking`: deferred pairs = implied pairs, and not-emitted = 0.
- The coauthor-context sort, and that the merge is commutative.
- The fallback has `chunk-sorted-v1` semantics.
- Every refined key passes `syntaxError` and carries `-v1`.

**Not covered:** `RefineSuite`; the `BlockingSuite` policy test; whether tests fail on a revert; `name-given-surname-v1` against core's key (only the runtime guard was seen); de-duplication against R16-R18; the self-pair question raised in V2.

## Consolidated (all four slices overran; no slice approved)

| Slice | Status | BLOCKER | MAJOR | MINOR | NIT | Not covered |
|---|---|---|---|---|---|---|
| V1 | FAILED (overrun) | 0 | 0 | 4 | 2 | tests, core key comparison, self-pair |
| V2 | FAILED (overrun) | 0 | 0 | 0 | 1 | Driver, LocalSampleRun, pipeline from line 940, tests, whether the old policies' outputs are unchanged |
| V3 | FAILED (overrun) | 0 | 0 | 1 | 0 | MentionTeamsJob, HP2Suite, SourceJobPolicySuite, SourcePipelineSuite |
| V4 | FAILED (overrun) | 0 | 1 | 2 | 4 | job 7 table against the code, HP3 item 0 doc sections |

Under §8.3, the orchestrator asks the human before it starts another agent on these paths.
