# Work order R-FINAL-06: code-reviewer, final Phase 6 review

**Read only.** Verdict: APPROVE, REQUEST-CHANGES or BLOCKED-ON, with numbered findings (BLOCKER, MAJOR, MINOR, NIT) and file and line evidence. Never open `gold-set/labels/`.

## Sources

- README.md :1249-1348 (Phase 6 and its gate), :2247-2295, :640-668, :23-58.
- `docs/agent-runs/phase-06/decision-register.md`, `progress-ledger.md`, every `review-R-*.md` and every work order in that folder.
- `modules/core/CONTRACTS.md` (the Phase 6 sections), `modules/spark/SPARK.md`, `modules/entity-resolution/ER.md` (O5, §11.2, §13.5).

## Scope: the whole Phase 6 diff

- `modules/core/**` (C1C2, C1C2R, C1C2R2, C1C2R3)
- `modules/entity-resolution/**` (E1)
- `modules/spark/**` (S0 to S5, with their repairs)

## The review must explicitly address (G6-0 §9)

1. **All 11 required jobs:** for each, name the code, the tests and the output table, and say whether it meets README :1266-1326.
2. **Distributed execution:** real Spark DataFrame or RDD transformations, no local loops standing in for distributed work.
3. **No full-graph collection to the driver:** audit every `collect`, `take`, `head`, `first`, `count`, `toLocalIterator`, `limit…collect` and `parallelize` in `modules/spark/src/main`.
4. **Correct graph algorithms:** components, label propagation with self-vote and connected split, BFS paths with counts, the estimate, h-index coreness, the bridge measures, the temporal comparison.
5. **Known-graph fixtures:** the gate items at README :1343-1344, with literal expectations.
6. **Time-window correctness:** D6-4 windows, data-derived bounds, undated works excluded and counted, comparison only between consecutive comparison windows.
7. **Input integrity:** D4-5 discovery, markers, `_SUCCESS`, validators in executors.
8. **Output contracts:** core records, `GraphLayout`, the Parquet mapping, Neptune CSV, load manifests, `_RUN_COMPLETE.json`.
9. **Reproducibility:** run manifest, deterministic IDs, partition independence, and the two-run comparison of S5.
10. **Partitioning and shuffles:** documented per README :2251-2264.
11. **Downstream Phase 7 compatibility:** load manifests, Neptune CSV, DynamoDB keys, S3 Vectors summaries, excluded internal types.
12. **Open items** from earlier reviews that are not yet resolved.

**Note:** the bounded EMR run (README :1335) is outstanding because of an organization SCP deny (`emr-approval-request.md`). Record it, but it is not a code-review finding.

**Note:** job 9 lacks the component- and community-membership measures because the human-approved `TemporalChange` contract cannot express them (`decision-request-DR6-1-temporal-membership.md`, open). State whether job 9 meets README :1316 as it stands, and give the verdict you would give with and without DR6-1 resolved.
