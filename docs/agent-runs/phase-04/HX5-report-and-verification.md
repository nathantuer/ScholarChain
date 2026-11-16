# HX5 (hadoop-engineer): R21 fixes. Report and verification (2026-11-15)

**Agent status:** COMPLETE. Used about 32 of 90 min (23:36 to 00:08 CST). Work order: `work-order-HX5-hadoop-engineer.md`.
- Edits with Edit/Write only, and only under `modules/hadoop/**`.
- No guard block.
- One temporary probe `println` was added to read reports and then removed. The orchestrator grepped for leftovers (result below).
- No revert checks were run this round; the agent judged revert sensitivity from the code.

## Files

- Created: test `HadoopDriverSuite.scala`.
- Modified:
  - `HADOOP.md`
  - main: `jobs/RefineJob.scala`, `jobs/BlockingJob.scala`, `jobs/MentionTeamsJob.scala`, `pipeline/HadoopPipeline.scala`, `pipeline/HadoopDriver.scala`, `source/UnroutedIdentifiers.scala`
  - tests: `RefineSuite`, `MentionTeamsMapperSuite`, `BlockingSuite`, `MatchCandidateSuite`, `HP3CarryOverSuite`, `LocalSampleRun`

## Items

| Item | Result |
|---|---|
| M6-MINOR-1 | The `RefineSplitter` merge fails when two copies carry different level-2 key sets. The `n2 < 0` check stays as a backstop for an orphan level-2 entry. Comments and docs now say exactly what each check guards. The review counterexample has a test, with exact counters pinned for the valid form. |
| M3-MINOR-1 | Refined-block report outputs are tested: `counters.json` fields, derived counters, summary lines and their order, and the cap of 10 checked on 1000 synthetic reports. The fold is shared as `RefinedBlockReport.countAndTop`. |
| M4-MINOR-1/2 | HADOOP.md: the `outputs` sentence is narrowed (team-stats reaches the report as `largestTeam`, manifests as `manifestPath`). A key-grammar table is added. Keys are unchanged. |
| M1-MINOR-1 | Test title and class doc reworded: the identities hold by construction, and the real guards are the pins and the checks across jobs. |
| NITs | All addressed except M1-NIT-5, left as allowed. Highlights below. |

NIT highlights:
- The `countAndTop` copies now trim at 4k, so "at most 40" is true.
- `HadoopDriver` rejects unknown and repeated options with exit 2; no script calls it.
- `runUnsafe` refuses a threshold below 2 up front.
- Both job setups are tested against real Hadoop contexts for the threshold key.
- Job 4 `Counters.Duplicate` is asserted.
- A supplementary-character byte-order case is added.
- Merge provenance is a union (tested).
- The label diagnostic wording is fixed.
- The docs gain `maxRecordBytes >= 64`, the `run-manifests` pointer, and the exact-identifiers row wording.

## Output

No curated or report content changed. The default-policy sample was run twice: 610 of 614 files are byte-identical, and the other 4 differ only in the root path. The figures equal HX4: MM 1362, WW 2109, rejects 26/15/11. The run is archived as `hx5-acceptance-summary.txt` (39 lines, sha256 `4535f3cf…895536fd`).

## Runtime

The agent's check took 494 s by sbt and 505 s by the wall clock, against the 500 s target. That target is an orchestrator working target, not a human decision. The Stop hook's own `sbt check` budget is 840 s.

## Agent's test results

`sbt -batch check` exit 0. Python 360, tests 16, hadoop 244, core 384. markTestRun `inputs-sha256=78f99d033dbe8f7a8e461ed34d21bf453e25fe5d4ee1d233361c6dc1f475e6c5 over 309 relevant files`.

## Orchestrator verification (§8.2)

- **Pre-check state:** timer stopped; no sbt or java process running; no change outside `modules/hadoop`, `modules/core`, `datasets` and `docs/agent-runs`; no non-build file under `modules/core` or `datasets` newer than HX4; no `println` left in RefineSuite.
- **Check:** `caffeinate -i sbt -batch check > scratchpad/orch-check-hx5.log 2>&1` gave **exit 0**, observed 00:13:30 to 00:21:17 CST (sbt 457 s, wall clock 467 s).
- **Counts:** Python 360, core 384, tests 16, hadoop 244.
- **Hash:** markTestRun `inputs-sha256=78f99d033dbe8f7a8e461ed34d21bf453e25fe5d4ee1d233361c6dc1f475e6c5 over 309 relevant files`, equal to the agent's hash.
- **Result:** HX5 accepted as verified COMPLETE. It still needs the code-reviewer confirmation after TE1.
