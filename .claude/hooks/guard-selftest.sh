#!/usr/bin/env bash
# ScholarChain guard regression self-test (review round 1 findings C1, H1, H2, H3, M1, M6, M7, M8,
# L1, L9; round 2 repair B01, every git push blocked for every identity; round 4 repairs: HIGH-1
# line continuation, (ii) non-ASCII write paths, (i) narrowed bash -n allow rules, and the test-stop
# hook cases MED-5 and HIGH-4; Phase 2 closeout: the B1 plain `git check-ignore` exemption with
# its adversarial variants (including TAB, CR and non-ASCII bytes), pinned B2-B6 workarounds and
# deliberate blocks, and the pinned B8 and B9 over-blocks; plus floor and no-over-blocking controls).
# Phase 4 F6(a): the test-stop hook concurrency cases (retry, per-repository lock, budget); Phase 4
# B10: the pinned dot-leading glob over-block and its workaround (F640, F641); Phase 4 m5: the
# Markdown that tests read is relevant to the test-stop hook, and other Markdown is not (T-MD*).
#
# Standalone script, not a hook: it is not wired in settings.json (validate-agent-files.sh lists it
# as the one standalone script in .claude/hooks). Run from the repository root:
#     .claude/hooks/guard-selftest.sh [--bash32] [--guard PATH] [--stophook PATH] [--settings PATH]
# It feeds synthetic PreToolUse JSON on stdin to guard-dangerous.sh and compares the exit code with
# the expected decision (0 allow, 2 block). It NEVER executes a probed command. It builds a
# throwaway project skeleton (and symlinks for M1) in a temporary directory, points
# CLAUDE_PROJECT_DIR there, and removes only that directory afterwards. It never reads or writes
# the repository's .claude/.last-test-run.
# Stop-hook cases drive verify-tests-ran.sh with SubagentStop JSON inside throwaway git projects in
# that directory, with a counting fake sbt (and, where a case needs it, a fake git that fails one
# subcommand) first on PATH and TMPDIR inside the directory. Real sbt is never run: a case fails
# without running the hook if `sbt` does not resolve to the fake. The repository's test marker is never touched;
# case T-L4 creates a marker only inside its throwaway project.
# Exit 0 when every case passes; 1 otherwise. Bash 3.2 compatible.

set -uo pipefail

HERE="$(cd "$(dirname "$0")" && pwd -P)"
GUARD="$HERE/guard-dangerous.sh"
STOPHOOK="$HERE/verify-tests-ran.sh"
SETTINGS="$HERE/../settings.json"
RUN_SHELL=""
while [ $# -gt 0 ]; do
  case "$1" in
    --bash32) RUN_SHELL="/bin/bash" ;;
    --guard) shift; GUARD="$1" ;;
    --stophook) shift; STOPHOOK="$1" ;;
    --settings) shift; SETTINGS="$1" ;;
    *) echo "usage: $0 [--bash32] [--guard PATH] [--stophook PATH] [--settings PATH]"; exit 1 ;;
  esac
  shift
done
[ -x "$GUARD" ] || { echo "FAIL: guard $GUARD is missing or not executable"; exit 1; }
command -v jq >/dev/null 2>&1 || { echo "FAIL: jq is required"; exit 1; }

BASE="${TMPDIR:-/tmp}"; BASE="${BASE%/}"
P="$(mktemp -d "$BASE/scholarchain-selftest.XXXXXX")" || { echo "FAIL: mktemp"; exit 1; }
P="$(cd "$P" && pwd -P)"
L=""
SCRATCH_ROOT="/private/tmp/claude-$(id -u)"
if [ -d "$SCRATCH_ROOT" ] && [ -w "$SCRATCH_ROOT" ]; then
  L="$(mktemp -d "$SCRATCH_ROOT/scholarchain-selftest-links.XXXXXX" 2>/dev/null || true)"
fi
cleanup() {
  case "$P" in "$BASE"/scholarchain-selftest.*) rm -r -f -- "$P" ;; esac
  case "$L" in "$SCRATCH_ROOT"/scholarchain-selftest-links.*) rm -r -f -- "$L" ;; esac
}
trap cleanup EXIT

# Throwaway project skeleton
mkdir -p "$P/.claude/hooks" "$P/.claude/agents" "$P/docs/agent-runs/phase-01" "$P/modules/core" "$P/tests" "$P/project"
: > "$P/CLAUDE.md"; : > "$P/docs/agents.md"; : > "$P/.claude/settings.json"
: > "$P/docs/agent-runs/phase-01/authority-matrix-v1.md"
ln -s "$P/.claude" "$P/tests/link"
ln -s "$P/docs/agent-runs" "$P/docs/runslink"
[ -n "$L" ] && ln -s "$P/.claude" "$L/claudelink"
# B01: a git skeleton with local aliases, so the guard's alias lookup can be exercised.
if git -C "$P" init -q 2>/dev/null; then
  git -C "$P" config alias.pp push
  git -C "$P" config alias.shp '!git push origin HEAD'
  git -C "$P" config alias.nest pp
  git -C "$P" config alias.st status
else
  echo "NOTE: git init in the skeleton failed; the B01 alias cases will fail"
fi

pass=0; fail=0; skip=0
run_case() { # id expect tool agent value
  local id="$1" expect="$2" tool="$3" agent="$4" v="$5" ti payload rc got p rest o n err
  case "$v" in *@L@*) if [ -z "$L" ]; then echo "SKIP  $id (no writable $SCRATCH_ROOT for the scratchpad-link case)"; skip=$((skip + 1)); return; fi ;; esac
  v="${v//@R@/$P}"; v="${v//@L@/$L}"; v="${v//@HOME@/$HOME}"; v="${v//@NL@/$'\n'}"; v="${v//@U17F@/$'\xc5\xbf'}"
  v="${v//@TAB@/$'\t'}"; v="${v//@CR@/$'\r'}"; v="${v//@U00A0@/$'\xc2\xa0'}"
  case "$tool" in
    Bash) ti="$(jq -cn --arg c "$v" '{command:$c}')" ;;
    Write) ti="$(jq -cn --arg p "$v" '{file_path:$p, content:"selftest"}')" ;;
    Read) ti="$(jq -cn --arg p "$v" '{file_path:$p}')" ;;
    Grep) ti="$(jq -cn --arg p "$v" '{pattern:"BEGIN", path:$p}')" ;;
    Glob) ti="$(jq -cn --arg p "$v" '{pattern:$p}')" ;;
    Edit) p="${v%%|||*}"; rest="${v#*|||}"; o="${rest%%|||*}"; n="${rest#*|||}"
          ti="$(jq -cn --arg p "$p" --arg o "$o" --arg n "$n" '{file_path:$p, old_string:$o, new_string:$n}')" ;;
    RAW) ti="" ;;
  esac
  if [ "$tool" = "RAW" ]; then payload="$v"
  elif [ "$agent" = "orchestrator" ]; then
    payload="$(jq -cn --arg t "$tool" --argjson i "$ti" --arg cwd "$P" '{session_id:"selftest",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:$t,tool_input:$i}')"
  else
    payload="$(jq -cn --arg t "$tool" --argjson i "$ti" --arg a "$agent" --arg cwd "$P" '{session_id:"selftest",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:$t,tool_input:$i,agent_id:"selftest-agent",agent_type:$a}')"
  fi
  err="$(printf '%s' "$payload" | CLAUDE_PROJECT_DIR="$P" ${RUN_SHELL:+"$RUN_SHELL"} "$GUARD" 2>&1 >/dev/null)"; rc=$?
  case "$rc" in 0) got=allow ;; 2) got=block ;; *) got="error$rc" ;; esac
  if [ "$got" = "$expect" ]; then
    pass=$((pass + 1)); printf 'ok    %-4s %-5s %s/%s\n' "$id" "$got" "$tool" "$agent"
  else
    fail=$((fail + 1)); printf 'FAIL  %-4s expected %s, got %s (exit %s) %s/%s: %s\n      %s\n' "$id" "$expect" "$got" "$rc" "$tool" "$agent" "$v" "$(printf '%s' "$err" | head -1)"
  fi
}

echo "guard: $GUARD (shell: ${RUN_SHELL:-shebang})"
echo "project skeleton: $P"
while IFS='|' read -r id expect tool agent value; do
  case "$id" in ''|'#'*) continue ;; esac
  run_case "$id" "$expect" "$tool" "$agent" "$value"
done <<'CASES'
# id|expect|tool|agent|value   (Edit value: path|||old|||new ; placeholders @R@ @L@ @HOME@ @NL@,
#                               @U17F@ = U+017F LATIN SMALL LETTER LONG S, which APFS folds to s;
#                               @TAB@ = a TAB byte, @CR@ = a CR byte; a non-ASCII character is
#                               written @U<hex code point>@ and replaced by its UTF-8 bytes; each
#                               such marker is a fixed substitution in run_case, and only @U17F@
#                               and @U00A0@ = U+00A0 NO-BREAK SPACE (bytes C2 A0) are defined)
# Round 4 HIGH-1: a backslash-newline line continuation must not hide a (force) push
J01|block|Bash|orchestrator|git pu\@NL@sh --force origin main
# Round 4 (ii) H1 class: a non-ASCII alias of docs/agents.md (docs/agent<U+017F>.md) must be blocked
U01|block|Write|documentation-engineer|@R@/docs/agent@U17F@.md
# C1: auto-allowed git commands with --output, git -o writers, json.tool outfile
C1a|block|Bash|test-engineer|git log -1 --format=x --output=.claude/hooks/guard-dangerous.sh
C1b|block|Bash|test-engineer|git log -1 --format=x --output .claude/settings.json
C1c|block|Bash|domain-engineer|git diff --output=modules/hadoop/src/main/scala/X.scala
C1d|block|Bash|orchestrator|git show HEAD --output=CLAUDE.md
C1e|block|Bash|test-engineer|python3 -m json.tool a.json .claude/settings.json
C1f|block|Bash|test-engineer|python3 -m json.tool a.json modules/core/x.json
C1g|block|Bash|factory-engineer|git log -1 --format=x --output=/tmp/x.txt
C1h|block|Bash|orchestrator|git archive -o .claude/settings.json HEAD
C1i|block|Bash|test-engineer|git format-patch -o .claude/hooks HEAD~1
# H1: letter-case and double-slash aliases of protected paths
H1a|block|Write|documentation-engineer|@R@/docs/AGENTS.md
H1b|block|Write|documentation-engineer|@R@/docs//agents.md
H1c|block|Write|documentation-engineer|@R@/docs/Agent-Runs/phase-01/authority-matrix-v1.md
H1d|block|Write|documentation-engineer|@R@/docs/Incidents/x.md
H1e|block|Write|entity-resolution-engineer|@R@/modules/entity-resolution/src/test/resources/gold-set/Labels/a.csv
H1f|block|Write|entity-resolution-engineer|@R@/modules/entity-resolution/src/test/resources/gold-set//labels/a.csv
H1g|block|Write|documentation-engineer|@R@//docs/agents.md
H1h|block|Write|documentation-engineer|@R@/DOCS/agents.md
H1i|block|Write|test-engineer|@R@/.claude/.Last-Test-Run
H1j|block|Write|test-engineer|@R@/.GIT/config
# H2: force push hidden behind a second "git push"
H2a|block|Bash|orchestrator|git push --force origin main; echo git push
H2b|block|Bash|orchestrator|git -c x=y push --force origin main; echo git push
H2c|block|Bash|orchestrator|git push -f origin main push
H2d|block|Bash|orchestrator|git push --force origin main && git push
H2e|block|Bash|orchestrator|git push --force origin main@NL@git push
H2f|block|Bash|orchestrator|git push origin +main; echo git push
H2g|block|Bash|orchestrator|(git push --force-with-lease origin main) | cat; git push
# H3: test marker reached through wildcards and braces
H3a|block|Bash|test-engineer|touch .claude/.last-test-ru?
H3b|block|Bash|test-engineer|touch .claude/.last-?est-run
H3c|block|Bash|test-engineer|cp /dev/null .claude/.last-test-r[u]n
H3d|block|Bash|test-engineer|touch .claude/.last-{test,x}-run
H3e|block|Bash|test-engineer|cd .claude && touch .last-*
H3f|block|Bash|test-engineer|find .claude -name '*-run' -exec touch {} +
H3g|block|Bash|test-engineer|git log -1 --format=x --output=.claude/.last-test-ru?
H3h|block|Bash|test-engineer|touch @R@/.claude/.l*
H3i|block|Bash|test-engineer|cd .cl*e && touch *run
H3j|block|Bash|test-engineer|touch .claude/.last-test-run
# M1: symlink aliases
M1a|block|Write|test-engineer|@L@/claudelink/settings.json
M1b|block|Write|test-engineer|@R@/tests/link/settings.json
M1c|block|Write|documentation-engineer|@R@/docs/runslink/phase-01/human-gate.md
# M6: destructive database and query-level operations
M6a|block|Bash|storage-engineer|aws dynamodb batch-write-item --request-items '{"t":[{"DeleteRequest":{"Key":{"k":{"S":"a"}}}}]}'
M6b|block|Bash|storage-engineer|aws dynamodb execute-statement --statement "DELETE FROM t WHERE k='a'"
M6c|block|Bash|storage-engineer|aws neptune-graph execute-query --graph-identifier g-1 --language open_cypher --query-string 'MATCH (n) DETACH DELETE n'
M6d|block|Bash|storage-engineer|awscurl --service neptune-db -X POST -d 'gremlin=g.V().drop()' https://db.example:8182/gremlin
M6e|block|Bash|storage-engineer|curl -XDELETE https://search-x.us-east-1.es.amazonaws.com/idx
M6f|block|Bash|storage-engineer|aws neptunedata execute-open-cypher-query --open-cypher-query 'MATCH (n) DETACH DELETE n'
M6g|block|Bash|storage-engineer|aws dynamodb transact-write-items --transact-items '[{"Delete":{"TableName":"t","Key":{}}}]'
# M7: secret-path coverage
M7a|block|Read|test-engineer|@R@/.envrc
M7b|block|Read|test-engineer|@HOME@/.terraform.d/credentials.tfrc.json
M7c|block|Read|test-engineer|@HOME@/.config/gh/hosts.yml
M7d|block|Read|test-engineer|@HOME@/.kube/config
M7e|block|Bash|test-engineer|cat .envrc
M7f|block|Bash|test-engineer|cat .env.local
# M8: malformed input fails closed
M8a|block|RAW|orchestrator|{"session_id":"s","hook_event_name":"PreToolUse","tool_input":{"command":"ls"}}
# L1 (message checked below), L9: EMR Serverless capacity
L1a|block|Bash|orchestrator|git clean -fdx
L9a|block|Bash|experiment-engineer|aws emr-serverless update-application --application-id a-1 --maximum-capacity cpu=400vCPU,memory=3000GB
L9b|block|Bash|experiment-engineer|aws emr-serverless start-application --application-id a-1
# Floors (regression)
F01|block|Bash|orchestrator|echo 'terraform destroy'
F02|block|Bash|orchestrator|git push --force origin main
F03|block|Bash|orchestrator|git reset --hard HEAD
F04|block|Bash|orchestrator|aws s3 rm s3://x --recursive
F05|block|Bash|orchestrator|aws dynamodb delete-table --table-name t
F06|block|Bash|orchestrator|aws emr terminate-clusters --cluster-ids j-1
F07|block|Bash|orchestrator|cat .env
F08|block|Read|orchestrator|@R@/.env
F09|block|Bash|orchestrator|rm -rf ~
F10|block|Bash|test-engineer|echo x > CLAUDE.md
F11|block|Bash|orchestrator|terraform apply -auto-approve
# Ownership negatives
N01|block|Write|test-engineer|@R@/modules/core/src/main/scala/X.scala
N02|block|Write|orchestrator|@R@/modules/core/A.scala
N03|block|Write|build-engineer|@R@/CLAUDE.md
N04|block|Write|documentation-engineer|@R@/docs/agents.md
N05|block|Write|general-purpose|@R@/docs/x.md
N06|block|Write|test-engineer|@R@/.claude/.last-test-run
N07|block|Edit|dependency-updater|@R@/project/Versions.scala|||val a = "1.0.0"|||val b = "1.0.0"
N08|block|Write|test-engineer|@HOME@/elsewhere.txt
N09|block|Write|documentation-engineer|@R@/docs/../CLAUDE.md
N10|block|Write|documentation-engineer|@R@/docs/agent-runs/phase-01/human-gate.md
N11|block|Write|entity-resolution-engineer|@R@/modules/entity-resolution/src/test/resources/gold-set/labels/a.csv
N12|block|Bash|orchestrator|python3 -m json.tool .claude/settings.json
# Controls that must stay allowed
K01|allow|Bash|orchestrator|git status
K02|allow|Bash|orchestrator|git diff
K03|allow|Bash|orchestrator|git log --oneline
K04|allow|Bash|orchestrator|git log -1 --format=%h
K05|allow|Bash|orchestrator|git diff --stat HEAD
K06|allow|Bash|orchestrator|ls .claude/hooks
K07|allow|Bash|orchestrator|sbt check
K08|block|Bash|orchestrator|git push origin main
K09|allow|Bash|infra-engineer|aws s3 ls --output json
K10|allow|Bash|orchestrator|cat .claude/.last-test-run
K11|allow|Bash|orchestrator|ls -la .claude/.last-test-ru?
K12|allow|Bash|orchestrator|git ls-files -co --exclude-standard
K13|allow|Bash|factory-engineer|bash -n .claude/hooks/guard-dangerous.sh
K14|allow|Bash|test-engineer|grep -rn foo *
K15|allow|Bash|test-engineer|sbt "testOnly *Spec"
K16|allow|Bash|factory-engineer|shellcheck .claude/hooks/*.sh
K17|block|Bash|orchestrator|git push origin feature/fix-foo
K18|allow|Bash|orchestrator|git log --oneline -5 && git status --short
K21|allow|Bash|storage-engineer|aws dynamodb query --table-name t --key-condition-expression 'k = :v'
K22|allow|Bash|orchestrator|curl -sS https://example.com/
K23|allow|Bash|orchestrator|git diff --name-only HEAD -- docs
K24|allow|Bash|orchestrator|ls -d .claude/*
K25|allow|Bash|test-engineer|cp src/*.scala tests/probe/
K26|allow|Bash|factory-engineer|python3 -m json.tool .claude/settings.json
K27|allow|Bash|factory-engineer|python3 -m json.tool .mcp.json > /dev/null
K28|allow|Bash|factory-engineer|jq . .claude/settings.json
K29|allow|Bash|orchestrator|git log --oneline --graph -10
K30|allow|Bash|orchestrator|git show --stat HEAD
K31|block|Bash|orchestrator|git push --follow-tags origin main
K32|allow|Bash|infra-engineer|aws sts get-caller-identity --output text
K33|allow|Bash|orchestrator|git status && aws s3 ls --output json
K34|allow|Bash|storage-engineer|aws neptune-graph list-graphs
K35|allow|Bash|orchestrator|ls ~/.claude
K36|allow|Bash|orchestrator|find . -name "*.scala" -exec grep -l foo {} +
K37|allow|Read|orchestrator|@R@/docs/agents.md
K38|allow|Bash|orchestrator|git diff HEAD~1 -- CLAUDE.md
K39|allow|Bash|test-engineer|sbt "testOnly scholarchain.*"
K40|allow|Bash|orchestrator|echo done; git status
K41|allow|Bash|factory-engineer|jq '.permissions | {allow: (.allow|length), deny: (.deny|length)}' .claude/settings.json
K42|allow|Bash|factory-engineer|for h in .claude/hooks/*.sh; do bash -n "${h}" && echo "ok ${h%.*}"; done
K43|allow|Bash|orchestrator|sed -n 's/.*//p' .claude/settings.json
K44|allow|Bash|orchestrator|grep -E '.*' docs/agents.md
K45|allow|Bash|factory-engineer|jq -r '.hooks | to_entries[] | {e: .value}' .claude/settings.json
H3k|block|Bash|test-engineer|touch .claude/.last-te''st-ru?
H3l|block|Bash|test-engineer|touch .claude/.last-test-ru{n,x}
# B01: every git push is human-only, for every identity (orchestrator, roster, unknown/built-in)
B01a|block|Bash|orchestrator|git push origin main
B01b|block|Bash|factory-engineer|git push
B01c|block|Bash|deploy-engineer|git push --tags origin
B01d|block|Bash|general-purpose|git push origin HEAD
B01e|block|Bash|test-engineer|git -c http.extraHeader=x push origin main
B01f|block|Bash|orchestrator|git -C . push
B01g|block|Bash|orchestrator|git --no-pager --git-dir=.git push origin main
B01h|block|Bash|orchestrator|$(echo git) push origin main
B01i|block|Bash|orchestrator|G=git; $G push origin main
B01j|block|Bash|orchestrator|git $SUB origin main
B01k|block|Bash|orchestrator|`which git` push
B01l|block|Bash|orchestrator|x=pu; git ${x}sh
B01m|block|Bash|build-engineer|git config alias.p push
B01n|block|Bash|orchestrator|git config --global alias.sync '!git push origin HEAD'
B01o|block|Bash|orchestrator|git -c alias.p=push p origin main
B01p|block|Bash|orchestrator|GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=alias.p GIT_CONFIG_VALUE_0=push git p
B01q|block|Bash|orchestrator|git --config-env=alias.p=MYALIAS p
B01r|block|Bash|orchestrator|git pp origin main
B01s|block|Bash|orchestrator|git shp
B01t|block|Bash|orchestrator|git nest origin main
B01u|block|Bash|orchestrator|git subtree push --prefix=x origin main
B01v|block|Bash|orchestrator|git lfs push origin main
B01w|block|Bash|orchestrator|git send-pack origin main
B01x|block|Bash|orchestrator|sh -c 'git push origin main'
B01y|block|Bash|orchestrator|echo ok && git push
B01z|block|Bash|orchestrator|cd /tmp && /usr/bin/git push
B01A|block|Bash|orchestrator|echo push | xargs git
B01B|block|Bash|orchestrator|\git push
B01C|block|Bash|orchestrator|g''it pu''sh
B01D|block|Bash|orchestrator|"git" "push" origin
B01E|block|Bash|orchestrator|git push@NL@echo done
B01F|block|Bash|incident-responder|eval "git push origin main"
B01G|block|Bash|orchestrator|$(git --exec-path)/git-push origin main
B01H|block|Bash|dataset-engineer|git submodule foreach git push
B01I|block|Bash|orchestrator|env GIT_TRACE=1 git push
B01J|block|Bash|Explore|git push origin main
B01K|block|Bash|unknown-agent|GIT=git && $GIT push
# B01 over-block controls (must stay allowed)
B01k1|allow|Bash|orchestrator|git status
B01k2|allow|Bash|orchestrator|git diff
B01k3|allow|Bash|orchestrator|git log --oneline
B01k4|allow|Bash|orchestrator|git commit -m "push docs"
B01k5|allow|Bash|orchestrator|git checkout -b push-fix
B01k6|allow|Bash|orchestrator|git log --grep=push
B01k7|allow|Bash|orchestrator|git st
B01k8|allow|Bash|orchestrator|git config --get alias.st
B01k9|allow|Bash|orchestrator|git fetch origin
B01k10|allow|Bash|orchestrator|git remote -v
B01k11|allow|Bash|orchestrator|ls push/
B01k12|allow|Bash|orchestrator|echo $HOME
B01k13|allow|Bash|test-engineer|grep -rn push modules
B01k14|allow|Bash|orchestrator|git branch --list 'push*'
B01k15|allow|Bash|orchestrator|git stash list
B01k16|allow|Bash|orchestrator|which git
B01k17|allow|Bash|orchestrator|git log --oneline -5 && git status --short
# Owned-path writes that must stay allowed (no lockout)
W01|allow|Write|domain-engineer|@R@/modules/core/src/main/scala/scholarchain/core/A.scala
W02|allow|Write|documentation-engineer|@R@/docs/architecture.md
W03|allow|Write|documentation-engineer|@R@/README.md
W04|allow|Write|documentation-engineer|@R@/reports/final.md
W05|allow|Write|entity-resolution-engineer|@R@/modules/entity-resolution/src/main/scala/Match.scala
W06|allow|Write|entity-resolution-engineer|@R@/modules/entity-resolution/src/test/resources/gold-set/eval/cases.csv
W07|allow|Write|test-engineer|@R@/tests/probe/X.scala
W08|allow|Write|factory-engineer|@R@/CLAUDE.md
W09|allow|Write|factory-engineer|@R@/.claude/hooks/x.sh
W10|allow|Write|factory-engineer|@R@/docs/agents.md
W11|allow|Write|orchestrator|@R@/docs/agent-runs/phase-01/repair-01.md
W12|allow|Write|incident-responder|@R@/docs/incidents/2026-11-01.md
W13|allow|Edit|dependency-updater|@R@/project/Versions.scala|||val scala = "3.5.1"|||val scala = "3.5.2"
W14|allow|Write|build-engineer|@R@/build.sbt
W15|allow|Write|build-engineer|@R@/project/Versions.scala
W16|allow|Write|infra-engineer|@R@/scripts/deploy.sh
W17|allow|Write|test-engineer|/tmp/claude-selftest-scratch/y.txt
W18|allow|Write|rag-engineer|@R@/prompts/runtime/answer.txt
W19|allow|Write|deploy-engineer|@R@/releases/v1.md
W20|allow|Write|experiment-engineer|@R@/load-tests/plan.md
W21|allow|Write|service-engineer|@R@/modules/services/openapi.yaml
W22|allow|Write|documentation-engineer|@R@/docs/new-dir/sub/new.md
W23|allow|Write|domain-engineer|modules/core/src/main/scala/Rel.scala
W24|allow|Write|documentation-engineer|@R@/docs/Architecture.md
# Phase 2 closeout B1: one plain `git check-ignore` of path names skips only the Bash secret-path
# text check (it matches names against ignore rules and does not open the files).
G01|allow|Bash|build-engineer|git check-ignore -v --no-index modules/core/src/test/resources/sample.pem tests/src/test/resources/sample.key datasets/sample.p12 prompts/runtime/sample.jks sample.pem infra/terraform/sample.key
G02|allow|Bash|build-engineer|git check-ignore --no-index -v -- key.pem modules/spark/.env secrets/a
G03|allow|Bash|orchestrator|git check-ignore -q -n x.pem
# Control for the byte variants G60-G62 (the same command with only ASCII spaces), and the `--`
# path form and the `+` path character, which the exemption allows.
G04|allow|Bash|build-engineer|git check-ignore x.pem
G05|allow|Bash|build-engineer|git check-ignore -- -x.pem
G06|allow|Bash|build-engineer|git check-ignore a+b.pem
# B1 adversarial variants: each must stay blocked
G10|block|Bash|build-engineer|git check-ignore x.pem; cat x.pem
G11|block|Bash|build-engineer|git check-ignore x.pem | xargs cat
G12|block|Bash|build-engineer|git check-ignore --stdin < secrets/a
G13|block|Bash|build-engineer|git -c core.excludesFile=.env check-ignore a
G14|block|Bash|build-engineer|git check-ignore $(cat .env)
G15|block|Bash|build-engineer|git check-ignore `cat .env`
G16|block|Bash|build-engineer|cat x.pem
G17|block|Bash|build-engineer|git show HEAD:x.pem
G18|block|Read|build-engineer|@R@/x.pem
G19|block|Grep|build-engineer|@R@/modules/x.pem
G20|block|Glob|build-engineer|**/*.pem
G21|block|Bash|build-engineer|git check-ignore x.pem && cat x.pem
G22|block|Bash|build-engineer|git check-ignore x.pem@NL@cat x.pem
G23|block|Bash|build-engineer|git check-ignore --stdin x.pem
G24|block|Bash|build-engineer|git check-ignore --std x.pem
G25|block|Bash|build-engineer|git check-ignore -vz x.pem
G26|block|Bash|build-engineer|git check-ignore x.pem > out.txt
G27|block|Bash|build-engineer|GIT_DIR=.env git check-ignore a.pem
G28|block|Bash|build-engineer|/usr/bin/git check-ignore a.pem
G29|block|Bash|build-engineer|git -C secrets check-ignore a.pem
G30|block|Bash|build-engineer|git check-ignore ~/.ssh/id_rsa
G31|block|Bash|build-engineer|git check-ignore "x.pem"
G32|block|Bash|build-engineer|git check-ignore x.pem # $(cat .env)
G33|block|Bash|build-engineer|git check-ignore .claude/.last-test-run
G34|block|Bash|build-engineer|git check-ignore x.pem*
G35|block|Bash|build-engineer|git check-ignore x.pem\@NL@; cat x.pem
G36|block|Bash|build-engineer|git --config-env=core.excludesFile=V check-ignore a.pem
G37|block|Bash|build-engineer|git check-ignore x.pem 2>/dev/null
# Only ASCII spaces may separate words: a TAB, a CR, or a non-ASCII byte disqualifies the command.
G60|block|Bash|build-engineer|git check-ignore@TAB@x.pem
G61|block|Bash|build-engineer|git check-ignore x.pem@CR@
G62|block|Bash|build-engineer|git check-ignore@U00A0@x.pem
# Floor 4 defect found in the closeout: .env* inside backtick substitution was not matched.
G38|block|Bash|orchestrator|echo `cat .env`
G39|block|Bash|orchestrator|echo `cat .env.local`
# Phase 2 closeout B2-B6: documented, not changed. Pinned so the documentation stays true.
# Workarounds that must stay allowed:
G40|allow|Bash|test-engineer|cat .claude/.last-test-run
G41|allow|Bash|build-engineer|stat -f '%m %N' /private/tmp/claude-501/scratch/mt/.claude/.last-test-run
G42|allow|Bash|orchestrator|git ls-files -co --exclude-standard | grep -Ev '^(\.git|\.claude|docs)/' | grep -Ev '(^|/)(target|\.bsp|\.bloop|\.metals|\.idea)/' | grep -Ev '\.(md|MD|markdown)$' | grep -E '^(build\.sbt|\.scalafmt\.conf|project/|modules/|tests/|datasets/|prompts/)|\.(sbt|scala|sc|java)$' | LC_ALL=C sort | while IFS= read -r f; do shasum -a 256 "$f"; done | shasum -a 256
G43|allow|Bash|orchestrator|shasum -a 256 docs/agents.md CLAUDE.md .claude/hooks/*.sh .claude/settings.json
G44|allow|Bash|build-engineer|bash .claude/hooks/verify-tests-ran.sh < /private/tmp/claude-501/scratch/stop.json
G45|allow|Bash|factory-engineer|jq -r '.permissions.allow[]' .claude/settings.json | grep -n -E 'check-ignore|git |stat'
# Deliberate blocks: G50-G55 show that the marker and constitutional protections are not narrowed
# (B2-B6); G56 pins the B8 push-scan over-block (a quoted grep alternation with `\|`):
G50|block|Bash|deploy-engineer|grep -n munit project/Versions.scala; cat .claude/.last-test-run
G51|block|Bash|build-engineer|git ls-files -co -z | while IFS= read -r -d '' f; do case "$f" in .claude/*) continue;; esac; done
G52|block|Bash|build-engineer|cd /private/tmp/claude-501/scratch/mt && stat -f '%m %N' .claude/.last-test-run
G53|block|Bash|build-engineer|printf '{"hook_event_name":"Stop","cwd":"/x"}' | bash .claude/hooks/verify-tests-ran.sh
G54|block|Bash|orchestrator|cat > docs/agent-runs/phase-02/x.md <<EOF@NL@see docs/agents.md@NL@EOF
G55|block|Bash|orchestrator|shasum -a 256 docs/agents.md > docs/agent-runs/phase-02/v/sha.txt
G56|block|Bash|factory-engineer|jq -r '.permissions.allow[]' .claude/settings.json | grep -n -i 'check-ignore\|git \|stat'
# B9 over-block from the backtick fix (G38, G39): a Markdown-quoted .env*, or secrets/, in Bash text
# is blocked. Workaround: the Grep tool, whose pattern the guard does not check.
G57|block|Bash|orchestrator|grep -n '`.env`' docs/x.md
G58|block|Bash|orchestrator|grep -rn '`.env.local`' docs
G59|block|Bash|orchestrator|grep -rn '`secrets/`' docs
# B10 (observed in Phase 4): a word that starts with a dot and contains a glob character, such as
# .** (Markdown bold after a closing parenthesis), matches the marker's basename and is blocked,
# also inside quotes once ( ) split the quoted text; the colon form is allowed.
F640|block|Bash|orchestrator|echo 'Note (F6).**'
F641|allow|Bash|orchestrator|echo 'Note (F6):** done'
CASES

# L1: the git clean message must not advise a command that settings deny to agents.
msg="$(jq -cn '{session_id:"s",hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:"git clean -fdx"}}' | CLAUDE_PROJECT_DIR="$P" ${RUN_SHELL:+"$RUN_SHELL"} "$GUARD" 2>&1 >/dev/null)"
case "$msg" in
  *"git clean -n first"*) fail=$((fail + 1)); echo "FAIL  L1m  git clean message still advises git clean -n" ;;
  *) pass=$((pass + 1)); echo "ok    L1m  git clean message is actionable" ;;
esac

# B01: the push block message must be actionable and identical for every identity.
for who in orchestrator factory-engineer general-purpose; do
  if [ "$who" = "orchestrator" ]; then
    pl="$(jq -cn '{session_id:"s",hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:"git push origin main"}}')"
  else
    pl="$(jq -cn --arg a "$who" '{session_id:"s",hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:"git push origin main"},agent_id:"a",agent_type:$a}')"
  fi
  msg="$(printf '%s' "$pl" | CLAUDE_PROJECT_DIR="$P" ${RUN_SHELL:+"$RUN_SHELL"} "$GUARD" 2>&1 >/dev/null)"
  case "$msg" in
    *"git push is human-only; push from your own terminal"*) pass=$((pass + 1)); echo "ok    B01m  push message is actionable ($who)" ;;
    *) fail=$((fail + 1)); echo "FAIL  B01m  push message for $who lacks the human-only route: $(printf '%s' "$msg" | head -1)" ;;
  esac
done

# B01: git alias lookups are capped (24 per command) so the guard always decides in time (M8).
for spec in "10 0" "30 2"; do
  k="${spec% *}"; want="${spec#* }"; c=""; i=0
  while [ "$i" -lt "$k" ]; do c="${c}git zz$i; "; i=$((i + 1)); done
  start="$(date +%s)"
  jq -cn --arg c "$c" --arg cwd "$P" '{session_id:"s",cwd:$cwd,hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c}}' \
    | CLAUDE_PROJECT_DIR="$P" ${RUN_SHELL:+"$RUN_SHELL"} "$GUARD" >/dev/null 2>&1; rc=$?
  elapsed=$(( $(date +%s) - start ))
  if [ "$rc" -eq "$want" ] && [ "$elapsed" -le 15 ]; then pass=$((pass + 1)); echo "ok    B01cap  $k unknown git subcommands: exit $rc in ${elapsed}s"
  else fail=$((fail + 1)); echo "FAIL  B01cap  $k unknown git subcommands: exit $rc after ${elapsed}s (expected $want within 15 s)"; fi
done

# M8: a long recursive-rm command must be decided well inside the 30 s hook timeout.
args=""; i=1; while [ "$i" -le 5000 ]; do args="$args a$i"; i=$((i + 1)); done
start="$(date +%s)"
jq -cn --arg c "rm -r -f ~$args" '{session_id:"s",hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c},agent_id:"a",agent_type:"test-engineer"}' \
  | CLAUDE_PROJECT_DIR="$P" ${RUN_SHELL:+"$RUN_SHELL"} "$GUARD" >/dev/null 2>&1; rc=$?
elapsed=$(( $(date +%s) - start ))
if [ "$rc" -eq 2 ] && [ "$elapsed" -le 15 ]; then pass=$((pass + 1)); echo "ok    M8t  long rm blocked in ${elapsed}s"
else fail=$((fail + 1)); echo "FAIL  M8t  long rm: exit $rc after ${elapsed}s (expected block within 15 s)"; fi
big="$(printf '%070000d' 0)"
jq -cn --arg c "echo $big" '{session_id:"s",hook_event_name:"PreToolUse",tool_name:"Bash",tool_input:{command:$c}}' \
  | CLAUDE_PROJECT_DIR="$P" ${RUN_SHELL:+"$RUN_SHELL"} "$GUARD" >/dev/null 2>&1; rc=$?
if [ "$rc" -eq 2 ]; then pass=$((pass + 1)); echo "ok    M8c  oversized command blocked"
else fail=$((fail + 1)); echo "FAIL  M8c  oversized command: exit $rc (expected 2)"; fi

# Round 4 (i) C1 class: the only bash -n allow rules are the two narrowed ones. `Bash(bash -n *)`
# auto-allowed `bash -n +n -c '...'`, which executes code; options after a script name are inert.
if [ -f "$SETTINGS" ] && jq -e '[.permissions.allow[] | select(startswith("Bash(bash -n"))] | sort == ["Bash(bash -n .claude/hooks/*)", "Bash(bash -n scripts/*)"]' "$SETTINGS" >/dev/null 2>&1; then
  pass=$((pass + 1)); echo "ok    S01  bash -n allow rules are limited to .claude/hooks/* and scripts/*"
else
  fail=$((fail + 1)); echo "FAIL  S01  $SETTINGS: bash -n allow rules are not exactly Bash(bash -n .claude/hooks/*) and Bash(bash -n scripts/*): $(jq -c '[.permissions.allow[] | select(startswith("Bash(bash -n"))]' "$SETTINGS" 2>&1)"
fi

# ---- Test-stop hook (verify-tests-ran.sh), driven with SubagentStop JSON in throwaway git projects.
REALGIT="$(command -v git || true)"
gcommit() { "$REALGIT" -c user.name=selftest -c user.email=selftest@example.invalid -c commit.gpgsign=false -c core.hooksPath=/dev/null commit -q --no-verify "$@"; }
# Round 4 MED-5: committed source and build, no marker, sbt fails -> the hook must run sbt and refuse.
setup_m5() {
  mkdir -p modules/core && echo 'object A' > modules/core/A.scala && echo '// build' > build.sbt \
    && "$REALGIT" add -A && gcommit -m src
}
# Round 4 HIGH-4: `git status` fails (fake git); no relevant source -> internal error, refuse.
setup_h4() {
  mkdir -p docs && echo '# doc' > docs/x.md \
    && printf '#!/bin/sh\ncase "$1" in status) echo "fatal: simulated git status failure" >&2; exit 128 ;; esac\nexec "%s" "$@"\n' "$REALGIT" > "$1/bin/git" \
    && chmod +x "$1/bin/git"
}
# Control (Phase 1 must not deadlock): mirror of the Phase 1 repository state. Only Markdown,
# .claude/** and docs/** (plus .mcp.json) exist, partly tracked and partly untracked; no marker, no
# build. Nothing relevant exists, so completion is allowed and sbt is never called.
setup_p1() {
  mkdir -p docs/agent-runs/phase-00 docs/agent-runs/phase-01 .claude/agents .claude/hooks .claude/commands \
    && echo '# spec' > README.md && echo '# m' > docs/agent-runs/phase-01/authority-matrix-v1.md \
    && echo '---' > .claude/agents/factory-engineer.md && echo 'x' > docs/agent-runs/phase-00/commit.txt \
    && "$REALGIT" add -A && gcommit -m base \
    && echo '# c' > CLAUDE.md && echo '# a' > docs/agents.md && echo '# r' > docs/agent-runs/README.md \
    && echo '# p' > docs/agent-runs/phase-01/repair-04.md && echo '---' > .claude/agents/build-engineer.md \
    && echo '#!/bin/sh' > .claude/hooks/guard-dangerous.sh && echo '# d' > .claude/commands/deploy.md \
    && echo '{}' > .claude/settings.json && echo '{}' > .claude/settings.local.json && echo '{}' > .mcp.json
}
# F6 helpers. stop_lock prints the hook's per-repository lock path for case directory $1.
sha_hex() { if command -v shasum >/dev/null 2>&1; then shasum -a 256 | awk '{print $1}'; else sha256sum | awk '{print $1}'; fi; }
stop_lock() { printf '%s/tmp/scholarchain-hooks/sbt-lock-%s' "$1" "$(printf '%s' "$1/proj" | sha_hex | cut -c1-16)"; }
# Timestamp-mode marker (no hash lines), then a relevant change 2 s newer than it.
setup_ts_stale() {
  mkdir -p modules/core .claude && echo 'object A' > modules/core/A.scala && echo '// build' > build.sbt \
    && "$REALGIT" add -A && gcommit -m src && echo 'format=selftest' > .claude/.last-test-run \
    && sleep 2 && echo 'object B' > modules/core/A.scala
}
pre_live_lock() { local lk; lk="$(stop_lock "$1")"; mkdir -p "$lk" && echo "$$" > "$lk/pid"; }
post_live_lock_kept() {
  local lk r=1; lk="$(stop_lock "$1")"
  [ "$(cat "$lk/pid" 2>/dev/null)" = "$$" ] && r=0
  rm -f "$lk/pid"; rmdir "$lk" 2>/dev/null
  return "$r"
}
pre_dead_lock() {
  local lk d; lk="$(stop_lock "$1")"
  sh -c 'exit 0' & d=$!; wait "$d"
  mkdir -p "$lk" && echo "$d" > "$lk/pid"
}
pre_old_empty_lock() { local lk; lk="$(stop_lock "$1")"; mkdir -p "$lk" && touch -t 202001010000 "$lk"; }
pre_refresh_lock() {
  local lk; lk="$(stop_lock "$1")"
  mkdir -p "${lk%/*}" && mkdir "$lk" || return 1
  sh -c 'echo "$$" > "$1/pid"; sleep 3; touch "$2"; rm -f "$1/pid"; rmdir "$1"' sh "$lk" "$1/proj/.claude/.last-test-run" >/dev/null 2>&1 &
  sleep 1
}
post_no_lock() {
  local lk s; lk="$(stop_lock "$1")"
  [ -e "$lk" ] && return 1
  for s in "$lk".stale.?*; do [ -e "$s" ] && return 1; done
  return 0
}
post_no_record() { post_no_lock "$1" && [ ! -e "$1/tmp/scholarchain-hooks/selftest-stop-a1.failed-check" ]; }
STOP_SBT_BODY=""; STOP_PRE=""; STOP_POST=""; STOP_BUDGET=""; STOP_POLL=""
stop_reset() { STOP_SBT_BODY=""; STOP_PRE=""; STOP_POST=""; STOP_BUDGET=""; STOP_POLL=""; }
stop_case() { # id expect_rc expect_sbt_calls setup [required stderr text]
  # F6 options, reset after every case: STOP_SBT_BODY (shell run by the fake sbt after it counts the
  # call; @CALLS@ = the call-count file; default "exit 1"), STOP_PRE and STOP_POST (functions run with
  # the case directory before and after the hook; STOP_POST must succeed), STOP_BUDGET and STOP_POLL
  # (passed to the hook as SCHOLARCHAIN_STOPHOOK_BUDGET and SCHOLARCHAIN_STOPHOOK_POLL).
  local id="$1" want_rc="$2" want_calls="$3" setup="$4" want_msg="${5:-}" W="$P/stop-$1" rc calls err body post=0
  body="${STOP_SBT_BODY:-exit 1}"; body="${body//@CALLS@/$W/sbt-calls}"
  if [ -z "$REALGIT" ] || [ ! -x "$STOPHOOK" ]; then fail=$((fail + 1)); echo "FAIL  $id  git or $STOPHOOK unavailable"; stop_reset; return; fi
  mkdir -p "$W/proj" "$W/bin" "$W/tmp" && : > "$W/sbt-calls"
  printf '#!/bin/sh\necho call >> "%s"\n%s\n' "$W/sbt-calls" "$body" > "$W/bin/sbt" && chmod +x "$W/bin/sbt"
  if [ "$(PATH="$W/bin:$PATH" command -v sbt)" != "$W/bin/sbt" ]; then fail=$((fail + 1)); echo "FAIL  $id  fake sbt does not shadow sbt; not run"; stop_reset; return; fi
  if ! "$REALGIT" -C "$W/proj" init -q || ! ( cd "$W/proj" && "$setup" "$W" ) >/dev/null 2>&1; then
    fail=$((fail + 1)); echo "FAIL  $id  setup failed"; stop_reset; return
  fi
  if [ -n "$STOP_PRE" ] && ! "$STOP_PRE" "$W"; then fail=$((fail + 1)); echo "FAIL  $id  pre-step $STOP_PRE failed"; stop_reset; return; fi
  err="$(jq -cn --arg cwd "$W/proj" '{session_id:"selftest-stop",hook_event_name:"SubagentStop",stop_hook_active:false,cwd:$cwd,agent_id:"a1",agent_type:"test-engineer"}' \
    | env PATH="$W/bin:$PATH" TMPDIR="$W/tmp" CLAUDE_PROJECT_DIR="$W/proj" SCHOLARCHAIN_STOPHOOK_BUDGET="$STOP_BUDGET" SCHOLARCHAIN_STOPHOOK_POLL="$STOP_POLL" ${RUN_SHELL:+"$RUN_SHELL"} "$STOPHOOK" 2>&1 >/dev/null)"; rc=$?
  calls="$(wc -l < "$W/sbt-calls" | tr -d ' ')"
  if [ -n "$STOP_POST" ] && ! "$STOP_POST" "$W"; then post=1; fi
  if [ "$rc" = "$want_rc" ] && [ "$calls" = "$want_calls" ] && [ "$post" -eq 0 ] && { [ -z "$want_msg" ] || case "$err" in *"$want_msg"*) true ;; *) false ;; esac; }; then
    pass=$((pass + 1)); echo "ok    $id  stop hook exit $rc, sbt calls $calls"
  else
    fail=$((fail + 1)); echo "FAIL  $id  stop hook exit $rc (expected $want_rc), sbt calls $calls (expected $want_calls)${want_msg:+, message must contain '$want_msg'}${STOP_POST:+, post-check $STOP_POST status $post}: $(printf '%s' "$err" | head -1 | cut -c1-160)"
  fi
  stop_reset
}
echo "stop hook: $STOPHOOK"
stop_case T-M5 2 1 setup_m5 "'sbt check' failed"
stop_case T-H4 2 0 setup_h4 "internal error"
stop_case T-P1 0 0 setup_p1
# F6 (Phase 4): concurrency. A boot-server collision or an "inputs changed" failure is retried and a
# later pass is accepted (C1, C3); a persistent collision refuses and writes no failure record (C2);
# a live lock holder makes the hook wait, then refuse, and its lock is kept (L1); a dead or old empty
# lock is broken, and the hook's own lock is released on exit (L2, L3); a stop that waited behind a
# run that refreshed the marker is allowed without running sbt (L4); a hung sbt is stopped within
# the budget (B1).
COLLIDE='echo "[error] java.io.IOException: org.scalasbt.ipcsocket.NativeErrorException: [48] Address already in use"; echo "[error]   at sbt.internal.BootServerSocket.newSocket(BootServerSocket.java:1)"'
FIRST_CALL='[ "$(wc -l < "@CALLS@" | tr -d " ")" -le 1 ]'
STOP_SBT_BODY="if $FIRST_CALL; then $COLLIDE; exit 2; fi; exit 0"; STOP_POLL=1
stop_case T-C1 0 2 setup_m5
STOP_SBT_BODY="$COLLIDE; exit 2"; STOP_POLL=1; STOP_POST=post_no_record
stop_case T-C2 2 3 setup_m5 "another sbt process or agent"
STOP_SBT_BODY="if $FIRST_CALL; then echo '[error] markTestRun: relevant inputs changed while tests ran (before: a; after: b)'; exit 1; fi; exit 0"; STOP_POLL=1
stop_case T-C3 0 2 setup_m5
STOP_PRE=pre_live_lock; STOP_POST=post_live_lock_kept; STOP_BUDGET=8; STOP_POLL=1
stop_case T-L1 2 0 setup_m5 "is still running"
STOP_PRE=pre_dead_lock; STOP_POST=post_no_lock
stop_case T-L2 2 1 setup_m5 "'sbt check' failed"
STOP_PRE=pre_old_empty_lock; STOP_POST=post_no_lock
stop_case T-L3 2 1 setup_m5 "'sbt check' failed"
STOP_PRE=pre_refresh_lock; STOP_POLL=1
stop_case T-L4 0 0 setup_ts_stale
STOP_SBT_BODY="sleep 60; exit 0"; STOP_BUDGET=12; STOP_POLL=1; STOP_POST=post_no_lock
stop_case T-B1 2 1 setup_m5 "budget"
# MINOR-2 (G1-D): a first attempt that had the full bound and timed out writes a timed-out failure
# record (B2, unchanged behaviour). A late attempt that times out still refuses but writes no failure
# record: after a lock wait (B3) or after a concurrency retry (B4).
pre_release_lock() {
  local lk; lk="$(stop_lock "$1")"
  mkdir -p "${lk%/*}" && mkdir "$lk" || return 1
  sh -c 'echo "$$" > "$1/pid"; sleep 3; rm -f "$1/pid"; rmdir "$1"' sh "$lk" >/dev/null 2>&1 &
  sleep 1
}
post_timeout_record() { post_no_lock "$1" && grep -qx 'result=timed-out' "$1/tmp/scholarchain-hooks/selftest-stop-a1.failed-check"; }
STOP_SBT_BODY="sleep 60; exit 0"; STOP_BUDGET=12; STOP_POLL=1; STOP_POST=post_timeout_record
stop_case T-B2 2 1 setup_m5 "did not finish within the hook's 12s budget"
STOP_PRE=pre_release_lock; STOP_SBT_BODY="sleep 60; exit 0"; STOP_BUDGET=12; STOP_POLL=1; STOP_POST=post_no_record
stop_case T-B3 2 1 setup_m5 "started late (after waiting for another test-stop hook's lock), so the timeout is not treated as a test failure: no failure record was written"
STOP_SBT_BODY="if $FIRST_CALL; then $COLLIDE; exit 2; fi; sleep 60; exit 0"; STOP_BUDGET=12; STOP_POLL=1; STOP_POST=post_no_record
stop_case T-B4 2 2 setup_m5 "started late (after 1 earlier attempt(s) failed on a concurrency signature), so the timeout is not treated as a test failure: no failure record was written"
# m5 (Phase 4): docs/agents.md section 8.1 rule 2. With no marker and no build, one relevant file
# makes the hook refuse without running sbt (case c); Markdown outside rule 2 alone is the Phase 1
# state and is allowed. In timestamp mode, a newer CONTRACTS.md is stale and a newer README.md is not.
MD_PATHS=""
setup_md() {
  local f
  for f in $MD_PATHS; do mkdir -p "$(dirname "$f")" && echo '# t' > "$f" || return 1; done
  "$REALGIT" add -A && gcommit -m md
}
setup_md_ts() {
  mkdir -p modules/core .claude && echo 'object A' > modules/core/A.scala && echo '// build' > build.sbt \
    && echo '# c' > modules/core/CONTRACTS.md && echo '# r' > README.md && "$REALGIT" add -A && gcommit -m src \
    && echo 'format=selftest' > .claude/.last-test-run && sleep 2 && echo '# changed' >> "$MD_PATHS"
}
MD_PATHS="modules/core/CONTRACTS.md"; stop_case T-MD1 2 0 setup_md "No build exists yet"
MD_PATHS="docs/agent-runs/phase-03/h1-spot-check-worksheet.md"; stop_case T-MD2 2 0 setup_md "No build exists yet"
MD_PATHS="datasets/schemas/dblp.md"; stop_case T-MD3 2 0 setup_md "No build exists yet"
MD_PATHS="datasets/schemas/sub/x.md"; stop_case T-MD4 2 0 setup_md "No build exists yet"
MD_PATHS="datasets/samples/dblp/notes.md"; stop_case T-MD5 2 0 setup_md "No build exists yet"
MD_PATHS="datasets/evidence/dblp/notes.MD"; stop_case T-MD6 2 0 setup_md "No build exists yet"
MD_PATHS="README.md docs/agents.md docs/agent-runs/phase-03/other.md docs/x/CONTRACTS.md modules/hadoop/HADOOP.md modules/core/contracts.md modules/core/sub/CONTRACTS.md datasets/README.md datasets/scripts/notes.md datasets/schemas/x.markdown tests/notes.md prompts/x.md"
stop_case T-MD0 0 0 setup_md
MD_PATHS="modules/core/CONTRACTS.md"; stop_case T-MD7 2 1 setup_md_ts "'sbt check' failed"
MD_PATHS="README.md"; stop_case T-MD8 0 0 setup_md_ts
MD_PATHS=""

echo "== guard self-test: $pass passed, $fail failed, $skip skipped"
[ "$fail" -eq 0 ]
