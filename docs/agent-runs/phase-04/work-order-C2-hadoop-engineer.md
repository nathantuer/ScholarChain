# Work order C2: hadoop-engineer, R3 corrections, then README job 2 for OpenAlex and Crossref (no new contract)

**Authorized by the human 2026-11-11** ("continue with Package C … following the approved contracts"; routine implementation decisions need no approval). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 150 minutes, hard.** Run `date` at start and check it after each item. At the budget, stop and return FAILED or BLOCKED-ON with a done / partial / not-done table.

You write only `modules/hadoop/**`, with the Edit or Write tools. Preserve all existing uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). **No core, contract, schema or stable-ID change**: if one is needed, stop that item and report BLOCKED-ON domain-engineer with the exact proposed change, then continue with the other items.

**Numbering:** "job 2" here is README Phase 4 job 2 (external source normalization), not the pipeline's internal `mention-teams` stage. Choose a clear internal job name (for example `source-normalize`).

**Authority:** README Phase 4 job 2; `modules/core/CONTRACTS.md` (§2, §2.1, §2.2, §3.5, §5, §5.4, §5.6, §5.7, §6.1, §6.2, §8.1); `review-R3-code-reviewer.md`; `CP-contract-gap-proposal-domain-engineer.md` ("Implementable now"); `datasets/schemas/openalex.md`, `crossref.md`, `phase4-fixtures.md`; existing `HADOOP.md` conventions (envelope, `reject-v1`, `field-diagnostic-v1`, counters, layout, retention Option A).

## Items, in order

1. **R3 corrections** (tests and docs only, unless a test exposes a defect):
   - R3-MINOR-1 (a) empty `_temporary/` directories must fail the layout check; (b) assert `reports/` line counts against their counters; (c) compare job 1 and the mention-teams stage attribute counts separately.
   - R3-MINOR-2: make the guard injectable and test it inside the scanner, or scope the `HADOOP.md` claim exactly; state which.
   - R3-MINOR-3: test the mention-teams mapper's "not listed by the driver" failure.
   - R3-NIT-1: tests for a root containing a space or `%` (fix if broken; the glob characters may be documented as unsupported instead); R3-NIT-2: comment fix.
2. **README job 2, OpenAlex works normalizer** as a real `org.apache.hadoop.mapreduce` job over JSON Lines input (gzip accepted). Emit, per the approved contracts:
   - `WorkRecord`, with `workId` by the §3.5 order;
   - `AuthorMention` (`orcid`, `sourceAuthorIds` with `openalex` **A** IDs only, `institutionIds`);
   - `Venue`, `Institution`, `Topic`;
   - `abstractTextRef` (§5.4; reference only, never abstract text);
   - `SourceWorkAttributes`;
   - `UnsupportedIdentifier` (mag, pmid, pmcid, unknown `ids` keys, Semantic Scholar-style values, non-`T` topic hierarchy IDs);
   - `reject-v1` rejects for malformed records;
   - Hadoop counters (input, accepted, rejected, duplicate, conflict, missing key, schema failure).
   Deterministic output; duplicates and conflicts inside one source snapshot by a documented policy (reuse the DBLP duplicate/conflict pattern where it fits).
3. **README job 2, Crossref works normalizer**, same requirements. Case-variant DOIs give one `sourceRecordId`, so handle them under the duplicate/conflict policy. `relation` arXiv and other related-work identifiers are **not** put in `WorkRecord.arxivId` (they name another work). Preserve them as `UnsupportedIdentifier` only if §5.6 allows it; otherwise list them in the report as not preserved, pending contract decision (a). `alternative-id`, ISSN and relation `uri` go to `UnsupportedIdentifier`. Document how `rawName` is composed from given/family.
4. **Pipeline integration and tests:**
   - wire job 2 into the local pipeline and curated layout;
   - integration tests on `datasets/samples/{openalex,crossref}/phase4/` (valid and malformed fixtures; assert the expected reject counts and cases from `phase4-fixtures.md`);
   - unit tests for each normalizer;
   - a determinism test (two runs, equal logical output);
   - provenance asserted on samples.
5. **`HADOOP.md`:** job graph, mapper/reducer key-value contracts, partition counts, counters, rejects, output paths for job 2, and a list of source fields **not preserved** pending contract decisions (CP gaps b, c, g, h).

Not in this work order: README job 3 key extraction, and the ORCID normalizer (fixture risk 1 is undecided). Do not start them.

## Constraints

Bounded tests only; no network, AWS or large downloads; no whole-disk `find`; leave no background process running. No stage, commit or push. Report guard blocks verbatim; **do not retry a blocked command in any reworded or narrowed form**: use the Read tool or stop that step.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- `git diff --stat -- modules/hadoop`, new files.
- An item table with test names; the counters observed in the sample run of job 2.
- The `docs/agents.md` §7 contract.
