#!/usr/local/bin/bash
# Batch 1b (H14-46): standalone activate, ONLY if batch 1 printed "SEMANTIC STOP" (Titan not done by
# 23:05) after a successful load. GraphRunActivation reads only the artifact registry in DynamoDB
# (storage/runtime/GraphRunActivation.scala:102-120): no Neptune connection and no tunnel needed.
# It still waits for a FRESH batch-2 marker, because the runtime refuses to start
# (SEMANTIC_NOT_READY) without the Titan index binding. Deadline 23:18 CST, so that batch 3 (which
# waits until 23:20) can continue.
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-1b-activate.sh 2>&1 | tee ~/ScholarChain-private/batch-1b.log
source "$(dirname "$0")/common.sh"
check_binding
fresh_mark batch-1-load || die "no fresh batch-1 load marker: Neptune was not loaded in this window"
fresh_mark batch-1-neptune && die "batch 1 already activated; nothing to do"
NC=$(out neptune cluster_identifier)
say "wait for a fresh batch-2 marker (Titan verified) until 23:18 CST"
until fresh_mark batch-2-titan || ! before 2026-11-30T05:18:00Z; do sleep 15; done
fresh_mark batch-2-titan || die "Titan not verified by 23:18 CST: no activation, no runtime deploy (semantic stop)"
p14_assume sc-p14-loader loader_role_arn
run_s activate --config "$CONF" --profile sc-p14-loader --graph-run "$G" --confirm-run "$G" --neptune-cluster-id "$NC" 2>&1 | tee "$PRIV/p14-activate.log" | tail -20
mark batch-1-neptune
say "BATCH 1b DONE: graph run activated; batch 3 continues"
