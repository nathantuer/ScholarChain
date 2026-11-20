# Re-review R-ER-E2b-2 (code-reviewer, read-only), 2026-11-18

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 0 MINOR, 1 NIT (out of scope, non-blocking).

The reviewer relied on the orchestrator's check: exit 0, ER 566, marker `08c0412a…26a6` over 387 files.

## Verified

1. **MAJOR-1 is fixed completely.**
   - `Analyses.clusterRewritten` (`Analyses.scala:95-98`) matches CONFLICT, `ConflictRule`, or the `ORIGINAL_SCORE:` prefix. It is checked at `:112`, before the threshold branches.
   - The reviewer listed every place `Clusters` mutates a decision:
     - `rewrite` is caught by all three markers.
     - `rewriteLinkRefused` and `rewriteLinkUnchecked` apply only to DB-M1 decisions, whose path is deterministic-bibliographic, so the path check already keeps them.
     - No other main-source code rewrites a probabilistic decision.
   - At the frozen point, the stored outcomes are reproduced (`AnalysesSuite.scala:276-286`).
   - The tests would fail without the fix. Each marker is pinned on its own, with a negative control. The decision under test is built through the real `Clusters.rewrite`.
   - The prefix derivation is correct and produces no false matches.
2. **The documented limit is accurate.** It appears in the scaladoc, in `SensitivityNote` (pinned by a test) and in ER.md §16.7.
3. **NITs 1–3 are fixed.**
   - The NIT-2 test derives its expected counts independently, through `ReviewQueue.join` and the band, not through `Evaluation.rowsFor`, so it is not tautological.
4. **No regression.**
   - The new import is in the allowed direction (eval → cluster).
   - The grid, the caps, the error definitions, the HP5 constants, the threats and the dev and test isolation are unchanged.
   - Nothing changed in policy, thresholds, Pipeline, Clusters, selection or MinTestRows.

## NIT (blocks Phase 5: no)

- **NIT-4.** `Evaluation.scala:807`: the Markdown error line does not show `originalScore`. The JSON record carries it, and the `ORIGINAL_SCORE` code appears in the Markdown reasons.

## Human questions (non-blocking)

1. From R-ER-E2b question 2: should LLM-adjudicated decisions get a separate line in the sensitivity output?
2. Optional: should `evaluation.md` also show `originalScore` (NIT-4)?
