# Work order S1: spark-engineer, run framework, input validation, and job 1

**Authority:** G6-0, DP-4, DP-6. **Common rules:** `docs/agent-runs/phase-06/spark-common-rules.md` (binding). Depends on C1C2 (core contracts, reviewed), E1 (entity-resolution marker) and S0 (smoke test).

**Budget: 120 minutes, hard.**

## Core helpers to use (C1C2R2)

- `RunCompletion.build`, `verify` and `countLines`, for markers and record counts.
- `ResolvedWorkYear.of`: honour `invalidYearIgnored`, which gives a counted diagnostic.
- `GraphLayout`, `ResolutionLayout`, `CuratedLayout`, and `JsonLinesFiles.readableDataFiles`.
- The `SparkSessions` factory and the patterns proven in S0 (`modules/spark/src/test/scala/scholarchain/spark/SparkSmokeSuite.scala`).
- `local-cluster` mode is unavailable here (no Spark distribution). Use `local[N]`.

## Items

1. **Run entry point** `scholarchain.spark.GraphRun` (a `main`, run locally with `sparkAnalytics/Test/runMain`, because Spark is `Provided`). Arguments:
   - `--curated-root`, `--hadoop-run` (run1:…), `--er-root`, `--er-run`, `--graph-root`, `--graph-run` (run1:…), `--started-at` (ISO-8601 UTC);
   - `--config` (HOCON or JSON: windows boundaries 2015/2016 and 2020/2021, the optional query window on or off, `shuffle-partitions`, checkpoint interval, the job 5 parameters `max-hops`, `max-sources` and `sampled-sources`, the label-propagation iterations, the benchmark-pairs file path, `max-listed-works` 20);
   - `--master` (default `local[*]`).
   - Errors give exit 1 or 2 with a clear message.
2. **Input discovery and validation (D4-5)**, before any job:
   - render paths with core `CuratedLayout` and `ResolutionLayout`;
   - require `_SUCCESS` in every input folder used;
   - require that the entity-resolution `_RUN_COMPLETE.json` verifies against the folder (core verify function);
   - require that the entity-resolution manifest records the given Hadoop run ID;
   - require the expected policy versions.
   - Any failure exits 1 and writes nothing under the graph root.
   - Select data files with core's reading rule (D4-3).
3. **Readers.** Read JSON Lines as text and parse each line inside executors with the core codecs; validate with the core validator. Turn valid records into Rows with explicit schemas. Invalid records become counted `IntegrityViolation`s and must stop the run if the contract treats them as fatal (inputs are already validated upstream, so expect 0).
   - Hadoop record types: works, author-mentions, mention-authorships, mention-pair-candidates, mention-teams, topics, work-topics, venues, institutions, source-work-attributes.
   - Entity-resolution record types: canonical-researchers, authorships, resolved-works (core `ResolvedWork`), resolved-decisions.
4. **Run infrastructure:**
   - a core `RunManifest` (`stage` = `spark-graph`; inputs; `parentRunIds` = Hadoop and entity-resolution runs; `policyVersions`; `parameters` including the windows and their data-derived outer bounds);
   - counters collected with Spark accumulators or aggregated DataFrames, written to `reports/counters.json` under the graph run;
   - a `SparkListener` that records per stage: ID, name, task count, duration, input, shuffle read and shuffle write bytes and records, written to `reports/stages.json`;
   - the physical plan (`explain` in formatted mode, captured as text) of each output DataFrame, to `reports/plans/<table>.txt`. These are the stage DAG and query-plan evidence for README :1336;
   - the run completion marker `_RUN_COMPLETE.json` (core `RunComplete`) written last.
   - Writes follow core `GraphLayout`, into a temporary location, published at the end. Document how this works on a local filesystem and on S3.
5. **Job 1: canonical researcher and authorship builder** (README :1266-1270; D4-1, D4-7):
   - **Researcher nodes** from `canonical-researchers`, with `identityStatus` (`CLUSTERED`: two or more mentions; `SINGLETON_UNDECIDED`: a lone mention with an UNRESOLVED or CONFLICT decision in `resolved-decisions` where the mention is a side; otherwise `SINGLETON`).
   - **Work nodes** per resolved work: attributes from its member source works. **Year: core `ResolvedWorkYear` only** (R-C1C2 F4), with `RESOLVED_WORK_YEAR_DISAGREEMENT` counted. Title and venue: from the smallest member source work whose `recordWorkId` equals the `resolvedWorkId`, otherwise from the smallest member (documented).
   - Topic, venue and institution nodes from the Hadoop records. Author-mention nodes.
   - Edges with `ge1:` IDs: `AUTHORED` (researcher to resolved work, evidence `au1:`), `RESOLVES_TO` (mention to researcher, evidence `md1:` when present, otherwise per the contract), `HAS_TOPIC` (work to topic, from `work-topics` mapped to resolved works), `PUBLISHED_IN` and `AFFILIATED_WITH` where the records support them.
   - **Unresolved mentions:** a table of the mentions of `SINGLETON_UNDECIDED` researchers with their open decision IDs and outcomes.
   - **Integrity:** an anti-join of every edge endpoint against the node tables. A missing endpoint is an `EDGE_ENDPOINT_MISSING` violation, and the edge is not written. A mention without an authorship gives `MENTION_WITHOUT_WORK`. Expected on the sample: 0 for both.
   - Partition and join strategy documented in SPARK.md.
6. **Tests:**
   - input validation (a missing `_SUCCESS`, a bad marker, a mismatched Hadoop run ID, a missing folder: each fails with no output written);
   - readers (a valid line, an invalid line counted);
   - job 1 on a hand-built fixture: 2 sources, 3 works, mentions resolving to 1 clustered researcher, 1 singleton and 1 `SINGLETON_UNDECIDED` researcher, with expected node and edge counts, IDs and statuses;
   - integrity (an injected dangling endpoint is counted and excluded);
   - an end-to-end local run of `GraphRun` over a synthetic tree, producing the layout, manifest, counters, stage report, plans and marker.

## Report

The common report, plus the output table list with paths and the SPARK.md sections written.
