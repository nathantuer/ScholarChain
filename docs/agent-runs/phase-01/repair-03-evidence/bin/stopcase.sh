#!/usr/bin/env bash
# Stop-hook reproduction harness. Builds a fresh throwaway git project per case under the scratchpad,
# puts a counting fake sbt (and optionally a slow fake git) first on PATH, uses a controlled TMPDIR,
# pipes SubagentStop JSON into the hook, and prints exit code, sbt call count, and elapsed seconds.
# Never touches the real repository and never runs real sbt.
# Usage: stopcase.sh HOOK CASE
set -u
HOOK="$1"; CASE="$2"
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair-03
W="$S/stopwork/$CASE"
rm -r -f -- "$W"; mkdir -p "$W/proj" "$W/bin" "$W/tmp"
P="$W/proj"; CNT="$W/sbt-calls"; : > "$CNT"
cat > "$W/bin/sbt" <<EOF
#!/bin/bash
echo call >> "$CNT"
[ -n "\${FAKE_SBT_SLEEP:-}" ] && sleep "\$FAKE_SBT_SLEEP"
exit "\${FAKE_SBT_RC:-1}"
EOF
chmod +x "$W/bin/sbt"
REALGIT="$(command -v git)"
git -C "$P" init -q
mkdir -p "$P/modules/core" "$P/docs"
echo '# doc' > "$P/docs/x.md"
git -C "$P" add -A && git -C "$P" -c user.name=p -c user.email=p@example.invalid commit -qm base
export FAKE_SBT_RC=1
unset FAKE_SBT_SLEEP SC_VTR_DEADLINE
case "$CASE" in
  h4-statefile)   echo 'object A' > "$P/modules/core/A.scala"; : > "$W/tmp/scholarchain-hooks" ;;
  h4-statenoperm) echo 'object A' > "$P/modules/core/A.scala"; mkdir -p "$W/tmp/scholarchain-hooks"; chmod 000 "$W/tmp/scholarchain-hooks" ;;
  h4-gitfail)     echo 'object A' > "$P/modules/core/A.scala"; : > "$P/.git/index" ;;
  m5-committed)   echo 'object A' > "$P/modules/core/A.scala"; git -C "$P" add -A; git -C "$P" -c user.name=p -c user.email=p@example.invalid commit -qm src ;;
  m5-committed-build) echo 'object A' > "$P/modules/core/A.scala"; echo '// b' > "$P/build.sbt"; git -C "$P" add -A; git -C "$P" -c user.name=p -c user.email=p@example.invalid commit -qm src ;;
  m6-slowgit)     echo 'object A' > "$P/modules/core/A.scala"
                  printf '#!/bin/bash\nsleep 12\nexec "%s" "$@"\n' "$REALGIT" > "$W/bin/git"; chmod +x "$W/bin/git"; export SC_VTR_DEADLINE=4 ;;
  ok-phase1)      : ;;  # only docs and Markdown: no relevant source -> allow (Phase 1 must not deadlock)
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
printf '%-22s exit=%s sbt_calls=%s elapsed=%ss  %s\n' "$CASE" "$rc" "$calls" "$el" "$(printf '%s' "$err" | tr '\n' ' ' | cut -c1-170)"
