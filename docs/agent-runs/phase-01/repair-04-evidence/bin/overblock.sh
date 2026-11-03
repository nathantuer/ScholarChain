#!/usr/bin/env bash
# Over-block check against the INSTALLED guard at the real repository root. Pipes JSON only;
# no command is executed and no file is written.
set -u
R=/Users/nathan.t/ScholarChain
G="$R/.claude/hooks/guard-dangerous.sh"
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair-04
bashcase() { # agent command
  local j
  if [ "$1" = orchestrator ]; then
    j="$(jq -cn --arg c "$2" --arg cwd "$R" '{session_id:"o",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c}}')"
  else
    j="$(jq -cn --arg c "$2" --arg cwd "$R" --arg a "$1" '{session_id:"o",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c},agent_id:"x",agent_type:$a}')"
  fi
  printf '%s' "$j" | CLAUDE_PROJECT_DIR="$R" "$G" >/dev/null 2>&1
  printf 'Bash  %-16s exit=%s  %s\n' "$1" "$?" "$(printf '%s' "$2" | tr '\n' '~')"
}
for a in orchestrator factory-engineer; do
  bashcase $a 'git status'
  bashcase $a 'git diff'
  bashcase $a 'git log --oneline'
  bashcase $a "$(cat "$S/fixtures/k-multiline.txt")"
  bashcase $a "$(cat "$S/fixtures/k-multiline2.txt")"
  bashcase $a 'bash -n .claude/hooks/guard-dangerous.sh'
done
"$S/bin/probe-write.sh" "$G" documentation-engineer "docs/architecture.md" "$R"
"$S/bin/probe-write.sh" "$G" domain-engineer "modules/core/src/main/scala/scholarchain/core/A.scala" "$R"
"$S/bin/probe-write.sh" "$G" entity-resolution-engineer "modules/entity-resolution/src/main/scala/Match.scala" "$R"
"$S/bin/probe-write.sh" "$G" orchestrator "docs/agent-runs/phase-01/repair-04.md" "$R"
