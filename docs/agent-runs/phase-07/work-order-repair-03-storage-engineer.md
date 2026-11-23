# Work order repair-03: storage-engineer, AWS error codes in load reports

Budget: 30 minutes. Write `modules/storage/**` only. Follow
`docs/agent-runs/phase-07/storage-common-rules.md`. No AWS calls, no Git writes.

Defect reported by storage-engineer in repair-01 (risk section): report issue codes must be upper
snake (`Codes.isCode`, `ReportRecords.scala:29-31`), but a load that stops on a real AWS store error
copies the service's code (for example `AccessDeniedException`, from `AwsErrors.fromThrowable`) into
`LoadStop`/`Stop` and then into a report issue. `LoadReport` validation then rejects the report
(`REPORT_INVALID`) and no load report is written. The fakes use upper-snake codes, so no test caught
it.

1. Make every issue and rejected-record code that can carry a store or service error valid: map the
   service code to a stable upper-snake code (for example by `ErrorClass`, such as
   `STORE_AUTHORIZATION`, `STORE_THROTTLING`), and keep the service's original code and message in
   the issue detail (never credentials or record text).
2. Tests: for each loader (Neptune, metric cache, vector) and the manifest verifier, a store that
   fails with a real-looking service code (`AccessDeniedException`, `ThrottlingException`,
   `ProvisionedThroughputExceededException`, `NoSuchBucket`) still produces a valid, written load
   report whose detail keeps the original code.
3. Update STORAGE.md (§7 or §15) with the mapping.

Validation: the common rules' sbt commands; keep Markdown and dot-before-glob patterns out of Bash
command text (use the Write or Edit tool for Markdown). Report with the `docs/agents.md` §7 contract.
