# Work order HP1b: hadoop-engineer, R15 fixes for README job 3 and the ORCID normalizer

**Authorized by the human 2026-11-13** (decision register, "HP1 review decisions"). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 90 minutes, hard.** Run `date` at start and after every 3-4 edits; stop when over budget and return FAILED or BLOCKED-ON with the item table.

Edit or Write only. Write only `modules/hadoop/**`. Preserve all uncommitted work. No core, contract, dataset or stable-ID change.

Inputs: `review-R15a-code-reviewer.md`, `review-R15b-code-reviewer.md`, `HP1-report-and-verification.md`, CONTRACTS.md §5.6, §5.8, §5.9.

## Items, in order

1. **R15b finding 1 (possible MAJOR):** establish whether `OpenAlexNormalizer` or `CrossrefNormalizer` can drop or reorder an authorship relative to the source array. Add a test with a source record where an authorship that is dropped (or otherwise not turned into a mention) comes before a kept one, and assert the occurrence `fieldPath`, `position`, `mentionId` and the non-canonical check all refer to the right source element. If misaligned, fix by carrying the source array index with each mention through to `SourceOccurrences`. Report what you found either way.
2. **R15b MINOR-2:** bound the job 3 reducer's per-identifier memory (cap the distinct record IDs and holder/position maps held, with a counter for the overflow and the conflict/duplicate detection still correct up to the cap), or stream; document the bound in HADOOP.md. Test with an identifier carried by more records than the cap.
3. **R15b MINOR-3:** cap the number of lines in the `exact-identifier-conflicts` report per reducer (like the groups report), with a counter for the total; test.
4. **R15b MINOR-4:** emit one occurrence per location when an OpenAlex DOI appears at both `doi` and `ids.doi` (§5.8: one line per occurrence), unless that breaks file-key uniqueness; test.
5. **Human decision: mask names in ORCID reject excerpts.** ORCID reject excerpts must not contain the content of `personal-details` (given names, family name, credit name, other names) or any other free text beyond element names and identifiers; test with a fixture-style record without its own namespace header. Document in HADOOP.md.
6. **Human decision: Hadoop's ORCID external-ID rule is the reference** (group-level external IDs, case-insensitive type). Make `common/Identifiers.scala` and HADOOP.md state the rule exactly and remove the claim that it equals the validator's until dataset-engineer aligns it (next order). Keep the cross-check test; it will be re-pinned after the validator changes.
7. **R15a NIT-3:** replace the `unspecified` sentinel with a representation that cannot collide with a source value (or document and test the collision); state how `self` is matched. **R15a NIT-4:** state in HADOOP.md (and the code doc) that `rawNamespace` and ORCID given/family names are stored after surrounding-whitespace stripping, or store them verbatim.

## Constraints

- No network, AWS or downloads; leave no background process. Run sbt in the foreground (`testOnly` first, full check last); do not wait on background notifications; do not edit files while a check is running. Keep the full check under 500 s.
- No stage, commit or push. Report guard blocks verbatim; never retry a blocked command in any form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout`.

## Validate and report

`sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"` (exit code, per-module counts, total time, `markTestRun` hash); item table with test names; files modified; the `docs/agents.md` §7 contract.
