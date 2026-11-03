#!/usr/bin/env bash
# ScholarChain test-stop hook (floor invariant 2; matrix v1 decision D4, hybrid design).
#
# Wired in .claude/settings.json to BOTH the Stop event (orchestrator / main thread) and the
# SubagentStop event (every subagent). Hook timeout in settings: 900 s. The internal bound for
# `sbt check` is 840 s, so this script always decides before Claude Code's timeout fires (a hook
# timeout would otherwise be a non-blocking error, which would let completion through).
#
# D4 behavior:
#   (a) no relevant source changed since the marker .claude/.last-test-run -> allow completion.
#   (b) marker missing or stale and the build exists (build.sbt present) -> run `sbt check` with a
#       bounded timeout; refuse completion unless it passes.
#   (c) marker missing or stale and no build exists yet -> refuse, naming the required test command.
#
# "Relevant source" (D4 hardening 3), repository-relative:
#   build.sbt and any *.sbt; .scalafmt.conf; project/**; modules/** (sources, tests, and module
#   configuration); tests/**; datasets/** and prompts/** (inputs read by contract and evaluation
#   tests); any *.scala, *.sc, *.java file anywhere.
#   Excluded: Markdown (*.md, *.markdown), .claude/** (control plane), docs/**, .git/**, and build
#   output (target/, .bsp/, .bloop/, .metals/, .idea/).
#
# "Changed since the marker":
#   * Hash mode (D4 item 4, prepared): if the marker contains the lines
#       format=scholarchain-test-marker/v1
#       inputs-sha256=<64 hex>
#     the hook recomputes the input hash (algorithm below) and the marker is fresh only when the
#     hashes are equal. The exact format must be confirmed by build-engineer's markTestRun in
#     Phase 2; any other or missing format falls back to timestamp mode.
#     Hash algorithm v1: list every relevant file from `git ls-files -co --exclude-standard`
#     (tracked plus untracked, not ignored) that exists, sort with LC_ALL=C, emit one line
#     "<sha256 of file>  <path>" per file (shasum -a 256 format), and take sha256 of the
#     concatenated lines.
#   * Marker missing (MED-5, D4(b)/(c)): every relevant file that exists counts, tracked or
#     untracked, ignored or not (`git ls-files -co`), together with the `git status` candidates.
#     If any exists -> stale, so a commit, stash, ignore or exclude entry, or assume-unchanged flag
#     cannot hide untested source. Only when no relevant file exists at all is there nothing to
#     test (case a); this is the Phase 1 state, where only Markdown, .claude/** and docs/** exist.
#   * Timestamp mode (fallback, marker present): candidate paths come from `git status --porcelain
#     -z --untracked-files=all` (modified, added, renamed, deleted, untracked), filtered to relevant
#     source. If none -> fresh (case a). A deleted relevant path -> stale. Otherwise stale if any
#     candidate's mtime is newer than the marker's mtime.
#
# No loop-break (D4(b) "refuses completion unless it passes"; floor invariant 2): the hook NEVER
# lets completion through while tests are not current and `sbt check` has not passed. Claude Code
# sets stop_hook_active=true when the model is already continuing because of a stop hook; the hook
# still re-evaluates every time (an agent that ran the tests and refreshed the marker is let through).
#
# Avoiding repeated test runs: after a failed or timed-out `sbt check`, the hook writes a failure
# record keyed to the input fingerprint (the section 8.1 inputs hash in hash mode; otherwise the
# timestamp-mode fingerprint of changed paths and their mtimes). When stop_hook_active is true and
# the current fingerprint equals a VALID failure record, the hook refuses at once without re-running
# `sbt check`. Fail closed: a missing, unreadable, malformed, or checksum-mismatched record is
# ignored, so `sbt check` runs again (bounded) and completion is refused unless it passes. A record
# can only ever cause a refusal, never an allow.
# Tradeoff (disclosed): with a permanently failing build, the agent is refused on every stop attempt
# until the human interrupts it.
#
# Exit codes: 0 = allow; 2 = refuse completion (reason on stderr). Internal errors fail closed (2)
# with an actionable message, never an allow (HIGH-4): the state directory cannot be created or is
# not a writable directory; mktemp fails; `git status` or `git ls-files` exits non-zero; hashing a
# relevant file fails or yields no valid sha256; a file time cannot be read.
# Bash 3.2 compatible. Strict mode: -u and pipefail (see guard-dangerous.sh for why not -e).

set -uo pipefail

trap 'rc=$?; if [ "$rc" -ne 0 ] && [ "$rc" -ne 2 ]; then echo "verify-tests-ran.sh: internal error (status $rc); refusing completion (fail closed). Report BLOCKED-ON factory-engineer." >&2; exit 2; fi' EXIT

TEST_CMD="sbt check"
SBT_TIMEOUT=840

INPUT="$(cat)"
if ! command -v jq >/dev/null 2>&1; then
  echo "verify-tests-ran.sh: jq is not installed; cannot evaluate the test gate. Human: install jq and restart Claude Code." >&2
  exit 2
fi
jget() { printf '%s' "$INPUT" | jq -r "$1 // empty" 2>/dev/null || true; }

EVENT="$(jget '.hook_event_name')"
STOP_ACTIVE="$(jget '.stop_hook_active')"
SESSION="$(jget '.session_id')"
AGENT_ID="$(jget '.agent_id')"
AGENT_TYPE="$(jget '.agent_type')"
CWD="$(jget '.cwd')"
WHO="${AGENT_TYPE:-orchestrator}"

ROOT="${CLAUDE_PROJECT_DIR:-}"
if [ -z "$ROOT" ]; then
  if [ -n "$CWD" ] && [ -d "$CWD" ]; then
    ROOT="$(cd "$CWD" && git rev-parse --show-toplevel 2>/dev/null || printf '%s' "$CWD")"
  else
    ROOT="$(pwd)"
  fi
fi
ROOT="${ROOT%/}"
cd "$ROOT" || { echo "verify-tests-ran.sh: cannot cd to repository root $ROOT" >&2; exit 2; }
MARKER="$ROOT/.claude/.last-test-run"

# Internal error: refuse (exit 2) with an actionable message; never allow (HIGH-4, D4(b), floor 2).
internal_error() { # $1 = what failed, $2 = how to fix it
  printf 'verify-tests-ran.sh refused completion for %s (%s): internal error: %s.\nThe test gate cannot be evaluated, so completion is refused (fail closed, D4(b), floor invariant 2).\nFix: %s. Then stop again.\nIf you cannot fix it, end with STATUS: BLOCKED-ON, BLOCKED-ON OWNER: factory-engineer (hook) or the human (environment), and this message as evidence.\n' "$WHO" "${EVENT:-Stop}" "$1" "$2" >&2
  exit 2
}

STATE_DIR="${TMPDIR:-/tmp}"; STATE_DIR="${STATE_DIR%/}/scholarchain-hooks"
if ! mkdir -p "$STATE_DIR" 2>/dev/null || [ ! -d "$STATE_DIR" ] || [ ! -w "$STATE_DIR" ] || [ ! -x "$STATE_DIR" ]; then
  internal_error "the hook state directory $STATE_DIR cannot be created or is not a writable directory" "make $STATE_DIR a writable directory owned by you (remove it if it is a regular file; chmod u+rwx it if its mode was changed), or start Claude Code with TMPDIR set to a writable directory"
fi
KEY="$(printf '%s-%s' "${SESSION:-nosession}" "${AGENT_ID:-main}" | tr -c 'A-Za-z0-9_-' '_')"
FAILED_REC="$STATE_DIR/$KEY.failed-check"
FAILED_FORMAT="format=scholarchain-test-failure/v1"

sha256_stdin() {
  if command -v shasum >/dev/null 2>&1; then shasum -a 256 | awk '{print $1}'
  else sha256sum | awk '{print $1}'; fi
}
sha256_file() {
  if command -v shasum >/dev/null 2>&1; then shasum -a 256 "$1"
  else sha256sum "$1"; fi
}
mtime() { # prints the mtime in epoch seconds; returns 1 when it cannot be read
  local t
  if stat -f %m "$1" >/dev/null 2>&1; then t="$(stat -f %m "$1" 2>/dev/null)"; else t="$(stat -c %Y "$1" 2>/dev/null)"; fi
  case "$t" in ''|*[!0-9]*) return 1 ;; esac
  printf '%s' "$t"
}
new_tmp() { # $1 = name stem; prints a fresh temp file path in STATE_DIR, or refuses (HIGH-4)
  local t
  t="$(mktemp "$STATE_DIR/$1.XXXXXX" 2>/dev/null)" && [ -n "$t" ] && [ -f "$t" ] && { printf '%s' "$t"; return 0; }
  return 1
}

is_relevant() {
  case "$1" in
    .git/*|.claude/*|docs/*) return 1 ;;
    target/*|*/target/*|.bsp/*|*/.bsp/*|.bloop/*|*/.bloop/*|.metals/*|*/.metals/*|.idea/*|*/.idea/*) return 1 ;;
    *.md|*.MD|*.markdown) return 1 ;;
    build.sbt|*.sbt|.scalafmt.conf) return 0 ;;
    project/*|modules/*|tests/*|datasets/*|prompts/*) return 0 ;;
    *.scala|*.sc|*.java) return 0 ;;
  esac
  return 1
}

allow() {
  rm -f "$FAILED_REC" 2>/dev/null || true
  exit 0
}

# Every refusal exits 2. There is no refusal counter and no pass-through (M3, D4(b)).
refuse() { # $1 = message
  printf 'verify-tests-ran.sh refused completion for %s (%s):\n%s\n' "$WHO" "${EVENT:-Stop}" "$1" >&2
  printf "Completion stays refused until '%s' passes or the tests are current; this hook never lets completion through otherwise. If you cannot make the tests pass, end with STATUS: FAILED or STATUS: BLOCKED-ON and the evidence (never COMPLETE); the human must then interrupt the session.\n" "$TEST_CMD" >&2
  exit 2
}

# Failure record (avoids re-running a failed `sbt check` for unchanged inputs inside a stop loop).
# Format, one field per line, the last line a sha256 over the first five lines:
#   format=scholarchain-test-failure/v1 / fingerprint=<fp> / key=<session-agent key> /
#   result=failed|timed-out / recorded-at=<ISO-8601 UTC> / checksum=<sha256>
# The checksum detects truncation, corruption, and hand edits; it is not a secret-keyed MAC. That is
# acceptable because a record can only shorten the path to a refusal: it never allows completion.
write_failure_record() { # $1 fingerprint, $2 result
  local body tmp
  body="$(printf '%s\nfingerprint=%s\nkey=%s\nresult=%s\nrecorded-at=%s' "$FAILED_FORMAT" "$1" "$KEY" "$2" "$(date -u +%Y-%m-%dT%H:%M:%SZ)")"
  tmp="$(mktemp "$STATE_DIR/$KEY.failed-check.XXXXXX" 2>/dev/null)" || return 0
  if { printf '%s\n' "$body"; printf 'checksum=%s\n' "$(printf '%s\n' "$body" | sha256_stdin)"; } > "$tmp" 2>/dev/null; then
    mv -f "$tmp" "$FAILED_REC" 2>/dev/null || rm -f "$tmp" 2>/dev/null || true
  else
    rm -f "$tmp" 2>/dev/null || true
  fi
  return 0
}

# Returns 0 only for an intact record of exactly fingerprint $1 under this session-agent key.
# Anything else (missing, symlink, unreadable, wrong line count or field, bad checksum) returns 1,
# which makes the caller run `sbt check` again (fail closed).
valid_failure_record_for() { # $1 fingerprint
  local content body sum
  [ -f "$FAILED_REC" ] && [ ! -L "$FAILED_REC" ] && [ -r "$FAILED_REC" ] || return 1
  content="$(cat "$FAILED_REC" 2>/dev/null)" || return 1
  [ "$(printf '%s\n' "$content" | wc -l | tr -d ' ')" = "6" ] || return 1
  body="$(printf '%s\n' "$content" | sed -n '1,5p')"
  sum="$(printf '%s\n' "$content" | sed -n '6p')"
  [ "$(printf '%s\n' "$body" | sed -n '1p')" = "$FAILED_FORMAT" ] || return 1
  [ "$(printf '%s\n' "$body" | sed -n '2p')" = "fingerprint=$1" ] || return 1
  [ "$(printf '%s\n' "$body" | sed -n '3p')" = "key=$KEY" ] || return 1
  case "$(printf '%s\n' "$body" | sed -n '4p')" in result=failed|result=timed-out) ;; *) return 1 ;; esac
  [ "$sum" = "checksum=$(printf '%s\n' "$body" | sha256_stdin)" ]
}

# ---------------------------------------------------------------------------------------------
# Collect candidate changed paths
# ---------------------------------------------------------------------------------------------
CHANGED=""      # newline-separated relevant paths
DELETED=0
IN_GIT=0
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  IN_GIT=1
  STATUS_TMP="$(new_tmp status)" || internal_error "mktemp failed in $STATE_DIR" "make $STATE_DIR writable (and the disk not full), or set TMPDIR to a writable directory"
  if ! gerr="$(git status --porcelain=v1 -z --untracked-files=all 2>&1 >"$STATUS_TMP")"; then
    rm -f "$STATUS_TMP"
    internal_error "'git status' failed in $ROOT ($(printf '%s' "$gerr" | head -1))" "run 'git status' at the repository root and repair what it reports (for example a damaged .git/index or a stale .git/index.lock); the human repairs repository damage"
  fi
  expect_orig=0
  while IFS= read -r -d '' entry; do
    if [ "$expect_orig" -eq 1 ]; then
      expect_orig=0
      p="$entry"
      is_relevant "$p" && CHANGED="$CHANGED$p"$'\n'
      continue
    fi
    xy="${entry:0:2}"
    p="${entry:3}"
    case "$xy" in R*|C*|?R|?C) expect_orig=1 ;; esac
    if is_relevant "$p"; then
      CHANGED="$CHANGED$p"$'\n'
      [ ! -e "$p" ] && DELETED=1
    fi
  done < "$STATUS_TMP"
  rm -f "$STATUS_TMP"
else
  # Not a git work tree: every existing relevant file is a candidate.
  while IFS= read -r p; do
    p="${p#./}"
    is_relevant "$p" && CHANGED="$CHANGED$p"$'\n'
  done <<EOF
$(find . -type f \( -path ./.git -o -path ./.claude -o -path ./docs \) -prune -o -type f -print 2>/dev/null)
EOF
fi
CHANGED="$(printf '%s' "$CHANGED" | sed '/^$/d' | LC_ALL=C sort -u)"

# Every relevant file that exists, tracked or untracked, LC_ALL=C sorted, one per line, into
# RELEVANT_ALL. Default: not ignored (`--exclude-standard`, the section 8.1 hash input). With
# --include-ignored (marker missing, MED-5): ignored and .git/info/exclude'd files count too; build
# output is still dropped by is_relevant. Runs in the main shell (never inside $(...)) so that
# internal_error exits the hook. Any git or mktemp failure refuses (HIGH-4).
RELEVANT_ALL=""
collect_relevant_all() { # [--include-ignored]
  local lsf f gerr excl="--exclude-standard"
  [ "${1:-}" = "--include-ignored" ] && excl=""
  lsf="$(new_tmp ls-files)" || internal_error "mktemp failed in $STATE_DIR" "make $STATE_DIR writable (and the disk not full), or set TMPDIR to a writable directory"
  if ! gerr="$(git ls-files -co ${excl:+"$excl"} -z 2>&1 >"$lsf")"; then
    rm -f "$lsf"
    internal_error "'git ls-files' failed in $ROOT ($(printf '%s' "$gerr" | head -1))" "run 'git ls-files -co' at the repository root and repair what it reports; the human repairs repository damage"
  fi
  RELEVANT_ALL=""
  while IFS= read -r -d '' f; do
    if [ -f "$f" ] && is_relevant "$f"; then RELEVANT_ALL="$RELEVANT_ALL$f"$'\n'; fi
  done < "$lsf"
  rm -f "$lsf"
  RELEVANT_ALL="$(printf '%s' "$RELEVANT_ALL" | sed '/^$/d' | LC_ALL=C sort)"
}

# ---------------------------------------------------------------------------------------------
# Freshness
# ---------------------------------------------------------------------------------------------
MODE="timestamp"
STALE=0
REASON=""
have=""
if [ -f "$MARKER" ] && grep -q '^format=scholarchain-test-marker/v1$' "$MARKER" 2>/dev/null && grep -Eq '^inputs-sha256=[0-9a-f]{64}$' "$MARKER" 2>/dev/null; then
  MODE="hash"
  want="$(grep -E '^inputs-sha256=' "$MARKER" | head -1 | cut -d= -f2)"
  if [ "$IN_GIT" -eq 1 ]; then
    # Hash algorithm v1 (section 8.1). Each step is checked; a failure refuses (HIGH-4).
    collect_relevant_all
    HASH_TMP="$(new_tmp hash)" || internal_error "mktemp failed in $STATE_DIR" "make $STATE_DIR writable (and the disk not full), or set TMPDIR to a writable directory"
    while IFS= read -r f; do
      [ -z "$f" ] && continue
      if ! sha256_file "$f" >> "$HASH_TMP" 2>/dev/null; then
        rm -f "$HASH_TMP"
        internal_error "hashing the relevant file $f failed" "check that $f is readable and that shasum or sha256sum works"
      fi
    done <<EOF
$RELEVANT_ALL
EOF
    if ! have="$(sha256_stdin < "$HASH_TMP")"; then rm -f "$HASH_TMP"; internal_error "computing the inputs hash failed" "check that shasum or sha256sum works"; fi
    rm -f "$HASH_TMP"
    printf '%s' "$have" | grep -Eq '^[0-9a-f]{64}$' || internal_error "the inputs hash is not a sha256 value ('$have')" "check that shasum or sha256sum works"
  else
    have="unavailable-outside-git"
  fi
  if [ "$have" != "$want" ]; then
    STALE=1; REASON="relevant inputs hash $have differs from marker hash $want"
  fi
elif [ ! -f "$MARKER" ]; then
  # MED-5 (D4(b)/(c)): with no marker, every relevant file that exists counts, tracked or untracked,
  # so committed, stashed, ignored or excluded, or assume-unchanged source is not invisible.
  if [ "$IN_GIT" -eq 1 ]; then
    collect_relevant_all --include-ignored
    CHANGED="$(printf '%s\n%s\n' "$CHANGED" "$RELEVANT_ALL" | sed '/^$/d' | LC_ALL=C sort -u)"
  fi
  if [ -z "$CHANGED" ]; then
    allow   # case (a): no relevant file exists at all (Phase 1), so there is nothing to test
  fi
  STALE=1; REASON="test marker .claude/.last-test-run is missing and relevant files exist (tracked or untracked)"
else
  if [ -z "$CHANGED" ]; then
    allow   # case (a): nothing relevant changed
  fi
  if [ "$DELETED" -eq 1 ]; then
    STALE=1; REASON="a relevant source file was deleted since the last commit; timestamps cannot prove tests ran after the deletion"
  else
    mm="$(mtime "$MARKER")" || internal_error "cannot read the modification time of .claude/.last-test-run" "check that the marker is a readable regular file; run '$TEST_CMD'"
    while IFS= read -r p; do
      [ -z "$p" ] && continue
      [ -e "$p" ] || continue
      pm="$(mtime "$p")" || internal_error "cannot read the modification time of $p" "check that $p is readable"
      if [ "$pm" -gt "$mm" ]; then
        STALE=1; REASON="relevant source is newer than the test marker (first: $p)"; break
      fi
    done <<EOF
$CHANGED
EOF
  fi
fi

if [ "$STALE" -eq 0 ]; then
  allow   # case (a): marker is fresh
fi

LIST="$(printf '%s\n' "$CHANGED" | sed '/^$/d' | head -15 | sed 's/^/  - /')"
[ -z "$LIST" ] && LIST="  (hash mode: see reason)"

# ---------------------------------------------------------------------------------------------
# Case (c): no build yet
# ---------------------------------------------------------------------------------------------
if [ ! -f "$ROOT/build.sbt" ]; then
  refuse "Relevant source changed and tests are not current ($REASON; mode: $MODE).
Changed relevant paths:
$LIST
No build exists yet (build.sbt is missing), so the required test command '$TEST_CMD' cannot run.
Required: build-engineer creates the build and the markTestRun task (Phase 2); then run '$TEST_CMD'.
Until then, report STATUS: BLOCKED-ON with BLOCKED-ON OWNER: build-engineer."
fi

# ---------------------------------------------------------------------------------------------
# Case (b): build exists -> run sbt check, bounded
# ---------------------------------------------------------------------------------------------
if ! command -v sbt >/dev/null 2>&1; then
  refuse "Tests are not current ($REASON) and sbt is not installed, so '$TEST_CMD' cannot run. Human: install sbt."
fi

# Input fingerprint for the failure record: the section 8.1 inputs hash when hash mode computed it,
# otherwise the timestamp-mode fingerprint (mode, changed relevant paths, and their mtimes).
if [ "$MODE" = "hash" ] && printf '%s' "$have" | grep -Eq '^[0-9a-f]{64}$'; then
  FP="inputs-sha256:$have"
else
  FP="timestamp:$( { printf '%s\n' "$MODE" "$CHANGED"; printf '%s\n' "$CHANGED" | while IFS= read -r p; do [ -n "$p" ] && [ -e "$p" ] && printf '%s %s\n' "$p" "$(mtime "$p")"; done; } | sha256_stdin)"
fi
if [ "$STOP_ACTIVE" = "true" ] && valid_failure_record_for "$FP"; then
  refuse "'$TEST_CMD' already failed for exactly these inputs ($FP); it was not re-run. Fix the failure (owner of the failing module), run '$TEST_CMD', then stop."
fi

LOG="$STATE_DIR/$KEY.sbt-check.log"
TIMED_OUT_FLAG="$STATE_DIR/$KEY.timed-out"
rm -f "$TIMED_OUT_FLAG"
sbt -batch check > "$LOG" 2>&1 < /dev/null &
SBT_PID=$!
(
  sleep "$SBT_TIMEOUT"
  if kill -0 "$SBT_PID" 2>/dev/null; then
    : > "$TIMED_OUT_FLAG"
    pkill -TERM -P "$SBT_PID" 2>/dev/null || true
    kill -TERM "$SBT_PID" 2>/dev/null || true
    sleep 10
    pkill -KILL -P "$SBT_PID" 2>/dev/null || true
    kill -KILL "$SBT_PID" 2>/dev/null || true
  fi
) > /dev/null 2>&1 &
WATCH_PID=$!
wait "$SBT_PID"; SBT_RC=$?
# Stop the watchdog and its sleep child so no process keeps the hook's output pipe open.
pkill -P "$WATCH_PID" 2>/dev/null || true
kill "$WATCH_PID" 2>/dev/null || true
wait "$WATCH_PID" 2>/dev/null || true

if [ -f "$TIMED_OUT_FLAG" ]; then
  rm -f "$TIMED_OUT_FLAG"
  write_failure_record "$FP" timed-out
  refuse "'$TEST_CMD' exceeded the ${SBT_TIMEOUT}s bound and was stopped. Log: $LOG"
fi
if [ "$SBT_RC" -ne 0 ]; then
  write_failure_record "$FP" failed
  refuse "'$TEST_CMD' failed (exit $SBT_RC); completion refused. Last log lines:
$(tail -25 "$LOG" 2>/dev/null)
Full log: $LOG"
fi
allow   # case (b): sbt check passed
