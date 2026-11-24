# Work order I8-1: infra-engineer, Phase 8 Terraform (local only)

Budget: 60 minutes. Write `infra/terraform/**` only. **No AWS call of any kind**: no `terraform
plan`, `apply`, `destroy`, `refresh` or `import`; no aws-api MCP calls; no AWS CLI. Allowed:
`terraform fmt -check -recursive`, `terraform init -backend=false` (provider download from the
public registry only, if the lock file needs it) and `terraform validate`, with every AWS
credential variable unset. Report with the `docs/agents.md` §7 contract. Human decision H8-5:
local Terraform configuration and offline validation are authorized; nothing is deployed.

## Sources

`modules/storage/STORAGE.md` §16.6 (the five index schemas: dimension, metric, **non-filterable
key lists after the Phase 8 change**, `embeddingModel` now filterable) and §16.5/§16.7 (actions the
ingest and retrieval paths need); the implemented `vectors/IndexSchemas.scala` (single source of
truth for the immutable settings; copy them exactly); `docs/agent-runs/phase-08/bedrock-titan-verification.md`
(model `amazon.titan-embed-text-v2:0`, us-east-2 In-Region, 1,024 dimensions);
`infra/terraform/storage-it/*` and README §9 (the Phase 7 stack that already gates the five
production indexes on `production_index_dimension`).

## Changes (extend `storage-it`; no new root unless you justify it)

1. Production indexes: non-filterable key lists exactly as `IndexSchemas` now defines them;
   dimension 1,024 for the Phase 8 run (variable, default null stays so nothing is created unless
   set); cosine; float32. Comment that any immutable change is a new index name.
2. IAM, least privilege, scoped to the bucket/index ARNs and the account/Region variables:
   - **ingest role**: `s3vectors:PutVectors`, `GetVectors`, `GetIndex` (or the exact action
     STORAGE.md names, marked `[U]` if unverified) on the five indexes; `s3:GetObject`/`PutObject`
     on the semantic-context and reports prefixes, `GetObject` on the graph-run prefix;
     DynamoDB actions the RunLedger and ArtifactRegistry repositories use (conditional writes,
     `GetItem`, `Query`) on those two tables; `bedrock:InvokeModel` on
     `arn:aws:bedrock:<region>::foundation-model/amazon.titan-embed-text-v2:0` only;
   - **retrieval role** (Phase 9 runtime): `s3vectors:QueryVectors`, `GetVectors` on the five
     indexes; `s3:GetObject` on the semantic-context prefix; `bedrock:InvokeModel` on the same
     model ARN (query embeddings); no write actions;
   - no create or delete actions for vector buckets or indexes in either role.
3. README §9 (or a new §11): Phase 8 resources, an itemized **cost estimate** for one bounded
   ingestion of about 8,000 vectors at 1,024 dimensions (PutVectors bytes billed with the 128 KB
   minimum per call, storage, queries, Titan input tokens with the price marked as an assumption
   because it is not verified, DynamoDB and S3 requests), the human-only command sequence, stop
   conditions, and teardown (which resources to destroy and what to keep for Phase 9).
4. Keep everything else in `storage-it` and `neptune-it` unchanged.

## Validation

`terraform fmt -check -recursive infra/terraform` and `terraform validate` in `storage-it` (after
`init -backend=false` if needed); report exit codes and output. State plainly that no plan was run.
