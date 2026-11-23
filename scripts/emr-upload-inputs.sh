#!/usr/bin/env bash
# emr-upload-inputs.sh: upload the GraphRun jar, its configuration and the two input trees to the
# run bucket (ScholarChain, Phase 6).
#
# *** HUMAN-RUN ONLY. ***
# This script writes to S3. What holds agents off today (reviews R-I2 F3 and R-I2R N3):
#   - the required flag --i-am-the-human-and-approved;
#   - a typed confirmation ("upload") read from the controlling terminal (/dev/tty), never from
#     standard input, and there is no --yes. This stops plain non-interactive callers, such as
#     the agent Bash tool, which has no terminal: the script refuses (exit 2) before any AWS
#     call. It is NOT a hard barrier: a caller that wraps the script in a pseudo-terminal (for
#     example script(1), expect, or a pty library) can feed the confirmation;
#   - therefore the remaining barriers are that no permission allow rule matches this script, so
#     an agent's attempt to run it raises a permission prompt for the human, and policy
#     (docs/agents.md section 5: uploads and paid execution are the human's).
# The guard hook does NOT block this script. A guard rule naming it is a pending factory-engineer
# item (a constitutional change with human ratification). Run it only after a recorded human
# approval of the EMR run (docs/agent-runs/), after scripts/emr-preflight.sh passed and after
# `base` was applied by the human.
#
# Usage:
#   scripts/emr-upload-inputs.sh --i-am-the-human-and-approved \
#     --bucket <base output bucket_name> \
#     --hadoop-root <local Hadoop output root> --hadoop-run run1:<uuid> \
#     --er-root <local entity-resolution root> --er-run run1:<uuid> \
#     --jar <local jar> --jar-key jars/<name>.jar \
#     --config <local config> --config-key config/<name> \
#     [--hadoop-prefix input/hadoop] [--er-prefix input/er]
#
# What it writes (printed first, then confirmed by typing "upload" at the terminal):
#   s3://<bucket>/<jar-key>                     the jar, with an S3 SHA-256 checksum
#   s3://<bucket>/<config-key>                  the configuration
#   s3://<bucket>/<hadoop-prefix>/curated/...   only the run=<hadoop label> folders, no hidden files
#   s3://<bucket>/<er-prefix>/derived/entity-resolution/run=<er label>/...  no hidden files
# It refuses when any destination input prefix already holds objects, so a rerun never mixes two
# uploads (RunCompletion.verify rejects extra files). Overwriting the jar or config key is refused
# too. It deletes nothing. AWS error messages, and the standard output of every `aws s3 cp`, are
# printed with 12-digit account IDs redacted.
#
# Exit status: 0 uploaded and verified; 1 refused, aborted, an AWS error in a refusal check, or a
# failed verification; 2 usage error, missing approval flag, or no terminal for the confirmation;
# otherwise the aws CLI's non-zero status when an upload itself failed (set -e).
#
# end of help

set -euo pipefail

readonly REGION="us-east-2"
export AWS_REGION="$REGION"

usage() {
  sed -n '2,/^# end of help$/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'
}
usage_error() {
  echo "usage error: $*" >&2
  usage >&2
  exit 2
}
# Every option that takes a value: refuse a missing value (including an option given last).
need_value() {
  if [ "$#" -lt 2 ] || [ -z "$2" ]; then usage_error "$1 needs a value"; fi
}

# Replaces every run of exactly 12 digits (an AWS account ID) that is not part of a longer digit
# run, so that generated bucket-name suffixes stay readable.
redact() { sed -E -e ':a' -e 's/(^|[^0-9])[0-9]{12}([^0-9]|$)/\1<account-redacted>\2/' -e 'ta'; }
# Runs aws with its standard error passed through redact; the exit status is aws's (pipefail).
aws_r() { { aws "$@" 2>&1 1>&3 3>&- | redact >&2; } 3>&1; }
# As aws_r, and standard output passes through redact too (review R-I2R NIT: `aws s3 cp` prints
# progress and some errors on standard output). With pipefail the status is still aws's.
aws_rr() { aws_r "$@" | redact; }

approved=0
bucket="" hadoop_root="" hadoop_run="" er_root="" er_run=""
jar="" jar_key="" config="" config_key=""
hadoop_prefix="input/hadoop" er_prefix="input/er"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --i-am-the-human-and-approved) approved=1; shift ;;
    --bucket) need_value "$@"; bucket="$2"; shift 2 ;;
    --hadoop-root) need_value "$@"; hadoop_root="$2"; shift 2 ;;
    --hadoop-run) need_value "$@"; hadoop_run="$2"; shift 2 ;;
    --er-root) need_value "$@"; er_root="$2"; shift 2 ;;
    --er-run) need_value "$@"; er_run="$2"; shift 2 ;;
    --jar) need_value "$@"; jar="$2"; shift 2 ;;
    --jar-key) need_value "$@"; jar_key="$2"; shift 2 ;;
    --config) need_value "$@"; config="$2"; shift 2 ;;
    --config-key) need_value "$@"; config_key="$2"; shift 2 ;;
    --hadoop-prefix) need_value "$@"; hadoop_prefix="$2"; shift 2 ;;
    --er-prefix) need_value "$@"; er_prefix="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) usage_error "unknown argument: $1" ;;
  esac
done

if [ "$approved" -ne 1 ]; then
  echo "REFUSED: HUMAN-RUN ONLY. Pass --i-am-the-human-and-approved after a recorded approval." >&2
  exit 2
fi
for v in bucket hadoop_root hadoop_run er_root er_run jar jar_key config config_key; do
  if [ -z "${!v}" ]; then usage_error "missing --${v//_/-}"; fi
done

readonly RUN_ID_RE='^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
for value in "$hadoop_run" "$er_run"; do
  printf '%s' "$value" | grep -Eq "$RUN_ID_RE" || usage_error "not a run1:<uuid v4> ID: $value"
done
if [ "$hadoop_run" = "$er_run" ]; then usage_error "--hadoop-run and --er-run must differ"; fi
printf '%s' "$jar_key" | grep -Eq '^jars/[A-Za-z0-9._-]+\.jar$' || usage_error "--jar-key must be jars/<name>.jar"
printf '%s' "$config_key" | grep -Eq '^config/[A-Za-z0-9._/-]*[A-Za-z0-9._-]$' || usage_error "--config-key must be config/<name> without a trailing /"
case "$config_key" in *..*|*//*) usage_error "'..' and '//' are not allowed in --config-key" ;; esac
# Review R-I2R NIT: no '.' segment ('/./', a leading './', a trailing '/.'); wrapping the value in
# '/' makes one pattern cover all three forms.
case "/$config_key/" in */./*) usage_error "a '.' path segment is not allowed in --config-key" ;; esac
for p in "$hadoop_prefix" "$er_prefix"; do
  printf '%s' "$p" | grep -Eq '^input/[A-Za-z0-9._/-]*[A-Za-z0-9_-]$' || usage_error "input prefixes must start with input/ and not end with /: $p"
  case "$p" in *..*|*//*) usage_error "'..' and '//' are not allowed in $p" ;; esac
  case "/$p/" in */./*) usage_error "a '.' path segment is not allowed in $p" ;; esac
done
printf '%s' "$bucket" | grep -Eq '^scholarchain-emr-run-[a-z0-9-]+$' || usage_error "--bucket must be the base root's bucket_name (scholarchain-emr-run-...)"

# The confirmation is read only from the controlling terminal. Without one, refuse now, before
# any AWS call.
if ! (exec 9< /dev/tty) 2> /dev/null; then
  echo "REFUSED: no controlling terminal (/dev/tty). The confirmation must be typed by the human; it is never read from standard input." >&2
  exit 2
fi
# Descriptor 9 stays open on the terminal until the confirmation is read.
exec 9< /dev/tty

hadoop_label="run-${hadoop_run#run1:}"
er_label="run-${er_run#run1:}"
curated="$hadoop_root/curated"
er_dir="$er_root/derived/entity-resolution/run=$er_label"
[ -f "$jar" ] || { echo "jar not found: $jar" >&2; exit 1; }
[ -f "$config" ] || { echo "config not found: $config" >&2; exit 1; }
[ -d "$curated" ] || { echo "no curated/ under $hadoop_root" >&2; exit 1; }
[ -f "$er_dir/_RUN_COMPLETE.json" ] || { echo "no _RUN_COMPLETE.json in $er_dir" >&2; exit 1; }

hadoop_key_prefix="$hadoop_prefix/curated/"
er_key_prefix="$er_prefix/derived/entity-resolution/run=$er_label/"
hadoop_dest="s3://$bucket/$hadoop_key_prefix"
er_dest="s3://$bucket/$er_key_prefix"
jar_sha=$(shasum -a 256 "$jar" | awk '{print $1}')

# Number of objects under a key prefix. An empty prefix is a successful listing with 0 objects;
# any AWS error (no such bucket, access denied, network) aborts with exit 1 (review R-I2 F5).
count_objects() {
  local out
  if ! out=$(aws_r s3api list-objects-v2 --bucket "$bucket" --prefix "$1" \
      --query 'length(Contents || `[]`)' --output text); then
    echo "ERROR: listing s3://$bucket/$1 failed (see the redacted AWS message above); nothing uploaded" >&2
    exit 1
  fi
  if ! printf '%s' "$out" | grep -Eq '^[0-9]+$'; then
    echo "ERROR: unexpected listing result for s3://$bucket/$1: $(printf '%s' "$out" | redact | head -n 1)" >&2
    exit 1
  fi
  printf '%s\n' "$out"
}

# Returns 0 when the key exists and 1 when HeadObject reports not found (404 / NoSuchKey). Any
# other result (403, no such bucket, network, credentials) aborts with exit 1 (review R-I2 F5).
key_exists() {
  local err
  if err=$(aws s3api head-object --bucket "$bucket" --key "$1" 2>&1 > /dev/null); then
    return 0
  fi
  if printf '%s' "$err" | grep -Eq '\(404\)|NoSuchKey|Not Found'; then
    return 1
  fi
  echo "ERROR: head-object s3://$bucket/$1 failed: $(printf '%s' "$err" | redact | head -n 3)" >&2
  exit 1
}

echo "== Refusal checks (read-only) =="
for key_prefix in "$hadoop_key_prefix" "$er_key_prefix"; do
  n=$(count_objects "$key_prefix") || exit 1
  if [ "$n" -ne 0 ]; then echo "REFUSED: s3://$bucket/$key_prefix already holds $n objects. Use new prefixes; emptying is a human data deletion." >&2; exit 1; fi
done
for key in "$jar_key" "$config_key"; do
  if key_exists "$key"; then
    echo "REFUSED: s3://$bucket/$key already exists. Use a new key." >&2; exit 1
  fi
done

h_local=$(find "$curated" -type f -path "*/run=$hadoop_label/*" ! -name '.*' | wc -l | tr -d ' ')
e_local=$(find "$er_dir" -type f ! -name '.*' | wc -l | tr -d ' ')

cat <<EOF
== Planned uploads (region $REGION) ==
  $jar -> s3://$bucket/$jar_key   (sha256 $jar_sha)
  $config -> s3://$bucket/$config_key
  $curated (run=$hadoop_label folders, $h_local files) -> $hadoop_dest
  $er_dir ($e_local files) -> $er_dest
EOF

printf 'Type "upload" at the terminal to proceed: ' > /dev/tty
answer=""
read -r answer <&9 || true
exec 9<&-
[ "$answer" = "upload" ] || { echo "aborted; nothing uploaded" >&2; exit 1; }

aws_rr s3 cp "$jar" "s3://$bucket/$jar_key" --checksum-algorithm SHA256 --metadata "sha256=$jar_sha" --only-show-errors
aws_rr s3 cp "$config" "s3://$bucket/$config_key" --only-show-errors
# Filters: later filters win; hidden files (Hadoop .crc) are never uploaded.
aws_rr s3 cp "$curated/" "$hadoop_dest" --recursive --only-show-errors \
  --exclude '*' --include "*run=$hadoop_label/*" --exclude '.*' --exclude '*/.*'
aws_rr s3 cp "$er_dir/" "$er_dest" --recursive --only-show-errors \
  --exclude '.*' --exclude '*/.*'

echo "== Verification =="
h_remote=$(count_objects "$hadoop_key_prefix") || exit 1
e_remote=$(count_objects "$er_key_prefix") || exit 1
remote_sha=$(aws_r s3api head-object --bucket "$bucket" --key "$jar_key" --query 'Metadata.sha256' --output text)
status=0
[ "$h_remote" = "$h_local" ] && echo "OK    Hadoop objects $h_remote" || { echo "FAIL  Hadoop objects $h_remote, local $h_local"; status=1; }
[ "$e_remote" = "$e_local" ] && echo "OK    ER objects $e_remote" || { echo "FAIL  ER objects $e_remote, local $e_local"; status=1; }
[ "$remote_sha" = "$jar_sha" ] && echo "OK    jar sha256 metadata $remote_sha" || { echo "FAIL  jar sha256 metadata $remote_sha, local $jar_sha"; status=1; }
cat <<EOF
emr-run variables for this upload:
  hadoop_run_id       = "$hadoop_run"
  er_run_id           = "$er_run"
  jar_key             = "$jar_key"
  jar_sha256          = "$jar_sha"
  config_key          = "$config_key"
  hadoop_input_prefix = "$hadoop_prefix"
  er_input_prefix     = "$er_prefix"
EOF
exit "$status"
