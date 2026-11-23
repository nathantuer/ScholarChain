# Root `base` (long-lived for the phase): S3 run bucket, IAM, network and EMR-managed security
# groups. Applied and destroyed only by the human (D2). Local backend: P7 (remote state and plan
# permissions) is undecided, so state stays in this folder and is gitignored (`*.tfstate`,
# `*.tfstate.*`, `.terraform/` in the repository `.gitignore`).
#
# Pins are exact. They live here, not in the sbt version ledger (`project/*`); see
# infra/terraform/README.md, "Pins".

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
  # us-east-2 only (decision register, round 2). The account ID is never written here.
  region = "us-east-2"

  default_tags {
    tags = {
      project = "scholarchain"
    }
  }
}
