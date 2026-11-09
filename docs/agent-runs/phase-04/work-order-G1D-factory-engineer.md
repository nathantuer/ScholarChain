# Work order G1-D: factory-engineer, fix review findings MINOR-1 and MINOR-2 only

**Owner:** factory-engineer. You are the only agent running. **Wall-clock budget: 45 minutes, hard.** At the budget, stop and report FAILED or BLOCKED-ON with partial status. The human ordered: "Stop and report if the assigned budget is exceeded."

**Authority:** `docs/agent-runs/phase-04/decision-register.md`, section "G1 final ratification review: human decisions (2026-11-08, second message)". Findings: `G1-review-and-ratification-package.md`.

## Scope (nothing else)

Files: `.claude/hooks/verify-tests-ran.sh`, plus the minimum matching text in `docs/agents.md` (the test-stop row) and, if needed, new cases in `.claude/hooks/guard-selftest.sh`.

- **MINOR-1:** the header (`verify-tests-ran.sh:70-71`) and `docs/agents.md` (test-stop row, around :156) say the kill grace is inside the 840 s budget. The code (:470-475) adds the 10 s grace after the budget, as :103-104 says. **Make the code and every description agree, so that the worst-case total stays under the 900 s settings timeout.** You may move the grace inside the budget, or correct the text to "840 s plus a 10 s kill grace". Choose the smaller safe change and say why.
- **MINOR-2:** an attempt that starts late (after a lock wait or a retry) and times out writes a `timed-out` failure record (:487-491). The next stop with unchanged inputs then refuses without rerunning (:452-454). Fix this so that a timeout of an attempt that was not a full-budget first attempt writes **no** failure record. The hook must still **refuse** in that case (fail-closed), with an accurate message. A first attempt that had the full bound and timed out keeps today's behaviour. Add self-test cases that pin both behaviours, in throwaway projects only.

## Constraints

- **No other change.** Not NIT-1 to NIT-3, not the m5 scope (kept as is by the human), and not `guard-dangerous.sh`, `settings.json`, `.mcp.json`, `CLAUDE.md`, the role files, or `project/TestMarker.scala`.
- Every path must still refuse unless `sbt check` exits 0 or the hash matches. No new allow path. Keep bash 3.2 compatibility.
- Hook edits take effect live; this application is still subject to review and human ratification.
- Do not stage, commit or push, and use no destructive git command.
- If the guard or a permission rule blocks a command, report it verbatim. Do not rephrase, split, substitute characters, or script around it.

## Validate in the repository

- `bash -n` and `/bin/bash -n` on the changed hook scripts.
- `.claude/hooks/guard-selftest.sh` and `.claude/hooks/guard-selftest.sh --bash32`: report the exact counts. Before this change they were 290/0.
- `.claude/hooks/validate-agent-files.sh < /dev/null`.
- `git diff --stat` for the changed files, and sha256 of each changed file.

Report with the `docs/agents.md` §7 contract plus your seed contract, including the complete diff of this correction only.
