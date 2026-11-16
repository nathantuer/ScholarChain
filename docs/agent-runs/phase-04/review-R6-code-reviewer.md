# Review R6 (code-reviewer, read-only): README job 2 after C4 (2026-11-11)

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 1 MAJOR, 2 MINOR, 3 NIT. All owned by hadoop-engineer (R6-MINOR-2 goes to the human). No files written; no commands run. Inside the 45-minute budget; timer stopped.

## R5 re-check

All seven R5 items are fixed, each with a test that would fail if the fix were removed. One MINOR-1 site was missed (R6-MINOR-1). §5.6 conformance passes, apart from NIT-1. No regressions found by reading. Pinned-expectation changes are justified. Counter bounds are confirmed: 29 `IdNotPreserved` names, 76 counters in total.

## Findings

- **R6-MAJOR-1: identifier fields present in every line of both real samples are still unread and undocumented.**
  - OpenAlex `volume.id`: a valid W ID naming the parent work, in all 5 lines.
  - Crossref `update-policy`: a valid DOI, in all 5 lines.
  - Crossref `member` and `prefix`: in all 5 lines.
  - From general knowledge only: OpenAlex `best_oa_location` (null in the sample) and top-level `institutions[]` (empty); Crossref `assertion[]`, `funder[].award[]`, `reference[].ISSN`/`ISBN` and `clinical-trial-number`.
- **R6-MINOR-1:** `J.year` (`SourceRecords.scala:230`) renders raw JSON into the `MALFORMED_YEAR` reason with no abstract strip. It is reached through OpenAlex `publication_year` and the Crossref `date-parts` subtree. No test covers it.
- **R6-MINOR-2 (human):** the C4 Python-script edit of a test file, which went around the Edit/Write-only rule.
- **NIT-1:** a `funders[]`/`awards[]` member key containing whitespace gives a `fieldPath` with whitespace. Core validation rejects that, so the whole work becomes `SCHEMA_FAILURE` (`OpenAlexNormalizer.scala:345-346`; the same pre-existing pattern applies to `ids` keys). Untested.
- **NIT-2:** `cut` folds Unicode case, not only ASCII as documented. Wording only.
- **NIT-3:** a nested list in a Crossref affiliation `id` is read one level deeper instead of being reported as `UNEXPECTED_SHAPE`.

## Orchestrator disposition

Three reviews (R4, R5, R6) have each found more unread identifier fields, so enumerating fields one at a time does not converge. C5 therefore adds, inside hadoop's own implementation and with no contract change:
- routing for the R6 fields;
- a **generic backstop**: any input member that no normalizer consumed and that holds an identifier-shaped value, or has an identifier-like key, is reported as a field diagnostic and counted;
- a test asserting that both real samples and the Phase 4 fixtures produce no backstop hit outside a documented exclusion list.

R6-MINOR-1 and NIT-1 to NIT-3 also go to C5. R6-MINOR-2 goes to the human.
