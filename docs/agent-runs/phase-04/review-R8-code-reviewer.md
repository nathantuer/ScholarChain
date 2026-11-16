# Review R8 (code-reviewer, read-only): PD1, R7 cleanups and README job 4 (2026-11-11)

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 6 MINOR, 5 NIT. No files written; no commands run; inside the 60-minute budget; timer stopped.

## Checks

1. **R7 items:** all fixed, each with a test that would fail on revert (`SourceR7Suite.scala:55-264`), except that the NIT-6 wiring is untested (MINOR-5). The read rules match what the normalizers read. The depth bounds are consistent (strip keeps levels up to 256, the walk stops at 256). The pinned change 21 → 26 is justified (5 primary landing-page DOI URLs moved from silently consumed to counted exclusions); retention sets now include `blocks/`.
2. **Job 4:** reuses core `BlockingKeys` (`BlockingJob.scala:201-213`). Secondary sort is correct for any number of reducers (the partitioner hashes the group prefix only; the grouping comparator skips the vint; no group can contain a tab). The block buffer is bounded at max+1 including duplicates; the reject branch is not (MINOR-1).
3. **P4-9:** both policies are deterministic and documented (`HADOOP.md:873-892`); implied = emitted + not emitted by construction, tested at max, max+1 and 200 003; an unknown policy fails before the manifest.
4. **P4-2:** met. No score or decision, no core contract; outputs only under `_work/`, `reports/`, `rejects/`.
5. **Operations:** counters bounded; `LARGEST_BLOCK_SIZE` merge correct; `DefaultCodec` map-output compression; speculative execution off; report present. The `oversizeBlocks` list is unbounded (MINOR-3).
6. **Determinism and tests:** byte-identical rerun; common-name and giant-team fixtures covered.
7. **Regressions:** none found by reading.

## Findings

| ID | Owner | Finding |
|---|---|---|
| MINOR-1 | hadoop-engineer | The reject group key `R\t<input URI>` puts every reject of one input file into a single reduce call, which `.toVector.sorted` holds in memory (`BlockingJob.scala:495-502`). This breaks the documented memory bound. The sort is redundant; stream instead. |
| MINOR-2 | hadoop-engineer | The job 4 `SCHEMA_FAILURE` reject path is untested (`BlockingJob.scala:397-406, 441`; only rejected = 0 is asserted). |
| MINOR-3 | hadoop-engineer | Every oversize-block report line is loaded into the driver, embedded in `counters.json` and printed (`HadoopPipeline.scala:366-369, 406`; `HadoopDriver.scala:114-119`). Unbounded at DBLP scale; cap it like `largestBlocks`. |
| MINOR-4 | hadoop-engineer; **human** | README:2245 asks for "maximum block size, fallback keys, counters, and a policy". There are no fallback keys: `chunk-sorted-v1` drops pairs in a way unrelated to similarity, and `skip-oversize-v1` drops them all. Does this meet the README, or is a refined fallback key (a Hadoop-defined function under §2.3) required? |
| MINOR-5 | hadoop-engineer | R7-NIT-6: only `boundedMessage` is tested; removing the call in `SourceNormalizeJob.scala:157` or `DblpExtractJob.scala:126` fails no test. |
| MINOR-6 | domain-engineer | `modules/core/src/test/resources/config/hadoop-local-example.conf:17` names `example-oversize-block-policy`, which now fails pipeline setup; change it to `chunk-sorted-v1`. |
| NIT-1 | hadoop-engineer; human | With `funders` non-empty and no `awards`, `grants[].award_id` is counted EXCLUDED, although no routed field carries it (`UnroutedIdentifiers.scala:305-310`). |
| NIT-2 | hadoop-engineer | With `locations` an empty list, the `primary_location` URLs are excluded as "a copy of a locations[] link", which is false; untested (`UnroutedIdentifiers.scala:197-198, 293-304`). |
| NIT-3 | hadoop-engineer | Stale docs: the pipeline Scaladoc omits `candidate-blocking` (`HadoopPipeline.scala:82-103, 175-179`); `HADOOP.md:812` still says `grants` is "excluded". |
| NIT-4 | hadoop-engineer | The "independent" recomputation reuses `BlockingJob.mentionKeys`/`workKeys` (`BlockingSuite.scala:244-252`); key selection is pinned only by the unit tests. |
| NIT-5 | hadoop-engineer | The determinism test reruns only job 4 on the first run's curated files; acceptable and documented (`HADOOP.md:925-927`). |

## Not verified by the reviewer

Test execution (relied on the orchestrator's §8.2 run); the `LocalSampleRun` numbers (arithmetic consistent); that the local runner actually ran 2 reducers; real heap use at 200 003 members; diffs (no git).

## Orchestrator disposition

- **README job 4 accepted** for Phase 4 progress under existing contracts, subject to the human's answer on MINOR-4.
- MINOR-1, -2, -3, -5 and NIT-2 to NIT-4 go into the next hadoop-engineer work order (PD2, item 0). NIT-1 is changed only if the human agrees (exclusion-list item).
- MINOR-6 goes to domain-engineer as a one-line follow-up, dispatched separately when no other editor runs.
- MINOR-4 goes to the human.
