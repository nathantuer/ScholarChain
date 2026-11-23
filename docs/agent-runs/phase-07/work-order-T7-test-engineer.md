# Work order T7: test-engineer, local storage integration suite (gates 1-5)

Budget: 75 minutes. Write `tests/**` only. Follow the limits in
`docs/agent-runs/phase-07/storage-common-rules.md`. No AWS calls, no network, no Git writes.
Prerequisites: S7-1 to S7-4 complete (storage loaders and fakes exist).

Goal: the "bounded local storage integration suite" (README :1420) that shows, end to end on a
small synthetic input, the Phase 7 gate items that can be shown locally (README :1426-1430).

1. Build a small synthetic Phase 6 graph run **locally** in the test: reuse the pattern of the
   Spark module's own integration tests (`modules/spark/src/test/.../GraphRunSuite`,
   `GraphRunS5Suite`, `GraphFixtures`: a synthetic curated and entity-resolution tree written with
   core codecs, then `GraphRun` with a `local` master into a temporary graph root). Do not read real
   Hadoop, entity-resolution or e301 outputs. Copy fixture-building code into `tests/**` if the
   Spark test classes are not on the `tests` classpath; do not edit `modules/**`.
2. Feed that run's outputs to the storage loaders through the `testkit` fakes:
   - the `NEPTUNE` manifest's CSV into `FakeGraph` through `NeptuneLoader`;
   - the `DYNAMODB` manifest's `ResearcherMetricsV2` Parquet into `FakeKeyValueTable` through
     `MetricCacheLoader` (read with the storage Parquet reader);
   - the `S3_VECTORS` manifest's `SemanticSummary` rows into `FakeVectorStore` through
     `VectorLoader`, with a fixture embedding source (literal small vectors; no model calls);
   - local files stand in for S3 through a file-backed or in-memory `ObjectStore` (`testkit`).
3. Assert, with literal expected values where the fixture allows:
   - **Gate 2:** every vertex and edge ID in `FakeGraph` equals an ID in the Spark Parquet output
     (`nodes/*`, `edges/*`), byte for byte, and no other ID exists.
   - **Gate 3:** every `COAUTHORED_WITH` edge resolves, through `coauthorEdgeId` and its supporting
     works, to `Work` vertices with `AUTHORED` edges from both researchers, and to the Spark
     `CoauthorEdge` row.
   - **Gate 1:** no vector metadata value contains summary text; every vector's text is in the
     object store at `textS3Uri` with a matching `textHash`; metadata fits the CLASSIC budgets.
   - **Gate 4:** each stated DynamoDB access pattern (STORAGE.md §4) is served by a key lookup or
     Query on the fake, with no scan.
   - **Gate 5:** a second load of the same run leaves every fake's state byte-identical, with
     `unchanged` counters equal to the first load's `created` counters; a load of a different run
     is refused.
   - **Gate 6 (local part):** no test in the suite carries `RequiresAws` or touches AWS; the
     `RequiresAws` suites in `modules/storage` are excluded by `sbt check` (assert the tag name
     matches `build.sbt`'s `RequiresAwsTag` if that is testable without reading build files at
     run time; otherwise state it in the report).
4. Set an explicit `munitTimeout` for Spark work (for example 5 minutes).

Validation: `sbt -batch "tests/testOnly scholarchain.tests.storage.*" > <scratchpad>/t7.log 2>&1;
echo "sbt exit=$?"`, at most 3 times; check with `ps` that no other sbt JVM runs first. Report exact
pass and fail counts and every test name. Failures in production code are reported with evidence
for the owner (storage-engineer or spark-engineer), never fixed by you. Report with the
`docs/agents.md` §7 contract.
