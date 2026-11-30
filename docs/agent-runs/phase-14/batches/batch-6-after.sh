#!/usr/local/bin/bash
# Batch 6 (H14-49): after the cleanup.sh DELETE run. Read-only verification, then local secret
# hygiene. Human-run:
#   /usr/local/bin/bash ~/ScholarChain/docs/agent-runs/phase-14/batches/batch-6-after.sh 2>&1 | tee ~/ScholarChain-private/batch-6.log
set -euo pipefail
export AWS_REGION=us-east-2 AWS_PAGER=""
PRIV=~/ScholarChain-private; STAMP=$(date -u +%Y%m%dT%H%M%SZ)
mask() { sed -E 's/[0-9]{12}/<acct>/g'; }
echo "=== inventory after ($(date '+%H:%M:%S'))"
{
  aws resourcegroupstaggingapi get-resources --tag-filters Key=project,Values=scholarchain --query 'ResourceTagMappingList[].ResourceARN' --output text | tr '\t' '\n' | awk -F: '{split($6,a,"/"); print $3":"a[1]}' | sort | uniq -c
  echo "-- neptune (expect none or deleting)"; aws neptune describe-db-clusters --query 'DBClusters[].[DBClusterIdentifier,Status]' --output text
  echo "-- interface endpoints (expect 0)";   aws ec2 describe-vpc-endpoints --filters Name=vpc-endpoint-type,Values=Interface Name=vpc-endpoint-state,Values=pendingAcceptance,pending,available --query 'length(VpcEndpoints)'
  echo "-- instances (expect none)";          aws ec2 describe-instances --filters Name=instance-state-name,Values=pending,running,stopping,stopped --query 'Reservations[].Instances[].[InstanceId,State.Name]' --output text
  echo "-- ecs clusters (expect 0 ACTIVE)";   aws ecs list-clusters --query 'length(clusterArns)'
  echo "-- tables (expect 0)";                aws dynamodb list-tables --query 'length(TableNames[?contains(@, `scholarchain`)])'
  echo "-- vector buckets (expect 0)";        aws s3vectors list-vector-buckets --query 'length(vectorBuckets)' 2>/dev/null || echo "[U] s3vectors list failed"
  echo "-- http apis (expect 0)";             aws apigatewayv2 get-apis --query 'length(Items[?contains(Name, `scholarchain`)])'
  echo "-- nat/lb (expect 0 0)";              aws ec2 describe-nat-gateways --filter Name=state,Values=pending,available --query 'length(NatGateways)'; aws elbv2 describe-load-balancers --query 'length(LoadBalancers)'
  echo "-- loader host tag (expect none)";    aws ec2 describe-instances --filters Name=tag:stack,Values=loader-host Name=instance-state-name,Values=pending,running,stopping,stopped --query 'Reservations[].Instances[].InstanceId' --output text
  echo "-- active task-definition revisions (kept by design, O13-4; free)"; aws ecs list-task-definitions --status ACTIVE --family-prefix scholarchain --query 'length(taskDefinitionArns)'
} 2>&1 | mask | tee "$PRIV/inventory-after-$STAMP.txt"
echo "=== Cost Explorer, month to date (unblended; lags hours)"
aws ce get-cost-and-usage --region us-east-1 --time-period Start=2026-11-01,End=2026-12-01 --granularity MONTHLY --metrics UnblendedCost --query 'ResultsByTime[].Total.UnblendedCost' --output text | tee -a "$PRIV/inventory-after-$STAMP.txt"
echo "=== local secret hygiene"
rm -f "$PRIV/p14-creds" "$PRIV/p14-creds-ingest" "$PRIV/p14-auth-header" && echo "temporary credential files and header file deleted"
sudo sed -i '' '/# sc-p14-tunnel$/d' /etc/hosts; echo "hosts lines left: $(grep -c 'sc-p14-tunnel' /etc/hosts || true)"
echo "The API key file $PRIV/p14-api-key stays until you confirm the secret was deleted (identity destroy); then: rm -f $PRIV/p14-api-key"
echo "Raw DEBUG logs containing expired session tokens stay mode 0600 in $PRIV; delete them after the sanitised archive is confirmed: rm -f $PRIV/p14-*.log"
