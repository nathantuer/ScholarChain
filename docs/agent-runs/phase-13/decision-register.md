# Phase 13 decision register

Phase 13: create reproducible build, deployment, and experiment automation (README.md:1873-1954,
authoritative). Start commit `0ce68df` (Phase 12 closed: implementation `4826cd2`, documentation
`0ce68df`; HEAD = main = origin/main = origin/HEAD; only `docs/autograder-repair-backlog.md`
untracked). Deadline stated by the human: Monday 2026-11-30 20:00 CST.

## Human decisions (2026-11-28, about 01:15 CST)

| ID | Decision |
|---|---|
| H13-1 | Include SWO-1, SWO-2 and SWO-3 in Phase 13: actual AWS backend composition, readiness and replay corrections, SQS integration required for deployment and experiments. No local fake substituted for live AWS functionality. |
| H13-2 | Authorized: local implementation, local builds, independent tests, demonstrably non-cloud dry runs. Not authorized without separate explicit approval: AWS calls, cloud provisioning, ECR pushes, paid model invocations, deployment. |
| H13-3 | Versioned, redacted repository evidence directories. Raw plans, sensitive logs, credentials, account identifiers and private operational evidence stay outside the repository. The archive command supports approved S3 destinations without uploading anything now. |
| H13-4 | No optional GitHub Actions. Scripts remain the authoritative reproducibility interface. |
| H13-5 | Docker is a documented packaging prerequisite. Verify whether it is installed and operational; if missing, give the human installation instructions; no system software installed without approval. Git-SHA image tags and artifact checksums. ECR pushes stay behind separate deployment approval. |
| H13-6 | Structured JSON experiment manifests with schema validation and checksum-bound human approval; enforce resource limits, timeouts, allowed operations, cost bounds and explicit execution gates. Approval-file existence alone is insufficient. Never execute arbitrary commands from a manifest. |
| H13-7 | Full AWS account identifiers only in private evidence; public repository evidence redacted. Authoritative plan checksums preserved without redaction altering their digits. |
| H13-8 | Prefer retaining previous ECS task revisions through `skip_destroy = true` if supported and independently verified; document retention, rollback behaviour and cleanup implications; if unsuitable, return the specific issue for human decision. |
| H13-9 | Reproducibility verified with a fresh local clone in an isolated scratch directory after the relevant implementation commit. Git mutations, including the clone, are human-only; exact commands at the appropriate gate. |
| H13-10 | Local Terraform fmt, validate and backend-disabled provider init authorized only without AWS, existing state or credentials. Pinned provider versions and lock files preserved. No state migration, apply, destroy or AWS-backed plan without separate approval. |
| H13-11 | Total project budget $25 including AWS and external APIs; the $25 monthly AWS budget is not a hard cap. Bounded cost estimates for Phases 14-16 (startup, retries, idle, cleanup, contingency). Human approval before each billable window. |
| H13-12 | Focused factory-engineer review of the outstanding guard self-test amendment (SWO-8) and the observed over-blocks. No safeguard weakened, disabled, evaded or modified without separate approval; optional guard work does not block essential implementation. |

Required implementation, priorities, agent rules, security restrictions and the final handback
content are as stated in the human's Phase 13 instruction of 2026-11-28 (recorded in the progress
ledger entry row).

| H13-13 | (2026-11-28, answer to D1) ECS credentials: an explicit container credential mode (`credentials = profile | container`; `container` uses `ContainerCredentialsProvider`, the ECS task role, never the SDK default chain); CLIs keep named profiles. |
| H13-14 | (D2) SWO-2 MINOR-2: fixed replay text for a retryable stored failure (replayed outcome; resend with a new Idempotency-Key, like REQUEST_INTERRUPTED); no storage change. MINOR-1 readiness latch fixed as specified. |
| H13-15 | (SQS consumer) `RagCorpusMain ingest --queue sqs`, run by the human in an approved ingestion window under a new course embedding-ingest role with SQS grants; the query worker stays on the DynamoDB job claim; no SQS interface endpoint. |
| H13-16 | (Neptune m4) Derive the parameter-group family from `engine_version` with a mismatch check; `neptune_query_timeout` in the instance parameter group only; confirmed by a read-only lookup at the first neptune plan (separate approval); no AWS call now. |

### Phase 13 gate decisions (human, 2026-11-28, after the handback)

| ID | Decision |
|---|---|
| H13-17 | Human verification: the four new scripts are `-rwxr-xr-x`; individual GNU Bash syntax checks returned SYNTAX-OK for deploy.sh, rollback.sh and cleanup.sh. |
| H13-18 | Accept R-P13-2 minor test gaps mA (deploy gate order unpinned) and mB (symlinked `raw/` refusal untested) and nits nC (README :2268-2272) and nD (21 s SQS margin) as documented outstanding limitations; no repair cycle now. |
| H13-19 | Accept the six previously documented minor findings (m3, m4, m5, m7, n3, n4). |
| H13-20 | Retain the current Neptune architecture (every runtime role requires the endpoint; m6) for now. |
| H13-21 | Prioritise the estimated $10.06 minimum deployment path (COSTS.md §4), subject to verification of actual spend, current pricing, and explicit approval of each billable window. Total project budget remains $25. |
| H13-22 | Acknowledge the disclosed guard incidents (St13-1, R13-1 Edit after a blocked Bash write; I13-2, T13-1 read-only commands naming or globbing a guarded script). Guard amendments unchanged for now. |
| H13-23 | **Phase 13 accepted provisionally within its locally validated scope.** The reviewer verdict stays REQUEST-CHANGES (no critical or major); it is not represented as APPROVE, and the professor's full acceptance gate is not claimed as satisfied. Documentation changes only; no full rerun while relevant inputs are unchanged. No Phase 14 execution, AWS access, Docker installation, Git mutation or cost without separate approval. |

## Orchestrator execution decisions

| ID | Decision | Reason |
|---|---|---|
| O13-1 | Docker is not installed (`docker: command not found`; no colima). Image packaging is implemented and dry-run tested; the human is given installation instructions; image builds wait for the human. | H13-5 |
| O13-3 | Implementation chain (S13-1): B1 build → St1 storage (+St2 SQS) → R1 rag (+R2) → Sv1 services (+SWO-2) → B2 build (config in image) → I13-1 infra (runtime env and grants, SQS role, skip_destroy, Neptune, SWO-9/10/11, the four new scripts and plan.sh/smoke-test gaps) → T13 test-engineer → full check → R-P13 review. SQS work (St2, R2) is folded into the same owners' runs to save serial dispatches. One editing agent at a time. | Deadline; §8.3 |
| O13-4 | Retained task revisions after a runtime teardown: S13-3 option (a), a read-only ACTIVE-revision count in the cleanup inventory plus a documented human-only deregister/delete step. Reversible; no agent mutation. Presented at the handback. | H13-8 asks for documented cleanup implications |
| O13-5 | B1 puts the Parquet/Hadoop runtime set on the services classpath and assembly (reverses the build.sbt:332-339 comment), because live rankings need `ParquetGraphTables`; jar size and merge are reported. | M4; required for SWO-1 |
| O13-6 | Validation cadence (human instruction: targeted tests during implementation, comprehensive validation at the final stable gate, no redundant full runs): each implementation report is accepted **provisionally** on its targeted results; the orchestrator's §8.2 full `sbt -batch check` runs once at the stable implementation gate (after test-engineer) and before any COMPLETE is treated as final. No report is presented as final before that run. | Human Phase 13 instruction; §8.2 |
| O13-2 | Start with parallel read-only surveys (no editing agent running; test marker current, only docs changed since full-check-4): S13-1 SWO-1/2/3 design map (read-only planner), S13-2 factory-engineer guard review (writes nothing), S13-3 infra-engineer read-only verification (skip_destroy, Neptune family and query timeout, cost inputs; documentation sources only), S13-4 autograder backlog triage (read-only). | §8.3 rule 2; deadline |
