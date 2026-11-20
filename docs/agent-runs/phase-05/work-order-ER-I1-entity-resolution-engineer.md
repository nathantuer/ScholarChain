# Work order ER-I1: entity-resolution-engineer, Phase 5 closing cleanup (offline only)

**Authority:**
- **H24–H27** (decision-register.md): A1–A11, B1–B5, the thresholds (H25), and O8, O9, O13–O22 (H27) are all approved.
- **Option B:** the live run is pending, as a separate follow-up.

**No AWS, credentials, network or live calls.** Owner: entity-resolution-engineer, the only editing agent running.

## Items (narrow; no cosmetic rewrites)

1. **The stale threat text.** In `Analyses.scala` `Threats`, `llmPathNotExercised` must say the path is built and tested offline (Bedrock adjudicator, targeted mode, `er-eval-compat-v3`), and that the bounded live run is pending a separate human authorization (H27 Option B). Drop "DP-3 pending". Update any test that pins the text.
2. **Approved rules are no longer PROPOSED.** In ER.md, and in code text or comments that the evaluation output emits, change a "PROPOSED" marker to "approved (H<n>)" **only** where a recorded human decision approves that rule:
   - O8, O9, O13–O22 → H27;
   - the thresholds → H25;
   - DP-5 merge and B1–B5 → H21/H24;
   - LABELING A1–A11 → H24;
   - the queue target → H23;
   - ER-G2/G3 rules (HQ1–HQ4, HQ-A/HQ-B) → H24.

   Leave PROPOSED wherever no decision covers it, for example the estimator assumptions, unless you find a recorded approval; report each one left. Change no behaviour.
3. **MINOR-N1** (`review-R-ER-G3-2.md`): trigger the v3 recompute also when any cluster-stage output file is present in the adjudicated run directory, even if undeclared. **One test.**
4. **No private paths.** Confirm that no file under `modules/entity-resolution/**` contains a private absolute path (`/Users/…`, `/private/tmp/…`) or the macOS username, and replace any you find with the existing placeholders (`<private queue root>`, `<scratchpad>`).

## Rules

- **No labels.** Never open, read, print or write anything under `gold-set/labels/`.
- **Do not change** stable-ID formulas, thresholds, the policy, the queue selection, the cluster stage, or any Phase 6-read output schema.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools.
- **Budget: 30 minutes of editing, hard.** Run `date` at the start and after every 3 edits.
- **Validation:** `sbt -batch "entityResolution/test" > <scratchpad>/er-i1-test.log 2>&1; echo "sbt exit=$?"`, at most twice. No full check.
- **Off limits:** core; build; staging or committing; `pkill`; `timeout`.
- **Guard blocks:** report them verbatim and never retry.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- the item table;
- each PROPOSED marker changed (file:line → decision) and each one left;
- the test result line;
- every `date` reading.
