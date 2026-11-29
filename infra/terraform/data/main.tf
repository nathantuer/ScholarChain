# Shared inputs. `base` (live) provides the run bucket, read through terraform_remote_state with
# the local backend, read-only. Every name comes from the `naming` module, so `identity` computes
# the same ARNs before this root exists (README section 13.9).

data "terraform_remote_state" "base" {
  backend = "local"

  config = {
    path = var.base_state_path
  }
}

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

module "naming" {
  source      = "../modules/naming"
  environment = var.environment
}

locals {
  account_id = data.aws_caller_identity.current.account_id
  partition  = data.aws_partition.current.partition
  region     = "us-east-2"

  bucket     = data.terraform_remote_state.base.outputs.bucket_name
  bucket_arn = "arn:${local.partition}:s3:::${local.bucket}"

  table_prefix       = module.naming.table_prefix
  vector_bucket_name = module.naming.vector_bucket_name

  # Tables the loader writes (StorageLoadMain, STORAGE.md sections 4.1, 4.2, 4.5, 4.6), as in
  # storage-it. QuerySession and EvidenceBundle are written by the runtime task roles (identity).
  loader_write_tables = ["run-ledger", "entity-link-cache", "artifact-registry", "researcher-metric-cache"]

  # Tables of the embedding ingest path (STORAGE.md sections 4.1, 4.5, 16.5), as in storage-it.
  embedding_ingest_tables = ["artifact-registry", "run-ledger"]

  embedding_model_arn = "arn:${local.partition}:bedrock:${local.region}::foundation-model/${var.embedding_model_id}"

  # The `workflow` root's queues (H13-15), from modules/naming; this root never reads workflow state.
  embedding_queue_arn = "arn:${local.partition}:sqs:${local.region}:${local.account_id}:${module.naming.embedding_queue_name}"
  embedding_dlq_arn   = "arn:${local.partition}:sqs:${local.region}:${local.account_id}:${module.naming.embedding_dlq_name}"

  any_role_enabled = var.loader_role_enabled || var.embedding_ingest_enabled
}

check "trusted_principals_when_roles_enabled" {
  assert {
    condition     = !local.any_role_enabled || length(var.trusted_principal_arns) > 0
    error_message = "loader_role_enabled or embedding_ingest_enabled needs at least one trusted_principal_arns entry (the human's role)."
  }
}
