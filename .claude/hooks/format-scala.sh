#!/usr/bin/env bash
# ScholarChain PostToolUse formatter (floor invariant 3).
#
# Wired in .claude/settings.json as a PostToolUse hook for Write|Edit|MultiEdit|NotebookEdit.
# Behavior:
#   * The edited path is not *.scala, *.sc, or *.sbt -> exit 0 immediately (harmless no-op).
#   * No .scalafmt.conf at the repository root yet -> exit 0 and say so on stdout. The formatter
#     configuration is created by build-engineer in Phase 2; nothing is formatted before then, and
#     this hook does not pretend otherwise.
#   * scalafmt CLI on PATH -> `scalafmt --non-interactive --quiet <file>`.
#   * otherwise sbt on PATH and build.sbt present -> `sbt -batch "scalafmtOnly <file>"` (Scala
#     sources) or `sbt -batch scalafmtSbt` (*.sbt files), bounded to 180 s.
#   * neither formatter available -> exit 0 and say so on stdout.
#   * the formatter ran and failed -> exit 2 so the agent sees the failure (PostToolUse cannot undo
#     the write; the failure is feedback, and `sbt check` remains the gate).
# Bash 3.2 compatible. Strict mode: -u and pipefail; -e is off so a formatter failure is reported
# with a clear message instead of an opaque status.

set -uo pipefail

INPUT="$(cat)"
if ! command -v jq >/dev/null 2>&1; then
  echo "format-scala.sh: jq not installed; formatting skipped." ; exit 0
fi
FP="$(printf '%s' "$INPUT" | jq -r '.tool_input.file_path // .tool_input.notebook_path // empty' 2>/dev/null || true)"

case "$FP" in
  *.scala|*.sc|*.sbt) ;;
  *) exit 0 ;;
esac

ROOT="${CLAUDE_PROJECT_DIR:-$(pwd)}"
ROOT="${ROOT%/}"
cd "$ROOT" || exit 0
[ -f "$FP" ] || exit 0

if [ ! -f "$ROOT/.scalafmt.conf" ]; then
  echo "format-scala.sh: no .scalafmt.conf yet (created by build-engineer in Phase 2); $FP was not formatted."
  exit 0
fi

if command -v scalafmt >/dev/null 2>&1; then
  if out="$(scalafmt --non-interactive --quiet "$FP" 2>&1)"; then
    echo "format-scala.sh: formatted $FP with scalafmt."
    exit 0
  fi
  printf 'format-scala.sh: scalafmt failed on %s:\n%s\n' "$FP" "$out" >&2
  exit 2
fi

if command -v sbt >/dev/null 2>&1 && [ -f "$ROOT/build.sbt" ]; then
  case "$FP" in
    *.sbt) task="scalafmtSbt" ;;
    *) task="scalafmtOnly $FP" ;;
  esac
  LOG="$(mktemp "${TMPDIR:-/tmp}/scholarchain-fmt.XXXXXX")"
  sbt -batch "$task" > "$LOG" 2>&1 < /dev/null &
  pid=$!
  ( sleep 180; kill -TERM "$pid" 2>/dev/null || true ) > /dev/null 2>&1 &
  w=$!
  wait "$pid"; rc=$?
  # Stop the watchdog and its sleep child so no process keeps the hook's output pipe open.
  pkill -P "$w" 2>/dev/null || true
  kill "$w" 2>/dev/null || true; wait "$w" 2>/dev/null || true
  if [ "$rc" -eq 0 ]; then
    echo "format-scala.sh: formatted $FP with sbt $task."
    rm -f "$LOG"; exit 0
  fi
  printf 'format-scala.sh: sbt %s failed (exit %s) on %s:\n%s\n' "$task" "$rc" "$FP" "$(tail -20 "$LOG")" >&2
  rm -f "$LOG"
  exit 2
fi

echo "format-scala.sh: no scalafmt CLI and no sbt build available; $FP was not formatted."
exit 0
