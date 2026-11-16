# Review R4 (code-reviewer, read-only): C2, the R3 corrections and README job 2 (2026-11-11)

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 3 MAJOR, 4 MINOR, 6 NIT. No files written; no commands run. The first R4 run returned BLOCKED-ON, because the work order file did not yet exist (orchestrator guard block, see the ledger). The reviewer was resumed once the file existed; this is that result.

## MAJOR

- **R4-MAJOR-1: silent identifier loss** (CONTRACTS.md §2.1 lines 115-119, P4-3).
  - OpenAlex `referenced_works`, `related_works`, institution `lineage`, `authorships[].affiliations[].institution_ids` and `author.observed_orcids` are never read (`OpenAlexNormalizer.scala:185-216`). Even invalid values in them vanish.
  - The code is inconsistent: Crossref `relation` IDs get `RELATED_WORK_ID_NOT_PRESERVED` (`CrossrefNormalizer.scala:202-226`), but the OpenAlex related IDs get nothing.
  - Crossref `reference[].DOI` is missing from the not-preserved table; it exists in real data but the samples strip it. `funder[].DOI` and `update-to[].DOI` are probably affected too, but that is the reviewer's general knowledge, not repository evidence.
  - Remedy with no contract change: invalid values go to `UnsupportedIdentifier` `INVALID_FOR_NAMESPACE`; valid ones are counted per field. Per-value reporting of valid IDs is a human decision.
- **R4-MAJOR-2: untested job 2 behaviour** (CLAUDE.md rule 5). Untested:
  - the `KeyPolicy` identical-copy merge (`SourceNormalizeJob.scala:304`);
  - `SNAPSHOT_CONFLICT` (`:318-333`);
  - rekey `RECORD_CONFLICT` (`SourceRekeyJob.scala:143-151`);
  - the unlisted-input fail-fast in both new mappers (`SourceNormalizeJob.scala:91-103`, `SourceRekeyJob.scala:81-83`);
  - the reject codes `MISSING_RECORD_TYPE` (`SourceRecords.scala:374-384`), `MALFORMED_YEAR` and `UNNORMALIZABLE_TITLE`;
  - the diagnostics `BLANK_IDENTIFIER` (`SourceRecords.scala:164-168`) and `IDENTIFIER_DIFFERS` (`OpenAlexNormalizer.scala:189-210`).
- **R4-MAJOR-3: abstract text can reach reject excerpts.** `JsonExcerpt.of` (`SourceRecords.scala:259-273`) strips `abstract` and `abstract_inverted_index` only at the top level. An enveloped `{"message":{…}}` or `{"items":[…]}` line, or a JSON array line, is excerpted whole, up to 240 characters (`Common.scala:302`). This contradicts `HADOOP.md:420-422`.

## MINOR

- **R4-MINOR-1 (human):** when rekey rejects every copy of a conflicting embedded entity (`SourceRekeyJob.scala:143-151`) or applies `ENTITY_WITHOUT_NAME`, works and mentions still reference the entity ID, so references can dangle. Real-data name drift could lose a whole venue or institution (not verified).
- **R4-MINOR-2 (human or domain-engineer, §5.1):** Venue, Institution and Topic provenance cites the entity's own S/I/T ID, not the W line that was read (`OpenAlexNormalizer.scala:276, 308, 406`). It validates and lets copies merge, but loses the link back to the work.
- **R4-MINOR-3 (hadoop-engineer):** job 2 retention (`_work`, `_temporary`) is untested, and `source-field-diagnostics` and rekey reject line counts are not compared with their counters.
- **R4-MINOR-4 (dataset-engineer or human):** both malformed invalid-ORCID fixture records carry a second defect, so the keep-the-work path is shown only with crafted records.

## NIT

1. Stale package-B doc comments (`HadoopDriver.scala:13`, `HadoopPipeline.scala:157`).
2. Malformed shapes skipped with no diagnostic: non-array `relation`, entries without `id-type`, non-object OpenAlex `institutions` entries.
3. **(human)** A blank top-level OpenAlex `doi` rejects the work as `MALFORMED_DOI`, while blank identifiers elsewhere only get `BLANK_IDENTIFIER`.
4. The `MISSING_RECORD_TYPE` reason embeds the raw value with no length bound (`SourceRecords.scala:381`).
5. Orchestrator §8.2 result missing from `C2-report-and-verification.md`. **Already fixed** with the Edit tool after the guard block, before the reviewer's read was resumed.
6. No test asserts on the real Phase 3 OpenAlex and Crossref samples.

## Verified by reading

- Contract conformance, apart from MINOR-2.
- MapReduce structure: per-task state, deterministic keys, §6.1 order, counter balance, and a determinism test in reverse input order.
- All R3 corrections.
- The stage rename to `hadoop-ingest` matches `CONTRACTS.md:820`, core `Samples.scala:457` and the frozen `run-manifest.json:35`, so it is a fix rather than a change.
- The six added reject codes are additive.

## Orchestrator disposition

- C3 (hadoop-engineer) takes MAJOR-2, MAJOR-3, MINOR-3, NIT-1, NIT-2, NIT-4 and NIT-6, plus the no-contract part of MAJOR-1:
  - read every identifier-bearing field;
  - invalid values go to `UnsupportedIdentifier` `INVALID_FOR_NAMESPACE`;
  - valid unpreserved values are counted per field, with a field diagnostic;
  - `reference[].DOI` and the other fields are added to the table.
- To the human: per-value preservation of valid IDs (contract gap (a)/(h)), MINOR-1, MINOR-2, MINOR-4 and NIT-3.
