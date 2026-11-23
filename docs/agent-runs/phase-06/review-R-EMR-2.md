# Review R-EMR-2 (code-reviewer, 2026-11-22): REQUEST-CHANGES (0 BLOCKER, 0 MAJOR, 1 MINOR, 2 NIT)

Summary by the orchestrator. This focused re-review covers the R-EMR dispositions only. Findings
2-9 and 11 are verified fixed, and finding 10 is mostly fixed. Every count the reviewer
cross-checked against `evidence-e301.txt` matches. The redaction search across phase-06 is clean.

| Finding | Disposition |
|---|---|
| **MINOR-1a:** the fetch time and marker SHA are not archived | **Fixed:** evidence §10 now holds `FETCH.txt` (redacted) and the re-hashed marker (`b53e254c…52ef`). The report cites it. |
| **MINOR-1b:** "≤ 1.7 MiB" was unsupported | **Fixed:** evidence §6 prints the maximum broadcast size, 1,728.0 KiB. The report now cites it. |
| **MINOR-1c:** "−26 bytes per Parquet file" was supported for 3 files only | **Fixed, and the claim was corrected.** `json_diff.py` now prints every byte delta. 723 of the 728 listed Parquet file entries are −26 bytes; **5 differ by −309 (twice), +321, −24 and −25**. The earlier claim was wrong for those 5. The causes are not established: the `textRef` URI length difference (−56) does not explain −309. The row content of every table is identical per CompareRuns, and file counts per manifest are equal. The report and SPARK.md (S8R2) state exactly this. |
| **NIT-1:** two SPARK.md lines over 100 characters | Routed to spark-engineer: S8R2 |
| **NIT-2:** redaction was done outside the script | **Fixed:** `run-evidence.sh` now applies the redaction itself, and `evidence-e301.txt` is its direct output |

**Next:** a final confirmation, R-EMR-3.
