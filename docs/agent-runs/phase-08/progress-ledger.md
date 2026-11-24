# Phase 8 progress ledger (orchestrator)

Times are local, 2026-11-23. Nothing here involved AWS, a paid API, or a Git write.

## Start

- Baseline: `ae046ce` (Phase 7, human-committed); `git status` clean; test marker current from the
  Phase 7 final orchestrator check (`inputs-sha256=a5f21b1c…513b`, 2,045 passed, 0 failed).
- Scope report presented and stopped (human message 1); human authorization received (message 2,
  `prompt.md`). Decisions recorded in `decision-register.md` (B-25, P8-0, H8-1 to H8-5, Q1-Q3,
  rulings O1-O8).
- Professor Q&A (Q1-Q3): not in the repository; recorded as human-reported; source requested in the
  final report.
- Guard block O6 (transcript copy); not retried.

## Design round

- Parallel (ruling O1): S8-0 (storage-engineer, STORAGE.md §16) COMPLETE; R8-0 (rag-engineer,
  `modules/rag/RAG.md`) COMPLETE; two web-fetch agents (Titan V2, Voyage `voyage-4-lite`) returned
  facts, archived in `bedrock-titan-verification.md`. No sbt run; Markdown only.
- RAG.md §11 open items resolved as routine rulings (O7). S8-0 length over budget accepted (O8).
- R-D8 (code-reviewer) started on both designs.
- Prepared: `work-order-D8-1-domain-engineer.md`, `work-order-B8-1-build-engineer.md`.

- R-D8: REQUEST-CHANGES (0 BLOCKER, 8 MAJOR, 11 MINOR, 6 NIT), archived `review-R-D8.md`;
  shared-contract rulings O9.
- Design repairs in parallel (Markdown only, O1): S8-0R (STORAGE.md §16 rewritten, 391 lines; §5
  annotated) and R8-0R (RAG.md rewritten, 377 lines) COMPLETE. Both agents resumed with their
  context.
- R-D8-2 (re-review) started. Prepared: `work-order-S8-1-storage-engineer.md`,
  `work-order-R8-1-rag-engineer.md`.

- R-D8-2: APPROVE (0/0/6 MINOR/9 NIT), archived `review-R-D8-2.md`; minors carried as conditions
  (O10).

## Build round

- B8-1 (build-engineer) COMPLETE: build.sbt (rag: bedrockruntime and apache-client 2.46.8;
  parquet-hadoop and shaded Hadoop in `Optional`; `VOYAGE_API_KEY` blanked in rag tests; storage
  comment), Versions.scala comments only. One AWS SDK version (2.46.8) on every classpath; no
  Optional jars on services. The agent was later flagged "stalled" by the watchdog after its report
  had been delivered (as in Phase 7); its files were quiet.
- The orchestrator's Stop hook started its own `sbt check` while the orchestrator's check ran; it
  waited for the lock and timed out without a failure record ("attempt started late"). Not a test
  failure.
- **Orchestrator `sbt -batch check` (§8.2) after B8-1: exit 0.** Projects 257, 654, 486, 457
  (4 ignored), 147 (1 ignored), 44: **2,045 passed, 0 failed**.
  `inputs-sha256=32d108cb79891086cc91c7f29d38b45dae6f6ce2ffbdb9e611b250567bc32583` over 563
  files (same before tests and at build load). Log: `<scratchpad>/check-b81.log`.

## Core round

- D8-1 (domain-engineer) COMPLETE: `SummarySubjectType.Institution` (last), `DocumentType`
  `COMMUNITY_PROFILE`, `COLLABORATION_PATH`, `TOPIC_SUMMARY`, `INSTITUTION_SUMMARY`;
  `summarySubjectKinds(Institution)`; CONTRACTS.md §1, §3.5, §5.15, §11.13; new
  `Phase8EnumExtensionSuite` (11) and a stdlib Python cross-check script. Agent's core run: 234
  passed, 0 failed (frozen-vector suites unchanged). One guard block reported by the agent (B10-type
  over-block on a `sed` ANSI-strip pipeline), not retried.
- As planned, the orchestrator's Stop hook then ran `sbt check` twice and refused: storage
  `VectorMetadata.scala:102` non-exhaustive match (`Institution`). Status BLOCKED-ON storage-engineer
  (S8-1 milestone 0).
- S8-1 (storage-engineer) started.

## Storage round

- S8-1 COMPLETE (report archived in `agent-report.md`): `embedding` package (descriptor, corpus
  unit, manifest, planner, index bindings, queue, runner, retrieval), `FakeEmbedder`,
  `EmbeddingCommands`, eight Phase 7 NITs fixed with tests, STORAGE.md §16.0 as-built, §12, §14
  items 30-36. Agent: `storage/test` 521 passed, 0 failed, 4 ignored (RequiresAws);
  `tests/Test/compile` exit 0. One guard block reported (python heredoc on `VectorMetadata.scala`,
  "secret path" over-block), not retried; Edit tool used. Watchdog "stalled" notice after the
  report (files quiet).
- Orchestrator guard block (B2 over-block): a compound command that also printed the test marker;
  not retried; marker not read.
- **Orchestrator `sbt -batch check` after S8-1: exit 0.** Projects 257, 497, 521 (4 ignored),
  654, 44, 147 (1 ignored): **2,120 passed, 0 failed**.
  `inputs-sha256=f7b2c0b9bf8318c406b6f6d84a14fbda2c93b2a9eca975a35f7ef924d615e318` over 581
  files. Log: `<scratchpad>/check-s81.log`.
- R8-1 (rag-engineer) started.

## RAG round

- R8-1 COMPLETE: templates, corpus builder, chunker, descriptors and providers (Titan over
  `BedrockRuntimeClient`, Voyage over `java.net.http`, offline), semantic-context record and
  `prompts/schemas/semantic-context-v1.json`, `SemanticContextRetriever`, `LocalFileObjectStore`,
  `RagCorpusMain` with `dry-run`; 61 rag tests. Agent guard blocks (not retried): a recursive `rm`
  of its own scratch directory, and two grep/sed patterns (B10-type). Watchdog "stalled" notice
  after the report.
- **Local dry run on the real e301 copy** (offline-test embedder; lexical; in-memory stores; no
  AWS): 7,403 units planned, 7,403 vectors written, 0 rejected, 0 chunked (longest text 2,072 code
  points). Per index: researcher-profile 5,483; collaboration-community 502; paper-abstract 542;
  collaboration-path 50; topic-institution-summary 826 (415 topics, 411 institutions). Archived as
  `e301-dry-run-corpus-report.json` (SHA-256 `d463d41f…4d3f`; no private path). Needed
  `sbt -J-Xmx6g` (default heap ran out in the manifest read; manifest parts 95.8 MB because unit
  lines carry document text): sent to review.
- **Orchestrator `sbt -batch check` after R8-1: exit 0.** 257, 497, 654, 521 (4 ignored), 61, 44,
  147 (1 ignored): **2,181 passed, 0 failed**.
  `inputs-sha256=c0c01a10ec47c0d21323681aa611ce6125fdd02a65cc075590450b0a1267a00b` over 601
  files. Took 25 m 47 s (an R8-1 SubagentStop hook sbt overlapped its start). Log
  `<scratchpad>/check-r81.log`.
- R-P8 (code-reviewer) and I8-1 (infra-engineer, `infra/terraform/**` only, no sbt) started in
  parallel; neither changes files that tests read.

## Review and repair round

- I8-1 COMPLETE: `storage-it/embedding.tf` (new), `vectors.tf`, `variables.tf`, `outputs.tf`,
  README §11. Production indexes with the as-built non-filterable keys (7; 8 for paper), 1,024,
  cosine, float32, gated on `production_index_dimension` (default null); opt-in ingest role
  (`embedding_ingest_enabled`) and a read-only retrieval role; no create/delete actions, no `*`.
  `terraform fmt -check` exit 0, `terraform validate` "Success" (credentials unset). **No plan.**
  Cost estimate (README §11): about $0.11-0.14 per e301-sized ingestion, under $0.50 bound; Titan
  price an ASSUMPTION ($0.02 per million tokens, not verified). Scanners not installed.
- R-P8: **REQUEST-CHANGES (0 BLOCKER, 2 MAJOR, 6 MINOR, 10 NIT)**, archived `review-R-P8.md`.
  MAJOR-1 fatal embed errors not fail-fast; MAJOR-2 manifest held whole in memory (cause of the
  6 GB heap; H8-1 scalability). Ruling: both MAJORs are fixed now (not deferred); the live wiring
  that R8-1 left out (`LIVE_WIRING_NOT_BUILT`) and the live `RequiresAws` suites are built in
  repair-02 (built and tested offline, never run, H8-5).
- repair-01 (storage-engineer) started; `work-order-repair-02-rag-engineer.md` prepared.
- repair-01 COMPLETE (agent): MAJOR-1 (`EmbedErrorClass` Transient/Fatal/Invalid; fatal →
  `FAIL_FAST`, no dead letter, provider code kept, message never), MAJOR-2 (header-only reads,
  lazy per-part queue, parent stored once, streamed `earlierSlots`; residency test), MINOR-1, 2, 4
  (storage), 6 (storage tests), NIT-6, 7, 8; STORAGE.md §16.0 items 18-23. Agent: touched suites
  76 passed; `storage/test` 539 passed, 4 ignored; `rag/Test/compile`, `tests/Test/compile` exit 0.
  Acceptance deferred to the orchestrator check after repair-02 (one check covers both, §8.2).
- repair-02 (rag-engineer) started with repair-01's signature list.
- repair-02 COMPLETE (agent): provider error classes (fatal/transient/invalid), `LocalPipeline`
  keeps a summary only, MINOR-3/4/5/6, NIT-1..5, 9; **live wiring built** (`LiveWiring.scala`,
  `--config`, `rag-ingest.example.conf` placeholders, `AwsLiveFactory` lazy clients, SDK retries
  off) and tested with a fake factory only; `TitanLiveIT`, `VoyageLiveIT`, `RetrievalLiveIT`
  written, tagged `RequiresAws`, **not run**. Agent: `rag/test` 81 passed, 3 ignored. **e301 dry
  run rerun on the default 1 GiB heap: exit 0, 7,403 units, identical per-index counts and
  exclusions**; DynamoDB requests now counted (679). Manifest parts still 95.8 MB (no chunking in
  e301, so the parent-once change does not reduce it); the planner and fakes still hold the corpus in
  memory (dry-run scaling limit, documented).
- T8 (test-engineer) started; one orchestrator check will cover repair-01, repair-02 and T8.
- T8 COMPLETE (agent): `tests/.../semantic/T8Fixtures.scala`, `T8SemanticIntegrationSuite.scala`
  (22 tests: end to end over five indexes, G1, G2, G3, G5, idempotency, resume after injected
  failures, verify mode, determinism, prompt-injection pass-through, topK bounds); T7 10/10; no
  production defect found. `GraphReader` (Parquet path) not covered end to end (declared).
- **Orchestrator `sbt -batch check` after repair-01, repair-02 and T8: exit 0.** Projects 257,
  539 (4 ignored), 654, 66, 147 (1 ignored), 81 (3 ignored), 497: **2,241 passed, 0 failed, 8
  ignored** (all `RequiresAws`). `inputs-sha256=c5ea0f8f1677e384ee0c626a6e431daa993458075f35eb8a7ae4f96e493bdc6e`
  over 610 files. 24 m 42 s. Log `<scratchpad>/check-t8.log`. repair-01, repair-02 and T8 accepted
  on this check.
- R-P8-2 (code-reviewer) started: re-review of repairs, T8 and I8-1.
- **R-P8-2: APPROVE (0 BLOCKER, 0 MAJOR, 6 MINOR, 8 NIT)**, archived `review-R-P8-2.md`. MAJOR-2
  judged not to block H8-1 on the live path. Ruling: the pre-AWS-window items are fixed now
  (repair-03 infra, repair-04 storage, repair-05 rag); N-MINOR-4 goes to the human.
- repair-03 (infra-engineer): README §11.4 rewritten to the as-built CLI (no
  `LIVE_WIRING_NOT_BUILT`; `--config`, `--ingest-run`, `--attempt-run`, verify; live suites'
  environment variables); `production_index_distance_metric` restricted to `cosine`; a "human
  decision needed before apply" note on the Phase 7 loader's production-index grants (iam.tf
  unchanged). `terraform fmt -check` exit 0, `validate` Success. Reported BLOCKED-ON build-engineer
  for a different matter: **there is no run path for `RequiresAws` suites** (build.sbt:86, :114-123,
  :153-154; every project excludes the tag and isolates AWS credentials), so the live suites cannot
  be run without a human-approved build work order. Recorded as human decision item H8-6. One agent
  guard block (text over-block on "apply"), not retried.
- repair-04 (storage-engineer) started.
- repair-04 COMPLETE (agent): credential-provider failures → `Authorization`/`CREDENTIALS_UNAVAILABLE`
  (fatal; class/stack-frame package check, else fixed message markers; message never copied);
  two end-to-end store-fatal tests (no dead letter, later attempt completes); scaling procedure and
  the `SLOT_KEY_CHANGED` shard limit documented (§16.0 items 24-27); exact residency assertion;
  `s3PutRequests` counts every PUT attempt. Agent: touched suites 46 passed; `storage/test` 545
  passed, 4 ignored; rag and tests compile.
- repair-05 (rag-engineer) started.
- repair-05 COMPLETE (agent): Bedrock credential failures → FATAL `CREDENTIALS_UNAVAILABLE` (reuses
  storage's `AwsErrors.credentialFailure`); `corpus-rejected.jsonl` (IDs, reasons, provenance;
  put-if-absent before planning; `CORPUS_REJECTED_CONFLICT`); `--shard i/n`; configurable
  `units-per-part`; configured timeouts honoured; `ingest` `STORE_ROOT_MISMATCH`; throwing factory in
  `CorpusCliSuite`; live suite reports error codes. Agent: touched suites 47 passed; `rag/test` 91
  passed, 3 ignored.
- Final orchestrator check started; R-P8-3 (delta re-review) prepared.
- **Orchestrator `sbt -batch check` after repair-03/04/05: exit 1 (FAILED).** 257, 545 (4 ignored),
  654, 147 (1 ignored), 91 (3 ignored), 497 passed; **tests project: 66 total, 2 failed**
  (`T8SemanticIntegrationSuite` 1b and 6c: RunLedger header `s3PutRequests` 16 ≠ result 20). Cause:
  repair-04's `s3PutRequests` adds the 4 report-object PUTs after the ledger header is finished.
  `inputs-sha256=bca7419d…cd18` (611 files); marker not written. Log `<scratchpad>/check-final8.log`.
  repair-04 and repair-05 **not accepted** on this check. Routed to storage-engineer (repair-06); T8's
  invariant is correct and is not changed.
- repair-06 COMPLETE (agent): counters set before `finishRun`; report PUTs and finish requests moved
  to `costAndObjects.reportPutRequests` / `dynamodbFinishRequests` (cost lines still include them);
  invariant test ledger == result; STORAGE.md §16.0 items 27-28. Agent: storage touched suites 84
  passed; T8 22/22. One agent guard block (B10, python heredoc on Markdown), not retried; Edit tool.
- **Orchestrator `sbt -batch check` after repair-06: exit 0.** 257, 497, 654, 546 (4 ignored), 91
  (3 ignored), 147 (1 ignored), 66: **2,258 passed, 0 failed, 8 ignored**.
  `inputs-sha256=ce6ff334a157968ec7eec7d0d98ee56daf1e37373128fbd9c25bd9028501f137` over 611 files.
  Log `<scratchpad>/check-final8b.log`. repair-03, 04, 05, 06 accepted on this check.
- R-P8-3 (delta re-review) started.
- **R-P8-3: APPROVE (0 BLOCKER, 0 MAJOR, 0 new MINOR, 5 NIT)**, archived `review-R-P8-3.md`.
- Hygiene: `git diff --check` exit 0; scans over 115 paths clean except a Phase 7 line already in
  `ae046ce` (`STORAGE.md:43`, home-relative private directory name); one private path in the
  orchestrator's own R8-1 work order redacted. Inventory: 33 modified, 0 deleted, 85 new (118 paths);
  `staging-manifest.md`, `final-handoff.md`, `human-gate.md` (PENDING) written.
- Stopped for the human: acceptance, H8-5, H8-6, H8-7, Q&A source. No Git write, no AWS call.

## Closing round (human decisions of 2026-11-24)

- Decisions recorded (H8-6 approved, H8-7 remove, H8-5 deferred, Q&A stays human-reported, redact
  the private directory, conditional acceptance).
- In parallel (Terraform/Markdown only; test marker current): **S8-7** (storage-engineer)
  redacted `STORAGE.md:43` to `<private-backup>/graph-root/`; no other private path in the file.
  Its BLOCKED-ON (stale tests) is not applicable: STORAGE.md is Markdown outside §8.1 rule 2, so it
  is not a relevant file (rule 3 precedes rule 4). **I8-2** (infra-engineer) removed the five
  production-index ARNs from the Phase 7 loader's `WriteVectors` (test index kept; runtime role and
  Phase 8 roles unchanged); README §9.1, §11.2 decision record, §11.3 (+1 PUT), §11.4 derived plan
  counts (21/0/0 empty; 9/1/0 over Phase 7) and NIT-A; `terraform fmt -check` exit 0, `validate`
  Success. Open from I8-2: two stale README lines (~895, ~918) and whether any loader subcommand
  reads production indexes (to the closing review).
- B8-2 (build-engineer, opt-in `RequiresAws` path) started.
- B8-2 COMPLETE (agent): `project/AwsIntegrationTest.scala` (new sbt command
  `awsIntegrationTest [--dry-run] [storage|rag] [Suite ...]`), registered in `build.sbt`;
  `project/BuildPolicy.scala` checks (tag excluded by default in every project, AWS isolation floor,
  opt-in gate self-check). Gate: `SCHOLARCHAIN_AWS_IT=1`, a named profile (not `default`), a Region;
  refuses before compiling otherwise; only the two `/dev/null` config-file overrides are released in
  the opt-in run; metadata and static credentials stay blocked; never writes the test marker.
  Agent validation: `verifyBuildPolicy` exit 0; default `testOptions` still exclude the tag;
  refusal observed; `--dry-run` lists 7 suites offline; a negative policy test fails as intended;
  `Test/compile` exit 0. **No `RequiresAws` test was run.**
- All closing code changes finished; the single final orchestrator check started (opt-in variables
  explicitly unset).
- **Final orchestrator `sbt -batch check`: exit 0.** 91 (3 ignored), 497, 257, 546 (4 ignored),
  654, 147 (1 ignored), 66: **2,258 passed, 0 failed, 8 ignored**. `verifyBuildPolicy`: "...
  forked AWS-isolated tests, RequiresAws excluded by default, and the awsIntegrationTest opt-in gate
  OK". `inputs-sha256=cb16045910c2d10939eca572f419e8f73cb108e97f1131cfcee01a6d43372814` over 612
  files. Log `<scratchpad>/check-close8.log`. (B8-2's SubagentStop hook sbt run ended before this
  check started; one JVM at a time.)
- I8-3 (infra-engineer, README runbook for the opt-in command; Markdown only) started; closing review
  follows.
- I8-3 COMPLETE: README §9.3 and §11.4 step 6 document `awsIntegrationTest`; stale I8-1 lines fixed.
- **R-C8 closing review: APPROVE** (no blocking findings; MINOR-1..3, NIT-1..2 deferred to before
  the AWS window), archived `review-R-C8.md`. `.terraform/plugin_path` local paths confirmed ignored
  (`git check-ignore`: `.gitignore:72`).
- Final hygiene: `git diff --check` exit 0; secret, private-path, ARN and trailer scans clean over
  all changed and new paths. Acceptance recorded in `human-gate.md` with the human's wording.
- **Stopped for the human's Git commit and push.** No Git write, no AWS call, Phase 9 not started.

## Known cross-module effects (planned)

- D8-1 adds `SummarySubjectType.Institution`: storage's exhaustive match in
  `VectorMetadata.scala:102-124` fails to compile under `-Werror` until S8-1's first step adds the
  case. The orchestrator therefore runs `sbt -batch check` after S8-1, not between D8-1 and S8-1,
  and holds every other agent while the tree is red.
- Spark (`SummariesJob.scala:1053`) iterates `SummarySubjectType.values`, so future Spark run
  manifests gain a zero counter `summaries.INSTITUTION`. No Spark code change; e301 outputs are
  unchanged.
