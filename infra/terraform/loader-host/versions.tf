# Root `loader-host` (Phase 14, work order IN14-4; human decisions H14-25, H14-26, H14-27;
# README section 14.5, option D "SSM port forwarding"): one temporary, SSM-only EC2 instance in a
# private application subnet of `network`, used ONLY as the far end of a Session Manager port
# forward from the human's laptop to the private Neptune cluster (local 8182 -> cluster:8182).
# Nothing runs on the instance except the stock SSM agent: no Java, no checkout, no credentials.
#
# Billable while it exists: the instance (t4g.micro by default, about $0.01/h [U]) and its EBS root
# volume. It needs the ssm, ssmmessages and ec2messages interface endpoints of `network` (billed
# there). It terminates ITSELF two hours after boot (main.tf, ec2.tf). Neptune, the interface
# endpoints and the ECS tasks have NO automatic stop; only the human teardown stops them.
#
# Applied and destroyed only by the human (D2), for an approved window. Local backend (H12-A2).
# Exact pins (H12-A3).

terraform {
  required_version = "= 1.17.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "= 6.73.0"
    }
  }

  backend "local" {
    path = "terraform.tfstate"
  }
}

provider "aws" {
  region = "us-east-2"

  default_tags {
    tags = {
      project      = "scholarchain"
      environment  = var.environment
      stack        = "loader-host"
      phase        = "phase-14"
      "cost-guard" = var.cost_guard
      "owner-role" = "infra-engineer"
    }
  }
}
