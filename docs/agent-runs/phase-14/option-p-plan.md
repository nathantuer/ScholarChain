# Option P plan and external deployment blockers (H14-29). Preparation only

> **SUPERSEDED in part by H14-30 (17:45 CST).** The "external deployment blockers" below came from a
> simulation that omitted `aws:RequestedRegion`. With us-east-2 supplied, every listed action is
> allowed. They are kept as a record and **are no longer blockers.** Option P remains the fallback;
> its permission check (§1) and graph-object commands (§2) still apply. Add
> `--context-entries ContextKeyName=aws:RequestedRegion,ContextKeyValues=us-east-2,ContextKeyType=string`
> to the §1 command.

Written at about 17:30 CST. Option P is the revised deployment target, **subject to the permission
check below and separate human gates.**
- **Option P does NOT satisfy the professor's complete end-to-end deployment requirement.** There is
  no Neptune, no deployed runtime services, no API query and no live synthesis.
- The option F implementation (IN14-3, IN14-4 SSM design, Sv14-1/Sv14-2, T14-3) stays in the
  repository as **implemented, reviewed and tested locally, and never deployed.**

## External deployment blockers (organisation SCP, human-run simulation, 2026-11-29)

All of the following return **explicitDeny** with AllowedByOrganizations=false:

| Action | What it blocks |
|---|---|
| `ssm:StartSession` | The SSM loader (option D) and ECS Exec |
| `ec2-instance-connect:OpenTunnel`, `SendSSHPublicKey` | The EICE tunnel (option E) |
| `ec2:CreateInstanceConnectEndpoint`, `DeleteInstanceConnectEndpoint` | The EICE tunnel (option E) |
| `ecs:RunTask`, `ecs:RegisterTaskDefinition` | The ECS loader task (option B), **and the runtime services themselves**: deploy.sh registers task definitions |
| `rds:CreateDBCluster` | **Creating Neptune at all** |
| `neptune-db:connect` | Any Neptune data-plane access |

`iam:PassRole` is allowed.

Consequence: in this account, today, it is impossible to create Neptune, to run ECS tasks, or to
open any interactive or tunnelled path into the VPC. Minimum acceptance criteria 5 (Neptune), 8
(deployed graph + vector RAG) and 12 (elasticity) are blocked **externally**. Criterion 9 (an LLM
returns evidence-backed claims) has no deployed path; the Phase 5 live adjudication record remains
the only live LLM evidence. **No bypass was attempted.** A request to the course or organisation
administrator is the only compliant route (the human's decision).

## What option P demonstrates live

- **Terraform-created resources:** `foundation` (budget) and `data` (the DynamoDB table, the S3
  Vectors bucket and production index, the loader and ingest roles).
- **DynamoDB operational state:**
  - `verify`;
  - `load-dynamodb` and `load-entity-links` (registry, run ledger, metrics, entity links);
  - optionally `activate` **without** `--neptune-cluster-id`. That marks the DynamoDB and S3 stores
    only, and it is disclosed.
- **Titan embedding:** real Titan V2 embeddings from `build-corpus` + `ingest --provider bedrock`.
- **S3 Vectors:** real vectors stored, and **queried** by the ingest's live smoke queries, which
  report subject IDs and ranks.
- **Measurements:** throughput, counts, cost and query latency (`costAndObjects`, `smokeQueries`,
  timings).

**Recommended roots: `base` (expect no changes), `foundation`, `data`. Skip `identity`.** It holds
only the runtime roles and the API-key secret, which option P never uses. The secret also costs
$0.40 a month. `data` reads only `base` state.

## 1. Consolidated read-only permission check (human-run)

The same simulation as before, covering every option P action, including cleanup:

```sh
export AWS_REGION=us-east-2 AWS_PAGER=""
R="$(aws sts get-caller-identity --query Arn --output text | sed -E 's#:sts::([0-9]+):assumed-role/([^/]+)/.*#:iam::\1:role/\2#')"
aws iam simulate-principal-policy --policy-source-arn "$R" --action-names \
  budgets:ViewBudget budgets:ModifyBudget \
  dynamodb:CreateTable dynamodb:DescribeTable dynamodb:UpdateTable dynamodb:DeleteTable \
  dynamodb:DescribeContinuousBackups dynamodb:UpdateContinuousBackups dynamodb:DescribeTimeToLive \
  dynamodb:TagResource dynamodb:ListTagsOfResource \
  dynamodb:PutItem dynamodb:GetItem dynamodb:UpdateItem dynamodb:Query dynamodb:BatchWriteItem \
  s3vectors:CreateVectorBucket s3vectors:GetVectorBucket s3vectors:DeleteVectorBucket \
  s3vectors:CreateIndex s3vectors:GetIndex s3vectors:ListIndexes s3vectors:DeleteIndex \
  s3vectors:PutVectors s3vectors:GetVectors s3vectors:QueryVectors s3vectors:ListVectors s3vectors:DeleteVectors \
  iam:CreateRole iam:GetRole iam:DeleteRole iam:TagRole iam:PutRolePolicy iam:GetRolePolicy \
  iam:DeleteRolePolicy iam:ListRolePolicies iam:ListAttachedRolePolicies iam:ListInstanceProfilesForRole \
  sts:AssumeRole \
  s3:GetObject s3:ListBucket s3:PutObject s3:GetBucketLocation \
  bedrock:InvokeModel \
  kms:Decrypt kms:GenerateDataKey \
  --query 'EvaluationResults[?EvalDecision!=`allowed`].[EvalActionName,EvalDecision,OrganizationsDecisionDetail.AllowedByOrganizations]' \
  --output table
```

- An **empty table means every action is allowed.** Report every row that does appear.
- `kms:*` matters only if the base bucket uses SSE-KMS.
- `sts:AssumeRole` with the loader role as the resource is what really decides the temporary
  credentials. An `implicitDeny` on the `*` resource can be a false negative. After the data apply,
  run it again with `--resource-arns <loader role ARN>`.

## 2. The extra graph object (984 vs 983): read-only

```sh
B=scholarchain-emr-run-5d293c4dd02bdbc760ec3dea19; P=~/ScholarChain-private
aws s3 ls "s3://$B/output/graph/" --recursive > "$P/s3-graph-listing.txt"
awk '{print $4}' "$P/s3-graph-listing.txt" | sed 's#^output/graph/##' | sort > "$P/s3-keys.txt"
(cd "$P/p6-emr-e301/graph-root" && find . -type f | sed 's#^\./##' | sort) > "$P/local-keys.txt"
wc -l "$P/s3-keys.txt" "$P/local-keys.txt"
comm -23 "$P/s3-keys.txt" "$P/local-keys.txt"     # only in S3
comm -13 "$P/s3-keys.txt" "$P/local-keys.txt"     # only local
grep -F -- "$(comm -23 "$P/s3-keys.txt" "$P/local-keys.txt" | head -1)" "$P/s3-graph-listing.txt"
```

Report the key, size and timestamp. Do not delete it. Its effect on `verify` is decided once it is
known.

## 3. Set-1 plans for option P (replaces `human-commands-set1.md` for P)

```sh
cd ~/ScholarChain
export AWS_REGION=us-east-2 AWS_PAGER=""
P=~/ScholarChain-private/plans/phase-14; mkdir -p "$P"
C=<your private course var file>
cat > ~/ScholarChain-private/phase14-p.tfvars <<'EOF'
loader_role_enabled      = true
embedding_ingest_enabled = true
EOF
scripts/plan.sh --root base       --plans-dir "$P" --var-file "$C"
scripts/plan.sh --root foundation --plans-dir "$P" --var-file "$C"
scripts/plan.sh --root data       --plans-dir "$P" --var-file "$C" --var-file ~/ScholarChain-private/phase14-p.tfvars
```

- Expected: base **No changes**; foundation, a budget (1 add); data, about 12 + 2 + 2 to add, **0 to
  destroy**.
- Paste the `STEP plan OK` line, the summary, PLAN-SHA256 and every change or destroy address.
- `trusted_principal_arns` in your course var file must name the role you use, or the loader role
  cannot be assumed.

## 4. Option P human sequence (after G-F2)

| Time | Step |
|---|---|
| 17:35-17:45 | Permission check (§1) and the graph object (§2) |
| 17:45-18:05 | Plans (§3); orchestrator review; G-F2 sign |
| 18:05-18:20 | Apply foundation and data (no hourly cost) |
| 18:20-18:30 | **Load gate**, then temporary loader-role credentials (`aws sts assume-role` → a temporary profile in `~/.aws/credentials`) |
| 18:30-19:00 | `verify`, `load-dynamodb`, `load-entity-links` (and optionally `activate` with no Neptune flag) |
| 19:00-19:40 | G-F3: `build-corpus`, `ingest --provider bedrock` (Titan ≤ $0.50), `ingest --verify` |
| 19:40-20:00 | Evidence: the ingest JSON (costs, counts, smoke queries), read-only DynamoDB `get-item` of the registry and run records, the S3 Vectors counts; screen recording |
| 20:00-20:15 | `archive-evidence.sh`; inventory before |
| 20:15-20:45 | Cleanup decision (G-F8): teardown plans for data and foundation, applied, **or** retain with explanation and a cleanup date; inventory after; temporary profile deleted |

The exact StorageLoadMain and RagCorpusMain commands, with the private config templates, follow after
the plans are applied, when the real resource names are known.

Cost bound: Titan ≤ $0.50; DynamoDB and S3 Vectors requests and storage, cents; no hourly
resource; the budget is free. **Total ≤ $1.**
