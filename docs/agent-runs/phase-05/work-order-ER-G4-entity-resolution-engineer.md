# Work order ER-G4: entity-resolution-engineer, repair R-ER-G3 (offline only)

**Authority:**
- **H24:** HQ-B must fail closed for unrelated changes.
- **The review:** `review-R-ER-G3.md`. MAJOR-1 is not waived.

**No AWS, credentials, network or live calls.** Owner: entity-resolution-engineer, the only editing agent running.

## Items

1. **MAJOR-1: the base run must be reproducible.** Inside the v3 recompute, also run `ResolveRun.resolveClusters` on the base run's `match-decisions`, with the base run ID and the base `arg.decided-at`.
   - Require that the result equals the base run's sealed `resolved-decisions` and its entity outputs (canonical researchers, resolved works, authorships), exactly.
   - Otherwise refuse, naming "base run not reproducible by current code".
   - **Tests:**
     - a base run whose `match-decisions` was hand-edited is refused;
     - a base run whose resolved outputs differ from what the current cluster stage produces is refused (simulate the code drift with an edited base output);
     - the existing pass case still passes.
2. **MINOR-1.**
   - Trigger the recompute from the outputs the adjudicated run's manifest declares, not from whether a file is present. A real run with a declared output missing is refused.
   - Also compare `cluster-report.json` to the recompute, ignoring only the run-ID-derived fields that the relabelling already defines.
   - **Test** for each.
3. **MINOR-2.** A test pins `attempt: 2` in the journal for a retry.
4. **MINOR-3.** Update the fixed `threatsToValidity` text in `Evaluation.scala`:
   - remove the PROPOSED wording for the DBLP-suffix point;
   - add A10 (a single labeler, blinding by protocol only, strata described in reports the labeler has read);
   - add A11 (work cells hold 1–5 items, so the intervals are very wide).

   Update the test that pins this text, if any, and ER.md §16.10.
5. **Real-data evidence under v3.** Run `CompatibilityHarness` (test scope, `entityResolution/Test/runMain`) on the real run-A pair, outputs to the scratchpad only:
   - base h1: `<scratchpad>/p5-er-run-h1/derived/entity-resolution/run=run-5a1e3c00-0000-4000-8000-0000000000e1`;
   - the HP5 curated inputs under `<scratchpad>/p5-real-run-a`, as recorded in h1's manifest.

   Show three things:
   - the non-fake synthetic copy passes v3, including the MAJOR-1 base reproduction on real data;
   - the fake run is refused;
   - the **wall time of the v3 recompute** on the real data.

   If the h1 manifest's curated root no longer exists, report it; do not regenerate the data.
6. **Optional, only if trivial:** move the live-mode flag check from `parseArgs` into `run` as well.

## Rules

- **No labels.** Never create, read or write any `gold-set/labels/` path, or anything in the private queue root.
- **Do not change** stable-ID formulas, the queue selection, thresholds, scoring policy, the cluster stage, or any output schema that Phase 6 reads.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools. Outputs go to the scratchpad.
- **Budget: 40 minutes of editing, hard.** Run `date` at the start and after every 3 edits. If time runs short, finish items in this order: 1, 4, 5, 2, 3, 6.
- **Validation:** `sbt -batch "entityResolution/test" > <scratchpad>/er-g4-test.log 2>&1; echo "sbt exit=$?"`, at most twice, plus at most two harness runs. Do NOT run the full check.
- **Off limits:** core; build; staging or committing; `pkill`; `timeout`.
- **Guard blocks:** report them verbatim and never retry.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- an item table with the status and test names for each item;
- the harness command and output lines;
- the recompute timing;
- the test result line;
- every `date` reading.
