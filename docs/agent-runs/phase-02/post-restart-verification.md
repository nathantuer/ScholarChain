# Phase 2 post-restart verification

- Recorded by: orchestrator, under D3, on 2026-11-05
- Purpose: `human-gate.md` §6 item 5, the checks to rerun after ratifying C1 and restarting the session
- Base commit (HEAD): `158b4a69481c3d39eb90ca210c684af6d0e738be`
- Session: a new Claude Code session (transcript `22608a59-b279-4b30-b97c-86121d274904`, created 2026-11-05 12:00:17 local, after `human-gate.md` was last modified at 11:49). The SessionStart hook (`validate-agent-files.sh`) ran when the session started.

The human ran commands 1-4 with the `!` prefix in this session. The orchestrator observed their full output. The orchestrator ran commands 5-7 itself.

## 1. Results

| # | Command | Expected (`human-gate.md` §6 item 5) | Observed | Result |
|---|---|---|---|---|
| 1 | `.claude/hooks/validate-agent-files.sh` | 0 failures | `== Summary: 0 failure(s), 2 note(s)`. Notes: `github` MCP is granted to no agent (expected, P10); shellcheck is not installed, so only `bash -n` was run | PASS |
| 2 | `.claude/hooks/guard-selftest.sh` (shell: shebang) | 271/0/0 | `== guard self-test: 271 passed, 0 failed, 0 skipped` | PASS |
| 3 | `.claude/hooks/guard-selftest.sh --bash32` (shell: `/bin/bash`) | 271/0/0 | `== guard self-test: 271 passed, 0 failed, 0 skipped`. Same verdict on every case as run 2. The only difference is timing: B01cap (10 lookups) took 2 s instead of 1 s | PASS |
| 4 | `sbt -batch check; echo "EXIT=$?"` | exit 0, hash `6b0de6c3…91d2` | `EXIT=0`. `markTestRun: wrote .claude/.last-test-run (inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 relevant files)`. The hash at build load (2026-11-05T18:05:40Z) equals the hash before tests. `verifyBuildPolicy` OK; scalafmt checks passed; completed 12:05:46 local | PASS |
| 4b | `git diff \| shasum -a 256` | `16ee9349…6e21` (the C1 ratified diff) | `16ee934909194eaafa09ba1702ce6c793f4f5cc5ca3788a5abe82b85a3196e21` | PASS: equals the diff ratified under C1 |
| 5 | `git diff --numstat`; `git diff --cached --name-only` | 47/3, 79/2, 25/5; nothing staged | `47 3 .claude/hooks/guard-dangerous.sh`, `79 2 .claude/hooks/guard-selftest.sh`, `25 5 docs/agents.md`; staged list empty | PASS |
| 6 | Untracked set outside `docs/agent-runs/`, compared with `verification/git-status-final.txt` | 36 files, identical | 36 files, same paths as `git-status-final.txt` | PASS |
| 7 | Optional R2-L3 check: `git check-ignore -v --no-index modules/core/src/test/resources/sample.pem tests/src/test/resources/sample.key datasets/sample.p12 prompts/runtime/sample.jks sample.pem` | Each path ignored | `.gitignore:24:*.pem`, `:25:*.key`, `:26:*.p12`, `:27:*.jks`, `:24:*.pem` for the 5 paths in order | PASS: closes the confirmation that was left open in `repair-03.md` §1 |

## 2. Blocked check (reported, not worked around)

`git check-ignore -v .claude/.last-test-run .claude/settings.local.json` was blocked by the guard:

> BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4)

The B1 exemption in `docs/agents.md` §8 skips only the secret-path check. The test-marker check still applies. So this block is expected policy, not a new defect. To confirm that the marker and `settings.local.json` are ignored (`human-gate.md` §6 item 3), run the command from your own terminal. `verification/precommit-readiness.md` holds the earlier evidence.

## 3. Independent marker-hash recomputation (post-restart)

The orchestrator ran the pipeline from `verification/hash-recompute.md` again, writing its file list to the session scratchpad. Observed output:

```text
      27
6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2  -
SAME-LIST
```

The hash equals the marker that `markTestRun` wrote in row 4. `SAME-LIST` means the 27-file list is identical to `verification/hash-recompute-relevant-files.txt` (`diff` exit 0).

## 4. Notes

- **No test count in the `sbt check` output.** This matches `human-gate.md` §5: every Phase 2 run executes 0 tests, because the modules contain only `.gitkeep` files.
- **The diff hash covers only the 3 tracked files.** `git diff` excludes untracked files. The 27-file `inputs-sha256` covers the build inputs.
- **C1 has taken effect.** The restart required by CLAUDE.md rule 8 happened before these checks. The guard and self-test that ran here are the ratified versions (diff hash in row 4b).
