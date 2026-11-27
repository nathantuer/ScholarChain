# ScholarChain Spark graph stage (`modules/spark`)

Owner: spark-engineer. This file is created by work order S1 and extended by every later Phase 6
order (S2 to S5). For each job it records what README :2251-2264 asks for: input and output tables
with schema versions, window, partition columns, repartition and coalesce, join strategies,
broadcast assumptions, caching, checkpoints, expected shuffle boundaries, driver memory
assumptions, invariants and counters.

Contracts are core's (`modules/core/CONTRACTS.md`): §5.12 to §5.16 (records), §6.3 (reading rule),
§6.4 (run marker), §6.5 (entity-resolution layout and discovery), §6.6 (graph layout), §6.7
(Parquet mapping). Nothing here redefines a contract; where this file names a format of its own
(reports, policy version), it says so.

## 1. Running

Spark is `Provided`, so a local run goes through the test classpath:

```text
sbt "sparkAnalytics/Test/runMain scholarchain.spark.GraphRun \
  --curated-root <uri> --hadoop-run run1:<uuid> \
  --er-root <uri> --er-run run1:<uuid> \
  --graph-root <uri> --graph-run run1:<uuid> \
  --started-at <ISO-8601 UTC, ending in Z> \
  --config <file> [--master local[N]]"
```

- Roots are absolute URIs validated by `CuratedLayout.validateRoot` (`file:///…`, `s3a://…`,
  `hdfs://…`). Run IDs are explicit (D4-5); the three run IDs must differ.
- `--master` (optional; work order S6 Part C). The master and the fixed session settings are
  chosen by `SparkSessions.plan`:
  - no `--master` and no `spark.master` already set in the JVM: `local[*]` (the default of every
    local run, unchanged);
  - a `spark.master` already set (by `spark-submit`, which passes its settings to `main` as system
    properties): respected; the builder gets no master. A `--master` equal to it is accepted; a
    different one is a usage error (exit 2);
  - for a local master (`local`, `local[...]`, `local-cluster[...]`) the driver is bound to
    `127.0.0.1` (`spark.driver.host`, `spark.driver.bindAddress`, as before); for any other master
    (for example `yarn`) neither is set, so Spark uses the node's address and executors on other
    nodes can reach the driver. Both kinds get `spark.ui.enabled=false` and
    `spark.sql.session.timeZone=UTC`;
  - the run manifest records `arg.master` (the argument, or `none`), `spark.master` (the master
    used) and `spark.master.source` (`argument`, `spark-conf` or `default`).
- `local-cluster` is not available without a Spark distribution (S0); multi-process execution was
  done by the bounded EMR run e301 (YARN client mode, driver and executor on different hosts:
  `evidence-e301.txt` §5 shows the executor host differs from `spark.driver.host`; §9a).
- Exit codes: `0` success; `2` usage or configuration error (the usage line is printed); `1` any
  other failure, including every input-discovery failure.

### 1.0 Cluster usage (EMR `emr-spark-8.2.0`, YARN client mode; work order S6 Part C)

The `emr-run` step (infra-engineer, work order I2) runs:

```text
timeout --kill-after=120 2700 spark-submit --master yarn --deploy-mode client \
  --class scholarchain.spark.GraphRun s3://<bucket>/jars/<jar> <GraphRun arguments>
```

GraphRun arguments to use on the cluster, exactly:

```text
--curated-root s3a://<bucket>/input/<curated root> --hadoop-run run1:<uuid> \
--er-root s3a://<bucket>/input/<er root> --er-run run1:<uuid> \
--graph-root s3a://<bucket>/output/<graph root> --graph-run run1:<uuid> \
--started-at <ISO-8601 UTC, ending in Z> \
--config s3a://<bucket>/config/<file>
```

- **Leave out `--master`** (the I2 variable stays empty). `spark-submit --master yarn` sets
  `spark.master=yarn`, which GraphRun respects; passing `--master yarn` as well is accepted
  (equal), and any other value fails with exit 2 before anything is read.
- **Set by GraphRun on the cluster:** the application name, `spark.ui.enabled=false`,
  `spark.sql.session.timeZone=UTC`, `spark.sql.shuffle.partitions` (from `--config`), and the
  checkpoint directory. **Not set:** the master, `spark.driver.host`, `spark.driver.bindAddress`,
  executor counts, cores and memory (all from `spark-submit` and the EMR configuration: I2 sets
  1 executor × 3 cores and `spark.yarn.am.cores=1`), and no AWS or S3A setting (those come from
  EMR's `core-site`, for example `fs.s3a.endpoint.region`).
- **Checkpoint directory:** `<graph root>/_work/run=run-<uuid>/checkpoints`, here
  `s3a://<bucket>/output/<graph root>/_work/run=run-<uuid>/checkpoints`, set with
  `SparkContext.setCheckpointDir` (a Hadoop file-system path). It is removed with the rest of
  `_work/` after publication, or by the failure clean-up before publication.
- **`s3a://` everywhere (read in the code; S6 Part C item 4):** every root is checked by
  `CuratedLayout.validateRoot`, which accepts `s3a://` (tested in `ClusterSessionSuite`).
  `--config` is read by `Files.readText` and the benchmark file (`paths.benchmark-pairs`) by
  `Files.readTextBounded` (size-checked first, §8d.1) when the
  path contains `:/` (Hadoop `FileSystem.get(uri, conf)`); a path without a scheme is read from the
  driver's local disk. Input discovery (`_SUCCESS`, run manifests, `_RUN_COMPLETE.json`,
  listings), the refusal checks, the Parquet and text reads, every staged write, the reports, the
  publication renames, the marker and the `_work/` removal all go through `Files` (Hadoop
  `FileSystem`) or Spark's DataFrame reader and writer, so they accept any scheme Hadoop has a file
  system for; on EMR `s3a://` is S3A. Observed on the cluster in EMR run e301 (§9a): every read
  and write used `s3a://` with the instance profile on the client-mode driver, and the run
  completed with exit code 0 and a re-verified marker. Known S3A properties: publication by
  `rename` is a copy and delete on S3 (not atomic; a failure during publication leaves published
  folders without a marker, §7, and the marker is always last); S3 listing is strongly
  consistent.
- **Configuration before the session (I2 finding; S6 Part C item 3):** `GraphRun.main` reads
  `--config`, discovers inputs and checks for an existing run before the session exists. It uses
  `GraphRun.launchConfiguration(new Configuration(), new SparkConf().getAll)`. `new
  Configuration()` loads `core-site.xml` from the classpath: on EMR that is the cluster's
  `core-site`, including `fs.s3a.endpoint.region` from the I2 Terraform. (This is inferred from how
  EMR puts the Hadoop configuration directory on the driver's classpath. Indirect evidence only:
  EMR run e301 (§9a) read its `s3a://` config and inputs successfully, which suggests the
  configuration was in effect; the loaded `core-site` itself was not inspected.) Every
  `spark.hadoop.<key>` setting that `spark-submit` passed is applied as `<key>`, as Spark applies
  it to the session's Hadoop configuration. Spark's own extras (AWS keys from environment
  variables, `spark.hive.*`, `spark.buffer.size`) are not copied; EMR uses the instance profile.
  Tested (`ClusterSessionSuite`).

### 1.1 Configuration (`--config`, HOCON or JSON)

Every key is under `scholarchain.graph` (`GraphRunConfig`). All are required except
`windows.query-window` (default `true`).

| Key | Rule |
|---|---|
| `windows.first-end`, `windows.second-start` | must be 2015 and 2016 (D6-4; core `TimeWindow.FirstCut`) |
| `windows.second-end`, `windows.third-start` | must be 2020 and 2021 (core `TimeWindow.SecondCut`) |
| `windows.query-window` | the optional since-2015 query window on or off |
| `shuffle-partitions` | >= 1; sets `spark.sql.shuffle.partitions` and the write repartition count |
| `checkpoint-interval` | >= 1; iterations between checkpoints in iterative jobs (S2 onward) |
| `paths.max-hops` | 1..50 (`GraphRunConfig.MaxMaxHops`, review R-P11-1A F6); the hop bound H of every benchmark query (job 5). The upper bound exists because job 5 rebuilds found paths with one join per hop in a single logical plan, so 50 caps that plan at 50 chained joins (Catalyst planning time and plan depth). 50 equals the default `paths.estimate-max-hops`, is above every configured value (the Phase 6 EMR run used 6), and is well above the runtime path bound (`maxHops` 1..3, core CONTRACTS.md) |
| `paths.max-sources` | >= 0; most distinct sources a benchmark-pairs file may name (job 5) |
| `paths.sampled-sources` | >= 0; k, the sampled sources per component of the path-length estimate (job 5; work order default 16) |
| `paths.benchmark-pairs` | `default` (the DP-6 default benchmark, §8d) or the absolute URI of a benchmark-pairs file (§8d) |
| `components.max-iterations` | optional, default 100, >= 1; the iteration cap of job 4 |
| `paths.min-component-size` | optional, default 10, >= 2; smallest component that gets a path-length estimate |
| `paths.estimate-max-hops` | optional, default 50, >= 1; hop cap of the estimate searches |
| `paths.sample-seed` | optional, default 20261121; the fixed seed of the estimate's source sample |
| `communities.label-propagation-iterations` | >= 1; the fixed maximum number of label-propagation iterations of job 6 (work order S4 default 20; the key is required, so the configuration states it) |
| `kcore.max-iterations` | optional, default 100, >= 1; the iteration cap of job 8 (reaching it without convergence fails the run) |
| `metrics.max-listed-works` | must be 20 (`ResearcherMetricsV2.MaxListedWorks`) |

The window cuts are stated in the configuration so that the run manifest records them; core
decides the windows (`TimeWindow.defaults`), and a configuration that disagrees is rejected (exit
2) rather than silently overridden.

## 2. Input discovery (D4-5, §6.5) and the reading rule (D4-3, §6.3)

`InputDiscovery.discover` runs on the driver **before any SparkSession exists**, with the Hadoop
FileSystem API (so the same code serves `file://`, `hdfs://` and `s3a://`). Any failure exits 1
and writes nothing under the graph root. Checks, in order:

1. Hadoop run manifest at `CuratedLayout.runManifest(curatedRoot, hadoopRun)`: parses, passes the
   core `RunManifest` validator, has the given run ID, stage `hadoop-ingest`, and policy version
   `curated-layout` = `curated-layout-v1`.
2. Entity-resolution run folder (`ResolutionLayout.runDir`) exists; its `run-manifest.json` parses
   and validates; `_RUN_COMPLETE.json` exists and parses (`RunCompletion.parse`);
   `GraphValidators.discoveryErrors` passes (stage `entity-resolution`, the Hadoop run in
   `parentRunIds`, policy versions `resolved-works` = `er-resolved-works-v1`, `authorship` =
   `er-authorship-v1`, `cluster` = `er-cluster-v2`, marker valid and of the given run), and, when
   the manifest records the key (only runs with an adjudication stage do), `adjudication-mapping` =
   `er-adjudication-map-v2` (`InputDiscovery.ExpectedErPolicyVersionsIfPresent`). Phase 11 (human
   decisions G11-1, G11-2): output under the superseded `er-cluster-v1` or
   `er-adjudication-map-v1`, written before the cannot-link and weak-ACCEPT fixes, is refused (exit
   1, nothing written), never silently accepted; and the
   whole run folder verifies against the marker (`RunCompletion.verify`: no missing, extra, size,
   hash or line-count mismatch; line counts by the §6.4 rule on decompressed content).
3. Input folders, each rendered with core `CuratedLayout` or `ResolutionLayout`, never globbed:

| Folders | Rule |
|---|---|
| Hadoop derived `mention-teams`, `mention-authorships`, `mention-pair-candidates` | required |
| Hadoop source-normalized `works`, `author-mentions`, for every distinct (source, snapshot) input of the Hadoop run manifest | required |
| Hadoop source-normalized `topics`, `work-topics`, `venues`, `institutions`, `source-work-attributes` | optional per source (DBLP produces no topics, venues or institutions), but a folder that exists must be complete |
| Entity-resolution `canonical-researchers`, `authorships`, `resolved-works`, `resolved-decisions` | required |

Every folder used must hold `_SUCCESS`; data files are chosen by
`JsonLinesFiles.readableDataFiles` (every non-hidden `*.jsonl.gz`, no particular name).

## 3. Readers

`Readers.read` reads the selected data files with Spark's text source (gzip by extension), parses
every line **inside executors** with the core uPickle codec and validates it with the core
validator (`Validators` and `GraphValidators`). A valid record is projected to a `Row` of an
explicit `StructType` (the columns the graph jobs use; the full record stays in its folder, which
output provenance cites). An invalid line is counted, and up to 5 messages are kept. Inputs are
validated upstream, so any invalid input line stops the run (exit 1) before job 1.

Record types read (work order S1 item 3): Hadoop `works` (`WorkRecord`, plus the computed `sw1:`),
`author-mentions`, `mention-authorships`, `mention-pair-candidates`, `mention-teams`, `topics`,
`work-topics` (`SourceWorkTopic`), `venues`, `institutions`, `source-work-attributes`;
entity-resolution `canonical-researchers`, `authorships`, `resolved-works` (core `ResolvedWork`),
`resolved-decisions` (core `MatchDecision`). `mention-pair-candidates` and
`source-work-attributes` are read, validated and counted in S1; S2 uses the pairs.

**Input schema versions accepted:** 1 only (`SchemaVersions.Current`). Every input record and both
run manifests are checked by the core validators, which reject any other `schemaVersion`; such a
line is an invalid input line and stops the run (exit 1).

No `spark.implicits._`, no typed `Dataset` of Scala 3 case classes, no Scala-lambda `udf`. Scala
lambdas run only inside `rdd.map`/`mapPartitions` and call core functions (proven in S0).

## 4. Policy version, provenance and run context

- **Graph policy version:** `spark-graph-v1` (`RunContext.PolicyVersion`). It is a spark-owned
  value (like the entity-resolution `er-*` versions), an input of every `ge1:` ID and the
  `policyVersion` of every graph-stage record.
- **Provenance of every output record:** `SCHOLARCHAIN`, snapshot `run-<uuid>` of the graph run,
  schema version 1, `policyVersion` `spark-graph-v1`, `sourceRecordIds` = the stable IDs of the
  records it was derived from (sorted, distinct), `upstreamSnapshots` = the snapshots of those
  records plus the entity-resolution (and, for work nodes, the Hadoop) run snapshot. Per record:

| Output | `sourceRecordIds` | `upstreamSnapshots` |
|---|---|---|
| Researcher node | the researcher ID, plus its open (UNRESOLVED/CONFLICT) decision IDs | the canonical researcher's upstream snapshots, the ER run |
| Work node | every member `sw1:` of the cluster | the member work records' snapshots, the ER run, the Hadoop run |
| Topic, venue, institution node | its own ID | every source snapshot that carries it |
| Author-mention node | its `am1:` | its source snapshot |
| `AUTHORED` | the `au1:` | the authorship's upstream snapshots, the ER run |
| `RESOLVES_TO` | the `md1:` (when present) and the `au1:` | as `AUTHORED` |
| `HAS_TOPIC`, `PUBLISHED_IN` | the deriving `sw1:` IDs | the deriving records' snapshots (and the ER run) |
| `AFFILIATED_WITH` | the deriving `am1:` IDs | the mentions' snapshots, the ER run |
| `IntegrityViolation` | the IDs it is about | as the record it is about |

- **Validation before writing:** every built `GraphNode`, `GraphEdge` (plus
  `GraphValidators.coauthoredWithPhase6Errors`) and `IntegrityViolation` passes the core validator
  inside executors (`OutputRows.check`). A failing record is never written; it becomes an
  `OUTPUT_RECORD_INVALID` violation naming its valid stable IDs (open code set, §5.15), or is only
  counted when it has none. Expected: 0.
- **Property values** are strings (GraphNode/GraphEdge v1). Integers render with `toString`;
  doubles (`confidence`, `score`) with Java `Double.toString` (`1.0`, `0.9`).

## 5. Job 1: canonical researcher and authorship builder (README :1266-1270; D4-1, D4-7)

Phase 5 identities are read as they are; nothing is clustered again.

### 5.1 Outputs (all `window=all`, Parquet per §6.7, schema version 1)

| Table | Path under `{graph root}/graph/` | Record |
|---|---|---|
| Researcher nodes | `nodes/type=researcher/window=all/run=run-<uuid>/` | `GraphNode` (`Researcher`) |
| Work nodes | `nodes/type=work/…` | `GraphNode` (`Work`, the resolved work ID) |
| Topic nodes | `nodes/type=topic/…` | `GraphNode` (`Topic`) |
| Venue nodes | `nodes/type=venue/…` | `GraphNode` (`Venue`) |
| Institution nodes | `nodes/type=institution/…` | `GraphNode` (`Institution`) |
| Author-mention nodes | `nodes/type=author-mention/…` | `GraphNode` (`AuthorMention`) |
| `AUTHORED` | `edges/type=authored/…` | `GraphEdge` |
| `RESOLVES_TO` | `edges/type=resolves-to/…` | `GraphEdge` |
| `HAS_TOPIC` | `edges/type=has-topic/…` | `GraphEdge` |
| `PUBLISHED_IN` | `edges/type=published-in/…` | `GraphEdge` |
| `AFFILIATED_WITH` | `edges/type=affiliated-with/…` | `GraphEdge` |
| Integrity violations | `integrity-violations/type=canonical-build/…` | `IntegrityViolation` |
| Unresolved mentions (report) | `run=run-<uuid>/reports/unresolved-mentions/` | spark-owned report, §5.5 |

Node and edge property keys follow §5.16 exactly; optional keys are omitted when absent.

### 5.2 Rules

- **Identity status (D4-7):** core `IdentityStatus.classify(mentionCount, outcomes)`, where
  `outcomes` are the outcomes of the `resolved-decisions` with the researcher's lone mention as
  `sourceId` or `targetId`, filtered to UNRESOLVED and CONFLICT. Computed inside executors.
- **Work year:** core `ResolvedWorkYear.of` only (§5.12.1). Member years come from the source
  work's `MentionTeam.year`, falling back to its `WorkRecord.year`. `disagreement` gives one
  `RESOLVED_WORK_YEAR_DISAGREEMENT` violation; `invalidYearIgnored` gives one
  `RESOLVED_WORK_YEAR_INVALID_IGNORED` violation (open code set). Neither fails the run.
- **Title and venue:** taken from one member, the smallest `sw1:` (byte-wise) whose
  `recordWorkId` equals the `resolvedWorkId`, otherwise the smallest member, **considering only
  members that have a `WorkRecord`** (a member without one has no title). The venue is that
  member's `venueId`; when it has none, the work has no `PUBLISHED_IN` edge (another member's
  venue is not used). A work with no member record is labelled by its ID and has no `title`.
- **`teamSize`:** the maximum, over the members, of each member's author count (0 when none);
  `sourceWorkCount` = the size of `clusterSourceWorkIds`. A member's author count is the largest
  `MentionAuthorship.authorCount` of that source work (the §5.14 definition), falling back to its
  `MentionTeam.authorCount` when it has no authorship. Hadoop writes `MentionTeam.authorCount`
  and every `MentionAuthorship.authorCount` of a source work from the same author list, so they
  are equal. A reader-level check joins the two on `sourceWorkId`: any source work whose
  `MentionTeam.authorCount` differs from its largest `MentionAuthorship.authorCount`, or whose
  authorships carry different counts, gives one `TEAM_SIZE_SOURCE_DISAGREEMENT` violation (open
  code set; `entityIds` and provenance cite the `sw1:`, upstream the Hadoop run; expected 0), and
  the largest `MentionAuthorship.authorCount` is used. **Limit (review R-S1-2 R2-5(d)):** the
  check is an inner join, so a source work that has a `MentionTeam` but no `MentionAuthorship`
  (or authorships but no team) is not compared and gives no violation; its team size then falls
  back to whichever count exists. Hadoop writes both for every source work, so this is expected
  never to happen; it is not counted.
- **Topic, venue, institution nodes:** one per ID across sources; attributes from the smallest
  attribute struct (deterministic), all carrying snapshots kept.
- **Author-mention nodes:** every Hadoop author mention (D4-7 keeps unresolved ones), with
  `sourceWorkId` from `mention-authorships` and `identityStatus` of its researcher. A mention no
  researcher holds is a `MENTION_WITHOUT_RESEARCHER` violation (expected 0).
- **Edges:** `AUTHORED` researcher → resolved work, one per authorship, evidence `au1:`;
  `RESOLVES_TO` mention → researcher, one per authorship, evidence the authorship's
  `matchDecisionId` (`md1:`) or, when it has none (a singleton, or a §12.7 merge), its `au1:`;
  `HAS_TOPIC` resolved work → topic, one per (resolved work, topic) over `work-topics` with a
  topic ID, evidence the `sw1:` IDs, `score` the maximum source score; `PUBLISHED_IN` as above,
  evidence the selected member's `sw1:`; `AFFILIATED_WITH` researcher → institution, one per pair,
  evidence the `am1:` IDs that carry the institution (no `year`: the inputs do not date an
  affiliation).
- **Integrity:** every edge endpoint is left-joined against the union of all node IDs
  (`Integrity.endpoints`). An edge with a missing endpoint gives one `EDGE_ENDPOINT_MISSING`
  violation and is not written. The violation's `entityIds` are the edge ID and both endpoints;
  its provenance `sourceRecordIds` are the dropped edge's `sourceEvidenceIds` (the edge itself is
  never written, so its `ge1:` ID would not resolve). A researcher mention without an authorship is
  `MENTION_WITHOUT_WORK`. Expected on the sample: 0 for both (observed 0, §9).

### 5.3 Partitioning, joins, caching, shuffles

- **Shuffle partitions:** `spark.sql.shuffle.partitions` = `shuffle-partitions`. Every output is
  written with `repartition(shuffle-partitions, key)` and `sortWithinPartitions(key)` (key:
  `nodeId`, `edgeId`, `code`), so each file is in key order whatever the input partitioning. No
  `coalesce`. No partition columns inside a table: the graph layout folder is the partition
  (`type=`, `window=`, `run=`).
- **Expected shuffle boundaries** (each is a hash exchange, or a broadcast when the planner finds
  a side small):
  1. open decisions joined to single-mention researchers on `mentionId`, then grouped by
     (`researcherId`, `mentionId`);
  2. researchers left-joined to that result on `researcherId`;
  3. `mention-authorships` grouped by `sourceWorkId` (largest and smallest `authorCount`);
     `resolved-works` left-joined to `mention-teams`, to that aggregate and to `works` on
     `sourceWorkId`, then grouped by `resolvedWorkId` (lists of cluster size); `mention-teams`
     joined to the aggregate on `sourceWorkId` (the team-size check);
  4. topic, venue, institution and mention de-duplication: group by the ID;
  5. mentions left-joined to `mention-authorships` and to the researcher membership on
     `mentionId`, then to the status on `researcherId`;
  6. `work-topics` joined to `resolved-works` on `sourceWorkId`, grouped by (resolved work,
     topic); mention institutions joined to membership on `mentionId`, grouped by (researcher,
     institution);
  7. node-ID union de-duplicated, and two left joins per edge table (on `fromId`, then `toId`);
  8. the write repartition of every table.
- **Join strategies and broadcast assumptions:** no join is forced to broadcast; Spark's adaptive
  planner may broadcast a small side (observed: the endpoint joins become `BroadcastHashJoin` on
  the fixture, `SortMergeJoin` otherwise). No side is assumed to fit in driver or executor memory.
- **Caching:** the parsed input RDDs, the validated output RDDs (`OutputRows.check`), researcher
  info, work info, the membership table, the de-duplicated mentions and the node-ID table are
  persisted `MEMORY_AND_DISK`, because each is read by more than one action (counts and writes).
- **Checkpoints:** none in job 1 (not iterative). The checkpoint directory of the run is
  `{graph root}/_work/run=run-<uuid>/checkpoints`, removed after success (later jobs).
- **Driver memory:** the driver holds the discovery listings (one entry per input file), the
  per-stage report (one entry per stage), the counters (a fixed set), and a bounded sample of at
  most 5 invalid lines per input type. No graph-sized data is collected (§8).

### 5.4 Counters (`reports/counters.json`)

`input.<type>.lines`, `input.<type>.invalid`; `nodes.<type>`, `nodes.<type>.invalid`;
`edges.<type>`, `edges.<type>.invalid`, `edges.<type>.endpointMissing`;
`researchers.<IdentityStatus>`; `violations.<code>` for every initial code plus
`MENTION_WITHOUT_RESEARCHER`, `RESOLVED_WORK_YEAR_INVALID_IGNORED`,
`TEAM_SIZE_SOURCE_DISAGREEMENT` and `OUTPUT_RECORD_INVALID`; `violations.rejectedByValidator`;
`works.undated`; `authorMentions.duplicateIds`; `unresolvedMentions`.

**Policy for violation records that fail the core validator:** every `IntegrityViolation` is
validated inside executors before it is written. A violation that fails is never written, and
`violations.rejectedByValidator` counts it. When that counter is above 0, the run fails (exit 1)
before any table is staged, and nothing is published (`GraphRun.validatorRejections`): the
violation table would otherwise be incomplete. Expected 0.

### 5.5 Unresolved mentions (report)

The mentions of `SINGLETON_UNDECIDED` researchers (D4-7), one row per mention: `mentionId`,
`researcherId`, `identityStatus`, `openDecisionIds` (sorted), `openOutcomes` (sorted), `runId`,
`policyVersion` (`UnresolvedMentionLine`). Format: one **canonical JSON line**
(`Json.canonicalLine`: keys sorted, no whitespace) per mention, rendered inside executors; hash
partitioned by `mentionId` into `shuffle-partitions` files and sorted by `mentionId` within each;
gzip; files `run=run-<uuid>/reports/unresolved-mentions/part-NNNNN.jsonl.gz` (Spark's
`saveAsTextFile` with the gzip codec writes `part-NNNNN.gz`, one per partition, empty partitions
included; the driver then renames each to `.jsonl.gz`), plus `_SUCCESS`. Because the files end in
`.jsonl.gz`, their run-marker entries carry `records` counts (§6.4); their sum equals the
`unresolvedMentions` counter. **This is a spark-owned diagnostic report, not a core contract
table**, like the Hadoop-owned `reports/`: core defines no record for it. If a later
phase must load it, it needs a core record first (domain-engineer). The same facts are carried by
contract records: the researcher node's `identityStatus` and provenance (which cites the open
decisions), and the author-mention node's `identityStatus`.

### 5.6 Invariants

- No self-edge: every edge type of job 1 is directed and `StableIds.graphEdge` rejects
  `from == to` (validator also).
- Every written edge has both endpoints in the node tables (anti-join, §5.2).
- `nodes.researcher` = canonical researchers read; `edges.authored` = `edges.resolves-to` =
  authorships read; `nodes.work` = distinct `resolvedWorkId` of `resolved-works`;
  `nodes.author-mention` = distinct author-mention IDs read (all reconciled on the sample, §9).
- Every output record validates with the core validator; every ID is a core `StableIds` value.
- Determinism: ties broken by the smallest ID byte-wise; tested equal with 2 and 8 shuffle
  partitions.

## 6. Reports (`{graph root}/graph/run=run-<uuid>/reports/`, format `spark-graph-reports-v1`)

Spark-owned formats, not core contracts:

- `counters.json`: `{"format", "runId", "counters": {name: value}}`, keys sorted.
- `stages.json`: one entry per completed stage from a `SparkListener` (`StageRecorder`): stage
  ID, attempt, name, task count, duration (ms), input bytes and records, shuffle read bytes and
  records, shuffle write bytes and records, failure reason. Written after `SparkContext.stop()`:
  stopping the context stops its listener bus, which first delivers every queued event, so every
  stage of the run has reached the recorder (the bus itself is private to Spark, so it is not
  flushed directly). The file is written through the Hadoop FileSystem API, not through Spark,
  with a copy of the session's `sparkContext.hadoopConfiguration` taken while the session was live
  (so `spark.hadoop.*` settings apply; review R-S1-2 R2-5(e)). Publication, the marker and the
  failure cleanup use the same copy. Input discovery and the refusal checks run before any session
  exists and use the caller's Hadoop `Configuration`.
- **Listener limit (review R-S1-2 R2-4):** Spark's listener bus delivers events through bounded
  queues (`spark.scheduler.listenerbus.eventqueue.capacity`, default 10000 events per queue). When a
  queue is full, Spark drops events and logs an error ("Dropping event from queue ..."); the
  dropped count is not available through a public API, so it is not recorded. `stages.json` can
  therefore miss stages of a very large run. The graph run does not change the capacity; on EMR
  the log is the evidence of a drop. On the local sample runs the queues stay far below the limit
  (a few hundred stage events).
- `plans/<family>-<type>.txt`: `queryExecution.explainString(formatted)` of each output DataFrame
  (and `plans/unresolved-mentions.txt`). With `stages.json`, the stage-DAG and query-plan evidence
  of README :1336.

## 7. Publication, run manifest and marker

- **Before Spark starts:** the run is refused (exit 1) when `{root}/graph/run=run-<uuid>/` or
  `{root}/_work/run=run-<uuid>/` already exists. Run folders are never rewritten. **Limit (review
  R-S1-2 R2-5(c)):** the check and the later creation are not atomic, so two runs started at the
  same time with the same graph run ID can both pass it and write into the same work folder. Run
  IDs are unique per run by the operating procedure (one run per ID, never reused, §7 recovery);
  nothing locks against a concurrent same-ID run.
- **SparkSession ownership:** GraphRun creates its own session and stops it. When a live
  SparkSession already exists in the JVM (active or default), the run is refused (exit 1, nothing
  written) instead of using it, because GraphRun must not stop a session it did not create, and
  its static settings (master, UI) and the stage report depend on a session of its own.
- **Staging:** every table, report and the run manifest are written under
  `{graph root}/_work/run=run-<uuid>/staging/<path relative to {root}/graph/>`.
- **Run manifest:** a core `RunManifest`, `stage` `spark-graph`, `codeVersion`
  `scholarchain-spark/s6` (from work order S6), `inputs` = every input folder read (`RunInput` of its source and
  snapshot), `parentRunIds` = the Hadoop and entity-resolution runs, `policyVersions` = `graph`,
  `graph-layout`, `run-complete` and the expected `er.*` versions, `parameters` = the
  configuration (`config.*`), the arguments (`arg.*`), the window plan (`windows.min-year`,
  `windows.max-year` (the data-derived outer bounds of dated resolved works), `windows.comparison`,
  `windows.headline`, `windows.query` (or `off`/`none`), `windows.omitted`), and
  `data.undated-resolved-works`, and from S3 `components.iterations`, `paths.benchmark-pairs.mode`
  (`default` or `file`), `paths.benchmark-pairs.sha256` (of the file's UTF-8 text, or `none`) and
  `paths.benchmark-pairs.count`. It is validated by the core validator before it is written. It is
  written once the bounds are known (after job 1), not at run start, because the bounds are part
  of it.
- **Publish:** each staged folder is renamed to its `GraphLayout` folder (refusing an existing
  target), the run folder last.
- **Marker:** `_RUN_COMPLETE.json` (core `RunCompletion.build`, stage `spark-graph`), listing every
  file under a folder with the segment `run=run-<uuid>` relative to `{root}/graph/`
  (`GraphLayout.markerBase`, `markerRelativePath`), is written to the work folder and renamed into
  the run folder: the last write. Then the run's work folder is removed (the empty `_work/` parent
  stays).
- **Failure before publication:** on every failure after the SparkSession starts and before the
  first rename (an invalid input line, a job error, a rejected violation record, an invalid run
  manifest, a failed report write), the session is stopped and the run's work folder
  `{root}/_work/run=run-<uuid>/` (checkpoints and staging) is removed, best effort. A failed
  removal is printed to standard error and added to the failure messages. Residue: none, except
  the empty `{root}/_work/` parent, or the work folder when its removal failed. Recovery: rerun
  with the same run ID; if the removal failed, remove that one work folder first (a human step;
  the run refuses to start while it exists).
- **Failure during publication:** the work folder is kept, and folders already renamed into
  `{root}/graph/` stay, without a marker. They are never read (no marker). Recovery: rerun with a
  new graph run ID; the incomplete run's folders are removed by the human.
- **Local file system and HDFS:** directory rename is atomic per folder; a crash leaves either a
  staged folder or a published folder, and a run without a marker is incomplete by the §6.4 reader
  rule.
- **S3 (`s3a://`):** rename is a copy and delete per object, not atomic. Completeness rests on the
  marker alone: it is the last object written, and readers refuse a run without a valid,
  verifying marker. A failed run can leave published folders without a marker; they are never
  read and the run ID is never reused. (On EMR, the S3A committers stage task output; this
  publication step only moves complete job outputs.)
- **Checksum side files (local only):** Hadoop's local `ChecksumFileSystem` writes a hidden
  `.<name>.crc` beside each file. The marker lists files as the Hadoop FileSystem API lists them,
  which hides those side files; so a reader verifies a local run through the Hadoop FileSystem API
  (a raw directory walk sees the `.crc` files as extra). The marker itself is written through the
  raw file system, so it has no side file. S3 and HDFS have no `.crc` side files.

- **Reproducibility limit:** Spark names Parquet part files with a random UUID per write
  (`part-NNNNN-<uuid>-c000.snappy.parquet`), so two runs of the same inputs with the same
  configuration produce the same rows in the same files and order, but different file names, and
  so different marker entries (paths) and a different marker. Compare reruns by content (rows,
  counters), not by marker. The unresolved-mentions report files have stable names
  (`part-NNNNN.jsonl.gz`).

## 8. Driver-side actions in main code (every `collect`, `take`, `count`)

| Where | Action | Bound |
|---|---|---|
| `Readers.read` | `parsed.count()`, `bad.count()` | scalars |
| `Readers.read` | `bad.take(InvalidSampleLimit)` | at most 5 strings |
| `OutputRows.check` | `bad.count()` | scalar |
| `Integrity.endpoints` | `bad.count()` | scalar |
| `CanonicalGraphJob.run` | `count()` per node table, per kept edge table, `violationRejects`, undated works, duplicate mentions, unresolved mentions | scalars |
| `CanonicalGraphJob.run` | `wInfo.agg(min, max).head()` | one row of two integers |
| `CanonicalGraphJob.countBy` | `groupBy(column).count().collect()` | one row per identity status or violation code (enum-like) |
| `Files.renameSuffix` (unresolved-mentions report) | `listStatus` of one folder | one entry per output partition (`shuffle-partitions`) |
| `CoauthorshipJob.run` | `OutputRows.check` counts (3 per window); per window `count()` of candidates, undated-only candidates, edges, truncated edges, ambiguous edges, failed builds; `pairs.*` counts; duplicated-slot count | scalars |
| `CollaborationMetricsJob.run` | per window `count()` of researchers, invalid records, researchers with ambiguous links, truncated max-team lists, positional breaches; `map(...).fold(0L)(_ + _)` of `ambiguousCoauthorLinks` | scalars |
| `CollaborationStage.run` | `groupBy("code").count().collect()` | one row per violation code (enum-like) |
| `CollaborationStage.run` | `rejects.count()` | scalar |
| `CoauthorshipJob.run` | `pairs.workInfoMissing` count | scalar |
| `CollaborationMetricsJob.run` | `noInfo.count()`; per window `statusMissing` count | scalars |
| `ComponentsJob.propagate` | per iteration one `count()` of changed labels | scalar |
| `ComponentsJob.run` | per-window statistics `collect()` | one row per window (at most 5) |
| `ComponentsJob.run` | `OutputRows.check` counts | scalars |
| `PathsJob.search` | `frontier.count()` per hop; `nextVisited.count()` per hop that is not checkpointed (materializes the new visited table before the previous one is unpersisted); `truncated.count()` once | scalars (the driver sees only counts) |
| `PathsJob.defaultQueries` | top researchers `collect()`, other components `collect()` (rank windows, `rank <= 5` and `rank <= 3`) | at most 5 and 3 rows per window (at most 5 windows) |
| `PathsJob.benchmark` | membership of the benchmark researchers `collect()` | at most 2 × pairs × windows rows (pairs <= 10000, sources <= `max-sources`) |
| `PathsJob.benchmark` | rebuilt paths `collect()` | one row per answered query (at most pairs × windows plus the reverse sample), each at most H + 1 IDs |
| `PathsJob.benchmark` | hop edges `collect()` | at most queries × H rows |
| `PathsJob.run` | `OutputRows.check` counts; per window estimate counts | scalars |
| `GraphRun.benchmarkPairs` | the benchmark file read on the driver | at most `MaxBenchmarkBytes` (8 MiB), checked from the file size before the file is read (review R-P11-1A F3); then at most `MaxBenchmarkPairs` (10000) pairs |
| `GraphRun.analyticsOutput` | `groupBy("code").count().collect()`, `rejects.count()` | one row per code; scalar |
| `CommunitiesJob.propagate` | per iteration `groupBy("windowLabel").count().collect()` of changed labels | one row per window with a change (at most 5) |
| `CommunitiesJob.split` | `ComponentsJob.propagate`'s per-iteration change `count()` (the connected split) | a scalar |
| `CommunitiesJob.run` | `OutputRows.check` counts (3); per-window split statistics `collect()` (label groups, groups split, parts); per-window statistics `collect()`; cross-community edge counts per window `collect()` | scalars; one row per window (at most 5) each |
| `KcoreJob.decompose` | per iteration one `count()` of changed values | scalar |
| `KcoreJob.run` | `OutputRows.check` count; per-window maximum coreness `collect()` | scalar; one row per window |
| `ResearcherMetricsJob.run` | `OutputRows.check` count; per-window row counts `collect()` | scalar; one row per window |
| `TemporalJob.coverage` | `agg(...).head()` of dated works per comparison window | one row of at most 5 longs |
| `TemporalJob.run` | `OutputRows.check` count; per-pair row counts `collect()` | scalar; one row per window pair (at most 2) |
| `TemporalJob.membership` | `OutputRows.check` count; per (pair, measure) row counts `collect()`; per-pair absent counts `collect()` | scalar; at most 2 × 4 rows; at most 2 rows |
| `SummariesJob.run` | `built.filter(isLeft).count()`; `OutputRows.check` count; per (subject type, window) counts `collect()` | scalars; at most 5 × 5 rows |
| `SummariesJob.build` | `orderBy(W).limit(5)` (top researchers for work summaries) | an executor-side top-k (TakeOrderedAndProject), not a driver collect |
| `SummariesJob.writeTexts` | `long.count()` (texts written inside executors) | scalar |
| `GraphRun.contextOutput` | `groupBy("code").count().collect()`, `rejects.count()` | one row per code; scalar |
| `ExportJob.parquetRecords` | `groupBy(input_file_name()).count().collect()` | one row per Parquet file of one table (at most `shuffle-partitions`) |
| `ExportJob.writeCsv` | `Files.fileNames` of one CSV folder | one entry per output partition |
| `ExportJob.run` | `Files.listRecursive` and `Files.measure` of each staged table folder (streamed SHA-256); `ExportJob.csvMeasure` of each CSV file (SHA-256, bytes and RFC 4180 rows in one streamed pass) | one entry per output file; file contents are streamed in 64 KiB chunks, never held |
| `GraphRun.stageOutputs` | `getPersistentRDDs.keySet` before job 9 and after the release of jobs 9 and 10 (`context.cache.leftoverAfterRelease`, `GraphRun.leftoverPersisted`) | a driver-side map of RDD IDs; no Spark job |

The benchmark path evidence of job 5 is built on the driver from the bounded results above, then
parallelized and validated by the core validator inside executors (`OutputRows.check`).

**Serial driver cost of job 11 (review R-S5 finding 9).** The load manifests are measured on the
driver, one file after another: each Neptune CSV file is read once (hash, size and row count in one
pass, `csvMeasure`; S5 read it twice), and each Parquet file is read once for its hash
(`Files.measure`), after one Spark job per table counts its rows by file (`parquetRecords`). The
cost is linear in the bytes of the run's output and is not parallel: at S5 scale (605 Parquet
files and 80 CSV files, a few hundred MB) it is seconds; at EMR scale, with tens of GB of output on
S3, it is one sequential S3 read of every output byte from the driver and can take minutes to tens
of minutes (unmeasured). The marker listing (§7) reads the same files once more for its own hashes.
If this matters on EMR, the hashing can move into executors (one task per file) without changing
the manifest format; that is not done.

## 8a. Job 2: temporal weighted coauthorship graph (README :1272-1278; §4.3-§4.5, D6-3, §5.16)

Code: `CoauthorshipJob`, run with job 3 by `CollaborationStage`.

### 8a.1 Inputs and windows

- Hadoop `mention-pair-candidates` (`MentionPairCandidate` v1); entity-resolution `authorships`
  (`AuthorshipRecord` v1: mention → researcher and resolved work); Hadoop `mention-authorships`
  (`MentionAuthorship` v1: source work and `authorCount`, for the slot evidence); job 1's work info
  (resolved work → year by core `ResolvedWorkYear`, `teamSize`, members, origins). The pair's year is
  always the resolved work's `ResolvedWorkYear` year, never the pair's source year (R-C1C2 F4).
- **Windows:** `TimeWindow.defaults(minYear, maxYear)` over the dated resolved works (job 1): the
  comparison windows kept, the headline window, and the query window when
  `windows.query-window` is on; a label is computed once (`CollaborationStage.windowsOf`). The run
  manifest records them as `windows.computed`. When the input has no dated resolved work, no window
  exists and jobs 2 and 3 write only the unwindowed violations.
- **One pass for every window:** each contribution (one researcher pair on one resolved work, from
  one mention pair) is expanded inside executors to every window that contains its year (an
  undated contribution to every window) and grouped once by (window, pair). No window is
  recomputed from scratch.

### 8a.2 Steps

1. Each pair's two mentions are left-joined to the authorships (two joins on `mentionId`). A
   mention without an authorship gives a `PAIR_MENTION_UNMAPPED` violation (open code set; counter
   `pairs.unmapped`); two mentions resolving to different works give `PAIR_WORK_MISMATCH`
   (`pairs.workMismatch`). Neither gives a link. Both are expected 0 on Phase 5 output, except
   that a position without an authorship (an unresolved mention that Phase 5 did not keep) is
   counted, never dropped silently.
   A pair whose two mentions resolve to one work that has **no work-info row** (job 1) is neither
   dated nor undated (review R-S2 F2): it is counted (`pairs.workInfoMissing`), gives no link and
   no undated contribution, and the work gets one `WORK_INFO_MISSING` violation (job 3). Expected 0:
   job 1 builds a work-info row for every resolved work.
2. Core `Pairs.canonical` orders the two researchers; equal researchers (identity resolution put
   two positions of one record on one researcher) are a self-pair, dropped and counted
   (`pairs.selfPairs`). The rest are `pairs.mapped`.
3. Per (window, pair), core `PairConsolidation.candidate` per contribution (with the
   contribution's provenance) and core `merge` over all of them, in byte-wise work order (the merge
   is commutative, associative and idempotent). The same resolved work from several source records
   (DBLP and OpenAlex) is one work ID and counts once. An undated work stays in
   `undatedWorkIds` (§4.4).
4. A candidate with at least one dated work becomes a `CoauthorEdge` through core
   `PairConsolidation.toEdge` (window years, policy `spark-graph-v1`, `maxListedWorks` 20) and a
   `COAUTHORED_WITH` `GraphEdge` (`ge1:`, evidence the `ce1:`, properties of §5.2 and §5.16:
   `jointPublicationCount`, `firstCollaborationYear`, `lastCollaborationYear`, `supportingWorkIds`
   (the listed IDs, space-separated), `supportingWorksRef` (when truncated), `windowLabel`,
   `ambiguousWorkCount`, `excludedUndatedWorkCount`). A candidate with only undated works gives no
   edge (§4.4 rule 4) and is counted (`coauthorship.<window>.undatedOnlyCandidates`).
5. Every record is validated inside executors (`OutputRows.check`; core `CoauthorPairCandidate`,
   `CoauthorEdge`, `GraphEdge` plus `coauthoredWithPhase6Errors`). A failed merge or `toEdge`, or a
   record that fails validation, is an `OUTPUT_RECORD_INVALID` violation, is never written, and is
   counted in `coauthorship.<window>.invalidRecords`.

### 8a.3 Supporting-works pointer

When an edge has more than 20 works, `workIdsComplete` is false and `supportingWorksRef` is the
absolute URI of that window's candidate table
`{graph root}/graph/edges/type=coauthor-candidates/window=<label>/run=run-<uuid>/` (the published
`GraphLayout` folder, so the pointer is stable once the run is complete). That table holds the core
`CoauthorPairCandidate` record of every pair of the window (the input of `toEdge`: the window's
dated works plus the pair's undated works), so the full list of an edge is the `workIds` of the row
with the edge's (`researcherA`, `researcherB`). The pointer names the table, not the row; the row
key is the edge's researcher pair. The candidate table uses a core record, so no new schema is
introduced.

### 8a.4 Duplicated slots (D6-3)

- A slot is (resolved work, author position) of an authorship. Authorships are left-joined to
  `mention-authorships` on `mentionId` (for `sourceWorkId` and `authorCount`) and grouped by
  (`workId`, `position`). Every slot held by two or more researchers gives one
  `DUPLICATE_SLOT_SPLIT_IDENTITY` violation (window `all`): `entityIds` the researchers and their
  mentions on the slot, `detail` the slot, researchers, mentions and every source record with its
  `authorCount`; provenance the researchers, mentions and authorships. Counter
  `slots.duplicated`. Nothing is merged or dropped.
- **Links and ambiguity:** links (r, x, k) in both directions are joined to the slots x holds on k
  and grouped by (r, k, position). For each group of more than one partner, (size − 1) is added to
  r's `ambiguousLinks` on k (job 3 sums them per window), and each partner in it flags the link.
  An edge's `ambiguousWorkCount` = its dated works in the window on which either side's partner is
  in such a group (so it lies in 0..`jointPublicationCount`). A partner holding several positions
  on k falls in several groups (the §5.14 limit).
- No pair of researchers that share a slot becomes an edge through that slot: edges come only
  from mention pairs inside one source record, and one record has one mention per position.
- `UNDATED_WORK_EXCLUDED`: one violation (window `all`) per undated resolved work (§4.4, §5.13);
  the excluded count is on every edge and metric.

### 8a.5 Outputs (Parquet per §6.7, schema version 1)

| Table | Path under `{graph root}/graph/` | Record | Sort |
|---|---|---|---|
| Coauthor edges | `edges/type=coauthor-edge/window=<w>/run=run-<uuid>/` | core `CoauthorEdge` | `edgeId` |
| `COAUTHORED_WITH` | `edges/type=coauthored-with/window=<w>/…` | core `GraphEdge` | `edgeId` |
| Supporting works | `edges/type=coauthor-candidates/window=<w>/…` | core `CoauthorPairCandidate` | `researcherA`, `researcherB` |
| Violations of jobs 2 and 3 | `integrity-violations/type=coauthorship/window=<w or all>/…` | core `IntegrityViolation` | `code`, `detail` |

Provenance: a candidate and its `CoauthorEdge` cite the `mp1:` mention pairs and the `au1:`
authorships of both mentions (sorted, distinct), with upstream the authorships' snapshots, the
entity-resolution run and the Hadoop run. The `COAUTHORED_WITH` edge adds its `ce1:`.

### 8a.6 Partitioning, joins, caching, shuffles

- Shuffles: (1) two left joins of the pairs on `mentionA`/`mentionB`; (2) a left join on the
  resolved work for its year; (3) `distinct` of the slot holders and of the links, the join of
  links to holders on (`workId`, `x`) and the group by (r, `workId`, `position`); (4) the group by
  (r, `workId`) of the ambiguity counts; (5) the join of the flags to the contributions on (`a`,
  `b`, `workId`); (6) the group by (`windowLabel`, `a`, `b`); (7) the slot group by (`workId`,
  `position`) after a join on `mentionId`; (8) the write repartition of each table.
- No join is forced to broadcast; the adaptive planner may broadcast small sides. The window list
  (at most 5 entries) is captured in the executor closure, not joined.
- Persisted (`MEMORY_AND_DISK`): the mapped pairs, the canonical contributions, the ambiguous
  groups, the work ambiguity, the built groups, the duplicated-slot violations and every checked
  record RDD (each is read by more than one action).
- No checkpoint (not iterative). Driver memory: counters only (§8).
- **Counters:** `pairs.mapped`, `pairs.selfPairs`, `pairs.unmapped`, `pairs.workMismatch`,
  `slots.duplicated`; per window `coauthorship.<w>.candidates`, `.undatedOnlyCandidates`, `.edges`,
  `.truncatedEdges`, `.ambiguousEdges`, `.invalidRecords`; `coauthorship.violations.<code>` for
  every code of the stage and `coauthorship.violations.rejectedByValidator` (a value above 0 fails
  the run before anything is staged, like job 1's).

### 8a.7 Invariants (tested)

No self-edge (self-pairs dropped; `Pairs` rejects equal IDs); canonical, symmetric pairs (one edge
per unordered pair per window); every edge validates; `jointPublicationCount` = distinct dated works
in the window; `pairs.mapped + pairs.selfPairs + pairs.unmapped + pairs.workMismatch +
pairs.workInfoMissing` = the pairs read; outputs identical with 2 and 8 shuffle partitions.

### 8a.8 Internal edge types and loaders (review R-S2 F4, ruling O8)

`edges/type=coauthor-edge/` (core `CoauthorEdge`) and `edges/type=coauthor-candidates/` (core
`CoauthorPairCandidate`) are published tables of the run (the candidate table is the target of
`supportingWorksRef`), but they are **not graph edges**: loaders and the Neptune CSV export (S5)
exclude these two edge types and load only `GraphEdge` tables (`coauthored-with` and the job 1 edge
types). The `ce1:` IDs stay resolvable through the `coauthor-edge` table (S3 storage, not Neptune).

## 8b. Job 3: collaboration breadth and team size (README :1280-1289; §5.14 D6-2, D6-3)

Code: `CollaborationMetricsJob`.

- **Definitions (D6-2), per researcher r and window w:** works(r, w) = the dated resolved works
  with a year in w on which r has an authorship (one row per (r, work), whatever the number of r's
  mentions on it). `teamSize` = job 1's work `teamSize`, the maximum `MentionAuthorship.authorCount`
  over the work's source records (positions, resolved or not). P = |works|; T = Σ (teamSize − 1);
  A = T / P; M = max (teamSize − 1) with `maxTeamWorkIds` the works attaining it (sorted, at most
  20; `maxTeamWorkIdsComplete`; `maxTeamWorksRef` when truncated); C = the number of r's
  `COAUTHORED_WITH` partners in w (job 2's written edges); W = Σ of their
  `jointPublicationCount`; `excludedUndatedWorkCount` = r's undated works; `ambiguousCoauthorLinks`
  = the sum of job 2's per-work D6-3 counts over works(r, w); `identityStatus` from job 1.
- **C and W come from the `COAUTHORED_WITH` graph edges** (review R-S2 F3, D6-2): job 2 projects
  every window's validated `COAUTHORED_WITH` `GraphEdge` rows to (`windowLabel`, `fromId`, `toId`,
  `jointPublicationCount` (the property, as a long), `edgeId`), and jobs 3, 4 and 5 read that
  projection. Until S2 the projection came from the `CoauthorEdge` rows; the two are equal because
  each `COAUTHORED_WITH` edge is built from exactly one `CoauthorEdge` (same pair, same window, its
  `ce1:` as evidence, the same `jointPublicationCount`) and both validate; the graph edge is now the
  source so that a `CoauthorEdge` whose graph edge failed validation cannot count.
- **Missing inputs are counted, never errors (review R-S2 F1, F2):** a researcher of an authorship
  with no identity status in job 1's output gives one `RESEARCHER_STATUS_MISSING` violation per
  (researcher, window) with the window's label (`metrics.<w>.statusMissing`) and no metrics row; a
  resolved work of an authorship with no work-info row gives one `WORK_INFO_MISSING` violation
  (window `all`, `entityIds` the work and its researchers; `metrics.workInfoMissing`) and counts in
  no window and not as undated. Both are open codes (§5.15) and expected 0.
- A researcher with no dated work in w has no row in w (P >= 1 is a hard rule).
- **Hard invariants (core validator):** each row is built as a core `ResearcherMetricsV2` and
  validated inside executors (C ≤ W, A ≤ M, P ≥ 1, M ≤ T, A = T / P, and the rest of §5.14). Job 3
  does not yet know `componentId`; the record it validates carries the researcher's own ID as a
  syntactically valid placeholder, which is not written. A row that fails is an
  `OUTPUT_RECORD_INVALID` violation and is not written (`metrics.<w>.invalid`).
- **Counted diagnostic:** `W − ambiguousCoauthorLinks > T` (core `positionalBoundHolds` false)
  gives a `WEIGHTED_DEGREE_EXCEEDS_POSITIONAL` violation with the window's label
  (`metrics.<w>.positionalBoundBreaches`); it never fails the run.
- **Partial table, final assembly later:** `componentId`, community, bridge and coreness come from
  jobs 4 to 8 (S3, S4). Job 3 writes its fields to a spark-owned intermediate table inside the run
  folder, `run=run-<uuid>/intermediate/researcher-collaboration-partial/window=<w>/` (Parquet,
  `CollaborationMetricsJob.PartialSchema`: the v2 fields job 3 fills, with v2 provenance). The
  final core `ResearcherMetricsV2` table (`metrics/type=researcher-collaboration/window=<w>/`) is
  assembled from it after jobs 4 to 8, in S4 or S5. The partial table is not a core contract and
  is not for loading.
- **Max-team pointer:** when more than 20 works attain M, `maxTeamWorksRef` is the absolute URI of
  `run=run-<uuid>/intermediate/max-team-works/window=<w>/` (published location), which lists
  (`researcherId`, `windowLabel`, `workId`) for every work attaining M of every truncated
  researcher. **This table is a permanent part of the published run** (orchestrator ruling O8): the
  pointer resolves to it, so it is listed in the marker and in the `S3` load manifest (§8k,
  schema name `spark:MaxTeamWorks` version 1), and never removed. It is written before job 11
  (review R-S5 finding 4). Its folder name `intermediate/` is kept for path compatibility with the
  S2 run only; the table is not intermediate. Only the partial metrics table is intermediate
  (replaced by the final `ResearcherMetricsV2` table).
- **Shuffles:** a group by (r, work) of the authorships; a join to the work years on `workId`;
  the per-window expansion (executor flatMap); a join to the work ambiguity on (r, `workId`); a
  group by (r, window); the edge statistics group by (r, window); three left joins on r (and
  window); the write repartition. Persisted: the (r, work) table and the built results.
- **Counters:** per window `metrics.<w>.researchers`, `.invalid`, `.ambiguousCoauthorLinks`,
  `.researchersWithAmbiguousLinks`, `.maxTeamTruncated`, `.positionalBoundBreaches`,
  `.statusMissing`; `metrics.workInfoMissing`.
- **Tables and schema versions (README :2251-2264, review R-S2 F6):** inputs: entity-resolution
  `authorships` (`AuthorshipRecord` v1), job 1's work info (resolved work → `ResolvedWorkYear`
  year, `teamSize`), job 1's identity status, job 2's `COAUTHORED_WITH` projection and per-work D6-3
  counts. Outputs: `intermediate/researcher-collaboration-partial/window=<w>/` (spark-owned
  `PartialSchema`: the v2 fields, with provenance `schemaVersion` 2),
  `intermediate/max-team-works/window=<w>/` (spark-owned `MaxTeamWorksSchema`, permanent, see
  above), and violations in
  `integrity-violations/type=coauthorship/` (core `IntegrityViolation` v1). Window: every window of
  the run (§8a.1), one row per (researcher, window).
- **Partitioning:** written with `repartition(shuffle-partitions, researcherId)` and sorted by
  (`researcherId`, `windowLabel`) (`workId` for the max-team table); no partition columns inside a
  table (the layout folder is the partition); no `coalesce`.
- **Broadcast:** none forced. The window list (at most 5) and the max-team pointer map are captured
  in the executor closure. The adaptive planner may broadcast the small status or edge-statistics
  side; no side is assumed to fit in memory.
- **Checkpoints:** none (not iterative).
- **Driver memory:** only the scalar counters of §8; no researcher, work or edge row reaches the
  driver.
- **Provenance:** `sourceRecordIds` = the researcher and the `au1:` authorships of works(r, w);
  upstream their snapshots, the entity-resolution run and the Hadoop run; schema version 2.

## 8c. Job 4: connected components (README :1291-1294; §5.15; work order S3)

Code: `ComponentsJob`.

- **Inputs:** the vertices of each window = job 3's researchers of the window (a researcher with a
  dated work in the window; one with no edge is a singleton component) plus every edge endpoint;
  the edges = job 2's `COAUTHORED_WITH` projection (§8b), in both directions. Every window of the
  run is computed in one loop: the window label is part of every key.
- **Method:** distributed iterative smallest-label propagation. Every vertex starts with its own
  ID; each iteration joins the labels to the adjacency list on (`windowLabel`, `v`), sends each
  label to the neighbour, and keeps the minimum per vertex (`min` on strings compares unsigned
  bytes, which is byte-wise UTF-8 order). It stops after the first iteration in which no label
  changes (the driver sees one `count()` of changed labels per iteration). The final label is the
  smallest member ID of the component, so `componentId` = the smallest member and a singleton is
  named by itself. The large-star/small-star variant was not needed: on the sample the iteration
  count is bounded by the component diameter (+1).
- **Iteration cap:** `components.max-iterations` (default 100). When it is reached and a label
  still changed, the run fails (exit 1, `connected components did not converge within N
  iterations`) before anything is staged. The run manifest records `components.iterations`.
- **Partitioning and checkpoints:** the adjacency list is repartitioned by (`windowLabel`, `v`)
  and persisted; the label table is repartitioned by (`windowLabel`, `v`) every iteration. Every
  `checkpoint-interval` iterations the label table is checkpointed (reliable checkpoint, eager) to
  `{graph root}/_work/run=run-<uuid>/checkpoints`, which is removed after the run succeeds; in the
  other iterations it is rebuilt from its RDD (`ComponentsJob.cut`) and persisted. The rebuild cuts
  the logical plan: each iteration refers to the previous label table several times, and without
  the cut the Catalyst plan grows exponentially (observed during S3 development: an
  `OutOfMemoryError` in the job 5 test of a 5-hop path). The cost is that Spark forgets the hash partitioning, so the next join
  re-shuffles the labels.
- **Outputs (schema version 1, Parquet per §6.7):** `metrics/type=components/window=<w>/` (core
  `ComponentMembership`: `componentId`, `componentSize`, `isLargest`; key `researcherId`) and
  `metrics/type=component-summary/window=<w>/` (core `ComponentSummary`, one row per window: the
  researchers, components, largest size and fraction, singletons). `isLargest` marks the component
  of the largest size, ties broken by the smallest `componentId`.
- **Provenance:** a membership row cites the researcher and its incident `ge1:` edges of the
  window, **at most the first 20 in byte-wise order** (review R-S3 F6;
  `ComponentsJob.ProvenanceEdgeCap`, shared with jobs 6 to 8). The full list is the researcher's
  `COAUTHORED_WITH` edges of that window (`edges/type=coauthored-with/window=<w>/`, rows whose
  `fromId` or `toId` is the researcher), so a hub row stays small and its provenance still
  resolves. A summary cites the run and the largest component's ID. Upstream: the
  entity-resolution and Hadoop runs.
- **Summary counts (review R-S3 F7):** the summary describes the labelled graph: a membership row
  that fails the core validator is counted in `components.invalidRecords` and not written, but
  its researcher still counts in the window's `researchers`, `components` and sizes (tested).
- **Cache:** the adjacency list of the propagation is unpersisted once the loop ends (review R-S3
  F1); each iteration unpersists the previous label table.
- **Shuffles:** per iteration the join on (`windowLabel`, `v`), the group by (`windowLabel`, `v`)
  and the change-count join; after convergence the group by (`windowLabel`, `label`) (sizes), two
  group bys and a join for the largest component, the incident edges grouped by (`windowLabel`,
  `v`), the joins of labels to sizes, largest and edges, and the write repartition.
- **Broadcast and driver memory:** nothing forced to broadcast. The driver holds one row per window
  (the summary statistics, at most 5) and scalar counters.
- **Counters:** `components.iterations`, `components.invalidRecords`, per window
  `components.<w>.researchers`, `.components`, `.largest`, `.singletons`.
- **Invariants (tested):** every vertex of a window has exactly one row; `componentId` <=
  `researcherId`; sizes sum to the window's researchers; a singleton is named by itself; outputs
  identical with 2 and 8 shuffle partitions; a component with no edge in a window does not join
  another one through an edge of a different window.

## 8d. Job 5: connectivity and path support (README :1296-1300; §3.5 `pe1:`, §5.15; DP-6)

Code: `PathsJob`.

### 8d.1 Benchmark pairs

- `paths.benchmark-pairs` = an absolute URI: a **benchmark-pairs file** (spark-owned format): one
  query per line, `<source researcher ID> <target researcher ID>` separated by white space; blank
  lines and lines starting with `#` are ignored; duplicates are dropped; every ID must be an `r1:` or
  `sr1:` ID; at most 8 MiB (`PathsJob.MaxBenchmarkBytes`; the size is checked before the file is
  read, so a larger file never reaches driver memory, review R-P11-1A F3), at most 10000 pairs and
  at most `paths.max-sources` distinct sources, otherwise the run
  fails (exit 1) before job 4 and nothing is published. The SHA-256 of the file's UTF-8 text is recorded in the
  run manifest (`paths.benchmark-pairs.sha256`); the file is versioned by that hash.
- The file is read and validated **before input discovery and before any Spark work** (review
  R-S3 F8): an unreadable or invalid file fails the run (exit 1) with nothing written.
- A file's pairs are answered in **every window** of the run.
- `paths.benchmark-pairs` = `default`: the deterministic default of DP-6, **chosen per window**
  (orchestrator ruling O10, which interprets the approved job 5 strategy, whose window was not
  specified; reversible by the human), computed after job 4 (`PathsJob.defaultQueries`). For each
  window of the run, in run order:
  - the top 5 researchers by that window's W_r (job 3's `weightedDegree`; ties by smallest ID)
    inside that window's largest component, all pairs (i < j in rank order);
  - 3 cross-component pairs: from the window's top researcher to the window's 3 largest other
    components (by size, then smallest ID; the target is the component's ID, its smallest
    member);
  - 1 self-pair (the window's top researcher);
  - 1 unknown researcher (`PathsJob.UnknownResearcher`, a valid `sr1:` ID anchored on a mention
    of a source record that does not exist, to the window's top researcher).
  - Each window's queries are answered **in that window only**, so every window gets informative
    pairs (S3 took them from the headline window only, so the other windows got only
    `UNKNOWN_RESEARCHER`). A window with no researcher gets no query.
  - At most `paths.max-sources` distinct sources in all: windows are added in run order, and a
    window whose sources would exceed the limit is skipped whole (run manifest
    `paths.benchmark-skipped-windows`; `none` when none). A window adds at most 5 sources (4 ranked
    researchers and the shared unknown ID), so 5 windows need at most 21 and the default limit of 50
    never skips on the D6-4 windows.
  - The run manifest records `paths.benchmark-pairs.count` (distinct pairs) and
    `paths.benchmark-queries.count` (window and pair queries).
- **`UNKNOWN_RESEARCHER` covers two cases:** an ID that is not a researcher at all (the default
  unknown ID, or a typo in a file) and a real researcher who is **not active in this window** (no
  dated work in it, hence no node). The record does not tell them apart; a reader can look the ID up
  in `nodes/type=researcher/window=all/`.

### 8d.2 Per window and pair

1. **Component check first** (no search): a source or target that is not a researcher node of the
   window gives `UNKNOWN_RESEARCHER`; a self-pair gives `SAME_RESEARCHER` (0 hops, the researcher,
   count 1); different components give `NO_PATH_DIFFERENT_COMPONENT`.
2. **Multi-source breadth-first search** (`PathsJob.search`) for the remaining pairs, all windows
   at once: visited state (`windowLabel`, `source`, `v`, `hops`, `parent`, `cnt`); each hop joins
   the frontier to the adjacency list, removes the vertices already visited from that source (anti
   join), and groups by (`windowLabel`, `source`, `v`): `parent` = the smallest researcher ID,
   `cnt` = the sum over the parents at the previous hop, capped at 10^6 (`shortestPathCount`). A
   source stops when all its targets are reached, at `paths.max-hops` (H), or when its frontier is
   empty. The driver sees only one frontier count per hop. Adjacency persisted and partitioned by
   (`windowLabel`, `from`); visited partitioned by (`windowLabel`, `v`) and checkpointed every 3
   hops (rebuilt from its RDD and persisted otherwise, as in job 4).
3. **Path rebuild:** the found (source, target) rows are joined back through the parent pointers,
   at most H joins over at most |queries| rows, giving the path from source to target. Each hop's
   `COAUTHORED_WITH` `ge1:` edge ID of the window is attached (a semi join of the hop keys to the
   window's edge projection; only `ge1:` IDs, never `ce1:`, R-C1C2 F6).
4. **Records:** core `PathEvidence`, `pathId` by core `StableIds.pathEvidence` (`pe1:`, with
   `maxHops` = H, §3.5), status `FOUND` or `NOT_FOUND_WITHIN_H` for searched pairs, `tieBreak`
   `smallest-parent-researcher-id`. Built on the driver from the bounded results (§8), validated by
   the core validator inside executors, written to `path-evidence/type=path-evidence/window=<w>/`
   (key `pathId`). Provenance cites the source, target, path researchers, edge IDs and the
   component IDs used by the check.

### 8d.3 Path-length estimate (an estimate, not an exact value)

For each component of each window with at least `paths.min-component-size` members, the
`paths.sampled-sources` (k) members with the smallest `sha256(seed + researcherId)` (Spark `sha2`
of the decimal seed concatenated with the ID; ties by ID; `paths.sample-seed`) are searched with
`paths.estimate-max-hops` (no targets). The hop histogram is a `groupBy` (window, component, hops)
of the visited rows with hops >= 1 (reached non-self pairs, ordered from a sampled source).
Average path length = Σ h·n_h / Σ n_h; effective diameter = the smallest h whose cumulative share
is >= 0.9 (compared exactly as 10·cumulative >= 9·total). `truncated` is true when a sampled
source still had a frontier at the hop cap (conservative: that frontier may already hold the last
members, so a component reached exactly at the cap is also marked truncated). Output: core `PathLengthEstimate` in
`metrics/type=path-length/window=<w>/` (key `componentId`), with `seed`, `maxHops` and
`sampledSources` stored; provenance cites the component and its sampled sources. With k >= the
component size the estimate is the exact average over ordered pairs (tested).

### 8d.4 Invariants, violations and counters

- Consecutive researchers on a path are joined by an edge of that window: each hop must find its
  `ge1:` edge; a hop without one gives `PATH_HOP_WITHOUT_EDGE` (open code, expected 0) and the
  record then fails the core rule "one edge ID per hop" and is not written.
- hops = |researcherIds| − 1 <= H, `shortestPathCount` >= 1, both ends in one component (by the
  component check), no repeated researcher: core validator.
- **Distance symmetry on a sample:** for every searched pair (s, t) whose target t is itself a
  searched source in that window, the reverse query (t, s) is added internally (not written); s → t
  and t → s must have equal hop counts, otherwise `PATH_DISTANCE_ASYMMETRIC` (open code, expected 0).
  In the default benchmark the top-5 pairs are this sample (`paths.symmetryChecked`).
- Violations of jobs 4 and 5 are validated together and written to
  `integrity-violations/type=graph-analytics/window=<w or all>/`; a rejected violation
  (`analytics.violations.rejectedByValidator` > 0) fails the run like jobs 1 to 3.
- **Counters:** `paths.benchmarkPairs` (distinct pairs), `paths.benchmarkQueries` (window and pair
  queries), `paths.hopsRun` (only when a search ran),
  `paths.symmetryChecked`, `paths.invalidRecords`, per window `paths.<w>.<STATUS>` for every
  `PathStatus`; `pathLength.hopsRun`, `pathLength.invalidRecords`, per window
  `pathLength.<w>.components`, `.truncated`; `analytics.violations.<code>` for
  `PATH_DISTANCE_ASYMMETRIC`, `PATH_HOP_WITHOUT_EDGE`, `OUTPUT_RECORD_INVALID`, and
  `analytics.violations.rejectedByValidator`.
- **Tested** against a single-machine breadth-first search written in the test (random 30-node
  graphs, fixed seeds: distance, count and smallest-parent path), and identical with 2 and 8
  shuffle partitions.
- **Driver memory:** the benchmark results (at most queries × (H + 1) IDs), the benchmark
  researchers' component IDs, and scalars. The estimate searches never reach the driver except as
  frontier counts.

### 8d.5 Tables, partitioning, joins, caching and shuffles (README :2251-2264; review R-S3 F4)

- **Input tables:** job 2's `COAUTHORED_WITH` projection (`windowLabel`, `researcherA`,
  `researcherB`, `jointPublicationCount`, `edgeId`; from core `GraphEdge` v1 rows, §8b); job 4's
  membership (`windowLabel`, `researcherId`, `componentId`, `componentSize`, `isLargest`; from core
  `ComponentMembership` v1); job 3's partial metrics (`weightedDegree`, spark-owned
  `PartialSchema`) for the default benchmark; the benchmark-pairs file (spark-owned format, §8d.1).
- **Output tables (schema version 1, Parquet per §6.7):**
  `path-evidence/type=path-evidence/window=<w>/` (core `PathEvidence`, key `pathId`),
  `metrics/type=path-length/window=<w>/` (core `PathLengthEstimate`, key `componentId`) and
  violations in `integrity-violations/type=graph-analytics/window=<w or all>/` (core
  `IntegrityViolation` v1, key `code`, then `detail`).
- **Window:** every window of the run; the window label is part of every key, so all windows run
  in one search.
- **Partition columns:** none inside a table (the layout folder is the partition). Each table is
  written with `repartition(shuffle-partitions, key)` and sorted within partitions.
- **Repartition and coalesce:** the adjacency list by (`windowLabel`, `from`), every hop's
  visited table by (`windowLabel`, `v`); no `coalesce`. The benchmark records are parallelized
  into 1 partition (at most 10000 × 5 records, validated there).
- **Join strategies:** sort-merge or shuffled hash joins chosen by the planner on (`windowLabel`,
  `from`) (frontier to adjacency), (`windowLabel`, `source`, `v`) (the anti join against visited),
  (`windowLabel`, `source`) (the semi join to the open sources), (`windowLabel`, `source`, `cur`)
  (the path rebuild, at most H joins), (`windowLabel`, `researcherA`, `researcherB`) (the hop
  edges' semi join).
- **Broadcast assumptions:** none forced. The query table, the hop keys and the open sources are
  small (bounded by the queries) and the adaptive planner may broadcast them; no graph-sized side
  is assumed to fit in memory.
- **Cache and persistence (review R-S3 F1):** the adjacency list and each hop's next, visited and
  frontier tables are persisted (`MEMORY_AND_DISK`). Once a hop's new visited and frontier tables
  are materialized (the frontier count, and a count of the new visited table when it is not
  checkpointed), the previous hop's visited, next and frontier tables are unpersisted. At the end
  of a search at most the adjacency list, the last visited, next and frontier tables and the small
  truncated-source table are cached; `Search.release` unpersists them once the caller has consumed
  the results (the benchmark after its path collect; the estimate after `OutputRows.check` has
  materialized the checked estimates). Job 5's adjacency copy and the estimate's sample are
  unpersisted after the estimates are checked. Tested: after a 10-hop search the persisted RDD
  count is at most 4 above the starting count, and back to it after `release`.
- **Checkpoints:** the visited table every 3 hops (`PathsJob.CheckpointHops`, reliable, eager) to
  `{graph root}/_work/run=run-<uuid>/checkpoints`; otherwise rebuilt from its RDD (plan cut, §8c).
- **Expected shuffle boundaries:** per hop the join to the adjacency list, the anti join, the
  group by (`windowLabel`, `source`, `v`) and the repartition of next and visited; the path
  rebuild joins; the hop-edge semi join; for the estimate also: the **rank window**
  (`row_number` over `partitionBy(windowLabel, componentId)` ordered by the seeded hash) that picks
  the sampled sources, the join of visited rows to the sample on (`windowLabel`, `source`), the
  group bys (window, component, hops) and (window, component), and the joins of the histogram,
  sources and truncation flags on (`windowLabel`, `componentId`). **Skew:** the rank window puts
  every member of one component into one task, so a giant component (on the sample the headline
  window's largest component has 54 researchers; on full DBLP the giant component holds most
  researchers) is sorted by a single task. The cost is one sort of that component's membership
  rows (the member ID and a 64-character hash), which is linear in the component size and spills
  to disk; it does not grow with the edges. If it dominates at scale, the documented alternative is
  to pre-filter each component to the members whose hash falls below a per-component threshold
  before the window (not needed on the sample). The searches themselves are keyed by (`windowLabel`,
  `source`, `v`) and spread across tasks.
- **Driver memory:** as listed in §8 (bounded by the queries and H, never by the graph).
- **Invariants and counters:** §8d.4.

## 8e. Job 6: collaboration communities (README :1302-1304; §5.15; work order S4)

Code: `CommunitiesJob` (with job 7).

- **Input tables:** job 3's researchers per window (`windowLabel`, `researcherId`; a researcher
  with a dated work in the window) plus every edge endpoint; job 2's `COAUTHORED_WITH` projection
  (from core `GraphEdge` v1 rows, §8b), in both directions, with weight w = the edge's
  `jointPublicationCount`.
- **Method (`lpa-weighted-sync-selfvote-v1`; orchestrator ruling O12, review R-S4 finding 1):**
  weighted **synchronous** label propagation with a **self-vote**, then a **connected split**.
  Every window runs in one loop (the window label is part of every key).
  - Every vertex starts with its own ID as label.
  - **Vote:** each iteration, every vertex scores each label by the total weight of its neighbours
    carrying it (Σ w), **plus its own current label weighted by the vertex's heaviest incident edge
    weight** (max w over its edges). The largest score wins; ties go to the smallest label,
    byte-wise (a `row_number` window ordered by score descending, then label). There is no "prefer
    the current label" rule on ties. A vertex without a neighbour keeps its label (a singleton
    keeps its own ID). Without the self-vote (S4's `lpa-weighted-sync-v1`), every bipartite piece
    (a pair, a star, a path, K2,2) swapped labels forever, no real-data window converged, and a
    community could hold researchers who were not coauthors (S4 pinned {Bob, Cat}, who share only
    Ann).
  - **Convergence:** a window has **converged** when an iteration changes none of its labels;
    its `iterations` is then the **last iteration that changed one of its labels** (0 when none
    changed; K2 converges in 1, K2,2 and the 3-path in 2, a 4-leaf star in 2, two 4-cliques joined
    by an edge in 2). The loop stops when every window has converged or after
    `communities.label-propagation-iterations` iterations (the cap; run counter
    `communities.iterationsRun`). A window that still changes at the cap is recorded with
    `converged` false and `iterations` = the cap; **that is not a failure**. Once a window has
    converged its labels do not change in later iterations (the same input gives the same output).
  - **No general convergence proof.** The self-vote removes the two-cycles of the bipartite pieces
    above (each fixture is tested), but synchronous label propagation has no general convergence
    guarantee, so `converged` is still computed and recorded per window (counter, run manifest,
    every membership row and the bridge parameters). A semi-synchronous colouring method (Cordasco
    and Gargano) has a proof but costs about 29 times the shuffles; it was not chosen (O12).
  - **Connected split:** after propagation, each final-label group is split into its connected
    parts: only the edges whose two ends share a final label are kept, and job 4's smallest-label
    component propagation (`ComponentsJob.propagate`) runs over them with every vertex. Each part
    is one community. **No community can be disconnected.** The cap of this propagation is
    `components.max-iterations` (job 4's); reaching it fails the run (exit 1, `community split:
    connected components did not converge …`), as job 4. Tested at job level and at run level
    (`GraphRunS5Suite`, through the test-only `GraphRun.execute(splitMaxIterations = …)` seam:
    job 4 always needs at least as many iterations as the split, so the shared cap cannot reach
    the split alone in a real configuration). The number of label groups split is
    recorded per window (`communities.<w>.splitLabelGroups`, with `.labelGroups` and
    `.splitParts`, and `communities.<w>.split-label-groups` in the run manifest). A split happens
    when propagation stops before a fixed point (tested by forcing the cap to 1 on a star) and
    **also at a fixed point**: on the S4R real-data run every window converged, yet 6 label groups
    in all were disconnected and were split (§10; the same in S5, §9). Without the split they would have been
    disconnected communities.
  - **Community ID:** the smallest member of the connected part (byte-wise), which is the label job
    4's propagation leaves on every member. It is always a member researcher ID (§5.15) and a
    community of one is named by its member. It is **not** the propagation's final label (that
    label can name a vertex outside the part); the §5.15 wording "the final label" is a core text
    item for domain-engineer (R-S4 finding 2, O13).
- **Outputs (schema version 1, Parquet per §6.7):**
  - `metrics/type=communities/window=<w>/`: core `CommunityMembership` per researcher node
    (`communityId`, `communitySize`, `algorithm` `lpa-weighted-sync-selfvote-v1`, the window's
    `iterations` and `converged`); key `researcherId`.
  - `metrics/type=cross-community-edges/window=<w>/`: core `CrossCommunityEdge` per pair of
    communities joined by at least one `COAUTHORED_WITH` edge of the window: (`communityA`,
    `communityB`) the two community IDs in byte-wise order (§4), `jointPublicationCount` = the sum
    of the crossing edges' `jointPublicationCount` (a work with several crossing researcher pairs
    counts once per pair). No ID of its own: the key is (`windowLabel`, `communityA`, `communityB`,
    `policyVersion`), R-C1C2 F1. It is not a `COAUTHORED_WITH` edge and never path or claim
    evidence. Written sorted by `communityA`, then `communityB`.
- **Provenance:** a membership row cites the researcher and its first 20 incident `ge1:` edges
  (byte-wise; §8c); a cross-community edge cites its two community IDs and the first 20 crossing
  `ge1:` edges (byte-wise; the full set is every edge of the window whose ends carry these two
  community IDs in the membership table). Upstream: the entity-resolution and Hadoop runs.
- **Limits (stated, not hidden):**
  - The partition depends on the method and its parameters (synchronous update, weights,
    tie-break, the iteration maximum); another method or parameter gives other communities.
  - **Community IDs are not comparable across windows** (D6-4): `n(1)` naming a community in
    two windows says nothing about the two groups; job 9 compares windows by membership overlap.
  - **Unconverged windows:** a window recorded `converged` false holds the labels after the last
    iteration, split into connected parts; they depend on the cap. On the S4R real-data run every
    window converged (§10; also in S5, §9).
  - Label propagation has no quality guarantee (it does not optimize modularity) and can produce
    one giant community in dense graphs.
- **Partitioning, repartition and coalesce:** the weighted adjacency list repartitioned by
  (`windowLabel`, `v`) and persisted; the label table repartitioned by (`windowLabel`, `v`) every
  iteration; membership rows repartitioned by (`windowLabel`, `v`); no `coalesce`; tables written
  with `repartition(shuffle-partitions, key)`.
- **Checkpoints and plan cut:** as job 4: every `checkpoint-interval` iterations the label table
  is checkpointed (reliable, eager) to the run's `_work/…/checkpoints`; otherwise it is rebuilt from
  its RDD and persisted (`ComponentsJob.cut`). The previous label table is unpersisted every
  iteration, the weighted adjacency list and the self-vote weights after the loop; the split
  propagation does the same (§8c).
- **Cache release (review R-S4 F4):** jobs 4, 6 and 8 each return the graph-sized frames they
  persisted (`cached`: the adjacency list, the vertex frame, the final labels or values, the
  membership, incident edges and checked rows) and a `release()`. `GraphRun` calls the three
  `release()`s, and unpersists the analytics violations, right after every Parquet table is
  written, including jobs 9 and 10's tables and job 10's long-text copies (S5), and after the plan
  reports are explained, so the plans show the executed, cached form (review R-S4-2 F5). Job 11
  runs after the release and reads only the staged Parquet. Each job keeps its own adjacency list
  (the column sets differ: job 6 needs the weights); they live together only until that release.
  If a job fails on its cap, its adjacency list and vertex frame are unpersisted before the
  failure is returned, and so is the last label table of `ComponentsJob.propagate` (job 4 and the
  split; S5). Tested: after `release()` every cached frame of jobs 4 (`ComponentsSuite`, R-S4-2
  F4), 6 and 8 has storage level `NONE`; after a split-cap failure the persisted RDD count is back
  to its value before the job (`CommunitiesSuite`, R-S4-2 F1).
- **Expected shuffle boundaries:** once, the group by (`windowLabel`, `v`) of the self-vote
  weights. Per iteration the join of the adjacency list to the labels on (`windowLabel`, `v`)
  (neighbour votes), the join of the labels to the self-vote weights on (`windowLabel`, `v`), the
  group by (`windowLabel`, `v`, label), the rank window over (`windowLabel`, `v`), the left join
  back to every vertex, the repartition, and the change-count join and group by window. The split:
  the two joins of the edges to the end labels, then job 4's per-iteration shuffles (§8c), the
  join of the parts to the labels, and the group bys (`windowLabel`, label) and window for the
  split counts. After that: the group by (`windowLabel`, `communityId`) (size), the join back, the
  incident edges grouped by (`windowLabel`, `v`), the two joins of the edges to the endpoint
  communities and the group by (`windowLabel`, `communityA`, `communityB`).
- **Join strategies and broadcast:** planner-chosen sort-merge or shuffled hash joins; nothing
  forced to broadcast; no side assumed to fit in memory. The per-window iteration and convergence
  maps (at most 5 entries) are captured in executor closures.
- **Skew:** the rank window and the group by (`windowLabel`, neighbour, label) are keyed by vertex,
  so a hub's messages (one per neighbour) land in one task; the work per task is linear in the
  hub's degree.
- **Driver memory:** per iteration the set of windows that changed (at most 5); one row per window
  for the split counts and the community statistics; counters.
- **Counters:** `communities.iterationsRun`, `communities.splitIterations`; per window
  `communities.<w>.iterations`, `.converged` (1 or 0), `.labelGroups`, `.splitLabelGroups`,
  `.splitParts`, `.researchers`, `.communities`, `.largest`, `.crossCommunityEdges`;
  `communities.invalidRecords`, `crossCommunityEdges.invalidRecords` (each tested firing, with
  its `OUTPUT_RECORD_INVALID` violation). The run manifest records `communities.algorithm` and
  `communities.<w>.iterations`, `communities.<w>.converged`, `communities.<w>.split-label-groups`.
- **Invariants (tested):** every vertex of a window has exactly one membership row; community
  sizes sum to the window's researchers; a community of one is named by its member; `communityA` <
  `communityB` and the two differ (no self cross-edge); **every community is connected** through
  edges between its members (checked in the tests by a breadth-first search over the fixture
  edges); every record validates; outputs identical with 2 and 8 shuffle partitions. Fixtures
  (expected values written out): K2 with weight 3 gives one community, converged in 1 iteration;
  a star with 4 leaves, one community (2); the 3-path, one community (2); K2,2, one community (2);
  two 4-cliques joined by one edge, 2 communities and 1 cross-community edge (2); the star with the
  cap forced to 1, whose label group {n(4), n(5)} has no inner edge, is split into connected
  communities (1 group split, 4 communities); weighted votes and the self-vote; windows converge
  independently; the end-to-end fixture gives Ann, Bob and Cat one community named Ann.

## 8f. Job 7: bridges (README :1306-1309; §5.15 bridge measures; work order S4)

Code: `CommunitiesJob` (after job 6, same partition).

- **Measures (exactly as `CONTRACTS.md` §5.15 and core `BridgeMeasures.compute`, which is called
  inside executors):** over r's distinct neighbours in the window (unweighted: each neighbour once,
  whatever its `jointPublicationCount`) and job 6's communities:
  - `CROSS_COMMUNITY_DEGREE` = the number of r's neighbours in another community;
  - `COMMUNITIES_CONNECTED` = the number of distinct communities among r's neighbours, excluding
    r's own. **This is README :1309's "number of distinct communities directly connected by each
    selected researcher"**; the S5 report lists it for the top researchers;
  - `PARTICIPATION_COEFFICIENT` = 1 − Σ_c (k_rc / k_r)², k_rc the neighbours in community c, k_r
    the degree; 0 when k_r = 0.
- **Output:** `metrics/type=bridges/window=<w>/`: core `BridgeMetric`, three rows per researcher
  node and window (key `researcherId`, then `measure`), with `parameters`
  (`communityAlgorithm` `lpa-weighted-sync-selfvote-v1`, `communityIterations` and `communityConverged` of
  the window, `communityMaxIterations`, `neighbourCounts` `unweighted-distinct`) and
  `definitionRef` `CONTRACTS.md#5.15-bridge-measures`. An isolated researcher gets three zeros.
- **Approximation:** none. The measures are **exact given the partition**; no sampling.
- **Limits (gate :1345):** they depend on the community partition (method, parameters,
  convergence; a window with `converged` false gives measures of an unconverged partition), and
  they are **not betweenness**: they count a researcher's links into other communities, not the
  shortest paths through the researcher.
- **Provenance:** the researcher, its own community ID, and its first 20 incident `ge1:` edges.
- **Shuffles:** the join of the adjacency list to the neighbours' communities on (`windowLabel`,
  `n`), the group by (`windowLabel`, `v`, neighbour community), the left join to every vertex on
  (`windowLabel`, `v`), the group by (`windowLabel`, `v`) that collects (community, count) pairs
  (at most one per neighbour community, bounded by the degree), the join to the incident edges.
  Nothing broadcast; no checkpoint (not iterative); persisted: the checked rows.
- **Counters:** `bridges.invalidRecords`.
- **Tested:** the two-clique bridge researcher has cross-community degree 1, 1 community connected
  and participation 1 − ((3/4)² + (1/4)²) = 0.375; a researcher with every neighbour in its own
  community gives 0; an isolated researcher gives 0; the parameters and definition are recorded.

## 8g. Job 8: k-core (README :1311-1313; §5.15 `Coreness`; work order S4)

Code: `KcoreJob`.

- **Method (`kcore-hindex-v1`):** distributed coreness by iterated neighbour h-index (Montresor,
  De Pellegrini and Miorandi, "Distributed k-Core Decomposition", IEEE TPDS 2013). Every vertex
  starts from its unweighted degree (its number of `COAUTHORED_WITH` edges in the window); each
  iteration its value becomes min(current, h), h the h-index of its neighbours' current values
  (the largest h such that at least h neighbours have a value >= h). Values only decrease; the
  fixed point is the coreness. The h-index is computed with a `row_number` window over
  (`windowLabel`, `v`) ordered by the neighbour value descending, h = max(rank where value >=
  rank). It stops after the first iteration in which no value changed.
- **Iteration cap:** `kcore.max-iterations` (default 100). Reaching it with a value still changing
  fails the run (exit 1, `k-core did not converge within N iterations`), as job 4: an unconverged
  value is an upper bound, not the coreness. The run manifest records `kcore.iterations`.
- **Output:** `metrics/type=kcore/window=<w>/`: core `Coreness` per researcher node (key
  `researcherId`; algorithm `kcore-hindex-v1`). An isolated researcher has coreness 0.
- **Provenance:** the researcher and its first 20 incident `ge1:` edges.
- **Partitioning, checkpoints:** the adjacency list repartitioned by (`windowLabel`, `n`) (the join
  key) and persisted; the value table repartitioned by (`windowLabel`, `v`) every iteration,
  checkpointed every `checkpoint-interval` iterations, otherwise rebuilt from its RDD and persisted;
  the previous table and, after the loop, the adjacency list are unpersisted.
- **Shuffles:** the degree group by and left join; per iteration the join to the neighbours'
  values on (`windowLabel`, `n`), the rank window and group by (`windowLabel`, `v`), the left join
  back, the repartition and the change-count join; after the loop the incident edges grouped by
  (`windowLabel`, `v`) and the join. A hub's neighbour values land in one task (linear in its
  degree). Nothing broadcast.
- **Driver memory:** one changed-value count per iteration; one row per window (maximum coreness).
- **Counters:** `kcore.iterations`, `kcore.invalidRecords`, per window `kcore.<w>.maxCoreness`.
- **Tested (hand-checkable):** a 4-clique with a pendant chain (clique 3, chain 1); a triangle with
  a pendant (2, 2, 2, 1); a star (centre 1, leaves 1); an isolated researcher (0); a random
  40-node graph (fixed seed) equal to single-machine peeling written in the test (oracle only);
  the iteration cap; identical outputs with 2 and 8 partitions.

## 8h. Final researcher metrics (`ResearcherMetricsV2`; §5.14; work order S4)

Code: `ResearcherMetricsJob`.

- **Assembly:** per researcher and window, job 3's partial row (every D6-2 and D6-3 field,
  provenance schema version 2) left-joined on (`windowLabel`, `researcherId`) to job 4's
  `componentId`, job 6's `communityId`, job 7's participation coefficient and job 8's
  `coreness`. Every partial researcher is a vertex of jobs 4, 6, 7 and 8, so all four are set.
- **`bridgeScore` = the participation coefficient, `bridgeMeasure` = `PARTICIPATION_COEFFICIENT`.**
  Chosen because it is the only one of the three measures normalized to [0, 1] and independent of
  the degree's scale, so it reads as "how evenly a researcher's coauthors spread over
  communities"; the two counts stay available, with the coefficient, in `BridgeMetric` (§8f). The
  run manifest records `metrics.bridge-score-measure`.
- **Validation:** each record is built as a core `ResearcherMetricsV2` and validated with the core
  v2 validator inside executors (§5.14 hard rules, including `componentId` and `communityId` being
  researcher IDs and `bridgeScore`/`bridgeMeasure` set together). A record that fails (for
  example a researcher with no component row, expected never) is an `OUTPUT_RECORD_INVALID`
  violation (window `all`, in `integrity-violations/type=graph-analytics/`) and is not written.
- **Output:** `metrics/type=researcher-collaboration/window=<w>/` (core `ResearcherMetricsV2`,
  schema version 2, Parquet per §6.7 in record field order, key `researcherId`).
- **Provenance (review R-S4 F7):** a final v2 row carries **job 3's provenance only** (the
  researcher and the `au1:` authorships of its works in the window; schema version 2); it does not
  add the IDs behind the four analytic fields. Those IDs are in the records the fields come from,
  keyed by the same (`windowLabel`, `researcherId`): `componentId` in job 4's
  `ComponentMembership` (`metrics/type=components/`), `communityId` in job 6's
  `CommunityMembership` (`metrics/type=communities/`), `coreness` in job 8's `Coreness`
  (`metrics/type=kcore/`) and `bridgeScore` in job 7's `BridgeMetric` row with measure
  `PARTICIPATION_COEFFICIENT` (`metrics/type=bridges/`). Each of those rows cites the researcher
  and its first 20 incident `ge1:` edges (§8c), so every analytic value resolves to its edges
  through one join on the same key and run.
- **The partial table** (`intermediate/researcher-collaboration-partial/`) is still written (S5
  keeps it as a diagnostic of job 3, unchanged); it is not a core contract, not for loading, and
  not in any load manifest (§8k).
- **Shuffles:** four left joins on (`windowLabel`, `researcherId`) (one row per key on each side),
  the write repartition. Nothing broadcast; no checkpoint.
- **Counters:** `metrics.final.invalidRecords`, per window `metrics.final.<w>.researchers` (equal
  to `metrics.<w>.researchers` when nothing is invalid).

## 8i. Job 9: temporal analysis (README :1315-1318; §5.13, §5.15 `TemporalChange`; work order S5)

Code: `TemporalJob`, run by `GraphRun.contextOutput` before the release of jobs 4 to 8 (review
R-S4-2: the frames it reads are still cached; nothing relies on a frame after `release()`).

- **Windows:** only consecutive comparison windows of the D6-4 plan that the run computed
  (`w<min>-2015` → `w2016-2020` → `w2021-<max>`; `TemporalJob.consecutive`), which share one
  inclusion rule. Never the headline or query window, never the first against the third. With
  fewer than two comparison windows the job writes nothing. The run manifest records
  `temporal.pairs`, `temporal.metrics` and `temporal.membership-measures`.
- **Input tables:** the final `ResearcherMetricsV2` rows (`metrics/type=researcher-collaboration/`,
  schema version 2) of the two windows, and job 1's work info (dated resolved works) for coverage.
  The membership measures (below) read `ComponentMembership` v1 (`metrics/type=components/`, job
  4), `CommunityMembership` v1 (`metrics/type=communities/`, job 6, after the connected split) and
  `BridgeMetric` v1 with measure `COMMUNITIES_CONNECTED` (`metrics/type=bridges/`, job 7), all of
  the same run and still cached.
- **Rows:** for every researcher present in either window (a full outer join on `researcherId`),
  one core `TemporalChange` per measure that core accepts (`GraphValidators.TemporalMetrics`):
  `PUBLICATION_COUNT`, `DISTINCT_COAUTHOR_COUNT` (C_r), `TOTAL_COAUTHOR_OCCURRENCES`,
  `AVERAGE_COAUTHORS_PER_PAPER` (A_r), `MAXIMUM_COAUTHORS_ON_ONE_PAPER` (M_r), `WEIGHTED_DEGREE`,
  `BRIDGE_SCORE` (the participation coefficient, §8h) and `CORENESS`. Absent in one window:
  `fromValue` or `toValue` is null, and so is `delta` (core rule). Values are the table values
  as doubles.
- **Membership measures (DR6-1 option A; core `TemporalMembershipChange` v1, §5.15; work order
  S6 Part A; `TemporalJob.membership`):** same pairs and the same absent-researcher rule. For every
  researcher present in either window (full outer joins on `researcherId`), one row per
  `TemporalMembershipMeasure`:
  - `COMPONENT_SIZE`: `componentSize` in each window;
  - `COMMUNITY_SIZE`: `communitySize` in each window;
  - `COMMUNITIES_CONNECTED`: the `COMMUNITIES_CONNECTED` bridge value in each window;
  - `COMMUNITY_MEMBERSHIP_JACCARD`: `fromValue` and `toValue` are the community sizes |A| and |B|
    (the same sizes the overlap uses; review R-C1C2R4), and `overlap` = |A ∩ B| / |A ∪ B| when the
    researcher is present in both windows, else null. **Computed distributed; member sets are
    never collected:** the two windows' community memberships are joined on `researcherId`,
    grouped by (from-window community, to-window community) to count |A ∩ B| for every community
    pair that shares a researcher, and the count is joined back to each researcher by its pair of
    communities; |A ∪ B| = |A| + |B| − |A ∩ B|. Community IDs are only join keys inside one window
    and are never compared across windows.
  - Absent from a window: that side is null, and so are `delta` and `overlap`.
  - **Provenance** (`sourceRecordIds`): the researcher plus the component IDs (`COMPONENT_SIZE`)
    or the community IDs (the other three) of the memberships used in each window where the
    researcher is present. Both are researcher IDs naming the membership; the values resolve to
    the `ComponentMembership`, `CommunityMembership` and `BridgeMetric` rows of the same run with
    key (`windowLabel`, `researcherId`).
  - **Note:** the window lengths; "Membership measures are sizes and counts in each window's
    graph, so no per-year rate is given."; for the Jaccard measure what the overlap is; the
    sample coverage per window; and the common last sentence below.
  - **Output:** `metrics/type=temporal-membership/window=<to window>/`
    (`GraphLayout.Types.TemporalMembership`; core `TemporalMembershipChange` v1, Parquet per §6.7
    with the column order of CONTRACTS.md §6.7; key `researcherId`, then `fromWindow`, `measure`);
    listed in the `S3` load manifest under `TemporalMembershipChange` v1.
  - **Validation and counters:** core validator inside executors (`OutputRows.check`); a failing
    row is not written (`temporalMembership.invalidRecords`; `OUTPUT_RECORD_INVALID` in
    `integrity-violations/type=graph-context/` when it has a valid ID). Per pair and measure
    `temporalMembership.<from>.<to>.<MEASURE>.rows`; per pair
    `temporalMembership.<from>.<to>.absentFromWindow` (present only in the later window) and
    `.absentToWindow` (present only in the earlier window).
  - **Shuffles per pair:** the full outer joins of each window's three tables on `researcherId`
    (2 per window), the inner join of the two community memberships on `researcherId`, the group
    by (from community, to community), the full outer join of the two sides on `researcherId`, and
    the left join of the intersection counts on the community pair; then the write repartition.
    Nothing broadcast explicitly (Spark may broadcast small sides by its own threshold); no
    checkpoint; persisted: the checked rows and validation results, unpersisted by
    `TemporalOutput.release` with jobs 9 and 10's other frames.
- **`comparabilityNote`** (spark-owned wording, one sentence each; reviews R-S5 finding 3 and
  R-FINAL-06 finding 2): the two window lengths (unequal or equal); for count measures (P, C, T, W)
  the per-year rates of both sides (`value / years`, 4 decimals, or `absent`), otherwise "not a
  count, so no per-year rate"; the sample coverage **per window**, as numbers: the dated resolved
  works in each window (from job 1's work info) and that count per year of the window (4
  decimals), with no judgement of unevenness; and, on both tables, "Community IDs are never
  compared across windows; membership changes are reported in TemporalMembershipChange, which
  compares only member sets, sizes and counts." (work order S6 Part A item 4; replaces the DR6-1
  sentence). Example (from `TemporalSuite`): "Windows w1985-2015 (31 years) and w2016-2020 (5
  years) have unequal lengths. Per-year rates: 0.1290 per year in w1985-2015, 0.4000 per year in
  w2016-2020. Sample coverage per window (dated resolved works): 100 in w1985-2015 (3.2258 per
  year), 40 in w2016-2020 (8.0000 per year). Community IDs are never compared across windows;
  membership changes are reported in TemporalMembershipChange, which compares only member sets,
  sizes and counts."
- **Output:** `metrics/type=temporal/window=<to window>/` (core `TemporalChange` v1, Parquet per
  §6.7, key `researcherId`, then `fromWindow`, `metric`); one table per window pair, in the folder
  of its later window.
- **Provenance:** the researcher ID; the values resolve to the two `ResearcherMetricsV2` rows of
  the same run with key (`windowLabel`, `researcherId`). Upstream: the entity-resolution and
  Hadoop runs.
- **Validation and counters:** every row passes the core validator inside executors
  (`OutputRows.check`); a failing row is not written (`temporal.invalidRecords`, an
  `OUTPUT_RECORD_INVALID` violation in `integrity-violations/type=graph-context/window=all/` when
  it has a valid ID). Per pair `temporal.<from>.<to>.rows`.
- **Shuffles:** one full outer join on `researcherId` per pair (at most 2); the write
  repartition. Nothing broadcast; no checkpoint; persisted: the checked rows and the validation
  results, both unpersisted by `TemporalOutput.release` after the tables are written (review R-S5
  finding 6). Driver: one coverage row and one count row per pair.
- **Tested (`TemporalSuite`, `GraphRunS5Suite`):** consecutive pairs only; hand-checked values and
  deltas; a researcher absent in the earlier and in the later window; the note text (and that
  equal coverage is stated as numbers only); the window-boundary coverage (2015 in the first
  window, 2016 and 2020 in the second, 2021 in the third, undated excluded); the run-level boundary
  (a 2019 work in `w2016-2020`, a 2021 work in `w2021-2021`); the invalid-record counter; the
  release (no persisted RDD left); equal rows with 2 and 8 shuffle partitions at run level.
  Membership (S6): a community that splits between windows, with the Jaccard computed by hand
  (0.5 and 0.4) and checked against core `TemporalMembership.jaccard`; a researcher absent in
  either window (overlap null, one side null); component-size and community-size deltas;
  communities connected; provenance IDs; the note; 2 against 8 partitions (job level and run
  level); an invalid row counted and not written; the release; and at run level, Ann's overlap
  equals core's reference over the written community member sets.

## 8j. Job 10: semantic-context preparation (README :1320-1322; §3.5 `ss1:`, §5.15; work order S5)

Code: `SummariesJob`, run by `GraphRun.contextOutput` before the release (as job 9).

- **Input tables (review R-FINAL-06 finding 10),** the frames of the same run that are written as
  these tables (Parquet per §6.7): `metrics/type=researcher-collaboration/` (core
  `ResearcherMetricsV2` v2), `metrics/type=components/` (`ComponentMembership` v1),
  `metrics/type=communities/` (`CommunityMembership` v1), `metrics/type=bridges/` (`BridgeMetric`
  v1), `metrics/type=cross-community-edges/` (`CrossCommunityEdge` v1),
  `edges/type=coauthored-with/` (`GraphEdge` v1), `nodes/type=researcher|work|topic/window=all/`
  (`GraphNode` v1), `edges/type=authored|has-topic/window=all/` (`GraphEdge` v1), and
  `path-evidence/type=path-evidence/` (`PathEvidence` v1).
- **Templates (`p6-summary-v1`, deterministic, no LLM):** pure functions over facts read from the
  written tables (`researcherText`, `communityText`, `pathText`, `workText`, `topicText`).
  Numbers: whole values without a fraction, others rounded half up to 4 decimals
  (`SummariesJob.num`); `metricsUsed` keeps the exact values. A count of exactly 1 takes the
  singular noun ("1 publication", "1 joint publication", "1 hop", "1 other community"; review
  R-FINAL-06 finding 11; this changed the `ss1:` IDs against S5, before any Phase 8 use).
- **Values and aggregates (review R-S5 finding 1).** Every number in a text is a value of a row of
  a written input table, except three **aggregates**, which are computed by job 10 over a written
  table and are not stored in a table of their own:
  - a community's `crossCommunities`: the number of rows of
    `metrics/type=cross-community-edges/window=<headline>/` whose `communityA` or `communityB` is
    the community (key of that table: `windowLabel`, `communityA`, `communityB`);
  - its `crossJointPublications`: the sum of `jointPublicationCount` over the same rows;
  - a topic's `workCount`: the number of rows of `edges/type=has-topic/window=all/` with `toId` the
    topic whose `fromId` is a work node of `nodes/type=work/window=all/` with a `year` property.

  Each summary records the rule in `metricsUsed` (`crossCommunities.source`,
  `workCount.source`) and how its evidence covers the counted rows (`crossCommunities.evidence`,
  `workCount.evidence`). When at most 20 rows are counted (`AggregateEvidenceLimit`), the rows are
  in `evidenceIds`: the partner community IDs (a cross-community edge has no stable ID; with the
  window and the summary's community, a partner ID is the edge's key), or every counted work ID and
  its `HAS_TOPIC` `ge1:` edge ID. Above 20, the evidence is the rule's table key (the text's own
  works and members stay listed). The partners and works kept are the first 20 by ID (a rank
  window, so the list per row is bounded).
- **Subjects:**
  - **every researcher of the headline window:** P, C, T, A, M, W, identity status,
    `ambiguousCoauthorLinks`, component (ID, size), community (ID, size), bridge measures
    (participation coefficient, communities connected, cross-community degree), coreness, the top
    5 coauthors by joint publications (ties: smallest ID) with first and last years, up to 3
    representative works (the first `maxTeamWorkIds`, i.e. works attaining M_r) by title and
    year, and up to 5 topics of those works;
  - **every community of the headline window with at least 5 members** (`MinCommunitySize`): size,
    the top 5 members by W_r with W_r, and its cross-community edges (other communities and joint
    publications);
  - **every `FOUND` benchmark path of every window**, hop by hop with each `COAUTHORED_WITH`
    edge's joint publication count and years;
  - **selected works:** the works attaining M_r (as listed) of the top 5 researchers of the
    headline window by W_r (ties: smallest ID): title, year, team size, source records, up to 20
    authors and 5 topics;
  - **every topic on a dated resolved work** (headline window): name, the number of dated works (an
    aggregate, above), 3 example works.
- **Evidence IDs:** every stable ID the text uses and the records behind it: researcher,
  component and community IDs, coauthor `ge1:` and `ce1:` IDs, work IDs and the `au1:`
  authorships behind them, topic IDs, path `pe1:` and hop edges, `HAS_TOPIC` `ge1:` edges, and the
  counted rows of the aggregates up to the limit (above). Sorted, distinct; also the provenance
  `sourceRecordIds`.
- **IDs:** core `StableIds.semanticSummary` (subject type, subject, window years, template, text
  hash of the full text, sorted evidence IDs). They do not depend on the run (tested equal across
  two runs with different run IDs).
- **Long text:** `text` always holds the full summary. A text over 2,000 code points also gets a
  copy at `semantic-summaries/type=summary-text/window=<w>/run=run-<uuid>/<ss1 hex>.txt` (UTF-8),
  and `textRef` is that absolute URI (not hashed). The copies are written inside executors, after
  the tables and before the release; the folder exists only when a copy was written. On the sample
  one summary is that long (§9).
- **Settings sent to executors (review R-FINAL-06 finding 8):** the text-copy tasks receive only
  the file-system entries of the session's Hadoop configuration (`SummariesJob.executorConf`:
  `fs.defaultFS`, `fs.AbstractFileSystem.*`, `fs.<scheme>.impl`, `fs.s3a.endpoint*`,
  `fs.s3a.path.style.access`, `fs.s3a.connection.ssl.enabled`), and never an entry whose name
  contains `secret`, `key`, `token`, `password` or `credential`. On EMR the executors use their
  own credential chain (instance profile). Tested with placeholder values (`fs.s3a.secret.key` and
  the access key and session token are not sent). **Limits of this filter (review R-S5R NIT 3):**
  (1) only names are inspected, never values, so a credential stored under an innocuous name (for
  example inside a `fs.s3a.endpoint` value, or under a custom key matching `fs.<scheme>.impl`)
  would be sent; (2) it covers only job 10's text-copy tasks: Spark's own Parquet writes and reads
  still ship the session's full Hadoop configuration to executors, as Spark always does; (3) a
  setup that relies on S3A keys set in the Hadoop configuration (rather than an instance profile or
  another credential provider on the executors) will fail the text copies, because those keys are
  not sent.
- **Test seam (review R-S5 finding 2):** `GraphRun.execute(summaryParams = ...)` lowers
  `MinCommunitySize` (5) and `TextRefThreshold` (2000) for tests only; production uses
  `SummariesJob.Params.Default`, and the run manifest records the values used
  (`summaries.min-community-size`, `summaries.text-ref-threshold`). `GraphRunS5Suite` uses 3 and
  50, so the synthetic tree (whose headline community has 3 members) produces a community summary
  and a text copy of every summary.
- **Outputs:** `semantic-summaries/type=<researcher|community|work|topic>/window=<headline>/` and
  `semantic-summaries/type=path/window=<w>/` (core `SemanticSummary` v1, Parquet per §6.7, key
  `summaryId`).
- **Validation and counters:** each record passes the core validator (which recomputes the ID)
  inside executors; failures are counted (`summaries.invalidRecords`, `summaries.unbuilt`) and
  recorded as `OUTPUT_RECORD_INVALID` in `integrity-violations/type=graph-context/`;
  `summaries.<SUBJECT TYPE>`, `summaries.withTextRef`, `summaries.textFiles`.
- **Shuffles:** the rank windows over the researcher (top coauthors) and the community (top
  members); joins on the researcher, work, topic and path IDs; group bys that collect bounded
  lists (top 5, 3, 20); the rank windows over the community (partners) and the topic (counted
  works); the write repartition. Nothing broadcast; no checkpoint. Skew: a hub's coauthor ranking
  runs in one task (linear in its degree). Persisted: the built records, the validation results
  and the checked rows, all unpersisted by `SummariesOutput.release` after the tables and the
  copies are written (review R-S5 finding 6); `GraphRun` counts the RDDs that jobs 9 and 10 leave
  persisted after their release (`context.cache.leftoverAfterRelease`, tested 0 at run level).
- **Tested (`SummariesSuite`, `GraphRunS5Suite`):** a fixture researcher's text exactly; a
  parse-back check that every number of each template's text is a source value; singular and
  plural nouns; the aggregate rules and the evidence limit; the executor settings; stable IDs,
  sorted evidence, a valid record; the 2,000-character boundary and the written copy. At run level
  (`GraphRunS5Suite`, test thresholds 3 and 50): run-level counts; a community summary; a
  **parse-back against the written tables** (each researcher's `metricsUsed` equals its written
  `ResearcherMetricsV2` and `CommunityMembership` rows, and every number of its text is a written
  value or a year of a written edge or work node; the community's aggregates recomputed from the
  written cross-community-edges table; the topic's work count recomputed from the written
  has-topic edges and work nodes, with every counted work in its evidence); every `textRef` read
  back equal to its text, and the 15 `.txt` entries of the `S3_VECTORS` manifest equal to the
  `textRef` set; ID and content equality across two runs with 2 and 8 shuffle partitions.

## 8k. Job 11: export (README :1324-1326; §6.6-§6.8, §5.15 `LoadManifest`; work order S5)

Code: `ExportJob`, run by `GraphRun` **after** the release; it reads only the run's staged
Parquet.

- **Input tables (review R-FINAL-06 finding 10):** the staged Parquet of every table of jobs 1 to
  10, with the record type and schema version of `ExportJob.recordTypeOf`: `nodes/*` (`GraphNode`
  v1), `edges/type=coauthor-edge` (`CoauthorEdge` v1), `edges/type=coauthor-candidates`
  (`CoauthorPairCandidate` v1), the other `edges/*` (`GraphEdge` v1),
  `metrics/type=researcher-collaboration` (`ResearcherMetricsV2` v2), `metrics/type=components`
  (`ComponentMembership` v1), `metrics/type=component-summary` (`ComponentSummary` v1),
  `metrics/type=communities` (`CommunityMembership` v1), `metrics/type=cross-community-edges`
  (`CrossCommunityEdge` v1), `metrics/type=bridges` (`BridgeMetric` v1), `metrics/type=kcore`
  (`Coreness` v1), `metrics/type=path-length` (`PathLengthEstimate` v1),
  `metrics/type=temporal` (`TemporalChange` v1), `metrics/type=temporal-membership`
  (`TemporalMembershipChange` v1), `path-evidence/*` (`PathEvidence` v1),
  `semantic-summaries/*` (`SemanticSummary` v1), `integrity-violations/*` (`IntegrityViolation`
  v1); the `summary-text` copies (UTF-8 text); and the run folder's
  `intermediate/max-team-works/window=<w>/` (spark-owned `MaxTeamWorksSchema`, schema name
  `spark:MaxTeamWorks` v1). The CSV file sets read only the `nodes` and `edges` tables named
  below.
- **Parquet reader requirement (review R-FINAL-06 finding 4).** The files are written by Spark's
  bundled Parquet writer (parquet-mr; Spark 4.1.3 since work order D1, the earlier pin before) with Spark's defaults (snappy compression; the
  writer's other settings were not changed or inspected). They are read back in tests and evidence with
  Spark (`spark.read.parquet`) only. **pyarrow (version not recorded in the evidence; review
  R-S5R NIT 6) could not read them** during the S3 and S4
  checks: the orchestrator's ledger records "a repetition-level histogram error"; the exact error
  text was not kept in the evidence (searched: the S3, S4, S4R and S5 logs and scripts under
  `<scratchpad>/p6/`), so it is not quoted here. Phase 7 loaders must use a reader that accepts
  these files: Spark (EMR) or another parquet-mr based reader of the same or a newer format
  version; a pyarrow reader needs a version shown to read them first. The manifests' `format`
  token stays `parquet`; no writer setting was changed (the change was not shown to fix the
  readers and is not tested), so the schemas and files are as in S5.
- **Parquet:** every table of jobs 1 to 10 is written under its `GraphLayout` folder (families
  `nodes`, `edges`, `metrics`, `path-evidence`, `semantic-summaries`, `integrity-violations`),
  `repartition(shuffle-partitions, key)` and sorted; the partition columns are the layout's
  `type=`, `window=` and `run=` folders; no column partitioning inside a table; no `coalesce`.
- **Neptune Gremlin CSV** (`exports/type=neptune-csv/window=all/run=run-<uuid>/<file set>/`):
  `vertices-researcher`, `vertices-work`, `vertices-topic`, `vertices-venue`,
  `vertices-institution`, `edges-authored`, `edges-coauthored-with`, `edges-has-topic`,
  `edges-published-in`, `edges-affiliated-with`. Headers: core `NeptuneCsv` for Researcher, Work,
  `COAUTHORED_WITH` and `AUTHORED`; the others by the same rule with the §5.16 keys (topic `name`;
  venue `name`, `venueType`; institution `name`, `countryCode`; `HAS_TOPIC` `score:Double`;
  `AFFILIATED_WITH` `year:Int`), each vertex column with `(single)`, plus `policyVersion` and
  `runId`. Cells: an absent property is empty; `coauthorEdgeId` is the edge's `ce1:` evidence.
  Rows are rendered with `NeptuneCsv.row` (RFC 4180, CRLF, UTF-8 without a BOM), one header at
  the top of each `part-NNNNN.csv` (one file per shuffle partition, so each file loads alone;
  empty partitions give a header-only file).
  - **`COAUTHORED_WITH` exports every window:** each window's edge is a separate Neptune edge with
    its own `ge1:` ID (the window is an input of its `ce1:` evidence) and its `windowLabel`
    property, so one researcher pair has up to one edge per window. Queries select a window by
    `windowLabel`.
  - Not exported: author-mention vertices, `RESOLVES_TO`, and the internal `coauthor-edge` and
    `coauthor-candidates` tables (§8a.8).
- **Load manifests** (core `LoadManifest`, one canonical JSON line in
  `load-manifests/type=<target>/window=all/run=run-<uuid>/load-manifest.json`; target folders
  `neptune`, `dynamodb`, `s3-vectors`, `s3`): file `path` = the published absolute URI, `sha256`
  and `bytes` measured on the staged copy (equal after the rename), `records` = data rows (Parquet
  rows by `input_file_name()`, CSV rows by an RFC 4180 scan that ignores line feeds inside quotes,
  1 per text copy), sorted by path; `schemaVersions` = the core record types and versions in the
  files; provenance cites the `ds1:` IDs of the run's inputs.
  - `NEPTUNE` (format `neptune-gremlin-csv`): the CSV files.
  - `DYNAMODB` (format `parquet`): the `ResearcherMetricsV2` Parquet files of every window.
    **Proposed key for Phase 7:** partition key `researcherId`, sort key `windowLabel` (one item
    per researcher and window; recorded as run parameter `export.dynamodb-key`).
  - `S3_VECTORS` (format `parquet`): the `SemanticSummary` Parquet files plus any text copies. Per
    vector: ID = `summaryId`; text = `text` (or the file at `textRef` when set, so Phase 7 and 8 can
    keep long text out of vector metadata); metadata keys = `subjectType`, `subjectId`,
    `windowLabel`, `templateVersion`, `evidenceIds` (columns of the record).
  - `S3` (format `parquet`): every Parquet table of the layout, plus the permanent max-team-works
    table of the run folder (`intermediate/max-team-works/window=<w>/`, the target of
    `maxTeamWorksRef`, ruling O8; schema name `spark:MaxTeamWorks` 1, not a core record type),
    written before job 11 for this (review R-S5 finding 4; tested in `GraphRunS5Suite`). The partial
    metrics table (§8b) is in the run folder and marker but not in this manifest.
- **Marker:** the export and manifest folders are published with the rest, and
  `_RUN_COMPLETE.json` is written last (§7).
- **Driver:** listings, streamed hashes and per-file counts (§8; the serial cost is described
  there). Shuffles: one write repartition per CSV file set; one group by per table for the record
  counts.
- **Tested (`ExportSuite`, `GraphRunS5Suite`):** the researcher CSV byte for byte on names with a
  comma, quotes, non-ASCII letters and a line feed; the core headers and `(single)` rule; the
  `COAUTHORED_WITH` cells; a manifest's hashes, sizes and counts; at run level every entry of all
  four manifests against its file (SHA-256, bytes, rows read back with Spark or the CSV scan); the
  Parquet schemas of the S5 tables equal the core records' JSON fields in order and the §6.7 types;
  the max-team-works folders of every window in the `S3` manifest; the CSV data rows (run ID and
  graph root masked) and the manifest record totals equal with 2 and 8 shuffle partitions (20
  against 80 CSV files).

### 8l. Notes for Phase 7 and 8 (reviews R-FINAL-06 findings 5, 12 and 13; ruling O18)

Recorded for the storage and RAG work orders; nothing here is verified against AWS unless a
bullet says it was observed in EMR run e301.

- **S3 Vectors metadata (Phase 8, unverified).** The proposed per-vector metadata includes
  `evidenceIds`, which can hold dozens of IDs of about 70 characters each (a researcher summary
  with 5 coauthors, 3 works and their authorships, and topics). S3 Vectors limits the size of
  filterable metadata per vector; `evidenceIds` may have to be declared non-filterable metadata
  (or kept only in the Parquet record and resolved by `summaryId`). The limits were not checked
  against the AWS documentation in Phase 6.
- **Neptune loader URIs (Phase 7, unverified).** The `NEPTUNE` manifest's file paths are the
  run's published URIs, which use the `s3a://` scheme on EMR (Hadoop S3A). The Neptune bulk loader
  takes `s3://bucket/prefix` sources; the loader step must translate `s3a://` to `s3://` (same
  bucket and key). Not verified against the loader.
- **AuthorMention and `RESOLVES_TO` (decided by the human, 2026-11-21).** README :640-663
  lists AuthorMention vertices and `RESOLVES_TO` edges in the graph model. Job 1 writes both as
  Parquet (`nodes/type=author-mention/`, `edges/type=resolves-to/`, `GraphNode` and `GraphEdge`
  v1, listed in the `S3` manifest), and job 11 leaves them out of the Neptune CSV (work order
  S5). The human decided that they stay in Parquet only for Phase 6, and that the Neptune export
  scope is decided in Phase 7 (`docs/agent-runs/phase-06/decision-register.md`, round 2, "Neptune
  scope"). No code change was made.
- **Stored references carry the write scheme (Phase 7, observed in EMR run e301, §9a).** Stored
  references (`textRef` in work summaries, load-manifest `path`) carry the scheme the job wrote
  with: `s3a://` on EMR. Loaders that use the AWS SDK map `s3a://` to `s3://` (same bucket and
  key).

## 9. Local run results (work order S5, README :1336)

**S6 runs 5 and 6 (work order S6), 2026-11-21.** Same inputs, configuration
(`<scratchpad>/p6/s4r-graph.conf`) and `started-at` as run 3, default master (no `--master`:
`spark.master.source` = `default`, `local[*]`). Code after S6: Spark 4.1.3 and Hadoop 3.4.2 (D1),
code version `scholarchain-spark/s6`, run after the final scalafmt pass (review R-S5R NIT 4).
Script `<scratchpad>/p6/s6-runs.sh`, output `<scratchpad>/p6/s6-runs.out`.

| Run | Graph root | Graph run | Exit | Marker files | Wall time (sbt) | Log |
|---|---|---|---|---|---|---|
| 5 | `<scratchpad>/p6/graph-run-5` | `…-0000000000fb` | 0 | 982 | 176 s | `<scratchpad>/p6/graph-run-5.log` |
| 6 | `<scratchpad>/p6/graph-run-6` | `…-0000000000fc` | 0 | 982 | 179 s | `<scratchpad>/p6/graph-run-6.log` |

- **`CompareRuns` 5 against 6** (`<scratchpad>/p6/s6-compare.log`): 127 folders in each run, none
  only in one; 124 identical by content, including both `metrics/type=temporal-membership/`
  tables (4,980 and 4,680 rows); 3 differ, all reports: `stages.json` (timings),
  `reports/plans` (plan IDs) and `reports/unresolved-mentions` (gzip bytes). The same three
  differed between runs 3 and 4.
- **Counters, run 3 against run 5** (`s5r_diff.py`, `<scratchpad>/p6/s6-diff-3-5.txt`): 315 of
  330 counters equal. Changed: `export.manifest.S3.files` 612 → 628 (the 16 Parquet files of the
  two temporal-membership tables, 8 partitions each) and `export.manifest.S3.records` 135,359 →
  145,019 (+9,660 membership rows). New: the 13 `temporalMembership.*` counters below. Every
  invalid-record and rejected-violation counter is 0. Marker files 962 → 982. Parameters: new
  `components.split-max-iterations` = `default`, `spark.master` = `local[*]`,
  `spark.master.source` = `default`, `temporal.membership-measures`; `arg.master` `local[*]` →
  `none` (the argument is now recorded as given). Not visible in counters but expected: every
  temporal row's comparability note changed (S6 Part A item 4), and the researcher summary texts
  now say "on average N coauthors per paper" (R-S5R NIT 5), so the researcher `ss1:` IDs changed;
  summary counts and the summary manifests' file and record counts are unchanged.
- **`TemporalMembershipChange` on the sample** (`MembershipStats`,
  `<scratchpad>/p6/s6-membership-stats-2.log`; counters agree):

  | Pair | Rows per measure (×4) | Absent from the earlier window | Absent from the later window | Present in both (overlap set) |
  |---|---|---|---|---|
  | `w1985-2015` → `w2016-2020` | 1,245 | 272 | 944 | 29 |
  | `w2016-2020` → `w2021-2026` | 1,170 | 869 | 289 | 12 |

  Each pair reconciles (1,245 = 272 + 944 + 29; 1,170 = 869 + 289 + 12); 9,660 rows in all;
  `temporalMembership.invalidRecords` 0. Jaccard overlap (nearest rank): all 41 values min
  0.0476, median 0.2222, p90 0.3158, max 0.3333, none equal to 1; first pair (29) 0.0476, 0.2500,
  0.3158, 0.3333; second pair (12) 0.0588, 0.1250, 0.2308, 0.2500. Few researchers appear in two
  consecutive windows of this sample, so the overlap set is small.

**Runs.** Both over the regenerated Hadoop run `run1:5a1e3c00-0000-4000-8000-000000000005`
(`<scratchpad>/p6/hadoop-run-r`) and entity-resolution run h3
`run1:5a1e3c00-0000-4000-8000-0000000000e1` (`<scratchpad>/p6/er-run-h3`), default master
(`local[*]`), the S4R configuration (`<scratchpad>/p6/s4r-graph.conf`: 8 shuffle partitions,
`checkpoint-interval` 2, H = 6, k = 16, `max-sources` 50, default benchmark,
`label-propagation-iterations` 20), `started-at` `2026-11-21T18:00:00Z`, code version
`scholarchain-spark/s5`. `<scratchpad>` is the orchestrator's session scratchpad; evidence stays
there.

| Run | Graph root | Graph run | Exit | Marker files | Wall time (sbt) | SparkContext uptime | Log |
|---|---|---|---|---|---|---|---|
| 1 | `<scratchpad>/p6/graph-run-1` | `…-0000000000f7` | 0 | 960 | 175 s | 150.8 s | `<scratchpad>/p6/graph-run-1.log` |
| 2 | `<scratchpad>/p6/graph-run-2` | `…-0000000000f8` | 0 | 960 | 171 s | 151.4 s | `<scratchpad>/p6/graph-run-2.log` |
| 3 (S5R) | `<scratchpad>/p6/graph-run-3` | `…-0000000000f9` | 0 | 962 | 201 s | 178.0 s | `<scratchpad>/p6/graph-run-3.log` |

**S5R rerun (work order S5R, run 3).** Same inputs, configuration, master and `started-at` as run
1, code after the S5R repairs (code version string unchanged, `scholarchain-spark/s5`). Against run
1 (`s5r_diff.py`, `<scratchpad>/p6/s5r-diff-1-3.txt`): 314 of the 317 counters are equal; the
changed ones are `export.manifest.S3.files` 605 → 612 (the five max-team-works folders, one file
each, now listed, and two more path-summary files) and `export.manifest.S3_VECTORS.files` 59 → 61
(two more path-summary Parquet files: the singular nouns changed the path texts and so their
`ss1:` IDs, which spread the 50 rows over 32 non-empty partitions instead of 30); new is
`context.cache.leftoverAfterRelease` 0. Every summary count, `summaries.withTextRef` (1) and
`summaries.textFiles` (1), and every manifest's record total are unchanged (`S3` records 135,359:
the max-team-works tables have 0 rows on this sample, since no researcher has more than 20 works
attaining M). The marker lists 962 files (the two extra path-summary files). Every other counter
and every run parameter except `arg.graph-root` is equal. Run 3's stage report
(`<scratchpad>/p6/s5r-run3-stats.txt`): 1300 completed stages (15 more than run 1; job 11 now counts
the rows of five more folders, but the extra stages were not attributed one by one), 0 failed; shuffle read 222,106,782 bytes and 1,667,294 records; shuffle write
221,284,183 bytes and 1,658,596 records; summed stage time 137,310 ms. The figures below are run 1
and still hold for run 3 except where marked.

Summaries of the evidence: `<scratchpad>/p6/s5-run1-stats.txt`, `s5-run2-stats.txt` (stages,
counters, run parameters; `s5_stats.py`), `<scratchpad>/p6/s5-compare-stats.log`
(`CompareRuns` and `RunStats` output). All figures below are run 1; run 2's `counters.json` is
identical (every counter equal).

**Stages and plans (`reports/stages.json`, `reports/plans/`).** 1285 completed stages, 0 failed.
Totals: shuffle read 221,998,884 bytes and 1,665,975 records; shuffle write 221,176,285 bytes and
1,657,277 records; summed stage time 116,312 ms. Spark names most stages by their call site
(adaptive execution submits them from `CompletableFuture`), so the per-table plans are the readable
evidence: 194 files in `run=run-…f7/reports/plans/` (one per output table, written before the
release, review R-S4-2 F5, plus the unresolved-mentions report). Largest shuffle writes (the
attribution is inferred from the record counts, since the stage names are generic): stage 4637 (14
tasks, 14.5 MB, 16,403 records, the number of `COAUTHORED_WITH` rows of all windows, so most
likely job 11's repartition of that CSV file set); stage 401 (4 tasks, read 5.1 MB and 15,929
records, the number of mapped mention pairs; write 12.3 MB, 33,234 records); stages 3452 to 3488
(2.9 to 5.4 MB each, 6,224 or 3,917 records, the edge counts of the headline and query windows).

**Partition counts per output table.** Every table is written with `repartition(8, key)`, and
Spark writes no file for an empty partition, so a table has 1 to 8 Parquet files: 62 table folders
have 8 files, 6 have 6, 3 have 7, 3 have 5, 2 have 4, 1 has 3, 7 have 2 (the five component
summaries, the `canonical-build` and `coauthorship` `all` violations), 12 have 1 (the windowed
violation tables and the `graph-context` violations), and 5 folders have none (the four load
manifests are JSON; the `summary-text` folder holds the one text copy). The Neptune export has 80
CSV files (10 file sets × 8 partitions, each with its header). The run folder holds 45 Parquet
files of the intermediate tables.

**Graph counts.** Researchers 2105, works 542, authorships (`AUTHORED`) 6178, author mentions
6178, topics 415, venues 77, institutions 411; `HAS_TOPIC` 1314, `PUBLISHED_IN` 147,
`AFFILIATED_WITH` 1708. Coauthor edges per window: `w1985-2015` 2443, `w2016-2020` 696,
`w2021-2026` 3123, headline `w1985-2026` 6224, query `w2015-2026` 3917 (16,403 in all, equal to
the `COAUTHORED_WITH` CSV rows). Mention pairs mapped 15,929; self, unmapped, mismatched and
work-info-missing pairs 0; undated resolved works 0.

**Temporal windows and bounds.** Dated works span 1985 to 2026 (`windows.min-year`,
`windows.max-year`); comparison `w1985-2015`, `w2016-2020`, `w2021-2026`; headline `w1985-2026`;
query `w2015-2026`; nothing omitted. Job 9 compares `w1985-2015 > w2016-2020` (1245 researchers
present in either window, 9960 rows) and `w2016-2020 > w2021-2026` (1170 researchers, 9360 rows).

**Components per window** (researchers; components; largest; largest fraction; singletons):
`w1985-2015` 973; 206; 43; 0.0442; 17. `w2016-2020` 301; 70; 19; 0.0631; 10. `w2021-2026` 881;
137; 33; 0.0375; 1. `w1985-2026` 2105; 383; 54; 0.0257; 26. `w2015-2026` 1223; 207; 33; 0.0270;
10. Components converged in 5 iterations.

**Communities per window** (all converged; communities; largest; cross-community edges; size
distribution as size:count):
- `w1985-2015`: 224; 22; 18; 1:21 2:39 3:47 4:43 5:27 6:17 7:8 8:3 9:6 10:2 11:1 13:4 15:2 17:2
  21:1 22:1.
- `w2016-2020`: 72; 19; 2; 1:10 2:17 3:10 4:8 5:10 6:6 7:3 8:2 9:2 11:1 12:2 19:1.
- `w2021-2026`: 142; 33; 5; 1:1 2:12 3:12 4:24 5:22 6:19 7:14 8:10 9:13 10:5 11:4 14:2 16:1 17:2
  33:1.
- `w1985-2026`: 419; 33; 37; 1:30 2:65 3:65 4:73 5:52 6:40 7:25 8:14 9:23 10:9 11:3 12:2 13:4
  14:1 15:2 16:2 17:3 19:2 21:1 22:1 24:1 33:1.
- `w2015-2026`: 220; 33; 14; 1:10 2:31 3:23 4:34 5:34 6:24 7:17 8:11 9:15 10:6 11:3 12:4 14:2
  16:1 17:2 19:2 33:1.

Label propagation 7 iterations in all, the split 3; equal to S4R.

**Metric distributions** (minimum / median / 90th percentile / maximum; exact `percentile` over
the window's `ResearcherMetricsV2` rows):

| Window (rows) | P | C | T | A | M | W | coreness |
|---|---|---|---|---|---|---|---|
| `w1985-2015` (973) | 1/1/1/11 | 0/4/12/42 | 0/4/12/48 | 0/3/8/21 | 0/3/8/21 | 0/4/12/50 | 0/3/8/21 |
| `w2016-2020` (301) | 1/1/1/8 | 0/4/8/18 | 0/4/8/31 | 0/4/8/13 | 0/4/8/13 | 0/4/8/31 | 0/4/8/13 |
| `w2021-2026` (881) | 1/1/1/6 | 0/6/13/32 | 0/6/13/28 | 0/6/13/28 | 0/6/13/28 | 0/6/13/32 | 0/6/13/28 |
| `w1985-2026` (2105) | 1/1/1/12 | 0/4/12/42 | 0/4/12/48 | 0/4/10/28 | 0/4/10/28 | 0/5/12/50 | 0/4/10/28 |
| `w2015-2026` (1223) | 1/1/1/8 | 0/5/11/32 | 0/5/13/36 | 0/5/10/28 | 0/5/10/28 | 0/5/13/36 | 0/5/10/28 |

Maximum coreness per window: 21, 13, 28, 28, 28 (same order as the table rows).

**Paths (job 5, default benchmark, 15 queries per window).** Per window 10 `FOUND`, 3
`NO_PATH_DIFFERENT_COMPONENT`, 1 `SAME_RESEARCHER` (0 hops), 1 `UNKNOWN_RESEARCHER`. Hops of the
`FOUND` pairs: `w1985-2015` 7 at 1 hop and 3 at 2; `w1985-2026` 8 at 1 and 2 at 2; `w2016-2020`,
`w2021-2026` and `w2015-2026` 10 at 1. Path-length estimates for 14, 5, 19, 39 and 27 components
(components of at least 10 researchers), none truncated; for the largest component of each window
(size; average; effective diameter at 90 %): `w1985-2015` 43; 1.469; 2. `w2016-2020` 19; 1.25; 2.
`w2021-2026` 33; 1.039; 1. `w1985-2026` 54; 2.534; 4. `w2015-2026` 33; 1.039; 1. These are
sampled estimates (k = 16 sources), not exact values.

**Integrity violations by code.** `DUPLICATE_SLOT_SPLIT_IDENTITY` 108 (as expected),
`RESOLVED_WORK_YEAR_DISAGREEMENT` 68; every other code 0 (`EDGE_ENDPOINT_MISSING`,
`MENTION_WITHOUT_WORK`, `MENTION_WITHOUT_RESEARCHER`, `UNDATED_WORK_EXCLUDED`,
`WEIGHTED_DEGREE_EXCEEDS_POSITIONAL`, `OUTPUT_RECORD_INVALID` in every stage, the pair codes,
`PATH_*`); every `invalidRecords` and `rejectedByValidator` counter 0.

**`ambiguousCoauthorLinks` totals** (sum over the window's researchers): `w1985-2015` 139,
`w2016-2020` 13, `w2021-2026` 260, `w1985-2026` 412, `w2015-2026` 273 (maximum 21 for one
researcher).

**Jobs 9 to 11.** Temporal rows 9960 + 9360, 0 invalid. Summaries: 2105 researcher, 186
community (at least 5 members), 50 path (10 `FOUND` × 5 windows), 4 work, 415 topic; 0 invalid,
0 unbuilt; 1 text over 2,000 characters (a work summary, team size 22, author list capped at
20; 2072 bytes) with its copy at `semantic-summaries/type=summary-text/window=w1985-2026/run=…/`. Load
manifests (files; records): `NEPTUNE` 80; 29,300 (vertices 2105 + 542 + 415 + 77 + 411, edges
6178 + 16,403 + 1314 + 147 + 1708); `DYNAMODB` 40; 5483 (the researcher rows of the five windows:
973 + 301 + 881 + 2105 + 1223); `S3_VECTORS` 59; 2761 (2760 summary rows and 1 text copy); `S3`
605; 135,359. Run 3 (S5R): `S3_VECTORS` 61; 2761 and `S3` 612; 135,359 (above); the others
unchanged.

**Rerun comparison (run 1 against run 2, by content).** `CompareRuns` (test scope) read every
output folder of both runs: 125 folders in each, the same set. **122 identical** after replacing
the graph root, run ID and run label by placeholders: every Parquet table (rows read with Spark,
rendered as JSON and sorted), every Neptune CSV file, the four load manifests (with `sha256`,
`bytes` and the random Parquet part-file UUIDs masked, because the Parquet and CSV files embed the
run ID), the run manifest (with `arg.graph-run` masked) and the text copy. **3 differ, as
expected:** `reports/stages.json` (timings and stage IDs), `reports/plans/` (plan text carries
expression IDs and file paths), and `reports/unresolved-mentions/` as bytes (gzip of lines that
embed the run ID); after decompression and run-ID masking the 8 report files are identical (111
lines). The `ss1:`, `pe1:`, `ge1:` and `ce1:` IDs are equal across the runs (they are not
derived from the run ID). File names differ (Spark's random Parquet part-file UUIDs, §7), so the
markers differ.

**S5R rerun comparison (run 3 against run 4, `…-0000000000fa`, by content).** The S5R changes touch
code paths the comparison covers (job 10's texts and evidence, job 11's manifests and the
max-team-works write), so a fourth run (`<scratchpad>/p6/graph-run-4`, exit 0, 962 marker files,
212 s, SparkContext uptime 190.4 s) was compared with run 3 (`CompareRuns`,
`<scratchpad>/p6/s5r-compare.log`, 82 s): 125 folders in each, the same set; **122 identical**,
including the four load manifests (the `S3` manifest now lists the max-team-works files), the five
max-team-works folders (0 rows each) and every summary table; **3 differ, as in S5**:
`reports/stages.json`, `reports/plans/` and the gzip bytes of `reports/unresolved-mentions/`. All
317 counters of runs 3 and 4 are equal (`s5r_diff.py`).

**Output paths** (run 1; run 2 the same under `graph-run-2` and `run=run-…f8`):
`<scratchpad>/p6/graph-run-1/graph/<family>/type=<type>/window=<w>/run=run-5a1e3c00-0000-4000-8000-0000000000f7/`
for the families `nodes`, `edges`, `metrics`, `path-evidence`, `semantic-summaries`,
`integrity-violations`, `exports` (`type=neptune-csv/window=all`), `load-manifests`
(`type=neptune|dynamodb|s3-vectors|s3/window=all`); the run folder
`<scratchpad>/p6/graph-run-1/graph/run=run-5a1e3c00-0000-4000-8000-0000000000f7/` holds the run
manifest, `reports/` and `_RUN_COMPLETE.json`.

**Not done:** `local-cluster` (unavailable, S0). The bounded EMR run is done (run e301, §9a).
Job 9's component-size, community-size, community-overlap (Jaccard) and communities-connected
rows are done (`TemporalMembershipChange`, §8i; runs 5 and 6 above).

## 9a. Bounded EMR run e301 (README :1335-1336)

Source: `docs/agent-runs/phase-06/emr-run-report-e301.md` and
`docs/agent-runs/phase-06/emr-run-e301/` (account ID redacted). The full README :1336 item list
(graph, component, community and k-core counts, metric distributions, path tests, temporal
windows, integrity violations, exports and output paths) is in that report, §5; it is not
repeated here.

- **Cluster:** `j-011248517OLQC0EIEAW0`, emr-spark-8.2.0 (Spark 4.1.3), us-east-2; 1 primary + 1
  core m5.xlarge, on demand. Step `s-05806261J3BB0A4B9UNV`: `timeout --kill-after=120 2700
  spark-submit --master yarn --deploy-mode client --class scholarchain.spark.GraphRun …` (§1.0).
  Graph run `run1:5a1e3c00-0000-4000-8000-00000000e301`; parents Hadoop run 5 and entity
  resolution h3; config content the same as local runs 5 and 6.
- **Timeline (UTC, 2026-11-23):** cluster created 00:17:44Z; step started 00:22:00Z; Spark
  application 418.8 s; step completed with exit code 0 at 00:30:56Z (536 s); cluster terminated
  00:32:14Z (`ALL_STEPS_COMPLETED`). One attempt, no retry.
- **Cost (estimate, not a bill):** cluster lifetime 14.5 minutes, 2 nodes × 0.242 h at $0.2554 per
  node-hour ≈ $0.12, plus cents of S3 requests and storage.
- **Distributed execution (Spark event log):** `spark.master=yarn`, deploy mode `client`; the
  driver ran on the primary node and 1 YARN executor with 3 cores and 8 GiB on the core node
  (different hosts: `evidence-e301.txt` §5 shows the executor host differs from
  `spark.driver.host`).
  1,120 jobs, 1,288 stages, 0 failed stages; 11,009 tasks, 0 failed tasks. Tasks per stage: 1
  (432 stages), 2 (46), 3 (18), 4 (105), 5 (7), 8 (587; `spark.sql.shuffle.partitions=8`), 16
  (35), 40 (20), 48 (1), 59 (8), 72 (2), 80 (13), 120 (1), 128 (4), 176 (9). Shuffle read 236.8 MB
  / 1,771,966 records; write 235.4 MB / 1,753,564 records. Step stderr: 0 `ERROR` lines, 0 lost
  executors, 0 fetch failures.
- **Comparison with local run 5 (`CompareRuns`, same jar sources and config):** 127 folders each,
  the same set; **118 identical** (every node, edge, metric, community, component, k-core, bridge,
  path-evidence, temporal, integrity-violation, Neptune CSV and summary table except the work
  summaries). The 9 differences are all artifacts:
  - `semantic-summaries/type=work` (1 of 4 rows): only `textRef` (`s3a://…` against `file://…`)
    and the run ID inside `provenance`; environment artifact.
  - the 4 load manifests: only `path` (Parquet part-file UUIDs), `bytes` (723 of the 728 listed
    Parquet file entries are 26 bytes smaller on EMR; 5 differ by −309 (twice), +321, −24 and −25
    bytes; `evidence-e301.txt` §2; the causes are not established, possibly the Parquet writer
    string and compression; the row content of every table is identical per CompareRuns) and
    `sha256` (Neptune CSV: the run ID inside); file counts equal.
  - the run manifest: only the input URIs (S3 against local roots, same 24 inputs), `spark.master`
    and the nominal `startedAt`.
  - `reports/stages.json` and `reports/plans/`: timing and plan text, as between local runs 5
    and 6.
  - `reports/unresolved-mentions`: gzip bytes only; decompressed, 111 rows each, identical.

  `reports/counters.json`: all 330 counters identical. `_RUN_COMPLETE.json`: 982 files listed,
  every size and SHA-256 re-verified, 0 mismatches. The comparison is row content (`toJSON`), so
  Parquet schemas and footers are not compared.
- **Review R-I6 F4 items, now observed:** S3A credentials on the client-mode driver worked (every
  read and write used `s3a://` with the instance profile); the event log was written under
  `s3://<bucket>/spark-events/eventlog_v2_application_1795393248988_0001/`; the primary and core
  security groups have ingress only from the two EMR groups plus TCP 8443 on the primary from the
  AWS-managed prefix list `pl-eca74285`, no CIDR ingress; scala-library 2.13.17 at run time (the
  build used 2.13.18) caused no linkage error and the outputs equal the local run.

## 10. Earlier sample runs (S1 to S4R)

The figures below are the S1 run (job 1 only). The S1R rerun is recorded in the orchestrator's
ledger; the S5 real-data run of every job is §9.

Over the regenerated Hadoop run `run1:5a1e3c00-…-000000000005` and entity-resolution run h3
(`…-0000000000e1`), `local[4]`, 8 shuffle partitions: exit 0, 127 files in the marker. Nodes:
researcher 2105 (CLUSTERED 1730, SINGLETON 264, SINGLETON_UNDECIDED 111), work 542, topic 415,
venue 77, institution 411, author-mention 6178. Edges: `AUTHORED` 6178, `RESOLVES_TO` 6178,
`HAS_TOPIC` 1314, `PUBLISHED_IN` 147, `AFFILIATED_WITH` 1708. Violations:
`RESOLVED_WORK_YEAR_DISAGREEMENT` 68; `EDGE_ENDPOINT_MISSING` 0; `MENTION_WITHOUT_WORK` 0; every
other code 0. Windows: `w1985-2015`, `w2016-2020`, `w2021-2026`, headline `w1985-2026`, query
`w2015-2026`. 0 invalid input lines in every type.

**S3 run (jobs 1 to 5), 2026-11-21:** the same inputs, graph run `run1:5a1e3c00-…-0000000000f4`,
default master, 8 shuffle partitions, `checkpoint-interval` 2, H = 6, k = 16, default benchmark:
exit 0, 531 files in the marker. Components converged in 5 iterations. Per window (researchers,
components, largest, singletons): `w1985-2015` 973, 206, 43, 17; `w2016-2020` 301, 70, 19, 10;
`w2021-2026` 881, 137, 33, 1; `w1985-2026` 2105, 383, 54, 26; `w2015-2026` 1223, 207, 33, 10. The
component researchers equal job 3's researchers in every window. Default benchmark: 15 pairs; in
`w1985-2026` 10 FOUND (all within 2 hops), 3 NO_PATH_DIFFERENT_COMPONENT, 1 SAME_RESEARCHER, 1
UNKNOWN_RESEARCHER; the top researchers of the headline window have their works before 2016, so
they are not nodes of `w2016-2020`, `w2021-2026` or `w2015-2026` (all 15 UNKNOWN_RESEARCHER there).
Symmetry sample 12 pairs, 0 asymmetric; 0 hops without an edge; estimates for 14, 5, 19, 39 and 27
components (none truncated at 50 hops); every invalid-record and rejected-violation counter 0.

**S4 run (jobs 1 to 8 and the final metrics), 2026-11-21:** the same inputs, graph run
`run1:5a1e3c00-…-0000000000f5`, root `<scratchpad>/p6/s4-graph`, default master, 8 shuffle
partitions, `checkpoint-interval` 2, H = 6, k = 16, `communities.label-propagation-iterations` 20,
default benchmark (O10): exit 0, 778 files in the marker, 137 s. Components 5 iterations; k-core 3
iterations. Per window (researchers; communities, largest; cross-community edges; maximum
coreness): `w1985-2015` 973; 253, 28; 47; 21. `w2016-2020` 301; 87, 19; 17; 13. `w2021-2026` 881;
154, 33; 17; 28. `w1985-2026` 2105; 469, 33; 87; 28. `w2015-2026` 1223; 243, 33; 36; 28. **No
window converged** in 20 label-propagation iterations (`converged` false everywhere): every window
had pendant edges and stars, which oscillated under S4's synchronous updates without a self-vote
(superseded by S4R below). Community and
bridge-measure researchers equal component researchers, and the final `ResearcherMetricsV2` rows
equal job 3's researchers, in every window. Default benchmark: 75 queries (15 per window: 10
FOUND, 3 NO_PATH_DIFFERENT_COMPONENT, 1 SAME_RESEARCHER, 1 UNKNOWN_RESEARCHER in every window),
63 distinct pairs, no window skipped, symmetry sample 30 pairs, 0 asymmetric, 0 hops without an
edge; every invalid-record and rejected-violation counter 0. (pyarrow, version not recorded,
could not read the Parquet page statistics, so these figures come from `reports/counters.json` and the run
manifest; S5 reads the tables with Spark.)

**S4R run (job 6 `lpa-weighted-sync-selfvote-v1` with the connected split), 2026-11-21:** the
same inputs and configuration as S4 (`communities.label-propagation-iterations` 20), graph run
`run1:5a1e3c00-…-0000000000f6`, root `<scratchpad>/p6/s4r-graph`, default master: exit 0, 766
files in the marker, 130 s. Label propagation **converged in every window**, 7 iterations run in
all; the split's component propagation 3 iterations. Per window (converged, iterations; label
groups; groups split into parts; communities, largest; cross-community edges; components):
`w1985-2015` true, 6; 220; 2 into 6; 224, 22; 18; 206. `w2016-2020` true, 2; 72; 0; 72, 19; 2; 70.
`w2021-2026` true, 3; 142; 0; 142, 33; 5; 137. `w1985-2026` true, 6; 414; 3 into 8; 419, 33; 37;
383. `w2015-2026` true, 2; 219; 1 into 2; 220, 33; 14; 207. The counts reconcile: communities =
label groups − groups split + their parts in every window, and communities >= components (no
community spans two components). Of the 267 counters shared with the S4 run, only job 6's
counters changed: communities, cross-community edges, iterations and converged of the five
windows, and `largest` of `w1985-2015` (21 in all); every other shared counter (jobs 1 to 5, 7, 8
and the final metrics) is equal, and every
invalid-record and rejected-violation counter is 0. Connectivity of each community on the real
data is guaranteed by construction (the split) and tested on fixtures; it was not re-checked
independently from the Parquet output (pyarrow, version not recorded, could not read the files, §10 S4).
