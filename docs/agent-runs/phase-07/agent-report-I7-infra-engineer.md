# Agent report I7 (infra-engineer)

Condensed by the orchestrator from the verbatim hand-back (full text in the session transcript);
status, files, commands, outputs, decisions, assumptions and risks are kept.

- **STATUS:** COMPLETE. Nothing planned, applied or deployed; no AWS API, CLI or MCP call; no Git
  writes.
- **Files created:** `infra/terraform/storage-it/` (`versions.tf`, `variables.tf`, `main.tf`,
  `dynamodb.tf`, `vectors.tf`, `iam.tf`, `outputs.tf`, `.terraform.lock.hcl` byte-identical to
  base's) and `infra/terraform/neptune-it/` (`versions.tf`, `variables.tf`, `main.tf`,
  `network.tf`, `neptune.tf`, `iam.tf`, `outputs.tf`, `.terraform.lock.hcl`); `.terraform/`
  directories created by init are gitignored.
- **Files modified:** `infra/terraform/README.md` (intro note; §5 pins for four roots; new §9
  `storage-it` and §10 `neptune-it` with IAM tables, estimated costs, human-only plan/apply/destroy
  steps with expected plan summaries, teardown, read-only checks, and §10.3 "In-VPC client: TODO").
- **Commands:** `terraform init -backend=false -input=false -plugin-dir=<base provider cache>` in
  each root ("Reusing version 6.73.0 of hashicorp/aws from the dependency lock file … successfully
  initialized", exit 0); `terraform validate -no-color` in each root ("Success! The configuration is
  valid.", exit 0, twice each); lock files identical to base; `terraform fmt -check -recursive
  infra/terraform` exit 0; read-only `strings` on the cached provider (resources
  `aws_s3vectors_vector_bucket`, `aws_s3vectors_index` exist in 6.73.0), `grep` (no 12-digit
  literals; the only `"*"` is the principal of the neptune-it S3 gateway endpoint policy, whose
  resources are limited to the base bucket), `which tfsec checkov trivy tflint` (none installed);
  `sbt -batch check` exit 0 in 1,464 s, `markTestRun` hash `3935882b…26e1` over 556 files
  (unchanged: no relevant file changed).
- **Design:**
  - DynamoDB: six tables, `pk` (S) hash and `sk` (S) range, on demand, no GSI or LSI, no TTL, PITR
    and deletion protection off, AWS-owned key.
  - S3 Vectors: the five production indexes are created only when `production_index_dimension` is
    set (default null; Phase 8 fixes the dimension, which is immutable); non-filterable keys copied
    from `IndexSchemas`; metric a variable (cosine); float32. The IT index `scholarchain-it-test-v1`
    (dimension 8, cosine, non-filterable `textHash`, `textS3Uri`) is always created.
  - Loader role: S3 read on `output/graph/*`; Get/Put on `scholarchain/{semantic-context,reports,
    logs}/*` and `it/*`; DynamoDB GetItem, PutItem, UpdateItem, Query on the loader tables;
    S3 Vectors PutVectors, GetVectors, GetIndex, and QueryVectors on the test index only.
  - Runtime role (read-only): GetObject on summary documents and evidence bundles; GetItem and Query
    on all six tables; QueryVectors and GetVectors on the five indexes while they exist.
  - neptune-it: two private subnets in 2 AZs, a local-only route table, its own S3 gateway endpoint
    limited to the base bucket; cluster SG allows 8182 only from a client SG with no ingress; the
    cluster is gated by `neptune_enabled = false` with preconditions requiring `stop_by_utc` and an
    exact `engine_version`; IAM auth on, `skip_final_snapshot`, backup retention 1, deletion
    protection off, not public; instance class db.t4g.medium or db.t3.medium only; the bulk-loader
    role trusts `rds.amazonaws.com` with `aws:SourceAccount` and reads only `output/graph/*` and
    `it/*`; `neptune-db` policies attached to the storage-it roles only while the cluster exists.
  - In-VPC client: not created; README §10.3 TODO with options A-C, recommendation A (EC2 in the base
    public subnet, SSM, no inbound); network costs not priced.
  - Tags: `project`, `phase`, `stack`, `cost-guard=destroy-after-test`; Neptune also
    `cost-guard-stop-by`.
- **Expected plans (counted from source, not observed):** storage-it defaults 12 to add (17 with
  `production_index_dimension`); neptune-it defaults 14 to add, nothing billable; 18 from empty with
  `neptune_enabled = true`.
- **Assumptions:** key layout `scholarchain` store prefix, `output/graph` graph root, `it/` test
  objects (variables); runtime writes (QuerySession, EvidenceBundle) not granted, open for Phase 10;
  roles trust `trusted_principal_arns` or the account root; `s3vectors:GetIndex` behind
  `describeIndex` `[U]`; Neptune assumes the loader role via `rds.amazonaws.com` `[U]`;
  `neptune-db:QueryLanguage` value `[U]`; `neptune-db:connect` not required `[U]`; cluster SG egress
  443 to the S3 prefix list `[U]`; base state at `../base/terraform.tfstate` (not read).
- **Risks:** nothing checked against AWS; `[U]` IAM items could cause access errors during a paid
  Neptune hour; costs are N. Virginia estimates (Neptune without the trial under $0.35/h, about $8 per
  day if forgotten, reaching $25 in about three days); teardown order neptune-it before storage-it;
  neptune-it plans need the storage-it state; no security scanner available.
- **Manual action:** every plan, apply and destroy (D2), each with a separate B-25 approval; choose
  the in-VPC client; check free-trial eligibility and choose an engine version; optional scanner;
  decide `trusted_principal_arns`.
