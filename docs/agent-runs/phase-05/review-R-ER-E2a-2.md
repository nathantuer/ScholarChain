# Re-review R-ER-E2a-2 (code-reviewer, read-only), 2026-11-18

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 1 MAJOR, 2 MINOR, 4 NIT.

The reviewer relied on the orchestrator's check: exit 0, ER 549, marker `f425301c…fd46` over 383 files.

## Verified correct

- **Partition and population total.** The cells partition the candidates, and `fill` no longer counts any candidate twice.
- **Weights.** The w_c and m_c arithmetic is correct. Uncovered cells are listed and excluded from W.
- **MINOR-1 (H19 Q2).** FULL cannot be written with fewer than 200 evaluated rows. `MinTestRows = 200` is a single constant that cites the README.
- **Q3.** A missing manifest without `--partial` is exit 1. An invalid or mismatched manifest is exit 1 even with `--partial`. Nothing is written on refusal.
- **Q4.** The flag is required, and a malformed hash is exit 2. `queue-manifest.json` is hashed before `strata.jsonl` is touched. A mismatch is exit 1, and nothing is written.
- **MINOR-2, MINOR-3, MINOR-4 and NITs 1–5.** All met, with no new silent misjoin.
  - Lowering the LeakageGuard floor does not materially weaken the guard.
- **ReviewQueue.** No regression in the quotas, target, strata, split, item ID or order. Band and stratum appear only in sealed files.
- **Policy.** No labels path exists, and the tests use temporary directories only. PROPOSED markings are present. The wording no longer says "inclusion-weighted".

## MAJOR-1: the single fill cell is not an equal-probability cell (band bias moved, not corrected)

- **(a) Truncated leftovers.** Each quota (stratum, band) takes a hash-order prefix, then `fill` takes the globally lowest hashes among all leftovers (`ReviewQueue.scala:347-355`).
  - A leftover's chance of being drawn therefore depends on its cell's cutoff, and is about zero for most of the population.
  - In the default design, fill has about 15 slots (300 − 285 for the quotas).
- **(b) Undecided candidates are hidden inside fill.** `<kind>|undecided` candidates belong to the fill population but can never produce a row.
  - They inflate w_fill and are counted in `coveredPopulation`, which contradicts "no cell is dropped silently" and the missing-at-random assumption.
- **Effect.** The quota picks get roughly equal weights, so their band over-sampling is not corrected. Fill is uncovered, which leaves the band-biased picks, or it is dominated by a few heavily weighted rows.
  - The test "band over-sampling is corrected" (`EvaluationSuite.scala:312-329`) builds its cells by hand and never exercises the generator.
- **The justification is wrong.** ER.md:1927-1929 says one fill cell "matches how it samples". In fact, within each (primary stratum, band), the quota and fill items together form the lowest-hash prefix of that cell, which is an equal-probability draw under the hash-as-random assumption.
- **Suggested repair:**
  - Use the weighting cell (primary stratum, band), with available = members and sampled = all queue items in that cell (quota or fill).
  - Record each fill item's primary stratum and band in sealed `strata.jsonl` only.
  - Undecided candidates then form their own uncovered cells, which are reported.
  - Add a generator-driven test with dense and sparse bands plus undecided candidates.
- **Minimum, if the human keeps the current design:**
  - move undecided candidates out of fill's covered population and report them as uncovered;
  - correct ER.md:1927-1929;
  - add the truncation caveat to the JSON `WeightedNote`;
  - rename the test.

**Orchestrator spot check:** fill takes the global lowest hashes among leftovers after the quota prefixes, and the fill cell's population is `classified.size - picked.size`, which includes undecided candidates (`ReviewQueue.scala:347-374`). Confirmed.

## MINOR

1. **The JSON `WeightedNote` and ER.md disagree.** The note omits the truncation caveat. Neither mentions the undecided candidates. `coveredPopulation` is overstated. This is resolved by the MAJOR-1 repair.
2. **The MINOR-1 runner test uses `assume`** (`EvaluateRunSuite.scala:218`), so it could be skipped instead of failing. Change it to `assert`.
   - **Orchestrator check:** it was not skipped in either run. `er-e2ar-test.log` and `orch-er-e2ar-check.log` both report `EvaluateRunSuite … 0 failed, 0 ignored, 12 total` and `Passed: Total 549 … Passed 549`.

## NIT

1. The generator and the harness join decisions differently (`ReviewQueue.scala:300-305` against `Evaluation.scala:328-354`). The result is an exclusion, not a misjoin. The generator join was out of scope for this order.
2. The `QueueRun.scala:99-102` scaladoc omits `band`.
3. `Labels.scala:26-27, 45` still calls the label manifest "optional".
4. LABELING.md:131-133 still says "200 non-UNSURE test labels", and it never tells the labeler that FULL needs a `labels-manifest.json`.

## Questions for the human

- **Q1 (H19 Q1, follow-up):**
  - (a) Post-stratify by (primary stratum, band), with fill items assigned to their primary cell.
  - (b) Keep the census plus one fill cell, move undecided candidates out as uncovered, and correct the documentation.
  - (c) Per-stratum figures only, with no pooled weighted estimate (H19 option iii).
- **Q2:** Should `<kind>|undecided` candidates be excluded from the weighting population and reported only as "not evaluable"?
- **Q3:** `--partial` without a label manifest is allowed and labeled UNVERIFIED (PROPOSED). Confirm it or forbid it.
