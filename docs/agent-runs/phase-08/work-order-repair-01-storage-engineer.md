# Work order repair-01: storage-engineer, R-P8 storage findings

Budget: 90 minutes. Write `modules/storage/**` only. Follow `phase8-common-rules.md`. No AWS, no
Git writes. Report with the §7 contract. Read `docs/agent-runs/phase-08/review-R-P8.md` first.
You are the only agent editing the repository; the tree is green (`c0c01a10…a00b`). rag-engineer
repairs its side afterwards (repair-02), so keep the API changes small and list every signature
change rag must follow.

## Fix

1. **MAJOR-1:** `EmbedError` gains an error class (for example `Transient`, `Fatal`, `Invalid`;
   keep `retryable` derivable or source-compatible). `Fatal` (authorization, missing model or
   resource, quota exhausted, missing API key) stops the attempt with `FAIL_FAST` before any
   dead-letter, leaves the batch receivable for a later attempt, and records the provider code
   (sanitised, bounded, no exception text) in the unit reason detail, the step `lastError` and the
   report. `Invalid` keeps per-unit rejection. Tests: an AccessDenied-class error on the first
   batch → `FAIL_FAST`, nothing dead-lettered, cause recorded, a later attempt with a working
   embedder completes.
2. **MAJOR-2 (H8-1 scalability):**
   - live checks read the header only; the runner reads the manifest once;
   - the queue loads parts lazily (at most one part's units resident per batch range; a batch never
     needs two parts, or the crossing is handled);
   - a chunked parent document is stored once (not repeated in every chunk line);
   - `earlierSlots` streams slot and key only;
   - a test that bounds resident units (for example a counting part reader with
     `unitsPerPart` small: never more than one part resident);
   - document the heap behaviour in STORAGE.md (and remove the 6 GB requirement if it no longer
     applies; measure with the dry run later).
3. **MINOR-1:** a batch is retryable only if every failure in it is retryable.
4. **MINOR-2:** fail closed on ledger/registry read errors (`earlierRejections`, `finishRun`,
   header read) with a code; `succeeded` never true with an unconfirmed ledger header.
5. **MINOR-4 (storage side):** `SemanticRetrieval` measures each query (wall-clock millis and the
   call count) and exposes them (for example on the result); the cost book counts queries and
   DynamoDB requests it actually made, and labels any line it cannot count `NOT_COUNTED` (no fake
   zeros); measure `manifestHeader` and `planRejected` bytes.
6. **MINOR-6 (storage tests):** cross-attempt rejection carry-over (m9); `FAIL_FAST` after three
   consecutive failed batches.
7. **NIT-6, 7, 8:** no `returnData(true)` on the unchanged pre-check unless needed; safe step-key
   parsing; `--verify` reports every missing unit (no fail-fast in verify mode).
8. STORAGE.md §16.0 updated.

## Validation

Short sbt commands (common rules): `storage/testOnly` on the touched suites, then
`storage/scalafmt; storage/Test/scalafmt`, then one `storage/test` run and `tests/Test/compile`.
