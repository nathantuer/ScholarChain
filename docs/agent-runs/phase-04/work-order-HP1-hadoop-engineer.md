# Work order HP1: hadoop-engineer, README job 3 (exact identifiers) and the ORCID normalizer (`person-records`)

**Authorized by the human 2026-11-12** (decision register, "D1 decisions" items 1, 2, 5) and 2026-11-13 (continue after the fix orders). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 180 minutes, hard.** Run `date` at start and after every 3-4 edits; stop when over budget and return FAILED or BLOCKED-ON with the item table.

Edit or Write only. Write only `modules/hadoop/**`. Preserve all uncommitted work. **No core, contract, dataset or stable-ID change**: use the core types, validators, `RecordKeys` and `CuratedLayout` record types added in CD1/CD2 (`ExactIdentifierOccurrence`, `IdentifierRelation`, `RecordKeys.exactIdentifierPartition`, `PersonRecord`, `ClaimedWork`). If core is missing something, stop that item and report BLOCKED-ON domain-engineer with the exact need.

Authority: README Phase 4 job 3 ("Normalize DOI, arXiv, ORCID, OpenAlex, Semantic Scholar, and other selected identifiers. Emit exact-identifier keys and duplicate or conflict counters") and job 2 (ORCID is a selected dataset); "Required operational behavior"; CONTRACTS.md §2, §2.1, §5.6, §5.8 (`ExactIdentifierOccurrence`, K1), §5.9 (`PersonRecord`, F1 deferred), §6.1 (the partition sentence), §6.2, §7.1; `decision-package-D1.md`; `datasets/schemas/orcid.md`, `phase4-fixtures.md`.

## Items, in order

0. **Small carry-overs:** R12-NIT-1 (stale comment `SourcePipelineSuite.scala:234`), R12-NIT-2 (assert the kept R4-MINOR-4 works have no other issue).
1. **Design note first** (HADOOP.md, "Job 3: exact identifiers" and "ORCID normalizer"): inputs, the job graph position and the README job numbering table update, mapper and reducer key-value contracts, partitioning by `RecordKeys.exactIdentifierPartition`, compression, counters, rejects, outputs, determinism, residual risks.
2. **ORCID normalizer** (README job 2 for ORCID): read the ORCID record-summary XML samples (`datasets/samples/orcid/**`, synthetic) with a bounded, split-safe reader (reuse the DBLP record-synchronizing approach where it fits). Emit `person-records` (`PersonRecord`, `source = ORCID`), `UnsupportedIdentifier` for organization IDs and unsupported external-id types, rejects for malformed records (the DS1 malformed fixture: each of its 6 cases rejected with one documented reason), and **non-canonical counting**: values that are valid after core §2 normalization but not canonical (the DS1 `noncanonical` fixture: lower-case `x`, `doi:` prefix) are accepted, normalized and counted per namespace (`NONCANONICAL_ID` or a documented counter name). Test that reads the `noncanonical` fixture (resolves R12b MINOR-A). Use the same "non-canonical" rule as the dataset validator (`datasets/scripts/parsers.py`, DS2): for values a source always delivers as URLs (DBLP `ee`, OpenAlex `doi`, Crossref and OpenAlex author ORCIDs), canonical means exactly one lower-case URL prefix followed by the normal form; other fields compare exactly as written. Count non-canonical values in jobs 1 and 2 as well, and pin in a test that Hadoop flags exactly the values the dataset validator flags on the committed samples (DBLP `DupDoiB24`, Crossref p4-0022, OpenAlex W…0004, the two ORCID non-canonical records). Personal data: names and employers only. Claimed-work IDs in non-work namespaces (`orcid`, `dblp-pid`, `openalex` A) stay on the `PersonRecord` and never become occurrences (CD2).
3. **README job 3** (`exact-identifiers`): from the curated outputs of jobs 1 and 2 (DBLP, OpenAlex, Crossref works and mentions; ORCID person records), emit one `ExactIdentifierOccurrence` per identifier occurrence with the correct `relation` (`RECORD_ID`, `WORK_ID`, `RELATED_WORK_ID` for Crossref `relation` and ORCID non-`self` relationships, `AUTHOR_ID` with `position` and `mentionId`, `CLAIMED_WORK_ID` for ORCID claimed works), validated by the core validator before write, partitioned by the `<namespace>:<value>` prefix, sorted per §6.1. **K1:** no conflict record; counters (occurrences per namespace and relation, distinct keys, keys with more than one source record (duplicates), keys whose records disagree on a field the job can see cheaply, if any (conflicts)) and a `reports/` file listing the largest duplicate groups. Preserve every valid identifier the normalizers already route; do not resolve anything.
4. **Wire** both into `HadoopPipeline`, the run manifest, retention lists and `LocalSampleRun`; keep test runtime small (shared runs where possible; the full check is about 390 s now; keep it under 500 s).

## Tests

- ORCID: each malformed case rejected once with its reason; the non-canonical fixture accepted and counted; the valid summaries produce the expected `PersonRecord`s (golden values); unsupported external-id types reported.
- Job 3: every relation kind on fixtures; validator passes for every written line; partition contiguity across reducers (2 reduce tasks); counters reconcile (occurrences = sum per namespace); determinism (byte-identical rerun).
- No regression in existing suites.

## Constraints

- No network, AWS or downloads; leave no background process. Run sbt in the foreground (`testOnly` first, full check last); do not wait on background notifications; do not edit files while a check is running.
- No stage, commit or push. Report guard blocks verbatim; never retry a blocked command in any form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout`.

## Validate and report

`sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"` (exit code, per-module counts, total time, `markTestRun` hash); `LocalSampleRun` twice with the same run ID (counters for the new jobs, byte comparison of all data files); item table with test names; files created and modified; the `docs/agents.md` §7 contract.
