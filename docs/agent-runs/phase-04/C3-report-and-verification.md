# C3 (hadoop-engineer): R4 corrections to README job 2: FAILED, budget overrun (2026-11-11)

**Agent status:** FAILED. Started 04:31:40 EST, 120-minute hard budget (end 06:31). The agent's next `date` read 07:08:06, about 157 min in, and it stopped then. Work order: `work-order-C3-hadoop-engineer.md`.

## Overrun (§8.3 rule 3; recorded for the human)

- Between 04:34 and 07:08 the agent made file edits only. Each edit triggers the PostToolUse formatter (`sbt scalafmtOnly`). The agent attributes the lost time to those hook runs; one hook message was stamped 06:13:17. Unproven.
- **The orchestrator's budget timer did not fire.** It was a background `sleep 7200` started at about 04:32, and it was still running at 07:14. On macOS, `sleep` does not count time spent in system sleep, so **the machine probably slept** for about 40+ minutes. That would also explain the agent's gap. Like the G1-D precedent (2026-11-08, "EC.LidOpen"), this is unverified. My `pmset -g log` read was blocked by the guard (see below) and not retried.
- The orchestrator's lesson: a `sleep`-based timer is not a wall-clock deadline across system sleep. Use a timer that checks `date` against an absolute deadline, or `caffeinate`, for future budgets.
- Timer stopped with TaskStop at about 07:15.

## State left (partial, unverified, preserved)

Three files modified, all untracked since `b58a0e9`. Last mtimes: `CrossrefNormalizer.scala` 07:05:04, `OpenAlexNormalizer.scala` 07:02:23, `SourceRecords.scala` 07:07:43. No other file under `modules`, `datasets`, `project`, `tests` or `build.sbt` changed since R4. No sbt or java process left running (orchestrator `pgrep`).

| Item | State |
|---|---|
| 1 MAJOR-3 excerpts | Partial: code written (`JsonExcerpt.strip` at any depth; `cut` for unparsable lines); no tests; not compiled |
| 2 MAJOR-2 tests | Not done |
| 3 MAJOR-1 identifier loss | Partial: OpenAlex and Crossref read the extra fields; invalid values go to `UnsupportedIdentifier`; valid values become one diagnostic per record and field pattern (`RELATED_WORK_ID_NOT_PRESERVED`, `SUPPORTED_ID_NOT_PRESERVED`). Counters not wired; no HADOOP.md update; no tests |
| 4 MINOR-3 | Not done |
| 5 NIT-1 | Not done |
| 5 NIT-2 | Partial: `UNEXPECTED_SHAPE` code; no tests |
| 5 NIT-4 | Done in code, untested |
| 5 NIT-6 | Not done |

**Tests are not current.**
- `sbt check` is expected to fail: compilation is unverified, and existing tests expect the old relation diagnostic field path.
- The last green state is C2 (`d5d048e4…19d8aa`), which no longer matches the tree.
- No guard blocks for the agent.

## Orchestrator guard block (07:15, verbatim)

My combined `pkill` / `pmset -g log | grep -E "…(Sleep|Wake|DarkWake)…"` command, whose regex contained `.*`:

```
BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4)
```

This is likely the B10 over-block. Not retried in any form; the timer was stopped with TaskStop instead.

## Options for the human (agent's, with the orchestrator's view)

- **(a) Finish C3 from this partial state:** a fresh hadoop-engineer context, the same items, a new budget, and a timer that survives sleep. **Recommended:** the partial code follows the R4 remedy and needs no contract change.
- **(b) Revert the three files to their C2 content with the Edit tool** (no `git restore`), then redo C3. This loses the partial work. There is no saved copy of the C2 versions: the files are untracked, so git has no baseline for them.
