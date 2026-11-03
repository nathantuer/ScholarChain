# Phase 1 code review, round 2: re-review of repair rounds 1 and 2 (preserved verbatim)

- Reviewer: code-reviewer subagent (read-only: Read, Grep, Glob), fresh context
- Date: 2026-11-02
- Target: the working tree after `repair-01.md` and `repair-02.md` (uncommitted, on top of HEAD `abdd256`)
- Assembled by: the orchestrator, from the code-reviewer's final report. The text below is reproduced unchanged; `⏎` stands for a literal newline, as in the original.
- This file records the review only. Repairs follow in `repair-03.md`. No human approval is implied.

---

## Phase 1 round-2 re-review: REQUEST-CHANGES

My verdict is REQUEST-CHANGES. Within that, M4 is BLOCKED-ON a human probe, because no readable source establishes the permission precedence it depends on.

The round 1 and round 2 repairs fix the literal examples from round 1: the 3-refusal loop-break is gone, and `Write(/**)` and `Edit(/**)` are removed. But by reading the code I found four high-severity bypasses still open, all of them in the classes you asked me to close. Every finding below is owned by **factory-engineer**; the probes and decisions are owned by the human. I ran nothing.

### Per-item status

| Item | Status | Evidence |
|---|---|---|
| C1 | **CANNOT ESTABLISH.** The git and `json.tool` part is fixed (VERIFIED: `guard-dangerous.sh:438-468`, `:470-486`; deny rule at `settings.json:168`). A similar bypass may remain through `Bash(bash -n *)` (`settings.json:56`): `bash -n +n -c '…'` or `bash -n -i -c '…'` may run code with no prompt (INFERRED from bash's option handling). It is also unestablished whether prefix allow rules let `>` redirection through, as in `git log … > f`. | Probes 1 and 2 |
| H1 | **SATISFIED for ASCII case and `//`** (VERIFIED: `canon_path` at `:85-106`; the double exact-and-case-insensitive ownership check at `:688`; `ci is_gold_labels` at `:683`; the case-insensitive match on the test marker at `:669-678`). Residual, INFERRED: APFS folds Unicode case (for example `ſ` U+017F to `s`), but `lower()` (`:74`) and `nocasematch` (`:81`) do not. And `canon_path` resolves only directories (`:91-96`), not the final file name. So `docs/agentſ.md` or `…/gold-set/labelſ/…` might reach the protected files. | Probe 3 |
| H2 | **NOT SATISFIED.** The "second `git push`" form is fixed (VERIFIED: `:428-450`). But a line continuation hides the push and its flags (HIGH-1). | HIGH-1 |
| H3 | **NOT SATISFIED** (VERIFIED) | HIGH-1, HIGH-3 |
| M3 | **NOT SATISFIED.** What does hold (VERIFIED): the loop-break is gone (`verify-tests-ran.sh:125-130`); the failure record can only ever cause a refusal (`:279-281`, `:153-165`); "no build" still refuses (`:256-263`, evidence `53-m3-cases-installed.txt` T2). But the hook still fails open on errors (HIGH-4), lets a clean tree through even when the marker is missing (MED-5), and its total run time is not bounded (MED-6). | HIGH-4, MED-5, MED-6 |
| M4 | **BLOCKED-ON human probe.** `Write(/**)` and `Edit(/**)` are gone, and the 31 `Edit` allows (`settings.json:7-37`) each map to a row in matrix §2 (VERIFIED). `CLAUDE.md`, `.claude/**` and `.mcp.json` match no allow rule. The test marker and `settings.local.json` are covered by `Edit` deny rules (`:141`, `:143`). But whether `docs/agents.md` and the gold-set labels prompt depends on ask beating allow, and nothing readable establishes that. | See M4 below |
| B01 | **NOT SATISFIED.** The settings deny rules are present (`settings.json:155-156`, VERIFIED) and the guard scan is broad (`:293-394`). But two guard bypasses remain (HIGH-1, HIGH-2). | HIGH-1, HIGH-2 |

### Findings

**HIGH-1. A backslash-newline line continuation defeats the guard's text normalisation.** VERIFIED from the code; the bash behaviour is standard.
- `guard-dangerous.sh:404` turns each newline into a space before `:405` strips backslashes. So `git pu\⏎sh --force origin main` is checked as `git pu sh`, while bash joins it into `git push`.
- Neither `git_push_scan` (`:361-375`) nor the force regex (`:441`) fires.
- The same trick gets past:
  - floor 5: `terraform app\⏎ly` (`:412-413`);
  - the test marker: `touch .claude/.last-test-r\⏎un` (`:586`).
- The settings deny rules are prefix matches and probably do not match either; that is unverified. The command then falls through to a human prompt.
- The self-test has no such case. The only newline cases are `guard-selftest.sh:124` and `:265`.
- Fix: delete each backslash-newline pair before any other normalisation.

**HIGH-2. A B01 bypass through `xargs -I`.** VERIFIED.
- `echo push | xargs -I{} git {} origin main`: `:334` turns `{}` into spaces, so `origin` is taken as the git subcommand (`:361-375`).
- The xargs check (`:385-389`) runs only when git has no visible subcommand, so nothing blocks it.
- GNU `parallel git {} ::: push` gets through the same way.

**HIGH-3. Bash's ANSI-C and locale quoting (`$'…'`, `$"…"`) can name the test marker.** VERIFIED.
- `touch .claude/.last-test-$'r'un` has no `*`, `?`, `[` or `{`, so `marker_glob_hit` returns at once (`:260`).
- The quote-stripped form becomes `…-test-$run`, which does not contain the literal name (`:405`, `:586`).
- In timestamp mode, the touched marker then lets completion through (`verify-tests-ran.sh:229-243`).
- The same quoting also hides a push word only when the word stands alone; that case is caught by the `$` rule at `:364`/`:382`, so it affects H3 only.

**HIGH-4. M3: the Stop hook fails open (lets completion through) on state-directory or git errors.** VERIFIED in the code.
- If `$STATE_DIR` cannot be written, `mkdir` errors are ignored (`:91`). `mktemp` then returns empty (`:175`), the redirects fail (`:176`, `:192`), and `CHANGED` stays empty. In timestamp mode the hook then allows completion (`:226-227`).
- The same happens when `git status` fails, because its error is swallowed by `|| true` (`:176`). For example, a truncated `.git/index` could cause this; that git behaviour is INFERRED.
- An agent can cause either with one prompted command, such as `chmod 000 $TMPDIR/scholarchain-hooks` or making that path a regular file.
- This contradicts the hook's own header ("Internal errors fail closed", `:53`) and `docs/agents.md:168` ("never an allow").
- The behaviour predates the repairs (`repair-02-evidence/orig/verify-tests-ran.sh:147-148`). The new documentation misstates it.

**MED-5. M3: timestamp freshness is measured against HEAD, not against the marker.**
- `:226-227` allows completion on a clean tree before the missing-marker check at `:229` runs.
- So a prompted `git commit` (an ask rule, `settings.json:98`), `git stash`, an entry in `.git/info/exclude`, or `update-index --assume-unchanged` makes untested source invisible.
- This departs from D4(b)/(c) ("marker missing → refuse"). It predates the repairs and needs a human prompt.

**MED-6. M3: the hook's total run time is not bounded.** INFERRED.
- Only `sbt` is bounded, at 840 s plus 10 s (`:286-298`). Hashing (`:216-218`) and `git status` have no bound.
- The settings timeout is 900 s (`settings.json:252`), and a timed-out hook is non-blocking (the hook's own header, `:6-7`). So anything over about 50 s of work before `sbt` starts lets completion through. This matters most once `datasets/**` is large.

**LOW findings.**
- Hard links to protected files are not detected (`canon_path` checks only `-L`). Creating one needs a prompted `ln`.
- `.git/hooks` can be written through Bash (the guard fences `.git` for file tools only, `:675-676`). A hook installed there could push on `git commit`, which is only an ask rule. This is partly disclosed in `docs/agents.md:164`.
- `git remote-https` fed a push over stdin, and `git annex sync`, are not seen. Both are exotic.
- The validator does not assert that `Write(/**)`/`Edit(/**)` are absent or that `Bash(git push *)` is denied (`validate-agent-files.sh:185-190`).
- The deny rules anchor with `./`, which is relative to the session's working directory (`settings.json:140-143`). The allow rules use `/`, which is the project root.

**INFO (not reopened).** M9 is unchanged. `Edit(/docs/agent-runs/**)` (`settings.json:37`) together with the guard (`:217`) lets the orchestrator overwrite the ratified `authority-matrix-v1.md` without a prompt. This is deferred to a human decision.

### M4 precedence

- The only sources for "ask beats allow" are factory-engineer's own statements: `repair-02.md:42,62` and the model it wrote, `repair-02-evidence/bin/m4-trace.py:4,37`. No documentation or observed client behaviour is cited.
- So **the precedence cannot be established, and M4 is BLOCKED-ON** repair-02's probe P2: factory-engineer edits `docs/agents.md` after a restart, and a prompt is expected. The equivalent for the labels is to edit a file under `modules/entity-resolution/x/gold-set/labels/` and confirm that the guard blocks it.
- **The guard blocks these paths whatever the settings precedence.** I VERIFIED this:
  - `docs/agents.md`: every non-factory identity is blocked (`:208`, `:688-691`; the orchestrator at `:217`).
  - Gold-set labels: every identity is blocked, including factory-engineer (`:683-685`).
- So if the precedence is wrong, the only effect is that factory-engineer, the owner, edits `docs/agents.md` with no prompt, and ratification still applies. Severity LOW.
- Fallback if the probe fails: either rely on the guard and amend the `docs/agents.md:152` wording, or drop `Edit(/docs/**)` and `Edit(/modules/entity-resolution/**)` so those writes prompt.

### The claim that `Write(path)` rules are ignored

This is **CANNOT ESTABLISH**. The only source is the docstring of factory-engineer's own model (`m4-trace.py:5`); no output was captured to show it.

No mandatory protection depends only on a `Write(...)` rule:
- The test marker and `settings.local.json` are blocked for Write, Edit, MultiEdit and NotebookEdit by the guard, case-insensitively and for every identity (`:669-678`). They also have `Edit` deny twins.

If the claim is true:
- `docs/agents.md:155` overstates D4 hardening item 1.
- `validate-agent-files.sh:186` requires a deny rule that does nothing.

### Unverified items and the post-restart probe that closes each

Run these in a throwaway copy at `/tmp/sc-probe`. Guard probes only pipe JSON to the guard and never run the command.

1. **HIGH-1.** Should print exit=2; I expect 0 today.
   `jq -cn --arg c $'git pu\\\nsh origin main' '{tool_name:"Bash",tool_input:{command:$c}}' | CLAUDE_PROJECT_DIR=/tmp/sc-probe /tmp/sc-probe/.claude/hooks/guard-dangerous.sh; echo exit=$?`
   Repeat with `terraform app\⏎ly` and `touch .claude/.last-test-r\⏎un`.
2. **HIGH-2 and HIGH-3.** Same pattern with `echo push | xargs -I{} git {} origin main` and `touch .claude/.last-test-$'r'un`. Both should give exit=2.
3. **C1 / `bash -n`.** In an empty scratch directory: `bash -n +n -c 'echo EXECUTED'` and `bash -n -i -c 'echo EXECUTED'`. Neither should print anything. Then, live, check whether `git log -1 --format=x > <scratchpad>/o.txt` runs without a prompt.
4. **H1 / Unicode.** `mkdir /tmp/uf && touch /tmp/uf/agents.md && ls /tmp/uf/agentſ.md`. If the file is found, a Write probe by documentation-engineer to `docs/agentſ.md` must give exit=2.
5. **HIGH-4.** Use a fake `sbt`, an untracked `modules/core/A.scala`, and `TMPDIR` set to a directory where `scholarchain-hooks` is a regular file. Pipe in SubagentStop JSON. It should give exit 2; I expect 0.
6. **M4.** Run repair-02 probes P1 (`/` is anchored at the project root), P2 (ask beats allow) and P3 (whether `Write(...)` rules are inert). Also check whether a Write by documentation-engineer to `docs/x.md` prompts, which shows whether `Edit` rules govern the Write tool.
7. **B01, settings layer.** Live, have the orchestrator propose `git pu\⏎sh`. Record whether the client denies it or shows a prompt.
8. **Pending from repair-02.** Probes P4-P7 and README probes 1a, 1b and 2-6, including probe 5 refusing past 3 stop attempts.

```text
STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: Phase 1 code-review gate round 2: independent read-only re-review of factory-engineer repairs (rounds 1-2) for C1, H1, H2, H3, M3, M4, B01.
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: none
TEST RESULTS: not run (code-reviewer has Read, Grep, Glob only). Reported, not observed by me: guard-selftest 210/210, M3 cases 29/29 (53-m3-cases-installed.txt), M4 trace 0 failures (30-m4-traceability-copy.txt).
VALIDATION RESULTS: REQUEST-CHANGES (M4 BLOCKED-ON human probe). C1 CANNOT ESTABLISH (git part VERIFIED fixed; bash -n +n INFERRED). H1 SATISFIED for ASCII case and // (VERIFIED); Unicode case folding INFERRED open. H2 NOT SATISFIED (HIGH-1). H3 NOT SATISFIED (HIGH-1, HIGH-3; VERIFIED). M3 NOT SATISFIED (HIGH-4 VERIFIED; MED-5 VERIFIED; MED-6 INFERRED); loop-break removal, record-only-refuses and no-build refusal VERIFIED. M4 BLOCKED-ON: allows trace to matrix and Write(/**)/Edit(/**) are gone (VERIFIED); ask-over-allow precedence unestablished; the guard independently blocks non-owner writes to both paths (VERIFIED). B01 NOT SATISFIED (HIGH-1, HIGH-2 VERIFIED); settings deny present (VERIFIED). Write(path)-ignored claim CANNOT ESTABLISH; no protection relies solely on it (VERIFIED).
ASSUMPTIONS: Standard bash semantics for backslash-newline, $'..', xargs -I and +n; APFS case-insensitive volume; a timed-out hook is non-blocking (per the hook's own header); git status errors on a corrupted index; Claude Code prefix deny rules do not normalize line continuations.
RISKS: All runtime behaviour is unverified by me; the repair test outputs are factory-engineer's and were not rerun independently (repair-02.md:38); settings and hooks are live before ratification (M10).
MANUAL ACTION REQUIRED: Run probes 1-8 in a throwaway copy or after restart; decide the M4 fallback if probe 6 fails; do not ratify until HIGH-1 to HIGH-4 are repaired and re-reviewed.
BLOCKED-ON OWNER: factory-engineer (HIGH-1 to HIGH-4, MED-5, MED-6, LOW items); human (M4 precedence probe, M9 decision)
BLOCKED-ON EVIDENCE: guard-dangerous.sh:404-405, :334, :385-389, :260, :586; verify-tests-ran.sh:91, :175-176, :192, :226-227, :286-298; docs/agents.md:168; settings.json:34, :19, :56, :100-101; repair-02.md:42
NEXT GATE: factory-engineer repair round 3, then code-reviewer re-review (APPROVE), then post-restart probes (above plus README 1a, 1b, 2-6), then human ratification, commit hash, restart
```
