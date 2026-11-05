# Work order: factory-engineer, Phase 2 closeout (dispatch 24)

Issued by the orchestrator on 2026-11-05 under the human's closeout instruction (quoted in `closeout.md`). Fresh context.

## Context

- Repository: /Users/nathan.t/ScholarChain, base commit 158b4a6. Phase 2 build files are uncommitted. Do not commit, push, stage, reset, clean or discard anything.
- Your owned paths: `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*`, `.claude/commands/*`, `.claude/settings.json`, `.mcp.json`. Touch nothing else. Evidence under `docs/agent-runs/**` is assembled by the orchestrator from your report.
- Hook scripts and settings take effect in open sessions as soon as they are written (docs/agents.md §8 residual risks). Every change you make is pending human ratification and a session restart.

## Part A: human decision 18(c), approved by the human on 2026-11-05

Human wording: "Route 18(c) to factory-engineer. Amend docs/agents.md §8 to document that SubagentStop cannot reliably withhold a subagent's report, and explicitly require the orchestrator to independently run and verify sbt -batch check rather than trusting subagent reports."

Evidence to read: `docs/agent-runs/phase-02/carryover-checks.md` §2, and `docs/agent-runs/phase-01/human-gate.md` lines 43, 50 and 80 (M3, the client cap, row 18).

Amend `docs/agents.md` §8:
1. Correct the floor 2 description and the "When `sbt check` cannot pass ... until the human interrupts the session" residual-risk bullet. Observed in Phase 1 probe 5: Claude Code caps Stop-hook refusals (9 consecutive refusals, 8 fed back, then the client ends the turn). The hook itself never allows. A turn can therefore end while tests are not current.
2. Document SubagentStop as observed in Phase 2 (one trial, this client build): the hook fired and recorded a failed `sbt check`, but the subagent's report still reached the orchestrator, and the subagent was resumed 0 times. SubagentStop cannot reliably withhold a subagent's report. Say plainly that it was a single trial.
3. Add a written rule: the orchestrator treats every subagent report as unverified. Before accepting COMPLETE for work that touches any §8.1-relevant file, it runs `sbt -batch check` itself, observes exit 0, and checks the `markTestRun` hash line. A report from a turn that ended while a Stop or SubagentStop refusal was active is treated as BLOCKED-ON or FAILED, never COMPLETE. You may add a one-sentence cross-reference in §1 (orchestrator duties). Make no other section changes for Part A.

## Part B: guard over-blocks found in Phase 2

The human wrote: "Investigate the Phase 2 guard over-blocking findings. ... You may implement narrowly scoped fixes for demonstrably safe read-only operations, but do not weaken protections for writes, secret files, protected paths, or unauthorized commands. Test both allowed and denied cases. If a fix would require broader permission changes or is uncertain, defer it and document why."

Observed blocks (evidence in `docs/agent-runs/phase-02/`):

| # | Command (as reported) | Guard rule hit | Source |
|---|---|---|---|
| B1 | `git check-ignore -v --no-index modules/core/src/test/resources/sample.pem tests/src/test/resources/sample.key datasets/sample.p12 prompts/runtime/sample.jks sample.pem infra/terraform/sample.key` | secret-path text (`SECRET_RE`) | `repair-03.md` §1 item 3; also `repair-01.md` guard block (b), which included `modules/spark/.env` |
| B2 | Compound read-only commands that name the marker, e.g. `grep ... log; cat .claude/.last-test-run` and `grep ...; git ls-files -co --exclude-standard; cat .claude/.last-test-run; ls tests` | marker heuristic (only a single plain read is allowed) | `carryover-checks.md` appendix, cleanup item 4; `placeholder-reports.md` line 456 |
| B3 | The §8.1 hash pipeline whose `case` has a `.claude/*)` arm (`agent-report.md` MANUAL ACTION item 1 shows the pipeline) | marker heuristic via `marker_glob_hit` | `agent-report.md` items 5 and 6 |
| B4 | `stat -f '%m %N' .claude/.last-test-run` (in a scratch repository) | marker heuristic; cause not yet understood, since `stat` is on the plain-read list | `agent-report.md` item 9 |
| B5 | `printf '{...}' \| bash .claude/hooks/verify-tests-ran.sh` (running the Stop hook as a verifier) | marker message | `agent-report.md` item 6 |
| B6 | Orchestrator `cat > docs/agent-runs/phase-02/<file> <<EOF ... docs/agents.md ... EOF` | constitutional-file Bash heuristic (a constitutional name plus `>`) | `placeholder-reports.md` line 5 |
| B7 | `rm -rf "$R"` on a scratch variable path; a `.env.local` fixture name | broad rm; secret path | `repair-01.md`; `agent-report.md` item 7. Treated as correct blocks: no change expected |

What to do:
1. Reproduce each of B1-B6 with the guard on synthetic PreToolUse JSON (the way `guard-selftest.sh` does it). Never execute the probed command. Explain the exact cause of each, including B4 and B5.
2. Fix only what is demonstrably safe and read-only. The orchestrator's assessment, which you should check rather than accept:
   - B1 looks fixable. `git check-ignore` matches path names against ignore rules and does not open the named files. A narrow exemption from the Bash secret-path text check could be limited to one simple command: `git check-ignore` with options and paths only. It would exclude any git global option (`-c`, `-C`, `--config-env`, `--git-dir`, ...), `--stdin`, redirection, pipes, `;`, `&`, command or process substitution, backticks, `$`, and newlines. Read, Grep and Glob secret denial, and every other Bash secret check, stay unchanged.
   - For B2-B5, prefer documenting the safe workarounds over broadening the marker rule. Workarounds: the Read tool or a single plain `cat` for the marker; a hash pipeline that filters `.claude/` without naming the marker or a `.claude/*` glob (the repair-02 grep-based recomputation passed the guard). Change the marker rule only if a fix is demonstrably unable to write the marker.
   - B6: defer unless a fix is clearly safe. The Write tool already covers the orchestrator's need, and redirect-target parsing would weaken a write protection.
   - Anything needing `.claude/settings.json` permission-rule changes: defer, and say why.
3. For every fix, add `guard-selftest.sh` cases for both the allowed form and denied adversarial variants. For B1, at least: `git check-ignore x.pem; cat x.pem`, `git check-ignore x.pem | xargs cat`, `git check-ignore --stdin < secrets/a`, `git -c core.excludesFile=.env check-ignore a`, `git check-ignore $(cat .env)`, backtick substitution, `cat x.pem`, `git show HEAD:x.pem`, and Read, Grep and Glob of a `.pem` path. Every existing self-test case must still pass.
4. Update the §8 residual-risk text so that it describes the guard as it is after your change, including what was deferred.
5. Validate: `bash -n` on every hook you change; `.claude/hooks/guard-selftest.sh` and `.claude/hooks/guard-selftest.sh --bash32` (report the exact pass and fail counts); `.claude/hooks/validate-agent-files.sh`. If the self-test fails after you edit the guard, fix it or revert your guard change before you report, because the live session runs the guard as you leave it.

## Report

Use your seed report contract (docs/agents.md §7). Include:
- a unified diff of every file you changed (`git diff -- <file>`);
- the cause of each of B1-B6;
- for each one: fixed, documented only, or deferred, with the reason;
- the exact self-test and validator output summary lines.

Do not run `sbt`: none of your paths are §8.1-relevant, and the orchestrator runs `sbt -batch check` itself.
