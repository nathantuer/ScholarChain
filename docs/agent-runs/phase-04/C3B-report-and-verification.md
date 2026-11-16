# C3B (hadoop-engineer): finish C3 from the partial state (human Option A), report and verification (2026-11-11)

**Agent status:** COMPLETE. 10:30:55 to 10:55:19 EST (about 25 of 150 min). Work order: `work-order-C3B-hadoop-engineer.md`. Partial C3 code kept: `OpenAlexNormalizer.scala` and `CrossrefNormalizer.scala` compiled unchanged. No guard blocks. No core, contract or stable-ID change.

## Files

- Created: `SourceR4Suite.scala` (11 tests), `SourceJobPolicySuite.scala` (10 tests).
- Modified:
  - `SourceRecords.scala`: `NotPreservedCounters`;
  - `Common.scala`: `Counters.IdNotPreservedGroup`, `Envelope.notPreserved`;
  - `SourceNormalizeJob.scala`;
  - `HadoopPipeline.scala`, `HadoopDriver.scala` (NIT-1);
  - `HADOOP.md`;
  - `SourceNormalizerSuite.scala` and `SourcePipelineSuite.scala`: expectations changed by design. The relation path `relation.has-preprint[0].id` became `relation.has-preprint[].id`, and the diagnostic is now one line per record and field pattern.

## Items (all done; test names in the agent report)

| Item | Done | Tests |
|---|---|---|
| R4-MAJOR-1 | Invalid values become `UnsupportedIdentifier` `INVALID_FOR_NAMESPACE`. Valid unheld values give one diagnostic per record and pattern (`RELATED_WORK_ID_NOT_PRESERVED`, `SUPPORTED_ID_NOT_PRESERVED`) and the counter group `ScholarChain.IdNotPreserved`: at most 16 names, longest 56 characters. HADOOP.md table complete, including `reference[].DOI`. | SourceR4Suite (6), SourceJobPolicySuite (1) |
| R4-MAJOR-3 | Abstract keys stripped at any depth; an unparsable line is cut before the first `"abstract` or `\u` (documented residual). | SourceR4Suite (2), SourceJobPolicySuite (1) |
| R4-MAJOR-2 | Covered: the KeyPolicy merge, `SNAPSHOT_CONFLICT`, rekey `RECORD_CONFLICT`, unlisted-input fail-fast (both mappers), the three reject codes, `BLANK_IDENTIFIER`/`IDENTIFIER_DIFFERS`/`UNEXPECTED_SHAPE`. No defect found. | SourceJobPolicySuite (6), SourceR4Suite (3) |
| R4-MINOR-3 | Job 2 retention: no `_temporary`; report and reject lines equal their counters. | SourceJobPolicySuite (1) |
| NIT-1, NIT-4, NIT-6 | Comments fixed; reason bounded; the real Phase 3 samples tested (input 10 = accepted 10). | SourceJobPolicySuite "R4-NIT-6 …" |
| NIT-3 | Left unchanged (human) | — |

## Sample run (agent, `LocalSampleRun`, exit 0)

- **`source-normalize`:** unchanged from C2: INPUT 37, ACCEPTED 22, REJECTED 15, CONFLICT 2. The new output is FIELD_DIAGNOSTICS 12 (RELATED_WORK_ID_NOT_PRESERVED 11, SUPPORTED_ID_NOT_PRESERVED 1).
- **IdNotPreserved:**
  - `CROSSREF:relation.*[].id` 1;
  - `OPENALEX:authorships[].author.observed_orcids[]` 2;
  - `OPENALEX:referenced_works[]` 113;
  - `OPENALEX:related_works[]` 50.
- **`source-rekey`:** unchanged from C2.

## Agent's test results

`sbt -batch check` exit 0: hadoop 88, core 328, tests 16, Python 275; `inputs-sha256=57f2bbc2…727ca6` over 252 files.

## Risks and open items

- The not-preserved `rawValue` is cut at 1000 characters; the full count is in the counters only. Per-value preservation waits for CP (a)/(h).
- Abstract text under a non-`abstract` key in an unparsable line is not recognised (pinned by a test).
- R4-MINOR-1 is confirmed by a test: after a rekey `RECORD_CONFLICT` on institution I9, mentions still reference I9.
- R4-MINOR-2, MINOR-4 and NIT-3 remain with the human. The cause of the C3 overrun is unverified.

## Orchestrator verification (§8.2)

- Timer stopped (TaskStop). No sbt or java process left behind. One `caffeinate -t 300`, not started by the orchestrator, ends on its own.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-c3b.log 2>&1`: **exit 0** (observed, finished about 11:02 EST). core 328, hadoop 88, tests 16, Python 275, all passed. markTestRun `inputs-sha256=57f2bbc2196f274e7adf3d4dbd325595f4fdf3e0873f13f35d9e8b1888727ca6 over 252 relevant files`, equal to the agent's.
