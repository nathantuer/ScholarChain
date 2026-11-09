# G1: applied changes, evidence and review (prepared for final human ratification)

**Status:** applied; reviewed APPROVE; **ratified by the human on 2026-11-08** (G1-3 remains rejected; NITs accepted). Takes full effect after the session restart. Nothing is committed. The table below shows the G1-A hashes; three files were later changed by G1-D (see "Correction G1-D").

## Applied (uncommitted; HEAD `0e74d76`)

| File | Decision | sha256 after (equal to the prepared value) |
|---|---|---|
| `.claude/agents/hadoop-engineer.md` | G1-1 | `bf20d298…281b` |
| `.claude/agents/entity-resolution-engineer.md` | G1-1 | `c2c8c026…c45d` |
| `.claude/agents/domain-engineer.md` | G1-1 | `2335ef91…4b03` |
| `.claude/agents/dataset-engineer.md` | G1-1 | `fde7b44d…257e` |
| `.claude/hooks/verify-tests-ran.sh` | G1-2, G1-6 | `f7698b72…dad7` |
| `.claude/hooks/guard-selftest.sh` | G1-2, G1-5, G1-6 | `1f68cb1a…4bfc` |
| `docs/agents.md` | G1-1, G1-2, G1-4 (revised), G1-5, G1-6 | `9aa848b0…40b8` |
| `project/TestMarker.scala` (build-engineer) | G1-6 | `eb854c1f…fa87` |

- Constitutional diff: 7 files, +324/−66.
- Not applied: G1-3, rejected. `guard-dangerous.sh`, `settings.json`, `.mcp.json`, `CLAUDE.md` and `.claude/commands/*` are unchanged.
- Prepared diffs: `scratchpad/g1r/diffs/` (`combined.diff` sha256 `5b936d7e…94aca`).

## Evidence

- **Factory-engineer, in the repository:**
  - `guard-selftest.sh`: 290 passed, 0 failed (bash 5.3.20);
  - `guard-selftest.sh --bash32`: 290 passed, 0 failed (/bin/bash 3.2.57);
  - `validate-agent-files.sh`: 0 failures, 2 known notes;
  - `bash -n` passes under both shells.
- **Negative control** (G1-R, scratchpad): the final self-test against the hook without m5 gives 283/7. Exactly T-MD1 to T-MD7 fail, so the new cases distinguish the scopes.
- **Orchestrator §8.2:** `sbt -batch check` gave exit 0 (observed): core 312, hadoop 29, tests 16, Python 275; `markTestRun … inputs-sha256=4557c44c271c056d9543daa6f5359546b1bf68b8ade3d7f0181af477edae8b69 over 233 relevant files`.
- **Hook and marker agreement:** the new hook, given a SubagentStop JSON with a fake `sbt` that always fails first on PATH, returned rc=0 without calling it. It therefore found the marker's hash equal to its own.

## Independent review (code-reviewer, G1-C): **APPROVE**

No BLOCKER and no MAJOR. Fidelity to G1-1..G1-6 passes; F6(a) correctness, m5 parity and inventory, self-test quality, and regressions all pass.

| ID | Severity | Finding | Owner |
|---|---|---|---|
| MINOR-1 | MINOR | The docs (hook header :70-71, `docs/agents.md`:156) say the 10 s kill grace is inside the 840 s budget; the code (:470-475) adds it after, so the worst case is about 850 s, still under the 900 s timeout. The comments contradict each other (:103-104) | factory-engineer |
| MINOR-2 | MINOR | An `sbt check` attempt that starts late (after a lock wait or retry, as little as 120 s left) and times out writes a `timed-out` failure record (:487-491). The next stop then refuses without rerunning. Fail-closed, but contrary to the "no failure record on concurrency" intent | factory-engineer |
| NIT-1 | NIT | The docs say one self-test case writes a marker (in a throwaway project); three do (T-L4, T-MD7, T-MD8) | factory-engineer |
| NIT-2 | NIT | `verify-tests-ran.sh:45` describes the Phase 1 state as "only Markdown, .claude/** and docs/**", now inexact | factory-engineer |
| NIT-3 | NIT | No automated hook/TestMarker parity test; parity rests on the orchestrator's observation | build-engineer / test-engineer |

The reviewer did not verify: the hashes; the self-test runs on the applied files; the validator; `sbt check`. Those are recorded above by the factory-engineer and the orchestrator.

## Correction G1-D (MINOR-1 and MINOR-2, ordered fixed by the human) and its verification

- **Changes:**
  - MINOR-1 is text only: "840 s plus a 10 s kill grace after it, worst case about 850 s".
  - MINOR-2: a `LOCK_WAITED` flag. Only a first attempt that did not wait for the lock records a timeout; a late timeout refuses and writes no record.
  - New self-test cases T-B2, T-B3, T-B4.
- **Files and hashes:** `verify-tests-ran.sh` `41cc70fa…f11a`, `guard-selftest.sh` `6a78476d…c9ee`, `docs/agents.md` `cd54127f…bd09`.
- **Budget:** the G1-D agent ran about 70 minutes against a 45-minute hard budget, about 36 minutes of it with the machine asleep. It stopped and reported BLOCKED-ON, and the human then authorized this verification.
- **Scope, orchestrator `diff` against the pre-correction copies:**
  - `verify-tests-ran.sh` changes only at 6-8, 71-79, 108-111, 191-193, 220 and 498-508;
  - `guard-selftest.sh` gains only the block at 590-605;
  - `docs/agents.md` changes only line 156.
  - `guard-dangerous.sh`, `settings.json`, `.mcp.json` and `CLAUDE.md` are unmodified.
- **Verification (orchestrator, 2026-11-08):**
  - `caffeinate -i guard-selftest.sh --bash32`: **293/0** (B01cap 1 s). The factory-engineer's bash 5.3 run: 293/0. Validator: 0 failures.
  - `sbt -batch check`: **exit 0**; 312/29/16 plus 275 Python; `inputs-sha256=4557c44c…8b69 over 233`.
  - Hook and marker agree: a failing fake `sbt` gives rc=0.
  - **Negative control** against the pre-correction hook: 291/2. Exactly T-B3 and T-B4 fail, on the message and on `post_no_record`.
- **Re-review (code-reviewer, G1-E): APPROVE.** 0 BLOCKER, MAJOR or MINOR. New NITs:
  - G1E-NIT-1: the self-test header doesn't list T-B2 to T-B4.
  - G1E-NIT-2: T-B3 depends on timing (it can fail falsely on a slow host, never pass falsely).
  - G1E-NIT-3: `LOCK_WAITED` also covers waiting on an ownerless or racing lock (it only errs towards a rerun).
  - G1E-NIT-4: `post_timeout_record` doesn't validate the full record.
- **Still open from G1-C**, out of scope by the human's decision: NIT-1 to NIT-3.

## Process record

- The factory-engineer's prohibited retry of blocked commands (G1 proposal §6) stays documented.
- Guard blocks during G1, all reported and not retried:
  - G1-R: two blocks (B3 and broad `rm`);
  - my archive `cp`: the constitutional heuristic;
  - G1-B `scope_check.py`: the constitutional heuristic.
- G1-R ran ≈8.6 h (harness) against a 90-minute budget, though its report says within budget. Unexplained.
- A second, unattributed `sbt check` ran during G1-B (probably a stop hook in the mismatch window).
