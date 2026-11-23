# Work order S7-1: storage-engineer, foundation (no new dependencies)

Budget: 75 minutes. Write `modules/storage/**` only. Follow
`docs/agent-runs/phase-07/storage-common-rules.md` and `modules/storage/STORAGE.md` (the reviewed
design; review record `docs/agent-runs/phase-07/review-R-D7*.md`). No AWS calls, no Git writes.

Implement, with tests, STORAGE.md §13 step S7-1. This step uses only `core` and the existing build
(`upickle` through core, `munit`); **no AWS SDK and no parquet-mr yet** (build-engineer adds them in
work order B7 after this order). Delete the `.gitkeep` files you replace.

1. `scholarchain.storage.uri`: `S3Location`, `S3Uri.parse` and `S3Uri.render` (§2.5), with key
   validation (1,024 UTF-8 bytes, no `.` or `..` segments) and every rejection reason.
2. `scholarchain.storage.config`: `StorageSettings` and its loader (§1), with range-checked limits
   and `storage.example.conf` (placeholders only; no account IDs, ARNs or real bucket names).
3. `scholarchain.storage.retry`: `RetryPolicy`, `ErrorClass` (§7), injectable `Sleeper` and seeded
   random; no real sleeping in tests.
4. `scholarchain.storage.ports`: `ObjectStore`, `KeyValueTable`, `GraphBulkLoader`, `GraphQuery`,
   `VectorStore` (including `createIndex` and `describeIndex`), `StoreError` and the typed
   outcomes, exactly as §1-§5 specify. No SDK type in any port.
5. `scholarchain.storage.testkit`: `FakeObjectStore`, `FakeKeyValueTable`, `FakeGraph`,
   `FakeVectorStore`, modelling the documented semantics and, where a behaviour is `[U]`, the
   design's assumption stated in the scaladoc (put-if-absent 412, conditional-check failure with
   and without the old item, `BatchWriteItem` without conditions and with `UnprocessedItems`,
   throttling and 500 injection, Query paging with `LastEvaluatedKey`, item and key size limits,
   TTL items readable until removed, `~id` upsert and edge-endpoint checks, vector metadata limits,
   index spec immutability).
6. **Port contract suites** (§9 `PortContractSuite`): an abstract suite per port that the fake runs
   now and the AWS adapter will run later under `RequiresAws`.
7. `scholarchain.storage.layout`, or wherever §2.2 puts it: `StorageLayout` (`storage-layout-v1`)
   for the `semantic-context`, `reports` and `logs` keys (§2.2), colon-free, run-scoped.
8. Storage-local records `LoadReport` and `RejectedRecord` with canonical JSON through core `Json`
   (§1), and their codec tests.

9. **STORAGE.md amendments from review R-D7-2** (`docs/agent-runs/phase-07/review-R-D7-2.md`):
   MINOR-1 (append the invocation to `RUN#.loadRunIds` before the first load request; add the
   crash-after-submit test to §9); MINOR-2 (before each `StartLoaderJob` and each `PutVectors`
   batch, a strongly consistent read confirms `state = LOADING AND loadRunId = :me`, else stop with
   `OCCUPANT_LOST`; add the test to §9); NIT-1 to NIT-3 as the review says. The `ArtifactRegistry`
   repository itself is implemented in S7-2; here only the design text and the fakes' support.

Tests: every §9 suite that belongs to these packages (S3UriSuite, RetryPolicySuite, the fake and
contract suites, codec suites), with literal expected values; every rejection reason and failure
path triggered. Report the test names and counts.

Validation: the common rules' sbt commands (`storage/scalafmt`, `storage/Test/scalafmt`,
`storage/test`). Also `sbt -batch "rag/compile; services/compile"` once, to show downstream modules
still compile. No full check; the orchestrator runs `sbt -batch check`.

Report with the `docs/agents.md` §7 contract.
