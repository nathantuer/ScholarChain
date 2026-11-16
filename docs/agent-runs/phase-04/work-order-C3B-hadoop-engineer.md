# Work order C3B: hadoop-engineer, finish C3 from the partial state (human Option A, 2026-11-11)

**Authorized by the human 2026-11-11:** "I approve Option A: finish C3 from the existing partial state … Do not revert or discard the partial C3 work." Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 150 minutes, hard.**
- Run `date` at start and **after every 3-4 edits**. Each Write or Edit also runs the scalafmt PostToolUse hook, which may be slow.
- If `date` shows more than 150 minutes elapsed, stop at once and return FAILED or BLOCKED-ON with the item table.

You write only `modules/hadoop/**`, with the Edit or Write tools. **Do not revert, discard or rewrite the partial C3 work**: build on it. Preserve all other uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). No core, contract, schema or stable-ID change: if an item needs one, stop that item, report BLOCKED-ON domain-engineer with the exact proposed change, and continue with the others. Do not invent a record for preserving valid IDs.

**Authority:**
- `work-order-C3-hadoop-engineer.md` (items 1-5; all still required);
- `C3-report-and-verification.md` (what the partial run did and did not do);
- `review-R4-code-reviewer.md`.

## Starting state (from the C3 report; verify it yourself)

These three files were edited but never compiled:
- `source/SourceRecords.scala`: `JsonExcerpt.strip`/`cut`, `UNEXPECTED_SHAPE`, `NormalizedWork.notPreserved`, `Collector.notPreservedCounts`, NIT-4 bound;
- `source/OpenAlexNormalizer.scala`;
- `source/CrossrefNormalizer.scala`.

The relation diagnostic now uses one per-pattern field path (`relation.<type>[].id`), so the existing tests that expect `relation.has-preprint[0].id` need updating.

## Order

1. **Compile and get green.** `sbt -batch hadoop/Test/compile`, fix it, then update the existing tests whose expectations changed by design (document each such change), then `sbt -batch hadoop/test`.
2. **MAJOR-1 completion:**
   - carry `notPreserved` counts through the envelope and increment them in `SourceNormalizeReducer` (counter group `ScholarChain.IdNotPreserved`, names `<SOURCE>:<pattern>`). Check the 64-character name limit and the counter-count limit, or use a bounded scheme;
   - update the HADOOP.md not-preserved table, including `reference[].DOI`, `update-to[].DOI`, `funder[].DOI`, `observed_orcids`, `lineage`, `institution_ids`, `referenced_works` and `related_works`, and document the diagnostic codes;
   - tests: invalid values become `UnsupportedIdentifier` `INVALID_FOR_NAMESPACE`; valid values give the per-pattern diagnostic and counter; a value already held is not reported.
3. **MAJOR-3 tests:** the enveloped `{"message":{…,"abstract":…}}`, `{"items":[…]}`, a top-level array, a deeply nested key, and an unparsable line. Assert that no abstract text appears in any reject excerpt; for the `cut` path, assert what the doc comment claims.
4. **MAJOR-2 tests:**
   - the `KeyPolicy` identical-copy merge (DUPLICATE > 0);
   - `SNAPSHOT_CONFLICT` across two snapshots, with per-copy provenance and an unrelated key left unchanged;
   - the rekey `RECORD_CONFLICT`;
   - the unlisted-input fail-fast in both new mappers;
   - `MISSING_RECORD_TYPE`, `MALFORMED_YEAR` and `UNNORMALIZABLE_TITLE` in job 2;
   - `BLANK_IDENTIFIER`, `IDENTIFIER_DIFFERS` and `UNEXPECTED_SHAPE`.
   Fix any defect the tests expose.
5. **MINOR-3:** a job 2 retention test (`_work/` contents; no `_temporary/`, including empty directories); `source-field-diagnostics` and rekey reject line counts compared with their counters.
6. **NIT-1** (stale comments: `HadoopPipeline.scala` about lines 75 and 157, `HadoopDriver.scala:13`); **NIT-6** (real Phase 3 OpenAlex and Crossref samples through job 2, asserting accepted counts and provenance). Leave NIT-3 unchanged.

## Constraints

- Prefer unit tests and small pipeline fixtures. `sbt check` already takes about 19 minutes, so do not add large pipeline runs.
- No network, AWS or large downloads; no whole-disk `find`; leave no background process.
- No stage, commit or push.
- Report guard blocks verbatim and **do not retry a blocked command in any reworded or narrowed form**. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text (B10, B2).

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- The job 2 sample run (`LocalSampleRun`, as in C2) with its counters, including the new `IdNotPreserved` group.
- An item table with test names; files created and modified; the `docs/agents.md` §7 contract.
