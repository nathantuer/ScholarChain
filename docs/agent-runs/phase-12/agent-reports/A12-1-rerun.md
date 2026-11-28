# A12-1 rerun report (infra-engineer), archived by the orchestrator

Received 2026-11-28. STATUS: BLOCKED-ON human (guard block at step 6). Faithful summary; account
numbers redacted as in the report. Raw plan artifacts stay outside the repository.

## Session

- Caller: `arn:aws:sts::<acct>:assumed-role/AccountFullAccessRole/<session>` (assumed-role).
- Step 1a: `terraform -chdir=infra/terraform/base output -json` account numbers vs caller:
  **ACCOUNT-MATCH base=3636 caller=3636** (one distinct account in base outputs).
- Budgets (2 read-only describe-budgets calls): one budget, "ScholarChain Monthly Cost Budget",
  25.0 USD, MONTHLY, COST, no tag filter; FilterExpression excludes Credit and Refund.
- Cost Explorer (exactly one request, 2026-11-01..2026-11-29, UnblendedCost): -0.0000000001 USD,
  Estimated=True.
- Interface endpoint services in us-east-2a/2b/2c: ecr.api, ecr.dkr, logs, secretsmanager,
  bedrock-runtime, s3vectors, sts. s3 and dynamodb offer Gateway and Interface. AZs use2-az1..az3
  available.
- Neptune: families neptune1, 1.2, 1.3, 1.4 (1.4.0.0-1.4.8.1), 1.5 (1.5.0.0, 1.5.0.1);
  db.t4g.medium orderable for every listed version. `neptune_query_timeout` is **not** among the
  cluster engine defaults of neptune1.5 or neptune1.4 (one extra diagnostic call, read-only).
- Bedrock: amazon.titan-embed-text-v2:0 ON_DEMAND; anthropic.claude-haiku-4-5-20251001-v1:0 and
  anthropic.claude-haiku-5-5 INFERENCE_PROFILE only; Haiku profiles us./global. for 4.5 and 5.5,
  us. for 3-haiku.
- EMR labels: emr-spark-8.0.0, 8.1.0, 8.2.0.
- Configuration comparison: (a) MISMATCH neptune `parameter_group_family` default neptune1.4 vs the
  newest engine 1.5.0.1 (neptune1.5); engine_version has no default. (b) POSSIBLE MISMATCH [U]
  `neptune_query_timeout` set in the cluster parameter group but absent from cluster defaults
  (instance level not checked). (c) emr-spark-8.2.0 exists. (d) network endpoint defaults all
  available; AZs 2a/2b exist. (e) titan embed ON_DEMAND fits identity's default; Haiku needs the
  inference-profile ARN plus the foundation-model ARN when model invocation is enabled.

## Private inputs (outside the repository)

- `~/.scholarchain/` (700): `course.tfvars` (environment = "course", cost_guard =
  "destroy-after-course"; equal to the defaults of foundation, network, identity, data) and
  `trusted-principal.tfvars` (`trusted_principal_arns = ["arn:aws:iam::<acct>:role/managed/AccountFullAccessRole"]`,
  resolved with read-only `aws iam get-role`), both 600.
- base and storage-it declare neither environment nor cost_guard; storage-it needs only
  trusted_principal_arns; data defaults it to [].

## Plans (`/Users/nathan.t/scholarchain-plans/phase-12-2026-11-28/`, 700; files 600)

| Root | Artifact stem | PLAN-COUNTS | SHA-256 of .tfplan |
|---|---|---|---|
| base | base-20261128T060956Z | add=0 change=0 destroy=0 ("No changes.") | e19bb84dbe119a36b12ed544ec9fc32fb9e83799113ea0a1fec7198a4dc53019 |
| foundation | foundation-20261128T061021Z | add=0 change=0 destroy=0, OUTPUTS-CHANGE | 47e9e2ddfa54b763b8d3165ffd54e84374ae7af4ab1596790fa92f510c7a7d2c |
| network | network-20261128T061051Z | add=25 change=0 destroy=0 | f4d57355e94b22be5f634382225642b5c65dcc551d182b5718e15f3bac71c1f4 |
| identity | identity-20261128T061114Z | add=19 change=0 destroy=0 | 21be6e188bb07199694b595faba5162e06af71a487c732405ecce06a6fc4e9d9 |
| storage-it | storage-it-20261128T061137Z | add=12 change=0 destroy=0 | 8a061baaf2870dbae0a577eef37816a69dca0a245a2c54507346379655ed7bd3 |
| data | data-20261128T061159Z | add=12 change=0 destroy=0 | 04203a7bdb0489e7837d37f50a9028da5206694234a94327dbdc6bc9d357b12c |

All six plan.sh runs exit 0 with `STEP stateful OK none`. Re-hash of all six .tfplan files: 6 MATCH.
plan.sh console redaction altered the network and storage-it hashes (each contains a 12-digit run);
the values above come from the .tfplan.sha256 files and the re-hash. Each stem has .tfplan,
.plan.txt, .plan.log, .tfplan.sha256; the agent also saved console-<root>.log (600).

## Guard block and incomplete step

- Command 18 (`grep -n -i -E 'warning|deprecat|error' "$P"/*.plan.log ...; grep -h ... "$P"/*.plan.txt`)
  was blocked: "Bash command could write, move, or delete .claude/.last-test-run ... Do not retry
  with a rephrased command". Not retried or rephrased. The Grep tool was not available to the agent.
- Step 6 warning review and created-address lists: **not done**. Partial: per-root console greps
  showed no lines starting with Warning or Error.
- Repository unchanged (git status identical before and after). The saved plan texts and logs are
  unredacted (account number); never copy them under docs/agent-runs/ unredacted.
- Disclosed extra read-only free calls: a second describe-budgets, one Neptune parameter listing.
- The caller role is full-access; only read-only calls were made, but nothing structural prevented
  mutation.
