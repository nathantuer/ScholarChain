# ER-E2b: agent report and orchestrator verification, 2026-11-18

Assembled by the orchestrator. This is not human acceptance.

## Agent report (entity-resolution-engineer), summarized

- **STATUS: COMPLETE** (unverified until §8.2).
  - Editing ran 21:41:01–21:51:30 CST, about 10.5 minutes, with no gaps.
  - The `date` checks were not exactly every 3 edits, which the agent disclosed.
  - One `entityResolution/test` run: `Passed: Total 562, Failed 0` (555 + 7). LeakageGuardSuite 2/0, AnalysesSuite 7/0, none ignored.
  - After the run, one edit to ER.md only, which is not a relevant file.
- **Files created:** `eval/Analyses.scala`, `eval/synthetic/AnalysesSuite.scala`.
- **Files modified:**
  - `eval/Evaluation.scala`: `rowsFor(split)`, `notEvaluableLabels`, the report sections, and the exclusion field;
  - `review/ReviewQueue.scala`: the NIT-D scaladoc only;
  - `EvaluateRunSuite.scala`;
  - ER.md §16.1, §16.2, §16.4 and the new §16.7–16.10.
- **Item 1, threshold sensitivity.**
  - Dev split only. Accept values {0.5, 0.6, 0.7, 0.8, 0.9, 0.95, 0.99} × reject values {0.05, 0.1, 0.2, 0.3, 0.4, 0.5}, with reject ≤ accept: 42 points.
  - The frozen er-v1 point (0.95 / 0.2) is on the grid and marked.
  - Only `path:probabilistic` decisions are re-thresholded, through the existing `ScoringPolicy.outcome`. The other paths keep their stored outcome.
  - An isolation test shows that changing a test-split label leaves the output unchanged, while changing a dev label changes it (positive control).
- **Item 2, error analysis.** On the test split, under the frozen policy, the first 10 FP and FN per kind are listed in item-ID order with their evidence. Each list states its total and a "fewer than 10 available" note.
- **Item 3, recall caveat.** Constant text citing HP5: MENTION_MENTION 39,271 of 42,424; WORK_WORK 62,327 of 63,356. It states that pairs never generated cannot be measured.
- **Item 4, threats to validity:**
  - cohort bias;
  - a single labeler;
  - DBLP-suffix circularity;
  - unverified title search;
  - the LLM path not exercised;
  - the estimator assumptions;
  - the gold-set size.
- **Item 5, NITs A–D.** Done. NIT-B adds `exclusions.testLabelsInNotEvaluableCells` and narrows `testLabelsWithoutDecision` to evaluable cells.
- **Agent-stated risks:**
  - REJECTED decisions drop their cap reasons. Grid points that would accept them are flagged per point (`capUnknownAccepts`). Under er-v1 this cannot happen on the current grid.
  - `frozenNotReproduced` has not been checked on real data (DP-5).

## Orchestrator verification

- **Path check:** exactly the 6 reported files are newer than the work order, all under `modules/entity-resolution/**`. `gold-set/` holds only `queue`.
- **Full check (§8.2):** see the ledger.
