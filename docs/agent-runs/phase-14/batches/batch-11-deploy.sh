#!/usr/local/bin/bash
# Batch 11 (H14-57): deploy the EXISTING single-manifest image (digest sha256:5c3f820d…c53a), with
# no delete and no new image, then the live demonstration.
# Cause (H14-57): deploy.sh polls `aws ecr describe-image-scan-findings … --query
# imageScanStatus.status --output text`. That operation paginates; the CLI applies --query per page
# and printed "COMPLETE\nNone", which never equals COMPLETE. This is a deploy.sh parsing defect
# (infra-engineer follow-up). The scan itself completed.
# Gate preserved:
#   (1) this script first reads the scan with --no-paginate and STOPS unless the status is COMPLETE
#       and CRITICAL = 0;
#   (2) deploy.sh then runs unchanged (the clean clone at commit B). The ONLY change is a private
#       PATH wrapper that adds --no-paginate to `aws ecr describe-image-scan-findings` (the same
#       data, first page). deploy.sh still checks COMPLETE and refuses CRITICAL > 0. No --allow-*
#       flag. The tag exists and is immutable, so deploy.sh does not upload again; its local build
#       step reruns from the docker cache.
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-11-deploy.sh 2>&1 | tee ~/ScholarChain-private/batch-11.log
# START THE SCREEN RECORDING when the log prints "6/8 smoke test".
export CR=~/ScholarChain-private/p14-creds-r
source "$(dirname "$0")/common.sh"
check_binding
fresh_mark batch-2-titan || die "no fresh verified-ingest marker"
URL=$(out network http_api_endpoint); K=$PRIV/p14-api-key
REPO_NAME=$(out runtime ecr_repository_name)
export BUILDX_NO_DEFAULT_ATTESTATIONS=1 DOCKER_BUILDKIT=1

say "1/8 independent scan check (read-only, --no-paginate)"
mt=$(aws ecr describe-images --repository-name "$REPO_NAME" --image-ids "imageTag=$SHA" --query 'imageDetails[0].imageManifestMediaType' --output text)
dg=$(aws ecr describe-images --repository-name "$REPO_NAME" --image-ids "imageTag=$SHA" --query 'imageDetails[0].imageDigest' --output text)
st=$(aws ecr describe-image-scan-findings --repository-name "$REPO_NAME" --image-id "imageTag=$SHA" --no-paginate --query 'imageScanStatus.status' --output text)
sev=$(aws ecr describe-image-scan-findings --repository-name "$REPO_NAME" --image-id "imageTag=$SHA" --no-paginate --query 'imageScanFindings.findingSeverityCounts' --output json)
crit=$(jq -r '.CRITICAL // 0' <<<"$sev")
echo "manifest=$mt digest=$dg scan=$st severities=$(tr -d ' \n' <<<"$sev")" | tee -a "$PRIV/timings.txt"
[ "$st" = COMPLETE ] || die "scan status is '$st', not COMPLETE"
[ "$crit" = 0 ] || die "$crit CRITICAL finding(s): not deployed (needs a human decision)"
[ "$dg" = "sha256:5c3f820d15e42cf83edc71788b291371087c92f15a6b11a10bef39cad6b0c53a" ] || die "tag digest changed: $dg"

say "2/8 private aws wrapper: --no-paginate for describe-image-scan-findings only"
W=$PRIV/p14-awswrap; mkdir -p "$W"; REAL_AWS=$(command -v aws)
cat > "$W/aws" <<EOF
#!/bin/bash
if [ "\$1" = ecr ] && [ "\$2" = describe-image-scan-findings ]; then exec "$REAL_AWS" "\$@" --no-paginate; fi
exec "$REAL_AWS" "\$@"
EOF
chmod 700 "$W/aws"
[ "$(PATH="$W:$PATH" aws ecr describe-image-scan-findings --repository-name "$REPO_NAME" --image-id "imageTag=$SHA" --query 'imageScanStatus.status' --output text)" = COMPLETE ] || die "wrapper self-test failed"
echo "wrapper self-test: COMPLETE (single line)"

AP=docs/agent-runs/phase-14/approval-deploy-1.md
[ -f "$CLONE/$AP" ] || die "approval file missing in the clone"
RP=$(sed -n 's/^runtime-plan-sha256: //p' "$CLONE/$AP"); [[ "$RP" =~ ^[0-9a-f]{64}$ ]] || die "approval file has no runtime plan checksum"
( cd "$CLONE" && [ "$(git status --porcelain=v1 --untracked-files=all)" = "?? $AP" ] ) || die "clone tree is not exactly the approval file"
deploy() {  # <query-api count> <record name>
  ( cd "$CLONE" && PATH="$W:$PATH" scripts/deploy.sh --environment course --git-sha "$SHA" \
      --desired-counts "query-api=$1,query-worker=1,jobs-api=1,evidence-api=1,graph-api=1,explain-api=1" \
      --approval-ref "$AP" --runtime-plan-sha256 "$RP" --record-file "$PRIV/deploy-record-$2.txt" --scan-timeout-seconds 120 ) 2>&1 \
    | tee "$PRIV/deploy-$2.log" | mask | grep -E '^STEP|IMAGE-DIGEST|SCAN-|RESULT|DEPLOYED'
}

say "5/8 deploy (scan gate enforced by deploy.sh)"
deadline 2026-11-30T07:35:00Z "no deploy start after 01:35 CST"
T0=$(date +%s); deploy 1 1c || die "deploy failed (see $PRIV/deploy-1c.log)"
echo "deploy-1c seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"

say "6/8 smoke test (recording on)"
( cd "$CLONE" && SCHOLARCHAIN_SMOKE_API_KEY=$(cat "$K") scripts/smoke-test.sh --target aws --base-url "$URL" \
    --environment course --git-sha "$SHA" --question "How many distinct coauthors does Keke Zhai have?" ) 2>&1 | tee "$PRIV/smoke-1.log" | grep -E '^STEP|RESULT' || echo "!!! smoke test reported a failure (continuing to the recorded queries; see smoke-1.log)"

deadline 2026-11-30T07:55:00Z "no new live queries after 01:55 CST"
say "7/8 recorded live queries, evidence, explain, unsupported claim, latency (G-F6)"
HF=$PRIV/p14-auth-header; ( umask 077; printf 'Authorization: Bearer %s\n' "$(cat "$K")" > "$HF" )   # key never on a command line
q() { curl -sS -X POST "$URL/v1/query" -H 'Content-Type: application/json' -H "Idempotency-Key: demo-$(date +%s)-$RANDOM" -H @"$HF" -d "{\"question\": \"$1\", \"mode\": \"synchronous\"}"; }
g() { curl -sS "$URL$1" -H @"$HF"; }
D=$PRIV/demo; mkdir -p "$D"
q "Who are the direct coauthors of Keke Zhai?" | tee "$D/q1.json" | jq . || true
QID=$(jq -r '.queryId // empty' "$D/q1.json" 2>/dev/null || true)
[ -n "$QID" ] && { g "/v1/queries/$QID/evidence" | tee "$D/q1-evidence.json" | jq . || true; }
EID=$(jq -r '[.. | .evidenceId? // empty] | first // empty' "$D/q1-evidence.json" 2>/dev/null || true)
[ -n "$EID" ] && { g "/v1/evidence/$EID" | tee "$D/q1-evidence-item.json" | jq . || true; }
[ -n "$QID" ] && { g "/v1/explain/$QID" | tee "$D/q1-explain.json" | jq . || true; }
q "How many distinct coauthors does Keke Zhai have?" | tee "$D/q2.json" | jq . || true
q "Which 3 researchers have the most distinct coauthors?" | tee "$D/q3.json" | jq . || true
q "Is Keke Zhai the most cited author in physics?" | tee "$D/q4-unsupported.json" | jq . || true
lat() {  # <label> <n> <parallel>
  seq 1 "$2" | xargs -P "$3" -I{} curl -sS -o /dev/null -w '%{http_code} %{time_total}\n' -X POST "$URL/v1/query" \
      -H 'Content-Type: application/json' -H "Idempotency-Key: $1-{}-$$" -H @"$HF" \
      -d '{"question": "How many distinct coauthors does Keke Zhai have?", "mode": "synchronous"}' \
    | tee "$D/latency-$1.txt" | awk '{n++; s+=$2; if($1!=200) e++} END {printf "%s: n=%d mean=%.3fs non200=%d\n", "'"$1"'", n, s/n, e+0}' | tee -a "$PRIV/timings.txt"
}
lat seq10 10 1 || true
lat par10-1task 10 5 || true

say "8/8 elasticity (G-F7): query-api 1 -> 2 -> 1, only if it can start before 01:45 CST"
if before 2026-11-30T07:45:00Z; then
  T0=$(date +%s); deploy 2 2 && echo "scale-out 1->2 seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"
  aws ecs describe-services --cluster "$(out runtime ecs_cluster_name)" --services "$(tf runtime output -json ecs_service_names | jq -r '."query-api"')" --query 'services[0].[desiredCount,runningCount]' --output text | tee -a "$PRIV/timings.txt" || true
  lat par10-2tasks 10 5 || true
  T0=$(date +%s); deploy 1 3 && echo "scale-in 2->1 seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"
  echo "ELASTICITY: scale-out and scale-in attempted through deploy.sh (see timings and deploy-2/3 logs)" | tee -a "$PRIV/timings.txt"
else
  echo "ELASTICITY NOT DEMONSTRATED: no time before the 02:15 teardown" | tee -a "$PRIV/timings.txt"
fi
aws ce get-cost-and-usage --region us-east-1 --time-period Start=2026-11-01,End=2026-12-01 --granularity MONTHLY \
  --metrics UnblendedCost --query 'ResultsByTime[].Total.UnblendedCost' --output text | tee -a "$PRIV/timings.txt" || true
say "BATCH 11 DONE: see $PRIV/demo and $PRIV/timings.txt. Teardown starts by 02:15 CST."
