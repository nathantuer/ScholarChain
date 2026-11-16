# PD1 (hadoop-engineer): R7 cleanups and README job 4 (blocking), report and verification (2026-11-11)

**Agent status:** COMPLETE. 13:23:15 to about 14:21 EST (about 58 of 150 min). Work order: `work-order-PD1-hadoop-engineer.md`. All writes under `modules/hadoop/**`, by Edit or Write. No core, contract, schema or stable-ID change.

## Files

- Created: `jobs/BlockingJob.scala`, `BlockingSuite.scala` (12 tests), `SourceR7Suite.scala` (11 tests).
- Modified: `HADOOP.md`, `Common.scala`, `JobSupport.scala`, `SourceNormalizeJob.scala`, `DblpExtractJob.scala`, `HadoopPipeline.scala`, `HadoopDriver.scala`, `UnroutedIdentifiers.scala`, `SourceRecords.scala`, `CrossrefNormalizer.scala`; tests `TestSupport.scala`, `LocalSampleRun.scala`, `RunLayoutSuite.scala`, `SourceJobPolicySuite.scala`, `SourceC5Suite.scala`.

## Items

| Item | Change | Tests |
|---|---|---|
| 0 R7-MINOR-1 | Static consumed patterns replaced by `ReadRule`s (counted as read only when actually read; conditional rules). Skipped copies are documented conditional exclusions (`display_name`, `primary_location.landing_page_url`/`pdf_url`, Crossref `published`). Real OpenAlex sample: `OPENALEX:EXCLUDED` 21 → 26 (5 primary landing-page DOI URLs). | `SourceR7Suite` (4 tests); C5 and policy suite expectations 21 → 26 |
| 0 R7-MINOR-2 | `grants` excluded only when `funders` or `awards` is a non-empty list; otherwise reported as `UNROUTED_IDENTIFIER_FIELD` | 1 test |
| 0 NIT-1 | Whitespace-only key falls back to the holding field (`ids`) | 1 test |
| 0 NIT-2 | Year ranges (1500..2099, non-decreasing) are not ISSN-shaped | 1 test |
| 0 NIT-3 | `Collector.shapedOrUnlabelled` for `funder[].award[]`, `reference[].ISSN`/`ISBN`, trial number | 1 test |
| 0 NIT-4 | Depth bound 256 in `JsonExcerpt.strip` and the backstop walk (deeper → `UNEXPECTED_SHAPE`); a 100 000-level line is handled | 1 test |
| 0 NIT-5 | Documented residual (identifiers under a nested abstract key) | 1 test |
| 0 NIT-6 | `FieldDiagnostic.boundedMessage` caps at 1000 characters in both diagnostic-writing jobs; `field` doc covers backstop patterns and `*` | 1 test |
| 1 Design note | HADOOP.md "Job 4: researcher and work blocking": README-job mapping table, inputs, entity kinds, key functions, key-value contract, secondary-sort partitioning, compression, policies, loss accounting, setup rejection, outputs, reports, counters, residual risks | — |
| 2 Job | `candidate-blocking`: real MapReduce, `GroupPrefixPartitioner` + `GroupPrefixComparator` (secondary sort); reducer streams through pure `BlockSplitter`, holding at most max+1 members. Policies `chunk-sorted-v1`, `skip-oversize-v1`. Outputs `_work/…/candidate-blocking/blocks/` (`candidate-block-v1`, `_SUCCESS`), reports `oversize-blocks`, `largest-blocks`, rejects; `counters.json` gains `largestBlocks`, `oversizeBlocks`; `LARGEST_BLOCK_SIZE` derived by the driver | `BlockingSuite` (12) |
| 3 Tests | Key functions, group prefix, policy at max / max+1 / 200 003 members, duplicate merging; pipeline test (Records, Giant, CommonName, OpenAlex and Crossref Phase 4 fixtures, max 40) against an independent recomputation; determinism (byte-identical rerun); skip policy; unknown policy fails before any output | `BlockingSuite` |
| 4 Wiring | 6th job in `HadoopPipeline` (`JobNames`, policy versions, summary); `LocalSampleRun` takes optional `[max block size] [policy]` | RunLayoutSuite, SourceJobPolicySuite retention updated |

## Sample run (agent, `LocalSampleRun` twice, same run ID, reduce tasks 2, max-block-size 50, `chunk-sorted-v1`)

- INPUT 4314 = ACCEPTED 4314; REJECTED 0. MENTION_RECORDS 4006, WORK_RECORDS 308.
- BLOCK_KEYS 7344 (`name-surname-initial-v1` 4006, `title-prefix3-v1` 308, `title-token-v1` 3030).
- BLOCKS 4309 (= REDUCE_INPUT_GROUPS), SINGLETON_BLOCKS 4188, BLOCKS_WRITTEN 160, OVERSIZE_BLOCKS 29, MEMBERS_IN_OVERSIZE_BLOCKS 2798.
- CANDIDATE_PAIRS_IMPLIED 145 439 = EMITTED 65 939 + NOT_EMITTED_BY_POLICY 79 500. LARGEST_BLOCK_SIZE 193.
- Block sizes: 1: 4188; 2: 29; 3: 40; 4: 8; 5-9: 8; 10-49: 7; 50-99: 18; 100-999: 11.
- Largest group: WORK_WORK `title-token-v1:synthetic`, 193 members (18 528 implied, 4578 emitted, 13 950 not emitted; 4 sub-blocks). Largest mention block: `name-surname-initial-v1:placeholder a` (common-name fixture), 60 members (1770 implied, 1270 emitted, 500 not emitted). Giant team: 1000 singleton blocks.
- Determinism: run B summary identical; all 102 part files byte-identical (`cmp`).

## Assumptions and risks (agent)

- Only core `blocking-keys-v1` functions emitted; coauthor-context, year, venue, affiliation and source keys deferred to PD2 features (documented).
- `chunk-sorted-v1` and `skip-oversize-v1` are new hadoop-owned policy names under §8.1.
- Pair counts are per block, before cross-block de-duplication.
- `chunk-sorted-v1` splits by stable-ID order, so lost pairs are deterministic but arbitrary with respect to similarity.
- Hot keys cause reducer I/O skew (memory stays bounded).
- `modules/core/src/test/resources/config/hadoop-local-example.conf:17` still has the placeholder `"example-oversize-block-policy"`; a driver run with it now fails at setup. Optional domain-engineer follow-up.
- Hadoop suite runtime varies (PipelineSuite 833 s once, 258 s in the check run).

## Guard blocks and harness refusals (agent, not retried)

1. A grep on the check log: `BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4) Route: run the repository test command (sbt check) instead` (B10, `.*`). Read tool used instead.
2. `sleep 240; …` refused by the tool harness; replaced by bounded until-loops, all exited.
3. `timeout 900 sbt …` exit 127 (`timeout` absent on macOS); rerun without it.

## Agent's test results

`sbt -batch check` exit 0 (14:12:37 to 14:20:32): core 328, hadoop 136, tests 16, Python 275. markTestRun `inputs-sha256=341b0b5a3ddec592b64d6a04ad49e6263bf2e2515ab37314eac6f25f02407622 over 258 relevant files`.

## Orchestrator verification (§8.2)

- Timer `bupnn18h4` stopped. No sbt or java process left. No change outside `modules/hadoop`, `modules/core` (same set as before PD1) and `docs/agent-runs`.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-pd1.log 2>&1`: **exit 0** (observed, 14:26 to about 14:33 EST). core 328, hadoop 136, tests 16, Python 275, all passed. markTestRun `wrote … inputs-sha256=341b0b5a3ddec592b64d6a04ad49e6263bf2e2515ab37314eac6f25f02407622 over 258 relevant files`, equal to the agent's hash.
- PD1 accepted as verified COMPLETE, pending review R8 (`work-order-R8-code-reviewer.md`).
