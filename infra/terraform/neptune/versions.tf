# Root `neptune` (Phase 12, work order I12-2, category 7; H12-A9): the course environment's
# Neptune graph store, separate from the disposable `neptune-it` root.
#
# Always created (no hourly charge): the subnet group on the `network` data subnets, the cluster
# and instance parameter groups (neptune_query_timeout), and the bulk-loader role.
# Billable, only with `neptune_enabled = true`: one provisioned cluster with one instance (the
# smallest classes of STORAGE.md section 11 item 4), encrypted, IAM database authentication, no
# public access, in the private data subnets behind the `network` `neptune` security group; and the
# loader data-plane policy on the `data` loader role.
#
# The in-VPC client used by the human for bulk loads is NOT implemented (O12-2): README section
# 14.5 gives the options and a recommendation for the human's decision. The runtime clients are
# the ECS tasks (security group `neptune-client`); their read-only grant is in `identity`
# (neptune_cluster_resource_id, set from this root's output after the apply).
#
# Applied only by the human (D2). Local backend (H12-A2). Exact pins (H12-A3).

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
      stack        = "neptune"
      phase        = "phase-12"
      "cost-guard" = var.cost_guard
      "owner-role" = "infra-engineer"
    }
  }
}
