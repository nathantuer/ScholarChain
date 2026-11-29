# Phase 13 §8.2 orchestrator full check

- Command: `sbt -batch check` (orchestrator, repository root), output to the session scratchpad log.
- HEAD `0ce68df853d2dca473e388be6380494a6d233fb5` plus the uncommitted Phase 13 working tree.
- Start 2026-11-28T19:43:02-0600; end 2026-11-28T20:21:19-0600; `Total time: 2283 s`.
- **Exit status: 0.**
- `markTestRun: wrote .claude/.last-test-run (inputs-sha256=d00504ac77c3db806eac3bb34ee696f3188aed9755e8bbf7f272de5d60416ea2 over 795 relevant files)`;
  the same hash at build load and before tests (no inputs changed during the run).
- Per-module totals (all Failed 0, Errors 0): 669 (4 ignored), 693, 430 (3 ignored), 152
  (1 ignored), 598, 257, 152, tests 1549. Python dataset tests: `Ran 387 tests`.
- Concurrent stop-hook `sbt check` attempts during the run timed out on their own budget; they did not
  affect this run (unchanged hash, exit 0).
- Preconditions: the four new scripts were made executable by the human and verified `-rwxr-xr-x`;
  no editing agent ran during the check (code-reviewer R-P13-2, read-only, ran in parallel).
