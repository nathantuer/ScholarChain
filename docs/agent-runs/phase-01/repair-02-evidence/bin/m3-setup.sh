#!/usr/bin/env bash
# M3 fixture setup (scratchpad only). Creates throwaway git repos and a fake sbt.
# Never touches /Users/nathan.t/ScholarChain. Does not create any test marker: markers for the
# hash-mode repos are written separately with the Write tool.
set -euo pipefail
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair-02
M="$S/m3"
case "$M" in "$S"/m3) ;; *) echo "bad M"; exit 1 ;; esac
[ -d "$M" ] && rm -r -f -- "$M"
mkdir -p "$M/fakebin" "$M/state"

# Fake sbt: records every invocation, exits with $FAKE_SBT_RC (default 1 = failing build).
cat > "$M/fakebin/sbt" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "sbt $*" >> "${SBT_CALLS_FILE:?}"
echo "[fake sbt] args: $*"
if [ "${FAKE_SBT_RC:-1}" -eq 0 ]; then echo "[fake sbt] success"; else echo "[error] fake sbt check failed"; fi
exit "${FAKE_SBT_RC:-1}"
EOF
chmod +x "$M/fakebin/sbt"
: > "$M/sbt-calls"

mkrepo() { # $1 dir, $2 with-build (1/0)
  mkdir -p "$1/modules/core/src/main/scala" "$1/.claude"
  ( cd "$1"
    git init -q
    git config user.email m3@example.invalid
    git config user.name m3-fixture
    [ "$2" -eq 1 ] && printf 'lazy val root = project\n' > build.sbt
    printf 'object A { val v = 1 }\n' > modules/core/src/main/scala/A.scala
    git add -A
    git commit -q -m fixture
  )
}
mkrepo "$M/R" 1      # timestamp mode (no marker), build present
mkrepo "$M/NB" 0     # no build
mkrepo "$M/RH" 1     # hash mode, stale marker (written later with the Write tool)
mkrepo "$M/RH2" 1    # hash mode, fresh marker (written later with the Write tool)

# Print the section 8.1 inputs hash of RH2 so the fresh marker can be written for it.
cd "$M/RH2"
h="$(git ls-files -co --exclude-standard -z | tr '\0' '\n' | while IFS= read -r f; do
  case "$f" in .claude/*|*.md) continue ;; esac
  [ -f "$f" ] && printf '%s\n' "$f"; done | LC_ALL=C sort | while IFS= read -r f; do shasum -a 256 "$f"; done | shasum -a 256 | awk '{print $1}')"
echo "RH2 inputs-sha256=$h"
echo "setup done: $M"
