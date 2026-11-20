# Work order ER-E2aR2: entity-resolution-engineer, repair of R-ER-E2a-2

**Authority:**
- **H20** (`decision-register.md`): the human's answers to R-ER-E2a-2 Q1–Q3 and approval of this narrowly scoped repair.
- **The review:** `review-R-ER-E2a-2.md`.

Owner: entity-resolution-engineer, the only editing agent running.

## Read first

- `review-R-ER-E2a-2.md`, all of it.
- `decision-register.md`: H19 and H20.
- `work-order-ER-E2aR-entity-resolution-engineer.md` (the previous repair; its rules still apply).
- ER.md §15 (the queue) and §16 (the evaluation harness).
- `review/ReviewQueue.scala` (`buildJoined`, `CellCount`), `review/QueueRun.scala`, `eval/Labels.scala`, `eval/Evaluation.scala`, `eval/EvaluateRun.scala`, and their suites.

## Items (priority order)

### 1. MAJOR-1, by H20 Q1 option (a) and Q2

**Fact to rely on.** Within each (primary stratum, band) cell, the quota picks are that cell's lowest-hash prefix, and the fill picks are the next-lowest leftovers in that cell below fill's global hash cutoff. Together they are the cell's lowest-hash prefix. So under the hash-as-random assumption, every member of a cell had the same chance of selection. State this in ER.md §15 and §16 as the justification, replacing ER.md:1927-1929.

**Generator** (`ReviewQueue`):
- The weighting cell is (primary stratum, band) for **every** classified candidate, including candidates in groups that have no quota and the `<kind>|undecided` groups.
- `available` = the cell's members; `sampled` = all queue items in that cell, whether picked by quota or by fill.
- Drop the single `fill` cell. Every candidate belongs to exactly one cell, and the cells' `available` sums to the classified total.
- Record each item's primary stratum and band in **sealed** `strata.jsonl` only. Fill items keep their sampling reason `fill` and now also carry their primary stratum and band.
- **Do not change:** queue item IDs, item order, which candidates are selected, quotas, `Target`, the strata, or the split function. Add a test showing that a fixed input yields the same item IDs, order, split and selection as the current generator. Compute the expected values from the current code before you change it, in the test fixture, not by hand.

**Harness** (`Evaluation`):
- `w_c = available_c / m_c`, unchanged, over the new cells.
- **NOT EVALUABLE (H20 Q2):** cells whose members have no eligible decision (the `<kind>|undecided` cells). Report them in their own section, with each cell's population and sampled count. Exclude them from W, from the weighted statistics and from `coveredPopulation`. Never fold them into uncovered or covered.
- Uncovered cells (`available_c > 0`, `m_c = 0`, and evaluable) are still reported and excluded, as now.
- `coveredPopulation` counts only covered, evaluable cells (MINOR-1).

**Documentation** (ER.md §15 and §16.4, the JSON `WeightedNote`, and the Markdown report):
- Describe the estimator over (primary stratum, band) cells and give the justification above.
- Make the JSON note and ER.md agree (MINOR-1). Keep the assumptions: hash order stands in for random selection, labels are missing at random within each cell, Kish with Wilson is approximate, and uncovered and NOT EVALUABLE cells are excluded.
- Keep the wording "design-weighted estimate under the stated assumptions". Do not claim an unbiased population estimate.

**Tests:**
- **Generator-driven known-population test** (required by H20 Q1). Build a synthetic population with the real generator, with dense and sparse bands, a group with no quota, and undecided candidates. Assign synthetic labels (in a temporary directory) so that the true match rate is constant within each cell but differs across cells. Then:
  - the weighted precision or rate equals the known population value over the covered, evaluable cells, within floating-point tolerance;
  - the unweighted pooled value differs from it, which shows the test is sensitive.
- Cells partition the candidates: the `available` values sum to the classified total, with no overlap.
- Undecided candidates appear only as NOT EVALUABLE and are absent from W and `coveredPopulation`.
- Rename or replace the hand-built test "band over-sampling is corrected" (`EvaluationSuite.scala:312-329`) so that its name matches what it does.
- Update any ReviewQueueSuite tests that the format change breaks, and list them in the report.

### 2. Q3, by H20: a label manifest is required for PARTIAL too

- `--partial` without `labels-manifest.json`, or with an invalid or mismatched one, fails closed with exit 1, and nothing is written. Remove the UNVERIFIED partial path.
- Update the tests that pinned the old behaviour, and add a test for `--partial` with a missing manifest.
- The manifest format stays PROPOSED.

### 3. MINOR-2

- Change the `assume` at `EvaluateRunSuite.scala:218` to `assert`, so that the test fails instead of being skipped.

### 4. NITs 1–4 (R-ER-E2a-2)

- NIT-1: document the difference between the generator join and the harness join (an exclusion, not a misjoin) in ER.md §16. Do not change the generator join.
- NIT-2: the `QueueRun.scala:99-102` scaladoc must mention `band` and the primary stratum.
- NIT-3: `Labels.scala:26-27, 45` must no longer call the label manifest "optional".
- NIT-4: LABELING.md:131-133 must say that FULL needs at least 200 test rows **evaluated after the join** and that FULL and PARTIAL need a valid `labels-manifest.json`. Do not touch any file under `gold-set/labels/`.

## Out of scope

Anything not listed above, including new features, other refactors, a change of `MinTestRows` (it stays 200; see H20 on the unverified 168-pair exception), and the generator join.

## Rules (H16 pattern)

- **No labels are created.** Never write, pre-fill, suggest or infer a gold label. Never write any path under `gold-set/labels/`. Synthetic fixtures live only under a test path named `synthetic`, in temporary directories, and are never reported as results.
- **No real-data run** (DP-5). No network, AWS, live model calls, downloads or dependency changes.
- **Budget: 40 minutes of editing, hard.** Run `date` at the start and after every 3 edits.
  - If you see a gap you cannot account for, report its times; the orchestrator checks the power log.
  - Stop editing at the limit and report unfinished items as not done.
- **Validation:** only `sbt -batch "entityResolution/test" > <scratchpad>/er-e2ar2-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check. Report as soon as the tests pass.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. No Bash file writes. Tests use temporary directories only.
- **Off limits:**
  - core, `Pipeline.decideAll`, `Clusters.run`, the formulas, scoring and policy values, and the template and schema resources;
  - the threshold value 200;
  - staging or committing; `pkill`; `timeout` wrappers;
  - ReviewQueue changes beyond the cell definition and the sealed fields that item 1 requires.
- Report guard blocks verbatim and never retry them. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text; use the Read, Grep and Glob tools.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Pending human decisions stay open:** the label-manifest format, the UNSURE-note rule, missing at random, the cautions, DP-5, DP-4, O13–O22 and the labeling-design items. Mark interim choices PROPOSED.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 report contract, plus:
- a finding table (MAJOR-1, MINOR-1, MINOR-2, Q3, NITs 1–4) with the status and test names for each;
- the final cell definition and estimator;
- the sealed `strata.jsonl` and manifest field changes;
- the `EvaluateRun` exit codes, if any changed;
- the `entityResolution/test` result line;
- every `date` reading.
