# ER-E1R: repair of review R-ER-E1 under O21 (report and verification)

Assembled by the orchestrator. This is not human acceptance. No labels were created, and no real queue was generated.

## Status and overrun (§8.3)

- **Agent STATUS: BLOCKED-ON** (an overrun, and two documents not done).
- **Timing:** start 02:43:52Z; last edit about 02:53:06Z, so about 9 minutes of editing. Then about 64 minutes idle, cause unknown; the agent reports no edits in the gap. The test run was 03:57:11 to 03:57:41Z.
- **The 40-minute wall-clock budget was exceeded.**
- Recorded under §8.3 rule 3. **No further editing agent on `modules/entity-resolution/**` until the human decides.**
- The agent's final "stalled" notification is consistent with the idle gap. The file modification times (20:46 to 20:53 CST) predate my check.

## Agent report (summary)

**Files modified** (6 Scala files; no Markdown changed):
- `review/ReviewQueue.scala`
- `review/Evidence.scala`
- `review/QueueRun.scala` (rewritten)
- `AdjudicationSettings.scala` (doc only)
- `ReviewQueueSuite.scala` (42 tests)
- `AdjudicationWiringSuite.scala`

| Finding | Status |
|---|---|
| MAJOR-1 | **Code done.** `itemHash` = sha256(`er-review-queue-v1/item` LF candidateId) sets the item ID and the order, separate from the sampling hash. Tests: the order is not the sampling order; the order does not correlate with stratum size (a control shows the old order does). **ER.md correction not done.** |
| O21 Q1/Q2 | **Code done.** The output has a `labeler/` part (queue.jsonl, queue.csv, labels-template.csv, none with `split`) and a `sealed/` part (strata.jsonl with split and stratum, the manifest). **LABELING.md not updated.** |
| MINOR-1 | Done. `safeOutput` normalizes once and every write uses that path. It refuses non-ASCII paths, `labels` segments in the raw or normalized path, and `labels` in the real path of the nearest existing parent (that last check is untested). Tested with `..`, relative paths, U+017F and U+00E9: nothing is created. |
| MINOR-2 | Done. Formula cells are neutralized with a leading `'` in queue.csv only. |
| MINOR-3 | Done. The run manifest's `parentRunIds` must contain `--hadoop-run`; every part is hashed; a missing part fails; a join rate below 0.9 gives exit 1; the manifest holds relative paths and run IDs. |
| MINOR-4 | Done. Fewer than 200 test items gives a warning on stderr and in the sealed manifest. The target stays 300. |
| MINOR-5 | Done. The test is renamed and the partial coverage is stated (O21 Q5). |
| NIT-2, 4, 5, 6, 8 | Done: DOIs percent-encoded; atomic write; join by the cited `mc1:` and fail on duplicates; strict `Csv.parse`; the settings doc. |
| NIT-3 | Code done (`mentionTeamSize`); doc wording not done. |
| NIT-7, NIT-9, NIT-10 | **Not done** (documentation). |

**Agent deviation:** one Bash command used a glob, breaking the work-order rule. It failed with a zsh no-match error and changed nothing.

**Stale documents (must be fixed before any labeling):**
- **LABELING.md** still describes `split` in the template and the old file layout. **It must not be handed to a labeler.**
- **ER.md §15** still makes the old item-order claim and lists the old outputs and exits.

## Orchestrator verification (§8.2)

- **Path check:** exactly 6 Scala files changed. No `labels` path exists in the module. No sbt process left.
- **Full check:** `sbt -batch check > <scratchpad>/orch-er-e1r-check.log 2>&1`, 21:58:57 to 22:09:15 CST (606 s). **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 490 (was 477) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=aae9b579a7255f617e44823687a03c3ad3b62513f3979453d53fa7d8e14c035b` over 375 files.

## Next

- Read-only re-review R-ER-E1-2 of the code. It edits nothing, so it is allowed under §8.3.
- The documentation follow-up (LABELING.md, ER.md §15) and ER-E2 wait for the human's §8.3 decision.
