#!/usr/local/bin/bash
# Batch 5 (H14-49): TEARDOWN preparation at 00:15 CST (G-F8). Human-run, terminal A, once batch 4
# has ended (or been stopped):
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-5-teardown.sh 2>&1 | tee ~/ScholarChain-private/batch-5.log
# It does, in order:
#   1. stop any live load: kill a still-running ingest or CLI java process of this window;
#   2. sanitised copies of every private log (temporary key IDs, session tokens, signatures and the
#      API key redacted); re-scan; the raw logs are NOT archived;
#   3. archive-evidence.sh: only the redacted plan records and checksums, the package manifest, the
#      deploy records, timings, demo JSON and sanitised logs;
#   4. inventory before (read-only);
#   5. the ECR image of commit B deleted (the runtime destroy refuses a non-empty repository);
#   6. cleanup.sh LIST run in a new plans folder, with a merged private var file; then an automatic
#      check that every listed plan only deletes, and that base is NOT included (retained: the e301
#      EMR run bucket is the graph evidence).
# It then STOPS and prints the one interactive command for the delete run (cleanup.sh needs a
# terminal and the checksum). Retention (G-F8 proposal): keep `base` (bucket and VPC); destroy
# runtime, neptune, identity, data, network and foundation (foundation is outputs only).
# Self-contained on purpose: it does NOT source common.sh, whose 00:15 start deadline would stop it.
set -euo pipefail
[ "${BASH_VERSINFO[0]}" -ge 4 ] || { echo "needs bash 4+" >&2; exit 1; }
export AWS_REGION=us-east-2 AWS_PAGER=""
CLONE=~/sc-b-a51883b; REPO=~/ScholarChain; PRIV=~/ScholarChain-private; P=$PRIV/plans/phase-14; SHA=a51883b2acb37ae7a82009784fcd64ba13aee22d
say() { printf '\n=== [%s] %s\n' "$(date '+%H:%M:%S')" "$*"; }
die() { printf '\n!!! [%s] STOP: %b\n' "$(date '+%H:%M:%S')" "$*" >&2; exit 1; }
mask() { sed -E 's/[0-9]{12}/<acct>/g'; }
tfo() { terraform -chdir="$REPO/infra/terraform/$1" output -raw "$2" 2>/dev/null || true; }
STAMP=$(date -u +%Y%m%dT%H%M%SZ)

say "0/6 read-only ECS diagnostics (why running=0; H14-58)"
DG=$PRIV/ecs-diagnostics-$STAMP.txt
{
  CL=scholarchain-course
  for s in query-api graph-api; do
    echo "## events $s"; aws ecs describe-services --cluster $CL --services "$CL-$s" --query 'services[0].events[0:6].[createdAt,message]' --output text 2>&1
  done
  echo "## stopped tasks (newest 6)"
  TS=$(aws ecs list-tasks --cluster $CL --desired-status STOPPED --query 'taskArns[0:6]' --output text 2>/dev/null || true)
  [ -n "$TS" ] && [ "$TS" != None ] && aws ecs describe-tasks --cluster $CL --tasks $TS --query 'tasks[].[group,lastStatus,stopCode,stoppedReason,containers[0].exitCode,containers[0].reason]' --output text 2>&1
  for s in query-api graph-api; do
    LG=$(terraform -chdir="$REPO/infra/terraform/runtime" output -json service_log_group_names 2>/dev/null | jq -r --arg s "$s" '.[$s] // empty')
    echo "## log tail $s ($LG)"; [ -n "$LG" ] && aws logs tail "$LG" --since 45m --format short 2>&1 | grep -viE 'token|authorization|bearer|ASIA' | tail -25
  done
} 2>&1 | mask | tee "$DG" | cut -c1-260 || true   # diagnostics never block the teardown
echo "diagnostics saved: $DG"

say "1/6 stop live CLI processes of this window"
pkill -f 'scholarchain.rag.cli.RagCorpusMain' 2>/dev/null && echo "stopped a RagCorpusMain process" || echo "no RagCorpusMain running"
pkill -f 'scholarchain.storage.cli.StorageLoadMain' 2>/dev/null && echo "stopped a StorageLoadMain process" || echo "no StorageLoadMain running"
pkill -f 'AWS-StartPortForwardingSessionToRemoteHost' 2>/dev/null && echo "stopped a tunnel" || echo "no tunnel"
sudo sed -i '' '/# sc-p14-tunnel$/d' /etc/hosts; grep -c 'sc-p14-tunnel' /etc/hosts || true

say "2/6 sanitised log copies"
SAN=$PRIV/sanitized-$STAMP; ( umask 077; mkdir -p "$SAN" )
K=$(cat "$PRIV/p14-api-key" 2>/dev/null || true)
for f in "$PRIV"/*.log; do
  b=$(basename "$f" .log)
  grep -v 'DEBUG' "$f" | grep -viE '^(x-amz-security-token|authorization)[:=]' \
  | sed -E -e 's/ASIA[0-9A-Z]{16}/ASIA<redacted>/g' -e 's/AKIA[0-9A-Z]{16}/AKIA<redacted>/g' \
      -e 's/([Xx]-[Aa]mz-[Ss]ecurity-[Tt]oken[:=] ?)[^ ",&]+/\1<redacted>/g' \
      -e 's/(Credential=)[^ ,"]+/\1<redacted>/g' -e 's/(Signature=)[0-9a-f]+/\1<redacted>/g' \
      -e 's/(Authorization: )[^"]+/\1<redacted>/g' -e 's/[0-9]{12}/<acct>/g' \
  > "$SAN/$b.sanitized.txt"
  [ -n "$K" ] && sed -i '' "s/$K/<api-key-redacted>/g" "$SAN/$b.sanitized.txt"
done
left=$( { grep -ElE 'ASIA[0-9A-Z]{16}|AKIA[0-9A-Z]{16}|Signature=[0-9a-f]{16,}|Bearer [0-9a-f]{20,}' "$SAN"/*; grep -EliE 'security-token[:=] ?[A-Za-z0-9/+=]{20,}|IQoJb3JpZ2lu' "$SAN"/*; } | sort -u || true)
# H14-58: a sanitisation problem must never block the cleanup. Any copy that still matches is
# DELETED from the sanitised set (never archived) and reported; the teardown continues.
if [ -n "$K" ]; then left="$left"$'\n'"$(grep -lF "$K" "$SAN"/* 2>/dev/null || true)"; fi
for x in $(printf '%s\n' "$left" | grep . | sort -u); do echo "!!! credential pattern remains in $(basename "$x"): removed from the archive set"; rm -f "$x"; done
echo "sanitised $(ls "$SAN" | wc -l | tr -d ' ') logs into $SAN; residual-credential copies removed"

say "3/6 archive evidence (redacted; uploads nothing)"
args=(--dest-root "$PRIV/evidence" --label p14-window --plans-dir "$P")
PK=$(ls -d "$CLONE"/target/package-evidence/${SHA}-* 2>/dev/null | head -1 || true); [ -n "$PK" ] && args+=(--package-dir "$PK")
for r in "$PRIV"/deploy-record-*.txt; do [ -f "$r" ] && args+=(--deploy-record "$r"); done
[ -f "$PRIV/timings.txt" ] && args+=(--metrics-file "$PRIV/timings.txt")
for j in "$PRIV"/demo/*.json "$PRIV"/demo/*.txt; do [ -f "$j" ] && args+=(--run-record "$j"); done
for s in "$SAN"/*.txt; do args+=(--run-record "$s"); done
mkdir -p "$PRIV/evidence"
( cd "$REPO" && scripts/archive-evidence.sh "${args[@]}" ) 2>&1 | mask | tail -15 || echo "!!! archive-evidence failed: evidence stays in $PRIV (report it; teardown continues)"

say "4/6 inventory before"
inv() {
  aws resourcegroupstaggingapi get-resources --tag-filters Key=project,Values=scholarchain --query 'ResourceTagMappingList[].ResourceARN' --output text | tr '\t' '\n' | awk -F: '{split($6,a,"/"); print $3":"a[1]}' | sort | uniq -c
  echo "-- neptune";   aws neptune describe-db-clusters --query 'DBClusters[].[DBClusterIdentifier,Status]' --output text
  echo "-- endpoints"; aws ec2 describe-vpc-endpoints --filters Name=vpc-endpoint-type,Values=Interface --query 'length(VpcEndpoints)'
  echo "-- instances"; aws ec2 describe-instances --filters Name=instance-state-name,Values=pending,running,stopping,stopped --query 'Reservations[].Instances[].[InstanceId,State.Name]' --output text
  echo "-- ecs";       aws ecs list-clusters --query 'length(clusterArns)'
  echo "-- tables";    aws dynamodb list-tables --query 'length(TableNames[?contains(@, `scholarchain`)])'
  echo "-- nat/lb";    aws ec2 describe-nat-gateways --filter Name=state,Values=pending,available --query 'length(NatGateways)'; aws elbv2 describe-load-balancers --query 'length(LoadBalancers)'
}
inv 2>&1 | mask | tee "$PRIV/inventory-before-$STAMP.txt"

say "5/6 delete the commit B image from ECR (runtime destroy needs an empty repository)"
REPO_NAME=$(tfo runtime ecr_repository_name)
if [ -n "$REPO_NAME" ]; then
  aws ecr list-images --repository-name "$REPO_NAME" --query 'imageIds[].imageTag' --output text | tee "$PRIV/ecr-images-$STAMP.txt"
  ids=$(aws ecr list-images --repository-name "$REPO_NAME" --query 'imageIds' --output json)
  [ "$(jq length <<<"$ids")" = 0 ] || aws ecr batch-delete-image --repository-name "$REPO_NAME" --image-ids "$ids" --query 'length(imageIds)' --output text
else echo "no runtime ECR repository in state"; fi

say "6/6 cleanup.sh LIST run (deletes nothing) and automatic plan check"
TV=$PRIV/phase14-teardown.tfvars
# H14-58: merge without duplicate keys, later files win (course < trusted-principal < phase14-f <
# image_tag); a top-level assignment of a key that a later file sets is skipped with its whole
# (possibly multi-line) value. The file is private (0600) and never printed.
merge_tfvars() {  # files in precedence order, lowest first
  local i n=$# later out=""
  for ((i=1; i<=n; i++)); do
    later=$(for f in "${@:i+1}"; do grep -Eo '^[[:space:]]*[A-Za-z_][A-Za-z0-9_]*[[:space:]]*=' "$f" | tr -d ' =\t'; done | sort -u | tr '\n' ' ')
    awk -v skip=" $later " '
      function depth(s,   t){ t=s; gsub(/"([^"\\]|\\.)*"/,"",t); return gsub(/[\[{(]/,"",t) - gsub(/[\]})]/,"",t) }
      BEGIN{ d=0; dropping=0 }
      { if (d==0 && match($0,/^[[:space:]]*[A-Za-z_][A-Za-z0-9_]*[[:space:]]*=/)) {
          k=substr($0,RSTART,RLENGTH); gsub(/[ \t=]/,"",k); dropping=(index(skip," " k " ")>0) }
        d+=depth($0); if (!dropping) print; if (d==0) dropping=0 }' "${!i}"
    echo
  done
}
printf 'image_tag = "%s"\n' "$SHA" > "$PRIV/.p14-image-tag.tfvars"
( umask 077; merge_tfvars ~/.scholarchain/course.tfvars ~/.scholarchain/trusted-principal.tfvars "$PRIV/phase14-f.tfvars" "$PRIV/.p14-image-tag.tfvars" > "$TV" )
dups=$(grep -Eo '^[[:space:]]*[A-Za-z_][A-Za-z0-9_]*[[:space:]]*=' "$TV" | tr -d ' =\t' | sort | uniq -d)
[ -z "$dups" ] || die "duplicate keys remain in the merged teardown var file: $dups"
CP=$PRIV/plans/phase-14-cleanup-$STAMP; mkdir -p "$CP"
( cd "$REPO" && scripts/cleanup.sh --i-am-the-human --environment course --plans-dir "$CP" --var-file "$TV" ) 2>&1 | tee "$CP/list-run.log" | mask | grep -E '^STEP|PLAN-COUNTS|CLEANUP-PLAN-SHA256|PRESERVE|SKIP|BLOCK|FAIL' || die "cleanup list run failed (see $CP/list-run.log)"
[ -f "$CP/cleanup-manifest.txt" ] || die "no cleanup manifest"
grep -q 'cleanup-base' "$CP/cleanup-manifest.txt" && die "base is in the destroy list: it must be retained"
for pf in "$CP"/cleanup-*.tfplan; do
  r=$(basename "$pf" .tfplan); r=${r#cleanup-}
  bad=$(terraform -chdir="$REPO/infra/terraform/$r" show -json "$pf" | jq -r '.resource_changes[] | select(.change.actions != ["delete"] and .change.actions != ["no-op"] and .change.actions != ["read"]) | "\(.address) \(.change.actions|join("+"))"')
  n=$(terraform -chdir="$REPO/infra/terraform/$r" show -json "$pf" | jq '[.resource_changes[] | select(.change.actions==["delete"])] | length')
  [ -z "$bad" ] || die "$r destroy plan has non-delete actions: $bad"
  echo "    $r: $n deletes, nothing else"
done
CS=$(grep -Eo 'CLEANUP-PLAN-SHA256[=: ]+[0-9a-f]{64}' "$CP/list-run.log" | grep -Eo '[0-9a-f]{64}' | tail -1)
say "LIST DONE. Review above, then run the DELETE yourself in an interactive terminal (no tee, no pipe):"
echo "  cd ~/ScholarChain && scripts/cleanup.sh --i-am-the-human --environment course --plans-dir $CP --confirm-plan-checksum $CS"
echo "Then: /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-6-after.sh"
