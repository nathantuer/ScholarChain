# Re-review R-ER-E2a-3 (code-reviewer, read-only), 2026-11-18

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 0 MINOR, 4 NIT, 1 INFO. None blocks Phase 5 acceptance (reviewer's classification).

The reviewer relied on the orchestrator's check: exit 0, ER 555, marker `0ef7c5de…0be53` over 385 files.

## Verified

1. **Cells.** The weighting cells are (primary stratum, band) for every classified candidate and partition the candidates (`ReviewQueue.scala:338-378`; the harness re-checks at `Evaluation.scala:263-278`). Quota round robin takes a hash-order prefix of each band bucket (`:315-320`), including the `none` bucket. Fill's global cutoff keeps each cell a lowest-hash prefix. The real generator is tested at `KnownPopulationSuite.scala:108-119`.
2. **Selection unchanged.** The selection code (`ReviewQueue.scala:348-358`, `:379-392`) matches `LegacySelection.scala:57-87` token for token. The cell code only reads the selection. The equivalence test covers 5 inputs (`ReviewQueueSuite.scala:183-205`). *Limit:* the module is untracked, so the frozen copy's fidelity to the old code cannot be proven. It agrees with R-ER-E2a-2's description, and it shares the helpers `join`, `bandOf`, `sampleHash`, `splitOf` and `itemIdOf`.
3. **Known-population test.** It exercises the real generator, `QueueRun`, `Labels`, the join and the report (`KnownPopulationSuite.scala:122-197`), and checks equality to within 1e-9. It would fail under per-stratum weighting or the old single fill cell.
4. **NOT EVALUABLE and uncovered cells.** NOT EVALUABLE (band `none`) cells are excluded from W and from `coveredPopulation`, and are reported with their counts. Uncovered cells are still reported (`Evaluation.scala:465-485`, `502-503`, `661-675`).
5. **Fail closed.** FULL and PARTIAL both fail closed with exit 1 and nothing written when the manifest is missing, invalid or mismatched (`EvaluateRun.scala:145-177`). The queue sha256 is checked first, and MinTestRows = 200 is applied after the join.
6. **Smaller findings.** MINOR-2 (`assert` at `EvaluateRunSuite.scala:232`) and NITs 1–4 are done. The documentation and `WeightedNote` agree, and nothing claims an unbiased estimate.
7. **Labels and isolation.** No labels path exists. The leakage guards are intact, and there are no network, AWS or model calls.
8. **Scope.** Nothing outside scope was found in the module.

## NITs (all: blocks Phase 5 acceptance = no)

- **NIT-A.** ER.md:2094-2100 states the join difference in one direction only, and "never a misjoin onto another item" overstates it. Edge case: a decision cites an unsealed `mc1:` first and a sealed one second (`ReviewQueue.scala:303` against `Evaluation.scala:340`). The result is an exclusion or a refusal, never mis-weighting.
- **NIT-B.** Labeled test items in NOT EVALUABLE cells are counted under `exclusions.testLabelsWithoutDecision` even when the harness found a decision (`Evaluation.scala:503, 525`). No separate exclusion count exists for them.
- **NIT-C.** ER.md:2059-2062 says "When it is present…", which wrongly implies the label manifest is optional.
- **NIT-D** (pre-existing). The scaladoc at `ReviewQueue.scala:324-325` says undecided candidates enter only through fill. Undecided hard-case candidates can also take hard quota slots, which is tested at `ReviewQueueSuite.scala:118-124`.

## INFO

The owner's report was not archived before the review. It is now archived in `ER-E2aR2-report-and-verification.md`.

## Question for the human (non-blocking; predates this order)

Undecided hard-case candidates can take hard-stratum quota slots (`ReviewQueue.scala:316-317, 350`). They are sampled but NOT EVALUABLE, so they spend labeling effort without counting toward the 200 rows. Accept this, or address it in a later order?
