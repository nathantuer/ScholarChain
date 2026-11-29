#!/usr/bin/env bash
# run-bounded-pipeline.sh: start and watch the bounded-pipeline state machine for ONE EMR stage
# run, fetch its status and results, and confirm that the cluster terminated (ScholarChain,
# Phase 12, work order I12-3; README section 14.6).
#
# The cluster is launched only by the human's reviewed `emr-run` apply (stage `hadoop` for the
# Hadoop MapReduce stage, AG-09, or stage `graph` for the Spark stage). This script creates,
# resizes and terminates nothing: the state machine only calls elasticmapreduce:DescribeStep. A
# stage run is bounded by the cluster itself (every step wrapped in `timeout`, ActionOnFailure
# TERMINATE_CLUSTER, no keep-alive, idle auto-termination). The script computes the worst-case
# cost of the CLUSTER's own bound (provisioning allowance + the stage's step timeouts + the idle
# timeout + the termination allowance, at the scaled maximum node count; review R-P12-1 m3), not
# of this watch's duration, and refuses to start when that cost exceeds --cost-cap-usd or when
# --max-duration-minutes is shorter than the cluster bound (the watch would end while the cluster
# can still bill). When a bound is reached it stops only its own watch and tells the human to
# destroy `emr-run` (agents never terminate EMR, P8).
#
# Usage:
#   scripts/run-bounded-pipeline.sh --stage hadoop|graph --cluster-id j-XXXXXXXXXXXXX \
#     --environment course --approval-ref <recorded approval> \
#     --cost-cap-usd <dollars, e.g. 3.00> --max-duration-minutes <10..240> \
#     [--cluster-bound-minutes <10..240>] \
#     [--poll-seconds 60] [--termination-timeout-minutes 20] [--output-prefix output/hadoop] \
#     [--fetch-dest <new local folder>] [--state-machine-arn <arn>] [--record-file <new file>] [--dry-run]
#
# --approval-ref names an existing file under docs/agent-runs/ (scripts/lib/common.sh).
#
# Steps (markers `STEP <name> BEGIN|OK|SKIP|FAIL`):
#   arguments     all required; cost cap 0.01..25.00 (H12-A16: $25 total project budget).
#   tools         aws, jq.
#   cluster       read-only: state STARTING|BOOTSTRAPPING|RUNNING|WAITING, tag project =
#                 scholarchain, an idle auto-termination policy of at most 3600 s, the log bucket.
#   cost-bound    read-only: instance groups and the managed scaling maximum.
#                 Cluster bound (minutes, rounded up) =
#                   provisioning allowance 15 min ([U], README section 14.4)
#                   + the stage's step bound: the emr-run defaults (variables.tf
#                     fetch_timeout_seconds 300, step_timeout_seconds 2700,
#                     step_kill_after_seconds 120; main.tf step wrappers):
#                       hadoop 2 x (300 + 30) + (120 + 10) + (2700 + 120) = 3,610 s
#                       (workflow/variables.tf max_execution_seconds description);
#                       graph  2700 + 120 = 2,820 s;
#                     or, when the run's variable file changed those bounds, the explicit
#                     --cluster-bound-minutes that the human computed from it (it then replaces
#                     the provisioning allowance and the step bound together, and is printed as
#                     "explicit");
#                   + the cluster's own idle auto-termination timeout (read above; 900 s default).
#                 Worst case = (primary + max(core, scaling maximum)) nodes x $0.2554 per
#                 m5.xlarge node-hour (Phase 6 Pricing API, README section 2) x (cluster bound +
#                 --termination-timeout-minutes as the shutdown allowance). Refuses (exit 3) when
#                 the worst case exceeds --cost-cap-usd, when --max-duration-minutes is below the
#                 cluster bound, and for any other instance type (no verified price). Under
#                 --dry-run (placeholder values) both refusals are printed as WOULD-REFUSE only.
#   main-step     read-only: the newest step (the stage's main step, hadoop-run-... or
#                 graphrun-run-...) and its run label.
#   start         stepfunctions start-execution, name <stage>-<cluster id> (a rerun reattaches),
#                 input {stage, clusterId, stepId, approvalRef, costCapUsd}.
#   watch         describe-execution every --poll-seconds until it ends or --max-duration-minutes
#                 is reached; then stop-execution of the watch only (exit 6).
#   status        execution output (the next, human-run stage) and every step's state.
#   termination   polls describe-cluster until TERMINATED or TERMINATED_WITH_ERRORS within
#                 --termination-timeout-minutes (default 20); otherwise exit 6 and the human
#                 destroys `emr-run` now (README section 6.1).
#   results       read-only: the run's completion object (hadoop: the run manifest under
#                 <output-prefix>/curated/run-manifests/...; graph: graph/run=<label>/
#                 _RUN_COMPLETE.json) and the object count of the run; with --fetch-dest a
#                 download into a new local folder (graph: scripts/emr-fetch-results.sh).
#                 A missing completion object prints the FAIL marker here; the record step
#                 still runs, then the script exits 1.
#   record        (work order I13-2; HD-12) read-only: the cluster's scholarchain:* tags (run
#                 IDs, jar key and SHA-256, config key, code version, input count), the main
#                 step's configuration (ENTRY-POINT: step jar, artifact jar, Main-Class, i.e. the
#                 class after `hadoop jar <jar>` or after `--class`; ENTRY-ARGS: the full argument
#                 list), the run manifest (core RunManifest: RUN-ID, DATASET-SNAPSHOT per input
#                 with source, snapshot and URI, PARENT-RUN-ID, CONFIG parameters, and its
#                 SHA-256; hadoop: the completion object itself; graph: graph/run=<label>/
#                 run-manifest.json), and the OUTPUT locations. Printed redacted; with
#                 --record-file (a new file) also written, redacted.
#
# --dry-run prints every AWS command and runs none.
#
# Exit status: 0 the stage SUCCEEDED, the cluster terminated and the completion object exists;
# 1 a command failed, the stage failed or the completion object is missing; 2 usage error;
# 3 refused (cluster state or tags, cost cap); 4 a tool is missing; 6 a time bound was reached.
#
# end of help

set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

readonly NODE_HOUR_USD="0.2554"
readonly PRICED_TYPE="m5.xlarge"
# Cluster bound inputs (header, step cost-bound): emr-run variable defaults and main.tf wrappers.
readonly PROVISION_ALLOWANCE_S=900
readonly HADOOP_STEPS_BOUND_S=$((2 * (300 + 30) + (120 + 10) + (2700 + 120)))
readonly GRAPH_STEPS_BOUND_S=$((2700 + 120))

stage="" cluster_id="" environment="" approval="" cost_cap="" max_minutes="" fetch_dest=""
poll_s=60 term_minutes=20 output_prefix="" sm_arn="" cluster_bound_arg="" record_file=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --stage) sc_need_value "$@"; stage="$2"; shift 2 ;;
    --cluster-id) sc_need_value "$@"; cluster_id="$2"; shift 2 ;;
    --environment) sc_need_value "$@"; environment="$2"; shift 2 ;;
    --approval-ref) sc_need_value "$@"; approval="$2"; shift 2 ;;
    --cost-cap-usd) sc_need_value "$@"; cost_cap="$2"; shift 2 ;;
    --max-duration-minutes) sc_need_value "$@"; max_minutes="$2"; shift 2 ;;
    --cluster-bound-minutes) sc_need_value "$@"; cluster_bound_arg="$2"; shift 2 ;;
    --poll-seconds) sc_need_value "$@"; poll_s="$2"; shift 2 ;;
    --termination-timeout-minutes) sc_need_value "$@"; term_minutes="$2"; shift 2 ;;
    --output-prefix) sc_need_value "$@"; output_prefix="$2"; shift 2 ;;
    --fetch-dest) sc_need_value "$@"; fetch_dest="$2"; shift 2 ;;
    --state-machine-arn) sc_need_value "$@"; sm_arn="$2"; shift 2 ;;
    --record-file) sc_need_value "$@"; record_file="$2"; shift 2 ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done

# --- arguments --------------------------------------------------------------------------------
sc_step arguments
case "$stage" in hadoop | graph) ;; *) sc_usage_error "--stage must be hadoop or graph" ;; esac
printf '%s' "$cluster_id" | grep -Eq '^j-[A-Z0-9]{8,20}$' || sc_usage_error "--cluster-id must look like j-XXXXXXXXXXXXX"
[ -n "$environment" ] || sc_usage_error "missing --environment"
sc_check_environment "$environment"
[ -n "$approval" ] || sc_usage_error "missing --approval-ref (the recorded human approval of this run)"
sc_check_approval "$approval"
printf '%s' "$cost_cap" | grep -Eq '^[0-9]{1,2}(\.[0-9]{1,2})?$' || sc_usage_error "--cost-cap-usd must be dollars, for example 3.00"
awk -v c="$cost_cap" 'BEGIN { exit !(c >= 0.01 && c <= 25.00) }' || sc_usage_error "--cost-cap-usd must be 0.01..25.00 (the \$25 total project budget, H12-A16)"
sc_is_int "$max_minutes" && [ "$max_minutes" -ge 10 ] && [ "$max_minutes" -le 240 ] || sc_usage_error "--max-duration-minutes must be 10..240"
sc_is_int "$poll_s" && [ "$poll_s" -ge 15 ] && [ "$poll_s" -le 300 ] || sc_usage_error "--poll-seconds must be 15..300"
sc_is_int "$term_minutes" && [ "$term_minutes" -ge 5 ] && [ "$term_minutes" -le 30 ] || sc_usage_error "--termination-timeout-minutes must be 5..30"
if [ -n "$cluster_bound_arg" ]; then
  sc_is_int "$cluster_bound_arg" && [ "$cluster_bound_arg" -ge 10 ] && [ "$cluster_bound_arg" -le 240 ] \
    || sc_usage_error "--cluster-bound-minutes must be 10..240 (provisioning plus the run's step bounds, computed from its emr-run variable file)"
fi
if [ -z "$output_prefix" ]; then
  if [ "$stage" = "hadoop" ]; then output_prefix="output/hadoop"; else output_prefix="output/graph"; fi
fi
printf '%s' "$output_prefix" | grep -Eq '^output/[A-Za-z0-9._/-]*[A-Za-z0-9_-]$' || sc_usage_error "--output-prefix must start with output/ and not end with /"
case "/$output_prefix/" in *//* | */../* | */./*) sc_usage_error "'..', '.' and '//' segments are not allowed in --output-prefix" ;; esac
if [ -n "$fetch_dest" ] && [ -e "$fetch_dest" ]; then sc_usage_error "--fetch-dest $fetch_dest exists; choose a new folder"; fi
if [ -n "$record_file" ]; then
  [ ! -e "$record_file" ] || sc_usage_error "--record-file $record_file exists; records are never overwritten"
  [ -d "$(dirname "$record_file")" ] || sc_usage_error "--record-file: folder $(dirname "$record_file") does not exist"
fi
if [ -n "$sm_arn" ]; then
  printf '%s' "$sm_arn" | grep -Eq "^arn:aws:states:$SC_REGION:[0-9]{12}:stateMachine:$(sc_state_machine_name "$environment")$" \
    || sc_usage_error "--state-machine-arn must be the $(sc_state_machine_name "$environment") state machine in $SC_REGION"
fi
sc_ok "stage=$stage cluster=$cluster_id cap=\$$cost_cap max-duration=${max_minutes}min approval=$approval"

sc_step tools
if [ "$SC_DRY_RUN" -eq 1 ]; then sc_skip "dry run (would require aws jq)"; else sc_require_tools aws jq; sc_ok; fi

# --- cluster ----------------------------------------------------------------------------------
sc_step cluster "read-only"
sc_capture crow "RUNNING"$'\t'"scholarchain"$'\t'"s3n://scholarchain-emr-run-dryrun/emr-logs/"$'\t'"scholarchain-$stage-run-<label>" \
  aws emr describe-cluster --region "$SC_REGION" --cluster-id "$cluster_id" \
  --query 'Cluster.[Status.State, Tags[?Key==`project`] | [0].Value, LogUri, Name]' --output text
IFS=$'\t' read -r cstate ctag clog cname <<< "$crow"
case "$cstate" in
  STARTING | BOOTSTRAPPING | RUNNING | WAITING) ;;
  *) sc_fail 3 "REFUSED: cluster $cluster_id is $cstate; there is nothing to watch" ;;
esac
[ "$ctag" = "$SC_PROJECT" ] || sc_fail 3 "REFUSED: cluster $cluster_id has no project=$SC_PROJECT tag (the state machine role can only describe tagged clusters)"
sc_capture idle "900" aws emr get-auto-termination-policy --region "$SC_REGION" --cluster-id "$cluster_id" \
  --query 'AutoTerminationPolicy.IdleTimeout' --output text
sc_is_int "$idle" && [ "$idle" -le 3600 ] || sc_fail 3 "REFUSED: cluster $cluster_id has no idle auto-termination of at most 3600 s (got '$idle')"
bucket=$(printf '%s' "$clog" | sed -E 's|^s3n?://([^/]+)/.*$|\1|')
printf '%s' "$bucket" | grep -Eq '^scholarchain-emr-run-[a-z0-9-]+$' || sc_fail 1 "cannot read the run bucket from the log URI '$clog'"
sc_ok "state=$cstate name=$cname idle-timeout=${idle}s bucket=$bucket"

# --- cost-bound -------------------------------------------------------------------------------
sc_step cost-bound "worst case versus cap \$$cost_cap"
sc_capture groups "MASTER"$'\t'"$PRICED_TYPE"$'\t'"1"$'\n'"CORE"$'\t'"$PRICED_TYPE"$'\t'"1" \
  aws emr list-instance-groups --region "$SC_REGION" --cluster-id "$cluster_id" \
  --query 'InstanceGroups[].[InstanceGroupType, InstanceType, RequestedInstanceCount]' --output text
primary=0 workers=0
while IFS=$'\t' read -r gtype itype count; do
  [ -n "$gtype" ] || continue
  [ "$itype" = "$PRICED_TYPE" ] || sc_fail 3 "REFUSED: instance group $gtype is $itype; only $PRICED_TYPE has a verified price (README section 2)"
  sc_is_int "$count" || sc_fail 1 "instance group $gtype has no instance count"
  if [ "$gtype" = "MASTER" ]; then primary=$((primary + count)); else workers=$((workers + count)); fi
done <<< "$groups"
sc_capture scaling_max "None" aws emr get-managed-scaling-policy --region "$SC_REGION" --cluster-id "$cluster_id" \
  --query 'ManagedScalingPolicy.ComputeLimits.MaximumCapacityUnits' --output text
if sc_is_int "$scaling_max" && [ "$scaling_max" -gt "$workers" ]; then workers="$scaling_max"; fi
nodes=$((primary + workers))
# The cluster's own bound (R-P12-1 m3), not the watch's duration.
if [ -n "$cluster_bound_arg" ]; then
  pre_idle_s=$((cluster_bound_arg * 60))
  bound_source="explicit --cluster-bound-minutes $cluster_bound_arg"
elif [ "$stage" = "hadoop" ]; then
  pre_idle_s=$((PROVISION_ALLOWANCE_S + HADOOP_STEPS_BOUND_S))
  bound_source="provisioning ${PROVISION_ALLOWANCE_S}s + hadoop steps ${HADOOP_STEPS_BOUND_S}s (emr-run defaults)"
else
  pre_idle_s=$((PROVISION_ALLOWANCE_S + GRAPH_STEPS_BOUND_S))
  bound_source="provisioning ${PROVISION_ALLOWANCE_S}s + graph step ${GRAPH_STEPS_BOUND_S}s (emr-run defaults)"
fi
cluster_bound_s=$((pre_idle_s + idle))
cluster_bound_minutes=$(((cluster_bound_s + 59) / 60))
billed_minutes=$((cluster_bound_minutes + term_minutes))
worst=$(awk -v n="$nodes" -v r="$NODE_HOUR_USD" -v m="$billed_minutes" 'BEGIN { printf "%.2f", n * r * m / 60 }')
echo "CLUSTER-BOUND minutes=$cluster_bound_minutes ($bound_source + idle ${idle}s) shutdown-allowance=${term_minutes}min"
echo "COST-BOUND nodes=$nodes rate=\$$NODE_HOUR_USD/node-hour minutes=$billed_minutes worst-case=\$$worst cap=\$$cost_cap (cluster bound at the scaled maximum; S3 requests extra)"
refusals=()
if [ "$max_minutes" -lt "$cluster_bound_minutes" ]; then
  refusals+=("--max-duration-minutes $max_minutes is below the cluster bound of $cluster_bound_minutes min; the watch would end while the cluster can still bill. Pass at least $cluster_bound_minutes")
fi
if ! awk -v w="$worst" -v c="$cost_cap" 'BEGIN { exit !(w <= c) }'; then
  refusals+=("worst case \$$worst exceeds the cost cap \$$cost_cap; ask the human for a new cap, or lower the cluster's bounds in a reviewed emr-run plan")
fi
if [ "${#refusals[@]}" -gt 0 ]; then
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    for msg in "${refusals[@]}"; do echo "WOULD-REFUSE $msg (dry run: placeholder cluster values)"; done
  else
    sc_fail 3 "REFUSED: $(printf '%s; ' "${refusals[@]}")"
  fi
fi
sc_ok "cluster-bound=${cluster_bound_minutes}min worst-case=\$$worst"

# --- main-step --------------------------------------------------------------------------------
sc_step main-step "read-only"
if [ "$stage" = "hadoop" ]; then step_prefix="hadoop-run-"; else step_prefix="graphrun-run-"; fi
sc_capture srow "s-XXXXXXXXXXXXX"$'\t'"${step_prefix}00000000-0000-4000-8000-00000000dead"$'\t'"PENDING" \
  aws emr list-steps --region "$SC_REGION" --cluster-id "$cluster_id" --query 'Steps[0].[Id, Name, Status.State]' --output text
IFS=$'\t' read -r step_id step_name step_state <<< "$srow"
printf '%s' "$step_id" | grep -Eq '^s-[A-Z0-9]{8,20}$' || sc_fail 1 "no step on cluster $cluster_id"
case "$step_name" in
  "$step_prefix"*) ;;
  *) sc_fail 3 "REFUSED: the newest step '$step_name' is not the $stage main step ($step_prefix<uuid>)" ;;
esac
label="run-${step_name#"$step_prefix"}"
printf '%s' "run1:${label#run-}" | grep -Eq "$SC_RUN_ID_RE" || sc_fail 1 "cannot read the run label from step name '$step_name'"
sc_ok "step=$step_id name=$step_name state=$step_state label=$label"

# --- start ------------------------------------------------------------------------------------
sc_step start "state machine execution"
if [ -z "$sm_arn" ]; then
  sc_capture account "000000000000" aws sts get-caller-identity --region "$SC_REGION" --query Account --output text
  sm_arn="arn:aws:states:$SC_REGION:$account:stateMachine:$(sc_state_machine_name "$environment")"
fi
exec_name="$stage-$cluster_id"
input=$(jq -cn --arg s "$stage" --arg c "$cluster_id" --arg t "$step_id" --arg a "$approval" --arg k "$cost_cap" \
  '{stage: $s, clusterId: $c, stepId: $t, approvalRef: $a, costCapUsd: $k}' 2> /dev/null \
  || printf '{"stage":"%s","clusterId":"%s","stepId":"%s","approvalRef":"%s","costCapUsd":"%s"}' "$stage" "$cluster_id" "$step_id" "$approval" "$cost_cap")
sc_capture exec_arn "arn:aws:states:$SC_REGION:<account>:execution:$(sc_state_machine_name "$environment"):$exec_name" \
  aws stepfunctions start-execution --region "$SC_REGION" --state-machine-arn "$sm_arn" --name "$exec_name" \
  --input "$input" --query executionArn --output text
sc_ok "execution=$exec_arn input=$input"

# --- watch ------------------------------------------------------------------------------------
sc_step watch "every ${poll_s}s, bound ${max_minutes} min"
exec_status="SUCCEEDED"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' aws stepfunctions describe-execution --region "$SC_REGION" --execution-arn "$exec_arn" --query status --output text
  sc_show 'DRY-RUN:' aws emr describe-step --region "$SC_REGION" --cluster-id "$cluster_id" --step-id "$step_id" --query Step.Status.State --output text
  sc_show 'DRY-RUN:' aws stepfunctions stop-execution --region "$SC_REGION" --execution-arn "$exec_arn" --cause "<only when the bound is reached>"
  sc_skip "dry run"
else
  deadline=$(($(date +%s) + max_minutes * 60))
  while :; do
    exec_status=$(aws stepfunctions describe-execution --region "$SC_REGION" --execution-arn "$exec_arn" \
      --query status --output text 2> "$SC_TMP/de.err") || { sc_redact < "$SC_TMP/de.err"; sc_fail 1 "describe-execution failed"; }
    sstate=$(aws emr describe-step --region "$SC_REGION" --cluster-id "$cluster_id" --step-id "$step_id" \
      --query Step.Status.State --output text 2> /dev/null || echo "unknown")
    printf 'WATCH %s execution=%s step=%s\n' "$(sc_now)" "$exec_status" "$sstate"
    [ "$exec_status" = "RUNNING" ] || break
    if [ "$(date +%s)" -ge "$deadline" ]; then
      sc_run aws stepfunctions stop-execution --region "$SC_REGION" --execution-arn "$exec_arn" \
        --cause "run-bounded-pipeline.sh: max duration $max_minutes min reached (watch only; the cluster is not touched)"
      sc_fail 6 "max duration $max_minutes min reached with step $sstate. HUMAN ACTION NOW: check scripts/emr-run-status.sh --cluster-id $cluster_id and destroy emr-run (README section 6.1) if it is still running"
    fi
    sleep "$poll_s"
  done
  if [ "$exec_status" = "SUCCEEDED" ]; then sc_ok "execution SUCCEEDED"; else
    printf 'STEP watch FAIL exit=1 execution ended %s (status, termination and results follow)\n' "$exec_status"
  fi
fi

# --- status -----------------------------------------------------------------------------------
sc_step status
sc_capture exec_out '{"next":{"automated":false}}' aws stepfunctions describe-execution --region "$SC_REGION" \
  --execution-arn "$exec_arn" --query '[status, output, error, cause]' --output json
echo "EXECUTION $(printf '%s' "$exec_out" | tr -d '\n' | sc_redact)"
sc_capture steps_tbl "" aws emr list-steps --region "$SC_REGION" --cluster-id "$cluster_id" \
  --query 'Steps[].[Id, Name, Status.State, Status.FailureDetails.Reason]' --output text
printf '%s\n' "$steps_tbl" | sed 's/^/STEP-STATE /' | sc_redact
sc_ok

# --- termination ------------------------------------------------------------------------------
sc_step termination "bound ${term_minutes} min"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' aws emr describe-cluster --region "$SC_REGION" --cluster-id "$cluster_id" \
    --query 'Cluster.[Status.State, Status.StateChangeReason.Code, NormalizedInstanceHours]' --output text
  sc_skip "dry run"
else
  deadline=$(($(date +%s) + term_minutes * 60))
  while :; do
    trow=$(aws emr describe-cluster --region "$SC_REGION" --cluster-id "$cluster_id" \
      --query 'Cluster.[Status.State, Status.StateChangeReason.Code, NormalizedInstanceHours]' --output text 2> "$SC_TMP/dc.err") \
      || { sc_redact < "$SC_TMP/dc.err"; sc_fail 1 "describe-cluster failed"; }
    IFS=$'\t' read -r tstate treason tnih <<< "$trow"
    printf 'TERMINATION %s state=%s reason=%s normalized-instance-hours=%s\n' "$(sc_now)" "$tstate" "$treason" "$tnih"
    case "$tstate" in TERMINATED | TERMINATED_WITH_ERRORS) break ;; esac
    if [ "$(date +%s)" -ge "$deadline" ]; then
      sc_fail 6 "cluster $cluster_id is still $tstate after $term_minutes min. HUMAN ACTION NOW: destroy emr-run (README section 6.1); agents never terminate EMR"
    fi
    sleep 30
  done
  sc_ok "state=$tstate reason=$treason"
fi

# --- results ----------------------------------------------------------------------------------
sc_step results "read-only S3"
if [ "$stage" = "hadoop" ]; then
  marker_key="$output_prefix/curated/run-manifests/source=scholarchain/snapshot=$label/run=$label/run-manifest.json"
else
  marker_key="$output_prefix/graph/run=$label/_RUN_COMPLETE.json"
fi
marker_ok=1
if sc_try_capture mrow "123"$'\t'"<last-modified>" aws s3api head-object --region "$SC_REGION" --bucket "$bucket" --key "$marker_key" \
  --query '[ContentLength, LastModified]' --output text; then
  echo "RESULT-MARKER s3://$bucket/$marker_key $mrow" | sc_redact
else
  printf '%s\n' "$SC_LAST_ERR"
  marker_ok=0
fi
sc_capture n_objects "<n>" aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$bucket" --prefix "$output_prefix/" \
  --query "length(Contents[?contains(Key, 'run=$label/')] || \`[]\`)" --output text
echo "RESULT-OBJECTS s3://$bucket/$output_prefix/ run=$label objects=$n_objects" | sc_redact
if [ -n "$fetch_dest" ]; then
  if [ "$stage" = "graph" ]; then
    sc_run "$SC_LIB_DIR/../emr-fetch-results.sh" --bucket "$bucket" --graph-run "run1:${label#run-}" \
      --dest "$fetch_dest" --graph-prefix "$output_prefix" --cluster-id "$cluster_id"
  else
    sc_run mkdir -p "$fetch_dest"
    sc_run aws s3 cp --region "$SC_REGION" "s3://$bucket/$output_prefix/" "$fetch_dest/" --recursive --only-show-errors \
      --exclude '*' --include "*run=$label/*"
  fi
fi
if [ "$marker_ok" -eq 0 ]; then
  # Reported now; the run record below is still written, then the script fails (exit 1).
  printf 'STEP results FAIL exit=1 completion object s3://%s/%s is missing (the record follows)\n' "$bucket" "$marker_key" | sc_redact
else
  sc_ok
fi

# --- record -----------------------------------------------------------------------------------
# I13-2 (README Phase 13 item 6; HD-12): dataset snapshot, run IDs, configuration, artifact entry
# point (jar, Main-Class and arguments of the main step) and output locations. Read-only: cluster
# tags and the main step (describe-cluster, describe-step), the run manifest (s3 cp to standard
# output, never to disk). Printed redacted; with --record-file also written (redacted).
sc_step record "run record (read-only)"
if [ "$stage" = "hadoop" ]; then manifest_key="$marker_key"; else manifest_key="$output_prefix/graph/run=$label/run-manifest.json"; fi
sc_capture ctags "scholarchain:stage"$'\t'"$stage"$'\n'"scholarchain:jar-key"$'\t'"<jar key>"$'\n'"scholarchain:jar-sha256"$'\t'"<64-hex>" \
  aws emr describe-cluster --region "$SC_REGION" --cluster-id "$cluster_id" \
  --query 'Cluster.Tags[?starts_with(Key, `scholarchain:`)].[Key, Value]' --output text
sc_capture step_cfg '{"Jar":"command-runner.jar","Args":["<dry-run>"]}' \
  aws emr describe-step --region "$SC_REGION" --cluster-id "$cluster_id" --step-id "$step_id" \
  --query 'Step.Config' --output json
manifest_json=""
if [ "$marker_ok" -eq 1 ] || [ "$stage" = "graph" ]; then
  sc_try_capture manifest_json '{"runId":"<dry-run>","stage":"<stage>","codeVersion":"<v>","startedAt":"<t>","inputs":[],"parentRunIds":[],"parameters":{}}' \
    aws s3 cp --region "$SC_REGION" "s3://$bucket/$manifest_key" - || sc_warn "run manifest s3://$bucket/$manifest_key not readable: $SC_LAST_ERR"
fi
{
  echo "format=scholarchain-pipeline-run-record/v1"
  echo "stage=$stage environment=$environment region=$SC_REGION cluster=$cluster_id cluster-name=$cname"
  echo "approval=$approval cost-cap-usd=$cost_cap worst-case-usd=$worst cluster-bound-minutes=$cluster_bound_minutes"
  echo "execution=$exec_arn status=$exec_status"
  echo "main-step=$step_id name=$step_name label=$label run-id=run1:${label#run-}"
  while IFS=$'\t' read -r tk tv; do
    [ -n "$tk" ] || continue
    echo "CONFIG tag $tk=$tv"
  done <<< "$ctags"
  step_jar=$(printf '%s' "$step_cfg" | jq -r '.Jar // "unknown"' 2> /dev/null || echo unknown)
  step_args=$(printf '%s' "$step_cfg" | jq -c '.Args // []' 2> /dev/null || echo '[]')
  # Entry point: `hadoop jar <jar> <class>` (HadoopDriver) or `spark-submit --class <class> ... <jar>`.
  entry_class=$(printf '%s' "$step_args" | jq -r '(index("jar")) as $j | (index("--class")) as $c | if $c != null then .[$c + 1] elif $j != null then .[$j + 2] else "unknown" end' 2> /dev/null || echo unknown)
  entry_jar=$(printf '%s' "$step_args" | jq -r '(index("jar")) as $j | if $j != null then .[$j + 1] else ([.[] | select(endswith(".jar"))] | last // "unknown") end' 2> /dev/null || echo unknown)
  echo "ENTRY-POINT step-jar=$step_jar artifact=$entry_jar main-class=$entry_class"
  echo "ENTRY-ARGS $step_args"
  if [ -n "$manifest_json" ]; then
    echo "RUN-MANIFEST s3://$bucket/$manifest_key sha256=$(printf '%s' "$manifest_json" | { shasum -a 256 2> /dev/null || sha256sum; } | awk '{print $1}')"
    printf '%s' "$manifest_json" | jq -r '"RUN-ID \(.runId // "unknown") stage=\(.stage // "unknown") code-version=\(.codeVersion // "unknown") started-at=\(.startedAt // "unknown")",
      (.inputs // [] | .[] | "DATASET-SNAPSHOT source=\(.sourceType | tostring) snapshot=\(.snapshot) uri=\(.uri)"),
      (.parentRunIds // [] | .[] | "PARENT-RUN-ID \(.)"),
      (.parameters // {} | to_entries[] | "CONFIG parameter \(.key)=\(.value)")' 2> /dev/null \
      || echo "RUN-MANIFEST not parseable as a core RunManifest"
  else
    echo "RUN-MANIFEST missing s3://$bucket/$manifest_key"
  fi
  echo "OUTPUT s3://$bucket/$output_prefix/ run=$label objects=$n_objects"
  echo "OUTPUT completion s3://$bucket/$marker_key present=$marker_ok"
  if [ -n "$fetch_dest" ]; then echo "OUTPUT local $fetch_dest"; fi
  echo "recorded-at=$(sc_now)"
} | sc_redact > "$SC_TMP/run-record.txt"
cat "$SC_TMP/run-record.txt"
if [ -n "$record_file" ]; then
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    sc_info "would write the record to $record_file"
  else
    cp "$SC_TMP/run-record.txt" "$record_file"
    sc_info "record written to $record_file"
  fi
fi
sc_ok
if [ "$marker_ok" -eq 0 ]; then
  SC_STEP=results
  sc_fail 1 "completion object s3://$bucket/$marker_key is missing: the stage did not publish (see the step logs)"
fi
if [ "$exec_status" != "SUCCEEDED" ]; then
  SC_STEP=watch
  sc_fail 1 "the state machine execution ended $exec_status"
fi
echo "NEXT the next stage is human-run (state machine output above): hadoop -> entity resolution (local ResolveRun) -> emr-run stage graph; graph -> storage load"
if [ "$SC_DRY_RUN" -eq 1 ]; then sc_result_ok "dry-run (no AWS call)"; else sc_result_ok "stage=$stage label=$label"; fi
