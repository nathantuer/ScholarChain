# Common rules for the Phase 8 work orders

Every Phase 8 work order includes these rules. They carry the human's decisions
(`decision-register.md`, H8-1 to H8-5) and the module boundary the orchestrator fixed for the
approved plan (ruling O2).

## Sources (read the parts your order names)

- README.md :1434-1482 (Phase 8 work order and gate), :2295-2326 (S3 Vectors design), :1386-1431
  (Phase 7 storage requirements), :1500-1535 (Phase 9 consumers: SemanticContextAgent,
  EvidenceBuilderAgent), :2640-2672 (configuration example), :423 (Bedrock or approved endpoint),
  :1688 and :3099 (duplicate keys, stale model versions, vector metadata tests).
- `docs/agent-runs/phase-08/prompt.md` (the human's authorization, verbatim) and
  `decision-register.md` (H8-1 to H8-5, professor Q&A items Q1-Q3, rulings).
- `modules/storage/STORAGE.md` §2 (S3, put-if-absent), §4.1 (RunLedger), §4.5 (ArtifactRegistry,
  occupant), §5 (S3 Vectors: limits, five indexes, metadata, validation, batches, query), §7
  (retries), §15 (status).
- `modules/spark/SPARK.md` §8j (job 10: Phase 6 semantic summaries, template `p6-summary-v1`,
  subjects, evidence rules) and §8k/§8l (load manifests, `s3a://`).
- `modules/core/CONTRACTS.md` §3.5 (`ss1:`, `ch1:` formulas), §5.15 (`SemanticSummary`), §5.4
  (`abstractTextRef`); core `model/GraphRecords.scala`, `model/GraphEnums.scala`
  (`SummarySubjectType`), `model/Enums.scala` (`DocumentType`), `ids/StableIds.scala`.
- Phase 6 run e301 facts: `docs/agent-runs/phase-06/emr-run-report-e301.md` §5 (2,105
  researchers; 542 works in graph; 415 topics; 411 institutions; 77 venues; AFFILIATED_WITH 1,708;
  HAS_TOPIC 1,314; PUBLISHED_IN 147; five windows; S3_VECTORS manifest 2,760 summaries).

## Human decisions that bind every order

- **H8-1:** use the existing bounded real-data corpus (Phase 6 run e301); generate every
  meaningful required document; **no filler, padding or duplicates to reach a count**. The
  pipeline must scale to a larger corpus without architectural change. Report actual counts.
- **H8-2:** primary embedding provider Amazon Titan Text Embeddings V2 on Bedrock, 1,024
  dimensions **if the documentation confirms it** (see `bedrock-titan-verification.md` when it
  exists); provider interface configurable for the approved Voyage AI `voyage-4-lite` fallback.
  **No live Bedrock or Voyage request.** A deterministic offline embedder is for tests only and is
  never presented as a semantic model.
- **H8-3:** manifest-driven batch now; bounded, resumable, idempotent; keep a queue abstraction
  that a later SQS adapter can implement. SQS and elastic workers (Experiment C) remain open.
- **H8-4:** documents for researcher profiles (headline and every time window), communities,
  paths, representative publications (compact paper summaries in `paper-abstract-v1`, because no
  permitted abstracts are present), topics, institutions. Deterministic versioned templates;
  grounded only in real source records or computed graph metrics; evidence IDs and provenance kept.
  An `INSTITUTION` summary subject type is approved (existing stable IDs unchanged). Chunking
  policy for permitted longer content with stable chunk IDs. The Neptune `TextChunk` vertex stays
  deferred. No LLM-generated text anywhere in the corpus.
- **H8-5:** **no AWS call of any kind**, no paid API call, no Terraform plan, apply or destroy, no
  live suite. Local Terraform `fmt`/`validate` only (infra-engineer).

## Module boundary (ruling O2; module graph unchanged: rag → storage → core)

- **core (domain-engineer, D8-1):** `SummarySubjectType.Institution` (`INSTITUTION`, subject kinds
  `in1:`/`inf1:`), and `DocumentType` values needed for `ch1:` chunk IDs of every summary subject.
  Additive only: every existing ID and record stays byte-identical.
- **storage (storage-engineer):**
  - an embedding port in storage (it extends or replaces Phase 7's `EmbeddingSource`): a model
    descriptor (provider, model ID, dimension, normalization, version string written to
    `embeddingModel`) and a **batch** `embed` call whose errors say retryable or not. storage never
    depends on rag; rag implements the port;
  - the **semantic corpus input**: `SemanticSummary` records (core, `ss1:` keys) plus optional
    chunk units (`ch1:` keys, parent `ss1:`), each with its target index and the extra metadata
    (topic, institution, community, window, source datasets);
  - the **work-unit manifest** (run-scoped object in S3, canonical JSON lines, SHA-256 recorded),
    the queue port with a manifest implementation, and the runner: S3 documents (put-if-absent),
    skip-unchanged, conflict and stale-model detection, bounded embedding batches, `PutVectors`
    batches, bounded retries with backoff, resume, per-unit and per-batch outcomes and retry counts
    in RunLedger, a load report;
  - the five `IndexSchema`s generalised as needed (an index may hold more than one subject, e.g.
    topic and institution), and the **retrieval port for Phase 9**: query a named index with a
    query vector, typed filters, `topK` 1..100, results with score, key, metadata, `textS3Uri`,
    `evidenceRef`, and a fetch that reads the S3 text and verifies `textHash`; a model-compatibility
    check (the query's model version must equal the stored `embeddingModel`).
- **rag (rag-engineer):** templates (`rag-summary-v1`) for what Phase 6 does not produce, the
  corpus builder over Phase 6 outputs (read through storage's Parquet reader and object store),
  the chunking policy, the embedding model descriptor and versioning, providers (Titan V2 over the
  Bedrock runtime SDK; Voyage if feasible; offline deterministic), the semantic-context format
  (`prompts/schemas/`), the `SemanticContextRetriever` for Phase 9, the CLI that wires corpus →
  storage runner, and retrieval smoke tests.
- **Phase 6 summaries are reused unchanged** where they exist (researcher headline window,
  communities with at least 5 members, paths, the 4 works, topics). rag renders only the missing
  documents; there is never more than one document per (index, subject, window, document type).

## Engineering rules (Phase 7 rules carried over)

- Ports and in-memory fakes; core records, codecs and stable IDs; never invent IDs. A new ID
  formula or a core record change is BLOCKED-ON domain-engineer.
- Validation before write, with rejected-record reports; never silently drop.
- Retries only for transient errors, bounded exponential backoff with jitter, injectable sleep.
- No long text in vector metadata (STORAGE.md §5.1 CLASSIC budgets).
- Determinism: sorted outputs, byte-wise UTF-8 ties, canonical JSON.
- Provenance: every document and vector carries the graph run, the Phase 8 run, template version,
  and its evidence IDs (in the S3 document; `evidenceRef` in metadata).
- **Exact metrics never come from vectors.** Semantic context is labelled descriptive; it never
  carries a metric value as authoritative.
- Secrets: API keys only by Secrets Manager ARN or environment variable name in configuration;
  never logged; `*.example.conf` placeholders only.

## Tests

- Hand-checkable fixtures, literal expected values; every failure path and counter has a test.
- Tests needing AWS or a paid API carry `munit.Tag("RequiresAws")` (excluded by `sbt check`) and
  are not run (H8-5).
- No test reads AWS, the network, `~/.aws`, environment credentials or private paths.

## Validation (every order that changes Scala code)

- Check with `ps` that no other sbt JVM runs before each sbt command.
- Keep each sbt command short (the agent shell stops commands after about 3 minutes): compile and
  run **only your new or changed suites** with `sbt -batch "<project>/testOnly <suites>" >
  <scratchpad>/<wo>.log 2>&1; echo "sbt exit=$?"`, at most 3 times; then
  `sbt -batch "<project>/scalafmt; <project>/Test/scalafmt"` once. Report counts from the log.
- No full `sbt check`; the orchestrator runs it before accepting your work. If a command is stopped
  by the shell, report it as not completed; never claim a result you did not see.

## Limits

- Writes only in your owned paths (`docs/agents.md` §3). Anything else is BLOCKED-ON its owner.
- No AWS, no paid API, no network calls; documentation facts only from the archived verification
  files the orchestrator provides (H7-5).
- No Git writes. Never open `gold-set/labels/`, `.env*`, credential files or Terraform state.
- Guard blocks: report verbatim; never retry or rephrase. Keep Markdown out of Bash command text;
  write files with the Write and Edit tools (over-block B10).
- Budget: stated in each order; at the budget return a partial report.
- Report: the `docs/agents.md` §7 contract.
