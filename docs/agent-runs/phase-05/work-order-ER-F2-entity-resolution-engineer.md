# Work order ER-F2: entity-resolution-engineer, real-data run and review-queue generation

**Authority:**
- **H21** (proceed with the real-data run and queue generation under the established rules).
- The ER-E deliverable 5 and Validate steps 2–3 (`work-order-ER-E-entity-resolution-engineer.md`).
- ER-C2 Validate (determinism).

ER-F1 and ER-F1R passed the orchestrator's check and review R-ER-F1-2 (APPROVE).

Owner: entity-resolution-engineer, the only editing agent running.

## Inputs (read only; do not modify)

- **HP5 run A:**
  - curated root: `<scratchpad>/p5-real-run-a`
  - Hadoop run: `run1:5a1e3c00-0000-4000-8000-000000000005` (ER.md:911)
- **Before anything else**, verify the sha256 of both `match-candidates` part files against `HP5-report-and-verification.md`. The full hashes are in the Hadoop run's own manifest; the report gives `2ba52a59…80cf64c0bf` and `f781b67a…3d57593e`. If they do not match, stop and return BLOCKED-ON with the evidence.

## Steps

### 1. Real run, twice

- Run `ResolveRun` with the documented command (ER.md:825/911). Use policy `er-v1` and **no `--adjudication-settings` argument**, so there are no live model calls and the LLM band stays as built.
- Use two different output roots in this session's scratchpad (`p5-er-run-h1` and `p5-er-run-h2`), the same run ID and the same `decidedAt`.
- If the run exits 1 on an **unmergeable** collision, **stop**. Do not work around it. Report the diagnostic (counts, IDs, reason codes, causes) and return BLOCKED-ON human, with the collision evidence.

### 2. Determinism

- Compare the two output trees byte for byte.
- The only allowed differences are the documented fields that embed the output root (as in HP5/HX7). Show that they are equal once the root is replaced by a placeholder.
- Report the sha256 of each output part.

### 3. Run facts

Report:
- counts per outcome (ACCEPTED, REJECTED, UNRESOLVED, CONFLICT) per kind and per path;
- the unresolved rate;
- the LLM-band count left unadjudicated;
- the merges performed (`cluster-report.json` merges: count, and the shared-ID namespaces);
- the canonical researcher and work counts.

### 4. Real review queue

- Run `QueueRun` (ER.md §15, the documented command) on the h1 run with the HP5 curated index.
- Write the labeler-facing files (`queue.jsonl`, `queue.csv`, `labels-template.csv`, and `LABELING.md` as it is) to the documented location under `modules/entity-resolution/src/test/resources/gold-set/queue/`.
- Write the `sealed/` files where ER.md §15 documents them. **Never write anything under `gold-set/labels/`.**
- Record the queue's sha256 values in ER.md, as deliverable 5 requires.
- Report, for the human's labeling decision (H21):
  - the total number of items;
  - the dev/test split counts;
  - the per-stratum and per-(primary, band) cell counts;
  - the NOT EVALUABLE (band `none`) items, and how many are test items;
  - the expected test rows that can be evaluated (test items with an eligible decision);
  - whether the hard-case strata filled, and which fell short (cohort bias);
  - any warning the generator prints.
- **Do not change** the queue size, quotas or `Target`. They are the human's decision (O21 Q3).

### 5. Evaluation refusal

- Run `EvaluateRun` on the h1 run with the sealed queue, the recorded queue-manifest sha256 and an **empty temporary labels directory** in the scratchpad (not `gold-set/labels/`).
- It must exit 4 with `BLOCKED ON HUMAN LABELING` and write nothing. Report the output.

### 6. Pairwise unchanged (NIT-3 comparison)

If an earlier run directory with pairwise `match-decisions` exists in the inputs session's scratchpad (`p5-er-run-a` … `f`), compare its pairwise decisions with h1's for the same inputs, and report identical, or the differences with their cause. If none is comparable, say so.

## Rules

- **No labels are created.** Never write, pre-fill, suggest or infer a gold label. Never write under `gold-set/labels/`.
- **No live model calls**, AWS, network or downloads. No dependency changes.
- **Do not change source code.** This order runs existing tools.
  - If a tool fails because of a defect, stop and return FAILED or BLOCKED-ON with the evidence. Do not patch.
  - The only repository writes are the queue output files under `gold-set/queue/` (and `sealed/`, as documented) and the queue sha256 lines in ER.md.
- **Budget: 40 minutes wall clock, hard.** Run `date` at the start and after each step. The real runs may take several minutes each; note their durations.
- **Validation:** after writing the queue, run `sbt -batch "entityResolution/test" > <scratchpad>/er-f2-test.log 2>&1; echo "sbt exit=$?"` once. Do NOT run the full check.
- **Writes:** use the Edit or Write tools for ER.md. Tool outputs go where the tools write them. No other Bash file writes.
- **Off limits:** staging or committing; `pkill`; `timeout` wrappers; modifying the inputs.
- **Guard blocks:** report them verbatim and never retry. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text.
- **Pending human decisions stay open.**
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- the input hash check;
- every command and its exit code and duration;
- the determinism result;
- the run facts;
- the queue statistics (step 4) and the queue sha256 values;
- the EvaluateRun output;
- the pairwise comparison;
- the `entityResolution/test` result line;
- every `date` reading.
