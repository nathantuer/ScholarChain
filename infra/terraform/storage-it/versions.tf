# Root `storage-it` (Phase 7, bounded storage integration stack, STORAGE.md section 11 items 2-3):
# six on-demand DynamoDB tables, one S3 Vectors vector bucket with the integration test index
# (and the five Phase 8 indexes only once their dimension is set), and two IAM roles (loader,
# read-only runtime). Objects use the existing `base` bucket (remote state), so no bucket is
# created here.
#
# Created and destroyed by the human per approved test window (D2, B-25). Agents never plan,
# apply or destroy this root. Local backend (P7 undecided); state is gitignored.
#
# Pins are exact, as in `base` and `emr-run` (infra/terraform/README.md, "Pins").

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
  # us-east-2 only, like `base`. The account ID is never written here.
  region = "us-east-2"

  default_tags {
    tags = {
      project      = "scholarchain"
      phase        = "phase-07"
      stack        = "storage-it"
      "cost-guard" = "destroy-after-test"
      # Phase 12 (I12-1 item 1): the two required tag keys this root lacked. Additive; this root
      # has never been planned or applied, so no existing resource changes.
      environment  = "integration-test"
      "owner-role" = "infra-engineer"
    }
  }
}
