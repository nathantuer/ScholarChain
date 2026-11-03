#!/usr/bin/env bash
# Stop-hook evidence harness (adapted from repair-03-evidence/bin/stopcase.sh). Builds a fresh
# throwaway git project per case under the scratchpad, puts a counting fake sbt first on PATH (and,
# per case, a fake git that fails exactly one subcommand, or a fake mktemp that fails), uses a
# controlled TMPDIR, pipes SubagentStop JSON into the hook, and prints exit code, sbt call count,
# elapsed seconds and the first message line. Never touches the real repository or its .git, never
# truncates any index, never creates a test marker, and never runs real sbt.
# Usage: stopcase.sh HOOK CASE
set -u
HOOK="$1"; CASE="$2"
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair-04
REAL=/Users/nathan.t/ScholarChain
W="$S/stopwork/$CASE"
chmod 700 "$W/tmp/scholarchain-hooks" 2>/dev/null || true
rm -r -f -- "$W"; mkdir -p "$W/proj" "$W/bin" "$W/tmp"
P="$W/proj"; CNT="$W/sbt-calls"; : > "$CNT"
cat > "$W/bin/sbt" <<EOF
#!/bin/bash
echo call >> "$CNT"
exit "\${FAKE_SBT_RC:-1}"
EOF
chmod +x "$W/bin/sbt"
[ "$(PATH="$W/bin:$PATH" command -v sbt)" = "$W/bin/sbt" ] || { echo "fake sbt does not shadow sbt; abort"; exit 1; }
REALGIT="$(command -v git)"
G() { "$REALGIT" -C "$P" -c user.name=p -c user.email=p@example.invalid -c commit.gpgsign=false -c core.hooksPath=/dev/null "$@"; }
fakegit_fail() { # $1 = subcommand to fail
  printf '#!/bin/sh\ncase "$1" in %s) echo "fatal: simulated git %s failure" >&2; exit 128 ;; esac\nexec "%s" "$@"\n' "$1" "$1" "$REALGIT" > "$W/bin/git"
  chmod +x "$W/bin/git"
}
G init -q
mkdir -p "$P/modules/core" "$P/docs"
echo '# doc' > "$P/docs/x.md"
G add -A && G commit -q --no-verify -m base
export FAKE_SBT_RC=1
case "$CASE" in
  h4-statefile)   echo 'object A' > "$P/modules/core/A.scala"; : > "$W/tmp/scholarchain-hooks" ;;
  h4-statenoperm) echo 'object A' > "$P/modules/core/A.scala"; mkdir -p "$W/tmp/scholarchain-hooks"; chmod 000 "$W/tmp/scholarchain-hooks" ;;
  h4-statefile-nosrc) : > "$W/tmp/scholarchain-hooks" ;;
  h4-gitstatus)   echo 'object A' > "$P/modules/core/A.scala"; fakegit_fail status ;;
  h4-gitstatus-nosrc) fakegit_fail status ;;
  h4-lsfiles)     echo 'object A' > "$P/modules/core/A.scala"; G add -A; G commit -q --no-verify -m src; fakegit_fail ls-files ;;
  h4-mktemp)      echo 'object A' > "$P/modules/core/A.scala"; printf '#!/bin/sh\necho "mktemp: simulated failure" >&2\nexit 1\n' > "$W/bin/mktemp"; chmod +x "$W/bin/mktemp" ;;
  m5-committed)   echo 'object A' > "$P/modules/core/A.scala"; G add -A; G commit -q --no-verify -m src ;;
  m5-committed-build) echo 'object A' > "$P/modules/core/A.scala"; echo '// b' > "$P/build.sbt"; G add -A; G commit -q --no-verify -m src ;;
  m5-committed-build-pass) echo 'object A' > "$P/modules/core/A.scala"; echo '// b' > "$P/build.sbt"; G add -A; G commit -q --no-verify -m src; export FAKE_SBT_RC=0 ;;
  m5-stashed)     echo 'object A' > "$P/modules/core/A.scala"; G add -A; G commit -q --no-verify -m src; echo 'object B' > "$P/modules/core/A.scala"; G stash -q ;;
  m5-excluded)    echo 'object A' > "$P/modules/core/A.scala"; echo 'modules/' >> "$P/.git/info/exclude" ;;
  ok-phase1)      : ;;  # only docs and Markdown: no relevant source -> allow (Phase 1 must not deadlock)
  ok-mirror-real) # mirror of the real repository's current file list (names only; contents are placeholders)
                  rm -r -f -- "$P"; mkdir -p "$P"; G init -q
                  "$REALGIT" -C "$REAL" ls-tree -r HEAD --name-only > "$W/tracked.txt"
                  "$REALGIT" -C "$REAL" ls-files -co > "$W/all.txt"   # includes ignored files
                  while IFS= read -r f; do mkdir -p "$P/$(dirname "$f")"; echo placeholder > "$P/$f"; done < "$W/all.txt"
                  while IFS= read -r f; do mkdir -p "$P/$(dirname "$f")"; echo placeholder > "$P/$f"; G add -- "$f"; done < "$W/tracked.txt"
                  G commit -q --no-verify -m head-mirror
                  echo "  mirror: $(wc -l < "$W/all.txt" | tr -d ' ') files, $(wc -l < "$W/tracked.txt" | tr -d ' ') tracked" ;;
  ok-untracked-nobuild) echo 'object A' > "$P/modules/core/A.scala" ;;  # case (c): refuse, 0 sbt calls
  ok-build-pass)  echo 'object A' > "$P/modules/core/A.scala"; echo '// b' > "$P/build.sbt"; export FAKE_SBT_RC=0 ;;
  ok-build-fail)  echo 'object A' > "$P/modules/core/A.scala"; echo '// b' > "$P/build.sbt" ;;
  *) echo "unknown case $CASE"; exit 1 ;;
esac
J="$(jq -cn --arg cwd "$P" '{session_id:"stopcase",hook_event_name:"SubagentStop",stop_hook_active:false,cwd:$cwd,agent_id:"a1",agent_type:"test-engineer"}')"
start=$(date +%s)
err="$(printf '%s' "$J" | env PATH="$W/bin:$PATH" TMPDIR="$W/tmp" CLAUDE_PROJECT_DIR="$P" "$HOOK" 2>&1 >/dev/null)"; rc=$?
el=$(( $(date +%s) - start ))
calls=$(wc -l < "$CNT" | tr -d ' ')
chmod 700 "$W/tmp/scholarchain-hooks" 2>/dev/null || true
printf '%-24s exit=%s sbt_calls=%s elapsed=%ss  %s\n' "$CASE" "$rc" "$calls" "$el" "$(printf '%s' "$err" | tr '\n' ' ' | cut -c1-190)"
