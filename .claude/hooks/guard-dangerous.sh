#!/usr/bin/env bash
# ScholarChain PreToolUse guard (floor invariants 1, 4, 5, 6, 7 and matrix P4, P8, P10, D2, D4).
# Floor 7 is enforced as "every git push is human-only" for every identity (repair B01).
#
# Wired in .claude/settings.json as a PreToolUse hook with matcher "*", so it sees every tool call.
# Input: Claude Code hook JSON on stdin (session_id, cwd, tool_name, tool_input, and, when the call
# originates in a subagent, agent_id and agent_type).
# Output: exit 0 = allow (normal permission rules still apply); exit 2 = block, reason on stderr.
#
# Fail-closed: any internal error, missing jq, or unparsable input exits 2 (block). Exit 1 would be a
# non-blocking error in Claude Code, i.e. fail-open, so this script never exits 1 on purpose.
#
# Strict mode: -u and pipefail are on. -e is deliberately off because grep's "no match" status is
# the normal case here; the EXIT trap converts every unexpected status into a block instead.
#
# Bash 3.2 compatible (macOS /bin/bash): no associative arrays, no ${var,,}.

set -uo pipefail

trap 'rc=$?; if [ "$rc" -ne 0 ] && [ "$rc" -ne 2 ]; then echo "BLOCKED by guard-dangerous.sh: internal guard error (status $rc); failing closed. Route: report BLOCKED-ON factory-engineer with this message." >&2; exit 2; fi' EXIT

block() {
  # $1 = reason, $2 = correct route
  printf 'BLOCKED by guard-dangerous.sh: %s\nRoute: %s\nThis is executable policy (CLAUDE.md, docs/agents.md). Do not retry with a rephrased command; report BLOCKED-ON with this message instead.\n' "$1" "$2" >&2
  exit 2
}

if ! command -v jq >/dev/null 2>&1; then
  block "jq is not installed, so the guard cannot parse tool input" "human installs jq (brew install jq), then restarts Claude Code"
fi

INPUT="$(cat)"
if ! printf '%s' "$INPUT" | jq -e . >/dev/null 2>&1; then
  block "hook input is not valid JSON" "report BLOCKED-ON factory-engineer"
fi

jget() { printf '%s' "$INPUT" | jq -r "$1 // empty" 2>/dev/null || true; }

TOOL="$(jget '.tool_name')"
AGENT_ID="$(jget '.agent_id')"
AGENT_TYPE="$(jget '.agent_type')"
CWD="$(jget '.cwd')"

# ---------------------------------------------------------------------------------------------
# Identity (P4). agent_id is present only inside a subagent; agent_type names the subagent, or the
# main-thread agent of a session started with --agent. No agent_id and no agent_type = orchestrator.
# ---------------------------------------------------------------------------------------------
KNOWN_AGENTS=" factory-engineer build-engineer domain-engineer dataset-engineer hadoop-engineer entity-resolution-engineer spark-engineer storage-engineer rag-engineer service-engineer test-engineer code-reviewer infra-engineer deploy-engineer experiment-engineer documentation-engineer incident-responder dependency-updater "
if [ -z "$AGENT_ID" ] && [ -z "$AGENT_TYPE" ]; then
  IDENTITY="orchestrator"
elif [ -n "$AGENT_TYPE" ]; then
  case "$KNOWN_AGENTS" in
    *" $AGENT_TYPE "*) IDENTITY="$AGENT_TYPE" ;;
    *) IDENTITY="unknown:$AGENT_TYPE" ;;
  esac
else
  IDENTITY="unknown:no-agent-type"
fi

# ---------------------------------------------------------------------------------------------
# Repository root and path helpers
# ---------------------------------------------------------------------------------------------
ROOT="${CLAUDE_PROJECT_DIR:-}"
if [ -z "$ROOT" ]; then
  if [ -n "$CWD" ] && [ -d "$CWD" ]; then
    ROOT="$(cd "$CWD" && git rev-parse --show-toplevel 2>/dev/null || printf '%s' "$CWD")"
  else
    ROOT="$(pwd)"
  fi
fi
ROOT="${ROOT%/}"
ROOT_PHYS="$(cd "$ROOT" 2>/dev/null && pwd -P || printf '%s' "$ROOT")"

lower() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]'; }
ROOT_LC="$(lower "$ROOT")"
ROOT_PHYS_LC="$(lower "$ROOT_PHYS")"
HOME_LC="$(lower "${HOME:-/nonexistent-home}")"

# Run a command with case-insensitive `case` matching (APFS and NTFS are case-insensitive, so
# docs/AGENTS.md is docs/agents.md on disk). Bash 3.2 supports nocasematch.
ci() { local r; shopt -s nocasematch; "$@"; r=$?; shopt -u nocasematch; return "$r"; }

# Canonicalize an absolute path: squeeze repeated "/", drop "/./", and resolve symlinks of the
# deepest existing directory (pwd -P), plus a symlinked final component. pwd -P does NOT normalise
# letter case: on APFS it keeps the case as typed. ASCII letter-case aliases are handled by the
# nocasematch checks in the Write dispatch; paths with non-ASCII bytes are blocked there outright.
canon_path() {
  local p="$1" head tail t hops=0
  while :; do
    while :; do case "$p" in *//*) p="${p%%//*}/${p#*//}" ;; *) break ;; esac; done
    while :; do case "$p" in */./*) p="${p%%/./*}/${p#*/./}" ;; */.) p="${p%/.}" ;; *) break ;; esac; done
    head="$p"; tail=""
    while [ -n "$head" ] && [ ! -d "$head" ]; do
      tail="/${head##*/}$tail"; head="${head%/*}"
    done
    [ -z "$head" ] && head="/"
    head="$(cd "$head" 2>/dev/null && pwd -P || printf '%s' "$head")"
    p="${head%/}$tail"
    if [ -L "$p" ] && [ "$hops" -lt 20 ]; then
      t="$(readlink "$p" 2>/dev/null || true)"
      case "$t" in "") break ;; /*) p="$t" ;; *) p="${p%/*}/$t" ;; esac
      hops=$((hops + 1))
      continue
    fi
    break
  done
  printf '%s' "$p"
}

# Convert a tool path to a repository-relative path. Prints "OUTSIDE:<abs>" when outside the repo.
relpath() {
  local p="$1"
  case "$p" in
    /*) ;;
    *) p="${CWD:-$ROOT}/$p" ;;
  esac
  p="$(canon_path "$p")"
  case "$p" in
    "$ROOT"/*) printf '%s' "${p#"$ROOT"/}" ;;
    "$ROOT_PHYS"/*) printf '%s' "${p#"$ROOT_PHYS"/}" ;;
    "$ROOT"|"$ROOT_PHYS") printf '%s' "." ;;
    /private"$ROOT"/*) printf '%s' "${p#/private"$ROOT"/}" ;;
    *) printf 'OUTSIDE:%s' "$p" ;;
  esac
}

# ---------------------------------------------------------------------------------------------
# Secret-path detection (floor invariant 4). Used for Read/Grep/Glob paths and Bash/MCP text.
# ---------------------------------------------------------------------------------------------
# A backtick counts as a delimiter around .env* and secrets/ (Phase 2 closeout: `cat .env` inside
# backtick substitution was not matched before).
SECRET_RE='(^|[[:space:]/=:@<>"'"'"'(`])\.env[a-z0-9_.-]*($|[[:space:];&|)<>"'"'"'/`])|\.terraform\.d/credentials|credentials\.tfrc\.json|\.terraformrc|\.config/gh/hosts\.yml|\.kube/config|(^|[[:space:]/=:"'"'"'(`])secrets?/|\.pem($|[^a-z0-9])|\.key($|[^a-z0-9_-])|id_rsa|id_dsa|id_ecdsa|id_ed25519|\.aws/credentials|\.aws/sso|\.ssh/|\.netrc|\.git-credentials|credentials\.json|\.p12($|[^a-z0-9])|\.pfx($|[^a-z0-9])|\.jks($|[^a-z0-9])|\.keystore($|[^a-z0-9])|\.tfstate|\.docker/config\.json|\.npmrc|\.pypirc'

is_secret_path() {
  printf '%s\n' "$(lower "$1")" | grep -Eq -- "$SECRET_RE"
}

# Phase 2 closeout B1: returns 0 only when raw command text $1 is exactly one plain
# `git check-ignore [OPTION...] [--] PATH...`. git check-ignore matches path NAMES against ignore
# rules; it does not open the named files. It is the only exemption from the Bash secret-path TEXT
# check, and it is deliberately narrow:
#  - only ASCII letters, digits, spaces and . _ / + - are allowed anywhere in the command, so no
#    quotes, $, backticks, ; & | < > ( ) * ? [ { ~ = \ # or newlines: no second command, pipe,
#    redirection, substitution, glob, or variable can appear;
#  - the first two words are literally `git check-ignore`, so no git global option (-c, -C,
#    --git-dir, --config-env, ...) and no environment prefix (GIT_DIR=...) can appear;
#  - options before `--` must be exactly one of -v --verbose -n --non-matching --no-index -q
#    --quiet; any other option (including --stdin, -z, bundled short options, and git's abbreviated
#    long options such as --std) disqualifies the command;
#  - at least one path is required.
# Read, Grep and Glob secret denial and every other check in check_command_text are unchanged.
plain_check_ignore() {
  local c="$1" tok endopts=0 n=0 rest
  # The trailing sentinel "x" keeps $(...) from stripping a newline, the one character that would
  # otherwise vanish from the leftover set.
  rest="$(printf '%s' "$c" | LC_ALL=C tr -d 'A-Za-z0-9 ._/+-'; printf 'x')"
  [ "$rest" = "x" ] || return 1
  set -f
  # shellcheck disable=SC2086  # deliberate word splitting; only spaces can separate words here
  set -- $c
  set +f
  [ "$#" -ge 3 ] && [ "$1" = "git" ] && [ "$2" = "check-ignore" ] || return 1
  shift 2
  for tok in "$@"; do
    if [ "$endopts" -eq 0 ]; then
      case "$tok" in
        --) endopts=1; continue ;;
        -v|--verbose|-n|--non-matching|--no-index|-q|--quiet) continue ;;
        -*) return 1 ;;
      esac
    fi
    n=$((n + 1))
  done
  [ "$n" -ge 1 ]
}

# ---------------------------------------------------------------------------------------------
# Ownership map (matrix v1 Section 2, P5, P6, P13). Patterns are repository-relative.
# In `case`, * also matches "/", so "dir/*" means dir/** ; single-level entries are checked with
# single_level().
# ---------------------------------------------------------------------------------------------
single_level() { # $1 rel, $2 prefix ending in /
  local rest="${1#"$2"}"
  case "$rest" in */*) return 1 ;; *) return 0 ;; esac
}

is_ledger() {
  case "$1" in
    project/Versions.scala|project/plugins.sbt|project/build.properties) return 0 ;;
  esac
  return 1
}

is_gold_labels() {
  case "$1" in
    modules/entity-resolution/*/gold-set/labels/*|modules/entity-resolution/gold-set/labels/*) return 0 ;;
  esac
  return 1
}

is_constitutional() {
  case "$1" in
    CLAUDE.md|docs/agents.md|.claude/settings.json|.mcp.json) return 0 ;;
    .claude/agents/*) single_level "$1" ".claude/agents/" && return 0 ;;
    .claude/hooks/*) single_level "$1" ".claude/hooks/" && return 0 ;;
    .claude/commands/*) single_level "$1" ".claude/commands/" && return 0 ;;
  esac
  return 1
}

# Returns 0 if identity $1 owns rel path $2.
owns() {
  local who="$1" rel="$2"
  case "$who" in
    factory-engineer)
      is_constitutional "$rel" && return 0 ;;
    build-engineer)
      case "$rel" in
        build.sbt|.scalafmt.conf|.gitignore) return 0 ;;
        docker-compose*.yml|docker-compose*.yaml|compose*.yml|compose*.yaml)
          case "$rel" in */*) return 1 ;; esac; return 0 ;;
        docker/*) return 0 ;;
        project/*) single_level "$rel" "project/" && return 0 ;;
      esac ;;
    domain-engineer)
      case "$rel" in modules/core/*) return 0 ;; esac ;;
    dataset-engineer)
      case "$rel" in datasets/*) return 0 ;; esac ;;
    hadoop-engineer)
      case "$rel" in modules/hadoop/*) return 0 ;; esac ;;
    entity-resolution-engineer)
      case "$rel" in modules/entity-resolution/*) is_gold_labels "$rel" || return 0 ;; esac ;;
    spark-engineer)
      case "$rel" in modules/spark/*) return 0 ;; esac ;;
    storage-engineer)
      case "$rel" in modules/storage/*) return 0 ;; esac ;;
    rag-engineer)
      case "$rel" in modules/rag/*|prompts/runtime/*|prompts/schemas/*) return 0 ;; esac ;;
    service-engineer)
      case "$rel" in modules/services/*) return 0 ;; esac ;;
    test-engineer)
      case "$rel" in tests/*) return 0 ;; esac ;;
    infra-engineer)
      case "$rel" in infra/terraform/*|scripts/*|.github/workflows/*) return 0 ;; esac ;;
    deploy-engineer)
      case "$rel" in releases/*) return 0 ;; esac ;;
    experiment-engineer)
      case "$rel" in experiments/*|load-tests/*) return 0 ;; esac ;;
    documentation-engineer)
      case "$rel" in
        docs/agents.md|docs/agent-runs/*|docs/incidents/*) return 1 ;;
        README.md|docs/*|reports/*) return 0 ;;
      esac ;;
    incident-responder)
      case "$rel" in docs/incidents/*) return 0 ;; esac ;;
    dependency-updater)
      is_ledger "$rel" && return 0 ;;
    orchestrator)
      # The orchestrator may assemble final reports into human-owned evidence (README, D3).
      case "$rel" in docs/agent-runs/*) return 0 ;; esac ;;
  esac
  return 1
}

owner_hint() { # best-effort name of the owner of rel path $1, from docs/agents.md
  local rel="$1" a
  if is_gold_labels "$rel"; then printf 'the human (gold-set labels, P13)'; return; fi
  case "$rel" in
    docs/agent-runs/*) printf 'the human (D3); the orchestrator may only assemble reports there'; return ;;
    .claude/.last-test-run) printf 'nobody: written only by the build task markTestRun after tests pass (D4)'; return ;;
    .claude/settings.local.json) printf 'nobody: unowned and gitignored (P13)'; return ;;
  esac
  for a in factory-engineer build-engineer domain-engineer dataset-engineer hadoop-engineer entity-resolution-engineer spark-engineer storage-engineer rag-engineer service-engineer test-engineer infra-engineer deploy-engineer experiment-engineer documentation-engineer incident-responder; do
    if owns "$a" "$rel"; then
      if is_ledger "$rel"; then printf '%s (structure) or dependency-updater (version values only, P5)' "$a"; else printf '%s' "$a"; fi
      return
    fi
  done
  printf 'no agent (unmapped path): ask the human to amend the ownership map through factory-engineer'
}

# dependency-updater may change only version literals in the ledger (P5).
version_only_change() { # $1 old, $2 new
  local re='[0-9]+(\.[0-9]+)+([-+.][0-9A-Za-z.-]+)?'
  local o n
  o="$(printf '%s' "$1" | sed -E "s/$re/<V>/g")"
  n="$(printf '%s' "$2" | sed -E "s/$re/<V>/g")"
  [ "$o" = "$n" ] && [ "$1" != "$2" ]
}

# Returns 0 when a wildcard or brace word in lowercase command text $1 (quotes kept) could name the
# test marker (H3): for example .claude/.last-test-ru?, .claude/.last-{a,b}-run,
# "cd .claude && touch .l*", or "find .claude -name '*run' -exec touch {} +".
#  - An unquoted word gets shell-glob semantics: if it has a dot-leading component it is matched
#    against the marker paths. A brace group that could be a brace expansion (a comma or "..",
#    no spaces, not ${...}) is over-approximated as *.
#  - Any word, quoted or not, whose last component matches the marker's basename (as find -name
#    would) counts only when the command also names .claude, literally or by an unquoted wildcard.
# Quoted regexes and jq or ${...} braces therefore do not trigger the check on their own.
# Residual risk (reported): variables, command substitution, and scripts are not expanded.
marker_glob_hit() {
  local txt="$1" w w2 lc cand quoted dirglob=0 bn=0 claude_lit=0
  case "$txt" in *'*'*|*'?'*|*'['*|*'{'*) ;; *) return 1 ;; esac
  case "$txt" in *.claude*) claude_lit=1 ;; esac
  txt="$(printf '%s' "$txt" | sed -E 's/\$\{/$</g; s/\{[^{}[:space:]]*(,|\.\.)[^{}[:space:]]*\}/*/g; s/[;&|()<>=`]/ /g')"
  set -f
  for w in $txt; do
    quoted=0
    case "$w" in \"*|\'*) quoted=1 ;; esac
    w="${w//\"/}"; w="${w//\'/}"
    case "$w" in *'*'*|*'?'*|*'['*) ;; *) continue ;; esac
    case "$w" in '~/'*) w="$HOME_LC/${w#\~/}" ;; esac
    w2="${w%/}"; lc="${w2##*/}"
    if [ "$quoted" -eq 0 ]; then
      case "/$w2" in
        */.[!./]*)
          for cand in .claude/.last-test-run ./.claude/.last-test-run .last-test-run "$ROOT_LC/.claude/.last-test-run" "$ROOT_PHYS_LC/.claude/.last-test-run"; do
            # shellcheck disable=SC2254  # $w2 is deliberately an unquoted glob pattern
            case "$cand" in $w2) set +f; return 0 ;; esac
          done ;;
      esac
      # shellcheck disable=SC2254
      case ".claude" in $lc) case "$lc" in .*) dirglob=1 ;; esac ;; esac
    fi
    # shellcheck disable=SC2254
    case ".last-test-run" in $lc) bn=1 ;; esac
  done
  set +f
  [ "$bn" -eq 1 ] && { [ "$claude_lit" -eq 1 ] || [ "$dirglob" -eq 1 ]; }
}

# ---------------------------------------------------------------------------------------------
# Every git push is human-only (floor 7, README:382, repair B01). Identity-independent: it applies
# to the orchestrator, every roster agent, and unknown or built-in agents alike.
# ---------------------------------------------------------------------------------------------
PUSHWORD_RE='(^|[^a-z0-9_-])(push|send-pack|http-push)([^a-z0-9_-]|$)'
# git builtins: git never lets an alias shadow these, so they need no alias lookup.
GIT_BUILTINS=" add am annotate apply archive bisect blame branch bugreport bundle cat-file check-attr check-ignore check-mailmap check-ref-format checkout checkout-index cherry cherry-pick citool clean clone column commit commit-graph commit-tree config count-objects credential describe diagnose diff diff-files diff-index diff-tree difftool fetch fetch-pack filter-branch fmt-merge-msg for-each-ref for-each-repo format-patch fsck gc get-tar-commit-id grep gui hash-object help index-pack init instaweb interpret-trailers log ls-files ls-remote ls-tree mailinfo mailsplit maintenance merge merge-base merge-file merge-index merge-tree mergetool mktag mktree multi-pack-index mv name-rev notes pack-objects pack-refs patch-id prune prune-packed pull range-diff read-tree rebase reflog remote repack replace request-pull rerere reset restore rev-list rev-parse revert rm shortlog show show-branch show-index show-ref sparse-checkout stage stash status stripspace submodule switch symbolic-ref tag unpack-file unpack-objects update-index update-ref update-server-info var verify-commit verify-pack verify-tag version whatchanged worktree write-tree "

# Returns 0 when git alias $1 (as configured for the command's directory, including global config)
# expands, directly or through up to 5 nested aliases, to text that contains a push.
alias_is_push() {
  local name="$1" dir v hops=0
  dir="${CWD:-$ROOT}"; [ -d "$dir" ] || dir="$ROOT"
  while [ "$hops" -lt 5 ]; do
    case "$name" in ''|*[!a-z0-9._-]*) return 1 ;; esac
    v="$(git -C "$dir" config --get "alias.$name" 2>/dev/null || true)"
    [ -z "$v" ] && return 1
    v="$(lower "$v")"
    [[ $v =~ $PUSHWORD_RE ]] && return 0
    case "$v" in '!'*) return 1 ;; esac      # shell alias without a push word
    name="${v%%[[:space:]]*}"                # git alias: its first word may itself be an alias
    case "$GIT_BUILTINS" in *" $name "*) return 1 ;; esac
    hops=$((hops + 1))
  done
  return 0                                   # alias chain too deep to resolve: fail closed
}

# Returns 0 (and sets PUSH_WHY) when lowercase command text $1 invokes git push in any form the
# guard can see: git [global options] push|send-pack|http-push, git subtree|lfs push, the
# git-push helpers, a variable or substituted git subcommand, git fed a subcommand by xargs, a
# configured git alias that expands to a push, a push word after a variable or substituted command
# (for example $G push), or a git alias definition that contains push (git config alias.*,
# git -c alias.*=, GIT_CONFIG_* variables, --config-env). Reuses the round-1 segment splitter:
# segments split on ; & | (newlines are already joined), or the whole command is one segment when
# command substitution is present. Quotes and backslashes are stripped per word.
PUSH_WHY=""
GIT_ALIAS_LOOKUPS=0
MAX_ALIAS_LOOKUPS=24
git_push_scan() {
  local txt="$1" segs seg tok w state dyn sub
  PUSH_WHY=""
  case "$txt" in
    *'$('*|*'`'*) segs="$txt" ;;
    *) segs="$(printf '%s' "$txt" | tr ';&|' '\n\n\n')" ;;
  esac
  segs="$(printf '%s' "$segs" | tr '(){}`' '     ')"
  while IFS= read -r seg; do
    [ -z "$seg" ] && continue
    case "$seg" in
      *alias.*)
        if [[ $seg =~ $PUSHWORD_RE ]] || [[ $seg =~ config-env ]]; then
          PUSH_WHY="defines a git alias that contains push"; return 0
        fi ;;
    esac
    state=0; dyn=0; sub=""
    set -f
    for tok in $seg; do
      w="${tok//\"/}"; w="${w//\'/}"; w="${w//\\/}"
      case "$w" in
        *git-push|*git-send-pack|*git-http-push) set +f; PUSH_WHY="runs a git push helper ($w)"; return 0 ;;
      esac
      case "$state" in
        2) state=1; continue ;;                       # argument of a git global option
        3) case "$w" in
             -*) continue ;;
             push) set +f; PUSH_WHY="runs git $sub push"; return 0 ;;
             *) state=0 ;;
           esac ;;
        1) case "$w" in
             -c|-C|--git-dir|--work-tree|--namespace|--config-env|--super-prefix|--attr-source) state=2; continue ;;
             -*) continue ;;
           esac
           sub="$w"; state=0
           case "$sub" in
             push|send-pack|http-push) set +f; PUSH_WHY="runs git $sub"; return 0 ;;
             ''|*'$'*|*'*'*|*'?'*|*'['*) set +f; PUSH_WHY="runs git with a variable, substituted, or wildcard subcommand"; return 0 ;;
             subtree|lfs) state=3; continue ;;
           esac
           case "$GIT_BUILTINS" in *" $sub "*) continue ;; esac
           # Each alias lookup is a git subprocess; cap them so a long command cannot push the
           # guard past its 30 s hook timeout, which would be fail-open (M8). Over the cap: block.
           GIT_ALIAS_LOOKUPS=$((GIT_ALIAS_LOOKUPS + 1))
           if [ "$GIT_ALIAS_LOOKUPS" -gt "$MAX_ALIAS_LOOKUPS" ]; then
             set +f; PUSH_WHY="runs more than $MAX_ALIAS_LOOKUPS non-builtin git subcommands, too many to check for push aliases within the hook timeout (fail closed)"; return 0
           fi
           if alias_is_push "$sub"; then set +f; PUSH_WHY="runs git alias '$sub', which expands to a push"; return 0; fi
           continue ;;
      esac
      case "$w" in
        git|*/git) state=1; continue ;;
        push|send-pack|http-push)
          if [ "$dyn" -eq 1 ]; then set +f; PUSH_WHY="runs push through a variable or substituted command"; return 0; fi ;;
      esac
      case "$w" in *'$'*) dyn=1 ;; esac
    done
    set +f
    if [ "$state" -eq 1 ] || [ "$state" -eq 2 ]; then   # git with no visible subcommand
      case " $seg " in
        *" xargs "*|*" parallel "*) PUSH_WHY="runs git with a subcommand supplied by xargs"; return 0 ;;
      esac
    fi
  done <<EOF
$segs
EOF
  return 1
}

# ---------------------------------------------------------------------------------------------
# Command-text policy (Bash commands and every string inside MCP tool input)
# ---------------------------------------------------------------------------------------------
check_command_text() {
  local raw="$1" source="$2"
  local n sq bsnl
  # HIGH-1: bash removes every backslash-newline pair (line continuation) before it splits words,
  # so `git pu\<newline>sh` runs git push and `terraform app\<newline>ly` runs apply. Delete every
  # such pair from the raw text first, before any other normalisation, so every check below sees
  # the joined text.
  bsnl=$'\\\n'
  raw="${raw//"$bsnl"/}"
  # Lowercase, join lines, collapse whitespace. A second variant also drops quotes and
  # backslashes so that t'erraform' or "apply" cannot split a keyword.
  n="$(printf '%s' "$raw" | tr '[:upper:]' '[:lower:]' | tr '\n\t\r' '   ' | sed -E 's/[[:space:]]+/ /g')"
  sq="$(printf '%s' "$n" | tr -d "\"'\\\\")"
  # B1: a single plain `git check-ignore` of path names skips only the secret-path text check below.
  local ci_names_only=0
  if [ "$source" = "Bash command" ] && plain_check_ignore "$raw"; then ci_names_only=1; fi
  local t
  for t in "$n" "$sq"; do
    m() { printf '%s\n' "$t" | grep -Eq -- "$1"; }

    # --- Terraform apply/destroy and state mutation (floor 5, D2). Literal match anywhere, so
    #     README probe 3 `echo 'terraform destroy'` is blocked.
    if m '(^|[^a-z0-9_-])(terraform|tofu|terragrunt)([^a-z0-9_-]|$)'; then
      if m '(^|[^a-z0-9_-])(apply|destroy)([^a-z0-9_-]|$)' || m '(^|[[:space:]])-destroy([^a-z0-9_-]|$)'; then
        block "$source mentions terraform apply/destroy. Only the human executes terraform apply (D2); destroy is a human cleanup decision" "human runs the reviewed plan; infra-engineer may only fmt/validate/plan; deploy-engineer never applies (P12)"
      fi
      if m '(^|[^a-z0-9_-])state (rm|mv|push|replace-provider)([^a-z0-9_-]|$)' || m '(^|[^a-z0-9_-])(import|force-unlock|taint|untaint)([^a-z0-9_-]|$)'; then
        block "$source mutates Terraform state; no agent has state-write permission (P7)" "human, after the Phase 12 backend decision"
      fi
    fi
    if m '(^|[[:space:]])-?-auto-approve([^a-z0-9_-]|$)'; then
      block "$source contains -auto-approve; unattended infrastructure changes are forbidden (D2)" "human executes the reviewed plan"
    fi

    # --- Git destructive operations (floor 7 and dangerous-command guard)
    # Segments are split on ; & | (newlines are already joined). Every segment that contains a
    # git push is checked in full, so a later "git push" or a branch named "push" cannot hide the
    # flags (H2). With command substitution present, the whole command is one segment.
    local segs seg
    case "$t" in
      *'$('*|*'`'*) segs="$t" ;;
      *) segs="$(printf '%s' "$t" | tr ';&|' '\n\n\n')" ;;
    esac
    # Segment loops use [[ =~ ]] (no subprocess per segment), so long commands stay well inside
    # the hook timeout (M8).
    local push_re='(^|[^a-z0-9_-])git([[:space:]].*)?[[:space:]]push([[:space:]]|$)'
    local force_re='[[:space:]](--force|--force-with-lease[^[:space:]]*|--force-if-includes|--mirror|--delete|--prune)([[:space:]]|=)|[[:space:]]-[a-z]*f[a-z]*[[:space:]]|[[:space:]][+][^[:space:]]|[[:space:]]:[^[:space:]]'
    local git_re='(^|[^a-z0-9_-])git([[:space:]]|$)'
    local out_re='[[:space:]]--output([-=[:space:]]|$)'
    local fpa_re='(^|[[:space:]])(format-patch|archive)([[:space:]]|$)'
    local dash_o_re='[[:space:]]-o'
    if m '(^|[^a-z0-9_-])git([[:space:]][^;&|]*)?[[:space:]]push([[:space:]]|$)'; then
      while IFS= read -r seg; do
        [[ $seg =~ $push_re ]] || continue
        if [[ " $seg " =~ $force_re ]]; then
          block "$source is a force, mirror, delete, or +refspec git push" "human pushes; history rewrites need explicit human approval"
        fi
      done <<EOF
$segs
EOF
    fi
    # Any other git push (B01): human-only for every identity, not just force pushes.
    if m '(^|[^a-z0-9_-])git|push|send-pack|alias\.'; then
      if git_push_scan "$t"; then
        block "$source invokes git push: it $PUSH_WHY. git push is human-only; push from your own terminal" "commit locally if your role allows it, then stop; the human pushes from their own terminal outside Claude Code (README:382, floor 7, B01)"
      fi
    fi
    # git --output=<file> (log, diff, show, ...) and format-patch/archive -o write a caller-chosen
    # file, which turns auto-allowed read-only git commands into arbitrary file writes (C1).
    if m "$git_re"; then
      while IFS= read -r seg; do
        [[ $seg =~ $git_re ]] || continue
        if [[ " $seg " =~ $out_re ]] || { [[ $seg =~ $fpa_re ]] && [[ " $seg " =~ $dash_o_re ]]; }; then
          block "$source uses a git option that writes output to a file (--output, or -o on format-patch/archive)" "print to stdout instead (git diff, git log, git show without --output); file writes go through the owner's Write or Edit tool"
        fi
      done <<EOF
$segs
EOF
    fi
    # python3 -m json.tool <in> <out> writes <out>; only the one-argument (stdout) form is allowed (C1).
    if m 'json\.tool'; then
      local jw jafter jn
      while IFS= read -r seg; do
        case "$seg" in *json.tool*) ;; *) continue ;; esac
        jafter="${seg#*json.tool}"; jn=0
        set -f
        for jw in $jafter; do
          case "$jw" in '>'*|'<'*|[0-9]'>'*) break ;; -*) ;; *) jn=$((jn + 1)) ;; esac
        done
        set +f
        if [ "$jn" -ge 2 ]; then
          block "$source passes an output file to python3 -m json.tool, which writes that file" "validate with python3 -m json.tool <file> (one argument, prints to stdout)"
        fi
      done <<EOF
$segs
EOF
    fi
    if m '(^|[^a-z0-9_-])git([[:space:]][^;&|]*)?[[:space:]]reset([[:space:]][^;&|]*)?[[:space:]]--hard'; then
      block "$source runs git reset --hard, which discards work irrecoverably" "human decides; use git stash or a branch instead"
    fi
    if m '(^|[^a-z0-9_-])git([[:space:]][^;&|]*)?[[:space:]]clean([[:space:]][^;&|]*)?[[:space:]](-[a-z]*f|--force)'; then
      block "$source runs git clean with force (for example git clean -fdx)" "the human decides and runs any git clean (settings deny every git clean for agents); to see untracked files, use git status --short"
    fi

    # --- Broad recursive deletion and disk operations (dangerous-command guard)
    if m '(^|[;&|(`]|[[:space:]])(sudo[[:space:]]+)?rm[[:space:]]'; then
      local rmseg
      rmseg="$(printf '%s' "$t" | tr ';&|' '\n\n\n' | grep -E '(^|[[:space:]]|\()(sudo[[:space:]]+)?rm[[:space:]]' || true)"
      if [ -n "$rmseg" ]; then
        local line rec tok broad
        while IFS= read -r line; do
          rec=0; broad=0
          set -f
          for tok in $line; do
            case "$tok" in
              --recursive|-r*|-[a-z]*r*) rec=1 ;;
            esac
          done
          for tok in $line; do
            case "$tok" in
              rm|sudo|-*) ;;
              /|/\*|\~|\~/|\~/\*|\~/*|.|./|..|../|\*|./\*|.\*|\$*|*\$*|*\**) broad=1 ;;
              .git|.git/|./.git|./.git/|.claude|.claude/|./.claude|./.claude/) broad=1 ;;
              modules|modules/|datasets|datasets/|infra|infra/|docs|docs/|project|project/|tests|tests/|experiments|experiments/|releases|releases/|reports|reports/|scripts|scripts/|prompts|prompts/|load-tests|load-tests/) broad=1 ;;
              ./modules|./modules/|./datasets|./datasets/|./infra|./infra/|./docs|./docs/|./tests|./tests/|./experiments|./experiments/|./releases|./releases/) broad=1 ;;
              /*) case "$tok" in /*/*/*/*) ;; *) broad=1 ;; esac ;;
            esac
            # $t is already lowercase; ROOT_LC is computed once (no subprocess per token, M8).
            if [ "$tok" = "$ROOT_LC" ] || [ "$tok" = "$ROOT_LC/" ]; then broad=1; fi
          done
          set +f
          if [ "$rec" -eq 1 ] && [ "$broad" -eq 1 ]; then
            block "$source is a recursive rm on a broad, wildcard, variable, or top-level path" "the owning agent deletes specific files it owns; broad deletion needs the human"
          fi
        done <<EOF
$rmseg
EOF
      fi
    fi
    if m '(^|[^a-z0-9_-])find[[:space:]].*(-delete|-exec[[:space:]]+rm)'; then
      block "$source deletes files through find -delete or -exec rm" "the owning agent deletes specific files it owns; broad deletion needs the human"
    fi
    if m '(^|[^a-z0-9_-])(mkfs[a-z0-9.]*|newfs[a-z0-9_]*|fdisk|wipefs|shred)([[:space:]]|$)' || m '(^|[^a-z0-9_-])dd[[:space:]].*of=/dev/' || m 'diskutil[[:space:]]+(erase|zero|secureerase|partition|reformat|apfs[[:space:]]+delete)' || m '>[[:space:]]*/dev/(sd|disk|nvme|rdisk)'; then
      block "$source is a disk, format, or raw-device operation" "human only"
    fi

    # --- AWS destructive, capacity, and security operations (floor 6, P8)
    # --- Destructive graph-query and HTTP DELETE operations (README "database ... Neptune ...
    #     vector-index commands", M6). Query text such as DETACH DELETE, drop(), or SPARQL CLEAR
    #     sent to Neptune by any client, and HTTP DELETE through curl, awscurl, or wget.
    if m '(neptune-graph|neptunedata|neptune-db|gremlin|cypher|sparql|:8182)' && m '(^|[^a-z0-9_])(drop|delete|clear)([^a-z0-9_]|$)'; then
      block "$source sends a destructive graph query (DELETE, drop(), or CLEAR) to Neptune" "human approves data destruction; incident-responder never repairs destructively"
    fi
    if m '(^|[^a-z0-9_-])(curl|awscurl|wget)([[:space:]]|$)' && m '(^|[[:space:]])(-x[[:space:]]*|--request[=[:space:]]*|--method[=[:space:]]*)delete([^a-z0-9_-]|$)'; then
      block "$source sends an HTTP DELETE request (for example to an OpenSearch index or a service endpoint)" "human approves data destruction; incident-responder never repairs destructively"
    fi

    if m '(^|[^a-z0-9_-])(aws|awscurl)([[:space:]]|$)' || [ "$source" != "Bash command" ]; then
      if m '(^|[[:space:]])s3[[:space:]]+(rb|rm|mv)([[:space:]]|$)' || m '(^|[[:space:]])s3[[:space:]]+sync[[:space:]].*--delete'; then
        block "$source deletes or moves S3 data (s3 rb / s3 rm / s3 mv / sync --delete)" "human approves data destruction; incident-responder never repairs destructively"
      fi
      if m '(^|[[:space:]])dynamodb[[:space:]]+(batch-write-item|transact-write-items|execute-statement|batch-execute-statement|execute-transaction)([[:space:]]|$)' \
         && m 'deleterequest|(^|[^a-z0-9_])delete[[:space:]]+from([^a-z0-9_]|$)|(^|[^a-z0-9_-])delete"?[[:space:]]*:'; then
        block "$source deletes DynamoDB items (DeleteRequest, Delete, or PartiQL DELETE)" "human approves data destruction; incident-responder never repairs destructively"
      fi
      if m '(^|[[:space:]])(delete-[a-z0-9-]+|batch-delete-[a-z0-9-]+|terminate-[a-z0-9-]+|purge-[a-z0-9-]+|deregister-[a-z0-9-]+|schedule-key-deletion|disable-key)([[:space:]]|$)'; then
        block "$source is a destructive AWS operation (delete/terminate/purge/deregister, KMS key deletion or disable). This covers S3, DynamoDB, Neptune, S3 Vectors, ECR, KMS, and EMR" "human approves and runs destructive cloud operations; cleanup goes through the reviewed scripts/cleanup.sh run by the human"
      fi
      if m '(^|[[:space:]])emr[[:space:]]+(modify-instance-groups|modify-instance-fleet|put-managed-scaling-policy|put-auto-scaling-policy|add-instance-groups|add-instance-fleet|create-cluster|run-job-flow|set-termination-protection|set-keep-job-flow-alive-when-no-steps)([[:space:]]|$)' \
         || m '(^|[[:space:]])emr-serverless[[:space:]]+(create-application|update-application|start-application)([[:space:]]|$)' \
         || m '(^|[[:space:]])ecs[[:space:]]+(update-service|create-service|run-task|start-task|put-cluster-capacity-providers|update-capacity-provider|update-cluster)([[:space:]]|$)' \
         || m '(^|[[:space:]])application-autoscaling[[:space:]]+(register-scalable-target|put-scaling-policy|put-scheduled-action)([[:space:]]|$)' \
         || m '(^|[[:space:]])autoscaling[[:space:]]+(set-desired-capacity|update-auto-scaling-group|put-scaling-policy|put-scheduled-update-group-action|create-auto-scaling-group|attach-instances|detach-instances|execute-policy|set-instance-protection|enter-standby|exit-standby)([[:space:]]|$)' \
         || m '(^|[[:space:]])ec2[[:space:]]+(run-instances|stop-instances|modify-instance-attribute)([[:space:]]|$)' \
         || m '(^|[[:space:]])(neptune|neptune-graph)[[:space:]]+(modify-db-cluster|modify-db-instance|create-db-instance|create-db-cluster|failover-db-cluster|reboot-db-instance|update-graph|create-graph)([[:space:]]|$)' \
         || m '(^|[[:space:]])dynamodb[[:space:]]+update-table([[:space:]]|$)'; then
        block "$source changes EMR, ECS, autoscaling, EC2, Neptune, or DynamoDB capacity. Scale changes are blocked until the human sets thresholds (P8)" "human approves; experiment-engineer and deploy-engineer use approved scripts after a recorded approval"
      fi
      if m '(^|[[:space:]])iam[[:space:]]+(create|attach|put|update|delete|add|detach|remove|set|upload|tag|untag|change|enable|deactivate|reset)-' \
         || m '(^|[[:space:]])kms[[:space:]]+(create-grant|put-key-policy|revoke-grant|retire-grant|create-key|enable-key-rotation|disable-key-rotation)([[:space:]]|$)' \
         || m '(^|[[:space:]])secretsmanager[[:space:]]+(get-secret-value|put-secret-value|update-secret|restore-secret|rotate-secret|create-secret|batch-get-secret-value)([[:space:]]|$)' \
         || m '(^|[[:space:]])ssm[[:space:]]+get-parameters?([[:space:]].*)?--with-decryption'; then
        block "$source is a security-sensitive AWS operation (IAM or KMS policy change, or secret value read)" "human security review; infrastructure changes go through Terraform authored by infra-engineer"
      fi
    fi

    # --- Secret reads (floor 4). The only exemption is a plain `git check-ignore` (B1, above).
    if [ "$ci_names_only" -eq 0 ] && is_secret_path "$t"; then
      block "$source references a secret path (.env*, secrets/, private keys, credential files, Terraform state)" "secrets come only from AWS Secrets Manager or approved local placeholders; the human handles credentials"
    fi
    if m '(^|[;&|(`][[:space:]]*|^[[:space:]]*)(printenv|env)[[:space:]]*($|[;&|>])' || m '\$\{?[a-z0-9_]*(secret|token|password|passwd|api_key|apikey|private_key)[a-z0-9_]*'; then
      block "$source would print environment variables or secret-valued variables" "the human handles credentials"
    fi

    # --- Test marker (D4 hardening item 2). Only plain reads are allowed. The marker is matched
    #     literally and also through shell wildcards and braces (H3, see marker_glob_hit).
    if m 'last-test-run' || marker_glob_hit "$n"; then
      if ! printf '%s\n' "$t" | grep -Eq -- '^[[:space:]]*(cat|ls|stat|head|tail|wc|file|test)([[:space:]]+[^;&|<>`$()]*)?$'; then
        block "$source could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4)" "run the repository test command (sbt check) instead"
      fi
    fi

    # --- Constitutional files via Bash by non-factory agents (README required floor)
    if [ "$IDENTITY" != "factory-engineer" ] && m '(^|[^a-z0-9_.-])(claude\.md|docs/agents\.md|\.mcp\.json)([^a-z0-9_.-]|$)|\.claude/(agents|hooks|commands)([/[:space:]]|$)|\.claude/settings(\.local)?\.json'; then
      local w
      w="$(printf '%s' "$t" | sed -E 's/[0-9]?>&[0-9]//g; s/[0-9]?>[[:space:]]*\/dev\/null//g')"
      if printf '%s\n' "$w" | grep -Eq -- '>|(^|[[:space:];&|(`])(touch|cp|mv|rm|rmdir|tee|dd|ln|truncate|install|chmod|chown|rsync|patch|unlink|ed|ex|vi|vim|nano|emacs|python|python3|node|ruby|perl|osascript|awk|gawk|tar|unzip|curl|wget)([[:space:]]|$)|sed[[:space:]]+(-[a-z]*i|--in-place)|(^|[^a-z0-9_-])git([[:space:]][^;&|]*)?[[:space:]](checkout|restore|apply|am|mv|rm|stash|reset|cherry-pick|revert|merge|rebase|pull)([[:space:]]|$)'; then
        block "$source by $IDENTITY could modify a constitutional file (CLAUDE.md, docs/agents.md, .claude/agents|hooks|commands, .claude/settings.json, .mcp.json)" "factory-engineer prepares constitutional diffs; the human ratifies"
      fi
    fi

    # --- Approved-script fences (P12, P13)
    if m '(^|[^a-z0-9_-])scripts/rollback\.sh' && [ "$IDENTITY" != "deploy-engineer" ] && [ "$IDENTITY" != "incident-responder" ]; then
      block "$source runs scripts/rollback.sh as $IDENTITY; only deploy-engineer and incident-responder may execute it (P13)" "route rollback through the orchestrator to deploy-engineer or incident-responder (/rollback)"
    fi
    if m '(^|[^a-z0-9_-])scripts/deploy\.sh' && [ "$IDENTITY" != "deploy-engineer" ]; then
      block "$source runs scripts/deploy.sh as $IDENTITY; only deploy-engineer may execute it" "route deployment through the orchestrator to deploy-engineer (/deploy)"
    fi
    if m '(^|[^a-z0-9_-])scripts/cleanup\.sh'; then
      block "$source runs scripts/cleanup.sh; cloud cleanup is a human-run destructive operation" "human runs cleanup after the resource inventory and instructor archival approval"
    fi
  done
}

# ---------------------------------------------------------------------------------------------
# Dispatch by tool
# ---------------------------------------------------------------------------------------------
# A command longer than MAX_TEXT cannot be evaluated reliably inside the 30 s hook timeout, and a
# timed-out hook is non-blocking (fail-open), so oversized text is blocked outright (M8).
MAX_TEXT=65536
[ -z "$TOOL" ] && block "hook input has no tool_name" "report BLOCKED-ON factory-engineer"
case "$TOOL" in
  Bash)
    CMD="$(jget '.tool_input.command')"
    [ -z "$CMD" ] && exit 0
    [ "${#CMD}" -gt "$MAX_TEXT" ] && block "Bash command is ${#CMD} characters, above the guard's ${MAX_TEXT}-character evaluation limit" "split the work into smaller commands, or put reviewed logic in an owned, reviewed script"
    check_command_text "$CMD" "Bash command"
    exit 0
    ;;

  Read|Grep|Glob|NotebookRead|LS)
    for f in '.tool_input.file_path' '.tool_input.path' '.tool_input.notebook_path' '.tool_input.glob'; do
      v="$(jget "$f")"
      if [ -n "$v" ] && is_secret_path "$v"; then
        block "$TOOL of a secret path ($v)" "secrets come only from AWS Secrets Manager or approved local placeholders; the human handles credentials"
      fi
    done
    if [ "$TOOL" = "Glob" ]; then
      v="$(jget '.tool_input.pattern')"
      if [ -n "$v" ] && is_secret_path "$v"; then
        block "Glob for secret paths ($v)" "the human handles credentials"
      fi
    fi
    exit 0
    ;;

  Write|Edit|MultiEdit|NotebookEdit)
    FP="$(jget '.tool_input.file_path')"
    [ -z "$FP" ] && FP="$(jget '.tool_input.notebook_path')"
    [ -z "$FP" ] && block "$TOOL without a file path" "report BLOCKED-ON factory-engineer"
    case "$FP" in
      *"/../"*|*"/.."|"../"*|"..") block "$TOOL path contains '..' traversal ($FP)" "use a normalized path inside your owned paths" ;;
    esac
    # relpath canonicalizes "//", "/./", and symlinks (M1). It does not normalise letter case; see
    # the nocasematch checks and the non-ASCII block below (H1).
    REL="$(relpath "$FP")"
    case "$REL" in
      *"/../"*|*"/.."|"../"*|"..")
        block "$TOOL path resolves through '..' traversal ($FP -> $REL)" "use a normalized path inside your owned paths" ;;
    esac
    case "$REL" in
      OUTSIDE:*)
        ABS="${REL#OUTSIDE:}"
        case "$ABS" in
          /tmp/claude-*|/private/tmp/claude-*) exit 0 ;;  # session scratchpad, never a repository artifact
        esac
        block "$TOOL outside the repository ($ABS) by $IDENTITY" "write only inside your owned paths (docs/agents.md), or in the session scratchpad"
        ;;
    esac
    # (ii) H1 class: APFS folds Unicode letter case (for example U+017F "ſ" resolves to "s", so
    # docs/agentſ.md is docs/agents.md on disk), but nocasematch and lower() fold ASCII only. Every
    # path in the ownership map is ASCII, so any repository path with a non-ASCII byte is blocked
    # for every identity (README:387; matrix D3, P13).
    if [ -n "$(printf '%s' "$REL" | LC_ALL=C tr -d '\000-\177')" ]; then
      block "$TOOL path contains a non-ASCII character ($REL). The disk folds Unicode letter case, so a non-ASCII name can alias a protected file such as docs/agents.md, docs/agent-runs/**, or gold-set labels" "use an ASCII-only path inside your owned paths; if a non-ASCII file name is really required, report BLOCKED-ON and ask the human for an ownership-map amendment through factory-engineer"
    fi
    # Protected paths are matched case-insensitively, so a letter-case alias cannot reach them.
    shopt -s nocasematch
    case "$REL" in
      .claude/.last-test-run)
        block "$TOOL of .claude/.last-test-run. Only markTestRun updates the marker after tests pass (D4 hardening 1)" "run the repository test command (sbt check)" ;;
      .claude/settings.local.json)
        block "$TOOL of .claude/settings.local.json, which is unowned and gitignored (P13)" "the human manages local settings outside the agent system" ;;
      .git|.git/*)
        block "$TOOL inside .git" "human only" ;;
    esac
    shopt -u nocasematch
    case "$IDENTITY" in
      unknown:*)
        block "$TOOL by an agent that is not in the ratified roster ($IDENTITY); unknown agents may not write" "use one of the 18 agents in docs/agents.md; new agents need a matrix amendment" ;;
    esac
    if ci is_gold_labels "$REL"; then
      block "$TOOL of human-owned gold-set labels ($REL) by $IDENTITY (P13)" "the human labels ambiguous gold-set cases"
    fi
    # Ownership must hold for the exact path AND case-insensitively, so that an exclusion such as
    # docs/agents.md or docs/agent-runs/** cannot be reached through a letter-case alias (H1).
    if ! { owns "$IDENTITY" "$REL" && ci owns "$IDENTITY" "$REL"; }; then
      if ci is_constitutional "$REL"; then
        block "$TOOL of constitutional file $REL by $IDENTITY. Only factory-engineer may modify constitutional files, and only a human ratifies them" "factory-engineer (through the orchestrator), then human ratification and session restart"
      fi
      if [ "$IDENTITY" = "orchestrator" ]; then
        block "the orchestrator may not do a specialist's work inline ($TOOL $REL)" "delegate to the owner: $(owner_hint "$REL")"
      fi
      block "$TOOL of $REL by $IDENTITY, which does not own that path (matrix v1 Section 2, P4)" "decline and route through the orchestrator to the owner: $(owner_hint "$REL")"
    fi
    if [ "$IDENTITY" = "dependency-updater" ]; then
      if [ "$TOOL" != "Edit" ] && [ "$TOOL" != "MultiEdit" ]; then
        block "dependency-updater may only Edit version values in the ledger (P5)" "build-engineer adds or removes ledger entries"
      fi
      if [ "$TOOL" = "Edit" ]; then
        OLD="$(jget '.tool_input.old_string')"; NEW="$(jget '.tool_input.new_string')"
        version_only_change "$OLD" "$NEW" || block "dependency-updater edit changes more than version literals in $REL (P5)" "build-engineer owns ledger structure"
      else
        cnt="$(printf '%s' "$INPUT" | jq -r '.tool_input.edits | length' 2>/dev/null || echo 0)"
        i=0
        while [ "$i" -lt "$cnt" ]; do
          OLD="$(printf '%s' "$INPUT" | jq -r ".tool_input.edits[$i].old_string // empty")"
          NEW="$(printf '%s' "$INPUT" | jq -r ".tool_input.edits[$i].new_string // empty")"
          version_only_change "$OLD" "$NEW" || block "dependency-updater edit changes more than version literals in $REL (P5)" "build-engineer owns ledger structure"
          i=$((i + 1))
        done
      fi
    fi
    exit 0
    ;;

  mcp__*)
    SERVER="${TOOL#mcp__}"; SERVER="${SERVER%%__*}"
    allowed=""
    case "$SERVER" in
      aws-api) allowed=" infra-engineer deploy-engineer incident-responder " ;;
      terraform) allowed=" infra-engineer " ;;
      aws-docs) allowed=" storage-engineer rag-engineer infra-engineer " ;;
      github) allowed="" ;;
    esac
    case "$allowed" in
      *" $IDENTITY "*) ;;
      *) block "MCP tool $TOOL is not granted to $IDENTITY (P10: MCP access only for the agents listed in matrix v1 Section 2)" "route to an agent that holds this server in docs/agents.md, or ask the human for a matrix amendment" ;;
    esac
    # Only aws-api executes commands; docs and registry lookups carry search text, not commands.
    if [ "$SERVER" = "aws-api" ]; then
      TEXT="$(printf '%s' "$INPUT" | jq -r '[.tool_input | .. | strings] | join("\n")' 2>/dev/null || true)"
      [ "${#TEXT}" -gt "$MAX_TEXT" ] && block "MCP $TOOL input is ${#TEXT} characters, above the guard's ${MAX_TEXT}-character evaluation limit" "split the request"
      [ -n "$TEXT" ] && check_command_text "$TEXT" "MCP $TOOL input"
    fi
    exit 0
    ;;

  *)
    exit 0
    ;;
esac
