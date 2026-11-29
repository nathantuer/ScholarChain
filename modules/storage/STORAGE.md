# ScholarChain storage design (`modules/storage`)

Status: **design, Phase 7 work order S7-0, amended by S7-0R, S7-0R2 and S7-1** (AWS facts cited;
S7-0R2 fixes review R-D7 under rulings O9; S7-1 folds in review R-D7-2 under disposition O10:
MINOR-1 in §3.1 and §4.5, MINOR-2 in §3.1, §4.5 and §5.5, NIT-1 in §2.4, NIT-2 in §14
item 22, NIT-3 in §9). S7-1 implements `uri`, `config`, `retry`, `ports`, `testkit`, `layout`
and the `LoadReport`/`RejectedRecord` records of §1. S7-2 implements the `aws` adapters
`S3ObjectStore` and `DynamoDbTable` (with `AwsClients` and `AwsErrors`), every `repo` repository,
and in `load` the `ManifestReader`, `S3ManifestVerifier` and the storage-load run manifest
(`StorageRunManifest`). S7-2 adds `ObjectStore.digest` (streamed size and SHA-256, §2.4) to the
port, and `retry.Retrier`, the one place where store calls are retried: adapters only classify
errors. S7-3 implements `graph` (`NeptuneFileSets`, `NeptuneCsvValidator`, `NeptuneLoadPlan`,
`LoaderStatus`, `CypherQueries`), `load.NeptuneLoader`, the `aws` adapters `NeptuneDataBulkLoader`
and `NeptuneDataQuery`, `testkit.FakeCypher`, and the `RequiresAws` suite `NeptuneIT` (written,
not run). S7-4 implements `vectors` (index schemas, metadata builder and validator, batcher,
duplicate detection, query), `aws.S3VectorsStore`, `parquet.ParquetRows`, `load.MetricCacheLoader`
and `load.VectorLoader`, `cli.StorageLoadMain`, and the `RequiresAws` suite `S3VectorsIT` (written,
not run); §15 lists what is implemented, tested only on fakes, and unverified, and the facts that
differ from the design. Phase 9 (S9-1) adds the runtime reads, exact rankings and the query
audit store, as built in §17. Phase 10 (S10-1) adds jobs, API idempotency, the evidence index,
execution traces and the graph exploration reads, as built in §18. Build-engineer,
infra-engineer and test-engineer follow this file.
Owner: storage-engineer.

Scope sources: README :1350-1433 (Phase 7 and gate), :640-668 (graph model), :2295-2349 (S3
Vectors, OpenSearch); `modules/spark/SPARK.md` §8a.3, §8a.8, §8j, §8k, §8l; `modules/core`
records and `CONTRACTS.md` §3, §5.2, §5.16, §6.8; Phase 7 decision register (B-25, P7-0, O1-O8).

## 0. Status of the AWS facts in this file (read first)

The S7-0 session had no aws-docs MCP tool (`uvx` not installed), so S7-0 marked every AWS fact
unverified. Under decision O8 the orchestrator then read the public AWS documentation pages and
Maven Central listings with read-only fetches and recorded the results, with page names, in
`docs/agent-runs/phase-07/aws-docs-verification.md` (sections V1-V10 and "Maven Central"). This
amendment (S7-0R) cites that file. Tags:

- **`[V<n>]`**: confirmed in `aws-docs-verification.md` §V<n>, public AWS documentation read on
  2026-11-23 under decision O8, not through the aws-docs tool. `[Maven]` is the same for the
  file's "Maven Central" section. The human may require a recheck with the approved tool.
- **`[U]`**: unverified. Either not stated in the documentation read, or not looked up. These
  facts come from the author's prior knowledge. §14 lists every remaining `[U]` with the page
  that would confirm it. Implementation orders must not hard-code a `[U]` value as a fact: every
  limit is a configuration value with a validated range, and every behaviour marked `[U]` that the
  design relies on has a `RequiresAws` test (§9) that checks it.
- **`[P6]`**: observed read-only in the Phase 6 EMR run e301 outputs
  (`<private-backup>/graph-root/`, run
  `run1:5a1e3c00-0000-4000-8000-00000000e301`): manifest JSON, file lists, CSV headers, and
  aggregate counts only. No data was copied.

Prices (§11) are estimates even where the price is `[V10]`: the pages showed N. Virginia examples
and no Ohio or other Region selector.

## 1. Module structure

`storage` depends only on `core` (CLAUDE.md, "Module boundaries"). Package root
`scholarchain.storage`.

- `scholarchain.storage.uri`: `S3Location(bucket, key)`; `S3Uri.parse` (accepts `s3://` and
  `s3a://`, nothing else), `S3Uri.render` (always `s3://`). The single tested `s3a://` to `s3://`
  translation (§2.5).
- `scholarchain.storage.config`: `StorageSettings` (buckets, prefixes, table names, vector bucket
  and index names, Neptune endpoint and port, IAM role ARN for the loader, region, profile name,
  retry bounds, batch sizes, size thresholds). Loaded with core `ConfigLoader` conventions:
  injected environment map, no process environment reads, every limit range-checked. Keys live
  under `scholarchain.store.*` (environment variables `SCHOLARCHAIN_STORE_*`), apart from core's
  `scholarchain.storage.*` bucket keys. Example file
  `src/main/resources/scholarchain/storage/storage.example.conf` (placeholders only).
- `scholarchain.storage.retry`: `RetryPolicy` (bounded exponential backoff, full jitter),
  `ErrorClass` (§7), injectable `Sleeper` and seeded `Random`.
- `scholarchain.storage.ports`: traits `ObjectStore`, `KeyValueTable`, `GraphBulkLoader`,
  `GraphQuery`, `VectorStore`. Port methods return `Either[StoreError, A]` or typed outcomes; no
  SDK type appears in a port. `VectorStore` has `createIndex(spec)` and `describeIndex(name)`
  besides put and query (README :1392; §5.2): the fake implements both, the AWS adapter implements
  both, and outside tests only `describeIndex` is called (the bucket and indexes are created by
  Terraform, §5.2).
- `scholarchain.storage.aws`: adapters on the AWS SDK for Java 2.x synchronous clients:
  `S3ObjectStore` (`S3Client`), `DynamoDbTable` (`DynamoDbClient`), `NeptuneDataBulkLoader` and
  `NeptuneDataQuery` (`NeptunedataClient`), `S3VectorsStore` (`S3VectorsClient`). SDK retries are
  switched off in every client (the one retry layer is `retry`, §7). Clients are built from an
  explicit named profile and region in `StorageSettings`; never the default chain in tests.
- `scholarchain.storage.testkit`: in-memory fakes of every port (`FakeObjectStore`,
  `FakeKeyValueTable`, `FakeGraph`, `FakeVectorStore`) that model the documented semantics:
  conditional-check failure, put-if-absent, duplicate keys, throttling injection, partial batch
  failure, item and metadata size limits, `~id` upsert. Where the documentation read does not
  state a behaviour (`[U]`), the fake implements the design's assumption and says so in its
  scaladoc; the `RequiresAws` suite checks it. In `src/main` (no AWS dependency) so `rag`,
  `services` and `tests/**` can use them.
- `scholarchain.storage.repo`: typed repositories over `KeyValueTable`: `RunLedger`,
  `EntityLinkCache`, `QuerySessions`, `EvidenceBundles`, `ArtifactRegistry`,
  `ResearcherMetricCache` (§4).
- `scholarchain.storage.graph`: `NeptuneCsvValidator` (§3.7), `NeptuneLoadPlan` (§3.1),
  `CypherQueries` (§3.6, fixed parameterized texts), result decoders.
- `scholarchain.storage.vectors`: `VectorRecord`, `VectorMetadata` builder and validator,
  `IndexSpec` (§5), batcher, duplicate-key detector, rejected-vector writer.
- `scholarchain.storage.load`: loaders: `ManifestReader` (core `LoadManifest`, `RunComplete`
  check), `S3ManifestVerifier`, `NeptuneLoader`, `MetricCacheLoader`, `EntityLinkLoader`,
  `VectorLoader`; `LoadReport` and `RejectedRecord` (storage-local records, canonical JSON via
  core `Json`). Loaders read rows through a `RecordSource[A]` trait defined here, never through a
  Parquet type, so nothing in `load` references parquet-mr or Hadoop classes.
- `scholarchain.storage.parquet`: `ParquetRows` reader (parquet-mr, §8) mapping rows to core
  records by the core JSON field names, implementing `RecordSource`. The only package that
  references parquet-mr or Hadoop classes. It is referenced by `scholarchain.storage.cli`, which
  wires it into the DynamoDB, entity-link and vector loaders. Since St13-1 it is also referenced by
  `runtime.LiveGraphRun` and `aws.AwsRuntimeStores` (default `ParquetGraphTables.sources`, §17.11)
  through signatures free of Parquet types; services carries the libraries in compile scope
  (B13-1). Its libraries are `Optional` scope
  (ruling O9, §8), so `rag`, `services` and their assemblies never get them.
- `scholarchain.storage.cli`: `StorageLoadMain`: `verify`, `load-dynamodb`, `load-neptune`,
  `load-vectors`, `status`, `abandon-load` (§4.5) and `activate` (§4.5, "Activation", St14-2)
  subcommands. Every subcommand that writes to AWS requires `--profile` and
  `--confirm-run <runId>` and refuses without them. No subcommand creates or deletes a store, an
  index or a registry occupant.
- `scholarchain.storage.runtime` (Phase 9, S9-1, §17): `ExactRankings`, `GraphAnalyticsReads`,
  `GraphTableReader`; read-only runtime reads over the ports, with no Parquet type (the Parquet row
  readers are `parquet.ParquetGraphTables`).

Rules applied everywhere: loaders depend on ports only; core records, codecs (`Json.canonical`,
`Json.canonicalLine`), validators and stable IDs are reused; no researcher, work, edge or summary
ID is ever created by storage. Each loader invocation is itself a run: a fresh `run1:` from core
`RunIds`, a core `RunManifest` with `stage = "storage-load"`, `parentRunIds = [graph run]`, and
`inputs`/`provenance.sourceRecordIds` copied from the load manifest's `ds1:` provenance.

### 1.1 Credential mode and the live runtime stores (Phase 13, St13-1; decision H13-13)

The `aws` bullet above is refined: clients are no longer built only from a named profile.

- **`scholarchain.store.credentials = profile | container`** (environment variable
  `SCHOLARCHAIN_STORE_CREDENTIALS`, through `ConfigLoader.envVarFor`; default `profile`).
  `config.CredentialMode` holds the value. `aws.AwsClients.credentialsProvider(mode, profile)`
  builds `ProfileCredentialsProvider(profile)` for `profile` (a blank profile is an
  `IllegalArgumentException`, never a fallback) and `ContainerCredentialsProvider` for
  `container` (the ECS task role through the container credential endpoint). The SDK default
  chain is never used. Building a provider or a client sends no request.
- **Clients take a provider.** `AwsClients.s3`, `dynamoDb`, `s3Vectors`, `sqs` and
  `NeptuneData.client` each have an overload `(settings, credentials: AwsCredentialsProvider,
  apiCallTimeout)`. The older overloads without a provider build one from the settings' mode.
- **Two loaders of the settings.** `StorageSettingsLoader.load` is for CLIs and loaders. It
  refuses `credentials = container` (an error on `scholarchain.store.credentials`) and requires
  `profile` and `neptune.loader-role-arn`, as before. `StorageSettingsLoader.loadRuntime` is for
  the runtime services. With `container` it needs neither `profile` nor `loader-role-arn`, and
  each is validated when present and is the empty string when absent. With `profile` the profile
  is required. Every other key and check is shared. Loaders still fail closed on runtime settings:
  `NeptuneLoaderConfig.from` refuses an empty role ARN, and `credentialsProvider` refuses an
  empty profile. `StorageLoadMain` and `EmbeddingCommands` keep `--profile`.
- **Queue keys** (§16.4): `scholarchain.store.queue.embedding-url` and `.embedding-dlq-url`
  (`SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_URL`, `..._DLQ_URL`). They are optional, and they must be
  set together or not at all. Each must be `https://sqs.<region>.amazonaws.com/<12 digits>/<name>`
  in the configured Region, and the two must differ.
- **`aws.AwsRuntimeStores`** (`AwsRuntimeStores(settings)`, or `new AwsRuntimeStores(settings,
  RuntimeClientFactory)` with stub clients in tests) provides the following over the real
  adapters:
  - `table(suffix)`: `DynamoDbTable` on `<prefix>-<suffix>`.
  - `objects`: `S3ObjectStore`.
  - `vectors`: `S3VectorsStore` on `vectors.bucket`.
  - `graph`: `NeptuneDataQuery`, with the API call bound `neptune.query-timeout-seconds`. No bulk
    loader is exposed.
  - `retrier` and `dynamoDbRetrier`.
  - `registry(now)`, `vectorStore`, `graphRunStores` and `openGraphRun(...)` (§17.11).

  One credentials provider is shared by all clients. Construction builds no client. Each client
  is built on first use of its store (a role that never queries Neptune builds no Neptune
  client), and `close()` closes the clients built so far. Tests: `AwsRuntimeStoresSuite`, on
  stubs of the client interfaces.
- Not verified: that `ContainerCredentialsProvider` resolves the task role inside the deployed
  ECS task (no AWS call was made, H13-2). The task environment variables it reads are set by
  ECS, not by Terraform `[U]`.

## 2. Ordinary S3

### 2.1 Prefixes

One store root `{root}` per environment (for example `s3://<store-bucket>/scholarchain`; bucket
name is a Terraform output, never hard-coded). Zone prefixes (writer; content; layout):

- `{root}/raw/`: dataset-engineer tooling; source snapshots; core
  `StorageConfig.prefix(Zone.Raw, …)` (unchanged).
- `{root}/curated/`: Hadoop; curated records; core `CuratedLayout` (`curated-layout-v1`).
- `{root}/derived/`: entity resolution; ER runs; core `ResolutionLayout` (`er-layout-v1`).
- `{root}/graph/`: Spark; graph tables, Neptune CSV, load manifests, run manifest,
  `_RUN_COMPLETE.json`; core `GraphLayout` (`graph-layout-v1`).
- `{root}/semantic-context/`: storage (Phase 7), rag (Phase 8); one JSON document per vector
  (§5.4), Phase 8 profiles; new, storage-owned (§2.2).
- `{root}/reports/`: storage; load reports, rejected-record reports, oversize evidence bundles;
  new, storage-owned.
- `{root}/logs/`: storage; loader logs (no secrets, no record text); new, storage-owned.

README names `raw, curated, graph, semantic-context, reports, logs`; `derived` is the existing ER
zone and is kept. The three new prefixes are rendered by a storage-local `StorageLayout`
(`storage-layout-v1`) because only storage writes them and only `storage` and `rag` (which depends
on `storage`) read them; no core change is needed. Phase 6 roots are used as they are (e301:
`s3a://scholarchain-emr-run-…/output/graph` with zone folder `graph/`, so
`…/output/graph/graph/…` `[P6]`); the graph root is configuration.

### 2.2 Versioned, run-scoped keys (never overwritten)

Colon-free segments (core convention): IDs with `:` are written by their hex body. `<t>` is one of
`neptune`, `dynamodb`, `s3-vectors`, `s3`; `<g>` is `graph-run=run-<uuid>`; `<l>` is
`load=run-<load uuid>`.

```text
{root}/semantic-context/type=summary-doc/window=<w>/run=run-<graph uuid>/<ss1 hex>.json
{root}/reports/storage-load/target=<t>/<g>/<l>/load-report.json
{root}/reports/storage-load/target=<t>/<g>/<l>/rejected-records.jsonl
{root}/reports/storage-load/target=<t>/<g>/<l>/run-manifest.json
{root}/reports/evidence-bundles/<eb1 hex>.json
{root}/logs/storage-load/<l>/loader.log
```

Every key holds a run ID or a content-derived ID (`ss1:`, `eb1:`), so a new run never writes an
existing key. The load-scoped report folder is per invocation (`load=run-<uuid>`), so a retry of a
load is a new folder and the earlier attempt's report is kept. Every key is validated before use:
UTF-8, at most 1,024 bytes, no `.` or `..` segment `[V8]` (`INVALID_OBJECT_KEY`, never truncated).
The longest key above is about 180 bytes plus the root.

### 2.3 Run manifests, content hashes, source references

- Storage writes a core `RunManifest` per load invocation (above). Its `parameters` record every
  setting that changes output (batch sizes, thresholds, index names, mode flags).
- Every object storage writes carries user metadata `scholarchain-sha256` (lowercase hex SHA-256
  of the bytes, the format of core manifests) and `scholarchain-run-id`, and is uploaded with the
  SDK checksum algorithm SHA-256, which S3 supports (the default is CRC64NVME) `[V8]`, so S3
  verifies the bytes in transit. The checksum header name and its encoding were not on the page
  read `[U]`; the SDK sets them, and the adapter never builds the header itself.
- Source references: every `semantic-context` document and every report line carries the source
  `LoadFile.path` (as written, `s3a://` kept), its `sha256`, and the record's own stable ID.

### 2.4 Idempotency: put-if-absent with hash compare

`ObjectStore.putIfAbsent(loc, bytes, sha256, runId)` returns `Created | AlreadyPresentSameContent |
Conflict(existingSha256)` (`runId` becomes the `scholarchain-run-id` metadata, §2.3).

1. `PutObject` with `If-None-Match: *` (S3 conditional write, SigV4 signed). 200: `Created`.
   412 Precondition Failed: a current object exists at the key; of concurrent conditional writers
   the first to finish wins and the others get 412 `[V8]`.
2. On 412: `HeadObject`; compare `scholarchain-sha256`. Equal: `AlreadyPresentSameContent`
   (idempotent rerun, including a retry whose first attempt in fact succeeded). Different or
   missing: `Conflict`, recorded as a rejected record, never overwritten. 412 is never retried.
3. 409 Conflict: a delete raced the conditional write; the documentation says the upload may be
   retried `[V8]`. It gets at most 3 attempts in all, the first included (§7). A later attempt
   usually ends in 200 or 412, but it can also get another 409, a throttling or server error, or
   a timeout; when the 3 attempts (or the §7 total bound) run out, the object is reported as a
   rejected record with `RETRIES_EXHAUSTED` and the load fails, never silently skipped. The
   error code string S3 returns with the 409 is not on the page read `[U]`, so the adapter
   classifies by HTTP status 409 on a conditional `PutObject`, not by code string.

Phase 6 objects are not re-uploaded. `S3ManifestVerifier` reads each `LoadFile` (streamed
`GetObject`), recomputes SHA-256 and the byte count, and compares them with the manifest; a
mismatch fails the load for that target before any store write. It also requires the graph run's
`_RUN_COMPLETE.json` (core `RunComplete`) and checks that every manifest file is listed there with
the same hash and size (core `RunCompletion`).

### 2.5 `s3a://` to `s3://`

`S3Uri.parse(uri)`: scheme `s3` or `s3a` (case-sensitive, lower case), non-empty bucket that
matches the S3 bucket-name rule (3-63 characters, lower-case letters, digits, `.`, `-`) `[U]`,
non-empty key of at most 1,024 UTF-8 bytes `[V8]`; query strings, fragments, `s3n://`,
`file://`, `http(s)://` and percent-encoded keys are rejected with a reason. `S3Uri.render` always
emits `s3://bucket/key`; bucket and key are byte-identical. Every SDK call and every Neptune loader
`source` goes through it. The translation is required: the loader `source` accepts `s3://` or the
HTTPS S3 forms, and `s3a://` is not an accepted form `[V1]`. Stored references (`textRef`,
`LoadFile.path`, `supportingWorksRef`) are kept as written; translation happens only at the SDK
boundary (SPARK.md §8l).

## 3. Neptune

### 3.1 Bulk load from the `NEPTUNE` load manifest

Input: `load-manifests/type=neptune/window=all/run=run-<uuid>/load-manifest.json` (core
`LoadManifest`, `target = NEPTUNE`, `format = neptune-gremlin-csv`, `schemaVersions =
{GraphEdge: 1, GraphNode: 1}`). e301 `[P6]`: 80 files in 10 file sets of 8 parts each:

| File set | Rows | Bytes |
|---|---:|---:|
| `vertices-researcher` | 2,105 | 333,303 |
| `vertices-work` | 542 | 95,825 |
| `vertices-topic` | 415 | 51,057 |
| `vertices-institution` | 411 | 52,725 |
| `vertices-venue` | 77 | 12,239 |
| `edges-authored` | 6,178 | 2,252,885 |
| `edges-coauthored-with` (all 5 windows) | 16,403 | 6,134,709 |
| `edges-has-topic` | 1,314 | 273,024 |
| `edges-affiliated-with` | 1,708 | 376,765 |
| `edges-published-in` | 147 | 29,353 |

Steps of `NeptuneLoader`:

1. Read the manifest; verify `_RUN_COMPLETE.json` and every file (§2.4); run the validator (§3.7)
   on the downloaded CSV. Any failure: no load request is sent.
2. **Claim the graph** in `ArtifactRegistry` (§4.5) **before the first load request**: one
   conditional write on the graph's occupant item (`sk = OCCUPANT#GRAPH`). It succeeds only when
   the graph has no occupant, or when the occupant is this graph run in state `FAILED` or `LOADED`
   (same-run retry or reload). Another graph run as occupant, in any state (including a `FAILED`
   run whose partial data persists `[V1]`): refused `GRAPH_HOLDS_OTHER_RUN`. This run in state
   `LOADING` under another load invocation: refused `OCCUPANT_BUSY`, so two loaders never load
   the same graph at once. Only a human reset of the store releases the occupant (§3.8, §4.5).
   **Register the invocation before the first load request** (R-D7-2 MINOR-1): right after the
   claim, and before any `StartLoaderJob`, append this invocation's run ID to the graph run's
   `RUN#<graphRunId>` entry's `loadRunIds` (§4.5; the entry is created with `putIdempotent` if
   absent, then a conditional `UpdateItem` on `version` appends the ID). Every load ID is recorded
   in `RunLedger` (§4.1) under this invocation's run ID as soon as `StartLoaderJob` returns it. So
   a crashed invocation's loads stay "recorded" for the reconciliation below, whatever step it
   crashed in. A failed append stops the target before any load request.
3. Submit one loader request **per manifest file**. **Before each `StartLoaderJob`** (R-D7-2
   MINOR-2), a strongly consistent `GetItem` of the occupant confirms
   `state = LOADING AND loadRunId = :me`; anything else (another holder after an `abandon-load`
   and a re-claim, `FAILED`, a different graph run, or no item) stops the target with
   `OCCUPANT_LOST`, sends nothing more, and leaves the occupant untouched (the holder is no longer
   this invocation, so it makes no transition). The check narrows, but cannot close, the window
   between the read and the request; `abandon-load` (§4.5) is therefore for a holder the human
   has confirmed is dead. A `source` is a prefix: the key acts as a
   ListObjects prefix, so `s3://bucket/a` also loads `a/bc`, `ab/c` and `ade` `[V1]`. A folder
   source would therefore also pick up `_SUCCESS` and any other object under the prefix. Per-file
   sources load exactly the verified files, and the loader also checks, with a `ListObjectsV2`
   on each file's full key, that no other object has that key as a prefix
   (`SOURCE_PREFIX_NOT_UNIQUE`, refused before submission). Vertex files first; edge files only
   after every vertex load reached `LOAD_COMPLETED` (with `edgeOnlyLoad = FALSE`, the default, the
   loader itself orders vertex files before edge files only within one request `[V1]`). In-flight
   requests are capped by configuration (default 8, allowed 1-32), below the loader queue of at
   most 64 jobs `[V1]`.
4. Poll each load ID (§3.2) until a terminal status; record each in `RunLedger` (§4.1).
5. Run the success check (§3.2: per-label element counts), then move the occupant to `LOADED` (or
   to `FAILED` on any failure) and write the load report and the `RUN#` registry entry.

**Ambiguous `StartLoaderJob`.** A request that ends without a response (client timeout,
connection reset, HTTP 5xx) may have started a load, and with `mode = NEW` a blind resubmission
could start a second, untracked load of the same file. The loader therefore never resubmits after
an ambiguous outcome before it reconciles:

1. `ListLoaderJobs` (`neptune-db:ListLoaderJobs`, which the loader role has `[V6]`) for the most
   recent load IDs (configuration, default 50; Neptune tracks the last 1,024 `[V2]`).
2. For each listed ID not already recorded in `RunLedger`, `GetLoaderJobStatus` with
   `details = true`, comparing the load's source URI with this file's `s3://` source.
3. Exactly one untracked match: adopt its load ID (recorded in the step, `adopted = true`) and
   poll it. No match, also in a second listing one poll interval later (§14 item 22): resubmit
   (counts as an attempt, §3.2 bound). More than one match: stop the
   target with `AMBIGUOUS_LOAD` and report the IDs for the human.

"Recorded" means recorded in any step of any load invocation of this graph run (the `RUN#`
entry's `loadRunIds`, §4.5, which step 2 appends to before the first load request, so it includes
invocations that crashed before their step 5). The occupant claim (step 2) makes this sound: no
other loader of the graph can run at the same time, so an untracked load of this source is this
attempt's, or one left by a crashed invocation of the same run, which loads the same verified
file and is safe to adopt. The request and response fields of
`ListLoaderJobs`, and the status field that holds the source URI (expected `fullUri` in
`overallStatus`), are not in the verification file `[U]` (§14); `NeptuneIT` records them, and
until then a reconciliation that cannot read a source URI stops with `AMBIGUOUS_LOAD`.

Loader request: Neptune data API `StartLoaderJob` through the SDK `neptunedata` client, which
signs with SigV4; equivalent to `POST https://<endpoint>:<port>/loader` with a JSON body `[V1]`
(port from configuration). Parameters:

- `source`: `S3Uri.render(file.path)`, an `s3://` object URI translated from `s3a://` (§2.5)
  `[V1]`.
- `format`: `csv` (Gremlin CSV) `[V1]`, as written by core `NeptuneCsv`.
- `iamRoleArn`: loader role ARN from configuration (Terraform output); the role Neptune assumes to
  read S3. Required `[V1]`.
- Region: SDK and CLI name `s3BucketRegion`; HTTP body name `region` (the HTTP body rejects
  `s3BucketRegion` with `InvalidParameterException`) `[V1]`. Value from configuration; the bucket
  must be in the same Region as the cluster `[V1]`, which `StorageSettings` checks against the
  configured cluster Region.
- `mode`: `NEW`, which "creates a new load request regardless of any previous loads" `[V1]`. Not
  `AUTO` (the default), which would resume an earlier load of the same source: each attempt of
  ours is a fresh, recorded load, and reruns rely on `~id` idempotency.
- `failOnError`: `"TRUE"` (the default): stop at the first error `[V1]`. The validator has already
  passed, so an error is a real fault. Data loaded up to that point persists `[V1]` (below).
- `parallelism`: `LOW` by default for the smallest instance; configuration allows `MEDIUM`. Values
  `LOW | MEDIUM | HIGH | OVERSUBSCRIBE`, default `HIGH` `[V1]`.
- `updateSingleCardinalityProperties`: `"TRUE"`: the loader "replaces the existing value with the
  new one" instead of failing on an existing single value (default `"FALSE"`: error) `[V1]`.
- `queueRequest`: `"TRUE"`: requests queue (up to 64) instead of failing while another load runs
  (default `"FALSE"`) `[V1]`.
- `dependencies`: not used; ordering is enforced by `NeptuneLoader` (vertices complete before
  edges).

Prerequisites (infra-engineer, Terraform): an S3 gateway VPC endpoint for the loader, and a loader
role with S3 read and list permissions only `[V1]`.

**Reload with the same `~id` values.** What the documentation states:

- Within the data loaded, rows with an identical vertex `~id` are applied to a single vertex, and
  the same holds for edges `[V3]`.
- A single-cardinality property: with `updateSingleCardinalityProperties = "TRUE"` an existing
  value is replaced by the new one; with `"FALSE"` a previous or second value is an error `[V1]`
  `[V3]`. Every vertex column is `(single)` (core `NeptuneCsv`), so no set property can grow.
- Edge properties are always single cardinality `[V3]`, so the same flag governs them.
- Data loaded before a failure or a cancel is not rolled back `[V1]`. A failed load therefore
  leaves a partial graph of the same run; the repair is a reload of the same run (idempotent under
  the rules above), never a manual delete.

Not stated in the documentation read `[U]`: what a reload of an `~id` already in the database
does beyond the single-cardinality rule (for example whether the loader counts the rows as
duplicates, or treats a repeated edge `~id` with different `~from`/`~to` as an error). The design
assumes "same `~id`, same endpoints, same values: no change". `FakeGraph` implements that
assumption, and `NeptuneIT` (§9) loads a fixture twice and checks it (element counts, property
values, `totalDuplicates`) before any real graph is loaded. (For openCypher-format data the load
page says the loader by default does not update property values of an existing node or
relationship `[V3]`; ScholarChain uses Gremlin CSV, so this does not apply.)

An empty cell is "absent" and cannot remove a value already loaded (core `NeptuneCsv` scaladoc;
an empty `""` is a blank field unless `allowEmptyStrings` `[V3]`, which is not set). Hence the
rule in step 2: one graph run per graph, held by the occupant item from the first load request
on; the same run may be retried or reloaded, a different run needs a fresh graph (a new cluster,
or a reset by the human that also removes the occupant, §4.5).

### 3.2 Status polling

`GetLoaderJobStatus(loadId, details = true, errors = true, page, errorsPerPage = 10)`: `page` and
`errorsPerPage` default 1 and 10, minimum 1, valid only with `errors = TRUE`; no maximum is stated
`[V2]`, so `errorsPerPage` stays at 10 and the loader reads at most 5 pages (configuration).
Response fields used: `overallStatus.status`, `totalRecords`, `totalDuplicates`, `parsingErrors`,
`datatypeMismatchErrors`, `insertErrors`, and `failedFeeds` `[V2]`. Neptune keeps only the most
recent 1,024 load jobs and the last 10,000 error details per job `[V2]`, so `RunLedger` keeps the
load ID, the final status, the counters and the first error page; the loader never relies on
Neptune for history.

Poll interval starts at 5 s, doubles to at most 60 s; a per-load wall-clock bound (configuration,
default 30 minutes) ends polling with `LOAD_TIMED_OUT` in the ledger (the load itself is not
cancelled automatically; cancelling is reported for the human). Status classes (status values
`[V2]`; the class is the design's):

- Continue polling: `LOAD_NOT_STARTED`, `LOAD_IN_QUEUE`, `LOAD_IN_PROGRESS`.
- Success of one load: `LOAD_COMPLETED` with `parsingErrors`, `datatypeMismatchErrors` and
  `insertErrors` all 0. `totalDuplicates` is recorded; on a first load a non-zero value is a
  reported warning (on a reload of the same run see below).
- `totalRecords` is recorded and compared with the manifest `records` (data rows), but a
  mismatch is only a **reported warning** (`TOTAL_RECORDS_MISMATCH`), never the success check.
  Its meaning is unverified `[U]` (§14): the verification file lists the field only `[V2]`, and
  the reviewer of R-D7 reports that the status-response page (a V2 source page) counts
  individual records, not lines, so that a 4-column row counts as 3, which would make
  `totalRecords` differ from the row count. `NeptuneIT` records the observed values (rows,
  columns per row, `totalRecords`) for its fixture.
- **Success check of the target** (after every load of the manifest is `LOAD_COMPLETED`): one
  bounded openCypher count per label, compared with the sum of the manifest `records` of that
  label's file sets; any difference fails the target (`ELEMENT_COUNT_MISMATCH`). The texts are
  constants in `CypherQueries`, one per label (the label is query text, never a parameter):
  `MATCH (n:Researcher) WHERE n.runId = $runId RETURN count(n) AS c` for each vertex label, and
  `MATCH ()-[e:COAUTHORED_WITH]->() WHERE e.runId = $runId RETURN count(e) AS c` for each edge
  label (directed, so each edge counts once). Each returns one row and runs under the query API
  call timeout (§3.6); e301 sizes are at most 16,403 elements per label `[P6]`. Every row of every
  file set carries `runId` (§3.7), and the graph holds only this run (step 2), so the counts equal
  the manifest totals on a first load and on a reload. The loader role already has
  `neptune-db:ReadDataViaQuery` (§3.8). A count that hits a query bound is a failed check, not a
  retry.
- Retryable, resubmit the same file (idempotent, §3.1), at most 3 submissions per file:
  `LOAD_COMMITTED_W_WRITE_CONFLICTS` (the documentation says resuming "will likely succeed"
  `[V2]`; the design resubmits with `mode = NEW` rather than resuming, so each attempt is a
  recorded load), `LOAD_DATA_DEADLOCK`, and `LOAD_S3_READ_ERROR`. That the last two are transient
  is the design's assumption `[U]` (§14): the verification file lists both statuses `[V2]` but
  does not describe either as transient; the bound of 3 submissions limits the cost of being
  wrong.
- Not retryable: fail the target and keep the error page in the report: `LOAD_FAILED`,
  `LOAD_FAILED_INVALID_REQUEST`, `LOAD_S3_ACCESS_DENIED_ERROR`,
  `LOAD_DATA_FAILED_DUE_TO_FEED_MODIFIED_OR_DELETED` (the verified file changed under the load: the
  run must be re-verified), `LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED` (unexpected, since
  `dependencies` is not used; reported as an invariant violation), `LOAD_CANCELLED_BY_USER`,
  `LOAD_CANCELLED_DUE_TO_ERRORS`, `LOAD_UNEXPECTED_ERROR`.
- An unknown status string: not retryable, `UNKNOWN_LOAD_STATUS` with the raw value.

Error codes in the error pages (`PARSING_ERROR`, `S3_ACCESS_DENIED_ERROR`,
`FROM_OR_TO_VERTEX_ARE_MISSING`, `ID_ASSIGNED_TO_MULTIPLE_EDGES`, `SINGLE_CARDINALITY_VIOLATION`,
`FILE_MODIFICATION_OR_DELETION_ERROR`, `OUT_OF_MEMORY_ERROR`, `INTERNAL_ERROR`) `[V2]` are copied
into the report verbatim. The validator (§3.7) is designed to make the data-caused ones
(`PARSING_ERROR`, `FROM_OR_TO_VERTEX_ARE_MISSING`, `ID_ASSIGNED_TO_MULTIPLE_EDGES`,
`SINGLE_CARDINALITY_VIOLATION`) impossible on a first load.

Whether a reload of a completed load counts its rows in `totalDuplicates` is not stated `[U]`; the
report for a reload of the same run records `totalDuplicates` and does not treat it as an error.
`NeptuneIT` records the observed value.

### 3.3 Node and edge types loaded, and README :1374 relationships

- `Researcher`, `Work`, `Topic`, `Venue`, `Institution` (vertices): in the Phase 6 Neptune CSV
  `[P6]`; loaded.
- `AUTHORED`, `COAUTHORED_WITH`, `PUBLISHED_IN`, `AFFILIATED_WITH`, `HAS_TOPIC`: in the CSV `[P6]`;
  loaded.
- `AuthorMention`, `RESOLVES_TO`: Parquet only (`nodes/type=author-mention`,
  `edges/type=resolves-to`); human decision H7-1 (§3.9).
- `DERIVED_FROM`, `SUPPORTED_BY`, `DatasetSnapshot`, `TextChunk`: not produced; gaps (§3.10).
- Internal `coauthor-edge`, `coauthor-candidates`: Parquet, not graph edges (SPARK.md §8a.8);
  never loaded into Neptune; resolvable through S3.

Identifiers: `~id` is the core `nodeId`/`edgeId` as Spark wrote it (`r1:`, `sr1:`, `w1:`, `tp1:`,
`in1:`, `vn1:`; edges `ge1:`) `[P6]`: e301 vertex prefixes `sr1` 1,430, `r1` 675, `w1` 542, `tp1`
415, `in1` 411, `vn1` 77; all 16,403 `COAUTHORED_WITH` `~id` values are 68-character `ge1:` IDs.
Storage never rewrites an ID. openCypher returns node and relationship IDs as strings, and the ID
equals the ID supplied through the data loader `[V5]`. That is how gate item 2 ("Neptune graph
identifiers match Spark output identifiers") is met; it is tested locally (§9) and in `NeptuneIT`.

### 3.4 Coauthor-edge properties, windows, evidence pointer

`COAUTHORED_WITH` header (core `NeptuneCsv.CoauthoredWithEdgeHeader`, observed identical in e301
`[P6]`): `windowLabel`, `jointPublicationCount`, `firstCollaborationYear`,
`lastCollaborationYear`, `supportingWorkIds` (sorted work IDs separated by one space,
CONTRACTS.md §5.2), `supportingWorksRef` (absolute URI of the window's `coauthor-candidates` table
when more than 20 works, SPARK.md §8a.3), `ambiguousWorkCount`, `excludedUndatedWorkCount`,
`coauthorEdgeId` (the `ce1:` evidence), `policyVersion`, `runId`.

- One Neptune edge per pair **per window** (each window's edge has its own `ge1:`); queries select
  a window with `windowLabel`. e301 `[P6]`: `w1985-2026` 6,224, `w2015-2026` 3,917, `w2021-2026`
  3,123, `w1985-2015` 2,443, `w2016-2020` 696; maximum `jointPublicationCount` 8; no edge used
  `supportingWorksRef`.
- Evidence trace (gate item 3): `ge1:` edge → `coauthorEdgeId` (`ce1:`) → the `CoauthorEdge` row
  in `edges/type=coauthor-edge/window=<w>/` (S3) → `representativeWorkIds` /
  `supportingWorkIds` → `Work` vertices and both researchers' `AUTHORED` edges; or
  `supportingWorksRef` → the `CoauthorPairCandidate` row keyed by (`researcherA`,
  `researcherB`).

### 3.5 Researcher metrics for bounded lookup: DynamoDB, not Neptune

Decision: **`ResearcherMetricCache` in DynamoDB** (§4.6); Neptune keeps only the researcher vertex
properties it already has.

- Metrics are per (researcher, window): 5 windows in e301, 5,483 `ResearcherMetricsV2` rows
  `[P6]`. A single-cardinality vertex property cannot hold per-window values without a property
  name per window, which would change the core `NeptuneCsv` header (a core change) and grow with
  the window plan.
- The lookup is a key lookup (researcher, window); DynamoDB `GetItem` serves it with no graph
  traversal.
- Cost (B-25): Neptune is the most expensive store and may be stopped or absent; metric questions
  (`COAUTHOR_BREADTH`, `MAXIMUM_TEAM_SIZE`, community, bridge, coreness) then still work.
- Alternative kept open: metric vertices (`ResearcherMetric` nodes) would need a new node type and
  ID formula (core change, human sign-off). Not proposed.

### 3.6 Parameterized openCypher queries

All query texts are constants in `CypherQueries`; values are passed only as parameters through
`ExecuteOpenCypherQuery` (`POST /opencypher`), whose `query` is a string and whose `parameters` is
**a JSON-encoded string** (for example `{"name": "john", "age": 20}`) `[V4]`. The adapter builds
the parameters as a `ujson.Obj` (strings, integers, lists of strings only) and encodes it with core
`Json.canonicalLine` (sorted keys, one line, UTF-8), so equal parameters give identical bytes and
the encoding is tested with literal expected strings. No value is ever spliced into a query text.

Every query filters by `runId` (the active graph run from `ArtifactRegistry`, §4.5) and returns a
bounded number of rows. **Result bounds are literal constants in the query text.** Neptune supports
`RETURN`/`WITH` "except when used with non-static values for `SKIP` or `LIMIT`" `[V5]`, and
whether a `$parameter` counts as static is not stated `[U]`, so no query uses `LIMIT $limit` or
`SKIP`. Where a caller needs a choice, the query exists in fixed variants and the code selects one
from a validated value, never by string building:

- Q1 limit variants `L ∈ {10, 25, 50, 100}` (`ResultLimit` enumeration; a requested limit is
  rounded up to the next variant and the result is cut to the request in Scala; above 100 is
  refused).
- Q3 hop variants `H ∈ {1, 2, 3}` (a hop bound in a variable-length pattern is query text too).
- Q2, Q4 and Q5 have one fixed limit each.

Property values are deterministic: for a multi-valued property openCypher "arbitrarily" chooses one
value `[V5]`, and every vertex and edge property ScholarChain loads is single (§3.1), so no query
reads a multi-valued property. `CALL … YIELD` is not supported `[V5]` and not used. openCypher
reads data loaded in the Gremlin format: queries in either language operate on the same graph
regardless of the language used to load it `[V5]`.

The openCypher features Q1-Q5 and the count queries (§3.2) use beyond `MATCH`, `WHERE`, `RETURN`,
`id()` and literal `LIMIT` are not confirmed by the pages read `[U]` (§14 lists them):
undirected relationship patterns, a variable bound to a variable-length relationship
(`[es:COAUTHORED_WITH*1..3]`), `all(… IN … WHERE …)`, list comprehensions over `nodes(p)` and
`relationships(p)`, `length(p)`, `IN $list` with a list parameter, `RETURN DISTINCT` with
`ORDER BY`, `ORDER BY` on list values (Q3), and `count()`. `NeptuneIT` runs every query on its
fixture before any real graph is queried.

Q1 neighbours in a window (variant `L = 100`; the other variants differ only in the literal):

```cypher
MATCH (r:Researcher)-[e:COAUTHORED_WITH]-(n:Researcher)
WHERE id(r) = $researcherId AND e.windowLabel = $windowLabel AND e.runId = $runId
RETURN id(n) AS coauthorId, n.displayName AS displayName, id(e) AS edgeId,
       e.coauthorEdgeId AS coauthorEdgeId, e.jointPublicationCount AS jointPublicationCount,
       e.firstCollaborationYear AS firstYear, e.lastCollaborationYear AS lastYear
ORDER BY jointPublicationCount DESC, coauthorId ASC
LIMIT 100
```

Q2 the edge of a pair in a window (at most one expected; `LIMIT 2` detects a duplicate, which is
an invariant violation reported as an error):

```cypher
MATCH (a:Researcher)-[e:COAUTHORED_WITH]-(b:Researcher)
WHERE id(a) = $researcherA AND id(b) = $researcherB
  AND e.windowLabel = $windowLabel AND e.runId = $runId
RETURN id(e) AS edgeId, e.coauthorEdgeId AS coauthorEdgeId,
       e.jointPublicationCount AS jointPublicationCount,
       e.firstCollaborationYear AS firstYear, e.lastCollaborationYear AS lastYear,
       e.supportingWorkIds AS supportingWorkIds, e.supportingWorksRef AS supportingWorksRef
LIMIT 2
```

Q3 bounded path check (variant `H = 3`; variants 1 and 2 differ only in `*1..H`):

```cypher
MATCH p = (a:Researcher)-[es:COAUTHORED_WITH*1..3]-(b:Researcher)
WHERE id(a) = $sourceId AND id(b) = $targetId
  AND all(e IN es WHERE e.windowLabel = $windowLabel AND e.runId = $runId)
RETURN [n IN nodes(p) | id(n)] AS researcherIds, [e IN relationships(p) | id(e)] AS edgeIds,
       length(p) AS hops
ORDER BY hops ASC, researcherIds ASC, edgeIds ASC
LIMIT 1
```

Tie-break (total order): fewest hops, then the researcher-ID list, then the edge-ID list, each
compared element by element in string order (all IDs are ASCII, so this equals byte-wise UTF-8
order). Two distinct paths always differ in one of the two lists, so the order is total and the
result is deterministic. `ORDER BY` on list values is `[U]` (§14); `NeptuneIT`'s fixture has two
equal-length paths and checks that Q3 returns the smaller one. If Neptune rejects list ordering,
the fallback is a variant ordering by a string key built in the query (`reduce` over the IDs with
a separator below every ID character), amended here before use.

Runtime path questions use Phase 6 `PathEvidence` (`pe1:`) first; Q3 is a bounded check for pairs
without precomputed evidence. Its time bound is the SDK API call timeout (configuration, default
10 s); a server-side query timeout parameter is not stated on the pages read `[U]` and is not
used. `TimeLimitExceededException` (500), `ClientTimeoutException` (408),
`MemoryLimitExceededException` and `QueryTooLargeException` `[V4]` are reported as a typed
`QUERY_BOUND_EXCEEDED` outcome and never retried (a retry would hit the same bound). H above 3 is
refused at runtime (hub fan-out); `NOT_FOUND_WITHIN_H` is a valid answer.

Q4 researcher vertex lookup (identity and display properties; metrics come from DynamoDB):

```cypher
MATCH (r:Researcher) WHERE id(r) = $researcherId AND r.runId = $runId
RETURN id(r) AS researcherId, r.displayName AS displayName, r.identityStatus AS identityStatus,
       r.mentionCount AS mentionCount, r.orcid AS orcid
LIMIT 1
```

Q5 supporting works of a pair (trace check, bounded by the edge's list, at most 20 IDs; `$workIds`
is a JSON list of strings in the parameters):

```cypher
MATCH (a:Researcher)-[:AUTHORED]->(w:Work)<-[:AUTHORED]-(b:Researcher)
WHERE id(a) = $researcherA AND id(b) = $researcherB AND id(w) IN $workIds AND w.runId = $runId
RETURN DISTINCT id(w) AS workId, w.title AS title, w.year AS year
ORDER BY workId
LIMIT 20
```

### 3.7 Validation before load

`NeptuneCsvValidator` reads every manifest CSV file (UTF-8, RFC 4180, `\n` or `\r\n`, quoted
fields with doubled quotes `[V3]`, and the core `NeptuneCsv` rules) and reports each failure as a
`RejectedRecord` with a reason code. A UTF-8 byte order mark is rejected (`BOM_PRESENT`), because
how the loader treats one is not stated `[U]` and core `NeptuneCsv` never writes one. Any rejection
fails the Neptune target (no partial graph). Checks:

- header equals the core header for the four core file sets (Researcher, Work, `COAUTHORED_WITH`,
  `AUTHORED`), or the CONTRACTS.md §5.16 rule (SPARK.md §8k) for the six non-core file sets
  (Topic, Venue, Institution vertices; `HAS_TOPIC`, `AFFILIATED_WITH`, `PUBLISHED_IN` edges);
  vertex files have `~id`, edge files `~id`, `~from`, `~to` `[V3]`;
- every `~id` is a valid stable ID of the kind the label requires (core `StableIds.validateAny`),
  and no `~id` repeats across all vertex files or across all edge files (`DUPLICATE_ID`; this
  also rules out the loader's `ID_ASSIGNED_TO_MULTIPLE_EDGES` `[V2]`);
- `EDGE_ENDPOINT_MISSING`: every `~from` and `~to` is a vertex `~id` of the same manifest, and the
  endpoint labels match CONTRACTS.md §5.2 (e301: 0 missing `[P6]`);
- `COAUTHORED_WITH`: endpoints in canonical order, not equal; `coauthorEdgeId` a valid `ce1:`;
  `windowLabel` a core window label; `1 <= jointPublicationCount`; first <= last year;
  `0 <= ambiguousWorkCount <= jointPublicationCount`; `supportingWorkIds` parsed per §5.2 (sorted,
  distinct, valid work IDs, count <= `jointPublicationCount`); fewer than
  `jointPublicationCount` requires `supportingWorksRef`;
- `COAUTHOR_EVIDENCE_MISSING`: every listed work is a `Work` vertex and both endpoints have an
  `AUTHORED` edge to it; a `supportingWorksRef` must parse (§2.5) and point inside a
  `coauthor-candidates` folder listed in the run's `S3` load manifest;
- every row's `runId` equals the manifest `runId` and `policyVersion` the manifest policy;
- data row count per file equals `LoadFile.records`.

### 3.8 Network, read-only runtime access and roles

Network: a Neptune cluster can only be created in a VPC, and its endpoints are reachable only
within that VPC unless Neptune public endpoints are enabled and set up `[V6]`. The design does not
use public endpoints (enabling them is a security change for the human). Every client (the loader
CLI run by the human, the runtime services, `NeptuneIT`) runs inside the VPC or reaches it through
a network path that infra-engineer defines in Terraform; §11 costs the smallest such client.

Data-plane IAM actions have the `neptune-db:` prefix `[V6]`. That the cluster uses IAM database
authentication is a Terraform setting (infra-engineer). Roles:

- Runtime query role (services, rag): `neptune-db:ReadDataViaQuery` and
  `neptune-db:GetQueryStatus` `[V6]` on the cluster resource, restricted to openCypher with the
  condition key `neptune-db:QueryLanguage` `[V6]` (its exact values are on
  `iam-data-condition-keys.md`, not read `[U]`).
- Loader role (storage CLI, human-run): `neptune-db:StartLoaderJob`,
  `neptune-db:GetLoaderJobStatus`, `neptune-db:ListLoaderJobs`, `neptune-db:ReadDataViaQuery`
  `[V6]`.
- Both roles: `neptune-db:connect` only if the current documentation still requires it; it is
  not in the action list read `[U]`.
- Role assumed by Neptune for the bulk loader: S3 read and list only `[V1]`: `s3:GetObject` on the
  graph export prefix, `s3:ListBucket` on the bucket.

Never granted to any agent or runtime role: `neptune-db:WriteDataViaQuery`,
`neptune-db:DeleteDataViaQuery`, `neptune-db:CancelQuery`, `neptune-db:ResetDatabase`,
`neptune-db:CancelLoaderJob` `[V6]` (the human cancels). Reset (fast reset) is data destruction:
human only (`docs/agents.md` §5); the human who resets the graph also deletes its occupant item
(§4.5), the only way an occupant is released. infra-engineer writes these policies in Terraform.

### 3.9 Phase 6 handoff H7-1: AuthorMention and `RESOLVES_TO` (decided: option A, a scoped deferral; option C to be reconsidered before Phase 14)

Facts `[P6]` (e301 `S3` manifest): `nodes/type=author-mention` 6,178 rows (8 files, 1,320,291
bytes); `edges/type=resolves-to` 6,178 rows (8 files, 2,264,488 bytes). Researcher identity status
in the e301 Neptune CSV: `CLUSTERED` 1,730, `SINGLETON` 264, `SINGLETON_UNDECIDED` 111 (of 2,105).
IDs: `am1:` = H(sourceType, normalized source record ID, position), independent of runs and of
entity-resolution decisions; the `RESOLVES_TO` `ge1:` takes the `md1:` decision (or the `au1:`
authorship for a singleton), and `md1:` includes the ER run ID, so a `RESOLVES_TO` edge ID changes
when entity resolution is rerun even if the link is the same. No CSV export exists for them; any
option except A needs a Neptune CSV (spark-engineer extends job 11, or storage renders CSV from
the Parquet with core `NeptuneCsv`, which needs header constants for both types in core:
domain-engineer).

- **A. Exclude (status quo).** Graph size added (e301): 0. Runtime value: mention-level questions
  ("which source record names this researcher") are answered from S3 Parquet / an
  `EntityLinkCache` (§4.2) instead of the graph. Cost and risk: none; the graph stays
  researcher-level; the README :640-663 model is partly in S3.
- **B. Include all.** Adds 6,178 vertices and 6,178 edges: 12,356 elements, about +42 % over the
  29,300 loaded (3,550 vertices and 25,750 edges in the §3.1 table). Runtime value: the full
  README model in one store; mention-to-researcher traversal for provenance questions. Cost and
  risk: small at e301 scale; mentions already outnumber researchers about 2.9 to 1 at e301 (6,178
  to 2,105) and the ratio is expected to grow at full DBLP scale (more instance memory and load
  time); `RESOLVES_TO` IDs churn per ER run, so a new ER run always needs a fresh graph.
- **C. Include only for uncertain identity**: mentions whose researcher is `SINGLETON_UNDECIDED`
  (and their `RESOLVES_TO`). Adds about 111 vertices and 111 edges (about 222 elements, +0.8 %),
  assuming one mention per such researcher; not measured (the exact figure is the sum of
  `mentionCount` over those 111 researchers, a CSV read). Runtime
  value: answers can show the uncertain link explicitly; most useful for the "identity uncertain"
  label. Cost and risk: needs a filter rule in the export (a scope decision, documented); a
  partial model may confuse readers.
- **D. Include C plus mentions of researchers with `ambiguousCoauthorLinks > 0`.** Size between C
  and B (not measured: needs a Parquet read). Adds the duplicated-slot cases. More rules; size
  unmeasured.

**Decided by the human: H7-1 option A** (`docs/agent-runs/phase-07/decision-register.md`), as a
scoped deferral: AuthorMention and `RESOLVES_TO` stay out of Neptune for Phase 7, and option C is
to be reconsidered before Phase 14. The `EntityLinkCache` is loaded by `EntityLinkLoader` (H7-3,
§4.2). The analysis below is kept as written.

Recommendation (for the human to decide): **A for Phase 7**, with the `EntityLinkCache` providing
the mention-to-researcher lookup that runtime needs, and C as the next step if evaluation shows
answers need the uncertain links in the graph. Reason: no new export or core header is needed now,
it keeps the bounded AWS test small (B-25), and the data stays traceable through S3. Any of B, C,
D is a scope expansion and needs the human's decision plus the owners above.

### 3.10 `DERIVED_FROM`, `SUPPORTED_BY`, `DatasetSnapshot`, `TextChunk`

- **`DatasetSnapshot` vertex.** Buildable: the ID, core `StableIds.datasetSnapshot`
  (`ds1:<manifest key>:<snapshot>`); every manifest's provenance lists the `ds1:` IDs (e301:
  crossref, dblp, openalex and two upstream ScholarChain runs `[P6]`). Gap: no node properties in
  CONTRACTS.md §5.16 / `GraphProperties`; no Neptune header. domain-engineer contract amendment
  needed.
- **`DERIVED_FROM` (node → `ds1:`).** Buildable: the formula exists (`ge1:`, source evidence any
  stable ID). Gap: which snapshots each node derives from is not defined: `GraphNode.provenance`
  names the graph run and its upstream snapshots, which are run-level, not per-node source
  records. A per-node rule (for example "the `ds1:` of each `sourceRecordIds` entry's source") is
  a new contract rule needing human sign-off. Not invented here.
- **`SUPPORTED_BY` (any → any).** Buildable: the formula exists (`ge1:`). Gap: semantics undefined
  (which node is supported by which). A property graph edge cannot start at an edge, so
  "`COAUTHORED_WITH` supported by `Work`" needs either an edge-as-vertex model or the existing
  `coauthorEdgeId` / `supportingWorkIds` pointer (already present). Needs a contract definition.
- **`TextChunk` vertex.** Buildable: the `ch1:` formula exists (`StableIds.textUnit`). Gap: no
  Phase 6 text chunks; `SemanticSummary` uses `ss1:`; `DocumentType` has no community, path or
  topic values; no node properties. Phase 8 / rag scope.

Recommendation: none of the four is loaded in Phase 7; each needs a contract amendment
(domain-engineer) and, where an ID or derivation rule is new, the human's sign-off (O5).

## 4. DynamoDB

Common rules for every table:

- Billing mode `PAY_PER_REQUEST` (on demand). Point-in-time recovery: infra choice (Terraform).
- Attribute names below are the item attribute names. `S` string, `N` number, `BOOL`, `L` list,
  `M` map. Key attributes are generic `pk` and `sk` (strings) so the key schema never changes; the
  meaning is per table.
- Each item holds `record` (`S`, canonical core JSON via `Json.canonical`, when a core record
  exists), `contentSha256` (`S`, hex SHA-256 of `record`), `schemaVersion` (`N`), `runId` (`S`),
  and `provenanceIds` (`L` of `S`: the source or evidence IDs). Readers decode `record` with the
  core codec and validator, so storage adds no second schema.
- Sizes: an item can be up to 400 KB once stored; a partition key value up to 2,048 bytes and a
  sort key value up to 1,024 bytes `[V7]`. The repository validates both key lengths
  (`KEY_TOO_LONG`) and computes the serialized item size before every write; above a configured
  threshold (default 300 KB) the item is either stored as an S3 pointer (EvidenceBundle, §4.4) or
  rejected with `ITEM_TOO_LARGE` (other tables). Never truncated.
- **Conditional writes use `PutItem` or `UpdateItem` only** (or `TransactWriteItems`, not used
  now). `BatchWriteItem` cannot carry conditions on individual put and delete requests `[V7]`, so
  it is never used for a conditional write (§4.6).
- Idempotent conditional put (`putIdempotent`): `PutItem` with
  `ConditionExpression = attribute_not_exists(pk)` (create-only `[V7]`) and
  `ReturnValuesOnConditionCheckFailure = ALL_OLD` `[V7]`. Success: `Created`. On
  `ConditionalCheckFailedException` (400) `[V7]` the old item's `contentSha256` is compared:
  equal: `Unchanged` (idempotent rerun, no write); different: `Conflict`, recorded, not retried.
  The verification file confirms the parameter only; that the exception then carries the old item
  is unverified `[U]` (§14). So the adapter reads the item from the exception when it is there,
  and otherwise falls back to a strongly consistent `GetItem` on the same key and compares that
  item. If the fallback finds no item (no storage code deletes one, so this means outside
  interference), the outcome is `Conflict` with reason `ITEM_VANISHED`, reported, not retried.
  S7-0's `OR contentSha256 = :h` condition with `ReturnValues = ALL_OLD` is dropped.
- **Ambiguous 500.** A 500 on a write means the operation "may have succeeded or failed" `[V7]`.
  `putIdempotent` relies on its condition: the retry either creates the item or fails the
  condition with an equal hash (`Unchanged`); the repository counts such cases in
  `ambiguousRetries` so the "created" counter is never silently wrong. A conditional `UpdateItem`
  retried after a 500 that fails its condition is followed by a strongly consistent `GetItem`: if
  the item already holds the intended state and version, the update counts as applied; otherwise
  `Conflict`.
- No `Scan` anywhere; no secondary index (each access pattern below is a key lookup or a `Query`
  on `pk`). Reads are strongly consistent where a write precedes the read in the same flow.
- **Paging.** Every `Query` follows `LastEvaluatedKey` (passed back as `ExclusiveStartKey`) until
  it is absent or the access pattern's item bound is reached; a result is never taken from the
  first page alone. The bound is per pattern (below); reaching it with a `LastEvaluatedKey` still
  present is reported as `RESULT_BOUND_EXCEEDED`, never silently cut. The page size limit (1 MB
  per page) and the paging fields are not in the verification file `[U]` (§14); `DynamoDbTableIT`
  pages through a query with `Limit` 2 to check them, and `FakeKeyValueTable` pages too.
- Table names: `<prefix>-run-ledger`, `-entity-link-cache`, `-query-session`, `-evidence-bundle`,
  `-artifact-registry`, `-researcher-metric-cache` (prefix from configuration, Terraform outputs).

`UpdateItem` with a `ConditionExpression` is used below; its API page was not among the pages
read `[U]` (the condition and failure semantics are assumed to match `PutItem` `[V7]`, and
`DynamoDbTableIT` checks them).

### 4.1 RunLedger

Purpose: state of each load (and later each runtime batch) and its steps; audit, never disposable.

- `pk`: run ID of the load invocation (`run1:…`).
- `sk`: `RUN` (header), `STEP#<target>#FILE#<i>` for a manifest file, or
  `STEP#<target>#TASK#<step name>` for a step that is not a file (for example the success check).
  `<i>` is the file's 0-based position in the manifest's `files` list, zero-padded to 5 digits
  (so the keys sort in manifest order). The manifest is fixed for the run (its SHA-256 is in the
  header, `manifestSha256`), so the position identifies the file uniquely. File content is **not**
  part of the key: identical files (for example header-only parts of empty partitions, which all
  have the same bytes and SHA-256, SPARK.md §8k) get distinct steps.

Attributes: header `graphRunId` (S), `stage` (S, `storage-load`), `state` (S: `STARTED`,
`SUCCEEDED`, `FAILED`), `manifestUri` (S), `manifestSha256` (S), `startedAt` (S, ISO-8601 UTC),
`endedAt` (S), `record` (S, the core `RunManifest`), `counters` (M of N); step `target`,
`fileIndex` (N), `path` (S, as written), `fileSha256` (S, from the manifest), `fileBytes` (N),
`neptuneLoadId` (S, optional; the latest attempt), `neptuneLoadIds` (L of S, every attempt,
including an adopted one, §3.1), `adopted` (BOOL), `neptuneStatus` (S), `neptuneErrors` (S, the
first error page as JSON), `totalRecords` (N, recorded only, §3.2), `state` (S: `PENDING`,
`RUNNING`, `SUCCEEDED`, `FAILED`, `TIMED_OUT`), `attempts` (N), `lastError` (S, class and message,
no secrets), `version` (N).

Access patterns (operation and key condition):

- Start a load: `PutItem` `RUN`; condition `attribute_not_exists(pk)`.
- Record a step: `PutItem`; condition `attribute_not_exists(sk)`.
- Advance a step or run: `UpdateItem`; condition `#state = :expected AND version = :v`; sets
  `version = :v + 1`. Illegal transitions are rejected by the condition, never retried.
- Read a run and its steps: `Query pk = :run`, paged (bound: one item per manifest file, the
  task steps and the header; 81 plus the task steps for e301).
- Steps of one target: `Query pk = :run AND begins_with(sk, :prefix)` with
  `:prefix = STEP#NEPTUNE#`, paged.

Listing loads of a graph run uses `ArtifactRegistry` (§4.5), so no index on `graphRunId` is
needed. TTL: none.

### 4.2 EntityLinkCache

Purpose: `RESEARCHER_LOOKUP`: an identifier or a name to researcher IDs of the active graph run.
Rebuildable from S3 (Parquet researcher and author-mention nodes and `RESOLVES_TO` edges), but not
disposable while its run is active, so no TTL.

- `pk`: lookup key: `orcid:<ORCID>`, `dblp-pid:<pid>`, `openalex:<A…>`, `mention:<am1:…>`,
  `name:<core TextNormalization.name(raw)>` (a name key over 2,048 bytes `[V7]` is rejected
  `KEY_TOO_LONG`). An `orcid:` key holds the core-normalized hyphenated ORCID
  (`ExternalIds.normalizeOrcid`, for example `orcid:0000-0002-1825-0097`): never the URL form, the
  unhyphenated form or a lower-case `x`. Callers normalize an ORCID with
  `ExternalIds.normalizeOrcid` before a lookup; a lookup with any other form finds nothing.
- `sk`: `<graphRunId>#<researcherId>`.

Attributes: `researcherId` (S), `graphRunId` (S), `identityStatus` (S), `displayName` (S),
`linkKind` (S: `ORCID`, `DBLP_PID`, `OPENALEX`, `MENTION`, `NAME`), `evidenceIds` (L of S: the
`ge1:` `RESOLVES_TO` edge, `md1:` or `au1:` behind the link, or the researcher node's provenance),
`evidenceIdsOmitted` (N, only when greater than 0: evidence IDs left out by the loader's evidence
bound, below), `contentSha256`.

Access patterns:

- Researchers for a key in the active run: `Query pk = :key AND begins_with(sk, :run#)`, paged,
  item bound from configuration (default 20; a name can be ambiguous, the answer lists candidates
  with `identityStatus`; more than the bound is `RESULT_BOUND_EXCEEDED`, reported to the caller).
- Load: `putIdempotent` per item.

Sources: researcher vertices (`orcid`, `displayName`), author-mention nodes (`rawName`,
`sourceWorkId`) and `RESOLVES_TO` edges from Parquet. External person IDs per mention
(`dblp-pid`, `openalex`) are on the core `AuthorMention` record in the curated zone, not on the
Phase 6 `GraphNode`; whether the loader reads the curated records too is decided in the
implementing order (the `ORCID` and `NAME` keys need only Phase 6 outputs).

**`EntityLinkLoader` (work order S7-5; human decisions H7-1 option A, H7-3).** Implemented in
`load/EntityLinkLoader.scala`; CLI `StorageLoadMain load-entity-links --config <file> --profile
<p> --manifest <S3 load manifest> --confirm-run <graphRunId>` (refuses without `--profile` or
`--confirm-run`, like every writing subcommand; never run in Phase 7).

- **Sources.** The graph run's `S3` load manifest (SPARK.md §8k), filtered by folder to
  `nodes/type=researcher`, `nodes/type=author-mention` and `edges/type=resolves-to` of the
  manifest's run, window `all` (core `GraphLayout.dir`). Only those files are verified (marker,
  size, SHA-256, §2.4) and read; the other tables of the manifest are counted (`manifestFiles`)
  and not opened. A manifest without one of the three tables is `SOURCE_TABLE_MISSING`. Rows are
  core `GraphNode` and `GraphEdge` v1 (`ParquetRows.graphNodes`, `graphEdges`). Every row must
  carry the manifest's graph run (`GRAPH_RUN_MISMATCH`).
- **Keys not built: `dblp-pid:` and `openalex:`.** They cannot be derived from Phase 6 outputs:
  the per-mention person IDs are only on the curated-zone `AuthorMention` records, which are out
  of scope (S7-5). `LinkKind.DblpPid` and `LinkKind.OpenAlex` stay defined for a later order.
- **Links and evidence.**
  - `mention:<am1:…>` → the researcher of the mention's one `RESOLVES_TO` edge; evidence: the
    `ge1:` edge, its `sourceEvidenceIds` and its provenance `sourceRecordIds` (the `md1:`
    decision when present, and the `au1:` authorship).
  - `name:<TextNormalization.name(rawName)>` per mention, with that mention's evidence.
  - `name:<TextNormalization.name(displayName)>` and `orcid:<orcid>` per researcher node, with the
    researcher node's provenance `sourceRecordIds` (its own ID and its open `md1:` decisions,
    SPARK.md §4): the node that carries the property is its source.
  - `identityStatus` and `displayName` always come from the researcher node.
  - Contributions with the same (key, researcher) collapse into one item; its evidence is the
    sorted, distinct union. Every evidence ID resolves to an input record: a `RESOLVES_TO` edge,
    its `md1:` or `au1:`, or a researcher node.
- **Evidence bound** (`EntityLinkLoaderConfig.maxEvidenceIds`, default and maximum 1,000; report
  parameter `entityLinks.maxEvidenceIds`). Each contribution is one group (one mention's IDs, or
  the researcher node's); groups are taken whole while the union stays within the bound, the
  researcher node's group first (review R-P7-3 NIT-1), then the mention groups in byte-wise order
  of the mention ID; the first group that would pass the bound and every later
  group are left out (a single group larger than the bound keeps its first IDs, byte-wise). The
  item records the number of distinct IDs left out in `evidenceIdsOmitted` (`record` field and
  `N` attribute, both absent when 0), the report counts `evidenceBoundReached` (items) and
  `evidenceIdsOmitted` (IDs) and carries a `WARNING` `EVIDENCE_BOUND_REACHED`; the complete set
  stays in the S3 Parquet sources. Measured by `EntityLinkLoaderSuite`: an item with 1,000
  68-character IDs, a 2,048-byte `name:` key and a 1,024-byte display name is under the default
  300,000-byte threshold. Under a smaller configured threshold an item can still be
  `ITEM_TOO_LARGE`, which rejects the load before any write (never truncated silently).
- **Ambiguity is kept.** A name shared by several researchers gives one item per researcher under
  the same `pk`, each with its own `identityStatus` (`SINGLETON_UNDECIDED` stays). The report
  counts `ambiguousKeys` (keys with more than one researcher) and `keysOverResultBound` (keys
  with more researchers than the configured lookup bound, `dynamodb.entity-link-result-bound`),
  with a `WARNING` `KEYS_OVER_RESULT_BOUND`: a runtime lookup of such a key is
  `RESULT_BOUND_EXCEEDED`.
- **Validation before any write, all or nothing** (`VALIDATION_FAILED`, rejected records):
  `ROW_DECODE_FAILED`, `ROW_COUNT_MISMATCH`, `GRAPH_RUN_MISMATCH`, `INVALID_RECORD` (core
  validator, including every stable ID and the recomputed `ge1:`), `WRONG_NODE_TYPE`,
  `WRONG_EDGE_TYPE`, `DUPLICATE_KEY_CONFLICT` (a node or edge ID with differing content in the
  run; identical repeats count in `duplicateSkipped`; a (key, researcher) item cannot conflict,
  because its kind follows from the key and its status and display name from the one researcher
  node), `MISSING_PROPERTY`, `BLANK_NAME`, `BLANK_ORCID`, `ORCID_NOT_NORMALIZED` (a researcher
  `orcid` that differs from `ExternalIds.normalizeOrcid` of itself, review R-P7-3 MINOR-1),
  `INVALID_IDENTITY_STATUS`, `EDGE_ENDPOINT_MISSING`,
  `MENTION_WITHOUT_RESOLVES_TO`, `MENTION_MULTIPLE_RESOLVES_TO`, `IDENTITY_STATUS_MISMATCH` (a
  mention or edge status differing from its researcher node), and the item checks `KEY_TOO_LONG`,
  `ITEM_TOO_LARGE`, `INVALID_ENTITY_LINK` (for example a researcher node whose provenance cites a
  source record ID that is not a stable ID). A record rejected for itself does not also reject the
  records that refer to it (one reason per root cause). Rejected records are written in
  (reason, recordId) byte-wise order.
- **Phase 6 mention integrity violations fail the load (review R-P7-3 MINOR-2; decided by the
  human, H7-4, 2026-11-23: strict failure is the approved policy; skip-and-report is not
  adopted).** Phase 6 writes every author-mention node but a `RESOLVES_TO` edge only per
  authorship. Phase 6 *tolerates* `MENTION_WITHOUT_WORK` and `MENTION_WITHOUT_RESEARCHER`: it
  records them as integrity violations and still completes the graph run, because the graph's
  researcher-level outputs stay valid (SPARK.md). The entity-link load is *strict*: any mention
  without exactly one `RESOLVES_TO` edge, or otherwise malformed, fails the whole load with
  `VALIDATION_FAILED` (`MENTION_WITHOUT_RESOLVES_TO` and the other reasons above) before any
  write, so the runtime lookup table is never partial. Each tolerated Phase 6 violation leaves a
  mention with no `RESOLVES_TO` edge, so a Phase 6 run with any `MENTION_WITHOUT_WORK` or
  `MENTION_WITHOUT_RESEARCHER` violation fails `load-entity-links` (nothing written), and no
  runtime lookup works for that graph run. Operators check the Phase 6 violation counters of the
  graph run before running `load-entity-links`; a run with such violations needs an upstream fix
  (or a new human decision) before its entity links can be loaded.
- **No record text in reports.** Rejected records and issues name stable IDs and counts; a
  `name:` key is reported as `name:sha256=<first 16 hex of the key's SHA-256>#<researcherId>`.
- **Idempotency and registry.** `putIdempotent` per item in (key, researcher) byte-wise order:
  first load `created = N`, same-run reload `unchanged = N` with a byte-identical table; other
  content under a key is `CONTENT_CONFLICT` (never overwritten; the remaining items are written
  and the load fails). **No occupant claim**: the graph run is in every `sk`, so runs coexist
  (§4.5, as `MetricCacheLoader`). The run is registered (`RUN#`, `loadRunIds`, `LOADING`,
  `LOADED` or `FAILED`) under its own registry partition `DYNAMODB#<table prefix>-entity-link-cache`
  (the table name), not under the metric cache's `DYNAMODB#<table prefix>`: the two loads of one
  graph run read different manifests, and one `RUN#` entry would conflict
  (`REGISTRY_CONFLICT`). `ACTIVE` stays the metric cache's (§15.2, R-P7 m6); the runtime checks
  the entity-link `RUN#` state before it uses the cache for the active run.
- **Report placement.** The load report, rejected records and run manifest are filed under
  `target=dynamodb` (the store written); `manifestUri` and `manifestSha256` name the `S3`
  manifest as read, and the parameter `entityLinks.sourceManifestTarget = S3` records it.
- **Failures** (each with a valid written report, tested on the fakes): store errors including
  real-looking AWS codes (§7.1), `FILE_MISSING`, `HASH_MISMATCH`, `SIZE_MISMATCH`
  (`VERIFICATION_FAILED`), an unreadable source file (`SOURCE_FILE_UNREADABLE`,
  `PARQUET_UNREADABLE`), and a store failure part way through writing (items already written
  stay; `RUN#` and the ledger header `FAILED`; a same-run retry completes the load). The ledger
  holds the header only, as for `MetricCacheLoader`.

### 4.3 QuerySession

Purpose: the runtime's per-request record of query plans and answers. **No TTL on anything a
claim cites** (ruling O9, CLAUDE.md rule 6: every runtime claim cites evidence IDs that resolve to
stored records). `QueryPlan` and `AnswerResponse` items, and the claims inside them, are kept as
long as their evidence bundles (§4.4), which are never disposable: they carry no `expiresAt`, and
the repository refuses to write one on a `PLAN#` or `ANSWER#` item (`TTL_ON_CITED_ITEM`). TTL is
allowed only on genuinely transient session state, if service-engineer defines any (for example
an in-progress marker); none is defined now, so the table has no TTL attribute and TTL is not
enabled on it. If transient items are added later, only they carry `expiresAt` (N, Unix epoch
seconds, the type TTL requires `[V7]`), and because expired items are deleted "within a few days"
and can still appear in reads until then `[V7]`, every reader of them treats an expired item as
absent. **Open item for service-engineer (Phase 10):** confirm the retention of plans and answers
and whether any transient session state exists.

- `pk`: runtime request run ID (`run1:`), the run that `StableIds.queryPlan` hashes.
- `sk`: `PLAN#<qp1:…>` or `ANSWER#<an1:…>`.

Attributes: `record` (core `QueryPlan` or `AnswerResponse`), `queryId`, `createdAt` (S),
`contentSha256`.

Access patterns: save a plan or answer: `putIdempotent` (the IDs are content-derived); read a
session: `Query pk = :run`, paged, item bound 100; read one plan or answer: `GetItem`.

Phase 9 (S9-1, §17.8): the same table also holds one query audit item per query, `pk`
`AUDIT#<qp1:…>`, `sk` `AUDIT` (core `QueryAuditRecord`, `putIdempotent`, no TTL).

Phase 10 (S10-1, §18): the same table also holds jobs (`JOB#<run1:…>` / `JOB`), job queue and
lease hints (`JOBQ#QUEUED#<bb>`, `JOBQ#LEASE#<bb>`), API idempotency records
(`IDEMPOTENCY#<sha256>` / `IDEMPOTENCY`) and execution traces (`TRACE#<qp1:…>` / `TRACE`). Job
hints and idempotency records are the first **transient** items: they carry `expiresAt` (N, epoch
seconds), and every reader treats an expired one as absent. Plans, answers, audits, jobs and
traces still carry no `expiresAt`. TTL on `expiresAt` is not enabled yet (a Terraform change,
§18.9).

Assumption to confirm with service-engineer: a "session" is one runtime request run (`run1:`). A
multi-request conversation needs a session ID kind that core does not have (gap §10).

### 4.4 EvidenceBundle

Purpose: the evidence behind every answer; audit, never disposable, no TTL.

- `pk`: query plan ID (`qp1:`).
- `sk`: bundle ID (`eb1:`).

Attributes: `storage` (S: `INLINE` or `S3`), `record` (S, core `EvidenceBundle`, when inline),
`bundleS3Uri` (S) and `bundleSha256` (S, when in S3), `itemCount` (N), `evidenceIds` (L of S,
omitted when that list alone would pass the size threshold), `runId`.

- Size rule: canonical JSON at most the threshold (default 300 KB, below the 400 KB item limit
  `[V7]`): inline. Above: the JSON is written with `putIfAbsent` to
  `{root}/reports/evidence-bundles/<eb1 hex>.json` first, then the pointer item is written. A
  reader verifies `bundleSha256` after the download.
- Access: `GetItem (qp1, eb1)` (an `AnswerResponse` names both); `Query pk = :qp1`, paged
  (item bound from configuration, default 100), for every bundle of a query. Evidence lookup by
  `ev1:` goes through the bundle that cites it; no index. Phase 10 (S10-1, §18.4) adds evidence
  index items to this table (`pk` `EVIDENCE#<ev1:…>`, `sk` `QUERY#<qp1:…>#<eb1:…>`), still with
  no secondary index; bundle items and their access patterns are unchanged.

### 4.5 ArtifactRegistry

Purpose: which graph run **occupies** each exclusive store (the Neptune graph, each S3 Vectors
index), which graph runs were verified and loaded into which store, and which run is active per
store.

- `pk`: store instance: `<store>#<instance>`, where `<store>` is a core `LoadTarget` wire value
  (`NEPTUNE`, `DYNAMODB`, `S3_VECTORS`, `S3`) and `<instance>` names the physical store from
  configuration (a Terraform output): the Neptune cluster resource ID, the vector bucket name, the
  DynamoDB table prefix, the store bucket. A new cluster or bucket is therefore a new partition
  with no occupant.
- `sk`: `OCCUPANT#GRAPH` (Neptune), `OCCUPANT#<indexName>` (S3 Vectors, one per index),
  `RUN#<graphRunId>`, or `ACTIVE`.

Attributes: `OCCUPANT#…`: `graphRunId` (S), `state` (S: `LOADING`, `LOADED`, `FAILED`),
`loadRunId` (S, the load invocation that made the last transition), `claimedAt`, `updatedAt` (S,
ISO-8601 UTC), `version` (N), `history` (L of M: each transition with load run ID, from, to,
time; bounded to the last 50). `RUN#…`: `manifestUri`, `manifestSha256`, `fileCount` (N),
`records` (N), `state` (S: `VERIFIED`, `LOADING`, `LOADED`, `FAILED`; a record of the last
outcome, not the lock), `loadRunIds` (L of S: every load invocation of this graph run for this
store, appended right after the claim and before the first load request or vector write, R-D7-2
MINOR-1; append-only), `version` (N), `policyVersion`. `ACTIVE`: `graphRunId`, `version`
(N).

**Occupant state machine** (Neptune graph and each S3 Vectors index; `DYNAMODB` and `S3` have no
occupant, because their keys are run-scoped and runs coexist). `:run` is the graph run, `:me` the
load invocation's run ID, `:v` the version read before the write.

Transitions (from → to: who and when; the single conditional write):

1. absent → `LOADING`: the claim, before the first load request; `PutItem`, condition
   `attribute_not_exists(sk)`.
2. `FAILED` → `LOADING`: same-run retry; `UpdateItem`, condition
   `graphRunId = :run AND #state = :failed AND version = :v`.
3. `LOADED` → `LOADING`: same-run reload; `UpdateItem`, condition
   `graphRunId = :run AND #state = :loaded AND version = :v`.
4. `LOADING` → `LOADED`: the holder, after the success check passed; `UpdateItem`, condition
   `#state = :loading AND loadRunId = :me AND version = :v`.
5. `LOADING` → `FAILED`: the holder on any failure, or the human's `abandon-load` naming the
   stuck invocation; `UpdateItem`, condition
   `#state = :loading AND loadRunId = :holder AND version = :v`.
6. any → absent: the human only, with a store reset (§3.8); a new index or bucket is a new key.
   Not a storage operation.

Transitions 1-3 set `loadRunId = :me`; every transition sets `version = :v + 1`. The work
order's form `attribute_not_exists(sk) OR graphRunId = :run` is refined by the state and version
terms above, so that a same-run claim cannot take a graph that another invocation is `LOADING`.

- **Refusals.** A failed claim is followed by a strongly consistent `GetItem` of the occupant:
  another graph run in any state: `GRAPH_HOLDS_OTHER_RUN` (Neptune) or `INDEX_HOLDS_OTHER_RUN`
  (S3 Vectors); this run `LOADING` under another `loadRunId`: `OCCUPANT_BUSY`; a version race
  only (state allows the claim): re-read and try once more, then `OCCUPANT_BUSY`. No load request
  or vector write is ever sent without a successful claim.
- **Concurrent loaders** are serialized by the occupant item: every transition is one conditional
  write on one item, so of two simultaneous claims at most one succeeds; the other is refused and
  sends nothing. That a conditional write is atomic against a concurrent writer of the same item
  is not stated in the verification file `[U]` (§14), nor are the `UpdateItem` condition
  semantics (§4); `ArtifactRegistrySuite` checks the fake and `DynamoDbTableIT` the service.
- **No loader release.** No loader transition removes the occupant or changes its `graphRunId`.
  A failed run B stays the occupant (state `FAILED`), so run C cannot overlay B's persisted
  partial data `[V1]`; only B can be retried, or the human resets the store.
- **Crashed holder.** A loader that dies leaves `LOADING`. Nothing times out on its own: the human
  runs `StorageLoadMain abandon-load --load-run <id> --confirm-run <graphRunId>`, which moves it
  to `FAILED` (data is untouched), after which the same run can be retried.
- **Holder re-check (R-D7-2 MINOR-2).** `abandon-load` cannot tell a dead holder from a live,
  slow one. So the holder re-reads the occupant with a strongly consistent `GetItem` before each
  `StartLoaderJob` (§3.1 step 3) and before each `PutVectors` batch (§5.5), and stops with
  `OCCUPANT_LOST` unless `state = LOADING AND loadRunId = :me`. An abandoned holder that is still
  alive therefore sends at most the one request already in flight, and its final transition
  (4 or 5) fails its condition. Its loads stay recorded in `RunLedger` and `loadRunIds`, so the
  next same-run invocation reconciles or adopts them (§3.1).
- **Ambiguous 500 on a transition** (§4): a strongly consistent `GetItem`; if the occupant holds
  the intended state with `loadRunId = :me` and version `:v + 1`, the transition counts as applied.

Access patterns:

- Claim and transitions: the table above.
- Register a run for a store: `PutItem RUN#…`, `putIdempotent`; record outcomes with `UpdateItem`
  (condition `version = :v`).
- Activate a run: `UpdateItem ACTIVE`, condition `attribute_not_exists(sk) OR version = :v`. For
  `NEPTUNE` only when `OCCUPANT#GRAPH` is this run in state `LOADED`; for `S3_VECTORS` only when
  every index occupant the run loaded is this run in state `LOADED`; for `DYNAMODB` and `S3` only
  when the `RUN#` item is `LOADED`. Checked first; a race is caught by the versions.
- Runtime, active run of a store: `GetItem (<store>#<instance>, ACTIVE)`. A same-run reload
  (`LOADED` to `LOADING`) leaves `ACTIVE` unchanged: it re-applies identical values (§3.1).
- Runs loaded into a store: `Query pk = :store AND begins_with(sk, "RUN#")`, paged.

TTL: none.

**Activation (`StorageLoadMain activate`, St14-2; `runtime.GraphRunActivation`).** This is the only
command that writes `ACTIVE`. A human runs it. It writes to AWS, and it needs a recorded human
approval before it is run against real stores.

```text
activate --config <file> --profile <p> --graph-run <graphRunId> --confirm-run <graphRunId>
         [--neptune-cluster-id <id>] [--replace-active <graphRunId now ACTIVE>]
```

These refusals happen before any client is built (exit 2):

- a missing `--profile` or `--confirm-run` ("writes to AWS and requires …");
- a missing `--config` or `--graph-run`;
- a `--graph-run` or `--replace-active` that is not a `run1:` ID;
- `CONFIRM_RUN_MISMATCH`: `--confirm-run` must equal `--graph-run` exactly;
- a `--replace-active` that names the run being activated;
- an invalid configuration.

After that, the command fails closed. Every check is a read and runs before the first write, so a
refusal writes nothing (exit 2, `REFUSED: <code>: <detail>`). The store set is the one the runtime
reads together (§17.11):

- `DYNAMODB#<prefix>`, the metric cache. Its `ACTIVE` is what `LiveGraphRun.open` reads.
- `DYNAMODB#<prefix>-entity-link-cache`, which holds the `S3` manifest registration. Its `ACTIVE`
  is neither read nor written.
- `NEPTUNE#<id>`, when `--neptune-cluster-id` is given. This is the `consistentWith` store of
  `LiveGraphRun.open`.

| Code | When |
|---|---|
| `UNKNOWN_RUN` | No store of the set knows the run (no `RUN#` entry, no Neptune occupant). |
| `RUN_ABANDONED` | The Neptune occupant is this run, `FAILED` by `abandon-load` (its last history entry). |
| `STORE_INCONSISTENT` | The Neptune graph holds another run (`GRAPH_HOLDS_OTHER_RUN`), or a registration, manifest or file does not check out. The detail starts with the underlying code: `CONTENT_HASH_MISMATCH`, `NOT_REGISTERED`, `POLICY_VERSION_MISMATCH` (any registration or manifest of the set compared with the `S3` manifest's policy version), `TARGET_MISMATCH`, `MANIFEST_SHA_MISMATCH`, `GRAPH_RUN_MISMATCH`, `MANIFEST_VERIFICATION_FAILED` (run marker, sizes and hashes of every file of every manifest of the set), `NO_WINDOWS`, `TABLES_NOT_REGISTERED`, or a `ManifestReader` code. |
| `PARTIALLY_LOADED` | Some stores of the set are `LOADED` for the run and others are not (absent, `VERIFIED`, `LOADING`, `FAILED`). The detail names each store's state. |
| `NOT_LOADED` | No store of the set is `LOADED`. `ArtifactRegistry.activate` itself also returns it if a state changed after the checks. |
| `UNSUPPORTED_STORE` | An `S3_VECTORS` store is in the set (library callers only; the CLI never adds one). |
| `OTHER_RUN_ACTIVE` | A store to be written already names another run, and `--replace-active` does not name exactly that run. |
| `REPLACE_ACTIVE_MISMATCH` | `--replace-active` names a run that no written store's `ACTIVE` names (a stale switch intent). |
| `ACTIVATION_RACE` | The conditional write of `ArtifactRegistry.activate` lost a race. The detail names the stores already written. |

The tables check is `LiveGraphRun.verifyRun`. It is the same code that `LiveGraphRun.open` runs
after it reads `ACTIVE`, so an activated run passes the runtime's startup checks as of activation
time. The manifests of the other stores (`DYNAMODB`, `NEPTUNE`) are also read with
`ManifestReader` for their own target and verified with `S3ManifestVerifier`.

**Another active run.** The registry's own contract permits a switch (`attribute_not_exists(sk) OR
version = :v`). Nothing in this section forbids it, so the CLI permits it too, but never silently.
A store whose `ACTIVE` names another run is switched only when `--replace-active` names that run
exactly, and the output says `(replaced <old run>)`.

**Writes.** The writes are calls to `ArtifactRegistry.activate`, unchanged, each with its own
precondition and conditional write. The `consistentWith` store (Neptune) is written first and
`DYNAMODB#<prefix>` last, because the runtime keys off the latter.

**Repeat calls.** A repeat call runs every check above again. When every store to be written
already names the run and `--replace-active` is not given, it writes nothing and prints
`(unchanged)` for each store (exit 0). A repeat call that still passes `--replace-active <old run>`
is refused with `REPLACE_ACTIVE_MISMATCH` (exit 2, nothing written), because after the switch no
written store's `ACTIVE` names the old run any more (`GraphRunActivationSuite`, "another ACTIVE run:
refused unless --replace-active names it; then switched"); drop the flag to repeat the call. If an
earlier call wrote only Neptune before it failed, a rerun completes the activation: stores that already name the run print `(unchanged)`, and a
store that still names the old run needs the same `--replace-active <old run>` as before.

**Neptune (`--neptune-cluster-id`).** Pass `--neptune-cluster-id` whenever the services read
Neptune. Without it, `NEPTUNE#<id>` is not in the store set: its occupant is not checked (so
`GRAPH_HOLDS_OTHER_RUN` and `RUN_ABANDONED` cannot be detected) and its `ACTIVE` is not written.
The runtime does not make up for this: the services open the graph run with
`AwsRuntimeStores.openGraphRun(checkRunId, now)` (`modules/services/.../compose/AwsBacking.scala`),
which passes no `consistentWith`, so `LiveGraphRun.open` checks only `DYNAMODB#<prefix>` and never
compares Neptune's `ACTIVE` with it. With the flag, the activation itself is the only check that
the Neptune graph holds the activated run.

**Output.** On success the command prints one `ACTIVE <store>: <run>
(activated|replaced <old>|unchanged)` line per store. It then prints `verified: manifest <uri>
sha256 <hex> policy <version> windows <labels>` and the verifier counters, which are the
provenance of the check. A store error that is not a validation or missing-resource error
(throttling, server, authorization) is `FAILED: <code>` (exit 1).

**Residual race.** Two separate reads decide the switch: the `ACTIVE` read behind
`OTHER_RUN_ACTIVE`, and the version that `ArtifactRegistry.activate` conditions its write on. If
another activation happened between them, the command would switch away from that run without it
being named. Activation is a single human operator's step, so this is not guarded further.

**Testing.** Tested only on the fakes (`GraphRunActivationSuite`, `StorageLoadMainSuite`) and on
the local Phase 6 e301 artifacts with in-memory tables (`LocalPhase6ParquetSuite`, §15.2). Never
tested against AWS.

### 4.6 ResearcherMetricCache (justified)

Justified by §3.5 (bounded per-window metric lookup without a graph traversal or a running
cluster). Source: the `DYNAMODB` load manifest, `ResearcherMetricsV2` Parquet of every window
(e301: 40 files, 5,483 rows, 2,458,317 bytes `[P6]`).

- `pk`: `researcherId`.
- `sk`: `<graphRunId>#<windowLabel>`.

Deviation from the SPARK.md §8k proposal (`researcherId` plus `windowLabel`): the graph run is
prefixed to the sort key so that loading run B never overwrites run A's items while A is active;
the runtime reads `ACTIVE` (§4.5) and then uses the key. The proposal's lookup (researcher,
window) is still one `GetItem`.

Attributes: `record` (core `ResearcherMetricsV2` JSON, schema version 2), `windowLabel` (S),
`windowStartYear`, `windowEndYear` (N), `graphRunId` (S), `contentSha256`, `provenanceIds` (the
record's provenance `sourceRecordIds`).

Access patterns:

- Metrics of a researcher in a window: `GetItem (researcherId, run#window)`.
- Metrics of a researcher in every window: `Query pk = :r AND begins_with(sk, :run#)` (at most the
  number of windows).
- Load: `putIdempotent` per item, bounded concurrency (default 4 threads).

`BatchWriteItem` (up to 25 put or delete operations and 16 MB per call; not atomic; throttled
operations return in `UnprocessedItems`; the whole request is rejected for two operations on the
same item `[V7]`) is faster but cannot carry conditions `[V7]`, so it cannot detect a conflicting
item; it is not used. Top-N questions ("most coauthors in a window") are answered from the
Parquet / Spark outputs or rag, not by a scan or an index here; if the runtime needs them later, a
GSI is a reviewed design change. Phase 9 (S9-1) implements them as exact rankings over the
window's Parquet table (unfiltered) or over the Neptune-eligible set with one `GetItem` per
candidate (filtered); no index was added (§17.2, §17.7).

### 4.7 Errors

Classification follows the DynamoDB error documentation `[V7]`:

- Retried (§7): `ProvisionedThroughputExceededException`, `ThrottlingException`,
  `RequestLimitExceeded`, `LimitExceededException`, `ReplicatedWriteConflictException`, `InternalServerError` (500), `ServiceUnavailable` (503),
  and client timeouts. The documented guidance is backoff from about 50 ms (50, 100, 200 ms, …)
  and stopping after about one minute `[V7]`: the DynamoDB policy uses `baseDelay` 50 ms and a
  total bound of 60 s by default.
- Not retried, permanent (review R-P7 n3): `ItemCollectionSizeLimitExceededException`, class
  `SIZE_LIMIT`. It means an item collection passed 10 GB, which only a table with a local secondary
  index can reach; the §4 tables have none, so a retry would hit the same limit.
- Not retried, typed outcome: `ConditionalCheckFailedException` (§4).
- Not retried, fail fast: `ValidationException`, `AccessDeniedException`,
  `ResourceNotFoundException`, `ResourceInUseException`, signature errors `[V7]`.
- `UnrecognizedClientException` is listed as retryable but means bad credentials `[V7]`; the
  design fails fast on it (a retry cannot fix credentials) and reports it.
- `TransactionConflictException` (only if transactions are added later): not in the list read
  `[U]`; it would get at most 3 attempts in all, the first included.
- Items rejected by size or validation go to the rejected-record report.

## 5. S3 Vectors

Phase 7 implements the abstractions, validation, batching, retries, fakes and fixture tests.
Embedding generation and index population are Phase 8 (P7-0). No vector of real data is written
in Phase 7. Phase 8 changes to the §5.2 schemas and metadata, ingestion and retrieval: §16.

### 5.1 Limits (every one a validated configuration value)

**Index mode.** A vector bucket created on or after 2026-09-30 has the default index mode
ENHANCED, and indexes in it cannot use CLASSIC; earlier buckets default to CLASSIC `[V9]`. Any
bucket Terraform creates now is ENHANCED. The design nevertheless fits every **CLASSIC** limit, so
it holds in either mode and in any older bucket; it uses no ENHANCED-only feature (`$startsWith`).

- Vector dimension: 1 to 4,096; fixed per index at creation; set by Phase 8's model `[V9]`.
- Distance metric: `cosine` or `euclidean`; fixed per index at creation `[V9]`.
- Vector data type: `float32` only `[V9]`.
- Total metadata per vector: 40 KB CLASSIC, 100 KB ENHANCED `[V9]`. Design budget: 40,960 bytes.
- Filterable metadata per vector: 2 KB CLASSIC, 40 KB ENHANCED `[V9]`. Design budget: 2,048
  bytes.
- A filterable string value (each list element): up to 2 KB `[V9]`. Design: at most 512
  characters per value (§5.3), far below.
- Metadata keys per vector: up to 50 `[V9]`. Key names: up to 63 characters `[V9]`.
- Non-filterable metadata keys per index: up to 10, declared at index creation `[V9]`. Design: 6
  (7 for `paper-abstract-v1`, §5.2). **Phase 8: 7 (8), §16.6.**
- Immutable after creation: index name, dimension, distance metric, non-filterable keys `[V9]`.
  A change to any of them is a new index (`-v2`).
- Index name: 3 to 63 characters, lower-case letters, digits, `-` and `.`, starting and ending
  with a letter or digit `[V9]`; the five names in §5.2 are valid.
- Vector key length: **not stated** on the pages read `[U]`. Keys are 68-character `ss1:` IDs;
  the validator requires a valid `ss1:` ID, and a configured maximum (default 1,024) is checked.
  **Phase 8: `ss1:` or `ch1:` chunk keys, §16.2.**
- `PutVectors`: 1 to 500 vectors per call, request payload up to 20 MiB `[V9]`.
- Write rate per index: up to 1,000 Put/Delete requests and 2,500 vectors per second `[V9]`. The
  loader is throttle-driven (429 backoff) and never assumes the rate is available.
- `QueryVectors`: `topK` at least 1 and up to 10,000, with up to 100 results per page `[V9]`.
  Design: `topK` 1..100, so one page always holds the whole result.
- Filter operators: `$eq`, `$ne` (string, number, boolean), `$gt`, `$gte`, `$lt`, `$lte`
  (number), `$in`, `$nin`, `$exists`, `$and`, `$or`; `$startsWith` is ENHANCED only `[V9]` and
  not used.
- Metadata value types: string, number, boolean, list `[V9]`. Metadata is filterable unless
  declared non-filterable at index creation `[V9]`.
- Indexes per bucket: up to 10,000; vectors per index: up to 2 billion `[V9]`. Far above
  ScholarChain's needs.

### 5.2 Vector bucket and the five indexes

One vector bucket (name from Terraform). Vector key = the `SemanticSummary.summaryId` (`ss1:…`, 68
characters), which does not depend on the run (SPARK.md §8j). Source: the `S3_VECTORS` manifest
(e301 `[P6]`: researcher 2,105, community 186, topic 415, path 50, work 4, plus 1 text copy).
**Phase 8 supersedes the subjects, keys and metadata of this section where they differ: chunk
keys `ch1:`, the corpus from rag (§16.2), `INSTITUTION` in `topic-institution-summary-v1`, and the
metadata of §16.6.**

**Who creates the bucket and indexes (ruling O9).** Terraform creates the vector bucket and the
five indexes (infra-engineer; README :3249-3250 links the `s3vectors_vector_bucket` and
`s3vectors_index` resources), and the human applies it. Each index's immutable settings come from
its `IndexSpec` (name, dimension, distance metric, data type `float32`, non-filterable keys;
§5.1), which is the single source infra-engineer copies into Terraform. The `VectorStore` port
still has `createIndex(spec)` and `describeIndex(name)` (README :1392):

- `createIndex`: implemented by `FakeVectorStore` and by `S3VectorsStore`; called only by tests,
  and only against the fake. The adapter's request building is tested locally without sending;
  no test, loader or CLI subcommand creates an index in AWS (resources come only from Terraform).
- `describeIndex`: returns the live index's dimension, metric, data type and non-filterable keys
  (or `INDEX_NOT_FOUND`). Before any write to an index, `VectorLoader` compares it with the
  index's `IndexSpec` and refuses the whole index on any difference (`INDEX_SPEC_MISMATCH`, each
  differing field in the report); nothing is written. The S3 Vectors operation behind it
  (expected `GetIndex`) and its IAM action (expected `s3vectors:GetIndex`) are not in the
  verification file `[U]` (§14); `S3VectorsIT` calls it on the pre-created test index.

- `researcher-profile-v1`: `SemanticSummary` subject `RESEARCHER` (headline window). Gap: none for
  Phase 6 scope.
- `collaboration-community-v1`: subject `COMMUNITY` (communities with at least 5 members).
  **Gap: dominant topic** (README :2304 filter field). Phase 6 gives a community its size, top 5
  members and cross-community edges (SPARK.md §8j), and no topic; a dominant topic would be a new
  aggregate (which member works count, how topics are weighted, the tie-break) that storage does
  not invent. It needs a defined rule from spark-engineer (job 10) or rag (Phase 8), with its
  evidence; until then the index has no topic filter.
- `paper-abstract-v1`: subject `WORK` (only the works attaining M_r of the top 5 researchers: 4 in
  e301). **Gap**: Phase 6 makes no abstract or per-paper summary; abstracts (core `AbstractRefs`)
  are Phase 8 / rag scope. **Venue** (README :2305 filter field): the work summary carries no
  venue (SPARK.md §8j), but the graph has it: the work's `PUBLISHED_IN` edge in
  `edges/type=published-in/window=all/` (SPARK.md §5.2: at most one per work, the venue of the
  work's smallest member). The loader adds `venueId` from that edge (omitted when the work has
  none; 147 edges for 542 works in e301 `[P6]`) and records the edge's `ge1:` in `venueEdgeId`,
  so the value is traceable. If that table is not in the run's `S3` load manifest, `venueId` is
  omitted and the load report counts it.
- `collaboration-path-v1`: subject `PATH` (every `FOUND` benchmark path, every window). Gap: none.
- `topic-institution-summary-v1`: subject `TOPIC`. **Gap**: no institution summaries in Phase 6.

Metadata per index. Filterable keys stay small and typed; everything long is non-filterable or in
S3. Format: key (type; filterable; indexes).

- `documentType` (string; yes; all: `researcher-profile`, `collaboration-community`,
  `paper-abstract`, `collaboration-path`, `topic-summary`; Phase 8 adds `institution-summary`,
  §16.6).
- `subjectId` (string; yes; all: the summary's `subjectId`).
- `researcherId` (string; yes; researcher, equal to the subject).
- `communityId` (string; yes; researcher, from `metricsUsed` when present; community, equal to the
  subject).
- `startResearcherId`, `endResearcherId` (string; yes; path).
- `pathLength` (number; yes; path).
- `workId` (string; yes; paper). `year` (number; yes; paper).
- `venueId` (string; yes; paper, when the work has a `PUBLISHED_IN` edge; else omitted).
- `topicIds` (list of string, at most 5; yes; researcher, paper, topic).
- `institutionIds` (list of string, at most 3; yes; researcher, when present in the record; else
  omitted).
- `source` (string; yes; paper: source type wire value).
- `windowLabel` (string; yes; all).
- `windowStartYear`, `windowEndYear` (number; yes; all; parsed with core `TimeWindow.parse`).
- `runId` (string; yes; all: the graph run).
- `textS3Uri` (string; no; all).
- `textHash` (string `sha256:<hex>`; no; all). Core `IdEncoding.textHash` returns the bare
  lowercase hex; storage adds the `sha256:` prefix (and strips it before comparing).
- `venueEdgeId` (string, the `PUBLISHED_IN` `ge1:` behind `venueId`; no; paper, when present).
- `evidenceRef` (string, S3 URI of the summary document holding `evidenceIds`; no; all).
- `evidenceCount` (number; no; all).
- `embeddingModel` (string; no; all). **Phase 8: filterable, §16.6.**
- `templateVersion` (string; no; all).

Non-filterable keys per index: 6, and 7 for `paper-abstract-v1` (`venueEdgeId`) (at most 10
`[V9]`). **Phase 8: 7 and 8, with new keys `chunkCount`, `ingestRunId` and filterable
`sourceDatasets`, `parentSummaryId`, `ordinal`; worst case recomputed in §16.6.** Filterable size check: the largest
researcher vector holds about 15 filterable values; with 68-character IDs and 5 topic IDs its
filterable part is well under the 2,048-byte CLASSIC budget (the validator measures it, §5.3).
`evidenceIds` is **not** metadata (SPARK.md §8l: dozens of about 70-character IDs would exceed the
CLASSIC filterable budget); it stays in the Parquet record and the summary document.

Example (README :2309-2324 adapted; values illustrative; `<doc>` is
`semantic-context/type=summary-doc/window=w1985-2026/run=run-<uuid>/<ss1 hex>.json`):

```json
{
  "documentType": "researcher-profile",
  "subjectId": "sr1:<64 hex>",
  "researcherId": "sr1:<64 hex>",
  "communityId": "r1:orcid:0000-0002-1825-0097",
  "topicIds": ["tp1:openalex:T123"],
  "windowLabel": "w1985-2026",
  "windowStartYear": 1985,
  "windowEndYear": 2026,
  "runId": "run1:<uuid>",
  "textS3Uri": "s3://<store-bucket>/scholarchain/<doc>",
  "textHash": "sha256:<64 hex>",
  "evidenceRef": "s3://<same object as textS3Uri>",
  "evidenceCount": 23,
  "embeddingModel": "<model id and version, Phase 8>",
  "templateVersion": "p6-summary-v1"
}
```

### 5.3 Validation and rejected vectors

(**Phase 8:** keys may also be `ch1:`, and the required keys are the longer §16.6 list.) Before any
write, each vector is checked: key is a valid `ss1:` ID; dimension equals the index's
configured dimension; every value finite; required keys present (`documentType`, `subjectId`,
`windowLabel`, `windowStartYear`, `windowEndYear`, `runId`, `textS3Uri`, `textHash`,
`embeddingModel`); types as declared; filterable metadata serialized size at most the configured
budget (default 2,048 bytes, the CLASSIC limit `[V9]`) and total at most the total budget (default
40,960 bytes, the CLASSIC limit `[V9]`); key count at most 50 `[V9]`; key names at most 63
characters `[V9]`; no metadata value longer than 512 characters (long text never in metadata, gate
item 1); `textHash` equals the hash of the S3 document's text. The budgets are configuration with
the ENHANCED limits as the allowed maximum; raising them above the CLASSIC values is refused unless
the index mode is configured as `ENHANCED`.

Rejected-vector record (one JSON line each in `rejected-records.jsonl`, storage-local
`RejectedRecord`, canonical JSON via `Json.canonicalLine`; shown wrapped here):

```json
{"target":"S3_VECTORS","index":"researcher-profile-v1","recordId":"ss1:<hex>",
 "reason":"FILTERABLE_METADATA_TOO_LARGE","detail":"2311 bytes > 2048",
 "sourcePath":"s3a://…/part-00003-….parquet","sourceSha256":"<hex>",
 "graphRunId":"run1:…","loadRunId":"run1:…"}
```

Reason codes: `MISSING_REQUIRED_METADATA`, `MALFORMED_METADATA`, `FILTERABLE_METADATA_TOO_LARGE`,
`METADATA_TOO_LARGE`, `TOO_MANY_METADATA_KEYS`, `METADATA_KEY_TOO_LONG`, `METADATA_VALUE_TOO_LONG`,
`INVALID_VECTOR_KEY`, `DIMENSION_MISMATCH`, `NON_FINITE_VALUE`, `TEXT_HASH_MISMATCH`,
`DUPLICATE_KEY_CONFLICT`, `SERVICE_REJECTED` (a non-retryable 4xx with its error code),
`RETRIES_EXHAUSTED`.

### 5.4 Where long text goes

`VectorLoader` writes one summary document per `ss1:` with `putIfAbsent` (§2.4) to
`{root}/semantic-context/type=summary-doc/window=<w>/run=run-<uuid>/<ss1 hex>.json`: the core
`SemanticSummary` canonical JSON (full `text`, `evidenceIds`, `metricsUsed`, provenance). When the
record has `textRef` (text over 2,000 code points), the loader reads that object and checks it
equals `text` before writing. The metadata keeps only `textS3Uri`, `textHash` and `evidenceRef`.
**Phase 8:** the `run=` segment is the record's `provenance.runId` (graph run or corpus run), chunk
documents use `type=chunk-doc`, and a document is written only after the unchanged check (§16.3,
§16.5).

### 5.5 Batches, retries, duplicate keys

- Batch size: configuration, default 100, allowed 1-500 (the `PutVectors` limit `[V9]`); a batch
  is also cut before its serialized request would pass 20 MiB `[V9]` (never reached at 100
  vectors). Batches are formed in `ss1:` byte-wise order (deterministic).
- **Duplicate keys in a run.** What `PutVectors` does with duplicate keys in one request is not
  stated `[U]`, so the loader prevents them itself: before batching it keeps a map key →
  `contentSha256` for the whole run. Same key and same content (repeat in input): counted
  `duplicateSkipped`, written once. Same key, different content: both rejected
  `DUPLICATE_KEY_CONFLICT`, neither written. No batch ever holds a key twice.
- **Index checks and occupancy before the first write.** `describeIndex` must match the
  `IndexSpec` (§5.2, `INDEX_SPEC_MISMATCH`), and the loader then claims the index's occupant
  (`OCCUPANT#<indexName>`, §4.5) with the same state machine as the Neptune graph, before the
  first `PutVectors`. Another graph run as occupant, in any state: `INDEX_HOLDS_OTHER_RUN`; this
  run `LOADING` elsewhere: `OCCUPANT_BUSY`. Each index is claimed separately. After the claim and
  before the first `PutVectors`, the invocation is appended to the `RUN#` entry's `loadRunIds`
  (§4.5, R-D7-2 MINOR-1). **Before each `PutVectors` batch** a strongly consistent `GetItem` of
  the index occupant confirms `state = LOADING AND loadRunId = :me`, else the index stops with
  `OCCUPANT_LOST` and nothing more is written (R-D7-2 MINOR-2, §4.5).
- **Existing key in the index.** What `PutVectors` does with a key that already exists (overwrite
  or error) is not stated `[U]`. The design does not depend on it across runs: the occupant
  (§4.5) refuses a different graph run in an index that another run occupies, even a failed one
  (a new run goes to a new index or a fresh bucket, which the human creates through Terraform).
  Within the same run, a reload re-puts identical vectors; the design assumes put semantics
  (identical end state), `FakeVectorStore` implements that assumption, and `S3VectorsIT` (§9)
  puts the same 20 vectors twice and checks it before any Phase 8 load. If the service rejects
  existing keys instead, the loader switches to "skip keys already present" (a `GetVectors`
  check) and this section is amended. **Phase 8:** the ingest runner always runs that
  `GetVectors` check before embedding (skip unchanged, §16.5), so it re-puts no existing key.
- Retry: throttling (429 `TooManyRequestsException`), 503 `ServiceUnavailableException`, 500
  `InternalServerException` and 408 `RequestTimeoutException` and client timeouts → retry the
  whole batch within §7 bounds; on exhaustion every vector of the batch is rejected
  `RETRIES_EXHAUSTED` and the run is `FAILED`. Not retried: `ValidationException` (400),
  `AccessDeniedException` (403), `NotFoundException` (404), `ServiceQuotaExceededException`
  (402), KMS errors (400). The error names and codes are `[V9]`; the page lists them without
  saying which are retryable, so the split is the design's (by HTTP class).
- Partial batch success is not assumed: a failed call is treated as nothing written, and the
  retry rewrites the whole batch. That is safe only under the put-semantics assumption above
  (`[U]`, checked by `S3VectorsIT`).

### 5.6 Query abstraction

`VectorStore.query(index, vector, topK, filter)` with `topK` validated in 1..100 (within the
documented 10,000 and one 100-result page `[V9]`), the query vector's dimension checked against the
index's (the service requires equality `[V9]`), and the filter built by a typed builder
(`Filter.eq("researcherId", …)`, `Filter.range("windowStartYear", …)`) that only emits keys
declared filterable for the index and only CLASSIC operators. Results return keys, distances and
metadata; the runtime then reads text and evidence from S3 (exact metrics never come from vector
similarity). IAM (infra-engineer): a query with a filter or `returnMetadata` also needs
`s3vectors:GetVectors` `[V9]`, so the runtime role gets `s3vectors:QueryVectors` and
`s3vectors:GetVectors` on the five indexes; the loader role gets `s3vectors:PutVectors`,
`GetVectors` (for the fallback in §5.5) and the read action behind `describeIndex` (expected
`s3vectors:GetIndex` `[U]`); no role gets create or delete actions.

## 6. OpenSearch: excluded

Not implemented in Phase 7 (O6). README :2328-2349 makes it optional and justified only by hybrid
BM25 plus vector retrieval, faceted search, a measured hot tier, or aggregations S3 Vectors does
not provide; none is implemented or measured. A cluster or a Serverless collection bills
continuously (minimum capacity per hour `[U]`, not looked up), which conflicts with the $25 total
ceiling and the rule that no OpenSearch resource is created without separate approval (B-25). S3
and S3 Vectors stay the only semantic store, so there is no second source of truth to synchronize.
If a later phase measures a need, the README's eight documentation items (promoted records,
eviction, synchronization source, rebuild, consistency, routing, measured latency and quality,
incremental cost) are the entry criteria.

## 7. Retry and failure policy

One policy for every adapter (SDK retries off): attempts at most `maxAttempts` (default 5), delay
before attempt n = random in [0, min(`maxDelay`, `baseDelay` × 2^(n-1))] (full jitter),
`baseDelay` default 100 ms (allowed 10 ms-5 s; DynamoDB default 50 ms, §4.7), `maxDelay` default
20 s (allowed 1-60 s), plus a total wall-clock bound per operation (default 120 s; DynamoDB 60 s,
§4.7). `Sleeper` and the random source are injected. Error classes (examples; retry; bounds):

- **Throttling.** S3 503 `SlowDown` `[U]`; DynamoDB `ProvisionedThroughputExceededException`,
  `ThrottlingException`, `RequestLimitExceeded` `[V7]`; S3 Vectors 429 `TooManyRequestsException`
  `[V9]`; Neptune HTTP 429 (exception name not in the pages read `[U]`). Retried; policy above.
- **Server error.** HTTP 500, 502, 503, 504; DynamoDB `InternalServerError`,
  `ServiceUnavailable` `[V7]`; S3 Vectors `InternalServerException`,
  `ServiceUnavailableException` `[V9]`. Retried; policy above. A 500 on a DynamoDB write is
  ambiguous and handled by the condition or a read-back (§4).
- **Timeout / connection.** `ApiCallAttemptTimeoutException`, `SdkClientException` caused by an
  I/O error, S3 Vectors 408 `RequestTimeoutException` `[V9]`. Retried; policy above. Exceptions:
  Neptune query bounds (§3.6) are not retried, and a `StartLoaderJob` timeout or server error is
  reconciled before any resubmission (below).
- **Conditional write raced by a delete.** S3 409 on a conditional `PutObject` `[V8]`; DynamoDB
  `TransactionConflictException` `[U]` (transactions not used now). At most 3 attempts in all,
  the first included (the same bound as §2.4).
- **Partial batch.** DynamoDB `UnprocessedItems` `[V7]` (`BatchWriteItem` not used now). Retry the
  unprocessed part only; policy above.
- **Neptune load conflict or transient read error.** `LOAD_COMMITTED_W_WRITE_CONFLICTS`,
  `LOAD_DATA_DEADLOCK`, `LOAD_S3_READ_ERROR` (§3.2). The status values are `[V2]`; that the last
  two are transient is `[U]` (§14), the first is described as likely to succeed on resume `[V2]`.
  Resubmit the same file; at most 3 submissions in all.
- **Neptune load request with an ambiguous outcome.** `StartLoaderJob` ending in a client
  timeout, a connection error or HTTP 5xx: never resubmitted blindly. Reconcile first (§3.1:
  `ListLoaderJobs`, then the status of untracked recent loads of the same source); adopt a match,
  resubmit only when there is none (counted in the 3 submissions), `AMBIGUOUS_LOAD` otherwise.
- **Neptune load running.** `LOAD_IN_QUEUE`, `LOAD_IN_PROGRESS`, `LOAD_NOT_STARTED` `[V2]`. Poll;
  5-60 s interval, 30 minutes per load.
- **Conditional-check failure.** DynamoDB `ConditionalCheckFailedException` `[V7]`; S3 412
  Precondition Failed `[V8]`. **Not retried**: typed outcome (`Unchanged`,
  `AlreadyPresentSameContent` or `Conflict`).
- **Validation.** `ValidationException`, HTTP 400, our own validation, Neptune
  `LOAD_FAILED_INVALID_REQUEST` `[V2]`, Neptune query bounds `[V4]`. **Not retried**: rejected
  record or typed outcome.
- **Authorization.** `AccessDeniedException`, HTTP 403, `LOAD_S3_ACCESS_DENIED_ERROR` `[V2]`,
  DynamoDB `UnrecognizedClientException` and signature errors `[V7]`, expired credentials. **Not
  retried**: fail fast, report.
- **Missing resource.** `ResourceNotFoundException` `[V7]`, `NoSuchBucket`, S3 Vectors
  `NotFoundException` `[V9]`. **Not retried.**
- **Quota.** S3 Vectors 402 `ServiceQuotaExceededException` `[V9]`. **Not retried**: fail, report
  for the human.
- **Size limit.** DynamoDB item over 400 KB or key over its limit `[V7]`, vector metadata over
  budget `[V9]`, object key over 1,024 bytes `[V8]`. **Not retried**: rejected record or S3
  pointer.

### 7.1 Service error codes in load reports (repair-03)

Report issue codes and rejected-record reasons must be upper snake (`Codes.isCode`); a report with
any other code is `REPORT_INVALID` and is not written. AWS adapters copy the service's own code into
`StoreError.code` (`AwsErrors.fromThrowable`), so `load/IssueCodes.scala` maps it at every point
where a store error becomes a `LoadStop`, `LoadError`, issue or rejected-record reason:

| `StoreError.code` | Report code | Detail |
|---|---|---|
| already upper snake (a storage reason code such as `INDEX_NOT_FOUND`, `RETRIES_EXHAUSTED`, `THROTTLED`, or `HTTP_403`) | kept unchanged | `<CLASS>: <message>` (as before) |
| anything else (for example `AccessDeniedException`, `ThrottlingException`, `ProvisionedThroughputExceededException`, `NoSuchBucket`) | `STORE_` + the error class wire name (§7): `STORE_AUTHORIZATION`, `STORE_THROTTLING`, `STORE_SERVER_ERROR`, `STORE_TIMEOUT`, `STORE_MISSING_RESOURCE`, `STORE_QUOTA`, `STORE_SIZE_LIMIT`, `STORE_VALIDATION`, `STORE_CONDITIONAL_CHECK_FAILED`, ... | the same, plus `; serviceCode=<original code>` |

- A retryable error that exhausts the retry bound is `RETRIES_EXHAUSTED` (or
  `TOTAL_BOUND_REACHED`) from the retry layer; its message already names the original code
  (`ThrottlingException after 5 attempt(s): ...`), and the report keeps it.
- Vector batch failures keep their reasons (`SERVICE_REJECTED`, `RETRIES_EXHAUSTED`); the record
  detail is `<mapped code>: <message>; serviceCode=<original>`.
- Cleanup-path causes (`OCCUPANT_NOT_RELEASED`, `RUN_OUTCOME_NOT_RECORDED`) name the mapped code
  and the `serviceCode`.
- Safety net: any other non-code that reaches an issue or a rejected record becomes
  `STORE_UNMAPPED_CODE` with `; originalCode=<code>` in the detail.
- Kept codes are reduced to `[A-Za-z0-9._:-]` and at most 128 characters. Since S8-1 (R-P7-2
  NIT-1) the same reduction applies wherever a service code enters `StoreError.message`
  (`AwsErrors.fromThrowable`, `S3VectorsStore.describeIndex`, `Retrier.toStoreError`); the raw
  code stays only in `StoreError.code`, which reports map (above). Service codes and the adapter
  messages carry no credentials or record text (§4.7).
- The ledger step `lastError` attribute holds the mapped code.
- Tests: `IssueCodesSuite`; the `repair-03` cases in `NeptuneLoaderSuite`,
  `MetricCacheLoaderSuite`, `VectorLoaderSuite` and `S3ManifestVerifierSuite` inject
  `AccessDeniedException`, `ThrottlingException`, `ProvisionedThroughputExceededException` and
  `NoSuchBucket` (built from SDK exceptions and mapped by `AwsErrors.fromThrowable`) and check that
  the report is valid, written, and keeps the original code.

## 8. Dependencies (build-engineer adds; versions in the ledger)

All AWS modules at **2.46.8**, the SDK core already on the build through `anthropic-java-bedrock`
(O2). A ledger entry `awsSdkV2 = "2.46.8"` in `project/Versions.scala` is proposed so every module
uses one value. The four service artifacts exist on Maven Central at 2.46.8 (dated 2026-06-10);
the newest listed for `s3vectors` and `neptunedata` is 2.59.7 (2026-11-21) `[Maven]`. Moving to a
newer SDK is a dependency-updater change, not part of this design.

- `software.amazon.awssdk:s3:2.46.8` `[Maven]`: ordinary S3 adapter.
- `software.amazon.awssdk:dynamodb:2.46.8` `[Maven]`: DynamoDB adapter (low-level client; no
  enhanced client).
- `software.amazon.awssdk:s3vectors:2.46.8` `[Maven]`: S3 Vectors adapter.
- `software.amazon.awssdk:neptunedata:2.46.8` `[Maven]`: Neptune loader and openCypher query
  client (SigV4).
- `software.amazon.awssdk:apache-client:2.46.8`: the one synchronous HTTP client;
  `netty-nio-client` may be excluded (no async clients). Presence at 2.46.8 not checked `[U]`
  (build-engineer's resolution confirms it).
- `software.amazon.awssdk:sso:2.46.8`, `ssooidc:2.46.8`: only if the approved profile is an IAM
  Identity Center profile (the human's profile type is not known here `[U]`).
- `software.amazon.awssdk:sts:2.46.8`: only if the approved profile assumes a role.
- `org.apache.parquet:parquet-hadoop:1.16.0` `[Maven]` (newest 1.18.2): reading Phase 6 Parquet
  (`ResearcherMetricsV2`, `SemanticSummary`, author-mention and `RESOLVES_TO` tables) with the
  example `Group` API; Spark 4.1.3's parquet-mr version (O2), which SPARK.md §8k names as a
  reader that works.
- Hadoop classes for parquet-mr: **preferred** `org.apache.hadoop:hadoop-client-api:3.4.2` and
  `org.apache.hadoop:hadoop-client-runtime:3.4.2`, already in the build (`build.sbt`
  `hadoopClientApi`, `hadoopClientRuntime`; ledger `Versions.hadoop = "3.4.2"`).
- **Scope (ruling O9): `Optional`** for parquet-hadoop, its codec libraries and the Hadoop client
  jars in `storage` (not Compile, unlike the `Provided` scope in `hadoop`; no new sbt module, which
  would amend the CLAUDE.md module table). They are on `storage`'s own compile, test and runtime
  classpaths, but are not passed to `rag`, `services` or their assemblies. The loader CLI runs
  from `storage`'s own classpath or a `storage` assembly. The code that needs them is isolated in
  `scholarchain.storage.parquet`, referenced only by `scholarchain.storage.cli` (§1); `load`,
  `repo`, `ports` and `testkit`, which `rag` and `services` use, never reference it, so those
  modules cannot hit a missing class. build-engineer implements this and verifies that `storage`
  compiles and tests with the jars and that the `services` (and `rag`) classpath and assembly do
  not contain them.

Which Hadoop classes parquet-mr needs (from the author's knowledge of parquet-mr `[U]`;
build-engineer verifies by compiling and by a local read test of a Phase 6 fixture file):
`org.apache.hadoop.conf.Configuration` (reader configuration), `org.apache.hadoop.fs.Path`,
`FileSystem`, `FSDataInputStream` (behind `HadoopInputFile`; the local file system only, files are
downloaded to a local temp file first, so no `hadoop-aws`), and `org.apache.hadoop.io.compress`
(`CompressionCodec`, `CodecPool`) for page decompression. These are public Hadoop API classes,
which `hadoop-client-api` exports under their own package names, with the third-party
dependencies relocated into `hadoop-client-runtime`. parquet-hadoop also needs its codec libraries
(for example `snappy-java` for Snappy pages; which codec Phase 6 wrote is in the file footers and is
to be checked). **Alternative** if the shaded pair does not link:
`org.apache.hadoop:hadoop-common:3.4.2` with heavy transitive exclusions decided by build-engineer.

- Test: existing `munit`; fakes need nothing else.

Parquet alternatives considered: (1) a JSON Lines export of the three tables from Spark (changes
the Phase 6 export, spark-engineer, re-run on EMR: cost); (2) pyarrow or DuckDB (SPARK.md §8k:
pyarrow could not read these files; DuckDB untested); (3) a Spark job on EMR that converts (cost,
B-25). Recommended: parquet-mr. The weight of the Hadoop client jars stays in `storage` and its
loader CLI (`Optional` scope, above). Test isolation needs no change: `commonSettings` already
sets `Test / envVars ++= awsIsolationEnv` (`build.sbt` :150-155) and `storage` uses
`commonSettings` (`build.sbt` :291).

## 9. Test plan

All local tests use the `testkit` fakes and hand-checkable fixtures with literal expected values.
Every rejection reason, counter and failure path has a test that triggers it. README :1410-1418
tests and their suites (module-local, `modules/storage/src/test`):

- **Serialization and deserialization**: `S3UriSuite` (s3a/s3 round trip, every rejection, key
  length 1,024 and 1,025 bytes); `ItemCodecSuite` (each table's item ↔ core record,
  `contentSha256`); `VectorMetadataCodecSuite`; `LoaderRequestJsonSuite` (Neptune request exact
  JSON, `region` not `s3BucketRegion` in the HTTP form); `CypherParametersSuite` (the
  JSON-encoded `parameters` string, literal expected bytes; every query text has a literal
  `LIMIT`); `LoadReportCodecSuite`, `RejectedRecordCodecSuite`; `ManifestReaderSuite` (core
  `LoadManifest` fixtures incl. an e301-shaped one with literal paths).
- **Idempotent reload**: `PutIfAbsentSuite` (created / same content / conflict / 409 retry);
  `MetricCacheLoaderSuite` (two loads: counters `created=N`, then `unchanged=N`; fake state
  equal; an injected ambiguous 500 counted in `ambiguousRetries`); `VectorLoaderSuite` (reload
  equal state; other run refused `INDEX_HOLDS_OTHER_RUN`, including when the other run's
  occupant is `FAILED`; `INDEX_SPEC_MISMATCH` for each `IndexSpec` field (dimension, metric, data
  type, non-filterable keys) and `INDEX_NOT_FOUND`, nothing written; `venueId` and `venueEdgeId`
  from a `PUBLISHED_IN` fixture, omitted for a work without one; **`OCCUPANT_LOST`**: the
  occupant is abandoned and re-claimed by another invocation between two batches, so the next
  `PutVectors` is not sent and the holder's final transition fails, R-D7-2 MINOR-2);
  `NeptuneLoaderSuite` (fake
  graph with `~id` upsert; same run twice equal; other run refused `GRAPH_HOLDS_OTHER_RUN`, also
  after that run `FAILED`, with no load request sent; partial failure then same-run retry
  (`FAILED` → `LOADING`); `SOURCE_PREFIX_NOT_UNIQUE`; ambiguous `StartLoaderJob`: one untracked
  match adopted and not resubmitted, no match resubmitted, two matches `AMBIGUOUS_LOAD`, no
  source URI readable `AMBIGUOUS_LOAD`; success check: per-label counts equal, one count off
  `ELEMENT_COUNT_MISMATCH`, `totalRecords` different from the row count only a
  `TOTAL_RECORDS_MISMATCH` warning; **crash after submit** (R-D7-2 MINOR-1): an invocation
  claims, appends itself to `loadRunIds`, submits two loads and stops before step 5, the human
  runs `abandon-load`, and the next same-run invocation finds both loads recorded, adopts or
  skips them instead of reporting `AMBIGUOUS_LOAD`, and sends no duplicate `StartLoaderJob`;
  **`OCCUPANT_LOST`** (R-D7-2 MINOR-2): the occupant is abandoned and re-claimed between two
  submissions, so the next `StartLoaderJob` is not sent, the target stops with `OCCUPANT_LOST`,
  and the holder's final transition fails its condition); `EntityLinkLoaderSuite`.
- **Loader status handling**: `LoaderStatusSuite`: one case per status value of §3.2, including
  `LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED`, `LOAD_S3_READ_ERROR` resubmission bound, and an
  unknown status.
- **Queries**: `CypherQueriesSuite`: every text constant (Q1-Q5 and the per-label counts) has a
  literal bound and no spliced value; Q3's `ORDER BY` has the full tie-break; `FakeGraph` returns
  the byte-wise smaller of two equal-length paths.
- **Ports**: `VectorStoreContractSuite` (`createIndex` then `describeIndex` round trip on the
  fake; `createIndex` request building for the adapter, not sent); `ParquetIsolationSuite`
  (no class outside `scholarchain.storage.parquet` and `scholarchain.storage.cli` references a
  parquet-mr or Hadoop class, checked over the compiled class files).
- **Missing and malformed metadata**: `VectorValidationSuite`: one case per reason code of §5.3,
  each size budget at the limit and one byte over.
- **Duplicate vector keys**: `VectorDuplicateKeySuite`: same content in one batch, across batches,
  conflicting content; batch never holds a key twice.
- **Neptune coauthor-edge endpoint and evidence validation**: `NeptuneCsvValidatorSuite`: missing
  endpoint, wrong endpoint label, non-canonical pair, missing supporting work, missing
  `AUTHORED`, count above `jointPublicationCount`, short list without ref, ref outside the S3
  manifest, row count and hash mismatch, header mismatch, duplicate `~id`, BOM; plus an
  ID-equality test (gate item 2) that `~id` values are passed through byte for byte.
- **DynamoDB conditional-write behaviour**: `FakeKeyValueTableSuite` (condition semantics of the
  fake, `ReturnValuesOnConditionCheckFailure` with and without the old item in the exception,
  `Query` paging with `LastEvaluatedKey`; expired TTL items still readable until removed, kept
  only for the transient session state service-engineer may define (§4.3; no table uses TTL now,
  R-D7-2 NIT-3)); `PutIdempotentSuite`
  (old item from the exception; exception without it, then the `GetItem` fallback: equal hash
  `Unchanged`, different `Conflict`, item absent `ITEM_VANISHED`); `RunLedgerSuite` (legal and
  illegal transitions, read-back after an ambiguous 500, and **two header-only parts with equal
  bytes and equal SHA-256 in one manifest: two distinct step items, both written, both
  `SUCCEEDED`**); `ArtifactRegistrySuite` (each occupant transition 1-5 of §4.5 and each refusal:
  claim on absent; other run in `LOADING`, `LOADED` and `FAILED` refused; same run `FAILED` →
  `LOADING` and `LOADED` → `LOADING`; same run `LOADING` under another load refused
  `OCCUPANT_BUSY`; two concurrent claims, exactly one wins; `abandon-load` only on the named
  holder; ambiguous 500 on a claim resolved by read-back; activation refused unless the occupant
  is `LOADED`; activation race with version); `EvidenceBundleStoreSuite` (inline at threshold, S3
  pointer at threshold + 1 byte, hash check on read); `ItemSizeSuite` (`ITEM_TOO_LARGE`,
  `KEY_TOO_LONG`); `QuerySessionSuite` (plans and answers carry no `expiresAt`; a write with one
  is refused `TTL_ON_CITED_ITEM`); `QueryPagingSuite` (every paged pattern over three pages;
  bound reached with a `LastEvaluatedKey` gives `RESULT_BOUND_EXCEEDED`).
- **Local fakes or test containers**: fakes only (O1: no Docker). `PortContractSuite` is an
  abstract suite per port; the fake runs it locally, and the AWS adapter runs the same suite under
  `RequiresAws`. Implemented in S7-1 (package `scholarchain.storage.contract`, test sources):
  `ObjectStoreContractSuite`, `KeyValueTableContractSuite`, `GraphContractSuite`,
  `VectorStoreContractSuite`, run on the fakes by `Fake*ContractSuite` (the key-value contract
  twice, with and without the old item, §14 item 21), plus the fake-only suites
  `FakeObjectStoreSuite`, `FakeKeyValueTableSuite`, `FakeGraphSuite`, `FakeVectorStoreSuite`,
  and `StorageSettingsSuite`, `StorageLayoutSuite`, `PortTypesSuite`.
- **Bounded AWS integration tests behind an explicit profile**: below.
- **Retries** (rules): `RetryPolicySuite`: each §7 class, delay bounds with seeded jitter, total
  bound, zero real sleeping.

Local integration suite (O3, test-engineer, `tests/**`): a Phase 6 `GraphRun` fixture run locally,
then every loader into the fakes; checks gate items 1-5.

`RequiresAws` integration tests (tag `munit.Tag("RequiresAws")`, excluded by `sbt check`; enabled
only with `SCHOLARCHAIN_STORAGE_IT_PROFILE` and `SCHOLARCHAIN_STORAGE_IT_CONFIRM=<test run id>`
set and a dedicated integration stack; **never run in Phase 7 without a separate human
approval**). Each uses a unique test run ID in every key, so it touches only its own data. Each
also checks the `[U]` behaviours this design relies on (§14). Costs are estimates (§11).

Aligned with the implementation by S7-4 (ruling O12). The settings come from
`SCHOLARCHAIN_STORAGE_IT_CONFIG` (a storage configuration file of the integration stack), read only
inside a test body, so `sbt check` never reads the environment or builds a client.

- `S3ObjectStoreIT` (`aws/AwsIntegration.scala`): the `ObjectStoreContractSuite` on the real
  adapter: put-if-absent create / repeat / conflict, head, get, digest, listing. Bound 8 objects
  under the test prefix `it/run-<test run uuid>/`, each under 10 bytes; under 1 minute; estimated
  under $0.001. Cleanup: objects under the test prefix, removed by the human (§11).
- `DynamoDbTableIT` (`aws/AwsIntegration.scala`; named `DynamoDbIT` in earlier drafts): the
  `KeyValueTableContractSuite` on the run-ledger table (idempotent put, conflict with and without
  the old item in `ConditionalCheckFailedException`, conditional update and its failure, query
  paged with a small `Limit`), plus one test of two concurrent conditional claims on one
  `ArtifactRegistry` occupant in the artifact-registry table (exactly one wins, §14 item 24).
  Bound: the contract's items (at most 10) in the run-ledger table and one occupant item; under 2
  minutes; estimated under $0.001. Not covered (smaller than the earlier plan): the other four
  tables and the `QuerySession` no-TTL check, which `QuerySessionSuite` covers on the fake.
  Cleanup: items carry the test run ID; table destroy by the human.
- `S3VectorsIT` (`aws/S3VectorsIT.scala`): create-free: uses the test index that Terraform
  pre-creates in the stack's vector bucket, spec `S3VectorsIT.TestIndex`: name
  `scholarchain-it-test-v1`, dimension 8, cosine, float32, non-filterable keys `textHash` and
  `textS3Uri` (infra-engineer copies it). It runs the `VectorStoreContractSuite` on the real
  adapter (describeIndex equals the spec, put and get, the same 3 vectors put twice, a filtered
  query, a wrong-dimension rejection; every key and every query carries the test run prefix), then
  checks `describeIndex` against the spec and a deliberately different spec (a difference is
  found locally, §14 item 26), puts 20 fixture vectors twice and compares the state (put
  semantics of an existing key, §5.5, §14 item 16) and queries top-5 with a filter. Metadata over
  budget is rejected locally (`VectorValidationSuite`). Bound 23 vectors, 3 `PutVectors` of at
  most 20 plus the contract's; under 2 minutes; estimated under $0.01. Cleanup: index destroyed
  with the stack.
- `NeptuneIT`: loads a 10-vertex, 12-edge fixture CSV through the loader, reloads it (checks the
  reload semantics of §3.1 and `totalDuplicates`), records `totalRecords` against the fixture's
  rows and columns per file (§3.2), runs the per-label counts, Q1-Q5 (checks `id()` = `~id`, the
  literal limits, every openCypher feature of §3.6, and Q3's tie-break on two equal-length
  paths), and records the `ListLoaderJobs` response and the status field holding the source URI
  (§3.1). Bound 22 elements; about 60 minutes of cluster time including start; cost in
  §11. Cleanup: cluster destroyed by the human.

## 10. Core contract gaps (for domain-engineer)

1. `DatasetSnapshot` node properties and Neptune header (only the `ds1:` ID exists) — only if the
   human wants the node (§3.10).
2. A per-node `DERIVED_FROM` derivation rule (which `ds1:` each node derives from) — new contract
   rule, human sign-off.
3. `SUPPORTED_BY` semantics (from and to kinds, source evidence) — contract definition.
4. `TextChunk` node properties and `DocumentType` values for summary subjects — Phase 8.
5. Neptune CSV header constants for `AuthorMention` and `RESOLVES_TO` — only if H7-1 picks B, C
   or D.
6. A session ID kind for multi-request conversations — only if service-engineer needs sessions
   beyond one runtime request run (§4.3).

None blocks the Phase 7 implementation of the recommended scope.

## 11. Cost-conscious AWS integration plan (for later human approval, B-25)

Nothing here is approved or to be run in Phase 7. Every figure is an **estimate**. Price basis:
the AWS pricing pages read under O8 `[V10]` showed N. Virginia examples and no Ohio (or other
Region) selector, so the human's Region may differ. Resources are created and destroyed only by
the human through infra-engineer's Terraform. Order: S3, DynamoDB and S3 Vectors first; **every
Neptune step last and separately approved** (it is the only item with a running hourly charge).

1. **S3.** Existing retained bucket, a test prefix; minutes. S3 Standard request and storage
   prices were not visible on the page read `[U]`; for 3 objects under 10 KB the estimate is under
   $0.01. Teardown: the human deletes the test prefix (data deletion is human-only).
2. **DynamoDB.** 6 on-demand tables (integration stack); minutes. On-demand prices: about $0.625
   per million writes and $0.125 per million reads (N. Virginia) come from an extracted summary,
   not the verbatim table `[U]`. For 60 items and a few hundred reads the estimate is under $0.01
   even at ten times those prices. Free tier: 25 GB of storage (the page qualifies it as
   provisioned mode and the Standard table class) `[V10]`; whether it covers these on-demand
   tables is not clear, and a few KB of storage is negligible either way. Teardown: the human runs
   `terraform destroy` for the integration stack.
3. **S3 Vectors.** 1 vector bucket, 1 test index (dimension 8); minutes. Prices `[V10]`: storage
   $0.06 per GB-month; PUT $0.20 per GB with a minimum of 128 KB per PUT; queries $2.50 per
   million; data processed $0.004 per TB (first 100K vectors). Estimate: 2 PUT calls billed at
   128 KB each (0.25 MB: about $0.00005), a few queries (about $0.00001), storage of 20 small
   vectors (negligible): under $0.001. Teardown: destroyed with the stack.
4. **Neptune (last, separately approved).** 1 provisioned `db.t4g.medium` or `db.t3.medium`, IAM
   authentication on; an S3 gateway VPC endpoint for the loader `[V1]`; a client inside the VPC
   (the cluster is VPC-only `[V6]`): a small EC2 instance or a Lambda function. 1 hour, then
   destroyed.
   - **Free trial** `[V10]`: new customers get 750 hours of `db.t3.medium` or `db.t4g.medium`,
     10 million I/O requests, 1 GB of storage and 1 GB of backup storage free for 30 days from the
     first cluster's creation. **Whether this account qualifies is unknown**; the human checks it
     before approval. If it qualifies, the one-hour test's instance, I/O and storage cost about $0.
   - **Without the trial**: the `db.t3.medium`/`db.t4g.medium` hourly price was not visible on the
     page read `[U]`. Bound: below the `db.r5.large` example of $0.348 per hour `[V10]`, so one
     hour costs under $0.35 for the instance. Storage $0.10 per GB-month and I/O $0.20 per million
     requests `[V10]`: negligible for 22 elements. Serverless: the NCU-hour price was not visible
     `[U]`; not proposed.
   - Client instance or Lambda: price not looked up `[U]`; a smallest EC2 instance for one hour is
     estimated at about $0.01.
   - Possible network charges for that client, none looked up `[U]`: a public IPv4 address (if
     the instance has one), a NAT gateway (hourly plus per GB, if the client or Lambda needs
     outbound access from a private subnet), and interface VPC endpoints (hourly per endpoint per
     Availability Zone, for example the SSM endpoints if Session Manager reaches a private
     instance). The S3 gateway endpoint the loader needs is not one of these. infra-engineer's
     plan states which apply; the human checks them with the plan before approval.
   - A cluster left running without the trial: up to about $0.35 per hour, about $8 per day, so a
     forgotten cluster reaches the $25 ceiling in about three days. The stop time is therefore
     part of the approval, and the human checks the console shows no cluster, instance or snapshot
     after `terraform destroy`.

Forecast for all four in one session: under $0.40 without the Neptune trial, about $0.02 with it
(estimates, excluding the unpriced network items above, which are expected to be cents for one
hour `[U]`), on top of the about $0.50 already spent or committed (decision register). Risks:
billing lag; Region price differences; a Neptune cluster or client left running is the only item
that can approach the $25 ceiling. Neptune Analytics and OpenSearch are not used.

## 12. Gate mapping (README :1424-1431)

- Long text not in vector metadata: §5.2-§5.4; value length and size validation;
  `VectorValidationSuite`.
- Neptune IDs match Spark IDs: §3.3 pass-through (`id()` returns the loaded `~id` `[V5]`);
  ID-equality test; local integration suite.
- `COAUTHORED_WITH` traceable to supporting works: §3.4, §3.7 `COAUTHOR_EVIDENCE_MISSING`; Q5.
- DynamoDB keys support access patterns: §4 tables (pattern → key condition).
- Loaders idempotent: §2.4, §3.1, §4, §5.5; idempotency suites (including `EntityLinkLoaderSuite`,
  S7-5, §4.2); the `[U]` reload behaviours of
  Neptune and S3 Vectors are checked by `NeptuneIT` and `S3VectorsIT` before real loads.
- AWS integration tests bounded and separately enabled: §9 (tag, two variables, bounds).
- Reviewer approves schema and failure handling: code-reviewer over this file and the code.

Phase 8 gate (README :1476-1482; S8-1, all on fakes, no AWS call, H8-5):

- **G1 the same vector key cannot silently refer to different text:** keys hash the text (`ss1:`,
  `ch1:` recomputed at plan time, `INVALID_RECORD`, `INVALID_CHUNK_ID`); in-corpus duplicates
  (`DUPLICATE_KEY_CONFLICT`, `DUPLICATE_SLOT_CONFLICT`); across runs `SLOT_KEY_CHANGED`; at ingest
  `KEY_TEXT_CONFLICT` (never overwritten). `EmbeddingPlannerSuite`, `EmbeddingIngestRunnerSuite`.
- **G2 the embedding model version is stored:** `embeddingModel` (canonical version string,
  filterable) on every vector, the index binding, the manifest header and every report;
  `STALE_MODEL`, `INDEX_MODEL_MISMATCH`. `EmbeddingDescriptorSuite`, runner suite.
- **G3 text is fetchable through its ordinary S3 pointer:** documents are written before their
  vectors; `fetchText` verifies `textHash` and the recomputed key, and for a chunk the parent
  (`ss1:`, substring, offsets). `SemanticRetrievalSuite`, runner "first run" (every `textS3Uri`
  resolves).
- **G4 retrieval smoke tests pass:** storage side on the fakes (`SemanticRetrievalSuite`); rag's
  smoke tests and the live run are not storage's and remain open (H8-5).
- **G5 exact metrics never come from vectors:** `SearchHit` and `SemanticDocument` carry no metric
  field; hit metadata excludes `pathLength` and every `metricsUsed` value; `role =
  DESCRIPTIVE_CONTEXT`. `SemanticRetrievalSuite` "carries no metric values".
- **G6 cost and object counts are reported:** the load report's `costAndObjects` section with
  `VERIFIED`/`ASSUMPTION`/`UNPRICED` lines and an `ESTIMATE` total. Runner suite.

Phase 9 storage side (S9-1, §17; all on fakes, no AWS call):

- **Exact rankings over the complete eligible set (human-retained safeguard 1, decision S3):**
  `runtime.ExactRankings`; never a filter over a truncated top-K; total order, ties at the cut,
  candidate cap with `complete = false` and no rows. `ExactRankingSuite` ("filtered by topic:
  exact over the complete eligible set, outside the global top-K", ties, both cap cases).
- **Metrics are whole-window values:** `RankingRecord.metricScope` is always `WHOLE_WINDOW`; a
  filter is a core `EligibilityFilter` and only selects eligibility. Same suite.
- **New templates follow §3.6:** `RuntimeCypherSuite` (literal parameter encodings, literal
  `LIMIT`, `runId` on every matched vertex and edge of every text, injection-shaped values stay
  data).
- **Audit persistence is idempotent:** `QueryAuditsSuite` (created, unchanged, conflict).

Phase 9 repair round 1 (S9-2, review R-C9; all on fakes):

- **M1:** an eligible researcher without a metric record makes the ranking incomplete
  (`MISSING_METRICS`, no rows, `MISSING_METRIC_RECORD` exclusions); a record without the ranked
  value is a carried `NO_METRIC_VALUE` exclusion in a complete ranking. `ExactRankingSuite`
  ("R-C9 M1" cases; the first fails on the S9-1 behaviour, which returned `complete = true`).
- **M2 (storage side):** `ExactRankings.rank` returns the core `RankingRecord`, checked with the
  core `rankingRecord` validator for every rankable metric; `ExactRankings.evidence` builds the
  `RANKING` item (`RankingEvidence.item`) and the core `EvidenceItem` validator accepts it.
- **m8:** order and ties on the canonical value; two bridge scores 0.50001 and 0.50004 tie at
  `0.5000` and are ordered by ID ("R-C9 m8").
- **m2:** `pathEvidence` returns `PathEvidenceRead` with `reversed` ("R-C9 m2").
- **m6:** E1-E3 filter `runId` on Topic, Venue and Institution; the template test checks every
  matched element, and a filter vertex of another run makes no researcher eligible ("R-C9 m6").
- **n1, n2:** `RuntimeCypher.MaxCrossCommunityEdges`; the fixture answer passes
  `answerAgainstBundle` with a `COAUTHOR_EDGE` item ("R-C9 n2").

## 13. Implementation order (proposal)

S7-1 `uri`, `config`, `retry`, ports, `testkit` fakes, contract suites (no new dependencies). S7-2
S3 verifier and put-if-absent, DynamoDB repositories (needs the AWS SDK modules). S7-3 Neptune
validator, load plan, queries (fake graph). S7-4 Parquet reader and the metric, entity-link and
vector loaders (needs parquet-mr). Then test-engineer's local integration suite, infra-engineer's
Terraform (fmt and validate only), review.

## 14. Facts still unverified (`[U]`)

Everything else that S7-0 marked `[U]` is now cited `[V1]`-`[V10]` or `[Maven]` (§0). The facts
below remain unverified: either the documentation read under O8 does not state them, or they were
not looked up. A recheck with the aws-docs tools, if the human requires one, starts here. Items
the design relies on are checked by a `RequiresAws` test (§9) before any real load.

1. **Neptune reload of an existing `~id`** beyond the single-cardinality rule, and whether a
   reload counts rows in `totalDuplicates` (§3.1, §3.2). Not stated in
   `bulk-load-tutorial-format-gremlin.html` or the status pages read. Checked by `NeptuneIT`.
2. **`LOAD_S3_READ_ERROR` and `LOAD_DATA_DEADLOCK` as transient** (§3.2, §7): the verification
   file lists both statuses `[V2]` without describing them as transient. Page:
   `loader-message.html`.
3. **openCypher `$parameter` in `LIMIT`/`SKIP`** counts as static or not (§3.6): not stated; the
   design avoids it. Page: `feature-opencypher-compliance.md`.
4. **openCypher server-side query timeout** (`neptune_query_timeout`, §3.6): not stated on the
   pages read; not used.
5. **Neptune throttling exception name** (§7): not on the pages read; classified by HTTP 429.
6. **`neptune-db:connect`** (§3.8): not in the action list read (`iam-dp-actions.html`).
7. **`neptune-db:QueryLanguage` condition values** (§3.8): on `iam-data-condition-keys.md`, not
   read.
8. **UTF-8 BOM in Gremlin CSV** (§3.7): not stated; the validator rejects a BOM.
9. **S3 checksum header name and encoding** for SHA-256 (§2.3): not on
   `checking-object-integrity.html` as read; the SDK sets them.
10. **S3 409 error code string** (§2.4): not on `conditional-writes.html` as read; classified by
    status.
11. **S3 503 `SlowDown`** (§7): not looked up.
12. **S3 bucket-name rule** (§2.5): not looked up (`bucketnamingrules.html`).
13. **DynamoDB `UpdateItem` `ConditionExpression`** semantics (§4): the `UpdateItem` API page was
    not read. Checked by `DynamoDbTableIT`.
14. **DynamoDB `TransactionConflictException`** (§4.7, §7): not in the error list read; not used.
15. **S3 Vectors vector key length** (§5.1): not stated.
16. **S3 Vectors `PutVectors` on an existing key** (overwrite or error) and **duplicate keys in
    one request** (§5.5): not stated. The loader rejects in-run duplicates itself; cross-run
    re-puts are refused by the index occupant (§4.5); same-run re-puts are checked by
    `S3VectorsIT`.
17. **OpenSearch minimum capacity billing** (§6): not looked up.
18. **Prices** (§11): Neptune `db.t3.medium`/`db.t4g.medium` hourly and Serverless NCU-hour (not
    visible); DynamoDB on-demand request prices (extracted summary only); S3 Standard (not
    visible); EC2 or Lambda client (not looked up); every price for a Region other than N.
    Virginia.
19. **SDK and library facts** (§8): `apache-client`, `sso`, `ssooidc` and `sts` at 2.46.8 not
    listed in the Maven check; whether the profile needs `sso`/`ssooidc` (the human's profile
    type); which Hadoop classes parquet-hadoop 1.16.0 needs and whether `hadoop-client-api` and
    `hadoop-client-runtime` 3.4.2 satisfy them (build-engineer compiles to verify). After B8-1
    (R-D8-2 NIT-8): `Optional` does not flow to dependants, so `services` and every assembly never
    receive the Parquet and Hadoop jars; `rag` declares the same `Optional` set itself
    (`build.sbt` `parquetOptional`) because it reads Phase 6 Parquet through storage's
    `ParquetRows`.

Added by S7-0R2 (review R-D7):

20. **Meaning of loader `totalRecords`** (§3.2): the verification file lists the field only
    `[V2]`; the reviewer reports that the status-response page
    (`load-api-reference-status-response.html`) counts individual records, not lines (a 4-column
    row counts as 3). Hence a mismatch is a warning and the success check is the per-label
    openCypher count. `NeptuneIT` records the observed values.
21. **Old item in `ConditionalCheckFailedException`** with `ReturnValuesOnConditionCheckFailure =
    ALL_OLD` (§4): the verification file confirms the parameter only. Page: `API_PutItem.html`
    (and the SDK exception's item accessor). Fallback: strongly consistent `GetItem`. Checked by
    `DynamoDbTableIT`.
22. **`ListLoaderJobs` request and response** and the **status field holding a load's source URI**
    (expected `overallStatus.fullUri`) (§3.1): only the IAM action name is in the verification
    file `[V6]`. Pages: NDA `API_ListLoaderJobs.html`, NUG
    `load-api-reference-status-response.html`. Recorded by `NeptuneIT`; until then reconciliation
    without a readable source stops with `AMBIGUOUS_LOAD`. Also not stated (R-D7-2 NIT-2):
    whether a load that `StartLoaderJob` has just accepted appears in `ListLoaderJobs` at once.
    If it can lag, "no match: resubmit" (§3.1) could start a second load of the same file;
    `NeptuneIT` records the delay between submission and listing, and until it is known the
    reconciliation lists again after one poll interval (§3.2, 5 s) before it treats "no match" as
    final.
23. **openCypher features used by Q1-Q5 and the counts** (§3.6, §3.2): undirected relationship
    patterns; a variable bound to a variable-length relationship (`[es:COAUTHORED_WITH*1..3]`);
    `all(e IN es WHERE …)`; list comprehensions over `nodes(p)` and `relationships(p)`;
    `length(p)`; `id(w) IN $workIds` with a list parameter; `RETURN DISTINCT` with `ORDER BY`;
    `ORDER BY` on list values (Q3's tie-break, string comparison of ASCII IDs); `count()`. Page:
    `feature-opencypher-compliance.md`. Checked by `NeptuneIT`.
24. **Atomicity of a DynamoDB conditional write against a concurrent writer of the same item**,
    and `attribute_not_exists(sk)` as a create-only condition on a composite key (§4.5): the
    verification file states the condition for the partition key only. Pages: DDG
    `Expressions.ConditionExpressions.html`, `WorkingWithItems.html`. Checked by `DynamoDbTableIT`.
25. **DynamoDB `Query` paging** (`LastEvaluatedKey`, `ExclusiveStartKey`, 1 MB per page) (§4):
    not on the pages read. Page: DAPI `API_Query.html`. Checked by `DynamoDbTableIT`.
26. **S3 Vectors `describeIndex`**: the operation (expected `GetIndex`), its response fields
    (dimension, metric, data type, non-filterable keys) and its IAM action (expected
    `s3vectors:GetIndex`) (§5.2, §5.6). Page: S3API `API_S3VectorBuckets_GetIndex.html`.
    Checked by `S3VectorsIT`.
27. **Network charges for a Neptune client** (§11): public IPv4, NAT gateway, interface
    endpoints; not looked up.

Added by repair-01 (review R-P7 m3, m4):

28. **S3 404 versus 403 for a missing object** (§2.4, `FILE_MISSING`, `MANIFEST_NOT_FOUND`): S3
    is expected to answer 404 (`NoSuchKey`) for a missing object only when the caller holds
    `s3:ListBucket` on the bucket, and 403 (`AccessDenied`) otherwise. A 403 is classed
    `AUTHORIZATION` (§7), so a missing file would surface as an authorization error instead of
    `FILE_MISSING`. The test role's `s3:ListBucket` grant (infra-engineer, `storage-it`) decides
    which answer the absent-object contract test sees. Checked by `S3ObjectStoreIT`
    (`ObjectStoreContractSuite`: "head, get and digest of an absent object are None").
29. **`describeIndex` of an absent index** (§5.2, `INDEX_NOT_FOUND`): expected to return
    `NotFoundException` only when `s3vectors:GetIndex` is granted on the index ARN pattern of the
    vector bucket (`…/index/*`), not just on the ARNs of existing indexes; otherwise a 403 is
    expected, classed `AUTHORIZATION`, and the loader stops with that code instead of
    `INDEX_NOT_FOUND`. Checked by `S3VectorsIT` (`VectorStoreContractSuite`: "describeIndex of an
    absent index is INDEX_NOT_FOUND").

Added by S8-1 (review R-D8-2 MINOR-6; Phase 8, §16):

30. **`GetVectors` per-call key limit** (§16.5): not stated; the runner sends at most
    `getBatchSize` keys per call (default 100, bound 1..100). Checked by `S3VectorsIT` before a
    live ingest.
31. **`$in` on a list-valued metadata key** (`topicIds`, `institutionIds`, `sourceDatasets`;
    §16.7): whether `$in` matches when any element is listed. `FakeVectorStore` implements
    "contains"; `S3VectorsIT` must check it before retrieval relies on it.
32. **The service's distance and score definition** for cosine (§16.7): `score = 1 − distance`
    is the port's definition; the service's distance value is not stated.
33. **The service's measure of filterable metadata size** (§16.6): the validator measures compact
    JSON with sorted keys (worst case 1,412 bytes); the service's own measure is not stated.
34. **SQS redrive policy and `ApproximateReceiveCount`** (§16.4): the later `SqsWorkQueue` mapping
    is not built and not verified (Experiment C open).
35. **S3 and DynamoDB request prices** (§16.5 `costAndObjects`): not verified; configured prices
    carry `ASSUMPTION` until verified, and unconfigured lines are `UNPRICED`.
36. **Titan V2 price** (§16.5): not found `[NF]`; only an `ASSUMPTION` price may be configured.

Added by S9-1 (Phase 9, §17; none looked up, the session had no aws-docs tool call):

37. **openCypher `toLower`** in Neptune, and whether it lower-cases beyond ASCII as
    `Locale.ROOT` does (§17.4, N1-N3). `FakeCypher` uses `Locale.ROOT`. Page:
    `feature-opencypher-compliance.md`. To be checked by `NeptuneIT` before live use.
38. **openCypher comparison of an `:Int` property with an integer parameter** (`w.year >=
    $windowStartYear`, E1-E3, W1) and **multi-hop patterns with `RETURN DISTINCT … ORDER BY`**
    over `AUTHORED`, `HAS_TOPIC`, `PUBLISHED_IN`, `AFFILIATED_WITH` (§17.3). Same page; `NeptuneIT`.
39. **Latency of the eligibility queries** at full DBLP scale (a topic with many works): not
    measured; the query timeout is the SDK call timeout (§3.6), and a timeout is
    `QUERY_BOUND_EXCEEDED`, never a partial set.
40. **`GetItem` cost and latency of a batch metric read** (§17.7): N sequential eventually
    consistent `GetItem` calls (half a read request unit each for an item up to 4 KB, as
    remembered, not verified). `BatchGetItem` (up to 100 keys per
    call, unprocessed keys) is not used; its limits are not verified.

Added by S9-2 (review R-C9 repairs; none looked up, no aws-docs tool call):

41. **Filter-vertex `runId` predicates in E1-E3** (`t.runId`, `v.runId`, `i.runId`, §17.3):
    `FakeCypher` now requires the filter vertex to be in the run; the effect on Neptune query
    plans and latency is not measured (item 39). `NeptuneIT` before live use.
42. **The bridge measure of every Phase 6 bridge score is `PARTICIPATION_COEFFICIENT`**
    (`ExactRankings.DefaultBridgeMeasure`, §17.2): taken from the Spark source
    (`ResearcherMetricsJob.BridgeScoreMeasure`, recorded as `metrics.bridge-score-measure`), not
    from a run's stored parameters. It is used only when no evaluated record carries a measure; a
    run with another measure gives its own on any ranking that read a bridge score.

## 15. Implementation status (S7-4, S7-5)

Everything below runs only on the `testkit` fakes, stub SDK clients and local files. No AWS call
was made, no embedding was generated and no index was populated (P7-0, B-25).

Phase 8 (S8-1): implemented and tested on the fakes only, as built in §16 (status line §16.0).
No AWS call, no paid API, no embedding by a real model, no index populated (H8-5).

### 15.1 Implemented and tested locally

- `uri`, `config`, `retry` (`RetryPolicy`, `Retrier`), `ports`, `testkit` fakes, `layout` (S7-1).
- S3: `S3ObjectStore`, `S3ManifestVerifier`, `ManifestReader`, `StorageRunManifest` (S7-2).
- DynamoDB: `DynamoDbTable` and every `repo` repository, including the `ArtifactRegistry` occupant
  state machine with MINOR-1 and MINOR-2 (S7-2).
- Neptune: `graph` validator, load plan, loader status, Cypher queries; `NeptuneLoader`; the
  `neptunedata` adapters (S7-3).
- S3 Vectors (S7-4): `IndexSchemas` (the five §5.2 indexes; dimension validated 1-4,096),
  `VectorMetadataBuilder`, `VectorValidator` (every §5.3 reason code), `VectorBatcher`,
  `VectorDuplicates`, `Filter` and `VectorQuery` (§5.6), `S3VectorsStore` (request construction
  tested on a stub `S3VectorsClient`), `VectorLoader` (occupant claim and re-check per index,
  `describeIndex` against `IndexSpec`, summary documents, batches, retries).
- `MetricCacheLoader` (`ResearcherMetricsV2` to `ResearcherMetricCache`), idempotent: a first load
  counts `created = N`, a reload `unchanged = N`.
- `parquet.ParquetRows` (parquet-mr 1.16.0, `Optional` scope): a test writes Snappy-compressed
  Parquet files with parquet-mr in Spark's shapes and reads them back into equal
  `ResearcherMetricsV2` and `SemanticSummary` records, so parquet-mr links and runs against the
  shaded Hadoop 3.4.2 pair on `storage`'s test classpath. `ParquetIsolationSuite` checks over the
  compiled classes that only `parquet` and `cli` reference parquet-mr or Hadoop.
- `EntityLinkLoader` (S7-5, §4.2): researcher nodes, author-mention nodes and `RESOLVES_TO`
  edges of the graph run's `S3` load manifest into `EntityLinkCache` (`mention:`, `name:`,
  `orcid:` keys), idempotent (`created = 7`, then `unchanged = 7` on the fixture, byte-identical
  table), with the evidence bound, ambiguity counters and all-or-nothing validation of §4.2.
  `EntityLink` gained `evidenceIdsOmitted` (default 0, absent from the JSON and the item at 0).
  `ParquetRows.graphNodes` and `graphEdges` decode `GraphNode` and `GraphEdge` rows (round trip
  tested with parquet-mr in Spark's shapes).
- `cli.StorageLoadMain`: `verify`, `status`, `load-dynamodb`, `load-entity-links` (S7-5),
  `load-neptune`, `load-vectors`, `abandon-load`; the `--profile` and `--confirm-run` refusals are
  tested with a wiring that fails the test if a client is built.

### 15.2 Implementation facts that differ from the design above

- **Vector dimension** is not a `StorageSettings` key: it is `VectorLoaderConfig.dimension`, given
  to the CLI as `--dimension` and validated by `IndexSchemas.all` (1-4,096); Phase 8 fixes it with
  its model, and it is recorded in the run manifest `parameters` (`vectors.dimension`).
- **Embeddings** come through the port `load.EmbeddingSource` (`model`, `embed(summary, index)`).
  Phase 7 has only a test fixture (`LoaderFixtures.FixtureEmbeddings`, literal 4-value vectors).
  `StorageLoadMain load-vectors` validates its arguments and then refuses (exit 2): it cannot
  write any vector before Phase 8 provides an `EmbeddingSource`.
- **Validation before write is all-or-nothing** in `VectorLoader` and `MetricCacheLoader`: any
  rejected row (including `DUPLICATE_KEY_CONFLICT`) fails the load with `VALIDATION_FAILED` before
  the first write, like the Neptune target (§3.7). Additional reason codes: `INVALID_RECORD`
  (core validation), `GRAPH_RUN_MISMATCH` (record of another graph run), `ROW_COUNT_MISMATCH`
  (rows read differ from `LoadFile.records`), `ROW_DECODE_FAILED` (Parquet row not decodable),
  `EMBEDDING_FAILED`, `INVALID_OBJECT_KEY` (summary document key), `SUMMARY_DOC_CONFLICT`
  (other content at a summary document key), `CONTENT_CONFLICT` (metric item with other content;
  the remaining items are still written and the load fails). `MetricCacheLoader` also checks
  in-run duplicate (researcherId, windowLabel) keys before any write, as `VectorLoader` does for
  vector keys (review R-P7 m5): identical repeats are counted in `duplicateSkipped` and written
  once; differing content rejects every copy with `DUPLICATE_KEY_CONFLICT`.
- **Indexes are claimed one at a time**, in index-name order, each just before its first write;
  this invocation is appended to `loadRunIds` after the first claim. An index refused
  (`INDEX_HOLDS_OTHER_RUN`, `OCCUPANT_BUSY`) after an earlier index was loaded leaves the earlier
  index `LOADED`; every `describeIndex` check runs before the first claim.
- **Text copies**: files of the `S3_VECTORS` manifest whose path ends in `.txt` are the long-text
  copies (SPARK.md §8k); they are verified and counted (`textCopies`), not read as rows. A
  summary's `textRef` is read back and compared with `text` (`TEXT_HASH_MISMATCH`).
- **Metadata inputs not in the summary**: `venueId`/`venueEdgeId` (paper), `startResearcherId`/
  `endResearcherId` (path) and `source` (paper) come from caller-supplied maps (`venues`,
  `paths`); the CLI supplies none in Phase 7, so these keys are omitted and `venueOmitted` counts
  the works without a venue. `topicIds` and `institutionIds` are the `tp1:` and `in1:` evidence IDs
  (sorted, at most 5 and 3); `pathLength` and `year` come from `metricsUsed` (`hops`, `year`).
- **Metric items are written one at a time** (`dynamoDb.concurrency` is not used yet), and
  `MetricCacheLoader` writes the ledger header only, no per-file steps.
- **Parquet reader** uses parquet-mr's `LocalInputFile` (a local copy downloaded and hash-checked
  through the object store), not `HadoopInputFile`; Hadoop classes are reached only through
  parquet-mr's codec and configuration code.
- **`S3VectorsStore.getVectors`** sends every requested key in one `GetVectors` call; a per-call
  key limit is not stated in the verification file `[U]` (only the loader's §5.5 fallback would
  use it, and that fallback is not implemented).
- **Same-run retry after a timeout (review R-P7 m1).** A `LOAD_TIMED_OUT` load is not cancelled
  (§3.2). A later invocation of the same graph run and manifest (same `manifestSha256`) adopts,
  instead of resubmitting, the last load ID recorded for a file by an earlier invocation when
  Neptune still reports that load running or completed for the same source: from every step of an
  invocation whose header is still `STARTED` (a crashed holder, as before), and from the
  `TIMED_OUT`, `FAILED` and `RUNNING` steps of any other earlier invocation. `SUCCEEDED` steps of a
  finished invocation are not adopted, so a reload of a loaded run still resubmits (§3.1). A load
  that Neptune reports failed or retryable is resubmitted as before. A load that never progresses
  is adopted again by every retry and never resubmitted; the human decides when to stop.
- **Failed cleanup-path writes are report issues (review R-P7 m1, m2).** When a write on the
  failure path fails, the load report carries an issue that names the human's next step instead of
  dropping the error: `OCCUPANT_NOT_RELEASED` (`markFailed` failed; the occupant may stay `LOADING`;
  the detail gives the exact `abandon-load` command with `--store`, `--neptune-cluster-id` or
  `--index`, `--load-run` and `--confirm-run`), `RUN_OUTCOME_NOT_RECORDED` (`RUN#` state not set to
  `FAILED`; next step a same-run retry, after `abandon-load` when the occupant is held),
  `LEDGER_NOT_FINISHED` (the `RunLedger` header stays `STARTED`: it reads as an unfinished
  invocation, so a same-run retry adopts its recorded loads), and `STEP_NOT_RECORDED` (Neptune: the
  `TIMED_OUT` step or a failed success-check step was not written). They are `ERROR` issues on a
  failed load; `LEDGER_NOT_FINISHED` after a successful load is a `WARNING`, because a `SUCCEEDED`
  report carries no `ERROR` and the data and occupant are already `LOADED`. The report itself is
  the outcome of record.
- **Only `StorageLoadMain activate` sets `ACTIVE` (St14-2; resolves R-P7 m6).** Phase 7 had no
  command that wrote `ACTIVE`. St14-2 added the `activate` subcommand (§4.5, "Activation"). It
  requires `--profile`, `--config`, `--graph-run`, and a `--confirm-run` equal to `--graph-run`.
  It refuses unless the run is `LOADED` and verified on every store the runtime reads together,
  and it writes only through `ArtifactRegistry.activate`. Until a human runs it (with a recorded
  approval), `status` prints `ACTIVE: none` and `LiveGraphRun.open` returns `NO_ACTIVE_RUN`.
- **Real Spark-written Parquet decodes with `ParquetRows` (St14-2, local only).**
  `LocalPhase6ParquetSuite` is gated: it runs only when both `SCHOLARCHAIN_ST14_GRAPH_ROOT` and
  `SCHOLARCHAIN_ST14_OUT` are set, and otherwise both of its tests are skipped with a stated
  reason. It reads a local copy of the e301 graph root in place, through a read-only
  `ObjectStore`. The run checked was graph run `run1:5a1e3c00-0000-4000-8000-00000000e301` (policy
  `spark-graph-v1`). Every Parquet family that the storage module reads decoded with zero row
  failures, and each row count equalled the manifest's (files / rows):

  | Manifest | Family | Files | Rows |
  |---|---|---|---|
  | S3 | researcher-collaboration | 40 | 5,483 |
  | S3 | components | 40 | 5,483 |
  | S3 | communities | 40 | 5,483 |
  | S3 | kcore | 40 | 5,483 |
  | S3 | bridges | 40 | 16,449 |
  | S3 | cross-community-edges | 28 | 76 |
  | S3 | path-evidence | 34 | 75 |
  | S3 | researcher nodes | 8 | 2,105 |
  | S3 | author-mention nodes | 8 | 6,178 |
  | S3 | resolves-to edges | 8 | 6,178 |
  | DYNAMODB | researcher-collaboration | 40 | 5,483 |

  - `S3ManifestVerifier` accepted all three manifests: S3 (628 files, 57,677,003 bytes), DYNAMODB
    (40 files, 2,458,317 bytes) and NEPTUNE (80 files, 9,611,885 bytes).
  - `MetricCacheLoader` succeeded on in-memory tables: 5,483 items created, 0 rejected.
  - `EntityLinkLoader` succeeded: 9,445 links (675 ORCID, 2,592 name, 6,178 mention), 111
    ambiguous keys, 0 rejected. There was therefore no `BLANK_ORCID` and no
    `IDENTITY_STATUS_MISMATCH`.
  - `GraphRunActivation` then activated the run on the in-memory registry, and `LiveGraphRun.open`
    succeeded.

  This was not a test of AWS: S3, DynamoDB and the registry were all local or in memory.
- **The `load-dynamodb` download directory is deleted after use (review R-P7 n4).**
  `StorageLoadMain.withTempDirectory` removes the temporary directory of the Parquet downloads and
  everything in it when the load ends, also when it throws; a file that cannot be deleted is named
  on standard error and does not change the exit code.
- **`EntityLinkLoader` reads the `S3` manifest, not the `DYNAMODB` one (S7-5).** Its sources
  (researcher and author-mention nodes, `RESOLVES_TO` edges) are listed only in the `S3` load
  manifest; the `DYNAMODB` manifest lists only `ResearcherMetricsV2` files (SPARK.md §8k). H7-1
  option A keeps AuthorMention and `RESOLVES_TO` out of Neptune; the Neptune validator, plan and
  loader are unchanged. Its reports are filed under `target=dynamodb` and its `RUN#` entry under
  `DYNAMODB#<table prefix>-entity-link-cache` (§4.2).
- **No `dblp-pid:` or `openalex:` entity links (S7-5).** These keys need the curated-zone
  `AuthorMention` records (per-mention person IDs), which no Phase 6 output carries; reading the
  curated zone is out of the S7-5 scope, so the loader builds only `mention:`, `name:` and
  `orcid:` keys. A runtime lookup by DBLP PID or OpenAlex author ID finds nothing until a later
  order adds them (it would need the curated `AuthorMention` source in a manifest and the
  human's scope decision).
- **The evidence bound is a loader setting, not a `StorageSettings` key (S7-5).**
  `EntityLinkLoaderConfig.maxEvidenceIds` defaults to 1,000 (also the maximum); the CLI uses the
  default and records it in the run manifest `parameters` (`entityLinks.maxEvidenceIds`). Entity
  links are written one at a time, like metric items.
- **Phase-6-tolerated mention violations block `load-entity-links` (review R-P7-3 MINOR-2).** A
  Phase 6 run with any `MENTION_WITHOUT_WORK` or `MENTION_WITHOUT_RESEARCHER` integrity violation
  (counted by Phase 6, which does not fail its run for them) fails `load-entity-links` with
  `MENTION_WITHOUT_RESOLVES_TO`, so the whole load is rejected before any write. Decided by the
  human (H7-4, 2026-11-23): strict failure is the approved policy; skip-and-report is not
  adopted, and the loader implementation is unchanged. Phase 6 tolerates these violations (its
  researcher-level outputs stay valid); the entity-link load is strict, so the runtime lookup
  table is never partial. Operators check the Phase 6 violation counters before running
  `load-entity-links`; a run with such violations needs an upstream fix (or a new human
  decision) before its entity links can be loaded (§4.2).
- **`orcid:` keys are core-normalized (review R-P7-3 MINOR-1).** The loader rejects a researcher
  whose `orcid` is not equal to `ExternalIds.normalizeOrcid` of itself (`ORCID_NOT_NORMALIZED`)
  before any write; callers normalize an ORCID before a lookup (§4.2).

### 15.3 Tested only on fakes or stubs (unverified against AWS)

`EntityLinkLoader` and `load-entity-links` (S7-5) run only on `FakeObjectStore`,
`FakeKeyValueTable` and in-memory record sources; the `GraphNode` and `GraphEdge` Parquet decoders
read only files written by parquet-mr in the test (Spark's shapes), not Spark- or EMR-written
Phase 6 files; the e301 sizes (6,178 mentions and `RESOLVES_TO` edges, 2,105 researchers, §3.9)
were never loaded, so the item count, the number of ambiguous keys, how often the evidence bound
is reached and the write time are not measured. The CLI subcommand has not run against AWS.

Every adapter (`S3ObjectStore`, `DynamoDbTable`, `NeptuneDataBulkLoader`, `NeptuneDataQuery`,
`S3VectorsStore`) and every `[U]` behaviour of §14 that the fakes model: put semantics and
duplicate keys in `PutVectors` (items 15, 16), `GetIndex` behind `describeIndex` and its fields
(item 26), the metadata size measure, DynamoDB conditional-write atomicity and paging (items 13,
21, 24, 25), Neptune reload, `totalRecords`, `ListLoaderJobs` and the openCypher features (items
1, 20, 22, 23). The `RequiresAws` suites `S3ObjectStoreIT`, `DynamoDbTableIT`, `S3VectorsIT` and
`NeptuneIT` are written and excluded by `sbt check`; none has run (each needs a separate human
approval, B-25). The CLI has never run against AWS; `AwsCliWiring` builds clients only from the
named profile. The Parquet reader has read Spark-written output: test-engineer's T7 suite
(`tests/src/test/scala/scholarchain/tests/storage/T7StorageIntegrationSuite.scala`, "storage
Parquet reader: Spark-written ResearcherMetricsV2 and SemanticSummary decode") read 10
`ResearcherMetricsV2` and 14 `SemanticSummary` rows written by Spark 4's local writer and matched
Spark's own read-back (`docs/agent-runs/phase-07/test-report.md`, "Parquet reader"). Still not
done: reading an EMR-written Phase 6 run (e301) from S3. T7 ran with the parquet-mr on the `tests`
classpath, which is 1.16.0 like storage's `Optional` dependency.

## 16. Phase 8: embedding ingestion and semantic retrieval (S8-0, S8-0R; implemented by S8-1)

Status: implemented by S8-1 on the fakes (§16.0 lists what was built and where it differs from
the design text below; where they differ, §16.0 states the code). S8-0R repairs review R-D8 under ruling O9
(shared contract with `modules/rag/RAG.md`) and O7. Sources: README :1434-1482 (work order and
gate, "G1"-"G6" below), :2295-2326, :1688, :3099; the human's authorization
(`docs/agent-runs/phase-08/prompt.md` §4.1 items "A1"-"A20", §4.3, §4.4, §6); decisions H8-1 to
H8-5, Q1-Q3 and rulings O1-O9 (`decision-register.md`). No AWS call, no paid API and no live
suite in Phase 8 (H8-5). Tags as §0, plus **`[VB]`**: verified in
`docs/agent-runs/phase-08/bedrock-titan-verification.md` (public pages read 2026-11-23 under O5,
not through the aws-docs tool; reverify before live use, H7-5), and **`[NF]`**: not found there.
Dependency direction unchanged: rag → storage → core; storage never names a rag type.

### 16.0 As built (S8-1)

Code (package `scholarchain.storage.embedding` unless named): `EmbeddingModel.scala`
(`EmbeddingProvider`, `EmbedPurpose`, `Normalization`, `InputTransform`,
`EmbeddingModelDescriptor` with the one `version` function and JSON codec, `EmbedResult`,
`EmbedError`, `Embedder`, `EmbeddingChecks`); `CorpusUnit.scala` (`SourceRef`, `UnitMetadata`,
`ChunkSpec`, `CorpusUnit`, `PlanRejection`, `Corpus` validation and metadata, `SemanticDocuments`);
`EmbeddingManifest.scala` (`EmbeddingLayout`, `PlanBounds`, `ManifestUnit`, `ManifestHeader`);
`EmbeddingPlanner.scala` (`PlanRequest`, `PlanResult`, `EmbeddingPlanner`);
`ManifestReading.scala` (`ReadManifest`, `ManifestReading`, `ManifestParts`; repair-01);
`repo.CountingKeyValueTable` (repair-01);
`IndexBindings.scala`; `WorkQueue.scala` (`WorkQueue`, `ManifestWorkQueue`, `UnitOutcome`);
`EmbeddingIngestRunner.scala`; `SemanticRetrieval.scala`; `testkit.FakeEmbedder`;
`cli.EmbeddingCommands`; `repo.StepRef.Batch` and `RunLedger.recordBatchStep`. Suites:
`EmbeddingDescriptorSuite` (9), `EmbeddingPlannerSuite` (14), `EmbeddingIngestRunnerSuite` (16),
`SemanticRetrievalSuite` (8), `EmbeddingCommandsSuite` (4), plus updated `VectorSuites`,
`RunLedgerSuite` and the §16.9 NIT suites.

Implementation facts that differ from, or add to, the text below:

1. **Version string** (R-D8-2 NIT-2): the Titan string has 69 characters, not 67; Voyage's 55.
2. **Unit line documents.** Each unit line also carries `document` (`uri`, canonical `content`,
   `sha256`) and, for a chunk, `parentDocument` (`uri`, `sha256`), because the runner writes
   documents after the unchanged check (m6) and has no other copy of the text; the part's SHA-256
   pins them. The embedded text is read from the document. Since repair-01 (R-P8 MAJOR-2) the
   parent's `content` is stored **once**: only on the parent's first chunk in manifest order (the
   carrier). The runner writes the parent from the carrier; any other chunk whose parent was not
   written or confirmed in this attempt checks it with `HeadObject` (SHA-256 user metadata;
   counter `parentChecks`): another hash is `SUMMARY_DOC_CONFLICT` (rejected), an absent parent
   `PARENT_DOCUMENT_MISSING` (failed, retryable; for example when the carrier was rejected).
3. **Phase 7 `VectorLoader`** writes `ingestRunId` = the **graph run** (not its load run, as
   §16.1 said), so a same-run reload stays byte-identical (T7 gate 5); `sourceDatasets` = the
   summary's `provenance.sourceType` manifest key.
4. **`sourceDatasets`** (R-D8-2 MINOR-4, O10): per unit, the source types of the unit's own
   provenance `sourceRecordIds` when it has any, otherwise the producing run's datasets; rag fills
   it and counts run-level fallbacks; storage checks 1..8 sorted distinct manifest keys. The
   `sourceDataset` filter is a one-value `$in` (`[U]`, §14 item 31).
5. **Chunk offsets** (MINOR-2): code points of `summary.text` exactly as stored; storage never
   normalizes before slicing. Storage also checks `ChunkSpec.documentType` against the subject
   (RAG.md mapping; `WRONG_DOCUMENT_TYPE`, R-D8-2 NIT-9) and `entityId` = the parent `ss1:`
   (`INVALID_CHUNK_ID`).
6. **Topic and institution units** (NIT-5): `topicIds` (topic) or `institutionIds` (institution)
   = `[subject]`, filled when empty; another value is `INVALID_EXTRA`.
7. **`inputTokens: None`** (NIT-6): reported tokens are summed in `inputTokens`; calls without a
   count are counted in `inputTokensUnreported`, never estimated.
8. **Unreachable reasons kept:** `KEY_IN_TWO_INDEXES` (each subject maps to one index, so a
   validated unit cannot reach two) and `WINDOW_INVALID` (core validation rejects a bad window
   first as `INVALID_RECORD`) are implemented but not reachable through `plan`; not tested.
9. **Ingest rejections are final** (`KEY_TEXT_CONFLICT`, `STALE_MODEL`, `SUMMARY_DOC_CONFLICT`):
   the batch step ends `SUCCEEDED` with its `rejected` count and is not re-leased; the attempt
   ends `FAILED` (`UNITS_REJECTED`), and later attempts read the earlier counts, so the ingest run
   never ends `SUCCEEDED` with a rejection (m9).
10. **Queue `fail`:** a non-retryable failure dead-letters at once; a retryable one after
    `maxReceives` receives. The step's `deadLettered` attribute makes it persistent. A batch is
    retryable only if **every** failure in it is retryable (repair-01, MINOR-1). A fatal error
    uses the port's `release` instead (item 18): no receive is counted.
11. **Attempt end codes:** `DEAD_LETTERED`, `UNITS_REJECTED`, `UNITS_NOT_COMPLETED`, `FAIL_FAST`,
    `OCCUPANT_LOST`, `EMBEDDER_MISMATCH` (embedder descriptor ≠ header), `OFFLINE_EMBEDDER_REFUSED`,
    plus the §16.5 refusals; since repair-01 also `INVALID_MANIFEST` (inconsistent header),
    `HASH_MISMATCH` (a part, when it is reached), `HISTORY_READ_FAILED`, `LEDGER_READ_FAILED`,
    `LEDGER_FINISH_FAILED` and `OCCUPANT_TRANSITION_FAILED`. A refusal after the manifest header
    was read still writes the attempt report.
12. **Binding:** read-only check before any write; the binding is created (`bind`) after the
    occupant claims, then the ingest run is appended.
13. **`--verify` is read-only:** no ledger, registry, document, embedding or put; a unit not in
    the index is `FAILED` `NOT_INGESTED`. Every batch is checked: no `FAIL_FAST` after
    consecutive failed batches in verify mode, so every missing unit is listed (NIT-8).
14. **Counters** on the ledger header also include `unitsResumed`, `pending`, `describeCalls`,
    `putRequestBytes`, `inputTokensUnreported` and `batchMillis` (sum over batches); since
    repair-01 also `earlierRejected`, `batchesDeadLetteredEarlier`, `unitsDeadLetteredEarlier`,
    `parentChecks`, `ledgerFinishFailed`, `occupantTransitionsFailed` and (when counted)
    `dynamodbRequests`. Per-batch embed/get/put timings are **not** recorded separately (open).
15. **`costAndObjects` price keys:** `embedding.input-tokens.per-million`,
    `s3.put-requests.per-thousand`, `s3vectors.put.per-gib`, `s3vectors.get-requests.per-thousand`,
    `dynamodb.requests.per-million`. Since repair-01 (MINOR-4) a line whose quantity was not
    measured has status `NOT_COUNTED` and no quantity (never a zero); `notCountedLines` counts
    them. DynamoDB requests are counted by `repo.CountingKeyValueTable` (every `get`, `put`,
    `update`, `query` page and `batchPut` sent, retries included) on the tables of
    `EmbeddingStores`, passed as `IngestConfig.dynamoDbRequests`; a runner built without it reports
    `dynamodbRequests: "NOT_COUNTED"`. `manifestHeader` bytes are the header read; `planRejected`
    bytes come from a `HeadObject` (`bytesStatus: NOT_COUNTED` when it fails). `queryCalls` is the
    runner's own count (it never calls `QueryVectors`, so 0 is measured, not assumed); retrieval
    queries are measured by `SemanticRetrieval` (item 21). Prices and retrieval bindings are passed
    as values (`IngestConfig.prices`, `RetrievalBinding`); the `scholarchain.store.cost.*` and
    `scholarchain.store.vectors.indexes.*` configuration keys are **not** parsed by
    `StorageSettings` yet (open).
16. **CLI:** `embedding-status` also requires `--graph-run` (the registration key is
    `RUN#<graphRunId>`). `EmbeddingCommands.plan(request, units, stores, profile, confirmRun)` and
    `.ingest(manifestUri, embedder, stores, verify, attemptRunId, profile, confirmRun, prices)`;
    `EmbeddingStores.live` selects the refusals. Since repair-01, `ingest` reads the header once
    for the live checks and hands it to `EmbeddingIngestRunner.ingestManifest` (not read again);
    `verify-embedding-manifest` streams the parts one at a time.
17. **Not built:** S3 exact-search fallback (§16.8, O4); `SqsWorkQueue`; a 20 MiB put-cut test in
    the runner (the Phase 7 `VectorBatcher` test covers the cut); `S3VectorsIT` additions for list
    filters and `GetVectors` metadata.

**Repair-01 (review R-P8, storage side).**

18. **Fatal errors fail fast (MAJOR-1).** `EmbedError(code, message, errorClass)` with
    `EmbedErrorClass` `TRANSIENT | FATAL | INVALID`; `retryable` is derived, and the three-argument
    `EmbedError(code, message, retryable: Boolean)` still compiles (`true` → `TRANSIENT`, `false` →
    `INVALID`). rag classifies authorization, missing model or resource, quota exhausted and a
    missing API key as `FATAL`. A `FATAL` embedding error, and a store error of class
    `AUTHORIZATION`, `MISSING_RESOURCE` or `QUOTA`, stops the attempt with `FAIL_FAST` **before
    any dead letter**: the units being embedded are `FAILED` with reason
    `EMBEDDING_FATAL:<code>` (store: `STORE_FATAL:<code>`), the step ends `FAILED` with that
    `lastError`, `fatal = true` and `deadLettered = false`, the queue `release`s the batch, the
    report's `fatalError` holds the reason, and the earlier-attempt history does **not** count
    the step as a receive, so the batch stays receivable. `<code>` is `EmbedError.safeCode`:
    `[A-Za-z0-9_.-]` only, at most 64 characters, never the message. `INVALID` keeps per-unit
    rejection (`EMBEDDING_REJECTED:<code>`, the batch dead-lettered).
19. **Bounded manifest residency (MAJOR-2, H8-1).** `ReadManifest` is the header only
    (`uri`, `sha256`, `header`, `headerBytes`); `ManifestReading.readUri` checks the header's
    consistency (part and index unit sums equal `unitCount`, distinct indexes; `INVALID_MANIFEST`).
    Batches (`BatchSpec`: number, index, unit range) come from the header alone
    (`ManifestWorkQueue.specs`). `ManifestParts` loads a part only when a leased batch needs it,
    verifies it then (`HASH_MISMATCH` stops the attempt when that part is reached; earlier parts'
    batches are already done and stay valid), drops it before loading the next, and keeps only
    its own slice of the earlier part when a batch crosses a part boundary. So each part is read
    once per attempt and at most one part plus one batch's slice is resident
    (`peakResidentUnits ≤ unitsPerPart + putBatchSize − 1`, tested). Units never reached after a
    stop are reported by range (`unreachedBatches`, counter `pending`), and batches dead-lettered
    by earlier attempts by range (`deadLetteredEarlierBatches`), not per unit, so no part is read
    for them. Earlier rejections come from the same history read (the `rejected` count of each
    resumed batch's `SUCCEEDED` step). The planner's `earlierSlots` streams the earlier manifest
    and keeps only slot and key. **Heap:** the runner's resident manifest data is bounded by one
    part (`unitsPerPart`, default 5,000 units) plus one batch, independent of `maxUnitsPerRun`;
    per-unit outcomes (key, status, reason) stay in memory for the attempt report. The planner
    itself still receives the whole corpus as a `Vector[CorpusUnit]` and returns
    `PlanResult.units` (the caller's memory, rag's `LocalPipeline`), and the in-memory fakes used
    by rag's dry run hold every object they store. The 6 GB dry-run heap note in RAG.md is
    rag-owned; it is to be re-measured with the dry run after repair-02, not assumed.
20. **Fail-closed reads (MINOR-2).** Any error reading earlier attempts (registry, ledger headers,
    steps, a malformed batch step key or `rejected` attribute) stops before any write with
    `HISTORY_READ_FAILED`. At the end, the attempt's own ledger header must be read
    (`LEDGER_READ_FAILED`), every claimed occupant marked (`OCCUPANT_TRANSITION_FAILED`) and the
    header finished (`LEDGER_FINISH_FAILED`), or the result is not `succeeded`. Residual: when
    occupants were marked `LOADED` and only the final ledger write fails, the occupant says
    `LOADED` while the header stays `STARTED` and the result is `FAILED`; a rerun resumes.
21. **Retrieval measurements (MINOR-4).** `SemanticRetrieval.searchMeasured(req)` returns
    `SearchResult(hits, QueryMeasurement(index, millis, queryCalls, ok, code))`; `search` records
    the same measurement. Wall-clock millis cover validation, `QueryVectors` and the hit checks
    (clock injectable, `clockNanos`); `queryCalls` counts the `QueryVectors` calls sent. Failed
    searches are measured too. `measurements` keeps the latest 10,000; `totals` counts all.
22. **NIT-6, NIT-7.** `VectorStore.getVectorMetadata` (default: `getVectors`); the S3 Vectors
    adapter sends `returnData(false)` and the runner's unchanged pre-check uses it. Batch step
    keys are parsed with `^STEP#S3_VECTORS#BATCH#[0-9]{1,9}$`
    (`EmbeddingIngestRunner.batchNumber`); anything else fails closed (`CORRUPT_STEP_KEY`).
23. **Tests:** `EmbeddingRepairSuite` (16) plus updated `EmbeddingIngestRunnerSuite`,
    `EmbeddingPlannerSuite`, `EmbeddingCommandsSuite` and `S3VectorsStoreSuite`.

**Repair-04 (review R-P8-2, storage side).**

24. **Credential-provider failures are fatal (N-MINOR-1).** SDK 2.x has no dedicated credential
    exception type: the providers throw a plain `SdkClientException`. `AwsErrors.fromThrowable`
    maps such an error to class `AUTHORIZATION`, code `CREDENTIALS_UNAVAILABLE` (so the runner
    reason is `STORE_FATAL:CREDENTIALS_UNAVAILABLE`: `FAIL_FAST`, batch released, no dead letter)
    when any throwable in its cause chain (at most 10 deep) either (a) has a class in, or one of
    its first 16 stack frames raised by, a credential package (`AwsErrors.CredentialPackages`:
    `auth.credentials`, `auth.token`, `services.sso`, `services.ssooidc`, `services.sts.auth`,
    `profiles`), or (b) has a message whose first 512 characters, lower-cased, contain one of the
    fixed markers in `AwsErrors.CredentialMessageMarkers` (for example "unable to load
    credentials", "contained no credentials for profile", "sso session associated with this
    profile has expired", "token is expired"). The message is only matched; the `StoreError`
    message is the fixed text `credential provider failure (not retried): <exception class>`.
    The check runs **before** the I/O rule, because a credential chain whose instance-metadata
    step could not connect carries an I/O cause. A genuine I/O error (no credential frame or
    marker) stays `TIMEOUT`/`IO_ERROR` (retried), and SDK timeouts stay `TIMEOUT`. Other SDK
    client errors stay `VALIDATION`/`CLIENT_ERROR`. Residual: a provider message outside the
    marker list that is also raised outside the listed packages is still `CLIENT_ERROR`
    (dead-lettered, not fatal); the list is to be extended from live evidence. The Bedrock side
    is rag's (`Providers.scala`).
25. **Store-side fatal path tested end to end (N-MINOR-6).** For an `AccessDeniedException` and a
    credential-provider failure on `PutVectors`: unit reason `STORE_FATAL:<code>`, one put call
    and no retry, step `FAILED` with `fatal = true` and `deadLettered = false`, nothing
    dead-lettered or written, the report's `fatalError`; a later attempt with a working store
    leases the released batch (`receiveCount` 1) and completes it.
26. **Scaling procedure (N-MINOR-2, H8-1) and its known limit.** A corpus larger than one ingest
    run is loaded without a format change:
    - **Per run:** `maxUnitsPerRun` (default 10,000, allowed 1..100,000; above it planning fails
      `MANIFEST_BOUND_EXCEEDED` and writes nothing; raising it is a human decision with a cost
      estimate). Within a run, `unitsPerPart` (default 5,000, ≥ 1) sets the part size and so the
      runner's resident manifest data (one part plus one batch, item 19); a smaller value lowers
      the heap per part at the cost of more part objects. Both are `PlanBounds` values recorded in
      the header; which of them a CLI exposes is rag's (RAG.md).
    - **Across runs (shards):** split the corpus into disjoint shards (each subject's units in
      exactly one shard) and plan each shard as a **separate ingest run** of the same graph run,
      bound to the same index names. Each run is planned, ingested and verified on its own; the
      binding (`IndexBindings`) appends each ingest run ID to the index's `ingestRunIds`, so one
      index holds several ingest runs. Run the shards one after another (one occupant per index
      at a time, §4.5).
    - **Known limit:** `SLOT_KEY_CHANGED` is checked only against the **newest** earlier manifest
      of the binding (last of `ingestRunIds`, O9 cut). With shards, a slot planned in an older
      shard's manifest is not compared, so a changed key for that slot in a later shard is not
      detected at planning. Mitigation by procedure: keep shards disjoint by subject and do not
      re-plan an older shard's subjects in a new shard; a template or evidence change goes to a
      new index version (§16.6). The runner's `KEY_TEXT_CONFLICT` and `STALE_MODEL` checks still
      apply per vector key at ingest. Not built: a check over all earlier manifests, a test with
      two ingest runs on one index, and a measured planner heap at 100,000 units.
27. **Measures (N-NIT-1, N-NIT-6).** `ManifestParts.maxResidentParts` was removed: it was set to 1
    by construction and measured nothing (public signature change; no other module used it).
    `peakResidentUnits` is the residency measure (tested with a literal value). The
    `s3PutRequests` cost line counts every `PutObject` request the runner sends: the
    `s3PutRequests` counter (each document PUT attempt, whether it created the object, found the
    same content already present (412), conflicted or was retried) plus
    `costAndObjects.reportPutRequests` (one request per report object, 4; a retry of a report PUT
    happens after the report is built and is not in it). Item 28 says why the report PUTs are not
    in the counter. `s3Objects` still lists **created** objects by kind. Manifest header, parts and
    `plan-rejected` are written by the planner and are not runner PUTs.
28. **Ledger header counters equal the result counters (repair-06).** `RunLedger.finishRun`
    stores the counter snapshot, and the attempt result carries the same snapshot, for every key
    (test-engineer's T8 suite and the `EmbeddingIngestRunnerSuite` "repair-06" test assert this;
    the storage test asserts map equality). So no counter changes after the ledger header is
    finished: `s3PutRequests` holds only the PUT attempts before the finish (documents, including
    retries and already-present objects); the 4 report-object PUTs, sent later, are
    `costAndObjects.reportPutRequests` only. Likewise the `dynamodbRequests` counter is measured
    just before `finishRun`; the finish's own requests are `costAndObjects.dynamodbFinishRequests`
    (`NOT_COUNTED` when no request counter is wired). The priced cost lines `s3PutRequests` and
    `dynamodbRequests` use the sum of the counter and the separate quantity. Exception:
    `ledgerFinishFailed` is set only when the finish failed, so that ledger header holds no final
    counters anyway. In verify mode there is no ledger.

### 16.1 Embedding port (H8-2, Q3, A5; package `scholarchain.storage.embedding`)

- `EmbeddingProvider` wire values `bedrock`, `voyage`, `offline-test`; `EmbedPurpose`: `DOCUMENT`
  (corpus units) or `QUERY`.
- `EmbeddingModelDescriptor(provider, modelId, dimension, normalization, metric, maxBatchSize,
  maxInputChars, inputTransform)`. `normalization`: `l2` (provider-normalized), `l2c`
  (client-side L2), `none`; `inputTransform`: `identity` (text embedded exactly) or `voyage-rt`
  (Voyage `input_type` prepends a retrieval prompt: `document` for corpus, `query` for queries).
  Validation: `modelId` charset `[A-Za-z0-9._:-]`; `dimension` 1..4,096 `[V9]`; `maxBatchSize`,
  `maxInputChars` ≥ 1; `metric` = `cosine` (project choice, no provider recommends a metric
  `[NF]`). rag supplies the values (RAG.md §4):
  - Titan V2: `amazon.titan-embed-text-v2:0` `[VB]`, 1,024 (the default) `[VB]`, `l2`
    (`normalize` defaults to true `[VB]`; rag sends it explicitly), `identity`, **`maxBatchSize` 1**
    (one `inputText` per `InvokeModel` `[VB]`), `maxInputChars` 50,000 (8,192 tokens or 50,000
    characters `[VB]`); quota 6,000 requests per minute `[VB]`.
  - Voyage `voyage-4-lite` `[VB]`: 1,024 `[VB]`, `l2c` (normalization not documented `[NF]`),
    `voyage-rt`, `maxBatchSize` ≤ 1,000 inputs `[VB]` (rag's configured value).
- **Canonical version string** (`descriptor.version`, metadata `embeddingModel`; one function in
  storage): `emb1;<provider>;<modelId>;d<dimension>;<normalization>;<metric>;in=<inputTransform>`,
  for example `emb1;bedrock;amazon.titan-embed-text-v2:0;d1024;l2;cosine;in=identity` (69
  characters, R-D8-2 NIT-2). At most 96 characters (`MODEL_VERSION_TOO_LONG`). Any field change changes the
  string, so a model is never reused silently (Q3).
- `trait Embedder { def descriptor; def embed(texts: Vector[String], purpose: EmbedPurpose):
  Either[EmbedError, EmbedResult] }`, `texts.size` ≤ `maxBatchSize`. `EmbedResult(vectors,
  inputTokens: Option[Long], inputChars: Long)`: `inputTokens` when the provider reports it (Titan
  `inputTextTokenCount`, Voyage `usage.total_tokens` `[VB]`), `inputChars` always (code points).
  `EmbedError(code, message, retryable)`; rag classifies. The runner checks: one vector per text
  (`EMBEDDING_COUNT_MISMATCH`), length = dimension (`DIMENSION_MISMATCH`), finite
  (`NON_FINITE_VALUE`), and for `l2`/`l2c` |‖v‖ − 1| ≤ 1e-3 (`NOT_NORMALIZED`). A text longer than
  `maxInputChars` is rejected at plan time (`TEXT_TOO_LONG_FOR_MODEL`; rag chunks first).
- `testkit.FakeEmbedder` (`offline-test`, literal vectors, failure injection) is for storage tests
  only. Every live path refuses an `offline-test` descriptor (`OFFLINE_EMBEDDER_REFUSED`).
- **Phase 7 compatibility (M7, M8).** test-engineer's `T7StorageIntegrationSuite` uses
  `EmbeddingSource`, `VectorLoader`, `VectorLoaderConfig` (positional, :408-417) and
  `IndexSchema.subject` (:611). S8-1 keeps all of them: `IndexSchema.subject` stays (the index's
  primary subject) and `subjects` is added; every new field of a public case class is a defaulted
  trailing parameter. `VectorLoader` stays the frozen Phase 7 path (not used for Phase 8), adapted
  only to the §16.6 metadata (`ingestRunId` = the graph run, §16.0 item 3; `sourceDatasets`
  from provenance).
  `load-vectors` keeps refusing (exit 2). S8-1's first step restores compilation after D8-1 (the
  exhaustive `SummarySubjectType` match in `VectorMetadata.scala`, under `-Werror`). Migrated
  deliberately: `VectorLoaderSuite` and `VectorSuites` metadata key sets; `IndexSchemasSuite`
  non-filterable counts (6,6,7,6,6 → 7,7,8,7,7). Retiring `VectorLoader` needs a test-engineer
  order for T7 (open, §16.9).

### 16.2 Corpus input: the shared field list (A2-A4, H8-4, O9 M1/M3)

rag produces, and storage accepts, exactly these fields (`embedding.CorpusUnit`):

| Field | Content |
|---|---|
| `summary` | core `SemanticSummary` (`ss1:`, full `text`, `evidenceIds`, `provenance`); Phase 6 records unchanged (`p6-summary-v1`) or rag's (`rag-summary-v1`); the template version is the only origin marker |
| `index`, `documentType` | target index and metadata value (§16.6) |
| `extra: UnitMetadata` | optional `researcherId`, `communityId`, `topicIds` (≤ 5), `institutionIds` (≤ 3), `startResearcherId`, `endResearcherId`, `pathLength`, `workId`, `year`, `venueId`, `venueEdgeId`, `source`; required `sourceDatasets` (1..8 core `SourceType.manifestKey` values, sorted distinct) |
| `chunks: Vector[ChunkSpec]` | empty: one vector keyed `ss1:`. Else only the chunks get vectors and the parent is stored as a document |
| `sourceRefs` | `LoadFile.path` (as written) and `sha256` of every table read for the unit; at least one |

- `ChunkSpec(chunkId (ch1:), entityId, sourceVersion, documentType: core DocumentType, ordinal,
  startChar, endChar, text)`. **`text` is an exact substring** of the parent text,
  `[startChar, endChar)` in Unicode code points; no prefix, no trimming; overlap allowed; ordinals
  start at 0 and strictly increase, as do starts. Storage checks `text` equals that substring and
  recomputes `ch1:` with `StableIds.textUnit(entityId, sourceVersion, documentType, Some(ordinal),
  textHash(text))`.
- Paper `source`: the `SourceType` wire value of the work's selected member record when the graph
  has it; otherwise omitted and counted (`sourceOmitted`), never inferred.
- The plan request carries `graphRunId` and **`corpusRunId`** (rag's corpus run, RAG.md §1.7).

Validation (planner, before any write; one reason per root cause; `plan-rejected.jsonl`):
`INVALID_RECORD` (core validator, `ss1:` recomputed); `CORPUS_RUN_MISMATCH` (`provenance.runId` is
neither the graph run (Phase 6 records) nor `corpusRunId`, or a rag record's `upstreamSnapshots` do
not name the graph run); `UNKNOWN_INDEX`; `SUBJECT_NOT_IN_INDEX`; `WRONG_DOCUMENT_TYPE`;
`WINDOW_INVALID` (core `TimeWindow.parse`); `INVALID_EXTRA` (ID kinds, bounds, `researcherId` ≠
subject); `MISSING_SOURCE_DATASETS`; `MISSING_SOURCE_REFERENCE`; `INVALID_CHUNK_ID`;
`CHUNK_NOT_IN_PARENT` (text ≠ substring, offsets outside the parent, ordinals or starts not
strictly increasing); `TEXT_TOO_LONG_FOR_MODEL`; every §5.3 metadata reason (the complete metadata
is built and validated at plan time, A9).

### 16.3 Work-unit manifest (H8-3, A1, A2, A4)

Run IDs: the **ingest run** (`run1:`, stage `embedding-ingest`, parents: graph run and corpus run)
is created by planning and names the manifest. Each runner invocation is an **attempt** with its
own `run1:`, core `RunManifest` (parents: graph run, ingest run) and RunLedger key, exactly as a
Phase 7 load invocation (§16.5). Keys (colon-free segments, §2.2; put-if-absent, never overwritten):

```text
{root}/semantic-context/type=embedding-manifest/graph-run=run-<g>/ingest=run-<i>/manifest.json
{root}/semantic-context/type=embedding-manifest/graph-run=run-<g>/ingest=run-<i>/units/part-<nnnnn>.jsonl
{root}/semantic-context/type=embedding-manifest/graph-run=run-<g>/ingest=run-<i>/plan-rejected.jsonl
{root}/semantic-context/type=summary-doc/window=<w>/run=run-<r>/<ss1 hex>.json      (as §5.4)
{root}/semantic-context/type=chunk-doc/window=<w>/run=run-<r>/<ch1 hex>.json
{root}/reports/embedding-ingest/graph-run=run-<g>/ingest=run-<i>/attempt=run-<a>/{load-report.json,
  unit-outcomes.jsonl, rejected-records.jsonl, run-manifest.json}
```

`<r>` is the record's `provenance.runId` (graph run for Phase 6 records, as §5.4; corpus run for
rag records), so documents are byte-identical on every rerun of one corpus run, and a later corpus
run writes its own objects. A vector skipped as unchanged keeps pointing at the earlier immutable
object with the same `textHash`. The chunk document holds `text`, every `ch1:` input (`entityId`,
`sourceVersion`, chunk `DocumentType`, `ordinal`, `textHash`), `startChar`, `endChar`,
`parentSummaryId`, and `evidenceRef` (the parent document, which holds `evidenceIds`).

- **Unit line** (canonical JSON via `Json.canonicalLine`): `unitIndex`, `vectorKey` (`ss1:` or
  `ch1:`), `index`, `slot` (`index|subjectType|subjectId|windowLabel|documentType|ordinal or -`),
  `documentKey` (object key under the root) and `textS3Uri` (`s3://` URI of that object, §2.5),
  `documentSha256`, `textHash` (`sha256:<hex>` of the embedded text), `textChars`, `metadata` (the
  complete §16.6 metadata, validated), `chunk` (the `ChunkSpec` without `text`, plus `count` and
  `parentSummaryId`), `evidenceCount`, `templateVersion`, `sourceRefs`.
- Units ordered by (`index`, `vectorKey`) byte-wise; `unitIndex` is the 0-based position. Parts
  hold at most `unitsPerPart` lines (default 5,000), so a larger corpus adds parts, not a format.
- **Header** `manifest.json`: `format = scholarchain-embedding-manifest/v1`, `ingestRunId`,
  `graphRunId`, `corpusRunId`, `createdAt`, the descriptor and its `version`, per-index unit counts
  and `IndexSpec`, `parts` (URI, `sha256`, `units`, `bytes`), `unitCount`, `planRejected`,
  `duplicateSkipped`, `sourceOmitted`, the bounds, `corpusInputs` (graph load manifest URIs and
  SHA-256, template versions), `codeVersion`. The SHA-256 of the header bytes (pinning every part)
  is recorded in each attempt's RunLedger header (`manifestSha256`) and in the ingest-run
  registration (§16.5). The runner verifies header and part hashes before any write
  (`HASH_MISMATCH`).
- **Bounds** (configuration, in the header): `maxUnitsPerRun` default 10,000 (Q1,
  human-reported), allowed 1..100,000; above it planning fails `MANIFEST_BOUND_EXCEEDED` and writes
  nothing (never truncated; raising it is a human decision with a cost estimate). `putBatchSize`
  100 (1..500 `[V9]`), `embedBatchSize` 16 (capped by `maxBatchSize`), `maxReceives` 3.
- **Duplicates in one corpus (A10, README :3099).** Same key and identical unit: once,
  `duplicateSkipped`. Same key, any difference: every copy `DUPLICATE_KEY_CONFLICT`. Same key in two
  indexes: `KEY_IN_TWO_INDEXES`. Two keys for one slot: both `DUPLICATE_SLOT_CONFLICT`.
- **One document per slot across runs (O9 cut).** Planning reads only the **newest earlier**
  manifest of the index binding (§16.5, last of `ingestRunIds`) and rejects a unit whose slot maps
  there to another key: `SLOT_KEY_CHANGED` (a template or evidence change goes to a new index
  version, §16.6). Each planned unit of that manifest counts, written or not.

### 16.4 Queue port (H8-3; `embedding.WorkQueue`)

```scala
trait WorkQueue {
  def lease(max: Int): Either[StoreError, Vector[Lease]]   // Lease(batch: UnitBatch, receiveCount)
  def ack(lease: Lease, outcomes: Vector[UnitOutcome]): Either[StoreError, Unit]
  def fail(lease: Lease, error: String, retryable: Boolean): Either[StoreError, LeaseResult]
}                                                           // LeaseResult: Requeued | DeadLettered
```

- `ManifestWorkQueue` (now): batch `n` = ≤ `putBatchSize` consecutive units of one index, fixed by
  the header, so identical in every attempt. Single consumer: the index occupant (§4.5) is the lock.
  On construction it reads the earlier attempts of the same ingest run (§16.5) and their
  `BATCH` steps. `receiveCount` = 1 + the number of earlier attempts in which batch `n` ended
  `FAILED`. A batch `SUCCEEDED` in an earlier attempt is not leased (`batchesResumed`). A batch that
  has failed in `maxReceives` attempts is **dead-lettered**: never leased again in this ingest run,
  its units counted `deadLettered`. A new ingest run re-plans it cheaply (completed units skip).
- **Resume state** lives in the earlier attempts' RunLedger steps and, authoritatively, in the index
  (the `getVectors` check, §16.5). S3 holds only immutable manifests and per-attempt outcome logs.
- **Queue seam in the runner (St13-1).** The runner takes an `IngestQueueFactory` (constructor
  parameter `queues`, default `IngestQueueFactory.manifest`; `EmbeddingCommands.ingest(...,
  queues = ...)`). The factory opens an `IngestQueue` once the header, index checks and
  earlier-attempt history have been read, and before any write. `IngestQueue` is a `WorkQueue`
  plus `specs`, `resumed`, `deadLettered`, `remaining`, `counters` and `close()`, which takes the
  bookkeeping that was hard-coded on `ManifestWorkQueue` out of the runner. Queue counters are
  added to the attempt's counters with the prefix `queue.` (for SQS, `queue.sqs.*`).
- **`aws.SqsWorkQueue`** (built in St13-1; tested only on a stub of the SDK `SqsClient`
  interface, `SqsWorkQueueSuite`).
  - **Message.** `embedding.BatchMessage` is one canonical JSON object:
    `{"batch","format":"scholarchain-embedding-batch/v1","headerSha256","manifestUri"}`. It
    carries no unit text, and the units follow from the header (`ManifestWorkQueue.specs`).
  - **Producer.** `aws.SqsBatchProducer.enqueue(client, queueUrl, manifest, batches, retrier)`
    sends `SendMessageBatch` groups of at most 10 (entry ID `b<n>`). Entries reported failed are
    re-sent, at most 3 sends per group, then `SQS_SEND_FAILED`. A batch that the header does not
    define is `UNKNOWN_BATCH`.
  - **Lease** is `ReceiveMessage` (at most 10, `VisibilityTimeout`, long poll up to 20 s,
    `ApproximateReceiveCount` requested). `receiveCount` is `ApproximateReceiveCount`, and a
    batch is leased at most once per attempt. **Ack** is `DeleteMessage` of the receipt handle.
  - **Heartbeat.** While a lease is held, `ChangeMessageVisibility(visibilityTimeout)` runs every
    `heartbeatSeconds` (default 900 s visibility and a 300 s period) on a daemon scheduler
    (`ScheduledHeartbeats`; tests use a manual one). It stops on ack, fail, release and
    `close()`.
  - **Fail.** If the failure is not retryable, or `receiveCount ≥ maxReceives` (the header
    bound), the batch is **dead-lettered**: `SendMessage` of the same body to the DLQ URL, with
    attributes `scholarchain-error`, `-source-message-id`, `-receive-count` and `-retryable`,
    then `DeleteMessage`, giving `DeadLettered`. Otherwise the result is `Requeued`: the message
    is left in flight and becomes receivable when its visibility lapses.
  - **Release** (a fatal provider error) is `ChangeMessageVisibility(0)`. **SQS cannot release
    without counting a receive.** The receive that leased the batch has already raised
    `ApproximateReceiveCount`, so a released batch comes back with a count one higher than the
    manifest queue would give it.
  - **Duplicates are not processed.** A message for a batch that was acked or dead-lettered in
    this attempt, or `SUCCEEDED` or dead-lettered in an earlier attempt (the ledger history), is
    deleted (`duplicatesDeleted`). A second message for a batch leased in this attempt is neither
    processed nor deleted (`duplicatesSkipped`). Each such receipt counts a receive.
  - **Foreign and malformed messages** (another manifest URI or header SHA-256, a body that is
    not v1, or a batch number the header does not define) are neither processed, deleted nor
    changed. They reappear after the visibility timeout, and each receipt counts toward the
    queue's redrive policy, if Terraform configures one `[U]`.
  - **End of an attempt.** An attempt ends when `remaining` is empty, after `maxEmptyReceives`
    (2) consecutive empty receives, or after `maxReceiveCalls` (100) receives in one `lease`.
    Batches not received are reported `PENDING`, and the attempt is `UNITS_NOT_COMPLETED`. When
    every batch is already resumed, no receive is sent at all, so duplicates from a producer
    rerun stay queued until an attempt receives them or the queue's retention expires them.
  - **Refusals.** `verify` with SQS is refused (`SQS_VERIFY_UNSUPPORTED`: `--verify` uses the
    manifest queue), and so are invalid settings (`INVALID_QUEUE_SETTINGS`).
    `SqsQueueSettings.from(settings)` requires both queue URLs (`QUEUE_NOT_CONFIGURED`).
  - **Concurrency.** A single consumer is still assumed: the index occupant (§4.5) is the lock.
    SQS adds delivery, not parallelism.
- **Decided (H13-15):** `RagCorpusMain ingest --queue sqs` is run by the human in an approved
  ingestion window, under a course embedding-ingest role with SQS grants on the queue and the
  DLQ. The query worker stays on the DynamoDB job claim (§18.2), and there is no SQS interface
  endpoint. The rag CLI flag and the Terraform queue, DLQ and role are other owners' work
  (rag-engineer, infra-engineer).
- Unverified `[U]`: SQS behaviour beyond the documented API (receive-count semantics on
  `ChangeMessageVisibility(0)`, at-least-once duplicates, the long-poll bound). No AWS call was
  made.

### 16.5 Runner (`embedding.EmbeddingIngestRunner`; A3-A15, G1-G3)

Per attempt, in order: verify the manifest (§16.3) → `describeIndex` each index against its
`IndexSpec` (`INDEX_SPEC_MISMATCH`, `INDEX_NOT_FOUND`, §5.2) → index binding check →
**register the ingest run** (m11) → claim each index occupant (§4.5; `loadRunId` = the attempt;
`graphRunId` = the manifest's graph run, so an ingest is a same-run load: transitions 1-3,
`INDEX_HOLDS_OTHER_RUN` and `OCCUPANT_BUSY` unchanged) → `appendLoadRun` of the attempt → append
the ingest run to each binding's `ingestRunIds` → batches → final occupant transition.

- **Ingest-run registration** (existing `ArtifactRegistry.registerRun`, as entity links do, §4.2):
  store instance `S3_VECTORS#<vector bucket>#ingest=run-<ingest uuid>`, sk `RUN#<graphRunId>`,
  `manifestUri` and `manifestSha256` = the header, `fileCount` = parts, `records` = `unitCount`.
  `putIdempotent`, so every attempt of one ingest run finds the same content; ingest runs never
  conflict. Its `loadRunIds` is the list of attempts that `ManifestWorkQueue` reads for resume
  (each attempt's ledger header must carry the same `manifestSha256`, else ignored).
- **Index binding** (new item, pk `S3_VECTORS#<bucket>`, sk `INDEX#<index>`): `graphRunId`,
  `embeddingModel`, `dimension`, `metric`, `ingestRunIds` (append only), `version`. Created
  create-only by the first ingest; another model or dimension refuses the whole index before any
  write (`INDEX_MODEL_MISMATCH`). This is how the stored model is known (§16.7).
- **Per batch, in this order (m6):**
  1. `getVectors(keys)` (calls of ≤ `getBatchSize`, default 100; per-call limit `[U]`). Found with
     equal `textHash` and `embeddingModel`: `SKIPPED_UNCHANGED`, no document write, no embedding
     (A7). Equal key, other `textHash`: `KEY_TEXT_CONFLICT`, never overwritten (G1, A8; keys hash
     the text, so this signals a forged or corrupted vector). Equal key and text, other
     `embeddingModel`: `STALE_MODEL`; the index must be rebuilt as a new index (README :3099).
  2. Documents of the remaining units: `putIfAbsent` (§2.4); same bytes `documentsUnchanged`, other
     bytes `SUMMARY_DOC_CONFLICT` (unit rejected). Documents precede their vectors, so every stored
     `textS3Uri` resolves (G3).
  3. Embedding (`DOCUMENT`) in sub-batches of ≤ `min(embedBatchSize, maxBatchSize)` (Titan: 1);
     §16.1 checks. A non-retryable error fails every unit of its sub-batch `EMBEDDING_REJECTED` (no
     splitting, O9 cut).
  4. Occupant re-check (§4.5, `OCCUPANT_LOST`), then `PutVectors` cut at `putBatchSize` and at 20
     MiB estimated payload (§5.5; 100 vectors of 1,024 floats with metadata ≈ 0.7 MiB). A failed
     call counts as nothing written (§5.5).
- **Retries** (A11): `Retrier` (§7), injected sleeper and seeded jitter. Embedding policy: 5
  attempts, base 200 ms, max delay 20 s, 120 s total; `GetVectors`/`PutVectors`: §7 default.
  Exhausted: units `FAILED` `RETRIES_EXHAUSTED`, the lease `fail`ed retryable. Authorization,
  missing resource, quota and validation errors stop the attempt (`FAIL_FAST`); so do three
  consecutive failed batches.
- **Unit outcomes** (A13): `COMPLETED`, `SKIPPED_UNCHANGED`, `REJECTED(reason)`, `FAILED(reason)`,
  `DEAD_LETTERED`, `PENDING` (not reached), each with `retries` (call retries of its batch) and
  `attempt`; one canonical line per unit in the attempt's `unit-outcomes.jsonl`; rejected and failed
  units also in `rejected-records.jsonl` (§5.3 form).
- **RunLedger (M5, option (b), O9; A6, A14): the Phase 7 contract is unchanged.** pk = the attempt
  run; `RUN` header written by `RunLedger.start` with `manifestUri`/`manifestSha256` of the ingest
  manifest and `stage = embedding-ingest`; header `STARTED → SUCCEEDED | FAILED` once, never
  reopened, no new run state. New **step kind** `StepRef.Batch(S3_VECTORS, n)`, sk
  `STEP#S3_VECTORS#BATCH#<nnnnn>`, with the existing step states and transitions (§4.1): written
  `PENDING` when leased, `RUNNING`, then `SUCCEEDED` or `FAILED` (`lastError` mapped, §7.1);
  attributes `index`, `firstUnit`, `lastUnit`, `receiveCount`, `retries` and the batch's outcome
  counts. Dead-lettered batches get no step in later attempts. `counters` on the header (M of N):
  `unitsPlanned`, `completed`, `skippedUnchanged`, `rejected`, `failed`, `deadLettered`,
  `batchesResumed`, `documentsCreated`, `documentsUnchanged`, `embedCalls`, `embedRetries`,
  `inputTokens`, `inputChars`, `getCalls`, `putCalls`, `putRetries`, `vectorsWritten`. **End
  state (m9):** `SUCCEEDED` only when every unit of the manifest is `COMPLETED` or
  `SKIPPED_UNCHANGED` (in this or an earlier attempt) with no rejection; otherwise `FAILED`, with
  `deadLettered` > 0 when batches were dead-lettered. A crashed attempt stays `STARTED` (a record);
  the human's `abandon-load` releases the occupant, which is the lock.
- **Idempotency** (A12, A15): a rerun of the same manifest is a new attempt; batches `SUCCEEDED`
  earlier are not leased; others go through step 1, so units written before a crash are skipped,
  not re-embedded. `--verify` leases every batch regardless and must report all units
  `SKIPPED_UNCHANGED` with zero embedding and put calls.
- **Load report**: §15 report with the counters, the descriptor, per-index counts, timings (embed,
  get, put milliseconds per batch: README :1478 throughput), rejected-record count, `role =
  DESCRIPTIVE_CONTEXT` for the documents, and **`costAndObjects` (G6, M4)**: S3 objects written by
  kind (summary documents, chunk documents, manifest header, parts, plan-rejected, report objects)
  with bytes; vectors written per index; embedding calls, `inputTokens`, `inputChars`;
  `PutVectors` calls and request bytes; `GetVectors` and query calls. A cost estimate multiplies
  them by configured unit prices (`scholarchain.store.cost.*`, each `{value, status: VERIFIED |
  ASSUMPTION, source}`); every line shows its status, an unconfigured price is `UNPRICED`, and the
  total is labelled an estimate. Known now: Voyage $0.02 per million tokens `[VB]`; S3 Vectors PUT,
  storage and query prices `[V10]` (N. Virginia, §11); Titan price `[NF]` (ASSUMPTION only); S3
  and DynamoDB request prices `[U]`.

### 16.6 The five index schemas for Phase 8 (A20, §4.3, README :1454, :2299-2324)

Filterable keys need no declaration at index creation; only the non-filterable set, name,
dimension and metric are immutable `[V9]`. Terraform has not created the indexes (Phase 7 ran
`fmt`/`validate` only), so **`embeddingModel` becomes filterable now** at no migration cost, and
every query filters on it (§16.7). Non-filterable keys of every index (7; `paper-abstract-v1` 8
with `venueEdgeId`; limit 10 `[V9]`): `chunkCount`, `evidenceCount`, `evidenceRef`, `ingestRunId`,
`templateVersion`, `textHash`, `textS3Uri`. Dimension 1,024 `[VB]`; infra-engineer copies the
`IndexSpec` values into Terraform.

Common filterable keys: `documentType`, `subjectId`, `windowLabel`, `windowStartYear`,
`windowEndYear` (N), `runId` (graph run), `embeddingModel`, `sourceDatasets` (list ≤ 8), and on
chunk units `parentSummaryId` and `ordinal` (N). Required on every vector (A9): `documentType`,
`subjectId`, `windowLabel`, `windowStartYear`, `windowEndYear`, `runId`, `embeddingModel`,
`sourceDatasets`, `textS3Uri`, `textHash`, `evidenceRef`, `evidenceCount`, `templateVersion`,
`ingestRunId` (the ingest run that wrote the vector; documents carry no ingest run, so reruns stay
byte-identical). Vector keys: `ss1:` (68 characters) or `ch1:` (68).

| Index | Subjects (`subject` is the first), `documentType` | Extra filterable keys |
|---|---|---|
| `researcher-profile-v1` | `RESEARCHER`, every window; `researcher-profile` | `researcherId`, `communityId`, `topicIds` (≤ 5), `institutionIds` (≤ 3) |
| `collaboration-community-v1` | `COMMUNITY` (≥ 5 members in every window, O7); `collaboration-community` | `communityId` (no dominant topic: gap kept, O7) |
| `paper-abstract-v1` | `WORK`; `paper-abstract` (Phase 7 value; holds the compact summaries, H8-4) | `workId`, `year`, `venueId`, `topicIds`, `source` |
| `collaboration-path-v1` | `PATH`; `collaboration-path` | `startResearcherId`, `endResearcherId`, `pathLength` |
| `topic-institution-summary-v1` | `TOPIC` (`topic-summary`), `INSTITUTION` (`institution-summary`, D8-1) | `topicIds` (topic: the subject), `institutionIds` (institution: the subject) |

Each `documentType` maps to exactly one subject type. README metadata coverage: vector key,
researcher or community ID, window, topic or institution IDs, document type, source dataset
(`sourceDatasets`), model version (`embeddingModel`), text hash, run ID (`runId`, `ingestRunId`).

**CLASSIC filterable budget, worst case** (compact JSON, keys sorted, the validator's measure; the
service's own measure is `[U]`). Assumed lengths: single IDs 68 characters (`sr1:`, `ss1:`), list
elements 69 (`tpf1:`, `inf1:` hashed forms), `run1:` 41, 8 datasets of the longest name
(`semantic_scholar`, an upper bound), a 96-character model string, `ordinal` 999. Bytes per entry:
`communityId` 85, `documentType` 36, `embeddingModel` 116, `institutionIds` 235, `ordinal` 14,
`parentSummaryId` 89, `researcherId` 86, `runId` 52, `sourceDatasets` 171, `subjectId` 83,
`topicIds` 373, `windowEndYear` 21, `windowLabel` 27, `windowStartYear` 23 (each entry counted with its comma,
R-D8-2 NIT-3; sum 1,411), less the last entry's comma, plus the 2 braces: **1,412 bytes ≤ 2,048**, recomputed and pinned
by S8-1 (`VectorValidationSuite` "S8-1 worst case"); the validator still measures every vector.

**Migration.** A change of model, dimension, metric or non-filterable keys, or a
`SLOT_KEY_CHANGED`, means a new index name (`-v2`: new `IndexSchemas` entry and Terraform resource)
or a new bucket; the old binding is never rewritten, and deleting the old index is the human's
(B-25). Configuration maps each logical index to its physical name.

### 16.7 Retrieval port for Phase 9 (§4.4, A16-A19, G3, G5; `embedding.SemanticRetrieval`)

- `search(SearchRequest(index, queryVector, queryModel: EmbeddingModelDescriptor, filters, topK))`.
  `SearchFilters` (names shared with rag, O9): `subjectId`, `researcherId`, `communityId`,
  `windowLabel` or a year range (overlap on `windowStartYear`/`windowEndYear`), `topicIds` and
  `institutionIds` (lists; any-of via `$in`), `documentType`, `sourceDataset` (on
  `sourceDatasets`). Each is accepted only if filterable on that index (`FILTER_NOT_SUPPORTED`).
  `topK` 1..100 (`TOPK_OUT_OF_RANGE`). That `$in` on a list-valued key matches elements is `[U]`
  (the fake implements "contains"; `S3VectorsIT` checks it).
- **Model compatibility.** The stored model comes from configuration
  (`scholarchain.store.vectors.indexes.<index>.embedding-model`, `graph-run-id`), checked at start
  against the index binding (§16.5) when the registry is reachable. `queryModel.version` ≠ bound
  version: `MODEL_MISMATCH` before any call; wrong length: `DIMENSION_MISMATCH`. The query text is
  embedded with purpose `QUERY` (rag). Every query adds `embeddingModel $eq <version>` and
  `runId $eq <graph run>`; every hit is checked again (`STALE_MODEL_IN_RESULT` fails the search).
- `SearchHit(index, key, distance, score = 1 − distance (cosine; definition `[U]`), subjectId,
  subjectType (derived from `documentType`), documentType, window, typed filter metadata,
  textS3Uri, textHash, evidenceRef, evidenceCount, embeddingModel, graphRunId, role =
  DESCRIPTIVE_CONTEXT)`, ordered by distance, then key.
- `fetchText(hit)`: `S3Uri.parse`, `getObject` with a size bound (1 MiB, `DOCUMENT_TOO_LARGE`),
  decode, recompute the text hash (`TEXT_HASH_MISMATCH`), recompute `ss1:` or `ch1:` from the
  document's stored inputs and compare with the key (`DOCUMENT_KEY_MISMATCH`); absent:
  `DOCUMENT_NOT_FOUND`. Returns `SemanticDocument(key, text, evidenceIds, templateVersion,
  graphRunId, subject, window, role = DESCRIPTIVE_CONTEXT)`; a chunk returns its parent's evidence
  IDs (read through `evidenceRef`).
- **No exact metric leaves this port as authoritative** (G5): `metricsUsed` values are not
  returned; scores are similarity, never evidence of an edge, count, path, component or bridge.
  Document text is untrusted descriptive text (titles come from sources; printed numbers are not
  citable as metrics, m10). Phase 9 reads metrics from DynamoDB or Neptune.

### 16.8 S3 exact-search fallback (Q2, ruling O4)

An `S3ExactVectorStore` would implement `VectorStore` over ordinary S3: per index, vectors and
metadata in run-scoped shard objects under `{root}/semantic-context/type=exact-index/index=<name>/`
(put-if-absent), `query` a brute-force cosine scan with the same filters, `topK` and ordering, and
`describeIndex` the spec stored with the shards. Selected only by
`scholarchain.store.vectors.mode = s3-exact` (default `s3vectors`); the mode is recorded in the
manifest header, every ledger header, every report and every hit (`backend`), and the retriever
refuses a mode that differs from the binding. Never chosen automatically. Not built in S8-1 unless
the order finishes early or a restriction is observed (O4).

### 16.9 Phase 7 deferred NITs (human-gate §5a; all local, all fixed in S8-1 after compilation)

| NIT | S8-1 change (done) | Test |
|---|---|---|
| R-P7-2 NIT-1 | Service code sanitised (`IssueCodes.clean`: `[A-Za-z0-9._:-]`, ≤ 128) wherever it enters `StoreError.message` (`AwsErrors`, `S3VectorsStore`, `Retrier`); §7.1 wording corrected. | `AwsErrorsSuite`, `RetryPolicySuite` "NIT-1 (S8-1)" |
| R-P7-2 NIT-2 | No code change (the filter was already right); tests pin the negative cases at `priorLoads` level. | `NeptuneLoaderSuite` two "NIT-2 (S8-1)" cases |
| R-P7-2 NIT-3 | A running or completed recorded load whose status has no `sourceUri` is never adopted and never resubmitted over: `AMBIGUOUS_LOAD` (as reconciliation, §14 item 22). | `NeptuneLoaderSuite` "NIT-3 (S8-1)" |
| R-P7-3 NIT-4 | Edge decode errors kept; while any edge failed to decode, a mention without a decoded edge is not also rejected `MENTION_WITHOUT_RESOLVES_TO` (its edge may be the undecodable one; the row has no readable `fromId`); counted `mentionEdgeCheckDeferred`. | `EntityLinkLoaderSuite` "NIT-4 (S8-1)" |
| R-P7-3 NIT-6 | Entity-link items written with `schemaVersion` 2; readers accept 1 and 2, other values `CORRUPT_ITEM`. | `EntityLinkCacheSuite` "NIT-6 (S8-1)" |
| R-P7-3 NIT-7 | `status --store dynamodb --graph-run <g>` prints the entity-link `RUN#` state, load count and version. | `StorageLoadMainSuite` "NIT-7 (S8-1)" |
| R-P7-4 NIT-A | `INVALID_ENTITY_LINK` detail names an off-contract evidence ID by `sha256=<16 hex>`, never the ID. | `EntityLinkLoaderSuite` (`INVALID_ENTITY_LINK` case) |
| R-P7-4 NIT-B | "Nothing written" asserted for `MANIFEST_NOT_FOUND`. | `EntityLinkLoaderSuite` (absent manifest case) |

Stays open: retiring `VectorLoader` (needs test-engineer to migrate T7, §16.1); none of the eight.

### 16.10 CLI (A1, H8-5, m5)

`StorageLoadMain` subcommands after S8-1, exactly: `verify`, `status`, `load-dynamodb`,
`load-entity-links`, `load-neptune`, `load-vectors` (still refuses, exit 2), `abandon-load`
(Phase 7), plus two new read-only ones: `embedding-status --ingest-run <i> --graph-run <g>`
(registration, attempts, ledger counters, bindings) and `verify-embedding-manifest --manifest
<uri>` (header and part hashes, bounds, counts); both require `--config` and `--profile`, as
`status`. Planning and ingestion need rag's corpus and embedder, so they are
**library entry points**, not `StorageLoadMain` subcommands: `cli.EmbeddingCommands.plan(request,
units, stores, profile, confirmRun)` and `.ingest(manifestUri, embedder, stores, verify,
attemptRunId, profile, confirmRun, prices)` (§16.0 item 16; rag's `--manifest`, `--verify`,
`--confirm-run` = graph run, `--profile`, R-D8-2 MINOR-3), called by rag's
`RagCorpusMain` (`build-corpus`, `dry-run`, `ingest`, RAG.md §9). `EmbeddingCommands` holds the
refusals: any AWS-writing call requires a profile and a `confirmRun` equal to the graph run (exit 2
otherwise, as Phase 7), and refuses an `offline-test` descriptor with a profile. Tests use a wiring
that fails if a client is built. No command creates, resizes or deletes an index or bucket.
**Storage has no dry run** (O9 cut): rag's `dry-run` calls the same entry points with storage's
in-memory fakes and its own local file reader.

### 16.11 Test plan for S8-1 (prompt §6 cases owned by storage)

Fakes and hand-checkable literals only; `RequiresAws` suites written, not run (H8-5).

**As built (S8-1).** The planned suites were merged: `CorpusUnitValidationSuite`,
`EmbeddingManifestSuite` and `EmbeddingPlannerSuite` are one `EmbeddingPlannerSuite`;
`ManifestWorkQueueSuite` is the first case of `EmbeddingIngestRunnerSuite`; the `EmbeddingCommands`
refusals and the two subcommands are `EmbeddingCommandsSuite`. Not written: the canonical
header SHA-256 as a literal (the suite checks byte-identical parts and header SHA-256 across two
plans instead), the 20 MiB put cut in the runner (§16.0 item 17), `KEY_IN_TWO_INDEXES` (item 8),
"attempts with another `manifestSha256` ignored" in the queue (covered by the runner's history
filter, untested), `FakeVectorStoreSuite` list `$in` (the retrieval suite exercises it), and the
`S3VectorsIT` additions. `IndexSchemasSuite` and `VectorSuites` were migrated deliberately: 7/8
non-filterable keys, `sourceDatasets` and `ingestRunId` in the researcher key set, 34 extra keys
for the 51-key case; `VectorLoaderSuite` needed no change (ingestRunId = graph run).

- `EmbeddingDescriptorSuite`: Titan and Voyage version strings as literals; each validation
  failure; 96/97 characters; `EmbedResult` token and character counts.
- `CorpusUnitValidationSuite`: every §16.2 reason; chunk substring in code points (a non-BMP
  character before the chunk), overlap accepted, trimmed or prefixed text rejected; missing
  institution, abstract, venue or `source` omit keys and are counted, not rejected; missing source
  references rejected.
- `EmbeddingManifestSuite`: canonical lines and header SHA-256 as literals (`corpusRunId` present);
  part split; `MANIFEST_BOUND_EXCEEDED` writes nothing; keys never overwritten; round trips;
  `textS3Uri` → `S3Uri.parse` → same object; chunk document holds every `ch1:` input.
- `EmbeddingPlannerSuite`: duplicates (once; conflict both; two indexes; slot); `SLOT_KEY_CHANGED`
  against the newest earlier manifest only; malformed metadata before any write; vector-key
  stability (same corpus twice, byte-identical parts); worst-case filterable size 1,412.
- `ManifestWorkQueueSuite`: lease order, fixed composition, `receiveCount` from earlier attempts,
  `batchesResumed`, dead letter after `maxReceives` failed attempts, attempts with another
  `manifestSha256` ignored.
- `EmbeddingIngestRunnerSuite`: first run counters literal; rerun with zero embed and put calls;
  `--verify` all skipped; skipped units write no document; changed content (new key, old kept);
  `KEY_TEXT_CONFLICT`; `STALE_MODEL`; `INDEX_MODEL_MISMATCH`; `INDEX_SPEC_MISMATCH`; other-run
  occupant; `OCCUPANT_LOST`; registration before `appendLoadRun`; `SUMMARY_DOC_CONFLICT`; put
  batches at 500 and at 20 MiB; retry limits with zero real sleep and recorded retry counts;
  non-retryable embed error fails its sub-batch; crash after batch 2, then a second attempt with a
  literal embed-call count; one ledger key per attempt, header never reopened, `BATCH` steps with
  existing states; `FAILED` with `deadLettered` > 0; `FAIL_FAST`; each §16.1 embedding check;
  `costAndObjects` counts literal, `UNPRICED` and `ASSUMPTION` labels.
- `SemanticRetrievalSuite`: `MODEL_MISMATCH`, `DIMENSION_MISMATCH`, `STALE_MODEL_IN_RESULT`; every
  `SearchFilters` field per index and `FILTER_NOT_SUPPORTED`; `topK` 0, 1, 100, 101; mandatory model
  and run filters present; fetch round trip for a summary and a chunk, tampered text
  `TEXT_HASH_MISMATCH`, missing document, key mismatch, size bound; no `metricsUsed` value in any
  result; `subjectType` derived; `role = DESCRIPTIVE_CONTEXT`.
- Updated: `RunLedgerSuite` (`BATCH` step kind), `IndexSchemasSuite`, `VectorSuites`,
  `FakeVectorStoreSuite` (list `$in`), `VectorLoaderSuite` (§16.1 list), `StorageLoadMainSuite`
  (the two new subcommands; `EmbeddingCommands` refusals), and the §16.9 NIT suites. `S3VectorsIT`
  gains list-filter and `GetVectors` metadata checks (not run). Cross-module integration is
  test-engineer's (`tests/**`).

## 17. Phase 9 runtime reads (S9-1, repaired by S9-2; design as built)

Status: implemented and tested on the `testkit` fakes only (no AWS call, no network, no
Terraform). Sources: work order S9-1 (decision register S1, S3; human-retained safeguard 1), README
Phase 9, CONTRACTS.md §5.14, §5.15, §5.17 (D9-1, D9-2). Storage adds only reads and the audit store
that the runtime needs; no answer synthesis, no verification logic, no HTTP. Work order S9-2
repairs review R-C9 (M1, storage side of M2, m2, m6, m7, m8, n1, n2) and adapts to the D9-2 core
contracts; each change is marked "S9-2" below.

### 17.1 What was added (package and entry points)

- `graph.RuntimeCypher`: the Phase 9 openCypher templates E1-E3, N1-N3, A1, W1, W2 (§17.3) with
  `CandidateCap` variants and decoders; `testkit.FakeCypher.registerRuntime` evaluates each of them
  on `FakeGraph` (called by `FakeCypher.register`).
- `runtime.GraphTableReader` and `runtime.GraphTableSources`: per-window Phase 6 tables read from
  the graph run's `S3` load manifest (§17.6); `parquet.ParquetGraphTables.sources` is the
  production row reader.
- `runtime.ExactRankings` (`RankingRequest` → core `RankingRecord`, since S9-2; `evidence` →
  `RANKING` `EvidenceItem`), `runtime.ActiveGraphRun` (§17.2).
- `runtime.GraphAnalyticsReads` (§17.4-§17.6); `pathEvidence` returns `PathEvidenceRead` (S9-2).
- `repo.ResearcherMetricCache.getMany` (`MetricBatch`, `MetricHit`) (§17.7).
- `repo.QueryAudits` (§17.8).
- `testkit.RuntimeFixture` (builder) and `testkit.FakeGraph.seedVertex`/`seedEdge` (§17.9).
- D9-1 repair: `StorageFixtures.answerResponse` now uses `VerificationStatus.Verified` with one
  `DIRECT_COLLABORATION` `ClaimAssertion` (a `VERIFIED` claim needs one, CONTRACTS.md §7.3).
- D9-2 repair (S9-2): the fixture answer sets `reasonCodes` and `abstained` (required on read), and
  its bundle (`StorageFixtures.answerBundle`) holds a `COAUTHOR_EDGE` item
  (`coauthorEdgeEvidence`, the canonical researcher pair as `graphPath`) that the
  `DIRECT_COLLABORATION` assertion cites (R-C9 n2), so `answerAgainstBundle` accepts it.

### 17.2 Exact rankings (safeguard 1, decision S3)

`ExactRankings(tables, graph: Option[GraphQuery], metricCache, metricTableName, candidateCap)`;
`rank(RankingRequest(metric, windowLabel, filter: Option[EligibilityFilter], limit))`. The graph
run is the reader's (`tables.graphRunId`); the runtime takes it from the registry's `ACTIVE` item
(`ActiveGraphRun.of(registry, store)`, `NO_ACTIVE_RUN` when absent; only `StorageLoadMain
activate` sets `ACTIVE`, §4.5 "Activation").

- **Unfiltered:** the candidates are every `ResearcherMetricsV2` row of the window, read from the
  run's `metrics/type=researcher-collaboration/window=<w>/` files listed in the `S3` load manifest.
  The manifest's `records` counts give the eligible-set size before any download; above the cap
  the result is `complete = false`, `evaluated = 0`, no rows.
- **Filtered (topic, venue, institution):** the filter is a core `EligibilityFilter` whose
  `resolvedId` must be set (`FILTER_NOT_RESOLVED`; resolution and its ambiguity are §17.4). The
  complete eligible set comes from E1-E3 (one row beyond the cap shows overflow: `complete =
  false`, `eligibleSetSize = None`, `evaluated = 0`, no rows); every eligible researcher's metrics
  are then read with `getMany` (§17.7). Without a graph: `GRAPH_UNAVAILABLE`.
- **Excluded researchers (S9-2, review R-C9 M1; core `RankingExclusion`).** Every eligible
  researcher without a row is listed in `excluded` (sorted by ID) with its reason, and a consumer
  must disclose it:
  - `MISSING_METRIC_RECORD`: eligible but without a metric record for the run and window. The
    researcher was not evaluated, so the ranking is **incomplete**: `complete = false`,
    `incompleteReason = MISSING_METRICS`, no rows and no ties (rag maps it to
    `RANKING_INCOMPLETE`). S9-1 returned `complete = true` and silently dropped them.
  - `NO_METRIC_VALUE`: the record exists but has no value for the ranked metric (no coreness, no
    bridge score). The researcher was evaluated and is not rankable under this metric; the
    ranking stays **complete** over every researcher that has a value and carries the exclusion
    (the "explicit, carried exclusion" option of the work order; core allows it in a complete
    ranking, CONTRACTS.md §5.17).
  - The unfiltered source has no missing records by construction (the candidates are the table's
    rows); its manifest count must equal the rows read (`RECORD_COUNT_MISMATCH`).
- **Order and ties (S9-2, R-C9 m8):** each value is first rendered to its canonical `valueText`
  (core `Rankings.render`: `DECIMAL` with 4 decimals or `INTEGER`), then ordered by that value as a
  `BigDecimal` descending, then researcher ID ascending (byte-wise UTF-8): a total order. Two raw
  values that differ only below the rendered scale (0.50001 and 0.50004 → `0.5000`) tie and are
  ordered by ID; the raw double never decides. `position` is the place in the order, `rank` the
  competition rank (1 + the number of strictly greater canonical values). `tiesAtCut` lists the
  researchers beyond `limit` (1..100) whose canonical value equals the last row's (positions
  continue).
- **Result type (S9-2, R-C9 M2):** `rank` returns the core `RankingRecord` (schema version 1),
  never a storage-only shape; the S9-1 types `ExactRanking`, `RankedResearcher` and
  `SourceRecordRef` are removed. Before returning, the record is checked with the core
  `RuntimeValidators.rankingRecord` (`INVALID_RANKING_RECORD` otherwise).
  `ExactRankings.evidence(record, provenance)` wraps it with core `RankingEvidence.item` (text = the
  canonical line JSON, `sourceUri` = its content address) and checks the item with the core
  `EvidenceItem` validator (`INVALID_RANKING_EVIDENCE`).
- **Recorded:** metric, window label, graph run ID, metric policy version (all candidates must
  share one: `POLICY_MISMATCH`), for `BRIDGE_SCORE` the `bridgeMeasure` (`MEASURE_MISMATCH` when
  records disagree; `ExactRankings.DefaultBridgeMeasure` = `PARTICIPATION_COEFFICIENT`, the Phase 6
  `metrics.bridge-score-measure`, when no evaluated record carries a bridge score, because core
  requires the field on every `BRIDGE_SCORE` ranking), `eligibilityFilter` (kind, the user's text,
  the resolved ID), source (`S3_WINDOW_TABLE` or `NEPTUNE_ELIGIBILITY_DYNAMODB_METRICS`), cap,
  limit, eligible-set size, evaluated count, completeness and reason (`CANDIDATE_CAP_EXCEEDED`,
  `MISSING_METRICS`), `excluded`, and per row a core `RankingSourceRef` (store, location, key,
  SHA-256: the manifest file path and its SHA-256, or the DynamoDB table, key and
  `contentSha256`) plus the record's provenance `sourceRecordIds`. A candidate repeated for one
  researcher is `DUPLICATE_RECORD`.
- **Whole-window only:** `metricScope` is always `WHOLE_WINDOW`; nothing in the port can label a
  value filter-restricted. A topic-selected researcher's breadth counts all their window works
  (tested).
- **Rankable metrics:** exactly core `Rankings.RankableMetrics` (S9-2: storage checks membership
  first): P, C, T, A, M, W, `BRIDGE_SCORE` (the metric record's bridge score, one name per ranking;
  the measure is in `bridgeMeasure`), coreness. `JOINT_PUBLICATION_COUNT`, `SHORTEST_PATH_LENGTH`,
  `COMPONENT_ID`, `COMMUNITY_ID` are refused (`UNSUPPORTED_RANKING_METRIC`). `valueText` is
  `Rankings.render` (`DECIMAL` for A and the bridge score, `INTEGER` otherwise).
- **Cap:** configurable 1..5,000 (`ExactRankings.DefaultCandidateCap` 5,000). An incomplete result
  never carries rows, so it cannot be presented as a ranking; rag maps it to
  `RANKING_INCOMPLETE`.
- **Limitation: the cap bounds every exact ranking (S9-2, review R-C9 m7; behaviour unchanged).**
  With the maximum cap of 5,000, an unfiltered ranking of a window with more than 5,000
  researchers, or a filtered ranking whose eligible set (a broad topic, venue or institution) has
  more than 5,000 researchers, is always `complete = false` (`CANDIDATE_CAP_EXCEEDED`) and has no
  rows. e301 stays below the cap (at most 2,105 researchers per window `[P6]`), but a full-dataset
  graph run would not: full-dataset unfiltered rankings and broad filtered rankings would be
  incomplete and unanswerable as rankings. Raising the cap means reading more than 5,000 metric
  records per question (S3 rows, or that many `GetItem` calls for a filtered ranking); a
  precomputed per-window ranking table (a Spark output) or a DynamoDB window partition (above)
  would remove the limit. Neither is designed or approved; this is recorded, not fixed.

**Source choice and cost (no `Scan`).** `ResearcherMetricCache` is keyed by researcher, so "every
row of a window" would need a `Scan` or a new index; neither is used. The unfiltered ranking reads
the window's Parquet table instead: e301 has at most 2,105 researchers per window and 5,483 rows
in 40 files (2.46 MB) over five windows `[P6]`, so one window is at most a few files of well under
1 MB, read once per reader and cached (the run is immutable). Cost: S3 `GET` requests per file
plus transfer inside the Region; no DynamoDB reads. A filtered ranking reads only the eligible
researchers: one Neptune query (E1-E3) and at most `cap` eventually consistent `GetItem` calls
(§14 item 40), so a topic with 50 eligible researchers costs 50 small reads. Alternatives not
taken: a DynamoDB window partition (`WINDOW#<run>#<w>` items written by `MetricCacheLoader`; a
loader and table-design change with twice the items) and computing filtered eligibility from the
S3 `edges/` tables (every `AUTHORED` and `HAS_TOPIC` row of the run per question). Neptune absent
or stopped: unfiltered rankings still work; filtered ones return `GRAPH_UNAVAILABLE`.

### 17.3 Templates (§3.6 rules)

Constants in `RuntimeCypher`; values only as parameters (strings, integers, lists of strings),
one canonical JSON line; every element that carries `runId` is filtered by it; literal `LIMIT`
only, one row beyond each bound; no `SKIP`. Window years are integer parameters from the parsed
window label (`TimeWindow.parse`), compared with the `Work.year` property.

- E1 `EligibleByTopic(cap)`: researchers with an `AUTHORED` work in the window that `HAS_TOPIC` one
  of `$topicIds`. E2 `EligibleByVenue(cap)`: the same over `PUBLISHED_IN` `$venueIds`. E3
  `EligibleByInstitution(cap)`: researchers `AFFILIATED_WITH` one of `$institutionIds` that have an
  `AUTHORED` work in the window (Phase 6 affiliations are undated: SPARK.md, `AFFILIATED_WITH`
  has no `year`). `RETURN DISTINCT id(r) … ORDER BY researcherId LIMIT cap+1`, caps 100, 1,000,
  5,000; at most 20 filter IDs, each of the filter's ID kinds (core `RuntimeValidators.filterKinds`).
  Every matched vertex and edge carries `runId = $runId`, including the filter vertex (`t`, `v`,
  `i`: Topic, Venue, Institution; S9-2, review R-C9 m6), so a filter entity of another graph run
  never selects anyone. `RuntimeCypherSuite` checks each `(x:Label)` and `[x:TYPE]` of every
  template's `MATCH` line for its own `x.runId = $runId`, not only the substring.
- N1-N3 `TopicsByName`, `VenuesByName`, `InstitutionsByName`: `toLower(n.name) = $name`, `LIMIT 26`
  (bound 25).
- A1 `ResearcherAffiliations`: institutions of a researcher with the `AFFILIATED_WITH` edge ID,
  `LIMIT 51` (bound 50).
- W1 `ResearcherWorks`: works of a researcher in the window with `w.teamSize AS authorCount`,
  `LIMIT 101` (bound 100). W2 `WorksById`: up to 20 work IDs (`maxTeamWorkIds`), `LIMIT 20`.
- Researcher candidates by normalized name: **not added**; the `EntityLinkCache` `name:` keys
  (§4.2) serve them (`EntityLinkCache.lookup(EntityLink.nameKey(raw), run)`).
- Errors: invalid IDs, run, window, cap, name (`INVALID_*`); a bound passed
  (`RESULT_BOUND_EXCEEDED`); a service query bound is `QUERY_BOUND_EXCEEDED` from the adapter, never
  retried (§3.6).

### 17.4 Filter-name resolution

`GraphAnalyticsReads.resolveFilter(kind, text)`: the lookup form (`RuntimeCypher.nameKey`: NFC,
trimmed, inner whitespace collapsed to one space, `Locale.ROOT` lower case; blank, longer than 200
characters or with a control character is `INVALID_FILTER_NAME`) is compared with
`toLower(n.name)`. Every match is returned with its ID, in ID order: one is `RESOLVED`, two or more
`AMBIGUOUS` (never resolved silently; `eligibilityFilter` is then `None`), none `NOT_FOUND`. More
than 25 matches is `RESULT_BOUND_EXCEEDED`. A stored name with a double space does not match its
collapsed form (the server does not normalize); this is deliberate and tested.

### 17.5 Identity disambiguation

`affiliations(researcherId)` (A1). Candidates by name come from the `EntityLinkCache` (§4.2).

### 17.6 Graph analytics reads (`GraphAnalyticsReads`) and their sources

- S3 Phase 6 tables (`GraphTableReader`, cached per table and window): `community` (core
  `CommunityMembership`, with `communitySize`), `component` (`ComponentMembership`, with
  `componentSize`), `coreness` (`Coreness`), `bridges` (every `BridgeMetric` of the researcher: the
  measure name and `definitionRef`), `crossCommunityEdges(communityId, window, limit 1..100)` (rows
  ordered by joint publication count descending, then the other community; `total` and `complete`;
  the bound is its own constant `RuntimeCypher.MaxCrossCommunityEdges`, S9-2 n1),
  `pathEvidence(source, target, window)` (the precomputed `pe1:` record of the pair, or of the
  reversed pair; `None` when Phase 6 computed neither). Since S9-2 (review R-C9 m2) it returns
  `PathEvidenceRead(requestedSourceId, requestedTargetId, row, reversed)`: `row` is the stored
  record unchanged (its source, target, `researcherIds` and `pathId` keep the stored direction,
  which is the direction of any `GRAPH_PATH` evidence and of `PATH_LENGTH`/`PATH_HOP` hop indices,
  core §5.17), and `reversed = true` says the stored record is for the reversed pair.
  `researcherIdsFromRequestedSource` gives the path in the asked order for display only. Hop
  indices are never silently reversed. Every row is returned as a `TableRow` with
  its manifest file and SHA-256. Why S3: these records exist only as Phase 6 Parquet; neither
  DynamoDB nor Neptune holds them (§3.3, §4.6), and loading them into a store needs a new loader
  and table design.
- Neptune: `researcherWorks` (W1) and `works` (W2) give the **total author count** of each work
  (`Work.teamSize`, the number of author positions), kept distinct from M_r = authors − 1;
  `affiliations` (A1); `resolveFilter` (N1-N3).
- `GraphTableReader` checks: the table's files are the manifest files under core
  `GraphLayout.dir(root, family, type, window, run)`; more rows than `maxRows` (default 50,000, from
  the manifest counts) is `RESULT_BOUND_EXCEEDED` before any download; every row decodes with the
  core codec and passes the core validator (`INVALID_RECORD`), carries the manifest's run
  (`GRAPH_RUN_MISMATCH`) and the requested window (`WINDOW_MISMATCH`); row count per file equals
  `LoadFile.records` (`ROW_COUNT_MISMATCH`). Production rows go through `ParquetRows.downloader`,
  which re-checks each file's SHA-256 against the manifest. The caller reads and verifies the
  manifest first (`ManifestReader`, marker and hashes, §2.4).

### 17.7 Batch metric read

`ResearcherMetricCache.getMany(researcherIds, graphRunId, windowLabel, bound = 1000)`: distinct
IDs in byte-wise order, one eventually consistent `GetItem` each (retried by the `Retrier`), refused
before any read above `bound` (1..5,000, `RESULT_BOUND_EXCEEDED`); invalid ID, run or window are
`INVALID_*`. Each item is hash-checked (`CONTENT_HASH_MISMATCH`) and must hold the requested
researcher, window and run (`CORRUPT_ITEM`). Researchers without an item are in `missing`.
`BatchGetItem` is not used (§14 item 40), so the `KeyValueTable` port is unchanged (an abstract
method would break the implementations outside storage, for example in `tests/**`).

### 17.8 Audit persistence

`QueryAudits` stores core `QueryAuditRecord` as an item type of the existing `QuerySession`
table (§4.3): `pk` `AUDIT#<qp1:…>`, `sk` `AUDIT`, attributes `record`, `contentSha256`,
`schemaVersion`, `runId` (the runtime request run), `provenanceIds`, `itemType` `QUERY_AUDIT`,
`queryId`, `answerId`, `graphRunId`, `answerSha256`, `recordedAt`. `put` validates with the core
validator and uses `putIdempotent` (§4, the DynamoDB form of §2.4): same record `Unchanged`, a
different record for the same query `Conflict(CONTENT_CONFLICT)`, never overwritten. `get(queryId)`
is one strongly consistent `GetItem`, hash-checked and validated. No TTL. No new table; the runtime
role needs `dynamodb:PutItem` and `dynamodb:GetItem` on the `QuerySession` table, which the plan and
answer items already need; if the Terraform policy restricts leading keys, the `AUDIT#` prefix must
be allowed. Runtime IAM is deferred to the AWS window with AG-10 (decision S2); no Terraform was
edited.

### 17.9 Offline wiring (`testkit.RuntimeFixture`)

`RuntimeFixture.builder()` declares researchers, works (title, year, author list, topics, venue),
topics, venues, institutions, affiliations, windows, optional community groups and the path pairs;
`build()` derives per window the coauthor edges, every `ResearcherMetricsV2` (P, C, T, A, M, W,
`maxTeamWorkIds`), components, communities (default: the components), cross-community edges, the
three bridge measures, coreness (peeling) and `PathEvidence` (shortest path within 3 hops, smallest
researcher-ID list), validates each record with its core validator, and loads them into a
`FakeGraph` with `FakeCypher`, a `FakeKeyValueTable` metric cache, an in-memory `S3` manifest with
`GraphTableSources`, and a `QuerySession` fake. The fixture gives `tables()`, `metricCache`,
`rankings(cap, withGraph)`, `analytics(withGraph)`, `audits`, `metric(r, w)`. Placeholder IDs:
`researcherId(n)`, `workId(n)`, `topicId(n)`, `venueId(n)`, `institutionId(n)`. The scenario in
`RuntimeReadsSuites.scala` builds a window whose global top 3 by coauthor breadth holds no
researcher of the filtered topic.

### 17.10 Verified only on fakes

Everything in §17: the templates have run only on `FakeCypher` (its semantics are the design's
assumptions, §14 items 37-39), the S3 tables only through in-memory `RecordSource`s (no Parquet
file was read by `ParquetGraphTables`), and `getMany` and `QueryAudits` only on
`FakeKeyValueTable`. `NeptuneIT` does not yet run E1-E3, N1-N3, A1, W1 or W2; adding them is a
follow-up before any live use. (Since St13-1, `LiveGraphRunSuite` reads real Parquet
researcher-metrics files through `ParquetGraphTables`, §17.11.)

### 17.11 Opening the live graph run (`runtime.LiveGraphRun`, St13-1)

`LiveGraphRun.open(registry, objects, retrier, graphRoot, stores, checkRunId, downloadParent =
/tmp, maxRows = 50000, sources = ParquetGraphTables.sources, consistentWith = Vector())` composes
the existing pieces. It writes no store. It fails closed, in this order:

1. **Active run.** `ACTIVE` of `stores.activeStore`, which is `DYNAMODB#<table prefix>` (the
   metric cache's `ACTIVE`, §4.2 and §15.2). Absent is `NO_ACTIVE_RUN`. Each store in
   `consistentWith` must name the same run (`ACTIVE_RUN_MISMATCH`, or `NO_ACTIVE_RUN`), for
   example `NEPTUNE#<cluster resource ID>`, which the caller passes when it knows the ID. The
   active store's `RUN#` entry must be `LOADED` (`RUN_NOT_LOADED`).
2. **Manifest URI.** The `RUN#<run>` registration of `stores.tablesStore`, which is
   `DYNAMODB#<prefix>-entity-link-cache`. The entity-link loader is the only loader that
   registers the `S3` load manifest (§4.2), and §4.2 already requires the runtime to check that
   entry. The entry must exist (`TABLES_NOT_REGISTERED`) and be `LOADED` (`RUN_NOT_LOADED`), and
   its `contentSha256` must match the registration fields
   (`ArtifactRegistry.registeredRun`, `CONTENT_HASH_MISMATCH`).
3. **Manifest.** `ManifestReader` with target `S3`. The SHA-256 of the bytes must be the
   registered one (`MANIFEST_SHA_MISMATCH`), the manifest's run must be the active one
   (`GRAPH_RUN_MISMATCH`), and its policy version must be the registered one
   (`POLICY_VERSION_MISMATCH`).
4. **Verification.** `S3ManifestVerifier` (marker, sizes and hashes, one streamed `GetObject`
   per manifest file at startup) must reject nothing (`MANIFEST_VERIFICATION_FAILED`, which names
   up to 5 reasons). `checkRunId` is the caller's startup run ID; it names the check in rejected
   records.
5. **Windows** are derived, not configured. They are the distinct `window=<label>` segments of
   the manifest's `metrics/type=researcher-collaboration/` files under core `GraphLayout.dir`.
   Only valid `TimeWindow` labels count (`all` and the windows of other tables do not), ordered
   by start year, then end year. None is `NO_WINDOWS`. The policy version is
   `manifest.policyVersion`.
6. **Download directory.** A new temporary directory under `downloadParent` (`/tmp`, the only
   writable path of the runtime task; `LOCAL_WRITE_FAILED`). The `GraphTableReader` reads through
   `sources` (production `ParquetGraphTables.sources`, whose downloader hash-checks every file
   again). Each downloaded file is deleted as soon as its rows are read, because the reader
   caches rows per table and window. `close()` deletes the directory.

The result holds `graphRunId`, `manifestRead` (URI, SHA-256, bytes), `manifest`, `windows`,
`windowLabels`, `policyVersion`, `tables`, `downloadDir` and `verification`. These are the
provenance of every row: each `TableRow` also names its file and SHA-256. The runtime package
references `parquet.ParquetGraphTables` and `ParquetRows.downloader`, but no parquet-mr or Hadoop
type (`ParquetIsolationSuite` still passes). Tests: `LiveGraphRunSuite` (real Parquet
researcher-metrics files, fakes for S3 and DynamoDB, every refusal above except
`LOCAL_WRITE_FAILED`, `POLICY_VERSION_MISMATCH` and `GRAPH_RUN_MISMATCH`, which are not tested).

Open points:

- Only `StorageLoadMain activate` sets `ACTIVE` (§4.5, "Activation", St14-2). Until a
  human-approved activation, every live `open` returns `NO_ACTIVE_RUN`.
- Steps 2 to 6 above are `LiveGraphRun.verifyRun(registry, objects, retrier, graphRoot, stores,
  run, checkRunId)`. `open` calls it after it reads `ACTIVE`, and `activate` calls it before it
  writes `ACTIVE`. The behaviour of `open` is unchanged.
- Startup verification reads every manifest file once. The cost and time for the real run's file
  count are not measured `[U]`.

## 18. Phase 10 persistence and graph reads (S10-1; design as built)

Status: implemented and tested on the `testkit` fakes only (no AWS call, no network, no
Terraform, no new dependency, no build change). Sources: work order S10-1, decision register
D10-D3, D10-D4, D10-D5, the D10-1 report (open points: idempotency expiry, one `ev1:` in several
bundles), CONTRACTS.md §5.18 and §7.4 (`ApiContracts.scala`, `ApiValidators.scala`,
`ApiHashes.scala`), README Phase 10 and "REST API contract". Everything goes through the existing
`KeyValueTable` and `GraphQuery` ports; **no new table, index or port method**: every item below
lives in a table §4 already documents (`QuerySession`, `EvidenceBundle`), under a `pk` prefix that
no earlier item uses. Records are stored as §4 requires (`record` canonical core JSON,
`contentSha256`, `schemaVersion`, `runId`, `provenanceIds`), hash-checked on read and decoded with
the core codec and validator (`repo.RecordItems`).

### 18.1 What was added

- `repo.Jobs` (`JobSettings`, `JobQueueCursor`, `JobWrite`, `ClaimNext`, `RecoveryPage`; S10-1R
  adds `ClaimPass`, `RecoveryPass`, `claimStep`, `recoveryStep`, `recoveryStart` and
  `JobSettings.skewAllowanceMillis`): §18.2.
- `repo.ApiIdempotency` (`IdempotencyPut`, `IdempotencyUpdate`): §18.3.
- `repo.EvidenceIndex` (`EvidenceIndexWrite`): §18.4.
- `repo.ExecutionTraces`: §18.5.
- `graph.ExplorationCypher` (G1, G2; `NodeLabel`, `NeighbourDirection`, `NeighbourLimit`,
  `GraphNodeRow`, `NeighbourNode`; S10-1R replaces the path texts with `Neighbours`, `Frontier`,
  `FrontierCap`, `frontierCall`, `lastHopCall`, `decodeHop`, `FanOutExceeded`),
  `graph.NeighbourCursor`, and `runtime.GraphExploration`
  (`NodeLookup`, `NeighbourPage`): §18.6.
- `testkit.FakeCypher.registerExploration` (called by `FakeCypher.register`) and
  `testkit.RuntimeFixture.jobs`, `idempotency`, `traces`, `exploration`: §18.7.
- Tests: `repo.JobsSuite`, `repo.ApiRecordRepoSuites` (`ApiIdempotencySuite`,
  `EvidenceIndexSuite`, `ExecutionTracesSuite`), `graph.ExplorationSuites`
  (`GraphExplorationSuite`, `Phase10FixtureSuite`), fixtures `fixtures.Phase10Fixtures`.

### 18.2 Jobs (`JobRecord`, D10-D3, D10-D4)

Layout, all in `QuerySession`:

| Item | `pk` | `sk` | Attributes besides the §4 common ones |
|---|---|---|---|
| Job (authoritative) | `JOB#<run1:…>` (the job ID is the request run ID, D10-D3) | `JOB` | `itemType` `JOB`, `state`, `version` (N), `attempts` (N), `queryId`, `updatedAt` |
| Queue hint | `JOBQ#QUEUED#<bb>` | `<ms>#<run1:…>#<attempts>` | `itemType` `JOB_QUEUE_HINT`, `jobId`, `attempts`, `expiresAt` |
| Lease hint | `JOBQ#LEASE#<bb>` | `<ms>#<run1:…>#<attempts>` | `itemType` `JOB_LEASE_HINT`, `jobId`, `attempts`, `leaseExpiresAt`, `expiresAt` |

`<bb>` is the bucket, two digits: the first 28 bits of SHA-256(`jobId`) modulo `buckets`
(`JobSettings`, 1..64, default 4). `<ms>` is epoch milliseconds, zero-padded to 15 digits, so
byte order is time order: the job's `updatedAt` for a queue hint, its `leaseExpiresAt` for a lease
hint. Times are written at millisecond precision. A hint is only a pointer; every decision is
taken on the job item, read strongly consistent.

**Conditions.** `create` is `putIdempotent` (`attribute_not_exists(pk)`): `Created`, `Unchanged`
(the same job again: an idempotent retry) or `Conflict` (another record holds the ID; nothing
written). It accepts only `QUEUED`, version 1, attempts 0. Every later write is one conditional
`UpdateItem` whose condition is `version = prev.version AND state = prev.state AND contentSha256 =
SHA-256(prev)`, where `prev` is the record the caller read. So two writers holding the same `prev`
can never both win. The loser gets `JobWrite.Conflict("VERSION_CONFLICT", current)` with the stored
job read back, never an exception or a second claim. An ambiguous 500 whose retry fails the
condition counts as applied only when the read-back item already holds `next` (§4). Before any
write, `next` passes the core `JobRecord` validator and `ApiValidators.jobUpdate(prev, next)`
(`INVALID_RECORD`, `INVALID_JOB_TRANSITION`).

**Transitions** (`claim`, `renew`, `updateStage`, `succeed`, `fail`, `recover`; `updatedAt` is
`max(now, prev.updatedAt)`, so it never decreases):

- `claim(prev, owner, now)`: `QUEUED` to `RUNNING`, attempts + 1, lease `now + leaseMillis`
  (default 60 s, 1 s..15 min), stage cleared. `NOT_QUEUED` otherwise.
- `renew` and `updateStage` (stage in `JobStages.All`, else `INVALID_STAGE`): `RUNNING` by the
  lease owner before expiry; otherwise `NOT_RUNNING`, `NOT_LEASE_OWNER` or `LEASE_EXPIRED`, with no
  write.
- `succeed` (`an1:`) and `fail` (`JobError`): by the lease owner. Like the contract, they do not
  require an unexpired lease; once recovery has changed the job, the stale owner's `prev` fails the
  condition. The error message must be fixed text, never user input; storage checks only its shape
  (CONTRACTS.md §5.18). Recovery's own message is the constant `Jobs.ExhaustedMessage`.
- `recover(prev, now)`: `RUNNING` with `now >= leaseExpiresAt` (else `LEASE_NOT_EXPIRED`). While
  attempts are below `JobRecord.MaxAttempts` (3), it goes back to `QUEUED` with lease and stage
  cleared and attempts kept. At 3, it goes to `FAILED` with `ATTEMPTS_EXHAUSTED`, not retryable.

**Write order (so that no job is lost between two items; S10-1R, review MAJ-3).** The port has no
transactions and no delete, so the job item and its hint are two writes. The rule is the same for
every two-write path: **the hint first, then the job write**. A hint is only a pointer, and a hint
whose job is absent or has moved on is dead and passed over, so a failure or crash after the hint
leaves at most a dead hint. The job is never left in a state (`QUEUED`, or `RUNNING` with a lease)
that no hint points to.

- `create`: the queue hint, then the conditional job put. (S10-1 wrote the job first; a crash
  between the writes left a `QUEUED` job no pass could find, and an idempotent client retry that
  replayed the stored idempotency record never re-created it.)
- `claim`, `renew`: the new lease hint first, then the job update. A claim that loses leaves only a
  dead lease hint. A claim that wins is always findable by recovery.
- `recover` to `QUEUED`: the queue hint (keyed by the recovered job's `updatedAt`, attempts kept),
  then the job update; the transition is validated before the hint is written. (S10-1 wrote the
  job first; the sweep that re-puts a missing queue hint is kept, so tables written in that order
  are still repaired, tested.)

**Crash table.** Each row is a point where a writer can stop (a crash, a timeout, an injected
error). "Found by" names the bounded read that finds what is left behind; "pass" is defined in
"Cursor policy" below. Every case is tested in `JobsSuite` (test names in §18.8).

| Path | Step reached | Left behind | Found or repaired by |
|---|---|---|---|
| `create` | hint put fails | nothing | the caller's error; the client retries `create` (`Created`) |
| `create` | hint written, job put fails or the writer stops | a dead queue hint (job absent) | `claimNext` passes over it (a `GetItem` that returns nothing). The client's retry writes the same hint and the job; the next claim pass finds it (at most two passes) |
| `create` | job put ambiguous (500 that applied) | the job and its hint | the retry is `Unchanged` (§4); claimable |
| `claim` | lease hint put fails | nothing new | the job stays `QUEUED` with its live queue hint; the next claim pass claims it |
| `claim` | lease hint written, update fails or the writer stops | a dead lease hint (job `QUEUED`, other attempts) | recovery passes over it; the job's queue hint is still live, so the next claim pass claims it |
| `claim` | update applied, the worker dies | `RUNNING` job and its live lease hint | the recovery pass after the lease expires (`QUEUED` or `FAILED` at 3 attempts) |
| `renew` | new lease hint written, update fails | a dead lease hint (later expiry) | the old lease hint is still live; the recovery pass after the old lease expires recovers the job |
| `updateStage`, `succeed`, `fail` | single conditional update | the job unchanged, or changed | a stale `prev` is `VERSION_CONFLICT`; an unchanged `RUNNING` job keeps its live lease hint, so recovery finds it after expiry |
| `recover` | queue hint put fails | nothing new | the job stays `RUNNING` with its live lease hint; the pass returns the error and does not advance, so the next step retries it |
| `recover` | queue hint written, update fails or the writer stops | a dead queue hint (job `RUNNING`) | claim passes pass over it; the lease hint is still live and the next recovery pass recovers the job (writing the same queue hint again) |
| `recover` (S10-1 tables) | job `QUEUED`, no queue hint | a live lease hint whose job is `QUEUED` with the hint's attempts | `recoverExpired` puts the queue hint again before passing the lease hint |
| `ApiIdempotency.put` | one conditional put or one conditional update | the record, or nothing | single-item writes; no second item to lose. A synchronous record left in progress by a crash replays as in progress until it expires (D10-D4, service-engineer) |
| `markAnswered`, `markFailed` | one conditional update | the record changed or unchanged | a stale `prev` is `VERSION_CONFLICT` |
| `EvidenceIndex.putBundle` | entry k of N | entries 1..k-1, each valid alone | the rerun keeps them (`kept`) and writes the rest. The bundle is written first (`EvidenceBundles.put`), so an entry never names a missing bundle |
| `ExecutionTraces.put` | one conditional put | the trace or nothing | the rerun is `Unchanged` |

**Across repositories (for service-engineer, SV10-1).** Storage cannot order writes that the
service makes to two repositories. When an asynchronous request stores an idempotency record and a
job, the job must be created first (`Jobs.create`, hint first as above) and the idempotency
record second. Or, on every replay of an asynchronous idempotency record, the service calls
`Jobs.create` again with the same job (`Unchanged` re-puts the hint, `Created` repairs a job that
was never written). Otherwise a crash between the two writes stores a replayable record whose job
does not exist. No storage path strands a job, but this cross-repository order is the service's.

**Finding work without a scan.** A worker keeps one `JobQueueCursor(bucket, afterSk)` per bucket
for each of the two partitions, held in a `ClaimPass` and a `RecoveryPass` ("Cursor policy").

- `claimNext(cursor, limit, owner, now)`: one `Query pk = JOBQ#QUEUED#<bb>` page, with `limit`
  1..1,000 and `ExclusiveStartKey` from the cursor. It reads each hinted job in order. The first
  job that is still `QUEUED` with the hint's attempts is claimed, and the result is `Claimed(job,
  cursor)`. Dead hints and jobs another worker took first are passed over. Otherwise the result is
  `NoClaim(cursor, morePages)`. Exactly one page per call, never a loop over pages.
- `recoverExpired(cursor, limit, now)`: one `Query pk = JOBQ#LEASE#<bb>` page in lease-expiry
  order. A job is recovered when its hint names the job's current lease and that lease has
  expired. The pass stops at the first unexpired hint without passing it (`morePages = false`), so
  a later pass from the same cursor recovers it. A renewed lease leaves the old hint dead.
- A hint is dead when its job is absent, has moved to another state, or has other attempts (queue
  hint) or another lease (lease hint).

**Worst-case requests per call** (DynamoDB requests before §7 retries):

| Call | Requests |
|---|---|
| `create` | 1 conditional `PutItem`, ≤ 1 `GetItem` (the §4 fallback when the old item is not returned), 1 `PutItem` (hint) |
| `get` | 1 `GetItem` |
| `claim`, `renew` | 1 `PutItem` (lease hint), 1 `UpdateItem`, ≤ 1 `GetItem` (read-back on refusal) |
| `updateStage`, `succeed`, `fail` | 1 `UpdateItem`, ≤ 1 `GetItem` |
| `recover` | 1 `PutItem` (queue hint, first), 1 `UpdateItem`, ≤ 1 `GetItem` |
| `claimNext(L)` | 1 `Query` (≤ L items), ≤ L `GetItem`, then per live hint tried ≤ 1 `PutItem` + 1 `UpdateItem` + 1 `GetItem`; at most 1 + 4L, and it stops at the first win |
| `recoverExpired(L)` | 1 `Query`, ≤ L `GetItem`, per expired live hint ≤ 1 `UpdateItem` + 1 `GetItem` + 1 `PutItem`; at most 1 + 4L |

A small `limit` (for example 10) keeps a claim cheap. Workers poll with their own bounded
interval (service-engineer); storage never loops.

**Cursor policy (S10-1R, review MIN-6).** Hint keys use the writer's clock, and `create`'s key is
the caller's `updatedAt`, so a hint can be written behind a worker's cursor (a late write, a retry
of an old record, or a skewed clock). Workers therefore step through passes with
`Jobs.claimStep(ClaimPass, …)` and `Jobs.recoveryStep(RecoveryPass, …)`, one page per call, and
keep the returned pass. A `Left` leaves the caller's pass unchanged, so the step is retried from
the same cursor.

- *Claim passes always start at the beginning of the bucket.* A pass ends when a page reports no
  more pages; the next step starts again at `None` (`completedPasses` + 1). A claim continues the
  pass from the claimed hint. A queue hint has no safe lower bound (a client may retry `create`
  with a record whose `updatedAt` is old), so claim passes never skip by key range. **Bound:** a
  hint is read by the first pass that starts after it was written, so a late or skewed hint is
  claimed within at most two passes (the current one and the next; tested).
- *Recovery passes start at the low water minus the allowance.* `lowWater` is the `now` at which
  the last complete pass started. The next pass starts after the synthetic sort key
  `sortableMillis(lowWater - skewAllowanceMillis)` (`JobSettings.skewAllowanceMillis`, default 5
  min, 1 s..1 h), and ends at the first unexpired hint (`morePages = false`) or the end of the
  partition. Old dead lease hints below the floor are skipped by key range and never read (tested).
  A worker with no low water (a fresh start) makes one pass from the beginning.
  **Why no live lease hint is skipped:** a complete pass read every hint below its start that
  existed when that range was read. A hint written later has a key of at least its writer's clock
  plus `leaseMillis` (1 s or more). That is above the next floor whenever writer and recovery
  clocks differ by less than half the allowance. **Bound:** such a hint is recovered by the first
  complete pass after its lease expires (tested with a 100 s skew). A skew beyond half the
  allowance is missed by floor passes (tested), so `skewAllowanceMillis` must be at least twice the
  largest clock skew. A pass from the beginning (`RecoveryPass.start(bucket, useFloor = false)`)
  always finds it; a worker should make one at start and after any clock alarm.
- *`ExclusiveStartKey` that names no item.* The recovery floor is a key that names no hint. Whether
  DynamoDB accepts such a key is `[U]` (§18.9; S10-1 avoided relying on it). The fake accepts it.
  If `DynamoDbIT` shows that DynamoDB refuses it, recovery runs with `useFloor = false` (always
  from the beginning, correct but reading every lease hint), and the floor is redesigned.

**Worst-case reads per pass** (one bucket, page limit `L`, before §7 retries). `Hq` is the number
of queue hints in the bucket, `Hw` the number of lease hints with a key between the floor and the
first unexpired hint. With TTL off (§18.9), `Hq` is every queue hint ever written to the bucket.
With TTL on, it is those of the last `hintRetentionSeconds`.

| Pass | `Query` | `GetItem` | Writes |
|---|---|---|---|
| claim pass | ≤ ⌈`Hq`/`L`⌉ + 1 | ≤ `Hq` (one per hint) + 1 per lost claim | per claim 1 `PutItem` + 1 `UpdateItem` |
| recovery pass (floor) | ≤ ⌈`Hw`/`L`⌉ + 1 | ≤ `Hw` + 1 per refused recovery | per recovered job 1 `PutItem` + 1 `UpdateItem` |
| recovery pass (from the beginning) | ≤ ⌈all lease hints/`L`⌉ + 1 | ≤ all expired lease hints | as above |

Dead queue hints cost one `GetItem` each on every claim pass until TTL removes them. That is the
price of the full-pass rule. A pass can also last longer than expected if hints arrive faster than
one page per step reads them. Enabling TTL on `QuerySession` (§18.9) is what bounds `Hq`.

**Limits of this design.**

- *Hot partition:* every hint write of a bucket goes to one partition key, so one bucket's queue
  write and read rate is bounded by DynamoDB's per-partition throughput. The per-partition figures
  are not in the verification file `[U]`. Throttling is retried (§4.7). Raising `buckets` (up to
  64) spreads the load. Workers then poll more partitions: one `Query` per bucket per cycle.
- *Dead hints:* hints are never deleted (the port has no delete; adding a method would break the
  port's implementations outside storage, §17.7). Dead hints accumulate and are passed over.
  Recovery passes skip old dead lease hints by key range; claim passes re-read every queue hint of
  the bucket each pass ("Worst-case reads per pass"). `expiresAt` = hint time +
  `hintRetentionSeconds` (default 14 days, at least 1 day) lets TTL remove them once TTL is
  enabled (§18.9). A job still `QUEUED` after the hint retention could lose its hint once TTL is
  on. That is far beyond the lease and attempt bounds, but it is not handled.
- *Clock skew:* hint keys use the writer's clock. The cursor policy above bounds when such a hint
  is read: claim passes always restart at the beginning; recovery passes tolerate skew up to half
  of `skewAllowanceMillis`.
- *`ExclusiveStartKey`:* claim passes use only keys of hints the worker has read. The recovery
  floor is a key that names no item, which is `[U]` (see "Cursor policy").

### 18.3 API idempotency (`ApiIdempotencyRecord`)

`QuerySession`, `pk` `IDEMPOTENCY#<keySha256>`, `sk` `IDEMPOTENCY`. Attributes are the §4 common
ones plus `itemType` `API_IDEMPOTENCY`, `requestSha256`, `queryId` and `expiresAt`. The raw key and
the caller scope are never stored, only the core hash (tested).

- `put(record, now)`: first writer wins (`putIdempotent`, `attribute_not_exists(pk)`). If the key
  is taken, the stored record is read back strongly consistent and returned as `Existing`. The
  service compares `requestSha256`: a different hash is the 409 conflict, an equal one replays. An
  `Unchanged` after an ambiguous 500 is this writer's own record (`Created`). If the stored record
  has expired at `now`, it is replaced by a conditional `UpdateItem` on its `contentSha256`, so two
  writers racing for an expired key still produce exactly one winner.
- `get(keySha256, now)`: one `GetItem`. Absent or expired is `None`.
- `markAnswered(prev, an1)` and `markFailed(prev, 400..599, code)`: only from a synchronous
  in-progress `prev` (`NOT_IN_PROGRESS` otherwise). One `UpdateItem` conditional on `prev`'s
  `contentSha256`; a stale `prev` is `Conflict(VERSION_CONFLICT, current)`. `expiresAt` is kept.
- **Expiry (closes the D10-1 open point).** `expiresAt` = `createdAt` + `retentionSeconds`
  (default 24 h, configurable 1 h..30 days). From that second on, the record no longer replays and
  its key may be reused. An idempotency record is never cited by a claim, so it may expire (§4.3,
  ruling O9). The retention is the longest time a client may retry with the same key and still get
  the stored outcome. The 24 h default is a storage proposal, for service-engineer to confirm in the
  API contract.
- Requests: `put` at most 1 `PutItem`, 3 `GetItem` and 1 `UpdateItem`; `get` 1 `GetItem`; an
  outcome update 1 `UpdateItem` and at most 1 `GetItem`.

### 18.4 Evidence index (`EvidenceIndexEntry`)

`EvidenceBundle` table, **one item per occurrence**: `pk` `EVIDENCE#<ev1:…>`, `sk`
`QUERY#<qp1:…>#<eb1:…>`. Attributes are the §4 common ones plus `itemType` `EVIDENCE_INDEX`,
`evidenceId`, `queryId` and `bundleId`. The `pk` prefix cannot collide with bundle items, whose
`pk` is a `qp1:` ID.

*Choice: the occurrence layout, not first-writer-wins by `evidenceId` alone.* The D10-1 analysis
shows that equal `ev1:` IDs mean equal identity fields, but not an equal score or provenance. A
single first-writer entry resolves to the right source record, but it names only the first query.
The occurrence layout records every query and bundle that holds the ID. The Evidence API can
therefore always show an item as the copy of a named bundle and query, and can serve "this evidence
in query Q" exactly (`lookupInQuery`) without reading other queries' bundles. The cost is one small
item per distinct evidence ID per bundle. `BatchWriteItem` cannot carry conditions (§4), so each
entry is written with its own conditional put.

- `putBundle(bundle, recordedAt)`: one entry per distinct evidence ID, at most `maxEntries`
  (default 1,000, else `RESULT_BOUND_EXCEEDED`). Every entry passes the core validator and
  `ApiValidators.evidenceIndexAgainstBundle`, with provenance = the bundle's run and snapshots,
  citing the bundle ID. Each entry is written with `putIdempotent`. A rerun keeps the first
  writer's entry (`kept`), whatever its `recordedAt`. Each entry is valid on its own, so a failure
  part-way leaves only valid entries and a rerun completes the index (tested). Write the bundle
  first (`EvidenceBundles.put`); the index then never points at a missing bundle.
- `lookup(ev1)`: one `Query pk = EVIDENCE#<ev1>`, `begins_with(sk, "QUERY#")`, `Limit` 1, strongly
  consistent. The result is the occurrence with the byte-wise smallest (`queryId`, `bundleId`):
  deterministic for the stored occurrences. A later query whose `qp1:` sorts lower can change which
  occurrence is returned, but never the identity of the item. `lookupInQuery(ev1, qp1)`: the same
  query with the prefix `QUERY#<qp1>#`. Invalid IDs are `INVALID_EVIDENCE_ID` or
  `INVALID_QUERY_ID`.
- Requests: `putBundle` with N entries makes N `PutItem`, plus at most N `GetItem` (the §4
  fallback) and at most N `GetItem` (reading a kept entry). A lookup is 1 `Query` with `Limit` 1.

### 18.5 Execution traces (`QueryExecutionTrace`, D10-D5)

`QuerySession`, `pk` `TRACE#<qp1:…>`, `sk` `TRACE`; attributes `itemType` `EXECUTION_TRACE`,
`queryId` and `recordedAt`. `put` validates, then `putIdempotent`: a trace is written once per query.
The same trace again is `Unchanged`; another trace for the query is `Conflict(CONTENT_CONFLICT)`,
never overwritten. `get(qp1)`: one strongly consistent `GetItem`, hash-checked and validated. No
TTL. Storage stores what the producer recorded. Whether a `RECORDED` value happened is rag's
obligation (CONTRACTS.md §5.18).

### 18.6 Graph node lookup and cursored neighbours

Constants in `ExplorationCypher`, under the §3.6 and §17.3 rules: values only as parameters,
encoded in one canonical JSON line; `runId` on every element; a literal `LIMIT` in fixed variants;
no `SKIP` and no `LIMIT $x`. Label, direction, depth and page size are query text, chosen from
validated enumerations.

- **G1 node lookup**, five texts, one per `NodeLabel` (Researcher, Work, Topic, Venue,
  Institution). The label comes from the node ID's kind (CONTRACTS.md §5.16). An ID of no node
  kind is `INVALID_NODE_ID`. The query is `MATCH (n:<Label>) WHERE id(n) = $nodeId AND n.runId =
  $runId`, returning the label's property keys, `LIMIT 1`. `GraphExploration.node` returns
  `NodeLookup.Found(GraphNodeRow)` or the typed `NodeLookup.NotFound(nodeId)`.
- **G2 neighbours** (rewritten in S10-1R, review MIN-5): a breadth-first expansion of at most
  `depth` one-hop queries, **never a variable-length pattern**. S10-1 used one `[es*1..H]` path
  query with `min(length(p))` grouped by node and `ORDER BY` before `LIMIT`. The server had to
  enumerate every path through a hub before limiting, which could take unbounded work. 18 texts: 15
  last-hop texts (3 directions × `NeighbourLimit` 10, 25, 50, 100, 200; `LIMIT L+1`) and 3
  intermediate-hop texts (one per direction; `LIMIT 1001`). All share one shape:

  ```cypher
  MATCH (m)-[e]-(n)                  -- out: (m)-[e]->(n), in: (m)<-[e]-(n)
  WHERE id(m) IN $frontier AND m.runId = $runId AND n.runId = $runId
    AND type(e) IN $edgeTypes AND e.runId = $runId
    AND NOT id(n) IN $seen AND id(n) > $after
  RETURN DISTINCT id(n) AS nodeId
  ORDER BY nodeId
  LIMIT 1001                         -- intermediate hop; last hop: L+1
  ```

  `GraphExploration.neighbours` runs hops 1..depth-1 with the intermediate text (`$after` empty),
  starting from frontier = seen = {start}. Each hop's nodes become the next frontier and join
  `seen`. A hop that returns 1,001 rows has reached more than `ExplorationCypher.FrontierCap` =
  1,000 nodes. It is refused with `QUERY_BOUND_EXCEEDED` (class `QueryBound`, never retried), and no
  further query is sent. An empty frontier stops the expansion early. The last hop (`depth`) uses
  the keyset text with the cursor's `$after`. The page is the byte-wise first `L+1` of the earlier
  hops' nodes after `$after` and the last hop's rows, which are disjoint because the last hop
  excludes every seen node. A node's hop is the hop at which BFS first reached it: the fewest hops,
  as before. Parameters `frontier` and `seen` are byte-wise sorted lists of at most 1,000 and 2,001
  IDs. Every value is a parameter; the texts are constants.

  **Work bound per page:** at most 3 queries. Hop 1 reads the edges of the start node. Each
  intermediate hop returns at most 1,001 rows, so the frontier of every later hop holds at most
  1,000 nodes, and the server's work for a hop is the edges of at most 1,000 frontier nodes of the
  requested types, not the number of paths. Depth 1 on a hub of any degree stays keyset-paged
  (tested with 1,001 works). Remaining `[U]` facts (§18.9): the degree of the largest hubs per edge
  type (Phase 6 output statistics, not yet read for this bound); whether Neptune evaluates
  `DISTINCT … ORDER BY … LIMIT` without materialising more than the frontier's edges; and the
  server-side timeout (below).

  **Time bound:** the `GraphQuery` port has no timeout parameter, and it was not changed. The
  adapter's client has `apiCallTimeout` = `scholarchain.storage.neptune.query-timeout-seconds`
  (default 10 s, 1..60; `StorageLoadMain` wires it). A client timeout is `QUERY_BOUND_EXCEEDED`
  (`NeptuneData.queryError`). The server may keep running a query the client gave up on, until
  the cluster's `neptune_query_timeout` parameter. That parameter is Terraform (infra-engineer)
  and is `[U]` here. A per-query openCypher timeout hint was not added: its syntax is not in the
  verification file `[U]`, and an unsupported hint would break every G2 query.

  Bounds are checked before any query: `depth` 1..3 (`INVALID_DEPTH`), `limit` 1..200
  (`INVALID_LIMIT`; rounded up to the next variant and cut in Scala), `direction` out, in or both
  (`INVALID_DIRECTION`), and 1..5 `edgeTypes` from the README allow-list `AFFILIATED_WITH`,
  `AUTHORED`, `COAUTHORED_WITH`, `HAS_TOPIC`, `PUBLISHED_IN` (`INVALID_EDGE_TYPE`; sorted and
  distinct). A page holds distinct nodes in byte-wise ID order, each with the fewest hops at which
  it was reached. The extra row means another page exists. The hop decoder rejects rows that are
  out of keyset order, repeat a seen node, exceed the literal `LIMIT`, or are of no node kind. The
  page decoder rejects rows outside the depth or naming the start node (`UNEXPECTED_RESULT`). So a
  server ordering that differed from byte order would be reported, never skipped silently.
  `COAUTHORED_WITH` is stored once per pair and window, in canonical order, so `both` is the
  meaningful direction for it. An unknown start node gives an empty page: the service checks G1
  first for its 404. *Semantic change:* an intermediate node must now be in the run too. S10-1
  checked only the end node and the edges; every element carries `runId` (§3.1), so this matters
  only for inconsistent data (tested).
- **Cursor** (`NeighbourCursor`): `gnc1.<payload>.<check>`. The payload is the base64url (no
  padding) of the canonical JSON line of `{after, depth, direction, edgeTypes, nodeId, runId, v}`.
  The check is the first 32 hex characters of SHA-256 over the tag
  `scholarchain/graph-neighbour-cursor-v1`, a newline and the payload. The cursor is deterministic.
  `INVALID_CURSOR` (typed, before any query) is returned for: a wrong prefix or check; a
  non-canonical payload, including padding; a position that is not a node ID; a length above 4,096;
  or a cursor of another node, run, direction, depth or edge-type set. The page size is not bound,
  so it may change between pages. The check is tamper-evident, **not authenticated** (there is no
  server secret). A client that recomputes it can only move the keyset position, because every
  bound comes from the validated request and never from the cursor (tested).

### 18.7 Offline wiring

`FakeCypher.register` also registers G1 and G2. The assumed one-hop semantics, marked `[U]`:
`id(m) IN $frontier`, `NOT id(n) IN $seen` and `type(e) IN $edgeTypes` with list parameters,
every element in the run, the pattern's direction, then `RETURN DISTINCT`, byte-wise `ORDER BY`
after `$after`, and the literal `LIMIT`. `RuntimeFixture` gives `jobs(settings)`,
`idempotency`, `traces` (on its `QuerySession` fake) and `exploration` (on its graph).
`Phase10FixtureSuite` uses them.

### 18.8 Test map (work order S10-1)

| Required case | Test |
|---|---|
| conditional create | `JobsSuite` "create: …" |
| claim races, two claimers on one job | "two claimers …", "eight concurrent claimers …" |
| stale-version update | "a stale-version update …" |
| recovery at attempts 2 and 3 | "recovery: … attempts 1 and 2 … at attempts 3 FAILED" |
| lease renewal by the wrong owner | "lease renewal by the wrong owner …" |
| finding work without a scan, bounded page | "claimNext: …", "… page limit (1..1000) …", "… buckets …", "recoverExpired: …" |
| idempotency first writer, outcome update | `ApiIdempotencySuite` |
| evidence index lookup | `EvidenceIndexSuite` |
| trace put-once | `ExecutionTracesSuite` |
| depth 0 and 4, limit 0 and 201, unknown edge type | `GraphExplorationSuite` "neighbour bounds …" |
| invalid cursor | "invalid cursors …", "a re-checksummed cursor …" |
| cursor round trip over a page boundary | "cursor round trip over page boundaries …" |
| failure injection on each repo | "failure injection: …" in each suite (typed `StoreError`; stored records still pass the core validators) |

S10-1R additions:

| Required case (work order S10-1R) | Test |
|---|---|
| MAJ-3: hint before job | `JobsSuite` "create writes the queue hint first, then the job …" |
| MAJ-3: hint write fails (no job, retry works) | "create: the hint write fails: …" |
| MAJ-3: job put fails after the hint (dead hint skipped, retry claimable) | "create: the job put fails after the hint: …" |
| MAJ-3: crash between the writes | "create: a crash between the writes never strands a QUEUED job …" |
| crash table: claim, renew, recover | "claim: a crash after the lease hint …", "renew: a crash after the new lease hint …", "recover: the queue-hint write fails …", "recover: a crash after the queue hint …", "a recovered job without its queue hint (the S10-1 write order) …" |
| MIN-6: late hint within bounded passes | "claim passes restart at the beginning …", "recovery passes start at the low water minus the allowance …", "recovery: skew beyond half the allowance …", "job settings validate the skew allowance …" |
| MIN-5: neighbour work bound | `GraphExplorationSuite` "neighbour work bound: …", "neighbour fan-out cap: …", "an intermediate node of another run is not crossed …", "templates: …" |

### 18.9 Verified only on fakes, and open items

- Everything in §18 has run only on `FakeKeyValueTable` and `FakeCypher`. The atomicity of a
  conditional `UpdateItem` against concurrent writers is `[U]` (§14 item 24); the fake holds a
  lock. `NeptuneIT` does not run G1 or G2. These openCypher features are `[U]` and must run there
  before any live use: unlabeled nodes `(m)`, `(n)`; `type(e) IN $list`; `id(m) IN $list` and
  `NOT id(n) IN $list` with lists of up to 2,001 IDs; `RETURN DISTINCT` with `ORDER BY` and a
  literal `LIMIT`; and `id(n) > $after` string comparison, which must agree with byte order for
  ASCII IDs.
- **G2 cost (S10-1R, MIN-5) `[U]`:** the per-hop frontier cap (1,000) bounds the number of
  frontier nodes, not their degree. The largest per-edge-type degrees in the Phase 6 output, how
  Neptune evaluates `DISTINCT … ORDER BY … LIMIT` over a 1,000-node frontier, the cluster's
  `neptune_query_timeout` (Terraform, infra-engineer), and whether a per-query openCypher timeout
  hint exists and in what syntax are all unverified. Before live use: measure p99 latency of
  depth 2 and 3 on the largest hubs in `NeptuneIT` or a bounded load test (human approval), and
  confirm the server timeout.
- **Synthetic `ExclusiveStartKey` (S10-1R, MIN-6) `[U]`:** the recovery floor names no item.
  `DynamoDbIT` must confirm that `Query` accepts it and starts after it in byte order. Otherwise
  use `useFloor = false`.
- **TTL is not enabled** on `QuerySession`. Enabling TTL on `expiresAt` is a Terraform change
  (infra-engineer, applied by the human). Until then, expired idempotency records and dead hints
  stay in the table; readers already treat expired records as absent.
- **Runtime IAM:** the runtime role needs `dynamodb:GetItem`, `PutItem`, `UpdateItem` and `Query`
  on `QuerySession` and `EvidenceBundle`. If the policy restricts leading keys, the `JOB#`,
  `JOBQ#`, `IDEMPOTENCY#`, `TRACE#` and `EVIDENCE#` prefixes must be allowed. This is deferred to
  the AWS window with AG-10, as §17.8; no Terraform was edited.
- For service-engineer: confirm the 24 h idempotency retention, the worker polling interval, the
  claim page size and `skewAllowanceMillis` (at least twice the worst clock skew between job
  writers and recovery workers). Workers must keep the `ClaimPass` and `RecoveryPass` that the
  steps return ("Cursor policy", §18.2), and must follow the cross-repository order for
  asynchronous requests (§18.2, "Across repositories"). The README job example shows stage `CLAIM_VERIFICATION`;
  storage accepts only `JobStages.All` (for example `verification`), so the API must map stage
  names.
