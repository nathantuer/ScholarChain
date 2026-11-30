#!/usr/local/bin/bash
# Batch 12 (H14-59): G-F8 teardown with the SAVED destroy plans that cleanup.sh's list run produced
# at 01:49-01:50 CST (folder phase-14-cleanup-20261130T074649Z). The list run stopped only at
# `foundation`, whose plan has no "Plan:" line (an outputs-only leftover state: nothing to destroy).
# cleanup.sh's delete run needs a complete manifest, so the human applies the five real destroy plans
# directly, each one gated (delete-only, exact count, us-east-2, account-consistent ARNs, checksum
# re-checked just before the apply), in cleanup.sh's destroy order. Stops at the first failure.
# Retained (G-F8): base (VPC, internet gateway, the e301 EMR run bucket); emr-run and foundation have
# nothing to destroy; loader-host was already destroyed (batch 1).
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-12-destroy.sh 2>&1 | tee ~/ScholarChain-private/batch-12.log
export P14_TEARDOWN=1
source "$(dirname "$0")/common.sh"
CP=$PRIV/plans/phase-14-cleanup-20261130T074649Z
[ -d "$CP" ] || die "cleanup plans folder missing"
for spec in runtime:21 neptune:8 identity:19 data:16 network:60; do
  r=${spec%%:*}; n=${spec##*:}; pf=$CP/cleanup-$r.tfplan
  [ -f "$pf" ] || die "$r: saved destroy plan missing"
  say "destroy $r (expect exactly $n deletes)"
  load_plan "$r" "$pf"
  bind_plan "$pf" no
  conform "$r" '[a-z0-9_]+:delete' "$n" "$n"
  apply_saved "$r" "$pf"
done
say "BATCH 12 DONE: runtime, neptune, identity, data and network destroyed. Next: batch-6-after.sh (inventory after)."
