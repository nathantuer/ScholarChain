# Work order D1: dependency-updater, re-pin Spark and Hadoop to the EMR runtime

**Authority:** the human's decision of 2026-11-21 (`decision-register.md`, round 2, "EMR path"): re-pin from Spark 4.2.1 / Hadoop 3.5.0 to **Spark 4.1.3 / Hadoop 3.4.2**, matching EMR `emr-spark-8.2.0`. This is an approved minor-version downgrade.
**Edits:** only the two version values in `project/Versions.scala` (`spark`, `hadoop`). No structural change. **Budget: 60 minutes, hard.**

1. Before editing:
   - Confirm that `org.apache.spark:spark-core_2.13:4.1.3`, `spark-sql_2.13:4.1.3` and `org.apache.hadoop:hadoop-client-api:3.4.2` (and any other Hadoop artifact the build uses) exist on Maven Central. Use the build's own resolution, for example `sbt -batch update` after the edit, or a metadata lookup.
   - Check which Hadoop version Apache Spark 4.1.3 is built against (its POM `hadoop.version`). The comment in `Versions.scala` says the Hadoop pin is aligned with Spark's.
   - If Spark 4.1.3 is built against a different Hadoop than 3.4.2, stop and report. The human chose 3.4.2 to match EMR.
2. Change the two version literals. Comments are outside your edit permission (the guard masks only version literals). If a comment's version text becomes wrong, report it as BLOCKED-ON build-engineer for the comment only; do not edit it.
3. Run:
   - `sbt -batch update`;
   - `sbt -batch "Test/compile"`;
   - `sbt -batch "sparkAnalytics/test"`;
   - a vulnerability review of the changed artifacts: known CVEs for Spark 4.1.3 and Hadoop 3.4.2 compared with 4.2.1 and 3.5.0, with sources.
4. If compilation fails because `modules/spark` uses a Spark 4.2-only API, do not change any code. Report the exact errors; spark-engineer fixes them in S6 Part D.
5. `verifyBuildPolicy` (part of `sbt check`) checks the pins. Report what it says.

Before each sbt run, check with `ps` that no other sbt JVM is running. The full `sbt -batch check` is run by the orchestrator.

## Report

The dependency update report (`docs/agents.md` §3.3, P14) in the §7 contract: versions before and after, the commands and their exact results, the vulnerability review, and the risks.
