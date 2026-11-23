# Review R-S2 (code-reviewer, 2026-11-21): REQUEST-CHANGES (minor only)

Summary by the orchestrator.

**Verified:**
- (1) Job 2:
  - mapping through authorships to resolved works;
  - year only from `ResolvedWorkYear` through job 1;
  - self-pairs dropped and counted;
  - core `PairConsolidation` candidate, merge and toEdge, with 20 listed works and a pointer;
  - all windows in one pass;
  - `ge1:` with `ce1:` evidence and both core validators;
  - the production pointer rendered by the same function as the folder.
- (2) Job 3 exactly per D6-2; T and W separate.
- (3) D6-3: slots, links, `ambiguousWorkCount`; nothing merged or dropped.
- (4) The positional diagnostic is counted, never a failure.
- (5) No graph-sized data reaches the driver.
- (6) **Every known-graph expectation recomputed by hand and correct**: A, B and D per window, the pair counters, truncation.
- (7) Part 0 (R2-1 to R2-5) resolved.
- (8) The intermediate tables are acceptable under the work order.
- (9) SPARK.md mostly complete.

**Findings:**
1. **MINOR:** a missing identity status throws `IllegalStateException` (`CollaborationMetricsJob.scala:321-323`), untested, where job 1 counts the same problem.
2. **MINOR:** a missing work-info row is silently treated as undated.
3. **NIT:** C and W come from `CoauthorEdge` rows, while D6-2 names the `COAUTHORED_WITH` edges.
4. **NIT:** `maxTeamWorksRef` points into `run=…/intermediate/`; the new edge types `coauthor-edge` and `coauthor-candidates` must be excluded by loaders.
5. **NIT:** no test ties the production pointer to the written folder.
6. **NIT:** SPARK.md §8b is thinner than README :2251-2264 asks.
7. **NIT:** the stage's rejection counter is reached only through the test hook.

**Orchestrator rulings:**
- **O8:** the max-team-works table is permanent, and loaders exclude the internal edge types.
- **O9:** findings 1 to 7 become Part 0 of S3 (same agent and module, no change to outputs on real data). R-S3 rechecks them.
