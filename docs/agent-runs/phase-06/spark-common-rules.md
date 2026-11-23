# Common rules for the Phase 6 Spark work orders (S1 to S5)

Every Spark work order (spark-engineer) includes these rules.

## Sources

- README.md :1249-1348 (Phase 6 and its gate), :2247-2295 (per-job documentation and layout), :640-668 (graph model), :23-58 (research questions).
- `modules/core/CONTRACTS.md`: the Phase 6 sections added by work order C1C2 (approved 2026-11-21, G6-0), §4 (pairs), §4.3 to §4.5 (consolidation, undated works, mention-pair mapping), §5, §6.
- `docs/agent-runs/phase-06/decision-register.md` (DP-4, DP-6).
- `modules/spark/SPARK.md`: created in S1 and extended by every later order. It holds, per job, what README :2251-2264 requires: input and output tables with schema versions, window, partition columns, repartition and coalesce, join strategies, broadcast assumptions, caching, checkpoints, expected shuffle boundaries, driver memory assumptions, invariants and counters.

## Engineering rules

- **DataFrame-native.** Use `Row` and explicit `StructType` schemas that follow the core Parquet mapping (`CONTRACTS.md`). No `spark.implicits._`, no typed `Dataset` of Scala 3 case classes, no Scala-lambda `udf` (use the Java-API UDF if needed). Proven in S0.
- **Never collect graph-sized data to the driver.** Allowed on the driver: counts, small histograms, bounded result sets with a documented limit (benchmark paths, sampled sources, configuration), and fixture-sized test data. Every `collect`, `take`, `toLocalIterator` or `count` in main code carries a comment saying why it is bounded. The code-reviewer checks every one.
- **Core is the source of truth.** Build IDs with core `StableIds`, consolidate pairs with core's rules (`Pairs`, `PairConsolidation` semantics), and validate every output record with the core validator, inside executors, before writing. A record that fails validation is a counted `IntegrityViolation` and is never written as data, unless the contract says the run must fail.
- **Explicit partitions.** Repartition by the join key before iterative joins. Set `spark.sql.shuffle.partitions` from configuration. Document each shuffle boundary in SPARK.md.
- **Checkpoints** every k iterations in iterative algorithms, to a run-scoped directory under the graph root's `_work/`, removed only after the run succeeds.
- **Determinism.** Every tie is broken by the smallest ID in byte-wise UTF-8 order. Outputs are independent of partition count; test this with 2 and 8 partitions where cheap.
- **Windows:** `TimeWindow` from core; the outer bounds come from the input's dated works and are recorded in the run manifest. Undated works are excluded and counted (§4.4).
- **Duplicated slots (D6-3):** never merge or drop researchers or edges; flag and count them.

## Tests

- Small hand-checkable fixtures with the expected values written out in the test (README :2295, gate :1343-1344).
- A local integration test over a small synthetic curated and entity-resolution tree, written by the test with core codecs. Never read the real HP5 or entity-resolution outputs in unit tests.
- The real-data run is a separate command (S5), not a test.
- Spark job suites set an explicit `munitTimeout` (for example 5 minutes). MUnit's 30-second default fails under load (the S1 check failure).
- Every implemented counter, violation code and failure path has a test that makes it fire; asserting only zero is not enough (R-S1 finding 1). Expected values are literals, not computed at run time.

## Validation (every order)

- Run `sbt -batch "sparkAnalytics/scalafmt; sparkAnalytics/Test/scalafmt"` once at the end.
- Run `sbt -batch "sparkAnalytics/test" > <scratchpad>/<wo>-test.log 2>&1; echo "sbt exit=$?"`, at most 3 times.
- Check with `ps` that no other sbt JVM is running before each sbt run.
- No full check; the orchestrator runs `sbt -batch check`.

## Limits

- **Writes:** only `modules/spark/**`. No build changes; a needed one is BLOCKED-ON build-engineer, with evidence.
- **Contracts:** if a core contract is missing or wrong for the job, stop and report BLOCKED-ON domain-engineer with the exact gap. Never work around it with an ad hoc schema.
- **No AWS, no network, no labels** (never open `gold-set/labels/` or the private queue root).
- **Off limits:** staging or committing, `pkill`, `timeout`.
- **Guard blocks:** report verbatim; never retry them. Keep Markdown out of Bash command text: write files with the Write and Edit tools (known guard over-block B10). Keep glob characters (`[`, `*`, `?`) out of Bash command text that also contains a redirect (an S1R over-block on `local[4]`): rely on `GraphRun`'s default master, or put the master in the configuration file.
- **Budget:** stated in each work order. At the budget, stop and return a partial report.
- **Report:** the report contract in `docs/agents.md` §7, plus each test's name and result, and every `collect`/`take`/`count` in main code with its bound.
