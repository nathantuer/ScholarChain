# Work order ER-E2b: entity-resolution-engineer, evaluation analyses

**Authority:**
- **H20 continuation:** ER-E2a passed the orchestrator's check and review R-ER-E2a-3 (APPROVE).
- **Scope:** `work-order-ER-E-entity-resolution-engineer.md`, the item list (lines 59–62) and the ER-E2 split.

Owner: entity-resolution-engineer, the only editing agent running.

## Read first

- `work-order-ER-E-entity-resolution-engineer.md` (deliverable 3 analyses, lines 55–90) and its ER-E2 split notes.
- `review-R-ER-E2a-3.md` (NIT-A to NIT-D).
- `HP5-report-and-verification.md` ("Blocking and recall bound", "Consequences for Phase 5").
- `decision-register.md`: H19, H20, O21.
- README.md:1229-1238 (evaluation requirements) and :2129-2139 (threats to validity, negative results).
- ER.md §16, `eval/Evaluation.scala`, `eval/EvaluateRun.scala`, and the scoring policy code that holds the accept and reject thresholds (read only).

## Items (priority order)

### 1. Threshold sensitivity (README :1234)

- Recompute probabilistic-path outcomes from the **stored scores** in the decisions, over a grid of accept and reject thresholds. The grid includes the frozen policy's own pair.
- **Dev split only.** Test-split rows must never enter the sensitivity computation. A test must prove it: change a test-split label and show the sensitivity output does not change.
- Per grid point, report precision, recall, F1, coverage and the unresolved rate, with the same weighting and Wilson method as §16. Mark the frozen policy's point.
- Report only. **Do not change** any policy value, threshold or scoring code.
- Decisions on the exact-ID, bibliographic, conflict and LLM paths are not re-thresholded. State this.

### 2. Error analysis (README :1233, :1238)

- For the frozen policy on the reported split, list up to the first 10 or more false positives and 10 or more false negatives per kind (researcher, work), in a deterministic order (item ID).
- Give each one's evidence: item ID, match path, score, reason codes and source record IDs.
- When fewer than 10 exist, say so with the count ("when available").

### 3. Recall caveat

- Report candidate-level recall separately from the blocking loss.
- State the HP5 NOT_EMITTED upper bound on recall lost to blocking:
  - MENTION_MENTION: 39,271 of 42,424 pairs implied in oversize blocks;
  - WORK_WORK: 62,327 of 63,356.
- State that pairs never generated cannot be measured by this gold set. Cite `HP5-report-and-verification.md`. Use constant text or a documented input, not a computation over Hadoop outputs.

### 4. Threats to validity

Include, as a fixed section in the report and in ER.md §16:
- cohort bias (all oversize mention blocks are East Asian name keys);
- a single labeler;
- DBLP-suffix circularity;
- the unverified title-search hits;
- the LLM path not exercised without live calls (DP-3);
- the PROPOSED estimator assumptions;
- the gold-set size requirement of 200, with the 168-pair exception unverified (H20).

### 5. R-ER-E2a-3 NITs A–D

- **NIT-A:** correct ER.md:2094-2100 so that it states both directions of the join difference, without overstating it.
- **NIT-B:** add a separate exclusion count for labeled test items in NOT EVALUABLE cells.
- **NIT-C:** fix ER.md:2059-2062 so that the manifest is required.
- **NIT-D:** fix the scaladoc at `ReviewQueue.scala:324-325`. Documentation only; no behaviour change.

### Outputs

- Add the analyses to `evaluation.json` and the Markdown report.
- Sensitivity and error analysis run only when the respective split has rows. Otherwise they say so plainly: no fabricated figures, and BLOCKED ON HUMAN LABELING behaviour is unchanged.
- Update ER.md §16 for each new section.

### Tests (synthetic only)

- The grid recomputation matches hand-computed outcomes on a small fixture.
- The dev-only isolation test (item 1).
- The frozen-policy point equals the main report's dev figures.
- FP and FN lists are deterministic and capped, and the "fewer than 10" text appears when it applies.
- The recall caveat and threats sections are present in the JSON and Markdown.
- `LeakageGuardSuite` still passes. No new code path from labels into matching or scoring.

## Out of scope

- Any change to policy values, thresholds, scoring, `Pipeline.decideAll`, `Clusters.run`, the queue selection, or `MinTestRows`.
- Real-data runs (DP-5); new features beyond items 1–5.

## Rules (H16 pattern)

- **No labels are created.** Never write, pre-fill, suggest or infer a gold label. Never write any path under `gold-set/labels/`. Synthetic fixtures live only under a test path named `synthetic`, in temporary directories, and are never reported as results.
- **No real-data run** (DP-5). No network, AWS, live model calls, downloads or dependency changes.
- **Budget: 40 minutes of editing, hard.** Run `date` at the start and after every 3 edits. Report unexplained gaps with their times. Stop at the limit and report unfinished items as not done.
- **Validation:** only `sbt -batch "entityResolution/test" > <scratchpad>/er-e2b-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. No Bash file writes.
- **Off limits:** core; staging or committing; `pkill`; `timeout` wrappers.
- Report guard blocks verbatim and never retry them. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text; use the Read, Grep and Glob tools.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Pending human decisions stay open:** DP-3, DP-4, DP-5, O13–O22, the label-manifest format, the UNSURE-note rule, missing at random, and the labeling-design items. Mark interim choices PROPOSED.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 report contract, plus:
- an item table (1–5) with the status and test names for each;
- the grid definition;
- the new JSON fields;
- the `entityResolution/test` result line;
- every `date` reading.
