# Work order S8-0: storage-engineer, Phase 8 storage design addendum

Budget: 45 minutes wall clock. Write **only** `modules/storage/STORAGE.md` (new §16 plus small
cross-references; Markdown that `sbt check` does not read). **No Scala changes, no sbt runs** in
this order (ruling O1: rag-engineer designs in parallel). Follow
`docs/agent-runs/phase-08/phase8-common-rules.md`. Report with the `docs/agents.md` §7 contract.

## Goal

A concise, implementable design (§16 "Phase 8: embedding ingestion and semantic retrieval") that
S8-1 will implement and that rag-engineer's R8-0 design (`modules/rag/RAG.md`, written in
parallel) will build on. Decide; do not leave options open unless a human decision is needed.

## Cover, with the README or human requirement each item meets

1. **Embedding port** (in storage; rag implements it): model descriptor (provider, model ID,
   dimension, normalization flag, distance metric, canonical version string written to
   `embeddingModel`), batch `embed(texts)`, error type with retryable/non-retryable, maximum batch
   size and maximum input length as descriptor values. Say how Phase 7's `EmbeddingSource` and
   `VectorLoader` relate (kept for the Phase 6 `S3_VECTORS` path, adapted, or replaced; Phase 7
   tests must stay valid or be migrated deliberately and listed).
2. **Corpus input**: the record storage accepts from rag (core `SemanticSummary` with `ss1:` key,
   optional chunk units with `ch1:` key and parent `ss1:`, target index, extra metadata such as
   topic, institution, community, window, source datasets). Validation rules.
3. **Work-unit manifest**: object key layout under `semantic-context/` (run-scoped, never
   overwritten), unit fields (vector key, index, document key, `textS3Uri`, `textHash`, metadata,
   chunk info), canonical JSON lines, SHA-256 recorded in RunLedger and ArtifactRegistry; bounds
   (maximum units per run, configurable).
4. **Queue port** (H8-3): manifest-backed implementation now; the interface an SQS adapter would
   implement later (lease, ack, retry count, dead-letter equivalent); state where resume state
   lives.
5. **Runner**: document writes (put-if-absent with hash compare, §2.4); skip-unchanged via
   `getVectors` (same key + same `textHash` + same `embeddingModel` → `skippedUnchanged`); same key
   with a different `textHash` → `KEY_TEXT_CONFLICT` rejected (gate item 1); different
   `embeddingModel` → `STALE_MODEL` rejected, the index must be rebuilt as a new index (never
   overwritten); duplicate units in one run (repeat → once, conflict → both rejected);
   `describeIndex` check; occupant claim (§4.5) and how a Phase 8 run relates to the graph run;
   embedding batches and `PutVectors` batches (sizes, 20 MiB, 500); retries and backoff bounds;
   per-unit outcome states (completed, skippedUnchanged, rejected, failed, retried N times);
   partial-run resume (rerun of the same manifest continues; completed units are not re-embedded);
   RunLedger records: the `RUN` header counters and `STEP#S3_VECTORS#BATCH#<n>` (or your key
   scheme) with attempts and last error; the load report and rejected records.
6. **Five index schemas for Phase 8**: subjects per index (topic and institution share
   `topic-institution-summary-v1`; researcher-profile holds every window), document types,
   metadata keys with type and filterable flag, and the change of `embeddingModel` to
   **filterable** (it must be decided before Terraform creates the indexes, because non-filterable
   keys are immutable), the required README metadata (vector key, researcher or community ID,
   window, topic or institution IDs, document type, source dataset, model version, text hash, run
   ID). Re-check the CLASSIC 2 KB filterable budget with the worst case. The dimension comes from
   the model descriptor (1,024 for Titan V2 if confirmed). Index migration: any change of model,
   dimension, metric or non-filterable keys means a new index name (`-v2`) or a new bucket.
7. **Retrieval port for Phase 9**: query by index, query vector plus its model descriptor (refuse
   a model mismatch with the index's stored model: say how the stored model is known, e.g. from
   configuration and returned metadata), typed filters (researcher, community, window, topic,
   institution, document type), `topK` 1..100, results with distance/score, key, metadata, S3
   pointer, `evidenceRef`; `fetchText` reads `textS3Uri`, verifies `textHash`, returns the document
   (with its evidence IDs). Exact metrics are never returned as authoritative.
8. **S3 exact-search fallback (professor Q&A Q2, ruling O4)**: one paragraph on how it would fit
   the `VectorStore` port and be selected only by explicit configuration; not built now unless
   time allows.
9. **Phase 7 deferred NITs** (`docs/agent-runs/phase-07/human-gate.md` §5a, eight items): which you
   will fix in S8-1 and which stay open, with reasons.
10. **CLI**: subcommands (for example `plan-embeddings`, `ingest-embeddings`, `status`) with
    `--profile` and `--confirm-run` refusals as in Phase 7; a local dry-run mode against
    `file://` roots and the in-memory fakes, used to produce real corpus counts without AWS.
11. **Test plan** for S8-1 (list suites and the cases from the human's §6 list that storage owns).

Keep §16 under about 300 lines. Update §15 status only with a one-line pointer ("Phase 8: see §16").
