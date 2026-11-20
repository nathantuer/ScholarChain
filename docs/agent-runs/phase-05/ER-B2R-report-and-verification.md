# ER-B2R: repair of R-ER-B2 (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report

**Status:** BLOCKED-ON orchestrator, only because the agent did not see its own check result: its session stalled after the check and was resumed for its report only. All 7 items are done. Editing ran about 9 minutes (00:54 to 01:03).

**Files modified:**
- `ResolveRun.scala`
- `input/CuratedIndex.scala`
- `ResolveRunSuite.scala`
- `ER.md`

**Items:**
- **MAJOR-1:** `CuratedIndex.ReadRecordTypes` is the single list of record types, shared by the loader and the runner. The manifest lists 21 input directories across 10 record types (HP5 has no person-records), 4 ds1 snapshots, and matching upstreamSnapshots.
- **MINOR-1:** `startedAt` is the real start time, from an injected clock.
- **MINOR-2:** I/O failures give exit 1 with an `error:` message; tested with a truncated gzip part and an invalid input line.
- **MINOR-3:** an incomplete selected-run directory fails the run. summary.json now reports blank lines, duplicates, differing duplicates and skipped directories.
- **MINOR-4:** the run directory has mode 755.
- **MINOR-5:** the missing-candidates test checks its message; cleanup is tested through a `beforeMove` hook; the "no temp" check now lists directory entries.
- **NIT-1..7:** done. P4, P5 and P7–P10 are recorded in ER.md §11.4.

**Permission denial:** the auto-mode permission classifier denied the agent's `sbt -batch "entityResolution/Test/compile"` ("Destructive or Unwanted Actions"). The agent did not retry it. This is reported to the human.

**Agent-noted risks:**
- the public `beforeMove` test hook;
- a cast in `ReadRecordTypes`;
- the NIT-1 test checks source text only;
- on a filesystem without POSIX permissions, every run would exit 1 after writing;
- the time-of-check gap is only documented;
- summary.json and conflict-groups.json changed shape (DP-4 is pending).

## Orchestrator verification

- **Path check:** 4 files, all under `modules/entity-resolution/`, plus the marker. No gold-set path; no sbt process before the check.
- **Real runs C and D, checked by the orchestrator:**
  - The part-file sha256 is `163912044e0aeb5c569e301de913fe59181f56397939b357ebe38d28d6ffd5c3` for both. It equals runs A and B, so the decisions are unchanged.
  - summary, coverage and conflict-groups are identical across C and D. run-manifest.json differs, as documented (startedAt and the output root).
  - The run directory is `drwxr-xr-x`.
- **§8.2:** `sbt -batch check > <scratchpad>/orch-er-b2r-check.log 2>&1`, 01:21:15 to 01:31:37 CST, **exit 0**, 608 s.

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | hadoop | 257 | 0 |
  | entity-resolution | 197 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=ccf38147637f5e490db6e5f1c2f3936a386a485d10b128c6321e6efb91d5530f` over 354 files, equal to the agent's.

## Next

Re-review R-ER-B2-2 (code-reviewer).
