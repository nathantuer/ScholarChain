# Work order S3: spark-engineer, jobs 4 and 5 (connected components and path support)

**Authority:** G6-0, DP-6 (Job 5 strategy approved). **Common rules:** `docs/agent-runs/phase-06/spark-common-rules.md` (binding). Depends on S2 (reviewed).

**Budget: 120 minutes, hard.**

## Part 0: carry-over from review R-S2 (do first)

Read `docs/agent-runs/phase-06/review-R-S2.md`.
- **F1:** a researcher with no identity status (an authorship whose researcher is missing from the canonical researchers) becomes a counted violation (`RESEARCHER_STATUS_MISSING`), not an `IllegalStateException`. Add a test that makes it fire.
- **F2:** a resolved work with no work-info row is counted separately (`WORK_INFO_MISSING`), not treated as undated. Add a test.
- **F3:** document in SPARK.md that C and W come from the validated `CoauthorEdge` rows and why they equal the `COAUTHORED_WITH` graph edges, or switch to the graph-edge rows.
- **F4 (orchestrator ruling O8):** the `intermediate/max-team-works` table is a permanent part of the published run, because `maxTeamWorksRef` points at it. Rename it to `reports/max-team-works/` or keep the path, but document it as permanent. Document that loaders and the Neptune CSV export (S5) exclude the edge types `coauthor-edge` and `coauthor-candidates`.
- **F5:** a test that the production `supportingWorksRef` equals the published candidates folder for a truncated edge (the end-to-end fixture with more than 20 joint works for one pair).
- **F6:** complete SPARK.md §8b per README :2251-2264: schema versions, broadcast, checkpoints, driver memory.
- **F7:** a test where a real rejected record from `CollaborationStage` raises `coauthorship.violations.rejectedByValidator` and fails the run.

## Job 4: connected components (README :1291-1294)

- **Method:** distributed iterative smallest-label propagation over the window's `COAUTHORED_WITH` edges, in both directions.
  - Every researcher node of the window starts with its own ID. A researcher with works in the window but no edge is a singleton component.
  - Each iteration: join the labels to the adjacency list; take the minimum label per vertex; stop when no label changes.
  - Repartition by vertex; checkpoint every k iterations (configured); cap the iterations at a documented maximum, and fail the run if it is reached without convergence.
  - The large-star/small-star variant is allowed if SPARK.md justifies it.
- **Output:**
  - `ComponentMembership`: `componentId` = the smallest member ID; size; `isLargest` (ties broken by the smallest `componentId`);
  - `ComponentSummary` per window: researchers, components, largest size and fraction, singletons.
- **Tests:**
  - 2 triangles plus 1 isolated researcher: 3 components, sizes 3, 3, 1; largest fraction 3/7, ties broken by ID; singletons 1;
  - a path graph of length 6, which needs several iterations;
  - convergence and determinism with 2 and 8 partitions.

## Job 5: connectivity and path support (README :1296-1300)

Implement exactly the approved design.

- **Benchmark pairs:** a versioned file (sha256 recorded in the manifest). If none is given, a deterministic default:
  - the top 5 researchers by W_r of the headline window inside its largest component, all pairs;
  - 3 pairs across different components;
  - 1 self-pair;
  - 1 unknown researcher ID.
  - At most `max-sources` (50) distinct sources.
- **Component check first:** different components give `NO_PATH_DIFFERENT_COMPONENT` without a search; a self-pair gives `SAME_RESEARCHER` (0 hops); a researcher who is not a node gives `UNKNOWN_RESEARCHER`.
- **Multi-source breadth-first search:**
  - visited state (source, vertex, hops, parent, shortestPathCount);
  - each hop: the frontier joined to the adjacency list, minus vertices already visited from that source, grouped by (source, vertex);
  - parent = the smallest researcher ID; `shortestPathCount` = the sum over parents at hop h, capped at 10^6;
  - stop per source when all its targets are reached, at `max-hops` (default 6), or when the frontier is empty;
  - adjacency cached and partitioned by vertex; visited partitioned by vertex; checkpoint every 3 hops;
  - the driver sees only frontier counts.
- **Path rebuild:** join the parent pointers back from target to source (at most H joins over at most pairs × H rows). Attach each hop's `COAUTHORED_WITH` `ge1:` edge ID (only `ge1:`, R-C1C2 F6).
- **Output:** core `PathEvidence` (`pe1:` per the reviewed formula, which includes `maxHops`), status `FOUND` or `NOT_FOUND_WITHIN_H` for searched pairs.
- **Path length estimate:**
  - for each component of the window with at least `min-component-size` (configured, default 10) members, at most k sampled sources (default 16): the k smallest sha256(seed + researcherId), with a fixed seed;
  - the same search with a high hop cap (configured, default 50; truncation recorded);
  - the hop histogram by `groupBy`;
  - average path length = Σ h·n_h / Σ n_h over reached non-self pairs; effective diameter = the smallest h whose cumulative share is ≥ 0.9;
  - core `PathLengthEstimate`, labelled an estimate in SPARK.md, with the parameters stored.
- **Invariants:** consecutive researchers on a path are joined by an edge of that window; hops = |researcherIds| − 1 ≤ H; both ends in one component; count ≥ 1; distance symmetry on a sample (s→t equals t→s).
- **Tests:**
  - path a–b–c–d–e: 4 hops, unique path, count 1;
  - diamond a–b–d, a–c–d: 2 hops through b, count 2;
  - two components: no search;
  - a 5-hop path with H = 3: `NOT_FOUND_WITHIN_H`;
  - self-pair and unknown ID;
  - an edge present only in `w2016-2020`, so the path differs between windows;
  - random 30-node graphs with a fixed seed: every searched distance equals a simple single-machine breadth-first search written inside the test (allowed only as a test oracle on fixtures);
  - the estimate on a path graph with k = all nodes equals the exact average;
  - identical outputs with 2 and 8 partitions.

## Report

The common report.
