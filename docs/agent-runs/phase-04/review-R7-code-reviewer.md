# Review R7 (code-reviewer, read-only): README job 2 after C5 (2026-11-11)

**Verdict: APPROVE.** 0 BLOCKER, 0 MAJOR, 4 MINOR, 6 NIT. No files written; no commands run; inside the 45-minute budget; timer stopped.

## Checks

- **R6 fixes:** all fixed (MAJOR-1, MINOR-1, NIT-1, NIT-3 with tests that would fail if reverted; NIT-2 is wording only).
- **Backstop:** sound, deterministic (sorted walk; a test shuffles input), bounded per record, and abstract-safe (it walks the stripped record). Counter bound 104 of 120 confirmed.
- **`path-segment-v1`:** injective and whitespace-free; file keys stay unique; existing paths are unchanged.
- **§5.6:** the new records conform, apart from NIT-2 and NIT-3.
- **Regressions:** none found by reading; pinned changes justified.

## Findings

| ID | Owner | Finding |
|---|---|---|
| MINOR-1 | hadoop-engineer | Static "consumed" patterns apply to a whole subtree whether or not the normalizer actually read it. Examples: `primary_location.landing_page_url`/`pdf_url` when `locations` is a list; `display_name` when `title` has text; an object-valued `title` or `updated_date`; Crossref `published` when `issued` has `date-parts` (`UnroutedIdentifiers.scala:171-210, 267`). These are undocumented exclusions, untested; no realistic identifier loss was found. |
| MINOR-2 | hadoop-engineer; human (exclusion list) | The `grants` exclusion assumes `funders[]`/`awards[]` are present. An older-snapshot record with only `grants` would have its IDs counted only as `EXCLUDED` (`UnroutedIdentifiers.scala:222`). |
| MINOR-3 | hadoop-engineer; human | `license_id` (null in all 10 sample occurrences) would be a backstop hit on every open-access work: noise, not loss. Suggest an exclusion. |
| MINOR-4 | domain-engineer (text); human | CONTRACTS.md §5.6 `fieldPath` ("field names joined with `.`") does not cite `path-segment-v1`; consumers need HADOOP.md to decode it. |
| NIT-1 | hadoop-engineer | A whitespace-only key gives `rawNamespace` `ids.%20`, not the documented `ids`. Untested. |
| NIT-2 | hadoop-engineer | The ISSN shape matches year ranges (`2019-2020`), giving false `UNSUPPORTED_NAMESPACE` records through `shaped` and false backstop hits. |
| NIT-3 | hadoop-engineer | `funder[].award[]`, `reference[].ISSN`/`ISBN` and `clinical-trial-number` use `unlabelled`, so a valid DOI value becomes `UNSUPPORTED_NAMESPACE`, against the Collector doc. Use `shaped`. |
| NIT-4 | hadoop-engineer | The recursive `walk` (and `JsonExcerpt.strip`) could overflow the stack on pathological nesting. The doc says "linear" without mentioning depth. |
| NIT-5 | hadoop-engineer | Identifiers under a nested `abstract` key are never scanned; not listed under the residuals. |
| NIT-6 | hadoop-engineer | The `FieldDiagnostic.field` doc omits backstop patterns and `*`; `message` is never capped, and the backstop message embeds input-derived patterns. |

## Orchestrator disposition

- README job 2 (OpenAlex and Crossref) is **approved** under the existing contracts.
- MINOR-1, NIT-1 to NIT-6, and the hadoop side of MINOR-2 (report rather than exclude when `funders`/`awards` are absent) go into the first Package D work order (`work-order-PD1-hadoop-engineer.md`), item 0.
- MINOR-3 (`license_id` exclusion) and MINOR-4 (contract citation of `path-segment-v1`) go to the human.
