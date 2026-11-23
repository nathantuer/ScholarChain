# Phase 7 test report: T7 (test-engineer), local storage integration suite

The test-engineer session stalled after its second test run; the orchestrator resumed it and it
returned this report (condensed by the orchestrator; counts, commands, test names and findings are
as reported). The orchestrator's own `sbt -batch check` afterwards is in `progress-ledger.md`.

- **STATUS:** COMPLETE (unverified until the orchestrator's check; that check passed, see below).
- **Files created:** `tests/src/test/scala/scholarchain/tests/storage/T7GraphFixtures.scala` (a copy
  of the Spark module's `GraphFixtures`: synthetic curated and entity-resolution tree written with
  core codecs; researchers Ann, Bob and Cat; works WorkA and W40002; one topic, venue and
  institution) and `T7StorageIntegrationSuite.scala` (10 tests, `munitTimeout` 10 minutes). No
  `modules/**` file touched.
- **Commands:** run 1 `sbt -batch "tests/Test/scalafmt; tests/testOnly scholarchain.tests.storage.*"`
  exit 1 ("Failed: Total 10, Failed 1, Errors 0, Passed 9"): the gate 1 test wrongly required every
  metadata string to be shorter than the summary text (a short text can be shorter than the
  `textS3Uri` value); replaced by "no metadata value contains the text, or any sentence of the text
  longer than 20 characters". Run 2 exit 0: "[info] Passed: Total 10, Failed 0, Errors 0, Passed
  10". No guard blocks.

## Tests (run 2, all PASS)

| # | Test | Gate |
|---|---|---|
| 1 | setup: two local GraphRuns; data files seeded byte-identical; only manifests translated | setup |
| 2 | first loads of run A: NEPTUNE, DYNAMODB and S3_VECTORS succeed on the fakes | 5 (baseline) |
| 3 | storage Parquet reader: Spark-written ResearcherMetricsV2 and SemanticSummary decode | reader |
| 4 | gate 2: every Neptune vertex and edge ID equals a Spark Parquet ID, byte for byte | 2 |
| 5 | gate 3: every COAUTHORED_WITH edge resolves to Work vertices, AUTHORED edges, CoauthorEdge | 3 |
| 6 | gate 1: no summary text in vector metadata; text in S3 at textS3Uri with textHash; CLASSIC | 1 |
| 7 | gate 4: each DynamoDB access pattern is a key lookup or a Query, never a scan | 4 |
| 8 | gate 5: a second load of the same run leaves every data store byte-identical | 5 |
| 9 | gate 5: a load of a different graph run is refused (Neptune graph, vector indexes) | 5 |
| 10 | gate 6 (local part): no test here needs AWS; the AWS isolation environment is in force | 6 (local) |

## What the tests assert

- **Setup:** `GraphRun.execute` with `local[2]` twice into one graph root (graph runs A and B);
  Spark reads run A's Parquet back as an independent oracle (3 researchers, 2 works, 5 `AUTHORED`,
  6 `COAUTHORED_WITH`, 14 summaries; windows w2016-2020, w2021-2021, w2019-2021, w2015-2021); every
  listed file byte-identical in the fake object store.
- **First loads:** all SUCCEEDED with no rejected records; Neptune elements counted = expected
  (without AuthorMention and `RESOLVES_TO`); DYNAMODB created 10 (= Spark rows); vectors written 14,
  documents 14.
- **Gate 2:** graph ID sets equal the Spark Parquet IDs as UTF-8 bytes; the only Parquet IDs not in
  the graph are the author-mention nodes and resolves-to edges (H7-1 option A); labels match.
- **Gate 3:** each of the 6 edges leads through `coauthorEdgeId` to the Spark `CoauthorEdge` row
  (same endpoints, window, joint count, years, works); each supporting work is a `Work` vertex with
  `AUTHORED` edges from both researchers.
- **Gate 1:** no `text` key and no metadata value containing the text; the document at `textS3Uri`
  decodes to the same summary; `textHash` = sha256 of the text; within 2,048 filterable bytes,
  40,960 total bytes, 50 keys.
- **Gate 4:** no scan method on `KeyValueTable` (reflection); single-key reads use one GetItem;
  multi-item reads use Query only (metric `allWindows`, registry `runs`, ledger `readRun`, `steps`).
- **Gate 5:** after a reload, graph snapshot, metric table, all five indexes and the semantic-context
  objects unchanged; `unchanged` counters equal the first `created` counters; registry `loadRunIds`
  = [A1, A2]. Run B refused with GRAPH_HOLDS_OTHER_RUN and INDEX_HOLDS_OTHER_RUN, nothing sent.
  DynamoDB has no occupant by design (STORAGE.md §4.5-§4.6): run B's metric items load beside run
  A's, which are unchanged.
- **Gate 6 (local):** no test tagged `RequiresAws`; AWS isolation variables in force. Not tested at
  run time: that the tag matches `build.sbt:87` (by inspection it does; `build.sbt:154` excludes it).
- **Parquet reader:** read 10 `ResearcherMetricsV2` and 14 `SemanticSummary` rows from Spark-written
  Parquet; values match Spark's read-back. Closes the S7-4 risk for the Spark 4 local writer.
- **Production defects found:** none.

## Assumptions and risks (as reported)

- Local files seeded into a fake object store under `s3a://t7-graph-bucket/…`; only the 8 manifests
  have their `file://` prefix rewritten and the 2 markers re-measured; not an EMR-written manifest.
- Job 10 thresholds produced no community summary and no `textRef` copies, so the `textRef`
  read-back is covered only by module tests.
- Everything runs on fakes; `[U]` AWS behaviours stay unverified until the `RequiresAws` suites run
  with human approval.
- The reader ran with the parquet-mr version on the `tests` classpath (from spark-sql), not
  storage's Optional 1.16.0 (B7 shows both are 1.16.0 on that classpath).

## Orchestrator verification

`sbt -batch check` after T7: exit 0; project totals 44 (tests project, 34 + 10), 390 (4 ignored),
486, 147 (1 ignored), 654, 257; 1,978 passed, 0 failed;
`inputs-sha256=3935882b693bd3b92701d92471547b6be66bf2dcef23adb75d1c892f036826e1` over 556 files.
