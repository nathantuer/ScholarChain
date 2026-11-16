# R21: micro-reviews after HX4 (2026-11-14/15)

Work order: `work-order-R21-micro-reviews.md`. Six read-only code-reviewer instances ran in parallel, each with a 45-minute budget, under one sleep-proof timer. No editing agent was running, and the marker was current: HX4 orchestrator check `a724e848…532040da1`.

## M4: HADOOP.md "README job 7" table. COMPLETE, APPROVE (0 BLOCKER, 0 MAJOR, 2 MINOR, 2 NIT; hadoop-engineer)

All 14 rows match the code in directory, writer and partition columns, and every README job 7 category is present.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| M4-MINOR-1 | MINOR | `HADOOP.md:2174-2176`; `HadoopPipeline.scala:409-412, 318` | The doc says every directory is in the `counters.json` `outputs` map. `reports/team-stats/` has no `outputs` entry, and `run-manifests` reaches the report only as `manifestPath`. Fix: narrow the sentence, or add the entry. |
| M4-MINOR-2 | MINOR | `HadoopPipeline.scala:360, 366, 400, 403` vs `:953, 973, 1036, 456` | The `outputs` keys have no single grammar: DBLP keys leave out the source, the others include it. No keys collide, but the doc calls the map the place Spark's input listing reads. Fix: document the grammar, or unify the keys (a behaviour change, which needs tests). |
| M4-NIT-1 | NIT | `HADOOP.md:2168` | Exact identifiers are promoted for every input (source, snapshot), including empty directories. The row should say so. |
| M4-NIT-2 | NIT | `HADOOP.md` job 7 section | Add a one-line pointer to `run-manifests` (documented at `:2183-2185`) so the section covers all 16 `RecordTypes`. |

## M3: HadoopDriver and LocalSampleRun. COMPLETE, REQUEST-CHANGES (0 BLOCKER, 0 MAJOR, 1 MINOR, 3 NIT; hadoop-engineer)

Answers:
- Driver output is bounded. Oversize teams, oversize blocks and refined blocks are each capped at 10 plus a count. The other lists scale with the reducer count, not with the data.
- The source is named on team lines.
- `counters.json` matches HADOOP.md.
- `LocalSampleRun` parameters match the reported invocation. The output is deterministic according to the archived evidence, apart from the embedded root path.
- U2-MINOR-4 and U2-NIT-1/3 are closed.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| M3-MINOR-1 | MINOR | `HadoopDriver.scala:137-149`; `HadoopPipeline.scala:547-590, 687-689`; `RefineSuite.scala:623` | No test covers the HP3 refined-block outputs: the `counters.json` fields `refinedBlockCount`, `refinedBlocks` and `refinedBlocksReport`; the cap of 10 and its order; the summary lines; and the derived counters `LARGEST_LEVEL1_GROUP` and `LARGEST_WRITTEN_BLOCK`. Only the count is asserted. Oversize blocks and oversize teams do have such tests. |
| M3-NIT-1 | NIT | `LocalSampleRun.scala:19-20` | Overstated comment: two runs' manifests are identical only after the root path is substituted. |
| M3-NIT-2 | NIT | HADOOP.md:1015, 1585, 1850; `MentionTeamsJob.scala:43-44`; `BlockingJob.scala:190-191`; `HadoopPipeline.scala:569-570` | The docs say "at most 40 held", but the code holds up to 41 for a moment before trimming. The refined-block top-k is a third inline copy of `countAndTop`. |
| M3-NIT-3 | NIT | `HadoopDriver.scala:38-82` | No command-line test for `HadoopDriver.run`. Unknown options are ignored, and when an option is repeated the last value wins. This is old code, but the EMR smoke path depends on it. |

## M5: HADOOP.md sections changed by HP3 item 0. COMPLETE, APPROVE (0 BLOCKER, 0 MAJOR, 0 MINOR, 3 NIT; hadoop-engineer)

Run order, counters, reports and the `TeamsBySource` bound (3 x 5) match the code, and the cited test names exist. The ORCID mapping and masking text (lines 1163-1311) was checked for test names only, because it is outside the item 0 change set.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| M5-NIT-1 | NIT | HADOOP.md:1015; `MentionTeamsJob.scala:36, 43-44` | The same off-by-one in the held-entries bound as M3-NIT-2. |
| M5-NIT-2 | NIT | `UnroutedIdentifiers.scala:459-478` | The label diagnostic contradicts itself: it says "no rule of this mapping reads them" and then "kept as text only". Separately, label hits beyond `MaxPatterns` fall into the overflow diagnostic ("not preserved"), and the docs do not say so. |
| M5-NIT-3 | NIT | HADOOP.md:1154-1157; `DblpRecordScanner.scala:180` | The list of scanner refusals leaves out the minimum record size (`maxRecordBytes` at least 64). |

## M2: BlockingSuite and MatchCandidateSuite. COMPLETE, APPROVE (0 BLOCKER, 0 MAJOR, 0 MINOR, 2 NIT; hadoop-engineer)

Answers:
- The old-policy pins are deterministic: part files are read in sorted order, the partitioner is FNV-1a, there is a secondary sort, and the reduce count is fixed.
- The pair-guard test reaches the reducer: the duplicate comes from a separate input file, gets the same shuffle key and the same group, and no combiner is configured.
- The edge-test assertions catch a revert of `addMember`.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| M2-NIT-1 | NIT | `BlockingSuite.scala:561-565` | The comment states as fact that the old outputs are unchanged since before HP3; HADOOP.md correctly calls that evidence indirect. The pins also change when anything upstream changes (fixtures, jobs 1 to 3 and 5, reduce count, partitioner, encoding). |
| M2-NIT-2 | NIT | `MatchCandidateSuite.scala:358-360`; `BlockingJob.scala:449-457, 750` | The pipeline assertion that the merge counter is 0 only detects a job 4 defect if one occurs; it does not fail when the guard is reverted. Job 4's `Counters.Duplicate` is never asserted through the reducer wiring. |

## M1: RefineSuite. COMPLETE, APPROVE (0 BLOCKER, 0 MAJOR, 2 MINOR, 5 NIT; hadoop-engineer)

Every refine behaviour listed in the work order has a test that would fail if the behaviour were reverted (reasoned from the code, not run). Covered: level order, rarity and ties, the self-pair merge, distinct level-2 keys, the memory bound (8 against 5 at max 4), the job 4 hand-over, exact loss counters, the `n2 < 0` check, HX3 item 7 retention, `isOversize`, both threshold call sites, and the byte-identical rerun.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| M1-MINOR-1 | MINOR | `RefineSuite.scala:303-304, 587-610, 863-870`; `RefineJob.scala:453-484, 584` | The loss "identities" always hold, because n1, nc and n2 are computed as remainders, and occurrences = emitted + repeated holds by how the counts are built. So they cannot catch a defect. The exact per-counter pins and the cross-job checks are what actually guard the counters. Fix: reword the test title "identities hold" and the class doc. |
| M1-MINOR-2 | MINOR | `HX4-report-and-verification.md:17`; `RefineSuite.scala:670-673` | The orchestrator's HX4 report credited the `addMember` revert check partly to RefineSuite, which cannot fail on that revert. **The orchestrator corrected its report.** The agent's own log names the 3 crafted job 5 tests in MatchCandidateSuite, and M2 independently confirmed those tests catch the revert. |
| M1-NIT-1 | NIT | `RefineSuite.scala:197-201` | The "été" vs "zoo" case cannot tell UTF-8 byte order from `String.compareTo`. Fix: test a supplementary character against one in U+E000-U+FFFF. |
| M1-NIT-2 | NIT | `RefineSuite.scala:416-438, 481-496`; `RefineJob.scala:555-558` | The contents of the `RefineSplitter` merge are not checked: "keep the first copy" would also pass. |
| M1-NIT-3 | NIT | `RefineSuite.scala:215-223` | The threshold test calls only the reader, not the two jobs. The boundary value 2 is not pinned as accepted. |
| M1-NIT-4 | NIT | `RefineSuite.scala:877` | The level-2 write check passes when `e2 == 0`. Nothing pins `pairsEmittedLevel2 > 0` for the max-40 rerun. |
| M1-NIT-5 | NIT | `RefineSuite.scala:294-296` | The unit tests sort with their own helper rather than `GroupPrefixComparator`. The real comparator is covered only by the pipeline tests. |

## M6: HX4 code and the docs HX3/HX4 changed. COMPLETE, REQUEST-CHANGES (0 BLOCKER, 0 MAJOR, 1 MINOR, 2 NIT; hadoop-engineer)

| ID | Severity | File:line | Finding |
|---|---|---|---|
| M6-MINOR-1 | MINOR | `RefineJob.scala:473-484, 552-565`; `HADOOP.md:1726-1732` | The `n2` check catches only a count that goes negative. Copies of one member whose level-2 keys differ can still inflate `e2` while `n2` stays at 0 or above. Counterexample: the test case plus a member `d` with no level-2 key. The comment and the docs claim the check prevents wrong loss counters. Fix: fail in the merge when level-2 key lists differ, or narrow the claim. This only happens on input that job 4 does not produce, and then `DUPLICATE_ENTRIES` is non-zero. |
| M6-NIT-1 | NIT | `HadoopPipeline.scala:296-300` | A programmatic caller with a threshold below 2 now fails in mention-teams setup, after jobs 1-3 have promoted output, instead of up front. No current caller or test breaks. Fix: an early check next to the policy check. |
| M6-NIT-2 | NIT | `JobSupport.scala:68-73`; `HADOOP.md:1742-1745` | The docs say both jobs fail at setup when the key is unset. Job 4 reads the key only under refine. No test checks that either job calls the reader. |

**Verified by reading:**
- The threshold reader and both of its call sites.
- `WorkLevels` and `MentionLevels`, which match the docs and the tests.
- The manifest parameters.
- The `n2` arithmetic.
- The loss-accounting text and the `membersWithoutLevel2Key` definition.
- The inventories, which are complete for the HP3 outputs.
- The job 5 reconciliation and the memory-bound text.

## Consolidated (all six completed inside the 45-minute budget, the first round with no overrun)

| Slice | Verdict | MINOR | NIT |
|---|---|---|---|
| M1 RefineSuite | APPROVE | 2 (MINOR-2 was an orchestrator report error, now corrected) | 5 |
| M2 Blocking and MatchCandidate tests | APPROVE | 0 | 2 |
| M3 Driver and LocalSampleRun | REQUEST-CHANGES | 1 | 3 |
| M4 Job 7 table | APPROVE | 2 | 2 |
| M5 HP3 item 0 docs | APPROVE | 0 | 3 |
| M6 HX4 code and docs | REQUEST-CHANGES | 1 | 2 |

There is no BLOCKER or MAJOR. Open items for hadoop-engineer: M1-MINOR-1, M3-MINOR-1, M4-MINOR-1, M4-MINOR-2 and M6-MINOR-1, plus the NITs. Per README Phase 4 ("Code reviewer returns APPROVE"), these go to a final fix order (HX5), followed by a code-reviewer confirmation.

Process note: one orchestrator Bash append (a heredoc of this Markdown) was blocked by the guard ("could write, move, or delete .claude/.last-test-run"), a B10-type over-block. It was not retried in Bash; this text was added with the Edit tool instead, which is the documented workaround.
