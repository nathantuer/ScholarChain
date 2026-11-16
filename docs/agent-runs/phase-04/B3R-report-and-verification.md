# B3R (hadoop-engineer): finish B3 after the interrupted overnight run (2026-11-11)

**Agent status:** COMPLETE. 01:26:25 to about 01:41 EST (about 15 min of 90). Work order: `work-order-B3R-hadoop-engineer.md`.

## Agent's item table (B3 items 1-8)

| Item | Status | Tests |
|---|---|---|
| 1 Scanner hang guard (R2-NIT-5) | Done, option (a) bounded design: `ProgressGuard` throws `ScannerStalledException` after more than `DblpRecordScanner.MaxStalls` (8) zero-progress loop passes; no thread, `Future` or process. Code from the stopped overnight run, checked and documented. | `DblpRecordScannerSuite`: "R2-NIT-5: the hard progress bound stops a deliberately spinning loop on the test thread", "R2-NIT-5: correct scans stay within the bound, also when next() is called after the end", and the three "MAJOR-1: …" tests |
| 2 Attribute input by driver input list (R2-NIT-3) | Done (`JobKeys.AttributeInputs`; overnight code) | `RunLayoutSuite` "R2-NIT-3: an output root whose path contains source-work-attributes gives correct output" |
| 3 Snapshot conflict (human decision 4) | Done (new) | `SnapshotConflictSuite` "snapshot conflict (human decision 4): every copy of K is rejected with provenance; U is unchanged; counters balance" (input 4 = accepted 2 + rejected 2 + duplicate 0) |
| 4 Reject provenance, internal pipeline stages 2 and 3 (R2-NIT-4) | Done (overnight code) | `RunLayoutSuite` "R2-NIT-4: rejects of jobs 2 and 3 carry the real input URI, line offset, source, snapshot" |
| 5 `reject-v1` version note | Done (HADOOP.md) | docs only |
| 6 Diagnostics tables, "provisionally accepted 2026-11-08" | Done; one documented gap: `INVALID_ATTRIBUTE` not tested separately for `url[0]`, `journal`, `booktitle`, `crossref`, `publtype` (shared code path) | `SnapshotConflictSuite` "field-diagnostic-v1: every code end to end, with provenance and counters" |
| 7 Docs NITs 1, 2, 6 | Done (`key=` locator removed from docs; `K`/`Values.located`; locators are byte offsets in the decompressed input) | R2-NIT-4 test checks the offset on gzip input |
| 8 Retention, Option A | Done: HADOOP.md wording and a `HadoopPipeline.scala` comment corrected; no delete call in `src/main`; the only rename is the approved `promote` | `RunLayoutSuite` "retention (item 8): a finished run leaves promoted parts, _SUCCESS, and the documented _work" |

Naming note: "jobs 2 and 3" in B3 items 2 and 4 are the pipeline's internal stages (`mention-teams`, `mention-pairs`, which implement README job 6), not README jobs 2 and 3 (Package C).

## Guard block (reported by the agent, verbatim)

```
BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4)
Route: run the repository test command (sbt check) instead
This is executable policy (CLAUDE.md, docs/agents.md). Do not retry with a rephrased command; report BLOCKED-ON with this message instead.
```

On a read-only `grep`/`sed`/`ps` over its scratchpad log (likely the B2 compound or B10 dot-glob over-block class; the exact text was not reported). Afterwards the agent ran a narrower single `grep -n "finished:"` on the same log, which passed. **For the human's judgement:** the agent itself flags this as possibly a rephrased retry, which the guard message forbids. Its `ps` leftover-process check never ran; the orchestrator ran `pgrep -fl "sbt|java"` afterwards: no process.

## Orchestrator verification (§8.2)

- No sbt or java process left running after the agent ended (checked).
- Scope: only `modules/hadoop/**` changed (14 tracked files +1694/-371 cumulative over B2, overnight B3 and B3R; untracked suites `RejectProvenanceSuite`, `RunLayoutSuite`, `SnapshotConflictSuite`). The `modules/core` file set is unchanged from the start of the session.
- `sbt -batch check > scratchpad/orch-check-b3r.log 2>&1`: **exit 0** (observed). core 328, tests 16, hadoop 51, Python 275, all passed.
- `markTestRun: wrote .claude/.last-test-run (inputs-sha256=429f1b6f1ee6567d547c1ec2c0b2bb1c7e663daba5343b8d91831b87652c7327 over 242 relevant files)`, equal to the agent's hash.
- Earlier in the session, a Stop-hook `sbt check` collided with the agent's own runs (concurrency signature twice, then a late timeout). No failure record was written; the hook behaved as F6 specifies.
