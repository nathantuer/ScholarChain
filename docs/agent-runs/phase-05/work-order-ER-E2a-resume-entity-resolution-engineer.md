# Work order ER-E2a (resume): entity-resolution-engineer, evaluation harness core and leakage guards

**Authority:**
- `work-order-ER-E2a-entity-resolution-engineer.md` (the original order; every rule and item there still applies unless stated here);
- `restoration-checkpoint-2026-11-18.md` §4 step 3;
- the human's resume instruction of 2026-11-18 (about 15:45 CST).

Owner: entity-resolution-engineer, the only editing agent running.

## What is already done (do not repeat)

- `modules/entity-resolution/src/main/scala/scholarchain/er/eval/Labels.scala` exists, compiles and is complete as the item-1 reader (see the checkpoint §3, item 1). Read it; do not rewrite it. Change it only if a test you write exposes a defect, and report any such change.
- The orchestrator's pre-resume full check was run on the tree with `Labels.scala` in it (hash recorded in the ledger).

## What remains, in order

1. **Item 1 tests:** reader validation (header, labels, dates, initials, UNSURE note, duplicate item IDs across files, blank rows, BOM), freeze-manifest tamper detection (missing, extra, changed file), and that the labels directory's contents are byte-for-byte unchanged after a run.
2. Items 2 to 9 of the original order, in order, following the design notes in the checkpoint §5.

## Rules (H16 pattern; unchanged from the original order)

- **No labels are created.** Never write, pre-fill, suggest or infer a gold label. Never write any path under `gold-set/labels/`. Synthetic fixtures live only under a test path named `synthetic`, in temporary directories, and are never reported as results.
- **No real-data run** (DP-5 blocks it). No network, AWS, live model calls, downloads, or dependency changes.
- **Budget: a fresh 40 minutes of editing, hard.** Run `date` at the start and after every 3 edits. Stop editing at the limit and report unfinished items as not done.
- **Validation:** only `sbt -batch "entityResolution/test" > <scratchpad>/er-e2a-resume-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check. Report as soon as the tests pass.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. No Bash file writes. Tests use temporary directories only.
- **Off limits:** core, `Pipeline.decideAll`, `Clusters.run`, the formulas, scoring and policy values, the template and schema resources; staging or committing; `pkill`; `timeout` wrappers.
- Report guard blocks verbatim and never retry them. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text; use the Read, Grep and Glob tools.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Pending human decisions stay open.** Implement the label-manifest format, the UNSURE-note refusal and the missing-at-random weighting assumption as interim, and label them PROPOSED in ER.md §16. Do not resolve DP-5, DP-4, O13–O22 or the labeling-design items.
- **Scratchpad:** `<scratchpad>`.

## Read first

- The original ER-E2a order and its "Read first" list.
- `restoration-checkpoint-2026-11-18.md` §3 and §5 (your own design notes).
- `Labels.scala`.

## Report

The §7 report contract plus everything the original order's "Report" section lists: the estimator definitions, the refusal output on empty labels (synthetic), the leakage-guard method, an item table with test names, the `entityResolution/test` result line, and the timing.
