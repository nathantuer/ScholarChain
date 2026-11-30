#!/usr/local/bin/bash
# Batch 1 (H14-44/H14-45): loader host -> SSM tunnel -> ListLoaderJobs probe -> load-neptune ->
# status -> (wait for batch 2) activate -> tunnel closed, hosts line removed -> loader-host destroy.
# Human-run, terminal A:
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-1-neptune.sh 2>&1 | tee ~/ScholarChain-private/batch-1.log
# sudo asks once for the /etc/hosts line. Deadlines (fail closed): loader-host apply before 22:50
# CST (F-S4); activate only if batch 2 finished by 23:05 CST (semantic stop). The loader host is
# destroyed in every case once it exists.
source "$(dirname "$0")/common.sh"
unmark batch-1-load; unmark batch-1-neptune; rm -f "$PRIV/p14-activate.log"
check_binding
NE=$(out neptune cluster_endpoint); NC=$(out neptune cluster_identifier); BL=$(out neptune bulk_loader_role_arn)
[[ "$NE" =~ ^[a-z0-9-]+\.cluster-[a-z0-9]+\.us-east-2\.neptune\.amazonaws\.com$ ]] || die "unexpected Neptune endpoint"
B=$(out data graph_root | sed -E 's#^s3a://([^/]+)/.*#\1#')
MN=$(aws s3 ls "s3://$B/output/graph/graph/load-manifests/type=neptune/" --recursive | awk '{print $4}' | grep -E 'load-manifest\.json$' | sed "s#^#s3://$B/#")
[ "$(printf '%s\n' "$MN" | grep -c .)" = 1 ] || die "expected exactly one Neptune load manifest"

say "1/7 loader-host plan and gate"
deadline 2026-11-30T04:50:00Z "F-S4: no loader host after 22:50 CST"
tf loader-host init -input=false >/dev/null
tf loader-host plan -input=false -var "stop_by_utc=$STOP_BY" -var "neptune_cluster_endpoint=$NE" -out "$P/loader-host.tfplan" >"$P/plan-loader-host.log" 2>&1 || die "loader-host plan failed (see $P/plan-loader-host.log)"
load_plan loader-host "$P/loader-host.tfplan"
bind_plan "$P/loader-host.tfplan" no
conform loader-host 'aws_instance:create|aws_iam_role:create|aws_iam_instance_profile:create|aws_iam_role_policy_attachment:create' 3 5
check_loader_host_create
apply_saved loader-host "$P/loader-host.tfplan"
ID=$(out loader-host instance_id)

destroy_loader_host() {
  say "7/7 loader-host destroy"
  tf loader-host plan -destroy -input=false -var "stop_by_utc=$STOP_BY" -var "neptune_cluster_endpoint=$NE" -out "$P/loader-host-destroy.tfplan" >"$P/plan-loader-host-destroy.log" 2>&1 || die "loader-host destroy plan failed: run it by hand (README 14.5)"
  load_plan loader-host "$P/loader-host-destroy.tfplan"
  bind_plan "$P/loader-host-destroy.tfplan" no
  conform loader-host 'aws_instance:delete|aws_iam_role:delete|aws_iam_instance_profile:delete|aws_iam_role_policy_attachment:delete' 3 5
  apply_saved loader-host "$P/loader-host-destroy.tfplan"
}
TUN=""
cleanup_tunnel() { [ -n "$TUN" ] && kill "$TUN" 2>/dev/null || true; sudo sed -i '' '/# sc-p14-tunnel$/d' /etc/hosts || true; echo "tunnel closed, hosts line removed"; }
on_exit() { rc=$?; cleanup_tunnel; if [ "$rc" != 0 ]; then echo "!!! batch 1 failed (rc=$rc): destroying the loader host"; ( destroy_loader_host ) || echo "!!! loader-host destroy FAILED: do it by hand"; fi; }
trap on_exit EXIT

say "2/7 wait for SSM Online ($ID)"
s=""; for i in $(seq 1 40); do s=$(aws ssm describe-instance-information --filters "Key=InstanceIds,Values=$ID" --query 'InstanceInformationList[0].PingStatus' --output text 2>/dev/null || true); [ "$s" = Online ] && break; sleep 10; done
[ "$s" = Online ] || die "loader host not Online after 400 s"

open_tunnel() {
  aws ssm start-session --target "$ID" --document-name AWS-StartPortForwardingSessionToRemoteHost \
    --parameters "host=$NE,portNumber=8182,localPortNumber=8182" >"$PRIV/tunnel.log" 2>&1 &
  TUN=$!
  for i in $(seq 1 30); do grep -q 'Waiting for connections' "$PRIV/tunnel.log" && return 0; sleep 2; done
  die "tunnel did not open: $(tail -3 "$PRIV/tunnel.log")"
}
say "3/7 tunnel and hosts line"
open_tunnel
grep -q "$NE" /etc/hosts || echo "127.0.0.1   $NE   # sc-p14-tunnel" | sudo tee -a /etc/hosts >/dev/null
dscacheutil -flushcache 2>/dev/null || true

say "4/7 fresh loader credentials and ListLoaderJobs probe (TLS verification on)"
p14_assume sc-p14-loader loader_role_arn
AWS_SHARED_CREDENTIALS_FILE="$CR" AWS_CONFIG_FILE=/dev/null aws neptunedata list-loader-jobs \
  --endpoint-url "https://$NE:8182" --profile sc-p14-loader || die "probe failed (F-S4)"

say "5/7 load-neptune ($MN)"
deadline 2026-11-30T05:05:00Z "no Neptune load after 23:05 CST"
export SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT="$NE" SCHOLARCHAIN_STORE_NEPTUNE_LOADER_ROLE_ARN="$BL"
run_s load-neptune --config "$CONF" --profile sc-p14-loader --manifest "$MN" --confirm-run "$G" --neptune-cluster-id "$NC" 2>&1 | tee "$PRIV/p14-load-neptune.log" | tail -30
run_s status --config "$CONF" --profile sc-p14-loader --store neptune --neptune-cluster-id "$NC" --graph-run "$G" 2>&1 | tee "$PRIV/p14-status-neptune.log" | tail -20
mark batch-1-load

say "6/7 wait for a FRESH batch-2 marker (Titan verified) until 23:05 CST, then activate with the tunnel open"
until fresh_mark batch-2-titan || ! before 2026-11-30T05:05:00Z; do sleep 20; done
if fresh_mark batch-2-titan; then
  if ! kill -0 "$TUN" 2>/dev/null || ! nc -z 127.0.0.1 8182 2>/dev/null; then echo "reopening tunnel (SSM idle timeout)"; kill "$TUN" 2>/dev/null || true; open_tunnel; fi
  p14_assume sc-p14-loader loader_role_arn
  run_s activate --config "$CONF" --profile sc-p14-loader --graph-run "$G" --confirm-run "$G" --neptune-cluster-id "$NC" 2>&1 | tee "$PRIV/p14-activate.log" | tail -20
  mark batch-1-neptune
else
  echo "!!! SEMANTIC STOP: Titan not verified by 23:05 CST; NOT activating; batch 3 will stop (no marker written)"
fi

cleanup_tunnel; TUN=""
trap - EXIT
destroy_loader_host
fresh_mark batch-1-neptune && say "BATCH 1 DONE: Neptune loaded, graph run activated, loader host destroyed" || die "batch 1 ended without activation (loader host destroyed)"
