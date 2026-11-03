# Phase 1 repair, round 4 (final round)

- Date: 2026-11-02
- Scope: the five REQUIRED NOW findings from the orchestrator's Phase 1 assessment ((i), (ii), HIGH-1, MED-5, HIGH-4), the single HIGH-2 force-via-xargs verification, the documentation sync, and the consolidated final report (README:963).
- Repair owner: factory-engineer (fresh subagent context)
- Assembled by: the orchestrator, from factory-engineer's final report
- **Status: NOT re-reviewed, NOT ratified, NOT committed.** No human approval is implied.
- Consolidated final report (end state; supersedes `agent-report.md` for the end state): `final-report.md`
- Evidence: `repair-04-evidence/` (45 files: `evidence/`, `fixtures/`, `bin/`, and `pre/` pre-repair copies). Complete diff against HEAD: `repair-04-evidence/evidence/complete-diff-vs-HEAD.patch` (sha256 `7f41e589…c35a`). Round-4 diff only: `repair-04-evidence/evidence/70-round4-only.patch`.

## 1. Files changed (orchestrator re-verified the installed hashes on 2026-11-02)

| File | Change | sha256 after |
|---|---|---|
| `.claude/hooks/guard-dangerous.sh` | (ii) non-ASCII file-tool write path block; HIGH-1 joins backslash-newline before every check; `pwd -P` comment corrected | `ab13a44ab59b9bf47cc8d73954e6d880d53b67b4390c4c19ac82f139f0a85c6c` |
| `.claude/hooks/verify-tests-ran.sh` | MED-5: a missing marker refuses whenever relevant files exist, including ignored and excluded ones; HIGH-4: every internal error refuses | `f5533f5061c05adc8c584d3888e5e0bdd1b9536ed3f6b76d2fd76082cc81830d` |
| `.claude/hooks/guard-selftest.sh` | Regression cases J01, U01, S01, T-M5, T-H4 and the control T-P1 | `db69d129ebf1c06ca6099879d927a4c4b6aaa997e2a1ffe6eb6696e3d3bce6bc` |
| `.claude/settings.json` | (i) `Bash(bash -n *)` → `Bash(bash -n .claude/hooks/*)` and `Bash(bash -n scripts/*)` (allow 77 → 78; ask and deny unchanged) | `835bcbab970486013bb4caf21e9b584559a8f73b7f2dd56a229346ba64145690` |
| `docs/agents.md` | §8 synced to the code; "Accepted residual risks" list added | `2cf9679e183389d9e0e49a9deaabffdc1c0384316433acdc270b8b26f6a2523d` |

The orchestrator also confirmed that the seed `factory-engineer.md`, `README.md` and `authority-matrix-v1.md` are unchanged against HEAD (`git diff --exit-code HEAD`).

## 2. Results (factory-engineer; outputs in the evidence folder)

- `guard-selftest.sh`: 216/216 under bash 5.3 and 3.2 on the installed files. Against the pre-repair files, exactly the five new cases fail and the control passes.
- `validate-agent-files.sh`: 0 failures, 2 notes. `bash -n`, `test -x` and `jq` pass.
- (i): no admitted `bash -n` form executes code. The old-pattern controls did execute.
- (ii) and HIGH-1: every fixture goes from exit 0 to exit 2; the ASCII owned-write and multi-line controls are unchanged.
- MED-5 and HIGH-4: every bypass case goes from exit 0 to exit 2. A mirror of the real repo (195 files) still allows with 0 sbt calls, so Phase 1 does not deadlock.
- HIGH-2: `echo --force | xargs git push origin main` and the `-f` form were already blocked (exit 2), so nothing changed. Plain push through xargs is an accepted residual.
- Not runtime-tested: the hashing-failure branch, because it needs a v1 marker. It was checked by code inspection only.
- The guard blocked two read-only commands of factory-engineer's, both false positives of the marker heuristic. Neither was retried in another form.

## 3. Disclosed choices and new residuals

- MED-5 uses `git ls-files -co` without `--exclude-standard`, so ignored and excluded source counts when the marker is missing. That closes the reviewer's `.git/info/exclude` vector.
- New residual: when a non-hash marker exists, source committed after the marker was written is not seen. Phase 2 hash markers close this.

## 4. Remaining gates

1. A code-reviewer re-review of round 4.
2. M4 precedence: BLOCKED-ON the post-restart probe P2.
3. Human acceptance of the residual risks (`final-report.md` §9; MED-6 is the most significant).
4. Human decisions: `human-gate.md` (ratification statement, residuals, the M4 "default deny" interpretation, L10, and the carried items M9, M7 `.tfvars`, M11, L4).
5. Commit, restart, the probes in `final-report.md` §10, then record the results and the commit hash.
