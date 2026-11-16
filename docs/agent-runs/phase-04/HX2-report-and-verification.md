# HX2 (hadoop-engineer): R16 fixes, report and verification (2026-11-13)

**Agent status:** COMPLETE. 14:19 to 15:05 EST (about 46 of 120 min). Work order: `work-order-HX2-DS5-fixes.md` (HX2). Edit/Write only (no scripted edits reported); writes only under `modules/hadoop/**`; no guard blocks.

## Items (every R16 hadoop finding addressed; two partial)

- **S3-MAJOR-1:** crafted local-runner test of job 3 (6 lines → 2 accepted, 1 duplicate, 3 rejected: 1 SCHEMA_FAILURE, 2 RECORD_CONFLICT; rejects, counters and outputs checked).
- **S4-1:** DBLP `ee` carrier match via `regionMatches(true, …)`; tested with `httpſ://doi.org/…`.
- **S1-3b/S1-3a:** `RECORD_PATH_MISMATCH` keyed by file location (iD-keyed: MALFORMED_DOI, NAME_NOT_PUBLIC, SCHEMA_FAILURE); tests that it cannot knock out a valid record and that the job writes the masked excerpt.
- **S3-MINOR-1, S3-NIT-1, S3-NIT-2, S4-7:** Crossref relation IDs read as job 2 does; `ids.openalex` → second RECORD_ID line; unreachable fallback fails with SCHEMA_FAILURE; numeric ORCID located and counted.
- **S4-2:** named counter lists; job 1 bound 57, job 2 bound 111; a shared-run test checks every user counter written is listed.
- **Tests:** S2-MINOR-1 (custom scanner parameters; every split size on 5 of 7 ORCID fixtures, every 7th on the two larger — partial), S2-MINOR-2/3, S4-3, S3-MINOR-2, S1-4 (DS4 fixture through `orcid-normalize`; ORCID SCHEMA_FAILURE; OVERSIZE/UNCLOSED), S5-MINOR-2 (ORCID and job 3 retention, reject counts), S5-MINOR-3 (manifest entries).
- **Docs and small code:** S1-1 (text corrected; counters `ScholarChain.Orcid` `SPLITS_WITHOUT_RECORDS`, `FILES_WITHOUT_RECORDS`), S1-2 (fixed reason texts; core messages a documented residual), S4-4/S4-5/S6-NIT-4, S5-MINOR-1/4, S5-NIT-1/3/4/5, S2-NIT-1..4, S1-5..7, S3-NIT-3/4. S5-NIT-2 partial (DS4 fixture runs through `orcid-normalize` in `OrcidJobSuite`, not through the shared pipeline run).
- New suites `OrcidJobSuite`, `SourceOccurrenceSuite`; tests added to `ExactIdentifierSuite`, `DblpRecordParserSuite`, `DblpRecordScannerSuite`; pins updated in `SourceC5Suite`, `SourceR5Suite`, `SourceJobPolicySuite`.

## Agent's test results

`sbt -batch check` exit 0 (466 s): core 384, hadoop 197, tests 16 (Python not quoted by the agent). markTestRun `inputs-sha256=744aad3c6c9c282c599e661ed5ca8bdbb4c4d0ca6511b71f23381306650121b4 over 303 relevant files`. HADOOP.md edited after the check (not a relevant file under §8.1).

## Risks (agent)

- `ids.openalex` adds one occurrence per OpenAlex record (reconciliation tests use counters).
- Check time 466 s (PipelineSuite 277 s) against the 500 s target.
- SCHEMA_FAILURE reasons from core messages are not masked (documented).

## Orchestrator verification (§8.2)

- Timer stopped.
- No sbt or java left; no change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs`; no `modules/core` or `datasets` file newer than the work order.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-hx2.log 2>&1`: **exit 0** (observed, 15:06:03 to 15:13:37 EST; 444 s). Python 339, core 384, hadoop 197, tests 16. markTestRun `inputs-sha256=744aad3c6c9c282c599e661ed5ca8bdbb4c4d0ca6511b71f23381306650121b4 over 303 relevant files`, equal to the agent's hash.
- HX2 accepted as verified COMPLETE, pending the re-review (R17).
