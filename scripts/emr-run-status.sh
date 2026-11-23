#!/usr/bin/env bash
# emr-run-status.sh: read-only status of one EMR cluster and its steps (ScholarChain, Phase 6).
#
# Usage: scripts/emr-run-status.sh --cluster-id j-XXXXXXXXXXXXX
#
# AWS calls (read-only): emr describe-cluster, emr list-steps. Prints the cluster state and its
# state-change reason, each step's state and failure details, and the S3 paths of the EMR step
# logs and the Spark event logs. 12-digit account IDs are redacted from the output and from the
# error messages of every AWS call.
#
# Exit status: 0 printed; 2 usage error; otherwise the aws CLI's non-zero status when an AWS call
# failed (set -e with pipefail).
#
# end of help

set -euo pipefail

readonly REGION="us-east-2"

usage() {
  sed -n '2,/^# end of help$/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'
}
usage_error() {
  echo "usage error: $*" >&2
  usage >&2
  exit 2
}
need_value() {
  if [ "$#" -lt 2 ] || [ -z "$2" ]; then usage_error "$1 needs a value"; fi
}

cluster_id=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --cluster-id) need_value "$@"; cluster_id="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) usage_error "unknown argument: $1" ;;
  esac
done
printf '%s' "$cluster_id" | grep -Eq '^j-[A-Z0-9]{8,20}$' || usage_error "--cluster-id must look like j-XXXXXXXXXXXXX"

# Replaces every run of exactly 12 digits (an AWS account ID) that is not part of a longer digit
# run, so that generated bucket-name suffixes stay readable.
redact() { sed -E -e ':a' -e 's/(^|[^0-9])[0-9]{12}([^0-9]|$)/\1<account-redacted>\2/' -e 'ta'; }
# Runs aws with its standard error passed through redact; the exit status is aws's (pipefail).
aws_r() { { aws "$@" 2>&1 1>&3 3>&- | redact >&2; } 3>&1; }

echo "== Cluster $cluster_id ($REGION) =="
aws_r emr describe-cluster --region "$REGION" --cluster-id "$cluster_id" \
  --query 'Cluster.{Name:Name,State:Status.State,Reason:Status.StateChangeReason.Code,Message:Status.StateChangeReason.Message,Release:ReleaseLabel,Created:Status.Timeline.CreationDateTime,Ended:Status.Timeline.EndDateTime,NormalizedInstanceHours:NormalizedInstanceHours,AutoTerminate:AutoTerminate}' \
  --output table | redact

log_uri=$(aws_r emr describe-cluster --region "$REGION" --cluster-id "$cluster_id" --query 'Cluster.LogUri' --output text)
# EMR stores the log URI as s3n://; the objects are under s3://.
log_uri="s3://${log_uri#*://}"
log_uri="${log_uri%/}/"
bucket=$(printf '%s' "$log_uri" | sed -E 's|^s3://([^/]+)/.*$|\1|')

echo "== Steps =="
aws_r emr list-steps --region "$REGION" --cluster-id "$cluster_id" \
  --query 'Steps[].{Id:Id,Name:Name,State:Status.State,Reason:Status.FailureDetails.Reason,Message:Status.FailureDetails.Message,LogFile:Status.FailureDetails.LogFile,Started:Status.Timeline.StartDateTime,Ended:Status.Timeline.EndDateTime}' \
  --output table | redact

step_ids=$(aws_r emr list-steps --region "$REGION" --cluster-id "$cluster_id" --query 'Steps[].Id' --output text)

echo "== Log paths =="
echo "  cluster logs  ${log_uri}${cluster_id}/" | redact
for step in $step_ids; do
  echo "  step $step    ${log_uri}${cluster_id}/steps/${step}/  (stderr.gz, stdout.gz, controller.gz)" | redact
done
echo "  spark events  s3://${bucket}/spark-events/" | redact
echo "  (logs are pushed to S3 about every 5 minutes and at termination)"
