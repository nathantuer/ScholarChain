#!/usr/bin/env bash
# ScholarChain agent-system validator: the repository's safe agent-validation command.
#
# Standalone:  .claude/hooks/validate-agent-files.sh        (from the repository root)
# Hook:        wired as a SessionStart hook in .claude/settings.json, so every new, resumed, or
#              cleared session starts with a validation summary in context. SessionStart hooks
#              cannot block; a failure is shown to the session and the human.
# Read-only:   this script never modifies any file.
#
# Checks:
#   1. Every .claude/agents/*.md has YAML frontmatter with name, description, and an explicit,
#      non-empty tools field; name matches the file name; names are unique; no wildcard tools.
#   2. The roster is exactly the 18 agents of authority matrix v1 (D1).
#   3. Each agent's tools equal the matrix v1 Section 2 tool fence (order-insensitive), including
#      the exact MCP tools granted by P10.
#   4. Reviewer fence: code-reviewer has no Write, Edit, NotebookEdit, Bash, or MCP tool.
#   5. Every MCP tool named by an agent refers to a server defined in .mcp.json.
#   6. .claude/settings.json and .mcp.json parse as JSON.
#   7. Every hook script is executable and passes bash -n (and shellcheck when installed).
#   8. Every hook command referenced in settings exists and is executable; every hook script in
#      .claude/hooks is referenced by settings, except the one standalone self-test
#      (guard-selftest.sh), which must instead be documented in docs/agents.md.
#   9. Floor wiring is present: PreToolUse guard, PostToolUse formatter, Stop and SubagentStop
#      test hook, and the required deny rules.
#  10. The five required commands exist and each names an agent that exists.
# Exit 0 when every check passes; exit 1 with actionable messages otherwise.
# Bash 3.2 compatible. Strict mode: -u and pipefail (no -e: each check reports and continues).

set -uo pipefail

ROOT="${CLAUDE_PROJECT_DIR:-}"
if [ -z "$ROOT" ]; then
  ROOT="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
fi
cd "$ROOT" || { echo "validate-agent-files: cannot cd to $ROOT"; exit 1; }

# When run as a hook, stdin carries JSON. Read its first line and remember hook mode: in hook mode the script
# always exits 0 so that Claude Code adds the full report (including any FAIL lines) to the
# session context; standalone runs exit 1 on failure.
# The read is bounded (2 s) so a standalone run with an open, silent stdin never hangs.
HOOK_MODE=0
STDIN_JSON=""
if [ ! -t 0 ]; then
  IFS= read -r -t 2 STDIN_JSON 2>/dev/null || true
  case "$STDIN_JSON" in *hook_event_name*) HOOK_MODE=1 ;; esac
fi

ERRORS=0
NOTES=0
# Standalone scripts in .claude/hooks that are not hooks (not wired in settings.json).
STANDALONE=".claude/hooks/guard-selftest.sh"
err()  { ERRORS=$((ERRORS + 1)); printf 'FAIL: %s\n' "$1"; }
note() { NOTES=$((NOTES + 1)); printf 'NOTE: %s\n' "$1"; }
ok()   { printf 'ok:   %s\n' "$1"; }

if ! command -v jq >/dev/null 2>&1; then
  echo "FAIL: jq is required (brew install jq)"; exit 1
fi

AWSAPI="mcp__aws-api__call_aws,mcp__aws-api__suggest_aws_commands"
AWSDOCS="mcp__aws-docs__search_documentation,mcp__aws-docs__read_documentation,mcp__aws-docs__read_sections,mcp__aws-docs__recommend,mcp__aws-docs__search_table"
TF="mcp__terraform__search_providers,mcp__terraform__get_provider_details,mcp__terraform__get_latest_provider_version,mcp__terraform__get_provider_capabilities,mcp__terraform__search_modules,mcp__terraform__get_module_details,mcp__terraform__get_latest_module_version,mcp__terraform__search_policies,mcp__terraform__get_policy_details"
BASE="Read,Grep,Glob,Write,Edit,Bash"

expected_tools() {
  case "$1" in
    factory-engineer|build-engineer|domain-engineer|hadoop-engineer|entity-resolution-engineer|spark-engineer|service-engineer|test-engineer|experiment-engineer|documentation-engineer) echo "$BASE" ;;
    dataset-engineer) echo "$BASE,WebFetch" ;;
    storage-engineer|rag-engineer) echo "$BASE,$AWSDOCS" ;;
    code-reviewer) echo "Read,Grep,Glob" ;;
    infra-engineer) echo "$BASE,$AWSAPI,$TF,$AWSDOCS" ;;
    deploy-engineer) echo "Read,Grep,Glob,Bash,Write,$AWSAPI" ;;
    incident-responder) echo "$BASE,$AWSAPI" ;;
    dependency-updater) echo "Read,Grep,Glob,Edit,Bash" ;;
    *) echo "" ;;
  esac
}
ROSTER="factory-engineer build-engineer domain-engineer dataset-engineer hadoop-engineer entity-resolution-engineer spark-engineer storage-engineer rag-engineer service-engineer test-engineer code-reviewer infra-engineer deploy-engineer experiment-engineer documentation-engineer incident-responder dependency-updater"

normset() { printf '%s' "$1" | tr ',' '\n' | sed 's/^[[:space:]]*//; s/[[:space:]]*$//' | sed '/^$/d' | LC_ALL=C sort; }

# Frontmatter field from the first --- block. Strips one level of surrounding quotes.
fm_field() { # $1 file, $2 field
  awk -v k="$2" '
    NR==1 && $0!="---" { exit }
    NR>1 && $0=="---" { exit }
    NR>1 { if (index($0, k":")==1) { v=substr($0, length(k)+2); sub(/^[ \t]+/, "", v); print v; exit } }
  ' "$1" | sed -E 's/^"(.*)"$/\1/; s/^'"'"'(.*)'"'"'$/\1/'
}

MCP_SERVERS=""
if [ -f .mcp.json ] && jq -e . .mcp.json >/dev/null 2>&1; then
  MCP_SERVERS=" $(jq -r '.mcpServers | keys[]' .mcp.json | tr '\n' ' ') "
fi

# ---- 1-5: agent files ---------------------------------------------------------------------
echo "== Agent files"
SEEN=" "
for f in .claude/agents/*.md; do
  [ -e "$f" ] || { err "no agent files in .claude/agents"; break; }
  base="$(basename "$f" .md)"
  if [ "$(head -1 "$f")" != "---" ]; then err "$f: missing YAML frontmatter (first line must be ---)"; continue; fi
  name="$(fm_field "$f" name)"
  desc="$(fm_field "$f" description)"
  tools="$(fm_field "$f" tools)"
  [ -z "$name" ] && err "$f: frontmatter has no name"
  [ -z "$desc" ] && err "$f: frontmatter has no description"
  [ -n "$name" ] && [ "$name" != "$base" ] && err "$f: name '$name' does not match file name '$base'"
  case "$SEEN" in *" $name "*) err "$f: duplicate agent name '$name'" ;; esac
  SEEN="$SEEN$name "
  if [ -z "$tools" ]; then err "$f: frontmatter has no explicit tools field (an omitted tools field inherits everything and is forbidden)"; continue; fi
  case "$tools" in *"*"*) err "$f: wildcard in tools ($tools)" ;; esac
  case " $ROSTER " in
    *" $name "*) ;;
    *) err "$f: agent '$name' is not in the ratified roster (matrix v1, D1)"; continue ;;
  esac
  want="$(normset "$(expected_tools "$name")")"
  have="$(normset "$tools")"
  if [ "$want" != "$have" ]; then
    err "$f: tools differ from matrix v1 Section 2. Missing: [$(comm -23 <(printf '%s\n' "$want") <(printf '%s\n' "$have") | tr '\n' ' ')] Extra: [$(comm -13 <(printf '%s\n' "$want") <(printf '%s\n' "$have") | tr '\n' ' ')]"
  else
    ok "$name: frontmatter valid; tools match matrix ($(printf '%s\n' "$have" | wc -l | tr -d ' ') tools)"
  fi
  if [ "$name" = "code-reviewer" ]; then
    if printf '%s\n' "$have" | grep -Eq '^(Write|Edit|NotebookEdit|MultiEdit|Bash|mcp__.*)$'; then
      err "code-reviewer has a write-capable or MCP tool; reviewer fence violated"
    else
      ok "reviewer fence: code-reviewer has only read-only tools"
    fi
  fi
  for t in $(printf '%s\n' "$have" | grep '^mcp__' || true); do
    srv="${t#mcp__}"; srv="${srv%%__*}"
    case "$MCP_SERVERS" in *" $srv "*) ;; *) err "$f: tool $t refers to MCP server '$srv', which is not defined in .mcp.json" ;; esac
  done
done
for a in $ROSTER; do
  case "$SEEN" in *" $a "*) ;; *) err "required agent '$a' is missing (.claude/agents/$a.md)" ;; esac
done

# ---- 6: JSON ------------------------------------------------------------------------------
echo "== JSON"
for j in .claude/settings.json .mcp.json; do
  if [ ! -f "$j" ]; then err "$j is missing"; continue; fi
  if jq -e . "$j" >/dev/null 2>&1; then ok "$j parses as JSON"; else err "$j is not valid JSON: $(jq . "$j" 2>&1 | head -1)"; fi
done
for srv in $MCP_SERVERS; do
  used=0
  for f in .claude/agents/*.md; do grep -q "mcp__${srv}__" "$f" && used=1; done
  [ "$used" -eq 0 ] && note ".mcp.json server '$srv' is granted to no agent (expected for github under matrix v1 P10; documented in docs/agents.md)"
done

# ---- 7: hook scripts ----------------------------------------------------------------------
echo "== Hook scripts"
HAVE_SC=0; command -v shellcheck >/dev/null 2>&1 && HAVE_SC=1
[ "$HAVE_SC" -eq 0 ] && note "shellcheck is not installed; only bash -n was run"
for h in .claude/hooks/*.sh; do
  [ -e "$h" ] || { err "no hook scripts in .claude/hooks"; break; }
  [ -x "$h" ] && ok "$h is executable" || err "$h is not executable (chmod +x $h)"
  if bn="$(bash -n "$h" 2>&1)"; then ok "$h passes bash -n"; else err "$h fails bash -n: $(printf '%s' "$bn" | head -1)"; fi
  if [ "$HAVE_SC" -eq 1 ]; then
    if shellcheck -S warning "$h" >/dev/null 2>&1; then ok "$h passes shellcheck"; else err "$h has shellcheck warnings (run shellcheck $h)"; fi
  fi
done

# ---- 8-9: settings wiring -----------------------------------------------------------------
echo "== Settings wiring"
if jq -e . .claude/settings.json >/dev/null 2>&1; then
  REFS="$(jq -r '.hooks // {} | to_entries[] | .value[] | .hooks[] | .command' .claude/settings.json | grep -oE '\.claude/hooks/[A-Za-z0-9_.-]+' | sort -u)"
  for r in $REFS; do
    if [ -x "$r" ]; then ok "settings references $r (exists, executable)"; else err "settings references $r, which is missing or not executable"; fi
  done
  for h in .claude/hooks/*.sh; do
    case " $STANDALONE " in
      *" $h "*)
        grep -q "$h" docs/agents.md 2>/dev/null && ok "$h is a standalone self-test, documented in docs/agents.md" || err "$h is a standalone script but is not documented in docs/agents.md (orphan)"
        continue ;;
    esac
    printf '%s\n' "$REFS" | grep -qx "$h" || err "$h is not referenced by .claude/settings.json (orphan hook)"
  done
  ev_has() { jq -e --arg e "$1" --arg s "$2" '.hooks[$e] // [] | map(.hooks[] | .command) | any(contains($s))' .claude/settings.json >/dev/null 2>&1; }
  ev_has PreToolUse guard-dangerous.sh && ok "PreToolUse guard wired" || err "PreToolUse guard-dangerous.sh is not wired (floor invariant 1)"
  ev_has PostToolUse format-scala.sh && ok "PostToolUse formatter wired" || err "PostToolUse format-scala.sh is not wired (floor invariant 3)"
  ev_has Stop verify-tests-ran.sh && ok "Stop test hook wired" || err "Stop verify-tests-ran.sh is not wired (floor invariant 2, D4)"
  ev_has SubagentStop verify-tests-ran.sh && ok "SubagentStop test hook wired" || err "SubagentStop verify-tests-ran.sh is not wired (D4)"
  for rule in 'Read(./.env)' 'Read(./.env.*)' 'Read(**/secrets/**)' 'Read(**/*.pem)' 'Read(**/*.key)' 'Read(~/.aws/credentials)' \
              'Write(./.claude/.last-test-run)' 'Edit(./.claude/.last-test-run)' \
              'Bash(terraform apply *)' 'Bash(terraform destroy *)' 'Bash(git push --force *)' 'Bash(git push -f *)' \
              'Bash(aws s3 rb *)' 'Bash(aws s3 rm *)' 'Bash(aws dynamodb delete-table *)' 'Bash(aws neptune delete-db-cluster *)' \
              'Bash(aws s3vectors delete-vector-bucket *)' 'Bash(aws ecr delete-repository *)' 'Bash(aws kms schedule-key-deletion *)' \
              'Bash(aws emr terminate-clusters *)'; do
    if jq -e --arg r "$rule" '.permissions.deny // [] | index($r) != null' .claude/settings.json >/dev/null 2>&1; then :; else err "settings deny list lacks required rule $rule"; fi
  done
  ok "required deny rules checked"
  [ "$(jq -r '.permissions.disableBypassPermissionsMode // empty' .claude/settings.json)" = "disable" ] && ok "bypassPermissions mode disabled" || err "permissions.disableBypassPermissionsMode must be \"disable\""
fi

# ---- 10: commands -------------------------------------------------------------------------
echo "== Commands"
for c in deploy rollback incident run-pipeline experiment; do
  f=".claude/commands/$c.md"
  if [ ! -f "$f" ]; then err "required command $f is missing"; continue; fi
  named=0
  for a in $ROSTER; do grep -q "$a" "$f" && named=1; done
  [ "$named" -eq 1 ] && ok "$f names a roster agent" || err "$f does not name a responsible agent"
  grep -q '\$ARGUMENTS' "$f" && ok "$f takes one-run details through \$ARGUMENTS" || err "$f does not use \$ARGUMENTS for one-run details"
done

echo "== Summary: $ERRORS failure(s), $NOTES note(s)"
if [ "$ERRORS" -ne 0 ] && [ "$HOOK_MODE" -eq 1 ]; then
  echo "AGENT SYSTEM VALIDATION FAILED. Do not start phase work; report the failures to the human and route repairs to factory-engineer."
  exit 0
fi
[ "$ERRORS" -eq 0 ] && exit 0 || exit 1
