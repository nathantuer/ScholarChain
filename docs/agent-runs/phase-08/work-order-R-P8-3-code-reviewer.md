# Work order R-P8-3: code-reviewer, delta re-review of repair-03, repair-04, repair-05

Budget: 30 minutes. Read-only. Your previous review: `docs/agent-runs/phase-08/review-R-P8-2.md`.
Orders: `work-order-repair-04-storage-engineer.md`, `work-order-repair-05-rag-engineer.md`; repair-03
(infra) is summarized in `progress-ledger.md`. Agent reports are summarized in `progress-ledger.md`
("Review and repair round").

Changed files:

- storage (repair-04): `aws/AwsErrors.scala` (`credentialFailure`, `CREDENTIALS_UNAVAILABLE`),
  `embedding/EmbeddingIngestRunner.scala` (`s3PutRequests`), `embedding/ManifestReading.scala`,
  tests `AwsErrorsSuite`, `EmbeddingIngestRunnerSuite`, `EmbeddingRepairSuite`; STORAGE.md §16.0
  items 24-27.
- rag (repair-05): `embed/Providers.scala`, `embed/Descriptors.scala`, `cli/LiveWiring.scala`,
  `cli/RagCorpusMain.scala`, new `cli/CorpusRejectedFile.scala`, `corpus/CorpusBuilder.scala`,
  `rag-ingest.example.conf`, RAG.md §12 item 8 and §12.3, and tests `CorpusCliSuite`,
  `LiveWiringSuite`, `CorpusBuilderSuite`, `ProviderSuites`, `live/LiveSuites`.
- storage (repair-06, after the orchestrator's failed check): `EmbeddingIngestRunner.scala` counter
  finish order (`s3PutRequests` and `dynamodbRequests` set before `finishRun`; report PUTs and
  finish requests in `costAndObjects.reportPutRequests` / `dynamodbFinishRequests`), tests in
  `EmbeddingIngestRunnerSuite` and `EmbeddingCommandsSuite`, STORAGE.md §16.0 items 27-28. Check the
  invariant ledger counters == result counters and that cost lines still cover every request.
- infra (repair-03): `infra/terraform/README.md` §11.2 and §11.4, `storage-it/variables.tf`.

For each R-P8-2 finding (N-MINOR-1..6, N-NIT-1..8), give its status: RESOLVED, PARTIAL, OPEN or
DEFERRED-TO-HUMAN. Back each status with file:line evidence. Check that the credential detection
cannot copy secret-bearing exception text and does not turn ordinary I/O errors fatal. Check that
`corpus-rejected.jsonl` holds IDs and reasons only, and that the runbook commands match the CLI.
Report any new BLOCKER or MAJOR finding.

Give a verdict of APPROVE or REQUEST-CHANGES and return the review as your report.
