# Root `workflow` (Phase 12, work order I12-2, category 11; H12-A14).
#
# - The bounded-pipeline Step Functions state machine. It WATCHES one EMR stage run (hadoop or
#   graph) launched by the human's reviewed apply of `emr-run`, until the stage's main step ends,
#   and then names the next stage, which is human-run: entity resolution after the hadoop stage
#   (ResolveRun works on the local file system), the storage load after the graph stage
#   (StorageLoadMain runs where the human's loader role and the Neptune client are). It never
#   creates, resizes or terminates a cluster (identity grants it no such action; capacity stays in
#   reviewed Terraform, H12-A13) and it does not represent the manual stages as automated.
# - The SQS queue and dead-letter queue of the designed SqsWorkQueue (STORAGE.md section 16.4).
#   No application code uses them yet (SWO-3), and no role is granted access to them.
#
# EventBridge: not used (no rule; the state machine polls). Applied only by the human (D2).
# Local backend (H12-A2). Exact pins (H12-A3).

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
      stack        = "workflow"
      phase        = "phase-12"
      "cost-guard" = var.cost_guard
      "owner-role" = "infra-engineer"
    }
  }
}
