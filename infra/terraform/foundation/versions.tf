# Root `foundation` (Phase 12, work order I12-1, category 1): account-level cost guard rails.
#
# With the defaults this root creates NOTHING: the AWS Budget is behind `budget_enabled`, which
# defaults to false (H12-A16: no duplicate budget until the existing account budget arrangement has
# been checked in a separately approved read-only session). Cost-allocation tag activation is an
# account-level Billing setting and stays a human action (README section 12.2).
#
# Applied only by the human (D2). Local backend for the course environment (H12-A2); the remote
# state design is infra/terraform/REMOTE-STATE.md. Pins are exact (H12-A3).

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

  # Required tag set of Phase 12 (I12-1 item 1). AWS Budgets accepts resource tags; inline
  # documents such as notifications cannot carry tags.
  default_tags {
    tags = {
      project      = "scholarchain"
      environment  = var.environment
      stack        = "foundation"
      phase        = "phase-12"
      "cost-guard" = var.cost_guard
      "owner-role" = "infra-engineer"
    }
  }
}
