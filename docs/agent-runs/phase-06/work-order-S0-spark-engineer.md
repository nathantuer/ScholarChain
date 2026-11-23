# Work order S0: spark-engineer, Scala 3 with Spark 4.2.1 compatibility smoke test

**Authority:** G6-0 (`docs/agent-runs/phase-06/decision-register.md`). Read README.md :1249-1348 and :1012-1017, `build.sbt` (project `sparkAnalytics`, `sparkTestJavaOptions`, `sparkJobAssemblySettings`; read only) and `project/Versions.scala` (read only).

**Offline only.** Owner: spark-engineer, the only editing agent running. Writes only `modules/spark/**`.

## Goal

Show, with one small test suite, whether the planned approach works in this build: DataFrame-native Spark from Scala 3, Spark `Provided`, Java 17. This is the first code in `modules/spark`, so keep it minimal but real.

## Items

1. `modules/spark/src/main/scala/scholarchain/spark/SparkSessions.scala`: a small factory for a local SparkSession used by tests and local runs:
   - master and app name as parameters;
   - `spark.sql.shuffle.partitions` as a parameter;
   - UI disabled;
   - `spark.sql.session.timeZone=UTC`;
   - a checkpoint directory parameter.
   - No AWS configuration.
2. `modules/spark/src/test/scala/scholarchain/spark/SparkSmokeSuite.scala` (MUnit). One SparkSession for the suite (`local[2]`, shuffle partitions 4), stopped at the end. Tests:
   - (a) **Explicit schema:** a DataFrame of a 5-edge graph built from `Row`s with a `StructType` (`researcherA`, `researcherB`, `year`). No `spark.implicits._`, no typed `Dataset[T]` of Scala 3 case classes.
   - (b) **Shuffle and join:** degree per researcher by `groupBy` and `count`, joined back to a node DataFrame. Assert exact degrees.
   - (c) **Closure and core classes:** `rdd.mapPartitions` (or `map`) with a Scala 3 lambda that calls core's pair canonical-order function (`scholarchain.core.ids.Pairs`; read its API) on each row. Assert the canonical pairs. This proves core classes and Scala 3 closures serialize to executors.
   - (d) **Java-API UDF:** `functions.udf(UDF1[...], DataTypes.StringType)` applied to a column. Assert the results.
   - (e) **Checkpoint:** set a temporary checkpoint directory; `df.checkpoint()`; the result equals the input.
   - (f) **Parquet:** write a DataFrame partitioned by one column to a temporary directory and read it back; rows and schema are equal; partition folders exist.
   - (g) **Iterative loop:** 3 iterations of a smallest-label propagation over the 5-edge graph (two components), with a checkpoint every iteration. Assert the component labels. This is a preview of the method, not the job.
   - (h) **`local-cluster[2,1,1024]`:** try once in a separate test. If it cannot start in this environment (for example no `SPARK_HOME`), mark the test as ignored with the exact reason in a comment, and report the observed error. Do not spend more than 10 minutes on it.
   - Each test asserts exact values. Temporary directories are deleted afterwards.
3. **Packaging check:** run `sbt -batch "sparkAnalytics/assembly"` and list the jar's top-level entries:
   - confirm `scala/` classes from scala-library 2.13 are absent and `scala3-library` classes are present (as `sparkJobAssemblySettings` intends);
   - confirm Spark classes are absent (`Provided`).
   - Report the jar size and the listing evidence.

## Rules

- **No build changes.** If something cannot work without one (a dependency, a setting), stop and report BLOCKED-ON build-engineer with evidence.
- **No AWS, no network** beyond what sbt already resolves from its cache.
- **Validation:** run `sbt -batch "sparkAnalytics/scalafmt; sparkAnalytics/Test/scalafmt"` once. Then run `sbt -batch "sparkAnalytics/test" > <scratchpad>/p6/s0-test.log 2>&1; echo "sbt exit=$?"`, at most 3 times. Check with `ps` that no other sbt JVM is running before each sbt run. No full check; the orchestrator runs it.
- **Off limits:** every other module, build files, staging or committing, `pkill`, `timeout`.
- **Budget: 45 minutes, hard.**
- **Guard blocks:** report verbatim; never retry them.
- **Report:** the report contract in `docs/agents.md` §7, including each test's pass, fail or ignored status, and the exact error text of any failure or incompatibility found.
