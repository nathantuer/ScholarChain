# Work order S6: spark-engineer, complete job 9 (DR6-1 option A) and the R-S5R NITs

**Authority:** the human's decision DR6-1 option A (`decision-register.md`, round 2). Depends on C1C2R4 (domain-engineer, accepted by the orchestrator's check).
**Common rules:** `spark-common-rules.md` (binding). **Edits:** `modules/spark/**` only. **Budget: 120 minutes, hard.**

Read first:
- `work-order-C1C2R4-domain-engineer.md`, and the new `TemporalMembershipChange` section of CONTRACTS.md §5.15, §6.6 and §6.7 as landed;
- `review-R-S5R.md`;
- `review-R-FINAL-06.md`.

## Part A: job 9 membership measures

1. Write `TemporalMembershipChange` rows for every consecutive comparison-window pair. Use the same pairing, absent-researcher rule and comparability-note rules as `TemporalChange`. The measures:
   - `COMPONENT_SIZE`, from job 4;
   - `COMMUNITY_SIZE`, from job 6, after the connected split;
   - `COMMUNITIES_CONNECTED`, from job 7;
   - `COMMUNITY_MEMBERSHIP_JACCARD`: the overlap of member sets, computed distributed. Never collect the member sets to the driver. For example, join the memberships of the two windows on the researcher, compute per-community-pair intersection counts by a group-by on (fromCommunity, toCommunity), and take the union as |A| + |B| − |A∩B|.
   - From R-C1C2R4: the Jaccard row's `fromValue` and `toValue` must be the community sizes used for the sets.
   - Membership rows must cite meaningful record IDs in their provenance (the researcher plus the community or component memberships used), not only the researcher ID.
   - The hand-computed test should also check its value against core `TemporalMembership.jaccard(researcherId, a, b)` (as landed in C1C2R5).
2. Build them before `analytics.release()` (as for jobs 9 and 10), or read the staged Parquet, and release any new cached frames.
3. Write the table under the new `GraphLayout` family, add it to the S3 load manifest (core schema version), and validate in the executors.
4. **Comparability note:** replace "membership changes are not yet reported (decision DR6-1)" with an accurate statement that membership changes are reported in `TemporalMembershipChange`, with community IDs never compared.
5. **Tests, with literal expectations:**
   - a researcher whose community splits between windows: the Jaccard computed by hand and written in the test comment;
   - a researcher absent in one window: overlap null, one side null;
   - component-size and community-size deltas;
   - communities connected;
   - partition independence (2 against 8);
   - an invalid row is counted and not written.
6. Update SPARK.md: §8i (job 9), the driver-action table if anything changes, the input tables with schema versions, and §9 for the new run.

## Part B: R-S5R NITs (all seven)

1. Record `splitMaxIterations` in the run manifest (`components.split-max-iterations`, with "default" when unset).
2. Add a SummariesSuite job-level test in which `SummariesOutput.release` takes the leftover-cache count from greater than 0 to 0, so the counter is shown firing.
3. State in SPARK.md the three limits of the executor-settings filter that R-S5R lists.
4. The new real-data runs (below) come after the final scalafmt pass; say so in the report.
5. Fix "1 average coauthors per paper" and check every other template for number agreement. The `ss1:` IDs may change, which is expected.
6. Remove or support the "pyarrow 19" version in SPARK.md. The `pyarrow` evidence on record does not name a version, so either remove the number or mark it as unverified.
7. A test that writes at least one max-team-works row and checks its manifest entry (records > 0, hash and bytes).

## Part C: cluster readiness (I1 finding F1; human decision "Fix F1; 1 primary + 1 core")

Read `report-I1-infra-engineer.md` and `work-order-I2-infra-engineer.md` (the spark-submit step).

1. `SparkSessions.scala:22-23, 51-52, 56` force `spark.driver.host` and `spark.driver.bindAddress` to 127.0.0.1 and set the builder master from GraphRun's `--master` (default `local[*]`). Change this so that a GraphRun launched by `spark-submit --master yarn --deploy-mode client` on EMR takes its master and driver address from spark-submit. For example: when `--master` is omitted, or the SparkConf already has `spark.master`, do not call `.master(...)` and do not force the loopback settings.
   - Keep the local behaviour and every existing test unchanged, including the loopback defaults for `local[...]`.
   - Document the cluster usage exactly in SPARK.md: the arguments, what is and is not set, and the checkpoint directory on `s3a://`.
2. Tests:
   - argument parsing for the cluster case;
   - the session settings chosen for a cluster master compared with a local master (unit level; no real YARN);
   - a pre-set `spark.master` is respected.
3. **Finding from I2:** `GraphRun.readConfigText` reads `--config` through the plain `new Configuration()` from `GraphRun.main`, which does not see `spark.hadoop.*` settings. On a cluster, read the config through the same Hadoop configuration the session uses, or document why the plain one is enough. The I2 Terraform sets `fs.s3a.endpoint.region` through `core-site`. Add a test.
4. Confirm by reading the code, and state it in SPARK.md: `--config`, the checkpoint directory and every input and output path work with `s3a://` roots on EMR, through the Hadoop file system.

## Part D: runtime pins (only if D1 has landed)

The human approved re-pinning to Spark 4.1.3 / Hadoop 3.4.2, to match EMR `emr-spark-8.2.0`. dependency-updater makes that change in work order D1, before S6.
- If D1 compiled cleanly, nothing is needed here.
- If D1 reported API breakages in `modules/spark` (any Spark 4.2-only API in use), fix them here. Keep the outputs identical, and the real-data comparison against run 3 must show it.

## Real-data runs (after the tests pass and after scalafmt)

Use the default master; no square brackets in Bash text. The other arguments are those of graph-run-3.
- `graph-run-5`, graph run `run1:5a1e3c00-0000-4000-8000-0000000000fb`;
- `graph-run-6`, graph run `…0000000000fc`.

Then `CompareRuns` of runs 5 and 6, and a counter diff of run 5 against run 3.

Report:
- the `TemporalMembershipChange` row counts per pair and measure;
- the Jaccard distribution (min, median, p90, max);
- the counts of absent researchers;
- invalid = 0.

## Report

The common report. Run `sbt -batch "sparkAnalytics/test"` before handing back; the orchestrator runs the full check.
