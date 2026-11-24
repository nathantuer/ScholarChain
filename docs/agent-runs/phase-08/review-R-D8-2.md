# Review R-D8-2 (code-reviewer, read-only): repaired Phase 8 designs

Archived by the orchestrator from the reviewer's report (2026-11-23). Commands: none.

**Verdict: APPROVE. 0 BLOCKER, 0 MAJOR, 6 MINOR, 9 NIT.**

Every R-D8 finding is RESOLVED (M1-M7 in the documents; M8 by sequencing, not compiled; n5 by
routing to D8-1). The documents agree on `EmbedResult`, the version string (`l2c`, `voyage-rt`),
`CorpusUnit`/`sourceRefs`/`corpusRunId`/`ordinal`, `SearchFilters`, the six `documentType` values,
`EmbeddingCommands` names and dry-run ownership. Limits rechecked: filterable worst case 1,412 ≤
2,048; non-filterable 7/8 ≤ 10; `topK` 1..100; `putBatchSize` ≤ 500. RunLedger option (b) is
additive (RunLedger.scala:11-55, 218-239); registration order matches ArtifactRegistry.scala:393-465.

## MINOR (carried into S8-1 and R8-1 as conditions, ruling O10)

1. Chunk parent verification: `fetchText` must, for a `ch1:` hit, fetch the parent, recompute its
   `ss1:` and `textHash`, check the substring, and return `parentSummaryId`, `startChar`,
   `endChar` (STORAGE.md:2303-2308; RAG.md:178-181, :292-293).
2. Offset basis: RAG.md:162-163 says the parent's NFC text; STORAGE.md:2072-2076 the stored text;
   `IdEncoding.textHash` normalizes to NFC (IdEncoding.scala:42, :92).
3. rag CLI arguments vs `EmbeddingCommands.ingest(manifestUri, embedder, stores, verify)` and the
   `confirmRun` = graph run rule (STORAGE.md:2347-2351; RAG.md:319-334).
4. `sourceDatasets` filled from run-level provenance makes the `sourceDataset` filter match
   everything; the list operator unspecified (RAG.md:129-130; STORAGE.md:2052, :2289).
5. T7 compatibility list incomplete: `IndexSchemas.all(Dim)`, `VectorMetadataBuilder.textHash`,
   `VectorValidator.filterableBytes`/`totalBytes`/`MaxMetadataKeys`, `MetadataValue.Str`/`StrList`,
   wildcard imports (T7StorageIntegrationSuite.scala:17, :24, :77, :612-615, :643, :647-649).
6. New `[U]` items missing from §14 (GetVectors per-call limit, `$in` on lists, score definition,
   service measure of filterable size, SQS redrive, S3/DynamoDB request prices).

## NIT

1 RAG.md:212 `embed` without `purpose`; 2 Titan version string is 69 characters, not 67; 3
`windowStartYear` 23 bytes (total 1,412 still exact); 4 "surrogate pair" phrase unnecessary; 5
topic/institution units carry `topicIds`/`institutionIds` = [subject] (STORAGE.md:2264) not stated
in RAG.md; 6 how `inputTokens: None` aggregates; 7 RAG.md:261 drop reasons vs storage fetch errors;
8 build.sbt:305-309 and STORAGE.md:1780 comments on Optional scope after B8-1; 9 whether storage
checks `ChunkSpec.documentType` against the subject.
