# ScholarChain runtime services (service-engineer, `modules/services`)

Phase 10. Work order SV10-1: HTTP foundation, error model, authentication, resilience, the Query API
(synchronous and asynchronous, idempotency), the Jobs API and worker, ops endpoints, and composition.
Work order SV10-2: the Evidence, Graph exploration and Explain APIs, `/metrics` (D10-D9), the OpenAPI
contract (`src/main/resources/openapi/scholarchain-v1.yaml`) and its contract tests.
Decisions: D10-D1 (JDK `com.sun.net.httpserver`, no new dependency), D10-D2 (scoped static keys),
D10-D3 (`jobId` = the `run1:` request run ID), D10-D4 (jobs on the `QuerySession` table), D10-D5
(explain from the stored `QueryExecutionTrace`, never filled), D10-D6 (typed 422), D10-D9
(`/metrics` behind the `read` scope). Everything runs offline on storage's fakes; see section 12.

## 1. Layers

| Package | Holds |
|---|---|
| `http` | `ApiServer` (JDK server, bounded handler pool, headers, size cap, access log, per-request observer), `Router`, `Route`, `Reply` (JSON, error, plain text), `QueryString`, `ApiError` and the fixed `ErrorCatalog` |
| `auth` | `ApiKeys` (Bearer, SHA-256 hashes, constant-time compare), `Scope`, `Principal` |
| `resilience` | `BoundedExecutor` (no queue, deadline, rejection and timeout counters), `StoreCalls` (deadline, bounded retries), `GuardedReads` (store calls behind the read breaker), `CircuitBreaker`, `RateLimiter` |
| `app` | use cases: `QueryApi`, `JobsApi`, `QueryWorker`, `EvidenceApi`, `GraphApi`, `ExplainApi`, `OpsApi`, `MetricsApi` with `ServiceMetrics`; `ErrorMapping`, `Rendering`; the `QueryRunner` port and `ServiceStores` |
| `compose` | `ServiceConfig`, `Backing`, `ServiceApp` (routes per role), `LocalFixture` |
| root | `Main`, the only entry point |

Routes are thin: a handler parses the request and calls one use case. No retrieval logic is in
`http`, in a route or in a use case: the workflow is reached only through
`QueryRunner.of(RuntimeWorkflow)`, and the read APIs call storage's repositories
(`EvidenceIndex`, `EvidenceBundles`, `QueryAudits`, `ExecutionTraces`, `QuerySessions`) and
`GraphExploration`, whose bounds, breadth-first expansion, frontier cap and cursor are storage's
(STORAGE.md section 18.6). `GraphApi` only parses the query string and calls storage's own
validators before the first store call.

## 2. Route table

| Method and path | Scope | Service role | Success |
|---|---|---|---|
| `GET /healthz` | public | every role | 200 `{"status":"ok"}` (process alive; no dependency is called) |
| `GET /readyz` | public | every role | 200 `{"status":"ready"}` when wired and both breakers are ready (`CircuitBreaker.readyNow`: closed, or open with the open window elapsed); else 503 `NOT_READY`; always 503 in a not-ready `aws` process (section 7) |
| `GET /metrics` | `read` | every role, the worker included | 200 Prometheus text 0.0.4 (section 9) |
| `POST /v1/query` | `query` | `query-api`, `local` | 200 synchronous answer (abstentions included, L9-3); 202 asynchronous job reference |
| `GET /v1/jobs/{jobId}` | `query` or `read` | `jobs-api`, `local` | 200 job status |
| `GET /v1/jobs/{jobId}/result` | `query` or `read` | `jobs-api`, `local` | 200 answer when `SUCCEEDED`; 409 while not finished; the job's typed error when `FAILED` |
| `GET /v1/evidence/{evidenceId}` | `read` | `evidence-api`, `local` | 200 one stored item, as the copy of a named bundle and query |
| `GET /v1/queries/{queryId}/evidence` | `read` | `evidence-api`, `local` | 200 every item of that query's own bundles |
| `GET /v1/graph/nodes/{nodeId}` | `read` | `graph-api`, `local` | 200 the node of the active graph run |
| `GET /v1/graph/nodes/{nodeId}/neighbors` | `read` | `graph-api`, `local` | 200 one cursored page of neighbours |
| `GET /v1/explain/{queryId}` | `audit` | `explain-api`, `local` | 200 the stored audit, plan, execution trace and claim outcomes |

`query-worker` serves the ops endpoints (`/healthz`, `/readyz`, `/metrics`) and runs the worker.
Any other path is 404 `NOT_FOUND`; a known path with another method is 405 `METHOD_NOT_ALLOWED`
with `Allow`.

**Path parameters are percent-encoded segments (review T10-2 F1).** The server routes on the raw
request path (`getRawPath`): it splits on literal `/` first, then decodes each segment once,
strictly (`PathSegment.decode`: `%XX` triplets as UTF-8; `+` stays `+`; a raw character outside
printable ASCII, a malformed triplet or bytes that are not UTF-8 fail). Clients therefore
percent-encode `/` (as `%2F`) and `%` (as `%25`) inside node, evidence, query and job IDs. Every
Work ID with a DOI or DBLP key contains `/`: `w1:doi:10.5555/fixture-1` is addressed as
`/v1/graph/nodes/w1:doi:10.5555%2Ffixture-1` (and `.../neighbors`). Rules:

- An unencoded `/` inside an ID adds a segment, so the path matches no route: 404 `NOT_FOUND`.
- A literal segment matches when its decoding equals the literal (as before, when routing used the
  decoded path); an encoded `%2F` never acts as a separator, so `.../nodes/a%2Fneighbors` is the
  node route with ID `a/neighbors`, never the neighbour route.
- A parameter segment that cannot be decoded still selects its route (after authentication), and
  the handler refuses the missing ID with its own 400 code: `INVALID_NODE_ID`,
  `INVALID_EVIDENCE_ID`, `INVALID_QUERY_ID` or `INVALID_JOB_ID`. A malformed triplet such as `%zz`
  in the request line is refused 400 by the JDK HTTP server before any handler runs.
- A double-encoded ID (`%252F`) is decoded once, to the literal text `%2F`, and is refused or not
  found as that text; it never resolves to the `/` form.
- Response links (`links.neighbors`, `links.node`, `links.next`) carry the node ID already encoded
  (`PathSegment.encode`: every byte outside `A-Z a-z 0-9 - . _ ~ : @` as `%XX`).

**Synchronous 200 body:** `queryId` (`qp1:`), `mode`, `answer` (`answerId`, `summary` = answer
text, `verificationStatus`, `abstained`, `reasonCodes`, `uncertainty`, `evidenceBundleId`,
`modelVersion`), `claims` (`claimId`, `ordinal`, `text`, `evidenceIds`, `verificationStatus`,
`uncertainty`), `links.evidence` (`/v1/queries/{queryId}/evidence`) and `links.explain`, and when
`output.includeEvidence` (default) `evidence`: the cited bundle items (`evidenceId`,
`evidenceType`, `workId`, `sourceUri`, `excerpt` of at most 500 characters, `href` =
`/v1/evidence/{id}`, `score` when `output.includeScores`). The README's structured
`answer.researchers` list is not produced: the runtime returns claims, not a researcher table, and
no value is fabricated. **202 body:** `queryId`, `mode`, `jobId`, `status` `QUEUED`, `statusUrl`;
header `Location`. **Job status:** `jobId`, `queryId`, `state`, `stage`, `attempts`,
`maxAttempts`, `createdAt`, `updatedAt`, `resultUrl` (set when terminal), `error` (`code`, fixed
`message`, `retryable`) or null. Stages map from `JobStages.All`: `plan` QUERY_PLANNING, `resolve`
IDENTITY_RESOLUTION, `metrics` METRIC_RETRIEVAL, `paths` PATH_RETRIEVAL, `communities`
COMMUNITY_RETRIEVAL, `semantic` SEMANTIC_RETRIEVAL, `evidence` EVIDENCE_ASSEMBLY, `synthesis`
ANSWER_SYNTHESIS, `verification` CLAIM_VERIFICATION, `audit` AUDIT.

**Evidence item** (both evidence routes): `evidenceId`, `queryId`, `bundleId`, `occurrence`,
`evidenceType`, `workId`, `sourceDataset` (provenance source type), `sourceRecordIds`, `snapshot`,
`sourceUri`, `chunkId` (the text pointer of a `TEXT_CHUNK`), `graphPath`, `text` (compact
supporting content: the stored text, at most 2,000 characters) and `textTruncated`, `score`,
`provenance` (the stored core `Provenance`: source type, snapshot, source record IDs, run ID,
schema version, upstream snapshots, policy version), `notStored` (`textHash`, `textS3Uri`: README
fields no stored record holds, listed instead of filled), `links` (`self`, `queryEvidence`,
`explain`). Every item is the copy held by the named bundle of the named query (S10-1
per-occurrence index; CONTRACTS.md section 5.18: one `ev1:` ID in two queries has the same
identity, but its score and provenance belong to each query). **Which occurrence (review NIT-D):**
`GET /v1/evidence/{evidenceId}` returns the occurrence the index lists first, the byte-wise smallest
(`queryId`, `bundleId`) (`occurrence` = `FIRST_BY_QUERY_ID`); a later query whose ID sorts lower can
change which occurrence is shown, never the item's identity. `GET /v1/queries/{queryId}/evidence`
is the exact route: that query's own stored bundles, in stored order (`occurrence` = `QUERY`), with
`queryId`, `bundleIds`, `evidence`, `links.explain`.

**Graph node:** `nodeId`, `label` (from the ID kind), `properties` (the label's stored properties
that are present), `graphRunId`, `links.neighbors`. **Neighbour page:** `nodeId`, `graphRunId`,
the validated `direction`, `depth`, `limit` and sorted `edgeTypes`, `neighbors` (`nodeId`, `label`,
`hops` = the fewest hops), `nextCursor` (set exactly when another page exists) and `links.next`
(the same request with the cursor) or null. Parameters: `direction` `out|in|both` (default `both`),
`depth` 1..3 (default 1), `limit` 1..200 (default 25), `edgeTypes` comma-separated from
`AFFILIATED_WITH, AUTHORED, COAUTHORED_WITH, HAS_TOPIC, PUBLISHED_IN` (default all five), `cursor`.
Any other parameter, a repeated parameter or a query string that is not percent-encoded UTF-8 is
400 `INVALID_QUERY_PARAMETER`. Every bound is checked before any store call, so a malformed request
is 400 even for an unknown node; then the node is looked up (404), then one page is read.

**Explain:** `queryId`, `runId`, `answerId`, `verificationStatus`, `plan` (the audit's normalized
`QueryPlan`), `audit` (the stored `QueryAuditRecord`, as stored), `executionTraceStatus` and
`executionTrace` (the stored `QueryExecutionTrace`, as stored), `claimVerification` (`status`,
`claims`: `claimId`, `ordinal`, `verificationStatus`, `evidenceIds`, `uncertainty` of the stored
answer), `links.evidence`. Records are serialized with the core codec exactly as stored. A record
that is not stored is reported `NOT_STORED` with a null value, never reconstructed. A query with no
stored audit (unknown, or refused before an answer, RAG.md 13.10) is 404 `QUERY_NOT_FOUND`.

Every response: `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `X-Request-Id` (the
client's value when it matches `[A-Za-z0-9._-]{1,64}`, else a generated UUID), `X-Trace-Id` (a
`run1:` ID: the workflow run ID of a query, the job ID when a job route found the job, the stored
run ID of a replay, otherwise a fresh one). `Content-Type: application/json; charset=utf-8`,
except a successful `/metrics` (`text/plain; version=0.0.4; charset=utf-8`).

**Repeated request headers (review R-P11-1B NIT-2).** A header counts as repeated when it arrives
on more than one header line (under any spelling of its name); one line whose value contains a
comma is one value. `Authorization` sent more than once on an authenticated route is 400
`DUPLICATE_HEADER`, before any key is hashed or compared, so neither value is used (a public route,
`/healthz` or `/readyz`, reads no `Authorization` and ignores it). `Idempotency-Key` sent more than
once on `POST /v1/query` is 400 `DUPLICATE_HEADER`, after authentication and the request-body
checks and before any idempotency record is read or written, so the workflow never runs. The code
is 400 rather than 401 because the request is malformed (both fields are single-valued), not
unauthenticated. Every other header that arrives more than once is read by its first value only:
`X-Request-Id`, `Content-Type`, and `Content-Length` as the service's own size check reads it (the
JDK HTTP server frames the body itself); headers the service does not read are ignored.

## 3. Status-code mapping (error model)

Error body: `{"error": CODE, "message": fixed text, "traceId": run1:…, "retryable": bool}` plus
`fields` (`field`, and for 422 `reason`) where listed. `message` always comes from `ErrorCatalog`
by code; no body repeats client input (question, header, path segment, query parameter, cursor,
reader message) or a runtime, store or validator message (review MIN-4, R-P10-1c NIT-5). 422
reasons are passed only when they equal one of rag's fixed `RequestConstraints` texts (else
"cannot be honoured"); field paths only when they are plain fixed paths (else `request`; an
unknown query parameter is reported as `query`).

| Status | Codes |
|---|---|
| 200 | answers, including abstentions (`IDENTITY_NOT_FOUND` is a 200 abstention, L9-3); evidence, graph, explain, ops, metrics |
| 202 | asynchronous request accepted |
| 400 | `INVALID_JSON`, `INVALID_REQUEST` (`fields`), `REQUEST_TOO_LARGE`, `INVALID_CONTENT_TYPE`, `INVALID_IDEMPOTENCY_KEY`, `DUPLICATE_HEADER` (a repeated `Authorization` or `Idempotency-Key`, section 2; Phase 11), `INVALID_JOB_ID`, `EMPTY_QUESTION`, `QUESTION_TOO_LONG`; SV10-2: `INVALID_EVIDENCE_ID`, `INVALID_QUERY_ID` (not `ev1:` / `qp1:` shapes from core), `INVALID_NODE_ID` (no graph node kind), `INVALID_QUERY_PARAMETER` (`fields`), `INVALID_DEPTH`, `INVALID_LIMIT`, `INVALID_DIRECTION`, `INVALID_EDGE_TYPE`, `INVALID_CURSOR` (storage's typed refusals keep their code) |
| 401 | `AUTH_REQUIRED` (missing), `AUTH_INVALID` (malformed or unknown key); `WWW-Authenticate: Bearer` |
| 403 | `FORBIDDEN` (valid key, wrong scope) |
| 404 | `NOT_FOUND` (path), `JOB_NOT_FOUND`, `EVIDENCE_NOT_FOUND`, `QUERY_NOT_FOUND`, `NODE_NOT_FOUND` |
| 405 | `METHOD_NOT_ALLOWED` (HTTP necessity beyond the README minimum) |
| 409 | `IDEMPOTENCY_CONFLICT`, `IDEMPOTENCY_IN_PROGRESS` (retryable), `JOB_NOT_FINISHED` (retryable) |
| 422 | `UNSUPPORTED_CONSTRAINT` (D10-D6, `fields` with reasons); `UNSUPPORTED_OPERATION`, `LIMIT_OUT_OF_RANGE`, `WINDOW_NOT_COMPUTED`, `PLAN_INVALID`; SV10-2: `QUERY_BOUND_EXCEEDED` |
| 429 | `RATE_LIMITED` (per key), `SERVICE_SATURATED` (handler, workflow or store-call pool full); `Retry-After: 1` |
| 500 | `INTERNAL_ERROR`, `REQUEST_INTERRUPTED` (Q6), `ATTEMPTS_EXHAUSTED`, and the internal runtime codes `INVALID_TRACE_ID`, `EVIDENCE_INVALID`, `CLAIM_INVALID`, `ANSWER_INVALID`, `ANSWER_CONTRACT_VIOLATION`, `AUDIT_INVALID`, `TRACE_INVALID`; an index entry whose bundle or item is missing (an inconsistency, never a 404) |
| 502 | `DOWNSTREAM_FAILURE`, `BUNDLE_NOT_PERSISTED`, `EVIDENCE_INDEX_NOT_PERSISTED`, `TRACE_NOT_PERSISTED`, `AUDIT_NOT_PERSISTED`, `PLAN_NOT_PERSISTED`, `ANSWER_NOT_PERSISTED` (retryable) |
| 503 | `SERVICE_UNAVAILABLE` (a circuit open: workflow or read breaker), `DOWNSTREAM_THROTTLED`, `NOT_READY` |
| 504 | `WORKFLOW_TIMEOUT`, `DOWNSTREAM_TIMEOUT` (a store call past its deadline, Evidence, Graph and Explain included) |

**`QUERY_BOUND_EXCEEDED` is 422, not 413.** It is storage's refusal of a neighbour hop that
reached more than 1,000 nodes (STORAGE.md section 18.6, class `QueryBound`, never retried): the
request is well formed but asks for a retrieval plan the service will not run, which is the
README's 422 class ("Valid JSON with unsupported constraints or retrieval plan"). The README error
table has no 413. A graph read that passes the 5 s store deadline is 504 `DOWNSTREAM_TIMEOUT`
(the deadline is shorter than the Neptune client's 10 s timeout, which storage reports as
`QUERY_BOUND_EXCEEDED`; that path would also be a 422).

**Question refusals (review T10-2 N3).** Before the core validator runs, a blank question (empty
or only whitespace) is 400 `EMPTY_QUESTION` and a question longer than 1,000 characters
(`ApiQueryRequest.MaxQuestionLength`) is 400 `QUESTION_TOO_LONG`, both with `fields` `[question]`
and the catalog's fixed text. Any other question defect (leading or trailing whitespace, not NFC,
control characters) stays 400 `INVALID_REQUEST` with `fields` `[question]`.

A request body above the cap is 400 `REQUEST_TOO_LARGE` (the README table has no 413). Runtime
codes not listed (store codes from a failed researcher resolution) map to `DOWNSTREAM_THROTTLED`
(`THROTTLED`), `DOWNSTREAM_TIMEOUT` (`API_CALL_TIMEOUT`), `UNSUPPORTED_OPERATION` (reason code
`UNSUPPORTED_OPERATION`), else `DOWNSTREAM_FAILURE`.

## 4. Timeouts, retries, circuit breakers, limits

| Dependency | Policy (configuration key, default) |
|---|---|
| Synchronous workflow | `query.sync-timeout-ms` 30 s on the workflow pool (`query.workflow-threads` 4, no queue); then the run is interrupted and the answer is 504 `WORKFLOW_TIMEOUT`. rag's own budgets (stage 10 s, total 60 s) still apply inside |
| Asynchronous job run | `worker.job-timeout-ms` 120 s, then interrupted (`WORKFLOW_TIMEOUT`) |
| Store calls from the APIs (Jobs, Evidence, Graph, Explain, idempotency) | `store.timeout-ms` 5 s per call on the store-call pool (`store.threads` 16, no queue); `store.retries` 1 extra attempt, `store.backoff-ms` 100, **only** for retryable store error classes (throttling, server error, timeout); storage's retrier already retries inside each call (5 attempts, STORAGE.md §7). A graph page is at most `depth` one-hop queries (storage), each under this deadline as one call |
| Workflow circuit breaker | opens after `breaker.failure-threshold` 5 consecutive downstream failures (502, 504, throttled 503); 503 `SERVICE_UNAVAILABLE` while open for `breaker.open-ms` 30 s; then one trial |
| Read circuit breaker (SV10-2) | the same settings, separate state, on the Evidence, Graph and Explain store reads (`GuardedReads`): a 502, 504 or throttled 503 outcome counts, a typed answer (found, 404, 400 or 422 refusal) closes it, pool saturation releases a trial; while open, 503 `SERVICE_UNAVAILABLE` without reaching the store |
| Readiness | 503 `NOT_READY` while either breaker is open and its open window has not elapsed. `CircuitBreaker.readyNow` (SWO-2 MINOR-1, H13-14) is side-effect free: once the window has elapsed it is true (half open) without admitting or consuming the trial, so readiness recovers on a service that receives no traffic, and a probe never steals the trial from a real call. A not-ready `aws` process (section 7) is never ready |
| Rate limit | per API key token bucket: `rate-limit.requests-per-second` 20, `burst` 40; 429 `RATE_LIMITED` |
| HTTP | `http.handler-threads` 16, `http.handler-queue` 64; beyond them 429 `SERVICE_SATURATED` at once; `http.max-body-bytes` 64 KiB |
| Graph exploration bounds | `depth` 1..3, `limit` 1..200, 1..5 edge types, frontier cap 1,000 nodes per hop (422), cursor at most 4,096 characters: storage's, checked before any query |

Worker store calls are bounded by the storage adapters' API-call timeouts.

**Writes are retried (review R-P11-1B NIT-1).** `StoreCalls.call` applies the same bounded retry
(`store.retries`, `store.backoff-ms`, retryable store error classes only) to every call it makes,
writes included: the Query API's idempotency `put`, `markAnswered` and `markFailed` (the Q6
`REQUEST_INTERRUPTED` close included) and `Jobs.create`. Every one of these writes is conditional
or idempotent in storage (`ApiIdempotency.put`, the conditional `mark*` updates, `Jobs.create`'s
idempotent put), so a repeated attempt cannot create a second record or overwrite a newer one; it
is applied once, found unchanged, or refused by its condition. One consequence, read from the code
and not covered by a test: when a throttled or timed-out first `put` had in fact been applied, the
services' retry finds that record as `Existing` and the request is handled as a replay of itself
(a synchronous request is 409 `IDEMPOTENCY_IN_PROGRESS`, retryable; an asynchronous one replays
202 and ensures its job). The query worker does not use `StoreCalls`; its final `succeed` or `fail`
write (conditional on the job's lease) is attempted up to `worker.final-write-attempts` times on a
store error, then the job is left to lease recovery.

## 5. Authentication and authorization (D10-D2)

`Authorization: Bearer <key>`. Each configured key is `{id, sha256, scopes}`: a non-secret ID, the
SHA-256 (64 lowercase hex) of the key, scopes among `query`, `read`, `audit`. The presented key is
hashed and compared with every configured hash by `MessageDigest.isEqual`, without an early exit.
Missing: 401 `AUTH_REQUIRED`; malformed or unknown: 401 `AUTH_INVALID`; valid but without the
route's scope: 403 `FORBIDDEN`. Scopes: `query` for `POST /v1/query` and jobs; `read` for jobs,
evidence, graph and `/metrics` (D10-D9); `audit` for explain. `/healthz` and `/readyz` are public
and reveal nothing but `ok`, `ready` or `NOT_READY`. The key ID is the idempotency caller scope and
the access-log `keyId`. No raw key is configured, stored, logged or returned. Deployed: the hashes
are a JSON array in a Secrets Manager secret, injected by the container platform (the ECS task
definition's `secrets` entry, which names the secret by ARN) into the environment variable named by
`auth.keys-env` (`SCHOLARCHAIN_API_KEY_HASHES`). The deployed configuration sets no
`auth.keys-secret-arn`, so it carries no ARN and no account ID (H13-7); the key stays optional and
validated for local documentation. The services read only that
variable (no Secrets Manager SDK, no new dependency). Once `auth.keys-env` is set, `auth.keys` is
never read: a name that is not an environment variable name, or a variable that is absent from the
environment, fails startup with a fixed error that names the setting only
(`ServiceConfig.KeysEnvAbsent`; review R-P11-1D MINOR-3), so a deployment that forgot to inject the secret never
falls back to the file's local hashes. `Authorization` must be sent once: a repeated header is 400
`DUPLICATE_HEADER` (section 2). Every role, the worker included, needs at
least one hash, because every role serves `/metrics`. Tests generate random keys at run time and
configure only their hashes. Job IDs are random version-4 UUIDs; any caller with a `query` or
`read` key who knows a job ID can read it (no per-key job ownership). The OpenAPI document declares
one HTTP bearer security scheme per scope (`queryKey`, `readKey`, `auditKey`).

## 6. Configuration (`scholarchain.services`, example `scholarchain/services/application.example.conf`)

Keys: `role`, `backend` (`local-fixture` or `aws`), `aws.use-neptune` (default `true`),
`http.{host, port, handler-threads,
handler-queue, max-body-bytes, backlog}`, `auth.{keys, keys-env, keys-secret-arn}`,
`rate-limit.{requests-per-second, burst}`, `breaker.{failure-threshold, open-ms}` (both breakers),
`store.{timeout-ms, retries, backoff-ms, threads}`, `query.{sync-timeout-ms, in-progress-stale-ms,
workflow-threads}`, `idempotency.retention-seconds`, `jobs.{buckets, lease-ms,
hint-retention-seconds, skew-allowance-ms}`, `worker.{poll-ms, max-poll-ms, claim-page-size,
job-timeout-ms, progress-ms, renew-ms, final-write-attempts}`, plus the rag block
`scholarchain.rag.runtime` (read by `RuntimeSettings.load`, which refuses `planner.llm-enabled =
true`). Defaults are in `ServiceConfig.Defaults`. **Confirmed storage proposals:** idempotency
retention 24 h, lease 60 s, 4 buckets, hint retention 14 days, skew allowance 5 min; worker poll 1 s
backing off to 10 s, claim page 10, lease renewal every 20 s, stage writes every 0.5 s. No system
property or `${?VAR}` substitution is read; only the variable named by `auth.keys-env`. Every
error is collected and each key gives at most one error, which names the key and never its value
(review R-P11-1D NIT-6): a missing key, a value of the wrong type and a value outside its range all
give that key's single message (for example `must be an integer in 1..512`). `http.host` must be a
non-blank string. In the example file `auth.keys-env` is commented out, because setting it without
the variable fails startup.

The rag block is read with the injected environment (`RuntimeSettings.load(text, env)`): only
`SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID` and `SCHOLARCHAIN_RAG_BEDROCK_REGION`, and only onto an existing
`bedrock` block; a set variable without that block is a startup error. The semantic-context stage
switch is rag's `scholarchain.rag.runtime.semantic.enabled` (with `semantic.indexes`); the services
add no second switch.

### 6.1 The `aws` backend store section (SWO-1)

With `backend = aws`, `ServiceConfig.load` also loads the `scholarchain.store` section of the same
text through storage's `StorageSettingsLoader.loadRuntime(env, text)` (STORAGE.md section 1.1):
each key `scholarchain.store.<a>.<b>` is overridden by the environment variable
`SCHOLARCHAIN_STORE_<A>_<B>` (`ConfigLoader.envVarFor`), and `scholarchain.config-version` (1) by
`SCHOLARCHAIN_CONFIG_VERSION`. Errors name the key and its variable only, never the value. With
`local-fixture` the section is never read. `credentials` is `profile` (a named profile, local runs)
or `container` (the ECS task role through `ContainerCredentialsProvider`, never the default chain;
H13-13); `profile` and `neptune.loader-role-arn` are optional with `container`.

**Deployed configuration** `src/main/resources/scholarchain/services/application.aws.conf`
(build-engineer stages it in the image at `/app/config/application.conf`): `backend = "aws"`,
`auth.keys-env = "SCHOLARCHAIN_API_KEY_HASHES"`, no `keys-secret-arn` and no account ID (H13-7),
`credentials = "container"`, region and bucket Region `us-east-2`, table prefix
`scholarchain-course`, vector bucket `scholarchain-course-vectors`, Neptune port 8182, rag
`mode = "offline"`, `semantic.enabled = false`, `planner.llm-enabled = false`. The task must receive:

| Variable | Roles | Meaning |
|---|---|---|
| `SCHOLARCHAIN_SERVICE_ROLE` | every role | the role (already set by Terraform) |
| `SCHOLARCHAIN_SERVICES_CONFIG` | every role | `/app/config/application.conf` (already set) |
| `SCHOLARCHAIN_API_KEY_HASHES` | every role | the key hashes, from the secret (already set by ARN) |
| `SCHOLARCHAIN_STORE_ROOT` | every role | `s3://<bucket>/<prefix>` store root |
| `SCHOLARCHAIN_STORE_GRAPH_ROOT` | every role | `s3://<bucket>/<prefix>` graph-run root |
| `SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT` | every role | the Neptune cluster endpoint host |

Every role needs the three store variables, because the store section is validated as a whole;
only query-api, query-worker (root, graph root, endpoint) and graph-api (endpoint) use them at run
time. Optional: `SCHOLARCHAIN_STORE_NEPTUNE_PORT`, `SCHOLARCHAIN_STORE_DYNAMODB_TABLE_PREFIX`,
`SCHOLARCHAIN_STORE_VECTORS_BUCKET`, `SCHOLARCHAIN_STORE_REGION`,
`SCHOLARCHAIN_STORE_BUCKET_REGION`. `SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID` and
`SCHOLARCHAIN_RAG_BEDROCK_REGION` must **not** be set with this file (it has no `bedrock` block;
live synthesis needs a configuration change and a human decision, H13-2).

## 7. Composition and dependency graph

`Main` is the only main class, so the services jar keeps one `Main-Class` and the image's `java
-jar` entry point needs no build change: the evidence-api, graph-api and explain-api entry points
are the same jar with `SCHOLARCHAIN_SERVICE_ROLE` set. The configuration file path comes from the
first argument or `SCHOLARCHAIN_SERVICES_CONFIG`. Roles: `query-api`, `query-worker`, `jobs-api`,
`evidence-api`, `graph-api`, `explain-api` (each independently scalable) and `local` (all routes
and the worker in one process, for the local fixture). Startup uses `RuntimeWorkflow.create` with
the grammar-only `QueryPlanner` (no LLM planner can be passed, L9-7) and fails on any configuration
error or when no key hash is configured.

**`aws` backing (SWO-1, `Backing.aws`, `compose/AwsBacking.scala`).** Role-scoped, so each role
calls only what its task role is granted (S13-1 M6). Every role builds the real repositories over
`<prefix>-query-session` (jobs, idempotency, sessions, audits, traces) and `<prefix>-evidence-bundle`
(bundles, evidence index; large bundles under the store root); building them sends nothing.

| Role | At startup | Per request |
|---|---|---|
| query-api, query-worker | storage `LiveGraphRun.open` (registry `ACTIVE` of `DYNAMODB#<prefix>`, `RUN#` `LOADED`, the entity-link registration, the S3 manifest read and verified, windows), then rag `LiveRuntime.aws` (stages over the caches, the run's tables, Neptune when `aws.use-neptune`) | the workflow; records written to the tables the routes read |
| graph-api | registry `ACTIVE` of `DYNAMODB#<prefix>` and its `RUN#` entry (`LOADED`); no graph run is opened | Neptune (G1, G2); the Neptune client is built on the first graph request |
| jobs-api, evidence-api, explain-api | nothing | their tables (and S3 for a large bundle); no query runs (the runner refuses with `QUERY_NOT_SERVED`, unreachable because no query route is served) |
| local | refused (exit 2): the all-routes role is `local-fixture` only | — |

Refused at startup (exit 2), before any client exists: role `local`, and offline placeholder table
names or roots (`OFFLINE_PLACEHOLDER_STORE`). **Not ready** (the store or the ACTIVE run is not
usable now, for example `NO_ACTIVE_RUN` before the human-approved activation, `RUN_NOT_LOADED`, a
manifest verification failure, a store error): `Main` logs one error line
`service <role> is not ready: aws backing not composed: <reason> (<CODE>)`, serves only the ops
endpoints (`ServiceApp.notReadyServer`: `/healthz` 200, `/readyz` 503 `NOT_READY`, `/metrics` with
`read`; every other path 404 `NOT_FOUND`), runs no worker, and stays not ready until restarted (no
in-process retry). Never a fallback to the fakes (H13-1): the aws path imports no testkit and
`Backing.aws` refuses any backend other than `aws`. Tests use a test-only `AwsBackingPort` over the
fakes (`AwsBackingSuite`); the production port is `AwsBackingPort.live` (storage
`AwsRuntimeStores`). `Backing.close` (shutdown hook) deletes the graph run's download directory and
closes the SDK clients.

```text
query-api ──► QueryApi ──► QueryRunner ──► rag RuntimeWorkflow.runRequest ──► storage (graph, caches,
    │             │                                                            bundles, index, traces,
    │             ├──► ApiIdempotency (QuerySession)                            audits, sessions)
    │             └──► Jobs.create (QuerySession)
jobs-api ───► JobsApi ──► Jobs.get, QuerySessions.answer, EvidenceBundles.get        (StoreCalls)
query-worker ► QueryWorker ──► Jobs.recoveryStep / claimStep / renew / updateStage / succeed / fail
                    └──► QueryRunner (as above)
evidence-api ► EvidenceApi ──► EvidenceIndex.lookup, EvidenceBundles.get / forQuery   (GuardedReads)
graph-api ───► GraphApi ──► ExplorationCypher validators, GraphExploration.node / neighbours
                                                                                     (GuardedReads)
explain-api ─► ExplainApi ──► QueryAudits.get, ExecutionTraces.get, QuerySessions.answer
                                                                                     (GuardedReads)
every role ─► OpsApi (/healthz, /readyz), MetricsApi (/metrics) ◄── ServiceMetrics ◄── ApiServer,
              BoundedExecutor, CircuitBreaker, QueryApi (jobs created), QueryWorker (claims, outcomes)
```

The read APIs read the same repositories the workflow writes (`RuntimeRecords` and the
`QuerySession` table), never a copy. Module dependencies: services → core, rag, storage (CLAUDE.md
"Module boundaries"); nothing depends on services.

## 8. Idempotency and jobs

- `Idempotency-Key` (1..255 visible ASCII): record key = `ApiHashes.idempotencyKeySha256(keyId,
  key)`. Same key and request hash: the stored outcome replays (`Idempotent-Replayed: true`); a
  different hash: 409. Synchronous: the in-progress record is written first, the workflow runs once,
  then `markAnswered` or `markFailed` (every final status, transient ones included: a client
  retries a replayed error with a new key). **SWO-2 MINOR-2 (H13-14):** a replayed stored failure
  whose code is retryable (`SERVICE_SATURATED`, `SERVICE_UNAVAILABLE`, `WORKFLOW_TIMEOUT`, the 502
  and 504 downstream codes) keeps its code, status and `retryable = true`, but its message is the
  fixed `ErrorCatalog.ReplayedRetryableMessage` (OpenAPI `x-replayed-retryable-message`): it is a
  replayed outcome, and the request must be sent again with a new Idempotency-Key, because the same
  key replays the same failure for the whole retention. `REQUEST_INTERRUPTED` keeps its own text,
  which already says this. No storage change. A second request while in progress: 409
  `IDEMPOTENCY_IN_PROGRESS`. **Q6:** a record still in progress after `query.in-progress-stale-ms`
  (120 s, above the 30 s deadline) was left by a crash; the next request with that key closes it by
  one conditional `markFailed(500, REQUEST_INTERRUPTED)` and replays that error.
- Asynchronous (STORAGE.md §18.2 "Across repositories"): the idempotency record (202, job ID) is
  written first, then `Jobs.create`; every replay reads the job and re-creates the identical
  `QUEUED` record (same run ID and creation time) when it is missing, so no replayable record lacks
  a job. A request without a key creates the job only.
- Worker (`QueryWorker.step`): one `recoveryStep` page per bucket, then `claimStep` per bucket
  round-robin until one claim; keeps every `ClaimPass` and `RecoveryPass` (STORAGE.md "Cursor
  policy"; the first recovery pass starts at the beginning). A heartbeat writes the stage the rag
  callback set (the callback only stores a reference, never blocks; review MIN-3) and renews the
  lease. Outcomes: `SUCCEEDED` with the answer ID; `FAILED` with a fixed-text `JobError` (422
  rejections keep their field paths); a retryable failure below `JobRecord.MaxAttempts` (3) is
  released to lease-expiry recovery instead, and fails at the last attempt; a lost lease writes
  nothing more. `run()` sleeps after idle steps (backoff) and stops on `stop()`.

## 9. `/metrics` (D10-D9)

`GET /metrics`, `read` scope, on every role; Prometheus text exposition 0.0.4
(`text/plain; version=0.0.4; charset=utf-8`), every family with `# HELP` and `# TYPE`, every series
labelled `service="<role>"`. All values are real in-process counters or live pool readings at scrape
time (`ServiceMetrics`); every counter starts at zero when the process starts, nothing is estimated,
sampled from configuration or persisted. A refused scrape is a normal JSON error (401, 403, 429).

| Family | Type | Labels | Source |
|---|---|---|---|
| `scholarchain_http_requests_total` | counter | `route` (template, or `unmatched`), `status_class` (`2xx`..`5xx`) | `ApiServer`, after each response |
| `scholarchain_http_request_duration_seconds` | histogram (buckets 0.005 .. 60 s, `_sum`, `_count`) | `route` | `ApiServer`, measured from request start to response end |
| `scholarchain_http_handler_threads_active`, `_handler_threads`, `_queue_depth`, `_queue_capacity` | gauge | — | the handler pool and its queue |
| `scholarchain_http_saturated_total` | counter | — | requests answered 429 `SERVICE_SATURATED` by the dispatcher |
| `scholarchain_executor_threads_active`, `_executor_threads` | gauge | `pool` (`store-call`, `workflow`) | `BoundedExecutor` |
| `scholarchain_executor_rejected_total`, `_executor_timeouts_total` | counter | `pool` | `BoundedExecutor` (saturation, deadline interrupts) |
| `scholarchain_circuit_breaker_open` | gauge 0/1 | `breaker` (`workflow`, `read`) | `CircuitBreaker` |
| `scholarchain_circuit_breaker_opened_total` | counter | `breaker` | `CircuitBreaker` |
| `scholarchain_jobs_created_total` | counter | — | `QueryApi`: jobs this process created (not replays) |
| `scholarchain_worker_claims_total` | counter | — | `QueryWorker` claims |
| `scholarchain_worker_jobs_total` | counter | `outcome` (`succeeded`, `failed`, `released`, `lost`, `unrecorded`) | `QueryWorker` |
| `scholarchain_worker_recovered_total` | counter | `state` (`QUEUED`, `FAILED`) | lease-expiry recovery by this worker |
| `scholarchain_worker_step_errors_total` | counter | `step` (`claim`, `recovery`) | failed worker store steps |

Job counts are the transitions this process made, not the number of jobs per state in the store: a
store-wide count would need a table scan, which D10-D4 forbids. A client path, key, header or
question never becomes a label (route labels are route templates). Public exposure of `/metrics`
in a deployment is a later infrastructure decision (D10-D9).

## 10. OpenAPI contract

`src/main/resources/openapi/scholarchain-v1.yaml` (OpenAPI 3.0.3, in the JSON subset of YAML 1.2,
so it is valid YAML and the tests read it with ujson; no new dependency). It holds every route of
section 2 with its scope (`x-scopes` and the security schemes), parameters, headers (`X-Request-Id`,
`X-Trace-Id`, `Idempotency-Key`, `Idempotent-Replayed`, `Location`, `Retry-After`,
`WWW-Authenticate`, `Allow`), the error catalog (`x-error-catalog`), per operation the error codes
it can return (`x-error-codes`) and one response per status, schemas of the core wire contracts and
of every response, and examples with placeholder values only. `OpenApiContractSuite` checks, both
ways: documented operations = implemented routes; scopes; the catalog code for code (status,
retryable, message); each operation's documented statuses = the statuses of its codes plus its
success statuses, and every catalog code is used; every `$ref` resolves; error examples carry
their code's catalog text; request examples read with the strict core reader; enumerations and
request sections equal the core values; every success example has the structure of a live response
(the same keys at every level; every array element on both sides is compared, each against the
element at the same index on the other side or that side's last element; a null on one side and
a value on the other is a mismatch unless the schema at that position is `nullable`, and a
position with no schema allows no such null; review R-P11-1B NIT-3) and every response schema
lists exactly the live keys; and a battery of live probes whose statuses
and codes must be documented for their operation. documentation-engineer only links to this file.

## 11. README coverage (Phase 10 items and gate)

| README item | How it is met |
|---|---|
| Evidence API: provenance | `provenance` (stored core `Provenance`), `sourceDataset`, `snapshot` |
| Evidence API: source record | `sourceRecordIds` (provenance), `workId` |
| Evidence API: source URI | `sourceUri` |
| Evidence API: graph path or text pointer | `graphPath`; `chunkId` (text pointer); `sourceUri` is the content address of a `RANKING` text. `textS3Uri` and `textHash` are not stored per item: listed in `notStored`, never filled |
| Evidence API: compact supporting content | `text`, at most 2,000 characters, with `textTruncated` |
| Explain: QueryPlan | `plan` (the audit's normalized plan) |
| Explain: stages executed | `audit.stageLatencyMs` as stored. It holds every stage name (0 for a stage not timed: rag `StageTimer.latencies`), so it does not record which stages did work; the services do not infer it |
| Explain: prompt versions, model versions | `audit.promptVersions`, `audit.jsonSchemaVersions`, `audit.modelId`, `audit.modelVersion`, `plan.plannerVersion` |
| Explain: evidence IDs | `audit.evidenceIds`, `audit.evidenceBundleId`, per-claim `evidenceIds` |
| Explain: score components | `executionTrace.scoreComponents` with its stored marker (`NOT_APPLICABLE` without semantic retrieval, `NOT_INSTRUMENTED` with it, RAG.md 13.14) |
| Explain: counters | `executionTrace.retryCounters`, `.cacheCounters` (stored `NOT_INSTRUMENTED`), `audit.inputTokens`, `.outputTokens` (null when not recorded), `audit.stageLatencyMs`, `.totalLatencyMs` |
| Explain: retrieval modes, template IDs, indexes, filters | `executionTrace.retrievalModes`, `.queryTemplateIds`, `.indexesQueried`, `.metadataFilters` with their stored markers |
| Explain: verification status | `verificationStatus`, `claimVerification.claims[].verificationStatus` |
| Explain: no hidden chain-of-thought | nothing of the kind is stored (the audit holds versions and IDs; prompt text is not stored), so none can be returned |
| Graph: bound depth, edge types, result count, timeout; reject unbounded exploration | section 2 parameters and section 4 (storage bounds, frontier cap 422, 5 s deadline 504) |
| Pagination or cursoring | `nextCursor` / `links.next`; tested across page boundaries |
| `/metrics` when the deployment permits | behind `read` (D10-D9), section 9 |
| Gate: routes do not embed retrieval algorithms | section 1 |
| Gate: error responses include trace IDs | every error body has `traceId` (= `X-Trace-Id`); tested per API |
| Gate: health checks do not expose secrets | `/healthz`, `/readyz` bodies are fixed (`ok`, `ready`, `NOT_READY`) |
| Gate: request and response examples match contract tests | `OpenApiContractSuite` (section 10) |
| Gate: an end-to-end API test reaches an evidence-backed answer on bounded fixtures | `LifecycleSuite` (synchronous and asynchronous: query, job result, evidence for every cited ID, explain, graph neighbours of a cited researcher) and `QueryApiSuite` |

## 12. Verified only on fakes, deviations, open items

- All tests run on storage's `FakeKeyValueTable` and `FakeGraph` with the placeholder
  `LocalFixture`, on `127.0.0.1` ephemeral ports. No AWS store, Secrets Manager injection, container
  platform or load balancer was exercised. The `aws` backend (Phase 13) is tested only through a
  test-only port over the fakes; `AwsBackingPort.live`, container credentials, the IAM grants per
  role and the startup cost of the manifest verification are unverified against AWS. The graph
  queries' openCypher features are `[U]` against Neptune (STORAGE.md section 18.9).
- A not-ready `aws` process does not retry its composition; it becomes ready only after a restart
  (for example a new ECS deployment) once the ACTIVE run is usable. The Neptune `ACTIVE` item is not
  checked against the DynamoDB one (`consistentWith` is empty; no Neptune cluster resource ID is
  configured).
- Deviations from the README contract: `queryId` is `qp1:` and `jobId` is `run1:` (D10-D3), not
  `qry-`/`job-`; no `answer.researchers` table (section 2); 405 and the 400 size cap (section 3);
  `QUERY_BOUND_EXCEEDED` is 422 (section 3); evidence `textS3Uri` and `textHash` are not stored
  (`notStored`); the per-query evidence route is `/v1/queries/{queryId}/evidence`, as the README's
  `links.evidence` names it.
- A replayed 422 loses its `fields` (the idempotency record stores the code only).
- IDs that contain `/` must be sent with `/` encoded as `%2F` (section 2); an unencoded `/` inside
  an ID is 404 `NOT_FOUND` by design (SV10-2R). An independent test that also expects the
  unencoded form to resolve is an open item for the orchestrator and the human.
- An interrupted run thread that ignores interruption keeps running after its deadline; its later
  writes are idempotent and its outcome update is refused by the conditional write. The same holds
  for a store call interrupted at its deadline.
- The `local-fixture` backend keeps state per process; separate role processes share nothing
  locally (use role `local`).
- `/metrics` counts are per process and restart at zero; aggregation across replicas is the
  scraper's.
