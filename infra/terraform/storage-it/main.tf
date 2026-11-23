# Shared inputs of the storage integration stack.
#
# The objects of the stack (graph outputs read by the loaders, summary documents, reports,
# integration-test objects) live in the existing `base` bucket: STORAGE.md section 11 item 1
# uses "Existing retained bucket, a test prefix", so this root creates no bucket. The bucket name
# comes from the `base` state through terraform_remote_state (local backend, read-only), the same
# wiring as `emr-run`.

data "terraform_remote_state" "base" {
  backend = "local"

  config = {
    path = var.base_state_path
  }
}

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

locals {
  account_id = data.aws_caller_identity.current.account_id
  partition  = data.aws_partition.current.partition
  region     = "us-east-2"

  bucket     = data.terraform_remote_state.base.outputs.bucket_name
  bucket_arn = "arn:${local.partition}:s3:::${local.bucket}"

  # The six tables of STORAGE.md section 4, keyed by the table-name suffix. Every table has the
  # same generic key schema (string `pk`, string `sk`), no secondary index and no TTL.
  table_suffixes = toset([
    "run-ledger",
    "entity-link-cache",
    "query-session",
    "evidence-bundle",
    "artifact-registry",
    "researcher-metric-cache",
  ])

  # Tables the loader writes (StorageLoadMain, STORAGE.md sections 4.1, 4.2, 4.5, 4.6).
  # QuerySession and EvidenceBundle are written by the runtime services (Phase 10); no role in
  # this root writes them (the runtime role here is read-only, work order I7).
  loader_write_tables = toset([
    "run-ledger",
    "entity-link-cache",
    "artifact-registry",
    "researcher-metric-cache",
  ])

  # Review R-P7 n5: no fallback to the account root. variables.tf requires at least one named
  # role or user ARN.
  trusted_principals = var.trusted_principal_arns
}
