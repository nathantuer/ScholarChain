# Work order G1-E: code-reviewer, re-review the corrected G1 changes (read-only)

**Owner:** code-reviewer. Read-only. **Wall-clock budget: 35 minutes.** At the budget, return your verdict on what you have reviewed, and list what you have not.

**Context:** your G1-C review (`docs/agent-runs/phase-04/G1-review-and-ratification-package.md`) gave APPROVE with MINOR-1 and MINOR-2. The human ordered both fixed before ratification (`decision-register.md`, "G1 final ratification review: human decisions"). The factory-engineer applied the correction (G1-D).

**Changed files** (the pre-correction copies are in `<scratchpad>/pre/`):
- `.claude/hooks/verify-tests-ran.sh`: MINOR-1 text; MINOR-2 `LOCK_WAITED` flag and the timeout branch.
- `.claude/hooks/guard-selftest.sh`: new cases T-B2, T-B3, T-B4 and `pre_release_lock`.
- `docs/agents.md`: the §8 test-stop row text.

## Check

1. **MINOR-1:** every description (hook header, F6 paragraph, budget comment, `docs/agents.md` row) now matches the code: an 840 s shared budget plus a 10 s kill grace after it, worst case about 850 s, under 900 s.
2. **MINOR-2:**
   - A timeout writes a `timed-out` failure record only for a first attempt that did not wait for the lock.
   - A late timeout (after a lock wait or a retry) refuses (exit 2) and writes no record.
   - `LOCK_WAITED` is set only when actually waiting for a live holder.
   - **No new allow path**: the only exits to 0 are still a passing `sbt check`, a current marker or a matching hash.
   - bash 3.2 compatibility.
3. **Self-tests:** T-B2, T-B3 and T-B4 test what they claim, run only in throwaway projects, and leave no lock.
4. **Scope:** nothing else changed relative to the pre-correction copies (NIT-1 to NIT-3 are deliberately out of scope).

## Orchestrator evidence (for context; not verified by you)

- `guard-selftest.sh --bash32` (machine kept awake, `caffeinate -i`): 293 passed, 0 failed; B01cap 1 s.
- The factory-engineer's bash 5.3 run: 293/0. Validator: 0 failures.
- `sbt -batch check`: exit 0; core 312, hadoop 29, tests 16, Python 275; `inputs-sha256=4557c44c…8b69 over 233`.
- The hook with a failing fake `sbt` returned rc=0, so the hook and marker agree.
- **Negative control:** `guard-selftest.sh --stophook <pre>/verify-tests-ran.sh` gave 291 passed, 2 failed. Exactly T-B3 and T-B4 fail, including on `post_no_record`.

## Report

Verdict APPROVE, REQUEST-CHANGES or BLOCKED-ON, with findings labelled BLOCKER, MAJOR, MINOR or NIT and file:line evidence, using the `docs/agents.md` §7 contract. Write nothing.
