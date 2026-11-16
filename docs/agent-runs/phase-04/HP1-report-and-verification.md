# HP1 (hadoop-engineer): README job 3 (exact identifiers) and the ORCID normalizer, report and verification (2026-11-13)

**Agent status:** COMPLETE. 10:09:46 to 11:02:38 EST (about 53 of 180 min). Work order: `work-order-HP1-hadoop-engineer.md`. Writes only under `modules/hadoop/**`; no core, contract, dataset or stable-ID change (core had everything needed).

## Points the agent flagged

1. **Job 3 input:** job 3 reads the normalizers' working occurrence lines (`_work/…/{dblp-extract,source-normalize,orcid-normalize}/occurrences/`), not the curated outputs, because §5.8 needs a `fieldPath` locating exactly one value (lost in curated records: DBLP `ee[i]`, OpenAlex `doi` vs `ids.doi`, `author.orcid` vs `raw_orcid`, ORCID `external-id[x]`) and Crossref `relation` IDs are in no curated record. Lines are written only for the retained copy, in the same reducer call as its curated record; a test checks occurrences agree with the curated records. **Orchestrator view:** a Hadoop-internal dataflow choice inside hadoop-engineer's ownership (`_work/` is Hadoop-owned; the curated-only rule applies to Spark), consistent with §5.8 and K1; treated as routine, sent to review, reported to the human.
2. The design note was written after the code (item 1 asked for it first); it is complete.
3. One guard block (a read-only `awk` over a scratch log, B10-type), verbatim in the agent report, not retried; not needed.

## Items

| # | Result | Tests |
|---|---|---|
| 0 | R12-NIT-1 comment; R12-NIT-2 kept works assert empty issues | SourceNormalizerSuite (2) |
| 1 | HADOOP.md: "Non-canonical identifiers", "ORCID normalizer", "Job 3: exact identifiers"; job table now 11 jobs; graph, reject codes, `_work`, reports, retention | — |
| 2 | ORCID normalizer `orcid-summary-v1`: DBLP split-safe scanner generalized (record element and root as parameters); DS1 malformed cases rejected once each (MALFORMED_KEY ×2, MISSING_KEY, RECORD_PATH_MISMATCH (new), MALFORMED_DOI, XML_PARSE_ERROR); Phase 3 cases too; non-canonical fixture accepted and counted (ORCID:orcid 1, ORCID:doi 1); NAME_NOT_PUBLIC (new); org IDs and unsupported types → `UnsupportedIdentifier`; non-work claimed IDs stay on the `PersonRecord`; `self` → CLAIMED_WORK_ID, other relationships → RELATED_WORK_ID, missing relationship counted, no occurrence | OrcidNormalizerSuite (7) |
| 2b | Non-canonical counting in jobs 1, 2 and ORCID (`ScholarChain.NonCanonicalId`, `<SOURCE>:<namespace>`), the validator's carrier rule; Hadoop flags exactly what `parsers.py` flags on every committed sample (DupDoiB24, p4-0022, W…0004, …119X, …1202) | OrcidNormalizerSuite "non-canonical: …" |
| 3 | Job 3 `exact-identifiers`: group-prefix partitioner/comparator on `<namespace>:<value>`; core validation in normalizer and mapper; relations RECORD_ID, WORK_ID, AUTHOR_ID, RELATED_WORK_ID, CLAIMED_WORK_ID; counters (`ScholarChain.ExactIdentifiers`: OCCURRENCES, per namespace, per relation, KEYS, DUPLICATE_KEYS, CROSS_SOURCE_KEYS, CONFLICT_KEYS, …); reports `exact-identifier-groups` (≤ 50 per reducer) and `exact-identifier-conflicts`; no conflict record (K1) | ExactIdentifierSuite (8) |
| 4 | Wiring: pipeline, manifest, retention, LocalSampleRun; job 2 counter bound 110 of 120 | RunLayoutSuite, SourceJobPolicySuite, SourceC5Suite, SourceR5Suite |

## Sample run (agent; `LocalSampleRun` twice, same run ID, 2 reduce tasks, max 50, `chunk-sorted-v1`)

- 11 jobs. orcid-normalize: 21 input, 10 person records, rejected MALFORMED_KEY 3, MISSING_KEY 2, RECORD_PATH_MISMATCH 2, MALFORMED_DOI 2, XML_PARSE_ERROR 2. Non-canonical: ORCID doi 1, orcid 1; DBLP doi 1; OPENALEX doi 1; CROSSREF doi 1.
- Occurrences: 705 + 80 + 24 = 809 = job 3 OCCURRENCES. Per namespace: doi 442, dblp 286, openalex 40, orcid 38, arxiv 3. KEYS 766, DUPLICATE_KEYS 23, CROSS_SOURCE_KEYS 17, CONFLICT_KEYS 2.
- Determinism: 256 files each, 155 data files, 0 differ; `counters.json` identical after replacing the root path; `run-manifest.json` differs only in start time and root.

## Assumptions and risks (agent)

- An ORCID claimed work is one `activities:group` (IDs from group-level `external-ids`; title and year from the first work summary); only employments count as employers; an invalid claimed DOI rejects the record (validator rule); non-canonical counted per value before the duplicate policy.
- XML matched by qualified name (other namespace prefixes would not be read); one identifier's distinct records held in memory per reduce call; ORCID non-self relationships tested only on crafted records; an ORCID reject excerpt could show name text if a malformed record lacks its namespace header; check runtime 455 s (thin margin under 500 s).

## Agent's test results

`sbt -batch check` exit 0 (455 s): Python 322, tests 16, hadoop 168, core 384. markTestRun `inputs-sha256=f669a4f4d2d347db6a3656419b6e93fde546facefe576e66bc69e5e89f84c0c7 over 298 relevant files`.

## Orchestrator verification (§8.2)

- Timer stopped.
- No sbt, java or `tail -f` left; no change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs`; no `modules/core` or `datasets` file newer than R14.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-hp1.log 2>&1`: **exit 0** (observed, 11:03:52 to 11:10:50 EST; 407 s). Python 322, core 384, hadoop 168, tests 16. markTestRun `inputs-sha256=f669a4f4d2d347db6a3656419b6e93fde546facefe576e66bc69e5e89f84c0c7 over 298 relevant files`, equal to the agent's hash.
- HP1 accepted as verified COMPLETE, pending review R15 (`work-order-R15-code-reviewer.md`).
