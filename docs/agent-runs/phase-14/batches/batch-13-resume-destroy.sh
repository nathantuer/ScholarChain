#!/usr/local/bin/bash
# Batch 13 (H14-60): resume the G-F8 teardown after batch 12 stopped on ExpiredToken while waiting
# for the Neptune instance deletion. Runtime is already destroyed (21) and is NOT touched again.
# Remaining approved scope, in cleanup.sh's order: neptune (fresh destroy plan, because its state
# changed during the interrupted run), then identity, data and network (their saved plans are used
# if Terraform still accepts them; otherwise a fresh destroy plan is made, gated the same way).
# Every apply is gated: delete-only, at most the originally approved count, us-east-2,
# account-consistent ARNs, checksum re-checked just before the apply. Retained: base.
# Run ONLY after `aws login` succeeded:
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-13-resume-destroy.sh 2>&1 | tee ~/ScholarChain-private/batch-13.log
export P14_TEARDOWN=1
source "$(dirname "$0")/common.sh"
CP=$PRIV/plans/phase-14-cleanup-20261130T074649Z
TV=$PRIV/phase14-teardown.tfvars
[ -f "$TV" ] || die "merged teardown var file missing: $TV"

say "0/4 Neptune status (read-only)"
aws neptune describe-db-clusters --query 'DBClusters[?starts_with(DBClusterIdentifier, `scholarchain`)].[DBClusterIdentifier,Status]' --output text || true
aws neptune describe-db-instances --query 'DBInstances[?starts_with(DBInstanceIdentifier, `scholarchain`)].[DBInstanceIdentifier,DBInstanceStatus]' --output text || true

fresh_destroy() {  # <root> <max deletes>: new destroy plan from the current state, gated, applied
  local r=$1 max=$2 pf="$CP/resume-$1-$(date +%H%M%S).tfplan" n
  tf "$r" plan -destroy -input=false -var-file="$TV" -out="$pf" > "$pf.log" 2>&1 || die "$r: fresh destroy plan failed (see $pf.log)"
  load_plan "$r" "$pf"
  n=$(jqp '[.resource_changes[] | select(.change.actions != ["no-op"] and .change.actions != ["read"])] | length')
  if [ "$n" = 0 ]; then echo "    $r: nothing left to destroy"; return 0; fi
  bind_plan "$pf" no
  conform "$r" '[a-z0-9_]+:delete' 1 "$max"
  apply_saved "$r" "$pf"
}
saved_or_fresh() {  # <root> <exact count of the saved plan>
  local r=$1 n=$2 pf="$CP/cleanup-$1.tfplan"
  load_plan "$r" "$pf"
  bind_plan "$pf" no
  conform "$r" '[a-z0-9_]+:delete' "$n" "$n"
  if apply_saved "$r" "$pf"; then return 0; fi
  echo "    $r: saved plan not applied (stale or failed); making a fresh destroy plan"
  fresh_destroy "$r" "$n"
}

say "1/4 neptune (fresh plan; up to 8 deletes)"
fresh_destroy neptune 8
say "2/4 identity"; set +e; saved_or_fresh identity 19; rc=$?; set -e; [ "$rc" = 0 ] || die "identity destroy failed"
say "3/4 data";     set +e; saved_or_fresh data 16;     rc=$?; set -e; [ "$rc" = 0 ] || die "data destroy failed"
say "4/4 network";  set +e; saved_or_fresh network 60;  rc=$?; set -e; [ "$rc" = 0 ] || die "network destroy failed"
say "BATCH 13 DONE: neptune, identity, data, network destroyed. Next: batch-6-after.sh (inventory after, local cleanup)."
