# Phase 6 overnight execution: morning report (2026-11-21)

> **Superseded.** This report records the round 1 (overnight) state. Since then:
> - the human decided DR6-1 (option A) and signed off the stable IDs;
> - job 9 was completed;
> - the final re-review R-FINAL-06-2 returned APPROVE.
>
> The current status is in `readiness-report.md`.

**FINAL STATUS: PARTIAL.** Phase 6 is NOT accepted. Nothing was committed or pushed, and no AWS resource was created, changed or invoked.

- Ten of the 11 jobs are implemented, tested, reviewed and run on the real sample data.
- Job 9 (temporal) is partial. The missing measures need a change to a contract you approved (**DR6-1**), so I stopped there, as G6-0 requires.
- The final review R-FINAL-06 is **BLOCKED-ON the human (DR6-1)**, not APPROVE. Its stated path to APPROVE is DR6-1 (option A or B), the implementation, and a re-review.
- The bounded EMR run is outstanding because of an organization SCP deny.

All work-order, review and decision files are in `docs/agent-runs/phase-06/`. Evidence lives under the session scratchpad `p6/` (paths below), and backups of the inputs are in the private backup folder (`<private-backup>/p6-inputs-backup/`).

## 1. Work orders executed

**Stage 1**
- **P6-0, hadoop-engineer:** regenerate the Hadoop outputs and back them up.
- **C1C2, domain-engineer:** the Phase 6 core contracts. Repaired in C1C2R and C1C2R2; C1C2R3 followed review findings.
- **E1, entity-resolution-engineer:** the `_RUN_COMPLETE.json` marker, and run h3.
- **S0, spark-engineer:** smoke test.

**Stage 2**
- **S1** and its repair **S1R**: jobs 1 to 3 and the input layer.
- **S2**: real data and the coauthor slots.
- **S3**: jobs 4 and 5.
- **S4** and its repair **S4R**: jobs 6 to 8, with self-vote label propagation and a connected split.
- **S5**: jobs 9 to 11, two real-data runs and the report.
- **S5R**: 13 repairs from reviews R-S5 and R-FINAL-06.

**Reviews:** R-C1C2, R-C1C2-2, R-E1, R-S1, R-S1-2, R-S2, R-S3, R-S4, R-S4-2, R-S5, R-FINAL-06 and R-S5R.

**Read-only EMR check:** EMR release metadata, plus `emr-approval-request.md`.

## 2. Files changed (uncommitted; last commit `ec0466d`)

| Area | Files | What |
|---|---|---|
| `modules/core` | 40 | Phase 6 contracts: CONTRACTS.md §5.12-5.16, §6.3-6.8, §7.2, §10.3, §11.12; graph records, enums, validators, layouts, the run marker, `TimeWindow`, `ResolvedWorkYear`, `StableIds` (`pe1:`, `ss1:`); tests and vectors |
| `modules/entity-resolution` | 5 | `ResolveRun` writes the marker; `Resolved` aliases core `ResolvedWork`; tests; ER.md |
| `modules/spark` | 40 | SPARK.md; 11 jobs plus the input, output and run layers; 14 suites; 2 test-scope utilities |
| `docs/agent-runs/phase-06` | 34 | Decisions, ledger, work orders, reviews, the EMR request, DR6-1, this report |

## 3. Tests (exact; orchestrator `sbt -batch check`)

The final run after S5R: **exit 0**.

| Module | Passed |
|---|---|
| core | 474 |
| entity-resolution | 654 |
| spark | 135, 1 ignored |
| other | 34 |
| other | 257 |
| **Total** | **1,554, 0 failed** |

- markTestRun inputs-sha256 `87827ad2fc297550146f559fb37bb8b779cd1672032f7f14e401f61a873b6bee` over 466 files. The run took 1,559 s.
- Every earlier checkpoint hash is in `progress-ledger.md`. One failure (S1, a test timeout) was repaired in S1R.
- Ignored: one SparkSmokeSuite case, because `local-cluster` mode is unavailable without a Spark distribution.

## 4. Hadoop regeneration (P6-0)

- 15,929 match-candidate pairs were regenerated.
- All 36 part files common to both runs are byte-identical to run A.
- The match-candidate hashes match the record, and the pair set equals the independent reconstruction.
- Backed up as `hadoop-run-r` and `hadoop-run-a-original`.

## 5. Entity-resolution run h3

- h3 is byte-identical to h1 on all 14 non-manifest files.
- The manifest differs only in codeVersion, startedAt, the roots and the URI prefixes.
- The `_RUN_COMPLETE.json` marker is verified by the Spark input layer. h1 was not substituted.

## 6. Spark compatibility

- Scala 3.3.9 with Spark 4.2.1 (`Provided`, using the 2.13 artifacts) on Java 17.
- DataFrame, Row and RDD only; Java-API UDFs; no typed Datasets.
- The S0 smoke test passed. `local-cluster` is unavailable, so multi-process execution has not been verified.
- pyarrow cannot read the Spark 4.2.1 Parquet files; this is documented as a reader requirement in SPARK.md §8k.

## 7. The 11 jobs (status from R-FINAL-06)

| Job | Status |
|---|---|
| 1 Canonical graph | Done |
| 2 Coauthorship edges per window | Done |
| 3 Collaboration metrics (v2) | Done |
| 4 Components | Done |
| 5 Paths and path-length estimate | Done |
| 6 Communities | Done |
| 7 Bridges | Done |
| 8 k-core | Done |
| 9 Temporal | **Partial**: P, C, T, A, M, W, bridge score and coreness between consecutive windows. Component and community membership changes are **missing** (DR6-1). |
| 10 Semantic summaries | Done |
| 11 Export | Done: Parquet, Neptune CSV, and the NEPTUNE, DYNAMODB, S3_VECTORS and S3 manifests |

## 8. Local integration evidence (real sample)

- **Graph size:** 2,105 researchers, 542 works and 6,178 authorships. Headline coauthor edges: 6,224.

| Window | Edges | Components | Largest | Communities |
|---|---|---|---|---|
| w1985-2015 | 2,443 | 206 | 43 | 224 |
| w2016-2020 | 696 | 70 | 19 | 72 |
| w2021-2026 | 3,123 | 137 | 33 | 142 |
| w1985-2026 (headline) | 6,224 | 383 | 54 | 419 |
| w2015-2026 | 3,917 | 207 | 33 | 220 |

- Label propagation converged in every window.
- **Benchmark paths:** 10 FOUND, 3 NO_PATH_DIFFERENT_COMPONENT, 1 SAME_RESEARCHER and 1 UNKNOWN_RESEARCHER, in every window.
- **Integrity:** DUPLICATE_SLOT_SPLIT_IDENTITY 108 (as expected), RESOLVED_WORK_YEAR_DISAGREEMENT 68, everything else 0. No invalid or rejected records. `ambiguousCoauthorLinks` in the headline window: 412.
- **Reproducibility:**
  - graph-run-3 and graph-run-4 are identical by content in 122 of 125 folders, and all 317 counters are equal. Only the timing report, the plans and the gzip bytes differ.
  - The S5 runs 1 and 2 gave the same result.
  - Output is equal with 2 and with 8 partitions (tested).
- **Evidence:** `<scratchpad>/p6/graph-run-{1,2,3,4}`, the matching `.log` files, `s5r-compare.log`, `s5r-run3-stats.txt` and `check-s5r.log`.

## 9. Review verdicts

- **Contracts and entity resolution:** R-C1C2 and R-C1C2-2 APPROVE after repairs; R-E1 APPROVE.
- **Spark, rounds 1 to 4:** R-S1 to R-S4-2 resolved through the repairs (S1R, S4R, and the Part 0 carry-overs).
- **R-S5:** REQUEST-CHANGES (5 MINOR, 4 NIT), fixed in S5R.
- **R-S5R:** **APPROVE** (7 NITs left for the next Spark pass).
- **R-FINAL-06:** **BLOCKED-ON the human (DR6-1)**. Every other gate topic passes: distributed execution, no driver collection, algorithms, fixtures, windows, input integrity, output contracts, reproducibility, partitioning, and Phase 7 compatibility (with advisories).

## 10. Outstanding requirements

- **EMR bounded run (README :1335): NOT DONE.**
  - The organization SCP explicitly denies `elasticmapreduce` and `emr-serverless` in every region checked.
  - Options are in `emr-approval-request.md`: A, course staff; B, another account; C, a documented deviation. The estimate is about $1 per run, with a $5 cap.
  - Spark 4 runtime availability on EMR is a risk.
- **Job 9 membership measures (DR6-1).**
- **Human stable-ID sign-off** for `pe1:` and `ss1:`. Independent review approved both. The `ss1:` values changed in S5R (template grammar), but the formula did not.

## 11. Deviations and blockers

- **DR6-1 (blocker):** the missing temporal membership measures, as above.
- **O17:** `validateRoot` rejects only encoded dot segments and `%2F`/`%5C`, not every `%`. Documented and accepted; you may override.
- **O6:** real-data runs use the default master, because the guard over-blocks `local[4]`.
- **The Stop hook cannot pass on its own.** `sbt check` now takes 1,160-1,559 s, against the hook's 840 s budget. Floor 2 currently depends on the orchestrator check (§8.2). This needs a factory-engineer change or a faster test suite; I changed nothing.
- **Advisories:**
  - Phase 7: the Neptune CSV leaves out AuthorMention and RESOLVES_TO (they are in Parquet; this is a scoping question for you). `s3a://` versus `s3://` in the manifests.
  - Phase 8: S3 Vectors metadata size versus `evidenceIds` (unverified).
  - The 7 R-S5R NITs.
- **Earlier deviations:** ledger corrections (a count of 14 not 15; the C1C2R3 `%` wording). Background agents sometimes reported "stalled" after handing back, which did no harm.

## 12. Human approvals needed next

1. **DR6-1:** choose A (new additive record, recommended), B (extend the Phase 3 enum) or C (accept a deviation). See `decision-request-DR6-1-temporal-membership.md`.
2. **The EMR route** (A, B or C in `emr-approval-request.md`).
3. **Stable-ID sign-off** for `pe1:` and `ss1:`.
4. **Confirm** that pinning the windows to D6-4 satisfies "configurable year windows" (R-FINAL finding 6).
5. **Neptune scope:** are AuthorMention and RESOLVES_TO needed in the Neptune CSV?
6. **Accept or override O17** (the `validateRoot` rule).
7. **The Stop-hook budget** against the test duration (factory-engineer, with ratification).
8. **After all of the above:** the Phase 6 gate decision, and the commit (yours; with no Claude co-author trailer).
