# Phase 8 test report

**All results below are local. No AWS, Bedrock, Voyage or other paid service was called. No live
measurement exists.** The offline embedder (`offline-test`, hashed tokens) is a deterministic test
double, not a semantic model; its rankings are lexical.

## 1. Orchestrator `sbt -batch check` runs (§8.2)

| After | Exit | Passed | Failed | Ignored | `inputs-sha256` (files) |
|---|---|---|---|---|---|
| Phase 7 baseline (`ae046ce`) | 0 | 2,045 | 0 | 5 | `a5f21b1c…513b` (563) |
| B8-1 (build) | 0 | 2,045 | 0 | 5 | `32d108cb…2583` (563) |
| S8-1 (storage) | 0 | 2,120 | 0 | 5 | `f7b2c0b9…e318` (581) |
| R8-1 (rag) | 0 | 2,181 | 0 | 5 | `c0c01a10…a00b` (601) |
| repair-01, repair-02, T8 | 0 | 2,241 | 0 | 8 | `c5ea0f8f…dc6e` (610) |
| repair-03, 04, 05 | **1** | 2,255 | **2** (T8 1b, 6c) | 8 | `bca7419d…cd18` (611; marker not written) |
| repair-06 | 0 | 2,258 | 0 | 8 | `ce6ff334…f137` (611) |
| closing changes (B8-2, I8-2, S8-7) — **final** | **0** | **2,258** | **0** | 8 | `cb16045910c2d10939eca572f419e8f73cb108e97f1131cfcee01a6d43372814` (612) |

Per project at the final run: 257, 497, 654, 546 (4 ignored), 91 (3 ignored), 147 (1 ignored), 66.
`verifyBuildPolicy` in that run: "... forked AWS-isolated tests, RequiresAws excluded by default,
and the awsIntegrationTest opt-in gate OK". The opt-in variables were explicitly unset. Only
Markdown (infra README, evidence) changed after it, so the marker stays current.

Closing focused validation (build-engineer, B8-2): `verifyBuildPolicy` exit 0; default
`testOptions` exclude the tag; `awsIntegrationTest` refused without the opt-in before compiling;
`--dry-run` listed the 7 suites offline; a negative policy test (tag included, isolation removed)
failed as intended. Terraform (I8-2): `fmt -check` exit 0, `validate` Success, credentials unset, no
plan.
The failed run: T8 found that the RunLedger header `s3PutRequests` (16) differed from the result
(20) after repair-04; repair-06 fixed the storage code; T8 was not changed.
Between D8-1 and S8-1 the tree did not compile by design (storage's exhaustive match); the Stop
hook's two refusals are recorded in the ledger. No orchestrator check was run on that state.

Phase 8 added 213 executed tests (2,258 − 2,045) and 3 ignored live suites.

## 2. Tests not run because AWS access was withheld (H8-5)

`RequiresAws`, excluded from `sbt check` and never run. Since B8-2 they can be run only through the
explicit opt-in command `awsIntegrationTest` (H8-6), which nobody has run:

- Phase 7 (unchanged): `S3ObjectStoreIT`, `DynamoDbTableIT`, `NeptuneIT`, `S3VectorsIT` (storage,
  4 ignored), plus 1 ignored suite in the `tests` project count as before.
- Phase 8: `TitanLiveIT`, `VoyageLiveIT`, `RetrievalLiveIT` (rag, 3 ignored).

## 3. Phase 8 suites (agents' targeted runs; all included in the last orchestrator check)

- core: `Phase8EnumExtensionSuite` (11).
- storage: `EmbeddingDescriptorSuite` (9), `EmbeddingPlannerSuite` (15), `EmbeddingIngestRunnerSuite`
  (16), `EmbeddingRepairSuite` (16), `SemanticRetrievalSuite` (8), `EmbeddingCommandsSuite` (4), and
  new cases in Phase 7 suites (NIT fixes, schema migration, S3 Vectors adapter).
- rag (91 at the final run; per-suite counts below are from repair-02, before repair-05 added 10): `ProviderErrorClassSuite` 7, `LiveWiringSuite` 7, `CorpusBuilderSuite` 14,
  `RetrievalSmokeSuite` 15, `SemanticContextSuite` 5, `CorpusCliSuite` 4, `TemplatesSuite` 8,
  `ChunkerSuite` 5, `TitanEmbedderSuite` 5, `VoyageEmbedderSuite` 4, `OfflineEmbedderSuite` 3,
  `DescriptorSuite` 2, `LocalFileObjectStoreSuite` 2.
- tests: `T8SemanticIntegrationSuite` (22); T7 (10) unchanged.

## 4. Local e301 dry run (real corpus, offline embedder, in-memory stores)

`rag/runMain … RagCorpusMain dry-run` on the local copy of Phase 6 run e301
(`<private-backup>/graph-root`), after repair-02, default 1 GiB heap: exit 0 in 60 s.

| Index | Phase 6 (`p6-summary-v1`) | rag (`rag-summary-v1`) | Vectors |
|---|---|---|---|
| researcher-profile-v1 | 2,105 (headline window) | 3,378 (four other windows) | 5,483 |
| collaboration-community-v1 | 186 | 316 | 502 |
| paper-abstract-v1 | 4 | 538 (compact paper summaries) | 542 |
| collaboration-path-v1 | 50 | 0 | 50 |
| topic-institution-summary-v1 | 415 topics | 411 institutions | 826 |
| **Total** | **2,760** | **4,643** | **7,403** |

Rejected 0; plan rejections 0; chunked documents 0 (longest text 2,072 code points); duplicates 0.
Exclusions (counted, not padded): communities below 5 members 150 / 45 / 49 / 98 / 233 per window;
paper `source` omitted 542; `sourceDatasets` run-level fallback 7,403; institutions without facts
0; undated works 0. Ingest counters: 7,403 completed, 520 offline embed calls, 8,647,589 input
characters, 77 `GetVectors` and 77 `PutVectors` calls (40,092,786 request bytes), 679 DynamoDB
requests (fakes), 0 retries, 0 failed, 0 dead-lettered. Smoke queries on the real corpus
(lexical): topic, community and paper found at rank 1; institution and cross-window profile not in
the top 5 (not a semantic measurement). Report: `e301-dry-run-corpus-report.json` (first run; the
repair-02 rerun had identical counts).

## 5. Flaky or environment-dependent behaviour

- Agent shells stop commands after about 3 minutes; agents ran targeted suites and the orchestrator
  ran the full check. Watchdog "stalled" notices arrived after several agents had delivered their
  reports; files were quiet each time.
- The orchestrator's Stop hook started `sbt check` runs that overlapped with agent or orchestrator
  runs twice (a late attempt timed out without a failure record; the R8-1 check started while a
  hook run finished). No test failure resulted; the two long checks took about 25 minutes.
- None of the Phase 8 tests use the network, real time or randomness without a fixed seed.
