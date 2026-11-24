# Review R-D8 (code-reviewer, read-only): Phase 8 designs

Archived by the orchestrator from the reviewer's report (2026-11-23). Scope: STORAGE.md §16 (S8-0)
and `modules/rag/RAG.md` (R8-0). Commands: none (Read, Grep, Glob).

**Verdict: REQUEST-CHANGES. 0 BLOCKER, 8 MAJOR, 11 MINOR, 6 NIT.**

Gate coverage: G1 met (key embeds the text hash; `DUPLICATE_KEY_CONFLICT`, `KEY_TEXT_CONFLICT`);
G2 met (metadata, index binding, query filter); G3 met for single-unit documents, not for chunks
(M1); G4 designed locally, live deferred (H8-5), neighbours weak (m8); G5 met
(`DESCRIPTIVE_CONTEXT`, no `metricsUsed`); **G6 not met** (M4). Limits: filterable worst case
recomputed 1,417 ≤ 2,048 bytes; non-filterable 7 (8) ≤ 10; `topK` 1..100; `PutVectors` ≤ 500.

## MAJOR

- **M1 chunk contract mismatch** (rag, storage). RAG.md:145-148 prefixes later chunks with the
  first sentence, overlaps 200 characters and trims; STORAGE.md:2050-2063 recomputes `ch1:` from
  the parent text at offsets and rejects overlap; offsets undefined in storage; the chunk document
  (:2160) lacks `sourceVersion` and chunk document type, so `fetchText` cannot recompute `ch1:`.
- **M2 retrieval filters** (storage; rag aligns). No `subjectId` filter (RAG.md:236, :242-243);
  plural lists in rag vs singular in storage (STORAGE.md:2252-2255); no source filter (README
  :1395, :2305).
- **M3 corpus-unit fields** (both). rag never produces `sourceRefs` (required,
  STORAGE.md:2053/:2062); paper `source` has no producer; rag `origin` not in storage;
  `ordinal` vs `chunkOrdinal`; the plan request has no corpus-run argument and the manifest header
  does not record the corpus run.
- **M4 gate G6 cost not designed** (both). `Embedder.embed` returns only vectors (no token
  counts); the load report has no cost or object-count section (prompt §2.3-§2.4).
- **M5 RunLedger contract change unacknowledged** (storage). §16 reopens headers across attempts,
  adds `BATCH` steps and `DEAD_LETTERED`, contrary to §4.1 and RunLedger.scala:11-24, 46-55, 78-114,
  217-226. Fix (a) amend with regression tests, or (b) one ledger key per attempt and resume from
  earlier attempts' steps plus the `getVectors` check.
- **M6 community minimum size** (rag). RAG.md:33, :39, :59-67, :312 keep 3; ruling O7 sets 5.
- **M7 T7 source compatibility** (storage). Renaming `IndexSchema.subject` breaks
  T7StorageIntegrationSuite.scala:611; `VectorLoaderConfig` built positionally at :408-417.
- **M8 D8-1 alone breaks storage compile** (orchestrator sequencing). `-Werror` (build.sbt:80) and
  the exhaustive match VectorMetadata.scala:102-124.

## MINOR

- m1 Voyage normalisation not documented; `in=identity` wrong when `input_type` prepends a prompt.
- m2 Titan batch size: 1 in storage, "n sequential calls" in rag; use `maxBatchSize` = 1.
- m3 stale `[U]` markers and "verification file does not exist" text; O-4/O-5 still open; rulings
  cited only to O6.
- m4 §5 still states 6/7 non-filterable keys, `embeddingModel` non-filterable, `ss1:`-only keys
  (VectorMetadata.scala:156-158).
- m5 CLI ambiguous (StorageLoadMain commands); storage dry run duplicates rag's.
- m6 documents written before the unchanged check (orphan documents, inflated G6 counts).
- m7 institution ranking by edge count always ties (one `AFFILIATED_WITH` per pair, no year,
  SPARK.md:279-281); affiliation is not windowed.
- m8 smoke tests mostly self-retrieval; add a non-self expected neighbour.
- m9 dead-letter end state unspecified (`FAILED` with `deadLettered` > 0).
- m10 excerpts carry untrusted titles and printed metric numbers; schema must say untrusted and not
  citable as metrics.
- m11 S3_VECTORS registration step before `loadRunIds` append (ArtifactRegistry.scala:432-439).

## NIT

n1 "69-character IDs everywhere" wording (STORAGE.md:2237); n2 RAG.md:203-205 still offers Secrets
Manager; n3 RAG.md:39 cites Q1 without "human-reported, unverified"; n4 `SearchHit` lacks
`subjectType` (say it derives from `documentType`); n5 Spark `summaries.INSTITUTION` counter; n6
`origin`/`ordinal` naming.

## Feasibility cuts proposed

Reopenable ledger header (M5 b); storage dry run and `LocalMirrorObjectStore`; batch splitting
(Titan batch 1); index-history check reduced to the newest manifest. Keep chunking, minimal.

Risks noted by the reviewer: nothing compiled (M8 inferred from source); `$in` on lists and the
`GetVectors` per-call limit stay `[U]` until the live run. Professor Q&A source still not in the
repository.
