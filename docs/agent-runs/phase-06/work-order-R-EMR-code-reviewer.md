# Work order R-EMR: code-reviewer, focused review of the EMR run evidence and the Phase 6 gate

**Read-only.** Budget: 30 minutes. Do not repeat the completed code audits (R-FINAL-06-2 APPROVE
covers the Phase 6 code; R-I6 APPROVE covers the `emr-run` plan). Review only what is new since
then.

## Scope

1. `docs/agent-runs/phase-06/emr-run-report-e301.md`: is every claim supported by the evidence
   files in `docs/agent-runs/phase-06/emr-run-e301/` (`graphrun-stats-e301.txt`,
   `eventlog-summary-e301.txt`, `metric-distributions-e301.txt`, `compare-run5-vs-e301.txt`,
   `preflight-e301.log`, `emr-run.plan.redacted.txt`) and by the scripts in `emr-run-e301/tools/`?
   Flag any number, verdict or "identical" claim that the files do not support, and any
   difference explained away without evidence.
2. The comparison method: `modules/spark/src/test/scala/scholarchain/spark/CompareRuns.scala` and
   `emr-run-e301/tools/*.py` (work-summary field diff, manifest normalization, marker
   re-verification, event-log summary, distributions). Is the "content-identical apart from run ID,
   URI, timing, plans and Parquet bytes" verdict sound? Could a real data difference hide in the
   normalization (for example the `-26 bytes` Parquet size delta, or the `s3a://` root replacement)?
3. `modules/spark/SPARK.md` changes from work order S8 (§9a and the edited lines) and
   `infra/terraform/README.md` changes from work order I7: accurate against the run report? No
   invented results?
4. The README Phase 6 gate (README :1339-1347), item by item, against the evidence for this phase
   (`readiness-report.md`, `review-R-FINAL-06-2.md`, SPARK.md, the run report). The gate's "Code
   review returns APPROVE" item is decided by your verdict together with R-FINAL-06-2.
5. Redaction: no AWS account ID, credential, or private local path (`/Users/…`, the scratchpad
   path) in the new or changed files under `docs/agent-runs/phase-06/`, `modules/spark/SPARK.md`
   or `infra/terraform/README.md`.

## Not in scope

Gold-set labels (never open `gold-set/labels/`); re-auditing code; Terraform state files (denied);
running anything.

Return APPROVE, REQUEST-CHANGES or BLOCKED-ON, with findings ranked BLOCKER, MAJOR, MINOR or NIT,
each with `file:line` evidence.
