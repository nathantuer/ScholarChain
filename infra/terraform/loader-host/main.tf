# Inputs. `network` provides the private application subnets and the security groups; it is read
# through terraform_remote_state with the local backend, read-only, and is not changed. The
# `neptune_client` group lives in `network` (security-groups.tf), so this root does NOT read the
# `neptune` state (the cluster endpoint is an optional variable, used only in an output).
#
# `network` must be applied with loader_host_enabled = true and interface_endpoints_enabled = true
# (with ssm, ssmmessages and ec2messages) before this root is planned; the instance preconditions
# (ec2.tf) refuse the plan otherwise. No defaults are set on the remote state: a missing `network`
# state fails the plan (PLANNING.md section 2).

data "terraform_remote_state" "network" {
  backend = "local"

  config = {
    path = var.network_state_path
  }
}

data "aws_partition" "current" {}

module "naming" {
  source      = "../modules/naming"
  environment = var.environment
}

# Amazon Linux 2023, the AWS-published public parameter (read-only lookup at plan time). The SSM
# agent is preinstalled on AL2023 [U: AWS documentation, not re-read in this session]. The value is
# an AMI ID, not a secret (insecure_value is the provider's non-sensitive attribute).
data "aws_ssm_parameter" "al2023_ami" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-${local.architecture}"
}

locals {
  partition = data.aws_partition.current.partition
  region    = "us-east-2"

  name_prefix  = module.naming.name_prefix
  host_name    = "${local.name_prefix}-loader-host"
  neptune_port = 8182

  architecture = startswith(var.instance_type, "t4g.") ? "arm64" : "x86_64"

  network        = data.terraform_remote_state.network.outputs
  app_subnet_id  = local.network.app_subnet_ids[0] # the AZ of the interface endpoints (interface_endpoint_az_count >= 1)
  neptune_client = local.network.security_group_ids.neptune_client
  # Absent from the network state while loader_host_enabled = false (a null output is not stored);
  # try() turns that into null so the precondition below can name the fix.
  loader_host_sg     = try(local.network.loader_host_security_group_id, null)
  endpoint_ids       = local.network.interface_endpoint_ids
  ssm_services       = ["ssm", "ssmmessages", "ec2messages"]
  ssm_services_found = [for s in local.ssm_services : s if contains(keys(local.endpoint_ids), s)]

  neptune_host = coalesce(var.neptune_cluster_endpoint, "<neptune endpoint>")
}
