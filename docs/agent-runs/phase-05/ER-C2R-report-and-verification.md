# ER-C2R: repair of review R-ER-C2 (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report (summary)

**Status: BLOCKED-ON orchestrator §8.2.** The agent did not observe its own final check, so it did not claim COMPLETE. All 7 items are implemented and tested.

**Timing:** started 03:49:05, edits finished about 04:02, final check started 04:02:02. That is about 13 minutes of editing, with no budget overrun.

**Stall:** the harness moved the final check to the background, and the agent stalled (600 s watchdog). I read `er-c2r-check.log` (exit 0, hash `3ddd4d33…4a68a`), confirmed no sbt process was left, and resumed the agent for its report only.

### Files modified

All under `modules/entity-resolution/`:
- `Resolved.scala`
- `ResolveRun.scala`
- `ResolvedSuite.scala`
- `ResolveRunSuite.scala`
- `ER.md`

No files were created.

### Findings

| Finding | Change | Tests |
|---|---|---|
| MAJOR-1 / O13 P4 | `ReferenceCheck.decisionErrors` runs on both `match-decisions` and `resolved-decisions` in `resolveClusters`, before anything is written. A cited `md1:` must exist in the run, and its two sides must map crosswise onto the works (and work-cluster members) of the decision's two sides. | 4 "decision F9 (MAJOR-1)" tests, each passing and failing, at both the check and stage level |
| MINOR-1 / O13 P4 | Authorship F9: the `matchDecisionId` must be ACCEPTED and must have the mention itself as a side. Exactly one `sw1:` must be cited and produced in the run, and `workId` must equal that `sw1:`'s resolvedWorkId. Every cited `md1:` must have the mention as a side. | 6 "authorship F9 (MINOR-1)" tests |
| MAJOR-3 / O13 P3 | `ResolvedWorks.collisionsOf`; `RESOLVED_WORK_ID_COLLISION (DP-5 pending)`; `workCollisions` in the diagnostic. Researcher and work collisions are checked together. | "a resolvedWorkId issued to two work clusters fails …" |
| MAJOR-2 | Tests only. | Three runner tests: exit 1 with no run directory or temporary directory left and the same bytes on a rerun; the `r1:orcid` collision; the decisions-between-clusters branch |
| MINOR-2 | The diagnostic is now written atomically (temporary file, then ATOMIC_MOVE), mode 644. It now carries runId, hadoopRunId, policyVersion, policyDigest and codeVersion, with null for uncomputed values. A later successful run removes the stale diagnostic (ER.md §13.4). | Field and mode assertions; "a later successful run … removes the stale diagnostic" |
| MINOR-4 | Tests only. | Merged clusters (representative work ID and a cluster-stage rewrite); a 3-member linking decision; authorship validation in the "every output" test; an end-to-end runner test with merged clusters, byte-deterministic |
| MINOR-3, NIT-1..5 | ER.md §13.5 is now a DP-4 proposal. The ResolveRun header is updated. `ResolvedWorks.errors` checks are added. A duplicate authorship now fails. upstreamSnapshots are sorted. `drop(0)` is removed. | NIT-2, NIT-3 and NIT-4 tests |

**Invariants the agent reports as unchanged:**
- the `sr1:`/`r1:` formulas;
- `Pipeline.decideAll`;
- `Clusters.run`;
- cluster membership;
- core contracts;
- dependencies.

**Agent assumptions:**
- the crosswise side mapping, which is stricter than "either side";
- works-build errors now take precedence over a researcher collision;
- deleting the stale diagnostic after publishing: if that delete fails, the run exits 1 even though its output exists.

**Agent deviations:**
- One extra sbt invocation, `timeout 590 sbt …`, which produced no output and probably did not run, because `timeout` is absent on macOS.
- The diagnostic mode changed to 644 after the agent saw 600 on the real run.

### Optional real run g (diagnostic only, as authorized)

- **Output:** `<scratchpad>/p5-er-run-g`. **Exit 1:** 1 researcher collision (known, DP-5) plus **5 resolvedWorkId collisions over 10 work clusters**. No run directory was written.
- **Read by the orchestrator:** each work collision is a 2-member cluster (1 `md1:`) and a singleton with the **identical `w1:doi:` record work ID**, and no decision exists between them:
  - 10.1145/217306.217316
  - 10.1145/2633948.2633953
  - 10.1145/3489517.3530469
  - 10.1145/3489517.3530477
  - 10.1145/77726.255133
- The diagnostic carries runId, hadoopRunId, `er-v1`, the policy digest `47477ab6…0320` and `codeVersion` `scholarchain-entity-resolution/er-c2`.
- This file is mode 600 because it was written at 03:59, before the 644 change.
- **Observation for DP-5:** these are DOI-identical source works the candidate stage never paired. This is the same blocking-gap pattern as the ORCID collision. Merging them is the natural reading, but the decision is the human's.

## Orchestrator verification

- **Path check:** `find -newer` the work order, excluding target, git, `.bsp` and agent-runs. It found exactly the 5 reported files plus the marker. No gold-set path. No sbt process left.
- **§8.2:** `sbt -batch check > <scratchpad>/orch-er-c2r-check.log 2>&1`, started 04:49:49 CST, finished 11:48:47 CST. **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 276 (was 255) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=3ddd4d331b6917251e1cd471abc309b6e40f627edfb0c2c56903648000c4a68a` over 360 files. This equals the hash at build load and the agent's check.
- **Wall-clock anomaly:** sbt reports a total time of 25,127 s (about 7 hours), against about 600 s normally. The Python tests took 202 s, as usual. The likeliest cause is host sleep during the run, but that is **not verified**. The result itself is unaffected: exit 0 and the hash match.

## Next

- Re-review R-ER-C2-2 (code-reviewer, read-only). The marker is current.
- **Real runs** stay blocked on DP-5, which now covers both the researcher collision and the 5 work-ID collisions.
