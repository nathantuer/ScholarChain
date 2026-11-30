# Planning strategy for the ScholarChain Terraform roots (H12-E)

Owner: infra-engineer. Work order I12-1 ("Planning strategy for unapplied roots"). This file
covers how the roots can be planned in a real read-only AWS session (separately approved by the
human; Phase 12 does not pass its gate until the human signs real plans, decision register).
**No plan has been run for any Phase 12 root.** This file was written offline, with no AWS call.

Rules that apply to every plan below:

- No fabricated inputs. A root whose dependency state does not exist is **not** planned. Do not
  use `defaults` on `terraform_remote_state`, stub outputs, a hand-written state file, a
  `-var` that copies an invented ID, or an apply made only so that a later plan works. A plan
  produced from fake values is not evidence.
- No apply in the planning session. Applying a dependency is a separate human step, with its own
  reviewed plan, checksum and approval (D2). Only then can its dependants be planned.
- Plans run with the human's own credentials or the approved read-only planning profile. The plan
  file and its text go to a private directory, not the repository. Only the checksum and the
  reviewed summary are recorded under `docs/agent-runs/`.

## 1. Dependency graph

```text
base (LIVE, Phase 6) ──┬──► emr-run        (state empty; per-run variables; stage graph or hadoop)
                       ├──► storage-it ───► neptune-it          (integration-test stores, disposable)
                       ├──► data ─────────────────┐            (course data stores, I12-2)
                       ├──► network ──┬───────────┼──► neptune ──┐ (reads base, network, data)
                       │              ├──► observability (reads network: HTTP API ID)
                       │              └──┐               │
                       └──► identity ────┼──► runtime ◄──┘ (reads network, identity, base, neptune)
                                         └──► workflow  (reads identity)
foundation (no dependency)
```

Phase 13 (I13-1, M1): `runtime` also reads `base` (run bucket) and `neptune` (`neptune_enabled`,
`port`, and `cluster_endpoint` null-safe) for the task store environment (README section 14.7).

Phase 14 (IN14-4): `network ──► loader-host` (the Session Manager loader host, README section
14.5, option D). `loader-host` reads only `network`: the first application subnet, the
`neptune_client` group, `loader_host_security_group_id` and `interface_endpoint_ids`. It does not
read `neptune`; the cluster endpoint is an optional variable used only in an output.

**Root order for the option D window (G-F4):**

1. `network` with `loader_host_enabled = true`, `interface_endpoints_enabled = true` and the nine
   interface services (six defaults plus `ssm`, `ssmmessages`, `ec2messages`). Plan, review,
   checksum, apply.
2. `loader-host` with `-var 'stop_by_utc=<ISO-8601 UTC>'`. It is plannable only after step 1 is
   applied: its preconditions refuse a `network` state without the loader-host group or the three
   SSM endpoints. Expected first plan: **4 to add** (instance, role, policy attachment, instance
   profile), counted from the code, not from a plan.
3. `neptune` with `neptune_enabled = true` (it does not depend on step 2; steps 2 and 3 may be
   planned in either order once step 1 is applied).
4. Teardown in reverse: `loader-host` destroy plan (needed even after the self-stop), then
   `network` with `loader_host_enabled = false`, then `neptune` (README section 14.5, option D).

`scripts/plan.sh` does not list `loader-host` (its `PLAN_ORDER` is unchanged), so this root is
planned with plain `terraform plan` and the checksum procedure of section 4.

| Root | Reads (terraform_remote_state) | Other plan-time reads | State today |
|---|---|---|---|
| `base` | none | caller identity | **live** (local state) |
| `emr-run` | `base` | the `spark-events/` marker object (HeadObject) | empty (cluster terminated) |
| `storage-it` | `base` | caller identity | none (never planned or applied) |
| `neptune-it` | `base`, `storage-it` | caller identity, base subnet | none |
| `foundation` | none | none | none |
| `network` | `base` | caller identity, base subnet, base VPC; endpoint-service lookups only with `interface_endpoints_enabled = true` | none |
| `identity` | `base` | caller identity | none |
| `data` (I12-2) | `base` | caller identity | none |
| `neptune` (I12-2) | `base`, `network`, `data` | caller identity | none |
| `runtime` (I12-2) | `network`, `identity`, `base`, `neptune` (Phase 13) | none | none |
| `workflow` (I12-2) | `identity` | none | none |
| `observability` (I12-2) | `network` | caller identity | none |
| `loader-host` (IN14-4) | `network` | the public AL2023 AMI parameter (`ssm:GetParameter`) | none |

`identity` does not read `data`: its policy ARNs are computed from names. Since IR12-3 (I12-4
items 1-6, H12-E3), identity's `table_prefix` and `vector_bucket_name` default to null, which
means the `modules/naming` names that `data` creates (`scholarchain-<env>` tables,
`scholarchain-<env>-vectors`), so the course environment needs no override. An explicit value
(for example `scholarchain-it`) scopes the task policies to other stores.

## 2. How `terraform_remote_state` behaves when the dependency was never applied

The roots read their dependencies with `backend = "local"` and `config.path =
"../<root>/terraform.tfstate"`. If that file does not exist, the data source reads an empty state
with no outputs [U: from Terraform's documented local-backend behaviour; not re-read in this
session]. Every reference such as `data.terraform_remote_state.base.outputs.subnet_id` then fails
at plan time with an error that the object has no attribute of that name. **The plan fails, and
that is the intended behaviour.** It shows the ordering, and no dependant can be planned from
nothing. None of the roots sets `defaults`, so an empty dependency can never be replaced silently by
a placeholder.

A dependency whose state exists but is older than its code (outputs added later, for example the
`storage-it` Phase 8 outputs) fails in the same way. The fix is a reviewed plan and apply of the
dependency. It is never a manual edit of a state file.

## 3. What can be planned now, and in which order

In one approved read-only session, from `base` being the only applied root:

| Step | Root | Command (from the root's folder; plan file outside the repository) | Expected |
|---|---|---|---|
| 1 | `base` | `terraform init` then `terraform plan -out=$PLANS/base.tfplan` | **No changes.** This is the drift check of the live root. Any change is a stop condition and is reported to infra-engineer. |
| 2 | `foundation` | `terraform plan -var-file=<private course.tfvars> -out=$PLANS/foundation.tfplan` | **Outputs-only** with defaults (the budget is off): the first plan shows no resource, only `Changes to Outputs:` (`budget_enabled = false`, `required_tags`), as observed in the Phase 12 plan (R-P12-4, SWO-11 m2); `plan.sh` reports it as `OUTPUTS-CHANGE`. After that is applied, `No changes`. With `budget_enabled = true` (human decision, H12-A16): 1 to add. |
| 3 | `network` | `terraform plan -var-file=<private course.tfvars> -out=$PLANS/network.tfplan` | **25 to add, 0 to change, 0 to destroy** with defaults (README section 13.1). Add 6 with `interface_endpoints_enabled = true` (and 6 endpoint-service lookups, which fail if a service has no endpoint in us-east-2). Add 23 with `ingress_enabled = true`. |
| 4 | `identity` | `terraform plan -var-file=<private course.tfvars> -var 'trusted_principal_arns=["arn:aws:iam::<account>:role/<your role>"]' -out=$PLANS/identity.tfplan` | **19 to add** (README section 13.9). No Neptune statement while `neptune_cluster_resource_id` is null. No Bedrock statement while `model_invoke_enabled = false`. |
| 5 | `storage-it` | `terraform plan -var 'trusted_principal_arns=[...]' -out=$PLANS/storage-it.tfplan` (plus `-var production_index_dimension=1024` if the production indexes are wanted) | 12 to add (19 with the indexes), README section 9.3 |
| 6 | `data` | `terraform plan -var-file=<private course.tfvars> -out=$PLANS/data.tfplan` | **12 to add** (6 tables, 1 vector bucket, 5 indexes); +2 per enabled human role (README section 14.2) |

Steps 2-6 depend only on `base` (or on nothing), so they can be planned in the same session, in
any order. Step 1 comes first because every other step reads `base`. In step 1, `base` must
show **No changes**: its configuration is byte-identical to `ec051a6` (H12-E4; README section
14.1). Any change in step 1 is a stop condition.

Not plannable until the human applies their dependencies:

| Root | Plannable after | Expected first plan (defaults) |
|---|---|---|
| `neptune-it` | `storage-it` applied | README section 10.4 |
| `emr-run` | a run is approved (per-run variables, the uploaded jar and config, the marker) | 1 to add (2 with managed scaling) |
| `neptune` | `network` and `data` applied; the three read-only lookups of README section 14.5 recorded (H13-16) | 3 to add since Phase 13 (7 with `neptune_enabled`, 8 with the data loader role) |
| `runtime` | `network`, `identity` and `neptune` applied (and the live `base`); an `image_tag` (Git SHA) chosen | 21 to add, desired counts 0, `skip_destroy = true` on the six task definitions; the endpoint variable appears only with `neptune_enabled = true` in the `neptune` state |
| `workflow` | `identity` applied | 7 to add |
| `observability` | `network` applied | No changes with defaults; up to 10 to add with the flags |
| `loader-host` | `network` applied with `loader_host_enabled = true` and the three SSM endpoints; `stop_by_utc` chosen | 4 to add (counted from the code). `network` itself: with `loader_host_enabled = true` add 3 (group, two rules) plus 3 SSM endpoints (and 3 endpoint-service lookups); with the defaults **No changes** against its current configuration |
| `identity` with the `data` names | nothing: since IR12-3 the defaults are the `data` names (names only; no state read), so identity's first plan already names them | none with the defaults; 6 to change only if identity was applied with an explicit `storage-it` override and the override is then removed (every task policy names a table) |
| `identity` with the Neptune grant | `neptune` applied with `neptune_enabled`, which gives `cluster_resource_id`, then a new plan of `identity` | 3 to change (query-api, query-worker, graph-api policies) |

Dependency-limited roots (H12-E5, H12-G1; SWO-10 n-F): for `neptune-it`, `emr-run`, `neptune`,
`runtime`, `workflow` and `observability`, documented expected counts are provisional evidence
only and are never represented as actual plans; the professor's acceptance gate is not claimed as
satisfied; every remaining root gets a real, independently reviewed plan before its eventual
apply. **Phase 13:** the code of `identity` (M5) and `data` (H13-15, SWO-11 n2) changed after the
H12-G1 signed plans, so those checksums no longer describe the current code; both roots need a new
reviewed plan (steps 4 and 6) before any apply.

## 4. Plan file and checksum procedure (human)

```bash
PLANS=<private directory outside the repository>
terraform plan -out="$PLANS/<root>.tfplan" <variables>
terraform show -no-color "$PLANS/<root>.tfplan" > "$PLANS/<root>.plan.txt"
shasum -a 256 "$PLANS/<root>.tfplan"          # record with the approval under docs/agent-runs/
# ... review the text: counts, every IAM document, no destroy or replace, Region us-east-2 ...
shasum -a 256 "$PLANS/<root>.tfplan"          # immediately before an apply: must equal the record
terraform apply "$PLANS/<root>.tfplan"        # human only (D2)
```

A saved plan applies only to the state it was made from. If anything was applied in between, the
apply refuses the stale plan, and a new plan and review are needed.

## 5. Review checklist for every Phase 12 plan

- 0 to destroy, and no `-/+` (replace) on any `base` resource or any stateful resource (bucket,
  table, vector index, Neptune cluster).
- Region `us-east-2`. The required tags (`project`, `environment`, `stack`, `phase`,
  `cost-guard`, `owner-role`) appear in `tags_all`.
- No `0.0.0.0/0` or `::/0` in any security-group rule. No NAT gateway. No internet gateway route on
  the private route table.
- IAM documents match README section 13.9. The only `"*"` resources are the documented ones
  (`ecr:GetAuthorizationToken`, `ecs:DescribeTaskDefinition`, `ecs:ListTasks` with a cluster
  condition, `ec2:DescribeVpcEndpoints` on the deployment role (no resource-level permission [U],
  read-only; IR12-3, review R-P12-1 M1), and the Step Functions log-delivery actions). There are
  no `"*"` actions. The Step Functions role has `elasticmapreduce:DescribeStep` only (no
  AddJobFlowSteps, CancelSteps or `events:` grant).
- No secret value appears anywhere. `aws_secretsmanager_secret` has no version, and
  `budget_notification_emails` shows `(sensitive value)`. Note (SWO-11 n4): with the default
  `budget_enabled = false` no resource uses `budget_notification_emails`, so the `(sensitive
  value)` check has nothing to show and is vacuous; it applies only to a plan with
  `budget_enabled = true`. The no-secret-value check still applies to every plan.
- I12-2 roots: every `aws_ecs_service` has `desired_count = 0` unless an approved window says
  otherwise; task definitions reference the secret only by ARN (`valueFrom`) and the image by a
  40-hex Git SHA; `aws_neptune_cluster` appears only with `neptune_enabled`, with
  `publicly_accessible = false` on the instance; the DynamoDB `query-session` table shows
  `ttl { attribute_name = "expiresAt", enabled = true }` and no other table has `ttl`; the five
  indexes show dimension 1024, cosine, float32; no S3 Vectors index, DynamoDB table or Neptune
  cluster is replaced; the state machine role is identity's; SQS actions only on the `data`
  embedding-ingest role (statement `EmbeddingQueueAndDeadLetterQueue`: the six actions of README
  section 14.6 on exactly the queue and DLQ ARNs; no `PurgeQueue`, no redrive action); `emr-run`
  steps all start with `timeout`.
- Phase 13: `runtime` task definitions show `skip_destroy = true` and the seven
  `SCHOLARCHAIN_STORE_*` variables (README section 14.7), never `SCHOLARCHAIN_RAG_BEDROCK_*`;
  identity shows `InvokeApprovedModels` only with `model_invoke_enabled` (generation ARNs only) and
  `InvokeQueryEmbeddingModel` only with `query_embedding_enabled` (Titan ARN only); `neptune`
  parameter groups appear only with `neptune_enabled`, with the family derived from
  `engine_version` and `neptune_query_timeout` in the instance group only.
