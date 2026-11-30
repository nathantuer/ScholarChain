#!/usr/local/bin/bash
# Batch 3 (H14-44): identity re-plan -> (wait for batch 1: Neptune loaded and activated) -> runtime
# plan and apply -> API-key secret -> approval file -> deploy (clone) -> smoke test -> recorded live
# queries -> latency sample -> elasticity (if time) -> Cost Explorer. Human-run in terminal C, start
# it now; it waits by itself:
#   bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-3-runtime.sh 2>&1 | tee ~/ScholarChain-private/batch-3.log
# Gates: G-F5 (identity re-plan, runtime apply, secret value, approval, deploy), G-F6 (<= 80 live
# queries), G-F7 (elasticity 1 -> 2 -> 1 for query-api), as approved under H14-44, with automatic
# conformance checks. START THE SCREEN RECORDING before step 6.
source "$(dirname "$0")/common.sh"
check_binding
rm -f "$PRIV/timings.txt"
URL=$(out network http_api_endpoint); K=$PRIV/p14-api-key
[ "$(docker info --format '{{.Architecture}}')" = aarch64 ] && ARCH=ARM64 || ARCH=X86_64; echo "cpu_architecture=$ARCH"

say "1/8 identity re-plan (Neptune read grant) and apply"
NR=$(out neptune cluster_resource_id); echo "$NR" | grep -Eq '^cluster-[A-Z0-9]{10,40}$' || die "bad cluster resource id"
PF=$(plan_root identity --var "neptune_cluster_resource_id=$NR")
load_plan identity "$PF"; bind_plan "$PF" yes
conform identity 'aws_iam_role_policy:update' 1 7
check_identity_replan "$NR"
apply_saved identity "$PF"

say "2/8 wait for batch 1 (Neptune loaded and activated); hard limit 23:20 CST"
until fresh_mark batch-1-neptune || ! before 2026-11-30T05:20:00Z; do sleep 20; done
fresh_mark batch-1-neptune || die "no fresh batch-1 marker (Neptune loaded and activated) by 23:20 CST: no runtime deploy"
[ "$PRIV/p14-activate.log" -nt "$PRIV/batch-1-load.ok" ] || die "activate log is older than this window's load"
grep -qiE 'ACTIVE|activated' "$PRIV/p14-activate.log" || die "activate did not report ACTIVE; services_backend_ready cannot be asserted (see p14-activate.log)"

say "3/8 runtime plan (image $SHA, counts 0, services_backend_ready=true) and apply"
deadline 2026-11-30T05:35:00Z "no runtime apply after 23:35 CST"
PF=$(plan_root runtime --var "image_tag=$SHA" --var "services_backend_ready=true" --var "cpu_architecture=$ARCH")
load_plan runtime "$PF"; bind_plan "$PF" yes
conform runtime 'aws_ecr_repository:create|aws_ecr_lifecycle_policy:create|aws_ecs_cluster:create|aws_ecs_service:create|aws_ecs_task_definition:create|aws_cloudwatch_log_group:create' 8 30
check_runtime
RP=$(shasum -a 256 "$PF" | awk '{print $1}')
apply_saved runtime "$PF"

say "4/8 API key (local, mode 0600) and secret value (hash only)"
[ -e "$K" ] || ( umask 077; openssl rand -hex 32 | tr -d '\n' > "$K" )
H=$(shasum -a 256 < "$K" | awk '{print $1}')
aws secretsmanager put-secret-value --secret-id "$(out identity api_key_hashes_secret_arn)" \
  --secret-string "[{\"id\":\"p14-demo\",\"sha256\":\"$H\",\"scopes\":[\"query\",\"read\",\"audit\"]}]" --query VersionId --output text
unset H

say "5/8 approval file (clone, untracked) and deploy"
AP=docs/agent-runs/phase-14/approval-deploy-1.md
( cd "$CLONE" && mkdir -p docs/agent-runs/phase-14 && [ -e "$AP" ] || cat > "$CLONE/$AP" <<EOF
# G-F5 deployment approval (human), Phase 14 option F
approved-by: Nathan Tueres (human), decision H14-44
approved-at: $(date -u +%Y-%m-%dT%H:%M:%SZ)
environment: course
git-sha: $SHA
runtime-plan-sha256: $RP
desired-counts: query-api=1,query-worker=1,jobs-api=1,evidence-api=1,graph-api=1,explain-api=1
elasticity (G-F7): query-api 1 -> 2 -> 1 through this script, same plan and commit
window: W4 opened 2026-11-30T03:35:47Z; hard teardown start 2026-11-30T06:15:00Z
EOF
)
( cd "$CLONE" && [ "$(git status --porcelain=v1 --untracked-files=all)" = "?? $AP" ] ) || die "clone tree is not exactly the approval file"
deploy() {  # <query-api count> <record name>
  ( cd "$CLONE" && scripts/deploy.sh --environment course --git-sha "$SHA" \
      --desired-counts "query-api=$1,query-worker=1,jobs-api=1,evidence-api=1,graph-api=1,explain-api=1" \
      --approval-ref "$AP" --runtime-plan-sha256 "$RP" --record-file "$PRIV/deploy-record-$2.txt" ) 2>&1 \
    | tee "$PRIV/deploy-$2.log" | mask | grep -E '^STEP|IMAGE-DIGEST|RESULT'
}
deadline 2026-11-30T05:50:00Z "F-S5: no deploy start after 23:50 CST"
T0=$(date +%s); deploy 1 1; echo "deploy-1 seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"

say "6/8 smoke test (recording on)"
( cd "$CLONE" && SCHOLARCHAIN_SMOKE_API_KEY=$(cat "$K") scripts/smoke-test.sh --target aws --base-url "$URL" \
    --environment course --git-sha "$SHA" --question "How many distinct coauthors does Keke Zhai have?" ) 2>&1 | tee "$PRIV/smoke-1.log" | grep -E '^STEP|RESULT'

deadline 2026-11-30T06:05:00Z "no new live queries after 00:05 CST (teardown prep)"
say "7/8 recorded live queries, evidence, explain, unsupported claim, latency (G-F6)"
HF=$PRIV/p14-auth-header; ( umask 077; printf 'Authorization: Bearer %s\n' "$(cat "$K")" > "$HF" )   # key never on a command line
q() { curl -sS -X POST "$URL/v1/query" -H 'Content-Type: application/json' -H "Idempotency-Key: demo-$(date +%s)-$RANDOM" -H @"$HF" -d "{\"question\": \"$1\", \"mode\": \"synchronous\"}"; }
g() { curl -sS "$URL$1" -H @"$HF"; }
D=$PRIV/demo; mkdir -p "$D"
q "Who are the direct coauthors of Keke Zhai?" | tee "$D/q1.json" | jq .
QID=$(jq -r '.queryId // empty' "$D/q1.json")
[ -n "$QID" ] && g "/v1/queries/$QID/evidence" | tee "$D/q1-evidence.json" | jq .
EID=$(jq -r '[.. | .evidenceId? // empty] | first // empty' "$D/q1-evidence.json" 2>/dev/null || true)
[ -n "$EID" ] && g "/v1/evidence/$EID" | tee "$D/q1-evidence-item.json" | jq .
[ -n "$QID" ] && g "/v1/explain/$QID" | tee "$D/q1-explain.json" | jq .
q "How many distinct coauthors does Keke Zhai have?" | tee "$D/q2.json" | jq .
q "Which 3 researchers have the most distinct coauthors?" | tee "$D/q3.json" | jq .
q "Is Keke Zhai the most cited author in physics?" | tee "$D/q4-unsupported.json" | jq .
lat() {  # <label> <n> <parallel>
  seq 1 "$2" | xargs -P "$3" -I{} curl -sS -o /dev/null -w '%{http_code} %{time_total}\n' -X POST "$URL/v1/query" \
      -H 'Content-Type: application/json' -H "Idempotency-Key: $1-{}-$$" -H @"$HF" \
      -d '{"question": "How many distinct coauthors does Keke Zhai have?", "mode": "synchronous"}' \
    | tee "$D/latency-$1.txt" | awk '{n++; s+=$2; if($1!=200) e++} END {printf "%s: n=%d mean=%.3fs non200=%d\n", "'"$1"'", n, s/n, e+0}' | tee -a "$PRIV/timings.txt"
}
lat seq10 10 1
lat par10-1task 10 5

say "8/8 elasticity (G-F7): query-api 1 -> 2 -> 1, only if started before 23:55 CST"
if before 2026-11-30T05:55:00Z; then
  T0=$(date +%s); deploy 2 2; echo "scale-out 1->2 seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"
  aws ecs describe-services --cluster "$(out runtime ecs_cluster_name)" --services "$(tf runtime output -json ecs_service_names | jq -r '."query-api"')" \
    --query 'services[0].[desiredCount,runningCount]' --output text 2>/dev/null | tee -a "$PRIV/timings.txt" || true
  lat par10-2tasks 10 5
  T0=$(date +%s); deploy 1 3; echo "scale-in 2->1 seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"
else
  echo "ELASTICITY NOT DEMONSTRATED: no time before the 00:15 teardown" | tee -a "$PRIV/timings.txt"
fi
aws ce get-cost-and-usage --region us-east-1 --time-period Start=2026-11-01,End=2026-12-01 --granularity MONTHLY \
  --metrics UnblendedCost --query 'ResultsByTime[].Total.UnblendedCost' --output text | tee -a "$PRIV/timings.txt" || true
say "BATCH 3 DONE: see $PRIV/demo and $PRIV/timings.txt. Teardown starts at 00:15 CST."
