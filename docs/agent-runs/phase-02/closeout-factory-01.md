# Closeout dispatch 24: factory-engineer report and orchestrator validation

## 1. Report (factory-engineer). Verbatim except for the diff, abridged below

The complete unified diff in the report (report §8) is the working-tree diff against HEAD `158b4a6` for three files: `.claude/hooks/guard-dangerous.sh` (+47/-3), `.claude/hooks/guard-selftest.sh` (+58/-1), and `docs/agents.md` (+24/-5), 129 insertions and 9 deletions in total. (Corrected after dispatch 26: an earlier version of this line copied the `--stat` totals as insertions. The split above follows from the dispatch 24 diff and from `git diff --numstat` for the guard, which dispatch 26 did not change.) It is not repeated here because `git diff` reproduces it exactly. The orchestrator observed `git diff | shasum -a 256` = `e7336ac3367e7cd12577aef2d462bec27e9aaf452fdc0d8d4a6497ee3ade46e4` at review time. If that value changes, the tree has changed since this record.

```text
STATUS: COMPLETE (pending human ratification and a session restart; nothing here is effective until then, but the guard and self-test edits are already live in open sessions, per §8 residual risks)
OWNER: factory-engineer
WORK ORDER: docs/agent-runs/phase-02/work-order-factory-engineer-01.md (Part A is human decision 18(c); Part B is the guard over-block investigation)

The guard now allows the B1 `git check-ignore` command, and I fixed a separate gap where it missed reads of `.env` files inside backticks. B2-B6 are documented with workarounds and the marker rule is unchanged; B6 and a new over-block I hit myself (B8) are deferred. Both self-test runs pass 262 of 262, and the validator reports 0 failures.

Baseline self-test, run before any change as you asked: `== guard self-test: 216 passed, 0 failed, 0 skipped` (exit 0).

Changes:
- docs/agents.md
  - Part A: one cross-reference sentence in §1. The floor 2 row is corrected to say the hook never allows but the client caps refusals. The "until the human interrupts" residual-risk bullet is replaced. A new bullet records the SubagentStop observation (one trial, one client build). A new §8.2 adds the orchestrator verification rule.
  - Part B: the floor 4 row and the self-test row are updated. The residual risks now describe the `git check-ignore` exemption and the known over-blocks B2-B8 with their workarounds and deferrals.
- .claude/hooks/guard-dangerous.sh
  - B1 fix: a new `plain_check_ignore` function. It skips only the Bash secret-path text check, and only for one plain `git check-ignore` command.
  - Floor 4 fix: SECRET_RE now treats a backtick as a delimiter around `.env*` and `secrets/`.
- .claude/hooks/guard-selftest.sh: Grep and Glob inputs added to run_case, plus 46 new cases (G01-G56) and a header line.

Privilege delta:
- Widened (guard, Bash, every identity): one plain `git check-ignore [-v|--verbose|-n|--non-matching|--no-index|-q|--quiet]... [--] PATH...` command is no longer blocked by the secret-path text check. The whole command may contain only [A-Za-z0-9 ._/+-]. It still reaches the normal permission prompt, because no settings allow rule covers it. No tool, ownership, MCP, autonomy, or settings-rule change.
- Narrowed (guard, all identities): `.env*` or `secrets/` next to a backtick is now blocked (pre-existing floor 4 defect).

Floor invariants: 1, 2, 3, 5, 6 and 7 intact. Floor 4: a defect was found and is now fixed (backtick substitution of .env*). The check-ignore exemption is the only relaxation; Read, Grep and Glob secret denial is unchanged. Run against the baseline guard copy, the self-test fails on exactly 6 cases: G01-G03 (newly allowed) and G15, G38, G39 (newly blocked). All other 256 cases give the same decision before and after.

Validation: bash -n OK on both edited scripts; shellcheck not installed; guard-selftest.sh exit 0 "262 passed, 0 failed, 0 skipped"; --bash32 the same; validate-agent-files.sh exit 0 "0 failure(s), 2 note(s)" (pre-existing notes). My first self-test run after the B1 edit failed (255 passed, 2 failed): G22 was my bug (a trailing newline stripped by $(...), fixed with a sentinel) and G15 was the pre-existing backtick defect. Both are fixed; the guard was in a failing state for a few minutes only.

Cause and outcome per block:
B1  SECRET_RE matches path names in the command text; git check-ignore never opens the files. FIXED, narrowly (adversarial variants G10-G37 stay blocked). Residual: -v prints one matching ignore line from a .gitignore or an already-configured core.excludesFile.
B2  A `;` fails the single-plain-read regex for the marker. DOCUMENTED ONLY. Workaround: Read tool or single plain cat. Pinned G40/G50.
B3  Unquoted `.claude/*` case arm matches the marker in marker_glob_hit; basenames `*` also count when .claude is named. DOCUMENTED ONLY. Workaround: grep-based filter. Pinned G42/G51.
B4  Bare stat of the marker is allowed; the real block was `cd <dir> && stat …` [orchestrator annotation: this cause is an inference, because the recorded evidence shows only the bare stat; review LOW-1]. DOCUMENTED ONLY. Pinned G41/G52.
B5  Compact JSON braces are treated as a possible brace expansion (`*`). DOCUMENTED ONLY. Workaround: JSON in a file, fed with `<`. Pinned G44/G53.
B6  Constitutional name plus any `>` blocks a non-factory identity whatever the target (includes the orchestrator's closeout baseline command). DEFERRED: a fix needs redirect-target parsing, which would weaken a write protection. Pinned G43/G54/G55.
B7  Correct blocks; unchanged.
B8  (new) git_push_scan splits on `|` without regard to quotes; a quoted grep alternation `'…\|git \|…'` leaves an empty git subcommand that counts as a variable subcommand. DEFERRED: a quote-aware splitter would change the floor 7 scan. Pinned G45/G56.

Open items:
- Deferred: B6 and B8. B2-B5 documented only. No settings permission rules were needed or changed.
- For the human: the git check-ignore exemption and its -v residual.
- The B1 check itself has not been run; it will prompt (no allow rule).
- Not in scope, flagged: the §8 residual "`!` prefix … unverified" bullet (Phase 1 human-gate row 16 verified that `!` commands bypass PreToolUse), and Phase 1 row 17 (orchestrator scratchpad-write wording).
- Ratification required for docs/agents.md, guard-dangerous.sh and guard-selftest.sh; the hooks are already live. Baseline guard copy for a revert: /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/fe01/guard-baseline.sh (scratchpad, not durable).

FILES CREATED: none in the repository
FILES MODIFIED: docs/agents.md, .claude/hooks/guard-dangerous.sh, .claude/hooks/guard-selftest.sh
TEST RESULTS: guard self-test 262/0/0 in both shells. No sbt run.
ASSUMPTIONS: "checks the markTestRun hash line" means the inputs-sha256 line in that run's sbt output; a new §8.2 counts as part of the §8 amendment.
RISKS: hook edits live before ratification; the exemption residual; G22 briefly live.
MANUAL ACTION REQUIRED: human ratification and a session restart; optionally approve the repair-03 git check-ignore confirmation when it prompts.
BLOCKED-ON OWNER: none
NEXT GATE: code-reviewer review, then human constitutional ratification and a session restart.
```

## 2. Orchestrator validation (observed, 2026-11-05)

| Check | Result |
|---|---|
| `git diff --stat` | 3 files, changed-line totals 50, 59 and 29 (129 insertions, 9 deletions). No other tracked change |
| `git diff \| shasum -a 256` | `e7336ac3367e7cd12577aef2d462bec27e9aaf452fdc0d8d4a6497ee3ade46e4` |
| `.claude/hooks/guard-selftest.sh` | exit 0, `== guard self-test: 262 passed, 0 failed, 0 skipped` |
| `.claude/hooks/guard-selftest.sh --bash32` | exit 0, `262 passed, 0 failed, 0 skipped` |
| `.claude/hooks/validate-agent-files.sh` | exit 0, `0 failure(s), 2 note(s)` |
| `bash -n .claude/hooks/guard-dangerous.sh` | exit 0 |
| `sbt -batch Test/compile` | exit 0, 8 s (`verification/sbt-test-compile-closeout.{log,exit}`) |
| `sbt -batch check` | exit 0, 12 s (`verification/sbt-check-closeout.{log,exit}`). verifyBuildPolicy OK. markTestRun: `inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2` over 27 files at load, before tests and at write |
| Marker (`cat .claude/.last-test-run`) | `format=scholarchain-test-marker/v1`, `timestamp=2026-11-05T16:22:25Z`, `inputs-sha256=6b0de6c3…91d2` |
| Independent §8.1 recomputation (grep-filter pipeline, the G42 form; the guard allowed it) | 27 files, `6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2`, equal to the marker |

The self-test and validator output was captured from stdout and not redirected into a file. A redirect in a command that names hook files is the B6 over-block.
