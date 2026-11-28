# Shared inputs. `base` (live, Phase 6) provides the VPC (found from its public subnet, because
# the base outputs do not include the VPC ID; the same method as neptune-it) and the run bucket.
# Read through terraform_remote_state with the local backend, read-only; `base` is not changed.

data "terraform_remote_state" "base" {
  backend = "local"

  config = {
    path = var.base_state_path
  }
}

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

data "aws_subnet" "base_public" {
  id = data.terraform_remote_state.base.outputs.subnet_id
}

data "aws_vpc" "base" {
  id = data.aws_subnet.base_public.vpc_id
}

module "naming" {
  source      = "../modules/naming"
  environment = var.environment
}

locals {
  account_id = data.aws_caller_identity.current.account_id
  partition  = data.aws_partition.current.partition
  region     = "us-east-2"

  vpc_id     = data.aws_vpc.base.id
  bucket     = data.terraform_remote_state.base.outputs.bucket_name
  bucket_arn = "arn:${local.partition}:s3:::${local.bucket}"

  name_prefix    = module.naming.name_prefix
  container_port = module.naming.container_port
  neptune_port   = 8182
  https_port     = 443

  # The base VPC must be the Phase 6 one (README section 1); the CIDR plan in variables.tf is
  # only valid inside it.
  expected_vpc_cidr = "10.42.0.0/16"
}
