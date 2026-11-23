# Work order S4: spark-engineer, jobs 6, 7 and 8 (communities, bridges, k-core) and the final ResearcherMetrics

**Authority:** G6-0, DP-6. **Common rules:** `docs/agent-runs/phase-06/spark-common-rules.md` (binding). Depends on S3 (reviewed).

**Budget: 120 minutes, hard.**

## Part 0: carry-over from review R-S3 (do first)

Read `docs/agent-runs/phase-06/review-R-S3.md`.
- **F1 (MAJOR):** `PathsJob.search` must unpersist the previous hop's `visited`, `next` and `frontier` once the next hop's frames are materialized, as `ComponentsJob.propagate` does. Also unpersist `links` after the component loop. Add a test that the number of persisted RDDs (`spark.sparkContext.getPersistentRDDs.size`) is bounded after a 10-hop search, for example no more than a small constant above the starting count.
- **F2:** make each counter fire with literal expectations: `PATH_HOP_WITHOUT_EDGE`, `PATH_DISTANCE_ASYMMETRIC` (through the record builder), analytics `OUTPUT_RECORD_INVALID`, analytics `rejectedByValidator` (an analytics rejection fails the run), `pathLength.hopsRun`, and `paths.symmetryChecked` as a literal.
- **F3:** use a `Set` instead of `Vector.contains` in `benchmark`, and group `edgeOf` by window once.
- **F4:** complete SPARK.md §8d per README :2251-2264, including the estimate's window-function shuffle and its skew on a giant component.
- **F5 (orchestrator ruling O10):** the default benchmark is chosen **per window**, so each window gets informative pairs:
  - for each window: the top 5 researchers by W_r of that window, inside that window's largest component, all pairs;
  - 3 cross-component pairs per window;
  - 1 self-pair;
  - 1 unknown ID, as now.
  - Still at most `max-sources` (50) distinct sources in all.
  - Document it in §8d.1, including that UNKNOWN_RESEARCHER covers both "not a researcher" and "not active in this window".
- **F6 (NIT):** cap the provenance list of incident edges on a membership row (for example the first 20 by byte order, plus a count), or document the size.
- **F7 (NIT):** the component summary counts only validated rows, or the test asserts the documented behaviour.
- **F8 (NIT):** validate the benchmark file before any Spark work starts.

## Job 6: communities (README :1302-1304)

- **Method:** weighted synchronous label propagation over `COAUTHORED_WITH` (weight = `jointPublicationCount`), per window.
  - Each vertex starts with its own ID.
  - Each iteration: the new label = the label with the largest total neighbour weight; ties go to the smallest label.
  - Repartition by vertex; checkpoint every k iterations; a fixed maximum number of iterations (configured, default 20).
  - Converged when no label changes. If the maximum is reached, record `converged` = false; that is not a failure (synchronous propagation can oscillate).
  - A singleton keeps its own label.
- **Output:**
  - `CommunityMembership` (`communityId` = final label, size, algorithm `lpa-weighted-sync-v1`, iterations, converged);
  - `CrossCommunityEdge` (edges whose ends are in different communities, aggregated per community pair and window; no edge ID, keyed by window, communityA, communityB and policyVersion, R-C1C2 F1).
- **Limits, documented in SPARK.md:** results depend on the method and its parameters; they are not comparable across windows by ID (job 9 uses overlap); oscillation.
- **Tests:**
  - two 4-cliques joined by one edge: 2 communities, 1 cross-community edge;
  - a weighted tie-break case;
  - an oscillating bipartite case (2 nodes, or K2,2) with `converged` false recorded;
  - identical outputs with 2 and 8 partitions.

## Job 7: bridges (README :1306-1309)

- **Measures:** `CROSS_COMMUNITY_DEGREE`, `COMMUNITIES_CONNECTED` and `PARTICIPATION_COEFFICIENT`, exactly as defined in `CONTRACTS.md`.
  - Core `BridgeMetric` rows, with parameters (the community algorithm and its iterations) and `definitionRef`.
- **"Communities directly connected by each selected researcher"** = `COMMUNITIES_CONNECTED`. Report it for the top researchers in the report.
- **Limits stated in SPARK.md** (gate :1345): these depend on the community partition; they are not betweenness; there is no approximation (they are exact given the partition).
- **Tests:** the two-clique bridge researcher has cross-community degree 1, communities connected 1, and a participation coefficient computed by hand (for example 1 − ((3/4)² + (1/4)²) = 0.375); a researcher with all neighbours in its own community gives 0.

## Job 8: k-core (README :1311-1313)

- **Method:** distributed coreness by iterated neighbour h-index (Montresor et al.).
  - Start from each vertex's degree (unweighted).
  - Each iteration: the new value = min(current, h-index of the neighbours' current values).
  - Stop when nothing changes. Checkpoint; cap the iterations.
- **Output:** core `Coreness` (algorithm `kcore-hindex-v1`).
- **Tests (hand-checkable):**
  - a 4-clique with a pendant chain: clique members 3, chain members 1;
  - a triangle plus a pendant: 2, 2, 2, 1;
  - a star: centre 1, leaves 1;
  - isolated: 0;
  - a random 40-node graph with a fixed seed against a single-machine peeling written inside the test (oracle only).

## Final ResearcherMetrics v2

Assemble per researcher and window from jobs 3, 4, 6, 7 and 8:
- `componentId`, `communityId`, `coreness`;
- `bridgeScore` = the participation coefficient, with `bridgeMeasure` = `PARTICIPATION_COEFFICIENT` (document the choice; all three measures stay in `BridgeMetric`).

Validate with the core v2 validator and write the table.

## Report

The common report.
