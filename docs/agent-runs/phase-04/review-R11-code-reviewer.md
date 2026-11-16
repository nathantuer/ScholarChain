# Review R11 (code-reviewer, read-only): CD1, the four D1 contracts (2026-11-12) — INCOMPLETE

**Status: FAILED (budget overrun, §8.3).** Dispatched 11:17 EST, 60-minute budget; the orchestrator checked in at about 12:17 and the reviewer returned a partial report. **No verdict.** No files written; no commands run.

## Coverage

| Check | State |
|---|---|
| 1 Conformance to D1 | PARTIAL: the four model files match D1 field for field (names, types, nullability, order); no score, verdict, conflict or group field (K1). F1 absence not verified. |
| 2 Interpretations | PARTIAL: 2 (WORK_ID/AUTHOR_ID rejected on person sources) and 4 (Unicode spaces in `fieldPath`, matches `SourceRecords.seg`) consistent; 3 has MINOR-1; 1 (RECORD_ID namespace per source) needs a check against `SourceRecordIds` (arXiv versions, the OpenAlex ID form). |
| 3 Additivity | NOT DONE |
| 4 Keys and partitioning | PARTIAL: `exactIdentifier` key and partition prefix agree (`CuratedLayout.scala:271, 293`); contiguity claim unverified (MINOR-2). |
| 5 Contract text | PARTIAL: §5.6 matches HADOOP.md:453-457 and `seg`; §5.8-§5.11 and §6.1 read; NIT-1. |
| 6 Tests and fixtures | NOT DONE |

## Findings so far

| ID | Owner | Finding |
|---|---|---|
| MINOR-1 | domain-engineer (routing may need the human) | `Validation.scala:1626-1634` limits `ClaimedWork.externalIds` to work namespaces. A claimed-work identifier in another core namespace (`orcid`, `dblp-pid`, `openalex` A) has no valid destination: `UnsupportedIdentifier` rejects a core namespace label (`UNSUPPORTED_NAMESPACE`, `Validation.scala:1300-1311`) and a value that normalizes (`INVALID_FOR_NAMESPACE`, `:1312-1330`). CONTRACTS.md:876-883 should state where it goes, or that it cannot occur. |
| MINOR-2 | domain-engineer | CONTRACTS.md:993-996 claims one identifier's lines are contiguous because a space sorts before every key character; true only if no normalized value contains a character at or below 0x20. Not checked against `ExternalIds.normalize`; no test found. |
| NIT-1 | domain-engineer | CONTRACTS.md:745 applies `path-segment-v1` to §5.8-§5.10, but §5.9 (`PersonRecord`) has no `fieldPath`. |

## Orchestrator disposition

- Overrun recorded (ledger). Under §8.3 the human is asked before another agent runs on the same paths (a continuation review of CD1).
- Recommendation to the human: a fresh continuation **R11b** limited to the unfinished checks, split into two read-only reviewers run in parallel (each 45 min, narrower scope): (i) checks 3 and 6 (additivity, tests, fixtures, computed IDs); (ii) the rest of checks 1, 2, 4 and 5 (F1 absence, interpretation 1 against `SourceRecordIds`, partition edge cases and MINOR-2, contract text and messages).
- CD1 is not accepted until a verdict exists. DS1 (dataset-engineer, `datasets/**`, a different path set) proceeds meanwhile.
