# Review R-EMR (code-reviewer, 2026-11-22): REQUEST-CHANGES (0 BLOCKER, 1 MAJOR, 6 MINOR, 4 NIT)

Summary by the orchestrator. The scope is the EMR run e301 evidence, the comparison method,
SPARK.md (S8), the Terraform README (I7), redaction, and the README Phase 6 gate.

**Confirmed by the reviewer:**
- **Every count it recomputed is correct:** the graph, window, component, community, k-core, path, temporal, export and diagnostic counts; the event-log figures; shuffle; the distributions; the step time; the cost.
- **The comparison method is sound:** CompareRuns compares each Parquet table as a sorted multiset of normalized JSON rows. The `s3a://` normalization exists only in the explanatory `json_diff.py`. No path was found by which normalization could mask a data value.

| # | Severity | Finding | Disposition |
|---|---|---|---|
| 1 | MAJOR | Tool outputs and AWS reads were not archived. `work_diff.py` masked unreadable columns on both sides | **Fixed (orchestrator):** `tools/run-evidence.sh` reruns every check, and its redacted output is `emr-run-e301/evidence-e301.txt`. `work_diff.py` now fails on an unreadable column (12 of 12 columns read). `s5_stats.py` and `unresolved_cmp.py` are archived. |
| 2 | MINOR | SPARK.md states the cause of the −26-byte delta as fact; schema-only differences are not compared | **Fixed:** S8R hedged the wording, and SPARK.md and the report now state the limitation |
| 3 | MINOR | The separate-host claim was inferred | **Fixed:** `eventlog.py` compares the executor host with `spark.driver.host`; the result is True (evidence §5), cited in the report and in SPARK.md (S8R) |
| 4 | MINOR | The §8l opening contradicted the new e301 bullet | **Fixed (S8R)** |
| 5 | MINOR | README line 9 contradicted the read-only checks; the §1.4 heading still said "not by a run" | **Routed:** I7R |
| 6 | MINOR | `readiness-report.md` was stale | **Fixed:** supersession note added |
| 7 | MINOR | Private local paths in phase-06 files | **Fixed:** scratchpad, home and backup paths replaced with `<scratchpad>`, `<home>`, `<repo>` and `<private-backup>` in every phase-06 file |
| 8 | NIT | The distributions covered 4 of 5 windows | **Fixed:** all 5 windows |
| 9 | NIT | Core-site was "not observed" | **Fixed (S8R):** labeled as indirect evidence |
| 10 | NIT | Over-long lines | **Fixed:** S8R (lines it touched) and I7R |
| 11 | NIT | The account name appeared in the report | **Fixed:** removed |

**Re-review:** R-EMR-2 (focused on the dispositions above).
