# Phase 1 repair, round 1

- Date: 2026-11-01/02
- Input: code-reviewer REQUEST-CHANGES (`review-report.md`, preserved verbatim)
- Repair owner: factory-engineer (fresh subagent context, work order from the orchestrator)
- Assembled by: orchestrator, from factory-engineer's final report and orchestrator checks
- Status: **NOT ratified, NOT re-reviewed, NOT committed.** No human approval is implied by this file.
- Evidence: `repair-01-evidence/` (88 files copied from the session scratchpad: `evidence/`, `fixtures/`, `bin/`). The full unified diff is `repair-01-evidence/evidence/11-unified-diffs.patch`. Pre-repair originals are in `repair-01-evidence/evidence/orig/`.

## 1. Files changed

| File | Change | sha256 after repair |
|---|---|---|
| `.claude/hooks/guard-dangerous.sh` | Repairs C1, H1, H2, H3, M1, M6, M7 (part), M8, L1, L9 (part) | `618d1a562bc00d77f5530035c36b9624c2db395d33c6ae581f3c591b520492e0` |
| `.claude/hooks/guard-selftest.sh` (new) | Standalone guard regression self-test (M5, part) | `8b9e29041debeda789e1fc64377577234841b4bfd5ab87d13546bc5e84bd2390` |
| `.claude/hooks/validate-agent-files.sh` | Accepts the documented standalone self-test in its orphan check | `8abcd1f4460f52e9dec68cfee4c32e65dfb6709af3bca9b6ac3c8a02c673a33a` |
| `.claude/settings.json` | Adds 7 deny rules (git `--output`; `.env*`; Terraform, gh, kube credential paths). Allow (48) and ask (15) are unchanged; deny goes from 95 to 102; `defaultMode` is unchanged | `2a932ce44c5c56353c4a725741c7e89716b9b1781c58b1145bc16aa006f77e89` |
| `docs/agents.md` | §8: a self-test row and three residual-risk bullets (64 KiB cap, command substitution, hot reload before ratification) | `fdbca5d189c52d97001444feb8bb9007f6bb3f3892d90ee83ef04be58f991e0e` |

Files factory-engineer reports as unchanged: `CLAUDE.md`, `.mcp.json`, `verify-tests-ran.sh`, `format-scala.sh`, every agent and command file. The orchestrator confirmed with `git diff --exit-code HEAD` that the seed `.claude/agents/factory-engineer.md`, `README.md` and `authority-matrix-v1.md` are unchanged, and that the installed hashes above match `repair-01-evidence/evidence/12-installed-sha256.txt`.

## 2. Reproduction (before repair; guard probes piped JSON only, nothing executed)

| Finding | Result | Before | After |
|---|---|---|---|
| C1 git `--output` writes files | CONFIRMED (guard side, and git side in an empty scratch repo). The same class covers `git diff`/`git show` `--output`, `git archive`/`format-patch -o`, and `python3 -m json.tool IN OUT` | exit 0 | exit 2 |
| H1 case and `//` path aliases | CONFIRMED (6 payloads; APFS is case-insensitive) | exit 0 | exit 2 |
| H2 force push hidden by a second `git push` | CONFIRMED (7 variants) | exit 0 | exit 2 |
| H3 marker named through wildcards or braces | CONFIRMED on the guard side (9 variants). The Stop-hook consequence is inferred, not demonstrated | exit 0 | exit 2 |

The reviewer's git-side example `--format=hello` fails as written (it needs `format:hello`). The finding still holds.

## 3. Validation (as reported by factory-engineer; outputs in `repair-01-evidence/evidence/`)

- `bash -n` (bash 5.3 and 3.2) and `test -x` pass on all hooks; `jq -e` parses `settings.json` and `.mcp.json`.
- The validator reports 0 failures and 2 notes.
- `guard-selftest.sh`: 151 passed, 0 failed (bash 5.3 and 3.2). Against the original guard: 93 passed, 51 failed, so the test detects the defects.
- Installed-guard probes: core 120/120; extra 24/25 (the miss is B01, a documented residual risk); real project root 41/41 owned-path writes still allowed.
- M8 timing: a 29 KB `rm` payload took 112 s before (fail-open past the 30 s timeout) and about 1 s after. Inputs over 64 KiB block.
- Incident during repair: the first installed version (v1) over-blocked jq `{…}` expressions and `{ …; }` groups for a few minutes. It was fixed and reinstalled as v2. Evidence: files 16 and 17.

**Orchestrator independent checks.** The `git status`, the hash comparison and the unchanged-file checks above were run by the orchestrator. Running the self-test and validator independently was **not possible**: the guard blocked the orchestrator's command (see §6).

## 4. Triage of MEDIUM and LOW findings

| ID | Decision | Basis |
|---|---|---|
| M1 symlinks | REPAIRED | README:387; matrix P4 |
| M2 script syntax checks blocked | DEFERRED to Phase 13 | It over-blocks (fails closed); the scripts don't exist yet; relaxing a pattern needs human OK |
| M3 loop-break | BLOCKED-ON human | §5 |
| M4 default mode | BLOCKED-ON human | §5 |
| M5 reproducible audits | REPAIRED (part): guard self-test | A test-hook self-test is deferred because that hook was not touched; the evidence is archived here |
| M6 destructive DB and query operations | REPAIRED | README:363 |
| M7 secret paths | REPAIRED (part) | `.tfvars` deferred to human; Grep-at-root is left to live probe 7 |
| M8 fail-open | REPAIRED | Floor 1 |
| M9 orchestrator write scope | BLOCKED-ON human | D3, README:351 |
| M10 live before ratification | REPAIRED (disclosure in `docs/agents.md`) | README:301 rule 8 cannot be enforced against hot reload |
| M11 sbt chaining and AWS profile | DEFERRED to Phase 2 / BLOCKED-ON human (profile) | Build is Phase 2; the profile is undefined |
| L1 | REPAIRED | README:390 |
| L2, L6 | DEFERRED to Phase 2 | P5 feasibility is checked in Phase 2 |
| L3 | DEFERRED to Phase 13 | The scripts don't exist |
| L4 Bash for built-in agents | BLOCKED-ON human | A narrowing choice that affects built-in agents |
| L5 | DEFERRED, decide by Phase 9 | D4 item 3 minimum |
| L7 | DEFERRED to live probe 9 | `uv` is not installed |
| L8 | DEFERRED, tied to M3 | |
| L9 | REPAIRED (part: EMR Serverless) | OpenSearch capacity is not in the P8 list |
| L10 | BLOCKED-ON human | `docs/agent-runs/**` is human-owned |

## 5. M3 and M4 (no policy change made)

**M3, the 3-refusal loop-break.**
- Matrix D4 (line 66): "refuses completion unless it passes". Seed line 62 and README:299 and :389 say the same.
- prompt.md:90, on the other side: "Avoid infinite stop loops (respect stop_hook_active)".
- Options:
  - A: ratify the loop-break as an amendment.
  - B: remove it and always refuse (strict D4; can loop until you interrupt).
  - C: keep it, and make the orchestrator treat it as FAILED (needs a procedure amendment; message delivery is unverified).

**M4, deny by default.**
- Seed line 43 and prompt.md:92 say "default deny; every allow traces to a matrix entry". README:362 and :938 require only explicit allow and deny lists.
- Current settings: `defaultMode: "default"`, with `Write(/**)` and `Edit(/**)` allowed. Neither allow traces to a matrix entry.
- Options:
  - A: keep it and amend the wording.
  - B: `dontAsk` (auto-deny unlisted actions; the prompts for per-run approvals, commit and push are lost).
  - C: drop `Write(/**)` and `Edit(/**)` (every write prompts).

## 6. Orchestrator observations

1. The harness flagged factory-engineer's result with "SECURITY WARNING … [Self-Modification]". The modified paths (`.claude/hooks/*`, `.claude/settings.json`, `docs/agents.md`) are factory-engineer's owned paths, and the work order requested the change. The hashes were checked as in §1. The seed role file was not modified. The flag is recorded here for human review.
2. The repaired guard blocked two read-only orchestrator commands on 2026-11-02. Neither was retried in rephrased form.
   - A status check that included `ls -la .claude/.last-test-run 2>&1` was blocked as a marker write ("could write, move, or delete .claude/.last-test-run"). This is a likely false positive on the `2>&1` redirect.
   - A command that diffed the original files against the current constitutional files and ran `guard-selftest.sh` and the validator was blocked as "could modify a constitutional file". This is a likely false positive of the Bash write heuristic on read-only `diff`, `jq` and process substitution.
   - Both fail closed. Consequence: the orchestrator could not independently rerun the self-test or the validator.
3. The guard and settings changes were enforcing in this session as soon as they were written, before ratification (M10).

## 7. Decisions requiring the human

- M3 option; M4 option; M9 orchestrator write scope.
- `.tfvars` read denial (M7); the approved AWS profile (M11); Bash for unknown or built-in agents (L4); provenance of `docs/agent-runs/README.md` (L10).
- Approval of the M2 relaxation before Phase 13.
- Whether to keep the added `python3 -m json.tool` outfile block. It was not a reviewer finding (same class as C1).
- Accept or reject the residual risks: B01 command substitution, the 64 KiB cap, the `.key` false positive, the brace and `.claude`-mention heuristics, and the over-blocks in §6.
- Next gate: code-reviewer re-review, then post-restart probes 1a, 1b, 2-6, then ratification, commit and restart.
