# Review R-ER-E2b (code-reviewer, read-only), 2026-11-18

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 1 MAJOR, 0 MINOR, 3 NIT.

The reviewer relied on the orchestrator's check: exit 0, ER 562, marker `2f4dbba9…9000` over 387 files.

## MAJOR-1: cluster-CONFLICT decisions are re-thresholded as ACCEPTED (blocks Phase 5: yes)

- `Analyses.recompute` decides from the path only (`Analyses.scala:81`).
- `Clusters.rewrite` turns a refused ACCEPTED edge into CONFLICT and keeps its `path:probabilistic` entry. It sets `confidence` = `ExactConfidence` (1.0), adds `ClusterPolicy.ConflictRule`, and records `ORIGINAL_SCORE:<s>` (`Clusters.scala:23, 396-408, 454-460`).
- `ScoringPolicy.outcome(…, 1.0)` therefore returns ACCEPTED at every grid point, including the frozen point.
- **Effect:** in the sensitivity output, conflicts count as accepts. `frozenNotReproduced` would be above 0 on real data. This contradicts the work order ("conflict … keep their stored outcome") and the code's own scaladoc and note (`Analyses.scala:76-77, 100-102`; ER.md:2243-2245).
- **Gap in the tests:** the fixture has no probabilistic-path CONFLICT (`AnalysesSuite.scala:58-75`).
- **Orchestrator spot check:** `recompute` at `Analyses.scala:80-95` has no check on `d.decision` or on `ConflictRule`. `Clusters.scala:23, 50, 407, 460` match. Confirmed.

## NITs (blocks Phase 5: no)

- **NIT-1.** ER.md:2122-2123 (§16.3) still describes `testLabelsWithoutDecision` the old way.
- **NIT-2.** `EvaluateRunSuite.scala:249` checks only that the two counters sum to more than 0. The exact split is pinned only by the unit test at `AnalysesSuite.scala:182-194`.
- **NIT-3.** The error list shows score 1.0 for cluster-rewritten decisions. The original is visible only in the `ORIGINAL_SCORE:` reason code.

## Verified

- **Dev-only isolation.** Shown in the code paths (`Evaluation.scala:516-537, 651, 657, 726-727`) and by a meaningful isolation test with a positive control.
- **The grid and its recomputation**, apart from MAJOR-1: cap handling, INSUFFICIENT_EVIDENCE, and the frozen point marked once. The reviewer hand-checked two points.
- **The FP and FN definitions** match the precision and recall denominators. The lists are deterministic and capped at 10, and carry their evidence.
- **The NOT_EMITTED constants** match HP5 exactly. All 7 threats are present and sourced.
- **NITs A–D** from R-ER-E2a-3 are fixed.
- **No change** to policy, thresholds, scoring, Pipeline, Clusters, selection or MinTestRows. The leakage direction is intact. No figures are produced without labels. EvaluateRun is unchanged.

## Questions for the human (non-blocking)

1. Should §16.7 state as a limit that recomputed accepts are not run through the cluster check again? The orchestrator includes this in ER-E2bR as a documented limitation; that is wording, not a policy choice.
2. Should LLM-adjudicated decisions get their own line in the sensitivity output? Left open.
