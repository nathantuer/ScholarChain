# ER-E1R2: follow-up to review R-ER-E1-2 under H17 (report and verification)

Assembled by the orchestrator. This is not human acceptance. No labels were created, and no real queue was generated.

## Agent report (summary)

**Status: COMPLETE**, on the narrowed gate (H17).

**Timing:** the work order was written and the agent dispatched at 01:02 CST. Editing ran 07:02:28Z to 07:10:02Z (01:02 to 01:10 CST), about 8 of 30 minutes. One test run: 497 passed (+7; ReviewQueueSuite 49).

**Files modified:**
- `review/Evidence.scala`
- `review/ReviewQueue.scala`
- `review/QueueRun.scala`
- `ReviewQueueSuite.scala`
- `LABELING.md`
- `ER.md` §15

| Finding | Change |
|---|---|
| MINOR-C | Relative paths are no longer passed to `write` or `execute`. They are checked with the pure `safeOutput` or resolved under a temporary root. Nothing can be created outside temporary directories. |
| MINOR-A (O22 Q1) | `candidateId` and `candidateSourceRecordIds` are removed from the labeler rows and the CSV; they are written to `sealed/strata.jsonl` only. Tests check that no labeler file contains them, or any candidate ID value. **Residual (documented):** the visible per-side `entityId` plus the public `mc1:` formula still allow recomputation. The protocol forbids it, but nothing technically prevents it. |
| MINOR-B (O22 Q2) | Exit 1 on zero candidates, or when decisions exist but none joins. Nothing is written. |
| Documentation | LABELING.md §1–§7 and ER.md §15.1–§15.7 are updated per the review's list. The preprint rule is still PROPOSED. The duplicate-ORCID and DBLP-suffix wording is a conservative proposal (Q7 is the human's). |
| NIT-a, c, d, e, g | Done and tested: the no-part branch; a symlink-to-labels refusal; the pre-move delete removed (rename replaces an empty directory; leftover temporary directories documented, nothing deleted automatically); same bytes parsed and hashed; `mentionTeamSize` from `authorCount`. |
| NIT-b, NIT-f | Implemented, untested: `toRealPath` failure gives exit 3; the absolute-path ASCII check. |

## Orchestrator verification (§8.2)

- **Path check:** exactly the 6 reported files changed, modified 01:04 to 01:09 CST. No `labels` path exists in the module. No leftover `.*tmp-*` directories in the module. No sbt process left.
- **Full check:** `sbt -batch check > <scratchpad>/orch-er-e1r2-check.log 2>&1`, started 01:10:42 CST, finished 07:57:25 CST. **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 497 (was 490) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=0572aa4c596b49bfe38a9d60292d9af9654ccf2cec7a7793d4bf92a5a6c4b697` over 375 files.
- **Duration anomaly:** sbt took 24,391 s, overnight. This is the fifth environmental slow run; host sleep is likely but unverified. The result is unaffected. The harness reported the agent's total duration as about 6.9 h, which matches this window rather than its edit time; its own timestamps show 8 minutes of editing.

## Next

- Re-review R-ER-E1-3 (read-only). This is the H17 gate before ER-E2.
