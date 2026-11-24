# Work order S8-1: storage-engineer, Phase 8 embedding ingestion and retrieval (implementation)

Budget: 150 minutes wall clock, in the milestones below. At the budget, return a partial report
(what is done and tested, what is not). Write `modules/storage/**` only. Follow
`docs/agent-runs/phase-08/phase8-common-rules.md`. Implement **STORAGE.md §16 as repaired after
R-D8** (rulings O7, O9 in `decision-register.md` bind; where §16 and O9 differ, O9 wins and you
fix §16). No AWS, no paid API, no Terraform, no Git writes. Report with the `docs/agents.md` §7
contract.

## State of the tree when you start

D8-1 (domain-engineer) has added `SummarySubjectType.Institution` (`INSTITUTION`, kinds
`in1:`/`inf1:`) and `DocumentType` values `COMMUNITY_PROFILE`, `COLLABORATION_PATH`,
`TOPIC_SUMMARY`, `INSTITUTION_SUMMARY`. Storage **does not compile** until milestone 0 (the
exhaustive match in `vectors/VectorMetadata.scala:102-124` under `-Werror`). B8-1 added rag build
dependencies (no storage change).

## Milestones (in order; test each before the next)

0. **Compile again**: an `Institution` case in `VectorMetadata` (subject → `institutionIds`
   metadata on the topic-institution index, per §16.6) and any other exhaustive match in storage
   main or test code. Keep Phase 7 behaviour for the existing subjects. Run the Phase 7 vector
   suites (`VectorSuites`, `VectorLoaderSuite`, `IndexSchemasSuite` or their real names).
1. **Phase 7 deferred NITs** (`docs/agent-runs/phase-07/human-gate.md` §5a, all eight), each with
   a test where the NIT asks for one. Record each fix in §16.9.
2. **Embedding port and descriptor** (§16.1): `EmbeddingProvider`, `EmbeddingModelDescriptor`,
   canonical version string (one function), `Embedder` returning vectors plus `inputTokens` and
   `inputChars`, `EmbedError` with `retryable`, answer checks, `testkit.FakeEmbedder`
   (`offline-test`), refusal of `offline-test` on live paths.
3. **Index schemas** (§16.6): `subjects` added with `subject` kept (T7 compatibility, M7);
   `embeddingModel` filterable; the non-filterable key lists; the validator accepting `ch1:` keys
   on chunk units; the CLASSIC worst case pinned in a test (1,417 bytes as computed, or your exact
   recomputation). Phase 7 `VectorLoader` keeps working (migrate its tests deliberately, list them).
4. **Corpus unit and planner** (§16.2, §16.3): `CorpusUnit`, `ChunkSpec` (exact substring in code
   points; `ch1:` recomputed), validation reasons, duplicates and slot conflicts, `corpusRunId`,
   manifest header and parts (put-if-absent, SHA-256), bounds (`maxUnitsPerRun` default 10,000;
   larger refused, never truncated), registry entries.
5. **Queue port and runner** (§16.4, §16.5): manifest-backed queue; S3_VECTORS registration and
   occupant claim; `describeIndex` against the descriptor; `getVectors` first (skip unchanged,
   `KEY_TEXT_CONFLICT`, `STALE_MODEL`), then documents (summary and chunk docs), embedding batches
   (Titan batch 1), `PutVectors` batches, bounded retries with injectable sleep, dead letters after
   `maxReceives`, per-unit outcomes, RunLedger per attempt with `BATCH` steps and counters, resume
   of a partial run, `costAndObjects` report section with configured unit prices labelled as
   assumptions.
6. **Retrieval port for Phase 9** (§16.7): `SemanticRetrieval` with typed `SearchFilters`
   (`subjectId`, `researcherId`, `communityId`, window, `topicIds`, `institutionIds`,
   `documentType`, `sourceDataset`), `topK` 1..100, model-compatibility check against the index
   binding, `SearchHit` (score, key, metadata, `textS3Uri`, `evidenceRef`, derived `subjectType`),
   `fetchText` with `textHash` verification (summary and chunk documents), and no metric values
   returned as authoritative.
7. **CLI** (§16.10): only the read-only `StorageLoadMain` commands §16 lists (for example
   `embedding-status`, `verify-embedding-manifest`), refusing without `--profile` as in Phase 7;
   the library entry points rag's CLI calls. `load-vectors` behaviour as §16 states.
8. **Docs**: §16 updated to what was built; §15 status lines; §12 gate mapping for G1-G6.

## Conditions from review R-D8-2 (ruling O10; see `review-R-D8-2.md`)

- MINOR-1: `fetchText` on a `ch1:` hit verifies the parent (`ss1:` recomputed, `textHash`,
  substring) and returns `parentSummaryId`, `startChar`, `endChar`.
- MINOR-2: offsets index `summary.text` exactly as stored (code points); no normalization.
- MINOR-3: `EmbeddingCommands` signatures match the rag CLI (`--manifest`, `--verify`,
  `--confirm-run` = graph run; planning to S3 requires profile and confirmation).
- MINOR-4: `sourceDatasets` meaning as O10 states; document it.
- MINOR-5: every T7-used symbol stays source-compatible (`IndexSchemas.all(Dim)`,
  `VectorMetadataBuilder.textHash`, `VectorValidator.filterableBytes`/`totalBytes`/`MaxMetadataKeys`,
  `MetadataValue.Str`/`StrList`, package contents under wildcard imports).
- MINOR-6: add the new `[U]` items to STORAGE.md §14.
- NIT-2, 3, 6, 9 and the storage side of NIT-8 fixed in §16/§14.

## Tests (module-local, on fakes; prompt §6 cases that storage owns)

At least: serialization round trips (unit line, header, descriptor, outcomes); version string
stability; vector key stability; duplicate units (repeat once, conflict rejected); slot conflict;
malformed metadata (each reason); missing source reference; chunk ID recompute and substring
check; source-pointer round trip with hash verification (tampered document → `TEXT_HASH_MISMATCH`);
idempotent rerun (second run: every unit `SKIPPED_UNCHANGED`, zero embed calls, zero puts, store
byte-identical); changed text for a slot; stale model (`STALE_MODEL`); retry bounds (transient
embed and put errors retried N times, then dead-lettered; non-retryable not retried); partial-run
recovery (fail mid-run, rerun completes without re-embedding done units); RunLedger counters and
steps; `costAndObjects` counts; retrieval filters (each filter, unsupported filter refused), `topK`
bounds, model-mismatch refusal; a test that `SearchHit` carries no metric values; `offline-test`
refused by the live path.

## Validation

Short sbt commands only (common rules): `storage/testOnly` on the suites you touched, at most 3
runs per milestone group, then `storage/scalafmt; storage/Test/scalafmt` once at the end. Also
`sbt -batch "tests/Test/compile"` once at the end to show T7 still compiles (report the result; do
not edit `tests/**`).
