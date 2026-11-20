# Work order ER-H1: entity-resolution-engineer, FULL evaluation of base run h1 with the human labels (offline, writes nothing in the repository)

**Authority:** the human's message after copying the labels (2026-11-19): "run the offline base-run h1 evaluation as you proposed". Labels: H24 A1–A11.

**No AWS, credentials, network or live calls. No edits to any repository file.** Under §8.3 this order writes nothing in the repository; its outputs go to the scratchpad only.

## Inputs

- **Labels directory** (human-owned; read ONLY through EvaluateRun): `modules/entity-resolution/src/test/resources/gold-set/labels/`.
  - `labels-t360.csv`, sha256 `d7e4161862a15b992f333cdd43868a45d3806b90f608b9168c90491f814317fa`.
  - `labels-manifest.json`.
- **Sealed queue:** `<private queue root>/hp5-run-a-t360/sealed/`. Read-only, and only as an EvaluateRun input; do not print its contents. The queue-manifest sha256 is `751429bb960100116dbf62319cdc9daac5b483d0720382a5e309dc90a39187b9`.
- **Resolution run h1:** `<scratchpad>/p5-er-run-h1/derived/entity-resolution/run=run-5a1e3c00-0000-4000-8000-0000000000e1`.
- **Hadoop run:** `run1:5a1e3c00-0000-4000-8000-000000000005`, at the HP5 curated root recorded in h1's manifest.
- **Mode:** FULL. Do not use `--base-run` or `--adjudicate-only`; h1 is the base run itself.

## Task

1. Run `EvaluateRun` once, FULL, through `sbt -batch "entityResolution/runMain scholarchain.er.eval.EvaluateRun …"`, with output to `<scratchpad>/er-h1-eval/` (fresh). Take the exact flags from `EvaluateRun.scala` and ER.md §16.
   - If it refuses, report the exit code and message verbatim, and stop. Do not retry with different inputs, and do not switch to PARTIAL without the orchestrator.
   - At most two runs in total, the second only for a usage error.
2. Report from `evaluation.json` and the report it writes:
   - the eligible test count after the join;
   - the exclusions (UNSURE test, dev, no eligible decision);
   - the design-weighted precision, recall and F1 with intervals, and n_eff;
   - the per-kind and per-path figures, including NOT EVALUABLE cells;
   - the dev-only threshold sensitivity;
   - the error-analysis counts;
   - the recall caveat;
   - the threats to validity, as written.
3. Run `shasum -a 256` on the labels CSV after the run and confirm it is unchanged.

## Rules

- **Never open, cat, grep, copy or print the labels file or any individual label.** Report only the aggregate numbers EvaluateRun produces. Never write anywhere under `gold-set/labels/`.
- **No edits** to any repository file. No `sbt check`. No `pkill` or `timeout`.
- **Guard blocks:** report them verbatim and never retry.
- **Budget: 30 minutes.**
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- the exact command, its exit code, and the stdout/stderr summary lines;
- the paths and sha256 of the output files;
- the figures listed in task 2.
