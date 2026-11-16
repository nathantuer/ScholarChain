# B3 (hadoop-engineer): BLOCKED-ON human at item 8 (retention), report and verification (2026-11-09)

**Agent status:** BLOCKED-ON human. 23:59:52 to 00:27:10 CST (about 27 min of 75). Stopped at item 8 as the work order requires. **No file changed**; items 1-7 not started; no `sbt check` (nothing to test). No 40-minute note (stopped before it). No guard blocks.

## Conflict found (item 8)

1. **Automatic rename out of `_work/`:** `HadoopPipeline.scala:513-530` (`promote`) moves every `part-r-NNNNN.jsonl.gz` from `{root}/_work/hadoop/run=R/{job}/…` into `curated/`, `rejects/` or `reports/` with `fs.rename` (line 527), right after each job succeeds (calls at lines 211-224 job 1, 258-271 job 2, 295-301 job 3). Nothing of those files remains in `_work/`.
2. **Hadoop committer deletes `_temporary/` under `_work/`:** `HadoopPipeline.scala:455` sets the job output path to the `_work` staging dir; `JsonLinesOutputFormat` writes through `getDefaultWorkFile` (`Common.scala:431`), so the standard `FileOutputCommitter` runs. Its default job cleanup deletes `{staging}/_temporary/`, and abort deletes attempt dirs. Bundled `mapred-default.xml` shows algorithm version 2 (task-commit renames). This deletion is the agent's reading of Hadoop's documented behaviour; **not observed in a run**, and no test inspects `_work/`.
3. **No conflict:** no `delete` call in `src/main`; `fs.create(…, false)` never overwrites (`HadoopPipeline.scala:529, 534`, `Common.scala:433`); `promote` refuses a non-empty destination (515-516); nothing renames or deletes under `rejects/` or `reports/`.
4. **Docs mismatch:** `HADOOP.md:253` says "The pipeline never deletes or overwrites anything, in any of these directories" (contradicted by item 2); `HADOOP.md:238` describes the move without calling it removal from `_work/`. Not edited.

## Options (agent's)

- **(A)** Treat the rename into final destinations and the committer's own `_temporary` cleanup as part of writing output, not "automatic deletion". hadoop-engineer documents both exactly and may add a test showing `_work/` contents after a run.
- **(B)** `_work/` is never changed: promote by copy instead of rename; set `mapreduce.fileoutputcommitter.cleanup.skipped=true`; tests. Cost: a second copy of every output in `_work/`, leftover `_temporary` dirs until human cleanup.

## Orchestrator verification

- `git diff --stat -- modules` unchanged; `find modules datasets project tests build.sbt -newer D1-report-and-verification.md` → nothing. The test marker from D1 (`140d0746…9304`) stays current.
- Read `HadoopPipeline.scala:450-458, 510-536` and `HADOOP.md:236-262`: the rename and the `setOutputPath` lines are as reported; `HADOOP.md:253` says as quoted.
- **Leftover process:** the agent's read-only `find / -name 'hadoop-mapreduce-client-core-*.jar'` was still running in the background (whole-disk scan). The orchestrator killed it (PIDs 65824-65827, read-only, no data effect) and stopped the agent task so it could not resume on its own.
