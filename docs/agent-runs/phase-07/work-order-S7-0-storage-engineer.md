# Work order S7-0: storage-engineer, Phase 7 storage design

Budget: 45 minutes. Write `modules/storage/STORAGE.md` only (Markdown, not relevant under
`docs/agents.md` §8.1, so no sbt run is needed). Follow `docs/agent-runs/phase-07/storage-common-rules.md`.
No code, no build changes, no AWS calls, no Git writes.

## Goal

A design that the later implementation orders (S7-1 onward), build-engineer and infra-engineer can
follow without guessing. It must cover every item of README :1362-1421 and the gate :1424-1431.
Use the aws-docs tools to capture **current** service limits and API facts, each with the
documentation page it came from. Label anything not confirmed in the documentation as unverified.

## Inputs you may read

- The sources in the common rules.
- Real Phase 6 run e301 outputs, read-only, for shapes only (headers, manifest JSON, file lists):
  `~/ScholarChain-private/p6-emr-e301/graph-root/` (load manifests under
  `load-manifests/type=*/`, Neptune CSV under `exports/type=neptune-csv/`). Do not copy data into
  the repository. Parquet there needs a parquet-mr reader; do not install tools; shapes come from
  the core records.

## STORAGE.md must contain

1. **Module structure:** packages, ports (traits), adapters (AWS SDK v2), in-memory fakes,
   loaders, configuration. `storage` may depend only on `core`.
2. **Ordinary S3:** the prefixes raw, curated, graph, semantic-context, reports, logs; versioned
   object keys (run-scoped, never overwritten); run manifests; content hashes (SHA-256) and source
   references; put-if-absent or hash-compare idempotency; the `s3a://` to `s3://` translation;
   how it maps to the existing Phase 6 layouts (do not change them).
3. **Neptune:**
   - The bulk-load path from the Phase 6 `NEPTUNE` load manifest (Gremlin CSV): the loader request
     (source, format, `iamRoleArn`, `mode`, `failOnError`, `parallelism`,
     `updateSingleCardinalityProperties`, `queueRequest`), status polling, and what a reload with
     the same `~id` values does (documentation, with citation).
   - Node and edge types loaded now, and which README :1374 relationships exist in Phase 6 output.
   - Coauthor-edge properties, windows and the evidence pointer (`coauthorEdgeId`, `ce1:`,
     `supportingWorksRef`).
   - Researcher metrics for bounded lookup: Neptune properties or a DynamoDB cache; choose and
     justify.
   - The parameterized openCypher queries the runtime needs (neighbors in a window, the edge of a
     pair in a window, a bounded path check, metric lookup), with parameters only, never string
     concatenation, and result bounds.
   - Endpoint and evidence validation before load (every edge endpoint exists in the vertex files;
     every coauthor edge has at least one supporting work or a pointer, and its works exist).
   - Read-only runtime access: the IAM actions for a query-only role (from the documentation).
   - **Phase 6 handoff H7-1:** AuthorMention vertices and `RESOLVES_TO` edges (Parquet in
     `nodes/type=author-mention`, `edges/type=resolves-to`). Give options (exclude; include all;
     include only for researchers with uncertain identity, and so on), the size from the e301
     manifests if visible, ID stability, cost, and runtime value, and a recommendation. Do not
     decide it.
   - `DERIVED_FROM`, `SUPPORTED_BY`, `DatasetSnapshot`, `TextChunk`: can each be built from
     existing evidence (provenance fields, `ds1:` IDs)? Which would need a new stable-ID formula
     (human sign-off)? Report gaps; do not invent data.
4. **DynamoDB:** for RunLedger, EntityLinkCache, QuerySession, EvidenceBundle, ArtifactRegistry,
   and ResearcherMetricCache (only if justified; SPARK.md §8k proposes key `researcherId` plus
   `windowLabel` for the `DYNAMODB` manifest): partition and sort keys, every access pattern and
   the key condition that serves it, the item structure (attribute names and types), the
   conditional-write expression for each write, idempotency, TTL (only where disposable), error
   handling, and why no scan or secondary index is needed (or which one is, and why). Item size
   limit and how large items (for example evidence bundles) are handled (S3 pointer). Billing mode:
   on demand.
5. **S3 Vectors:** the vector bucket and the five indexes (README :1404-1408) with, for each: the
   source records (which `SemanticSummary` subject types, or a gap where Phase 6 produces none),
   vector key, dimension (a configuration value fixed by Phase 8's model; state the allowed
   range), distance metric, filterable metadata keys and non-filterable keys, and the metadata
   example of README :2309-2324 adapted. Limits with citations: metadata size (filterable and
   total), number of keys, key length, vectors per `PutVectors` call, `QueryVectors` top-K, filter
   operators, request rates. Rejected-vector record format. Batch size, retry policy,
   duplicate-key behaviour (what `PutVectors` does with an existing key; how the loader detects a
   duplicate key within one batch or run). Where long text goes.
6. **OpenSearch:** why it is excluded (README :2328-2349, budget B-25).
7. **Retry and failure policy:** one table: error class, retryable or not, backoff bounds.
8. **Dependencies:** exact Maven coordinates the build needs (AWS SDK v2 modules at 2.46.8 to
   match the SDK core already on the build, per decision O2; Parquet reading if the DynamoDB and
   S3 Vectors loaders need it, with the reason and the alternative). build-engineer adds them.
9. **Test plan:** each README :1410-1418 test mapped to test suites and fakes; the local
   integration suite; the `RequiresAws` integration tests (what each does, its bound in records,
   time and estimated cost, and its cleanup).
10. **Core contract gaps:** anything storage needs from `modules/core` that is missing, as a list
    for domain-engineer (or "none").
11. **Cost-conscious AWS integration plan** (for later human approval, B-25): resources per store,
    the smallest configuration, expected duration, estimated cost with the pricing basis (label
    estimates as estimates), teardown, and the order (cheapest first; Neptune last).

Return the report contract (`docs/agents.md` §7), plus the list of documentation pages used.
