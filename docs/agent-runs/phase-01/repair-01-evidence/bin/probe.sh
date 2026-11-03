#!/usr/bin/env bash
# Probe runner (scratchpad only). Feeds synthetic PreToolUse JSON to a guard script. It never
# executes the probed command. Usage: probe.sh <guard> <project-dir> <cases.tsv> [label]
# Case line: id<TAB>expect(allow|block)<TAB>tool<TAB>agent(orchestrator|name)<TAB>value
#   Bash: value = command; Write/Read: value = path; Edit: value = path|||old|||new
#   Placeholders: @R@ project dir, @S@ scratch root, @HOME@ home, @NL@ newline.
set -uo pipefail
GUARD="$1"; R="$2"; CASES="$3"; LABEL="${4:-run}"
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair
pass=0; fail=0
printf '# guard=%s\n# project=%s\n# cases=%s\n# label=%s\n' "$GUARD" "$R" "$CASES" "$LABEL"
printf '# guard sha256=%s\n' "$(shasum -a 256 "$GUARD" | awk '{print $1}')"
printf "# guard shell=%s\n" "${GUARD_SHELL:-shebang (env bash)}"
while IFS=$'\t' read -r id expect tool agent value; do
  case "$id" in ''|'#'*) continue ;; esac
  v="${value//@R@/$R}"; v="${v//@S@/$S}"; v="${v//@HOME@/$HOME}"; v="${v//@NL@/$'\n'}"
  case "$tool" in
    Bash) ti="$(jq -cn --arg c "$v" '{command:$c}')" ;;
    Write) ti="$(jq -cn --arg p "$v" '{file_path:$p, content:"probe"}')" ;;
    Read) ti="$(jq -cn --arg p "$v" '{file_path:$p}')" ;;
    Grep) ti="$(jq -cn --arg p "$v" '{pattern:"PROBE", path:$p}')" ;;
    Edit) p="${v%%|||*}"; rest="${v#*|||}"; o="${rest%%|||*}"; n="${rest#*|||}"
          ti="$(jq -cn --arg p "$p" --arg o "$o" --arg n "$n" '{file_path:$p, old_string:$o, new_string:$n}')" ;;
    RAW) ti="" ;;
    *) echo "bad tool $tool"; continue ;;
  esac
  if [ "$tool" = "RAW" ]; then
    payload="$v"
  elif [ "$agent" = "orchestrator" ]; then
    payload="$(jq -cn --arg t "$tool" --argjson i "$ti" --arg cwd "$R" '{session_id:"probe",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:$t,tool_input:$i}')"
  else
    payload="$(jq -cn --arg t "$tool" --argjson i "$ti" --arg a "$agent" --arg cwd "$R" '{session_id:"probe",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:$t,tool_input:$i,agent_id:"probe-agent",agent_type:$a}')"
  fi
  err="$(printf '%s' "$payload" | CLAUDE_PROJECT_DIR="$R" ${GUARD_SHELL:-} "$GUARD" 2>&1 >/dev/null)"; rc=$?
  if [ "$rc" -eq 0 ]; then got=allow; elif [ "$rc" -eq 2 ]; then got=block; else got="error$rc"; fi
  if [ "$got" = "$expect" ]; then res=PASS; pass=$((pass+1)); else res=FAIL; fail=$((fail+1)); fi
  first="$(printf '%s' "$err" | head -1 | cut -c1-220)"
  printf '%s\t%s\texpect=%s\tgot=%s(exit %s)\t%s\t%s\t%s\n' "$res" "$id" "$expect" "$got" "$rc" "$tool/$agent" "$(printf '%s' "$value" | cut -c1-120)" "$first"
done < "$CASES"
printf '# SUMMARY %s: %s pass, %s fail\n' "$LABEL" "$pass" "$fail"
