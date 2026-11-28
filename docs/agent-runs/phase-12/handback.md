# Phase 12 handback at the human AWS planning authorization gate

> **Superseding status (2026-11-28):** six AWS-backed plans were made, reviewed (R-P12-4 APPROVE)
> and signed by the human (section 12; H12-G1). Phase 12 was accepted with the documented
> limitations and committed by the human as `4826cd2` (H12-G2; `human-gate.md`, `commit.txt`). The
> statements below that no plan exists describe the state on 2026-11-27. The six dependency-limited
> roots still have no plan, and the full professor acceptance gate is not claimed as satisfied.

Phase 12: create the AWS infrastructure in Terraform (README.md:1748-1871). Start commit `ec051a6`.
Prepared by the orchestrator on 2026-11-27. **Phase 12 has not passed its acceptance gate.** The gate needs
real, non-destructive AWS-backed plans, reviewed and signed by the human. None exists. Everything below
comes from offline validation only.

## 0. Final update after H12-E5 (supersedes the figures in sections 2-4, 6 and 9 where they differ)

- **Decisions recorded:** H12-E5 covers HD-1 to HD-18 and the m-A, m-B and n-A to n-D corrections. It also
  sets the provisional-evidence rule: for dependency-limited roots, documented expected counts are
  provisional evidence only. They are not plans and do not satisfy the professor's acceptance gate. Every
  root needs a real reviewed plan before its eventual apply.
- **Repairs after R-P12-2:**
  - IR12-6 (infra-engineer): the `deploy.sh` task-definition registration branch is removed; when the
    current revision is not the target, the script refuses with exit 4. `--include TAGS` is removed. Also
    n-A to n-D, and README §16 and PLANNING.md §3 updated to the H12-E5 decisions.
  - IR12-7 (infra-engineer, O12-9): `deploy.sh --dry-run` reaches every step again; help text corrected.
  - B12-1 (build-engineer, HD-6): `.gitignore` ignores `/infra/terraform/**/*.tfvars` and `*.tfvars.json`
    and keeps `*.tfvars.example` tracked.
  - T12-4 (test-engineer): two new assertions. `deploy.sh` and `rollback.sh` contain no registration
    code, and the exit-4 refusal structure is pinned. The stale allowlist entry is removed.
- **Final validation:**
  - Infra suites: 151/151.
  - Orchestrator full `sbt -batch check`: **exit 0**. 4,328 Scala tests passed, 0 failed, 8 ignored. 387
    Python tests passed. inputs-sha256
    `755d7f701c22dbb23498529620455b9615619cb3860f2e826ab1b5c78cc74408` (`verification/full-check-3.md`).
  - IR12-6 reported `terraform fmt -check` exit 0 and `validate` passing in `runtime`.
- **Focused re-review R-P12-3:** APPROVE for the H12-E5 repair set, with no critical or major findings.
  - Optional MINOR m-C: rollbacks may have to go through a runtime apply, because a replaced task
    definition is probably deregistered (`skip_destroy` is unset) [U].
  - NIT n-E: a dry run needs jq even though its tools check is skipped.
  - NIT n-F: the full H12-E5 gate-evidence wording is not mirrored in the README.
  - NIT n-G: README §15.3 says `rollback.sh` changes desired counts. It does not.
  - None of these was routed. H12-E5 limits routing to verified critical and major findings.
- **Inventory delta since section 4:**
  - modified: `.gitignore`, `scripts/deploy.sh`, `scripts/rollback.sh`, `infra/terraform/runtime/ecs.tf`
    (comment), `infra/terraform/README.md`, `infra/terraform/PLANNING.md`,
    `tests/src/test/scala/scholarchain/tests/infra/GuardedScriptsStaticSuite.scala`,
    `IdentityGrantsSuite.scala`;
  - new evidence: `work-orders/IR12-6.md`, `IR12-7.md`, `B12-1.md`, `T12-4.md`, `R-P12-3.md`, reports
    IR12-6, IR12-7, B12-1, T12-4, `reviews/R-P12-3.md`, `verification/full-check-3.md`.
- **Complete read-only AWS verification commands:** see section 11, which replaces section 6.

## 1. Coverage matrix (README Phase 12 requirements)

"Offline" means the item is implemented and validated by `fmt`, `validate`, tests and review, with no AWS
plan. `[U]` means the item depends on unverified AWS behaviour or prices.

| # | Requirement | Status | Where |
|---|---|---|---|
| 1 | Foundation: pinned provider versions | Done | `= 1.17.0`, `hashicorp/aws = 6.73.0` in all 12 roots (TerraformSourceSuite) |
| 1 | Remote state design documented | Done (design only; local backends kept, H12-A2) | `infra/terraform/REMOTE-STATE.md` |
| 1 | Required tags | Done for the new roots; `base` untouched (HD-3) | `default_tags` per root; `modules/naming` |
| 1 | Budget and cost-allocation tags | Code done, off by default (HD-4); tag activation is a Billing console action | `foundation/budget.tf` |
| 2 | VPC in at least two AZs | Done (reuses the `base` VPC; private subnets in us-east-2a and 2b) | `network/subnets.tf` |
| 2 | Public subnets only for approved ingress | Done (no new public subnet; ingress is the HTTP API + VPC link, off by default) | `network/ingress.tf` |
| 2 | Private application and data subnets | Done | `network/subnets.tf` |
| 2 | Route tables, controlled egress, VPC endpoints where justified | Done: no NAT; S3 and DynamoDB gateway endpoints; 6 interface endpoints behind a flag; availability `[U]` (HD-2, HD-8, HD-17) | `network/endpoints.tf` |
| 2 | Security groups chained by role | Done: no CIDR ingress | `network/security-groups.tf` |
| 3 | Least-privilege roles (EMR reused, ECS execution and task, Step Functions, deployment, loaders, runtime readers) | Done; reviewed twice (M1 and M2 repaired; O-1 option A) | `identity/*.tf`, `data/iam.tf`, `neptune/iam.tf` |
| 3 | Runtime and deployment permissions kept separate | Done; HD-16 (no task-definition registration or PassRole) | `identity/pipeline-deploy-roles.tf` |
| 3 | KMS or AWS-managed encryption | Done: AWS-managed (SSE-S3, AWS-owned keys); no customer-managed KMS keys | README §13 |
| 3 | Secrets Manager referenced by ARN; no values | Done: secret container only, `valueFrom` ARN | `identity/api-key-secret.tf`, `runtime/ecs.tf` |
| 4 | Data lake prefixes; versioning; encryption; public access block; lifecycle; deletion safeguards; Glue | Done using prefixes of the existing `base` bucket; `base` byte-identical to `ec051a6` (H12-E4); no Glue (justified) | README §14.1 |
| 5 | EMR Hadoop and Spark; managed scaling; logs and bootstrap; bounded capacity; Spot only with failure handling | Done: Hadoop stage (AG-09); scaling 1+1 up to a maximum of 3 core, off by default; idle and step timeouts kept; no Spot | `emr-run/*.tf` |
| 6 | DynamoDB tables and indexes; capacity; PITR | Done: on demand; TTL on QuerySession `expiresAt`; PITR off for the course, on through a variable | `data/dynamodb.tf` |
| 7 | Neptune cluster, subnet and parameter groups, encryption, backups, deletion protection, loader and read-only roles | Done behind `neptune_enabled = false`; query timeout parameter; client choice open (HD-10) | `neptune/*.tf` |
| 8 | S3 Vectors bucket, every required index, encryption, tags, access policies | Done: 5 production indexes, 1,024 dimensions, cosine; integration-test separation kept | `data/vectors.tf` |
| 9 | Optional OpenSearch | Excluded (H12-A11) | README §14 |
| 10 | ECR immutable SHA tags, scan on push | Done | `runtime/ecr.tf` |
| 10 | ECS cluster and Fargate task definitions; services; discovery; approved ingress | Done: 6 roles, desired count 0, Cloud Map behind the ingress flag; sizes are a starting point (HD-15) | `runtime/ecs.tf` |
| 11 | Step Functions, SQS with DLQ, EventBridge when used | Done: watch-only state machine (HD-11); queue and DLQ built, but application integration is **not built** (SWO-3); no EventBridge | `workflow/*.tf` |
| 12 | Log groups, dashboards, alarms, metrics coverage | Done behind flags; implemented versus later-integration metrics distinguished; `/metrics` never public | `observability/*.tf`, README §14 |
| 13 | Bounded defaults, environment files, deletion protection, cleanup mode | Done | `environments/course.tfvars.example`, `scripts/cleanup.sh` |
| S | Scripts: plan, deploy, rollback, smoke-test, run-bounded-pipeline, cleanup | Done; see §2 | `scripts/` |
| S | Script requirements (strict mode, no prompts, dirty-tree refusal, SHA tags, markers, revision check, loud failure, visible plan output, human-only cleanup with listing) | Done; tested where agents may run the script; static checks for the three restricted scripts | README §15 |
| V | `terraform fmt -check`, `validate`, shell syntax, security scans | fmt and validate pass; `bash -n` passes on 4 of 7 script files (the other 3 are human-only, §9); **no security scanner or shellcheck installed** | §2 |
| V | Non-destructive plan with counts, high-cost items, stateful replacements, IAM changes, human actions | **Not done**: needs the AWS planning session (§6) | PLANNING.md |
| G | Gate: no unexplained destroy or replace; IAM scoped; nothing public; bounded capacity; no secrets; human signs plans; reviewer approves the diff | Reviewer APPROVE (R-P12-2). Plan items **pending** | reviews/R-P12-2.md |

## 2. Implementation and validation results

- Final orchestrator `sbt -batch check`: **exit 0**. 4,326 Scala tests passed, 0 failed, 8 ignored
  (Phase 11 had 4,177; Phase 12 adds 149 infra tests). 387 Python tests passed. inputs-sha256
  `9c0862800d597e580cbfcc4b14b59146e326d8fb13579c403bf477722ac633cd`. Evidence:
  `verification/full-check-2.md`.
- Infra suites, 149 tests in six suites: SmokeTestScriptSuite 9, BoundedPipelineScriptSuite 40,
  GuardedScriptsStaticSuite 20, PlanScriptSuite 31, IdentityGrantsSuite 14, TerraformSourceSuite 35.
  The tests:
  - run `plan.sh`, `smoke-test.sh` and `run-bounded-pipeline.sh` against stub commands, with no AWS
    credentials;
  - check `deploy.sh`, `rollback.sh` and `cleanup.sh` as text only;
  - check the Terraform source as text.
- Reported by the agents, not rerun by the orchestrator after the last edit:
  - `terraform fmt -check -recursive` exit 0;
  - `terraform validate` passes in every root (the last runs were in base, identity, network and
    workflow);
  - `bash -n` passes on `scripts/lib/common.sh`, `plan.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`.
- `base` is byte-identical to `ec051a6`: `git status` lists no `base` file, and a test asserts the
  equality.
- Review history:
  - R-P12-1: REQUEST-CHANGES (M1, M2, m1-m6, n1-n8). All of these were repaired or documented.
  - R-P12-2: **APPROVE**, with no critical or major findings. Its open optional items:
    - m-A: `deploy.sh` still has a register-a-copy branch that HD-16 does not approve. Under the
      deployment role it fails closed; under broader credentials it would register a revision outside
      Terraform.
    - m-B: `--include TAGS` may need `ecs:ListTagsForResource` `[U]` on the approved reuse path.
    - n-A to n-D: wording and comments.
  - These are not gate-blocking. They are recommended before Phase 13 and are recorded for your
    decision.
- Not done: shellcheck (not installed), security scanner (none installed; the manual checklist is in
  README §7 and §13.8), any AWS-backed plan.

## 3. Reviewer verdict

R-P12-2 (`reviews/R-P12-2.md`): **APPROVE** for the infrastructure diff. The reviewer states explicitly
that this does not pass the Phase 12 gate, because the signed non-destructive plans are still missing.

## 4. Changed-file inventory (working tree against `ec051a6`)

Modified (tracked):
- `infra/terraform/README.md` (§12-§16 added; earlier sections updated)
- `infra/terraform/emr-run/main.tf`, `outputs.tf`, `variables.tf`, `versions.tf` (Hadoop stage,
  managed scaling, tags)
- `infra/terraform/storage-it/versions.tf`, `infra/terraform/neptune-it/versions.tf` (two tags each)

New (untracked):
- `infra/terraform/foundation/` (`versions.tf`, `variables.tf`, `budget.tf`, `outputs.tf`,
  `.terraform.lock.hcl`)
- `infra/terraform/network/` (`versions.tf`, `variables.tf`, `main.tf`, `subnets.tf`, `endpoints.tf`,
  `security-groups.tf`, `ingress.tf`, `outputs.tf`, lock file)
- `infra/terraform/identity/` (`versions.tf`, `variables.tf`, `main.tf`, `api-key-secret.tf`,
  `runtime-roles.tf`, `pipeline-deploy-roles.tf`, `outputs.tf`, lock file)
- `infra/terraform/data/` (`versions.tf`, `variables.tf`, `main.tf`, `dynamodb.tf`, `vectors.tf`,
  `iam.tf`, `outputs.tf`, lock file)
- `infra/terraform/neptune/` (`versions.tf`, `variables.tf`, `main.tf`, `neptune.tf`, `iam.tf`,
  `outputs.tf`, lock file)
- `infra/terraform/runtime/` (`versions.tf`, `variables.tf`, `main.tf`, `ecr.tf`, `ecs.tf`,
  `outputs.tf`, lock file)
- `infra/terraform/workflow/` (`versions.tf`, `variables.tf`, `main.tf`, `states.tf`, `sqs.tf`,
  `outputs.tf`, lock file)
- `infra/terraform/observability/` (`versions.tf`, `variables.tf`, `main.tf`, `dashboard.tf`,
  `alarms.tf`, `outputs.tf`, lock file)
- `infra/terraform/modules/naming/main.tf`
- `infra/terraform/environments/course.tfvars.example`
- `infra/terraform/PLANNING.md`, `infra/terraform/REMOTE-STATE.md`
- `scripts/plan.sh`, `deploy.sh`, `rollback.sh`, `smoke-test.sh`, `run-bounded-pipeline.sh`,
  `cleanup.sh`, `scripts/lib/common.sh` (mode 0644; see §9)
- `tests/src/test/scala/scholarchain/tests/infra/` (`InfraSupport.scala`, `PlanScriptSuite.scala`,
  `SmokeTestScriptSuite.scala`, `BoundedPipelineScriptSuite.scala`, `GuardedScriptsStaticSuite.scala`,
  `TerraformSourceSuite.scala`, `IdentityGrantsSuite.scala`)
- `docs/agent-runs/phase-12/` (decision register, progress ledger, subsequent work orders, human commands,
  this handback, 18 work orders and drafts, 11 verbatim agent reports, 2 verbatim reviews, 2 verification
  records)

Unchanged: `infra/terraform/base/**`.

Still untracked by design (G11-6): `docs/autograder-repair-backlog.md`.

The `.terraform/` provider directories that `init -backend=false` created are git-ignored. No state file
was created, opened or changed.

## 5. Remaining application integration prerequisites (`subsequent-work-orders.md`)

| ID | Item |
|---|---|
| SWO-1 | **The actual AWS backend for the services** (today `backend aws is not wired`). Blocks `deploy.sh`, `smoke-test.sh` and any desired count above 0. Required before Phase 14. |
| SWO-2 | Readiness latch and temporary-failure replay (R-P10-2 MINOR-1 and MINOR-2) |
| SWO-3 | SQS application integration and embedding backlog processing (queues exist; code does not) |
| SWO-4 | Live storage and vector integration tests, including the 404-versus-403 check for O-1 |
| SWO-5 | ER v2 regeneration, Spark graph regeneration, corpus rebuild (G11-9) |
| SWO-6 | Dataset manifest and ORCID gaps (AG-08) |
| SWO-7 | Release security and hard-coding verification, historical evidence, documentation, autograder reruns |
| SWO-8 | AG-06 guard self-test case for S3 Vectors deletes (draft `work-orders/F12-AG06-draft.md`; needs ratification) |

Also open:
- HD-12: confirm the Hadoop jar `Main-Class` and arguments before AG-09.
- HD-10: the Neptune loader client image.

## 6. Proposed read-only AWS session (for a separate human authorization)

Everything below is **proposed**, not run. You choose the credentials: a read-only profile, or your own
role with the plan permissions decided under P7/HD-7. Region `us-east-2`. Plan files and checksums are
kept outside the repository.

1. Identity and account check:
   - `aws sts get-caller-identity`
2. Account arrangement checks (H12-A16, HD-4; read-only):
   - `aws budgets describe-budgets --account-id <account>`
   - Cost Explorer or Billing for month-to-date spend, in the console or through `aws ce
     get-cost-and-usage`. Billing APIs need your explicit approval.
3. Verification lookups (H12-A5/A6, HD-2; read-only):
   - `aws ec2 describe-vpc-endpoint-services --region us-east-2 --service-names
     com.amazonaws.us-east-2.ecr.api com.amazonaws.us-east-2.ecr.dkr com.amazonaws.us-east-2.logs
     com.amazonaws.us-east-2.secretsmanager com.amazonaws.us-east-2.bedrock-runtime
     com.amazonaws.us-east-2.s3vectors`
   - `aws neptune describe-orderable-db-instance-options --engine neptune --db-instance-class
     db.t4g.medium --region us-east-2`
   - `aws neptune describe-db-engine-versions --engine neptune --region us-east-2`
   - Optionally the Pricing API (`aws pricing get-products`, us-east-1 endpoint) for Fargate, PrivateLink
     and Neptune. This needs your explicit approval, because the Pricing API was excluded so far.
4. Plans, in the PLANNING.md §3 order, with `scripts/plan.sh --root <root> --plans-dir <private dir>
   [--var-file <private course.tfvars>]` (run `bash scripts/plan.sh` until the scripts are executable):
   1. `base`: **must show No changes**. Any change is a stop condition (`plan.sh` exits 5).
   2. `foundation`: No changes with the budget off.
   3. `network`: 25 to add with defaults.
   4. `identity`: 19 to add (needs `trusted_principal_arns` for your role ARN, passed at plan time and
      never committed).
   5. `storage-it`: 12 to add, or 19 with the production indexes.
   6. `data`: 12 to add.
   `plan.sh` prints the full plan, `PLAN-COUNTS`, `PLAN-SHA256` and any `STATEFUL-DESTROY-OR-REPLACE`
   or `BASE-CHANGE` lines, and it never applies.
5. Review: code-reviewer reviews the saved plan texts (IAM documents, counts, no destroy or replace,
   no public data stores, no secrets). Then you sign the checksums. No apply in Phase 12.

## 7. Dependency handling for unapplied roots

- Every root reads its dependencies through `terraform_remote_state` with the local backend and no
  `defaults`. If a dependency has never been applied, the plan **fails** by design (PLANNING.md §2). No
  outputs are invented and no placeholder values are used.
- What can be planned now, with only `base` applied: `base`, `foundation`, `network`, `identity`,
  `storage-it`, `data`.
- What waits for a human apply of its dependencies:
  - `neptune-it`: after `storage-it`.
  - `emr-run`: per approved run.
  - `neptune`: after `network` and `data`.
  - `runtime`: after `network` and `identity`, plus a chosen image SHA.
  - `workflow`: after `identity`.
  - `observability`: after `network`.
  - The `identity` Neptune grant: after `neptune` is applied with `neptune_enabled`.
- The six dependants therefore cannot be shown in a Phase 12 plan without applies, which Phase 12 does
  not authorize. You decide whether the gate accepts plans of the six plannable roots plus the documented
  expected counts for the others.

## 8. Cost estimates (README §14.12; only two prices verified)

| Item | Price | Status |
|---|---|---|
| EMR m5.xlarge node-hour (all-in) | $0.2554 | **verified** (Phase 6 Pricing API; not re-verified) |
| Public IPv4 | $0.005/h | **verified** (Phase 6 Pricing API) |
| Fargate | about $0.20/h for one task per role at the default sizes | [U] |
| Interface endpoints | about $0.06/h for 6 in 1 AZ | [U] |
| Neptune db.t4g.medium | under $0.35/h (bounded by a published db.r5.large example) | [U] |
| Secrets Manager | about $0.40/month | [U] |
| Alarms and dashboard | about $0.70-$0.90/month, plus $0-$3/month | [U] |
| Cloud Map hosted zone | about $0.50/month (with ingress only) | [U] |
| DynamoDB, S3 Vectors, SQS, Step Functions, ECR, Logs | cents per test window | [U] |

- **Idle with defaults:** about $0 hourly. Every billable item defaults to off or zero. If you enable the
  secret and the alarms, expect about $1-$2/month [U].
- **One bounded EMR Hadoop run** at the scaling maximum: worst case about $2.36 by the script's formula
  (5 nodes, 111 billed minutes). At the 1+1 default it is less.
- **A forgotten runtime window** (6 tasks, 6 endpoints, Neptune): about **$0.61/h, $14.6/day**, which
  exceeds the $25 project budget in under two days [U].
- Spend to date is unknown and must be checked before any apply (item 2 of §6).

## 9. Human decisions and manual actions

- **Decisions:** HD-1 to HD-18, consolidated in `infra/terraform/README.md` §16.
  - Already decided: HD-9, HD-14, HD-16, O-1.
  - Need your approval before they are relied on: HD-1, HD-2, HD-4, HD-5, HD-6, HD-7, HD-10, HD-12,
    HD-13.
  - Documented defaults you may simply accept: HD-3, HD-8, HD-11, HD-15, HD-17, HD-18.
- **Optional before Phase 13:** route R-P12-2 m-A and m-B, and the nits n-A to n-D, to infra-engineer.
  These are not gate-blocking. If any of them lands, the full check must be rerun.
- **Manual commands** (`human-commands.md`): `chmod +x` on the six scripts. Run `bash -n` (bash 4 or
  later) on `deploy.sh`, `rollback.sh`, `cleanup.sh` and `lib/common.sh`, and paste the output back.
  Optionally run `--help`.
- **Optional:** run shellcheck if you install it; installing it needs your approval.
- **AWS planning session:** authorize the session in §6. That means the account, Region, roots, commands,
  credential handling, and whether the Billing and Pricing lookups are allowed.
- **Private tfvars:** create `course.tfvars` outside the repository (HD-6 adds a `.gitignore` rule) with
  `trusted_principal_arns` and the budget e-mail. Never commit it.
- **After any later identity apply:** set the API-key-hash secret value yourself (README §13.10).
- **Ratification:** SWO-8 (AG-06 guard self-test draft) needs a separate ratification.

## 10. Risks, limitations and incomplete requirements

- **No AWS-backed plan.** Counts, rendered IAM JSON and replacement behaviour are unverified. The gate is
  not passed.
- **Documentation verification for H12-A5/A6 is incomplete.** This covers ingress compatibility
  (`%2F` paths, Cloud Map SRV, `Authorization` passthrough, the 30 s timeout), interface endpoint
  availability (S3 Vectors especially), and all prices except the two verified ones. The aws-docs and
  terraform MCP tools did not reach infra-engineer. Everything listed stays `[U]` (C1-C10, E-1-E-5).
- **Unverified IAM and plan behaviour [U]:**
  - the 404-versus-403 effect of O-1;
  - the CloudWatch Logs ARN form (m5);
  - VPC-wide private DNS of the endpoints (HD-17);
  - `--include TAGS` permissions (m-B);
  - the outputs-only plan text form (F2).
- **The restricted scripts have never been parsed by a tool.** `deploy.sh`, `rollback.sh` and `cleanup.sh`
  were reviewed by reading only, and no syntax error was found. Your `bash -n` is pending.
- **No security scanner and no shellcheck have been run.**
- **Not built or not wired:**
  - the services' AWS backend (SWO-1), so deployment and smoke tests cannot succeed yet;
  - the SQS application integration (SWO-3).
- **Marker coverage.** Scripts and `.tf` files are outside the §8.1 marker hash. The final full check
  ran every infra suite against their current content.
- **Guard blocks.** Many guard blocks occurred during the phase. All were reported and none was retried;
  where an alternative step followed, it is disclosed (ledger, decision register). Several agent runs
  stalled on pending permission prompts. Two orchestrator full-check attempts hit a forked-JVM hang or
  the stop hook's 840 s budget. The final run passed.

## 11. Complete proposed read-only AWS verification commands (replaces section 6; not run)

These commands are **proposed** for a separate human authorization. Nothing has been run. Assumptions:
Region `us-east-2`; `PLANS` is a private directory outside the repository; `TFVARS` is the private
`course.tfvars` (ignored by Git under HD-6). Replace `<account-id>` and `<your-role-arn>` yourself and
never commit them. Every command below is read-only. `terraform plan` refreshes state in memory and
writes only the plan file; it never applies.

### 11.1 Session identity

```sh
export AWS_REGION=us-east-2 AWS_PAGER=""
aws sts get-caller-identity
```

### 11.2 Account arrangement (HD-4, H12-A16)

The first command is read-only. The Cost Explorer query is a paid API ($0.01 per request) and needs your
explicit approval.

```sh
aws budgets describe-budgets --account-id <account-id>
aws ce get-cost-and-usage --time-period Start=2026-11-01,End=2026-11-28 \
  --granularity MONTHLY --metrics UnblendedCost
```

### 11.3 Endpoint and engine verification (HD-2, H12-A5/A6, C1, E-2)

```sh
for svc in ecr.api ecr.dkr logs secretsmanager bedrock-runtime s3vectors sts; do
  aws ec2 describe-vpc-endpoint-services --region us-east-2 \
    --service-names "com.amazonaws.us-east-2.$svc" \
    --query 'ServiceDetails[].[ServiceName,ServiceType[0].ServiceType,AvailabilityZones]' --output text \
    || echo "NO-ENDPOINT $svc"
done
aws ec2 describe-vpc-endpoint-services --region us-east-2 \
  --filters Name=service-name,Values=com.amazonaws.us-east-2.s3,com.amazonaws.us-east-2.dynamodb \
  --query 'ServiceDetails[].[ServiceName,ServiceType[0].ServiceType]' --output text
aws ec2 describe-availability-zones --region us-east-2 \
  --query 'AvailabilityZones[].[ZoneName,ZoneId,State]' --output text
aws neptune describe-db-engine-versions --engine neptune --region us-east-2 \
  --query 'DBEngineVersions[].[EngineVersion,DBParameterGroupFamily]' --output text
aws neptune describe-orderable-db-instance-options --engine neptune \
  --db-instance-class db.t4g.medium --region us-east-2 \
  --query 'OrderableDBInstanceOptions[].[EngineVersion,DBInstanceClass]' --output text
aws neptune describe-engine-default-cluster-parameters --db-parameter-group-family neptune1.4 \
  --region us-east-2 --query "EngineDefaults.Parameters[?ParameterName=='neptune_query_timeout']"
aws bedrock list-foundation-models --region us-east-2 \
  --query "modelSummaries[?contains(modelId,'titan-embed-text-v2') || contains(modelId,'claude-haiku')].[modelId,inferenceTypesSupported]" \
  --output text
aws bedrock list-inference-profiles --region us-east-2 \
  --query "inferenceProfileSummaries[?contains(inferenceProfileId,'haiku')].[inferenceProfileId,inferenceProfileArn]" \
  --output text
aws emr list-release-labels --region us-east-2 --filters Prefix=emr-spark-8 --output text
```

Optional, and only with your explicit approval, because the Pricing API was excluded so far (endpoint
in us-east-1):

```sh
aws pricing get-products --region us-east-1 --service-code AmazonECS \
  --filters Type=TERM_MATCH,Field=regionCode,Value=us-east-2 --max-results 20
aws pricing get-products --region us-east-1 --service-code AmazonVPC \
  --filters Type=TERM_MATCH,Field=regionCode,Value=us-east-2 Type=TERM_MATCH,Field=group,Value=VpcEndpoint --max-results 20
aws pricing get-products --region us-east-1 --service-code AmazonNeptune \
  --filters Type=TERM_MATCH,Field=regionCode,Value=us-east-2 Type=TERM_MATCH,Field=instanceType,Value=db.t4g.medium --max-results 20
```

The S3 Vectors and Bedrock list calls need the AWS CLI version that knows those services. The
`describe-engine-default-cluster-parameters` family name `neptune1.4` is [U]; use the family that
`describe-db-engine-versions` returns.

### 11.4 Plans of the plannable roots (PLANNING.md §3 order)

`plan.sh` runs `terraform init`, `plan -out` and `show`, prints counts and the SHA-256, flags stateful
destroys and replacements, and never applies. Until `chmod +x` is done, call it as `bash scripts/plan.sh`.

```sh
cd ~/ScholarChain
PLANS=~/scholarchain-plans; mkdir -p "$PLANS"; TFVARS=~/.scholarchain/course.tfvars
bash scripts/plan.sh --list-order
bash scripts/plan.sh --root base       --plans-dir "$PLANS"                          # must be: No changes
bash scripts/plan.sh --root foundation --plans-dir "$PLANS" --var-file "$TFVARS"     # expected: No changes (budget off)
bash scripts/plan.sh --root network    --plans-dir "$PLANS" --var-file "$TFVARS"     # expected: 25 to add
bash scripts/plan.sh --root identity   --plans-dir "$PLANS" --var-file "$TFVARS"     # expected: 19 to add (TFVARS holds trusted_principal_arns = ["<your-role-arn>"])
bash scripts/plan.sh --root storage-it --plans-dir "$PLANS"                          # expected: 12 to add (needs trusted_principal_arns too; pass a var file)
bash scripts/plan.sh --root data       --plans-dir "$PLANS" --var-file "$TFVARS"     # expected: 12 to add
```

If `plan.sh` is not used, the equivalent per root is the following. Never run an apply in Phase 12.

```sh
terraform -chdir=infra/terraform/<root> init -input=false
terraform -chdir=infra/terraform/<root> plan -input=false -no-color -var-file="$TFVARS" -out="$PLANS/<root>.tfplan"
terraform -chdir=infra/terraform/<root> show -no-color "$PLANS/<root>.tfplan" > "$PLANS/<root>.plan.txt"
shasum -a 256 "$PLANS/<root>.tfplan"
```

### 11.5a Result (H12-F1, H12-F2)

Run on 2026-11-28; see section 12.

### 11.5 Stop conditions and evidence

- `base` shows any change: `plan.sh` exits 5 with `BASE-CHANGE`. Stop.
- Any `STATEFUL-DESTROY-OR-REPLACE` line, any destroy count above 0, or counts different from the
  expected values: stop and report to infra-engineer.
- Bring back the `.plan.txt` files, the counts and the SHA-256 values. Do not commit them under
  `docs/agent-runs/` without first checking them for account IDs (`plan.sh` redacts only its console
  output, not the saved files).
- code-reviewer reviews the texts; then you sign the checksums.
- `neptune-it`, `emr-run`, `neptune`, `runtime`, `workflow` and `observability` cannot be planned until
  their dependencies are applied. Their documented expected counts are provisional evidence only
  (H12-E5). Each needs a real reviewed plan before its eventual apply.

## 12. Plan acceptance gate evidence (2026-11-28; for human sign-off)

Read-only session A12-1 rerun (`agent-reports/A12-1-rerun.md`), review R-P12-4 **APPROVE**
(`reviews/R-P12-4.md`). Caller `assumed-role/AccountFullAccessRole`; ACCOUNT-MATCH with the Phase 6
base state (account ending 3636). Plan files: `/Users/nathan.t/scholarchain-plans/phase-12-2026-11-28/`
(mode 700; texts unredacted, never copied here). Nothing has been applied.

| Root | Plan | SHA-256 of .tfplan (authority: the `.tfplan.sha256` file) |
|---|---|---|
| base | No changes. | e19bb84dbe119a36b12ed544ec9fc32fb9e83799113ea0a1fec7198a4dc53019 |
| foundation | 0/0/0, outputs only | 47e9e2ddfa54b763b8d3165ffd54e84374ae7af4ab1596790fa92f510c7a7d2c |
| network | 25 add, 0 change, 0 remove | f4d57355e94b22be5f634382225642b5c65dcc551d182b5718e15f3bac71c1f4 |
| identity | 19 add, 0 change, 0 remove | 21be6e188bb07199694b595faba5162e06af71a487c732405ecce06a6fc4e9d9 |
| storage-it | 12 add, 0 change, 0 remove | 8a061baaf2870dbae0a577eef37816a69dca0a245a2c54507346379655ed7bd3 |
| data | 12 add, 0 change, 0 remove | 04203a7bdb0489e7837d37f50a9028da5206694234a94327dbdc6bc9d357b12c |

- Account checks: one budget "ScholarChain Monthly Cost Budget" 25.0 USD MONTHLY, no tag filter;
  Cost Explorer (one request) 2026-11-01..29 about $0.00 (estimated).
- Availability: all seven interface endpoint services in 2a/2b/2c; s3/dynamodb gateways; Neptune
  1.4.x and 1.5.x with db.t4g.medium; Titan v2 embed ON_DEMAND; Haiku 4.5/5.5 inference profile only;
  emr-spark-8.2.0 exists.
- Trusted principal for identity and storage-it: the human's own role
  `role/managed/AccountFullAccessRole` (sign-off item).
- Review findings for the human: m3 budget figure ($20 recorded in H12-E5 vs $25 MONTHLY observed);
  m1, m2, m4 and n1-n4 are documentation, tooling or future-root items (proposed SWO-11; not routed).
- Idle cost if applied: Secrets Manager secret about $0.40/month [U]; tables and vector stores about
  $0 while empty [U/V10]; network no hourly charge [U]. Interface endpoints, ingress, Neptune and the
  budget stay off.
- Still dependency-limited (provisional counts only): neptune-it, emr-run, neptune, runtime,
  workflow, observability.
- Guard blocks this session: the orchestrator's H12-F2 records heredoc (apply/destroy text), the
  agent's step 6 grep (marker glob), the orchestrator's marker read (B2). None retried.
- Phase 12 acceptance requires the human's signature of these checksums. Before any later apply,
  recompute each hash and compare with its `.tfplan.sha256` file; a plan is stale once any state
  changes.
