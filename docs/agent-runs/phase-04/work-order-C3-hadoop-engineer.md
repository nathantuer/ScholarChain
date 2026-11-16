# Work order C3: hadoop-engineer, R4 corrections to README job 2 (no contract change)

**Authorized under the human's 2026-11-11 instruction** (finish approved work; routine implementation decisions need no approval). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 120 minutes, hard.** Run `date` at start and after each item. At the budget, stop and return FAILED or BLOCKED-ON with a done / partial / not-done table.

You write only `modules/hadoop/**`, with the Edit or Write tools. Preserve all existing uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). No core, contract, schema or stable-ID change. If an item needs one, stop that item, report BLOCKED-ON domain-engineer with the exact proposed change, and continue with the others.

**Authority:** `review-R4-code-reviewer.md` (findings and line references); `work-order-C2-hadoop-engineer.md`; `C2-report-and-verification.md`; CONTRACTS.md §2.1 and §5.6.

## Items, in order (correctness and tests first)

1. **R4-MAJOR-3, abstract text in excerpts.** Strip `abstract` and `abstract_inverted_index` at any depth, in objects and in arrays, before any reject excerpt is rendered. If a line cannot be parsed, keep the current truncation behaviour, and document whether it can still carry abstract text. Tests: the enveloped `{"message":{…,"abstract":…}}` shape, an `{"items":[…]}` shape, a top-level array, and a deeply nested key.
2. **R4-MAJOR-2, tests for documented behaviour.** Add tests, each named in your report, for:
   - the `KeyPolicy` identical-copy merge (DUPLICATE > 0);
   - `SNAPSHOT_CONFLICT` across two snapshots, with per-copy provenance and an unrelated key left unchanged;
   - the rekey `RECORD_CONFLICT`;
   - the unlisted-input fail-fast in both new mappers;
   - the reject codes `MISSING_RECORD_TYPE`, `MALFORMED_YEAR` and `UNNORMALIZABLE_TITLE` in job 2;
   - the diagnostics `BLANK_IDENTIFIER` and `IDENTIFIER_DIFFERS`.
   Fix any defect the tests expose.
3. **R4-MAJOR-1, no silent identifier loss (no contract change).**
   - Read every identifier-bearing field the sources carry: OpenAlex `referenced_works`, `related_works`, institution `lineage`, `authorships[].affiliations[].institution_ids`, `author.observed_orcids`; Crossref `reference[].DOI`, `funder[].DOI`, `update-to[].DOI`, and `relation`. Treat fields absent from the samples defensively, as optional.
   - An **invalid** value whose label maps to a §2 namespace becomes `UnsupportedIdentifier` `INVALID_FOR_NAMESPACE`, as §5.6 allows.
   - A **valid** value that no record can hold is counted per field (hadoop counters) and reported consistently across both sources, in the same way as Crossref `relation` today. Choose and document either one field diagnostic per value or one per record with a count, keeping report size bounded for `referenced_works`.
   - Update the HADOOP.md not-preserved table so it is complete, including `reference[].DOI`.
   - Per-value preservation of valid IDs in curated output waits for the human's decision on contract gap (a)/(h). Do not invent a record for it.
4. **R4-MINOR-3:** job 2 retention test (`_work/` contents, no `_temporary/` including empty directories), and `source-field-diagnostics` and rekey reject line counts compared with their counters.
5. **NITs:**
   - NIT-1: stale doc comments.
   - NIT-2: a field diagnostic for malformed `relation`, `id-type` and `institutions` shapes.
   - NIT-4: bound the `MISSING_RECORD_TYPE` reason value (`.take(80)`, as elsewhere).
   - NIT-6: a test that runs the real Phase 3 OpenAlex and Crossref samples through job 2 and asserts accepted counts and provenance.
   - Leave NIT-3 (blank top-level OpenAlex `doi`) unchanged; it is for the human.

## Constraints

- Bounded tests only. Keep new pipeline tests small: `sbt check` already takes about 19 min.
- No network, AWS or large downloads; no whole-disk `find`; leave no background process.
- No stage, commit or push.
- Report guard blocks verbatim. **Do not retry a blocked command in any reworded or narrowed form**; use the Read tool or stop that step. Keep Markdown and `.*` regexes out of Bash command text (B10).

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- `git diff --stat -- modules/hadoop`, plus any new files.
- An item table with test names; the job 2 sample-run counters, if they changed.
- The `docs/agents.md` §7 contract.
