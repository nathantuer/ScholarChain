# HX4 (hadoop-engineer): R20 fixes. Report and verification (2026-11-14)

**Agent status:** COMPLETE, about 32 of 90 min. Work order: `work-order-HX4-hadoop-engineer.md`. Edit/Write only, writes only under `modules/hadoop/**`, no guard block.

The agent ran two temporary revert checks (on `CandidateJobs.scala:620` and on the mention-teams `>` comparison). In both, the new tests failed as intended, and both edits were restored. The orchestrator grepped `CandidateJobs.scala` for probe markers before its own check (result below).

## Files modified (all under `modules/hadoop`)

- `HADOOP.md`
- main: `jobs/RefineJob.scala`, `jobs/JobSupport.scala`, `jobs/MentionTeamsJob.scala`, `jobs/BlockingJob.scala`, `pipeline/HadoopPipeline.scala` (`CandidateJobs.scala` was restored to its prior text)
- tests: `MatchCandidateSuite`, `RefineSuite`, `BlockingSuite`, `HP3CarryOverSuite`, `TestSupport`

## Items

| Item | Result | Tests |
|---|---|---|
| 1 W2-MINOR-1 | `DUPLICATE_MEMBERS_MERGED == 0` is asserted on the shared chunk-sorted and refine runs, and refine `DUPLICATE_ENTRIES == 0` on the refine run. The crafted job 5b run now includes a duplicated member: merge counted 1, no self-pair, 6 distinct pairs. **Revert check:** with a plain append, the 3 MatchCandidateSuite tests on the crafted job 5 run fail (agent command 2: "the threshold test and the 3 tests on the crafted job 5 run"). The RefineSuite `== 0` assertion is a tripwire for upstream defects, not a revert check (corrected after R21 M1-MINOR-2 and M2-NIT-2). | MatchCandidateSuite (crafted job 5 tests); RefineSuite "HP3 pipeline …" (tripwire) |
| 2 Old-policy pins | Line counts and sha256 digests pin the blocks, members, pairs and candidates for `chunk-sorted-v1` (shared run, max 40) and `skip-oversize-v1`. The skip blocks equal the chunk-sorted blocks that are not oversize. The digests match across two JVMs. The digests come from the current code, so "HP3 and HX3 did not change the old-policy outputs" rests on indirect evidence: the HP2 counts match and the HX3 policy comparison found no other difference. | BlockingSuite "HX4 item 2 …" and the extended skip test |
| 3 W3-NIT-2 | A team of exactly the threshold size is not oversize in mention-teams and gets coauthor contexts in job 4; a larger team is oversize in both. **Revert check** (`>=` in mention-teams): the test fails. The job 4 call site was not revert-checked. | RefineSuite "HX4 item 3 …" |
| 4 W1-NIT-1 | The refine reducer **fails the task** if level-2 not-emitted would go below 0. This can happen only on duplicated input that job 4 does not produce. | RefineSuite "HX4 (W1-NIT-1) …" |
| 4 W2-NIT-1 | The run manifest records `refine-work-levels` and `refine-mention-levels`. Core's `Validation.mapKeys` accepts them, so there is no contract change. | RefineSuite "HP3 pipeline …" |
| 4 W3-NIT-3 | One threshold reader, `JobKeys.oversizeTeamThreshold`, with **no default**: task setup fails when the key is unset or below 2. Mention-teams used to default to `Int.MaxValue`. The driver always sets the key from core's `HadoopConfig` (minimum 2), so no output changes. | RefineSuite "HX4 (W3-NIT-3) …" |
| 4 Doc NITs and W4 questions | "Per task, summed" wording; the HP3CarryOverSuite comment corrected; `membersWithoutLevel2Key` defined (members of oversize level-1 groups only); a note that counters at zero are omitted from listings | docs |
| 5 | Sample run repeated, because the manifest changed: default policy run twice, 614 files each, 610 byte-identical. The other 4 differ only in the embedded root path. All figures are equal to HX3's (MM 1362, WW 2109, rejects 26/15/11). | archived as `hx4-acceptance-summary.txt` (42 lines, sha256 `38424674…6faf3ffa`) |

## Agent's test results

`sbt -batch check` **exit 0** (467 s by sbt): Python 360, tests 16, hadoop 239, core 384. markTestRun `inputs-sha256=a724e8483bea05be23e6201e0c981ea5105e47f3dd0ef55c368a28c532040da1 over 308 relevant files`.

## Orchestrator verification (§8.2)

- **Pre-check state:** the timer was stopped. No sbt or java process was running. No change outside `modules/hadoop`, `modules/core`, `datasets` or `docs/agent-runs`. No non-build file under `modules/core` or `datasets` is newer than HX3. No probe marker in `CandidateJobs.scala`.
- **Check:** `caffeinate -i sbt -batch check > scratchpad/orch-check-hx4.log 2>&1` gave **exit 0**, observed 22:49:14 to 22:57:07 (host clock now CST; 462 s).
  - Python 360, core 384, hadoop 239, tests 16.
  - markTestRun `inputs-sha256=a724e8483bea05be23e6201e0c981ea5105e47f3dd0ef55c368a28c532040da1 over 308 relevant files`, equal to the agent's hash.
- **Result:** HX4 accepted as verified COMPLETE, pending R21 (`work-order-R21-micro-reviews.md`).
