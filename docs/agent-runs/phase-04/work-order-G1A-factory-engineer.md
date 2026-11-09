# Work order G1-A: factory-engineer, apply the approved G1 set exactly

**Owner:** factory-engineer. You are the only agent running. **Wall-clock budget: 45 minutes.** At the budget, stop and report partial status.

**Authority:** the human's G1 decisions of 2026-11-08 (`docs/agent-runs/phase-04/decision-register.md`) and execution-order step 3. The orchestrator checked the prepared set against those decisions. **This application is not ratification**: the human ratifies after the self-tests and the code review.

## Apply

The source is your prepared set, scratchpad root `<scratchpad>/g1r/`:
- `diffs/combined.diff` (sha256 `5b936d7ec5c902475cd9c4250e6d17872e520d6b5f5316ee2325ff4cf9494aca`, checked by the orchestrator);
- the `final/` files.

1. **Before applying:** confirm that every target repository file still equals its `base/` copy. If any differs, stop and report BLOCKED-ON; do not merge.
2. **Install exactly these 7 files** so that each repository file is byte-identical to its `final/` copy:
   - `.claude/agents/{hadoop,entity-resolution,domain,dataset}-engineer.md`
   - `.claude/hooks/verify-tests-ran.sh`
   - `.claude/hooks/guard-selftest.sh`
   - `docs/agents.md`

   Keep executable bits as they were. Touch nothing else: `guard-dangerous.sh`, `settings.json`, `.mcp.json`, `CLAUDE.md`, the commands and `format-scala.sh` stay unchanged (G1-3 is rejected).
3. Record `sha256` of each installed file and confirm that it equals your reported "sha256 proposed" values.
4. **Do not touch `project/TestMarker.scala`.** build-engineer applies its side immediately after you (G1-6 coordinated change).

## Validate in the repository

- `.claude/hooks/validate-agent-files.sh < /dev/null`
- `.claude/hooks/guard-selftest.sh`
- `.claude/hooks/guard-selftest.sh --bash32`
- `bash -n` and `/bin/bash -n` on both changed hooks
- `git status --porcelain` for the constitutional paths, and `git diff --stat` for them

Expected: 290 passed and 0 failed in both self-test runs; 0 failures from the validator. Report the exact counts.

If anything fails, **stop**. Do not repair by weakening anything, and do not revert with a destructive git command. Report BLOCKED-ON with the evidence; the orchestrator routes it to the human.

## Rules

- No staging, commit or push; no destructive git command.
- If the guard or a permission rule blocks a command, report it verbatim and do not rephrase, split, substitute characters, or script around it.
- Your Stop hook will now run the **new** hook. Its scope differs from `markTestRun` until build-engineer applies the TestMarker side, so expect at most an extra `sbt check` at your stop. That is the documented window (G1-R report §9).

Report with the `docs/agents.md` §7 contract plus your seed contract.
