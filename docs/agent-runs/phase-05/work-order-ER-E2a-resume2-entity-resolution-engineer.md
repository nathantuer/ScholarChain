# Work order ER-E2a (resume 2): entity-resolution-engineer, evaluation harness core and leakage guards

**Authority:**
- `work-order-ER-E2a-entity-resolution-engineer.md` (the original order) and `work-order-ER-E2a-resume-entity-resolution-engineer.md` (resume 1). Every rule and item there still applies unless stated here.
- The human's §8.3 rule 3 decision of 2026-11-18, about 18:25 CST (progress ledger).

Owner: entity-resolution-engineer, the only editing agent running.

## Why resume 2

Resume 1 overran its budget. Its cause is verified: the macOS power log shows the host in idle sleep from 15:57:51 to 18:19:53 CST. The agent was awake for about 4–5 minutes. The human chose to re-dispatch and to keep `Evaluation.scala`.

## What is already done (do not repeat)

- `eval/Labels.scala`: the item-1 reader. It compiles and has no tests.
- `eval/Evaluation.scala` (509 lines, from resume 1): item 2 (`readSealed`, `joinLabels`, `joinDecisions`, with the split and item-ID recompute), item 3 (`countsOf`, `gate`, `blockedMessage`) and item 4 (`wilson`, `rate`, `metrics`, `rows`, `report`, `markdown`). It compiles and has no tests.
- Build on both files. Change them only when a test exposes a defect, or when an item below needs a change, and report each change.

## What remains, in order

1. Item 1 tests (reader validation, freeze-manifest tamper detection, labels directory byte-for-byte unchanged).
2. Tests for items 2–4 as already coded: the split recompute and its mismatch refusal, refusal below 200 and with zero labels, the partial gate, Wilson and weighting arithmetic, UNRESOLVED and CONFLICT treatment, coverage, per-kind and per-path separation, and test-only rows with no dev mixing.
3. Item 5 (`EvaluateRun`), item 6 (leakage guards), item 7 (NITs 1–4), item 9 (ER.md §16), with tests that bring the total to at least 25 new tests (item 8).
4. Resume 1's risk on the pair fallback in `joinDecisions`: address it in code if the sealed manifest records a usable join key; otherwise document it in ER.md §16 as an open risk for real data (DP-5 blocks real runs).

## Budget (changed for this order only, by the human)

- **40 minutes of awake editing time, hard.** Run `date` at the start and after every 3 edits.
- If `date` shows a gap you cannot account for, do not stop on that account alone. Report the gap's times. The orchestrator checks the power log, and only a sleep the power log verifies is excluded from the budget.
- Once your own awake editing time reaches 40 minutes, stop editing and report unfinished items as not done.

## Rules (unchanged)

- **No labels are created.** Never write, pre-fill, suggest or infer a gold label. Never write any path under `gold-set/labels/`. Synthetic fixtures live only under a test path named `synthetic`, in temporary directories, and are never reported as results.
- **No real-data run** (DP-5). No network, AWS, live model calls, downloads, or dependency changes.
- **Validation:** only `sbt -batch "entityResolution/test" > <scratchpad>/er-e2a-resume2-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check. Report as soon as the tests pass.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. No Bash file writes. Tests use temporary directories only.
- **Off limits:** core, `Pipeline.decideAll`, `Clusters.run`, the formulas, scoring and policy values, the template and schema resources; staging or committing; `pkill`; `timeout` wrappers. NIT 1 and NIT 3 may touch `QueueRun.execute` and `safeOutput` as the original order allows.
- Report guard blocks verbatim and never retry them. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text; use the Read, Grep and Glob tools.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Pending human decisions stay open.** The label-manifest format, the UNSURE-note refusal and the missing-at-random weighting assumption are interim and marked PROPOSED in ER.md §16. Do not resolve DP-5, DP-4, O13–O22 or the labeling-design items.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 report contract, plus everything the original order's "Report" section lists:
- the estimator definitions;
- the refusal output on empty labels (synthetic);
- the leakage-guard method;
- an item table with test names;
- the `entityResolution/test` result line;
- the timing, with every `date` reading.
