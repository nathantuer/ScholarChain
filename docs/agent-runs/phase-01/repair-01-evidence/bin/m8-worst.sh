#!/usr/bin/env bash
# Near-cap worst-case payloads (JSON only; nothing executed). Usage: m8-worst.sh <outdir>
set -uo pipefail
out="$1"; mkdir -p "$out"
mk() { # $1 name, $2 unit, $3 cap
  local s="" ; while [ "${#s}" -lt "$3" ]; do s="$s$2"; done
  s="${s:0:$3}"
  jq -cn --arg c "$s" '{session_id:"probe",hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c},agent_id:"p",agent_type:"test-engineer"}' > "$out/$1.json"
}
mk w1-git-push-segments 'git push origin main; ' 65000
mk w2-git-log-segments 'git log --oneline; ' 65000
mk w3-glob-words 'ls src/*.scala .c*/x ' 65000
mk w4-rm-lines 'rm -r build/a; ' 65000
mk w5-json-tool 'python3 -m json.tool a.json; ' 65000
mk w6-over-cap 'echo hello; ' 70000
wc -c "$out"/w*.json
