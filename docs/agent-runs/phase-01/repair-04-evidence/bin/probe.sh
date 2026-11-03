#!/usr/bin/env bash
# Pipe a synthetic PreToolUse Bash payload, read from a fixture file, into a guard.
# Never executes the payload. Usage: probe.sh GUARD AGENT FIXTURE
# AGENT "orchestrator" means no agent_id/agent_type. Adapted from repair-03-evidence/bin/probe.sh.
set -u
G="$1"; A="$2"; F="$3"
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair-04
P="$S/copy"
C="$(cat "$F")"
if [ "$A" = orchestrator ]; then
  j="$(jq -cn --arg c "$C" --arg cwd "$P" '{session_id:"p",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c}}')"
else
  j="$(jq -cn --arg c "$C" --arg cwd "$P" --arg a "$A" '{session_id:"p",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c},agent_id:"x",agent_type:$a}')"
fi
err="$(printf '%s' "$j" | CLAUDE_PROJECT_DIR="$P" "$G" 2>&1 >/dev/null)"; rc=$?
printf '%-28s agent=%-16s exit=%s  %s\n' "$(basename "$F")" "$A" "$rc" "$(printf '%s' "$err" | head -1 | cut -c1-150)"
