# Repair round 2 work orders (after `review-report-02.md`), Phase 3 dispatches 09-11

Not routed, because they need a human decision: NEW-L1 (what counts as a P9 approval) and the human questions in review 02. They go to `human-gate.md`.

## Dispatch 09: dataset-engineer (`datasets/**` only)

1. **NEW-L2:** `dslib.check_approval`, `fetch_sample.run_full` and `main` refuse a `repo_root` or `approvals_root` other than the real repository root and `docs/agent-runs/`, unless an explicit test-only switch is set. That switch must be impossible to enable from the CLI or the environment; for example, a module-level flag that only the test support code sets. Test that a direct call with a nested repository is refused.
2. **NEW-L3:** run every git query with `--no-replace-objects`, `--literal-pathspecs` and `-c core.attributesFile=/dev/null`. Test with a replace ref in a throwaway repository, if practical.
3. **NEW-L4:** the staging check must accept only the repository's own `.gitignore` rules. Use `-c core.excludesFile=/dev/null`, and reject a match whose source is `.git/info/exclude`. `git check-ignore -v` names the source, and that is allowed here; it is a read of ignore rules, not of file contents. Test it.
4. **NEW-L5:** send `If-Match: <validator>` on the first full-retrieval GET when a strong ETag is known, and refuse on 412. Test with the stub.
5. **NEW-L6:** label every manifest statement of an external observation that has no evidence record "no evidence record", or add an evidence record using the same bounded method as before, or remove the statement. Cover at least manifest lines 99-101, 410-411, 543-545 and 575 as cited.
6. **NEW-L9:** `--manifest` must not be able to widen `full_urls`. Either remove the flag from full mode, or require that the manifest path is the repository's committed `datasets/dataset-manifest.yaml`, unmodified against HEAD. Test it.
7. **NEW-N1:** use `re.fullmatch` or `\Z` for DOI checks; test a trailing newline.
8. **NEW-N2 (data side):** align the whitespace rejection set with core's DOI rule, as domain-engineer will define it in CONTRACTS.md §2 in dispatch 10: Java `Character.isWhitespace`, ISO control characters, plus U+00A0, U+2007 and U+202F. Test U+2007 and U+202F.
9. **NEW-N4:** correct the ORCID label basis so it says the slug came from the URL path, because the figshare page answered 403.

Rerun the validator, the full unittest suite and `sbt -batch check`. domain-engineer runs in parallel; on a lock error or "inputs changed", wait and rerun once. Report per finding.

## Dispatch 10: domain-engineer (`modules/core/**` only)

1. **NEW-L7:** make `contracts/v1/work-record.json` and its sample consistent with CONTRACTS.md §3.6. A DBLP-ingest mention carries no `dblp-pid`. If an example of an entity-resolution-linked PID is wanted, show it in a record whose provenance makes the entity-resolution link visible.
2. **NEW-N2 (core side):** make the DOI whitespace rejection explicit in CONTRACTS.md §2 and in code: Java `isWhitespace`, ISO control characters, U+00A0, U+2007 and U+202F. Test U+2007 and U+202F.
3. **NEW-N3:** correct CONTRACTS.md:315. MatchDecision `sourceId` is a ScholarChain stable ID.
4. **NEW-N5:** use kind-consistent inputs for the tpf1 and inf1 vectors: an OpenAlex topic ID `T…`, and an institution ID (OpenAlex `I…`). Regenerate `vectors-v1.json` with the committed script, and update any frozen value that depends on it.

Run `sbt -batch core/scalafmtAll` and `sbt -batch check`. dataset-engineer runs in parallel; on a lock error or "inputs changed", wait and rerun once. Report per finding.

## Dispatch 11: test-engineer (`tests/**` only; after 10 returns)

**NEW-L8:** add AWS-free cross-module contract tests under `tests/src/test/scala/`. They read the committed dataset artefacts and check them against core:

- every snapshot label in the four real-sample sidecars (`datasets/samples/**/*.real.*.provenance.json`) passes core's snapshot-label check;
- the raw source record IDs carried by the committed real samples normalize under core's `SourceRecordIds.normalize`, for their source, to the documented stored form. Use the sidecars, or parse the JSONL and XML samples directly with the JDK only;
- the S3a regex string used in `datasets/scripts/dslib.py` equals core's pattern. Read the Python file as text and extract the literal, so the two cannot drift silently.

Use only libraries already on the `tests` classpath (uPickle through core, MUnit, the JDK). Do not modify `modules/**` or `datasets/**`. If a check fails because of a real disagreement, report it with evidence; do not weaken the test. Run `sbt -batch check` and report exact counts.
