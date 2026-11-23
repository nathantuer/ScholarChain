# Work order S7-4: storage-engineer, S3 Vectors, Parquet reader, loaders and CLI

Budget: 100 minutes. Write `modules/storage/**` only. Follow
`docs/agent-runs/phase-07/storage-common-rules.md` and `modules/storage/STORAGE.md` (§1, §5, §7, §8,
§9; reviews `review-R-D7*.md`). Prerequisites: S7-1, B7, S7-2, S7-3. No AWS calls, no Git writes.
**No embeddings and no index population: Phase 8.** Vectors in tests are small literal float arrays.

1. **S3 Vectors (§5):** `IndexSpec` for the five indexes (README :1404-1408: dimension as a
   validated configuration value, metric, filterable and non-filterable keys); `VectorMetadata`
   builder and validator (every §5.3 reason code; CLASSIC budgets; no long text: text goes to
   `semantic-context` in ordinary S3 with `textS3Uri` and `textHash`); batcher (at most 500 per
   call, payload bound); in-run duplicate-key detector; rejected-vector writer; `VectorLoader` with
   the per-index occupant claim and re-check, `describeIndex` against `IndexSpec`
   (`INDEX_SPEC_MISMATCH`, `INDEX_NOT_FOUND`), retries; the query abstraction with validated
   `topK` and filters; the `S3VectorsStore` adapter on `S3VectorsClient` with request-construction
   tests. The `VectorLoader` accepts vectors from a port (`EmbeddingSource` or similar) that Phase 8
   implements; Phase 7 provides only a fixture implementation in tests.
2. **Parquet (§8, ruling O9):** `scholarchain.storage.parquet.ParquetRows` (parquet-mr, `Optional`
   scope) implementing `RecordSource` for `ResearcherMetricsV2` and `SemanticSummary`, used only by
   the CLI; a test that writes a small Parquet file with parquet-mr in the test itself and reads it
   back into core records; `ParquetIsolationSuite` (no class outside `parquet` and `cli` references
   parquet-mr or Hadoop).
3. **Loaders (§4.6, §5):** `MetricCacheLoader` (ResearcherMetricsV2 → ResearcherMetricCache),
   `EntityLinkLoader` if §4.2 requires it in Phase 7 (otherwise state why not), `VectorLoader`; each
   idempotent with literal-count tests (first load created = N, reload unchanged = N).
4. **CLI (§1):** `StorageLoadMain` subcommands `verify`, `load-dynamodb`, `load-neptune`,
   `load-vectors`, `status`, `abandon-load`; every AWS-writing subcommand requires `--profile` and
   `--confirm-run` and refuses without them (tested); no subcommand creates or deletes a store,
   index or occupant. Do not run it against AWS.
5. `RequiresAws` suites `S3ObjectStoreIT`, `DynamoDbIT`, `S3VectorsIT` as §9 describes (written,
   not run), each bounded, using a unique test run ID, enabled only by the explicit environment
   variables in §9.
6. Update `STORAGE.md` with any implementation fact that differs from the design, and a short
   "implementation status" section listing what is implemented, what is tested only on fakes, and
   what is unverified.

Validation: the common rules' sbt commands; also `sbt -batch "rag/compile; services/compile"`
once. Report with the `docs/agents.md` §7 contract.
