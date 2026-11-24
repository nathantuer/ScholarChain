# Phase 8 agent reports (summaries; orchestrator-verified where stated)

Every report used the `docs/agents.md` §7 contract. The orchestrator treated each as unverified and
ran `sbt -batch check` itself before accepting code changes (§8.2); results in
`progress-ledger.md` and `test-report.md`.

| Order | Agent | Status | Files | Agent's own validation | Orchestrator verification |
|---|---|---|---|---|---|
| S8-0 | storage-engineer | COMPLETE | STORAGE.md §16 (design) | none (Markdown only, O1) | R-D8 review |
| R8-0 | rag-engineer | COMPLETE | `modules/rag/RAG.md` (design) | none (Markdown only, O1) | R-D8 review |
| docs | web-fetch ×2 | — | none | public pages only | archived `bedrock-titan-verification.md` |
| S8-0R | storage-engineer | COMPLETE | STORAGE.md §16 rewritten, §5 annotated | none | R-D8-2 APPROVE |
| R8-0R | rag-engineer | COMPLETE | RAG.md rewritten | none | R-D8-2 APPROVE |
| B8-1 | build-engineer | COMPLETE | `build.sbt`, `project/Versions.scala` (comments) | `verifyBuildPolicy`, `rag/Test/compile`, `storage/Test/compile`, `scalafmtSbtCheck` exit 0; one AWS SDK version 2.46.8; Optional jars not on services | `sbt -batch check` exit 0, 2,045 passed, `32d108cb…2583` |
| D8-1 | domain-engineer | COMPLETE | core enums, `StableIds`, CONTRACTS.md §1/§3.5/§5.15/§11.13, `Phase8EnumExtensionSuite`, `stable_id_vectors_p8.py`, one line in `Phase6ContractSuite` | core suites 234 passed, 0 failed; frozen vectors unchanged | storage red as planned until S8-1 (hook refusals recorded) |
| S8-1 | storage-engineer | COMPLETE | `storage/embedding/*` (8 files), `testkit/FakeEmbedder`, `cli/EmbeddingCommands`, 11 main files modified, 5 new suites (51 tests), 8 suites modified, STORAGE.md §16.0/§12/§14/§15 | `storage/test` 521 passed, 0 failed, 4 ignored; `tests/Test/compile` exit 0 | `sbt -batch check` exit 0, 2,120 passed, `f7b2c0b9…e318` |

| R8-1 | rag-engineer | COMPLETE | `modules/rag/src/main/**` (12 files), `src/test/**` (7 files, 61 tests), `prompts/schemas/semantic-context-v1.json`, RAG.md §12 as built | `rag/testOnly scholarchain.rag.*` 61 passed; e301 dry run exit 0 (7,403 vectors) | `sbt -batch check` exit 0, 2,181 passed, `c0c01a10…a00b` |

| I8-1 | infra-engineer | COMPLETE | `storage-it/embedding.tf` (new), `vectors.tf`, `variables.tf`, `outputs.tf`, README §11 | `terraform fmt -check` 0, `validate` Success; no plan | R-P8-2 review |
| repair-01 | storage-engineer | COMPLETE | embedding runner, manifest reading, queue, retrieval timing, tests | `storage/test` 539 passed | check exit 0, 2,241 passed |
| repair-02 | rag-engineer | COMPLETE | providers, LocalPipeline, live wiring, live suites (not run) | `rag/test` 81 passed; dry run default heap, 7,403 | check exit 0, 2,241 passed |
| T8 | test-engineer | COMPLETE | `tests/.../semantic/` (2 files, 22 tests) | 22 passed; T7 10/10 | check exit 0, 2,241 passed |
| repair-03 | infra-engineer | BLOCKED-ON build-engineer for a `RequiresAws` run path (H8-6); infra items done | README §11.2/§11.4, `variables.tf` | fmt 0, validate Success | R-P8-3 |
| repair-04 | storage-engineer | COMPLETE (agent) | credential classification, fatal tests, put counting | `storage/test` 545 passed | **check exit 1** (T8 counter invariant) |
| repair-05 | rag-engineer | COMPLETE | Bedrock credential class, `corpus-rejected.jsonl`, `--shard`, timeouts | `rag/test` 91 passed | check exit 1 (storage defect), then exit 0 |
| repair-06 | storage-engineer | COMPLETE | counters before `finishRun`; report/finish requests in cost book | storage 84, T8 22/22 | **check exit 0, 2,258 passed, `ce6ff334…f137`** |

| S8-7 | storage-engineer | COMPLETE (its BLOCKED-ON for stale tests not applicable: Markdown) | STORAGE.md:43 redacted | grep: no other private path | final check exit 0 |
| I8-2 | infra-engineer | COMPLETE | `storage-it/iam.tf` (`WriteVectors` test index only), README §9.1, §11.2-§11.4 | fmt 0, validate Success | R-C8 APPROVE |
| B8-2 | build-engineer | COMPLETE | `project/AwsIntegrationTest.scala` (new), `project/BuildPolicy.scala`, `build.sbt` | `verifyBuildPolicy` 0; refusal and dry run observed; no live test | **final check exit 0, 2,258 passed, `cb160459…2814`**; R-C8 APPROVE |
| I8-3 | infra-engineer | COMPLETE | README §9.3, §11, §11.1, §11.4 step 6 (opt-in command) | text checked against the code | R-C8 APPROVE |

## R8-1 details worth keeping

- Not built: live wiring of `build-corpus` (S3) and `ingest` (refuse with `LIVE_WIRING_NOT_BUILT`
  after all argument checks); live `RequiresAws` suites (`TitanLiveIT`, `VoyageLiveIT`,
  `RetrievalLiveIT`); CLI flags `--shard`, `--config`; a dry-run CLI test on a Parquet fixture.
- Smoke check (e) (cross-window profile) cannot pass with the lexical offline embedder; the test
  asserts the window filter and inclusion only; (f) not written. On the real corpus, (b) topic, (c)
  community and (g) paper found the expected document at rank 1; (d) institution and (e) did not
  reach the top 5 (lexical embedder; not a semantic measurement).
- `sourceDatasets` fell back to run level for all 7,403 units; paper `source` omitted for all 542.
- The dry run needs `-J-Xmx6g`.

## S8-1 details worth keeping

- All eight Phase 7 deferred NITs fixed with tests (STORAGE.md §16.9).
- As-built deviations (STORAGE.md §16.0): unit lines carry the document content; Phase 7
  `VectorLoader` writes `ingestRunId` = graph run (keeps T7 gate 5 byte-identical reloads); a
  non-retryable batch failure dead-letters at once; ingest rejections are final and the run ends
  `FAILED` (`UNITS_REJECTED`); `--verify` is read-only; `embedding-status` needs `--graph-run`.
- Not built (declared open, §16.0 items 14-17): per-batch timing split; `StorageSettings` parsing of
  cost and index-binding configuration (passed as values); S3 exact-search fallback (O4); SQS queue
  adapter (H8-3, Experiment C); `S3VectorsIT` additions; tests for the 20 MiB put cut, a canonical
  header SHA-256 literal, attempts with another manifest SHA, and two planner reasons unreachable
  through `plan`.
- Guard block (python heredoc, "secret path" over-block on Scala text), not retried; Edit tool used.
- The agent exceeded the 3-runs-per-group guidance once (compile errors) and ran the full
  `storage/test` once; disclosed.
