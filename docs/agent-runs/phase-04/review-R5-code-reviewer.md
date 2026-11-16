# Review R5 (code-reviewer, read-only): README job 2 after C3 and C3B (2026-11-11)

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 1 MAJOR, 4 MINOR, 5 NIT. All owned by hadoop-engineer unless stated. No files written; no commands run. Inside the 45-minute budget; timer stopped.

## R4 re-check

| Finding | Result |
|---|---|
| MAJOR-2, MINOR-3, NIT-1, NIT-2, NIT-4, NIT-6 | Fixed. Each has a test that would fail if its fix were removed. |
| MAJOR-3 | Fixed on the parseable path, at any depth. Residuals are R5-MINOR-1 and R5-MINOR-2. |
| MAJOR-1 | **Partly fixed** (R5-MAJOR-1) |

No regressions were found by reading. The expectations changed by design are justified. `Envelope.notPreserved` is compatible (it has a default and is internal to one job). Output stays deterministic.

## Findings

- **R5-MAJOR-1: identifier fields are still dropped without a trace** (P4-3, CONTRACTS.md:115-119).
  - OpenAlex fields that are never read, all present in the repository's real sample `datasets/samples/openalex/openalex-works.real.jsonl`:
    - `corresponding_author_ids` and `corresponding_institution_ids`;
    - `primary_location.source.host_organization` and `host_organization_lineage`, also on `locations[].source` (publisher `P` IDs);
    - `locations[].doi` and `locations[].id`, and the same on `primary_location`;
    - the `issn_l` and `issn` of non-primary `locations[].source`;
    - `funders` and `awards`.
  - `concepts[].id` and `concepts[].wikidata` are identifiers, but HADOOP.md:527 files them as non-identifiers.
  - Crossref, from general knowledge only (no repository evidence): `author[].affiliation[].id` (ROR), and the ORCIDs of `editor[]`, `chair[]` and `translator[]`. HADOOP.md:409 says "Crossref affiliations carry no ID", which is unverified.
  - Remedy: route these fields through `Collector`, with counters, or record a human-approved exclusion list.
- **R5-MINOR-1: raw JSON reaches diagnostics and reasons without the abstract strip.**
  - `UNEXPECTED_SHAPE` `rawValue` uses `J.raw` (`SourceRecords.scala:264, 276`; `CrossrefNormalizer.scala:225, 235`; `OpenAlexNormalizer.scala:220`).
  - Reject reasons render raw JSON: `OpenAlexNormalizer.scala:107, 116`; `CrossrefNormalizer.scala:116, 144`; `SourceRecords.scala:552`.
  - The `MALFORMED_JSON` reason carries ujson's exception message (`OpenAlexNormalizer.scala:59`, `CrossrefNormalizer.scala:55`), whose content is unverified.
  - No test checks `reason`.
- **R5-MINOR-2: the `cut` residual is wider than documented.** Single-quoted and unquoted `abstract` keys in an unparsable line are not cut. On the parse path, `strip` compares keys case-sensitively, while `cut` is case-insensitive.
- **R5-MINOR-3: `rawNamespace` for fields without a label.** CONTRACTS.md:701 says the field name is used when the source gives no label. The new code uses the namespace key: `referenced_works`, `related_works` and `lineage` get `openalex`, `observed_orcids` gets `orcid` (`SourceRecords.scala:349`; `OpenAlexNormalizer.scala:225, 412, 427`; pinned at `SourceR4Suite.scala:120, 127, 134`). The C2 uses for `author.id` and `institutions[].id` passed R4 but have the same pattern.
- **R5-MINOR-4:** the mapper's 1000-character cut of a long not-preserved `rawValue` (`SourceNormalizeJob.scala:140-155`) is untested at job level.
- **NIT-1:** the `FieldDiagnostic.field` scaladoc (`Common.scala:129-130`) does not mention patterns, and a space-joined `rawValue` is ambiguous if a value contains a space.
- **NIT-2:** the longest counter name has 55 characters, not 56 as documented.
- **NIT-3:** `IdNotPreserved` counts identical retained copies (documented).
- **NIT-4:** the mapping versions `openalex-works-v1` and `crossref-works-v1` were not bumped although the output changed. Acceptable before acceptance; flagged for the human.
- **NIT-5:** `JsonExcerpt.of` parses every input line; the cost at full scale is unmeasured.

## Orchestrator disposition

- C4 (hadoop-engineer): R5-MAJOR-1, MINOR-1, MINOR-2, MINOR-4, NIT-1, NIT-2.
- R5-MINOR-3: CONTRACTS.md §5.6 (line 701) already says the field name, so hadoop-engineer follows the contract. This also covers the C2 uses for `author.id` and `institutions[].id`. No contract decision is needed.
- NIT-3 and NIT-5 are noted and not changed.
- NIT-4 goes to the human, with the Phase 4 acceptance list.
