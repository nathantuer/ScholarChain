# Shared inputs. `base` provides the VPC (through its subnet output) and the bucket; `storage-it`
# provides the loader and runtime roles and the key prefixes. Both are read through
# terraform_remote_state (local backend, read-only), the `emr-run` convention. `base` is not
# changed: its outputs do not include the VPC ID, so the VPC is found from the public subnet.

data "terraform_remote_state" "base" {
  backend = "local"

  config = {
    path = var.base_state_path
  }
}

data "terraform_remote_state" "storage_it" {
  backend = "local"

  config = {
    path = var.storage_it_state_path
  }
}

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

data "aws_subnet" "base_public" {
  id = data.terraform_remote_state.base.outputs.subnet_id
}

locals {
  account_id = data.aws_caller_identity.current.account_id
  partition  = data.aws_partition.current.partition
  region     = "us-east-2"

  vpc_id     = data.aws_subnet.base_public.vpc_id
  bucket     = data.terraform_remote_state.base.outputs.bucket_name
  bucket_arn = "arn:${local.partition}:s3:::${local.bucket}"

  storage           = data.terraform_remote_state.storage_it.outputs
  graph_root_prefix = local.storage.graph_root_prefix
  it_object_prefix  = local.storage.it_object_prefix

  neptune_port = 8182

  # Extra tag on the billable resources only.
  stop_by_tag = {
    "cost-guard-stop-by" = var.stop_by_utc
  }
}
