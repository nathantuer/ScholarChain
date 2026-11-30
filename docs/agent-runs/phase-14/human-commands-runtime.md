# Option F: runtime commands for the human (identity re-plan → G-F5 deploy → G-F6 live query). Prepared about 22:15 CST (H14-42)

**Status: UNVERIFIED LIVE.** The orchestrator assembled these from:
- `runtime/variables.tf:47-126`, `identity/api-key-secret.tf:1-13`, `identity/outputs.tf`,
  `network/outputs.tf:77-86`;
- SERVICES.md §5-6 (hashes JSON `[{"id","sha256","scopes"}]`; scopes `query`, `read`, `audit`;
  Bearer header);
- `scripts/lib/common.sh:331-449` (the approval file and source-tree rules);
- the headers of the deploy and smoke-test scripts.

Every apply below is a separately gated human step. Nothing here runs before its gate.

**Order:**
1. R1 after `activate` succeeds (L5e). The Neptune resource ID exists already, so the R1 *plan* can
   be made now.
2. R2 right after the Neptune load.
3. R3-R5 once `activate` is OK (`services_backend_ready = true` asserts it).
4. R6-R7: G-F5.
5. R8-R9: G-F6.

Shell setup for every block:

```sh
cd ~/ScholarChain && export AWS_REGION=us-east-2 AWS_PAGER="" && set -o pipefail
P=~/ScholarChain-private/plans/phase-14; C=~/.scholarchain/course.tfvars; T=~/.scholarchain/trusted-principal.tfvars; F=~/ScholarChain-private/phase14-f.tfvars
SHA=a51883b2acb37ae7a82009784fcd64ba13aee22d
flt() { sed -E 's/[0-9]{12}/<acct>/g' | grep -E 'STEP arguments OK|STEP plan|Plan:|No changes|PLAN-SHA256|must be replaced|will be destroyed|will be updated in-place|STEP .* FAIL|RESULT'; }
```

## R1. Identity re-plan: adds the Neptune read grant to the runtime task policies

```sh
NR=$(terraform -chdir=infra/terraform/neptune output -raw cluster_resource_id); echo "$NR" | grep -Eq '^cluster-[A-Z0-9]{10,40}$' && echo resource-id-ok
scripts/plan.sh --root identity --plans-dir "$P" --var-file "$C" --var-file "$T" --var-file "$F" --var "neptune_cluster_resource_id=$NR" 2>&1 | tee "$P/plan-identity-2.log" | flt
```

- **Expect:** 0 to add, **about 2-6 to change** in place (the `aws_iam_role_policy.task[...]` entries
  that gain `NeptuneReadOpenCypher`: query-api, query-worker and possibly graph-api), 0 destroy,
  0 replace.
- Paste the output. The orchestrator reviews it (`runtime-roles.tf:143-188`). Apply it the same way as
  G-F2, using the new checksum and the expected "0 added, N changed, 0 destroyed".

## R2. Loader-host destroy plan (right after `load-neptune` and the tunnel close)

```sh
NE=$(terraform -chdir=infra/terraform/neptune output -raw cluster_endpoint)
terraform -chdir=infra/terraform/loader-host plan -destroy -input=false -var 'stop_by_utc=2026-11-30T07:30:00Z' \
  -var "neptune_cluster_endpoint=$NE" -out "$P/loader-host-destroy.tfplan" 2>&1 | sed -E 's/[0-9]{12}/<acct>/g' | grep -E '^  # |Plan:|Error'
shasum -a 256 "$P/loader-host-destroy.tfplan"
```

Expect `Plan: 0 to add, 0 to change, 4 to destroy` (loader-host resources only). After review, apply
it with the saved destroy plan file. The network SSM endpoints stay until the final teardown, which
saves a network plan now.

## R3. Image architecture (decides `cpu_architecture`)

```sh
docker info --format '{{.Architecture}}'    # x86_64 -> X86_64 ; aarch64 -> ARM64
```

`deploy.sh` checks that the image architecture matches the task definition, and refuses otherwise.

## R4. Runtime plan (counts 0; after `activate` OK)

```sh
ARCH=X86_64    # or ARM64, from R3
scripts/plan.sh --root runtime --plans-dir "$P" --var-file "$C" --var-file "$T" --var-file "$F" \
  --var "image_tag=$SHA" --var "services_backend_ready=true" --var "cpu_architecture=$ARCH" 2>&1 | tee "$P/plan-runtime.log" | flt
```

- **Expect only creates:** the ECR repository and its lifecycle policy, the ECS cluster, 6 task
  definitions, 6 services (desired 0), log groups, and possibly Cloud Map registrations. 0 destroy.
- `services_backend_ready = true` is your assertion that the image of `$SHA` has the `aws` backend
  (verified by commit B review and full check 4) and that the graph run is LOADED and **ACTIVE** (L5e).
  Do not set it before `activate` succeeds.
- Paste the output for review (G-F5). Apply as before with the new checksum.

## R5. API key: generate locally and set the secret value (G-F5; an AWS write outside Terraform, by design H12-A7)

```sh
K=~/ScholarChain-private/p14-api-key
[ -e "$K" ] || ( umask 077; openssl rand -hex 32 | tr -d '\n' > "$K" ); ls -l "$K"     # -rw-------
H=$(shasum -a 256 < "$K" | awk '{print $1}'); echo "$H" | grep -Eq '^[0-9a-f]{64}$' && echo hash-ok
SA=$(terraform -chdir=infra/terraform/identity output -raw api_key_hashes_secret_arn)
aws secretsmanager put-secret-value --secret-id "$SA" \
  --secret-string "[{\"id\":\"p14-demo\",\"sha256\":\"$H\",\"scopes\":[\"query\",\"read\",\"audit\"]}]" --query VersionId --output text
unset H
```

- The raw key never leaves `p14-api-key`. Only its SHA-256 is stored.
- The key file is deleted at teardown.

## R6. Deploy approval file (G-F5), in the clean clone

`deploy.sh` accepts only `?? <approval-ref>` as a status entry, and `--git-sha` must be HEAD. The main
checkout has documentation changes, so this runs in `~/sc-b-a51883b` (H14-34 proposal; **you approve
it at G-F5**).

```sh
RP=<PLAN-SHA256 of the applied runtime plan, from R4>
cd ~/sc-b-a51883b && git rev-parse HEAD     # must equal $SHA
mkdir -p docs/agent-runs/phase-14 && cat > docs/agent-runs/phase-14/approval-deploy-1.md <<EOF
# G-F5 deployment approval (human), Phase 14 option F
approved-by: Nathan Tueres (human)
approved-at: $(date -u +%Y-%m-%dT%H:%M:%SZ)
environment: course
git-sha: $SHA
runtime-plan-sha256: $RP
desired-counts: query-api=1,query-worker=1,jobs-api=1,evidence-api=1,graph-api=1,explain-api=1
window: W4 (opened 2026-11-30T03:35:47Z); hard teardown start 2026-11-30T06:15:00Z
EOF
git status --porcelain=v1 --untracked-files=all     # expect exactly: ?? docs/agent-runs/phase-14/approval-deploy-1.md
```

Copy this file into the main repository afterwards for commit C. Its SHA-256 must equal the deploy
record.

## R7. Deploy (G-F5), in the clone. Executor: you, or deploy-engineer by `/deploy` (your choice at G-F5)

```sh
cd ~/sc-b-a51883b && export AWS_REGION=us-east-2 AWS_PAGER=""
scripts/deploy.sh --environment course --git-sha "$SHA" \
  --desired-counts query-api=1,query-worker=1,jobs-api=1,evidence-api=1,graph-api=1,explain-api=1 \
  --approval-ref docs/agent-runs/phase-14/approval-deploy-1.md --runtime-plan-sha256 "$RP" \
  --record-file ~/ScholarChain-private/deploy-record-1.txt 2>&1 | tee ~/ScholarChain-private/deploy-1.log | grep -E '^STEP|IMAGE-DIGEST|RESULT'
```

- The script builds the image (`sbt dockerLocal`), pushes it by SHA, waits for the scan, sets the
  counts and waits for stability (≤ 900 s).
- **Stop F-S5 (23:35):** unhealthy after one diagnosis of ≤ 15 min → archive, then teardown.
- **Unverified:** whether the deploy script needs anything from the main checkout's Terraform state.
  Its header says the AWS context is read through read-only AWS calls. If it refuses for a missing
  output, paste the message.

## R8. Smoke test (G-F6), with the IN14-3-repaired argument validation (commit B)

```sh
cd ~/sc-b-a51883b
URL=$(cd ~/ScholarChain && terraform -chdir=infra/terraform/network output -raw http_api_endpoint)
SCHOLARCHAIN_SMOKE_API_KEY=$(cat ~/ScholarChain-private/p14-api-key) scripts/smoke-test.sh --target aws --base-url "$URL" \
  --environment course --git-sha "$SHA" --question "How many distinct coauthors does Keke Zhai have?" 2>&1 | tee ~/ScholarChain-private/smoke-1.log | grep -E '^STEP|RESULT'
```

- **The question:** Keke Zhai (`r1:orcid:0000-0002-5240-8011`) is one of the most connected
  researchers in e301. That is 96 coauthor-edge endpoints in the local copy of the Neptune export.
  This was a read-only count by the orchestrator, not a verified answer.
- The form follows the planner's tested questions.

## R9. Live evidence-backed query for the recording (G-F6; ≤ 80 queries in all)

Start the screen recording first. The key goes only through a header file descriptor, never onto the
command line.

```sh
URL=$(cd ~/ScholarChain && terraform -chdir=infra/terraform/network output -raw http_api_endpoint); K=~/ScholarChain-private/p14-api-key
q() { curl -sS -X POST "$URL/v1/query" -H 'Content-Type: application/json' -H "Idempotency-Key: demo-$(date +%s)-$RANDOM" \
      -H @<(printf 'Authorization: Bearer %s\n' "$(cat "$K")") -d "{\"question\": \"$1\", \"mode\": \"synchronous\"}"; }
g() { curl -sS "$URL$1" -H @<(printf 'Authorization: Bearer %s\n' "$(cat "$K")"); }
q "Who are the direct coauthors of Keke Zhai?" | tee ~/ScholarChain-private/demo-q1.json | jq '{queryId, answer: .answer, claims: (.claims|length), evidence: (.evidenceIds|length)}'
QID=$(jq -r .queryId ~/ScholarChain-private/demo-q1.json)
g "/v1/queries/$QID/evidence" | tee ~/ScholarChain-private/demo-q1-evidence.json | jq '.items[0:3]'
g "/v1/explain/$QID" | tee ~/ScholarChain-private/demo-q1-explain.json | jq '{retrieval, synthesis, verification}'
q "How many distinct coauthors does Keke Zhai have?" | jq '{queryId, answer}'
q "Which 3 researchers have the most distinct coauthors?" | jq '{queryId, answer}'
q "Is Keke Zhai the most cited author in physics?" | jq '{queryId, answer, abstained: .abstained}'     # unsupported-claim test
for i in $(seq 1 10); do /usr/bin/time -p curl -sS -o /dev/null -w "%{http_code} %{time_total}\n" -X POST "$URL/v1/query" -H 'Content-Type: application/json' -H "Idempotency-Key: lat-$i-$RANDOM" -H @<(printf 'Authorization: Bearer %s\n' "$(cat "$K")") -d '{"question": "How many distinct coauthors does Keke Zhai have?", "mode": "synchronous"}' 2>/dev/null; done | tee ~/ScholarChain-private/latency-10.txt
```

The JSON field names in the `jq` filters (`answer`, `claims`, `evidenceIds`, `items`, `retrieval`,
and so on) are guesses from the OpenAPI names. If a filter prints `null`, run `jq .` on the saved file
instead. The raw files are the evidence.
