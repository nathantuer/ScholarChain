# AWS documentation verification (orchestrator, decision O8, 2026-11-23)

Public AWS documentation pages and Maven Central listings were read by five read-only web-fetch
agents on 2026-11-23. No AWS account was accessed and nothing was billed. Each fact below is as the
fetching agent reported it from the page (short quotes in quotation marks). "Not stated" means the
page read did not say it. This substitutes for the `aws-docs` MCP server, which could not start
(`uvx` not installed). The human may require a recheck with the approved tool.

Prefixes: NUG = `https://docs.aws.amazon.com/neptune/latest/userguide/`,
NDA = `https://docs.aws.amazon.com/neptune/latest/data-api/`,
DDG = `https://docs.aws.amazon.com/amazondynamodb/latest/developerguide/`,
DAPI = `https://docs.aws.amazon.com/amazondynamodb/latest/APIReference/`,
S3UG = `https://docs.aws.amazon.com/AmazonS3/latest/userguide/`,
S3API = `https://docs.aws.amazon.com/AmazonS3/latest/API/`.

## V1. Neptune loader request (NUG `load-api-reference-load.html`; NDA `API_StartLoaderJob.html`)

- `POST https://<endpoint>:<port>/loader`, JSON. The S3 bucket "must be in the same AWS Region as
  the cluster".
- `source` (required): "An Amazon S3 URI": `s3://bucket/key`, or `https://s3.amazonaws.com/...` or
  a regional HTTPS form. It "identifies a single file, multiple files, a folder, or multiple
  folders"; the key acts as a ListObjects prefix (`s3://bucket-name/a` loads `a/bc`, `ab/c`, `ade`).
  **`s3a://` is not an accepted form.**
- `format` (required): `csv` (Gremlin CSV), `opencypher`, `ntriples`, `nquads`, `rdfxml`, `turtle`.
- `iamRoleArn` (required). `region` (required in the HTTP body; the SDK/CLI name it
  `s3BucketRegion`; the HTTP body rejects that name with `InvalidParameterException`).
- `mode`: `RESUME | NEW | AUTO`, default `AUTO` (AUTO resumes a previous load from the same source
  if one exists, otherwise acts as NEW; NEW "creates a new load request regardless of any previous
  loads").
- `failOnError`: `"TRUE"`/`"FALSE"`, default `"TRUE"`; TRUE stops at the first error and "Data
  loaded up to that point persists".
- `parallelism`: `LOW | MEDIUM | HIGH | OVERSUBSCRIBE`, default `HIGH`.
- `updateSingleCardinalityProperties`: default `"FALSE"`: a new value for a single-cardinality
  property is an error; `"TRUE"`: "the bulk loader replaces the existing value with the new one".
- `queueRequest`: default `"FALSE"` (fails if another load runs); "Neptune can queue up as many as
  64 jobs at a time". `dependencies`: load IDs that must succeed first.
- `edgeOnlyLoad` default `"FALSE"`: the loader scans all files and loads vertex files before edge
  files.
- Data already loaded is not rolled back on failure or cancel (NUG `bulk-load-data.html`).
- Prerequisite: an S3 gateway VPC endpoint; the loader role needs S3 Read and List only
  (NUG `bulk-load-data.html`).
- Response `{"status":"200 OK","payload":{"loadId":"..."}}`.

## V2. Loader status (NUG `load-api-reference-status-requests.html`, `…-status-response.html`, `loader-message.html`; NDA `API_GetLoaderJobStatus.html`)

- `GET /loader/{loadId}?details=&errors=&page=&errorsPerPage=` (`errorsPerPage` default 10,
  `page` default 1, both minimum 1, valid only with `errors=TRUE`; no maximum stated).
- `overallStatus` fields include `status`, `totalRecords`, `totalDuplicates`, `parsingErrors`,
  `datatypeMismatchErrors`, `insertErrors`; `failedFeeds` per feed.
- Status values: `LOAD_NOT_STARTED`, `LOAD_IN_PROGRESS`, `LOAD_COMPLETED`, `LOAD_CANCELLED_BY_USER`,
  `LOAD_CANCELLED_DUE_TO_ERRORS`, `LOAD_UNEXPECTED_ERROR`, `LOAD_FAILED`, `LOAD_S3_READ_ERROR`,
  `LOAD_S3_ACCESS_DENIED_ERROR`, `LOAD_COMMITTED_W_WRITE_CONFLICTS` (resuming "will likely
  succeed"), `LOAD_DATA_DEADLOCK`, `LOAD_DATA_FAILED_DUE_TO_FEED_MODIFIED_OR_DELETED`,
  `LOAD_FAILED_BECAUSE_DEPENDENCY_NOT_SATISFIED`, `LOAD_IN_QUEUE`, `LOAD_FAILED_INVALID_REQUEST`.
- Error codes: `PARSING_ERROR`, `S3_ACCESS_DENIED_ERROR`, `FROM_OR_TO_VERTEX_ARE_MISSING`,
  `ID_ASSIGNED_TO_MULTIPLE_EDGES`, `SINGLE_CARDINALITY_VIOLATION`,
  `FILE_MODIFICATION_OR_DELETION_ERROR`, `OUT_OF_MEMORY_ERROR`, `INTERNAL_ERROR`.
- "Neptune keeps track of the most recent 1,024 bulk load jobs, and stores the last 10,000 error
  details per job."

## V3. Gremlin CSV format and reloads (NUG `bulk-load-tutorial-format-gremlin.html`)

- Vertex `~id` required; edge `~id`, `~from`, `~to` required. "Multiple vertex rows with identical
  `~id` values are applied to a single vertex"; the same for edges.
- Property cardinality: default `set`; for `single`, "the loader throws an error if a previous
  value is already present when a value is loaded, or if multiple values are loaded", unless
  `updateSingleCardinalityProperties` replaces it. "In the case of edge files, cardinality is
  always single."
- UTF-8; RFC 4180; `\n` or `\r\n`; fields with a line break, quote or comma must be quoted;
  quotes doubled. An empty `""` is a blank field (property not created) unless `allowEmptyStrings`.
  UTF-8 BOM: not stated.
- **Not stated:** what a reload of an `~id` already in the database does beyond the single-
  cardinality rule. (For openCypher-format data the load page says the loader by default "does not
  update property values of an existing node or relationship" but loads missing labels and
  properties.)

## V4-V5. Data API and openCypher (NDA `API_ExecuteOpenCypherQuery.html`; NUG `access-graph-opencypher.html`, `opencypher-parameterized-queries.html`, `feature-opencypher-compliance.md`)

- `POST /opencypher` with `query` (string, required) and `parameters` (**a JSON-encoded string**,
  optional), for example `parameters={"name": "john", "age": 20}`.
- Errors include `QueryTooLargeException`, `TimeLimitExceededException` (500),
  `ClientTimeoutException` (408), `MemoryLimitExceededException`.
- "Queries in either language can operate on the same graph regardless of which of the two
  language was used to enter that data."
- IDs: "Neptune represents node and relationship IDs as strings … The ID equals the ID supplied via
  the data loader"; `id()` returns a string.
- `RETURN`/`WITH` are supported "except when used with non-static values for `SKIP` or `LIMIT`".
  **So result bounds must be literal constants in the query text**, not computed values. Whether a
  `$parameter` counts as static is not stated.
- Multi-valued properties: "one of the values is arbitrarily chosen, creating a non-deterministic
  result." `CALL … YIELD` is not supported.
- Query timeout parameter (`neptune_query_timeout`): not stated on the pages read.

## V6. IAM data-plane actions (NUG `iam-dp-actions.html`)

- Prefix `neptune-db:`. Read-only query: `neptune-db:ReadDataViaQuery` (also
  `GetQueryStatus`, `GetEngineStatus`, `GetGraphSummary`). Write: `WriteDataViaQuery`,
  `DeleteDataViaQuery`, `CancelQuery`, `ResetDatabase`. Loader: `StartLoaderJob`,
  `CancelLoaderJob` (read-write); `GetLoaderJobStatus`, `ListLoaderJobs` (read-only).
- Condition key `neptune-db:QueryLanguage` restricts by language (exact values on
  `iam-data-condition-keys.md`, not read).
- Network: "An Amazon Neptune DB cluster can *only* be created in an Amazon Virtual Private Cloud
  … Its endpoints are accessible only within that VPC unless you enable and set up Neptune public
  endpoints" (NUG `get-started-connecting.html`).

## V7. DynamoDB (DAPI `API_BatchWriteItem.html`, `API_PutItem.html`; DDG `TTL.html`, `Programming.Errors.html`, `ServiceQuotas.html`)

- Items "can be up to 400 KB once stored". Partition key up to 2048 bytes, sort key up to 1024
  bytes.
- `BatchWriteItem`: up to 25 put or delete operations, 16 MB; "you cannot specify conditions on
  individual put and delete requests"; not atomic as a whole; throttled operations come back in
  `UnprocessedItems` (retry with exponential backoff); the whole request is rejected for two
  operations on the same item, more than 25 requests, an item over 400 KB, or keys over the
  limits.
- `PutItem`: `ConditionExpression` (`attribute_not_exists` on the partition key for create-only);
  `ReturnValuesOnConditionCheckFailure` `ALL_OLD | NONE`; `ConditionalCheckFailedException` (400).
- Retryable (`Programming.Errors.html`): `ProvisionedThroughputExceededException`,
  `ThrottlingException`, `RequestLimitExceeded`, `LimitExceededException`,
  `ItemCollectionSizeLimitExceededException`, `ReplicatedWriteConflictException`,
  `InternalServerError` (500), `ServiceUnavailable` (503) (and `UnrecognizedClientException`,
  listed retryable but meaning bad credentials). Not retryable: `ConditionalCheckFailedException`,
  `ValidationException`, `AccessDeniedException`, `ResourceNotFoundException`,
  `ResourceInUseException`, signature errors. A 500 on a write means "the operation may have
  succeeded or failed": read the item or rely on the condition. Backoff guidance: 50, 100, 200 ms
  …, stop after about one minute.
- TTL: a Number in Unix epoch seconds; expired items are deleted "within a few days"; until then
  they can still appear in Query and Scan (use a filter).

## V8. S3 (S3UG `conditional-writes.html`, `checking-object-integrity.html`, `object-keys.html`)

- `If-None-Match: *` on `PutObject`: 200 on success, **412 Precondition Failed** if a current
  object exists; concurrent writers: the first to finish wins, the rest get 412. **409 Conflict**
  if a delete races the write; `PutObject` "uploads may be retried". `If-Match` with an ETag: 412
  on mismatch. Requires SigV4.
- SHA-256 is a supported checksum algorithm (default CRC64NVME). The header name and encoding were
  not on the page read.
- Key: UTF-8, at most 1,024 bytes; avoid `.` and `..` segments.

## V9. S3 Vectors (S3UG `s3-vectors-limitations.html`, `s3-vectors-metadata-filtering.html`, `s3-vectors-indexes.html`; S3API `API_S3VectorBuckets_PutVectors.html`, `…_QueryVectors.html`, `…_CreateIndex.html`)

- Indexes per bucket 10,000; vectors per index up to 2 billion; dimension 1-4,096; data type
  `float32` only; distance `euclidean | cosine`.
- Metadata per vector: total up to 100 KB (ENHANCED) or 40 KB (CLASSIC); **filterable up to 40 KB
  (ENHANCED) or 2 KB (CLASSIC)**; a filterable string value up to 2 KB (each list element); up to
  50 keys per vector; up to 10 non-filterable keys per index; key names up to 63 characters.
- "A vector bucket created on or after September 30, 2026 has a default index mode of ENHANCED,
  and indexes in it cannot use CLASSIC." Buckets created earlier default to CLASSIC.
- `PutVectors`: 1-500 vectors per call; request payload up to 20 MiB; up to 1,000 Put/Delete
  requests and 2,500 vectors per second per index. Errors: `ValidationException` (400),
  `TooManyRequestsException` (429), `ServiceUnavailableException` (503),
  `InternalServerException` (500), `RequestTimeoutException` (408), `ServiceQuotaExceededException`
  (402), `NotFoundException` (404), `AccessDeniedException` (403), KMS errors (400).
  **Not stated:** what happens to an existing key (overwrite) or to duplicate keys in one request.
- `QueryVectors`: `topK` minimum 1 (limits page: up to 10,000; up to 100 results per page);
  `filter`, `returnMetadata`, `returnDistance`; the query vector's dimension must equal the
  index's. Filters or `returnMetadata` also need `s3vectors:GetVectors`.
- Filter operators: `$eq`, `$ne` (string, number, boolean), `$gt`, `$gte`, `$lt`, `$lte` (number),
  `$startsWith` (ENHANCED), `$in`, `$nin`, `$exists`, `$and`, `$or`. Value types: string, number,
  boolean, list. Metadata is filterable unless declared non-filterable at index creation.
- Immutable after creation: index name, dimension, distance metric, non-filterable keys.
- Index names: 3-63 characters, lowercase letters, digits, hyphens and dots, starting and ending
  with a letter or digit. The five README index names are valid.
- Vector key length: **not stated** on the pages read.

## V10. Prices (aws.amazon.com pricing pages; no Ohio selector; N. Virginia examples)

- Neptune (`/neptune/pricing/`): the t3/t4g.medium hourly price was **not visible**; examples:
  db.r5.large $0.348 per hour; storage $0.10 per GB-month; I/O $0.20 per million requests.
  **Free trial:** "750 hours of the Neptune db.t3.medium or db.t4g.medium instance, 10 million I/O
  requests, one GB of storage, and one GB of backup storage for free for 30 days", for new
  customers from the first cluster's creation. Whether this account qualifies is unknown.
  Serverless price per NCU-hour: not visible.
- DynamoDB on demand (`/dynamodb/pricing/on-demand/`): price table not in the verbatim text
  (an extracted summary said $0.625 per million writes and $0.125 per million reads, N. Virginia;
  **unverified**). Free tier: 25 GB storage (provisioned mode and Standard class).
- S3 Vectors (`/s3/pricing/`): storage $0.06 per GB-month; PUT $0.20 per GB (minimum 128 KB per
  PUT); queries $2.50 per million; data processed $0.004 per TB (first 100K vectors). S3 Standard
  prices were not visible.

## Maven Central (repo1.maven.org listings)

- `software.amazon.awssdk:s3vectors:2.46.8`, `neptunedata:2.46.8`, `dynamodb:2.46.8`, `s3:2.46.8`
  exist (all dated 2026-06-10). Newest listed for s3vectors and neptunedata: 2.59.7 (2026-11-21).
- `org.apache.parquet:parquet-hadoop:1.16.0` exists (2025-08-30); newest 1.18.2.
