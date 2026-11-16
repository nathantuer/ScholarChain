# B2 (hadoop-engineer): R1 repairs, report and orchestrator verification (2026-11-08)

**Agent status:** COMPLETE. Started 20:43:28 and finished 21:32:28 CST (about 49 minutes; the harness reports about 50) against a 2-hour hard budget. One progress note at about 47 minutes, removed at the end; I confirmed `HADOOP.md` has no "B2 progress" heading left. All timers stopped.

## Changes (all in `modules/hadoop/**`, 14 modified files and 1 new: `RejectProvenanceSuite.scala`)

| R1 | Status (agent) | Summary | Tests named |
|---|---|---|---|
| MAJOR-1 | Fixed | End tag read byte by byte, counted against `maxRecordBytes` (too long becomes OVERSIZE); look-ahead at most 16 bytes; a 0-byte read throws instead of spinning | 3 scanner tests under a 60 s `munitTimeout` (70,000 spaces; oversize; 0-byte stream) |
| MAJOR-2 | Fixed | One `SourceWorkAttributes` per retained work, P4-l rules, validated by core; job 1 writes it to `_work`, job 2 re-keys it by `sourceWorkId` and it is promoted to `curated/source-work-attributes/…`. Values core refuses are left out and reported as the `INVALID_ATTRIBUTE` diagnostic; each `url` after the first is `EXTRA_URL` | Parser 3 tests; Pipeline (b) count = retained works = 18; (e) determinism |
| MINOR-4 ORCID | Fixed per human | Work kept; `orcid = None`; `UnsupportedIdentifier` `INVALID_FOR_NAMESPACE`, `fieldPath author[i].orcid` (0-based), DBLP provenance. A blank ORCID becomes the `BLANK_ORCID` diagnostic (core requires a non-blank raw value) | Parser and Pipeline (c) |
| MINOR-4 mdate | Fixed per human | Work kept; `sourceModified` unset; a `field-diagnostic-v1` line in `reports/hadoop/run=R/field-diagnostics/` with source, snapshot, run, input URI, locator, record ID and raw value; counters. Not an `UnsupportedIdentifier` | Parser and Pipeline tests |
| MINOR-5 | Fixed | `.gz` made inside the test; output, counters and manifest equal the uncompressed run, compared per directory | Pipeline MINOR-5 |
| MINOR-1 | Fixed | Uses core `PairConsolidation.mergeProvenance`; copy deleted | existing |
| MINOR-2 | Fixed | Rejects from jobs 2 and 3 carry the real input URI, line-offset locator, and source and snapshot from the path; no hard-coded DBLP | `RejectProvenanceSuite` (3) |
| MINOR-3 | Fixed | New hadoop policy `dblp-snapshot-conflict-v1`: a key whose snapshots would give different teams is rejected in every snapshot (`SNAPSHOT_CONFLICT`), so no work is written without its team | Pipeline MINOR-3 |
| MINOR-6 / G2-5(a) | Fixed (documentation) | `HADOOP.md` "Hadoop-owned directories": `rejects/`, `reports/`, `_work/`; not Spark inputs; retention; only humans delete | — |
| NIT-1, 2, 3 | Fixed | Structural reject reason; probe directory deleted; common-name fixture used in tests; compressed `getProgress` | NIT-3 untested |

**Hadoop-owned format changes (human review requested by the agent):**
- `reject-v1` gains `SNAPSHOT_CONFLICT` and retires `INVALID_ORCID` and `MALFORMED_MDATE`;
- new `field-diagnostic-v1`, with codes `MALFORMED_MDATE`, `INVALID_ATTRIBUTE`, `EXTRA_URL` and `BLANK_ORCID`;
- job 1's shuffle key changed (part-file assignment differs, logical output does not);
- job 2's input count now includes the attribute lines.

**Agent note:** CONTRACTS §5.6 says `UnsupportedIdentifier` is "written by job 2/3". It now also comes from job 1 (the MINOR-4 decision). This is a text-only gap for domain-engineer; it did not block the work.

## Guard block (reported by the agent)

A combined grep/awk/sed and git command was blocked: "Bash command could write, move, or delete .claude/.last-test-run …". The agent infers it is the B10 class (the sed ANSI pattern `\x1b\[[0-9;]*m`). It was not retried; separate plain commands were used for the remaining read-only checks.

## Local sample run (agent's; output in scratchpad `samplerun/out`)

- **dblp-extract:** INPUT 316; ACCEPTED 286; REJECTED 26; DUPLICATE 4; CONFLICT 2; UNSUPPORTED_IDENTIFIERS 2. Was 284 accepted and 28 rejected before, because the ORCID and mdate rejects are now kept.
- **mention-teams:** INPUT 572 (286 works plus 286 attributes); SOURCE_WORK_ATTRIBUTES 286.
- **mention-pairs:** EMITTED_PAIRS 544,227. Largest team 1,000 (499,500 pairs). Pair total unchanged.

## Orchestrator verification

- **Scope:** `find modules/core datasets project build.sbt -newermt '2026-11-08 20:43'` found nothing. Only `modules/hadoop/**` changed (14 modified, 1 new).
- **§8.2:** `sbt -batch check > scratchpad/check-B2-orch.log 2>&1; echo "sbt exit=$?"` gave **`sbt exit=0`**: core 328, **hadoop 44** (was 29), tests 16, Python 275. `markTestRun … inputs-sha256=b37875ef552791f2f344f1adbe033e861a6212c901c286e16a013170175ff4dd over 240 relevant files`, equal to the agent's final value.
- **Not verified by me:** the sample-run counters (the agent's figures); MAJOR-1 behaviour beyond the passing tests.
- **Next:** R2 code-reviewer re-review.
