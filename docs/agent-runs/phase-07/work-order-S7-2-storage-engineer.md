# Work order S7-2: storage-engineer, S3 and DynamoDB adapters and repositories

Budget: 90 minutes. Write `modules/storage/**` only. Follow
`docs/agent-runs/phase-07/storage-common-rules.md` and `modules/storage/STORAGE.md` (§2, §4, §7, §9;
reviews `review-R-D7*.md`). Prerequisites: S7-1 (foundation) and B7 (the AWS SDK modules are on the
`storage` classpath at 2.46.8). No AWS calls, no Git writes.

1. **S3 (§2):** the `S3ObjectStore` adapter on `S3Client` (SDK retries off; the `retry` layer
   classifies errors by HTTP status), `putIfAbsent` with `If-None-Match: *` (412 → typed outcome,
   then head and hash compare; 409 → bounded retry), SHA-256 checksum on upload, user metadata
   `scholarchain-sha256` and `scholarchain-run-id`; `S3ManifestVerifier` (streamed hash and size
   against each `LoadFile`; `_RUN_COMPLETE.json` cross-check through core `RunCompletion`);
   `ManifestReader`; the run manifest written per load invocation (§1 rules).
2. **DynamoDB (§4):** the `DynamoDbTable` adapter on `DynamoDbClient` (conditional `PutItem` and
   `UpdateItem` only for conditional writes; `BatchWriteItem` only where §4 allows it, with
   `UnprocessedItems` retry; Query with paging); the repositories `RunLedger`, `EntityLinkCache`,
   `QuerySessions`, `EvidenceBundles` (inline under the size threshold, S3 pointer above it, hash
   checked on read), `ArtifactRegistry` (the §4.5 occupant claim and state machine, including the
   R-D7-2 MINOR-1 and MINOR-2 rules), `ResearcherMetricCache`; `putIdempotent` with the GetItem
   fallback; ambiguous 500 handling; key-size and item-size checks.
3. **Tests (§9):** every suite of §9 for these packages, on the S7-1 fakes; the AWS adapters run the
   S7-1 port contract suites only under `munit.Tag("RequiresAws")` (written, not run). Unit tests of
   the adapters' request construction and error mapping use SDK model objects and a stub of the SDK
   client interface (no network), where that is possible without new dependencies.
4. **Retry:** SDK clients are built with retries disabled and with explicit region and named
   profile from `StorageSettings`; never the default credential chain in tests.

Validation: the common rules' sbt commands; also `sbt -batch "rag/compile; services/compile"` once.
Report with the `docs/agents.md` §7 contract, with test names and exact counts.
