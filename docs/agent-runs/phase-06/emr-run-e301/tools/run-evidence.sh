#!/bin/bash
# Output is redacted by this script itself: the scratchpad, home and backup paths, the bucket name
# and any ARN account field are replaced (review R-EMR-2 NIT-2). Archived as ../evidence-e301.txt.
# Reproduces every claim of emr-run-report-e301.md that is not in the other archived files.
# Usage: run-evidence.sh <local run-5 root> <fetched e301 dir> <python with pyarrow>=21>  (read-only; AWS calls are read-only)
L=$1; E=$2; PY=$3; T=$(cd "$(dirname "$0")" && pwd)
GL=run-5a1e3c00-0000-4000-8000-0000000000fb; GE=run-5a1e3c00-0000-4000-8000-00000000e301
CID=j-011248517OLQC0EIEAW0; SG="sg-0fa3a62e8634e1664 sg-0bd7769550843bc7d"
s() { echo; echo "### $*"; }
main() {
s "1. work summaries, field-level (work_diff.py)"; "$PY" -I "$T/work_diff.py" "$L" $GL "$E/graph-root" $GE; echo "exit=$?"
s "2. load and run manifests after root/run normalization (json_diff.py)"; python3 -I "$T/json_diff.py" "$L" "$E/graph-root"; echo "exit=$?"
s "3. unresolved mentions decompressed and counters (unresolved_cmp.py)"; python3 -I "$T/unresolved_cmp.py" "$L/graph/run=$GL" "${GL#run-}" "$E/graph-root/graph/run=$GE" "${GE#run-}"; echo "exit=$?"
s "4. marker re-verification (marker_check.py)"; python3 -I "$T/marker_check.py" "$E/graph-root" $GE; echo "exit=$?"
s "5. event log (eventlog.py)"; ls -l "$E"/spark-events/*/ | awk 'NR>1{print $5, $9}'; python3 -I "$T/eventlog.py" "$E"/spark-events/eventlog_v2_application_1795393248988_0001; echo "exit=$?"
s "6. step logs"; S="$E/emr-logs/$CID/steps/s-05806261J3BB0A4B9UNV"
gzip -dc "$S/controller.gz" | grep -E 'exit code|Step succeeded'
echo "stderr ERROR lines: $(gzip -dc "$S/stderr.gz" | grep -c ' ERROR ')"
echo "stderr lost-executor/FetchFailed/OutOfMemory lines: $(gzip -dc "$S/stderr.gz" | grep -ciE 'lost executor|FetchFailed|outofmemory')"
echo "max 'Broadcasting large task binary' size: $(gzip -dc "$S/stderr.gz" | grep -o 'task binary with size [0-9.]* KiB' | awk '{print $5}' | sort -n | tail -1) KiB"
echo "stderr WARN tally:"; gzip -dc "$S/stderr.gz" | grep ' WARN ' | sed -E 's/^[0-9\/: ]+WARN //; s/size [0-9.]+ KiB/size <n> KiB/' | cut -c1-90 | sort | uniq -c
gzip -dc "$S/stdout.gz" | sed -E 's#s3a://[^ ]+/output#s3a://<bucket>/output#'
s "7. cluster and step (read-only AWS)"
aws emr describe-cluster --region us-east-2 --cluster-id $CID --query 'Cluster.{Name:Name,State:Status.State,Reason:Status.StateChangeReason.Code,Created:Status.Timeline.CreationDateTime,Ready:Status.Timeline.ReadyDateTime,Ended:Status.Timeline.EndDateTime,Release:ReleaseLabel}' --output json
aws emr list-steps --region us-east-2 --cluster-id $CID --query 'Steps[].{Id:Id,State:Status.State,Start:Status.Timeline.StartDateTime,End:Status.Timeline.EndDateTime}' --output json
s "8. security groups after the run (read-only AWS)"
aws ec2 describe-security-groups --region us-east-2 --group-ids $SG --query 'SecurityGroups[].{G:GroupId,In:IpPermissions[].{P:IpProtocol,F:FromPort,T:ToPort,Cidr:IpRanges[].CidrIp,Cidr6:Ipv6Ranges[].CidrIpv6,PrefixLists:PrefixListIds[].PrefixListId,GroupPairs:length(UserIdGroupPairs)}}' --output json
s "9. compute state (read-only AWS)"
echo "active EMR clusters: $(aws emr list-clusters --active --region us-east-2 --query 'length(Clusters)')"
echo "pending/running/stopping/stopped EC2 reservations: $(aws ec2 describe-instances --region us-east-2 --filters Name=instance-state-name,Values=pending,running,stopping,stopped --query 'length(Reservations)')"

s "10. fetch record (FETCH.txt written by scripts/emr-fetch-results.sh) and fetched marker hash"
cat "$E/FETCH.txt"; shasum -a 256 "$E/graph-root/graph/run=$GE/_RUN_COMPLETE.json" | awk '{print $1, "_RUN_COMPLETE.json"}'
}
main 2>&1 | sed -E -e 's#/private/tmp/claude-[0-9]+/[^ "]*/scratchpad#<scratchpad>#g' -e 's#/Users/[^/ "]+/ScholarChain-private#<private-backup>#g' -e 's#/Users/[^/ "]+#<home>#g' -e 's/:[0-9]{12}:/:<ACCOUNT>:/g' -e 's/scholarchain-emr-run-[0-9a-f]{26}/<bucket>/g'
