# Phase 6 bounded EMR Spark run e301: run report (README :1335-1336)

Assembled by the orchestrator on 2026-11-22 (local) / 2026-11-23 (UTC) from the fetched outputs, the
EMR step logs, the Spark event log and read-only AWS calls. The human executed the upload, the
`emr-run` apply and the fetch; the orchestrator observed the AWS state read-only afterwards. The
account ID is redacted. Supporting files are in `emr-run-e301/`; the scripts that produced them are
in `emr-run-e301/tools/`. **`emr-run-e301/evidence-e301.txt`** is the redacted output of
`tools/run-evidence.sh` (review R-EMR finding 1; the script applies the redaction itself): the field-level diffs, the manifest diffs, the
unresolved-mention and counter comparison, the marker re-verification, the event-log summary,
the step-log tallies and the read-only AWS outputs (cluster, step, security groups, compute state)
that this report quotes. `graphrun-stats-e301.txt` is the output of `tools/s5_stats.py`.

## 1. Identity and inputs

| Item | Value |
|---|---|
| Account / Region | `<ACCOUNT>`, us-east-2 |
| Cluster | `j-011248517OLQC0EIEAW0`, `scholarchain-graph-run-5a1e3c00-0000-4000-8000-00000000e301`, emr-spark-8.2.0 (Spark 4.1.3) |
| Nodes | 1 primary + 1 core m5.xlarge, on demand (plan `72d88fe2…e487`, review R-I6 APPROVE) |
| Step | `s-05806261J3BB0A4B9UNV`, `timeout --kill-after=120 2700 spark-submit --master yarn --deploy-mode client --class scholarchain.spark.GraphRun …` |
| Jar | `jars/scholarchain-spark-0.1.0-SNAPSHOT-6b04ed1c.jar`, SHA-256 `6b04ed1c…8cd0` |
| Config | `config/graph-emr-e301.conf`, SHA-256 `8b1c325e…cc6b` (same content as local runs 5 and 6) |
| Graph run | `run1:5a1e3c00-0000-4000-8000-00000000e301` |
| Parent runs | Hadoop `run1:…-000000000005` (78 files), entity resolution `run1:…-0000000000e1` (h3, 16 files) |
| Roots | `s3a://<bucket>/input/hadoop`, `s3a://<bucket>/input/er`, `s3a://<bucket>/output/graph`; bucket `scholarchain-emr-run-5d293c4dd02bdbc760ec3dea19` |

## 2. Execution timeline (UTC, from `describe-cluster`, `list-steps` and the step controller log)

| Event | Time |
|---|---|
| Cluster created | 2026-11-23T00:17:44Z |
| Cluster ready, step started | 00:21:59Z / 00:22:00Z |
| Spark application | 418.8 s (event log) |
| Step completed, exit code 0 | 00:30:56Z (536 s; controller: "Step succeeded with exitCode 0") |
| Cluster terminated | 00:32:14Z, `TERMINATED`, `ALL_STEPS_COMPLETED` |
| Results fetched (human) | 02:50:13Z, 983 graph-root files, marker SHA-256 `b53e254c…52ef` (`FETCH.txt` and the re-hashed marker: evidence §10) |
| Event logs fetched (orchestrator, S3 read) | `spark-events/eventlog_v2_application_1795393248988_0001/` (2 zstd parts, 22.0 MB) |

**Cost (estimate, not a bill):** the cluster lived 14.5 minutes. At the README §2 rate of $0.2554
per node-hour (EC2 + EMR fee + EBS), 2 nodes × 0.242 h ≈ **$0.12**, plus cents of S3 requests and
storage. One attempt, no retry. Well under the ~$3 target. Cost Explorer was not consulted (it lags
by up to a day).

## 3. Distributed execution (README gate: "real distributed transformations")

From the Spark event log (`eventlog-summary-e301.txt`) and `reports/stages.json`:

- `spark.master=yarn`, deploy mode `client`: the driver ran on the primary node, and 1 YARN executor
  with 3 cores and 8 GiB ran on the core node; the executor host differs from `spark.driver.host` (evidence §5). Dynamic allocation off.
- 1,120 jobs, **1,288 stages, 0 failed stages; 11,009 tasks, 0 failed tasks**.
- Tasks per stage (partition counts): 1 (432 stages), 2 (46), 3 (18), 4 (105), 5 (7), **8 (587;
  `spark.sql.shuffle.partitions=8`)**, 16 (35), 40 (20), 48 (1), 59 (8), 72 (2), 80 (13), 120 (1),
  128 (4), 176 (9).
- **Shuffle totals:** read 236.8 MB / 1,771,966 records; write 235.4 MB / 1,753,564 records; summed
  stage time 340.6 s. The largest shuffle writers were the Neptune export (`ExportJob.scala:148`,
  14.5 MB) and the coauthor-pair canonicalization (`CoauthorshipJob.scala:564`, 11.3 MB);
  `graphrun-stats-e301.txt` lists the top 12.
- **Stage DAGs:** 99 physical plans in `reports/plans/` (one per output table), 437 SQL executions
  in the event log.
- Step stderr: 0 `ERROR` lines, 0 lost executors, 0 fetch failures, 0 out-of-memory. Warnings are
  only "Broadcasting large task binary" (maximum 1,728.0 KiB, evidence §6, 17 times), "Asked to cache already cached
  data" (4), one plan-string truncation and the `spark.yarn.jars` fallback.
- Checkpointing: `checkpoint-interval = 2` for the iterative jobs (components 5 iterations, label
  propagation up to 7, k-core 3, path BFS 2 and 6 hops); the run's `_work/` folder was removed
  before the marker.

## 4. Output validation against the local reference (run 5)

Reference: local run 5 (`run1:…-0000000000fb`, same jar sources, same config, `local[*]`), which had
matched local run 6 in 124 of 127 folders (S6). Comparison by the test-scope `CompareRuns` tool
(every Parquet row rendered as JSON, normalized, sorted), plus field-level checks for every
difference (`compare-run5-vs-e301.txt`, `tools/`).

| Check | Result |
|---|---|
| Folder set | 127 and 127, identical |
| Content identical (CompareRuns) | **118 folders**: every node, edge, metric, community, component, k-core, bridge, path-evidence, temporal, integrity-violation, Neptune CSV and summary table except the work summaries |
| `semantic-summaries/type=work` (1 of 4 rows) | Field-level: only `textRef`, the absolute URI of the long-text file (`s3a://<bucket>/output/graph/…` against `file://…`), plus the run ID inside `provenance`. Text, IDs, metrics and evidence are equal. **Environment artifact.** |
| 4 load manifests | Field-level after normalizing the root: only `path` (Parquet part-file UUIDs), `bytes` (723 of the 728 listed Parquet file entries are 26 bytes smaller on EMR; 5 differ by −309 (twice), +321, −24 and −25 bytes; evidence §2; the causes are not established, possibly the Parquet writer string and compression; the row content of every table is identical per CompareRuns) and `sha256`. The Neptune CSV files have equal sizes and paths; only their SHA differs (the run ID inside). File counts per manifest are equal. **Expected.** |
| Run manifest | Only the input URIs (S3 against local roots, same 24 inputs), `spark.master` (`yarn`/`spark-conf` against `local[*]`/`default`) and `startedAt` (2026-11-22T18:00Z against 2026-11-21T18:00Z, both nominal per review R-I6 F3). **Expected.** |
| `reports/stages.json`, `reports/plans/` | Timing and plan text differ, as between local runs 5 and 6. **Expected.** |
| `reports/unresolved-mentions` | Decompressed: 111 rows each, identical (the gzip bytes differ). |
| `reports/counters.json` | **All 330 counters identical.** |
| `_RUN_COMPLETE.json` | 982 files listed; **every size and SHA-256 re-verified, 0 mismatches**; no unlisted file other than the marker itself; parents h3 and Hadoop run 5; 6 policy versions. |

**Verdict:** the EMR outputs are content-identical to the local reference run. Every difference
is a run ID, a storage URI, timing or plan text, or Parquet byte encoding. No genuine data
discrepancy was found. Limitation: the comparison is row content (`toJSON`); Parquet schemas
and footers are not compared. The same jar sources make a schema-only difference unlikely.

**Note for Phase 7 (not a defect in Phase 6):** stored references (`textRef`, load-manifest `path`)
use the `s3a://` scheme the job wrote with. Loaders that use the AWS SDK must map `s3a://` to
`s3://`.

## 5. README :1336 report items (EMR run)

- **Graph counts:** researchers 2,105 (1,730 clustered, 264 singleton, 111 singleton-undecided);
  works 542 in graph (1,421 resolved works input); topics 415; venues 77; institutions 411;
  author mentions 6,178. Edges: AUTHORED 6,178; RESOLVES_TO 6,178; HAS_TOPIC 1,314; PUBLISHED_IN 147;
  AFFILIATED_WITH 1,708; COAUTHORED_WITH (Neptune export) 16,403. All endpoint-missing and invalid
  counts are 0. Pair candidates mapped: 15,929 of 15,929.
- **Coauthor edges per window:** w1985-2015 2,443; w2016-2020 696; w2021-2026 3,123; w1985-2026
  6,224; query window w2015-2026 3,917. 0 truncated; 0 undated-only.
- **Components** (components / largest / singletons / researchers): w1985-2015 206 / 43 / 17 / 973;
  w2016-2020 70 / 19 / 10 / 301; w2021-2026 137 / 33 / 1 / 881; **w1985-2026 383 / 54 / 26 / 2,105
  (largest component 2.6% of researchers)**; w2015-2026 207 / 33 / 10 / 1,223.
- **Communities** (weighted synchronous label propagation `lpa-weighted-sync-selfvote-v1`, all
  converged): w1985-2015 224 (largest 22, 18 cross-community edges); w2016-2020 72 (19, 2);
  w2021-2026 142 (33, 5); w1985-2026 419 (33, 37); w2015-2026 220 (33, 14).
- **K-core** (`kcore-hindex-v1`, 3 iterations): max coreness 21 / 13 / 28 / 28 / 28 (windows in
  the order above).
- **Bridges:** participation coefficient (`PARTICIPATION_COEFFICIENT`); headline max 0.737, p99 0.5,
  mean 0.036. Definitions and limitations: SPARK.md §8f.
- **Metric distributions:** `metric-distributions-e301.txt` (P_r, C_r, T_r, A_r, M_r, W_r,
  coreness, bridge score; n, min, p50, p90, p99, max, mean, for all 5 windows). Headline window: C_r p50 4,
  p90 12, max 42; W_r p50 5, max 50; M_r max 28.
- **Path tests:** 63 benchmark pairs, 75 queries; per window 10 FOUND, 3
  NO_PATH_DIFFERENT_COMPONENT, 1 SAME_RESEARCHER, 1 UNKNOWN_RESEARCHER, 0 NOT_FOUND_WITHIN_H; 30
  symmetry checks; 0 asymmetric distances; 0 hops without an edge. Path-length estimates: 14 / 5 /
  19 / 39 / 27 components (size ≥ 10), 16 sampled sources, seed 20261121.
- **Temporal windows:** comparison w1985-2015, w2016-2020, w2021-2026; headline w1985-2026; query
  w2015-2026; bounds 1985-2026 from the data; 0 undated resolved works. Temporal change rows 9,960
  and 9,360; membership-change rows 1,245 and 1,170 per measure (4 measures).
- **Rejected integrity violations:** 0 rejected by any validator; 0 invalid output records. Counted
  diagnostics (D6-3, not run-failing): `DUPLICATE_SLOT_SPLIT_IDENTITY` 108,
  `RESOLVED_WORK_YEAR_DISAGREEMENT` 68; ambiguous coauthor links 412 in the headline window
  (265 researchers).
- **Exports and load manifests:** Neptune 80 files / 29,300 records; DynamoDB 40 / 5,483; S3 Vectors
  61 / 2,761; S3 628 / 145,019.
- **Output paths:** `s3://<bucket>/output/graph/graph/<family>/type=<type>/window=<w>/run=run-5a1e3c00-0000-4000-8000-00000000e301/`;
  run folder `…/graph/run=run-5a1e3c00-0000-4000-8000-00000000e301/` (run manifest, `reports/`,
  `_RUN_COMPLETE.json`). Local copy: `<private-backup>/p6-emr-e301/graph-root/` (not in Git).

## 6. Items left unverified before the run (review R-I6 F4): now observed

- **S3A credentials on the client-mode driver:** worked. Every read and write used `s3a://` with
  the instance profile.
- **EMRFS and the `spark-events/` marker:** the event log was written under
  `s3://<bucket>/spark-events/eventlog_v2_application_1795393248988_0001/`.
- **Security groups after launch (read-only, 2026-11-23):** primary and core groups have ingress
  only from the two EMR groups themselves (TCP, UDP and ICMP, all ports), plus TCP 8443 on the
  primary from the AWS-managed prefix list `pl-eca74285` (the EMR service). **No CIDR ingress
  (0.0.0.0/0 or other).** The rules stay on the groups until `base` is destroyed
  (`revoke_rules_on_delete = true`).
- **scala-library 2.13.17 at run time** (the build used 2.13.18): no linkage error; the outputs equal
  the local run.

## 7. Compute state after the run (read-only, 2026-11-23)

- `aws emr list-clusters --active` (us-east-2): **0**.
- `aws ec2 describe-instances` with state pending, running, stopping or stopped (us-east-2, all
  instances, no tag filter): **0 reservations**.
- `emr-run` Terraform state: still holds `aws_emr_cluster.graph_run`, the terminated cluster.
  Removing it is the human's `emr-run` teardown (README §6.1); see the acceptance file.
