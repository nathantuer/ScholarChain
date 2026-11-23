#!/usr/bin/env bash
# emr-preflight.sh: local checks before any EMR approval request (ScholarChain, Phase 6).
#
# Read-only. Creates nothing locally or in AWS. AWS calls (skipped with --skip-aws):
#   sts get-caller-identity, emr list-clusters --active, ec2 describe-instances, and with
#   --bucket (after `base` exists) s3api get-bucket-lifecycle-configuration.
# 12-digit account IDs are redacted from the output and the error messages of every AWS call.
#
# Usage:
#   scripts/emr-preflight.sh \
#     --hadoop-root <local Hadoop output root, the folder that holds curated/> \
#     --hadoop-run  run1:<uuid> \
#     --er-root     <local entity-resolution root, the folder that holds derived/> \
#     --er-run      run1:<uuid> \
#     --jar         <GraphRun assembly jar> \
#     --config      <GraphRun configuration file> \
#     [--bucket <base output bucket_name>] [--skip-aws]
#
# --bucket (review R-P1 F1): checks the lifecycle configuration as stored by S3 and fails if any
# rule with an Expiration could reach the zero-byte spark-events/ folder marker or event logs:
# a rule whose prefix (Filter.Prefix, Filter.And.Prefix or the legacy top-level Prefix) is empty
# or absent (whole bucket, also tag-only or size-only filters), is a leading part of
# "spark-events/", or begins with "spark-events/". Rules without an Expiration (the
# abort-incomplete-multipart-uploads rule) pass. A bucket with no lifecycle configuration passes
# with an INFO line. Use it on the run after `base` was applied. With --skip-aws the check is
# skipped and an INFO line says so.
#
# Exit status: 0 when every check passed, 1 when any check failed, 2 on a usage error (an unknown
# option, a missing option, or an option given without its value, also when it is the last one).
#
# end of help

set -euo pipefail

readonly REGION="us-east-2"
readonly COST_CAP_USD="3.00"
readonly STEP_TIMEOUT_S=2700
readonly STEP_KILL_AFTER_S=120
readonly IDLE_TIMEOUT_MIN=15
# JMESPath for --bucket (review R-P1 F1): IDs of rules that have an Expiration and whose effective
# prefix is empty or absent, a leading part of "spark-events/", or begins with "spark-events/".
# `|| ''` turns an absent prefix into the empty string, and starts_with('spark-events/', '') is true.
readonly LIFECYCLE_EXPIRY_QUERY="Rules[?Expiration && (starts_with('spark-events/', Filter.Prefix || Filter.And.Prefix || Prefix || '') || starts_with(Filter.Prefix || Filter.And.Prefix || Prefix || '', 'spark-events/'))].ID"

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

hadoop_root="" hadoop_run="" er_root="" er_run="" jar="" config="" bucket="" skip_aws=0
while [ "$#" -gt 0 ]; do
  case "$1" in
    --bucket) need_value "$@"; bucket="$2"; shift 2 ;;
    --hadoop-root) need_value "$@"; hadoop_root="$2"; shift 2 ;;
    --hadoop-run) need_value "$@"; hadoop_run="$2"; shift 2 ;;
    --er-root) need_value "$@"; er_root="$2"; shift 2 ;;
    --er-run) need_value "$@"; er_run="$2"; shift 2 ;;
    --jar) need_value "$@"; jar="$2"; shift 2 ;;
    --config) need_value "$@"; config="$2"; shift 2 ;;
    --skip-aws) skip_aws=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) usage_error "unknown argument: $1" ;;
  esac
done
for v in hadoop_root hadoop_run er_root er_run jar config; do
  if [ -z "${!v}" ]; then usage_error "missing --${v//_/-}"; fi
done
if [ -n "$bucket" ]; then
  printf '%s' "$bucket" | grep -Eq '^scholarchain-emr-run-[a-z0-9-]+$' \
    || usage_error "--bucket must be the base root's bucket_name (scholarchain-emr-run-...)"
fi

readonly RUN_ID_RE='^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
failures=0
ok() { printf 'OK    %s\n' "$*"; }
bad() { printf 'FAIL  %s\n' "$*"; failures=$((failures + 1)); }
info() { printf 'INFO  %s\n' "$*"; }
# Replaces every run of exactly 12 digits (an AWS account ID) that is not part of a longer digit
# run. Every AWS call below captures standard error together with standard output (2>&1) and
# prints it only through redact.
redact() { sed -E -e ':a' -e 's/(^|[^0-9])[0-9]{12}([^0-9]|$)/\1<account-redacted>\2/' -e 'ta'; }

echo "== ScholarChain EMR preflight (read-only; creates nothing) =="

# --- Run IDs ------------------------------------------------------------------------------------
for pair in "hadoop-run:$hadoop_run" "er-run:$er_run"; do
  name="${pair%%:*}" value="${pair#*:}"
  if printf '%s' "$value" | grep -Eq "$RUN_ID_RE"; then ok "--$name $value"; else bad "--$name '$value' is not run1:<uuid v4>"; fi
done
if [ "$hadoop_run" = "$er_run" ]; then bad "--hadoop-run and --er-run are equal; they must name two different runs"; fi
hadoop_label="run-${hadoop_run#run1:}"
er_label="run-${er_run#run1:}"

# --- Jar and configuration ----------------------------------------------------------------------
if [ -f "$jar" ]; then
  jar_sha=$(shasum -a 256 "$jar" | awk '{print $1}')
  jar_bytes=$(wc -c < "$jar" | tr -d ' ')
  ok "jar $jar ($jar_bytes bytes)"
  info "jar sha256 $jar_sha  (use as jar_sha256 in emr-run)"
else
  bad "jar not found: $jar"
fi
if [ -f "$config" ]; then
  ok "config $config ($(wc -c < "$config" | tr -d ' ') bytes, sha256 $(shasum -a 256 "$config" | awk '{print $1}'))"
  if grep -q 'benchmark-pairs' "$config" && ! grep -Eq 'benchmark-pairs"?[[:space:]]*[:=][[:space:]]*"?default' "$config"; then
    info "config names a benchmark-pairs file: it must be an s3a:// URI readable by the instance role (input/ or config/)"
  fi
else
  bad "config not found: $config"
fi

# --- Hadoop curated tree ------------------------------------------------------------------------
# GraphRun reads only {root}/curated/... (CuratedLayout). Every run=<label> folder of this run
# must hold _SUCCESS, except the run-manifests folder, which holds run-manifest.json.
curated="$hadoop_root/curated"
if [ -d "$curated" ]; then
  manifest="$curated/run-manifests/source=scholarchain/snapshot=$hadoop_label/run=$hadoop_label/run-manifest.json"
  if [ -f "$manifest" ]; then ok "Hadoop run manifest present"; else bad "Hadoop run manifest missing: $manifest"; fi
  folders=0 missing=0
  while IFS= read -r d; do
    case "$d" in */run-manifests/*) continue ;; esac
    folders=$((folders + 1))
    if [ ! -f "$d/_SUCCESS" ]; then bad "no _SUCCESS in $d"; missing=$((missing + 1)); fi
  done < <(find "$curated" -type d -name "run=$hadoop_label")
  if [ "$folders" -gt 0 ] && [ "$missing" -eq 0 ]; then ok "Hadoop curated folders of $hadoop_label: $folders, all with _SUCCESS"; fi
  if [ "$folders" -eq 0 ]; then bad "no curated folder for $hadoop_label under $curated"; fi
  h_files=$(find "$curated" -type f -path "*/run=$hadoop_label/*" ! -name '.*' | wc -l | tr -d ' ')
  h_bytes=$(find "$curated" -type f -path "*/run=$hadoop_label/*" ! -name '.*' -exec wc -c {} + | awk '$2!="total"{s+=$1} END{print s+0}')
  info "Hadoop upload set: $h_files files, $h_bytes bytes (hidden .crc files excluded)"
  if [ -f "$hadoop_root/curated/_RUN_COMPLETE.json" ]; then info "Hadoop root holds a _RUN_COMPLETE.json (not required by GraphRun discovery)"; fi
else
  bad "no curated/ folder under $hadoop_root"
fi

# --- Entity-resolution run ----------------------------------------------------------------------
er_dir="$er_root/derived/entity-resolution/run=$er_label"
if [ -d "$er_dir" ]; then
  for f in _RUN_COMPLETE.json run-manifest.json; do
    if [ -f "$er_dir/$f" ]; then ok "ER $f present"; else bad "ER $f missing in $er_dir"; fi
  done
  for d in canonical-researchers authorships resolved-works resolved-decisions; do
    if [ -f "$er_dir/$d/_SUCCESS" ]; then ok "ER $d/_SUCCESS"; else bad "ER $d/_SUCCESS missing"; fi
  done
  hidden=$(find "$er_dir" -type f -name '.*' | wc -l | tr -d ' ')
  if [ "$hidden" -ne 0 ]; then
    info "ER run folder has $hidden hidden files; the upload excludes them. RunCompletion.verify fails on any file the marker does not list."
  fi
  e_files=$(find "$er_dir" -type f ! -name '.*' | wc -l | tr -d ' ')
  e_bytes=$(find "$er_dir" -type f ! -name '.*' -exec wc -c {} + | awk '$2!="total"{s+=$1} END{print s+0}')
  info "ER upload set: $e_files files, $e_bytes bytes"
else
  bad "ER run folder missing: $er_dir"
fi

# --- AWS (read-only) ----------------------------------------------------------------------------
if [ "$skip_aws" -eq 1 ]; then
  info "AWS checks skipped (--skip-aws)"
  if [ -n "$bucket" ]; then
    info "lifecycle check of --bucket $bucket skipped (--skip-aws); rerun without --skip-aws"
  fi
elif ! command -v aws > /dev/null 2>&1; then
  bad "aws CLI not found"
else
  if ident=$(aws sts get-caller-identity --region "$REGION" --query Arn --output text 2>&1); then
    ok "caller $(printf '%s' "$ident" | redact)"
  else
    bad "sts get-caller-identity failed: $(printf '%s' "$ident" | redact | head -n 1)"
  fi
  if active=$(aws emr list-clusters --active --region "$REGION" --query 'length(Clusters)' --output text 2>&1); then
    if [ "$active" = "0" ]; then ok "active EMR clusters in $REGION: 0"; else bad "active EMR clusters in $REGION: $active (must be 0)"; fi
  else
    bad "emr list-clusters failed: $(printf '%s' "$active" | redact | head -n 1)"
  fi
  if running=$(aws ec2 describe-instances --region "$REGION" \
      --filters Name=instance-state-name,Values=pending,running \
      --query 'length(Reservations[].Instances[])' --output text 2>&1); then
    info "pending or running EC2 instances in $REGION: $running (the run adds 2 x m5.xlarge = 8 vCPU; quota 16)"
  else
    bad "ec2 describe-instances failed: $(printf '%s' "$running" | redact | head -n 1)"
  fi
  # Review R-P1 F1: no stored lifecycle rule may expire the zero-byte spark-events/ marker.
  # The query lists the IDs of offending rules (see the header); an empty answer means none.
  if [ -n "$bucket" ]; then
    if lc=$(aws s3api get-bucket-lifecycle-configuration --region "$REGION" --bucket "$bucket" \
        --query "$LIFECYCLE_EXPIRY_QUERY" --output text 2>&1); then
      lc=$(printf '%s' "$lc" | tr -s '[:space:]' ' ' | sed 's/^ //; s/ $//')
      if [ -z "$lc" ]; then
        ok "lifecycle: no rule expires spark-events/ (no Expiration on the whole bucket or that prefix)"
      else
        bad "lifecycle rule(s) with an Expiration that can reach spark-events/: $(printf '%s' "$lc" | redact | head -n 1)"
      fi
    elif printf '%s' "$lc" | grep -q 'NoSuchLifecycleConfiguration'; then
      info "lifecycle: bucket has no lifecycle configuration, so nothing expires (base expects expire-emr-logs and abort-incomplete-multipart-uploads)"
      ok "lifecycle: no rule expires spark-events/ (no lifecycle configuration)"
    else
      bad "s3api get-bucket-lifecycle-configuration failed: $(printf '%s' "$lc" | redact | head -n 1)"
    fi
  fi
fi

# --- Planned cost cap ---------------------------------------------------------------------------
cat <<EOF
== Planned bounds (decision register, round 2; rates from report I1, us-east-2) ==
  cluster         1 primary + 1 core m5.xlarge, on-demand, emr-spark-8.2.0
  per node-hour   \$0.2554 (EC2 \$0.192 + EMR \$0.048 + public IPv4 \$0.005 + EBS ~\$0.0104)
  one 1 h run     ~\$0.76 including ~\$0.25 S3
  step bound      timeout --kill-after=$STEP_KILL_AFTER_S $STEP_TIMEOUT_S: SIGTERM at 45 min, SIGKILL
                  by $((STEP_TIMEOUT_S + STEP_KILL_AFTER_S)) s (47 min) worst case; ActionOnFailure TERMINATE_CLUSTER
  idle bound      $IDLE_TIMEOUT_MIN min auto-termination; no keep-alive
  COST CAP        \$$COST_CAP_USD for the bounded run including retries
EOF

if [ "$failures" -eq 0 ]; then
  echo "PREFLIGHT PASSED"
  exit 0
fi
echo "PREFLIGHT FAILED: $failures check(s)"
exit 1
