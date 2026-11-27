# Phase 10 human gate

> **STATUS (2026-11-26): Phase 10 ACCEPTED by the human (G10-3) as complete for local implementation and
> validation, committed and pushed by the human.** Commit:
> `5b319626ef848886e7851676ceafe090250b753c` ("Phase 10: implement RESTful microservices for the
> runtime"), equal to `HEAD`, `main` and `origin/main` (orchestrator read-only check). Validation was
> local only (offline fakes and localhost); **no Phase 10 component has been validated on AWS.** Phase 11
> has not begun.
>
> **Legend:** ☑ = completed (a check the orchestrator observed itself, or a check or decision the human
> explicitly reported) · ☐ = still outstanding.

- Phase: 10, RESTful microservices (README.md:1576-1658; REST contract README.md:2390-2574).
- Base commit: `052f0e5`. Phase 10 commit: `5b319626ef848886e7851676ceafe090250b753c`, authored and
  committed by the human. This gate record and `commit.txt` are not part of that commit.
- Evidence: `acceptance-gate.md` (final report), `decision-register.md` (D10-D1..D10-D9, G10-1..G10-10,
  outstanding prerequisites), `progress-ledger.md`, `checks.md`, `agent-reports/`, `reviews/`
  (final review R-P10-2: APPROVE), `work-orders/`.

## 1. README Phase 10 gate

Agent reviews and automated runs are evidence for the human; they are not the human's approval.

| Gate item | Evidence | Kind |
|---|---|---|
| Routes do not embed retrieval algorithms | R-P10-2 table (1); `modules/services/SERVICES.md` §1 | Agent review |
| Error responses include trace IDs | T10ApiContractSuite C6, T10ApiSecuritySuite S1; services ErrorModelSuite | Automated tests |
| Health checks do not expose secrets | T10ApiSecuritySuite S7; OpsApi fixed bodies (R-P10-2) | Automated tests, agent review |
| Request and response examples match contract tests | services OpenApiContractSuite; T10ApiContractSuite (94 of 97 documented pairs observed) | Automated tests |
| At least one end-to-end API test reaches an evidence-backed answer on bounded fixtures | T10ApiRequiredSuite R10; services LifecycleSuite | Automated tests |

Required run (README :1648): orchestrator `sbt -batch check`, EXIT=0, 0 failed, 0 errors; core 598,
storage 638 (4 ignored), rag 394 (3 ignored), services 119, tests 1214, batch modules 654, 257, 147
(1 ignored); `inputs-sha256=a30849bcb24727de1b56096d0fccabac73764005750bffd710fe8ae28a580944` over 757
relevant files (`checks.md`). Benchmark 36/36 directly and through the API. Not rerun after acceptance.

## 2. Human checks

| | Check | Result | Reported by |
|---|---|---|---|
| ☑ | Acceptance decision and dispositions | G10-3..G10-10 (`decision-register.md`) | Human |
| ☑ | Working-tree review before staging | Matched the expected 23 modified files | Human |
| ☑ | Filename security check | No matches | Human |
| ☑ | Staged inventory | 168 files, 29,669 insertions, 238 deletions | Human |
| ☑ | `git diff --cached --check` | No errors | Human |
| ☑ | Commit | `5b31962` | Human |
| ☑ | Push to GitHub | Succeeded; `HEAD`, `main`, `origin/main` all at `5b31962` | Human |
| ☑ | Untracked files after commit | Only the preserved `docs/autograder-repair-backlog.md` | Human |
| ☑ | Commit hash and branch pointers | `git rev-parse HEAD main origin/main` all `5b319626ef848886e7851676ceafe090250b753c`; `git status --short` shows only the backlog | Orchestrator (read-only) |
| ☑ | Committed contents reconcile with the gate inventory | `git show --stat`: 168 files (145 added, 23 modified); 110 outside `docs/agent-runs/phase-10/` (= 23 modified + 87 new in `acceptance-gate.md` §11), 58 evidence files | Orchestrator (read-only) |
| ☐ | AWS validation of any Phase 10 component | Not performed; deferred (§4) | — |

### Two different security checks

- **Human filename security check**: the human's check of the staged file *names* (for credential,
  `.env*`, key or state files). Result: no matches.
- **Orchestrator credential-content scan**: a `grep` of file *contents* under `modules/`, `tests/` and
  `docs/agent-runs/phase-10/` for credential-shaped strings (AWS access key IDs, private-key headers,
  long bearer tokens, GitHub and Slack tokens), run before the gate (`acceptance-gate.md` §10). Result:
  one match, the pre-existing Phase 8 test literal "Bearer placeholder-not-a-secret"
  (`modules/rag/src/test/scala/scholarchain/rag/embed/ProviderSuites.scala:418`); no credential found.

Neither check replaces the other: the filename check cannot see file contents, and the content scan
covers only the listed patterns.

## 3. Decisions (human, 2026-11-26)

G10-3 accept for local implementation and validation; G10-4 F1 option (a); G10-5 MINOR-1 and MINOR-2
accepted locally, tracked before deployment; G10-6 conservative fail-closed ranking policies, no grammar
expansion; G10-7 public scripted-LLM helper removal, live planner disabled; G10-8 R1 refusal policy;
G10-9 `idempotencyKeySha256` ratified as a persisted key formula (not a stable entity ID) and the narrow
lenient `ApiQueryRequest` reader exception (unknown and duplicate keys still rejected); G10-10 remaining
nits. Earlier in the phase: D10-D1..D10-D9, G10-1, G10-2.

## 4. Local versus AWS validation, and outstanding prerequisites

Everything in Phase 10 was validated locally on storage fakes, the offline runtime fixture and localhost
HTTP. Not validated: DynamoDB conditional semantics and the synthetic ExclusiveStartKey; Neptune
openCypher G1/G2; Secrets Manager injection; load-balancer readiness behaviour; real AWS latency and
timeouts. The `aws` backend refuses startup.

Outstanding prerequisites for later phases (table in `decision-register.md`): AWS backend integration;
live storage validation (bounded NeptuneIT / DynamoDbIT with human approval); IAM for key prefixes
`JOB#`, `JOBQ#`, `IDEMPOTENCY#`, `TRACE#`, `EVIDENCE#`; TTL on `expiresAt`; `neptune_query_timeout`;
MINOR-1 readiness and MINOR-2 replay fixes before deployment; injection of `SCHOLARCHAIN_API_KEY_HASHES`
and `SCHOLARCHAIN_SERVICE_ROLE`; the public `/metrics` exposure decision; deployment and smoke tests.

## 5. Process deviations (preserved)

See `acceptance-gate.md` §10: guard blocks (all reported, none retried); stop-hook refusals answered
BLOCKED-ON; subagent stalls after backgrounded full checks; Scala edits through sed or python by several
agents; a temporary main-code shim (R10-2R, reverted); a reverted mutation check (R10-7R); the
orchestrator's overwrite and restoration of `work-orders/T10-2R.md` (the F1 order is `T10-2F.md`).

## 6. Still to do (human only)

- ☐ Commit and push this gate record, `commit.txt` and the post-commit updates to `acceptance-gate.md`,
  `decision-register.md` and `progress-ledger.md` (the orchestrator does not run Git).
- ☐ Phase 11 has not begun; it starts only on the human's instruction.
