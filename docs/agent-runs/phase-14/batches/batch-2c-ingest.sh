#!/usr/local/bin/bash
# Batch 2c (H14-50): Titan-ONLY ingest for live semantic evidence (no runtime deploy tonight). Derived from batch 2b: resume the Titan ingest from the corpus that batch 2 ALREADY built (no rebuild).
# Batch 2 stopped at its 23:00 cutoff before any Titan call, so the saved IDs and the manifest
# (sha256 be02b387…c48d) are unused. G-F3 budget: $3.00 (H14-47). Human-run, terminal B:
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-2c-ingest.sh 2>&1 | tee ~/ScholarChain-private/batch-2c.log
# Deadline (fail closed): ingest start before 23:30 CST; otherwise the deploy cannot happen before
# 00:15 anyway. Writes the batch-2-titan marker only after ingest --verify succeeds.
export CR=~/ScholarChain-private/p14-creds-ingest
source "$(dirname "$0")/common.sh"
unmark batch-2-titan
check_binding
IDS=$PRIV/p14-ingest-ids.txt; [ -f "$IDS" ] || die "no saved ingest IDs: the corpus cannot be reused"
. "$IDS"; cat "$IDS"
M=$(grep -Eo 's3://[^" ]+/manifest\.json' "$PRIV/p14-build-corpus.log" | tail -1 || true)
[ -n "$M" ] || die "manifest URI not found in the build-corpus log"
case "$M" in *"ingest=run-${ingest#run1:}/manifest.json") ;; *) die "manifest $M does not belong to the saved ingest run $ingest" ;; esac
echo "manifest: $M"
deadline 2026-11-30T05:50:00Z "no Titan ingest start after 23:50 CST"
# Hard watchdog: whatever happens, every Titan/ingest process of this batch is killed at 00:08 CST,
# before the 00:15 teardown (H14-50).
( sleep $(( $(epoch 2026-11-30T06:08:00Z) - $(date +%s) )); pkill -f 'scholarchain.rag.cli.RagCorpusMain' && echo "!!! WATCHDOG: ingest killed at 00:08 CST" ) &
WD=$!; trap 'kill $WD 2>/dev/null || true' EXIT

say "1/3 fresh ingest credentials and verify-embedding-manifest"
p14_assume sc-p14-ingest embedding_ingest_role_arn
run_s verify-embedding-manifest --config "$CONF" --profile sc-p14-ingest --manifest "$M" 2>&1 | tee "$PRIV/p14-verify-embedding-manifest.log" | tail -10

say "2/3 ingest (7403 units, Titan, budget \$3.00)"
T0=$(date +%s)
run_r ingest --config "$CONF" --manifest "$M" --attempt-run "$attempt" --provider bedrock --profile sc-p14-ingest --confirm-run "$G" --queue manifest 2>&1 | tee "$PRIV/p14-ingest.log" | grep -v DEBUG | tail -60
echo "ingest seconds: $(( $(date +%s) - T0 ))" | tee -a "$PRIV/timings.txt"

say "3/3 ingest --verify"
run_r ingest --config "$CONF" --manifest "$M" --attempt-run "$attempt" --verify --provider bedrock --profile sc-p14-ingest --confirm-run "$G" --queue manifest 2>&1 | tee "$PRIV/p14-ingest-verify.log" | grep -v DEBUG | tail -40
mark batch-2-titan
say "BATCH 2c DONE: Titan ingest verified"
