# Package A2: domain-engineer report (condensed) and orchestrator verification

## Report (as returned): STATUS COMPLETE

**New records** (schema version 1, SCHOLARCHAIN-derived, `PreResolutionRecords.scala`):
- **MentionTeam**, key `sourceWorkId` (sw1): source, sourceRecordId, workId, year, mentionIds in position order, authorCount (0 allowed, so there is one team per retained work).
- **MentionAuthorship**, key `mentionId`: sourceWorkId, workId, position, authorCount, year.
- **MentionPairCandidate**, key `pairId` (mp1): canonical mentionA and mentionB, positions, teamSize, sourceWorkId, workId, year.
- **MatchCandidate**, key `candidateId` (mc1): candidateKind (MENTION_MENTION, WORK_WORK, MENTION_PERSON_RECORD), leftId, rightId, sorted and distinct blockKeys, finite features, featureSetVersion. No decision, score or threshold field (tested).

**Validation:**
- mention IDs are recomputed from (source, sourceRecordId, position);
- sw1, mp1 and mc1 are recomputed;
- self-pairs and wrong order are rejected, never swapped;
- teamSize ≥ 2; positions lie in 1..teamSize;
- provenance must cite the source work or both compared IDs;
- the `dblppid` rule also applies to feature keys.

`MentionPairs.expand` gives n(n−1)/2 pairs, tested for n = 1, 2, 3, 4, 7 and 50. `consolidate` merges only provenance; any other difference between duplicates is a conflict.

**Proposed IDs** (CONTRACTS §3.5 and §10.2, "proposed, awaiting human sign-off"):
- `sw1 = H(sourceType, normalized sourceRecordId)`
- `mp1 = H(A, B)` (canonical order)
- `mc1 = H(kind, left, right, featureSetVersion)`

All three have independent Python vectors (`stable_id_vectors_p4.py`, 12 vectors).

**Normalization** (`normalize/TextNormalization.scala`, `BlockingKeys`):
- NFC; lower-casing with `Locale.ROOT`; DBLP suffixes preserved; diacritics kept in `normalizedName`;
- blocking keys are separate named functions;
- format characters kept in names but removed in titles.

**Layout and envelope** (`layout/CuratedLayout.scala`):
- path `{root}/curated/{record-type}/source={key}/snapshot={label}/run=run-<uuid>/`;
- derived records use `source=scholarchain/snapshot=run-<uuid>`;
- the run manifest is under `run-manifests/`;
- `Json.canonicalLine`; files `part-r-NNNNN.jsonl.gz`; lines sorted by record key; `_SUCCESS` last.

CONTRACTS §6.2 documents three deviations from README :2269 and shared contract S3 (`run=` instead of `run_id=`, because of the colon; an explicit `source=`; the record type first). **These need human sign-off.**

**HadoopConfig** (additive; required keys, each with a `SCHOLARCHAIN_` env var):
- `scholarchain.hadoop.output-root`, `oversize-team-threshold` (flags and counts only), `max-block-size`, `oversize-block-policy`, `reduce-tasks`;
- `blocking.title-prefix-words`, `blocking.title-word-min-length` (named "words" because the secret-key rule rejects "token");
- optional `job-reduce-tasks.<job>`.

**abstractTextRef format:** `<input URI>#abstract-ref-v1;source=…;record=…;field=…`, with parse, record and input checks. The v1 WorkRecord validator is not tightened (human decision).

**R3-N1:** CONTRACTS §5.5. The linked version supersedes the ingest version in resolved outputs, through `parentRunIds`, never by time. Checked by `Validators.linkedMentionErrors`.

**Additivity:**
- the 21 accepted fixtures, `vectors-v1.json`, `reference.conf` and `local-example.conf` are unchanged;
- `field-sets.json` +49/−0;
- a test checks that all 24 existing ID kinds keep their codes and order.

**Risks:**
- sw1, mp1 and mc1 are accepted wherever any stable ID is (as `src1` was);
- the layout deviates from the S3 order;
- the tag-strip regex is simple;
- feature names in the fixtures are illustrative.

**Guard block:** `sbt -batch check > … ; … grep …` was blocked (test-marker heuristic). Not retried; the agent ran plain `sbt -batch check`.

## Orchestrator verification (§8.2)

`sbt -batch check`: **exit 0**. core `Passed: Total 289`; tests `Passed: Total 16`; `datasetPythonTests: OK: Ran 238 Python tests`; manifest validation OK; `markTestRun … inputs-sha256=44b8eca5335f70c403ba1f7e2b45c19ebc2feadeac85f68a34f9b0988b87ac29 over 175 relevant files`, equal to the agent's value.

Accepted fixture directory diff: only `field-sets.json` (+49). All changes are under `modules/core/**`. Independent review is pending (with package A as a whole). **G2 sign-off items:** CONTRACTS §10.2, P4-a to P4-i.
