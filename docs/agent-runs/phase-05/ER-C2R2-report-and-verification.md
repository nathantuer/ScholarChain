# ER-C2R2: repair of review R-ER-C2-2 (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report (summary)

**Status: COMPLETE** (agent claim).

**Timing:** 11:54:16 to about 12:18. About 11 minutes of editing, with no edits after 30 minutes, no overrun and no stall.

**Files modified,** all under `modules/entity-resolution/`:
- `Resolved.scala`
- `ResolveRun.scala`
- `ResolvedSuite.scala`
- `ResolveRunSuite.scala`
- `ER.md`

### Findings

| Finding | Change | Tests |
|---|---|---|
| MINOR-A | The stale diagnostic is removed inside `write`, before the ATOMIC_MOVE. If the removal fails, the temporary directory is deleted, nothing is published and the run exits 1. The post-publish delete is gone. | "MINOR-A: a failure to remove the stale diagnostic publishes nothing and exits 1"; "MINOR-A: the stale diagnostic is already gone when the run directory is renamed" |
| MINOR-B (O14) | `ReferenceCheck.mentionWorks` maps each mention to its own `sw1:`. An authorship citing another `sw1:`, or a mention with no source work, is rejected. | 2 "authorship F9 (MINOR-B)" tests |
| O14 Q1 | `ResolvedWorks.recordCollisionsOf`; `RECORD_WORK_ID_COLLISION (DP-5 pending)`; `recordWorkCollisions` in the diagnostic. Messages are ordered researcher, then resolved, then record. | 2 "O14 Q1" tests (representatives differ; shared representative) |
| MINOR-C, NIT-C | Tests only. | A link-refused rewrite passes; a link-unchecked decision outside the universe passes; both sides on one side fails |
| NIT-B | Tests only. | A runner work collision; researcher and work collisions together, with a byte-identical rerun |
| NIT-D | The quadratic `produced` scan is removed. The own-`sw1:` resolvedWorkId check now covers it. | The existing test, with its message adjusted |
| NIT-E | `removeTmpDiagnostics` removes this label's temporary files. A failed diagnostic write keeps the collision message. | 2 "NIT-E" tests |
| NIT-A | ER.md §13.1 gives the 7-step stage order. The Scaladoc, the header and §13.4 are updated. | none (docs) |

**Agent assumptions:**
- A shared representative triggers both a RESOLVED_ and a RECORD_ collision.
- A mention missing from `mentionWorks` is an F9 error.
- The temporary-file cleanup is scoped to the run label. `_tmp-run=` directories are out of scope.

**Deviation:** 2 extra `entityResolution/test` runs, after a test compile error and then 2 fixture failures. Both were fixed, and the third run passed 289 of 289.

**Expected effect on real run g:** its diagnostic would now also carry 5 RECORD_WORK_ID_COLLISION entries, for the DOI-identical works (not run; DP-5).

## Orchestrator verification

- **Path check:** `find -newer` the work order found exactly the 5 reported files plus the marker. No gold-set path. No sbt process left.
- **§8.2:** `sbt -batch check > <scratchpad>/orch-er-c2r2-check.log 2>&1`, 12:18:48 to 12:27:24 CST (506 s). **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 289 (was 276) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=9912d44014f3e8a9c621c9adff01ef52ce6a74209f82579bc22e2397e64619bd` over 360 files, equal to the agent's.

## Next

- Re-review R-ER-C2-3 (code-reviewer, read-only).
