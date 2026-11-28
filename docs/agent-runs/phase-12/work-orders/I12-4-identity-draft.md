# Draft work order I12-4 (infra-engineer): narrow source edit of the `identity` root

**DRAFT for human review (H12-E2). Not dispatched.** Dispatch needs the human's explicit approval, which
also records that a fresh infra-engineer run editing these `.tf` source files with the **Edit tool only** is
an approved new operation and not a retry of the I12-2 command the guard blocked (a `python3` heredoc in
Bash, "Bash command mutates Terraform state"). The guard and its rules are unchanged; no Bash command may
write any file in this work order.

Wall-clock budget: 60 min. Editing agent (the only one running). Writes only the three `identity` files named below, plus the documentation lines named under
Validation (`infra/terraform/README.md`, `infra/terraform/environments/course.tfvars.example`,
`infra/terraform/PLANNING.md`).

## Why

I12-2 created the course data stores in the new root `data` with names from `modules/naming`
(`scholarchain-<env>` tables, `scholarchain-<env>-vectors` bucket; `data/dynamodb.tf:21`,
`data/vectors.tf:18`), but `identity` still defaults its policy scope to the disposable `storage-it`
names (`identity/variables.tf` `table_prefix = "scholarchain-it"`, `vector_bucket_name =
"scholarchain-it-vectors"`). Unless the human overrides both in a private variable file, the runtime task
roles would be scoped to the wrong stores. Second, the Step Functions role grants actions the built
state machine never uses (`workflow/states.tf:9-13` uses only `aws-sdk:emr:describeStep`), which is not
least privilege (README.md:1748-1871 gate "IAM policies are scoped to actual resources and actions";
H12-A7). README §14.13 HD-14 records both.

## Exact changes (nothing else)

### A. Data-store names follow `modules/naming` by default

`infra/terraform/identity/variables.tf`
1. `variable "table_prefix"`: `default = null`; validation condition becomes
   `var.table_prefix == null || can(regex("^scholarchain-[a-z0-9.-]{1,40}$", var.table_prefix))`;
   description states that null means `module.naming.table_prefix` (the `data` root's tables) and that an
   explicit value overrides it (for example `scholarchain-it` to scope to `storage-it`).
2. `variable "vector_bucket_name"`: `default = null`; validation
   `var.vector_bucket_name == null || can(regex("^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$", var.vector_bucket_name))`;
   description likewise (null means `module.naming.vector_bucket_name`).
3. Replace the comment block above `table_prefix` ("Defaults are the names `storage-it` creates ...") with
   one stating the new default and the override.

`infra/terraform/identity/main.tf` (locals)
4. Add `table_prefix = coalesce(var.table_prefix, module.naming.table_prefix)` and
   `vector_bucket_name = coalesce(var.vector_bucket_name, module.naming.vector_bucket_name)`.
5. In `table_arn` use `${local.table_prefix}`; in `vector_bucket_arn` use `${local.vector_bucket_name}`.
   Optionally (and only if it validates) take the six table suffixes from `module.naming.table_suffixes`
   instead of the literal list; the lists are identical today (`modules/naming/main.tf:60-67`).

`infra/terraform/identity/outputs.tf`
6. `data_store_names`: `table_prefix = local.table_prefix`, `vector_bucket_name = local.vector_bucket_name`.

`production_index_names` is unchanged (the five `-v1` names equal `keys(module.naming.production_indexes)`).

### B. Step Functions policy narrowed to the actions the state machine uses

`infra/terraform/identity/pipeline-deploy-roles.tf`
7. Statement `EmrStepsOnProjectClusters`: `actions = ["elasticmapreduce:DescribeStep"]` only (remove
   `AddJobFlowSteps` and `CancelSteps`); rename the sid to `DescribeStepsOnProjectClusters`; keep the
   resource and the `aws:ResourceTag/project` condition.
8. Remove the statement `ManagedRuleForEmrStepSync` (no `.sync` integration is used).
9. Keep `StateMachineLogDelivery` unchanged (`workflow/states.tf:163-167` enables logging).
10. Update the section comment above the role: watch-only state machine (DescribeStep), cannot add,
    cancel or launch steps or clusters; a launching state machine (HD-11) would be a reviewed change.

### C. Review R-P12-1 identity findings (added by the orchestrator after R-P12-1)

`infra/terraform/identity/pipeline-deploy-roles.tf` (M1: the deployment role cannot run deploy.sh and
rollback.sh, `reviews/R-P12-1.md`)
11. Add `ecr:DescribeRepositories` to `PushAndInspectServicesImage` (resource: the one repository ARN).
12. Add a statement `DescribeVpcEndpointsReadOnly` with `ec2:DescribeVpcEndpoints` on `"*"` (no
    resource-level support [U]); add it to the documented `"*"` list in README §13.8 and PLANNING.md.
13. Add `ecs:ListTagsForResource` on the six service ARNs and the task-definition family ARNs only if
    `deploy.sh` keeps `--include TAGS` (deploy.sh about :330); otherwise record why it is not needed.

`infra/terraform/identity/runtime-roles.tf` (M2: no `s3:ListBucket`, so a missing object is 403 and
classified AUTHORIZATION, contrary to `modules/storage/STORAGE.md` about :1902-1907)
14. Add a bucket-level statement `ListStoreAndGraphPrefixes`: `s3:ListBucket` on the base bucket ARN
    with a `StringLike` condition on `s3:prefix` for `${store_root_prefix}/*` and `${graph_root_prefix}/*`,
    on the task roles that read or write those prefixes (mirror the loader role, `data/iam.tf` about
    :38-44).

`infra/terraform/identity/main.tf`, `runtime-roles.tf`, `pipeline-deploy-roles.tf` (m5 [U]: CloudWatch
Logs resource ARN form)
15. Grant `logs:CreateLogStream` and `logs:PutLogEvents` (execution role) and `logs:FilterLogEvents`,
    `logs:GetLogEvents` (deployment role) on `arn:...:log-group:<name>:*`, replacing the
    `:log-stream:*` and bare log-group forms; keep the resources limited to the six service log groups.

### Not in scope (human decisions, not changed here)

- HD-16 (`ecs:RegisterTaskDefinition` and `iam:PassRole` for the deployment role so `deploy.sh` can
  register a new revision): **not added**. It widens a role and needs a separate human decision.
- Any other `identity` change, any other root, any script, the guard, settings.

## Validation

`terraform fmt -check -recursive infra/terraform`; in `infra/terraform/identity`: `terraform init
-backend=false -input=false -no-color` and `terraform validate -no-color` (report the exact output). A
read-only `grep` showing that `AddJobFlowSteps`, `CancelSteps` and `events:` no longer appear in
`identity/`. Update `infra/terraform/README.md` §14.13 HD-14 status and `environments/course.tfvars.example`
lines 44-45 comments (the override is no longer needed for the course environment), and
`infra/terraform/PLANNING.md` if it mentions the old defaults.

## Constraints

Same as I12-1/I12-2: no AWS, no plan/apply/destroy/import/state, no state files, no Git writes, no tool
installation. **File changes only with the Edit tool.** A guard block or permission denial stops the step
and is reported, never retried another way. Return the `docs/agents.md` §7 report contract with the full
diff of the three files.
