# Repair 03: storage-engineer, AWS service error codes in load reports

- **Finding:** reported by storage-engineer in repair-01 (risk): a load that stopped on a real AWS
  error copied a mixed-case service code (for example `AccessDeniedException`) into a report issue;
  `LoadReport` validation requires upper-snake codes, so the report was invalid and not written.
- **Routed owner:** storage-engineer (`work-order-repair-03-storage-engineer.md`).
- **Repair report (condensed from the verbatim hand-back):** STATUS COMPLETE.
  - New `load/IssueCodes.scala`: an upper-snake store code is kept; any other becomes
    `STORE_<ErrorClass>` (for example `STORE_AUTHORIZATION`, `STORE_THROTTLING`) with
    `; serviceCode=<original>` (sanitised, at most 128 characters) in the detail; a safety net maps
    any remaining non-code to `STORE_UNMAPPED_CODE` with `; originalCode=…`; exhausted retries stay
    `RETRIES_EXHAUSTED` with the original code in the detail. Applied in `ManifestReader`,
    `LoadSupport`, `NeptuneLoader`, `VectorLoader`, `MetricCacheLoader`. STORAGE.md §7.1 added.
  - Tests (23 new): IssueCodesSuite 7, NeptuneLoaderSuite 5, MetricCacheLoaderSuite 4,
    VectorLoaderSuite 5, S3ManifestVerifierSuite 2; real SDK exceptions (`AccessDeniedException`,
    `ThrottlingException`, `ProvisionedThroughputExceededException`, `NoSuchBucket`) built locally
    and mapped by the production `AwsErrors.fromThrowable`; each asserts a FAILED outcome, a written
    report equal to the returned one that passes `LoadReport.parse`, upper-snake codes only, and the
    original code kept in the detail.
  - Commands: one Bash python heredoc **blocked by the guard** ("BLOCKED by guard-dangerous.sh: Bash
    command references a secret path (.env*, secrets/, private keys, credential files, Terraform
    state)"; probable over-block, possibly a word such as "credentials" in the edit text); not
    retried; the edits were made with the Edit tool. `storage/test` run 1 exit 1 (2 failures: an old
    expected raw code updated to the mapped code; VectorLoader dropped the original code, fixed);
    scalafmt exit 0; run 2 exit 0: "Passed: Total 423, Failed 0, Errors 0, Passed 423, Ignored 4".
  - Agent-reported risk: the agent's final `storage/test` overlapped with an `sbt check` it did not
    start (a Stop-hook run), against §8.3 in spirit; the orchestrator re-ran the full check on a
    quiet tree.
- **Re-validation (orchestrator):** `sbt -batch check` exit 0 on a quiet tree: 257, 654, 147
  (1 ignored), 486, 423 (4 ignored), 44 passed, 0 failed (2,011);
  `inputs-sha256=1cd0d737f8947d1b62406937c53ac66ba2a8e5695443239e491dbef874fa0ccb` over 560 files.
  This also re-validates repair-01.
