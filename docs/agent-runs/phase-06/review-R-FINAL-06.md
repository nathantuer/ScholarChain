# Review R-FINAL-06 (code-reviewer, 2026-11-21): BLOCKED-ON the human (DR6-1)

Summary by the orchestrator.

**Verdict now: BLOCKED-ON the human (DR6-1).** Job 9 does not meet README :1316-1317. Every other gate item at README :1341-1347 passes on the evidence read.

**Verdict if DR6-1 is resolved:**
- With option A or B: APPROVE, once three things are done:
  - the membership measures are implemented with the hand-computed Jaccard test;
  - the comparability note is corrected;
  - a re-review confirms both.
- With option C: APPROVE only if the human's acceptance of the deviation is recorded and the comparability note is corrected.
- APPROVE never covers the EMR run (SCP) or the human sign-off on the `pe1:`/`ss1:` stable IDs.

## Topics

| Topic | Result |
|---|---|
| 1. Eleven jobs | Jobs 1 to 8, 10 and 11 meet the README. Job 9 is partial. |
| 2. Distributed execution | PASS |
| 3. Driver collection | PASS (44 locations audited) |
| 4. Algorithms | PASS |
| 5. Known-graph fixtures | PASS (literal expectations) |
| 6. Windows | PASS |
| 7. Input integrity | PASS |
| 8. Output contracts | PASS |
| 9. Reproducibility | PASS, with finding 3 |
| 10. Partitioning and shuffles | PASS, with finding 10 |
| 11. Phase 7 compatibility | PASS, with advisories 4, 5, 9, 12 and 13 |
| 12. Open items | listed below |

## Findings

1. **MAJOR (DR6-1):** job 9 is partial.
2. **MINOR:** the comparability note on every temporal row claims "only membership overlap is compared". CONTRACTS.md §5.13 has the same text.
3. **MINOR:** jobs 9 to 11 have no test that the output is the same with 2 and 8 partitions.
4. **MINOR:** pyarrow cannot read the Parquet output, and the manifests declare `parquet` without stating a reader requirement.
5. **MINOR (scoping):** the Neptune export leaves out AuthorMention vertices and RESOLVES_TO edges, which README :640-663 lists. They are in Parquet.
6. **NIT (human):** the windows are pinned to the D6-4 cuts, while README :1278 says "configurable year windows".
7. **NIT:** the `validateRoot` `%` wording. Already ruled (O17).
8. **NIT:** the whole Hadoop configuration is sent to the executors inside the task closure, so it would carry any S3A keys set in it.
9. **NIT:** the target of `maxTeamWorksRef` is in no manifest (same as R-S5 finding 4).
10. **NIT:** SPARK.md §8j and §8k do not list their input tables with schema versions.
11. **NIT:** the templates say "1 publications" (the fix changes the `ss1:` IDs).
12. **NIT (Phase 8):** S3 Vectors filterable-metadata size versus `evidenceIds`. Unverified.
13. **NIT (Phase 7):** `s3a://` versus `s3://` URIs for the Neptune loader. Unverified.

## Open items (topic 12)

- DR6-1.
- The EMR run, blocked by the SCP.
- The human sign-off on the `pe1:`/`ss1:` IDs.
- `local-cluster` has not been verified.
- The Stop hook's budget is 840 s, but `sbt check` takes 1,384 s.
- The pyarrow readback.
- Phase 9 must use one H.
- The unresolved-mentions report is not a core record.
- The Neptune reload parameters.
- The guard over-blocks glob characters (O6).
- The R-E1 NIT on ER.md:862.

## Orchestrator ruling O18

These findings go to the spark-engineer repair work order **S5R**, together with R-S5 findings 1 to 4, 6, 7 and 9:
- finding 2, reworded for the current state;
- findings 3, 4, 8 and 10;
- finding 9 (= R-S5 finding 4);
- finding 11, done now, before any Phase 8 dependency on the `ss1:` IDs;
- findings 12 and 13, documented as Phase 7 and 8 notes.

The rest:
- **Finding 5:** recorded as a human scoping question, with no code change.
- **Finding 6:** goes to the human at the gate.
- **The core text in finding 2 (CONTRACTS.md §5.13):** handled with DR6-1.
