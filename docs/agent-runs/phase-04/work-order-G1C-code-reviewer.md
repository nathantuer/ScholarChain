# Work order G1-C: code-reviewer, review the applied G1 constitutional changes (read-only)

**Owner:** code-reviewer. Read-only. **Wall-clock budget: 60 minutes.** At the budget, return your verdict on what you have reviewed, and list what you have not.

**Decisions governing this review:** `docs/agent-runs/phase-04/decision-register.md`, section "G1 and G2 human decisions (2026-11-08)":
- G1-1 approved;
- G1-2 approved, conditional on self-tests and **this review**;
- G1-3 rejected;
- G1-4 approved with revisions;
- G1-5 approved;
- G1-6 approved revision.

**Applied files** (uncommitted; HEAD `0e74d76` has the previous versions):
- `.claude/agents/{hadoop,entity-resolution,domain,dataset}-engineer.md`
- `.claude/hooks/verify-tests-ran.sh`
- `.claude/hooks/guard-selftest.sh`
- `docs/agents.md`
- `project/TestMarker.scala` (build-engineer side of G1-6)

The prepared diffs are under `<scratchpad>/g1r/diffs/` (`G1-1.diff`, `G1-2.diff`, `G1-4.diff`, `G1-5.diff`, `G1-6.diff`, `G1-6-TestMarker-spec.diff`, `combined.diff`). The base copies are in `…/g1r/base/`.

## Check

1. **Fidelity to the decisions.**
   - Nothing from G1-3 is present: `guard-dangerous.sh` is unchanged, B6 and G55 are unchanged, and there is no owned-write exemption text.
   - §8.3 matches the G1-4 wording.
   - B10 wording is accurate against `guard-dangerous.sh` `marker_glob_hit`.
   - The G1-1 wording changes responsibilities only; no `tools:` line, path or autonomy change.
2. **F6(a) correctness** (`verify-tests-ran.sh`):
   - Every path can only refuse, unless `sbt check` exits 0 or the hash matches.
   - Lock acquire, break and release are correct, including the EXIT trap and a dead holder.
   - The shared 840 s budget, the retry signatures and the retry cap; no failure record on a concurrency failure.
   - The environment knobs can only lower values.
   - bash 3.2 compatibility.
   - Any way a concurrent or tampered state could produce an allow.
3. **m5 correctness:**
   - The hook's `is_relevant` and TestMarker's `isRelevant` use identical patterns in identical order with the same glob semantics.
   - The relevant set covers the Markdown that tests read (the inventory is in the G1-R report: 6 `datasets/schemas/*.md`, `modules/core/CONTRACTS.md`, `docs/agent-runs/phase-03/h1-spot-check-worksheet.md`), plus `datasets/samples/*` and `datasets/evidence/*`.
   - It is fail-closed (it only adds inputs).
   - `docs/agents.md` §8.1 matches the code.
4. **Self-test quality:** the new T-C*, T-L*, T-B1, T-MD0..8, F640 and F641 cases test what they claim, run only in throwaway directories, and never write the repository's marker.
5. **Regressions:**
   - No existing floor, deny rule or guard check is weakened.
   - `docs/agents.md` stays internally consistent (cross-references, B-list, §8.1, §8.2, §8.3).

## Orchestrator evidence (for context; not verified by you)

- G1-A: 7 files equal the prepared hashes; guard-selftest 290/0 under bash 5.3 and 290/0 with `--bash32`; validate-agent-files 0 failures.
- G1-B: TestMarker equals the spec (sha256 `eb854c1f…fa87`).
- Orchestrator: `sbt -batch check` exit 0, `markTestRun … inputs-sha256=4557c44c…8b69 over 233 relevant files`. The new hook, run with a failing fake `sbt` first on PATH, returned exit 0 without calling it, so the hook's hash equals the marker's.

## Report

Verdict APPROVE, REQUEST-CHANGES or BLOCKED-ON, with findings labelled BLOCKER, MAJOR, MINOR or NIT and file:line evidence, using the `docs/agents.md` §7 contract. Write nothing.
