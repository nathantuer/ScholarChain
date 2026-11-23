# Work order S5: spark-engineer, jobs 9, 10 and 11, the real-data local run, and the report

**Authority:** G6-0, DP-6. **Common rules:** `docs/agent-runs/phase-06/spark-common-rules.md` (binding). Depends on S4 (reviewed).

**Budget: 150 minutes, hard.**

## Part 0: carry-over from review R-S4-2 (do first)

Read `docs/agent-runs/phase-06/review-R-S4-2.md`.
- **F1:** a test for the failure path "community split: connected components did not converge" (`splitMaxIterations = 1` on a graph whose split needs 2 or more iterations). Assert the message prefix, the released frames, and a GraphRun-level exit 1 with nothing published.
- **F2:** assert `communities.splitIterations` as literals (the two-clique fixture, and the capped star).
- **F3:** fix the hand-check comment at `CommunitiesSuite.scala:193-194`.
- **F4:** a release test for `ComponentsOutput.release`, or narrow the SPARK.md sentence.
- **F5:** write the plan reports before `analytics.release()`, or state that the plans show the uncached form.
- **Important for jobs 9 and 10 (reviewer's S5 note):** do not rely on job 4 or 6 frames staying cached after `release()`. Build jobs 9 and 10 inside the analytics block, with their tables in `allTables` before the release, or read the staged Parquet of the components and communities tables.
- **Core change landing before S5 (C1C2R3):** the `CommunityMembership` validator may now require `communityId <= researcherId` (byte-wise), and `validateRoot` rejects `%` in paths. Both should already hold for S4R output; confirm.

## Job 9: temporal analysis (README :1315-1318)

- Compare only consecutive comparison windows (`w<min>-2015` → `w2016-2020` → `w2021-<max>`), which share one inclusion rule.
- **Per researcher present in either window,** core `TemporalChange` rows for:
  - C_r;
  - average team size (A_r) and M_r;
  - component size;
  - community membership: Jaccard overlap between the researcher's community in window 1 and in window 2, over member sets, plus "community size change";
  - bridge (the participation coefficient and communities connected).
- Every row carries a `comparabilityNote`: unequal window lengths, so per-year rates are given; sample coverage by year; community IDs not comparable by ID.
- Absent in one window: `fromValue` or `toValue` is empty.
- **Tests:**
  - a researcher whose community splits between windows: the Jaccard value is computed by hand;
  - a researcher absent in window 1;
  - the window-boundary works.

## Job 10: semantic-context preparation (README :1320-1322)

- **Deterministic templates** (`templateVersion` `p6-summary-v1`) for:
  - each researcher in the headline window (metrics, top coauthors by weight, community, component, bridge values, coreness, representative works by title, topics where present, `identityStatus`, `ambiguousCoauthorLinks`);
  - each community above a minimum size;
  - each `FOUND` benchmark path (hop by hop, with joint publication counts and years);
  - selected works (the M_r works of the top researchers) and topics present.
- **Every number comes from a computed table,** and every summary lists its `evidenceIds` (the `ce1:`, `ge1:`, `au1:` and work IDs used). No LLM.
- `ss1:` IDs per the reviewed formula (it includes the sorted evidence IDs). `text` always holds the full summary. For text over 2,000 characters, also write a copy to a text file and set `textRef`, so Phase 7 and 8 can keep long text out of S3 Vectors metadata (README :2326; R-C1C2 F3).
- **Tests:**
  - a fixture researcher's summary text exactly as expected;
  - every number in it appears in the source tables (a parse-back check);
  - the IDs are stable across two runs.

## Job 11: export (README :1324-1326)

- **Partitioned Parquet** under core `GraphLayout` for every table: nodes, edges, metrics (researcher collaboration v2, components, component summary, communities, cross-community edges, bridges, kcore, path length, temporal), path evidence, semantic summaries, integrity violations.
  - Explicit partition columns as the layout requires; `coalesce` only with a stated reason.
- **Neptune Gremlin CSV** per `CONTRACTS.md`: vertex files for Researcher, Work, Topic, Venue, Institution; edge files for `AUTHORED`, `COAUTHORED_WITH` (all windows: each window is a separate edge with its own `ge1:`; document this), `HAS_TOPIC`, `PUBLISHED_IN`, `AFFILIATED_WITH`.
- **Load manifests** (core `LoadManifest`) for:
  - `NEPTUNE` (the CSV files);
  - `DYNAMODB` (researcher metrics per window: proposed key `researcherId` plus `windowLabel`, documented for Phase 7);
  - `S3_VECTORS` (semantic summaries: ID, text or text pointer, metadata keys);
  - `S3` (every Parquet table).
  - Each with file paths, sha256, bytes, records and schema versions.
- **The run's `_RUN_COMPLETE.json`** is written last.
- **Tests:**
  - every manifest entry's hash and count match the files;
  - the Neptune CSV header and quoting on a fixture with commas, quotes and non-ASCII names;
  - the Parquet schemas equal the core mapping.

## Real-data local run (after the tests pass)

Run `GraphRun` with the **default master** (no square brackets in Bash text; guard over-block) over the regenerated Hadoop tree and entity-resolution run h3:
- curated root `<scratchpad>/hadoop-run-r`, Hadoop run `run1:5a1e3c00-0000-4000-8000-000000000005`;
- entity-resolution root `<scratchpad>/er-run-h3`, run `run1:5a1e3c00-0000-4000-8000-0000000000e1`;
- graph root `<scratchpad>/graph-run-1`, graph run `run1:5a1e3c00-0000-4000-8000-0000000000f7`;
- `started-at` `2026-11-21T18:00:00Z`; the configuration of the S4R run with shuffle partitions 8;
- log to `<scratchpad>/graph-run-1.log`.

Then run it a second time into `graph-run-2` with graph run `run1:5a1e3c00-0000-4000-8000-0000000000f8` and otherwise the same arguments.
- Compare the data by content: read both runs' Parquet with Spark in a small test-scope `runMain` helper or a `Test` utility, sort the rows, and compare them, ignoring the run ID, its derived IDs, and fields that embed the graph root or run label. Also compare the CSV and the manifests.
- Report what is identical and what differs.
- pyarrow cannot read these Parquet files (S3, S4), so use Spark.
- `local-cluster` is unavailable (S0), so skip it.

## Report (README :1336), in `modules/spark/SPARK.md` "Local run results" and in the agent report

- the stage list with shuffle read and write bytes and records (from `reports/stages.json`), and pointers to the plans;
- partition counts per output table;
- graph counts: researchers, works, authorships, coauthor edges per window;
- component counts, largest fraction and singletons per window;
- community counts and size distribution per window;
- metric distributions (minimum, median, 90th percentile, maximum of P, C, T, A, M, W and coreness, per window);
- the path test results (each benchmark pair: status and hops) and the path-length estimate;
- temporal windows with their bounds;
- integrity violations by code (expected about 108 `DUPLICATE_SLOT_SPLIT_IDENTITY`);
- the total of `ambiguousCoauthorLinks`;
- output paths.
- Evidence files stay in the scratchpad; summarize them, with paths.

## Report

The common report.
