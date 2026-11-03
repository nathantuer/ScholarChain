#!/usr/bin/env bash
# Generates M8 fixture payloads (JSON only; nothing is executed). Usage: m8-fixtures.sh <outdir>
set -uo pipefail
out="$1"; mkdir -p "$out"
args=""; i=1
while [ "$i" -le 5000 ]; do args="$args a$i"; i=$((i + 1)); done
jq -cn --arg c "rm -r -f ~$args" '{session_id:"probe",hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c},agent_id:"p",agent_type:"test-engineer"}' > "$out/m8-long-rm.json"
args=""; i=1
while [ "$i" -le 5000 ]; do args="$args f$i.txt"; i=$((i + 1)); done
jq -cn --arg c "rm -f$args" '{session_id:"probe",hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c},agent_id:"p",agent_type:"test-engineer"}' > "$out/m8-long-benign-rm.json"
jq -cn '{session_id:"probe",hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:""}}' > "$out/m8-empty-command.json"
jq -cn '{session_id:"probe",hook_event_name:"PreToolUse",tool_input:{command:"ls"}}' > "$out/m8-missing-tool-name.json"
wc -c "$out"/m8-*.json
