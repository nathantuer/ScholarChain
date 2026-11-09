# Package B: status inspection and orchestrator verification (2026-11-08)

The human asked for a status inspection, with no new long-running dispatch until it is reviewed.

hadoop-engineer ran about 5.3 hours wall clock against a 3-hour budget. It had already **finished and returned** (STATUS: BLOCKED-ON domain-engineer) before the inspection, so nothing was interrupted and nothing was lost. Everything is preserved, uncommitted, under `modules/hadoop/**`.

## Files (untracked, all under `modules/hadoop/`)

`HADOOP.md` (149 lines) plus 11 main and 6 test Scala files and one test resource, 4,090 lines in total:
- `common/Common.scala`
- `dblp/{DblpEntities,DblpRecordScanner,DblpRecordParser,DblpXmlInputFormat}.scala`
- `jobs/{JobSupport,DblpExtractJob,Teams,MentionTeamsJob,MentionPairsJob}.scala`
- `pipeline/{HadoopPipeline,HadoopDriver}.scala`
- tests `{DblpRecordScanner,DblpRecordParser,PairsAndKeys,Pipeline}Suite`, `TestSupport`, `LocalSampleRun`
- `simplelogger.properties`

No file outside `modules/hadoop/**` was changed by package B.

## Real MapReduce (checked in the code)

- `DblpExtractMapper`/`Reducer`, `MentionTeamsMapper`/`Reducer` and `MentionPairsMapper`/`Reducer` extend `org.apache.hadoop.mapreduce.Mapper` and `Reducer`.
- `StableKeyPartitioner extends Partitioner`.
- `HadoopPipeline.scala:419` calls `setNumReduceTasks`, and line 443 calls `job.waitForCompletion`.

## Job status against README Phase 4

| README job | Status |
|---|---|
| 1 DBLP extraction | **Implemented, compiles, and executed through MapReduce** (MR1 `dblp-extract`). **Partially blocked:** `ee` links, url, record type and venue text are parsed and unit-tested, but `WorkRecord` has no fields for them, so they are not emitted. DBLP `www` person records are rejected as `UNSUPPORTED_RECORD_TYPE`, because core has no record for them. **BLOCKED-ON domain-engineer** |
| 6 teams, authorship, pairs | **Implemented, compiles, and executed through MapReduce** (MR2 `mention-teams` and MR3 `mention-pairs`) |
| 2 external normalization | Not started (package C) |
| 3 identifier extraction and join preparation | Not started (package C) |
| 4 bounded blocking | Not started (package D); only the `OVERSIZE_BLOCK` counter is defined |
| 5 deterministic features, MatchCandidate | Not started (package D) |
| 7 partitioned graph export | Not started (package E) |

## Test evidence

- **Orchestrator §8.2:** `sbt -batch check > scratchpad/check-B-orch.log 2>&1; echo "sbt exit=$?"` gave **`sbt exit=0`**:
  - core `Passed: Total 312`; **hadoop `Passed: Total 29`**; tests `Passed: Total 16`;
  - Python 275 OK;
  - `markTestRun: wrote .claude/.last-test-run (inputs-sha256=5f739039d1b4b0391f2f8e38259c861879728b72067d791400b10475fa0f970c over 225 relevant files)`, equal to the agent's value.
- **Hadoop suites:**
  - PipelineSuite, 7 local-runner tests (about 217 s):
    - (a) split boundaries: 16 KiB splits, 14 splits, every record exactly once;
    - (b) counters equal phase4-fixtures.md after the duplicate policy;
    - (c) reject-v1 written and counted;
    - (d) 1,000-author team gives 499,500 pairs and is flagged oversize;
    - (e) determinism: logical equality across run IDs, byte equality for the same run ID;
    - (f) outputs validate against core with provenance;
    - plus two extra tests: real samples with two snapshots, and refusal to reuse a run ID.
  - DblpRecordParserSuite 8, DblpRecordScannerSuite 5, PairsAndKeysSuite 9.
- **Bounded sample run** (scratchpad `local-sample-run/out`, run `c8dc7c53-…`). I inspected it on disk:
  - `_SUCCESS` files are present for all 3 jobs and every curated, reject and report directory;
  - `counters.json`: dblp-extract INPUT 316, ACCEPTED 284, REJECTED 28, DUPLICATE 4, CONFLICT 2, MISSING_KEY 2; TaskCounter MAP_INPUT 316, REDUCE_INPUT_GROUPS 311;
  - I decompressed and counted: **544,227** mention-pair-candidate lines and **284** mention-team lines, matching the reported counters;
  - real data (65 records): 62 works, 63 pairs, largest real team 5. Everything else is synthetic.

## What remains broken or open

1. **BLOCKED-ON domain-engineer:**
   - core has no contract for the DBLP `ee` list, url, record type, venue text, crossref or publtype;
   - no rule derives the `vn1:dblp:` venue key;
   - no record exists for DBLP `www`/homepages person records (package D's `MENTION_PERSON_RECORD` will need one; X2 deferral applies);
   - non-blocking: make `PairConsolidation.mergeProvenance` public (hadoop currently keeps a copy).
2. **Not yet independently reviewed:** package B, together with A4 and A5 (code-reviewer).
3. **Budget overrun:** 5.3 hours against 3 hours. The agent did not stop at its budget.
4. **Risks:**
   - MR3's shuffle volume grows quadratically with team size (the 1,000-author team dominates the 100 s run);
   - nothing tested at real DBLP scale or on EMR;
   - `_work/` staging directories are kept after a run;
   - the local runner reports 0 launched-task counters.

No agent is running. No dispatch until the human reviews this status.
