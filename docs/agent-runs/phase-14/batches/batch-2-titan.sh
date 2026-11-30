#!/usr/local/bin/bash
# Batch 2 (H14-44/H14-45): Titan corpus and ingest (G-F3, H14-37(3), cap $0.50). Human-run in
# terminal B, in parallel with batch 1:
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-2-titan.sh 2>&1 | tee ~/ScholarChain-private/batch-2.log
# One pause: the cost check after build-corpus (a budget decision). Type GO to continue.
# Deadline (fail closed): no Titan call after 23:00 CST, so the ingest can finish by the 23:05 stop.
export CR=~/ScholarChain-private/p14-creds-ingest
source "$(dirname "$0")/common.sh"
unmark batch-2-titan
check_binding
SR=$(out data store_root); GRT=$(out data graph_root)
IDS=$PRIV/p14-ingest-ids.txt
if [ -f "$IDS" ]; then . "$IDS"; else
  corpus=run1:$(uuidgen | tr A-Z a-z); ingest=run1:$(uuidgen | tr A-Z a-z); attempt=run1:$(uuidgen | tr A-Z a-z)
  printf 'corpus=%s\ningest=%s\nattempt=%s\n' "$corpus" "$ingest" "$attempt" > "$IDS"
fi
cat "$IDS"

say "1/4 fresh ingest credentials"
p14_assume sc-p14-ingest embedding_ingest_role_arn

say "2/4 build-corpus (no Titan call)"
run_r build-corpus --config "$CONF" --graph-root "$GRT" --graph-run "$G" --run-id "$corpus" --ingest-run "$ingest" \
  --store-root "$SR" --profile sc-p14-ingest --confirm-run "$G" 2>&1 | tee "$PRIV/p14-build-corpus.log" | tail -40
M=$(grep -Eo 's3://[^" ]+/manifest\.json' "$PRIV/p14-build-corpus.log" | tail -1 || true)
[ -n "$M" ] || M="$SR/semantic-context/type=embedding-manifest/graph-run=run-${G#run1:}/ingest=run-${ingest#run1:}/manifest.json"
echo "manifest: $M"

say "COST CHECK (G-F3): GO only if units <= 10000 and estimated input tokens <= 20M (about \$0.40 at \$0.02/M [U])"
grep -Ei 'unit|token|record|count|cost' "$PRIV/p14-build-corpus.log" | tail -25 || true
read -r -p "Type GO to embed with Titan, anything else to stop: " ans </dev/tty
[ "$ans" = GO ] || die "stopped at the cost check (no Titan calls made)"
deadline 2026-11-30T05:00:00Z "no Titan ingest start after 23:00 CST"

say "3/4 verify-embedding-manifest and ingest"
run_s verify-embedding-manifest --config "$CONF" --profile sc-p14-ingest --manifest "$M" 2>&1 | tail -10
run_r ingest --config "$CONF" --manifest "$M" --attempt-run "$attempt" --provider bedrock --profile sc-p14-ingest --confirm-run "$G" --queue manifest 2>&1 | tee "$PRIV/p14-ingest.log" | tail -60

say "4/4 ingest --verify"
run_r ingest --config "$CONF" --manifest "$M" --attempt-run "$attempt" --verify --provider bedrock --profile sc-p14-ingest --confirm-run "$G" --queue manifest 2>&1 | tee "$PRIV/p14-ingest-verify.log" | tail -40
mark batch-2-titan
say "BATCH 2 DONE: Titan ingest verified (smoke queries in $PRIV/p14-ingest.log)"
