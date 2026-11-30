# Option F: human plan commands (H14-30). Plans only; every apply is a separate gated human step

> **Update at 20:10 CST (H14-31).** HEAD is commit B `a51883b` and the tree is clean, so the H14-27
> plan-binding rule is met: every root is planned from the committed tree. Proposed Neptune
> `stop_by_utc = "2026-11-30T07:30:00Z"` (01:30 CST, after the proposed 00:15 hard teardown); it is a
> label only and stops nothing.

Run everything from `~/ScholarChain`. (Original text: HEAD is 58399dc, plus the reviewed uncommitted changes.)

Under the H14-27 rule, **network** and **neptune** are planned from the reviewed working tree. After
commit B, `git diff <commit B> -- infra/terraform` must be empty before any apply; otherwise plan
again. base, foundation, identity and data are unchanged since commit A.

Account-bearing values (ARNs) go only in private var files outside the repository.

## 0. Read-only lookups (H13-16)

```sh
export AWS_REGION=us-east-2 AWS_PAGER=""
aws neptune describe-db-engine-versions --engine neptune --query 'DBEngineVersions[].[EngineVersion,DBParameterGroupFamily]' --output text | tail -5
aws neptune describe-orderable-db-instance-options --engine neptune --engine-version <chosen 1.4.x.y> \
  --query 'OrderableDBInstanceOptions[].DBInstanceClass' --output text | tr '\t' '\n' | sort -u | grep -E 't3|t4g|r6g' | head
aws bedrock get-inference-profile --inference-profile-identifier us.anthropic.claude-haiku-4-5-20251001-v1:0 \
  --query 'models[].modelArn' --output text
aws ssm get-document --name SSM-SessionManagerRunShell --query Content --output text 2>/dev/null | head -20
```

- Choose the latest 1.4.x engine version that supports your intended instance class. The smallest is
  usually `db.t3.medium` or `db.t4g.medium` [U].
- For the Session Manager preferences: if they require KMS or S3/CloudWatch logging, report it.

## 1. Private window var file: `~/ScholarChain-private/phase14-f.tfvars` (fill in by hand)

```hcl
# identity
model_invoke_enabled    = true
query_embedding_enabled = true
generation_model_arns = [
  "arn:aws:bedrock:us-east-2:<ACCOUNT>:inference-profile/us.anthropic.claude-haiku-4-5-20251001-v1:0",
  # plus exactly the ARNs printed by get-inference-profile above
]
# data
loader_role_enabled      = true
embedding_ingest_enabled = true
# network
interface_endpoints_enabled = true
interface_endpoint_services = ["ecr.api", "ecr.dkr", "logs", "secretsmanager", "s3vectors", "bedrock-runtime", "ssm", "ssmmessages", "ec2messages"]
ingress_enabled             = true
loader_host_enabled         = true
# neptune
neptune_enabled = true
stop_by_utc     = "2026-11-30T05:30:00Z"   # tag and plan precondition only; it stops NOTHING
engine_version  = "<chosen 1.4.x.y>"
instance_class  = "<chosen class>"
```

Check the first six `interface_endpoint_services` entries against the default in
`network/variables.tf` (about :83-93), and keep them identical.

## 2. Plans (order: base → foundation → identity → data → network → neptune)

```sh
cd ~/ScholarChain
export AWS_REGION=us-east-2 AWS_PAGER=""
P=~/ScholarChain-private/plans/phase-14; mkdir -p "$P"
C=<your private course var file>; F=~/ScholarChain-private/phase14-f.tfvars
for r in base foundation; do scripts/plan.sh --root $r --plans-dir "$P" --var-file "$C"; done
for r in identity data; do scripts/plan.sh --root $r --plans-dir "$P" --var-file "$C" --var-file "$F"; done
```

Apply base, foundation, identity and data **after G-F2.** network and neptune read the state of the
roots they depend on, so plan them after those applies:

```sh
scripts/plan.sh --root network --plans-dir "$P" --var-file "$C" --var-file "$F"
scripts/plan.sh --root neptune --plans-dir "$P" --var-file "$C" --var-file "$F"
```

Paste back for each root:
- the `STEP plan OK` line;
- `Plan: N to add, M to change, D to destroy`;
- PLAN-SHA256;
- every change, replace or destroy address.

Expected: **0 destroy or replace anywhere** (stop S7 otherwise). base shows **No changes**. Network
and Neptune open the billable window and need **G-F4**.

## 3. Loader host (after the network apply; plain terraform, since plan.sh does not list it)

```sh
cd ~/ScholarChain/infra/terraform/loader-host
terraform init -input=false
terraform plan -input=false -var 'stop_by_utc=<now + ≤ 6 h, UTC ISO-8601>' -var 'neptune_cluster_endpoint=<from neptune output>' -out "$P/loader-host.tfplan"
shasum -a 256 "$P/loader-host.tfplan"
```

The instance self-terminates **120 min after boot**. Apply it only when the load is ready to start.

## 4. Temporary loader credentials: only after the data apply AND the load gate (H14-26(e))

The commands are prepared at that gate with the real loader-role ARN. The credentials go into a
temporary named profile in `~/.aws/credentials`, which is deleted after the window. They are never
pasted into chat or into evidence.
