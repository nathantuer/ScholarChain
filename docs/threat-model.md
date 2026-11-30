# ScholarChain threat model

Scope: the repository and agent system, the build-time pipeline, and the AWS runtime as designed at
commit `a51883b`. The runtime was deployed once in the Phase 14 live window (2026-11-29/30), never
served a request (every task exited with code 2), and was destroyed afterwards (H14-59, H14-61 in
[`phase-14/decision-register.md`](agent-runs/phase-14/decision-register.md)). Every runtime control
below is therefore a **designed control, not live-verified**. Some properties were confirmed in the
reviewed and applied plans (for example no 0.0.0.0/0 or CIDR rule, H14-38; Neptune IAM authentication
and no public access, H14-40); plan review is not a security test. The live window's credential
incidents are in §5.

## 1. Assets

| Asset | Where | Why it matters |
|---|---|---|
| AWS credentials and API key values | outside the repository only (Secrets Manager, the human's CLI profile) | account takeover, spend |
| API key hashes | Secrets Manager; `SCHOLARCHAIN_API_KEY_HASHES` | service authentication |
| Constitution and hooks | `CLAUDE.md`, `docs/agents.md`, `.claude/**`, `.mcp.json` | the control plane of every agent |
| Test marker | `.claude/.last-test-run` | proves tests are current |
| Graph and evidence data | S3 base bucket, Neptune, DynamoDB, S3 Vectors | correctness of answers; deletion is irreversible |
| Gold-set labels | outside Git (only hashes are committed) | evaluation integrity |
| Terraform plans and state | private folders outside the repository | state may hold sensitive values |

## 2. Threats and controls

| # | Threat | Control | Evidence | Residual |
|---|---|---|---|---|
| T1 | An agent reads or prints a secret | settings deny rules plus the guard for `.env*`, `secrets/`, keys, credential files, Terraform state | [`docs/agents.md`](agents.md) §8 floor 4; Phase 1 probe 4 ([`post-restart-probes.md`](agent-runs/phase-01/post-restart-probes.md):29) | Bash text heuristics can be evaded by generated names (§8 residual risks) |
| T2 | An agent mutates cloud resources | guard blocks apply, destroy, destructive and capacity AWS operations; aws-api MCP read-only; IAM of the read-only profile | §8 floors 1, 5, 6; §9 | a command inside a script is invisible to the guard; scripts are controlled by review |
| T3 | An agent pushes or rewrites Git history | deny rules and the guard block every `git push`; the human is the only commit author | CLAUDE.md rule 10; §8 floor 7; probe G-a | `xargs`/`parallel` plain push falls back to the permission prompt (accepted HIGH-2) |
| T4 | An agent writes outside its owned paths | per-agent path fence in the guard; non-ASCII paths blocked | §8 "Per-agent path fences" | Bash writes are fenced heuristically only; hard links (accepted) |
| T5 | Completion claimed with failing tests | Stop and SubagentStop hook; orchestrator re-runs `sbt -batch check` (§8.2) | §8.2; Phase 1 probe 5 | **R-P14-3a F1:** §8.1 relevance excludes `infra/**`, `scripts/**` and Markdown that tests read, so a current marker can coexist with a failing check ([`R-P14-3a.md`](agent-runs/phase-14/reviews/R-P14-3a.md)) |
| T6 | Deployment of an unreviewed commit or plan | `deploy.sh` refuses a dirty tree or a SHA other than HEAD, and requires an approval file naming the plan checksum and the full SHA, whole-string validated | `scripts/deploy.sh` header; R-P14-1 M1 repaired in IN14-2; R-P14-2 APPROVE | the approval file is accepted untracked (IN14-1), recorded by its SHA-256 |
| T7 | API abuse | Bearer keys with scopes `query`, `read`, `audit`; only hashes configured; duplicate `Authorization` refused; ops endpoints not routed publicly | OpenAPI `securitySchemes`, `info.description`; `smoke-test.sh` header | not live-verified: no deployed request was ever served (H14-59) |
| T8 | Prompt injection through source text | retrieved text is labelled `UNTRUSTED_SOURCE_TEXT` / `DESCRIPTIVE_CONTEXT`; exact metrics never from vectors; claims verified against evidence | [`phase-08/human-gate.md`](agent-runs/phase-08/human-gate.md) G5; Phase 9 injection tests (`phase-09/acceptance-gate.md` §4) | not live-verified: live answer synthesis never ran (H14-58) |
| T9 | Unsupported claims in answers | claim verification and answer contract (`ANSWER_CONTRACT_VIOLATION`, `CLAIM_INVALID`) | OpenAPI `x-error-catalog` | live unsupported-claim test not executed (H14-58) |
| T10 | Network exposure of Neptune | private subnets, IAM auth, port 8182 open only from `neptune_client`; loader access by SSM port forwarding with TLS and SigV4, no inbound rules on the loader host, IMDSv2, no key pair | [`option-f-plan.md`](agent-runs/phase-14/option-f-plan.md) §1; R-P14-3a checks 1-8 | R-P14-3a M1: an SSM shell user with sudo can cancel the self-stop; M2: the managed SSM policy allows `ssm:GetParameter(s)` on `*`; M3: the loader host can reach every interface endpoint in the window |
| T11 | Runaway cost | all billable flags off by default; human-gated windows; hard teardown time; $25 project limit; the budget only alerts | [`infra/terraform/README.md`](../infra/terraform/README.md) §14.10; [`COSTS.md`](../infra/terraform/COSTS.md); H14-32 | Neptune and endpoints have no automatic stop; `stop_by_utc` is a label and plan precondition only (H14-26) |
| T12 | Leaking account IDs or secrets in evidence | `archive-evidence.sh` redacts account IDs and refuses credential-like files; humans redact before pasting | `scripts/archive-evidence.sh` header; [`submission-checklist.md`](agent-runs/phase-14/submission-checklist.md) §F | manual pastes depend on the human |
| T13 | Destructive cleanup by an agent | `cleanup.sh` is human-only: refuses agent-like environments, needs `--i-am-the-human`, an interactive terminal and the list-run checksum; the guard blocks it for agents | `scripts/cleanup.sh` header lines 7-16 | the agent-environment check is a tripwire, not a proof (header line 12-13) |

## 3. Organisation-level controls

The first IAM policy simulation showed `explicitDeny` for SSM, EC2 Instance Connect, ECS and Neptune
actions (H14-29). The corrected simulation with `aws:RequestedRegion = us-east-2` allowed all 11
actions with `AllowedByOrganizations=true` (H14-30, [`decision-register.md`](agent-runs/phase-14/decision-register.md)).
The explanation (a negated Region condition matching a missing key) is inferred from the human's
policy inspection; the policy text is not in the repository. No organisation policy was changed.

## 4. Not covered

No automated infrastructure security scanner was run (tfsec and checkov are not installed;
[`infra/terraform/README.md`](../infra/terraform/README.md) §7). No penetration test of the deployed API
exists. The AWS identity verification G2(b) was recorded as never verified in the Phase 14 human
gate, before the human's later read-only checks under H14-27 ([`human-gate.md`](agent-runs/phase-14/human-gate.md)).

## 5. Credential incidents in the Phase 14 live window

Recorded in [`phase-14/decision-register.md`](agent-runs/phase-14/decision-register.md). Incident
records by incident-responder (F17-12 in
[`phase-17/decision-register.md`](agent-runs/phase-17/decision-register.md)):
[`INC-2026-11-30-02-credential-exposure-and-handling.md`](incidents/INC-2026-11-30-02-credential-exposure-and-handling.md)
and, for the ECS deploy failure,
[`INC-2026-11-30-01-ecs-deploy-config-read-failure.md`](incidents/INC-2026-11-30-01-ecs-deploy-config-read-failure.md);
index: [`docs/incidents/README.md`](incidents/README.md).

| # | Incident | Exposure | Response | Residual | Evidence |
|---|---|---|---|---|---|
| C1 | **A temporary session token was pasted by the human into an external chat service** (ChatGPT) | the `sc-p14-ingest` embedding-ingest role session, assumed about 23:41 CST, expiring by about 00:41; treated as exposed | the orchestrator scanned the logs: 0 secret-access-key matches, so the token alone could not sign requests (inferred low risk, not proof); the local credential files holding that session's secret key were deleted; the role was destroyed with the `identity` root at teardown | formal revocation ("revoke older sessions") was **not** done: it is an IAM change outside Terraform and needs a human security decision; a read-only CloudTrail check of the session is recommended and **not recorded as done** | H14-51, H14-53, H14-61 |
| C2 | **The orchestrator printed a session token into its own session output** | one `x-amz-security-token` value of the loader session (expiring by about 23:42), printed while reading a private status log; it reached the local session output and the model context, and no file | later log reads filtered credential patterns | the value was in the model context; the session expired | H14-50 |
| C3 | **The orchestrator ran one AWS call itself, against rule H14-13** (the human runs every AWS command) | a self-test sourced `common.sh`, which ran `aws sts get-caller-identity` (read-only) under the human's default credentials; output not printed | later tests stubbed `aws`; not repeated | a breach of the agreed execution rule, not of data | H14-45 |
| C4 | **Credential-bearing DEBUG logs** | two private logs held 1,792 and 2,528 matching lines: temporary access key IDs, session tokens and SigV4 signatures; no secret access key and no API key | logs set to mode 0600 and kept private; only sanitised copies archived after a credential re-scan; the teardown sanitiser drops all DEBUG and credential lines; later CLI runs used a logback file that suppresses wire logging | raw logs with expired tokens and one expired credential file remain private, listed for the human to delete | H14-46, H14-51, H14-53; [`cleanup-evidence.md`](agent-runs/phase-14/cleanup-evidence.md) "Local secret hygiene" |

The independent hygiene review F17-B found no secret, full account ID or forbidden file tracked or in
the commit set, and listed SHOULD-FIX items for the human (real resource IDs in Phase 6 evidence, a
session-name UUID, a partial account reference; F17-5).
