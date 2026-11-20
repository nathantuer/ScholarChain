# ER-E2aR2: agent report and orchestrator verification, 2026-11-18

Assembled by the orchestrator. This is not human acceptance.

## Agent report (entity-resolution-engineer), summarized

- **STATUS: COMPLETE.** Editing ran 21:07:14–21:20:22 CST, about 13 of the 40 minutes, with no gaps. The agent's `date` readings: 21:07:14, 21:08:27, 21:09:28, 21:10:15, 21:11:18, 21:12:26, 21:12:55, 21:13:23, 21:14:13, 21:16:15, 21:16:52, 21:17:50, 21:18:31, 21:19:19, 21:19:45, 21:20:06, 21:20:22.
- **Tests.** One `entityResolution/test` run: `Passed: Total 555, Failed 0, Errors 0, Passed 555`, with 0 ignored in every suite. After that run only ER.md and LABELING.md changed; both are Markdown and not relevant inputs under §8.1.
- **Files created:**
  - `src/test/scala/scholarchain/er/review/synthetic/LegacySelection.scala`, a frozen copy of the pre-change selection, written before any generator edit;
  - `src/test/scala/scholarchain/er/eval/synthetic/KnownPopulationSuite.scala`.
- **Files modified:**
  - main code: `ReviewQueue.scala`, `QueueRun.scala`, `Evaluation.scala`, `EvaluateRun.scala`, `Labels.scala`;
  - tests: `ReviewQueueSuite.scala`, `EvaluationSuite.scala`, `EvaluateRunSuite.scala`, `SyntheticEvalFixtures.scala`;
  - docs: `ER.md` (§15.2, §15.5, §16.1–16.5) and `LABELING.md` (old lines 131–133).
- **Cells and estimator.**
  - Cell = (primary stratum, band) for every classified candidate. `available` is the cell's member count, and `sampled` counts quota and fill items alike.
  - The weight is w_c = available_c / m_c, with p = K/W, Kish n_eff, and Wilson at (p, n_eff), which is approximate.
  - NOT EVALUABLE = band `none` cells. They are reported in `notEvaluableCells` and excluded from W and from `coveredPopulation`.
- **Sealed format.**
  - `strata.jsonl` adds `primary`. Fill items carry their real band; `stratum` remains the sampling reason.
  - The manifest's `cells` are now (primary, band) cells. `FillBand` is removed.
  - Any earlier queue must be regenerated. No real queue exists.
- **EvaluateRun.** The numeric exit codes are unchanged. `--partial` without a valid manifest is now exit 1 (it was 5, UNVERIFIED), and nothing is written.
- **Finding table.** MAJOR-1, H20 Q2, MINOR-1, MINOR-2, Q3 and NITs 1–4 are all done, with tests named in the hand-back (summarized in review-R-ER-E2a-3.md).
- **Agent's stated assumptions:**
  - The frozen copy was transcribed from the old code, not taken from an executed old binary.
  - In the current design, the only groups without a quota are the undecided ones.
  - Synthetic rates are 0 or 1 per cell.

## Orchestrator verification

- **Path check.** Exactly the 13 reported files are newer than the work order, all under `modules/entity-resolution/**`. `gold-set/` holds only `queue`, with no labels.
  - Two guard blocks occurred, both the known over-block B3. Neither was retried; the documented workarounds were used.
- **Full check (§8.2).** `caffeinate -i sbt -batch check`: exit 0, 643 s (03:21:27–03:32:24Z).
  - verifyBuildPolicy OK and manifest OK.
  - core 384, tests 34, hadoop 257, ER 555; 0 failed.
  - `markTestRun inputs-sha256=0ef7c5de30c2fb7e59a6ae601e5ad849327a9baa136720f65b5c71d68c60be53` over 385 files.
- **Stall notice.** The agent's "stalled" notice came after its hand-back and is spurious: no module file is newer than the check start.
- **Review.** R-ER-E2a-3: **APPROVE**, with 4 NITs, none blocking (`review-R-ER-E2a-3.md`).
- **ER-E2a status.** It passes verification and independent review at the AI level. Under H20, ER-E2b proceeds.
