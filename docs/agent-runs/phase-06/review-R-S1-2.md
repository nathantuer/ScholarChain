# Review R-S1-2 (code-reviewer, 2026-11-21): REQUEST-CHANGES (minor only), re-review of S1R

Summary by the orchestrator.

**Resolved:** the timeout fix, F1(a) to (e), F2, F3, F5, F6, F7, F8, F9, F11, F12 and F13, each with file and line evidence.
- No graph-sized data reaches the driver (every action is commented with its bound).
- The F6 cleanup can delete only this run's freshly created `_work/run=run-<uuid>/` folder: the root is validated, the label is validated, and the run is refused if the folder already exists.
- `stages.json` is published in the run folder and listed in the marker.
- F9 follows CONTRACTS §5.14 (the maximum `MentionAuthorship.authorCount`).

**Remaining:**
- **R2-1 (MINOR):** two older job-1 tests still compute their expectations at run time with `compareUtf8`.
- **R2-2 (MINOR):** `OUTPUT_RECORD_INVALID`, the node and edge invalid counters, `authorMentions.duplicateIds` and an undated count above 0 never fire in a test.
- **R2-3 (MINOR):** the S1R real-data rerun is not recorded, and SPARK.md §9 is stale.
- **R2-4 (NIT):** the listener queue can drop events.
- **R2-5 (NITs):** the F8 call site has no GraphRun-level test; the failure tests do not assert the message; the concurrent same-ID run limit; the inner-join limit of the team-size check; the configuration used for `stages.json` and publication.
- **For domain-engineer (outside this order):** `validateRoot` checks raw path segments, so a percent-encoded `..` passes.

**Orchestrator ruling (O7):**
- R2-1, R2-2, R2-4 and R2-5 become Part 0 of work order S2 (the same agent and module), and review R-S2 rechecks them. This saves one cycle, and none of them changes S1's outputs.
- The orchestrator records the R2-3 evidence (the S1R real-data rerun) in the ledger.
- The `validateRoot` observation joins the deferred domain-engineer items (R-S1 F4, NIT 10).
