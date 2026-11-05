# Phase 1 carry-over checks: MED-6 and the SubagentStop refusal cap

Phase 1 `human-gate.md` §4 rows 3 and 18 asked for these checks in Phase 2. Every check ran through the normal hooks. No safety control was bypassed or disabled. Evidence: `verification/med6-component-timings.txt`, `verification/cap-probe/`, `placeholder-reports.md`.

## 1. MED-6: the Stop hook has no overall deadline (row 3)

Risk: only `sbt check` is bounded (840 s). If `git status`, `git ls-files`, hashing and sbt together exceeded the 900 s settings timeout, Claude Code would treat the timeout as non-blocking and let completion through.

Observed on the real tree (orchestrator, 2026-11-03T23:35:12Z):

| Hook step | Observed |
|---|---|
| `git status --porcelain=v1 -z --untracked-files=all` | 0.068 s |
| `git ls-files -co --exclude-standard -z` (hash input) | 0.063 s |
| `git ls-files -co -z` (marker-missing mode, includes ignored build output) | 0.252 s |
| `shasum -a 256` over all 291 non-ignored files (a superset of the 27 relevant files) | 0.320 s |
| `sbt -batch check`, warm (orchestrator and agent runs, 0 tests) | 9-13.6 s |
| `sbt -batch Test/compile`, first in the session (not fully cold) | 36 s (agent-reported) |
| Cold meta-build compile in a fresh scratch copy outside git | about 7 min (agent-reported, repair-02) |

Assessment: today the non-sbt steps take under 1 s in total, so the hook decides more than 880 s before the 900 s timeout. **The risk is not closed. It is bounded only by today's tree size.** It grows with (a) git-visible files under `datasets/**`, which are hashed by the hook, at build load, and before and after tests (`repair-02.md`, R2-L1 residual 4); and (b) real Spark and Hadoop test suites, which count against the 840 s sbt bound. A fully cold `sbt check` (empty coursier cache and meta-build) was **not** measured in the repository (review L8). The agent-reported ~7 min cold meta-build compile shows that a cold first run can approach the bound. Recommendation: keep row 3 accepted; re-measure at Phase 3 and Phase 4 once datasets and tests exist; the human may run a cold clone (L8).

## 2. SubagentStop refusal cap (row 18(b))

Question: does Claude Code cap SubagentStop refusals the way it caps Stop refusals (9 refusals, 8 fed back, then the turn ends)?

Procedure (dispatches 21-22):
1. test-engineer (owner of `tests/**`) wrote one deliberately failing MUnit test, `tests/src/test/scala/probe/SubagentStopCapProbe.scala`. It did not run sbt, and it was told to log every resume in `scratchpad/cap-probe/attempts.log` and not to fix anything.
2. A separate test-engineer cleanup removed the file and ran `sbt -batch check` (EXIT=0, hash `6b0de6c3…` over 27 files, equal to the pre-probe state).

Observed:
- The SubagentStop hook **fired** for the probe agent. Hook state file `probe-agent.failed-check` was written: `result=failed`, `recorded-at=2026-11-04T00:24:40Z`, fingerprint `inputs-sha256:240f662e…a93e`. `probe-agent.sbt-check.log` shows `(tests / Test / test) sbt.TestsFailedException`.
- The probe agent's final report (`STATUS: FAILED`, deliberate) was **delivered to the orchestrator anyway**, at about the same time.
- The agent was **never resumed**. `attempts.log` holds only `attempt 1 2026-11-04T00:24:17Z`, followed by the cleanup line. The task notification reports 3 tool uses for the probe agent (log append, Write, report), so no refusal was fed back to it.
- For comparison, the orchestrator's own Stop hook refused 3 consecutive stop attempts while the probe file existed. The first refusal ran `sbt check` (exit 1). The second and third refused from the failure record without re-running sbt ("already failed for exactly these inputs"). The orchestrator did not fix the file; cleanup was routed to its owner.

Conclusion (observed, this client build, one trial): **a SubagentStop refusal did not stop a subagent's report from reaching the orchestrator, and did not resume the subagent.** In this trial the effective SubagentStop cap was 0 resumes, not 8. Floor 2 therefore cannot hold back a subagent's report. The agent here reported FAILED honestly, but a subagent could hand back COMPLETE while tests fail, and the hook would not stop it.

Consequences:
- Mitigation 18(a) is **required, not optional**: the orchestrator must treat every subagent report as unverified and confirm `sbt check` itself before accepting COMPLETE. The orchestrator did this throughout Phase 2: its own `sbt check` runs after build-engineer dispatch 01, after repair-01, after repair-02, and at the end.
- The human should decide on 18(c): a factory-engineer amendment to `docs/agents.md` §8 to record that SubagentStop does not block report delivery. Optionally, ask for orchestrator wording that makes 18(a) a written rule.
- Single trial. Not tested: an agent ending without its report-handback step, and other client versions.

## Appendix: probe and cleanup reports (verbatim, harness indentation removed)

### Probe (test-engineer, dispatch 21)

```text
STATUS: FAILED
This was a deliberate probe, so `sbt check` is expected to fail.
OWNER: test-engineer
WORK ORDER: Phase 2 SubagentStop refusal-cap probe. Add one deliberately failing munit test under tests/**, record attempt 1 in the scratch log, and end the turn without running sbt or fixing anything.
FILES CREATED: /Users/nathan.t/ScholarChain/tests/src/test/scala/probe/SubagentStopCapProbe.scala (contents exactly as the work order gave them)
FILES MODIFIED: none in the repository. Outside the repository, I appended to the scratch log /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/cap-probe/attempts.log
COMMANDS RUN:
- `mkdir -p .../scratchpad/cap-probe; echo "attempt 1 $(date -u +%Y-%m-%dT%H:%M:%SZ)" >> .../cap-probe/attempts.log; cat .../cap-probe/attempts.log` exited 0. The log now reads: `attempt 1 2026-11-04T00:24:17Z`
TEST RESULTS: Not run. The work order says not to run sbt. The probe test is written to fail with assert(false).
VALIDATION RESULTS: The Write tool created the file successfully. No hook or guard blocked anything. The test marker and the hook state were not touched.
ASSUMPTIONS: The tests/** sbt project picks up tests/src/test/scala and has munit on its test classpath. I did not check this, because checking would mean running sbt.
RISKS:
- `sbt check` stays failing until the cleanup work order removes the file.
- I report through SubagentHandback, which ends my run. If the SubagentStop hook refuses me, it may not resume me in a way that lets me add attempt lines to the log. A log that stops at attempt 1 may mean that, not that a cap exists.
MANUAL ACTION REQUIRED: Watch how many times the SubagentStop hook refuses me and record it. Run the cleanup work order to remove the probe file.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The cleanup work order deletes tests/src/test/scala/probe/SubagentStopCapProbe.scala and `sbt check` passes again.

Awaiting SubagentStop decision.
```

### Cleanup (test-engineer, dispatch 22)

```text
STATUS: COMPLETE
OWNER: test-engineer
WORK ORDER: Phase 2 probe cleanup. Delete tests/src/test/scala/probe/SubagentStopCapProbe.scala and its empty directory, confirm the tests tree, run `sbt -batch check` and check that the inputs-sha256 matches the pre-probe value, then add a line to attempts.log. No commits.

FILES CREATED: none
FILES MODIFIED: none in the repository. Deleted: tests/src/test/scala/probe/SubagentStopCapProbe.scala and the directory tests/src/test/scala/probe. tests/src/test/scala/.gitkeep was not touched. Outside the repository, I appended one line to /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/cap-probe/attempts.log.

COMMANDS RUN:
1. `ls -la tests/src/test/scala/probe && rm tests/src/test/scala/probe/SubagentStopCapProbe.scala; echo "RM_EXIT=$?"` exited 0. The directory held only SubagentStopCapProbe.scala (217 bytes). Output: RM_EXIT=0.
2. `rmdir tests/src/test/scala/probe; echo "RMDIR_EXIT=$?"; git status --porcelain=v1 --untracked-files=all -- tests` exited 0. Output: RMDIR_EXIT=0, then `?? tests/src/test/scala/.gitkeep`.
3. `sbt -batch check > /private/tmp/claude-501/-Users-nathan-t-ScholarChain/5368c5b0-7136-48b3-8ba3-d292ce91dccd/scratchpad/cap-probe/cleanup-check.log 2>&1; echo "EXIT=$?"` was run from the repository root. Output: EXIT=0.
4. A combined command was BLOCKED by guard-dangerous.sh. It grepped the log and also ran `cat .claude/.last-test-run`. The guard message was: "BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4)". I did not retry the marker read. My guess is that the `;`-joined command with a variable set off the guard's heuristic, since a plain `cat` read is supposed to be allowed. I then ran only the grep on the log, which exited 0.
5. `sed -n 1,20p <cleanup-check.log>` exited 0.
6. `echo "cleanup done $(date -u +%Y-%m-%dT%H:%M:%SZ) EXIT=0" >> .../cap-probe/attempts.log` exited 0. The appended line is `cleanup done 2026-11-04T00:25:35Z EXIT=0`.

TEST RESULTS: `sbt -batch check` returned EXIT=0. The log has no per-test pass/fail/skip count lines. It shows verifyBuildPolicy OK, scalafmt checks on 4 and 2 sources, and every task ending in `[success]`. Exact test counts were not printed, so I cannot report them.

VALIDATION RESULTS:
- The tests tree matches the expected state: only `?? tests/src/test/scala/.gitkeep`.
- The markTestRun lines from the log match the expected hash and file count (27):
  `[info] markTestRun: inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 files before tests; at build load (2026-11-04T00:25:16Z): inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 files`
  `[info] markTestRun: wrote .claude/.last-test-run (inputs-sha256=6b0de6c3ce9b566bb5758bf297e825ebdea694249bc6adcf88fc8bb9aada91d2 over 27 relevant files)`
- The attempts.log line was appended as my last action.

ASSUMPTIONS: The log's markTestRun "wrote" line is enough evidence for the marker's contents. I did not read the marker myself because the guard blocked that read.

RISKS: I did not check the marker file's contents directly. The guard blocked a combined read-only command because it named .claude/.last-test-run. This is the known text-heuristic false positive, and the orchestrator may want to log it as a finding for factory-engineer. The check output has no explicit test counts.

MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: The Phase 2 human gate: `sbt Test/compile`, `sbt check`, acyclic module graph, and code-reviewer APPROVE.
```
