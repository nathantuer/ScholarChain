# Work order ER-E2a: entity-resolution-engineer, evaluation harness core and leakage guards

**Authority:**
- `work-order-ER-E-entity-resolution-engineer.md` (authorized 2026-11-15; H9, H13), deliverables 3 (core) and 4, under its "ER-E2 split" note;
- H17: the gate is met by R-ER-E1-3 APPROVE;
- O21 and O22.

Owner: entity-resolution-engineer, the only editing agent running.

**No labels are created.**
- Never write, pre-fill, suggest or infer a gold label. **Never write any path under `gold-set/labels/`.**
- The harness reads labels **read-only**. Never run the evaluation as if labels existed.
- Synthetic label fixtures live only under a test path clearly named `synthetic`, never under `gold-set/`. They are used only to test arithmetic and are never reported as results.

**No real-data run:** DP-5 blocks it.

## Rules (H16 pattern)

- **Budget: 40 minutes of editing, hard. Stop editing at the limit.**
  - Run `date` at the start and after every 3 edits.
  - Report unfinished items as not done.
- **Validation:**
  - Run only `sbt -batch "entityResolution/test" > <scratchpad>/er-e2a-test.log 2>&1; echo "sbt exit=$?"`, at most twice.
  - **Do NOT run the full check.**
  - Report as soon as the tests pass.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Make no Bash file writes.
  - Tests use temporary directories only, with no repository-relative paths.
- **Off limits:**
  - no network, AWS or dependency;
  - no change to core, `Pipeline.decideAll`, `Clusters.run`, the formulas, the scoring or policy values, or the template and schema resources;
  - no staging or committing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
  - Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text. Use the Read tool.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Scratchpad:** `<scratchpad>`.

## Read first

- The parent ER-E order, deliverables 3 and 4.
- README.md lines 1229-1247 and 2129-2139.
- `review-R-ER-E1-3.md`.
- `decision-register.md`: H13, O21 (especially Q4, stratum weighting) and O22.
- ER.md §15, and the queue code (`review/`), in particular `strata.jsonl` and the sealed manifest's `available` and `sampled` counts.

## Items (priority order)

1. **Label reader** (package `scholarchain.er.eval`):
   - Reads the label CSV or CSVs read-only from a given labels directory, using the strict `Csv.parse`.
   - Validates the header `itemId,label,labelerInitials,labelDate,note`, the labels (MATCH, NON_MATCH, UNSURE), the date format and duplicate item IDs.
   - Checks the label-manifest sha256 if present, for freeze and tamper detection. A mismatch is a refusal.
   - Never writes into the labels directory. Test that its contents are unchanged after a run.
2. **Join and split:**
   - join labels to queue items through the sealed `strata.jsonl` (itemId to candidateId and stratum) and to a resolution run's decisions;
   - **recompute the split from the candidate ID** with the queue's split function (NIT-10), and refuse on any mismatch with `strata.jsonl`.
3. **Refusal:**
   - when no qualifying labels exist, or fewer than **200 non-UNSURE test labels**, print `BLOCKED ON HUMAN LABELING` with the counts (total, by split, by label, UNSURE) and write no metrics;
   - a partial report only behind an explicit flag, clearly marked PARTIAL, with its counts.
4. **Metrics,** per kind (researcher, work) and per path (exact-id, deterministic-bibliographic, probabilistic, llm-adjudicated):
   - confusion matrix of the four outcomes against the label;
   - precision, recall, F1, with the documented treatment: UNRESOLVED and CONFLICT count as non-accepts for recall and are reported as abstentions; coverage = decided ÷ total;
   - the unresolved rate;
   - Wilson 95% intervals;
   - denominators and exclusions.
   - **O21 Q4:** because the sample is stratified on outcome and score band, report **per-stratum** figures and **inclusion-weighted** estimates, with weights = available ÷ sampled per stratum from the sealed manifest. Never present raw pooled precision or recall as population estimates; label any pooled sample figure as such. Document the estimator and its interval method in ER.md, and state that weighted intervals are approximate.
   - The metrics are computed on the test split only for reporting. The dev split is never mixed into the test metrics.
5. **`EvaluateRun`:**
   - arguments: the queue's sealed directory, the labels directory, the resolution run directory, the output directory;
   - writes `evaluation.json` and `evaluation.md` to the output directory, which must not be under any `labels` path (reuse `safeOutput`);
   - documented exit codes;
   - with an empty labels directory, it must print `BLOCKED ON HUMAN LABELING` and exit with the documented code. Test this on a synthetic queue.
6. **Leakage guards** (parent deliverable 4):
   - a test that scans the main sources of the scoring, policy, cluster, decision, adjudication, resolve and review packages: none references `scholarchain.er.eval`, a labels path, or the label reader;
   - also check compiled class dependencies if feasible, for example by reading the class files' constant pools, or document why a source scan is the chosen method;
   - labels exist only on the evaluation path.
7. **R-ER-E1-3 NITs 1–4:**
   - **1:** fix the ER.md exit-3 wording, or move the non-empty-output check before the input reads.
   - **2:** complete the `LABELING.md` allowed-evidence list.
   - **3:** apply the ASCII check to the real path.
   - **4:** mark the duplicate-ORCID and DBLP-suffix cautions as PROPOSED in both `LABELING.md` and ER.md.
8. **Tests** (at least 25 new):
   - reader validation and tamper detection;
   - labels directory unchanged;
   - the split recompute and its mismatch refusal;
   - refusal below 200, and with zero labels;
   - the partial flag;
   - confusion and metric arithmetic on **synthetic** fixtures, including Wilson intervals, the UNRESOLVED and CONFLICT treatment, and coverage;
   - per-kind and per-path separation;
   - stratum weighting arithmetic;
   - test-only reporting, with no dev mixing;
   - the `EvaluateRun` exit codes and the empty-labels message;
   - the output refused under labels;
   - the leakage scan.
9. **ER.md:** a new §16 covering the evaluation harness, the estimators, the refusal rule and the leakage-guard method.

## Report

The §7 report contract, plus:
- the estimator definitions;
- the refusal output on empty labels (synthetic);
- the leakage-guard method;
- an item table with test names;
- the `entityResolution/test` result line;
- the timing.
