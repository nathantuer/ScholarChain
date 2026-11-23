#!/usr/bin/env bash
# emr-fetch-results.sh: download one graph run's output and reports, and optionally the cluster's
# EMR logs, from the run bucket to a new local folder (ScholarChain, Phase 6).
#
# HUMAN-RUN. Reads S3 only (S3 GET requests and data transfer are billed at a few cents at most for
# the expected size); writes only under --dest, which must not exist yet. Deletes nothing.
# 12-digit account IDs are redacted from the error messages of every AWS call and from the
# standard output of every `aws s3 cp`.
#
# Usage:
#   scripts/emr-fetch-results.sh --bucket <bucket_name> --graph-run run1:<uuid> --dest <new folder> \
#     [--graph-prefix output/graph] [--cluster-id j-XXXXXXXXXXXXX]
#
# Result:
#   <dest>/graph-root/...  every object of the graph root whose path holds run=<graph label>
#                          (GraphLayout: graph/<family>/.../run=<label>/ and graph/run=<label>/,
#                          which holds run-manifest.json, the reports and _RUN_COMPLETE.json)
#   <dest>/emr-logs/<cluster-id>/...  with --cluster-id
#   <dest>/FETCH.txt       source URIs, object counts and the local SHA-256 of _RUN_COMPLETE.json
#
# Exit status: 0 the run's _RUN_COMPLETE.json was fetched; 1 refused (--dest exists) or no marker;
# 2 usage error; otherwise the aws CLI's non-zero status when a download failed.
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

bucket="" graph_run="" dest="" graph_prefix="output/graph" cluster_id=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --bucket) need_value "$@"; bucket="$2"; shift 2 ;;
    --graph-run) need_value "$@"; graph_run="$2"; shift 2 ;;
    --dest) need_value "$@"; dest="$2"; shift 2 ;;
    --graph-prefix) need_value "$@"; graph_prefix="$2"; shift 2 ;;
    --cluster-id) need_value "$@"; cluster_id="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) usage_error "unknown argument: $1" ;;
  esac
done
for v in bucket graph_run dest; do
  if [ -z "${!v}" ]; then usage_error "missing --${v//_/-}"; fi
done
printf '%s' "$bucket" | grep -Eq '^scholarchain-emr-run-[a-z0-9-]+$' \
  || usage_error "--bucket must be the base root's bucket_name (scholarchain-emr-run-...)"
printf '%s' "$graph_run" | grep -Eq '^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$' \
  || usage_error "--graph-run must be run1:<uuid v4>"
printf '%s' "$graph_prefix" | grep -Eq '^output/[A-Za-z0-9._/-]*[A-Za-z0-9_-]$' \
  || usage_error "--graph-prefix must start with output/ and not end with /"
case "$graph_prefix" in *..*|*//*) usage_error "'..' and '//' are not allowed in --graph-prefix" ;; esac
# Review R-I2R NIT: no '.' segment ('/./', a leading './', a trailing '/.').
case "/$graph_prefix/" in */./*) usage_error "a '.' path segment is not allowed in --graph-prefix" ;; esac
if [ -n "$cluster_id" ]; then
  printf '%s' "$cluster_id" | grep -Eq '^j-[A-Z0-9]{8,20}$' || usage_error "bad --cluster-id"
fi
if [ -e "$dest" ]; then echo "REFUSED: $dest exists; choose a new folder" >&2; exit 1; fi

label="run-${graph_run#run1:}"
src="s3://$bucket/$graph_prefix/"

echo "== Planned download =="
echo "  $src (objects under run=$label) -> $dest/graph-root/"
if [ -n "$cluster_id" ]; then echo "  s3://$bucket/emr-logs/$cluster_id/ -> $dest/emr-logs/$cluster_id/"; fi

mkdir -p "$dest/graph-root"
aws_rr s3 cp "$src" "$dest/graph-root/" --recursive --only-show-errors \
  --exclude '*' --include "*run=$label/*"
if [ -n "$cluster_id" ]; then
  mkdir -p "$dest/emr-logs/$cluster_id"
  aws_rr s3 cp "s3://$bucket/emr-logs/$cluster_id/" "$dest/emr-logs/$cluster_id/" --recursive --only-show-errors
fi

n=$(find "$dest/graph-root" -type f | wc -l | tr -d ' ')
marker="$dest/graph-root/graph/run=$label/_RUN_COMPLETE.json"
{
  echo "source=$src"
  echo "graph-run=$graph_run"
  echo "fetched-at=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "graph-root-files=$n"
  if [ -f "$marker" ]; then
    echo "run-complete-sha256=$(shasum -a 256 "$marker" | awk '{print $1}')"
  else
    echo "run-complete-sha256=MISSING"
  fi
  if [ -n "$cluster_id" ]; then echo "emr-logs=s3://$bucket/emr-logs/$cluster_id/"; fi
} > "$dest/FETCH.txt"

cat "$dest/FETCH.txt"
if [ ! -f "$marker" ]; then
  echo "WARNING: no _RUN_COMPLETE.json at graph/run=$label/: the run did not publish (see the step logs)" >&2
  exit 1
fi
