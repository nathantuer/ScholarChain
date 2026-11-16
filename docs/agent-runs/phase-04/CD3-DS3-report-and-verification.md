# CD3 (domain-engineer) and DS3 (dataset-engineer): R13 fixes, report and verification (2026-11-13)

## CD3 (04:04 to 04:12 EST, about 8 of 30 min; COMPLETE)

- `PersonRecord.scala` `ClaimedWork.externalIds` scaladoc: any core §2 namespace; only work-namespace IDs become `CLAIMED_WORK_ID`/`RELATED_WORK_ID` occurrences; `orcid`, `dblp-pid` and `openalex` with a letter other than `W` stay on the person record (R13a-MINOR-1).
- CONTRACTS.md §5.9 and §11.11: "openalex with a letter other than W" (R13a-NIT-1); `PersonRecordSuite` covers a claimed `openalex` `I` ID (validates; rejected as an occurrence).
- No other stale wording found in core. Agent check exit 0, hash `e673a34c…1216e7`.

## DS3 (04:13 to 04:28 EST, about 15 of 60 min; COMPLETE)

| ID | Fix |
|---|---|
| M1 | `java_strip` (only Java `Character.isWhitespace`, BMP) replaces Python `strip()` on identifiers; applied to XML element text (DBLP `ee`, ORCID `common:path`, ORCID external-id type and value), where a stripped value is non-canonical; XML attributes and JSON strings are not stripped; NBSP-class and U+0085 never stripped (ORCID iD or work DOI carrying one is malformed, as in core) |
| M2 | "Identifier read rules: carriers, whitespace, non-canonical forms" section in `dblp.md`, `crossref.md`, `openalex.md`, `orcid.md`; the generator writes the rule into `phase4-fixtures.md`; `orcid.md` and the `parsers.py` comment corrected and name the exceptions; `dblp.md` `ee` row lists all four carriers |
| M3 | `validate_manifest.py` compares normalized against normalized (`normalized_sidecar_record_id`); sidecars keep raw values; `crossref.md` updated; end-to-end test with an upper-case DOI |
| NIT-1 | `starts_with_java_ci` implements Java `regionMatches(true, …)` folding (U+0131, U+0130, U+017F) |
| NIT-2 | Tests: all four DOI carriers canonical in DBLP `ee` and OpenAlex `doi`; upper-case carriers non-canonical; surrounding whitespace |
| NIT-3 | `crossref.md`: exactly one of the five core prefixes |

- 17 new Python tests (322 total). Outcome dump of all 28 sample files identical before and after (334 records, 52 problems); no fixture or sidecar bytes changed; manifest OK. Agent check exit 0, hash `d1711db7…1ee2cb3e`.
- Stated remaining differences from core and Hadoop (for HP1 to cite, not assume identical): no strip on JSON fields and DBLP `@orcid` (Hadoop applies Java `strip()`), no NFC, the OpenAlex `doi` URL requirement (open for the human).

## Orchestrator verification (§8.2, CD3 and DS3 together)

- Timers stopped.
- No sbt or java left; no change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs`; no `modules/**` file newer than DS3's start.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-ds3.log 2>&1`: **exit 0** (observed, 04:28:47 to 04:35:39 EST; 402 s). Python 322, core 384, hadoop 153, tests 16. markTestRun `inputs-sha256=d1711db720dd93bb2515a9b8a1b56649a43c8975df73fbdb3f811afd1ee2cb3e over 291 relevant files`, equal to DS3's hash.
- CD3 and DS3 accepted as verified COMPLETE, pending R14 (`work-order-R14-code-reviewer.md`).
