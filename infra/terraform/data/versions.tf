# Root `data` (Phase 12, work order I12-2, categories 4, 6 and 8): the course environment's data
# stores, separate from the disposable integration stores of `storage-it` (H12-A10):
#
# - six on-demand DynamoDB tables (STORAGE.md section 4), TTL on `expiresAt` for QuerySession
#   (STORAGE.md sections 4.3, 18.9; Phase 10 prerequisite), PITR and deletion protection behind
#   `stateful_protection_enabled` (off for the course environment, H12-A8);
# - one S3 Vectors vector bucket with the five production indexes (Titan Text Embeddings V2,
#   1,024 dimensions, cosine, float32; STORAGE.md section 16.6). The integration-test index stays
#   in `storage-it` only;
# - the human-assumed loader and embedding-ingest roles for these stores, each behind its own flag
#   (default off).
#
# Objects stay in the `base` run bucket (no new bucket; README section 14.1). Nothing here bills by
# the hour: on-demand tables and empty indexes have no idle charge [U, README section 14.12].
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
      stack        = "data"
      phase        = "phase-12"
      "cost-guard" = var.cost_guard
      "owner-role" = "infra-engineer"
    }
  }
}
