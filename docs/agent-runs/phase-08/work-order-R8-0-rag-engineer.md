# Work order R8-0: rag-engineer, Phase 8 RAG design

Budget: 45 minutes wall clock. Write **only** `modules/rag/RAG.md` (new; Markdown that `sbt check`
does not read). **No Scala changes, no sbt runs** in this order (ruling O1: storage-engineer
writes its STORAGE.md §16 design in parallel; read the current STORAGE.md §5 and the module
boundary in the common rules, and design against that boundary). Follow
`docs/agent-runs/phase-08/phase8-common-rules.md`. Report with the `docs/agents.md` §7 contract.

## Goal

A concise, implementable design for R8-1. Decide; leave open only what needs a human decision.

## Cover

1. **Corpus inventory** from Phase 6 outputs (`SPARK.md` §8j and the GraphLayout tables): for each
   index, which documents come unchanged from Phase 6 (`p6-summary-v1`) and which rag renders
   (`rag-summary-v1`):
   - researcher profiles for every non-headline window (`w1985-2015`, `w2016-2020`, `w2021-2026`,
     `w2015-2026`; Phase 6 covers the headline `w1985-2026`) from `ResearcherMetricsV2` per window,
     components, communities, bridges, coreness, coauthored-with edges per window, works by year;
   - compact paper summaries for every work in the graph without a Phase 6 work summary (title,
     year, venue via `PUBLISHED_IN`, topics via `HAS_TOPIC`, authors via `AUTHORED`, team size,
     source records);
   - institution summaries from `AFFILIATED_WITH` (researcher → institution, with year), institution
     node properties, affiliated researchers and their topics and works; only facts present in the
     data; an institution with no supporting facts beyond its name gets **no** document (count it);
   - communities below the Phase 6 minimum size (5) or in non-headline windows: decide whether they
     are meaningful units and justify (no padding, H8-1);
   - community dominant topic: still absent; do not invent it (say whether a deterministic,
     evidence-backed rule exists in the data; if not, record the gap).
   For each, the subject ID kind, window, evidence IDs and provenance, and the `ss1:` inputs
   (`StableIds.semanticSummary`; the `INSTITUTION` subject comes from D8-1).
2. **Templates**: versioned, deterministic, number formatting as Phase 6 (`SummariesJob.num`
   rules), no invented facts, every number traceable to a row (record it in `metricsUsed`).
3. **Chunking policy**: when a text is chunked (model input limit or a configured size),
   boundaries (deterministic, on sentence or whitespace), overlap, `ch1:` inputs
   (`StableIds.textUnit`; `DocumentType` values from D8-1), and that on e301 most or all documents
   are a single unit. Permitted longer content only (no abstracts are present; abstracts are only
   referenced by `abstractTextRef`, CONTRACTS.md §5.4).
4. **Embedding model versioning**: the model descriptor values for Titan Text Embeddings V2
   (model ID, 1,024 dimensions, normalization, cosine) and for Voyage `voyage-4-lite`, marked
   `[U]` until the orchestrator's verification file `docs/agent-runs/phase-08/bedrock-titan-verification.md`
   confirms them; the canonical version string; rules: stored and query embeddings use the same
   descriptor; a change means a new index.
5. **Providers**: Titan over the AWS SDK v2 `bedrockruntime` `InvokeModel` (build-engineer adds
   the dependency in B8-1; request/response JSON per the verification file); Voyage over
   `java.net.http` (no new dependency) if feasible, API key by environment variable name or Secrets
   Manager ARN only; offline deterministic embedder (for example hashed token features,
   L2-normalised) clearly labelled `offline-test` and refused by the live CLI path. Retries and
   error classification feed storage's retryable flag.
6. **Semantic-context format** for Phase 9 (`prompts/schemas/semantic-context-v1.json` plus the
   Scala record): compact items with index, vector key, subject, window, score, `textS3Uri`,
   `textHash`, evidence IDs or `evidenceRef`, an excerpt bound, and an explicit
   `role = DESCRIPTIVE_CONTEXT` that the evidence builder must never treat as metric evidence.
7. **`SemanticContextRetriever`** (Phase 9 entry point): question text or subject → query embedding
   with the configured descriptor → storage retrieval port → verified S3 text → context items;
   bounds (topK, token or character budget).
8. **Retrieval smoke tests**: local with the offline embedder on fixtures (named expected
   neighbours: a profile finds itself; a topic query finds its topic summary; a community query by
   member names finds that community; window filters respected); live versions tagged
   `RequiresAws` (not run, H8-5) with latency sampling.
9. **Corpus CLI and dry run**: a command that builds the corpus from a graph root (`file://` local
   copy or `s3://`), writes it through storage's planner, and in dry-run mode uses the offline
   embedder and in-memory stores to report actual counts per index without AWS.
10. **Test plan** for R8-1, including "no unsupported facts" tests (a template given a record
    without a field never emits that field), determinism, evidence preservation, and the separation
    of metrics from semantic context.

Keep RAG.md under about 300 lines.
