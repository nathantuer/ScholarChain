# ScholarChain API reference

The authoritative contract is the OpenAPI 3.0.3 file owned by service-engineer:

**[`modules/services/src/main/resources/openapi/scholarchain-v1.yaml`](../modules/services/src/main/resources/openapi/scholarchain-v1.yaml)**
(title "ScholarChain runtime services", version 1.0.0). Design notes, status mapping, limits and
authentication: [`modules/services/SERVICES.md`](../modules/services/SERVICES.md) §2-§10. The
assignment's REST requirements are at assignment :2388-2579 ([`assignment.md`](assignment.md)).

This page is an index only. It does not copy or restate the schemas; where this page and the
contract differ, the contract governs.

## Operations (listed from the contract's `paths`)

| Method and path | operationId | Tag (service role) | Security scheme |
|---|---|---|---|
| `GET /healthz` | `healthz` | ops | none |
| `GET /readyz` | `readyz` | ops | none |
| `GET /metrics` | `metrics` | ops | `readKey` |
| `POST /v1/query` | `submitQuery` | query (query-api) | `queryKey` |
| `GET /v1/jobs/{jobId}` | `getJob` | jobs (jobs-api) | `queryKey` or `readKey` |
| `GET /v1/jobs/{jobId}/result` | `getJobResult` | jobs | `queryKey` or `readKey` |
| `GET /v1/evidence/{evidenceId}` | `getEvidence` | evidence (evidence-api) | `readKey` |
| `GET /v1/queries/{queryId}/evidence` | `getQueryEvidence` | evidence | `readKey` |
| `GET /v1/graph/nodes/{nodeId}` | `getGraphNode` | graph (graph-api) | `readKey` |
| `GET /v1/graph/nodes/{nodeId}/neighbors` | `getGraphNeighbors` | graph | `readKey` |
| `GET /v1/explain/{queryId}` | `explainQuery` | explain (explain-api) | `auditKey` |

All three schemes are HTTP Bearer API keys; only their SHA-256 hashes are configured, and deployed
hashes come from Secrets Manager (contract `components.securitySchemes`). Behind the deployed HTTP
API, the ops endpoints are not routed publicly (`scripts/smoke-test.sh` header, "ops-endpoints").

## Conventions stated in the contract

- Every response carries `X-Request-Id` and `X-Trace-Id` (a `run1:` ID); every error body is
  `{error, message, traceId, retryable}` with fixed text per code (`x-error-catalog`).
- IDs in paths are single percent-encoded segments: send `/` as `%2F` and `%` as `%25`.
- `POST /v1/query` accepts `"mode": "synchronous"` or `"asynchronous"`; the contract's examples use the
  question "How many coauthors does Alice Archer have?".
- `Idempotency-Key` on `submitQuery`; a reused key with a different body is 409 `IDEMPOTENCY_CONFLICT`.

## Validation status

- Local: contract tests observed 94 of 97 documented request-response pairs; benchmark 36 of 36
  through the API ([`phase-10/human-gate.md`](agent-runs/phase-10/human-gate.md) §1).
- Deployed: **not validated.** The services were deployed once in the Phase 14 live window, but every
  task exited with code 2 before serving a request, and the environment was destroyed afterwards
  (H14-58, H14-59 in [`phase-14/decision-register.md`](agent-runs/phase-14/decision-register.md)). No
  deployed response exists, so this page shows no response bodies.
- Local, on **placeholder** data: `POST /v1/query`, `GET /v1/evidence/{evidenceId}` and
  `GET /v1/explain/{queryId}` answered from the `local` role with the `local-fixture` backend
  ([`local-e2e-validation.md`](agent-runs/phase-14/local-e2e-validation.md), path A).

Request examples with placeholders: [`README.md` API examples](../README.md#api-examples).
