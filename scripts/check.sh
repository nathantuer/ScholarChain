#!/usr/bin/env bash
# check.sh: every non-cloud validation gate of the repository, one STEP per gate (ScholarChain,
# Phase 13, work order I13-2; README Phase 13 item 1). It runs no AWS call, reads no Terraform
# state, needs no credentials, and changes nothing in the repository except what `sbt check`
# itself writes (build output and the test marker, through markTestRun only).
#
# Usage:
#   scripts/check.sh [--skip-sbt] [--skip-terraform] [--sbt-timeout-seconds 3600]
#                    [--terraform-timeout-seconds 600] [--dry-run]
#   scripts/check.sh --help
#
# Prerequisites (documented; nothing is installed): bash 4 or later first on PATH (macOS
# /bin/bash 3.2 is refused), git, python3 3.11+ (stdlib only here; `sbt check` itself needs
# PyYAML at the ledger pin), jq; for the sbt gate a JDK 17+ and sbt; for the Terraform gates
# Terraform exactly 1.17.0 (the roots pin `required_version = "= 1.17.0"`) and network access to
# the Terraform Registry for the backend-disabled provider init (providers come from the
# committed lock files). shellcheck is optional (the shellcheck step is skipped without it).
#
# Gates (markers `STEP <name> BEGIN|OK|SKIP|FAIL`; every gate runs, and the script exits non-zero
# when any failed; the first failure's exit code is returned):
#   tools              the prerequisites above (missing: exit 4).
#   agent-files        bash .claude/hooks/validate-agent-files.sh (agent constitution, frontmatter,
#                      tool fences, roster, JSON of .claude/settings.json and .mcp.json, hook
#                      wiring, commands).
#   hook-syntax        bash -n of every .claude/hooks/*.sh.
#   shell-syntax       bash -n of every scripts/*.sh and scripts/lib/*.sh (syntax only; nothing is
#                      executed).
#   shellcheck         shellcheck -x of the same files when shellcheck is installed; else SKIP.
#   manifest-schema    python3 -I scripts/lib/manifest_validate.py --check-schema of
#                      scripts/schemas/experiment-manifest.schema.json, then every
#                      scripts/schemas/examples/*.json against it.
#   sbt-check          sbt -batch check (verifyBuildPolicy, scalafmt checks, Test/compile, every
#                      test including the AWS-free contract and schema tests and the Python
#                      dataset checks, then markTestRun). Bounded by --sbt-timeout-seconds
#                      (default 3600; a full run took about 2,050 s in Phase 13). --skip-sbt
#                      skips it (the result then is not the definition of done).
#   terraform-fmt      terraform -chdir=infra/terraform fmt -check -recursive -diff.
#   terraform-validate per root (base foundation network identity storage-it data neptune-it
#                      emr-run neptune runtime workflow observability loader-host): terraform init
#                      -backend=false -input=false -lockfile=readonly (no state, no backend, the
#                      lock file is never rewritten), then terraform validate. Decision H13-10:
#                      run with every AWS credential variable unset (AWS_PROFILE,
#                      AWS_DEFAULT_PROFILE, AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY,
#                      AWS_SESSION_TOKEN) and AWS_EC2_METADATA_DISABLED=true; validate configures
#                      no provider and calls no AWS API. Each command bounded by
#                      --terraform-timeout-seconds. --skip-terraform skips both Terraform gates.
#
# Timeouts use the portable watchdog sc_with_timeout (scripts/lib/common.sh): `timeout` is not
# assumed to exist (it is not part of macOS).
#
# --dry-run prints every command and runs none (no sbt, no Terraform, no Docker, no AWS).
#
# Exit status: 0 every gate passed; 1 a gate failed; 2 usage error; 4 a prerequisite is missing;
# 6 a gate exceeded its time bound.
#
# end of help

set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

readonly TF_ROOTS=(base foundation network identity storage-it data neptune-it emr-run neptune runtime workflow observability loader-host)
readonly TF_VERSION="1.17.0"

skip_sbt=0 skip_tf=0 sbt_timeout=3600 tf_timeout=600
while [ "$#" -gt 0 ]; do
  case "$1" in
    --skip-sbt) skip_sbt=1; shift ;;
    --skip-terraform) skip_tf=1; shift ;;
    --sbt-timeout-seconds) sc_need_value "$@"; sbt_timeout="$2"; shift 2 ;;
    --terraform-timeout-seconds) sc_need_value "$@"; tf_timeout="$2"; shift 2 ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done
sc_is_int "$sbt_timeout" && [ "$sbt_timeout" -ge 60 ] && [ "$sbt_timeout" -le 7200 ] || sc_usage_error "--sbt-timeout-seconds must be 60..7200"
sc_is_int "$tf_timeout" && [ "$tf_timeout" -ge 30 ] && [ "$tf_timeout" -le 1800 ] || sc_usage_error "--terraform-timeout-seconds must be 30..1800"

failed=0 first_rc=0
gate_failed() {
  local rc="$1"
  shift
  printf 'STEP %s FAIL exit=%s %s\n' "$SC_STEP" "$rc" "$*" | sc_redact
  failed=$((failed + 1))
  if [ "$first_rc" -eq 0 ]; then first_rc="$rc"; fi
}
# gate_run <seconds> <command...>: prints and runs one command under the watchdog, output
# redacted; returns its status (a dry run prints it and returns 0).
gate_run() {
  local secs="$1"
  shift
  if [ "$SC_DRY_RUN" -eq 1 ]; then sc_show 'DRY-RUN:' "$@"; return 0; fi
  sc_show 'RUN:' "$@"
  local rc=0
  { sc_with_timeout "$secs" "$@" 2>&1 && echo 0 > "$SC_TMP/gate.rc" || echo "$?" > "$SC_TMP/gate.rc"; } | sc_redact || true
  rc=$(cat "$SC_TMP/gate.rc" 2> /dev/null || echo 1)
  if [ "$rc" = "143" ] || [ "$rc" = "137" ]; then return 6; fi
  return "$rc"
}
gate_ok() { if [ "$1" -eq 0 ]; then sc_ok "${2:-}"; fi; }

cd "$SC_REPO_ROOT"

# --- tools ------------------------------------------------------------------------------------
sc_step tools "bash ${BASH_VERSION}"
need=(git python3 jq)
if [ "$skip_sbt" -eq 0 ]; then need+=(java sbt); fi
if [ "$skip_tf" -eq 0 ]; then need+=(terraform); fi
sc_require_tools "${need[@]}"
python3 -I -c 'import sys; sys.exit(0 if sys.version_info >= (3, 11) else 1)' || sc_fail 4 "python3 3.11 or later is required"
tf_have=""
if [ "$skip_tf" -eq 0 ] && [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' terraform version
  sc_info "a real run requires Terraform $TF_VERSION"
elif [ "$skip_tf" -eq 0 ]; then
  tf_have=$(terraform version 2> /dev/null | head -n 1 | sed -nE 's/^Terraform v([0-9.]+).*/\1/p')
  [ "$tf_have" = "$TF_VERSION" ] || sc_fail 4 "Terraform $TF_VERSION is required (found '${tf_have:-none}'); the roots pin required_version = \"= $TF_VERSION\""
fi
sc_ok "tools: ${need[*]}${tf_have:+ terraform=$tf_have}"

# --- agent-files ------------------------------------------------------------------------------
sc_step agent-files "agent constitution and JSON configuration"
rc=0
gate_run 300 bash .claude/hooks/validate-agent-files.sh || rc=$?
if [ "$rc" -ne 0 ]; then gate_failed "$rc" "validate-agent-files.sh exited $rc"; else gate_ok 0; fi

# --- hook-syntax ------------------------------------------------------------------------------
sc_step hook-syntax "bash -n .claude/hooks/*.sh"
rc=0 n=0
for f in .claude/hooks/*.sh; do
  [ -f "$f" ] || continue
  n=$((n + 1))
  gate_run 30 bash -n "$f" || { rc=$?; gate_failed "$rc" "syntax error in $f"; }
done
if [ "$n" -eq 0 ]; then gate_failed 1 "no hook script found"; else gate_ok "$rc" "$n file(s)"; fi

# --- shell-syntax -----------------------------------------------------------------------------
sc_step shell-syntax "bash -n scripts/*.sh scripts/lib/*.sh"
shell_files=()
for f in scripts/*.sh scripts/lib/*.sh; do [ -f "$f" ] && shell_files+=("$f"); done
rc=0
for f in "${shell_files[@]}"; do
  gate_run 30 bash -n "$f" || { rc=$?; gate_failed "$rc" "syntax error in $f"; }
done
gate_ok "$rc" "${#shell_files[@]} file(s)"

# --- shellcheck -------------------------------------------------------------------------------
sc_step shellcheck "optional"
if ! command -v shellcheck > /dev/null 2>&1; then
  sc_skip "shellcheck is not installed (optional prerequisite)"
else
  rc=0
  gate_run 300 shellcheck -x "${shell_files[@]}" || rc=$?
  if [ "$rc" -ne 0 ]; then gate_failed "$rc" "shellcheck findings above"; else gate_ok 0; fi
fi

# --- manifest-schema --------------------------------------------------------------------------
sc_step manifest-schema "scripts/schemas"
schema="scripts/schemas/experiment-manifest.schema.json"
rc=0
gate_run 60 python3 -I scripts/lib/manifest_validate.py --check-schema "$schema" || { rc=$?; gate_failed "$rc" "schema check failed"; }
n=0
for f in scripts/schemas/examples/*.json; do
  [ -f "$f" ] || continue
  n=$((n + 1))
  gate_run 60 python3 -I scripts/lib/manifest_validate.py "$schema" "$f" || { rc=$?; gate_failed "$rc" "example $f does not validate"; }
done
if [ "$n" -eq 0 ]; then gate_failed 1 "no example manifest in scripts/schemas/examples/"; else gate_ok "$rc" "schema and $n example(s)"; fi

# --- sbt-check --------------------------------------------------------------------------------
sc_step sbt-check "sbt -batch check, bound ${sbt_timeout}s"
if [ "$skip_sbt" -eq 1 ]; then
  sc_skip "--skip-sbt (not the repository definition of done)"
else
  rc=0
  gate_run "$sbt_timeout" sbt -batch check || rc=$?
  if [ "$rc" -eq 6 ]; then gate_failed 6 "sbt check exceeded ${sbt_timeout}s";
  elif [ "$rc" -ne 0 ]; then gate_failed "$rc" "sbt check exited $rc"; else gate_ok 0; fi
fi

# --- terraform --------------------------------------------------------------------------------
tf_env=(env -u AWS_PROFILE -u AWS_DEFAULT_PROFILE -u AWS_ACCESS_KEY_ID -u AWS_SECRET_ACCESS_KEY -u AWS_SESSION_TOKEN AWS_EC2_METADATA_DISABLED=true)
sc_step terraform-fmt "infra/terraform"
if [ "$skip_tf" -eq 1 ]; then
  sc_skip "--skip-terraform"
else
  rc=0
  gate_run "$tf_timeout" "${tf_env[@]}" terraform -chdir=infra/terraform fmt -check -recursive -diff || rc=$?
  if [ "$rc" -ne 0 ]; then gate_failed "$rc" "terraform fmt -check found unformatted files"; else gate_ok 0; fi
fi

sc_step terraform-validate "init -backend=false and validate per root (no state, no AWS, H13-10)"
if [ "$skip_tf" -eq 1 ]; then
  sc_skip "--skip-terraform"
else
  rc=0
  for r in "${TF_ROOTS[@]}"; do
    d="infra/terraform/$r"
    [ -d "$d" ] || { gate_failed 1 "root folder $d not found"; continue; }
    r_rc=0
    gate_run "$tf_timeout" "${tf_env[@]}" terraform -chdir="$d" init -backend=false -input=false -no-color -lockfile=readonly || r_rc=$?
    if [ "$r_rc" -eq 0 ]; then
      gate_run "$tf_timeout" "${tf_env[@]}" terraform -chdir="$d" validate -no-color || r_rc=$?
    fi
    if [ "$r_rc" -ne 0 ]; then
      rc="$r_rc"
      gate_failed "$r_rc" "root $r: init or validate exited $r_rc"
    elif [ "$SC_DRY_RUN" -eq 0 ]; then
      sc_info "root $r valid"
    fi
  done
  gate_ok "$rc" "${#TF_ROOTS[@]} root(s)"
fi

if [ "$failed" -gt 0 ]; then
  SC_STEP=summary
  sc_fail "$first_rc" "$failed gate failure(s) (FAIL lines above)"
fi
if [ "$SC_DRY_RUN" -eq 1 ]; then sc_result_ok "dry-run (no gate was run)"; else sc_result_ok "every gate passed$([ "$skip_sbt" -eq 1 ] && echo ' (sbt skipped)')$([ "$skip_tf" -eq 1 ] && echo ' (terraform skipped)')"; fi
