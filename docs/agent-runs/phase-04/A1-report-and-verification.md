# Package A1: build-engineer report (condensed) and orchestrator verification

## Report (as returned): STATUS COMPLETE

- **F3:**
  - New `project/DatasetChecks.scala` with three root tasks, each run with `PYTHONDONTWRITEBYTECODE=1`, a timeout, and a log under `target/dataset-checks/`:
    - `datasetPythonEnv` (python3 on PATH; PyYAML must equal `Versions.pyyaml = "6.0.2"`);
    - `datasetManifestValidation`;
    - `datasetPythonTests` (also requires `Ran N>0` and `OK`).
  - Wired into `markTestRun`: the env check runs with the policy and format checks; validation and tests run with every `Test / test`, before the marker is written.
  - `verifyBuildPolicy` gained `checkExactPin` for the PyYAML pin.
  - `.gitignore` gained `__pycache__/` and `*.pyc`.
  - Negative paths shown: system Python without yaml exits 1; a fake yaml 5.4.1 gives "PyYAML version mismatch", and `markTestRun` exits 1 with the marker not written (mtime unchanged).
- **P4-7 spike** (scratchpad `hadoop-spike/`):
  - A real `org.apache.hadoop.mapreduce` job (`TokenMapper`, `FirstCharPartitioner`, `SumReducer`, enum counters, 3 reducers) ran through `Job.waitForCompletion(true)` with `mapreduce.framework.name=local` and `fs.defaultFS=file:///`, on Scala 3.3.9, Java 17.0.17 and Hadoop 3.5.0 (shaded client, Provided).
  - 4/4 passed in the spike, on the repository's `hadoop` Test classpath and on the `tests` classpath.
  - Counters: InputLines 4, Tokens 10, ReducedKeys 5, MAP_OUTPUT_RECORDS 10, REDUCE_INPUT_GROUPS 5. Map-output compression worked with DefaultCodec, GzipCodec and SnappyCodec (through `snappy-java`, not native libraries); gzip final output read back. The partitioner placed keys as predicted.
  - **No JVM options, no minicluster and no extra dependency needed.** The `build.sbt` change for `hadoop` is a comment only.
- **Notes for hadoop-engineer:**
  - (a) With no SLF4J binding, task exceptions are invisible in test logs; a test-only `slf4j-simple` works in the spike (not added).
  - (b) Set `mapreduce.jobtracker.staging.root.dir`, `hadoop.tmp.dir` and `mapreduce.cluster.local.dir` to a temporary folder, or the local runner stages under `/tmp/hadoop`.
- **Guard block:** `find /tmp/hadoop -depth -type d -empty -exec rmdir {} +` was blocked ("deletes files through find -delete or -exec rm") and not retried. About 35 empty directories remain under `/tmp/hadoop/mapred/staging/` (outside the repository): **manual cleanup for the human, optional**.

## Orchestrator verification (§8.2)

`sbt -batch check`: **exit 0**.
- `verifyBuildPolicy … PyYAML pin … OK`
- `datasetPythonEnv: OK: /opt/anaconda3/bin/python3 (Python 3.13.5), PyYAML 6.0.2`
- `datasetManifestValidation: … (4 selected datasets, 5 candidates)`, OK
- `datasetPythonTests: OK: Ran 238 Python tests (exit 0)`
- core `Passed: Total 177`; tests `Passed: Total 16`
- `markTestRun: wrote .claude/.last-test-run (inputs-sha256=20c9dd9b985775469764ff7e11312d07f44e18ad3fdf42c5a4ad77b69d5b6312 over 151 relevant files)`, equal to build-engineer's value

Changed files: `.gitignore`, `build.sbt`, `project/{BuildPolicy,TestMarker,Versions}.scala`, new `project/DatasetChecks.scala`. No `__pycache__` under `datasets/`. **Accepted.**

**Test totals inside `sbt check` from now on:** 193 Scala + 238 Python + manifest validation.
