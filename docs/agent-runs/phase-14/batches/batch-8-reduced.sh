#!/usr/local/bin/bash
# Batch 8 (H14-53): REDUCED end-to-end run, one terminal, no interaction.
#   Part 1: paced Titan ingest of a small corpus: 6 subject shards of 1/96 of e301 (~77 units each,
#           ~460 in all), each with its own build-corpus and ingest run, sequentially, with a 75 s
#           cooldown between shards (explicit pacing; the account throttled at ~1 successful call/s,
#           H14-51). Corpus-size gate BEFORE any Titan call: <= 500 units in all and >= 20
#           researcher-profile-v1 units. On the FIRST ingest failure: stop, no retry (H14-53).
#   Part 2: activate -> runtime plan+apply (gated) -> secret -> approval -> deploy -> smoke ->
#           recorded queries -> latency -> elasticity if before 01:40 -> Cost Explorer.
# Fresh role sessions into NEW credential files; no DEBUG logging (private logback config).
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-8-reduced.sh 2>&1 | tee ~/ScholarChain-private/batch-8.log
# START THE SCREEN RECORDING when the log prints "6/8 smoke test".
export CR=~/ScholarChain-private/p14-creds-r
source "$(dirname "$0")/common.sh"
unmark batch-2-titan
check_binding
URL=$(out network http_api_endpoint); K=$PRIV/p14-api-key
[ "$(docker info --format '{{.Architecture}}')" = aarch64 ] && ARCH=ARM64 || ARCH=X86_64; echo "cpu_architecture=$ARCH"
SR=$(out data store_root); GRT=$(out data graph_root)
SHARDS="0 1 2 3 4 5"; N=96; COOL=75
R=$PRIV/reduced; mkdir -p "$R"

say "0/8 fresh role sessions (new credential file; the exposed session is not reused)"
p14_assume sc-p14-ingest embedding_ingest_role_arn
p14_assume sc-p14-loader loader_role_arn

say "1a/8 build the small corpus (no Titan call): shards $SHARDS of $N"
deadline 2026-11-30T06:40:00Z "no corpus build after 00:40 CST"
total=0; rp=0
for i in $SHARDS; do
  c=run1:$(uuidgen | tr A-Z a-z); g=run1:$(uuidgen | tr A-Z a-z); a=run1:$(uuidgen | tr A-Z a-z)
  printf 'corpus=%s\ningest=%s\nattempt=%s\n' "$c" "$g" "$a" > "$R/ids-$i.txt"
  run_r build-corpus --config "$CONF" --graph-root "$GRT" --graph-run "$G" --run-id "$c" --ingest-run "$g" \
    --store-root "$SR" --profile sc-p14-ingest --confirm-run "$G" --shard "$i/$N" > "$R/build-$i.json" 2> "$R/build-$i.err"
  u=$(jq -r '.plannedUnits' "$R/build-$i.json"); m=$(jq -r '.manifestUri' "$R/build-$i.json")
  [ "$(jq -r '.planRejected' "$R/build-$i.json")" = 0 ] && [ "$(jq -r '.titanTokenBoundRejected' "$R/build-$i.json")" = 0 ] || die "shard $i: rejected units"
  # researcher-profile units of this shard: count in the unit files written next to the manifest
  ud=${m%/manifest.json}/units/
  aws s3 cp --quiet "$ud" "$R/units-$i/" --recursive || die "shard $i: cannot read its unit files"
  n_rp=$(cat "$R/units-$i"/*.jsonl | grep -c '"researcher-profile-v1"' || true)
  echo "shard $i: units=$u researcher-profile=$n_rp manifest=$m" | tee -a "$R/sizes.txt"
  echo "$m" > "$R/manifest-$i.txt"; total=$((total+u)); rp=$((rp+n_rp))
done
say "CORPUS SIZE GATE: total=$total (must be <= 500), researcher-profile=$rp (must be >= 20)"
[ "$total" -le 500 ] && [ "$rp" -ge 20 ] || die "corpus size gate failed: no Titan call made"

say "1b/8 paced Titan ingest, shard by shard (stop on the FIRST failure, no retry)"
deadline 2026-11-30T06:55:00Z "no Titan ingest start after 00:55 CST"
for i in $SHARDS; do
  . "$R/ids-$i.txt"; m=$(cat "$R/manifest-$i.txt")
  p14_assume sc-p14-ingest embedding_ingest_role_arn >/dev/null
  run_s verify-embedding-manifest --config "$CONF" --profile sc-p14-ingest --manifest "$m" > "$R/vem-$i.txt" 2>&1 || die "shard $i: manifest verify failed"
  run_r ingest --config "$CONF" --manifest "$m" --attempt-run "$attempt" --provider bedrock --profile sc-p14-ingest --confirm-run "$G" --queue manifest > "$R/ingest-$i.json" 2> "$R/ingest-$i.err" \
    || die "shard $i: ingest FAILED ($(jq -r '.code + " " + (.detail // "")' "$R/ingest-$i.json" 2>/dev/null)); stopping, no retry"
  run_r ingest --config "$CONF" --manifest "$m" --attempt-run "$attempt" --verify --provider bedrock --profile sc-p14-ingest --confirm-run "$G" --queue manifest > "$R/verify-$i.json" 2> "$R/verify-$i.err" \
    || die "shard $i: ingest --verify FAILED; stopping"
  jq -c '{shard: '"$i"', succeeded, vectorsWritten: .counters.vectorsWritten, embedCalls: .counters.embedCalls, embedRetries: .counters.embedRetries, inputTokens: .counters.inputTokens}' "$R/ingest-$i.json" | tee -a "$R/ingest-summary.jsonl"
  [ "$(jq -r '.succeeded' "$R/ingest-$i.json")" = true ] || die "shard $i: ingest did not succeed; stopping"
  [ "$i" = 5 ] || { echo "cooldown ${COOL}s (pacing)"; sleep "$COOL"; }
done
jq -s '{vectors: (map(.vectorsWritten)|add), embedCalls: (map(.embedCalls)|add), retries: (map(.embedRetries)|add), tokens: (map(.inputTokens)|add)}' "$R/ingest-summary.jsonl" | tee "$R/ingest-total.json"
mark batch-2-titan

say "1/7 activate (registry only; needs the fresh batch-1 load marker)"
fresh_mark batch-1-load || die "no fresh batch-1 load marker: Neptune was not loaded in this window"
NC=$(out neptune cluster_identifier)
p14_assume sc-p14-loader loader_role_arn
run_s activate --config "$CONF" --profile sc-p14-loader --graph-run "$G" --confirm-run "$G" --neptune-cluster-id "$NC" 2>&1 | tee "$PRIV/p14-activate.log" | grep -v DEBUG | tail -20
grep -v DEBUG "$PRIV/p14-activate.log" | grep -qiE 'ACTIVE|activated' || die "activate did not report ACTIVE; services_backend_ready cannot be asserted"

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
say "BATCH 8 DONE: see $PRIV/demo and $PRIV/timings.txt. Teardown starts by 02:15 CST."
