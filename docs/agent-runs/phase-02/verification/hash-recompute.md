# Independent marker-hash recomputation (orchestrator, review item L3)

Run by the orchestrator at the repository root on 2026-11-04 (UTC), after repair-02 and after the orchestrator's own `sbt -batch check` (exit 0). No relevant file changed in between.

The command was read-only and was not blocked by the guard. It is equivalent to the hook's `is_relevant` for the current tree, which has 27 ASCII paths, but it is not a byte-for-byte copy of the hook's `case` patterns: it uses regular-expression filters. The human may still run the README pipeline from their own terminal (`agent-report.md`, MANUAL ACTION REQUIRED item 1).

```text
cd /Users/nathan.t/ScholarChain && git ls-files -co --exclude-standard | grep -Ev '^(\.git|\.claude|docs)/' | grep -Ev '(^|/)(target|\.bsp|\.bloop|\.metals|\.idea)/' | grep -Ev '\.(md|MD|markdown)$' | grep -E '^(build\.sbt|\.scalafmt\.conf|project/|modules/|tests/|datasets/|prompts/)|\.(sbt|scala|sc|java)$' | while IFS= read -r f; do [ -f "$f" ] && printf '%s\n' "$f"; done | LC_ALL=C sort > <scratchpad>/relevant.txt; wc -l < <scratchpad>/relevant.txt; while IFS= read -r f; do shasum -a 256 "$f"; done < <scratchpad>/relevant.txt | shasum -a 256
```

Observed output:

```text
      27
6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2  -
```

The marker value written by markTestRun in the same state (`sbt-check-post-repair-02.log`) is `inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 relevant files`. **The two match.** The file list is in `hash-recompute-relevant-files.txt`.
