#!/usr/local/bin/bash
# Batch 9 (H14-54): continue batch 8 from the runtime plan stage. Reuses batch 8's verified ingest
# (6/6 shards, 432 vectors, fresh batch-2-titan marker) and its activation; repeats NO corpus build,
# NO Titan call and NO activation. The runtime image check now handles image values that are unknown
# at plan time (new ECR repository URL) with equivalent fail-closed checks (common.sh check_runtime).
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-9-continue.sh 2>&1 | tee ~/ScholarChain-private/batch-9.log
# START THE SCREEN RECORDING when the log prints "6/8 smoke test".
export CR=~/ScholarChain-private/p14-creds-r
source "$(dirname "$0")/common.sh"
check_binding
fresh_mark batch-2-titan || die "no fresh verified-ingest marker from batch 8"
fresh_mark batch-1-load || die "no fresh Neptune load marker"
[ "$PRIV/p14-activate.log" -nt "$PRIV/batch-1-load.ok" ] || die "activation log is not from this window"
grep -v DEBUG "$PRIV/p14-activate.log" | grep -qiE 'ACTIVE|activated' || die "activation did not report ACTIVE"
URL=$(out network http_api_endpoint); K=$PRIV/p14-api-key
[ "$(docker info --format '{{.Architecture}}')" = aarch64 ] && ARCH=ARM64 || ARCH=X86_64; echo "cpu_architecture=$ARCH"

say "3/8 runtime plan (image $SHA, counts 0, services_backend_ready=true) and apply"
deadline 2026-11-30T07:15:00Z "no runtime apply after 01:15 CST"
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
say "require this run's verified-ingest marker"
true
fresh_mark batch-2-titan || die "no fresh verified-ingest marker from this run: no deploy"
deadline 2026-11-30T07:30:00Z "no deploy start after 01:30 CST"
T0=$(date +%s); deploy 1 1; echo "deploy-1 seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"

say "6/8 smoke test (recording on)"
( cd "$CLONE" && SCHOLARCHAIN_SMOKE_API_KEY=$(cat "$K") scripts/smoke-test.sh --target aws --base-url "$URL" \
    --environment course --git-sha "$SHA" --question "How many distinct coauthors does Keke Zhai have?" ) 2>&1 | tee "$PRIV/smoke-1.log" | grep -E '^STEP|RESULT'

deadline 2026-11-30T07:50:00Z "no new live queries after 01:50 CST"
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

say "8/8 elasticity (G-F7): query-api 1 -> 2 -> 1, only if it can start before 01:40 CST"
if before 2026-11-30T07:40:00Z; then
  T0=$(date +%s); deploy 2 2; echo "scale-out 1->2 seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"
  aws ecs describe-services --cluster "$(out runtime ecs_cluster_name)" --services "$(tf runtime output -json ecs_service_names | jq -r '."query-api"')" --query 'services[0].[desiredCount,runningCount]' --output text | tee -a "$PRIV/timings.txt" || true
  lat par10-2tasks 10 5
  T0=$(date +%s); deploy 1 3; echo "scale-in 2->1 seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"
  echo "ELASTICITY: measured scale-out and scale-in through deploy.sh (see timings)" | tee -a "$PRIV/timings.txt"
else
  echo "ELASTICITY NOT DEMONSTRATED: no time before the 02:15 teardown" | tee -a "$PRIV/timings.txt"
fi
aws ce get-cost-and-usage --region us-east-1 --time-period Start=2026-11-01,End=2026-12-01 --granularity MONTHLY \
  --metrics UnblendedCost --query 'ResultsByTime[].Total.UnblendedCost' --output text | tee -a "$PRIV/timings.txt" || true
say "BATCH 9 DONE: see $PRIV/demo and $PRIV/timings.txt. Teardown starts by 02:15 CST."
