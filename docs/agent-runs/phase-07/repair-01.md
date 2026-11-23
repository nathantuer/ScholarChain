# Repair 01: storage-engineer, review R-P7 findings m1, m2, m5, m6, n1-n4

- **Findings:** `review-report.md` (R-P7): m1 timed-out Neptune load not adopted on retry; m2
  cleanup-path errors dropped silently; m5 MetricCacheLoader duplicate keys detected only after a
  write; m6 no way to set ACTIVE (record the gap); n1-n4 documentation and small code items; plus
  STORAGE.md §14 entries for m3 and m4.
- **Routed owner:** storage-engineer (`work-order-repair-01-storage-engineer.md`).
- **Repair report (condensed from the verbatim hand-back):** STATUS COMPLETE.
  - m1: same-run retries adopt loads recorded by earlier invocations with the same manifest SHA-256
    from STARTED headers (as before) and from TIMED_OUT, FAILED and RUNNING steps of other earlier
    invocations, only while Neptune reports them running or completed for the same source
    (`NeptuneLoader.AdoptableStepStates`); SUCCEEDED steps of finished invocations are not adopted,
    so a reload still resubmits. A failed timeout `endStep` write is now a `STEP_NOT_RECORDED`
    issue. Tests: timed-out load adopted (adoptedLoads 2, submissions 3, each file sent once); a
    load Neptune reports failed is resubmitted.
  - m2: `OCCUPANT_NOT_RELEASED` (with the exact `abandon-load` command), `RUN_OUTCOME_NOT_RECORDED`,
    `LEDGER_NOT_FINISHED` (ERROR on a failed load; WARNING after a successful one, because a
    SUCCEEDED report may not carry an ERROR) in NeptuneLoader, VectorLoader, MetricCacheLoader and
    `LoadBook.finish`, each tested.
  - m5: duplicate (researcherId, windowLabel) rows checked in validation before any write;
    identical repeats skipped and counted, differing ones `DUPLICATE_KEY_CONFLICT`; two tests.
  - m6: STORAGE.md §15.2 records that nothing sets ACTIVE in Phase 7 (no CLI subcommand; `status`
    prints `ACTIVE: none`); no subcommand added.
  - n1: §15.3 cites T7's read of Spark-written Parquet; reading an EMR-written run from S3 remains
    not done. n2: `DynamoDbTableIT` everywhere. n3: `ItemCollectionSizeLimitExceededException` →
    SIZE_LIMIT, not retried (test). n4: `load-dynamodb` temporary directory deleted even when the
    load throws (test).
  - §14 items 28 (S3 404 vs 403 depends on `s3:ListBucket`) and 29 (`describeIndex` of an absent
    index depends on `s3vectors:GetIndex` on `index/*`), both `[U]`.
  - Commands: `storage/test` attempt 1 exit 1 (a fixture used the non-upper-snake code
    "AccessDeniedException", changed to "ACCESS_DENIED"); scalafmt exit 0; attempt 2 exit 0:
    "Passed: Total 400, Failed 0, Errors 0, Passed 400, Ignored 4". One guard block (a python
    heredoc carrying Markdown, B10), not retried; the edits were made with the Edit tool.
  - **New defect reported:** a load that stops on a real AWS error copies a non-upper-snake service
    code (for example `AccessDeniedException`) into a report issue, which makes the report invalid,
    so no report is written. Routed as repair-03.
- **Re-validation:** the orchestrator's `sbt -batch check` after repair-03 (see `repair-03.md` and
  `progress-ledger.md`).
