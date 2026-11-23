# Phase 7 review report: R-P7 (code-reviewer, 2026-11-23): APPROVE (0 BLOCKER, 0 MAJOR, 6 MINOR, 5 NIT)

Read-only review of the whole uncommitted Phase 7 change set (`modules/storage/**`, the T7 suite,
`build.sbt`, `project/Versions.scala`, `infra/terraform/storage-it/**`, `neptune-it/**`,
`infra/terraform/README.md`) against README :1350-1433, emphasis on schema and failure handling.
The reviewer ran no commands (Read, Grep, Glob) and relied on the orchestrator's recorded
`sbt -batch check` (exit 0, 1,978 passed, 0 failed, hash `3935882b…26e1`). Condensed by the
orchestrator; evidence references are the reviewer's.

**"Schema and failure handling are approved, with the findings below."** None of the findings is
required for the local gate; m3 and m4 should be fixed before the first `RequiresAws` window.

| Area | Result | Evidence (reviewer) |
|---|---|---|
| 1. Schema | PASS | DynamoDB keys match §4 (ResearcherMetricCache.scala:29; ArtifactRegistry.scala:10, 18-21, 377); generic pk/sk, no index, no TTL, on demand (dynamodb.tf:10-40); index specs consistent (vectors.tf:14-31); fixed metadata keys, 512-character cap, byte budgets (VectorMetadata.scala:85-125, 176-189); no invented IDs; Phase 6 layouts untouched |
| 2. Failure handling | PASS with m1, m2, m5 | non-retryable classes (Retry.scala:37-58); UnrecognizedClientException fails fast; ambiguous 500s tracked and read back (Retrier.scala:34-61; RepoSupport.scala:194-211); ambiguous StartLoaderJob reconciled, never retried blind (NeptuneLoader.scala:479-530); occupant refusals and holder re-check (ArtifactRegistry.scala:161-177; NeptuneLoader.scala:458; VectorLoader.scala:375); all-or-nothing validation; rejected records written |
| 3. Gate items 1-6 | PASS locally | T7 uses an independent Spark read-back oracle (T7StorageIntegrationSuite.scala:161-236) and literal values; gate 4 recording table checks real operations; no vacuous test found; RequiresAws excluded (build.sbt:154) |
| 4. Security and cost | PASS with m3, m4 | only `000000000000` placeholder ARNs; explicit profile provider, SDK retries off; CLI refuses before building clients; runtime role read-only; Neptune not public, ingress only from the client SG, gated by `neptune_enabled = false` and a stop-by precondition; cost-guard tags; state and plans gitignored; nothing applied |
| 5. Boundaries and build | PASS | storage depends on core only (build.sbt:297-299); parquet and Hadoop Optional (:310-314); no Phase 8 work (`load-vectors` refuses; production indexes need a dimension) |
| 6. Documentation honesty | PASS with m6, n1, n2 | §15 says nothing ran against AWS |

## Findings

| # | Owner | Finding |
|---|---|---|
| m1 | storage-engineer | A timed-out Neptune load is not adopted on retry: on LOAD_TIMED_OUT the occupant and header go FAILED while the load keeps running (NeptuneLoader.scala:543-545, 636-664); a same-run retry adopts only from headers still STARTED (:316-318), so the file is resubmitted (safe only under the `[U]` same-`~id` reload assumption); `endStep`'s result is discarded at :544. Fix: adopt running or completed loads from FAILED/TIMED_OUT steps of earlier invocations; test timeout-then-retry. |
| m2 | storage-engineer | Cleanup-path errors dropped silently (NeptuneLoader.scala:640-641; VectorLoader.scala:173-188; MetricCacheLoader.scala:122; LoadSupport.scala:146-162). If `markFailed` exhausts its retries the occupant stays LOADING with no hint. Fix: report issues such as OCCUPANT_NOT_RELEASED, LEDGER_NOT_FINISHED; test. |
| m3 | infra-engineer | `s3:ListBucket` granted only with an `s3:prefix` condition (storage-it/iam.tf:42-56); S3 likely returns 403 instead of 404 for a missing object, failing the absent-object contract test and turning FILE_MISSING into an authorization error `[U]`. Fix: grant ListBucket on the bucket without the condition (or verify), and add the point to STORAGE.md §14. |
| m4 | infra-engineer | `s3vectors:GetIndex` only on existing index ARNs (storage-it/iam.tf:108-116): `describeIndex` of an absent index likely gets 403, so the INDEX_NOT_FOUND contract and loader path fail `[U]`. Fix: grant GetIndex on the bucket's `index/*` pattern, or override the contract in S3VectorsIT. |
| m5 | storage-engineer | MetricCacheLoader does not detect duplicate (researcherId, windowLabel) rows before writing (MetricCacheLoader.scala:157-169); a differing duplicate becomes CONTENT_CONFLICT after the first copy was written. Fix: DUPLICATE_KEY_CONFLICT in validation; test. |
| m6 | storage-engineer | `ArtifactRegistry.activate` has no CLI subcommand, so nothing can set ACTIVE in Phase 7 although the runtime reads it; §15.2 does not record the gap. Fix: record it, or add a confirmed subcommand. |
| n1 | storage-engineer | STORAGE.md:1754-1755 still says the reader was not tested on Spark output; T7 did. |
| n2 | storage-engineer | §14 names `DynamoDbIT`; the class is `DynamoDbTableIT`. |
| n3 | storage-engineer | `ItemCollectionSizeLimitExceededException` classed as Throttling and retried (AwsErrors.scala:30); it is permanent (cannot occur without an LSI). |
| n4 | storage-engineer | The `load-dynamodb` temporary download directory is never deleted (StorageLoadMain.scala:302). |
| n5 | infra-engineer | Role trust defaults to the account root when `trusted_principal_arns` is empty (storage-it/main.tf:50-52); naming the human's role is preferable. |

Reviewer risks: every AWS behaviour unverified until `RequiresAws` runs; tests sampled, not all read
(FakeGraph, FakeVectorStore, NeptuneCsvValidator, ParquetRows, S3ObjectStore, RunLedger not
re-read); the in-VPC Neptune client is a TODO, so `load-neptune` cannot reach a cluster yet.

## Orchestrator disposition (O14)

All findings are repaired overnight (they are cheap and local): `repair-01.md` (storage-engineer:
m1, m2, m5, m6 recorded as a gap in §15.2, n1-n4, plus the §14 entries for m3 and m4) and
`repair-02.md` (infra-engineer: m3, m4, n5 by requiring a non-empty `trusted_principal_arns`). Then
`sbt -batch check` and a focused re-review R-P7-2.
