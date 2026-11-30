# Fresh-clone `sbt clean check` (Phase 17, F17-2)

The orchestrator ran this check and observed the output itself (docs/agents.md §8.2). The full log is private, outside the repository, at `~/ScholarChain-private/final-check-a51883b.log`. The figures below are copied from it.

## Clone

- **Command:** `git clone <origin URL> ~/sc-final-a51883b`, a fresh clone from the GitHub remote.
- **Tested commit:** `a51883b2acb37ae7a82009784fcd64ba13aee22d`, the HEAD of the clone.
  - It equals `origin/main`, checked with `git ls-remote origin refs/heads/main` on 2026-11-30.
  - It equals the local `main` HEAD.
- **Working tree:** clean before the run (`git status --porcelain`: 0 lines) and clean after it. The test marker is git-ignored.

## Run

- **Command:** `cd ~/sc-final-a51883b && sbt -batch clean check`
- **Start:** 2026-11-30T19:39:44Z (13:39:44 CST). **End:** 2026-11-30T20:22:19Z (14:22:19 CST).
- **sbt total:** `[success] Total time: 2297 s (0:38:17.0)`.
- **Exit status: 0.** `[error]` lines in the log: 0.
- **Build policy:** `verifyBuildPolicy` OK.
- **Format check:** scalafmt checked all modules.
- **Dataset Python tests:** `OK: Ran 387 Python tests (exit 0)`.

### Test totals

| Test run | Total | Failed | Errors | Passed | Skipped | Ignored |
|---|---|---|---|---|---|---|
| 1 | 598 | 0 | 0 | 598 | 0 | 0 |
| 2 | 257 | 0 | 0 | 257 | 0 | 0 |
| 3 | 693 | 0 | 0 | 693 | 0 | 0 |
| 4 | 687 | 0 | 0 | 685 | 2 | 4 |
| 5 | 152 | 0 | 0 | 152 | 0 | 1 |
| 6 | 430 | 0 | 0 | 430 | 0 | 3 |
| 7 | 154 | 0 | 0 | 154 | 0 | 0 |
| 8 | 1,614 | 0 | 0 | 1,614 | 0 | 0 |
| **Sum** | **4,585** | **0** | **0** | **4,583** | **2** | **8** |

This matches full check 4 (`../../phase-14/verification/full-check-4.md`: 4,585 tests, 4,583 passed, 2 skipped, 8 ignored). Tests tagged `RequiresAws` are excluded by default; no AWS was used.

### Test marker

```text
[info] markTestRun: wrote .claude/.last-test-run (inputs-sha256=f7d4cf2131b2584d8391128f945552fa75a003705fe5a6ce14802b7cb0c25b7e over 803 relevant files)
```

This hash equals the main checkout's current marker, which was written by full check 4.

## Repository validation scripts on the same clone (F17-3)

- `bash .claude/hooks/validate-agent-files.sh`: `== Summary: 0 failure(s), 2 note(s)`. The two notes: shellcheck is not installed, and the github MCP server is granted to no agent, as expected.
- `bash .claude/hooks/guard-selftest.sh`: `== guard self-test: 293 passed, 0 failed, 0 skipped`.

## Scope

This check covers commit `a51883b`. The final submission commit adds only documentation and records: Markdown, plus the `phase-14/batches/*.sh` evidence scripts and text files under `docs/agent-runs/**`. None of these is a relevant input under §8.1. The orchestrator's separate `sbt -batch check` of the final working tree is recorded in `final-tree-check.md`.
