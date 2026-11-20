# Work order ER-E2bR: entity-resolution-engineer, repair of R-ER-E2b

**Authority:**
- **H20 continuation:** a narrow repair of a confirmed MAJOR inside the approved ER-E2b scope.
- **The review:** `review-R-ER-E2b.md`.

Owner: entity-resolution-engineer, the only editing agent running.

## Read first

`review-R-ER-E2b.md`, `work-order-ER-E2b-entity-resolution-engineer.md`, `eval/Analyses.scala`, `eval/synthetic/AnalysesSuite.scala`, and `Clusters.scala`, lines 20–55 and 390–465 (read only).

## Items

1. **MAJOR-1.** In `Analyses.recompute`, keep the stored outcome for any decision that is:
   - stored as CONFLICT; or
   - carries `ClusterPolicy.ConflictRule` in `rulesFired`; or
   - carries an `ORIGINAL_SCORE:` reason code, meaning its confidence was rewritten.
   
   Use the existing constants and helpers; do not copy the strings.
   - **Tests:** a synthetic `path:probabilistic` decision rewritten the way `Clusters.rewrite` does it (CONFLICT, confidence 1.0, ConflictRule, `ORIGINAL_SCORE:`) stays CONFLICT at the frozen point and at a low point. The frozen point still equals `devAtStoredOutcomes`, and `frozenNotReproduced` is 0. Build the decision through the real rewrite if it is reachable from tests; otherwise mirror it field for field and say so.
2. **Documented limit** (R-ER-E2b question 1, wording only). In §16.7 and in `SensitivityNote`, state that recomputed outcomes are not run through the cluster check again, so an accept that a grid point newly creates could have been refused by the cluster stage.
3. **NIT-1.** Correct ER.md §16.3 (lines 2122–2123) to describe the NIT-B split.
4. **NIT-2.** Make the `EvaluateRunSuite.scala:249` assertion pin the exact count for each counter.
5. **NIT-3.** In each error-analysis item, add `originalScore` when an `ORIGINAL_SCORE:` code is present. Keep `score` as stored.

## Out of scope

- Everything else, including the LLM-line question (R-ER-E2b question 2), which stays open.
- No change to policy values, thresholds, scoring, `Pipeline`, `Clusters`, queue selection or `MinTestRows`.

## Rules (H16 pattern)

- **No labels are created.** Never write any path under `gold-set/labels/`. Synthetic fixtures go only under a `synthetic` test path, in temporary directories.
- **No real-data run.** No network, AWS, live model calls, downloads or dependency changes.
- **Budget:** 25 minutes of editing, hard. Run `date` at the start and after every 3 edits. Stop at the limit and report unfinished items as not done.
- **Validation:** only `sbt -batch "entityResolution/test" > <scratchpad>/er-e2br-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
- **Off limits:** core; staging or committing; `pkill`; `timeout` wrappers.
- **Guard blocks:** report them verbatim and never retry. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text.
- **Pending human decisions stay open.**
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- an item table giving the status and test names for each item;
- the `entityResolution/test` result line;
- every `date` reading.
