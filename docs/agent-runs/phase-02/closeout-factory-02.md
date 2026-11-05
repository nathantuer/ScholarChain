# Closeout dispatch 26: factory-engineer repair of review LOW-1 to LOW-3 and NIT-1 to NIT-3

## 1. Report summary (factory-engineer; the substance is quoted, the repair hunks are abridged)

```text
STATUS: COMPLETE (pending human ratification). OWNER: factory-engineer.
All six findings are fixed, in owned paths only. guard-dangerous.sh was not touched. Nothing committed, staged, pushed, reset or cleaned; sbt not run.

Guard blocks during the run (reported, not worked around):
1. `mkdir -p $S && cd … && cp .claude/hooks/guard-dangerous.sh .claude/hooks/guard-selftest.sh docs/agents.md $S/ && … shasum -a 256 $S/*` was blocked as a possible marker write (a .claude path plus a bare `*`, the B3 class).
2. `cd … && grep -n 'last-test-run' .claude/hooks/guard-dangerous.sh | head -30` was blocked (a compound command that names the marker, the B2 class). The Read tool was used instead.
Because of block 1 there is no saved copy of the dispatch 24 state, so the report lists exact hunks rather than a repair-only diff.

Changes:
- docs/agents.md
  - LOW-1: the B4 cause is labelled as an inference, citing agent-report.md command 9.
  - LOW-2: new over-block entry B9 (Markdown-quoted .env* or secrets/ in Bash or aws-api text is blocked by the backtick fix; workaround: the Grep tool, or no backticks around the name).
  - NIT-2: B3 now says glob words count whether quoted or not.
  - NIT-3: §1 and §8.2 item 2 now both say "any COMPLETE, whatever the work touched".
- guard-selftest.sh
  - @TAB@, @CR@ and @U00A0@ encoding markers in run_case.
  - New cases: G04, G05 and G06 allowed (plain control, `-- -x.pem`, `a+b.pem`); G60, G61 and G62 blocked (TAB, CR, NBSP); G57, G58 and G59 blocked (B9).
  - NIT-1 comment fix; header and case-format comments updated.

NIT-3 rationale: the human's sentence ("require the orchestrator to independently run and verify sbt -batch check rather than trusting subagent reports") sets no file condition. The dispatch 24 restriction to §8.1-relevant files was factory-engineer's own narrowing, so both places now cover every COMPLETE.

Privilege delta: none. Guard decisions are unchanged.

Validation:
- bash -n rc=0 (both scripts).
- guard-selftest.sh exit 0, "271 passed, 0 failed, 0 skipped"; --bash32 the same.
- validate-agent-files.sh exit 0, "0 failure(s), 2 note(s)".
- Not verified by running: that G60-G62 are blocked by the secret check specifically and not by another rule (reasoned from the code; G04 is the allowed ASCII control).

Open: NIT-4 skipped; out-of-scope items left alone; LOW-4 rerun after the restart; the human should confirm the NIT-3 widening.
```

## 2. Orchestrator validation (observed, 2026-11-05)

| Check | Result |
|---|---|
| `git diff --numstat` | `guard-dangerous.sh` 47/3, `guard-selftest.sh` 79/2, `docs/agents.md` 25/5 |
| Guard logic unchanged since dispatch 24 | The non-comment changed lines in `git diff -- .claude/hooks/guard-dangerous.sh` are exactly the dispatch 24 hunks: the SECRET_RE backtick change, `plain_check_ignore`, the `ci_names_only` gate, and the gated secret check |
| `git diff \| shasum -a 256` | `16ee934909194eaafa09ba1702ce6c793f4f5cc5ca3788a5abe82b85a3196e21` |
| `.claude/hooks/guard-selftest.sh` | exit 0, `271 passed, 0 failed, 0 skipped` |
| `.claude/hooks/guard-selftest.sh --bash32` | exit 0, `271 passed, 0 failed, 0 skipped` |
| `.claude/hooks/validate-agent-files.sh` | exit 0, `0 failure(s), 2 note(s)` |
| `sbt -batch Test/compile` | exit 0, 8 s (`verification/sbt-test-compile-closeout-2.{log,exit}`) |
| `sbt -batch check` | exit 0, 12 s (`verification/sbt-check-closeout-2.{log,exit}`). markTestRun `inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2` over 27 files at load, before tests and at write. Marker timestamp `2026-11-05T17:31:29Z` |
