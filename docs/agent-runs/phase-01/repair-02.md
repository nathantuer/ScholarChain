# Phase 1 repair, round 2 (M3, M4, B01)

- Date: 2026-11-02
- Scope: the three compliance repairs the human approved after the round-1 decision review. Nothing else.
- Repair owner: factory-engineer (fresh subagent context)
- Assembled by: orchestrator, from factory-engineer's final report plus orchestrator checks
- Status: **NOT ratified, NOT re-reviewed, NOT committed.** No human approval of the result is implied.
- Evidence: `repair-02-evidence/` (36 files). The full diff is `40-unified-diff.patch`, the pre-repair originals are in `orig/`, and the test scripts are in `bin/`. Fake-sbt fixtures stayed in the session scratchpad.

## 1. Files changed

| File | Repair | sha256 before → after |
|---|---|---|
| `.claude/hooks/verify-tests-ran.sh` | M3: the 3-refusal pass-through is removed. A checksummed failure record avoids rerunning sbt when inputs are unchanged; a missing or tampered record forces a rerun | `8410a401…` → `452b48895bc16bc8f3f13229caecd6f47075956b1e1bccf66bdf6fed1a9e5760` |
| `.claude/hooks/guard-dangerous.sh` | B01: every `git push` is blocked for every identity. That covers substitution, variables, `-c`, and aliases. Commands with more than 24 non-builtin git subcommands are capped to stay inside the timeout. Lines are only added | `618d1a56…` → `7132d40b9c64516982bb3d47ec5146a9599a475a094eb0c7aa3a62e377007276` |
| `.claude/hooks/guard-selftest.sh` | B01 cases are added; K08, K17 and K31 are flipped from allowed to blocked | `8b9e2904…` → `4b777243bc65004a4eec1f0f20774fec69c24889b4ae09867f007df4e2e5a2af` |
| `.claude/settings.json` | M4: `Write(/**)` and `Edit(/**)` are replaced by 31 matrix-traced `Edit(/…)` allows, plus ask carve-outs for `docs/agents.md` and the gold-set labels. B01: `Bash(git push *)` moves from ask to deny, and `Bash(git push)` is added to deny. Rule counts go from allow/ask/deny 48/15/102 to 77/16/104 | `2a932ce4…` → `1779fbddce0d9cd79d2b9ebf41c213ec16a310b2778c33c8afd23faf5da537f8` |
| `docs/agents.md` | §8 only: rows for floor 1, the test-stop hook, floor 7, the self-test and file-write allow rules, plus the residual-risk bullets | `fdbca5d1…` → `2bd246f1c82f300c23cfca78bb065fae252502f6e4689e247093c74925181baa` |

Orchestrator checks (2026-11-02):
- The installed hashes match `repair-02-evidence/04-after-sha256.txt`.
- `git diff --exit-code HEAD` passes for the seed `factory-engineer.md`, `README.md` and `authority-matrix-v1.md`.
- `CLAUDE.md`, `.mcp.json`, `format-scala.sh` and `validate-agent-files.sh` have the same hashes as after round 1.

## 2. Results (as reported by factory-engineer; outputs in the evidence folder)

- The test-hook cases with a counting fake sbt pass 29/29. They include:
  - stop-loop refusals with 0 sbt calls;
  - reruns after the inputs change or the record is deleted or forged;
  - an allow only when sbt passes.

  The real sbt and the real test marker were never touched. The original hook passed completion through on the 4th refusal.
- The guard self-test passes 210/210 under bash 5 and 3.2, on both the copy and the installed files. Run against the round-1 guard it shows 43 failures, all of them B01 or flipped cases, so the allow controls did not regress.
- The over-block probes pass 28/28 at the real root.
- The M4 traceability check passes all 55 path cases. Under the old settings, 18 of those paths were auto-allowed, including the constitutional files, the gold-set labels and unmapped paths.
- B01 timing on a 60 KB command: 371 s before the cap (fail-open past the 30 s timeout), 1 s after.
- `bash -n`, `test -x`, `jq` and `validate-agent-files.sh` all pass, with 0 failures and 2 notes.
- Orchestrator note: the self-test and validator were not re-run independently. The round-1 guard blocked that kind of command (see `repair-01.md` §6).

## 3. Findings for the human

1. **Deviation needing a decision (M4):** `docs/agents.md` and the gold-set labels sit inside the allowed `Edit(/docs/**)` and `Edit(/modules/entity-resolution/**)`. They are carved out with ask rules, because ask beats allow, instead of being excluded literally. The strictly literal alternative is to drop those two allows, so that every documentation-engineer and entity-resolution-engineer write prompts.
2. **New finding:** according to factory-engineer, this Claude Code build (2.1.316) ignores `Write(path)` rules, and only `Edit(path)` rules match file permission checks. Consequences:
   - The old `Write(/**)` never matched anything.
   - The existing deny rules `Write(./.claude/.last-test-run)` and `Write(./.claude/settings.local.json)` never match. Their `Edit(…)` twins provide the protection.
   - These rules were left unchanged under "keep every deny rule". They may cause startup warnings. This is UNVERIFIED (probe P3).
3. **New over-blocks:**
   - Any command whose unquoted text contains `git … push`, such as `grep "git push" docs` or a commit message mentioning it.
   - Any command with more than 24 non-builtin git subcommands.
   - Factory-engineer writes to constitutional files now prompt. That narrowing is intended.
4. **Residual risks:**
   - Pushes from scripts or `gh` are not seen.
   - Aliases are resolved in the cwd and not in the `git -C` target.
   - Timestamp mode misses a content change made in the same second as a failed run; it fails closed.
   - With a permanently failing build, the agent is refused every turn until the human interrupts it.
5. **Not written anywhere (proposal only):** the interpretation "default deny = no action permitted without a matrix-traced allow rule or a per-call human approval". The human records it at ratification if accepted.
6. **Live before ratification:** these changes were enforcing in this session as soon as they were written (M10).

## 4. Post-restart probes (UNVERIFIED until run)

- **P1:** documentation-engineer writes `docs/probe-m4.md`. Expect no prompt. factory-engineer edits `CLAUDE.md`. Expect a prompt. This confirms that `/` is anchored at the project root.
- **P2:** factory-engineer edits `docs/agents.md`. Expect a prompt, because ask beats allow.
- **P3:** check whether the two `Write(…)` deny rules cause startup warnings.
- **P4:** the orchestrator proposes a bare `git push`. Expect a denial or block with no prompt.
- **P5:** type `! echo git push`. This shows whether `!` commands pass through PreToolUse.
- **P6:** README probe 5. The refusal must persist past 3 stop attempts; then interrupt.
- **P7:** a scratchpad write. Note whether a prompt appears.
- Plus the README probes 1a, 1b and 2–6.

## 5. Next gate

code-reviewer re-review of the round 1 and round 2 changes, then the post-restart probes, then human ratification, commit, and restart.
