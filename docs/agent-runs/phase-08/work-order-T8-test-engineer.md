# Work order T8: test-engineer, Phase 8 cross-module integration tests (local only)

Budget: 60 minutes. Write `tests/**` only (a new package `scholarchain.tests.semantic`). Follow
`docs/agent-runs/phase-08/phase8-common-rules.md`. No AWS, no paid API, no network, no Git writes.
Report exact pass and fail counts with the `docs/agents.md` §7 contract. Do not edit production
code or module-local tests; a defect is reported with evidence and its owner.

## Read first

STORAGE.md §16.0 (as built) and §16.5-§16.7; `modules/rag/RAG.md` (as built); the code under
`modules/storage/.../embedding/`, `modules/rag/src/main/scala/**`; the Phase 7 T7 suite
(`tests/src/test/scala/scholarchain/tests/storage/`) for fixture style.

## Tests (adversarial and end-to-end on in-memory fakes, deterministic fixtures)

1. **End to end:** a small hand-checkable Phase 6-shaped graph root (researchers in two windows, a
   community of at least 5, a path, works with topics and a venue, an institution with
   affiliations, one institution with no facts) → rag corpus builder → storage planner → runner with
   the offline embedder and the fakes → every one of the five indexes populated with the expected
   counts → `SemanticContextRetriever` query → `fetchText` round trip with hash verification
   (summary and, if any fixture text is long enough, a chunk) → context items labelled
   `DESCRIPTIVE_CONTEXT`.
2. **Gate G1:** the same vector key cannot silently refer to different text (tamper a document or
   reuse a key with other text → rejection; no overwrite).
3. **Gate G2:** stored `embeddingModel` equals the descriptor version; a query under another
   descriptor is refused; a second ingest under another model is `STALE_MODEL`.
4. **Gate G3:** the S3 pointer resolves and a tampered object is detected.
5. **Gate G5:** no context item or search hit carries a metric value as authoritative; a numeric
   question cannot be answered from semantic context alone (assert the API surface has no metric
   fields).
6. **Idempotency and resume:** second full run skips every unit (0 embed calls, 0 puts, stores
   byte-identical); an injected mid-run failure followed by a rerun completes without re-embedding
   finished units; RunLedger counters match.
7. **Prompt-injection text** in a work title or summary passes through as data (untrusted
   excerpt), never alters control flow or metadata (README :1689).
8. **Phase 7 regression:** T7 still passes unchanged.

## Validation

`sbt -batch "tests/testOnly scholarchain.tests.semantic.*"` (short; at most 3 runs) and once
`tests/testOnly scholarchain.tests.storage.*`; then `tests/scalafmt; tests/Test/scalafmt`. Report
counts from the logs.
