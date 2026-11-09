# Work order G1-R: factory-engineer, prepare the revised G1 amendment set (no repository writes)

**Owner:** factory-engineer. **Mode:** preparation only. You are the only agent running. **Wall-clock budget: 90 minutes.** At the budget, stop and report status (COMPLETE, or FAILED/BLOCKED-ON with partial results).

Read:
- `CLAUDE.md`, `docs/agents.md`, `.claude/hooks/*`, `.claude/agents/*`;
- `docs/agent-runs/phase-04/decision-register.md`, section "G1 and G2 human decisions (2026-11-08)": **the human's decisions govern**;
- `docs/agent-runs/phase-04/G1-proposal-factory-engineer.md` (your earlier proposal) and `G1-summary.md`;
- `project/TestMarker.scala` (read only; build-engineer owns it).

## Hard rules

- **Do not write any file in the repository.** You may write the proposed full files and diffs under `<scratchpad>/g1r/` (outside the repository) so that they can be applied exactly later.
- If the guard or a permission rule blocks any command, **report it verbatim and stop that line of work.** Do not rephrase, split, substitute characters, or script around it; your earlier proposal did that, and it is recorded as a process breach. Use the Read tool, and the Write tool into the scratchpad folder, instead of shell text that triggers the guard.
- Do not weaken any floor or existing guard.

## Prepare exactly this set

1. **G1-1 (approved):** the P4-2 diffs from proposal §7.1 and §7.2, regenerated against the current files.
2. **G1-2 (approved, conditional):** F6(a). Proposal §7.4 (`verify-tests-ran.sh`), the stop-hook concurrency self-test cases from §7.6, and the test-stop-row and residual-risk hunks from §7.3.
3. **G1-3 (REJECTED):** leave out everything for F6(b):
   - the `guard-dangerous.sh` changes in §7.5;
   - self-test cases F601–F632;
   - the G55 flip (G55 stays blocked);
   - the B6 rewrite and the "except the two F6 owned-write forms" text in §7.3.

   B6 stays exactly as it is now.
4. **G1-4 (approved with revisions):** a new `docs/agents.md` §8.3 that states:
   - (1) only one agent that can change relevant files (§8.1) runs at a time, **whether it runs in the foreground or the background**;
   - (2) read-only agents may run in parallel with each other only while no editing agent runs and the test marker is current (the documented safe conditions);
   - (3) every work order states a wall-clock budget; at the budget the orchestrator checks in, and an agent that overruns returns a partial status report (FAILED or BLOCKED-ON with what is done and what is not); the orchestrator records the overrun and asks the human before starting another agent on the same paths;
   - **remove** the rule that limits background agents to allow-listed commands; you may keep one sentence noting that a pending permission prompt can stall a background agent unseen.
5. **G1-5 (approved):** the B10 entry (§7.7) and self-test cases F640 and F641.
6. **G1-6 (approved revision), m5:**
   - **(a) Inventory:** list exactly which Markdown files the tests read, with file:line evidence. Search `datasets/tests/**`, `modules/*/src/test/**` and `tests/**`, and separate real reads from paths that only appear as test data. Orchestrator pointers (to be confirmed, not trusted): `datasets/tests/test_phase4_fixtures.py:138-139` (phase4-fixtures.md); `test_manifest.py:458-462` (schemas/openalex.md, CONTRACTS.md); `test_evidence.py:121`, `test_fetch.py:378` and `test_hardening.py:434` (CONTRACTS.md); the `p9-*.md` names in `test_fetch.py` and `test_hardening.py` look like throwaway-repo test data.
   - **(b) The narrowest correct relevant-file rule** that covers exactly those files, for example specific paths or `datasets/schemas/*.md`. Keep every other Markdown file excluded. Preserve fail-closed behaviour.
   - **(c) Diffs** for `docs/agents.md` §8.1 and for `is_relevant` (and any related functions) in `verify-tests-ran.sh`, plus self-test cases showing that the new Markdown paths are relevant and other Markdown is not.
   - **(d) An exact specification for build-engineer:** the identical change to `project/TestMarker.scala`, with the same patterns in the same order, as before/after text, so that the hook and `markTestRun` compute the same hash.
   - **(e) A safe apply order:**
     - Say what happens between the two applications, while the hook scope and the marker scope differ.
     - Confirm that the mismatch can only cause a refusal or an `sbt check` rerun, never an allow.
     - Recommend which side to apply first.
     - Propose how to show afterwards that both compute the same hash, for example by comparing the marker's inputs-sha256 with the hook's computed value through a read-only path.
7. Keep every remaining part of the original proposal that the human did not decide on out of this set.

## Validation (proposed texts, without writing repository files)

- `bash -n` and `/bin/bash -n` (3.2) on every proposed hook script copy in the scratchpad.
- Frontmatter checks on the proposed role files.
- `validate-agent-files.sh` on the current tree (baseline).
- If you can run the proposed `guard-selftest.sh` against the proposed scripts entirely inside a throwaway directory outside the repository, do so and report the counts. If that needs anything that writes into the repository, do not run it; say so.

## Report

Use the `docs/agents.md` §7 contract and your seed contract. Include:
- for each item G1-1 to G1-6: the files touched, the scratchpad paths of the full proposed files, sha256 of each, and the complete unified diffs;
- the m5 inventory;
- the apply order;
- the validation results;
- any guard blocks, verbatim.

State FILES CREATED/MODIFIED in the repository: none.
