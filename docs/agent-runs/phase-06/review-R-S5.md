# Review R-S5 (code-reviewer, 2026-11-21): REQUEST-CHANGES (0 BLOCKER, 0 MAJOR, 5 MINOR, 4 NIT)

Summary by the orchestrator. DR6-1 (the job 9 membership measures) was excluded, as instructed.

## Verified correct

- **Part 0:** F1 to F5, and the ComponentsJob failure-path unpersist. The reviewer re-derived the `splitIterations` literals and the corrected comment.
- **Job 9:** consecutive pairs only, the outer join with null deltas, the boundary coverage, and the schema order.
- **Job 10:** `ss1:` matches the reviewed formula, the textRef threshold is right, the IDs are stable across runs, and the executor-side writes are idempotent.
- **Job 11:** core headers, §6.8 cardinality, the RFC 4180 fixture byte for byte, the exclusions, all four manifests verified at run level, and the marker written last.
- **Release order and driver audit:** PASS.
- **SPARK.md §9:** spot-checked against the evidence files, and every number matches.
- **C1C2R3:** the community-ID validator, the nullability text and the status wording all hold.

## Findings

1. **MINOR:** some summary numbers are aggregates computed inside job 10 (the community's cross-community count and joint sum, the topic's work count), not "values of a written table" as the docs say. Their evidence is incomplete.
2. **MINOR:** untested paths:
   - the community-summary build;
   - a parse-back against the actual tables;
   - the long-text and textRef path through GraphRun, including the S3_VECTORS `.txt` entries.
3. **MINOR:** the `comparabilityNote` overstates. It says "only membership overlap is compared", although no overlap exists yet. It states uneven coverage on every row unconditionally. Coverage is per window, not per year.
4. **MINOR:** `intermediate/max-team-works` (permanent under O8, and the target of `maxTeamWorksRef`) is written after job 11, so it is not in the S3 load manifest.
5. **MINOR:** `validateRoot` rejects only encoded dot segments and `%2F`/`%5C`, not every `%`. This is documented in CONTRACTS.md §6.2 and §11.12. The ledger said "rejects `%`".
6. **NIT:** job 9 and 10 frames are never unpersisted.
7. **NIT:** the `splitMaxIterations` seam is not in the `execute` scaladoc.
8. **NIT (core):** stale "proposed, pending independent review" wording in four test comments; the `validateRoot` scaladoc lacks the encoded-segment rule.
9. **NIT:** ExportJob reads each CSV three times on the driver; the serial cost at EMR scale is not documented.

## Orchestrator ruling O17

- **Finding 5:** the narrower rule meets the work order's goal (no encoded `..` or separator can get through). It is documented with a reason (Hadoop R3-NIT-1), and `%20` and `%25` are legal in real S3 keys. **Accepted as a documented deviation from the C1C2R3 wording**, and the ledger is corrected below. The human may override this.
- **Findings 1 to 4, 6, 7 and 9:** go to the spark-engineer repair work order S5R, which waits for the R-FINAL-06 findings so that there is a single editing pass.
- **Finding 8:** a core comment NIT. It is deferred to the next domain-engineer work order (DR6-1 option A or B, if chosen), so that core is not edited twice.
