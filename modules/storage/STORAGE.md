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
differ from the design. Build-engineer, infra-engineer and test-engineer follow this file.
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
  (`~/ScholarChain-private/p6-emr-e301/graph-root/`, run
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
  references parquet-mr or Hadoop classes; referenced only by `scholarchain.storage.cli`, which
  wires it into the DynamoDB, entity-link and vector loaders. Its libraries are `Optional` scope
  (ruling O9, §8), so `rag`, `services` and their assemblies never get them.
- `scholarchain.storage.cli`: `StorageLoadMain`: `verify`, `load-dynamodb`, `load-neptune`,
  `load-vectors`, `status`, `abandon-load` (§4.5) subcommands. Every subcommand that writes to AWS
  requires `--profile` and `--confirm-run <runId>` and refuses without them. No subcommand creates
  or deletes a store, an index or a registry occupant.

Rules applied everywhere: loaders depend on ports only; core records, codecs (`Json.canonical`,
`Json.canonicalLine`), validators and stable IDs are reused; no researcher, work, edge or summary
ID is ever created by storage. Each loader invocation is itself a run: a fresh `run1:` from core
`RunIds`, a core `RunManifest` with `stage = "storage-load"`, `parentRunIds = [graph run]`, and
`inputs`/`provenance.sourceRecordIds` copied from the load manifest's `ds1:` provenance.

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
  `ev1:` goes through the bundle that cites it; no index.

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
GSI is a reviewed design change.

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
in Phase 7.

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
  (7 for `paper-abstract-v1`, §5.2).
- Immutable after creation: index name, dimension, distance metric, non-filterable keys `[V9]`.
  A change to any of them is a new index (`-v2`).
- Index name: 3 to 63 characters, lower-case letters, digits, `-` and `.`, starting and ending
  with a letter or digit `[V9]`; the five names in §5.2 are valid.
- Vector key length: **not stated** on the pages read `[U]`. Keys are 68-character `ss1:` IDs;
  the validator requires a valid `ss1:` ID, and a configured maximum (default 1,024) is checked.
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
  `paper-abstract`, `collaboration-path`, `topic-summary`).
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
- `embeddingModel` (string; no; all).
- `templateVersion` (string; no; all).

Non-filterable keys per index: 6, and 7 for `paper-abstract-v1` (`venueEdgeId`) (at most 10
`[V9]`). Filterable size check: the largest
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

Before any write, each vector is checked: key is a valid `ss1:` ID; dimension equals the index's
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
  check) and this section is amended.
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
- Kept codes are reduced to `[A-Za-z0-9._:-]` and at most 128 characters. Service codes and the
  adapter messages carry no credentials or record text (§4.7).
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
    `hadoop-client-runtime` 3.4.2 satisfy them (build-engineer compiles to verify); that sbt
    `Optional` scope keeps the jars out of `rag` and `services` (build-engineer verifies, §8).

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

## 15. Implementation status (S7-4, S7-5)

Everything below runs only on the `testkit` fakes, stub SDK clients and local files. No AWS call
was made, no embedding was generated and no index was populated (P7-0, B-25).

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
- **Nothing sets `ACTIVE` in Phase 7 (review R-P7 m6).** `ArtifactRegistry.activate` implements
  the §4.5 transition and is tested on the fakes, but `StorageLoadMain` has no subcommand for it,
  so no Phase 7 command writes an `ACTIVE` item, although the runtime reads `ACTIVE` (§4.5) to
  find the run to serve. Until one exists, `status` prints `ACTIVE: none` for every store. An
  `activate` subcommand writes to AWS, so it needs a later work order for storage-engineer (with
  `--profile` and `--confirm-run`, like the other writing subcommands) and the human's approval
  before it is run; repair-01 deliberately did not add one.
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
