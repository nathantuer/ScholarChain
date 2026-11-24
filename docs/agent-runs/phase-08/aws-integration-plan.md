# Phase 8 AWS integration plan (for separate human approval, H8-5)

**Status: NOT APPROVED. Nothing here has been run.** No AWS or paid API call has been made in
Phase 8. Every figure is an estimate. The detailed Terraform sequence, IAM, cost table, stop
conditions and teardown are in `infra/terraform/README.md` §11 (I8-1); this page is the decision
summary.

## 1. What would run, in order (one bounded window, us-east-2)

| Step | What | Evidence collected |
|---|---|---|
| 0 | Read-only preflight: Titan V2 model active in us-east-2 and model access enabled (console); Titan price confirmed on the Bedrock pricing page; e301 graph outputs present in the retained bucket | screenshots or CLI output, recorded price |
| 1 | `storage-it` plan with `production_index_dimension=1024`, `embedding_ingest_enabled=true`; human reviews and records the checksum; human applies | plan text, checksum, apply output |
| 2 | **Phase 7 dependency first:** the non-Neptune `RequiresAws` suites (`S3ObjectStoreIT`, `DynamoDbTableIT`, `S3VectorsIT`), which check the `[U]` behaviours the loader relies on (PutVectors overwrite semantics, conditional writes, `$in` on lists, `GetVectors` limits, the `describeIndex` action) | sbt output, pass/fail counts |
| 3 | `RagCorpusMain build-corpus` (e301 graph run, new corpus run) → manifest in S3 | corpus report (expected 7,403 units; any difference explained) |
| 4 | `RagCorpusMain ingest` with Titan V2 (1,024, normalized) | load report: `costAndObjects`, throughput (units/s from `batchMillis`), rejected records, duplicates, retries, `inputTokens`, vectors per index |
| 5 | `ingest --verify`: every unit `SKIPPED_UNCHANGED`, 0 embed and 0 put calls | verify report (idempotency) |
| 6 | `RetrievalLiveIT`: the named smoke queries, latency samples (p50/p95), S3 pointer fetch with hash check | test output with latencies |
| 7 | Teardown of the ingest role only; keep indexes, tables, documents and the retrieval role for Phase 9 | plan/apply output; console check |

Neptune is **not** needed for Phase 8 and stays out of this window.

**Prerequisite found in review (H8-6):** the build has **no run path for `RequiresAws` suites**
(build.sbt:86; every project excludes the tag and forks tests with AWS credentials isolated). Steps
2 and 6 therefore need a human-approved build-engineer work order (for example a separate,
opt-in sbt command or configuration that includes only the tagged suites and passes the named
profile) before the window. The ingestion commands themselves (steps 3-5, `rag/runMain`) run in the
sbt JVM and are not affected. The exact commands are in `infra/terraform/README.md` §11.4.

## 2. Resources

Vector bucket (Phase 7 `storage-it`), five indexes (1,024, cosine, float32, the as-built
non-filterable keys), the six Phase 7 DynamoDB tables (only run-ledger and artifact-registry are
used here), an ingest role (temporary) and a read-only retrieval role, objects under
`scholarchain/semantic-context/` and `scholarchain/reports/embedding-ingest/` in the retained
bucket.

## 3. Cost and budget (B-25, $25 total including external APIs)

- Spent or committed before Phase 8: about $0.50 or less (Phase 7 record; not a verified bill).
- One e301-sized ingestion (about 7,400-8,000 vectors): **about $0.11-0.14 expected, under $0.50
  bound** (README §11.3). Titan price is an **assumption** ($0.02 per million tokens) until the human
  confirms it; S3 and DynamoDB request prices are unverified.
- Phase 7 integration suites (step 2): under $0.02 (Phase 7 estimate).
- Keeping the data for Phase 9: about $0.01 per month.
- Suggested cap for the window: **$1.00** (human's decision). Voyage: $0 (not used; would be within
  its 200 M free tokens).

## 4. IAM (least privilege; README §11.2)

Ingest role: `s3:GetObject` on the graph outputs; `s3:GetObject/PutObject` on the semantic-context
and ingest-report prefixes; DynamoDB `GetItem/PutItem/UpdateItem/Query` on two tables;
`s3vectors:GetIndex/GetVectors/PutVectors` on the five indexes; `bedrock:InvokeModel` on
`amazon.titan-embed-text-v2:0` in us-east-2 only. Retrieval role: `QueryVectors/GetVectors`,
`s3:GetObject` on semantic-context, `InvokeModel` on the same model, `GetItem` on the registry.
No create or delete actions; no `*`.

## 5. Runtime estimate

Titan takes one text per call; about 7,400 sequential calls at roughly 50-150 ms each is about
6-20 minutes, plus planning and documents. The runner resumes if a session expires. Whole window,
including plan review, Phase 7 suites and smoke tests: about 1-2 hours of human time.

## 6. Stop conditions

As README §11.5: any destroy or replace in a plan; index spec or model mismatch; `FAIL_FAST`,
dead letters, rejected units; any `AccessDenied`; persistent throttling; unit counts that differ
from the corpus report without a reason; tokens above 9.35 M; cost above the cap; end of window.

## 7. Approvals the human would give

1. The window, account, Region (us-east-2), resources and the cost cap.
2. The `storage-it` plan checksum (human applies, D2).
3. Running the Phase 7 non-Neptune `RequiresAws` suites and the Phase 8 live suites under the named
   profile.
4. The Titan price check and Bedrock model access.
5. Teardown scope (keep for Phase 9 vs full teardown).

## 8. Cleanup

Ingest role destroyed right after the ingestion (README §11.6). Full teardown after Phase 9 or on the
human's decision: README §9.4 with `production_index_dimension=1024` in the destroy plan; console
check that no vector bucket, table or role remains.
