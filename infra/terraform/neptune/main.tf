# Inputs, read through terraform_remote_state with the local backend, read-only: `base` (run
# bucket), `network` (data subnets and the chained security groups) and `data` (the loader role
# that receives the data-plane grant, and the graph prefix). All three must be applied before this
# root can be planned (PLANNING.md section 3).

data "terraform_remote_state" "base" {
  backend = "local"

  config = {
    path = var.base_state_path
  }
}

data "terraform_remote_state" "network" {
  backend = "local"

  config = {
    path = var.network_state_path
  }
}

data "terraform_remote_state" "data" {
  backend = "local"

  config = {
    path = var.data_state_path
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

  bucket            = data.terraform_remote_state.base.outputs.bucket_name
  bucket_arn        = "arn:${local.partition}:s3:::${local.bucket}"
  graph_root_prefix = data.terraform_remote_state.data.outputs.graph_root_prefix
  loader_role_name  = data.terraform_remote_state.data.outputs.loader_role_name

  data_subnet_ids   = data.terraform_remote_state.network.outputs.data_subnet_ids
  neptune_sg_id     = data.terraform_remote_state.network.outputs.security_group_ids.neptune
  cluster_id        = module.naming.neptune_cluster_identifier
  neptune_port      = 8182
  persistent        = var.cost_guard == "persistent"
  stop_by_tag       = var.stop_by_utc == "" ? {} : { "cost-guard-stop-by" = var.stop_by_utc }
  final_snapshot_id = "${local.cluster_id}-final"

  # H13-16: neptune<major>.<minor> of the exact engine version (1.4.5.1 -> neptune1.4). Null while
  # engine_version is null (then no parameter group exists: both are gated by neptune_enabled, and
  # an enabled cluster requires engine_version).
  parameter_group_family = var.engine_version == null ? null : "neptune${join(".", slice(split(".", var.engine_version), 0, 2))}"
}
