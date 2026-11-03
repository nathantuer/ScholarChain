#!/usr/bin/env bash
# Pipe a synthetic PreToolUse Write payload into a guard. Never writes the file.
# Usage: probe-write.sh GUARD AGENT REL_PATH [ROOT]   (REL_PATH relative to ROOT, default the copy)
set -u
G="$1"; A="$2"; R="$3"
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair-04
P="${4:-$S/copy}"
if [ "$A" = orchestrator ]; then
  j="$(jq -cn --arg p "$P/$R" --arg cwd "$P" '{session_id:"p",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:"Write",tool_input:{file_path:$p,content:"probe"}}')"
else
  j="$(jq -cn --arg p "$P/$R" --arg cwd "$P" --arg a "$A" '{session_id:"p",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:"Write",tool_input:{file_path:$p,content:"probe"},agent_id:"x",agent_type:$a}')"
fi
err="$(printf '%s' "$j" | CLAUDE_PROJECT_DIR="$P" "$G" 2>&1 >/dev/null)"; rc=$?
printf 'Write %-62s agent=%-26s exit=%s  %s\n' "$R" "$A" "$rc" "$(printf '%s' "$err" | head -1 | cut -c1-140)"
