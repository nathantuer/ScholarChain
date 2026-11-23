# Review R-S3 (code-reviewer, 2026-11-21): REQUEST-CHANGES (1 MAJOR, 4 MINOR, 3 NIT)

Summary by the orchestrator.

**Verified:**
- (1) R-S2 F1 to F7 resolved.
- (2) Job 4 is correct and distributed:
  - smallest-label propagation over both edge directions, singletons included;
  - the iteration cap fails the run with cleanup;
  - `componentId` is the smallest member, with the `isLargest` tie-break;
  - the plan-growth fix is sound;
  - the test values were checked by hand (fraction 3/7, 7 iterations on the 6-edge path).
- (3) Job 5 is correct:
  - the status order (UNKNOWN, then SAME, then different components);
  - BFS with the anti-join on visited, smallest-parent tie-break, exact shortest-path counts capped at 10^6, per-source early stop, the hop cap;
  - path rebuild through at most H joins;
  - `ge1:` edge IDs only; `pe1:` from core with `maxHops`;
  - the estimate (deterministic sample, histogram, average, ≥ 90% effective diameter), checked by hand.
- (4) **Critical driver audit: PASS.** Every action is bounded by windows, pairs and H, never by graph size.
- (5) Tests use literal values; the BFS oracle exists only in tests.

**Findings:**
1. **MAJOR:** `PathsJob.search` never unpersists the cached hop frames, so the cache grows about as H × |visited|. This risks memory at scale.
2. **MINOR:** some counters never fire in a test: `PATH_HOP_WITHOUT_EDGE`, `PATH_DISTANCE_ASYMMETRIC` through its record builder, analytics `OUTPUT_RECORD_INVALID` and `rejectedByValidator`, `pathLength.hopsRun`, and `symmetryChecked` as a literal.
3. **MINOR:** two quadratic driver loops on bounded data in `benchmark`.
4. **MINOR:** SPARK.md §8d is missing items from README :2251-2264.
5. **MINOR (decision):** the default benchmark comes only from the headline window, so three windows get only UNKNOWN_RESEARCHER.
6. to 8. **NITs:** unbounded provenance on hub rows; the summary counts rows that failed validation; the benchmark file is validated late.

**Orchestrator rulings:**
- **O10:** finding 5, option (a): a **per-window default benchmark** (top 5 by W_r in each window's largest component). This interprets the approved Job 5 strategy, whose window was not specified, changes no contract, and can be reversed by the human.
- **O11:** findings 1 to 8 become Part 0 of S4 (same agent and module). R-S4 must confirm the MAJOR is resolved before S5.
