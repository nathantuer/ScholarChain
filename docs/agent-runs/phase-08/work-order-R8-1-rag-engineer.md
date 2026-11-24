# Work order R8-1: rag-engineer, Phase 8 semantic corpus, providers and retrieval (implementation)

Budget: 150 minutes wall clock, in the milestones below. At the budget, return a partial report.
Write `modules/rag/**`, `prompts/runtime/**`, `prompts/schemas/**` only. Follow
`docs/agent-runs/phase-08/phase8-common-rules.md`. Implement **RAG.md as repaired after R-D8**
against storage's implemented API (S8-1; read the code, not only §16). Rulings O7 and O9 bind. No
AWS call, no Voyage call, no network, no Git writes. Report with the `docs/agents.md` §7 contract.

## Milestones

1. **Templates and corpus builder**: read Phase 6 tables through storage's Parquet reader and
   object-store port; reuse Phase 6 summaries unchanged; render `rag-summary-v1` documents for
   windowed researcher profiles, compact paper summaries (works without a Phase 6 summary),
   institution summaries (only with facts), communities of size ≥ 5 in non-headline windows (O7);
   evidence IDs, `metricsUsed`, provenance (`corpusRunId`), `sourceRefs`; counted exclusions; at
   most one document per slot; `CorpusUnit`s for storage's planner.
2. **Chunking**: the O9 contract (exact substrings in code points, overlap, `ch1:` with D8-1
   document types); single-unit documents keep their `ss1:` key.
3. **Model descriptors and providers**: Titan V2 (`amazon.titan-embed-text-v2:0`, 1,024, l2,
   cosine, batch 1, `in=identity`) over `BedrockRuntimeClient.invokeModel` with the verified
   request and response JSON, SDK retries off, error classification to storage's `retryable`;
   Voyage `voyage-4-lite` (1,024, `l2c`, `in=voyage-rt`, `input_type` document/query) over
   `java.net.http` with the key from an environment-variable name, if it fits the budget, else a
   documented follow-up; the offline deterministic embedder (`offline-test`) for tests and the dry
   run only. Providers are tested offline with stubbed clients and recorded JSON shaped exactly as
   `bedrock-titan-verification.md`; no request leaves the machine.
4. **Semantic-context format and retriever**: `prompts/schemas/semantic-context-v1.json` and the
   Scala record (`role = DESCRIPTIVE_CONTEXT`, untrusted excerpts, not citable as metrics);
   `SemanticContextRetriever` (query embedding with the configured descriptor → storage
   `SemanticRetrieval` → verified S3 text → bounded context items; model mismatch refused).
5. **CLI and dry run**: the corpus/ingest CLI (live path refuses without `--profile`,
   `--confirm-run`, and refuses `offline-test`); a dry run that reads a `file://` graph root, uses
   the offline embedder and in-memory stores, and prints a JSON count report per index and per
   exclusion reason. Then **run the dry run once on the real e301 local copy**
   (`<private-backup>/graph-root`; the orchestrator gave the agent the absolute path in its prompt; read-only; outside the
   repository; write its output only to your scratchpad) and report the actual counts. If the
   load manifests inside name `s3a://` paths, map them to the local root inside the dry run only.
   Redact the private path in every file you write in the repository (`<private-backup>`).
6. **Docs**: RAG.md updated to what was built, with the actual e301 counts.

## Conditions from review R-D8-2 (ruling O10; see `review-R-D8-2.md`)

- MINOR-1: rely on storage's verified `fetchText` for chunk parents (no S3 reads outside the
  port).
- MINOR-2: offsets index the stored `summary.text`; never normalize before cutting; a text that
  is not already NFC is not chunked (counted reason).
- MINOR-3: CLI arguments per O10 (`ingest --manifest --verify --confirm-run <graph run>`;
  `build-corpus` store root; S3 writes need `--profile` and `--confirm-run`).
- MINOR-4: `sourceDatasets` per O10; report run-level fallbacks.
- NIT-1, 4, 5, 7 and the rag side of NIT-8 fixed in RAG.md.

## Tests (module-local; prompt §6 cases that rag owns)

Deterministic rendering (exact text for fixtures; number formatting pinned to Phase 6 literals);
no unsupported facts (a field absent in the input never appears in the text; missing institution
data or abstract → no document and a counted exclusion); evidence preservation; content hashing;
model version strings; chunk determinism; query-embedding compatibility (mismatch refused);
retrieval smoke tests with the offline embedder and storage's in-memory fakes, with named expected
neighbours including at least one non-self neighbour; filters; result bounds; separation of
metrics (context items carry no metric fields); provider request/response mapping and error
classification offline; Phase 6 summaries passed through byte-identical.

## Validation

Short sbt commands only: `rag/testOnly <suites>` (at most 3 runs per milestone group), then
`rag/scalafmt; rag/Test/scalafmt`. The dry run via `sbt -batch "rag/runMain …"` once; if the shell
stops it after about 3 minutes, report that and the command, and the orchestrator will run it.
