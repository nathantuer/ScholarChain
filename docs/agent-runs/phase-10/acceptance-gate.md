# Phase 10 human acceptance gate report

Phase 10: expose the runtime through RESTful microservices (README.md:1576-1658). Prepared by the
orchestrator on 2026-11-26 from commit `052f0e5` plus the uncommitted working tree. **Status: ACCEPTED by the human
on 2026-11-26 as complete for local implementation and validation (G10-3).** This is local validation on
offline fakes and localhost only; no AWS validation was performed. **Committed and pushed by the human:
`5b319626ef848886e7851676ceafe090250b753c`** (`HEAD` = `main` = `origin/main`, verified read-only); see
`human-gate.md` and `commit.txt`. Git is human-only (CLAUDE.md rule 10).

Evidence: `decision-register.md`, `progress-ledger.md`, `checks.md`, `work-orders/`, `agent-reports/`,
`reviews/` in this directory.

## 1. Summary

All six README API groups, every required HTTP behaviour, all ten required tests and every gate item are
implemented in `modules/services` on the JDK HTTP server, with no new dependency. The Phase 9 entry
requirements (L9-4..L9-7, MINOR-A, NIT-1, NIT-2) were completed and independently validated before any
service code was written. The final independent review (R-P10-2) verdict is **APPROVE**, with no BLOCKER
or MAJOR finding and nothing classified as a genuine security or material correctness failure under
G10-2. The final orchestrator `sbt -batch check` passed: EXIT=0, 0 failed, 0 errors.

No AWS API call, paid model call, paid service, Terraform operation, deployment or Git mutation was made.
Cost: $0. No hook, guard, permission or safety control was modified. The live LLM planner stays
disabled and cannot be enabled through the services.

## 2. Independent review verdicts

| Review | Scope | Verdict |
|---|---|---|
| R-P10-1 | Core, storage, rag, entry requirements | REQUEST-CHANGES (3 MAJOR) → repaired |
| R-P10-1b | Re-review | REQUEST-CHANGES (2 MAJOR) → repaired |
| R-P10-1c | Re-review | REQUEST-CHANGES (1 MAJOR, 1 MINOR) → G10-1 |
| R-P10-1d | G10-1 scope | APPROVE (stop-rule question Q3 → G10-2) |
| R-P10-1e | G10-2 scope | APPROVE |
| **R-P10-2** | **Final, all Phase 10 changes** | **APPROVE** (2 MINOR, 3 NIT, all nonblocking) |

## 3. Exact test and benchmark results

Final orchestrator `sbt -batch check` (after T10-2, SV10-2R, T10-2F): **EXIT=0**,
`markTestRun: wrote .claude/.last-test-run (inputs-sha256=a30849bcb24727de1b56096d0fccabac73764005750bffd710fe8ae28a580944 over 757 relevant files)`.

| Module | Passed | Failed | Errors | Ignored | Phase 9 baseline |
|---|---|---|---|---|---|
| core | 598 | 0 | 0 | 0 | 598 at the first Phase 10 check (includes the 36 new D10-1 contract tests) |
| storage | 638 | 0 | 0 | 4 (credential-gated ITs) | 578 |
| rag | 394 | 0 | 0 | 3 (live ITs, baseline) | 237 |
| services | 119 | 0 | 0 | 0 | 0 (new) |
| tests (cross-module) | 1214 | 0 | 0 | 0 | 243 |
| batch modules (unchanged) | 654, 257, 147 | 0 | 0 | 1 | same |

Benchmark: T9BenchmarkSuite "questions passed 36 / 36; GRAPH 356/356; SEMANTIC 21/21" with unchanged
expectations; through the API, T10ApiBenchmarkSuite "36 / 36 questions matched (status, text, assertions,
oracle)", every cited evidence ID resolving through the Evidence API. Contract coverage: 94 of 97
documented (operation, status) pairs observed (healthz/readyz/metrics 500 not producible black-box).
Generated adversarial sweeps found no counter-example: 376 (invariant), 492 (positional words), 672
(follow-up clauses). Every intermediate check is in `checks.md` (all EXIT=0).

## 4. Route table

| Route | Scope | Served by role | Result |
|---|---|---|---|
| GET /healthz | public | every role | 200 {"status":"ok"} |
| GET /readyz | public | every role | 200 ready, or 503 NOT_READY while the workflow or read breaker is open |
| GET /metrics | read | every role (query-worker included) | Prometheus text 0.0.4 from live counters |
| POST /v1/query | query | query-api, local | 200 sync answer (abstentions included, L9-3) or 202 {queryId, mode, jobId, status, statusUrl} + Location |
| GET /v1/jobs/{jobId} | query or read | jobs-api, local | 200 {jobId, queryId, state, stage, attempts, maxAttempts, createdAt, updatedAt, resultUrl, error} |
| GET /v1/jobs/{jobId}/result | query or read | jobs-api, local | 200 answer; 409 JOB_NOT_FINISHED; FAILED: typed error |
| GET /v1/evidence/{evidenceId} | read | evidence-api, local | provenance, source record IDs, source URI, graph path or chunk pointer, compact text ≤ 2,000 chars; occurrence FIRST_BY_QUERY_ID |
| GET /v1/queries/{queryId}/evidence | read | evidence-api, local | exact per-query occurrences (QUERY) |
| GET /v1/graph/nodes/{nodeId} | read | graph-api, local | node or 404 |
| GET /v1/graph/nodes/{nodeId}/neighbors | read | graph-api, local | direction out/in/both (default both), depth 1..3 (1), limit 1..200 (25), edgeTypes from the allow-list (all five), keyset cursor |
| GET /v1/explain/{queryId} | audit | explain-api, local | stored plan, audit, execution trace with markers, claim outcomes; no chain-of-thought |

IDs are one percent-encoded path segment (a "/" inside an ID is sent as `%2F`). Path versioning `/v1/`.
Every response carries `X-Request-Id` and `X-Trace-Id` (the `run1:` run ID). OpenAPI:
`modules/services/src/main/resources/openapi/scholarchain-v1.yaml`.

## 5. Status-code mapping

| Status | Codes |
|---|---|
| 200 | answers including abstentions (IDENTITY_NOT_FOUND) |
| 202 | asynchronous job accepted |
| 400 | INVALID_JSON, INVALID_REQUEST (field paths), REQUEST_TOO_LARGE, INVALID_CONTENT_TYPE, INVALID_IDEMPOTENCY_KEY, INVALID_JOB_ID, EMPTY_QUESTION, QUESTION_TOO_LONG, INVALID_EVIDENCE_ID, INVALID_QUERY_ID, INVALID_NODE_ID, INVALID_QUERY_PARAMETER, INVALID_DEPTH, INVALID_LIMIT, INVALID_DIRECTION, INVALID_EDGE_TYPE, INVALID_CURSOR |
| 401 / 403 | AUTH_REQUIRED, AUTH_INVALID (WWW-Authenticate: Bearer) / FORBIDDEN |
| 404 | NOT_FOUND, JOB_NOT_FOUND, EVIDENCE_NOT_FOUND, QUERY_NOT_FOUND, NODE_NOT_FOUND |
| 405 | METHOD_NOT_ALLOWED (Allow) |
| 409 | IDEMPOTENCY_CONFLICT, IDEMPOTENCY_IN_PROGRESS, JOB_NOT_FINISHED |
| 422 | UNSUPPORTED_CONSTRAINT (fields + fixed reasons), UNSUPPORTED_OPERATION, LIMIT_OUT_OF_RANGE, WINDOW_NOT_COMPUTED, PLAN_INVALID, QUERY_BOUND_EXCEEDED |
| 429 | RATE_LIMITED, SERVICE_SATURATED (Retry-After) |
| 500 | INTERNAL_ERROR, REQUEST_INTERRUPTED, ATTEMPTS_EXHAUSTED, runtime contract codes (EVIDENCE_INVALID, CLAIM_INVALID, ANSWER_INVALID, ANSWER_CONTRACT_VIOLATION, AUDIT_INVALID, TRACE_INVALID, INVALID_TRACE_ID) |
| 502 | DOWNSTREAM_FAILURE, six *_NOT_PERSISTED codes |
| 503 | SERVICE_UNAVAILABLE (breaker open), DOWNSTREAM_THROTTLED, NOT_READY |
| 504 | WORKFLOW_TIMEOUT, DOWNSTREAM_TIMEOUT |

Every error body is `{error, message, traceId, retryable}` (+ `fields`), with the message taken from a
fixed catalog by code; no question text, header, path segment, parameter, cursor, reader, runtime or store
message is ever echoed (sentinel tests over bodies, headers and log lines).

## 6. Timeout policy

- Synchronous workflow: 30 s on a 4-thread pool with no queue, then interrupt and 504 (rag's own stage
  budgets apply inside). Asynchronous job run: 120 s.
- Store calls from the APIs: 5 s deadline (504), one extra retry (100 ms) for retryable classes only, on
  top of storage's 5-attempt retrier.
- Circuit breakers (workflow and read path): open after 5 consecutive downstream failures (502, 504,
  throttled 503), stay open 30 s, then admit one trial; 503 while open.
- Rate limit 20 requests/s per key, burst 40. HTTP: 16 handler threads, queue 64, 64 KiB body cap,
  immediate 429 beyond capacity.
- Graph: depth ≤ 3, limit ≤ 200, ≤ 5 edge types, 1,000-node frontier cap per hop (422), cursor ≤ 4,096
  characters, all checked before any store call; Neptune adapter timeout `neptune.query-timeout-seconds`.
- Worker: poll 1 s backing off to 10 s, claim page 10, lease 60 s renewed every 20 s, stage written every
  0.5 s, final write up to 3 tries, at most 3 attempts per job, lease-expiry recovery with 5 min skew
  allowance; idempotency retention 24 h; 4 queue buckets; 14-day hint retention.

## 7. Dependency graph and authentication

```text
query-api    -> QueryApi    -> QueryRunner (rag RuntimeWorkflow.runRequest) + ApiIdempotency + Jobs.create
query-worker -> QueryWorker -> Jobs (claimStep, recoveryStep, renew, updateStage, succeed, fail) + QueryRunner
jobs-api     -> JobsApi     -> Jobs.get, QuerySessions.answer, EvidenceBundles.get
evidence-api -> EvidenceApi -> EvidenceIndex.lookup/lookupInQuery, EvidenceBundles.get/forQuery
graph-api    -> GraphApi    -> ExplorationCypher validators, GraphExploration.node/neighbours
explain-api  -> ExplainApi  -> QueryAudits.get, ExecutionTraces.get, QuerySessions.answer
every role   -> OpsApi, MetricsApi <- ServiceMetrics (server, executor, breakers, query API, worker)
read APIs through GuardedReads (StoreCalls deadline + read breaker)
module edges: services -> core, rag, storage (no other module depends on services)
```

One main class `scholarchain.services.Main` selects the role from `SCHOLARCHAIN_SERVICE_ROLE` (sbt-assembly
main class confirmed; Dockerfile unchanged). The `local` role combines all routes and the worker over the
in-memory fixture; the `aws` backend refuses startup (AWS integration deferred).

Authentication (D10-D2): `Authorization: Bearer <key>`; only SHA-256 hashes are configured; the key's hash
is compared with every configured hash using `MessageDigest.isEqual` with no early exit; scopes `query`,
`read`, `audit`; 401 missing or invalid, 403 wrong scope, checked before the body is read. Deployed hashes
come from the environment variable named by `auth.keys-env`, which the container platform fills from the
Secrets Manager secret `auth.keys-secret-arn`. Tests generate keys at run time; no key literal exists in
any file; the example configuration holds placeholders only.

## 8. Remaining limitations (all nonblocking under G10-2)

Service behaviour (R-P10-2): MINOR-1 readiness stays 503 after a breaker's open window until a trial call
succeeds (fix or accept before health checks are wired, Phases 12/14); MINOR-2 replayed transient sync
failures say "retry later" for the 24 h retention (clients must use a new key); NIT-1 stale open item in
SERVICES.md; NIT-2 async 422 loses field reasons; NIT-3 workflow breaker also counts 500; no per-key
ownership of jobs, evidence or explain (unguessable ID plus scope); replayed 422 loses its field list;
400 instead of 413 for oversized bodies; 405 added; 422 for QUERY_BOUND_EXCEEDED; no README
`answer.researchers` table (the runtime returns claims; not fabricated); `qp1:`/`run1:` IDs instead of the
README's illustrative `qry-`/`job-`; per-process metrics; an interrupted run thread may keep running
(writes idempotent); T10-2 N1 repeated edge types deduplicated, N2 oversized body connection not drained,
N4 cursors tamper-evident not authenticated.

Verified on fakes only: DynamoDB conditional semantics and the synthetic ExclusiveStartKey, openCypher
G1/G2 on Neptune (`IN $list` sizes, `RETURN DISTINCT … ORDER BY … LIMIT`), Secrets Manager injection,
load-balancer readiness. Later infrastructure (infra-engineer Terraform, human-applied): TTL on
`expiresAt`, IAM for the key prefixes `JOB#`, `JOBQ#`, `IDEMPOTENCY#`, `TRACE#`, `EVIDENCE#`,
`neptune_query_timeout`, injection of `SCHOLARCHAIN_API_KEY_HASHES` and `SCHOLARCHAIN_SERVICE_ROLE`; claim
passes read every queue hint until TTL is on (MIN-B); a bounded NeptuneIT/DynamoDbIT run needs approval.

Planner (documented conservative refusals, not defects): over-refusals listed in `modules/rag/RAG.md`
§13.11 and §13.15 (for example "Rank the top 3 by distinct coauthors", "Could you please list …", "Which
researchers have been …", "…, and which of them are the top 3 …"); lexicon-only readings such as
"senior researchers" → applied topic; the trace marks template IDs, retries and caches
NOT_INSTRUMENTED; LLM ranking plans for non-ranking-form questions skip the backstop (planner disabled).

## 9. Decisions for the human at this gate

1. Accept or reject Phase 10.
2. F1 option (a) (orchestrator, endorsed by R-P10-2): IDs are one percent-encoded segment; the unencoded
   form is 404. Option (b) would accept unencoded "/" by greedy matching.
3. MINOR-1 and MINOR-2 dispositions (accept now, fix before deployment, or fix now).
4. MIN-A fail-closed ("Which leading/top researchers …" refused) and the retained "top/leading <noun> by
   <metric>" exception; R-P10-1c policy items (a)-(g); R-P10-1e notes N1-N3.
5. MIN-1 (R-P10-1): the offline scripted-LLM helper was removed from public main code (test-only
   package-private route); reversible.
6. R1 disposition (T10-1): residual forms refused rather than accepted as limits.
7. Carried from D10-1: whether `idempotencyKeySha256` (tagged hash-v1 encoding, a persisted key formula,
   not a stable ID) needs stable-ID sign-off; ratification of the lenient `ApiQueryRequest` reader as an
   exception to CONTRACTS.md §6 (unknown and duplicate keys still rejected). NIT-B (R-P10-1).
8. Storage nits NIT-1, NIT-2 (R-P10-1b): test title and a crash-table note; no behaviour impact.

### 9a. Human gate decisions recorded (2026-11-26)

| Item above | Decision |
|---|---|
| 1 | Accepted for local implementation and validation (G10-3) |
| 2 | F1 option (a) accepted (G10-4) |
| 3 | MINOR-1, MINOR-2 accepted for local completion; tracked for resolution before deployment (G10-5) |
| 4 | Conservative fail-closed ranking policies accepted; limitations preserved; no grammar expansion (G10-6) |
| 5 | Public scripted-LLM helper removal accepted; test-only access retained; live planner disabled (G10-7) |
| 6 | R1 conservative refusal accepted (G10-8) |
| 7 | `idempotencyKeySha256` ratified as a persisted key formula, not a stable entity ID; lenient `ApiQueryRequest` reader exception ratified, unknown and duplicate keys still rejected (G10-9); NIT-B accepted (G10-10) |
| 8 | Storage and documentation nits accepted (G10-10) |

Outstanding prerequisites for later phases (AWS backend integration, live storage validation, IAM, TTL,
`neptune_query_timeout`, readiness and replay fixes, secret injection, deployment) are tabled in
`decision-register.md`, "Outstanding prerequisites for later phases".

### 9b. Human-gate evidence status

| Check | Status |
|---|---|
| Human acceptance decision | Recorded (G10-3..G10-10, this file and decision-register.md) |
| Human review of the working tree before staging | Completed (human): matched the expected 23 modified files |
| Human filename security check before commit | Completed (human): no matches. Distinct from the orchestrator's credential-content scan in §10 |
| Staged inventory and `git diff --cached --check` | Completed (human): 168 files, 29,669 insertions, 238 deletions; no errors |
| Human commit | Completed: `5b319626ef848886e7851676ceafe090250b753c` |
| Human push | Completed: GitHub push succeeded; `HEAD`, `main`, `origin/main` at `5b31962` (orchestrator read-only check agrees) |
| AWS validation of any Phase 10 component | **Not performed** (deferred; see prerequisites) |

## 10. Process record

- Human decisions this phase: D10-D1..D10-D9 (plan approval), G10-1 (bounded fail-closed repair), G10-2
  ("and which/who" refusal; no further grammar expansion).
- Guard blocks, all reported and not retried: orchestrator B10 on a planning grep, a B2 compound
  marker-read, a B10 heredoc; agents' B10 blocks on Markdown or glob text in Bash (D10-1, R10-1, R10-1R,
  T10-2R, T10-2). None was worked around; documented workarounds (Write/Edit/Read tools) were used.
- Stop-hook refusals while checks ran concurrently were answered BLOCKED-ON; several subagents stalled
  after backgrounding a full check, so later work orders limited agents to module-scoped checks and the
  orchestrator ran every full check itself (§8.2).
- Deviations recorded: several agents edited Scala through sed or python in Bash (format checks passed);
  R10-2R used a temporary main-code shim (reverted, confirmed); R10-7R ran a reverted mutation check;
  the orchestrator overwrote `work-orders/T10-2R.md` and restored it from its record (the F1 order is
  `T10-2F.md`).
- Secret scan of `modules/`, `tests/` and this directory for credential-shaped strings (AWS key IDs,
  private-key headers, long bearer tokens, GitHub and Slack tokens): one match, the pre-existing Phase 8
  test literal "Bearer placeholder-not-a-secret" (ProviderSuites.scala:418). No credential found.

## 11. Changed-file inventory

Outside `docs/agent-runs/phase-10/` (all new evidence files) and the preserved, untracked
`docs/autograder-repair-backlog.md`: **23 modified, 87 new**.

Modified (23):
`modules/core/CONTRACTS.md`, `modules/core/src/test/resources/contracts/v1/field-sets.json`,
`modules/core/src/test/scala/scholarchain/core/Contracts.scala`, `…/ContractSuite.scala`;
`modules/rag/RAG.md`, `modules/rag/src/main/resources/scholarchain/rag/runtime.example.conf`,
`modules/rag/src/main/scala/scholarchain/rag/runtime/{OfflineRuntime,QueryPlanner,RuntimeModel,RuntimeSettings,RuntimeWorkflow,Stages}.scala`,
`modules/rag/src/test/scala/scholarchain/rag/runtime/{PlannerSuites,PopulationQualifierSuites,PreNominalFilterSuites,Repair3Suites,RepairSuites,ResidueSuites}.scala`;
`modules/storage/STORAGE.md`, `modules/storage/src/main/scala/scholarchain/storage/testkit/{FakeCypher,RuntimeFixture}.scala`;
`tests/src/test/scala/scholarchain/tests/runtime/{T9AdversarialSuite,T9ClosingRepairSuite}.scala`.

New (87):
- core (10): `modules/core/src/main/scala/scholarchain/core/json/ApiHashes.scala`, `…/model/ApiContracts.scala`,
  `…/validation/ApiValidators.scala`; `modules/core/src/test/resources/contracts/v1/{api-idempotency-record,api-query-request,evidence-index-entry,job-record,query-execution-trace}.json`;
  `modules/core/src/test/scala/scholarchain/core/{Phase10ContractSuite,Phase10Samples}.scala`.
- rag (13): `modules/rag/src/main/scala/scholarchain/rag/runtime/{ExecutionTracing,RequestConstraints}.scala`;
  `modules/rag/src/test/scala/scholarchain/rag/LlmPlannerAccessSuite.scala`;
  `modules/rag/src/test/scala/scholarchain/rag/runtime/{EntryRepairSuites,EntryRequirementSuites,PersistenceSuites,R10_3RSuites,R10_4RSuites,R10_5RSuites,R10_6RSuites,R10_7RSuites,R10RepairSuites,RequestConstraintSuites}.scala`.
- storage (11): `modules/storage/src/main/scala/scholarchain/storage/graph/ExplorationCypher.scala`,
  `…/repo/{ApiIdempotency,EvidenceIndex,ExecutionTraces,Jobs,RecordItems}.scala`, `…/runtime/GraphExploration.scala`;
  `modules/storage/src/test/scala/scholarchain/storage/fixtures/Phase10Fixtures.scala`,
  `…/graph/ExplorationSuites.scala`, `…/repo/{ApiRecordRepoSuites,JobsSuite}.scala`.
- services (39): `modules/services/SERVICES.md`; `modules/services/src/main/resources/openapi/scholarchain-v1.yaml`;
  `modules/services/src/main/resources/scholarchain/services/application.example.conf`;
  `modules/services/src/main/scala/scholarchain/services/Main.scala`;
  `…/app/{ErrorMapping,EvidenceApi,ExplainApi,GraphApi,JobsApi,Metrics,OpsApi,Ports,QueryApi,QueryWorker,Rendering}.scala`;
  `…/auth/ApiKeys.scala`; `…/compose/{LocalFixture,ServiceApp,ServiceConfig}.scala`;
  `…/http/{ApiError,ApiServer,Routing}.scala`; `…/resilience/Resilience.scala`;
  `modules/services/src/test/scala/scholarchain/services/{AuthSuite,CompositionSuite,ErrorModelSuite,EvidenceApiSuite,ExplainApiSuite,GraphApiSuite,HttpFoundationSuite,IdempotencySuite,JobsSuite,LifecycleSuite,MetricsSuite,OpenApiContractSuite,PathRoutingSuite,QueryApiSuite,ResilienceSuite,TestSupport}.scala`.
- tests (14): `tests/src/test/scala/scholarchain/rag/runtime/T10ScriptedLlmWiring.scala`;
  `tests/src/test/scala/scholarchain/tests/runtime/{T10AccountingSuites,T10EntrySuites,T10FollowUpClauseSuites,T10PositionalWordSuites,T10RepairSuites}.scala`;
  `tests/src/test/scala/scholarchain/tests/services/{ApiHarness,ApiSupport,OpenApiShapes,T10ApiBenchmarkSuite,T10ApiContractSuite,T10ApiExplainSuite,T10ApiRequiredSuite,T10ApiSecuritySuite}.scala`.

No build file, `project/*`, `.claude/*`, `CLAUDE.md`, `docs/agents.md`, Terraform or Docker file changed.
`modules/services/.gitkeep` is still present (now redundant; the human may remove it).

## 12. Proposed human staging commands (not run)

Review first: `git status --short` and `git diff --stat`. Then, from the repository root:

```bash
git add modules/core modules/storage modules/rag modules/services tests
git add docs/agent-runs/phase-10
git status --short
git commit -m "Phase 10: RESTful microservices for the runtime" -m "Query, Jobs and worker, Evidence, Graph exploration, Explain and ops APIs on the JDK HTTP server with scoped hashed API keys, typed fixed-text errors, idempotency, timeouts, bounded retries and circuit breakers, an OpenAPI contract and contract tests; Phase 9 entry requirements (L9-4..L9-7) and runtime persistence of evidence bundles, the evidence index and execution traces; jobs, idempotency and bounded graph exploration in storage; independent API and adversarial tests. Local implementation accepted; AWS integration deferred."
```

`docs/autograder-repair-backlog.md` is left unstaged (preserved, outside Phase 10). The commit message
carries no AI attribution trailer (CLAUDE.md rule 10). After committing, record the commit hash and the
gate decision in `decision-register.md`.
