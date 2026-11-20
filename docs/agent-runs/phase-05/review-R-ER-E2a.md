# Review R-ER-E2a (code-reviewer, read-only), 2026-11-18

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 1 MAJOR, 4 MINOR, 5 NIT.

The reviewer relied on the orchestrator's check: `sbt -batch check` exit 0, ER 532 passed, marker `cdf592cd…ea14` over 383 files.

## Verified correct (summary)

- **Estimator arithmetic.** Wilson values were recomputed by hand. Kish n_eff, precision, recall, F1, coverage, abstentions and the 4×2 confusion matrix are correct, and only test-split rows are used.
- **Split and item ID.** Both are recomputed from the candidate ID. The input refusals are complete: strata sha256, queueVersion, duplicate item IDs, strata counts, unknown item IDs, foreign run ID, changed parts.
- **Refusal gate.** The threshold is 200. The gate runs before decisions are read. Exit codes 0–5 match the docs. The output write is atomic and happens last. Output under a `labels` path is refused.
- **Label reader.** It reads only. The "directory unchanged" test is real: it compares name, sha256 and modification time.
- **Leakage guards.** Neither scan can pass vacuously: the class scan has a positive control, and the source scan requires the named packages. Together they meet parent deliverable 4, bullets 1–3.
- **QueueRun.** The set of exit codes is unchanged. Two changes are intended: a non-empty output with broken inputs now exits 3 instead of 1, and a non-ASCII real path exits 3.
- **Policy compliance.** There is no labels path or label file. Synthetic labels exist only in temporary directories. The pending decisions are marked PROPOSED. NITs 1, 2 and 4 are fixed.
- **Claims checked.**
  - 35 new tests: confirmed.
  - An ambiguous pair fallback is refused: confirmed.
  - NIT 3 has no dedicated test: confirmed.
  - The class scan skips TASTy files: confirmed.
  - An uncited misjoin is undetectable: partly wrong (MINOR-3).

## MAJOR-1: the weights are not inclusion weights

ER.md:2069 calls the weighted figures "inclusion-weighted", and the only limitation it states is missing at random. In fact they can be biased even when labeling is complete. There are three causes:

- **(a) The weights use the wrong count.** `w_s = available_s / sampled_s` (`Evaluation.scala:33-34`) counts dev and test items, but the rows used are test-only, labeled, non-UNSURE and decided. This can be fixed inside `eval/` with `w_s = available_s / m_s`, where m_s is the number of rows used in the stratum.
- **(b) Inclusion is unequal within a stratum.** Each stratum picks round robin over score bands (`ReviewQueue.scala:280-285`), so a sparse band is over-sampled compared with a dense one.
- **(c) Part of the population is counted twice.** A quota stratum's `available` counts its leftovers beyond the quota, and `fill`'s `available` counts the same leftovers again (`ReviewQueue.scala:324-327`).

The code follows work-order item 4 to the letter. The defect is that the result is presented as a population estimate.

The minimum repair:
- fix (a);
- either fix (b) and (c), or drop the "inclusion-weighted" wording and document (b) and (c) as known biases;
- add a test in which unequal fractions across strata change the estimate.

**Orchestrator spot check:** (b), (c) and the weight formula were confirmed in the code at the cited lines.

## MINOR

1. **FULL can be issued with fewer than 200 rows evaluated.** The gate counts labels before the decisions are joined, and undecided `fill` items are dropped afterwards (`EvaluateRun.scala:130-136`; `Evaluation.scala:360-361,377`). Fix: re-check the row count after the join, or mark the report, and add a test.
2. **Two QueueRun behaviour changes have no test.** These are NIT 3 (the real-path ASCII refusal, `QueueRun.scala:174-176`) and NIT 1 (exit 3 when the output is non-empty and the inputs are unreadable, `:445`). EvaluateRun's real-path check for an output inside the labels directory (`EvaluateRun.scala:84-88`) is also untested.
3. **ER.md §16.2 overstates what cannot be detected.** The pair fallback also runs for decisions that cite an unsampled `mc1:` ID, and a cited join is never checked against the item's pair. Fix the code, or correct the sentence.
4. **`pathOf` maps a missing or unknown path to `probabilistic`** (`Evaluation.scala:282-287`), contrary to ER.md rule R1. It should refuse the decision or report the path as `unknown`.

## NIT

1. In the `weighted` blocks, the confusion counts and abstentions are unweighted. Label them as such.
2. LABELING.md:124-125 says UNSURE labels are reported "by kind and split". The harness does not report them by kind.
3. Two scaladocs are out of date: EvaluateRun exit 1 (write failures) and QueueRun exit 3 (the real-path ASCII refusal).
4. The source scan's positive control does not plant a reference. Its floor of more than 20 files is tight: 21 are scanned today.
5. §16.6 does not reference parent deliverable 4 bullet 4 (policy rationale; tuning only on dev with a new policy version).

## Questions for the human

- **Q1 (O21 Q4), the estimator:**
  - (i) Per-stratum test weights `available_s / m_s`, with the band and `fill` biases documented as limitations.
  - (ii) The generator records per-(stratum, band) counts, `fill` is defined without double counting, and rows are weighted by cell.
  - (iii) Per-stratum figures only, with no pooled weighted estimate.
- **Q2:** Test labels whose item has no decision. Should they be excluded (as now) or counted as non-accepts for recall? Do they count toward the 200?
- **Q3:** Should a label manifest be required for a FULL report? It is optional today, so deleting it silently turns off tamper detection.
- **Q4:** `queue-manifest.json` is not itself sealed. Should the human record its sha256 when the queue is handed out, and should EvaluateRun require that hash as an argument?

The reviewer also noted that changes outside this order (`modules/hadoop/HADOOP.md`, `datasets/**`) were present in git status and were not reviewed.
