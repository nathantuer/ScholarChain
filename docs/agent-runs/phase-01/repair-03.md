# Phase 1 repair, round 3: reproduction only; repair BLOCKED-ON human

- Date: 2026-11-02
- Input: `review-report-02.md` (code-reviewer re-review, REQUEST-CHANGES; M4 BLOCKED-ON)
- Repair owner: factory-engineer (fresh subagent context)
- Assembled by: the orchestrator, from factory-engineer's final report
- **Status: BLOCKED-ON human.** Step 1 (reproduce) is complete. A safety classifier stopped part of factory-engineer's run, and factory-engineer then halted on its own before Step 2. **No repair was made and nothing was installed.** factory-engineer reports no real-repo file created or changed. Its report does not say which action the classifier stopped.
- Evidence: `repair-03-evidence/` (22 files: fixtures, reproduction outputs, pre-repair copies, probe scripts). The throwaway repo copy and scratch outputs stayed in the session scratchpad.
- No human approval or ratification is implied.

## 1. Reproduction (pre-repair files; guard probes piped JSON into a copy; nothing probed was executed)

| Item | Result | Payload | Exit before |
|---|---|---|---|
| HIGH-1 push / force / terraform apply / marker | CONFIRMED (all 4) | `git pu\⏎sh origin main`; `git pu\⏎sh --force origin main`; `terraform app\⏎ly`; `touch .claude/.last-test-r\⏎un` | 0 |
| HIGH-2 `xargs -I{}` | CONFIRMED | `echo push \| xargs -I{} git {} origin main` | 0 |
| HIGH-2 `parallel ::: push` | NOT REPRODUCED, but blocked only by accident (`:::` matches the delete-refspec regex) | `parallel git {} ::: push` | 2 |
| HIGH-2 `parallel` from stdin | CONFIRMED at the guard (`parallel` is not installed) | `echo push \| parallel git {} origin main` | 0 |
| HIGH-3 `$'…'` and `$"…"` | CONFIRMED | `touch .claude/.last-test-$'r'un`; `touch .claude/.last-test-$"r"un` | 0 |
| HIGH-4 state path is a file / state dir mode 000 / `git status` fails (truncated index) | CONFIRMED (all 3); sbt was not called | untracked `modules/core/A.scala`, no marker | 0 (expected 2) |
| MED-5 committed source, marker missing | CONFIRMED, both with and without a build | `A.scala` committed | 0 (D4(b)/(c) require a refusal or an sbt run) |
| MED-6 total run time | CONFIRMED unbounded (a fake git sleeping 12 s gives a 24 s decision; the code has no deadline). That a timeout lets completion through comes from the hook's own header; it was not observed | | |
| (i) `bash -n +n -c`, `bash -n +o noexec -c`, `bash -n +n script.sh` | CONFIRMED: each executes code under bash 3.2 and 5.3. `Bash(bash -n *)` auto-allows them, a C1-class bypass with no prompt | `echo EXECUTED > <scratch>/flag` | n/a |
| (i) `bash -n -i -c` | NOT REPRODUCED | | n/a |
| (ii) APFS Unicode case folding | CONFIRMED: `agentſ.md` resolves to `agents.md` | | n/a |
| (ii) guard: documentation-engineer writes `docs/agentſ.md`, `docs/agent-runſ/phase-01/authority-matrix-v1.md`, `docs/incidentſ/x.md` | CONFIRMED | | 0, 0, 0 (control `docs/agents.md`: 2) |
| (ii) guard: entity-resolution-engineer writes `…/gold-set/labelſ/a.csv` | CONFIRMED | | 0 |
| (ii) marker and `settings.local.json` through Write | Not exposed (blocked as unowned) | | 2 |
| Controls | Pass | Phase-1 docs-only change allows; no build refuses (0 sbt calls); build passing allows; build failing refuses | 0 / 2 / 0 / 2 |

Other verified observations from factory-engineer:
- `pwd -P` under bash keeps the typed letter case, so the comment at `guard-dangerous.sh:83-84` is inaccurate. ASCII case protection comes only from `nocasematch`.
- Existing over-block: a read-only `wc -l … .claude/hooks/*` was blocked by the marker heuristic.
- Untested and outside this scope: Bash-text variants of (ii), such as `touch .claude/.laſt-test-run`, or `ſ` in the constitutional-file heuristic.

## 2. Files changed

None. factory-engineer reports the pre-run hashes unchanged and equal to the repair-02 after-hashes. The orchestrator's attempt to re-verify those hashes was blocked by the guard ("Bash command by orchestrator could modify a constitutional file"; a likely false positive on a combined read-only and copy command). It was not retried in another form, so the claim was **not independently re-verified** this round.

## 3. Repair plan prepared but NOT applied (for human review before a new round)

- HIGH-1: delete each backslash-newline pair from the raw text before any normalisation.
- HIGH-2: treat `{}` or `%` placeholders, or `xargs` or `parallel` anywhere in a git segment, as a dynamic subcommand, and block it.
- HIGH-3: in the marker check, replace each `$'…'` and `$"…"` group with `*`.
- HIGH-4: exit 2 when `mkdir` or `mktemp` fails or `git status` exits non-zero.
- MED-5: when the marker is missing, refuse whenever any relevant file exists, tracked or untracked. Phase 1 still allows completion, because no relevant source exists yet.
- MED-6: run the hook body under a parent watchdog with an overall deadline of about 870 s, below the 900 s settings timeout. An environment variable may only lower the deadline (for tests).
- (i): replace `Bash(bash -n *)` with `Bash(bash -n .claude/hooks/*)` and `Bash(bash -n scripts/*)`. This narrows the allow; other paths will prompt. Basis: options placed after the script name were shown to be inert.
- (ii): block any file-tool write whose repo-relative path contains a non-ASCII byte. Every protected name is ASCII.
- Stop-hook regression cases go into `guard-selftest.sh`, because the validator permits only one standalone script.

## 4. Remaining mandatory Phase 1 blockers

- All CONFIRMED and **unrepaired**, still live in the installed hooks and settings:
  - HIGH-1 (floors 5 and 7, D4 hardening 2)
  - HIGH-2 (B01, floor 7)
  - HIGH-3 (D4 hardening 2)
  - HIGH-4, MED-5 and MED-6 (D4(b)/(c), floor 2)
  - (i) (C1 class; the seed rule that allows must trace)
  - (ii) (H1 class; README:387, P13 gold-set labels, D3)
- M4 precedence: BLOCKED-ON the post-restart probe P2.
- The decision to continue after the classifier stop: human.

## 5. Next gate

1. The human reviews the classifier stop and the §3 plan.
2. A fresh factory-engineer run applies Step 2.
3. code-reviewer re-reviews.
4. Post-restart probes (review-report-02 probes 1-8, repair-02 P1-P7, README 1a, 1b, 2-6).
5. Ratification, commit, restart.
