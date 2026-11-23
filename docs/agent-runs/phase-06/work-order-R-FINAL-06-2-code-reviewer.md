# Work order R-FINAL-06-2: code-reviewer, final Phase 6 re-review after DR6-1 option A

**Read only.** Verdict: APPROVE, REQUEST-CHANGES or BLOCKED-ON, with numbered findings. Never open `gold-set/labels/`. Budget: 75 minutes.

## Sources

- `review-R-FINAL-06.md`: its verdict conditions for option A are the membership measures with the hand-computed Jaccard test, a corrected comparability note, and a re-review.
- `decision-register.md`, round 2 (all human decisions, including the EMR path).
- `progress-ledger.md`, from "Round 2" on.
- Work orders and reviews: C1C2R4, C1C2R5, D1, B1, S6, R-C1C2R4, R-DCB, R-S5R.
- README :1249-1348.
- `modules/core/CONTRACTS.md` §5.13, §5.15, §6.6 and §6.7; `modules/spark/SPARK.md` (§1.0, §8i, §8j, §9).

## Scope

1. **Job 9 complete against README :1315-1318:**
   - `TemporalMembershipChange` rows for the four measures between consecutive windows;
   - the Jaccard computed distributed, with member sets never collected;
   - the hand-computed split-community test, checked against core `jaccard`;
   - the absent-researcher cases;
   - partition independence;
   - the invalid-row path;
   - provenance IDs;
   - the corrected notes for `TemporalChange` and the membership rows.
2. **S6 Part B:** all seven R-S5R NITs resolved.
3. **S6 Part C, cluster readiness (F1):** `SparkSessions.plan`, `SessionPlan`, `ClusterConf`; the `GraphRunArgs.master` option; `launchConfiguration` for `--config` (the I2 finding); `ClusterSessionSuite`.
   - Is local behaviour unchanged? Is the cluster path correct for `spark-submit --master yarn --deploy-mode client` with no GraphRun `--master` (`infra/terraform/emr-run/main.tf` step)?
   - Are `s3a://` roots, the config and the checkpoints documented and correct?
4. **D1 consistency:** the Spark 4.1.3 / Hadoop 3.4.2 pins, and no stale version text.
5. **Real-data evidence:** graph-run-5 and graph-run-6 (`<scratchpad>/p6/s6-runs.out`, `s6-diff-3-5.txt`, the CompareRuns output, `s6-membership-stats-2.log`), compared against SPARK.md §9.
6. **The whole Phase 6 gate again** (README :1339-1347), with the 12 topics of `work-order-R-FINAL-06-code-reviewer.md`. Recheck only what changed since R-FINAL-06 and confirm that the rest still holds.
7. **Known open items, to record and not count as findings:**
   - the bounded EMR run (prepared in `infra/terraform`, not executed; needs the human);
   - the Stop-hook budget;
   - the guard rule for the upload script;
   - the location of the Terraform pins in the ledger;
   - the read-only AWS profile;
   - the scala-library 2.13.17 run-time risk.

The orchestrator's `sbt -batch check` result for the current tree is at `<scratchpad>/p6/check-final.log`: exit 0, 1,578 tests, inputs-sha256 `1d88e7e9…`. It comes after the cleanup passes C1C2R6, B2 and I3, which are also in scope; they are listed in the ledger. The scratchpad is `<scratchpad>`.
