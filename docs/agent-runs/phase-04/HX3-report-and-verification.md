# HX3 (hadoop-engineer): R19 fixes, year-free work key, acceptance rerun. Report and verification (2026-11-14)

**Agent status:** COMPLETE, about 63 of 150 min. Work order: `work-order-HX3-hadoop-engineer.md`.
- Repository files were changed with Edit and Write only. The scratchpad summary was assembled with shell `cat`, and two Python comparison scripts ran in the scratchpad (read-only comparison of outputs). No guard block.
- One intermediate full check failed (exit 1), and the SubagentStop hook refused once. Cause: an added `MAP_OUTPUT_BYTES` job counter embedded input paths and differed between plain and .gz inputs. It was removed. The agent's final check passed afterwards.
- The agent notes that background-command notifications reported "exit code 0" even when sbt exited 1, so the `sbt exit=` line in the log is authoritative.

## Files modified (all under `modules/hadoop`)

- `HADOOP.md`
- main: `jobs/RefineJob.scala`, `jobs/BlockingJob.scala`, `jobs/CandidateJobs.scala`, `jobs/Teams.scala`, `jobs/MentionTeamsJob.scala`, `pipeline/HadoopPipeline.scala`
- tests: `RefineSuite.scala`, `HP3CarryOverSuite.scala`

## Items

| Item | Result | Tests |
|---|---|---|
| 1 (decision 2) | Work level 1 is now `title-token-pair-v1` (year-free) for token and prefix blocks. Level 2 is `title-token-year-v1` / `title-prefix-year-v1`, used only inside an oversize level-1 group. `chunk-sorted-v1` stays the fallback. A single-token title has no level-1 key; it is chunked under the original key and counted. | RefineSuite "HX3 keys (decision 2) …"; pipeline test asserts written `title-token-pair-v1` blocks |
| 2 (self-pair) | **The self-pair was real and reproduced:** a repeated coauthor key put one member in a level-2 group twice. Fixes: level-2 keys are distinct and sorted; `RefineSplitter` merges equal entries (`DUPLICATE_ENTRIES`); `CandidatePairsReducer` merges a second copy of one entity (`DUPLICATE_MEMBERS_MERGED`). All counters are 0 on the samples. | RefineSuite "HX3 item 2 …" (the reducer guard is tested through its pure helper only) |
| 3 (V1-MINOR-1) | Residual chunk flushed at the first section-1 entry; overflow drained entry by entry; `maxHeld` is the total across buffers. Bound: max+1 entries plus the one being read. | RefineSuite "HX3 item 3 …" (maxHeld = 5 at max 4; HP3 code held 8) |
| 4 (decision 3) | HADOOP.md and the `RefineSplitter` doc state that level-2 EMITTED is a lower bound and NOT_EMITTED an upper bound, with the reason | — |
| 5 (V1-MINOR-3/4) | Counters `COAUTHOR_CONTEXT_BYTES`, `MEMBER_BYTES`, `TOKEN_SIZE_CHARS`. Neither cost restricted (that would need an extra pass); bound and full-scale risk documented | pipeline test |
| 6 (V3-MINOR-1) | The seven HP2 read rules pinned directly; number values at `subject[]` and `affiliation[].name` give no hit | HP3CarryOverSuite "HX3 item 6 …" |
| 7 (V4-MAJOR-1, V2-NIT-1) | All HADOOP.md inventories (reports, directories, `_work`, labels, retention) and the HadoopPipeline graph, numbering and docs updated | new retention test "HX3 item 7 …" |
| 8 (V4-MINOR-1/2) | Job 5 reconciliation includes the refine `PAIR_OCCURRENCES`; memory bound and `blockKeyCount` cover refined keys | — |
| 9 (NITs) | V1-NIT-1 documented; V1-NIT-2: the rule was already the same, now one function `Teams.isOversize`; V4-NIT-1 to 4 fixed | RefineSuite "HX3 item 9 …" |
| 10 | Acceptance rerun (below) | — |

## Acceptance sample run

Parameters: run ID `run1:5a1e3c00-…-000000000003`, threshold 100, 2 reducers, max 50. Full summary archived as `hx3-acceptance-summary.txt`: 998 lines, sha256 `96b7fab6…1311e`, copied from the scratchpad by the orchestrator.

- **Determinism:** the default policy was run twice. Of 614 files each, 610 are byte-identical. The other 4 (`run-manifest.json`, `counters.json` and their `.crc` files) differ only in the embedded root path; after substituting the root they are identical.
- **Policy comparison:** across the two policies, every curated output except `match-candidates` is byte-identical, and so are all rejects of jobs 1-8.
- **Rejects:** dblp-extract 26, source-normalize 15, orcid-normalize 11, others 0.
- **Largest team:** DBLP 1000 (499 500 pairs), OpenAlex 5, Crossref 5. 2 oversize teams, both DBLP.
- **Before refinement:** 4310 blocks, 29 oversize (2800 members, 145 896 implied pairs). Largest: `title-token-v1:synthetic` with 195 members.
- **After refinement:**
  - Level 1: 462 groups, 10 oversize, largest 60.
  - Level 2: 232 groups, none oversize, largest 3.
  - Chunking was not needed; 425 blocks written, largest 50.
  - Emitted 21 542 (level 1 21 066, level 2 476). Not emitted 123 207 (level 1 107 759, level 2 15 448).
  - Identity: 144 749 = 21 542 + 123 207. Repeated 0, so level-2 counts are exact here.

| Policy | MENTION_MENTION | WORK_WORK | Pair occurrences |
|---|---|---|---|
| `refine-then-chunk-v1`, HX3 (year-free level 1) | 1362 | 2109 | 22 689 |
| `refine-then-chunk-v1`, HP3 (year first) | 1362 | 1414 | 5957 |
| `chunk-sorted-v1` | 1387 | 11 243 | 66 096 |

- **Cost (default vs `chunk-sorted-v1`):** job 4 shuffle records 10 186 vs 7362. Bytes are 7.53 MB vs 2.16 MB, about 3.5 times; coauthor contexts are 60 % of that. The token-size map is 77 entries.

## Risks (agent)

- Coauthor contexts are about 60 % of job 4's shuffle, and the token-size map is unrestricted. Neither has been measured at full DBLP scale; that needs an EMR measurement.
- The pair-features guard is tested through its helper, not through a Hadoop run.
- Check runtime: 462 s (an earlier failed run took 493 s).

## Agent's test results

Final `sbt -batch check` **exit 0** (462 s): core 384, tests 16, hadoop 235, Python OK. markTestRun `inputs-sha256=84495e9548422cc6128a15eaeecddf0d70642e4b8b50fea876c51ca133d7c6d3 over 308 relevant files`.

## Orchestrator verification (§8.2)

- Timer stopped. No sbt or java process was running.
- Scope: no change outside `modules/hadoop`, `modules/core`, `datasets` and `docs/agent-runs`. No non-build file under `modules/core` or `datasets` is newer than HP3.
- Full check: `caffeinate -i sbt -batch check > scratchpad/orch-check-hx3.log 2>&1` gave **exit 0** (observed 11:18:01 to 11:25:57 EST; 465 s).
  - Python 360, tests 16, hadoop 235, core 384.
  - markTestRun `inputs-sha256=84495e9548422cc6128a15eaeecddf0d70642e4b8b50fea876c51ca133d7c6d3 over 308 relevant files`, equal to the agent's hash.
- The SubagentStop refusal during the agent's intermediate failed check was cleared by the agent's later passing check and by this orchestrator run, so §8.2 rule 3 does not apply to the final report.
- HX3 accepted as verified COMPLETE, pending R20 (`work-order-R20-sliced-rereviews.md`).
