#!/usr/bin/env bash
# B01 timing probe (scratchpad only): feeds long synthetic git commands to a guard; never executes them.
# Usage: b01-timing.sh <guard>
set -uo pipefail
G="$1"
P="$(mktemp -d "${TMPDIR:-/tmp}/b01-timing.XXXXXX")"; git -C "$P" init -q
run() { # $1 label, $2 command text
  local s e rc
  s="$(date +%s)"
  jq -cn --arg c "$2" --arg cwd "$P" '{session_id:"t",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c}}' \
    | CLAUDE_PROJECT_DIR="$P" "$G" >/dev/null 2>&1; rc=$?
  e="$(date +%s)"
  printf '%s: %s chars, exit %s, %ss\n' "$1" "${#2}" "$rc" "$((e - s))"
}
c=""; i=0; while [ "${#c}" -lt 60000 ]; do c="${c}git zz$i; "; i=$((i + 1)); done
run "unknown-subcommand segments" "$c"
c=""; while [ "${#c}" -lt 60000 ]; do c="${c}git status; "; done
run "builtin-subcommand segments" "$c"
c="echo"; while [ "${#c}" -lt 60000 ]; do c="$c a\$x push"; done
run "single long segment with variables" "$c"
case "$P" in "${TMPDIR:-/tmp}"/b01-timing.*) rm -r -f -- "$P" ;; esac
