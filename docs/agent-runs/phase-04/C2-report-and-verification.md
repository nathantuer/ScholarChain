# C2 (hadoop-engineer): R3 corrections and README job 2 for OpenAlex and Crossref (2026-11-11)

**Agent status:** COMPLETE. 02:01:29 to 04:04:47 EST (about 123 of 150 min). Work order: `work-order-C2-hadoop-engineer.md`. No core, contract or stable-ID change; no BLOCKED-ON item.

## What was built

- R3-MINOR-1 (a)-(c), MINOR-2 (guard injected into `DblpRecordScanner`), MINOR-3 (`MentionTeamsMapperSuite`), NIT-1 (fixed a real defect: a `%` in a root broke; `JobSupport.path` now goes through `new Path(new URI(s))`; glob characters documented as unsupported), NIT-2.
- README job 2 as two MapReduce jobs:
  - `source-normalize`: per-record normalization, plus the duplicate and conflict policy keyed by source record ID;
  - `source-rekey`: re-keys mentions, attributes, venues, institutions and topics, and merges identical embedded entity copies.
- Normalizers `OpenAlexNormalizer` (`openalex-works-v1`) and `CrossrefNormalizer` (`crossref-works-v1`, rawName rule `crossref-raw-name-v1`).
- New files: `source/SourceRecords.scala`, `source/OpenAlexNormalizer.scala`, `source/CrossrefNormalizer.scala`, `jobs/SourceNormalizeJob.scala`, `jobs/SourceRekeyJob.scala`; tests `MentionTeamsMapperSuite`, `SourceNormalizerSuite`, `SourcePipelineSuite`.
- `HADOOP.md`: job graph, the "Job 2: external source normalization" section, and a table of source fields not preserved.

## Agent's decisions flagged for the human

1. Mention teams and pairs (the internal stages implementing README job 6) still read **DBLP works only**; job 2 works do not feed them. README job 6 says "every retained work". Extending them changes job 1/6 keys and paths, so it was left for a decision.
2. Invalid identifiers keep the work, as in job 1, except an OpenAlex `doi` failing core's DOI rule, which rejects (`MALFORMED_DOI`) because it decides the work ID.
3. Crossref `venueId` stays null; `container-title[0]` goes to `SourceWorkAttributes.venueText`.
4. Job 1 additionally counts `ScholarChain.Output/SOURCE_WORK_ATTRIBUTES`.
5. Run manifest stage renamed `hadoop-dblp` → `hadoop-ingest`.
6. Six `reject-v1` codes added before Phase 4 acceptance (no existing code changed): `MALFORMED_JSON`, `NOT_AN_OBJECT`, `MALFORMED_DOI`, `MALFORMED_AUTHORS`, `MALFORMED_TITLE`, `MISSING_RECORD_TYPE`.
7. **Identifiers dropped without a per-value report:** `referenced_works`, `related_works`, `observed_orcids`, `lineage`, `affiliations[].institution_ids` (listed in HADOOP.md only). This may conflict with CONTRACTS.md §2.1 ("never discarded silently").
8. Valid Crossref relation DOI/arXiv values cannot be `UnsupportedIdentifier` (§5.6 rejects values that normalize). They are reported as the field diagnostic `RELATED_WORK_ID_NOT_PRESERVED`, pending CP gap (a)/(h).

## Sample run (agent, `hadoop/Test/runMain scholarchain.hadoop.LocalSampleRun`, exit 0)

Inputs: all DBLP samples; the real OpenAlex and Crossref API samples (`api-2026-11-05`); the synthetic Phase 4 fixtures, valid and malformed (`synthetic-phase4`). All five jobs ran.

**`source-normalize`:**
- INPUT 37 (OPENALEX 18, CROSSREF 19); ACCEPTED 22, REJECTED 15, DUPLICATE 0, CONFLICT 2, MISSING_KEY 2.
- Rejects by reason: MALFORMED_JSON 2, NOT_AN_OBJECT 1, MISSING_KEY 2, MALFORMED_DOI 1, MALFORMED_AUTHORS 2, EMPTY_AUTHOR 2, MALFORMED_KEY 1, MISSING_TITLE 1, MALFORMED_TITLE 1, DUPLICATE_KEY_CONFLICT 2.
- WORK_RECORDS 22, UNSUPPORTED_IDENTIFIERS 97, ABSTRACT_REFS 6. All 10 real-sample works were accepted.

**`source-rekey`:** INPUT 116, ACCEPTED 101, DUPLICATE 15; AUTHOR_MENTIONS 51, SOURCE_WORK_ATTRIBUTES 22, INSTITUTIONS 12, TOPICS 15, VENUES 1.

Two malformed invalid-ORCID cases are rejected for another defect in the same record (`EMPTY_AUTHOR`, `MISSING_TITLE`); the ORCID keep-the-work policy is shown by crafted unit tests.

## Guard blocks (agent, verbatim; not retried, Read tool used instead)

Twice, on a read-only `grep` (core sources, and a scratchpad log), both containing a `.*` regex (the B10 dot-glob over-block class):

```
BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4)
```

## Agent's test results

`sbt -batch check` exit 0: tests 16, core 328, hadoop 67, Python 275; `inputs-sha256=d5d048e4…19d8aa` over 250 files. Note: `PipelineSuite` takes 13-16 min (giant-team pairs), so `sbt check` is about 19 min.

## Orchestrator verification (§8.2)

- No leftover sbt or java process (`pgrep`). Budget timer stopped.
- Scope: changes only under `modules/hadoop/**` (plus the existing `modules/core` work from C0/C1/D1, unchanged set) and `docs/agent-runs/**`.
- `sbt -batch check > scratchpad/orch-check-c2.log 2>&1`: **exit 0** (observed, finished 04:23 EST). tests 16, hadoop 67, core 328, Python 275, all passed. markTestRun `inputs-sha256=d5d048e4d2fa28dc1b3de2663fdc0014832a135abf63abfcd30d8552cb19d8aa over 250 relevant files`, equal to the agent's.
