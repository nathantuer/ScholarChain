# Work order C4: hadoop-engineer, R5 corrections to README job 2 (no contract change)

**Authorized by the human 2026-11-11** ("obtain a read-only code review and address any remaining major findings … Continue … using the existing approved contracts"). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 120 minutes, hard.** Run `date` at start and after every 3-4 edits; stop immediately when over budget and return FAILED or BLOCKED-ON with the item table.

You write only `modules/hadoop/**`, with the Edit or Write tools. Preserve all uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). No core, contract, schema or stable-ID change: if an item needs one, stop that item, report BLOCKED-ON domain-engineer with the exact proposed change, and continue with the others. Do not invent a record for preserving valid IDs.

**Authority:** `review-R5-code-reviewer.md` (findings and line references); `work-order-C3-hadoop-engineer.md`; `C3B-report-and-verification.md`; CONTRACTS.md §2.1, §5.6 (line 701 for `rawNamespace`).

## Items, in order

1. **R5-MAJOR-1: no identifier field dropped without a trace.** Route every identifier-bearing field through the existing `Collector`, with `NotPreservedCounters` entries:
   - OpenAlex: `corresponding_author_ids`, `corresponding_institution_ids`, `host_organization` and `host_organization_lineage` (on `primary_location.source` and `locations[].source`), `locations[].doi`, `locations[].id` and the same on `primary_location`, the non-primary `locations[].source.issn_l`/`issn`, `funders` and `awards` (any ID fields), and `concepts[].id`/`concepts[].wikidata`;
   - Crossref, treated as optional: `author[].affiliation[].id` (for example ROR) and the ORCIDs of `editor[]`, `chair[]` and `translator[]`.

   Handle values by kind:
   - invalid values for a §2 namespace become `UnsupportedIdentifier` `INVALID_FOR_NAMESPACE`;
   - labels with no §2 namespace (ROR, publisher `P` IDs, wikidata, funder IDs) become `UNSUPPORTED_NAMESPACE`, per §5.6;
   - valid unheld values give the per-pattern diagnostic and counter.

   Correct the HADOOP.md tables: concepts are identifiers, and the "Crossref affiliations carry no ID" claim is wrong. Keep the counter count bounded and recheck the total job counter count against Hadoop's default limit of 120. Tests: use the real sample lines that carry these fields, plus crafted Crossref records.
2. **R5-MINOR-3: follow CONTRACTS.md §5.6.** When the source gives no label, `rawNamespace` is the name of the field that holds the value. This applies to `referenced_works`, `related_works`, `lineage` and `observed_orcids`, and also to the C2 uses for `author.id` and `institutions[].id` and any other label-less field. Update the pinned tests and document the rule in HADOOP.md.
3. **R5-MINOR-1:**
   - Apply `JsonExcerpt.strip` to every raw JSON rendering that reaches a diagnostic `rawValue` or a reject reason (`J.raw`, the `ujson.write` of a non-string `doi`, the cut reasons).
   - For `MALFORMED_JSON`, do not put ujson's exception message text in the reason unless you show it cannot quote input. A fixed reason with a position is enough.
   - Add a test asserting that `reason` and `rawValue` carry no abstract text, for a nested abstract inside an `UNEXPECTED_SHAPE` subtree and inside a non-string `doi`.
4. **R5-MINOR-2:** in `cut`, cut before `abstract` without requiring a quote; in `strip`, compare keys case-insensitively. Update the documented residual exactly, and add tests (single-quoted key, unquoted key, `"Abstract"` key in a parseable line).
5. **R5-MINOR-4:** a job-level test that a long not-preserved `rawValue` is cut to the documented bound and the counter still holds the full count.
6. **NIT-1** (the `FieldDiagnostic.field` scaladoc covers patterns; state how values containing a space are joined, or choose an unambiguous separator and document it); **NIT-2** (the counter-name length in the docs).

Not in scope: R5-NIT-3, NIT-4 (mapping version bump; the human decides), NIT-5; R4-MINOR-1, MINOR-2, MINOR-4, NIT-3.

## Constraints

- Prefer unit tests and small fixtures; do not add large pipeline runs.
- No network, AWS or large downloads; no whole-disk `find`; leave no background process.
- No stage, commit or push.
- Report guard blocks verbatim and **do not retry a blocked command in any reworded or narrowed form**. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- `LocalSampleRun` job 2 counters, including `IdNotPreserved`.
- An item table with test names; files created and modified; the `docs/agents.md` §7 contract.
