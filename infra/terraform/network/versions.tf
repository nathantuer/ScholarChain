# Root `network` (Phase 12, work order I12-1, category 2): private application and data subnets
# in the existing `base` VPC, controlled egress through VPC endpoints (no NAT gateway, H12-A6),
# security groups chained by role, and the HTTP API ingress (API Gateway HTTP API + VPC link +
# Cloud Map, H12-A5).
#
# `base` is live and is NOT changed: this root reads it through terraform_remote_state (local
# backend, read-only) and adds resources beside it (H12-A1, A2).
#
# With the defaults a plan creates only resources without an hourly charge: subnets, one route
# table, the S3 and DynamoDB gateway endpoints and the security groups. Interface endpoints
# (hourly, per AZ) are behind `interface_endpoints_enabled`, the ingress (Route 53 hosted zone of
# the Cloud Map namespace, per-request API charges) behind `ingress_enabled`; both default false.
#
# Applied only by the human (D2). Local backend (H12-A2; REMOTE-STATE.md). Exact pins (H12-A3).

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
      stack        = "network"
      phase        = "phase-12"
      "cost-guard" = var.cost_guard
      "owner-role" = "infra-engineer"
    }
  }
}
