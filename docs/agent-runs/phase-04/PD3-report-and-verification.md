# PD3 (hadoop-engineer): R9 cleanups and the final Phase 4 sample run, report and verification (2026-11-11)

**Agent status:** COMPLETE. 16:13:15 to about 16:51 EST (about 38 of 120 min). Work order: `work-order-PD3-hadoop-engineer.md`. All writes under `modules/hadoop/**`, by Edit or Write. No core, contract, stable-ID change, and no new job. No guard blocks or permission prompts.

## Files

- Created: `SharedRuns.scala` (test).
- Modified: `HADOOP.md`, `Common.scala`, `BlockingJob.scala`, `CandidateJobs.scala`, `HadoopPipeline.scala`; tests `TestSupport.scala`, `BlockingSuite.scala`, `MatchCandidateSuite.scala`.

## Items

| Item | Change | Tests |
|---|---|---|
| 1 R9-MINOR-4 | Test local runner: up to 4 map and 4 reduce tasks in parallel, 16 MB sort buffer; one shared Phase 4 pipeline run (`SharedRuns.phase4`) for `BlockingSuite` and `MatchCandidateSuite`. Coverage unchanged, including the giant team. `sbt check` 649 s → 386 s. | existing suites |
| 2 R9-MINOR-1 | `candidateJobs` split into package-private `candidateJoin`, `candidatePairs`, `matchCandidates` (same behaviour) | 3 MatchCandidateSuite "R9-MINOR-1: …" tests (schema failures in each job, profile conflict, all parts conflicted, member without record, validator reject) |
| 3 R9-MINOR-2 | `EMITTED_PAIRS` and `CONFLICT_RECORDS` carry the real values in jobs 4 and 5; per-job mapping table in HADOOP.md | BlockingSuite "R9-MINOR-2: …"; extended reconciliation test |
| 4 R9-MINOR-3 | `blockKeyCount` documented as depending on `max-block-size` and the policy (recorded in the run manifest); value and feature-set version unchanged | — |
| 5 NIT-1, -2, -4 | New counter `MEMBERS_ALL_PARTS_CONFLICTED` (no double count); offset-order test of job 4 rejects; reducer memory note | candidate-member-join test; BlockingSuite "R9-NIT-2: …" |
| 6 NIT-3 | Final two-run sample run (below) | — |

Suite times (before → after): PipelineSuite 337 → 226 s; MatchCandidateSuite 111 → 81 s; BlockingSuite 110 → 3 s; total `sbt check` 649 → 386 s.

## Final sample run (agent; `LocalSampleRun` twice, run ID `run1:7f3c2a10-1b2c-4d3e-8f40-5a6b7c8d9ed3`, threshold 100, reduce tasks 2, max-block-size 50, `chunk-sorted-v1`)

- **Determinism:** 362 files each (181 + `.crc`), identical lists; 358 byte-identical. The 4 that differ: `run-manifest.json` (+ `.crc`), only `startedAt`; `counters.json` (+ `.crc`), only the output root path. Every `part-r-*` and `_SUCCESS` is byte-identical.
- **Job 4:** INPUT 4314 = ACCEPTED; REJECTED 0; BLOCKS 4309; written 160; OVERSIZE 29; pairs implied 145 439 = emitted 65 939 + not emitted 79 500; LARGEST_BLOCK_SIZE 193.
- **Job 5:** member join INPUT 8429, BLOCK_REFERENCES 3155 = MEMBERS_JOINED; pair features PAIR_OCCURRENCES 65 939 (= job 4 emitted); match-candidates 65 939 = written 12 492 + merged 53 447 + rejected 0; MENTION_MENTION 1386, WORK_WORK 11 106. Feature omissions: orcidEqual 1377, MENTION yearDistance 92, doiEqual 4022.
- **Largest blocking group:** WORK_WORK `title-token-v1:synthetic`, 193 (18 528 implied, 4578 emitted, 13 950 not emitted).
- **Maximum team size and largest pair expansion:** 1000 (`journals/synthp4giant/Giant24`), 499 500 pairs; 286 teams; oversize teams Giant24 and `journals/synthp4split/S070` (150; 11 175 pairs); mention-pairs EMITTED_PAIRS 544 227.
- Job 4 and job 5 numbers match the PD2 run.

## Risks (agent)

- Suite times vary with machine load.
- The shared run ties two suites to one fixture run.
- Local mode reports `launchedMaps` 0.
- Multi-snapshot profile conflicts are tested only with crafted inputs.
- Heap use not measured.

## Agent's test results

Final `sbt -batch check` exit 0 (386 s): core 328, hadoop 153, tests 16, Python 275. markTestRun `inputs-sha256=fced10f2910d31d26d53ce6ad4fb15c2a5d49d2a7e83516dff48bead58f4ee9a over 261 relevant files`.

## Orchestrator verification (§8.2)

- Timer stopped. No sbt or java process left. No change outside `modules/hadoop`, `modules/core` (same 15 entries) and `docs/agent-runs`.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-pd3.log 2>&1`: **exit 0** (observed, 16:52 to 16:58:40 EST; sbt total 385 s). core 328, hadoop 153, tests 16, Python 275, all passed. markTestRun `wrote … inputs-sha256=fced10f2910d31d26d53ce6ad4fb15c2a5d49d2a7e83516dff48bead58f4ee9a over 261 relevant files`, equal to the agent's hash.
- PD3 accepted as verified COMPLETE, pending review R10 (`work-order-R10-code-reviewer.md`).
