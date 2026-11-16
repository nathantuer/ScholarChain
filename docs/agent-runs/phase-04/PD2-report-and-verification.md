# PD2 (hadoop-engineer): R8 cleanups and README job 5 (`MatchCandidate`), report and verification (2026-11-11)

**Agent status:** COMPLETE. 14:39:18 to 15:39:06 EST (about 60 of 180 min). Work order: `work-order-PD2-hadoop-engineer.md`. All writes under `modules/hadoop/**`, by Edit or Write. No core, contract, schema or stable-ID change. No guard blocks.

**Stall:** at about 15:12 the harness watchdog stopped the agent ("no progress for 600s") while it waited for a background notification. The orchestrator found no sbt/java process and no out-of-scope change, and resumed the same agent at 15:22 with instructions to run checks in bounded foreground calls (recorded in the ledger).

## Files

- Created: `jobs/CandidateJobs.scala`, `MatchCandidateSuite.scala` (8 tests).
- Modified: `HADOOP.md`, `BlockingJob.scala`, `JobSupport.scala`, `DblpExtractJob.scala`, `SourceNormalizeJob.scala`, `UnroutedIdentifiers.scala`, `HadoopPipeline.scala`, `HadoopDriver.scala`; tests `BlockingSuite`, `SourceR7Suite`, `RunLayoutSuite`, `SourceJobPolicySuite`, `LocalSampleRun`.

## Items

| Item | Change | Tests |
|---|---|---|
| 0 R8-MINOR-1 | Job 4 reducer streams rejects (already offset-ordered by the secondary sort) | R8-MINOR-2 test |
| 0 R8-MINOR-2 | Job 4 `SCHEMA_FAILURE` path tested (invalid mention line; a work without a computable `sw1:`) | BlockingSuite "R8-MINOR-2: …" |
| 0 R8-MINOR-3 | Streaming report read; driver keeps the 10 largest; `counters.json` gains `oversizeBlockCount`, `oversizeBlocksReport` | BlockingSuite "R8-MINOR-3: …" |
| 0 R8-MINOR-5 | `diagnosticLine` per job, both calling `boundedMessage` | SourceR7Suite "R8-MINOR-5: …" |
| 0 NIT-2 | `primary_location` exclusion requires a non-empty `locations`; real sample unchanged (26) | SourceR7Suite "R8-NIT-2: …" |
| 0 NIT-3, NIT-4 | Docs; independent key selection in the recomputation | existing pipeline test |
| 1 Design note | HADOOP.md "Job 5: candidate feature construction" | — |
| 2 Jobs | `candidate-member-join` (reduce-side join by entity; at most 3 profile parts held), `candidate-pair-features` (per sub-block; at most max-block-size members; one occurrence per pair with `mc1:` and features), `match-candidates` (by `candidateId`; union of sorted distinct block keys; core validator before write; curated `match-candidates`) | MatchCandidateSuite |
| 3 Tests | Features, omission, decision-word vocabulary, one pair from two blocks → one candidate, pipeline recomputation and validator, reconciliation with job 4, byte-identical rerun | MatchCandidateSuite (8) |
| 4 Wiring | Jobs 7-9 in `HadoopPipeline`; `LocalSampleRun` | RunLayoutSuite, SourceJobPolicySuite |

**Feature set `hadoop-preliminary-features-v1`:** MENTION_MENTION: sameSource, blockKeyCount, normalizedNameEqual, nameTokenJaccard, orcidEqual, sameWorkId, yearDistance. WORK_WORK: sameSource, blockKeyCount, normalizedTitleEqual, titleTokenJaccard, yearDistance, workIdEqual, doiEqual. Missing inputs → feature omitted and counted; map never empty; no scores, weights, thresholds or decision words. `MENTION_PERSON_RECORD` deferred (no curated person-record output).

## Sample run (agent, `LocalSampleRun` twice, same run ID, reduce tasks 2, max 50, `chunk-sorted-v1`)

- Job 4 identical to PD1: 145 439 implied = 65 939 emitted + 79 500 not emitted; 29 oversize blocks.
- `candidate-member-join`: INPUT 8429; BLOCK_REFERENCES 3155 = MEMBERS_JOINED 3155; MEMBERS_WITHOUT_RECORD 0; PROFILE_CONFLICTS 0.
- `candidate-pair-features`: SUB_BLOCKS 160 (= job 4 BLOCKS_WRITTEN); PAIR_OCCURRENCES 65 939 (= job 4 EMITTED).
- `match-candidates`: 65 939 in = CANDIDATES_WRITTEN 12 492 + DUPLICATE_PAIRS_MERGED 53 447 + rejected 0. MENTION_MENTION 1386, WORK_WORK 11 106.
- Feature omissions: MENTION_MENTION.orcidEqual 1377, yearDistance 92; WORK_WORK.doiEqual 4022; others 0.
- Determinism: 177 of 178 data files byte-identical; `counters.json` identical after replacing the run directory names; run manifest not compared (start time).
- Caveat (agent): the sample runs preceded the `_SUCCESS` fix for two `_work` directories; not repeated.

## Assumptions and risks (agent)

- Feature names, `hadoop-preliminary-features-v1`, and the working formats `feature-profile-v1`, `candidate-member-v1`, `candidate-pair-v1` are hadoop-owned (§5.3 note, §8.1).
- OpenAlex and Crossref mention years are omitted (`MentionAuthorship` exists for DBLP only).
- A profile conflict drops that part's features rather than choosing one.
- Candidates inherit job 4's oversize loss; no coauthor, venue or affiliation features yet.
- PipelineSuite takes about 367 s; the full check about 701 s.

## Agent's test results

`sbt -batch check` (second attempt; the first failed 3 suites on the missing `_SUCCESS`, fixed): exit 0; core 328, hadoop 148, tests 16, Python 275; markTestRun `inputs-sha256=0ab3d6d3e2f5d516fd60afd41beff576707fc8238582ae5af80d49fb94a23128 over 260 relevant files`.

## Orchestrator verification (§8.2)

- Timer stopped. No sbt or java process left. No change outside `modules/hadoop`, `modules/core` (same 15 entries as before PD1) and `docs/agent-runs`.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-pd2.log 2>&1`: **exit 0** (observed, 15:40 to about 15:51 EST). core 328, hadoop 148, tests 16, Python 275, all passed. markTestRun `wrote … inputs-sha256=0ab3d6d3e2f5d516fd60afd41beff576707fc8238582ae5af80d49fb94a23128 over 260 relevant files`, equal to the agent's hash.
- PD2 accepted as verified COMPLETE, pending review R9 (`work-order-R9-code-reviewer.md`).
