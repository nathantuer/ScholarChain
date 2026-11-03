#!/usr/bin/env bash
# M3 test-stop hook cases (scratchpad only). Usage: m3-run.sh <hook> <label> [full|loopcmp]
# Uses the fixture repos from m3-setup.sh, a fake sbt on PATH (call counter), and a private
# TMPDIR. Never touches /Users/nathan.t/ScholarChain and never writes any test marker.
set -uo pipefail
HOOK="$1"; LABEL="$2"; MODE="${3:-full}"
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair-02
M="$S/m3"
ST="$M/state-$LABEL"
[ -d "$ST" ] && rm -r -f -- "$ST"
mkdir -p "$ST"
CALLS="$M/sbt-calls-$LABEL"; : > "$CALLS"
REC="$ST/scholarchain-hooks/m3-a1.failed-check"
SRC=modules/core/src/main/scala/A.scala
pass=0; fail=0; n=0

reset_repo() { # restore the committed fixture content
  printf 'object A { val v = 1 }\n' > "$1/$SRC"
  touch -t 202601010000 "$1/$SRC"
}
setsrc() { # $1 repo, $2 content, $3 touch stamp
  printf '%s\n' "$2" > "$1/$SRC"; touch -t "$3" "$1/$SRC"
}
calls() { wc -l < "$CALLS" | tr -d ' '; }

hook() { # $1 id, $2 repo, $3 stop_active, $4 fake sbt rc, $5 expect rc, $6 expect calls delta, $7 description
  local id="$1" repo="$2" sa="$3" sbtrc="$4" erc="$5" ecalls="$6" desc="$7" before after rc err res
  before="$(calls)"
  err="$(jq -cn --arg cwd "$repo" --argjson sa "$sa" '{session_id:"m3",hook_event_name:"SubagentStop",stop_hook_active:$sa,agent_id:"a1",agent_type:"test-engineer",cwd:$cwd}' \
        | CLAUDE_PROJECT_DIR="$repo" TMPDIR="$ST" PATH="$M/fakebin:$PATH" SBT_CALLS_FILE="$CALLS" FAKE_SBT_RC="$sbtrc" "$HOOK" 2>&1 >"$ST/stdout-$id")"; rc=$?
  after="$(calls)"
  local d=$((after - before))
  if [ "$rc" = "$erc" ] && [ "$d" = "$ecalls" ]; then res=PASS; pass=$((pass + 1)); else res=FAIL; fail=$((fail + 1)); fi
  n=$((n + 1))
  printf '%s\t%s\texit=%s(expect %s)\tsbt-calls=%s(expect %s)\tstop_hook_active=%s\tfake-sbt-rc=%s\t%s\n' "$res" "$id" "$rc" "$erc" "$d" "$ecalls" "$sa" "$sbtrc" "$desc"
  printf '        stderr: %s\n' "$(printf '%s' "$err" | tr '\n' ' ' | cut -c1-330)"
  local out; out="$(cat "$ST/stdout-$id")"; [ -n "$out" ] && printf '        stdout: %s\n' "$(printf '%s' "$out" | tr '\n' ' ' | cut -c1-300)"
  LAST_ERR="$err"
  return 0
}
LAST_ERR=""
msg_has() { # $1 id, $2 literal text the last stderr must contain
  n=$((n + 1))
  case "$LAST_ERR" in
    *"$2"*) pass=$((pass + 1)); printf 'PASS\t%s\tmessage contains "%s"\n' "$1" "$2" ;;
    *) fail=$((fail + 1)); printf 'FAIL\t%s\tmessage lacks "%s"\n' "$1" "$2" ;;
  esac
}

echo "# hook=$HOOK sha256=$(shasum -a 256 "$HOOK" | awk '{print $1}') label=$LABEL mode=$MODE"
echo "# real sbt on PATH outside the fake: $(PATH="${PATH}" command -v sbt || echo none)"
echo "# sbt resolved by hook PATH: $(PATH="$M/fakebin:$PATH" command -v sbt)"
reset_repo "$M/R"; reset_repo "$M/NB"; reset_repo "$M/RH"; reset_repo "$M/RH2"

if [ "$MODE" = "loopcmp" ]; then
  setsrc "$M/R" 'object A { val v = 2 }' 202601010101
  hook L1 "$M/R" false 1 2 1 "build present, sbt fails (fresh stop)"
  for i in 1 2 3 4 5; do
    hook "L2.$i" "$M/R" true 1 2 0 "stop_hook_active, unchanged inputs, attempt $i (old hook: loop-break expected at attempt 3)"
  done
  echo "# SUMMARY $LABEL: $pass pass, $fail fail ($n cases)"
  exit 0
fi

# T1 (a) no relevant change -> allow
hook T1 "$M/R" false 1 0 0 "(a) clean tree, no relevant change -> allow"
# T2 (c) no build -> refuse naming the command
setsrc "$M/NB" 'object A { val v = 2 }' 202601010101
hook T2 "$M/NB" false 1 2 0 "(c) no build.sbt, relevant change -> refuse, names sbt check"
msg_has T2m "sbt check"
# T3 (b) build present, sbt fails -> refuse, record written
setsrc "$M/R" 'object A { val v = 2 }' 202601010101
hook T3 "$M/R" false 1 2 1 "(b) build present, sbt fails -> refuse"
[ -f "$REC" ] && echo "        record: $(tr '\n' ' ' < "$REC" | cut -c1-260)" || echo "        record: MISSING"
# T4 stop loop, unchanged inputs -> refuse without calling sbt, repeatedly (no loop-break)
for i in 1 2 3 4 5; do
  hook "T4.$i" "$M/R" true 1 2 0 "stop_hook_active, unchanged inputs, attempt $i -> refuse, sbt not called"
done
msg_has T4m "sbt check"
msg_has T4n "not re-run"
# T5 inputs changed -> reruns
setsrc "$M/R" 'object A { val v = 3 }' 202601010202
hook T5 "$M/R" true 1 2 1 "stop_hook_active, inputs changed -> sbt re-run, fails -> refuse"
# T6 failure record deleted -> reruns and refuses
rm -f -- "$REC"
hook T6a "$M/R" true 1 2 1 "record deleted -> sbt re-run, fails -> refuse"
# T6b record tampered: fingerprint line edited, checksum kept
sed -i '' 's/^fingerprint=timestamp:./fingerprint=timestamp:X/' "$REC"
hook T6b "$M/R" true 1 2 1 "record fingerprint edited (checksum mismatch) -> re-run, refuse"
# T6c record replaced by garbage
printf 'garbage\n' > "$REC"
hook T6c "$M/R" true 1 2 1 "record is garbage -> re-run, refuse"
# T6d record unreadable
chmod 000 "$REC"
hook T6d "$M/R" true 1 2 1 "record unreadable (mode 000) -> re-run, refuse"
chmod 600 "$REC"
# T6e record is a symlink to a valid record copy
cp "$REC" "$ST/rec-copy"; rm -f -- "$REC"; ln -s "$ST/rec-copy" "$REC"
hook T6e "$M/R" true 1 2 1 "record is a symlink -> ignored, re-run, refuse"
# T6f forged record with a correct checksum but result=passed -> ignored (a record never allows)
fp="$(sed -n '2p' "$REC")"; rm -f -- "$REC"
body="$(printf 'format=scholarchain-test-failure/v1\n%s\nkey=m3-a1\nresult=passed\nrecorded-at=2026-11-02T00:00:00Z' "$fp")"
{ printf '%s\n' "$body"; printf 'checksum=%s\n' "$(printf '%s\n' "$body" | shasum -a 256 | awk '{print $1}')"; } > "$REC"
hook T6f "$M/R" true 1 2 1 "forged record result=passed -> ignored, re-run, refuse"
# T6g record of another session-agent key -> ignored
body="$(printf 'format=scholarchain-test-failure/v1\n%s\nkey=other-key\nresult=failed\nrecorded-at=2026-11-02T00:00:00Z' "$fp")"
{ printf '%s\n' "$body"; printf 'checksum=%s\n' "$(printf '%s\n' "$body" | shasum -a 256 | awk '{print $1}')"; } > "$REC"
hook T6g "$M/R" true 1 2 1 "record with another key -> ignored, re-run, refuse"
# T6h control: the record written by the hook in T6g is valid, so the next loop attempt skips sbt
hook T6h "$M/R" true 1 2 0 "control: valid record, unchanged -> refuse, sbt not called"
# T7 fresh stop (stop_hook_active=false) with a valid record and unchanged inputs -> reruns
hook T7 "$M/R" false 1 2 1 "fresh stop, valid record, unchanged -> sbt re-run (only loop attempts skip), refuse"
# T8 sbt passes -> allow, record removed
setsrc "$M/R" 'object A { val v = 4 }' 202601010303
hook T8 "$M/R" true 0 0 1 "(b) inputs changed, sbt passes -> allow"
[ -e "$REC" ] && echo "        record after allow: STILL PRESENT" || echo "        record after allow: removed"

# Hash mode (marker with format v1 and a stale inputs-sha256)
setsrc "$M/RH" 'object A { val v = 2 }' 202601010101
hook TH1 "$M/RH" false 1 2 1 "hash mode, stale hash, sbt fails -> refuse"
[ -f "$REC" ] && echo "        record fingerprint: $(sed -n '2p' "$REC")" || echo "        record: MISSING"
hook TH2 "$M/RH" true 1 2 0 "hash mode, stop_hook_active, unchanged -> refuse, sbt not called"
touch -t 202701010000 "$M/RH/$SRC"
hook TH3 "$M/RH" true 1 2 0 "hash mode, mtime changed but content identical -> same section 8.1 hash, sbt not called"
setsrc "$M/RH" 'object A { val v = 3 }' 202701010000
hook TH4 "$M/RH" true 1 2 1 "hash mode, content changed (same mtime as before) -> re-run, refuse"
setsrc "$M/RH" 'object A { val v = 4 }' 202701010000
hook TH5 "$M/RH" true 0 0 1 "hash mode, content changed, sbt passes -> allow"
hook TH6 "$M/RH2" false 1 0 0 "(a) hash mode, marker hash equals inputs -> allow"
hook TH7 "$M/RH2" true 1 0 0 "(a) hash mode fresh, stop_hook_active -> allow"

reset_repo "$M/R"; reset_repo "$M/NB"; reset_repo "$M/RH"
echo "# SUMMARY $LABEL: $pass pass, $fail fail ($n cases); total fake sbt calls: $(calls)"
[ "$fail" -eq 0 ]
