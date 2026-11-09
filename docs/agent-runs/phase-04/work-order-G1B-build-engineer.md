# Work order G1-B: build-engineer, apply the G1-6 (m5) TestMarker side

**Owner:** build-engineer. **Scope:** `project/TestMarker.scala` only. You are the only agent running. **Wall-clock budget: 30 minutes.** At the budget, stop and report partial status.

**Authority:** human decision G1-6 (`docs/agent-runs/phase-04/decision-register.md`): "prepare coordinated hook and build-marker changes with matching hash scopes. Preserve fail-closed behavior."
- The hook side is already installed in `.claude/hooks/verify-tests-ran.sh` (`is_relevant`).
- `docs/agents.md` §8.1 now states the rule.

## Apply

1. Confirm that `project/TestMarker.scala` has sha256 `11bfe312…aee889` (the base). If it differs, stop and report BLOCKED-ON.
2. Make it byte-identical to `<scratchpad>/g1r/spec-build-engineer/project/TestMarker.scala`, whose sha256 must be `eb854c1fec19cc568ee5b80cd4db833ca65c08bf15db03da546cd161c4bafa87`.
   - The diff is `…/g1r/diffs/G1-6-TestMarker-spec.diff`.
   - Read and understand it first: `"docs/*"` moves out of `excluded`; a new `testReadDocs` list is relevant; a new `excludedDocs` list follows it; `isRelevant` checks excluded → testReadDocs → excludedDocs → included.
   - The scalafmt hook may reformat the file. If the bytes differ from the spec only by formatting, report that.
3. Confirm by reading that the pattern lists and their order are exactly the same as `is_relevant` in `.claude/hooks/verify-tests-ran.sh` (read-only for you).

## Verify

- Run `sbt -batch check` and report the exit code and the `markTestRun` line.
- The expected relevant-file count is 233 (225 + 8 Markdown files) if no other relevant file changed.
- Optional read-only cross-check: `python3 -I <scratchpad>/g1r/tools/scope_check.py <repo-root> .claude/hooks/verify-tests-ran.sh project/TestMarker.scala` must print 0 disagreements and the same inputs-sha256 as the marker. If the guard blocks this command because of the `.claude` path, report the block verbatim and skip it.

## Rules

No staging, commit or push. No edits outside `project/TestMarker.scala`. If the guard or a permission rule blocks a command, report it verbatim and do not rephrase, split, or script around it. Report with the `docs/agents.md` §7 contract.
