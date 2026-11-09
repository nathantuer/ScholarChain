# Work order A1: build-engineer (Phase 4, package A)

**Owner:** build-engineer. **Scope:** `build.sbt`, `project/*`, `.gitignore`. Use the session scratchpad for throwaway spike projects. Do **not** write `modules/**`, `datasets/**` or `tests/**`. No other agent is running.

Read: `CLAUDE.md`, `docs/agents.md`, README "Phase 4" (lines 1107-1198), `docs/agent-runs/phase-04/prompt.md` and `decision-register.md` (P4-7, P4-8), and `docs/agent-runs/phase-03/human-gate.md` §5a item F3.

## 1. F3: dataset checks inside `sbt check` (human decision D4: "Integrate Python dataset tests and manifest validation into sbt check in Phase 4, with a pinned YAML dependency.")

- Add build tasks that run `python3 -B datasets/scripts/validate_manifest.py` and `python3 -B -m unittest discover -s datasets/tests` from the repository root, and fail on a non-zero exit.
  - Wire them into `check` so that `markTestRun` cannot write the marker unless they pass, consistent with how `markTestRun` already requires the policy and format checks and every test task (`project/TestMarker.scala`).
  - Set `PYTHONDONTWRITEBYTECODE=1` for the child process.
- **Pinned YAML dependency:** add a ledger entry, for example `Versions.pyyaml = "6.0.2"`. The task checks that the interpreter's `yaml.__version__` equals the pin, and fails with a clear message if it differs or is missing.
  - Do not `pip install` anything.
  - Record which interpreter is used (`python3` on PATH; locally Anaconda Python 3.13.5) and document that this is an environment prerequisite outside sbt's control.
- **`.gitignore`:** add a rule for `__pycache__/` and `*.pyc` (review 06 O1). Do not ignore anything else under `datasets/`.
- `verifyBuildPolicy` must still pass. Extend it only if a new ledger entry needs a policy rule.

## 2. P4-7: validate the Hadoop local runner early

- In a throwaway sbt project in the scratchpad that mirrors the `hadoop` project's settings, prove that a minimal **`org.apache.hadoop.mapreduce`** job runs through **`Job.waitForCompletion`** with `mapreduce.framework.name=local` and `fs.defaultFS=file:///`. Use the repository's exact versions: Scala 3.3.9, Java 17, `hadoop-client-api`/`hadoop-client-runtime` 3.5.0, a forked test JVM, and MUnit. The job must have its own Mapper, Partitioner and Reducer, a custom counter, and more than one reduce task, so it exercises the real shuffle and sort.
- Also check:
  - map-output compression (`mapreduce.map.output.compress=true`) with at least one codec that works without native libraries (try `DefaultCodec` and `GzipCodec`; report whether `SnappyCodec` works);
  - gzip-compressed final output (`FileOutputFormat.setCompressOutput`);
  - reading the counters back after the job.
- Find the minimal build changes the repository's `hadoop` project needs for this to work in `sbt check`: for example `Test / javaOptions` (`--add-opens`), a logging binding, or a test-scope dependency. If and only if the shaded client jars cannot run the local runner, add `hadoop-client-minicluster` (or the minimal required artifact) as a **test-scope** ledger entry at exactly `Versions.hadoop`, and report why.
- Apply those minimal changes to the `hadoop` project in `build.sbt` (and to `tests` if relevant). Do not add any source files under `modules/hadoop`: hadoop-engineer writes the real jobs.
- Report: the spike code (paste it), the exact command, the observed counters and output files, the codecs that worked, the JVM options needed, and any warnings (for example about native libraries).

## 3. Verification

Run `sbt -batch check`. Report the exit code, the Scala test counts, the Python test count (it must now appear inside `check`), the manifest-validation output, and the `markTestRun` line. Do not stage, commit or push. If a command or permission blocks you, stop and report BLOCKED-ON with the exact message; do not wait indefinitely. Report with the `docs/agents.md` §7 contract.
