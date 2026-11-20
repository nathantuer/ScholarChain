# Work order ER-E2aR: entity-resolution-engineer, repair of R-ER-E2a

**Authority:**
- **H19** (`decision-register.md`): the human's answers to R-ER-E2a Q1–Q4, and approval of this narrowly scoped repair.
- **The review:** `review-R-ER-E2a.md`.

Owner: entity-resolution-engineer, the only editing agent running.

## Read first

- `review-R-ER-E2a.md`, all of it.
- `decision-register.md`: H19, O21 and O22.
- The original ER-E2a order.
- ER.md §15 (the queue) and §16 (the evaluation harness).
- `review/ReviewQueue.scala`, `review/QueueRun.scala`, `eval/Labels.scala`, `eval/Evaluation.scala`, `eval/EvaluateRun.scala`, and their suites.

## Items (priority order)

### 1. MAJOR-1, by H19 Q1 option (ii)

**Generator** (`ReviewQueue`):
- Record the sampling counts in the sealed manifest per (stratum, score band) cell: `available` and `sampled`.
- Define `fill` without double counting. Its population is only the candidates that no quota stratum picked. A quota stratum's `available` is its whole membership, and its leftovers belong to the fill population, not to both. State the definition in ER.md §15.
- If fill does not sample by band (it samples in hash order across all leftovers), record fill as the cell or cells that actually match how it samples, and justify that choice.
- Keep the queue order and item IDs free of stratum and band information (the MAJOR-1 fix from R-ER-E1).
- Update the existing ReviewQueueSuite tests that the format change breaks, and say which ones.

**Harness** (`Evaluation`):
- Weight each test row by its cell: `w_c = available_c / m_c`, where `m_c` is the number of rows actually used in cell `c` (test split, labeled, non-UNSURE, with an eligible decision). This also fixes review item (a).
- A cell with `available_c > 0` and `m_c = 0` is uncovered. Report every uncovered cell and its population. Never drop one silently. State plainly that the weighted figures exclude it.
- The weighted rates and intervals stay as they are: p = K/W, Kish n_eff, and Wilson at (p, n_eff).

**Documentation** (ER.md §16.4 and the JSON `weighted` note):
- Give the estimator's actual definition.
- State every remaining assumption: labels are missing at random within each cell, hash order stands in for random selection, Kish with Wilson is approximate, and uncovered cells are excluded.
- **Do not claim an unbiased population estimate.** Use wording such as "design-weighted estimate under the stated assumptions".

**Tests:**
- Unequal test and label fractions across cells change the weighted estimate, as expected.
- Band over-sampling is corrected.
- Fill and quota populations do not overlap, and their sum equals the classified total.
- Uncovered cells are reported.

### 2. MINOR-1, by H19 Q2

- Exclude labels that have no matching eligible decision, as now, and count them as excluded.
- Apply the minimum after the join: FULL requires at least `MinTestRows` evaluated test rows. Re-check after the join and before anything is written.
- `MinTestRows = 200` lives in one named constant, with a comment that cites README.md:464 and :1230.
  - **Do not lower it.** A 168-pair exception is unverified (H19). Keep it a single constant so that a later human decision changes one line.
- Keep the existing pre-read gate on label counts as an early refusal.
- Tests: labels at or above 200 but fewer than 200 rows after the join give BLOCKED, or PARTIAL with `--partial`; exactly 200 rows after the join gives FULL.

### 3. Q3: the label manifest is required for FULL

- A FULL report requires `labels-manifest.json`. If the manifest is missing, invalid, or does not match, the run fails closed: no FULL report and a documented non-zero exit.
- Decide whether `--partial` without a manifest is allowed. If it is, the report must say plainly that it is unverified.
- Mark the format PROPOSED (still pending the human).
- Tests for a missing manifest, an invalid manifest, and a mismatch.

### 4. Q4: a separately recorded sha256 of the sealed queue manifest

- `EvaluateRun` requires a new argument, for example `--queue-manifest-sha256 <64 lowercase hex>`. It verifies the hash of `queue-manifest.json` against that argument **before reading anything else in the sealed directory**. A mismatch or a missing argument is a refusal (exit 1 for a mismatch, exit 2 for usage).
- The human records this hash when the queue is handed out. Document that step in ER.md §15 and §16. Do not write it into any file under the sealed directory.
- Tests for a match, a mismatch, and a missing or malformed argument.

### 5. MINOR-2, MINOR-3, MINOR-4

- **MINOR-2:** add tests for:
  - the QueueRun real-path ASCII refusal, using a symbolic link to a non-ASCII temporary directory built with code points;
  - QueueRun exit 3 when the output is non-empty and the inputs are unreadable;
  - the EvaluateRun real-path check for an output inside the labels directory.
- **MINOR-3:** refuse the pair fallback for any decision that cites some `mc1:` candidate ID that is not sealed, and check that a cited candidate's pair matches the item. Correct ER.md §16.2 to describe exactly what remains undetectable.
- **MINOR-4:** a decision with no recognised path rule is a refusal, or is reported under `unknown`, never counted as `probabilistic`. Update the test that pins the old behaviour.

### 6. NITs 1–5 from R-ER-E2a, if time remains

## Rules (H16 pattern)

- **No labels are created.** Never write, pre-fill, suggest or infer a gold label. Never write any path under `gold-set/labels/`. Synthetic fixtures live only under a test path named `synthetic`, in temporary directories, and are never reported as results.
- **No real-data run** (DP-5). No network, AWS, live model calls, downloads or dependency changes.
- **Budget: 40 minutes of editing, hard.** Run `date` at the start and after every 3 edits.
  - If you see a gap you cannot account for, report its times; the orchestrator checks the power log.
  - Stop editing at the limit, and report unfinished items as not done.
- **Validation:** only `sbt -batch "entityResolution/test" > <scratchpad>/er-e2ar-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check. Report as soon as the tests pass.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. No Bash file writes. Tests use temporary directories only.
- **Off limits:**
  - core, `Pipeline.decideAll`, `Clusters.run`, the formulas, scoring and policy values, and the template and schema resources;
  - the threshold value 200;
  - staging or committing; `pkill`; `timeout` wrappers.
  - ReviewQueue changes are limited to the counts and the `fill` definition that item 1 requires. Do not change quotas, the target, the strata or the split function.
- Report guard blocks verbatim and never retry them. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text; use the Read, Grep and Glob tools.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Pending human decisions stay open:** the label-manifest format, the UNSURE-note rule, missing at random, the cautions, DP-5, DP-4, O13–O22 and the labeling-design items. Mark interim choices PROPOSED.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 report contract, plus:
- a finding table (MAJOR-1, MINOR-1 to MINOR-4, Q3, Q4, NITs) giving the status and test names for each;
- the final estimator definition;
- the new sealed-manifest fields;
- the new `EvaluateRun` usage and exit codes;
- the `entityResolution/test` result line;
- every `date` reading.
