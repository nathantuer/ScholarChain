# Review R-P8 (code-reviewer, read-only): Phase 8 implementation

Archived by the orchestrator from the reviewer's report (2026-11-23). Commands: none (Read, Grep,
Glob). Relied on the orchestrator's check (exit 0, 2,181 passed, `c0c01a10…a00b`).

**Verdict: REQUEST-CHANGES. 0 BLOCKER, 2 MAJOR, 6 MINOR, 10 NIT.**

## MAJOR

- **MAJOR-1 fatal embed errors do not fail fast** (storage, then rag). Every non-retryable
  `EmbedError` becomes `ErrorClass.Validation` and dead-letters the batch at once
  (`EmbeddingIngestRunner.scala:602-645`, `WorkQueue.scala:143`); `failFast` (`:513-519`) is not
  applied; the provider code is lost (`EMBEDDING_REJECTED`, `:271-274`, `:288`). A first live run
  without Bedrock access would dead-letter up to 300 units with no cause recorded. Fix: an error
  class or fatal flag on `EmbedError` (`EmbeddingModel.scala:186`), `FAIL_FAST` for auth, missing
  resource, quota, missing key; keep the provider code; tests. rag maps 401/403/AccessDenied/
  ResourceNotFound/ServiceQuotaExceeded/`API_KEY_MISSING` (`Descriptors.scala:77-87`).
- **MAJOR-2 manifest held whole in memory and duplicated** (storage; rag for `LocalPipeline`).
  Unit lines embed the full document (`EmbeddingManifest.scala:150-173, :198-199`); chunk lines
  repeat the parent (`EmbeddingPlanner.scala:258`); `ManifestReading.readUri` materializes every
  part (`:434-467`); `EmbeddingCommands.ingest` reads the manifest twice (`:89-94` and runner
  `:118`); `earlierSlots` reads a whole previous manifest (`:280-282`); `LocalPipeline.scala:95`
  keeps `PlanResult.units`. e301: 95.8 MB for 7,403 units; up to ~1.3 GB at the 100,000 bound;
  conflicts with H8-1 scalability. Fix: header-only read for live checks; lazy per-part loading by
  the queue; parent document stored once; streamed `earlierSlots`; a bounded-residency test.

## MINOR

1. Batch `retryable` is last-writer-wins (`:538, :587, :644, :677`): retryable only if every
   failure was retryable.
2. Read errors swallowed: `earlierRejections` (`:474-489`) turns errors into 0; `finishRun` and the
   header read ignore failures (`:365-380`). Fail closed.
3. `CorpusBuilder.scala:148` prints a missing `jointPublicationCount` as 0: skip or reject, count.
4. No query latency sampling anywhere (README :1472); `queryCalls` hard-coded 0 (`:918`),
   `dynamodbRequests` 0 (`:876`), `manifestHeader`/`planRejected` 0 bytes (`:902-904`): measure or
   label `NOT_COUNTED`.
5. Voyage seam catches only `HttpTimeoutException`/`IOException` (`Providers.scala:226-230`); catch
   `NonFatal` with a fixed message.
6. Test gaps: cross-attempt rejection carry-over; `FAIL_FAST` after three failed batches; auth
   errors on the embed path; retrieval test (l) drop code; schema value types (`Option` as null).

## NIT

1 dead code `RagCorpusMain.scala:432-435`; 2 dry-run temp directory not deleted (`:219-224`); 3
`paperSourceOmitted` counted before a possible rejection (`CorpusBuilder.scala:510`); 4 bridge rows
grouped in input order (`:96, :333`); 5 `graphRunIds` includes dropped hits, `documentType` from
unverified metadata (`SemanticContextRetriever.scala:145, :103`); 6 `returnData(true)` on the
unchanged pre-check (`S3VectorsStore.scala:114`); 7 `sk.split("#").last.toInt` can throw (`:426`); 8
`--verify` stops with `FAIL_FAST` after three batches instead of listing every missing unit
(`:294`); 9 Titan 8,192-token limit not checked at plan time (`Descriptors.scala:27`); 10
`agent-report.md` lacked an R8-1 row at review time (orchestrator; since added).

## Verified with no defect

Runner order (skip → `KEY_TEXT_CONFLICT` → `STALE_MODEL`), documents before vectors, occupant
re-check, resume keyed on `manifestSha256`, per-attempt ledger, read-only `--verify`; planner
reasons, duplicates, `SLOT_KEY_CHANGED`, bound; retrieval model/run filters,
`STALE_MODEL_IN_RESULT`, `fetchText` hash and `ss1:`/`ch1:` recompute and parent substring;
chunker; grounding (except MINOR-3), Phase 6 pass-through, O7; G5 (no metrics, role and trust
constants, metadata from IDs only); providers vs `bedrock-titan-verification.md`, SDK retries off,
key by env-var name only, offline embedder refused on live paths; D8-1 additive; Phase 7 NIT-1, 3,
4, 6, A spot-checked correct (NIT-2, 7, B not deep-verified). Gates: G1, G2, G3, G5 verified in code;
G4 locally (e weakened, f absent, declared); G6 locally partial (MINOR-4), live pending (H8-5).
