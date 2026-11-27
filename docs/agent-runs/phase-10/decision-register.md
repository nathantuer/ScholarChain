# Phase 10 decision register

Phase 10: expose the runtime through RESTful microservices (README.md:1576-1658; REST API contract
README.md:2390-2574). Started 2026-11-26 from commit `052f0e5` (Phase 9 accepted, G9-16).

## Standing constraints (human, 2026-11-26)

- No AWS API calls, paid model calls, paid services, Terraform plan/apply/destroy or deployment. Project
  budget $25 total.
- No Git mutations (staging, commits, pushes, tags, history); Git is human-only (CLAUDE.md rule 10). No
  AI attribution trailers.
- No hook, guard, permission or safety-control modification; guard blocks are reported, never retried or
  bypassed.
- Preserve `docs/autograder-repair-backlog.md` and historical evidence; no unrelated backlog repairs.
- Phase 9 decisions G9-11..G9-16 remain binding. The live LLM planner stays disabled (L9-7).
- Preserve the 36-question benchmark, deterministic evidence verification, security safeguards and
  regression coverage. No test deleted, skipped or weakened to obtain a pass.
- All six API groups, HTTP behaviours, required tests, reporting items and gate items implemented.
  Smallest complete solution: no speculative abstractions, optional features, unnecessary dependencies or
  unrelated refactoring.
- Do not begin Phase 11. Stop at genuine blockers, unresolved human decisions, a new safeguard-class
  failure (stop rule), or the final acceptance gate. Routine stage transitions need no human approval.

## Decisions (human, 2026-11-26)

| ID | Decision | Requirements attached |
|---|---|---|
| D10-D1 | Built-in JDK HTTP server (`com.sun.net.httpserver`, Java 17) | No new dependency; no ledger change. |
| D10-D2 | Scoped static API keys (`query`, `read`, `audit`) | Stored only as hashes; constant-time comparison; 401 missing/invalid, 403 wrong scope. Never commit real credentials; never expose keys in logs, responses or configuration examples. Deployed keys by Secrets Manager ARN; local tests use test-only fixtures. |
| D10-D3 | `jobId` = the existing `run1:` request run ID | No new stable-ID formula. |
| D10-D4 | Asynchronous jobs on the existing persistence (QuerySession table via the `KeyValueTable` port) | Atomic conditional claims; bounded job processing; safe concurrent workers; idempotency; documented recovery of interrupted or abandoned jobs (lease expiry, bounded attempts); no unbounded polling or scans (bounded `Query` with limit only). |
| D10-D5 | New v1 `QueryExecutionTrace` record for explain | Every reported value reflects actual execution. No fabricated counters, retrieval activity, score components or cache hits. Unavailable or inapplicable information is marked explicitly as such. |
| D10-D6 | Accept the README request shape (`question`, `constraints`, `analysis`, `retrieval`, `output`) | A constraint that cannot be honoured, or that disagrees with the computed plan, returns a typed 422. No requested constraint is ever silently discarded. |
| D10-D7 | The json-plan ranking-base injection test may require "refused, or exactly unchanged, and never echoed" (as G9-12) | Pin the refusal reason (`UNSUPPORTED_OPERATION`). Preserve every other security assertion. |
| D10-D8 | The explicit metric after "by" takes precedence | Fixed uncertainty note naming both metrics from the enum when another metric phrase is present; unresolved ambiguity (two "by" metrics; several metrics without "by") refused. The note never echoes untrusted input. |
| D10-D9 | `/metrics` implemented, behind authorization (`read` scope) | Public deployment exposure is a later infrastructure decision. |

## In-phase decisions (human)

| ID | Date | Decision |
|---|---|---|
| G10-1 | 2026-11-26 | After R-P10-1c: approve one final, strictly bounded fail-closed repair (MAJ-C ambiguous post-metric qualifiers; MIN-D future or hypothetical requests), conservative refusal preferred, benchmark and security assertions preserved, independent regression tests, full check and independent review; no planner redesign or unrelated repair. Then proceed to SV10-1 without routine approval. Any further material correctness issue is reported under the stop rule; no automatic new repair cycle. Authorization boundaries unchanged. |
| G10-2 | 2026-11-26 | R-P10-1d Q3: refuse ambiguous compound ranking requests containing "and which/who" follow-up clauses (fail closed, narrowly scoped as the reviewer proposed: extend the back-reference refusal to clauses starting "which"/"who" after `and` or a clause comma). Independent regression tests, full check, scoped independent review; then proceed directly to SV10-1. No further expansion of the ranking grammar and no speculative planner repair rounds. Distinguish genuine security or material correctness failures (stop rule kept) from unsupported linguistic constructions and documented conservative refusals (nonblocking, documented for the final gate). Prioritize the REST microservices. Authorization boundaries unchanged. Continue autonomously to the final human acceptance gate or a genuine blocker. |

## Final gate decisions (human, 2026-11-26)

| ID | Decision |
|---|---|
| G10-3 | **Phase 10 accepted as complete for local implementation and validation** (offline fakes and localhost only; not AWS validation). |
| G10-4 | F1 option (a) accepted: IDs are one percent-encoded path segment; an unencoded "/" inside an ID is 404. |
| G10-5 | R-P10-2 MINOR-1 (readiness latch after a breaker's open window) and MINOR-2 (replayed transient sync failure text and retention) accepted for local completion; both tracked for resolution before deployment. |
| G10-6 | The documented conservative fail-closed ranking policies (G10-1, G10-2; MIN-A and the "top/leading <noun> by <metric>" exception; R-P10-1c policy items (a)-(g); R-P10-1e N1-N3) accepted. Documented limitations preserved; the ranking grammar is not expanded. |
| G10-7 | Removal of the public scripted-LLM helper accepted (R-P10-1 MIN-1); test-only package-private access retained; the live planner stays disabled. |
| G10-8 | R1's conservative refusal policy accepted (T10-1 R1: residual forms refused, not accepted as limits). |
| G10-9 | Ratified: `idempotencyKeySha256` (tagged hash-v1 encoding of "scholarchain/api-idempotency-key-v1", caller scope and key) as a persisted key formula, not a new stable entity ID. Ratified: the narrowly scoped lenient `ApiQueryRequest` reader exception to CONTRACTS.md §6, preserving rejection of unknown and duplicate keys. |
| G10-10 | Remaining nonblocking documentation and storage nits accepted (R-P10-2 NIT-1..3; R-P10-1b storage NIT-1, NIT-2; R-P10-1 NIT-B; T10-2 N1, N2, N4). |

### Outstanding prerequisites for later phases (not performed in Phase 10)

| Prerequisite | Owner when reopened | Phase |
|---|---|---|
| AWS backend integration of the services (`aws` backend currently refuses startup) | service-engineer, storage-engineer | before deployment (Phase 12-14) |
| Live storage validation: DynamoDB conditional semantics and synthetic ExclusiveStartKey; Neptune openCypher G1/G2 (`IN $list` sizes, `RETURN DISTINCT … ORDER BY … LIMIT`); bounded NeptuneIT / DynamoDbIT run with human approval | storage-engineer | Phase 12-15 |
| IAM for key prefixes `JOB#`, `JOBQ#`, `IDEMPOTENCY#`, `TRACE#`, `EVIDENCE#` | infra-engineer (Terraform, human-applied) | Phase 12 |
| TTL on QuerySession `expiresAt` (also bounds claim-pass cost, MIN-B) | infra-engineer (Terraform, human-applied) | Phase 12 |
| `neptune_query_timeout` | infra-engineer | Phase 12 |
| Readiness behaviour behind the load balancer (MINOR-1) and MINOR-2 replay text/retention | service-engineer | before deployment |
| Injection of `SCHOLARCHAIN_API_KEY_HASHES` from Secrets Manager and `SCHOLARCHAIN_SERVICE_ROLE` per service; public `/metrics` exposure decision (D10-D9) | infra-engineer, human | Phase 12-14 |
| Deployment, smoke tests | deploy-engineer, human | Phase 14 |

Commit: **`5b319626ef848886e7851676ceafe090250b753c`** ("Phase 10: implement RESTful microservices for
the runtime"), created and pushed to `origin/main` by the human on 2026-11-26; `HEAD`, `main` and
`origin/main` verified equal by the orchestrator (read-only). Human checks recorded in `human-gate.md`;
details in `commit.txt`. The prerequisites above remain outstanding; no AWS validation was performed.

## Final execution schedule (orchestrator, under the human's consolidation guidance)

One editing agent at a time (§8.3). The orchestrator runs `sbt -batch check` after every editing work
order and before accepting any COMPLETE (§8.2). Reviews are read-only.

| # | Work order | Agent | Scope | Depends on | Budget |
|---|---|---|---|---|---|
| 1 | D10-1 | domain-engineer | Core contracts: `ApiQueryRequest`, `JobRecord`/`JobState`, `ApiIdempotencyRecord`, `QueryExecutionTrace`, `EvidenceIndexEntry`; validators, frozen examples, CONTRACTS.md | — | 120 min |
| 2 | S10-1 | storage-engineer | Repos for jobs (conditional claim, lease, recovery), API idempotency, evidence index, execution traces; graph node lookup and bounded, cursored neighbours; fakes; STORAGE.md | 1 | 180 min |
| 3 | R10-1 | rag-engineer | Phase 9 entry requirements (L9-4, L9-5, L9-6, MINOR-A, NIT-1, L9-7 start guard) **and** persistence of bundle, evidence index and execution trace, plus stage progress callback (R10-1 and R10-2 combined: same owner, same files, one validation) | 2 | 240 min |
| 4 | T10-1 | test-engineer | Independent validation of the entry requirements before runtime exposure (L9-4, L9-5, L9-6, L9-7, D10-D7 revision with NIT-2, persistence round-trip) | 3 | 120 min |
| 5 | R-P10-1 | code-reviewer | Checkpoint: entry requirements, contracts, storage, rag persistence; no regression | 4 + check | 45 min |
| 6 | SV10-1 | service-engineer | HTTP foundation, middleware, auth, error model, resilience, Query API (sync/async, idempotency), Jobs API and worker, ops endpoints, composition and per-service entry points | 5 | 240 min |
| 7 | SV10-2 | service-engineer | Evidence, Graph exploration and Explain APIs, `/metrics`, OpenAPI contract and examples, contract tests | 6 | 210 min |
| 8 | T10-2 | test-engineer | Independent API tests: all ten required categories, end-to-end query-to-evidence lifecycle on bounded fixtures, adversarial security cases | 7 | 150 min |
| 9 | R-P10-2 | code-reviewer | Final verdict on every work-order, HTTP-behaviour and gate item | 8 + check | 60 min |
| 10 | Gate | orchestrator | Final human acceptance report | 9 | 30 min |

Consolidation notes: R10-1 and R10-2 are merged (same owner, dependent, one validation). Testing stays in
two test-engineer work orders, because the human requires independent validation of the entry
requirements before the runtime is exposed (T10-1 precedes SV10-1). build-engineer is dispatched only if
a service-engineer reports a genuine build need (per-service main class or Docker CMD); none is planned.
