#!/usr/bin/env bash
# archive-evidence.sh: gather selected evidence files into ONE new, versioned, redacted folder
# (ScholarChain, Phase 13, work order I13-2; README Phase 13 item 8; decision H13-3). Account IDs
# and registered secrets are redacted; SHA-256 checksums, image digests and Git SHAs keep every
# digit (sc_redact, SWO-11 m1). Raw plans, state, credentials and private logs are refused.
# It uploads nothing: --s3-destination is validated and printed only.
#
# Usage:
#   scripts/archive-evidence.sh --dest-root <folder> [--label <name>]
#     [--test-reports] [--plans-dir <private plans folder>] [--package-dir <package.sh folder>]
#     [--deploy-record <file>]... [--run-record <file>]... [--metrics-file <file>]...
#     [--experiment-dir <run folder>]... [--release-file <file>]...
#     [--s3-destination s3://<bucket>/<prefix>/ [--upload-approved --approval-file <ref>]]
#     [--dry-run]
#   scripts/archive-evidence.sh --help
#
# Sources (each optional; at least one):
#   --test-reports       the JUnit XML files under modules/*/target/test-reports/ and
#                        tests/target/test-reports/ (sbt test output).
#   --plans-dir          from plan.sh's private folder ONLY *.tfplan.sha256 and
#                        *.plan-record.redacted.txt (never the .tfplan, .plan.txt, .plan.log or
#                        the private .plan-record.txt, H13-3, H13-7).
#   --package-dir        package.sh's evidence folder: package-manifest.txt and SHA256SUMS.
#   --deploy-record      deploy.sh --record-file output (revisions, image digests).
#   --run-record         run-bounded-pipeline.sh --record-file output, or a run manifest JSON.
#   --metrics-file       a selected CloudWatch metric export (JSON or CSV) the human exported.
#   --experiment-dir     a run-experiment.sh run folder (its files, not sub-folders except raw/;
#                        a symbolic link named raw is refused, exit 3).
#   --release-file       release metadata (for example a releases/ record).
# Refused names (exit 3): .env*, *.pem, *.key, *.p12, *credentials*, *.tfstate*, *.tfplan,
# *.plan.txt, *.plan.log, *.plan-record.txt, id_rsa*, and anything under .terraform/. Every
# symbolic link is refused (exit 3), whatever its name or target, so a link cannot rename a
# refused file; name the real file instead. A file
# whose text holds a private key block, an AWS access key ID (AKIA/ASIA + 16), an
# aws_secret_access_key, or an `Authorization: Bearer` value is refused (exit 3). Binary files
# are refused (they cannot be redacted).
#
# Output: <dest-root>/evidence-<UTC stamp>-<git sha 12>[-<label>]/ (must be new) with the
# redacted copies under sources/<kind>/, ARCHIVE.txt (commit SHA, time, Region, the source list
# with paths relative to the repository or "<external>/<name>", the redaction rule) and
# MANIFEST.sha256 (SHA-256 of every archived file, shasum -c format). The human commits it, for
# example under docs/agent-runs/phase-NN/evidence/ (human-owned).
#
# S3 (H13-3): --s3-destination is validated (bucket name rules, a prefix without '..', '//' or
# a leading '/', ending in '/') and printed. Without --upload-approved it stops there. With
# --upload-approved it also needs --approval-file (a recorded approval under docs/agent-runs/
# naming the destination); even then this version only prints the upload command as DRY-RUN
# and uploads nothing ("UPLOAD-NOT-PERFORMED"). An actual upload needs a separately approved
# change of this script.
#
# --dry-run lists what would be copied and writes nothing.
#
# Exit status: 0 archived (or listed); 1 a copy or check failed; 2 usage error; 3 refused
# (forbidden or secret-looking source, binary file, upload request without approval).
#
# end of help

set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

dest_root="" label="" test_reports=0 plans_dir="" package_dir="" s3_dest="" upload_approved=0 approval_file=""
deploy_records=() run_records=() metrics_files=() experiment_dirs=() release_files=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --dest-root) sc_need_value "$@"; dest_root="$2"; shift 2 ;;
    --label) sc_need_value "$@"; label="$2"; shift 2 ;;
    --test-reports) test_reports=1; shift ;;
    --plans-dir) sc_need_value "$@"; plans_dir="$2"; shift 2 ;;
    --package-dir) sc_need_value "$@"; package_dir="$2"; shift 2 ;;
    --deploy-record) sc_need_value "$@"; deploy_records+=("$2"); shift 2 ;;
    --run-record) sc_need_value "$@"; run_records+=("$2"); shift 2 ;;
    --metrics-file) sc_need_value "$@"; metrics_files+=("$2"); shift 2 ;;
    --experiment-dir) sc_need_value "$@"; experiment_dirs+=("$2"); shift 2 ;;
    --release-file) sc_need_value "$@"; release_files+=("$2"); shift 2 ;;
    --s3-destination) sc_need_value "$@"; s3_dest="$2"; shift 2 ;;
    --upload-approved) upload_approved=1; shift ;;
    --approval-file) sc_need_value "$@"; approval_file="$2"; shift 2 ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done

# --- arguments --------------------------------------------------------------------------------
sc_step arguments
[ -n "$dest_root" ] || sc_usage_error "missing --dest-root"
[ -d "$dest_root" ] || sc_usage_error "--dest-root $dest_root is not an existing folder"
if [ -n "$label" ]; then printf '%s' "$label" | grep -Eq '^[a-z0-9][a-z0-9-]{0,39}$' || sc_usage_error "--label must be 1-40 of a-z 0-9 -"; fi
if [ "$upload_approved" -eq 1 ] && [ -z "$s3_dest" ]; then sc_usage_error "--upload-approved needs --s3-destination"; fi
if [ -n "$approval_file" ] && [ "$upload_approved" -eq 0 ]; then sc_usage_error "--approval-file belongs to --upload-approved"; fi
n_sources=$((test_reports + ${#deploy_records[@]} + ${#run_records[@]} + ${#metrics_files[@]} + ${#experiment_dirs[@]} + ${#release_files[@]}))
if [ -n "$plans_dir" ]; then n_sources=$((n_sources + 1)); fi
if [ -n "$package_dir" ]; then n_sources=$((n_sources + 1)); fi
[ "$n_sources" -gt 0 ] || sc_usage_error "name at least one source (--test-reports, --plans-dir, --package-dir, --deploy-record, --run-record, --metrics-file, --experiment-dir, --release-file)"
sc_require_tools git
git_sha=$(git -C "$SC_REPO_ROOT" rev-parse HEAD 2> /dev/null || echo unknown)
dest_abs=$(cd "$dest_root" && pwd -P)
out="$dest_abs/evidence-$(sc_stamp)-${git_sha:0:12}${label:+-$label}"
[ ! -e "$out" ] || sc_fail 3 "REFUSED: $out exists; evidence folders are never overwritten"
sc_ok "output=$out sources=$n_sources"

# --- s3-destination ---------------------------------------------------------------------------
sc_step s3-destination "validated and printed only (H13-3)"
if [ -z "$s3_dest" ]; then
  sc_skip "no --s3-destination"
else
  printf '%s' "$s3_dest" | grep -Eq '^s3://[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]/([A-Za-z0-9._=-]+/)*$' \
    || sc_usage_error "--s3-destination must be s3://<bucket>/<prefix>/ (lowercase bucket name, prefix segments of A-Z a-z 0-9 . _ = -, ending in /)"
  # The pattern already forbids empty segments ('//'); '..' is refused anywhere.
  case "$s3_dest" in *..*) sc_usage_error "--s3-destination must not contain '..'" ;; esac
  echo "S3-DESTINATION $s3_dest (validated; not uploaded)"
  if [ "$upload_approved" -eq 0 ]; then
    sc_ok "printed only; no upload requested"
  else
    [ -n "$approval_file" ] || sc_fail 3 "REFUSED: --upload-approved needs --approval-file <recorded approval under docs/agent-runs/ naming $s3_dest>"
    sc_check_approval "$approval_file" --approval-file
    grep -qF -- "$s3_dest" "$SC_REPO_ROOT/$approval_file" || sc_fail 3 "REFUSED: the approval $approval_file does not name $s3_dest"
    sc_ok "approval $approval_file names the destination; upload still not performed (H13-3)"
  fi
fi

# --- collect ----------------------------------------------------------------------------------
sc_step collect "sources and refusals"
entries=()   # "<kind>|<absolute path>"
add() { entries+=("$1|$2"); }
add_file() {
  local kind="$1" f="$2"
  [ -f "$f" ] || sc_fail 1 "$kind: $f is not a file"
  add "$kind" "$(cd "$(dirname "$f")" && pwd -P)/$(basename "$f")"
}
if [ "$test_reports" -eq 1 ]; then
  for f in "$SC_REPO_ROOT"/modules/*/target/test-reports/*.xml "$SC_REPO_ROOT"/tests/target/test-reports/*.xml; do
    if [ -f "$f" ]; then add test-reports "$f"; fi
  done
fi
if [ -n "$plans_dir" ]; then
  [ -d "$plans_dir" ] || sc_usage_error "--plans-dir $plans_dir is not a folder"
  p_abs=$(cd "$plans_dir" && pwd -P)
  for f in "$p_abs"/*.tfplan.sha256 "$p_abs"/*.plan-record.redacted.txt; do
    if [ -f "$f" ]; then add plans "$f"; fi
  done
fi
if [ -n "$package_dir" ]; then
  [ -d "$package_dir" ] || sc_usage_error "--package-dir $package_dir is not a folder"
  for f in package-manifest.txt SHA256SUMS; do add_file package "$package_dir/$f"; done
fi
for f in "${deploy_records[@]+"${deploy_records[@]}"}"; do add_file deploy "$f"; done
for f in "${run_records[@]+"${run_records[@]}"}"; do add_file runs "$f"; done
for f in "${metrics_files[@]+"${metrics_files[@]}"}"; do add_file metrics "$f"; done
for f in "${release_files[@]+"${release_files[@]}"}"; do add_file release "$f"; done
for d in "${experiment_dirs[@]+"${experiment_dirs[@]}"}"; do
  [ -d "$d" ] || sc_usage_error "--experiment-dir $d is not a folder"
  d_abs=$(cd "$d" && pwd -P)
  # R-P13 n2: raw/ is the one sub-folder this loop descends into, and pwd -P resolved only the run
  # folder itself. A symbolic link named raw (to a folder or a file) would let the files behind it
  # pass the per-file link check below, so it is refused before the glob (exit 3).
  if [ -L "$d_abs/raw" ]; then
    echo "REFUSED-SOURCE $d_abs/raw: symbolic link (to $(readlink "$d_abs/raw" 2> /dev/null || echo '<unreadable>')); name the real run folder instead" | sc_redact
    sc_fail 3 "REFUSED: $d_abs/raw is a symbolic link; the raw/ folder of --experiment-dir must be a real folder"
  fi
  for f in "$d_abs"/* "$d_abs"/raw/*; do
    if [ -f "$f" ]; then add "experiments/$(basename "$d_abs")" "$f"; fi
  done
done
[ "${#entries[@]}" -gt 0 ] || sc_fail 1 "the named sources contain no file"
refused=0
for e in "${entries[@]}"; do
  f="${e#*|}" base="$(basename "${e#*|}")"
  why=""
  case "$base" in
    .env* | *.pem | *.key | *.p12 | *credentials* | *.tfstate* | *.tfplan | *.plan.txt | *.plan.log | *.plan-record.txt | id_rsa*) why="forbidden file name" ;;
  esac
  case "$f" in */.terraform/*) why="inside .terraform/" ;; esac
  # A symbolic link is refused outright (T13-1 finding 1): the name and .terraform checks above
  # see only the link, so a harmless link name could carry a private plan, state or key file.
  # Parent folders: --plans-dir, --experiment-dir and the folder of every single-file source are
  # resolved with pwd -P, and a symbolic raw/ under --experiment-dir is refused in the loop above
  # (R-P13 n2), so for those sources only the last component can be a link. The --test-reports
  # glob (modules/*/target/test-reports, tests/target/test-reports) is not resolved; those folders
  # are sbt build output inside the repository.
  if [ -L "$f" ]; then why="symbolic link (to $(readlink "$f" 2> /dev/null || echo '<unreadable>')); name the real file instead"; fi
  if [ -z "$why" ] && [ -s "$f" ] && ! grep -Iq . "$f"; then why="binary file (cannot be redacted)"; fi
  if [ -z "$why" ] && grep -Eq -- '-----BEGIN [A-Z ]*PRIVATE KEY-----|(AKIA|ASIA)[A-Z0-9]{16}|aws_secret_access_key|[Aa]uthorization: *[Bb]earer +[^<[:space:]]' "$f"; then
    why="content looks like a credential (private key, access key ID, secret key or bearer value)"
  fi
  if [ -n "$why" ]; then
    echo "REFUSED-SOURCE $f: $why" | sc_redact
    refused=$((refused + 1))
  else
    echo "SOURCE ${e%%|*} $f" | sc_redact
  fi
done
[ "$refused" -eq 0 ] || sc_fail 3 "REFUSED: $refused source file(s) above cannot be archived; remove them from the arguments"
sc_ok "${#entries[@]} file(s)"

# --- archive ----------------------------------------------------------------------------------
sc_step archive "$out"
rel_name() {
  case "$1" in
    "$SC_REPO_ROOT"/*) printf '%s' "${1#"$SC_REPO_ROOT"/}" ;;
    *) printf '<external>/%s' "$(basename "$1")" ;;
  esac
}
if [ "$SC_DRY_RUN" -eq 1 ]; then
  for e in "${entries[@]}"; do echo "DRY-RUN: sc_redact < $(rel_name "${e#*|}") > $out/sources/${e%%|*}/$(basename "${e#*|}")" | sc_redact; done
  sc_skip "dry run (nothing written)"
else
  mkdir -p "$out/sources"
  for e in "${entries[@]}"; do
    kind="${e%%|*}" f="${e#*|}"
    mkdir -p "$out/sources/$kind"
    target="$out/sources/$kind/$(basename "$f")"
    [ ! -e "$target" ] || target="$out/sources/$kind/$(sc_sha256 "$f" | cut -c1-8)-$(basename "$f")"
    sc_redact < "$f" > "$target"
  done
  {
    echo "format=scholarchain-evidence-archive/v1"
    echo "commit-sha=$git_sha"
    echo "archived-at=$(sc_now)"
    echo "region=$SC_REGION"
    echo "redaction=every run of exactly 12 digits not adjacent to a hex character -> <account-redacted> (scripts/lib/common.sh sc_redact); checksums, digests and Git SHAs unchanged"
    for e in "${entries[@]}"; do echo "source kind=${e%%|*} from=$(rel_name "${e#*|}")"; done
    if [ -n "$s3_dest" ]; then echo "s3-destination=$s3_dest uploaded=no"; fi
  } | sc_redact > "$out/ARCHIVE.txt"
  (cd "$out" && find . -type f ! -name MANIFEST.sha256 | LC_ALL=C sort | while IFS= read -r p; do printf '%s  %s\n' "$(sc_sha256 "$p")" "${p#./}"; done) > "$out/MANIFEST.sha256"
  chmod -R a-w "$out"
  echo "ARCHIVE $out files=$(wc -l < "$out/MANIFEST.sha256" | tr -d ' ') manifest-sha256=$(sc_sha256 "$out/MANIFEST.sha256")"
  sc_ok
fi

# --- upload (never performed) -----------------------------------------------------------------
sc_step upload "not performed in this version (H13-3)"
if [ "$upload_approved" -eq 1 ]; then
  sc_show 'DRY-RUN:' aws s3 cp --region "$SC_REGION" --recursive --only-show-errors "$out/" "$s3_dest$(basename "$out")/"
  echo "UPLOAD-NOT-PERFORMED (an actual upload needs a separately approved change of this script)"
fi
sc_skip "no upload"
sc_result_ok "$([ "$SC_DRY_RUN" -eq 1 ] && echo 'dry-run ')output=$out"
