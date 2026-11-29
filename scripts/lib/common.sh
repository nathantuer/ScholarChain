#!/usr/bin/env bash
# scripts/lib/common.sh: helpers shared by the Phase 12 operational scripts (ScholarChain,
# work order I12-3). Sourced by plan.sh, deploy.sh, rollback.sh, smoke-test.sh,
# run-bounded-pipeline.sh and cleanup.sh; never run on its own. deploy.sh's approval binding and
# source-tree rule (sc_approval_binding, sc_tree_check, work order IN14-1) live here so that tests
# can exercise them in throwaway git repositories without executing deploy.sh. It runs no command at load time
# except `mktemp -d` and creates nothing outside that temporary folder, which is removed on exit.
#
# Conventions (the same as the Phase 6 scripts/emr-*.sh):
#   - strict mode `set -Eeuo pipefail` (set by each script before sourcing this file);
#   - every AWS account ID (a run of exactly 12 digits) is redacted from everything printed,
#     including the echoed commands; registered secret literals (sc_register_secret) too;
#   - greppable step markers on standard output:
#       STEP <name> BEGIN [detail]
#       STEP <name> OK [detail]
#       STEP <name> SKIP <reason>
#       STEP <name> FAIL exit=<code> <reason>
#     and one final line `RESULT <script> OK|FAIL exit=<code> ...`. Every failure, a usage error
#     (exit 2) included, prints the FAIL marker and the RESULT line: a usage error after a step
#     began names that step, one during argument parsing (before the first step) names `main`
#     (sc_usage_error). Only --help and --list-order end without a RESULT line;
#   - every command that the script runs is printed first (`RUN: <command>`); under --dry-run it
#     is printed as `DRY-RUN: <command>` and not run;
#   - exit codes: 0 success; 1 a command or a verification failed; 2 usage error; 3 refused by
#     policy (dirty tree, agent caller, environment, approval, cost cap); 4 prerequisite not met
#     (SWO-1, an unapplied dependency, missing tool); 5 review flag (plan.sh: destroy or replace of
#     a stateful resource); 6 a time bound was reached.

# shellcheck shell=bash

if [ -n "${SC_COMMON_LOADED:-}" ]; then return 0; fi
SC_COMMON_LOADED=1

# Associative arrays and `printf -v` need bash 4 or later (macOS /bin/bash is 3.2; install a
# current bash and put it first on PATH, which `#!/usr/bin/env bash` then uses).
if [ "${BASH_VERSINFO[0]:-0}" -lt 4 ]; then
  echo "STEP main FAIL exit=4 bash ${BASH_VERSION:-unknown} is too old; bash 4 or later is required" >&2
  exit 4
fi

readonly SC_REGION="us-east-2"
readonly SC_PROJECT="scholarchain"
readonly SC_ROLES=(query-api query-worker jobs-api evidence-api graph-api explain-api)
readonly SC_CONTAINER_NAME="service"
readonly SC_SHA40_RE='^[0-9a-f]{40}$'
readonly SC_ENV_RE='^[a-z][a-z0-9]{1,15}$'
readonly SC_APPROVAL_RE='^[A-Za-z0-9][A-Za-z0-9._:/#-]{2,127}$'
readonly SC_RUN_ID_RE='^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'

SC_DRY_RUN=0
SC_STEP=""
SC_SCRIPT="$(basename "$0")"
SC_LIB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
SC_REPO_ROOT="$(cd "$SC_LIB_DIR/../.." && pwd -P)"
SC_SECRET_LITERALS=()
export AWS_PAGER=""

SC_TMP="$(mktemp -d "${TMPDIR:-/tmp}/scholarchain-${SC_SCRIPT%.sh}.XXXXXX")"
chmod 700 "$SC_TMP"
sc_cleanup_tmp() { rm -rf -- "${SC_TMP:?}"; }
trap sc_cleanup_tmp EXIT

# --- Help and usage ---------------------------------------------------------------------------
# The help text is the comment block from line 2 to the line "# end of help" of the script.
sc_usage() {
  sed -n '2,/^# end of help$/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'
}
# sc_usage_error <reason>: a usage error ends like any other failure (T12-1 D2/D3). It prints the
# FAIL marker of the current step (step `main` during argument parsing, before the first step) on
# standard output, the reason and the help text on standard error, and the final RESULT line, and
# exits 2. --help and --list-order are not usage errors and print no RESULT line.
sc_usage_error() {
  trap - ERR
  printf 'STEP %s FAIL exit=2 usage error: %s\n' "${SC_STEP:-main}" "$*" | sc_redact
  printf 'usage error: %s\n' "$*" | sc_redact >&2
  sc_usage >&2
  printf 'RESULT %s FAIL exit=2 step=%s\n' "$SC_SCRIPT" "${SC_STEP:-main}"
  exit 2
}
sc_need_value() {
  if [ "$#" -lt 2 ] || [ -z "$2" ]; then sc_usage_error "$1 needs a value"; fi
}

# --- Redaction --------------------------------------------------------------------------------
# Adds a literal (for example an API key read from the environment) that must never be printed.
sc_register_secret() {
  if [ -n "${1:-}" ]; then SC_SECRET_LITERALS+=("$1"); fi
}
# Filter: replaces registered secret literals and every run of exactly 12 digits that is not part
# of a longer run of hexadecimal characters (an AWS account ID).
#
# SWO-11 m1 (review R-P12-4): the earlier boundary was "not a digit", so a 12-digit run inside a
# SHA-256 value (64 hex characters, letters a-f around the digits) was replaced, and the console
# checksum no longer matched the .sha256 file (H13-7: checksums keep their digits). The boundary
# is now "not a hexadecimal character" ([0-9A-Fa-f]): a hex token longer than 12 characters (a
# checksum, an image digest, a Git SHA) is never altered, because any 12-digit run inside it
# touches a hex letter or the token is longer digits. Account IDs in ARNs (`::123456789012:`),
# ECR hosts (`123456789012.dkr`), JSON (`"123456789012"`) and plain text keep non-hex neighbours
# and are still redacted. Residual: an account ID written directly against a letter a-f (for
# example `abc123456789012`) is not redacted; no AWS identifier format writes it that way [U].
# The .sha256 files that plan.sh and cleanup.sh write stay unredacted and authoritative.
SC_REDACT_SED='s/(^|[^0-9A-Fa-f])[0-9]{12}([^0-9A-Fa-f]|$)/\1<account-redacted>\2/'
sc_redact() {
  if [ "${#SC_SECRET_LITERALS[@]}" -eq 0 ]; then
    sed -E -e ':a' -e "$SC_REDACT_SED" -e 'ta'
    return
  fi
  local line s
  while IFS= read -r line || [ -n "$line" ]; do
    for s in "${SC_SECRET_LITERALS[@]}"; do line=${line//"$s"/<secret-redacted>}; done
    printf '%s\n' "$line"
  done | sed -E -e ':a' -e "$SC_REDACT_SED" -e 'ta'
}

# --- Step markers and failure -----------------------------------------------------------------
sc_step() {
  SC_STEP="$1"
  shift
  printf 'STEP %s BEGIN%s\n' "$SC_STEP" "${1:+ $*}" | sc_redact
}
# Under --dry-run an OK step carries " [dry-run]": its commands were printed, not run.
sc_ok() {
  local tag=""
  if [ "$SC_DRY_RUN" -eq 1 ]; then tag=" [dry-run]"; fi
  printf 'STEP %s OK%s%s\n' "$SC_STEP" "$tag" "${1:+ $*}" | sc_redact
}
sc_skip() {
  printf 'STEP %s SKIP %s\n' "$SC_STEP" "$*" | sc_redact
}
sc_info() {
  printf 'INFO  %s\n' "$*" | sc_redact
}
sc_warn() {
  printf 'WARN  %s\n' "$*" | sc_redact
}
# sc_fail <exit code> <reason>: prints the FAIL marker of the current step and the RESULT line,
# repeats the reason on standard error, and exits with the code.
sc_fail() {
  local code="$1"
  shift
  trap - ERR
  printf 'STEP %s FAIL exit=%s %s\n' "${SC_STEP:-main}" "$code" "$*" | sc_redact
  printf 'ERROR %s: step %s: %s\n' "$SC_SCRIPT" "${SC_STEP:-main}" "$*" | sc_redact >&2
  printf 'RESULT %s FAIL exit=%s step=%s\n' "$SC_SCRIPT" "$code" "${SC_STEP:-main}"
  exit "$code"
}
sc_result_ok() {
  printf 'RESULT %s OK exit=0%s\n' "$SC_SCRIPT" "${1:+ $*}" | sc_redact
}
# Any command that fails outside an explicit check still ends with a FAIL marker and its status.
sc_on_err() {
  local rc="$1" line="$2"
  sc_fail "$rc" "unexpected command failure at $SC_SCRIPT line $line"
}
trap 'sc_on_err $? $LINENO' ERR

# --- Command execution ------------------------------------------------------------------------
# Prints a command with shell quoting, redacted.
sc_show() {
  local prefix="$1"
  shift
  { printf '%s' "$prefix"; printf ' %q' "$@"; printf '\n'; } | sc_redact
}
# sc_run <command...>: prints the command and runs it; standard output and standard error are
# printed in full, redacted. A non-zero status fails the current step with that status and the
# last output lines as evidence. Under --dry-run the command is printed and not run.
sc_run() {
  if [ "$SC_DRY_RUN" -eq 1 ]; then sc_show 'DRY-RUN:' "$@"; return 0; fi
  sc_show 'RUN:' "$@"
  local rc=0
  "$@" > "$SC_TMP/run.out" 2>&1 || rc=$?
  sc_redact < "$SC_TMP/run.out"
  if [ "$rc" -ne 0 ]; then
    sc_fail "$rc" "command exited $rc: $(printf '%q ' "$1" "${2:-}")(output above)"
  fi
}
# sc_run_tee <file> <command...>: as sc_run, and the unredacted output is also saved to <file>
# (a private location chosen by the caller). The output is streamed, never hidden.
sc_run_tee() {
  local file="$1"
  shift
  if [ "$SC_DRY_RUN" -eq 1 ]; then sc_show 'DRY-RUN:' "$@"; sc_info "(output would be saved to $file)"; return 0; fi
  sc_show 'RUN:' "$@"
  local rc=0
  rm -f -- "$SC_TMP/tee.rc"
  { "$@" 2>&1 && echo 0 > "$SC_TMP/tee.rc" || echo "$?" > "$SC_TMP/tee.rc"; } | tee "$file" | sc_redact || true
  rc=$(cat "$SC_TMP/tee.rc" 2> /dev/null || echo 1)
  if [ "$rc" != "0" ]; then
    sc_fail "$rc" "command exited $rc: $(printf '%q ' "$1" "${2:-}")(output above, saved in $file)"
  fi
}
# sc_capture <var> <dry-run placeholder> <command...>: runs the command and stores its standard
# output in <var>. On failure prints the redacted standard error and fails the step. Under
# --dry-run the command is printed and <var> gets the placeholder.
sc_capture() {
  local __var="$1" __ph="$2"
  shift 2
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    sc_show 'DRY-RUN:' "$@"
    printf -v "$__var" '%s' "$__ph"
    return 0
  fi
  sc_show 'RUN:' "$@"
  local __out __rc=0
  __out=$("$@" 2> "$SC_TMP/capture.err") || __rc=$?
  if [ "$__rc" -ne 0 ]; then
    sc_redact < "$SC_TMP/capture.err" | head -n 40
    sc_fail "$__rc" "command exited $__rc: $(printf '%q ' "$1" "${2:-}")(error above)"
  fi
  printf -v "$__var" '%s' "$__out"
}
# sc_try_capture <var> <dry-run placeholder> <command...>: as sc_capture, but a failure returns
# the status instead of failing; the redacted standard error is in SC_LAST_ERR.
SC_LAST_ERR=""
sc_try_capture() {
  local __var="$1" __ph="$2"
  shift 2
  SC_LAST_ERR=""
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    sc_show 'DRY-RUN:' "$@"
    printf -v "$__var" '%s' "$__ph"
    return 0
  fi
  sc_show 'RUN:' "$@"
  local __out __rc=0
  __out=$("$@" 2> "$SC_TMP/capture.err") || __rc=$?
  SC_LAST_ERR=$(sc_redact < "$SC_TMP/capture.err" | head -n 40)
  printf -v "$__var" '%s' "$__out"
  return "$__rc"
}
# sc_with_timeout <seconds> <command...>: runs the command; after <seconds> sends SIGTERM, and
# SIGKILL 10 s later. Returns the command's status (143 or 137 when it was stopped). Portable
# (macOS has no timeout(1) by default).
sc_with_timeout() {
  local secs="$1"
  shift
  "$@" &
  local pid=$! rc=0 end
  end=$(($(date +%s) + secs))
  (
    while kill -0 "$pid" 2> /dev/null; do
      if [ "$(date +%s)" -ge "$end" ]; then
        kill -TERM "$pid" 2> /dev/null || true
        sleep 10
        kill -KILL "$pid" 2> /dev/null || true
        exit 0
      fi
      sleep 1
    done
  ) &
  local watcher=$!
  wait "$pid" || rc=$?
  kill "$watcher" 2> /dev/null || true
  wait "$watcher" 2> /dev/null || true
  return "$rc"
}

# --- Checks -----------------------------------------------------------------------------------
sc_require_tools() {
  local t missing=""
  for t in "$@"; do
    if ! command -v "$t" > /dev/null 2>&1; then missing="$missing $t"; fi
  done
  if [ -n "$missing" ]; then sc_fail 4 "required tool(s) not on PATH:$missing"; fi
}
sc_sha256() {
  if command -v shasum > /dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  else
    sha256sum "$1" | awk '{print $1}'
  fi
}
sc_is_int() {
  case "${1:-}" in '' | *[!0-9]*) return 1 ;; *) return 0 ;; esac
}
# Whole-string shape checks (review R-P14-1 M1). Bash-native: the value is never piped to a
# line-oriented tool such as grep, which tests each line separately and so accepts
# "<valid line>\n<anything>". The allowed characters are listed explicitly instead of as ranges,
# so that the locale cannot add characters. A newline, or any other character outside the list,
# fails.
# sc_is_lower_hex <value> <length>: 0 when the whole value is exactly <length> characters of
# 0123456789abcdef.
sc_is_lower_hex() {
  case "$1" in '' | *[!0123456789abcdef]*) return 1 ;; esac
  [ "${#1}" -eq "$2" ]
}
# sc_is_approval_ref_shape <value>: 0 when the whole value matches SC_APPROVAL_RE: 3-128
# characters, the first a letter or digit, the rest letters, digits and . _ : / # -.
sc_is_approval_ref_shape() {
  local v="$1"
  [ "${#v}" -ge 3 ] && [ "${#v}" -le 128 ] || return 1
  case "$v" in
    [!ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789]*) return 1 ;;
    *[!ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._:/#-]*) return 1 ;;
  esac
  # The same rule as a whole-string bash regex (no REG_NEWLINE: ^ and $ anchor the whole value).
  [[ $v =~ $SC_APPROVAL_RE ]]
}
sc_check_environment() {
  # R-P14-1 M1: the environment name is printed in STEP lines and the deployment record, so it is
  # also checked as a whole string (letters and digits only, no newline).
  case "$1" in *[!abcdefghijklmnopqrstuvwxyz0123456789]*) sc_usage_error "--environment must match $SC_ENV_RE" ;; esac
  printf '%s' "$1" | grep -Eq "$SC_ENV_RE" || sc_usage_error "--environment must match $SC_ENV_RE"
}
# sc_realpath_file <path>: prints the physical path of an existing file, following a symlink chain
# on the file itself (at most 40 links; readlink without -f, so macOS and Linux behave alike) and
# resolving every folder with `pwd -P`. Returns 1 if a folder cannot be entered or the chain is
# too long.
sc_realpath_file() {
  local p="$1" d b t n=0
  while :; do
    d=$(cd "$(dirname "$p")" && pwd -P) || return 1
    b=$(basename "$p")
    p="$d/$b"
    [ -L "$p" ] || break
    n=$((n + 1))
    [ "$n" -le 40 ] || return 1
    t=$(readlink "$p") || return 1
    case "$t" in /*) p="$t" ;; *) p="$d/$t" ;; esac
  done
  printf '%s\n' "$p"
}
# sc_check_approval <ref> [<option name>]: the reference must name an existing recorded approval
# file under docs/agent-runs/ (review R-P12-1 n4; T12-2 F1): repository-relative, starting with
# docs/agent-runs/, no '..' or '.' segment, no '//', no absolute path, and `[ -f ]` true for
# <repository>/<ref>. The FILE itself is then resolved (sc_realpath_file: every folder and any
# symlink on the file), and its real path must be inside the real <repository>/docs/agent-runs/.
# Finally no symlink is accepted at all: neither docs/, docs/agent-runs/, any path component
# under docs/agent-runs/, nor the file itself may be a symlink (`[ -L ]`), even one that stays
# inside. The file is not read or printed. Every refusal is a usage error (exit 2, with markers).
sc_check_approval() {
  local ref="$1" opt="${2:---approval-ref}" runs real_runs real_file rest comp p
  # R-P14-1 M1: whole-string check, before the reference is used or printed anywhere.
  sc_is_approval_ref_shape "$ref" \
    || sc_usage_error "$opt must be the recorded approval (3-128 characters of A-Z a-z 0-9 . _ : / # -), for example docs/agent-runs/phase-14/approval-deploy-1.md"
  case "$ref" in
    docs/agent-runs/?*) ;;
    *) sc_usage_error "$opt must be a repository-relative path under docs/agent-runs/ (got '$ref')" ;;
  esac
  case "/$ref/" in
    *//* | */../* | */./*) sc_usage_error "$opt must not contain '..', '.' or '//' segments (got '$ref')" ;;
  esac
  [ -f "$SC_REPO_ROOT/$ref" ] \
    || sc_usage_error "$opt must name an existing recorded approval file; $ref does not exist under the repository"
  runs="$SC_REPO_ROOT/docs/agent-runs"
  real_runs=$(cd "$runs" && pwd -P) || sc_usage_error "$opt: cannot resolve the folder docs/agent-runs/"
  real_file=$(sc_realpath_file "$SC_REPO_ROOT/$ref") || sc_usage_error "$opt: cannot resolve $ref"
  case "$real_file" in
    "$real_runs"/?*) ;;
    *) sc_usage_error "$opt: $ref resolves outside docs/agent-runs/ ($real_file)" ;;
  esac
  if [ -L "$SC_REPO_ROOT/docs" ] || [ -L "$runs" ]; then
    sc_usage_error "$opt: docs/ or docs/agent-runs/ is a symlink; an approval must be a plain file in a plain folder"
  fi
  p="$runs" rest="${ref#docs/agent-runs/}"
  while [ -n "$rest" ]; do
    comp="${rest%%/*}"
    p="$p/$comp"
    if [ -L "$p" ]; then
      sc_usage_error "$opt: $ref goes through a symlink (${p#"$SC_REPO_ROOT"/}); an approval must be a plain file in a plain folder"
    fi
    case "$rest" in */*) rest="${rest#*/}" ;; *) rest="" ;; esac
  done
}
# sc_approval_binding <ref> <plan sha256> <git sha>: the approval file <repository>/<ref> (already
# accepted by sc_check_approval) must contain the runtime PLAN-SHA256 and the full Git SHA verbatim
# (work order I13-2: an approval bound to the plan and the commit). The file is searched with fixed
# strings and never printed. Returns 0 when bound; otherwise 3 with the reason in SC_BINDING_REASON.
# R-P14-1 M1: before any grep, the plan checksum must be exactly 64 and the Git SHA exactly 40
# lowercase hex characters (whole string, sc_is_lower_hex). grep -F treats a value with a newline
# as several patterns and matches when any one is found; a value that passed the shape check has
# no newline, so it is always one pattern. The refusal reason does not repeat a refused value.
SC_BINDING_REASON=""
sc_approval_binding() {
  local ref="$1" plan="$2" sha="$3" f
  f="$SC_REPO_ROOT/$ref"
  SC_BINDING_REASON=""
  if ! sc_is_lower_hex "$plan" 64; then
    SC_BINDING_REASON="the runtime plan checksum is not exactly 64 lowercase hex characters (0-9 a-f, no newline); nothing in the approval $ref was searched"
  elif ! sc_is_lower_hex "$sha" 40; then
    SC_BINDING_REASON="the Git SHA is not exactly 40 lowercase hex characters (0-9 a-f, no newline); nothing in the approval $ref was searched"
  fi
  [ -z "$SC_BINDING_REASON" ] || return 3
  if [ -z "$plan" ] || ! grep -qF -- "$plan" "$f"; then
    SC_BINDING_REASON="the approval $ref does not contain the runtime plan checksum $plan; the human records the approved PLAN-SHA256 in it"
    return 3
  fi
  if [ -z "$sha" ] || ! grep -qF -- "$sha" "$f"; then
    SC_BINDING_REASON="the approval $ref does not name the Git SHA $sha; the human records the approved commit in it"
    return 3
  fi
  return 0
}
# sc_tree_check <repository root> <approval ref>: the source-tree rule of deploy.sh (work order
# IN14-1, design docs/agent-runs/phase-14/integrity-proposals.md P-A). The approval file names the
# Git SHA of the commit it approves, so it cannot be inside that commit; it stays untracked until
# the human commits it with the phase evidence. The rule:
#   git -C <root> status --porcelain=v1 -z --untracked-files=all
# must print either nothing, or exactly ONE entry, `?? <approval ref>` byte for byte (the approval
# file itself, untracked, at the path sc_check_approval validated). -z gives raw NUL-terminated
# paths (never quoted or escaped); --untracked-files=all makes git list the file, never only its
# folder, whatever status.showUntrackedFiles says. Everything else is refused (return 3): any
# tracked change (modified, staged, deleted, type change, unmerged; the approval file too when it
# is tracked), rename and copy entries, a second untracked entry, a folder entry (`?? docs/.../`),
# and any path that differs from <approval ref>. With an empty status the approval file must be
# tracked and unchanged (`tracked-clean`); an approval that is neither listed nor tracked (for
# example ignored) is refused, because its state cannot be proven. A git failure returns 1.
# Sets SC_TREE_STATE (untracked | tracked-clean, empty when refused), SC_TREE_REASON and
# SC_TREE_ENTRIES (the raw NUL-separated fields, for evidence; print them with %q, never raw).
# SC_TREE_COUNT is the number of status entries, for messages: a rename or copy entry has two
# fields (the entry and its origin) but counts once (review R-P14-1 n1). Prints nothing.
SC_TREE_STATE="" SC_TREE_REASON="" SC_TREE_COUNT=0
SC_TREE_ENTRIES=()
sc_tree_check() {
  local root="$1" ref="$2" out e n origin=0
  SC_TREE_STATE="" SC_TREE_REASON="" SC_TREE_COUNT=0
  SC_TREE_ENTRIES=()
  out=$(mktemp "${SC_TMP:-${TMPDIR:-/tmp}}/tree-check.XXXXXX") || { SC_TREE_REASON="mktemp failed"; return 1; }
  if ! git -C "$root" status --porcelain=v1 -z --untracked-files=all > "$out" 2> /dev/null; then
    rm -f -- "$out"
    SC_TREE_REASON="git status failed in $root"
    return 1
  fi
  while IFS= read -r -d '' e || [ -n "$e" ]; do SC_TREE_ENTRIES+=("$e"); done < "$out"
  rm -f -- "$out"
  n="${#SC_TREE_ENTRIES[@]}"
  for e in ${SC_TREE_ENTRIES[@]+"${SC_TREE_ENTRIES[@]}"}; do
    if [ "$origin" -eq 1 ]; then origin=0; continue; fi
    SC_TREE_COUNT=$((SC_TREE_COUNT + 1))
    case "${e:0:2}" in *R* | *C*) origin=1 ;; esac
  done
  if [ "$n" -eq 0 ]; then
    if git --literal-pathspecs -C "$root" ls-files --error-unmatch -- "$ref" > /dev/null 2>&1; then
      SC_TREE_STATE="tracked-clean"
      return 0
    fi
    SC_TREE_REASON="the approval $ref is neither untracked nor tracked (ignored?); its state cannot be proven"
    return 3
  fi
  if [ "$n" -gt 1 ]; then
    # A rename or copy entry has a second NUL field (its origin), so it also lands here or below.
    SC_TREE_REASON="the source tree has $SC_TREE_COUNT status entries ($n fields); only the untracked approval file $ref is accepted"
    return 3
  fi
  e="${SC_TREE_ENTRIES[0]}"
  case "$e" in
    "?? "*) ;;
    *)
      SC_TREE_REASON="the source tree has a tracked change; only the untracked approval file $ref is accepted"
      return 3
      ;;
  esac
  if [ "${e#\?\? }" != "$ref" ]; then
    SC_TREE_REASON="the only untracked entry is not the approval file $ref (a different file or its folder); deploy only a committed revision"
    return 3
  fi
  SC_TREE_STATE="untracked"
  return 0
}
sc_now() { date -u +%Y-%m-%dT%H:%M:%SZ; }
sc_stamp() { date -u +%Y%m%dT%H%M%SZ; }

# --- Names (module `naming`, infra/terraform/modules/naming/main.tf) ---------------------------
sc_cluster_name() { printf '%s-%s' "$SC_PROJECT" "$1"; }
sc_service_name() { printf '%s-%s-%s' "$SC_PROJECT" "$1" "$2"; }
sc_repo_name() { printf '%s-%s-services' "$SC_PROJECT" "$1"; }
sc_state_machine_name() { printf '%s-%s-bounded-pipeline' "$SC_PROJECT" "$1"; }
sc_is_role() {
  local r
  for r in "${SC_ROLES[@]}"; do if [ "$r" = "$1" ]; then return 0; fi; done
  return 1
}
