# DS2 (dataset-engineer): dataset-validator conformance to core §2, report and verification (2026-11-13)

**Agent status:** COMPLETE. 03:27 to 03:52 EST (about 25 of 60 min). Work order: `work-order-DS2-dataset-engineer.md`. Writes only under `datasets/**`. No network, no downloads, no guard blocks. No fixture changed between valid and malformed (outcome snapshot of all 28 sample files compared before and after).

## Items

| Item | Result |
|---|---|
| R12-MINOR-1 | `normalize_orcid` (core §2: one prefix stripped case-insensitively, upper-case, hyphenated or 16-character compact form, hyphenated output, MOD 11-2 check), used for the ORCID path and record path, Crossref and OpenAlex author ORCIDs and the DBLP `@orcid`; every parsed record carries a sorted `noncanonical` list |
| R12-MINOR-2 | `normalize_doi` (strip one prefix, lower-case, pattern and whitespace checks) for Crossref `DOI`, OpenAlex `doi`, DBLP `ee` DOIs and ORCID work DOIs; an upper-case DOI is listed as non-canonical |
| R12b NIT-A | `GENERATOR_VERSION` 2 in both generators; regenerated; 40 checksum values changed in the manifest (no byte-length change) |
| R12b NIT-B | Malformed ORCID case uses `…-0926`; `…-0925` only in the valid non-canonical case |
| R12b MINOR-A | Docs left as ordered (present-tense "Hadoop counts"): `orcid.md:59`, `phase4-fixtures.md:185`, the non-canonical sidecar, generator notes, a `parsers.py` comment, a pinned test sentence; to be made true by HP1 |

New: `datasets/tests/test_normalization.py` (23 tests). Two DBLP assertions in `test_phase4_fixtures.py` now compare the lower-cased normal form plus the `noncanonical` flag. One sentence each in `crossref.md` and `orcid.md` updated because the parser now normalizes (slightly beyond item 4; accepted by the orchestrator as keeping docs true).

**Non-canonical rule chosen by the agent:** for values a source always delivers as URLs (DBLP `ee`, OpenAlex `doi`, Crossref and OpenAlex author ORCIDs), canonical means exactly one lower-case URL prefix followed by the normal form; other fields are compared exactly as written. Flagged on the samples: only the intended case variants (DBLP `DupDoiB24`, Crossref p4-0022, OpenAlex W…0004) and the two non-canonical ORCID records; no real-sample record. HP1 must count non-canonical values by the same rule.

Not normalized on purpose: NFC and surrounding whitespace (a DOI or ORCID with whitespace stays malformed; keeps fixture outcomes).

## Agent's test results

Final `sbt -batch check` exit 0 (423 s): Python 305, core 384, hadoop 153, tests 16. markTestRun `inputs-sha256=78bfb18f644be55a4e34d2b9ccee4c6618159cc1d8e73ca7eba07cbc10488c7d over 291 relevant files`.

## Open for the human

- The Phase 3 OpenAlex malformed case `10.5555/no-url-prefix` stays malformed (OpenAlex `doi` requires a DOI URL as a source-format rule), although core §2 accepts a bare DOI.

## Orchestrator verification (§8.2)

- Timer stopped.
- No change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs`. The `modules/core` files newer than the DS2 work order (`CONTRACTS.md`, `hadoop-local-example.conf`, `PersonRecordSuite.scala`) are CD2's edits (the DS2 order was written while CD2 ran), not DS2's.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-ds2.log 2>&1`: **exit 0** (observed, 03:52:50 to 03:59:53 EST; 412 s). Python 305, core 384, hadoop 153, tests 16. markTestRun `inputs-sha256=78bfb18f644be55a4e34d2b9ccee4c6618159cc1d8e73ca7eba07cbc10488c7d over 291 relevant files`, equal to the agent's hash.
- DS2 accepted as verified COMPLETE, pending R13 (with CD2).
