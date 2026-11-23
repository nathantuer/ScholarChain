# Work order repair-01: storage-engineer, findings from review R-P7

Budget: 60 minutes. Write `modules/storage/**` only. Follow
`docs/agent-runs/phase-07/storage-common-rules.md`. No AWS calls, no Git writes. Read
`docs/agent-runs/phase-07/review-report.md` (findings with the reviewer's file:line evidence).

1. **m1:** a same-run retry adopts loads recorded by earlier invocations whose steps ended FAILED or
   TIMED_OUT when Neptune still reports the load running or completed (same manifest SHA-256, same
   source), instead of resubmitting; do not discard `endStep`'s result (report an issue when that
   write fails). Test timeout-then-retry: the running load is adopted, not resubmitted.
2. **m2:** when a cleanup-path write fails (`markFailed`, `recordOutcome`, `finishRun`, the vector
   and metric equivalents), add a report issue (for example `OCCUPANT_NOT_RELEASED`,
   `LEDGER_NOT_FINISHED`) that names the human's next step (`abandon-load`). Test each.
3. **m5:** `MetricCacheLoader` rejects duplicate (researcherId, windowLabel) rows in validation
   (`DUPLICATE_KEY_CONFLICT` for differing content; identical duplicates counted and skipped, as the
   vector loader does) before any write. Test both.
4. **m6:** record in STORAGE.md §15.2 that nothing sets `ACTIVE` in Phase 7 (`activate` has no CLI
   subcommand) and who would add it (a later work order); do not add a new AWS-writing subcommand.
5. **n1-n4:** update §15.3 (T7 read Spark-written Parquet; cite `docs/agent-runs/phase-07/test-report.md`);
   rename `DynamoDbIT` to `DynamoDbTableIT` in §14; classify
   `ItemCollectionSizeLimitExceededException` as non-retryable (test); delete the `load-dynamodb`
   temporary directory after use (test where practical).
6. **§14 additions (from m3, m4):** S3 404-versus-403 for a missing object depends on
   `s3:ListBucket`; `describeIndex` of an absent index depends on `s3vectors:GetIndex` being granted
   on the index ARN pattern. Both `[U]`, checked by the `RequiresAws` suites.

Validation: the common rules' sbt commands (`storage/scalafmt`, `storage/Test/scalafmt`,
`storage/test` at most 3 times); keep Markdown and dot-before-glob patterns out of Bash command text.
Report with the `docs/agents.md` §7 contract, one line per finding.
