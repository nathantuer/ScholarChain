# Root `identity` (Phase 12, work order I12-1, category 3): least-privilege IAM roles for the
# runtime (ECS task execution, one task role per service role), the Step Functions pipeline and
# deployment execution, and the one Secrets Manager secret of the services' API key hashes
# (secret container only: no value and no version, H12-A7).
#
# Separation (H12-A7): runtime roles trust only ECS tasks of this account; the deployment role
# trusts only the named human principals and has no data access; the existing loader roles
# (`storage-it`) and EMR roles (`base`) are reused, not duplicated.
#
# Encryption: AWS-managed only. The secret uses the AWS managed key aws/secretsmanager; no
# customer-managed KMS key is created (no requirement for key policies, rotation control or
# cross-account use justifies one, and each costs a monthly fee [U]).
#
# No resource here bills by the hour. The secret bills per secret-month once it exists [U].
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
      stack        = "identity"
      phase        = "phase-12"
      "cost-guard" = var.cost_guard
      "owner-role" = "infra-engineer"
    }
  }
}
